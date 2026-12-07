package com.arflix.tv.youtube

/** Native history only. No stream URLs or credentials are persisted. */
data class YoutubeResume(val positionMs: Long, val durationMs: Long?)

internal const val YOUTUBE_CHECKPOINT_INTERVAL_MS = 15_000L
private const val MAX_RESUME_MS = 7L * 24 * 60 * 60 * 1000

internal fun validatedYoutubeResume(positionMs: Long?, durationMs: Long?): YoutubeResume? {
    if (positionMs == null || positionMs !in 0..MAX_RESUME_MS) return null
    val duration = durationMs?.takeIf { it in 1..MAX_RESUME_MS }
    return YoutubeResume(duration?.let { positionMs.coerceAtMost(it) } ?: positionMs, duration)
}

internal fun YoutubeVideo.resumeStartMs(): Long = resume?.let { saved ->
    val valid = validatedYoutubeResume(saved.positionMs, saved.durationMs) ?: return 0L
    if (valid.positionMs < 5_000L || (valid.durationMs != null && valid.positionMs >= valid.durationMs)) 0L
    else valid.positionMs
} ?: 0L

/** One tracker per video dialog, surviving player replacement on quality changes and retry. */
internal class YoutubeCheckpointTracker(private val metadataDurationMs: Long?) {
    private var last: YoutubeResume? = null
    private var started = false

    fun sample(positionMs: Long, playerDurationMs: Long, ended: Boolean, allowStart: Boolean,
               emit: (YoutubeResume, Boolean) -> Unit) {
        if (!started && !allowStart) return
        val duration = playerDurationMs.takeIf { it > 0 } ?: metadataDurationMs
        // An early/truncated end is not proof that the whole video completed.
        val complete = ended && duration != null && duration > 0 && positionMs >= (duration - 1_000L).coerceAtLeast(0L)
        val next = validatedYoutubeResume(if (complete) 0L else positionMs, duration) ?: return
        if (next == last) return
        val first = !started
        started = true
        last = next
        emit(next, first)
    }
}
