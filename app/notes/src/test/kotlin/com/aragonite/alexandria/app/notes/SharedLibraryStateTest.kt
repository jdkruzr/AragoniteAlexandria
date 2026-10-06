package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.reader.*
import org.junit.Test
import kotlin.test.*

class SharedLibraryStateTest {
    private val book=BookSnapshot(BookRecord("a".repeat(64),100,"application/epub+zip",VersionedJson("""{"version":1,"title":"CAFÉ Atlas"}""")),null,false,true)
    @Test fun titlesUseUserNames() {
        assertEquals("CAFÉ Atlas",SharedBookPresentation.title(book))
        assertEquals("Renamed",SharedBookPresentation.title(book.copy(displayTitle="Renamed")))
        assertEquals("Untitled Book",SharedBookPresentation.title(book.copy(book=book.book.copy(metadata=VersionedJson("{\"version\":1}")))))
    }
    @Test fun shelfSwitchRetainsIndependentPlacesWithoutAnEditorCommand() {
        val state=SharedLibraryState();state.trash=true;state.bookScroll=120;state.notebooks=LibraryBrowsePosition("folder",9,-15)
        state.shelf=SharedLibraryState.Shelf.NOTEBOOKS;state.shelf=SharedLibraryState.Shelf.BOOKS
        assertTrue(state.trash);assertEquals(120,state.bookScroll);assertEquals(LibraryBrowsePosition("folder",9,-15),state.notebooks)
    }
}
