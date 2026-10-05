package com.aragonite.alexandria.core.ink

import android.os.Build
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Process-wide hidden-API exemption for vendor ink SDKs that reflect non-SDK Android members
 * (Onyx Pen SDK; iReader's HWSurfaceView reflects SurfaceView internals). Idempotent and defensive:
 * a failure logs and leaves the backend to degrade, never crashes.
 */
internal object HiddenApiAccess {
    @Volatile private var installed = false

    fun ensure() {
        if (installed) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HiddenApiBypass.addHiddenApiExemptions("")
            installed = true
        } catch (t: Throwable) {
            Log.w("HiddenApiAccess", "hiddenapibypass exemption failed", t)
        }
    }
}
