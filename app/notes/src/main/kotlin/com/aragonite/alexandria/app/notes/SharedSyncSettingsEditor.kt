package com.aragonite.alexandria.app.notes

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.widget.*
import com.aragonite.alexandria.app.notes.caldav.ReplicaSyncPolicy
import com.aragonite.alexandria.app.notes.enrollment.*
import com.aragonite.alexandria.app.notes.recovery.*
import android.app.AlertDialog
import kotlinx.coroutines.*

internal class SharedSyncSettingsEditor(context:Context,private val controller:SharedSyncSettingsController,
    private val saved:Bundle?=null,private val onInitialContentReady:()->Unit={},private val restoreSync:RestoreSyncFlow?=null):LinearLayout(context) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private fun LinearLayout.label(id:Int)=TextView(context).apply {setText(id);EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {
        addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private fun LinearLayout.field(id:Int,key:String,type:Int)=EditText(context).apply {
        hint=resources.getString(id);contentDescription=hint;tag=key;isSingleLine=true;inputType=type // inputType last: isSingleLine would drop the password mask
        isSaveEnabled=false;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
        typeface=android.graphics.Typeface.DEFAULT;setHintTextColor(android.graphics.Color.DKGRAY)
        background=LibrarySurfaceStyle.surface(context);setPadding(gap,gap,gap,gap)
    }.also {addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private fun LinearLayout.button(id:Int,key:String)=Button(context).apply {setText(id);tag=key;LibrarySurfaceStyle.action(this)}.also {
        addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private val status:TextView
    private val connectionDescription:TextView
    private val server:EditText
    private val account:EditText
    private val password:EditText
    private val connect:Button
    private val enabled:CheckBox
    private val minutes:EditText
    private val save:Button
    private val retryRestore:Button
    private val latestRestore:Button
    internal var confirmation:AlertDialog?=null;private set
    private var syncState=controller.state.value
    private var restoreState=restoreSync?.state?.value ?: RestoreSyncState()
    private var loaded=false
    private var wasBusy=false
    var initialContentReady=false;private set
    init {
        orientation=VERTICAL;tag="syncSetupEditor"
        val connection=SettingsSection(context,R.string.sync_section_connection,"syncConnectionSection").also {addView(it)}.content
        val schedule=SettingsSection(context,R.string.sync_section_schedule,"syncScheduleSection").also {addView(it)}.content
        status=connection.label(R.string.settings_loading).apply {tag="syncSetupStatus"}
        connectionDescription=connection.label(R.string.sync_setup_description)
        server=connection.field(R.string.sync_setup_server,"syncSetupServer",InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        account=connection.field(R.string.sync_setup_account,"syncSetupAccount",InputType.TYPE_CLASS_TEXT)
        password=connection.field(R.string.sync_setup_password,"syncSetupPassword",InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            importantForAutofill=IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        connection.label(R.string.sync_setup_bound)
        connect=connection.button(R.string.sync_setup_connect,"syncSetupConnect")
        retryRestore=connection.button(R.string.restore_sync_check,"restoreSyncRetry").apply {visibility=GONE;setOnClickListener {restoreSync?.retry()}}
        latestRestore=connection.button(R.string.restore_sync_latest,"restoreSyncLatest").apply {
            visibility=GONE
            setOnClickListener {
                val target=restoreState.target ?: return@setOnClickListener
                confirmation=AlertDialog.Builder(context).setTitle(R.string.restore_sync_latest)
                    .setMessage(resources.getString(R.string.restore_sync_latest_warning,target.server))
                    .setNegativeButton(R.string.library_restore_no,null)
                    .setPositiveButton(R.string.restore_sync_latest) {_,_->restoreSync?.acceptLatest()}
                    .create().also {dialog->dialog.show()
                        listOf(AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_POSITIVE).forEach {LibrarySurfaceStyle.action(dialog.getButton(it))}}
            }
        }
        enabled=CheckBox(context).apply {setText(R.string.sync_setup_enable);tag="syncSetupEnabled";isSaveEnabled=false;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {schedule.addView(it)}
        schedule.label(R.string.sync_setup_minutes)
        minutes=schedule.field(R.string.sync_setup_minutes,"syncSetupMinutes",InputType.TYPE_CLASS_NUMBER)
        schedule.label(R.string.sync_setup_schedule)
        save=schedule.button(R.string.sync_setup_save,"syncSetupSave")
        server.setText(saved?.getString("server").orEmpty());account.setText(saved?.getString("account").orEmpty())
        connect.setOnClickListener {
            val secret=password.text.toString();password.setText("")
            if(syncState.result==EnrollmentResult.RESTORED_LOCAL_ONLY && restoreSync!=null) {
                val endpoint=server.text.toString().trim().trimEnd('/')
                val username=account.text.toString().trim()
                val valid=runCatching {
                    com.aragonite.alexandria.app.notes.caldav.ReplicaCredentialScope(endpoint,username,"validation","validation")
                    EnrollmentApproval(username,secret)
                }.isSuccess
                if(!valid) {status.setText(R.string.sync_setup_invalid);return@setOnClickListener}
                confirmation=AlertDialog.Builder(context).setTitle(R.string.restore_sync_replace)
                    .setMessage(resources.getString(R.string.restore_sync_warning,endpoint))
                    .setNegativeButton(R.string.library_restore_no,null)
                    .setPositiveButton(R.string.restore_sync_replace) {_,_->
                        if(!restoreSync.approve(endpoint,username,secret)) status.setText(R.string.sync_setup_invalid)
                    }.create().also {dialog->dialog.show()
                        listOf(AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_POSITIVE).forEach {LibrarySurfaceStyle.action(dialog.getButton(it))}}
            } else if(!controller.connect(server.text.toString(),account.text.toString(),secret)) status.setText(R.string.sync_setup_invalid)
        }
        save.setOnClickListener {
            val policy=runCatching {ReplicaSyncPolicy(enabled.isChecked,minutes.text.toString().toInt())}.getOrNull()
            if(policy==null || !controller.save(policy)) status.setText(R.string.sync_setup_invalid)
        }
        scope.launch {controller.state.collect {state -> syncState=state;render()}}
        restoreSync?.let {flow -> scope.launch {flow.state.collect {restoreState=it;render()}}}
    }
    private fun render() {
            val state=syncState
            if(state.available && (!loaded || (wasBusy && !state.busy))) {
                state.target?.let {server.setText(it.server);account.setText(it.account)}
                enabled.isChecked=if(!loaded && saved!=null) saved.getBoolean("enabled",state.policy.enabled) else state.policy.enabled
                minutes.setText(if(!loaded) saved?.getString("minutes") ?: state.policy.minutes.toString() else state.policy.minutes.toString())
                loaded=true
            }
            wasBusy=state.busy
            val active=state.available && !state.busy && !restoreState.busy && !restoreState.handoff
            val superseded=restoreState.phase==RestoreSyncPhase.SUPERSEDED
            val restoring=(state.result==EnrollmentResult.RESTORED_LOCAL_ONLY || superseded) && restoreSync!=null
            connectionDescription.setText(if(restoring) R.string.restore_sync_description else R.string.sync_setup_description)
            if(restoring) restoreState.target?.let {server.setText(it.server);account.setText(it.account)}
            val restoreActive=restoring && !state.busy && !restoreState.busy && !restoreState.handoff && !superseded
            server.isEnabled=(!superseded && active && state.target==null) || (restoreActive && restoreState.target==null);account.isEnabled=server.isEnabled
            password.isEnabled=(!superseded && active && state.result!=EnrollmentResult.CONFIRMED) || restoreActive
            connect.isEnabled=password.isEnabled
            connect.setText(if(restoring) R.string.restore_sync_replace else R.string.sync_setup_connect)
            retryRestore.visibility=if(restoring && restoreState.phase in setOf(RestoreSyncPhase.APPROVAL,RestoreSyncPhase.RETRY)) VISIBLE else GONE
            retryRestore.isEnabled=!restoreState.busy
            latestRestore.visibility=if(superseded) VISIBLE else GONE
            enabled.isEnabled=!superseded && active && (state.result==EnrollmentResult.CONFIRMED || state.policy.enabled)
            minutes.isEnabled=active && !superseded;save.isEnabled=active && !superseded
            status.setText(when {
                restoreState.busy->R.string.restore_sync_working
                superseded->R.string.restore_sync_superseded
                restoring && restoreState.phase==RestoreSyncPhase.RETRY->R.string.restore_sync_retry_detail
                restoring && restoreState.phase==RestoreSyncPhase.APPROVAL->R.string.restore_sync_approval
                state.busy->R.string.sync_setup_busy
                else->message(state.result)
            })
            // Initial private-state loading can finish after the first View frame. Notify once,
            // after controls are populated; enrollment/status changes are not page transitions.
            if(!initialContentReady && (state.available || !state.busy)) {
                initialContentReady=true;onInitialContentReady()
            }
    }
    fun snapshot()=Bundle().apply {
        if(!controller.state.value.busy) {
            putString("server",server.text.toString());putString("account",account.text.toString())
            putBoolean("enabled",enabled.isChecked);putString("minutes",minutes.text.toString())
        }
    }
    fun close() {confirmation?.dismiss();confirmation=null;password.setText("");scope.cancel()}
    companion object {
        fun message(result:EnrollmentResult)=when(result) {
            EnrollmentResult.LOCAL_ONLY -> R.string.sync_setup_local
            EnrollmentResult.PREPARED -> R.string.sync_setup_prepared
            EnrollmentResult.CONFIRMED -> R.string.sync_setup_confirmed
            EnrollmentResult.RECOVERY_REQUIRED -> R.string.sync_setup_recovery
            EnrollmentResult.DIFFERENT_TARGET -> R.string.sync_setup_target
            EnrollmentResult.ADMIN_REJECTED -> R.string.sync_setup_rejected
            EnrollmentResult.BINDING_CONFLICT -> R.string.sync_setup_conflict
            EnrollmentResult.SERVER_UNSUPPORTED -> R.string.sync_setup_unsupported
            EnrollmentResult.RETRYABLE -> R.string.sync_setup_retryable
            EnrollmentResult.SECURE_CONNECTION_REQUIRED -> R.string.sync_setup_tls
            EnrollmentResult.REQUEST_REJECTED -> R.string.sync_setup_request
            EnrollmentResult.UNREACHABLE -> R.string.sync_setup_unreachable
            EnrollmentResult.PRIVATE_STORAGE_UNAVAILABLE -> R.string.sync_setup_private
            EnrollmentResult.RESTORED_LOCAL_ONLY -> R.string.library_restore_sync_paused
        }
    }
}
