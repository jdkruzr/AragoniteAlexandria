package com.aragonite.alexandria.app.notes.recovery

import com.aragonite.alexandria.app.notes.*
import com.aragonite.alexandria.app.notes.caldav.KeyValueBackend
import com.aragonite.alexandria.core.format.NotebookRepository.ReservedIdentity
import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

/** Durable intent BEFORE closing the current owner. Sources are retained; retries reuse
 * both recovery reservations. No historical rows/journals are copied into the fresh writer. */
internal class ImportedRecoveryActivation(private val backend:KeyValueBackend,workspace:String,
    private val backups:SharedLibraryBackups,private val recovery:LibraryRecoveryCoordinator,
    private val selections:SelectedLibraryStore) {
    init {require(workspace.matches(Regex("[A-Za-z0-9_-]{1,40}")))}
    private val key="reader.import-activation.v1.$workspace"
    data class Request(val id:String,val copy:String,val hash:String,val current:String,
        val currentIdentity:ReservedIdentity?,val expected:SelectedLibrary?) {
        init {
            require(id.matches(Regex("[0-9a-f-]{36}")))
            require(copy.matches(Regex("recovery-[0-9a-f-]{36}\\.sqlite")))
            require(hash.matches(Regex("[0-9a-f]{64}")))
            require(File(current).isAbsolute)
            require(expected==null || expected.identity==currentIdentity)
        }
        val keepAttempt get()="keep-$id"
        val freshAttempt get()="restore-$id"
        fun json()=buildJsonObject {
            put("version",1);put("id",id);put("copy",copy);put("hash",hash);put("current",current)
            put("currentLibrary",currentIdentity?.libraryId?.let(::JsonPrimitive) ?: JsonNull)
            put("currentActor",currentIdentity?.actor?.let(::JsonPrimitive) ?: JsonNull)
            put("expected",expected?.json() ?: JsonNull)
        }
        companion object {
            fun parse(raw:String):Request {
                require(raw.length<=8192)
                val j=Json.parseToJsonElement(raw).jsonObject
                fun value(key:String)=j.getValue(key).jsonPrimitive.content
                val selected=j.getValue("expected").takeUnless {it==JsonNull}?.jsonObject?.let {
                    SelectedLibrary(it.getValue("attempt").jsonPrimitive.content,ReservedIdentity(
                        it.getValue("library").jsonPrimitive.content,it.getValue("replica").jsonPrimitive.content))
                }
                val identity=if(j.getValue("currentLibrary")==JsonNull) null else ReservedIdentity(value("currentLibrary"),value("currentActor"))
                return Request(value("id"),value("copy"),value("hash"),value("current"),identity,selected)
                    .also {check(it.json()==j) {"Malformed activation intent; no fallback"}}
            }
        }
    }
    fun pending(selected:SelectedLibrary?):Request? = synchronized(backend.strictLock) {
        val request=backend.readStrict(key)?.let(Request::parse) ?: return@synchronized null
        if(selected?.attempt==request.freshAttempt) {
            recovery.inspectSelectedFile(selected) // Completed selection must still match its reservation.
            null
        } else {
            check(selected==request.expected) {"Selection changed during recovery"}
            request
        }
    }
    suspend fun verify(request:Request):SharedLibraryBackups.Verified {
        val copy=backups.inspect(request.copy)
        check(RecoveryFiles.digest(copy.file)==request.hash) {"Chosen recovery copy changed"}
        return copy
    }
    suspend fun begin(current:File,copy:String,expected:SelectedLibrary?,reviewedHash:String):Request {
        val verified=backups.inspect(copy)
        val hash=RecoveryFiles.digest(verified.file)
        check(hash==reviewedHash) {"Recovery copy changed since review"}
        val identity=if(current.exists()) AndroidRecoveryDatabase().identity(current.canonicalFile) else null
        check(!current.exists() || identity!=null) {"Current identity unavailable"}
        return synchronized(backend.strictLock) {
            check(selections.read()==expected) {"Library selection changed before recovery"}
            expected?.let {check(recovery.inspectSelectedFile(it)==current.canonicalFile)}
            check(pending(expected)==null) {"Another recovery is pending"}
            Request(UUID.randomUUID().toString(),copy,hash,current.canonicalPath,identity,expected).also {
                check(backend.putDurably(key,it.json().toString())) {"Recovery intent was not durably saved"}
            }
        }
    }
    suspend fun prepare(request:Request,active:NotebookStore?):RecoveryFiles.Prepared {
        check(pending(selections.read())==request)
        val copy=verify(request)
        val current=File(request.current)
        if(request.currentIdentity==null) {
            check(!current.exists() && active==null) {"An unrecorded current library exists"}
        } else {
            val retained=recovery.archive(current,request.keepAttempt,Reason.COPY,active)
            check(retained.inspection.identity==request.currentIdentity)
        }
        return recovery.prepare(copy.file,request.freshAttempt,Reason.HISTORICAL_RESTORE).also {
            check(it.identity!=request.currentIdentity)
        }
    }
    suspend fun select(request:Request,prepared:RecoveryFiles.Prepared) {
        check(prepared.working.parentFile.name==request.freshAttempt)
        verify(request)
        if(request.currentIdentity!=null) {
            val retained=recovery.archive(File(request.current),request.keepAttempt,Reason.COPY)
            check(retained.inspection.identity==request.currentIdentity)
        } else check(!File(request.current).exists())
        recovery.select(selections,request.expected,prepared)
    }
}
