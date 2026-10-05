package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import com.aragonite.alexandria.core.ink.BackendDetector
import com.aragonite.alexandria.core.ink.InkBackend
import android.app.AlertDialog
import android.net.Uri
import kotlinx.coroutines.*

/** Borrows the already-selected owner. Activity Back restores the exact caller, reader or writer. */
class SettingsQualificationActivity:Activity() {
    private var page:SharedSettingsView?=null
    private var store:NotebookStore?=null
    private var backend:InkBackend?=null
    private var resumed=false
    private var backups:SharedBackupController?=null
    private val ui=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var pendingRestore:Uri?=null
    private var confirmation:AlertDialog?=null
    private val frameRefresh=AfterDrawRefresh()
    private var restoreWatcher:RestoreHandoffWatcher?=null
    internal var completedFrameRefreshes=0
        private set
    override fun onCreate(saved:Bundle?) {
        super.onCreate(saved)
        check(packageName=="com.aragonite.alexandria.qualification")
        // UI refresh only: Settings never attaches a pen surface or acquires input ownership.
        backend=BackendDetector.detect(this).backend
        val owner=ReaderHostQualificationSession.store ?: runCatching {SetupQualificationSession.host?.readerStore()}.getOrNull()
        if(owner==null) {setContentView(TextView(this).apply {setText(R.string.shared_settings_unavailable)});return}
        store=owner
        owner.enableDiagnostics(applicationContext)
        backups=(lastNonConfigurationInstance as? SharedBackupController) ?: SharedBackupController(applicationContext,owner)
        val books=owner.readerLibraryForQualification(applicationContext.cacheDir)
        page=SharedSettingsView(this,owner,books,{finish()},null,saved?.getBundle("settings") ?: if(intent.getBooleanExtra(OPEN_SYNC,false)) Bundle().apply {putString("section","SYNC")} else null,onSectionReady={
            // Invalidate any old section's pending draw; refresh only the new destination.
            frameRefresh.cancel();refreshAfterDraw()
        },backups=backups,onBackupDocument={export ->
            val intent=if(export) Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type="application/zip";putExtra(Intent.EXTRA_TITLE,"Alexandria-${System.currentTimeMillis()}${AlexandriaBackupArchive.EXTENSION}")
            } else Intent(Intent.ACTION_OPEN_DOCUMENT).apply {type="*/*"}
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            startActivityForResult(intent,if(export) BACKUP_EXPORT else BACKUP_IMPORT)
        },restoreSync=SetupQualificationSession.host?.takeIf {
            runCatching {it.readerStore()===owner}.getOrDefault(false)
        }?.restoreSync)
        setContentView(page)
        restoreWatcher=RestoreHandoffWatcher(this)
        pendingRestore=saved?.getString("pendingRestore")?.let(Uri::parse)
        pendingRestore?.let(::confirmRestore)
        ui.launch {backups!!.state.collect {if(resumed) handoffReplacement()}}
    }
    private fun confirmRestore(uri:Uri) {
        pendingRestore=uri
        ui.launch {
            val name=backups!!.documentName(uri)
            if(pendingRestore!=uri || isFinishing || isDestroyed) return@launch
            confirmation?.dismiss()
            confirmation=AlertDialog.Builder(this@SettingsQualificationActivity)
                .setTitle(R.string.library_restore_title).setMessage(getString(R.string.library_restore_warning,name))
                .setNegativeButton(R.string.library_restore_no) {_,_->pendingRestore=null}
                .setPositiveButton(R.string.library_restore_yes) {_,_->pendingRestore=null;backups?.restore(uri)}
                .setOnCancelListener {pendingRestore=null}.create().also {dialog->
                    dialog.show()
                    listOf(AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE).forEach {LibrarySurfaceStyle.action(dialog.getButton(it))}
                }
        }
    }
    private fun handoffReplacement() {
        val copy=backups?.takeReplacement() ?: return
        try {
            checkNotNull(SetupQualificationSession.host).queueReplacement(copy,checkNotNull(store))
            // Clear the borrowed writer; the reader then drains its render/ink work before closing the owner.
            startActivity(Intent(this,ReaderQualificationActivityRead::class.java)
                .putExtra(ReaderQualificationActivityRead.RETURN_TO_SETUP,true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        } catch(_:Exception) {backups?.handoffFailed()}
    }
    private fun refreshAfterDraw() {
        if(!resumed) return
        val view=findViewById<android.view.View>(android.R.id.content)
        frameRefresh.request(view,{resumed && page?.contentReady!=false && hasWindowFocus() && !isFinishing && !isDestroyed}) {
            backend?.refreshUiFrame(it)
            completedFrameRefreshes++
        }
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus) refreshAfterDraw() else frameRefresh.cancel()
    }
    override fun onResume() {super.onResume();resumed=true;store?.resumeReaderWork();handoffReplacement();restoreWatcher?.resume();refreshAfterDraw()}
    override fun onPause() {
        resumed=false;restoreWatcher?.pause();frameRefresh.cancel()
        if(!isFinishing && !isChangingConfigurations) store?.pauseReaderWork()
        super.onPause()
    }
    override fun onSaveInstanceState(out:Bundle) {page?.let {out.putBundle("settings",it.snapshot())};pendingRestore?.let {out.putString("pendingRestore",it.toString())};super.onSaveInstanceState(out)}
    override fun onRetainNonConfigurationInstance():Any?=backups
    @Deprecated("SAF result bridge for the Activity-based qualification host")
    override fun onActivityResult(request:Int,result:Int,data:Intent?) {
        super.onActivityResult(request,result,data)
        if(result!=RESULT_OK) return
        val uri=data?.data ?: return
        if(backups?.state?.value?.busy==true || pendingRestore!=null) return
        when(request) {BACKUP_EXPORT->backups?.export(uri);BACKUP_IMPORT->confirmRestore(uri)}
    }
    @Deprecated("Settings owns section back navigation")
    override fun onBackPressed() {page?.back() ?: finish()}
    override fun onDestroy() {restoreWatcher?.close();confirmation?.dismiss();ui.cancel();frameRefresh.cancel();page?.close();backend?.release();super.onDestroy()}
    companion object {const val OPEN_SYNC="openSyncSettings";private const val BACKUP_EXPORT=9101;private const val BACKUP_IMPORT=9102}
}
