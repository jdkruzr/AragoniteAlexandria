# PDF books, sticky annotations and corrected transcription

Return hook: [client integration/release checklist](2026-09-12-forestread-progress-review.md).
This explicitly supersedes PDF's former deferral. Do not promote the release or port an
obsolete annotation contract to the cloud-native server while this work is incomplete.

> **Status, 2026-09-29.** Implementation is committed and pushed (client `a31b957`,
> UltraBridge `17333fc`) and passed fresh unit, browser, Stage 2 and Go 6 II checks;
> see C1 in [remaining steps](../remaining-steps.md). Every hardware item listed under
> "Resume here" was closed by the dated September 21 sections below: Go and Tab PDF
> rendering, password flow including Android Back, pen/sticky/correction work, the
> 77-page cartographic PDF, crowded/tall/image-anchored stickies, real-HTTP sync and
> restore, and two-device archive transfer with correction. The **only** open item is
> tablet → cloud Server → tablet transfer, tracked as C3 and paused by the user.
> "Current limits" below still applies. Sections after this note are the historical log.

## Approved scope

- PDFs are Books; preserve original bytes, including encryption, and existing asset sync.
- Fixed-page reading: fit page/width, pinch zoom/pan, page navigation, embedded contents,
  extractable-text search, ordinary password decryption. No scanned-book OCR, direct page
  ink, proprietary DRM or certificate encryption, or annotated-PDF export this cycle.
- Sticky notes hold handwriting using the existing ink/editor/recognition machinery.
  A collapsed marker opens a floating card; the document does not move or reflow.
- Finger long press opens one context menu. Add Sticky Note is always available where
  an anchor is resolvable; images also offer Zoom Image. A drag/second contact cancels
  the hold. Stylus/palm contacts while writing cannot open it.
- PDF anchors use page identity/index and coordinates in canonical page space, never
  viewport pixels. EPUB/MOBI anchors use the nearest word, then image/section fallback.
- Moving an anchor and resizing a writing card are distinct; retain the existing
  minimum-ink-extent rule. Multiple nearby markers remain individually reachable.
- Edit Transcription is shared by inline and sticky notes and the annotation browser.
  Corrections are separate from machine output, synced, authoritative for display/search,
  and protected from background recognition. Changed ink marks a correction for review;
  explicit replacement must not silently discard it.
- Passwords are not put in synchronized records. Optional device-only retention is a
  separate credential concern. Original PDF encryption does not encrypt our annotation
  database or derived caches; communicate that boundary.

## Implementation sequence

- [x] Shared correction persistence, conflict guards, machine-result preservation and search.
- [x] Correction editor in the annotation menu and browser; native/browser regressions.
- [x] Versioned sticky anchors/projection and shared server contract parity.
- [x] Floating sticky cards and unified contextual long press across reflowable books.
- [x] PDF renderer/import, secure packaged resources and password flow.
- [x] Fixed-page navigation/search, zoom, sticky placement, portable resume/TOC implementation.
- [x] Sync/archive/restart/cross-device qualification and real-device acceptance.
  Closed 2026-09-21 (sections below), except live cloud-Server tablet transfer: C3.

Keep document parsing and native storage off Android's main thread. Bound renderer
allocations, cancel stale page renders, and retain the existing untrusted-book/native
bridge separation. Do not deploy or replace any production library during development.

## Local checkpoint — September 20

Implementation is present locally; checked boxes above describe implementation, not
real-device release acceptance. The user requested a pause after local checks and will
reconnect the Go after returning home. ADB currently has no connected device.

- Qualification APK assembly and Android JVM tests pass: 544 tests, no failures/skips.
- Standalone reader core: 115 tests, no failures; seven environment-dependent HTTP
  integration tests skipped. These are not evidence of a live server round trip.
- Updated Go reader contract, search and store packages pass with the race detector,
  consuming regenerated Kotlin contract and reducer vectors.
- Full reader browser suite passes: 150 tests. Updated the saved-highlight test to
  distinguish action buttons from the already-added menu scroll-hint buttons.
- PDF browser fixtures cover portrait/landscape geometry, actual page counts, outline,
  extracted-text search, password retry/cancel, rotated raster-page sticky placement
  and two-finger zoom. EPUB/MOBI sticky tests cover creation, editing, resizing,
  reopening/deletion and long-press cancellation without document reflow.

