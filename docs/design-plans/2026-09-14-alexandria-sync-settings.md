# D71 — Explicit device connection and shared sync scheduling

Return hook: [D68 Settings inventory](2026-09-14-alexandria-settings-inventory.md) and
[the larger integration review](2026-09-12-forestread-progress-review.md).
Follows [D70 renderer recovery](2026-09-14-alexandria-renderer-recovery.md).

## User controls

Settings → Sync now includes HTTPS server base URL, server username, a transient password,
**Connect Device**, **Enable Sync**, a periodic check interval and **Save Sync Settings**.
There is still one author; username is that author's server login, not a sharing role.

Connecting explicitly invokes the existing enrollment coordinator. It does not enable
sync or adopt legacy server data. The first attempt durably fixes target and token under
the existing private-receipt contract; errors/retries reuse them. Bound URL/username are
read-only in the form. An explicit notice explains this before use. Common mistaken
`/sync/v1` and enrollment endpoint URLs are rejected before private binding.
TLS remains mandatory; redirects, untrusted certificates and Basic-auth data fallback
remain forbidden. The server password is cleared when submitted or leaving the form,
excluded from view saved state/autofill, and never saved in library or private preferences.

Enabling sync requires durable confirmed enrollment and a separate Save. An unchecked
box is only a draft until Save too. Disabling then pauses the runtime before attempting
the durable write. Local ink, outbox rows and downloaded books are never deleted.
Private-store uncertainty stops the runtime and reports an error rather than applying
permissive defaults. An uncertain disk write requires restart/verification; the UI cannot
claim the previous enabled preference was successfully changed when it was not.

## Visual grouping follow-up

The Sync page separates **Device Connection**, **Automatic Sync**, **Status And Recovery**,
and **Planned Sync Features**. A shared presentation-only `SettingsSection` provides rounded
group borders, bold accessible headings, strong dividers, inset controls and a named
inter-section spacing value. Each form's submit control ends its own group; status/retry
and recovery live together, away from enrollment. Layout remains single-column at 330dp.
No enrollment, consent, scheduling, draft or password-retention behavior changes.
The follow-up passes all 503 app JVM tests and seven Settings device tests, including
group membership, accessible headings, spacing and 330dp control containment. Evidence:
`/home/jtd/.cache/alexandria-fork-ZsLEgL/sync-groups-native.log`. The interactive library
is byte-identical before and after (`before-sync-groups.db`, `after-sync-groups.db`).

The next visual preview gives shared native action buttons a very light `#F2F2F2`
fill, using `eink_ui_button_fill`. Section panels and inputs remain white; pressed,
focused and selected actions retain black. Disabled ordinary buttons remain white.
This is awaiting the user's physical-panel verdict before matching the Compose and
reader-web button styles; it is not an app-wide rollout claim.
All 503 app JVM tests and 11 native Settings/Writer tests pass, including exact
button/panel/input colors and disabled/pressed/selected states. Device evidence:
`/home/jtd/.cache/alexandria-fork-ZsLEgL/button-fill-native.log`; the interactive
library retains the same hash after the preview install and tests.

### Section-transition refresh follow-up

The user reported Sync-entry ghosting and a lighter apparent button shade than Settings
entry. Both pages use the same `#F2F2F2` resource, but only the Activity-entry path was
requesting Boox's display-wide GC refresh. Section navigation now invalidates any old
pending destination request and schedules the same after-draw cleanup for its new frame.
Sync waits for the initial private-state load to populate its controls (or fail visibly),
without waiting for an already-running enrollment. Initial readiness is signaled once;
ordinary status updates and subsequent saves do not repeatedly refresh the panel.
Closed/stale forms cannot refresh a later section. Pause, focus loss and destruction
retain the existing eligibility/cancellation guards. The gray value is unchanged.

The follow-up passes 503 app JVM tests and 12 native tests, including one refresh per
section, rapid navigation coalescing, delayed/failed initial load and closed-form
suppression. `sync-section-refresh-native.log` records the device pass. The interactive
library retains the same hash. Physical ghosting/shade consistency awaits user feedback.
Final device screenshots `section-refresh-home.png` and `section-refresh-sync.png`
both contain button-interior RGBA `(242,242,242,255)` (Home's Sync and Sync's Connect
Device respectively). This confirms identical rendered fill, not physical-panel shade.

## Same-owner lifetime

`NotebookStore` owns one Settings controller alongside its existing mixed coordinator.
Views only observe state and submit explicit commands. Closing/rotating a view does not
cancel an accepted enrollment or replay it; closing the owner cancels and joins the
controller before mixed sync and SQLite shutdown. Private work and transport are off-main.

