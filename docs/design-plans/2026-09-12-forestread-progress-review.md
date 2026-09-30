# ForestRead integration review — 2026-09-12

Compared the [approved contract](2026-09-07-forestread-stage-1.md), the
[Stage 2 implementation log](../test-plans/forestread-stage-2/README.md), the current FN/Rhizome/UB
code and fresh headless results. This is a source-and-test review, not a device or live-server audit.

> **Status, 2026-09-29.** This file is now a historical log. The forward checklist is
> [remaining steps](../remaining-steps.md) and the entry point is
> [current state](../current-state.md). Specifically:
> - The "Where we are" table and "Verification this slice" describe September 12 and
>   are superseded by the dated D-entries below and by later plans; don't treat their
>   "Still needed" column as current.
> - Items 1–3 below were carried through D14…D79 and the September 16 checkpoints.
>   Remaining release work is C2 (localization/recognition/Settings scope), C4
>   (device matrix) and C5 (packaging) in the remaining-steps file.
> - The 2026-09-17 ordering note ("finish production Server wiring now") is superseded:
>   the user **paused** cloud deployment/porting. Item 4 (deploy) is C3/C5 and stays
>   paused until the user lifts it.
> - PDF/sticky/correction work (final paragraph) is committed and qualified except the
>   cloud-Server tablet transfer; see that plan's status note.

## Where we are

The headless path now reaches from real Kotlin reader commands through UB receipt, materialization,
durable jobs and searchable annotation results. This is substantial Stage 2 implementation, not
completion of the main-app integration or authorization to activate production migrations.

| Planned area | Current evidence | Still needed |
|---|---|---|
| Stage 1 domain/sync contracts | Approved record, ownership, identity, asset and reference decisions; 47 catalog definitions validate. | Executable adapters for those catalog actions/assertions. Passing regressions are not 47 completed acceptance cases. |
| Shared Rhizome transport | D14 now joins real reader rows, assets and ordinary notes through the actual required-assets view/coordinator and combined registry, including independently killed clients/UB and byte verification. | Production lifecycle, device identity and migration qualification; this remains a disposable headless fixture. |
| Reader repositories and import | `core/reader`: transactional commands, sessions, offline provenance, lifecycle, import staging and EPUB/MOBI/KF8/HUFF validation. D22 adds the Android module and gated shared-owner/local-inbox attachment. | Device qualification, production activation/enrollment/upgrade wiring and import UI; the shipped factory still leaves reader storage off. |
| Deterministic annotation state | Kotlin/Go contracts, original provenance, 68 projection cases × 12 orders, all portable brushes. | Integrated-device recovery/concurrency/reflow acceptance; new storage code is not yet driving the Reader Lab UI. |
| UB receipt and materialization | Candidate notedb mirrors, atomic relay/ACK, bounded snapshots, restart-safe worker and durable change journal. | Production source lifecycle/configuration and operational migration/recovery gates. |
| Jobs and reader search — D13 | Durable paged fan-out, current fingerprint-matched recognition alternatives, title/quote FTS, stale-result suppression, authenticated fixture HTTP and restart tests. | Production search federation/UI, derived cache/queue maintenance, and any later rendering/embedding pipeline. No OCR re-authoring or automatic server OCR was added. |
| Authentication and rollout | D16 adds persistent credential-to-site enrollment, explicit legacy adoption and revocation on the inactive host path, with actual Kotlin process-loss/retry tests. D15 qualifies incompatible-server preservation and consistent fixture snapshots. | Android private-vault/setup and production enrollment wiring; rotation/lost-key recovery; actual mixed migrations, old-client upgrades/schema re-pull, clone/reset and historical restore of data or old credentials. Shared account Basic auth alone is not device identity. |
| Main FN UX and devices | Reader Lab prototypes and earlier device work remain available. D22 includes reader storage in root Android builds, with an explicitly gated combined adapter; ordinary production sync remains writer-only. | Reader/writer UI integration, queued main-FN Penu cleanup, certificate-matched installation and Mini↔UB↔Go qualification. No device testing in this review. |
| Cross-document references | Schemas/repositories preserve opaque selectors and directed edges. | Anchor resolver, ID-preserving move audit, navigation/backlinks/UI. Do not treat stored selectors as already resolved links. |

## Verification this slice

`/tmp/forestread-stage-2-NaEFjT/report.json`: **154 Kotlin tests, zero skips**; four actual reader
HTTP cases including recognized-text search/restart/invalidation; seven reader-search Go tests
under `-race`, alongside 15 storage/worker tests and existing sync/HTTP checks. All 68×12 projection
checks, 291 contract vectors, 13 HUFF oracle vectors and the six established Downloads originals
remain green. Source hashes were rechecked with no mismatches. The search suite also passed three
consecutive race-tested runs. UB's production executable builds locally. Nothing was deployed,
installed on a device, committed or pushed by this slice.

The initial all-Downloads run **did fail** in the pre-existing import corpus test:
`/tmp/forestread-stage-2-wZUa6K/report.json`. Downloads now contains two additional EPUBs. The first,
*A Court of Thorns and Roses*, declares `http://ns.adobe.com/pdf/enc#RC` for four `.ttf` resources in
`META-INF/encryption.xml`. Follow-up inspection corrected the initial diagnosis: the algorithm
was already accepted; the font media-type allowlist lacked `application/x-font-truetype`.
The misleading error did not establish that the reading content was DRM-encrypted.
No import safeguards or originals were changed in D13. The green D13 run explicitly selected the previous
six-book corpus using the new repeatable `--import-book` option; it is not an all-Downloads pass.
The follow-up adds that TrueType alias, specific declaration errors and fail-closed regressions.
Reader Lab already deobfuscates both schemes through Foliate: eight new browser cases verify
exact bytes, and a ninth read-only publisher case confirms all four fonts load in Chromium.
Original EPUB bytes remain unchanged; no renderer decoder was replaced or vendored.

