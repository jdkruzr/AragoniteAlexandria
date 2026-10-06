package com.aragonite.alexandria.app.notes

import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.format.search.SearchQuery
import com.aragonite.alexandria.core.ink.TextBox
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import androidx.test.core.app.ActivityScenario
import com.aragonite.alexandria.app.notes.caldav.ForestNoteLink
import com.aragonite.alexandria.core.reader.ReaderCollections
import com.aragonite.alexandria.core.reader.VersionedJson
import org.json.JSONObject

/** Framework SQLite on the device under test: which FTS mode it gets, and that triggers keep it fresh. */
class SearchIndexQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun deviceIndexFindsNewTextAndRecordsItsMode()=runBlocking<Unit> {
        val id="search-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        try {
            val notebook=CompletableDeferred<String>().also {d->store.createNotebook("Quince Ledger",pageWidth=10000,pageHeight=13333) {d.complete(it)}}.await()
            CompletableDeferred<EditorPageSnapshot>().also {d->store.switchNotebook(notebook) {d.complete(it)}}.await()
            val indexer=store.searchIndexer(context)
            store.resumeReaderWork()
            val mode=indexer.status.value.mode
            android.util.Log.i("SearchIndexQualification","device=${android.os.Build.MODEL} sqlite mode=$mode")
            InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {putString("searchMode",mode.name)})
            withTimeout(20000) {indexer.status.first {it.ready && it.pending==0L}}
            assertEquals(listOf("notebook:$notebook"),indexer.search(SearchQuery("quince")).results.map {it.doc.key})

            store.saveTextBox(TextBox(id="box-$id",x=0,y=0,width=100,height=50,text="Persimmon café",fontName="Roboto-Regular.ttf",fontSize=32))
            val hit=withTimeout(20000) {
                var found=emptyList<String>()
                while(found.isEmpty()) {delay(200);found=indexer.search(SearchQuery("cafe persim",kinds=setOf(SearchDocKind.PAGE))).results.map {it.doc.containerTitle}}
                found
            }
            assertEquals(listOf("Quince Ledger"),hit)
        } finally {store.pauseReaderWork();store.shutdown()}
    }

    /** Starred annotation → index → annotation deep link → the real reader host opens the book at it. */
    @Test fun annotationResultsAndLinksOpenTheBookAtTheAnnotation()=runBlocking<Unit> {
        val id="search-link-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var scenario:ActivityScenario<ReaderQualificationActivityRead>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String)=withTimeout(45000) {while(js(expression)!="true") delay(100)}
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("search-fixture",{epub().inputStream()}).book.id
            val sticky=VersionedJson("""{"version":2,"presentation":"sticky","section":0,"start":0,"end":0,"quote":"","prefix":"","suffix":"","target":{"type":"section"}}""")
            access.commitSelection(book,"sticky",sticky,1000)
            val edit=checkNotNull(access.documentEdit)
            assertTrue(edit.queue.end(false));assertTrue(edit.queue.awaitSettled().terminalCommitted)
            access.acknowledgeDocumentEdit(edit)
            access.setStarred("star",ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION,"selection-sticky"),true)

            val indexer=store.searchIndexer(context);store.resumeReaderWork()
            val hit=withTimeout(20000) {
                var found:com.aragonite.alexandria.core.format.search.SearchDoc?=null
                while(found==null) {delay(200);found=indexer.search(SearchQuery(starredOnly=true)).results.firstOrNull()?.doc}
                found
            }
            assertEquals("annotation:selection-sticky",hit.key);assertEquals(book,hit.containerId);assertEquals("sticky",hit.subkind)
            assertEquals("Search Fixture",hit.containerTitle)

            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(ReaderQualificationActivityRead::class.java)
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
            waitFor("typeof forestReadLibraryOpen==='function'")
            withContext(Dispatchers.Main) {scenario!!.onActivity {activity ->
                // routeDeepLink, not onNewIntent: setIntent would hide the activity from ActivityScenario.
                LibraryActivityRead::class.java.getDeclaredMethod("routeDeepLink",android.content.Intent::class.java).apply {isAccessible=true}
                    .invoke(activity,android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(ForestNoteLink.annotation(book,"selection-sticky"))))
            }}
            waitFor("forestReadState().book===${JSONObject.quote(book)} && !forestReadState().opening")
            waitFor("document.getElementById('status').textContent.includes('tap the highlight')")
            assertEquals("true",js("forestReadState().editing===null"))
            android.util.Log.i("SearchIndexQualification","annotation link opened the book at the annotation")
        } catch(e:Throwable) {android.util.Log.e("SearchIndexQualification","failed before close",e);throw e
        } finally {
            scenario?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.pauseReaderWork();store.shutdown()
        }
    }

    private fun epub():ByteArray=ByteArrayOutputStream().also {out ->ZipOutputStream(out).use {zip ->
        for((name,text) in linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Search Fixture</dc:title></metadata><manifest><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>""",
            "text.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Find me from the library search.</p></body></html>""")) {
            zip.putNextEntry(ZipEntry(name).apply {time=0});zip.write(text.toByteArray());zip.closeEntry()
        }
    }}.toByteArray()
}
