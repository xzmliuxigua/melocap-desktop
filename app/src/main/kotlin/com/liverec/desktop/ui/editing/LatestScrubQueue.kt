package com.liverec.desktop.ui.editing

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Keeps only the latest pending frame and coalesces idle drag bursts before spawning ffmpeg;
 * never starts a second decoder in parallel.
 *
 * Once a decode finishes, if newer targets arrived while decoding, the consumer immediately
 * chases the newest target without sleeping through another [coalesceMillis] window.
 */
internal class LatestScrubQueue {
    private val pending = Channel<Long>(Channel.CONFLATED)
    private val immediateSignal = Channel<Unit>(Channel.CONFLATED)
    private val latest = AtomicLong(-1L)
    private val seq = AtomicLong(0L)
    private val immediate = AtomicBoolean(false)

    fun request(position: Long, immediate: Boolean = false) {
        latest.set(position)
        seq.incrementAndGet()
        if (immediate) {
            this.immediate.set(true)
            immediateSignal.trySend(Unit)
        }
        pending.trySend(position)
    }

    fun isLatest(position: Long): Boolean = latest.get() == position

    fun isCleared(): Boolean = latest.get() < 0L

    fun clear() {
        latest.set(-1L)
        immediate.set(false)
        while (pending.tryReceive().isSuccess) { }
        immediateSignal.trySend(Unit)
    }

    suspend fun consume(coalesceMillis: Long = 0L, decode: suspend (Long) -> Unit) {
        var lastStartedSeq = -1L
        for (@Suppress("UNUSED_VARIABLE") signaled in pending) {
            if (latest.get() < 0L) continue
            if (seq.get() == lastStartedSeq && !immediate.get()) continue
            if (coalesceMillis > 0L && !immediate.get()) {
                while (immediateSignal.tryReceive().isSuccess) { }
                if (!immediate.get() && latest.get() >= 0L) {
                    withTimeoutOrNull(coalesceMillis) {
                        immediateSignal.receive()
                    }
                }
            }
            // 解完一帧后若队列中已有新目标，跳过 coalesceMillis 立即追最新帧，避免反复空等防抖窗口
            while (true) {
                val currentSeq = seq.get()
                val target = latest.get()
                val runImmediate = immediate.getAndSet(false)
                if (target < 0L) break
                if (currentSeq == lastStartedSeq && !runImmediate) break
                lastStartedSeq = currentSeq
                pending.tryReceive()
                decode(target)
                if (latest.get() < 0L) break
                if (seq.get() == lastStartedSeq && !immediate.get()) break
            }
        }
    }
}
