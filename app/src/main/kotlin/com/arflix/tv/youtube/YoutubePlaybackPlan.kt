package com.arflix.tv.youtube

import java.io.IOException
import java.net.URI
import java.util.Locale

/** A direct combined stream, separate video/audio pair, or live HLS manifest. Never persisted. */
data class YoutubeStream(
    val videoUrl: String, val audioUrl: String? = null, val height: Int = 0,
    val videoBytes: Long? = null, val audioBytes: Long? = null,
    val videoCodec: String = "avc1", val audioCodec: String = "mp4a",
    val hdr: Boolean = false, val isLive: Boolean = false,
    val proxyOrigin: String? = null,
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
        if (matches.isEmpty()) return null
        return chooseYoutubeCandidates(matches).copy(candidates = candidates)
    }
}

/** Prefer a higher-resolution compatible pair, or combined MP4 at the same quality. */
internal fun chooseYoutubePlayback(combined: YoutubeStream?, split: YoutubeStream?): YoutubePlayback = when {
    split != null && (combined == null || split.height > combined.height) -> YoutubePlayback(split, combined)
    combined != null -> YoutubePlayback(combined, split)
    else -> throw IOException("No compatible direct Google CDN H.264/AAC stream returned by Invidious.")
}

/** The default is deliberately the proven AVC/AAC path until a device reports more. */
data class YoutubeVideoFormat(
    val codec: String, val mime: String, val width: Int, val height: Int,
    val fps: Float = 30f, val hdr: Boolean = false, val hdrTransfer: Int? = null,
)
class YoutubeDecodeCapabilities(
    val supportsVideo: (YoutubeVideoFormat) -> Boolean,
    val supportsOpus: Boolean = false,
) {
    companion object {
        val BASELINE = YoutubeDecodeCapabilities({ it.mime == "video/avc" && !it.hdr && it.height in 0..1080 })
    }
}

private fun YoutubeStream.baseline() = (videoCodec.startsWith("avc1") || videoCodec.startsWith("avc3")) &&
    audioCodec.startsWith("mp4a") && !hdr

/** Prefer highest resolution, then HDR when admitted, then proven AVC/AAC, then combined. */
internal fun chooseYoutubeCandidates(options: List<YoutubeStream>): YoutubePlayback {
    val ordered = options.distinct().sortedWith(compareByDescending<YoutubeStream> { it.height }
        .thenByDescending { it.hdr }.thenByDescending { it.baseline() }.thenByDescending { it.audioUrl == null })
    val primary = ordered.firstOrNull() ?: throw IOException("No compatible direct Google CDN stream returned by Invidious.")
    // For an advanced stream prefer a known-good codec fallback. For ordinary AVC keep the
    // existing combined-stream fallback. Manual selection passes only same-height candidates.
    val alternatives = ordered.filterNot { it == primary }
    val fallback = alternatives.firstOrNull { it.baseline() && it.audioUrl == null }
        ?: alternatives.firstOrNull { it.baseline() } ?: alternatives.firstOrNull()
    return YoutubePlayback(primary, fallback, ordered)
}

private fun isYoutubeHlsPath(uri: URI): Boolean {
    val path = uri.rawPath.orEmpty()
    return (path.startsWith("/api/manifest/hls_variant/") || path.startsWith("/api/manifest/hls_playlist/")) &&
        path == uri.normalize().rawPath && !path.contains("%2e", ignoreCase = true)
}

/** Google HLS playlists may link to these two manifest paths on www.youtube.com. */
internal fun directYoutubeLiveUrl(value: String): String? {
    directYoutubeMediaUrl(value)?.let { return it }
    if (value.isBlank() || value.any { it.isWhitespace() || it == '\\' }) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.rawFragment != null ||
        !uri.host.equals("www.youtube.com", true) ||
        (!uri.rawAuthority.equals("www.youtube.com", true) && !uri.rawAuthority.equals("www.youtube.com:443", true)) ||
        !isYoutubeHlsPath(uri)) return null
    return value
}

/** Invidious video JSON replaces exactly the manifest.googlevideo.com origin with HOST_URL.
 * Undo only that documented rewrite on the configured origin and known HLS paths. */
internal fun youtubeLiveStream(url: String?, instanceOrigin: String? = null): YoutubePlayback {
    val direct = url?.let(::directYoutubeLiveUrl) ?: url?.let { raw ->
        val prefix = instanceOrigin?.trimEnd('/') ?: return@let null
        if (!raw.startsWith("$prefix/")) return@let null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return@let null
        if (uri.rawUserInfo != null || uri.rawFragment != null || !isYoutubeHlsPath(uri)) return@let null
        directYoutubeLiveUrl("https://manifest.googlevideo.com" + raw.removePrefix(prefix))
    } ?: throw IOException("No direct CDN live HLS manifest available")
    return YoutubePlayback(YoutubeStream(direct, isLive = true))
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
internal fun youtubeMediaRedirect(current: String, location: String?, status: Int, followed: Int, live: Boolean = false): String? {
    val validate = if (live) ::directYoutubeLiveUrl else ::directYoutubeMediaUrl
    if (status !in setOf(301, 302, 303, 307, 308) || followed >= MAX_YOUTUBE_MEDIA_REDIRECTS) return null
    if (location.isNullOrBlank() || location.any { it.isWhitespace() || it == '\\' }) return null
    if (validate(current) == null) return null
    val target = runCatching {
        // URI.resolve treats query-only references as a sibling path; retain the current path.
        if (location.startsWith("?")) current.substringBefore('?') + location
        else URI(current).resolve(URI(location)).toString()
    }.getOrNull() ?: return null
    return validate(target)?.takeUnless { it == current }
}
