package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class RecognitionJobRunnerTest {
    @get:Rule val temp=TemporaryFolder()
    private class Handler:RecognitionJobHandler {
        var current=true;var uploads=0;var publications=0;var renders=0
        var request:suspend ()->String={"fixture transcription"}
        var publication:suspend ()->Boolean={true}
        override suspend fun current(job:RecognitionJob)=current
        override suspend fun render(job:RecognitionJob)=byteArrayOf(1).also {renders++}
        override suspend fun transcribe(job:RecognitionJob,image:ByteArray):String {uploads++;return request()}
        override suspend fun publish(job:RecognitionJob,text:String):Boolean {publications++;return publication()}
    }
    private suspend fun RecognitionQueue.add(kind:RecognitionTarget=RecognitionTarget.PAGE)=enqueue(kind,"target","a".repeat(64),"b".repeat(64),"{}",0)
    @Test fun offlineRetryPublishesOnceAndDoesNotSpin()=runBlocking<Unit> {
        Library(File(temp.root,"offline.db")).use {lib ->
            val q=lib.s.recognitionJobs;val job=q.add();val h=Handler();var now=0L
            h.request={throw RecognitionRequestFailure(true,"offline")}
            val runner=RecognitionJobRunner(q,h) {now}
            assertTrue(runner.runOne());assertFalse(runner.runOne())
            assertEquals(RecognitionJobState.QUEUED,q.get(job.id)!!.state)
            h.request={"recognized"};now=5000
            assertTrue(runner.runOne());assertFalse(runner.runOne())
            assertEquals(2,h.uploads);assertEquals(1,h.publications)
            assertEquals(RecognitionJobState.COMPLETE,q.get(job.id)!!.state)
        }
    }
    @Test fun publicationRetryUsesStoredResponseWithoutReupload()=runBlocking<Unit> {
        Library(File(temp.root,"publish.db")).use {lib ->
            val q=lib.s.recognitionJobs;q.add();val h=Handler();var now=0L
            h.publication={error("storage unavailable")}
            val runner=RecognitionJobRunner(q,h) {now};runner.runOne()
            assertEquals(RecognitionJobState.READY,q.list().single().state)
            now=5000;h.publication={true};runner.runOne()
            assertEquals(1,h.uploads);assertEquals(1,h.renders);assertEquals(2,h.publications)
        }
    }
    @Test fun changedInputOrProviderCannotPublishAnOldReply()=runBlocking<Unit> {
        Library(File(temp.root,"stale.db")).use {lib ->
            val q=lib.s.recognitionJobs;q.add();val h=Handler()
            h.request={h.current=false;"obsolete"}
            RecognitionJobRunner(q,h) {0}.runOne()
            assertEquals(0,h.publications);assertEquals(RecognitionJobState.CANCELLED,q.list().single().state)
        }
    }
    @Test fun cancelledRequestCannotCancelOrCompleteTheUsersNewRetry()=runBlocking<Unit> {
        Library(File(temp.root,"cancel-retry.db")).use {lib ->
            val q=lib.s.recognitionJobs;val job=q.add();val h=Handler()
            h.request={q.cancel(job.id);q.retry(job.id,0);"old response"}
            RecognitionJobRunner(q,h) {0}.runOne()
            assertEquals(RecognitionJobState.QUEUED,q.get(job.id)!!.state)
            assertNull(q.get(job.id)!!.result);assertEquals(0,h.publications)
        }
    }
    @Test fun selectionResultWaitsForExplicitRetrieval()=runBlocking<Unit> {
        Library(File(temp.root,"selection.db")).use {lib ->
            val q=lib.s.recognitionJobs;val job=q.add(RecognitionTarget.SELECTION);val h=Handler()
            val runner=RecognitionJobRunner(q,h) {0};runner.runOne()
            assertFalse(runner.runOne());assertEquals(0,h.publications)
            assertEquals("fixture transcription",q.get(job.id)!!.result)
        }
    }
    @Test fun pauseCancelsRequestAndReleasesLeaseForResume()=runBlocking<Unit> {
        Library(File(temp.root,"pause.db")).use {lib ->
            val q=lib.s.recognitionJobs;val job=q.add();val h=Handler();val started=CompletableDeferred<Unit>()
            h.request={started.complete(Unit);awaitCancellation()}
            val task=launch {RecognitionJobRunner(q,h) {0}.runOne()}
            started.await();task.cancelAndJoin()
            assertEquals(RecognitionJobState.QUEUED,q.get(job.id)!!.state)
            assertNull(q.get(job.id)!!.lease);assertEquals(0,h.publications)
        }
    }
}
