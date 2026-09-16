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

Product direction recorded; the current implementation still uses the older imported-copy
and fresh-replica flow. Implement replacement semantics and update its UI/tests next.
No actual restore or user-data deletion has been performed for this change of direction.
