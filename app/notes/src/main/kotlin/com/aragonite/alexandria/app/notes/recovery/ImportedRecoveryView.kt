package com.aragonite.alexandria.app.notes.recovery

import android.content.Context
import android.widget.*
import com.aragonite.alexandria.app.notes.*
import com.aragonite.alexandria.core.reader.LibraryRecoveryPolicy.Reason
import java.text.DateFormat
import java.util.Date

/** Explicit review → prepare → select. No file work in the View, no modal over ink. */
internal class ImportedRecoveryView(context:Context,private val host:QualificationSetupController):LinearLayout(context) {
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private fun label(id:Int)=TextView(context).apply {setText(id);EinkUiStyle.text(this,R.dimen.eink_ui_body_text);setPadding(0,gap,0,gap)}
    private fun action(id:Int,key:String,block:()->Unit)=Button(context).apply {
        setText(id);tag=key;LibrarySurfaceStyle.action(this);setOnClickListener {block()}
    }
    private val refresh=action(R.string.import_activation_refresh,"recoveryCopiesRefresh",host::refreshCopies)
    private val status=label(R.string.setup_checking).apply {tag="importActivationStatus"}
    private val list=LinearLayout(context).apply {orientation=VERTICAL}
    private val summary=label(R.string.import_activation_none).apply {tag="recoveryCopySummary"}
    private val consent=CheckBox(context).apply {setText(R.string.import_activation_consent);EinkUiStyle.text(this,R.dimen.eink_ui_body_text);tag="recoveryConsent"}
    private val prepare=action(R.string.import_activation_prepare,"recoveryCopyPrepare") {
        if(consent.isChecked) {consent.isChecked=false;host.prepareChosenCopy()}
    }
    private val resume=action(R.string.setup_resume,"recoveryCopyResume") {host.prepare(Reason.HISTORICAL_RESTORE)}
    private val select=action(R.string.import_activation_select,"recoveryCopySelect",host::useFresh)
    private var renderedCopies:List<SharedLibraryBackups.Copy>?=null
    private var chosen:String?=null
    private var state=LibrarySetupState(SetupStatus.BUSY,"")
    private var imports=QualificationSetupController.Imports()
    init {
        orientation=VERTICAL;setPadding(gap,gap,gap,gap)
        val section=SettingsSection(context,R.string.import_activation_title,"importActivationSection")
        addView(section)
        section.content.apply {
            addView(label(R.string.import_activation_description));addView(status);addView(refresh);addView(list);addView(summary)
            addView(label(R.string.import_activation_warning));addView(consent);addView(prepare);addView(resume);addView(select)
        }
        consent.setOnCheckedChangeListener {_,_->update()}
    }
    fun render(next:LibrarySetupState,copies:QualificationSetupController.Imports) {
        state=next;imports=copies
        status.text=next.detail
        if(chosen!=copies.chosen) {chosen=copies.chosen;consent.isChecked=false}
        if(renderedCopies!=copies.copies) {
            renderedCopies=copies.copies;list.removeAllViews()
            for(copy in copies.copies) list.addView(action(R.string.import_activation_choose,"recoveryCopy:${copy.name}") {host.chooseCopy(copy.name)}.apply {
                text=context.getString(R.string.import_activation_copy,DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(copy.modified)),copy.bytes/1024,copy.name.substring(9,17))
            },LayoutParams(-1,-2).apply {topMargin=gap})
        }
        summary.text=copies.inspection?.let {context.getString(R.string.library_backup_summary,it.strokes,it.pending,it.books.count {b->b.complete},it.books.size)}
            ?:context.getString(R.string.import_activation_none)
        update()
    }
    private fun update() {
        val canChoose=!imports.pending && state.status in setOf(SetupStatus.EMPTY,SetupStatus.LOCAL_ONLY,SetupStatus.SELECTED)
        refresh.isEnabled=!state.busy
        for(i in 0 until list.childCount) (list.getChildAt(i) as Button).apply {
            isEnabled=canChoose;isSelected=tag=="recoveryCopy:$chosen"
            LibrarySurfaceStyle.action(this,primary=isSelected)
        }
        consent.isEnabled=canChoose && chosen!=null
        prepare.isEnabled=consent.isEnabled && consent.isChecked
        resume.isEnabled=imports.pending && state.canResume
        select.isEnabled=imports.pending && state.canSwitch
    }
}
