package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.isAssetDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.File
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

internal data class ReaderLibraryPage(val books:List<BookSnapshot>,val next:String?)
internal data class ReaderIdPage(val ids:List<String>,val next:String?)
internal data class BookSearchSource(val id:String,val title:String,val createdAt:Long,val pdf:Boolean)
/** [subkind]: highlight, note or sticky. [texts]: correction, else machine alternatives, best first. */
internal data class AnnotationSearchSource(val id:String,val bookId:String,val bookTitle:String,val orderKey:String,
    val section:Int,val pageTarget:Boolean,val subkind:String,val quote:String,val texts:List<String>,val createdAt:Long)
internal data class BookStorageSummary(val total:Int,val offline:Int,val bytes:Long)
/** A session is bound to this database owner, not merely a browser-supplied identifier. */
internal class ReaderAnnotationSession internal constructor(
    internal val owner:ReaderLibraryAccess,val id:String,val annotation:String,val book:String,
)

internal data class ReaderDocumentEdit(val queue:ReaderEditQueue,@Volatile var metadata:String,@Volatile var canvasY:Double)

internal data class ReaderEditorTools(val pen:String="FOUNTAIN",val width:Int=35,val erasing:Boolean=false,
    val taperStart:Int=0,val taperEnd:Int=0) {
    val taper get()=com.aragonite.alexandria.core.ink.FountainTaper.fromSettings(taperStart,taperEnd)
}

/** Disposable renderer input, never a new source of library truth. Release after closing
 * the renderer; a second lease allows navigation to prepare without deleting the old frame.
 */
internal class PreparedReaderBook internal constructor(
    val snapshot:BookSnapshot,val file:File,val preferences:VersionedJson?,
)

/** UI-facing operations on the EXISTING owner. No database/adapter creation, enrollment,
 * network configuration, whole-book buffers, or whole-annotation snapshot replacement.
 * The owner joins requests and removes its render leases before closing SQLite.
 */
