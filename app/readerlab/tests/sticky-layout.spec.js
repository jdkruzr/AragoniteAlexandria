import {test,expect} from '@playwright/test';

async function overlay(page,positions,height=1000) {
  await page.goto('http://127.0.0.1:4173/readerlab/index.html');
  await page.evaluate(async({positions,height})=>{
    const {createStickyOverlay}=await import('/readerlab/sticky-overlay.js');
    const host=document.createElement('div');host.style.cssText='position:fixed;left:10px;top:60px;width:300px;height:260px;background:white';document.body.append(host);
    const doc=document;
    const annotations=positions.map(([x,y],i)=>({id:`note-${i}`,width:10000,height,anchor:{version:2,presentation:'sticky',section:0,target:{type:'page',x,y}}}));
    const reader={host,doc,annotations,index:0,bookHash:'fixture',editingId:null,
      resolveAnnotation:()=>({status:'resolved'}),pdf:{anchorRect:a=>a.target},
      reportRects(){window.overlay?.update();},emit(){},slotRect(){}};
    window.fixtureReader=reader;
    window.overlay=createStickyOverlay(reader,{edit(){},correct(){},move(){},remove(){},report(){}});
    overlay.update();
  },{positions,height});
}

test('crowded sticky markers at the lower edge all stay visible and individually reachable',async({page})=>{
  await overlay(page,Array.from({length:12},()=>[285,248]));
  const boxes=await page.locator('.stickyMarker').evaluateAll(nodes=>nodes.map(n=>n.getBoundingClientRect().toJSON()));
  for(let i=0;i<boxes.length;i++) {
    const box=boxes[i];expect(box.left).toBeGreaterThanOrEqual(10);expect(box.right).toBeLessThanOrEqual(310);
    expect(box.top).toBeGreaterThanOrEqual(60);expect(box.bottom).toBeLessThanOrEqual(320);
    for(const other of boxes.slice(0,i))expect(box.right<=other.left||other.right<=box.left||box.bottom<=other.top||other.bottom<=box.top).toBe(true);
    await page.locator(`[data-sticky="note-${i}"]`).click();
    await expect(page.locator('.stickyInk')).toHaveAttribute('data-annotation',`note-${i}`);
    await page.getByRole('button',{name:'Close Sticky Note',exact:true}).click();
  }
});

test('very tall sticky pages cover every ink coordinate and lock controls during editing',async({page})=>{
  await overlay(page,[[30,30]],60000);await page.locator('.stickyMarker').click();
  let end=0,count=0;
  while(await page.getByRole('button',{name:'Next Writing Area',exact:true}).isEnabled()) {
    const slice=await page.locator('.stickyInk').evaluate(el=>({start:Number(el.dataset.start),end:Number(el.dataset.end)}));
    expect(slice.start).toBeCloseTo(end,5);expect(slice.end).toBeGreaterThan(end);end=slice.end;
    await page.getByRole('button',{name:'Next Writing Area',exact:true}).click();expect(++count).toBeLessThan(50);
  }
  expect(Number(await page.locator('.stickyInk').getAttribute('data-end'))).toBe(60000);
  await page.getByRole('button',{name:'Previous Writing Area',exact:true}).click();
  expect(Number(await page.locator('.stickyInk').getAttribute('data-start'))).toBeLessThan(end);
  await page.evaluate(()=>{fixtureReader.editingId='note-0';overlay.update();});
  for(const name of ['Previous Writing Area','Next Writing Area','Close Sticky Note','Move Sticky Note'])await expect(page.getByRole('button',{name,exact:true})).toBeDisabled();
});

test('a full marker grid groups overflow into an explicit note picker',async({page})=>{
  await overlay(page,Array.from({length:80},()=>[285,248]));
  const total=await page.locator('.stickyMarker').evaluateAll(nodes=>nodes.reduce((n,b)=>n+(Number(b.textContent)||1),0));
  expect(total).toBe(80);expect(await page.locator('.stickyMarker').count()).toBeLessThan(80);
  const group=page.locator('.stickyMarker').filter({hasText:/^\d+$/}).first(),count=Number(await group.textContent());
  await group.click();await expect(page.locator('.stickyPicker')).toBeVisible();
  await expect(page.locator('.stickyPicker button')).toHaveCount(count+1);
  await page.locator('.stickyPicker button').last().click();
  await expect(page.locator('.stickyPicker')).toBeHidden();await expect(page.locator('.stickyCard')).toBeVisible();
});
