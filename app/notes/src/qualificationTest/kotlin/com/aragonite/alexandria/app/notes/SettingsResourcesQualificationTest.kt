package com.aragonite.alexandria.app.notes

import android.view.LayoutInflater
import android.view.ContextThemeWrapper
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Presentation-only: no store, credentials, network client or model manager is constructed. */
class SettingsResourcesQualificationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext

    @Test fun buttonsHaveSubtleFillWhilePanelsAndInputsStayWhite() {
        instrumentation.runOnMainSync {
            fun pixel(drawable:android.graphics.drawable.Drawable):Int {
                val bitmap=android.graphics.Bitmap.createBitmap(120,80,android.graphics.Bitmap.Config.ARGB_8888)
                return try {
                    drawable.setBounds(0,0,120,80);drawable.draw(android.graphics.Canvas(bitmap));bitmap.getPixel(60,40)
                } finally {bitmap.recycle()}
            }
            val button=android.widget.Button(context)
            LibrarySurfaceStyle.action(button)
            button.clearFocus();button.isPressed=false
            val fill=context.getColor(R.color.eink_ui_button_fill)
            assertEquals(fill,pixel(button.background));assertEquals(android.graphics.Color.BLACK,button.currentTextColor)
            assertTrue(android.graphics.Color.red(fill) in 235..249)
            assertEquals(android.graphics.Color.WHITE,pixel(LibrarySurfaceStyle.surface(context)))
            val input=android.widget.EditText(context);LibrarySurfaceStyle.input(input)
            assertEquals(android.graphics.Color.WHITE,pixel(input.background))
            button.isPressed=true;assertEquals(android.graphics.Color.BLACK,pixel(button.background))
            assertEquals(android.graphics.Color.WHITE,button.currentTextColor)
            button.isPressed=false;button.isEnabled=false
            assertEquals(android.graphics.Color.WHITE,pixel(button.background))
            assertEquals(android.graphics.Color.DKGRAY,button.currentTextColor)
            button.isEnabled=true;LibrarySurfaceStyle.action(button,primary=true)
            assertEquals(android.graphics.Color.BLACK,pixel(button.background))
        }
    }

    @Test fun settingsLayoutInflatesWithResourceLabels() {
        instrumentation.runOnMainSync {
            val themed=ContextThemeWrapper(context,android.R.style.Theme_Material_Light_NoActionBar)
            val view=LayoutInflater.from(themed).inflate(R.layout.view_settings,null,false)
            assertEquals(context.getString(R.string.settings_save_credentials),view.findViewById<TextView>(R.id.btn_sync_save).text)
            assertEquals(context.getString(R.string.settings_download_model),view.findViewById<TextView>(R.id.btn_download_recognition_model).text)
            assertEquals(context.getString(R.string.settings_notebook_defaults),view.findViewById<TextView>(R.id.btn_notebook_defaults).text)
        }
    }

    @Test fun formattedMessagesKeepUserTextAndChoosePluralForms() {
        val config=android.content.res.Configuration(context.resources.configuration).apply {setLocale(java.util.Locale.ENGLISH)}
        val english=context.createConfigurationContext(config)
        val title="User %s / 100% / 文本"
        assertEquals("$title · 1 retry",english.resources.getQuantityString(R.plurals.settings_task_retries,1,title,1))
        assertEquals("$title · 3 retries",english.resources.getQuantityString(R.plurals.settings_task_retries,3,title,3))
        assertEquals("Remove the $title recognition model from this device?",english.getString(R.string.settings_delete_model_confirm,title))
        assertEquals("Endpoint test failed: $title",english.getString(R.string.settings_endpoint_failed,title))
        assertEquals("47 mm",english.getString(R.string.settings_pitch_mm,47))
    }
}
