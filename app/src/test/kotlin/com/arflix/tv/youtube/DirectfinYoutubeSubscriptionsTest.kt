package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeSubscriptionsTest {
    @Test fun accountRequestsStayOnOriginAndRejectLocalArtists() {
        val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
        val connection = DirectfinYoutubeConnection("https://youtube.example.net", key)
        val id = "UC" + "a".repeat(22)
        val local = "UCdf" + "b".repeat(19) + "B"
        val request = connection.subscriptionRequest("POST", id, false, "sid")
        assertEquals("https://youtube.example.net/api/v1/auth/subscriptions/$id", request.url.toString())
        assertEquals(key, request.header("X-Directfin-API-Key"))
        assertEquals("SID=sid", request.header("Cookie"))
        assertEquals(0L, request.body!!.contentLength())
        val feed = connection.subscriptionRequest("GET", null, true, "sid")
        assertEquals("/api/v1/auth/feed", feed.url.encodedPath)
        assertEquals("200", feed.url.queryParameter("max_results"))
        assertNull(feed.body)
        assertTrue(runCatching { connection.subscriptionRequest("DELETE", local, false, "sid") }.isFailure)
        assertTrue(runCatching { connection.subscriptionRequest("DELETE", null, false, "sid") }.isFailure)
        assertTrue(runCatching { connection.subscriptionRequest("GET", null, true, "sid; x=1") }.isFailure)
        assertNull(InvidiousYoutubeProvider(connection).accountHistory)
    }
    @Test fun filtersLocalArtistsAndDeduplicates() {
        val id = "UC" + "a".repeat(22)
        val local = "UCdf" + "b".repeat(19) + "B"
        val rows = parseDirectfinSubscriptions("""[{"authorId":"$id","author":"Channel"},{"authorId":"$local","author":"Music"},{"authorId":"$id","author":"Channel"}]""")
        assertEquals(listOf(YoutubeChannel(id, "Channel")), rows)
    }
    @Test fun feedKeepsPartialFlagAndFiltersLocalTracks() {
        val id = "UC" + "a".repeat(22)
        val rows = parseDirectfinSubscriptionFeed("""{"videos":[{"videoId":"abcdefghijk","title":"Remote","authorId":"$id"},{"videoId":"df12345678B","title":"Local"},{"videoId":"abcdefghijk","title":"Duplicate"}],"notifications":[]}""", true)
        assertTrue(rows.partial)
        assertEquals(listOf("abcdefghijk"), rows.videos.map { it.id })
    }
    @Test fun rejectsMalformedListsAndFeed() {
        assertTrue(runCatching { parseDirectfinSubscriptions("{}") }.isFailure)
        assertTrue(runCatching { parseDirectfinSubscriptions("""[{"authorId":"bad","author":"Channel"}]""") }.isFailure)
        assertTrue(runCatching { parseDirectfinSubscriptionFeed("{}", false) }.isFailure)
        assertTrue(parseDirectfinSubscriptionFeed("""{"videos":[]}""", false).videos.isEmpty())
    }
}
