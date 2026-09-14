package com.aragonite.alexandria.app.notes

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.enrollment.*
import com.aragonite.alexandria.core.format.NotebookRepository
import com.aragonite.alexandria.core.ink.Stroke
import com.aragonite.alexandria.core.ink.StrokePoint
import io.rhizome.core.RowLimits
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.util.concurrent.Executors

/** Opt-in real form → real vault → default HTTPS → disposable Server.
 * No injected enrollment result, connectivity hint, transport, or UI automation service.
 */
class SettingsEnrollmentQualificationTest {
    @Test fun realFormEnrollment()=runBlocking<Unit> {
        val args=InstrumentationRegistry.getArguments()
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName=="com.aragonite.alexandria.qualification")
        val run=requireNotNull(args.getString("runId")).also {require(it.matches(Regex("[A-Za-z0-9_-]{1,40}")))}
        val invocation=requireNotNull(args.getString("invocation"))
        val phase=requireNotNull(args.getString("phase"))
        require(phase in listOf("settings-seed","settings-reopen","settings-revoked"))
        val server=requireNotNull(args.getString("httpsServer")).also {
            require(it.matches(Regex("https://[a-z0-9-]+\\.trycloudflare\\.com/[0-9a-f]{64}")))
        }
        val password=requireNotNull(args.getString("httpsPassword")).also {require(it.matches(Regex("[0-9a-f]{64}")))}
        require(args.getString("httpsProxyPort")==null) // Exercise the actual Android default route.
        // Fail before creating a test library or binding a target when fixture DNS is unavailable.
        withContext(Dispatchers.IO) {java.net.InetAddress.getAllByName(java.net.URI(server).host)}
        val name="${run}_settings_form"
        val file=context.getDatabasePath("reader-qualification-$name.db")
        check(file.exists()==(phase!="settings-seed"))
        val evidence=context.getSharedPreferences(name,Context.MODE_PRIVATE)
        if(phase!="settings-seed") {
            check(evidence.getString("invocation",null)==invocation)
            check(evidence.getInt("pid",0)!=Process.myPid())
        }
        val secrets=SecureCredentialsStore(EncryptedPrefsCredentialsBackend(context))
        val store=NotebookStore(repoProvider={NotebookRepository.openIsolatedQualification(context,name)},
            executor=Executors.newSingleThreadExecutor(),poster={Handler(Looper.getMainLooper()).post(it)},
            secureCredentials=secrets,qualifyReaderStorage=true)
        var scenario:ActivityScenario<SettingsQualificationActivity>?=null
        lateinit var page:SharedSettingsView
        suspend fun native(block:()->Unit)=withContext(Dispatchers.Main) {block()}
        fun field(tag:String)=page.findViewWithTag<EditText>(tag)
        fun button(tag:String)=page.findViewWithTag<Button>(tag)
        fun enabled()=page.findViewWithTag<CheckBox>("syncSetupEnabled")
        suspend fun waitFor(block:suspend ()->Boolean)=withTimeout(60_000) {while(!block()) delay(40)}
        suspend fun ink() {store.save(Stroke(points=listOf(StrokePoint(50,60,500,0))));store.readerIdentity()}
        suspend fun drained() {
            waitFor {store.syncHistorySnapshot().let {it.initialPullComplete && it.pendingChanges==0L}}
            withTimeout(30_000) {store.sharedSyncControls.status.first {it is ForegroundSyncStatus.Waiting}}
        }
        try {
            val identity=store.readerIdentity()
            val target=ReplicaCredentialScope(server,"forestread-disposable",identity.first,identity.second)
            if(phase!="settings-seed") {
                check(evidence.getString("library",null)==identity.first && evidence.getString("replica",null)==identity.second)
                check(secrets.replicas.read(target)?.tokenHash==evidence.getString("hash",null))
                check(secrets.replicas.syncPolicy(identity.first,identity.second).enabled)
            }
            // Only reduce the real worker's batch size to the existing fixture's two-op limit.
            // The normal Settings controller still creates/drives it with actual route callbacks.
            store.mixedSyncForQualification(limits=RowLimits(maxOps=2,targetPageBytes=2048))
            if(phase=="settings-seed" || phase=="settings-revoked") ink()
            val before=store.syncHistorySnapshot()
            ReaderHostQualificationSession.store=store
            scenario=ActivityScenario.launch(SettingsQualificationActivity::class.java)
            page=SharedSettingsTestUi.page()
            native {page.show(SharedSettingsView.Section.SYNC)}
            val model=requireNotNull(store.sharedSyncSettings(context))
            waitFor {!model.state.value.busy && withContext(Dispatchers.Main) {page.contentReady}}
            suspend fun connect(secret:String) {
                native {
                    field("syncSetupPassword").setText(secret)
                    check(button("syncSetupConnect").isEnabled)
                    button("syncSetupConnect").performClick()
                    check(field("syncSetupPassword").text.isEmpty())
                }
                waitFor {!model.state.value.busy}
            }
            suspend fun saveEnabled(value:Boolean) {
                native {enabled().isChecked=value;field("syncSetupMinutes").setText("0");button("syncSetupSave").performClick()}
                waitFor {!model.state.value.busy && model.state.value.policy.enabled==value}
            }
            if(phase=="settings-seed") {
                check(model.state.value.result==EnrollmentResult.LOCAL_ONLY)
                native {
                    field("syncSetupServer").setText(server);field("syncSetupAccount").setText(target.account)
                    check(!enabled().isEnabled)
                }
                connect("wrong-disposable-password")
                check(model.state.value.result==EnrollmentResult.ADMIN_REJECTED) {"Wrong-password result: ${model.state.value.result}"}
                val prepared=requireNotNull(secrets.replicas.read(target))
                check(!prepared.enrolled)
                connect(password) // Proxy commits enrollment but deliberately loses the 204.
                check(model.state.value.result==EnrollmentResult.RETRYABLE) {"Lost-response result: ${model.state.value.result}"}
                check(secrets.replicas.read(target)?.tokenHash==prepared.tokenHash)
                native {
                    field("syncSetupPassword").setText(password);button("syncSetupConnect").performClick()
                    check(!page.snapshot().toString().contains(password))
                }
                scenario.recreate();page=SharedSettingsTestUi.page()
                waitFor {!model.state.value.busy && model.state.value.result==EnrollmentResult.CONFIRMED &&
                    withContext(Dispatchers.Main) {enabled().isEnabled}}
                check(secrets.replicas.read(target)?.tokenHash==prepared.tokenHash)
                check(!secrets.replicas.syncPolicy(identity.first,identity.second).enabled)
                check(store.syncHistorySnapshot()==before) // Connect alone cannot activate or send.
                native {
                    check(field("syncSetupPassword").text.isEmpty());check(!field("syncSetupServer").isEnabled)
                    enabled().isChecked=true
                }
                check(!secrets.replicas.syncPolicy(identity.first,identity.second).enabled) // Still a draft.
                saveEnabled(true);drained() // Actual default-network callback, no online(true) injection.
                saveEnabled(false)
                withTimeout(10_000) {store.sharedSyncControls.status.first {it==ForegroundSyncStatus.Paused}}
                ink();val disabled=store.syncHistorySnapshot();check(disabled.pendingChanges>0)
                delay(700);check(store.syncHistorySnapshot()==disabled)
                saveEnabled(true);drained()
            } else if(phase=="settings-reopen") {
                native {check(enabled().isChecked);check(field("syncSetupPassword").text.isEmpty());check(!button("syncSetupConnect").isEnabled)}
                drained();ink();drained()
            } else {
                withTimeout(30_000) {store.sharedSyncControls.status.first {it is ForegroundSyncStatus.Blocked}}
                check(store.syncHistorySnapshot()==before) // Rejection must retain the queued edit.
                native {page.findViewWithTag<Button>("sharedSyncRetry").performClick()}
                delay(1200)
                withTimeout(30_000) {store.sharedSyncControls.status.first {it is ForegroundSyncStatus.Blocked}}
                check(store.syncHistorySnapshot()==before)
                saveEnabled(false) // Leave this disposable revoked device stopped.
            }
            check(secrets.replicas.read(target)?.enrolled==true)
            val settings=CompletableDeferred<com.aragonite.alexandria.core.format.Settings>()
            store.loadSettings {settings.complete(it)}
            check(!settings.await().toString().contains(password))
            check(evidence.edit().putString("invocation",invocation).putString("library",identity.first)
                .putString("replica",identity.second).putString("hash",secrets.replicas.read(target)!!.tokenHash)
                .putInt("pid",Process.myPid()).commit())
        } finally {
            scenario?.close();ReaderHostQualificationSession.store=null;store.shutdown()
        }
    }
}
