package com.aragonite.alexandria.app.notes

import android.content.Context
import android.view.View
import org.json.JSONObject

/** Called by the trusted reader's existing message worker, never by book frames. */
internal class ReaderLocaleResources(private val context: Context) {
    private val manifest by lazy {
        context.assets.open("readerlab/reader-strings.json").bufferedReader().use { JSONObject(it.readText()) }
    }
    private fun id(key: String, type: String): Int =
        context.resources.getIdentifier(key, type, context.packageName).also { check(it != 0) { "Missing reader resource: $key" } }

    fun configuration(): JSONObject {
        val strings = JSONObject()
        manifest.getJSONObject("strings").keys().forEach { key -> strings.put(key, context.getString(id(key, "string"))) }
        return JSONObject().put("locale", context.resources.configuration.locales[0].toLanguageTag())
            .put("direction", if (context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) "rtl" else "ltr")
            .put("strings", strings)
    }

    fun quantities(samples: JSONObject): JSONObject {
        require(samples.length() in 1..6)
        val counts = samples.keys().asSequence().associateWith { category ->
            require(category in setOf("zero", "one", "two", "few", "many", "other"))
            samples.getInt(category).also { require(it in 0..1_000_000) }
        }
        val plurals = JSONObject()
        manifest.getJSONObject("plurals").keys().forEach { key ->
            val resource = id(key, "plurals")
            plurals.put(key, JSONObject().apply {
                counts.forEach { (category, count) -> put(category, context.resources.getQuantityString(resource, count)) }
            })
        }
        return plurals
    }
}
