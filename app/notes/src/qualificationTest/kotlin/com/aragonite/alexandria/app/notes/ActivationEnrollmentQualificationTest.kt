package com.aragonite.alexandria.app.notes

import android.content.Context
import android.os.Bundle
import android.os.Process
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.EnrollmentResult
import com.aragonite.alexandria.app.notes.recovery.*
import com.aragonite.alexandria.core.ink.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Four independent processes, real native controls, default HTTPS/network callbacks.
 * Only the workspace and tiny document are synthetic. No injected transport or consent.
 */
class ActivationEnrollmentQualificationTest {
    @Test fun recoveredReplicaEnrollsPullsAndReopens()=runBlocking<Unit> {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        check(context.packageName=="com.aragonite.alexandria.qualification")
        val args=InstrumentationRegistry.getArguments()
        val run=checkNotNull(args.getString("runId")).also {require(it.matches(Regex("tls_[0-9]{13}")))}
        val invocation=checkNotNull(args.getString("invocation"))
        val phase=checkNotNull(args.getString("phase"))
        val phases=listOf("activation-seed","activation-prepare","activation-pull","activation-reopen")
        require(phase in phases && args.getString("httpsProxyPort")==null)
        val server=checkNotNull(args.getString("httpsServer")).also {
            require(it.matches(Regex("https://[a-z0-9-]+\\.trycloudflare\\.com/[0-9a-f]{64}")))
        }
        val password=checkNotNull(args.getString("httpsPassword")).also {require(it.matches(Regex("[0-9a-f]{64}")))}
        // No device setting changes and no private workspace if normal DNS cannot reach the fixture.
        withContext(Dispatchers.IO) {java.net.InetAddress.getAllByName(java.net.URI(server).host)}
        val workspace="act-net-$run"
        val evidence=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        fun value(key:String)=checkNotNull(evidence.getString(key,null))
        fun save(vararg pairs:Pair<String,String>) {
            check(evidence.edit().also {e->pairs.forEach {e.putString(it.first,it.second)}}.commit())
        }
        if(phase!="activation-seed") {
            check(value("invocation")==invocation && value("phase")==phases[phases.indexOf(phase)-1])
            check(value("pid")!=Process.myPid().toString())
        } else check(evidence.all.isEmpty())
        val backend=EncryptedPrefsCredentialsBackend(context)
        val secrets=SecureCredentialsStore(backend)
        val selection=SelectedLibraryStore(backend,workspace)
        val backups=SharedLibraryBackups(File(context.filesDir,"library-backups"))
        val host=QualificationSetupController(context,workspace)
        val previous=SetupQualificationSession.host
        var scenario:ActivityScenario<SetupQualificationActivity>?=null
        var settingsOpen=false
        suspend fun native(block:()->Unit)=withContext(Dispatchers.Main) {block()}
        suspend fun waitFor(block:suspend ()->Boolean)=withTimeout(120_000) {
            while(!block()) {
                check(host.state.value.status!=SetupStatus.STOPPED) {"Setup stopped: ${host.lastFailure}"}
                delay(40)
            }
        }
        suspend fun ready(status:SetupStatus)=waitFor {host.state.value.status==status}
        suspend fun ink(store:NotebookStore,id:String) {
            store.save(Stroke(id=id,points=listOf(StrokePoint(500,600,500,0),StrokePoint(900,1000,700,10))))
            store.readerIdentity() // Owner queue barrier.
        }
        suspend fun drained(store:NotebookStore)=waitFor {
            check(store.sharedSyncControls.status.first() !is ForegroundSyncStatus.Blocked) {"Sync blocked"}
            store.syncHistorySnapshot().let {it.initialPullComplete && it.pendingChanges==0L} &&
                store.sharedSyncControls.status.first() is ForegroundSyncStatus.Waiting
        }
        suspend fun openSync():SharedSettingsView {
            scenario!!.onActivity {it.window.decorView.findViewWithTag<Button>("setupOpenSync").performClick()}
            settingsOpen=true
            return SharedSettingsTestUi.page().also {page->
                waitFor {withContext(Dispatchers.Main) {page.contentReady}}
                check(page.section==SharedSettingsView.Section.SYNC)
            }
        }
        suspend fun enabled(page:SharedSettingsView,store:NotebookStore,on:Boolean) {
            val model=checkNotNull(store.sharedSyncSettings(context))
            native {
                page.findViewWithTag<CheckBox>("syncSetupEnabled").isChecked=on
                page.findViewWithTag<EditText>("syncSetupMinutes").setText("0")
                page.findViewWithTag<Button>("syncSetupSave").performClick()
            }
            waitFor {!model.state.value.busy && model.state.value.policy.enabled==on}
        }
        suspend fun enroll(page:SharedSettingsView,store:NotebookStore) {
            val model=checkNotNull(store.sharedSyncSettings(context))
            waitFor {!model.state.value.busy}
            check(model.state.value.result==EnrollmentResult.LOCAL_ONLY)
            val before=store.syncHistorySnapshot()
            native {
                page.findViewWithTag<EditText>("syncSetupServer").setText(server)
                page.findViewWithTag<EditText>("syncSetupAccount").setText("forestread-disposable")
                page.findViewWithTag<EditText>("syncSetupPassword").setText(password)
                page.findViewWithTag<Button>("syncSetupConnect").performClick()
                check(page.findViewWithTag<EditText>("syncSetupPassword").text.isEmpty())
            }
            waitFor {!model.state.value.busy}
            check(model.state.value.result==EnrollmentResult.CONFIRMED) {"Enrollment: ${model.state.value.result}"}
            check(!model.state.value.policy.enabled && store.syncHistorySnapshot()==before)
            native {page.findViewWithTag<CheckBox>("syncSetupEnabled").isChecked=true}
            check(!model.state.value.policy.enabled) // Draft consent still cannot start sync.
            enabled(page,store,true)
        }
        suspend fun checkArchives()=withContext(Dispatchers.IO) {
            for(key in listOf("copy","keep","archive")) {
                val file=File(value(key))
                check(RecoveryFiles.digest(file)==value("$key-hash")) {"Preserved $key changed"}
                val inspection=AndroidRecoveryDatabase().inspect(file)
                check(inspection.strokes==2L && inspection.pending>0 && inspection.books.single().complete)
            }
        }
        suspend fun checkPulled(store:NotebookStore) {
            val strokes=store.loadStrokesForPageSync(value("page"))
            check(strokes.map {it.id}==listOf(value("shared"))) {"Historical ink was lost or replayed"}
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=value("book")
            waitFor {store.withReader {it.books.open(book)?.contentReady==true}}
            val prepared=access.prepareBook(book)
            try {withContext(Dispatchers.IO) {check(RecoveryFiles.digest(prepared.file)==book)}}
            finally {access.release(prepared)}
            check(store.syncHistorySnapshot().pendingChanges==0L)
        }
        try {
            ready(if(phase=="activation-seed") SetupStatus.EMPTY else if(phase=="activation-prepare") SetupStatus.LOCAL_ONLY else SetupStatus.SELECTED)
            SetupQualificationSession.host=host
            scenario=ActivityScenario.launch(SetupQualificationActivity::class.java)
            if(phase=="activation-seed") {
                native {host.create()};ready(SetupStatus.LOCAL_ONLY)
                val store=host.readerStore();val identity=store.readerIdentity()
                save("shared" to Ulid.generate(),"stranded" to Ulid.generate(),"fresh" to Ulid.generate())
                ink(store,value("shared"))
                val pageId=CompletableDeferred<String>().also {d->store.listPages {_,id->d.complete(id)}}.await()
                val bytes=fixture()
                val book=store.withReader {it.imports.importBook("seed-book",context.cacheDir,{bytes.inputStream()})}
                val page=openSync();enroll(page,store);drained(store)
                enabled(page,store,false)
                waitFor {store.sharedSyncControls.status.first()==ForegroundSyncStatus.Paused}
                ink(store,value("stranded"))
                check(store.syncHistorySnapshot().pendingChanges>0)
                val zip=File(context.cacheDir,"activation-$run.zip")
                val copy=try {
                    backups.export(store::writeDatabaseSnapshot) {zip.outputStream()}
                    backups.import {zip.inputStream()}
                } finally {zip.delete()}
                val target=ReplicaCredentialScope(server,"forestread-disposable",identity.first,identity.second)
                save("old-library" to identity.first,"old-actor" to identity.second,"old-token-hash" to secrets.replicas.read(target)!!.tokenHash,
                    "book" to book.id,"page" to pageId,"copy" to copy.file.canonicalPath,
                    "copy-hash" to withContext(Dispatchers.IO) {RecoveryFiles.digest(copy.file)})
            } else if(phase=="activation-prepare") {
                val old=host.readerStore()
                check(old.readerIdentity()==(value("old-library") to value("old-actor")))
                check(!secrets.replicas.syncPolicy(value("old-library"),value("old-actor")).enabled)
                native {host.chooseCopy(File(value("copy")).name)};ready(SetupStatus.LOCAL_ONLY)
                scenario.onActivity {a->
                    a.window.decorView.findViewWithTag<CheckBox>("recoveryConsent").isChecked=true
                    a.window.decorView.findViewWithTag<Button>("recoveryCopyPrepare").performClick()
                }
                ready(SetupStatus.PREPARED);check(selection.read()==null)
                val request=withContext(Dispatchers.IO) {
                    ImportedRecoveryActivation(backend,workspace,backups,
                        LibraryRecoveryCoordinator.forQualification(context,StorageOwnerQueue(),secrets),selection).pending(null)!!
                }
                for((key,attempt) in listOf("keep" to request.keepAttempt,"archive" to request.freshAttempt)) {
                    val file=File(context.filesDir,"reader-recovery/$attempt/archive.forestnote").canonicalFile
                    save(key to file.path,"$key-hash" to withContext(Dispatchers.IO) {RecoveryFiles.digest(file)})
                }
                scenario.onActivity {it.window.decorView.findViewWithTag<Button>("recoveryCopySelect").performClick()}
                ready(SetupStatus.SELECTED)
                val fresh=host.readerStore();val identity=fresh.readerIdentity()
                check(identity.first!=value("old-library") && identity.second!=value("old-actor"))
                check(fresh.syncHistorySnapshot().pendingChanges==0L)
                check(fresh.withReader {it.books.list().isEmpty()})
                check(fresh.loadStrokesForPageSync(value("page")).isEmpty())
                check(secrets.replicas.selectedScope(identity.first,identity.second)==null)
                save("fresh-library" to identity.first,"fresh-actor" to identity.second)
                checkArchives()
            } else {
                val fresh=host.readerStore();val identity=fresh.readerIdentity()
                check(identity==(value("fresh-library") to value("fresh-actor")))
                checkArchives()
                val page=openSync()
                val target=ReplicaCredentialScope(server,"forestread-disposable",identity.first,identity.second)
                if(phase=="activation-pull") {
                    check(fresh.syncHistorySnapshot().pendingChanges==0L && fresh.withReader {it.books.list().isEmpty()})
                    enroll(page,fresh)
                    val hash=secrets.replicas.read(target)!!.tokenHash
                    check(hash!=value("old-token-hash"));save("fresh-token-hash" to hash)
                } else {
                    check(secrets.replicas.read(target)!!.tokenHash==value("fresh-token-hash"))
                    check(secrets.replicas.syncPolicy(identity.first,identity.second).enabled)
                }
                drained(fresh);checkPulled(fresh)
                if(phase=="activation-reopen") {
                    // The restored notebook is the only server notebook; current-page routing must survive startup.
                    ink(fresh,value("fresh"));drained(fresh)
                    check(fresh.loadStrokesForPageSync(value("page")).map {it.id}.toSet()==setOf(value("shared"),value("fresh")))
                    enabled(page,fresh,false) // Leave this disposable replica stopped.
                }
                checkArchives()
            }
            save("invocation" to invocation,"phase" to phase,"pid" to Process.myPid().toString())
            instrumentation.sendStatus(0,Bundle().apply {
                putInt("activation_pid",Process.myPid())
                for(key in listOf("shared","stranded","fresh","book")) putString("activation_$key",value(key))
            })
        } finally {
            if(settingsOpen) SharedSettingsTestUi.close()
            scenario?.close()
            runCatching {host.readerStore().shutdown()}
            SetupQualificationSession.host=previous
        }
    }

    private fun fixture()=ByteArrayOutputStream().also {out->ZipOutputStream(out).use {zip->
        for((name,text) in linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>The Archive Has Left The Griddle</dc:title></metadata><manifest><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>""",
            "text.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Preserve the ink. Retire the identity. No pancakes.</p></body></html>""")) {
            zip.putNextEntry(ZipEntry(name));zip.write(text.toByteArray());zip.closeEntry()
        }
    }}.toByteArray()
}
