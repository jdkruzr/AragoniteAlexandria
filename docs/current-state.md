# Alexandria client handoff

2026-12-31: [0.1.0-alpha.1](quick-start.md) is a local-library preview, version code 2. The notes module sets its own version. Release assembly is unsigned by default. Sign locally with the existing Alexandria key and verify with apksigner before publishing. The disabled workflow is historical. Never generate a replacement key for an update.

Fresh checks passed for 1,039 debug unit tests (notes, format, ink and sync), 177 reader browser tests and eight proxy tests. Browser checks now use the CSS background color and wait for repagination. The Android 16 emulator installed the signed APK, imported Moon.pdf, saved sticky ink and reopened a sample notebook after same-version reinstall. Screenshots use simulated input. Physical pen behavior, cross-version upgrade, backup recovery and cloud operation remain unverified for this build. Historical network examples use documentation addresses. The tablet SSH helper requires TABLET_IP, TABLET_USER and TABLET_PASS from the environment.

2026-10-13: Crystal-and-fountain-pen branding is wired into regular, round and
themed launcher icons. Source artwork, shared crystal master, prompts, archived
previous icon and reproducible export script are in `android-icon/`. The 60dp
adaptive foreground fits the 66dp safe circle, including the pen; legacy exports
have rounded-square/circular backgrounds. Release assembly passes, with APK
artwork and final inset verified. The local release APK is unsigned (no signing
environment configured). Lint reports 8 errors in files unchanged from HEAD and
504 warnings, with no icon findings. No version bump or device installation.

Context split: 2026-09-27 UTC. This is the entry point for a new client-rooted
Codex session; it replaces dependence on the long ForestNote conversation.

Forward checklist: [remaining steps](remaining-steps.md), with release order,
dependencies and explicitly paused/deferred work.

## Repository and checkpoint

- Root: `/home/jtd/AragoniteAlexandria`; branch `main`.
- Implementation HEAD at handoff: `3a6af19` (Zoom and Pan menu restyle).
- The formerly uncommitted PDF/stickies, corrected transcription, Fountain taper,
  menu scrolling and recognition work was committed and pushed on 2026-09-29
  (`a6725b7`..`a31b957`); see C1 in [remaining steps](remaining-steps.md).
  Still inspect `git status` before staging anything.
- The context migration commits only instructions, this handoff and the coordinated
  documentation-only Rhizome revision pin. It does not release that dirty code.
- Package base is `com.aragonite.alexandria`. Qualification uses a separate package
  and test APK; do not infer the installed package or signature from old commands.

## Production activation (C2b, 2026-10-05)

The production app **is now the integrated Alexandria app**. `LibraryActivityRead` is the
launcher (Library with Notebooks + Books, reader); `NotebookActivityNote` (writer) and
`SettingsActivity` borrow one process-wide owner, `LibraryController` via `LibraryHost`
(`recovery/`). There is no setup screen: first run asks where the library lives (All files
access → `/sdcard/AragoniteAlexandria`, or app storage), then creates it silently. Sync is
shared-mode only (enrollment + bearer token + combined hash) against UltraBridge built from
`integration/forestread` with `shared_library: true`; the legacy `SyncController`, legacy
Settings overlay and `.forestnote-backup` restore are deleted.

- The production library file is chosen from read-only probes (`ProductionLibraryResolver`):
  a never-synced writer library upgrades in place after a confirmation; a legacy-synced
  `default.forestnote` stays untouched and `alexandria.forestnote` is created beside it.
  Devices are expected to get Alexandria fresh and sync down (ForestNote is a separate
  package and stays as the safety net).
- `productionLab` (`com.aragonite.alexandria.productionlab`, `/sdcard/AragoniteAlexandriaLab`)
  rehearses production on real devices without touching the user's library.
- Qualification classes are thin subclasses of the production hosts (`QualificationHarness`
  via `AlexandriaHosts`); their names, isolated workspaces and setup screen are unchanged.
- Verified on the Musnap Ocean: fresh install, set-aside upgrade, and a notebook + book +
  highlight + EPUB round trip through a disposable shared-mode `assetlab`. Details and open
  items: C2b in [remaining steps](remaining-steps.md).
- UltraBridge side (sibling repo): branch `alexandria-naming-and-books` (Alexandria naming,
  read-only Books/annotations pages, book download), local only.

## Handoff, 2026-10-05 (late)

State at the end of the production-activation session. Check `git status` and `git log` first; this
lists what isn't obvious from them.

- **Pushed 2026-10-05:** `main` through `6ff4397`, then the `ireader-sdk` merge. core:ink now uses
  the sibling SDK `../ireader_ink_sdk_unofficial` (public at `jdkruzr/ireader_ink_sdk_unofficial`, tag
  `v0.1.0`, included build like the Viwoods SDK) instead of the in-repo `:core:ink-ireader-stubs`, and
  CI checks it out. Verified on the Ocean before the merge.
- **UltraBridge** (`/home/jtd/ultrabridge-alexandria`, branch `alexandria-naming-and-books`, local):
  - Alexandria naming in the UI;
  - read-only Books and annotation pages plus a book download;
  - the internal Go identifier rename deferred, with a TODO.

  Not pushed or deployed. The production server cutover is the user's step: final legacy sync, back
  up the server, set `shared_library: true`, then install Alexandria on each device and connect.
