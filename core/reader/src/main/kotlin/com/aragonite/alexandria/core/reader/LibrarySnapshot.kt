package com.aragonite.alexandria.core.reader

import io.rhizome.core.*
import io.rhizome.sqlite.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.*
import java.security.MessageDigest
import java.util.zip.*

/** Candidate restore interchange, not a replacement for whole-database backups.
 * Export ONLY from an owner's consistent, closed/read-only snapshot, off-main.
 * Import ONLY into an unpublished fresh library; never into the active owner.
 * Credentials, settings, device jobs and old outgoing journals are not transported.
 */
object LibrarySnapshot {
    const val MAX_BYTES = 64L * 1024 * 1024 * 1024
    const val MAX_ROW = 8 * 1024 * 1024
    data class Manifest(val schema:String,val publisher:String,val highWater:Long)
    data class Baseline(val generation:String,val snapshot:String,val publisher:String,val highWater:Long,val cursor:Long) {
        init { require(isAssetDigest(generation)&&isAssetDigest(snapshot));site(publisher);require(highWater>=0&&cursor>=0) }
    }
    /** Give genuinely untracked pre-sync writer rows provenance on the LIVE
     * restored owner before freezing its snapshot. Never restamp tracked rows or
     * enable networking. Work in small writer batches, not one library-sized list. */
    suspend fun preparePublicationRows(s:ReaderStorage,registry:Registry) {
        withContext(s.dispatcher){require(s.db.query("SELECT 1 FROM sqlite_master WHERE name='alexandria_restored_snapshot' AND type='table'"){true}.isNotEmpty())}
        for(def in registry.tables){
            while(true){
                val ids=withContext(s.dispatcher){
                    val ids=s.db.query("SELECT ${def.pk} AS pk FROM ${def.name} r WHERE NOT EXISTS (SELECT 1 FROM rhizome_row_meta m WHERE m.tbl=? AND m.pk=r.${def.pk}) ORDER BY ${def.pk} LIMIT 32",listOf(def.name)){it.getString("pk")!!}
                    require(ids.isEmpty()||(!def.serverAuthoredOnly&&def.name !in ReaderSchema.registry.byName)){"Missing historical provenance"}
                    for(id in ids)s.sync.captureAuthored(def.name,id,s.actor)
                    ids
                }
                if(ids.isEmpty())break
                yield()
            }
        }
    }
    private fun manifest(raw:ByteArray,registry:Registry):Manifest {
        val o=Json.parseToJsonElement(raw.toString(Charsets.UTF_8)).jsonObject
        require(o.keys==setOf("version","schema","publisher","high_water")&&o.getValue("version").jsonPrimitive.int==1)
        return Manifest(o.getValue("schema").jsonPrimitive.content,o.getValue("publisher").jsonPrimitive.content,o.getValue("high_water").jsonPrimitive.long).also {
            require(it.schema==registry.schemaHash()&&it.highWater>=0);site(it.publisher)
        }
    }
    fun hash(file:File):String = file.inputStream().use {input ->
        require(file.length() in 1..MAX_BYTES)
        val digest=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(65536)
        while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
        digest.digest().joinToString(""){"%02x".format(it)}
    }
    fun write(snapshot:SqliteHandle,registry:Registry,output:OutputStream):Manifest = snapshot.transaction {
        val actor=snapshot.query("SELECT site_id FROM rhizome_local_author WHERE id=0"){it.getString("site_id")!!}.single();site(actor)
        val high=snapshot.query("SELECT next_op_seq-1 AS high FROM rhizome_sync_state WHERE id=0"){it.getLong("high")!!}.single()
        val manifest=Manifest(registry.schemaHash(),actor,high)
        ZipOutputStream(output).use { zip ->
            zip.setLevel(0) // Streaming without a whole-book CRC prepass or recompression.
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(buildJsonObject {put("version",1);put("schema",manifest.schema);put("publisher",actor);put("high_water",high)}.toString().toByteArray())
            zip.closeEntry();zip.putNextEntry(ZipEntry("rows.jsonl"))
            for(def in registry.tables.sortedBy{it.name}) {
                var after=""
                while(true) {
                    val id=snapshot.query("SELECT ${def.pk} AS pk FROM ${def.name} WHERE ${def.pk}>? ORDER BY ${def.pk} LIMIT 1",listOf(after)){it.getString("pk")!!}.singleOrNull()?:break
                    // Probe before loading text/ink, not after a giant allocation.
                    val size=snapshot.query("SELECT "+def.columns.joinToString("+"){"COALESCE(length(CAST(${it.name} AS BLOB)),0)"}+" AS bytes FROM ${def.name} WHERE ${def.pk}=?",listOf(id)){it.getLong("bytes")!!}.single()
                    require(size<MAX_ROW/2){"Snapshot row too large"}
                    val columns=snapshot.query("SELECT * FROM ${def.name} WHERE ${def.pk}=?",listOf(id)){r -> JsonObject(def.columns.associate {c ->
                        c.name to WireCodec.encode(c.type,when(c.type){ColumnType.Text->r.getString(c.name);ColumnType.Blob->r.getBlob(c.name);ColumnType.Real->r.getDouble(c.name);ColumnType.Bool->r.getLong(c.name)?.let{it!=0L};else->r.getLong(c.name)})
                    })}.single()
                    val version=snapshot.query("SELECT site_id,op_ts,op_seq FROM rhizome_row_meta WHERE tbl=? AND pk=?",listOf(def.name,id)){Triple(it.getString("site_id")!!,it.getLong("op_ts")!!,it.getLong("op_seq")!!)}.single()
                    val row=buildJsonObject{put("table",def.name);put("pk",id);put("site_id",version.first);put("op_ts",version.second);put("op_seq",version.third);put("cols",columns)}.toString().toByteArray()
                    require(row.size<MAX_ROW);zip.write(row);zip.write(10);after=id
                }
            }
            zip.closeEntry()
            var after=""
            while(true){
                val d=snapshot.query("SELECT DISTINCT a.asset_id,a.byte_length,a.chunk_bytes FROM rhizome_asset a JOIN reader_book b ON b.asset_id=a.asset_id WHERE a.state='ready' AND a.asset_id>? ORDER BY a.asset_id LIMIT 1",listOf(after)){
                    AssetDescriptor(it.getString("asset_id")!!,it.getLong("byte_length")!!,it.getLong("chunk_bytes")!!.toInt())
                }.singleOrNull()?:break
                zip.putNextEntry(ZipEntry("assets/${d.id}"));val digest=MessageDigest.getInstance("SHA-256")
                for(n in 0 until d.chunkCount){
                    val chunk=snapshot.query("SELECT bytes,sha256 FROM rhizome_asset_chunk WHERE asset_id=? AND chunk_index=?",listOf(d.id,n)){it.getBlob("bytes")!! to it.getString("sha256")!!}.single()
                    require(chunk.first.size==d.chunkLength(n)&&assetDigest(chunk.first)==chunk.second);digest.update(chunk.first);zip.write(chunk.first)
                }
                require(digest.digest().joinToString(""){"%02x".format(it)}==d.id){"Corrupt book bytes"};zip.closeEntry();after=d.id
            }
        }
        manifest
    }

