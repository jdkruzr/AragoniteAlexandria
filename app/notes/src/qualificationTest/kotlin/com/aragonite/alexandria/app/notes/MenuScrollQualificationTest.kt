package com.aragonite.alexandria.app.notes

import android.view.View
import android.widget.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class MenuScrollQualificationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private fun layout(view:View,height:Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(500,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
        view.layout(0,0,500,height)
    }
    @Test fun arrowsFollowScrollBoundsAndDisappearWhenContentFits()=instrumentation.runOnMainSync {
        val context=instrumentation.targetContext
        val content=View(context).apply {minimumHeight=1800}
        val scroll=ScrollView(context).apply {addView(content)}
        val frame=MenuScrollFrame(scroll)
        layout(frame,600)
        val up=frame.findViewWithTag<Button>("menuScrollUp")
        val down=frame.findViewWithTag<Button>("menuScrollDown")
        assertEquals(View.INVISIBLE,up.visibility);assertEquals(View.VISIBLE,down.visibility)
        val viewportTop=scroll.top;val viewportBottom=scroll.bottom
        assertTrue(viewportTop>0);assertTrue(viewportBottom<frame.height)
        down.performClick();assertTrue(scroll.scrollY>0);assertEquals(View.VISIBLE,up.visibility)
        repeat(20) {down.performClick()}
        assertFalse(scroll.canScrollVertically(1));assertEquals(View.INVISIBLE,down.visibility)
        assertEquals(viewportTop,scroll.top);assertEquals(viewportBottom,scroll.bottom)
        repeat(20) {up.performClick()}
        assertEquals(0,scroll.scrollY);assertEquals(View.INVISIBLE,up.visibility)
        content.minimumHeight=60;layout(frame,600)
        assertEquals(View.INVISIBLE,down.visibility);assertEquals(View.INVISIBLE,up.visibility)
        assertEquals(0,scroll.top);assertEquals(frame.height,scroll.bottom)
        content.minimumHeight=1800;layout(frame,600)
        assertEquals(View.VISIBLE,down.visibility)
        layout(frame,2200)
        assertEquals(View.INVISIBLE,down.visibility);assertEquals(0,scroll.top)
    }
    @Test fun recycledFontListUsesTheSameArrowsWithoutSelectingAFont()=instrumentation.runOnMainSync {
        val context=instrumentation.targetContext
        val adapter=ArrayAdapter(context,android.R.layout.simple_list_item_1,(1..100).map {"Font $it"})
        val list=ListView(context).apply {this.adapter=adapter}
        val frame=MenuScrollFrame(list);layout(frame,600)
        val initialSelection=list.selectedItemPosition
        val down=frame.findViewWithTag<Button>("menuScrollDown")
        assertEquals(View.VISIBLE,down.visibility)
        down.performClick();assertTrue(list.firstVisiblePosition>0)
        assertEquals(initialSelection,list.selectedItemPosition)
        adapter.clear();adapter.add("Only Font");layout(frame,600)
        assertEquals(View.INVISIBLE,down.visibility)
        assertEquals(View.INVISIBLE,frame.findViewWithTag<Button>("menuScrollUp").visibility)
    }
}
