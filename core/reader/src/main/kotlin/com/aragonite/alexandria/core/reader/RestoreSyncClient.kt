package com.aragonite.alexandria.core.reader

import io.rhizome.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL

/** Narrow native candidate API. No redirect forwarding, global DNS changes, UI
 * work, implicit confirmation, credential persistence, or automatic enrollment. */
class RestoreSyncClient(
    private val base:String,
    private val oldDeviceKey:String,
    private val openConnection:(URL)->HttpURLConnection={it.openConnection() as HttpURLConnection},
    allowLoopbackFixture:Boolean=false,
) {
    init {
        val u=URL(base)
        require(u.userInfo==null&&u.query==null&&u.ref==null)
        require(u.protocol=="https"||(allowLoopbackFixture&&u.protocol=="http"&&u.host in setOf("127.0.0.1","localhost")))
        require(oldDeviceKey.matches(Regex("fn-device-v1_[0-9a-f]{64}")))
    }
    data class State(val generation:String,val needsAdoption:Boolean,val baseline:LibrarySnapshot.Baseline?)
    suspend fun receipt(requestId:String):LibrarySnapshot.Baseline? {
        require(isAssetDigest(requestId))
        return try {baseline(json("GET","publications/$requestId"))}
        catch(e:AssetException){if(e.status==404)null else throw e}
    }
    suspend fun state():State {
        val o=json("GET","state")
        return State(o.getValue("generation").jsonPrimitive.content,o.getValue("needs_adoption").jsonPrimitive.boolean,
            o["baseline"]?.takeUnless{it==JsonNull}?.jsonObject?.let(::baseline)).also{require(isAssetDigest(it.generation))}
    }
    suspend fun publish(requestId:String,expected:String,snapshot:String,publisher:String,adminAuthorization:String):LibrarySnapshot.Baseline {
        require(isAssetDigest(requestId)&&isAssetDigest(expected)&&isAssetDigest(snapshot)&&adminAuthorization.startsWith("Basic "));site(publisher)
        return baseline(json("POST","publish",buildJsonObject{put("request_id",requestId);put("expected_generation",expected);put("snapshot",snapshot);put("publisher",publisher)},adminAuthorization))
    }
    suspend fun adopt(b:LibrarySnapshot.Baseline,newActor:String,newTokenHash:String):LibrarySnapshot.Baseline {
        site(newActor);require(isAssetDigest(newTokenHash))
        return baseline(json("POST","adopt",buildJsonObject{put("generation",b.generation);put("snapshot",b.snapshot);put("site_id",newActor);put("token_hash",newTokenHash)})).also{require(it==b)}
    }
    /** Existing asset transport supplies chunk retry/resume. No whole-file buffer. */
    suspend fun upload(file:File,remote:AssetAccess):String=withContext(Dispatchers.IO){
        val id=LibrarySnapshot.hash(file);val d=AssetDescriptor(id,file.length());val info=remote.stage(d)
        require(info.descriptor==d)
        if(info.state!=AssetState.READY){
            require(info.state in setOf(AssetState.STAGING,AssetState.VERIFYING))
            RandomAccessFile(file,"r").use{input->
                var start=0L
                while(start<d.chunkCount){val page=remote.listChunks(id,start,ASSET_PAGE_ENTRIES)
                    require(page.entries.isNotEmpty()&&page.entries.first().index==start)
                    for(e in page.entries){require(e.index==start&&e.byteLength==d.chunkLength(start));input.seek(start*ASSET_CHUNK_BYTES);val bytes=ByteArray(d.chunkLength(start));input.readFully(bytes);val hash=assetDigest(bytes)
                        if(e.sha256==null)remote.writeChunk(id,start,bytes,hash)else require(e.sha256==hash)
                        start++
                    }
                    require(page.nextStart==if(start==d.chunkCount)null else start)
                }
            }
            require(remote.complete(id).state==AssetState.READY)
        }
        id
    }
    /** Target is a NEW private staging file, never a selected database. Failed
     * transfers leave that owned stage for the host to retry/remove explicitly. */
    suspend fun download(b:LibrarySnapshot.Baseline,target:File)=withContext(Dispatchers.IO){
        require(target.createNewFile()){ "Baseline target already exists" }
        val root="assets/${b.snapshot}"
        val query="?generation=${b.generation}"
        val info=json("GET",root+query)
        require(info.getValue("asset_id").jsonPrimitive.content==b.snapshot&&info.getValue("state").jsonPrimitive.content=="ready")
        val length=info.getValue("byte_length").jsonPrimitive.content.toLong();require(length in 1..LibrarySnapshot.MAX_BYTES)
        val d=AssetDescriptor(b.snapshot,length,info.getValue("chunk_bytes").jsonPrimitive.int)
        FileOutputStream(target).use{out->for(n in 0 until d.chunkCount){
            val bytes=request("GET","$root/chunks/$n$query",null,"Bearer $oldDeviceKey",ASSET_CHUNK_BYTES)
            require(bytes.size==d.chunkLength(n));out.write(bytes)
        };out.fd.sync()}
        require(LibrarySnapshot.hash(target)==b.snapshot){ "Baseline digest mismatch" }
    }
    private fun baseline(o:JsonObject)=LibrarySnapshot.Baseline(o.getValue("generation").jsonPrimitive.content,o.getValue("snapshot").jsonPrimitive.content,
        o.getValue("publisher").jsonPrimitive.content,o.getValue("high_water").jsonPrimitive.long,o.getValue("cursor").jsonPrimitive.long)
    private suspend fun json(method:String,path:String,body:JsonObject?=null,auth:String="Bearer $oldDeviceKey"):JsonObject =
        Json.parseToJsonElement(request(method,path,body?.toString()?.toByteArray(),auth,65536).toString(Charsets.UTF_8)).jsonObject
    private suspend fun request(method:String,path:String,body:ByteArray?,auth:String,limit:Int):ByteArray=withContext(Dispatchers.IO){
        val c=openConnection(URL(base.trimEnd('/')+"/sync/restore/v1/"+path))
        try{
            c.instanceFollowRedirects=false;c.connectTimeout=15000;c.readTimeout=if(path=="publish")1_200_000 else 30000
            c.requestMethod=method;c.setRequestProperty("Authorization",auth);c.setRequestProperty("Accept-Encoding","identity")
            if(body!=null){c.doOutput=true;c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(body.size);c.outputStream.use{it.write(body)}}
            val status=c.responseCode
            if(status!=200)throw AssetException(status,"restore_request_failed")
            require(c.contentLengthLong<=limit)
            c.inputStream.use{input->val out=ByteArrayOutputStream();val buffer=ByteArray(8192);while(true){val n=input.read(buffer,0,minOf(buffer.size,limit+1-out.size()));if(n<0)break;out.write(buffer,0,n);require(out.size()<=limit)};out.toByteArray()}
        }finally{c.disconnect()}
    }
}