internal class ReaderLibraryAccess(
    private val storage:suspend ()->ReaderStorage,
    private val cacheDirectory:File,
    private val readTools:suspend ()->ReaderEditorTools?={null},
    private val saveTools:suspend (ReaderEditorTools)->Unit={},
) {
    private val lifetime=SupervisorJob()
    private val scope=CoroutineScope(lifetime+Dispatchers.Default)
    private val cacheGate=Mutex()
    private val coverGate=Mutex()
    private val editGate=Mutex()
    @Volatile private var editor:ReaderEditQueue?=null
    @Volatile var documentEdit:ReaderDocumentEdit?=null
        private set
    @Volatile var editorTools=ReaderEditorTools()
    suspend fun loadEditorTools() {if(documentEdit==null)readTools()?.let {editorTools=it}}
    suspend fun saveEditorTools(tools:ReaderEditorTools) {saveTools(tools);editorTools=tools;editorWidths[tools.pen]=tools.width}
    /** Per-brush UI choices survive editor/View changes within this library owner. */
    val editorWidths=java.util.concurrent.ConcurrentHashMap<String,Int>()
    val libraryUi=SharedLibraryState()

    suspend fun resizeDocumentEdit(command:String,height:Long):String = request {s -> editGate.withLock {
        require(command.matches(Regex("[a-zA-Z0-9-]{1,80}")) && height in 200..60000)
        val edit=checkNotNull(documentEdit)
        val state=edit.queue.awaitSettled()
        check(state.settled && !state.terminalRequested) {"Save pending ink before resizing"}
        // Input is suspended by the host before entering this owner operation. Joining the
        // queue orders the height after all accepted strokes/erase claims; the stable receipt
        // makes a lost resize reply retryable without another contribution.
        s.edits.setProperty("document-height-$command",edit.queue.session.id,AnnotationProperty.HEIGHT,
            VersionedJson("""{"version":1,"height":$height}"""))
        val projection=checkNotNull(s.projections.read(edit.queue.session.annotation))
        val updated=ReaderAnnotationPresentation.metadata(projection)
        val frozen=Json.parseToJsonElement(edit.metadata).jsonObject.toMutableMap()
        for(key in listOf("height","inputHash")) frozen[key]=updated.getValue(key)
        JsonObject(frozen).toString().also {edit.metadata=it;edit.canvasY=0.0}
    }}
    private val leases=mutableSetOf<PreparedReaderBook>()
    @Volatile var cacheCleanupFailures:Int=0
        private set
    @Volatile private var closing=false
    @Volatile private var recognition:ReaderRecognitionWorker?=null
    @Synchronized fun enableRecognition(factory:()->ReaderRecognitionEngine):ReaderRecognitionWorker {
        check(!closing)
        return recognition ?: ReaderRecognitionWorker(storage,factory(),{documentEdit!=null}).also {recognition=it}
    }
    fun resumeRecognition() {recognition?.resume()}
    fun pauseRecognition() {recognition?.pause()}
    fun recognitionChanged() {recognition?.changed()}
    fun endpointRecognitionPublished() {recognition?.externallyPublished()}
    fun recognitionStatus()=recognition?.status
    fun retryRecognition() {recognition?.retry()}
    fun replaceRecognitions() {recognition?.replaceRecognitions()}
    fun cancelRequestedRecognition() {recognition?.cancelRequestedRecognition()}

    private suspend fun <T> request(block:suspend (ReaderStorage)->T):T {
        if(closing) throw CancellationException("Reader library owner is closing")
        val task=scope.async {block(storage())}
        return try {task.await()} finally {withContext(NonCancellable) {task.cancelAndJoin()}}
    }
    suspend fun list(after:String?=null,limit:Int=32,includeDeleted:Boolean=false):ReaderLibraryPage = request {s ->
        require(limit in 1..64)
        val books=s.books.list(after,limit+1,includeDeleted)
        ReaderLibraryPage(books.take(limit),if(books.size>limit) books[limit-1].book.id else null)
    }
    suspend fun importBook(command:String,source:()->InputStream,displayName:String?=null,
        progress:suspend (ReaderImportProgress)->Unit={}):BookSnapshot = request {s ->
        val book=s.imports.importBook(command,cacheDirectory,source,progress=progress)
        if(book.mediaType=="application/pdf")displayName?.substringAfterLast('/')?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.trim()?.take(4096)?.takeIf {it.isNotBlank()}?.let {
            s.books.suggestTitle("pdf-title-$command",book.id,it)
        }
        checkNotNull(s.books.open(book.id)) // Publication and sync wake already committed together.
    }
    suspend fun imports(after:String="",limit:Int=32):List<ReaderImportStatus> = request {it.imports.list(after,limit)}
    suspend fun bookAvailable(id:String):Boolean = request {it.books.open(id)?.let {book->!book.deleted && book.contentReady}==true}
    suspend fun storageSummary():BookStorageSummary = request {s ->
        var after:String?=null;var total=0;var offline=0;var bytes=0L
        do {val page=s.books.list(after,64,true)
            for(book in page) {total++;if(book.contentReady) {offline++;bytes+=book.book.byteLength}}
            after=page.lastOrNull()?.book?.id
            currentCoroutineContext().ensureActive()
        } while(page.size==64)
        BookStorageSummary(total,offline,bytes)
    }
    suspend fun trash(after:String="",limit:Int=32)=request {it.state.trash(after,limit)}
    suspend fun restoreTrash(item:ReaderTrashItem)=request {s ->
        s.state.restoreTrash(java.util.UUID.randomUUID().toString(),item)
    }
    /** Independent of the two active-renderer leases; one streamed cover source at a time. */
    suspend fun coverBytes(book:String):ByteArray? = request {s -> coverGate.withLock {
        require(isAssetDigest(book))
        val snapshot=checkNotNull(s.books.open(book))
        check(snapshot.contentReady) {"Cover source is not available locally"}
        withContext(Dispatchers.IO) {
            val file=File.createTempFile("forestread-cover-", ".source", cacheDirectory)
            try {
                val digest=MessageDigest.getInstance("SHA-256")
                DigestOutputStream(file.outputStream(),digest).use {s.books.streamOriginal(book,it)}
                check(file.length()==snapshot.book.byteLength && digest.digest().joinToString("") {"%02x".format(it)}==book)
                currentCoroutineContext().ensureActive()
                ReaderCoverExtractor.extract(file,snapshot.book.mediaType)
            } finally {file.delete()}
        }
    }}
    suspend fun abortImport(command:String) = request {it.imports.abort(command)}
    suspend fun rename(command:String,book:String,title:String) = request {it.books.rename(command,book,title)}
    suspend fun setBooksDeleted(command:String,books:Set<String>,deleted:Boolean)=request {it.state.setBooksDeleted(command,books,deleted)}
    suspend fun setDeleted(command:String,book:String,deleted:Boolean) = request {s ->
        requireNotNull(s.books.open(book)) {"Book not found"}
        s.setDeleted(command,LifecycleTarget.BOOK,book,deleted)
    }
    /** Only call from the explicit Apply action; a draft settings form stays in the UI. */
    suspend fun applyPreferences(book:String?,value:VersionedJson) = request {s ->
        if(book!=null) requireNotNull(s.books.open(book)) {"Book not found"}
        s.state.setPreferences(book,value)
    }
    suspend fun preferences(book:String?):VersionedJson? = request {s ->
        s.state.effectivePreferences(book)
    }
    suspend fun savePosition(command:String,book:String,locator:VersionedJson) = request {it.state.savePosition(command,book,locator)}
    suspend fun resumePosition(book:String) = request {it.state.resumePosition(book)}
    suspend fun resumePositionSource(book:String) = request {it.state.resumePositionSource(book)}

    suspend fun annotations(book:String,after:String="",limit:Int=32):ReaderIdPage = request {s ->
        require(limit in 1..64)
        page(s.projections.list(book,after,limit+1),limit)
    }
    suspend fun annotation(id:String):AnnotationProjection? = request {it.projections.read(id)}
    suspend fun transcription(book:String,annotation:String):ReaderTranscription=request {s ->
        check(s.books.open(book)?.deleted==false && s.projections.book(annotation)==book)
        s.transcriptions.read(annotation)
    }
    suspend fun correctTranscription(command:String,book:String,annotation:String,hash:String,revision:String,text:String?)=request {s ->
        check(documentEdit==null && s.books.open(book)?.deleted==false && s.projections.book(annotation)==book)
        s.transcriptions.save(command,annotation,hash,revision,text)
    }
    suspend fun deleteAnnotation(command:String,book:String,annotation:String)=request {s -> editGate.withLock {
        check(documentEdit==null && s.books.open(book)?.deleted==false && s.projections.book(annotation)==book)
        s.setDeleted(command,LifecycleTarget.ANNOTATION,annotation,true)
    }}
    suspend fun browseAnnotations(book:String,after:String="",query:String="",kind:String="all",scope:String="all",limit:Int=8,
        tag:String="",starred:Boolean=false):JsonObject =
        request {ReaderAnnotationBrowser.page(it,book,after,query,kind,scope,limit,tag,starred)}
    // Synced tags and stars on annotations, notebook pages, notebooks and books (C2c).
    suspend fun tags():List<ReaderCollections.Tag> = request {it.collections.listTags()}
    suspend fun createTag(command:String,name:String):String = request {it.collections.createTag(command,name)}
    suspend fun renameTag(command:String,tag:String,name:String) = request {it.collections.renameTag(command,tag,name)}
    suspend fun deleteTag(command:String,tag:String) = request {it.collections.deleteTag(command,tag)}
    suspend fun setStarred(command:String,target:ReaderCollections.Target,starred:Boolean) =
        request {it.collections.setStarred(command,target,starred)}
    suspend fun setTags(command:String,target:ReaderCollections.Target,tags:Set<String>) =
        request {it.collections.setTags(command,target,tags)}
    suspend fun memberships(targets:List<ReaderCollections.Target>):Map<ReaderCollections.Target,ReaderCollections.Membership> =
        request {it.collections.membershipsFor(targets)}
    suspend fun membershipTarget(reference:String):ReaderCollections.Target? = request {it.collections.targetOfMembership(reference)}

    /** Receives chapter starts from an open book (set by the owner once its search index exists). */
    @Volatile var outlineSink:(suspend (String,List<Pair<Int,String>>)->Unit)?=null

    /** Handwriting preview for the Annotations view: width-fit at [pixels], at most [maxHeight] tall.
     * [complete] is false when the note continues below the cap. Null for highlights and gone notes. */
    suspend fun annotationPreview(id:String,pixels:Int,maxHeight:Int):Pair<android.graphics.Bitmap,Boolean>? {
        val projection=request {it.projections.read(id)}?.takeIf {
            it.status==ProjectionStatus.READY && it.visible && it.strokes.isNotEmpty() && (it.effectiveHeight ?: 0)>0
        } ?: return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val height=checkNotNull(projection.effectiveHeight).toDouble()
            val visible=minOf(height,maxHeight.toDouble()*projection.canvasWidth/pixels)
            val geometry=ReaderAnnotationPresentation.geometry(projection,checkNotNull(projection.inputHash),0.0,visible,pixels)
            geometry.render(projection.strokes.map(ReaderInkCodec::decode)) to (visible>=height)
        }
    }

    // Search index sources (C2c). Absent from a result = not live: the indexer drops that doc.
    suspend fun bookSearchSources(ids:Collection<String>):List<BookSearchSource> = request {s ->
        ids.mapNotNull {id -> s.books.open(id)?.takeIf {!it.deleted}?.let {book ->
            BookSearchSource(id,SharedBookPresentation.title(book),s.record("reader_book",id)?.version?.opTs ?: 0L,
                book.book.mediaType=="application/pdf")
        }}
    }
    suspend fun annotationIdsForBook(book:String):List<String> = request {s ->
        val ids=mutableListOf<String>();var after=""
        do {val page=s.projections.list(book,after,64);ids+=page;after=page.lastOrNull() ?: ""} while(page.size==64 && ids.size<65536)
        ids
    }
    suspend fun annotationSearchSources(ids:Collection<String>):List<AnnotationSearchSource> = request {s ->
        val titles=mutableMapOf<String,BookSnapshot?>()
        ids.mapNotNull {id -> try {
            val bookId=s.projections.book(id) ?: return@mapNotNull null
            val book=titles.getOrPut(bookId) {s.books.open(bookId)}?.takeIf {!it.deleted} ?: return@mapNotNull null
            val a=s.projections.read(id)?.takeIf {it.status==ProjectionStatus.READY && it.visible} ?: return@mapNotNull null
            val anchor=ReaderAnnotationPresentation.metadata(a).getValue("anchor").jsonObject
            val sticky=anchor["presentation"]?.jsonPrimitive?.contentOrNull=="sticky"
            val texts=runCatching {ReaderAnnotationBrowser.texts(s,id,a).first}.getOrDefault(emptyList()).filter {it.isNotBlank()}
            AnnotationSearchSource(id,bookId,SharedBookPresentation.title(book),ReaderReadingOrder.cursor(id,anchor.toString()),
                anchor["section"]?.jsonPrimitive?.intOrNull ?: 0,
                // PDF sections are pages, whatever the anchor's target type.
                book.book.mediaType=="application/pdf" || (anchor["target"] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull=="page",
                if(sticky) "sticky" else if(checkNotNull(a.effectiveHeight)>0) "note" else "highlight",
                anchor["quote"]?.jsonPrimitive?.contentOrNull.orEmpty(),texts,
                s.record("reader_annotation",id)?.version?.opTs ?: 0L)
        } catch(e:kotlinx.coroutines.CancellationException) {throw e} catch(_:Exception) {null}}
    }
    suspend fun collectionTargets(collection:String,after:String="",limit:Int=64):ReaderCollections.TargetPage =
        request {it.collections.targets(collection,after,limit)}
    /** Book-scoped read for a renderer lease. A foreign annotation ID grants no access. */
    suspend fun annotationForBook(book:String,id:String):AnnotationProjection? = request {s ->
        check(s.books.open(book)?.deleted==false) {"Book unavailable"}
        require(s.projections.book(id)==book) {"Annotation belongs to another book"}
        s.projections.read(id)
    }
    suspend fun openAnnotationSessions(annotation:String,after:String="",limit:Int=32):ReaderIdPage = request {s ->
        require(limit in 1..64)
        page(s.edits.openSessions(annotation,after,limit+1),limit)
    }
    private fun page(ids:List<String>,limit:Int)=ReaderIdPage(ids.take(limit),if(ids.size>limit) ids[limit-1] else null)
    private suspend fun boundSession(s:ReaderStorage,id:String):ReaderAnnotationSession {
        val row=requireNotNull(s.edits.resumeSession(id)) {"Session not found"}
        val annotation=row.columns.getValue("annotation_id") as String
        return ReaderAnnotationSession(this,id,annotation,requireNotNull(s.projections.book(annotation)))
    }
    suspend fun resumeAnnotation(id:String):ReaderAnnotationSession = request {s ->
        val row=requireNotNull(s.edits.resumeSession(id)) {"Session not found"}
        check(row.columns["state"]=="open") {"Session is terminal"}
        boundSession(s,id)
    }
    suspend fun annotationSessionState(id:String):SessionState? = request {s ->
        s.edits.resumeSession(id)?.columns?.get("state")?.let {value -> SessionState.entries.single {it.wire==value}}
    }
    suspend fun createAnnotation(command:String,annotation:String,book:String,session:String,
        anchor:VersionedJson,width:Long,height:Long):ReaderAnnotationSession = request {s ->
        check(s.books.open(book)?.deleted==false) {"Book unavailable"}
        s.edits.createAnnotation(command,annotation,book,session,anchor,width,height)
        boundSession(s,session)
    }
    suspend fun beginAnnotation(command:String,annotation:String,session:String):ReaderAnnotationSession = request {s ->
        check(s.projections.read(annotation)?.visible==true) {"Annotation unavailable"}
        s.edits.beginSession(command,session,annotation);boundSession(s,session)
    }
    private fun owned(session:ReaderAnnotationSession) {require(session.owner===this) {"Session belongs to another library owner"}}
    suspend fun appendAnnotationStroke(command:String,session:ReaderAnnotationSession,stroke:InkRecord):String? {
        owned(session)
        // Freeze caller-owned buffers before the owner request's first suspension.
        val ink=stroke.copy(points=stroke.points.copyOf(),dynamics=stroke.dynamics?.copyOf())
        return request {it.edits.appendStroke(command,session.id,ink)}
    }
    suspend fun eraseAnnotationStroke(command:String,session:ReaderAnnotationSession,stroke:String,active:Boolean) = request {s ->
        owned(session);s.edits.erase(command,session.id,stroke,active)
    }
    suspend fun setAnnotationProperty(command:String,session:ReaderAnnotationSession,property:AnnotationProperty,value:VersionedJson) = request {s ->
        owned(session);s.edits.setProperty(command,session.id,property,value)
    }
    suspend fun finishAnnotation(command:String,session:ReaderAnnotationSession) = request {s ->owned(session);s.edits.finish(command,session.id)}
    suspend fun cancelAnnotation(command:String,session:ReaderAnnotationSession) = request {s ->owned(session);s.edits.cancel(command,session.id)}

    fun existingEditQueue(session:String):ReaderEditQueue? = editor?.takeIf {it.session.id==session && !it.state.value.sealed}
    suspend fun adjustHighlight(book:String,annotation:String,command:String,expected:VersionedJson,hash:String,anchor:VersionedJson):String = request {s -> editGate.withLock {
        require(command.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        check(documentEdit==null && editor?.state?.value?.settled!=false) {"Finish writing before adjusting a highlight"}
        s.edits.reattachAnchor("anchor-$command",annotation,book,"anchor-session-$command",expected,hash,anchor)
        ReaderAnnotationPresentation.metadata(checkNotNull(s.projections.read(annotation))).toString()
    }}
    /** Stable selection intent, retried with the same command and arguments. A new box uses
     * its creation session so Cancel masks the box; a saved highlight gets a fresh session
     * whose height contribution can be cancelled without removing the highlight. */
    suspend fun commitSelection(book:String,command:String,anchor:VersionedJson,height:Long,
        existing:String?=null,hash:String?=null):String = request {s -> editGate.withLock {
        require(command.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        require(height in 0..10_000_000 && (existing!=null || height<=60000))
        val json=Json.parseToJsonElement(anchor.raw).jsonObject
        val sticky=ReaderAnchors.sticky(json)
        require(ReaderAnchors.supported(json) && (!sticky || height>0 && existing==null))
        val start=json["start"]?.jsonPrimitive?.longOrNull ?: -1
        require(start>=0 && (json["end"]?.jsonPrimitive?.longOrNull ?: -1)>=start && (sticky || json.getValue("end").jsonPrimitive.long>start))
        require((json["section"]?.jsonPrimitive?.longOrNull ?: -1)>=0)
        for(key in listOf("quote","prefix","suffix")) require(json[key]?.jsonPrimitive?.isString==true)
        require((sticky || json.getValue("quote").jsonPrimitive.content.isNotEmpty()) && anchor.raw.length<=16000)
        check(s.books.open(book)?.deleted==false) {"Book unavailable"}
        val annotation=existing ?: "selection-$command"
        val session="selection-session-$command"
        documentEdit?.let {check(it.queue.session.id==session) {"Finish the active document edit first"}}
        check(editor?.state?.value?.settled!=false || documentEdit?.queue===editor) {"Previous editor still has unsaved work"}
        if(existing==null) {
            s.edits.createAnnotation("selection-create-$command",annotation,book,session,anchor,10000,height)
        } else {
            require(height>0 && s.projections.book(annotation)==book)
            val oldSession=s.edits.resumeSession(session)
            if(oldSession==null) {
                val projection=checkNotNull(s.projections.read(annotation))
                check(projection.visible && projection.status==ProjectionStatus.READY && projection.inputHash==hash && projection.effectiveHeight==0L) {"Highlight changed; reopen it"}
            }
            s.edits.beginSession("selection-begin-$command",session,annotation)
            s.edits.setProperty("selection-height-$command",session,AnnotationProperty.HEIGHT,VersionedJson("""{"version":1,"height":$height}"""))
        }
        if(height==0L) s.edits.finish("selection-finish-$command",session)
        documentEdit?.let {return@withLock it.metadata}
        val projection=checkNotNull(s.projections.read(annotation))
        check(projection.visible && projection.status==ProjectionStatus.READY)
        val metadata=ReaderAnnotationPresentation.metadata(projection).toString()
        if(height>0) documentEdit=ReaderDocumentEdit(createQueue(s,boundSession(s,session)),metadata,0.0)
        metadata
    }}
    /** One native editor per owner. Reattach to pending/error work instead of loading over it. */
    suspend fun editQueue(session:ReaderAnnotationSession):ReaderEditQueue = request {s ->
        owned(session)
        editGate.withLock {createQueue(s,session)}
    }
    /** An explicit document tap starts a NEW contribution session. It never silently adopts
     * an older unfinished session (whose Cancel could mask earlier handwriting).
     * Only the owner-retained document attachment is resumed across View recreation.
     */
    suspend fun beginDocumentEdit(book:String,annotation:String,hash:String,command:String,start:Double):ReaderDocumentEdit = request {s ->
        editGate.withLock {
            documentEdit?.let {
                check(it.queue.session.book==book && it.queue.session.annotation==annotation) {"Finish the active document edit first"}
                return@withLock it
            }
            check(s.books.open(book)?.deleted==false && s.projections.book(annotation)==book)
            val projection=checkNotNull(s.projections.read(annotation))
            check(projection.visible && projection.status==ProjectionStatus.READY && projection.inputHash==hash)
            require(start.isFinite() && start>=0 && start<checkNotNull(projection.effectiveHeight))
            check(editor?.state?.value?.settled!=false) {"Previous editor still has unsaved work"}
            val metadata=ReaderAnnotationPresentation.metadata(projection).toString()
            val session="document-$command"
            s.edits.beginSession(command,session,annotation)
            ReaderDocumentEdit(createQueue(s,boundSession(s,session)),metadata,start).also {documentEdit=it}
        }
    }
    fun acknowledgeDocumentEdit(edit:ReaderDocumentEdit) {
        check(edit.queue.state.value.terminalCommitted)
        if(documentEdit===edit) documentEdit=null
    }
    private suspend fun createQueue(s:ReaderStorage,session:ReaderAnnotationSession):ReaderEditQueue {
            editor?.let {old ->
                if(old.session.id==session.id && !old.state.value.sealed) return old
                check(old.state.value.settled) {"Previous editor still has unsaved work"}
                old.close()
            }
            check(s.edits.resumeSession(session.id)?.columns?.get("state")=="open") {"Session is terminal"}
            val projection=checkNotNull(s.projections.read(session.annotation))
            check(projection.status==ProjectionStatus.READY && projection.visible) {"Annotation is not ready for editing"}
            return ReaderEditQueue(session,projection.strokes.map(ReaderInkCodec::decode),{command,edit ->
                // Captured owner storage remains alive until queue.close drains this stream.
                // No fresh public NotebookStore request is needed during owner shutdown.
                when(edit) {
                    is ReaderQueuedEdit.Append -> s.edits.appendStroke(command,session.id,ReaderInkCodec.encode(edit.stroke))
                    is ReaderQueuedEdit.Erase -> edit.ids.forEachIndexed {index,id -> s.edits.erase("$command-$index",session.id,id,edit.active)}
                    is ReaderQueuedEdit.Property -> s.edits.setProperty(command,session.id,edit.property,edit.value)
                    is ReaderQueuedEdit.End -> if(edit.cancel) s.edits.cancel(command,session.id) else s.edits.finish(command,session.id)
                }
            }).also {editor=it}
    }

    /** Stream off-main and verify the complete cache copy before exposing it.
     * Metadata-only or deleted books never fall back to a lab/file copy.
     */
    suspend fun prepareBook(book:String):PreparedReaderBook {
        require(isAssetDigest(book))
        val created=AtomicReference<PreparedReaderBook?>()
        try {return request {s ->cacheGate.withLock {
            check(leases.size<2) {"Close an existing reader document first"}
            val snapshot=requireNotNull(s.books.open(book)) {"Book not found"}
            check(!snapshot.deleted) {"Book is in trash"}
            check(snapshot.contentReady) {"Book content is not available locally yet"}
            val preferences=s.state.effectivePreferences(book)
            withContext(Dispatchers.IO) {
                val extension=when(snapshot.book.mediaType) {
                    "application/epub+zip" -> ".epub"
                    "application/x-mobipocket-ebook" -> ".mobi"
                    "application/pdf" -> ".pdf"
                    else -> error("Unsupported reader format")
                }
                val file=File.createTempFile("forestread-open-",extension,cacheDirectory)
                try {
                    val digest=MessageDigest.getInstance("SHA-256")
                    DigestOutputStream(file.outputStream(),digest).use {s.books.streamOriginal(book,it)}
                    check(file.length()==snapshot.book.byteLength && digest.digest().joinToString("") {"%02x".format(it)}==book) {
                        "Prepared book failed verification"
                    }
                    // A sync receipt or another UI action may have changed visibility/title
                    // during a long export. Recheck before publishing the renderer lease.
                    val latest=requireNotNull(s.books.open(book)) {"Book not found"}
                    check(!latest.deleted && latest.contentReady) {"Book is no longer available"}
                    currentCoroutineContext().ensureActive()
                    PreparedReaderBook(latest,file,preferences).also {leases+=it;created.set(it)}
                } catch(e:Throwable) {file.delete();throw e}
            }
        }}} catch(e:Throwable) {created.get()?.let {release(it)};throw e}
    }
    /** Safe after owner closure or repeated calls. Only this owner's exact lease is removable. */
    suspend fun release(book:PreparedReaderBook) = withContext(NonCancellable+Dispatchers.IO) {
        cacheGate.withLock {
            if(book in leases) {
                check(!book.file.exists() || book.file.delete()) {"Could not remove reader cache"}
                leases-=book
            }
        }
    }
    suspend fun close() {
        val worker=synchronized(this) {closing=true;recognition}
        worker?.close();lifetime.cancelAndJoin()
        editGate.withLock {editor?.close()}
        withContext(NonCancellable+Dispatchers.IO) {
            cacheGate.withLock {
                // Derived cache cleanup must not strand the authoritative SQLite owner.
                for(book in leases) if(!runCatching {!book.file.exists() || book.file.delete()}.getOrDefault(false)) cacheCleanupFailures++
                leases.clear()
            }
        }
    }
}
