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

## Production assembly checkpoint — 2026-09-17

Host work 1–4 is implemented. The existing source has an explicit default-off
`shared_library` capability, mounts all enrolled routes together, and connects
manual mutations, bridge workers and global embedding backfill to replacement
admission. Writer-only compaction is refused. Derived cleanup is transaction-scoped;
cache invalidation follows commit. Worker generations are fresh after success or
rollback; saved text rebuild does not upload OCR or author synchronized text.

The actual production executable now has an isolated TCP regression covering
legacy-off sync, cutover, mixed row exchange, asset upload, search routing,
publication, restart, receipt recovery, stale-peer rejection and adoption.
Source tests separately qualify rollback, admitted backfill joining, cache scope,
saved-text rebuild, closed-source rejection and sticky downgrade refusal.
See [server configuration, tests and rollback rules](../../../ultrabridge/docs/sync/alexandria-production-cutover.md).

Verification logs: `~/.cache/alexandria-production-binary.log`,
`alexandria-production-host-final.log`, `alexandria-production-final-race.log`.
Earlier three-repeat race qualification is retained in
`alexandria-production-host-race.log`. No live deployment or activation occurred.
Server checkpoint: `556d8ee` on `integration/forestread`.

Final cross-repository report: `/tmp/forestread-stage-2-k6kdYZ/report.json` passes
213 Kotlin tests, 53 shared-library scenarios with three crash repetitions,
Go race checks and 13 independent HUFF/CDIC oracle vectors. All 336 recorded
source hashes match. This uses synthetic fixtures (`corpus: 0`), not a new Downloads
book-corpus pass. Log: `~/.cache/alexandria-production-wiring-e2e-verified.log`.
An intermediate repeat overlapped Android/composite Rhizome builds and encountered
a missing-output compilation error; the final repeat ran sequentially and passed
without changing Rhizome source or dependencies.

Remaining: fresh backed-up deployment with capability off, explicit coordinated
live cutover, and actual Mini/Boox interoperability. The real tiny Go 6 II acceptance
pass is next-to-last, release packaging/signing last, and README/license/branding
housekeeping after the code is settled. Do not test destructive restore on live data.

Rebranding, README polish, PDF and a web reader are not prerequisites for this gate.
