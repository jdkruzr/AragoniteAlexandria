# Alexandria client — remaining steps

Updated 2026-09-27 UTC. This is the forward checklist; [current state](current-state.md)
records what exists and its evidence. Check items only with a dated result/link.
An unchecked verification item does not mean the underlying feature is unimplemented.
Cloud porting/deployment remains paused; writing this list does not resume it.

## C1. Secure and review the current implementation checkpoint

- [x] Review and checkpoint the existing uncommitted PDF/sticky/correction,
  Fountain taper, menu-scroll and recognition changes in focused commits. Preserve
  unrelated work; documentation pushes did not save those implementation changes.
  2026-09-29: committed and pushed as `a6725b7` (copy), `b3da21d` (ML Kit access),
  `62ee2d4` (menu scroll), `fc9dffc` (Fountain taper), `a31b957` (PDF/stickies/
  corrections). Files spanning features went into the latest relevant commit, so
  only the final commit is guaranteed to build. Kotlin unit tests passed on that
  exact tree beforehand (app:notes 545, core:format 317, core:ink 128; 0 failures,
  0 skips). Correction: the "core:reader 117" originally listed here was a stale
  September 21 result; the root build compiles no reader tests. The 117 reader
  tests were run fresh by the Stage 2 harness below (22 suites, 0 failures/skips). Browser (`npm test`),
  qualification and Stage 2 harness runs were not repeated.
- [x] Reconcile the corresponding local UltraBridge reader-contract/search edits
  and record compatible source revisions before future integration testing.
  2026-09-29: UltraBridge `integration/forestread` `17333fc` (PDF media type,
  sticky anchor v2, correction precedence; `go test ./internal/reader...` passed)
  pairs with client `a31b957` and Rhizome `21a77ad`.
- [x] Run fresh Android/core/browser tests and the required real-HTTP/parity
  harness against the exact checkpoint. Record skips explicitly, not as passes.
  2026-09-29 partial: readerlab `npm test` at `8ea7fee` passed 160/160 Playwright
  tests (headless system Chrome, 600×800, 2.1 min), including the new PDF, sticky
  layout/notes and transcription-editor specs.
  2026-09-29: Stage 2 headless harness passed at client `82e384e` + runner count
  fix, Rhizome `21a77ad`, UltraBridge `17333fc`: 219 Kotlin tests in 45 suites
  (0 failures, 0 skips), 53 shared-library process scenarios, UB reader race tests,
  13 HUFF/CDIC oracle vectors. Evidence `/tmp/forestread-stage-2-BlnfK5/report.json`.
  The first run stopped only on stale exact-count guards: the PDF checkpoint added
  one test each to `RestorePublicationTest` (now 4) and `ReaderHttpInteropTest`
  (now 7).
  2026-09-29 device: Go 6 II `6D02351A` (firmware `D60_SMT_V02_2022_0309`, WebView
  146.0.7680.178). Installed qualification app is byte-identical to the checkpoint
  build (SHA-256 `98143d13…`, cert `e91d14f5…`); test APK upgraded in place, library
  preserved. FountainTaper, MenuScroll, ReaderAnnotationRendering, ReaderRecognition
  Settings and SimpleRestore: `OK (24 tests)`, one assumption skip (`processRestart
  Phase`, needs `restorePhase`). First run had 3 deterministic failures, all stale
  expectations in `ReaderAnnotationRenderingTest`, fixed in the same commit as this
  note: Next now saves reading position (intended since `c00e756`); one hit reads
  "1 result" via plural resources; finger hold opens Document Actions (sticky notes),
  so the selection test taps Highlight. Stage 2's recorded source hash for that
  device-only test predates the fix. Injected input only; no human pen/ghosting
  observation, and PdfCrossDevice/BooxRefreshProbe were not run (argument-gated).
  2026-09-30 post-cleanup (`89724ea`..`333cf6e`, dead Boox SurfaceView path removed):
  Go 10.3 Gen II Lumi `dfef8c1` (Android 15, `4.2-rel_04212`, WebView 148.0.7759.0),
  in-place upgrade to app `9aa443c0…` (cert `e91d14f5…`): same five classes `OK (24
  tests)`, one assumption skip. `cancelAndInvalidFileLeaveOwnerAndSelectionUntouched`
  had a test race (AlertDialog posts button listeners, so `!busy` could be read before
  `restore()` started); fixed to wait for a settled result, then 5/5 isolated passes.
  A concurrent Go 6 II run during its Android 13 update is not counted as evidence.
