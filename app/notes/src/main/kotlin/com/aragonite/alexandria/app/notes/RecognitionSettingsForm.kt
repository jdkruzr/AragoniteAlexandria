package com.aragonite.alexandria.app.notes

import android.content.Context
import android.app.AlertDialog
import android.widget.*
import com.aragonite.alexandria.app.notes.recognize.RecognitionModelManager
import kotlinx.coroutines.*

internal class RecognitionSettingsForm(context:Context,store:NotebookStore,books:ReaderLibraryAccess,ready:()->Unit):SettingsForm(context,ready) {
    private val preferences=HandwritingPreferences.shared(context)
    private val jobs=store.recognitionJobs(context)
    private val endpoint=store.endpointJobs(context)
    private var dialog:AlertDialog?=null
    init {
        val useEndpoint=check(R.string.recognition_use_endpoint,"recognitionEndpoint",false)
        label(R.string.recognition_endpoint_disclosure)
        scope.launch {useEndpoint.isChecked=preferences.usesEndpoint()}
        action(R.string.settings_save,"recognitionProviderSave") {val enabled=useEndpoint.isChecked;work({
            check(!enabled || endpoint.isConfigured()) {"Configure the endpoint first"}
            preferences.saveEndpoint(enabled)
        }) {jobs.cancel();jobs.start();books.resumeRecognition();books.retryRecognition();endpoint.changed()}}
        val queue=RecognitionQueueSection(this,endpoint,scope)
        val rows=LinearLayout(context).apply {orientation=VERTICAL}
        fun refresh() {
            if(runCatching {RecognitionModelManager(context).requireAvailable()}.isFailure) {
                status.visibility=android.view.View.VISIBLE
                status.setText(R.string.recognition_permissions_unavailable)
                return
            }
            work({withContext(Dispatchers.IO) {RecognitionModelManager(context).installedLanguages()} to preferences.current()}) {(installed,current) ->
            rows.removeAllViews()
            for(language in HandwritingPreferences.languages) {
                val row=LinearLayout(context).apply {orientation=VERTICAL}
                rows.addView(row)
                row.addView(TextView(context).apply {text=context.getString(if(language in installed) R.string.settings_model_installed else R.string.settings_model_missing,ReaderRecognitionText.language(context,language));EinkUiStyle.text(this,R.dimen.eink_ui_body_text)})
                if(language !in installed) action(R.string.settings_download_model,"modelDownload:$language",row) {work({withContext(Dispatchers.IO) {RecognitionModelManager(context).download(language).getOrThrow()}}) {books.retryRecognition();jobs.start();scope.launch {yield();refresh()}}}
                else if(language.substringBefore('-')!=current.substringBefore('-')) action(R.string.settings_remove_model,"modelRemove:$language",row) {work({
                    check(language.substringBefore('-')!=preferences.current().substringBefore('-'))
                    withContext(Dispatchers.IO) {RecognitionModelManager(context).delete(language).getOrThrow()}
                }) {scope.launch {yield();refresh()}}}
            }
        }}
        label(R.string.settings_recognition_scope)
        action(R.string.settings_recognize_missing,"recognizeMissing") {jobs.start();books.resumeRecognition();books.retryRecognition()}
        action(R.string.settings_recognize_again,"recognizeAgain") {
            dialog=AlertDialog.Builder(context).setTitle(R.string.settings_recognize_again).setMessage(R.string.settings_recognize_warning)
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok) {_,_->jobs.start(true);books.resumeRecognition();books.replaceRecognitions()}.show()
        }
        action(R.string.settings_cancel_job,"recognizeCancel") {jobs.cancel();books.cancelRequestedRecognition()}
        val progress=TextView(context).apply {tag="recognitionJobs";EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}.also {fields.addView(it)}
        scope.launch {jobs.state.collect {progress.text=context.getString(if(it.running) R.string.settings_recognition_running else R.string.settings_recognition_finished,it.completed,it.failed)}}
        label(R.string.settings_installed_languages);fields.addView(rows)
        action(R.string.settings_refresh_models,"modelsRefresh") {refresh()}
        refresh()
        scope.launch {while(busy)delay(50);queue.refresh()}
    }
    override fun close() {dialog?.dismiss();super.close()}
}
