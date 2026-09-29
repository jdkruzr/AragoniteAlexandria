package com.aragonite.alexandria.core.format

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.aragonite.alexandria.core.ink.*
import org.junit.Test
import kotlin.test.*

class FountainTaperStorageTest {
    @Test fun `existing sync wire preserves taper on another library without new settings`() {
        val sourceDriver=JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val targetDriver=JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val source=NotebookRepository.forTesting(sourceDriver)
            val target=NotebookRepository.forTesting(targetDriver)
            source.enableSync()
            val stroke=FountainTaper(1,3).finish(Stroke(id="synced-taper",penWidthMin=20,penWidthMax=100,
                points=(0..2000 step 100).map {StrokePoint(it,100,500,it.toLong())}))
            source.saveStroke(stroke)
            target.applySyncOps(source.pendingOps())
            assertEquals(stroke,target.loadStrokesForPage(source.currentPageId()).single())
            assertEquals(0,target.settings().fountainTaperStart)
            assertEquals(0,target.settings().fountainTaperEnd)
        } finally {sourceDriver.close();targetDriver.close()}
    }

    @Test fun `finished taper survives save reopen and erase replacement without extra metadata`() {
        val driver=JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val repo=NotebookRepository.forTesting(driver)
        val stroke=FountainTaper(2,3).finish(Stroke(id="taper-storage",penWidthMin=20,penWidthMax=100,
            points=(0..2000 step 100).map {StrokePoint(it,100,500,it.toLong(),.3f,.7f)}))
        repo.saveStroke(stroke)
        val reopened=NotebookRepository.openExisting(driver)
        assertEquals(stroke,reopened.loadStrokes().single())
        val fragment=stroke.copy(id="taper-fragment",points=stroke.points.take(stroke.points.size/2))
        reopened.applyErase(listOf(stroke.id),listOf(fragment))
        assertEquals(fragment,NotebookRepository.openExisting(driver).loadStrokes().single())
        driver.close()
    }
}