- [x] Reconcile stale opening checklists against later dated results in the
  [larger review](design-plans/2026-09-12-forestread-progress-review.md) and
  [PDF plan](design-plans/2026-09-20-pdf-sticky-annotations.md); retain the history.
  2026-09-29: both plans now open with a dated status note mapping them onto this
  checklist; superseded "next"/"awaiting" lines are annotated in place, not deleted.

Done when the intended implementation is recoverable remotely, its dependency
pins are explicit, and the evidence identifies the tested source/artifacts.

## C2. Close presentation and recognition qualification gaps

- [ ] Complete the incremental localization boundary pass for inherited dynamic
  search/OCR/recycle/task/error text. Keep protocol values and persisted IDs
  canonical. Follow the [localization plan](design-plans/2026-09-14-forestread-internationalization.md).
- [ ] Qualify real endpoint handwriting recognition quality and outage/retry UX
  for pages, selected handwriting and annotations with an explicitly chosen
  provider. Injected endpoint tests do not establish real model quality. Preserve
  corrections and stale-ink guards; do not silently change the user's provider.
- [ ] Review the remaining Settings limitations against the agreed release scope
  rather than treating every deferred feature as a blocker. See
  [Settings](design-plans/2026-09-16-settings-completion.md) and
  [recognition/library follow-up](design-plans/2026-09-16-reader-library-recognition.md).

## C2b. Production activation — next, right after the Musnap/iReader ink port

User request 2026-10-04: make Alexandria behave like a regular application. Today the
integrated experience (shared Library, reader, shared Settings, restore, recognition
queue) runs only in the qualification build, behind the "create library" setup
screen; the production launcher `MainActivity` is still the writer-only ForestNote
host (`NotebookStore.create`, `qualifyReaderStorage=false`).

