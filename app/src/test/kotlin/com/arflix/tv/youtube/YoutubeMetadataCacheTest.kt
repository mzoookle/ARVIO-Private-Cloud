package com.arflix.tv.youtube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeMetadataCacheTest {
    @Test fun expiresEvictsAndClears() = runBlocking {
        var time = 0L
        var calls = 0
        val cache = YoutubeMetadataCache<Int>(2) { time }
        suspend fun read(key: String) = cache.read(key, 100L) { ++calls }
        assertEquals(1, read("a")); assertEquals(2, read("b")); assertEquals(1, read("a"))
        assertEquals(3, read("c")); assertEquals(4, read("b"))
        time = 101L
        assertEquals(5, read("b")); cache.clear(); assertEquals(6, read("b"))
    }

    @Test fun failureIsNotCached() = runBlocking {
        val cache = YoutubeMetadataCache<Int>()
        assertTrue(runCatching { cache.read("a", 100L) { error("offline") } }.isFailure)
        assertEquals(2, cache.read("a", 100L) { 2 })
    }

    @Test fun refreshInvalidatesInFlightReads() = runBlocking {
        val cache = YoutubeMetadataCache<Int>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = async { cache.read("a", 10000L) { started.complete(Unit); release.await(); 1 } }
        started.await()
        cache.clear()
        assertEquals(2, cache.read("a", 10000L) { 2 })
        release.complete(Unit)
        assertEquals(1, old.await())
        assertEquals(2, cache.read("a", 10000L) { 3 })
    }
    @Test fun cancelledLoadIsNotCached() = runBlocking {
        val cache = YoutubeMetadataCache<Int>()
        val entered = CompletableDeferred<Unit>()
        val waiting = CompletableDeferred<Unit>()
        val job = launch { cache.read("a", 100L) { entered.complete(Unit); waiting.await(); 1 } }
        entered.await()
        job.cancelAndJoin()
        assertEquals(2, cache.read("a", 100L) { 2 })
    }
}
