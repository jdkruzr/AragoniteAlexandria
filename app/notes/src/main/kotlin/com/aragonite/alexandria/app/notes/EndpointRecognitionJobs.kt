package com.aragonite.alexandria.app.notes

import android.content.Context
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.transcription.*
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.assetDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One foreground/network-aware endpoint worker per shared library owner. Reader,
 * page and lasso entry points enqueue references; only this class contacts providers. */
internal class EndpointRecognitionJobs(context:Context,private val store:NotebookStore,scope:CoroutineScope,
    private val preferences:HandwritingPreferences=HandwritingPreferences.shared(context),
    private val providedConfig:(suspend ()->TranscriptionConfig)?=null,
    private val request:(suspend (TranscriptionConfig,ByteArray)->Result<String>)?=null,
):RecognitionJobHandler {
    private val credentials=SecureCredentialsStore(EncryptedPrefsCredentialsBackend(context))
    private val client=TranscriptionClient(OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(45,TimeUnit.SECONDS).build())
    private val active=MutableStateFlow(false)
    private val wake=Channel<Unit>(Channel.CONFLATED)
    private val mutable=MutableStateFlow(0L)
    val changes=mutable.asStateFlow()
    private val network=SharedSyncNetworkMonitor(context)
    private suspend fun queue()=store.withReader {it.recognitionJobs}
    private suspend fun config():TranscriptionConfig {
        providedConfig?.let {return it()}
        val settings=store.syncSettings()
        return TranscriptionConfig(settings.transcriptionProvider,settings.transcriptionBaseUrl,settings.transcriptionModel,
            withContext(Dispatchers.IO) {credentials.transcriptionApiKey()})
    }
    private fun digest(value:Any?)=assetDigest(value.toString().toByteArray(Charsets.UTF_8))
    private suspend fun configuration(config:TranscriptionConfig)=digest(listOf(config.provider,config.baseUrl.trim(),config.model.trim(),preferences.current()))
    suspend fun isConfigured()=config().isComplete
    private fun data(job:RecognitionJob)=try {Json.parseToJsonElement(job.payload).jsonObject.also {
        require(it["version"]?.jsonPrimitive?.intOrNull==1)
    }} catch(_:Exception) {throw RecognitionRequestFailure(false,"unsupported_job")}
    private fun JsonObject.string(key:String)=getValue(key).jsonPrimitive.content
    private fun JsonObject.automatic()=get("automatic")?.jsonPrimitive?.booleanOrNull==true
    private suspend fun enqueue(kind:RecognitionTarget,target:String,inputHash:String,payload:JsonObject):RecognitionJob {
        check(!store.isRestoredSnapshot()) {"Recognition uploads are paused for a restored snapshot"}
        val config=config();check(config.isComplete) {"Configure the transcription endpoint in Settings first"}
        val result=queue().enqueue(kind,target,inputHash,configuration(config),JsonObject(payload+("version" to JsonPrimitive(1))).toString(),System.currentTimeMillis())
        changed();return result
    }
    suspend fun enqueuePage(notebook:String,page:String,automatic:Boolean=false,replace:Boolean=false):RecognitionJob? {
        if(automatic && !preferences.usesEndpoint())return null
        val snapshot=store.exportRecognitionPage(notebook,page) ?: return null
        if(automatic && snapshot.pages.single().strokes.isEmpty())return null
        val previous=store.loadPageTextFromClientSync(page)
        if(automatic && !replace && previous!=null && !previous.isStale)return null
        return enqueue(RecognitionTarget.PAGE,page,digest(snapshot),buildJsonObject {
            put("notebook",notebook);put("page",page);put("previous",digest(previous));put("automatic",automatic)
            if(replace)put("request",java.util.UUID.randomUUID().toString())
        })
    }
    suspend fun enqueueAnnotation(a:AnnotationProjection,replace:Boolean):RecognitionJob? {
        if(!preferences.usesEndpoint())return null
        return enqueue(RecognitionTarget.ANNOTATION,a.id,checkNotNull(a.inputHash),buildJsonObject {
            put("automatic",true);put("replace",replace)
            if(replace)put("request",java.util.UUID.randomUUID().toString())
        })
    }
    suspend fun enqueueSelection(notebook:String,page:String,strokes:List<Stroke>):RecognitionJob {
        check(preferences.usesEndpoint())
        val ids=strokes.map {it.id}.sorted()
        require(ids.isNotEmpty() && ids.size<=1024)
        return enqueue(RecognitionTarget.SELECTION,"$page:${digest(ids)}",digest(strokes.sortedBy {it.id}),buildJsonObject {
            put("notebook",notebook);put("page",page);put("ids",JsonArray(ids.map(::JsonPrimitive)));put("automatic",true)
        })
    }
    suspend fun list(after:String="")=queue().list(after)
    suspend fun get(id:String)=queue().get(id)
    suspend fun cancel(id:String) {queue().cancel(id);changed()}
    suspend fun retry(id:String) {queue().retry(id,System.currentTimeMillis());changed()}
    fun changed() {mutable.value++;wake.trySend(Unit)}
    fun resume() {active.value=true}
    fun pause() {active.value=false}
    init {scope.launch {
        try {active.collectLatest {enabled ->
            if(!enabled)return@collectLatest
            network.start {online->if(online)scope.launch {
                try {queue().networkAvailable(System.currentTimeMillis())}
                catch(e:CancellationException) {throw e}
                catch(_:Exception) { /* The regular worker will retry once storage is available. */ }
                wake.trySend(Unit)
            }}
            try {
                val runner=RecognitionJobRunner(queue(),this@EndpointRecognitionJobs)
                while(currentCoroutineContext().isActive) {
                    if(!store.isRestoredSnapshot()) {
                        try {while(runner.runOne()) {mutable.value++;yield()}}
                        catch(e:CancellationException) {throw e}
                        catch(_:Exception) { /* Durable work survives a temporarily unavailable owner. */ }
                    }
                    withTimeoutOrNull(5000) {wake.receive()}
                }
            } finally {network.stop()}
        }} finally {network.stop()}
    }}
    private suspend fun selection(payload:JsonObject):List<Stroke> {
        val notebook=payload.string("notebook");val page=payload.string("page")
        val snapshot=store.exportRecognitionPage(notebook,page) ?: return emptyList()
        val ids=payload.getValue("ids").jsonArray.map {it.jsonPrimitive.content}.toSet()
        return snapshot.pages.single().strokes.filter {it.id in ids}.sortedBy {it.id}
    }
    override suspend fun current(job:RecognitionJob):Boolean {
        if(store.isRestoredSnapshot())throw RecognitionRequestFailure(false,"restored_snapshot")
        val payload=data(job);val config=config()
        if(payload.automatic() && !preferences.usesEndpoint())return false
        if(!config.isComplete)throw RecognitionRequestFailure(false,"configuration_required")
        if(configuration(config)!=job.configuration)return false
        return when(job.kind) {
            RecognitionTarget.ANNOTATION->store.withReader {s->s.projections.read(job.target)?.let {it.visible && it.status==ProjectionStatus.READY && it.inputHash==job.inputHash}==true}
            RecognitionTarget.PAGE->{
                val snapshot=store.exportRecognitionPage(payload.string("notebook"),payload.string("page")) ?: return false
                val previous=store.loadPageTextFromClientSync(job.target)
                digest(snapshot)==job.inputHash && (digest(previous)==payload.string("previous") || job.result!=null && previous?.text==job.result && previous?.model==config.modelLabel)
            }
            RecognitionTarget.SELECTION->digest(selection(payload))==job.inputHash
        }
    }
    override suspend fun render(job:RecognitionJob):ByteArray=withContext(Dispatchers.Default) {
        when(job.kind) {
            RecognitionTarget.PAGE->{val p=data(job);val snapshot=checkNotNull(store.exportRecognitionPage(p.string("notebook"),p.string("page")));TranscriptionPageRenderer.renderJpeg(snapshot,snapshot.pages.single())}
            RecognitionTarget.ANNOTATION->{val strokes=store.withReader {checkNotNull(it.projections.read(job.target)).strokes};HandwritingImageRenderer.render(strokes.map(ReaderInkCodec::decode))}
            RecognitionTarget.SELECTION->HandwritingImageRenderer.render(selection(data(job)))
        }
    }
    override suspend fun transcribe(job:RecognitionJob,image:ByteArray):String {
        val config=config()
        if(configuration(config)!=job.configuration)throw RecognitionRequestFailure(false,"configuration_changed")
        try {return (request?.invoke(config,image) ?: client.transcribe(config,image)).getOrThrow()}
        catch(e:CancellationException) {throw e}
        catch(e:TranscriptionException) {
            val code=e.httpCode
            throw RecognitionRequestFailure(code==408 || code==409 || code==429 || code!=null && code>=500,
                code?.let {"http_$it"} ?: "invalid_response",e.retryAfterMillis)
        } catch(_:IOException) {throw RecognitionRequestFailure(true,"offline")}
        catch(_:IllegalArgumentException) {throw RecognitionRequestFailure(false,"invalid_configuration")}
    }
    override suspend fun publish(job:RecognitionJob,text:String):Boolean {
        if(!current(job))return false
        val config=config()
        val queueGuard=queue().publicationGuard(job)
        val allowed={queueGuard() && (!data(job).automatic() || preferences.endpoint.value)}
        val saved=when(job.kind) {
            RecognitionTarget.ANNOTATION->store.withReader {it.state.publishRecognitionIfCurrent("recognition-${job.id}",job.target,job.inputHash,
                "endpoint",config.modelLabel,preferences.current(),text,data(job)["replace"]?.jsonPrimitive?.booleanOrNull==true,allowed)}
            RecognitionTarget.PAGE->{
                val p=data(job);val snapshot=store.exportRecognitionPage(p.string("notebook"),p.string("page")) ?: return false
                if(digest(snapshot)!=job.inputHash)return false
                val previous=store.loadPageTextFromClientSync(job.target)
                if(previous?.text==text && previous.model==config.modelLabel)true
                else if(digest(previous)!=p.string("previous"))false
                else store.saveEndpointPageIfUnchanged(snapshot,previous,text,config.modelLabel,allowed)
            }
            RecognitionTarget.SELECTION->true
        }
        if(saved) {store.wakeExistingSharedSync();store.endpointRecognitionPublished()}
        return saved
    }
}
