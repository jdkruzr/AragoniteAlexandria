package com.aragonite.alexandria.app.notes

import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.util.Locale

/** Isolated configuration contexts: never change the device's language or library. */
class ReaderLocaleQualificationTest {
    @Test fun readerUsesAndroidStringsPluralsAndPseudoLocales() {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        for(tag in listOf("en","en-XA","ar-XB")) {
            val context=base.createConfigurationContext(Configuration(base.resources.configuration).apply {setLocales(LocaleList(Locale.forLanguageTag(tag)))})
            val resources=ReaderLocaleResources(context)
            val config=resources.configuration()
            assertEquals(tag,config.getString("locale"))
            assertEquals(if(tag=="ar-XB") "rtl" else "ltr",config.getString("direction"))
            assertEquals(context.getString(R.string.reader_library),config.getJSONObject("strings").getString("reader_library"))
            assertEquals(context.getString(R.string.reader_fountain),context.getString(R.string.penu_fountain))
            if(tag=="en-XA")assertNotEquals("Library",config.getJSONObject("strings").getString("reader_library"))
            val counts=resources.quantities(JSONObject().put("one",1).put("other",2)).getJSONObject("reader_search_results")
            assertEquals(context.resources.getQuantityString(R.plurals.reader_search_results,1),counts.getString("one"))
            assertEquals(context.resources.getQuantityString(R.plurals.reader_search_results,2),counts.getString("other"))
        }
    }
}
