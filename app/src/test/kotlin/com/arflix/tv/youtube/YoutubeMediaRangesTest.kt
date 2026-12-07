package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeMediaRangesTest {
    private val url = "https://rr1.googlevideo.com/videoplayback?sig=a%2Fb&clen=27"
    @Test fun preservesEncodedSignatureAndAppendsRange() {
        val plan = requireNotNull(YoutubeMediaRanges.create(url, 27))
        assertEquals(27L, plan.size)
        assertEquals("$url&range=5-12", plan.request(5,8))
    }
    @Test fun declaredLengthWorksWithoutClen() {
        val raw = url.substringBefore("&clen")
        assertEquals("$raw&range=0-7", YoutubeMediaRanges.create(raw, 27)?.request(0,8))
        assertNull(YoutubeMediaRanges.create(raw, null))
    }
    @Test fun rejectsUnsafeOrAmbiguousPlans() {
        for (raw in listOf("$url&range=0-5", "$url&%72ange=0-5", "$url&sparams=clen%2Crange", "$url&lsparams=range", "$url&clen=27", url.replace("clen=27","clen=0"), url.replace("googlevideo.com", "googlevideo.com.evil.test"), url.replace("https:","http:"))) {
            assertNull(raw, YoutubeMediaRanges.create(raw, 27))
        }
        assertNull(YoutubeMediaRanges.create(url, 28))
    }
    @Test fun cursorKeepsLogicalLengthAndShortTail() {
        val cursor = YoutubeRangeCursor(5, 16, 8)
        assertEquals(11L, cursor.remaining); assertEquals(8L, cursor.nextLength)
        cursor.advance(6); assertEquals(11L, cursor.position); assertEquals(5L, cursor.nextLength)
        cursor.advance(5); assertEquals(0L, cursor.remaining)
        assertTrue(runCatching { cursor.advance(1) }.isFailure)
    }
}
