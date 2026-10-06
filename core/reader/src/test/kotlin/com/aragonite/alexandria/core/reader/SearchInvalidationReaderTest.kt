package com.aragonite.alexandria.core.reader

import com.aragonite.alexandria.core.format.search.SearchInvalidation
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

/** The reader half of the search triggers, on the real reader schema and through sync ingress. */
class SearchInvalidationReaderTest {
    @get:Rule val temp = TemporaryFolder()
    private suspend fun Library.install() = onWriter {
        // Minimal writer tables: this harness has no SQLDelight writer schema.
        for (sql in listOf("CREATE TABLE IF NOT EXISTS folder(id TEXT PRIMARY KEY, name TEXT, parent_folder_id TEXT, deleted_at INTEGER)",
            "CREATE TABLE IF NOT EXISTS notebook(id TEXT PRIMARY KEY, name TEXT, folder_id TEXT, deleted_at INTEGER)",
            "CREATE TABLE IF NOT EXISTS page(id TEXT PRIMARY KEY, notebook_id TEXT, sort_order INTEGER, deleted_at INTEGER)",
            "CREATE TABLE IF NOT EXISTS text_box(id TEXT PRIMARY KEY, page_id TEXT, text TEXT, deleted_at INTEGER)",
            "CREATE TABLE IF NOT EXISTS page_text_from_server(id TEXT PRIMARY KEY, text TEXT, deleted_at INTEGER)",
            "CREATE TABLE IF NOT EXISTS page_text_from_client(id TEXT PRIMARY KEY, text TEXT, deleted_at INTEGER)")) db.execute(sql)
        SearchInvalidation.install(db)
    }
    private suspend fun Library.drain() = onWriter {
        SearchInvalidation.pending(db, 1000).also { SearchInvalidation.acknowledge(db, it) }.map { it.key }.toSet()
    }

    @Test fun readerCommandsAndSyncAppliesQueueBooksAnnotationsAndMemberships() = runBlocking<Unit> {
        Library(File(temp.root, "a.db")).use { a -> Library(File(temp.root, "b.db"), Library.B).use { b ->
            a.install(); b.install(); b.enable()
            a.annotation()
            val book = a.s.books.list().single().book.id
            assertEquals(setOf("book:$book", "annotation:n"), a.drain())
            a.s.state.saveRecognition("ocr", "n", a.s.projections.read("n")!!.inputHash!!, "fixture", null, "en", "ready", "Pancakes")
            assertEquals(setOf("annotation:n"), a.drain())
            a.s.books.rename("rename", book, "Breakfast")
            assertEquals(setOf("book:$book"), a.drain())
            val tag = a.s.collections.createTag("tag", "Food")
            assertEquals(emptySet(), a.drain()) // a bare tag changes no document
            a.s.collections.setMember("member", ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION, "n"), tag, true)
            val member = ReaderCollections.membershipId(ReaderCollections.targetId(ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION, "n")), tag)
            assertEquals(setOf("member:$member"), a.drain())
            a.s.setDeleted("delete", LifecycleTarget.ANNOTATION, "n", true)
            assertEquals(setOf("annotation:n"), a.drain())

            b.receive(a.ops())
            assertEquals(setOf("book:$book", "annotation:n", "member:$member"), b.drain())
        } }
    }
}
