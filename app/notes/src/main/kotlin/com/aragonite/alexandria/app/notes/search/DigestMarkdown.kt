package com.aragonite.alexandria.app.notes.search

import com.aragonite.alexandria.app.notes.caldav.ForestNoteLink
import com.aragonite.alexandria.core.format.search.SearchDoc

// pattern: Functional Core
/** One exported annotation: its index document, display tag names and, for ZIP/PDF, an image name. */
internal data class DigestEntry(val doc: SearchDoc, val tags: List<String>, val image: String? = null)

/** Labels the Markdown needs, localized by the caller. */
internal data class DigestText(
    val heading: (String) -> String,      // "Digest: %s"
    val exported: String,                 // "Exported 2026-10-06 from Alexandria · 3 annotations"
    val starred: String,                  // "Starred"
    val open: String,                     // "Open in Alexandria"
    val handwriting: String,              // image alt text
    val notRecognized: String,
)

/**
 * Markdown for a Digest export (C2c): `# Digest: …`, then `## Book` → `### Chapter` → entries in
 * reading order, each with its quote, transcription, tags/star/date and an `alexandria://` link.
 * Image references (`images/<name>.png`) appear only when the entry carries one (ZIP export).
 */
internal object DigestMarkdown {
    fun build(title: String, text: DigestText, entries: List<DigestEntry>, date: (Long) -> String): String = buildString {
        appendLine("# ${escape(text.heading(title))}").appendLine()
        appendLine("_${escape(text.exported)}_").appendLine()
        var book: String? = null; var chapter: String? = null
        for (e in entries) {
            val d = e.doc
            if (d.containerId != book) { book = d.containerId; chapter = null; appendLine("## ${escape(d.containerTitle)}").appendLine() }
            if (d.locationLabel != chapter) { chapter = d.locationLabel; if (chapter.isNotBlank()) appendLine("### ${escape(chapter)}").appendLine() }
            if (d.quote.isNotBlank()) { d.quote.trim().lines().forEach { appendLine("> ${escape(it)}") }; appendLine() }
            if (e.image != null) appendLine("![${escape(text.handwriting)}](images/${e.image})").appendLine()
            when {
                d.body.isNotBlank() -> appendLine(escape(d.body.trim())).appendLine()
                d.subkind != "highlight" -> appendLine("_${escape(text.notRecognized)}_").appendLine()
            }
            val meta = listOfNotNull(
                e.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#" + it.replace(Regex("\\s+"), "-") },
                if (d.starred) "★ ${text.starred}" else null,
                if (d.createdAt > 0) date(d.createdAt) else null,
                d.containerId?.let { "[${escape(text.open)}](${ForestNoteLink.annotation(it, d.itemId)})" })
            if (meta.isNotEmpty()) appendLine(meta.joinToString(" · ")).appendLine()
            appendLine("---").appendLine()
        }
    }

    /** Characters that would otherwise start Markdown structure or inline markup. */
    fun escape(value: String): String = buildString(value.length) {
        for ((i, c) in value.withIndex()) {
            if (c in "\\`*_[]<>|" || (c == '#' && (i == 0 || value[i - 1] == '\n'))) append('\\')
            append(c)
        }
    }

    /** A file name stem safe on every common filesystem. */
    fun fileStem(title: String) = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "Digest" }
}
