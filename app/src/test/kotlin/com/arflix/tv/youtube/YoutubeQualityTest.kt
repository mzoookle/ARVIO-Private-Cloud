package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeQualityTest {
    private val low = YoutubeStream("https://a.googlevideo.com/video?itag=18", height = 360, videoBytes = 80L)
    private val mid = YoutubeStream("https://a.googlevideo.com/video?itag=22", height = 720, videoBytes = 120L)
    private val high = YoutubeStream("https://a.googlevideo.com/video?itag=137", "https://a.googlevideo.com/audio?itag=140", 1080, 200L, 30L)
    private val midSplit = high.copy(height = 720)
    private val unknown = low.copy(height = 0)
    private val plan = chooseYoutubePlayback(mid, high).copy(candidates = listOf(low, mid, high, midSplit, unknown))

    @Test fun availableResolutionsAreUniqueAndDescending() {
        assertEquals(listOf(1080, 720, 360), plan.qualities)
    }
    @Test fun automaticRetainsOriginalPrimaryAndFallback() {
        assertEquals(plan, plan.atQuality(null))
        assertEquals(high, plan.primary)
        assertEquals(mid, plan.fallback)
    }
    @Test fun manualSelectionRetainsExactUrlsAndLengths() {
        assertEquals(low, plan.atQuality(360)?.primary)
        assertEquals(high, plan.atQuality(1080)?.primary)
        assertEquals(30L, plan.atQuality(1080)?.primary?.audioBytes)
    }
    @Test fun manualFallbackNeverChangesResolution() {
        assertEquals(mid, plan.atQuality(720)?.primary)
        assertEquals(midSplit, plan.atQuality(720)?.fallback)
        assertNull(plan.atQuality(360)?.fallback)
        assertNull(plan.atQuality(1080)?.fallback)
    }
    @Test fun missingResolutionIsNotFabricated() {
        assertNull(plan.atQuality(480))
        assertNull(plan.atQuality(2160))
    }
    @Test fun manualChoiceStillEnforcesForbiddenFallbackRule() {
        assertTrue(!shouldTryYoutubeFallback(403, false, plan.atQuality(720)?.fallback != null))
        assertTrue(shouldTryYoutubeFallback(500, false, plan.atQuality(720)?.fallback != null))
    }
    @Test fun manualChoiceRetainsAvailableCandidates() {
        assertEquals(plan.qualities, plan.atQuality(360)?.qualities)
    }
}
