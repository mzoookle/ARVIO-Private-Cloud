package com.arflix.tv.youtube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class YoutubePhase4Test {
    private val a = YoutubeVideo("12345678901", "First", "Channel", 30, false, published = 10)
    private val b = a.copy(id = "12345678902", title = "Second", published = 20)
    private val c = a.copy(id = "12345678903", published = null)
    private fun channel(n: Int) = YoutubeChannel("UC" + n.toString().padStart(22, '0'), "Channel $n")

    @Test fun fieldSlicesAreIndependent() {
        val library = YoutubeLibrary(subscriptions = listOf(channel(1)), history = listOf(a), watchLater = listOf(b),
            playlists = listOf(YoutubePlaylist("p", "Playlist", listOf(c))))
        val reconstructed = YoutubeCloudField.entries.fold(YoutubeLibrary()) { acc, field -> field.applyTo(acc, field.slice(library)) }
        assertEquals(library, reconstructed)
        assertEquals(library.copy(history = emptyList()), YoutubeCloudField.HISTORY.applyTo(library, YoutubeLibrary()))
        assertEquals(YoutubeCloudField.PLAYLISTS, YoutubeCloudField.fromKey("p:profile:youtubePlaylistsJson"))
        assertNull(YoutubeCloudField.fromKey("g:youtubePlaylistsJson"))
    }

    @Test fun legacyImportsMergeDeterministically() {
        val first = YoutubeLibrary(history = listOf(a), subscriptions = listOf(channel(1)))
        val second = YoutubeLibrary(history = listOf(b), subscriptions = listOf(channel(2)))
        for (field in listOf(YoutubeCloudField.HISTORY, YoutubeCloudField.SUBSCRIPTIONS)) {
            val merged = field.mergeImports(first, second)
            assertEquals(merged, field.mergeImports(second, first))
            assertEquals(merged, field.mergeImports(merged, first))
        }
        assertEquals(listOf(a, b), YoutubeCloudField.HISTORY.mergeImports(first, second).history)
    }

    @Test fun publicationTimeParsesAndPersists() {
        val video = parseYoutubeSearch("""[{"type":"video","videoId":"12345678901","title":"First","author":"Channel","published":123}]""").single()
        assertEquals(123L, video.published)
        assertEquals(video, decodeYoutubeLibrary(encodeYoutubeLibrary(YoutubeLibrary(history = listOf(video)))).history.single())
    }

    @Test fun feedSortsDeduplicatesAndBounds() {
        assertEquals(listOf(b, a, c), mergeFeedVideos(listOf(a, c), listOf(b, a)))
        val many = (1..250).map { a.copy(id = it.toString().padStart(11, '0'), published = it.toLong()) }
        val merged = mergeFeedVideos(emptyList(), many)
        assertEquals(200, merged.size)
        assertEquals(250L, merged.first().published)
    }

    @Test fun feedPartialFailureAndConcurrency() = runBlocking {
        var active = 0
        var maxActive = 0
        val updates = mutableListOf<YoutubeFeed>()
        loadYoutubeFeed((1..9).map(::channel), { id ->
            active++; maxActive = maxOf(maxActive, active)
            try {
                delay(1)
                if (id == channel(2).id) error("Unavailable")
                YoutubeChannelPage(listOf(a), null)
            } finally { active-- }
        }, { updates.add(it) })
        assertEquals(4, maxActive)
        assertEquals(9, updates.last().completed)
        assertEquals(1, updates.last().failed)
        assertEquals(listOf(a), updates.last().videos)
    }

    @Test fun cancellationIsNotAChannelError() = runBlocking {
        val updates = mutableListOf<YoutubeFeed>()
        try {
            loadYoutubeFeed(listOf(channel(1)), { throw CancellationException("cancelled") }, { updates.add(it) })
            fail("Cancellation should propagate")
        } catch (_: CancellationException) {
            assertEquals(listOf(YoutubeFeed()), updates)
        }
    }
}
