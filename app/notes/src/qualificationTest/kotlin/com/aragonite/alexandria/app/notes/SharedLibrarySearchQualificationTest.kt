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
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

/** The Library's single search: header magnifier → Search Everywhere scoped to the shelf and folder,
 * typed-versus-handwriting sources, and Show on Shelf for bulk actions. */
class SharedLibrarySearchQualificationTest {
    @Test fun headerSearchScopesToTheFolderFiltersSourcesAndShowsMatchesOnTheShelf()=runBlocking<Unit> {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val id="shelf-search-${UUID.randomUUID()}"
        val main=Handler(Looper.getMainLooper())
        val seeded=CompletableDeferred<Map<String,String>>()
        val store=NotebookStore(repoProvider={
            NotebookRepository.openIsolatedQualification(context,id).also {repo ->
                val folder=repo.createFolder("Orchard",null)
                val typed=repo.createNotebook("Typed Card",folder);repo.switchNotebook(typed)
                val typedPage=repo.currentPageId()
                repo.saveTextBox(TextBox(Ulid.generate(),0,0,1000,500,"moonberry typed","Roboto-Regular.ttf",240,TextBox.COLOR_BLACK,400,2,ZBand.BOTTOM))
                val ink=repo.createNotebook("Ink Card",folder);repo.switchNotebook(ink)
                val inkPage=repo.currentPageId()
                repo.upsertPageTextFromClient(inkPage,"moonberry handwritten","test")
                val named=repo.createNotebook("Moonberry Name")
                val inner=repo.createFolder("Grafts",folder)
                val nested=repo.createNotebook("Nested Card",inner);repo.switchNotebook(nested)
                val nestedPage=repo.currentPageId()
                repo.upsertPageTextFromClient(nestedPage,"moonberry nested","test")
                seeded.complete(mapOf("nestedPage" to nestedPage,"folder" to folder,"typed" to typed,"typedPage" to typedPage,"ink" to ink,"inkPage" to inkPage,"named" to named))
            }
        },executor=Executors.newSingleThreadExecutor(),poster={main.post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<ReaderQualificationActivityRead>?=null
        lateinit var activity:ReaderQualificationActivityRead
        suspend fun onUi(action:()->Unit)=withContext(Dispatchers.Main) {action()}
        suspend fun until(test:suspend ()->Boolean)=withTimeout(20000) {while(!test()) delay(60)}
        fun root()=activity.findViewById<View>(android.R.id.content)
        fun shown(tag:String)=root().findViewWithTag<View>(tag)?.isShown==true
        suspend fun results():Set<String> = withContext(Dispatchers.Main) {
            val rows=mutableSetOf<String>()
            fun walk(v:View) {(v.tag as? String)?.takeIf {it.startsWith("globalSearchResult:")}?.let {rows+=it.removePrefix("globalSearchResult:")}
                if(v is android.view.ViewGroup) for(i in 0 until v.childCount) walk(v.getChildAt(i))}
            walk(root());rows
        }
        suspend fun choose(tag:String,label:String) {
            onUi {root().findViewWithTag<View>(tag).performClick()}
            until {
                instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                    ?.firstOrNull {it.isClickable && it.text?.toString()==label}
                    ?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)==true
            }
        }
        try {
            store.readerIdentity();val ids=seeded.await()
            val indexer=store.searchIndexer(context);store.resumeReaderWork()
            withTimeout(20000) {indexer.status.first {it.ready && it.pending==0L}}
            ReaderHostQualificationSession.store=store;ReaderHostQualificationSession.sharedLibrary=true;ReaderHostQualificationSession.writer=true
            scenario=ActivityScenario.launch(ReaderQualificationActivityRead::class.java)
            scenario.onActivity {activity=it}
            until {withContext(Dispatchers.Main) {shown("sharedLibraryChrome")}}
            lateinit var shelf:SharedLibraryView
            onUi {
                assertNull("The shelves no longer carry their own search rows",root().findViewWithTag<View>("notebookQuery"))
                assertNull(root().findViewWithTag<View>("bookQuery"))
                shelf=LibraryActivityRead::class.java.getDeclaredField("libraryView").apply {isAccessible=true}.get(activity) as SharedLibraryView
                shelf.openFolder(ids.getValue("folder"))
            }
            until {withContext(Dispatchers.Main) {activity.findViewById<View>(R.id.btn_library_back)?.isShown==true}}

            ComposeChromeTest.tap("globalSearch")
            until {withContext(Dispatchers.Main) {shown("globalSearch")}}
            onUi {
                val inChoice=root().findViewWithTag<android.widget.Button>("globalSearchIn")
                assertTrue(inChoice.isShown);assertTrue(inChoice.text.contains(context.getString(R.string.search_in_folder)))
                root().findViewWithTag<EditText>("globalSearchQuery").setText("moonberry")
            }
            val typedPage="page:${ids.getValue("typedPage")}";val inkPage="page:${ids.getValue("inkPage")}"
            until {results()==setOf(typedPage,inkPage)}
            choose("globalSearchSource",context.getString(R.string.search_source_typed));until {results()==setOf(typedPage)}
            choose("globalSearchSource",context.getString(R.string.search_source_handwriting));until {results()==setOf(inkPage)}
            choose("globalSearchSource",context.getString(R.string.search_source_all))
            // Subfolders: a page filed one level down is in the tree, not directly in the folder.
            val nestedPage="page:${ids.getValue("nestedPage")}"
            until {results()==setOf(typedPage,inkPage)}
            choose("globalSearchIn",context.getString(R.string.search_in_folder_tree))
            until {results()==setOf(typedPage,inkPage,nestedPage)}
            choose("globalSearchIn",context.getString(R.string.search_in_everywhere))
            until {results()==setOf(typedPage,inkPage,nestedPage,"notebook:${ids.getValue("named")}")}

            onUi {root().findViewWithTag<View>("globalSearchShowOnShelf").performClick()}
            until {withContext(Dispatchers.Main) {!shown("globalSearch") && shown("notebookMatches") &&
                activity.findViewById<RecyclerView>(R.id.library_grid).adapter?.itemCount==4}}
            onUi {
                val grid=activity.findViewById<RecyclerView>(R.id.library_grid)
                assertTrue("Matches support selection for bulk actions",grid.getChildAt(0).performLongClick())
                assertTrue(root().findViewWithTag<android.widget.Button>("notebookSelection").isShown)
                root().findViewWithTag<View>("notebookMatches:clear").performClick()
            }
            until {withContext(Dispatchers.Main) {!shown("notebookMatches") &&
                activity.findViewById<RecyclerView>(R.id.library_grid).adapter?.itemCount==3}}
        } finally {
            scenario?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;ReaderHostQualificationSession.sharedLibrary=false;ReaderHostQualificationSession.writer=false
            store.pauseReaderWork();store.shutdown()
        }
    }
}
