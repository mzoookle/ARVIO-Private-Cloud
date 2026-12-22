package com.arflix.tv.youtube

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class DirectfinConnectionHttpException(val status: Int) : IOException("Directfin returned HTTP $status")

// Separate from ARVIO's global networking/caches. Never redirect credentials to another origin.
private val thumbnailSlots = Semaphore(4)
private val directfinConnectionHttp = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()

private fun boundedDirectfinResponse(request: Request, limit: Long, allowedTypes: Set<String>): ByteArray =
    directfinConnectionHttp.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw DirectfinConnectionHttpException(response.code)
        val body = response.body ?: throw IOException("Empty Directfin response")
        val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
        if (type !in allowedTypes || body.contentLength() > limit) throw IOException("Invalid Directfin response")
        val source = body.source()
        if (source.request(limit + 1)) throw IOException("Directfin response too large")
        source.readByteArray()
    }

/** Authenticated /stats returns the Directfin compatibility marker, not just an arbitrary 200. */
internal suspend fun DirectfinYoutubeConnection.testConnection() = withContext(Dispatchers.IO) {
    val url = requireNotNull(origin.toHttpUrlOrNull()).newBuilder().addPathSegments("api/v1/stats").build()
    val raw = try {
        boundedDirectfinResponse(metadataRequest(url), 64L * 1024, setOf("application/json"))
    } catch (e: IOException) {
        val tls = directfinTlsDiagnostic(e)
        if (tls.isNotEmpty()) {
            runCatching { android.util.Log.i("ArvioDirectfinYoutube", "Request failed: stats; type=${e.javaClass.simpleName}$tls") }
        }
        throw e
    }
    if (!isDirectfinStats(raw.toString(Charsets.UTF_8))) throw IOException("Not a Directfin YouTube API")
}

internal fun isDirectfinStats(json: String): Boolean = runCatching {
    val branch = JsonParser.parseString(json).asJsonObject.getAsJsonObject("software").get("branch")
    branch.isJsonPrimitive && branch.asJsonPrimitive.isString && branch.asString == "directfin"
}.getOrDefault(false)

internal suspend fun DirectfinYoutubeConnection.thumbnailBytes(videoId: String): ByteArray = thumbnailSlots.withPermit {
    withContext(Dispatchers.IO) {
        boundedDirectfinResponse(thumbnailRequest(videoId), 2L * 1024 * 1024, setOf("image/jpeg", "image/webp", "image/png"))
    }
}
