package com.aragonite.alexandria.core.format.search

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.aragonite.alexandria.core.format.SupportSqliteHandle
import java.io.Closeable
import java.io.File

/**
 * Android home of the search index: one file per library identity under `noBackupFilesDir`, so
 * it is never backed up and a restored library (new identity) starts a fresh index. Unlike the
 * library, the index is disposable: the framework's default corruption handling (delete and
 * recreate) is exactly right, and the indexer simply rebuilds.
 */
class SearchIndexFile private constructor(private val helper: SupportSQLiteOpenHelper, val store: SearchIndexStore) : Closeable {
    override fun close() = helper.close()

    companion object {
        fun directory(context: Context) = File(context.noBackupFilesDir, "search")

        fun open(context: Context, libraryId: String): SearchIndexFile {
            val directory = directory(context).also { it.mkdirs() }
            val safe = libraryId.filter { it.isLetterOrDigit() || it == '-' }.take(80).ifEmpty { "library" }
            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(File(directory, "$safe-v${SearchIndexStore.SCHEMA_VERSION}.db").absolutePath)
                    .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    })
                    .build())
            return try {
                SearchIndexFile(helper, SearchIndexStore.open(SupportSqliteHandle(helper.writableDatabase)))
            } catch (e: Throwable) {
                runCatching { helper.close() }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
        }

        /** Removes index files for other libraries (a restore or reinstall leaves the old one). */
        fun pruneOthers(context: Context, keepLibraryId: String) {
            val keep = keepLibraryId.filter { it.isLetterOrDigit() || it == '-' }.take(80)
            directory(context).listFiles()?.filter { !it.name.startsWith("$keep-") }?.forEach { it.delete() }
        }
    }
}
