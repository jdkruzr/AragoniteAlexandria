package com.aragonite.alexandria.app.notes

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.*
import com.aragonite.alexandria.core.reader.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*

/** Real canonical Android pixels and actual shared-owner WebView. No user-library writes. */
class ReaderAnnotationRenderingTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext

    @Test fun webViewBookRangesReturnExactMiddleAndTailBytes()=runBlocking<Unit> {
        val id="ranges-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String)=withTimeout(45000) {while(js(expression)!="true")delay(50)}
        try {
            val bytes=fixture()
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("range-fixture",{bytes.inputStream()}).book.id
            ReaderHostQualificationSession.store=store
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null)delay(50)}
            waitFor("typeof forestReadOpen==='function'");js("forestReadOpen(${JSONObject.quote(book)});true")
            waitFor("forestReadState().book && !forestReadState().opening")
            for(start in listOf(0,bytes.size/2,bytes.size-32)) {
                val end=start+31
                val expected=android.util.Base64.encodeToString(bytes.copyOfRange(start,end+1),android.util.Base64.NO_WRAP)
                js("""window.rangeResult=null; (async()=>{
                    const url=performance.getEntriesByType('resource').find(r=>r.name.includes('/book/')).name;
                    const response=await fetch(url,{headers:{Range:'bytes=$start-$end'}});
                    const bytes=new Uint8Array(await response.arrayBuffer());
                    window.rangeResult=response.status===206 && response.headers.get('Content-Length')==='32' &&
                        response.headers.get('Content-Range')==='bytes $start-$end/${bytes.size}' &&
                        btoa(String.fromCharCode(...bytes))===${JSONObject.quote(expected)};
                })().catch(e=>window.rangeResult=String(e));true""")
                waitFor("window.rangeResult!==null");assertEquals("true",js("window.rangeResult"))
            }
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }

    @Test fun longPressStartsBookAndNotebookSelectionAndViewChoiceLivesWithCounts()=runBlocking<Unit> {
        val id="selection-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={android.os.Handler(Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun ui(block:(ReaderHostQualificationActivity)->Unit)=withContext(Dispatchers.Main) {scenario!!.onActivity(block)}
        suspend fun until(check:(ReaderHostQualificationActivity)->Boolean)=withTimeout(15000) {
            while(true) {var ok=false;ui {ok=check(it)};if(ok)break;delay(40)}
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("book",{fixture().inputStream()}).book.id
            ReaderHostQualificationSession.store=store;ReaderHostQualificationSession.sharedLibrary=true;ReaderHostQualificationSession.writer=true
            scenario=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            until {it.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("book:$book")?.isShown==true}
            ui {a ->
                val root=a.findViewById<android.view.View>(android.R.id.content)
                assertTrue(root.findViewWithTag<android.view.View>("book:$book").performLongClick())
                assertTrue(root.findViewWithTag<android.widget.Button>("bookSelection").text.contains("1"))
                root.findViewWithTag<android.view.View>("book:$book").performClick()
                assertTrue(root.findViewWithTag<android.widget.Button>("bookSelection").text.contains("0"))
            }
            assertFalse(store.withReader {it.books.open(book)!!.deleted})
            access.libraryUi.shelf=SharedLibraryState.Shelf.NOTEBOOKS
            scenario.recreate()
            until {it.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)?.getChildAt(0)!=null}
            ui {a ->
                val root=a.findViewById<android.view.View>(android.R.id.content)
                val choice=root.findViewWithTag<android.view.View>("notebookView")
                assertSame(a.findViewById<android.view.View>(R.id.library_breadcrumb_row),choice.parent)
                val grid=a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)
                assertTrue(grid.getChildAt(0).performLongClick())
                assertTrue(root.findViewWithTag<android.widget.Button>("notebookSelection").isShown)
            }
        } finally {scenario?.close();ReaderHostQualificationSession.cleanup?.join();ReaderHostQualificationSession.store=null;ReaderHostQualificationSession.sharedLibrary=false;ReaderHostQualificationSession.writer=false;store.shutdown()}
    }

    @Test fun sharedLibraryKeepsNotebookContextAndBookSearchAcrossTabsAndRecreation()=runBlocking<Unit> {
        val preference=DeviceUiDensityPreference(context)
        val savedDensity=CompletableDeferred<UiDensity>().also {result->preference.load {result.complete(it)}}.await()
        val savedNotebookView=CompletableDeferred<LibraryShelfView>().also {result->preference.loadNotebookView {result.complete(it)}}.await()
        val savedBookView=CompletableDeferred<LibraryShelfView>().also {result->preference.loadBookView {result.complete(it)}}.await()
        preference.saveNotebookView(LibraryShelfView.TILES);preference.saveBookView(LibraryShelfView.LIST)
        preference.save(UiDensity.AUTO)
        val id="library-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={android.os.Handler(android.os.Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>();checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String)=withTimeout(45000) {while(js(expression)!="true") delay(50)}
        fun snapshot(expectedResume:String="")=SQLiteDatabase.openDatabase(context.getDatabasePath("reader-qualification-$id.db").path,null,SQLiteDatabase.OPEN_READONLY).use {db ->
            listOf("app_state","rhizome_outbox","reader_position","reader_edit_session").map {table ->
                db.rawQuery("SELECT * FROM $table ORDER BY 1",null).use {c->buildList {while(c.moveToNext()) add((0 until c.columnCount).map {
                    if(c.isNull(it)) null else if(table=="app_state" && c.getColumnName(it)=="settings_json") {
                        // Opening a book deliberately updates the local startup resume choice.
                        JSONObject(c.getString(it)).apply {
                            assertEquals(expectedResume,optString("lastReaderBook"));remove("lastReaderBook")
                        }.toString()
                    } else c.getString(it)
                })}}
            }
        }
        suspend fun native(action:(android.app.Activity)->Unit)=withContext(Dispatchers.Main) {activity!!.onActivity {action(it)}}
        suspend fun waitNative(test:(android.app.Activity)->Boolean)=withTimeout(10000) {
            while(true) {var ok=false;native {ok=test(it)};if(ok) break;delay(30)}
        }
        suspend fun visible(tag:String)=withTimeout(10000) {
            instrumentation.sendStatus(0,Bundle().apply {putString("library_wait","Visible $tag")})
            while(true) {
                var found=false;native {a->found=a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>(tag)?.isShown==true}
                if(found) break;delay(30)
            }
        }
        suspend fun clickLabel(label:String)=withTimeout(10000) {
            instrumentation.sendStatus(0,Bundle().apply {putString("library_wait","Click $label")})
            while(true) {
                val node=instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                    ?.firstOrNull {it.isClickable && it.text?.toString()?.equals(label,ignoreCase=true)==true}
                if(node?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)==true) break
                delay(50)
            }
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir);val book=access.importBook("book",{fixture().inputStream()}).book.id
            val folderTitle="Library Folder With A Long Title That Needs Three Lines"
            val folder=CompletableDeferred<String>();store.createFolder(folderTitle,null) {folder.complete(it)};withTimeout(10000) {folder.await()}
            val before=snapshot()
            ReaderHostQualificationSession.store=store;ReaderHostQualificationSession.sharedLibrary=true
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            visible("book:$book")
            native {a ->
                val root=a.findViewById<android.view.View>(android.R.id.content)
                val title=root.findViewWithTag<android.widget.Button>("book:$book")
                assertEquals(3,title.maxLines)
                assertNull(title.backgroundTintList)
                val search=root.findViewWithTag<android.widget.EditText>("bookQuery")
                assertNotNull(search.compoundDrawablesRelative[0])
                val choice=root.findViewWithTag<android.widget.Button>("bookView")
                assertTrue(kotlin.math.abs(search.top+search.height/2-choice.top-choice.height/2)<=1)
                assertEquals(context.resources.getDimension(R.dimen.library_surface_radius),
                    (search.background as android.graphics.drawable.GradientDrawable).cornerRadius,.1f)
            }
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.widget.EditText>("bookQuery").setText("unfindable")}
            delay(250)
            ComposeChromeTest.node("shelf:BOOKS",selected=true)
            ComposeChromeTest.tap("shelf:NOTEBOOKS")
            ComposeChromeTest.node("shelf:NOTEBOOKS",selected=true)
            assertTrue(ComposeChromeTest.labels("shelf:NOTEBOOKS").contains(context.getString(R.string.shared_library_notebooks)))
            ComposeChromeTest.node("shelf:BOOKS",selected=false)
            native {a->assertTrue(a.findViewById<android.view.View>(R.id.library_grid).isShown)
                assertFalse(a.findViewById<android.view.View>(R.id.btn_library_add_notebook).isShown)}
            waitNative {a->a.findViewById<android.widget.TextView>(R.id.folder_name)?.text==folderTitle}
            native {a ->
                val root=a.findViewById<android.view.View>(android.R.id.content)
                val search=root.findViewWithTag<android.widget.EditText>("notebookQuery")
                val choice=root.findViewWithTag<android.widget.Button>("notebookView")
                assertSame(root.findViewById<android.view.View>(R.id.library_breadcrumb_row),choice.parent)
                assertEquals(42f*context.resources.displayMetrics.density,choice.minimumHeight.toFloat(),1f)
                search.setText("missing folder")
            }
            waitNative {a->a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid).adapter!!.itemCount==0}
            native {a ->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.widget.EditText>("notebookQuery").setText("long library")}
            waitNative {a->a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid).adapter!!.itemCount==1}
            // Exercise narrow-host layout without changing the tablet's display settings.
            native {a ->
                val chrome=a.findViewById<android.view.View>(android.R.id.content)
                    .findViewWithTag<android.view.View>("sharedLibraryChrome")
                val library=chrome.parent as android.view.View
                library.layoutParams=library.layoutParams.apply {width=(320*context.resources.displayMetrics.density).toInt()}
            }
            waitNative {a ->
                val grid=a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)
                (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount==1
            }
            ComposeChromeTest.node("shelf:NOTEBOOKS",selected=true)
            ComposeChromeTest.node("shelf:BOOKS",selected=false)
            val selectorBounds=android.graphics.Rect().also {ComposeChromeTest.node("shelfSelector").getBoundsInScreen(it)}
            val booksBounds=android.graphics.Rect().also {ComposeChromeTest.node("shelf:BOOKS").getBoundsInScreen(it)}
            assertTrue("The narrow shelf border wraps its tabs, not the screen",
                selectorBounds.right-booksBounds.right <= (12*context.resources.displayMetrics.density).toInt())
            // An explicit Tiles choice stays a tile even at phone width. List is independent.
            waitNative {a ->
                val grid=a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)
                (grid.getChildAt(0) as? android.widget.LinearLayout)?.orientation==android.widget.LinearLayout.VERTICAL
            }
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("notebookView").performClick()}
            clickLabel(context.getString(R.string.library_book_list))
            waitNative {a ->
                val grid=a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)
                (grid.getChildAt(0) as? android.widget.LinearLayout)?.orientation==android.widget.LinearLayout.HORIZONTAL
            }
            native {a ->
                val name=a.findViewById<android.widget.TextView>(R.id.folder_name)
                assertEquals(3,name.maxLines)
                assertTrue("Long titles wrap before ellipsis",name.lineCount in 2..3)
                val library=a.findViewById<android.view.View>(android.R.id.content)
                    .findViewWithTag<android.view.View>("sharedLibraryChrome").parent as android.view.View
                library.layoutParams=library.layoutParams.apply {width=(360*context.resources.displayMetrics.density).toInt()}
            }
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("notebookView").performClick()}
            clickLabel(context.getString(R.string.library_book_tiles))
            waitNative {a ->
                val grid=a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)
                (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount==2 &&
                    (grid.getChildAt(0) as? android.widget.LinearLayout)?.orientation==android.widget.LinearLayout.VERTICAL
            }
            ComposeChromeTest.click("libraryDensity")
            clickLabel(context.getString(R.string.library_density_comfortable))
            waitNative {a ->
                val grid=a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid)
                (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount==1
            }
            native {a ->
                val chrome=a.findViewById<android.view.View>(android.R.id.content)
                    .findViewWithTag<android.view.View>("sharedLibraryChrome")
                val library=chrome.parent as android.view.View
                library.layoutParams=library.layoutParams.apply {width=android.view.ViewGroup.LayoutParams.MATCH_PARENT}
            }
            native {a->a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.library_grid).getChildAt(0).performClick()}
            waitNative {a->a.findViewById<android.view.View>(R.id.btn_library_back)?.isShown==true}
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("notebookView").performClick()}
            clickLabel(context.getString(R.string.library_book_list))
            ComposeChromeTest.click("shelf:BOOKS")
            native {a->assertEquals("unfindable",a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.widget.EditText>("bookQuery").text.toString())}
            activity.recreate();visible("bookQuery")
            withTimeout(10000) {
                while(ComposeChromeTest.labels("libraryDensity").none {it.contains(context.getString(R.string.library_density_comfortable))}) delay(50)
            }
            ComposeChromeTest.click("shelf:NOTEBOOKS")
            waitNative {a->a.findViewById<android.view.View>(R.id.btn_library_back)?.isShown==true}
            native {a ->
                val root=a.findViewById<android.view.View>(android.R.id.content)
                assertEquals("long library",root.findViewWithTag<android.widget.EditText>("notebookQuery").text.toString())
                assertTrue(root.findViewWithTag<android.widget.Button>("notebookView").text.startsWith(context.getString(R.string.library_book_list)))
            }
            ComposeChromeTest.click("shelf:BOOKS")
            native {a->val q=a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.widget.EditText>("bookQuery")
                assertEquals("unfindable",q.text.toString());q.setText("")}
            visible("book:$book")
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("book:$book").performClick()}
            waitFor("forestReadState().book===${JSONObject.quote(book)} && !forestReadState().opening")
            withTimeout(10000) {while(ReaderHostQualificationSession.view?.libraryCovered!=false) delay(30)}
            val bounds=js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())")
            js("document.getElementById('library').click();true");visible("book:$book")
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("book:$book").performClick()}
            withTimeout(10000) {while(ReaderHostQualificationSession.view?.libraryCovered!=false) delay(30)}
            assertEquals(bounds,js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())"))
            assertEquals("null",js("forestReadState().editing"));assertEquals(before,snapshot(book))
            // Destructive UI checks use only this explicitly isolated fixture, never the user's book.
            js("document.getElementById('library').click();true");visible("actions:$book")
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("actions:$book").performClick()}
            clickLabel(context.getString(R.string.shared_library_rename))
            val input=withTimeout(10000) {
                var found:android.view.accessibility.AccessibilityNodeInfo?=null
                while(found==null) {
                    fun find(n:android.view.accessibility.AccessibilityNodeInfo?):android.view.accessibility.AccessibilityNodeInfo? {
                        if(n==null) return null
                        if(n.isEditable) return n
                        for(i in 0 until n.childCount) find(n.getChild(i))?.let {return it}
                        return null
                    }
                    found=find(instrumentation.uiAutomation.rootInActiveWindow);if(found==null) delay(50)
                };found
            }
            assertTrue(input.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"Renamed Fixture")
            }))
            clickLabel(context.getString(R.string.shared_library_apply))
            withTimeout(10000) {while(access.list().books.single().displayTitle!="Renamed Fixture") delay(50)}
            visible("actions:$book")
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("actions:$book").performClick()}
            val beforeTrash=ReaderHostQualificationSession.view
            clickLabel(context.getString(R.string.shared_library_move_trash));clickLabel(context.getString(R.string.shared_library_move_trash))
            withTimeout(10000) {while(access.list().books.isNotEmpty()) delay(50)}
            withTimeout(10000) {while(ReaderHostQualificationSession.view==null || ReaderHostQualificationSession.view===beforeTrash) delay(30)}
            visible("bookFilter")
            native {a->a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("bookFilter").performClick()}
            clickLabel(context.getString(R.string.shared_library_trash));visible("actions:$book")
            native {a->assertFalse(a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("book:$book").isEnabled)
                a.findViewById<android.view.View>(android.R.id.content).findViewWithTag<android.view.View>("actions:$book").performClick()}
            clickLabel(context.getString(R.string.shared_library_restore))
            withTimeout(10000) {while(access.list().books.isEmpty()) delay(50)}
            assertEquals("Renamed Fixture",access.list().books.single().displayTitle)
            assertTrue(access.list().books.single().contentReady);assertEquals(before[0],snapshot(book)[0])
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join();ReaderHostQualificationSession.store=null
            ReaderHostQualificationSession.sharedLibrary=false;store.shutdown()
            preference.save(savedDensity)
            preference.saveNotebookView(savedNotebookView);preference.saveBookView(savedBookView)
            withTimeout(10000) {CompletableDeferred<UiDensity>().also {result->preference.load {result.complete(it)}}.await()}
        }
    }

    @Test fun recognitionRejectsMissingConnectivityPermissionBeforeStartingTheSdk()=runBlocking<Unit> {
        for(missing in listOf(android.Manifest.permission.INTERNET,android.Manifest.permission.ACCESS_NETWORK_STATE)) {
            val denied=object:android.content.ContextWrapper(context) {
                override fun getApplicationContext():android.content.Context=this
                override fun checkSelfPermission(permission:String)=if(permission==missing)
                    android.content.pm.PackageManager.PERMISSION_DENIED else android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            val error=runCatching {AndroidReaderRecognitionEngine(denied).prepare {error("Download must not start")}}.exceptionOrNull()
            assertTrue("Missing $missing must fail safely before the SDK",error is IllegalStateException)
            assertEquals(context.getString(R.string.recognition_permissions_unavailable),error?.message)
            // Writer/startup/settings also use these adapters directly, without reader.prepare.
            val models=com.aragonite.alexandria.app.notes.recognize.RecognitionModelManager(denied)
            assertFalse(models.isDownloaded("en-US"))
            assertTrue(models.installedLanguages().isEmpty())
            assertEquals(error?.message,models.download("en-US") {kotlin.error("Download must not start")}.exceptionOrNull()?.message)
            assertEquals(error?.message,models.delete("en-US").exceptionOrNull()?.message)
            val recognizer=com.aragonite.alexandria.app.notes.recognize.MlKitRecognizer(denied)
            try {
                val ink=listOf(com.aragonite.alexandria.core.ink.Stroke(points=listOf(
                    com.aragonite.alexandria.core.ink.StrokePoint(10,20,500,1L))))
                assertEquals(error?.message,recognizer.recognize(ink,"en-US").exceptionOrNull()?.message)
            } finally {recognizer.close()}
        }
        assertEquals(context.checkSelfPermission(android.Manifest.permission.INTERNET),
            context.checkSelfPermission(android.Manifest.permission.ACCESS_NETWORK_STATE))
    }

    @Test fun annotationBrowserReadsCurrentRecognitionAndNavigatesWithoutAuthoring()=runBlocking<Unit> {
        val id="browser-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String) {
            instrumentation.sendStatus(0,Bundle().apply {putString("annotation_browser_wait",expression)})
            try {withTimeout(45000) {while(js(expression)!="true") delay(50)}}
            catch(e:TimeoutCancellationException) {
                instrumentation.sendStatus(0,Bundle().apply {putString("annotation_browser_state",js("JSON.stringify({state:forestReadState(),status:document.getElementById('status').textContent,dialogs:[...document.querySelectorAll('dialog[open]')].map(d=>d.id)})"))})
                throw e
            }
        }
        fun history()=SQLiteDatabase.openDatabase(context.getDatabasePath("reader-qualification-$id.db").path,null,SQLiteDatabase.OPEN_READONLY).use {db ->
            db.rawQuery("SELECT count(*) FROM rhizome_outbox",null).use {c->c.moveToFirst();c.getLong(0)}
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("book",{fixture().inputStream()}).book.id
            val session=access.createAnnotation("create","note",book,"edit",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":5,"quote":"Write","prefix":"","suffix":" here."}"""),10000,1000)
            access.appendAnnotationStroke("stroke",session,ReaderInkCodec.encode(Stroke(id="stroke",points=listOf(StrokePoint(100,100,500,0),StrokePoint(500,500,500,1)))))
            access.finishAnnotation("finish",session)
            store.withReader {it.state.saveRecognition("ocr","note",checkNotNull(access.annotation("note")!!.inputHash),"fixture",null,"en","ready","Electric Café Marmalade")}
            val before=history()
            ReaderHostQualificationSession.store=store;activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
            waitFor("typeof forestReadOpen==='function'");js("forestReadOpen(${JSONObject.quote(book)});true")
            waitFor("forestReadState().inkTiles>0 && !forestReadState().opening")
            waitFor("forestReadPagination().state==='ready'")
            assertEquals("true",js("forestReadPagination().progress.total>=1 && document.querySelectorAll('[data-pagination-measurement]').length===0"))
            val bounds=js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())")
            js("document.getElementById('contents').click();true");waitFor("document.getElementById('chapters').open")
            assertEquals("true",js("document.getElementById('annotationBrowser').hidden"))
            js("document.getElementById('annotationsTab').click();true")
            waitFor("document.querySelector('#annotationRows .annotationText')?.textContent==='Electric Café Marmalade'")
            assertEquals("true",js("document.querySelectorAll('dialog[open]').length===1 && document.getElementById('annotationsTab').getAttribute('aria-selected')==='true'"))
            assertEquals(bounds,js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())"))
            js("document.getElementById('annotationSearch').value='absent';document.getElementById('annotationSearch').dispatchEvent(new Event('input'));true")
            waitFor("document.getElementById('annotationCount').textContent==='0 results · 1 checked'")
            js("document.getElementById('annotationSearch').value='cafe';document.getElementById('annotationSearch').dispatchEvent(new Event('input'));true")
            waitFor("document.getElementById('annotationCount').textContent==='1 result · 1 checked'")
            js("document.getElementById('contentsTab').click();document.getElementById('annotationsTab').click();true")
            waitFor("document.getElementById('annotationCount').textContent==='1 result · 1 checked'")
            assertEquals("\"cafe\"",js("document.getElementById('annotationSearch').value"))
            js("document.querySelector('#annotationRows .annotationJump').click();true")
            waitFor("document.getElementById('status').textContent==='Annotation · tap the highlight or writing to edit'")
            assertEquals("null",js("forestReadState().editing"));assertNull(access.documentEdit)
            assertEquals(before,history())
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join();ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }

    @Test fun recognitionWorkerUpdatesOpenBrowserWithoutReflowAndSurvivesRecreation()=runBlocking<Unit> {
        val id="recognition-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String)=withTimeout(45000) {while(js(expression)!="true") delay(50)}
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("book",{fixture().inputStream()}).book.id
            val session=access.createAnnotation("create","note",book,"edit",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":5,"quote":"Write","prefix":"","suffix":" here."}"""),10000,1000)
            access.appendAnnotationStroke("stroke",session,ReaderInkCodec.encode(Stroke(id="stroke",points=listOf(StrokePoint(100,100,500,0),StrokePoint(500,500,500,1)))))
            access.finishAnnotation("finish",session)
            val before=checkNotNull(access.annotation("note"));val release=CompletableDeferred<Unit>()
            val calls=java.util.concurrent.atomic.AtomicInteger()
            val worker=access.enableRecognition {object:ReaderRecognitionEngine {
                override val model="fixture";override val language="en-US"
                override suspend fun prepare(downloading:()->Unit) {check(Looper.myLooper()!=Looper.getMainLooper())}
                override suspend fun recognize(ink:List<StoredRecord>):String {
                    check(Looper.myLooper()!=Looper.getMainLooper());calls.incrementAndGet();release.await();return "Electric Marmalade"
                }
            }}
            ReaderHostQualificationSession.store=store;activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            suspend fun open() {
                withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
                waitFor("typeof forestReadOpen==='function'");js("forestReadOpen(${JSONObject.quote(book)});true")
                waitFor("forestReadState().inkTiles>0 && !forestReadState().opening")
                js("document.getElementById('library').click();true");waitFor("document.getElementById('shelves').open")
                js("document.getElementById('browseAnnotations').click();true")
                waitFor("!document.getElementById('recognitionPanel').hidden")
            }
            open();waitFor("document.querySelector('#annotationRows .annotationText')?.textContent==='No recognized text yet'")
            val bounds=js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())")
            val flashes=ReaderHostQualificationSession.refreshes
            release.complete(Unit)
            waitFor("document.querySelector('#annotationRows .annotationText')?.textContent==='Electric Marmalade'")
            assertEquals(bounds,js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())"))
            assertEquals(flashes,ReaderHostQualificationSession.refreshes)
            activity.recreate();open()
            waitFor("document.querySelector('#annotationRows .annotationText')?.textContent==='Electric Marmalade'")
            assertEquals(1,calls.get());assertEquals(1L,worker.status.value.revision)
            assertEquals(before.inputHash,access.annotation("note")?.inputHash)
            assertEquals(before.effectiveHeight,access.annotation("note")?.effectiveHeight)
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join();ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }

    @Test fun canonicalVisibleTilesMatchSharedSurfaceForEveryBrush() {
        check(Looper.myLooper()!=Looper.getMainLooper())
        for(kind in BrushKind.entries) {
            val stroke=Stroke(id="tile-${kind.wireId}",points=(0..100).map {
                StrokePoint(1000+it*70,500+it*10,200+it*7,it.toLong())
            },penWidthMin=15,penWidthMax=50,brushKind=kind,brushSeed=42)
            val full=InkWorkerGeometry(500,100,10000,0f,2000f).render(listOf(stroke))
            val tile=InkWorkerGeometry(500,50,10000,1000f,2000f).render(listOf(stroke))
            val crop=Bitmap.createBitmap(full,0,50,500,50)
            try {
                val a=IntArray(500*50);val b=IntArray(a.size)
                crop.getPixels(a,0,500,0,0,500,50);tile.getPixels(b,0,500,0,0,500,50)
                instrumentation.sendStatus(0,Bundle().apply {
                    putString("tile_crop_diagnostic","$kind: ${a.indices.count {a[it]!=b[it]}} pixels; max gray delta ${a.indices.maxOf {kotlin.math.abs((a[it] and 255)-(b[it] and 255))}}")
                })
                // Match the real native surface at the SAME slice geometry. Skia can
                // round antialiased edge coverage differently after canvas translation.
                instrumentation.runOnMainSync {
                    val view=ReaderInkSurface(context,GenericBackend())
                    view.sliceStart=1000f;view.sliceEnd=2000f;view.strokes=mutableListOf(stroke)
                    view.layout(0,0,500,50);view.repaint()
                    val capture=Bitmap.createBitmap(500,50,Bitmap.Config.ARGB_8888)
                    try {view.draw(Canvas(capture));assertTrue("$kind differs from native surface",capture.sameAs(tile))}
                    finally {capture.recycle();view.releasePreview()}
                }
            }
            finally {crop.recycle();tile.recycle();full.recycle()}
        }
    }

    @Test fun sharedInkIsPaginatedRenderedAndReopenedWithoutAuthoring()=runBlocking<Unit> {
        val id="ink-readback-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String)=withTimeout(45000) {while(js(expression)!="true") delay(50)}
        fun history():List<List<String>> = SQLiteDatabase.openDatabase(context.getDatabasePath("reader-qualification-$id.db").path,null,SQLiteDatabase.OPEN_READONLY).use {db ->
            db.rawQuery("SELECT tbl,pk,op_ts,op_seq,site_id FROM rhizome_row_meta ORDER BY tbl,pk",null).use {c ->
                buildList {while(c.moveToNext()) add((0..4).map {c.getString(it)})}
            }
        }
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("readback-import",{fixture().inputStream()}).book.id
            val session=access.createAnnotation("create","readback-note",book,"readback-session",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":11,"quote":"Write here.","prefix":"","suffix":""}"""),10000,20000)
            val stroke=Stroke(id="readback-ink",points=(0..100).map {StrokePoint(1000+it*70,1000+it*170,600,it.toLong())},penWidthMin=30,penWidthMax=30)
            access.appendAnnotationStroke("append",session,ReaderInkCodec.encode(stroke))
            access.setAnnotationProperty("hide-highlight",session,AnnotationProperty.HIGHLIGHT_PRESENT,VersionedJson("""{"version":1,"present":false}"""))
            val before=history();val projection=checkNotNull(access.annotation(session.annotation))
            ReaderHostQualificationSession.store=store
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            suspend fun open() {
                withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
                waitFor("typeof window.forestReadOpen === 'function'")
                js("window.forestReadOpen(${JSONObject.quote(book)}).catch(e=>document.getElementById('status').textContent=e.message); true")
                waitFor("window.forestReadState().inkTiles > 0 && !window.forestReadState().opening")
                check(js("window.forestReadState().annotations[0].inputHash === ${JSONObject.quote(projection.inputHash)}")=="true")
                check(js("document.querySelector('foliate-paginator').getContents()[0].doc.querySelectorAll('mark[data-lab-highlight]').length === 0")=="true")
            }
            open()
            js("document.getElementById('next').click(); true")
            waitFor("window.forestReadState().inkTiles > 0 && document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('[data-shared-ink]').parentElement.dataset.start !== '0'")
            activity.recreate();open()
            // Next is user navigation, which saves portable reading progress; nothing else is authored.
            val after=history()
            assertEquals(before,after.filter {it[0]!="reader_position"})
            assertEquals("Next saves exactly one reading position",1,after.count {it[0]=="reader_position"})
            assertEquals(listOf("readback-session"),access.openAnnotationSessions(session.annotation).ids)
            assertEquals(projection.inputHash,access.annotation(session.annotation)?.inputHash)
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }
    @Test fun documentSliceEditsResumeAcrossRecreationThenCancelOnlyTheirOwnInk()=runBlocking<Unit> {
        val id="document-ink-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String)=withTimeout(45000) {while(js(expression)!="true") delay(50)}
        suspend fun nativeReady()=withTimeout(15000) {while(true) {
            var ready=false
            instrumentation.runOnMainSync {ReaderHostQualificationSession.view?.documentInk?.ink?.let {ready=it.canvasReady && !it.workPending && it.inputEnabled()}}
            if(ready) break
            delay(50)
        }}
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("import",{fixture().inputStream()}).book.id
            val old=access.createAnnotation("create","note",book,"older-open",
                VersionedJson("""{"version":1,"section":0,"start":0,"end":11,"quote":"Write here.","prefix":"","suffix":""}"""),10000,20000)
            val oldStroke=Stroke(id="older-stroke",points=listOf(StrokePoint(1000,1000,500,0),StrokePoint(2000,2000,500,1)),penWidthMin=7,penWidthMax=35)
            access.appendAnnotationStroke("old-ink",old,ReaderInkCodec.encode(oldStroke))
            ReaderHostQualificationSession.store=store
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
            waitFor("typeof forestReadOpen==='function'")
            js("forestReadOpen(${JSONObject.quote(book)}); true")
            waitFor("forestReadState().inkTiles>0 && !forestReadState().opening")
            js("document.getElementById('next').click(); true")
            waitFor("forestReadState().inkTiles>0 && Number(document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('[data-shared-ink]').parentElement.dataset.start)>0")
            js("document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('[data-shared-ink]').parentElement.click(); true")
            waitFor("forestReadState().editAttached");nativeReady()
            val edit=checkNotNull(access.documentEdit);assertNotEquals(old.id,edit.queue.session.id)
            instrumentation.runOnMainSync {
                val view=ReaderHostQualificationSession.view!!.documentInk!!
                val frame=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
                val ink=Bitmap.createBitmap(view.ink.width,view.ink.height,Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(frame));view.ink.draw(Canvas(ink))
                    assertEquals("Visible editor boundary",android.graphics.Color.BLACK,frame.getPixel(0,view.height/2))
                    assertEquals("Boundary is not saved ink",android.graphics.Color.WHITE,ink.getPixel(0,view.ink.height/2))
                    assertEquals(view.width,view.ink.width);assertEquals(view.height,view.ink.height)
                } finally {frame.recycle();ink.recycle()}
            }
            js("document.getElementById('draw').click(); true")
            waitFor("document.getElementById('penOptions').open && !document.getElementById('draw').disabled")
            instrumentation.runOnMainSync {
                val view=ReaderHostQualificationSession.view!!.documentInk!!
                assertEquals(android.view.View.INVISIBLE,view.visibility);assertFalse(view.ink.inputEnabled())
            }
            js("document.querySelector('#penGroups [data-pen=CALLIGRAPHY]').click(); true")
            waitFor("!document.getElementById('width').disabled")
            js("document.querySelector('#widthPresets [data-width=\"70\"]').click(); true")
            waitFor("!document.getElementById('width').disabled")
            js("document.getElementById('closePenOptions').click(); true");nativeReady()
            assertEquals(ReaderEditorTools("CALLIGRAPHY",70,false),access.editorTools)
            instrumentation.runOnMainSync {assertEquals(BrushKind.CALLIGRAPHY,ReaderHostQualificationSession.view!!.documentInk!!.ink.params.brushKind)}
            val initialLocation=js("document.getElementById('page').textContent")
            js("document.getElementById('next').click(); document.getElementById('prev').click(); true")
            assertEquals(initialLocation,js("document.getElementById('page').textContent"))
            assertEquals("true",js("forestReadState().navigationLocked && document.getElementById('reading').disabled"))
            instrumentation.runOnMainSync {
                val surface=checkNotNull(ReaderHostQualificationSession.view!!.documentInk).ink
                assertTrue(surface.sliceStart>0)
                surface.begin(Tool.Pen,surface.params)
                repeat(20) {p ->surface.accept(InkSample(2000+p*100,200+p*20,300+p*20,p.toLong()),
                    when(p) {0->InkPhase.DOWN;19->InkPhase.UP;else->InkPhase.MOVE})}
            }
            withTimeout(15000) {edit.queue.awaitSettled()}
            val saved=edit.queue.preview();assertEquals(2,saved.size);assertTrue(saved.last().points.first().y>1000)
            js("document.getElementById('spaceMenu').click(); true")
            waitFor("document.getElementById('spaceOptions').open && !document.getElementById('height').disabled")
            js("document.getElementById('height').value='200';document.getElementById('applySpace').click(); true")
            waitFor("!document.getElementById('spaceOptions').open && forestReadState().editAttached && !document.getElementById('spaceMenu').disabled")
            nativeReady();assertSame(edit,access.documentEdit)
            assertTrue(access.annotation("note")!!.effectiveHeight!!>200)
            assertEquals(saved,edit.queue.preview())
            js("document.getElementById('erase').click(); true")
            waitFor("!document.getElementById('erase').disabled");nativeReady()
            instrumentation.runOnMainSync {
                val surface=ReaderHostQualificationSession.view!!.documentInk!!.ink
                assertEquals(Tool.StrokeEraser,surface.tool)
                surface.erase(listOf(InkSample(1000,1000,500,0)),Tool.StrokeEraser)
            }
            nativeReady();withTimeout(15000) {edit.queue.awaitSettled()}
            assertEquals(listOf(saved.last().id),edit.queue.preview().map {it.id})
            js("document.getElementById('draw').click(); true")
            waitFor("!document.getElementById('draw').disabled");nativeReady()
            val afterErase=edit.queue.preview()
            activity.recreate()
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
            waitFor("typeof forestReadState==='function' && forestReadState().editAttached");nativeReady()
            assertSame(edit,access.documentEdit)
            instrumentation.runOnMainSync {assertEquals(afterErase,ReaderHostQualificationSession.view!!.documentInk!!.ink.strokes)}
            val beforeCancelRefresh=ReaderHostQualificationSession.refreshes
            js("document.getElementById('cancelInk').click(); true")
            waitFor("!forestReadState().editing && forestReadState().inkTiles>0")
            withTimeout(10000) {while(ReaderHostQualificationSession.refreshes==beforeCancelRefresh) delay(50)}
            delay(750);assertEquals("Cancel publishes one settled frame",beforeCancelRefresh+1,ReaderHostQualificationSession.refreshes)
            assertEquals(listOf("older-stroke"),access.annotation("note")!!.strokes.map {it.id})
            assertEquals(SessionState.OPEN,access.annotationSessionState(old.id));assertNull(access.documentEdit)
            // A second fresh session can finish and render the new fingerprint without reopening the book.
            js("document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('[data-shared-ink]').parentElement.click(); true")
            waitFor("forestReadState().editAttached");nativeReady()
            val finished=checkNotNull(access.documentEdit)
            instrumentation.runOnMainSync {
                val surface=ReaderHostQualificationSession.view!!.documentInk!!.ink
                surface.begin(Tool.Pen,surface.params)
                surface.accept(InkSample(4000,500,500,0),InkPhase.DOWN);surface.accept(InkSample(5000,1000,600,1),InkPhase.UP)
            }
            val beforeFinishRefresh=ReaderHostQualificationSession.refreshes
            js("document.getElementById('finishInk').click(); true")
            waitFor("!forestReadState().editing && forestReadState().inkTiles>0")
            withTimeout(10000) {while(ReaderHostQualificationSession.refreshes==beforeFinishRefresh) delay(50)}
            delay(750);assertEquals("Finish publishes one settled frame",beforeFinishRefresh+1,ReaderHostQualificationSession.refreshes)
            assertEquals(SessionState.FINISHED,access.annotationSessionState(finished.queue.session.id))
            assertEquals(2,access.annotation("note")!!.strokes.size)
            // Adjust the saved highlight, not the handwriting contribution. Drafts never author.
            val beforeAnchor=access.annotation("note")!!
            fun outboxCount()=SQLiteDatabase.openDatabase(context.getDatabasePath("reader-qualification-$id.db").path,null,SQLiteDatabase.OPEN_READONLY).use {db ->
                db.rawQuery("SELECT count(*) FROM rhizome_outbox",null).use {c ->c.moveToFirst();c.getLong(0)}
            }
            val draftHistory=outboxCount()
            suspend fun adjust(tool:Int=android.view.MotionEvent.TOOL_TYPE_FINGER) {
                js("document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('mark').click();true")
                waitFor("document.getElementById('savedHighlightOptions').open")
                assertEquals("\"Edit Handwriting\"",js("document.getElementById('writeSavedHighlight').textContent"))
                js("document.getElementById('adjustSavedHighlight').click();true")
                waitFor("!document.getElementById('selection').hidden")
                js("document.getElementById('boundaryMenu').click();true")
                // Android hit-tested drag, with the word popup still open. A DOM .click()
                // bypasses modal inertness and would miss the blocked-handle regression.
                val drag=JSONObject(js("""(()=>{
                    const h=document.getElementById('startHandle'),b=h.getBoundingClientRect();
                    const d=document.querySelector('foliate-paginator').getContents()[0].doc;
                    const n=d.createTreeWalker(d.querySelector('mark'),NodeFilter.SHOW_TEXT).nextNode(),r=d.createRange();
                    r.setStart(n,7);r.setEnd(n,8);const t=r.getBoundingClientRect(),f=d.defaultView.frameElement.getBoundingClientRect();
                    const x=b.x+b.width/2,y=b.y+b.height/2;
                    return {x,y,width:innerWidth,hit:document.elementFromPoint(x,y)?.id,
                        toX:f.x+t.x+t.width/2+x-Number(h.dataset.tipX),
                        toY:f.y+t.y+t.height/2+y-Number(h.dataset.tipY)+Number(h.dataset.lineHeight)/2};})()"""))
                assertEquals("startHandle",drag.getString("hit"))
                val origin=IntArray(2);var scale=1.0
                instrumentation.runOnMainSync {
                    val web=ReaderHostQualificationSession.view!!.web;web.getLocationOnScreen(origin)
                    scale=web.width/drag.getDouble("width")
                }
                val down=android.os.SystemClock.uptimeMillis()
                fun touch(action:Int,fraction:Double) {
                    val properties=android.view.MotionEvent.PointerProperties().apply {this.id=0;toolType=tool}
                    val coords=android.view.MotionEvent.PointerCoords().apply {
                        x=(origin[0]+(drag.getDouble("x")+(drag.getDouble("toX")-drag.getDouble("x"))*fraction)*scale).toFloat()
                        y=(origin[1]+(drag.getDouble("y")+(drag.getDouble("toY")-drag.getDouble("y"))*fraction)*scale).toFloat()
                        pressure=1f;size=0.1f
                    }
                    val event=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,1,
                        arrayOf(properties),arrayOf(coords),0,0,1f,1f,0,0,
                        if(tool==android.view.MotionEvent.TOOL_TYPE_STYLUS) android.view.InputDevice.SOURCE_STYLUS else android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    try {instrumentation.sendPointerSync(event)} finally {event.recycle()}
                }
                touch(android.view.MotionEvent.ACTION_DOWN,0.0)
                try {for(step in 1..12) {delay(20);touch(android.view.MotionEvent.ACTION_MOVE,step/12.0)}}
                finally {touch(android.view.MotionEvent.ACTION_UP,1.0)}
                waitFor("!document.getElementById('boundaryOptions').open")
                assertEquals("true",js("Number(document.getElementById('startHandle').dataset.tipX)>${drag.getDouble("x")}"))
            }
            adjust();assertEquals(draftHistory,outboxCount())
            js("document.getElementById('cancel').click();true")
            assertEquals(beforeAnchor.anchor,access.annotation("note")!!.anchor);assertEquals(draftHistory,outboxCount())
            adjust(android.view.MotionEvent.TOOL_TYPE_STYLUS)
            val beforeAnchorRefresh=ReaderHostQualificationSession.refreshes
            js("document.getElementById('highlight').click();true")
            waitFor("document.getElementById('status').textContent==='Highlight updated · handwriting preserved'")
            withTimeout(10000) {while(ReaderHostQualificationSession.refreshes==beforeAnchorRefresh) delay(50)}
            delay(750);assertEquals(beforeAnchorRefresh+1,ReaderHostQualificationSession.refreshes)
            val afterAnchor=access.annotation("note")!!
            assertNotEquals(beforeAnchor.anchor,afterAnchor.anchor)
            assertEquals(beforeAnchor.inputHash,afterAnchor.inputHash);assertEquals(beforeAnchor.effectiveHeight,afterAnchor.effectiveHeight)
            assertEquals(beforeAnchor.strokes.map {it.id to it.version},afterAnchor.strokes.map {it.id to it.version})
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }

    @Test fun selectedTextCreatesSharedHighlightsAndCancellableNativeWriting()=runBlocking<Unit> {
        val id="selection-${UUID.randomUUID()}"
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,id)},
            executor=Executors.newSingleThreadExecutor(),poster={it.run()},qualifyReaderStorage=true)
        var activity:ActivityScenario<ReaderHostQualificationActivity>?=null
        suspend fun js(expression:String):String=withContext(Dispatchers.Main) {
            val result=CompletableDeferred<String>()
            checkNotNull(ReaderHostQualificationSession.view).web.evaluateJavascript(expression) {result.complete(it)}
            withTimeout(10000) {result.await()}
        }
        suspend fun waitFor(expression:String) {
            try {withTimeout(45000) {while(js(expression)!="true") delay(50)}}
            catch(e:TimeoutCancellationException) {throw AssertionError("Waiting for $expression; "+js("JSON.stringify({status:document.getElementById('status')?.textContent,state:window.forestReadState?.(),trace:window.touchTrace})"),e)}
        }
        suspend fun select() {
            // Inject real Android touchscreen input, not a synthetic DOM selection/mouseup.
            val point=JSONObject(js("""(()=>{const d=document.querySelector('foliate-paginator').getContents()[0].doc;
                window.touchTrace=[];for(const t of ['pointerdown','pointermove','pointerup','pointercancel','contextmenu']) d.addEventListener(t,e=>touchTrace.push([t,e.pointerType,e.clientX,e.clientY]),{once:true});
                const n=d.createTreeWalker(d.querySelector('p'),NodeFilter.SHOW_TEXT).nextNode(),r=d.createRange();
                r.setStart(n,1);r.setEnd(n,2);const b=r.getBoundingClientRect(),f=d.defaultView.frameElement.getBoundingClientRect();
                return {x:f.x+b.x+b.width/2,y:f.y+b.y+b.height/2,width:innerWidth};})()"""))
            val screen=IntArray(2);var scale=1.0
            instrumentation.runOnMainSync {
                val web=ReaderHostQualificationSession.view!!.web;web.getLocationOnScreen(screen)
                scale=web.width/point.getDouble("width")
            }
            val x=(screen[0]+point.getDouble("x")*scale).toFloat();val y=(screen[1]+point.getDouble("y")*scale).toFloat()
            val down=android.os.SystemClock.uptimeMillis()
            fun touch(action:Int) {
                val properties=android.view.MotionEvent.PointerProperties().apply {this.id=0;toolType=android.view.MotionEvent.TOOL_TYPE_FINGER}
                val coords=android.view.MotionEvent.PointerCoords().apply {this.x=x;this.y=y;pressure=1f;size=0.1f}
                val event=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,1,
                    arrayOf(properties),arrayOf(coords),0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                try {instrumentation.sendPointerSync(event)} finally {event.recycle()}
            }
            touch(android.view.MotionEvent.ACTION_DOWN)
            try {delay(800)} finally {touch(android.view.MotionEvent.ACTION_UP)}
            assertEquals("Touch injection must identify a finger", "true",js("touchTrace.some(e=>e[0]==='pointerdown' && e[1]==='touch')"))
            // A finger hold opens Document Actions; its Highlight action proposes the held text.
            waitFor("document.getElementById('documentContext').open")
            val highlight=JSONObject.quote(context.getString(R.string.reader_highlight))
            js("[...document.querySelectorAll('#documentContext button')].find(b=>b.textContent===$highlight).click();true")
            waitFor("!document.getElementById('selection').hidden && document.querySelectorAll('#draftHighlight span').length>0")
            assertEquals("true",js("document.querySelector('foliate-paginator').getContents()[0].doc.getSelection().isCollapsed"))
            val tree=checkNotNull(instrumentation.uiAutomation.rootInActiveWindow)
            for(label in listOf("Copy","Share","Select all"))
                assertTrue("No competing Android $label action",tree.findAccessibilityNodeInfosByText(label).none {it.text?.toString().equals(label,ignoreCase=true)})
        }
        suspend fun nativeReady()=withTimeout(15000) {while(true) {
            var ready=false
            instrumentation.runOnMainSync {ReaderHostQualificationSession.view?.documentInk?.ink?.let {ready=it.canvasReady && !it.workPending && it.inputEnabled()}}
            if(ready) break
            delay(50)
        }}
        try {
            val access=store.readerLibraryForQualification(context.cacheDir)
            val book=access.importBook("import",{fixture().inputStream()}).book.id
            ReaderHostQualificationSession.store=store
            activity=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
            waitFor("typeof forestReadOpen==='function'")
            js("forestReadOpen(${JSONObject.quote(book)}); true")
            waitFor("forestReadState().book && !forestReadState().opening")
            val bounds=js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())")
            select()
            assertEquals(bounds,js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())"))
            js("document.getElementById('cancel').click(); true")
            assertTrue(access.annotations(book).ids.isEmpty())
            select();js("document.getElementById('highlight').click(); true")
            waitFor("document.getElementById('status').textContent.startsWith('Highlight saved')")
            val highlight=access.annotations(book).ids.single()
            assertEquals(0L,access.annotation(highlight)!!.effectiveHeight)
            // The post-hold compatibility-click guard intentionally rejects immediate book
            // clicks. A scripted click has no human movement time between the two buttons.
            delay(450)
            js("document.querySelector('foliate-paginator').getContents()[0].doc.querySelector('[data-lab-highlight]').click(); true")
            waitFor("document.getElementById('savedHighlightOptions').open")
            js("document.getElementById('writeSavedHighlight').click(); true")
            waitFor("forestReadState().editAttached");nativeReady()
            val conversion=checkNotNull(access.documentEdit)
            assertEquals(highlight,conversion.queue.session.annotation)
            activity.recreate()
            withTimeout(15000) {while(ReaderHostQualificationSession.view==null) delay(50)}
            waitFor("typeof forestReadState==='function' && forestReadState().editAttached");nativeReady()
            assertSame(conversion,access.documentEdit)
            js("document.getElementById('cancelInk').click(); true")
            waitFor("!forestReadState().editing")
            assertEquals(0L,access.annotation(highlight)!!.effectiveHeight)
            select();js("document.getElementById('write').click(); true")
            waitFor("forestReadState().editAttached");nativeReady()
            val fresh=checkNotNull(access.documentEdit)
            assertNotEquals(highlight,fresh.queue.session.annotation)
            assertEquals(bounds,js("JSON.stringify(document.getElementById('reader').getBoundingClientRect())"))
            instrumentation.runOnMainSync {
                val surface=ReaderHostQualificationSession.view!!.documentInk!!.ink
                surface.begin(Tool.Pen,surface.params)
                surface.accept(InkSample(2000,200,500,0),InkPhase.DOWN);surface.accept(InkSample(4000,500,700,1),InkPhase.UP)
            }
            js("document.getElementById('finishInk').click(); true")
            waitFor("!forestReadState().editing && forestReadState().inkTiles>0")
            assertEquals(SessionState.FINISHED,access.annotationSessionState(fresh.queue.session.id))
            assertEquals(1,access.annotation(fresh.queue.session.annotation)!!.strokes.size)
        } finally {
            activity?.close();ReaderHostQualificationSession.cleanup?.join()
            ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }

    private fun fixture():ByteArray=ByteArrayOutputStream().also {out ->ZipOutputStream(out).use {zip ->
        for((name,text) in linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Shared Ink Readback</dc:title></metadata><manifest><item id="t" href="text.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="t"/></spine></package>""",
            "text.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Write here. The next word stays after the handwriting.</p></body></html>""")) {
                zip.putNextEntry(ZipEntry(name).apply {time=0});zip.write(text.toByteArray());zip.closeEntry()
        }
    }}.toByteArray()
}
