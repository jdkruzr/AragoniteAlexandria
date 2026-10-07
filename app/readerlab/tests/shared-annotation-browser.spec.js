import { test, expect } from '@playwright/test';
import { zipSync, strToU8 } from 'fflate';

async function ready(page,nativeLibrary=false) {
  const xml = {
    mimetype: 'application/epub+zip',
    'META-INF/container.xml': '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
    'book.opf': '<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Annotation Test</dc:title></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>',
    'text.xhtml': '<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Write here. No pancakes.</p></body></html>',
    'nav.xhtml': '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="text.xhtml">Opening  Words</a></li></ol></nav></body></html>',
  };
  await page.route('**/annotations.epub', route => route.fulfill({ contentType: 'application/epub+zip', body: Buffer.from(zipSync(Object.fromEntries(Object.entries(xml).map(([k,v]) => [k,strToU8(v)])))) }));
  await page.addInitScript(({nativeLibrary}) => {
    window.calls = []; window.delayed = [];
    const annotation = { id: 'note', status: 'READY', width: 10000, height: 0, inputHash: 'same', highlightPresent: true,
      anchor: { version: 1, section: 0, start: 0, end: 5, quote: 'Write', prefix: '', suffix: ' here.' } };
    window.ForestRead = { postMessage(data) {
      const r = JSON.parse(data); calls.push(r); let result = null;
      if (r.action === 'libraryConfig') result = nativeLibrary;
      if (r.action === 'list') result = { books: [{ id: 'a'.repeat(64), title: 'Annotation Test', ready: true }] };
      if (r.action === 'open') result = { book: r.book, token: 'lease', title: 'Annotation Test', url: '/annotations.epub', mediaType: 'application/epub+zip' };
      if (r.action === 'annotations') result = { annotations: [annotation, ...(window.extraAnnotations ?? [])], next: null };
      if (r.action === 'browseAnnotations') {
        const start = Number(r.after || 0), total = window.many ? 70 : 1;
        const entries = Array.from({ length: Math.min(8, total-start) }, (_,i) => ({ annotation: { ...annotation, height:window.withInk?1000:0, id: window.many ? `note-${start+i}` : 'note' }, recognized: r.query || 'Electric Marmalade', recognitionAvailable: true,
          starred: !!window.entryStarred, tags: window.entryTags ?? [] }));
        result = { entries: r.query === 'absent' ? [] : entries, scanned: entries.length + (window.unavailable ? 1 : 0), unavailable: window.unavailable ? 1 : 0,
          next: start+8 < total ? String(start+8).padStart(4,'0') : null };
        if (window.invalid) { window.invalid = false; result.next = r.after; }
      }
      if (r.action === 'resumePosition') result = { location: window.resumeAt ?? null, locationFromOtherDevice: !!window.resumeOther };
      if (r.action === 'catchUp') { result = window.catchUpResult ?? null; if (window.holdCatchUp) { window.releaseCatchUp = () => ForestRead.onmessage({ data: JSON.stringify({ id: r.id, result }) }); return; } }
      if (r.action === 'listTags') result = window.tagList ?? [];
      if (r.action === 'createTag') { result = 'tag-' + r.name.toLowerCase(); (window.tagList ??= []).push({ id: result, name: r.name }); }
      if (r.action === 'setAnnotationStar') window.entryStarred = r.starred;
      if (r.action === 'setAnnotationTags') window.entryTags = r.tags;
      if (r.action === 'transcription') result = { text:'Electric Marmalade', inputHash:'ink-hash', revision:'correction-revision', corrected:true, needsReview:true };
      if (r.action === 'correctTranscription' && window.correctionError) {
        queueMicrotask(()=>ForestRead.onmessage({data:JSON.stringify({id:r.id,error:'Ink changed',code:'transcription_changed'})})); return;
      }
      const reply = () => ForestRead.onmessage({ data: JSON.stringify({ id: r.id, result }) });
      if (r.action === 'browseAnnotations' && r.query === 'slow') delayed.push(reply); else queueMicrotask(reply);
    } };
  },{nativeLibrary});
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  if(nativeLibrary) {
    await page.waitForFunction(()=>calls.some(c=>c.action==='library'));
    await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64)));
  } else await page.getByRole('button', { name: 'Annotation Test', exact: true }).click();
  await page.waitForFunction(() => forestReadState().book && !forestReadState().opening);
}
async function browse(page) {
  await page.locator('#library').click(); await page.locator('#browseAnnotations').click();
  await expect(page.locator('#annotationCount')).toContainText('result');
}

