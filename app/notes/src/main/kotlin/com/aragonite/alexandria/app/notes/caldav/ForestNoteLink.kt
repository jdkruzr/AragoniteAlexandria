package com.aragonite.alexandria.app.notes.caldav

import java.net.URLEncoder

/**
 * Pure builder + parser for ForestNote task links. Two forms:
 *
 *  - **Native** `alexandria://notebook/{notebookId}/page/{pageId}` — the
 *    authoritative deep link. FN owns this format (UltraBridge stores it
 *    opaquely as `X-FORESTNOTE-NATIVE-URL`), and the inbound scheme handler
 *    parses it back via [parse].
 *  - **Web** `{syncServerBase}/files/forestnote?notebook=…&page=…` — the
 *    clickable https link to the UltraBridge web UI for the source page.
 *
 * No Android dependencies — fully unit-testable. [parse] never throws; any
 * malformed/foreign URI yields null so the deep-link handler can ignore it.
 */
object ForestNoteLink {

    private const val SCHEME = "alexandria"
    private const val HOST = "notebook"
    private const val PAGE_SEGMENT = "page"
    private const val NATIVE_PREFIX = "$SCHEME://$HOST/"

    data class Target(val notebookId: String, val pageId: String)

    /** `alexandria://notebook/{notebookId}/page/{pageId}`. Ids are URL-safe ULIDs, emitted raw. */
    fun native(notebookId: String, pageId: String): String =
        "$NATIVE_PREFIX$notebookId/$PAGE_SEGMENT/$pageId"

    /**
     * `{base}/files/forestnote?notebook={enc}&page={enc}`. Returns null when
     * [syncServerBase] is blank (no UltraBridge configured → no resolvable link).
     */
    fun web(syncServerBase: String, notebookId: String, pageId: String): String? {
        val base = syncServerBase.trim().trimEnd('/')
        if (base.isEmpty()) return null
        return "$base/files/forestnote?notebook=${enc(notebookId)}&page=${enc(pageId)}"
    }

    /**
     * Parse a native `alexandria://notebook/{nb}/page/{pg}` link back to its ids.
     * Returns null for anything that isn't exactly that shape (wrong scheme/host,
     * missing or blank segments, extra path). Never throws.
     */
    fun parse(uri: String): Target? {
        if (!uri.startsWith(NATIVE_PREFIX)) return null
        val rest = uri.substring(NATIVE_PREFIX.length)
        val parts = rest.split("/")
        if (parts.size != 3) return null
        val (notebookId, pageMarker, pageId) = parts
        if (pageMarker != PAGE_SEGMENT) return null
        if (notebookId.isBlank() || pageId.isBlank()) return null
        return Target(notebookId, pageId)
    }

    data class AnnotationTarget(val bookId: String, val annotationId: String)
    private const val BOOK_PREFIX = "$SCHEME://book/"

    /** `alexandria://book/{bookDigest}/annotation/{annotationId}`; the annotation id is URL-encoded. */
    fun annotation(bookId: String, annotationId: String): String =
        "$BOOK_PREFIX$bookId/annotation/${enc(annotationId).replace("+", "%20")}"

    /** Parse [annotation] links; null for anything else. Never throws. */
    fun parseAnnotation(uri: String): AnnotationTarget? = runCatching {
        if (!uri.startsWith(BOOK_PREFIX)) return null
        val parts = uri.substring(BOOK_PREFIX.length).split("/")
        if (parts.size != 3 || parts[1] != "annotation") return null
        val book = parts[0]; val annotation = java.net.URLDecoder.decode(parts[2], "UTF-8")
        if (!Regex("[0-9a-f]{64}").matches(book) || annotation.isBlank() || annotation.length > 512) return null
        AnnotationTarget(book, annotation)
    }.getOrNull()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
