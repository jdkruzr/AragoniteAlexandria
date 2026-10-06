package com.aragonite.alexandria.core.format.search

import io.rhizome.sqlite.SqliteHandle

/**
 * Keeps the search index honest without every write path remembering to call it: SQLite
 * triggers on the text-bearing library tables record which index documents may be stale in a
 * local-only `search_dirty` queue (C2c). Local commands, Rhizome sync applies and restores all
 * fire them alike. The indexer drains the queue off the hot path.
 *
 * Keys: `folder:<id>` (the folder and the notebooks filed in it), `notebook:<id>` (the notebook and every page, since names and numbering show on pages),
 * `page:<id>`, `book:<id>` (the book and every annotation), `annotation:<id>`, and
 * `member:<content_reference id>` (a tag/star toggle; the indexer resolves its target).
 *
 * Triggers watch only columns that change what is indexed, so ink, `stale_at` markers and
 * `modified_at` bumps never enqueue work. The table and triggers are local-only and never in a
 * sync registry; they are dropped and recreated on every install so the SQL can evolve.
 */
object SearchInvalidation {
    const val TABLE = "search_dirty"
    private const val PREFIX = "alexandria_search_"

    data class Dirty(val seq: Long, val key: String)

    /** Delete-then-insert, not INSERT OR REPLACE: inside a trigger the outer statement's conflict
     * policy overrides the body's, so a re-marked key would otherwise fail the UNIQUE constraint. */
    private fun mark(key: String) =
        "DELETE FROM $TABLE WHERE key=$key; INSERT INTO $TABLE(key) SELECT $key WHERE $key IS NOT NULL;"

    private val writerTriggers = listOf(
        "folder_insert" to "AFTER INSERT ON folder BEGIN ${mark("'folder:'||NEW.id")} END",
        "folder_update" to """AFTER UPDATE OF name, parent_folder_id, deleted_at ON folder
            WHEN OLD.name IS NOT NEW.name OR OLD.parent_folder_id IS NOT NEW.parent_folder_id OR OLD.deleted_at IS NOT NEW.deleted_at
            BEGIN ${mark("'folder:'||NEW.id")} END""",
        "folder_delete" to "AFTER DELETE ON folder BEGIN ${mark("'folder:'||OLD.id")} END",
        "notebook_insert" to "AFTER INSERT ON notebook BEGIN ${mark("'notebook:'||NEW.id")} END",
        "notebook_update" to """AFTER UPDATE OF name, folder_id, deleted_at ON notebook
            WHEN OLD.name IS NOT NEW.name OR OLD.folder_id IS NOT NEW.folder_id OR OLD.deleted_at IS NOT NEW.deleted_at
            BEGIN ${mark("'notebook:'||NEW.id")} END""",
        "notebook_delete" to "AFTER DELETE ON notebook BEGIN ${mark("'notebook:'||OLD.id")} END",
        // Page numbers are positions among live siblings: any structural change renumbers them.
        "page_insert" to "AFTER INSERT ON page BEGIN ${mark("'notebook:'||NEW.notebook_id")} END",
        "page_update" to """AFTER UPDATE OF sort_order, deleted_at, notebook_id ON page
            WHEN OLD.sort_order IS NOT NEW.sort_order OR OLD.deleted_at IS NOT NEW.deleted_at OR OLD.notebook_id IS NOT NEW.notebook_id
            BEGIN ${mark("'notebook:'||NEW.notebook_id")} ${mark("'notebook:'||OLD.notebook_id")} END""",
        "page_delete" to "AFTER DELETE ON page BEGIN ${mark("'notebook:'||OLD.notebook_id")} ${mark("'page:'||OLD.id")} END",
        "text_box_insert" to "AFTER INSERT ON text_box BEGIN ${mark("'page:'||NEW.page_id")} END",
        "text_box_update" to """AFTER UPDATE OF text, deleted_at, page_id ON text_box
            WHEN OLD.text IS NOT NEW.text OR OLD.deleted_at IS NOT NEW.deleted_at OR OLD.page_id IS NOT NEW.page_id
            BEGIN ${mark("'page:'||NEW.page_id")} ${mark("'page:'||OLD.page_id")} END""",
        "text_box_delete" to "AFTER DELETE ON text_box BEGIN ${mark("'page:'||OLD.page_id")} END",
    ) + listOf("page_text_from_server", "page_text_from_client").flatMap { t -> listOf(
        "${t}_insert" to "AFTER INSERT ON $t BEGIN ${mark("'page:'||NEW.id")} END",
        "${t}_update" to """AFTER UPDATE OF text, deleted_at ON $t
            WHEN OLD.text IS NOT NEW.text OR OLD.deleted_at IS NOT NEW.deleted_at BEGIN ${mark("'page:'||NEW.id")} END""",
        "${t}_delete" to "AFTER DELETE ON $t BEGIN ${mark("'page:'||OLD.id")} END",
    ) }

