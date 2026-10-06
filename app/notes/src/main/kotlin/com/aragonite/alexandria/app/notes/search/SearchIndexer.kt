package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.app.notes.AnnotationSearchSource
import com.aragonite.alexandria.app.notes.BookSearchSource
import com.aragonite.alexandria.core.format.NotebookRepository.NotebookSearchSource
import com.aragonite.alexandria.core.format.NotebookRepository.PageSearchSource
import com.aragonite.alexandria.core.format.search.*
import com.aragonite.alexandria.core.reader.ReaderCollections
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

/** Library-side reads and the dirty queue, all on the library's own writer thread. */
internal interface SearchSources {
    suspend fun libraryId(): String
    suspend fun pending(limit: Int): List<SearchInvalidation.Dirty>
    suspend fun pendingCount(): Long
    suspend fun acknowledge(done: List<SearchInvalidation.Dirty>)
    suspend fun mark(keys: Collection<String>)
    suspend fun markAll()
    suspend fun folders(ids: Collection<String>): List<com.aragonite.alexandria.core.format.NotebookRepository.FolderSearchSource>
    suspend fun notebookIdsInFolder(folder: String): List<String>
    suspend fun notebooks(ids: Collection<String>): List<NotebookSearchSource>
    suspend fun pages(ids: Collection<String>): List<PageSearchSource>
    suspend fun pageIds(notebook: String): List<String>
    suspend fun books(ids: Collection<String>): List<BookSearchSource>
    suspend fun annotationIds(book: String): List<String>
    suspend fun annotations(ids: Collection<String>): List<AnnotationSearchSource>
    suspend fun membershipTarget(reference: String): ReaderCollections.Target?
    suspend fun memberships(targets: List<ReaderCollections.Target>): Map<ReaderCollections.Target, ReaderCollections.Membership>
}

/** Localized location labels baked into documents; a locale change rebuilds the index. */
internal class SearchLabels(val locale: String, val page: (Int) -> String, val section: (Int) -> String)

/**
 * Drains the library's `search_dirty` queue into the local [SearchIndexStore] (C2c). Library
 * reads go through [sources] in small batches so pen saves never wait long behind indexing;
 * index writes and queries run on [indexDispatcher], the index file's only thread. Paused with
 * the rest of the reader work while no host is in the foreground.
 */