New annotation semantics use existing synchronized columns: version-two sticky anchors
and author-scoped correction producers. Machine recognition remains separate; an
explicit correction reset reveals machine output, and changed ink marks corrections
for review. PDF originals remain byte-for-byte intact. Passwords are session-only and
never sent to native storage/sync. PDF encryption does not encrypt annotation records.

Server changes are local in `/home/jtd/ultrabridge`; old servers must not be assumed to
accept the new PDF/correction contract. No production service was deployed or changed,
and the cloud-native server has not been ported. Client/server edits remain uncommitted;
this checkpoint is not a claim that the new work has been pushed remotely.
*(Superseded 2026-09-29: both sides committed and pushed; see the status note above.)*

### Resume here

*Historical (September 20). All three items were closed on September 21; see below.*

1. Signed in-place Go installation, then qualify its actual WebView: PDF rendering,
   password dialog, extracted search, zoom, pen input, sticky placement/resize/reopen,
   correction editing, refresh/ghosting and large-document responsiveness.
2. Exercise restart, backup/restore and transfer between devices with different page
   geometries; run isolated HTTP sync acceptance with the updated server contract.
   Include correction conflicts, explicit reset and recognition after changing ink.
3. Expand edge-case checks for image-anchored stickies, crowded markers, move/retry
   failures and very tall cards. Image-anchor browser jumps currently need inspection
   when the image is later than the first screen of its section.

Current limits: PDF tiles use title fallback rather than extracted covers; no saved
password option. Import does bounded header/trailer preflight, while structural parsing
and decryption happen on open. A malformed file can therefore import and fail to open.
PDF annotation entry is sticky-only in this implementation; PDF text highlighting,
direct page ink, scanned-book OCR and annotated export are not implemented.

## Go device checkpoint — September 21

- Go 6 II `6D02351A`, Android WebView `146.0.7680.178`; certificate-matched
  qualification APK installed in place, preserving the existing library.
- Synthetic portrait/landscape PDF imported via the ordinary Android document picker.
  Automated file-row taps were ignored, so the user selected the test file manually.
- Found a display failure that geometry-only browser tests missed: the PDF canvas had
  nonwhite pixels but appeared blank in the Go WebView. Presenting the same bitmap as
  a decoded image made it visible. PDF pages now publish decoded blob images, retaining
  the old page until the replacement is decoded and releasing replaced blob URLs and
  render buffers. Document parsing remains in the PDF.js worker.
- Rebuilt and installed that fix. Verified visible PDF content, previous/next, outline
  navigation, extracted-text search, Fit Page/Width, actual page counts and restored
  page position. Portrait ratio remained 0.6; Fit Width matched the reader viewport.
- A WebView touch hold opened Document Actions; Add Sticky Note created a persistent
  page anchor and attached the native Fountain editor with navigation locked. Native
  screenshot confirmed the bordered writing area. The user wrote a phrase and loops
  with Fountain and reported that it looked good. Finish, close/reopen, page away/back,
  reattachment to the native editor and a cold process restart preserved the same ink
  hash (`d7c5c218…b063`). Saved-ink screenshot confirms the phrase and loops survive.
- Corrected the machine result to `A short phrase`; the correction persisted through
  reopening and cold restart without changing the ink hash, and annotation-index search
  returned it. A two-touch zoom moved the marker with the PDF; Fit Page restored the
  view and the marker reopened the same note. Password/raster import tests are next.
- Seven focused browser PDF/sticky tests pass after image presentation changes;
  added a screenshot-pixel assertion so a populated-but-invisible backing buffer is
  insufficient evidence of successful rendering. Password, raster PDF, large-document,
  cross-device and live sync qualification remain open on hardware.

Temporary device files for this pass: `/sdcard/Download/Alexandria PDF Check.pdf`,
`Alexandria Password Check.pdf`, `Alexandria Scan Check.pdf`, and `/sdcard/window.xml`.
Local evidence is in `/tmp/alexandria-pdf-device-IBhgUl/`. Test books imported into the
library are independent of the Downloads copies; preserve handwritten test work.

### Handoff to Tab Ultra C Pro

The user needs the Go 6 II and requested a switch to the Tab Ultra C Pro. Stopped with
the Go in Library, no active writing session or password prompt, four books retained.
The user's ink and correction remain in the original PDF test book. Do not assume the
new tablet already has that library or the same signing identity; inspect before install.

