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
        val inspection: RecoveryInspection? = null)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private fun run(message: Int, body: suspend () -> RecoveryInspection?) {
        if (mutable.value.busy) return
        mutable.value = State(true, R.string.library_backup_working)
        scope.launch {
            try { mutable.value = State(message = message, inspection = body()) }
            catch (e: CancellationException) { mutable.value = State(message = R.string.library_backup_failed); throw e }
            catch (_: Exception) { mutable.value = State(message = R.string.library_backup_failed) }
        }
    }
    fun export(uri: Uri) = run(R.string.library_backup_exported) {
        service.export(store::writeDatabaseSnapshot) { checkNotNull(app.contentResolver.openOutputStream(uri, "wt")) }
    }
    fun import(uri: Uri) = run(R.string.library_backup_imported) {
        service.import { checkNotNull(app.contentResolver.openInputStream(uri)) }.inspection
    }
    fun inspect() = run(R.string.library_backup_inspected) { service.latest()?.inspection }
}
