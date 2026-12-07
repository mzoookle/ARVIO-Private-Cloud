package com.arflix.tv.youtube

/** Visual-only partition of validated segments. Skip windows remain independently merged. */
internal data class YoutubeSponsorBand(val startMs: Long, val endMs: Long, val colors: List<Pair<String, Boolean>>)

internal fun sponsorTimelineBands(segments: List<YoutubeSponsorSegment>, skipped: Set<YoutubeSponsorSegment>): List<YoutubeSponsorBand> {
    val edges = segments.flatMap { listOf(it.startMs, it.endMs) }.distinct().sorted()
    return edges.zipWithNext().mapNotNull { (start, end) ->
        val active = segments.filter { it.startMs < end && it.endMs > start }
        if (active.isEmpty() || end <= start) null else YoutubeSponsorBand(start, end,
            active.groupBy { it.category }.toSortedMap().map { (category, items) -> category to items.all { it in skipped } })
    }
}