    /** No activity or network here. Caller owns the fresh stage and deletes it on
     * failure; an interrupted import can never become the selected library. */
    suspend fun importFresh(file:File,s:ReaderStorage,registry:Registry,b:Baseline) {
        withContext(Dispatchers.IO){require(hash(file)==b.snapshot)}
        withContext(s.dispatcher){
            require(s.actor!=b.publisher)
            for(t in registry.tables)require(s.db.query("SELECT 1 AS present FROM ${t.name} LIMIT 1"){true}.isEmpty()){ "Adoption requires an empty unpublished library" }
            require(s.db.query("SELECT 1 AS present FROM rhizome_outbox LIMIT 1"){true}.isEmpty())
            s.db.execute("CREATE TABLE IF NOT EXISTS alexandria_restored_snapshot(id INTEGER PRIMARY KEY CHECK(id=0),version INTEGER NOT NULL)")
            s.db.execute("INSERT OR REPLACE INTO alexandria_restored_snapshot VALUES(0,1)")
        }
        withContext(Dispatchers.IO){ZipFile(file).use {zip ->
            val entries=zip.entries().toList();require(entries.size in 2..100000&&entries.map{it.name}.distinct().size==entries.size)
            var total=0L
            for(e in entries){require(e.size>=0&&e.size<=MAX_BYTES-total);total+=e.size;require(e.name in setOf("manifest.json","rows.jsonl")||(e.name.startsWith("assets/")&&isAssetDigest(e.name.removePrefix("assets/"))))}
            val m=zip.getEntry("manifest.json")?:error("Missing manifest");require(m.size<=4096)
            val manifest=manifest(zip.getInputStream(m).use{it.readBytes()},registry)
            require(manifest.publisher==b.publisher&&manifest.highWater==b.highWater)
            var count=0L
            val rows=zip.getEntry("rows.jsonl")?:error("Missing rows")
            zip.getInputStream(rows).buffered().use {input ->
                while(true){val raw=line(input)?:break;val o=Json.parseToJsonElement(raw.toString(Charsets.UTF_8)).jsonObject
                    require(o.keys==setOf("table","pk","site_id","op_ts","op_seq","cols"))
                    val op=Op(o.getValue("table").jsonPrimitive.content,o.getValue("pk").jsonPrimitive.content,o.getValue("site_id").jsonPrimitive.content,o.getValue("op_seq").jsonPrimitive.long,o.getValue("op_ts").jsonPrimitive.long,o.getValue("cols").jsonObject)
                    val def=registry.byName.getValue(op.table);site(op.siteId);require(op.opSeq>0&&op.opTs>=0&&op.cols.keys==def.columns.map{it.name}.toSet())
                    require(op.siteId!=s.actor){"Adoption actor occurs in snapshot"}
                    for(c in def.columns){val v=op.cols.getValue(c.name);require(c.nullable||v!=JsonNull);WireCodec.decode(c.type,v)}
                    withContext(s.dispatcher){
                        s.db.execute("CREATE TABLE IF NOT EXISTS alexandria_restore_rows(tbl TEXT,pk TEXT,site TEXT,seq INTEGER,PRIMARY KEY(tbl,pk),UNIQUE(site,seq))")
                        s.db.execute("INSERT INTO alexandria_restore_rows VALUES(?,?,?,?)",listOf(op.table,op.pk,op.siteId,op.opSeq))
                    }
                    if(op.table in ReaderSchema.registry.byName){ReaderValidation.decode(op);s.incoming.stage(listOf(op))}else withContext(s.dispatcher){s.sync.applyRelayed(listOf(op))}
                    count++
                }
            }
            require(count==b.cursor){"Incomplete baseline rows"}
            repeat(16){var after:String?=null;do{val page=s.incoming.drain(after,32);after=page.next}while(after!=null)}
            require(s.incoming.records("pending").isEmpty()&&s.incoming.records("quarantined").isEmpty()){ "Snapshot dependencies invalid" }
            for(e in entries.filter{it.name.startsWith("assets/")}){
                val id=e.name.removePrefix("assets/");val lengths=withContext(s.dispatcher){s.db.query("SELECT byte_length FROM reader_book WHERE asset_id=?",listOf(id)){it.getLong("byte_length")!!}}
                require(lengths.isNotEmpty()&&lengths.all{it==e.size})
                val d=AssetDescriptor(id,e.size);s.assets.stage(d)
                zip.getInputStream(e).use{input->for(n in 0 until d.chunkCount){val bytes=ByteArray(d.chunkLength(n));DataInputStream(input).readFully(bytes);s.assets.writeChunk(id,n,bytes,assetDigest(bytes))};require(input.read()==-1)}
                s.assets.complete(id)
            }
        }}
        withContext(s.dispatcher){s.db.transaction{
            s.db.execute("DROP TABLE IF EXISTS alexandria_restore_rows")
            journal(s.db)
            s.db.execute("INSERT INTO alexandria_restore_sync VALUES(0,?,?,?,?,?,'adopting')",listOf(b.generation,b.snapshot,s.actor,b.highWater,b.cursor))
            s.db.execute("UPDATE rhizome_sync_state SET cursor=? WHERE id=0",listOf(b.cursor))
        }}
    }
    private fun line(input:InputStream):ByteArray?{
        val out=ByteArrayOutputStream();while(true){val c=input.read();if(c==-1){require(out.size()==0){"Truncated row"};return null};if(c==10)return out.toByteArray();require(out.size()<MAX_ROW);out.write(c)}
    }
    private fun journal(db:SqliteHandle){db.execute("CREATE TABLE IF NOT EXISTS alexandria_restore_sync(id INTEGER PRIMARY KEY CHECK(id=0),generation TEXT NOT NULL,snapshot TEXT NOT NULL,actor TEXT NOT NULL,high_water INTEGER NOT NULL,cursor INTEGER NOT NULL,phase TEXT NOT NULL)")}

