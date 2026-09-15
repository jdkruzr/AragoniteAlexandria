package com.aragonite.alexandria.app.notes

import kotlinx.serialization.json.*
import java.io.*
import java.security.MessageDigest
import java.util.zip.*

/** Streaming, versioned envelope. Paths in an archive are never used as filesystem paths.
 * SHA-256 detects damage, not authenticity: imported databases still require schema/integrity checks. */
internal object AlexandriaBackupArchive {
    const val EXTENSION = ".alexandria-backup"
    const val MAX_BYTES = 64L * 1024 * 1024 * 1024
    private const val DATABASE = "library.sqlite"
    private const val MANIFEST = "manifest.json"
    fun hash(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun write(database: File, output: OutputStream) {
        require(database.length() in 100..MAX_BYTES)
        val manifest = buildJsonObject {
            put("format", "alexandria-backup"); put("version", 1)
            put("databaseBytes", database.length()); put("sha256", hash(database))
            put("credentialsIncluded", false)
        }
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST)); zip.write(manifest.toString().encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry(DATABASE)); database.inputStream().use { it.copyTo(zip, 64 * 1024) }; zip.closeEntry()
        }
    }
    fun extract(input: InputStream, destination: File, maxBytes: Long = MAX_BYTES) {
        require(!destination.exists()) { "Destination already exists" }
        var created = false
        try {
            ZipInputStream(input).use { zip ->
                require(zip.nextEntry?.let { !it.isDirectory && it.name == MANIFEST } == true)
                val bytes = ByteArrayOutputStream()
                copyBounded(zip, bytes, 4096)
                val manifest = Json.parseToJsonElement(bytes.toString("UTF-8")).jsonObject
                require(manifest.getValue("format").jsonPrimitive.content == "alexandria-backup")
                require(manifest.getValue("version").jsonPrimitive.int == 1)
                require(manifest.getValue("credentialsIncluded").jsonPrimitive.boolean == false)
                val size = manifest.getValue("databaseBytes").jsonPrimitive.long
                require(size in 100..maxBytes)
                val hash = manifest.getValue("sha256").jsonPrimitive.content
                require(hash.matches(Regex("[0-9a-f]{64}")))
                zip.closeEntry()
                require(zip.nextEntry?.let { !it.isDirectory && it.name == DATABASE } == true)
                // CREATE_NEW semantics: never truncate an existing recovery file.
                require(destination.createNewFile()); created = true
                FileOutputStream(destination).use { out ->
                    require(copyBounded(zip, out, size) == size); out.fd.sync()
                }
                zip.closeEntry()
                require(zip.nextEntry == null) { "Unexpected archive entry" }
                require(hash(destination) == hash) { "Backup checksum mismatch" }
            }
        } catch (failure: Exception) {
            if (created) destination.delete()
            throw failure
        }
    }
    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val n = input.read(buffer); if (n < 0) break
            require(n.toLong() <= limit - total) { "Backup exceeds declared size or safety limit" }
            output.write(buffer, 0, n); total += n
        }
        return total
    }
}
