package com.aragonite.alexandria.core.format.search

import io.rhizome.sqlite.SqliteHandle
import io.rhizome.sqlite.SqliteRow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/** Real BEGIN/COMMIT over one JDBC connection, like the app's SupportSqliteHandle. */
internal class TxHandle(private val c: Connection) : SqliteHandle {
    private var depth = 0
    override fun execute(sql: String, args: List<Any?>) { c.prepareStatement(sql).use { bind(it, args); it.execute() } }
    override fun <T> query(sql: String, args: List<Any?>, map: (SqliteRow) -> T): List<T> =
        c.prepareStatement(sql).use { ps -> bind(ps, args); ps.executeQuery().use { rs ->
            val out = ArrayList<T>()
            while (rs.next()) out += map(object : SqliteRow {
                override fun getString(column: String): String? = rs.getString(column)
                override fun getLong(column: String): Long? = rs.getLong(column).let { if (rs.wasNull()) null else it }
                override fun getDouble(column: String): Double? = rs.getDouble(column).let { if (rs.wasNull()) null else it }
                override fun getBlob(column: String): ByteArray? = rs.getBytes(column)
            })
            out
        } }
    override fun <T> transaction(body: () -> T): T {
        if (depth++ > 0) try { return body() } finally { depth-- }
        c.autoCommit = false
        try { return body().also { c.commit() } } catch (e: Throwable) { c.rollback(); throw e }
        finally { c.autoCommit = true; depth-- }
    }
    private fun bind(ps: java.sql.PreparedStatement, args: List<Any?>) = args.forEachIndexed { i, a ->
        when (a) { null -> ps.setObject(i + 1, null); is String -> ps.setString(i + 1, a); is Long -> ps.setLong(i + 1, a)
            is Int -> ps.setLong(i + 1, a.toLong()); is ByteArray -> ps.setBytes(i + 1, a); else -> error("Unsupported $a") }
    }
}

class SearchIndexStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun handle(file: File = File(temp.root, "index.db")) = TxHandle(DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}"))
    private fun bothModes(body: (SearchIndexStore) -> Unit) {
        val fts = SearchIndexStore.open(handle(File(temp.root, "fts.db")))
        assertEquals(SearchIndexStore.Mode.FTS4_UNICODE61, fts.mode)
        body(fts)
        val like = SearchIndexStore.open(handle(File(temp.root, "like.db")), allowFts = false)
        assertEquals(SearchIndexStore.Mode.LIKE, like.mode)
        body(like)
    }
    private fun doc(kind: SearchDocKind, id: String, title: String = "", body: String = "", quote: String = "", created: Long = 1,
                    subkind: String = "", starred: Boolean = false, tags: Set<String> = emptySet(), container: String? = "book-1") =
        SearchDoc(kind, id, container, "Container", "Page 1", id, created, "sig-$id", title, body, quote, subkind, starred, tags)
    private fun keys(page: SearchPage) = page.results.map { it.doc.key }

    @Test fun foldedPrefixSearchRanksTitleThenQuoteThenBody() = bothModes { s ->
        s.upsert(listOf(
            doc(SearchDocKind.PAGE, "body", body = "a crème brûlée recipe", created = 3),
            doc(SearchDocKind.ANNOTATION, "quote", quote = "Crèmes and custards", created = 2, subkind = "highlight"),
            doc(SearchDocKind.NOTEBOOK, "title", title = "CREME notebook", created = 1),
            doc(SearchDocKind.PAGE, "other", body = "pancakes", created = 9)))
        assertEquals(listOf("notebook:title", "annotation:quote", "page:body"), keys(s.search(SearchQuery("crem"))))
        assertEquals(listOf("page:body"), keys(s.search(SearchQuery("Crème brû"))))
        assertTrue(s.search(SearchQuery("crème waffle")).results.isEmpty())
    }

    @Test fun userTextNeverBecomesQuerySyntax() = bothModes { s ->
        s.upsert(listOf(doc(SearchDocKind.PAGE, "p", body = "100% of the_plan \"quoted\" OR not -minus * star")))
        for (q in listOf("100%", "the_plan", "\"quoted", "OR not", "-minus", "* star", "NEAR")) {
            runCatching { s.search(SearchQuery(q)) }.onFailure { fail("$q threw ${it.message}") }
        }
        assertEquals(1, s.search(SearchQuery("100%")).results.size)
        assertEquals(1, s.search(SearchQuery("-minus")).results.size)
        assertTrue(s.search(SearchQuery("pl%n")).results.isEmpty())
    }

    @Test fun filtersCombineWithTextAndRecency() = bothModes { s ->
        s.upsert(listOf(
            doc(SearchDocKind.ANNOTATION, "hl", quote = "tea", subkind = "highlight", tags = setOf("t1"), created = 5),
            doc(SearchDocKind.ANNOTATION, "note", body = "tea", subkind = "note", starred = true, created = 6),
            doc(SearchDocKind.PAGE, "page", body = "tea", starred = true, tags = setOf("t1"), created = 7, container = "nb"),
            doc(SearchDocKind.BOOK, "book", title = "Tea book", created = 8, container = null)))
        assertEquals(listOf("page:page", "annotation:note"), keys(s.search(SearchQuery(starredOnly = true))))
        assertEquals(setOf("annotation:hl", "page:page"), keys(s.search(SearchQuery("tea", tag = "t1"))).toSet())
        assertEquals(listOf("annotation:note"), keys(s.search(SearchQuery("tea", kinds = setOf(SearchDocKind.ANNOTATION), subkinds = setOf("note")))))
        assertEquals(listOf("page:page"), keys(s.search(SearchQuery("tea", containerId = "nb"))))
        assertEquals(setOf("t1"), s.get("page:page")!!.tags)
        // Re-upserting replaces tags and star, never duplicates.
        s.upsert(listOf(doc(SearchDocKind.PAGE, "page", body = "tea", tags = setOf("t2"), created = 7, container = "nb")))
        assertEquals(setOf("annotation:hl"), keys(s.search(SearchQuery("tea", tag = "t1"))).toSet())
        assertEquals(4L, s.count())
    }

    @Test fun pagesAreCompleteAndStableForRankedAndRecentListings() = bothModes { s ->
        s.upsert((0 until 45).map { doc(SearchDocKind.PAGE, "p%02d".format(it), body = if (it % 2 == 0) "ink ink" else "ink", created = (it % 7).toLong()) })
        for (query in listOf(SearchQuery("ink"), SearchQuery())) {
            val seen = mutableListOf<String>(); var cursor: String? = null
            do { val page = s.search(query, cursor, 20); seen += keys(page); cursor = page.next } while (cursor != null)
            assertEquals(45, seen.size); assertEquals(45, seen.toSet().size)
            assertEquals(keys(s.search(query, null, 100)), seen)
        }
    }

    @Test fun deletesSignaturesAndSweepKeys() = bothModes { s ->
        s.upsert(listOf(doc(SearchDocKind.PAGE, "a", body = "x y"), doc(SearchDocKind.PAGE, "b", body = "x"), doc(SearchDocKind.BOOK, "c", title = "x")))
        assertEquals(mapOf("page:a" to "sig-a", "page:b" to "sig-b"), s.signatures(listOf("page:a", "page:b", "page:zzz")))
        assertEquals(listOf("page:a", "page:b"), s.keys(SearchDocKind.PAGE))
        assertEquals(listOf("page:b"), s.keys(SearchDocKind.PAGE, after = "page:a"))
        s.delete(listOf("page:a"))
        assertEquals(listOf("page:b", "book:c"), keys(s.search(SearchQuery("x"))).sorted().reversed())
        s.clear(); assertEquals(0L, s.count()); assertTrue(s.search(SearchQuery("x")).results.isEmpty())
    }

    @Test fun modeAndDocsPersistAndASchemaBumpStartsEmpty() {
        val file = File(temp.root, "persist.db")
        SearchIndexStore.open(handle(file)).also { it.upsert(listOf(doc(SearchDocKind.PAGE, "a", body = "kept"))); it.setMeta("built", "yes") }
        SearchIndexStore.open(handle(file)).also {
            assertEquals(SearchIndexStore.Mode.FTS4_UNICODE61, it.mode)
            assertEquals(1, it.search(SearchQuery("kept")).results.size); assertEquals("yes", it.meta("built"))
        }
        handle(file).execute("UPDATE meta SET value='0' WHERE name='schema'")
        SearchIndexStore.open(handle(file)).also { assertEquals(0L, it.count()); assertNull(it.meta("built")) }
    }

    @Test fun listingsGroupByContainerInReadingOrderOrByRecency() = bothModes { s ->
        fun a(id: String, book: String, title: String, order: String, created: Long, tags: Set<String> = emptySet(), sub: String = "note") =
            SearchDoc(SearchDocKind.ANNOTATION, id, book, title, "", order, created, "", subkind = sub, tags = tags)
        s.upsert(listOf(a("z", "b2", "Apples", "2", 1), a("y", "b2", "Apples", "1", 2, setOf("t")), a("x", "b1", "Bees", "1", 3, sub = "highlight"),
            doc(SearchDocKind.PAGE, "p", body = "not an annotation")))
        val annotations = SearchQuery(kinds = setOf(SearchDocKind.ANNOTATION))
        assertEquals(listOf("annotation:y", "annotation:z", "annotation:x"), keys(s.list(annotations, SearchIndexStore.Order.BY_CONTAINER)))
        assertEquals(listOf("annotation:x", "annotation:y", "annotation:z"), keys(s.list(annotations, SearchIndexStore.Order.RECENT)))
        assertEquals(listOf("annotation:z", "annotation:x"), keys(s.list(annotations.copy(untagged = true), SearchIndexStore.Order.BY_CONTAINER)))
        assertEquals(listOf("annotation:x"), keys(s.list(annotations.copy(subkinds = setOf("highlight")), SearchIndexStore.Order.RECENT)))
        val first = s.list(annotations, SearchIndexStore.Order.BY_CONTAINER, limit = 2)
        assertEquals(listOf("annotation:x"), keys(s.list(annotations, SearchIndexStore.Order.BY_CONTAINER, first.next, 2)))
    }

    @Test fun outlinesNameTheChapterContainingASection() = bothModes { s ->
        assertNull(s.chapter("b", 3))
        assertTrue(s.setOutline("b", listOf(5 to "Two", 0 to "One\tTabbed")))
        assertFalse(s.setOutline("b", listOf(0 to "One\tTabbed", 5 to "Two")))
        assertEquals("One Tabbed", s.chapter("b", 4)); assertEquals("Two", s.chapter("b", 9))
        assertTrue(s.setOutline("b", listOf(2 to "Later")))
        assertNull(s.chapter("b", 1)); assertEquals("Later", s.chapter("b", 2))
    }

    @Test fun folderScopeAndTypedVersusHandwritingSources() = bothModes { s ->
        s.upsert(listOf(
            doc(SearchDocKind.PAGE, "typed", body = "orchard plans").copy(folderId = "garden"),
            doc(SearchDocKind.PAGE, "written").copy(folderId = "garden", ink = "orchard sketch"),
            doc(SearchDocKind.PAGE, "root", body = "orchard notes"),
            doc(SearchDocKind.FOLDER, "garden", title = "Orchard Folder").copy(folderId = null)))
        assertEquals(setOf("page:typed", "page:written", "page:root", "folder:garden"), keys(s.search(SearchQuery("orchard"))).toSet())
        assertEquals(setOf("page:typed", "page:written"), keys(s.search(SearchQuery("orchard", folderId = "garden"))).toSet())
        assertEquals(setOf("page:root", "folder:garden"), keys(s.search(SearchQuery("orchard", folderId = ""))).toSet())
        assertEquals(setOf("page:typed", "page:root", "folder:garden"), keys(s.search(SearchQuery("orchard", source = SearchQuery.Source.TYPED))).toSet())
        assertEquals(listOf("page:written"), keys(s.search(SearchQuery("orchard", source = SearchQuery.Source.HANDWRITING))))
        // Every term must match inside the chosen source.
        assertTrue(s.search(SearchQuery("orchard plans", source = SearchQuery.Source.HANDWRITING)).results.isEmpty())
        assertEquals("orchard sketch", s.get("page:written")!!.ink)
        assertEquals("garden", s.get("page:written")!!.folderId)
    }

    @Test fun folderScopeCanIncludeEverySubfolder() = bothModes { s ->
        s.upsert(listOf(
            doc(SearchDocKind.FOLDER, "garden", title = "Garden"),
            doc(SearchDocKind.FOLDER, "beds", title = "Beds").copy(folderId = "garden"),
            doc(SearchDocKind.FOLDER, "east", title = "East").copy(folderId = "beds"),
            doc(SearchDocKind.PAGE, "top", body = "kale").copy(folderId = "garden"),
            doc(SearchDocKind.PAGE, "deep", body = "kale").copy(folderId = "east"),
            doc(SearchDocKind.FOLDER, "kitchen", title = "Kitchen"),
            doc(SearchDocKind.PAGE, "elsewhere", body = "kale").copy(folderId = "kitchen")))
        assertEquals(setOf("page:top"), keys(s.search(SearchQuery("kale", folderId = "garden"))).toSet())
        assertEquals(setOf("page:top", "page:deep"), keys(s.search(SearchQuery("kale", folderId = "garden", subfolders = true))).toSet())
        assertEquals(setOf("folder:beds", "folder:east"), keys(s.list(SearchQuery(kinds = setOf(SearchDocKind.FOLDER), folderId = "garden", subfolders = true),
            SearchIndexStore.Order.RECENT)).toSet())
        assertEquals(3, s.search(SearchQuery("kale", folderId = "", subfolders = true)).results.size)
    }
}
