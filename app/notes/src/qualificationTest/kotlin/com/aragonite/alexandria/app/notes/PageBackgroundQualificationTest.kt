package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.PageBackgroundLayer
import com.aragonite.alexandria.core.format.PageTemplate
import com.aragonite.alexandria.core.format.PageMeta
import com.aragonite.alexandria.core.format.NotebookMeta
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.ink.StrokePoint
import com.aragonite.alexandria.core.ink.BrushKind
import com.aragonite.alexandria.core.ink.PageTransform
import org.junit.Test
import org.junit.Assert.*

/** Software bitmap checks; isolated from all installed libraries and firmware pen state. */
class PageBackgroundQualificationTest {
    @Test fun previewAndExportSharePixelsAndKeepBackgroundBelowInk() {
        val highlighter=Stroke(points=listOf(StrokePoint(200,400,500,1),StrokePoint(800,400,500,2)),
            brushKind=BrushKind.HIGHLIGHTER,color=0xffcccccc.toInt(),penWidthMin=100,penWidthMax=100)
        val source=PagePreviewSource("p",listOf(highlighter),emptyList(),PageTemplate.RULED,5,1000,1600,0)
        val preview=PagePreviewRenderer.render(source,500,800)
        val exported=Bitmap.createBitmap(500,800,Bitmap.Config.ARGB_8888)
        try {
            DocumentPageRenderer.draw(Canvas(exported),500,800,
                ExportNotebookSnapshot(NotebookMeta("n","N",0,0),1000,1600,emptyList()),
                ExportPageSnapshot(PageMeta("p",0),source.strokes,emptyList(),source.template,source.pitchMm))
            assertTrue(preview.sameAs(exported))
            val rule=Color.red(preview.getPixel(250,200))
            val highlighterOnly=Color.red(preview.getPixel(250,210))
            assertTrue("Ruling survives the highlighter above it",rule < highlighterOnly)
            assertTrue("The highlighter itself is visible",highlighterOnly < 255)
            assertEquals(255,Color.alpha(preview.getPixel(250,200)))
            val doubled=PagePreviewRenderer.render(source,1000,1600)
            try {assertEquals(preview.getPixel(250,200),doubled.getPixel(500,400))} finally {doubled.recycle()}
        } finally {preview.recycle();exported.recycle()}
    }

    @Test fun backgroundDoesNotDrawInLetterboxAndPartialRepaintMatchesFull() {
        val layer=PageBackgroundLayer(PageTemplate.GRID,5,1000,1600)
        val t=PageTransform().apply {updatePage(800,800,1000,1600)}
        val bitmap=Bitmap.createBitmap(800,800,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        try {
            canvas.drawColor(Color.MAGENTA)
            PageBackgroundRenderer.draw(canvas,t,layer)
            assertEquals(Color.MAGENTA,bitmap.getPixel(650,200))
            val full=bitmap.copy(Bitmap.Config.ARGB_8888,false)
            try {
                val save=canvas.save();canvas.clipRect(100,100,400,400)
                canvas.drawColor(Color.RED);PageBackgroundRenderer.draw(canvas,t,layer);canvas.restoreToCount(save)
                assertTrue(full.sameAs(bitmap))
            } finally {full.recycle()}
        } finally {bitmap.recycle()}
    }

    @Test fun pickerChangesOnlyItsDraftAndPreservesNonPresetSpacing() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            var selected:Pair<PageTemplate,Int>?=null
            val source=PagePreviewSource("p",emptyList(),emptyList(),PageTemplate.DOT,9,1600,1000,0)
            val picker=TemplatePickerView(instrumentation.targetContext,source.template,source.pitchMm,source) {t,p -> selected=t to p}
            try {
                assertNull(selected)
                picker.select(PageTemplate.GRID,9)
                assertEquals(PageTemplate.GRID to 9,selected)
                assertEquals(PageTemplate.DOT,source.template)
                assertEquals(9,source.pitchMm)
                assertTrue(picker.findViewWithTag<android.view.View>("pageTemplate:GRID").isSelected)
            } finally {picker.close()}
        }
    }
}
