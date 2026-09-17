package com.aragonite.alexandria.core.reader

import io.rhizome.core.assetDigest
import io.rhizome.sqlite.SqliteHandle
import io.rhizome.sqlite.SqliteRow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

enum class RecognitionTarget { PAGE, ANNOTATION, SELECTION }
enum class RecognitionJobState { QUEUED, RUNNING, READY, COMPLETE, BLOCKED, CANCELLED }
data class RecognitionJob(
    val id:String,val kind:RecognitionTarget,val target:String,val inputHash:String,
    val configuration:String,val payload:String,val state:RecognitionJobState,
    val attempts:Int,val nextAttempt:Long,val lease:String?,val result:String?,val issue:String?,
)

/** Shared Reader/Writer local work. Never enrolled in Rhizome: another replica must
 * not upload the same ink or inherit permission to contact a provider. Uses the host's
 * existing connection/dispatcher. Payloads contain references, not credentials/images.
 */
class RecognitionQueue internal constructor(
    private val db:SqliteHandle,private val writer:CoroutineDispatcher,private val actor:String,
) {
    companion object {
        internal fun install(db:SqliteHandle) {
            db.execute("""CREATE TABLE IF NOT EXISTS local_recognition_job(
                actor TEXT NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,target TEXT NOT NULL,
                input_hash TEXT NOT NULL,configuration TEXT NOT NULL,payload TEXT NOT NULL,
                state TEXT NOT NULL,attempts INTEGER NOT NULL DEFAULT 0,next_attempt INTEGER NOT NULL,
                lease TEXT,lease_until INTEGER NOT NULL DEFAULT 0,result TEXT,issue TEXT,
                PRIMARY KEY(actor,id))""")
            db.execute("CREATE INDEX IF NOT EXISTS local_recognition_due ON local_recognition_job(actor,state,next_attempt)")
        }
        fun retryDelay(attempts:Int):Long=(5_000L shl (attempts-1).coerceIn(0,8)).coerceAtMost(15*60_000L)
    }
    private fun decode(r:SqliteRow)=RecognitionJob(r.getString("id")!!,RecognitionTarget.valueOf(r.getString("kind")!!),
        r.getString("target")!!,r.getString("input_hash")!!,r.getString("configuration")!!,r.getString("payload")!!,
        RecognitionJobState.valueOf(r.getString("state")!!),r.getLong("attempts")!!.toInt(),r.getLong("next_attempt")!!,
        r.getString("lease"),r.getString("result"),r.getString("issue"))
    private fun row(id:String)=db.query("SELECT * FROM local_recognition_job WHERE actor=? AND id=?",listOf(actor,id),::decode).singleOrNull()
    suspend fun get(id:String)=withContext(writer) {row(id)}
    suspend fun list(after:String="",limit:Int=32)=withContext(writer) {
        require(limit in 1..64)
        db.query("SELECT * FROM local_recognition_job WHERE actor=? AND id>? ORDER BY id LIMIT ?",listOf(actor,after,limit),::decode)
    }
    suspend fun enqueue(kind:RecognitionTarget,target:String,inputHash:String,configuration:String,payload:String,now:Long):RecognitionJob = withContext(writer) {
        require(target.length in 1..512 && inputHash.matches(Regex("[a-f0-9]{64}")) && configuration.matches(Regex("[a-f0-9]{64}")))
        require(payload.toByteArray(Charsets.UTF_8).size<=64*1024)
        val id=assetDigest(listOf(kind.name,target,inputHash,configuration,payload).joinToString("\u0000").toByteArray())
        db.transaction {
            // Keep cancellation/completion durable: a repeated automatic sweep must not
            // resurrect cancelled work or pay for the same unchanged input again.
            if(row(id)==null) {
                require(db.query("SELECT COUNT(*) AS n FROM local_recognition_job WHERE actor=? AND state IN ('QUEUED','RUNNING','READY','BLOCKED')",listOf(actor)) {it.getLong("n")!!}.single()<4096)
                db.execute("""UPDATE local_recognition_job SET state='CANCELLED',lease=NULL,issue='superseded'
                    WHERE actor=? AND kind=? AND target=? AND state IN ('QUEUED','RUNNING','READY','BLOCKED')""",listOf(actor,kind.name,target))
                db.execute("""INSERT INTO local_recognition_job(actor,id,kind,target,input_hash,configuration,payload,state,next_attempt)
                    VALUES(?,?,?,?,?,?,?,'QUEUED',?)""",listOf(actor,id,kind.name,target,inputHash,configuration,payload,now))
            }
            checkNotNull(row(id))
        }
    }
    /** Lease fences late responses after cancellation/retry/restart. One owner normally
     * drains; leases also recover work abandoned by a killed process. */
    suspend fun claim(now:Long,leaseMillis:Long=120_000):RecognitionJob?=withContext(writer) {
        require(leaseMillis in 1..600_000)
        db.transaction {
            val job=db.query("""SELECT * FROM local_recognition_job WHERE actor=? AND
                ((state='QUEUED' AND next_attempt<=?) OR (state='RUNNING' AND lease_until<=?) OR
                 (state='READY' AND kind<>'SELECTION' AND lease_until<=? AND next_attempt<=?))
                ORDER BY next_attempt,id LIMIT 1""",listOf(actor,now,now,now,now),::decode).singleOrNull() ?: return@transaction null
            db.execute("""UPDATE local_recognition_job SET state=CASE WHEN result IS NULL THEN 'RUNNING' ELSE 'READY' END,
                lease=?,lease_until=?,attempts=attempts+CASE WHEN result IS NULL THEN 1 ELSE 0 END WHERE actor=? AND id=?""",
                listOf(UUID.randomUUID().toString(),now+leaseMillis,actor,job.id))
            row(job.id)
        }
    }
    suspend fun owns(job:RecognitionJob)=withContext(writer) {row(job.id)?.let {it.lease==job.lease && job.lease!=null && it.state in setOf(RecognitionJobState.RUNNING,RecognitionJobState.READY)}==true}
    /** Invoke only INSIDE the shared owner's publication transaction. This closes the
     * cancel-versus-publish window without a second connection or nested dispatcher. */
    fun publicationGuard(job:RecognitionJob):()->Boolean = {row(job.id)?.let {
        it.lease==job.lease && job.lease!=null && it.state==RecognitionJobState.READY
    }==true}
    suspend fun saveResult(job:RecognitionJob,text:String)=withContext(writer) {
        require(text.toByteArray(Charsets.UTF_8).size<=256*1024)
        db.execute("UPDATE local_recognition_job SET state='READY',result=?,issue=NULL WHERE actor=? AND id=? AND lease=? AND state='RUNNING'",listOf(text,actor,job.id,job.lease))
    }
    suspend fun complete(job:RecognitionJob)=withContext(writer) {
        db.execute("UPDATE local_recognition_job SET state='COMPLETE',lease=NULL,issue=NULL WHERE actor=? AND id=? AND lease=? AND state='READY'",listOf(actor,job.id,job.lease))
    }
    suspend fun failed(job:RecognitionJob,now:Long,retryable:Boolean,issue:String,retryAfterMillis:Long=0)=withContext(writer) {
        require(issue.matches(Regex("[a-z0-9_-]{1,64}"))) // Codes only; no provider bodies or secrets.
        val delay=maxOf(retryDelay(job.attempts),retryAfterMillis.coerceIn(0,24*60*60_000L))
        db.execute("""UPDATE local_recognition_job SET state=?,next_attempt=?,lease=NULL,lease_until=0,issue=?
            WHERE actor=? AND id=? AND lease=? AND state IN ('RUNNING','READY')""",
            listOf(if(!retryable) "BLOCKED" else if(row(job.id)?.result!=null) "READY" else "QUEUED",now+delay,issue,actor,job.id,job.lease))
    }
    suspend fun cancel(id:String)=withContext(writer) {
        db.execute("UPDATE local_recognition_job SET state='CANCELLED',lease=NULL,result=NULL,issue='cancelled' WHERE actor=? AND id=?",listOf(actor,id))
    }
    suspend fun superseded(job:RecognitionJob)=withContext(writer) {
        db.execute("UPDATE local_recognition_job SET state='CANCELLED',lease=NULL,result=NULL,issue='superseded' WHERE actor=? AND id=? AND lease=?",listOf(actor,job.id,job.lease))
    }
    suspend fun retry(id:String,now:Long)=withContext(writer) {
        db.execute("""UPDATE local_recognition_job SET state=CASE WHEN result IS NULL THEN 'QUEUED' ELSE 'READY' END,
            next_attempt=?,lease=NULL,lease_until=0,issue=NULL WHERE actor=? AND id=? AND state IN ('QUEUED','BLOCKED','CANCELLED')""",listOf(now,actor,id))
    }
    suspend fun networkAvailable(now:Long)=withContext(writer) {
        // A new route is useful evidence for offline jobs, not permission to ignore
        // rate-limit Retry-After or repeatedly try a rejected API key.
        db.execute("UPDATE local_recognition_job SET next_attempt=? WHERE actor=? AND state='QUEUED' AND issue='offline' AND next_attempt>?",listOf(now,actor,now))
    }
    /** Pausing joins the request first, then relinquishes its lease without counting
     * a lifecycle transition as an endpoint failure or losing a captured response. */
    suspend fun release(job:RecognitionJob)=withContext(writer) {
        db.execute("""UPDATE local_recognition_job SET state=CASE WHEN result IS NULL THEN 'QUEUED' ELSE 'READY' END,
            lease=NULL,lease_until=0 WHERE actor=? AND id=? AND lease=? AND state IN ('RUNNING','READY')""",listOf(actor,job.id,job.lease))
    }
}
