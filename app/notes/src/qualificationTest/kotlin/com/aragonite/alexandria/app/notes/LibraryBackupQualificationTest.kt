package com.aragonite.alexandria.app.notes

import android.database.sqlite.SQLiteDatabase
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.*

class LibraryBackupQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun owner()=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"backup-${UUID.randomUUID()}")},
        executor=Executors.newSingleThreadExecutor(),poster={Handler(Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
    private fun directory()=File(context.cacheDir,"backup-test-${UUID.randomUUID()}").apply {check(mkdirs())}
    private suspend fun waitFor(test:()->Boolean)=withTimeout(20000) {while(!withContext(Dispatchers.Main) {test()}) delay(30)}
    private fun result(activity:SettingsQualificationActivity,code:Int,data:Intent) {
        SettingsQualificationActivity::class.java.getDeclaredMethod("onActivityResult",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Intent::class.java)
            .apply {isAccessible=true}.invoke(activity,9101,code,data)
    }
    private fun scalar(file:File,sql:String)=SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use {db->
        db.rawQuery(sql,null).use {check(it.moveToFirst());it.getString(0)}
    }
    @Test fun cancellationWaitsForQueuedSnapshotBeforeRemovingItsStage()=runBlocking<Unit> {
        val root=directory();val service=SharedLibraryBackups(root)
        val entered=CompletableDeferred<File>();val release=CompletableDeferred<Unit>()
        try {
            val job=launch(Dispatchers.Default) {service.export({file->
                file.writeText("owned stage");entered.complete(file);release.await()
                assertTrue(file.exists())
            }) {error("Cancelled export must not open output")}}
            val stage=entered.await();job.cancel();delay(100)
            assertTrue(stage.exists());assertFalse(job.isCompleted)
            release.complete(Unit);job.join();assertFalse(stage.exists())
        } finally {release.complete(Unit);root.deleteRecursively()}
    }
    @Test fun wholeLibraryRoundTripPreservesBookInkIdentityAndPendingWorkWithoutActivatingIt()=runBlocking<Unit> {
        val store=owner();val root=directory();val service=SharedLibraryBackups(File(root,"copies"))
        try {
            val identity=store.readerIdentity()
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("import",{fixture().inputStream()}).book.id
            val annotation=access.createAnnotation("create","note",book,"original",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":11,"quote":"Write here.","prefix":"","suffix":""}"""),10000,3000)
            val stroke=Stroke(id="backup-ink",points=listOf(StrokePoint(1000,1000,500,0),StrokePoint(2000,2000,700,1)),penWidthMin=7,penWidthMax=35)
            access.appendAnnotationStroke("reader-ink",annotation,ReaderInkCodec.encode(stroke))
            store.save(stroke)
            val before=store.syncHistorySnapshot()
            val output=File(root,"backup.zip")
            val exported=service.export(store::writeDatabaseSnapshot) {output.outputStream()}
            assertEquals(1,exported.books.size);assertTrue(exported.books.single().complete)
            assertEquals(1L,exported.strokes);assertTrue(exported.pending>0)
            val imported=service.import {output.inputStream()}
            assertEquals(exported,imported.inspection)
            assertEquals(identity.first,imported.inspection.identity!!.libraryId)
            assertEquals(identity.second,imported.inspection.identity!!.actor)
            assertEquals("1",scalar(imported.file,"SELECT count(*) FROM reader_annotation"))
            assertEquals("1",scalar(imported.file,"SELECT count(*) FROM reader_stroke"))
            assertEquals("backup-ink",scalar(imported.file,"SELECT id FROM stroke"))
            assertEquals(before,store.syncHistorySnapshot());assertEquals(identity,store.readerIdentity())
            assertEquals(imported.inspection,SharedLibraryBackups(File(root,"copies")).latest()!!.inspection)
            assertFalse(imported.file.canWrite())
            // An export failure cannot damage the owner or publish a recovery copy.
            try { service.export(store::writeDatabaseSnapshot) {object:OutputStream() {override fun write(b:Int) {throw IOException("disk full")}}};fail() } catch(_:IOException) {}
            assertEquals(before,store.syncHistorySnapshot())
            assertFalse(File(root,"copies").listFiles()!!.any {it.name.endsWith(".stage")})
            // A valid envelope with an unsupported schema must not be opened/migrated or published.
            val unsupported=File(root,"unsupported.sqlite")
            store.writeDatabaseSnapshot(unsupported)
            SQLiteDatabase.openDatabase(unsupported.path,null,SQLiteDatabase.OPEN_READWRITE).use {it.version=9999}
            val bad=File(root,"unsupported.zip");bad.outputStream().use {AlexandriaBackupArchive.write(unsupported,it)}
            val hash=AlexandriaBackupArchive.hash(bad)
            try {service.import {bad.inputStream()};fail()} catch(_:IllegalStateException) {}
            assertEquals(hash,AlexandriaBackupArchive.hash(bad))
            assertEquals(1,File(root,"copies").listFiles()!!.count {it.name.endsWith(".sqlite")})
        } finally {store.shutdown();root.deleteRecursively()}
    }

    @Test fun incompleteBooksAreReportedAndLegacySecretBytesAreScrubbedOnlyFromSnapshot()=runBlocking<Unit> {
        val store=owner();val root=directory();val service=SharedLibraryBackups(File(root,"copies"))
        try {
            store.readerIdentity()
            store.readerLibraryForQualification(context.cacheDir).importBook("import",{fixture().inputStream()})
            val source=File(root,"source.sqlite");store.writeDatabaseSnapshot(source)
            SQLiteDatabase.openDatabase(source.path,null,SQLiteDatabase.OPEN_READWRITE).use {db->
                db.execSQL("DELETE FROM rhizome_asset_chunk")
                db.execSQL("UPDATE app_state SET settings_json=? WHERE id=0",arrayOf("""{"syncPassword":"METEOR-SECRET-123456","future":42}"""))
            }
            val sourceHash=AlexandriaBackupArchive.hash(source)
            val zip=File(root,"backup.zip")
            val result=service.export({destination->source.copyTo(destination);Unit}) {zip.outputStream()}
            assertFalse(result.books.single().complete)
            val imported=service.import {zip.inputStream()}
            assertFalse(imported.inspection.books.single().complete)
            assertFalse(imported.file.readBytes().toString(Charsets.ISO_8859_1).contains("METEOR-SECRET-123456"))
            assertTrue(scalar(imported.file,"SELECT settings_json FROM app_state WHERE id=0").contains("\"future\":42"))
            assertEquals(sourceHash,AlexandriaBackupArchive.hash(source))
        } finally {store.shutdown();root.deleteRecursively()}
    }

    @Test fun nativeDataPageHandlesCancelExportAndRecreationWithoutChangingLibrary()=runBlocking<Unit> {
        val store=owner();val root=directory();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            store.readerIdentity();ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            var page=SharedSettingsTestUi.page();val activity=SharedSettingsTestUi.activity()
            withContext(Dispatchers.Main) {page.show(SharedSettingsView.Section.DATA)}
            waitFor {page.findViewWithTag<TextView>("backupStatus")!=null}
            val before=store.syncHistorySnapshot();val output=File(root,"ui-backup.zip")
            withContext(Dispatchers.Main) {
                result(activity,android.app.Activity.RESULT_CANCELED,Intent().setData(Uri.fromFile(output)))
            }
            assertFalse(output.exists())
            withContext(Dispatchers.Main) {
                result(activity,android.app.Activity.RESULT_OK,Intent().setData(Uri.fromFile(output)))
            }
            scenario.recreate();page=SharedSettingsTestUi.page()
            waitFor {page.findViewWithTag<TextView>("backupStatus")?.text==context.getString(R.string.library_backup_exported,output.name)}
            assertEquals(SharedSettingsView.Section.DATA,page.section)
            assertTrue(output.length()>0);assertEquals(before,store.syncHistorySnapshot())
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown();root.deleteRecursively()}
    }
    internal fun fixture():ByteArray=ByteArrayOutputStream().also {out->ZipOutputStream(out).use {zip->
        for((name,text) in linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Meteor Defense Manual</dc:title></metadata><manifest><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>""",
            "text.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Write here. Duck responsibly.</p></body></html>""")) {
            zip.putNextEntry(ZipEntry(name));zip.write(text.toByteArray());zip.closeEntry()
        }
    }}.toByteArray()
}
