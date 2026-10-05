# iReader / Musnap Ocean firmware ink (AHW): findings and backend decisions

Date: 2026-10-04. Device: Musnap Ocean (Byybuo `TAG-TAB-Executive`, MT8781, Android 14,
firmware `20260717-095215-3.1.10.188.0`, panel ED070KC4, 1264×1680 at 320 dpi), serial
`QOQC5H6HQ889WCTW`. The reverse-engineering corpus lives outside this repo in `~/ocean-re`
(`analysis/01-ink-api.md`; decompiled framework, services and the stock notebook
`com.zhangyue.iReader.Eink`, whose `HWNoteView` is the reference implementation).

The device **ships** with SELinux permissive and `adb root`. That is the stock retail
configuration, so everything below is what ordinary owners get.

## Result

`IReaderInkBackend` (core:ink) gives Alexandria firmware live ink on the Ocean through the
existing `InkBackend` seam, using the same topology as Boox. Human pen check, 2026-10-04:
- writing is live and responsive, then swaps to canonical committed pixels;
- the side-button erase works (with the system button set to Eraser);
- a left-margin pen swipe no longer triggers "back";
- 180° rotation works.

## Probe findings (`IReaderProbeActivity`, qualification only)

Launch: `adb shell am start -n com.aragonite.alexandria.qualification/com.aragonite.alexandria.app.notes.IReaderProbeActivity`; read `adb logcat -s IReaderProbe`.

- **Linking.** `android.eink.*` links even before `HiddenApiBypass`, since the natives are
  registered at zygote start. The backend still installs the bypass, because
  `HWSurfaceView.init()` reflects `SurfaceView` internals.
- **Auto handwrite is on when the surface is constructed.** The backend closes it at once. The
  surface binds on the first `unlockCanvasAndPost` after each `surfaceChanged`, so the backend
  posts one white frame there. `setBounds` is not needed; the stock app never calls it.
- **Topology.** An `HWSurfaceView` *behind* the opaque host View (the Boox layout) takes the pen
  and draws live ink. An ordinary host invalidate paints over firmware ink almost at once, so
  there is no persistent firmware plane to scrub. A transparent surface on top
  (`setZOrderMediaOverlay`, the stock layout) rendered the canvas black, so we don't use it.
- **Callbacks.** Points arrive on the main looper. Actions are MotionEvent style: `0, 2…2, 1`,
  plus `3` for cancel. `onAhwAddTrack` follows the UP. Spurious empty `onAhwAddTrack` calls
  occur, sometimes many seconds later; `StrokeAssembler` makes them no-ops.
- **Coordinates and units.**
  - Coordinates are surface-local px and match host MotionEvents to within 0.001 px.
  - `eventtime` is on the `uptimeMillis` clock.
  - Pressure is 0..1.
  - `tilt` is in radians (about 0.2–0.4 while writing).
- **The disable list is an ArrayList that accepts duplicates.** `VendorAhwPort.setLive` calls the
  vendor only on transitions, with one owner token.
- **MotionEvents still reach the app** while firmware ink is live (`DrawView` swallows them for
  the pen). With firmware ink off, the pen arrives as ordinary stylus input, which is what reader
  matched mode relies on.

## Device gotchas and their fixes

1. **Edge "back" gesture.** It comes from `android.ireader.IreaderEdgeGesture`, a system-server
   spy window, not Android's gesture navigation (the device is in 3-button mode).
   - The left-edge zone is about 96 px wide and covers the middle 3/5 of the height.
   - Stylus/eraser swipes are ignored only in a "handwrite scene": the focused
     `ActivityRecord` string must contain `ActivityNote` or `ActivityRead`.
   - Qualification hosts are therefore named `WriterQualificationActivityNote` and
     `ReaderQualificationActivityRead`. Production hosts must follow suit (C2b).
   - Finger and palm swipes still trigger even in the stock notebook. Only system gesture-area
     settings change that.
2. **The side button follows the system pen-button setting.** Choosing Eraser sets
   `persist.button.function.type=1` and `persist.button.erase.allow=true`. With `erase.allow`
   set, the firmware draws **no ink and reports no points** while the button is held, so the host
   erases from MotionEvents (`StylusButtonMode.HOST_ERASES`). With any other setting the firmware
   inks normally, and hosts must not also erase (`FIRMWARE_INKS`).
