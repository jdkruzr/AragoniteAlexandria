package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class ReaderStickyAnchorTest {
    @get:Rule val temp=TemporaryFolder()
    private fun anchor(target:String,quote:String="",end:Int=0)=VersionedJson("""{"version":2,"presentation":"sticky","section":0,"start":0,"end":$end,"quote":"$quote","prefix":"","suffix":"","target":$target}""")
    @Test fun portableStickyTargetsKeepInkAndNeverBecomeInlineSelections()=runBlocking<Unit> {
        Library(File(temp.root,"a.db")).use {a -> Library(File(temp.root,"b.db"),Library.B).use {b ->
            a.enable();b.enable();val book=a.book()
            val targets=listOf(anchor("""{"type":"text"}""","word",4),anchor("""{"type":"image","index":1}"""),
                anchor("""{"type":"section"}"""),anchor("""{"type":"page","x":250000,"y":750000}"""))
            for((i,anchor) in targets.withIndex()) {
                a.s.edits.createAnnotation("create$i","note$i",book.id,"session$i",anchor,10000,1000)
                a.s.edits.appendStroke("ink$i","session$i",sampleInk("ink$i"))
                a.s.edits.finish("finish$i","session$i")
                val p=a.s.projections.read("note$i")!!
                assertEquals(ProjectionStatus.READY,p.status);assertEquals(anchor,p.anchor)
                assertTrue(ReaderAnchors.sticky(p.anchor!!))
            }
            b.apply(a.ops())
            for(i in targets.indices) assertEquals(a.s.projections.read("note$i")!!.inputHash,b.s.projections.read("note$i")!!.inputHash)
            val p=a.s.projections.read("note3")!!
            val moved=anchor("""{"type":"page","x":1000000,"y":0}""")
            a.s.edits.reattachAnchor("move","note3",book.id,"move-session",p.anchor!!,p.inputHash!!,moved)
            assertEquals(p.inputHash,a.s.projections.read("note3")!!.inputHash)
            assertEquals(moved,a.s.projections.read("note3")!!.anchor)
            assertFails {a.s.edits.createAnnotation("bad","bad",book.id,"bad-session",anchor("""{"type":"page","x":1000001,"y":0}"""),10000,1000)}
        } }
    }
}
