package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.content.Intent
import kotlinx.coroutines.*

/** Only the resumed surface routes adoption; the reader's existing replacement
 * path drains ink/renderers before the app-lifetime job closes the old owner. */
internal class RestoreHandoffWatcher(private val activity:Activity,private val handoff:()->Unit={toReader(activity)}) {
    private val ui=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var resumed=false
    private var delivered=false
    init {ui.launch {SetupQualificationSession.host?.restoreSync?.state?.collect {check()}}}
    private fun check() {
        if(resumed && !delivered && ReaderHostQualificationSession.store==null &&
            SetupQualificationSession.host?.restoreSync?.state?.value?.handoff==true) {
            delivered=true;handoff()
        }
    }
    fun resume() {resumed=true;check()}
    fun pause() {resumed=false}
    fun close() {ui.cancel()}
    companion object {
        fun toReader(activity:Activity) {
            activity.startActivity(Intent(activity,ReaderHostQualificationActivity::class.java)
                .putExtra(ReaderHostQualificationActivity.RETURN_TO_SETUP,true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            activity.finish()
        }
    }
}
