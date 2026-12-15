package com.arflix.tv.youtube

import com.google.gson.JsonParser
import java.io.IOException

internal fun parseDirectfinWatchLater(json: String): List<YoutubeVideo> {
    val root = JsonParser.parseString(json)
    if (!root.isJsonObject) throw IOException("Invalid Watch Later collection")
    val obj = root.asJsonObject
    val videos = obj.youtubeArray("videos") ?: throw IOException("Missing Watch Later videos")
    val count = obj.get("videoCount")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.asString?.toIntOrNull() ?: throw IOException("Invalid Watch Later count")
    if (count !in 0..500 || count != videos.size()) throw IOException("Invalid Watch Later size")
    val seen = mutableSetOf<String>()
    return videos.map { row ->
        if (!row.isJsonObject) throw IOException("Invalid Watch Later video")
        val id = row.asJsonObject.youtubeString("videoId")?.takeIf(youtubeVideoId::matches)
            ?: throw IOException("Invalid Watch Later video ID")
        if (directfinLocalVideo(id) || !seen.add(id)) throw IOException("Invalid Watch Later membership")
        val video = parseYoutubeVideo(row.asJsonObject) ?: throw IOException("Invalid Watch Later metadata")
        if (video.id != id || video.authorId?.let(::directfinLocalChannel) == true)
            throw IOException("Invalid Watch Later metadata")
        video
    }
}
