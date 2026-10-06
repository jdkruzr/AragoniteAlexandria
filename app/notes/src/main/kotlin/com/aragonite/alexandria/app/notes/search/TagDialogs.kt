package com.aragonite.alexandria.app.notes.search

import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.aragonite.alexandria.app.notes.LibrarySurfaceStyle
import com.aragonite.alexandria.app.notes.R
import com.aragonite.alexandria.app.notes.ReaderLibraryAccess
import com.aragonite.alexandria.core.reader.ReaderCollections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

/** Tag choosing and management, shared by the Annotations view and book/notebook menus (C2c). */
internal object TagDialogs {
    private fun failed(context: Context, e: Throwable) =
        Toast.makeText(context, e.message?.takeIf { it.length < 120 } ?: context.getString(R.string.tags_failed), Toast.LENGTH_LONG).show()

    private fun nameField(context: Context, value: String = "") = EditText(context).apply {
        setSingleLine(true); setText(value); hint = context.getString(R.string.tags_name_hint)
        filters = arrayOf(android.text.InputFilter.LengthFilter(ReaderCollections.MAX_NAME)); LibrarySurfaceStyle.input(this)
    }
    private fun padded(context: Context, view: android.view.View) = LinearLayout(context).apply {
        val pad = LibrarySurfaceStyle.px(context, R.dimen.library_surface_inset); setPadding(pad, pad / 2, pad, 0); addView(view, LinearLayout.LayoutParams(-1, -2))
    }

    /** Checklist of every tag for one target, plus New Tag; saves the whole set on Save. */
    fun pick(context: Context, scope: CoroutineScope, library: ReaderLibraryAccess, target: ReaderCollections.Target, onSaved: (Set<String>) -> Unit) {
        scope.launch {
            try {
                val tags = library.tags()
                val current = library.memberships(listOf(target))[target]?.tags.orEmpty().toSet()
                val checked = BooleanArray(tags.size) { tags[it].id in current }
                val dialog = AlertDialog.Builder(context).setTitle(R.string.tags_title)
                    .setMultiChoiceItems(tags.map { it.name }.toTypedArray(), checked) { _, which, on -> checked[which] = on }
                    .setPositiveButton(R.string.tags_save) { _, _ ->
                        val chosen = tags.indices.filter { checked[it] }.map { tags[it].id }.toSet()
                        scope.launch {
                            runCatching { library.setTags(UUID.randomUUID().toString(), target, chosen) }
                                .onSuccess { onSaved(chosen) }.onFailure { failed(context, it) }
                        }
                    }
                    .setNeutralButton(R.string.tags_new) { _, _ ->
                        create(context, scope, library) { id ->
                            scope.launch {
                                runCatching { library.setTags(UUID.randomUUID().toString(), target, current + id) }
                                    .onSuccess { onSaved(current + id) }.onFailure { failed(context, it) }
                            }
                        }
                    }
                    .setNegativeButton(R.string.tags_cancel, null)
                if (tags.isEmpty()) dialog.setMessage(R.string.tags_none_yet)
                dialog.show()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed(context, e) }
        }
    }

    fun create(context: Context, scope: CoroutineScope, library: ReaderLibraryAccess, onCreated: (String) -> Unit) {
        val field = nameField(context)
        AlertDialog.Builder(context).setTitle(R.string.tags_new).setView(padded(context, field))
            .setPositiveButton(R.string.tags_create) { _, _ ->
                val name = field.text.toString()
                scope.launch { runCatching { library.createTag(UUID.randomUUID().toString(), name) }.onSuccess(onCreated).onFailure { failed(context, it) } }
            }
            .setNegativeButton(R.string.tags_cancel, null).show()
    }

    /** Rename or delete tags. Deleting removes the tag from everything; the items stay. */
    fun manage(context: Context, scope: CoroutineScope, library: ReaderLibraryAccess, onChanged: () -> Unit) {
        scope.launch {
            val tags = runCatching { library.tags() }.getOrElse { failed(context, it); return@launch }
            if (tags.isEmpty()) {
                AlertDialog.Builder(context).setTitle(R.string.tags_manage).setMessage(R.string.tags_none_yet)
                    .setPositiveButton(R.string.tags_new) { _, _ -> create(context, scope, library) { onChanged() } }
                    .setNegativeButton(R.string.tags_close, null).show()
                return@launch
            }
            AlertDialog.Builder(context).setTitle(R.string.tags_manage)
                .setItems(tags.map { it.name }.toTypedArray()) { _, which -> one(context, scope, library, tags[which], onChanged) }
                .setPositiveButton(R.string.tags_new) { _, _ -> create(context, scope, library) { onChanged() } }
                .setNegativeButton(R.string.tags_close, null).show()
        }
    }

    private fun one(context: Context, scope: CoroutineScope, library: ReaderLibraryAccess, tag: ReaderCollections.Tag, onChanged: () -> Unit) {
        val field = nameField(context, tag.name)
        AlertDialog.Builder(context).setTitle(tag.name).setView(padded(context, field))
            .setPositiveButton(R.string.tags_rename) { _, _ ->
                val name = field.text.toString()
                scope.launch { runCatching { library.renameTag(UUID.randomUUID().toString(), tag.id, name) }.onSuccess { onChanged() }.onFailure { failed(context, it) } }
            }
            .setNeutralButton(R.string.tags_delete) { _, _ ->
                AlertDialog.Builder(context).setTitle(context.getString(R.string.tags_delete_title, tag.name)).setMessage(R.string.tags_delete_message)
                    .setPositiveButton(R.string.tags_delete) { _, _ ->
                        scope.launch { runCatching { library.deleteTag(UUID.randomUUID().toString(), tag.id) }.onSuccess { onChanged() }.onFailure { failed(context, it) } }
                    }
                    .setNegativeButton(R.string.tags_cancel, null).show()
            }
            .setNegativeButton(R.string.tags_cancel, null).show()
    }
}
