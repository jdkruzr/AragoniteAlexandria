package com.aragonite.alexandria.app.notes

import android.content.Context
import android.widget.*
import com.aragonite.alexandria.core.format.SyncHistorySnapshot
import kotlinx.coroutines.*

/** Explicit reads only, with bounded aggregate results and no automatic polling or sync commands. */
internal class SyncHistoryView(context:Context,private val load:suspend ()->SyncHistorySnapshot,
    private val ready:()->Unit={}
):LinearLayout(context) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private var closed=false
    private var busy=false
    var initialContentReady=false;private set
    private val results=LinearLayout(context).apply {orientation=VERTICAL}
    private val status:TextView
    private val refresh:Button
    private fun label(parent:LinearLayout,id:Int,key:String?=null,vararg args:Any)=TextView(context).apply {
        text=if(args.isEmpty()) context.getString(id) else context.getString(id,*args)
        tag=key;EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setPadding(0,0,0,gap)
    }.also {parent.addView(it,LayoutParams(-1,-2))}
    private fun group(id:Int,key:String)=SettingsSection(context,id,key).also {results.addView(it)}.content
    init {
        orientation=VERTICAL;tag="syncHistory"
        refresh=Button(context).apply {
            setText(R.string.sync_history_refresh);tag="historyRefresh";LibrarySurfaceStyle.action(this)
            setOnClickListener {reload()}
        }.also {addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
        label(this,R.string.sync_history_description)
        status=label(this,R.string.settings_loading,"historyStatus")
        addView(results)
        reload()
    }
    private fun reload() {
        if(closed || busy) return
        busy=true;refresh.isEnabled=false
        scope.launch {
            try {
                val value=load()
                if(closed) return@launch
                bind(value);status.visibility=GONE
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {
                // Do not leave stale success-looking counts visible after a failed read.
                if(!closed) {results.removeAllViews();status.setText(R.string.sync_history_unavailable);status.visibility=VISIBLE}
            } finally {
                busy=false
                if(!closed) {
                    refresh.isEnabled=true
                    if(!initialContentReady) {initialContentReady=true;ready()}
                }
            }
        }
    }
    private fun bind(value:SyncHistorySnapshot) {
        results.removeAllViews()
        val queue=group(R.string.sync_history_queue,"historyQueue")
        label(queue,R.string.sync_history_empty,"historyPending").apply {
            if(value.pendingChanges>0) text=resources.getQuantityString(R.plurals.sync_history_pending,
                value.pendingChanges.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),value.pendingChanges)
        }
        label(queue,R.string.sync_history_counts,"historyCounts",value.writerChanges,value.readerChanges,value.otherChanges)
        label(queue,R.string.sync_history_queue_detail)
        val checks=group(R.string.sync_history_checks,"historyChecks")
        if(!value.identityMatches) label(checks,R.string.sync_history_identity_mismatch,"historyIdentityWarning")
        label(checks,if(value.transportActivated) R.string.sync_history_active else R.string.sync_history_inactive,"historyActivation")
        label(checks,R.string.sync_history_transport_detail)
        label(checks,if(value.initialPullComplete) R.string.sync_history_join_complete else R.string.sync_history_join_pending,"historyJoin")
        label(checks,when(value.replay) {
            SyncHistorySnapshot.ReplayMarker.NOT_PREPARED->R.string.sync_history_replay_none
            SyncHistorySnapshot.ReplayMarker.CURRENT->R.string.sync_history_replay_current
            SyncHistorySnapshot.ReplayMarker.OTHER->R.string.sync_history_replay_other
        },"historyReplay")
        label(checks,R.string.sync_history_replay_detail)
        label(checks,R.string.sync_history_repairs,"historyRepairs",value.pendingColumnRepairs)
        label(checks,R.string.sync_history_repairs_detail)
        val retained=group(R.string.sync_history_retained,"historyRetained")
        label(retained,R.string.sync_history_cursor,"historyCursor",value.cursor)
        label(retained,R.string.sync_history_sequence,null,value.nextSequence)
        label(retained,R.string.sync_history_rows,null,value.trackedRows)
        label(retained,R.string.sync_history_upgrades,null,value.preparedColumnUpgrades)
        when(value.archives) {
            SyncHistorySnapshot.LegacyArchives.NONE->label(retained,R.string.sync_history_archives_none,"historyArchive")
            SyncHistorySnapshot.LegacyArchives.INCOMPLETE->label(retained,R.string.sync_history_archives_incomplete,"historyArchive")
            SyncHistorySnapshot.LegacyArchives.PRESENT->label(retained,R.string.sync_history_archives_present,"historyArchive",requireNotNull(value.archivedChanges),requireNotNull(value.archivedRows))
        }
        label(retained,R.string.sync_history_archive_detail)
        label(results,R.string.sync_history_limit)
    }
    fun close() {closed=true;scope.cancel()}
}
