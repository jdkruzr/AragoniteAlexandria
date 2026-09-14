# D73 — integrated Viwoods qualification

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
following [book transfers](2026-09-14-alexandria-book-transfers.md).

## Device and isolation

AiPaper Mini, Android 13, 1440 × 1920, Google WebView 101.0.4951.74.
SSH/Termux on port 8022 and root package sessions install the separate
`com.aragonite.alexandria.qualification` application and matching test package.
Root is not an application dependency. No firmware service, accessibility setting,
SELinux policy, original ForestNote installation or Reader Lab installation was changed.
No production Server enrollment or data migration was performed.

Product APK SHA-256 (unchanged from D72):
`98e633ac10d56c64abc3cff4e2439ae17e4ff50a3c0bd20d77aa5ec24e60e142`.
Test APK SHA-256:
`e0ba4191fb52efc1b4150bbfdf8b84a3eb9d7ce71a342094ef7a3793971b2e8b`.
Both use the existing qualification debug certificate. Test fixtures use fresh,
isolated private databases, not the user's original library.

Original `/sdcard/ForestNote/default.forestnote` main-file SHA-256 is unchanged
before/after this automated pass:
`9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`.
This is a main-file comparison, not a captured live-WAL backup.

## Firmware automation boundary

The installed firmware's `com.android.server.FocusMonitorService` registers itself
as a UiAutomation service. Android rejects a second client with
`UiAutomationService com.android.server.FocusMonitorService@…already registered!`.
Root-launched instrumentation and `FLAG_DONT_USE_ACCESSIBILITY` both hit this guard.
Read-only inspection of `/system/framework/services.jar` confirms this monitor also
handles pen/focus and e-ink behavior. Temporarily unregistering it is a possible
experiment, not an applied workaround or a basis for normal-firmware signoff.

The handoff test now requires an awake/unlocked host instead of acquiring UiAutomation
merely to wake it. All ownership, teardown, persistence and timing assertions remain.
Book-transfer screenshots are optional with `-e captureScreenshots false`; geometry,
state and retry assertions still run. Default screenshot behavior is unchanged.
SSH `screencap` remains available for external evidence. Tests requiring an actual
accessibility tree are deferred, not silently stripped of their assertions.

## Verified automated results

Evidence directory: `/home/jtd/.cache/alexandria-viwoods-S2S9Um/`.

| Check | Result | Evidence |
| --- | --- | --- |
| Awake storage/recovery/ownership sequence | 21 phases passed, including restart proofs after intentional crashes | `/tmp/forestread-device-fVNsrZ/report.json` |
| Shared ink surface, preview and worker checks | 25 tests passed | `native-ink.log` |
| Integrated annotation edit/cancel/recreation, recognition update and renderer recovery | 4 tests passed | `reader-integration.log` |
| Native Settings, sync form, transfers, resources, writer toolbar, Text menu and page transitions | 19 tests passed | `settings-writer.log` |
| Annotation search/navigation, brush tile equivalence, paginated ink readback and recognition permission guard | 4 tests passed | `reader-browser-brushes.log` |
| Host runner guards | 6 tests passed | `node --test docs/test-plans/forestread-device/run.test.mjs` |

The 19-test batch selects the seven non-accessibility methods in
`SharedSettingsQualificationTest`, then all tests in `BookTransfersQualificationTest`,
`SharedSyncSettingsQualificationTest`, `SettingsResourcesQualificationTest`,
`WriterToolbarQualificationTest`, `WriterTextMenuQualificationTest` and
`WriterTransitionQualificationTest`, with `captureScreenshots=false`.
The four reader follow-ups select `annotationBrowserReadsCurrentRecognitionAndNavigatesWithoutAuthoring`,
`canonicalVisibleTilesMatchSharedSurfaceForEveryBrush`,
`sharedInkIsPaginatedRenderedAndReopenedWithoutAuthoring` and
`recognitionRejectsMissingConnectivityPermissionBeforeStartingTheSdk` in
`ReaderAnnotationRenderingTest`.

These are 52 passing instrumentation tests in addition to the 21 foundation phases.
Injected input/fake-backend checks do not establish physical digitizer latency or
glass cleanliness. Recognition fixtures do not establish an actual model download.
The sync form uses controlled transport results, not a live Server connection.

## Remaining gates and continuation

The user drew one continuous Fountain stroke in Shared Ink Session Check and reported
that it looked good. The status reached Saved In Shared Library with one stroke.
After force-stopping only Alexandria and reopening Setup followed by the ink probe,
the same unfinished session and its one stroke returned. Before/after screenshot
canvases (1440 × 1920 images, excluding the top 152px of chrome) are pixel-identical.
Evidence: `ink-before-reopen.png`, `ink-after-reopen.png`. The process changed from
26891 to 27658; no finish/checkmark action was sent. The user then confirmed that the
reopened drawing looked great in response to the explicit gaps/ghosting check. This
human observation is separate from the pixel comparison.

The same saved squiggle was opened in the integrated Reader annotation editor.
The user explicitly passed all three physical checks: selecting Pencil 8B and drawing
outside Penu dismisses the menu without ink; the following contact draws with pencil
appearance both live and after redraw; crossing that new stroke with Stroke Eraser
removes it whole, not pixel-by-pixel. The original Fountain stroke remains visible
(`after-penu.png`). These are integrated Reader checks, not Writer Penu signoff.

