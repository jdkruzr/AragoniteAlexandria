package com.aragonite.alexandria.app.notes.recovery

import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import com.aragonite.alexandria.core.format.NotebookRepository.ReservedIdentity
import kotlinx.serialization.json.*
import java.io.File

/** Only a validated, unpublished working copy. Document rows/versions/bytes are untouched.
 * A restored snapshot is writable offline, never an authorization to replay its old journal.
 */
internal object RestoredDatabase {
    fun prepare(file:File,identity:ReservedIdentity) {
        check(Looper.myLooper()!=Looper.getMainLooper())
        check(file.name.matches(Regex("working-[0-9a-f-]{36}\\.stage")))
        SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE,
            {throw IllegalStateException("Invalid restore stage")}).use {db ->
            db.beginTransaction()
            try {
                db.execSQL("UPDATE forestnote_library_identity SET library_id=? WHERE id=0",arrayOf(identity.libraryId))
                db.execSQL("UPDATE rhizome_local_author SET site_id=? WHERE id=0",arrayOf(identity.actor))
                // These are transport receipts, not user content. Keep original provenance in
                // row metadata and reader sessions; new edits use a new local author/counter.
                db.execSQL("DELETE FROM rhizome_outbox")
                // A new deliberate restore has a new identity and intent; never
                // retry a publication/adoption receipt embedded in an older backup.
                db.execSQL("DROP TABLE IF EXISTS alexandria_restore_sync")
                db.execSQL("UPDATE rhizome_sync_state SET site_id=NULL,cursor=0,next_op_seq=1 WHERE id=0")
                db.execSQL("CREATE TABLE IF NOT EXISTS alexandria_restored_snapshot(id INTEGER PRIMARY KEY CHECK(id=0),version INTEGER NOT NULL)")
                db.execSQL("INSERT OR REPLACE INTO alexandria_restored_snapshot VALUES(0,1)")
                val raw=db.rawQuery("SELECT settings_json FROM app_state WHERE id=0",null).use {if(it.moveToFirst()) it.getString(0) else "{}"}
                val settings=Json.parseToJsonElement(raw).jsonObject.toMutableMap()
                settings["syncEnabled"]=JsonPrimitive(false)
                settings["syncUsername"]=JsonPrimitive("");settings["syncPassword"]=JsonPrimitive("")
                db.execSQL("UPDATE app_state SET settings_json=? WHERE id=0",arrayOf(JsonObject(settings).toString()))
                db.setTransactionSuccessful()
            } finally {db.endTransaction()}
        }
    }
}
