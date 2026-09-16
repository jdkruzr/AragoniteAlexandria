package com.aragonite.alexandria.app.notes

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*
import kotlinx.coroutines.*

/** Small common shell for explicit-action settings. Disk/network work never runs on Main. */
internal open class SettingsForm(context:Context,private val ready:()->Unit):LinearLayout(context) {
    protected val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    protected val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    val status=TextView(context).apply {tag="settingsFormStatus";EinkUiStyle.text(this,R.dimen.eink_ui_body_text)}
    val fields=LinearLayout(context).apply {orientation=VERTICAL}
    var busy=false;private set
    var loaded=false;private set
    private var closed=false
    init {orientation=VERTICAL;addView(status);addView(fields);status.setText(R.string.settings_loading)}
    fun label(id:Int,parent:LinearLayout=fields)=TextView(context).apply {
        setText(id);EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setPadding(0,gap,0,gap/2)
    }.also {parent.addView(it)}
    fun input(id:Int,key:String,value:String="",secret:Boolean=false,numeric:Boolean=false,parent:LinearLayout=fields):EditText {
        label(id,parent)
        return EditText(context).apply {
            tag=key;setText(value);LibrarySurfaceStyle.input(this);setSingleLine(true)
            inputType=when {secret->InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                numeric->InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                else->InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS}
            // Credentials must never enter saved instance state or Autofill snapshots.
            if(secret) {isSaveEnabled=false;importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS}
        }.also {parent.addView(it,LayoutParams(-1,-2))}
    }
    fun action(id:Int,key:String,parent:LinearLayout=fields,block:()->Unit)=Button(context).apply {
        setText(id);tag=key;LibrarySurfaceStyle.action(this);setOnClickListener {if(!busy) block()}
    }.also {parent.addView(it,LayoutParams(-1,-2).apply {topMargin=gap/2})}
    fun check(id:Int,key:String,value:Boolean,parent:LinearLayout=fields)=CheckBox(context).apply {
        setText(id);tag=key;isChecked=value;EinkUiStyle.text(this,R.dimen.eink_ui_body_text)
        buttonTintList=android.content.res.ColorStateList.valueOf(android.graphics.Color.BLACK)
    }.also {parent.addView(it)}
    fun group(id:Int,key:String)=SettingsSection(context,id,key).also {fields.addView(it)}.content
    fun <T> work(operation:suspend ()->T,success:(T)->Unit={}) {
        if(busy || closed)return
        val initial=!loaded
        busy=true;enable(fields,false);status.visibility=View.VISIBLE;status.setText(R.string.settings_working)
        scope.launch {
            try {val result=operation();if(!closed) {loaded=true;status.setText(R.string.settings_action_done);if(initial)status.visibility=View.GONE;success(result)}}
            catch(e:CancellationException) {throw e}
            catch(_:Exception) {if(!closed) status.setText(R.string.settings_action_failed)}
            finally {busy=false;if(!closed) {enable(fields,true);ready()}}
        }
    }
    private fun enable(v:View,enabled:Boolean) {v.isEnabled=enabled;if(v is ViewGroup) for(i in 0 until v.childCount)enable(v.getChildAt(i),enabled)}
    open fun close() {closed=true;scope.cancel()}
}
