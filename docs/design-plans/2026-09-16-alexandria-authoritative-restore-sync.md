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

The original foundation was qualified against disposable fixture content. The
candidate publication/adoption API and real snapshot importer are now implemented
below. Production routes and live databases are unchanged; the Android reconnect
action is available in the qualification app against the opt-in candidate API.

### 2. Stage and validate the authoritative snapshot — implemented, candidate only

- Freeze a consistent snapshot of the restored local owner, with the publishing
  actor and its captured operation high-water pinned to that snapshot. Keep
  credentials outside it. Never relabel historical annotation sessions.
- Authenticate the explicit administrative action; upload bounded/streamed bytes
  into a staging area without touching the live library. Pin the snapshot hash,
  schema, target generation and request ID; resume/retry only that same request.
- Validate registered schema/content references and available book bytes. A partially
  downloaded book remains honestly incomplete. Do not drop a formerly complete book
  merely because it was larger than a request buffer.
- Prepare server writer/reader materialization and baseline downloads separately
  from live state. Stop/join old library workers before publication; late derived
  work must not repopulate old search/projection state afterward.
- Publish only Alexandria's library, relay/cursors and derived library state, never
  unrelated UB sources, settings, tasks, credentials or other service data. Couple
  that publication and receipt to the generation primitive above.

Implementation: `LibrarySnapshot` streams a private interchange ZIP containing a
strict manifest, original versioned row envelopes and complete content-addressed
book bytes. This is **not a change to the user's whole-database backup format**.
The server never opens uploaded SQLite: it constructs a separate database from
known DDL and runs the normal reader dependency/domain validation. Missing book
bytes remain missing. The archive and expanded payload are bounded at 64 GiB;
individual rows and manifest sizes are bounded before allocation. SHA-256, chunk
hashes, ZIP CRCs, exact schema and original operation identities are checked.

`internal/libraryrestore` is mounted only by assetlab's explicit
`--reader-restore-sync` flag, alongside enrollment. Publication requires native
Basic-admin approval; a device key cannot publish. Old authenticated devices can
discover/download only the current baseline and acknowledge adoption, without
regaining ordinary row/asset write access. Reader/search workers are canceled and
joined before the atomic replacement, then restarted without old in-memory cursors.
Unrelated UB data and credentials remain intact; unreferenced immutable asset bytes
are retained for later garbage collection, not presented as library contents.

### 3. Publisher resume and peer adoption — protocol and native handoff implemented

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

The core journal pins the publisher's snapshot/high-water and only removes its
included outbox entries after the exact receipt. Newer edits remain queued. Import
uses a fresh actor and the original row provenance, never old outgoing journals.
`RestoreSyncClient` uses bounded streaming transfers and refuses redirects.

Android's `LibraryRecoveryCoordinator.adopt` now closes the old owner under the
existing recovery lease, saves an internal safety snapshot, pins the baseline and
previous selection, imports into an unbootstrapped private stage, and durably saves
the new key before acknowledgement. Only then does it publish the selected-library
pointer and remove the replacement's local sync fence. Existing sync consent is
carried over only after this completes. Retry uses the same reserved actor/key;
changed requests or competing selections are refused. No displaced ink is merged.

**App-facing orchestration implemented:** `RestoreSyncFlow` is application-owned,
with an encrypted private journal recording the exact target, source selection,
snapshot and request. It never stores the server login password. Settings offers
Replace Synced Library only for a restored library; the confirmation names the
server and explains the effect on other devices. Canceling does nothing. Explicit
publication uses the existing server login, not a new backup password or user role.
Snapshot creation, ZIP/hash work and network requests run off the main thread.

Startup first queries the publisher-only receipt endpoint using its enrolled device
key. A committed replacement finishes locally without another password; a request
not yet published asks for the existing server login to retry the same request.
After snapshot capture, newer edits remain queued for ordinary sync. Peer discovery
routes the resumed reader, writer or Settings surface through the existing renderer
shutdown and owner handoff. Startup resumes a pinned adoption before opening its
old owner. The retry button does not mint another actor or replacement operation.
Ambiguous private state, changed selections and uncertain driver close fail closed.

The qualification app now calls these paths. Live production service mounting and
rollout remain gated. A peer with an obsolete adoption now checks the current
baseline before work and after a generation conflict. Under the owner lease it
accepts only the original selection or that exact attempt's selected stage, carries
sync consent over, and atomically journals a new adoption. Old stages/archives are
retained; no old outbox is replayed. Repeated changes are bounded to three attempts
per run, with the latest durable intent retained for retry.

A superseded publisher pauses sync instead of reusing its upload approval. Settings
explains the server change and offers Use Latest Shared Library with a separate,
server-naming destructive confirmation. Cancel retains the current offline copy.
Confirm atomically converts the pending publication into adoption; a restart resumes
that adoption, never another publish. No new server role, password or merge wizard.

