package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.aragonite.alexandria.core.reader.ReaderCollections
import com.aragonite.alexandria.core.reader.VersionedJson
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File

/**
 * productionLab only: imports sample books and creates highlights, empty inline notes and empty
 * sticky notes (to draw into by hand), stars and tags through the app's own paths. Reads
 * `/sdcard/Download/alexandria-seed/seed.json` plus the EPUBs it names. Command ids are derived
 * from the seed, so running it twice changes nothing.
 */
class LabSeedActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scope.launch {
            val report = runCatching { seed() }.fold({ it }, { "Seeding failed: ${it.message}".also { m -> Log.e(TAG, m, it) } })
            Log.i(TAG, report)
            android.widget.Toast.makeText(this@LabSeedActivity, report, android.widget.Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private suspend fun seed(): String {
        val dir = File("/sdcard/Download/alexandria-seed")
        val plan = Json.parseToJsonElement(File(dir, "seed.json").readText()).jsonObject
        val store = checkNotNull(AlexandriaHosts.readyStore(this)) { "Open Alexandria Lab first" }
        val library = store.readerLibraryForQualification(applicationContext.cacheDir)
        val generation = plan["generation"]?.jsonPrimitive?.int ?: 1
        val prefix = "seed$generation-"
        val tags = mutableMapOf<String, String>()
        suspend fun tag(name: String) = tags.getOrPut(name) { library.createTag("seed-tag-${name.filter(Char::isLetterOrDigit)}", name) }
        var books = 0; var annotations = 0
        for (entry in plan.getValue("books").jsonArray.map { it.jsonObject }) {
            val file = File(dir, entry.getValue("file").jsonPrimitive.content)
            val stem = file.nameWithoutExtension.filter(Char::isLetterOrDigit)
            val book = library.importBook("seed-import-$stem", { file.inputStream() }, entry["title"]?.jsonPrimitive?.content).book.id
            books++
            // A newer seed generation replaces annotations an older one left in this book.
            var after = ""
            val stale = mutableListOf<String>()
            do {
                val page = library.annotations(book, after, 64)
                stale += page.ids.filter { it.startsWith("selection-seed") && !it.startsWith("selection-$prefix") }
                after = page.next ?: ""
            } while (page.next != null)
            for (id in stale) runCatching { library.deleteAnnotation("seed-delete-$id".take(120), book, id) }
            for ((n, a) in entry.getValue("annotations").jsonArray.map { it.jsonObject }.withIndex()) {
                val kind = a.getValue("kind").jsonPrimitive.content
                val section = a.getValue("section").jsonPrimitive.int
                val quote = a.getValue("quote").jsonPrimitive.content
                val anchor = if (kind == "sticky") buildJsonObject {
                    put("version", 2); put("presentation", "sticky"); put("section", section); put("start", 0); put("end", 0)
                    put("quote", ""); put("prefix", ""); put("suffix", ""); putJsonObject("target") { put("type", "section") }
                } else buildJsonObject {
                    put("version", 1); put("section", section)
                    put("start", a["start"]?.jsonPrimitive?.int ?: 0); put("end", a["end"]?.jsonPrimitive?.int ?: quote.length)
                    put("quote", quote); put("prefix", a["prefix"]?.jsonPrimitive?.content ?: ""); put("suffix", a["suffix"]?.jsonPrimitive?.content ?: "")
                }
                val command = "$prefix$stem-$n"
                val height = when (kind) { "note" -> 2400L; "sticky" -> 3000L; else -> 0L }
                library.commitSelection(book, command, VersionedJson(anchor.toString()), height)
                library.documentEdit?.let { edit ->
                    // An empty ink object: close the edit now, draw into it later.
                    check(edit.queue.end(false)); check(edit.queue.awaitSettled().terminalCommitted)
                    library.acknowledgeDocumentEdit(edit)
                }
                val target = ReaderCollections.Target(ReaderCollections.Kind.READER_ANNOTATION, "selection-$command")
                val names = a["tags"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                if (names.isNotEmpty()) library.setTags("seed-tags-$command", target, names.map { tag(it) }.toSet())
                if (a["starred"]?.jsonPrimitive?.boolean == true) library.setStarred("seed-star-$command", target, true)
                annotations++
            }
        }
        return "Seeded $books books and $annotations annotations"
    }

    private companion object { const val TAG = "LabSeed" }
}
