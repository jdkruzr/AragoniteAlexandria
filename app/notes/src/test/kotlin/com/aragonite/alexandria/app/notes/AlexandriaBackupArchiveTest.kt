package com.aragonite.alexandria.app.notes

import java.io.*
import java.nio.file.Files
import java.util.zip.*
import kotlin.test.*

class AlexandriaBackupArchiveTest {
    private fun test(body: (File) -> Unit) {
        val root=Files.createTempDirectory("alexandria-backup-test").toFile()
        try {body(root)} finally {root.deleteRecursively()}
    }
    private fun archive(root: File): ByteArray {
        val source=File(root,"source").apply {writeBytes(ByteArray(200000) {(it%251).toByte()})}
        return ByteArrayOutputStream().also {AlexandriaBackupArchive.write(source,it)}.toByteArray()
    }
    private fun rewrite(bytes:ByteArray,manifest:(String)->String={it},db:(ByteArray)->ByteArray={it},extra:String?=null):ByteArray {
        val output=ByteArrayOutputStream()
        ZipOutputStream(output).use {out -> ZipInputStream(bytes.inputStream()).use {input ->
            while(true) {
                val entry=input.nextEntry ?: break
                val data=input.readBytes()
                out.putNextEntry(ZipEntry(entry.name))
                out.write(if(entry.name=="manifest.json") manifest(data.decodeToString()).encodeToByteArray() else db(data));out.closeEntry()
            }
            if(extra!=null) {out.putNextEntry(ZipEntry(extra));out.write(byteArrayOf(1));out.closeEntry()}
        }}
        return output.toByteArray()
    }
    @Test fun roundTripIsByteExactAndDoesNotCloseOverAFilePath()=test {root ->
        val bytes=archive(root);val target=File(root,"restored")
        AlexandriaBackupArchive.extract(bytes.inputStream(),target)
        assertContentEquals(File(root,"source").readBytes(),target.readBytes())
    }
    @Test fun existingDestinationIsNeverTruncated()=test {root ->
        val bytes=archive(root);val target=File(root,"restored").apply {writeText("keep")}
        assertFails {AlexandriaBackupArchive.extract(bytes.inputStream(),target)}
        assertEquals("keep",target.readText())
    }
    @Test fun damagedUnsupportedOversizedAndUnexpectedEntriesLeaveNoPublishedFile()=test {root ->
        val bytes=archive(root)
        val variants=listOf(
            rewrite(bytes,manifest={it.replace("\"version\":1","\"version\":9")}),
            rewrite(bytes,manifest={it.replace("\"credentialsIncluded\":false","\"credentialsIncluded\":true")}),
            rewrite(bytes,db={it.copyOf().apply {this[20]=99}}),
            rewrite(bytes,db={it.copyOf(it.size-1)}),
            rewrite(bytes,db={it+byteArrayOf(1)}),
            rewrite(bytes,extra="../../escape"),
            rewrite(bytes,extra="extra.sqlite"),
            bytes.copyOf(60))
        for((index,broken) in variants.withIndex()) {
            val target=File(root,"bad-$index")
            assertFails {AlexandriaBackupArchive.extract(broken.inputStream(),target)}
            assertFalse(target.exists())
        }
        assertFails {AlexandriaBackupArchive.extract(bytes.inputStream(),File(root,"large"),maxBytes=1000)}
        assertFalse(File(root,"large").exists())
    }
    @Test fun missingManifestAndDatabaseAreRejected()=test {root ->
        val bytes=ByteArrayOutputStream().also {ZipOutputStream(it).use {zip -> zip.putNextEntry(ZipEntry("library.sqlite"));zip.write(ByteArray(100))}}.toByteArray()
        assertFails {AlexandriaBackupArchive.extract(bytes.inputStream(),File(root,"target"))}
    }
    @Test fun scrubbingPreservesUnrecognizedSettings() {
        val json=BackupArchive.settingsWithoutCredentials("""{"future":{"answer":42},"syncPassword":"SECRET"}""")
        assertTrue(json.contains("\"future\":{\"answer\":42}"));assertFalse(json.contains("SECRET"))
    }
}
