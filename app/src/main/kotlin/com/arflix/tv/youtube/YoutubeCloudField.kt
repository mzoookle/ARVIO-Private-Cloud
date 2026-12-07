package com.arflix.tv.youtube

internal enum class YoutubeCloudField(val wireName: String) {
    SUBSCRIPTIONS("youtubeSubscriptionsJson"), HISTORY("youtubeHistoryJson"),
    WATCH_LATER("youtubeWatchLaterJson"), PLAYLISTS("youtubePlaylistsJson"),
    SPONSOR_CATEGORIES("youtubeSponsorCategoriesJson");

    fun slice(library: YoutubeLibrary): YoutubeLibrary = when (this) {
        SUBSCRIPTIONS -> YoutubeLibrary(subscriptions = library.subscriptions)
        HISTORY -> YoutubeLibrary(history = library.history)
        WATCH_LATER -> YoutubeLibrary(watchLater = library.watchLater)
        PLAYLISTS -> YoutubeLibrary(playlists = library.playlists)
        SPONSOR_CATEGORIES -> YoutubeLibrary(sponsorCategories = library.sponsorCategories)
    }

    fun applyTo(library: YoutubeLibrary, part: YoutubeLibrary): YoutubeLibrary = when (this) {
        SUBSCRIPTIONS -> library.copy(subscriptions = part.subscriptions)
        HISTORY -> library.copy(history = part.history)
        WATCH_LATER -> library.copy(watchLater = part.watchLater)
        PLAYLISTS -> library.copy(playlists = part.playlists)
        SPONSOR_CATEGORIES -> library.copy(sponsorCategories = part.sponsorCategories)
    }

    // Legacy data has no reliable cross-device order. Stable canonical order prevents ping-pong.
    fun mergeImports(a: YoutubeLibrary, b: YoutubeLibrary): YoutubeLibrary = when (this) {
        SPONSOR_CATEGORIES -> YoutubeLibrary(sponsorCategories = a.sponsorCategories ?: b.sponsorCategories)
        SUBSCRIPTIONS -> YoutubeLibrary(subscriptions = (a.subscriptions + b.subscriptions)
            .sortedWith(compareBy({ it.id }, { it.name })).distinctBy { it.id }.take(200))
        HISTORY -> YoutubeLibrary(history = mergeVideos(a.history, b.history, 200))
        WATCH_LATER -> YoutubeLibrary(watchLater = mergeVideos(a.watchLater, b.watchLater, 100))
        PLAYLISTS -> YoutubeLibrary(playlists = (a.playlists + b.playlists).groupBy { it.id }.toSortedMap()
            .values.take(20).map { entries ->
                YoutubePlaylist(entries.first().id, entries.minOf { it.name },
                    mergeVideos(entries.flatMap { it.videos }, emptyList(), 100))
            })
    }

    private fun mergeVideos(a: List<YoutubeVideo>, b: List<YoutubeVideo>, limit: Int) = (a + b)
        .sortedWith(compareBy({ it.id }, { it.title }, { it.author }, { it.authorId.orEmpty() },
            { it.durationSeconds ?: -1 }, { it.live }, { it.published ?: -1L }))
        .distinctBy { it.id }.take(limit)

    companion object {
        fun fromKey(key: String): YoutubeCloudField? = if (key.startsWith("p:"))
            entries.firstOrNull { key.endsWith(":" + it.wireName) } else null
    }
}
