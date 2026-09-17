package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class RecognitionQueueTest {
    @get:Rule val temp=TemporaryFolder()
    private val hash="a".repeat(64)
    private val config="b".repeat(64)
    private suspend fun RecognitionQueue.add(kind:RecognitionTarget=RecognitionTarget.PAGE,target:String="page",input:String=hash)=
        enqueue(kind,target,input,config,"{}",100)

    @Test fun pendingAndBackoffSurviveRestartWithoutSyncOperations()=runBlocking<Unit> {
        val file=File(temp.root,"restart.db")
        val id=Library(file).use {lib ->
            lib.enable();val before=lib.ops()
            val q=lib.s.recognitionJobs;val job=q.add()
            val claimed=q.claim(100)!!
            q.failed(claimed,100,true,"offline")
            assertEquals(before,lib.ops())
            assertNull(q.claim(5099));job.id
        }
        Library(file).use {lib ->
            val q=lib.s.recognitionJobs
            assertEquals("offline",q.get(id)!!.issue)
            assertEquals(2,q.claim(5100)!!.attempts)
        }
    }
    @Test fun sameInputDeduplicatesAndChangedInputFencesLateResponse()=runBlocking<Unit> {
        Library(File(temp.root,"dedup.db")).use {lib ->
            val q=lib.s.recognitionJobs;val old=q.add()
            assertEquals(old.id,q.add().id);assertEquals(1,q.list().size)
            val running=q.claim(100)!!
            val replacement=q.add(input="c".repeat(64))
            assertFalse(q.owns(running))
            q.saveResult(running,"stale");q.complete(running)
            assertEquals(RecognitionJobState.CANCELLED,q.get(old.id)!!.state)
            assertNull(q.get(old.id)!!.result)
            assertEquals(replacement.id,q.claim(100)!!.id)
        }
    }
    @Test fun cancellationIsNotUndoneBySweepsOrOldLease()=runBlocking<Unit> {
        Library(File(temp.root,"cancel.db")).use {lib ->
            val q=lib.s.recognitionJobs;val original=q.add();val running=q.claim(100)!!
            q.cancel(original.id);q.failed(running,100,true,"offline")
            assertEquals(RecognitionJobState.CANCELLED,q.add().state)
            q.retry(original.id,200);val retried=q.claim(200)!!
            assertNotEquals(running.lease,retried.lease)
            q.saveResult(running,"old");assertNull(q.get(original.id)!!.result)
            q.saveResult(retried,"new");q.complete(retried)
            assertEquals(RecognitionJobState.COMPLETE,q.get(original.id)!!.state)
        }
    }
    @Test fun savedResponseSurvivesPublicationFailureWithoutAnotherUpload()=runBlocking<Unit> {
        val file=File(temp.root,"result.db")
        Library(file).use {lib ->
            val q=lib.s.recognitionJobs;q.add();val running=q.claim(100)!!
            q.saveResult(running,"durable response");q.failed(running,100,true,"publication")
        }
        Library(file).use {lib ->
            val job=lib.s.recognitionJobs.claim(5100)!!
            assertEquals("durable response",job.result);assertEquals(1,job.attempts)
        }
    }
    @Test fun allTargetsShareQueueAndSelectionResultWaitsForUser()=runBlocking<Unit> {
        Library(File(temp.root,"targets.db")).use {lib ->
            val q=lib.s.recognitionJobs
            for(kind in RecognitionTarget.entries)q.add(kind,kind.name)
            repeat(3) {val job=q.claim(100)!!;q.saveResult(job,job.kind.name);if(job.kind!=RecognitionTarget.SELECTION)q.complete(job) else q.release(job)}
            assertNull(q.claim(999999))
            val selection=q.list().single {it.kind==RecognitionTarget.SELECTION}
            assertEquals(RecognitionJobState.READY,selection.state);assertEquals("SELECTION",selection.result)
        }
    }
    @Test fun abandonedLeaseExpiresButAnotherReplicaCannotSendIt()=runBlocking<Unit> {
        val file=File(temp.root,"lease.db")
        val old=Library(file).use {lib->val q=lib.s.recognitionJobs;q.add();q.claim(100,1000)!!}
        Library(file).use {lib->val q=lib.s.recognitionJobs;assertNull(q.claim(1099));val new=q.claim(1100)!!;assertNotEquals(old.lease,new.lease);assertFalse(q.owns(old))}
        // Same author is normal; using another local scope here models copied data,
        // without attempting a second library enrollment or changing its author.
        Library(file).use {lib ->
            val foreign=RecognitionQueue(lib.db,lib.writer,Library.B)
            assertTrue(foreign.list().isEmpty());assertNull(foreign.claim(Long.MAX_VALUE-600001))
        }
    }
    @Test fun authenticationFailureWaitsForExplicitRetryAndBackoffIsBounded()=runBlocking<Unit> {
        Library(File(temp.root,"blocked.db")).use {lib ->
            val q=lib.s.recognitionJobs;q.add();val job=q.claim(100)!!
            q.failed(job,100,false,"http_401")
            assertNull(q.claim(999999));assertEquals(RecognitionJobState.BLOCKED,q.get(job.id)!!.state)
            q.retry(job.id,200);assertNotNull(q.claim(200))
            assertEquals(5000,RecognitionQueue.retryDelay(1));assertEquals(15*60_000,RecognitionQueue.retryDelay(100))
        }
    }
    @Test fun newNetworkWakesOfflineWorkButHonorsProviderBackoff()=runBlocking<Unit> {
        Library(File(temp.root,"network.db")).use {lib ->
            val q=lib.s.recognitionJobs;q.add(target="offline");val offline=q.claim(100)!!;q.failed(offline,100,true,"offline")
            q.add(target="rate-limit");val rate=q.claim(100)!!;q.failed(rate,100,true,"http_429",60000)
            q.networkAvailable(200)
            assertEquals(offline.id,q.claim(200)!!.id)
            assertNull(q.claim(200));assertEquals(60100,q.get(rate.id)!!.nextAttempt)
        }
    }
}
