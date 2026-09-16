package com.aragonite.alexandria.app.notes.enrollment

import com.aragonite.alexandria.app.notes.caldav.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class SharedSyncSettingsState(
    val busy:Boolean=true,val target:ReplicaCredentialScope?=null,
    val policy:ReplicaSyncPolicy=ReplicaSyncPolicy(),val result:EnrollmentResult=EnrollmentResult.LOCAL_ONLY,
    val available:Boolean=false,
)

/** Owner-lifetime commands. Views observe; rotation cannot replay or cancel accepted consent. */
internal class SharedSyncSettingsController(
    private val identity:suspend ()->Pair<String,String>,
    private val credentials:ReplicaCredentialsStore,
    private val enrollment:ReplicaEnrollmentCoordinator,
    private val apply:suspend (ReplicaCredentialScope?,ReplicaSyncPolicy)->Unit,
    dispatcher:CoroutineDispatcher=Dispatchers.IO,
    private val canSync:suspend ()->Boolean={true},
) {
    private val scope=CoroutineScope(SupervisorJob()+dispatcher)
    private val mutable=MutableStateFlow(SharedSyncSettingsState())
    val state=mutable.asStateFlow()
    private var closed=false
    init {scope.launch {perform {reload(applySaved=true)}}}

    private suspend fun reload(applySaved:Boolean=false) {
        if(!canSync()) {
            apply(null,ReplicaSyncPolicy())
            mutable.value=SharedSyncSettingsState(result=EnrollmentResult.RESTORED_LOCAL_ONLY,available=false)
            return
        }
        val (library,replica)=identity()
        val target=credentials.selectedScope(library,replica)
        val policy=credentials.syncPolicy(library,replica)
        val status=if(target==null) EnrollmentResult.LOCAL_ONLY else enrollment.inspect(target.server,target.account)
        check(!policy.enabled || status==EnrollmentResult.CONFIRMED)
        if(applySaved) apply(target,policy)
        mutable.value=SharedSyncSettingsState(true,target,policy,status,true)
    }
    private suspend fun perform(action:suspend ()->Unit) {
        try {action()}
        catch(e:CancellationException) {throw e}
        catch(_:Exception) {
            // Stop network on any uncertain private state; do not substitute defaults and resume.
            runCatching {apply(null,ReplicaSyncPolicy())}
            mutable.value=mutable.value.copy(result=EnrollmentResult.PRIVATE_STORAGE_UNAVAILABLE,available=false)
        } finally {mutable.value=mutable.value.copy(busy=false)}
    }
    @Synchronized private fun submit(action:suspend ()->Unit):Boolean {
        if(closed || mutable.value.busy || !mutable.value.available) return false
        mutable.value=mutable.value.copy(busy=true)
        scope.launch {perform(action)}
        return true
    }
    fun connect(server:String,account:String,password:String):Boolean {
        // Validation failures do not bind a target or consume the private receipt.
        val endpoint=try {
            val supplied=server.trim()
            val value=if(supplied==state.value.target?.server) supplied else supplied.trimEnd('/')
            require(!value.endsWith("/sync/v1") && !value.endsWith("/sync/devices/v1/enroll"))
            ReplicaCredentialScope(value,account.trim(),"validation","validation").server
        } catch(_:Exception) {return false}
        val approval=try {EnrollmentApproval(account.trim(),password)} catch(_:Exception) {return false}
        return submit {
            val result=enrollment.approve(endpoint,approval)
            reload()
            mutable.value=mutable.value.copy(result=result)
        }
    }
    fun save(policy:ReplicaSyncPolicy):Boolean {
        if(policy.enabled && state.value.result!=EnrollmentResult.CONFIRMED) return false
        return submit {
            val (library,replica)=identity()
            // Revoking consent closes the runtime gate before durable I/O can fail.
            if(!policy.enabled) apply(state.value.target,policy)
            credentials.saveSyncPolicy(library,replica,policy)
            reload(applySaved=true)
        }
    }
    @Synchronized fun refresh() {
        if(closed) return
        scope.launch {perform {reload(applySaved=true)}}
    }
    suspend fun close() {
        synchronized(this) {closed=true}
        scope.coroutineContext.job.cancelAndJoin()
        apply(null,ReplicaSyncPolicy())
    }
}
