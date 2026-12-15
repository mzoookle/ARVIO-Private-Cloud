package com.arflix.tv.youtube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DirectfinYoutubeProgressTest {
    private val key = "dfiv." + "a".repeat(32) + "." + "b".repeat(64)
    private val connection = DirectfinYoutubeConnection("https://youtube.example.net", key)
    private val lease = "a".repeat(32)
    private val id = "abcdefghijk"

    @Test fun progressRequestsAreScopedAndAuthenticated() {
        val get = connection.progressRequest("GET", id, "opaque_SID")
        assertEquals("https://youtube.example.net/api/v1/auth/history/$id/progress", get.url.toString())
        assertEquals(key, get.header("X-Directfin-API-Key"))
        assertEquals("SID=opaque_SID", get.header("Cookie"))
        assertNull(get.body)
        assertEquals(0L, connection.progressRequest("POST", id, "sid").body!!.contentLength())
        val put = connection.progressRequest("PUT", id, "sid", directfinProgressBody(lease, 1, YoutubeResume(8000, null)))
        val buffer = Buffer(); put.body!!.writeTo(buffer)
        val json = com.google.gson.JsonParser.parseString(buffer.readUtf8()).asJsonObject
        assertEquals(8000L, json.get("positionMs").asLong)
        assertEquals(0L, json.get("durationMs").asLong)
        assertEquals(lease, json.get("lease").asString)
        assertEquals(1L, json.get("sequence").asLong)
        assertTrue(runCatching { connection.progressRequest("GET", "df12345678B", "sid") }.isFailure)
        assertTrue(runCatching { connection.progressRequest("GET", id, "sid; other=x") }.isFailure)
    }

    @Test fun progressResponseValidation() {
        assertEquals(YoutubeResume(9000, 20000), parseDirectfinProgress("""{"positionMs":9000,"durationMs":20000}""", false).resume)
        assertEquals(lease, parseDirectfinProgress("""{"positionMs":0,"durationMs":0,"lease":"$lease"}""", true).lease)
        for (bad in listOf("{}", """{"positionMs":-1,"durationMs":0}""", """{"positionMs":9,"durationMs":8}""",
            """{"positionMs":"9","durationMs":0}""", """{"positionMs":0,"durationMs":0,"lease":"$lease"}""")) {
            assertTrue(runCatching { parseDirectfinProgress(bad, false) }.isFailure)
        }
        assertTrue(runCatching { parseDirectfinProgress("""{"positionMs":0,"durationMs":0}""", true) }.isFailure)
        assertTrue(directfinProgressUnsupported(400)); assertTrue(directfinProgressUnsupported(501))
        assertFalse(directfinProgressUnsupported(401)); assertFalse(directfinProgressUnsupported(503))
    }

    @Test fun coalescesWhileStartingAndStopsAfterConflict() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val writes = mutableListOf<Pair<Long, Long>>()
        var starts = 0
        var errors = 0
        val session = DirectfinProgressSession(this, { starts++; gate.await(); lease }, { _, sequence, resume ->
            writes.add(sequence to resume.positionMs)
            if (sequence == 2L) throw DirectfinConnectionHttpException(409)
        }, { errors++ })
        session.checkpoint(YoutubeResume(1000, null), false)
        session.checkpoint(YoutubeResume(5000, null), true)
        yield()
        session.checkpoint(YoutubeResume(6000, null), false)
        session.checkpoint(YoutubeResume(7000, null), false)
        gate.complete(Unit); yield()
        session.checkpoint(YoutubeResume(8000, null), false); yield()
        session.checkpoint(YoutubeResume(9000, null), false); yield()
        assertEquals(1, starts)
        assertEquals(listOf(1L to 7000L, 2L to 8000L), writes)
        assertEquals(0, errors)
    }

    @Test fun oldServerRecordsOnlyOnceAndNoCheckpointIsSent() = runBlocking {
        var starts = 0
        val session = DirectfinProgressSession(this, { starts++; null }, { _, _, _ -> fail("unexpected PUT") }, { fail("unexpected failure") })
        session.checkpoint(YoutubeResume(0, null), true); yield()
        session.checkpoint(YoutubeResume(5000, null), false); yield()
        assertEquals(1, starts)
    }

    @Test fun ambiguousStartFailureIsNotRetried() = runBlocking {
        var starts = 0
        var errors = 0
        val session = DirectfinProgressSession(this, { starts++; throw java.io.IOException("test failure") },
            { _, _, _ -> fail("unexpected PUT") }, { errors++ })
        session.checkpoint(YoutubeResume(5000, null), true); yield()
        session.checkpoint(YoutubeResume(9000, null), false); yield()
        assertEquals(1, starts); assertEquals(1, errors)
    }

    @Test fun transientWriteErrorDoesNotRestartLease() = runBlocking {
        var starts = 0
        var errors = 0
        val sequences = mutableListOf<Long>()
        val session = DirectfinProgressSession(this, { starts++; lease }, { _, sequence, _ ->
            sequences.add(sequence)
            if (sequence == 1L) throw java.io.IOException("test failure")
        }, { errors++ })
        session.checkpoint(YoutubeResume(5000, null), true); yield()
        session.checkpoint(YoutubeResume(0, null), false); yield()
        assertEquals(1, starts); assertEquals(1, errors)
        assertEquals(listOf(1L, 2L), sequences)
    }
}
