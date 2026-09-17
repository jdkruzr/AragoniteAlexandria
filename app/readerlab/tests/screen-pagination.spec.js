import {test,expect} from '@playwright/test';

async function open(page) {
  await page.addInitScript(()=>{
    window.calls=[];
    window.ForestRead={postMessage(data) {
      const r=JSON.parse(data);calls.push(r);let result=null;
      if(r.action==='list')result={books:[],resumeBook:'a'.repeat(64)};
      if(r.action==='settingsConfig')result={enabled:true,label:'Settings'};
      if(r.action==='open')result={book:r.book,title:'Pagination',token:'lease',url:'/readerlab/fixtures/unpleasant.epub',mediaType:'application/epub+zip'};
      if(r.action==='annotations')result={annotations:[],next:null};
      queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,result})}));
    }};
  });
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  await page.waitForFunction(()=>typeof forestReadOpen==='function');
  await page.waitForFunction(()=>forestReadPagination().state==='ready');
}

test('screen-page arithmetic counts chapters and caps the last page',async({page})=>{
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  const values=await page.evaluate(async()=>{
    const {pageProgress}=await import('/readerlab/screen-pagination.js');
    return [pageProgress([3,0,7],2,0),pageProgress([3,0,7],2,1),pageProgress(null,0),pageProgress([3,0,7],1)];
  });
  expect(values).toEqual([{page:4,total:10,percent:40,remaining:6},{page:10,total:10,percent:100,remaining:0},null,null]);
});

test('whole-book pagination is isolated, toggles remaining, and recalculates after Apply',async({page})=>{
  await open(page);
  const initial=await page.evaluate(()=>({state:forestReadState(),pagination:forestReadPagination(),opens:calls.filter(r=>r.action==='open').length}));
  expect(initial.pagination.progress.total).toBeGreaterThan(1);
  expect(initial.state.index).toBe(0);
  expect(initial.opens).toBe(1);
  await expect(page.locator('#page')).toHaveText('Ch. 1');
  await expect(page.locator('#progressPercent')).toContainText('Comp.');
  await page.locator('#bookProgress').click();
  await expect(page.locator('#progressPercent')).toContainText('Rem.');
  await page.locator('#reading').click();
  await page.locator('#fontSize').fill('42');
  expect(await page.evaluate(()=>forestReadPagination().progress.total)).toBe(initial.pagination.progress.total);
  await page.locator('#apply').click();
  await page.waitForFunction(()=>forestReadPagination().state==='ready' && forestReadState().prefs.fontSize===42);
  await expect.poll(()=>page.evaluate(()=>forestReadPagination().progress?.total??0)).toBeGreaterThan(initial.pagination.progress.total);
  expect(await page.evaluate(()=>forestReadState().index)).toBe(0);
  await expect(page.locator('[data-pagination-measurement]')).toHaveCount(0);
});

test('compact reader toolbar fits at phone width and resize invalidates page counts',async({page})=>{
  await open(page);
  const total=await page.evaluate(()=>forestReadPagination().progress.total);
  await page.setViewportSize({width:360,height:760});
  await page.waitForFunction(()=>forestReadPagination().state==='ready');
  await expect.poll(()=>page.evaluate(()=>forestReadPagination().progress?.total??0)).toBeGreaterThan(total);
  const boxes=await page.locator('#library,#contents,#prev,#page,#next,#reading,#bookProgress,#appSettings').evaluateAll(nodes=>nodes.map(n=>{
    const r=n.getBoundingClientRect();return {id:n.id,left:r.left,right:r.right,top:r.top,bottom:r.bottom};
  }));
  for(const b of boxes){expect(b.left,b.id).toBeGreaterThanOrEqual(0);expect(b.right,b.id).toBeLessThanOrEqual(360);}
  for(let i=1;i<boxes.length;i++)expect(boxes[i].left,boxes[i].id).toBeGreaterThanOrEqual(boxes[i-1].right);
});

test('user navigation saves portable progress but measurement and reflow do not',async({page})=>{
  await open(page);
  expect(await page.evaluate(()=>calls.filter(r=>r.action==='position').length)).toBe(0);
  await page.locator('#next').click();
  await expect.poll(()=>page.evaluate(()=>calls.filter(r=>r.action==='position').length)).toBe(1);
  const saved=await page.evaluate(()=>calls.find(r=>r.action==='position'));
  expect(saved.token).toBe('lease');expect(saved.value.version).toBe(1);
  expect(saved.value.offset).toBeGreaterThan(0);
  await page.locator('#reading').click();await page.locator('#fontSize').fill('30');await page.locator('#apply').click();
  await expect.poll(()=>page.evaluate(()=>forestReadState().prefs.fontSize)).toBe(30);
  await page.waitForFunction(()=>forestReadPagination().state==='ready');
  expect(await page.evaluate(()=>calls.filter(r=>r.action==='position').length)).toBe(1);
});
