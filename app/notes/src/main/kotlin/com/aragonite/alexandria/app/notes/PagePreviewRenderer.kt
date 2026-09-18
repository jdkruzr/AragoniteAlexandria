package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import com.aragonite.alexandria.core.format.NotebookMeta
import com.aragonite.alexandria.core.format.PageMeta

/** Browser and template previews use the export compositor, never a second set of drawing rules. */
object PagePreviewRenderer {
    const val WIDTH_PX = 256
    const val HEIGHT_PX = 320

    fun render(source: PagePreviewSource, width: Int = WIDTH_PX, height: Int = HEIGHT_PX): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        DocumentPageRenderer.draw(Canvas(bitmap), width, height,
            ExportNotebookSnapshot(NotebookMeta("", "", 0, 0), source.pageWidth, source.pageHeight, emptyList()),
            ExportPageSnapshot(PageMeta(source.pageId, 0), source.strokes, source.textBoxes, source.template, source.pitchMm))
        return bitmap
    }
}
