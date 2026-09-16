package com.aragonite.alexandria.app.notes

import android.content.Context
import android.net.Uri
import com.aragonite.alexandria.app.notes.recovery.RecoveryInspection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Retained across activity recreation; holds application context, never a View/Activity. */
internal class SharedBackupController(context: Context, private val store: NotebookStore) {
    private val app = context.applicationContext
    private val service = SharedLibraryBackups(File(app.filesDir, "library-backups"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    data class State(val busy: Boolean = false, val message: Int = R.string.library_backup_idle,
        val inspection: RecoveryInspection? = null, val destination:String?=null,
        val replacement:SharedLibraryBackups.Verified?=null)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    fun export(uri: Uri) {
        if(mutable.value.busy) return
        mutable.value=State(true,R.string.library_backup_working)
        scope.launch {
            try {
                val inspection=service.export(store::writeDatabaseSnapshot) {checkNotNull(app.contentResolver.openOutputStream(uri,"wt"))}
                mutable.value=State(message=R.string.library_backup_exported,inspection=inspection,destination=documentName(uri))
            } catch(_:Exception) {mutable.value=State(message=R.string.library_backup_failed)}
        }
    }
    suspend fun documentName(uri:Uri):String=withContext(Dispatchers.IO) {
        runCatching {app.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
            if(it.moveToFirst()) it.getString(0) else null
        }}.getOrNull() ?: uri.lastPathSegment ?: uri.toString()
    }
    /** Called only after the destructive confirmation. No current-owner changes on validation failure. */
    fun restore(uri:Uri) {
        if(mutable.value.busy) return
        mutable.value=State(true,R.string.library_backup_working)
        scope.launch {
            try {val verified=service.import {
                checkNotNull(app.contentResolver.openInputStream(uri))
            };checkNotNull(verified.inspection.identity)
                mutable.value=State(true,R.string.library_backup_working,replacement=verified)
            } catch(_:Exception) {mutable.value=State(message=R.string.library_backup_failed)}
        }
    }
    fun takeReplacement():SharedLibraryBackups.Verified? {
        val ready=mutable.value.replacement ?: return null
        mutable.value=mutable.value.copy(replacement=null)
        return ready
    }
    fun handoffFailed() {mutable.value=State(message=R.string.library_restore_failed)}
}
