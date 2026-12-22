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
class InvidiousYoutubeProvider private constructor(origin: String, private val directfin: DirectfinYoutubeConnection?, accountProfileId: String?) : YoutubeProvider {
    constructor(origin: String) : this(origin, null, null)
    internal constructor(connection: DirectfinYoutubeConnection, accountProfileId: String? = null) : this(connection.origin, connection, accountProfileId)
    // Playback-only is the default, including inherited child connections.
    internal val accountHistory = if (directfin != null && accountProfileId != null)
        DirectfinYoutubeHistory(directfin, accountProfileId) else null
    // Captions are playback metadata, not account-library operations.
    internal val directfinCaptions = directfin?.let(::DirectfinYoutubeCaptions)
    internal val directfinSponsorBlock = directfin?.let(::DirectfinYoutubeSponsorBlock)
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
        return searches.read(url.toString(), 60_000L) {
            parseYoutubeSearch(fetchJson(url)).filter { directfin == null || !directfinLocalVideo(it.id) }
        }
    }

    override suspend fun details(video: YoutubeVideo): YoutubeDetails {
        val url = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/videos").addPathSegment(checkedVideoId(video.id))
            .addQueryParameter("local", if (directfin != null) "true" else "false").build()
        return detailCache.read(url.toString(), 120_000L) { parseYoutubeDetails(fetchJson(url), video.copy(resume = null)) }
    }

    override suspend fun comments(video: YoutubeVideo, newest: Boolean, continuation: String?): YoutubeCommentPage {
        val builder = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/comments").addPathSegment(checkedVideoId(video.id))
            .addQueryParameter("source", "youtube").addQueryParameter("format", "json")
            .addQueryParameter("sort_by", if (newest) "new" else "top")
        if (!continuation.isNullOrBlank()) {
            require(continuation.length <= 8192)
            builder.addQueryParameter("continuation", continuation)
        }
        return parseYoutubeComments(fetchJson(builder.build()), video.id)
    }

    override suspend fun channelVideos(channelId: String, continuation: String?): YoutubeChannelPage {
        require(youtubeChannelId.matches(channelId) && (directfin == null || !directfinLocalChannel(channelId)))
        val builder = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/channels").addPathSegment(channelId).addPathSegment("videos")
        if (!continuation.isNullOrBlank()) builder.addQueryParameter("continuation", continuation)
        val url = builder.build()
        suspend fun readPage(): YoutubeChannelPage {
            val page = parseYoutubeChannelPage(fetchJson(url))
            return if (directfin == null) page else page.copy(videos = page.videos.filterNot { directfinLocalVideo(it.id) })
        }
        return if (!continuation.isNullOrBlank()) readPage()
        else channels.read(url.toString(), 90_000L) { readPage() }
    }

    override suspend fun playback(video: YoutubeVideo): YoutubePlayback = playback(video, YoutubeDecodeCapabilities.BASELINE)

    override suspend fun playback(video: YoutubeVideo, capabilities: YoutubeDecodeCapabilities): YoutubePlayback {
        val url = requireNotNull(base.toHttpUrlOrNull()).newBuilder()
            .addPathSegments("api/v1/videos").addPathSegment(checkedVideoId(video.id))
            .addQueryParameter("local", if (directfin != null) "true" else "false").build()
        val json = fetchJson(url)
        return try {
            parseYoutubePlayback(json, video.id, capabilities, base, directfin?.origin).also { plan ->
                logDirectfin("Playback plan: candidates=${plan.candidates.size}; qualities=${plan.qualities}; split=${plan.primary.audioUrl != null}")
            }
        } catch (e: Exception) {
            logDirectfin("Playback plan rejected: ${e.javaClass.simpleName}")
            throw e
        }
    }

    // Only controlled labels, numeric statuses and counts; never log URLs, tokens or response text.
    private fun logDirectfin(message: String) {
        if (directfin != null) runCatching { android.util.Log.i("ArvioDirectfinYoutube", message) }
    }

    private suspend fun fetchJson(url: HttpUrl): String = suspendCancellableCoroutine { continuation ->
            val stage = when (url.pathSegments.getOrNull(2)) {
                "videos" -> "video metadata"
                "search" -> "search"
                "comments" -> "comments"
                "channels" -> "channels"
                else -> "metadata"
            }
            val limit = (if (directfin != null) 4L else 2L) * 1024 * 1024
            logDirectfin("Request: $stage")
            val request = directfin?.metadataRequest(url) ?: Request.Builder().url(url).header("Accept", "application/json").build()
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    logDirectfin("Request failed: $stage; type=${e.javaClass.simpleName}${directfinTlsDiagnostic(e)}")
                    if (continuation.isActive) continuation.resumeWithException(IOException("Could not reach the Invidious instance"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            logDirectfin("Response: $stage; HTTP ${it.code}")
                            if (!it.isSuccessful) throw IOException("Invidious returned HTTP ${it.code}")
                            val body = it.body ?: throw IOException("Empty Invidious response")
                            // Limit JSON reads, including chunked bodies.
                            val source = body.source()
                            if (source.request(limit + 1)) {
                                logDirectfin("Response too large: $stage; limit=$limit")
                                throw IOException("Invidious response too large")
                            }
                            logDirectfin("Response body: $stage; bytes=${source.buffer.size}")
                            source.readUtf8()
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        logDirectfin("Response rejected: $stage; type=${e.javaClass.simpleName}")
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
    }

    override fun thumbnail(video: YoutubeVideo): String = "$base/vi/${checkedId(video.id)}/mqdefault.jpg"
    override fun watchUrl(video: YoutubeVideo): String = if (directfin == null) "$base/watch?v=${checkedId(video.id)}" else youtubeExternalUrl(video)

    private fun checkedVideoId(id: String): String = checkedId(id).also {
        require(directfin == null || !directfinLocalVideo(it))
    }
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
