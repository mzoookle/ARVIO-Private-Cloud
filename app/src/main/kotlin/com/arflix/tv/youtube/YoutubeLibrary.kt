package com.arflix.tv.youtube

import java.util.UUID

internal val youtubeVideoId = Regex("^[A-Za-z0-9_-]{11}$")
internal val youtubeChannelId = Regex("^UC[A-Za-z0-9_-]{22}$")

data class YoutubeVideo(val id: String, val title: String, val author: String, val durationSeconds: Int?, val live: Boolean, val authorId: String? = null, val published: Long? = null, val resume: YoutubeResume? = null)
data class YoutubeChannel(val id: String, val name: String)
data class YoutubeDetails(val video: YoutubeVideo, val description: String)
data class YoutubeChannelPage(val videos: List<YoutubeVideo>, val continuation: String?)
internal data class YoutubePlaylist(val id: String, val name: String, val videos: List<YoutubeVideo> = emptyList())
internal data class YoutubeLibrary(
    val subscriptions: List<YoutubeChannel> = emptyList(),
    val history: List<YoutubeVideo> = emptyList(),
    val watchLater: List<YoutubeVideo> = emptyList(),
    val playlists: List<YoutubePlaylist> = emptyList(),
    val sponsorCategories: Set<String>? = null,
) {
    fun toggleSubscription(channel: YoutubeChannel): YoutubeLibrary = if (subscriptions.any { it.id == channel.id })
        copy(subscriptions = subscriptions.filterNot { it.id == channel.id })
    else if (subscriptions.size >= 200) this
    else copy(subscriptions = subscriptions + channel.copy(name = channel.name.take(200)))

    fun watched(video: YoutubeVideo) = copy(history = (listOf(video.copy(
        resume = history.firstOrNull { it.id == video.id }?.resume ?: video.resume
    )) + history.filterNot { it.id == video.id }).take(200))

    /** Checkpoints update the same bounded history collection, not playlists or subscriptions. */
    fun checkpoint(video: YoutubeVideo, resume: YoutubeResume, first: Boolean): YoutubeLibrary {
        if (video.live) return this
        val existing = history.firstOrNull { it.id == video.id }
        // If history was explicitly cleared during playback, periodic saves must not recreate it.
        if (!first && existing == null) return this
        val entry = (existing ?: video).copy(resume = resume)
        return if (first) copy(history = (listOf(entry) + history.filterNot { it.id == video.id }).take(200))
        else copy(history = history.map { if (it.id == video.id) entry else it })
    }
    fun removeHistory(id: String) = copy(history = history.filterNot { it.id == id })
    fun toggleLater(video: YoutubeVideo) = copy(watchLater = toggleVideo(watchLater, video))
    fun removeLater(id: String) = copy(watchLater = watchLater.filterNot { it.id == id })
    fun createPlaylist(name: String): YoutubeLibrary {
        val normalized = name.trim().take(80)
        if (normalized.isEmpty() || playlists.size >= 20 || playlists.any { it.name.equals(normalized, true) }) return this
        return copy(playlists = playlists + YoutubePlaylist(UUID.randomUUID().toString(), normalized))
    }
    fun togglePlaylist(id: String, video: YoutubeVideo) = copy(playlists = playlists.map {
        if (it.id == id) it.copy(videos = toggleVideo(it.videos, video)) else it
    })
    fun removeFromPlaylist(id: String, videoId: String) = copy(playlists = playlists.map {
        if (it.id == id) it.copy(videos = it.videos.filterNot { video -> video.id == videoId }) else it
    })
    fun deletePlaylist(id: String) = copy(playlists = playlists.filterNot { it.id == id })

    private fun toggleVideo(videos: List<YoutubeVideo>, video: YoutubeVideo): List<YoutubeVideo> =
        if (videos.any { it.id == video.id }) videos.filterNot { it.id == video.id }
        else if (videos.size >= 100) videos else videos + video
}
