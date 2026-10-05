package com.aragonite.alexandria.app.notes.recovery

import com.aragonite.alexandria.app.notes.recovery.ProductionLibraryLocation.Facts
import com.aragonite.alexandria.app.notes.recovery.ProductionLibraryLocation.Plan
import com.aragonite.alexandria.core.format.LibraryFileFacts
import com.aragonite.alexandria.core.format.ProductionLibraryChoice
import com.aragonite.alexandria.core.format.ProductionLibraryResolver.ALTERNATE
import com.aragonite.alexandria.core.format.ProductionLibraryResolver.DEFAULT
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductionLibraryLocationTest {
    private val absent = LibraryFileFacts.ABSENT
    private val shared = LibraryFileFacts(true, true, libraryId = "01J0000000000000000000000L")
    private val legacy = LibraryFileFacts(true, true, legacySiteId = "01J0000000000000000000000S")

    private fun facts(writable: Boolean = true, keepPrivate: Boolean = false, pointerExternal: Boolean = false,
        default: LibraryFileFacts = absent, alternate: LibraryFileFacts = absent) =
        Facts(writable, keepPrivate, pointerExternal, default, alternate)

    @Test fun firstRunWithoutStorageAccessAsksBeforeCreatingAnything() =
        assertEquals(Plan.NeedsStorageChoice, ProductionLibraryLocation.plan(facts(writable = false)))

    @Test fun keepingPrivateCreatesSilently() =
        assertEquals(Plan.Use(ProductionLibraryChoice.Create(DEFAULT), false),
            ProductionLibraryLocation.plan(facts(writable = false, keepPrivate = true)))

    @Test fun aPrivateLibraryFromBeforeOpensWithoutAsking() =
        assertEquals(Plan.Use(ProductionLibraryChoice.Open(DEFAULT), false),
            ProductionLibraryLocation.plan(facts(writable = false, default = shared)))

    @Test fun anExternalLibraryNeverFallsBackToThePrivateLeftover() =
        // Migration leaves the private copy in place; reopening it after access is revoked would clone the library.
        assertEquals(Plan.NeedsStoragePermission,
            ProductionLibraryLocation.plan(facts(writable = false, pointerExternal = true, default = shared)))

    @Test fun aLegacySyncedLibraryIsReportedAsSetAside() =
        assertEquals(Plan.Use(ProductionLibraryChoice.Create(ALTERNATE, setAside = DEFAULT), true),
            ProductionLibraryLocation.plan(facts(default = legacy)))

    @Test fun theSetAsideNoticeSurvivesOnceTheNewLibraryExists() =
        assertEquals(Plan.Use(ProductionLibraryChoice.Open(ALTERNATE), true),
            ProductionLibraryLocation.plan(facts(default = legacy, alternate = shared)))
}
