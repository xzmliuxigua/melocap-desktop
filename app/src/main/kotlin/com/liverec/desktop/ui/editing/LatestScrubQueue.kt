package com.liverec.desktop.ui.editing

import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicLong

/** Keeps only the latest pending frame; never starts a second decoder in parallel. */
internal class LatestScrubQueue {
    private val pending = Channel<Long>(Channel.CONFLATED)
    private val latest = AtomicLong(-1L)
    fun request(position: Long) {
        latest.set(position)
        pending.trySend(position)
    }
    fun isLatest(position: Long): Boolean = latest.get() == position
    fun clear() {
        latest.set(-1L)
        while (pending.tryReceive().isSuccess) { }
    }
    suspend fun consume(decode: suspend (Long) -> Unit) {
        for (position in pending) if (isLatest(position)) decode(position)
    }
}
