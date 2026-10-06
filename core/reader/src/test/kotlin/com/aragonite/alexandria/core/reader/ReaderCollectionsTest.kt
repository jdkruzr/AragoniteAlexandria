package com.aragonite.alexandria.core.reader

import com.aragonite.alexandria.core.reader.ReaderCollections.Kind
import com.aragonite.alexandria.core.reader.ReaderCollections.Target
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class ReaderCollectionsTest {
    @get:Rule val temp = TemporaryFolder()
    private val note = Target(Kind.READER_ANNOTATION, "annotation-1")
    private val page = Target(Kind.NOTEBOOK_PAGE, "page-1")
    private fun two(body: suspend (Library, Library) -> Unit) = runBlocking {
        Library(File(temp.root, "a.db")).use { a -> Library(File(temp.root, "b.db"), Library.B).use { b ->
            a.enable(); b.enable(); body(a, b)
        } }
    }
    /** Push everything pending on [from] through [to]'s ingress gate and acknowledge it. */
    private suspend fun relay(from: Library, to: Library) {
        val ops = from.ops(); if (ops.isEmpty()) return
        ops.chunked(500).forEach { to.receive(it) }; from.onWriter { from.s.sync.markAckedThrough(ops.last().opSeq) }
        assertTrue(to.s.incoming.records("quarantined").isEmpty())
        assertTrue(to.s.incoming.records("pending").isEmpty())
    }

    @Test fun offlineDevicesCreatingTheSameTagConvergeOnOneTagAndMembership() = two { a, b ->
        val work = a.s.collections.createTag("tag-a", "  Café   Notes ")
        assertEquals(work, b.s.collections.createTag("tag-b", "cafe notes"))
        a.s.collections.setMember("tag-note-a", note, work, true)
        b.s.collections.setMember("tag-note-b", note, work, true)
        b.s.collections.setStarred("star-b", page, true)
        relay(a, b); relay(b, a)
        for (side in listOf(a, b)) {
            assertEquals(1, side.s.collections.listTags().size)
            val members = side.s.collections.membershipsFor(listOf(note, page))
            assertEquals(ReaderCollections.Membership(false, listOf(work)), members[note])
            assertEquals(ReaderCollections.Membership(true, emptyList()), members[page])
            assertEquals(listOf(page), side.s.collections.targets(ReaderCollections.STARRED).targets)
        }
        // Retrying a command returns its recorded result without writing again.
        assertEquals(work, a.s.collections.createTag("tag-a", "  Café   Notes "))
        assertTrue(a.ops().isEmpty())
    }

    @Test fun untagAndRetagFollowTheLatestWriteOnBothDevices() = two { a, b ->
        val tag = a.s.collections.createTag("create", "Later")
        a.s.collections.setMember("on", note, tag, true); relay(a, b)
        b.s.collections.setMember("off", note, tag, false); relay(b, a)
        assertEquals(emptyList(), a.s.collections.membershipsFor(listOf(note)).getValue(note).tags)
        a.s.collections.setTags("again", note, setOf(tag)); relay(a, b)
        for (side in listOf(a, b)) assertEquals(listOf(tag), side.s.collections.membershipsFor(listOf(note)).getValue(note).tags)
        // Concurrent opposite toggles still converge to one answer.
        a.s.collections.setMember("a-off", note, tag, false)
        b.s.collections.setMember("b-on", note, tag, true)
        relay(a, b); relay(b, a)
        assertEquals(a.s.collections.membershipsFor(listOf(note)), b.s.collections.membershipsFor(listOf(note)))
    }

    @Test fun deletingATagTombstonesEveryMembershipAndRecreatingTheNameStartsEmpty() = two { a, b ->
        val tag = a.s.collections.createTag("create", "Bulk")
        val targets = (0 until 300).map { Target(Kind.READER_ANNOTATION, "n-$it") }
        targets.forEach { a.s.collections.setMember("on-${it.id}", it, tag, true) }
        assertEquals(256, a.s.collections.targets(tag, limit = 256).targets.size)
        relay(a, b)
        // A late membership from another device must not resurface once the tag is deleted.
        b.s.collections.setMember("late", page, tag, true)
        a.s.collections.deleteTag("delete", tag)
        a.s.collections.deleteTag("delete", tag) // retry is a no-op
        relay(a, b); relay(b, a)
        for (side in listOf(a, b)) {
            assertTrue(side.s.collections.listTags().isEmpty())
            assertTrue(side.s.collections.targets(tag).targets.isEmpty())
            assertTrue(side.s.collections.membershipsFor(listOf(page, targets.first())).values.all { it.tags.isEmpty() })
        }
        assertEquals(300, a.onWriter { a.db.query("""SELECT count(*) AS n FROM content_reference_lifecycle l JOIN content_reference r ON r.id=l.id
            WHERE r.target_anchor_id=? AND l.deleted=1""", listOf(tag)) { it.getLong("n") }.single() })
        assertFailsWith<IllegalArgumentException> { a.s.collections.setMember("dead", page, tag, true) }
        val again = a.s.collections.createTag("recreate", "bulk")
        assertNotEquals(tag, again)
        assertEquals(again, b.s.collections.createTag("recreate-b", "BULK")) // same history, same id
        assertEquals(listOf(ReaderCollections.Tag(again, "bulk")), a.s.collections.listTags())
        assertTrue(a.s.collections.targets(again).targets.isEmpty())
    }

    @Test fun renamedTagsKeepTheirIdAndNamesStayUnique() = runBlocking<Unit> {
        Library(File(temp.root, "a.db")).use { a ->
            val c = a.s.collections
            val work = c.createTag("work", "Work")
            c.setMember("tag", note, work, true)
            c.renameTag("rename", work, "Projects")
            val again = c.createTag("work-again", "work")
            assertNotEquals(work, again)
            assertEquals(listOf("Projects", "work"), c.listTags().map { it.name })
            assertFailsWith<IllegalArgumentException> { c.renameTag("clash", work, "WORK") }
            assertFailsWith<IllegalArgumentException> { c.createTag("blank", "   ") }
            assertFailsWith<IllegalArgumentException> { c.createTag("long", "x".repeat(ReaderCollections.MAX_NAME + 1)) }
            assertEquals(listOf(work), c.membershipsFor(listOf(note)).getValue(note).tags)
            assertEquals(listOf(note), c.targets(work).targets)
            // Collections leave the generic reference API's rows alone and vice versa.
            a.s.references.createAnchor("plain", "plain", VersionedJson("""{"version":1,"kind":"notebook_page","page_id":"p"}"""))
            assertEquals(2, c.listTags().size)
        }
    }
}
