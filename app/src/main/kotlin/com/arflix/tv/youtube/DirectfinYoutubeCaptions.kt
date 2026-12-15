package com.arflix.tv.youtube

import com.google.gson.JsonParser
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

internal data class DirectfinYoutubeCaption(val label: String, val languageCode: String)

private val captionLanguage = Regex("^[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*$")
private fun validCaptionLabel(label: String) = label.isNotBlank() &&
    label.toByteArray(Charsets.UTF_8).size <= 512 && label.none { it.isISOControl() }

/** Ignore the upstream-provided URLs entirely. A label is an opaque selector, not a path. */
internal fun parseDirectfinYoutubeCaptions(json: String): List<DirectfinYoutubeCaption> {
    val root = try { JsonParser.parseString(json).asJsonObject }
        catch (_: Exception) { throw IOException("Invalid caption listing") }
    val rows = root.youtubeArray("captions") ?: throw IOException("Invalid caption listing")
    return rows.asSequence().mapNotNull { item ->
        if (!item.isJsonObject) return@mapNotNull null
        val row = item.asJsonObject
        val label = row.youtubeString("label")?.takeIf(::validCaptionLabel) ?: return@mapNotNull null
        val language = row.youtubeString("languageCode")?.takeIf { it.length <= 64 && captionLanguage.matches(it) }
            ?: return@mapNotNull null
        DirectfinYoutubeCaption(label, language)
    }.distinctBy { it.label }.take(64).toList()
}

internal fun directfinCaptionRequest(connection: DirectfinYoutubeConnection, videoId: String,
                                     label: String? = null): Request {
    require(youtubeVideoId.matches(videoId) && !directfinLocalVideo(videoId))
    require(label == null || validCaptionLabel(label))
    val builder = requireNotNull(connection.origin.toHttpUrlOrNull()).newBuilder()
        .addPathSegments("api/v1/captions").addPathSegment(videoId)
    if (label != null) builder.addQueryParameter("label", label)
    return connection.metadataRequest(builder.build()).newBuilder()
        .header("Accept", if (label == null) "application/json" else "text/vtt")
        .header("Cache-Control", "no-store").build()
}

/** No account SID, cookies, disk cache, CDN redirects or upstream caption URLs. */
internal class DirectfinYoutubeCaptions(private val connection: DirectfinYoutubeConnection) {
    suspend fun tracks(videoId: String): List<DirectfinYoutubeCaption> =
        parseDirectfinYoutubeCaptions(fetch(directfinCaptionRequest(connection, videoId), "application/json").toString(Charsets.UTF_8))

    suspend fun vtt(videoId: String, track: DirectfinYoutubeCaption): ByteArray {
        val body = fetch(directfinCaptionRequest(connection, videoId, track.label), "text/vtt")
        val prefix = body.copyOfRange(0, minOf(body.size, 64)).toString(Charsets.UTF_8).removePrefix("\uFEFF")
        if (!prefix.startsWith("WEBVTT") || prefix.getOrNull(6)?.let { it !in " \t\r\n" } == true)
            throw IOException("Invalid WebVTT response")
        return body
    }

    private suspend fun fetch(request: Request, expected: String): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("Captions unavailable"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        if (it.code != 200 || it.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() != expected)
                            throw IOException("Captions unavailable")
                        val body = it.body ?: throw IOException("Empty caption response")
                        val source = body.source()
                        if (source.request(MAX_BYTES + 1L)) throw IOException("Caption response too large")
                        source.readByteArray()
                    }
                    if (continuation.isActive) continuation.resume(bytes)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Captions unavailable"))
                }
            }
        })
    }
    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
    }
}