test('transcription editor saves separately, preserves conflicts and resets explicitly', async ({page}) => {
  await ready(page); await page.evaluate(()=>window.withInk=true); await browse(page);
  const bounds=await page.locator('#reader').boundingBox();
  await page.getByRole('button',{name:'Edit Transcription',exact:true}).click();
  await expect(page.locator('#transcriptionEditor')).toBeVisible();
  await expect(page.locator('#transcriptionEditor')).toContainText('Ink has changed');
  await page.locator('#transcriptionText').fill('Human Marmalade');
  await page.getByRole('button',{name:'Save Transcription',exact:true}).click();
  await expect(page.locator('#transcriptionEditor')).toBeHidden();
  expect(await page.evaluate(()=>calls.find(c=>c.action==='correctTranscription'))).toMatchObject({annotation:'note',token:'lease',inputHash:'ink-hash',revision:'correction-revision',text:'Human Marmalade'});
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
  await browse(page); await page.getByRole('button',{name:'Edit Transcription',exact:true}).click();
  await page.getByRole('button',{name:'Use Machine Transcription',exact:true}).click();
  await expect(page.locator('#transcriptionEditor')).toBeHidden();
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='correctTranscription').at(-1).text)).toBeNull();
  await browse(page); await page.getByRole('button',{name:'Edit Transcription',exact:true}).click();
  await page.locator('#transcriptionText').fill('Keep my draft');
  await page.evaluate(()=>window.correctionError=true);
  await page.getByRole('button',{name:'Save Transcription',exact:true}).click();
  await expect(page.locator('#transcriptionEditor')).toContainText('Ink changed');
  await expect(page.locator('#transcriptionText')).toHaveValue('Keep my draft');
  await expect(page.getByRole('button',{name:'Save Transcription',exact:true})).toBeDisabled();
});

test('shared annotation cards overlay, search through the owner and navigate without editing', async ({ page }) => {
  await ready(page); const bounds = await page.locator('#reader').boundingBox();
  await browse(page);
  await expect(page.locator('.annotationText')).toHaveText('Electric Marmalade');
  await expect(page.locator('.annotationQuote')).toHaveText('Write');
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
  await page.locator('#annotationKind').selectOption('notes'); await page.locator('#annotationSearchScope').selectOption('handwriting');
  await page.locator('#annotationSearch').fill('needle');
  await expect(page.locator('.annotationText')).toHaveText('needle');
  expect(await page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').at(-1))).toMatchObject({ token: 'lease', query: 'needle', kind: 'notes', scope: 'handwriting' });
  const flashes = await page.evaluate(() => calls.filter(c => c.action === 'refresh').length);
  await page.locator('.annotationJump').click();
  await expect(page.locator('#annotationBrowser')).toBeHidden();
  await expect(page.locator('#status')).toContainText('tap the highlight');
  expect(await page.evaluate(() => forestReadState().editing)).toBeNull();
  expect(await page.evaluate(() => calls.some(c => ['editBegin','selectionCommit','adjustHighlight'].includes(c.action)))).toBe(false);
  expect(await page.evaluate(() => calls.filter(c => c.action === 'refresh').length)).toBe(flashes+1);
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
});

test('paged search ignores superseded and closed replies, and reports incomplete search', async ({ page }) => {
  await ready(page); await page.evaluate(() => window.many = true); await browse(page);
  await expect(page.locator('.annotationEntry')).toHaveCount(64);
  await page.locator('#moreAnnotations').click(); await expect(page.locator('.annotationEntry')).toHaveCount(70);
  await expect(page.locator('#moreAnnotations')).toBeHidden();
  await page.evaluate(() => window.many = false);
  await page.locator('#annotationSearch').fill('slow'); await page.waitForFunction(() => delayed.length === 1);
  await page.locator('#annotationSearch').fill('new query'); await expect(page.locator('.annotationText')).toHaveText('new query');
  await page.evaluate(() => delayed.shift()()); await expect(page.locator('.annotationText')).toHaveText('new query');
  await page.locator('#annotationSearch').fill('slow'); await page.waitForFunction(() => delayed.length === 1);
  await page.locator('#closeChapters').click(); await page.evaluate(() => delayed.shift()());
  await expect(page.locator('#annotationBrowser')).toBeHidden();
  await page.evaluate(() => window.unavailable = true); await browse(page);
  await expect(page.locator('#annotationCount')).toContainText('1 could not be searched');
  await page.locator('#annotationSearch').fill('absent');
  await expect(page.locator('.listEmpty')).toContainText('search is incomplete');
});

test('bad cursors are retryable and compact annotation controls fit a narrow screen', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 480 }); await ready(page);
  await page.evaluate(() => window.invalid = true); await browse(page);
  await expect(page.locator('#annotationCount')).toContainText('invalid page');
  await page.getByRole('button', { name: 'Retry Search', exact: true }).click();
  await expect(page.locator('.annotationEntry')).toHaveCount(1);
  await expect(page.locator('#closeChapters')).toBeInViewport();
  await expect(page.locator('#annotationSearchScope')).toBeInViewport();
});

