# D70 — Renderer-loss recovery

Return hook: [D69 fork checkpoint](2026-09-14-alexandria-repository-identity.md), then
[D68 same-owner Settings enrollment](2026-09-14-alexandria-settings-inventory.md).

## Boundary

The Go's Chromium renderer was killed during a long instrumentation batch. Android's
default unhandled-renderer behavior then killed Alexandria's app process. This is a
renderer failure boundary, not a database migration or a new sync owner.

Every shared Reader host now handles its own `onRenderProcessGone` callback. It cancels
browser RPC consumption immediately, abandons the current incomplete gesture, releases
native input, removes and destroys the unusable WebView, and asynchronously joins bridge
work before releasing derived book leases. Disposal is idempotent. Completed stroke
commands and the active annotation queue remain owned by the existing `NotebookStore`.
Queued browser commands are discarded, never automatically replayed. An already-accepted
durable operation can finish; retry reads the resulting authoritative state.

An opaque native recovery panel explains the boundary and provides **Reopen Reader**.
Retry joins cleanup, creates a fresh host and a fresh device ink backend (Boox helpers
are bound to the old input SurfaceView), and reuses the same library access owner. A
retained annotation session resumes through the existing startup protocol. Without an
active edit, the Reader returns to Library; restoration of an unsaved reading position
is not promised. A stroke still under the pen can need redrawing.

Recovery refreshes only its own submitted foreground frame, using `AfterDrawRefresh`.
A covered or paused Reader must not paint over Library, Writer or Settings. When a
hidden renderer dies, Library stays usable; opening a book reveals recovery. Title
updates and book navigation cannot address the dead WebView. Explicit retry is
single-flight and can be tried again after replacement construction fails.

## Verification

`RendererRecoveryQualificationTest` runs against disposable isolated stores on the
Go 10.3 II. It terminates a real renderer twice during an unfinished annotation and
also crashes a renderer with `chrome://crash` while native Library covers it. The app
survives; retry reattaches ink, preserves the exact edit queue and saved stroke IDs,
does not add or alter sync-outbox rows, and can finish the retained annotation.
The covered-host case verifies no refresh while paused/covered and usable Library
navigation into recovery. These tests do not prove physical digitizer preview fidelity
on every backend; a fresh Viwoods pass remains a separate gate.

Evidence: `/home/jtd/.cache/alexandria-fork-ZsLEgL/renderer-recovery-final.log`:
**2 device tests pass**, including two kills and one crash. The first fixture revision
timed out before reaching recovery because an empty annotation had no ink tile; the
final fixture contains an existing stroke. Qualification builds and **498 app JVM
tests** pass. `renderer-recovery-regressions.log` passes **7 ink-queue/Settings tests**;
`renderer-recovery-annotation.log` passes the full annotation edit/recreate/cancel/finish
regression. The interactive library is byte-identical before and after, SHA-256
`32562a67f437ff79940b20e39ac7b295c273aed4076677634e07e8b336be6924`.
OG ForestNote's `/sdcard/ForestNote/default.forestnote` retains its previous hash
`23c9904722e978eaac813ebef53f3a65f7e59785a53b73c9c7d4fa45a63bc691`.
Installed in-place qualification APK SHA-256:
`260fe7395b8664bdc70cadbd4de6fd2f2fdc61f71c597ab95ce98bf755d9ee4c`.

## Continue

Same-owner sync enrollment and scheduling in Settings, followed by transfer/history,
mixed-library backup/import and model management. Opening Settings must remain read-only;
network enrollment and enabling sync require explicit controls. Production server
activation, identity adoption and the Viwoods pass remain separate gates.
