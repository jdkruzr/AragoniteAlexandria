package com.aragonite.alexandria.app.notes.recovery

import android.content.Context
import com.aragonite.alexandria.app.notes.NotebookStore
import com.aragonite.alexandria.app.notes.StorageOwnerQueue
import com.aragonite.alexandria.app.notes.R
import com.aragonite.alexandria.app.notes.SharedLibraryBackups
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.core.format.LibraryFileKind
import com.aragonite.alexandria.core.format.LibraryFileProbe
import com.aragonite.alexandria.core.format.LibraryPackages
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.ProductionLibraryChoice
import com.aragonite.alexandria.core.format.ProductionLibraryResolver
import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest

/** Which library a [LibraryController] owns: the production library (external storage, created
 * silently, legacy files set aside) or an isolated qualification workspace (private file, explicit Create). */
internal class LibraryHostConfig private constructor(val workspace: String, val production: Boolean) {
    companion object {
        fun qualification(workspace: String) = LibraryHostConfig(workspace, production = false)
        fun production() = LibraryHostConfig("production", production = true)
    }
}

/** The qualification harness and its tests still use this name. */
internal typealias QualificationSetupController = LibraryController

/** Application-lifetime library owner. Activity recreation only reattaches a
 * renderer; it cannot cancel a publication or create a competing database owner.
 * No automatic enrollment, user-backup restore or merge. Previously approved sync
 * can resume publication or adopt an authoritative baseline. */
internal class LibraryController(context: Context, private val config: LibraryHostConfig): LibrarySetupActions {
    constructor(context: Context, workspace: String): this(context, LibraryHostConfig.qualification(workspace))
    private val workspace get()=config.workspace
    /** Qualification diagnostics only; never included in display state or saved settings. */
    @Volatile internal var lastFailure:Exception?=null
        private set
    private val app=context.applicationContext
    private val main=android.os.Handler(android.os.Looper.getMainLooper())
    private val owner=StorageOwnerQueue()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    internal val restoreSync=RestoreSyncFlow(app,workspace)
    private val mutable=MutableStateFlow(LibrarySetupState(SetupStatus.BUSY,text(R.string.setup_checking)))
    val state=mutable.asStateFlow()
    @Volatile private var active: NotebookStore?=null
    private var choice: SelectedLibrary?=null
    private var source: File?=null
    private var attempt: String?=null
    private var pendingReason: Reason?=null
    private var prepared: RecoveryFiles.Prepared?=null
    private var archive: File?=null
    private var importedRequest:ImportedRecoveryActivation.Request?=null
    private var reviewedHash:String?=null
    private var replacement:SharedLibraryBackups.Verified?=null
    /** Production: the library file name the resolver chose ([ProductionLibraryResolver]). */
    private var productionFile:String?=null
    @Volatile internal var restoration:Deferred<Boolean>?=null
        private set
    internal val hasReplacement get()=replacement!=null
    internal val interactive get()=workspace=="interactive"
    internal fun queueReplacement(copy:SharedLibraryBackups.Verified,expectedOwner:NotebookStore) {
        check(readerStore()===expectedOwner && replacement==null && !restoreSync.state.value.busy && !restoreSync.hasPending)
        replacement=copy
    }
    /** App lifetime job: losing the UI cannot cancel a database publication. */
    internal fun restoreQueued(cleanup:Job?,gate:(String)->Unit={}):Deferred<Boolean> = scope.async {
        val copy=replacement ?: return@async false
        replacement=null
        mutable.value=mutable.value.copy(status=SetupStatus.BUSY,detail=text(R.string.library_backup_working))
        try {
            cleanup?.join()
            val old=active
            service().restore(copy.file,selections(),choice,old,gate)
            active=null
            load()
            check(state.value.status==SetupStatus.SELECTED)
            mutable.value=mutable.value.copy(detail=text(R.string.library_restore_complete))
            true
        } catch(e:Exception) {
            lastFailure=e;active=null
            mutable.value=LibrarySetupState(SetupStatus.STOPPED,text(R.string.library_restore_failed))
            false
        }
    }.also {restoration=it}
    @Synchronized internal fun adoptSyncedLibrary(cleanup:Job?):Deferred<Boolean> {
        restoration?.takeIf{it.isActive}?.let{return it}
        return scope.async {
        mutable.value=mutable.value.copy(status=SetupStatus.BUSY,detail=text(R.string.restore_sync_adopting))
        try {
            cleanup?.join()
            restoreSync.adopt(supersede={request,baseline ->
                val old=active;active=null
                service().supersedeAdoption(request,baseline,selections(),old)
            }) {request,bundle,ack ->
                val secrets=SecureCredentialsStore(backend())
                val database=AndroidAdoptionDatabase(app,secrets)
                val old=active;active=null
                service().adopt(File(request.source),request.attempt,bundle,request.baseline,request.target,
                    selections(),request.selected,old,database::create,database::finish,ack,restoreSync.checkpoint)
            }
            load();true
        } catch(e:Exception) {
            lastFailure=e
            mutable.value=LibrarySetupState(SetupStatus.STOPPED,text(R.string.restore_sync_retry_detail))
            false
        }
        }.also {restoration=it}
    }
    internal data class Imports(val copies:List<SharedLibraryBackups.Copy> = emptyList(),val chosen:String?=null,
        val inspection:RecoveryInspection?=null,val pending:Boolean=false)
    private val imported=MutableStateFlow(Imports())
    val imports=imported.asStateFlow()
    private fun backups()=SharedLibraryBackups(File(app.filesDir,"library-backups"))
    private fun activation()=ImportedRecoveryActivation(backend(),workspace,backups(),service(),selections())
    private val initialId get()="setup-$workspace"
    private fun text(id:Int)=app.getString(id)
    private fun backend()=EncryptedPrefsCredentialsBackend(app)
    private fun selections()=SelectedLibraryStore(backend(),workspace)
    private fun service()=LibraryRecoveryCoordinator.forPackage(app,owner,SecureCredentialsStore(backend()))

