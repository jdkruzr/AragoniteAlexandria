package com.aragonite.alexandria.app.notes

import android.content.Context
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.View
import android.widget.*
import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.*
import kotlinx.coroutines.*
import java.util.Date

/** Bounded, read-only polling while visible. The existing owner alone accepts explicit retry. */
internal class BookTransfersView(context:Context,
    private val load:suspend (String?)->BookTransferPage,
    private val retry:suspend (String)->Boolean,
    saved:Bundle?=null,private val canRetry:()->Boolean={true},private val ready:()->Unit={}
):LinearLayout(context) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private var after=saved?.getString("after")?.ifEmpty {null}
    private val previous=saved?.getStringArrayList("previous") ?: arrayListOf()
    private var next:String?=null
    private var busy=false
    private var closed=false
    private var first=true
    var initialContentReady=false;private set
    private val rows=LinearLayout(context).apply {orientation=VERTICAL}
    private val cards=linkedMapOf<String,Card>()
    private val status:TextView
    private val update:Button
    private val back:Button
    private val forward:Button
    private fun label(parent:LinearLayout,id:Int)=TextView(context).apply {
        setText(id);EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setPadding(0,0,0,gap)
    }.also {parent.addView(it)}
    private fun button(parent:LinearLayout,id:Int,key:String,action:()->Unit)=Button(context).apply {
        setText(id);tag=key;LibrarySurfaceStyle.action(this);setOnClickListener {action()}
    }.also {parent.addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    init {
        orientation=VERTICAL;tag="bookTransfers"
        label(this,R.string.book_transfers_policy)
        label(this,R.string.book_transfers_future)
        val navigation=LinearLayout(context).apply {orientation=HORIZONTAL;isBaselineAligned=false}.also {addView(it)}
        update=button(navigation,R.string.book_transfers_refresh,"transfersRefresh") {reload()}
        back=button(navigation,R.string.book_transfers_previous,"transfersPrevious") {
            if(!busy && previous.isNotEmpty()) {after=previous.removeAt(previous.lastIndex).ifEmpty {null};first=true;reload()}
        }
        forward=button(navigation,R.string.book_transfers_next,"transfersNext") {
            if(!busy && next!=null) {previous.add(after.orEmpty());after=next;first=true;reload()}
        }
        for(button in listOf(update,back,forward)) button.layoutParams=LayoutParams(0,-2,1f).apply {marginEnd=gap;bottomMargin=gap}
        status=label(this,R.string.settings_loading).apply {tag="transfersStatus"}
        label(this,R.string.book_transfers_retry_detail)
        addView(rows)
        reload()
        scope.launch {
            while(isActive) {delay(2000);if(isShown && hasWindowFocus()) reload(showBusy=false)}
        }
    }
    private fun controls() {update.isEnabled=!busy;back.isEnabled=!busy && previous.isNotEmpty();forward.isEnabled=!busy && next!=null;cards.values.forEach {it.retryButton.isEnabled=!busy && canRetry()}}
    private fun reload(showBusy:Boolean=true) {
        if(busy || closed) return
        busy=true;if(showBusy) controls()
        scope.launch {
            try {
                val page=load(after)
                if(closed) return@launch
                next=page.next
                val ids=page.books.map {it.book.book.id}
                if(ids!=cards.keys.toList()) {
                    rows.removeAllViews();cards.clear()
                    for(id in ids) Card(id).also {cards[id]=it;rows.addView(it.root)}
                }
                for(row in page.books) cards.getValue(row.book.book.id).bind(row,page.connected)
                status.visibility=if(page.books.isEmpty()) VISIBLE else GONE
                status.setText(R.string.book_transfers_empty)
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {status.visibility=VISIBLE;status.setText(R.string.book_transfers_unavailable)}
            finally {
                busy=false
                if(!closed) {controls();if(first) {first=false;initialContentReady=true;ready()}}
            }
        }
    }
    private inner class Card(val id:String) {
        private var last:Pair<BookTransferSnapshot,Boolean>?=null
        val root=LinearLayout(context).apply {
            orientation=VERTICAL;tag="transfer:${this@Card.id}";background=LibrarySurfaceStyle.surface(context)
            setPadding(gap,gap,gap,gap);layoutParams=LayoutParams(-1,-2).apply {bottomMargin=gap}
        }
        private val title=label(root,R.string.book_transfers_title).apply {EinkUiStyle.text(this,R.dimen.eink_ui_label_text,medium=true)}
        private val size=label(root,R.string.book_transfers_size)
        private val local=label(root,R.string.book_transfers_missing).apply {tag="transferLocal:${this@Card.id}"}
        private val phase=label(root,R.string.book_transfers_unobserved)
        private val progress=label(root,R.string.book_transfers_progress)
        private val server=label(root,R.string.book_transfers_server_unknown)
        private val failure=label(root,R.string.book_transfers_failure)
        val retryButton=button(root,R.string.book_transfers_retry,"transferRetry:$id") {
            if(!busy) {
                busy=true;controls()
                scope.launch {
                    try {
                        val accepted=retry(id)
                        if(!closed) Toast.makeText(context,if(accepted) R.string.book_transfers_retry_sent else R.string.book_transfers_retry_refused,Toast.LENGTH_LONG).show()
                    } catch(e:CancellationException) {throw e}
                    catch(_:Exception) {if(!closed) Toast.makeText(context,R.string.book_transfers_retry_refused,Toast.LENGTH_LONG).show()}
                    finally {busy=false;if(!closed) {controls();reload()}}
                }
            }
        }
        fun bind(row:BookTransferSnapshot,connected:Boolean) {
            if(last==(row to connected)) return
            last=row to connected
            val name=SharedBookPresentation.title(row.book)
            title.text=if(row.book.deleted) context.getString(R.string.book_transfers_trashed,name) else name
            val total=Formatter.formatFileSize(context,row.book.book.byteLength)
            size.text=context.getString(R.string.book_transfers_size,total)
            local.setText(if(row.book.contentReady) R.string.book_transfers_local else R.string.book_transfers_missing)
            val job=row.transfer
            phase.text=if(job==null) context.getString(if(connected) R.string.book_transfers_unobserved else R.string.book_transfers_unconnected)
                else context.getString(R.string.book_transfers_phase,context.getString(if(job.direction==TransferDirection.UPLOAD) R.string.book_transfers_upload else R.string.book_transfers_download),context.getString(phaseText(job.phase)))
            progress.visibility=if(job!=null) VISIBLE else GONE
            if(job!=null) progress.text=context.getString(R.string.book_transfers_progress,Formatter.formatFileSize(context,job.verifiedBytes),total)
            server.text=if(job?.serverReady==true && job.checkedAt!=null) {
                val date=Date(job.checkedAt!!)
                context.getString(R.string.book_transfers_server,DateFormat.getDateFormat(context).format(date)+" "+DateFormat.getTimeFormat(context).format(date))
            } else context.getString(R.string.book_transfers_server_unknown)
            failure.visibility=if(job?.error!=null || job?.phase==TransferPhase.FAILED) VISIBLE else GONE
            retryButton.visibility=if(job?.phase in setOf(TransferPhase.WAITING,TransferPhase.FAILED)) VISIBLE else GONE
        }
    }
    fun snapshot()=Bundle().apply {putString("after",after);putStringArrayList("previous",ArrayList(previous))}
    fun close() {closed=true;scope.cancel()}
    companion object {
        fun phaseText(phase:TransferPhase)=when(phase) {
            TransferPhase.QUEUED->R.string.book_transfers_queued;TransferPhase.TRANSFERRING->R.string.book_transfers_transferring
            TransferPhase.VERIFYING->R.string.book_transfers_verifying;TransferPhase.WAITING->R.string.book_transfers_waiting
            TransferPhase.READY->R.string.book_transfers_ready;TransferPhase.FAILED->R.string.book_transfers_failed
        }
    }
}
