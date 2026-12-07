package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeExtendedPlaybackTest {
    private val id = "aBc123_-XyZ"
    private val instance = "https://invidious.example.net"
    private val cdn = "https://rr1.googlevideo.com"
    private val path = "/api/manifest/hls_variant/expire/123/sig/a%2Fb/index.m3u8?x=1%2B2"
    private val liveJson = """{"videoId":"$id","liveNow":true,"hlsUrl":"$instance$path"}"""
    private val vodJson = """{
        "videoId":"$id",
        "formatStreams":[{"url":"$cdn/video?itag=18","type":"video/mp4; codecs=\"avc1, mp4a\"","qualityLabel":"360p","clen":"80"}],
        "adaptiveFormats":[
            {"url":"$cdn/video?itag=137","type":"video/mp4; codecs=\"avc1.640028\"","qualityLabel":"1080p","clen":"100"},
            {"url":"$cdn/video?itag=271","type":"video/webm; codecs=\"vp09.00.50.08\"","qualityLabel":"1440p60","size":"2560x1440","clen":"200"},
            {"url":"$cdn/video?itag=401","type":"video/mp4; codecs=\"av01.0.12M.08\"","qualityLabel":"2160p","size":"3840x2160","clen":"300"},
            {"url":"$cdn/video?itag=337","type":"video/webm; codecs=\"vp09.02.51.10.01.09.16.09.00\"","qualityLabel":"2160p HDR","size":"3840x2160","clen":"400"},
            {"url":"$cdn/audio?itag=140","type":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":128000,"clen":"30"},
            {"url":"$cdn/audio?itag=251","type":"audio/webm; codecs=\"opus\"","bitrate":160000,"clen":"40"}
        ]
    }"""

    @Test fun baselineStillFiltersAdvancedFormats() {
        val plan = parseYoutubePlayback(vodJson, id)
        assertEquals(listOf(1080, 360), plan.qualities)
        assertEquals(1080, plan.primary.height)
        assertEquals(360, plan.fallback?.height)
    }
    @Test fun advancedCapabilitiesExposeAvailableQualityAndPreserveLengths() {
        val seen = mutableListOf<YoutubeVideoFormat>()
        val plan = parseYoutubePlayback(vodJson, id, YoutubeDecodeCapabilities({ seen.add(it); !it.hdr }, true))
        assertEquals(listOf(2160, 1440, 1080, 360), plan.qualities)
        assertTrue(plan.primary.videoCodec.startsWith("av01"))
        assertEquals(300L, plan.primary.videoBytes)
        assertTrue(plan.candidates.any { it.audioCodec == "opus" && it.audioBytes == 40L })
        assertTrue(seen.any { it.height == 1440 && it.fps == 60f && it.width == 2560 })
        assertEquals(360, plan.fallback?.height)
        assertTrue(plan.atQuality(1440)?.primary?.videoCodec?.startsWith("vp09") == true)
        assertTrue(plan.atQuality(1440)?.fallback?.height == 1440)
    }
    @Test fun hdrRequiresAdmissionAndCarriesTransfer() {
        val plan = parseYoutubePlayback(vodJson, id, YoutubeDecodeCapabilities({ !it.hdr || it.hdrTransfer == 16 }, true))
        assertTrue(plan.primary.hdr)
        assertTrue(plan.primary.videoCodec.startsWith("vp09"))
    }
    @Test fun opusCanBeTheOnlyAudioWhenSupported() {
        val json = """{"videoId":"$id","adaptiveFormats":[{"url":"$cdn/v","type":"video/webm; codecs=\"vp9\"","resolution":"720p"},{"url":"$cdn/a","type":"audio/webm; codecs=\"opus\""}]}"""
        val plan = parseYoutubePlayback(json, id, YoutubeDecodeCapabilities({ true }, true))
        assertEquals("opus", plan.primary.audioCodec)
        assertTrue(runCatching { parseYoutubePlayback(json, id, YoutubeDecodeCapabilities({ true }, false)) }.isFailure)
    }
    @Test fun rewritesOnlyKnownInstanceManifestAndPreservesSignedPath() {
        val plan = parseYoutubePlayback(liveJson, id, instanceOrigin = instance)
        assertTrue(plan.primary.isLive)
        assertEquals("https://manifest.googlevideo.com$path", plan.primary.videoUrl)
        assertTrue(plan.qualities.isEmpty())
        assertTrue(runCatching { parseYoutubePlayback(liveJson, id, instanceOrigin = "https://other.example.net") }.isFailure)
    }
    @Test fun liveManifestPolicyDoesNotRelaxVodOrAllowOtherHosts() {
        val google = "https://manifest.googlevideo.com$path"
        val youtube = "https://www.youtube.com/api/manifest/hls_playlist/signed/index.m3u8"
        assertEquals(youtube, directYoutubeLiveUrl(youtube))
        assertNull(directYoutubeMediaUrl(youtube))
        assertEquals(youtube, youtubeMediaRedirect(google, youtube, 302, 0, live = true))
        assertNull(youtubeMediaRedirect(google, youtube, 302, 0))
        listOf("https://www.youtube.com/watch?v=$id", "http://www.youtube.com$path", "https://www.youtube.com.evil.test$path",
            "https://www.youtube.com/api/manifest/hls_playlist/../watch", "https://www.youtube.com/api/manifest/hls_playlist/%2e%2e/watch",
            "https://evil.test$path", "https://user@www.youtube.com$path", "https://www.youtube.com:8443$path").forEach {
            assertNull(it, directYoutubeLiveUrl(it))
        }
        assertTrue(runCatching { youtubeLiveStream("$instance/watch?v=$id", instance) }.isFailure)
        assertFalse(shouldTryYoutubeFallback(403, false, true))
    }
}
