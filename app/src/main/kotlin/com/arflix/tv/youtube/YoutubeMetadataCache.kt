package com.arflix.tv.youtube

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Bounded, provider-local metadata cache. Never cache playback plans or raw API JSON. */
internal class YoutubeMetadataCache<T : Any>(
    private val limit: Int = 64,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    init { require(limit > 0) }
    private data class Entry<T>(val value: T, val expires: Long)
    private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private var generation = 0L

    @Synchronized fun clear() { entries.clear(); generation++ }

    suspend fun read(key: String, ttlMs: Long, load: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        val epoch = synchronized(this) {
            val hit = entries[key]
            if (hit != null && hit.expires > nowMs()) return hit.value
            entries.remove(key)
            generation
        }
        val value = load()
        currentCoroutineContext().ensureActive()
        synchronized(this) {
            // An explicit refresh invalidates requests that were already in flight.
            if (generation == epoch) {
                entries[key] = Entry(value, nowMs() + ttlMs)
                while (entries.size > limit) {
                    val iterator = entries.entries.iterator()
                    iterator.next(); iterator.remove()
                }
            }
        }
        return value
    }
}
