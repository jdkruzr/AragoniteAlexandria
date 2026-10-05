package com.aragonite.alexandria.app.notes

import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import com.aragonite.alexandria.core.ink.BackendDetector
import com.aragonite.alexandria.core.ink.InkBackend
import kotlinx.coroutines.*
import java.util.UUID

/** Only an explicit test owner or the already-selected setup owner may be used. */
class ReaderQualificationActivityRead:ComponentActivity() {
    private val ui=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var host:ReaderHostView?=null
    private var libraryAccess:ReaderLibraryAccess?=null
    private var sharedLibraryEnabled=false
    private var retryingRenderer=false
    private var store:NotebookStore?=null
    private var backend:InkBackend?=null
    private var resumed=false
    private var restoreWatcher:RestoreHandoffWatcher?=null
    private var launchingWriter=false
    private var leavingForSetup=false
    private var openingSettings=false
    private var libraryView:SharedLibraryView?=null
    private val libraryRefresh=AfterDrawRefresh()
    private var exports:NotebookExportSession?=null
    private var exportToken:String?=null
    private var exportResult:ActivityResult?=null
    private val exportPicker=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {result ->
        exportResult=result;deliverExportResult()
    }
    private lateinit var content:android.widget.FrameLayout
    override fun onCreate(state:Bundle?) {
        super.onCreate(state);check(packageName=="com.aragonite.alexandria.qualification")
        exportToken=state?.getString("notebookExportToken")
        ui.launch {
            try {
                // Rotation during replacement reattaches to the app job; never reopen the old owner.
                SetupQualificationSession.host?.restoration?.takeIf {intent.getBooleanExtra(RETURN_TO_SETUP,false)}?.let {job ->
                    setContentView(TextView(this@ReaderQualificationActivityRead).apply {setText(R.string.library_backup_working)})
                    if(!job.await()) {
                        startActivity(Intent(this@ReaderQualificationActivityRead,SetupQualificationActivity::class.java))
                        finish();return@launch
                    }
                    intent.removeExtra(RETURN_TO_SETUP);intent.putExtra(RESTORED_LIBRARY,true)
                }
                ReaderHostQualificationSession.cleanup?.join()
                val owner=ReaderHostQualificationSession.store ?: checkNotNull(SetupQualificationSession.host).readerStore()
                store=owner
                owner.enableDiagnostics(applicationContext)
                owner.calendarJobs(applicationContext)
                val cache=withContext(Dispatchers.IO) {applicationContext.cacheDir}
                val library=owner.readerLibraryForQualification(cache)
                libraryAccess=library
                exports=owner.notebookExports(cache)
                deliverExportResult()
                ui.launch {exports!!.state.collect {if(resumed) presentExport(it)}}
                // Explicit instrumentation owners inject their own deterministic recognition engine.
                if(ReaderHostQualificationSession.store==null) {
                    val endpoint=owner.endpointJobs(applicationContext)
                    library.enableRecognition {RoutingReaderRecognitionEngine(applicationContext,endpoint)}
                    owner.recognitionJobs(applicationContext).start()
                }
                backend=BackendDetector.detect(this@ReaderQualificationActivityRead).backend.also {it.setInputSuspended(true)}
                StatusBarPolicy.apply(this@ReaderQualificationActivityRead,backend)
                val shared=ReaderHostQualificationSession.store==null || ReaderHostQualificationSession.sharedLibrary
                sharedLibraryEnabled=shared
                val view=createReaderHost(library)
                host=view;ReaderHostQualificationSession.view=view
                content=android.widget.FrameLayout(this@ReaderQualificationActivityRead).apply {addView(view)}
                setContentView(content)
                restoreWatcher=RestoreHandoffWatcher(this@ReaderQualificationActivityRead,::returnToSetup)
                if(resumed) view.resume()
                if(resumed) owner.resumeReaderWork() else owner.pauseReaderWork()
                if(intent.getBooleanExtra(RETURN_TO_SETUP,false)) returnToSetup()
                else if(intent.getBooleanExtra(RESTORED_LIBRARY,false)) {
                    showLibrary()
                    android.widget.Toast.makeText(this@ReaderQualificationActivityRead,R.string.library_restore_complete,android.widget.Toast.LENGTH_LONG).show()
                }
                if(shared && state==null && !intent.getBooleanExtra(RESTORED_LIBRARY,false) && !intent.getBooleanExtra(RETURN_TO_SETUP,false)) {
                    val settings=owner.syncSettings()
                    if(settings.alexandriaStartView=="LAST_NOTEBOOK") {
                        owner.startupNotebook()?.let {id ->
                            launchingWriter=true
                            startActivity(Intent(this@ReaderQualificationActivityRead,WriterQualificationActivityNote::class.java)
                                .putExtra(WriterQualificationActivityNote.NOTEBOOK,id))
                        }
                    }
                }
                if(resumed) restoreWatcher?.resume()
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {setContentView(TextView(this@ReaderQualificationActivityRead).apply {text="Shared Reader Unavailable. Return To Library Setup."})}
        }
    }
    private fun createReaderHost(library:ReaderLibraryAccess)=ReaderHostView(this,library,{pickBook()},
        {backend?.refreshUiFrame(it);ReaderHostQualificationSession.refreshes++},
        {book -> ReaderHostQualificationSession.rendered=book;ui.launch {store?.changeSettings {it.copy(lastReaderBook=book)}}},backend,
        if(sharedLibraryEnabled) ({showLibrary()}) else null,{openSettings()},::retryReader, startupBook={
            if(!sharedLibraryEnabled || intent.getBooleanExtra(RESTORED_LIBRARY,false)) null else {
                val settings=checkNotNull(store).syncSettings()
                settings.lastReaderBook.takeIf {settings.alexandriaStartView=="LAST_BOOK" && it.isNotBlank() &&
                    runCatching {library.bookAvailable(it)}.getOrDefault(false)}
            }
        },revealReaderPrompt={closeLibrary()})

    private fun retryReader(failed:ReaderHostView) {
        if(host!==failed || retryingRenderer || leavingForSetup) return
        retryingRenderer=true
        ui.launch {
            try {
                // Finish old bridge work and release only derived leases. The shared owner and
                // its pending annotation queue survive; no old browser messages are replayed.
                failed.dispose().join()
                if(host!==failed || isFinishing || isDestroyed) return@launch
                // Raw ink helpers bind to their original SurfaceView; a fresh browser needs
                // a fresh backend as well, not an attachment to the destroyed input surface.
                backend?.release()
                backend=BackendDetector.detect(this@ReaderQualificationActivityRead).backend.also {it.setInputSuspended(true)}
                val replacement=createReaderHost(checkNotNull(libraryAccess))
                content.removeView(failed);content.addView(replacement,0)
                host=replacement;ReaderHostQualificationSession.view=replacement
                replacement.coverLibrary(libraryView?.isShown==true)
                if(resumed) replacement.resume()
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {android.util.Log.w("ReaderHost","Renderer retry failed",e);failed.retryRendererFailed()}
            finally {retryingRenderer=false}
        }
    }
    private fun pickBook() {startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {addCategory(Intent.CATEGORY_OPENABLE);type="*/*"},41)}
    private fun showLibrary() {
        if(host?.editing==true) return
        ui.launch {val owner=store ?: return@launch;if(owner.syncSettings().syncOnClose)owner.wakeExistingSharedSync()}
        host?.coverLibrary(true)
        if(libraryView==null) {
            val owner=checkNotNull(store);val library=owner.readerLibraryForQualification(applicationContext.cacheDir)
            libraryView=SharedLibraryView(this,owner,library,{book,annotations -> ui.launch {
                try {
                    if(host?.openFromLibrary(book,annotations)==true) closeLibrary()
                    else if(host?.rendererUnavailable==true) closeLibrary()
                    else {
                        showLibrary()
                        android.widget.Toast.makeText(this@ReaderQualificationActivityRead,"Book Could Not Be Opened",android.widget.Toast.LENGTH_LONG).show()
                    }
                } catch(e:CancellationException) {throw e}
                catch(_:Exception) {showLibrary();android.widget.Toast.makeText(this@ReaderQualificationActivityRead,"Book Could Not Be Opened",android.widget.Toast.LENGTH_LONG).show()}
            }},{pickBook()},{closeLibrary()},onBookChanged={book,deleted,title ->
                if(ReaderHostQualificationSession.rendered==book) {
                    if(deleted) recreate() // Dispose the now-trashed render lease; return to the same shelf.
                    else host?.takeUnless {it.rendererUnavailable}?.web?.evaluateJavascript("window.forestReadLibraryTitle?.(${org.json.JSONObject.quote(book)},${org.json.JSONObject.quote(title)})",null)
                }
            },onOpenNotebook=if(ReaderHostQualificationSession.store==null || ReaderHostQualificationSession.writer) ({notebook ->
                if(!launchingWriter && host?.editing!=true) {
                    launchingWriter=true
                    libraryView?.remember()
                    backend?.setInputSuspended(true)
                    startActivity(Intent(this,WriterQualificationActivityNote::class.java)
                        .putExtra(WriterQualificationActivityNote.NOTEBOOK,notebook))
                }
            }) else null,onCreateNotebook=if(ReaderHostQualificationSession.store==null || ReaderHostQualificationSession.writer) ({name,folder ->
                if(!launchingWriter && host?.editing!=true) {
                    val creation=PendingNotebookCreation {geometry,done ->
                        owner.createNotebook(name,folder,geometry.longAxis,geometry.width,geometry.height,done)
                    }
                    library.libraryUi.notebookCreation=creation
                    launchingWriter=true;libraryView?.remember();backend?.setInputSuspended(true)
                    startActivity(Intent(this,WriterQualificationActivityNote::class.java)
                        .putExtra(WriterQualificationActivityNote.CREATION,creation.id))
                }
            }) else null,onExportNotebooks={ids,format ->
                if(exports?.start(ids,format)!=true) exportNotice(R.string.library_export_busy)
            },onOpenSettings={openSettings()}).also {content.addView(it)}
        }
        libraryView?.visibility=android.view.View.VISIBLE
        refreshLibraryAfterDraw()
    }
    /** The destination owns the refresh: never scrub the departing Writer's last frame. */
    private fun refreshLibraryAfterDraw() {
        val view=libraryView ?: return
        libraryRefresh.request(view,{resumed && hasWindowFocus() && libraryView===view}) {
            backend?.refreshUiFrame(it)
            ReaderHostQualificationSession.libraryRefreshes++
        }
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus) {refreshLibraryAfterDraw();StatusBarPolicy.apply(this,backend)} else libraryRefresh.cancel()
    }
    private fun closeLibrary() {
        libraryRefresh.cancel()
        libraryView?.remember();libraryView?.visibility=android.view.View.GONE;host?.libraryClosed()
    }
    private fun openSettings() {
        if(leavingForSetup || launchingWriter || host?.editing==true) return
        openingSettings=true
        startActivity(Intent(this,SettingsQualificationActivity::class.java))
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent);setIntent(intent)
        if(intent.getBooleanExtra(RETURN_TO_SETUP,false)) returnToSetup()
    }
    companion object {const val RETURN_TO_SETUP="returnToLibrarySetup";const val RESTORED_LIBRARY="restoredLibrary"}
    private fun returnToSetup() {
        val replacement=SetupQualificationSession.host?.hasReplacement==true
        val adoption=SetupQualificationSession.host?.restoreSync?.state?.value?.handoff==true
        if(leavingForSetup || (!replacement && !adoption && (launchingWriter || host?.editing==true))) return
        leavingForSetup=true
        libraryView?.close();libraryView=null
        host?.pause();store?.pauseReaderWork()
        val cleanup=host?.dispose()
        ReaderHostQualificationSession.cleanup=cleanup
        host=null;ReaderHostQualificationSession.view=null
        content.removeAllViews()
        content.addView(TextView(this).apply {
            setText(R.string.shared_sync_opening_setup);EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
            setBackgroundColor(android.graphics.Color.WHITE)
        })
        val restored=when {
            replacement->SetupQualificationSession.host!!.restoreQueued(cleanup)
            adoption->SetupQualificationSession.host!!.adoptSyncedLibrary(cleanup)
            else->null
        }
        ui.launch {
            // Finish render/cache users before setup can prepare or replace the owner's library.
            cleanup?.join()
            if(restored?.await()==true) {
                startActivity(Intent(this@ReaderQualificationActivityRead,ReaderQualificationActivityRead::class.java)
                    .putExtra(RESTORED_LIBRARY,true))
            } else startActivity(Intent(this@ReaderQualificationActivityRead,SetupQualificationActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
    }
    @Deprecated("Qualification uses the platform picker callback")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val uri=data?.data ?: return
        if(requestCode!=41 || resultCode!=RESULT_OK || uri.scheme!="content") return
        ui.launch {
            try {
                val cache=withContext(Dispatchers.IO) {applicationContext.cacheDir}
                val displayName=withContext(Dispatchers.IO) {runCatching {
                    contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                        if(it.moveToFirst())it.getString(0) else null
                    }
                }.getOrNull()}
                checkNotNull(store).readerLibraryForQualification(cache).importBook(UUID.randomUUID().toString(),{
                    checkNotNull(contentResolver.openInputStream(uri))
                },displayName=displayName)
                host?.imported()
                libraryView?.changed()
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {android.widget.Toast.makeText(this@ReaderQualificationActivityRead,"Import Failed; Original File Preserved",android.widget.Toast.LENGTH_LONG).show()}
        }
    }
    override fun onResume() {
        super.onResume()
        restoreWatcher?.resume()
        StatusBarPolicy.apply(this,backend)
        if(leavingForSetup) return
        if(store?.isClosingForReplacement==true) {finish();return}
        resumed=true
        openingSettings=false
        if(launchingWriter) libraryView?.notebookChanged()
        launchingWriter=false;store?.resumeReaderWork();host?.resume()
        // Settings may have changed while away (the Settings host is a separate Activity).
        ui.launch {store?.syncSettings()?.let {backend?.setFullRefreshInterval(it.fullRefreshEvery)}}
        exports?.state?.value?.let {presentExport(it)}
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("notebookExportToken",exportToken)
        super.onSaveInstanceState(outState)
    }
    private fun exportNotice(message:Int) = android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
    private fun presentExport(state:NotebookExportSession.State) {
        val session=exports ?: return
        when(state) {
            is NotebookExportSession.State.Ready -> if(session.claim(state.ticket)) {
                exportToken=state.ticket.id
                try {exportPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE);type=state.ticket.target.mimeType
                    putExtra(Intent.EXTRA_TITLE,state.ticket.target.fileName)
                })} catch(_:Exception) {
                    exportToken=null;session.picked(state.ticket.id,null);exportNotice(R.string.library_export_failed)
                }
            }
            is NotebookExportSession.State.Preparing -> exportNotice(R.string.library_export_preparing)
            is NotebookExportSession.State.Writing -> exportNotice(R.string.library_export_writing)
            is NotebookExportSession.State.Finished -> if(session.acknowledge(state)) {
                libraryView?.notebooksExported()
                android.widget.Toast.makeText(this,getString(R.string.library_export_finished,state.ticket.target.fileName),android.widget.Toast.LENGTH_LONG).show()
            }
            is NotebookExportSession.State.Failed -> if(session.acknowledge(state)) {
                exportNotice(if(state.destinationMayBePartial) R.string.library_export_partial else R.string.library_export_failed)
            }
            else -> Unit
        }
    }
    private fun deliverExportResult() {
        val session=exports ?: return
        val result=exportResult ?: return
        val token=exportToken
        exportToken=null;exportResult=null
        if(token==null) return // Process/owner mismatch: never write a guessed or new export.
        val uri=result.data?.data
        val resolver=applicationContext.contentResolver
        val output:(()->java.io.OutputStream)?=if(result.resultCode==RESULT_OK && uri?.scheme=="content") ({
            checkNotNull(resolver.openOutputStream(uri,"wt")) {"Destination could not be opened"}
        }) else null
        session.picked(token,output)
    }
    override fun onPause() {resumed=false;restoreWatcher?.pause();libraryRefresh.cancel();libraryView?.remember();host?.pause();if(!openingSettings) store?.pauseReaderWork();super.onPause()}
    @Deprecated("Qualification guards the active document edit")
    override fun onBackPressed() {
        if(host?.cancelReaderPrompt()==true)return
        if(libraryView?.visibility==android.view.View.VISIBLE) {moveTaskToBack(true);return}
        if(host?.editing==true) {android.widget.Toast.makeText(this,"Finish Or Cancel Writing First",android.widget.Toast.LENGTH_SHORT).show();return}
        if(sharedLibraryEnabled) showLibrary() else super.onBackPressed()
    }
    override fun onDestroy() {
        restoreWatcher?.close()
        libraryRefresh.cancel()
        libraryView?.close()
        ui.cancel();host?.let {ReaderHostQualificationSession.cleanup=it.dispose()}
        if(ReaderHostQualificationSession.view===host) ReaderHostQualificationSession.view=null
        backend?.release();super.onDestroy()
    }
}
internal object ReaderHostQualificationSession {
    @Volatile var sharedLibrary=false
    @Volatile var writer=false
    @Volatile var refreshes:Int=0
    @Volatile var libraryRefreshes:Int=0
    @Volatile var store:NotebookStore?=null
    @Volatile var view:ReaderHostView?=null
    @Volatile var rendered:String?=null
    @Volatile var cleanup:Job?=null
}
