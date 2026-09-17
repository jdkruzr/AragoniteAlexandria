# Alexandria production-server integration

Return hook: [larger integration plan](2026-09-12-forestread-progress-review.md).
Prerequisite: [authoritative restore and supersession](2026-09-16-alexandria-authoritative-restore-sync.md).

One author, multiple devices. No new administrator role or backup wizard. All
destructive qualification uses isolated databases, not the live server or tablet
library. Default production routes remain unchanged until the full host is qualified.

## Ordinary enrollment merges; restore replaces

Confirmed 2026-09-17: keep ForestNote's ordinary join behavior. Do not add a
choose-which-library-wins prompt or invoke publication/adoption during normal join.

- Connecting authorizes this device only. Sync stays separately opt-in.
- Enabling sync completes the initial, potentially paginated server pull before
  uploading pending local content. A failed/interrupted pull resumes from its
  durable cursor without uploading early or replacing either library.
- Keep existing local operation identities/versions. Capture only genuinely
  untracked local rows after pulling; never re-author downloaded rows as local work.
  Edits made while joining remain queued. Discard only an untouched starter notebook
  when real server notebook content arrives.
- Books, notebooks and annotations share the existing Rhizome merge rules. Same
  row IDs converge under those rules; matching display names are not identities.
  Importing identical book bytes uses the same content-addressed book ID.
- Deliberate backup restore remains the separate, explicitly confirmed authoritative
  replacement flow. Ordinary merge must not bypass the restored-library fence.

The current mixed coordinator and repository already implement this ordering; reuse
them in production integration rather than introducing another merge engine.
Sync Settings now explains it. `MixedSyncStoreTest` adds a populated-device/populated-
server regression covering a paginated pull interrupted by owner restart, new ink
during joining, shared book deduplication, bidirectional content convergence and no
re-authoring of downloaded rows. Existing restore/recovery tests retain their
separate destructive-operation boundaries.

Verification: `:app:notes:testDebugUnitTest` passes all 531 tests across 80 suites,
with zero skips; `:app:notes:assembleQualification` passes. Log:
`~/.cache/alexandria-merge-join-verified.log`. The new regression uses real local
SQLite owners and an in-process transport fixture, not a live-server join. No
device install or production route change was needed for this policy checkpoint.

## First prerequisite: complete worker shutdown

Implemented in `UltraBridge/internal/source/forestnote`: source-owned auxiliary work
now has admission closure, cancellation and joining. Startup text backfill, periodic
compaction and chunked manual reprocessing share this lifetime; reprocessing no
longer escapes through `context.Background()` and an uncancellable sleep. Stop
waits for these jobs and the existing OCR/index/embed bridge. Late jobs are refused.

Tests cover joined shutdown, concurrent admission/stop, late rejection and the real
Source.Stop path. Full server tests, targeted race tests and vet pass. Two old
functional tests' deadlines were shorter than their complete page raster/JPEG work
under `-race` (one page exceeded 2s; two exceeded 5s). Their bounded deadlock guards
are now 10s/20s; content and completion assertions are unchanged. Logs:
`~/.cache/alexandria-server-quiescence-{final,all}.log`.
Saved server prerequisite: `826022d` on `integration/forestread`.

This is a prerequisite, **not** a production restore endpoint or a safe mid-request
replacement boundary by itself. Source Stop must still be combined with admission
control and new worker instances before publication can be enabled.

## Shared-host and admission checkpoint

Implemented after the Reader/Library recognition follow-up:

- `UltraBridge/internal/libraryhost` now owns the enrolled row/asset/search/restore
  assembly. Assetlab uses that exact host; fixture credentials remain exclusively
  in the fixture adapter. Its public account login cannot bypass device binding.
- Projection and search workers are recreated together after replacement; auxiliary
  source workers have a shared cancellation/join seam. Normal/manual requests join
  before publication, and shutdown cancels/joins restore staging as well.
- A late publication can no longer restart workers after their owner has closed.
  Parent cancellation while joining old workers also prevents publication. Socket
  read/write deadlines unblock a stalled authenticated body during host shutdown;
  a real TCP test covers this separately from cooperative coroutine cancellation.
- Source manual text edits, notebook reprocessing, device pruning/labeling and
  compaction now use the same admission/join lifetime as its auxiliary jobs. A
  stopped source refuses these mutations before SQL or queue work begins.
- Host-supplied derived cleanup runs within the replacement SQL transaction;
  in-memory cache invalidation runs only after successful commit and before restart.
- Global embedding backfill has an admission seam and re-reads page text after
  admission, skipping removed pages. Prefix-scoped cache invalidation preserves
  other sources. These seams are **not yet connected to production replacement**.
- Host tests use real notedb migrations and actual publication/adoption. They
  inject a failure after derived cleanup, verify full rollback and unchanged cache,
  then verify a successful replacement preserves unrelated-source rows/vectors.

No tablet APK change, user-data migration, server deployment or live route change
is part of this checkpoint. Source configuration/cutover and the full production
worker/cache assembly remain the next gate, not a completed activation claim.

Saved server checkpoint: `3e1dd5c` on `integration/forestread`, pushed to origin.
Verification against that source tree:

- `go test ./...`: all 63 tested packages pass; `go vet ./...` and the production
  executable build pass. Logs: `~/.cache/alexandria-shared-host-{all,vet}.log`.
- Three race-enabled repetitions of libraryhost, libraryrestore, ForestNote source,
  RAG and logging tests pass. Log: `~/.cache/alexandria-host-race-repeat.log`.
- Full headless regression passes: 213 Kotlin tests, zero skips, 53 shared-library
  scenarios with three crash repetitions, Go race/vet checks and 13 independent
  HUFF/CDIC oracle vectors. All 316 recorded source hashes match the final tree.
  Report: `/tmp/forestread-stage-2-Z7FILy/report.json`; log:
  `~/.cache/alexandria-shared-host-verified.log`. This run uses synthetic fixtures,
  not a fresh Downloads book-corpus run (`corpus: 0`).
- These are isolated local checks. No paid recognition request, APK installation,
  live database replacement or production route activation was performed.

## Remaining host work

1. **Extraction complete.** Connect the shared host to the production source behind an explicit, default-off
   source capability. Mount enrollment, bounded mixed rows/assets, search and restore
   together; do not expose restore against the old ungated row endpoint.
2. **Admission primitives complete; production assembly remains.** Coordinate writer bridge/backfill/compaction, reader projection and reader search
   under one replacement lifetime. Stop/join all workers before commit; replace
   in-memory cursors/queues afterward. Include manual server mutations/reprocessing
   in admission so an in-flight old request cannot write into the new library.
3. **Transactional/cache hooks qualified; production wiring remains.** Preserve unrelated UB sources/settings/tasks/credentials. Invalidate or rebuild
   only this library's rendered/search/embedding state, including any in-memory
   embedding cache. Test failure before commit and worker restart after rollback.
   Global embedding backfill is a separate participant: connect its new admission
   callback before launching it. Rebuild saved search text without blanket OCR
   uploads or re-authoring restored transcriptions. Do not enable old writer-only
   compaction over the combined reader receipt log without explicit qualification.
4. Qualify the actual production host with a disposable populated server database:
   ordinary legacy notes while capability is off, explicit enrollment/cutover,
   mixed library exchange, publication/adoption, restart and supersession. An old
   unbound client must not bypass the generation fence through the legacy route.
5. Only then plan backed-up live deployment and real Mini/Boox interoperability.
   Do not silently activate destructive replacement on the live server as a test.

Rebranding, README polish, PDF and a web reader are not prerequisites for this gate.
