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
import kotlinx.coroutines.flow.first
import java.util.UUID

/** Library-as-home host: Notebooks + Books shelves and the reader over the process-wide library owner
 * ([AlexandriaHosts]). The class name must contain "ActivityRead" for the iReader edge gesture. */
open class LibraryActivityRead:ComponentActivity() {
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
    private var exports:PreparedExportSession?=null
    private var exportToken:String?=null
    private var exportResult:ActivityResult?=null
    private val exportPicker=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {result ->
        exportResult=result;deliverExportResult()
    }
    private lateinit var content:android.widget.FrameLayout
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        exportToken=state?.getString("notebookExportToken")
        ui.launch {
            try {
                // Rotation during replacement reattaches to the app job; never reopen the old owner.
                AlexandriaHosts.owner(this@LibraryActivityRead)?.restoration?.takeIf {intent.getBooleanExtra(RETURN_TO_SETUP,false)}?.let {job ->
                    setContentView(TextView(this@LibraryActivityRead).apply {setText(R.string.library_backup_working)})
                    if(!job.await()) {libraryUnavailable();return@launch}
                    intent.removeExtra(RETURN_TO_SETUP);intent.putExtra(RESTORED_LIBRARY,true)
                }
                ReaderHostSession.cleanup?.join()
                // The owner opens asynchronously at process start; wait for it to settle.
                if(AlexandriaHosts.injectedStore==null) AlexandriaHosts.owner(this@LibraryActivityRead)?.state?.first {!it.busy}
                // Production: storage choice, missing access, upgrade or recovery come before the Library.
                if(AlexandriaHosts.harness==null) {
                    val controller=checkNotNull(AlexandriaHosts.owner(this@LibraryActivityRead))
                    if(controller.state.value.status !in READY) {showAttention(controller);return@launch}
                }
                val owner=AlexandriaHosts.injectedStore ?: checkNotNull(AlexandriaHosts.owner(this@LibraryActivityRead)).readerStore()
                store=owner
                owner.enableDiagnostics(applicationContext)
                owner.calendarJobs(applicationContext)
                val cache=withContext(Dispatchers.IO) {applicationContext.cacheDir}
                val library=owner.readerLibraryForQualification(cache)
                libraryAccess=library
                exports=owner.exports(cache)
                // Search catches up in the background; failure leaves search unavailable, nothing else.
                ui.launch {runCatching {owner.searchIndexer(applicationContext)}.onFailure {android.util.Log.w("LibraryActivityRead","search index unavailable",it)}}
                deliverExportResult()
                ui.launch {exports!!.state.collect {if(resumed) presentExport(it)}}
                // Explicit instrumentation owners inject their own deterministic recognition engine.
                if(AlexandriaHosts.injectedStore==null) {
                    val endpoint=owner.endpointJobs(applicationContext)
                    library.enableRecognition {RoutingReaderRecognitionEngine(applicationContext,endpoint)}
                    owner.recognitionJobs(applicationContext).start()
                }
                backend=BackendDetector.detect(this@LibraryActivityRead).backend.also {it.setInputSuspended(true)}
                StatusBarPolicy.apply(this@LibraryActivityRead,backend)
                val shared=AlexandriaHosts.injectedStore==null || (AlexandriaHosts.harness?.sharedLibrary==true)
                sharedLibraryEnabled=shared
                val view=createReaderHost(library)
                host=view;AlexandriaHosts.harness?.readerView(view)
                view.exportDigest={book,title -> chooseDigestFormat(owner,library,book,title)}
                content=android.widget.FrameLayout(this@LibraryActivityRead).apply {addView(view)}
                setContentView(content)
                restoreWatcher=RestoreHandoffWatcher(this@LibraryActivityRead,::returnToSetup)
                if(resumed) view.resume()
                if(resumed) owner.resumeReaderWork() else owner.pauseReaderWork()
                if(intent.getBooleanExtra(RETURN_TO_SETUP,false)) returnToSetup()
                else if(intent.getBooleanExtra(RESTORED_LIBRARY,false)) {
                    showLibrary()
                    android.widget.Toast.makeText(this@LibraryActivityRead,R.string.library_restore_complete,android.widget.Toast.LENGTH_LONG).show()
                }
                if(shared && state==null && !intent.getBooleanExtra(RESTORED_LIBRARY,false) && !intent.getBooleanExtra(RETURN_TO_SETUP,false) &&
                    deepLink(intent)==null && annotationLink(intent)==null) {
                    val settings=owner.syncSettings()
                    if(settings.alexandriaStartView=="LAST_NOTEBOOK") {
                        owner.startupNotebook()?.let {id ->
                            launchingWriter=true
                            startActivity(Intent(this@LibraryActivityRead,AlexandriaHosts.notebook)
                                .putExtra(NotebookActivityNote.NOTEBOOK,id))
                        }
                    }
                }
                if(resumed) restoreWatcher?.resume()
                // Pulled rows never re-query a showing shelf on their own; a new device would sit on
                // an empty Books shelf after its first sync. Conflated: one reload per burst.
                ui.launch {owner.remoteApplied.collect {rev ->
                    if(rev<=0L) return@collect
                    // While a book covers the Library, remember the change; showLibrary catches up.
                    if(libraryView?.visibility==android.view.View.VISIBLE) {libraryView?.remoteChanged();libraryView?.notebookChanged()}
                    else libraryStale=true
                }}
                if(AlexandriaHosts.harness==null) {
                    if(!routeDeepLink(intent)) showLegacyNoticeOnce()
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {showUnavailable()}
        }
    }
    private fun createReaderHost(library:ReaderLibraryAccess)=ReaderHostView(this,library,{pickBook()},
        {backend?.refreshUiFrame(it);AlexandriaHosts.harness?.uiRefreshed()},
        {book -> ReaderHostSession.rendered=book;ui.launch {store?.changeSettings {it.copy(lastReaderBook=book)}}},backend,
        if(sharedLibraryEnabled) ({showLibrary()}) else null,{openSettings()},::retryReader, startupBook={
            if(!sharedLibraryEnabled || intent.getBooleanExtra(RESTORED_LIBRARY,false)) null else {
                val settings=checkNotNull(store).syncSettings()
                settings.lastReaderBook.takeIf {settings.alexandriaStartView=="LAST_BOOK" && it.isNotBlank() &&
                    runCatching {library.bookAvailable(it)}.getOrDefault(false)}
            }
        },revealReaderPrompt={closeLibrary()},catchUp={store?.catchUp()==true})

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
                backend=BackendDetector.detect(this@LibraryActivityRead).backend.also {it.setInputSuspended(true)}
                val replacement=createReaderHost(checkNotNull(libraryAccess))
                content.removeView(failed);content.addView(replacement,0)
                host=replacement;AlexandriaHosts.harness?.readerView(replacement)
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
            libraryView=SharedLibraryView(this,owner,library,{book,annotations -> openBook(book,annotations)},{pickBook()},{closeLibrary()},onBookChanged={book,deleted,title ->
                if(ReaderHostSession.rendered==book) {
                    if(deleted) recreate() // Dispose the now-trashed render lease; return to the same shelf.
                    else host?.takeUnless {it.rendererUnavailable}?.web?.evaluateJavascript("window.forestReadLibraryTitle?.(${org.json.JSONObject.quote(book)},${org.json.JSONObject.quote(title)})",null)
                }
            },onOpenNotebook=if(AlexandriaHosts.injectedStore==null || (AlexandriaHosts.harness?.writer==true)) ({notebook ->
                openNotebookPage(notebook,null)
            }) else null,onCreateNotebook=if(AlexandriaHosts.injectedStore==null || (AlexandriaHosts.harness?.writer==true)) ({name,folder ->
                if(!launchingWriter && host?.editing!=true) {
                    val creation=PendingNotebookCreation {geometry,done ->
                        owner.createNotebook(name,folder,geometry.longAxis,geometry.width,geometry.height,done)
                    }
                    library.libraryUi.notebookCreation=creation
                    launchingWriter=true;libraryView?.remember();backend?.setInputSuspended(true)
                    startActivity(Intent(this,AlexandriaHosts.notebook)
                        .putExtra(NotebookActivityNote.CREATION,creation.id))
                }
            }) else null,onExportNotebooks={ids,format ->
                if(ids.isEmpty() || exports?.start(owner.notebookExportJob(ids,format))!=true) exportNotice(R.string.library_export_busy)
            },onOpenSettings={openSettings()},onSearchEverywhere={showGlobalSearch(it)},onOpenAnnotation={book,annotation -> openBook(book,false,annotation)},
                onExportDigest={query,title,format ->
                    val job=com.aragonite.alexandria.app.notes.search.DigestExporter.job(this,{owner.searchIndexer(applicationContext)},library,query,title,format)
                    if(exports?.start(job)!=true) exportNotice(R.string.library_export_busy)
                }).also {content.addView(it)}
        }
        libraryView?.visibility=android.view.View.VISIBLE
        if(libraryStale) {libraryStale=false;libraryView?.remoteChanged();libraryView?.notebookChanged()}
        refreshLibraryAfterDraw()
    }
    /** Rows from another device landed while the Library was hidden behind a book. */
    private var libraryStale=false
    /** Open [book] from the Library (optionally its Annotations tab, or straight at [annotation]). */
    private fun openBook(book:String,annotations:Boolean,annotation:String?=null) {ui.launch {
        try {
            if(host?.openFromLibrary(book,annotations,annotation)==true) {hideGlobalSearch();closeLibrary()}
            else if(host?.rendererUnavailable==true) closeLibrary()
            else {
                showLibrary()
                android.widget.Toast.makeText(this@LibraryActivityRead,"Book Could Not Be Opened",android.widget.Toast.LENGTH_LONG).show()
            }
        } catch(e:CancellationException) {throw e}
        catch(_:Exception) {showLibrary();android.widget.Toast.makeText(this@LibraryActivityRead,"Book Could Not Be Opened",android.widget.Toast.LENGTH_LONG).show()}
        finally {libraryView?.openingFinished()}
    }}
    /** One book's Digest from inside the reader: pick a format, then the usual save flow. */
    private fun chooseDigestFormat(owner:NotebookStore,library:ReaderLibraryAccess,book:String,title:String) {
        val formats=listOf(R.string.digest_export_markdown to com.aragonite.alexandria.app.notes.search.DigestFormat.MARKDOWN,
            R.string.digest_export_zip to com.aragonite.alexandria.app.notes.search.DigestFormat.MARKDOWN_ZIP,
            R.string.digest_export_pdf to com.aragonite.alexandria.app.notes.search.DigestFormat.PDF)
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.digest_export_heading,title))
            .setItems(formats.map {getString(it.first)}.toTypedArray()) {_,which ->
                val job=com.aragonite.alexandria.app.notes.search.DigestExporter.job(this,{owner.searchIndexer(applicationContext)},library,
                    com.aragonite.alexandria.core.format.search.SearchQuery(containerId=book),title,formats[which].second)
                if(exports?.start(job)!=true) exportNotice(R.string.library_export_busy)
            }.setNegativeButton(R.string.tags_cancel,null).show()
    }
    private var globalSearch:com.aragonite.alexandria.app.notes.search.GlobalSearchView?=null
    /** Search Everywhere covers the shelves; opening a notebook keeps it for Back, a book closes it. */
    private fun showGlobalSearch(preset:com.aragonite.alexandria.app.notes.search.GlobalSearchLogic.Preset) {
        val owner=store ?: return
        if(host?.editing==true) return
        val view=globalSearch ?: com.aragonite.alexandria.app.notes.search.GlobalSearchView(this,
            {owner.searchIndexer(applicationContext)},{owner.readerLibraryForQualification(applicationContext.cacheDir).tags()},
            onOpen={doc -> openSearchResult(doc)},onClose={hideGlobalSearch()},onShowOnShelf={matches ->
                hideGlobalSearch()
                if(matches.hasNotebooks) libraryView?.showNotebookMatches(matches.folders,matches.notebooks)
                else libraryView?.showBookMatches(matches.books)
            }).also {
            globalSearch=it;content.addView(it,android.widget.FrameLayout.LayoutParams(-1,-1))
        }
        view.bringToFront();view.show(preset);refreshLibraryAfterDraw()
    }
    private fun hideGlobalSearch() {globalSearch?.visibility=android.view.View.GONE;refreshLibraryAfterDraw()}
    private fun openSearchResult(doc:com.aragonite.alexandria.core.format.search.SearchDoc) {
        val opened=when(doc.kind) {
            com.aragonite.alexandria.core.format.search.SearchDocKind.FOLDER -> {hideGlobalSearch();libraryView?.openFolder(doc.itemId);true}
            com.aragonite.alexandria.core.format.search.SearchDocKind.NOTEBOOK -> openNotebookPage(doc.itemId,null)
            com.aragonite.alexandria.core.format.search.SearchDocKind.PAGE -> doc.containerId?.let {openNotebookPage(it,doc.itemId)} ?: false
            com.aragonite.alexandria.core.format.search.SearchDocKind.BOOK -> {openBook(doc.itemId,false);true}
            com.aragonite.alexandria.core.format.search.SearchDocKind.ANNOTATION -> doc.containerId?.let {openBook(it,false,doc.itemId);true} ?: false
        }
        if(!opened) android.widget.Toast.makeText(this,R.string.search_open_failed,android.widget.Toast.LENGTH_LONG).show()
    }
    /** The destination owns the refresh: never scrub the departing Writer's last frame. */
    private fun refreshLibraryAfterDraw() {
        val view=libraryView ?: return
        libraryRefresh.request(view,{resumed && hasWindowFocus() && libraryView===view}) {
            backend?.refreshUiFrame(it)
            AlexandriaHosts.harness?.libraryRefreshed()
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
        startActivity(Intent(this,AlexandriaHosts.settings))
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent);setIntent(intent)
        if(intent.getBooleanExtra(RETURN_TO_SETUP,false)) returnToSetup() else routeDeepLink(intent)
    }
    private fun deepLink(intent:Intent?)=intent?.data?.toString()?.let {com.aragonite.alexandria.app.notes.caldav.ForestNoteLink.parse(it)}
    /** `alexandria://notebook/{nb}/page/{pg}` (CalDAV task links): open that page in the writer. */
    private fun annotationLink(intent:Intent?)=intent?.data?.toString()?.let {com.aragonite.alexandria.app.notes.caldav.ForestNoteLink.parseAnnotation(it)}
    private fun routeDeepLink(intent:Intent?):Boolean {
        annotationLink(intent)?.let {link ->
            if(store==null || host==null || host?.editing==true) return false
            intent?.data=null
            openBook(link.bookId,false,link.annotationId);return true
        }
        val target=deepLink(intent) ?: return false
        if(store==null || launchingWriter || host?.editing==true) return false
        intent?.data=null // Consumed: recreation or Back must not reopen it.
        return openNotebookPage(target.notebookId,target.pageId)
    }
    /** Hand the shelf to the writer at [notebook] (and [page], if given). Refused while a writer
     * launch is pending or reader ink is being edited. */
    private fun openNotebookPage(notebook:String,page:String?):Boolean {
        if(launchingWriter || host?.editing==true) return false
        launchingWriter=true;libraryView?.remember();backend?.setInputSuspended(true)
        startActivity(Intent(this,AlexandriaHosts.notebook).putExtra(NotebookActivityNote.NOTEBOOK,notebook).apply {
            if(page!=null) data=android.net.Uri.parse(com.aragonite.alexandria.app.notes.caldav.ForestNoteLink.native(notebook,page))
        })
        return true
    }
    private var attention:LibraryAttentionView?=null
    private fun showAttention(controller:com.aragonite.alexandria.app.notes.recovery.LibraryController) {
        val view=LibraryAttentionView(this,controller) {finish()}
        attention=view;setContentView(view)
        ui.launch {controller.state.collect {state ->
            if(state.status in READY) {attention=null;recreate()} else view.render(state)
        }}
    }
    /** Once per set-aside file: the legacy-synced library stays untouched; this device starts fresh and re-syncs. */
    private suspend fun showLegacyNoticeOnce() {
        val legacy=AlexandriaHosts.owner(this)?.state?.value?.legacyFile ?: return
        val vault=com.aragonite.alexandria.app.notes.caldav.EncryptedPrefsCredentialsBackend(applicationContext)
        if(withContext(Dispatchers.IO) {vault.getString(LEGACY_NOTICE_KEY)}==legacy || isFinishing || isDestroyed) return
        val acknowledge={ui.launch(Dispatchers.IO) {vault.putString(LEGACY_NOTICE_KEY,legacy)}}
        val dialog=android.app.AlertDialog.Builder(this).setTitle(R.string.library_legacy_title)
            .setMessage(getString(R.string.library_legacy_message,legacy))
            .setNegativeButton(R.string.library_legacy_later) {_,_->acknowledge()}
            .setPositiveButton(R.string.library_legacy_connect) {_,_->
                acknowledge()
                startActivity(Intent(this,AlexandriaHosts.settings).putExtra(SettingsActivity.OPEN_SYNC,true))
            }.setCancelable(false).create()
        dialog.show()
        listOf(android.app.AlertDialog.BUTTON_POSITIVE,android.app.AlertDialog.BUTTON_NEGATIVE).forEach {LibrarySurfaceStyle.action(dialog.getButton(it))}
    }
    companion object {
        const val RETURN_TO_SETUP="returnToLibrarySetup";const val RESTORED_LIBRARY="restoredLibrary"
        private const val LEGACY_NOTICE_KEY="library.legacy-notice.v1"
        private val READY=setOf(com.aragonite.alexandria.app.notes.recovery.SetupStatus.LOCAL_ONLY,
            com.aragonite.alexandria.app.notes.recovery.SetupStatus.SELECTED)
    }
    /** The owner cannot serve the Library right now (setup, recovery, storage access or a failed restore). */
    protected open fun libraryUnavailable() {
        if(AlexandriaHosts.harness?.libraryUnavailable(this)==true) {finish();return}
        showUnavailable()
    }
    private fun showUnavailable() =
        setContentView(TextView(this).apply {setText(R.string.shared_reader_unavailable);EinkUiStyle.text(this,R.dimen.eink_ui_body_text)})
    private fun returnToSetup() {
        val replacement=AlexandriaHosts.owner(this)?.hasReplacement==true
        val adoption=AlexandriaHosts.owner(this)?.restoreSync?.state?.value?.handoff==true
        if(leavingForSetup || (!replacement && !adoption && (launchingWriter || host?.editing==true))) return
        leavingForSetup=true
        libraryView?.close();libraryView=null
        host?.pause();store?.pauseReaderWork()
        val cleanup=host?.dispose()
        ReaderHostSession.cleanup=cleanup
        host=null;AlexandriaHosts.harness?.readerView(null)
        content.removeAllViews()
        content.addView(TextView(this).apply {
            setText(R.string.shared_sync_opening_setup);EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
            setBackgroundColor(android.graphics.Color.WHITE)
        })
        val restored=when {
            replacement->AlexandriaHosts.owner(this)!!.restoreQueued(cleanup)
            adoption->AlexandriaHosts.owner(this)!!.adoptSyncedLibrary(cleanup)
            else->null
        }
        ui.launch {
            // Finish render/cache users before setup can prepare or replace the owner's library.
            cleanup?.join()
            if(restored?.await()==true) {
                startActivity(Intent(this@LibraryActivityRead,AlexandriaHosts.library)
                    .putExtra(RESTORED_LIBRARY,true))
            } else {libraryUnavailable();return@launch}
            finish()
        }
    }
    @Deprecated("Book import uses the platform picker callback")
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
            catch(_:Exception) {android.widget.Toast.makeText(this@LibraryActivityRead,"Import Failed; Original File Preserved",android.widget.Toast.LENGTH_LONG).show()}
        }
    }
    override fun onResume() {
        super.onResume()
        attention?.let {view -> AlexandriaHosts.owner(this)?.state?.value?.let(view::resumed)}
        restoreWatcher?.resume()
        StatusBarPolicy.apply(this,backend)
        if(leavingForSetup) return
        if(store?.isClosingForReplacement==true) {finish();return}
        resumed=true
        openingSettings=false
        if(launchingWriter) libraryView?.notebookChanged()
        launchingWriter=false;store?.resumeReaderWork();host?.resume()
        // Coming back to the app: fetch what other devices did meanwhile (positions, books, ink).
        store?.wakeExistingSharedSync()
        // Settings may have changed while away (the Settings host is a separate Activity).
        ui.launch {store?.syncSettings()?.let {backend?.setFullRefreshInterval(it.fullRefreshEvery)}}
        exports?.state?.value?.let {presentExport(it)}
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("notebookExportToken",exportToken)
        super.onSaveInstanceState(outState)
    }
    private fun exportNotice(message:Int) = android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
    private fun presentExport(state:PreparedExportSession.State) {
        val session=exports ?: return
        when(state) {
            is PreparedExportSession.State.Ready -> if(session.claim(state.ticket)) {
                exportToken=state.ticket.id
                try {exportPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE);type=state.ticket.target.mimeType
                    putExtra(Intent.EXTRA_TITLE,state.ticket.target.fileName)
                })} catch(_:Exception) {
                    exportToken=null;session.picked(state.ticket.id,null);exportNotice(R.string.library_export_failed)
                }
            }
            is PreparedExportSession.State.Preparing -> exportNotice(R.string.library_export_preparing)
            is PreparedExportSession.State.Writing -> exportNotice(R.string.library_export_writing)
            is PreparedExportSession.State.Finished -> if(session.acknowledge(state)) {
                if(state.ticket.kind==ExportJob.Kind.NOTEBOOKS) libraryView?.notebooksExported()
                android.widget.Toast.makeText(this,getString(R.string.library_export_finished,state.ticket.target.fileName),android.widget.Toast.LENGTH_LONG).show()
            }
            is PreparedExportSession.State.Failed -> if(session.acknowledge(state)) {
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
    @Deprecated("Back guards the active document edit")
    override fun onBackPressed() {
        if(globalSearch?.visibility==android.view.View.VISIBLE) {hideGlobalSearch();return}
        if(host?.cancelReaderPrompt()==true)return
        if(libraryView?.visibility==android.view.View.VISIBLE) {moveTaskToBack(true);return}
        if(host?.editing==true) {android.widget.Toast.makeText(this,"Finish Or Cancel Writing First",android.widget.Toast.LENGTH_SHORT).show();return}
        if(sharedLibraryEnabled) showLibrary() else super.onBackPressed()
    }
    override fun onDestroy() {
        restoreWatcher?.close()
        libraryRefresh.cancel()
        libraryView?.close();globalSearch?.dispose()
        ui.cancel();host?.let {ReaderHostSession.cleanup=it.dispose()}
        AlexandriaHosts.harness?.readerViewGone(host)
        backend?.release();super.onDestroy()
    }
}
