package com.aragonite.alexandria.core.ink

/**
 * Pure policy for [IReaderInkBackend] (iReader/Zhangyue firmware "auto handwrite", Musnap Ocean).
 * No android.eink types and no Android framework calls, so every rule here is JVM-testable.
 * Facts below were measured on-device by the 2026-10-04 Phase-0 probe; see
 * docs/research/ireader-ahw-2026-10.md.
 */
internal object IReaderInkLogic {
    /** MotionEvent-style actions reported by `IAhwTouchListenerV2.onAhwAddPoint` (probe: 0, 2…2, 1). */
    const val ACTION_DOWN = 0
    const val ACTION_UP = 1
    const val ACTION_MOVE = 2
    const val ACTION_CANCEL = 3

    /** Firmware pen types (`android.eink.view.HandPenConfig`). */
    const val PEN_SIMPLE = 0
    const val PEN_BALLPOINT = 2
    const val PEN_PENCIL = 3
    const val PEN_FOUNTAIN = 4
    const val PEN_BRUSH = 5
    const val PEN_PENCIL_TILT = 7
    const val PEN_MARKER = 8
    const val PEN_SKETCH = 9

    /** The two inks a mono iReader panel's live layer renders (`HandPenConfig.PEN_COLOR_*`). */
    const val COLOR_BLACK = 0xFF000000.toInt()
    const val COLOR_GRAY = 0xFF505050.toInt()

    /**
     * `EPDCDevice.forceRefresh` value for a non-blocking full-screen GC16 (FULL | GC16 = 0x22), the
     * ROM's own "clean the screen now" (`EinkAPI.applyFullScreenRefresh`).
     */
    const val FULL_GC16 = 34

    /** `EinkMode.EINK_EPDC_IGNORE_REFRESH`: post the frame to the buffer, skip the panel update. */
    const val IGNORE_REFRESH = 0x400000

    /** Partial GC16: only changed pixels update, so no whole-screen inversion. */
    const val PARTIAL_GC16 = 2

    /**
     * UI refreshes run partial GC16, with every [every]th a full clean (default 5, the stock
     * notebook's own rhythm; user-configurable, 0 = never). A full GC16 on every reader settle turned
     * each page turn into a black/white inversion.
     */
    const val DEFAULT_FULL_EVERY = 5

    fun uiRefreshMode(count: Int, every: Int = DEFAULT_FULL_EVERY): Int =
        if (every > 0 && count % every == 0) FULL_GC16 else PARTIAL_GC16

    /**
     * Whether firmware ink should be live. The firmware gate must be closed until the surface has
     * bound (first post after surfaceChanged) and whenever UI covers the canvas or a non-pen tool is
     * active: AHW renders under the pen for ANY stylus contact inside the layer, so leaving it on for
     * the eraser or lasso would ink the page.
     */
    fun live(bound: Boolean, suspended: Boolean, overlayExcluded: Boolean, tool: Tool): Boolean =
        bound && !suspended && !overlayExcluded && tool is Tool.Pen

    /**
     * Firmware `eventtime` is on the uptimeMillis clock (probe: last point ≈ uptime − 10 ms); stored
     * samples use epoch ms. Shift by the current offset between the two clocks.
     */
    fun epochMs(eventTimeUptime: Long, nowUptime: Long, nowWall: Long): Long =
        nowWall - (nowUptime - eventTimeUptime).coerceAtLeast(0L)

    /** Closest firmware live-preview type. Committed pixels always come from BrushKind itself. */
    fun penType(brush: BrushKind): Int = when (brush) {
        BrushKind.FOUNTAIN, BrushKind.CALLIGRAPHY -> PEN_FOUNTAIN
        BrushKind.BRUSH -> PEN_BRUSH
        BrushKind.BALLPOINT -> PEN_BALLPOINT
        BrushKind.FINELINER, BrushKind.DASHED,
        BrushKind.CALLIGRAPHY_REVERSE, BrushKind.CALLIGRAPHY_BROAD, BrushKind.CALLIGRAPHY_CHISEL -> PEN_SIMPLE
        BrushKind.PENCIL_HB, BrushKind.PENCIL_2B -> PEN_PENCIL
        BrushKind.PENCIL_4B, BrushKind.PENCIL_6B -> PEN_PENCIL_TILT
        BrushKind.PENCIL_8B -> PEN_SKETCH
        // The stock notebook remaps the original marker (6) to its v2 renderer (8).
        BrushKind.TRANSLUCENT_MARKER, BrushKind.MARKER, BrushKind.HIGHLIGHTER -> PEN_MARKER
    }

    /**
     * The live layer draws only black or the vendor gray (the stock app forces anything else to gray).
     * Preview against white first, then pick the nearer of the two by luminance.
     */
    fun liveColor(brush: BrushKind, argb: Int): Int {
        val c = BrushAppearance.previewColorOnWhite(brush, argb)
        val luma = (299 * (c ushr 16 and 0xFF) + 587 * (c ushr 8 and 0xFF) + 114 * (c and 0xFF)) / 1000
        return if (luma < GRAY_THRESHOLD) COLOR_BLACK else COLOR_GRAY
    }

    /** Midpoint between black (0) and the vendor gray (0x50). */
    private const val GRAY_THRESHOLD = 0x28

    /** One firmware point copied out of the (reused) vendor param object. */
    data class Point(val x: Float, val y: Float, val eventTime: Long, val pressure: Float, val tilt: Float)

    /**
     * Groups firmware points into strokes. The end is signalled twice (action UP/CANCEL, then
     * `onAhwAddTrack`), and the probe also saw spurious empty `onAhwAddTrack` calls up to ~17 s later,
     * so whichever signal arrives first completes the stroke and the rest are no-ops. A DOWN while
     * points are pending completes the orphaned stroke first: the firmware already drew it.
     */
    class StrokeAssembler {
        private val pending = ArrayList<Point>()
        val inProgress: Boolean get() = pending.isNotEmpty()

        /** Returns a completed stroke, or null. */
        fun onPoint(action: Int, point: Point): List<Point>? {
            val orphan = if (action == ACTION_DOWN && pending.isNotEmpty()) take() else null
            pending += point
            return when (action) {
                ACTION_UP, ACTION_CANCEL -> take()
                else -> orphan
            }
        }

        fun onTrack(): List<Point>? = if (pending.isEmpty()) null else take()

        fun reset() = pending.clear()

        private fun take(): List<Point> = ArrayList(pending).also { pending.clear() }
    }
}
