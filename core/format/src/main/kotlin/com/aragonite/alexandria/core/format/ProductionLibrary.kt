package com.aragonite.alexandria.core.format

/** Package identities, and which library entry points each one may use. */
object LibraryPackages {
    const val PRODUCTION = "com.aragonite.alexandria"
    /** Production-shaped rehearsal package with its own `/sdcard` folder ([StorageLocation]). */
    const val PRODUCTION_LAB = "$PRODUCTION.productionlab"
    const val QUALIFICATION = "$PRODUCTION.qualification"

    fun isProduction(packageName: String) = packageName == PRODUCTION || packageName == PRODUCTION_LAB
}

/** The minimal read-only SQL surface [LibraryFileFacts.read] needs; Android and JDBC both adapt to it. */
interface ReadOnlyQueries {
    fun tables(): Set<String>
    /** First column of the first row, or null when there is no row or the value is NULL. */
    fun firstString(sql: String): String?
}

/**
 * What a READ-ONLY look at a library file found. Production decides which file to open from these
 * facts before anything opens a library writable: every writable open migrates and bootstraps, and a
 * legacy-synced file must stay byte-for-byte untouched.
 */
data class LibraryFileFacts(
    val exists: Boolean,
    val readable: Boolean,
    /** `forestnote_library_identity.library_id`: present once the shared storage extension is installed. */
    val libraryId: String? = null,
    /** Legacy ForestNote sync site (Rhizome or pre-Rhizome sync state). Non-null = synced the old way. */
    val legacySiteId: String? = null,
    /** Stored `Settings.syncEnabled`: sync switched on, possibly never joined. */
    val syncEnabled: Boolean = false,
) {
    companion object {
        val ABSENT = LibraryFileFacts(exists = false, readable = false)
        val UNREADABLE = LibraryFileFacts(exists = true, readable = false)

        fun read(db: ReadOnlyQueries): LibraryFileFacts {
            val tables = db.tables()
            // A file without the writer's core tables is not a library we may open or replace.
            if ("app_state" !in tables || "notebook" !in tables) return UNREADABLE
            val libraryId = if ("forestnote_library_identity" in tables)
                db.firstString("SELECT library_id FROM forestnote_library_identity WHERE id=0") else null
            val site = (if ("rhizome_sync_state" in tables)
                db.firstString("SELECT site_id FROM rhizome_sync_state WHERE id=0") else null)
                ?: if ("sync_state" in tables) db.firstString("SELECT site_id FROM sync_state WHERE id=0") else null
            val settings = db.firstString("SELECT settings_json FROM app_state WHERE id=0")?.let {
                runCatching { Settings.json.decodeFromString(Settings.serializer(), it) }.getOrNull()
            }
            return LibraryFileFacts(true, true, libraryId, site, settings?.syncEnabled == true)
        }
    }

    val kind: LibraryFileKind get() = when {
        !exists -> LibraryFileKind.ABSENT
        !readable -> LibraryFileKind.UNREADABLE
        libraryId != null -> LibraryFileKind.SHARED
        legacySiteId != null -> LibraryFileKind.LEGACY_SYNCED
        else -> LibraryFileKind.UNSYNCED_WRITER
    }
}

enum class LibraryFileKind { ABSENT, UNREADABLE, SHARED, UNSYNCED_WRITER, LEGACY_SYNCED }

/** Which production library file to use, and how. */
sealed interface ProductionLibraryChoice {
    val filename: String
    /** An activated shared library. */
    data class Open(override val filename: String) : ProductionLibraryChoice
    /** A never-synced writer-only library; installing shared storage is additive (and one-way). */
    data class Activate(override val filename: String) : ProductionLibraryChoice
    /** Create a new library; [setAside] names a legacy-synced file that stays untouched beside it. */
    data class Create(override val filename: String, val setAside: String? = null) : ProductionLibraryChoice
    /** Never open or replace this file automatically. */
    data class Refuse(override val filename: String, val kind: LibraryFileKind) : ProductionLibraryChoice
}

/**
 * Pure choice of the production library file in one directory. A legacy-synced `default.forestnote`
 * is never renamed (a database and its `-wal`/`-shm`/`-journal` sidecars cannot be moved atomically),
 * so the replacement library is [ALTERNATE] beside it. Derived only from the files, so a reinstall
 * that lost private state reaches the same answer.
 */
object ProductionLibraryResolver {
    const val DEFAULT = "default.forestnote"
    const val ALTERNATE = "alexandria.forestnote"

    fun choose(default: LibraryFileFacts, alternate: LibraryFileFacts): ProductionLibraryChoice =
        when (alternate.kind) {
            LibraryFileKind.SHARED -> ProductionLibraryChoice.Open(ALTERNATE)
            // The alternate is only ever created as a shared library; anything else is not ours to touch.
            LibraryFileKind.UNREADABLE, LibraryFileKind.UNSYNCED_WRITER, LibraryFileKind.LEGACY_SYNCED ->
                ProductionLibraryChoice.Refuse(ALTERNATE, alternate.kind)
            LibraryFileKind.ABSENT -> when (default.kind) {
                LibraryFileKind.ABSENT -> ProductionLibraryChoice.Create(DEFAULT)
                LibraryFileKind.SHARED -> ProductionLibraryChoice.Open(DEFAULT)
                LibraryFileKind.UNSYNCED_WRITER -> ProductionLibraryChoice.Activate(DEFAULT)
                LibraryFileKind.LEGACY_SYNCED -> ProductionLibraryChoice.Create(ALTERNATE, setAside = DEFAULT)
                LibraryFileKind.UNREADABLE -> ProductionLibraryChoice.Refuse(DEFAULT, LibraryFileKind.UNREADABLE)
            }
        }
}
