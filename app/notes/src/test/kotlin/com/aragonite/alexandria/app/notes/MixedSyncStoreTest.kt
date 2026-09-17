package com.aragonite.alexandria.app.notes

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.*
import com.aragonite.alexandria.core.format.*
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager
import java.util.concurrent.Executors
import kotlin.test.*

class MixedSyncStoreTest {
    @get:Rule val temp=TemporaryFolder()
    private val backend=object:KeyValueBackend {
        val values=mutableMapOf<String,String>()
        override fun getString(key:String)=values[key]
        override fun putString(key:String,value:String) {values[key]=value}
        override fun remove(key:String) {values.remove(key)}
        override fun readStrict(key:String)=values[key]
        override fun putDurably(key:String,value:String):Boolean {values[key]=value;return true}
    }
    private val secrets=SecureCredentialsStore(backend)
    private val server="https://mixed.invalid"
    private val hash=Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables).schemaHash()
    private fun open(file:File)=NotebookStore(repoProvider={
        val exists=file.exists();val driver=JdbcSqliteDriver("jdbc:sqlite:${file.path}")
        if(exists) NotebookRepository.openExisting(driver,allowStorageExtension=true) else NotebookRepository.forTesting(driver)
    },executor=Executors.newSingleThreadExecutor(),poster={it.run()},secureCredentials=secrets,qualifyReaderStorage=true)
    private fun sql(file:File,query:String)=DriverManager.getConnection("jdbc:sqlite:${file.path}").use {c ->
        c.createStatement().use {s ->s.executeQuery(query).use {r ->buildList {while(r.next()) add((1..r.metaData.columnCount).map {r.getString(it)})}}}
    }
    private suspend fun enroll(s:NotebookStore) {
        assertEquals(EnrollmentResult.CONFIRMED,s.replicaEnrollment(EnrollmentTransport {_,_,_->EnrollmentResult.CONFIRMED})
            .approve(server,EnrollmentApproval("author","test")))
    }
    private suspend fun publish(s:NotebookStore,bytes:ByteArray):BookRecord = s.withReader {r ->
        val d=AssetDescriptor(assetDigest(bytes),bytes.size.toLong());r.assets.stage(d)
        for(i in 0 until d.chunkCount) {
            val chunk=bytes.copyOfRange((i*ASSET_CHUNK_BYTES).toInt(),minOf(bytes.size,((i+1)*ASSET_CHUNK_BYTES).toInt()))
            r.assets.writeChunk(d.id,i,chunk,assetDigest(chunk))
        }
        r.assets.complete(d.id)
        BookRecord(d.id,d.byteLength,"application/epub+zip",VersionedJson("""{"version":1,"title":"Asset fixture"}""")).also {
            r.books.publishVerified("publish-${d.id}",it)
        }
    }
    private inner class Transport:BoundedRowTransport {
        var discovery:CapabilityOutcome=CapabilityOutcome.Available(SyncCapabilities(1,setOf("bounded-rows-v1","assets-v1"),
            setOf(hash),RowLimits(),AssetLimits(ASSET_CHUNK_BYTES,ASSET_PAGE_ENTRIES)))
        val requests=mutableListOf<SyncRequest>()
        var block:suspend ()->Unit={}
        var incoming:List<WireOp> = emptyList()
        var hasMore=false
        var cursor=42L
        override suspend fun capabilities()=discovery
        override suspend fun post(request:SyncRequest):SyncOutcome=error("No legacy post")
        override suspend fun postBounded(request:SyncRequest,limits:RowLimits):SyncOutcome {
            requests+=request;block()
            return SyncOutcome.Ok(SyncResponse(acceptedThrough=request.ops.maxOfOrNull {it.opSeq} ?: 0,cursor=cursor,ops=incoming,hasMore=hasMore))
        }
    }
    @Test fun openingStatusDoesNotEnrollActivateOrWriteAndTracksTheSameOwner()=runBlocking<Unit> {
        val file=File(temp.root,"status.db");val s=open(file);val t=Transport()
        try {
            val identity=s.readerIdentity()
            val credentials=backend.values.toMap()
            val before=sql(file,"SELECT * FROM rhizome_outbox")
            repeat(3) {
                assertEquals(ForegroundSyncStatus.NotConfigured,s.sharedSyncControls.status.first())
                assertFalse(s.sharedSyncControls.retry())
            }
            val coordinator=s.mixedSyncForQualification({_,_->t})
            assertEquals(ForegroundSyncStatus.NotConfigured,s.sharedSyncControls.status.first())
            val driver=coordinator.foregroundFor(server,"author")
            assertSame(driver,s.foregroundSyncForQualification(server,"author"))
            assertEquals(ForegroundSyncStatus.Paused,s.sharedSyncControls.status.first())
            assertFalse(s.sharedSyncControls.retry())
            assertTrue(t.requests.isEmpty());assertEquals(credentials,backend.values)
            assertEquals(identity,s.readerIdentity());assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
            assertEquals(listOf(listOf(null,"0")),sql(file,"SELECT site_id,cursor FROM rhizome_sync_state"))
        } finally {s.shutdown()}
        assertEquals(ForegroundSyncStatus.Closed,s.sharedSyncControls.status.first());assertFalse(s.sharedSyncControls.retry())
    }

    @Test fun historyReadsUseTheSameOwnerWithoutNetworkOrPrivateWrites()=runBlocking<Unit> {
        val file=File(temp.root,"history.db");val s=open(file)
        try {
            val identity=s.readerIdentity()
            publish(s,"history-book".toByteArray())
            val before=sql(file,"SELECT * FROM rhizome_outbox")
            val privateBefore=backend.values.toMap()
            val one=s.syncHistorySnapshot();val two=s.syncHistorySnapshot()
            assertEquals(one,two);assertTrue(one.readerChanges>0)
            assertFalse(one.transportActivated);assertFalse(one.initialPullComplete)
            assertEquals(ForegroundSyncStatus.NotConfigured,s.sharedSyncControls.status.first())
            assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
            assertEquals(identity,s.readerIdentity());assertEquals(privateBefore,backend.values)
        } finally {s.shutdown()}
        assertFails {s.syncHistorySnapshot()}
    }

    @Test fun bookTransferObservationIsBoundedReadOnlyAndBoundToSelectedServer()=runBlocking<Unit> {
        val file=File(temp.root,"book-status.db");val s=open(file)
        try {
            val identity=s.readerIdentity()
            val books=(0 until 23).map {publish(s,"book-$it".toByteArray())}.sortedBy {it.id}
            s.withReader {it.setDeleted("trash",LifecycleTarget.BOOK,books.first().id,true)}
            val before=sql(file,"SELECT * FROM rhizome_outbox");val privateBefore=backend.values.toMap()
            val first=s.bookTransferPage();val second=s.bookTransferPage(first.next)
            assertEquals(20,first.books.size);assertEquals(3,second.books.size);assertNull(second.next)
            assertEquals(books.map {it.id},(first.books+second.books).map {it.book.book.id})
            assertTrue(first.books.first().book.deleted)
            assertTrue((first.books+second.books).all {it.book.contentReady && it.transfer==null})
            assertFalse(first.connected)
            assertFalse(s.retryBookTransfer(books.first().id))
            assertTrue(sql(file,"SELECT name FROM sqlite_master WHERE name='rhizome_transfer_job'").isEmpty())
            assertEquals(privateBefore,backend.values);assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
            enroll(s)
            val correct=readerTransferScope(server,"author",identity.first)
            val wrong=readerTransferScope("https://other.invalid","author",identity.first)
            val descriptor=AssetDescriptor(books.first().id,books.first().byteLength)
            s.withReader {r ->
                val q=r.transferQueue(wrong)
                q.discover(listOf(TransferJob(descriptor,TransferDirection.UPLOAD)),q.schedule())
                q.save(TransferJob(descriptor,TransferDirection.UPLOAD,TransferPhase.READY,serverReady=true,checkedAt=12))
            }
            assertNull(s.bookTransferPage().books.first().transfer)
            val scopes=sql(file,"SELECT scope FROM rhizome_transfer_schedule")
            assertEquals(listOf(listOf(wrong)),scopes) // Observation did not create the selected queue.
            s.withReader {r ->
                val q=r.transferQueue(correct)
                q.discover(listOf(TransferJob(descriptor,TransferDirection.UPLOAD)),q.schedule())
            }
            val current=s.bookTransferPage().books.first()
            assertEquals(TransferPhase.QUEUED,current.transfer!!.phase)
            assertTrue(current.book.contentReady) // Actual asset readiness, not the queue's stale false.
            assertFalse(current.transfer!!.serverReady)
            assertEquals(identity,s.readerIdentity())
        } finally {s.shutdown()}
    }

    @Test fun privateAndCapabilityRefusalsDoNotActivateOrTouchHistory()=runBlocking<Unit> {
        val file=File(temp.root,"gate.db");val s=open(file);val t=Transport()
        try {
            s.save(Stroke(points=listOf(StrokePoint(1,2,500,0))));s.readerIdentity()
            val before=sql(file,"SELECT * FROM rhizome_outbox")
            val c=s.mixedSyncForQualification({_,_->t})
            assertIs<MixedSyncOutcome.NotReady>(c.exchange(server,"author"));assertTrue(t.requests.isEmpty())
            enroll(s)
            for(caps in listOf(CapabilityOutcome.Legacy,CapabilityOutcome.HttpError(401),
                CapabilityOutcome.Available(SyncCapabilities(1,setOf("bounded-rows-v1"),setOf("wrong"),RowLimits())))) {
                t.discovery=caps
                assertIs<RowExchange.Stopped>(assertIs<MixedSyncOutcome.Exchanged>(c.exchange(server,"author")).page)
                assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
                assertEquals(listOf(listOf(null,"0")),sql(file,"SELECT site_id,cursor FROM rhizome_sync_state"))
            }
            assertIs<MixedSyncOutcome.NotReady>(c.exchange("https://other.invalid","author"));assertTrue(t.requests.isEmpty())
        } finally {s.shutdown()}
    }

    @Test fun foregroundOwnerAutomaticallyDrainsCommittedInkAndPausedImports()=runBlocking<Unit> {
        val file=File(temp.root,"foreground.db");val s=open(file)
        val remote=open(File(temp.root,"foreground-remote.db"));val t=Transport()
        suspend fun settled(d:ForegroundSyncDriver) = withTimeout(8000) {
            while(d.status.value !is ForegroundSyncStatus.Waiting || sql(file,"SELECT * FROM rhizome_outbox").isNotEmpty()) delay(10)
        }
        try {
            enroll(s);val access=remote.withReader {it.assets}
            s.mixedSyncForQualification({_,_->t},assetTransport={_,_->access},policy=TransferPolicy(pollMillis=30_000))
            val d=s.foregroundSyncForQualification(server,"author")
            assertSame(d,s.foregroundSyncForQualification(server,"author"))
            assertFailsWith<IllegalStateException> {s.foregroundSyncForQualification("https://other.invalid","author")}
            s.resumeReaderWork();delay(50);assertTrue(t.requests.isEmpty())
            d.online(true);settled(d)
            val ink=Stroke(points=listOf(StrokePoint(81,82,500,0)))
            s.save(ink);s.readerIdentity();settled(d)
            assertTrue(t.requests.any {r ->r.ops.any {it.pk==ink.id}})
            s.pauseReaderWork()
            withTimeout(3000) {while(d.status.value!=ForegroundSyncStatus.Paused) delay(10)}
            val count=t.requests.size
            val book=publish(s,ByteArray(ASSET_CHUNK_BYTES*2+11) {it.toByte()})
            delay(100);assertEquals(count,t.requests.size)
            assertTrue(sql(file,"SELECT * FROM rhizome_outbox").isNotEmpty())
            s.resumeReaderWork()
            withTimeout(8000) {
                while(true) {
                    val ready=try {access.describe(book.id).state==AssetState.READY}
                        catch(e:AssetException) {if(e.status!=404) throw e;false}
                    if(ready) break
                    delay(10)
                }
            }
            settled(d);assertTrue(t.requests.any {r ->r.ops.any {it.table=="reader_book"}})
            s.shutdown();assertEquals(ForegroundSyncStatus.Closed,d.status.value)
        } finally {s.shutdown();remote.shutdown()}
    }
    @Test fun pullFirstJoinKeepsOfflineVersionsAndReopensWithoutRebackfill()=runBlocking<Unit> {
        val file=File(temp.root,"join.db");val s=open(file);val t=Transport();val identity=s.readerIdentity()
        try {
            s.save(Stroke(points=listOf(StrokePoint(1,2,500,0))))
            s.withReader {it.setDeleted("delete",LifecycleTarget.BOOK,"a".repeat(64),true)}
            val before=sql(file,"SELECT * FROM rhizome_outbox")
            enroll(s);val c=s.mixedSyncForQualification({_,_->t},RowLimits(maxOps=2))
            assertTrue(assertIs<RowExchange.Page>(assertIs<MixedSyncOutcome.Exchanged>(c.exchange(server,"author")).page).hasMore)
            assertTrue(t.requests.single().ops.isEmpty())
            assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox WHERE op_seq<=2"))
            repeat(4) {c.exchange(server,"author")}
            assertTrue(sql(file,"SELECT * FROM rhizome_outbox").isEmpty())
            assertTrue(t.requests.all {it.ops.size<=2})
            assertFailsWith<IllegalStateException> {s.syncLocalStore().pendingOps()}
        } finally {s.shutdown()}
        val next=open(file)
        try {
            assertEquals(identity,next.readerIdentity())
            val c=next.mixedSyncForQualification({_,_->t});c.exchange(server,"author")
            assertTrue(t.requests.last().ops.isEmpty());assertTrue(sql(file,"SELECT * FROM rhizome_outbox").isEmpty())
        } finally {next.shutdown()}
    }
    @Test fun populatedLibraryJoinMergesAcrossInterruptedPullWithoutReauthoringServerRows()=runBlocking<Unit> {
        val file=File(temp.root,"populated-join.db")
        val remoteFile=File(temp.root,"populated-server.db")
        var local=open(file);val remote=open(remoteFile)
        val serverTransport=Transport();val joinTransport=Transport()
        val localInk=Stroke(points=listOf(StrokePoint(11,12,500,0)))
        val serverInk=Stroke(points=listOf(StrokePoint(21,22,600,0)))
        try {
            local.save(localInk);remote.save(serverInk)
            val localBook=publish(local,"local-only-book".toByteArray())
            val sharedBook=publish(local,"same-book-on-both".toByteArray())
            publish(remote,"same-book-on-both".toByteArray())
            val serverBook=publish(remote,"server-only-book".toByteArray())
            val identity=local.readerIdentity()
            val localHistory=sql(file,"SELECT * FROM rhizome_outbox ORDER BY op_seq")

            // Obtain real writer/reader envelopes from another application owner.
            enroll(remote)
            val producer=remote.mixedSyncForQualification({_,_->serverTransport})
            repeat(3) {producer.exchange(server,"author")}
            val serverOps=serverTransport.requests.flatMap {it.ops}
            assertTrue(serverOps.any {it.pk==serverInk.id})
            val pages=serverOps.chunked(2);assertTrue(pages.size>1)

            enroll(local)
            // Enrollment authorizes the device; it neither exchanges nor replaces content.
            assertEquals(localHistory,sql(file,"SELECT * FROM rhizome_outbox ORDER BY op_seq"))
            assertTrue(joinTransport.requests.isEmpty())
            joinTransport.incoming=pages.first();joinTransport.hasMore=true;joinTransport.cursor=1
            local.mixedSyncForQualification({_,_->joinTransport}).exchange(server,"author")
            assertTrue(joinTransport.requests.single().ops.isEmpty())
            assertFalse(local.syncHistorySnapshot().initialPullComplete)
            assertEquals(localHistory,sql(file,"SELECT * FROM rhizome_outbox ORDER BY op_seq"))

            // Restart during the initial pull, then keep writing before it finishes.
            local.shutdown();local=open(file)
            assertEquals(identity,local.readerIdentity())
            val duringJoin=Stroke(points=listOf(StrokePoint(31,32,700,0)))
            local.save(duringJoin);local.readerIdentity()
            val offlineHistory=sql(file,"SELECT * FROM rhizome_outbox ORDER BY op_seq")
            val consumer=local.mixedSyncForQualification({_,_->joinTransport})
            for(index in 1 until pages.size) {
                joinTransport.incoming=pages[index]
                joinTransport.cursor=(index+1).toLong()
                joinTransport.hasMore=index<pages.lastIndex
                consumer.exchange(server,"author")
                assertTrue(joinTransport.requests.last().ops.isEmpty())
            }
            assertEquals(1L,joinTransport.requests[1].cursor)
            assertTrue(local.syncHistorySnapshot().initialPullComplete)
            // Join may append previously untracked notebook/page rows, not rewrite queued edits.
            assertEquals(offlineHistory,sql(file,"SELECT * FROM rhizome_outbox ORDER BY op_seq LIMIT ${offlineHistory.size}"))
            assertEquals(setOf(localInk.id,serverInk.id,duringJoin.id),
                sql(file,"SELECT id FROM stroke").map {it.single()}.toSet())
            // Reader receipts materialize off the sync path, through the foreground worker.
            local.resumeReaderWork()
            withTimeout(5000) {while(sql(file,"SELECT id FROM reader_book").size!=3) delay(10)}
            assertEquals(setOf(localBook.id,sharedBook.id,serverBook.id),
                sql(file,"SELECT id FROM reader_book").map {it.single()}.toSet())
            assertEquals(2,sql(file,"SELECT id FROM notebook").size)

            joinTransport.incoming=emptyList()
            repeat(3) {consumer.exchange(server,"author")}
            val uploads=joinTransport.requests.flatMap {it.ops}
            assertTrue(uploads.any {it.pk==localInk.id})
            assertTrue(uploads.any {it.pk==duringJoin.id})
            assertTrue(uploads.any {it.pk==localBook.id})
            assertTrue(uploads.none {it.pk==serverInk.id || it.pk==serverBook.id})
            val remoteOnlyKeys=serverOps.filter {it.pk!=sharedBook.id}.map {it.table to it.pk}.toSet()
            assertTrue(uploads.none {(it.table to it.pk) in remoteOnlyKeys})
            assertTrue(uploads.all {it.siteId==identity.second})
            assertTrue(sql(file,"SELECT * FROM rhizome_outbox").isEmpty())

            // Deliver the uploaded local content back to the other owner: both converge.
            serverTransport.incoming=uploads
            producer.exchange(server,"author")
            remote.resumeReaderWork()
            withTimeout(5000) {while(sql(remoteFile,"SELECT id FROM reader_book").size!=3) delay(10)}
            for(table in listOf("notebook","page","stroke","reader_book")) {
                assertEquals(sql(file,"SELECT id FROM $table ORDER BY id"),
                    sql(remoteFile,"SELECT id FROM $table ORDER BY id"))
            }
            local.shutdown();local=open(file)
            local.mixedSyncForQualification({_,_->joinTransport}).exchange(server,"author")
            assertTrue(joinTransport.requests.last().ops.isEmpty())
            assertEquals(identity,local.readerIdentity())
        } finally {local.shutdown();remote.shutdown()}
    }

    @Test fun networkWaitDoesNotBlockInkAndShutdownDiscardsLateResponse()=runBlocking<Unit> {
        val file=File(temp.root,"close.db");val s=open(file);val t=Transport();enroll(s)
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        t.block={entered.complete(Unit);withContext(NonCancellable) {release.await()}}
        val request=async {s.mixedSyncForQualification({_,_->t}).exchange(server,"author")}
        entered.await()
        s.save(Stroke(points=listOf(StrokePoint(7,8,500,0))))
        withTimeout(3000) {s.readerIdentity()}
        val before=sql(file,"SELECT * FROM rhizome_outbox")
        val closed=s.shutdownAsync();assertFalse(closed.isDone)
        release.complete(Unit)
        assertFailsWith<CancellationException> {request.await()}
        withContext(Dispatchers.IO) {closed.get(5,java.util.concurrent.TimeUnit.SECONDS)}
        assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
        assertEquals(listOf(listOf("0")),sql(file,"SELECT cursor FROM rhizome_sync_state"))
    }

    @Test fun foregroundPauseAndShutdownJoinSlowRequestWithoutLosingAcceptedInk()=runBlocking<Unit> {
        val file=File(temp.root,"foreground-close.db");val s=open(file);val t=Transport();enroll(s)
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        t.block={entered.complete(Unit);withContext(NonCancellable) {release.await()}}
        try {
            s.mixedSyncForQualification({_,_->t})
            val d=s.foregroundSyncForQualification(server,"author")
            d.online(true);s.resumeReaderWork();withTimeout(5000) {entered.await()}
            s.save(Stroke(points=listOf(StrokePoint(91,92,500,0))));withTimeout(2000) {s.readerIdentity()}
            val before=sql(file,"SELECT * FROM rhizome_outbox")
            repeat(50) {s.pauseReaderWork();s.resumeReaderWork()}
            delay(100);assertEquals(1,t.requests.size)
            val closed=s.shutdownAsync();delay(50);assertFalse(closed.isDone)
            release.complete(Unit)
            withContext(Dispatchers.IO) {closed.get(5,java.util.concurrent.TimeUnit.SECONDS)}
            assertEquals(ForegroundSyncStatus.Closed,d.status.value)
            assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
            assertEquals(listOf(listOf("0")),sql(file,"SELECT cursor FROM rhizome_sync_state"))
        } finally {release.complete(Unit);s.shutdown()}
    }

    @Test fun writerHookFailureRollsBackReceiptAckAndProvenanceTogether()=runBlocking<Unit> {
        val file=File(temp.root,"atomic.db");val s=open(file);val t=Transport()
        fun execute(sql:String) {DriverManager.getConnection("jdbc:sqlite:${file.path}").use {c ->c.createStatement().use {it.execute(sql)}}}
        try {
            enroll(s);val c=s.mixedSyncForQualification({_,_->t})
            repeat(3) {c.exchange(server,"author")}
            val notebook=t.requests.flatMap {it.ops}.first {it.table=="notebook"}
            t.incoming=listOf(notebook.copy(siteId="01ARZ3NDEKTSV4RRFFQ69G5FAV",opSeq=10,opTs=4_000_000_000_000))
            s.save(Stroke(points=listOf(StrokePoint(1,2,500,0))));s.readerIdentity()
            val before=sql(file,"SELECT * FROM rhizome_outbox")
            val versions=sql(file,"SELECT * FROM rhizome_row_meta ORDER BY tbl,pk")
            execute("CREATE TRIGGER fail_hook BEFORE UPDATE OF modified_at ON notebook BEGIN SELECT RAISE(ABORT,'fixture disk failure'); END")
            assertFails {c.exchange(server,"author")}
            assertEquals(before,sql(file,"SELECT * FROM rhizome_outbox"))
            assertEquals(versions,sql(file,"SELECT * FROM rhizome_row_meta ORDER BY tbl,pk"))
            execute("DROP TRIGGER fail_hook")
            c.exchange(server,"author")
            assertTrue(sql(file,"SELECT * FROM rhizome_outbox").isEmpty())
            assertEquals(listOf(listOf("4000000000000")),sql(file,"SELECT modified_at FROM notebook"))
        } finally {s.shutdown()}
    }

    @Test fun assetUploadYieldsToRowsAndBlockedChunkDoesNotHoldInkWriter()=runBlocking<Unit> {
        val file=File(temp.root,"upload.db");val s=open(file);val remote=open(File(temp.root,"remote.db"));val t=Transport()
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        try {
            val book=publish(s,ByteArray(ASSET_CHUNK_BYTES*2+7) {it.toByte()});enroll(s)
            val access=remote.withReader {it.assets}
            val delayed=object:AssetAccess by access {
                override suspend fun writeChunk(id:String,index:Long,bytes:ByteArray,digest:String) {
                    if(index==0L) {entered.complete(Unit);release.await()}
                    access.writeChunk(id,index,bytes,digest)
                }
            }
            val c=s.mixedSyncForQualification({_,_->t},assetTransport={_,_->delayed},policy=TransferPolicy(pollMillis=10))
            val request=async {
                while(true) {
                    val next=assertIs<MixedSyncOutcome.Scheduled>(c.step(server,"author")).step
                    if(next is LibraryStep.Asset) return@async next
                }
                error("unreachable")
            }
            withTimeout(5000) {entered.await()}
            val ink=Stroke(points=listOf(StrokePoint(9,10,500,0)))
            s.save(ink);withTimeout(2000) {s.readerIdentity()}
            release.complete(Unit)
            assertEquals(ASSET_CHUNK_BYTES.toLong(),request.await().job.verifiedBytes)
            assertEquals(LibraryStep.Rows::class,assertIs<MixedSyncOutcome.Scheduled>(c.step(server,"author")).step::class)
            assertTrue(t.requests.last().ops.any {it.pk==ink.id})
            withTimeout(5000) {
                while(access.describe(book.id).state!=AssetState.READY) {
                    val step=assertIs<MixedSyncOutcome.Scheduled>(c.step(server,"author")).step
                    assertFalse(step is LibraryStep.Paused,"$step")
                    if(step is LibraryStep.Asset) assertNull(step.job.error,"$step")
                    delay(10)
                }
            }
            assertEquals(AssetState.READY,access.describe(book.id).state)
            assertTrue(sql(file,"SELECT tbl FROM rhizome_outbox WHERE tbl LIKE 'rhizome_transfer_%'").isEmpty())
        } finally {release.complete(Unit);s.shutdown();remote.shutdown()}
    }

    @Test fun assetDownloadResumesDurableChunksAndDoesNotClaimReadinessForCorruption()=runBlocking<Unit> {
        val remote=open(File(temp.root,"download-source.db"));val file=File(temp.root,"download.db")
        var s=open(file);val t=Transport()
        try {
            val book=publish(remote,ByteArray(ASSET_CHUNK_BYTES*2+7) {(it%251).toByte()})
            val access=remote.withReader {it.assets}
            t.incoming=listOf(Op("reader_book",book.id,"01ARZ3NDEKTSV4RRFFQ69G5FAV",1,1000,
                kotlinx.serialization.json.buildJsonObject {
                    put("asset_id",kotlinx.serialization.json.JsonPrimitive(book.id));put("byte_length",kotlinx.serialization.json.JsonPrimitive(book.byteLength))
                    put("media_type",kotlinx.serialization.json.JsonPrimitive(book.mediaType));put("metadata_json",kotlinx.serialization.json.JsonPrimitive(book.metadata.raw))
                }).toWire())
            enroll(s);s.resumeReaderWork()
            fun coordinator(store:NotebookStore,asset:AssetAccess)=store.mixedSyncForQualification({_,_->t},assetTransport={_,_->asset},policy=TransferPolicy(pollMillis=1,retryBaseMillis=1))
            val c=coordinator(s,access)
            withTimeout(5000) {
                while(true) {
                    val step=assertIs<MixedSyncOutcome.Scheduled>(c.step(server,"author")).step
                    if(step is LibraryStep.Asset && step.job.nextIndex==1L) break
                    delay(10)
                }
            }
            assertFalse(s.withReader {it.books.open(book.id)!!.contentReady})
            s.shutdown();s=open(file)
            assertEquals(1,s.withReader {it.assets.listChunks(book.id,0,10).entries.count {e->e.sha256!=null}})
            val corrupt=object:AssetAccess by access {
                override suspend fun readChunk(id:String,index:Long):AssetChunk {
                    val chunk=access.readChunk(id,index)
                    return AssetChunk(chunk.bytes.copyOf().also {it[0]=(it[0].toInt() xor 1).toByte()},chunk.sha256)
                }
            }
            val resumed=coordinator(s,corrupt)
            withTimeout(5000) {
                while(true) {
                    val step=assertIs<MixedSyncOutcome.Scheduled>(resumed.step(server,"author")).step
                    if(step is LibraryStep.Asset && step.job.phase==TransferPhase.FAILED) break
                    delay(10)
                }
            }
            assertFalse(s.withReader {it.books.open(book.id)!!.contentReady})
            assertEquals(1,s.withReader {it.assets.listChunks(book.id,0,10).entries.count {e->e.sha256!=null}})
            val failure=s.bookTransferPage().books.single()
            assertEquals(TransferPhase.FAILED,failure.transfer!!.phase)
            assertFalse(failure.book.contentReady)
            val driver=s.foregroundSyncForQualification(server,"author")
            s.resumeReaderWork();driver.enabled(false)
            assertFalse(s.retryBookTransfer(book.id))
            assertEquals(failure,s.bookTransferPage().books.single())
            driver.enabled(true) // Offline retry only alters this existing job; no network wake can run.
            val requests=t.requests.size
            assertTrue(s.retryBookTransfer(book.id))
            val queued=s.bookTransferPage().books.single()
            assertEquals(TransferPhase.QUEUED,queued.transfer!!.phase)
            assertFalse(queued.book.contentReady)
            assertFalse(s.retryBookTransfer(book.id))
            assertFalse(s.retryBookTransfer("b".repeat(64)))
            delay(100);assertEquals(requests,t.requests.size)
            assertEquals(1,s.withReader {it.assets.listChunks(book.id,0,10).entries.count {e->e.sha256!=null}})
        } finally {s.shutdown();remote.shutdown()}
    }
}
