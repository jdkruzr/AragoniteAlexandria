package com.aragonite.alexandria.app.notes

/** The writer over the process-wide library owner ([AlexandriaHosts]); never its own database or
 * the legacy sync driver. If Android restores this screen without a ready owner, it fails closed
 * back to the Library. The class name must contain "ActivityNote" for the iReader edge gesture. */
open class NotebookActivityNote : WriterHostActivity() {
    private var restoreWatcher:RestoreHandoffWatcher?=null
    override fun onCreate(savedInstanceState:android.os.Bundle?) {super.onCreate(savedInstanceState);restoreWatcher=RestoreHandoffWatcher(this)}
    override fun onResume() {super.onResume();restoreWatcher?.resume()}
    override fun onPause() {restoreWatcher?.pause();super.onPause()}
    override fun onDestroy() {restoreWatcher?.close();super.onDestroy()}
    internal override val requiresWriterAttachment = true
    internal override fun writerAttachment(): WriterAttachment? {
        val store = AlexandriaHosts.readyStore(this) ?: return null
        intent.getStringExtra(CREATION)?.let { id ->
            val creation = store.readerLibraryForQualification(applicationContext.cacheDir).libraryUi.notebookCreation
                ?.takeIf { it.id == id } ?: return null
            return WriterAttachment(store, creation = creation,openSettings=::openSharedSettings)
        }
        val notebook = intent.getStringExtra(NOTEBOOK)?.takeIf { it.isNotBlank() } ?: return null
        return WriterAttachment(store, notebook,openSettings=::openSharedSettings)
    }
    private fun openSharedSettings() {startActivity(android.content.Intent(this,AlexandriaHosts.settings))}
    companion object { const val NOTEBOOK = "notebook"; const val CREATION = "creation" }
}
