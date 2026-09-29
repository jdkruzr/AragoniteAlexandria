import {test,expect} from '@playwright/test';
import {pdfFixture} from './pdf-fixture.js';

async function ready(page,password=null,options={}) {
  await page.route('**/fixture.pdf',route=>route.fulfill({contentType:'application/pdf',body:pdfFixture(password,options)}));
  await page.addInitScript(()=>{
    window.calls=[];window.notes=[];window.ForestRead={postMessage(data){const r=JSON.parse(data);calls.push(r);let result=null;
      if(r.action==='list')result={books:[],resumeBook:'b'.repeat(64)};
      if(r.action==='open')result={book:r.book,title:'PDF Test',token:'lease',url:'/fixture.pdf',mediaType:'application/pdf'};
      if(r.action==='annotations')result={annotations:notes,next:null};
      if(r.action==='selectionCommit'){result={id:'pdf-note',status:'READY',width:10000,height:r.height,inputHash:'hash',hasInk:false,highlightPresent:false,anchor:r.anchor};notes.push(result);}
      if(r.action==='editToolsState')result={pen:'FOUNTAIN',width:35,erasing:false,widths:{}};
      queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,result})}));
    }};
  });
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  if(password===null)await page.waitForFunction(()=>typeof forestReadOpen==='function'&&forestReadState().book);
}
test('fixed PDF pages preserve aspect, show actual progress, navigate outline and search extracted text',async({page})=>{
  await ready(page);
  await expect(page.locator('#page')).toHaveText('Pg. 1');await expect(page.locator('#progressPages')).toHaveText('1/2');
  const shape=await page.evaluate(()=>{const c=document.querySelector('.pdfRenderer iframe').contentDocument.querySelector('.pdfPage'),r=c.getBoundingClientRect();return {ratio:r.width/r.height,width:c.naturalWidth,height:c.naturalHeight};});
  expect(shape.ratio).toBeCloseTo(.6,4);expect(shape.width*shape.height).toBeLessThan(4200000);
  expect(shape.width).toBeGreaterThan(0);expect(shape.height).toBeGreaterThan(0);
  await expect(page.frameLocator('.pdfRenderer iframe').locator('.pdfPage')).toBeVisible();
  // Geometry and a nonempty canvas buffer alone missed the Go's blank display.
  // Check actual composited pixels, not just the PDF renderer's backing buffer.
  const pixels=await page.frameLocator('.pdfRenderer iframe').locator('.pdfPage').screenshot();
  const dark=await page.evaluate(async bytes=>{
    const image=await createImageBitmap(new Blob([new Uint8Array(bytes)],{type:'image/png'}));
    const canvas=document.createElement('canvas');canvas.width=image.width;canvas.height=image.height;
    const context=canvas.getContext('2d');context.drawImage(image,0,0);image.close();
    const rgba=context.getImageData(0,0,canvas.width,canvas.height).data;
    let count=0;for(let i=0;i<rgba.length;i+=4)if(rgba[i]<100&&rgba[i+3]>0)count++;
    return count;
  },[...pixels]);
  expect(dark).toBeGreaterThan(100);
  await page.locator('#contents').click();await page.getByRole('button',{name:'Marmalade Chapter',exact:true}).click();
  await expect(page.locator('#page')).toHaveText('Pg. 2');
  await page.locator('#reading').click();await page.getByLabel('Find In PDF',{exact:true}).fill('PANCAKES');
  await page.getByRole('button',{name:'Search',exact:true}).click();await page.getByRole('button',{name:/Page 1 — NO PANCAKES/}).click();
  await expect(page.locator('#page')).toHaveText('Pg. 1');
  await page.locator('#reading').click();await page.getByRole('button',{name:'Fit Width',exact:true}).click();
  await expect.poll(()=>page.evaluate(()=>document.querySelector('.pdfRenderer iframe').contentDocument.querySelector('.pdfPage').getBoundingClientRect().width)).toBeCloseTo((await page.locator('#reader').boundingBox()).width,1);
});
test('password flow retries without exposing the password to native storage or changing original bytes',async({page})=>{
  await ready(page,'secret');await expect(page.locator('#pdfPassword')).toBeVisible();
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='readerPrompt').map(c=>c.active))).toEqual([true]);
  await page.locator('#pdfPassword').getByLabel('PDF Password',{exact:true}).fill('wrong');await page.getByRole('button',{name:'Unlock PDF',exact:true}).click();
  await expect(page.locator('#pdfPassword')).toContainText('Incorrect password. Try again.');
  await page.locator('#pdfPassword').getByLabel('PDF Password',{exact:true}).fill('secret');await page.getByRole('button',{name:'Unlock PDF',exact:true}).click();
  await page.waitForFunction(()=>typeof forestReadOpen==='function'&&forestReadState().book);
  expect(await page.evaluate(()=>JSON.stringify(calls))).not.toContain('secret');await expect(page.locator('#pdfPassword input')).toHaveValue('');
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='readerPrompt').map(c=>c.active))).toEqual([true,false,true,false]);
});
for(const [width,height,direction] of [[320,800,'ltr'],[720,1000,'ltr'],[320,360,'rtl']]) {
  test(`password form has breathing room and reachable actions at ${width}×${height} ${direction}`,async({page})=>{
    await page.setViewportSize({width,height});await ready(page,'secret');
    const dialog=page.getByRole('dialog',{name:'PDF Password',exact:true});
    await expect(dialog).toBeVisible();
    await dialog.evaluate((el,dir)=>{el.dir=dir;},direction);
    await expect(dialog.locator('#pdfPasswordHint')).toHaveText('Enter the password to open this PDF.');
    await expect(dialog.locator('.menuFormHelp')).toHaveText('The password is not saved or synced. PDF encryption does not protect your separate annotations or backups.');
    const layout=await dialog.evaluate(el=>{
      const r=el.getBoundingClientRect(),input=el.querySelector('input').getBoundingClientRect();
      const actions=[...el.querySelectorAll('.menuFormActions button')].map(b=>b.getBoundingClientRect());
      return {overflow:el.scrollWidth>el.clientWidth,left:r.left,right:r.right,
        insets:[...el.querySelectorAll('.menuHeading,.menuFormBody>*:not(.menuFormActions)'),...el.querySelectorAll('.menuFormActions button')].map(e=>{
          const b=e.getBoundingClientRect();return [b.left-r.left,r.right-b.right];
        }),inputGap:actions[0].top-input.bottom,
        actionGap:Math.max(actions[1].left-actions[0].right,actions[0].left-actions[1].right),
        buttonHeights:actions.map(b=>b.height)};
    });
    expect(layout.overflow).toBe(false);expect(layout.left).toBeGreaterThanOrEqual(6);expect(layout.right).toBeLessThanOrEqual(width-6);
    // Heading is a full-width divider; the editable body stays inset from it.
    for(const gaps of layout.insets.slice(1))for(const gap of gaps)expect(gap).toBeGreaterThanOrEqual(15);
    expect(layout.inputGap).toBeGreaterThanOrEqual(12);expect(layout.actionGap).toBeGreaterThanOrEqual(12);
    for(const h of layout.buttonHeights)expect(h).toBeGreaterThanOrEqual(44);
    const cancel=dialog.getByRole('button',{name:'Cancel Edit',exact:true});
    await cancel.scrollIntoViewIfNeeded();await expect(cancel).toBeInViewport();
    await cancel.click();await expect(page.locator('#shelves')).toBeVisible();
  });
}
test('rotated scanned PDF accepts a page-relative sticky without selectable text',async({page})=>{
  await ready(page,null,{rotated:true,scanned:true});
  await page.evaluate(()=>{
    const doc=document.querySelector('.pdfRenderer iframe').contentDocument,c=doc.querySelector('.pdfPage'),r=c.getBoundingClientRect();
    const args={bubbles:true,pointerType:'touch',pointerId:1,clientX:r.x+r.width*.25,clientY:r.y+r.height*.75};
    c.dispatchEvent(new PointerEvent('pointerdown',args));window.releasePdfHold=()=>c.dispatchEvent(new PointerEvent('pointerup',args));
  });
  await page.waitForTimeout(550);await page.evaluate(()=>releasePdfHold());
  await expect(page.getByRole('button',{name:'Zoom Image',exact:true})).toHaveCount(0);
  await page.getByRole('button',{name:'Add Sticky Note',exact:true}).click();await page.waitForFunction(()=>forestReadState().editAttached);
  const anchor=await page.evaluate(()=>notes[0].anchor);
  expect(anchor.target.type).toBe('page');expect(anchor.target.x).toBeCloseTo(750000,-2);expect(anchor.target.y).toBeCloseTo(750000,-2);
  await page.locator('#finishInk').click();await page.waitForFunction(()=>!forestReadState().editing);
  await page.getByRole('button',{name:'Close Sticky Note',exact:true}).click();await expect(page.locator('.stickyMarker')).toHaveCount(1);
});

