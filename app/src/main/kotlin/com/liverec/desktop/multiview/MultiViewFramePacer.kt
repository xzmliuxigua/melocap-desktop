package com.liverec.desktop.multiview

import java.util.concurrent.locks.LockSupport

/**
 * 监控室单格抗突发高精度帧节拍器（借鉴 `aperim/multiview` 抖动缓冲与有界追齐模型）：
 * - 默认 32 帧（30fps 约 1.07s / 60fps 约 0.53s）抗抖动环形池，按需惰性扩容并复用 `ByteArray`，
 *   彻底消灭 6 帧浅缓冲遇 HTTP-FLV / HLS 分片突发时的“播 0.2s → 丢十几帧 → 定格 1s”恶性循环；
 * - 读帧端调用 [enqueue] 永不阻塞，且仅在队列由空转非空时定向 `unpark` 消费线程，杜绝每帧伪唤醒；
 * - 消费端配合 Windows 1ms 多媒体计时器采用 `LockSupport.parkNanos` + 亚毫秒短自旋收尾，
 *   消除 `Object.wait(ms, ns)` 的 15.625ms 量子化抽搐，并按缓冲水位平滑 0.78×~1.04× 调节节拍。
 */
internal class MultiViewFramePacer(
    val frameBytes: Int,
    targetFps: Int,
    capacity: Int = DEFAULT_CAPACITY,
) {
    private val lock = Any()
    private val safeCapacity = capacity.coerceIn(2, MAX_CAPACITY)
    internal val frameIntervalNanos: Long = 1_000_000_000L / targetFps.coerceIn(5, 60)

    private val freeBuffers = ArrayDeque<ByteArray>(safeCapacity + 2).apply {
        repeat(minOf(safeCapacity + 1, INITIAL_POOL_BUFFERS)) { addLast(ByteArray(frameBytes)) }
    }
    private val readyQueue = ArrayDeque<ByteArray>(safeCapacity + 1)
    @Volatile
    private var closed = false
    private var droppedFrames = 0L
    private var presentedFrames = 0L

    @Volatile
    private var presenterThread: Thread? = null

    fun borrowWriteBuffer(): ByteArray = synchronized(lock) {
        freeBuffers.removeFirstOrNull() ?: ByteArray(frameBytes)
    }

    fun enqueue(buffer: ByteArray): Boolean {
        var shouldUnpark = false
        val accepted = synchronized(lock) {
            if (closed) {
                recycleLocked(buffer)
                return@synchronized false
            }
            val wasEmpty = readyQueue.isEmpty()
            if (readyQueue.size >= safeCapacity) {
                val oldest = readyQueue.removeFirst()
                recycleLocked(oldest)
                droppedFrames++
            }
            readyQueue.addLast(buffer)
            shouldUnpark = wasEmpty
            true
        }
        if (shouldUnpark) {
            presenterThread?.let(LockSupport::unpark)
        }
        return accepted
    }

    fun returnBuffer(buffer: ByteArray) = synchronized(lock) {
        recycleLocked(buffer)
    }

    fun close() {
        val threadToWake: Thread?
        synchronized(lock) {
            if (closed) return
            closed = true
            while (readyQueue.isNotEmpty()) {
                recycleLocked(readyQueue.removeFirst())
            }
            threadToWake = presenterThread
        }
        threadToWake?.let(LockSupport::unpark)
    }

    fun droppedCount(): Long = synchronized(lock) { droppedFrames }

    fun presentedCount(): Long = synchronized(lock) { presentedFrames }

    fun queuedCount(): Int = synchronized(lock) { readyQueue.size }

    fun runPresentationLoop(
        nowNanosProvider: () -> Long = System::nanoTime,
        parkNanosStrategy: (Long) -> Unit = ::defaultParkNanos,
        onFrameBytes: (ByteArray) -> Unit,
    ) {
        presenterThread = Thread.currentThread()
        var nextDueNanos = 0L
        var needsCushionAfterFirst = false
        val cushionFrames = computePrebufferCushionFrames(safeCapacity, frameIntervalNanos)
        try {
            while (true) {
                val emptyOrClosed = synchronized(lock) {
                    if (readyQueue.isEmpty()) {
                        if (!needsCushionAfterFirst) {
                            nextDueNanos = 0L
                        }
                        if (closed) -1 else 0
                    } else {
                        1
                    }
                }
                if (emptyOrClosed == -1) return
                if (emptyOrClosed == 0) {
                    if (needsCushionAfterFirst) {
                        val cushionDeadline = nowNanosProvider() + CUSHION_MAX_WAIT_NANOS
                        while (!closed) {
                            val q = synchronized(lock) { readyQueue.size }
                            if (q >= cushionFrames) break
                            val left = cushionDeadline - nowNanosProvider()
                            if (left <= 0L) break
                            parkNanosStrategy(minOf(left, 10_000_000L))
                            if (Thread.interrupted() && closed) return
                        }
                        needsCushionAfterFirst = false
                        nextDueNanos = nowNanosProvider()
                        continue
                    }
                    LockSupport.park()
                    if (Thread.interrupted()) {
                        if (closed) return
                    }
                    continue
                }

                if (nextDueNanos == 0L) {
                    // 首帧零等待立刻点亮画面，随后若缓冲足够大则攒够 ~450ms 抗抖垫层再匀速走帧
                    nextDueNanos = nowNanosProvider()
                    needsCushionAfterFirst = cushionFrames > 0
                } else {
                    if (needsCushionAfterFirst) {
                        val cushionDeadline = nowNanosProvider() + CUSHION_MAX_WAIT_NANOS
                        while (!closed) {
                            val q = synchronized(lock) { readyQueue.size }
                            if (q >= cushionFrames) break
                            val left = cushionDeadline - nowNanosProvider()
                            if (left <= 0L) break
                            parkNanosStrategy(minOf(left, 10_000_000L))
                            if (Thread.interrupted() && closed) return
                        }
                        needsCushionAfterFirst = false
                        nextDueNanos = nowNanosProvider()
                    }
                    while (true) {
                        if (closed) return
                        val remaining = nextDueNanos - nowNanosProvider()
                        if (remaining <= WAKE_TOLERANCE_NANOS) break
                        parkNanosStrategy(remaining)
                        if (Thread.interrupted() && closed) return
                    }
                }

                var popped: ByteArray? = null
                var remainingQueued = 0
                synchronized(lock) {
                    if (closed && readyQueue.isEmpty()) return
                    popped = readyQueue.removeFirstOrNull()
                    remainingQueued = readyQueue.size
                    if (popped != null) {
                        presentedFrames++
                    }
                }
                val frame = popped ?: continue

                val stepNanos = computeStepNanos(frameIntervalNanos, remainingQueued)
                val emitNow = nowNanosProvider()
                nextDueNanos = if (emitNow - nextDueNanos > frameIntervalNanos * 2L) {
                    emitNow + stepNanos
                } else {
                    nextDueNanos + stepNanos
                }

                try {
                    onFrameBytes(frame)
                } finally {
                    returnBuffer(frame)
                }
            }
        } finally {
            synchronized(lock) {
                if (presenterThread === Thread.currentThread()) {
                    presenterThread = null
                }
            }
        }
    }

    private fun recycleLocked(buffer: ByteArray) {
        if (buffer.size == frameBytes && freeBuffers.size < safeCapacity + 2) {
            freeBuffers.addLast(buffer)
        }
    }

    internal companion object {
        const val DEFAULT_CAPACITY = 48
        private const val MAX_CAPACITY = 64
        private const val INITIAL_POOL_BUFFERS = 6
        private const val WAKE_TOLERANCE_NANOS = 250_000L
        private const val SPIN_TAIL_NANOS = 500_000L
        private const val CUSHION_MAX_WAIT_NANOS = 600_000_000L

        internal fun computePrebufferCushionFrames(capacity: Int, frameIntervalNanos: Long): Int {
            if (capacity < 16) return 0
            val fps = (1_000_000_000L / frameIntervalNanos.coerceAtLeast(1L)).toInt().coerceIn(5, 60)
            // 约 450ms 抗 CDN 500ms 分片突发垫层
            return ((fps * 45) / 100).coerceIn(6, capacity / 3)
        }

        internal fun defaultParkNanos(remainingNanos: Long) {
            if (remainingNanos > SPIN_TAIL_NANOS) {
                // 留出 0.5ms 尾巴交给短自旋精确定点，兼顾亚毫秒节拍与低 CPU 自旋开销
                LockSupport.parkNanos(remainingNanos - SPIN_TAIL_NANOS)
            } else {
                Thread.onSpinWait()
            }
        }

        internal fun computeStepNanos(frameIntervalNanos: Long, remainingQueued: Int): Long = when {
            // 仅在积压远超 500ms 正常分片突发（>=28 帧）时温和追齐，绝不提前排空抗抖垫层
            remainingQueued >= 38 -> (frameIntervalNanos * 85L) / 100L
            remainingQueued >= 28 -> (frameIntervalNanos * 93L) / 100L
            remainingQueued <= 4 -> (frameIntervalNanos * 105L) / 100L
            else -> frameIntervalNanos
        }
    }
}
