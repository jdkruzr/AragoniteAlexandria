package com.aragonite.alexandria.core.format.search

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.aragonite.alexandria.core.format.JdbcSqliteHandle
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.ink.StrokePoint
import com.aragonite.alexandria.core.ink.TextBox
import org.junit.Assert.*
import org.junit.Test

class SearchInvalidationTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val repo = NotebookRepository.forTesting(driver)
    private val db = JdbcSqliteHandle { driver.connectionAndClose().first }
    private fun drain(): Set<String> = SearchInvalidation.pending(db, 1000).also { SearchInvalidation.acknowledge(db, it) }.map { it.key }.toSet()

    @Test fun textBearingWriterChangesQueueTheirDocsAndInkDoesNot() {
        SearchInvalidation.installWriter(db)
        SearchInvalidation.installWriter(db) // idempotent reinstall
        val notebook = repo.createNotebook("Plans")
        repo.switchNotebook(notebook)
        val page = repo.currentPageId()
        assertEquals(setOf("notebook:$notebook"), drain())

        repo.saveStroke(Stroke(points = listOf(StrokePoint(1, 2, 500, 1L), StrokePoint(3, 4, 500, 2L))))
        assertEquals(emptySet<String>(), drain()) // ink, stale markers and modified_at bumps are silent

        repo.saveTextBox(TextBox(id = "box", x = 0, y = 0, width = 10, height = 10, text = "hello", fontName = "Roboto-Regular.ttf", fontSize = 32))
        repo.upsertPageTextFromClient(page, "recognized", "model")
        assertEquals(setOf("page:$page"), drain())
        repo.saveStroke(Stroke(points = listOf(StrokePoint(5, 6, 500, 3L), StrokePoint(7, 8, 500, 4L))))
        assertEquals(emptySet<String>(), drain())

        repo.renameNotebook(notebook, "Plans B")
        val second = repo.createPage()
        assertEquals(setOf("notebook:$notebook"), drain())
        assertNotEquals(page, second)

        // A key marked again while being processed keeps its newer entry.
        repo.renameNotebook(notebook, "Plans C")
        val seen = SearchInvalidation.pending(db)
        repo.renameNotebook(notebook, "Plans D")
        SearchInvalidation.acknowledge(db, seen)
        assertEquals(1L, SearchInvalidation.count(db))

        SearchInvalidation.acknowledge(db, SearchInvalidation.pending(db, 1000))
        val folder = repo.createFolder("Box", null)
        repo.renameFolder(folder, "Crate")
        assertEquals(setOf("folder:$folder"), drain())

        repo.deleteNotebook(notebook)
        SearchInvalidation.markEverything(db, reader = false)
        assertTrue(drain().containsAll(listOf("notebook:$notebook", "folder:$folder")))
    }
}
