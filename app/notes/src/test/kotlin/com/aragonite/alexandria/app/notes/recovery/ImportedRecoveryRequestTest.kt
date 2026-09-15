package com.aragonite.alexandria.app.notes.recovery

import com.aragonite.alexandria.core.format.NotebookRepository.ReservedIdentity
import kotlin.test.*

class ImportedRecoveryRequestTest {
    private val identity=ReservedIdentity("0".repeat(26),"1".repeat(26))
    private fun request()=ImportedRecoveryActivation.Request("12345678-1234-1234-1234-123456789abc",
        "recovery-12345678-1234-1234-1234-123456789abc.sqlite","a".repeat(64),"/private/current.db",identity,
        SelectedLibrary("prior",identity))
    @Test fun intentRoundTripPinsBothSourcesAndPriorSelection() {
        val r=request();assertEquals(r,ImportedRecoveryActivation.Request.parse(r.json().toString()))
        assertNotEquals(r.keepAttempt,r.freshAttempt)
        val empty=r.copy(currentIdentity=null,expected=null)
        assertEquals(empty,ImportedRecoveryActivation.Request.parse(empty.json().toString()))
    }
    @Test fun malformedIntentCannotBecomeNoPendingRecovery() {
        val original=request().json().toString()
        for(raw in listOf("{}",original.replace("\"version\":1","\"version\":2"),
            original.replace("\"currentActor\":\"${identity.actor}\"","\"currentActor\":null"),
            original.dropLast(1)+",\"unexpected\":true}","x".repeat(8193)))
            assertFails {ImportedRecoveryActivation.Request.parse(raw)}
    }
    @Test fun unsafeNamesHashesAndRelativeSourcePathsAreRejected() {
        assertFails {request().copy(copy="../../library.sqlite")}
        assertFails {request().copy(hash="wrong")}
        assertFails {request().copy(id="../foreign")}
        assertFails {request().copy(current="relative.db")}
    }
}
