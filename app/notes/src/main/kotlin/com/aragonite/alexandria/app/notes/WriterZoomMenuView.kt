package com.aragonite.alexandria.app.notes

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat

/** Compact native sibling of the Penu; viewport state remains owned by the writer. */
internal class WriterZoomMenuView(
    context:Context,
    private val zoom:()->Float,
    private val auto:()->Boolean,
    private val locked:()->Boolean,
    zoomOut:()->Unit,
    zoomIn:()->Unit,
    fit:()->Unit,
    autoFit:()->Unit,
    toggleLock:()->Unit,
    close:()->Unit,
):LinearLayout(context) {
    private val gap=resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private val percent=TextView(context).apply {
        tag="writerZoomPercent";gravity=Gravity.CENTER
        EinkUiStyle.text(this,R.dimen.eink_ui_label_text,true)
    }
    private val out=action("−","writerZoomOut",zoomOut).apply {contentDescription=context.getString(R.string.writer_zoom_out)}
    private val into=action("+","writerZoomIn",zoomIn).apply {contentDescription=context.getString(R.string.writer_zoom_in)}
    private val automatic=action(context.getString(R.string.writer_auto),"writerZoomAuto",autoFit)
    private val lock=action("","writerPanLock",toggleLock)

    private fun action(label:String,key:String,run:()->Unit)=Button(context).apply {
        text=label;tag=key;LibrarySurfaceStyle.action(this,compact=true)
        setOnClickListener {run();sync()}
    }

    init {
        orientation=VERTICAL;tag="writerZoomMenu";setPadding(gap,gap,gap,gap)
        val header=LinearLayout(context).apply {gravity=Gravity.CENTER_VERTICAL}
        header.addView(TextView(context).apply {
            setText(R.string.writer_viewport);EinkUiStyle.text(this,R.dimen.eink_ui_label_text,true)
            isAccessibilityHeading=true
        },LayoutParams(0,-2,1f))
        header.addView(action("×","writerZoomClose",close).apply {contentDescription=context.getString(R.string.writer_zoom_close)})
        addView(header,LayoutParams(-1,-2).apply {bottomMargin=gap})
        val step=LinearLayout(context).apply {gravity=Gravity.CENTER_VERTICAL}
        step.addView(out,LayoutParams(0,-2,1f))
        step.addView(percent,LayoutParams(0,-2,2f))
        step.addView(into,LayoutParams(0,-2,1f))
        addView(step,LayoutParams(-1,-2).apply {bottomMargin=gap})
        val modes=LinearLayout(context)
        modes.addView(action(context.getString(R.string.writer_fit),"writerZoomFit",fit),LayoutParams(0,-2,1f).apply {marginEnd=gap/2})
        modes.addView(automatic,LayoutParams(0,-2,1f).apply {marginStart=gap/2})
        addView(modes)
        addView(View(context).apply {setBackgroundColor(Color.BLACK)},LayoutParams(-1,EinkUiStyle.borderPixels(context)).apply {topMargin=gap;bottomMargin=gap})
        addView(lock,LayoutParams(-1,-2))
        sync()
    }

    private fun sync() {
        val value=zoom()
        percent.text=NumberFormat.getPercentInstance(resources.configuration.locales[0]).format(value)
        percent.contentDescription=context.getString(R.string.writer_zoom,percent.text)
        out.isEnabled=value>EditorZoomPolicy.MIN_ZOOM;into.isEnabled=value<EditorZoomPolicy.MAX_ZOOM
        out.alpha=if(out.isEnabled) 1f else .4f;into.alpha=if(into.isEnabled) 1f else .4f
        automatic.isSelected=auto();LibrarySurfaceStyle.action(automatic,primary=automatic.isSelected,compact=true)
        lock.isSelected=locked()
        lock.setText(if(lock.isSelected) R.string.writer_viewport_lock_on else R.string.writer_viewport_lock_off)
        LibrarySurfaceStyle.action(lock,primary=lock.isSelected,compact=true)
    }
}
