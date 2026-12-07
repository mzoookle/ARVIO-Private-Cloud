package com.arflix.tv.youtube

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class YoutubeDirectDataSourceTest {
    private val url = "https://rr1.googlevideo.com/videoplayback?sig=a%2Fb&clen=27"
    private val bytes = ByteArray(27) { it.toByte() }
    private class Upstream(val bytes: ByteArray, val maxResponse: Int = Int.MAX_VALUE,
                           val truncate: Boolean = false, val wrongRange: Boolean = false) : DataSource {
        val requests = mutableListOf<DataSpec>()
        var closes = 0
        var cursor = 0
        var end = 0
        private var uri: Uri? = null
        private var headers = emptyMap<String, List<String>>()
        override fun open(dataSpec: DataSpec): Long {
            requests += dataSpec
            uri = dataSpec.uri
            val range = dataSpec.uri.getQueryParameter("range")?.split('-')
            cursor = range?.first()?.toInt() ?: dataSpec.position.toInt()
            end = minOf(bytes.size, range?.last()?.toInt()?.plus(1) ?: bytes.size,
                cursor + minOf(maxResponse, bytes.size))
            val result = end - cursor
            headers = if (range == null) emptyMap() else mapOf("Content-Range" to
                listOf("bytes ${if (wrongRange) cursor + 1 else cursor}-${end - 1}/${bytes.size}"))
            if (truncate) end--
            return result.toLong()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (cursor >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length, end - cursor, 3)
            bytes.copyInto(buffer, offset, cursor, cursor + count)
            cursor += count
            return count
        }
        override fun getUri(): Uri? = uri
        override fun getResponseHeaders(): Map<String, List<String>> = headers
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun close() { closes++ }
    }
    private fun readAll(source: DataSource): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(5)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) return output.toByteArray()
            assertTrue(count > 0)
            output.write(buffer, 0, count)
        }
    }
    @Test fun entireLogicalStreamAcrossChunks() {
        val upstream = Upstream(bytes)
        val source = YoutubeDirectDataSource(upstream, YoutubeStream(url), 8)
        try {
            assertEquals(27L, source.open(DataSpec.Builder().setUri(url).build()))
            assertEquals(0, source.read(ByteArray(1), 0, 0))
            assertArrayEquals(bytes, readAll(source))
            assertEquals(Uri.parse(url), source.getUri())
            assertEquals(listOf("0-7", "8-15", "16-23", "24-26"), upstream.requests.map { it.uri.getQueryParameter("range") })
            assertTrue(upstream.requests.all { it.position == 0L && it.uri.toString().contains("sig=a%2Fb") })
        } finally { source.close() }
        assertEquals(4, upstream.closes)
    }
    @Test fun boundedSeekAndReuse() {
        val upstream = Upstream(bytes)
        val source = YoutubeDirectDataSource(upstream, YoutubeStream(url), 8)
        try {
            assertEquals(11L, source.open(DataSpec.Builder().setUri(url).setPosition(5).setLength(11).build()))
            assertArrayEquals(bytes.copyOfRange(5,16), readAll(source))
        } finally { source.close() }
        try {
            assertEquals(2L, source.open(DataSpec.Builder().setUri(url).setPosition(25).setLength(9).build()))
            assertArrayEquals(bytes.copyOfRange(25,27), readAll(source))
        } finally { source.close() }
    }
    @Test fun eofAtExactEndDoesNotOpenNetwork() {
        val upstream = Upstream(bytes)
        val source = YoutubeDirectDataSource(upstream, YoutubeStream(url), 8)
        try {
            assertEquals(0L, source.open(DataSpec.Builder().setUri(url).setPosition(27).build()))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1),0,1))
            assertTrue(upstream.requests.isEmpty())
        } finally { source.close() }
    }
    @Test fun shortResponsesAdvanceByActualBytes() {
        val upstream = Upstream(bytes, maxResponse = 6)
        val source = YoutubeDirectDataSource(upstream, YoutubeStream(url), 8)
        try {
            assertEquals(27L, source.open(DataSpec.Builder().setUri(url).build()))
            assertArrayEquals(bytes, readAll(source))
            assertEquals(listOf("0-7", "6-13", "12-19", "18-25", "24-26"), upstream.requests.map { it.uri.getQueryParameter("range") })
        } finally { source.close() }
    }
    @Test fun truncatedBodyIsNotReportedAsSuccessfulEof() {
        val source = YoutubeDirectDataSource(Upstream(bytes, truncate = true), YoutubeStream(url), 8)
        try {
            source.open(DataSpec.Builder().setUri(url).build())
            assertTrue(runCatching { readAll(source) }.exceptionOrNull() is EOFException)
        } finally { source.close() }
    }
    @Test fun rejectsWrongResponseOffset() {
        val source = YoutubeDirectDataSource(Upstream(bytes, wrongRange = true), YoutubeStream(url), 8)
        try { assertTrue(runCatching { source.open(DataSpec.Builder().setUri(url).build()) }.exceptionOrNull() is IOException) }
        finally { source.close() }
    }
    @Test fun unknownSizeUsesUnmodifiedProgressiveUrl() {
        val unknown = url.substringBefore("&clen")
        val upstream = Upstream(bytes)
        val source = YoutubeDirectDataSource(upstream, YoutubeStream(unknown), 8)
        try {
            assertEquals(27L, source.open(DataSpec.Builder().setUri(unknown).build()))
            assertArrayEquals(bytes, readAll(source))
            assertEquals(unknown, upstream.requests.single().uri.toString())
        } finally { source.close() }
    }
}
