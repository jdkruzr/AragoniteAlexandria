package com.aragonite.alexandria.app.notes

import java.io.FilterInputStream
import java.io.InputStream

/** A single HTTP byte range over the immutable, verified renderer lease. */
internal data class ReaderBookRange(val start:Long,val end:Long) {
    val length get()=end-start+1
    companion object {
        fun parse(header:String,size:Long):ReaderBookRange? {
            if(size<=0)return null
            val match=Regex("bytes=([0-9]*)-([0-9]*)").matchEntire(header.trim()) ?: return null
            val (a,b)=match.destructured
            if(a.isEmpty()) {
                val count=b.toLongOrNull()?.takeIf {it>0} ?: return null
                return ReaderBookRange(maxOf(0,size-count),size-1)
            }
            val start=a.toLongOrNull()?.takeIf {it in 0 until size} ?: return null
            val end=if(b.isEmpty())size-1 else b.toLongOrNull()?.let {minOf(it,size-1)} ?: return null
            return if(end>=start)ReaderBookRange(start,end) else null
        }
    }
}
/** WebView receives the stream at byte zero and performs the Range seek itself.
 * available() intentionally reports the underlying full size for its range validation;
 * reads/skips are bounded at the requested absolute end (exclusive). */
internal class ReaderRangeStream(source:InputStream,length:Long):FilterInputStream(source) {
    private var remaining=length
    override fun read():Int=if(remaining<=0)-1 else super.read().also {if(it>=0)remaining--}
    override fun read(bytes:ByteArray,offset:Int,length:Int):Int {
        if(length==0)return 0
        if(remaining<=0)return -1
        return `in`.read(bytes,offset,minOf(length.toLong(),remaining).toInt()).also {if(it>0)remaining-=it}
    }
    override fun skip(n:Long):Long=`in`.skip(minOf(n.coerceAtLeast(0),remaining)).also {remaining-=it}
}
