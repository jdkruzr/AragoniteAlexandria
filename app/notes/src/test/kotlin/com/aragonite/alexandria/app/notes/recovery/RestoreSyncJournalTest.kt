package com.aragonite.alexandria.app.notes.recovery

import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.core.reader.LibrarySnapshot
import org.junit.Test
import kotlin.test.*

class RestoreSyncJournalTest {
    private class Backend:KeyValueBackend {
        var raw:String?=null;var fail=false
        override fun readStrict(key:String)=raw
        override fun putDurably(key:String,value:String):Boolean {if(fail)return false;raw=value;return true}
        override fun getString(key:String)=error("Strict only")
        override fun putString(key:String,value:String)=error("Durable only")
        override fun remove(key:String)=error("No delete")
    }
    private val actor="00000000000000000000000001"
    private val request=RestoreSyncJournal.Request("a".repeat(64),true,"/private/working.forestnote",null,
        ReplicaCredentialScope("https://example.test/prefix","author","00000000000000000000000002",actor),
        LibrarySnapshot.Baseline("b".repeat(64),"c".repeat(64),actor,7,0))
    @Test fun exactIntentSurvivesRestartAndCompletesOnlyOnce() {
        val b=Backend();val j=RestoreSyncJournal(b,"fixture")
        assertNull(j.read());j.begin(request);j.begin(request)
        assertEquals(request,RestoreSyncJournal(b,"fixture").read())
        assertFails {j.begin(request.copy(id="d".repeat(64)))}
        assertFails {j.finish(request.copy(id="d".repeat(64)))}
        j.finish(request);assertNull(j.read());assertFails {j.finish(request)}
    }
    @Test fun failedPrivateCommitDoesNotAuthorizeAReplacement() {
        val b=Backend().apply{fail=true};val j=RestoreSyncJournal(b,"fixture")
        assertFails {j.begin(request)};assertNull(j.read())
        b.fail=false;j.begin(request);b.fail=true
        assertFails {j.finish(request)};assertEquals(request,j.read())
    }
    @Test fun malformedOrUnexpectedFieldsNeverMeanNoPendingOperation() {
        val b=Backend();val j=RestoreSyncJournal(b,"fixture")
        for(raw in listOf("{}","",request.json().toString().dropLast(1)+",\"password\":\"not-permitted\"}")) {
            b.raw=raw;assertFails {j.read()}
        }
    }
    @Test fun noCredentialsCanAppearInJournalAndTargetMustMatchOwner() {
        val raw=request.json().toString()
        assertFalse(raw.contains("password"));assertFalse(raw.contains("token"))
        assertFails {request.copy(target=request.target.copy(replica="00000000000000000000000003"))}
        assertFails {request.copy(id="../outside")}
        assertEquals(request.copy(publish=false),RestoreSyncJournal.Request.parse(request.copy(publish=false).json().toString()))
    }
    @Test fun supersessionIsAtomicAndCannotReauthorizePublication() {
        val b=Backend();val j=RestoreSyncJournal(b,"fixture");j.begin(request)
        val next=request.copy(id="d".repeat(64),publish=false,baseline=request.baseline.copy(generation="e".repeat(64)))
        assertFails {j.supersede(request,next.copy(publish=true))}
        assertFails {j.supersede(request,next.copy(baseline=request.baseline))}
        assertFails {j.supersede(request,next.copy(target=next.target.copy(server="https://different.test")))}
        b.fail=true;assertFails {j.supersede(request,next)};assertEquals(request,j.read())
        b.fail=false;j.supersede(request,next)
        assertEquals(next,RestoreSyncJournal(b,"fixture").read())
        assertFails {j.supersede(request,next)}
    }
}
