package com.arflix.tv.youtube

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException
import java.io.IOException

/** Uses the caller's restricted HTTP stack. A separate source is created for each audio/video load. */
@UnstableApi
internal class YoutubeDirectDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val stream: YoutubeStream,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = YoutubeDirectDataSource(upstream.createDataSource(), stream)
}

@UnstableApi
internal class YoutubeDirectDataSource(
    private val upstream: DataSource,
    private val stream: YoutubeStream,
    private val chunkSize: Long = 2L * 1024 * 1024,
) : DataSource {
    private var spec: DataSpec? = null
    private var ranges: YoutubeMediaRanges? = null
    private var cursor: YoutubeRangeCursor? = null
    private var chunkRemaining = 0L
    private var upstreamOpen = false
    private var shortResponses = 0
    private var firstChunk = true

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        check(spec == null) { "DataSource already open" }
        spec = dataSpec
        val url = dataSpec.uri.toString()
        val size = when (url) {
            stream.videoUrl -> stream.videoBytes
            stream.audioUrl -> stream.audioBytes
            else -> null
        }
        ranges = if (dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET) YoutubeMediaRanges.create(url, size) else null
        val plan = ranges
        if (plan == null) {
            Log.w("ArvioInvidious", "Media read: progressive (no safe known-length range plan)")
            upstreamOpen = true
            return upstream.open(dataSpec).also {
                Log.w("ArvioInvidious", "Progressive response length=$it; position=${dataSpec.position}")
            }
        }
        if (dataSpec.position > plan.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        val available = plan.size - dataSpec.position
        val logicalLength = if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else minOf(available, dataSpec.length)
        cursor = YoutubeRangeCursor(dataSpec.position, dataSpec.position + logicalLength, chunkSize)
        Log.w("ArvioInvidious", "Media read: chunked; size=${plan.size}; position=${dataSpec.position}; length=$logicalLength")
        if (logicalLength > 0) openChunk()
        return logicalLength
    }

    private fun openChunk() {
        val plan = checkNotNull(ranges)
        val active = checkNotNull(cursor)
        val original = checkNotNull(spec)
        val requested = active.nextLength
        val start = active.position
        val headers = original.httpRequestHeaders.filterKeys { !it.equals("Range", true) && !it.equals("Accept-Encoding", true) } +
            ("Accept-Encoding" to "identity")
        val chunk = original.buildUpon().setUri(Uri.parse(plan.request(start, requested)))
            .setPosition(0L).setLength(C.LENGTH_UNSET.toLong()).setHttpRequestHeaders(headers).build()
        upstreamOpen = true // close even if open throws
        val returned = upstream.open(chunk)
        // A query-range response begins at the requested byte, not at DataSpec.position.
        // Reject contradictory lengths/offsets rather than feed duplicated bytes to the extractor.
        val contentRange = upstream.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()
        if (contentRange != null) {
            val match = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE).matchEntire(contentRange.trim())
            val from = match?.groupValues?.get(1)?.toLongOrNull()
            val to = match?.groupValues?.get(2)?.toLongOrNull()
            val total = match?.groupValues?.get(3)?.toLongOrNull()
            if (from != start || to == null || to < start || to - start >= requested ||
                (total != null && total != plan.size) || (returned >= 0 && returned != to - start + 1)) {
                throw IOException("Unexpected CDN content range")
            }
            chunkRemaining = to - start + 1
        } else {
            if (returned == 0L || returned > requested) throw IOException("Unexpected CDN chunk length")
            chunkRemaining = if (returned == C.LENGTH_UNSET.toLong()) requested else returned
        }
        if (chunkRemaining < requested) {
            if (++shortResponses > 4) throw EOFException("Repeated short CDN chunks")
            Log.w("ArvioInvidious", "Short CDN chunk; requested=$requested received=$chunkRemaining")
        } else shortResponses = 0
        if (firstChunk) {
            Log.w("ArvioInvidious", "CDN first chunk opened; requested=$requested response=$returned")
            firstChunk = false
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val active = cursor ?: return upstream.read(buffer, offset, length)
        if (active.remaining == 0L) return C.RESULT_END_OF_INPUT
        if (chunkRemaining == 0L) {
            closeUpstream()
            openChunk()
        }
        val count = upstream.read(buffer, offset, minOf(length.toLong(), chunkRemaining).toInt())
        if (count == C.RESULT_END_OF_INPUT) throw EOFException("CDN chunk ended before its declared length")
        if (count > 0) {
            active.advance(count.toLong())
            chunkRemaining -= count
        }
        return count
    }

    // Keep the original logical URI: a later Media3 seek must not reopen a stale range URL.
    override fun getUri(): Uri? = if (ranges != null) spec?.uri else upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    private fun closeUpstream() {
        if (upstreamOpen) {
            upstreamOpen = false
            upstream.close()
        }
    }

    override fun close() {
        try { closeUpstream() } finally {
            spec = null; ranges = null; cursor = null; chunkRemaining = 0L
            firstChunk = true; shortResponses = 0
        }
    }
}
