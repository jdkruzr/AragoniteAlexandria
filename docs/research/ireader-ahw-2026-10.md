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
3. **Committing strokes: how the publish evolved (most recent last).** Every visible app repaint
   near a pen-down aborts that stroke's start (see 5), but the ROM also refreshes our window from
   its buffer about 300 ms after handwriting stops. Strokes missing from that buffer vanish until
   we publish.
   - Immediate `invalidate` at pen-up: stalls whenever the next stroke started during it.
   - Deferred and coalesced 1 s after the last stroke: better, but a resumed pen sometimes landed
     on the publish (publish at t, pen-down at t+18–30 ms, aborted).
   - Hover-gated: 1.5 s after hover exit, 8 s cap. **Reverted**: it stretched the vanish window
     to seconds, and the writer lost all but the first stroke until the publish.
   - Quiet publish (2026-10-05 morning): `publishCommittedInk` put strokes into the window buffer at pen-up
     *without* a panel update (`ViewAPI.invalidate(view, dirty, mode | EINK_EPDC_IGNORE_REFRESH)`).
     The ROM's own post-handwriting refresh then shows the canonical pixels. The timed visible
     publish stays only as a fallback if the vendor call fails.
     Result: nothing vanishes, and continuous writing is clean. Still open: the first stroke after
     a pause of about 0.3–1 s is sometimes aborted. A full-window update runs about 300 ms after
     each pause (`area_check_valid … 0 0 1264 1680`), and a pen-down during it aborts. It is
     unclear whether that update is the composition of our quiet frame or the ROM's own refresh.
     **The stock notebook does not show this hesitation** (user-verified 2026-10-05).
   - **Current** (2026-10-05, resolved; see "The hesitation, solved" below): no frame of any
     kind while the pen is active. Committed ink and deferred UI updates (`runWhenPenRests`)
     publish together 1.2 s after the last point, and hosts hide the status bar
     (`prefersHiddenStatusBar`). Human check: writer "perfect", four lines, no vanishing;
     reader inline annotation "working perfectly" (2026-10-05).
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
6. **The log buffer is too small for diagnosis.** It is 256 KiB, and SurfaceFlinger logs
   `FBINPUTSERVICE notifyMotion` at error level for every pen point. Enlarge it with
   `adb logcat -G 16M` before chasing timing issues.
   The ROM also sets `log.tag=I`, which drops **every app's `Log.d`**. Enable single tags with
   `adb shell setprop log.tag.IReaderInkBackend D` and `adb shell setprop log.tag.IReaderAhwPort D`.
   Tags containing `/` can't be enabled this way.
7. **Never use `sys.debug.eink.invalidate=true`.** It is the ROM's system-wide View-invalidate
   tracer, and on 2026-10-04 its log flood crashed `system_server`. It also survived the
   soft restart.
   **Blank reader = renderer marked "process is bad".** Corrected 2026-10-05: the trigger is
   killing the app (`am force-stop`) while the reader's sandboxed WebView renderer is live, not
   the tracer. ActivityManager then refuses to start the renderer (`Unable to launch … 
   SandboxedProcessService… process is bad`) and every WebView stays blank until a reboot. Don't
   force-stop the app with a book open; upgrade with `install -r` from a non-reader screen.
8. **After a reboot, adb is absent.** The device enumerates as file-transfer only (`0e8d:2008`).
   Toggle Developer options → USB debugging off and on to get adb back.
9. **Pressed state never repaints.** The ROM's `View.setPressed` sets the flag but skips
   `refreshDrawableState`, so buttons show no pressed fill (presumably to avoid a panel update per
   tap). Don't rely on pressed-state drawables for feedback on this platform.

## Why the stock notebook doesn't hesitate (analysis, 2026-10-05)

From `~/ocean-re/decompiled/apps/com.zhangyue.iReader.Eink` (`HWNoteView`, `render/action/e.java`,
`render/utils/CanvasHelperKt`):

1. **No new window frames while writing.** Committed strokes are drawn into the ink surface's
   *already-posted* buffer (`SurfaceViewAPI.lockActiveCanvas` / `unlockActiveCanvas`, with no
   `queueBuffer`), which SurfaceFlinger does not recompose. The panel refresh is requested from
   the ink surface itself (`FBHandSurface.invalidate(2)`), through a queue disabled while the pen
   moves and flushed 1200 ms after the last `onAhwAddTrack`. We draw into an ordinary host View,
   which always posts a frame.
2. **Topology.** A transparent `HWSurfaceView` sits *on top*, with
   `setZOrderMediaOverlay(true)`, `setFormat(RGBA_8888)` and a clear first frame. A second
   `HWSurfaceView` (`HWNoteViewBG`, AHW disabled) holds the background, and ordinary Views
   (`HWNoteCoverView`) sit above for editors. Our probe's "topology B" went black; it lacked the
   background surface and used TRANSLUCENT, so it isn't yet a fair test.
3. **Redraws are bracketed** with `EPDCDevice.nativePostCommand("epdc-fb <name> lock")` /
   `"epdc-fb <name> unlock"`. The semantics are unknown; plausibly "hold presentation during a
   multi-step update". We never send it.
4. **Not a factor:** `EPDCDevice.setDelayRefreshInterval` is used only by the audio and
   float-window features, never the notebook writing path.

## The hesitation, solved (2026-10-05)

Measured with the probe's commit modes, the stock notebook's logs (its logger honours
`setprop log.tag.<tag> D`) and per-layer frame times (`dumpsys SurfaceFlinger --latency '<layer>'`):

