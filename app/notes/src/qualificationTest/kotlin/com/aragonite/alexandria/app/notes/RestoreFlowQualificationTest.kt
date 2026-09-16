package com.aragonite.alexandria.app.notes

import android.app.AlertDialog
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.Process
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.*
import com.aragonite.alexandria.app.notes.recovery.*
import com.aragonite.alexandria.core.ink.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.io.File
import java.util.UUID

/** Five separate processes, disposable HTTPS server and private workspaces only.
 * Uses the actual confirmation, encrypted vault, snapshot and startup routing. */
class RestoreFlowQualificationTest {
    @Test fun confirmationAndRestartResumeTheExactReplacement()=runBlocking<Unit> {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val args=InstrumentationRegistry.getArguments()
        val run=checkNotNull(args.getString("runId")).also{require(it.matches(Regex("tls_[0-9]{13}")))}
        val phase=checkNotNull(args.getString("phase"))
        val phases=listOf("restore-seed","restore-publish","restore-resume","restore-adopt","restore-reopen")
        require(phase in phases)
        val server=checkNotNull(args.getString("httpsServer")).also{require(it.matches(Regex("https://[a-z0-9-]+\\.trycloudflare\\.com/[0-9a-f]{64}")))}
        val password=checkNotNull(args.getString("httpsPassword")).also{require(it.matches(Regex("[0-9a-f]{64}")))}
        val evidence=context.getSharedPreferences("restore-flow-$run",Context.MODE_PRIVATE)
        fun value(key:String)=checkNotNull(evidence.getString(key,null))
        fun save(vararg values:Pair<String,String>) {check(evidence.edit().also{e->values.forEach{e.putString(it.first,it.second)}}.commit())}
        if(phase==phases.first())check(evidence.all.isEmpty()) else {
            check(value("phase")==phases[phases.indexOf(phase)-1]);check(value("pid")!=Process.myPid().toString())
        }
        val a="restore-a-$run";val b="restore-b-$run"
        val owned=mutableListOf<QualificationSetupController>()
        suspend fun waitFor(check:suspend()->Boolean)=withTimeout(90000){while(!check())delay(40)}
        suspend fun host(name:String):QualificationSetupController {
            val h=QualificationSetupController(context,name);owned+=h
            waitFor{h.state.value.status!=SetupStatus.BUSY}
            if(h.state.value.status==SetupStatus.EMPTY){h.create();waitFor{h.state.value.status==SetupStatus.LOCAL_ONLY}}
            check(h.state.value.status in setOf(SetupStatus.SELECTED,SetupStatus.LOCAL_ONLY)) {"Host failed: ${h.lastFailure}"}
            return h
        }
        suspend fun ink(store:NotebookStore,id:String){store.save(Stroke(id=id,points=listOf(StrokePoint(100,200,700,0),StrokePoint(350,500,900,20))));store.readerIdentity()}
        suspend fun drained(store:NotebookStore) {
            store.resumeReaderWork()
            waitFor {store.syncHistorySnapshot().let{it.initialPullComplete&&it.pendingChanges==0L} &&
                store.sharedSyncControls.status.first() is ForegroundSyncStatus.Waiting}
        }
        suspend fun strokeIds(store:NotebookStore):List<String> = withContext(Dispatchers.IO) {
            val snapshot=File(context.cacheDir,"restore-check-${UUID.randomUUID()}.sqlite")
            try {store.writeDatabaseSnapshot(snapshot)
                SQLiteDatabase.openDatabase(snapshot.path,null,SQLiteDatabase.OPEN_READONLY).use{db->
                    db.rawQuery("SELECT id FROM stroke WHERE deleted_at IS NULL ORDER BY id",null).use{c->buildList{while(c.moveToNext())add(c.getString(0))}}
                }
            }finally{snapshot.delete()}
        }
        suspend fun approve(h:QualificationSetupController,cancelFirst:Boolean=false) {
            SetupQualificationSession.host=h
            ActivityScenario.launch(SetupQualificationActivity::class.java).use{scenario->
                waitFor{withContext(Dispatchers.Main){var ready=false;scenario.onActivity{ready=it.window.decorView.findViewWithTag<Button>("setupOpenSync").isEnabled};ready}}
                scenario.onActivity{it.window.decorView.findViewWithTag<Button>("setupOpenSync").performClick()}
                val page=SharedSettingsTestUi.page()
                waitFor{withContext(Dispatchers.Main){page.findViewWithTag<Button>("syncSetupConnect").isEnabled}}
                suspend fun prompt()=withContext(Dispatchers.Main) {
                    page.findViewWithTag<EditText>("syncSetupServer").setText(server)
                    page.findViewWithTag<EditText>("syncSetupAccount").setText("forestread-disposable")
                    page.findViewWithTag<EditText>("syncSetupPassword").setText(password)
                    page.findViewWithTag<Button>("syncSetupConnect").performClick()
                    check(page.findViewWithTag<EditText>("syncSetupPassword").text.isEmpty())
                    checkNotNull(page.findViewWithTag<SharedSyncSettingsEditor>("syncSetupEditor").confirmation).also{dialog->
                        check(dialog.findViewById<TextView>(android.R.id.message).text.contains(server))
                    }
                }
                if(cancelFirst){val dialog=prompt();withContext(Dispatchers.Main){dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()}
                    check(h.restoreSync.journal.read()==null);check(h.readerStore().isRestoredSnapshot())}
                val dialog=prompt();withContext(Dispatchers.Main){dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()}
                waitFor{h.restoreSync.state.value.phase==RestoreSyncPhase.RETRY}
                check(h.restoreSync.lastFailure?.message=="Fixture checkpoint") {"Publication failed before checkpoint: ${h.restoreSync.lastFailure}"}
                SharedSettingsTestUi.close()
            }
        }
        try {
            when(phase) {
                "restore-seed"->{
                    val peer=host(b);val ps=peer.readerStore()
                    val discard=Ulid.generate();val offline=Ulid.generate();val kept=Ulid.generate();val after=Ulid.generate();val fresh=Ulid.generate()
                    save("discard" to discard,"offline" to offline,"kept" to kept,"after" to after,"fresh" to fresh)
                    ink(ps,discard)
                    val settings=ps.sharedSyncSettings(context)!!;waitFor{!settings.state.value.busy}
                    check(settings.connect(server,"forestread-disposable",password));waitFor{!settings.state.value.busy}
                    check(settings.state.value.result==EnrollmentResult.CONFIRMED)
                    check(settings.save(ReplicaSyncPolicy(true,0)));waitFor{!settings.state.value.busy};drained(ps)
                    ps.pauseReaderWork();ink(ps,offline);check(ps.syncHistorySnapshot().pendingChanges>0)
                    save("old-peer" to ps.readerIdentity().second)
                    val publisher=host(a);val before=publisher.readerStore();ink(before,kept)
                    val book=before.readerLibraryForQualification(context.cacheDir).importBook("fixture-book",{LibraryBackupQualificationTest().fixture().inputStream()}).book.id
                    save("book" to book)
                    val root=File(context.cacheDir,"restore-fixture-$run").apply{check(mkdirs())}
                    val backups=SharedLibraryBackups(File(root,"backups"));val zip=File(root,"backup.zip")
                    backups.export(before::writeDatabaseSnapshot){zip.outputStream()}
                    ink(before,Ulid.generate())
                    publisher.queueReplacement(backups.import{zip.inputStream()},before)
                    check(publisher.restoreQueued(null).await())
                    publisher.restoreSync.checkpoint={if(it=="publication-uploaded")error("Fixture checkpoint")}
                    approve(publisher,true)
                    val request=checkNotNull(publisher.restoreSync.journal.read())
                    save("request" to request.id,"publisher" to publisher.readerStore().readerIdentity().second)
                    check(strokeIds(publisher.readerStore())==listOf(kept))
                }
                "restore-publish"->{
                    val publisher=host(a)
                    waitFor{publisher.restoreSync.state.value.phase in setOf(RestoreSyncPhase.APPROVAL,RestoreSyncPhase.RETRY)}
                    check(publisher.restoreSync.state.value.phase==RestoreSyncPhase.APPROVAL) {"Startup: ${publisher.restoreSync.lastFailure}"}
                    check(publisher.restoreSync.journal.read()!!.id==value("request"))
                    ink(publisher.readerStore(),value("after")) // Must not be deleted with the snapshot's outbox.
                    publisher.restoreSync.checkpoint={if(it=="publication-receipt")error("Fixture checkpoint")}
                    approve(publisher)
                    check(publisher.restoreSync.journal.read()!!.id==value("request"))
                }
                "restore-resume"->{
                    val publisher=host(a)
                    waitFor{publisher.restoreSync.state.value.phase==RestoreSyncPhase.COMPLETE}
                    check(publisher.restoreSync.journal.read()==null);check(!publisher.readerStore().isRestoredSnapshot())
                    drained(publisher.readerStore())
                    check(strokeIds(publisher.readerStore()).toSet()==setOf(value("kept"),value("after")))
                    val peer=host(b)
                    peer.restoreSync.checkpoint={if(it=="adoption-selected")error("Fixture checkpoint")}
                    waitFor{peer.restoreSync.state.value.handoff}
                    val old=peer.readerStore()
                    // Actual reader renderer handoff, not a direct coordinator call.
                    SetupQualificationSession.host=peer
                    ActivityScenario.launch(SetupQualificationActivity::class.java).use {scenario->
                        scenario.onActivity {activity->activity.startActivity(android.content.Intent(activity,ReaderHostQualificationActivity::class.java))}
                        waitFor{peer.state.value.status==SetupStatus.STOPPED}
                        check(peer.lastFailure?.message=="Fixture checkpoint") {"Peer handoff: ${peer.lastFailure}"}
                    }
                    check(old.isClosingForReplacement)
                    val selected=SelectedLibraryStore(EncryptedPrefsCredentialsBackend(context),b).read()!!
                    save("adopted" to selected.identity.actor)
                    check(selected.identity.actor!=value("old-peer"))
                }
                "restore-adopt"->{
                    val peer=host(b) // Startup sees the private intent BEFORE opening any old owner.
                    check(peer.readerStore().readerIdentity().second==value("adopted"))
                    check(peer.restoreSync.journal.read()==null)
                    drained(peer.readerStore())
                    check(strokeIds(peer.readerStore()).toSet()==setOf(value("kept"),value("after")))
                    val library=peer.readerStore().readerLibraryForQualification(context.cacheDir)
                    val lease=library.prepareBook(value("book"));library.release(lease)
                    ink(peer.readerStore(),value("fresh"));drained(peer.readerStore())
                }
                "restore-reopen"->{
                    val publisher=host(a);drained(publisher.readerStore())
                    check(publisher.readerStore().readerIdentity().second==value("publisher"))
                    check(strokeIds(publisher.readerStore()).toSet()==setOf(value("kept"),value("after"),value("fresh")))
                    val peer=host(b);check(peer.readerStore().readerIdentity().second==value("adopted"))
                }
            }
            save("phase" to phase,"pid" to Process.myPid().toString())
            instrumentation.sendStatus(0,Bundle().apply{putString("restore_pid",Process.myPid().toString())})
        } finally {
            SetupQualificationSession.host=null
            owned.forEach{runCatching{it.readerStore().shutdown()}}
        }
    }
}
