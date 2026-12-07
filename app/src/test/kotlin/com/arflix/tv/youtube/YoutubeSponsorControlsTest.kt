package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeSponsorControlsTest {
    private val windows = listOf(YoutubeSponsorWindow(1000, 5000), YoutubeSponsorWindow(8000, 10000))

    @Test fun undoReturnsToActualSkipPositionAndDoesNotRearm() {
        val tracker = YoutubeSponsorSkipTracker()
        assertEquals(YoutubeSponsorSkip(windows[0], 2100), tracker.skip(2100, windows, true))
        assertEquals(2100L, tracker.undo(20000))
        assertNull(tracker.lastSkip)
        assertNull(tracker.skip(2100, windows, true))
        assertNull(tracker.undo(20000))
        assertTrue(tracker.wasSkipped(windows[0]))
    }

    @Test fun manualSkipStillWorksAfterUndoOrRewind() {
        val tracker = YoutubeSponsorSkipTracker()
        tracker.skip(2000, windows, true)
        tracker.undo(20000)
        assertEquals(5000L, tracker.skip(3000, windows, false)?.window?.endMs)
        assertEquals(3000L, tracker.undo(20000))
        assertEquals(10000L, tracker.skip(9000, windows, true)?.window?.endMs)
        assertEquals(9000L, tracker.undo(20000))
    }

    @Test fun onlyLatestSkipCanBeUndoneAndInvalidDurationIsRejected() {
        val tracker = YoutubeSponsorSkipTracker()
        tracker.skip(2000, windows, true)
        tracker.skip(9000, windows, true)
        assertEquals(9000L, tracker.undo(20000))
        assertNull(tracker.undo(20000))
        tracker.skip(9000, windows, false)
        assertNull(tracker.undo(8000))
    }

    @Test fun markerValidationRetainsCategoryAndClampsTail() {
        val segments = listOf(
            YoutubeSponsorSegment(1000, 5000, 20000, "intro"),
            YoutubeSponsorSegment(4000, 8000, 20000, "sponsor"),
            YoutubeSponsorSegment(18000, 20500, 20000, "outro"),
            YoutubeSponsorSegment(100, 500, 10000, "selfpromo"),
            YoutubeSponsorSegment(20000, 21000, 20000, "preview")
        )
        assertEquals(listOf("intro", "sponsor", "outro"), sponsorMarkers(segments, 20000).map { it.category })
        assertEquals(20000L, sponsorMarkers(segments, 20000).last().endMs)
        assertEquals(listOf(YoutubeSponsorWindow(1000, 8000), YoutubeSponsorWindow(18000, 20000)), sponsorWindows(segments, 20000))
        assertTrue(sponsorMarkers(segments, -1).isEmpty())
    }

    @Test fun qualityDurationRoundingDoesNotRearmSkippedWindow() {
        val tracker = YoutubeSponsorSkipTracker()
        val initial = listOf(YoutubeSponsorWindow(18000, 20000))
        assertEquals(20000L, tracker.nextTarget(19000, initial))
        assertNull(tracker.nextTarget(19000, listOf(YoutubeSponsorWindow(18000, 19999))))
        assertEquals(19000L, tracker.undo(19999))
    }
}