test('recognition updates preserve search, ignore older status and never reflow the book', async ({ page }) => {
  await ready(page); await browse(page);
  await page.evaluate(() => forestReadRecognitionChanged({ message: 'Checking Model', revision: 0 }));
  await page.locator('#annotationKind').selectOption('notes');
  await page.locator('#annotationSearchScope').selectOption('handwriting');
  await page.locator('#annotationSearch').fill('needle');
  await expect(page.locator('.annotationText')).toHaveText('needle');
  const bounds = await page.locator('#reader').boundingBox();
  const before = await page.evaluate(() => ({ search: calls.filter(c => c.action === 'browseAnnotations').length,
    render: calls.filter(c => ['refresh', 'annotations', 'editBegin'].includes(c.action)).length }));
  await page.evaluate(() => forestReadRecognitionChanged({ message: 'Up To Date', revision: 1 }));
  await expect.poll(() => page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').length)).toBe(before.search+1);
  expect(await page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').at(-1))).toMatchObject({ query: 'needle', kind: 'notes', scope: 'handwriting' });
  await page.evaluate(() => forestReadRecognitionChanged({ message: 'Stale Reply', revision: 0 }));
  await expect(page.locator('#recognitionStatus')).toHaveText('Up To Date');
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
  expect(await page.evaluate(() => calls.filter(c => ['refresh', 'annotations', 'editBegin'].includes(c.action)).length)).toBe(before.render);
  await page.evaluate(() => forestReadRecognitionChanged({ message: 'Model Unavailable', revision: 1, retryable: true }));
  await page.locator('#retryRecognition').click();
  expect(await page.evaluate(() => calls.filter(c => c.action === 'recognitionRetry'))).toHaveLength(1);
  await page.locator('#closeChapters').click();
  const searches = await page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').length);
  await page.evaluate(() => forestReadRecognitionChanged({ message: 'Up To Date', revision: 2 }));
  await page.waitForTimeout(350);
  expect(await page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').length)).toBe(searches);
});

test('a first status arriving after recognition refreshes a potentially older open search', async ({ page }) => {
  await ready(page); await browse(page);
  const before = await page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').length);
  await page.evaluate(() => forestReadRecognitionChanged({ message: 'Up To Date', revision: 1 }));
  await expect.poll(() => page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').length)).toBe(before+1);
});

test('native Library covers without reflow and reopening the same book preserves its reader', async ({page}) => {
  await ready(page,true);
  const bounds=await page.locator('#reader').boundingBox();
  const opens=await page.evaluate(()=>calls.filter(c=>c.action==='open').length);
  await page.locator('#library').click();
  await expect(page.locator('#shelves')).toBeHidden();
  await page.evaluate(()=>forestReadLibraryClosed());
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
  await page.locator('#library').click();
  await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64),true));
  await expect(page.locator('#annotationBrowser')).toBeVisible();
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='open').length)).toBe(opens);
  expect(await page.evaluate(()=>forestReadState().editing)).toBeNull();
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
});

