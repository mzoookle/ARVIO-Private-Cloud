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

    /** A separate session for the private Directfin account API. No key in URLs. */
    internal fun historyLoginRequest(): Request {
        val url = base.newBuilder().addPathSegment("login").addQueryParameter("type", "invidious").build()
        val form = okhttp3.FormBody.Builder().add("email", "directfin").add("password", apiKey).build()
        return request(url, "application/json").newBuilder().post(form).build()
    }

    internal fun historyRequest(method: String, videoId: String?, page: Int?, sid: String): Request {
        require(validDirectfinHistorySid(sid))
        require(when (method) {
            "GET" -> videoId == null && page != null && page in 1..10
            "POST", "DELETE" -> page == null && videoId != null && youtubeVideoId.matches(videoId) && !directfinLocalVideo(videoId)
            else -> false
        })
        val builder = base.newBuilder().addPathSegments("api/v1/auth/history")
        videoId?.let { builder.addPathSegment(it) }
        page?.let { builder.addQueryParameter("page", it.toString()).addQueryParameter("max_results", "200") }
        val req = request(builder.build(), "application/json").newBuilder().header("Cookie", "SID=$sid")
            .header("X-Directfin-Catalog", "video")
        return when (method) {
            "POST" -> req.post(okhttp3.FormBody.Builder().build()).build()
            "DELETE" -> req.delete().build()
            else -> req.get().build()
        }
    }

    internal fun subscriptionRequest(method: String, channelId: String?, feed: Boolean, sid: String): Request {
        require(validDirectfinHistorySid(sid))
        require(if (feed) method == "GET" && channelId == null else when (method) {
            "GET" -> channelId == null
            "POST", "DELETE" -> channelId != null && youtubeChannelId.matches(channelId) && !directfinLocalChannel(channelId)
            else -> false
        })
        val builder = base.newBuilder().addPathSegments(if (feed) "api/v1/auth/feed" else "api/v1/auth/subscriptions")
        channelId?.let { builder.addPathSegment(it) }
        if (feed) builder.addQueryParameter("page", "1").addQueryParameter("max_results", "200")
        val req = request(builder.build(), "application/json").newBuilder().header("Cookie", "SID=$sid")
        return when (method) {
            "POST" -> req.post(okhttp3.FormBody.Builder().build()).build()
            "DELETE" -> req.delete().build()
            else -> req.get().build()
        }
    }

    internal fun watchLaterRequest(method: String, videoId: String?, sid: String): Request {
        require(validDirectfinHistorySid(sid))
        require(when (method) {
            "GET" -> videoId == null
            "PUT", "DELETE" -> videoId != null && youtubeVideoId.matches(videoId) && !directfinLocalVideo(videoId)
            else -> false
        })
        val url = base.newBuilder().addPathSegments("api/v1/auth/watch_later")
        videoId?.let { url.addPathSegment(it) }
        val req = request(url.build(), "application/json").newBuilder().header("Cookie", "SID=$sid")
        return when (method) {
            "PUT" -> req.put(okhttp3.FormBody.Builder().build()).build()
            "DELETE" -> req.delete().build()
            else -> req.get().build()
        }
    }

    internal fun playlistRequest(method: String, id: String?, entryId: String?, sid: String,
                                 body: okhttp3.RequestBody? = null): Request {
        require(validDirectfinHistorySid(sid))
        require(id == null || directfinPlaylistId.matches(id))
        require(entryId == null || directfinPlaylistEntryId.matches(entryId))
        require(when (method) {
            "GET" -> id == null && entryId == null && body == null
            "POST" -> entryId == null && body != null
            "PATCH" -> id != null && entryId == null && body != null
            "DELETE" -> id != null && body == null
            "PUT" -> id != null && entryId == null && body != null
            else -> false
        })
        val url = base.newBuilder().addPathSegments("api/v1/auth/playlists")
        id?.let { url.addPathSegment(it) }
        if (entryId != null || method == "PUT" || (method == "POST" && id != null)) url.addPathSegment("videos")
        entryId?.let { url.addPathSegment(it) }
        // Older servers reject this unknown query parameter. Never retry unguarded.
        if (method == "PUT" || (method == "DELETE" && entryId == null)) url.addQueryParameter("remote_only", "true")
        val req = request(url.build(), "application/json").newBuilder().header("Cookie", "SID=$sid")
        return req.method(method, body).build()
    }

    internal fun progressRequest(method: String, videoId: String, sid: String,
                                 body: okhttp3.RequestBody? = null): Request {
        require(validDirectfinHistorySid(sid))
        require(youtubeVideoId.matches(videoId) && !directfinLocalVideo(videoId))
        require(method in setOf("GET", "POST", "PUT") && (method == "PUT") == (body != null))
        val url = base.newBuilder().addPathSegments("api/v1/auth/history")
            .addPathSegment(videoId).addPathSegment("progress").build()
        val req = request(url, "application/json").newBuilder().header("Cookie", "SID=$sid")
            .header("X-Directfin-Catalog", "video")
        return when (method) {
            "POST" -> req.post(okhttp3.FormBody.Builder().build()).build()
            "PUT" -> req.put(requireNotNull(body)).build()
            else -> req.get().build()
        }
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