### 4. End-to-end and real-device gates

Use a temporary server and isolated workspaces. A creates backup, B makes later
online and offline edits, A restores and publishes, B reconnects. Assert the backup
contents and post-restore edits survive exactly once, later discarded contents stay
absent, and old operation IDs are not re-authored. Cover removed books and annotation
sessions/erasures, references, recognition/search and full book hashes.

Kill both sides around upload completion, publication, reply, adoption and local
pointer commits. Race two deliberate restores and delayed row/asset requests. Check
restart, retry, schema refusal, corruption, incomplete assets and storage failure.
Qualify the Android action in an in-place Mini build before production rollout. Never use
the user's interactive library or the live server as the destructive test target.

## Generation-foundation verification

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

## Publication/adoption verification

- Real Kotlin/Go HTTP test publishes writer/reader content and complete book bytes,
  kills the server after commit but before delivering the publication reply,
  restarts it, recovers the exact receipt, rejects the old peer's upload, adopts
  with a fresh actor, and pulls the publisher's post-snapshot edit. Fresh edits
  then converge normally. Discarded offline ink stays only in the old database.
- Additional core tests preserve raw ink, versions, asset bytes and post-snapshot
  outbox entries. Pre-sync writer rows gain provenance only when genuinely absent;
  existing provenance is not re-authored and preparation cannot enable networking.
- Go race tests exercise atomic content rollback, malformed/duplicate
  snapshot rejection, missing/null publication high-water, HTTP authority boundaries,
  exact adoption retries and worker cancellation/join ordering. Full UB tests pass.
- Mini: `RestoreSnapshotQualificationTest` passes both native tests. The second
  interrupts all four local handoff boundaries (staged, acknowledged, selected,
  ready), retries them using the actual SQLite driver, encrypted vault and selection
  pointer, checks the new actor/consent, and verifies intended versus displaced ink.
  All databases/workspaces are new and disposable; no interactive library is replaced.
- Qualification APK SHA-256:
  `f46fca675c38de7df13b97884898845640cff1bf2e051d48050716f8f48d2509`.
  Test APK: `9924a3078ca8b5d37745809da7303725ef8a15349676d9a6bf1ad2f565b58d10`.
  Installed in place on the Viwoods Mini with the existing matching certificate.
  Native log: `~/.cache/alexandria-adoption-mini-final.log`; Android build/JVM log:
  `~/.cache/alexandria-adoption-native-build.log`.
- Existing simple-restore regression: four native tests pass; its separate
  argument-driven killed-process phase is intentionally skipped in this invocation.
  Log: `~/.cache/alexandria-simple-restore-regression-final.log`. App JVM: 514/514;
  format JVM: 309/309, no skips or failures.
- Final headless report: `/tmp/forestread-stage-2-pkkdCJ/report.json`; log:
  `~/.cache/alexandria-restore-handoff-e2e-final.log`. All 290 recorded source hashes
  match. 194 Kotlin tests across 40 suites, 53 shared-library process scenarios,
  Go race/vet checks and 13 independent HUFF/CDIC vectors pass. Harness binary:
  `2a4a8b4813bce79d9720f532c09457512310baac3b3d18600f5261353be5c0dc`.
  This runner does not itself qualify Android selection/UI; the native evidence
  above is separate. Server implementation saved as UltraBridge `19febc1` on
  `integration/forestread`; Rhizome remains at the existing `df45a06` foundation.
- No production deployment, live library reset, credential export, DNS change,
  screenshot/image dump, or device uninstall in this slice.

## App-facing continuation verification

- Mini real HTTPS: `docs/test-plans/forestread-device/restore-run.mjs` runs five
  distinct app processes against a disposable, explicitly enabled assetlab server.
  Final report: `/tmp/forestread-https-ySw2Rd/report.json`; log:
  `~/.cache/alexandria-restore-flow-https-final.log`. All 49 recorded source hashes
  match this implementation. The form's canceled confirmation leaves the journal
  absent; confirmed publication survives interruption after upload and after the
  server receipt. Startup completes via device-key receipt lookup without a saved
  server password. Exactly one publication reaches the server. Peer adoption retries
  after selection with the same fresh actor/key. Old online/offline ink is absent,
  post-snapshot publisher ink and subsequent peer ink converge, and complete EPUB
  bytes are usable on the new peer.
- App APK SHA-256:
  `497ab20eef6875604b66a924bff23a3127138428c4bd2359a8778f35fa0b869e`.
  The five-phase test APK was
  `5dc99b474ca9fa8cf8bf418b0145f8995d3c0c588671d158aa28e1f7eaeaa458`.
  In-place installation retained the existing signing identity and interactive data.