- **What the "hesitation" is.** Not an aborted stroke: the firmware *stalls* live ink and then
  delivers the held strokes in a burst (several `onAhwAddTrack`s within ~30 ms). It stalls when a
  pen-down lands during a full-window refresh.
- **Where those refreshes come from.** The ROM defers every window frame posted while
  handwriting is active ("handleRefresh in handwriting, delay refresh" in `libeinksfpatch.so`)
  and flushes them as a full-window refresh ~300 ms after pen-up. *Any* frame counts: our commit
  invalidate, `EINK_EPDC_IGNORE_REFRESH` frames, a status line, the undo button turning on, or
  another window (the status bar repaints every few seconds during writing and on the minute).
  With no frames posted, nothing refreshes and firmware ink simply stays on the panel.
- **Why ink "vanished".** A refresh triggered by someone else repaints our window from its buffer,
  which doesn't hold strokes we haven't published yet.
- **The stock notebook** posts nothing while writing, draws committed strokes into its surface's
  already-posted front buffer (`lockActiveCanvas`, no new frame), and refreshes once ~1.25 s after
  the last pen-up. It still hesitates when the pen resumes just as that refresh runs (two bursts in
  one user session); it simply happens less often. Its surface is opaque (it paints the whole
  page). A transparent `HWSurfaceView` over our page renders **black** (probe topologies B/C), so a
  stock-style ink overlay isn't available without moving the page onto the surface.
- **Our fix** (writer verified): defer publish and cosmetic UI to the pen rest
  (`PUBLISH_IDLE_MS = 1200`), and hide the status bar. Our window then posts exactly one frame per
  pause, and the panel shows only those refreshes. The debug diagnostic
  (`setprop log.tag.IReaderInkBackend D`) logs `frame while writing: <dirty Views>` for any
  new offender.
- **Not useful:** `epdc-fb <name> lock/unlock` and the stock `setDelayRefreshInterval`;
  `cmd statusbar send-disable-flag` (the iReader status bar ignores it).

## Live ink width (2026-10-06)

The live (firmware) line was visibly thinner than the committed redraw. Logged pressures (Fountain,
widths 14..70) put the redraw at about 6–7 px for normal writing (p50 ≈ 450–630 millipressure) and
8–9 px when pressing hard, while the firmware was given about 7 px. So the gap is not our pressure curve:
the firmware's `EffectPen` thins the width it is given by pressure, speed and tilt
(`getStrokeWidthByPressure/BySpeed/ByTilt`), so that width acts as an upper bound. The reference-pressure
mapping had been copied from Boox, whose firmware behaves differently.

`IReaderInkBackend` now multiplies the live width by `FIRMWARE_WIDTH_COMPENSATION` = 1.5, matched by eye
with the user's pen. Screen recording cannot measure this: `screenrecord` does not capture the firmware
overlay, only our published frames. Override for calibration: `adb shell setprop
debug.alexandria.ink.live_scale <x>`, then reopen the page. With `log.tag.IReaderInkBackend D`, every stroke
logs its p50/p90 pressure, the live width, and the committed width at p50. Only Fountain was calibrated;
pencil, marker and ballpoint use different firmware pens and may want their own factor.

## Code map

- **Vendor access lives in the unofficial SDK**, sibling repo `../ireader_ink_sdk_unofficial` (included
  build, like the Viwoods SDK). `IReaderInk` covers detection and properties and references no vendor
  types. `AhwSession` covers `createSurface`, `refresh`, connect/gate/pen and the `AhwListener`.
  `ireader-ink-stubs` holds the `compileOnly` `android.eink.*` signatures; dexdump confirms zero
  `android.eink` class definitions in the APKs.
- `IReaderAhwPort` is the backend's only vendor seam. `VendorAhwPort` is a thin adapter over the SDK.
  `IReaderInkLogic` holds the pure policy and is unit-tested, including the stock framework's real
  12-point fixture.
- `IReaderInkBackend`: binding, gating, ingest, deferred publish (`publishCommittedInk`,
  `runWhenPenRests`), and reconcile, which is a host invalidate plus an optional full GC16.
- `InkBackend` seams: `createInputSurface`, `stylusButtonMode`, `publishCommittedInk`,
  `runWhenPenRests`, `prefersHiddenStatusBar` (applied by `app:notes` `StatusBarPolicy`). All default
  to the old behaviour.

## Not yet verified / open

- The automated qualification suite on the Ocean.
- Reader sticky-note ink on the Ocean (inline annotation verified 2026-10-05).
- A reader open on 2026-10-05 reported it couldn't open the book, then opened it; Mali `BAD ALLOC`
  plus ~30 s of `ResizeObserver loop` warnings followed. Not reproduced on retry, and a clean
  open logs the same `BAD ALLOC`/`ResizeObserver` noise, so neither explains it. Capture the exact
  message and where it appears if it recurs.
- Long sessions, and the intermittent glitch seen once at the start of a writing session,
  which could not be diagnosed because the log buffer had rolled over.
- Some EPUB images did not render in the reader on the Ocean ("ACOTAR 03"). The WebView logged
  Mali `BAD ALLOC` (texture allocation) errors. The Ocean ships AOSP WebView 113. Not yet
  investigated, and not known to be ink-related.
- Reader settles also log `ResizeObserver loop limit exceeded` repeatedly on this viewport
  (632×806 dp). It looks like the page-count measurement pass. It was benign once the
  refresh fix landed, but it deserves a look.

