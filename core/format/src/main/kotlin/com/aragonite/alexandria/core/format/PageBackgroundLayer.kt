package com.aragonite.alexandria.core.format

import com.aragonite.alexandria.core.ink.PageTransform

/**
 * Locked, page-owned vector background. The persisted recipe is page.template +
 * page.template_pitch_mm and the owning notebook's exact canvas dimensions.
 * Built-in recipes have a fixed origin/style: never consult density, zoom or device settings.
 * These constants define the built-ins, not editable layer properties. Custom backgrounds
 * will need their own versioned, synced recipe rather than changing these definitions.
 */
data class PageBackgroundLayer(
    val template: PageTemplate,
    val pitchMm: Int,
    val width: Int,
    val height: Int,
) {
    val pitch: Float get() = pitchMm.coerceAtLeast(1) * PageTransform.VIRTUAL_UNITS_PER_MM
    val lineWidth: Float get() = 20f
    val dotRadius: Float get() = 22.5f
    val color: Int get() = if (template == PageTemplate.DOT) 0xff8a8a8a.toInt() else 0xff909090.toInt()
    val locked: Boolean get() = true

    sealed interface Mark {
        data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : Mark
        data class Dot(val x: Float, val y: Float) : Mark
    }

    /** Interior marks only; bounded even for malformed imported geometry. */
    fun marks(): Sequence<Mark> = sequence {
        if (width <= 0 || height <= 0 || template == PageTemplate.BLANK) return@sequence
        val columns = offsets(width)
        val rows = offsets(height)
        when (template) {
            PageTemplate.DOT -> for (x in columns) for (y in rows) yield(Mark.Dot(x, y))
            PageTemplate.RULED -> for (y in rows) yield(Mark.Line(0f, y, width.toFloat(), y))
            PageTemplate.GRID -> {
                for (y in rows) yield(Mark.Line(0f, y, width.toFloat(), y))
                for (x in columns) yield(Mark.Line(x, 0f, x, height.toFloat()))
            }
            PageTemplate.BLANK -> Unit
        }
    }

    private fun offsets(extent: Int): List<Float> = (1..MAX_MARKS_PER_AXIS)
        .asSequence().map { it * pitch }.takeWhile { it < extent }.toList()

    companion object { private const val MAX_MARKS_PER_AXIS = 512 }
}
