package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.recovery.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Explicit two-device archive qualification. Never replaces the interactive library. */
class PdfCrossDeviceQualificationTest {
    @Test fun transferPhase()=runBlocking<Unit> {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val args=InstrumentationRegistry.getArguments()
        val phase=args.getString("pdfTransferPhase")
        assumeTrue(phase!=null)
        require(phase in listOf("export","import","reopen","correct-export","verify-source"))
        val run=checkNotNull(args.getString("pdfTransferRun"))
        require(run.matches(Regex("[a-z0-9]{1,20}")))
        val context=instrumentation.targetContext
        val root=File(context.cacheDir,"pdf-transfer-$run").apply {mkdirs()}
        val archive=File(root,"library.zip");val manifest=File(root,"expected.json")
        val host=QualificationSetupController(context,if(phase in listOf("export","verify-source")) "interactive" else "pdf-transfer-$run")
        suspend fun ready()=withTimeout(45000) {
            while(host.state.value.busy) {host.lastFailure?.let {throw it};delay(50)}
            host.lastFailure?.let {throw it}
        }
        ready()
        if(phase=="import") {
            assertEquals(SetupStatus.EMPTY,host.state.value.status)
            host.create();ready()
            val empty=host.readerStore()
            val copy=SharedLibraryBackups(File(root,"copies")).import {archive.inputStream()}
            host.queueReplacement(copy,empty)
            assertTrue(host.restoreQueued(null).await());ready()
        }
        check(host.state.value.status in setOf(SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED))
        val store=host.readerStore();val library=store.readerLibraryForQualification(context.cacheDir)
        var scenario:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun until(expression:String)=withTimeout(45000) {while(js(expression)!="true") delay(50)}
        try {
            if(phase=="export" || phase=="correct-export") {
                val book=checkNotNull(args.getString("pdfTransferBook"))
                val note=checkNotNull(args.getString("pdfTransferNote"))
                val p=checkNotNull(library.annotation(note))
                if(phase=="correct-export") {
                    // Only the isolated recipient copy is edited, never the source author's note.
                    val before=library.transcription(book,note)
                    library.correctTranscription("cross-device-correction",book,note,before.inputHash,
                        before.correctionRevision,"A phrase and loops.")
                }
                val t=library.transcription(book,note)
                val lease=library.prepareBook(book)
                try {
                    assertEquals("application/pdf",lease.snapshot.book.mediaType)
                    val expected=JSONObject().put("book",book).put("note",note)
                        .put("bookHash",AlexandriaBackupArchive.hash(lease.file))
                        .put("inputHash",p.inputHash).put("anchor",p.anchor!!.raw)
                        .put("width",p.canvasWidth).put("height",p.effectiveHeight).put("strokes",p.strokes.size)
                        .put("text",t.text).put("corrected",t.corrected)
                        .put("position",library.resumePosition(book)?.raw ?: JSONObject.NULL)
                    SharedLibraryBackups(File(root,"copies")).export(store::writeDatabaseSnapshot) {archive.outputStream()}
                    expected.put("archiveHash",AlexandriaBackupArchive.hash(archive))
                    manifest.writeText(expected.toString())
                } finally {library.release(lease)}
            } else {
                val expected=JSONObject(manifest.readText())
                assertEquals(expected.getString("archiveHash"),AlexandriaBackupArchive.hash(archive))
                val book=expected.getString("book");val note=expected.getString("note")
                val p=checkNotNull(library.annotation(note));val t=library.transcription(book,note)
                assertEquals(expected.getString("inputHash"),p.inputHash)
                assertEquals(expected.getString("anchor"),p.anchor!!.raw)
                assertEquals(expected.getLong("height"),p.effectiveHeight)
                assertEquals(expected.getLong("width"),p.canvasWidth)
                assertEquals(expected.getInt("strokes"),p.strokes.size)
                assertEquals(expected.getString("text"),t.text);assertEquals(expected.getBoolean("corrected"),t.corrected)
                if(!expected.isNull("position")) assertEquals(expected.getString("position"),library.resumePosition(book)?.raw)
                val lease=library.prepareBook(book)
                try {assertEquals(expected.getString("bookHash"),AlexandriaBackupArchive.hash(lease.file))}
                finally {library.release(lease)}
                ReaderHostQualificationSession.store=store
                scenario=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
                withTimeout(20000) {while(ReaderHostQualificationSession.view==null) delay(50)}
                until("typeof forestReadOpen==='function'")
                js("forestReadOpen(${JSONObject.quote(book)});true")
                until("!forestReadState().opening && document.querySelector('.pdfRenderer iframe')?.contentDocument.querySelector('.pdfPage')?.naturalWidth>0")
                js("document.getElementById('contents').click();true")
                js("[...document.querySelectorAll('[role=tab]')].find(e=>e.textContent==='Annotations').click();true")
                until("document.querySelectorAll('.annotationJump').length===1")
                assertEquals("true",js("document.querySelector('.annotationJump').textContent.includes(${JSONObject.quote(t.text)})"))
                js("document.querySelector('.annotationJump').click();true")
                until("!document.querySelector('.stickyCard').hidden && document.querySelector('.stickyInk [data-shared-ink]')?.naturalWidth>0")
                val geometry=js("(()=>{const c=document.querySelector('.stickyCard').getBoundingClientRect(),p=document.querySelector('.pdfRenderer iframe').contentDocument.querySelector('.pdfPage').getBoundingClientRect();return {viewport:[innerWidth,innerHeight],card:c.toJSON(),page:p.toJSON()}})()")
                File(root,"$phase-geometry.json").writeText(geometry)
                assertEquals("true",js("(()=>{const r=document.querySelector('.stickyCard').getBoundingClientRect();return r.left>=0&&r.right<=innerWidth+1&&r.top>=0&&r.bottom<=innerHeight+1})()"))
                delay(500)
                val image=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {File(root,"$phase.png").outputStream().use {image.compress(Bitmap.CompressFormat.PNG,100,it)}} finally {image.recycle()}
                assertEquals(expected.getString("inputHash"),library.annotation(note)!!.inputHash)
            }
            instrumentation.sendStatus(0,android.os.Bundle().apply {putString("pdf_transfer_phase",phase);putString("pdf_transfer_path",root.path)})
        } finally {
            scenario?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }
}
