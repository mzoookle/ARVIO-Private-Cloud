package com.arflix.tv.youtube

import java.io.IOException
import java.net.URI
import java.util.Locale

/** A combined MP4, or an H.264 video and AAC audio pair. Never persisted. */
data class YoutubeStream(
    val videoUrl: String, val audioUrl: String? = null, val height: Int = 0,
    val videoBytes: Long? = null, val audioBytes: Long? = null,
)
data class YoutubePlayback(
    val primary: YoutubeStream, val fallback: YoutubeStream? = null,
    val candidates: List<YoutubeStream> = listOfNotNull(primary, fallback),
) {
    /** Only advertise resolutions the resolver actually returned. Unknown height stays Auto-only. */
    val qualities: List<Int> get() = candidates.map { it.height }.filter { it > 0 }.distinct().sortedDescending()

    /** Manual quality never silently falls back to a different resolution. */
    fun atQuality(height: Int?): YoutubePlayback? {
        if (height == null) return this
        val matches = candidates.filter { it.height == height }
        val combined = matches.firstOrNull { it.audioUrl == null }
        val split = matches.firstOrNull { it.audioUrl != null }
        if (combined == null && split == null) return null
        return chooseYoutubePlayback(combined, split).copy(candidates = candidates)
    }
}

/** Prefer a higher-resolution compatible pair, or combined MP4 at the same quality. */
internal fun chooseYoutubePlayback(combined: YoutubeStream?, split: YoutubeStream?): YoutubePlayback = when {
    split != null && (combined == null || split.height > combined.height) -> YoutubePlayback(split, combined)
    combined != null -> YoutubePlayback(combined, split)
    else -> throw IOException("No compatible direct Google CDN H.264/AAC stream returned by Invidious.")
}

/** Accept only absolute HTTPS Google video CDN URLs. Keep signed parameters unchanged. */
internal fun directYoutubeMediaUrl(value: String): String? {
    if (value.isBlank() || value.any { it.isWhitespace() || it == '\\' }) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null || uri.rawFragment != null ||
        (uri.port != -1 && uri.port != 443) ||
        (host != "googlevideo.com" && !host.endsWith(".googlevideo.com"))) return null
    // Reject ambiguous or malformed authorities, including empty user info and empty ports.
    if (!uri.rawAuthority.equals(host, ignoreCase = true) &&
        !uri.rawAuthority.equals("$host:443", ignoreCase = true)) return null
    return value
}

/** A rejected CDN request requires a user decision, not another automatic stream attempt. */
internal fun shouldTryYoutubeFallback(httpStatus: Int?, fallbackUsed: Boolean, hasFallback: Boolean): Boolean =
    httpStatus != 403 && !fallbackUsed && hasFallback


internal const val MAX_YOUTUBE_MEDIA_REDIRECTS = 5

/** Resolve a media redirect without relaxing the original HTTPS CDN allowlist. */
internal fun youtubeMediaRedirect(current: String, location: String?, status: Int, followed: Int): String? {
    if (status !in setOf(301, 302, 303, 307, 308) || followed >= MAX_YOUTUBE_MEDIA_REDIRECTS) return null
    if (location.isNullOrBlank() || location.any { it.isWhitespace() || it == '\\' }) return null
    if (directYoutubeMediaUrl(current) == null) return null
    val target = runCatching {
        // URI.resolve treats query-only references as a sibling path; retain the current path.
        if (location.startsWith("?")) current.substringBefore('?') + location
        else URI(current).resolve(URI(location)).toString()
    }.getOrNull() ?: return null
    return directYoutubeMediaUrl(target)?.takeUnless { it == current }
}
