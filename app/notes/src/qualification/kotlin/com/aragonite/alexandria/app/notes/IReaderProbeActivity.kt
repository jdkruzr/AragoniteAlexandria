package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.content.Context
import android.eink.EPDCDevice
import android.eink.api.ViewAPI
import android.eink.view.FBHandSurface
import android.eink.view.FBPaint
import android.eink.view.HWSurfaceView
import android.eink.view.IAhwTouchListenerV2
import android.eink.view.IFBHandSurface
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Qualification-only Phase-0 probe for the iReader/Musnap firmware auto-handwrite (AHW) path.
 * Not a user surface: debug labels are literal on purpose. Launch with
 * `adb shell am start -n com.aragonite.alexandria.qualification/com.aragonite.alexandria.app.notes.IReaderProbeActivity`
 * and read `adb logcat -s IReaderProbe`. Every vendor call is caught and logged.
 */
class IReaderProbeActivity : Activity() {
    private val token = Any()
    private lateinit var canvasHost: FrameLayout
    private lateinit var status: TextView
    private var surface: HWSurfaceView? = null
    private var fb: IFBHandSurface? = null
    private var mirror: MirrorView? = null
    private var overlay: View? = null
    private var topologyA = true
    /** Topology C: a transparent firmware surface over the opaque page (stock format, no background surface). */
    private var topologyC = false
    private var ahwWanted = true
    private var bound = false
    private val penTypes = intArrayOf(4, 2, 3, 7, 9, 5, 8, 0)
    private val widths = floatArrayOf(3f, 5f, 8f, 12f)
    private var penIndex = 0
    private var widthIndex = 1

    // Per-stroke capture (callbacks are expected on the main looper; logged per stroke).
    private val pts = ArrayList<FloatArray>()
    private val actions = StringBuilder()
    private var strokeThreadMain = true
    private var maxPressure = 0f
    private var minTilt = Float.MAX_VALUE
    private var maxTilt = -Float.MAX_VALUE
    private var firstEventTime = 0L
    private var lastEventTime = 0L
    private var strokes = 0

