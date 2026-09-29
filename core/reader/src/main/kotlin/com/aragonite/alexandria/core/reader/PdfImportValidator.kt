package com.aragonite.alexandria.core.reader

import java.io.File
import java.io.RandomAccessFile

/** Bounded container preflight, not a second PDF parser. Full structure/password
 * handling belongs to the packaged renderer. Preserve encrypted bytes verbatim. */
internal object PdfImportValidator {
    fun validate(file:File):VersionedJson=RandomAccessFile(file,"r").use {f ->
        require(f.length()>=20) {"Truncated PDF"}
        val head=ByteArray(minOf(1024L,f.length()).toInt());f.readFully(head)
        require(Regex("%PDF-(1\\.[0-7]|2\\.0)[\\r\\n\\t ]").containsMatchIn(head.toString(Charsets.ISO_8859_1))) {"Invalid PDF header"}
        val tail=ByteArray(minOf(65536L,f.length()).toInt());f.seek(f.length()-tail.size);f.readFully(tail)
        val end=tail.toString(Charsets.ISO_8859_1)
        require(end.contains("%%EOF") && Regex("startxref\\s+[0-9]+\\s+%%EOF").containsMatchIn(end)) {"Incomplete PDF trailer"}
        VersionedJson("""{"version":1,"title":"PDF Document","format":"PDF"}""")
    }
}
