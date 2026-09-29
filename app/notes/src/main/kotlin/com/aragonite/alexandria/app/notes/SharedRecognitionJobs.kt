package com.aragonite.alexandria.app.notes

import android.content.Context
import com.aragonite.alexandria.app.notes.recognize.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Shared-owner, local-only writer backfill. Guarded publication cannot overwrite newer ink/text. */
internal class SharedRecognitionJobs(private val context:Context,private val store:NotebookStore,private val scope:CoroutineScope) {
    data class State(val running:Boolean=false,val completed:Int=0,val failed:Int=0)
    private val mutable=MutableStateFlow(State())
    val state=mutable.asStateFlow()
    private var job:Job?=null
    @Synchronized fun start(replace:Boolean=false) {
        if(job?.isActive==true && !replace)return
        val previousJob=job
        job=scope.launch {
            previousJob?.cancelAndJoin()
            mutable.value=State(running=true)
            val recognizer=MlKitRecognizer(context)
            try {
                val language=HandwritingPreferences.shared(context).current()
                val endpoint=HandwritingPreferences.shared(context).usesEndpoint()
                if(!endpoint) {
                    val models=RecognitionModelManager(context)
                    models.requireAvailable()
                    if(!models.isDownloaded(language))models.download(language).getOrThrow()
                }
                for(notebook in store.syncNotebookIds()) {
                    for(page in store.recognitionPages(notebook,replace,endpoint)) {
                        ensureActive()
                        if(language!=HandwritingPreferences.shared(context).current() || endpoint!=HandwritingPreferences.shared(context).usesEndpoint())break
                        try {
                            if(endpoint) {store.endpointJobs(context).enqueuePage(notebook,page,true,replace);continue}
                            val strokes=store.loadStrokesForPageSync(page)
                            if(strokes.isEmpty())continue
                            val previous=store.loadPageTextFromClientSync(page)
                            if(!replace && previous!=null && !previous.isStale)continue
                            if(!replace && previous?.model?.startsWith("mlkit-digital-ink:")==false)continue
                            val text=withTimeout(60_000) {
                                FullPageOcr.segmentLines(strokes).map {line ->
                                    ensureActive()
                                    val result=recognizer.recognize(line,language)
                                    if(result.exceptionOrNull() is RecognizerError.Empty) "" else result.getOrThrow().text.trim()
                                }.filter {it.isNotEmpty()}.joinToString("\n")
                            }
                            if(!HandwritingPreferences.shared(context).usesEndpoint() && language==HandwritingPreferences.shared(context).current() &&
                                store.saveRecognitionIfUnchanged(notebook,page,strokes,previous,text,"mlkit-digital-ink:$language")) {
                                mutable.value=mutable.value.copy(completed=mutable.value.completed+1)
                            }
                        } catch(e:CancellationException) {currentCoroutineContext().ensureActive();mutable.value=mutable.value.copy(failed=mutable.value.failed+1)}
                        catch(_:Exception) {mutable.value=mutable.value.copy(failed=mutable.value.failed+1)}
                        yield()
                    }
                }
                store.wakeExistingSharedSync()
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {mutable.value=mutable.value.copy(failed=mutable.value.failed+1)}
            finally {recognizer.close();mutable.value=mutable.value.copy(running=false)}
        }
    }
    fun cancel() {job?.cancel()}
}
