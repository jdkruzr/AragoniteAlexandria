package com.aragonite.alexandria.app.notes

import android.content.Context
import android.widget.*
import com.aragonite.alexandria.core.reader.VersionedJson
import com.aragonite.alexandria.core.ink.PenVariant
import kotlinx.serialization.json.*

internal object ReadingDefaults {
    val ranges=linkedMapOf("fontSize" to (12.0..64.0),"lineHeight" to (1.0..3.0),"letterSpacing" to (0.0..5.0),
        "wordSpacing" to (0.0..12.0),"paragraphSpacing" to (0.0..3.0),"annotationLines" to (1.0..20.0))
    val defaults=mapOf("fontSize" to 22.0,"lineHeight" to 1.5,"letterSpacing" to 0.0,"wordSpacing" to 0.0,"paragraphSpacing" to 1.0,"annotationLines" to 3.0)
    fun validate(values:Map<String,String>):Map<String,Double> = ranges.mapValues {(key,range)->
        val value=values.getValue(key).toDouble();require(value.isFinite() && value in range);value
    }
}

internal class ReadingSettingsForm(context:Context,private val store:NotebookStore,private val books:ReaderLibraryAccess,ready:()->Unit):SettingsForm(context,ready) {
    init {work({books.preferences(null) to store.syncSettings()}) {(preferences,settings) ->
        val original=preferences?.let {Json.parseToJsonElement(it.raw).jsonObject} ?: JsonObject(emptyMap())
        label(R.string.settings_reading_help)
        val titles=mapOf("fontSize" to R.string.settings_reader_font_size,"lineHeight" to R.string.settings_reader_line_height,
            "letterSpacing" to R.string.settings_reader_letter_spacing,"wordSpacing" to R.string.settings_reader_word_spacing,
            "paragraphSpacing" to R.string.settings_reader_paragraph_spacing,"annotationLines" to R.string.settings_reader_annotation_lines)
        val typography=group(R.string.settings_plan_reading_title,"readingDefaults")
        val inputs=ReadingDefaults.ranges.keys.associateWith {key -> input(titles.getValue(key),"reading:$key",
            original[key]?.jsonPrimitive?.contentOrNull ?: ReadingDefaults.defaults.getValue(key).toString(),numeric=true,parent=typography)}
        label(R.string.settings_reader_font,typography)
        val families=listOf("serif","sans-serif","monospace")
        val font=Spinner(context).apply {
            tag="readingFont";adapter=ArrayAdapter(context,android.R.layout.simple_spinner_dropdown_item,
                listOf(context.getString(R.string.settings_font_serif),context.getString(R.string.settings_font_sans),context.getString(R.string.settings_font_mono)))
            setSelection(families.indexOf(original["fontFamily"]?.jsonPrimitive?.contentOrNull).coerceAtLeast(0))
        }.also {typography.addView(it)}
        // Only panels whose firmware distinguishes partial and full refreshes (iReader) honor it.
        val fullRefresh=if(com.aragonite.alexandria.core.ink.IReaderInkBackend().isAvailable())
            input(R.string.settings_full_refresh_every,"fullRefreshEvery",settings.fullRefreshEvery.toString(),numeric=true,parent=typography) else null
        val annotations=group(R.string.settings_plan_annotations_title,"annotationDefaults")
        label(R.string.settings_reader_pen,annotations)
        val pens=PenVariant.entries
        val pen=Spinner(context).apply {tag="annotationPen";adapter=ArrayAdapter(context,android.R.layout.simple_spinner_dropdown_item,pens.map {it.displayName})
            setSelection(pens.indexOfFirst {it.name==settings.writerPenVariant}.coerceAtLeast(0))}.also {annotations.addView(it)}
        val width=input(R.string.settings_reader_pen_width,"annotationWidth",(settings.penWidthValues[settings.writerPenVariant] ?: 35).toString(),numeric=true,parent=annotations)
        val darker=check(R.string.settings_darker_highlights,"highlightContrast",original["darkHighlights"]?.jsonPrimitive?.booleanOrNull==true,annotations)
        action(R.string.settings_apply_reading,"readingApply") {
            val raw=inputs.mapValues {it.value.text.toString()};val family=families[font.selectedItemPosition]
            val variant=pens[pen.selectedItemPosition];val thickness=width.text.toString();val dark=darker.isChecked
            val fullEvery=fullRefresh?.text?.toString()
            work({
                val values=ReadingDefaults.validate(raw);val thicknessValue=thickness.toInt();require(thicknessValue in 7..250)
                val fullEveryValue=fullEvery?.toInt()?.also {require(it in 0..20)}
                val json=JsonObject(original.toMutableMap().apply {
                    put("version",JsonPrimitive(1));values.forEach {(k,v)->put(k,JsonPrimitive(v))};put("fontFamily",JsonPrimitive(family));put("darkHighlights",JsonPrimitive(dark))
                })
                books.applyPreferences(null,VersionedJson(json.toString()))
                store.changeSettings {it.copy(writerPenVariant=variant.name,penWidthValues=it.penWidthValues+(variant.name to thicknessValue),
                    fullRefreshEvery=fullEveryValue ?: it.fullRefreshEvery)}
                books.editorTools=books.editorTools.copy(pen=variant.name,width=thicknessValue,erasing=false);books.editorWidths[variant.name]=thicknessValue
            })
        }
    }}
}
