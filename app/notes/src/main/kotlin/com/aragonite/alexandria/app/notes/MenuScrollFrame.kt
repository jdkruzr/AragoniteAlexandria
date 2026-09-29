package com.aragonite.alexandria.app.notes

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.ScrollView

/** Stationary, high-contrast scroll affordances shared by menu viewports. */
internal class MenuScrollFrame(private val viewport: View) : FrameLayout(viewport.context) {
    private val strip = resources.getDimensionPixelSize(R.dimen.menu_scroll_strip_height)
    private val up = arrow(-1)
    private val down = arrow(1)
    private val scrollListener = android.view.ViewTreeObserver.OnScrollChangedListener { updateArrows() }
    init {
        addView(viewport, LayoutParams(-1, -1))
        addView(up, LayoutParams(-1, strip, Gravity.TOP))
        addView(down, LayoutParams(-1, strip, Gravity.BOTTOM))
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnScrollChangedListener(scrollListener)
    }
    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnScrollChangedListener(scrollListener)
        super.onDetachedFromWindow()
    }
    private fun arrow(direction: Int) = Button(context).apply {
        tag = if (direction < 0) "menuScrollUp" else "menuScrollDown"
        text = if (direction < 0) "▲" else "▼"
        contentDescription = context.getString(if (direction < 0) R.string.reader_menu_scroll_up else R.string.reader_menu_scroll_down)
        setTextColor(Color.BLACK); setBackgroundColor(Color.WHITE)
        stateListAnimator = null; gravity = Gravity.CENTER; includeFontPadding = false
        textSize = 16f; minHeight = 0; minimumHeight = 0; setPadding(0, 0, 0, 0)
        visibility = INVISIBLE
        setOnClickListener {
            val step = (viewport.height * .6f).toInt().coerceAtLeast(1) * direction
            when (viewport) {
                is ScrollView -> viewport.scrollBy(0, step)
                is ListView -> viewport.scrollListBy(step)
            }
            updateArrows()
        }
    }
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // Check the full viewport first: the strips must not manufacture overflow.
        val overflow = viewport.canScrollVertically(-1) || viewport.canScrollVertically(1)
        if (overflow && height > strip * 3) {
            viewport.layout(0, strip, width, height - strip)
        }
        updateArrows()
    }
    private fun updateArrows() {
        up.visibility = if (viewport.canScrollVertically(-1)) VISIBLE else INVISIBLE
        down.visibility = if (viewport.canScrollVertically(1)) VISIBLE else INVISIBLE
    }
}
