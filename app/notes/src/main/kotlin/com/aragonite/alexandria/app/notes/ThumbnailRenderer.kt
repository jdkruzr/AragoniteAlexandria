package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import com.aragonite.alexandria.core.format.PageTemplate
import com.aragonite.alexandria.core.ink.PageTransform
import com.aragonite.alexandria.core.ink.Stroke

/** Legacy ink-only thumbnail adapter; full Library cards pass their complete page snapshot. */
object ThumbnailRenderer {
    const val WIDTH_PX = 300
    const val HEIGHT_PX = 400

    fun render(
        strokes: List<Stroke>,
        pageWidth: Int = PageTransform.VIRTUAL_SHORT_AXIS,
        pageHeight: Int = PageTransform.VIRTUAL_LONG_AXIS,
    ): Bitmap = PagePreviewRenderer.render(
        PagePreviewSource("",strokes,emptyList(),PageTemplate.BLANK,5,pageWidth,pageHeight,0),
        WIDTH_PX,HEIGHT_PX)
}
