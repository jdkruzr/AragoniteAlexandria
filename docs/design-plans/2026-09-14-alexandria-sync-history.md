# D74 — Sync history and reconciliation checks

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
following [D73 Viwoods qualification](2026-09-14-alexandria-viwoods-qualification.md).

## Implemented slice

Settings → Sync → Status And Recovery → **Sync History And Checks** replaces the
unconnected history placeholder with a full-page, read-only local summary. It shares
the rounded Settings sections, lightly shaded action buttons, resource strings/plurals,
scrolling content and fixed Back header. Back returns to Sync; recreation restores
the History destination. It is available through the same Settings page from either editor.

The three groups separate:

- **Waiting To Send:** saved operation counts for Writer, Reader and shared/other rows.
  These are not document counts; an empty row queue does not establish asset backup
  completion or other-device convergence. File progress remains in Book Transfers.
- **Reconciliation Checks:** saved transport activation, local author/site agreement,
  the initial-pull marker, schema replay preparation and outstanding column-repair tickets.
  A matching schema marker means prepared, never admitted or completed. Saved activation
  is explicitly distinct from this device's current Enable Sync consent.
- **Retained History:** durable server cursor, next local operation sequence, current
  row-provenance count, recorded column-upgrade plans and legacy-archive presence/counts.
  Archives remain local evidence in the same database, not independent backups.

This is **not a per-attempt timeline, last-success timestamp, full integrity audit or
interactive repair workflow**. None is inferred from HLC timestamps, a zero queue or
an absent legacy archive. The page says so. Missing singleton state/read errors display
an unavailable message instead of zero/default success; mismatched identity or incomplete
archives produce explicit recovery-review warnings. Existing setup/recovery remains
separate; there is no reset-cursor, re-author, clear-queue or restore button on this page.

## Ownership and performance

`NotebookStore.syncHistorySnapshot` dispatches onto the existing serialized database
owner. `NotebookRepository` wraps all reads in one SQLDelight transaction. The new
reader performs only SELECTs/aggregates, never creates an adapter, discovers credentials,
enrolls, prepares schema replay or starts transport. No Rhizome/Server runtime changes,
schema migration or registry/hash change is required.

The result has fixed size: aggregate counts, booleans and enums, without row payloads,
book text, handwriting, archive contents, account details or raw exception messages.
Counts can scan metadata/outbox tables but run off-main and only on entry or explicit
Refresh Status; there is no polling or whole-history materialization on the JVM heap.
Shared references and unfamiliar table names are grouped into Shared / Other.

The view owns only its read coroutine. Closing cancels it, and a late non-cancellable
result cannot publish or request a refresh. Failed reloads remove stale counts. Initial
success **or failure** releases the shared committed-frame transition barrier once;
ordinary Refresh Status reads do not request another destination flash.

## Verification

Full JVM suites pass: **309 format + 506 app tests**, no failures/errors/skips.
Five new format tests check complete logical-table preservation across repeated reads,
mixed queue categorization, upgrade/archive evidence, unknown names, missing/invalid
state and warning conditions. A new same-owner app test proves local-only observation
preserves queued payloads, private records and identity and fails after owner shutdown.

On the normally configured Viwoods Mini (Android 13/WebView 101), **11 native tests**
pass across SyncHistoryQualificationTest, BookTransfersQualificationTest,
SharedSyncSettingsQualificationTest and SettingsResourcesQualificationTest.
The three new history checks cover 330dp containment, safe status copy, explicit refresh,
failed-read redaction/stale-count removal, no polling, late-response suppression, actual
owner reads, recreation, Back → Sync, and one committed-frame refresh per destination.
Tests use native Views, not the firmware-owned UiAutomation slot.

Evidence: `/home/jtd/.cache/alexandria-viwoods-S2S9Um/`:
`history-full-build.log`, `history-device.log`, `history-sync.png`, `history-top.png`,
`history-bottom.png`. The interactive test library shows 47 queued changes (32 Writer,
15 Reader), cursor 0 and no activation; Refresh Status leaves those observations unchanged.
This inspection is not a physical ghosting signoff or a server connection test.

The debug-certificate-matched qualification app/test APKs were upgraded in place.
Product SHA-256: `39ce10ec8ebdf457d7511af759a71bff9b3adcc3550bed4f0f5895f078acec5c`.
Test SHA-256: `3549bc993cd3599e169768a6fbb8b452155ff31d65bea9ece3d6d86ca3d93664`.
The original ForestNote main-file checksum remains
`9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`.
No original app/data, firmware service, sync consent or live-server state was changed.

## Return to the larger plan

Next is full Settings-form enrollment against a disposable Alexandria Server, including
the real network route and separate Connect/Enable/Save behavior; then whole-library
backup/restore. A durable attempt timeline would need its own retention, redaction and
crash-ordering contract; it is not smuggled in as a new sync engine here. Any interactive
reconciliation/restore must use the established identity and recovery policy, with
explicit choices rather than automatic repair. Live-server activation remains a separate
backed-up deployment gate. Sleep/wake and firmware-blocked accessibility tests remain
the separate D73 device gates.
