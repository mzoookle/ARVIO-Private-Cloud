package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeSponsorBlockTest {
    @Test fun hashPrefixIsStable() {
        assertEquals("3cce", sponsorHashPrefix("eQ_8F4nzyiw"))
        assertTrue(runCatching { sponsorHashPrefix("invalid") }.isFailure)
    }

    @Test fun acceptsOnlyHttpsOrigins() {
        assertEquals("https://sb.example.net", normalizeSponsorOrigin("https://sb.example.net/"))
        for (url in listOf("http://sb.example.net", "https://sb.example.net/api", "https://user@sb.example.net", "https://sb.example.net?x=1")) assertNull(normalizeSponsorOrigin(url))
    }

    @Test fun exactVideoAndSkipCategoryOnly() {
        val json = """[
            {"videoID":"aaaaaaaaaaa","segments":[{"category":"sponsor","actionType":"skip","segment":[1,9]}]},
            {"videoID":"eQ_8F4nzyiw","segments":[
                {"category":"sponsor","actionType":"skip","segment":[5.25,12.5],"videoDuration":100},
                {"category":"sponsor","actionType":"mute","segment":[15,20]},
                {"category":"intro","actionType":"skip","segment":[0,5]},
                {"category":"sponsor","actionType":"skip","segment":[-1,2]},
                {"category":"sponsor","actionType":"skip","segment":[20,10]},
                {"category":"sponsor","actionType":"skip","segment":["1",5]},
                {"category":"sponsor","actionType":"skip","segment":[1,5],"videoDuration":"bad"}
            ]}
        ]"""
        assertEquals(listOf(YoutubeSponsorSegment(5250, 12500, 100000)), parseSponsorSegments(json, "eQ_8F4nzyiw"))
        assertTrue(parseSponsorSegments(json, "bbbbbbbbbbb").isEmpty())
        assertTrue(runCatching { parseSponsorSegments("{}", "eQ_8F4nzyiw") }.isFailure)
    }

    @Test fun rejectsStaleAndOutOfBoundsIntervalsAndMergesOverlap() {
        val windows = sponsorWindows(listOf(
            YoutubeSponsorSegment(1000, 5000), YoutubeSponsorSegment(4000, 8000, 20000),
            YoutubeSponsorSegment(11000, 13000, 12000), YoutubeSponsorSegment(15000, 25000),
            YoutubeSponsorSegment(18000, 20500, 20000)
        ), 20000)
        assertEquals(listOf(YoutubeSponsorWindow(1000, 8000), YoutubeSponsorWindow(18000, 20000)), windows)
    }

    @Test fun skipOnceAcrossQualitySwitchAndBackwardSeek() {
        val tracker = YoutubeSponsorSkipTracker()
        val windows = listOf(YoutubeSponsorWindow(1000, 5000), YoutubeSponsorWindow(8000, 10000))
        assertNull(tracker.nextTarget(999, windows))
        assertEquals(5000L, tracker.nextTarget(1000, windows))
        assertNull(tracker.nextTarget(1000, windows))
        assertNull(tracker.nextTarget(5000, windows))
        assertEquals(10000L, tracker.nextTarget(9000, windows))
        assertEquals(5000L, YoutubeSponsorSkipTracker().nextTarget(2000, windows))
    }
    @Test fun selectedCategoriesAreFilteredAndCanonical() {
        assertEquals(listOf("sponsor", "intro"), canonicalSponsorCategories(listOf("intro", "invalid", "sponsor", "intro")).toList())
        val json = """[{"videoID":"eQ_8F4nzyiw","segments":[
            {"category":"sponsor","actionType":"skip","segment":[1,2]},
            {"category":"intro","actionType":"skip","segment":[3,4]},
            {"category":"intro","actionType":"mute","segment":[5,6]}
        ]}]"""
        assertEquals(listOf(YoutubeSponsorSegment(3000,4000, category = "intro")), parseSponsorSegments(json,"eQ_8F4nzyiw",setOf("intro")))
        assertTrue(parseSponsorSegments(json,"eQ_8F4nzyiw",emptySet()).isEmpty())
    }

    @Test fun profileCategoryFieldDoesNotAlterLibraryAndPreservesExplicitEmpty() {
        val original = YoutubeLibrary(history = listOf(YoutubeVideo("eQ_8F4nzyiw", "Title", "Channel", 100, false)))
        val field = YoutubeCloudField.SPONSOR_CATEGORIES
        val updated = field.applyTo(original, YoutubeLibrary(sponsorCategories = emptySet()))
        assertEquals(original.history, updated.history)
        assertEquals(emptySet<String>(), field.slice(updated).sponsorCategories)
        assertNull(field.slice(original).sponsorCategories)
        assertEquals(emptySet<String>(), decodeYoutubeLibrary(encodeYoutubeLibrary(updated)).sponsorCategories)
        assertNull(decodeYoutubeLibrary(encodeYoutubeLibrary(original)).sponsorCategories)
    }
}
