package com.arflix.tv.youtube

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** Immutable per-connection credential; never serialize or include it in a URL. */
internal class DirectfinYoutubeConnection(rawOrigin: String, private val apiKey: String) {
    val origin = requireNotNull(normalizeYoutubeOrigin(rawOrigin)) { "Invalid Directfin API origin" }
    private val base = requireNotNull(origin.toHttpUrlOrNull())
    init {
        require(base.isHttps) { "Directfin API credentials require HTTPS" }
        require(validDirectfinYoutubeKey(apiKey)) { "Invalid Directfin API key" }
    }

    internal fun sameCredential(other: DirectfinYoutubeConnection): Boolean = origin == other.origin && apiKey == other.apiKey

    private fun request(url: HttpUrl, accept: String): Request {
        require(url.scheme == base.scheme && url.host == base.host && url.port == base.port &&
            url.encodedUsername.isEmpty() && url.encodedPassword.isEmpty() && url.fragment == null) {
            "Directfin request must stay on the configured API origin"
        }
        return Request.Builder().url(url).header("Accept", accept)
            .header("X-Directfin-API-Key", apiKey).build()
    }

    fun metadataRequest(url: HttpUrl): Request {
        require(url.encodedPath.startsWith("/api/v1/")) { "Invalid Directfin metadata path" }
        return request(url, "application/json")
    }

    // For the next UI increment: use a dedicated no-redirect image client and
    // account-isolated/no-disk-cache requests; never put the key into an image URL.
    fun thumbnailRequest(videoId: String): Request {
        require(youtubeVideoId.matches(videoId) && !directfinLocalVideo(videoId))
        val url = base.newBuilder().addPathSegments("vi").addPathSegment(videoId)
            .addPathSegment("mqdefault.jpg").build()
        return request(url, "image/jpeg, image/webp")
    }
}
