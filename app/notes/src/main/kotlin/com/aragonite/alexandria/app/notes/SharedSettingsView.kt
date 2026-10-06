package com.aragonite.alexandria.app.notes

import kotlinx.coroutines.flow.combine
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.*
import kotlinx.coroutines.*

/** OG Settings' opaque header/scrolling-page pattern, with same-owner service capabilities. */
internal class SharedSettingsView(context:Context,private val store:NotebookStore,private val books:ReaderLibraryAccess,
    private val onClose:()->Unit,private val onRecovery:(()->Unit)?,saved:Bundle?=null,
    private val onSectionReady:()->Unit={},private val backups:SharedBackupController?=null,
    private val onBackupDocument:((Boolean)->Unit)?=null,
    private val restoreSync:com.aragonite.alexandria.app.notes.recovery.RestoreSyncFlow?=null):LinearLayout(context) {
    enum class Section(val title:Int) {
        HOME(R.string.settings_title),DEFAULTS(R.string.settings_notebook_defaults),SYNC(R.string.sync_setup_page_title),RECOGNITION(R.string.recognition_settings_title),
        LANGUAGES(R.string.handwriting_language_title),TRANSFERS(R.string.book_transfers_title),HISTORY(R.string.sync_history_title),STARTUP(R.string.settings_startup),DATA(R.string.settings_data_title),
        TRANSCRIPTION(R.string.settings_transcription_title),CALENDAR(R.string.settings_calendar_title),RECYCLE(R.string.settings_recycle_bin),
        DEVICE(R.string.settings_device_title),READING(R.string.settings_reading_title),ABOUT(R.string.settings_about)
    }
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private var job:Job?=null
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var defaults:NotebookDefaultsEditor?=null
    private var languages:HandwritingLanguageEditor?=null
    private var syncEditor:SharedSyncSettingsEditor?=null
    private var transfers:BookTransfersView?=null
    private var history:SyncHistoryView?=null
    private var form:SettingsForm?=null
    private var buildingSection=false
    private var sectionGeneration=0L
    internal val contentReady get()=!buildingSection && form?.busy!=true && (section!=Section.SYNC || syncEditor?.initialContentReady!=false) &&
        (section!=Section.TRANSFERS || transfers?.initialContentReady!=false) &&
        (section!=Section.HISTORY || history?.initialContentReady!=false)
    private fun sectionReady() {if(contentReady) onSectionReady()}
    private val handwriting=HandwritingPreferences.shared(context)
    private val body=LinearLayout(context).apply {orientation=VERTICAL;setPadding(gap,gap,gap,gap)}
    private val scroll=ScrollView(context).apply {addView(body);isFillViewport=true}
    private val heading:TextView
    var section=Section.HOME;private set
    init {
        orientation=VERTICAL;setBackgroundColor(Color.WHITE);isClickable=true;tag="sharedSettingsPage"
        LayoutInflater.from(context).inflate(R.layout.settings_page_header,this,true)
        heading=findViewById<TextView>(R.id.settings_page_title).apply {tag="settingsHeading"}
        findViewById<Button>(R.id.btn_settings_back).apply {tag="settingsBack";LibrarySurfaceStyle.action(this);setOnClickListener {back()}}
        addView(scroll,LayoutParams(-1,0,1f))
        val restored=runCatching {Section.valueOf(saved?.getString("section").orEmpty())}.getOrDefault(Section.HOME)
        show(restored,saved?.getBundle(when(restored) {Section.LANGUAGES->"language";Section.SYNC->"sync";Section.TRANSFERS->"transfers";else->"defaults"}))
    }
    private fun action(id:Int,key:String,callback:()->Unit)=actionIn(body,id,key,callback)
    private fun actionIn(parent:LinearLayout,id:Int,key:String,callback:()->Unit)=Button(context).apply {
        setText(id);tag=key;LibrarySurfaceStyle.action(this);setOnClickListener {callback()}
    }.also {parent.addView(it,LayoutParams(-1,-2).apply {bottomMargin=gap})}
    private fun label(id:Int,key:String?=null,parent:LinearLayout=body)=TextView(context).apply {
        setText(id);tag=key;EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setPadding(0,0,0,gap)
    }.also {parent.addView(it,LayoutParams(-1,-2))}
    fun back() {
        if(defaults?.saving==true || languages?.saving==true || backups?.state?.value?.busy==true) return
        if(section==Section.HOME) onClose() else show(when(section) {Section.LANGUAGES->Section.RECOGNITION;Section.TRANSFERS,Section.HISTORY->Section.SYNC;else->Section.HOME})
    }
    fun show(next:Section,savedDefaults:Bundle?=null) {
        if(defaults?.saving==true || languages?.saving==true || (sectionGeneration>0 && backups?.state?.value?.busy==true)) return
        buildingSection=true
        val generation=++sectionGeneration
        form?.close();form=null
        job?.cancel();job=null;defaults?.close();defaults=null;languages?.close();languages=null;syncEditor?.close();syncEditor=null;transfers?.close();transfers=null;history?.close();history=null;body.removeAllViews();scroll.scrollTo(0,0)
        section=next;heading.setText(next.title)
        findViewById<Button>(R.id.btn_settings_back).isEnabled=true
        when(next) {
            Section.HOME -> {
                label(R.string.shared_settings_description)
                for(item in listOf(Section.STARTUP,Section.DEFAULTS,Section.RECOGNITION,Section.TRANSCRIPTION,Section.SYNC,Section.DATA,Section.CALENDAR,Section.RECYCLE,Section.DEVICE,Section.READING,Section.ABOUT)) action(item.title,"settingsSection:$item") {show(item)}
                onRecovery?.let {action(R.string.shared_sync_recovery,"settingsRecovery",it)}
            }
            Section.STARTUP -> form=StartupSettingsForm(context,store,::sectionReady).also {body.addView(it)}
            Section.TRANSCRIPTION -> form=TranscriptionSettingsForm(context,store,::sectionReady).also {body.addView(it)}
            Section.CALENDAR -> form=CalendarSettingsForm(context,store,::sectionReady).also {body.addView(it)}
            Section.READING -> form=ReadingSettingsForm(context,store,books,::sectionReady).also {body.addView(it)}
            Section.RECYCLE -> form=RecycleSettingsForm(context,store,books,::sectionReady).also {body.addView(it)}
            Section.DEVICE -> form=SettingsForm(context,::sectionReady).also {editor ->
                body.addView(editor)
                editor.work({store.syncSettings()}) {settings ->
                    editor.label(R.string.settings_debug_description)
                    val logs=editor.check(R.string.settings_plan_logs_title,"debugLogs",settings.debugLogging)
                    // Viwoods only: direct SDK ink (the writer applies it when it resumes).
                    val viwoods=if(com.aragonite.alexandria.core.ink.ViwoodsBackend().isAvailable())
                        editor.check(R.string.settings_viwoods_preview,"viwoodsNativePreview",settings.viwoodsNativePreview) else null
                    editor.action(R.string.settings_save,"debugLogsSave") {
                        val enabled=logs.isChecked;val fast=viwoods?.isChecked
                        editor.work({store.changeSettings {it.copy(debugLogging=enabled,viwoodsNativePreview=fast ?: it.viwoodsNativePreview)}})
                    }
                    editor.label(R.string.settings_search_index_description)
                    editor.action(R.string.settings_rebuild_search_index,"rebuildSearchIndex") {
                        editor.work({store.searchIndexer(context).rebuild()})
                    }
                }
            }
            Section.DEFAULTS -> {
                defaults=NotebookDefaultsEditor(context,store,{show(Section.HOME)},changed={
                    findViewById<Button>(R.id.btn_settings_back).isEnabled=defaults?.saving!=true
                },saved=savedDefaults).also {body.addView(it)}
                label(R.string.template_apply_notice)
            }
            Section.SYNC -> {
                store.sharedSyncSettings(context)?.let {controller ->
                    syncEditor=SharedSyncSettingsEditor(context,controller,savedDefaults,{
                        if(sectionGeneration==generation) sectionReady()
                    },restoreSync).also {body.addView(it)}
                } ?: label(R.string.sync_setup_unavailable)
                form=SettingsForm(context,::sectionReady).also {editor ->
                    body.addView(editor)
                    editor.work({store.syncSettings()}) {settings ->
                        editor.label(R.string.settings_sync_close_description)
                        val close=editor.check(R.string.settings_sync_on_close,"syncOnLibrary",settings.syncOnClose)
                        editor.action(R.string.settings_save,"syncOnLibrarySave") {val value=close.isChecked;editor.work({store.changeSettings {it.copy(syncOnClose=value)}})}
                    }
                }
                val group=SettingsSection(context,R.string.sync_section_status,"syncStatusSection").also {body.addView(it)}.content
                actionIn(group,R.string.book_transfers_title,"settingsSection:TRANSFERS") {show(Section.TRANSFERS)}
                actionIn(group,R.string.sync_history_title,"settingsSection:HISTORY") {show(Section.HISTORY)}
                val message=label(R.string.shared_sync_unconfigured,"sharedSyncStatus",group)
                val detail=label(R.string.shared_sync_description,parent=group)
                label(R.string.shared_sync_retry_detail,parent=group)
                val retry=actionIn(group,R.string.shared_sync_retry,"sharedSyncRetry") {store.sharedSyncControls.retry()}.apply {isEnabled=false}
                onRecovery?.let {actionIn(group,R.string.shared_sync_recovery,"sharedSyncRecovery",it)}
                job=scope.launch {store.sharedSyncControls.status.combine(store.sharedSyncControls.upToDateAt) {value,at -> value to at}.collect {(value,at) ->
                    message.text=SharedSyncDialog.text(context,value,at)
                    retry.isEnabled=SharedSyncAccess.canRetry(value);retry.alpha=if(retry.isEnabled) 1f else .4f
                    detail.setText(when(value) {ForegroundSyncStatus.NotConfigured -> R.string.shared_sync_unconfigured_detail
                        ForegroundSyncStatus.Closed -> R.string.shared_sync_closed_detail;else -> R.string.shared_sync_active_detail})
                }}
            }
            Section.TRANSFERS -> {
                transfers=BookTransfersView(context,store::bookTransferPage,store::retryBookTransfer,savedDefaults,store::canRetryBookTransfers) {
                    if(sectionGeneration==generation) {scroll.scrollTo(0,0);sectionReady()}
                }.also {body.addView(it)}
            }
            Section.HISTORY -> {
                history=SyncHistoryView(context,store::syncHistorySnapshot) {
                    if(sectionGeneration==generation) sectionReady()
                }.also {body.addView(it)}
            }
            Section.DATA -> {
                label(R.string.library_backup_description)
                val export=SettingsSection(context,R.string.library_backup_export_section,"backupExportSection").also {body.addView(it)}.content
                val save=actionIn(export,R.string.library_backup_export,"backupExport") {onBackupDocument?.invoke(true)}
                label(R.string.library_backup_export_detail,parent=export)
                val recovery=SettingsSection(context,R.string.library_backup_recovery_section,"backupRecoverySection").also {body.addView(it)}.content
                label(R.string.library_backup_recovery_detail,parent=recovery)
                val load=actionIn(recovery,R.string.library_backup_import,"backupImport") {onBackupDocument?.invoke(false)}
                val status=label(R.string.library_backup_idle,"backupStatus")
                backups?.let {controller -> job=scope.launch {controller.state.collect {state ->
                    listOf(save,load).forEach {it.isEnabled=!state.busy}
                    findViewById<Button>(R.id.btn_settings_back).isEnabled=!state.busy
                    status.text=state.destination?.let {context.getString(state.message,it)} ?: context.getString(state.message)
                }}} ?: listOf(save,load).forEach {it.isEnabled=false}
                form=LibraryStorageForm(context,books,::sectionReady).also {body.addView(it)}
            }
            Section.RECOGNITION -> {
                action(R.string.handwriting_language_change,"recognitionChangeLanguage") {show(Section.LANGUAGES)}
                label(R.string.recognition_settings_description)
                label(R.string.handwriting_reader_status)
                val retry=action(R.string.settings_retry,"recognitionRetry") {if(books.recognitionStatus()?.value?.retryable==true) books.retryRecognition()}.apply {isEnabled=false}
                val language=label(R.string.recognition_settings_title,"recognitionLanguage")
                val message=label(R.string.recognition_not_configured,"recognitionStatus")
                label(R.string.handwriting_writer_status)
                books.recognitionStatus()?.let {state -> job=scope.launch {state.collect {value ->
                    language.text=context.getString(R.string.recognition_language,ReaderRecognitionText.language(context,value.language))
                    message.text=ReaderRecognitionText.message(context,value);retry.isEnabled=value.retryable;retry.alpha=if(value.retryable) 1f else .4f
                }}}
                form=RecognitionSettingsForm(context,store,books,::sectionReady).also {body.addView(it)}
            }
            Section.LANGUAGES -> {
                languages=HandwritingLanguageEditor(context,handwriting,{show(Section.RECOGNITION)},changed={
                    findViewById<Button>(R.id.btn_settings_back).isEnabled=languages?.saving!=true
                },saved=savedDefaults).also {body.addView(it)}
            }
            Section.ABOUT -> {
                label(R.string.alexandria_name)
                val version=label(R.string.settings_loading,"settingsBuildVersion")
                job=scope.launch {
                    val name=withContext(Dispatchers.IO) {runCatching {context.packageManager.getPackageInfo(context.packageName,0).versionName}.getOrNull()}
                    version.text=context.getString(R.string.alexandria_build,name ?: context.getString(R.string.settings_unknown_error))
                }
                label(R.string.alexandria_server_name)
                label(R.string.alexandria_identity_note)
            }
            else -> label(R.string.settings_plan_notice)
        }
        val plannedParent=body
        for(item in SharedSettingsInventory.items.filter {it.section==next}) planned(item,plannedParent)
        buildingSection=false;sectionReady()
    }
    private fun planned(item:SharedSettingsInventory.Item,parent:LinearLayout=body) {
        val card=LinearLayout(context).apply {
            orientation=VERTICAL;tag="settingsPlanned:${item.title}";background=LibrarySurfaceStyle.surface(context)
            setPadding(gap,gap,gap,gap)
        }
        fun line(id:Int,title:Boolean=false)=TextView(context).apply {
            setText(id);EinkUiStyle.text(this,if(title) R.dimen.eink_ui_label_text else R.dimen.eink_ui_body_text,medium=title)
            setPadding(0,0,0,gap)
        }.also {card.addView(it)}
        line(item.title,true);line(R.string.settings_not_connected,true);line(item.detail)
        parent.addView(card,LayoutParams(-1,-2).apply {topMargin=gap})
    }
    fun snapshot()=Bundle().apply {putString("section",section.name);defaults?.let {putBundle("defaults",it.snapshot())};languages?.let {putBundle("language",it.snapshot())};syncEditor?.let {putBundle("sync",it.snapshot())};transfers?.let {putBundle("transfers",it.snapshot())}}
    fun close() {sectionGeneration++;form?.close();defaults?.close();languages?.close();syncEditor?.close();transfers?.close();history?.close();scope.cancel()}
}
