package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import java.io.BufferedInputStream
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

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
    private var line: SourceDataLine? = null
    private var process: Process? = null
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

    /** 暂停位。pump 看到它就不再读取与写入，避免把 ffmpeg 管道堵死。 */
    @Volatile
    private var paused: Boolean = false

    /** 已经播到第几毫秒。没有声卡时返回 seek 起点，由上层兜底。 */
    val positionMillis: Long
        get() {
            val l = line ?: return baseMillis
            val played = (l.longFramePosition - baselineFrames).coerceAtLeast(0L)
            return baseMillis + played * 1000L / sampleRate
        }

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
    }

    /**
     * 从 [startMillis] 开始出声。[playbackSpeed] 通过 `atempo` 在解码侧完成变速，
     * 这样声卡始终以 48kHz 原速播放，不会因为改采样率而变调。
     */
    fun start(startMillis: Long, playbackSpeed: Float) {
        stopProcess()
        closed = false
        // 新进程不继承上一个的暂停位：否则在暂停状态下 seek 后，
        // pump 会一直空转不读数据，恢复也没声音。
        paused = false
        baseMillis = startMillis.coerceAtLeast(0L)
        speed = playbackSpeed

        val line = ensureLine() ?: run {
            available = false
            AppLog.w(TAG, "没有可用的音频输出设备，本次播放按无声处理")
            return
        }
        available = true

        runCatching {
            line.stop()
            line.flush()
            baselineFrames = line.longFramePosition
            line.start()
        }

        val args = mutableListOf(
            ffmpegPath,
            "-v", "error",
            "-nostdin",
            "-hide_banner",
        )
        if (baseMillis > 0L) {
            args += listOf("-ss", "%.3f".format(baseMillis / 1000.0))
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
        val chain = atempoChain(playbackSpeed)
        if (chain.isNotEmpty()) {
            args += listOf("-af", chain)
        }
        args += "-"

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

    private fun pump(p: Process) {
        val stream = BufferedInputStream(p.inputStream, 64 * 1024)
        val chunk = ByteArray(frameSize * 1024) // 约 21ms 一块
        val line = line ?: return
        try {
            while (running && !closed) {
                // 暂停时**必须停止读取**。
                //
                // 旧实现只调 `line.stop()`，而这里还在往 `line.write()` 写 ——
                // 声卡不消费了，write 就阻塞，ffmpeg 的管道随即被填满，
                // ffmpeg 自己也卡住。恢复时只能播完积压的那几百毫秒，
                // 之后没有新数据了 —— 听起来就是“暂停后没声音”。
                // 卡在 `read` 上时不会阻塞声卡（反正没数据），
                // 卡在 `write` 前也不会—— 因为我们根本不去 write。
                while (paused && !closed) {
                    Thread.sleep(10)
                }
                if (closed) break

                val read = stream.read(chunk)
                if (read <= 0) break
                val usable = read - (read % frameSize)
                if (usable <= 0) continue
                applyVolume(chunk, usable)
                // 暂停可能刚好落在 read 与 write 之间。此时声卡已停，
                // 再 write 会阻塞在这一块上（要等恢复才解开）。丢掉这一块
                // 最多 21ms 的音频，比让 pump 卡死在 write 里划算。
                if (paused) continue
                line.write(chunk, 0, usable)
            }
        } catch (e: Exception) {
            if (!closed) AppLog.w(TAG, "音频输出中断：${e.message}")
        } finally {
            runCatching { stream.close() }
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
        // 先置位，pump 下一轮就不再读、不再写；再停声卡。
        // 顺序不能反：先 stop 声卡的话，pump 可能正好在 write 里阻塞，
        // 那一块数据就丢了。
        paused = true
        runCatching {
            // flush 是这里的关键：stop() 只是停止消费，缓冲区里还压着最多 400ms
            // 的数据。不丢掉的话，恢复时先灌出来的是暂停前那一段，听感就是
            // “恢复后声音对不上 / 像是没声”。flush 同时会把阻塞中的 write 解开。
            line?.stop()
            line?.flush()
        }
    }

    fun resume() {
        if (!running || closed) return
        paused = false
        runCatching { line?.start() }
    }

    fun stop() {
        closed = true
        running = false
        // 叫醒可能还在暂停空转的 pump 线程，否则它要等 10ms 才能看到 closed。
        paused = false
        stopProcess()
        runCatching {
            line?.stop()
            line?.flush()
        }
    }

    /** 彻底释放声卡，退出播放器时调用。 */
    fun release() {
        stop()
        runCatching { line?.close() }
        line = null
        available = false
    }

    private fun stopProcess() {
        running = false
        val t = thread
        thread = null
        val p = process
        process = null
        if (p != null) {
            runCatching { p.destroy() }
            val exited = runCatching { p.waitFor(120, java.util.concurrent.TimeUnit.MILLISECONDS) }
                .getOrDefault(false)
            if (!exited) runCatching { p.destroyForcibly() }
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

    /**
     * 把倍速拆成多级 `atempo`。
     *
     * 单级 atempo 的合法区间是 0.5~2.0，超出必须串联，否则 ffmpeg 直接报错退出。
     * 本项目的 4× 极速档正好踩在这个边界上，所以不能只拼一个 `atempo=4.0`。
     */
    private fun atempoChain(target: Float): String {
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
            parts += "atempo=%.4f".format(remaining)
        }
        return parts.joinToString(",")
    }

    private companion object {
        const val TAG = "AudioOutput"
    }
}
