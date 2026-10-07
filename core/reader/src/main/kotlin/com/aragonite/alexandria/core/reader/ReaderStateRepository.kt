package com.aragonite.alexandria.core.reader

import io.rhizome.core.isAssetDigest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.*

data class ReaderTrashItem(val kind:String,val id:String,val book:String,val title:String?,val changedAt:Long,val version:RowVersion?=null) {
    val key get()="$kind:$id"
}

/** Storage primitives only: no navigation, typography application or synthesized OCR author. */
class ReaderStateRepository internal constructor(private val s: ReaderStorage) {
    suspend fun setBooksDeleted(command:String,books:Set<String>,deleted:Boolean)=
        s.command(command,"books_lifecycle",listOf(books.sorted(),deleted)) {
            require(books.isNotEmpty() && books.size<=256)
            books.forEach {require(isAssetDigest(it) && s.row("reader_book",it)!=null)}
            books.forEach {s.put(LifecycleTarget.BOOK.table,it,mapOf("deleted" to if(deleted) 1L else 0L,"changed_at" to s.clock()))}
            null
        }
    suspend fun trash(after:String="",limit:Int=32):List<ReaderTrashItem> = withContext(s.dispatcher) {
        require(limit in 1..64)
        s.db.query("""SELECT kind,id,book,title,changed_at FROM (
            SELECT 'book' AS kind,b.id AS id,b.id AS book,t.title AS title,l.changed_at AS changed_at
            FROM reader_book b JOIN reader_book_lifecycle l ON l.id=b.id AND l.deleted=1 LEFT JOIN reader_book_title t ON t.id=b.id
            UNION ALL SELECT 'annotation',a.id,a.book_id,t.title,l.changed_at
            FROM reader_annotation a JOIN reader_annotation_lifecycle l ON l.id=a.id AND l.deleted=1 LEFT JOIN reader_book_title t ON t.id=a.book_id
        ) WHERE kind || ':' || id > ? ORDER BY kind,id LIMIT ?""",listOf(after,limit.toLong())) {
            ReaderTrashItem(it.getString("kind")!!,it.getString("id")!!,it.getString("book")!!,it.getString("title"),it.getLong("changed_at")!!)
        }.map {item->item.copy(version=s.row(if(item.kind=="book") LifecycleTarget.BOOK.table else LifecycleTarget.ANNOTATION.table,item.id)?.version)}
    }
    suspend fun trashItemDeleted(item:ReaderTrashItem):Boolean=withContext(s.dispatcher) {
        val target=when(item.kind) {"book"->LifecycleTarget.BOOK;"annotation"->LifecycleTarget.ANNOTATION;else->error("Unknown trash kind")}
        val row=s.row(target.table,item.id)
        row?.columns?.get("deleted")==1L && row.columns["changed_at"]==item.changedAt && row.version==item.version
    }
    suspend fun restoreTrash(command:String,item:ReaderTrashItem)=s.command(command,"restore_trash",listOf(item.kind,item.id,item.changedAt,
        item.version?.opTs,item.version?.opSeq,item.version?.siteId)) {
        val target=when(item.kind) {"book"->LifecycleTarget.BOOK;"annotation"->LifecycleTarget.ANNOTATION;else->error("Unknown trash kind")}
        val row=s.row(target.table,item.id)
        check(row?.columns?.get("deleted")==1L && row.columns["changed_at"]==item.changedAt && row.version==item.version) {"Recycle Bin changed"}
        if(item.kind=="annotation") {
            val book=checkNotNull(s.row("reader_annotation",item.id)?.columns?.get("book_id") as? String)
            check(!s.deleted(LifecycleTarget.BOOK,book)) {"Restore the book first"}
        }
        s.put(target.table,item.id,mapOf("deleted" to 0L,"changed_at" to s.clock()));null
    }
    private class RecognitionChanged:Exception()

