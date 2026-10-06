package com.aragonite.alexandria.app.notes.search

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.aragonite.alexandria.app.notes.ExportJob
import com.aragonite.alexandria.app.notes.ExportTarget
import com.aragonite.alexandria.app.notes.R
import com.aragonite.alexandria.app.notes.ReaderLibraryAccess
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.format.search.SearchIndexStore
import com.aragonite.alexandria.core.format.search.SearchQuery
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import java.io.OutputStream
import java.text.DateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class DigestFormat { MARKDOWN, MARKDOWN_ZIP, PDF }

// pattern: Functional Core
/** Where blocks land on fixed-height pages: a block that fits nowhere whole starts a page and is
 * sliced across as many pages as it needs (tall handwriting). */
internal object DigestPagination {
    data class Slice(val block: Int, val page: Int, val y: Int, val from: Int, val to: Int)

    fun place(heights: List<Int>, pageHeight: Int, gap: Int): List<Slice> {
        require(pageHeight > 0)
        val out = mutableListOf<Slice>(); var page = 0; var y = 0
        heights.forEachIndexed { i, h ->
            if (y > 0 && y + h > pageHeight) { page++; y = 0 }
            var from = 0
            while (from < h) {
                val take = minOf(h - from, pageHeight - y)
                out += Slice(i, page, y, from, from + take)
                from += take; y += take
                if (from < h) { page++; y = 0 }
            }
            y += gap
            if (y >= pageHeight) { page++; y = 0 }
        }
        return out
    }
}

/**
 * A Digest export (C2c) of the Annotations view's current filter: Markdown, Markdown + handwriting
 * PNGs in a ZIP, or an A4 PDF with the handwriting drawn in. Gathers from the local index and the
 * library in bounded pages off the main thread; the session renders into a private file first.
 */
internal object DigestExporter {
    private const val MAX_ENTRIES = 2000
    private const val INK_PIXELS = 1000

