package com.liverec.desktop.multiview

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MultiViewPrefs
import java.util.concurrent.ArrayBlockingQueue
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.sqrt

/**
 * 监控室共享低延迟软混音器：
 * - 整个监控室仅打开 1 条 48kHz 16-bit 立体声 `SourceDataLine`，彻底消除多格混听争抢声卡与切声重连延迟；
 * - 每格 PCM 读取线程持续将 20ms 音频块推入有界环形队列，切 Solo / 开关静音 / 调音量在 20ms 内瞬时生效；
 * - 未激活或全部静音时按需保持静默输出或释放声卡，退出时安全回收线程与声卡句柄。
 */
internal class MultiViewAudioMixer(
    private val slotCount: Int = MultiViewPrefs.MAX_SLOTS,
) {
    private class Channel {
        @Volatile var enabled: Boolean = false
        @Volatile var volume: Float = 1f
        val queue = ArrayBlockingQueue<ByteArray>(MAX_BUFFERED_CHUNKS)
    }

    private val channels = Array(slotCount) { Channel() }
    private val lifecycleLock = Any()

    @Volatile private var globalMuted: Boolean = false
    @Volatile private var outputAllowed: Boolean = false
    @Volatile private var running: Boolean = false
    @Volatile private var line: SourceDataLine? = null
    private var mixerThread: Thread? = null

    fun setOutputActive(active: Boolean) {
        if (active) {
            synchronized(lifecycleLock) {
                outputAllowed = true
            }
        } else {
            stopOutput()
        }
    }

    /**
     * 非阻塞停音入口：立即在锁内截断发声标志与缓冲队列，将耗时的声卡关闭与混音线程回收交给后台线程池，
     * 彻底避免切离监控室页签时在 Swing EDT 同步等待 350ms 导致切页卡顿。
     */
    fun stopOutputAsync(submitCleanup: (() -> Unit) -> Unit) {
        val threadToJoin: Thread?
        val lineToClose: SourceDataLine?
        synchronized(lifecycleLock) {
            outputAllowed = false
            running = false
            threadToJoin = mixerThread
            mixerThread = null
            lineToClose = line
            line = null
        }
        channels.forEach { it.queue.clear() }
        if (lineToClose != null || threadToJoin != null) {
            submitCleanup {
                runCatching { lineToClose?.stop() }
                runCatching { lineToClose?.flush() }
                runCatching { lineToClose?.close() }
                if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
                    runCatching { threadToJoin.interrupt() }
                    runCatching { threadToJoin.join(350L) }
                }
            }
        }
    }

    fun setGlobalMuted(muted: Boolean) {
        globalMuted = muted
    }

    fun configureChannel(slotIndex: Int, enabled: Boolean, volume: Float) {
        if (slotIndex !in channels.indices) return
        val ch = channels[slotIndex]
        ch.volume = volume.coerceIn(0f, 1f)
        val prev = ch.enabled
        ch.enabled = enabled
        if (!enabled) {
            ch.queue.clear()
        } else if (!prev && outputAllowed) {
            // 刚切入发声时保留最近 3 块（60ms）抗抖缓冲，切声零延迟且不欠载爆音
            while (ch.queue.size > 3) ch.queue.poll()
            ensureMixerRunning()
        }
    }

    fun clearChannel(slotIndex: Int) {
        if (slotIndex !in channels.indices) return
        val ch = channels[slotIndex]
        ch.enabled = false
        ch.queue.clear()
    }

    fun pushPcm(slotIndex: Int, chunk: ByteArray) {
        if (slotIndex !in channels.indices) return
        val ch = channels[slotIndex]
        if (!outputAllowed || !ch.enabled || globalMuted || ch.volume <= 0.001f) {
            if (ch.queue.isNotEmpty()) ch.queue.clear()
            return
        }
        ensureMixerRunning()
        val copy = chunk.copyOf()
        while (!ch.queue.offer(copy)) {
            ch.queue.poll()
        }
    }

    fun ensureMixerRunning() {
        if (!outputAllowed || running) return
        synchronized(lifecycleLock) {
            if (!outputAllowed || running) return
            running = true
            val thread = Thread(::runMixerLoop, "liverec-mv-mixer").apply { isDaemon = true }
            mixerThread = thread
            thread.start()
        }
    }

    fun stopOutput() {
        val threadToJoin: Thread?
        val lineToClose: SourceDataLine?
        synchronized(lifecycleLock) {
            outputAllowed = false
            running = false
            threadToJoin = mixerThread
            mixerThread = null
            lineToClose = line
            line = null
        }
        channels.forEach { it.queue.clear() }
        runCatching { lineToClose?.stop() }
        runCatching { lineToClose?.flush() }
        runCatching { lineToClose?.close() }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.interrupt() }
            runCatching { threadToJoin.join(350L) }
        }
    }

    private fun openLine(): SourceDataLine? = try {
        val format = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            SAMPLE_RATE.toFloat(),
            16,
            CHANNELS,
            FRAME_BYTES,
            SAMPLE_RATE.toFloat(),
            false,
        )
        val info = DataLine.Info(SourceDataLine::class.java, format)
        if (!AudioSystem.isLineSupported(info)) {
            null
        } else {
            (AudioSystem.getLine(info) as SourceDataLine).apply {
                open(format, CHUNK_BYTES * 10) // ~200ms 抗抖动低延迟缓冲（平滑消化 HTTP-FLV 分片突发）
                start()
            }
        }
    } catch (e: Exception) {
        AppLog.w(TAG, "打开监控室共享声卡失败：${e.message}")
        null
    }

    private fun runMixerLoop() {
        val me = Thread.currentThread()
        var outputLine: SourceDataLine? = null
        var lastOpenAttemptNanos = 0L
        var idleTicks = 0
        val outBuf = ByteArray(CHUNK_BYTES)
        val activeSources = ArrayList<Pair<ByteArray, Float>>(slotCount)

        fun isCurrentActiveThread(): Boolean =
            synchronized(lifecycleLock) { running && outputAllowed && mixerThread === me }

        try {
            while (isCurrentActiveThread()) {
                activeSources.clear()
                if (!globalMuted) {
                    for (ch in channels) {
                        if (!ch.enabled || ch.volume <= 0.001f) continue
                        // 维持 160ms（8 块）抗抖动水位：仅在积压超过 8 块时丢旧追齐，避免 CDN 突发后声卡欠载断字
                        while (ch.queue.size > CATCHUP_THRESHOLD_CHUNKS) ch.queue.poll()
                        val chunk = ch.queue.poll() ?: continue
                        activeSources += chunk to ch.volume
                    }
                }
                if (activeSources.isEmpty()) {
                    idleTicks++
                    if (idleTicks >= IDLE_SLEEP_EXIT_TICKS) {
                        // 持续静默/全静音超过阈值自动退出并释放声卡句柄，下次发声时按需瞬时重启
                        break
                    }
                    Thread.sleep(IDLE_POLL_MILLIS)
                    continue
                }
                idleTicks = 0

                if (outputLine == null || !outputLine.isOpen) {
                    val now = System.nanoTime()
                    if (now - lastOpenAttemptNanos >= LINE_REOPEN_BACKOFF_NANOS) {
                        lastOpenAttemptNanos = now
                        val opened = openLine()
                        var accepted = false
                        synchronized(lifecycleLock) {
                            if (running && outputAllowed && mixerThread === me) {
                                outputLine = opened
                                line = opened
                                accepted = true
                            }
                        }
                        if (!accepted) {
                            runCatching { opened?.close() }
                            break
                        }
                    }
                }

                mixPcm16(activeSources, outBuf)
                val currentLine = outputLine
                if (currentLine != null && currentLine.isOpen) {
                    currentLine.write(outBuf, 0, outBuf.size)
                } else {
                    Thread.sleep(CHUNK_MILLIS)
                }
            }
        } catch (_: InterruptedException) {
            // 正常停止
        } catch (e: Exception) {
            if (isCurrentActiveThread()) AppLog.w(TAG, "监控室混音循环异常退出：${e.message}")
        } finally {
            synchronized(lifecycleLock) {
                if (line === outputLine) line = null
                if (mixerThread === me) {
                    mixerThread = null
                    running = false
                }
            }
            runCatching { outputLine?.stop() }
            runCatching { outputLine?.flush() }
            runCatching { outputLine?.close() }
        }
    }

    internal companion object {
        private const val TAG = "MultiViewMixer"
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
        const val FRAME_BYTES = CHANNELS * 2
        const val CHUNK_MILLIS = 20L
        const val CHUNK_FRAMES = (SAMPLE_RATE * CHUNK_MILLIS / 1000L).toInt() // 960 frames
        const val CHUNK_BYTES = CHUNK_FRAMES * FRAME_BYTES // 3840 bytes
        private const val MAX_BUFFERED_CHUNKS = 16
        private const val CATCHUP_THRESHOLD_CHUNKS = 8
        private const val IDLE_POLL_MILLIS = 10L
        private const val IDLE_SLEEP_EXIT_TICKS = 300 // ~3s 无任何发声源时自动休眠释放声卡
        private const val LINE_REOPEN_BACKOFF_NANOS = 2_000_000_000L

        /**
         * 将多路 16-bit 小端立体声 PCM 按各自音量增益混合到 `out`，带饱和钳位防止爆音。
         */
        internal fun mixPcm16(sources: List<Pair<ByteArray, Float>>, out: ByteArray) {
            out.fill(0)
            if (sources.isEmpty()) return
            val sampleCount = out.size / 2
            for (s in 0 until sampleCount) {
                val bi = s * 2
                var acc = 0f
                for ((buf, vol) in sources) {
                    if (bi + 1 >= buf.size) continue
                    val lo = buf[bi].toInt() and 0xFF
                    val hi = buf[bi + 1].toInt()
                    val sample = (hi shl 8) or lo
                    acc += sample * vol
                }
                val clamped = acc.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                out[bi] = (clamped and 0xFF).toByte()
                out[bi + 1] = ((clamped shr 8) and 0xFF).toByte()
            }
        }

        /**
         * 计算 16-bit 小端 PCM 块的感知响度电平（`0f..1f`），用于静音格也能实时跳动的 VU 音频条。
         */
        internal fun computePcm16RmsLevel(bytes: ByteArray, length: Int = bytes.size): Float {
            val usable = minOf(bytes.size, length) and 1.inv()
            if (usable <= 0) return 0f
            var sumSq = 0.0
            val samples = usable / 2
            var i = 0
            while (i < usable) {
                val lo = bytes[i].toInt() and 0xFF
                val hi = bytes[i + 1].toInt()
                val v = ((hi shl 8) or lo).toDouble() / 32768.0
                sumSq += v * v
                i += 2
            }
            val rms = sqrt(sumSq / samples)
            // 轻微非线性映射，使正常人声落于 0.30~0.75 区间，喊麦/爆梗清晰顶满
            return (sqrt(rms) * 1.45).toFloat().coerceIn(0f, 1f)
        }
    }
}
