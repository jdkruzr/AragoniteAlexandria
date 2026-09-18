package com.aragonite.alexandria.core.format

import com.aragonite.alexandria.core.ink.PageTransform
import org.junit.Test
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.*

class PageBackgroundLayerTest {
    @Test fun syncedRecipeIgnoresTheReceivingDevicesDefaults() {
        val source=NotebookRepository.forTesting(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        val target=NotebookRepository.forTesting(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        try {
            source.mintSiteId()
            val notebook=source.createNotebook("Background",pageWidth=10_000,pageHeight=17_000)
            source.switchNotebook(notebook)
            val page=source.currentPageId()
            source.setPageTemplate(page,PageTemplate.GRID,7)
            target.updateSettings {it.copy(defaultTemplate=PageTemplate.DOT,defaultPitchMm=20)}
            target.applySyncOps(source.pendingOps())
            val received=target.listPagesForNotebook(notebook).single()
            val geometry=target.notebook(notebook)!!
            val expected=PageBackgroundLayer(PageTemplate.GRID,7,10_000,17_000)
            val actual=PageBackgroundLayer(received.template!!,received.templatePitchMm!!,geometry.pageWidth!!,geometry.pageHeight!!)
            assertEquals(expected,actual)
            assertEquals(expected.marks().toList(),actual.marks().toList())
        } finally {source.close();target.close()}
    }

    @Test fun rulingAndInkUseIdenticalCoordinatesAcrossDevicesAndZoom() {
        val layer=PageBackgroundLayer(PageTemplate.GRID,5,10_000,14_000)
        val first=layer.marks().first() as PageBackgroundLayer.Mark.Line
        assertEquals(400f,first.y1)
        for((w,h) in listOf(824 to 1648,1440 to 1920,1872 to 1404)) {
            val t=PageTransform().apply {updatePage(w,h,layer.width,layer.height)}
            for(zoom in listOf(1f,2f,4f)) {
                t.setZoom(zoom);t.panByScreen(33f,51f)
                assertEquals(t.toScreenY(400),t.toScreenY(first.y1))
                assertEquals(layer.lineWidth,t.toScreenSize(layer.lineWidth)/t.scale,.0001f)
                assertEquals(layer.dotRadius,t.toScreenSize(layer.dotRadius)/t.scale,.0001f)
            }
        }
    }

    @Test fun builtInsHaveFixedGeometryAndStayWithinTheCanvas() {
        for(template in PageTemplate.entries) {
            val layer=PageBackgroundLayer(template,5,1000,800)
            assertTrue(layer.locked)
            val marks=layer.marks().toList()
            when(template) {
                PageTemplate.BLANK -> assertTrue(marks.isEmpty())
                PageTemplate.DOT -> assertEquals(listOf(PageBackgroundLayer.Mark.Dot(400f,400f),PageBackgroundLayer.Mark.Dot(800f,400f)),marks)
                PageTemplate.RULED -> assertEquals(listOf(PageBackgroundLayer.Mark.Line(0f,400f,1000f,400f)),marks)
                PageTemplate.GRID -> assertEquals(3,marks.size)
            }
        }
    }

    @Test fun corruptSpacingCannotHangRendering() {
        assertEquals(512*512,PageBackgroundLayer(PageTemplate.DOT,0,Int.MAX_VALUE,Int.MAX_VALUE).marks().count())
        assertTrue(PageBackgroundLayer(PageTemplate.GRID,5,-1,800).marks().none())
    }
}
