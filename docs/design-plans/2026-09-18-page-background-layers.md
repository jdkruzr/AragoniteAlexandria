# Page-owned backgrounds and preview picker

This is a writer integration slice. Return to the remaining acceptance/release ordering in
`2026-09-16-alexandria-server-integration.md` afterward; it does not activate production routes.

## Contract

- A locked vector background sits below highlighters, bottom text, normal ink and top text.
  It is not selectable/erasable ink. No general layer-management UI yet.
- `PageBackgroundLayer` resolves the existing synced `page.template`, `page.template_pitch_mm`
  and owning notebook's exact `page_width`/`page_height`. Built-in styles and top-left origin
  are fixed definitions, not device defaults. No new database column or wire contract is needed
  for these four built-ins. Future custom styles/assets need a versioned synced recipe.
- Spacing, line width and dot radius are all canonical page units. The same uniform page
  transform handles ink and background at every screen size, orientation, zoom and pan.
  Fit-to-screen does not promise identical physical millimetres on different-size screens.
- Preserve ink data. Exact historical template appearance is deliberately not a migration
  requirement (user decision); no compatibility snapshots or production data rewrites.
- Opaque white page pixels remain mandatory for vendor bitmap pipelines. Highlighters multiply
  over the background, then ordinary text/ink draw above them. Partial redraw obeys the same order.

## Implementation

- Editor uses `PageBackgroundRenderer`; page previews and Library thumbnails use the same
  `DocumentPageRenderer` as PDF and full-page recognition. SVG consumes the same vector marks
  and styles, with a multiply highlighter group.
- Existing-page picker includes the page's ink/text in an off-main-thread, aspect-preserving
  preview. New-notebook defaults share that picker; its preview is explicitly representative
  because the new page's creator canvas does not exist yet.
- Template/spacing taps change drafts only. Apply persists; Cancel/Back do not. Use Current
  Defaults snapshots the current values into the draft, not a live inheritance relationship.
  Nonpreset stored spacing remains selectable. Persistence errors keep the draft open.
- Background updates invalidate the owning notebook's thumbnail revision (even when another
  notebook is active). Thumbnail render generations changed to invalidate older cached imagery.

## Verification

- JVM: page geometry/style, bounded invalid input, synchronized recipe versus different peer
  defaults, owner-specific thumbnail invalidation, SVG layer order/weights; existing suites.
- Isolated Android: preview/export pixel equality, highlighter visibility over ruling, opaque
  output, scaling, letterbox clipping, partial repaint, draft-only picker/nonpreset spacing.
- Existing defaults qualification: Cancel, Apply, delayed reads, concurrent settings changes,
  unavailable owner and activity recreation; no live library fixtures required.
- Physical final small-device acceptance and release/signing remain in their agreed later slots.

Verified on 2026-09-18: qualification app/instrumentation builds, 850 JVM tests across 124
suites, and all four focused Mini instrumentation tests passed. The Mini run used
`-e defaultsFormOnly true`: it exercises the real defaults form, asynchronous rendered preview,
Cancel/Apply, recreation and persistence, but skips the unrelated Compose shelf-tab navigation.
That automation remains blocked by the Mini firmware's reserved `UiAutomationService`.
All device data used by these tests is isolated; no production server deployment or migration.
