package com.arflix.tv.youtube

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToLong

internal val youtubeSponsorCategories = listOf("sponsor", "selfpromo", "interaction", "intro", "outro", "preview", "filler", "music_offtopic")
internal val defaultYoutubeSponsorCategories = setOf("sponsor")
internal fun canonicalSponsorCategories(values: Iterable<String>): Set<String> =
    youtubeSponsorCategories.filter { it in values }.toSet()

/** Only explicitly selected categories with skip action are eligible. */
internal data class YoutubeSponsorSegment(val startMs: Long, val endMs: Long, val submittedDurationMs: Long? = null, val category: String = "sponsor")
internal data class YoutubeSponsorWindow(val startMs: Long, val endMs: Long)

internal fun sponsorHashPrefix(videoId: String): String {
    require(Regex("^[A-Za-z0-9_-]{11}$").matches(videoId))
    return MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.US_ASCII))
        .take(2).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

internal fun sponsorMillis(seconds: Double): Long? = seconds.takeIf { it.isFinite() && it >= 0 && it <= Int.MAX_VALUE.toDouble() }
    ?.let { (it * 1000.0).roundToLong() }

/** Validate against the actual duration before showing markers or seeking. */
internal fun sponsorMarkers(segments: List<YoutubeSponsorSegment>, durationMs: Long): List<YoutubeSponsorSegment> {
    if (durationMs <= 0) return emptyList()
    return segments.asSequence().filter {
        it.startMs >= 0 && it.endMs > it.startMs && it.startMs < durationMs &&
            it.endMs - durationMs <= 1000L &&
            (it.submittedDurationMs == null || it.submittedDurationMs > 0 &&
                abs(it.submittedDurationMs - durationMs) <= 2000L)
    }.map { it.copy(endMs = minOf(it.endMs, durationMs)) }.distinct().sortedBy { it.startMs }.toList()
}

internal fun sponsorWindows(segments: List<YoutubeSponsorSegment>, durationMs: Long): List<YoutubeSponsorWindow> {
    val result = mutableListOf<YoutubeSponsorWindow>()
    val sorted = sponsorMarkers(segments, durationMs).map { YoutubeSponsorWindow(it.startMs, it.endMs) }
    for (window in sorted) {
        val previous = result.lastOrNull()
        if (previous != null && window.startMs <= previous.endMs) {
            result[result.lastIndex] = previous.copy(endMs = maxOf(previous.endMs, window.endMs))
        } else result.add(window)
    }
    return result
}

/** Kept for the whole dialog, not individual quality surfaces. Undo or a manual
 * rewind never re-arms automatic skipping; manual skip remains available. */
internal data class YoutubeSponsorSkip(val window: YoutubeSponsorWindow, val fromMs: Long)

internal class YoutubeSponsorSkipTracker {
    private val skippedStarts = mutableSetOf<Long>()
    var lastSkip: YoutubeSponsorSkip? = null
        private set

    fun activeWindow(positionMs: Long, windows: List<YoutubeSponsorWindow>): YoutubeSponsorWindow? =
        windows.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }

    fun wasSkipped(window: YoutubeSponsorWindow): Boolean = window.startMs in skippedStarts

    fun skip(positionMs: Long, windows: List<YoutubeSponsorWindow>, automatic: Boolean): YoutubeSponsorSkip? {
        val active = activeWindow(positionMs, windows) ?: return null
        if (automatic && wasSkipped(active)) return null
        skippedStarts.add(active.startMs)
        return YoutubeSponsorSkip(active, positionMs).also { lastSkip = it }
    }

    fun nextTarget(positionMs: Long, windows: List<YoutubeSponsorWindow>): Long? =
        skip(positionMs, windows, automatic = true)?.window?.endMs

    fun undo(durationMs: Long): Long? {
        val skip = lastSkip ?: return null
        lastSkip = null
        return skip.fromMs.takeIf { it >= 0L && it < durationMs }
    }
}
