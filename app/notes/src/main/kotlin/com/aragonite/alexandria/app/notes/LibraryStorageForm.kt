package com.aragonite.alexandria.app.notes

import android.content.Context
import android.widget.TextView
import kotlinx.coroutines.*

internal class LibraryStorageForm(context:Context,books:ReaderLibraryAccess,ready:()->Unit):SettingsForm(context,ready) {
    init {
        label(R.string.settings_storage_help)
        val summary=TextView(context).apply {tag="bookStorageSummary";EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {fields.addView(it)}
        fun refresh() {work({books.storageSummary()}) {s->summary.text=context.getString(R.string.settings_storage_summary,s.total,s.offline,s.bytes/1048576.0)}}
        action(R.string.settings_storage_refresh,"storageRefresh") {refresh()}
        action(R.string.settings_clear_covers,"storageClearCovers") {work({BookCoverLoader.clearDiskCache(context.cacheDir)})}
        refresh()
    }
}