    fun job(context: Context, indexer: suspend () -> SearchIndexer, library: ReaderLibraryAccess, query: SearchQuery,
            title: String, format: DigestFormat): ExportJob = ExportJob(ExportJob.Kind.DIGEST) { output ->
        val app = context.applicationContext
        val index = indexer()
        val names = library.tags().associate { it.id to it.name }
        val docs = mutableListOf<com.aragonite.alexandria.core.format.search.SearchDoc>(); var cursor: String? = null
        do {
            val page = index.list(query.copy(kinds = setOf(SearchDocKind.ANNOTATION)), SearchIndexStore.Order.BY_CONTAINER, cursor, 200)
            docs += page.results.map { it.doc }; cursor = page.next
        } while (cursor != null && docs.size < MAX_ENTRIES)
        require(docs.isNotEmpty()) { app.getString(R.string.digest_export_empty) }
        val withInk = format != DigestFormat.MARKDOWN
        val images = mutableMapOf<String, Bitmap>()
        val entries = docs.take(MAX_ENTRIES).map { d ->
            currentCoroutineContext().ensureActive()
            val ink = if (withInk && d.subkind != "highlight") runCatching { library.annotationPreview(d.itemId, INK_PIXELS, 4000)?.first }.getOrNull() else null
            val name = ink?.let { "${d.itemId.filter { c -> c.isLetterOrDigit() || c == '-' }.take(80).ifEmpty { "ink" }}-${images.size}.png" }
            if (ink != null && name != null) images[name] = ink
            DigestEntry(d, d.tags.mapNotNull(names::get).sorted(), name)
        }
        val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val text = DigestText({ app.getString(R.string.digest_export_heading, it) },
            app.getString(R.string.digest_export_meta, dateFormat.format(Date()), app.resources.getQuantityString(R.plurals.digest_export_count, entries.size, entries.size)),
            app.getString(R.string.digest_export_starred), app.getString(R.string.digest_export_open), app.getString(R.string.digest_export_handwriting),
            app.getString(R.string.digest_not_recognized))
        val stem = DigestMarkdown.fileStem(app.getString(R.string.digest_export_heading, title))
        try {
            when (format) {
                DigestFormat.MARKDOWN -> {
                    output.write(DigestMarkdown.build(title, text, entries) { dateFormat.format(Date(it)) }.toByteArray())
                    ExportTarget("$stem.md", "text/markdown", false)
                }
                DigestFormat.MARKDOWN_ZIP -> {
                    ZipOutputStream(output).use { zip ->
                        zip.putNextEntry(ZipEntry("$stem.md"))
                        zip.write(DigestMarkdown.build(title, text, entries) { dateFormat.format(Date(it)) }.toByteArray()); zip.closeEntry()
                        for ((name, bitmap) in images) {
                            zip.putNextEntry(ZipEntry("images/$name")); check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)); zip.closeEntry()
                        }
                    }
                    ExportTarget("$stem.zip", "application/zip", true)
                }
                DigestFormat.PDF -> {
                    pdf(text, title, entries, images, dateFormat, output)
                    ExportTarget("$stem.pdf", "application/pdf", false)
                }
            }
        } finally { images.values.forEach(Bitmap::recycle) }
    }

    private fun pdf(text: DigestText, title: String, entries: List<DigestEntry>, images: Map<String, Bitmap>, dates: DateFormat, output: OutputStream) {
        val pageW = 595; val pageH = 842; val margin = 48; val width = pageW - 2 * margin; val gap = 10
        fun paint(size: Float, bold: Boolean = false, italic: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; textSize = size
            typeface = Typeface.create(Typeface.SERIF, when { bold -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL })
        }
        fun layout(value: String, p: TextPaint) = StaticLayout.Builder.obtain(value, 0, value.length, p, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        // Each block draws a vertical window [from, to) of itself at the page's y.
        class Block(val height: Int, val draw: (Canvas, Int, Int) -> Unit)
        fun textBlock(value: String, p: TextPaint) = layout(value, p).let { l -> Block(l.height) { c, from, to ->
            c.save(); c.clipRect(0, 0, width, to - from); c.translate(0f, -from.toFloat()); l.draw(c); c.restore() } }
        val blocks = mutableListOf(textBlock(text.heading(title), paint(22f, bold = true)), textBlock(text.exported, paint(10f, italic = true)))
        var book: String? = null; var chapter: String? = null
        for (e in entries) {
            val d = e.doc
            if (d.containerId != book) { book = d.containerId; chapter = null; blocks += textBlock(d.containerTitle, paint(17f, bold = true)) }
            if (d.locationLabel != chapter) { chapter = d.locationLabel; if (chapter.isNotBlank()) blocks += textBlock(chapter, paint(13f, bold = true)) }
            if (d.quote.isNotBlank()) blocks += textBlock("“${d.quote.trim()}”", paint(11f, italic = true))
            images[e.image]?.let { bitmap ->
                val scale = width.toFloat() / bitmap.width; val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
                blocks += Block(h) { c, from, to ->
                    val src = Rect(0, (from / scale).toInt(), bitmap.width, (to / scale).toInt().coerceAtMost(bitmap.height))
                    c.drawBitmap(bitmap, src, Rect(0, 0, width, to - from), null)
                }
            }
            if (d.body.isNotBlank()) blocks += textBlock(d.body.trim(), paint(11f))
            else if (d.subkind != "highlight" && e.image == null) blocks += textBlock(text.notRecognized, paint(11f, italic = true))
            val meta = listOfNotNull(e.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" }, if (d.starred) "★ ${text.starred}" else null,
                if (d.createdAt > 0) dates.format(Date(d.createdAt)) else null).joinToString(" · ")
            if (meta.isNotBlank()) blocks += textBlock(meta, paint(9f))
        }
        val placed = DigestPagination.place(blocks.map { it.height }, pageH - 2 * margin, gap)
        val document = PdfDocument()
        try {
            for ((number, slices) in placed.groupBy { it.page }.toSortedMap()) {
                val page = document.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, number + 1).create())
                for (s in slices) {
                    page.canvas.save(); page.canvas.translate(margin.toFloat(), (margin + s.y).toFloat())
                    blocks[s.block].draw(page.canvas, s.from, s.to); page.canvas.restore()
                }
                document.finishPage(page)
            }
            document.writeTo(output)
        } finally { document.close() }
    }
}
