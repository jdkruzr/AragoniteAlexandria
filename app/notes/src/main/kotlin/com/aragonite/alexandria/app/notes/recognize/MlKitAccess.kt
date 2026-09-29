package com.aragonite.alexandria.app.notes.recognize

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.aragonite.alexandria.app.notes.R

/**
 * Check before touching the SDK: its downloader can throw on its own executor,
 * where a caller's try/catch cannot prevent a process crash. This checks manifest
 * permissions, NOT connectivity; downloaded models must keep working offline.
 */
internal class MlKitAccess(
    private val granted: (String) -> Boolean,
    private val unavailableMessage: () -> String
) {
    constructor(context: Context) : this(
        { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
        { context.getString(R.string.recognition_permissions_unavailable) }
    )

    fun requireAvailable() {
        check(granted(Manifest.permission.INTERNET) && granted(Manifest.permission.ACCESS_NETWORK_STATE)) {
            unavailableMessage()
        }
    }
}
