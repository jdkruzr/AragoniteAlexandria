# Alexandria production-server integration

Return hook: [larger integration plan](2026-09-12-forestread-progress-review.md).
Prerequisite: [authoritative restore and supersession](2026-09-16-alexandria-authoritative-restore-sync.md).

One author, multiple devices. No new administrator role or backup wizard. All
destructive qualification uses isolated databases, not the live server or tablet
library. Default production routes remain unchanged until the full host is qualified.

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

## Remaining host work

1. Extract/reuse the mixed-library host from assetlab instead of maintaining a second
   implementation. Put production installation behind an explicit, default-off
   source capability. Mount enrollment, bounded mixed rows/assets, search and restore
   together; do not expose restore against the old ungated row endpoint.
2. Coordinate writer bridge/backfill/compaction, reader projection and reader search
   under one replacement lifetime. Stop/join all workers before commit; replace
   in-memory cursors/queues afterward. Include manual server mutations/reprocessing
   in admission so an in-flight old request cannot write into the new library.
3. Preserve unrelated UB sources/settings/tasks/credentials. Invalidate or rebuild
   only this library's rendered/search/embedding state, including any in-memory
   embedding cache. Test failure before commit and worker restart after rollback.
4. Qualify the actual production host with a disposable populated server database:
   ordinary legacy notes while capability is off, explicit enrollment/cutover,
   mixed library exchange, publication/adoption, restart and supersession. An old
   unbound client must not bypass the generation fence through the legacy route.
5. Only then plan backed-up live deployment and real Mini/Boox interoperability.
   Do not silently activate destructive replacement on the live server as a test.

Rebranding, README polish, PDF and a web reader are not prerequisites for this gate.
