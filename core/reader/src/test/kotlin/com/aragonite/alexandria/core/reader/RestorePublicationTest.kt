package com.aragonite.alexandria.core.reader

import com.aragonite.alexandria.core.format.ForestNoteRegistry
import com.aragonite.alexandria.core.format.NotebookDatabase
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.rhizome.core.*
import io.rhizome.http.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.Rule
import org.junit.Assume.assumeTrue
import org.junit.rules.TemporaryFolder
import java.io.*
import java.net.*
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlin.test.*

class RestorePublicationTest {
    @get:Rule val temp=TemporaryFolder()
    private val registry=Registry(ForestNoteRegistry.registry.tables+ReaderSchema.registry.tables)
    private val fresh="0000000000000000000000000C"
    private val note="0000000000000000000000000N"
    private fun token(actor:String)="fn-device-v1_"+actor.last().lowercaseChar().toString().repeat(64)
    private val admin="Basic "+Base64.getEncoder().encodeToString("assetlab:assetlab".toByteArray())
    private suspend fun library(name:String,actor:String=Library.A):Library {
        val file=File(temp.root,name);JdbcSqliteDriver("jdbc:sqlite:${file.path}").use{NotebookDatabase.Schema.create(it)}
        return Library(file,actor,initialize=false).also{it.s=ReaderStorage.openExperimental(it.db,it.writer,it.actor,ForestNoteRegistry.registry)}
    }
    private suspend fun Library.name(value:String) = onWriter {
        db.execute("INSERT INTO notebook(id,name,created_at,page_width,page_height) VALUES(?,?,1,10000,15000) ON CONFLICT(id) DO UPDATE SET name=excluded.name",listOf(note,value))
        s.sync.captureAuthored("notebook",note,actor)
    }
    private suspend fun Library.name()=onWriter{db.query("SELECT name FROM notebook WHERE id=?",listOf(note)){it.getString("name")}.single()}
    private suspend fun Library.restored()=onWriter{
        db.execute("CREATE TABLE alexandria_restored_snapshot(id INTEGER PRIMARY KEY CHECK(id=0),version INTEGER NOT NULL)")
        db.execute("INSERT INTO alexandria_restored_snapshot VALUES(0,1)")
    }

    @Test fun publicationPreparationCapturesOnlyUntrackedRowsWithoutEnablingSync()=runBlocking<Unit>{
        library("untracked.db").use{a->
            a.restored();a.name("tracked")
            val before=a.onWriter{a.db.query("SELECT op_ts,op_seq,site_id FROM rhizome_row_meta WHERE tbl='notebook' AND pk=?",listOf(note)){Triple(it.getLong("op_ts"),it.getLong("op_seq"),it.getString("site_id"))}.single()}
            a.sql("INSERT INTO notebook(id,name,created_at) VALUES('$fresh','Never synced',1)")
            LibrarySnapshot.preparePublicationRows(a.s,registry);LibrarySnapshot.preparePublicationRows(a.s,registry)
            assertNull(a.onWriter{a.s.sync.siteId()})
            assertEquals(before,a.onWriter{a.db.query("SELECT op_ts,op_seq,site_id FROM rhizome_row_meta WHERE tbl='notebook' AND pk=?",listOf(note)){Triple(it.getLong("op_ts"),it.getLong("op_seq"),it.getString("site_id"))}.single()})
            assertEquals(2L,a.onWriter{a.db.query("SELECT count(*) AS n FROM rhizome_row_meta WHERE tbl='notebook'"){it.getLong("n")!!}.single()})
        }
    }

