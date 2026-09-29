package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class ReaderTranscriptionTest {
    @get:Rule val temp=TemporaryFolder()
    private suspend fun prepare(lib:Library):String {
        val book=lib.book()
        lib.s.edits.createAnnotation("create","note",book.id,"session",VersionedJson("""{"version":1,"section":0,"start":0,"end":4,"quote":"word","prefix":"","suffix":""}"""),10000,1000)
        lib.s.edits.appendStroke("ink","session",sampleInk("ink"))
        lib.s.edits.finish("finish","session")
        val hash=lib.s.projections.read("note")!!.inputHash!!
        lib.s.state.publishRecognitionIfCurrent("recognize","note",hash,"mlkit",null,"en","marmelade")
        return hash
    }
    @Test fun correctionSurvivesRecognitionAndInkChangesAndCanBeReset()=runBlocking<Unit> {
        Library(File(temp.root,"correction.db")).use {lib ->
            val hash=prepare(lib)
            val original=lib.s.transcriptions.read("note")
            assertEquals("marmelade",original.text);assertFalse(original.corrected)
            lib.s.transcriptions.save("correct","note",hash,original.correctionRevision,"marmalade")
            // Retrying the exact command is harmless, including its now-stale revision.
            lib.s.transcriptions.save("correct","note",hash,original.correctionRevision,"marmalade")
            lib.s.state.publishRecognitionIfCurrent("again","note",hash,"mlkit",null,"en","marmalade??",true)
            val corrected=lib.s.transcriptions.read("note")
            assertEquals("marmalade",corrected.text);assertTrue(corrected.corrected);assertFalse(corrected.needsReview)
            assertFails {lib.s.transcriptions.save("stale","note",hash,original.correctionRevision,"overwrite")}
            lib.s.edits.beginSession("begin","second","note")
            lib.s.edits.appendStroke("more","second",sampleInk("more"))
            lib.s.edits.finish("done","second")
            val changed=lib.s.transcriptions.read("note")
            assertEquals("marmalade",changed.text);assertTrue(changed.needsReview)
            assertFails {lib.s.transcriptions.save("old-ink","note",hash,changed.correctionRevision,"overwrite")}
            lib.s.state.publishRecognitionIfCurrent("new-ink","note",changed.inputHash,"mlkit",null,"en","new ink")
            lib.s.transcriptions.save("reset","note",changed.inputHash,changed.correctionRevision,null)
            val reset=lib.s.transcriptions.read("note")
            assertEquals("new ink",reset.text);assertFalse(reset.corrected);assertFalse(reset.needsReview)
            lib.s.transcriptions.save("empty","note",reset.inputHash,reset.correctionRevision,"")
            assertTrue(lib.s.transcriptions.read("note").corrected)
            assertEquals("",lib.s.transcriptions.read("note").text)
        }
    }
    @Test fun correctionAndExplicitResetConvergeAcrossDevicesAndRestart()=runBlocking<Unit> {
        val aFile=File(temp.root,"a.db");val bFile=File(temp.root,"b.db")
        Library(aFile).use {a -> Library(bFile,Library.B).use {b ->
            a.enable();b.enable();val hash=prepare(a)
            a.s.transcriptions.save("correct","note",hash,"","human text")
            b.apply(a.ops())
            assertEquals(a.s.transcriptions.read("note"),b.s.transcriptions.read("note"))
            val onB=b.s.transcriptions.read("note")
            b.s.transcriptions.save("reset","note",hash,onB.correctionRevision,null)
            a.apply(b.ops())
            assertEquals("marmelade",a.s.transcriptions.read("note").text)
            assertEquals(a.s.transcriptions.read("note"),b.s.transcriptions.read("note"))
        } }
        Library(aFile).use {assertFalse(it.s.transcriptions.read("note").corrected)}
    }
}
