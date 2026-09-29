package com.aragonite.alexandria.core.reader

import kotlinx.coroutines.runBlocking
import io.rhizome.core.assetDigest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.ByteArrayOutputStream
import kotlin.test.*

class PdfImportTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun pdfOriginalsUseTheSameStreamedAssetPublicationAndReplay()=runBlocking<Unit> {
        // Preflight deliberately does not decrypt or duplicate a structural parser.
        val bytes="%PDF-1.7\n1 0 obj << /Filter /Standard >> endobj\nstartxref\n9\n%%EOF\n".toByteArray()
        Library(File(temp.root,"pdf.db")).use {lib ->
            lib.enable()
            val book=lib.s.imports.importBook("import",temp.root,{bytes.inputStream()})
            assertEquals("application/pdf",book.mediaType);assertEquals(assetDigest(bytes),book.id)
            val output=ByteArrayOutputStream();lib.s.books.streamOriginal(book.id,output);assertContentEquals(bytes,output.toByteArray())
            lib.s.books.rename("rename",book.id,"Encrypted Book")
            assertEquals(book,lib.s.imports.importBook("repeat",temp.root,{bytes.inputStream()}))
            assertEquals("Encrypted Book",lib.s.books.open(book.id)!!.displayTitle)
            Library(File(temp.root,"remote.db"),Library.B).use {remote ->
                remote.enable();remote.apply(lib.ops());assertEquals(book,remote.s.books.open(book.id)!!.book)
            }
            assertFails {lib.s.imports.importBook("truncated",temp.root,{bytes.copyOf(20).inputStream()})}
            assertEquals(1,lib.s.books.list().size)
        }
    }
}
