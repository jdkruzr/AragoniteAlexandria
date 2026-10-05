package com.aragonite.alexandria.app.notes

import android.content.Context
import java.security.MessageDigest

/** [SyncTimeMemory] in app-private SharedPreferences. Device-local and never synced; keys are hashed
 * so server URLs and account names don't sit in the file in the clear. */
internal class SyncTimePreferences(context: Context): SyncTimeMemory {
    private val prefs = context.applicationContext.getSharedPreferences("shared_sync_status", Context.MODE_PRIVATE)
    private fun hashed(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        .joinToString("") { "%02x".format(it) }
    override fun read(key: String): Long? = hashed(key).let { if (prefs.contains(it)) prefs.getLong(it, 0L) else null }
    override fun write(key: String, at: Long) { prefs.edit().putLong(hashed(key), at).apply() }
}
