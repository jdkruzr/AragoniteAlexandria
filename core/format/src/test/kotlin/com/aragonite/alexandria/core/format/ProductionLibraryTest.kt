package com.aragonite.alexandria.core.format

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.aragonite.alexandria.core.format.ProductionLibraryChoice.Activate
import com.aragonite.alexandria.core.format.ProductionLibraryChoice.Create
import com.aragonite.alexandria.core.format.ProductionLibraryChoice.Open
import com.aragonite.alexandria.core.format.ProductionLibraryChoice.Refuse
import com.aragonite.alexandria.core.format.ProductionLibraryResolver.ALTERNATE
import com.aragonite.alexandria.core.format.ProductionLibraryResolver.DEFAULT
import io.rhizome.core.Registry
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProductionLibraryTest {
    private val absent = LibraryFileFacts.ABSENT
    private val unreadable = LibraryFileFacts.UNREADABLE
    private val shared = LibraryFileFacts(true, true, libraryId = "01J0000000000000000000000L")
    private val unsynced = LibraryFileFacts(true, true)
    private val legacy = LibraryFileFacts(true, true, legacySiteId = "01J0000000000000000000000S")

    @Test fun freshInstallCreatesTheDefaultLibrary() = assertEquals(Create(DEFAULT), choose(absent, absent))

    @Test fun activatedDefaultOpens() = assertEquals(Open(DEFAULT), choose(shared, absent))

    @Test fun neverSyncedWriterLibraryActivatesInPlace() = assertEquals(Activate(DEFAULT), choose(unsynced, absent))

    @Test fun legacySyncedLibraryIsSetAsideAndAFreshAlternateCreated() =
        assertEquals(Create(ALTERNATE, setAside = DEFAULT), choose(legacy, absent))

    @Test fun onceCreatedTheAlternateWinsWhateverTheDefaultIs() {
        for (d in listOf(absent, unreadable, shared, unsynced, legacy)) assertEquals(Open(ALTERNATE), choose(d, shared))
    }

    @Test fun neitherAnUnreadableFileNorAForeignAlternateIsEverOpenedOrReplaced() {
        assertEquals(Refuse(DEFAULT, LibraryFileKind.UNREADABLE), choose(unreadable, absent))
        for (a in listOf(unreadable, unsynced, legacy)) assertEquals(Refuse(ALTERNATE, a.kind), choose(shared, a))
    }

    @Test fun onlyProductionPackagesAreProduction() {
        assertTrue(LibraryPackages.isProduction("com.aragonite.alexandria"))
        assertTrue(LibraryPackages.isProduction("com.aragonite.alexandria.productionlab"))
        assertFalse(LibraryPackages.isProduction("com.aragonite.alexandria.qualification"))
        assertFalse(LibraryPackages.isProduction("com.aragonite.alexandria.qualification.test"))
    }

    @Test fun factsReadFromRealLibraries() {
        repo { _, driver -> assertEquals(LibraryFileKind.UNSYNCED_WRITER, facts(driver).kind) }
        repo { r, driver ->
            val site = r.mintSiteId()
            val f = facts(driver)
            assertEquals(site, f.legacySiteId)
            assertEquals(LibraryFileKind.LEGACY_SYNCED, f.kind)
        }
        repo { r, driver ->
            r.installStorageExtension(Registry(emptyList()), emptyList()) { _, _, _, _ -> }
            val f = facts(driver)
            assertNotNull(f.libraryId)
            assertEquals(LibraryFileKind.SHARED, f.kind)
        }
        repo { r, driver ->
            r.updateSettings { it.copy(syncEnabled = true) }
            val f = facts(driver)
            assertTrue(f.syncEnabled)
            assertNull(f.legacySiteId)
            assertEquals(LibraryFileKind.UNSYNCED_WRITER, f.kind) // switched on, never joined: nothing left the device
        }
    }

    @Test fun aFileWithoutTheWriterTablesIsUnreadable() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE something_else(id INTEGER)", 0)
        assertEquals(LibraryFileKind.UNREADABLE, facts(driver).kind)
    }

    @Test fun anUnjoinedSyncSwitchIsRetiredByActivationButALegacySiteStillRefuses() {
        repo { r, _ ->
            r.updateSettings { it.copy(syncEnabled = true) }
            r.installStorageExtension(Registry(emptyList()), emptyList(), retireUnjoinedLegacySync = true) { _, _, _, _ -> }
            assertEquals(false, r.settings().syncEnabled)
            assertTrue(r.hasSharedLibraryIdentity())
        }
        repo { r, _ ->
            r.mintSiteId()
            r.updateSettings { it.copy(syncEnabled = true) }
            kotlin.test.assertFailsWith<IllegalStateException> {
                r.installStorageExtension(Registry(emptyList()), emptyList(), retireUnjoinedLegacySync = true) { _, _, _, _ -> }
            }
            assertFalse(r.hasSharedLibraryIdentity())
        }
    }

    private fun choose(default: LibraryFileFacts, alternate: LibraryFileFacts) = ProductionLibraryResolver.choose(default, alternate)

    private fun repo(body: (NotebookRepository, JdbcSqliteDriver) -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val r = NotebookRepository.forTesting(driver)
        try { body(r, driver) } finally { r.close() }
    }

    private fun facts(driver: JdbcSqliteDriver) = LibraryFileFacts.read(object : ReadOnlyQueries {
        override fun tables(): Set<String> = driver.executeQuery(null, "SELECT name FROM sqlite_master WHERE type='table'",
            { c -> QueryResult.Value(buildSet { while (c.next().value) add(c.getString(0)!!) }) }, 0).value
        override fun firstString(sql: String): String? = driver.executeQuery(null, sql,
            { c -> QueryResult.Value(if (c.next().value) c.getString(0) else null) }, 0).value
    })
}
