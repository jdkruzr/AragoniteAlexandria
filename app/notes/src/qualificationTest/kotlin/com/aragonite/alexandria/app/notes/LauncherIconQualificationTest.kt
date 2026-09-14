package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class LauncherIconQualificationTest {
    @Test fun libraryAndPenUseTransparentCutoutsInsideTheAdaptiveSafeCircle() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val drawable=checkNotNull(context.getDrawable(R.drawable.ic_launcher_foreground))
        val bitmap=Bitmap.createBitmap(432,432,Bitmap.Config.ARGB_8888)
        try {
            drawable.setBounds(0,0,432,432);drawable.draw(Canvas(bitmap))
            java.io.File(context.cacheDir,"launcher-icon-check.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
            }
            var ink=0
            for(y in 0 until 432) for(x in 0 until 432) {
                val color=bitmap.getPixel(x,y)
                if(Color.alpha(color)>32) {
                    ink++
                    assertEquals("The themed-icon mask must have real holes, not white paint",0,Color.red(color))
                    val dx=(x+0.5)/4-54;val dy=(y+0.5)/4-54
                    assertTrue("Keep the entire library and pen inside adaptive mask safe space: ($x,$y) radius=${kotlin.math.sqrt(dx*dx+dy*dy)}",dx*dx+dy*dy<=33*33)
                }
            }
            assertTrue("The foreground must actually render",ink>10000)
            assertEquals("Open pediment",0,Color.alpha(bitmap.getPixel(54*4,51*4)))
            assertEquals("Solid column",255,Color.alpha(bitmap.getPixel(39*4,67*4)))
            for(y in 44*4 until 80*4) for(x in 27*4 until 54*4) {
                assertEquals("The facade must be centered under its roof",Color.alpha(bitmap.getPixel(x,y)),
                    Color.alpha(bitmap.getPixel(431-x,y)))
            }
        } finally {bitmap.recycle()}
    }
}
