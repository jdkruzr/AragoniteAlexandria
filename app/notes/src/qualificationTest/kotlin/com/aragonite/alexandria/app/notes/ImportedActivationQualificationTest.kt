package com.aragonite.alexandria.app.notes

import android.os.Process
import android.os.Bundle
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.recovery.*
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.UUID

class ImportedActivationQualificationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private suspend fun ready(host:QualificationSetupController,status:SetupStatus)=withTimeout(20000) {
        while(host.state.value.status!=status) {
            if(host.state.value.status==SetupStatus.STOPPED) throw IllegalStateException(host.state.value.detail,host.lastFailure)
            delay(30)
        }
    }
    private fun source(workspace:String)=context.getDatabasePath("reader-qualification-setup-$workspace.db").canonicalFile
    private fun backups()=SharedLibraryBackups(File(context.filesDir,"library-backups"))
    private fun service(workspace:String):ImportedRecoveryActivation {
        val backend=EncryptedPrefsCredentialsBackend(context)
        return ImportedRecoveryActivation(backend,workspace,backups(),
            LibraryRecoveryCoordinator.forQualification(context,StorageOwnerQueue(),SecureCredentialsStore(backend)),SelectedLibraryStore(backend,workspace))
    }
    private fun selected(workspace:String)=SelectedLibraryStore(EncryptedPrefsCredentialsBackend(context),workspace).read()
    private suspend fun seed(host:QualificationSetupController):SharedLibraryBackups.Verified {
        withContext(Dispatchers.Main) {host.create()};ready(host,SetupStatus.LOCAL_ONLY)
        val store=host.readerStore()
        store.save(Stroke(id="historical-unsynced",points=listOf(StrokePoint(500,600,500,0),StrokePoint(900,1000,700,10))))
        val zip=File(context.cacheDir,"activation-${UUID.randomUUID()}.zip")
        try {
            backups().export(store::writeDatabaseSnapshot) {zip.outputStream()}
            return backups().import {zip.inputStream()}
        } finally {zip.delete()}
    }
    @Test fun nativeReviewRequiresConsentAndKeepsCurrentOwnerUntilPreparation()=runBlocking<Unit> {
        val workspace="activate-${UUID.randomUUID().toString().take(24)}"
        val host=QualificationSetupController(context,workspace);val previous=SetupQualificationSession.host
        var scenario:ActivityScenario<SetupQualificationActivity>?=null
        var copy:SharedLibraryBackups.Verified?=null
        try {
            ready(host,SetupStatus.EMPTY);copy=seed(host)
            val store=host.readerStore();val oldIdentity=store.readerIdentity();val before=store.syncHistorySnapshot()
            SetupQualificationSession.host=host;scenario=ActivityScenario.launch(SetupQualificationActivity::class.java)
            withContext(Dispatchers.Main) {host.refreshCopies()};ready(host,SetupStatus.LOCAL_ONLY)
            withContext(Dispatchers.Main) {host.chooseCopy(copy.file.name)};ready(host,SetupStatus.LOCAL_ONLY)
            assertSame(store,host.readerStore());assertEquals(before,store.syncHistorySnapshot());assertNull(selected(workspace))
            var view:ImportedRecoveryView?=null
            scenario.onActivity {a->
                view=a.window.decorView.findViewWithTag<android.view.View>("importActivationSection").parent as ImportedRecoveryView
                assertFalse(view!!.findViewWithTag<Button>("recoveryCopyPrepare").isEnabled)
                assertFalse(view!!.findViewWithTag<Button>("recoveryCopySelect").isEnabled)
                view!!.findViewWithTag<CheckBox>("recoveryConsent").isChecked=true
                assertTrue(view!!.findViewWithTag<Button>("recoveryCopyPrepare").isEnabled)
            }
            scenario.recreate() // Lost UI consent cannot accidentally prepare.
            scenario.onActivity {a->
                view=a.window.decorView.findViewWithTag<android.view.View>("importActivationSection").parent as ImportedRecoveryView
                assertFalse(view!!.findViewWithTag<CheckBox>("recoveryConsent").isChecked)
                view!!.findViewWithTag<CheckBox>("recoveryConsent").isChecked=true
                view!!.findViewWithTag<Button>("recoveryCopyPrepare").performClick()
            }
            ready(host,SetupStatus.PREPARED)
            assertNull(selected(workspace));assertNotEquals(oldIdentity.first,host.state.value.identity)
            assertTrue(source(workspace).isFile);assertTrue(copy.file.isFile)
            scenario.onActivity {view!!.findViewWithTag<Button>("recoveryCopySelect").performClick()}
            ready(host,SetupStatus.SELECTED)
            val fresh=host.readerStore();assertNotEquals(oldIdentity,fresh.readerIdentity())
            assertEquals(0L,fresh.syncHistorySnapshot().pendingChanges)
            val recovered=CompletableDeferred<List<Stroke>>().also {d->fresh.load {d.complete(it)}}.await()
            assertTrue(recovered.isEmpty())
            assertEquals(ForegroundSyncStatus.NotConfigured,fresh.sharedSyncControls.status.first())
            scenario.onActivity {it.window.decorView.findViewWithTag<Button>("setupOpenSync").performClick()}
            val settings=SharedSettingsTestUi.page()
            assertEquals(SharedSettingsView.Section.SYNC,settings.section)
            assertEquals(ForegroundSyncStatus.NotConfigured,fresh.sharedSyncControls.status.first())
            SharedSettingsTestUi.close()
            fresh.shutdown()
        } finally {scenario?.close();SetupQualificationSession.host=previous;copy?.file?.delete()}
    }

    @Test fun changedReviewIsRejectedBeforeIntentAndFreshDeviceCanPrepareWithoutAnOldLibrary()=runBlocking<Unit> {
        val donor=QualificationSetupController(context,"donor-${UUID.randomUUID().toString().take(24)}")
        val workspace="empty-${UUID.randomUUID().toString().take(24)}"
        val target=QualificationSetupController(context,workspace)
        var copy:SharedLibraryBackups.Verified?=null
        try {
            ready(donor,SetupStatus.EMPTY);copy=seed(donor);donor.readerStore().shutdown()
            ready(target,SetupStatus.EMPTY)
            withContext(Dispatchers.IO) {
                try {service(workspace).begin(source(workspace),copy.file.name,null,"0".repeat(64));fail("Changed review accepted")}
                catch(_:IllegalStateException) {}
                assertNull(service(workspace).pending(null))
            }
            assertFalse(source(workspace).exists())
            withContext(Dispatchers.Main) {target.chooseCopy(copy.file.name)};ready(target,SetupStatus.EMPTY)
            withContext(Dispatchers.Main) {target.prepareChosenCopy()};ready(target,SetupStatus.PREPARED)
            assertNull(selected(workspace));assertFalse(source(workspace).exists())
            withContext(Dispatchers.Main) {target.useFresh()};ready(target,SetupStatus.SELECTED)
            assertEquals(0L,target.readerStore().syncHistorySnapshot().pendingChanges)
            target.readerStore().shutdown()
        } finally {copy?.file?.delete()}
    }

    /** Invoke in separate instrumentation processes: seed, prepare, select, verify. */
    @Test fun processRestartPhase()=runBlocking<Unit> {
        val args=InstrumentationRegistry.getArguments()
        val phase=args.getString("activationPhase")
        assumeTrue(phase!=null)
        val run=checkNotNull(args.getString("activationRun"));require(run.matches(Regex("[a-z0-9]{1,20}")))
        val workspace="act-process-$run"
        val host=QualificationSetupController(context,workspace)
        when(phase) {
            "seed" -> {
                ready(host,SetupStatus.EMPTY);val copy=seed(host)
                val request=withContext(Dispatchers.IO) {service(workspace).begin(source(workspace),copy.file.name,null,RecoveryFiles.digest(copy.file))}
                assertNull(selected(workspace));assertEquals(copy.file.name,request.copy)
                host.readerStore().shutdown() // Ends after durable intent, before preservation/preparation.
            }
            "prepare","select" -> {
                ready(host,SetupStatus.PREPARATION_PENDING)
                assertThrows(IllegalStateException::class.java) {host.readerStore()}
                val request=withContext(Dispatchers.IO) {checkNotNull(service(workspace).pending(selected(workspace)))}
                val root=File(context.filesDir,"reader-recovery").canonicalFile
                val database=AndroidRecoveryDatabase()
                val existing=withContext(Dispatchers.IO) {
                    File(root,"${request.freshAttempt}/working.forestnote").takeIf {it.isFile}?.let {database.identity(it)}
                }
                withContext(Dispatchers.Main) {host.prepare(Reason.HISTORICAL_RESTORE)};ready(host,SetupStatus.PREPARED)
                withContext(Dispatchers.IO) {
                    val keep=database.inspect(File(root,"${request.keepAttempt}/archive.forestnote"))
                    val historical=database.inspect(File(root,"${request.freshAttempt}/archive.forestnote"))
                    val fresh=database.inspect(File(root,"${request.freshAttempt}/working.forestnote"))
                    assertEquals(1L,keep.strokes);assertEquals(1L,historical.strokes)
                    assertTrue(keep.pending>0);assertTrue(historical.pending>0)
                    assertEquals(0L,fresh.pending);assertEquals(0L,fresh.strokes)
                    assertNotEquals(keep.identity,fresh.identity)
                    if(existing!=null) assertEquals(existing,fresh.identity)
                    assertEquals(fresh.identity!!.libraryId,host.state.value.identity)
                }
                if(phase=="select") {
                    withContext(Dispatchers.Main) {host.useFresh()};ready(host,SetupStatus.SELECTED)
                    assertEquals(request.freshAttempt,selected(workspace)!!.attempt)
                    host.readerStore().shutdown()
                }
            }
            "verify" -> {
                ready(host,SetupStatus.SELECTED)
                val store=host.readerStore()
                assertEquals(selected(workspace)!!.identity.libraryId,store.readerIdentity().first)
                assertEquals(0L,store.syncHistorySnapshot().pendingChanges)
                assertEquals(ForegroundSyncStatus.NotConfigured,store.sharedSyncControls.status.first())
                store.shutdown()
            }
            else -> error("Unknown phase")
        }
        instrumentation.sendStatus(0,Bundle().apply {putString("activation_phase",phase);putInt("activation_pid",Process.myPid())})
    }
}
