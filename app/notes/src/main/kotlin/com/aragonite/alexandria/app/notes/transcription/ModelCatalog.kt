package com.aragonite.alexandria.app.notes.transcription

import com.aragonite.alexandria.core.format.TranscriptionProvider
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit

/** User-requested discovery only. Never upload content, guess a model, or follow credential redirects. */
class ModelCatalog(http:OkHttpClient=OkHttpClient()) {
    private val client=http.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(20,TimeUnit.SECONDS).build()
    suspend fun list(config:TranscriptionConfig):List<String> = withContext(Dispatchers.IO) {
        require(config.provider!=TranscriptionProvider.OFF)
        val base=config.baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/messages")
        val url=(if(base.endsWith("/v1")) "$base/models" else "$base/v1/models").toHttpUrl()
        require(url.username.isEmpty() && url.password.isEmpty() && url.query==null && url.fragment==null)
        val models=linkedSetOf<String>();val cursors=mutableSetOf<String>();var after:String?=null
        repeat(20) {
            ensureActive()
            val pageUrl=url.newBuilder().apply {if(config.provider==TranscriptionProvider.ANTHROPIC_COMPATIBLE) {
                addQueryParameter("limit","100");after?.let {addQueryParameter("after_id",it)}
            }}.build()
            val request=Request.Builder().url(pageUrl).apply {
                if(config.provider==TranscriptionProvider.ANTHROPIC_COMPATIBLE) {
                    header("anthropic-version","2023-06-01")
                    if(config.apiKey.isNotBlank())header("x-api-key",config.apiKey)
                } else if(config.apiKey.isNotBlank())header("Authorization","Bearer ${config.apiKey}")
            }.build()
            val page=client.newCall(request).execute().use {response ->
                check(response.isSuccessful) {"Model listing returned HTTP ${response.code}"}
                val bytes=checkNotNull(response.body).byteStream().use {readBounded(it,2_000_000)}
                Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
            }
            val data=page["data"] as? JsonArray ?: error("Missing model list")
            for(row in data) {
                val id=(row as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull ?: continue
                if(id.isNotBlank() && id.length<=256 && id.none {it.isISOControl()})models.add(id)
            }
            require(models.size<=2000) {"Model listing too large"}
            if(config.provider!=TranscriptionProvider.ANTHROPIC_COMPATIBLE || page["has_more"]?.jsonPrimitive?.booleanOrNull!=true)
                return@withContext models.sorted()
            after=page["last_id"]?.jsonPrimitive?.contentOrNull
            require(!after.isNullOrBlank() && cursors.add(after!!)) {"Invalid model cursor"}
        }
        error("Model listing page limit reached; enter the model manually")
    }
}

/** InputStream.readNBytes is not available on every supported Android release. */
internal fun readBounded(input:java.io.InputStream,limit:Int):ByteArray {
    val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
    while(true) {val n=input.read(buffer);if(n<0)break;require(output.size()+n<=limit) {"Response too large"};output.write(buffer,0,n)}
    return output.toByteArray()
}
