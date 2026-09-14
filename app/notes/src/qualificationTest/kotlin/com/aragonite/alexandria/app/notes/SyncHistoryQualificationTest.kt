package com.aragonite.alexandria.app.notes

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.format.SyncHistorySnapshot
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

/** Native Views only, leaving the Viwoods firmware's UiAutomation registration intact. */
class SyncHistoryQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun owner()=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,"history-${UUID.randomUUID()}")},
        executor=Executors.newSingleThreadExecutor(),poster={Handler(Looper.getMainLooper()).post(it)},qualifyReaderStorage=true)
    private suspend fun waitFor(test:()->Boolean)=withTimeout(15000) {while(!withContext(Dispatchers.Main) {test()}) delay(30)}
    private fun sample()=SyncHistorySnapshot(2,3,1,90,42,7,true,false,true,
        SyncHistorySnapshot.ReplayMarker.CURRENT,4,1,SyncHistorySnapshot.LegacyArchives.INCOMPLETE,null,null)

    @Test fun nativeSummaryFitsNarrowHostAndRefreshDoesNotClaimCompletion()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        var view:SyncHistoryView?=null;var reads=0;var ready=0;var fail=false
        try {
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            lateinit var activity:SettingsQualificationActivity
            scenario.onActivity {activity=it}
            withContext(Dispatchers.Main) {
                view=SyncHistoryView(activity,{reads++;if(fail) error("SECRET-PRIVATE-ERROR") else sample()},ready={ready++})
                activity.setContentView(ScrollView(activity).apply {addView(view,ViewGroup.LayoutParams((330*resources.displayMetrics.density).toInt(),-2))})
            }
            waitFor {view!!.initialContentReady && view!!.width>0}
            withContext(Dispatchers.Main) {
                val host=view!!
                assertEquals(1,reads);assertEquals(1,ready)
                assertEquals(context.getString(R.string.sync_history_replay_current),host.findViewWithTag<TextView>("historyReplay").text)
                assertEquals(context.getString(R.string.sync_history_archives_incomplete),host.findViewWithTag<TextView>("historyArchive").text)
                assertNotNull(host.findViewWithTag<View>("historyIdentityWarning"))
                assertEquals(context.getString(R.string.sync_history_repairs,4),host.findViewWithTag<TextView>("historyRepairs").text)
                for(tag in listOf("historyRefresh","historyQueue","historyChecks","historyRetained")) {
                    val child=host.findViewWithTag<View>(tag)
                    assertTrue(child.width>0 && child.width<=host.width)
                }
                host.findViewWithTag<Button>("historyRefresh").performClick()
                assertEquals(2,reads);assertEquals(1,ready)
                fail=true;host.findViewWithTag<Button>("historyRefresh").performClick()
                assertNull(host.findViewWithTag<View>("historyQueue"))
                assertEquals(context.getString(R.string.sync_history_unavailable),host.findViewWithTag<TextView>("historyStatus").text)
                fun inspect(v:View) {
                    if(v is TextView) assertFalse(v.text.contains("SECRET"))
                    if(v is ViewGroup) repeat(v.childCount) {inspect(v.getChildAt(it))}
                }
                inspect(host);host.close();host.findViewWithTag<Button>("historyRefresh").performClick()
                assertEquals(3,reads);assertEquals(1,ready)
            }
            delay(2200);assertEquals(3,reads) // No background polling.
        } finally {withContext(Dispatchers.Main) {view?.close()};scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }

    @Test fun closingPendingReadSuppressesPublicationAndReady()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        var view:SyncHistoryView?=null;val gate=CompletableDeferred<SyncHistorySnapshot>();var ready=0
        try {
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            scenario.onActivity {activity->
                view=SyncHistoryView(activity,{withContext(NonCancellable) {gate.await()}},ready={ready++})
                activity.setContentView(view)
                assertFalse(view!!.initialContentReady);view!!.close()
            }
            gate.complete(sample());delay(250)
            withContext(Dispatchers.Main) {assertEquals(0,ready);assertNull(view!!.findViewWithTag<View>("historyQueue"))}
        } finally {gate.complete(sample());withContext(Dispatchers.Main) {view?.close()};scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }

    @Test fun settingsHistoryUsesRealOwnerRestoresDestinationAndRefreshesOnce()=runBlocking<Unit> {
        val store=owner();var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        try {
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            var page=SharedSettingsTestUi.page();var activity=SharedSettingsTestUi.activity()
            waitFor {activity.completedFrameRefreshes==1}
            withContext(Dispatchers.Main) {page.show(SharedSettingsView.Section.SYNC)}
            waitFor {page.contentReady && activity.completedFrameRefreshes==2}
            SharedSettingsTestUi.click("settingsSection:HISTORY")
            waitFor {page.contentReady && activity.completedFrameRefreshes==3}
            val before=store.syncHistorySnapshot()
            SharedSettingsTestUi.click("historyRefresh");delay(500)
            assertEquals(3,activity.completedFrameRefreshes)
            assertEquals(before,store.syncHistorySnapshot())
            scenario.recreate();page=SharedSettingsTestUi.page();activity=SharedSettingsTestUi.activity()
            waitFor {page.contentReady && activity.completedFrameRefreshes==1}
            withContext(Dispatchers.Main) {
                assertEquals(SharedSettingsView.Section.HISTORY,page.section)
                assertEquals(context.getString(R.string.sync_history_inactive),page.findViewWithTag<TextView>("historyActivation").text)
                page.back()
            }
            waitFor {page.section==SharedSettingsView.Section.SYNC && activity.completedFrameRefreshes==2}
            assertEquals(before,store.syncHistorySnapshot())
        } finally {scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()}
    }
}
