package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeResumeTest {
    private val video = YoutubeVideo("aBc123_-XyZ", "Example", "Channel", 125, false)

    @Test fun legacyHistoryStartsAtBeginningAndExistingCheckpointResumes() {
        assertEquals(0L, video.resumeStartMs())
        assertEquals(0L, video.copy(resume = YoutubeResume(4_000, 125_000)).resumeStartMs())
        assertEquals(42_000L, video.copy(resume = YoutubeResume(42_000, 125_000)).resumeStartMs())
        assertEquals(0L, video.copy(resume = YoutubeResume(125_000, 125_000)).resumeStartMs())
        assertNull(validatedYoutubeResume(-1, 125_000))
        assertNull(validatedYoutubeResume(Long.MAX_VALUE, 125_000))
        assertEquals(YoutubeResume(5_000, null), validatedYoutubeResume(5_000, -1))
        assertEquals(YoutubeResume(125_000, 125_000), validatedYoutubeResume(150_000, 125_000))
    }

    @Test fun progressDeduplicatesAndOnlyNaturalCompletionResetsPosition() {
        val tracker = YoutubeCheckpointTracker(125_000)
        var history = YoutubeLibrary()
        var saves = 0
        fun sample(position: Long, ended: Boolean = false, playing: Boolean = false) {
            tracker.sample(position, 125_000, ended, playing) { resume, first ->
                history = history.checkpoint(video, resume, first)
                saves++
            }
        }
        sample(0)
        assertTrue(history.history.isEmpty())
        sample(42_000, playing = true)
        sample(42_000)
        assertEquals(1, saves)
        sample(57_000)
        sample(12_000) // backward seek
        sample(15_000, ended = true) // premature end
        assertEquals(15_000L, history.history.single().resumeStartMs())
        sample(125_000, ended = true)
        sample(125_000, ended = true) // disposal must not overwrite completion
        assertEquals(5, saves)
        assertEquals(0L, history.history.single().resumeStartMs())
        sample(5_000)
        assertEquals(5_000L, history.history.single().resumeStartMs())
        history = history.removeHistory(video.id)
        sample(15_000)
        assertTrue(history.history.isEmpty())
    }

    @Test fun checkpointOnlyChangesHistoryAndDoesNotDuplicateVideo() {
        val channel = YoutubeChannel("UC" + "A".repeat(22), "Channel")
        val base = YoutubeLibrary(subscriptions = listOf(channel), watchLater = listOf(video))
        val first = base.checkpoint(video, YoutubeResume(31_000, 125_000), true)
        val updated = first.checkpoint(video, YoutubeResume(40_000, 125_000), false)
        assertEquals(1, updated.history.size)
        assertEquals(40_000L, updated.history.single().resumeStartMs())
        assertEquals(base.subscriptions, updated.subscriptions)
        assertEquals(base.watchLater, updated.watchLater)
        assertEquals(updated, updated.checkpoint(video.copy(live = true), YoutubeResume(50_000, 125_000), true))
        assertEquals(40_000L, updated.watched(video).history.single().resumeStartMs())
    }

    @Test fun jsonRoundTripKeepsResumeOnlyInHistory() {
        val saved = video.copy(resume = YoutubeResume(42_000, 125_000))
        val lib = YoutubeLibrary(history = listOf(saved), watchLater = listOf(saved),
            playlists = listOf(YoutubePlaylist("playlist", "Saved", listOf(saved))))
        val json = encodeYoutubeLibrary(lib)
        val result = decodeYoutubeLibrary(json)
        assertEquals(saved, result.history.single())
        assertNull(result.watchLater.single().resume)
        assertNull(result.playlists.single().videos.single().resume)
        assertEquals(video, decodeYoutubeLibrary(encodeYoutubeLibrary(YoutubeLibrary(history = listOf(video)))).history.single())
        assertNull(decodeYoutubeLibrary(json.replace("42000", "-1")).history.single().resume)
    }
}
