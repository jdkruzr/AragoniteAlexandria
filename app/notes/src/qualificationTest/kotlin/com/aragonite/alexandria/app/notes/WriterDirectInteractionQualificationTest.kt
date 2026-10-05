package com.aragonite.alexandria.app.notes

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

/** Actual writer and native IME, with disposable data and the detected device ink backend. */
class WriterDirectInteractionQualificationTest {
    @Test fun selectionReturnsToPenFingerMovesTextAndTypingStaysOnPage()=runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val main=Handler(Looper.getMainLooper())
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"direct-writer-${UUID.randomUUID()}")},
            executor=Executors.newSingleThreadExecutor(),poster={main.post(it)},qualifyReaderStorage=true)
        var scenario:ActivityScenario<WriterQualificationActivityNote>?=null
        suspend fun <T> result(enqueue:((T)->Unit)->Unit):T=withTimeout(10000) {
            CompletableDeferred<T>().also {d->enqueue {d.complete(it)}}.await()
        }
        suspend fun waitFor(test:()->Boolean)=withTimeout(15000) {while(!withContext(Dispatchers.Main) {test()}) delay(30)}
        try {
            store.readerIdentity();val notebook=store.syncCurrentNotebookId()
            store.save(Stroke(points=listOf(StrokePoint(1000,1000,500,0),StrokePoint(1800,1600,600,1))))
            val original=TextBox(x=4000,y=2000,width=3000,height=650,text="Move Me",fontSize=300,fontName="")
            store.saveTextBox(original);store.readerIdentity()
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(Intent(context,WriterQualificationActivityNote::class.java)
                .putExtra(WriterQualificationActivityNote.NOTEBOOK,notebook))
            lateinit var writer:WriterQualificationActivityNote
            scenario.onActivity {writer=it}
            waitFor {writer.hasWindowFocus() && WriterHostActivity::class.java.getDeclaredField("editorLoaded").apply {isAccessible=true}.getBoolean(writer)}
            val draw=withContext(Dispatchers.Main) {writer.findViewById<DrawView>(R.id.draw_view)}
            suspend fun gesture(tool:Int,points:List<Pair<Int,Int>>,cancel:Boolean=false)=withContext(Dispatchers.Main) {
                val down=SystemClock.uptimeMillis()
                points.forEachIndexed {i,p ->
                    val rect=draw.boxScreenRect(original.copy(x=p.first,y=p.second,width=1,height=1))
                    val props=MotionEvent.PointerProperties().apply {id=0;toolType=tool}
                    val coords=MotionEvent.PointerCoords().apply {x=rect.left;y=rect.top;pressure=.5f;size=.1f}
                    val action=if(i==0) MotionEvent.ACTION_DOWN else if(i==points.lastIndex) {
                        if(cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
                    } else MotionEvent.ACTION_MOVE
                    val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,1,arrayOf(props),arrayOf(coords),0,0,1f,1f,0,0,
                        if(tool==MotionEvent.TOOL_TYPE_STYLUS) android.view.InputDevice.SOURCE_STYLUS else android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    try {assertTrue(draw.onTouchEvent(event))} finally {event.recycle()}
                }
            }
            withContext(Dispatchers.Main) {writer.findViewById<View>(R.id.cell_lasso).performClick()}
            gesture(MotionEvent.TOOL_TYPE_STYLUS,listOf(8000 to 8000,9000 to 8000,9000 to 9000,8000 to 8000))
            withContext(Dispatchers.Main) {assertEquals(Tool.Lasso,draw.activeTool);assertFalse(draw.hasLassoSelection)}
            gesture(MotionEvent.TOOL_TYPE_STYLUS,listOf(500 to 500,2200 to 500,2200 to 2100,500 to 2100,500 to 500))
            withContext(Dispatchers.Main) {
                assertEquals(Tool.Pen,draw.activeTool)
                assertEquals(Tool.Lasso,draw.inputTool)
                assertTrue(draw.hasLassoSelection)
                assertTrue(writer.findViewById<View>(R.id.cell_fountain).isSelected)
            }
            gesture(MotionEvent.TOOL_TYPE_STYLUS,listOf(1200 to 1200,1700 to 1700,1700 to 1700))
            assertTrue(result<List<Stroke>>(store::load).single().points.first().x>1000)
            gesture(MotionEvent.TOOL_TYPE_STYLUS,listOf(8000 to 8000,8000 to 8000))
            withContext(Dispatchers.Main) {assertFalse(draw.hasLassoSelection);assertEquals(Tool.Pen,draw.inputTool)}
            delay(400) // Match the deliberate post-pen palm-rejection interval.
            gesture(MotionEvent.TOOL_TYPE_FINGER,listOf(5000 to 2200,5000 to 2200))
            withContext(Dispatchers.Main) {assertEquals(original.id,draw.selectedBoxIdSnapshot);assertEquals(Tool.Pen,draw.activeTool)}
            gesture(MotionEvent.TOOL_TYPE_FINGER,listOf(5000 to 2200,6000 to 3200,6000 to 3200))
            val moved=result<List<TextBox>>(store::loadTextBoxes).single()
            assertTrue(moved.x>original.x);assertTrue(moved.y>original.y);assertEquals(original.text,moved.text)
            gesture(MotionEvent.TOOL_TYPE_FINGER,listOf(6000 to 3200,6500 to 3700,6500 to 3700),cancel=true)
            assertEquals(moved,result<List<TextBox>>(store::loadTextBoxes).single())

            withContext(Dispatchers.Main) {
                writer.findViewById<View>(R.id.cell_text).performClick()
                writer.findViewById<View>(R.id.cell_text).performClick()
                val toolbar=WriterHostActivity::class.java.getDeclaredField("toolBar").apply {isAccessible=true}.get(writer)
                val popup=ToolBar::class.java.getDeclaredField("openPopup").apply {isAccessible=true}.get(toolbar) as android.widget.PopupWindow
                val toggle=popup.contentView.findViewWithTag<android.widget.CheckBox>("writerTextBorder")
                assertTrue(toggle.isChecked);toggle.performClick()
                assertFalse(draw.activeTextShowBorder)
                popup.contentView.findViewWithTag<View>("writerTextClose").performClick()
            }
            assertFalse(store.syncSettings().textShowBorder)
            gesture(MotionEvent.TOOL_TYPE_STYLUS,listOf(1000 to 11000,5000 to 11800,5000 to 11800))
            fun editor()=writer.findViewById<View>(R.id.canvas_container).findViewWithTag<EditText>("inlineWriterText")
            waitFor {editor()?.hasFocus()==true && writer.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true}
            withContext(Dispatchers.Main) {
                val edit=editor()!!
                assertSame(draw.parent,edit.parent)
                assertTrue(draw.isShown)
                assertTrue(edit.width<(draw.parent as View).width)
                val position=IntArray(2).also {edit.getLocationOnScreen(it)}
                val visible=android.graphics.Rect().also {writer.window.decorView.getWindowVisibleDisplayFrame(it)}
                assertTrue("Bottom-of-page editor must stay above the keyboard",position[1]+edit.height<=visible.bottom)
                edit.setText("Direct typing, no modal.")
                assertEquals("Direct typing, no modal.",edit.text.toString())
            }
            delay(250) // Capture a committed native frame, not the pre-setText display.
            if (InstrumentationRegistry.getArguments().getString("capture_inline") == "true") {
                InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {putString("writer_capture","ready")})
                delay(20_000) // Optional host-side screencap, without taking over firmware UiAutomation.
            }
            // Viwoods owns UiAutomation via FocusMonitorService. Capture our own View tree
            // without replacing that firmware service or requesting additional permissions.
            val bitmap=withContext(Dispatchers.Main) {
                val root=writer.findViewById<View>(android.R.id.content)
                android.graphics.Bitmap.createBitmap(root.width,root.height,android.graphics.Bitmap.Config.ARGB_8888).also {
                    root.draw(android.graphics.Canvas(it))
                }
            }
            withContext(Dispatchers.IO) {
                try {java.io.File(context.cacheDir,"writer-inline-qualification.png").outputStream().use {
                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
                }} finally {bitmap.recycle()}
            }
            gesture(MotionEvent.TOOL_TYPE_FINGER,listOf(9000 to 9000,9000 to 9000))
            waitFor {editor()==null && writer.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())!=true}
            val saved=result<List<TextBox>>(store::loadTextBoxes)
            assertEquals(2,saved.size);assertEquals("Direct typing, no modal.",saved.single {it.id!=original.id}.text)
            assertEquals(0,saved.single {it.id!=original.id}.borderWidth)
            assertEquals(original.borderWidth,saved.single {it.id==original.id}.borderWidth)
            // Per-box Options can turn it back on/off without changing the new-box default.
            for (enabled in listOf(true,false)) {
                val box=result<List<TextBox>>(store::loadTextBoxes).single {it.id!=original.id}
                withContext(Dispatchers.Main) {
                    draw.onBoxSelected?.invoke(box,draw.boxScreenRect(box))
                    val menu=WriterHostActivity::class.java.getDeclaredField("textBoxMenu").apply {isAccessible=true}.get(writer)
                    val popup=TextBoxMenuView::class.java.getDeclaredField("popup").apply {isAccessible=true}.get(menu) as android.widget.PopupWindow
                    (popup.contentView as android.view.ViewGroup).getChildAt(1).performClick() // Options
                }
                waitFor {writer.findViewById<View>(R.id.check_textbox_border)!=null}
                withContext(Dispatchers.Main) {
                    val border=writer.findViewById<android.widget.CheckBox>(R.id.check_textbox_border)
                    assertEquals(!enabled,border.isChecked)
                    assertEquals(context.getString(R.string.writer_text_show_border),border.text)
                    border.performClick()
                    writer.findViewById<View>(R.id.btn_textbox_done).performClick()
                }
                assertEquals(if(enabled) TextBox.DEFAULT_BORDER_WIDTH else 0,
                    result<List<TextBox>>(store::loadTextBoxes).single {it.id==box.id}.borderWidth)
                assertFalse(store.syncSettings().textShowBorder)
            }
            // The same default also seeds handwriting converted to a native text box.
            withContext(Dispatchers.Main) {
                val recognized=draw.prepareRecognizedTextBox(draw.boxScreenRect(original),"Recognized")!!
                assertEquals(0,recognized.borderWidth);draw.discardPendingNewBox(recognized.id)
            }
            assertEquals(1,result<List<Stroke>>(store::load).size) // Dismissal never made ink.
            withContext(Dispatchers.Main) {draw.editSelectedBox()}
            waitFor {editor()!=null}
            withContext(Dispatchers.Main) {
                editor()!!.setText("Back saves typing too.")
                @Suppress("DEPRECATION")
                writer.onBackPressed()
            }
            assertEquals("Back saves typing too.",result<List<TextBox>>(store::loadTextBoxes).single {it.id!=original.id}.text)
            gesture(MotionEvent.TOOL_TYPE_STYLUS,listOf(1000 to 8000,1000 to 8000))
            waitFor {editor()!=null}
            withContext(Dispatchers.Main) {@Suppress("DEPRECATION") writer.onBackPressed()}
            assertEquals("An empty draft is not a stored box",2,result<List<TextBox>>(store::loadTextBoxes).size)
            val typed=result<List<TextBox>>(store::loadTextBoxes).single {it.id!=original.id}
            withContext(Dispatchers.Main) {draw.onOverlayEditRequested?.invoke(typed,false)}
            waitFor {editor()!=null}
            withContext(Dispatchers.Main) {editor()!!.setText("Saved on pause.")}
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            assertEquals("Saved on pause.",result<List<TextBox>>(store::loadTextBoxes).single {it.id!=original.id}.text)
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }
}
