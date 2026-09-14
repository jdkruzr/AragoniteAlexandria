# D72 — book transfers and offline availability

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
following [Sync Settings](2026-09-14-alexandria-sync-settings.md).

## Scope

Settings → Sync → Book Transfers And Offline Availability is a separate opaque page,
using the shared rounded controls and destination-owned committed-frame refresh. Back
returns to Sync. Navigation controls stay at the top. The existing transfer policy is
explained, not silently changed: enabled, foreground, online sync automatically transfers
original assets, including retained Trash. Selective downloads, eviction and per-book
pinning are not implemented. No new Rhizome contract or Server changes are needed here.

The page shows 20 books at a time using keyset pagination; the cursor and previous-page
stack survive recreation. Each book shows original size, actual device availability,
upload/download phase, verified bytes for the current attempt, failures and the time of
the last server-ready observation. A server observation is not a permanent backup promise.
Local availability comes from the actual verified asset, not cached `TransferJob.localReady`.
Raw transport/private-storage errors are never interpolated into UI text.

## Boundaries

`ReaderStorage.bookTransfers` is a bounded read on the existing writer dispatcher. It
does not create transfer tables or a scheduler. Queue observations use the same hashed
server/account/library scope as `MixedSyncCoordinator`; another server's job cannot
provide progress or a server-ready claim. Original book bytes are not read to display
status. Every new label is in Android string resources.

Visible, focused pages poll every two seconds, reusing cards and skipping unchanged
bindings. Background polling does not pulse buttons between disabled and enabled colors.
Leaving the section cancels its work. Initial success/error and explicit page navigation
participate in transition cleanup; ordinary progress updates do not trigger full flashes.

Retry is explicit, restricted to existing WAITING/FAILED jobs on the existing admitted
coordinator. It checks the current local identity, private replica token, foreground and
enabled gates, and uses Rhizome's `retryAsset`. It does not enroll, enable sync, create a
worker or reset invalid staging bytes. Offline retry can reset that one job and remain
queued without network requests. The foreground driver still owns connectivity/admission.
Retry controls are disabled until the existing worker is eligible; the command rechecks
the gate rather than trusting the UI.

## Qualification

JVM coverage uses real SQLite and the existing fake transport to check bounded paging,
retained Trash, no observation writes/enrollment/scheduler creation, cross-server scope
isolation, stale local-ready observations, partial/corrupt downloads, disabled retry,
offline retry, missing/nonfailed-job refusal and retention of existing verified chunks.

Native tests cover a 330dp page with upload failure and partial download, long titles,
explicit retry, cursor restoration, error redaction, close-during-load cancellation,
no polling after close, and exactly one destination refresh with Back returning to Sync.
The native populated fixture injects snapshots; it is not a form-to-HTTPS transfer test.

Checkpoint: 504 app JVM tests and 16 native Settings/transfer tests pass. Evidence is in
`/home/jtd/.cache/alexandria-fork-ZsLEgL/`: `transfers-native-verified.log` and
`transfers-narrow.png`. Earlier runs caught a row-tag receiver mistake, the obsolete
placeholder assertion, and a pre-existing form test measuring before layout; the final
run retains all bounds assertions and waits for measured geometry. Installed app SHA-256:
`98e633ac10d56c64abc3cff4e2439ae17e4ff50a3c0bd20d77aa5ec24e60e142`.
Interactive-library before/after SHA-256 remains
`32562a67f437ff79940b20e39ac7b295c273aed4076677634e07e8b336be6924`.

## Next

Sync history/reconciliation UI, full Settings-form enrollment against a disposable Server,
and whole-library backup/restore remain next. Integrated Viwoods qualification and backed-up
live-server activation remain separate gates. No interactive user books or ink are created
by the test fixtures, and no production connection is enabled by opening this screen.
