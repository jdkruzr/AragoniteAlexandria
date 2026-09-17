package com.aragonite.alexandria.app.notes

import android.content.*
import android.widget.*
import com.aragonite.alexandria.core.reader.*
import kotlinx.coroutines.*

/** Shared queue presentation, independent of whether Reader or Writer opened Settings. */
internal class RecognitionQueueSection(private val form:SettingsForm,private val jobs:EndpointRecognitionJobs,
    private val scope:CoroutineScope) {
    private val context=form.context
    private val group=form.group(R.string.recognition_jobs_title,"recognitionQueue")
    private val entries=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL}
    private var after=""
    init {
        form.label(R.string.recognition_jobs_help,group);group.addView(entries)
        form.action(R.string.settings_refresh_jobs,"recognitionRefresh",group) {refresh()}
        form.action(R.string.recognition_jobs_more,"recognitionMore",group) {if(after.isNotEmpty())refresh(false)}
    }
    fun refresh(reset:Boolean=true) {form.work({jobs.list(if(reset) "" else after)}) {list ->
        if(reset)entries.removeAllViews()
        if(list.isEmpty() && reset)form.label(R.string.recognition_jobs_empty,entries)
        for(job in list) {
            val kind=when(job.kind) {RecognitionTarget.PAGE->R.string.recognition_job_page;RecognitionTarget.ANNOTATION->R.string.recognition_job_annotation;RecognitionTarget.SELECTION->R.string.recognition_job_selection}
            val state=when(job.state) {
                RecognitionJobState.QUEUED->R.string.recognition_job_queued;RecognitionJobState.RUNNING->R.string.recognition_job_running
                RecognitionJobState.READY->R.string.recognition_job_ready;RecognitionJobState.COMPLETE->R.string.recognition_job_complete
                RecognitionJobState.BLOCKED->R.string.recognition_job_blocked;RecognitionJobState.CANCELLED->R.string.recognition_job_cancelled
            }
            val row=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL}.also {entries.addView(it)}
            TextView(context).apply {text=context.getString(R.string.recognition_job_row,context.getString(kind),context.getString(state),job.target.take(16));EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {row.addView(it)}
            job.result?.let {text ->
                TextView(context).apply {this.text=text.take(512);maxLines=4;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {row.addView(it)}
                form.action(R.string.recognition_copy_result,"recognitionCopy:${job.id}",row) {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.recognition_result),text))
                }
            }
            if(job.state in setOf(RecognitionJobState.QUEUED,RecognitionJobState.BLOCKED))
                form.action(R.string.settings_retry,"recognitionRetry:${job.id}",row) {form.work({jobs.retry(job.id)}) {scope.launch {yield();refresh()}}}
            if(job.state !in setOf(RecognitionJobState.COMPLETE,RecognitionJobState.CANCELLED))
                form.action(R.string.settings_cancel_job,"recognitionCancel:${job.id}",row) {form.work({jobs.cancel(job.id)}) {scope.launch {yield();refresh()}}}
        }
        after=list.lastOrNull()?.id.orEmpty()
    }}
}
