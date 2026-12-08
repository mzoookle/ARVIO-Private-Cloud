package com.arflix.tv.youtube

import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.JsonParser
import com.google.gson.JsonObject
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val YoutubeConfigKey = stringPreferencesKey("youtube_invidious_origin_v1")

/** Configure only an origin, not a path, query, fragment or credentials. */
fun normalizeYoutubeOrigin(input: String): String? {
    val raw = input.trim()
    if (!raw.startsWith("https://", true) && !raw.startsWith("http://", true)) return null
    val authority = raw.substringAfter("://").removeSuffix("/")
    if (authority.isEmpty() || authority.any { it in "/@?#\\" || it.isWhitespace() }) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty() ||
        url.encodedPath != "/" || url.query != null || url.fragment != null ||
        raw.any { it == '\\' || it.isWhitespace() }) return null
    return url.toString().trimEnd('/')
}


interface YoutubeProvider {
    suspend fun search(query: String, page: Int = 1): List<YoutubeVideo>
    suspend fun details(video: YoutubeVideo): YoutubeDetails
    suspend fun comments(video: YoutubeVideo, newest: Boolean = false, continuation: String? = null): YoutubeCommentPage =
        throw UnsupportedOperationException("Comments unavailable")
    suspend fun channelVideos(channelId: String, continuation: String? = null): YoutubeChannelPage
    suspend fun playback(video: YoutubeVideo): YoutubePlayback
    suspend fun playback(video: YoutubeVideo, capabilities: YoutubeDecodeCapabilities): YoutubePlayback = playback(video)
    fun clearMetadataCache() {}
    fun thumbnail(video: YoutubeVideo): String
    fun watchUrl(video: YoutubeVideo): String
}

/** Requests go only to the explicitly configured instance. Never forwards ARVIO auth. */
class InvidiousYoutubeProvider(origin: String) : YoutubeProvider {
    private val base = requireNotNull(normalizeYoutubeOrigin(origin))
    private val searches = YoutubeMetadataCache<List<YoutubeVideo>>()
    private val detailCache = YoutubeMetadataCache<YoutubeDetails>()
    private val channels = YoutubeMetadataCache<YoutubeChannelPage>(200)
    override fun clearMetadataCache() { searches.clear(); detailCache.clear(); channels.clear() }
    private val http = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun search(query: String, page: Int): List<YoutubeVideo> {
        val term = query.trim().take(200)
        if (term.isEmpty()) return emptyList()
        val url = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/search").addQueryParameter("q", term)
            .addQueryParameter("type", "video").addQueryParameter("page", page.coerceIn(1, 100).toString()).build()
        return searches.read(url.toString(), 60_000L) { parseYoutubeSearch(fetchJson(url)) }
    }

    override suspend fun details(video: YoutubeVideo): YoutubeDetails {
        val url = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/videos").addPathSegment(checkedId(video.id))
            .addQueryParameter("local", "false").build()
        return detailCache.read(url.toString(), 120_000L) { parseYoutubeDetails(fetchJson(url), video.copy(resume = null)) }
    }

    override suspend fun comments(video: YoutubeVideo, newest: Boolean, continuation: String?): YoutubeCommentPage {
        val builder = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/comments").addPathSegment(checkedId(video.id))
            .addQueryParameter("source", "youtube").addQueryParameter("format", "json")
            .addQueryParameter("sort_by", if (newest) "new" else "top")
        if (!continuation.isNullOrBlank()) {
            require(continuation.length <= 8192)
            builder.addQueryParameter("continuation", continuation)
        }
        return parseYoutubeComments(fetchJson(builder.build()), video.id)
    }

    override suspend fun channelVideos(channelId: String, continuation: String?): YoutubeChannelPage {
        require(youtubeChannelId.matches(channelId))
        val builder = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/channels").addPathSegment(channelId).addPathSegment("videos")
        if (!continuation.isNullOrBlank()) builder.addQueryParameter("continuation", continuation)
        val url = builder.build()
        return if (!continuation.isNullOrBlank()) parseYoutubeChannelPage(fetchJson(url))
        else channels.read(url.toString(), 90_000L) { parseYoutubeChannelPage(fetchJson(url)) }
    }

