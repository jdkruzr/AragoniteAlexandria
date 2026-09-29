package com.aragonite.alexandria.core.ink

import org.junit.Test
import kotlin.test.*

class FountainTaperTest {
    private fun line(step: Int = 10) = Stroke(id="taper", penWidthMin=20, penWidthMax=100,
        points=(0..2000 step step).map {StrokePoint(it, 100, 500, it.toLong(), .3f, .7f)})
    private fun width(stroke: Stroke, x: Int) = stroke.points.first {it.x==x}.let {
        PressureCurve.width(it.pressure,stroke.penWidthMin,stroke.penWidthMax)
    }

    @Test fun `off preserves exact original ink and other brushes ignore taper`() {
        val original=line()
        assertSame(original,FountainTaper.NONE.finish(original))
        for(kind in BrushKind.entries.filter {it!=BrushKind.FOUNTAIN}) {
            val other=original.copy(brushKind=kind)
            assertSame(other,FountainTaper(3,3).finish(other))
        }
    }

    @Test fun `ends are independent and body retains pressure driven width`() {
        val original=line()
        for(start in 0..3) for(end in 0..3) {
            val result=FountainTaper(start,end).finish(original)
            assertEquals(original.id,result.id)
            assertEquals(original.brushSeed,result.brushSeed)
            assertEquals(original.brushVersion,result.brushVersion)
            assertEquals(width(original,1000),width(result,1000),.2f)
            assertEquals(if(start==0)width(original,0) else 0f,width(result,0),.2f)
            assertEquals(if(end==0)width(original,2000) else 0f,width(result,2000),.2f)
            assertTrue(result.points.all {it.pressure in 0..1000 && it.y==100})
            assertTrue(result.points.zipWithNext().all {(a,b)->a.x<=b.x && a.timestampMs<=b.timestampMs})
        }
        assertTrue(original.points.all {it.pressure==500})
    }

    @Test fun `longer levels taper farther into the stroke`() {
        val original=line()
        val short=FountainTaper(1,1).finish(original)
        val medium=FountainTaper(2,2).finish(original)
        val long=FountainTaper(3,3).finish(original)
        assertTrue(width(short,100)>width(medium,100))
        assertTrue(width(medium,100)>width(long,100))
        assertTrue(width(short,1900)>width(medium,1900))
        assertTrue(width(medium,1900)>width(long,1900))
    }

    @Test fun `sample density does not change the width profile`() {
        val sparse=FountainTaper(2,3).finish(line(100))
        val dense=FountainTaper(2,3).finish(line(10))
        for(x in 0..2000 step 100) assertEquals(width(sparse,x),width(dense,x),.2f)
    }

    @Test fun `sparse and tiny strokes get a body without unbounded point growth`() {
        for(length in listOf(3,10,100,1000000)) {
            val source=line().copy(points=listOf(StrokePoint(0,100,500,0),StrokePoint(length,100,500,100)))
            val result=FountainTaper(3,3).finish(source)
            assertTrue(result.points.size<=source.points.size+146)
            assertTrue(result.points.any {it.pressure>100},"Tiny strokes must not disappear")
            assertEquals(0,result.points.first().pressure);assertEquals(0,result.points.last().pressure)
        }
    }

    @Test fun `stationary dots remain visible and invalid settings fall back to off`() {
        for(points in listOf(emptyList(),listOf(StrokePoint(5,5,900,0)),listOf(StrokePoint(5,5,900,0),StrokePoint(5,5,0,10)))) {
            val dot=Stroke(points=points)
            assertSame(dot,FountainTaper(3,3).finish(dot))
        }
        assertEquals(FountainTaper.NONE,FountainTaper.fromSettings(-1,4))
        assertEquals(FountainTaper(2,0),FountainTaper.fromSettings(2,Int.MAX_VALUE))
    }

    @Test fun `builder keeps native preview samples separate from completed taper`() {
        val builder=StrokeBuilder(penWidthMin=20,penWidthMax=100,fountainTaper=FountainTaper(2,3))
        line().points.forEach(builder::addPoint)
        val preview=builder.toStroke()
        val completed=builder.finish()
        assertEquals(20,preview.penWidthMin);assertTrue(preview.points.all {it.pressure==500})
        assertEquals(0,completed.penWidthMin);assertEquals(0,completed.points.first().pressure)
        assertEquals(preview,builder.toStroke())
        assertEquals(completed,builder.finish(),"Finishing must not re-taper the builder")
    }
}
