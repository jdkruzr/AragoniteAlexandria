package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.Button
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.ink.*
import org.junit.Assert.*
import org.junit.Test

/** Detached views only: no Activity navigation, library mutation or firmware input injection. */
class FountainTaperQualificationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val points=(1000..9000 step 40).map {StrokePoint(it,1200,700,it.toLong())}

    @Test fun popupBorderStaysAboveScrollingContent()=instrumentation.runOnMainSync {
        val context=instrumentation.targetContext
        val scroll=android.widget.ScrollView(context).apply {
            addView(View(context).apply {minimumHeight=1000;setBackgroundColor(Color.RED)},android.widget.FrameLayout.LayoutParams(-1,1000))
        }
        val frame=LibrarySurfaceStyle.popupFrame(scroll)
        frame.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(180,View.MeasureSpec.EXACTLY))
        frame.layout(0,0,400,180)
        for(y in listOf(0,100,800)) {
            scroll.scrollTo(0,y)
            val image=Bitmap.createBitmap(400,180,Bitmap.Config.ARGB_8888)
            try {
                frame.draw(Canvas(image))
                assertEquals(Color.BLACK,image.getPixel(200,179))
                assertEquals(Color.BLACK,image.getPixel(200,0))
                assertEquals("Scroll $y; viewport ${scroll.width}x${scroll.height}; child ${scroll.getChildAt(0).width}x${scroll.getChildAt(0).height}",Color.RED,image.getPixel(200,90))
                assertEquals(Color.TRANSPARENT,image.getPixel(0,179))
            } finally {image.recycle()}
        }
    }

    @Test fun penuChoicesAreIndependentRememberedAndFitSmallScreens()=instrumentation.runOnMainSync {
        var pen=PenVariant.FOUNTAIN
        var taper=FountainTaper.NONE
        val view=WriterPenuView(instrumentation.targetContext,2,{pen},{100},{pen=it},{},{},{},
            taper={taper},pickTaper={taper=it})
        fun button(tag:String)=view.findViewWithTag<Button>(tag)
        button("fountainTaper:start:1").performClick()
        button("fountainTaper:end:3").performClick()
        assertEquals(FountainTaper(1,3),taper)
        assertTrue(button("fountainTaper:start:1").isSelected)
        assertTrue(button("fountainTaper:end:3").isSelected)
        button("writerPen:PENCIL_8B").performClick()
        assertEquals(View.GONE,view.findViewWithTag<View>("fountainTaper").visibility)
        button("writerPen:FOUNTAIN").performClick()
        assertEquals(View.VISIBLE,view.findViewWithTag<View>("fountainTaper").visibility)
        assertTrue(button("fountainTaper:end:3").isSelected)
        for(dp in listOf(240,320,393)) {
            val width=(dp*view.resources.displayMetrics.density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
            view.layout(0,0,width,view.measuredHeight)
            for(side in listOf("start","end")) for(level in 0..3) {
                val b=button("fountainTaper:$side:$level")
                assertTrue(b.left>=0 && b.right<=(b.parent as View).width)
                assertTrue(b.width>0 && b.height>0)
                assertTrue("Taper label must not clip at $dp dp",b.layout.height<=b.height-b.totalPaddingTop-b.totalPaddingBottom)
            }
        }
    }

    @Test fun readerKeepsNativePreviewAndCommitsIdenticalPixelsAfterReplay()=instrumentation.runOnMainSync {
        var commits=0
        val native=object:InkBackend by GenericBackend() {
            override fun ownsInput()=true
            override fun commitInkStroke(bitmap:Bitmap,viewLocation:IntArray,dirtyRect:android.graphics.Rect) {commits++}
        }
        val backend=ReaderPreviewBackend(native,canSwitch=true,vendorDirect=false)
        val params=PenParams(Stroke.COLOR_BLACK,40,200,false,BrushKind.FOUNTAIN,FountainTaper(2,3))
        backend.updatePen(params);backend.setInputSuspended(false)
        assertFalse("Taper must not select slow matched preview",backend.matched)
        assertTrue(backend.ownsInput())
        val view=ReaderInkSurface(instrumentation.targetContext,backend).apply {sliceEnd=2400f;layout(0,0,1000,240)}
        fun capture()=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888).also {view.draw(Canvas(it))}
        try {
            val blank=capture()
            view.begin(Tool.Pen,params)
            points.dropLast(1).forEachIndexed {i,p->view.accept(InkSample(p.x,p.y,p.pressure,p.timestampMs),if(i==0)InkPhase.DOWN else InkPhase.MOVE)}
            capture().also {assertTrue("Native preview remains in charge until UP",blank.sameAs(it));it.recycle()};blank.recycle()
            val last=points.last();view.accept(InkSample(last.x,last.y,last.pressure,last.timestampMs),InkPhase.UP)
            assertEquals(1,commits)
            val saved=view.strokes.single()
            assertEquals(0,saved.penWidthMin);assertEquals(0,saved.points.first().pressure);assertEquals(0,saved.points.last().pressure)
            val committed=capture();view.repaint();val replay=capture()
            assertTrue("Pen-up pixels must survive a full replay",committed.sameAs(replay))
            fun inkAt(x:Int)=(0 until replay.height).count {Color.red(replay.getPixel(x,it))<128}
            assertTrue(inkAt(500)>inkAt(102));assertTrue(inkAt(500)>inkAt(898))
            committed.recycle();replay.recycle()
        } finally {view.releasePreview()}
    }

    @Test fun writerSinkFinalizesBeforeSaveWithoutChangingActiveNativeParameters()=instrumentation.runOnMainSync {
        var saved:Stroke?=null
        val view=DrawView(instrumentation.targetContext).apply {
            setBackend(GenericBackend());layout(0,0,1000,240)
            setNotebookGeometry(10000,2400)
            activePenVariant=PenVariant.FOUNTAIN;activePenWidthValue=100;fountainTaper=FountainTaper(1,3)
            onStrokeSaved={saved=it}
        }
        val nativeParams=view.activePenParams()
        val sink=view.inputStrokeSink();sink.begin(Tool.Pen,nativeParams)
        points.forEachIndexed {i,p->sink.accept(InkSample(p.x,p.y,p.pressure,p.timestampMs),when(i) {
            0->InkPhase.DOWN;points.lastIndex->InkPhase.UP;else->InkPhase.MOVE
        })}
        assertNotNull(saved);assertEquals(0,saved!!.penWidthMin)
        assertEquals(0,saved!!.points.first().pressure);assertEquals(0,saved!!.points.last().pressure)
        assertEquals(nativeParams,view.activePenParams());assertTrue(nativeParams.wMin>0)
    }
}