- The user imported both password and rotated raster fixtures through the picker.
- Fixed a native Library overlay hiding the WebView password prompt. A trusted prompt
  visibility message now reveals the reader; failed/cancelled opens restore Library.
  Password-entry time no longer consumes the 60-second renderer-startup deadline.
  Android Back forwards cancellation to the password dialog, and closing clears/blurs
  the password input. These changes are installed on the Go.
- Go: visible password prompt, incorrect-password retry, correct-password open and
  cleared password input pass. Cancelling a later password open restores the previous
  scanned book internally and visibly returns to Library. Actual Android Back still
  needs a hardware pass; its browser regression passes.
- Go: rotated raster fixture renders its checkerboard with aspect ratio 1.666667 and
  no selectable text. Native sticky/ink testing on that raster page remains next.
  *(Closed on the Tab below; Android Back closed in the password follow-up.)*
- Android build and JVM suite pass; 14 focused PDF/shared-reader browser tests passed,
  followed by all six PDF tests including prompt-state sequencing and Android Back.
  No server deployment, live-sync transfer, or cloud-native port occurred.

### Tab Ultra C Pro initial pass

- Connected as `869274f1`: Android 13, 1860×2480, Google WebView `151.0.7922.199`.
  No Alexandria package was present. Installed the qualification APK alongside existing
  `com.forestnote`, then created a new isolated local test library; no legacy data or
  server enrollment was changed. This is not a cross-device sync acceptance result.
- Copied the same three synthetic PDFs to Downloads and imported the rotated raster
  fixture through the ordinary picker. Injected picker taps work on this device.
- Image-only page rendered at 960×576 CSS pixels. Two-touch zoom produced 1920×1152;
  Fit Page returned it to its original aspect/size. A touch hold at a page-relative
  position opened Add Sticky Note, and the native Fountain editor attached with
  navigation locked. Native screenshot confirms the bordered box above the scan.
- Ready for user pen input on annotation `selection-4244a7fb-0fe3-4ad1-b891-4bac74f67839`.
  The user subsequently wrote a phrase and loops, reporting no lag, gaps or ghosting
  ("smooth as glass"). Finish and reopening restored the same saved ink; screenshot
  `/tmp/alexandria-pdf-device-IBhgUl/tab-scan-saved.png` confirms the visible result.
- After a page turn away/back and 2× pinch zoom, normalized marker position remained
  approximately `(0.25, 0.75)` on the rotated page. Saved ink hash remained
  `ca15b7b27b5e2f47cffdab3d5a67271ff549395db798d9203f13014ad9712495`.
- Imported the password fixture on the Tab, but its password/restart qualification
  was interrupted by repeated USB disconnects. Laptop kernel logs show USB descriptor
  read errors `-71`; the app process remained alive. Requested cable/port reseat.
  Do not mark Tab password, timeout or cold-restart tests passed yet. The Go retains
  its earlier password and restart acceptance results.
- After moving USB to port `7-1`, the Tab reconnected and the password checks resumed.
  Full browser regression after the PDF display/prompt fixes: **151 passed**; Android
  qualification JVM results: **544 passed**, with no failures or skipped tests.

### Password dialog spacing and copy follow-up

- Added shared form-body/action-row spacing tokens to the password, PDF Controls,
  and transcription dialogs. Password input is on its own row; buttons and prose
  are inset from the popup frame. Browser coverage includes 320px width, a short
  360px viewport, RTL, reachable cancellation, and unchanged title/button casing.
- Changed instructions, explanations, errors, and status copy in the shared reader,
  Settings, Library, sync, recognition, and writer resources to sentence case.
  Titles/actions keep Title Case; proper names, resource identifiers, format
  placeholders, and user/book text are unchanged. Convention documented in
  `docs/development/ui-copy.md`; reader strings still have one Android-owned source.
- Tab: inspected native screenshots with keyboard hidden and shown. Incorrect
  password retries show sentence-case feedback. Actual Android Back first hides
  the keyboard, then cancels the prompt, clears the password, and restores native
  Library. Correct-password open also passed after extended prompt time before
  this UI-only follow-up. USB stayed connected on `7-1` throughout these checks.
