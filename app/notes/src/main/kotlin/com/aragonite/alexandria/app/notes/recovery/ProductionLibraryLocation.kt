package com.aragonite.alexandria.app.notes.recovery

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.aragonite.alexandria.app.notes.caldav.KeyValueBackend
import com.aragonite.alexandria.core.format.LibraryFileFacts
import com.aragonite.alexandria.core.format.LibraryFileKind
import com.aragonite.alexandria.core.format.LibraryFileProbe
import com.aragonite.alexandria.core.format.ProductionLibraryChoice
import com.aragonite.alexandria.core.format.ProductionLibraryResolver
import com.aragonite.alexandria.core.format.StorageLocation
import java.io.File

/**
 * Where the production library lives and which file to use, decided from read-only probes before
 * anything opens a library writable. See [ProductionLibraryResolver] for the file choice.
 */
internal object ProductionLibraryLocation {
    /** Plain-prefs choice also used by the writer's All-files-access prompt. */
    const val STORAGE_PREFS = "forestnote_storage"
    const val KEY_KEEP_PRIVATE = "keep_private"
    /** Vault record: the library was last opened from external storage. Guards against reopening the
     * private copy that migration leaves behind (same identity = a clone) when access is revoked. */
    private const val POINTER_KEY = "library.location.v1"
    private const val EXTERNAL = "external"

    data class Facts(
        val externalWritable: Boolean,
        val keepPrivate: Boolean,
        val pointerExternal: Boolean,
        val default: LibraryFileFacts,
        val alternate: LibraryFileFacts,
    )

    sealed interface Plan {
        /** First run with nothing to open and no storage decision yet: ask before creating anything. */
        data object NeedsStorageChoice : Plan
        /** The library lives on external storage, which is not accessible now. */
        data object NeedsStoragePermission : Plan
        data class Use(val choice: ProductionLibraryChoice, val legacySetAside: Boolean) : Plan
    }

    fun plan(f: Facts): Plan = when {
        !f.externalWritable && f.pointerExternal -> Plan.NeedsStoragePermission
        !f.externalWritable && !f.keepPrivate && f.default.kind == LibraryFileKind.ABSENT &&
            f.alternate.kind == LibraryFileKind.ABSENT -> Plan.NeedsStorageChoice
        else -> ProductionLibraryResolver.choose(f.default, f.alternate).let {
            Plan.Use(it, legacySetAside = f.default.kind == LibraryFileKind.LEGACY_SYNCED)
        }
    }

    /** Gathered facts plus the concrete file each library name resolves to. */
    class Snapshot(val facts: Facts, private val fileFor: (String) -> File) {
        fun file(filename: String): File = fileFor(filename).canonicalFile
    }

    fun gather(app: Context, backend: KeyValueBackend): Snapshot {
        val external = StorageLocation.writableExternalDir(app)
        if (external != null) for (name in listOf(ProductionLibraryResolver.DEFAULT, ProductionLibraryResolver.ALTERNATE)) {
            val private = app.getDatabasePath(name)
            // Move ordinary libraries out to /sdcard once, as the writer always has. A legacy-synced or
            // unreadable file is never copied: it stays exactly where it is.
            if (private.exists() && !File(external, name).exists() &&
                LibraryFileProbe.probe(private).kind in setOf(LibraryFileKind.SHARED, LibraryFileKind.UNSYNCED_WRITER)
            ) StorageLocation.resolve(app, name)
        }
        // Mirrors StorageLocation.resolve: external when present, else a private file that was left in
        // place (legacy), else where a new library would be created.
        val fileFor = { name: String ->
            val private = app.getDatabasePath(name)
            when {
                external == null -> private
                File(external, name).exists() -> File(external, name)
                private.exists() -> private
                else -> File(external, name)
            }
        }
        val facts = Facts(
            externalWritable = external != null,
            keepPrivate = app.getSharedPreferences(STORAGE_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_PRIVATE, false),
            pointerExternal = backend.readStrict(POINTER_KEY) == EXTERNAL,
            default = LibraryFileProbe.probe(fileFor(ProductionLibraryResolver.DEFAULT)),
            alternate = LibraryFileProbe.probe(fileFor(ProductionLibraryResolver.ALTERNATE)),
        )
        return Snapshot(facts, fileFor)
    }

    fun keepPrivate(app: Context) =
        app.getSharedPreferences(STORAGE_PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_KEEP_PRIVATE, true).apply()

    /** Recorded after a successful open; external is sticky until the library moves deliberately. */
    fun recordOpened(backend: KeyValueBackend, file: File, app: Context) {
        val external = StorageLocation.writableExternalDir(app)?.canonicalFile
        if (external != null && file.parentFile?.canonicalFile == external && backend.readStrict(POINTER_KEY) != EXTERNAL)
            check(backend.putDurably(POINTER_KEY, EXTERNAL)) { "Library location was not durably saved" }
    }

    /** Read-only consistent copy kept before a one-way in-place activation (older schema versions allowed). */
    fun snapshotBeforeActivation(app: Context, source: File): File {
        val dir = File(app.filesDir, "library-backups").apply { mkdirs() }
        val target = File(dir, "pre-activation-${System.currentTimeMillis()}.sqlite")
        check(!target.exists())
        SQLiteDatabase.openDatabase(source.path, null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
            db.execSQL("VACUUM INTO ?", arrayOf(target.absolutePath))
        }
        check(target.length() > 0) { "Pre-activation copy is empty" }
        return target
    }
}
