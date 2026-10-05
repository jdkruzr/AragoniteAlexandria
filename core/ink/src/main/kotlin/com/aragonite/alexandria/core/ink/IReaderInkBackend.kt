package com.aragonite.alexandria.core.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View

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

    override fun isAvailable(): Boolean {
        val api = try {
            Class.forName("android.eink.view.FBHandSurface")
            Class.forName("android.eink.view.HWSurfaceView")
            true
        } catch (_: Throwable) {
            false
        }
        if (!api) return false
        // Secondary confirmation where readable: these ROMs declare their panel. Unreadable → trust
        // the vendor classes, which no other platform ships.
        val panel = systemProperty("ro.eink.screen.type")
        return panel == null || panel.isNotEmpty()
    }

    /** Null when unreadable (JVM tests, or a ROM that blocks the hidden accessor). */
    private fun systemProperty(name: String): String? = try {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java)
            .invoke(null, name) as? String
    } catch (_: Throwable) {
        null
    }

    override fun ownsInput(): Boolean = true
    override fun requiresInputSurface(): Boolean = true

    /**
     * The ROM's pen-button setting decides: with the button set to Eraser it also sets
     * `persist.button.erase.allow=true`, and the firmware then withholds live ink and points while
     * the button is held (probe-verified). Any other function leaves the firmware inking. Read per
     * contact, so a settings change applies without restarting.
     */
    override fun stylusButtonMode(): StylusButtonMode =
        if (systemProperty("persist.button.erase.allow") == "true") StylusButtonMode.HOST_ERASES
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
        if (hostView !== host) hostView?.setOnHoverListener(null)
        hostView = host
        // Nothing else in the app consumes hover; returning false keeps normal dispatch intact.
        host.setOnHoverListener(hoverListener)
    }

    /**
     * Stylus proximity gates deferred commit repaints. Between words the pen hovers; a repaint that
     * lands as the pen touches down makes the firmware abort that stroke's start (2026-10-04, Ocean:
     * publish at t, pen-down at t+30 ms, firmware down/up within 2 ms). So hold publishes while the
     * pen is near and flush shortly after it leaves. A device with no hover keeps the idle timer.
     */
    private var penNear = false
    private val hoverListener = View.OnHoverListener { _, event ->
        val tool = event.getToolType(0)
        if (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    if (!penNear) { penNear = true; Log.d(TAG, "hover enter"); schedulePublish() }
                }
                // Also sent just before a touch-down; the firmware DOWN then reschedules. The hover
                // range is short (~0.5 s after an ordinary lift the pen is out of it), so wait long
                // enough to cover a pause between words before repainting.
                MotionEvent.ACTION_HOVER_EXIT -> { penNear = false; Log.d(TAG, "hover exit"); schedulePublish(PUBLISH_AFTER_HOVER_MS) }
            }
        }
        false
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
        surface.holder.addCallback(surfaceCallback)
        applyPen()
        // Added after the host placed the surface: if it already has a size, the framework's
        // prepare-bind has run, so post the binding frame now.
        if (surface.holder.surface?.isValid == true && surface.width > 0 && surface.height > 0) bind(surface)
    }

    override fun detachInput() {
        surfaceView?.holder?.removeCallback(surfaceCallback)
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
    private fun applyPen() {
        if (surfaceView == null) return
        val reference = when {
            pen.wMax <= 24 -> 250
            pen.wMax >= 50 -> 600
            else -> 500
        }
        val virtualWidth = PressureCurve.width(reference, pen.wMin, pen.wMax)
        val widthPx = transform?.toScreenSize(virtualWidth) ?: virtualWidth
        port.setPen(IReaderInkLogic.penType(pen.brushKind), widthPx, IReaderInkLogic.liveColor(pen.brushKind, pen.color))
        applyGate()
    }

    override fun setOnFirmwarePenDown(callback: (() -> Unit)?) {
        onPenDown = callback
    }

    private val listener = object : IReaderAhwPort.Listener {
        override fun onPoint(action: Int, x: Float, y: Float, eventTime: Long, pressure: Float, tilt: Float) {
            onMain {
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
     * Defer and coalesce commit repaints until the pen rests. A host repaint is a 16-gray panel update
     * of a few hundred ms, and firmware live ink overlapping it waits for it, so publishing at every
     * pen-up made fast writing stall then catch up (2026-10-04, Ocean). The stock notebook defers its
     * own commits ~1.2 s past the last stroke for the same reason. Firmware ink stays on screen until
     * the canonical pixels replace it.
     */
    override fun publishCommittedInk(host: View, dirty: Rect) {
        if (dirty.isEmpty) return
        pendingPublish.getOrPut(host) { Rect() }.union(dirty)
        schedulePublish()
    }

    private val pendingPublish = LinkedHashMap<View, Rect>()
    private val publishRunnable = Runnable { flushPublish(force = false) }

    private fun schedulePublish(delayMs: Long = if (penNear) PUBLISH_HOVER_FALLBACK_MS else PUBLISH_IDLE_MS) {
        if (pendingPublish.isEmpty()) return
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
        if (pending.isNotEmpty()) Log.d(TAG, "publish penNear=$penNear ${pending.joinToString { "${it.key.javaClass.simpleName}${it.value}" }}")
        pending.forEach { (host, rect) -> host.invalidate(rect) }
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

        /** Window that merges the reader's back-to-back refresh requests. */
        const val UI_REFRESH_COALESCE_MS = 250L

        /** Pen rest before deferred commit repaints publish when hover is unavailable (stock: ~1.2 s). */
        const val PUBLISH_IDLE_MS = 1000L

        /** After the pen leaves proximity (300 ms collided with resuming the next word). */
        const val PUBLISH_AFTER_HOVER_MS = 1500L

        /** Safety net while the pen just hovers without writing. */
        const val PUBLISH_HOVER_FALLBACK_MS = 8000L

        /** Give the invalidated host View a frame before the requested full GC. */
        const val HOST_REPAINT_SETTLE_MS = 32L
    }
}
