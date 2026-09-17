# Reader, library and shared recognition follow-up

Return hook: [larger integration plan](2026-09-12-forestread-progress-review.md).
Extends the [Settings checkpoint](2026-09-16-settings-completion.md); its historical
ML-Kit-only reader scope is superseded by the explicit recognizer choice below.

## User decisions

- Screen-sized whole-book pages, recomputed after font/spacing/viewport/annotation reflow.
- One Settings choice controls normal handwriting recognition in Reader and Writer.
  Endpoint outages queue work, rather than silently falling back to ML Kit.
- One durable endpoint queue for full pages, annotations and lasso selections. Reuse
  provider configuration, encrypted credentials, transport and the shared library owner.

## Implemented

- Annotation browsing orders by current chapter/text anchor, including accepted or
  active anchor adjustments. Cancellation restores the previous order. Metadata-only,
  bounded sorting; ink is not decoded to order the navigation list.
- Contents sits before the previous-page button with a separator. Chapter display uses
  `Ch.`. Whole-book page/percentage progress follows Aa; tapping toggles `Comp.`/`Rem.`.
  A separate offscreen Reader uses the same layout/compositor and current geometry,
  measuring one chapter at a time and yielding between chapters. It pauses for editing
  and cancels stale generations. It does not navigate the visible book or author progress.
  DOM layout remains in WebView, not an Android main-thread database/network operation.
- Actual page turns, links and TOC jumps save portable source positions through the
  existing `reader_position` transport. Reopening chooses the newest supported,
  non-dismissed position across this single author's devices. No re-authoring on resume,
  typography reflow or pagination; pulled progress does not jump an already-open reader.
  Annotation-browser preview jumps retain their existing non-authoring behavior.
- Notebook Tiles/List lives on the count/breadcrumb row. Long-press starts notebook or
  book multi-selection; book selection supports atomic Trash/Restore and Finish Selection.
  Trash requires confirmation; merely selecting does not open or delete documents.
- The writer reticle remains Viewport (zoom/Fit/Auto/lock). Existing responsive toolbar
  overflow already moves nonessential tools into More; essential pen/eraser/More remain.

## Shared endpoint recognition

`RecognitionQueue` and `RecognitionJobRunner` own durable job state and retry/publication
semantics. `EndpointRecognitionJobs` is the one owner-retained Android worker and provider
adapter. Reader and Writer entry points enqueue references rather than making their own
HTTP requests. The old unintegrated writer path is retained; the shared application uses
the queue. The same page snapshot helper serves exports and endpoint rendering.

- Settings → Handwriting Recognition selects endpoint mode with an explicit Save and
  upload/cost disclosure. Default remains ML Kit. Endpoint configuration/model discovery
  stays in the existing Full-Page Transcription form; credentials are never copied into jobs.
- The queue is a local-only table in the existing library connection, scoped to the local
  actor, not a new database, Rhizome outbox, or server OCR producer. Restored snapshots
  cannot send; another replica does not inherit these pending uploads.
- Jobs persist target, input/configuration fingerprints and versioned references. Repeated
  automatic sweeps deduplicate; changed input supersedes pending work. Cancelled work is
  not resurrected by background scanning. Explicit full-page/re-recognition requests can
  deliberately request a new result. Existing current text is preserved by backfill.
- Network failures retry with bounded exponential backoff. A new network route wakes
  offline jobs, but does not bypass provider rate-limit delays or authentication failures.
  Authentication/configuration/invalid-response failures remain visible for manual retry.
  Requests are cancellable and response/image allocations bounded; aspect ratio is preserved.
- Responses are persisted before publication. Storage retry reuses the stored text, not
  another upload. Ink/prior-text guards and a queue-lease check run at publication. Results
  remain client-authored and flow through the existing sync/search paths.
- Lasso results stay available under Queued Recognition Jobs (preview/Copy) or by recognizing
  the same unchanged selection again. A quick result can use the still-active matching
  selection. Delayed results never insert text or create a CalDAV task on a different page.
- Foreground/network hooks wake the worker; app shutdown cancels/joins it before SQLite
  closes. There is no promise of running while the app is closed. Cancel cannot recall an
  upload already sent, and ambiguous network failures can cause a provider to process a
  retry twice; the local queue does not claim provider-side exactly-once billing.
- The OpenAI Docs skill informed HTTP error/retry classification, checked against the
  official [error-code guidance](https://developers.openai.com/api/docs/guides/error-codes).
  No real provider requests, paid calls or user handwriting uploads are part of qualification.

## Verification and remaining checks

- Android qualification JVM suite: 530 passing.
- Reader JVM suite: 104 passing, seven skipped. Restart/backoff/lease recovery, cancellation/retry fencing, publication
  replay without re-upload, all three target types, input/provider changes, foreground
  cancellation, network wake versus rate limits, annotation ordering, bulk book lifecycle,
  and reading-position relay/resume covered. Seven server-fixture tests require their
  separate HTTP harness and remain skipped by the standalone run.
- Browser suite: 21 passing, including screen-page arithmetic, geometry/Apply recalculation,
  remaining toggle, invisible-renderer cleanup, 360px toolbar fit, and navigation-only
  position authoring, alongside existing selection/annotation/menu regressions.
- Mini qualification: eight tests passing, using synthetic ink, isolated databases and an injected endpoint
  transport. Includes notebook/book long-press, annotation browser and actual WebView
  page counting, Settings lifecycle/retry, and all three endpoint target types. The older
  recognition Settings test now avoids Viwoods' reserved UiAutomation service and holds
  its deliberate failure until explicit retry (foreground entry may retry preparation).
  Human review still establishes physical ghosting/pen feel and real-provider
  recognition quality; screenshots or canned transcriptions cannot establish those.
- Production server routes and the user's recognizer/provider settings are unchanged.
  Localization of remaining HTML chrome belongs to the existing resource-extraction item.

## Device checkpoint

- In-place qualification upgrade installed on the Viwoods Mini (`TZ241002HW02138`),
  package `com.aragonite.alexandria.qualification`; no uninstall or library replacement.
- APK SHA-256: `e67580fe28ad0319a77d35c213770f0042772cbd808719e9961be063585c8582`.
- Original `/sdcard/ForestNote/default.forestnote` remains unchanged, SHA-256
  `9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`.
- Wi-Fi SSH became unreachable during qualification; USB ADB port forwarding to
  Termux SSH completed deployment and tests, verifying the existing SSH host key.
  No DNS or network settings were changed.
