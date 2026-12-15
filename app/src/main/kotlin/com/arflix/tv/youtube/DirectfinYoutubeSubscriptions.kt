package com.arflix.tv.youtube

import com.google.gson.JsonParser
import java.io.IOException

internal data class DirectfinSubscriptionFeed(val videos: List<YoutubeVideo>, val partial: Boolean)

internal fun parseDirectfinSubscriptions(json: String): List<YoutubeChannel> {
    val root = JsonParser.parseString(json)
    if (!root.isJsonArray || root.asJsonArray.size() > 512) throw IOException("Invalid subscription list")
    return root.asJsonArray.map { item ->
        if (!item.isJsonObject) throw IOException("Invalid subscription")
        val obj = item.asJsonObject
        val id = obj.youtubeString("authorId")?.takeIf(youtubeChannelId::matches)
            ?: throw IOException("Invalid subscription channel")
        val name = obj.youtubeString("author")?.takeIf { it.isNotBlank() && it.length <= 256 }
            ?: throw IOException("Invalid subscription name")
        YoutubeChannel(id, name)
    }.filterNot { directfinLocalChannel(it.id) }.distinctBy { it.id }
}

internal fun parseDirectfinSubscriptionFeed(json: String, partial: Boolean): DirectfinSubscriptionFeed {
    val root = JsonParser.parseString(json)
    if (!root.isJsonObject) throw IOException("Invalid Directfin feed")
    val rows = root.asJsonObject.youtubeArray("videos") ?: throw IOException("Missing feed videos")
    if (rows.size() > 200) throw IOException("Directfin feed exceeds limit")
    val videos = rows.map { item ->
        if (!item.isJsonObject) throw IOException("Invalid feed video")
        parseYoutubeVideo(item.asJsonObject) ?: throw IOException("Invalid feed video")
    }.filterNot { directfinLocalVideo(it.id) || it.authorId?.let(::directfinLocalChannel) == true }
        .distinctBy { it.id }
    return DirectfinSubscriptionFeed(videos, partial)
}
