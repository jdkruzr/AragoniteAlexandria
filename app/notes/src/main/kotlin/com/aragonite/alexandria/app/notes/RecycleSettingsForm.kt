package com.aragonite.alexandria.app.notes

import android.content.Context
import android.app.AlertDialog
import android.widget.*

internal class RecycleSettingsForm(context:Context,private val store:NotebookStore,private val books:ReaderLibraryAccess,ready:()->Unit):SettingsForm(context,ready) {
    private var dialog:AlertDialog?=null
    init {work({store.syncSettings()}) {settings ->
        label(R.string.settings_retention_description)
        label(R.string.settings_reader_retention_safety)
        val days=input(R.string.settings_recycle_retention,"binRetention",settings.recycleBinRetentionDays.toString(),numeric=true)
        action(R.string.settings_save_retention,"binSaveRetention") {val raw=days.text.toString();work({val n=raw.toInt();require(n in 0..36500);store.changeSettings {it.copy(recycleBinRetentionDays=n)}})}
        val rows=LinearLayout(context).apply {orientation=VERTICAL}.also {fields.addView(it)}
        var after=""
        fun read(reset:Boolean=true) {
            work({store.binSnapshot() to books.trash(if(reset) "" else after)}) {(notebooks,reader) ->
                if(reset) {
                    rows.removeAllViews()
                    for(entry in notebooks) {
                        rows.addView(TextView(context).apply {text=entry.name;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)})
                        action(R.string.settings_restore_item,"binRestore:${entry.id}",rows) {work({store.changeBin(entry,false)}) {android.os.Handler(android.os.Looper.getMainLooper()).post {read()}}}
                        action(R.string.settings_delete_forever,"binDelete:${entry.id}",rows) {
                            dialog=AlertDialog.Builder(context).setTitle(R.string.settings_delete_forever).setMessage(R.string.settings_delete_forever_warning)
                                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok) {_,_->work({store.changeBin(entry,true)}) {android.os.Handler(android.os.Looper.getMainLooper()).post {read()}}}.show()
                        }
                    }
                    if(notebooks.isEmpty() && reader.isEmpty())label(R.string.settings_bin_empty,rows)
                }
                for(entry in reader) {
                    rows.addView(TextView(context).apply {
                        text=context.getString(if(entry.kind=="book")R.string.settings_deleted_book else R.string.settings_deleted_annotation,entry.title ?: entry.id.take(12))
                        EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
                    })
                    action(R.string.settings_restore_item,"binRestore:${entry.key}",rows) {work({books.restoreTrash(entry)}) {android.os.Handler(android.os.Looper.getMainLooper()).post {read()}}}
                }
                after=reader.lastOrNull()?.key ?: after
            }
        }
        action(R.string.settings_refresh_bin,"binRefresh") {read()}
        action(R.string.shared_library_more,"binMore") {read(false)}
        android.os.Handler(android.os.Looper.getMainLooper()).post {read()}
    }}
    override fun close() {dialog?.dismiss();super.close()}
}
