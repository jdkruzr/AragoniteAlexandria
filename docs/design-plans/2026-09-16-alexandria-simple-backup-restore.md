# Backup and restore — simplified product contract

User direction, 2026-09-16. This supersedes D79's recovered-copy proposal and D77's
empty-replica/server-pull workflow as the normal user-facing backup/restore feature.
Return hook: [integration review](2026-09-12-forestread-progress-review.md).

## Backup

Choose the destination using the system file picker. Write a consistent snapshot of
the whole library database, including locally stored book bytes, notebooks, ink,
reader annotations and their stored transcriptions. Confirm success and show the
chosen destination. Device-private credentials remain outside the backup.

## Restore

Choose the backup. Show one explicit destructive confirmation, naming the selected file:

“This will erase the entire contents of your current library and replace them with
the contents of this backup. Continue?”

No leaves the current library untouched. Yes validates the backup, stops the active
database owner and workers, safely replaces the current library, then reopens the
restored contents. The backup itself is not modified. A corrupt or unsupported file
must not destroy the working library.

The result is the backup's actual content, available locally, not an empty library
waiting for a server pull. No recovered-copy folder, manual archive selection stage,
replica preparation/switch wizard, historical merge or selective restoration UI.

## Internal implementation constraints

Keep consistent snapshots, off-main streaming/validation, orderly owner shutdown and
failure-safe publication behind this simple flow. These are implementation details,
not additional user decisions. Restoring this device is not authorization to wipe the
Server or other devices. Sync must not automatically merge newer server contents into
the restored snapshot; keep it paused after restore while the internal identity/journal
handling is revised for this contract. Do not resume a rolled-back operation counter or
silently replay old accepted history. Do not turn that concern back into a recovery wizard.

## Status

**Reconnection policy resolved, 2026-09-16:** the user confirmed deliberate restore
means the restored library becomes authoritative on the Server and other devices.
Follow [authoritative restore sync](2026-09-16-alexandria-authoritative-restore-sync.md),
not a merge with newer server history. The offline fence below remains until that
publication/adoption path is implemented and qualified.

Implemented and verified in the qualification app on the Viwoods Mini.

- Settings → Data has Back Up Library and Restore Library Backup. No inspection,
  recovery-copy selection, or replica-preparation controls in the normal path.
- The destination filename is reported after export. Restore names the chosen file
  in one destructive Yes/No confirmation. Rotation retains the unaccepted confirmation.
- Validation and copying run off-main. Renderer cleanup, worker shutdown, and the
  storage-owner lease precede publication. The existing atomic selected-library pointer
  publishes a fully checked working database. Old database files remain internal fallback
  material, not another visible library or an automatic merge source.
- Actual book bytes, writer ink, reader annotation contributions, transcription rows,
  and document IDs/provenance are retained. A fresh local identity and empty transport
  journal prevent reuse of a rolled-back sequence. New handwriting edits get new sessions;
  original sessions and their strokes remain intact.
- Restored libraries are currently **offline-only**: a durable local marker blocks both
  Settings enrollment and the mixed transport, including after restart or another backup.
  This is a deliberate temporary restriction, not a finished restore-to-server policy.
  Safe reconnection is the next remaining sync design/implementation task; no server or
  other device is reset by this restore.
- Obsolete back-stack writers refuse to resume against the closed owner. UI recreation
  during replacement reattaches to the application-lifetime job.

Tests use disposable workspaces only. The interactive Mini library must not be restored
as part of automated qualification.

## Verification, 2026-09-16

- 514 app and 309 format JVM tests pass.
- Eight native backup/restore checks pass on the Mini (the combined nine-test report
  additionally includes the restart test, skipped without its phase arguments).
  Coverage: whole-library bytes and credential scrubbing; queued snapshot cancellation;
  export/result after rotation; destructive-dialog cancel after rotation; invalid backup
  rejection; original ink/annotation/provenance/transcription search; later-edit removal;
  post-restore writing; repeat backup/restore; injected pre-publication failure; and the
  real Settings → borrowed Writer → replacement Library transition.
- Two explicitly invoked restart phases pass in separate Android processes (3908/4258),
  including an in-place app upgrade between them. Both original restored ink and a new
  offline edit survive; the discarded later edit remains absent, and the sync fence remains.
- Final qualification APK SHA-256:
  `363b0e8b11003f5d439fb65462239f5ba7b5c5d84bef272de4c3a27b7be9b7f0`.
  Test APK: `90ffa256a6e3fed93964ddc5685e28dfa4e747d6650990b4c15c207f2768a90b`.
  Installed in place with the matching qualification certificate; no uninstall or DNS change.
- Logs: `~/.cache/alexandria-simple-restore-final-build.log`,
  `alexandria-simple-restore-mini-final.log`, and
  `alexandria-simple-restore-process-{seed,verify}.log`.

The original ForestNote database and the interactive Alexandria library are not restore
test targets. These tests do not establish physical e-ink ghosting quality.
