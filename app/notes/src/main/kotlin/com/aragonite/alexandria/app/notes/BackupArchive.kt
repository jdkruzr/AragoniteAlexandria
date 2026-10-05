package com.aragonite.alexandria.app.notes

import android.database.sqlite.SQLiteDatabase
import com.aragonite.alexandria.core.format.Settings
import kotlinx.serialization.json.*
import java.io.File

/** Legacy plaintext sync credentials scrub for library snapshots (`.alexandria-backup` exports). */
object BackupArchive {
    /** Remove pre-secure-store sync credentials from a standalone snapshot before it is archived. */
    fun scrubLegacyCredentials(database: File) {
        val db = SQLiteDatabase.openDatabase(database.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            db.rawQuery("PRAGMA secure_delete=ON", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 1)
            }
            val json = db.rawQuery("SELECT settings_json FROM app_state WHERE id = 0", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else "{}"
            }
            db.execSQL(
                "UPDATE app_state SET settings_json = ? WHERE id = 0",
                arrayOf(settingsWithoutCredentials(json)),
            )
            db.execSQL("VACUUM")
        } finally {
            db.close()
        }
    }

    internal fun settingsWithoutCredentials(json: String): String {
        val settings = Settings.json.parseToJsonElement(json).jsonObject.toMutableMap()
        settings["syncUsername"] = JsonPrimitive("")
        settings["syncPassword"] = JsonPrimitive("")
        return JsonObject(settings).toString()
    }
}
