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

internal fun parseYoutubePlayback(json: String, expectedId: String,
    capabilities: YoutubeDecodeCapabilities = YoutubeDecodeCapabilities.BASELINE, instanceOrigin: String? = null,
    directfinOrigin: String? = null): YoutubePlayback {
    val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrElse {
        throw IOException("Invalid Invidious video response")
    }
    if (root.string("videoId") != expectedId || root.has("error")) throw IOException("Video unavailable from Invidious")
    if (root.flag("isUpcoming")) throw IOException("Upcoming video: use external playback")
    if (root.flag("liveNow")) {
        if (directfinOrigin != null) throw IOException("Directfin does not support live playback")
        return youtubeLiveStream(root.string("hlsUrl"), instanceOrigin)
    }

    fun url(obj: JsonObject) = obj.string("url")?.let {
        if (directfinOrigin == null) directYoutubeMediaUrl(it) else directfinYoutubeMediaUrl(it, directfinOrigin)
    }
    fun size(obj: JsonObject): Long? = obj.get("clen")?.let {
        runCatching { it.asLong }.getOrNull()?.takeIf { bytes -> bytes > 0 }
    }
    fun height(obj: JsonObject): Int = obj.string("qualityLabel")?.let { Regex("^(\\d+)p").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: obj.string("resolution")?.let { Regex("^(\\d+)p").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: obj.string("size")?.substringAfter('x', "")?.toIntOrNull() ?: 0
    fun codec(obj: JsonObject, video: Boolean): String? {
        val type = obj.string("type").orEmpty().lowercase()
        val container = type.substringBefore(';').trim()
        val values = type.substringAfter("codecs=", "").trim().trim('"').split(',').map { it.trim().trim('"') }
        return values.firstOrNull { c ->
            if (video) when {
                c.startsWith("avc1") || c.startsWith("avc3") -> container == "video/mp4"
                c == "vp9" || c.startsWith("vp09") -> container in setOf("video/webm", "video/mp4")
                c.startsWith("av01") -> container in setOf("video/webm", "video/mp4")
                else -> false
            } else when {
                c.startsWith("mp4a") -> container in setOf("audio/mp4", "video/mp4")
                c == "opus" -> container == "audio/webm" && capabilities.supportsOpus
                else -> false
            }
        }
    }
    fun videoFormat(obj: JsonObject): YoutubeVideoFormat? {
        val c = codec(obj, true) ?: return null
        val mime = when {
            c.startsWith("avc") -> "video/avc"
            c.startsWith("av01") -> "video/av01"
            else -> "video/x-vnd.on2.vp9"
        }
        val h = height(obj)
        if (h !in 0..2160 || (h == 0 && mime != "video/avc")) return null
        val w = obj.string("size")?.substringBefore('x')?.toIntOrNull()?.takeIf { it > 0 }
            ?: obj.get("width")?.let { runCatching { it.asInt }.getOrNull() }?.takeIf { it > 0 }
            ?: ((h * 16 + 8) / 9)
        val fps = obj.get("fps")?.let { runCatching { it.asFloat }.getOrNull() }
            ?.takeIf { it.isFinite() && it in 1f..120f }
            ?: Regex("^\\d+p(\\d+)").find(obj.string("qualityLabel").orEmpty())?.groupValues?.get(1)
                ?.toFloatOrNull()?.takeIf { it in 1f..120f } ?: 30f
        val parts = c.split('.')
        val transfer = when {
            c.startsWith("vp09") -> parts.getOrNull(6)?.toIntOrNull()
            c.startsWith("av01") -> parts.getOrNull(7)?.toIntOrNull()
            else -> null
        }
        // ISO transfer 16 = PQ, 18 = HLG. Bit depth alone does not imply HDR.
        val hdr = obj.string("qualityLabel").orEmpty().contains("hdr", true) ||
            obj.string("resolution").orEmpty().contains("hdr", true) || transfer in setOf(16, 18)
        val format = YoutubeVideoFormat(c, mime, w, h, fps, hdr, transfer)
        return format.takeIf { capabilities.supportsVideo(it) }
    }
    fun bitrate(obj: JsonObject) = obj.get("bitrate")?.let { runCatching { it.asLong }.getOrNull() } ?: 0L
    val combinedOptions = root.objects("formatStreams").mapNotNull { obj ->
        val v = videoFormat(obj) ?: return@mapNotNull null
        val a = codec(obj, false) ?: return@mapNotNull null
        val u = url(obj) ?: return@mapNotNull null
        YoutubeStream(u, height = v.height, videoBytes = size(obj), videoCodec = v.codec, audioCodec = a, hdr = v.hdr, proxyOrigin = directfinOrigin)
    }
    val adaptive = root.objects("adaptiveFormats")
    val audioOptions = adaptive.mapNotNull { obj ->
        val a = codec(obj, false) ?: return@mapNotNull null
        val u = url(obj) ?: return@mapNotNull null
        Triple(obj, a, u)
    }.groupBy { it.second.substringBefore('.') }.values.map { list -> list.maxByOrNull { bitrate(it.first) }!! }
    val splitOptions = adaptive.flatMap { obj ->
        val v = videoFormat(obj) ?: return@flatMap emptyList()
        val u = url(obj) ?: return@flatMap emptyList()
        if (v.height == 0) return@flatMap emptyList()
        audioOptions.map { (a, codec, audioUrl) ->
            YoutubeStream(u, audioUrl, v.height, size(obj), size(a), v.codec, codec, v.hdr, proxyOrigin = directfinOrigin)
        }
    }
    val candidates = combinedOptions + splitOptions
    if (directfinOrigin != null && candidates.isEmpty()) throw IOException("No compatible Directfin proxy stream returned")
    return chooseYoutubeCandidates(candidates)
}