- App JVM: 518 tests; format JVM: 309 tests; all pass. Eight narrow HTTPS-proxy
  tests pass. Full UltraBridge Go tests and targeted restore race tests pass.
  Native local regression passes both snapshot/adoption tests and four simple
  restore tests; its separate argument-driven process test is intentionally skipped.
  Logs: `~/.cache/alexandria-restore-flow-{build,server,ub-all,mini-regression}-final.log`
  and `~/.cache/alexandria-restore-proxy-tests-final.log`.
- Headless final report: `/tmp/forestread-stage-2-IewDJx/report.json`; log:
  `~/.cache/alexandria-restore-flow-e2e-final.log`. 194 Kotlin tests/40 suites,
  53 process scenarios, Go race/vet checks and 13 independent HUFF/CDIC vectors pass.
  Of 302 recorded hashes, only `strings_restore_sync.xml` changed afterward to
  clarify the existing server login and replacement action; that final wording and
  its Settings rendering are covered by the final Mini APK/HTTPS report above.
  Harness binary: `137e37c2aefcbdd3f9d399d4dfc231dbdfefa1239d64d4c9a52c038438ecbfa8`.
- One earlier headless run (`/tmp/forestread-stage-2-kPE5Ph/report.json`) failed in
  the captured Go contract group; its old runner discarded failure output, so its
  cause is not established. The runner now retains captured failure diagnostics.
  The same vectors passed standalone, five repeated race-test runs, and the full
  rerun. Repeat log: `~/.cache/alexandria-restore-flow-go-vectors-repeat.jsonl`.
- Candidate server receipt endpoint saved/pushed as UltraBridge `21f56b1` on
  `integration/forestread`; no Rhizome change. No live deployment or user-library
  replacement. Temporary Cloudflare Private DNS was needed on the Mini; both
  original settings were absent and were deleted/restored to `null` after testing.
- Follow-up: the user reported Android Back from Restore's file selector closing
  the app while process-restart qualification was in progress. The isolated
  `BackupPickerQualificationTest` opens the real Android DocumentsUI picker and
  waits for shell-injected `input keyevent 4`. It passes: Settings remains on Data,
  the same owner/identity/history are intact, no replacement is queued, and a
  subsequent Settings Back returns to its home section. No navigation correction
  was made because this did not reproduce the reported exit. Test interference is
  possible, not established. Log: `~/.cache/alexandria-restore-picker-mini.log`.
  Run this class with `-e pickerBack true`, wait for `picker_ready=restore`, then
  send one Back while DocumentsUI is foreground. All data is fixture-private;
  the test closes its activities after assertions, so that final exit is expected.

## Superseded restore continuation

- Real Mini HTTPS run: `/tmp/forestread-https-tBSxUg/report.json`, log
  `~/.cache/alexandria-superseded-https.log`. Seven separate processes; four isolated
  workspaces; exactly two publications and four successful adoptions. A second
  restore supersedes a peer after its old pointer commit and a different publisher
  after upload. The peer rolls forward with a fresh actor. The old publisher cannot
  submit again; cancel preserves its ink and pending intent; confirmed adoption
  survives another restart. Latest book bytes and new peer ink converge, discarded
  generations do not. All 52 recorded hashes match.
- Final application APK:
  `994352e33aba11272ad7890777f18ae163420e1daad1a078301dcf620d384b01`.
  Test APK: `ab91dd4a27aab468db937eb369cdefa128df6863ca572030b37689797ea81eef`.
  Installed in place on the Mini. Native snapshot tests now also exercise selection
  resolution/consent at all four interrupted handoff boundaries; both tests pass.
  Log: `~/.cache/alexandria-superseded-native.log`.
- App JVM 520/520, format JVM 309/309; eight proxy tests pass. Build/JVM log:
  `~/.cache/alexandria-superseded-build.log`; proxy log:
  `~/.cache/alexandria-superseded-proxy.log`.
- Ordinary five-process restore regression also passes on the same APKs:
  `/tmp/forestread-https-QB8pcH/report.json`, log
  `~/.cache/alexandria-superseded-regression-https.log`. An earlier attempt could not
  establish its temporary public TLS route, before any device phases; rerun passed.
  Original Mini Private DNS settings are restored (both absent/`null`). No live
  server deployment, interactive-library replacement or new image/bin dumps.
- First HTTPS supersession run reached adoption successfully but its assertion tried
  opening the displaced book rather than the latest replacement book (generated ZIP
  timestamps make their asset IDs different). The fixture now records the actual
  latest book ID. No product change was needed for that failure.
- User-requested Settings cleanup: the obsolete Import From ForestNote placeholder
  and its strings are removed. Restore is the one UI entry point; no new importer or
  backup-format compatibility is claimed by removing a placeholder.
  Both native Settings inventory/read-only-checklist tests pass on the installed
  Mini build (`~/.cache/alexandria-superseded-settings-mini.log`).
- Return to [production-server integration](2026-09-16-alexandria-server-integration.md).
