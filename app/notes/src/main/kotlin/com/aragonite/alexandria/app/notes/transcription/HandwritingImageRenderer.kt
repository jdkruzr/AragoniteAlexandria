package com.aragonite.alexandria.app.notes.transcription

import android.graphics.*
import com.aragonite.alexandria.core.ink.*
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Crop to selected ink, preserve aspect ratio, bound both allocation axes. The
 * portable compositor is shared with committed ink, including pencil/calligraphy. */
internal object HandwritingImageRenderer {
    fun render(strokes:List<Stroke>):ByteArray {
        require(strokes.isNotEmpty())
        val points=strokes.asSequence().flatMap {it.points.asSequence()}
        val pad=strokes.maxOf {it.penWidthMax}.coerceAtLeast(50)*2
        val left=points.minOf {it.x}-pad;val top=points.minOf {it.y}-pad
        val width=points.maxOf {it.x}.toLong()-left+pad
        val height=points.maxOf {it.y}.toLong()-top+pad
        require(width in 1..2_000_000 && height in 1..2_000_000)
        val scale=minOf(1600.0/width,4096.0/height)
        val w=(width*scale).roundToInt().coerceAtLeast(1);val h=(height*scale).roundToInt().coerceAtLeast(1)
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(bitmap);canvas.drawColor(Color.WHITE)
            val transform=PageTransform().apply {updatePage(w,h,width.toInt(),height.toInt())}
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            for(stroke in strokes)CanonicalBrushRenderer.drawStroke(canvas,stroke.copy(points=stroke.points.map {it.copy(x=it.x-left,y=it.y-top)}),transform,paint)
            return ByteArrayOutputStream().use {bitmap.compress(Bitmap.CompressFormat.JPEG,90,it);it.toByteArray()}
        } finally {bitmap.recycle()}
    }
}