test('Contents and Annotations share one overlay, preserve filters between tabs and discard hidden replies', async ({page}) => {
  await ready(page,true);
  const bounds=await page.locator('#reader').boundingBox();
  await page.locator('#contents').click();
  await expect(page.getByRole('tab',{name:'Contents',exact:true})).toHaveAttribute('aria-selected','true');
  await expect(page.locator('#chapterRows .contentsEntry')).toHaveCount(1);
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='browseAnnotations').length)).toBe(0);
  await page.getByRole('tab',{name:'Annotations',exact:true}).click();
  await expect(page.locator('.annotationText')).toHaveText('Electric Marmalade');
  await expect(page.locator('dialog[open]')).toHaveCount(1);
  await page.locator('#annotationKind').selectOption('notes');
  await page.locator('#annotationSearchScope').selectOption('handwriting');
  await page.locator('#annotationSearch').fill('slow');
  await page.waitForFunction(()=>delayed.length===1);
  await page.getByRole('tab',{name:'Contents',exact:true}).click();
  await page.evaluate(()=>delayed.shift()());
  await expect(page.locator('#annotationBrowser')).toBeHidden();
  await expect(page.locator('.annotationEntry')).toHaveCount(0);
  const searches=await page.evaluate(()=>calls.filter(c=>c.action==='browseAnnotations').length);
  await page.evaluate(()=>forestReadRecognitionChanged({message:'Up To Date',revision:2}));
  await page.waitForTimeout(300);
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='browseAnnotations').length)).toBe(searches);
  await page.locator('#contentsTab').press('ArrowRight');
  await expect(page.locator('#annotationsTab')).toHaveAttribute('aria-selected','true');
  await expect(page.locator('#annotationsTab')).toBeFocused();
  await expect(page.locator('#annotationKind')).toHaveValue('notes');
  await expect(page.locator('#annotationSearchScope')).toHaveValue('handwriting');
  await page.locator('#annotationSearch').fill('needle');
  await expect(page.locator('.annotationText')).toHaveText('needle');
  expect(await page.locator('#reader').boundingBox()).toEqual(bounds);
  await page.locator('#annotationsTab').press('Home');
  await page.locator('#chapterRows .contentsEntry').click();
  await expect(page.locator('#chapters')).toBeHidden();
  expect(await page.evaluate(()=>calls.some(c=>['editBegin','selectionCommit','adjustHighlight'].includes(c.action)))).toBe(false);
});

test('navigation tabs and annotation controls fit a Palma-sized CSS viewport', async ({page}) => {
  await page.setViewportSize({width:360,height:640});await ready(page,true);
  await page.locator('#contents').click();await page.locator('#annotationsTab').click();
  await expect(page.locator('.annotationText')).toHaveText('Electric Marmalade');
  for(const id of ['contentsTab','annotationsTab','closeChapters','annotationSearch','annotationSearchScope'])
    await expect(page.locator('#'+id)).toBeInViewport();
  expect(await page.locator('#chapters').evaluate(e=>e.scrollWidth<=e.clientWidth)).toBe(true);
  await page.screenshot({path:'/home/jtd/.cache/alexandria-navigation-tabs-compact.png'});
  await page.keyboard.press('Escape');await expect(page.locator('#chapters')).toBeHidden();
  await expect(page.locator('#contents')).toBeFocused();
});

