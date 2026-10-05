package com.aragonite.alexandria.app.notes

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.TextBox
import com.aragonite.alexandria.core.ink.Ulid
import com.aragonite.alexandria.core.ink.ZBand
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

class SharedLibrarySearchQualificationTest {
    @Test fun searchSourcesFilterRealContentAndKeepTheNarrowRowUsable()=runBlocking<Unit> {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val id="shelf-search-${UUID.randomUUID()}"
        val main=Handler(Looper.getMainLooper())
        val store=NotebookStore(repoProvider={
            NotebookRepository.openIsolatedQualification(context,id).also {repo ->
                repo.switchNotebook(repo.createNotebook("Typed Card"))
                repo.saveTextBox(TextBox(Ulid.generate(),0,0,1000,500,"moonberry typed", "Roboto-Regular.ttf",240,
                    TextBox.COLOR_BLACK,400,2,ZBand.BOTTOM))
                repo.switchNotebook(repo.createNotebook("Ink Card"))
                repo.upsertPageTextFromClient(repo.currentPageId(),"moonberry handwritten","test")
                repo.createNotebook("Moonberry Name")
            }
        },executor=Executors.newSingleThreadExecutor(),poster={main.post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<ReaderQualificationActivityRead>?=null
        lateinit var activity:ReaderQualificationActivityRead
        suspend fun onUi(action:()->Unit)=withContext(Dispatchers.Main) {action()}
        suspend fun until(test:suspend ()->Boolean)=withTimeout(15000) {while(!test()) delay(40)}
        fun query()=activity.findViewById<View>(android.R.id.content).findViewWithTag<EditText>("notebookQuery")
        fun grid()=activity.findViewById<RecyclerView>(R.id.library_grid)
        suspend fun results(count:Int) {until {withContext(Dispatchers.Main) {
            val status=activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("notebookSearchStatus")
            grid()?.adapter?.itemCount==count && status?.visibility==View.GONE &&
                grid().hasPendingAdapterUpdates()==false && (count==0 || grid().getChildAt(0)!=null)
        }}}
        suspend fun choose(label:String) {
            onUi {activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("notebookSearchScope").performClick()}
            until {
                instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                    ?.firstOrNull {it.isClickable && it.text?.toString()==label}
                    ?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)==true
            }
        }
        try {
            store.readerIdentity()
            ReaderHostQualificationSession.store=store;ReaderHostQualificationSession.sharedLibrary=true;ReaderHostQualificationSession.writer=true
            scenario=ActivityScenario.launch(ReaderQualificationActivityRead::class.java)
            scenario.onActivity {activity=it}
            ComposeChromeTest.tap("shelf:NOTEBOOKS")
            onUi {assertEquals("Search…",query().hint.toString());query().setText("moonberry")}
            results(3)
            choose(context.getString(R.string.library_search_text));results(1)
            onUi {assertEquals("Typed Card",grid().getChildAt(0).findViewById<android.widget.TextView>(R.id.card_name).text.toString())}
            choose(context.getString(R.string.library_search_handwriting));results(1)
            onUi {assertEquals("Ink Card",grid().getChildAt(0).findViewById<android.widget.TextView>(R.id.card_name).text.toString())}
            choose(context.getString(R.string.library_search_all));results(3)
            onUi {query().setText("no match");query().setText("moonberry")};results(3)
            // A narrow library host exercises density/layout without changing device-wide settings.
            lateinit var library:View
            onUi {
                library=LibraryActivityRead::class.java.getDeclaredField("libraryView").apply {isAccessible=true}.get(activity) as View
                library.layoutParams=library.layoutParams.apply {width=(330*context.resources.displayMetrics.density).toInt()}
            }
            delay(400)
            onUi {
                val field=query();val source=library.findViewWithTag<View>("notebookSearchScope")
                val view=library.findViewWithTag<View>("notebookView")
                assertTrue("Keep room to type on phone-width readers",field.width>=70*context.resources.displayMetrics.density)
                val row="field=${field.left}..${field.right} scope=${source.left}..${source.right} view=${view.left}..${view.right} parent=${(view.parent as View).width}"
                // The search row holds the field and its scope; the view choice sits on the
                // breadcrumb row below, so each only has to fit its own row.
                assertTrue(row,field.right<=source.left)
                assertTrue(row,source.right<=(source.parent as View).width)
                assertTrue(row,view.right<=(view.parent as View).width)
                assertTrue(row,source.parent!==view.parent)
                library.layoutParams=library.layoutParams.apply {width=-1}
            }
        } finally {
            scenario?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;ReaderHostQualificationSession.sharedLibrary=false;ReaderHostQualificationSession.writer=false
            store.shutdown()
        }
    }
}
