package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import com.aragonite.alexandria.core.ink.BackendDetector
import com.aragonite.alexandria.core.ink.InkBackend

/** Borrows the already-selected owner. Activity Back restores the exact caller, reader or writer. */
class SettingsQualificationActivity:Activity() {
    private var page:SharedSettingsView?=null
    private var store:NotebookStore?=null
    private var backend:InkBackend?=null
    private var resumed=false
    private val frameRefresh=AfterDrawRefresh()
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
        val books=owner.readerLibraryForQualification(applicationContext.cacheDir)
        page=SharedSettingsView(this,owner,books,{finish()},if(ReaderHostQualificationSession.store==null) ({
            // Clear any borrowed writer first; Reader owns the render-cleanup barrier to setup.
            startActivity(Intent(this,ReaderHostQualificationActivity::class.java)
                .putExtra(ReaderHostQualificationActivity.RETURN_TO_SETUP,true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }) else null,saved?.getBundle("settings"),onSectionReady={
            // Invalidate any old section's pending draw; refresh only the new destination.
            frameRefresh.cancel();refreshAfterDraw()
        })
        setContentView(page)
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
    override fun onResume() {super.onResume();resumed=true;store?.resumeReaderWork();refreshAfterDraw()}
    override fun onPause() {
        resumed=false;frameRefresh.cancel()
        if(!isFinishing && !isChangingConfigurations) store?.pauseReaderWork()
        super.onPause()
    }
    override fun onSaveInstanceState(out:Bundle) {page?.let {out.putBundle("settings",it.snapshot())};super.onSaveInstanceState(out)}
    @Deprecated("Settings owns section back navigation")
    override fun onBackPressed() {page?.back() ?: finish()}
    override fun onDestroy() {frameRefresh.cancel();page?.close();backend?.release();super.onDestroy()}
}
