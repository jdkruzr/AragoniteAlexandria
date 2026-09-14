# D69 — Aragonite Alexandria repository and Android identity

Return hook: [larger integration review, item 3](2026-09-12-forestread-progress-review.md).
Follows [D68 Settings inventory](2026-09-14-alexandria-settings-inventory.md).

## Fork boundary

The user authorized a hard fork at `~/AragoniteAlexandria`, base package
`com.aragonite.alexandria`, with a private GitHub repository and placeholder README.
The fork retains ForestNote's complete ancestor history and Apache-2.0 license from
`32a0ab3`. The original checkout and remote are untouched. The local
`forestnote-upstream` remote is fetch-only (push URL `DISABLED`). New work goes to
`jdkruzr/AragoniteAlexandria`, branch `main`; old release tags are not republished.
The original README remains available in the inherited history.
Inherited `CLAUDE.md` files are kept locally but removed from the fork's tracked tree;
the existing ignore rules also exclude `AGENTS.md` and machine-local SDK settings.

| Boundary | Alexandria |
|---|---|
| Root project / checkout | `AragoniteAlexandria` |
| Base Android application ID | `com.aragonite.alexandria` |
| Isolated integration application | `com.aragonite.alexandria.qualification` |
| Instrumentation application | `com.aragonite.alexandria.qualification.test` |
| Standalone reader prototype | `com.aragonite.alexandria.readerlab` |
| Kotlin / generated SQLDelight namespaces | `com.aragonite.alexandria.*` |
| Initial base version | `0.1.0-dev`, code `1` |
| Normal external library | `/sdcard/AragoniteAlexandria/default.forestnote` |
| Integration library | New package-private database, no all-files permission |
| Native notebook links | `alexandria://notebook/{id}/page/{id}` |
| Shared diagnostic filenames | `alexandria.log`, `alexandria_crash.txt` |

Namespace/package directories, imports, Gradle includes, manifests, qualification
package gates, instrumentation targets, XML class references, and executable test
harness source paths move together. Historical design/test reports are intentionally
not rewritten to pretend their old package names and evidence came from Alexandria.
Internal `ForestNoteRegistry`, `.forestnote` and `.forestnote-backup` names, Rhizome
table/column names, client/server OCR separation, HTTP routes, and CalDAV extension
property names remain protocol/format compatibility boundaries, not Android branding.
The notebook SQL source is byte-identical across the fork. New native links use the
new scheme; the fork does not register for or steal OG `forestnote://` links. Legacy
link import/resolution is a future explicit migration task.

## Storage, signing and release safety

No automatic copy, clone, migration, credential inheritance or device-site adoption
from the old app is performed. Android gives the new IDs separate private databases,
preferences, caches and keystore namespaces. The external resolver uses only the new
directory, including its private-to-external fallback path. It never selects OG's
`/sdcard/ForestNote`. Old qualification notebooks and annotations remain in the old
qualification app; the Alexandria integration app starts with its own isolated library.

This remains an integration checkpoint, not production activation. The ordinary
writer-only entrypoint is still disabled in the qualification manifest; the mixed
library still uses its explicit owner/factory gates. Base/debug builds compile for
regression coverage but are not offered as the finished integrated product.

The inherited release workflow is retained as `release.yml.disabled`, with corrected
checkout/artifact paths. No tag-triggered release is active and no release secrets are
copied. The new read-only CI builds/tests qualification APKs on `main`, PRs or manual
dispatch, with the existing pinned Rhizome and Viwoods source dependencies. CI debug
keys are not a promise of certificate-compatible tablet upgrades: permanent release
signing and production activation need their own checkpoint. Developer builds use the
current local debug signer; no existing installed app is uninstalled or replaced.

## Verification

Evidence: `/home/jtd/.cache/alexandria-fork-ZsLEgL/`.
Normal and qualification builds pass, alongside **922 JVM tests** (498 app, 301 format,
121 ink, 2 sync), **23 browser tests**, and **12 device-harness tests**. The existing
registry/schema tests continue passing after the namespace move. The all-Downloads
headless report `/tmp/forestread-stage-2-o4rTD8/report.json` passes **191 standalone
Kotlin tests, zero skips**, the Go race/parity/HTTP suites, and **61 shared-library
scenarios** with three crash-matrix repetitions and all eight real books. The new
namespace therefore interoperates with the unchanged UltraBridge implementation.
New tests pin the external directory, rejection of OG native links, qualification
package/private path/permission boundaries, launcher name and disabled normal editor.

The fresh Go install triggers Play Protect's old-target warning (target API 30, unchanged
from ForestNote). The user was asked to approve only this install on-device; Play Protect
was not disabled and the target SDK was not silently raised as part of a rename.
After the user's on-device approval, both new APKs installed successfully alongside
the existing ForestNote packages. **62/62 device tests pass in 101.903 seconds**
(`native.log`), including the new identity gates, Reader/Writer navigation, Settings,
annotation persistence, export, pen controls and native-ink surface checks.
Fresh interactive setup created its own local-only library; `setup.png` and `library.png`
were visually inspected. No books or ink were silently imported from the old package.
The original qualification database is byte-identical before/after this checkpoint;
the production ForestNote database retains SHA-256
`23c9904722e978eaac813ebef53f3a65f7e59785a53b73c9c7d4fa45a63bc691`.
The initial fork is pushed as `9e4a94a`. Its first CI run correctly rejected a stale
Rhizome checkout copied from the inherited release workflow. `17b3fc1` fixes the workflow
to read `gradle/rhizome-integration-revision.txt` directly, removing the duplicate pin.
The corrected run `34877902163` passed.
Qualification APK SHA-256:
`acf9e86c103c1e401404b67ca7f55b8a113f3cfe909639cb4035d138ce98c912`;
test APK SHA-256:
`2eef2138a89bea81a5e5537253a687bb55d664d50ea3d55c9cc124a2a0cd351e`.

