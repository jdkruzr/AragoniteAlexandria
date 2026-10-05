package com.aragonite.alexandria.app.notes

import java.io.File
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Incremental guard for extracted surfaces, not a claim that the whole app is localized. */
class SettingsResourcesTest {
    private val main = listOf(File("src/main"),File("app/notes/src/main")).first { it.isDirectory }

    @Test fun `data settings use Restore instead of a separate ForestNote import card`() {
        val inventory=File(main,"kotlin/com/aragonite/alexandria/app/notes/SharedSettingsInventory.kt").readText()
        assertFalse(inventory.contains("settings_plan_import"))
        val page=File(main,"kotlin/com/aragonite/alexandria/app/notes/SharedSettingsView.kt").readText()
        assertTrue(page.contains("\"backupImport\""))
        assertTrue(inventory.contains("R.id.btn_restore_library"))
    }

    @Test fun `shared settings and language editor keep labels in resources`() {
        for(name in listOf("SharedSettingsView.kt","HandwritingLanguageEditor.kt")) {
            val source=File(main,"kotlin/com/aragonite/alexandria/app/notes/$name").readText()
            assertFalse(Regex("set(?:Text|Title|Message)\\(\"").containsMatchIn(source),name)
        }
        val writer=File(main,"kotlin/com/aragonite/alexandria/app/notes/WriterHostActivity.kt").readText()
        assertTrue(writer.contains("language = { handwritingLanguage() }"))
        assertTrue(writer.contains("HandwritingPreferences.shared(this).current()"))
        assertFalse(writer.contains("val langTag = DeviceOcrScheduler.DEFAULT_LANG"))
    }

    @Test fun `settings layout has no inline presentation strings`() {
        val source=File(main,"res/layout/view_settings.xml").readText()
        assertFalse(Regex("android:(?:text|hint|contentDescription)=\"(?![@?])").containsMatchIn(source))
    }

    @Test fun `extracted settings code uses resources for presentation`() {
        val source=File(main,"kotlin/com/aragonite/alexandria/app/notes/SettingsView.kt").readText()
        for(pattern in listOf("text\\s*=\\s*\"", "set(?:Text|Title|Message|PositiveButton|NegativeButton)\\(\"", "Toast\\.makeText\\([^,]+,\\s*\"")) {
            assertFalse(Regex(pattern).containsMatchIn(source),pattern)
        }
        assertTrue(source.contains("getQuantityString(R.plurals.settings_task_retries"))
        // Protocol syntax and persistence keys must not be translated as UI.
        assertTrue(source.contains(".method(\"PROPFIND\""))
        assertTrue(source.contains("const val KEY_START_VIEW = \"start_view\""))
    }
}
