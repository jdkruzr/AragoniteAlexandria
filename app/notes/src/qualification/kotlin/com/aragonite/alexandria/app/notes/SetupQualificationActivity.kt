package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.Button
import android.content.Intent
import com.aragonite.alexandria.app.notes.recovery.*
import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason
import kotlinx.coroutines.*
import com.aragonite.alexandria.core.ink.BackendDetector
import com.aragonite.alexandria.core.ink.InkBackend

/** Debug-package launcher only. The production WriterHostActivity remains disabled here. */
class SetupQualificationActivity: Activity() {
    private val ui=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private lateinit var view:LibrarySetupView
    private var backend:InkBackend?=null
    private var resumed=false
    private var enteredLibrary=false
    private val frameRefresh=AfterDrawRefresh()
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        enteredLibrary=state?.getBoolean("enteredLibrary") ?: false
        check(packageName=="com.aragonite.alexandria.qualification")
        QualificationHarness.install()
        backend=BackendDetector.detect(this).backend
        val host=SetupQualificationSession.host ?: QualificationSetupController(applicationContext,"interactive").also {SetupQualificationSession.host=it}
        view=LibrarySetupView(this,host,harness=true)
        state?.getString("reason")?.let {saved->runCatching {view.selectedReason=Reason.valueOf(saved)}}
        val reader=Button(this).apply {text="Open ForestRead";isEnabled=false
            setOnClickListener {startActivity(Intent(this@SetupQualificationActivity,ReaderQualificationActivityRead::class.java))}}
        val ink=Button(this).apply {text="Shared Ink Session Check";isEnabled=false
            setOnClickListener {startActivity(Intent(this@SetupQualificationActivity,ReaderInkQualificationActivity::class.java))}}
        val imports=ImportedRecoveryView(this,host)
        val status=android.widget.TextView(this).apply {EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}
        val create=Button(this).apply {setText(R.string.setup_create);LibrarySurfaceStyle.action(this);setOnClickListener {host.create()}}
        val retryUpdate=Button(this).apply {
            setText(R.string.restore_sync_retry);LibrarySurfaceStyle.action(this);visibility=android.view.View.GONE
            setOnClickListener {host.adoptSyncedLibrary(null)}
        }
        val sync=Button(this).apply {
            setText(R.string.import_activation_sync);tag="setupOpenSync";LibrarySurfaceStyle.action(this);isEnabled=false
            setOnClickListener {startActivity(Intent(this@SetupQualificationActivity,SettingsQualificationActivity::class.java)
                .putExtra(SettingsQualificationActivity.OPEN_SYNC,true))}
        }
        setContentView(LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setBackgroundColor(android.graphics.Color.WHITE)
            addView(reader);addView(ink);addView(sync);addView(ScrollView(this@SetupQualificationActivity).apply {
                addView(LinearLayout(this@SetupQualificationActivity).apply {
                    orientation=LinearLayout.VERTICAL
                    if(host.interactive) {addView(status);addView(create);addView(retryUpdate)} else {addView(imports);addView(view);addView(retryUpdate)}
                })
            })
        })
        ui.launch {host.state.collect {
            view.render(it);imports.render(it,host.imports.value)
            status.text=it.detail;create.visibility=if(it.status==SetupStatus.EMPTY) android.view.View.VISIBLE else android.view.View.GONE
            retryUpdate.visibility=if(it.status==SetupStatus.STOPPED && host.restoreSync.hasAdoption) android.view.View.VISIBLE else android.view.View.GONE
            retryUpdate.isEnabled=!it.busy
            reader.isEnabled=it.status in setOf(SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED);ink.isEnabled=reader.isEnabled;sync.isEnabled=reader.isEnabled
            enterLibraryIfReady()
        }}
        ui.launch {host.imports.collect {imports.render(host.state.value,it)}}
    }
    private fun enterLibraryIfReady() {
        val host=SetupQualificationSession.host ?: return
        val state=host.state.value
        // Keep deterministic qualification fixtures and stopped/recovery states on Setup.
        if(!resumed || enteredLibrary || !host.interactive || state.busy ||
            state.status !in setOf(SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED)) return
        enteredLibrary=true
        startActivity(Intent(this,ReaderQualificationActivityRead::class.java))
    }
    override fun onSaveInstanceState(out:Bundle) {out.putString("reason",view.selectedReason.name);out.putBoolean("enteredLibrary",enteredLibrary);super.onSaveInstanceState(out)}
    private fun refreshAfterDraw() {
        if(!resumed) return
        val content=findViewById<android.view.View>(android.R.id.content)
        frameRefresh.request(content,{resumed && hasWindowFocus() && !isFinishing && !isDestroyed &&
            SetupQualificationSession.host?.state?.value?.busy!=true}) {backend?.refreshUiFrame(it)}
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus) refreshAfterDraw() else frameRefresh.cancel()
    }
    override fun onResume() {super.onResume();resumed=true;enterLibraryIfReady();refreshAfterDraw()}
    override fun onPause() {resumed=false;frameRefresh.cancel();super.onPause()}
    override fun onDestroy() {frameRefresh.cancel();backend?.release();ui.cancel();super.onDestroy()}
}

/** The harness's handle on the process-wide owner ([LibraryHost]). */
internal object SetupQualificationSession {
    var host:QualificationSetupController?
        get()=LibraryHost.controller
        set(value) {LibraryHost.controller=value}
}
