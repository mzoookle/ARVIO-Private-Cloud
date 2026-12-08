package com.arflix.tv.youtube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException

data class YoutubeComment(val id: String, val author: String, val content: String,
    val publishedText: String, val likes: Long?, val replies: Long?, val pinned: Boolean)
data class YoutubeCommentPage(val comments: List<YoutubeComment>, val continuation: String?, val count: Long?)

/** Read text only. Do not render upstream HTML, remote author images, or untrusted links. */
internal fun parseYoutubeComments(json: String, expectedId: String): YoutubeCommentPage {
    val root = runCatching { JsonParser.parseString(json).asJsonObject }
        .getOrElse { throw IOException("Invalid Invidious comments response") }
    if (root.has("error") || root.youtubeString("videoId")?.let { it != expectedId } == true)
        throw IOException("Comments unavailable")
    val items = root.youtubeArray("comments") ?: throw IOException("Unexpected Invidious comments response")
    fun JsonObject.count(key: String): Long? = runCatching {
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asDouble?.takeIf { it.isFinite() && it >= 0 && it <= Int.MAX_VALUE && it % 1 == 0.0 }?.toLong()
    }.getOrNull()
    val comments = items.asSequence().mapNotNull { entry ->
        val obj = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val id = obj.youtubeString("commentId")?.takeIf { it.isNotBlank() && it.length <= 512 } ?: return@mapNotNull null
        val content = obj.youtubeString("content")?.take(8000)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val replies = obj.get("replies")?.takeIf { it.isJsonObject }?.asJsonObject?.count("replyCount")
        YoutubeComment(id, obj.youtubeString("author").orEmpty().take(200), content,
            obj.youtubeString("publishedText").orEmpty().take(120), obj.count("likeCount"), replies, obj.youtubeFlag("isPinned"))
    }.distinctBy { it.id }.take(100).toList()
    return YoutubeCommentPage(comments, root.youtubeString("continuation")?.takeIf { it.isNotBlank() && it.length <= 8192 }, root.count("commentCount"))
}
