package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.ReaderInk
import com.aragonite.alexandria.core.reader.StoredRecord
import org.junit.Test
import kotlin.test.*

class FountainTaperReaderCodecTest {
    @Test fun `finished taper fits existing reader contract and decodes losslessly`() {
        val stroke=FountainTaper(2,3).finish(Stroke(id="reader-taper",penWidthMin=20,penWidthMax=100,
            points=(0..2000 step 100).map {StrokePoint(it,100,500,it.toLong(),.3f,.7f)}))
        val ink=ReaderInkCodec.encode(stroke)
        assertEquals(200L,ReaderInk.bottom(ink))
        val row=StoredRecord(stroke.id,mapOf("color" to ink.color.toLong(),"pen_width_min" to ink.widthMin,
            "pen_width_max" to ink.widthMax,"brush_kind" to ink.brushKind,"brush_version" to ink.brushVersion,
            "brush_seed" to ink.brushSeed,"points" to ink.points,"point_dynamics" to ink.dynamics),null)
        assertEquals(stroke,ReaderInkCodec.decode(row))
        assertEquals(ReaderInk.fingerprint(10000,1000,listOf(ink)),
            ReaderInk.fingerprint(10000,1000,listOf(ReaderInkCodec.encode(ReaderInkCodec.decode(row)))))
    }
}
