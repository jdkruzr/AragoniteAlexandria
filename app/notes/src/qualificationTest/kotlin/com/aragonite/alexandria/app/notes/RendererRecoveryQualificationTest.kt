package com.aragonite.alexandria.app.notes

import android.database.sqlite.SQLiteDatabase
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Kill a real renderer, not the app or a simulated error callback. Never opens user data. */
class RendererRecoveryQualificationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext

    @Test fun crashBehindLibraryKeepsShelfUsableAndBookOffersRecovery()=runBlocking<Unit> {
        val id="renderer-shelf-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        var root:View?=null
        suspend fun waitNative(test:()->Boolean)=withTimeout(20000) {
            while(!withContext(Dispatchers.Main) {test()}) delay(50)
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("import",{fixture().inputStream()}).book.id
            ReaderHostQualificationSession.store=store;ReaderHostQualificationSession.sharedLibrary=true
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            activity.onActivity {root=it.findViewById(android.R.id.content)}
            waitNative {root?.findViewWithTag<View>("book:$book")?.isShown==true}
            val failed=checkNotNull(ReaderHostQualificationSession.view)
            assertTrue(failed.libraryCovered)
            withContext(Dispatchers.Main) {failed.web.loadUrl("chrome://crash")}
            waitNative {failed.rendererUnavailable}
            withContext(Dispatchers.Main) {
                assertTrue(root!!.findViewWithTag<View>("book:$book").isShown)
                assertTrue(root!!.findViewWithTag<View>("book:$book").performClick())
            }
            waitNative {!failed.libraryCovered && failed.findViewWithTag<View>("readerRecoveryRetry")?.isShown==true}
            withContext(Dispatchers.Main) {failed.findViewWithTag<View>("readerRecoveryRetry").performClick()}
            waitNative {ReaderHostQualificationSession.view!==failed && ReaderHostQualificationSession.view?.libraryCovered==true}
            withContext(Dispatchers.Main) {assertTrue(root!!.findViewWithTag<View>("book:$book").isShown)}
            assertSame(access,store.readerLibraryForQualification(context.cacheDir))
            assertNull(access.documentEdit)
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;ReaderHostQualificationSession.sharedLibrary=false;store.shutdown()
        }
    }

    @Test fun killedRendererResumesSavedEditWithoutReauthoringAndCanRecoverAgain()=runBlocking<Unit> {
        val id="renderer-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        fun host()=checkNotNull(ReaderHostQualificationSession.view)
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            host().web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitJs(expression:String) {
            instrumentation.sendStatus(0,android.os.Bundle().apply {putString("renderer_wait",expression)})
            withTimeout(45000) {while(js(expression)!="true") delay(50)}
        }
        suspend fun waitNative(test:()->Boolean)=withTimeout(20000) {
            while(!withContext(Dispatchers.Main) {test()}) delay(50)
        }
        suspend fun ready()=waitNative {host().documentInk?.ink?.let {it.canvasReady && !it.workPending && it.inputEnabled()}==true}
        fun history()=SQLiteDatabase.openDatabase(context.getDatabasePath("reader-qualification-$id.db").path,null,SQLiteDatabase.OPEN_READONLY).use {db ->
            db.rawQuery("SELECT * FROM rhizome_outbox ORDER BY 1",null).use {c ->
                buildList {while(c.moveToNext()) add((0 until c.columnCount).map {if(c.isNull(it)) null else c.getString(it)})}
            }
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("import",{fixture().inputStream()}).book.id
            val original=access.createAnnotation("create","note",book,"original",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":11,"quote":"Write here.","prefix":"","suffix":""}"""),10000,3000)
            access.appendAnnotationStroke("original-ink",original,ReaderInkCodec.encode(Stroke(id="older-stroke",
                points=listOf(StrokePoint(1000,1000,500,0),StrokePoint(2000,2000,500,1)),penWidthMin=7,penWidthMax=35)))
            ReaderHostQualificationSession.store=store
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            waitNative {ReaderHostQualificationSession.view!=null}
            waitJs("typeof forestReadOpen==='function'")
            js("forestReadOpen(${JSONObject.quote(book)});true")
            waitJs("!forestReadState().opening && !!document.querySelector('foliate-paginator')?.getContents()[0]?.doc.querySelector('[data-shared-ink]')")
            js("document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('[data-shared-ink]').parentElement.click();true")
            waitJs("forestReadState().editAttached");ready()
            val edit=checkNotNull(access.documentEdit)
            withContext(Dispatchers.Main) {
                val ink=host().documentInk!!.ink
                ink.begin(Tool.Pen,ink.params)
                ink.accept(InkSample(2000,300,500,0),InkPhase.DOWN)
                ink.accept(InkSample(3000,700,600,1),InkPhase.UP)
            }
            withTimeout(15000) {edit.queue.awaitSettled()}
            val saved=edit.queue.preview();assertEquals(2,saved.size)
            val before=history()
            repeat(2) {round ->
                val failed=host()
                withContext(Dispatchers.Main) {
                    // A covered reader must not refresh over another native surface.
                    if(round==1) {failed.coverLibrary(true);failed.pause()}
                    assertTrue(checkNotNull(failed.web.webViewRenderProcess).terminate())
                }
                waitNative {failed.rendererUnavailable && failed.findViewWithTag<View>("readerRecovery")!=null}
                assertSame(failed,host())
                withContext(Dispatchers.Main) {assertNull(failed.web.parent)}
                withContext(Dispatchers.Main) {failed.dispose()}.join()
                assertSame(edit,access.documentEdit)
                assertEquals(saved,edit.queue.preview());assertEquals(before,history())
                if(round==1) {
                    val refreshes=ReaderHostQualificationSession.refreshes
                    delay(500);assertEquals(refreshes,ReaderHostQualificationSession.refreshes)
                }
                withContext(Dispatchers.Main) {
                    failed.coverLibrary(false);failed.resume()
                    assertTrue(failed.findViewWithTag<View>("readerRecoveryRetry").performClick())
                }
                waitNative {host()!==failed}
                waitJs("typeof forestReadState==='function' && forestReadState().editAttached");ready()
                assertSame(edit,access.documentEdit)
                withContext(Dispatchers.Main) {assertEquals(saved,host().documentInk!!.ink.strokes)}
                assertEquals("Retry must not replay authoring commands",before,history())
            }
            js("document.getElementById('finishInk').click();true")
            waitJs("!forestReadState().editing && forestReadState().inkTiles>0")
            assertNull(access.documentEdit)
            assertEquals(saved.map {it.id},access.annotation("note")!!.strokes.map {it.id})
            assertEquals(SessionState.FINISHED,access.annotationSessionState(edit.queue.session.id))
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }

    private fun fixture():ByteArray=ByteArrayOutputStream().also {out ->ZipOutputStream(out).use {zip ->
        for((name,text) in linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Renderer Recovery Check</dc:title></metadata><manifest><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>""",
            "text.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Write here. The next word stays after the handwriting.</p></body></html>""")) {
            zip.putNextEntry(ZipEntry(name).apply {time=0});zip.write(text.toByteArray());zip.closeEntry()
        }
    }}.toByteArray()
}
