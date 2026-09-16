package com.aragonite.alexandria.app.notes

import android.content.Context
import android.app.AlertDialog
import android.widget.*
import com.aragonite.alexandria.app.notes.caldav.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

internal class CalendarSettingsForm(context:Context,private val store:NotebookStore,ready:()->Unit):SettingsForm(context,ready) {
    private val credentials=SecureCredentialsStore(EncryptedPrefsCredentialsBackend(context.applicationContext))
    private val jobs=store.calendarJobs(context)
    private var dialog:AlertDialog?=null
    init {work({withContext(Dispatchers.IO) {credentials.caldavCreds()}}) {saved ->
        val connection=group(R.string.settings_plan_calendar_title,"calendarConnection")
        label(R.string.settings_calendar_help,connection)
        val url=input(R.string.settings_collection_url,"calendarUrl",saved?.collectionUrl.orEmpty(),parent=connection)
        val username=input(R.string.settings_username,"calendarUser",saved?.username.orEmpty(),parent=connection)
        val password=input(R.string.settings_password,"calendarPassword",saved?.password.orEmpty(),secret=true,parent=connection)
        fun draft():CalDavCredentials {
            val value=CalDavCredentials(url.text.toString().trim(),username.text.toString().trim(),password.text.toString())
            val parsed=value.collectionUrl.toHttpUrl()
            require(parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.query==null && parsed.fragment==null)
            require(value.username.isNotBlank() && value.password.isNotBlank());return value
        }
        action(R.string.settings_save_credentials,"calendarSave",connection) {work({
            val value=withContext(Dispatchers.Main) {draft()}
            // Never silently reroute pending jobs to a different collection/account.
            val previous=withContext(Dispatchers.IO) {credentials.caldavCreds()}
            require(previous==null || (previous.collectionUrl==value.collectionUrl && previous.username==value.username) || store.calendarQueue().isEmpty())
            withContext(Dispatchers.IO) {credentials.setCaldavCreds(value);check(credentials.caldavCreds()==value)}
        }) {jobs.drainNow()}}
        action(R.string.settings_test_connection,"calendarTest",connection) {work({val value=withContext(Dispatchers.Main) {draft()};testCalendar(value)})}
        action(R.string.settings_calendar_disconnect,"calendarDisconnect",connection) {work({withContext(Dispatchers.IO) {credentials.setCaldavCreds(null);check(credentials.caldavCreds()==null)}})}
        val queue=group(R.string.settings_plan_queue_title,"calendarQueue")
        label(R.string.settings_jobs_help,queue)
        val rows=LinearLayout(context).apply {orientation=VERTICAL}.also {queue.addView(it)}
        fun render(entries:List<com.aragonite.alexandria.core.format.CalDavOutboxEntry>,shown:Int=50) {
            rows.removeAllViews()
            if(entries.isEmpty())label(R.string.settings_jobs_empty,rows)
            entries.take(shown).forEach {entry ->
                rows.addView(TextView(context).apply {
                    text=context.getString(R.string.settings_job_summary,entry.summary,entry.status.name,entry.attempts)
                    EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
                })
                action(R.string.settings_retry,"calendarRetry:${entry.id}",rows) {work({store.retryCalendarJob(entry.id);store.calendarQueue()}) {render(it);jobs.drainNow()}}
                action(R.string.settings_cancel_job,"calendarCancel:${entry.id}",rows) {
                    dialog=AlertDialog.Builder(context).setTitle(R.string.settings_cancel_job).setMessage(R.string.settings_cancel_job_warning)
                        .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok) {_,_->work({store.cancelCalendarJob(entry.id);store.calendarQueue()}) {render(it)}}.show()
                }
            }
            if(entries.size>shown) action(R.string.shared_library_more,"calendarMore",rows) {render(entries,shown+50)}
        }
        action(R.string.settings_refresh_jobs,"calendarRefresh",queue) {work({store.calendarQueue()}) {render(it)}}
        action(R.string.settings_drain_now,"calendarDrain",queue) {jobs.drainNow()}
        scope.launch {jobs.status.collect {if(!busy)work({store.calendarQueue()}) {render(it)}}}
        scope.launch {yield();work({store.calendarQueue()}) {render(it)}}
    }}
    override fun close() {dialog?.dismiss();super.close()}
}

/** No task creation in a connection test. The bounded Depth:0 response must actually be DAV. */
internal suspend fun testCalendar(value:CalDavCredentials)=withContext(Dispatchers.IO) {
    val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(20,TimeUnit.SECONDS).build()
    val request=Request.Builder().url(value.collectionUrl).header("Authorization",Credentials.basic(value.username,value.password))
        .header("Depth","0").method("PROPFIND","""<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>""".toRequestBody("application/xml".toMediaType())).build()
    http.newCall(request).execute().use {response ->
        check(response.code==207) {"Collection did not return DAV Multi-Status"}
        val bytes=checkNotNull(response.body).byteStream().use {com.aragonite.alexandria.app.notes.transcription.readBounded(it,131072)}
        check(bytes.size<=131072 && bytes.toString(Charsets.UTF_8).contains("DAV:")) {"Invalid DAV response"}
    }
}