    init {
        check(if(config.production) LibraryPackages.isProduction(app.packageName) else app.packageName==LibraryPackages.QUALIFICATION)
        require(workspace.matches(Regex("[A-Za-z0-9_-]{1,40}")))
        scope.launch {
            try {
                if(restoreSync.pendingAdoption()!=null) adoptSyncedLibrary(null).await() else loadSafely()
                runCatching {imported.value=imported.value.copy(copies=backups().copies())}
            } catch(e:Exception) {lastFailure=e;mutable.value=LibrarySetupState(SetupStatus.STOPPED,text(R.string.restore_sync_retry_detail))}
        }
    }

    private suspend fun closeActive() {active?.shutdown();active=null}
    internal fun readerStore():NotebookStore {
        check(mutable.value.status in setOf(SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED)) {"Library setup is not ready"}
        return checkNotNull(active)
    }
    private suspend fun loadSafely() {
        try {load()} catch(_: CancellationException) {throw CancellationException()}
        catch(e: Exception) {lastFailure=e;mutable.value=LibrarySetupState(SetupStatus.STOPPED,
            text(R.string.setup_not_opened),archiveAvailable=archive?.isFile==true)}
    }

    private suspend fun load() {
        closeActive()
        // Read errors must not be confused with an absent pointer.
        choice=try {selections().read()} catch(_: Exception) {
            mutable.value=LibrarySetupState(SetupStatus.PRIVATE_UNAVAILABLE,
                text(R.string.setup_selection_unavailable))
            return
        }
        val selected=choice
        if(selected==null && config.production) {
            if(!resolveProductionPrimary()) return
        } else source=if(selected==null) app.getDatabasePath("reader-qualification-$initialId.db").canonicalFile
            else service().inspectSelectedFile(selected)
        val file=checkNotNull(source)
        // A confirmed whole-library replacement supersedes the historical activation wizard.
        importedRequest=if(selected?.attempt?.startsWith("replace-")==true) null else activation().pending(selected)
        importedRequest?.let {request ->
            check(request.current==file.canonicalPath) {"Pending recovery belongs to another current library"}
            val verified=activation().verify(request)
            reviewedHash=request.hash
            imported.value=imported.value.copy(chosen=request.copy,inspection=verified.inspection,pending=true)
            mutable.value=LibrarySetupState(SetupStatus.PREPARATION_PENDING,text(R.string.import_activation_pending))
            return
        }
        if(!file.exists()) {
            check(selected==null)
            mutable.value=LibrarySetupState(SetupStatus.EMPTY,text(R.string.setup_empty))
            return
        }
        val identity=checkNotNull(AndroidRecoveryDatabase().identity(file)) {"Source identity unavailable"}
        val suffix=MessageDigest.getInstance("SHA-256").digest("${identity.libraryId}:${identity.actor}".toByteArray())
            .joinToString("") {"%02x".format(it)}.take(20)
        attempt="ui-$workspace-$suffix"
        archive=File(app.filesDir,"reader-recovery/${attempt}/archive.forestnote").canonicalFile.takeIf {it.isFile}
            ?: selected?.let {File(file.parentFile,"archive.forestnote").takeIf {it.isFile}}
        pendingReason=service().pendingReason(file,checkNotNull(attempt))
        val registration=try {ReplicaCredentialsStore(backend()).registration(identity.libraryId,identity.actor)}
        catch(_: ReplicaRecordInvalid) {null}
        catch(_: ReplicaIdentityMismatch) {null}
        catch(_: Exception) {
            mutable.value=LibrarySetupState(SetupStatus.PRIVATE_UNAVAILABLE,
                text(R.string.setup_private_unavailable),
                identity.libraryId,archive!=null)
            return
        }
        if(pendingReason!=null) {
            mutable.value=LibrarySetupState(SetupStatus.PREPARATION_PENDING,
                text(R.string.setup_pending),identity.libraryId,archive!=null)
            return
        }
        if(registration==null) {
            mutable.value=LibrarySetupState(SetupStatus.RECOVERY_REQUIRED,
                text(R.string.setup_missing_ownership),identity.libraryId,archive!=null)
            return
        }
        val expected=selected
        val secrets=SecureCredentialsStore(backend())
        active=NotebookStore.createOwned(owner,repoProvider={
            check(selections().read()==expected) {"Selection changed before open"}
            if(expected==null) {
                check(AndroidRecoveryDatabase().identity(file)==identity)
                checkNotNull(secrets.replicas.registration(identity.libraryId,identity.actor))
                if(config.production) NotebookRepository.openProductionShared(app,checkNotNull(productionFile))
                else NotebookRepository.openIsolatedQualification(app,initialId)
            } else NotebookRepository.openSelectedRecoveryForQualification(app,service().selectedFile(expected))
        },poster={main.post(it)},secureCredentials=secrets,qualifyReaderStorage=true)
        check(active!!.readerIdentity()==(identity.libraryId to identity.actor))
        if(config.production && selected==null) ProductionLibraryLocation.recordOpened(backend(),file,app)
        // Restore only this device's previously saved consent; startup never enrolls.
        active!!.sharedSyncSettings(app)
        mutable.value=LibrarySetupState(if(selected==null) SetupStatus.LOCAL_ONLY else SetupStatus.SELECTED,
            text(if(selected==null) R.string.setup_local_ready else R.string.setup_selected_ready),identity.libraryId,archive!=null,
            legacyFile=legacyFile?.path)
        restoreSync.attach(active!!,file,selected)
    }

