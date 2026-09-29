package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.app.notes.recognize.*
import com.aragonite.alexandria.core.reader.StoredRecord
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Existing local ML Kit transport; ink is never uploaded. Owned by the shared reader worker. */
internal class AndroidReaderRecognitionEngine(context:android.content.Context,override val language:String="en-US"):ReaderRecognitionEngine {
    private val context=context.applicationContext
    override val languageChanges get()=HandwritingPreferences.shared(context).language
    override fun forLanguage(language:String)=AndroidReaderRecognitionEngine(context,language)
    override val model="mlkit-digital-ink:$language"
    private val models by lazy {RecognitionModelManager(context)}
    override suspend fun prepare(downloading:()->Unit) {
        models.requireAvailable()
        if(!models.isDownloaded(language)) {
            currentCoroutineContext().ensureActive();downloading();models.download(language).getOrThrow()
        }
        currentCoroutineContext().ensureActive()
    }
    override suspend fun recognize(ink:List<StoredRecord>):String {
        val recognizer=MlKitRecognizer(context)
        try {
            val lines=FullPageOcr.segmentLines(ink.map(ReaderInkCodec::decode))
            val text=mutableListOf<String>()
            for(line in lines) {
                currentCoroutineContext().ensureActive()
                // A failed line cannot become a permanently ready, silently partial result.
                val result=recognizer.recognize(line,language)
                currentCoroutineContext().ensureActive()
                // A doodle with no word candidates is finished work, not a failed model.
                text+=if(result.exceptionOrNull() is RecognizerError.Empty) "" else result.getOrThrow().text.trim()
            }
            return text.filter {it.isNotEmpty()}.joinToString("\n")
        } finally {recognizer.close()}
    }
}
