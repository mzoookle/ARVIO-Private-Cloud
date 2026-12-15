package com.arflix.tv.youtube

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun directfinSponsorBlockRequest(connection: DirectfinYoutubeConnection, videoId: String): Request {
    require(youtubeVideoId.matches(videoId) && !directfinLocalVideo(videoId))
    val url = requireNotNull(connection.origin.toHttpUrlOrNull()).newBuilder()
        .addPathSegments("api/v1/sponsorblock").addPathSegment(videoId).build()
    return connection.metadataRequest(url).newBuilder().header("Cache-Control", "no-store").build()
}

/** Same-origin playback metadata; never fall back to a client-configured SponsorBlock URL. */
internal class DirectfinYoutubeSponsorBlock(private val connection: DirectfinYoutubeConnection) {
    suspend fun segments(videoId: String, categories: Set<String>): List<YoutubeSponsorSegment> {
        val selected = canonicalSponsorCategories(categories)
        if (selected.isEmpty() || directfinLocalVideo(videoId)) return emptyList()
        val request = directfinSponsorBlockRequest(connection, videoId)
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("SponsorBlock unavailable"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val segments = response.use {
                            if (it.code == 404) emptyList() else {
                                if (it.code != 200 || it.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() != "application/json")
                                    throw IOException("SponsorBlock unavailable")
                                val source = it.body?.source() ?: throw IOException("Empty SponsorBlock response")
                                if (source.request(MAX_BYTES + 1)) throw IOException("SponsorBlock response too large")
                                parseSponsorSegments(source.readUtf8(), videoId, selected)
                            }
                        }
                        if (continuation.isActive) continuation.resume(segments)
                    } catch (_: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(IOException("SponsorBlock unavailable"))
                    }
                }
            })
        }
    }
    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(8, TimeUnit.SECONDS).build()
    }
}
