package com.aragonite.alexandria.app.notes.ocr

import android.util.Log
import com.aragonite.alexandria.app.notes.NotebookStore
import com.aragonite.alexandria.app.notes.recognize.FullPageOcr
import com.aragonite.alexandria.app.notes.recognize.RecognitionModelManager
import com.aragonite.alexandria.app.notes.recognize.Recognizer
import com.aragonite.alexandria.app.notes.recognize.RecognizerError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Lazy full-page device OCR runner. It never prompts for model downloads and never blocks UI
 * navigation; manual runs live in WriterHostActivity because they need dialogs.
 */
class DeviceOcrScheduler(
    private val store: NotebookStore,
    private val recognizer: Recognizer,
    private val modelManager: RecognitionModelManager,
    private val scope: CoroutineScope,
    private val requestSync: () -> Unit,
    private val langTag: String = DEFAULT_LANG,
    private val language: suspend () -> String = {langTag},
    private val useEndpoint:suspend ()->Boolean={false},
    private val enqueueEndpoint:suspend (String,String)->Unit={_,_->},
) {
    private val pending = ArrayDeque<Pair<String,String>>()
    private var running = false

    fun enqueueNotebook(notebookId: String) {
        if (notebookId.isBlank()) return
        scope.launch {
            if(useEndpoint()) {
                runCatching {store.recognitionPages(notebookId,false,true).forEach {enqueueEndpoint(notebookId,it)}}
                    .onFailure {if(it is kotlinx.coroutines.CancellationException)throw it;Log.w(TAG,"Could not queue endpoint recognition")}
                return@launch
            }
            val langTag=language()
            if (!modelManager.isDownloaded(langTag)) return@launch
            val pages = runCatching { store.pagesNeedingClientOcr(notebookId) }
                .onFailure { Log.w(TAG, "failed to list pages needing device OCR", it) }
                .getOrDefault(emptyList())
            if (pages.isEmpty()) return@launch
            pending.addAll(pages.map {notebookId to it})
            drain()
        }
    }

    private fun drain() {
        if (running) return
        running = true
        scope.launch {
            var wroteAny = false
            try {
                while (pending.isNotEmpty()) {
                    val (notebookId,pageId) = pending.removeFirst()
                    if(useEndpoint()) {enqueueEndpoint(notebookId,pageId);continue}
                    val langTag=language()
                    if (!modelManager.isDownloaded(langTag)) continue
                    val strokes = runCatching { store.loadStrokesForPageSync(pageId) }
                        .onFailure { Log.w(TAG, "failed to load page strokes for device OCR", it) }
                        .getOrDefault(emptyList())
                    val existing = store.loadPageTextFromClientSync(pageId)
                    if (!mayWriteAutomaticResult(existing?.model)) continue
                    val result = FullPageOcr.recognizePage(strokes, langTag, recognizer)
                    val recognized = result.getOrNull()
                    if (recognized == null) {
                        val e = result.exceptionOrNull()
                        if (e is RecognizerError.ModelMissing) break
                        Log.w(TAG, "device OCR failed for page $pageId", e)
                        continue
                    }
                    val text = recognized.text
                    if(!useEndpoint() && langTag==language() && store.saveRecognitionIfUnchanged(notebookId,pageId,strokes,existing,text,modelLabel(langTag))) wroteAny = true
                }
            } finally {
                running = false
                if (wroteAny) requestSync()
                if (pending.isNotEmpty()) drain()
            }
        }
    }

    companion object {
        const val DEFAULT_LANG = "en-US"
        fun modelLabel(langTag: String): String = "mlkit-digital-ink:$langTag"
        internal fun mayWriteAutomaticResult(existingModel: String?): Boolean =
            existingModel == null || existingModel.startsWith("mlkit-digital-ink:")
        private const val TAG = "ForestNote/DeviceOcr"
    }
}
