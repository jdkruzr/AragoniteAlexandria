import {test,expect} from '@playwright/test';

async function ready(page,seed=[]) {
  await page.addInitScript(seed=>{
    window.calls=[];window.notes=seed;window.ForestRead={postMessage(data){
      const r=JSON.parse(data);calls.push(r);let result=null;
      if(r.action==='list')result={books:[],resumeBook:'a'.repeat(64)};
      if(r.action==='open')result={book:r.book,title:'Sticky Test',token:'lease',url:'/readerlab/fixtures/unpleasant.epub',mediaType:'application/epub+zip'};
      if(r.action==='annotations')result={annotations:notes,next:null};
      if(r.action==='browseAnnotations')result={entries:notes.map(annotation=>({annotation,recognized:'Image sticky',recognitionAvailable:true})),scanned:notes.length,unavailable:0,next:null};
      if(r.action==='selectionCommit') {
        result={id:`sticky-${r.command}`,status:'READY',width:10000,height:r.height,inputHash:'ink',hasInk:false,highlightPresent:false,anchor:r.anchor};notes.push(result);
      }
      if(r.action==='editBegin')window.editId=r.annotation;
      if(r.action==='editEnd'&&window.refuseEditEnd){window.refuseEditEnd--;queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,error:'Reader action failed'})}));return;}
      if(r.action==='editEnd'&&r.cancel)notes=notes.filter(a=>a.id!==editId);
      if(r.action==='editToolsState')result={pen:'FOUNTAIN',width:35,erasing:false,widths:{}};
      if(r.action==='deleteAnnotation')notes=notes.filter(a=>a.id!==r.annotation);
      if(r.action==='editMenuPrepare') {
        const c=document.createElement('canvas');c.width=10;c.height=10;
        const box=document.querySelector('.stickyInk').getBoundingClientRect();result={image:c.toDataURL(),x:box.x,y:box.y,width:box.width,height:box.height};
      }
      if(r.action==='editResize') {const a=notes.find(a=>a.id===editId);a.height=r.height;result=a;}
      if(r.action==='adjustHighlight') {
        const a=notes.find(a=>a.id===r.annotation);a.anchor=r.anchor;result=a;
        if(window.loseMoveReply){window.loseMoveReply=false;queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,error:'Move reply lost'})}));return;}
      }
      queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,result})}));
    }};
  },seed);
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  await page.waitForFunction(()=>typeof forestReadOpen==='function' && forestReadState().book && !forestReadState().opening);
}
async function hold(page,move=false,second=false,paragraph=0) {
  await page.evaluate(({move,second,paragraph})=>{
    const doc=document.querySelector('foliate-paginator').getContents()[0].doc;
    const p=doc.querySelectorAll('p')[paragraph],walker=doc.createTreeWalker(p,NodeFilter.SHOW_TEXT),node=walker.nextNode();
    const r=doc.createRange();r.setStart(node,1);r.setEnd(node,2);const box=r.getBoundingClientRect();
    const emit=(type,id,x=box.x+2)=>p.dispatchEvent(new PointerEvent(type,{bubbles:true,pointerType:'touch',pointerId:id,button:0,clientX:x,clientY:box.y+box.height/2}));
    emit('pointerdown',1);if(move)emit('pointermove',1,box.x+25);if(second)emit('pointerdown',2);
    window.releaseHold=()=>{emit('pointerup',1);if(second)emit('pointerup',2);};
  },{move,second,paragraph});
  await page.waitForTimeout(550);await page.evaluate(()=>releaseHold());
}
const geometry=page=>page.evaluate(()=>{
  const renderer=document.querySelector('foliate-paginator'),doc=renderer.getContents()[0].doc;
  return {pages:renderer.pages,text:doc.body.textContent,rect:[...doc.querySelectorAll('p')].slice(0,3).map(e=>{const r=e.getBoundingClientRect();return [r.x,r.y,r.width,r.height];}),slots:doc.querySelectorAll('[data-annotation]').length};
});

test('annotation browser navigates to an image late in the chapter before opening its sticky',async({page})=>{
  await ready(page,[{id:'image-note',status:'READY',width:10000,height:1000,inputHash:'ink',hasInk:false,highlightPresent:false,
    anchor:{version:2,presentation:'sticky',section:0,start:0,end:0,quote:'',prefix:'',suffix:'',target:{type:'image',index:0}}}]);
  await page.locator('#contents').click();await page.getByRole('tab',{name:'Annotations',exact:true}).click();
  await page.locator('.annotationJump').click();await expect(page.locator('.stickyCard')).toBeVisible();
  await page.getByRole('button',{name:'Close Sticky Note',exact:true}).click();
  await expect(page.locator('.stickyMarker')).toHaveCount(1);
  const visible=await page.evaluate(()=>{
    const renderer=document.querySelector('foliate-paginator'),doc=renderer.getContents()[0].doc;
    const r=doc.querySelector('img').getBoundingClientRect();
    // The iframe spans the entire paginated chapter. Its clientWidth is NOT the
    // visible page width; translate into host coordinates and clip to the reader.
    const frame=doc.defaultView.frameElement.getBoundingClientRect(),view=renderer.getBoundingClientRect();
    return Math.min(r.right+frame.x,view.right)-Math.max(r.left+frame.x,view.left)>20
      &&Math.min(r.bottom+frame.y,view.bottom)-Math.max(r.top+frame.y,view.top)>20;
  });expect(visible).toBe(true);
});

