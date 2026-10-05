package com.aragonite.alexandria.app.notes.recovery

import android.content.Context

/**
 * The process-wide library owner. Production builds lazily create the production [LibraryController];
 * the qualification harness installs its own controllers here (through `SetupQualificationSession`).
 */
internal object LibraryHost {
    @Volatile var controller: LibraryController? = null

    @Synchronized fun obtain(context: Context): LibraryController =
        controller ?: LibraryController(context.applicationContext, LibraryHostConfig.production()).also { controller = it }
}