internal class SearchIndexer(
    private val sources: SearchSources,
    private val index: SearchIndexStore,
    private val labels: SearchLabels,
    private val scope: CoroutineScope,
    private val indexDispatcher: CoroutineDispatcher,
    private val batch: Int = 16,
    private val breather: Long = 40,
) {
    data class Status(val pending: Long, val indexing: Boolean, val ready: Boolean, val mode: SearchIndexStore.Mode)

    companion object { const val VERSION = 1 }

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val resumed = MutableStateFlow(false)
    private val mutableStatus = MutableStateFlow(Status(0, false, false, index.mode))
    val status: StateFlow<Status> = mutableStatus.asStateFlow()
    private var job: Job? = null

    @Synchronized fun start() {
        if (job != null) return
        job = scope.launch {
            prepare()
            while (isActive) {
                resumed.first { it }
                val work = sources.pending(batch)
                if (work.isEmpty()) {
                    mutableStatus.update { it.copy(pending = 0, indexing = false, ready = true) }
                    wake.receive(); continue
                }
                mutableStatus.update { it.copy(indexing = true) }
                try { process(work.map { it.key }) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    android.util.Log.w("SearchIndexer", "batch failed; retrying keys one at a time", e)
                    for (item in work) runCatching { process(listOf(item.key)) }
                        .onFailure { android.util.Log.w("SearchIndexer", "dropping ${item.key}", it) }
                }
                sources.acknowledge(work)
                val left = sources.pendingCount()
                mutableStatus.update { it.copy(pending = left) }
                delay(breather)
            }
        }
    }

    fun poke() { wake.trySend(Unit) }
    fun resume() { resumed.value = true; poke() }
    fun pause() { resumed.value = false }

    /** Settings → Rebuild Search Index: start again from the library. */
    suspend fun rebuild() {
        withContext(indexDispatcher) { index.clear() }
        mutableStatus.update { it.copy(ready = false) }
        sources.markAll(); poke()
    }

    suspend fun search(query: SearchQuery, cursor: String? = null, limit: Int = 20): SearchPage =
        withContext(indexDispatcher) { index.search(query, cursor, limit) }

    /** Chapter starts reported by the reader; a change relabels that book's annotations. */
    suspend fun setOutline(book: String, sections: List<Pair<Int, String>>) {
        if (withContext(indexDispatcher) { index.setOutline(book, sections) }) { sources.mark(listOf("book:$book")); poke() }
    }

    suspend fun list(query: SearchQuery, order: SearchIndexStore.Order, cursor: String? = null, limit: Int = 30): SearchPage =
        withContext(indexDispatcher) { index.list(query, order, cursor, limit) }

    suspend fun close() { job?.cancelAndJoin() }

    /** A different library, indexer version or language means the index describes something else. */
    private suspend fun prepare() {
        val source = "$VERSION|${sources.libraryId()}|${labels.locale}"
        val current = withContext(indexDispatcher) { index.meta("source") }
        if (current != source) {
            withContext(indexDispatcher) { index.clear() }
            sources.markAll()
            withContext(indexDispatcher) { index.setMeta("source", source) }
        }
    }

    private fun ids(keys: List<String>, kind: String) = keys.filter { it.startsWith("$kind:") }.map { it.removePrefix("$kind:") }

    private suspend fun process(keys: List<String>) {
        // Expansions re-enter the queue as concrete keys; processed later in their own batches.
        val expanded = mutableSetOf<String>()
        for (folder in ids(keys, "folder")) expanded += sources.notebookIdsInFolder(folder).map { "notebook:$it" }
        for (notebook in ids(keys, "notebook")) {
            expanded += sources.pageIds(notebook).map { "page:$it" }
            expanded += withContext(indexDispatcher) { index.keysIn(notebook) }
        }
        for (book in ids(keys, "book")) {
            expanded += sources.annotationIds(book).map { "annotation:$it" }
            expanded += withContext(indexDispatcher) { index.keysIn(book) }
        }
        for (reference in ids(keys, "member")) sources.membershipTarget(reference)?.let { expanded += key(it) }
        if (expanded.isNotEmpty()) sources.mark(expanded)

        val docs = mutableListOf<SearchDoc>()
        val gone = mutableListOf<String>()
        fun <S> collect(kind: SearchDocKind, wanted: List<String>, found: List<S>, id: (S) -> String, doc: (S) -> SearchDoc) {
            val live = found.associateBy(id)
            for (w in wanted) live[w]?.let { docs += doc(it) } ?: run { gone += SearchDoc.key(kind, w) }
        }
        ids(keys, "folder").let { w -> collect(SearchDocKind.FOLDER, w, if (w.isEmpty()) emptyList() else sources.folders(w), { it.id }) {
            SearchDoc(SearchDocKind.FOLDER, it.id, null, "", "", it.name, it.createdAt, "", title = it.name, folderId = it.parentId)
        } }
        ids(keys, "notebook").let { w -> collect(SearchDocKind.NOTEBOOK, w, if (w.isEmpty()) emptyList() else sources.notebooks(w), { it.id }) {
            SearchDoc(SearchDocKind.NOTEBOOK, it.id, null, "", "", it.name, it.createdAt, "", title = it.name, folderId = it.folderId)
        } }
        ids(keys, "page").let { w -> collect(SearchDocKind.PAGE, w, if (w.isEmpty()) emptyList() else sources.pages(w), { it.id }) {
            SearchDoc(SearchDocKind.PAGE, it.id, it.notebookId, it.notebookName, labels.page(it.pageNumber),
                "%08d".format(it.pageNumber), it.createdAt, "", body = it.texts.joinToString("\n"),
                ink = it.handwriting.joinToString("\n"), folderId = it.folderId)
        } }
        ids(keys, "book").let { w -> collect(SearchDocKind.BOOK, w, if (w.isEmpty()) emptyList() else sources.books(w), { it.id }) {
            SearchDoc(SearchDocKind.BOOK, it.id, null, "", "", it.title, it.createdAt, "", title = it.title)
        } }
        val annotationSources = ids(keys, "annotation").let { w -> if (w.isEmpty()) emptyList() else sources.annotations(w) }
        val chapters = withContext(indexDispatcher) {
            annotationSources.filter { !it.pageTarget }.associate { (it.bookId to it.section) to index.chapter(it.bookId, it.section) }
        }
        ids(keys, "annotation").let { w -> collect(SearchDocKind.ANNOTATION, w, annotationSources, { it.id }) {
            SearchDoc(SearchDocKind.ANNOTATION, it.id, it.bookId, it.bookTitle,
                if (it.pageTarget) labels.page(it.section + 1) else chapters[it.bookId to it.section] ?: labels.section(it.section + 1),
                it.orderKey, it.createdAt, "",
                body = it.texts.joinToString("\n"), quote = it.quote, subkind = it.subkind)
        } }

        val targets = docs.associateBy { target(it) }
        val memberships = targets.keys.toList().chunked(64).flatMap { sources.memberships(it).entries }.associate { it.key to it.value }
        val stamped = docs.map { d ->
            val m = memberships[target(d)]
            val tagged = d.copy(starred = m?.starred == true, tags = m?.tags.orEmpty().toSet())
            tagged.copy(signature = tagged.hashCode().toUInt().toString(16))
        }
        withContext(indexDispatcher) {
            if (gone.isNotEmpty()) index.delete(gone)
            if (stamped.isNotEmpty()) index.upsert(stamped)
        }
    }

    /** Folders carry no stars or tags; their target never matches a membership. */
    private fun target(d: SearchDoc) = ReaderCollections.Target(when (d.kind) {
        SearchDocKind.FOLDER, SearchDocKind.NOTEBOOK -> ReaderCollections.Kind.NOTEBOOK
        SearchDocKind.PAGE -> ReaderCollections.Kind.NOTEBOOK_PAGE
        SearchDocKind.BOOK -> ReaderCollections.Kind.READER_BOOK
        SearchDocKind.ANNOTATION -> ReaderCollections.Kind.READER_ANNOTATION
    }, if (d.kind == SearchDocKind.FOLDER) "folder:${d.itemId}" else d.itemId)

    private fun key(t: ReaderCollections.Target) = when (t.kind) {
        ReaderCollections.Kind.NOTEBOOK -> "notebook:${t.id}"
        ReaderCollections.Kind.NOTEBOOK_PAGE -> "page:${t.id}"
        ReaderCollections.Kind.READER_BOOK -> "book:${t.id}"
        ReaderCollections.Kind.READER_ANNOTATION -> "annotation:${t.id}"
    }
}
