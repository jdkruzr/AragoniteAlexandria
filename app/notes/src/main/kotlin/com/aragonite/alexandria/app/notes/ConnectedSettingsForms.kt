package com.aragonite.alexandria.app.notes

import android.content.Context
import android.widget.*
import com.aragonite.alexandria.core.format.TranscriptionProvider
import com.aragonite.alexandria.app.notes.caldav.*
import com.aragonite.alexandria.app.notes.transcription.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal class StartupSettingsForm(context:Context,store:NotebookStore,ready:()->Unit):SettingsForm(context,ready) {
    init {work({store.syncSettings()}) {settings ->
        label(R.string.settings_start_description)
        var selected=settings.alexandriaStartView
        val choices=RadioGroup(context).also {fields.addView(it)}
        for((mode,title) in listOf("LIBRARY" to R.string.shared_library_title,"LAST_NOTEBOOK" to R.string.settings_last_notebook,"LAST_BOOK" to R.string.settings_start_book)) {
            choices.addView(RadioButton(context).apply {
                id=android.view.View.generateViewId();tag="startup:$mode";setText(title);isChecked=selected==mode
                buttonTintList=android.content.res.ColorStateList.valueOf(android.graphics.Color.BLACK)
                EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setOnCheckedChangeListener {_,checked->if(checked)selected=mode}
            })
        }
        action(R.string.settings_save,"startupSave") {val value=selected;work({store.changeSettings {it.copy(alexandriaStartView=value)}})}
    }}
}

internal class TranscriptionSettingsForm(context:Context,private val store:NotebookStore,ready:()->Unit):SettingsForm(context,ready) {
    private val credentials=SecureCredentialsStore(EncryptedPrefsCredentialsBackend(context.applicationContext))
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(45,TimeUnit.SECONDS).build()
    init {work({store.syncSettings() to withContext(Dispatchers.IO) {credentials.transcriptionApiKey()}}) {(settings,key) ->
        label(R.string.settings_transcription_scope)
        var provider=settings.transcriptionProvider
        val choices=RadioGroup(context).also {fields.addView(it)}
        for((kind,title) in listOf(TranscriptionProvider.OFF to R.string.settings_off_local_only,
            TranscriptionProvider.OPENAI_COMPATIBLE to R.string.settings_openai_compatible,
            TranscriptionProvider.ANTHROPIC_COMPATIBLE to R.string.settings_anthropic_compatible)) {
            choices.addView(RadioButton(context).apply {
                id=android.view.View.generateViewId();tag="transcription:$kind";setText(title);isChecked=provider==kind
                buttonTintList=android.content.res.ColorStateList.valueOf(android.graphics.Color.BLACK)
                EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setOnCheckedChangeListener {_,yes->if(yes)provider=kind}
            })
        }
        val url=input(R.string.settings_base_url,"transcriptionUrl",settings.transcriptionBaseUrl)
        val model=input(R.string.settings_vision_capable_model,"transcriptionModel",settings.transcriptionModel)
        val secret=input(R.string.settings_transcription_api_key,"transcriptionKey",key,secret=true)
        fun config()=TranscriptionConfig(provider,url.text.toString().trim(),model.text.toString().trim(),secret.text.toString())
        label(R.string.settings_models_hint)
        val modelRows=LinearLayout(context).apply {orientation=VERTICAL}
        action(R.string.settings_fetch_models,"transcriptionModels") {
            val draft=config()
            work({ModelCatalog(http).list(draft)}) {models ->
                modelRows.removeAllViews()
                if(models.isEmpty())status.setText(R.string.settings_models_failed)
                else modelRows.addView(Spinner(context).apply {
                    tag="transcriptionModelChoices"
                    adapter=ArrayAdapter(context,android.R.layout.simple_spinner_dropdown_item,listOf(context.getString(R.string.settings_fetch_models))+models)
                    onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent:AdapterView<*>?) {}
                        override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long) {if(position>0)model.setText(models[position-1])}
                    }
                })
            }
        }
        fields.addView(modelRows)
        action(R.string.settings_save,"transcriptionSave") {
            val value=config()
            work({
                require(value.provider==TranscriptionProvider.OFF || value.isComplete)
                withContext(Dispatchers.IO) {
                    credentials.setTranscriptionApiKey(value.apiKey)
                    check(credentials.transcriptionApiKey()==value.apiKey)
                }
                store.changeSettings {it.copy(transcriptionProvider=value.provider,transcriptionBaseUrl=value.baseUrl,transcriptionModel=value.model)}
            })
        }
        action(R.string.settings_test_endpoint,"transcriptionTest") {val draft=config();work({TranscriptionClient(http).test(draft).getOrThrow()})}
    }}
}
