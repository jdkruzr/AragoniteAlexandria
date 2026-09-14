package com.aragonite.alexandria.app.notes

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Reusable, low-ink functional group. No services, disclosure state or input interception. */
internal class SettingsSection(context:Context,title:Int,key:String):LinearLayout(context) {
    val content=LinearLayout(context).apply {orientation=VERTICAL;tag="$key:content"}
    init {
        orientation=VERTICAL;tag=key
        background=LibrarySurfaceStyle.surface(context)
        val inset=resources.getDimensionPixelSize(R.dimen.library_surface_inset)
        setPadding(inset,inset,inset,inset)
        layoutParams=LayoutParams(-1,-2).apply {
            bottomMargin=resources.getDimensionPixelSize(R.dimen.settings_section_gap)
        }
        addView(TextView(context).apply {
            setText(title);EinkUiStyle.text(this,R.dimen.eink_ui_title_text,medium=true)
            isAccessibilityHeading=true
        },LayoutParams(-1,-2))
        addView(View(context).apply {setBackgroundColor(Color.BLACK);importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO},
            LayoutParams(-1,EinkUiStyle.borderPixels(context)).apply {topMargin=inset/2;bottomMargin=inset})
        addView(content,LayoutParams(-1,-2))
    }
}
