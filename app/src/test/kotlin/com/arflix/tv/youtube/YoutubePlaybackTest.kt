package com.arflix.tv.youtube

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class YoutubePlaybackTest {
    private val cdn = "https://rr1---sn-test.googlevideo.com"
    private val id = "aBc123_-XyZ"
    private val video = YoutubeVideo(id, "Example", "Channel", 125, false)
    private val combined = """{"url":"https://rr1---sn-test.googlevideo.com/videoplayback?itag=18","type":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","qualityLabel":"360p"}"""
    private val avc = """{"url":"https://rr1---sn-test.googlevideo.com/videoplayback?itag=137","type":"video/mp4; codecs=\"avc1.640028\"","qualityLabel":"1080p"}"""
    private val aac = """{"url":"https://rr1---sn-test.googlevideo.com/videoplayback?itag=140","type":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":"128000"}"""
    private fun response(progressive: String = combined, adaptive: String = "$avc,$aac") =
        """{"videoId":"$id","formatStreams":[$progressive],"adaptiveFormats":[$adaptive]}"""

    @Test fun prefersHigherResolutionPairWithCombinedFallback() {
        val plan = parseYoutubePlayback(response(), id)
        assertEquals(1080, plan.primary.height)
        assertEquals("$cdn/videoplayback?itag=137", plan.primary.videoUrl)
        assertEquals("$cdn/videoplayback?itag=140", plan.primary.audioUrl)
        assertEquals(360, plan.fallback?.height)
        assertNull(plan.fallback?.audioUrl)
    }

    @Test fun progressiveOnlyAndAdaptiveOnlyArePlayable() {
        assertNull(parseYoutubePlayback(response(adaptive = ""), id).primary.audioUrl)
        assertNotNull(parseYoutubePlayback(response(progressive = ""), id).primary.audioUrl)
        assertNull(parseYoutubePlayback(response(progressive = ""), id).fallback)
    }

    @Test fun rejectsMissingAudioAndUnsupportedCodecs() {
        for (json in listOf(response("", avc), response("", ""), response("", avc.replace("avc1", "av01") + ",$aac"))) {
            assertTrue(runCatching { parseYoutubePlayback(json, id) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun permitsOnlyHttpsGoogleVideoCdnUrls() {
        listOf("https://googlevideo.com.evil.test/media", "https://notgooglevideo.com/media",
            "http://rr1.googlevideo.com/media", "https://rr1.googlevideo.com:8443/media",
            "https://user:pass@rr1.googlevideo.com/media", "https://@rr1.googlevideo.com/media",
            "https://rr1.googlevideo.com:/media", "https://rr1.googlevideo.com/media#fragment",
            "//rr1.googlevideo.com/media", "/videoplayback?itag=18", "https://example.net/videoplayback",
            "file:///etc/passwd").forEach { assertNull(it, directYoutubeMediaUrl(it)) }
        val signed = "$cdn/videoplayback?x=1%2B2&sig=abc%2Fdef"
        assertEquals(signed, directYoutubeMediaUrl(signed))
        assertEquals("https://RR1.GOOGLEVIDEO.COM:443/media", directYoutubeMediaUrl("https://RR1.GOOGLEVIDEO.COM:443/media"))
        assertTrue(runCatching { parseYoutubePlayback(response(combined.replace(cdn, "https://evil.test"), ""), id) }.isFailure)
    }

    @Test fun acceptsOnlyValidatedMediaRedirects() {
        val source = "$cdn/videoplayback?itag=18"
        val destination = "https://rr2.googlevideo.com/videoplayback?sig=abc%2Fdef&x=1%2B2"
        for (status in listOf(301, 302, 303, 307, 308)) {
            assertEquals(destination, youtubeMediaRedirect(source, destination, status, 0))
        }
        assertEquals("$cdn/videoplayback?itag=22", youtubeMediaRedirect(source, "?itag=22", 302, 0))
        assertEquals("$cdn/other?sig=a%2Fb", youtubeMediaRedirect(source, "/other?sig=a%2Fb", 302, 0))
        assertEquals(destination, youtubeMediaRedirect(source, destination.removePrefix("https:"), 302, 0))
        for (location in listOf(null, "", source, "https://googlevideo.com.evil.test/media",
            "https://invidious.example.net/videoplayback", "http://rr2.googlevideo.com/media",
            "https://rr2.googlevideo.com:8443/media", "https://user@rr2.googlevideo.com/media",
            "https://rr2.googlevideo.com/media#fragment", "//evil.test/media")) {
            assertNull(location, youtubeMediaRedirect(source, location, 302, 0))
        }
        assertNull(youtubeMediaRedirect(source, destination, 403, 0))
        assertNull(youtubeMediaRedirect(source, destination, 302, MAX_YOUTUBE_MEDIA_REDIRECTS))
    }

    @Test fun forbiddenStopsAutomaticStreamFallback() {
        assertFalse(shouldTryYoutubeFallback(403, false, true))
        assertTrue(shouldTryYoutubeFallback(500, false, true))
        assertTrue(shouldTryYoutubeFallback(null, false, true))
        assertFalse(shouldTryYoutubeFallback(null, true, true))
        assertFalse(shouldTryYoutubeFallback(null, false, false))
    }

    @Test fun rejectsLiveWrongVideoAndErrorResponse() {
        listOf(response().replace("\"videoId\"", "\"liveNow\":true,\"videoId\""), response().replace(id,"zzzzzzzzzzz"),
            "{\"error\":\"unavailable\"}", "[]").forEach {
            assertTrue(runCatching { parseYoutubePlayback(it, id) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun playbackRequestsDirectStreamsWithoutArvioAuth() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(response()))
            val provider = InvidiousYoutubeProvider(server.url("/").toString())
            val playback = provider.playback(video)
            val req = server.takeRequest()
            assertEquals("/api/v1/videos/$id", req.requestUrl?.encodedPath)
            assertEquals("false", req.requestUrl?.queryParameter("local"))
            assertNull(req.getHeader("Authorization"))
            assertNotNull(playback.primary.audioUrl)
        }
    }

    @Test fun playbackRejectsRedirectsAndHttpErrors() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.net/login"))
            server.enqueue(MockResponse().setResponseCode(403))
            val provider = InvidiousYoutubeProvider(server.url("/").toString())
            listOf(302, 403).forEach { status ->
                val error = runCatching { provider.playback(video) }.exceptionOrNull()
                assertTrue(error is IOException)
                assertTrue(error?.message.orEmpty().contains(status.toString()))
            }
            assertEquals(2, server.requestCount)
        }
    }
}
