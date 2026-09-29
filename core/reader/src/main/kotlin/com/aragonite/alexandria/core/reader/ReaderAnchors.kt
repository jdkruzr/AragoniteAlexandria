package com.aragonite.alexandria.core.reader

import kotlinx.serialization.json.*

/** Version 1 is an inline text range. Version 2 adds floating sticky placement.
 * Page coordinates are millionths of the unrotated PDF crop box, not display pixels.
 * The book's content-addressed identity makes the zero-based page index stable. */
object ReaderAnchors {
    const val PAGE_UNITS=1_000_000L
    fun sticky(j:JsonObject)=j["version"]?.jsonPrimitive?.intOrNull==2 &&
        j["presentation"]?.jsonPrimitive?.contentOrNull=="sticky"
    fun supported(j:JsonObject)=j["version"]?.jsonPrimitive?.intOrNull==1 || sticky(j)
    fun sticky(value:VersionedJson)=sticky(Json.parseToJsonElement(value.raw).jsonObject)
    internal fun validateSticky(j:JsonObject) {
        fun integer(o:JsonObject,key:String):Long {
            val p=o.getValue(key).jsonPrimitive;require(!p.isString);return p.long
        }
        require(integer(j,"section") in 0..Int.MAX_VALUE.toLong())
        require(integer(j,"start")>=0 && integer(j,"end")>=integer(j,"start"))
        for(key in listOf("quote","prefix","suffix")) require(j.getValue(key).jsonPrimitive.isString)
        val target=j.getValue("target").jsonObject
        when(target.getValue("type").jsonPrimitive.content) {
            "text" -> require(integer(j,"end")>integer(j,"start") && j.getValue("quote").jsonPrimitive.content.isNotEmpty())
            "image" -> require(integer(target,"index") in 0..Int.MAX_VALUE.toLong())
            "section" -> Unit
            "page" -> require(integer(target,"x") in 0..PAGE_UNITS && integer(target,"y") in 0..PAGE_UNITS)
            else -> error("Unsupported sticky target")
        }
    }
}
