package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeLibraryTest {
    private val video = YoutubeVideo("aBc123_-XyZ", "Video", "Channel", 30, false, "UC" + "a".repeat(22))
    private val other = video.copy(id = "12345678901", title = "Another")
    private val channel = YoutubeChannel(video.authorId!!, video.author)

    @Test fun subscriptionsIndependentOfOtherLibraryState() {
        val initial = YoutubeLibrary().watched(video)
        val subscribed = initial.toggleSubscription(channel)
        assertEquals(listOf(channel), subscribed.subscriptions)
        assertEquals(initial.history, subscribed.history)
        assertEquals(initial, subscribed.toggleSubscription(channel))
        assertTrue(YoutubeLibrary().subscriptions.isEmpty())
    }

    @Test fun historyDeduplicatesAndMovesMostRecentToFront() {
        val library = YoutubeLibrary().watched(video).watched(other).watched(video)
        assertEquals(listOf(video, other), library.history)
        assertEquals(listOf(other), library.removeHistory(video.id).history)
        assertTrue(library.copy(history = emptyList()).history.isEmpty())
    }

    @Test fun watchLaterAndPlaylistsIndependent() {
        val library = YoutubeLibrary().createPlaylist(" First ").toggleLater(video)
        val id = library.playlists.single().id
        val added = library.togglePlaylist(id, other)
        assertEquals("First", added.playlists.single().name)
        assertEquals(listOf(video), added.watchLater)
        assertEquals(listOf(other), added.playlists.single().videos)
        assertEquals(library, added.removeFromPlaylist(id, other.id).removeFromPlaylist(id, other.id))
        assertEquals(library, library.createPlaylist("first"))
        assertTrue(added.deletePlaylist(id).playlists.isEmpty())
        assertTrue(added.removeLater(video.id).watchLater.isEmpty())
    }

    @Test fun boundsLocalData() {
        val videos = (1..250).map { video.copy(id = it.toString().padStart(11, '0')) }
        val history = videos.fold(YoutubeLibrary()) { acc, v -> acc.watched(v) }
        assertEquals(200, history.history.size)
        assertEquals(videos.last(), history.history.first())
        val later = videos.fold(YoutubeLibrary()) { acc, v -> acc.toggleLater(v) }
        assertEquals(100, later.watchLater.size)
        val playlists = (1..25).fold(YoutubeLibrary()) { acc, n -> acc.createPlaylist("Playlist $n") }
        assertEquals(20, playlists.playlists.size)
    }

    @Test fun jsonRoundTripUsesStableFieldsAndNeverStoresUrls() {
        val library = YoutubeLibrary().toggleSubscription(channel).watched(video).toggleLater(video).createPlaylist("Videos")
        val saved = library.togglePlaylist(library.playlists.single().id, other)
        val json = encodeYoutubeLibrary(saved)
        assertEquals(saved, decodeYoutubeLibrary(json))
        assertFalse(json.contains("googlevideo.com"))
        assertEquals(YoutubeLibrary(), decodeYoutubeLibrary(null))
    }
}