test('Navigation scroll arrows follow the active tab and updated results', async ({page}) => {
  await page.setViewportSize({width:360,height:640});await ready(page,true);
  await page.locator('#contents').click();
  const popup=page.locator('#chapters');
  const up=popup.getByRole('button',{name:'Scroll Menu Up'});
  const down=popup.getByRole('button',{name:'Scroll Menu Down'});
  await expect(down).toBeHidden();
  await page.locator('#chapterRows').evaluate(el=>{
    for(let i=0;i<30;i++)el.append(el.firstElementChild.cloneNode(true));
  });
  await expect(down).toBeVisible();await expect(up).toBeHidden();
  const heading=await page.locator('.navigationHeading').boundingBox();
  await down.click();await expect(up).toBeVisible();
  expect(await page.locator('#contentsPanel').evaluate(el=>el.scrollTop)).toBeGreaterThan(0);
  expect(await page.locator('.navigationHeading').boundingBox()).toEqual(heading);
  await page.locator('#contentsPanel').evaluate(el=>{el.scrollTop=el.scrollHeight;});
  await expect(down).toBeHidden();
  await page.locator('#annotationsTab').click();
  await expect(page.locator('.annotationText')).toHaveText('Electric Marmalade');
  await page.locator('#annotationRows').evaluate(el=>{
    for(let i=0;i<20;i++)el.append(el.firstElementChild.cloneNode(true));
  });
  await expect(down).toBeVisible();
  await down.click();await expect(up).toBeVisible();
  expect(await page.locator('#annotationBrowser').evaluate(el=>el.scrollTop)).toBeGreaterThan(0);
  await page.locator('#annotationSearch').fill('needle');
  await expect(page.locator('.annotationText')).toHaveCount(1);
  await expect(page.locator('.annotationText')).toHaveText('needle');
  await expect(up).toBeHidden();await expect(down).toBeHidden();
});

test('entries star, tag and filter through the native owner', async ({page}) => {
  await ready(page);
  await page.evaluate(() => { window.tagList = [{ id: 'tag-work', name: 'Work' }]; window.entryTags = ['tag-work']; });
  await browse(page);
  const entry = page.locator('#annotationRows .annotationEntry').first();
  await expect(entry.locator('.annotationTags')).toHaveText('Tags: Work');
  await entry.getByRole('button', { name: 'Star', exact: true }).click();
  await expect(entry.getByRole('button', { name: 'Unstar', exact: true })).toHaveAttribute('aria-pressed', 'true');
  expect(await page.evaluate(() => calls.find(c => c.action === 'setAnnotationStar'))).toMatchObject({ token: 'lease', annotation: 'note', starred: true });
  await entry.getByRole('button', { name: 'Tags', exact: true }).click();
  await entry.getByRole('checkbox', { name: 'Work' }).uncheck();
  await expect(entry.locator('.annotationTags')).toBeHidden();
  await entry.getByRole('textbox', { name: 'New Tag' }).fill('  Big   Ideas ');
  await entry.getByRole('button', { name: 'Add Tag', exact: true }).click();
  await expect(entry.locator('.annotationTags')).toHaveText('Tags: Big Ideas');
  expect(await page.evaluate(() => calls.filter(c => c.action === 'setAnnotationTags').map(c => c.tags))).toEqual([[], ['tag-big ideas']]);
  expect(await page.evaluate(() => calls.every(c => !['setAnnotationTags','setAnnotationStar','createTag'].includes(c.action) || typeof c.command === 'string'))).toBe(true);
  // Filters ride along with every page request.
  await page.locator('#annotationTag').selectOption({ label: 'Big Ideas' });
  await page.getByRole('button', { name: 'Starred Only', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Starred Only', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect.poll(() => page.evaluate(() => calls.filter(c => c.action === 'browseAnnotations').at(-1))).toMatchObject({ tag: 'tag-big ideas', starred: true });
});

test('library search opens a book straight at an annotation and survives a missing one', async ({page}) => {
  await ready(page,true);
  await page.locator('#library').click();
  await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64),false,'note'));
  await expect(page.locator('#status')).toContainText('tap the highlight');
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='libraryOpened').at(-1))).toMatchObject({ok:true});
  await expect(page.locator('#annotationBrowser')).toBeHidden();
  expect(await page.evaluate(()=>forestReadState().editing)).toBeNull();
  await page.locator('#library').click();
  await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64),false,'gone'));
  await expect(page.locator('#status')).toContainText('unavailable');
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='libraryOpened').at(-1))).toMatchObject({ok:true});
});

test('opening a book reports its chapter starts for library labels', async ({page}) => {
  await ready(page);
  await expect.poll(() => page.evaluate(() => calls.find(c => c.action === 'bookOutline'))).toMatchObject({ token: 'lease', sections: [[0, 'Opening Words']] });
});

test('Export Digest asks the native host for this book', async ({page}) => {
  await ready(page); await browse(page);
  await page.getByRole('button', { name: 'Export Digest', exact: true }).click();
  await expect.poll(() => page.evaluate(() => calls.find(c => c.action === 'exportDigest'))).toMatchObject({ token: 'lease' });
});