    @Test fun snapshotAdoptionPreservesInkBytesVersionsAndPublisherNewerOutbox()=runBlocking<Unit>{
        library("source.db").use{a->
            a.name("restored");a.annotation();a.s.edits.beginSession("write","writing","n");a.s.edits.appendStroke("stroke","writing",sampleInk("loop"));a.s.edits.finish("done","writing");a.restored()
            val file=File(temp.root,"snapshot.zip")
            val m=a.onWriter{LibrarySnapshot.write(a.db,registry,file.outputStream())};val hash=LibrarySnapshot.hash(file)
            val count=a.onWriter{a.db.query("SELECT count(*) AS n FROM rhizome_row_meta"){it.getLong("n")!!}.single()}
            val b=LibrarySnapshot.Baseline("b".repeat(64),hash,a.actor,m.highWater,count)
            a.onWriter{LibrarySnapshot.beginPublication(a.db,"a".repeat(64),hash,m)}
            a.name("edited after snapshot")
            a.onWriter{LibrarySnapshot.finishPublication(a.db,"a".repeat(64),b);LibrarySnapshot.finishPublication(a.db,"a".repeat(64),b)}
            assertEquals(listOf("notebook"),a.ops().map{it.table});assertEquals("edited after snapshot",a.name())
            library("adopted.db",fresh).use{c->
                LibrarySnapshot.importFresh(file,c.s,registry,b)
                assertEquals("restored",c.name())
                val before=a.s.projections.read("n")!!.strokes.single();val after=c.s.projections.read("n")!!.strokes.single()
                assertEquals(before.id,after.id);assertEquals(before.version,after.version);assertContentEquals(before.columns["points"] as ByteArray,after.columns["points"] as ByteArray)
                val book=a.onWriter{a.db.query("SELECT asset_id FROM reader_book"){it.getString("asset_id")!!}.single()};assertContentEquals(a.s.assets.readChunk(book,0).bytes,c.s.assets.readChunk(book,0).bytes)
                assertTrue(c.ops().isEmpty());assertNull(c.onWriter{c.s.sync.siteId()})
                c.onWriter{LibrarySnapshot.finishAdoption(c.db,c.actor,b);LibrarySnapshot.finishAdoption(c.db,c.actor,b)}
                assertEquals(c.actor,c.onWriter{c.s.sync.siteId()});assertEquals(count,c.onWriter{c.s.sync.cursor()})
                c.name("new generation edit");assertEquals(1L,c.ops().single().opSeq)
            }
        }
    }

