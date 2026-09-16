package com.aragonite.alexandria.app.notes.recovery

import android.database.sqlite.SQLiteDatabase
import com.aragonite.alexandria.app.notes.NotebookStore
import com.aragonite.alexandria.core.format.ForestNoteRegistry
import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.Registry
import io.rhizome.sqlite.*
import kotlinx.coroutines.*
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.*

/** The live owner freezes SQLite on its writer. ZIP/hash/book I/O reads only the
 * resulting immutable private snapshot and never blocks the UI or live writer. */
internal object PublicationSnapshot {
    suspend fun write(store:NotebookStore,dir:File):LibrarySnapshot.Manifest=withContext(Dispatchers.IO) {
        val registry=Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables)
        store.withReader {LibrarySnapshot.preparePublicationRows(it,registry)}
        val snapshot=RecoveryFiles.child(dir,"snapshot.sqlite")
        store.writeDatabaseSnapshot(snapshot)
        val zip=RecoveryFiles.child(dir,"baseline.zip")
        check(zip.createNewFile())
        val manifest=SQLiteDatabase.openDatabase(snapshot.path,null,SQLiteDatabase.OPEN_READONLY,
            {throw IllegalStateException("Invalid publication snapshot")}).use {db ->
            val handle=object:SqliteHandle {
                override fun execute(sql:String,args:List<Any?>)=error("Snapshot is read-only")
                // The file is standalone and immutable; no write transaction on a read-only connection.
                override fun <T> transaction(body:()->T)=body()
                override fun <T> query(sql:String,args:List<Any?>,map:(SqliteRow)->T):List<T> =
                    db.rawQuery(sql,args.map{it?.toString()}.toTypedArray()).use {c->buildList {
                        while(c.moveToNext()) add(map(object:SqliteRow {
                            private fun index(n:String)=c.getColumnIndexOrThrow(n)
                            override fun getString(column:String)=index(column).let{if(c.isNull(it))null else c.getString(it)}
                            override fun getLong(column:String)=index(column).let{if(c.isNull(it))null else c.getLong(it)}
                            override fun getDouble(column:String)=index(column).let{if(c.isNull(it))null else c.getDouble(it)}
                            override fun getBlob(column:String)=index(column).let{if(c.isNull(it))null else c.getBlob(it)}
                        }))
                    }}
            }
            LibrarySnapshot.write(handle,registry,zip.outputStream())
        }
        FileChannel.open(zip.toPath(),WRITE).use{it.force(true)}
        FileChannel.open(dir.toPath(),READ).use{it.force(true)}
        manifest
    }
}
