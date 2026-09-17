package com.aragonite.alexandria.app.notes

import android.content.Context
import com.aragonite.alexandria.core.reader.*

/** Thin routing adapter: no HTTP client, retry loop or second queue. */
internal class RoutingReaderRecognitionEngine(private val context:Context,private val jobs:EndpointRecognitionJobs,
    override val language:String="en-US",private val remote:Boolean=HandwritingPreferences.shared(context).endpoint.value):ReaderRecognitionEngine {
    private val local=AndroidReaderRecognitionEngine(context,language)
    override val languageChanges get()=HandwritingPreferences.shared(context).language
    override val endpointChanges get()=HandwritingPreferences.shared(context).endpoint
    override val model get()=local.model
    override fun forLanguage(language:String)=RoutingReaderRecognitionEngine(context,jobs,language)
    override suspend fun prepare(downloading:()->Unit) {if(!remote)local.prepare(downloading)}
    override suspend fun recognize(ink:List<StoredRecord>):String {check(!remote);return local.recognize(ink)}
    override suspend fun enqueue(annotation:AnnotationProjection,replace:Boolean):Boolean {
        if(!remote)return false
        jobs.enqueueAnnotation(annotation,replace)
        return true
    }
}
