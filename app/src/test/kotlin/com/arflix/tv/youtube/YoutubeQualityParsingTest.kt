package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeQualityParsingTest {
    @Test fun resolverKeepsAllCompatibleResolutionsAndLengths() {
        val id = "aBc123_-XyZ"
        val json = """{
            "videoId":"$id",
            "formatStreams":[
                {"url":"https://a.googlevideo.com/video?itag=18","type":"video/mp4; codecs=\"avc1, mp4a\"","qualityLabel":"360p","clen":"80"}
            ],
            "adaptiveFormats":[
                {"url":"https://a.googlevideo.com/video?itag=135","type":"video/mp4; codecs=\"avc1\"","resolution":"480p","clen":"100"},
                {"url":"https://a.googlevideo.com/video?itag=137","type":"video/mp4; codecs=\"avc1\"","resolution":"1080p","clen":"200"},
                {"url":"https://a.googlevideo.com/video?itag=999","type":"video/mp4; codecs=\"avc1\"","resolution":"2160p"},
                {"url":"https://a.googlevideo.com/video?itag=244","type":"video/webm; codecs=\"vp9\"","resolution":"720p"},
                {"url":"https://evil.example/video","type":"video/mp4; codecs=\"avc1\"","resolution":"240p"},
                {"url":"https://a.googlevideo.com/audio?itag=140","type":"audio/mp4; codecs=\"mp4a\"","bitrate":128000,"clen":"30"}
            ]
        }"""
        val plan = parseYoutubePlayback(json, id)
        assertEquals(listOf(1080, 480, 360), plan.qualities)
        assertEquals(1080, plan.primary.height)
        assertEquals(360, plan.fallback?.height)
        assertEquals(100L, plan.atQuality(480)?.primary?.videoBytes)
        assertEquals(30L, plan.atQuality(480)?.primary?.audioBytes)
        assertNull(plan.atQuality(360)?.primary?.audioUrl)
        assertNull(plan.atQuality(2160))
    }
}