- In-place upgrade/cold reopen preserves the raster sticky's exact ink hash
  `ca15b7b27b5e2f47cffdab3d5a67271ff549395db798d9203f13014ad9712495`;
  its marker resolves and saved image decodes on reopening. No new pen input needed.
- Qualification APK build, Android test-source compilation, and the existing 544
  JVM tests pass; the full updated browser suite passes **155 tests**.
  Cross-device/live-server acceptance and large-PDF hardware checks
  remain separate; no server deployment or library transfer was performed here.

### Large PDF and sticky edge-case qualification — September 21

- Imported the user's `~/Downloads/cartographic.pdf` (105,255,200 bytes, 77 pages)
  on the Tab. This exposed a real WebView range-stream failure: native pre-seeking
  duplicated WebView's own seek. The book response now leaves seeking to WebView,
  bounds the absolute range end, and avoids duplicate Content-Length. Actual prefix,
  middle and tail requests returned exact source bytes. The isolated native
  `webViewBookRangesReturnExactMiddleAndTailBytes` test passed.
- Numbered jumps, rapid page turns, extracted-text search across all 77 pages and
  two-touch zoom/Fit Page passed. User page flipping overlapped part of the run;
  this is functional exercise, not a controlled performance benchmark or memory soak.
- Crowded markers now pack within the viewport and overflow groups have a picker.
  Browser checks cover crowded lower-edge markers, group overflow, move/retry identity
  preservation and 60,000-unit cards. Native cartographic checks covered three crowded
  markers, moving one without changing identity/hash, and reaching the final tall-card
  slice. The three agent-created empty notes were soft-deleted afterward; user ink was
  untouched. Full browser suite at that checkpoint: 160 passed.
- The reported bad ghosting occurred when instrumentation exited to the launcher;
  returning to Alexandria cleared it. It was not reported as a PDF page-turn failure.
  EinkWise probing is documented separately in `../research/boox-einkwise-2026-09.md`;
  the original complete app configuration was restored and the user deferred further
  firmware changes.
- Imported `Alexandria Image Anchor Check.epub` (display title "Let’s Get Unpleasant")
  on the Tab and created an empty sticky on the late-chapter diagram, screen 5.
  Navigated back to screen 1, opened Contents → Annotations, and selected the sticky.
  The reader returned to screen 5; closing the card exposed the complete 300×160 CSS
  pixel image and its marker. The anchor reported resolved, with the same annotation
  ID/hash. Screenshot `image-sticky-return.png` in the session evidence directory was
  visually inspected. The agent-created empty note was soft-deleted to the Recycle Bin;
  no user annotation was changed. Left the device in Library.
- Tightened the late-image browser regression: the iframe covers the entire laid-out
  chapter, so its clientWidth is not a visibility check. The assertion now translates
  image bounds into host coordinates and intersects the reader viewport, rejecting
  subpixel edge slivers. All seven focused sticky tests pass after this change.

Return to the larger checklist at PDF/sticky backup-restore and isolated HTTP sync /
cross-device qualification. Restart acceptance above does not close those gates.
No production server deployment, archive round trip or cross-device transfer was
performed in this edge-case pass. EPUB image anchoring is checked on hardware; a
separate real MOBI image-anchor hardware pass is not claimed.

### PDF recovery and real HTTP checkpoint — September 21

- Added `ReaderHttpInteropTest.pdfStickyAssetsCorrectionsAndPositionSurviveHttpAndServerRestart`:
  two independent SQLite replicas, actual authenticated loopback HTTP to a freshly built
  disposable UB assetlab, three-chunk PDF original transfer, exact-byte comparison,
  normalized page anchor, 60,000-unit card, unchanged ink fingerprint and reading position.
  Different offline corrections by the same author on both replicas converge while
  machine and correction producer rows remain separate. Closing/reopening both clients
  and restarting the server preserves the state; new ink marks the correction for review,
  and explicit reset reveals fresh machine recognition after another HTTP exchange.
- Extended the existing authoritative publication test with a PDF/sticky/correction
  variant, reusing its lost-publication-reply/server-kill/restart/offline-peer adoption
  sequence. The downloaded replacement includes exact PDF bytes, ink, anchor, height,
  correction and reading position. Old offline work remains behind the replacement
  fence, and post-snapshot ordinary edits still synchronize after adoption.