The policy is a strict, durable private record scoped to library and replica: enabled
defaults false, periodic checks default 15 minutes, valid range 0–1440. It is not part of
SQLite, a backup, synced settings, or OG ForestNote's Basic-auth settings. Startup of the
selected owner restores only this device's saved consent; it never enrolls automatically.
Importing/copying a database does not transfer that consent or private ownership.

Enabled work uses the existing `ForegroundSyncDriver`, row/asset scheduler, command queue
and database executor. An independent consent gate prevents foreground/network transitions
from restarting disabled sync. Android default-route callbacks provide online/offline hints;
stale callbacks after stop are ignored. Reachability, authentication and schema admission
are still determined by transport, not the route hint. No Android security settings change.

Saved edits already wake the worker. Periodic checks add a bounded metadata wake for
other-device changes, not another sync engine. Zero disables that timer. Sync remains
foreground-only; timer hints while paused cannot cause network work. The old Sync On Close
preference remains explicitly planned pending a shared interpretation. Transfer policy,
history/reconciliation and whole-library backup remain the next Settings sections.

## Verification

503 app JVM tests pass, including read-only initial inspection, separate connect/enable,
restart restoration, response-loss retry with stable token, wrong-target refusal, private
save failure, corrupt/missing private records and consent gating through lifecycle/network
wakes. The seven-device-test Settings batch passes on Go 10.3 II, including a 330dp form,
draft restoration, password exclusion, rotation during pending connection, one request,
and separate durable Enable/Save. The form test injects enrollment/apply results; it is
not claimed as a form-to-server HTTPS test.

The existing real-device foreground HTTPS harness separately passes all four phases
against a new disposable UB fixture: foreground source, receiving replica, reopen and
revoked-token refusal. It uses real row/asset transfer and the native enrollment transport,
not the new Settings form or Android route callback. Report:
`/tmp/forestread-https-z1te1t/report.json` (before final UI/validation polish).
The final installed artifact passes the four HTTPS phases again in
`/tmp/forestread-https-JR51pz/report.json`, with matching source hashes and no ADB
reverse mappings left behind. `sync-settings-native-final.log` passes all seven
Settings tests on that artifact. APK SHA-256:
`c1d9ed14b533790bf46574719c7cbab4bbfbce8f7c8c5368b7eae9a08dc1e43d`.

Interactive-library before/after SHA-256:
`32562a67f437ff79940b20e39ac7b295c273aed4076677634e07e8b336be6924`.
Evidence directory: `/home/jtd/.cache/alexandria-fork-ZsLEgL/`.
No live-server enrollment, adoption, production activation, uninstall or data clear.

## Next

[D72](2026-09-14-alexandria-book-transfers.md) now exposes the existing transfer policy,
per-book offline availability/progress and explicit retry. Sync history/reconciliation UI is next.
Full Settings-to-disposable-server enrollment (including actual route changes), Viwoods
qualification and backed-up live-server activation remain explicit integration gates.

## Settings transition cleanup follow-up

The light native button fill remains `#F2F2F2`; panels and inputs remain white.
The user still reported ghosting, including Sync back to Settings, after section-ready
refreshes were added. Both directions were requesting display-wide GC, but the shared
`AfterDrawRefresh` helper's `OnDrawListener` plus `View.post` was not a hardware-render
submission barrier. Hardware windows now wait for `registerFrameCommitCallback`, then
the following animation frame boundary before calling the existing UI-only refresh.
Software windows retain an after-draw fallback. Cancellation covers queued commit and
animation callbacks; no additional pen surface, bitmap push or repeated flash is added.

503 JVM tests and all 13 Settings native tests pass on the Go. The new hardware test
checks submission ordering and cancellation after submission; existing tests cover one
request per destination, Sync initial-load readiness, rapid navigation and reader/writer
returns. Evidence: `committed-refresh-native.log` in the evidence directory above.
Both real-renderer recovery tests also pass (`committed-refresh-recovery.log`).
These checks prove callback ordering, not physical-panel cleanliness. User confirmation
of Settings-to-Sync and Sync-to-Settings ghosting remains the visual acceptance gate;
app-wide Compose/Web button shading has not been rolled out yet.

The user subsequently confirmed this was much better and requested the pattern across
app transitions. The Writer's older UI refresh implementation and Reader WebView refresh
path now use the same committed-frame barrier. Pages waits for its initial data; pause,
focus loss and returning to ink cancel obsolete UI refreshes. See the reusable contract
in [e-ink transitions](../development/eink-transitions.md). The installed follow-up passes
503 JVM tests and 14 device tests across Settings/Writer transitions, Reader annotation
Finish/Cancel, recognition-only updates, renderer recovery and Writer-to-Library return.
Evidence: `transition-pattern-native.log`, `transition-pattern-reader.log` and
`transition-pattern-library-return.log` in the same evidence directory.
