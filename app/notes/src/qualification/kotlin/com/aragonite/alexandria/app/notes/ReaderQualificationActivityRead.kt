package com.aragonite.alexandria.app.notes

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.Job

/** The production Library host driven by the isolated harness: explicit test owners or the setup owner. */
class ReaderQualificationActivityRead:LibraryActivityRead() {
    override fun onCreate(state:Bundle?) {
        check(packageName=="com.aragonite.alexandria.qualification")
        QualificationHarness.install()
        super.onCreate(state)
    }
    companion object {const val RETURN_TO_SETUP=LibraryActivityRead.RETURN_TO_SETUP;const val RESTORED_LIBRARY=LibraryActivityRead.RESTORED_LIBRARY}
}

internal object ReaderHostQualificationSession {
    @Volatile var sharedLibrary=false
    @Volatile var writer=false
    @Volatile var refreshes:Int=0
    @Volatile var libraryRefreshes:Int=0
    @Volatile var store:NotebookStore?=null
    @Volatile var view:ReaderHostView?=null
    var rendered:String?
        get()=ReaderHostSession.rendered
        set(value) {ReaderHostSession.rendered=value}
    var cleanup:Job?
        get()=ReaderHostSession.cleanup
        set(value) {ReaderHostSession.cleanup=value}
}

/** Routes the production hosts to the harness Activities, owners and counters. */
internal object QualificationHarness:HostHarness {
    override val library get()=ReaderQualificationActivityRead::class.java
    override val notebook get()=WriterQualificationActivityNote::class.java
    override val settings get()=SettingsQualificationActivity::class.java
    override val injectedStore get()=ReaderHostQualificationSession.store
    override val sharedLibrary get()=ReaderHostQualificationSession.sharedLibrary
    override val writer get()=ReaderHostQualificationSession.writer
    override fun uiRefreshed() {ReaderHostQualificationSession.refreshes++}
    override fun libraryRefreshed() {ReaderHostQualificationSession.libraryRefreshes++}
    override fun readerView(view:ReaderHostView?) {ReaderHostQualificationSession.view=view}
    override fun readerViewGone(view:ReaderHostView?) {if(ReaderHostQualificationSession.view===view) ReaderHostQualificationSession.view=null}
    override fun libraryUnavailable(activity:Activity):Boolean {
        activity.startActivity(Intent(activity,SetupQualificationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        return true
    }
    fun install() {AlexandriaHosts.harness=this}
}
