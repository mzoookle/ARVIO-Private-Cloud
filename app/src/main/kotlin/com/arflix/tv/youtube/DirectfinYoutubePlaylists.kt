package com.arflix.tv.youtube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal val directfinPlaylistId = Regex("^IVPLdf[a-f0-9]{32}$")
internal val directfinPlaylistEntryId = Regex("^[a-f0-9]{32}$")
internal data class DirectfinYoutubePlaylistEntry(val id: String, val video: YoutubeVideo)
internal data class DirectfinYoutubePlaylist(val id: String, val title: String, val entries: List<DirectfinYoutubePlaylistEntry>,
    val hasHiddenEntries: Boolean = false)

internal fun parseDirectfinPlaylists(json: String): List<DirectfinYoutubePlaylist> {
    val root = JsonParser.parseString(json)
    if (!root.isJsonArray || root.asJsonArray.size() > 32) throw IOException("Invalid playlist list")
    val ids = mutableSetOf<String>()
    return root.asJsonArray.map { row ->
        if (!row.isJsonObject) throw IOException("Invalid playlist")
        val obj = row.asJsonObject
        val id = obj.youtubeString("playlistId")?.takeIf(directfinPlaylistId::matches) ?: throw IOException("Invalid playlist ID")
        if (!ids.add(id)) throw IOException("Duplicate playlist ID")
        val title = obj.youtubeString("title")?.takeIf { it.isNotBlank() && it.length <= 256 } ?: throw IOException("Invalid playlist title")
        val videos = obj.youtubeArray("videos") ?: throw IOException("Missing playlist videos")
        if (videos.size() > 500) throw IOException("Too many playlist videos")
        val seen = mutableSetOf<String>()
        val entries = videos.mapNotNull { item ->
            if (!item.isJsonObject) throw IOException("Invalid playlist entry")
            val entry = item.asJsonObject
            val entryId = entry.youtubeString("indexId")?.takeIf(directfinPlaylistEntryId::matches) ?: throw IOException("Invalid playlist entry ID")
            if (!seen.add(entryId)) throw IOException("Duplicate playlist entry ID")
            val videoId = entry.youtubeString("videoId")?.takeIf(youtubeVideoId::matches) ?: throw IOException("Invalid playlist video ID")
            if (directfinLocalVideo(videoId)) null else {
                val video = parseYoutubeVideo(entry) ?: throw IOException("Invalid playlist video")
                if (video.authorId?.let(::directfinLocalChannel) == true) null else DirectfinYoutubePlaylistEntry(entryId, video)
            }
        }
        DirectfinYoutubePlaylist(id, title, entries, entries.size != videos.size())
    }
}

internal fun directfinPlaylistTitleBody(title: String, create: Boolean): okhttp3.RequestBody {
    val normalized = title.trim()
    require(normalized.isNotEmpty() && normalized.toByteArray(Charsets.UTF_8).size <= 256 && normalized.none { it.isISOControl() })
    return JsonObject().apply {
        addProperty("title", normalized)
        if (create) addProperty("privacy", "private")
    }.toString().toRequestBody("application/json".toMediaType())
}
internal fun directfinPlaylistVideoBody(id: String): okhttp3.RequestBody {
    require(youtubeVideoId.matches(id) && !directfinLocalVideo(id))
    return JsonObject().apply { addProperty("videoId", id) }.toString().toRequestBody("application/json".toMediaType())
}

internal fun directfinPlaylistOrderBody(expected: List<String>, order: List<String>): okhttp3.RequestBody {
    require(expected.size <= 500 && expected.size == order.size && expected.all(directfinPlaylistEntryId::matches))
    require(expected.toSet().size == expected.size && order.toSet().size == order.size && expected.toSet() == order.toSet())
    fun array(ids: List<String>) = com.google.gson.JsonArray().apply { ids.forEach { add(it) } }
    return JsonObject().apply {
        add("expectedIndexIds", array(expected))
        add("indexIds", array(order))
    }.toString().toRequestBody("application/json".toMediaType())
}

internal fun moveDirectfinPlaylistEntry(ids: List<String>, id: String, delta: Int): List<String>? {
    if (delta != -1 && delta != 1) return null
    val index = ids.indexOf(id)
    val target = index + delta
    if (index < 0 || target !in ids.indices) return null
    return ids.toMutableList().apply { this[index] = ids[target]; this[target] = ids[index] }
}