    // Hesitation diagnosis: how each finished stroke is committed, and the abort counter.
    private enum class Commit { NONE, QUIET, VISIBLE, ACTIVE_IDLE, ACTIVE_SILENT }
    private var commit = Commit.QUIET
    private var lockBracket = false
    private var aborts = 0
    private var lastStrokeEnd = 0L
    private var lastCommitAt = 0L
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    /** Topology C idle step: the page View takes the strokes in one frame and the overlay is cleared. */
    private val idlePublishC = Runnable {
        log("C idle publish: " + call {
            val c = surface?.lockActiveCanvas() ?: return@call "null canvas"
            try { c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR) } finally { surface?.unlockActiveCanvas() }
            mirror?.invalidate(); "ok"
        })
        lastCommitAt = SystemClock.uptimeMillis()
    }
    private val idleInvalidate = Runnable {
        log("idle fb.invalidate(2): " + call { fb?.invalidate(2); "ok" }); lastCommitAt = SystemClock.uptimeMillis()
    }

    private val listener = object : IAhwTouchListenerV2 {
        override fun onAhwAddPoint(p: IAhwTouchListenerV2.ParamAddPoint) {
            val h = p.point
            if (pts.isEmpty()) {
                handler.removeCallbacks(idleInvalidate); handler.removeCallbacks(idlePublishC)
                strokeThreadMain = Looper.myLooper() == Looper.getMainLooper()
                firstEventTime = h.eventtime
                actions.setLength(0)
            }
            if (actions.isEmpty() || actions.last() != ('0' + h.action)) actions.append(h.action)
            pts += floatArrayOf(h.x, h.y)
            maxPressure = maxOf(maxPressure, h.pressure)
            minTilt = minOf(minTilt, h.tilt); maxTilt = maxOf(maxTilt, h.tilt)
            lastEventTime = h.eventtime
            if (h.action == 1 || h.action == 3) log("point end action=${h.action} at n=${pts.size}")
        }

        override fun onAhwAddTrack(t: IAhwTouchListenerV2.ParamAddTrack) {
            strokes++
            val first = pts.firstOrNull(); val last = pts.lastOrNull()
            val now = SystemClock.uptimeMillis()
            log("stroke#$strokes main=$strokeThreadMain n=${pts.size} actions=$actions " +
                "first=${first?.joinToString()} last=${last?.joinToString()} " +
                "track=[${t.left},${t.top},${t.right},${t.bottom}] pMax=$maxPressure " +
                "tilt=[$minTilt..$maxTilt] evt0=$firstEventTime evtN=$lastEventTime uptime=$now " +
                "wall=${System.currentTimeMillis()} lastPt=${call { fb?.getAhwLastPointEventTime() }} " +
                "surfaceLoc=${surface?.let { loc(it) }} canvasLoc=${loc(canvasHost)}")
            if (pts.isNotEmpty()) {
                val dur = lastEventTime - firstEventTime
                val gap = if (lastStrokeEnd == 0L) -1 else firstEventTime - lastStrokeEnd
                val sinceCommit = if (lastCommitAt == 0L) -1 else firstEventTime - lastCommitAt
                val aborted = dur < ABORT_MS
                if (aborted) aborts++
                log("${if (aborted) "ABORT" else "ok"} stroke#$strokes commit=$commit lock=$lockBracket " +
                    "dur=${dur}ms n=${pts.size} gap=${gap}ms sinceCommit=${sinceCommit}ms aborts=$aborts/$strokes")
                lastStrokeEnd = lastEventTime
                commitStroke(ArrayList(pts))
            }
            pts.clear(); maxPressure = 0f; minTilt = Float.MAX_VALUE; maxTilt = -Float.MAX_VALUE
            // No per-stroke status: any frame posted while writing is deferred by the ROM and flushed after pen-up.
        }

        override fun onAhwSetPen(p: IAhwTouchListenerV2.ParamSetPen) {
            log("setPen action=${p.action} type=${p.type} width=${p.width} color=${Integer.toHexString(p.color)} tag=${p.tag}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        log("device=${android.os.Build.MODEL} sdk=${android.os.Build.VERSION.SDK_INT}")
        // Q1: does construction / getFBSurface link before HiddenApiBypass?
        log("pre-bypass construct: " + call {
            val v = HWSurfaceView(this); val s = v.getFBSurface(); "ok fb=${s?.javaClass?.name}"
        })
        log("pre-bypass EPDCDevice: " + call { "ok ${EPDCDevice.nativePostCommand("epdc-default-mode")}" })
        log("bypass: " + call {
            Class.forName("org.lsposed.hiddenapibypass.HiddenApiBypass")
                .getMethod("addHiddenApiExemptions", Array<String>::class.java)
                .invoke(null, arrayOf("") as Any); "ok"
        })
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        fun row(vararg buttons: Pair<String, () -> Unit>) = LinearLayout(this).apply {
            buttons.forEach { (label, action) ->
                addView(Button(context).apply {
                    text = label; isAllCaps = false; textSize = 12f
                    setOnClickListener { log("button $label"); action() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        root.addView(row(
            "Topology A" to { topologyA = true; topologyC = false; build() },
            "Topology B" to { topologyA = false; topologyC = false; build() },
            "Topology C" to { topologyA = false; topologyC = true; build() },
            "AHW On" to { ahwWanted = true; gate() },
            "AHW Off" to { ahwWanted = false; gate() },
            "Pen Type" to { penIndex = (penIndex + 1) % penTypes.size; applyPen() },
            "Width" to { widthIndex = (widthIndex + 1) % widths.size; applyPen() },
        ))
        root.addView(row(
            "Redraw View" to { mirror?.invalidate() },
            "Clear FB" to { clearFb(FBPaint.DRAW_TARGET_FB) },
            "Clear Both" to { clearFb(FBPaint.DRAW_TARGET_BOTH) },
            "Repost Surface" to { postFrame("button") },
            "Overlay" to { toggleOverlay() },
            "Full GC" to { log("forceRefresh(34): " + call { EPDCDevice.forceRefresh(34); "ok" }) },
        ))
        root.addView(row(
            "Commit Mode" to { commit = Commit.entries[(commit.ordinal + 1) % Commit.entries.size]; resetCount() },
            "Lock Bracket" to { lockBracket = !lockBracket; resetCount() },
            "Reset Count" to { resetCount() },
        ))
        status = TextView(this).apply { textSize = 14f; setPadding(16, 4, 16, 4) }
        root.addView(status)
        canvasHost = FrameLayout(this)
        root.addView(canvasHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        build()
    }

    private fun build() {
        canvasHost.removeAllViews(); overlay = null; bound = false
        fb?.let { f -> call { (f as? FBHandSurface)?.removeAhwTouchListenerV2(listener); "ok" } }
        val sv = HWSurfaceView(this)
        val f = sv.getFBSurface()
        surface = sv; fb = f
        log("built topology=${topologyName()} fb=${f.javaClass.name} " +
            "autoHW(default)=${call { f.isAutoHandWrite() }} disable=${call { f.dumpAhwDisableList()?.toList() }}")
        call { f.disableAutoHandWrite(token); "ok" }
        call { (f as FBHandSurface).addAhwTouchListenerV2(listener); "ok" }.also { log("addListenerV2: $it") }
        applyPen()
        val m = MirrorView(this, topologyA || topologyC)
        mirror = m
        if (topologyA) {
            canvasHost.addView(sv, FrameLayout.LayoutParams(-1, -1))
            canvasHost.addView(m, FrameLayout.LayoutParams(-1, -1))
        } else {
            // Stock HWNoteView: RGBA_8888 + media overlay. Without its background surface we post an
            // opaque white frame instead of a clear one (TRANSLUCENT + CLEAR rendered black).
            sv.setZOrderMediaOverlay(true)
            sv.holder.setFormat(PixelFormat.RGBA_8888)
            canvasHost.addView(m, FrameLayout.LayoutParams(-1, -1))
            canvasHost.addView(sv, FrameLayout.LayoutParams(-1, -1))
        }
        sv.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { log("surfaceCreated") }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                log("surfaceChanged ${width}x$height"); postFrame("surfaceChanged"); bound = true; gate()
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) { log("surfaceDestroyed"); bound = false }
        })
        setStatus("built")
    }

    private fun postFrame(why: String) {
        val sv = surface ?: return
        log("postFrame($why): " + call {
            val c = sv.holder.lockCanvas() ?: return@call "no canvas"
            if (topologyC) c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR) else c.drawColor(Color.WHITE)
            sv.holder.unlockCanvasAndPost(c); "ok"
        })
    }

    private fun gate() {
        val f = fb ?: return
        val live = bound && ahwWanted && overlay == null
        call { if (live) f.enableAutoHandWrite(token) else f.disableAutoHandWrite(token); "ok" }
        log("gate live=$live isAuto=${call { f.isAutoHandWrite() }} list=${call { f.dumpAhwDisableList()?.toList() }}")
        setStatus("AHW ${if (live) "live" else "off"}")
    }

    private fun applyPen() {
        val f = fb ?: return
        log("pen type=${penTypes[penIndex]} width=${widths[widthIndex]}: " + call {
            f.setAhwPenType(penTypes[penIndex]); f.setAhwPenWidth(widths[widthIndex]); f.setAhwPenColor(Color.BLACK); "ok"
        })
        setStatus("pen type=${penTypes[penIndex]} width=${widths[widthIndex]}")
    }

    private fun clearFb(target: Int) {
        val f = fb ?: return
        log("clearFb(target=$target): " + call {
            val paint = FBPaint().apply { setDrawTarget(target) }
            f.save(); f.setClip(null as Path?)
            f.drawColor(if (target == FBPaint.DRAW_TARGET_FB) Color.TRANSPARENT else Color.WHITE,
                if (target == FBPaint.DRAW_TARGET_FB) PorterDuff.Mode.CLEAR else PorterDuff.Mode.SRC, paint)
            f.restore(); f.invalidate(2); "ok"
        })
    }

    private fun toggleOverlay() {
        overlay?.let { canvasHost.removeView(it); overlay = null; gate(); return }
        val o = TextView(this).apply {
            text = "Overlay (tap to close). Firmware ink should not show here."
            gravity = Gravity.CENTER; textSize = 20f; setBackgroundColor(Color.WHITE)
            setOnClickListener { toggleOverlay() }
        }
        overlay = o
        canvasHost.addView(o, FrameLayout.LayoutParams(-1, -1).apply { setMargins(80, 200, 80, 200) })
        if (!topologyA) o.translationZ = 1f
        gate()
    }

    private fun resetCount() {
        aborts = 0; strokes = 0; lastStrokeEnd = 0L; lastCommitAt = 0L
        log("reset: commit=$commit lock=$lockBracket topology=${topologyName()}")
        setStatus("reset")
    }

    private val inkPaint = Paint().apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; isAntiAlias = true
    }

    /** Commits one finished stroke the way [commit] says. Ink lands in the mirror (A) or the surface (B). */
    private fun commitStroke(points: List<FloatArray>) {
        val m = mirror ?: return
        val sv = surface ?: return
        if (topologyC) {
            // Fresh strokes go into the overlay's posted buffer (no frame) until the pen rests.
            log("C activeCanvas: " + call {
                val c = sv.lockActiveCanvas() ?: return@call "null canvas"
                try {
                    inkPaint.strokeWidth = widths[widthIndex]
                    for (i in 1 until points.size) c.drawLine(points[i - 1][0], points[i - 1][1], points[i][0], points[i][1], inkPaint)
                } finally { sv.unlockActiveCanvas() }
                "ok"
            })
            m.add(points, invalidate = false)
            lastCommitAt = SystemClock.uptimeMillis()
            handler.removeCallbacks(idlePublishC); handler.postDelayed(idlePublishC, STOCK_IDLE_MS)
            return
        }
        if (lockBracket) log("lock: " + call { EPDCDevice.nativePostCommand("epdc-fb AlexandriaProbe lock") })
        when (commit) {
            Commit.NONE -> m.add(points, invalidate = false)
            Commit.VISIBLE -> m.add(points, invalidate = true)
            Commit.QUIET -> {
                m.add(points, invalidate = false)
                val r = Rect(0, 0, m.width, m.height)
                log("quiet: " + call { ViewAPI.invalidate(m, r, ViewAPI.getUpdateMode(m) or IGNORE_REFRESH); "ok" })
            }
            Commit.ACTIVE_IDLE, Commit.ACTIVE_SILENT -> log("activeCanvas: " + call {
                val c = sv.lockActiveCanvas() ?: return@call "null canvas"
                try {
                    inkPaint.strokeWidth = widths[widthIndex]
                    for (i in 1 until points.size) c.drawLine(points[i - 1][0], points[i - 1][1], points[i][0], points[i][1], inkPaint)
                } finally { sv.unlockActiveCanvas() }
                "ok"
            })
        }
        if (lockBracket) log("unlock: " + call { EPDCDevice.nativePostCommand("epdc-fb AlexandriaProbe unlock") })
        lastCommitAt = SystemClock.uptimeMillis()
        if (commit == Commit.ACTIVE_IDLE) {
            handler.removeCallbacks(idleInvalidate); handler.postDelayed(idleInvalidate, STOCK_IDLE_MS)
        }
    }

    private fun topologyName() = if (topologyA) "A" else if (topologyC) "C" else "B"

    private fun loc(v: View) = IntArray(2).also { v.getLocationInWindow(it) }.joinToString(",")
    private fun setStatus(text: String) = runOnUiThread {
        status.text = "$text · aborts=$aborts/$strokes · commit=$commit · lock=$lockBracket · topology=${topologyName()}"
    }

    override fun onDestroy() {
        fb?.let { f -> call { (f as? FBHandSurface)?.removeAhwTouchListenerV2(listener); f.disableAutoHandWrite(token); "ok" } }
        super.onDestroy()
    }

    /** Opaque (topology A) or transparent (B) app-side view: mirrors reported points, logs MotionEvents. */
    private inner class MirrorView(context: Context, private val opaque: Boolean) : View(context) {
        private val paths = ArrayList<List<FloatArray>>()
        private val paint = Paint().apply { color = 0xFF808080.toInt(); strokeWidth = 6f; style = Paint.Style.STROKE; isAntiAlias = true }
        private var moves = 0
        fun add(points: List<FloatArray>, invalidate: Boolean = true) { paths += points; if (invalidate) invalidate() }
        override fun onDraw(canvas: Canvas) {
            if (!opaque) return
            canvas.drawColor(Color.WHITE)
            for (p in paths) for (i in 1 until p.size) canvas.drawLine(p[i - 1][0], p[i - 1][1], p[i][0], p[i][1], paint)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> moves++
                else -> {
                    log("motion ${MotionEvent.actionToString(e.actionMasked)} tool=${e.getToolType(0)} buttons=${e.buttonState} " +
                        "xy=${e.x},${e.y} p=${e.pressure} moves=$moves ahw=${call { fb?.isAutoHandWrite() }}")
                    if (e.actionMasked == MotionEvent.ACTION_UP) moves = 0
                }
            }
            return true
        }
    }

    private inline fun call(block: () -> Any?): String =
        try { block().toString() } catch (t: Throwable) { "FAILED ${t.javaClass.simpleName}: ${t.message}" }

    private fun log(message: String) { Log.i(TAG, message) }

    private companion object {
        const val TAG = "IReaderProbe"
        /** A firmware stroke that ends this fast is the "hesitation": start aborted by a panel update. */
        const val ABORT_MS = 5L
        /** The stock notebook flushes its refresh queue this long after the last track. */
        const val STOCK_IDLE_MS = 1200L
        const val IGNORE_REFRESH = 0x400000
    }
}
