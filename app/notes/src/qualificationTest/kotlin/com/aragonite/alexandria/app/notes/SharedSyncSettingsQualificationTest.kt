package com.aragonite.alexandria.app.notes

import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SharedSyncSettingsQualificationTest {
    private class Backend:KeyValueBackend {
        val data=mutableMapOf<String,String>()
        override fun readStrict(key:String)=data[key]
        override fun putDurably(key:String,value:String):Boolean {data[key]=value;return true}
        override fun getString(key:String):String?=error("strict")
        override fun putString(key:String,value:String):Unit=error("durable")
        override fun remove(key:String)=error("no reset")
    }
    @Test fun initialContentReadyWaitsForPrivateLoadOnlyOnceAndNeverAfterClose()=runBlocking<Unit> {
        for(mode in listOf("ready","failed","closed")) {
            val backend=Backend();val vault=ReplicaCredentialsStore(backend)
            if(mode!="failed") vault.claimLocal("library","replica")
            val gate=CompletableDeferred<Unit>()
            val identity:suspend ()->Pair<String,String> = {gate.await();"library" to "replica"}
            val model=SharedSyncSettingsController(identity,vault,ReplicaEnrollmentCoordinator(identity,vault,
                EnrollmentTransport {_,_,_->error("No network on initial load")}),{_,_->})
            var calls=0
            val editor=withContext(Dispatchers.Main) {SharedSyncSettingsEditor(InstrumentationRegistry.getInstrumentation().targetContext,model,
                onInitialContentReady={calls++})}
            try {
                withContext(Dispatchers.Main) {assertFalse(editor.initialContentReady);assertEquals(0,calls)}
                if(mode=="closed") withContext(Dispatchers.Main) {editor.close()}
                gate.complete(Unit)
                withTimeout(15000) {while(model.state.value.busy) delay(30)}
                if(mode!="closed") {
                    withTimeout(15000) {while(!withContext(Dispatchers.Main) {editor.initialContentReady}) delay(30)}
                    withContext(Dispatchers.Main) {assertEquals(1,calls)}
                    if(mode=="ready") {
                        assertTrue(model.save(ReplicaSyncPolicy(false,30)))
                        withTimeout(15000) {while(model.state.value.busy) delay(30)}
                    }
                }
                delay(100)
                withContext(Dispatchers.Main) {assertEquals(if(mode=="closed") 0 else 1,calls)}
            } finally {withContext(Dispatchers.Main) {editor.close()};model.close()}
        }
    }

    @Test fun nativeDraftConnectRotationAndSeparateEnableNeverSavePassword()=runBlocking<Unit> {
        val backend=Backend();val vault=ReplicaCredentialsStore(backend)
        vault.claimLocal("form-library","form-replica")
        var calls=0
        val release=CompletableDeferred<Unit>()
        val coordinator=ReplicaEnrollmentCoordinator({"form-library" to "form-replica"},vault,
            EnrollmentTransport {_,_,approval->assertFalse(approval.adoptLegacy);calls++;release.await();EnrollmentResult.CONFIRMED})
        val model=SharedSyncSettingsController({"form-library" to "form-replica"},vault,coordinator,{_,_->})
        var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        var editor:SharedSyncSettingsEditor?=null
        suspend fun native(action:()->Unit)=withContext(Dispatchers.Main) {action()}
        suspend fun waitFor(test:()->Boolean)=withTimeout(15000) {while(!withContext(Dispatchers.Main) {test()}) delay(30)}
        fun field(tag:String)=editor!!.findViewWithTag<EditText>(tag)
        fun button(tag:String)=editor!!.findViewWithTag<Button>(tag)
        fun install(saved:Bundle?=null) {scenario!!.onActivity {a ->
            editor=SharedSyncSettingsEditor(a,model,saved)
            a.setContentView(ScrollView(a).apply {addView(editor,android.view.ViewGroup.LayoutParams((330*a.resources.displayMetrics.density).toInt(),-2))})
        }}
        try {
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java);install()
            // Loaded controls can become enabled before Android measures their section bounds.
            waitFor {button("syncSetupConnect").isEnabled && editor!!.width>0 && editor!!.height>0 && !editor!!.isLayoutRequested}
            val before=backend.data.toMap()
            native {
                val connection=editor!!.findViewWithTag<SettingsSection>("syncConnectionSection")
                val schedule=editor!!.findViewWithTag<SettingsSection>("syncScheduleSection")
                assertSame(field("syncSetupServer"),connection.findViewWithTag<View>("syncSetupServer"))
                assertSame(button("syncSetupConnect"),connection.findViewWithTag<View>("syncSetupConnect"))
                assertSame(field("syncSetupMinutes"),schedule.findViewWithTag<View>("syncSetupMinutes"))
                assertSame(button("syncSetupSave"),schedule.findViewWithTag<View>("syncSetupSave"))
                assertNull(connection.findViewWithTag<View>("syncSetupSave"))
                assertNull(schedule.findViewWithTag<View>("syncSetupConnect"))
                assertTrue(connection.getChildAt(0).isAccessibilityHeading)
                assertTrue(schedule.top>connection.bottom)
                assertTrue(field("syncSetupServer").right<=connection.content.width)
                field("syncSetupServer").setText("https://server.example")
                field("syncSetupAccount").setText("author")
                field("syncSetupPassword").setText("test-secret-never-save")
                field("syncSetupMinutes").setText("30")
                assertFalse(editor!!.findViewWithTag<CheckBox>("syncSetupEnabled").isEnabled)
            }
            assertEquals(0,calls);assertEquals(before,backend.data)
            val draft=withContext(Dispatchers.Main) {editor!!.snapshot().also {assertFalse(it.toString().contains("test-secret"));editor!!.close()}}
            scenario.recreate();install(draft)
            waitFor {button("syncSetupConnect").isEnabled}
            native {
                assertEquals("https://server.example",field("syncSetupServer").text.toString())
                assertEquals("30",field("syncSetupMinutes").text.toString())
                assertEquals("",field("syncSetupPassword").text.toString())
                field("syncSetupPassword").setText("test-secret-never-save")
                button("syncSetupConnect").performClick()
                assertEquals("",field("syncSetupPassword").text.toString())
            }
            waitFor {calls==1 && model.state.value.busy}
            native {editor!!.close()};scenario.recreate();install()
            assertEquals(1,calls);release.complete(Unit)
            waitFor {editor!!.findViewWithTag<CheckBox>("syncSetupEnabled").isEnabled}
            assertFalse(vault.syncPolicy("form-library","form-replica").enabled)
            native {
                assertFalse(field("syncSetupServer").isEnabled)
                editor!!.findViewWithTag<CheckBox>("syncSetupEnabled").isChecked=true
                field("syncSetupMinutes").setText("45")
            }
            assertFalse(vault.syncPolicy("form-library","form-replica").enabled)
            native {button("syncSetupSave").performClick()}
            waitFor {!model.state.value.busy && model.state.value.policy.enabled}
            assertEquals(ReplicaSyncPolicy(true,45),vault.syncPolicy("form-library","form-replica"))
            assertFalse(backend.data.values.any {it.contains("test-secret")})
            assertEquals(1,calls)
            native {assertTrue(button("syncSetupSave").right<=editor!!.width)}
        } finally {
            release.complete(Unit);native {editor?.close()};scenario?.close();model.close()
        }
    }
}
