package com.aragonite.alexandria.app.notes.recovery

import android.content.Context
import com.aragonite.alexandria.app.notes.NotebookStore
import com.aragonite.alexandria.app.notes.StorageOwnerQueue
import com.aragonite.alexandria.app.notes.caldav.ReplicaCredentialsStore
import com.aragonite.alexandria.app.notes.caldav.ReplicaRegistrationState
import com.aragonite.alexandria.app.notes.caldav.ReplicaCredentialScope
import com.aragonite.alexandria.app.notes.caldav.SecureCredentialsStore
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.NotebookRepository.ReservedIdentity
import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason
import com.aragonite.alexandria.core.reader.LibrarySnapshot
import kotlinx.serialization.json.*
import kotlinx.coroutines.*
import com.aragonite.alexandria.core.format.LibraryPackages
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Explicit, gated preparation. Source remains in place; this does NOT switch
 * the active library, enroll, pull, reconcile, or automatically discard anything.
 * Cancellation cannot release the lease before a database has actually closed. */
internal class LibraryRecoveryCoordinator(
    private val owner: StorageOwnerQueue,
    private val files: RecoveryFiles,
    private val db: RecoveryDatabase,
    private val credentials: ReplicaCredentialsStore,
    private val createFresh: (File,ReservedIdentity) -> Unit,
) {
    /** Independent of the old source, server and private vault. No owner/worker is opened. */
    suspend fun inspect(archive: File): RecoveryFiles.Archive = withContext(Dispatchers.IO) { files.inspectArchive(archive) }

    fun pendingReason(source: File, attempt: String): Reason? = files.pendingReason(source,attempt)

    /** Explicit selection only after preparation. The old writer closes before
     * validation and one durable pointer commit; failed commits never fall back. */
    suspend fun select(selections: SelectedLibraryStore, expected: SelectedLibrary?,
        prepared: RecoveryFiles.Prepared, active: NotebookStore? = null,
        gate: (String) -> Unit = {}): SelectedLibrary = exclusive(active) {
        val choice=SelectedLibrary(requireNotNull(prepared.working.parentFile).name,prepared.identity)
        check(files.selectedFile(choice)==prepared.working)
        check(prepared.archive.file==File(prepared.working.parentFile,"archive.forestnote"))
        check(files.inspectArchive(prepared.archive.file).sha256==prepared.archive.sha256) {"Recovery archive changed"}
        checkNotNull(credentials.registration(choice.identity.libraryId,choice.identity.actor)) {"Private ownership missing"}
        gate("before-selection")
        selections.select(expected,choice)
        gate("selected")
        choice
    }

    /** Invoked on the new owner's database executor, before normal bootstrap. */
    fun selectedFile(choice: SelectedLibrary): File {
        val file=inspectSelectedFile(choice)
        checkNotNull(credentials.registration(choice.identity.libraryId,choice.identity.actor)) {"Selected library private ownership missing"}
        return file
    }

    fun inspectSelectedFile(choice: SelectedLibrary): File = files.selectedFile(choice)

    /** A newer baseline may arrive before or after the previous pointer commit.
     * Close all old drivers, resolve only those two valid selections, and preserve
     * consent. Never reopen an unfinished stage or replay its outgoing work. */
    suspend fun supersedeAdoption(previous:RestoreSyncJournal.Request,baseline:LibrarySnapshot.Baseline,
        selections:SelectedLibraryStore,active:NotebookStore?):RestoreSyncJournal.Request {
        require(!previous.publish && baseline.generation!=previous.baseline.generation)
        var closed=false
        return exclusive(active,releaseFailure={if(closed)null else it}) {
            closed=true
            val selected=selections.read()
            val source:File
            val target:ReplicaCredentialScope
            if(selected==previous.selected) {
                source=File(previous.source);target=previous.target
            } else {
                check(selected!=null && selected.attempt==previous.attempt) {"Another library was selected"}
                source=files.selectedFile(selected)
                target=ReplicaCredentialScope(previous.target.server,previous.target.account,
                    selected.identity.libraryId,selected.identity.actor)
                check(credentials.read(target)?.enrolled==true) {"Adopted identity not acknowledged"}
                credentials.saveSyncPolicy(target.library,target.replica,
                    credentials.syncPolicy(previous.target.library,previous.target.replica))
            }
            check(db.identity(source)==ReservedIdentity(target.library,target.replica))
            RestoreSyncJournal.Request(io.rhizome.core.assetDigest(UUID.randomUUID().toString().toByteArray()),false,
                source.canonicalPath,selected,target,baseline)
        }
    }

    /** One confirmed replacement, with actual backup content rather than an empty replica.
     * Publication uses the existing atomic selection pointer. Old files are internal fallback,
     * never merged into the replacement; a failed stage cannot change the selected library.
     */
    suspend fun restore(source:File,selections:SelectedLibraryStore,expected:SelectedLibrary?,
        active:NotebookStore?,gate:(String)->Unit={}):SelectedLibrary = exclusive(active) {
        check(selections.read()==expected)
        files.locked(source,"replace-${UUID.randomUUID()}",Reason.HISTORICAL_RESTORE) {request,dir ->
            val backup=db.inspect(source)
            checkNotNull(backup.identity) {"Shared library backup required"}
            val stage=RecoveryFiles.child(dir,"working-${UUID.randomUUID()}.stage")
            db.snapshot(source,stage)
            RestoredDatabase.prepare(stage,request.identity)
            val restored=db.inspect(stage)
            check(restored.identity==request.identity && restored.pending==0L &&
                restored.strokes==backup.strokes && restored.books==backup.books)
            credentials.claimReservedLocal(request.identity.libraryId,request.identity.actor)
            files.publishWorking(dir,stage)
            val replacement=SelectedLibrary(request.attempt,request.identity)
            check(files.selectedFile(replacement).isFile)
            gate("before-selection")
            selections.select(expected,replacement)
            gate("selected")
            replacement
        }
    }

    /** Candidate peer handoff. The host must persist this attempt and pinned
     * baseline before starting and re-enter it after process death; it must not
     * expose a replacement renderer until this method has completed. No fallback
     * to the old outbox, even when an acknowledgement or pointer commit is lost. */
    suspend fun adopt(source:File,attempt:String,bundle:File,baseline:LibrarySnapshot.Baseline,
        oldTarget:ReplicaCredentialScope,selections:SelectedLibraryStore,expected:SelectedLibrary?,
        active:NotebookStore?,create:(File,ReservedIdentity,File,LibrarySnapshot.Baseline)->Unit,
        finish:(File,ReservedIdentity,LibrarySnapshot.Baseline)->Unit,
        acknowledge:suspend (String,String)->LibrarySnapshot.Baseline,
        gate:(String)->Unit={}):SelectedLibrary {
        var driversClosed=false
        return exclusive(active,releaseFailure={if(driversClosed)null else it}) {
        driversClosed=true
        check(db.identity(source)==ReservedIdentity(oldTarget.library,oldTarget.replica))
        check(credentials.read(oldTarget)?.enrolled==true) {"Previous device ownership missing"}
        files.locked(source,attempt,Reason.HISTORICAL_RESTORE) {request,dir ->
            val replacement=SelectedLibrary(request.attempt,request.identity)
            check(selections.read().let {it==expected || it==replacement}) {"Another library was selected"}
            files.pinAdoption(dir,buildJsonObject {
                put("version",1);put("generation",baseline.generation);put("snapshot",baseline.snapshot)
                put("publisher",baseline.publisher);put("high_water",baseline.highWater);put("cursor",baseline.cursor)
                put("server",oldTarget.server);put("account",oldTarget.account)
                put("old_library",oldTarget.library);put("old_replica",oldTarget.replica)
                put("expected",expected?.json() ?: JsonNull)
            })
            // Old local edits remain here, never copied into the adopted owner.
            files.snapshot(request,dir)
            val target=RecoveryFiles.child(dir,"working.forestnote")
            if(!target.exists()) {
                check(selections.read()==expected)
                val stage=RecoveryFiles.child(dir,"working-${UUID.randomUUID()}.stage")
                driversClosed=false
                create(stage,request.identity,bundle,baseline)
                driversClosed=true
                check(db.inspect(stage).let {it.identity==request.identity && it.pending==0L})
                check(credentials.registration(request.identity.libraryId,request.identity.actor)==ReplicaRegistrationState.LOCAL_ONLY)
                gate("adoption-staged")
                files.publishWorking(dir,stage)
            }
            check(files.selectedFile(replacement)==target)
            val targetScope=ReplicaCredentialScope(oldTarget.server,oldTarget.account,request.identity.libraryId,request.identity.actor)
            val key=credentials.prepareEnrollment(targetScope)
            // Exact key and actor survive reply loss. A behind-generation key is
            // allowed ONLY the adoption API, not enrollment or ordinary writes.
            check(runBlocking {acknowledge(request.identity.actor,key.tokenHash)}==baseline)
            credentials.markEnrolled(targetScope,key.tokenHash)
            gate("adoption-acknowledged")
            if(selections.read()!=replacement) selections.select(expected,replacement)
            gate("adoption-selected")
            driversClosed=false
            finish(target,request.identity,baseline)
            driversClosed=true
            // Carry existing consent only after both the server and local owner
            // agree. No previously disabled device is silently enabled.
            credentials.saveSyncPolicy(request.identity.libraryId,request.identity.actor,
                credentials.syncPolicy(oldTarget.library,oldTarget.replica))
            gate("adoption-ready")
            replacement
        }
        }
    }

    suspend fun archive(source: File, attempt: String, reason: Reason, active: NotebookStore? = null,
        gate: (String) -> Unit = {}): RecoveryFiles.Archive = exclusive(active) {
        files.locked(source,attempt,reason) { request,dir -> files.snapshot(request,dir,gate) }
    }

    suspend fun prepare(source: File, attempt: String, reason: Reason, active: NotebookStore? = null,
        gate: (String) -> Unit = {}): RecoveryFiles.Prepared = exclusive(active) {
        files.locked(source,attempt,reason) { request,dir ->
            val archive=files.snapshot(request,dir,gate)
            archive.inspection.identity?.let {
                check(it.libraryId!=request.identity.libraryId && it.actor!=request.identity.actor) { "Recovery must reserve a new identity" }
            }
            val target=RecoveryFiles.child(dir,"working.forestnote")
            if (!target.exists()) {
                val stage=RecoveryFiles.child(dir,"working-${UUID.randomUUID()}.stage")
                createFresh(stage,request.identity) // owns writer; must close before returning
                check(db.inspect(stage).let { it.identity==request.identity && it.pending==0L && it.strokes==0L && it.books.isEmpty() }) {
                    "Fresh replica is not empty or does not match its reservation"
                }
                check(credentials.registration(request.identity.libraryId,request.identity.actor)==ReplicaRegistrationState.LOCAL_ONLY)
                gate("fresh")
                files.publishWorking(dir,stage)
            }
            check(db.inspect(target).identity==request.identity) { "Fresh replica identity mismatch" }
            val registration=checkNotNull(credentials.registration(request.identity.libraryId,request.identity.actor)) {
                "Fresh replica private ownership missing; files preserved"
            }
            gate("prepared")
            RecoveryFiles.Prepared(archive,target,request.identity,registration!=ReplicaRegistrationState.ENROLLED)
        }
    }

    private suspend fun <T> exclusive(active: NotebookStore?,releaseFailure:(Throwable)->Throwable?={it}, body: () -> T): T = withContext(Dispatchers.IO) {
        val lease=owner.reserveRecovery()
        // File preparation is bounded by I/O, not UI cancellation. A caller losing
        // its Activity must not let another owner open while SQLite is still closing.
        withContext(NonCancellable) {
            var failure: Throwable?=null
            try {
                active?.shutdown()
                lease.awaitPreviousClose()
                body()
            } catch(e: Throwable) {
                // Conservative until restart, including an uncertain fresh driver close.
                // The archive/files survive; no second driver is licensed by an error.
                failure=releaseFailure(e); throw e
            } finally { lease.release(failure) }
        }
    }

    companion object {
        /** No shipping entry point yet. Same real Android driver and encrypted vault;
         * paths remain inside the separate qualification APK's private files. */
        fun forQualification(context: Context, owner: StorageOwnerQueue, secrets: SecureCredentialsStore) =
            forPackage(context, owner, secrets)

        /** Recovery under this package's private `filesDir/reader-recovery`: production packages, or the
         * debuggable qualification APK. Android's per-package sandbox keeps the two apart. */
        fun forPackage(context: Context, owner: StorageOwnerQueue, secrets: SecureCredentialsStore): LibraryRecoveryCoordinator {
            val app=context.applicationContext
            check(LibraryPackages.isProduction(app.packageName) || (app.packageName==LibraryPackages.QUALIFICATION &&
                app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0))
            val root=File(app.filesDir,"reader-recovery").canonicalFile
            val database=AndroidRecoveryDatabase()
            return LibraryRecoveryCoordinator(owner,RecoveryFiles(root,database),database,secrets.replicas) { stage,identity ->
                val store=NotebookStore(repoProvider={NotebookRepository.openRecoveryStageForQualification(app,stage)},
                    executor=Executors.newSingleThreadExecutor(),poster={it.run()},secureCredentials=secrets,
                    qualifyReaderStorage=true,recoveryIdentity=identity)
                try { runBlocking {check(store.readerIdentity()==(identity.libraryId to identity.actor))} }
                finally {store.shutdown()}
            }
        }
    }
}
