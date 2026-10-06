package com.aragonite.alexandria.core.reader

import kotlinx.serialization.json.*

// pattern: Functional Core
/**
 * Reading-order keys for annotations, shared by the in-book Annotations browser and the library
 * search index. Current, non-cancelled anchor adjustments take precedence over creation order.
 */
object ReaderReadingOrder {
    /** Correlated SQL expression for the annotation aliased `a`: its latest effective anchor JSON. */
    const val LATEST_ANCHOR_SQL = """COALESCE((SELECT v.value_json FROM reader_annotation_value v
                    JOIN reader_edit_session e ON e.id=v.session_id
                    JOIN rhizome_row_meta m ON m.tbl='reader_annotation_value' AND m.pk=v.id
                    JOIN rhizome_row_meta em ON em.tbl='reader_edit_session' AND em.pk=e.id
                    WHERE e.annotation_id=a.id AND v.property='anchor' AND e.state<>'cancelled'
                    AND (e.kind='import' OR (e.owner_site=m.site_id AND e.owner_site=em.site_id))
                    ORDER BY m.op_ts DESC,m.op_seq DESC,m.site_id DESC LIMIT 1),a.initial_anchor_json)"""

    /** Sortable `section:start:end:id` (text) or `section:y:x:id` (fixed page) key; the id resolves
     * equal positions. Unreadable anchors sort last within their section. */
    fun cursor(id:String,anchorJson:String):String {
        val anchor=runCatching {Json.parseToJsonElement(anchorJson).jsonObject}.getOrNull()
        fun part(name:String)= ((anchor?.get(name) as? JsonPrimitive)?.intOrNull?.takeIf {it>=0} ?: Int.MAX_VALUE).toString().padStart(10,'0')
        val target=anchor?.get("target") as? JsonObject
        fun coordinate(name:String)=((target?.get(name) as? JsonPrimitive)?.intOrNull?.takeIf {it>=0} ?: 0).toString().padStart(10,'0')
        val page=(target?.get("type") as? JsonPrimitive)?.content=="page"
        return "${part("section")}:${if(page)coordinate("y") else part("start")}:${if(page)coordinate("x") else part("end")}:$id"
    }
}
