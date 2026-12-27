package com.liverec.desktop.multiview

/**
 * 监控室单格平滑帧节拍器：
 * - 将 TCP 读帧线程与 Skia 上屏节奏彻底解耦，预分配复用 `ByteArray` 环消除高频 GC；
 * - 读帧端调用 [enqueue] 永不阻塞，避免反压 FFmpeg 主进程连带拖卡 `pipe:1` 音频；
 * - 消费端按目标帧率精确匀速上屏：常规水位 1.00× 节拍，遇到 HTTP-FLV CDN 分片突发（>=4 帧积压）
 *   温和 0.84×~0.92× 追齐，既杜绝 `minEmitIntervalNanos` 暴力丢帧导致的“快进→定格”，又保持低延迟。
 */
internal class MultiViewFramePacer(
    val frameBytes: Int,
    targetFps: Int,
    capacity: Int = DEFAULT_CAPACITY,
) {
    private val lock = Object()
    private val safeCapacity = capacity.coerceIn(2, 12)
    internal val frameIntervalNanos: Long = 1_000_000_000L / targetFps.coerceIn(5, 60)

    private val freeBuffers = ArrayDeque<ByteArray>(safeCapacity + 2).apply {
        repeat(safeCapacity + 1) { addLast(ByteArray(frameBytes)) }
    }
    private val readyQueue = ArrayDeque<ByteArray>(safeCapacity + 1)
    private var closed = false
    private var droppedFrames = 0L

    fun borrowWriteBuffer(): ByteArray = synchronized(lock) {
        freeBuffers.removeFirstOrNull() ?: ByteArray(frameBytes)
    }

    fun enqueue(buffer: ByteArray): Boolean = synchronized(lock) {
        if (closed) {
            recycleLocked(buffer)
            return false
        }
        if (readyQueue.size >= safeCapacity) {
            val oldest = readyQueue.removeFirst()
            recycleLocked(oldest)
            droppedFrames++
        }
        readyQueue.addLast(buffer)
        lock.notifyAll()
        true
    }

    fun returnBuffer(buffer: ByteArray) = synchronized(lock) {
        recycleLocked(buffer)
    }

    fun close() = synchronized(lock) {
        if (closed) return
        closed = true
        while (readyQueue.isNotEmpty()) {
            recycleLocked(readyQueue.removeFirst())
        }
        lock.notifyAll()
    }

    fun droppedCount(): Long = synchronized(lock) { droppedFrames }

    fun runPresentationLoop(
        nowNanosProvider: () -> Long = System::nanoTime,
        onFrameBytes: (ByteArray) -> Unit,
    ) {
        var nextDueNanos = 0L
        while (true) {
            val frame: ByteArray? = synchronized(lock) {
                while (readyQueue.isEmpty() && !closed) {
                    // 队列干涸后重锚节拍，下一帧到达时立即上屏
                    nextDueNanos = 0L
                    lock.wait()
                }
                if (closed && readyQueue.isEmpty()) {
                    null
                } else {
                    val now = nowNanosProvider()
                    if (nextDueNanos == 0L) {
                        nextDueNanos = now
                    }
                    while (!closed && readyQueue.isNotEmpty()) {
                        val currentNow = nowNanosProvider()
                        val remaining = nextDueNanos - currentNow
                        if (remaining <= WAKE_TOLERANCE_NANOS) break
                        val waitMs = remaining / 1_000_000L
                        val waitNs = (remaining % 1_000_000L).toInt()
                        lock.wait(waitMs, waitNs)
                    }
                    if (closed || readyQueue.isEmpty()) {
                        null
                    } else {
                        val popped = readyQueue.removeFirst()
                        val remainingQueued = readyQueue.size
                        val stepNanos = computeStepNanos(frameIntervalNanos, remainingQueued)
                        val emitNow = nowNanosProvider()
                        nextDueNanos = if (emitNow - nextDueNanos > frameIntervalNanos * 2L) {
                            emitNow + stepNanos
                        } else {
                            nextDueNanos + stepNanos
                        }
                        popped
                    }
                }
            }
            if (frame == null) {
                if (synchronized(lock) { closed }) return
                continue
            }
            try {
                onFrameBytes(frame)
            } finally {
                returnBuffer(frame)
            }
        }
    }

    private fun recycleLocked(buffer: ByteArray) {
        if (buffer.size == frameBytes && freeBuffers.size < safeCapacity + 2) {
            freeBuffers.addLast(buffer)
        }
    }

    internal companion object {
        const val DEFAULT_CAPACITY = 6
        private const val WAKE_TOLERANCE_NANOS = 500_000L

        internal fun computeStepNanos(frameIntervalNanos: Long, remainingQueued: Int): Long = when {
            remainingQueued >= 4 -> (frameIntervalNanos * 84L) / 100L
            remainingQueued == 3 -> (frameIntervalNanos * 92L) / 100L
            else -> frameIntervalNanos
        }
    }
}
