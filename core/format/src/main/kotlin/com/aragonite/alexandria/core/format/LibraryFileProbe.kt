package com.aragonite.alexandria.core.format

import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File

/**
 * Reads [LibraryFileFacts] from a library file opened strictly read-only (no migration, no
 * bootstrap, no journal recovery writes). Any failure reports the file as unreadable; it never
 * throws and never modifies the file.
 */
object LibraryFileProbe {
    private const val TAG = "LibraryFileProbe"

    fun probe(file: File): LibraryFileFacts {
        if (!file.exists()) return LibraryFileFacts.ABSENT
        return try {
            SQLiteDatabase.openDatabase(
                file.path, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use { db ->
                LibraryFileFacts.read(object : ReadOnlyQueries {
                    override fun tables(): Set<String> =
                        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                            buildSet { while (c.moveToNext()) add(c.getString(0)) }
                        }
                    override fun firstString(sql: String): String? =
                        db.rawQuery(sql, null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
                })
            }
        } catch (t: Throwable) {
            Log.w(TAG, "probe failed for ${file.name}; treating as unreadable", t)
            LibraryFileFacts.UNREADABLE
        }
    }
}