3. **Live ink stalls during host commit repaints.** Publishing each stroke at pen-up started a
   16-gray panel update that overlapping live ink had to wait for: fast writing stalled, then
   caught up. `publishCommittedInk` now coalesces commit repaints until the pen has rested
   1000 ms. The stock notebook uses about 1.2 s. User-confirmed better.
4. **Hardware keys.** The right-edge hardware keys (`mtk-kpd`, which includes `KEY_HOME`) fire
   under a resting palm. Apps cannot intercept HOME. The user flips the device (180° works).
5. **Any panel update in flight aborts the start of the next stroke.** The firmware reports it as
   a pen down/up within 1–2 ms, which the user sees as a hesitating letter. Two sources besides
   commit repaints were found and fixed.
   - **Reader page settles.** `refreshUiFrame` used to be a display-wide full GC16 on every settle,
     a black/white inversion on each page turn, often three in a row. It is now coalesced (250 ms)
     and runs as partial GC16, with a full clean every Nth refresh. N is the per-device setting
     `Settings.fullRefreshEvery`: default 5, 0 = never, shown under Reading only when the backend
     supports it.
   - **The reader editing status line.** It was rewritten twice per stroke ("Saving in order" →
     "Ink saved"). Routine status now settles 1.5 s after the last change
     (`forestReadEditStatus`); failures and warnings stay immediate.
   Measured after the fix: 8 strokes, 0 aborted (previously 2–5 per short phrase).
   - **Commit repaints, refined.** Deferred commit repaints now also wait for stylus hover to end.
     The hover range is short, so the flush runs 1.5 s after hover exit, falls back to 1 s idle
     without hover, and has an 8 s cap while the pen hovers.
6. **The log buffer is too small for diagnosis.** It is 256 KiB, and SurfaceFlinger logs
   `FBINPUTSERVICE notifyMotion` at error level for every pen point. Enlarge it with
   `adb logcat -G 16M` before chasing timing issues.
   The ROM also sets `log.tag=I`, which drops **every app's `Log.d`**. Enable single tags with
   `adb shell setprop log.tag.IReaderInkBackend D` and `adb shell setprop log.tag.IReaderAhwPort D`.
   Tags containing `/` can't be enabled this way.
7. **Never use `sys.debug.eink.invalidate=true`.** It is the ROM's system-wide View-invalidate
   tracer, and on 2026-10-04 its log flood crashed `system_server`. It also survived the
   soft restart. The WebView renderer crash-looped and was marked "process is bad", so every
   WebView stayed blank until a full reboot.
8. **After a reboot, adb is absent.** The device enumerates as file-transfer only (`0e8d:2008`).
   Toggle Developer options → USB debugging off and on to get adb back.

## Code map

- `core/ink-ireader-stubs`: `compileOnly` signatures for `android.eink.*`. Never packaged; the
  qualification APK was verified to contain zero `android.eink` classes.
- `IReaderAhwPort` is the only vendor seam. `VendorAhwPort` is the device implementation.
  `IReaderInkLogic` holds the pure policy and is unit-tested, including the stock framework's
  real 12-point fixture.
- `IReaderInkBackend`: detection (vendor classes plus `ro.eink.screen.type`), bind, gate, ingest,
  deferred publish, and reconcile, which is a host invalidate plus an optional
  `EPDCDevice.forceRefresh(34)`.
- New `InkBackend` seams: `createInputSurface`, `stylusButtonMode`, `publishCommittedInk`. All
  default to the old behaviour.
- Follow-up: the port, the stubs and the logic are vendor-only. Lift them into a standalone
  library, as with `vw_ink_sdk_unofficial`, once production activation settles.

## Not yet verified / open

- The automated qualification suite on the Ocean.
- The reader's inline and sticky ink on the Ocean (in progress at the time of writing).
- Long sessions, and the intermittent glitch seen once at the start of a writing session,
  which could not be diagnosed because the log buffer had rolled over.
- Some EPUB images did not render in the reader on the Ocean ("ACOTAR 03"). The WebView logged
  Mali `BAD ALLOC` (texture allocation) errors. The Ocean ships AOSP WebView 113. Not yet
  investigated, and not known to be ink-related.
- Reader settles also log `ResizeObserver loop limit exceeded` repeatedly on this viewport
  (632×806 dp). It looks like the page-count measurement pass. It was benign once the
  refresh fix landed, but it deserves a look.

