package com.aragonite.alexandria.core.format

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.rhizome.core.Registry
import io.rhizome.sqlite.SqliteHandle
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.*

class SyncHistorySnapshotTest {
    private fun fixture(test:(NotebookRepository,SqliteHandle)->Unit) {
        val repo=NotebookRepository.forTesting(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        try {
            val db=repo.installStorageExtension(Registry(emptyList()),emptyList()) {db,adapter,actor,_->
                runBlocking {adapter.bindLocalAuthor(actor)};db
            }
            test(repo,db)
        } finally {repo.close()}
    }
    private fun snapshot(db:SqliteHandle):Map<String,List<List<String?>>> {
        val names=db.query("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name") {it.getString("name")!!}
        return names.associateWith {table ->
            val columns=db.query("PRAGMA table_info(\"$table\")") {it.getString("name")!!}
            db.query("SELECT * FROM \"$table\" ORDER BY rowid") {row->columns.map {row.getString(it)}}
        }
    }
    @Test fun localOnlyReadsNeverActivateCaptureOrChangeAnyTable()=fixture {repo,db->
        val before=snapshot(db)
        repeat(3) {
            val read=repo.syncHistorySnapshot("current")
            assertFalse(read.transportActivated);assertTrue(read.identityMatches);assertFalse(read.initialPullComplete)
            assertEquals(0,read.pendingChanges);assertEquals(0,read.cursor)
            assertEquals(SyncHistorySnapshot.ReplayMarker.NOT_PREPARED,read.replay)
            assertEquals(SyncHistorySnapshot.LegacyArchives.NONE,read.archives)
            assertNull(read.archivedChanges)
        }
        assertEquals(before,snapshot(db))
    }
    @Test fun mixedOperationsAndUpgradeEvidenceAreAggregatedWithoutReadingPayloads()=fixture {repo,db->
        for((index,table) in listOf("stroke","page_text_from_client","reader_book","reader_stroke","content_reference","readerXunexpected").withIndex()) {
            db.execute("INSERT INTO rhizome_outbox VALUES(?,?,?,?,?)",listOf(index+1,table,"private-title",100,"SECRET PAYLOAD"))
        }
        db.execute("UPDATE rhizome_sync_state SET site_id=(SELECT site_id FROM rhizome_local_author),cursor=42,next_op_seq=7")
        db.execute("UPDATE sync_state SET joined=1,stored_schema_hash='current'")
        db.execute("INSERT INTO rhizome_column_upgrade VALUES('old','current','PRIVATE PLAN')")
        db.execute("INSERT INTO rhizome_column_repair VALUES('old','current','stroke','private',1,1,'remote','PRIVATE COLUMNS')")
        for(table in listOf("sync_state","outbox","sync_row_meta")) db.execute("CREATE TABLE forestnote_legacy_$table(value TEXT)")
        db.execute("INSERT INTO forestnote_legacy_outbox VALUES('PRIVATE ARCHIVE')")
        val before=snapshot(db);val read=repo.syncHistorySnapshot("current")
        assertEquals(2,read.writerChanges);assertEquals(2,read.readerChanges);assertEquals(2,read.otherChanges)
        assertEquals(6,read.pendingChanges);assertEquals(42,read.cursor);assertEquals(7,read.nextSequence)
        assertTrue(read.initialPullComplete);assertTrue(read.transportActivated);assertTrue(read.identityMatches)
        assertEquals(SyncHistorySnapshot.ReplayMarker.CURRENT,read.replay)
        assertEquals(1,read.pendingColumnRepairs);assertEquals(1,read.preparedColumnUpgrades)
        assertEquals(SyncHistorySnapshot.LegacyArchives.PRESENT,read.archives)
        assertEquals(1,read.archivedChanges);assertEquals(0,read.archivedRows)
        assertFalse(read.toString().contains("PRIVATE"));assertFalse(read.toString().contains("SECRET"))
        assertEquals(before,snapshot(db))
    }
    @Test fun incompleteArchivesAndDifferentIdentityAreWarningsNotRepairs()=fixture {repo,db->
        db.execute("CREATE TABLE forestnote_legacy_outbox(value TEXT)")
        db.execute("UPDATE rhizome_sync_state SET site_id='different'")
        db.execute("UPDATE sync_state SET stored_schema_hash='old'")
        val before=snapshot(db);val read=repo.syncHistorySnapshot("current")
        assertEquals(SyncHistorySnapshot.LegacyArchives.INCOMPLETE,read.archives)
        assertNull(read.archivedChanges);assertFalse(read.identityMatches)
        assertEquals(SyncHistorySnapshot.ReplayMarker.OTHER,read.replay)
        assertEquals(before,snapshot(db))
    }
    @Test fun missingPolicyCannotBecomeAnEmptyHealthyLibrary()=fixture {repo,db->
        db.execute("DELETE FROM sync_state")
        val before=snapshot(db)
        assertFails {repo.syncHistorySnapshot("current")}
        assertEquals(before,snapshot(db))
    }
    @Test fun missingCounterAndNegativeCounterAreNotDefaulted()=fixture {repo,db->
        db.execute("UPDATE rhizome_sync_state SET cursor=-1")
        assertFails {repo.syncHistorySnapshot("current")}
        db.execute("DELETE FROM rhizome_sync_state")
        val before=snapshot(db)
        assertFails {repo.syncHistorySnapshot("current")}
        assertEquals(before,snapshot(db))
    }
}
