package com.aragonite.alexandria.app.notes.transcription

import android.graphics.Bitmap
import android.graphics.Canvas
import com.aragonite.alexandria.app.notes.DocumentPageRenderer
import com.aragonite.alexandria.app.notes.ExportNotebookSnapshot
import com.aragonite.alexandria.app.notes.ExportPageSnapshot
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Renders the exact portable page compositor to the image sent by a transcription request. */
object TranscriptionPageRenderer {
    fun renderJpeg(notebook: ExportNotebookSnapshot, page: ExportPageSnapshot): ByteArray {
        val scale=minOf(WIDTH_PX.toDouble()/notebook.pageWidth,4096.0/notebook.pageHeight)
        val width=(notebook.pageWidth*scale).roundToInt().coerceAtLeast(1)
        val height=(notebook.pageHeight*scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            DocumentPageRenderer.draw(Canvas(bitmap), width, height, notebook, page)
            ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private const val WIDTH_PX = 1600
    private const val JPEG_QUALITY = 90
}
