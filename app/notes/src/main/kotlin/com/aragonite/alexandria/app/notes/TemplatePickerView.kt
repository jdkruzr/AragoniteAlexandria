package com.aragonite.alexandria.app.notes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.widget.*
import com.aragonite.alexandria.core.format.PageTemplate
import com.aragonite.alexandria.core.ink.PageTransform
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Draft-only chooser shared by page editing and new-notebook defaults. No persistence here. */
internal class TemplatePickerView(
    context: Context,
    template: PageTemplate,
    pitchMm: Int,
    private val source: PagePreviewSource? = null,
    private val tagPrefix: String = "page",
    private val changed: (PageTemplate, Int) -> Unit,
) : LinearLayout(context) {
    var template = template; private set
    var pitchMm = pitchMm; private set
    private val initialPitchMm = pitchMm
    private val gap = resources.getDimensionPixelSize(R.dimen.library_surface_gap)
    private val choices = LinearLayout(context).apply { orientation = VERTICAL }
    private val preview = ImageView(context).apply {
        tag = "templatePreview"
        adjustViewBounds = true
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.template_preview)
        maxHeight = (240 * resources.displayMetrics.density).toInt()
    }
    private val executor = Executors.newSingleThreadExecutor()
    private var work: Future<*>? = null
    private var generation = 0
    private var closed = false
    private val failure = TextView(context).apply {
        setText(R.string.template_preview_failed)
        EinkUiStyle.text(this, R.dimen.eink_ui_body_text)
        visibility = GONE
    }

    init {
        orientation = VERTICAL
        addView(choices)
        addView(TextView(context).apply {
            setText(if (source == null) R.string.template_preview_defaults else R.string.template_preview_page)
            EinkUiStyle.text(this, R.dimen.eink_ui_body_text)
            setPadding(0, gap, 0, gap)
        })
        addView(preview, LayoutParams(-1, -2))
        addView(failure)
        renderChoices()
        renderPreview()
    }

    fun select(template: PageTemplate, pitchMm: Int) {
        this.template = template; this.pitchMm = pitchMm
        renderChoices(); renderPreview(); changed(template, pitchMm)
    }

    private fun renderChoices() {
        choices.removeAllViews()
        fun strip(values: List<Pair<String, Pair<Boolean, () -> Unit>>>, tags: List<String>) {
            val row = LinearLayout(context)
            values.forEachIndexed { i, (label, state) ->
                row.addView(Button(context).apply {
                    text = label; tag = tags[i]; isSelected = state.first
                    LibrarySurfaceStyle.action(this, primary = state.first, compact = true)
                    setOnClickListener { state.second() }
                }, LayoutParams(-2, -2).apply { marginEnd = gap / 2 })
            }
            choices.addView(HorizontalScrollView(context).apply { addView(row) }, LayoutParams(-1, -2))
        }
        val labels = listOf(R.string.settings_blank, R.string.settings_dot, R.string.settings_ruled, R.string.settings_grid)
        strip(PageTemplate.entries.mapIndexed { i, type ->
            context.getString(labels[i]) to ((template == type) to { select(type, pitchMm) })
        }, PageTemplate.entries.map { "${tagPrefix}Template:$it" })
        if (template != PageTemplate.BLANK) {
            choices.addView(TextView(context).apply {
                setText(R.string.settings_pitch); EinkUiStyle.text(this, R.dimen.eink_ui_label_text, true)
                setPadding(0, gap, 0, gap / 2)
            })
            val pitches = (SettingsFormLogic.pitchPresetsMm + pitchMm + initialPitchMm).distinct().sorted()
            strip(pitches.map { mm -> context.getString(R.string.settings_pitch_mm, mm) to
                ((pitchMm == mm) to { select(template, mm) }) }, pitches.map { "${tagPrefix}Pitch:$it" })
        }
    }

    private fun renderPreview() {
        if (closed) return
        failure.visibility = GONE
        val ticket = ++generation
        work?.cancel(false)
        val input = (source ?: PagePreviewSource("", emptyList(), emptyList(), template, pitchMm,
            PageTransform.VIRTUAL_SHORT_AXIS, PageTransform.VIRTUAL_LONG_AXIS, 0))
            .copy(template = template, pitchMm = pitchMm)
        work = executor.submit {
            val ratio = input.pageWidth.toDouble() / input.pageHeight.coerceAtLeast(1)
            val width = if (ratio >= 1) 640 else (640 * ratio).toInt().coerceAtLeast(1)
            val height = if (ratio >= 1) (640 / ratio).toInt().coerceAtLeast(1) else 640
            val result = runCatching { PagePreviewRenderer.render(input, width, height).also { bitmap ->
                Canvas(bitmap).drawRect(1f, 1f, width - 1f, height - 1f, Paint().apply {
                    color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f
                })
            } }
            post {
                if (closed || generation != ticket) result.getOrNull()?.recycle()
                else result.fold(onSuccess = { preview.setImageBitmap(it) }, onFailure = {
                    preview.setImageDrawable(null)
                    failure.visibility = VISIBLE
                })
            }
        }
    }

    fun close() { closed = true; generation++; work?.cancel(false); executor.shutdown() }
    override fun onDetachedFromWindow() { close(); super.onDetachedFromWindow() }
}
