package com.arflix.tv.youtube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException

private fun JsonObject.string(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
private fun JsonObject.flag(key: String): Boolean = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == true
private fun JsonObject.objects(key: String): List<JsonObject> = get(key)
    ?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { it.isJsonObject }?.asJsonObject }.orEmpty()

internal fun parseYoutubePlayback(json: String, expectedId: String): YoutubePlayback {
    val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrElse {
        throw IOException("Invalid Invidious video response")
    }
    if (root.string("videoId") != expectedId || root.has("error")) throw IOException("Video unavailable from Invidious")
    if (root.flag("liveNow") || root.flag("isUpcoming")) throw IOException("Live or upcoming video: use external playback")

    fun url(obj: JsonObject) = obj.string("url")?.let { directYoutubeMediaUrl(it) }
    fun size(obj: JsonObject): Long? = obj.get("clen")?.let {
        runCatching { it.asLong }.getOrNull()?.takeIf { bytes -> bytes > 0 }
    }
    fun height(obj: JsonObject): Int = obj.string("qualityLabel")?.let { Regex("^(\\d+)p").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: obj.string("resolution")?.let { Regex("^(\\d+)p").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: obj.string("size")?.substringAfter('x', "")?.toIntOrNull() ?: 0
    fun avc(obj: JsonObject): Boolean {
        val type = obj.string("type").orEmpty().lowercase()
        return type.substringBefore(';').trim() == "video/mp4" && ("avc1" in type || "avc3" in type)
    }
    fun aac(obj: JsonObject): Boolean {
        val type = obj.string("type").orEmpty().lowercase()
        return type.substringBefore(';').trim() == "audio/mp4" && "mp4a" in type
    }
    val combinedOptions = root.objects("formatStreams").filter { avc(it) && "mp4a" in it.string("type").orEmpty().lowercase() }
        .mapNotNull { obj -> url(obj)?.let { YoutubeStream(it, height = height(obj), videoBytes = size(obj)) } }
        .filter { it.height in 0..1080 }
    val combined = combinedOptions.maxByOrNull { it.height }
    val adaptive = root.objects("adaptiveFormats")
    val audio = adaptive.filter(::aac).filter { url(it) != null }
        .maxByOrNull { it.get("bitrate")?.let { v -> runCatching { v.asLong }.getOrNull() } ?: 0L }
    val audioUrl = audio?.let(::url)
    val splitOptions = if (audioUrl == null) emptyList() else adaptive.filter(::avc)
        .mapNotNull { obj -> url(obj)?.let { YoutubeStream(it, audioUrl, height(obj), size(obj), audio?.let(::size)) } }
        .filter { it.height in 1..1080 }
    val split = splitOptions.maxByOrNull { it.height }
    return chooseYoutubePlayback(combined, split).copy(candidates = combinedOptions + splitOptions)
}
