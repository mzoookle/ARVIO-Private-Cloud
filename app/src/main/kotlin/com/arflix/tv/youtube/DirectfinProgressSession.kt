package com.arflix.tv.youtube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Main-thread confined, one instance per actual player dialog, never shared between accounts.
 * The supplied application scope survives dialog disposal for the final checkpoint.
 * A one-slot pending buffer avoids unbounded queues when connectivity is poor. */
internal class DirectfinProgressSession(
    private val scope: CoroutineScope,
    private val start: suspend () -> String?,
    private val write: suspend (String, Long, YoutubeResume) -> Unit,
    private val onFailure: () -> Unit,
) {
    private var started = false
    private var terminal = false
    private var running = false
    private var lease: String? = null
    private var pending: YoutubeResume? = null
    private var sequence = 0L
    private var notified = false

    fun checkpoint(resume: YoutubeResume, first: Boolean) {
        if (terminal || (!started && !first)) return
        started = true
        pending = resume
        if (running) return
        running = true
        scope.launch {
            try {
                if (lease == null) {
                    // Do not retry an ambiguous start: another client could have acquired the lease.
                    lease = try { start() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { terminal = true; notifyFailure(); null }
                    if (lease == null) terminal = true // Old server recorded legacy history only.
                }
                while (!terminal) {
                    val sample = pending ?: break
                    pending = null
                    sequence++
                    try { write(requireNotNull(lease), sequence, sample) }
                    catch (e: CancellationException) { throw e }
                    catch (e: DirectfinConnectionHttpException) {
                        // 409 is expected after a newer session or deletion. Never reacquire.
                        if (e.status == 409) terminal = true
                        else {
                            if (e.status in setOf(400, 401, 403, 404, 501)) terminal = true
                            notifyFailure()
                        }
                    }
                    catch (_: Exception) { notifyFailure() }
                }
            } finally {
                if (terminal) pending = null
                running = false
            }
        }
    }

    private fun notifyFailure() {
        if (!notified) { notified = true; onFailure() }
    }
}
