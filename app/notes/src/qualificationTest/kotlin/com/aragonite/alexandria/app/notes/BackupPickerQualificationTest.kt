package com.aragonite.alexandria.app.notes

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aragonite.alexandria.app.notes.recovery.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Real system picker; the runner sends Android Back from the shell on picker_ready.
 * No UiAutomation (unsupported by Mini firmware), selected file, or user library. */
class BackupPickerQualificationTest {
    @Test fun androidBackFromRestorePickerKeepsSettingsAndOwner()=runBlocking<Unit> {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("pickerBack")=="true")
        val context=instrumentation.targetContext
        val previous=SetupQualificationSession.host
        val host=QualificationSetupController(context,"picker-${UUID.randomUUID().toString().take(24)}")
        suspend fun ready(status:SetupStatus)=withTimeout(30000) {
            while(host.state.value.status!=status) {host.lastFailure?.let{throw it};delay(30)}
        }
        ready(SetupStatus.EMPTY);host.create();ready(SetupStatus.LOCAL_ONLY)
        val owner=host.readerStore();val identity=owner.readerIdentity();val before=owner.syncHistorySnapshot()
        var reader:ActivityScenario<ReaderHostQualificationActivity>?=null
        try {
            SetupQualificationSession.host=host;ReaderHostQualificationSession.store=null
            reader=ActivityScenario.launch(ReaderHostQualificationActivity::class.java)
            withTimeout(20000) {while(ReaderHostQualificationSession.view==null) delay(30)}
            reader.onActivity {it.startActivity(Intent(it,SettingsQualificationActivity::class.java))}
            SharedSettingsTestUi.click("settingsSection:DATA")
            val activity=SharedSettingsTestUi.activity()
            SharedSettingsTestUi.click("backupImport")
            withTimeout(15000) {while(withContext(Dispatchers.Main) {
                ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity)==Stage.RESUMED
            }) delay(30)}
            instrumentation.sendStatus(0,Bundle().apply {putString("picker_ready","restore")})
            withTimeout(30000) {while(!withContext(Dispatchers.Main) {
                ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity)==Stage.RESUMED
            }) delay(30)}
            assertSame(activity,SharedSettingsTestUi.activity())
            assertEquals(SharedSettingsView.Section.DATA,SharedSettingsTestUi.page().section)
            assertFalse(activity.isFinishing);assertFalse(owner.isClosingForReplacement)
            assertSame(owner,host.readerStore());assertEquals(identity,owner.readerIdentity())
            assertEquals(before,owner.syncHistorySnapshot())
            assertFalse(host.hasReplacement)
            withContext(Dispatchers.Main) {
                assertTrue(activity.window.decorView.findViewWithTag<View>("backupImport").isEnabled)
                activity.onBackPressed()
            }
            assertEquals(SharedSettingsView.Section.HOME,SharedSettingsTestUi.page().section)
        } finally {
            withContext(Dispatchers.Main) {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).toList().forEach {it.finish()}
            }
            reader?.close();ReaderHostQualificationSession.cleanup?.join()
            SetupQualificationSession.host=previous;owner.shutdown()
        }
    }
}
