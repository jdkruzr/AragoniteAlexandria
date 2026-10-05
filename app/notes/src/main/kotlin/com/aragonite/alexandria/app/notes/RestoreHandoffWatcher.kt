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
    init {ui.launch {AlexandriaHosts.owner(activity)?.restoreSync?.state?.collect {check()}}}
    private fun check() {
        if(resumed && !delivered && AlexandriaHosts.injectedStore==null &&
            AlexandriaHosts.owner(activity)?.restoreSync?.state?.value?.handoff==true) {
            delivered=true;handoff()
        }
    }
    fun resume() {resumed=true;check()}
    fun pause() {resumed=false}
    fun close() {ui.cancel()}
    companion object {
        fun toReader(activity:Activity) {
            activity.startActivity(AlexandriaHosts.libraryIntent(activity)
                .putExtra(LibraryActivityRead.RETURN_TO_SETUP,true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            activity.finish()
        }
    }
}
