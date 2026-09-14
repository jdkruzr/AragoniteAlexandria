package com.aragonite.alexandria.app.notes

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.reader.*
import io.rhizome.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

class BookTransfersQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun owner()=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"transfers-${UUID.randomUUID()}")},
        executor=Executors.newSingleThreadExecutor(),poster={Handler(Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
    private suspend fun waitFor(test:()->Boolean)=withTimeout(15000) {while(!withContext(Dispatchers.Main) {test()}) delay(30)}
    @Test fun nativeProgressKeepsOfflineTruthAndRetryExplicitWithRestorablePages()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        var view:BookTransfersView?=null
        val a="a".repeat(64);val b="b".repeat(64)
        fun book(id:String,local:Boolean)=BookSnapshot(BookRecord(id,2048,"application/epub+zip",
            VersionedJson("""{"version":1,"title":"A Rather Long Book Title For A Narrow Screen"}""")),null,false,local)
        val one=BookTransferPage(listOf(
            BookTransferSnapshot(book(a,false),TransferJob(AssetDescriptor(a,2048),TransferDirection.DOWNLOAD,TransferPhase.TRANSFERRING,verifiedBytes=1024,localReady=true,serverReady=true,checkedAt=1000)),
            BookTransferSnapshot(book(b,true),TransferJob(AssetDescriptor(b,2048),TransferDirection.UPLOAD,TransferPhase.FAILED,error="SECRET-MUST-NOT-BE-DISPLAYED"))),b,true)
        val two=BookTransferPage(listOf(BookTransferSnapshot(book(b,true),null)),null,true)
        var retries=0;var reads=0;var ready=0
        try {
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            lateinit var activity:SettingsQualificationActivity
            scenario.onActivity {activity=it}
            suspend fun install(saved:android.os.Bundle?=null)=withContext(Dispatchers.Main) {
                view?.close()
                view=BookTransfersView(activity,{cursor->reads++;if(cursor==null) one else two},{id->assertEquals(b,id);retries++;true},saved,ready={ready++})
                activity.setContentView(ScrollView(activity).apply {addView(view,android.view.ViewGroup.LayoutParams((330*resources.displayMetrics.density).toInt(),-2))})
            }
            install();waitFor {view!!.initialContentReady && view!!.width>0}
            // Optional evidence only; bounds/state assertions below always run. Firmware with
            // its own UiAutomation service can capture externally through the host's SSH path.
            if(InstrumentationRegistry.getArguments().getString("captureScreenshots")!="false")
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let {bitmap ->
                try {java.io.File(context.cacheDir,"book-transfers-narrow.png").outputStream().use {bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}}
                finally {bitmap.recycle()}
            }
            withContext(Dispatchers.Main) {
                val host=view!!
                assertEquals(context.getString(R.string.book_transfers_missing),host.findViewWithTag<TextView>("transferLocal:$a").text)
                assertEquals(context.getString(R.string.book_transfers_local),host.findViewWithTag<TextView>("transferLocal:$b").text)
                assertEquals(View.GONE,host.findViewWithTag<View>("transferRetry:$a").visibility)
                assertEquals(View.VISIBLE,host.findViewWithTag<View>("transferRetry:$b").visibility)
                fun inspect(v:View) {
                    if(v is TextView) assertFalse(v.text.contains("SECRET"))
                    if(v is android.view.ViewGroup) repeat(v.childCount) {inspect(v.getChildAt(it))}
                }
                inspect(host)
                for(tag in listOf("transfersRefresh","transfersNext","transfersPrevious","transferRetry:$b")) {
                    val button=host.findViewWithTag<Button>(tag)
                    assertTrue(button.width>0 && button.width<=host.width)
                }
                assertEquals(0,retries)
                host.findViewWithTag<Button>("transferRetry:$b").performClick()
            }
            waitFor {retries==1 && view!!.findViewWithTag<Button>("transfersNext").isEnabled}
            withContext(Dispatchers.Main) {view!!.findViewWithTag<Button>("transfersNext").performClick()}
            waitFor {view!!.findViewWithTag<View>("transfer:$a")==null}
            val saved=withContext(Dispatchers.Main) {view!!.snapshot()}
            install(saved);waitFor {view!!.initialContentReady}
            withContext(Dispatchers.Main) {
                assertNull(view!!.findViewWithTag<View>("transfer:$a"))
                assertTrue(view!!.findViewWithTag<Button>("transfersPrevious").isEnabled)
                assertFalse(view!!.findViewWithTag<Button>("transfersNext").isEnabled)
                view!!.findViewWithTag<Button>("transfersPrevious").performClick()
            }
            waitFor {view!!.findViewWithTag<View>("transfer:$a")!=null}
            val callbacks=ready
            withContext(Dispatchers.Main) {view!!.findViewWithTag<Button>("transfersRefresh").performClick()}
            waitFor {view!!.findViewWithTag<Button>("transfersRefresh").isEnabled}
            assertEquals(callbacks,ready) // Routine status refresh is not a page transition.
            withContext(Dispatchers.Main) {view!!.close()}
            val readsAtClose=reads;delay(2200);assertEquals(readsAtClose,reads);assertEquals(1,retries)
        } finally {withContext(Dispatchers.Main) {view?.close()};scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }

    @Test fun settingsTransferDestinationWaitsForInitialReadAndBackReturnsToSync()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            val page=SharedSettingsTestUi.page();val activity=SharedSettingsTestUi.activity()
            waitFor {activity.completedFrameRefreshes==1}
            withContext(Dispatchers.Main) {page.show(SharedSettingsView.Section.TRANSFERS)}
            waitFor {page.contentReady && activity.completedFrameRefreshes==2}
            delay(2500);assertEquals(2,activity.completedFrameRefreshes)
            withContext(Dispatchers.Main) {assertEquals(context.getString(R.string.book_transfers_empty),page.findViewWithTag<TextView>("transfersStatus").text);page.back()}
            waitFor {page.section==SharedSettingsView.Section.SYNC && activity.completedFrameRefreshes==3}
            assertFalse(store.retryBookTransfer("a".repeat(64)))
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }

    @Test fun failedInitialReadIsReadyButClosedLoadCannotPublishOrRetry()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        var view:BookTransfersView?=null
        val gate=CompletableDeferred<BookTransferPage>();var ready=0;var retries=0
        try {
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            lateinit var activity:SettingsQualificationActivity
            scenario.onActivity {activity=it}
            withContext(Dispatchers.Main) {
                view=BookTransfersView(activity,{error("SECRET-PRIVATE-ERROR")},{retries++;true},ready={ready++})
                activity.setContentView(view)
            }
            waitFor {view!!.initialContentReady}
            withContext(Dispatchers.Main) {
                assertEquals(1,ready)
                assertEquals(context.getString(R.string.book_transfers_unavailable),view!!.findViewWithTag<TextView>("transfersStatus").text)
                view!!.close()
                view=BookTransfersView(activity,{gate.await()},{retries++;true},ready={ready++})
                activity.setContentView(view)
                assertFalse(view!!.initialContentReady);view!!.close()
            }
            gate.complete(BookTransferPage(emptyList(),null,false));delay(250)
            assertEquals(1,ready);assertEquals(0,retries)
        } finally {withContext(Dispatchers.Main) {view?.close()};scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }
}
