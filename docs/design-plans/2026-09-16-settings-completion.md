# Settings completion

Return hook: [larger integration plan](2026-09-12-forestread-progress-review.md).
Production host wiring remains separate: [server integration](2026-09-16-alexandria-server-integration.md).

User scope: Library is home (no close button). Complete the Settings checklist using
the existing shared owner, not a second notebook-only store or sync controller.
Startup: Library / last notebook / last book. Manual full-page notebook transcription
with OpenAI-compatible and Anthropic-compatible model discovery and manual model entry.
Reader annotations remain ML Kit only in this checkpoint (the queued extension below
supersedes that scope for future work). Calendar connection and Queued Jobs. Recycle
retention/recovery. Device section contains debug logs only. Reading/annotation defaults;
image zoom and navigation are inherent behavior, not additional settings. About stays as is.

## Safety checkpoint

Production Neptune (198.51.100.10), online SQLite backup API, 2026-09-16 23:08 UTC:
`/home/sysop/backups/ultrabridge/20260916T230847Z/`.
Both `ultrabridge.db` and `ultrabridge-tasks.db` passed `PRAGMA integrity_check`.
UB container remained running. These are separate consistent database snapshots, not
a filesystem/media backup or a transaction spanning both databases. Backups contain
private data and credentials; restricted directories, never committed to Git.

## Work checklist

- [x] Production database backup and validation.
- [x] Independent local backup copy and matching hashes: `/home/jtd/backups/ultrabridge/20260916T230847Z/`.
- [x] Library home and startup preference.
- [x] Transcription settings, model discovery, explicit save/test, existing Writer action.
- [x] Handwriting model inventory, safe management and recognition backfill.
- [x] CalDAV configuration, test and shared-owner queued jobs.
- [x] Storage/offline/cache controls and recycle retention/recovery (limits below).
- [x] Debug logs only under Device And Diagnostics.
- [x] Reading and annotation defaults, no draft-triggered reflow.
- [x] Remove completed/out-of-scope checklist cards; keep About.
- [x] JVM/browser/device verification; this document accompanies the checkpoint commit.

No live-server replacement, real CalDAV task creation, or page upload is needed for
qualification. Use fixture endpoints/databases. Preserve device libraries and signing.

## Implemented behavior

- The interactive launcher enters the selected library automatically once ready; the
  diagnostic launcher remains for isolated qualification and setup/recovery states.
  Library has no close button. Android Back from Library backgrounds the task;
  from Reader it returns home unless an ink edit must first be finished/cancelled.
  Startup defaults to Library; unavailable last documents fall back to Library.
- Settings uses real destinations, common section/form chrome, XML strings and explicit
  Save/Apply controls. Reader defaults merge with saved book-specific keys; no reflow on
  form edits. Default annotation height, pen/thickness and highlight contrast are local
  preferences, not changes to stored ink coordinates. About remains unchanged.
