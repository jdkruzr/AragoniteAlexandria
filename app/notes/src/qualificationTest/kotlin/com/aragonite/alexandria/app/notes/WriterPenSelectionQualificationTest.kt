package com.aragonite.alexandria.app.notes

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.PopupWindow
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.Settings
import com.aragonite.alexandria.core.ink.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

/** Native view access only: also runs with Viwoods' own UiAutomation service intact. */
class WriterPenSelectionQualificationTest {
    @Test fun penChoiceAndWidthSurviveRecreationAndNewWriterWithoutRewritingUnknownNames()=runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val main=Handler(Looper.getMainLooper())
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"writer-pen-${UUID.randomUUID()}")},
            executor=Executors.newSingleThreadExecutor(),poster={main.post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<WriterQualificationActivityNote>?=null
        lateinit var writer:WriterQualificationActivityNote
        fun field(name:String)=WriterHostActivity::class.java.getDeclaredField(name).apply {isAccessible=true}.get(writer)
        suspend fun ready() {
            scenario!!.onActivity {writer=it}
            withTimeout(15000) {
                while(!withContext(Dispatchers.Main) {field("editorLoaded")==true && writer.hasWindowFocus()}) delay(30)
            }
        }
        suspend fun settings():Settings=withTimeout(5000) {
            CompletableDeferred<Settings>().also {d->store.loadSettings {d.complete(it)}}.await()
        }
        suspend fun assertPencil()=withContext(Dispatchers.Main) {
            val draw=writer.findViewById<DrawView>(R.id.draw_view)
            assertEquals(PenVariant.PENCIL_8B,draw.activePenVariant)
            assertEquals(PenParams.ofBaseWidth(PenVariant.PENCIL_8B,63),draw.activePenParams())
            assertTrue(writer.findViewById<TextView>(R.id.label_fountain).text.toString().contains("Pencil 8B"))
        }
        try {
            store.readerIdentity()
            val intent=Intent(context,WriterQualificationActivityNote::class.java)
                .putExtra(WriterQualificationActivityNote.NOTEBOOK,store.syncCurrentNotebookId())
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(intent);ready()
            withContext(Dispatchers.Main) {
                writer.findViewById<View>(R.id.cell_fountain).performClick()
                val toolbar=field("toolBar") as ToolBar
                val popup=ToolBar::class.java.getDeclaredField("openPopup").apply {isAccessible=true}.get(toolbar) as PopupWindow
                popup.contentView.findViewWithTag<View>("writerPen:PENCIL_8B").performClick()
                popup.contentView.findViewWithTag<EditText>("writerPenWidth").setText("63")
                popup.contentView.findViewWithTag<View>("writerPenWidthApply").performClick()
                popup.dismiss()
            }
            val saved=settings()
            assertEquals("PENCIL_8B",saved.writerPenVariant)
            assertEquals(63,saved.penWidthValues["PENCIL_8B"])
            scenario.recreate();ready();assertPencil()
            assertEquals(saved,settings())
            scenario.close();scenario=null
            scenario=ActivityScenario.launch(intent);ready();assertPencil()
            assertEquals(saved,settings())

            // A newer build's name must not crash or reset other settings on an older reader.
            store.updateSettings({it.copy(writerPenVariant="FUTURE_PEN")})
            val unknown=settings()
            scenario.recreate();ready()
            withContext(Dispatchers.Main) {
                assertEquals(PenVariant.FOUNTAIN,writer.findViewById<DrawView>(R.id.draw_view).activePenVariant)
            }
            assertEquals(unknown,settings()) // Restoration does not author a fallback over stored data.
        } finally {
            scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }
}
