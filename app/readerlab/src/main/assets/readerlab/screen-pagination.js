import { Reader } from './reader.js';

const yieldFrame=()=>new Promise(resolve=>setTimeout(resolve,30));
const deadline=(promise,ms)=>new Promise((resolve,reject)=>{
  const timer=setTimeout(()=>reject(Error('Pagination Timed Out')),ms);
  promise.then(value=>{clearTimeout(timer);resolve(value);},error=>{clearTimeout(timer);reject(error);});
});
export function pageProgress(counts,index,fraction=0) {
  if(!counts?.length || counts.some(n=>!Number.isInteger(n)||n<0) || !counts[index])return null;
  const total=counts.reduce((a,b)=>a+b,0);
  const local=Math.max(0,Math.min(counts[index]-1,Math.round(fraction*counts[index])));
  const page=counts.slice(0,index).reduce((a,b)=>a+b,0)+local+1;
  return {page,total,percent:Math.round(page/total*100),remaining:total-page};
}

/** Exact layout, not a character-count estimate. A separate invisible renderer uses
 * the same compositor and dimensions, one chapter at a time. Its archive/resources
 * are independent so unloading a measured chapter cannot invalidate the visible one.
 * DOM layout must run in WebView; archive work retains the existing worker path. */
export function setupScreenPagination(reader,{changed,blocked=()=>false}) {
  let key,counts=null,state='idle',generation=0,timer,job=null;
  const fingerprint=()=>reader.book ? JSON.stringify([reader.bookHash,reader.host.clientWidth,reader.host.clientHeight,reader.prefs,
    reader.annotations.map(a=>[a.id,a.anchor,a.width,a.height])]) : null;
  function publish() {changed({state,counts,progress:pageProgress(counts,reader.index,reader.lastPage?.fraction??0)});}
  async function measure(epoch) {
    if(epoch!==generation)return;
    if(job || blocked() || reader.busy || reader.opening || reader.navigationLocked) {timer=setTimeout(()=>measure(epoch),300);return;}
    const file=reader.file,hash=reader.bookHash,width=reader.host.clientWidth,height=reader.host.clientHeight;
    if(!file || width<=0 || height<=0)return;
    const host=document.createElement('div');host.setAttribute('aria-hidden','true');
    host.dataset.paginationMeasurement='';
    host.style.cssText=`position:fixed;left:-100000px;top:0;width:${width}px;height:${height}px;visibility:hidden;pointer-events:none;contain:strict`;
    document.body.append(host);
    const measurement=new Reader(host);job=measurement;
    const live=()=>epoch===generation && reader.bookHash===hash;
    try {
      await deadline(measurement.open(file,{annotations:reader.annotations,prefs:reader.prefs},{hash}),30000);
      const next=Array(measurement.book.sections.length).fill(0);
      for(let index=0;index<next.length;index++) {
        if(!live())return;
        while(blocked() || reader.busy || reader.navigationLocked) {await yieldFrame();if(!live())return;}
        if(measurement.book.sections[index].linear==='no')continue;
        await yieldFrame();if(!live())return;
        await deadline(measurement.goTo({section:index,offset:0}),30000);
        await deadline(Promise.all([measurement.doc.fonts?.ready,
          ...[...measurement.doc.images].map(image=>image.decode().catch(()=>{}))]),30000);
        await deadline(measurement.reflow({section:index,offset:0}),30000);
        if(!live())return;
        next[index]=Math.max(1,measurement.renderer.pages-2);
      }
      if(live()) {counts=next;state='ready';publish();}
    } catch {if(live()) {state='unavailable';publish();}}
    finally {measurement.dispose();host.remove();if(job===measurement)job=null;}
  }
  function update() {
    if(reader.pdf) {
      generation++;clearTimeout(timer);key=null;counts=Array(reader.pdf.pages).fill(1);state='ready';publish();return;
    }
    const next=fingerprint();
    if(next!==key) {
      key=next;counts=null;generation++;clearTimeout(timer);
      state=next?'calculating':'idle';const epoch=generation;
      if(next)timer=setTimeout(()=>measure(epoch),500);
    }
    publish();
  }
  reader.addEventListener('opened',update);reader.addEventListener('layout',update);
  reader.addEventListener('page',publish);
  const resize=new ResizeObserver(update);resize.observe(reader.host);
  window.addEventListener('pagehide',()=>{generation++;clearTimeout(timer);resize.disconnect();});
  return {update,state:()=>({state,counts,progress:pageProgress(counts,reader.index,reader.lastPage?.fraction??0)})};
}
