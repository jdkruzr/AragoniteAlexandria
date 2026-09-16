package com.aragonite.alexandria.app.notes

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

/** Isolated selected-owner fixtures; no user's credentials, page uploads or live CalDAV jobs. */
class ConnectedSettingsQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun owner()=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"settings-connected-${UUID.randomUUID()}")},
        executor=Executors.newSingleThreadExecutor(),poster={Handler(Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
    private suspend fun waitFor(block:suspend ()->Boolean)=withTimeout(20000) {while(!block())delay(40)}
    private suspend fun ready(tag:String) {val page=SharedSettingsTestUi.page();waitFor {withContext(Dispatchers.Main) {page.findViewWithTag<View>(tag)?.isEnabled==true && page.contentReady}}}

    @Test fun startupDraftIsInertBackDiscardsAndSavePersistsOnSameOwner()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            val identity=store.readerIdentity();ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            SharedSettingsTestUi.click("settingsSection:STARTUP");ready("startupSave")
            SharedSettingsTestUi.click("startup:LAST_BOOK")
            assertEquals("LIBRARY",store.syncSettings().alexandriaStartView)
            SharedSettingsTestUi.click("settingsBack");SharedSettingsTestUi.click("settingsSection:STARTUP");ready("startupSave")
            val page=SharedSettingsTestUi.page()
            withContext(Dispatchers.Main) {assertTrue(page.findViewWithTag<android.widget.RadioButton>("startup:LIBRARY").isChecked)}
            SharedSettingsTestUi.click("startup:LAST_NOTEBOOK");SharedSettingsTestUi.click("startupSave")
            waitFor {store.syncSettings().alexandriaStartView=="LAST_NOTEBOOK"}
            scenario.recreate();ready("startupSave")
            assertEquals("LAST_NOTEBOOK",store.syncSettings().alexandriaStartView);assertEquals(identity,store.readerIdentity())
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }

    @Test fun readingDraftRequiresApplyAndInvalidValuesNeverPersist()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            store.readerIdentity();ReaderHostQualificationSession.store=store
            val books=store.readerLibraryForQualification(context.cacheDir)
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            SharedSettingsTestUi.click("settingsSection:READING");ready("readingApply")
            val page=SharedSettingsTestUi.page()
            withContext(Dispatchers.Main) {page.findViewWithTag<EditText>("reading:fontSize").setText("1000")}
            assertNull(books.preferences(null));SharedSettingsTestUi.click("readingApply");ready("readingApply")
            assertNull(books.preferences(null))
            withContext(Dispatchers.Main) {page.findViewWithTag<EditText>("reading:fontSize").setText("29");page.findViewWithTag<EditText>("annotationWidth").setText("48")}
            assertNull(books.preferences(null));SharedSettingsTestUi.click("readingApply")
            waitFor {books.preferences(null)!=null}
            ready("readingApply")
            assertTrue(books.preferences(null)!!.raw.contains("29"));assertEquals(48,store.syncSettings().penWidthValues["FOUNTAIN"])
            books.loadEditorTools();assertEquals(48,books.editorTools.width)
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }

    @Test fun completedSettingsSectionsRenderAndHaveNoDeadChecklistCards()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            val before=store.readerIdentity();ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            for((section,tag) in listOf("STARTUP" to "startupSave","TRANSCRIPTION" to "transcriptionSave","CALENDAR" to "calendarRefresh",
                "RECYCLE" to "binRefresh","DEVICE" to "debugLogsSave","READING" to "readingApply","DATA" to "storageRefresh")) {
                SharedSettingsTestUi.click("settingsSection:$section");ready(tag)
                val page=SharedSettingsTestUi.page()
                withContext(Dispatchers.Main) {
                    fun inspect(view:View) {assertFalse(view.tag?.toString()?.startsWith("settingsPlanned:")==true)
                        if(view is android.view.ViewGroup)repeat(view.childCount) {inspect(view.getChildAt(it))}}
                    inspect(page)
                }
                SharedSettingsTestUi.click("settingsBack")
            }
            assertEquals(before,store.readerIdentity())
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }
}
