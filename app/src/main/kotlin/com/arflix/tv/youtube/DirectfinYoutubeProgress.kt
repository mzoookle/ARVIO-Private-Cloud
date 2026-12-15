package com.arflix.tv.youtube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

private val leasePattern = Regex("^[0-9a-f]{32}$")
private const val maxProgressMs = 7L * 24 * 60 * 60 * 1000

// A v11 adapter rejects the valid nested path with 400; 404/501 cover missing extensions.
internal fun directfinProgressUnsupported(status: Int): Boolean = status in setOf(400, 404, 501)

// Not a data class: avoid accidental printing of the playback lease.
internal class DirectfinProgress(val resume: YoutubeResume, val lease: String?)

internal fun parseDirectfinProgress(json: String, starting: Boolean): DirectfinProgress {
    val root = JsonParser.parseString(json)
    if (!root.isJsonObject) throw IOException("Invalid Directfin progress response")
    val obj = root.asJsonObject
    fun number(key: String): Long = obj.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.asString?.toLongOrNull() ?: throw IOException("Invalid Directfin progress value")
    val position = number("positionMs")
    val duration = number("durationMs")
    if (position !in 0..maxProgressMs || duration !in 0..maxProgressMs || (duration > 0 && position > duration))
        throw IOException("Invalid Directfin progress bounds")
    val lease = obj.get("lease")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    if (starting) {
        if (lease == null || !leasePattern.matches(lease) || (obj.has("sequence") && number("sequence") != 0L))
            throw IOException("Invalid Directfin playback lease")
    } else if (obj.has("lease") || obj.has("sequence")) {
        throw IOException("Unexpected Directfin playback lease")
    }
    return DirectfinProgress(YoutubeResume(position, duration.takeIf { it > 0 }), lease)
}

internal fun directfinProgressBody(lease: String, sequence: Long, resume: YoutubeResume): RequestBody {
    require(leasePattern.matches(lease) && sequence > 0)
    val duration = resume.durationMs ?: 0L
    require(resume.positionMs in 0..maxProgressMs && duration in 0..maxProgressMs &&
        (duration == 0L || resume.positionMs <= duration))
    val json = JsonObject().apply {
        addProperty("positionMs", resume.positionMs)
        addProperty("durationMs", duration)
        addProperty("lease", lease)
        addProperty("sequence", sequence)
    }
    return json.toString().toRequestBody("application/json".toMediaType())
}