    override suspend fun playback(video: YoutubeVideo): YoutubePlayback = playback(video, YoutubeDecodeCapabilities.BASELINE)

    override suspend fun playback(video: YoutubeVideo, capabilities: YoutubeDecodeCapabilities): YoutubePlayback {
        val url = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/videos").addPathSegment(checkedId(video.id))
            .addQueryParameter("local", "false").build()
        return parseYoutubePlayback(fetchJson(url), video.id, capabilities, base)
    }

    private suspend fun fetchJson(url: HttpUrl): String = suspendCancellableCoroutine { continuation ->
            val call = http.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Could not reach the Invidious instance"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) throw IOException("Invidious returned HTTP ${it.code}")
                            val body = it.body ?: throw IOException("Empty Invidious response")
                            // Limit JSON reads, including chunked bodies.
                            val source = body.source()
                            if (source.request(2L * 1024 * 1024 + 1)) throw IOException("Invidious response too large")
                            source.readUtf8()
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
    }

    override fun thumbnail(video: YoutubeVideo): String = "$base/vi/${checkedId(video.id)}/mqdefault.jpg"
    override fun watchUrl(video: YoutubeVideo): String = "$base/watch?v=${checkedId(video.id)}"
}

private fun checkedId(id: String): String = id.also { require(youtubeVideoId.matches(it)) }
fun youtubeExternalUrl(video: YoutubeVideo): String = "https://www.youtube.com/watch?v=${checkedId(video.id)}"

internal fun JsonObject.youtubeString(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
internal fun JsonObject.youtubeFlag(key: String): Boolean = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == true
internal fun JsonObject.youtubeArray(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray

internal fun parseYoutubeVideo(obj: JsonObject): YoutubeVideo? {
    val id = obj.youtubeString("videoId")?.takeIf(youtubeVideoId::matches) ?: return null
    val title = obj.youtubeString("title")?.trim()?.take(500)?.takeIf { it.isNotEmpty() } ?: return null
    return YoutubeVideo(id, title, obj.youtubeString("author").orEmpty().take(200),
        runCatching { obj.get("lengthSeconds")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble?.takeIf { it.isFinite() && it >= 0 && it <= Int.MAX_VALUE && it % 1 == 0.0 }?.toInt() }.getOrNull(),
        obj.youtubeFlag("liveNow"), obj.youtubeString("authorId")?.takeIf(youtubeChannelId::matches),
        runCatching { obj.get("published")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong?.takeIf { it > 0 } }.getOrNull())
}

internal fun parseYoutubeSearch(json: String): List<YoutubeVideo> {
    val root = try { JsonParser.parseString(json) } catch (_: Exception) { throw IOException("Invalid Invidious JSON response") }
    if (!root.isJsonArray) throw IOException("Unexpected Invidious search response")
    return root.asJsonArray.mapNotNull { item ->
        if (!item.isJsonObject || item.asJsonObject.youtubeString("type") != "video") null else parseYoutubeVideo(item.asJsonObject)
    }.distinctBy { it.id }.take(100)
}

internal fun parseYoutubeDetails(json: String, original: YoutubeVideo): YoutubeDetails {
    val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrElse { throw IOException("Invalid Invidious video response") }
    if (root.has("error") || root.youtubeString("videoId") != original.id) throw IOException("Video unavailable from Invidious")
    val video = parseYoutubeVideo(root) ?: original
    return YoutubeDetails(video.copy(authorId = video.authorId ?: original.authorId), root.youtubeString("description").orEmpty().take(12000))
}

internal fun parseYoutubeChannelPage(json: String): YoutubeChannelPage {
    val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrElse { throw IOException("Invalid Invidious channel response") }
    val videos = root.youtubeArray("videos") ?: throw IOException("Unexpected Invidious channel response")
    if (root.has("error")) throw IOException("Channel unavailable from Invidious")
    return YoutubeChannelPage(videos.mapNotNull { if (it.isJsonObject) parseYoutubeVideo(it.asJsonObject) else null }.distinctBy { it.id }.take(100),
        root.youtubeString("continuation")?.takeIf { it.isNotBlank() && it.length <= 8192 })
}
