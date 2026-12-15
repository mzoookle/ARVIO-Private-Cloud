package com.arflix.tv.youtube

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeTransportTest {
    private val origin = "https://youtube.example.net"
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val id = "aBc123_-XyZ"
    private val signed = "$origin/videoplayback?df=opaque_Grant-123"
    private fun response(url: String = signed) = """{"videoId":"$id","formatStreams":[{"url":"$url","type":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","qualityLabel":"360p"}]}"""

    @Test fun acceptsOnlyOriginBoundSignedPlayback() {
        assertEquals(signed, directfinYoutubeMediaUrl(signed, origin))
        assertEquals(signed, directfinYoutubeMediaUrl(signed, "$origin:443"))
        listOf("http://youtube.example.net/videoplayback?df=x", "https://evil.test/videoplayback?df=x",
            "$origin:8443/videoplayback?df=x", "$origin/api/v1/videos/$id?df=x", "$origin/videoplayback?df=x&df=y",
            "$origin/videoplayback?df=x&range=0-1", "$origin/videoplayback?df=", "$origin/videoplayback?df=x#fragment",
            "$origin/%76ideoplayback?df=x", "https://user@youtube.example.net/videoplayback?df=x",
            "https://youtube.example.net:/videoplayback?df=x", "https://rr1.googlevideo.com/videoplayback?df=x",
            "/videoplayback?df=x").forEach { assertNull(it, directfinYoutubeMediaUrl(it, origin)) }
        assertNull(directfinYoutubeMediaUrl(signed, "$origin/path"))
        assertNull(directfinYoutubeMediaUrl(signed, "http://youtube.example.net"))
    }

    @Test fun keyIsBoundToExplicitHttpsMetadataOrigin() {
        val connection = DirectfinYoutubeConnection(origin, key)
        val request = connection.metadataRequest(requireNotNull("$origin/api/v1/search?q=linux".toHttpUrlOrNull()))
        assertEquals(key, request.header("X-Directfin-API-Key"))
        assertNull(request.header("Authorization"))
        assertNull(request.header("Cookie"))
        assertFalse(request.url.toString().contains(key))
        assertFalse(connection.toString().contains(key))
        assertEquals(key, connection.thumbnailRequest(id).header("X-Directfin-API-Key"))
        assertTrue(runCatching { DirectfinYoutubeConnection("http://youtube.example.net", key) }.isFailure)
        assertTrue(runCatching { DirectfinYoutubeConnection(origin, "bad") }.isFailure)
        assertTrue(runCatching { connection.metadataRequest(requireNotNull("https://evil.test/api/v1/search".toHttpUrlOrNull())) }.isFailure)
        assertTrue(runCatching { connection.metadataRequest(requireNotNull(signed.toHttpUrlOrNull())) }.isFailure)
    }

    @Test fun proxyPlaybackDoesNotRelaxExistingCdnMode() {
        val plan = parseYoutubePlayback(response(), id, directfinOrigin = origin)
        assertEquals(signed, plan.primary.videoUrl)
        assertEquals(origin, plan.primary.proxyOrigin)
        assertNull(plan.primary.audioUrl)
        assertTrue(runCatching { parseYoutubePlayback(response(), id) }.isFailure)
        val cdn = "https://rr1.googlevideo.com/videoplayback?itag=18"
        assertNull(parseYoutubePlayback(response(cdn), id).primary.proxyOrigin)
        assertTrue(runCatching { parseYoutubePlayback(response(cdn), id, directfinOrigin = origin) }.isFailure)
        val live = response().replace("\"videoId\"", "\"liveNow\":true,\"videoId\"")
        assertTrue(runCatching { parseYoutubePlayback(live, id, directfinOrigin = origin) }.isFailure)
    }

    @Test fun splitStreamsRemainOnDirectfin() {
        val video = "$origin/videoplayback?df=video_grant"
        val audio = "$origin/videoplayback?df=audio_grant"
        val json = """{"videoId":"$id","adaptiveFormats":[{"url":"$video","type":"video/mp4; codecs=\"avc1.640028\"","qualityLabel":"1080p"},{"url":"$audio","type":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":"128000"}]}"""
        val plan = parseYoutubePlayback(json, id, directfinOrigin = origin)
        assertEquals(video, plan.primary.videoUrl)
        assertEquals(audio, plan.primary.audioUrl)
        assertEquals(1080, plan.primary.height)
        assertEquals(origin, plan.primary.proxyOrigin)
        assertTrue(runCatching { parseYoutubePlayback(json.replace(audio, "https://evil.test/videoplayback?df=x"), id, directfinOrigin = origin) }.isFailure)
    }

    @Test fun reservedLocalIdentifiersAreRecognized() {
        assertTrue(directfinLocalVideo("df12345678B"))
        assertTrue(directfinLocalChannel("UCdf1234567890123456789B"))
        assertFalse(directfinLocalVideo(id))
        assertFalse(directfinLocalChannel("UC" + "a".repeat(22)))
    }
}
