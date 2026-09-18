package com.aragonite.alexandria.app.notes

import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class WriterZoomMenuQualificationTest {
    @Test fun compactControlsRefreshStateAndFitNarrowScreens() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            var zoom=1f;var auto=true;var locked=false;var closed=false
            val view=WriterZoomMenuView(instrumentation.targetContext,{zoom},{auto},{locked},
                zoomOut={zoom/=1.25f;auto=false},zoomIn={zoom*=1.25f;auto=false},
                fit={zoom=1f;auto=false},autoFit={zoom=1f;auto=true},
                toggleLock={locked=!locked},close={closed=true})
            fun button(tag:String)=view.findViewWithTag<Button>(tag)
            assertFalse(button("writerZoomOut").isEnabled)
            assertTrue(button("writerZoomAuto").isSelected)
            button("writerZoomIn").performClick()
            assertEquals(1.25f,zoom)
            assertTrue(button("writerZoomOut").isEnabled)
            assertFalse(button("writerZoomAuto").isSelected)
            assertEquals(java.text.NumberFormat.getPercentInstance(view.resources.configuration.locales[0]).format(1.25f),
                view.findViewWithTag<TextView>("writerZoomPercent").text.toString())
            button("writerPanLock").performClick();assertTrue(locked);assertTrue(button("writerPanLock").isSelected)
            button("writerZoomFit").performClick();assertEquals(1f,zoom);assertFalse(auto)
            button("writerZoomAuto").performClick();assertTrue(auto)
            for(dp in listOf(240,320)) {
                val width=(dp*view.resources.displayMetrics.density).toInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                view.layout(0,0,width,view.measuredHeight)
                assertEquals(width,view.measuredWidth)
                for(tag in listOf("writerZoomOut","writerZoomIn","writerZoomFit","writerZoomAuto","writerPanLock","writerZoomClose")) {
                    val b=button(tag)
                    assertTrue("$tag stays inside its row at $dp dp",b.left>=0 && b.right<=(b.parent as View).width)
                    assertTrue(b.height>0)
                }
            }
            button("writerZoomClose").performClick();assertTrue(closed)
        }
    }
}