test('finger hold creates a floating native ink card without moving book text; resize, finish and delete',async({page})=>{
  await ready(page);const before=await geometry(page);
  await hold(page);await expect(page.locator('#documentContext')).toBeVisible();
  await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();
  await page.waitForFunction(()=>forestReadState().editAttached);
  await expect(page.locator('.stickyCard')).toBeVisible();
  expect(await geometry(page)).toEqual(before);
  expect(await page.evaluate(()=>calls.find(c=>c.action==='selectionCommit').anchor)).toMatchObject({version:2,presentation:'sticky',target:{type:'text'}});
  await page.locator('#spaceMenu').click();await page.locator('#height').fill('5000');await page.locator('#applySpace').click();
  await page.waitForFunction(()=>calls.some(c=>c.action==='editResize'));
  expect(await geometry(page)).toEqual(before);
  await page.locator('#finishInk').click();await page.waitForFunction(()=>!forestReadState().editing);
  await page.getByRole('button',{name:'Close Sticky Note',exact:true}).click();
  await expect(page.locator('.stickyMarker')).toHaveCount(1);
  await page.locator('.stickyMarker').click();await expect(page.locator('.stickyCard')).toBeVisible();
  await page.getByRole('button',{name:'Delete Sticky Note',exact:true}).click();
  await page.locator('#documentContext').getByRole('button',{name:'Delete Sticky Note',exact:true}).click();
  await expect(page.locator('.stickyCard')).toBeHidden();await expect(page.locator('.stickyMarker')).toHaveCount(0);
  expect(await geometry(page)).toEqual(before);
});
test('movement and second contact cancel hold; cancelling creation leaves no sticky',async({page})=>{
  await ready(page);await hold(page,true);await expect(page.locator('#documentContext')).toBeHidden();
  await hold(page,false,true);await expect(page.locator('#documentContext')).toBeHidden();
  await hold(page);await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();
  await page.waitForFunction(()=>forestReadState().editAttached);
  await page.locator('#cancelInk').click();await page.waitForFunction(()=>!forestReadState().editing);
  await expect(page.locator('.stickyCard')).toBeHidden();expect(await page.evaluate(()=>notes)).toEqual([]);
});

test('moving a sticky retries the same command and preserves its ink and geometry',async({page})=>{
  await ready(page);await hold(page);await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();
  await page.waitForFunction(()=>forestReadState().editAttached);await page.locator('#finishInk').click();await page.waitForFunction(()=>!forestReadState().editing);
  const before=await page.evaluate(()=>structuredClone(notes[0]));
  await page.getByRole('button',{name:'Move Sticky Note',exact:true}).click();await hold(page);
  await page.getByRole('button',{name:'Cancel Move',exact:true}).click();
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='adjustHighlight'))).toHaveLength(0);
  await page.locator('.stickyMarker').click();await page.getByRole('button',{name:'Move Sticky Note',exact:true}).click();
  await hold(page,false,false,1);await page.evaluate(()=>window.loseMoveReply=true);
  await page.getByRole('button',{name:'Move Sticky Here',exact:true}).click();await expect(page.locator('#documentContext')).toContainText('Move reply lost');
  await page.getByRole('button',{name:'Move Sticky Here',exact:true}).click();await expect(page.locator('.stickyCard')).toBeVisible();
  const after=await page.evaluate(()=>notes[0]);expect(after).toMatchObject({id:before.id,inputHash:before.inputHash,width:before.width,height:before.height});
  expect(after.anchor).not.toEqual(before.anchor);
  const commands=await page.evaluate(()=>calls.filter(c=>c.action==='adjustHighlight').map(c=>c.command));expect(commands).toHaveLength(2);expect(new Set(commands).size).toBe(1);
});

