package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeSponsorBlockTest {
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val connection = DirectfinYoutubeConnection("https://directfin.example", key)

    @Test fun requestUsesOnlyDirectfinOriginAndHeader() {
        val request = directfinSponsorBlockRequest(connection, "abcdefghijk")
        assertEquals("https", request.url.scheme)
        assertEquals("directfin.example", request.url.host)
        assertEquals("/api/v1/sponsorblock/abcdefghijk", request.url.encodedPath)
        assertNull(request.url.query)
        assertEquals(key, request.header("X-Directfin-API-Key"))
        assertNull(request.header("Cookie"))
        assertFalse(request.url.toString().contains(key))
        assertTrue(runCatching { directfinSponsorBlockRequest(connection, "df12345678B") }.isFailure)
        assertTrue(runCatching { directfinSponsorBlockRequest(connection, "../invalid") }.isFailure)
    }

    @Test fun serverResponseUsesExistingCategoryAndVideoValidation() {
        val json = """[{"videoID":"abcdefghijk","segments":[
            {"segment":[1,5],"category":"sponsor","actionType":"skip","videoDuration":120},
            {"segment":[5,7],"category":"music_offtopic","actionType":"skip"},
            {"segment":[7,9],"category":"intro","actionType":"skip"},
            {"segment":[9,10],"category":"sponsor","actionType":"mute"}
        ]},{"videoID":"otherid1234","segments":[{"segment":[12,14],"category":"sponsor","actionType":"skip"}]}]"""
        val segments = parseSponsorSegments(json, "abcdefghijk", setOf("sponsor", "music_offtopic"))
        assertEquals(listOf("sponsor", "music_offtopic"), segments.map { it.category })
        assertEquals(120000L, segments[0].submittedDurationMs)
        assertEquals(1000L, segments[0].startMs)
        assertTrue(parseSponsorSegments(json, "abcdefghijk", emptySet()).isEmpty())
        assertTrue(runCatching { parseSponsorSegments("{}", "abcdefghijk") }.isFailure)
    }
}
