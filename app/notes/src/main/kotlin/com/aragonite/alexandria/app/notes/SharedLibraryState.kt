package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.reader.BookSnapshot
import kotlinx.serialization.json.*

/** UI state only. Switching shelves never changes the active notebook or reader position. */
internal class SharedLibraryState {
    var notebookCreation: PendingNotebookCreation? = null
    enum class Shelf { NOTEBOOKS, BOOKS }
    var shelf=Shelf.BOOKS
    var trash=false
    var bookScroll=0
    var bookItem=0
    var bookRows=0
    var notebooks=LibraryBrowsePosition()
}

data class LibraryBrowsePosition(val folder:String?=null,val item:Int=0,val offset:Int=0)

internal object SharedBookPresentation {
    fun title(book:BookSnapshot):String=(book.displayTitle ?: runCatching {
        Json.parseToJsonElement(book.book.metadata.raw).jsonObject["title"]?.jsonPrimitive?.content
    }.getOrNull() ?: "Untitled Book").take(4096)
}
