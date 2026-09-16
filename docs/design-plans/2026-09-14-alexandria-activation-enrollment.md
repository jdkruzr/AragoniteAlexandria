# D78 — Imported recovery through real enrollment and server pull

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
following [D77 explicit activation](2026-09-14-alexandria-imported-backup-activation.md).
This qualifies the existing D21 policy; it does not add historical-content merging.

## Qualification sequence

`activation-run.mjs` reuses the narrow disposable HTTPS Server harness. Four separate
instrumentation processes share one isolated `act-net-tls_TIMESTAMP` workspace:

1. Create a local library, a synthetic writer stroke and a valid small EPUB. Use the
   actual Setup → Sync Settings controls to enroll, explicitly save enabled consent,
   and let the existing foreground worker transfer rows and original book bytes.
   Disable sync, add a distinguishable stranded offline stroke, export and import
   a verified backup. Neither the interactive workspace nor its backups are activated.
2. Reopen the original isolated owner with sync disabled. Review the imported copy,
   acknowledge the empty-replacement warning, explicitly prepare and then select.
   Check distinct library/actor identity, no target or queued history, no old strokes
   or books, and preserved current/imported archives containing both original strokes.
3. Restart the disposable Server while retaining its database; reopen the selected
   fresh replica in another app process. Enroll through the real Settings form, check
   distinct credentials, explicitly save consent, and pull the shared writer stroke
   and byte-verified EPUB. The stranded edit must remain absent. Compare every server
   operation to the seed phase to catch accidental history replay or reauthoring.
4. Reopen again with persisted identity, token and consent; verify ink and the prepared
   book's full digest. Add one new stroke and require exactly one additional server
   operation authored by the fresh replica. Recheck all preserved archive hashes, then
   disable this disposable replica's sync.

The test uses real encrypted preferences, Android default DNS/TLS/network callbacks,
the same storage owner/recovery coordinator and native Views. It does not inject transport,
route availability or enrollment results and does not acquire UiAutomation. The proxy's
activation-only allowance is 500 operations (the normal client limit); its 64 KiB body
bound and device-token-only routes remain enforced. Existing modes retain their two-op
allowance. Asset routes remain explicitly enabled only for asset tests and this mode.

Archives from successful preparation remain for inspection; the harness never deletes
historical data. Only the disposable fixture/tunnel processes are torn down. A tiny EPUB
proves complete bytes, not multi-chunk resumability or large-book performance. D75 retains
the separate lost-enrollment-response and revocation coverage. This is not a physical
ghosting, power-loss, interrupted-write or historical-content merge test.

## Verified evidence

- Qualification and instrumentation APK builds succeed. Existing app/format JVM test
  tasks pass; host harness tests are **13/13**, including normal-batch limits without
  relaxing authority/body bounds. Logs in `/home/jtd/.cache/`:
  `alexandria-activation-network-build.log`, `alexandria-activation-network-node.log`.
- All four phases pass on the Mini in `/tmp/forestread-https-mQGEMN/report.json`:
  PIDs 14294, 14515, 14664 and 14826. Server operations remain exactly four through
  seed, preparation and fresh-replica pull, then become five only after the explicit
  new stroke. The stranded stroke never reaches the server or fresh library. Both
  replica bindings persist across server restart; their identities/token hashes differ.
  All 29 recorded source hashes were rechecked with zero mismatches. The EPUB is uploaded,
  downloaded and byte-verified; all three preserved copies retain their hashes and both
  historical strokes. This run supersedes the failed attempts described below.
- The certificate-matched instrumentation APK was installed in place on the Mini:
  SHA-256 `73b7eeb0ec554280c53c4ab8a75db1e55b6dcd03fb359c90fa2809c3be80c05a`.
  The application APK is unchanged from D77:
  `6f6de362324ac9bb3363938a0b6e29f60b0d936de384b86ae69d9c3c74b5f252`.
- First native attempt `/tmp/forestread-https-KcBXof/report.json` **failed at DNS
  preflight**, before any test workspace creation, enrollment or recovery. The Mini
  could not resolve `region-purchasing-retired-villages.trycloudflare.com`. A read-only
  lookup against router `192.168.8.1` returned NXDOMAIN while `1.1.1.1` returned its
  Cloudflare addresses. The fixture and tunnel stopped normally.
- The user granted standing permission to temporarily switch the Mini's DNS for these
  tests. The successful run used Cloudflare Private DNS (`one.one.one.one`). Afterward,
  both mode/specifier keys were restored to their exact prior absent state and verified;
  the opportunistic default was unchanged. The runner itself never alters network
  settings. No trust, firmware-service or live Server changes were made.
- The intervening `/tmp/forestread-https-SWhr3K/report.json` caught a test-fixture error:
  human-readable stroke IDs were rejected by the real ULID contract. Its native seed
  completed but the server-state assertion failed; this is not counted as a pass.
  The corrected fixture uses the normal ULID generator and records stable IDs across
  phases. Host assertions now require every expected operation and stroke, even if
  SQLite produces an empty result. No application-code correction was necessary.
- Original ForestNote main-file SHA-256 remains
  `9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`.

Repeat with a new run using the command below. Preserve and restore the Mini's exact
network settings around any authorized temporary DNS change. The interactive setup page
was restored; its library was never selected away from or enrolled. Test archives remain.

```
node docs/test-plans/forestread-device/activation-run.mjs \
  --ssh u0_a151@192.168.8.198 --ub-repo /home/jtd/ultrabridge
```

This qualification remains evidence for the existing recovery path, but the user superseded
that product direction on 2026-09-16. Next follow [simple whole-database restore](2026-09-16-alexandria-simple-backup-restore.md),
not the now-superseded recovered-copy proposal. Replacement semantics are not implemented yet.
