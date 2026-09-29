# BOOX EinkWise API probe — 2026-09-21

Target: Tab Ultra C Pro, Android 13, serial 869274f1, qualification package.
No production display policy changed. No library writes were part of this probe.

## Observed firmware behavior

The panel selected Customize / Speed / Vivid / Original, High Contrast off,
anti-flicker 10. An ordinary instrumented app process (no root or adopted shell
permissions; the existing hidden-API bypass was enabled) could read its own
configuration through `android.onyx.optimization.EInkHelper.getAppConfigFromService`.

The original saved refresh configuration was:

```json
{"animationDuration":50,"antiFlicker":10,"enable":true,"gcInterval":20,"refreshModeIndex":"refresh_mode_3","supportRegal":false,"turbo":0,"updateMode":0,"useGCForNewSurface":false}
```

The effective `getAppScopeRefreshMode()` was **2**, mapped by the SDK to **FAST**.
Saved `updateMode` and the effective mode are therefore not interchangeable.

`EpdController.setAppScopeRefreshMode(REGAL)` changed saved `updateMode` to 3,
but effective readback remained 2 / FAST after 500 ms. FAST likewise read back
as FAST. This does NOT demonstrate an optical Regal transition. The newer
`refreshModeIndex` policy is a candidate explanation, not yet a proven cause.

Restoring the effective integer 2 changed saved `updateMode` to 2 rather than
the original 0. Calling the raw setter with 0 did not restore that saved field.
Restoration instead used a one-element list containing this package's complete
original configuration JSON, passed to `applyAppConfigToService(List, Bundle)`
with `args_operation_flag=0`, matching the decompiled EACManagerV3 path.
**This call caused the firmware to kill the app:** ActivityManager logged
`killAppForConfigChange`. Instrumentation reported "Process crashed" rather than
completing its post-call assertion; no Java drawing exception was implicated.

After relaunch, a separate read-only probe passed. A host-side comparison of
parsed JSON confirmed the ENTIRE returned app configuration matched the first
snapshot exactly, including `updateMode=0`. Effective mode remained FAST. The
app was relaunched afterward. No global configuration setters were called.

Also present on this firmware: get/setAntiFlicker, get/setScrollingRefreshMode,
getRefreshConfig(Context), and getSFDebounceEACRefreshConfig. These were enumerated,
not exercised. Availability does not establish scope, permissions, or semantics.

## Safe retained diagnostic

`BooxRefreshProbeTest.inspectCurrentFirmwareConfiguration` is read-only and
requires `-e booxEinkProbe true`; regular test runs skip it. Experimental setters
were removed from the retained test, since restoration itself can kill the app.
Instrumentation still restarts the target process; never run it during handwriting.
Relaunch SetupQualificationActivity immediately after it finishes to avoid leaving
the panel on the launcher (the earlier test-exit ghosting case).

## Follow-up

Before adding any production mode selector, trace the modern refreshModeIndex
mapping and configuration operation flags. Use before/after snapshots around
one controlled firmware UI change, restore the original configuration, and
evaluate optical quality with the user. Do not infer visible refresh quality
from framebuffer screenshots or successful SDK return values. Do not use the
full configuration apply path for page-turn or pen-down mode switching.

Evidence this session: `/tmp/alexandria-eink-probe-{run,restore,confirm,restore-config,final}.log`.
Local RE sources: `~/booxreverse/decompiled/com.onyx/sources/com/onyx/android/sdk/`
(`device/SDMDevice.java`, `device/eac/p054v3/EACManagerV3.java`,
`api/device/eac/EACReflectUtils.java`); SDK 1.3.5 exposes the app-scoped methods.
