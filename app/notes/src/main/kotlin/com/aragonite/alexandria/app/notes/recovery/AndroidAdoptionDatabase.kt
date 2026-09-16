package com.aragonite.alexandria.app.notes.recovery

import android.content.Context
import com.aragonite.alexandria.app.notes.NotebookStore
import com.aragonite.alexandria.app.notes.caldav.SecureCredentialsStore
import com.aragonite.alexandria.core.format.ForestNoteRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.NotebookRepository.ReservedIdentity
import com.aragonite.alexandria.core.reader.LibrarySnapshot
import com.aragonite.alexandria.core.reader.ReaderSchema
import io.rhizome.core.Registry
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.Executors

/** Called only under the recovery lease, after the old owner has closed. These
 * short-lived owners never start network/recognition or expose an editor. */
internal class AndroidAdoptionDatabase(private val context:Context,private val secrets:SecureCredentialsStore) {
    private val registry=Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables)

    fun create(stage:File,identity:ReservedIdentity,bundle:File,baseline:LibrarySnapshot.Baseline) {
        val store=NotebookStore(
            repoProvider={NotebookRepository.openRecoveryStageForQualification(context,stage,bootstrap=false)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},secureCredentials=secrets,
            qualifyReaderStorage=true,recoveryIdentity=identity)
        try {runBlocking {
            check(store.readerIdentity()==(identity.libraryId to identity.actor))
            store.withReader {LibrarySnapshot.importFresh(bundle,it,registry,baseline)}
        }} finally {store.shutdown()}
    }

    fun finish(file:File,identity:ReservedIdentity,baseline:LibrarySnapshot.Baseline) {
        val store=NotebookStore(
            repoProvider={NotebookRepository.openSelectedRecoveryForQualification(context,file,bootstrap=false)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},secureCredentials=secrets,
            qualifyReaderStorage=true)
        try {runBlocking {
            check(store.readerIdentity()==(identity.libraryId to identity.actor))
            store.withReader {LibrarySnapshot.finishAdoption(it,baseline)}
        }} finally {store.shutdown()}
    }
}
