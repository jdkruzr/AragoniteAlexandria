package com.aragonite.alexandria.app.notes

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.transcription.TranscriptionConfig
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.TranscriptionProvider
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** Only synthetic ink and an injected fixture transport. No device credentials,
 * provider requests, real-library mutations or changes to the user's recognizer. */
class EndpointRecognitionQualificationTest {
    @Test fun allTargetsShareDurableQueueAndRejectChangedInkAndProvider()=runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val id="endpoint-${UUID.randomUUID()}";var notebook="";var page=""
        val stroke=Stroke(points=listOf(StrokePoint(200,200,300,1),StrokePoint(1000,600,700,2)),brushKind=BrushKind.PENCIL_8B)
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id).also {r ->
            notebook=r.currentNotebookId();page=r.currentPageId();r.saveStroke(stroke)
        }},executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val preferences=HandwritingPreferences(context,id)
        var uploads=0;var offline=true;var changeProvider=false
        var config=TranscriptionConfig(TranscriptionProvider.OPENAI_COMPATIBLE,"https://fixture.invalid","fixture-model","")
        try {
            store.readerIdentity();preferences.saveEndpoint(true)
            val jobs=EndpointRecognitionJobs(context,store,scope,preferences,providedConfig={config},request={_,image ->
                uploads++
                val bitmap=checkNotNull(BitmapFactory.decodeByteArray(image,0,image.size))
                assertTrue(bitmap.width<=1600 && bitmap.height<=4096);bitmap.recycle()
                if(changeProvider)config=config.copy(baseUrl="https://other.invalid")
                if(offline)Result.failure(IOException("fixture offline")) else Result.success("fixture handwriting")
            })
            val queue=store.withReader {it.recognitionJobs};val runner=RecognitionJobRunner(queue,jobs)
            val full=checkNotNull(jobs.enqueuePage(notebook,page))
            runner.runOne();assertEquals(RecognitionJobState.QUEUED,queue.get(full.id)!!.state)
            assertNull(store.loadPageTextFromClientSync(page))
            offline=false;jobs.retry(full.id);runner.runOne()
            assertEquals("fixture handwriting",store.loadPageTextFromClientSync(page)!!.text)
            assertEquals("openai-compatible:fixture-model",store.loadPageTextFromClientSync(page)!!.model)
            assertEquals(RecognitionJobState.COMPLETE,queue.get(full.id)!!.state)
            val selection=jobs.enqueueSelection(notebook,page,listOf(stroke));runner.runOne()
            assertEquals(RecognitionJobState.READY,queue.get(selection.id)!!.state)
            assertEquals("fixture handwriting",queue.get(selection.id)!!.result)
            val projection=store.withReader {s ->
                val bytes="fixture book".toByteArray();val hash=assetDigest(bytes)
                s.assets.stage(AssetDescriptor(hash,bytes.size.toLong()));s.assets.writeChunk(hash,0,bytes,hash);s.assets.complete(hash)
                s.books.publishVerified("book",BookRecord(hash,bytes.size.toLong(),"application/epub+zip",VersionedJson("""{"version":1,"title":"Fixture"}""")))
                s.edits.createAnnotation("create","fixture-annotation",hash,"fixture-session",VersionedJson("""{"version":1,"section":0,"start":0,"end":4,"quote":"text","prefix":"","suffix":""}"""),10000,2000)
                s.edits.appendStroke("stroke","fixture-session",ReaderInkCodec.encode(stroke));s.edits.finish("finish","fixture-session")
                checkNotNull(s.projections.read("fixture-annotation"))
            }
            val annotation=checkNotNull(jobs.enqueueAnnotation(projection,false));runner.runOne()
            assertEquals(RecognitionJobState.COMPLETE,queue.get(annotation.id)!!.state)
            store.withReader {s ->assertEquals("fixture handwriting",s.state.matchingRecognition(projection.id,projection.inputHash!!,1).single().columns["text"])}
            val stale=checkNotNull(jobs.enqueuePage(notebook,page,replace=true))
            store.save(stroke.copy(id=Ulid.generate()))
            store.loadStrokesForPageSync(page) // writer barrier
            val before=uploads;runner.runOne()
            assertEquals(before,uploads);assertEquals(RecognitionJobState.CANCELLED,queue.get(stale.id)!!.state)
            val changed=checkNotNull(jobs.enqueuePage(notebook,page,replace=true));changeProvider=true;runner.runOne()
            assertEquals(RecognitionJobState.CANCELLED,queue.get(changed.id)!!.state)
            assertTrue(store.loadPageTextFromClientSync(page)!!.isStale)
        } finally {scope.cancel();scope.coroutineContext[Job]!!.join();store.shutdown()}
    }
}
