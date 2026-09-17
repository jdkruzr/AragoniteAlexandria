package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface RecognitionJobHandler {
    suspend fun current(job:RecognitionJob):Boolean
    suspend fun render(job:RecognitionJob):ByteArray
    suspend fun transcribe(job:RecognitionJob,image:ByteArray):String
    /** Recheck the target revision atomically when publishing. Selection results stay
     * in the queue for explicit retrieval, never a delayed insertion into another page. */
    suspend fun publish(job:RecognitionJob,text:String):Boolean
}
class RecognitionRequestFailure(val retryable:Boolean,val code:String,val retryAfterMillis:Long=0):Exception(code)

/** Provider-independent retry/publication flow shared by every handwriting target.
 * The host owns lifecycle/connectivity; no second scheduler or database connection. */
class RecognitionJobRunner(private val queue:RecognitionQueue,private val handler:RecognitionJobHandler,
    private val clock:()->Long=System::currentTimeMillis) {
    private val gate=Mutex()
    suspend fun runOne():Boolean=gate.withLock {
        val job=queue.claim(clock()) ?: return@withLock false
        try {
            if(!handler.current(job)) {queue.superseded(job);return@withLock true}
            var text=job.result
            if(text==null) {
                val image=handler.render(job)
                currentCoroutineContext().ensureActive()
                if(!queue.owns(job) || !handler.current(job)) {queue.superseded(job);return@withLock true}
                text=handler.transcribe(job,image)
                currentCoroutineContext().ensureActive()
                if(!queue.owns(job) || !handler.current(job)) {queue.superseded(job);return@withLock true}
                queue.saveResult(job,text)
            }
            currentCoroutineContext().ensureActive()
            if(!queue.owns(job))return@withLock true
            if(job.kind==RecognitionTarget.SELECTION) return@withLock true
            if(handler.publish(job,text))queue.complete(job) else queue.superseded(job)
        } catch(e:CancellationException) {throw e}
        catch(e:RecognitionRequestFailure) {queue.failed(job,clock(),e.retryable,e.code,e.retryAfterMillis)}
        catch(_:Exception) {queue.failed(job,clock(),true,"local_error")}
        finally {withContext(NonCancellable) {queue.release(job)}}
        true
    }
}
