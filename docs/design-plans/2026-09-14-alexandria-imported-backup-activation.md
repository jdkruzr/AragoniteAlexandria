# D77 — Explicit imported-backup recovery activation

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
following [D76 portable backups](2026-09-14-alexandria-library-backups.md).
This connects [D21's approved recovery policy](2026-09-12-forestread-recovery-safety.md),
not a new historical-content merge policy.

## User path

Settings → Data And Storage → Recover A Library uses the existing Reader cleanup
barrier to enter Library Setup. Imported copies are listed by local import date,
size and short identifier. Choosing one verifies it off-main and displays its writer
stroke/pending-change/book-completeness summary. Selection is visibly filled, rather
than relying on focus. Reviewing does not close the current owner or change its routing.

The user must acknowledge that the replacement is **empty**, then choose Preserve
Current Library And Prepare. That action durably pins the reviewed backup/hash,
the current file and identity, the expected selected-library pointer and a unique
operation ID before closing any writer. The current library gets a separate read-only
archive. The chosen imported backup is retained and copied through the existing recovery
coordinator into its own reservation, with a fresh empty working database and private
replica ownership. A device without an existing library skips only the absent-current
archive. No pending history, received rows or historical sessions enter the new writer.

Switch To The Fresh Library is a separate explicit action. It re-verifies both source
protections and commits the existing compare-and-set selection pointer. Open Sync Settings
then reaches the real shared enrollment page. Neither preparing, selecting nor opening
that page enrolls a device or enables sync. The user must connect and explicitly save
sync consent to retrieve server content. D75 qualified that existing enrollment path;
this slice does not repeat a server exchange with the new recovery replica.

The screen states that historical unsynced work remains preserved, not merged. Its
acknowledgment resets on Activity recreation before preparation. Once a durable intent
exists, Resume Preparation reuses that operation, not a new consent-based operation.
The setup destination now uses the shared after-draw UI refresh pattern; no ink surface
is attached and screenshots/instrumentation are not physical ghosting evidence.

## Restart and ownership boundaries

`ImportedRecoveryActivation` stores the immutable pending intent in the same strict
encrypted-preference backend as selection/private ownership. Malformed/unavailable
records cannot mean “no request.” The workspace namespace isolates test and interactive
libraries. The source name is constrained to imported recovery copies, hashes must match
the reviewed bytes, and unexpected selected-library changes are rejected before intent
publication or pointer replacement. Legitimate Android private-directory aliases are
resolved at the root; a substituted child path remains rejected.

On restart, an unfinished intent prevents reopening the old writer. The app offers an
explicit resume. `keep-UUID` and `restore-UUID` reservations persist across attempts;
their existing manifests, archives, fresh identity and credentials are reused. A selected
replacement is recognized only if its actual file still matches its recovery reservation.
Normal startup then opens that selected owner without enabling network activity. The
intent record may be replaced only after its prior replacement was selected and validated;
all recovery files remain, with no automatic deletion or old-identity revival.

Preparation and selection reuse StorageOwnerQueue and LibraryRecoveryCoordinator's
close/lease barriers. The active file is not renamed, overwritten or uninstalled. Any
uncertain failure stops for restart, preserving files rather than releasing another
writer. Read-only archive inspection, hashing and file work are off-main. Internal
qualification failures are available to tests, never interpolated into user-facing state.

## Verification

- **514 app + 309 format host tests pass**, including three new intent-codec cases for
  exact round trips, absent-current state, malformed/version/extra-field rejection,
  invalid paths and hashes. Build logs: `alexandria-activation-build-final.log` and
  `alexandria-activation-tests-final.log` under `/home/jtd/.cache/`.
- **Six native Mini tests pass**: two new activation cases plus all four D76 backup
  regressions. They exercise review without mutation, consent/recreation, explicit
  prepare versus switch, retained source files, fresh identity, empty working ink/outbox,
  unchanged unconfigured sync, the actual Sync Settings handoff, changed-review rejection,
  and recovery with no current library. Log: `alexandria-activation-final-native.log`.
- **Four distinct instrumentation-process phases pass**, run `rmu22o48e`: seed records
  intent then exits; prepare resumes without opening the old owner then exits; select
  reuses the already-prepared identity before committing selection; verify reopens the
  same selected identity with no queued changes or automatic sync. PIDs respectively
  `11565`, `11642`, `11716`, `11790`. Both archives retain the synthetic historical
  stroke and queued work; the fresh database has neither. Logs:
  `/home/jtd/.cache/alexandria-activation-rmu22o48e-{seed,prepare,select,verify}.log`.
  These are controlled process boundaries, not random mid-write kills or power cuts.
- Initial native attempts stopped safely at the overly strict private-directory alias
  check. A subsequent process test reached preparation but its inspection helper also
  needed a canonical root. The corrected complete run above supersedes those failed runs.
- Ten existing native Settings/history regressions also pass in
  `/home/jtd/.cache/alexandria-activation-settings-regression.log`. The pre-existing
  Compose-accessibility navigation case is explicitly excluded because Viwoods firmware
  occupies UiAutomation; no service is disabled or replaced to run these checks.
- Qualification APK SHA-256:
  `6f6de362324ac9bb3363938a0b6e29f60b0d936de384b86ae69d9c3c74b5f252`;
  test APK `77cfa0df48b8397923523a2d0b06cded7c7e56ed06822c3ad0b6cc705aa74da2`.
  Installed in place with the same certificate. No production package or server was changed.

The interactive setup page was visually inspected with its real 556 KiB backup chosen
for review: 27 writer strokes, 50 queued changes, 1/1 complete books. Consent is unchecked;
no preparation or switch was performed for that workspace. The two additional 408 KiB
copies are retained process-test fixtures. Screenshots:
`/home/jtd/.cache/alexandria-activation-review.png` and
`alexandria-activation-selected-review.png`. The original ForestNote main-file hash remains
`9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`.

Repeat the native tests with `ImportedActivationQualificationTest`, explicitly excluding
`#processRestartPhase` (its phase arguments are required). For the process sequence, use
a fresh lowercase/alphanumeric `activationRun` of at most 20 characters and invoke only
`ImportedActivationQualificationTest#processRestartPhase` four times, with `activationPhase`
set in order to `seed`, `prepare`, `select`, `verify`. Keep the same run ID, and require
each phase's `OK (1 test)` plus distinct recorded PIDs. No UiAutomation is used.

## Remaining boundary

This is safe **fresh-replica activation**, not direct activation of historical content.
Server-absent edits, offline content restoration, archive content browsing and OG backup
schema migration remain unimplemented. Actual server enrollment/pull after this new flow,
failed private commits at the new orchestration boundary, mid-I/O device kills, physical
power loss and low-space runs remain follow-up gates. Existing lower-layer tests are not
substitutes for those device checks. The interactive library is not selected away from;
all activation tests use disposable workspace IDs. Test recovery archives are retained.

Next: close the combined activation → enrollment/pull gate with a disposable server;
then design historical/offline content recovery without reauthoring old operation history.
