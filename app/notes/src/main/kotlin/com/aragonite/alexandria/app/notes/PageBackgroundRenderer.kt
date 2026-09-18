package com.aragonite.alexandria.app.notes

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.aragonite.alexandria.core.format.PageBackgroundLayer
import com.aragonite.alexandria.core.ink.CanonicalBrushRenderer
import com.aragonite.alexandria.core.ink.PageTransform
import com.aragonite.alexandria.core.ink.Stroke

/** One background/compositing authority for editing, previews, PDF and transcription. */
object PageBackgroundRenderer {
    fun draw(canvas: Canvas, t: PageTransform, layer: PageBackgroundLayer) {
        val left=t.toScreenX(0); val top=t.toScreenY(0)
        val right=t.toScreenX(layer.width); val bottom=t.toScreenY(layer.height)
        if (t.scale <= 0f || right <= left || bottom <= top) return
        val saved=canvas.save()
        canvas.clipRect(left,top,right,bottom)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.WHITE}
        // Vendor surfaces may discard alpha. The page itself must always be opaque.
        canvas.drawRect(left,top,right,bottom,paint)
        paint.color=layer.color
        paint.strokeWidth=t.toScreenSize(layer.lineWidth)
        for(mark in layer.marks()) when(mark) {
            is PageBackgroundLayer.Mark.Line -> canvas.drawLine(t.toScreenX(mark.x1),t.toScreenY(mark.y1),t.toScreenX(mark.x2),t.toScreenY(mark.y2),paint)
            is PageBackgroundLayer.Mark.Dot -> canvas.drawCircle(t.toScreenX(mark.x),t.toScreenY(mark.y),t.toScreenSize(layer.dotRadius),paint)
        }
        canvas.restoreToCount(saved)
    }

    /** Multiply the highlighter band over the background, preserving ruling and opaque output. */
    fun drawHighlighters(canvas:Canvas,t:PageTransform,strokes:List<Stroke>,paint:Paint=Paint(Paint.ANTI_ALIAS_FLAG)) {
        if(strokes.none {CanonicalBrushRenderer.isBehind(it.brushKind)}) return
        val saved=canvas.saveLayer(null,Paint().apply {blendMode=BlendMode.MULTIPLY})
        for(stroke in strokes) if(CanonicalBrushRenderer.isBehind(stroke.brushKind))
            CanonicalBrushRenderer.drawStroke(canvas,stroke,t,paint)
        canvas.restoreToCount(saved)
    }
}
