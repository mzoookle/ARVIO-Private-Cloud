package com.arflix.tv.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeSponsorTimelineTest {
    @Test fun separateCategoriesKeepTheirRangesAndColors() {
        val sponsor = YoutubeSponsorSegment(1000, 2000, category = "sponsor")
        val music = YoutubeSponsorSegment(3000, 4000, category = "music_offtopic")
        val bands = sponsorTimelineBands(listOf(music, sponsor), setOf(music))
        assertEquals(listOf(YoutubeSponsorBand(1000, 2000, listOf("sponsor" to false)),
            YoutubeSponsorBand(3000, 4000, listOf("music_offtopic" to true))), bands)
    }
    @Test fun overlapsKeepBothCategoriesButSkipWindowsRemainMerged() {
        val sponsor = YoutubeSponsorSegment(1000, 3000, category = "sponsor")
        val music = YoutubeSponsorSegment(2000, 4000, category = "music_offtopic")
        val segments = listOf(sponsor, music)
        val bands = sponsorTimelineBands(segments, setOf(sponsor))
        assertEquals(3, bands.size)
        assertEquals(listOf("music_offtopic" to false, "sponsor" to true), bands[1].colors)
        assertEquals(listOf(YoutubeSponsorWindow(1000, 4000)), sponsorWindows(segments, 5000))
    }
    @Test fun duplicatesDoNotDrawDuplicateLanesAndEmptyClears() {
        val sponsor = YoutubeSponsorSegment(1000, 2000, category = "sponsor")
        assertEquals(listOf("sponsor" to false), sponsorTimelineBands(listOf(sponsor, sponsor), emptySet()).single().colors)
        assertTrue(sponsorTimelineBands(emptyList(), emptySet()).isEmpty())
    }
}
