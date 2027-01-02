package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import java.io.BufferedInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.roundToLong

/**
 * FFmpeg 解 PCM → Java Sound。声卡实际播出的采样给视频提供主时钟；没有可用声卡时，
 * 播放器退回系统时钟。远程输入仍限速解码到 EOF，不依赖声卡来确认音轨可播放。
 * 暂停丢弃声卡缓冲，下次从已播出的精确位置重新解码。
 */
class AudioOutput(
    private val ffmpegPath: String,
    private val input: MediaInput,
    private val sampleRate: Int = 48_000,
    private val channels: Int = 2,
) : AutoCloseable {
    constructor(
        ffmpegPath: String,
        file: File,
        sampleRate: Int = 48_000,
        channels: Int = 2,
    ) : this(ffmpegPath, MediaInput.LocalFile(file), sampleRate, channels)

    private class Decoder(
        val process: Process,
        val line: SourceDataLine?,
        val flvFeedSession: FlvFeedSession? = null,
        val usedFastFlvSeek: Boolean = false,
        val startGate: CountDownLatch? = null,
    ) {
        lateinit var worker: Thread
        @Volatile var framesDecoded = 0L
        @Volatile var framesWritten = 0L
        @Volatile var finished = false
    }

    private val frameSize = channels * 2 // 16bit 小端
    private val stateLock = Any()

    @Volatile private var line: SourceDataLine? = null
    @Volatile private var decoder: Decoder? = null
    @Volatile private var failedToStart = false
    @Volatile private var baseMillis = 0L
    @Volatile private var baselineFrames = 0L
    @Volatile private var volume = 1f
    @Volatile private var speed = 1f
    @Volatile private var pausedPositionMillis = -1L
    @Volatile private var released = false

    /** false 时上层必须走系统时钟。 */
    val available: Boolean
        get() {
            if (line?.isOpen != true || failedToStart) return false
            val run = decoder ?: return true
            return !run.finished || run.framesWritten > 0L
        }

    internal val failedBeforeSamples: Boolean
        get() = failedToStart || decoder?.let { it.finished && it.framesDecoded == 0L } == true

    /** 解码结束且已写入声卡的采样全部播完（无声卡时只需等解码结束）。 */
    internal val isExhausted: Boolean
        get() {
            val run = decoder ?: return false
            if (!run.finished) return false
            val output = run.line ?: return true
            return output.longFramePosition - baselineFrames >= run.framesWritten
        }

    val positionMillis: Long
        get() {
            val frozen = pausedPositionMillis
            if (frozen >= 0L) return frozen
            val output = line ?: return baseMillis
            val played = (output.longFramePosition - baselineFrames).coerceAtLeast(0L)
            return baseMillis + scaleAudioMillis(played, sampleRate, speed)
        }

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
    }

    /** [startPaused] 只准备声卡；[resume] 时才从该位置启动解码。 */
    fun start(startMillis: Long, playbackSpeed: Float, startPaused: Boolean = false) {
        start(startMillis, playbackSpeed, startPaused, precomputedFlvPlan = null, skipAutoFlvLocate = false, awaitGate = false)
    }

    internal fun start(
        startMillis: Long,
        playbackSpeed: Float,
        startPaused: Boolean = false,
        precomputedFlvPlan: FlvSeekPlan? = null,
        skipAutoFlvLocate: Boolean = false,
        awaitGate: Boolean = false,
    ) {
        val localFile = (input as? MediaInput.LocalFile)?.file?.takeIf { !input.isLive && !startPaused }
        val flvPlan = when {
            precomputedFlvPlan != null -> precomputedFlvPlan
            skipAutoFlvLocate || localFile == null -> null
            else -> {
                val safeStart = startMillis.coerceAtLeast(0L)
                FlvFastSeeker.locate(localFile, safeStart, requireVideoKeyframe = true)
                    ?: FlvFastSeeker.locate(localFile, safeStart, requireVideoKeyframe = false)
            }
        }
        synchronized(stateLock) {
            if (released) return
            stopDecoderLocked(closeLine = false)
            baseMillis = if (input.isLive) 0L else startMillis.coerceAtLeast(0L)
            speed = playbackSpeed.coerceIn(0.25f, 4.0f)
            pausedPositionMillis = if (startPaused) baseMillis else -1L
            failedToStart = false

            var output = ensureLine()
            baselineFrames = output?.longFramePosition ?: 0L
            if (startPaused) return
            if (output != null && !awaitGate) {
                try {
                    output.start()
                } catch (e: Exception) {
                    AppLog.w(TAG, "启动声卡失败：${e.message}")
                    resetLineLocked(close = true)
                    output = null
                }
            }
            if (output == null && !input.isRemote) return

            val gate = if (awaitGate && output != null) CountDownLatch(1) else null
            launchDecoderLocked(output, flvPlan, gate)
        }
    }

    /** 打开并行预热音频的起播门闩，使声卡与视频首帧同步开始。 */
    internal fun releasePlaybackGate() {
        decoder?.startGate?.countDown()
    }

    private fun launchDecoderLocked(
        output: SourceDataLine?,
        flvPlan: FlvSeekPlan?,
        startGate: CountDownLatch? = null,
    ): Boolean {
        val args = buildFfmpegArgs(
            ffmpegPath = ffmpegPath,
            input = input,
            startMillis = baseMillis,
            speed = speed,
            sampleRate = sampleRate,
            channels = channels,
            paceInput = output == null,
            flvSeekPlan = flvPlan,
        )
        val p = try {
            val builder = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD)
            stripProxyEnvironment(builder.environment())
            builder.start()
        } catch (e: Exception) {
            AppLog.w(TAG, "音频解码进程起不来：${e.message}")
            failedToStart = true
            startGate?.countDown()
            resetLineLocked(close = true)
            return false
        }
        val feed = try {
            if (flvPlan != null) {
                FlvFastSeeker.startFeeder(
                    plan = flvPlan,
                    targetOutput = p.outputStream,
                    threadName = "liverec-flv-afeed",
                )
            } else {
                null
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "启动音频 FLV 喂流失败：${e.message}")
            p.terminatePlayerProcess()
            failedToStart = true
            startGate?.countDown()
            resetLineLocked(close = true)
            return false
        }
        val run = Decoder(p, output, feed, usedFastFlvSeek = flvPlan != null, startGate = startGate)
        return try {
            run.worker = Thread({ pump(run) }, "liverec-audio").apply { isDaemon = true }
            decoder = run
            run.worker.start()
            true
        } catch (e: Exception) {
            decoder = null
            feed?.markClosed()
            p.terminatePlayerProcess()
            feed?.close()
            failedToStart = true
            startGate?.countDown()
            resetLineLocked(close = true)
            AppLog.w(TAG, "启动音频读取线程失败：${e.message}")
            false
        }
    }

    private fun pump(run: Decoder) {
        val chunk = ByteArray(frameSize * 1024) // 约 21ms；整帧读取，避免管道短读破坏 PCM 对齐
        var switchedToFallback = false
        var gateOpened = run.startGate == null
        try {
            BufferedInputStream(run.process.inputStream, 64 * 1024).use { stream ->
                while (decoder === run) {
                    val read = stream.readNBytes(chunk, 0, chunk.size)
                    val usable = read - read % frameSize
                    if (usable <= 0 || decoder !== run) break
                    if (!gateOpened) {
                        val gate = run.startGate
                        while (decoder === run && !released && gate != null && gate.count > 0L) {
                            gate.await(20L, TimeUnit.MILLISECONDS)
                        }
                        if (decoder !== run || released) break
                        val startedOk = synchronized(stateLock) {
                            if (decoder !== run || released) {
                                false
                            } else {
                                val out = run.line
                                if (out != null) {
                                    try {
                                        out.flush()
                                        baselineFrames = out.longFramePosition
                                        out.start()
                                        true
                                    } catch (e: Exception) {
                                        AppLog.w(TAG, "门闩放行后启动声卡失败：${e.message}")
                                        failedToStart = true
                                        resetLineLocked(close = true)
                                        false
                                    }
                                } else {
                                    true
                                }
                            }
                        }
                        if (!startedOk) break
                        gateOpened = true
                    }
                    run.framesDecoded += usable / frameSize
                    run.line?.let { output ->
                        applyVolume(chunk, usable)
                        run.framesWritten += output.write(chunk, 0, usable) / frameSize
                    }
                }
            }
        } catch (e: Exception) {
            if (decoder === run) AppLog.w(TAG, "音频输出中断：${e.message}")
        } finally {
            run.flvFeedSession?.markClosed()
            if (decoder === run && run.framesDecoded == 0L && run.usedFastFlvSeek && !released) {
                run.process.terminatePlayerProcess()
                run.flvFeedSession?.close()
                synchronized(stateLock) {
                    if (decoder === run && !released) {
                        AppLog.w(TAG, "FLV 快速定位音频流未产出采样，自动回退常规模式")
                        runCatching {
                            run.line?.flush()
                            baselineFrames = run.line?.longFramePosition ?: 0L
                        }
                        switchedToFallback = launchDecoderLocked(run.line, flvPlan = null, startGate = run.startGate)
                    }
                }
            } else {
                if (decoder === run) {
                    run.process.terminatePlayerProcess()
                    run.flvFeedSession?.close()
                }
            }
            if (!switchedToFallback) {
                run.startGate?.countDown()
                run.finished = true
                if (decoder === run && run.framesDecoded == 0L) {
                    AppLog.w(TAG, "音频进程退出前未产出采样，标记音频时钟不可用")
                }
            }
        }
    }

    /** 在 PCM 上调音量，声卡无需支持 MASTER_GAIN。 */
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
            if (released || pausedPositionMillis >= 0L) return
            pausedPositionMillis = positionMillis
            stopDecoderLocked(closeLine = false)
        }
    }

    fun resume() {
        synchronized(stateLock) {
            val resumeAt = pausedPositionMillis
            if (released || resumeAt < 0L) return
            start(resumeAt, speed, startPaused = false)
        }
    }

    /** 回收本次输出；保留调用 start() 开始下一次输出的能力。 */
    fun stop() {
        synchronized(stateLock) {
            pausedPositionMillis = -1L
            stopDecoderLocked(closeLine = true)
        }
    }

    /** 彻底释放声卡，之后不能再拉起进程。 */
    fun release() {
        synchronized(stateLock) {
            released = true
            stop()
        }
    }

    override fun close() = release()

    private fun stopDecoderLocked(closeLine: Boolean) {
        val run = decoder
        decoder = null
        // 先让 write() 解除阻塞，再结束子进程，最后回收读线程。
        resetLineLocked(closeLine)
        if (run == null) return
        run.startGate?.countDown()
        run.flvFeedSession?.markClosed()
        run.process.terminatePlayerProcess()
        run.flvFeedSession?.close()
        try {
            run.worker.join(250L)
            if (run.worker.isAlive) {
                resetLineLocked(close = true)
                run.worker.interrupt()
                run.worker.join(250L)
                if (run.worker.isAlive) AppLog.w(TAG, "音频读取线程未在关闭预算内退出")
            }
        } catch (_: InterruptedException) {
            resetLineLocked(close = true)
            run.worker.interrupt()
            Thread.currentThread().interrupt()
        }
    }

    private fun resetLineLocked(close: Boolean) {
        val output = line ?: return
        if (close) line = null
        try {
            output.stop()
            output.flush()
        } catch (e: Exception) {
            AppLog.w(TAG, "停止声卡输出失败：${e.message}")
        } finally {
            if (close) runCatching { output.close() }.onFailure { AppLog.w(TAG, "关闭声卡失败：${it.message}") }
        }
    }

    private fun ensureLine(): SourceDataLine? {
        line?.let { if (it.isOpen) return it }
        val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
        val info = DataLine.Info(SourceDataLine::class.java, format)
        val output = try {
            AudioSystem.getLine(info) as SourceDataLine
        } catch (e: Exception) {
            AppLog.w(TAG, "没有可用的音频输出设备：${e.message}")
            return null
        }
        return try {
            // 0.4 秒缓冲：太小会爆音，太大则 seek 后声音滞后明显。
            output.open(format, sampleRate * frameSize * 4 / 10)
            line = output
            output
        } catch (e: Exception) {
            runCatching { output.close() }.onFailure { AppLog.w(TAG, "关闭未就绪的声卡失败：${it.message}") }
            AppLog.w(TAG, "打开声卡失败：${e.message}")
            null
        }
    }

    internal companion object {
        private const val TAG = "AudioOutput"

        /** atempo = speed；每一帧声卡采样对应 speed 倍媒体时间。 */
        internal fun scaleAudioMillis(playedFrames: Long, sampleRate: Int, speed: Float): Long {
            if (playedFrames <= 0L || sampleRate <= 0 || speed <= 0f) return 0L
            return (playedFrames.toDouble() * 1000.0 * speed / sampleRate).roundToLong()
        }

        /** 单级限制在 0.5~2.0，所以 4× 等档位用多级串联。 */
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
            flvSeekPlan: FlvSeekPlan? = null,
            extraAudioFilters: List<String> = emptyList(),
        ): List<String> = buildFfmpegArgs(
            ffmpegPath,
            MediaInput.LocalFile(file),
            startMillis,
            speed,
            sampleRate,
            channels,
            flvSeekPlan = flvSeekPlan,
            extraAudioFilters = extraAudioFilters,
        )

        internal fun buildFfmpegArgs(
            ffmpegPath: String,
            input: MediaInput,
            startMillis: Long,
            speed: Float,
            sampleRate: Int,
            channels: Int,
            paceInput: Boolean = false,
            flvSeekPlan: FlvSeekPlan? = null,
            extraAudioFilters: List<String> = emptyList(),
        ): List<String> = buildList {
            if (flvSeekPlan != null) {
                addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
                addAll(listOf("-f", "flv", "-i", "pipe:0"))
                if (flvSeekPlan.deltaMillis > 0L) {
                    addAll(listOf("-ss", "%.3f".format(Locale.ROOT, flvSeekPlan.deltaMillis / 1000.0)))
                }
                addAll(listOf(
                    "-map", "0:a:0", "-vn", "-sn", "-dn", "-f", "s16le",
                    "-acodec", "pcm_s16le", "-ar", sampleRate.toString(), "-ac", channels.toString(),
                ))
            } else {
                val location = requireNotNull(input.audioLocation())
                addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
                addAll(input.decoderInputOptions(location, startMillis))
                if (paceInput && !input.isLive) addAll(listOf("-readrate", speed.toString()))
                addAll(listOf(
                    "-i", location, "-map", "0:a:0", "-vn", "-sn", "-dn", "-f", "s16le",
                    "-acodec", "pcm_s16le", "-ar", sampleRate.toString(), "-ac", channels.toString(),
                ))
            }
            val filterParts = ArrayList<String>(extraAudioFilters.size + 1)
            val chain = buildAtempoChain(speed)
            if (chain.isNotEmpty()) filterParts += chain
            extraAudioFilters.forEach { step ->
                val trimmed = step.trim()
                if (trimmed.isNotEmpty()) filterParts += trimmed
            }
            if (filterParts.isNotEmpty()) addAll(listOf("-af", filterParts.joinToString(",")))
            add("-")
        }
    }
}
