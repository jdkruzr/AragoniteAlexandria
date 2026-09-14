package com.aragonite.alexandria.core.format

import io.rhizome.sqlite.SqliteHandle

/** Local evidence, not a server receipt, attempt log, or proof that all assets are backed up. */
data class SyncHistorySnapshot(
    val writerChanges: Long,
    val readerChanges: Long,
    val otherChanges: Long,
    val trackedRows: Long,
    val cursor: Long,
    val nextSequence: Long,
    val transportActivated: Boolean,
    val identityMatches: Boolean,
    val initialPullComplete: Boolean,
    val replay: ReplayMarker,
    val pendingColumnRepairs: Long,
    val preparedColumnUpgrades: Long,
    val archives: LegacyArchives,
    val archivedChanges: Long?,
    val archivedRows: Long?,
) {
    enum class ReplayMarker { NOT_PREPARED, CURRENT, OTHER }
    enum class LegacyArchives { NONE, PRESENT, INCOMPLETE }
    val pendingChanges get() = writerChanges + readerChanges + otherChanges
}

/** Caller supplies the live serialized owner's read transaction. Never constructs an adapter,
 * captures rows, reads payloads/credentials, changes cursors, or prepares reconciliation.
 */
internal object SyncHistoryReader {
    fun read(db: SqliteHandle, currentHash: String): SyncHistorySnapshot {
        require(currentHash.isNotBlank())
        val state = db.query("SELECT site_id,cursor,next_op_seq FROM rhizome_sync_state WHERE id=0") {
            Triple(it.getString("site_id"), requireNotNull(it.getLong("cursor")), requireNotNull(it.getLong("next_op_seq")))
        }.single()
        val author = db.query("SELECT site_id FROM rhizome_local_author WHERE id=0") { requireNotNull(it.getString("site_id")) }.single()
        check(author.isNotBlank() && state.second >= 0 && state.third > 0)
        val policy = db.query("SELECT joined,stored_schema_hash FROM sync_state WHERE id=0") {
            requireNotNull(it.getLong("joined")) to it.getString("stored_schema_hash")
        }.single()
        check(policy.first in 0..1)
        // Fixed categories bound the result size even for a large or unfamiliar outbox.
        val groups = db.query("""SELECT CASE
            WHEN tbl IN ('folder','notebook','page','stroke','text_box','page_text_from_client','page_text_from_server') THEN 'writer'
            WHEN tbl GLOB 'reader_*' THEN 'reader' ELSE 'other' END AS category, COUNT(*) AS n
            FROM rhizome_outbox GROUP BY category""") { requireNotNull(it.getString("category")) to requireNotNull(it.getLong("n")) }.toMap()
        fun count(table: String) = db.query("SELECT COUNT(*) AS n FROM $table") { requireNotNull(it.getLong("n")) }.single()
        val archives = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('forestnote_legacy_sync_state','forestnote_legacy_outbox','forestnote_legacy_sync_row_meta')") {
            requireNotNull(it.getString("name"))
        }.toSet()
        return SyncHistorySnapshot(
            groups["writer"] ?: 0, groups["reader"] ?: 0, groups["other"] ?: 0,
            count("rhizome_row_meta"), state.second, state.third, state.first != null,
            state.first == null || state.first == author, policy.first == 1L,
            when (policy.second) {
                null -> SyncHistorySnapshot.ReplayMarker.NOT_PREPARED
                currentHash -> SyncHistorySnapshot.ReplayMarker.CURRENT
                else -> SyncHistorySnapshot.ReplayMarker.OTHER
            },
            count("rhizome_column_repair"), count("rhizome_column_upgrade"),
            when (archives.size) { 0 -> SyncHistorySnapshot.LegacyArchives.NONE; 3 -> SyncHistorySnapshot.LegacyArchives.PRESENT; else -> SyncHistorySnapshot.LegacyArchives.INCOMPLETE },
            if (archives.size == 3) count("forestnote_legacy_outbox") else null,
            if (archives.size == 3) count("forestnote_legacy_sync_row_meta") else null,
        )
    }
}
