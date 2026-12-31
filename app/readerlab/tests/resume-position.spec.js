import { test, expect } from '@playwright/test';
for (const format of ['epub', 'mobi']) test(`${format}: reopening at a saved mid-chapter location lands on that page`, async ({ page }) => {
  await page.setViewportSize({ width: 420, height: 640 });
  await page.goto('http://127.0.0.1:4173/readerlab/index.html');
  await page.waitForFunction(() => window.labReady);
  await page.evaluate(format => window.openFixture(format), format);
  const saved = await page.evaluate(async () => {
    for (let i = 0; i < 40; i++) {
      await reader.turn(1);
      if (reader.location?.offset > 200 && reader.renderer.page > 1) break;
    }
    return { location: { ...reader.location }, page: reader.renderer.page };
  });
  expect(saved.location.offset).toBeGreaterThan(0);
  const after = await page.evaluate(async ({ format, location }) => {
    const file = new File([await (await fetch(`fixtures/unpleasant.${format}`)).blob()], `unpleasant.${format}`);
    await reader.open(file, { location: { version: 1, section: location.section, offset: location.offset } });
    return { location: { ...reader.location }, page: reader.renderer.page };
  }, { format, location: saved.location });
  expect(after.location.section).toBe(saved.location.section);
  expect(after.page).toBe(saved.page);
});

// Real books put newlines between blocks. A page-start offset often lands on that whitespace,
// which has no layout box, so the reader must not measure it as the chapter's first page.
test('shared reader opens deep in a long chapter and keeps the place through a resize', async ({ page }) => {
  const { zipSync, strToU8 } = await import('fflate');
  const paras = Array.from({length: 120}, (_, i) => `<p>Paragraph ${i}. ${'Lorem ipsum dolor sit amet consectetur. '.repeat(6)}</p>`).join('\n');
  const files = {
    mimetype: 'application/epub+zip',
    'META-INF/container.xml': '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
    'book.opf': '<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Deep</dc:title></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/><itemref idref="b"/></spine></package>',
    'a.xhtml': '<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Intro</p></body></html>',
    'b.xhtml': `<html xmlns="http://www.w3.org/1999/xhtml"><body>${paras}</body></html>`,
  };
  const bytes = Buffer.from(zipSync(Object.fromEntries(Object.entries(files).map(([k,v]) => [k, strToU8(v)]))));
  await page.route('**/deep.epub', r => r.fulfill({ contentType: 'application/epub+zip', body: bytes }));
  await page.addInitScript(() => {
    window.calls = [];
    window.ForestRead = { postMessage(data) { const r = JSON.parse(data); calls.push(r.action); let result = null;
      if (r.action === 'libraryConfig') result = true;
      if (r.action === 'list') result = { books: [{ id: 'b'.repeat(64), title: 'Deep', ready: true }] };
      if (r.action === 'open') result = { book: r.book, token: 't', title: 'Deep', url: '/deep.epub', mediaType: 'application/epub+zip',
        location: { version: 1, section: 1, offset: window.target }, locationFromOtherDevice: true };
      if (r.action === 'annotations') result = { annotations: [], next: null };
      queueMicrotask(() => ForestRead.onmessage({ data: JSON.stringify({ id: r.id, result }) })); } };
  });
  // The newline just before paragraph 80: whitespace with no layout box of its own.
  const text = i => `Paragraph ${i}. ${'Lorem ipsum dolor sit amet consectetur. '.repeat(6)}`;
  const target = Array.from({length: 80}, (_, i) => text(i).length + 1).reduce((a, b) => a + b, 0) - 1;
  await page.addInitScript(target => { window.target = target; }, target);
  await page.setViewportSize({ width: 420, height: 640 });
  await page.goto('http://127.0.0.1:4173/readerlab/shared-reader.html');
  await page.waitForFunction(() => calls.includes('library'));
  await page.evaluate(() => forestReadLibraryOpen('b'.repeat(64)));
  await expect.poll(() => page.evaluate(() => forestReadPagination().progress?.page ?? 0)).toBeGreaterThan(20);
  expect(await page.evaluate(() => calls.filter(c => c === 'caughtUp').length)).toBe(1);
  const previousTotal = await page.evaluate(() => forestReadPagination().progress.total);
  await page.setViewportSize({ width: 420, height: 600 });
  // Resizing invalidates pagination. Wait for the new count, even on busy builders.
  await page.waitForFunction(total => forestReadPagination().progress?.total > total, previousTotal);
  const after = await page.evaluate(() => ({ loc: forestReadState().location, page: forestReadPagination().progress?.page }));
  expect(after.loc.section).toBe(1); expect(after.loc.offset).toBeGreaterThan(target - 2000); expect(after.page).toBeGreaterThan(20);
});

