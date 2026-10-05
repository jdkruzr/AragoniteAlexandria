package com.aragonite.alexandria.app.notes

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import kotlin.test.*

/** Host-side extraction guard; Android resource selection is checked by instrumentation. */
class ReaderLocaleResourcesTest {
    private val main=listOf(File("src/main"),File("app/notes/src/main")).first {it.isDirectory}
    @Test fun `reader catalog has unique well formed resource keys and valid placeholders`() {
        val doc=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(main,"res/values/reader_chrome.xml"))
        val seen=mutableSetOf<String>()
        for(tag in listOf("string","plurals")) {
            val nodes=doc.getElementsByTagName(tag)
            for(i in 0 until nodes.length) {
                val node=nodes.item(i);val key=node.attributes.getNamedItem("name").nodeValue
                assertTrue(key.startsWith("reader_"));assertTrue(seen.add(key),key)
                assertFalse(Regex("%(?![0-9]+\\\$s|%)").containsMatchIn(node.textContent),key)
            }
        }
        assertTrue(seen.size>150)
    }
    @Test fun `writer dialogs and layout labels stay extracted`() {
        val writer=File(main,"kotlin/com/aragonite/alexandria/app/notes/WriterHostActivity.kt").readText()
        assertFalse(Regex("set(?:Title|Message|PositiveButton|NegativeButton)\\(\"").containsMatchIn(writer))
        File(main,"res/layout").listFiles()!!.filter {it.extension=="xml"}.forEach {file ->
            assertFalse(Regex("android:(?:text|hint|contentDescription)=\"(?![@?])[^\"]*[A-Za-z]").containsMatchIn(file.readText()),file.name)
        }
    }
    @Test fun `locale messages retain trusted bridge and manifest whitelist`() {
        val host=File(main,"kotlin/com/aragonite/alexandria/app/notes/ReaderHostView.kt").readText()
        assertTrue(host.contains("WebViewCompat.addWebMessageListener"))
        assertFalse(host.contains("addJavascriptInterface"))
        assertTrue(host.contains("ReaderResourcePolicy.bridge(origin.toString(),main,web.url)"))
        assertNull(ReaderResourcePolicy.path("${ReaderResourcePolicy.ORIGIN}/assets/readerlab/reader-strings.json"))
        assertNotNull(ReaderResourcePolicy.path("${ReaderResourcePolicy.ORIGIN}/assets/readerlab/reader-strings.js"))
    }
}
