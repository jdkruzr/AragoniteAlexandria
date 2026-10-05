package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.aragonite.alexandria.app.notes.recovery.LibraryController
import com.aragonite.alexandria.app.notes.recovery.LibraryHost
import kotlinx.coroutines.Job

/**
 * Lets the isolated qualification harness drive the production hosts. Production leaves [harness]
 * null: hosts open the [LibraryHost] owner and navigate to the production Activities.
 */
internal interface HostHarness {
    val library: Class<out Activity>
    val notebook: Class<out Activity>
    val settings: Class<out Activity>
    /** An instrumentation-owned store; it bypasses the library owner, recognition and restore routing. */
    val injectedStore: NotebookStore?
    /** With an injected store: show the shared Library shelf / allow opening the writer. */
    val sharedLibrary: Boolean
    val writer: Boolean
    fun uiRefreshed() {}
    fun libraryRefreshed() {}
    fun readerView(view: ReaderHostView?) {}
    /** This Activity's reader view is going away (a recreated instance may already own a newer one). */
    fun readerViewGone(view: ReaderHostView?) {}
    /** Where to go when the library owner cannot serve (the harness has an explicit setup screen). */
    fun libraryUnavailable(activity: Activity): Boolean = false
}

internal object AlexandriaHosts {
    @Volatile var harness: HostHarness? = null

    val library: Class<out Activity> get() = harness?.library ?: LibraryActivityRead::class.java
    val notebook: Class<out Activity> get() = harness?.notebook ?: NotebookActivityNote::class.java
    val settings: Class<out Activity> get() = harness?.settings ?: SettingsActivity::class.java
    val injectedStore: NotebookStore? get() = harness?.injectedStore

    /** The process-wide library owner; the harness installs its own and never gets a production one. */
    fun owner(context: Context): LibraryController? =
        if (harness != null) LibraryHost.controller else LibraryHost.obtain(context.applicationContext)

    /** The ready owner's store, or null when the library is not open (setup, recovery, storage). */
    fun readyStore(context: Context): NotebookStore? =
        injectedStore ?: runCatching { owner(context)?.readerStore() }.getOrNull()

    fun libraryIntent(context: Context) = Intent(context, library)
}

/** Reader-host state that must outlive one Activity instance (renderer cleanup, rendered book). */
internal object ReaderHostSession {
    @Volatile var cleanup: Job? = null
    @Volatile var rendered: String? = null
}