### Writer Paper Visibility Follow-Up

The first user-created ruled notebook exposed a screen-composition gap: the canonical
page bitmap was white, but the screenshot canvas was entirely black. The Boox input
SurfaceView could register a transparent window region while DrawView was hidden for
loading; merely revealing/invalidation did not refresh that region. The common editor
reveal path now requests transparent-region recomputation after making DrawView visible.
No page, geometry, ink-backend ownership or storage changes were needed.

The real-device creation test now checks both the canonical bitmap and actual screenshot
paper pixels, plus visible ruled lines after keyboard-driven creation and recreation.
It failed before the fix (0/3,087 sampled screen pixels were light), then passed after it.
All nine Writer host/toolbar/text-menu device tests pass (`paper-after.log`, 34.577 seconds),
and the app JVM suite passes. The user's interactive database was byte-identical across
the isolated tests. Updated installed qualification APK SHA-256:
`fb7937c31d448d69b137901f1f77fd49a6d5edeea8efa6f37205a06a1d2ccaf4`.
The user's existing Test Note was reopened and `paper-fixed.png` visually confirms
white paper and ruled lines in the actual device framebuffer.

### Same-Day Library And Icon Follow-Ups

- Writer → Library return now requests one full refresh after the destination has drawn
  and regained window focus. The old show-only posted refresh missed this resume path.
  Requests coalesce and cancel on focus loss, pause, close, or destruction, so an outgoing
  host cannot refresh over its replacement. The device test checks exactly one Library
  refresh after leaving a ruled notebook; the user confirmed that this cleared the ghosting.
- The Notebooks field now says **Search…**, with **All Content / Text / Handwriting**
  in a compact adjacent popup. Scope stays in the current folder; cards/view selection
  remain unchanged. All includes names plus typed and recognized content; the specific
  modes filter by typed text boxes or client/server handwriting recognition respectively.
  Sources respect notebook/page/text/recognition tombstones. Queries run on NotebookStore's
  executor, return deduplicated IDs, debounce input and reject stale folder/query callbacks.
  Query-only SQL additions do not change schema or wire format. Book full-text indexing
  remains separate; the Books field still searches titles. Labels are string resources.
- The launcher now uses a symmetric columned library with a horizontal fountain pen above
  the roof, per user revision. `android-icon/alexandria-icon.svg` matches the live vector;
  transparent cutouts support themed icons. No raster launcher assets or README rewrite.
  The native test checks alpha, readable foreground, facade symmetry and the adaptive
  circular safe area. The earlier diagonal draft was replaced, not retained as the app icon.

Evidence in the same cache directory: `exit-refresh-test.log`, `shelf-search-device.log`,
`followup-device-final.log` (12 functional tests pass; then-current diagonal icon failed
its mask test), and `revised-icon-device.log` (revised horizontal icon passes). Both app
and format JVM suites pass, including two new content-search repository tests. The real
search UI test covers source selection, stale-query replacement and a 330dp-wide host.
`before-exit-refresh.db` and `after-followups.db` are byte-identical, including the user's
new handwriting. `library-search-final.png` records the installed shelf; the SVG preview
and native alpha rendering are saved alongside it.

### Settings Entry Refresh Follow-Up

Settings previously had no destination refresh. It now refreshes once after its own frame
is submitted and it has foreground/window focus, regardless of whether Library, Reader,
or Writer opened it. Settings uses only the backend UI-refresh operation, never an input
surface or a new storage owner. Library and Settings share `AfterDrawRefresh`, which
coalesces requests and cancels on lost ownership, pause, close, destruction or detachment.
The regression tests exercise all three entry routes, ordinary redraw without repeated
flashes, coalescing, cancellation and detach. The user physically confirmed Settings
ghosting is gone, as well as the earlier Writer-to-Library ghosting.

The long combined device batch completed its Settings checks, then Chromium terminated
the app after an unhandled renderer-process kill during memory pressure (its diagnostic
names OOM/update); this was not a Java refresh exception. Evidence is retained in
`settings-refresh-renderer-exit.log`. Separate-process reruns avoid the accumulated batch
state; their results are in `settings-refresh-settings.log`, `settings-refresh-writer.log`,
and `settings-refresh-search.log`: **6 Settings + 6 Writer + 1 search tests pass**.
The app JVM suite and qualification builds pass. The user's interactive library is
byte-identical before/after these tests. Installed qualification APK SHA-256:
`03aa171cdc28282825897f2b6ddb2b86894ff68704054626f47605cb96e5b76d`.

Renderer-process-loss recovery is implemented in
[D70](2026-09-14-alexandria-renderer-recovery.md), with native retry and real renderer
kill/crash qualification rather than app termination.

## Continue

Resume the D68 Settings checklist in this repository: same-owner enrollment UI,
transfer/history, model management and whole mixed-library backup/import. Keep the
single-author policy and no-pancakes geometry intact. Viwoods qualification and
backed-up server activation are still separate gates. UltraBridge/server rebranding
is not part of this Android repository operation.
