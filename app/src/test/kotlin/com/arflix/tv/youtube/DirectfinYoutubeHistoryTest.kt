package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeHistoryTest {
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val connection = DirectfinYoutubeConnection("https://youtube.example.net", key)
    private val id = "aBc123_-XyZ"
    @Test fun loginUsesOriginAndDoesNotExposeKeyInUrl() {
        val request = connection.historyLoginRequest()
        assertEquals("https://youtube.example.net/login?type=invidious", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals(key, request.header("X-Directfin-API-Key"))
        assertNull(request.header("Cookie"))
        val form = request.body as okhttp3.FormBody
        assertEquals("directfin", form.value(0)); assertEquals(key, form.value(1))
    }
    @Test fun historyHasBothCredentialsAndNoBodyForGet() {
        val request = connection.historyRequest("GET", null, 2, "opaque_SID")
        assertEquals("/api/v1/auth/history", request.url.encodedPath)
        assertEquals("2", request.url.queryParameter("page"))
        assertEquals("200", request.url.queryParameter("max_results"))
        assertEquals("SID=opaque_SID", request.header("Cookie"))
        assertEquals(key, request.header("X-Directfin-API-Key"))
        assertNull(request.body)
    }
    @Test fun mutationsNeverTargetLocalMusicOrRootClear() {
        assertEquals("/api/v1/auth/history/$id", connection.historyRequest("POST", id, null, "sid").url.encodedPath)
        assertEquals(0L, connection.historyRequest("POST", id, null, "sid").body!!.contentLength())
        assertTrue(runCatching { connection.historyRequest("DELETE", null, null, "sid") }.isFailure)
        assertTrue(runCatching { connection.historyRequest("DELETE", "df12345678B", null, "sid") }.isFailure)
        assertTrue(runCatching { connection.historyRequest("GET", null, 1, "sid; evil=1") }.isFailure)
    }
    @Test fun parsesIdsPreservesOrderAndFiltersLocalMusic() {
        assertEquals(listOf(id, "abcdefghijk"), remoteYoutubeHistoryIds(parseDirectfinHistoryIds("""["$id","df12345678B","abcdefghijk","$id"]""")))
        assertTrue(runCatching { parseDirectfinHistoryIds("[1]") }.isFailure)
        assertTrue(runCatching { parseDirectfinHistoryIds("{}") }.isFailure)
        assertTrue(runCatching { parseDirectfinHistoryIds("[\"bad\"]") }.isFailure)
    }
    @Test fun playbackOnlyProviderCannotUseAccountHistory() {
        assertNull(InvidiousYoutubeProvider(connection).accountHistory)
        assertNull(InvidiousYoutubeProvider(connection.origin).accountHistory)
        assertEquals("adult", InvidiousYoutubeProvider(connection, "adult").accountHistory?.profileId)
    }
}
