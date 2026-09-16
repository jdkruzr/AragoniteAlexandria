package com.aragonite.alexandria.app.notes

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.widget.*
import com.aragonite.alexandria.app.notes.caldav.ReplicaSyncPolicy
import com.aragonite.alexandria.app.notes.enrollment.*
import kotlinx.coroutines.*

internal class SharedSyncSettingsEditor(context:Context,private val controller:SharedSyncSettingsController,
    saved:Bundle?=null,private val onInitialContentReady:()->Unit={}):LinearLayout(context) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private fun LinearLayout.label(id:Int)=TextView(context).apply {setText(id);EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {
        addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private fun LinearLayout.field(id:Int,key:String,type:Int)=EditText(context).apply {
        hint=resources.getString(id);contentDescription=hint;tag=key;inputType=type;isSingleLine=true
        isSaveEnabled=false;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
        typeface=android.graphics.Typeface.DEFAULT;setHintTextColor(android.graphics.Color.DKGRAY)
        background=LibrarySurfaceStyle.surface(context);setPadding(gap,gap,gap,gap)
    }.also {addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private fun LinearLayout.button(id:Int,key:String)=Button(context).apply {setText(id);tag=key;LibrarySurfaceStyle.action(this)}.also {
        addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private val status:TextView
    private val server:EditText
    private val account:EditText
    private val password:EditText
    private val connect:Button
    private val enabled:CheckBox
    private val minutes:EditText
    private val save:Button
    private var loaded=false
    private var wasBusy=false
    var initialContentReady=false;private set
    init {
        orientation=VERTICAL;tag="syncSetupEditor"
        val connection=SettingsSection(context,R.string.sync_section_connection,"syncConnectionSection").also {addView(it)}.content
        val schedule=SettingsSection(context,R.string.sync_section_schedule,"syncScheduleSection").also {addView(it)}.content
        status=connection.label(R.string.settings_loading).apply {tag="syncSetupStatus"}
        connection.label(R.string.sync_setup_description)
        server=connection.field(R.string.sync_setup_server,"syncSetupServer",InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        account=connection.field(R.string.sync_setup_account,"syncSetupAccount",InputType.TYPE_CLASS_TEXT)
        password=connection.field(R.string.sync_setup_password,"syncSetupPassword",InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            importantForAutofill=IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        connection.label(R.string.sync_setup_bound)
        connect=connection.button(R.string.sync_setup_connect,"syncSetupConnect")
        enabled=CheckBox(context).apply {setText(R.string.sync_setup_enable);tag="syncSetupEnabled";isSaveEnabled=false;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {schedule.addView(it)}
        schedule.label(R.string.sync_setup_minutes)
        minutes=schedule.field(R.string.sync_setup_minutes,"syncSetupMinutes",InputType.TYPE_CLASS_NUMBER)
        schedule.label(R.string.sync_setup_schedule)
        save=schedule.button(R.string.sync_setup_save,"syncSetupSave")
        server.setText(saved?.getString("server").orEmpty());account.setText(saved?.getString("account").orEmpty())
        connect.setOnClickListener {
            val secret=password.text.toString();password.setText("")
            if(!controller.connect(server.text.toString(),account.text.toString(),secret)) status.setText(R.string.sync_setup_invalid)
        }
        save.setOnClickListener {
            val policy=runCatching {ReplicaSyncPolicy(enabled.isChecked,minutes.text.toString().toInt())}.getOrNull()
            if(policy==null || !controller.save(policy)) status.setText(R.string.sync_setup_invalid)
        }
        scope.launch {controller.state.collect {state ->
            if(state.available && (!loaded || (wasBusy && !state.busy))) {
                state.target?.let {server.setText(it.server);account.setText(it.account)}
                enabled.isChecked=if(!loaded && saved!=null) saved.getBoolean("enabled",state.policy.enabled) else state.policy.enabled
                minutes.setText(if(!loaded) saved?.getString("minutes") ?: state.policy.minutes.toString() else state.policy.minutes.toString())
                loaded=true
            }
            wasBusy=state.busy
            val active=state.available && !state.busy
            server.isEnabled=active && state.target==null;account.isEnabled=server.isEnabled
            password.isEnabled=active && state.result!=EnrollmentResult.CONFIRMED
            connect.isEnabled=password.isEnabled
            enabled.isEnabled=active && (state.result==EnrollmentResult.CONFIRMED || state.policy.enabled)
            minutes.isEnabled=active;save.isEnabled=active
            status.setText(if(state.busy) R.string.sync_setup_busy else message(state.result))
            // Initial private-state loading can finish after the first View frame. Notify once,
            // after controls are populated; enrollment/status changes are not page transitions.
            if(!initialContentReady && (state.available || !state.busy)) {
                initialContentReady=true;onInitialContentReady()
            }
        }}
    }
    fun snapshot()=Bundle().apply {
        if(!controller.state.value.busy) {
            putString("server",server.text.toString());putString("account",account.text.toString())
            putBoolean("enabled",enabled.isChecked);putString("minutes",minutes.text.toString())
        }
    }
    fun close() {password.setText("");scope.cancel()}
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
            EnrollmentResult.PRIVATE_STORAGE_UNAVAILABLE -> R.string.sync_setup_private
            EnrollmentResult.RESTORED_LOCAL_ONLY -> R.string.library_restore_sync_paused
        }
    }
}
