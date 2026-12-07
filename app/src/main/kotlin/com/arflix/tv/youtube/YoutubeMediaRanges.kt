package com.arflix.tv.youtube

import java.net.URI
import java.net.URLDecoder

/** Keep original signed query bytes intact. Do not replace a server-supplied range. */
internal class YoutubeMediaRanges private constructor(val url: String, val size: Long) {
    fun request(position: Long, length: Long): String {
        require(position >= 0 && position < size && length > 0 && length <= size - position)
        return url + (if ('?' in url) "&" else "?") + "range=$position-${position + length - 1}"
    }

    companion object {
        fun create(url: String, declaredSize: Long?): YoutubeMediaRanges? {
            if (directYoutubeMediaUrl(url) == null) return null
            val pairs = runCatching {
                URI(url).rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.map {
                    URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                        URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
            }.getOrNull() ?: return null
            // Never rewrite an already ranged URL or a signature that covers the range parameter.
            if (pairs.any { it.first.equals("range", true) ||
                    ((it.first == "sparams" || it.first == "lsparams") &&
                        it.second.split(',').any { param -> param.equals("range", true) }) }) return null
            val lengths = pairs.filter { it.first == "clen" }.map { it.second.toLongOrNull() }
            if (lengths.size > 1 || lengths.any { it == null || it <= 0 }) return null
            val urlSize = lengths.singleOrNull()
            if (declaredSize != null && declaredSize > 0 && urlSize != null && declaredSize != urlSize) return null
            val size = (urlSize ?: declaredSize)?.takeIf { it > 0 } ?: return null
            return YoutubeMediaRanges(url, size)
        }
    }
}

/** Logical byte count spans multiple HTTP responses and never uses a chunk as the file length. */
internal class YoutubeRangeCursor(position: Long, val endExclusive: Long, private val chunkSize: Long) {
    init { require(position >= 0 && endExclusive >= position && chunkSize > 0) }
    var position: Long = position
        private set
    val remaining: Long get() = endExclusive - position
    val nextLength: Long get() = minOf(chunkSize, remaining)
    fun advance(count: Long) {
        require(count > 0 && count <= remaining)
        position += count
    }
}
