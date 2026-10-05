package com.aragonite.alexandria.core.ink

import com.aragonite.alexandria.core.ink.IReaderInkLogic.ACTION_CANCEL
import com.aragonite.alexandria.core.ink.IReaderInkLogic.ACTION_DOWN
import com.aragonite.alexandria.core.ink.IReaderInkLogic.ACTION_MOVE
import com.aragonite.alexandria.core.ink.IReaderInkLogic.ACTION_UP
import com.aragonite.alexandria.core.ink.IReaderInkLogic.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IReaderInkLogicTest {
    private fun pt(i: Int) = Point(i.toFloat(), i * 2f, 1000L + i, 0.5f, 0.3f)

    @Test fun gateOpensOnlyForBoundUnsuspendedPen() {
        assertTrue(IReaderInkLogic.live(bound = true, suspended = false, overlayExcluded = false, tool = Tool.Pen))
        assertFalse(IReaderInkLogic.live(bound = false, suspended = false, overlayExcluded = false, tool = Tool.Pen))
        assertFalse(IReaderInkLogic.live(bound = true, suspended = true, overlayExcluded = false, tool = Tool.Pen))
        assertFalse(IReaderInkLogic.live(bound = true, suspended = false, overlayExcluded = true, tool = Tool.Pen))
        assertFalse(IReaderInkLogic.live(bound = true, suspended = false, overlayExcluded = false, tool = Tool.StrokeEraser))
    }

    @Test fun downMovesUpCompletesOnceAndTrackIsThenANoOp() {
        val a = IReaderInkLogic.StrokeAssembler()
        assertNull(a.onPoint(ACTION_DOWN, pt(0)))
        assertNull(a.onPoint(ACTION_MOVE, pt(1)))
        assertTrue(a.inProgress)
        assertEquals(listOf(pt(0), pt(1), pt(2)), a.onPoint(ACTION_UP, pt(2)))
        assertFalse(a.inProgress)
        // The firmware signals the end again via onAhwAddTrack, and sometimes much later with no points.
        assertNull(a.onTrack())
        assertNull(a.onTrack())
    }

    @Test fun cancelEndsTheStrokeTheFirmwareAlreadyDrew() {
        val a = IReaderInkLogic.StrokeAssembler()
        a.onPoint(ACTION_DOWN, pt(0))
        assertEquals(2, a.onPoint(ACTION_CANCEL, pt(1))?.size)
    }

    @Test fun trackCompletesAStrokeWhoseUpWasNeverReported() {
        val a = IReaderInkLogic.StrokeAssembler()
        a.onPoint(ACTION_DOWN, pt(0)); a.onPoint(ACTION_MOVE, pt(1))
        assertEquals(listOf(pt(0), pt(1)), a.onTrack())
    }

    @Test fun downWhilePendingCompletesTheOrphanAndStartsFresh() {
        val a = IReaderInkLogic.StrokeAssembler()
        a.onPoint(ACTION_DOWN, pt(0)); a.onPoint(ACTION_MOVE, pt(1))
        assertEquals(listOf(pt(0), pt(1)), a.onPoint(ACTION_DOWN, pt(5)))
        assertEquals(listOf(pt(5), pt(6)), a.onPoint(ACTION_UP, pt(6)))
    }

    @Test fun singlePointTapIsAStroke() {
        val a = IReaderInkLogic.StrokeAssembler()
        a.onPoint(ACTION_DOWN, pt(0))
        assertEquals(1, a.onTrack()?.size)
    }

    /** The real 12-point stroke captured in the stock framework (HWTrackHelper.addTestTrack). */
    @Test fun stockFrameworkFixtureAssemblesWithPressureInRange() {
        val raw = listOf(
            floatArrayOf(89.867f, 534.95575f, 0.29126f), floatArrayOf(121.61417f, 454.58612f, 0.745117f),
            floatArrayOf(193.1078f, 411.339f, 0.929688f), floatArrayOf(265.22638f, 443.46185f, 0.983643f),
            floatArrayOf(296.72357f, 522.70654f, 0.994629f), floatArrayOf(283.59973f, 620.7f, 0.999512f),
            floatArrayOf(226.97978f, 666.32196f, 0.999512f), floatArrayOf(143.98718f, 634.94904f, 0.999512f),
            floatArrayOf(99.866104f, 549.5798f, 0.999512f), floatArrayOf(120.864235f, 468.0852f, 0.999512f),
            floatArrayOf(139.11261f, 425.08807f, 0.499756f), floatArrayOf(139.11261f, 425.08807f, 0.499756f),
        )
        val times = longArrayOf(8046821, 8046846, 8046871, 8046896, 8046921, 8046946, 8046971, 8046996, 8047021, 8047046, 8047062, 8047065)
        val a = IReaderInkLogic.StrokeAssembler()
        var done: List<Point>? = null
        raw.forEachIndexed { i, r ->
            val action = when (i) { 0 -> ACTION_DOWN; raw.lastIndex -> ACTION_UP; else -> ACTION_MOVE }
            done = a.onPoint(action, Point(r[0], r[1], times[i], r[2], 0f)) ?: done
        }
        val stroke = done!!
        assertEquals(12, stroke.size)
        assertTrue(stroke.all { it.pressure in 0f..1f })
        assertEquals(8047065L, stroke.last().eventTime)
    }

    @Test fun uptimeEventTimeMapsToEpochAtTheCurrentOffset() {
        // Probe shape: last point 10 ms before "now" on the uptime clock.
        assertEquals(1_791_166_798_658L, IReaderInkLogic.epochMs(1_185_505, 1_185_515, 1_791_166_798_668))
        // A future event time (clock skew) never lands after "now".
        assertEquals(500L, IReaderInkLogic.epochMs(20, 10, 500))
    }

    @Test fun everyBrushHasAFirmwarePenType() {
        BrushKind.entries.forEach { kind ->
            assertTrue("$kind", IReaderInkLogic.penType(kind) in 0..9)
            assertTrue("$kind", IReaderInkLogic.penType(kind) != 1) // DashPen is the vendor lasso
        }
        assertEquals(IReaderInkLogic.PEN_FOUNTAIN, IReaderInkLogic.penType(BrushKind.FOUNTAIN))
        assertEquals(IReaderInkLogic.PEN_MARKER, IReaderInkLogic.penType(BrushKind.HIGHLIGHTER))
    }

    @Test fun liveColorIsBlackOrVendorGray() {
        assertEquals(IReaderInkLogic.COLOR_BLACK, IReaderInkLogic.liveColor(BrushKind.FOUNTAIN, PenParams.BLACK))
        assertEquals(IReaderInkLogic.COLOR_GRAY, IReaderInkLogic.liveColor(BrushKind.FOUNTAIN, 0xFF808080.toInt()))
        BrushKind.entries.forEach { kind ->
            val c = IReaderInkLogic.liveColor(kind, PenParams.BLACK)
            assertTrue("$kind", c == IReaderInkLogic.COLOR_BLACK || c == IReaderInkLogic.COLOR_GRAY)
        }
    }

    @Test fun uiRefreshIsPartialWithAPeriodicFullClean() {
        val modes = (1..10).map { IReaderInkLogic.uiRefreshMode(it) }
        assertEquals(2, modes.count { it == IReaderInkLogic.FULL_GC16 })
        assertEquals(IReaderInkLogic.FULL_GC16, modes[4])
        assertEquals(IReaderInkLogic.PARTIAL_GC16, modes[0])
    }

    @Test fun fullRefreshIntervalIsConfigurable() {
        assertTrue((1..6).all { IReaderInkLogic.uiRefreshMode(it, every = 1) == IReaderInkLogic.FULL_GC16 })
        assertTrue((1..40).none { IReaderInkLogic.uiRefreshMode(it, every = 0) == IReaderInkLogic.FULL_GC16 })
        assertEquals(listOf(3, 6, 9), (1..10).filter { IReaderInkLogic.uiRefreshMode(it, every = 3) == IReaderInkLogic.FULL_GC16 })
    }
}
