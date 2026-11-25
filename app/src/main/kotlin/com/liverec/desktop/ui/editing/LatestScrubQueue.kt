package com.liverec.desktop.ui.editing

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Keeps only the latest pending frame and coalesces rapid drag updates before spawning ffmpeg;
 * never starts a second decoder in parallel.
 */
internal class LatestScrubQueue {
    private val pending = Channel<Long>(Channel.CONFLATED)
    private val latest = AtomicLong(-1L)
    private val seq = AtomicLong(0L)
    private val immediate = AtomicBoolean(false)

    fun request(position: Long, immediate: Boolean = false) {
        this.immediate.set(immediate)
        latest.set(position)
        seq.incrementAndGet()
        pending.trySend(position)
    }

    fun isLatest(position: Long): Boolean = latest.get() == position

    fun clear() {
        latest.set(-1L)
        immediate.set(false)
        while (pending.tryReceive().isSuccess) { }
    }

    suspend fun consume(coalesceMillis: Long = 0L, decode: suspend (Long) -> Unit) {
        var lastStartedSeq = -1L
        for (@Suppress("UNUSED_VARIABLE") signaled in pending) {
            if (seq.get() == lastStartedSeq && !immediate.get()) continue
            if (coalesceMillis > 0L && !immediate.get()) {
                delay(coalesceMillis)
            }
            val currentSeq = seq.get()
            val target = latest.get()
            val runImmediate = immediate.getAndSet(false)
            if (target < 0L) continue
            if (currentSeq == lastStartedSeq && !runImmediate) continue
            lastStartedSeq = currentSeq
            if (isLatest(target)) {
                decode(target)
            }
        }
    }
}