    /** Call on the owner only AFTER server adoption acknowledgement and local
     * selected-pointer publication. The original owner's key is never enabled. */
    suspend fun finishAdoption(s:ReaderStorage,b:Baseline) = withContext(s.dispatcher) {
        finishAdoption(s.db,s.actor,b)
    }
    fun finishAdoption(db:SqliteHandle,actor:String,b:Baseline)=db.transaction {
        journal(db)
        val row=db.query("SELECT * FROM alexandria_restore_sync WHERE id=0"){listOf(it.getString("generation"),it.getString("snapshot"),it.getString("actor"))}.single()
        require(row==listOf(b.generation,b.snapshot,actor))
        require(db.query("SELECT site_id FROM rhizome_local_author WHERE id=0"){it.getString("site_id")}.single()==actor)
        db.execute("UPDATE rhizome_sync_state SET site_id=? WHERE id=0 AND site_id IS NULL",listOf(actor))
        db.execute("UPDATE alexandria_restore_sync SET phase='ready' WHERE id=0")
        db.execute("DROP TABLE IF EXISTS alexandria_restored_snapshot")
    }

    /** Pin a publisher's exact approved snapshot before sending the request.
     * New local edits after this point remain in its ordinary outbox. */
    suspend fun beginPublication(s:ReaderStorage,expected:String,snapshot:String,manifest:Manifest)=withContext(s.dispatcher) {
        beginPublication(s.db,expected,snapshot,manifest)
    }
    suspend fun finishPublication(s:ReaderStorage,expected:String,b:Baseline)=withContext(s.dispatcher) {
        finishPublication(s.db,expected,b)
    }
    fun beginPublication(db:SqliteHandle,expected:String,snapshot:String,manifest:Manifest)=db.transaction {
        require(isAssetDigest(expected)&&isAssetDigest(snapshot));journal(db)
        require(db.query("SELECT site_id FROM rhizome_local_author WHERE id=0"){it.getString("site_id")}.single()==manifest.publisher)
        require(db.query("SELECT 1 AS present FROM alexandria_restored_snapshot WHERE id=0"){true}.isNotEmpty())
        val old=db.query("SELECT generation,snapshot,actor,high_water FROM alexandria_restore_sync WHERE id=0"){listOf(it.getString("generation"),it.getString("snapshot"),it.getString("actor"),it.getLong("high_water"))}.singleOrNull()
        val values=listOf(expected,snapshot,manifest.publisher,manifest.highWater)
        if(old!=null)require(old==values){"Another publication is already pinned"}else db.execute("INSERT INTO alexandria_restore_sync VALUES(0,?,?,?,?,0,'publishing')",values)
    }
    fun finishPublication(db:SqliteHandle,expected:String,b:Baseline)=db.transaction {
        journal(db)
        val row=db.query("SELECT * FROM alexandria_restore_sync WHERE id=0"){listOf(it.getString("generation"),it.getString("snapshot"),it.getString("actor"),it.getLong("high_water"),it.getString("phase"))}.single()
        require(row[1]==b.snapshot&&row[2]==b.publisher&&row[3]==b.highWater)
        if(row[4]=="ready"){require(row[0]==b.generation);return@transaction}
        require(row[0]==expected&&row[4]=="publishing")
        require(db.query("SELECT site_id FROM rhizome_local_author WHERE id=0"){it.getString("site_id")}.single()==b.publisher)
        require(db.query("SELECT next_op_seq FROM rhizome_sync_state WHERE id=0"){it.getLong("next_op_seq")!!}.single()>b.highWater)
        db.execute("DELETE FROM rhizome_outbox WHERE op_seq<=?",listOf(b.highWater))
        db.execute("UPDATE rhizome_sync_state SET site_id=?,cursor=? WHERE id=0",listOf(b.publisher,b.cursor))
        db.execute("UPDATE alexandria_restore_sync SET generation=?,cursor=?,phase='ready' WHERE id=0",listOf(b.generation,b.cursor))
        db.execute("DROP TABLE IF EXISTS alexandria_restored_snapshot")
    }
}