- On Tab Ultra C Pro, the new
  `SimpleRestoreQualificationTest.pdfStickyCorrectionAndOriginalBytesSurviveActualReplacementAndReopen`
  passed against an isolated qualification workspace. It uses the actual backup archive,
  replacement coordinator and reopened store: original PDF bytes, sticky ink/geometry,
  correction/search and reading position survive; post-backup deletion and writer ink
  are removed; new handwriting remains writable and marks the correction for review.
  The interactive library was never restored or enrolled, and the app was relaunched
  into its ordinary Library after instrumentation finished.
- Final standalone reader suite: **117 tests, zero failures/errors/skips**, with
  `FORESTREAD_TEST_SERVER` set. New native restore test: **1 passed**. Qualification
  test APK compilation and `git diff --check` pass. Evidence:
  `/tmp/alexandria-pdf-sync-KiIPh3/` (`reader-suite-final.log`, `device-restore.log`).
- These synthetic multi-chunk PDF byte fixtures qualify storage and transport, not
  structural PDF rendering. Real rendering has the separate cartographic/raster/password
  evidence above. The HTTP asset transfer case drives production AssetTransfer after row
  receipt, not the Android foreground scheduler. This is not two-physical-device acceptance.

Remaining gate: actual differently sized physical-device transfer/render/reopen, including
corrected transcription. No production deployment or cloud-native port occurred. Read-only
inspection found the cloud-native server at commit `8537fd4`, with existing uncommitted
branding/experiments changes preserved, PostgreSQL/object storage architecture and no
ForestNote source adapter directory yet; it is not interchangeable with the qualified
SQLite UB fixture. Keep that port as its own staged effort after PDF qualification.

### Two physical Boox devices — September 21

- Added explicitly opt-in `PdfCrossDeviceQualificationTest` phases. Export reads the
  existing interactive source library; imports/restores and correction edits use named
  isolated workspaces, never either device's active library. Phases require a restricted
  run ID and explicit instrumentation arguments; ordinary suites skip them.
- Tab Ultra C Pro `869274f1` exported its actual four-book library (105,095,555-byte
  archive) including the user's eight-stroke raster-PDF annotation. The Go 6 II
  `6D02351A` restored it into `pdf-transfer-sep21a`, then reopened it in a separate
  instrumentation process. PDF SHA-256, eight strokes' projection fingerprint,
  canvas width/height, normalized anchor, machine transcription and reading position
  matched the source manifest. The annotation browser opened the card with decoded
  saved ink; screenshot was inspected and bounds fit the smaller viewport.
- In ONLY that Go test copy, corrected text to `A phrase and loops.` and exported a
  new archive. Restored it into the Tab's separate `pdf-transfer-sep21b` workspace.
  All preservation checks passed, followed by a fresh-process reopen including an
  assertion that the annotation browser actually displays the corrected text.
- The rotated raster page was 540×324 CSS px on the Go and 960×576 on the Tab,
  preserving its 5:3 aspect ratio. The same ink rendered inside fully visible cards
  on both screens, with unchanged fingerprint `ca15b7b27b5e2f47cffdab3d5a67271ff549395db798d9203f13014ad9712495`.
  This is framebuffer/layout evidence, not a new human pen-latency/ghosting observation.
- Verified the Tab's ORIGINAL annotation afterward against the original manifest:
  original ink and uncorrected transcription remain unchanged. Returned both devices
  to their ordinary libraries. No production server or device enrollment was changed.
- Initial Go rendering assertion timed out because the test looked outside the PDF
  iframe; fixed the selector and the separate-process reopen passed. One Tab reopen
  was interrupted by starting the next test too early; not counted as acceptance.
  The subsequent uninterrupted reopen passed. Source export, Go reopen/correction
  export, Tab import/reopen and original-source verification all have passing logs.
- Evidence: `/tmp/alexandria-cross-*.log`, `/tmp/alexandria-cross-{go,tab}.png`, original
  and corrected archives/manifests under `/tmp/alexandria-cross-*`. Source archive hash
  `7f1293ae87105b18a2d892ac53955a6ded6595752956450dd3b2523398a62e5a`.

This closes the physical cross-geometry archive/render/reopen/correction check. It does
NOT claim tablet-to-tablet live-server PDF transfer: real HTTP row/asset/publication
acceptance above uses desktop replicas; actual tablet transport has its earlier
non-PDF qualification. Retain that distinction for the coordinated-server release pass.