- **Next, in order:**
  0. C2c global search, tags & stars and the Annotations index: **landed 2026-10-06** (P0–P8,
     verified on the Musnap Ocean). What's left is listed under C2c in [remaining steps](remaining-steps.md),
     with notes in the [design note](design-plans/2026-10-06-search-and-annotations.md).
  1. Remaining C2b follow-ups in [remaining steps](remaining-steps.md): fullscreen on every device; a real-server pass to confirm the
     sync timestamp survives a restart.
  2. Then C4 (final device pass) and the UltraBridge cutover runbook.
- **Device/testing tools:**
  - `productionLab` for production rehearsals;
  - a disposable shared-mode `assetlab` plus a trycloudflare tunnel for sync tests (start it with
    stdin held open; stop it by PID, never `pkill -f`);
  - `restore-run.mjs` for the restore flow.

## Current plans, in reading order

1. [PDF/stickies/corrections](design-plans/2026-09-20-pdf-sticky-annotations.md):
   start with its 2026-09-29 status note; the rest is the dated log.
2. [Larger integration review](design-plans/2026-09-12-forestread-progress-review.md):
   historical log; its 2026-09-29 status note maps it onto the remaining steps.
3. [Device harness](test-plans/forestread-device/README.md) and
   [headless integration harness](test-plans/forestread-stage-2/README.md).
4. [iReader/Musnap Ocean firmware ink](research/ireader-ahw-2026-10.md) (2026-10-04):
   fourth live-ink backend, `IReaderInkBackend`, with the probe findings and device gotchas.
5. [Fountain taper](development/fountain-taper.md), [UI copy](development/ui-copy.md)
   and [EInkWise findings](research/boox-einkwise-2026-09.md) when touching those areas.

## Recorded verification, not rerun during this documentation split

*2026-09-29: fresh unit, browser, Stage 2 and Go 6 II runs against the committed
checkpoint are recorded under C1 in [remaining steps](remaining-steps.md).*

The PDF plan records 117 reader tests with real desktop HTTP enabled, an isolated
native backup/restore test, and real Tab Ultra C Pro -> Go 6 II -> Tab archive
transfer/reopen/corrected-transcription checks. Original PDF bytes and ink identity
survived; 5:3 raster geometry stayed proportional across both screens. Source user
content was preserved. Those archive checks do **not** prove tablet-to-tablet PDF
sync through the cloud-native Server. Human smoothness/ghosting observations and
injected-input screenshot checks must remain separately identified.

## Decisions to preserve

- Library (Notebooks/Books) is home. Reader Contents includes an Annotations tab
  with recognized/corrected text search and reading-order navigation.
- Shared UI styling, compact top controls, explicit selection chrome and menu
  scroll affordances apply to reader and writer. Dismiss an open menu before a
  drawing contact can create ink. Menus overlay, never push reading content down.
- Canonical page/background geometry travels with ink. Preserve image aspect
  ratio; cross-device letterboxing can be intentional, newly created local pages
  should fit their creation geometry.
- Endpoint recognition uses the shared durable app queue; inability to reach the
  selected endpoint queues work rather than silently switching to ML Kit.
- Ordinary enrollment merges local and remote content. Deliberate Restore is
  different: whole-library replacement after explicit destructive confirmation,
  with authoritative generation publication/adoption for later sync reconnection.
- PDFs are Books, with fixed-page sticky anchors. EPUB/MOBI stickies anchor to
  nearby words or documented fallbacks. Corrections remain separate from machine
  recognition. No scanned-book OCR, direct PDF-page ink, annotated export or
  proprietary DRM removal this cycle. Passwords are not synchronized.
- Keep fast native Boox Fountain preview; exact taper at pen-up is approved.

## Development and tests

The root Gradle build includes `../rhizome/client-kotlin` at the exact clean
revision in `gradle/rhizome-integration-revision.txt`, plus
`../vw_ink_sdk_unofficial`. Do not publish modified dependencies over an existing
Maven artifact or reset sibling work to make a build pass.

```sh
# From this repository; requires configured Android SDK/JDK and sibling checkouts.
./gradlew :app:notes:testDebugUnitTest :core:format:testDebugUnitTest
./gradlew -PreaderQualification=true -PreaderQualificationNetwork=true :app:notes:assembleQualification :app:notes:assembleQualificationAndroidTest

# Reader browser checks (from app/readerlab, with npm dependencies installed).
npm test
```

These are entry commands, not a claim of a new test pass. Use the Stage 2 runner
for Kotlin/Go parity and real HTTP fixtures; skipped environment-dependent tests
are not integration acceptance. The device README documents current IDs above
its historical ForestNote command examples. Select explicit device serials,
inspect signatures and use isolated qualification workspaces. Do not leave a
runner interrupting the user's manual testing. Rediscover connected devices;
old SSH addresses and wake/unlock state are not current facts.

## Next work and explicit pause

**User paused Alexandria/Rhizome cloud deployment/porting before this context split.**
Do not deploy, enroll tablets or advance that step without a new request. The
C1 (checkpoint and verification) was completed on 2026-09-29 and C2b production activation
landed 2026-10-05; see [remaining steps](remaining-steps.md) for what is open, or whatever task the
user chooses. Final small-device/cross-device release
acceptance belongs near the end, packaging/signing last, README/branding polish
after functional work; don't turn deferred features into surprise release blockers.

Cross-project ownership and legacy port sources live in the
[shared project map](../../AragoniteAlexandriaServer/docs/project-map.md).
Never assume the cloud Server contains the qualified SQLite UltraBridge adapter.

Suggested opening prompt: “Read AGENTS.md, docs/current-state.md and
docs/remaining-steps.md. Check `git status`, summarize where C2 stands, and leave
cloud deployment paused until I specify the next task.”
