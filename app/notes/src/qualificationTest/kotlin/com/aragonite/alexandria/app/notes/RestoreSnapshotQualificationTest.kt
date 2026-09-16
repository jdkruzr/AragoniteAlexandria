package com.aragonite.alexandria.app.notes

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.*
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.ink.StrokePoint
import com.aragonite.alexandria.core.reader.*
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.recovery.*
import io.rhizome.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Native SQLite/ZIP/ink qualification only. All databases are newly created;
 * never selects a library, changes the interactive workspace, or contacts a server. */
class RestoreSnapshotQualificationTest {
    @Test fun nativeAdoptionRetriesEveryLocalHandoffWithoutMergingDisplacedInk()=runBlocking<Unit>{
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val suffix=UUID.randomUUID().toString().take(20)
        val root=File(context.cacheDir,"adoption-$suffix").apply{check(mkdirs())}
        val publisherName="publisher-$suffix"
        val publisherFile=context.getDatabasePath("reader-qualification-$publisherName.db")
        val secrets=SecureCredentialsStore(EncryptedPrefsCredentialsBackend(context))
        val writer=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val registry=Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables)
        val kept=Stroke(id=Ulid.generate(),points=listOf(StrokePoint(40,50,600,0)))
        val bundle=File(root,"baseline.zip")
        try {
            val publisher=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,publisherName)},
                executor=Executors.newSingleThreadExecutor(),poster={it.run()},secureCredentials=secrets,qualifyReaderStorage=true)
            val publisherActor=publisher.readerIdentity().second
            publisher.save(kept)
            publisher.shutdown()
            val baseline=withContext(writer) {
                SQLiteDatabase.openDatabase(publisherFile.path,null,SQLiteDatabase.OPEN_READWRITE).use {native ->
                    val db=WriterUpgradeQualification.Handle(native)
                    val s=ReaderStorage.openExperimental(db,writer,publisherActor,ForestNoteRegistry.registry)
                    db.execute("CREATE TABLE alexandria_restored_snapshot(id INTEGER PRIMARY KEY CHECK(id=0),version INTEGER NOT NULL)")
                    db.execute("INSERT INTO alexandria_restored_snapshot VALUES(0,1)")
                    LibrarySnapshot.preparePublicationRows(s,registry)
                    val manifest=LibrarySnapshot.write(db,registry,bundle.outputStream())
                    LibrarySnapshot.Baseline("c".repeat(64),LibrarySnapshot.hash(bundle),publisherActor,manifest.highWater,
                        db.query("SELECT count(*) AS n FROM rhizome_row_meta"){it.getLong("n")!!}.single())
                }
            }
            for((index,checkpoint) in listOf("adoption-staged","adoption-acknowledged","adoption-selected","adoption-ready").withIndex()) {
                val name="adopt-$index-$suffix"
                val source=context.getDatabasePath("reader-qualification-$name.db").canonicalFile
                val requestId=assetDigest("$index-$suffix".toByteArray())
                val attempt="adopt-${requestId.take(32)}"
                val ownedDir=File(context.filesDir,"reader-recovery/$attempt")
                val owner=StorageOwnerQueue()
                val store=NotebookStore.createOwned(owner,repoProvider={NotebookRepository.openIsolatedQualification(context,name)},
                    poster={it.run()},secureCredentials=secrets,qualifyReaderStorage=true)
                try {
                    val identity=store.readerIdentity()
                    val discarded=Stroke(id=Ulid.generate(),points=listOf(StrokePoint(200,300,900,0)))
                    store.save(discarded)
                    val target=ReplicaCredentialScope("https://restore-fixture.invalid","author",identity.first,identity.second)
                    val key=secrets.replicas.prepareEnrollment(target)
                    secrets.replicas.markEnrolled(target,key.tokenHash)
                    val policy=ReplicaSyncPolicy(enabled=index%2==0,minutes=5)
                    secrets.replicas.saveSyncPolicy(identity.first,identity.second,policy)
                    val selections=SelectedLibraryStore(EncryptedPrefsCredentialsBackend(context),name)
                    val adoption=AndroidAdoptionDatabase(context,secrets)
                    var acknowledged:Pair<String,String>?=null
                    var replies=0
                    val acknowledge:suspend (String,String)->LibrarySnapshot.Baseline={actor,hash ->
                        // The HTTP protocol has separate real-server tests; this
                        // fixture interrupts Android's actual files/vault/pointer.
                        val pair=actor to hash
                        acknowledged?.let {assertEquals(it,pair)}
                        acknowledged=pair;replies++;baseline
                    }
                    var interrupted=false
                    try {
                        LibraryRecoveryCoordinator.forQualification(context,owner,secrets).adopt(
                            source,attempt,bundle,baseline,target,selections,null,store,
                            adoption::create,adoption::finish,acknowledge) {
                            if(it==checkpoint) {interrupted=true;error("Synthetic process boundary")}
                        }
                    } catch(e:IllegalStateException) {if(!interrupted) throw e}
                    assertTrue(interrupted)
                    assertTrue(store.isClosingForReplacement)
                    if(checkpoint in setOf("adoption-staged","adoption-acknowledged")) assertNull(selections.read())
                    else assertNotNull(selections.read())
                    val previous=RestoreSyncJournal.Request(requestId,false,source.path,null,target,baseline)
                    val next=LibraryRecoveryCoordinator.forQualification(context,StorageOwnerQueue(),secrets)
                        .supersedeAdoption(previous,baseline.copy(generation="d".repeat(64)),selections,null)
                    assertEquals(selections.read(),next.selected)
                    if(next.selected==null) {assertEquals(source.path,next.source);assertEquals(target,next.target)}
                    else {
                        assertEquals(File(ownedDir,"working.forestnote").canonicalPath,next.source)
                        assertEquals(next.selected!!.identity.actor,next.target.replica)
                        assertEquals(policy,secrets.replicas.syncPolicy(next.target.library,next.target.replica))
                    }
                    // A new owner queue models restart after the failed-close fence.
                    val resumed=LibraryRecoveryCoordinator.forQualification(context,StorageOwnerQueue(),secrets).adopt(
                        source,attempt,bundle,baseline,target,selections,null,null,
                        adoption::create,adoption::finish,acknowledge)
                    assertEquals(resumed,selections.read())
                    assertNotEquals(identity.second,resumed.identity.actor)
                    assertEquals(policy,secrets.replicas.syncPolicy(resumed.identity.libraryId,resumed.identity.actor))
                    assertEquals(if(checkpoint=="adoption-staged")1 else 2,replies)
                    withContext(writer) {
                        SQLiteDatabase.openDatabase(File(ownedDir,"working.forestnote").path,null,SQLiteDatabase.OPEN_READONLY).use {native ->
                            val db=WriterUpgradeQualification.Handle(native)
                            assertEquals(listOf(kept.id),db.query("SELECT id FROM stroke"){it.getString("id")})
                            assertTrue(db.query("SELECT 1 FROM rhizome_outbox"){true}.isEmpty())
                            assertTrue(db.query("SELECT 1 FROM sqlite_master WHERE name='alexandria_restored_snapshot'"){true}.isEmpty())
                            assertEquals(resumed.identity.actor,db.query("SELECT site_id FROM rhizome_sync_state WHERE id=0"){it.getString("site_id")}.single())
                        }
                        SQLiteDatabase.openDatabase(File(ownedDir,"archive.forestnote").path,null,SQLiteDatabase.OPEN_READONLY).use {native ->
                            val db=WriterUpgradeQualification.Handle(native)
                            assertEquals(listOf(discarded.id),db.query("SELECT id FROM stroke"){it.getString("id")})
                        }
                    }
                } finally {
                    store.shutdown();context.deleteDatabase(source.name)
                    // Exact directory created by this test; never a shared root.
                    ownedDir.deleteRecursively()
                }
            }
        } finally {writer.close();context.deleteDatabase(publisherFile.name);root.deleteRecursively()}
    }

    @Test fun nativeSnapshotPreservesActualWriterAndReaderInkAndRemovesFenceOnlyAfterAdoption()=runBlocking<Unit>{
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="restore-wire-"+UUID.randomUUID().toString().take(20)
        val source=context.getDatabasePath("reader-qualification-$name.db")
        val root=File(context.cacheDir,name).apply{check(mkdirs())}
        val writer=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val registry=Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables)
        val actor="0000000000000000000000000A";val fresh="0000000000000000000000000B"
        try {withContext(writer){
            check(!source.exists())
            val ink=Stroke(id="0000000000000000000000000S",points=listOf(StrokePoint(100,100,700,0),StrokePoint(200,200,900,1)),penWidthMin=7,penWidthMax=35)
            val repository=NotebookRepository.openIsolatedQualification(context,name)
            try{repository.saveStroke(ink)}finally{repository.close()}
            SQLiteDatabase.openDatabase(source.path,null,SQLiteDatabase.OPEN_READWRITE).use{native->
                val db=WriterUpgradeQualification.Handle(native)
                // Copy only actual current DDL, before reader installation; no row data.
                val schema=db.query("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' AND name<>'android_metadata' ORDER BY CASE type WHEN 'table' THEN 0 WHEN 'view' THEN 1 ELSE 2 END"){it.getString("sql")!!}
                val s=ReaderStorage.openExperimental(db,writer,actor,ForestNoteRegistry.registry)
                db.execute("CREATE TABLE alexandria_restored_snapshot(id INTEGER PRIMARY KEY CHECK(id=0),version INTEGER NOT NULL)");db.execute("INSERT INTO alexandria_restored_snapshot VALUES(0,1)")
                LibrarySnapshot.preparePublicationRows(s,registry)
                val bytes=LibraryBackupQualificationTest().fixture();val descriptor=AssetDescriptor(assetDigest(bytes),bytes.size.toLong())
                s.assets.stage(descriptor);s.assets.writeChunk(descriptor.id,0,bytes,assetDigest(bytes));s.assets.complete(descriptor.id)
                s.books.publishVerified("book",BookRecord(descriptor.id,descriptor.byteLength,"application/epub+zip",VersionedJson("""{"version":1,"title":"Native Restore"}""")))
                val anchor=VersionedJson("""{"version":1,"section":0,"start":0,"end":4,"quote":"text","prefix":"","suffix":""}""")
                s.edits.createAnnotation("create","annotation",descriptor.id,"session",anchor,10000,3000)
                s.edits.appendStroke("ink","session",ReaderInkCodec.encode(ink));s.edits.finish("finish","session")
                val zip=File(root,"snapshot.zip");val manifest=LibrarySnapshot.write(db,registry,zip.outputStream())
                val count=db.query("SELECT count(*) AS n FROM rhizome_row_meta"){it.getLong("n")!!}.single()
                val baseline=LibrarySnapshot.Baseline("a".repeat(64),LibrarySnapshot.hash(zip),actor,manifest.highWater,count)
                SQLiteDatabase.openOrCreateDatabase(File(root,"fresh.sqlite"),null).use{target->
                    val dest=WriterUpgradeQualification.Handle(target);schema.forEach{dest.execute(it)}
                    val adopted=ReaderStorage.openExperimental(dest,writer,fresh,ForestNoteRegistry.registry)
                    LibrarySnapshot.importFresh(zip,adopted,registry,baseline)
                    assertEquals(1,dest.query("SELECT id FROM stroke"){it.getString("id")}.size)
                    assertArrayEquals(db.query("SELECT points FROM stroke"){it.getBlob("points")!!}.single(),dest.query("SELECT points FROM stroke"){it.getBlob("points")!!}.single())
                    assertEquals(s.projections.read("annotation")!!.inputHash,adopted.projections.read("annotation")!!.inputHash)
                    assertArrayEquals(bytes,adopted.assets.readChunk(descriptor.id,0).bytes)
                    assertTrue(dest.query("SELECT 1 FROM sqlite_master WHERE name='alexandria_restored_snapshot'"){true}.isNotEmpty())
                    assertNull(dest.query("SELECT site_id FROM rhizome_sync_state WHERE id=0"){it.getString("site_id")}.single())
                    LibrarySnapshot.finishAdoption(dest,fresh,baseline)
                    assertTrue(dest.query("SELECT 1 FROM sqlite_master WHERE name='alexandria_restored_snapshot'"){true}.isEmpty())
                    assertTrue(dest.query("SELECT 1 FROM rhizome_outbox"){true}.isEmpty())
                    assertEquals(fresh,dest.query("SELECT site_id FROM rhizome_sync_state WHERE id=0"){it.getString("site_id")}.single())
                }
            }
        }}finally{writer.close();context.deleteDatabase(source.name);root.deleteRecursively()}
    }
}
