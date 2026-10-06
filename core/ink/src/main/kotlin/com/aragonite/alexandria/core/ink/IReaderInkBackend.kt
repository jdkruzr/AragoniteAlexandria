package com.aragonite.alexandria.core.ink

import android.content.Context
import io.github.ireaderunofficial.ink.IReaderInk
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver

/**
 * InkBackend for the Shenzhen iReader/Zhangyue e-ink platform (Musnap Ocean): the firmware's
 * "auto handwrite" (AHW) draws live ink straight into the panel for stylus contacts inside a bound
 * SurfaceView layer, then reports the points afterwards through `IAhwTouchListenerV2`.
 *
 * Same topology as [BooxInkBackend]: an `HWSurfaceView` sits BEHIND the opaque host View, the
 * firmware owns live ink, and the host View owns every committed pixel. Measured on-device
 * (docs/research/ireader-ahw-2026-10.md): the covered layer still takes the pen, and an ordinary
 * host invalidate paints over firmware ink almost at once, so commit and reconcile are just host
 * invalidations. There is no separate firmware plane to scrub.
 *
 * Vendor access goes through [IReaderAhwPort]; this class holds only policy and Android plumbing.
 *
 * @param portFactory creates the vendor port lazily, on first device use. Injected for tests.
 */
class IReaderInkBackend internal constructor(
    private val portFactory: () -> IReaderAhwPort,
) : InkBackend {

    constructor() : this({ VendorAhwPort() })

    private val port: IReaderAhwPort by lazy { portFactory() }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val assembler = IReaderInkLogic.StrokeAssembler()

    private var surfaceView: SurfaceView? = null
    private var hostView: View? = null
    private var sink: StrokeSink? = null
    private var transform: PageTransform? = null
    private var pen = PenParams(color = PenParams.BLACK, wMin = 4, wMax = 8, behind = false)
    private var activeTool: Tool = Tool.Pen
    private var canvasTopOffset = 0
    private var bound = false
    private var inputSuspended = false
    private var overlayExcluded = false
    private var reconcileAfterStroke = false
    private var cleanNextReconcile = false
    private var onPenDown: (() -> Unit)? = null
    private var dispatching = false

    /** The SDK touches only java.lang reflection here, so detection stays safe on the JVM. */
    override fun isAvailable(): Boolean = runCatching { IReaderInk.isAvailable() }.getOrDefault(false)

    override fun ownsInput(): Boolean = true
    override fun requiresInputSurface(): Boolean = true

    /**
     * The ROM's pen-button setting decides: with the button set to Eraser it also sets
     * `persist.button.erase.allow=true`, and the firmware then withholds live ink and points while
     * the button is held (probe-verified). Any other function leaves the firmware inking. Read per
     * contact, so a settings change applies without restarting.
     */
    override fun stylusButtonMode(): StylusButtonMode =
        if (IReaderInk.buttonErasesWithoutFirmwareInk()) StylusButtonMode.HOST_ERASES
        else StylusButtonMode.FIRMWARE_INKS

    override fun createInputSurface(context: Context): SurfaceView = try {
        port.createSurface(context)
    } catch (t: Throwable) {
        Log.w(TAG, "HWSurfaceView unavailable; falling back to a plain SurfaceView (no firmware ink)", t)
        SurfaceView(context)
    }

    override fun init(context: Context): Boolean {
        HiddenApiAccess.ensure()
        Log.i(TAG, "init: iReader auto-handwrite backend")
        return true
    }

    override fun attachHost(host: View) {
        hostView = host
    }

    override fun setTransform(transform: PageTransform) {
        this.transform = transform
        applyPen()
    }

    override fun onTransformChanged() = applyPen()

    override fun attachInput(host: View, sink: StrokeSink, toolbarExcludeRects: List<Rect>) {
        val surface = host as? SurfaceView ?: run {
            Log.e(TAG, "attachInput host is not a SurfaceView (${host.javaClass.simpleName}); no firmware ink")
            return
        }
        detachInput()
        this.sink = sink
        canvasTopOffset = toolbarExcludeRects.firstOrNull()?.bottom ?: 0
        if (!port.connect(surface, listener)) return
        surfaceView = surface
        surface.viewTreeObserver.addOnDrawListener(writingFrameProbe)
        surface.holder.addCallback(surfaceCallback)
        applyPen()
        // Added after the host placed the surface: if it already has a size, the framework's
        // prepare-bind has run, so post the binding frame now.
        if (surface.holder.surface?.isValid == true && surface.width > 0 && surface.height > 0) bind(surface)
    }

    override fun detachInput() {
        surfaceView?.holder?.removeCallback(surfaceCallback)
        surfaceView?.viewTreeObserver?.let { if (it.isAlive) it.removeOnDrawListener(writingFrameProbe) }
        // Vendor listener removal must not happen inside its own dispatch (ConcurrentModification).
        if (surfaceView != null) {
            if (dispatching) mainHandler.post { if (surfaceView == null) port.disconnect() } else port.disconnect()
        }
        assembler.reset()
        surfaceView = null
        sink = null
        bound = false
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {}
        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            surfaceView?.let { bind(it) }
        }
        override fun surfaceDestroyed(holder: SurfaceHolder) {
            bound = false
            applyGate()
        }
    }

    /**
     * The firmware binds to the layer on the first `unlockCanvasAndPost` after each surfaceChanged;
     * until then no stroke can be captured. Post one white frame (it is hidden under the host View),
     * then open the gate.
     */
    private fun bind(surface: SurfaceView) {
        try {
            val canvas = surface.holder.lockCanvas() ?: return
            canvas.drawColor(Color.WHITE)
            surface.holder.unlockCanvasAndPost(canvas)
            bound = true
            Log.i(TAG, "firmware surface bound ${surface.width}x${surface.height}")
        } catch (t: Throwable) {
            Log.w(TAG, "binding frame failed", t)
        }
        applyGate()
    }

    private fun applyGate() {
        port.setLive(IReaderInkLogic.live(bound, inputSuspended, overlayExcluded, activeTool))
    }

    override fun setInputSuspended(suspended: Boolean) {
        inputSuspended = suspended
        applyGate()
    }

    override fun setActiveTool(tool: Tool) {
        activeTool = tool
        applyGate()
    }

    /** The firmware can only bound its layer, not cut holes in it, so a popup over the canvas closes the gate. */
    override fun setOverlayExcludeScreenRect(screenRect: Rect?) {
        overlayExcluded = screenRect != null
        applyGate()
    }

    override fun updatePen(penParams: PenParams) {
        pen = penParams
        applyPen()
    }

    /** Live width follows the Boox rule: a representative point on the pressure curve, in screen px. */
    private var liveWidthPx = 0f
    /**
     * The firmware treats the width it is given as an upper bound and thins it by pressure, speed and
     * tilt itself (`EffectPen.getStrokeWidthBy*`), so the same reference width drew visibly thinner than
     * our canonical redraw. 1.5x matched by eye for Fountain on the Musnap Ocean (2026-10-06). Override
     * for calibration: `adb shell setprop debug.alexandria.ink.live_scale 1.4`, then reopen the page.
     */
    private fun liveWidthScale(): Float = try {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, "debug.alexandria.ink.live_scale", "")?.toString()?.toFloatOrNull()
            ?.takeIf { it in 0.25f..4f }
    } catch (_: Throwable) { null } ?: FIRMWARE_WIDTH_COMPENSATION
    private fun applyPen() {
        if (surfaceView == null) return
        val reference = when {
            pen.wMax <= 24 -> 250
            pen.wMax >= 50 -> 600
            else -> 500
        }
        val virtualWidth = PressureCurve.width(reference, pen.wMin, pen.wMax)
        val widthPx = (transform?.toScreenSize(virtualWidth) ?: virtualWidth) * liveWidthScale()
        liveWidthPx = widthPx
        port.setPen(IReaderInkLogic.penType(pen.brushKind), widthPx, IReaderInkLogic.liveColor(pen.brushKind, pen.color))
        applyGate()
    }

    override fun setOnFirmwarePenDown(callback: (() -> Unit)?) {
        onPenDown = callback
    }

    private val listener = object : IReaderAhwPort.Listener {
        override fun onPoint(action: Int, x: Float, y: Float, eventTime: Long, pressure: Float, tilt: Float) {
            onMain {
                lastPointUptime = SystemClock.uptimeMillis()
                if (action == IReaderInkLogic.ACTION_DOWN) {
                    onPenDown?.invoke()
                    schedulePublish()
                }
                val point = IReaderInkLogic.Point(x, y, eventTime, pressure, tilt)
                assembler.onPoint(action, point)?.let(::ingest)
            }
        }

        override fun onTrack() = onMain { assembler.onTrack()?.let(::ingest) }
    }

    /** Probe: callbacks arrive on the main looper. Hop only if a firmware build ever disagrees. */
    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dispatch(block) }
        } else {
            dispatch(block)
        }
    }

    private inline fun dispatch(block: () -> Unit) {
        dispatching = true
        try { block() } finally { dispatching = false }
    }

    /**
     * Feed a completed firmware stroke into the sink in one batch (the firmware already drew it):
     * first DOWN, last UP, the rest MOVE; a single point emits DOWN then UP.
     */
    private fun ingest(points: List<IReaderInkLogic.Point>) {
        val s = sink ?: return
        val t = transform ?: return
        if (activeTool !is Tool.Pen || points.isEmpty()) return
        val nowUptime = SystemClock.uptimeMillis()
        val nowWall = System.currentTimeMillis()
        val samples = points.map { p ->
            InkSample.from(
                p.x, p.y - canvasTopOffset, p.pressure.coerceIn(0f, 1f),
                IReaderInkLogic.epochMs(p.eventTime, nowUptime, nowWall), t,
                tiltRadians = p.tilt.takeIf { it > 0f && it <= HALF_PI },
            )
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            // Live-vs-committed width calibration: what pressure the writer actually uses.
            val sorted = samples.map { it.millipressure }.sorted()
            Log.d(TAG, "stroke brush=${pen.brushKind} w=${pen.wMin}..${pen.wMax} points=${samples.size} " +
                "pressure p50=${sorted[sorted.size / 2]} p90=${sorted[sorted.size * 9 / 10]} livePx=$liveWidthPx " +
                "committedPx@p50=${t.toScreenSize(PressureCurve.width(sorted[sorted.size / 2], pen.wMin, pen.wMax))}")
        }
        try {
            s.begin(Tool.Pen, pen)
            if (samples.size == 1) {
                s.accept(samples[0], InkPhase.DOWN)
                s.accept(samples[0], InkPhase.UP)
            } else {
                samples.forEachIndexed { i, sample ->
                    s.accept(sample, when (i) {
                        0 -> InkPhase.DOWN
                        samples.lastIndex -> InkPhase.UP
                        else -> InkPhase.MOVE
                    })
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "stroke ingest failed", e)
        }
        if (reconcileAfterStroke) {
            reconcileAfterStroke = false
            reconcileHost()
        }
    }

    /** The host publishes through [publishCommittedInk]; that repaint alone replaces firmware ink. */
    override fun commitInkStroke(bitmap: Bitmap, viewLocation: IntArray, dirtyRect: Rect) {}

    /**
     * Hold committed ink until the pen rests, then publish it in one repaint. The ROM defers every
     * window frame posted during handwriting and flushes them as a full-window refresh ~300 ms
     * after pen-up; a pen-down during that refresh stalls live ink until it finishes (the
     * "hesitating letter"). Even `EINK_EPDC_IGNORE_REFRESH` frames count. With no frames posted,
     * firmware ink simply stays on the panel (probe, 2026-10-05), so waiting costs nothing visible.
     */
    override fun publishCommittedInk(host: View, dirty: Rect) {
        if (dirty.isEmpty) return
        pendingPublish.getOrPut(host) { Rect() }.union(dirty)
        schedulePublish()
    }

    private var lastPointUptime = 0L
    private val restActions = ArrayList<() -> Unit>()

    override fun prefersHiddenStatusBar(): Boolean = true

    override fun runWhenPenRests(action: () -> Unit) {
        val writing = assembler.inProgress || pendingPublish.isNotEmpty() ||
            (lastPointUptime != 0L && SystemClock.uptimeMillis() - lastPointUptime < PUBLISH_IDLE_MS)
        if (!writing) { action(); return }
        restActions += action
        mainHandler.removeCallbacks(publishRunnable)
        mainHandler.postDelayed(publishRunnable, PUBLISH_IDLE_MS)
    }

    /**
     * Debug diagnostic (`setprop log.tag.IReaderInkBackend D`): names the dirty Views of any window
     * frame drawn while the pen is active. Each such frame provokes the post-handwriting refresh.
     */
    private val writingFrameProbe = ViewTreeObserver.OnDrawListener {
        if (!Log.isLoggable(TAG, Log.DEBUG)) return@OnDrawListener
        val since = SystemClock.uptimeMillis() - lastPointUptime
        if (lastPointUptime == 0L || since >= PUBLISH_IDLE_MS) return@OnDrawListener
        val root = surfaceView?.rootView ?: return@OnDrawListener
        val dirty = ArrayList<String>()
        fun walk(v: View) {
            if (!v.isDirty || v.visibility != View.VISIBLE) return
            val dirtyChildren = (v as? ViewGroup)?.let { g -> (0 until g.childCount).count { g.getChildAt(it).isDirty } } ?: 0
            if (dirtyChildren == 0) dirty += v.javaClass.simpleName + (v.id.takeIf { it != View.NO_ID }?.let { "#" + runCatching { v.resources.getResourceEntryName(it) }.getOrDefault(it.toString()) } ?: "")
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        Log.d(TAG, "frame while writing (+${since}ms after last point): ${dirty.ifEmpty { listOf("?") }.joinToString()}")
    }

    private val pendingPublish = LinkedHashMap<View, Rect>()
    private val publishRunnable = Runnable { flushPublish(force = false) }

    private fun schedulePublish(delayMs: Long = PUBLISH_IDLE_MS) {
        if (pendingPublish.isEmpty() && restActions.isEmpty()) return
        mainHandler.removeCallbacks(publishRunnable)
        mainHandler.postDelayed(publishRunnable, delayMs)
    }

    private fun flushPublish(force: Boolean) {
        if (!force && assembler.inProgress) {
            schedulePublish()
            return
        }
        mainHandler.removeCallbacks(publishRunnable)
        val pending = ArrayList(pendingPublish.entries)
        pendingPublish.clear()
        if (pending.isNotEmpty()) Log.d(TAG, "publish ${pending.joinToString { "${it.key.javaClass.simpleName}${it.value}" }}")
        pending.forEach { (host, rect) -> host.invalidate(rect) }
        // Same frame as the ink: one refresh after the pen rests.
        val actions = ArrayList(restActions)
        restActions.clear()
        actions.forEach { runCatching(it).onFailure { e -> Log.w(TAG, "deferred UI update failed", e) } }
    }

    override fun reconcileRepaint(bitmap: Bitmap, viewLocation: IntArray, dirtyRect: Rect?) {
        // A host repaint mid-stroke would paint over the live firmware ink under the pen.
        if (assembler.inProgress) {
            reconcileAfterStroke = true
            return
        }
        reconcileHost()
    }

    private fun reconcileHost() {
        flushPublish(force = true)
        val host = hostView ?: return
        val clean = cleanNextReconcile
        cleanNextReconcile = false
        host.post { host.invalidate() }
        if (clean) {
            Log.d(TAG, "reconcile with full GC16")
            host.postDelayed({ port.refresh(IReaderInkLogic.FULL_GC16) }, HOST_REPAINT_SETTLE_MS)
        }
    }

    override fun cleanNextReconcile() {
        cleanNextReconcile = true
    }

    /** Coalesces bursts (the reader asks up to three times per page settle) into one refresh. */
    override fun refreshUiFrame(host: View) {
        if (host.width <= 0 || host.height <= 0) return
        mainHandler.removeCallbacks(uiRefreshRunnable)
        mainHandler.postDelayed(uiRefreshRunnable, UI_REFRESH_COALESCE_MS)
    }

    override fun supportsFullRefreshInterval(): Boolean = true

    override fun setFullRefreshInterval(every: Int) {
        fullEvery = every.coerceIn(0, MAX_FULL_EVERY)
    }

    private var fullEvery = IReaderInkLogic.DEFAULT_FULL_EVERY
    private var uiRefreshes = 0
    private val uiRefreshRunnable = Runnable {
        val mode = IReaderInkLogic.uiRefreshMode(++uiRefreshes, fullEvery)
        Log.d(TAG, "refreshUiFrame mode=$mode (#$uiRefreshes)")
        port.refresh(mode)
    }

    override fun onResumeReacquire() = applyGate()

    /**
     * Pause: close the gate. Unlike [BooxInkBackend.release], keep [hostView]: hosts attach it once
     * at creation, and reconcile needs it again after resume.
     */
    override fun release() {
        flushPublish(force = true)
        if (surfaceView != null) port.setLive(false)
    }

    // Display-accelerator path: the firmware previews and the host View commits.
    override fun setDisplayMode(mode: DisplayMode) {}
    override fun startStroke(bitmap: Bitmap, viewLocation: IntArray) {}
    override fun renderSegment(dirtyRect: Rect) {}
    override fun endStroke() {}
    override fun pushBackgroundBitmap(bitmap: Bitmap, viewLocation: IntArray) {}
    override fun resetOverlay(bitmap: Bitmap, viewLocation: IntArray, screenWidth: Int, screenHeight: Int) {}

    private companion object {
        const val TAG = "IReaderInkBackend"
        const val HALF_PI = (Math.PI / 2).toFloat()

        const val MAX_FULL_EVERY = 20

        /** Live width multiplier compensating for the firmware's own thinning (see [liveWidthScale]). */
        const val FIRMWARE_WIDTH_COMPENSATION = 1.5f

        /** Window that merges the reader's back-to-back refresh requests. */
        const val UI_REFRESH_COALESCE_MS = 250L

        /**
         * Pen rest before committed ink publishes; the stock notebook flushes its refresh queue
         * 1200 ms after the last track. Until then the panel shows firmware ink.
         */
        const val PUBLISH_IDLE_MS = 1200L

        /** Give the invalidated host View a frame before the requested full GC. */
        const val HOST_REPAINT_SETTLE_MS = 32L
    }
}
