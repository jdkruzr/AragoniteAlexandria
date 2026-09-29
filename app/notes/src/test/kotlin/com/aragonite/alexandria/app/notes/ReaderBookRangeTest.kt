package com.aragonite.alexandria.app.notes

import org.junit.Test
import kotlin.test.*

class ReaderBookRangeTest {
    @Test fun webViewSeeksOnceFromFullFileSizeAndReadsOnlyTheRequestedRange() {
        val bytes=ByteArray(1000) { (it % 251).toByte() }
        for(header in listOf("bytes=0-19","bytes=300-319","bytes=900-","bytes=-10")) {
            val range=ReaderBookRange.parse(header,bytes.size.toLong())!!
            ReaderRangeStream(bytes.inputStream(),range.end+1).use { stream ->
                // Mirrors WebView InputStreamReader: validate against available,
                // skip the requested start, then read until the bounded EOF.
                assertEquals(bytes.size,stream.available())
                assertEquals(range.start,stream.skip(range.start))
                assertContentEquals(bytes.copyOfRange(range.start.toInt(),range.end.toInt()+1),stream.readBytes())
                assertEquals(-1,stream.read())
                assertEquals(0L,stream.skip(100))
            }
        }
    }
    @Test fun rangesAreBoundedAndMalformedRequestsNeverBecomeWholeFileReads() {
        assertEquals(ReaderBookRange(10,19),ReaderBookRange.parse("bytes=10-19",100))
        assertEquals(ReaderBookRange(90,99),ReaderBookRange.parse("bytes=90-",100))
        assertEquals(ReaderBookRange(90,99),ReaderBookRange.parse("bytes=-10",100))
        assertEquals(ReaderBookRange(0,99),ReaderBookRange.parse("bytes=0-999",100))
        for(header in listOf("bytes=100-101","bytes=9-2","bytes=-0","bytes=-","bytes=0-1,4-5","bytes=999999999999999999999-","other=1-2"))assertNull(ReaderBookRange.parse(header,100))
        ReaderRangeStream(byteArrayOf(1,2,3,4).inputStream(),2).use {assertContentEquals(byteArrayOf(1,2),it.readBytes())}
    }
}
