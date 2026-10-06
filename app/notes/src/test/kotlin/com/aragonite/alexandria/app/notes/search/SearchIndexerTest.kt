package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.app.notes.AnnotationSearchSource
import com.aragonite.alexandria.app.notes.BookSearchSource
import com.aragonite.alexandria.core.format.NotebookRepository.NotebookSearchSource
import com.aragonite.alexandria.core.format.NotebookRepository.PageSearchSource
import com.aragonite.alexandria.core.format.search.*
import com.aragonite.alexandria.core.reader.ReaderCollections
import com.aragonite.alexandria.core.reader.ReaderCollections.Kind
import io.rhizome.sqlite.SqliteHandle
import io.rhizome.sqlite.SqliteRow
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.sql.DriverManager

class SearchIndexerTest {
    private class Jdbc : SqliteHandle {
        private val c = DriverManager.getConnection("jdbc:sqlite::memory:")
        override fun execute(sql: String, args: List<Any?>) { c.prepareStatement(sql).use { bind(it, args); it.execute() } }
        override fun <T> query(sql: String, args: List<Any?>, map: (SqliteRow) -> T): List<T> = c.prepareStatement(sql).use { ps ->
            bind(ps, args); ps.executeQuery().use { rs -> buildList { while (rs.next()) add(map(object : SqliteRow {
                override fun getString(column: String) = rs.getString(column)
                override fun getLong(column: String) = rs.getLong(column).let { if (rs.wasNull()) null else it }
                override fun getDouble(column: String) = rs.getDouble(column)
                override fun getBlob(column: String) = rs.getBytes(column)
            })) } } }
        override fun <T> transaction(body: () -> T): T = body()
        private fun bind(ps: java.sql.PreparedStatement, args: List<Any?>) = args.forEachIndexed { i, a ->
            when (a) { null -> ps.setObject(i + 1, null); is Long -> ps.setLong(i + 1, a); is Int -> ps.setLong(i + 1, a.toLong()); else -> ps.setString(i + 1, a.toString()) }
        }
    }

    /** An in-memory library with its own dirty queue. */
    private class Fake : SearchSources {
        val notebooks = mutableMapOf("nb" to NotebookSearchSource("nb", "Garden Plans", 1))
        val pages = mutableMapOf("p1" to PageSearchSource("p1", "nb", "Garden Plans", 2, 1, listOf("tomatoes"), listOf("basil")))
        val books = mutableMapOf("b" to BookSearchSource("b", "Soil Science", 3, false))
        val annotations = mutableMapOf("a" to AnnotationSearchSource("a", "b", "Soil Science", "0000000002:x", 1, false, "note",
            "loam is lovely", listOf("compost thoughts"), 4))
        val starred = mutableSetOf<ReaderCollections.Target>()
        var seq = 0L
        val queue = linkedMapOf<String, Long>()
        override suspend fun libraryId() = "library"
        override suspend fun pending(limit: Int) = queue.entries.sortedBy { it.value }.take(limit).map { SearchInvalidation.Dirty(it.value, it.key) }
        override suspend fun pendingCount() = queue.size.toLong()
        override suspend fun acknowledge(done: List<SearchInvalidation.Dirty>) = done.forEach { if (queue[it.key] == it.seq) queue.remove(it.key) }
        override suspend fun mark(keys: Collection<String>) = keys.forEach { queue[it] = ++seq }
        override suspend fun markAll() = mark(notebooks.keys.map { "notebook:$it" } + books.keys.map { "book:$it" })
        override suspend fun folders(ids: Collection<String>) = emptyList<com.aragonite.alexandria.core.format.NotebookRepository.FolderSearchSource>()
        override suspend fun notebookIdsInFolder(folder: String) = notebooks.values.filter { it.folderId == folder }.map { it.id }
        override suspend fun notebooks(ids: Collection<String>) = ids.mapNotNull(notebooks::get)
        override suspend fun pages(ids: Collection<String>) = ids.mapNotNull(pages::get)
        override suspend fun pageIds(notebook: String) = pages.values.filter { it.notebookId == notebook }.map { it.id }
        override suspend fun books(ids: Collection<String>) = ids.mapNotNull(books::get)
        override suspend fun annotationIds(book: String) = annotations.values.filter { it.bookId == book }.map { it.id }
        override suspend fun annotations(ids: Collection<String>) = ids.mapNotNull(annotations::get)
        override suspend fun membershipTarget(reference: String) = ReaderCollections.Target(Kind.READER_ANNOTATION, reference)
        override suspend fun memberships(targets: List<ReaderCollections.Target>) =
            targets.associateWith { ReaderCollections.Membership(it in starred, emptyList()) }
    }

