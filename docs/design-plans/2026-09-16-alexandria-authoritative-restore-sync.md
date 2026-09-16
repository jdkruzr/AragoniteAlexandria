# Authoritative restore and safe sync reconnection

Return hook: [integration progress](2026-09-12-forestread-progress-review.md), after
[simple backup/restore](2026-09-16-alexandria-simple-backup-restore.md).

## Approved behavior

2026-09-16: the user confirmed that a backup restore is deliberate. Reconnection
must make the restored library authoritative everywhere. It is **not** a rejoin
that merges newer server edits/deletions back into the restored library.

One author, multiple devices. No tenants, sharing roles, or conflict-review wizard.
The current locally restored library (including edits made since restoring it)
becomes the new shared state. An explicit Replace Synced Library confirmation must
name the server and explain that newer shared contents will be replaced on other
devices too. This is not authorization to reset the live server during development.

Other devices must replace their previous-generation library before sending
anything. Their old outboxes, incoming replies, transfer jobs and cached callbacks
cannot resurrect discarded content. Preserve a safety snapshot of displaced local
work internally; never silently merge it back or invent a recovered-copy workflow.

## Implementation sequence

### 1. Durable server publication boundary — implemented, candidate only

`UltraBridge/internal/syncgeneration` records one random generation for the shared
library and each enrolled replica's binding. Initial migration binds existing keys
once; subsequent startup never advances an old binding. Enrollment retries cannot
cross the boundary. The generation is not a new content ID or an authorization
secret, and a client-supplied generation header cannot change its binding.

The internal publication primitive locks the SQLite writer and compares the
expected generation. It runs the host's prevalidated content replacement in the
same transaction as the new generation and durable receipt. The receipt binds a
random request ID, expected generation, snapshot digest and publishing replica.
Exact retries return that receipt without applying the replacement again. Changed
requests or retries superseded by another restore are refused.

Only the publisher is advanced automatically: it already holds the approved
snapshot. Peer requests return `409 library_replaced`. Candidate mixed row sync
rechecks the admission inside the writer transaction, before reader receipts,
writer mirrors, relay, ACK, cursor or clock changes. Rhizome's optional asset
`BeforeWrite` transaction hook does the same for staging, chunks, invalid reset,
and both sides of long-running hash verification. No network/hash loop holds the
database writer. The default nil hook retains ordinary Rhizome behavior.

This is a **foundation, not a working remote restore**. The generic transaction
callback is exercised against disposable fixture content. There is no publish
HTTP endpoint, baseline importer, device adoption endpoint, or Android reconnect
button yet. Production routes and live databases are unchanged. The existing
offline restore fence remains enabled in Alexandria.

### 2. Stage and validate the authoritative snapshot — next

- Freeze a consistent snapshot of the restored local owner, with the publishing
  actor and its captured operation high-water pinned to that snapshot. Keep
  credentials outside it. Never relabel historical annotation sessions.
- Authenticate the explicit administrative action; upload bounded/streamed bytes
  into a staging area without touching the live library. Pin the snapshot hash,
  schema, target generation and request ID; resume/retry only that same request.
- Validate SQLite/schema/content references and available book bytes. A partially
  downloaded book remains honestly incomplete. Do not drop a formerly complete book
  merely because it was larger than a request buffer.
- Prepare server writer/reader materialization and baseline downloads separately
  from live state. Stop/join old library workers before publication; late derived
  work must not repopulate old search/projection state afterward.
- Publish only Alexandria's library, relay/cursors and derived library state, never
  unrelated UB sources, settings, tasks, credentials or other service data. Couple
  that publication and receipt to the generation primitive above.

### 3. Publisher resume and peer adoption

- After confirmed publication, durably bind the publisher to the receipt and only
  acknowledge changes already included in the snapshot. Preserve edits made after
  the snapshot as new-generation work. A lost response must not mint a new restore.
- Add authenticated state/baseline access for a behind-generation device without
  granting it normal write access. Stage and validate the full baseline, close its
  old owner/renderer, atomically replace locally, and use a fresh local actor.
- Resume ordinary rows/assets only after adoption completes; process death between
  download, local replacement and server acknowledgement must be retryable.
- Older clients stop safely; they cannot bypass the fence by retrying enrollment.
  The UI explains that the shared library was restored and that adoption/update is
  required rather than repeatedly reporting a generic network failure.

### 4. End-to-end and real-device gates

Use a temporary server and isolated workspaces. A creates backup, B makes later
online and offline edits, A restores and publishes, B reconnects. Assert the backup
contents and post-restore edits survive exactly once, later discarded contents stay
absent, and old operation IDs are not re-authored. Cover removed books and annotation
sessions/erasures, references, recognition/search and full book hashes.

Kill both sides around upload completion, publication, reply, adoption and local
pointer commits. Race two deliberate restores and delayed row/asset requests. Check
restart, retry, schema refusal, corruption, incomplete assets and storage failure.
Only then enable the Android action and install an in-place Mini build. Never use
the user's interactive library or the live server as the destructive test target.

## Current verification

- Go race tests cover publication rollback, changed/lost/superseded replies, two
  competing SQLite connections, stale admission, revocation, migration/restart,
  malformed fences, accidental removal of reserved publication state, and all
  asset writes (including verifier completion).
- Real HTTP test admits a mixed writer/reader request, commits a generation change,
  then releases the delayed request. No rows, receipts, ACK/cursor or clock changes.
  An old peer supplying the new generation header still cannot reach any route.
- All UltraBridge Go packages and Rhizome server Go race tests pass. The shared
  Kotlin/Go regression runner also now includes generation race tests and hashes
  these new sources. The final run passes all 53 shared-library process scenarios,
  191 Kotlin tests across 39 suites, Go race/vet checks, and 13 independent HUFF/CDIC
  oracle vectors. This is regression coverage plus the new generation tests, not
  end-to-end authoritative restore qualification (the publication/adoption flow is
  still pending).
- Final report: `/tmp/forestread-stage-2-HaUxTI/report.json`; runner log:
  `~/.cache/alexandria-generation-e2e-final.log`. Full server/race logs:
  `~/.cache/alexandria-generation-{ub-all,rhizome}-final.log`.
  All 275 recorded source hashes match the final tree. Harness server SHA-256:
  `a793ff7cfbf77e7118a33f6d9bfc66ebce464e7148e4d01d618964ec723480fa`.
- No tablet install, live deployment, DNS change, or real data replacement in this slice.

Saved foundation revisions: Rhizome `df45a06`, UltraBridge `b628513`, both on
`integration/forestread`. These are not production deployment or remote-restore
completion markers.
