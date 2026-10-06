package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.core.format.SearchSnippet
import com.aragonite.alexandria.core.format.SnippetExtractor
import com.aragonite.alexandria.core.format.TextFold
import com.aragonite.alexandria.core.format.search.SearchDoc
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.format.search.SearchQuery

// pattern: Functional Core
/** Filters and presentation for Global Search, free of Views so they are unit-tested. */
internal object GlobalSearchLogic {
    enum class Kind { ALL, NOTES, READING, ANNOTATIONS, HIGHLIGHTS, BOOKS }
    /** [folder]: only items directly in this notebook folder ("" = the root); null = everywhere. */
    data class Filters(val text: String = "", val kind: Kind = Kind.ALL, val tag: String? = null, val starred: Boolean = false,
                       val folder: String? = null, val source: SearchQuery.Source = SearchQuery.Source.ALL,
                       val subfolders: Boolean = false)
    /** Where the dialog starts: the shelf it was opened from, and the folder shown there (if any). */
    data class Preset(val kind: Kind, val folder: String? = null)

    fun start(preset: Preset, text: String = "") = Filters(text, preset.kind, folder = preset.folder)
    /** Typed-versus-handwriting only means something for notebook content. */
    fun sourceApplies(kind: Kind) = kind == Kind.ALL || kind == Kind.NOTES

    const val MIN_QUERY = 2

    /** Null: nothing to ask yet (too-short text and no filter that narrows by itself). */
    fun query(f: Filters): SearchQuery? {
        val text = f.text.trim()
        if (text.length < MIN_QUERY && f.tag == null && !f.starred) return null
        val (kinds, subkinds) = when (f.kind) {
            Kind.ALL -> emptySet<SearchDocKind>() to emptySet<String>()
            Kind.NOTES -> setOf(SearchDocKind.FOLDER, SearchDocKind.NOTEBOOK, SearchDocKind.PAGE) to emptySet()
            Kind.READING -> setOf(SearchDocKind.BOOK, SearchDocKind.ANNOTATION) to emptySet()
            Kind.ANNOTATIONS -> setOf(SearchDocKind.ANNOTATION) to emptySet()
            Kind.HIGHLIGHTS -> setOf(SearchDocKind.ANNOTATION) to setOf("highlight")
            Kind.BOOKS -> setOf(SearchDocKind.BOOK) to emptySet()
        }
        return SearchQuery(if (text.length < MIN_QUERY) "" else text, kinds, subkinds, f.tag, f.starred, folderId = f.folder, subfolders = f.folder != null && f.subfolders,
            source = if (sourceApplies(f.kind)) f.source else SearchQuery.Source.ALL)
    }

    /** What "Show on Shelf" puts on each shelf: notebook-side folders and notebooks, and books. */
    data class ShelfMatches(val folders: Set<String>, val notebooks: Set<String>, val books: Set<String>) {
        val hasNotebooks get() = folders.isNotEmpty() || notebooks.isNotEmpty()
    }

    fun shelfMatches(docs: List<SearchDoc>) = ShelfMatches(
        docs.filter { it.kind == SearchDocKind.FOLDER }.map { it.itemId }.toSet(),
        docs.mapNotNull { when (it.kind) { SearchDocKind.NOTEBOOK -> it.itemId; SearchDocKind.PAGE -> it.containerId; else -> null } }.toSet(),
        docs.mapNotNull { when (it.kind) { SearchDocKind.BOOK -> it.itemId; SearchDocKind.ANNOTATION -> it.containerId; else -> null } }.toSet())

    /** Where the result lives, e.g. "Garden Plans · Page 3". */
    fun place(d: SearchDoc): String = listOf(d.containerTitle, d.locationLabel).filter { it.isNotBlank() }.joinToString(" · ")

    /** The line that explains the hit: the matching field around the first matching term. */
    fun snippet(d: SearchDoc, text: String): SearchSnippet {
        val terms = TextFold.terms(text)
        val fields = listOf(d.body, d.ink, d.quote, d.title).filter { it.isNotBlank() }
        for (field in fields) {
            val folded = TextFold.fold(field)
            // Folding can change lengths (ligatures); only trust offsets when it did not.
            for (term in terms) {
                val at = folded.indexOf(term)
                if (at >= 0 && folded.length == field.length) return SnippetExtractor.extract(field, field.substring(at, at + term.length))
            }
        }
        return SnippetExtractor.extract(fields.firstOrNull().orEmpty(), "")
    }
}
