package com.aragonite.alexandria.core.format.search

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.TextBox
import org.junit.Assert.*
import org.junit.Test

class SearchSourcesTest {
    private var now = 1000L
    private val repo = NotebookRepository.forTesting(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)) { now++ }

    @Test fun pagesCarryNumberNotebookAndAllTheirText() {
        val notebook = repo.createNotebook("Field Notes")
        repo.switchNotebook(notebook)
        val first = repo.currentPageId()
        val second = repo.createPage()
        repo.switchPage(second)
        repo.saveTextBox(TextBox(id = "b", x = 0, y = 0, width = 1, height = 1, text = " typed ", fontName = "Roboto-Regular.ttf", fontSize = 32))
        repo.upsertPageTextFromClient(second, "written", "model")
        val sources = repo.searchPageSources(listOf(first, second, "missing")).associateBy { it.id }
        assertEquals(setOf(first, second), sources.keys)
        assertEquals(1, sources.getValue(first).pageNumber)
        assertEquals(2, sources.getValue(second).pageNumber)
        assertEquals(listOf("typed"), sources.getValue(second).texts)
        assertEquals(listOf("written"), sources.getValue(second).handwriting)
        assertEquals("Field Notes", sources.getValue(second).notebookName)
        assertEquals(listOf(first, second).sorted(), repo.searchPageIds(notebook))
        assertEquals(listOf("Field Notes"), repo.searchNotebookSources(listOf(notebook)).map { it.name })

        repo.deleteNotebook(notebook)
        assertTrue(repo.searchNotebookSources(listOf(notebook)).isEmpty())
        assertTrue(repo.searchPageSources(listOf(first, second)).isEmpty())
    }

    @Test fun foldersAndFolderMembershipAreSources() {
        val folder = repo.createFolder("Garden", null)
        val notebook = repo.createNotebook("Plans", folder)
        assertEquals(listOf(NotebookRepository.FolderSearchSource(folder, "Garden", repo.searchFolderSources(listOf(folder)).single().createdAt, null)),
            repo.searchFolderSources(listOf(folder, "missing")))
        assertEquals(folder, repo.searchNotebookSources(listOf(notebook)).single().folderId)
        assertEquals(listOf(notebook), repo.searchNotebookIdsInFolder(folder))
        repo.switchNotebook(notebook)
        assertEquals(folder, repo.searchPageSources(listOf(repo.currentPageId())).single().folderId)
    }
}