- Transcription supports both provider protocols, manual model identifiers and bounded,
  paginated discovery without credential-bearing redirects. API keys use the existing
  encrypted credential backend. Test sends a text-only probe; actual page upload still
  requires the Writer's explicit endpoint action. Discovery does not assert vision support.
  The OpenAI Docs skill guided protocol verification against the official
  [OpenAI model listing](https://developers.openai.com/api/reference/resources/models/methods/list)
  and [Anthropic model listing](https://platform.claude.com/docs/en/api/models/list).
- Handwriting remains local ML Kit: language inventory/download/remove, automatic first
  model preparation, missing/stale writer backfill, explicit re-recognition and cancellation.
  Guarded publication compares the original ink/text snapshot before authoring client OCR;
  reader publication retains its canonical input/version fences. Removing the active model
  is blocked. Re-recognition explicitly warns that existing transcriptions will be replaced.
- Calendar has encrypted credentials, a read-only Depth:0 collection test, disconnect,
  paged Queued Jobs, retry/cancel/drain and one drainer owned by the shared library.
  Pending jobs block switching account/collection. Restored snapshots cannot send queued
  jobs while fenced offline. Cancelling does not recall an already-sent request.
- Storage reports original-book usage/offline availability and can remove regenerable
  cover cache only. Recycle Bin restores writer entries and reader books/annotations;
  reader restore checks the displayed deletion version atomically and requires a live parent.
- Device And Diagnostics contains only Debug Logs. Logs are bounded; shared writer logging
  suppresses arbitrary message bodies, and the shared owner logs only curated lifecycle/status
  events. No credentials or handwriting text are added by these settings.

## Deliberate limits and follow-up

- [x] **Shared durable endpoint-recognition queue (user-approved, 2026-09-16).**
  Implemented in the [reader/library follow-up](2026-09-16-reader-library-recognition.md).
  One app-side queue serves full-page transcription, reader annotations and
  lasso-selected handwriting, reusing the existing endpoint client, provider/model
  configuration and encrypted credentials. Before this follow-up, the full-page endpoint
  action was a direct request with an error on failure; the integrated app now queues it.
  UltraBridge's server OCR queue is separate and does not cover an offline tablet.
  - Choose on-device ML Kit or endpoint recognition in Settings, not a separate
    endpoint action for every annotation/selection. Keep ML Kit as the default;
    clearly disclose handwriting uploads when endpoint mode is selected.
  - Persist pending work across process death/restart. Unreachable endpoints leave
    work queued for retry on connectivity/foreground recovery with backoff; no
    silent fallback to ML Kit. Show queued/retry/error states and allow cancellation.
  - Capture target identity and ink revision; deduplicate work and reject stale
    results after edits/deletion. Recheck provider choice before upload/publication.
    Keep credentials out of job payloads. Preserve client-authored recognition
    provenance rather than turning results into server OCR.
  - Retain selection-job results without applying them to a different or vanished
    lasso selection. Define result retrieval before wiring deferred selection actions.
  - Verify offline enqueue, restart, successful retry, duplicate suppression,
    cancellation, provider changes and stale-result guards using fixture endpoints;
    no real handwriting uploads or paid requests are needed for qualification.
  The user's active recognizer is not changed by installing this implementation.
  Return to the larger integration plan after this slice.
- Notebook/folder permanent deletion and retention use the existing writer implementation.
  Reader books/annotations remain recoverable; safe shared permanent purge is **not** added.
  This limitation is stated in the UI, not hidden behind a nonfunctional button.
- All downloaded originals remain offline. Only derived covers can be cleared; original
  asset eviction requires a separate cross-device availability policy.
- New form drafts are discarded on Back/recreation unless saved. Existing notebook-default,
  language and sync editors retain their established draft handling.
- About's existing licenses placeholder is untouched as requested. Image zoom, navigation,
  native-preview and other unrequested device-tuning checklist cards are removed.
- No paid provider calls, user-page uploads, real CalDAV writes, server rebuild, publication
  or adoption were performed. Production route integration remains the return hook above.

## Verification

- Android qualification unit tests: 528 passed. Format JVM tests: 309 passed.
- Standalone reader core: 88 passed, 7 HTTP/server-fixture tests skipped.
- Shared reader/annotation browser: 17 passed, including failed startup resume, saved-default
  application, annotation-height scaling, narrow layouts and unchanged ink aspect ratio.
- Mini supported instrumentation: 11 passed, including new startup Save/Back, invalid
  reading defaults/Apply, shared pen persistence and complete destination rendering.
- Two broader accessibility-driven checks cannot run on this Mini because its firmware's
  FocusMonitorService already owns UiAutomation; that attempt crashed the runner, not a
  Settings assertion. Supported tests were rerun separately. Boox remains useful for that
  accessibility coverage. Physical panel ghosting still requires human observation.
- In-place package-session upgrades preserved the installed signing certificate
  `e91d14f5065a1eb6cfbd42aee993b51c6cb16f7cc21d4879b0b4db1e136f9680` and existing library.
  Final qualification APK SHA-256:
  `c149b8bebbb7b270835e1bff6b3d2c5136fb210a5aa94e361830d4b96dbf2c1c`.
- Interactive cold launch was checked on the Mini: selected Library opens directly,
  without the old qualification-launcher stop. Library and Settings screenshots confirm
  the missing X, complete destination list and shared rounded control chrome.
- Logs: `~/.cache/alexandria-settings-{test,reader-core,browser,mini-supported}.log`.
  Screenshots stay in `~/.cache/`, not the repository or device Downloads.

Database backup SHA-256 values (identical remote/local):

- `ultrabridge.db`: `a11350df05c27404e412eaa6fca690bc7409e7f95c3df8ad3f0287581a32c31d`
- `ultrabridge-tasks.db`: `ce19a33ca6fd8a102e65dde4e15b9328dfc07d9f0ee9f3558ef266c923675fa5`