    /** Production: a legacy-synced library left untouched beside the one in use (for the one-time notice). */
    private var legacyFile:File?=null

    /** Picks the production library from read-only probes. True when [source] is an activated
     * library ready for the ordinary open below; otherwise the state already says why not. */
    private suspend fun resolveProductionPrimary(): Boolean {
        repeat(2) {
            val snapshot=ProductionLibraryLocation.gather(app,backend())
            when(val plan=ProductionLibraryLocation.plan(snapshot.facts)) {
                ProductionLibraryLocation.Plan.NeedsStorageChoice -> {
                    mutable.value=LibrarySetupState(SetupStatus.NEEDS_STORAGE_CHOICE,text(R.string.setup_storage_choice)); return false
                }
                ProductionLibraryLocation.Plan.NeedsStoragePermission -> {
                    mutable.value=LibrarySetupState(SetupStatus.NEEDS_STORAGE_PERMISSION,text(R.string.setup_storage_permission)); return false
                }
                is ProductionLibraryLocation.Plan.Use -> {
                    legacyFile=if(plan.legacySetAside) snapshot.file(ProductionLibraryResolver.DEFAULT) else null
                    val choice=plan.choice
                    productionFile=choice.filename
                    source=snapshot.file(choice.filename)
                    when(choice) {
                        is ProductionLibraryChoice.Open -> return true
                        is ProductionLibraryChoice.Activate -> {
                            mutable.value=LibrarySetupState(SetupStatus.NEEDS_ACTIVATION,text(R.string.setup_activation_needed)); return false
                        }
                        is ProductionLibraryChoice.Refuse -> {
                            mutable.value=LibrarySetupState(SetupStatus.STOPPED,text(R.string.setup_file_refused)); return false
                        }
                        is ProductionLibraryChoice.Create -> {
                            // Silent first-run (or set-aside) creation; the next pass opens it as usual.
                            active=NotebookStore.createOwned(owner,repoProvider={
                                check(!checkNotNull(source).exists()) {"Library appeared during creation"}
                                NotebookRepository.openProductionShared(app,choice.filename)
                            },poster={main.post(it)},secureCredentials=SecureCredentialsStore(backend()),qualifyReaderStorage=true)
                            active!!.readerIdentity()
                            closeActive()
                        }
                    }
                }
            }
        }
        error("Created library did not resolve")
    }

