package com.aragonite.alexandria.app.notes

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.*
import com.aragonite.alexandria.core.reader.VersionedJson
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Trusted app shell + script-disabled book frames. The caller supplies the existing owner;
 * this View never creates/enrolls a library. No legacy JS-interface fallback.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class ReaderHostView(context:Context,private val library:ReaderLibraryAccess,
    private val importBook:()->Unit,private val refresh:(android.view.View)->Unit,
    private val rendered:(String)->Unit={},private val inkBackend:com.aragonite.alexandria.core.ink.InkBackend?=null,
    private val openLibrary:(()->Unit)?=null,private val openSettings:(()->Unit)?=null,
    private val retryRenderer:((ReaderHostView)->Unit)?=null,
    private val startupBook:suspend ()->String?={null},
    private val revealReaderPrompt:()->Unit={},
    /** Pulls other devices' changes (bounded); true when sync finished. */
    private val catchUp:suspend ()->Boolean={false}):FrameLayout(context) {
    /** Annotations tab → Export Digest for the open book: (book id, title). Set by the Library host. */
    var exportDigest:((String,String)->Unit)?=null
    val web=WebView(context)
    // TouchHelper is bound to a SurfaceView identity. Reuse that same capture surface when
    // moving between annotation slices; only its parent/rectangle and StrokeSink change.
    private val inkInput=if(inkBackend?.requiresInputSurface()==true) inkBackend.createInputSurface(context) else null
    @Volatile internal var documentInk:ReaderDocumentInkView?=null
        private set
    @Volatile private var editingToken:String?=null
    private var resumed=false
    private var editorFrameReady=false
    private var menuGeneration=0L
    val editing get()=documentInk!=null || library.documentEdit!=null
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
    private data class Message(val data:String,val reply:JavaScriptReplyProxy)
    private val messages=Channel<Message>(16)
    private val books=ConcurrentHashMap<String,PreparedReaderBook>()
    private val localeResources=ReaderLocaleResources(context)
    @Volatile private var disposed=false
    internal var rendererUnavailable=false
        private set
    private var cleanup:Job?=null
    private val recoveryRefresh=AfterDrawRefresh()
    private val documentRefresh=AfterDrawRefresh()
    private var retryButton:android.widget.Button?=null
    private var refreshGeneration=0L
    private var libraryNavigation:CompletableDeferred<Boolean>?=null
    private var libraryPrompt:CompletableDeferred<Unit>?=null
    private var readerPromptShowing=false
    private val worker=scope.launch {
        for(message in messages) {
            var id="";var action="?"
            val response=try {
                val request=JSONObject(message.data);id=request.getString("id");action=request.optString("action","?")
                require(id.matches(Regex("[0-9]{1,12}")))
                JSONObject().put("id",id).put("result",handle(request))
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {
                // The page only sees a generic message; keep the cause where a developer can find it.
                android.util.Log.w("ReaderHost","bridge action $action failed",e)
                JSONObject().put("id",id).put("error",when(e) {
                    is com.aragonite.alexandria.core.reader.ReaderAnchorChangedException -> e.message
                    is com.aragonite.alexandria.core.reader.ReaderTranscriptionChangedException -> context.getString(R.string.reader_transcription_changed)
                    else -> context.getString(R.string.reader_action_failed)
                }).put("code",when(e) {
                    is com.aragonite.alexandria.core.reader.ReaderAnchorChangedException -> "anchor_changed"
                    is com.aragonite.alexandria.core.reader.ReaderTranscriptionChangedException -> "transcription_changed"
                    else -> JSONObject.NULL
                })
            }
            withContext(Dispatchers.Main) {if(!disposed) runCatching {message.reply.postMessage(response.toString())}}
        }
    }
    init {
        addView(web,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
        web.settings.apply {
            javaScriptEnabled=true;domStorageEnabled=false;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;setSupportMultipleWindows(false)
        }
        val loader=WebViewAssetLoader.Builder().addPathHandler("/assets/",WebViewAssetLoader.AssetsPathHandler(context)).build()
        fun refused()=WebResourceResponse("text/plain","utf-8",403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
        web.webViewClient=object:WebViewClient() {
            override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean {
                // A renderer can serve several hosts. Handle only the supplied view, including
                // callbacks for an already-disposing host; returning false kills the whole app.
                if(view===web && !disposed) {
                    rendererUnavailable=true
                    android.util.Log.w("ReaderHostView","Renderer exited crashed=${detail.didCrash()}")
                    dispose()
                    showRecovery()
                }
                return true
            }
            override fun shouldInterceptRequest(view:WebView?,request:WebResourceRequest):WebResourceResponse {
                val path=ReaderResourcePolicy.path(request.url.toString(),request.method,request.isForMainFrame) ?: return refused()
                if(path.startsWith("/assets/")) return loader.shouldInterceptRequest(request.url)?.also {
                    // Android 11's MIME table predates module JS and some WASM types.
                    if(path.endsWith(".mjs"))it.mimeType="text/javascript"
                    if(path.endsWith(".wasm"))it.mimeType="application/wasm"
                } ?: refused()
                val book=books[path.removePrefix("/book/")] ?: return refused()
                return runCatching {
                    val size=book.snapshot.book.byteLength
                    val header=request.requestHeaders.entries.firstOrNull {it.key.equals("Range",true)}?.value
                    val range=header?.let {ReaderBookRange.parse(it,size)}
                    if(header!=null && range==null)return@runCatching WebResourceResponse("text/plain",null,416,"Range Not Satisfiable",mapOf("Content-Range" to "bytes */$size"),ByteArrayInputStream(byteArrayOf()))
                    val headers=mutableMapOf("Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff","Accept-Ranges" to "bytes")
                    if(range!=null)headers["Content-Range"]="bytes ${range.start}-${range.end}/$size"
                    val stream=book.file.inputStream()
                    try {
                        // WebView's stream loader validates Range against available(),
                        // skips to its start, and supplies Content-Length itself. Give it
                        // the file at zero; cap the absolute end, not the range length.
                        // Pre-seeking here makes every nonzero request seek twice.
                        WebResourceResponse(book.snapshot.book.mediaType,null,if(range==null)200 else 206,if(range==null)"OK" else "Partial Content",headers,ReaderRangeStream(stream,range?.let {it.end+1} ?: size))
                    } catch(e:Throwable) {stream.close();throw e}
                }.getOrElse {refused()}
            }
            override fun shouldOverrideUrlLoading(view:WebView?,request:WebResourceRequest)=
                request.isForMainFrame || !request.url.toString().startsWith("blob:${ReaderResourcePolicy.ORIGIN}/")
        }
        if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web,"ForestRead",setOf(ReaderResourcePolicy.ORIGIN)) {_,message,origin,main,reply ->
                if(disposed || !ReaderResourcePolicy.bridge(origin.toString(),main,web.url)) return@addWebMessageListener
                val data=message.data ?: return@addWebMessageListener
                // Corrections may contain 65,536 UTF-16 units, escaped in JSON.
                if(data.length<=512*1024) messages.trySend(Message(data,reply))
            }
            web.loadUrl(ReaderResourcePolicy.ENTRY)
        } else web.loadData(context.getString(R.string.reader_secure_messaging_required),"text/plain","utf-8")
        library.recognitionStatus()?.let {status -> scope.launch {
            status.collect {value -> withContext(Dispatchers.Main) {
                if(!disposed && resumed) web.evaluateJavascript("window.forestReadRecognitionChanged?.(${recognitionJson(value)})",null)
            }}
        }}
    }
    private fun recognitionJson(value:ReaderRecognitionStatus)=JSONObject().put("message",ReaderRecognitionText.message(context,value))
        .put("revision",value.revision).put("retryable",value.retryable)
    private suspend fun handle(request:JSONObject):Any {
        return when(request.getString("action")) {
            "localeConfig" -> localeResources.configuration()
            "localeQuantities" -> localeResources.quantities(request.getJSONObject("samples"))
            "libraryConfig" -> openLibrary!=null
            "settingsConfig" -> JSONObject().put("enabled",openSettings!=null).put("label",context.getString(R.string.settings_title))
            "settings" -> {
                check(!editing);withContext(Dispatchers.Main) {if(!disposed) openSettings?.invoke()};JSONObject.NULL
            }
            "library" -> {
                check(!editing);withContext(Dispatchers.Main) {if(!disposed) openLibrary?.invoke()};JSONObject.NULL
            }
            "libraryOpened" -> {withContext(Dispatchers.Main) {libraryNavigation?.complete(request.optBoolean("ok"))};JSONObject.NULL}
            "readerPrompt" -> {
                check(!editing)
                withContext(Dispatchers.Main) {
                    readerPromptShowing=request.optBoolean("active")
                    if(readerPromptShowing) {libraryPrompt?.complete(Unit);revealReaderPrompt()}
                }
                JSONObject.NULL
            }
            "recognitionState" -> {
                checkNotNull(books[request.getString("token")])
                library.recognitionStatus()?.value?.let(::recognitionJson) ?: JSONObject.NULL
            }
            "recognitionRetry" -> {
                checkNotNull(books[request.getString("token")]);library.retryRecognition();JSONObject.NULL
            }
            "list" -> {
                val page=library.list(request.optString("after").takeIf {it.isNotEmpty() && it!="null"})
                JSONObject().put("editing",library.documentEdit?.queue?.session?.book ?: JSONObject.NULL)
                    .put("resumeBook",startupBook() ?: JSONObject.NULL)
                    .put("next",page.next ?: JSONObject.NULL).put("books",JSONArray(page.books.map {b ->
                    JSONObject().put("id",b.book.id).put("ready",b.contentReady).put("title",title(b))
                }))
            }
            "open" -> {
                val book=request.getString("book")
                check(library.documentEdit?.queue?.session?.book?.let {it==book}!=false) {"Finish the active edit first"}
                val prepared=library.prepareBook(book)
                val resume=library.resumePositionSource(book)
                val token=UUID.randomUUID().toString();books[token]=prepared
                JSONObject().put("book",book).put("token",token).put("url","${ReaderResourcePolicy.ORIGIN}/book/$token")
                    .put("title",title(prepared.snapshot)).put("mediaType",prepared.snapshot.book.mediaType)
                    .put("preferences",prepared.preferences?.let {JSONObject(it.raw)} ?: JSONObject.NULL)
                    .put("location",resume?.first?.let {JSONObject(it.raw)} ?: JSONObject.NULL)
                    .put("locationFromOtherDevice",resume?.second==true)
                    .put("editing",library.documentEdit?.let {JSONObject().put("metadata",JSONObject(it.metadata))
                        .put("canvasY",it.canvasY).put("terminal",it.queue.state.value.terminalCommitted)} ?: JSONObject.NULL)
            }
            // The newest position across devices, for a book the Library reveals while it is still loaded.
            // After a book is showing: pull other devices' changes (bounded). True when sync finished.
            "catchUp" -> catchUp()
            "resumePosition" -> library.resumePositionSource(request.getString("book")).let {resume ->
                JSONObject().put("location",resume?.first?.let {JSONObject(it.raw)} ?: JSONObject.NULL)
                    .put("locationFromOtherDevice",resume?.second==true)
            }
            // The reader moved to a position another device saved: say so, briefly.
            "caughtUp" -> {withContext(Dispatchers.Main) {
                if(!disposed) android.widget.Toast.makeText(context,R.string.reader_caught_up,android.widget.Toast.LENGTH_SHORT).show()
            };JSONObject.NULL}
            "release" -> {
                val token=request.getString("token")
                check(token!=editingToken)
                books[token]?.let {library.release(it);books.remove(token,it)}
                JSONObject.NULL
            }
            "preferences" -> {check(!editing);library.applyPreferences(request.getString("book"),VersionedJson(request.getJSONObject("value").toString()));JSONObject.NULL}
            "position" -> {
                check(!editing)
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                val value=request.getJSONObject("value")
                require(value.getInt("version")==1 && value.getInt("section")>=0 && value.getInt("offset")>=0)
                library.savePosition(request.getString("command"),book,VersionedJson(value.toString()));JSONObject.NULL
            }
            "preferencesCurrent" -> {check(!editing);library.preferences(request.getString("book"))?.let {JSONObject(it.raw)} ?: JSONObject.NULL}
            "adjustHighlight" -> {
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                JSONObject(library.adjustHighlight(book,request.getString("annotation"),request.getString("command"),
                    VersionedJson(request.getJSONObject("expected").toString()),request.getString("inputHash"),
                    VersionedJson(request.getJSONObject("anchor").toString())))
            }
            "selectionCommit" -> {
                checkNotNull(inkBackend) {"Native editor unavailable"}
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                JSONObject(library.commitSelection(book,request.getString("command"),
                    VersionedJson(request.getJSONObject("anchor").toString()),request.getLong("height"),
                    if(request.isNull("existing")) null else request.getString("existing"),
                    if(request.isNull("inputHash")) null else request.getString("inputHash")))
            }
            "editBegin" -> {
                checkNotNull(inkBackend) {"Native editor unavailable"}
                library.loadEditorTools()
                val token=request.getString("token");val book=checkNotNull(books[token]).snapshot.book.id
                val annotation=request.getString("annotation");val hash=request.getString("inputHash")
                documentInk?.let {existing ->
                    check(editingToken==token && existing.edit.queue.session.annotation==annotation)
                    return JSONObject().put("session",existing.edit.queue.session.id)
                }
                val retained=library.documentEdit
                val metadata=if(retained!=null) {
                    check(retained.queue.session.book==book && retained.queue.session.annotation==annotation)
                    JSONObject(retained.metadata)
                } else JSONObject(ReaderAnnotationPresentation.metadata(checkNotNull(library.annotationForBook(book,annotation))).toString())
                check(metadata.getString("inputHash")==hash)
                val slot=request.getJSONObject("slot")
                val placement=withContext(Dispatchers.Main) {
                    check(!disposed && documentInk==null)
                    ReaderEditPlacement.create(slot.getDouble("x"),slot.getDouble("y"),slot.getDouble("width"),slot.getDouble("height"),
                        slot.getDouble("start"),slot.getDouble("end"),metadata.getInt("width"),metadata.getLong("height"),
                        request.getDouble("viewportWidth"),request.getDouble("viewportHeight"),web.width,web.height)
                }
                val command=request.getString("command");require(command.matches(Regex("[a-zA-Z0-9-]{1,80}")))
                val edit=library.beginDocumentEdit(book,annotation,hash,command,slot.getDouble("start"))
                withContext(Dispatchers.Main) {
                    check(!disposed && web.width==placement.viewportWidth && web.height==placement.viewportHeight)
                    val view=ReaderDocumentInkView(context,edit,placement,inkBackend,inkInput,{warning ->
                        if(!disposed) web.evaluateJavascript("window.forestReadEditUnavailable?.(${JSONObject.quote(warning)})",null)
                    }) {state ->
                        if(!disposed) {
                            val payload=JSONObject().put("annotation",annotation).put("token",token).put("pending",state.pending)
                                .put("failed",state.failedCommand!=null).put("terminal",state.terminalRequested).put("saved",state.settled)
                            web.evaluateJavascript("window.forestReadEditStatus?.($payload)",null)
                        }
                    }
                    documentInk=view;editingToken=token;editorFrameReady=false
                    addView(view,LayoutParams(placement.width,placement.height).apply {leftMargin=placement.x;topMargin=placement.y})
                    // Present the browser's compact editing controls before firmware ink can
                    // suppress ordinary UI posting. Never reactivate a replaced/closed surface.
                    web.postVisualStateCallback(0,object:WebView.VisualStateCallback() {
                        override fun onComplete(requestId:Long) {web.postOnAnimation {
                            if(!disposed && documentInk===view) {editorFrameReady=true;if(resumed) view.resume()}
                        }}
                    })
                }
                JSONObject().put("session",edit.queue.session.id)
            }
            "editTools" -> {
                val token=request.getString("token");check(token==editingToken)
                val pen=request.getString("pen");com.aragonite.alexandria.core.ink.BrushKind.valueOf(pen)
                val width=request.getInt("width");require(width in 7..250)
                val taperStart=request.optInt("taperStart",library.editorTools.taperStart)
                val taperEnd=request.optInt("taperEnd",library.editorTools.taperEnd)
                require(taperStart in 0..3 && taperEnd in 0..3)
                val tools=ReaderEditorTools(pen,width,request.getBoolean("erasing"),taperStart,taperEnd)
                withContext(Dispatchers.Main) {
                    val view=checkNotNull(documentInk)
                    if(!view.setTools(tools)) afterEditorFrame(view) {it.closeMenu()}
                }
                library.saveEditorTools(tools)
                JSONObject.NULL
            }
            "editToolsState" -> {
                checkNotNull(books[request.getString("token")])
                val tools=library.editorTools
                JSONObject().put("pen",tools.pen).put("width",tools.width).put("erasing",tools.erasing)
                    .put("taperStart",tools.taperStart).put("taperEnd",tools.taperEnd)
                    .put("widths",JSONObject(library.editorWidths.toMap()))
            }
            "editMenuPrepare" -> {
                check(request.getString("token")==editingToken)
                val view=withContext(Dispatchers.Main) {checkNotNull(documentInk).also {it.prepareMenu();menuGeneration++}}
                val p=view.placement
                val bitmap=com.aragonite.alexandria.core.ink.InkWorkerGeometry(p.width,p.height,p.canvasWidth,p.start,p.end).render(view.edit.queue.preview())
                val out=ByteArrayOutputStream()
                try {check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))} finally {bitmap.recycle()}
                check(out.size()<=4*1024*1024)
                val cssWidth=request.getDouble("viewportWidth");require(cssWidth.isFinite() && cssWidth>0)
                val scale=p.viewportWidth/cssWidth
                JSONObject().put("image","data:image/png;base64,"+android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP))
                    .put("x",p.x/scale).put("y",p.y/scale).put("width",p.width/scale).put("height",p.height/scale)
            }
            "editMenuShow", "editMenuClose" -> {
                check(request.getString("token")==editingToken)
                val show=request.getString("action")=="editMenuShow"
                withContext(Dispatchers.Main) {
                    afterEditorFrame(checkNotNull(documentInk)) {if(show) it.showMenu() else it.closeMenu()}
                }
                JSONObject.NULL
            }
            "editResize" -> {
                val token=request.getString("token")
                check(books[token]?.snapshot?.book?.id==library.documentEdit?.queue?.session?.book)
                withContext(Dispatchers.Main) {documentInk?.prepareMenu()}
                val metadata=library.resizeDocumentEdit(request.getString("command"),request.getLong("height"))
                withContext(Dispatchers.Main) {
                    menuGeneration++;editorFrameReady=false
                    documentInk?.release();documentInk?.let(::removeView);documentInk=null;editingToken=null
                }
                JSONObject(metadata)
            }
            "editEnd" -> {
                checkNotNull(books[request.getString("token")])
                val edit=library.documentEdit ?: return JSONObject.NULL
                check(books[request.getString("token")]?.snapshot?.book?.id==edit.queue.session.book)
                val cancel=request.getBoolean("cancel")
                withContext(Dispatchers.Main) {
                    val state=edit.queue.state.value
                    check(if(state.terminalRequested) state.cancelled==cancel else documentInk?.end(cancel) ?: edit.queue.end(cancel)) {"Lift the pen first"}
                }
                val state=edit.queue.awaitSettled();check(state.terminalCommitted && state.failedCommand==null)
                JSONObject.NULL
            }
            "editRetry" -> {
                val edit=checkNotNull(library.documentEdit)
                check(books[request.getString("token")]?.snapshot?.book?.id==edit.queue.session.book)
                edit.queue.retry();JSONObject.NULL
            }
            "editFreeze" -> {
                val token=request.getString("token");val edit=checkNotNull(library.documentEdit)
                check(books[token]?.snapshot?.book?.id==edit.queue.session.book && edit.queue.state.value.terminalCommitted)
                withContext(Dispatchers.Main) {editorFrameReady=false;documentInk?.freezeForReadback()}
                JSONObject.NULL
            }
            "editDetach" -> {
                val token=request.getString("token");checkNotNull(books[token])
                val edit=library.documentEdit ?: return JSONObject.NULL
                check(books[token]?.snapshot?.book?.id==edit.queue.session.book && edit.queue.state.value.terminalCommitted)
                withContext(Dispatchers.Main) {documentInk?.release();documentInk?.let(::removeView);documentInk=null;editingToken=null;inkBackend?.attachHost(web)}
                library.acknowledgeDocumentEdit(edit);JSONObject.NULL
            }
            "browseAnnotations" -> {
                check(!editing)
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                JSONObject(library.browseAnnotations(book,request.optString("after"),request.optString("query"),
                    request.optString("kind","all"),request.optString("scope","all"),
                    tag=request.optString("tag"),starred=request.optBoolean("starred")).toString())
            }
            "exportDigest" -> {
                check(!editing)
                val lease=checkNotNull(books[request.getString("token")])
                val export=checkNotNull(exportDigest) {"Export is unavailable here"}
                withContext(Dispatchers.Main) {export(lease.snapshot.book.id,SharedBookPresentation.title(lease.snapshot))}
                JSONObject.NULL
            }
            "bookOutline" -> {
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                val array=request.getJSONArray("sections");require(array.length()<=2048)
                val sections=(0 until array.length()).map {i -> array.getJSONArray(i).let {it.getInt(0) to it.getString(1).take(200)}}
                library.outlineSink?.invoke(book,sections.filter {it.first>=0})
                JSONObject.NULL
            }
            "listTags" -> {
                checkNotNull(books[request.getString("token")])
                JSONArray().apply {library.tags().forEach {put(JSONObject().put("id",it.id).put("name",it.name))}}
            }
            "createTag" -> {
                check(!editing);checkNotNull(books[request.getString("token")])
                library.createTag(request.getString("command"),request.getString("name"))
            }
            "setAnnotationStar","setAnnotationTags" -> {
                check(!editing)
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                val annotation=request.getString("annotation")
                checkNotNull(library.annotationForBook(book,annotation)) {"Annotation unavailable"}
                val target=ReaderAnnotationBrowser.annotationTarget(annotation)
                if(request.getString("action")=="setAnnotationStar") library.setStarred(request.getString("command"),target,request.getBoolean("starred"))
                else {
                    val tags=request.getJSONArray("tags").let {array -> (0 until array.length()).map {array.getString(it)}.toSet()}
                    library.setTags(request.getString("command"),target,tags)
                }
                JSONObject.NULL
            }
            "transcription" -> {
                check(!editing)
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                val value=library.transcription(book,request.getString("annotation"))
                JSONObject().put("text",value.text).put("inputHash",value.inputHash).put("corrected",value.corrected)
                    .put("needsReview",value.needsReview).put("revision",value.correctionRevision)
            }
            "correctTranscription" -> {
                check(!editing)
                require(request.has("text"))
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                library.correctTranscription(request.getString("command"),book,request.getString("annotation"),
                    request.getString("inputHash"),request.getString("revision"),if(request.isNull("text")) null else request.getString("text"))
                JSONObject.NULL
            }
            "deleteAnnotation" -> {
                check(!editing)
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                library.deleteAnnotation(request.getString("command"),book,request.getString("annotation"))
                JSONObject.NULL
            }
            "annotations" -> {
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                val page=library.annotations(book,request.optString("after"),limit=8)
                val rows=JSONArray()
                for(id in page.ids) {
                    val projection=library.annotationForBook(book,id) ?: continue
                    rows.put(JSONObject(ReaderAnnotationPresentation.metadata(projection).toString()))
                }
                JSONObject().put("annotations",rows).put("next",page.next ?: JSONObject.NULL)
            }
            "inkSlice" -> {
                val book=checkNotNull(books[request.getString("token")]).snapshot.book.id
                val projection=checkNotNull(library.annotationForBook(book,request.getString("annotation")))
                val geometry=ReaderAnnotationPresentation.geometry(projection,request.getString("inputHash"),
                    request.getDouble("start"),request.getDouble("end"),request.getInt("pixels"))
                val bitmap=geometry.render(projection.strokes.map(ReaderInkCodec::decode))
                val output=ByteArrayOutputStream()
                try {check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output))}
                finally {bitmap.recycle()}
                check(output.size()<=4*1024*1024) {"Ink preview exceeds bridge budget"}
                JSONObject().put("width",geometry.width).put("height",geometry.height)
                    .put("image","data:image/png;base64,"+android.util.Base64.encodeToString(output.toByteArray(),android.util.Base64.NO_WRAP))
            }
            "import" -> {check(!editing);withContext(Dispatchers.Main) {if(!disposed) importBook()};JSONObject.NULL}
            "rendered" -> {val book=request.getString("book");withContext(Dispatchers.Main) {if(!disposed) rendered(book)};JSONObject.NULL}
            "refresh" -> {withContext(Dispatchers.Main) {scheduleRefresh()};JSONObject.NULL}
            else -> error("Unknown reader action")
        }
    }
    private fun title(book:com.aragonite.alexandria.core.reader.BookSnapshot):String = (book.displayTitle ?:
        runCatching {Json.parseToJsonElement(book.book.metadata.raw).jsonObject["title"]?.jsonPrimitive?.content}.getOrNull()
        ?: "Untitled Book").take(4096)
    private suspend fun afterEditorFrame(view:ReaderDocumentInkView,action:(ReaderDocumentInkView)->Unit) {
        val ready=CompletableDeferred<Unit>();val generation=++menuGeneration
        web.postVisualStateCallback(generation,object:WebView.VisualStateCallback() {
            override fun onComplete(requestId:Long) {web.postOnAnimation {
                try {
                    if(!disposed && documentInk===view && menuGeneration==generation) action(view)
                    ready.complete(Unit)
                } catch(e:Exception) {ready.completeExceptionally(e)}
            }}
        })
        ready.await()
    }
    private fun scheduleRefresh() {
        if(disposed || !resumed || documentInk!=null || libraryCovered) return
        val generation=++refreshGeneration
        documentRefresh.cancel()
        web.postVisualStateCallback(generation,object:WebView.VisualStateCallback() {
            override fun onComplete(requestId:Long) {
                // WebView readiness means the new content can participate in the next draw,
                // not that Android has submitted it. Keep both barriers, in that order.
                documentRefresh.request(web,{
                    !disposed && resumed && !libraryCovered && documentInk==null &&
                        generation==refreshGeneration && hasWindowFocus()
                },refresh)
            }
        })
    }
    fun imported() {if(!disposed) web.evaluateJavascript("window.forestReadImported?.()",null)}
    var libraryCovered=false
        private set
    fun coverLibrary(covered:Boolean) {
        libraryCovered=covered;refreshGeneration++;documentRefresh.cancel()
        if(covered) recoveryRefresh.cancel() else refreshRecovery()
    }
    fun libraryClosed() {coverLibrary(false);if(!disposed) web.evaluateJavascript("window.forestReadLibraryClosed?.()",null)}
    fun cancelReaderPrompt():Boolean {
        if(!readerPromptShowing || disposed)return false
        web.evaluateJavascript("window.forestReadCancelPrompt?.()",null)
        return true
    }
    /** [annotation]: open the book at that annotation (library search, annotation links). */
    suspend fun openFromLibrary(book:String,annotations:Boolean,annotation:String?=null):Boolean {
        if(disposed) return false
        check(!editing && libraryNavigation==null)
        val ready=CompletableDeferred<Boolean>();libraryNavigation=ready
        val prompt=CompletableDeferred<Unit>();libraryPrompt=prompt
        return try {
            web.evaluateJavascript("window.forestReadLibraryOpen?.(${JSONObject.quote(book)},$annotations,"+
                "${annotation?.let(JSONObject::quote) ?: "null"})",null)
            // Renderer startup is bounded; time spent entering a password is not.
            val result=withTimeout(60_000) {select<Boolean?> {
                ready.onAwait {it}
                prompt.onAwait {null}
            }}
            result ?: ready.await()
        } finally {libraryNavigation=null;libraryPrompt=null}
    }
    fun resume() {resumed=true;if(editorFrameReady) documentInk?.resume();refreshRecovery();if(!editing)web.evaluateJavascript("window.forestReadSettingsReturned?.()",null)}
    fun pause() {resumed=false;refreshGeneration++;documentRefresh.cancel();recoveryRefresh.cancel();documentInk?.pause()}
    override fun onWindowFocusChanged(hasWindowFocus:Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if(hasWindowFocus) {
            refreshRecovery()
            if(!rendererUnavailable) scheduleRefresh()
        } else {
            refreshGeneration++;documentRefresh.cancel();recoveryRefresh.cancel()
        }
    }
    private fun refreshRecovery() {
        if(rendererUnavailable) recoveryRefresh.request(this,{resumed && !libraryCovered && hasWindowFocus()},refresh)
    }
    private fun showRecovery() {
        setBackgroundColor(android.graphics.Color.WHITE)
        val panel=android.widget.LinearLayout(context).apply {
            orientation=android.widget.LinearLayout.VERTICAL
            val inset=resources.getDimensionPixelSize(R.dimen.library_surface_inset)
            setPadding(inset,inset,inset,inset);tag="readerRecovery"
        }
        panel.addView(android.widget.TextView(context).apply {
            setText(R.string.reader_renderer_stopped);EinkUiStyle.text(this,R.dimen.eink_ui_body_text,medium=true)
        })
        panel.addView(android.widget.TextView(context).apply {
            setText(R.string.reader_renderer_saved);EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
        })
        retryButton=android.widget.Button(context).apply {
            tag="readerRecoveryRetry";setText(R.string.reader_renderer_retry);LibrarySurfaceStyle.action(this)
            isEnabled=retryRenderer!=null
            setOnClickListener {isEnabled=false;retryRenderer?.invoke(this@ReaderHostView)}
        }.also {panel.addView(it)}
        addView(panel,LayoutParams(-1,-2));refreshRecovery()
    }
    fun retryRendererFailed() {retryButton?.isEnabled=true;refreshRecovery()}
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        documentInk?.let {if(w!=it.placement.viewportWidth || h!=it.placement.viewportHeight) {
            it.viewportChanged();web.evaluateJavascript("window.forestReadEditViewportChanged?.()",null)
        }}
    }
    /** Call on main; cleanup joins asynchronously, never closes the supplied database owner. */
    fun dispose():Job {
        documentRefresh.cancel()
        recoveryRefresh.cancel()
        cleanup?.let {return it}
        disposed=true;refreshGeneration++;documentInk?.release();documentInk?.let(::removeView);documentInk=null;editingToken=null
        libraryNavigation?.complete(false)
        messages.cancel()
        // Cancel immediately on main, so no queued continuation can reattach input or
        // address the dead browser while asynchronous lease cleanup is starting.
        scope.cancel()
        removeView(web)
        if(!rendererUnavailable) web.stopLoading()
        web.destroy()
        return CoroutineScope(Dispatchers.Default).launch {
            worker.cancelAndJoin();scope.cancel()
            // Try every lease even when deletion of one derived file fails. The owner
            // retains failed leases and retries its own cleanup before database shutdown.
            for(book in books.values) runCatching {library.release(book)}
            books.clear()
        }.also {cleanup=it}
    }
}