test('a second Finish tap joins the first instead of failing on the closed edit',async({page})=>{
  await ready(page);await hold(page);await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();
  await page.waitForFunction(()=>forestReadState().editAttached);
  // E-ink feedback is late, so a second tap can land while the first finish is still awaiting.
  await page.evaluate(()=>{const b=document.getElementById('finishInk');b.click();b.click();});
  await page.waitForFunction(()=>!forestReadState().editing);
  await page.waitForTimeout(200);
  await expect(page.locator('#status')).not.toContainText('Cannot read');
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='editDetach').length)).toBe(1);
});

test('touch taps reach an open sticky card: Close, then its marker reopens it',async({browser})=>{
  // Mouse clicks bypass TouchEvents; the reader's navigation guard cancelled real touches on the
  // open card (navigation is locked while a sticky is open), so no button on it could be tapped.
  const context=await browser.newContext({hasTouch:true});const page=await context.newPage();
  try {
    await ready(page);
    await hold(page);await expect(page.locator('#documentContext')).toBeVisible();
    await page.getByRole('button',{name:'Add Sticky Note',exact:true}).tap();
    await page.waitForFunction(()=>forestReadState().editAttached);
    await page.locator('#finishInk').tap();await page.waitForFunction(()=>!forestReadState().editing);
    await expect(page.locator('.stickyCard')).toBeVisible();
    await page.getByRole('button',{name:'Close Sticky Note',exact:true}).tap();
    await expect(page.locator('.stickyCard')).toBeHidden();
    await expect(page.locator('.stickyMarker')).toHaveCount(1);
    await page.locator('.stickyMarker').tap();await expect(page.locator('.stickyCard')).toBeVisible();
  } finally {await context.close();}
});

// Hold at a point relative to paragraph `paragraph`'s first line; resolves with the committed anchor.
async function holdNear(page,paragraph,dx,dy) {
  const before=await page.evaluate(()=>calls.filter(c=>c.action==='selectionCommit').length);
  await page.evaluate(({paragraph,dx,dy})=>{
    const doc=document.querySelector('foliate-paginator').getContents()[0].doc;
    const p=doc.querySelectorAll('p')[paragraph],box=p.getClientRects()[0];
    const x=box.left+dx,y=box.top+dy,target=doc.elementFromPoint(x,y)??doc.body;
    const emit=type=>target.dispatchEvent(new PointerEvent(type,{bubbles:true,pointerType:'touch',pointerId:7,button:0,clientX:x,clientY:y}));
    emit('pointerdown');window.releaseHold=()=>emit('pointerup');
  },{paragraph,dx,dy});
  await page.waitForTimeout(550);await page.evaluate(()=>releaseHold());
  await expect(page.locator('#documentContext')).toBeVisible();
  await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();
  await page.waitForFunction(n=>calls.filter(c=>c.action==='selectionCommit').length>n,before);
  const anchor=await page.evaluate(()=>calls.filter(c=>c.action==='selectionCommit').at(-1).anchor);
  await page.locator('#cancelInk').click();await page.waitForFunction(()=>!forestReadState().editing);
  return anchor;
}

test('holds in the margin, between paragraphs or beside the text anchor to the nearest word',async({page})=>{
  await ready(page);
  const text=await page.evaluate(()=>document.querySelector('foliate-paginator').getContents()[0].doc.body.textContent.replace(/\s+/g,''));
  for(const [paragraph,dx,dy] of [[0,-14,6],[1,24,-10],[0,-40,40]]) {
    const anchor=await holdNear(page,paragraph,dx,dy);
    expect(anchor.target,`hold ${paragraph},${dx},${dy}`).toEqual({type:'text'});
    expect(anchor.quote.trim().length).toBeGreaterThan(0);
    expect(text).toContain(anchor.quote.replace(/\s+/g,''));
  }
});

test('after a refused Finish, both Cancel and Retry still end the edit',async({page})=>{
  await ready(page);
  for(const way of ['cancel','retry']) {
    await hold(page,false,false,way==='cancel'?0:1);await expect(page.locator('#documentContext')).toBeVisible();
    await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();
    await page.waitForFunction(()=>forestReadState().editAttached);
    await page.evaluate(()=>window.refuseEditEnd=1);
    await page.locator('#finishInk').click();
    await expect(page.locator('#retryInk')).toBeVisible();
    expect(await page.evaluate(()=>forestReadState().editing)).toBeTruthy();
    await page.locator(way==='cancel'?'#cancelInk':'#retryInk').click();
    await page.waitForFunction(()=>!forestReadState().editing);
    const ends=await page.evaluate(()=>calls.filter(c=>c.action==='editEnd').map(c=>c.cancel));
    expect(ends.at(-1)).toBe(way==='cancel');
    if(way==='retry') expect(await page.evaluate(()=>calls.at(-1).action==='refresh'||calls.some(c=>c.action==='editRetry'))).toBe(true);
    if(way==='retry') await page.getByRole('button',{name:'Close Sticky Note',exact:true}).click();
  }
});