    @Test(timeout=120000) fun realServerPublishRestartLostRepliesOfflinePeerAdoptsAndPullsLaterEdits()=publication(false)
    @Test(timeout=120000) fun pdfStickyCorrectionAndBytesSurviveAuthoritativePublicationAndPeerAdoption()=publication(true)
    private fun publication(pdf:Boolean)=runBlocking<Unit>{
        val binary=System.getenv("FORESTREAD_TEST_SERVER");assumeTrue(!binary.isNullOrBlank())
        val serverFile=File(temp.root,"server.db")
        class Server(gate:Boolean=false):Closeable {
            val process=ProcessBuilder(listOf(binary!!,"--db",serverFile.path,"--reader","--reader-assets","--reader-enrollment","--reader-restore-sync")+
                if(gate)listOf("--checkpoint","POST:/sync/restore/v1/publish")else emptyList()).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            val lines=process.inputStream.bufferedReader()
            val url=lines.readLine().also{require(it.startsWith("http://127.0.0.1:"))}
            fun awaitCheckpoint(){val executor=Executors.newSingleThreadExecutor();try{assertEquals("{\"checkpoint\":\"server_response\"}",executor.submit<String>{lines.readLine()}.get(10,TimeUnit.SECONDS))}finally{executor.shutdownNow()}}
            fun crash(){process.destroyForcibly();check(process.waitFor(5,TimeUnit.SECONDS))}
            override fun close(){runCatching{process.outputStream.close()};if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();error("Server did not stop")}}
            fun enroll(actor:String){val c=URL(url+"/sync/devices/v1/enroll").openConnection() as HttpURLConnection
                try{c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Authorization",admin);c.setRequestProperty("Content-Type","application/json");c.outputStream.use{it.write(buildJsonObject{put("site_id",actor);put("token_hash",assetDigest(token(actor).toByteArray()))}.toString().toByteArray())};assertEquals(204,c.responseCode)}finally{c.disconnect()}}
            fun client(actor:String)=RestoreSyncClient(url,token(actor),allowLoopbackFixture=true)
            suspend fun sync(lib:Library){lib.enable();lib.onWriter{
                val session=BoundedSyncSession(lib.s.sync,HttpUrlTransport(url+"/sync/v1","Bearer "+token(lib.actor)),registry.schemaHash(),requireAssets=false)
                var pages=0
                do {check(++pages<=100);val result=assertIs<RowExchange.Page>(session.exchange());check(result.response.rejected.isEmpty())}while(result.hasMore)
            }}
        }
        library("publisher.db").use{a->library("old-peer.db",Library.B).use{old->
            a.name("backup contents")
            val pdfBytes=("%PDF-1.7\n%"+"z".repeat(600000)+"\nstartxref\n9\n%%EOF\n").toByteArray()
            val pdfAnchor=VersionedJson("""{"version":2,"presentation":"sticky","section":2,"start":0,"end":0,"quote":"","prefix":"","suffix":"","target":{"type":"page","x":250000,"y":750000}}""")
            if(pdf) {
                val book=a.s.imports.importBook("pdf",temp.root,{pdfBytes.inputStream()})
                a.s.edits.createAnnotation("create","n",book.id,"writing",pdfAnchor,10000,60000)
                a.s.state.savePosition("position",book.id,VersionedJson("""{"version":1,"section":2,"offset":0}"""))
            } else {a.annotation();a.s.edits.beginSession("write","writing","n")}
            a.s.edits.appendStroke("stroke","writing",sampleInk("keep"));a.s.edits.finish("done","writing")
            if(pdf) {
                val hash=a.s.projections.read("n")!!.inputHash!!
                a.s.state.publishRecognitionIfCurrent("machine","n",hash,"mlkit",null,"en","marmelade")
                a.s.transcriptions.save("correct","n",hash,"","Restored marmalade")
            }
            a.restored()
            val snapshot=File(temp.root,"approved.zip");val manifest=a.onWriter{LibrarySnapshot.write(a.db,registry,snapshot.outputStream())}
            old.name("newer discarded online");old.annotation();old.s.edits.beginSession("foreign","foreign","n");old.s.edits.appendStroke("gone","foreign",sampleInk("discard"))
            lateinit var baseline:LibrarySnapshot.Baseline;lateinit var expected:String
            Server(gate=true).use{server->
                server.enroll(a.actor);server.enroll(old.actor);server.sync(old)
                old.name("discarded offline edit") // Must never cross the replacement fence.
                val client=server.client(a.actor);expected=client.state().generation
                val hash=client.upload(snapshot,HttpAssetTransport(server.url+"/sync/assets/v1","Bearer "+token(a.actor)))
                a.onWriter{LibrarySnapshot.beginPublication(a.db,expected,hash,manifest)}
                a.name("post-snapshot edit")
                val publish=async(Dispatchers.IO){runCatching{client.publish("1".repeat(64),expected,hash,a.actor,admin)}}
                withContext(Dispatchers.IO){server.awaitCheckpoint()}
                baseline=checkNotNull(client.state().baseline)
                assertTrue(server.client(old.actor).state().needsAdoption)
                server.crash();assertTrue(publish.await().isFailure)
            }
            // The publication receipt and baseline must survive a real server restart.
            Server().use{server->
                val client=server.client(a.actor)
                assertEquals(baseline,client.publish("1".repeat(64),expected,baseline.snapshot,a.actor,admin))
                assertEquals(baseline,client.receipt("1".repeat(64))) // Startup needs no saved admin password.
                a.onWriter{LibrarySnapshot.finishPublication(a.db,expected,baseline)}
                server.sync(a) // Ordinary post-snapshot upload, not a second replacement.
                val peerClient=server.client(old.actor);val download=File(temp.root,"download.zip");peerClient.download(baseline,download)
                old.onWriter{
                    assertIs<RowExchange.Stopped>(BoundedSyncSession(old.s.sync,HttpUrlTransport(server.url+"/sync/v1","Bearer "+token(old.actor)),registry.schemaHash(),requireAssets=false).exchange())
                    assertTrue(old.s.sync.pendingOps().isNotEmpty())
                }
                library("fresh-peer.db",fresh).use{c->
                    LibrarySnapshot.importFresh(download,c.s,registry,baseline)
                    assertEquals("backup contents",c.name());assertEquals(listOf("keep"),c.s.projections.read("n")!!.strokes.map{it.id})
                    if(pdf) {
                        val id=assetDigest(pdfBytes)
                        assertEquals("application/pdf",c.s.books.open(id)!!.book.mediaType)
                        val out=ByteArrayOutputStream();c.s.books.streamOriginal(id,out)
                        assertContentEquals(pdfBytes,out.toByteArray())
                        assertEquals(pdfAnchor,c.s.projections.read("n")!!.anchor)
                        assertEquals(60000L,c.s.projections.read("n")!!.effectiveHeight)
                        assertEquals(a.s.projections.read("n")!!.inputHash,c.s.projections.read("n")!!.inputHash)
                        assertEquals(a.s.transcriptions.read("n"),c.s.transcriptions.read("n"))
                        assertEquals(a.s.state.resumePosition(id),c.s.state.resumePosition(id))
                    }
                    val digest=assetDigest(token(c.actor).toByteArray())
                    assertEquals(baseline,peerClient.adopt(baseline,c.actor,digest))
                    assertEquals(baseline,peerClient.adopt(baseline,c.actor,digest)) // Lost ACK reply.
                    c.onWriter{LibrarySnapshot.finishAdoption(c.db,c.actor,baseline)}
                    server.sync(c);assertEquals("post-snapshot edit",c.name())
                    c.name("adopted edit");server.sync(c);server.sync(a);assertEquals("adopted edit",a.name())
                    assertEquals("discarded offline edit",old.name()) // Safety copy retained, never merged.
                    assertTrue(peerClient.state().needsAdoption)
                }
            }
        }}
    }
}