- Progress 2026-10-05 (commits 5fecb6c..6ab3354; legacy paths retired in 6ab3354): production now launches `LibraryActivityRead`
  over a process-wide `LibraryController` (`LibraryHost`); the qualification classes are thin
  subclasses. Device check on the Ocean, `productionLab` package only:
  - fresh install → storage choice → library created silently → Library; pen edge swipes are a
    handwriting scene (no activity-alias: the ROM matches the launched component's record);
  - legacy-synced writer library upgraded in place → `default.forestnote` byte-identical,
    `alexandria.forestnote` created, one-time Previous Library Kept notice;
  - against a disposable shared-mode `assetlab` over a trycloudflare HTTPS route: enroll + push
    (1 notebook, 11 strokes), then a wiped fresh install enrolled and **pulled the notebook back**
    (pristine bootstrap discarded).
  Since: book + highlight + EPUB asset round trip verified (fresh device shows the book after a
  shelf-refresh fix, e280b13); Settings → Sync shows "Up to date as of HH:MM" (90d4e52). A host-
  related qualification subset (11 classes, 33 tests) on the Ocean has no regressions after test
  reflection fixes: the remaining failures fail identically on the pre-activation build 382cc6a.
  Settings → Sync prefill from legacy credentials deliberately skipped (no legacy installs matter).
- [x] Pre-existing Ocean qualification failures (also failed on 382cc6a). 2026-10-05 follow-up:
  - fixed (stale tests): `SharedSyncQualificationTest` now checks Settings → Sync (the shelf dialog
    was retired 2026-09-14); `SharedLibrarySearch…NarrowRowUsable` (the view choice moved to the
    breadcrumb row); `WriterHost…writerPenuKeepsExactWidths…` (its injected contact sat in the
    iReader left-edge Back zone).
  - `SettingsResources…buttonsHaveSubtleFill…`: the iReader ROM's `View.setPressed` skips
    `refreshDrawableState` (no pressed flash on e-ink); the test now refreshes explicitly. Passes.
  - `RestoreFlowQualificationTest` is runner-driven: `restore-run.mjs --serial … --ub-repo ../ultrabridge`
    passed all five phases on the Ocean (2026-10-05). Bare `am instrument` always fails its argument check.
  - fixed (stale test, 2026-10-05): `WriterHost…sharedFolderAndPropertiesDialogs…` long-pressed a
    *notebook* card for Properties, but on the shared shelf that starts selection (since `c00e756`);
    it now uses the card's ⋯ action and asserts that long-press selects without writes. Also dropped
    reflection on the deleted writer fields `syncController`/`promptedStorage`. Whole class on the
    Ocean: `OK (6 tests)`. One earlier class run failed `sharedSelectionMoves…` once (error not
    captured; passes alone and in the rerun). Watch for it.
- [x] Production launcher opens straight into the shared Library on a normal
  install. There is no create/select-library setup screen; the default library is
  created silently on first run. Restore and replace stay available, but in
  Settings, not as a gate.
- [x] Move the integrated hosts (Library-as-home, reader, shared Settings,
  recognition queue, restore) from `src/qualification` into the production
  build. Keep qualification as an isolated test harness only.
- [x] (Shared mode chosen; verified against a disposable shared-mode `assetlab`. The real
  server cutover is the user's step, per UltraBridge's cutover doc.) Sync as a **fresh installation against an existing UltraBridge server**
  using the ForestNote-compatible protocol. Verify before claiming it, because
  these are known divergences:
  - The legacy `SyncController` uses the ForestNote registry hash. The shared
    owner (`MixedSyncCoordinator`) uses the combined ForestNote + `ReaderSchema`
    hash and bearer-token enrollment. Decide which handshake a stock UB server
    admits, and confirm with a real join from an empty install.
  - Duplicate backup formats need one answer: `.forestnote-backup` vs
    `.alexandria-backup`, and the `archive.forestnote` recovery name.
- [x] (Superseded 2026-10-05: devices get Alexandria fresh and sync; a legacy-synced
  production library is left untouched beside a new one.) Upgrade path: existing production installs keep their
  `/sdcard/AragoniteAlexandria/default.forestnote` library and credentials across
  the switch. Certificate-matched in-place upgrade; never clear data.
- [x] Name the production writer and reader host Activity classes so they contain
  `ActivityNote` / `ActivityRead`. The iReader ROM's `IreaderEdgeGesture` ignores
  stylus edge swipes only when the focused class name matches; otherwise a pen
  near the left margin fires "back". (Done as `LibraryActivityRead` / `NotebookActivityNote`.
  No `activity-alias`: on device the running record carries the alias name, so the
  launcher must be the matching class itself.) The qualification hosts already use
  `WriterQualificationActivityNote` / `ReaderQualificationActivityRead`.
- [x] The production reader host must call `StatusBarPolicy.apply` like
  `ReaderQualificationActivityRead` does (the writer, `MainActivity`, already does). On
  iReader a visible status bar repaints during handwriting and makes firmware ink vanish
  (`docs/research/ireader-ahw-2026-10.md`, "The hesitation, solved").
- [ ] Fullscreen on every device (user request, 2026-10-05): hide the status bar while
  writing/reading on all devices, **on by default everywhere** (it also buys screen space;
  user, 2026-10-05: no reason not to unless it causes issues), with a setting to turn it
  off. Check Boox and Viwoods for regressions (system bar gestures, refresh) before landing.
- [ ] Follow-ups:
  - [x] Dead writer code (2026-10-05): the unattached launch paths and `LaunchLogic` went in
    `3706686`; the never-shown in-writer Library overlay and everything only it reached
    (writer-side Recycle Bin, search dialog, folder/notebook dialogs, bulk move/delete/export,
    new-notebook dialog, deferred aspect capture) followed. Back and the notebook button both
    return to the Library host. The shared Library and Settings own those features.
  - [x] `LibrarySetupView` production wording (2026-10-05): recovery strings rewritten in plain
    language (no "lab", "replica" or "pending operations"); the lab title and boundary lines show
    only on the qualification setup screen, and the embedded view no longer repeats the detail the
    attention view already shows. Build-verified; those states can't be reached on a device without
    damaging a library.
  - [x] Sticky notes on the Ocean (2026-10-05, user's pen; "perfect" after fixes): live ink fine.
    Three bugs found and fixed: a side-button erase released before pen-up wedged the ink surface
    so nothing saved (`df479a8`, erase latched per contact); the swipe guard cancelled every touch
    on an open sticky, so none of its buttons worked by finger or pen (`327d9b3`); and a hold had
    to land within 16 px of a glyph or the note anchored to the whole chapter, stacking markers at
    the chapter start (`b9f15df`, nearest word). Refused edit ends and failed bridge actions now
    log their cause.
  - [x] A wedged edit had no way out except killing the app (`7fd73d7`): on Finish/Cancel the ink
    view drops a gesture or ink job with no pen input for 2 s (saved strokes stay), and a refused
    Finish no longer blocks Cancel or Retry in the page.
  - [x] Swipes that start on inline handwriting didn't turn the page (2026-10-05): the reader
    ignored any touch beginning on a generated slot. Now such a touch is tracked for swipes only
    (taps still open the handwriting; no hold or selection). Verified on the Ocean; Playwright test.
  - [x] Sync status timestamp survives restarts (2026-10-05): kept device-local in app-private
    SharedPreferences, keyed by a hash of library ID + server + account (never synced, never
    shown for another library), restored when the driver starts and saved on each idle. The
    status shows it while waiting, offline or paused, with the date when it isn't today. Unit
    tests cover restore, save, failure tolerance and a slow restore; the installed productionLab
    renders Settings → Sync, but its enrollment points at a retired tunnel, so the
    restart-survival check on a device waits for the next real-server pass.
- This is UltraBridge sync, not the paused C3 cloud Server deployment. Don't
  advance C3 as part of this.

## C2c. Global search, tags & stars, Annotations index — approved 2026-10-06

Design: [search and annotations](design-plans/2026-10-06-search-and-annotations.md). Fullscreen on
every device (C2b) is bookmarked until this lands.

Landed 2026-10-06 (`161b043`..`841c249`), unpushed at the time of writing. Implementation notes and agreed
v1 trims are at the end of the design note.

- [x] P0 refactors (no behavior change): `TextFold`, `ReaderReadingOrder`, `PreparedExportSession`,
  hoisted JS `navigateToAnnotation`, `openNotebookPage`.
- [x] P1 `ReaderCollections`: tags/stars on `content_anchor`/`content_reference` (no schema-hash change);
  deleted tag ids retire, so re-created names use the next deterministic generation.
- [x] P2 in-reader stars, tags and filters in Contents → Annotations.
- [x] P3 `SearchIndexStore` (local FTS4 index, `simple` tokenizer and LIKE fallbacks). The Ocean gets
  `FTS4_UNICODE61`.
- [x] P4 `SearchIndexer` fed by library triggers (`SearchInvalidation`, `search_dirty`) instead of
  per-path hooks; Settings → Device And Diagnostics → Rebuild Search Index.
- [x] P5 Search Everywhere overlay; `alexandria://book/{digest}/annotation/{id}`; open a book at an
  annotation. Rows are text only (agreed trim).
- [x] P6 Books → Annotations view (By Book / Recent; kind, tag/Untagged and Starred filters), chapter
  names from the reader's TOC (`bookOutline`), Manage Tags, book/notebook Star and Tags.
- [x] P7 Digest export: Markdown, Markdown + handwriting ZIP, PDF, from the Annotations view or one book's
  Annotations tab.
- [x] P8 page Star/Tags in the Pages view; docs.
- [x] Kotlin contract vectors include real collection rows; UltraBridge's Go validator accepts them in
  Stage 2.
- [ ] UltraBridge U1 (sibling repo, its own commits): explicit Go-side vector assertions for collection rows.
- [x] Hands-on pass on the Musnap Ocean (productionLab, user, 2026-10-06): Search Everywhere, Show on
  Shelf, the Annotations view and Export Digest all work. Seeded via `docs/test-plans/lab-seed`.
- [ ] Device pass beyond the Ocean (Boox, Viwoods, Go 6 II small screen) and a two-device tag/star
  convergence run through a disposable shared-mode `assetlab`.
- [ ] Later: Global Search thumbnails/ink slices; a By Tag grouping; selection-mode batch tag/star/export
  in the Annotations view.
- [ ] Reader chapter indicator shows the spine section number, not the book's chapter (user,
  2026-10-07): "Ch. 10" for a Gutenberg book's Chapter 1, because front matter takes sections 0–8
  (`shared-reader.js` `reader_chapter_short` uses `detail.index + 1`). Show the current
  table-of-contents entry (foliate's TOC progress), falling back to the number when a book has no TOC.
- [ ] Later (user, 2026-10-07): a simple sync status icon plus a manual Sync Now button in the Library
  header. It should sit in one fixed spot whether Notebooks or Books is showing (not in the reader or
  writer). Today, status and Retry Now live only in Settings → Sync → Status And Recovery. The icon
  should show at a glance: synced, syncing, pending changes, or needs attention (e.g. auth required,
  server unreachable).
- [ ] Later (user, 2026-10-06): retune Library density **Auto** so the Musnap Ocean (and similar 7–8"
  panels) resolve to Compact; the user picks Compact by hand there today.

## C3. Coordinated cloud client integration — PAUSED

Depends on [Server S2–S3](../../AragoniteAlexandriaServer/docs/remaining-steps.md).
Resume only when the user lifts the pause.

- [ ] Qualify actual tablet enrollment and ordinary merge with the cloud Server,
  including offline edits, retry/restart, credentials and schema/version admission.
- [ ] Run real tablet -> cloud -> second tablet transfer of notebooks, EPUB/MOBI/PDF
  originals, reading position, highlights, inline/sticky ink and corrected text;
  verify bytes, anchors, geometry, provenance and search results.
- [ ] Exercise deliberate authoritative restore, interrupted publication/adoption,
  stale offline peers and post-snapshot edits through that same deployed path.
- [ ] Verify compatible client/server versions and rejection/recovery for older
  counterparts before any production enrollment or cutover.
- [ ] Notebook tiles keep a stale page count after sync (2026-10-07, Ocean): a phone created a
  2-page notebook, and the Ocean's tile said "1p" although it had pulled every op. Switching
  Books → Notebooks showed "2p". `remoteApplied` → `notebookChanged()` seems not to refresh a tile
  that is already showing when a later pull adds pages.
- [ ] **Let a library move to a different server** (user, 2026-10-06). Once a library
  enrolls, its private credentials are scoped to that server + username
  (`ReplicaCredentialScope`), and Settings → Sync only reports "This library is already
  bound to a different server or username" (`DIFFERENT_TARGET`); the text says "changing
  them later requires recovery", but no recovery action exists. Found when moving the
  Ocean's productionLab library from an old assetlab tunnel to Alexandria Server: the only
  way out was to set the library folder aside so the app created a new one. Every tablet
  moving from UltraBridge to Alexandria Server needs this. Add an explicit, confirmed
  "Connect To A Different Server" (disconnect, keep local content, new device identity, then
  ordinary merge-enrollment on the new server), and handle a server whose address simply
  changed (same site, new URL).

Already done: the PDF plan records physical Tab/Go archive transfer and reopen,
desktop real-HTTP PDF sync, and isolated native restore. Do not relabel those as
missing; their remaining gap is the actual cloud/tablet combination.

## C4. Final device pass — next-to-last

- [ ] After functional changes settle, run the release matrix on the small Go 6 II,
  larger Boox, Viwoods alternate ink stack, Musnap Ocean (iReader firmware ink, see
  [findings](research/ireader-ahw-2026-10.md)) and generic Android/TCL fallback as
  available. Preserve installed data and use exact selected device identities.
- [ ] Cover menus/overflow, narrow layouts, templates/aspect ratios, PDF zoom and
  password cancel/retry, tall writing regions, erasing, Fountain taper, selection,
  text editing, lifecycle and first-transition refresh. Request human pen/ghosting
  observations separately from instrumentation/screenshots.
- [ ] Reader: detect a dead WebView renderer (`onRenderProcessGone`, or a renderer that never
  starts because ActivityManager marked it "process is bad" after a kill) and show an
  explanation with a way back to the Library, instead of a blank page. Seen twice on the Ocean
  (2026-10-04/05); only a reboot recovers. Reproduced 2026-10-06: one `am force-stop` from the
  Library screen was enough. On relaunch, ActivityManager refused `SandboxedProcessService0/1`
  ("process is bad"), the page's JS never ran, and the screen stayed white. Automation should
  leave the app with Back instead of force-stopping it.
- [ ] Boox pause/resume reconcile (suspected, unconfirmed, 2026-10-04 code reading):
  `MainActivity.onPause` calls `backend.release()` when `isEInk`, and
  `BooxInkBackend.release()` nulls `hostView`, which only `DrawView.setBackend` sets
  (onCreate). After a resume, the post-stroke unfreeze and reconcile `host.invalidate()`
  may silently do nothing and leave firmware-ink ghosting. Check on a Boox: lock and
  unlock (or switch apps), then write and erase. If confirmed, re-attach the host on
  resume or stop nulling it in `release()`.
- [ ] `app:readerlab` no longer compiles (found 2026-10-04): it compiles the notes
  `recognize/` sources directly, and since `b3da21d` `MlKitAccess` imports
  `app.notes.R` and `MlKitRecognizer` requires a `Context`. Give the shared
  recognize sources a resource-free seam, or pass the message in from each app.
- [ ] Exercise pseudo-locales/expanded text and scope any physical RTL limitations.
  Do not claim complete translations or RTL support based on string extraction.

## C5. Packaging and coordinated release — last functional gate

2026-12-31: The [Android preview](quick-start.md) has a signed package, illustrated
guide, sample book and emulator checks recorded in the [handoff](current-state.md).
The coordinated release and cloud cutover remain separate and pending.

- [ ] Produce the intended release-signed package, verify identity/certificate,
  and qualify in-place upgrade plus backup/restore on the final artifact.
- [ ] Record checksums, matching server/dependency versions, known limitations and
  the agreed distribution/cutover procedure; obtain the release go-ahead.
- [ ] After code settles, finish README, notices/licenses and branding/release
  documentation. No surprise feature work during that final housekeeping pass.

## Deferred / not automatic release blockers

Cross-document reference navigation/backlinks, user-visible general layers,
web reader, annotated PDF export, direct PDF-page ink, scanned-book OCR, full
language packs and further EInkWise experiments remain outside this checklist's
implementation commitment. PDF covers/session-password persistence and reader
permanent purge/offline-original eviction need explicit scope decisions, not
silent addition. The disposable sample article does not need migration.

For ownership rather than duplicate implementation, use the
[project map](../../AragoniteAlexandriaServer/docs/project-map.md).
