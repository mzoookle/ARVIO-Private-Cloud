package com.arflix.tv.youtube

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val historyHttp = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .connectTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()
private val historyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private val sidPattern = Regex("^[A-Za-z0-9_-]{1,1024}$")
internal fun validDirectfinHistorySid(sid: String): Boolean = sidPattern.matches(sid)

internal fun parseDirectfinHistoryIds(json: String): List<String> {
    val root = JsonParser.parseString(json)
    if (!root.isJsonArray || root.asJsonArray.size() > 200) throw IOException("Invalid Directfin history page")
    return root.asJsonArray.map { item ->
        if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString || !youtubeVideoId.matches(item.asString))
            throw IOException("Invalid Directfin history ID")
        item.asString
    }
}

internal fun remoteYoutubeHistoryIds(ids: List<String>): List<String> = ids.filterNot(::directfinLocalVideo).distinct()

/** SID stays in memory, on this credential only. Never use a shared cookie jar. */
internal class DirectfinYoutubeHistory(private val connection: DirectfinYoutubeConnection, val profileId: String) {
    private val lock = Mutex()
    private var sid: String? = null

    private suspend fun <T> execute(request: Request, read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
        val call = historyHttp.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(IOException("Directfin history request failed"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use(read)
                    if (cont.isActive) cont.resume(value)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }

    private suspend fun login(): String = execute(connection.historyLoginRequest()) { response ->
        if (response.code != 302) throw DirectfinConnectionHttpException(response.code)
        val cookies = Cookie.parseAll(response.request.url, response.headers).filter { it.name == "SID" }
        val cookie = cookies.singleOrNull() ?: throw IOException("Missing Directfin history session")
        if (!cookie.secure || !cookie.httpOnly || !cookie.hostOnly || cookie.path != "/api/v1/auth/" ||
            cookie.expiresAt <= System.currentTimeMillis() || !validDirectfinHistorySid(cookie.value))
            throw IOException("Invalid Directfin history session")
        cookie.value
    }

    // Caller holds lock. Retry only an explicit 401 (expired SID, no mutation admitted).
    private suspend fun request(method: String, id: String? = null, page: Int? = null): List<String> {
        repeat(2) { attempt ->
            val token = sid ?: login().also { sid = it }
            try {
                return execute(connection.historyRequest(method, id, page, token)) { response ->
                    val expected = if (method == "GET") 200 else 204
                    if (response.code != expected) throw DirectfinConnectionHttpException(response.code)
                    if (method != "GET") emptyList() else {
                        val body = response.body ?: throw IOException("Missing Directfin history body")
                        val source = body.source()
                        if (source.request(8193L)) throw IOException("Directfin history page too large")
                        parseDirectfinHistoryIds(source.readUtf8())
                    }
                }
            } catch (e: DirectfinConnectionHttpException) {
                if (e.status != 401 || attempt != 0) throw e
                sid = null
            }
        }
        throw IOException("Directfin history session unavailable")
    }

    private suspend fun allIds(): List<String> {
        val ids = mutableListOf<String>()
        for (page in 1..10) {
            val batch = request("GET", page = page)
            ids.addAll(batch)
            if (batch.size < 200) return remoteYoutubeHistoryIds(ids)
        }
        // Current Directfin cap is 1800, including a terminating empty page.
        throw IOException("Directfin history exceeded supported page limit")
    }

    suspend fun ids(): List<String> = lock.withLock { allIds() }
    suspend fun remove(id: String) = lock.withLock { request("DELETE", id); Unit }

    /** Root DELETE would also clear Videre's local music history. Never use it. */
    suspend fun clearYoutube() = lock.withLock {
        val snapshot = allIds()
        for (id in snapshot) request("DELETE", id)
    }

    // Account subscriptions share the existing origin-bound SID and mutex.
    private suspend fun <T> subscriptionRequest(method: String, channelId: String? = null,
                                                feed: Boolean = false, read: (Response) -> T): T {
        repeat(2) { attempt ->
            val token = sid ?: login().also { sid = it }
            try {
                return execute(connection.subscriptionRequest(method, channelId, feed, token)) { response ->
                    if (response.code != (if (method == "GET") 200 else 204))
                        throw DirectfinConnectionHttpException(response.code)
                    read(response)
                }
            } catch (e: DirectfinConnectionHttpException) {
                if (e.status != 401 || attempt != 0) throw e
                sid = null
            }
        }
        throw IOException("Directfin subscription session unavailable")
    }

    private fun subscriptionBody(response: Response): String {
        val source = response.body?.source() ?: throw IOException("Missing Directfin subscription response")
        if (source.request(2L * 1024 * 1024 + 1)) throw IOException("Directfin subscription response too large")
        return source.readUtf8()
    }

    suspend fun subscriptions(): List<YoutubeChannel> = lock.withLock {
        subscriptionRequest("GET") { parseDirectfinSubscriptions(subscriptionBody(it)) }
    }

    suspend fun setSubscribed(id: String, subscribed: Boolean) = lock.withLock {
        subscriptionRequest(if (subscribed) "POST" else "DELETE", id) { Unit }
    }

    suspend fun subscriptionFeed(): DirectfinSubscriptionFeed = lock.withLock {
        subscriptionRequest("GET", feed = true) {
            parseDirectfinSubscriptionFeed(subscriptionBody(it), it.header("X-Directfin-Feed-Partial") == "true")
        }
    }

    // Watch Later is a separate server collection, not a named playlist.
    private suspend fun <T> watchLaterRequest(method: String, videoId: String? = null, read: (Response) -> T): T {
        repeat(2) { attempt ->
            val token = sid ?: login().also { sid = it }
            try {
                return execute(connection.watchLaterRequest(method, videoId, token)) { response ->
                    if (response.code != (if (method == "GET") 200 else 204))
                        throw DirectfinConnectionHttpException(response.code)
                    read(response)
                }
            } catch (e: DirectfinConnectionHttpException) {
                if (e.status != 401 || attempt != 0) throw e
                sid = null
            }
        }
        throw IOException("Directfin Watch Later session unavailable")
    }

    suspend fun watchLater(): List<YoutubeVideo> = lock.withLock {
        watchLaterRequest("GET") { response ->
            val source = response.body?.source() ?: throw IOException("Missing Watch Later response")
            if (source.request(2L * 1024 * 1024 + 1)) throw IOException("Watch Later response too large")
            parseDirectfinWatchLater(source.readUtf8())
        }
    }

    suspend fun setWatchLater(id: String, saved: Boolean) = lock.withLock {
        watchLaterRequest(if (saved) "PUT" else "DELETE", id) { Unit }
    }

    // Never retry ambiguous POSTs: a lost response may already have created an entry.
    private suspend fun <T> playlistRequest(method: String, id: String? = null, entryId: String? = null,
        body: okhttp3.RequestBody? = null, read: (Response) -> T): T {
        repeat(2) { attempt ->
            val token = sid ?: login().also { sid = it }
            try {
                return execute(connection.playlistRequest(method, id, entryId, token, body)) { response ->
                    val expected = when (method) { "POST" -> 201; "DELETE" -> 204; else -> 200 }
                    if (response.code != expected) throw DirectfinConnectionHttpException(response.code)
                    read(response)
                }
            } catch (e: DirectfinConnectionHttpException) {
                if (e.status != 401 || attempt != 0) throw e
                sid = null
            }
        }
        throw IOException("Directfin playlist session unavailable")
    }

    suspend fun playlists(): List<DirectfinYoutubePlaylist> = lock.withLock {
        playlistRequest("GET") { response ->
            val source = response.body?.source() ?: throw IOException("Missing playlists")
            if (source.request(16L * 1024 * 1024 + 1)) throw IOException("Playlist response too large")
            parseDirectfinPlaylists(source.readUtf8())
        }
    }
    suspend fun createPlaylist(title: String) = lock.withLock {
        playlistRequest("POST", body = directfinPlaylistTitleBody(title, true)) { Unit }
    }
    suspend fun renamePlaylist(id: String, title: String) = lock.withLock {
        playlistRequest("PATCH", id, body = directfinPlaylistTitleBody(title, false)) { Unit }
    }
    suspend fun addPlaylistVideo(id: String, videoId: String) = lock.withLock {
        playlistRequest("POST", id, body = directfinPlaylistVideoBody(videoId)) { Unit }
    }
    suspend fun removePlaylistEntry(id: String, entryId: String) = lock.withLock {
        playlistRequest("DELETE", id, entryId) { Unit }
    }
    suspend fun deleteRemotePlaylist(id: String) = lock.withLock {
        playlistRequest("DELETE", id) { Unit }
    }
    suspend fun reorderRemotePlaylist(id: String, expected: List<String>, order: List<String>) = lock.withLock {
        playlistRequest("PUT", id, body = directfinPlaylistOrderBody(expected, order)) { Unit }
    }

    // Same per-credential SID and serialized mutation path as the legacy history API.
    private suspend fun progressRequest(method: String, id: String,
                                        body: okhttp3.RequestBody? = null): DirectfinProgress? {
        repeat(2) { attempt ->
            val token = sid ?: login().also { sid = it }
            try {
                return execute(connection.progressRequest(method, id, token, body)) { response ->
                    val expected = if (method == "PUT") 204 else 200
                    if (response.code != expected) throw DirectfinConnectionHttpException(response.code)
                    if (method == "PUT") null else {
                        val source = response.body?.source() ?: throw IOException("Missing progress response")
                        if (source.request(2049L)) throw IOException("Progress response too large")
                        parseDirectfinProgress(source.readUtf8(), method == "POST")
                    }
                }
            } catch (e: DirectfinConnectionHttpException) {
                if (e.status != 401 || attempt != 0) throw e
                sid = null
            }
        }
        throw IOException("Directfin progress session unavailable")
    }

    suspend fun readProgress(id: String): YoutubeResume? = lock.withLock {
        try { progressRequest("GET", id)?.resume }
        catch (e: DirectfinConnectionHttpException) {
            if (directfinProgressUnsupported(e.status)) null else throw e
        }
    }

    private suspend fun startProgress(id: String): String? = lock.withLock {
        try { requireNotNull(progressRequest("POST", id)?.lease) }
        catch (e: DirectfinConnectionHttpException) {
            // Older Directfin versions reject the nested path as an invalid video ID (400).
            // Only explicit unsupported responses permit legacy history recording.
            if (!directfinProgressUnsupported(e.status)) throw e
            request("POST", id)
            null
        }
    }

    private suspend fun writeProgress(id: String, lease: String, sequence: Long, resume: YoutubeResume) {
        lock.withLock { progressRequest("PUT", id, directfinProgressBody(lease, sequence, resume)) }
    }

    fun playbackSession(id: String, onFailure: () -> Unit): DirectfinProgressSession {
        require(youtubeVideoId.matches(id) && !directfinLocalVideo(id))
        return DirectfinProgressSession(historyScope, { startProgress(id) },
            { lease, sequence, resume -> writeProgress(id, lease, sequence, resume) }, onFailure)
    }

    /** One write per actual playback start, independent of the player dialog's lifetime. */
    fun recordStarted(id: String, onFailure: () -> Unit) {
        if (!youtubeVideoId.matches(id) || directfinLocalVideo(id)) return
        historyScope.launch {
            try { lock.withLock { request("POST", id) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { onFailure() }
        }
    }

    /** Bound metadata fan-out. Preserve unavailable entries so they can still be deleted. */
    suspend fun hydrate(provider: YoutubeProvider, ids: List<String>): List<YoutubeVideo> = coroutineScope {
        val permits = Semaphore(4)
        ids.map { id -> async {
            permits.withPermit {
                val fallback = YoutubeVideo(id, id, "", null, false)
                try { provider.details(fallback).video.copy(resume = null) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { fallback }
            }
        } }.awaitAll()
    }
}
