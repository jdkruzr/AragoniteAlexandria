package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.app.notes.recovery.AndroidRecoveryDatabase
import com.aragonite.alexandria.app.notes.recovery.RecoveryInspection
import kotlinx.coroutines.*
import java.io.*
import java.nio.file.Files
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.READ
import java.util.UUID

/** Never opens a recovered database as a writable replica, selects it, or copies private credentials. */
internal class SharedLibraryBackups(private val root: File) {
    data class Verified(val file: File, val inspection: RecoveryInspection)
    data class Copy(val name:String,val modified:Long,val bytes:Long)
    suspend fun copies():List<Copy> = withContext(Dispatchers.IO) {
        root.listFiles()?.filter {it.name.matches(Regex("recovery-[0-9a-f-]{36}\\.sqlite")) && it.isFile}
            ?.sortedByDescending {it.lastModified()}?.map {Copy(it.name,it.lastModified(),it.length())} ?: emptyList()
    }
    suspend fun inspect(name:String):Verified = withContext(Dispatchers.IO) {
        require(name.matches(Regex("recovery-[0-9a-f-]{36}\\.sqlite")))
        val file=File(root.canonicalFile,name).absoluteFile
        check(file.canonicalFile==file && file.isFile)
        check(listOf("-wal","-shm","-journal").none {File(file.path+it).exists()})
        Verified(file,AndroidRecoveryDatabase().inspect(file))
    }
    suspend fun export(snapshot: suspend (File) -> Unit, output: () -> OutputStream): RecoveryInspection = withContext(Dispatchers.IO) {
        check(root.mkdirs() || root.isDirectory)
        val stage = File(root, "export-${UUID.randomUUID()}.stage")
        try {
            // NotebookStore's queued SQLite operation must finish before cleanup can unlink its target.
            withContext(NonCancellable) { snapshot(stage) }
            currentCoroutineContext().ensureActive()
            BackupArchive.scrubLegacyCredentials(stage)
            val inspection = AndroidRecoveryDatabase().inspect(stage.canonicalFile)
            output().use { AlexandriaBackupArchive.write(stage, it) }
            inspection
        } finally { stage.delete() }
    }
    suspend fun import(input: () -> InputStream): Verified = withContext(Dispatchers.IO) {
        check(root.mkdirs() || root.isDirectory)
        val stage = File(root, "import-${UUID.randomUUID()}.stage").canonicalFile
        try {
            input().use { AlexandriaBackupArchive.extract(it, stage) }
            val inspection = AndroidRecoveryDatabase().inspect(stage)
            val target = File(root, "recovery-${UUID.randomUUID()}.sqlite").canonicalFile
            check(stage.setReadOnly())
            Files.move(stage.toPath(), target.toPath()) // No REPLACE_EXISTING.
            FileChannel.open(root.toPath(), READ).use { it.force(true) }
            Verified(target, inspection)
        } finally { stage.delete() }
    }
    suspend fun latest(): Verified? = withContext(Dispatchers.IO) {
        val file = root.listFiles()?.filter { it.name.matches(Regex("recovery-[0-9a-f-]{36}\\.sqlite")) && it.isFile }
            ?.maxByOrNull { it.lastModified() } ?: return@withContext null
        Verified(file, AndroidRecoveryDatabase().inspect(file.canonicalFile))
    }
}
