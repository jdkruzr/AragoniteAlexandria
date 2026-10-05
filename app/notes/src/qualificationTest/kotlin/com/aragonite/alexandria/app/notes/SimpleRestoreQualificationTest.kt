package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.EnrollmentResult
import com.aragonite.alexandria.app.notes.recovery.*
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Never addresses the interactive selection or its database. No UiAutomation needed on Mini. */
class SimpleRestoreQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun workspace()="restore-${UUID.randomUUID().toString().take(24)}"
    private suspend fun ready(host:QualificationSetupController,status:SetupStatus)=withTimeout(30000) {
        while(host.state.value.status!=status) {
            host.lastFailure?.let {throw AssertionError("Setup failed",it)};delay(30)
        }
    }
    private suspend fun host(workspace:String)=QualificationSetupController(context,workspace).also {
        ready(it,SetupStatus.EMPTY);it.create();ready(it,SetupStatus.LOCAL_ONLY)
    }
    private fun root()=File(context.cacheDir,workspace()).apply {check(mkdirs())}
    private fun stroke(id:String)=Stroke(id=id,points=listOf(StrokePoint(100,100,500,0),StrokePoint(200,200,700,1)),penWidthMin=7,penWidthMax=35)
    private fun scalar(file:File,sql:String)=SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use {db->
        db.rawQuery(sql,null).use {check(it.moveToFirst());it.getString(0)}
    }
    @Test fun pdfStickyCorrectionAndOriginalBytesSurviveActualReplacementAndReopen()=runBlocking<Unit> {
        val workspace=workspace();var host=host(workspace);val root=root()
        // This fixture qualifies storage/restore, not PDF decoding.
        val bytes=("%PDF-1.7\n%"+"p".repeat(600000)+"\nstartxref\n9\n%%EOF\n").toByteArray()
        val anchor=VersionedJson("""{"version":2,"presentation":"sticky","section":3,"start":0,"end":0,"quote":"","prefix":"","suffix":"","target":{"type":"page","x":250000,"y":750000}}""")
        val position=VersionedJson("""{"version":1,"section":3,"offset":0}""")
        try {
            val old=host.readerStore();val library=old.readerLibraryForQualification(context.cacheDir)
            val book=library.importBook("pdf",{bytes.inputStream()},"Recovery PDF").book.id
            val session=library.createAnnotation("create","pdf-note",book,"pdf-session",anchor,10000,60000)
            library.appendAnnotationStroke("ink",session,ReaderInkCodec.encode(stroke("pdf-original-ink")))
            library.finishAnnotation("finish",session)
            val projection=checkNotNull(library.annotation("pdf-note"))
            val before=library.transcription(book,"pdf-note")
            library.correctTranscription("correct",book,"pdf-note",before.inputHash,before.correctionRevision,"Marmalade survives meteors")
            library.savePosition("position",book,position)
            val corrected=library.transcription(book,"pdf-note")
            val service=SharedLibraryBackups(File(root,"backups"));val zip=File(root,"pdf-backup.zip")
            service.export(old::writeDatabaseSnapshot) {zip.outputStream()}
            val backupHash=AlexandriaBackupArchive.hash(zip)
            library.deleteAnnotation("delete-after-backup",book,"pdf-note")
            old.save(stroke("after-pdf-backup"))
            host.queueReplacement(service.import {zip.inputStream()},old)
            assertTrue(host.restoreQueued(null).await());ready(host,SetupStatus.SELECTED)
            suspend fun verify(store:NotebookStore) {
                val restored=store.readerLibraryForQualification(context.cacheDir)
                val actual=checkNotNull(restored.annotation("pdf-note"))
                assertEquals(anchor,actual.anchor);assertEquals(60000L,actual.effectiveHeight)
                assertEquals(projection.inputHash,actual.inputHash)
                assertArrayEquals(projection.strokes.single().columns["points"] as ByteArray,actual.strokes.single().columns["points"] as ByteArray)
                assertEquals(corrected,restored.transcription(book,"pdf-note"))
                assertEquals(position,restored.resumePosition(book))
                assertTrue(restored.browseAnnotations(book,query="Marmalade").toString().contains("Marmalade survives meteors"))
                val lease=restored.prepareBook(book)
                try {assertEquals("application/pdf",lease.snapshot.book.mediaType);assertArrayEquals(bytes,lease.file.readBytes())}
                finally {restored.release(lease)}
                val snapshot=File(root,"verify-${UUID.randomUUID()}.sqlite");store.writeDatabaseSnapshot(snapshot)
                assertEquals("0",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='after-pdf-backup'"))
            }
            verify(host.readerStore());host.readerStore().shutdown()
            host=QualificationSetupController(context,workspace);ready(host,SetupStatus.SELECTED)
            verify(host.readerStore())
            val access=host.readerStore().readerLibraryForQualification(context.cacheDir)
            val edit=access.beginAnnotation("new-session","pdf-note","after-restore")
            access.appendAnnotationStroke("new-ink",edit,ReaderInkCodec.encode(stroke("pdf-new-ink")))
            access.finishAnnotation("new-finish",edit)
            assertTrue(access.transcription(book,"pdf-note").needsReview)
            assertEquals(backupHash,AlexandriaBackupArchive.hash(zip))
        } finally {runCatching {host.readerStore().shutdown()};root.deleteRecursively()}
    }
    @Test fun actualContentsReplaceLaterEditsAndRemainWritableAfterReopening()=runBlocking<Unit> {
        val workspace=workspace();var host=host(workspace);val root=root()
        try {
            val old=host.readerStore();val oldIdentity=old.readerIdentity()
            val library=old.readerLibraryForQualification(context.cacheDir)
            val book=library.importBook("book",{LibraryBackupQualificationTest().fixture().inputStream()}).book.id
            val edit=library.createAnnotation("create","annotation",book,"unfinished-original",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":11,"quote":"Write here.","prefix":"","suffix":""}"""),10000,3000)
            library.appendAnnotationStroke("ink",edit,ReaderInkCodec.encode(stroke("reader-original")))
            library.enableRecognition {object:ReaderRecognitionEngine {
                override val language="en-US";override val model="restore-fixture"
                override suspend fun prepare(downloading:()->Unit) {}
                override suspend fun recognize(ink:List<StoredRecord>)="Meteor defense annotation"
            }}
            library.resumeRecognition()
            withTimeout(15000) {while(!library.browseAnnotations(book,query="Meteor defense").toString().contains("Meteor defense annotation")) delay(40)}
            library.pauseRecognition()
            old.save(stroke("writer-original"))
            val projection=library.annotation("annotation")
            val service=SharedLibraryBackups(File(root,"backups"));val zip=File(root,"backup.zip")
            service.export(old::writeDatabaseSnapshot) {zip.outputStream()}
            val originalHash=AlexandriaBackupArchive.hash(zip)
            old.save(stroke("writer-after-backup"))
            library.rename("rename",book,"THIS MUST DISAPPEAR")
            val copy=service.import {zip.inputStream()}
            host.queueReplacement(copy,old);assertTrue(host.restoreQueued(null).await())
            ready(host,SetupStatus.SELECTED)
            var restored=host.readerStore()
            val identity=restored.readerIdentity();assertNotEquals(oldIdentity,identity)
            assertTrue(restored.isRestoredSnapshot())
            val reopened=restored.readerLibraryForQualification(context.cacheDir)
            assertTrue(reopened.browseAnnotations(book,query="Meteor defense").toString().contains("Meteor defense annotation"))
            val restoredProjection=checkNotNull(reopened.annotation("annotation"))
            assertEquals(projection!!.inputHash,restoredProjection.inputHash)
            assertEquals(projection.anchor,restoredProjection.anchor)
            assertEquals(projection.strokes.single().version,restoredProjection.strokes.single().version)
            assertArrayEquals(projection.strokes.single().columns["points"] as ByteArray,restoredProjection.strokes.single().columns["points"] as ByteArray)
            assertTrue(reopened.openAnnotationSessions("annotation").ids.isEmpty())
            val newer=reopened.beginAnnotation("reopen","annotation","new-session")
            reopened.appendAnnotationStroke("new-ink",newer,ReaderInkCodec.encode(stroke("reader-new")))
            reopened.finishAnnotation("finish",newer)
            restored.save(stroke("writer-new"))
            val snapshot=File(root,"restored.sqlite");restored.writeDatabaseSnapshot(snapshot)
            assertEquals("0",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='writer-after-backup'"))
            assertEquals("1",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='writer-original'"))
            assertEquals("1",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='writer-new'"))
            assertEquals("0",scalar(snapshot,"SELECT count(*) FROM reader_book_title WHERE title='THIS MUST DISAPPEAR'"))
            assertEquals("2",scalar(snapshot,"SELECT count(*) FROM reader_stroke"))
            assertTrue(AndroidRecoveryDatabase().inspect(snapshot.canonicalFile).books.single().complete)
            assertEquals(identity.second,scalar(snapshot,"SELECT owner_site FROM reader_edit_session WHERE id='new-session'"))
            val sync=restored.sharedSyncSettings(context)!!
            withTimeout(10000) {while(sync.state.value.result!=EnrollmentResult.RESTORED_LOCAL_ONLY) delay(30)}
            assertFalse(sync.state.value.available)
            restored.shutdown()
            host=QualificationSetupController(context,workspace);ready(host,SetupStatus.SELECTED)
            restored=host.readerStore();assertEquals(identity,restored.readerIdentity());assertTrue(restored.isRestoredSnapshot())
            val second=File(root,"second.zip")
            service.export(restored::writeDatabaseSnapshot) {second.outputStream()}
            host.queueReplacement(service.import {second.inputStream()},restored)
            assertTrue(host.restoreQueued(null).await());ready(host,SetupStatus.SELECTED)
            assertNotEquals(identity,host.readerStore().readerIdentity())
            assertEquals(originalHash,AlexandriaBackupArchive.hash(zip))
        } finally {runCatching {host.readerStore().shutdown()};root.deleteRecursively()}
    }
    @Test fun confirmedSettingsRestoreClosesBorrowedWriterAndReturnsToRestoredLibrary()=runBlocking<Unit> {
        val workspace=workspace();val host=host(workspace);val root=root();val old=host.readerStore()
        val previous=SetupQualificationSession.host
        var reader:ActivityScenario<ReaderQualificationActivityRead>?=null
        var writer:ActivityScenario<WriterQualificationActivityNote>?=null
        try {
            SetupQualificationSession.host=host;ReaderHostQualificationSession.store=null
            old.save(stroke("ui-original"))
            val zip=File(root,"ui.zip")
            SharedLibraryBackups(File(root,"backups")).export(old::writeDatabaseSnapshot) {zip.outputStream()}
            old.save(stroke("ui-later"))
            reader=ActivityScenario.launch(ReaderQualificationActivityRead::class.java)
            withTimeout(20000) {while(ReaderHostQualificationSession.view==null) delay(30)}
            writer=ActivityScenario.launch(Intent(context,WriterQualificationActivityNote::class.java)
                .putExtra(WriterQualificationActivityNote.NOTEBOOK,old.syncCurrentNotebookId()))
            writer.onActivity {it.startActivity(Intent(it,SettingsQualificationActivity::class.java))}
            val activity=SharedSettingsTestUi.activity()
            withContext(Dispatchers.Main) {result(activity,Uri.fromFile(zip))}
            val confirmation=dialog(activity)
            withContext(Dispatchers.Main) {confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick()}
            ready(host,SetupStatus.SELECTED)
            withTimeout(20000) {while(!withContext(Dispatchers.Main) {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<ReaderQualificationActivityRead>().any {it.intent.getBooleanExtra(ReaderQualificationActivityRead.RESTORED_LIBRARY,false)}
            }) delay(30)}
            val snapshot=File(root,"selected.sqlite");host.readerStore().writeDatabaseSnapshot(snapshot)
            assertEquals("1",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='ui-original'"))
            assertEquals("0",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='ui-later'"))
        } finally {
            withContext(Dispatchers.Main) {ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).toList().forEach {it.finish()}}
            writer?.close();reader?.close();ReaderHostQualificationSession.cleanup?.join()
            runCatching {host.readerStore().shutdown()};SetupQualificationSession.host=previous;root.deleteRecursively()
        }
    }

    /** Run seed/verify in two separate Android processes to test the persisted selection. */
    @Test fun processRestartPhase()=runBlocking<Unit> {
        val args=InstrumentationRegistry.getArguments();val phase=args.getString("restorePhase")
        org.junit.Assume.assumeTrue(phase!=null)
        val run=checkNotNull(args.getString("restoreRun"));require(run.matches(Regex("[a-z0-9]{1,20}")))
        val workspace="restore-process-$run"
        if(phase=="seed") {
            val host=host(workspace);val old=host.readerStore();old.save(stroke("process-original"))
            val root=root();val service=SharedLibraryBackups(File(root,"backups"));val zip=File(root,"backup.zip")
            try {
                service.export(old::writeDatabaseSnapshot) {zip.outputStream()};old.save(stroke("process-later"))
                host.queueReplacement(service.import {zip.inputStream()},old)
                assertTrue(host.restoreQueued(null).await());ready(host,SetupStatus.SELECTED)
                host.readerStore().save(stroke("process-restored-edit"));host.readerStore().shutdown()
            } finally {root.deleteRecursively()}
        } else {
            assertEquals("verify",phase)
            val host=QualificationSetupController(context,workspace);ready(host,SetupStatus.SELECTED)
            val root=root()
            try {
                val store=host.readerStore();assertTrue(store.isRestoredSnapshot())
                val snapshot=File(root,"snapshot.sqlite");store.writeDatabaseSnapshot(snapshot)
                assertEquals("1",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='process-original'"))
                assertEquals("1",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='process-restored-edit'"))
                assertEquals("0",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='process-later'"))
                store.shutdown()
            } finally {root.deleteRecursively()}
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {
            putString("restore_phase",phase);putInt("restore_pid",android.os.Process.myPid())
        })
    }
    private fun result(activity:SettingsQualificationActivity,uri:Uri) {
        // The SAF bridge lives on the production host the harness subclass extends.
        SettingsActivity::class.java.getDeclaredMethod("onActivityResult",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Intent::class.java)
            .apply {isAccessible=true}.invoke(activity,9102,Activity.RESULT_OK,Intent().setData(uri))
    }
    @Test fun publicationFailureLeavesPreviousSelectionUsableAfterRestart()=runBlocking<Unit> {
        val workspace=workspace();var host=host(workspace);val root=root()
        try {
            val old=host.readerStore();val identity=old.readerIdentity()
            old.save(stroke("before-backup"))
            val service=SharedLibraryBackups(File(root,"backups"));val zip=File(root,"backup.zip")
            service.export(old::writeDatabaseSnapshot) {zip.outputStream()}
            old.save(stroke("keep-after-failure"))
            host.queueReplacement(service.import {zip.inputStream()},old)
            assertFalse(host.restoreQueued(null) {if(it=="before-selection") throw java.io.IOException("Injected publication failure")}.await())
            assertEquals(SetupStatus.STOPPED,host.state.value.status)
            assertNull(SelectedLibraryStore(EncryptedPrefsCredentialsBackend(context),workspace).read())
            host=QualificationSetupController(context,workspace);ready(host,SetupStatus.LOCAL_ONLY)
            assertEquals(identity,host.readerStore().readerIdentity())
            val snapshot=File(root,"unchanged.sqlite");host.readerStore().writeDatabaseSnapshot(snapshot)
            assertEquals("1",scalar(snapshot,"SELECT count(*) FROM stroke WHERE id='keep-after-failure'"))
        } finally {runCatching {host.readerStore().shutdown()};root.deleteRecursively()}
    }
    private suspend fun dialog(activity:SettingsQualificationActivity):AlertDialog=withTimeout(10000) {
        while(true) {
            val d=withContext(Dispatchers.Main) {SettingsActivity::class.java.getDeclaredField("confirmation")
                .apply {isAccessible=true}.get(activity) as? AlertDialog}
            if(d?.isShowing==true) return@withTimeout d
            delay(30)
        };error("unreachable")
    }
    @Test fun cancelAndInvalidFileLeaveOwnerAndSelectionUntouched()=runBlocking<Unit> {
        val workspace=workspace();val host=host(workspace);val store=host.readerStore();val root=root()
        val previous=SetupQualificationSession.host;var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            SetupQualificationSession.host=host;ReaderHostQualificationSession.store=null
            val file=File(root,"not-a-backup.zip").apply {writeText("not a database")}
            val before=store.readerIdentity();val history=store.syncHistorySnapshot()
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            var activity=SharedSettingsTestUi.activity()
            withContext(Dispatchers.Main) {result(activity,Uri.fromFile(file))}
            dialog(activity)
            scenario.recreate();activity=SharedSettingsTestUi.activity()
            val confirmation=dialog(activity)
            withContext(Dispatchers.Main) {confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()}
            assertSame(store,host.readerStore());assertEquals(history,store.syncHistorySnapshot())
            withContext(Dispatchers.Main) {result(activity,Uri.fromFile(file))}
            val next=dialog(activity)
            withContext(Dispatchers.Main) {next.getButton(AlertDialog.BUTTON_POSITIVE).performClick()}
            val controller=withContext(Dispatchers.Main) {SettingsActivity::class.java.getDeclaredField("backups")
                .apply {isAccessible=true}.get(activity) as SharedBackupController}
            // AlertDialog posts button listeners, so restore() may not have started yet: wait for a
            // settled result, not merely !busy (which is also the untouched idle state).
            withTimeout(15000) {while(controller.state.value.let {it.busy || it.message==R.string.library_backup_idle}) delay(30)}
            assertEquals(R.string.library_backup_failed,controller.state.value.message)
            assertEquals(before,store.readerIdentity());assertEquals(history,store.syncHistorySnapshot())
            assertNull(SelectedLibraryStore(EncryptedPrefsCredentialsBackend(context),workspace).read())
        } finally {scenario?.close();SetupQualificationSession.host=previous;store.shutdown();root.deleteRecursively()}
    }
}
