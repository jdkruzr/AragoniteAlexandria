package com.aragonite.alexandria.app.notes

import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a prepared export asks to be saved. [zipped] marks a multi-file archive. */
data class ExportTarget(val fileName: String, val mimeType: String, val zipped: Boolean)

/** What one export prepares: [write] renders the whole file privately and names its destination.
 * It runs off the main thread and must read a frozen snapshot, never live state. */
internal class ExportJob(val kind: Kind, val write: suspend (OutputStream) -> ExportTarget) {
    enum class Kind { NOTEBOOKS, DIGEST }
}

/** Notebooks as PDF/SVG; an empty or changed selection fails rather than exporting less. */
internal fun notebookExportJob(
    ids: Set<String>, format: ExportFormat,
    snapshots: suspend (Set<String>) -> List<ExportNotebookSnapshot>,
    render: (ExportFormat,List<ExportNotebookSnapshot>,OutputStream) -> Unit = NotebookExporter::write,
): ExportJob {
    val selection=ids.toSet()
    return ExportJob(ExportJob.Kind.NOTEBOOKS) {output ->
        val books=snapshots(selection)
        require(selection.isNotEmpty() && books.size==selection.size && books.all {it.pages.isNotEmpty()}) {"Selection changed"}
        render(format,books,output)
        NotebookExporter.target(format,books)
    }
}

/** One export per library owner. No Activity, URI grant, repository or second executor. */
internal class PreparedExportSession(private val directory: File) {
    data class Ticket(val id: String,val target: ExportTarget,val kind: ExportJob.Kind)
    sealed interface State {
        data object Idle: State
        data class Preparing(val id:String):State
        data class Ready(val ticket:Ticket):State
        data class Picking(val ticket:Ticket):State
        data class Writing(val ticket:Ticket):State
        data class Finished(val ticket:Ticket):State
        data class Failed(val id:String,val destinationMayBePartial:Boolean):State
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutable=MutableStateFlow<State>(State.Idle)
    val state=mutable.asStateFlow()
    private var prepared:File?=null
    private var closed=false

    @Synchronized fun start(job:ExportJob):Boolean {
        if(closed || mutable.value!=State.Idle) return false
        val id=UUID.randomUUID().toString()
        mutable.value=State.Preparing(id)
        scope.launch {
            var file:File?=null
            try {
                check(directory.isDirectory || directory.mkdirs())
                file=File.createTempFile("export-",".prepared",directory)
                val target=file.outputStream().buffered().use {job.write(it)}
                ensureActive()
                val ticket=Ticket(id,target,job.kind)
                synchronized(this@PreparedExportSession) {
                    check(!closed)
                    prepared=file;file=null;mutable.value=State.Ready(ticket)
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {synchronized(this@PreparedExportSession) {
                if(!closed) mutable.value=State.Failed(id,false)
            }} finally {file?.delete()}
        }
        return true
    }

    /** Claim before launching. A recreated host observes Picking and never opens a second picker. */
    @Synchronized fun claim(ticket:Ticket):Boolean {
        if(closed || mutable.value!=State.Ready(ticket)) return false
        mutable.value=State.Picking(ticket);return true
    }

    /** A null destination is cancellation. Unknown/stale/duplicate results never open a stream. */
    @Synchronized fun picked(id:String,output:(()->OutputStream)?):Boolean {
        val picking=mutable.value as? State.Picking ?: return false
        if(closed || picking.ticket.id!=id) return false
        val file=checkNotNull(prepared)
        mutable.value=State.Writing(picking.ticket)
        scope.launch {
            try {
                if(output!=null) output().use {sink ->file.inputStream().buffered().use {source ->
                    val buffer=ByteArray(64*1024)
                    while(true) {ensureActive();val count=source.read(buffer);if(count<0) break;sink.write(buffer,0,count)}
                    sink.flush()
                }}
                synchronized(this@PreparedExportSession) {
                    if(!closed) mutable.value=if(output==null) State.Idle else State.Finished(picking.ticket)
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {synchronized(this@PreparedExportSession) {
                if(!closed) mutable.value=State.Failed(id,output!=null)
            }} finally {
                file.delete()
                synchronized(this@PreparedExportSession) {if(prepared===file) prepared=null}
            }
        }
        return true
    }

    @Synchronized fun acknowledge(value:State):Boolean {
        if(mutable.value!=value || value !is State.Finished && value !is State.Failed) return false
        mutable.value=State.Idle;return true
    }

    suspend fun close() {
        synchronized(this) {closed=true}
        scope.coroutineContext.job.cancelAndJoin()
        withContext(Dispatchers.IO) {synchronized(this@PreparedExportSession) {
            prepared?.delete();prepared=null;mutable.value=State.Idle
        }}
    }
}