test('a scrolled annotation list can always return to its first entry below the pinned header', async ({page}) => {
  await page.setViewportSize({ width: 412, height: 700 });
  await ready(page); await page.evaluate(() => { window.many = true; });
  await browse(page);
  await expect(page.locator('#annotationBrowser')).toHaveClass(/menuHasScrollHints/);
  const gap = () => page.evaluate(() => {
    const top = document.querySelector('#annotationBrowser .listTop').getBoundingClientRect().bottom;
    return document.querySelector('#annotationRows .annotationEntry').getBoundingClientRect().top - top;
  });
  expect(await gap()).toBeGreaterThanOrEqual(-0.5);
  await page.evaluate(() => { const s = document.getElementById('annotationBrowser'); s.scrollTop = s.scrollHeight; });
  await page.evaluate(() => { document.getElementById('annotationBrowser').scrollTop = 0; });
  expect(await gap()).toBeGreaterThanOrEqual(-0.5);
});

test('reopening the loaded book from the Library moves to a newer synced position without saving it', async ({ page }) => {
  await ready(page,true);
  await page.evaluate(()=>{window.resumeAt={version:1,section:0,offset:9};window.resumeOther=true;calls.length=0;});
  await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64)));
  await expect.poll(()=>page.evaluate(()=>forestReadState().location)).toEqual({section:0,offset:9});
  expect(await page.evaluate(()=>calls.map(c=>c.action))).toContain('resumePosition');
  expect(await page.evaluate(()=>calls.some(c=>c.action==='open'||c.action==='position'))).toBe(false);
  await expect.poll(()=>page.evaluate(()=>calls.filter(c=>c.action==='caughtUp').length)).toBe(1);
  // When the newest position is where the reader already is, nothing moves.
  await page.evaluate(()=>{calls.length=0;});
  await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64)));
  expect(await page.evaluate(()=>forestReadState().location)).toEqual({section:0,offset:9});
  expect(await page.evaluate(()=>calls.some(c=>c.action==='caughtUp'))).toBe(false);
});

test('reopening the loaded book from the Library shows annotations another device added meanwhile', async ({ page }) => {
  await ready(page,true);
  expect(await page.evaluate(()=>forestReadState().annotations.map(a=>a.id))).toEqual(['note']);
  await page.evaluate(()=>{window.extraAnnotations=[{ id: 'remote', status: 'READY', width: 10000, height: 0, inputHash: 'other', highlightPresent: true,
    anchor: { version: 1, section: 0, start: 15, end: 22, quote: 'pancake', prefix: 'No ', suffix: 's.' } }];});
  await page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64)));
  await expect.poll(()=>page.evaluate(()=>forestReadState().annotations.map(a=>a.id).sort())).toEqual(['note','remote']);
  expect(await page.evaluate(()=>forestReadState().annotations.find(a=>a.id==='remote').anchor)).toBe('resolved');
});

test('a book opens at once and then catches up to a newer position synced in the background', async ({ page }) => {
  await ready(page,true);
  await page.evaluate(()=>{window.catchUpResult=true;window.holdCatchUp=true;window.resumeAt=null;window.resumeOther=true;calls.length=0;});
  // Reveal: shows immediately; the held catch-up hasn't answered yet.
  const shown = page.evaluate(()=>forestReadLibraryOpen('a'.repeat(64)));
  await shown;
  await expect.poll(()=>page.evaluate(()=>calls.map(c=>c.action).includes('catchUp'))).toBe(true);
  expect(await page.evaluate(()=>calls.map(c=>c.action).indexOf('libraryOpened'))).toBeLessThan(await page.evaluate(()=>calls.map(c=>c.action).indexOf('catchUp')));
  expect(await page.evaluate(()=>forestReadState().location?.offset ?? 0)).not.toBe(14);
  // The sync brings another device's newer position.
  await page.evaluate(()=>{window.resumeAt={version:1,section:0,offset:14};window.holdCatchUp=false;window.releaseCatchUp();});
  await expect.poll(()=>page.evaluate(()=>forestReadState().location)).toEqual({section:0,offset:14});
  expect(await page.evaluate(()=>calls.filter(c=>c.action==='caughtUp').length)).toBe(1);
});
