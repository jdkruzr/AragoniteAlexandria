package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.view.WindowInsets
import android.view.WindowInsetsController
import com.aragonite.alexandria.core.ink.InkBackend

/**
 * Hides the status bar on hosts whose ink backend asks for it ([InkBackend.prefersHiddenStatusBar]).
 * A swipe from the top edge still shows it transiently. Idempotent; call from onResume and on focus
 * regain, since dialogs and system windows can bring the bar back.
 */
internal object StatusBarPolicy {
    fun apply(activity: Activity, backend: InkBackend?) {
        if (backend?.prefersHiddenStatusBar() != true) return
        val controller = activity.window?.insetsController ?: return
        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsets.Type.statusBars())
    }
}
