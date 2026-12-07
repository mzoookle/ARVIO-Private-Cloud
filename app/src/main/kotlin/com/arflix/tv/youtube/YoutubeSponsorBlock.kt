package com.arflix.tv.youtube

import android.util.Log
import com.google.gson.JsonParser
import com.google.gson.JsonArray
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

internal fun normalizeSponsorOrigin(value: String): String? = normalizeYoutubeOrigin(value)
    ?.takeIf { it.startsWith("https://") }

/** Read only the exact video's skip segments from the hash bucket. */
internal fun parseSponsorSegments(json: String, videoId: String, categories: Set<String> = defaultYoutubeSponsorCategories): List<YoutubeSponsorSegment> {
    val root = JsonParser.parseString(json)
    if (!root.isJsonArray) throw IOException("Invalid SponsorBlock response")
    val matching = root.asJsonArray.filter { it.isJsonObject && it.asJsonObject.youtubeString("videoID") == videoId }
    if (matching.size != 1) return emptyList()
    val segments = matching.single().asJsonObject.youtubeArray("segments") ?: return emptyList()
    fun number(element: com.google.gson.JsonElement?): Double? = element
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.let { runCatching { it.asDouble }.getOrNull() }
    return segments.asSequence().mapNotNull { element ->
        if (!element.isJsonObject) return@mapNotNull null
        val item = element.asJsonObject
        val category = item.youtubeString("category") ?: return@mapNotNull null
        if (category !in categories || category !in youtubeSponsorCategories || item.youtubeString("actionType") != "skip") return@mapNotNull null
        val range = item.youtubeArray("segment") ?: return@mapNotNull null
        if (range.size() != 2) return@mapNotNull null
        val start = number(range[0])?.let(::sponsorMillis) ?: return@mapNotNull null
        val end = number(range[1])?.let(::sponsorMillis) ?: return@mapNotNull null
        if (end <= start) return@mapNotNull null
        val duration = if (item.has("videoDuration")) {
            val value = number(item.get("videoDuration"))?.let(::sponsorMillis) ?: return@mapNotNull null
            value.takeIf { it > 0L } // zero is used for unknown durations
        } else null
        YoutubeSponsorSegment(start, end, duration, category)
    }.take(200).toList()
}

internal class YoutubeSponsorBlock(origin: String) {
    private val base = requireNotNull(normalizeSponsorOrigin(origin))
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS).build()

    suspend fun segments(videoId: String, categories: Set<String> = defaultYoutubeSponsorCategories): List<YoutubeSponsorSegment> {
        val selected = canonicalSponsorCategories(categories)
        if (selected.isEmpty()) return emptyList()
        return suspendCancellableCoroutine { continuation ->
            val url = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
                .addPathSegments("api/skipSegments").addPathSegment(sponsorHashPrefix(videoId))
                .addQueryParameter("categories", JsonArray().apply { selected.forEach { add(it) } }.toString())
                .addQueryParameter("actionTypes", "[\"skip\"]").build()
            Log.d("ArvioInvidious", "SponsorBlock request started; categories=${selected.size}")
            val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("SponsorBlock request failed", e))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            Log.d("ArvioInvidious", "SponsorBlock HTTP ${it.code}")
                            if (it.code == 404) emptyList() else {
                                if (!it.isSuccessful) throw IOException("SponsorBlock HTTP ${it.code}")
                                val source = it.body?.source() ?: throw IOException("Empty SponsorBlock response")
                                if (source.request(2L * 1024 * 1024 + 1)) throw IOException("SponsorBlock response too large")
                                parseSponsorSegments(source.readUtf8(), videoId, selected)
                            }
                        }
                        Log.d("ArvioInvidious", "SponsorBlock lookup complete; segments=${result.size}")
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }
}
