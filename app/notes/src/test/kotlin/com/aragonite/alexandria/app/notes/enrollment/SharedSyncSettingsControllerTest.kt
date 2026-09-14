package com.aragonite.alexandria.app.notes.enrollment

import com.aragonite.alexandria.app.notes.caldav.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Test
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class SharedSyncSettingsControllerTest {
    private class Backend:KeyValueBackend {
        val data=mutableMapOf<String,String>()
        var fail=false
        override fun readStrict(key:String)=data[key]
        override fun putDurably(key:String,value:String):Boolean {if(fail)return false;data[key]=value;return true}
        override fun getString(key:String):String?=error("strict only")
        override fun putString(key:String,value:String):Unit=error("durable only")
        override fun remove(key:String)=error("no reset")
    }
    private val target=ReplicaCredentialScope("https://server.example","author","library","replica")

    @Test fun readOnlyOpenThenConnectThenExplicitEnableAndRestart()=runTest {
        val backend=Backend();val vault=ReplicaCredentialsStore(backend);vault.claimLocal("library","replica")
        val initial=backend.data.toMap();var requests=0;val applied=mutableListOf<ReplicaSyncPolicy>()
        val dispatcher=StandardTestDispatcher(testScheduler)
        val coordinator=ReplicaEnrollmentCoordinator({"library" to "replica"},vault,EnrollmentTransport {_,_,approval ->
            requests++;assertFalse(approval.adoptLegacy);EnrollmentResult.CONFIRMED
        },dispatcher)
        fun create()=SharedSyncSettingsController({"library" to "replica"},vault,coordinator,{_,policy->applied+=policy},dispatcher)
        val controller=create()
        runCurrent();assertEquals(initial,backend.data);assertEquals(0,requests);assertFalse(applied.last().enabled)
        assertFalse(controller.save(ReplicaSyncPolicy(true)))
        assertFalse(controller.connect("http://server.example","author","secret"));assertEquals(initial,backend.data)
        assertFalse(controller.connect("https://server.example/sync/v1","author","secret"));assertEquals(initial,backend.data)
        assertTrue(controller.connect(target.server,target.account,"secret"));runCurrent()
        assertEquals(1,requests);assertEquals(EnrollmentResult.CONFIRMED,controller.state.value.result)
        assertFalse(applied.last().enabled);assertFalse(backend.data.values.any {"secret" in it})
        assertTrue(controller.save(ReplicaSyncPolicy(true,30)));runCurrent()
        assertEquals(ReplicaSyncPolicy(true,30),applied.last());controller.close()
        val reopened=create();runCurrent()
        assertEquals(1,requests);assertEquals(ReplicaSyncPolicy(true,30),applied.last())
        assertTrue(reopened.save(ReplicaSyncPolicy(false,0)));runCurrent();reopened.close()
        val disabled=create();runCurrent();assertEquals(ReplicaSyncPolicy(false,0),applied.last());disabled.close()
    }

    @Test fun responseLossRetainsTargetAndTokenAndDoesNotEnableSync()=runTest {
        val backend=Backend();val vault=ReplicaCredentialsStore(backend);vault.claimLocal("library","replica")
        val dispatcher=StandardTestDispatcher(testScheduler);val hashes=mutableListOf<String>()
        val coordinator=ReplicaEnrollmentCoordinator({"library" to "replica"},vault,EnrollmentTransport {_,hash,_->
            hashes+=hash;if(hashes.size==1) EnrollmentResult.RETRYABLE else EnrollmentResult.CONFIRMED
        },dispatcher)
        val c=SharedSyncSettingsController({"library" to "replica"},vault,coordinator,{_,p->assertFalse(p.enabled)},dispatcher)
        try {
            runCurrent();assertTrue(c.connect(target.server,target.account,"secret"));runCurrent()
            assertEquals(target,c.state.value.target);assertEquals(EnrollmentResult.RETRYABLE,c.state.value.result)
            assertTrue(c.connect("https://different.example","author","secret"));runCurrent()
            assertEquals(EnrollmentResult.DIFFERENT_TARGET,c.state.value.result);assertEquals(1,hashes.size)
            assertTrue(c.connect(target.server,target.account,"secret"));runCurrent()
            assertEquals(2,hashes.size);assertEquals(1,hashes.distinct().size)
        } finally {c.close()}
    }

    @Test fun failedDisableSaveStopsRuntimeAndCannotSilentlyResumeInProcess()=runTest {
        val backend=Backend();val vault=ReplicaCredentialsStore(backend);vault.claimLocal("library","replica")
        val key=vault.prepareEnrollment(target);vault.markEnrolled(target,key.tokenHash)
        vault.saveSyncPolicy("library","replica",ReplicaSyncPolicy(true))
        val dispatcher=StandardTestDispatcher(testScheduler);var running=false
        val c=SharedSyncSettingsController({"library" to "replica"},vault,
            ReplicaEnrollmentCoordinator({"library" to "replica"},vault,EnrollmentTransport {_,_,_->error("No enrollment")},dispatcher),
            {_,p->running=p.enabled},dispatcher)
        try {
            runCurrent();assertTrue(running);backend.fail=true
            assertTrue(c.save(ReplicaSyncPolicy(false)));runCurrent()
            assertFalse(running);assertFalse(c.state.value.available)
            assertFalse(c.save(ReplicaSyncPolicy(true)))
            assertEquals(EnrollmentResult.PRIVATE_STORAGE_UNAVAILABLE,c.state.value.result)
        } finally {c.close()}
    }

    @Test fun malformedScheduleOrMissingOwnershipNeverStartsOrEnrolls()=runTest {
        for(missing in listOf(false,true)) {
            val backend=Backend();val vault=ReplicaCredentialsStore(backend)
            if(!missing) {
                vault.claimLocal("library","replica");vault.saveSyncPolicy("library","replica",ReplicaSyncPolicy())
                backend.data[backend.data.keys.single {it.startsWith("replica.schedule.")}]="broken"
            }
            val before=backend.data.toMap();val dispatcher=StandardTestDispatcher(testScheduler)
            val c=SharedSyncSettingsController({"library" to "replica"},vault,
                ReplicaEnrollmentCoordinator({"library" to "replica"},vault,EnrollmentTransport {_,_,_->error("No enrollment")},dispatcher),
                {_,p->assertFalse(p.enabled)},dispatcher)
            try {runCurrent();assertFalse(c.state.value.available);assertEquals(before,backend.data)} finally {c.close()}
        }
    }
}
