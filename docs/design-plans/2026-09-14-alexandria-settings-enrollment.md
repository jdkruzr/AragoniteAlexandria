# D75 — Settings-form enrollment qualification

Return hook: [larger integration review](2026-09-12-forestread-progress-review.md),
following [D74 sync history/checks](2026-09-14-alexandria-sync-history.md).

## Test boundary

`settings-run.mjs` extends the existing disposable HTTPS harness with three native
Settings-form phases. It accepts ADB or Viwoods SSH/8022; SSH is restricted to this
direct-network mode. It verifies both installed qualification APK hashes, builds a fresh
loopback-only UltraBridge `assetlab` database and exposes only the narrow authenticated
test proxy through a temporary Cloudflare tunnel. It never installs an app, changes DNS,
enrolls a production library or contacts the live Server. Temporary processes are closed
on success/failure and the local report retains evidence.

`SettingsEnrollmentQualificationTest` uses an isolated library, the real encrypted
private vault, the actual Settings page and Connect/Enable/Save controls, the production
enrollment transport and the existing same-owner foreground sync driver. Only the row
batch size is reduced to the fixture's existing two-operation limit. No enrollment result,
network hint or HTTP transport is mocked. Native View calls avoid Viwoods' firmware-owned
UiAutomation slot. The actual Settings Activity and default-network callback drive sync.

The three passing phases assert:

1. Bad-password rejection; enrollment committed but its success response lost; safe retry
   with the same site/token hash; Activity recreation; no sync from Connect alone or an
   unsaved Enable checkbox; explicit Save starts real row exchange; disabling preserves
   a new offline edit and re-enabling drains it.
2. Server restart and new Android process retain the enrollment/consent/identity, without
   another enrollment call; another saved edit reaches the same Server.
3. Server revocation blocks ordinary exchange and explicit retry, retaining pending edits;
   the test then disables sync for its disposable library.

The run is metadata-only, not another book-byte transfer qualification. It proves initial
default-route availability with the tested DNS configuration, not Wi-Fi loss/reconnect, Doze, TLS refusal
(separately tested by the prior harness), or physical ghosting. Approval passwords never
enter saved UI state or the library settings; diagnostic logs redact temporary authority.
The harness's server-side assertions verify enrollment identities, response-loss behavior,
bounded successful row requests and revoked-token refusal.

## Current evidence

The new test compiles and the 12 existing host/proxy/runner tests pass, with additional
SSH argument validation. Product code is unchanged from D74. The first real run stopped
at its wrong-password expectation because the Mini could not resolve the new tunnel name;
no enrollment or row request reached the proxy. Report:
`/tmp/forestread-https-yiCJ6i/report.json` (failed, not a qualification pass).

Read-only diagnosis: the Mini's Wi-Fi resolver is `192.168.8.1`. Querying that resolver
for the test hostname returned NXDOMAIN with a negative-cache SOA TTL of 1728 seconds,
while `1.1.1.1` returned both Cloudflare A records. Device `ping` also reported unknown
host. A credential-free Android DNS preflight now runs before test-library creation,
and form failures report only the safe enrollment-result enum.

The user approved a temporary Private DNS adjustment. Before changing anything, both
`private_dns_mode` and `private_dns_specifier` were verified absent; the existing
`private_dns_default_mode=opportunistic` was left untouched. Setting the explicit mode
to `hostname` and provider to `one.one.one.one` produced validated Android Private DNS
addresses `1.0.0.1` and `1.1.1.1`. The test used the tablet's own Wi-Fi/default HTTPS
connections, not an ADB/SSH traffic carrier or custom trust policy. Thus this is a pass
with temporarily configured Cloudflare Private DNS, not a pass with the router resolver.

**All three phases passed** in `/tmp/forestread-https-eXJFz4/report.json`:

- Seed: rejected bad password, lost successful response, same-site/same-token retry,
  Activity recreation, separate Connect/Enable/Save, disabled-edit retention and re-enable.
- Reopen: disposable Server restart preserves its binding; a new Android process restores
  the same enrollment/consent and delivers another edit without re-enrolling.
- Revoked: normal exchange and explicit retry each receive a 401 at capability admission;
  pending history remains unchanged. The test disables sync for this revoked fixture.

The Server recorded two enrollment 204s for exactly the same site/token hash (one response
deliberately replaced by 503), six successful bounded row POSTs and two final 401 capability
responses. The sole enrolled identity is revoked. All 22 recorded source hashes match the
tested workspace. Product APK SHA-256 remains
`39ce10ec8ebdf457d7511af759a71bff9b3adcc3550bed4f0f5895f078acec5c`;
test APK SHA-256 is `bcc3b89178b3b5b5d529a7acbacb5fac271e02e1f8234259a99ce633a986d01c`.

An enclosing shell cleanup trap restored the exact original DNS state by removing the
two temporary keys. A separate read verified that only the unchanged default-mode key
remains. The disposable Server/tunnel stopped. No original app, interactive library,
production server or firmware service was altered; the original ForestNote main-file
checksum remains `9bba1adf3c726923f8d021abaa2e811710ef9210674b5dcb7f64aac0342dbf1c`.
Runner output and DNS restoration evidence are in
`/home/jtd/.cache/alexandria-viwoods-S2S9Um/enrollment-cloudflare-https.log` and
`enrollment-dns-restored.log`. This gate needed no product-code correction.

Run after the installed test APK matches the latest build:

```
node docs/test-plans/forestread-device/settings-run.mjs \
  --ssh u0_a151@192.168.8.198 --ub-repo /home/jtd/ultrabridge
```

After this gate, return to whole-library backup/restore. Live-server activation remains
a separate backed-up deployment, and no multi-user behavior is contemplated.