Follow-up verification: `/tmp/forestread-stage-2-aa8LKx/report.json` passes the full Stage 2
harness with **156 Kotlin tests, zero skips**, existing Go race/parity/HTTP checks and all
**eight** current Downloads books imported/exported byte-identically. The separate nine-case
font browser run passes, including the four real font faces. No device install or deployment.

## Recommended next order

**User ordering update, 2026-09-17:** finish production Server wiring and localization
groundwork now. Keep the final physical/cross-device pass (especially the tiny Go 6 II)
next-to-last; release packaging/signing last; README/licenses/branding housekeeping
after the code is settled. The history below records earlier checkpoints, not competing
instructions to polish documentation before functional work is complete.

Current checkpoint: [production source and executable qualification](2026-09-16-alexandria-server-integration.md#production-assembly-checkpoint--2026-09-17)
is implemented with the capability default-off; no live cutover occurred.
[Localization groundwork](2026-09-14-forestread-internationalization.md) now covers the
reader's generated Android resource boundary, writer dialogs/layout labels, plurals,
locale display names and narrow expanded-text/RTL browser checks. Language packs,
remaining inherited runtime presentation strings and physical RTL acceptance are not
claimed complete. Device pseudo-locale instrumentation is built for the later pass.

The first gate now has a focused [shared-library end-to-end plan](2026-09-12-forestread-shared-library-e2e.md).
**D14 is complete:** `/tmp/forestread-stage-2-9nWM67/report.json` and its
`shared-library/report.json` pass all 40 end-to-end scenarios (three crash-matrix repetitions,
eight real books), alongside 156 Kotlin tests with zero skips and existing Go race/parity checks.
All 117 recorded source hashes match. Nothing was deployed. Return here at **item 2**;
the headless result does not activate production integration.

1. **Completed in D14:** close the combined reader-row + asset-coordinator test gap: import → metadata → resumable book
   transfer → another reader library, concurrent ordinary notes, process loss and byte verification.
   This establishes that the separately tested pieces obey the shared-library policy together.
2. Qualify activation boundaries: real site binding and additive mixed-library migrations,
   schema reconciliation/backfill, old-client/rolled-back-server behavior, backup/restore and
   clone/reset. Keep the acceptance catalog honest and connect its adapters to these real paths.
   **First slice complete:** [D15 activation safety](2026-09-12-forestread-activation-safety.md)
   passes incompatible-server outbox preservation and full/metadata-only snapshot recovery.
   `/tmp/forestread-stage-2-o4LMH0/report.json` passes all 44 end-to-end scenarios,
   156 Kotlin tests with zero skips and Go race/parity checks; all 120 source hashes match.
   Item 2 as a whole remains open; D15 adds no production migration or enrollment policy.
   **D16 enrollment foundation:** [scope and protocol](2026-09-12-forestread-enrollment-identity.md)
   adds credential-backed candidate admission, retry-safe enrollment, explicit adoption and persistent
   revocation without re-authoring reader/writer history. Android vault/setup, production wiring,
   key rotation/recovery and clone/historical-rollback policy remain prerequisites. Next local slice:
   actual additive mixed-library migrations and old-client/schema-repull qualification.
   `/tmp/forestread-stage-2-vOUSTg/report.json` passes 48 end-to-end scenarios, 156 Kotlin tests
   with zero skips and Go race/parity checks. All 125 source hashes match; eight original books
   remain byte-identical. Production UB builds locally; no deployment or device install.
   **D17 first migration slice:** [qualification and safety fixes](2026-09-12-forestread-mixed-library-migrations.md)
   exercises actual generated writer schemas with reader additions, late failure/process-death
   rollback and same-file retry. Android open/corruption recovery no longer deletes the library;
   failed legacy copies remain retryable, and failed opens block editing with Retry/Close. These
   safety changes do not activate the reader. Schema/hash re-pull transitions, historical pre-cutover
   upgrade recovery and actual older-client rollout remain open; they are the next focused slice.
   **D18 additive reconciliation:** [implementation and qualification](2026-09-12-forestread-schema-reconciliation.md)
   makes cursor/hash preparation atomic and session-serialized, preserves provenance during notes
   backfill, and adds capability-gated candidate replay with fault/restart and actual HTTP tests.
   This closes the additive reader-table transition slice, not general column evolution. Next:
   provenance-preserving recovery of newly modeled columns on equal-version rows, historical
   pre-cutover upgrades and old-client rollout; then remaining clone/restore/activation gates.
   `/tmp/forestread-stage-2-GwlZIo/report.json` passes 167 headless Kotlin tests, zero skips, all 48
   end-to-end scenarios and Go race checks; 162 source hashes match and eight originals are unchanged.
   Separate Android-module tests: 355 app + 282 format, all passing. No install/deployment.
   **D19 writer-column recovery:** [mechanism and qualification](2026-09-12-forestread-writer-upgrades.md)
   adds explicit, version-pinned recovery of newly modeled fields, without reauthoring known rows.
   Actual v4-hash HTTP, generated v19→v20 migration, v5 replay, failure and process-death tests now
   cover that hole. Production Android invocation remains pending: it must preserve the known prior
   transition and schedule repairs atomically. Next focused gate is pre-Rhizome history preservation
   and recovery, followed by the remaining clone/restore/activation work.
   `/tmp/forestread-stage-2-SYOklu/report.json` passes 177 headless Kotlin tests with zero skips,
   48 end-to-end scenarios and Go race checks. All 166 source hashes match; eight originals remain
   byte-identical. No published artifact, installed APK or live deployment.
   **D20 pre-Rhizome history preservation:** [transfer and recovery limits](2026-09-12-forestread-legacy-sync-history.md)
   moves verified raw history transfer before the historical log drop, retains local-only archives
   and seeds the active clock afterward. Generated v14/v18 upgrades, failed verification, missing
   history and killed-upgrade rollback/retry are qualified. The Android callback is source-wired;
   D19 column-repair activation and installed historical-client testing remain separate gates.
   `/tmp/forestread-stage-2-JS0w5d/report.json` passes 182 headless Kotlin tests, zero skips, all 48
   scenarios and Go race checks; 168 source hashes match and eight originals remain byte-identical.
   Separate Android-module tests pass: 284 format + 355 app. No publication, install or deployment.
   Next: clone/reset and historical data/credential rollback, then remaining activation work.
   **D21 single-user recovery safety:** [policy and qualification](2026-09-12-forestread-recovery-safety.md)
   preserves uncertain libraries as read-only recovery snapshots and establishes fresh replicas;
   offline UB restore retires old credentials/replica IDs and resets only its new operation space.
   These are replica-consistency rules for one human, not multi-user permissions. Automatic merging
   and silent full-image rollback detection are excluded by explicit choice. Android recovery UI/
   vault, production activation, ordinary key rotation and uncertain-edit reconciliation remain
   separate work; a fresh pull does not prove missing later work was recovered.
   `/tmp/forestread-stage-2-NXRXl2/report.json` passes 186 headless Kotlin tests with zero skips,
   all 61 process scenarios and Go race checks; 175 source hashes match and eight originals remain
   byte-identical. UB builds locally, and unchanged Android regression checks remain green.
   No installed APK, deployment or publication. Return here before production lifecycle activation.
3. Wire repositories/coordinator/workers into FN's storage owner and lifecycle, then reuse the
   Reader Lab UX in the main app and apply the queued shared Penu cleanup. Incoming sync must not
   reflow active handwriting or navigate the reader.
   **D22 Android foundation:** [shared-owner boundary and remaining gates](2026-09-12-forestread-android-foundation.md)
   adds the Android reader module, exact Rhizome source pin, transactionally attached shared
   adapter/executor, lifecycle-owned local inbox worker and durable private credential storage.
   Production activation remains off. Next is a disposable-device qualification entry point,
   then real enrollment/recovery and known-prior-registry upgrade wiring before mixed sync/UI.
   **D23 device entry point:** [isolated APK pair and runner](../test-plans/forestread-device/README.md)
   provides actual Android SQLite/Keystore/restart and killed-install tests in a separate package.
   The Go 6 II on Android 11 passes all five phases (`/tmp/forestread-device-MRwbEC/report.json`),
   including credential persistence across process restart and killed-transaction rollback/retry.
   Installed test APK hashes match the local pair; the normal FN APK path and main library-file
   hash are unchanged. Production activation remains off. Physical sleep/wake and in-place
   older-APK upgrades are later gates.
   **D24–D26 device lifecycle and upgrade:** the same device passes real Activity display
   sleep/wake, recreation and seven standard phases (`/tmp/forestread-device-5DXWhc/report.json`).
   [D26's application-owned close queue](2026-09-12-forestread-android-owner-handoff.md) removes
   the database wait from `onDestroy`, prevents overlapping replacement owners and preserves
   accepted ink through delayed closure; its measured close request is 3 ms with no hook disk I/O.
   A separately recompiled historical v2.0 source APK seeds offline/joined synthetic libraries;
   in-place update preserves ink, provenance and pending history (`/tmp/forestread-device-APsoeu/report.json`).
   That is not an unmodified public/release-signed upgrade. Production mixed activation remains off.
   Next: enrollment/recovery orchestration and known-prior-registry upgrade wiring, then mixed
   transport and reader UI. Disk-full, historical restore and the public signed upgrade remain
   qualification gates; the normal library and server have not been used as test fixtures.
   **D27 enrollment orchestration:** [private ownership and native enrollment](2026-09-12-forestread-android-enrollment.md)
   ties explicit approval to the live Android owner and one durable private registration record.
   Missing ownership/credentials require recovery; target changes, redirects and implicit legacy
   adoption are refused. Network waits do not hold the writer, and a stale result cannot confirm
   a replaced owner. Production activation remains off. Next is the Android read-only recovery
   snapshot/fresh-library workflow and explicit setup UI, then disposable-host TLS enrollment
   qualification and known-prior-registry/mixed-transport activation.
   **D28 recovery storage:** [read-only archives and fresh preparation](2026-09-12-forestread-android-recovery.md)
   add a native no-bootstrap archive opener, exclusive recovery ownership, private operation
   reservations and separate empty working replicas. The gated Android implementation preserves
   source/pending history and interrupted stages; it does not switch the active library or merge
   uncertain work. Setup/recovery UI, shared-storage routing and disposable-host tablet TLS are next.
   **D29 setup and selection:** [gated setup UI and durable routing](2026-09-12-forestread-android-setup.md)
   add separate Prepare/Use confirmations, archive inspection, explicit resume after restart and
   private compare-and-set selection under the owner lease. Selected opens validate manifest,
   identity and private ownership before bootstrap; unavailable storage never triggers fallback
   or automatic recovery. Nineteen Go phases pass, including UI recreation and both sides of
   selection publication. Shipping shared-storage routing and enrollment UI remain gated; next is
   actual tablet TLS enrollment against a disposable host, then mixed activation and ordinary pull.
   **D30 tablet HTTPS:** [real HTTPS enrollment qualification](2026-09-12-forestread-android-https.md)
   exercises the unchanged native transport and encrypted private record on the Go against an empty
   disposable UB fixture. Default trust rejects a self-signed endpoint; committed-response suppression,
   client/server restart, same-key retry, durable confirmation and revocation all pass. Only the
   explicit network lab build gains Internet permission; normal FN and production UB remain untouched.
   Next: known-prior-registry upgrade/mixed transport activation and ordinary pull into the selected
   fresh replica. This does not yet expose production Settings enrollment or shared-storage routing.
   **D31 known-prior Android upgrade:** [qualified v19→v20 callback](2026-09-12-forestread-android-writer-upgrade.md)
   records exact-version repair tickets with physical column changes in Android's upgrade transaction.
   Unknown history refuses migration; killed upgrade rolls back and retries without changing queued
   edits or foreign provenance. Equal replay restores geometry and brush fields without re-authoring.
   This explicit lab gate does not activate ordinary production migrations or mixed sync. Next is
   the shared-owner mixed transport gate and ordinary pull; already-upgraded uncertain files still
   need explicit policy, not guessed historical repair.
   **D32 Android mixed rows:** [shared-owner transport gate](2026-09-13-forestread-android-mixed-transport.md)
   admits confirmed private replica credentials and combined-schema capabilities before activation,
   pulls first, then captures only untracked local rows. Bounded ACK/inbox/writer hooks share one
   transaction; owner shutdown joins network work. The Go proves ordinary notebook/ink/book-metadata
   pull into a selected fresh replica, provenance-preserving reopen, and revoked-token refusal while
   local ink still saves. Production activation remains off. Next: the shared row/asset scheduler,
   original-byte transfer/resume and honest content readiness, then reader UI integration.
   **D33 Android asset transport complete:** [shared scheduler and real-book qualification](2026-09-13-forestread-android-asset-scheduler.md)
   attaches the existing Rhizome scheduler to the same owner/credential/writer scope. A real EPUB
   uploads and downloads byte-identically on the Go 6 II, retaining its first chunk across Android
   and disposable-UB restarts; partial content stays unavailable and ink still saves. Android XML
   portability is fixed without permitting DTDs. The user reclaimed the 6 II after 22/22 standard
   checks. The Go 10.3 II now passes all 13 final HTTPS phases and 21 awake-only device checks,
   including the scheduler revocation refinement. Its separate one-cycle secure-keyguard
   sleep/wake follow-up now passes with the user's normal unlock, 0–6 ms lifecycle hooks and no
   main-thread disk violations; neither the screen lock nor normal FN data was changed.
   Foreground lifecycle driving and reader UI attachment remain next, with production gates off.
   **D34 foreground driver:** [shared-owner lifecycle and commit signals](2026-09-13-forestread-foreground-sync.md)
   add one coalescing trigger layer over Rhizome's scheduler. Actual Activity pause/resume and
   recreation on the Go 10.3 II now drive idle ink and a paused real-book import through HTTPS,
   with all five chunks round-tripped intact, one active row request and no hook disk I/O.
   Production activation and physical Android network callbacks remain off; the test explicitly
   signals its ADB-carried route. Next: gated reader UI/import/status attachment and native
   lifecycle/network wiring, then cross-device rendering/pen acceptance and rollout gates.
   **D35 shared-library UI boundary:** [owner-bound library access and renderer inputs](2026-09-13-forestread-shared-library-access.md)
   supplies streamed import, bounded listing, explicit rename/trash/restore/preferences/position
   operations and verified disposable book inputs through the existing repositories. The Go
   qualifies that boundary through a real foreground HTTPS round trip and 21 awake regressions.
   This does not yet replace Reader Lab's IndexedDB, attach visible UI or migrate annotations.
   Next: renderer-host attachment and explicit annotation-session intents, with production gates off.
   **D36 shared renderer attachment:** [gated host and resource boundary](2026-09-13-forestread-renderer-host.md)
   attaches the existing renderer to D35's owner-bound book inputs without lab IndexedDB or new
   library authority. Script-disabled chapter frames and a scoped main-frame message bridge
   separate book content from native operations. This is reading-only; annotation sessions,
   native ink and production activation remain subsequent gates.
   **D37 annotation intent boundary:** [owner-bound commands and projection reads](2026-09-13-forestread-annotation-intents.md)
   exposes explicit session operations and bounded annotation/session discovery through the same
   owner. Cancel does not infer deletes; interrupted sessions remain recoverable and another
   replica cannot resume them as its own. The next attachment is native ink and contextual editor
   UI using those intents, not a whole-snapshot adapter. Production activation remains off.
   **D38 shared ink surface:** [native reuse and physical checkpoint](2026-09-13-forestread-shared-ink-surface.md)
   moves the tested native surface/preview code into `core/ink`, adds exact gesture-delta callbacks
   and a gated drawing-only session probe. A real 851-point stroke survives isolated-process restart
   and unfinished-session reopening with identical database contents and no duplicate edits.
   The user confirms no gaps or ghosting on the reopened native probe. Subsequent document-slice/
   Penu attachment remains explicit work; this is not the completed contextual editor.
   **D39 shared annotation readback:** [bounded metadata and canonical visible tiles](2026-09-13-forestread-annotation-readback.md)
   compose reducer-backed annotations into the actual reader using native off-main pixels, without
   re-authoring history. The user's saved stroke now appears under its EPUB anchor; unknown/pending
   projections are not treated as empty ink. Next: ordered session edit queue and native input-slice
   attachment, then contextual controls and cross-backend acceptance. Production remains gated.
   **D40 ordered native edits:** [owner-retained queue and qualification boundary](2026-09-13-forestread-ordered-edit-queue.md)
   queues explicit stroke/erase/property/terminal commands with stable retry identities, preserves
   accepted work across View recreation and drains before owner closure. The separate drawing
   probe uses this path; pending RAM is not a process-death journal. Contextual in-document input,
   eraser reservation and compact editing controls remain next; production activation is still off.
   **D41 in-document native input:** [slice attachment and session controls](2026-09-13-forestread-document-ink.md)
   attaches the same native surface/ordered queue to existing visible handwriting regions, with
   compact header Finish/Cancel, locked navigation, fresh contribution-scoped sessions and
   owner-retained View recreation. New highlight/note creation, Penu/eraser/grow and Viwoods
   acceptance remain next; this still does not activate the production reader.
   **D42 selected-text creation:** [shared highlights and new writing regions](2026-09-13-forestread-shared-selection.md)
   now use the same repositories/queue and compact, portable selection UI. Accepted highlights
   reopen for writing; Cancel distinguishes new-box creation from editing an earlier highlight.
   The user confirms the shared finger-selection path is working nicely.
   **D43 editor tools:** [shared Penu, erase and writing space](2026-09-13-forestread-shared-editor-tools.md)
   attaches compact brush/thickness controls, ordered whole-stroke erasing and explicit-Apply
   grow/shrink to the same native contribution session. Saved-boundary adjustment, annotation
   browsing/search UI and integrated Viwoods acceptance remain next; production stays gated.
   **D44 saved boundaries:** [anchor-only adjustment](2026-09-13-forestread-saved-highlight-adjustment.md)
   reuses the live handles for existing highlights, including those with handwriting. Apply is a
   retryable atomic contribution; Cancel authors nothing and ink/box geometry stay intact.
   Physical follow-up fixed the word popup blocking visible handles; its nonmodal coexistence
   now has hit-tested finger/stylus regression coverage on the Go (see the D44 follow-up).
   **D45 annotation browser:** [offline, shared-owner browsing/search](2026-09-13-forestread-shared-annotation-browser.md)
   adds a current-book entry inside Books, compact recognized-text/passage cards, type/scope
   filters and bounded cursor scans. Only current fingerprint-matched recognition participates;
   result navigation re-reads saved metadata and never begins an edit.
   **D46 recognition:** [native owner-retained backfill](2026-09-13-forestread-native-recognition.md)
   attaches English model preparation and bounded all-book sweeps, current-input transactional
   publication, lifecycle cancellation and live browser updates without reflow. The Go now passes
   native regressions and real-model backfill/search: three results, unchanged ink/geometry and
   no reauthoring on process restart. A real download exposed the lab's stripped connectivity
   permission; the explicit network overlay and pre-SDK guard now cover it. Integrated Viwoods
   acceptance remains open.
   The user confirmed D46 recognition/search/navigation and zero ghosting. **D47 library surface:**
   [native Notebooks/Books overlay](2026-09-13-forestread-shared-library-surface.md) implements the
   approved switch, reused browse-only notebook shelf and book search/import/availability/actions
   against that same owner. Real writer-editor attachment and its callbacks remain next; neither
   this qualified surface nor its reader integration enables production storage.
   **D48 writer attachment:** [real notebook editor borrowing that owner](2026-09-13-forestread-shared-writer-attachment.md)
   opens from the shared shelf, saves normal writer ink to the same database/outbox, and returns
   without shutting down the owner or starting legacy sync. Notebook-management callback extraction,
   writer Penu adoption and full shared navigation polish remain next; production stays gated.
   The user confirmed physical fountain input. **D49/D50:**
   [starter creator-canvas capture](2026-09-13-forestread-creator-canvas.md) eliminates the fallback
   margin on newly created starters without resizing old ink; [shared notebook creation](2026-09-13-forestread-shared-notebook-creation.md)
   reuses the naming dialog and measures the actual writer before creating, with owner-retained
   recreation protection. **D51:** [shared folder creation and properties](2026-09-13-forestread-shared-notebook-management.md)
   adds nested folder creation and folder/notebook renaming through shared top-aligned dialogs,
   reused by the ordinary writer. Bulk/recycle/export callbacks, shared Settings, writer Penu
   and integrated Viwoods remain ahead.
   **D52 readability:** [larger labels and stronger borders](2026-09-13-forestread-ui-readability.md)
   defines density/font-aware native values and strengthens the reader menu tokens without
   changing saved document/ink geometry. This responds to the user's e-ink visibility feedback.
   **D53 native Composables:** [source-based library chrome](2026-09-14-forestread-compose-chrome.md)
   starts with library tabs/Close and notebook/folder creation controls, preserving the current
   e-ink styling and ink/reader surfaces. Full current-toolkit adoption needs a separately
   qualified toolchain update; native dialogs and reader HTML chrome are not migrated yet.
   **D54 visual adoption:** [shared Library cards and grouped controls](2026-09-14-forestread-library-visual-design.md)
   applies the Composables-inspired appearance to both shelves, including visible card options,
   adaptive notebook columns, book search and single-panel menus. Existing View content and
   Compose chrome share named surface values; standalone writer screens remain unchanged.
   **D55 device density:** [Auto / Compact / Comfortable and three-line titles](2026-09-14-forestread-library-density.md)
   introduces device-local sizing and compact rows on narrow hosts. The same document
   queues an independent Books List / Tiles switch with cached cover thumbnails next;
   cover extraction and that switch are not implemented in D55.
   **D56 covers:** [Books List / Tiles and derived cover cache](2026-09-14-forestread-book-covers.md)
   implements that follow-up with recycled tiles, background EPUB/MOBI cover extraction,
   proportional thumbnails and a separate local view preference. No sync contract change.
   **D57 matching shelf controls:** [Notebooks List / Tiles beside search](2026-09-14-forestread-notebook-views.md)
   gives both shelves the same aligned row, independent local view choices and explicit
   current-folder name filtering. Resume notebook management integration next; shared
   Settings, writer Penu and integrated Viwoods remain open.
   **D58 notebook actions:** [shared selection, move and recovery](2026-09-14-forestread-shared-notebook-actions.md)
   resumes that integration with top-aligned bulk actions, explicit trash/restore and
   failure-aware same-owner callbacks reused by the writer. Export, folder cascade
   deletion and permanent purge are not yet attached to the shared shelf.
   **D59 shared export:** [owner-retained PDF/SVG picker handoff](2026-09-14-forestread-shared-export.md)
   attaches selected-notebook export using the canonical renderer, frozen private staging
   and failure-aware destination writes. No shared-storage activation. Continue with the
   writer Penu/shared Settings extraction; folder cascade/purge remain separate follow-ups.
   **D60 writer Penu:** [grouped pens, precise widths and initial resources](2026-09-14-forestread-writer-penu.md)
   applies shared styling to the native writer while preserving all historical preset
   transforms. Per-pen exact widths persist through the same owner. Continue shared
   Settings ownership/resource extraction; physical Penu ink feel remains a device check.
   The user's follow-up changes outside contact to dismissal-only, with visible pen
   choice borders; firmware stays paused through lift before the next stroke can begin.
   **D61 Settings resources:** [presentation extraction and ownership boundary](2026-09-14-forestread-settings-resources.md)
   moves the existing Settings layout/dynamic chrome into Android resources and adds
   plural/format guards. Shared Settings navigation/capability wiring remains next.
   **D62 local defaults:** [shared editor and failure-aware owner boundary](2026-09-14-forestread-shared-defaults.md)
   adds the same explicit-Save template/pitch/naming dialog to both shelves and legacy
   Settings. Untouched fields survive concurrent updates; accepted saves survive host
   recreation without replay. Model/service capabilities, sync/recovery navigation and
   integrated Viwoods qualification remain open.
   **D63 recognition capability:** [shared status and Retry](2026-09-14-forestread-recognition-settings.md)
   adds a common Settings menu and an observer of the existing reader-recognition worker.
   Structured phases are localized at the native/HTML boundary. Language/model management
   and owner-managed sync/recovery navigation remain separate. The refreshed Boox-to-UB
   disposable real-book/annotation round trip passes 4/4 with unchanged user ink; Viwoods
   is deferred until tomorrow. The user's compact writer-toolbar styling question is
   recorded there as a proposal, not an implemented redesign.
   **D64 writer toolbar:** [fixed-height, width-adaptive chrome](2026-09-14-forestread-writer-toolbar.md)
   implements the approved follow-up, with Clear under Eraser, secondary actions in More
   Tools and active-tool promotion on narrow hosts. Page/ink geometry stays unchanged.
   Continue owner-managed sync/recovery navigation; physical Palma and integrated Viwoods
   remain separate device checks.
   **D65 Text chooser:** [compact surface and recycled searchable fonts](2026-09-14-forestread-text-menu.md)
   applies the same treatment to Text without changing font/size persistence or page
   geometry. Continue the owner-managed sync/status/recovery boundary described in D61;
   neither this styling slice nor opening Settings activates mixed-library transport.
   **D66 shared sync observation:** [status and recovery navigation](2026-09-14-forestread-shared-sync-status.md)
   adds inert observation and explicit retry of the existing owner-configured driver,
   plus a render-cleanup barrier before returning to the established setup/recovery
   controller. Opening Settings does not configure sync or prepare recovery. Explicit
   enrollment UI, policy/history and whole-library backup remain continuation work.
   **D67 Settings page:** [shared full-page navigation](2026-09-14-forestread-settings-page.md)
   replaces the shared Settings dropdown/modal stack with one opaque page reachable
   from Reader, Writer and Library. It reuses OG Settings' header/scrolling structure
   and one extracted defaults form, preserves the foreground owner across internal
   navigation, and gives Settings/Close equal widths with a centered gear.
   **D68 Settings inventory and naming:** [Alexandria checkpoint](2026-09-14-alexandria-settings-inventory.md)
   maps all OG controls to connected features or explicit read-only placeholders, adds
   Reader-specific Settings gaps, and shares a saved handwriting-language choice across
   Reader and attached Writer. Records Aragonite Alexandria / Aragonite Alexandria Server
   and the user's approval for a hard fork; repository/package split follows this checkpoint.
   **D69 Alexandria fork:** [repository and Android identity](2026-09-14-alexandria-repository-identity.md)
   moves ongoing work to `~/AragoniteAlexandria`, private `jdkruzr/AragoniteAlexandria`,
   and `com.aragonite.alexandria.*`. Original installs/data and wire formats stay intact;
   production activation and server rebranding are not implied by the fork.
   **D70 renderer recovery:** [native retry after renderer loss](2026-09-14-alexandria-renderer-recovery.md)
   preserves the owner and saved edits without replaying dead-browser messages.
   **D71 sync Settings:** [explicit connection and scheduling](2026-09-14-alexandria-sync-settings.md)
   connects enrollment, device-private consent, foreground route hints and periodic checks
   to the existing shared worker. Live-server adoption/activation remains separate.
   **D72 book transfers:** [offline availability and scoped progress](2026-09-14-alexandria-book-transfers.md)
   exposes per-book original-file readiness, upload/download progress, server observations
   and explicit existing-job retry. It explains the current automatic-transfer policy;
   selective downloads/eviction are not implemented. History/reconciliation UI, real
   Settings-form enrollment and whole-library backup remain next.
   **D73 Viwoods qualification:** [normal-firmware test boundary](2026-09-14-alexandria-viwoods-qualification.md)
   records 21 awake foundation phases and 52 instrumentation checks on the Mini's
   Android 13/WebView 101. The user passed physical Reader/Writer ink, Penu dismissal,
   stroke erasing, safe region resizing, persistence and ghost-free navigation checks.
   A Writer pen-choice reset found during reopening is fixed, with 20 focused JVM and
   five follow-up native tests; Pencil 8B also survives an interactive full app restart.
   Firmware owns the automation slot; sleep/wake and accessibility-tree tests remain
   separate gates. No firmware changes. Next: sync history/reconciliation UI, real
   Settings-form enrollment and whole-library backup/restore.
   **D74 sync history/checks:** [read-only local evidence](2026-09-14-alexandria-sync-history.md)
   surfaces mixed queued operations, saved progress, replay/column-repair markers and
   legacy archives through the same off-main owner. No repair, enrollment or network
   action occurs on open/refresh; a prepared marker never claims completion. 309 format
   and 506 app JVM tests plus 11 native Mini tests pass. This is not a per-attempt
   timeline or full integrity audit. Next: Settings-form enrollment against a disposable
   Server, then whole-library backup/restore; live activation remains separately gated.
   **D75 Settings enrollment test:** [real form/HTTPS qualification](2026-09-14-alexandria-settings-enrollment.md)
   passes all three isolated form/consent/restart/revocation phases on the Mini, using
   real HTTPS, encrypted credentials and default-route callbacks. The router's NXDOMAIN
   required user-approved temporary Cloudflare Private DNS; the exact prior DNS state
   was restored and verified afterward. All 22 source hashes match; no product-code
   correction or live-server activation. Next: whole-library backup/restore.
   **D76 backup first slice:** [portable archives and recovery import](2026-09-14-alexandria-library-backups.md)
   connects whole-library streaming export and verified read-only import to Settings → Data.
   It excludes private credentials, reports incomplete book bytes, preserves original identity/history
   for inspection only, and never replaces the current library. 511 app + 309 format tests and
   four new Mini native checks pass. Writable recovery is explicitly not connected; next is
   deliberate archive selection and D21's separate fresh-replica recovery path, with historical
   unsynced edits retained. Legacy backup migration and production activation remain gated.
   **D77 imported recovery activation:** [explicit preparation and selection](2026-09-14-alexandria-imported-backup-activation.md)
   connects imported-copy review, durable intent, separate current-library preservation,
   fresh-replica preparation, explicit selection and Sync Settings handoff. 514 app + 309
   format tests, six native backup/activation checks and four separate restart phases pass.
   Neither historical content merging nor automatic enrollment is implied. Next: combined
   activation/enrollment/pull qualification, then historical/offline content recovery design.
   **D78 combined activation qualification:** [real form and server-pull gate](2026-09-14-alexandria-activation-enrollment.md)
   passes four separate Mini processes, server restart, mixed writer/EPUB pull, new-replica
   authorship and unchanged archived offline work. All 29 source hashes match; 13 host
   tests pass. The user authorized temporary Mini DNS switches for these tests; exact
   prior settings were restored afterward. No application correction or live activation.
   **Backup/restore direction changed on 2026-09-16:** the user superseded
   [D79's recovered-copy proposal](2026-09-14-alexandria-offline-recovery-design.md).
   Follow [simple whole-database backup and confirmed replacement](2026-09-16-alexandria-simple-backup-restore.md):
   destination picker and success location; backup picker, destructive Yes/No confirmation,
   and replacement with actual backup contents. Remove the recovery wizard from this path.
   **Simple restore implementation, 2026-09-16:** replacement now opens actual backed-up
   content, with one destructive confirmation and no recovery wizard. Export reports the
   selected filename. Off-main validation and an atomic selection handoff preserve the
   previous library on failed publication; stale writer activities cannot use the closed
   owner. Restored content is editable offline, including original annotation transcriptions.
   Sync remains paused after local restore until explicit authoritative reconnection;
   restoring a tablet alone does not reset the Server. See the linked plan for
   tests and artifacts. **Reconnection policy resolved:** deliberate restore is
   authoritative everywhere, not a merge. The [generation boundary and next implementation
   steps](2026-09-16-alexandria-authoritative-restore-sync.md) record the approved behavior.
   Server row/asset transaction fences and publication retry protection are implemented
   in the candidate harness; the Android offline fence stays on until publication. **Publication/adoption
   checkpoint:** staged streaming snapshots, admin publication, exact receipt recovery,
   publisher post-snapshot outbox retention, stale-peer baseline/adoption endpoints and
   fresh-actor import now pass real Kotlin/Go HTTP tests, including server death after
   publication before reply. Native Mini tests also qualify the snapshot codec and
   four interrupted local owner/pointer handoffs using isolated libraries.
   **App-facing continuation:** the qualification app now has server-naming replacement
   confirmation, application-lifetime publication, password-free receipt lookup, and
   startup/retry adoption through renderer teardown. The real Mini HTTPS test exercises
   five separate processes and two disposable device identities, including canceled
   confirmation, interrupted upload/publication/selection, preserved post-snapshot edits,
   discarded old online/offline edits, and complete book bytes. **Supersession now
   qualified:** a second restore rolls peers forward even after an interrupted pointer
   commit; an obsolete publisher's approval is never reused. A separate confirmed
   Use Latest Shared Library action resumes adoption, while Cancel keeps its offline
   copy. Seven real Mini HTTPS processes qualify both paths. The redundant Import From
   ForestNote card is removed; Restore is the single UI entry point. Next:
   [production-host integration](2026-09-16-alexandria-server-integration.md), beginning
   with complete writer-worker shutdown, then shared admission/routes and rollout. The live
   Server and interactive tablet library have not been replaced.
   **Reader navigation update, 2026-09-16:** Contents now opens one overlay with Contents
   and Annotations tabs. The latter retains transcription/passages search, filters,
   recognition updates and annotation navigation; the Library overflow shortcut opens
   that same tab. Switching tabs preserves filters without reflowing or authoring content.
   Thirty focused browser regressions and two native Mini tests pass, including narrow-screen,
   late-response, real transcription search, non-authoring jumps, recognition updates and
   recreation checks. Qualification APK `3d595c6da6e20862f396cc40b4823766ded7508ed77b9840ce84082c600d9f41`
   was installed in place; original ForestNote data is unchanged. Logs under `~/.cache/`:
   `alexandria-navigation-tabs-{regression,mini,final-build}.log`. Physical ghosting still
   requires observation; screenshots and instrumentation do not establish panel quality.
   **Queued internationalization:** [shared UI resource extraction](2026-09-14-forestread-internationalization.md)
   records the user's request to replace inline chrome strings with a standard resource
   scheme, including the HTML reader boundary, plurals, accessibility and pseudo-locale
   checks. Start at a suitable shared Settings/Penu checkpoint; no language packs chosen yet.
   **Settings completion checkpoint, 2026-09-16:** production UB and task databases now have
   verified online SQLite backups on Neptune and independent local copies. Server code/routes
   remain unchanged. [Settings implementation and evidence](2026-09-16-settings-completion.md)
   covers Library-as-home, startup destinations, provider model discovery, local ML Kit jobs,
   shared CalDAV jobs, recycle recovery/retention, debug logs, storage and reading defaults.
   Reader permanent purge remains explicitly deferred; originals stay available offline.
   **Shared endpoint recognition and reader/library follow-up, 2026-09-16:** the
   [Settings follow-up checklist](2026-09-16-settings-completion.md#deliberate-limits-and-follow-up)
   now implements one durable app-side queue shared by full-page transcription, reader
   annotations and selected handwriting. Settings selects the normal recognizer;
   endpoint outages queue work for retry, without silently falling back to ML Kit.
   Reuse the existing provider transport and credentials; preserve ink-revision guards
   and client-authored provenance. [Implementation and qualification](2026-09-16-reader-library-recognition.md)
   also cover reading-order annotations, screen-sized whole-book progress, reading-position
   save/resume, count-row view controls and long-press multi-selection. Production routes
   remain unchanged; no user provider choice is silently activated.
   **Shared server host/admission checkpoint, 2026-09-16:**
   [production-host progress](2026-09-16-alexandria-server-integration.md#shared-host-and-admission-checkpoint)
   extracts the enrolled host out of assetlab, shares normal/restore request admission,
   recreates projection/search workers, and prevents late shutdown resurrection.
   Manual writer mutations join the source lifetime. Transactional derived cleanup,
   post-commit cache invalidation and global embedding-backfill admission are qualified
   with isolated data, including rollback and unrelated-source preservation. Production
   source capability, complete worker/cache assembly and executable route cutover remain
   open; no live route or deployment changes are implied.
4. Deploy in the agreed order only after those gates: backed-up UB first, verify legacy notes,
   then signed in-place FN builds and cross-device testing. The live service was not inspected here.

PDF's former deferral is superseded by the approved
[PDF, sticky annotations and corrected transcription plan](2026-09-20-pdf-sticky-annotations.md).
Its implementation is committed and passed real-device and two-device archive
qualification (2026-09-21/29); only cloud-Server tablet transfer remains (C3, paused).
Use that plan's status note before release or server porting. A UB web reader, linking UI and migration
of the disposable test article remain deferred; the user explicitly waived that migration.
Those deferred features should not quietly become release blockers.