    private fun run(body: suspend (Fake, SearchIndexer, SearchIndexStore) -> Unit) = runBlocking {
        val fake = Fake()
        val index = SearchIndexStore.open(Jdbc())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val indexer = SearchIndexer(fake, index, SearchLabels("en", { "Page $it" }, { "Section $it" }), scope,
            Dispatchers.IO.limitedParallelism(1), breather = 0)
        try { indexer.start(); indexer.resume(); body(fake, indexer, index) } finally { indexer.close(); scope.cancel() }
    }
    private suspend fun SearchIndexer.settle() { poke(); delay(50); status.first { it.ready && !it.indexing && it.pending == 0L } }
    private suspend fun SearchIndexer.keys(text: String, query: SearchQuery = SearchQuery(text)) = search(query).results.map { it.doc.key }

    @Test fun firstRunIndexesEverythingWithLabelsAndContainers() = run { _, indexer, index ->
        indexer.settle()
        assertEquals(listOf("page:p1"), indexer.keys("basil"))
        assertEquals(listOf("annotation:a"), indexer.keys("compost"))
        assertEquals(listOf("annotation:a"), indexer.keys("loam"))
        assertEquals(setOf("notebook:nb", "page:p1", "book:b", "annotation:a"), (indexer.keys("garden") + indexer.keys("soil") + indexer.keys("basil") + indexer.keys("loam")).toSet())
        val page = index.get("page:p1")!!
        assertEquals("Page 1", page.locationLabel); assertEquals("Garden Plans", page.containerTitle)
        assertEquals("Section 2", index.get("annotation:a")!!.locationLabel)
    }

    @Test fun dirtyKeysUpdateDeleteAndExpand() = run { fake, indexer, _ ->
        indexer.settle()
        fake.pages["p1"] = fake.pages.getValue("p1").copy(texts = listOf("peppers"), handwriting = emptyList())
        fake.mark(listOf("page:p1")); indexer.settle()
        assertTrue(indexer.keys("basil").isEmpty()); assertEquals(listOf("page:p1"), indexer.keys("peppers"))

        // Renaming a notebook reaches its pages' container titles through expansion.
        fake.notebooks["nb"] = NotebookSearchSource("nb", "Orchard", 1)
        fake.pages["p1"] = fake.pages.getValue("p1").copy(notebookName = "Orchard")
        fake.mark(listOf("notebook:nb")); indexer.settle()
        assertEquals("Orchard", indexer.search(SearchQuery("peppers")).results.single().doc.containerTitle)

        // A star arrives as a membership key and lands on the annotation's document.
        fake.starred += ReaderCollections.Target(Kind.READER_ANNOTATION, "a")
        fake.mark(listOf("member:a")); indexer.settle()
        assertEquals(listOf("annotation:a"), indexer.keys("", SearchQuery(starredOnly = true)))

        // A deleted book removes the book and, via expansion, its annotations.
        fake.books.clear(); fake.annotations.clear()
        fake.mark(listOf("book:b")); indexer.settle()
        assertTrue(indexer.keys("soil").isEmpty()); assertTrue(indexer.keys("compost").isEmpty())
    }

    @Test fun rebuildStartsOverFromTheLibrary() = run { fake, indexer, index ->
        indexer.settle()
        fake.pages["p2"] = PageSearchSource("p2", "nb", "Garden Plans", 5, 2, listOf("squash"))
        indexer.rebuild(); indexer.settle()
        assertEquals(listOf("page:p2"), indexer.keys("squash"))
        assertEquals(4L + 1, index.count())
    }
}
