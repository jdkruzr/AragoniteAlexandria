package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Filters
import com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Kind
import com.aragonite.alexandria.core.format.search.SearchDoc
import com.aragonite.alexandria.core.format.search.SearchDocKind
import org.junit.Assert.*
import org.junit.Test

class GlobalSearchLogicTest {
    @Test fun shortTextWaitsUnlessAFilterNarrowsByItself() {
        assertNull(GlobalSearchLogic.query(Filters("a")))
        assertEquals("", GlobalSearchLogic.query(Filters("a", starred = true))!!.text)
        assertEquals("t1", GlobalSearchLogic.query(Filters(tag = "t1"))!!.tag)
        assertEquals("ab", GlobalSearchLogic.query(Filters(" ab "))!!.text)
    }

    @Test fun kindsMapToDocumentKinds() {
        val notes = GlobalSearchLogic.query(Filters("ink", Kind.NOTES))!!
        assertEquals(setOf(SearchDocKind.FOLDER, SearchDocKind.NOTEBOOK, SearchDocKind.PAGE), notes.kinds)
        val highlights = GlobalSearchLogic.query(Filters("ink", Kind.HIGHLIGHTS))!!
        assertEquals(setOf(SearchDocKind.ANNOTATION), highlights.kinds); assertEquals(setOf("highlight"), highlights.subkinds)
        assertTrue(GlobalSearchLogic.query(Filters("ink"))!!.kinds.isEmpty())
    }

    @Test fun snippetsFindAccentedMatchesAndPlacesJoinContext() {
        val d = SearchDoc(SearchDocKind.PAGE, "p", "nb", "Garden Plans", "Page 3", "", 0, "", body = "We planted the crème fraîche herbs")
        val s = GlobalSearchLogic.snippet(d, "creme")
        assertEquals("crème", s.text.substring(s.matchStart, s.matchEnd))
        assertEquals("Garden Plans · Page 3", GlobalSearchLogic.place(d))
        assertEquals("Garden Plans", GlobalSearchLogic.place(d.copy(locationLabel = "")))
    }

    @Test fun presetsScopeToTheShelfAndFolderTheDialogOpenedFrom() {
        val notes = GlobalSearchLogic.query(GlobalSearchLogic.start(GlobalSearchLogic.Preset(Kind.NOTES, folder = "f1"), "ink"))!!
        assertEquals(setOf(SearchDocKind.FOLDER, SearchDocKind.NOTEBOOK, SearchDocKind.PAGE), notes.kinds)
        assertEquals("f1", notes.folderId); assertFalse(notes.subfolders)
        assertTrue(GlobalSearchLogic.query(Filters("ink", Kind.NOTES, folder = "f1", subfolders = true))!!.subfolders)
        assertFalse("Subfolders mean nothing without a folder", GlobalSearchLogic.query(Filters("ink", subfolders = true))!!.subfolders)
        val reading = GlobalSearchLogic.query(GlobalSearchLogic.start(GlobalSearchLogic.Preset(Kind.READING), "ink"))!!
        assertEquals(setOf(SearchDocKind.BOOK, SearchDocKind.ANNOTATION), reading.kinds); assertNull(reading.folderId)
        // Source only applies to notebook content.
        val typed = Filters("ink", Kind.READING, source = com.aragonite.alexandria.core.format.search.SearchQuery.Source.TYPED)
        assertEquals(com.aragonite.alexandria.core.format.search.SearchQuery.Source.ALL, GlobalSearchLogic.query(typed)!!.source)
    }

    @Test fun shelfMatchesCollectNotebooksFromPagesAndBooksFromAnnotations() {
        fun d(kind: SearchDocKind, id: String, container: String? = null) = SearchDoc(kind, id, container, "", "", "", 0, "")
        val m = GlobalSearchLogic.shelfMatches(listOf(d(SearchDocKind.FOLDER, "f"), d(SearchDocKind.NOTEBOOK, "n1"),
            d(SearchDocKind.PAGE, "p", "n2"), d(SearchDocKind.BOOK, "b1"), d(SearchDocKind.ANNOTATION, "a", "b2")))
        assertEquals(GlobalSearchLogic.ShelfMatches(setOf("f"), setOf("n1", "n2"), setOf("b1", "b2")), m)
        assertTrue(m.hasNotebooks)
    }
}