    /** One-way, user-confirmed: install shared storage into a never-synced writer library in place,
     * after a read-only safety copy. */
    fun activate()=action({it.status==SetupStatus.NEEDS_ACTIVATION},text(R.string.setup_activating)) {
        val file=checkNotNull(source)
        val filename=checkNotNull(productionFile)
        ProductionLibraryLocation.snapshotBeforeActivation(app,file)
        active=NotebookStore.createOwned(owner,repoProvider={
            check(LibraryFileProbe.probe(file).kind==LibraryFileKind.UNSYNCED_WRITER) {"Library changed before activation"}
            NotebookRepository.openProductionShared(app,filename)
        },poster={main.post(it)},secureCredentials=SecureCredentialsStore(backend()),qualifyReaderStorage=true,
            retireUnjoinedLegacySync=true)
        active!!.readerIdentity()
        load()
    }

    /** First run without All files access: keep the library in app-private storage. */
    fun keepPrivate()=action({it.status==SetupStatus.NEEDS_STORAGE_CHOICE},text(R.string.setup_checking)) {
        ProductionLibraryLocation.keepPrivate(app)
        loadSafely()
    }

    /** After the user granted (or declined) All files access in system settings. */
    fun recheckStorage()=action({it.status in setOf(SetupStatus.NEEDS_STORAGE_CHOICE,SetupStatus.NEEDS_STORAGE_PERMISSION)},
        text(R.string.setup_checking)) {loadSafely()}

    private fun action(allowed: (LibrarySetupState)->Boolean, message: String, body: suspend ()->Unit) {
        val before=mutable.value
        if(before.busy || !allowed(before)) return
        mutable.value=before.copy(status=SetupStatus.BUSY,detail=message)
        scope.launch {
            try {body()} catch(_: CancellationException) {throw CancellationException()}
            catch(e: Exception) {lastFailure=e;mutable.value=before.copy(status=SetupStatus.STOPPED,
                detail=text(R.string.setup_stopped),archiveAvailable=archive?.isFile==true)}
        }
    }