An explicit Writing Space request of 200 (from 20,000) stopped at 9,326 and reported
Space Kept Large Enough For Existing Ink. The complete squiggle remained visible.
Two + Three Lines increments followed by Apply grew the region again and reported
Writing Space Updated. Evidence: `shrink-minimum.png`, `shrunk.png`,
`space-minimum-actual.png`, `grown.png`. The user then drew quick Pencil 8B loops
and confirmed continued responsiveness without gaps or disappearing ink
(`resize-ink.png`). Finish Writing returned to the reader with the Fountain stroke
and pencil loops retained (`finished.png`).

The real Reader → Library → Settings → Sync → Settings → Library → Reader route
was exercised without connecting, enabling sync or saving configuration. Sync showed
Not Connected / local-only and Enable Sync remained unchecked. Screenshots of each
destination and return are retained as `library-transition.png`, `settings-transition.png`,
`sync-transition.png`, `settings-return.png`, `library-return.png`, `reader-return.png`.
The user explicitly confirmed that this Reader/Library/Settings/Sync round trip was
free of physical ghosting, alongside the Writer tool checks below. This human
confirmation is separate from the screenshots.
Reader, Library and Settings return captures match their corresponding pre-round-trip
captures over the app area (excluding the changing system status bar).

A new disposable notebook, Viwoods Writer Check, was created through the shared Library;
the user's existing Notebook 1 was left untouched. Its blank writer canvas fills the
available area without visible letterboxing (`writer-ready.png`). The native Writer
Penu was exercised separately (`writer-penu.png`): the user confirmed Pencil 8B
selection, dismissal-only first contact, drawing, whole-stroke erasing and Undo
restoring the stroke (`writer-undo.png`). This is not inferred from the Reader's pass.

Writer → More Tools → Settings → Back returned to the restored pencil stroke, then
Writer → Library → Viwoods Writer Check reopened it again. Canvas captures below
the 115px toolbar are pixel-identical before/after both routes (`writer-settings.png`,
`writer-settings-return.png`, `writer-library.png`, `writer-reopened.png`). The original
ForestNote main-file checksum was rechecked and still matches the baseline above.
The user then explicitly confirmed the Writer transitions were “ghostless,” closing
this physical-screen gate. Reopening initially selected Fountain rather than retaining
Pencil 8B; persisted ink still rendered as pencil. The follow-up below fixes that
pen-choice reset separately from the passed ink/persistence checks.
Sleep/wake is explicitly deferred in the awake report; the existing sleep runners
still require UiAutomation, including the manual-unlock variant. Full Compose
accessibility-tree tests need a different execution strategy on this firmware.

The physical Reader/Writer transition checks are complete; resume the larger integration plan.
Retain the user's physical ink and observations as separate evidence.
The Reader has saved the Fountain stroke and post-resize pencil loops. `ink-ready.png` records the
initial blank state. ENote logs show the Alexandria UID using the vendor rendering path.
Opening it also logged a 462 ms layout warning; steady-state pen latency is not yet
measured, and cold attachment cost remains a follow-up if reproduced in the real editor.
After this hardware checkpoint, resume sync history/reconciliation UI, full Settings
enrollment against a disposable Server and whole-library backup/restore. Live-server
activation remains a separate backed-up deployment gate.

## Writer pen-choice restoration follow-up

The local library's existing settings JSON now remembers `writerPenVariant` alongside
per-pen widths. Writer startup restores the stable pen name, remembered width and backend
parameters before editor loading. Restoration neither selects another tool nor invokes
persistence callbacks. Older settings default to Fountain; unknown future pen names use
Fountain for drawing without overwriting the stored name. No schema migration, ink-format
change, Reader pen setting or sync-contract change is involved.

20 focused JVM tests pass (Settings, tool restoration and pen widths), and five native
Viwoods tests pass: actual Penu choice/exact-width persistence across Activity recreation
and a new Writer, plus toolbar, Text menu and page-transition regressions. The restoration
test also verifies unknown-name fallback does not rewrite settings. Evidence:
`pen-restore-build.log`, `pen-restore-device.log`.

The same-certificate APKs were installed in place, without uninstalling or clearing data.
Final product APK SHA-256:
`f80348f44672f83c1a17d955ec7964f6620878a1acd9a6733a9a606e82fe894a`.
Final test APK SHA-256:
`aac9a62e4ea26e3e2ce75496bd2a2c39e602a0a11bddc8b03b8d8c69de1de9e9`.

In the interactive Viwoods Writer Check notebook, Pencil 8B was selected through Penu,
then retained across Library/reopen and a full app force-stop/restart. Evidence:
`pen-restore-reopened.png`, `pen-restore-process-reopened.png`. No new ink was injected;
the canvas matches `writer-reopened.png` pixel-for-pixel below the 115px toolbar.
The original ForestNote main-file checksum still matches the baseline. The device is
left on this notebook with Pencil 8B selected. These captures establish restored UI and
unchanged rendered ink, not an additional physical ghosting observation.
