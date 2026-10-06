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
        assertEquals(setOf(SearchDocKind.NOTEBOOK, SearchDocKind.PAGE), notes.kinds)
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
}
