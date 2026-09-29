import { tr } from './reader-locale.js';

const asset=name=>new URL(`./vendor/pdfjs/${name}`,import.meta.url).href;
const frame=()=>new Promise(resolve=>requestAnimationFrame(resolve));

/** Fixed-page adapter. PDF parsing runs in PDF.js's worker; only the visible
 * page's bounded bitmap is retained. Documents cannot supply executable markup. */
export async function loadPdf(reader,file,saved) {
  const pdfjs=await import('./vendor/pdfjs/pdf.mjs');
  pdfjs.GlobalWorkerOptions.workerSrc=asset('pdf.worker.mjs');
  const renderer=document.createElement('div');renderer.className='pdfRenderer';
  renderer.style.cssText='position:absolute;inset:0;visibility:hidden;pointer-events:none';
  const iframe=document.createElement('iframe');iframe.setAttribute('sandbox','allow-same-origin');iframe.title=tr('reader_pdf_page');
  const url=URL.createObjectURL(new Blob(['<!doctype html><html><head><meta charset="utf-8"></head><body style="margin:0;overflow:hidden;background:white;touch-action:none"></body></html>'],{type:'text/html'}));
  const loaded=new Promise((resolve,reject)=>{iframe.onload=resolve;iframe.onerror=reject;});
  iframe.src=url;renderer.append(iframe);reader.host.append(renderer);await loaded;
  const doc=iframe.contentDocument;
  const options={ownerDocument:doc,disableAutoFetch:true,disableStream:true,rangeChunkSize:262144,
    cMapUrl:asset('cmaps/'),standardFontDataUrl:asset('standard_fonts/'),wasmUrl:asset('wasm/'),
    maxImageSize:16*1024*1024,canvasMaxAreaInBytes:16*1024*1024,isEvalSupported:false,
    ...(file.url?{url:file.url}:{data:new Uint8Array(await file.arrayBuffer())})};
  const task=pdfjs.getDocument(options);
  let pdf,page,canvas,pageUrl,viewport,renderTask,epoch=0,dead=false,scale=1,x=0,y=0,zoom=1,fit='page';
  let drawing=Promise.resolve();
  const pointers=new Map();let hold,gesture;
  renderer.getContents=()=>[{doc,index:reader.index}];
  renderer.destroy=()=>{dead=true;epoch++;clearTimeout(hold);renderTask?.cancel();void task.destroy();URL.revokeObjectURL(url);if(pageUrl)URL.revokeObjectURL(pageUrl);};
  reader.renderer=renderer;
  task.onPassword=(accept,reason)=>{
    Promise.resolve(reader.requestPdfPassword?.(reason===pdfjs.PasswordResponses.INCORRECT_PASSWORD))
      .then(password=>{if(typeof password==='string'&&!dead)accept(password);else void task.destroy();})
      .catch(()=>void task.destroy());
  };
  try {pdf=await task.promise;} catch(e) {renderer.destroy();throw e;}
  if(!Number.isInteger(pdf.numPages)||pdf.numPages<1||pdf.numPages>100000)throw Error(tr('reader_pdf_page_limit'));
  const sections=Array.from({length:pdf.numPages},()=>({linear:'yes'}));
  async function resolveDestination(destination) {
    const dest=typeof destination==='string'?await pdf.getDestination(destination):destination;
    if(!Array.isArray(dest))return null;
    const index=Number.isInteger(dest[0])?dest[0]:await pdf.getPageIndex(dest[0]);
    return index>=0&&index<pdf.numPages?{index}:null;
  }
  const outline=await pdf.getOutline().catch(()=>null);
  let outlines=0;
  const toc=items=>(items??[]).slice(0,1000).flatMap(item=>{
    if(++outlines>1000)return [];
    return [{label:item.title,href:item.dest,subitems:toc(item.items)}];
  });
  reader.book={sections,toc:toc(outline),metadata:{title:file.name},resolveHref:resolveDestination,isExternal:()=>false};
  reader.annotations=structuredClone(saved.annotations??[]);reader.prefs={...reader.prefs,...saved.prefs};reader.file=file;reader.name=file.name;
  function clamp() {
    if(!viewport)return;
    const w=doc.documentElement.clientWidth,h=doc.documentElement.clientHeight;
    x=viewport.width*scale<=w?(w-viewport.width*scale)/2:Math.min(0,Math.max(w-viewport.width*scale,x));
    y=viewport.height*scale<=h?(h-viewport.height*scale)/2:Math.min(0,Math.max(h-viewport.height*scale,y));
  }
  function position() {
    clamp();if(canvas)Object.assign(canvas.style,{position:'absolute',left:`${x}px`,top:`${y}px`,width:`${viewport.width*scale}px`,height:`${viewport.height*scale}px`});
    reader.reportRects();
  }
  async function paint(reset=false) {
    const revision=++epoch;renderTask?.cancel();
    drawing=drawing.catch(()=>{}).then(async()=>{
      if(dead||revision!==epoch||!page)return;
      viewport=page.getViewport({scale:1});
      const w=reader.host.clientWidth,h=reader.host.clientHeight;
      if(reset){zoom=1;x=y=0;}
      const base=fit==='width'?w/viewport.width:Math.min(w/viewport.width,h/viewport.height);
      scale=base*zoom;clamp();
      const pixels=Math.min(scale*(devicePixelRatio||1),Math.sqrt(4194304/(viewport.width*viewport.height)));
      const target=doc.createElement('canvas'),vp=page.getViewport({scale:pixels});
      target.width=Math.max(1,Math.ceil(vp.width));target.height=Math.max(1,Math.ceil(vp.height));
      const context=target.getContext('2d',{alpha:false});
      renderTask=page.render({canvasContext:context,viewport:vp,background:'#ffffff',annotationMode:0});
      try {await renderTask.promise;} catch(e) {if(e.name==='RenderingCancelledException')return;throw e;}
      if(dead||revision!==epoch){target.width=target.height=0;return;}
      // Some e-ink WebViews retain valid canvas pixels but omit that canvas from
      // their displayed frame. Publish a decoded image, as we already do for ink
      // tiles; retain the old page until its replacement is ready to paint.
      const blob=await new Promise(resolve=>target.toBlob(resolve,'image/png'));
      target.width=target.height=0;
      if(dead||revision!==epoch)return;
      if(!blob)throw Error(tr('reader_the_opening_chapter_could_not_be_rendered'));
      const nextUrl=URL.createObjectURL(blob),image=doc.createElement('img');
      image.className='pdfPage';image.alt=tr('reader_pdf_page');image.draggable=false;image.src=nextUrl;
      try {await image.decode();}catch(e){URL.revokeObjectURL(nextUrl);throw e;}
      if(dead||revision!==epoch){URL.revokeObjectURL(nextUrl);return;}
      canvas?.remove();if(pageUrl)URL.revokeObjectURL(pageUrl);
      pageUrl=nextUrl;canvas=image;doc.body.append(canvas);reader.documentViewportSize=`${w}:${h}`;position();reader.emit('layout');
    });
    await drawing;
  }
  async function goTo({index=0}) {
    if(!Number.isInteger(index)||index<0||index>=pdf.numPages)throw Error(tr('reader_pdf_invalid_page'));
    clearTimeout(hold);pointers.clear();renderTask?.cancel();await drawing.catch(()=>{});
    const old=page;page=await pdf.getPage(index+1);reader.index=index;
    await paint(true);if(old&&old!==page)old.cleanup();
    reader.location={section:index,offset:0};reader.lastPage={index,fraction:0};reader.emit('page',reader.lastPage);reader.reportRects();
  }
  renderer.goTo=goTo;renderer.next=()=>goTo({index:Math.min(pdf.numPages-1,reader.index+1)});renderer.prev=()=>goTo({index:Math.max(0,reader.index-1)});
  const anchorAt=(px,py)=>{
    if(!page||!viewport||px<x||py<y||px>x+viewport.width*scale||py>y+viewport.height*scale)return null;
    const [ax,ay]=viewport.convertToPdfPoint((px-x)/scale,(py-y)/scale),[left,bottom,right,top]=page.view;
    const unit=n=>Math.max(0,Math.min(1000000,Math.round(n*1000000)));
    return {version:2,presentation:'sticky',section:reader.index,start:0,end:0,quote:'',prefix:'',suffix:'',target:{type:'page',x:unit((ax-left)/(right-left)),y:unit((top-ay)/(top-bottom))}};
  };
  reader.pdf={
    pages:pdf.numPages,paint,anchorAt,
    async setFit(value){fit=value==='width'?'width':'page';await paint(true);},
    anchorRect(anchor){
      if(anchor.section!==reader.index||anchor.target?.type!=='page'||!page)return null;
      const [left,bottom,right,top]=page.view;
      const [px,py]=viewport.convertToViewportPoint(left+anchor.target.x/1000000*(right-left),top-anchor.target.y/1000000*(top-bottom));
      return {x:x+px*scale,y:y+py*scale};
    },
    async search(query,onResult,current=()=>true){
      const needle=query.trim().toLocaleLowerCase();if(!needle)return;
      let hits=0;
      for(let i=0;i<pdf.numPages&&current()&&!dead;i++) {
        const p=await pdf.getPage(i+1);
        const content=await p.getTextContent();
        if(!current()||dead)return;
        const text=content.items.map(item=>item.str??'').join(' ');
        if(text.length>2*1024*1024)throw Error(tr('reader_pdf_text_limit'));
        const at=text.toLocaleLowerCase().indexOf(needle);
        if(at>=0){onResult({index:i,text:text.slice(Math.max(0,at-60),at+needle.length+100)});if(++hits>=100)break;}
        if(p!==page)p.cleanup();await frame();
      }
    },
  };
  reader.pristine.set(doc,doc.body.cloneNode(true));
  doc.addEventListener('contextmenu',e=>e.preventDefault());
  for(const type of ['touchstart','touchmove','touchend'])doc.addEventListener(type,e=>{e.preventDefault();e.stopImmediatePropagation();},{capture:true,passive:false});
  const point=e=>({x:e.clientX,y:e.clientY});
  doc.addEventListener('pointerdown',e=>{
    if(e.pointerType!=='touch'||reader.navigationLocked||reader.busy||reader.turning)return;
    e.preventDefault();pointers.set(e.pointerId,point(e));clearTimeout(hold);
    if(pointers.size!==1){gesture=null;return;}
    gesture={id:e.pointerId,...point(e),startX:x,startY:y,moved:false};
    const initial=gesture;
    hold=setTimeout(()=>{
      if(gesture!==initial||initial.moved||pointers.size!==1||reader.navigationLocked)return;
      const anchor=anchorAt(initial.x,initial.y);gesture=null;pointers.clear();
      if(anchor)reader.emit('documentcontext',{anchor,doc,target:canvas});
    },450);
  });
  doc.addEventListener('pointermove',e=>{
    if(!pointers.has(e.pointerId))return;e.preventDefault();
    const before=[...pointers.values()],old=pointers.get(e.pointerId),next=point(e);pointers.set(e.pointerId,next);
    if(gesture&&Math.hypot(next.x-gesture.x,next.y-gesture.y)>10){gesture.moved=true;clearTimeout(hold);}
    if(pointers.size===1){x+=next.x-old.x;y+=next.y-old.y;position();}
    else if(pointers.size===2){
      const after=[...pointers.values()],dist=p=>Math.hypot(p[1].x-p[0].x,p[1].y-p[0].y),mid=p=>({x:(p[0].x+p[1].x)/2,y:(p[0].y+p[1].y)/2});
      const a=mid(before),b=mid(after),factor=dist(before)>0?dist(after)/dist(before):1;
      const nextZoom=Math.min(8,Math.max(1,zoom*factor)),ratio=nextZoom/zoom;
      x=b.x-(a.x-x)*ratio;y=b.y-(a.y-y)*ratio;zoom=nextZoom;scale*=ratio;position();
    }
  });
  const up=e=>{
    clearTimeout(hold);const had=pointers.delete(e.pointerId);if(!had)return;
    const g=gesture;gesture=null;
    if(!pointers.size){
      const dx=g?e.clientX-g.x:0,dy=g?e.clientY-g.y:0;
      if(e.type==='pointerup'&&g&&zoom===1&&fit==='page'&&Math.abs(dx)>60&&Math.abs(dx)>Math.abs(dy)*1.5)void reader.turn(dx<0?1:-1).catch(e=>reader.emit('error',e));
      else void paint().then(()=>reader.emit('page',reader.lastPage)).catch(e=>reader.emit('error',e));
    }
  };
  for(const type of ['pointerup','pointercancel'])doc.addEventListener(type,up);
  await goTo({index:Number.isInteger(saved.location?.section)?Math.min(pdf.numPages-1,Math.max(0,saved.location.section)):0});
}