test('cancelling a PDF password returns to Library instead of hanging startup',async({page})=>{
  await ready(page,'secret');await expect(page.locator('#pdfPassword')).toBeVisible();
  await page.locator('#pdfPassword').getByRole('button',{name:'Cancel Edit',exact:true}).click();
  await page.waitForFunction(()=>typeof forestReadOpen==='function');await expect(page.locator('#shelves')).toBeVisible();
  expect(await page.evaluate(()=>forestReadState().book)).toBeNull();
});

test('Android Back cancels the PDF password prompt and releases the native prompt state',async({page})=>{
  await ready(page,'secret');await expect(page.locator('#pdfPassword')).toBeVisible();
  await page.evaluate(()=>forestReadCancelPrompt());
  await expect(page.locator('#shelves')).toBeVisible();
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='readerPrompt').map(c=>c.active))).toEqual([true,false]);
  expect(await page.locator('#pdfPassword input').inputValue()).toBe('');
});

test('two-finger PDF zoom preserves aspect and page count without opening the hold menu',async({page})=>{
  await ready(page);
  const size=()=>page.evaluate(()=>{const r=document.querySelector('.pdfRenderer iframe').contentDocument.querySelector('.pdfPage').getBoundingClientRect();return {width:r.width,height:r.height};});
  const before=await size();
  await page.evaluate(()=>{
    const doc=document.querySelector('.pdfRenderer iframe').contentDocument,c=doc.querySelector('.pdfPage');
    const emit=(type,id,x)=>c.dispatchEvent(new PointerEvent(type,{bubbles:true,pointerType:'touch',pointerId:id,clientX:x,clientY:250}));
    emit('pointerdown',1,200);emit('pointerdown',2,300);emit('pointermove',2,400);emit('pointerup',1,200);emit('pointerup',2,400);
  });
  await expect.poll(async()=>(await size()).width).toBeCloseTo(before.width*2,0);
  const after=await size();expect(after.width/after.height).toBeCloseTo(.6,4);
  await expect(page.locator('#documentContext')).toBeHidden();await expect(page.locator('#progressPages')).toHaveText('1/2');
});
