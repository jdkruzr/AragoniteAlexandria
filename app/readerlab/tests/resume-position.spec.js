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
