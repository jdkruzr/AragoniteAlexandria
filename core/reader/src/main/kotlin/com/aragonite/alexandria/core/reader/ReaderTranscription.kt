package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ReaderTranscriptionChangedException:IllegalStateException("Annotation or transcription changed. Reopen it before saving.")

data class ReaderTranscription(
    val text:String,val inputHash:String,val corrected:Boolean,val needsReview:Boolean,
    /** Compare-and-save token for the latest correction, including an explicit reset. */
    val correctionRevision:String,
)

/** Human text is an independent producer, never a replacement for machine output. */
class ReaderTranscriptions internal constructor(private val s:ReaderStorage) {
    companion object { const val ENGINE="manual-correction-v1"; const val MAX_TEXT=65536 }
    private fun winner(annotation:String):StoredRecord? = s.db.query("""SELECT r.id FROM reader_recognition r
        LEFT JOIN rhizome_row_meta m ON m.tbl='reader_recognition' AND m.pk=r.id
        WHERE r.annotation_id=? AND r.producer_id LIKE 'correction:%'
        ORDER BY m.op_ts DESC,m.op_seq DESC,m.site_id DESC,r.id DESC LIMIT 1""",listOf(annotation)) {
        it.getString("id")!!
    }.singleOrNull()?.let {s.row("reader_recognition",it)}
    private fun revision(row:StoredRecord?)=row?.let {
        compositeId(it.id,it.version?.opTs.toString(),it.version?.opSeq.toString(),it.version?.siteId.orEmpty())
    }.orEmpty()

    suspend fun read(annotation:String):ReaderTranscription {
        val projection=checkNotNull(s.projections.read(annotation))
        check(projection.visible && projection.status==ProjectionStatus.READY) {"Annotation unavailable"}
        val hash=checkNotNull(projection.inputHash)
        val correction=withContext(s.dispatcher) {winner(annotation)}
        val active=correction?.columns?.get("status")=="ready"
        val machine=if(active) null else s.state.matchingRecognition(annotation,hash,1).firstOrNull()
        return ReaderTranscription((if(active) correction else machine)?.columns?.get("text") as? String ?: "",
            hash,active,active && correction?.columns?.get("input_hash")!=hash,revision(correction))
    }

    /** null restores machine text. Empty string is a deliberate, searchable-empty correction. */
    suspend fun save(command:String,annotation:String,inputHash:String,expectedRevision:String,text:String?) {
        require(text==null || text.length<=MAX_TEXT)
        text?.let(::wellFormedText)
        val snapshot=s.projections.snapshot(annotation)
        val projection=withContext(Dispatchers.Default) {snapshot?.let(ReaderProjection::reduce)}
        s.command(command,"correct_transcription",listOf(annotation,inputHash,expectedRevision,text)) {
            if(!(projection?.visible==true && projection.status==ProjectionStatus.READY && projection.inputHash==inputHash &&
                snapshot.versionStamp()==s.projections.snapshotOnWriter(annotation).versionStamp() &&
                revision(winner(annotation))==expectedRevision)) throw ReaderTranscriptionChangedException()
            val producer="correction:${s.actor}"
            s.put("reader_recognition",compositeId(annotation,producer),mapOf("annotation_id" to annotation,
                "producer_id" to producer,"input_hash" to inputHash,"engine" to ENGINE,"model" to null,
                "language" to null,"status" to if(text==null) "unavailable" else "ready","text" to text.orEmpty()))
            annotation
        }
    }
}
