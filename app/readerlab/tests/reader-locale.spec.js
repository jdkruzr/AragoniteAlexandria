import { test, expect } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { parseReaderResources, resourceFile } from '../scripts/reader-resources.mjs';

test('reader prose uses sentence case while titles and actions retain Title Case', async () => {
  const {strings}=parseReaderResources(await readFile(resourceFile,'utf8'));
  expect(strings).toMatchObject({
    reader_pdf_password:'PDF Password',reader_unlock_pdf:'Unlock PDF',
    reader_pdf_enter_password:'Enter the password to open this PDF.',
    reader_pdf_wrong_password:'Incorrect password. Try again.',
    reader_transcription_correction_hint:'Your correction takes precedence over automatic recognition.',
    reader_writing_saved:'Writing saved',reader_apply_reading_settings:'Apply Reading Settings',
  });
});

test('Android resources generate the entire fallback catalog and reject unsupported markup', async () => {
  const catalog = parseReaderResources(await readFile(resourceFile, 'utf8'));
  const generated = JSON.parse(await readFile(new URL('../build/generated/readerAssets/readerlab/reader-strings.json', import.meta.url), 'utf8'));
  expect(generated).toEqual(catalog);
  expect(Object.keys(catalog.strings).length).toBeGreaterThan(150);
  expect(catalog.plurals.reader_search_results.one).toBe('%1$s result');
  const root=new URL('../src/main/assets/readerlab/',import.meta.url);
  const html=await readFile(new URL('shared-reader.html',root),'utf8');
  for(const match of html.matchAll(/data-i18n(?:-[a-z-]+)?="([^"]+)"/g))expect(catalog.strings,match[1]).toHaveProperty(match[1]);
  for(const name of ['shared-reader','shared-selection','shared-tools','shared-annotations','shared-annotation-browser','reader','image-zoom','penu']) {
    const source=await readFile(new URL(name+'.js',root),'utf8');
    for(const match of source.matchAll(/['"](reader_[a-z0-9_]+)['"]/g))expect({...catalog.strings,...catalog.plurals},match[1]).toHaveProperty(match[1]);
    expect(source,name).not.toMatch(/(?:textContent\s*=|report\(|new Error\()\s*['"][A-Z][a-z]/);
  }
  expect(() => parseReaderResources('<resources><string name="reader_x"><b>bad</b></string></resources>')).toThrow();
  expect(() => parseReaderResources('<resources><string name="reader_x">a</string><string name="reader_x">b</string></resources>')).toThrow();
  expect(() => parseReaderResources('<resources><plurals name="reader_x"><item quantity="one">one</item></plurals></resources>')).toThrow();
});

test('formatting uses locale numbers and plurals without interpreting user content', async ({page}) => {
  await page.goto('http://127.0.0.1:4173/readerlab/index.html');
  const result = await page.evaluate(async () => {
    const {tr,plural,number,setLocale,applyLocale} = await import('/readerlab/reader-locale.js');
    const singular=plural('reader_search_results',1),multiple=plural('reader_search_results',2);
    setLocale({locale:'de',strings:{reader_content_pending:'%1$s · Ausstehend',reader_library:'<img src=x onerror=alert(1)>'}});
    const label=document.createElement('button');label.dataset.i18n='reader_library';document.body.append(label);
    applyLocale();
    const hostile='<script>window.leaked=true</script> %2$s & "quote"';
    const output={singular,multiple,number:number(1234.5),formatted:tr('reader_content_pending',hostile),label:label.textContent,children:label.children.length};
    setLocale({locale:'ar',plurals:{reader_search_results:{zero:'zero %1$s',one:'one %1$s',two:'two %1$s',few:'few %1$s',many:'many %1$s',other:'other %1$s'}}});
    output.categories=[0,1,2,3,11,100].map(n=>plural('reader_search_results',n).split(' ')[0]);
    return output;
  });
  expect(result).toMatchObject({singular:'1 result',multiple:'2 results',number:'1.234,5',children:0,categories:['zero','one','two','few','many','other']});
  expect(result.formatted).toBe('<script>window.leaked=true</script> %2$s & "quote" · Ausstehend');
  expect(result.label).toBe('<img src=x onerror=alert(1)>');
});

test('unavailable native locale keeps packaged chrome usable', async ({page}) => {
  await page.goto('http://127.0.0.1:4173/readerlab/index.html');
  expect(await page.evaluate(async()=>{
    const {configureLocale,tr}=await import('/readerlab/reader-locale.js');
    await configureLocale(async()=>{throw new Error('fixture');});
    return tr('reader_library');
  })).toBe('Library');
});

for(const locale of ['en-XA','ar-XB']) test(`expanded ${locale} chrome fits 360px without translating the book`,async({page})=>{
  const base=parseReaderResources(await readFile(resourceFile,'utf8'));
  await page.setViewportSize({width:360,height:640});
  await page.addInitScript(({base,locale})=>{
    window.localeCalls=[];
    const strings=Object.fromEntries(Object.entries(base.strings).map(([key,value])=>[key,['reader_aa','reader_ch','reader_comp','reader_rem','reader_chapter_short','reader_pages_fraction','reader_progress_completed','reader_progress_remaining'].includes(key)?value:`[${value} ···]`]));
    window.ForestRead={postMessage(data){
      const r=JSON.parse(data);localeCalls.push(r);let result=null;
      if(r.action==='localeConfig')result={locale,direction:locale==='ar-XB'?'rtl':'ltr',strings};
      if(r.action==='localeQuantities')result=Object.fromEntries(Object.entries(base.plurals).map(([key,forms])=>[key,Object.fromEntries(Object.entries(r.samples).map(([category,count])=>[category,count===1?forms.one??forms.other:forms.other]))]));
      if(r.action==='libraryConfig')result=true;
      if(r.action==='list')result={books:[],resumeBook:'a'.repeat(64)};
      if(r.action==='open')result={book:r.book,title:'Book Text Is Not Chrome',token:'lease',url:'/readerlab/fixtures/unpleasant.epub',mediaType:'application/epub+zip'};
      if(r.action==='annotations')result={annotations:[],next:null};
      queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,result})}));
    }};
  },{base,locale});
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  await page.waitForFunction(()=>typeof forestReadState==='function'&&forestReadState().book&&!forestReadState().opening);
  await expect(page.locator('html')).toHaveAttribute('dir',locale==='ar-XB'?'rtl':'ltr');
  await expect(page.locator('#title')).toHaveText('Book Text Is Not Chrome');
  const before=await page.locator('#reader').boundingBox();
  const book=()=>page.evaluate(()=>{const doc=document.querySelector('foliate-paginator').getContents()[0].doc;return {text:doc.body.textContent,lang:doc.documentElement.lang,dir:doc.documentElement.dir};});
  const original=await book();
  expect(original.text).toContain('The book must continue');
  for(const [button,popup,close] of [['reading','settings','closeSettings'],['contents','chapters','closeChapters']]){
    await page.locator('#'+button).click();await expect(page.locator('#'+popup)).toBeVisible();
    const bounds=await page.locator('#'+popup).boundingBox();
    expect(bounds.x).toBeGreaterThanOrEqual(0);expect(bounds.x+bounds.width).toBeLessThanOrEqual(360);
    expect(bounds.y+bounds.height).toBeLessThanOrEqual(640);
    const closeBox=await page.locator('#'+close).boundingBox();expect(closeBox.x).toBeGreaterThanOrEqual(0);expect(closeBox.x+closeBox.width).toBeLessThanOrEqual(360);
    await page.locator('#'+close).click();
  }
  expect(await page.locator('#reader').boundingBox()).toEqual(before);
  // Layout-only check of the same populated Penu; this does not fake an ink session.
  await page.evaluate(()=>document.getElementById('penOptions').showModal());
  const penu=await page.locator('#penOptions').boundingBox();
  expect(penu.width).toBeLessThanOrEqual(360);
  expect(await page.locator('#penOptions').evaluate(e=>e.scrollWidth<=e.clientWidth)).toBe(true);
  await page.evaluate(()=>document.getElementById('penOptions').close());
  expect(await book()).toEqual(original);
  expect(await page.evaluate(()=>localeCalls.some(c=>c.action==='preferences'))).toBe(false);
  const samples=await page.evaluate(()=>localeCalls.find(c=>c.action==='localeQuantities').samples);
  if(locale==='ar-XB')expect(samples).toMatchObject({zero:0,one:1,two:2,few:3,many:11,other:100});
});
