package com.aragonite.alexandria.app.notes.recovery

import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.core.format.NotebookRepository.ReservedIdentity
import com.aragonite.alexandria.core.reader.LibrarySnapshot
import io.rhizome.core.isAssetDigest
import kotlinx.serialization.json.*
import java.io.File

/** One exact approved operation, outside the backed-up database. No passwords or
 * tokens. A failed private commit never means "start a different replacement". */
internal class RestoreSyncJournal(private val backend:KeyValueBackend,workspace:String) {
    init {require(workspace.matches(Regex("[A-Za-z0-9_-]{1,40}")))}
    private val key="library.restore-sync.v1.$workspace"
    data class Request(val id:String,val publish:Boolean,val source:String,val selected:SelectedLibrary?,
        val target:ReplicaCredentialScope,val baseline:LibrarySnapshot.Baseline) {
        init {require(isAssetDigest(id)&&File(source).isAbsolute)
            require(!publish || baseline.publisher==target.replica)
            require(selected==null || selected.identity==ReservedIdentity(target.library,target.replica))}
        val attempt get()="adopt-${id.take(32)}"
        fun json()=buildJsonObject {
            put("version",1);put("id",id);put("publish",publish);put("source",source)
            put("selected",selected?.json() ?: JsonNull);put("target",target.json())
            put("baseline",buildJsonObject {
                put("generation",baseline.generation);put("snapshot",baseline.snapshot);put("publisher",baseline.publisher)
                put("high_water",baseline.highWater);put("cursor",baseline.cursor)
            })
        }
        companion object {
            fun parse(raw:String):Request {
                require(raw.length<=16384)
                val j=Json.parseToJsonElement(raw).jsonObject
                fun JsonObject.s(key:String)=getValue(key).jsonPrimitive.content
                val t=j.getValue("target").jsonObject;val b=j.getValue("baseline").jsonObject
                val selected=j.getValue("selected").takeUnless{it==JsonNull}?.jsonObject?.let {
                    SelectedLibrary(it.s("attempt"),ReservedIdentity(it.s("library"),it.s("replica")))
                }
                return Request(j.s("id"),j.getValue("publish").jsonPrimitive.boolean,j.s("source"),selected,
                    ReplicaCredentialScope(t.s("server"),t.s("account"),t.s("library"),t.s("replica")),
                    LibrarySnapshot.Baseline(b.s("generation"),b.s("snapshot"),b.s("publisher"),
                        b.getValue("high_water").jsonPrimitive.long,b.getValue("cursor").jsonPrimitive.long))
                    .also {require(it.json()==j){"Invalid restore sync intent"}}
            }
        }
    }
    fun read():Request?=synchronized(backend.strictLock) {
        backend.readStrict(key)?.takeUnless{it=="null"}?.let(Request::parse)
    }
    fun begin(request:Request)=synchronized(backend.strictLock) {
        check(read().let{it==null || it==request}) {"Another replacement is pending"}
        check(backend.putDurably(key,request.json().toString())) {"Replacement intent not saved"}
    }
    fun finish(request:Request)=synchronized(backend.strictLock) {
        check(read()==request)
        check(backend.putDurably(key,"null")) {"Replacement completion not saved"}
    }
    /** Only adoption may follow a newer baseline. Never rewrite publication approval. */
    fun supersede(previous:Request,next:Request)=synchronized(backend.strictLock) {
        check(read()==previous)
        require(!next.publish && next.id!=previous.id)
        require(next.target.server==previous.target.server && next.target.account==previous.target.account)
        require(next.baseline.generation!=previous.baseline.generation)
        check(backend.putDurably(key,next.json().toString())) {"Updated adoption intent not saved"}
    }
}
