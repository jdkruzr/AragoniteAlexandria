package com.aragonite.alexandria.core.ink

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** New-stroke settings, not a device-dependent replay effect. Levels are Off/Short/Medium/Long. */
data class FountainTaper(val start: Int = 0, val end: Int = 0) {
    init { require(start in 0..3 && end in 0..3) }

    /**
     * Bake a tapered width profile into ordinary portable Fountain ink at pen-up. The original
     * builder retains digitizer samples for native preview; only the completed stroke gets this
     * profile. No new wire fields or renderer version: reload, sync, export and erased fragments
     * all use exactly the same widths. This must be called once, never during replay.
     *
     * Distances are page-space arc lengths, not sample counts or device pixels. Only the two
     * ends gain samples (at most 146 in total), even for a very long or sparsely sampled stroke.
     * Single-point/stationary dots keep their original pressure and remain visible.
     */
    fun finish(stroke: Stroke): Stroke {
        if ((start == 0 && end == 0) || stroke.brushKind != BrushKind.FOUNTAIN ||
            stroke.points.size < 2 || stroke.penWidthMax <= 0) return stroke
        val points = stroke.points
        val distances = DoubleArray(points.size)
        for (i in 1 until points.size) distances[i] = distances[i - 1] + hypot(
            points[i].x.toDouble() - points[i - 1].x, points[i].y.toDouble() - points[i - 1].y)
        val total = distances.last()
        if (total == 0.0) return stroke
        fun length(level: Int) = if (level == 0) 0.0 else
            minOf(stroke.penWidthMax * (3 shl (level - 1)).toDouble(), total * .45)
        val head = length(start)
        val tail = length(end)
        val knots = mutableListOf<Double>()
        fun addKnots(from: Double, length: Double) {
            if (length == 0.0) return
            val count = ceil(length / maxOf(1.0, stroke.penWidthMax / 6.0)).toInt().coerceIn(1, 72)
            for (i in 0..count) knots += from + length * i / count
        }
        addKnots(0.0, head)
        addKnots(total - tail, tail)
        fun ramp(distance: Double, length: Double): Double {
            if (length == 0.0) return 1.0
            val t = (distance / length).coerceIn(0.0, 1.0)
            return t * t * (3 - 2 * t)
        }
        fun shaped(point: StrokePoint, distance: Double): StrokePoint {
            val width = PressureCurve.width(point.pressure.coerceIn(0, 1000), stroke.penWidthMin, stroke.penWidthMax)
            val factor = minOf(ramp(distance, head), ramp(total - distance, tail))
            // Invert the existing logarithmic curve with a zero minimum. The body retains its
            // pressure-driven width; the tips can become finer than the normal Fountain minimum.
            val normalized = (width * factor / stroke.penWidthMax).coerceIn(0.0, 1.0)
            val pressure = ((exp(normalized * ln(4.0)) - 1) / 3 * 1000).roundToInt().coerceIn(0, 1000)
            return point.copy(pressure = pressure)
        }
        val result = ArrayList<StrokePoint>(points.size + knots.size)
        var knot = 0
        result += shaped(points.first(), 0.0)
        for (i in 1 until points.size) {
            val a = points[i - 1]; val b = points[i]
            val from = distances[i - 1]; val to = distances[i]
            while (knot < knots.size && knots[knot] <= from) knot++
            while (knot < knots.size && knots[knot] < to) {
                val at = knots[knot++]
                val fraction = (at - from) / (to - from)
                fun between(a: Float?, b: Float?): Float? = when {
                    a == null -> b
                    b == null -> a
                    else -> (a + (b - a) * fraction).toFloat()
                }
                val point = StrokePoint(
                    (a.x + (b.x.toDouble() - a.x) * fraction).roundToInt(),
                    (a.y + (b.y.toDouble() - a.y) * fraction).roundToInt(),
                    (a.pressure + (b.pressure - a.pressure) * fraction).roundToInt(),
                    (a.timestampMs + (b.timestampMs.toDouble() - a.timestampMs) * fraction).roundToLong(),
                    between(a.tiltRadians, b.tiltRadians), between(a.orientationRadians, b.orientationRadians))
                result += shaped(point, at)
            }
            result += shaped(b, to)
        }
        return stroke.copy(points = result, penWidthMin = 0)
    }

    companion object {
        val NONE = FountainTaper()
        fun fromSettings(start: Int, end: Int) = FountainTaper(
            start.takeIf { it in 0..3 } ?: 0, end.takeIf { it in 0..3 } ?: 0)
    }
}
