package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.format.FolderCard
import com.aragonite.alexandria.core.format.NotebookCard

/** A single Library grid entry: a folder (rendered first) or a notebook. */
sealed interface LibraryItem {
    data class Folder(val card: FolderCard) : LibraryItem
    data class Notebook(val card: NotebookCard) : LibraryItem
}
