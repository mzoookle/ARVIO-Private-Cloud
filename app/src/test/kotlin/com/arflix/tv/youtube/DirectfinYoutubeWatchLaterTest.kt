package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeWatchLaterTest {
    @Test fun emptyAndOrderedCollections() {
        assertTrue(parseDirectfinWatchLater("""{"videoCount":0,"videos":[]}""").isEmpty())
        val rows = parseDirectfinWatchLater("""{"videoCount":2,"videos":[{"videoId":"abcdefghijk","title":"Newer"},{"videoId":"abcdefghij2","title":"Older"}]}""")
        assertEquals(listOf("abcdefghijk", "abcdefghij2"), rows.map { it.id })
    }

    @Test fun rejectsMalformedDuplicateAndLocalRows() {
        val invalid = listOf(
            """[]""",
            """{"videoCount":1,"videos":[]}""",
            """{"videoCount":501,"videos":[]}""",
            """{"videoCount":"0","videos":[]}""",
            """{"videoCount":1,"videos":[{"videoId":"bad","title":"Bad"}]}""",
            """{"videoCount":1,"videos":[{"videoId":"df12345678B","title":"Music"}]}""",
            """{"videoCount":2,"videos":[{"videoId":"abcdefghijk","title":"One"},{"videoId":"abcdefghijk","title":"Two"}]}"""
        )
        invalid.forEach { assertTrue(runCatching { parseDirectfinWatchLater(it) }.isFailure) }
    }

    @Test fun requestsUseOriginAndSessionWithoutQueryOrBodyData() {
        val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
        val c = DirectfinYoutubeConnection("https://youtube.example.net", key)
        val root = "https://youtube.example.net/api/v1/auth/watch_later"
        val read = c.watchLaterRequest("GET", null, "sid")
        assertEquals(root, read.url.toString())
        assertEquals("GET", read.method)
        assertEquals(key, read.header("X-Directfin-API-Key"))
        assertEquals("SID=sid", read.header("Cookie"))
        val add = c.watchLaterRequest("PUT", "abcdefghijk", "sid")
        assertEquals("$root/abcdefghijk", add.url.toString())
        assertEquals("PUT", add.method)
        assertEquals(0L, add.body!!.contentLength())
        val remove = c.watchLaterRequest("DELETE", "abcdefghijk", "sid")
        assertEquals(add.url, remove.url)
        assertEquals("DELETE", remove.method)
        assertTrue(runCatching { c.watchLaterRequest("PUT", "df12345678B", "sid") }.isFailure)
        assertTrue(runCatching { c.watchLaterRequest("GET", "abcdefghijk", "sid") }.isFailure)
        assertTrue(runCatching { c.watchLaterRequest("DELETE", null, "sid") }.isFailure)
        assertTrue(runCatching { c.watchLaterRequest("POST", "abcdefghijk", "sid") }.isFailure)
        assertTrue(runCatching { c.watchLaterRequest("GET", null, "sid; bad=1") }.isFailure)
    }
}