    /** Background-derived results must never overwrite a newer input or create redundant
     * authoring after another device already supplied a current ready recognition.
     */
    suspend fun publishRecognitionIfCurrent(command:String,annotation:String,inputHash:String,
        engine:String,model:String?,language:String?,text:String,replaceExisting:Boolean=false,publicationAllowed:()->Boolean={true}):Boolean {
        require(isAssetDigest(inputHash) && engine.isNotBlank())
        val snapshot=s.projections.snapshot(annotation)
        val projection=withContext(Dispatchers.Default) {snapshot?.let(ReaderProjection::reduce)}
        if(projection?.visible!=true || projection.status!=ProjectionStatus.READY || projection.inputHash!=inputHash) return false
        return try {
            s.command(command,"recognition_current",listOf(annotation,inputHash,engine,model,language,text)) {
                if(!publicationAllowed() || snapshot.versionStamp()!=s.projections.snapshotOnWriter(annotation).versionStamp() ||
                    (!replaceExisting && s.db.query("SELECT 1 AS present FROM reader_recognition WHERE annotation_id=? AND input_hash=? AND status='ready' AND producer_id NOT LIKE 'correction:%' LIMIT 1",
                        listOf(annotation,inputHash)) {true}.isNotEmpty())) throw RecognitionChanged()
                val producer="client:${s.actor}"
                s.put("reader_recognition",compositeId(annotation,producer),mapOf("annotation_id" to annotation,
                    "producer_id" to producer,"input_hash" to inputHash,"engine" to engine,"model" to model,
                    "language" to language,"status" to "ready","text" to text))
                annotation
            }
            true
        } catch(_:RecognitionChanged) {false}
    }
    suspend fun setPreferences(book: String?, value: VersionedJson) = withContext(s.dispatcher) {
        if (book != null) require(isAssetDigest(book))
        s.db.execute("INSERT INTO reader_local_preferences VALUES(?,?) ON CONFLICT(id) DO UPDATE SET value_json=excluded.value_json",
            listOf(book ?: "defaults", value.raw))
    }
    suspend fun preferences(book: String?): VersionedJson? = withContext(s.dispatcher) {
        s.db.query("SELECT value_json FROM reader_local_preferences WHERE id=?", listOf(book ?: "defaults")) {
            VersionedJson(it.getString("value_json")!!)
        }.singleOrNull()
    }
    /** Book typography overrides only its saved keys; new global defaults still apply. */
    suspend fun effectivePreferences(book:String?):VersionedJson?=withContext(s.dispatcher) {
        val defaults=preferences(null)
        val specific=if(book==null) null else preferences(book)
        if(defaults==null) specific else if(specific==null) defaults else VersionedJson(
            JsonObject(Json.parseToJsonElement(defaults.raw).jsonObject+Json.parseToJsonElement(specific.raw).jsonObject).toString())
    }

    suspend fun savePosition(command: String, book: String, locator: VersionedJson) =
        s.command(command, "reader_position", listOf(book, locator.raw)) {
            require(s.row("reader_book", book) != null)
            s.put("reader_position", compositeId(book, s.actor), mapOf("book_id" to book, "site_id" to s.actor, "locator_json" to locator.raw)); null
        }

    suspend fun positions(book: String, afterSite: String = "", limit: Int = 64): List<StoredRecord> = withContext(s.dispatcher) {
        require(limit in 1..256)
        s.db.query("SELECT id FROM reader_position WHERE book_id=? AND site_id>? ORDER BY site_id LIMIT ?",
            listOf(book, afterSite, limit.toLong())) { it.getString("id")!! }.mapNotNull { s.row("reader_position", it) }
    }

    /** Single author's most recent device position. Opening/reflowing never authors
     * a copy of a pulled position; only deliberate navigation calls savePosition. */
    suspend fun resumePosition(book:String):VersionedJson? = resumeRecord(book)?.let {VersionedJson(it.columns["locator_json"] as String)}

    /** [resumePosition], and whether another device saved it (so the reader can say it caught up). */
    suspend fun resumePositionSource(book:String):Pair<VersionedJson,Boolean>? = resumeRecord(book)?.let {
        VersionedJson(it.columns["locator_json"] as String) to (it.columns["site_id"] != s.actor)
    }

    private suspend fun resumeRecord(book:String):StoredRecord? {
        val candidates=mutableListOf<StoredRecord>();var after=""
        do {val page=positions(book,after,64);candidates+=page;after=page.lastOrNull()?.columns?.get("site_id") as? String ?: ""
            require(candidates.size<=4096)
        } while(page.size==64)
        return candidates.sortedWith(compareByDescending<StoredRecord> {it.version?.opTs ?: 0}
            .thenByDescending {it.version?.opSeq ?: 0}.thenByDescending {it.version?.siteId.orEmpty()})
            .firstOrNull {!isDismissed(it) && validPosition(it.columns["locator_json"] as String)}
    }
    private fun validPosition(raw:String)=runCatching {
        val value=Json.parseToJsonElement(raw).jsonObject
        value["version"]?.jsonPrimitive?.int==1 && (value["section"]?.jsonPrimitive?.int ?: -1)>=0 &&
            (value["offset"]?.jsonPrimitive?.int ?: -1)>=0
    }.getOrDefault(false)

