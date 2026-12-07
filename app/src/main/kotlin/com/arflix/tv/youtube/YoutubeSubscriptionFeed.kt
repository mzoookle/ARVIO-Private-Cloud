package com.arflix.tv.youtube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll

internal data class YoutubeFeed(val videos: List<YoutubeVideo> = emptyList(), val completed: Int = 0, val failed: Int = 0)

internal fun mergeFeedVideos(previous: List<YoutubeVideo>, incoming: List<YoutubeVideo>): List<YoutubeVideo> =
    (previous + incoming).sortedWith(compareByDescending<YoutubeVideo> { it.published ?: 0L }.thenBy { it.id })
        .distinctBy { it.id }.take(200)

/** Fetch the newest page per channel, at most four simultaneous requests. No background polling. */
internal suspend fun loadYoutubeFeed(
    channels: List<YoutubeChannel>,
    fetch: suspend (String) -> YoutubeChannelPage,
    onProgress: (YoutubeFeed) -> Unit,
) = coroutineScope {
    var feed = YoutubeFeed()
    onProgress(feed)
    for (batch in channels.distinctBy { it.id }.take(200).chunked(4)) {
        val results = batch.map { channel -> async {
            try { fetch(channel.id).videos.take(20) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        } }.awaitAll()
        feed = YoutubeFeed(mergeFeedVideos(feed.videos, results.filterNotNull().flatten()),
            feed.completed + batch.size, feed.failed + results.count { it == null })
        onProgress(feed)
    }
}
