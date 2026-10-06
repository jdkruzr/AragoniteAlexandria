package com.aragonite.alexandria.app.notes

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Looper
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.search.SearchDocKind
import com.aragonite.alexandria.core.format.search.SearchQuery
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.ink.StrokePoint
import com.aragonite.alexandria.core.reader.ReaderCollections
import com.aragonite.alexandria.core.reader.VersionedJson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The Books shelf's Annotations view on the device: seeded highlight + inked sticky, star and tag. */
class DigestQualificationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext

    @Test fun annotationsViewListsStarsTagsAndInkFromTheIndex()=runBlocking<Unit> {
        val id="digest-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={android.os.Handler(Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<ReaderQualificationActivityRead>?=null
        suspend fun ui(block:(ReaderQualificationActivityRead)->Unit)=withContext(Dispatchers.Main) {scenario!!.onActivity(block)}
        suspend fun until(check:(View)->Boolean)=withTimeout(20000) {
            while(true) {var ok=false;ui {ok=check(it.findViewById(android.R.id.content))};if(ok)break;delay(100)}
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("digest",{epub().inputStream()}).book.id
            access.commitSelection(book,"highlight",VersionedJson("""{"version":1,"section":0,"start":0,"end":11,"quote":"Write here.","prefix":"","suffix":" The next"}"""),0)
            val sticky=VersionedJson("""{"version":2,"presentation":"sticky","section":0,"start":0,"end":0,"quote":"","prefix":"","suffix":"","target":{"type":"section"}}""")
            access.commitSelection(book,"sticky",sticky,3000)
            val edit=checkNotNull(access.documentEdit)
            val ticket=checkNotNull(edit.queue.reserveGesture())
            edit.queue.append(ticket,Stroke(points=(0..40).map {StrokePoint(1000+it*180,1500+((it%8)-4)*90,600,it.toLong())},penWidthMin=20,penWidthMax=60))
            assertTrue(edit.queue.end(false));assertTrue(edit.queue.awaitSettled().terminalCommitted)
            access.acknowledgeDocumentEdit(edit)
            stage("seeded")
            val work=access.createTag("tag","Field Work")
            access.setStarred("star",ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION,"selection-sticky"),true)
            access.setTags("tags",ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION,"selection-highlight"),setOf(work))
            val indexer=store.searchIndexer(context);store.resumeReaderWork()
            stage("indexer")
            withTimeout(20000) {while(indexer.search(SearchQuery(kinds=setOf(SearchDocKind.ANNOTATION),tag=work)).results.isEmpty() ||
                indexer.search(SearchQuery(starredOnly=true)).results.isEmpty()) delay(200)}
            stage("indexed")

            access.libraryUi.shelf=SharedLibraryState.Shelf.BOOKS
            ReaderHostQualificationSession.store=store;ReaderHostQualificationSession.sharedLibrary=true
            scenario=ActivityScenario.launch(ReaderQualificationActivityRead::class.java)
            until {it.findViewWithTag<View>("bookFilter")?.isShown==true}
            stage("library")
            ui {a -> val root=a.findViewById<View>(android.R.id.content)
                val shelf=generateSequence(listOf(root)) {views -> views.flatMap {v -> (v as? android.view.ViewGroup)?.let {g -> (0 until g.childCount).map(g::getChildAt)}.orEmpty()}.ifEmpty {null}}
                    .flatten().filterIsInstance<SharedLibraryView>().first()
                SharedLibraryView::class.java.getDeclaredMethod("showAnnotations").apply {isAccessible=true}.invoke(shelf)
            }
            until {it.findViewWithTag<View>("digestEntry:selection-sticky")?.isShown==true && it.findViewWithTag<View>("digestEntry:selection-highlight")?.isShown==true}
            delay(1500) // let the ink preview land before the screenshot
            stage("entries")
            screenshot("digest_all")
            ui {a -> a.findViewById<View>(android.R.id.content).findViewWithTag<View>("digestStarred").performClick()}
            until {it.findViewWithTag<View>("digestEntry:selection-highlight")==null && it.findViewWithTag<View>("digestEntry:selection-sticky")?.isShown==true}
            screenshot("digest_starred")
            // Opening the book reports its chapters; the index relabels "Section 1" with the title.
            withContext(Dispatchers.Main) {checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript("forestReadOpen(${org.json.JSONObject.quote(book)})",null)}
            withTimeout(45000) {while(indexer.search(SearchQuery(starredOnly=true)).results.firstOrNull()?.doc?.locationLabel!="Margins, Mostly") delay(200)}
            stage("chapters")
            // The Library host claims Ready exports for the system picker; export without a host.
            scenario?.close();scenario=null;ReaderHostQualificationSession.cleanup?.join()
            // Export the same view three ways through the real session (no picker: write to private files).
            val session=store.exports(context.cacheDir)
            for(format in com.aragonite.alexandria.app.notes.search.DigestFormat.entries) {
                val job=com.aragonite.alexandria.app.notes.search.DigestExporter.job(context,{indexer},access,SearchQuery(),"Margins",format)
                assertTrue(session.start(job))
                val ready=withTimeout(30000) {session.state.first {it is PreparedExportSession.State.Ready || it is PreparedExportSession.State.Failed}}
                assertTrue("$format: $ready",ready is PreparedExportSession.State.Ready)
                val ticket=(ready as PreparedExportSession.State.Ready).ticket
                val file=File(context.getExternalFilesDir(null),ticket.target.fileName)
                session.claim(ticket);session.picked(ticket.id) {file.outputStream()}
                session.acknowledge(withTimeout(30000) {session.state.first {it is PreparedExportSession.State.Finished}})
                when(format) {
                    com.aragonite.alexandria.app.notes.search.DigestFormat.MARKDOWN -> {
                        val md=file.readText()
                        assertTrue(md,md.contains("# Digest: Margins") && md.contains("## A Field Guide to Margins") && md.contains("### Margins, Mostly"))
                        assertTrue(md,md.contains("> Write here.") && md.contains("#Field-Work") && md.contains("★ Starred"))
                    }
                    com.aragonite.alexandria.app.notes.search.DigestFormat.MARKDOWN_ZIP -> {
                        val names=java.util.zip.ZipFile(file).use {zip -> zip.entries().toList().map {it.name}}
                        assertTrue(names.toString(),names.any {it.endsWith(".md")} && names.count {it.startsWith("images/") && it.endsWith(".png")}==1)
                    }
                    com.aragonite.alexandria.app.notes.search.DigestFormat.PDF -> android.graphics.pdf.PdfRenderer(
                        android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use {pdf ->
                        assertTrue(pdf.pageCount>=1)
                        pdf.openPage(0).use {page ->
                            val bitmap=Bitmap.createBitmap(page.width*2,page.height*2,Bitmap.Config.ARGB_8888).apply {eraseColor(android.graphics.Color.WHITE)}
                            page.render(bitmap,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            File(context.getExternalFilesDir(null),"digest_pdf_page1.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
                        }
                    }
                }
                instrumentation.sendStatus(0,Bundle().apply {putString("export",file.absolutePath)})
            }
            stage("exports")
        } finally {
            scenario?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;ReaderHostQualificationSession.sharedLibrary=false
            store.pauseReaderWork();store.shutdown()
        }
    }

    private fun stage(name:String)=android.util.Log.i("DigestQualification","stage $name")
    private suspend fun screenshot(name:String)=withContext(Dispatchers.IO) {
        val bitmap=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val file=File(context.getExternalFilesDir(null),"$name.png")
            file.outputStream().use {check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
            instrumentation.sendStatus(0,Bundle().apply {putString("screenshot",file.absolutePath)})
        } finally {bitmap.recycle()}
    }

    private fun epub():ByteArray=ByteArrayOutputStream().also {out ->ZipOutputStream(out).use {zip ->
        for((name,text) in linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>A Field Guide to Margins</dc:title></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>""",
            "text.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Write here. The next word stays after the handwriting.</p></body></html>""",
            "nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="text.xhtml">Margins, Mostly</a></li></ol></nav></body></html>""")) {
            zip.putNextEntry(ZipEntry(name).apply {time=0});zip.write(text.toByteArray());zip.closeEntry()
        }
    }}.toByteArray()
}
