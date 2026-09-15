# D76 — Whole-library backup and read-only recovery import

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
after [D75 enrollment](2026-09-14-alexandria-settings-enrollment.md).
Recovery policy remains [D21](2026-09-12-forestread-recovery-safety.md): one author,
separate device identities; historical identities must not resume writable sync.

## Connected boundary

Qualification Settings → Data now offers Export Library Backup, Import Backup For
Recovery, and Inspect Latest Recovery Copy. Native section panels and action styling
reuse the shared Settings language. SAF chooses the destination/source. Cancellation
does nothing; status avoids raw exception messages. An application-context controller
survives Activity recreation without restarting work or retaining an Activity. Back is
disabled during work. This remains qualification-host wiring, not production activation.

Export queues `VACUUM INTO` on the existing NotebookStore owner. Scrubbing, integrity
checks, book-chunk verification, hashing and compression then run on the IO dispatcher.
Cancellation waits for a queued snapshot to finish before unlinking its staging file.
The database contains both writer and reader records, asset chunks, annotations, ink,
recognized text, positions and pending history. Incomplete book bytes stay incomplete
and are reported as such; export never secretly downloads or enables sync.

Private credentials/recognition models are outside the database and are not copied.
Legacy plaintext sync fields are scrubbed only in the standalone snapshot, preserving
unknown settings keys. Secure delete plus VACUUM removes their unused-page remnants.
Android requires consuming the result row from `PRAGMA secure_delete=ON` with rawQuery;
the first Mini run caught an execSQL misuse here and the corrected device run passes.

`.alexandria-backup` version 1 is a ZIP with exactly an ordered `manifest.json` and
`library.sqlite`. The manifest declares format/version, database length, SHA-256 and
credentials exclusion. Parsing bounds the manifest at 4 KiB and database at 64 GiB;
copying streams in 64 KiB blocks. Unrecognized entries, directories, unsafe entry names,
unsupported versions, excess bytes and checksum failures are rejected. Destination
files are create-new only. SHA-256 detects damage, not authenticity; this is **not an
encrypted archive**, and Settings says so. Providers can leave a partial output on
failure/process death; success is only reported after close completes. Keep backups
off-device in a trusted location.

Import validates the envelope, then the exact supported writer/reader schema, SQLite
integrity and individual/full book hashes through AndroidRecoveryDatabase's read-only
path. No OpenHelper, migration, writer, worker, enrollment, selection or private-vault
write is invoked. A verified database is made read-only and published without overwrite
under `filesDir/library-backups/recovery-UUID.sqlite`; the parent directory is synced.
The original SAF document is untouched. Failed staging files are removed. Process death
may leave private `.stage` files, never a selected working library. Verified copies are
not automatically deleted and can be inspected again after controller/process restart.
They are app-private and do **not** survive uninstall; keep the original portable archive.

## Evidence

- Host: **511 app + 309 format tests**, zero failures. Five new envelope/scrub unit tests
  cover byte-exact round trip, existing-file preservation, invalid version/declaration,
  checksum damage, short/long streams, unexpected/traversal entries, bounds, missing
  manifest and unknown settings retention.
- Viwoods Mini: **4 new native tests pass** without UiAutomation or firmware changes.
  Actual mixed DB round trip retains a complete synthetic EPUB, reader annotation/stroke,
  writer stroke, original identity and pending history without modifying the active owner.
  Additional checks cover failed output, unsupported-schema rejection/source preservation,
  inspection through a new service instance, incomplete assets, physical absence of old
  secret bytes in the recovered database, cancellation/queued-writer ordering, and native
  Settings export-result cancellation plus Activity recreation during export.
- Native result-bridge tests supply app-owned file URIs; they do not by themselves prove
  a particular third-party document provider or the system picker UI.
- Ten existing native Settings/history regression tests pass in
  `/home/jtd/.cache/alexandria-backup-settings-native.log`. An initial broader run tried
  the existing Compose-accessibility reader/writer navigation case; the Mini's firmware
  owns the UiAutomation singleton, so that case failed to connect and instrumentation
  failed on disconnect at teardown. The native rerun explicitly excludes only that case;
  it is not a full eleven-test pass. Firmware accessibility services remain untouched.
- Logs: `/home/jtd/.cache/alexandria-backup-build.log`,
  `alexandria-backup-device.log` (initial failure), and
  `alexandria-backup-device-fixed.log` (all four pass).
- In-place qualification APK, same signing certificate:
  `5706dddbe4f40d8e00508c569d1f5d5f81030ae50823085ed22c2cadbeb1ee68`;
  test APK `2d7d2fa18f3a45f021d6a0ed9d19a1ae00f66751ed03988b64f82e13b298901c`.

The actual system Downloads picker was also exercised with the interactive Mini library:
Export → Save, then Import → select that same archive. Both completed through the native
Settings page, reporting 27 writer strokes, 50 queued changes and 1/1 books with complete
bytes. The provider appended `.zip`; import correctly uses contents rather than suffix.
The 50,852-byte archive remains at
`/sdcard/Download/Alexandria-1789438953986.alexandria-backup.zip`, with an owner-readable-only
off-device copy at
`/home/jtd/Backups/AragoniteAlexandria/Viwoods-Mini-2026-09-14.alexandria-backup.zip`.
Both files hash to `cefa0226cece251e4aa50b703e6a941ec4580dec12c4cc11cf40ec92f33f2ca1`;
host ZIP checks pass. Private library contents are not committed to GitHub.
Screenshots are `/home/jtd/.cache/alexandria-backup-{data,picker,exported,open,imported}.png`.
This qualifies this system provider, not arbitrary cloud providers. The original ForestNote
main file still hashes to `9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`;
Private DNS remains at its unchanged default opportunistic setting.

## Not complete / next

This is **export plus verified read-only recovery import**, not a writable restore.
The UI explicitly calls that out. Next: a deliberate archive-selection/inspection flow
that connects imported copies to D21's separate fresh-replica/enrollment path while
preserving both the current library and historical unsynced work. Offline content
recovery, safe reconciliation of edits absent from the server, OG `.forestnote-backup`
migration and schema-version upgrades remain separate work. No automatic history
restamping or old-identity activation is permitted. Larger real-book/low-space,
process-kill/power-loss, multiple retained-copy browsing and external-provider tests
remain open. No new physical ghosting claim is made from instrumentation/screenshots.