    private fun insertOrUpdate(table: String, key: String, columns: String? = null) = listOf(
        "${table}_insert" to "AFTER INSERT ON $table BEGIN ${mark(key)} END",
        "${table}_update" to "AFTER UPDATE${columns?.let { " OF $it" } ?: ""} ON $table BEGIN ${mark(key)} END",
    )

    private val readerTriggers =
        insertOrUpdate("reader_book", "'book:'||NEW.id") +
        insertOrUpdate("reader_book_title", "'book:'||NEW.id") +
        insertOrUpdate("reader_book_lifecycle", "'book:'||NEW.id") +
        insertOrUpdate("reader_annotation", "'annotation:'||NEW.id") +
        insertOrUpdate("reader_annotation_lifecycle", "'annotation:'||NEW.id") +
        insertOrUpdate("reader_edit_session", "'annotation:'||NEW.annotation_id", "state") +
        insertOrUpdate("reader_recognition", "'annotation:'||NEW.annotation_id") +
        insertOrUpdate("reader_annotation_value",
            "(SELECT 'annotation:'||e.annotation_id FROM reader_edit_session e WHERE e.id=NEW.session_id)") +
        listOf("content_reference_insert" to "AFTER INSERT ON content_reference BEGIN ${mark("'member:'||NEW.id")} END") +
        insertOrUpdate("content_reference_lifecycle", "'member:'||NEW.id")

    /** Writer tables only (a library without the reader extension). Idempotent; call on the writer. */
    fun installWriter(db: SqliteHandle) = db.transaction { createQueue(db); replace(db, writerTriggers) }

    /** Writer and reader tables; the reader schema must already be installed. */
    fun install(db: SqliteHandle) = db.transaction { createQueue(db); replace(db, writerTriggers + readerTriggers) }

    private fun createQueue(db: SqliteHandle) =
        db.execute("CREATE TABLE IF NOT EXISTS $TABLE(seq INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL UNIQUE)")

    private fun replace(db: SqliteHandle, triggers: List<Pair<String, String>>) {
        val existing = db.query("SELECT name FROM sqlite_master WHERE type='trigger' AND name LIKE ?", listOf("$PREFIX%")) {
            it.getString("name")!!
        }
        existing.forEach { db.execute("DROP TRIGGER IF EXISTS \"$it\"") }
        for ((name, body) in triggers) db.execute("CREATE TRIGGER $PREFIX$name $body")
    }

    /** Oldest pending keys first. */
    fun pending(db: SqliteHandle, limit: Int = 64): List<Dirty> =
        db.query("SELECT seq, key FROM $TABLE ORDER BY seq LIMIT ?", listOf(limit.toLong())) {
            Dirty(it.getLong("seq")!!, it.getString("key")!!)
        }

    fun count(db: SqliteHandle): Long = db.query("SELECT count(*) AS n FROM $TABLE", emptyList()) { it.getLong("n")!! }.single()

    /** Removes processed entries; a key re-marked meanwhile has a newer seq and stays queued. */
    fun acknowledge(db: SqliteHandle, done: Collection<Dirty>) = db.transaction {
        done.forEach { db.execute("DELETE FROM $TABLE WHERE seq=? AND key=?", listOf(it.seq, it.key)) }
    }

    fun mark(db: SqliteHandle, keys: Collection<String>) = db.transaction {
        keys.forEach { db.execute("INSERT OR REPLACE INTO $TABLE(key) VALUES(?)", listOf(it)) }
    }

    /** Queue every folder, notebook and book; they expand to their notebooks, pages and annotations. */
    fun markEverything(db: SqliteHandle, reader: Boolean) = db.transaction {
        db.execute("INSERT OR REPLACE INTO $TABLE(key) SELECT 'folder:'||id FROM folder")
        db.execute("INSERT OR REPLACE INTO $TABLE(key) SELECT 'notebook:'||id FROM notebook")
        if (reader) db.execute("INSERT OR REPLACE INTO $TABLE(key) SELECT 'book:'||id FROM reader_book")
    }
}
