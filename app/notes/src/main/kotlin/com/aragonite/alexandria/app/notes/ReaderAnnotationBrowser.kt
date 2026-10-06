package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.format.TextFold
import com.aragonite.alexandria.core.reader.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** Read-only, bounded projection/search adapter. No network, OCR authoring or ink in the DTO. */
internal object ReaderAnnotationBrowser {
    private fun fold(value:String)=TextFold.fold(value)
    fun annotationTarget(id:String)=ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION,id)

    /** Display/search text for one READY annotation: the correction alone, else every machine
     * alternative (this client first, then newest). Throws if the ink changed underneath. */
    suspend fun texts(s:ReaderStorage,id:String,a:AnnotationProjection):Pair<List<String>,ReaderTranscription> {
        val transcription=s.transcriptions.read(id)
        check(transcription.inputHash==a.inputHash) {"Annotation changed during search"}
        val alternatives=mutableListOf<StoredRecord>();var cursor=""
        if(!transcription.corrected) do {
            val rows=s.state.recognitionPage(id,checkNotNull(a.inputHash),cursor)
            alternatives.addAll(rows)
            // Bound a single request even for pathological producer fan-out.
            require(alternatives.size<=256 && alternatives.sumOf {(it.columns["text"] as String).length}<=2*1024*1024)
            cursor=rows.lastOrNull()?.columns?.get("producer_id") as? String ?: ""
        } while(rows.size==8)
        val texts=if(transcription.corrected) listOf(transcription.text) else alternatives.sortedWith(compareBy<StoredRecord> {
            if((it.columns["producer_id"] as String).startsWith("client:")) 0 else 1
        }.thenByDescending {it.version?.opTs ?: 0}.thenByDescending {it.version?.opSeq ?: 0}
            .thenByDescending {it.version?.siteId.orEmpty()}.thenBy {it.id})
            .map {(it.columns["text"] as String).trim()}
        return texts to transcription
    }

    /** [tag] (a tag id) and [starred] narrow the page; every entry reports its own star and tag ids. */
    suspend fun page(s:ReaderStorage,book:String,after:String,query:String,kind:String,scope:String,limit:Int,
        tag:String="",starred:Boolean=false):JsonObject {
        require(limit in 1..16 && after.length<=512 && query.length<=256 && tag.length<=512)
        require(kind in setOf("all","notes","highlights") && scope in setOf("all","handwriting","passage"))
        check(s.books.open(book)?.deleted==false) {"Book unavailable"}
        val terms=TextFold.terms(query)
        val ids=s.projections.readingOrder(book,after,limit+1)
        val entries=mutableListOf<JsonObject>();var unavailable=0
        val memberships=s.collections.membershipsFor(ids.take(limit).map {annotationTarget(it.id)})
        for(entry in ids.take(limit)) {
            val id=entry.id
            val membership=memberships[annotationTarget(id)] ?: ReaderCollections.Membership(false,emptyList())
            if(starred && !membership.starred || tag.isNotEmpty() && tag !in membership.tags) continue
            try {
                val a=s.projections.read(id) ?: continue
                if(a.status in setOf(ProjectionStatus.DELETED,ProjectionStatus.CANCELLED)) continue
                if(a.status!=ProjectionStatus.READY || !a.visible) {unavailable++;continue}
                val note=checkNotNull(a.effectiveHeight)>0
                if(kind=="notes" && !note || kind=="highlights" && note) continue
                val metadata=ReaderAnnotationPresentation.metadata(a)
                val quote=metadata.getValue("anchor").jsonObject["quote"]?.jsonPrimitive?.content.orEmpty()
                val (texts,transcription)=texts(s,id,a)
                val normalized=texts.map(::fold)
                val searchable=when(scope) {"handwriting"->normalized.joinToString("\n");"passage"->fold(quote);else->fold(quote)+"\n"+normalized.joinToString("\n")}
                if(!terms.all {searchable.contains(it)}) continue
                // If an alternative matched, expose it instead of hiding the reason for the hit.
                val matched=normalized.indexOfFirst {t->terms.isNotEmpty() && terms.any {t.contains(it)}}
                val recognized=texts.getOrNull(matched) ?: texts.firstOrNull().orEmpty()
                entries+=buildJsonObject {
                    put("annotation",metadata);put("recognized",recognized.take(4096))
                    put("recognitionAvailable",texts.isNotEmpty());put("recognitionTruncated",recognized.length>4096)
                    put("corrected",transcription.corrected);put("needsReview",transcription.needsReview)
                    put("starred",membership.starred);put("tags",JsonArray(membership.tags.map(::JsonPrimitive)))
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {unavailable++}
        }
        // Do not publish a page for a book removed during a slow projection/recognition scan.
        check(s.books.open(book)?.deleted==false) {"Book unavailable"}
        return buildJsonObject {
            put("entries",JsonArray(entries));put("scanned",minOf(ids.size,limit));put("unavailable",unavailable)
            put("next",if(ids.size>limit) JsonPrimitive(ids[limit-1].cursor) else JsonNull)
        }
    }
}
