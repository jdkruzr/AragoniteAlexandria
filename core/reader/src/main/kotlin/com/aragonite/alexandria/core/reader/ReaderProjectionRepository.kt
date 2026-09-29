package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Provenance-only comparison for rechecking an off-writer projection inside a command. */
internal fun AnnotationRows?.versionStamp():List<Any?>? = this?.let {r -> listOf(
    r.annotation.id to r.annotation.version,r.bookPresent,r.bookDeleted,r.annotationDeleted,
    r.sessions.map {it.id to it.version},r.strokes.map {it.id to it.version},
    r.claims.map {it.id to it.version},r.values.map {it.id to it.version})}

/** Snapshot one annotation atomically on the host writer; reduce/hash off that writer. */
class ReaderProjectionRepository internal constructor(private val s: ReaderStorage) {
    data class ReadingOrderEntry(val id:String,val cursor:String)
    /** Metadata only: never decode/load ink merely to order a navigation list. The
     * browser has the same 4096-item bound. Current, non-cancelled anchor adjustments
     * take precedence over creation order; the id resolves equal text positions. */
    suspend fun readingOrder(book:String,after:String="",limit:Int=17):List<ReadingOrderEntry> {
        require(limit in 1..65 && after.length<=512)
        val anchors=withContext(s.dispatcher) {
            var bytes=0L
            s.db.query("""SELECT id,anchor,length(CAST(anchor AS BLOB)) AS bytes FROM (
                SELECT a.id,COALESCE((SELECT v.value_json FROM reader_annotation_value v
                    JOIN reader_edit_session e ON e.id=v.session_id
                    JOIN rhizome_row_meta m ON m.tbl='reader_annotation_value' AND m.pk=v.id
                    JOIN rhizome_row_meta em ON em.tbl='reader_edit_session' AND em.pk=e.id
                    WHERE e.annotation_id=a.id AND v.property='anchor' AND e.state<>'cancelled'
                    AND (e.kind='import' OR (e.owner_site=m.site_id AND e.owner_site=em.site_id))
                    ORDER BY m.op_ts DESC,m.op_seq DESC,m.site_id DESC LIMIT 1),a.initial_anchor_json) AS anchor
                FROM reader_annotation a WHERE a.book_id=? ORDER BY a.id LIMIT 4097)
            """,listOf(book)) {
                bytes+=it.getLong("bytes") ?: 0
                require(bytes<=8*1024*1024) {"Annotation navigation metadata limit reached"}
                it.getString("id")!! to it.getString("anchor")!!
            }.also {require(it.size<=4096) {"Annotation navigation count limit reached"}}
        }
        return withContext(Dispatchers.Default) {
            anchors.map {(id,raw) ->
                val anchor=runCatching {Json.parseToJsonElement(raw).jsonObject}.getOrNull()
                fun part(name:String)= ((anchor?.get(name) as? JsonPrimitive)?.intOrNull?.takeIf {it>=0} ?: Int.MAX_VALUE).toString().padStart(10,'0')
                val target=anchor?.get("target") as? JsonObject
                fun coordinate(name:String)=((target?.get(name) as? JsonPrimitive)?.intOrNull?.takeIf {it>=0} ?: 0).toString().padStart(10,'0')
                val page=(target?.get("type") as? JsonPrimitive)?.content=="page"
                ReadingOrderEntry(id,"${part("section")}:${if(page)coordinate("y") else part("start")}:${if(page)coordinate("x") else part("end")}:$id")
            }.filter {it.cursor>after}.sortedBy {it.cursor}.take(limit)
        }
    }
    /** IDs only, including hidden/pending annotations. Never load a book's ink to list it. */
    suspend fun list(book:String,after:String="",limit:Int=32):List<String> = withContext(s.dispatcher) {
        require(limit in 1..65)
        s.db.query("SELECT id FROM reader_annotation WHERE book_id=? AND id>? ORDER BY id LIMIT ?",
            listOf(book,after,limit.toLong())) {it.getString("id")!!}
    }
    suspend fun book(annotation:String):String? = withContext(s.dispatcher) {
        s.row("reader_annotation",annotation)?.text("book_id")
    }

    suspend fun read(annotation: String, maxRows: Int = 4096, maxBytes: Long = 16 * 1024 * 1024): AnnotationProjection? {
        val snapshot = snapshot(annotation,maxRows,maxBytes) ?: return null
        return withContext(Dispatchers.Default) { ReaderProjection.reduce(snapshot) }
    }

    internal suspend fun snapshot(annotation:String,maxRows:Int=4096,maxBytes:Long=16*1024*1024):AnnotationRows? =
        withContext(s.dispatcher) {s.db.transaction {snapshotOnWriter(annotation,maxRows,maxBytes)}}

    /** Also used inside a command transaction to validate an off-writer projection before mutation. */
    internal fun snapshotOnWriter(annotation:String,maxRows:Int=4096,maxBytes:Long=16*1024*1024):AnnotationRows? {
        require(maxRows in 1..16384 && maxBytes in 1..64L * 1024 * 1024)
            val a = s.row("reader_annotation", annotation) ?: return null
            var remainingRows = maxRows
            var remainingBytes = maxBytes - a.text("initial_anchor_json").toByteArray(Charsets.UTF_8).size
            fun rows(table: String, where: String): List<StoredRecord> {
                val cols = ReaderSchema.registry.byName.getValue(table).columns
                // length(BLOB) is a byte-length probe; text is explicitly measured as UTF-8 bytes.
                val size = "length(CAST(id AS BLOB))+" + cols.joinToString("+") { "COALESCE(length(CAST(${it.name} AS BLOB)),0)" }
                val ids = s.db.query("SELECT id,($size) AS bytes FROM $table WHERE $where ORDER BY id LIMIT ?",
                    listOf(annotation, (remainingRows + 1).toLong())) { it.getString("id")!! to it.getLong("bytes")!! }
                require(ids.size <= remainingRows && ids.sumOf { it.second } <= remainingBytes) { "Annotation snapshot budget exceeded; no partial projection returned" }
                remainingRows -= ids.size; remainingBytes -= ids.sumOf { it.second }
                return ids.map { s.row(table, it.first)!! }
            }
            val sessions = rows("reader_edit_session", "annotation_id=?")
            val strokes = rows("reader_stroke", "annotation_id=?")
            val values = rows("reader_annotation_value", "session_id IN (SELECT id FROM reader_edit_session WHERE annotation_id=?)")
            val claims = rows("reader_erase_claim", "stroke_id IN (SELECT id FROM reader_stroke WHERE annotation_id=?)")
            return AnnotationRows(a, s.row("reader_book", a.text("book_id")) != null,
                s.deleted(LifecycleTarget.BOOK, a.text("book_id")), s.deleted(LifecycleTarget.ANNOTATION, annotation),
                sessions, strokes, claims, values)
    }
}