    override fun retry()=action({it.status==SetupStatus.PRIVATE_UNAVAILABLE},text(R.string.setup_checking_private)) {loadSafely()}
    override fun create()=action({it.status==SetupStatus.EMPTY},text(R.string.setup_creating)) {
        check(selections().read()==null)
        check(!app.getDatabasePath("reader-qualification-$initialId.db").exists())
        val secrets=SecureCredentialsStore(backend())
        active=NotebookStore.createOwned(owner,repoProvider={NotebookRepository.openIsolatedQualification(app,initialId)},
            poster={main.post(it)},secureCredentials=secrets,qualifyReaderStorage=true)
        active!!.readerIdentity()
        load()
    }
    override fun prepare(reason: Reason)=action({it.canPrepare || it.canResume},text(R.string.setup_preparing)) {
        importedRequest?.let {request -> prepareImported(request);return@action}
        val chosen=pendingReason ?: reason
        val old=active;active=null
        prepared=service().prepare(checkNotNull(source),checkNotNull(attempt),chosen,old)
        archive=prepared!!.archive.file
        pendingReason=chosen
        mutable.value=LibrarySetupState(SetupStatus.PREPARED,
            text(R.string.setup_prepared),
            prepared!!.identity.libraryId,true)
    }
    override fun useFresh()=action({it.canSwitch},text(R.string.setup_selecting)) {
        importedRequest?.let {request ->
            activation().select(request,checkNotNull(prepared))
            prepared=null;importedRequest=null;imported.value=imported.value.copy(pending=false)
            load()
            mutable.value=mutable.value.copy(detail=text(R.string.import_activation_selected))
            return@action
        }
        val old=active;active=null
        service().select(selections(),choice,checkNotNull(prepared),old)
        prepared=null;pendingReason=null;archive=null
        load()
    }
    override fun inspect() {
      val before=state.value
      action({it.archiveAvailable},text(R.string.setup_inspecting)) {
        val result=service().inspect(checkNotNull(archive))
        val detail=app.getString(R.string.setup_archive_summary,result.inspection.strokes,result.inspection.pending,
            result.inspection.books.count {it.complete},result.inspection.books.size)
        mutable.value=before.copy(detail=detail,identity=result.inspection.identity?.libraryId.orEmpty())
      }
    }
    fun refreshCopies() {
        val before=state.value
        action({!it.busy},text(R.string.setup_inspecting)) {
            imported.value=imported.value.copy(copies=backups().copies())
            mutable.value=before
        }
    }
    fun chooseCopy(name:String) {
        val before=state.value
        action({importedRequest==null && it.status in setOf(SetupStatus.EMPTY,SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED)},text(R.string.setup_inspecting)) {
            val verified=backups().inspect(name)
            reviewedHash=RecoveryFiles.digest(verified.file)
            imported.value=imported.value.copy(chosen=name,inspection=verified.inspection)
            mutable.value=before
        }
    }
    fun prepareChosenCopy()=action({imported.value.chosen!=null && importedRequest==null &&
        it.status in setOf(SetupStatus.EMPTY,SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED)},text(R.string.setup_preparing)) {
        val request=activation().begin(checkNotNull(source),checkNotNull(imported.value.chosen),choice,checkNotNull(reviewedHash))
        importedRequest=request
        imported.value=imported.value.copy(pending=true)
        prepareImported(request)
    }
    private suspend fun prepareImported(request:ImportedRecoveryActivation.Request) {
        prepared=activation().prepare(request,active)
        active=null;archive=prepared!!.archive.file
        mutable.value=LibrarySetupState(SetupStatus.PREPARED,text(R.string.import_activation_prepared),prepared!!.identity.libraryId,true)
    }
}
