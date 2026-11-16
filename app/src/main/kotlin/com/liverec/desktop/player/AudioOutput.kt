package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import java.io.BufferedInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.roundToLong

/**
 * 音频输出：ffmpeg 解 PCM → Java Sound 声卡。
 *
 * ## 它同时兼任「主时钟」
 *
 * 视频帧什么时候上屏，由这里的 [positionMillis] 说了算。理由是音频不能丢帧也不能快进，
 * 一旦和视频不同步，人耳对声音的敏感度远高于眼睛；所以以音频为准、让视频去追，
 * 是播放器里的通行做法（ffplay 的默认策略）。
 *
 * 声卡没有可用设备、或者文件本来就没音轨时，[available] 为 false，
 * 播放器会退回到 `System.nanoTime()` 计时。
 *
 * ## 暂停是怎么实现的
 *
 * 不杀进程。`SourceDataLine.stop()` 之后声卡不再消费缓冲区，`write()` 随即阻塞，
 * 读线程跟着卡住，ffmpeg 的管道写满后再阻塞——一路背压下去，CPU 占用立刻掉到接近 0，
 * 而且恢复播放时缓冲区里那半秒声音还在，不会有「咔」的爆音。
 */
class AudioOutput(
    private val ffmpegPath: String,
    private val file: File,
    private val sampleRate: Int = 48_000,
    private val channels: Int = 2,
) {

    private val frameSize = channels * 2 // 16bit 小端
    private val stateLock = Any()

    @Volatile
    private var line: SourceDataLine? = null

    @Volatile
    private var process: Process? = null

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var closed = false

    /** 声卡是否真的可用。false 时上层必须走系统时钟。 */
    @Volatile
    var available: Boolean = false
        private set

    /** 本次播放的起始位置（seek 后重置）。 */
    @Volatile
    private var baseMillis: Long = 0L

    /** seek 时刻的声卡累计帧数，用来把 `longFramePosition` 归零。 */
    @Volatile
    private var baselineFrames: Long = 0L

    @Volatile
    private var volume: Float = 1f

    @Volatile
    private var speed: Float = 1f

    @Volatile
    private var paused: Boolean = false

    /** 暂停时刻冻结的媒体位置（毫秒），避免 flush 缓冲后倒退或 resume 跳进 400ms。 */
    @Volatile
    private var pausedPositionMillis: Long = -1L

    @Volatile
    private var deliveredBytes: Long = 0L

    /** 已经播到第几毫秒。没有声卡或已暂停时返回冻结位置。 */
    val positionMillis: Long
        get() {
            val frozen = pausedPositionMillis
            if (paused && frozen >= 0L) return frozen
            val l = line ?: return baseMillis
            val played = (l.longFramePosition - baselineFrames).coerceAtLeast(0L)
            return baseMillis + scaleAudioMillis(played, sampleRate, speed)
        }

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
    }

    /**
     * 从 [startMillis] 开始出声。[playbackSpeed] 通过 `atempo` 在解码侧完成变速，
     * 这样声卡始终以 48kHz 原速播放，不会因为改采样率而变调。
     *
     * [startPaused] 为 true 时仅占位并准备声卡、不提前拉起 ffmpeg 进程，
     * 等 [resume] 时从精确起点启动，避免打开/暂停 seek 时空耗子进程。
     */
    fun start(startMillis: Long, playbackSpeed: Float, startPaused: Boolean = false) {
        synchronized(stateLock) {
            stopProcessLocked()
            closed = false
            baseMillis = startMillis.coerceAtLeast(0L)
            speed = playbackSpeed.coerceIn(0.25f, 4.0f)
            deliveredBytes = 0L

            val l = ensureLine() ?: run {
                available = false
                AppLog.w(TAG, "没有可用的音频输出设备，本次播放按无声处理")
                return
            }
            available = true

            if (startPaused) {
                paused = true
                pausedPositionMillis = baseMillis
                runCatching {
                    l.stop()
                    l.flush()
                    baselineFrames = l.longFramePosition
                }
                return
            }

            paused = false
            pausedPositionMillis = -1L
            runCatching {
                l.stop()
                l.flush()
                baselineFrames = l.longFramePosition
                l.start()
            }

            val args = buildFfmpegArgs(ffmpegPath, file, baseMillis, speed, sampleRate, channels)
            val p = runCatching {
                ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            }.getOrElse { e ->
                AppLog.w(TAG, "音频解码进程起不来：${e.message}")
                available = false
                return
            }
            process = p
            running = true

            thread = Thread({ pump(p) }, "liverec-audio").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun pump(p: Process) {
        val stream = BufferedInputStream(p.inputStream, 64 * 1024)
        val chunk = ByteArray(frameSize * 1024) // 约 21ms 一块
        val l = line ?: return
        try {
            while (running && !closed && process === p && !paused) {
                val read = stream.read(chunk)
                if (read <= 0) break
                val usable = read - (read % frameSize)
                if (usable <= 0) continue
                applyVolume(chunk, usable)
                if (!running || closed || process !== p || paused) break
                l.write(chunk, 0, usable)
                deliveredBytes += usable
            }
        } catch (e: Exception) {
            if (!closed && process === p) AppLog.w(TAG, "音频输出中断：${e.message}")
        } finally {
            runCatching { stream.close() }
            if (!closed && !paused && process === p && deliveredBytes == 0L) {
                available = false
                AppLog.w(TAG, "音频进程退出前未产出采样，标记音频时钟不可用")
            }
        }
    }

    /** 音量在 PCM 上直接乘，比 `MASTER_GAIN` 可靠——后者在部分声卡驱动上不支持。 */
    private fun applyVolume(buffer: ByteArray, length: Int) {
        val v = volume
        if (v >= 0.999f) return
        var i = 0
        while (i + 1 < length) {
            val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
            val scaled = (sample * v).toInt().coerceIn(-32768, 32767)
            buffer[i] = (scaled and 0xFF).toByte()
            buffer[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
    }

    fun pause() {
        synchronized(stateLock) {
            if (paused) return
            pausedPositionMillis = positionMillis
            paused = true
            // 先停并排空声卡，立刻唤醒可能阻塞在 line.write() 中的 pump，再结束解码进程；
            // 这样恢复时从 pausedPositionMillis 重启，消除丢掉 400ms 缓冲引起的累计音画偏移。
            runCatching {
                line?.stop()
                line?.flush()
            }
            stopProcessLocked()
            runCatching {
                line?.let { baselineFrames = it.longFramePosition }
            }
        }
    }

    fun resume() {
        synchronized(stateLock) {
            if (closed || !paused) return
            val resumeAt = pausedPositionMillis.takeIf { it >= 0L } ?: baseMillis
            start(resumeAt, speed, startPaused = false)
        }
    }

    fun stop() {
        synchronized(stateLock) {
            closed = true
            paused = false
            pausedPositionMillis = -1L
            runCatching {
                line?.stop()
                line?.flush()
            }
            stopProcessLocked()
        }
    }

    /** 彻底释放声卡，退出播放器时调用。 */
    fun release() {
        synchronized(stateLock) {
            stop()
            runCatching { line?.close() }
            line = null
            available = false
        }
    }

    private fun stopProcessLocked() {
        running = false
        val t = thread
        thread = null
        val p = process
        process = null
        if (p != null) {
            runCatching { p.destroy() }
            val exited = runCatching { p.waitFor(120, TimeUnit.MILLISECONDS) }
                .getOrDefault(false)
            if (!exited) {
                runCatching { p.destroyForcibly() }
                runCatching { p.waitFor(200, TimeUnit.MILLISECONDS) }
            }
        }
        if (t != null && t != Thread.currentThread()) {
            runCatching { t.join(200) }
        }
    }

    private fun ensureLine(): SourceDataLine? {
        line?.let { if (it.isOpen) return it }
        return runCatching {
            val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
            val info = DataLine.Info(SourceDataLine::class.java, format)
            if (!AudioSystem.isLineSupported(info)) {
                AppLog.w(TAG, "声卡不支持 ${sampleRate}Hz/${channels}ch/16bit")
                return null
            }
            val l = AudioSystem.getLine(info) as SourceDataLine
            // 缓冲给到 0.4 秒：太小会因调度抖动爆音，太大则 seek 后声音滞后明显
            l.open(format, sampleRate * frameSize * 4 / 10)
            line = l
            l
        }.getOrElse { e ->
            AppLog.w(TAG, "打开声卡失败：${e.message}")
            null
        }
    }

    internal companion object {
        const val TAG = "AudioOutput"

        /**
         * Java Sound 声卡播放了 [playedFrames] 个 48kHz 帧，经过 `atempo = speed` 压缩后，
         * 等价的原始媒体时长 = `playedFrames / sampleRate * speed` 秒。
         */
        internal fun scaleAudioMillis(playedFrames: Long, sampleRate: Int, speed: Float): Long {
            if (playedFrames <= 0L || sampleRate <= 0 || speed <= 0f) return 0L
            return (playedFrames.toDouble() * 1000.0 * speed / sampleRate).roundToLong()
        }

        /**
         * 把倍速拆成多级 `atempo`。
         *
         * 单级 atempo 的合法区间是 0.5~2.0，超出必须串联，否则 ffmpeg 直接报错退出。
         * 本项目的 4× 极速档正好踩在这个边界上，所以不能只拼一个 `atempo=4.0`。
         */
        internal fun buildAtempoChain(target: Float): String {
            if (target <= 0f) return ""
            var remaining = target
            val parts = mutableListOf<String>()
            while (remaining > 2.0f) {
                parts += "atempo=2.0"
                remaining /= 2.0f
            }
            while (remaining < 0.5f) {
                parts += "atempo=0.5"
                remaining /= 0.5f
            }
            if (remaining > 1.001f || remaining < 0.999f) {
                parts += "atempo=%.4f".format(Locale.ROOT, remaining)
            }
            return parts.joinToString(",")
        }

        internal fun buildFfmpegArgs(
            ffmpegPath: String,
            file: File,
            startMillis: Long,
            speed: Float,
            sampleRate: Int,
            channels: Int,
        ): List<String> {
            val args = mutableListOf(
                ffmpegPath,
                "-v", "error",
                "-nostdin",
                "-hide_banner",
            )
            if (startMillis > 0L) {
                args += listOf("-ss", "%.3f".format(Locale.ROOT, startMillis / 1000.0))
            }
            args += listOf(
                "-i", file.absolutePath,
                "-map", "0:a:0",
                "-vn", "-sn", "-dn",
                "-f", "s16le",
                "-acodec", "pcm_s16le",
                "-ar", sampleRate.toString(),
                "-ac", channels.toString(),
            )
            val chain = buildAtempoChain(speed)
            if (chain.isNotEmpty()) {
                args += listOf("-af", chain)
            }
            args += "-"
            return args
        }
    }
}
