package com.aragonite.alexandria.app.notes.recovery

import android.content.Context
import com.aragonite.alexandria.app.notes.*
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.*
import com.aragonite.alexandria.core.reader.*
import com.aragonite.alexandria.core.format.ForestNoteRegistry
import io.rhizome.core.*
import io.rhizome.http.HttpAssetTransport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Base64
import java.util.UUID

internal enum class RestoreSyncPhase { NONE, RESTORED, WORKING, APPROVAL, RETRY, SUPERSEDED, HANDOFF, COMPLETE }
internal data class RestoreSyncState(val phase:RestoreSyncPhase=RestoreSyncPhase.NONE,val target:ReplicaCredentialScope?=null) {
    val busy get()=phase==RestoreSyncPhase.WORKING
    val handoff get()=phase==RestoreSyncPhase.HANDOFF
}

/** App-lifetime orchestration, not Activity-owned. Only explicit approval can
 * publish. Startup may read a receipt or adopt an already-authoritative baseline. */
internal class RestoreSyncFlow(context:Context,workspace:String,
    private val enrollment:EnrollmentTransport=HttpsEnrollmentTransport(),
    private val client:(ReplicaCredentialScope,String)->RestoreSyncClient={t,k->RestoreSyncClient(t.server,k)},
    private val assets:(ReplicaCredentialScope,String)->AssetAccess={t,k->HttpAssetTransport(t.server.trimEnd('/')+"/sync/assets/v1","Bearer $k")},
) {
    private val app=context.applicationContext
    private val backend=EncryptedPrefsCredentialsBackend(app)
    private val credentials=ReplicaCredentialsStore(backend)
    internal val journal=RestoreSyncJournal(backend,workspace)
    private val root get()=File(app.filesDir,"library-sync-restore").canonicalFile
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutex=Mutex()
    private val mutable=MutableStateFlow(RestoreSyncState())
    val state=mutable.asStateFlow()
    private data class Binding(val store:NotebookStore,val source:File,val selected:SelectedLibrary?)
    @Volatile private var binding:Binding?=null
    private var observer:Job?=null
    @Volatile internal var lastFailure:Exception?=null;private set
    @Volatile internal var hasPending=false;private set
    @Volatile internal var hasAdoption=false;private set
    internal var checkpoint:(String)->Unit={}
    fun attach(store:NotebookStore,source:File,selected:SelectedLibrary?) {
        binding=Binding(store,source,selected)
        observer?.cancel()
        observer=scope.launch {
            inspect()
            store.sharedSyncControls.status.collect {
                if(it is ForegroundSyncStatus.Blocked) inspect()
            }
        }
    }
    private fun dir(id:String):File {
        check(root.exists() || root.mkdirs())
        val file=File(root,id)
        check(file.exists() || file.mkdir())
        check(file.isDirectory && file.canonicalFile==file.absoluteFile)
        return file
    }
    private fun requireOwner(r:RestoreSyncJournal.Request):Binding {
        val b=checkNotNull(binding)
        check(!b.store.isClosingForReplacement && b.source.canonicalPath==r.source && b.selected==r.selected) {"Library owner changed"}
        return b
    }
    private suspend fun key(r:RestoreSyncJournal.Request)=checkNotNull(credentials.read(r.target)).also{check(it.enrolled)}
    private suspend fun failed(e:Exception) {
        lastFailure=e
        mutable.value=mutable.value.copy(phase=RestoreSyncPhase.RETRY)
    }
    /** Read-only discovery on initial attachment and terminal sync admission. */
    private suspend fun inspect()=mutex.withLock {
        try {
            val b=binding ?: return@withLock
            val pending=journal.read()
            hasPending=pending!=null;hasAdoption=pending?.publish==false
            if(pending!=null) {
                if(pending.publish) resumePublisher(pending,null)
                else mutable.value=RestoreSyncState(RestoreSyncPhase.HANDOFF,pending.target)
                return@withLock
            }
            if(b.store.isRestoredSnapshot()) {
                val id=b.store.readerIdentity()
                mutable.value=RestoreSyncState(RestoreSyncPhase.RESTORED,credentials.selectedScope(id.first,id.second))
                return@withLock
            }
            val id=b.store.readerIdentity()
            val target=credentials.selectedScope(id.first,id.second) ?: return@withLock
            if(!credentials.syncPolicy(id.first,id.second).enabled) return@withLock
            val token=credentials.read(target)?.takeIf{it.enrolled} ?: return@withLock
            val remote=client(target,token.token).state()
            if(!remote.needsAdoption) return@withLock
            val baseline=checkNotNull(remote.baseline);check(baseline.generation==remote.generation)
            check(binding===b)
            val request=RestoreSyncJournal.Request(assetDigest(UUID.randomUUID().toString().toByteArray()),false,
                b.source.canonicalPath,b.selected,target,baseline)
            journal.begin(request)
            hasPending=true;hasAdoption=true
            mutable.value=RestoreSyncState(RestoreSyncPhase.HANDOFF,target)
        } catch(e:CancellationException){throw e}
        catch(e:AssetException) {
            // Older servers lack the restore API; normal sync still owns their
            // admission. Do not turn a harmless unsupported probe into a restore.
            if(e.status!=404 || journal.read()!=null) failed(e)
        } catch(e:Exception){failed(e)}
    }
    fun retry() {scope.launch {inspect()}}
    @Synchronized fun approve(server:String,account:String,password:String):Boolean {
        if(state.value.busy || state.value.handoff || state.value.phase==RestoreSyncPhase.SUPERSEDED) return false
        val approval=try{EnrollmentApproval(account.trim(),password)}catch(_:Exception){return false}
        val endpoint=try{ReplicaCredentialScope(server.trim().trimEnd('/'),approval.account,"validation","validation").server}catch(_:Exception){return false}
        mutable.value=mutable.value.copy(phase=RestoreSyncPhase.WORKING)
        scope.launch {mutex.withLock {
            mutable.value=mutable.value.copy(phase=RestoreSyncPhase.WORKING)
            try {
                journal.read()?.let {r ->
                    check(r.publish && r.target.server==endpoint && r.target.account==approval.account)
                    resumePublisher(r,approval);return@withLock
                }
                val b=checkNotNull(binding);check(b.store.isRestoredSnapshot())
                val id=b.store.readerIdentity();val target=ReplicaCredentialScope(endpoint,approval.account,id.first,id.second)
                val key=credentials.prepareEnrollment(target)
                mutable.value=RestoreSyncState(RestoreSyncPhase.WORKING,target)
                if(!key.enrolled) {
                    check(enrollment.enroll(target,key.tokenHash,approval)==EnrollmentResult.CONFIRMED) {"Enrollment not confirmed"}
                    credentials.markEnrolled(target,key.tokenHash)
                }
                val remote=client(target,key.token).state();check(!remote.needsAdoption) {"Publishing replica is no longer current"}
                val requestId=assetDigest(UUID.randomUUID().toString().toByteArray())
                val directory=dir(requestId)
                val manifest=PublicationSnapshot.write(b.store,directory)
                check(binding===b)
                val baseline=LibrarySnapshot.Baseline(remote.generation,LibrarySnapshot.hash(File(directory,"baseline.zip")),manifest.publisher,manifest.highWater,0)
                val request=RestoreSyncJournal.Request(requestId,true,b.source.canonicalPath,b.selected,target,baseline)
                journal.begin(request);hasPending=true;checkpoint("publication-pinned")
                resumePublisher(request,approval)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){failed(e)}
        }}
        return true
    }
    private suspend fun resumePublisher(r:RestoreSyncJournal.Request,approval:EnrollmentApproval?) {
        val b=requireOwner(r);val k=key(r);val remote=client(r.target,k.token)
        mutable.value=RestoreSyncState(RestoreSyncPhase.WORKING,r.target)
        try {
        var receipt=remote.receipt(r.id)
        if(receipt==null) {
            if(supersededPublisher(r,remote.state())) return
            if(approval==null) {mutable.value=RestoreSyncState(RestoreSyncPhase.APPROVAL,r.target);return}
            val zip=RecoveryFiles.child(dir(r.id),"baseline.zip")
            check(LibrarySnapshot.hash(zip)==r.baseline.snapshot)
            b.store.withReader {LibrarySnapshot.beginPublication(it,r.baseline.generation,r.baseline.snapshot,
                LibrarySnapshot.Manifest(Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables).schemaHash(),r.target.replica,r.baseline.highWater))}
            check(remote.upload(zip,assets(r.target,k.token))==r.baseline.snapshot)
            checkpoint("publication-uploaded")
            receipt=remote.publish(r.id,r.baseline.generation,r.baseline.snapshot,r.target.replica,
                "Basic "+Base64.getEncoder().encodeToString("${approval.account}:${approval.password}".toByteArray()))
        }
        check(receipt.snapshot==r.baseline.snapshot && receipt.publisher==r.target.replica && receipt.highWater==r.baseline.highWater)
        checkpoint("publication-receipt")
        check(requireOwner(r)===b)
        b.store.withReader {LibrarySnapshot.finishPublication(it,r.baseline.generation,receipt)}
        credentials.saveSyncPolicy(r.target.library,r.target.replica,ReplicaSyncPolicy(enabled=true))
        journal.finish(r)
        hasPending=false
        mutable.value=RestoreSyncState(RestoreSyncPhase.COMPLETE,r.target)
        b.store.sharedSyncSettings(app)?.refresh()
        } catch(e:AssetException) {
            if(e.status!=409 || !supersededPublisher(r,remote.state())) throw e
        }
    }
    private fun latest(state:RestoreSyncClient.State)=checkNotNull(state.baseline).also {
        check(it.generation==state.generation) {"Inconsistent server baseline"}
    }
    private suspend fun supersededPublisher(r:RestoreSyncJournal.Request,state:RestoreSyncClient.State):Boolean {
        if(state.generation==r.baseline.generation) return false
        latest(state)
        credentials.saveSyncPolicy(r.target.library,r.target.replica,ReplicaSyncPolicy(enabled=false))
        requireOwner(r).store.sharedSyncSettings(app)?.refresh()
        mutable.value=RestoreSyncState(RestoreSyncPhase.SUPERSEDED,r.target)
        return true
    }
    /** Separate destructive confirmation; never converts an old publish approval
     * into a new upload. Leaving this prompt keeps the local library offline. */
    @Synchronized fun acceptLatest():Boolean {
        if(state.value.phase!=RestoreSyncPhase.SUPERSEDED) return false
        mutable.value=mutable.value.copy(phase=RestoreSyncPhase.WORKING)
        scope.launch {mutex.withLock {
            try {
                val r=checkNotNull(journal.read());check(r.publish);requireOwner(r)
                val remote=client(r.target,key(r).token).state()
                check(remote.generation!=r.baseline.generation)
                val next=r.copy(id=assetDigest(UUID.randomUUID().toString().toByteArray()),publish=false,baseline=latest(remote))
                // Local restore remains fenced throughout. Consent is persisted
                // before the atomic intent switch so restart cannot lose it.
                credentials.saveSyncPolicy(r.target.library,r.target.replica,ReplicaSyncPolicy(enabled=true))
                journal.supersede(r,next);hasPending=true;hasAdoption=true
                checkpoint("publication-superseded")
                mutable.value=RestoreSyncState(RestoreSyncPhase.HANDOFF,next.target)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){failed(e)}
        }}
        return true
    }
    suspend fun pendingAdoption()=withContext(Dispatchers.IO){journal.read().also {
        hasPending=it!=null;hasAdoption=it?.publish==false
    }?.takeUnless{it.publish}}
    /** Host drains renderers before calling. Each baseline has its own immutable
     * stage/identity. Supersession atomically pins a new attempt, never retargets
     * a half-imported database. Bounded retries avoid looping during repeated restores. */
    suspend fun adopt(supersede:suspend (RestoreSyncJournal.Request,LibrarySnapshot.Baseline)->RestoreSyncJournal.Request,
        perform:suspend (RestoreSyncJournal.Request,File,suspend(String,String)->LibrarySnapshot.Baseline)->Unit)=mutex.withLock {
        var r=checkNotNull(journal.read());check(!r.publish)
        try {
          repeat(3) {
            mutable.value=RestoreSyncState(RestoreSyncPhase.WORKING,r.target)
            val k=key(r);val remote=client(r.target,k.token)
            suspend fun advance():Boolean {
                val state=remote.state()
                if(state.generation==r.baseline.generation) return false
                val next=supersede(r,latest(state))
                check(next.baseline==latest(state))
                journal.supersede(r,next);r=next
                checkpoint("adoption-superseded")
                return true
            }
            if(advance()) return@repeat
            try {
            val directory=dir(r.id)
            val bundle=File(directory,"baseline.zip")
            if(!bundle.exists()) {
                val stage=File(directory,"download-${UUID.randomUUID()}.stage")
                remote.download(r.baseline,stage)
                java.nio.file.Files.move(stage.toPath(),bundle.toPath())
                java.nio.channels.FileChannel.open(directory.toPath(),java.nio.file.StandardOpenOption.READ).use{it.force(true)}
            }
            check(LibrarySnapshot.hash(bundle)==r.baseline.snapshot)
            checkpoint("adoption-downloaded")
            perform(r,bundle){actor,hash->remote.adopt(r.baseline,actor,hash)}
            journal.finish(r);hasPending=false;hasAdoption=false;mutable.value=RestoreSyncState(RestoreSyncPhase.COMPLETE,r.target)
            return@withLock
            } catch(e:AssetException) {
                if(e.status!=409 || !advance()) throw e
            }
          }
          error("Shared library changed repeatedly; retry the saved adoption")
        } catch(e:Exception){failed(e);throw e}
    }
}
