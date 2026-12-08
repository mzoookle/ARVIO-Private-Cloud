package com.arflix.tv.ui.screens.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YoutubeDefaultQualityTest {
    @Test fun autoAndUnavailable() {
        assertNull(chooseYoutubeDefaultQuality(null, listOf(720, 1080)))
        assertNull(chooseYoutubeDefaultQuality(480, listOf(720, 1080)))
        assertNull(chooseYoutubeDefaultQuality(1080, emptyList()))
    }
    @Test fun preferredOrLower() {
        assertEquals(1080, chooseYoutubeDefaultQuality(1080, listOf(720, 1080, 2160)))
        assertEquals(720, chooseYoutubeDefaultQuality(1080, listOf(360, 720, 2160)))
    }
}