    suspend fun dismissPosition(position: StoredRecord) = withContext(s.dispatcher) {
        val version = requireNotNull(position.version) { "Only a versioned foreign position can be dismissed" }
        require(position.columns["site_id"] != s.actor)
        s.db.execute("INSERT INTO reader_resume_dismissal VALUES(?,?,?,?) ON CONFLICT(id) DO UPDATE SET op_ts=excluded.op_ts,op_seq=excluded.op_seq,site_id=excluded.site_id",
            listOf(position.id, version.opTs, version.opSeq, version.siteId))
    }
    suspend fun isDismissed(position: StoredRecord): Boolean = withContext(s.dispatcher) {
        val version = position.version ?: return@withContext false
        s.db.query("SELECT op_ts,op_seq,site_id FROM reader_resume_dismissal WHERE id=?", listOf(position.id)) {
            RowVersion(it.getLong("op_ts")!!, it.getLong("op_seq")!!, it.getString("site_id")!!)
        }.singleOrNull() == version
    }

    suspend fun saveRecognition(command: String, annotation: String, inputHash: String,
        engine: String, model: String?, language: String?, status: String, text: String) =
        s.command(command, "reader_recognition", listOf(annotation, inputHash, engine, model, language, status, text)) {
            require(isAssetDigest(inputHash) && engine.isNotBlank() && status in setOf("ready", "failed", "unavailable"))
            require(s.row("reader_annotation", annotation) != null)
            val producer = "client:${s.actor}"
            s.put("reader_recognition", compositeId(annotation, producer), mapOf("annotation_id" to annotation,
                "producer_id" to producer, "input_hash" to inputHash, "engine" to engine, "model" to model,
                "language" to language, "status" to status, "text" to text)); null
        }

    /** Caller must supply a fingerprint from the canonical effective-ink reducer,
     * not a local revision. Fingerprint generation/search projection comes next.
     */
    suspend fun matchingRecognition(annotation: String, inputHash: String, limit: Int = 64): List<StoredRecord> = withContext(s.dispatcher) {
        require(isAssetDigest(inputHash) && limit in 1..256)
        s.db.query("""SELECT r.id FROM reader_recognition r LEFT JOIN rhizome_row_meta m
            ON m.tbl='reader_recognition' AND m.pk=r.id WHERE r.annotation_id=? AND r.input_hash=? AND r.status='ready' AND r.producer_id NOT LIKE 'correction:%'
            ORDER BY CASE WHEN r.producer_id LIKE 'client:%' THEN 0 ELSE 1 END,
            m.op_ts DESC,m.op_seq DESC,m.site_id DESC,r.producer_id LIMIT ?""", listOf(annotation, inputHash, limit.toLong())) {
            it.getString("id")!!
        }.mapNotNull { s.row("reader_recognition", it) }
    }

    /** Bounded read for offline browsing. Probe bytes before materializing recognition text;
     * a caller must report an incomplete search rather than silently truncate a large result.
     * Producer IDs are immutable and provide a stable cursor, not a new author priority.
     */
    suspend fun recognitionPage(annotation:String,inputHash:String,afterProducer:String="",limit:Int=8):List<StoredRecord> =
        withContext(s.dispatcher) {s.db.transaction {
            require(isAssetDigest(inputHash) && limit in 1..16)
            val ids=s.db.query("""SELECT id,length(CAST(text AS BLOB)) AS bytes FROM reader_recognition
                WHERE annotation_id=? AND input_hash=? AND status='ready' AND producer_id NOT LIKE 'correction:%' AND producer_id>?
                ORDER BY producer_id LIMIT ?""",listOf(annotation,inputHash,afterProducer,limit.toLong())) {
                it.getString("id")!! to it.getLong("bytes")!!
            }
            require(ids.sumOf {it.second}<=2*1024*1024) {"Recognition page exceeds search budget"}
            ids.mapNotNull {s.row("reader_recognition",it.first)}
        }}
}
