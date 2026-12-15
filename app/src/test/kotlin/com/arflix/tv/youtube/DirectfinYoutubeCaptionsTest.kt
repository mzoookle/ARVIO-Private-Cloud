package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeCaptionsTest {
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val connection = DirectfinYoutubeConnection("https://directfin.example", key)

    @Test fun listingIgnoresUpstreamUrlsAndKeepsDistinctLabels() {
        val tracks = parseDirectfinYoutubeCaptions("""{"captions":[
            {"label":"English","languageCode":"en","url":"https://untrusted.example/track"},
            {"label":"English (auto-generated)","languageCode":"en"},
            {"label":"English","languageCode":"en"},
            {"label":"Invalid","languageCode":"../../evil"},
            {"label":"","languageCode":"en"}
        ]}""")
        assertEquals(listOf("English", "English (auto-generated)"), tracks.map { it.label })
    }

    @Test fun requestsAreOriginBoundAndUseOnlyHeaderAuthentication() {
        val label = "English (auto-generated) & 日本語"
        val list = directfinCaptionRequest(connection, "abcdefghijk")
        val vtt = directfinCaptionRequest(connection, "abcdefghijk", label)
        assertEquals("application/json", list.header("Accept"))
        assertEquals("text/vtt", vtt.header("Accept"))
        assertEquals("directfin.example", vtt.url.host)
        assertEquals("/api/v1/captions/abcdefghijk", vtt.url.encodedPath)
        assertEquals(setOf("label"), vtt.url.queryParameterNames)
        assertEquals(label, vtt.url.queryParameter("label"))
        assertEquals(key, vtt.header("X-Directfin-API-Key"))
        assertFalse(vtt.url.toString().contains(key))
        assertNull(vtt.header("Cookie"))
    }

    @Test fun rejectsSyntheticIdsAndControlCharacters() {
        assertTrue(runCatching { directfinCaptionRequest(connection, "df12345678B") }.isFailure)
        assertTrue(runCatching { directfinCaptionRequest(connection, "abcdefghijk", "bad\nlabel") }.isFailure)
        assertTrue(runCatching { parseDirectfinYoutubeCaptions("{}") }.isFailure)
    }
}
