package com.aragonite.alexandria.app.notes

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aragonite.alexandria.app.notes.recovery.LibraryController
import com.aragonite.alexandria.app.notes.recovery.LibrarySetupState
import com.aragonite.alexandria.app.notes.recovery.LibrarySetupView
import com.aragonite.alexandria.app.notes.recovery.SetupStatus

/**
 * Production stand-in for the Library while the owner needs the user: where the library lives,
 * storage access, the one-way upgrade, or recovery. Never creates, merges or deletes on its own;
 * every action goes through [LibraryController].
 */
internal class LibraryAttentionView(context: Context, private val controller: LibraryController,
    private val onNotNow: () -> Unit) : ScrollView(context) {
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = resources.getDimensionPixelSize(R.dimen.eink_ui_control_height) / 2
        setPadding(pad, pad, pad, pad)
    }
    private val title = TextView(context).apply { setText(R.string.library_attention_title); EinkUiStyle.text(this, R.dimen.eink_ui_title_text, medium = true) }
    private val detail = TextView(context).apply { EinkUiStyle.text(this, R.dimen.eink_ui_body_text) }
    private var recovery: LibrarySetupView? = null

    init {
        setBackgroundColor(android.graphics.Color.WHITE)
        addView(column)
    }

    fun render(state: LibrarySetupState) {
        column.removeAllViews()
        column.addView(title)
        detail.text = state.detail
        column.addView(detail)
        when (state.status) {
            SetupStatus.NEEDS_STORAGE_CHOICE -> {
                action(R.string.library_storage_allow, primary = true) { openAllFilesAccess() }
                action(R.string.library_storage_keep_private) { controller.keepPrivate() }
            }
            SetupStatus.NEEDS_STORAGE_PERMISSION -> {
                action(R.string.library_storage_allow, primary = true) { openAllFilesAccess() }
                action(R.string.library_storage_check) { controller.recheckStorage() }
            }
            SetupStatus.NEEDS_ACTIVATION -> {
                action(R.string.library_activate, primary = true) { controller.activate() }
                action(R.string.library_not_now) { onNotNow() }
            }
            SetupStatus.BUSY -> Unit
            SetupStatus.STOPPED, SetupStatus.EMPTY -> action(R.string.library_close) { onNotNow() }
            // Ownership/recovery decisions keep the full recovery controls.
            else -> column.addView((recovery ?: LibrarySetupView(context, controller).also { recovery = it })
                .also { (it.parent as? android.view.ViewGroup)?.removeView(it); it.render(state) })
        }
    }

    /** Returning from system settings: re-check storage when that is what we were waiting for. */
    fun resumed(state: LibrarySetupState) {
        if (state.status == SetupStatus.NEEDS_STORAGE_CHOICE || state.status == SetupStatus.NEEDS_STORAGE_PERMISSION)
            controller.recheckStorage()
    }

    private fun action(text: Int, primary: Boolean = false, onClick: () -> Unit) {
        column.addView(Button(context).apply {
            setText(text); LibrarySurfaceStyle.action(this, primary = primary); setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = resources.getDimensionPixelSize(R.dimen.eink_ui_control_height) / 4 })
    }

    private fun openAllFilesAccess() {
        val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        try { context.startActivity(app) }
        catch (_: Exception) { runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } }
    }
}
