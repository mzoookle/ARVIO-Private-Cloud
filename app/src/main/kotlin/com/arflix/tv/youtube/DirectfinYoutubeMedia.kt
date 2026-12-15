package com.arflix.tv.youtube

import java.net.URI

private val directfinGrantQuery = Regex("^df=[A-Za-z0-9_-]{1,16000}$")
private val directfinKeyPattern = Regex("^dfiv\\.[a-f0-9]{32}\\.[a-f0-9]{64}$")
private val directfinLocalVideoPattern = Regex("^df[A-Za-z0-9_-]{8}B$")
private val directfinLocalChannelPattern = Regex("^UCdf[A-Za-z0-9_-]{19}B$")

internal fun validDirectfinYoutubeKey(value: String): Boolean = directfinKeyPattern.matches(value)
internal fun directfinLocalVideo(id: String): Boolean = directfinLocalVideoPattern.matches(id)
internal fun directfinLocalChannel(id: String): Boolean = directfinLocalChannelPattern.matches(id)

private fun strictHttpsUri(value: String): URI? {
    if (value.isBlank() || value.any { it.isWhitespace() || it == '\\' }) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.rawFragment != null ||
        (uri.port != -1 && uri.port !in 1..65535)) return null
    val authority = if (uri.port == -1) host else "$host:${uri.port}"
    if (!uri.rawAuthority.equals(authority, true)) return null
    return uri
}

/** Grants are opaque. Do not modify the query, accept arbitrary paths, or fall back to CDN URLs. */
internal fun directfinYoutubeMediaUrl(value: String, origin: String): String? {
    val base = strictHttpsUri(origin) ?: return null
    if (base.rawPath !in setOf("", "/") || base.rawQuery != null) return null
    val target = strictHttpsUri(value) ?: return null
    fun port(u: URI) = if (u.port == -1) 443 else u.port
    if (!target.host.equals(base.host, true) || port(target) != port(base) ||
        target.rawPath != "/videoplayback" || !directfinGrantQuery.matches(target.rawQuery.orEmpty())) return null
    return value
}
