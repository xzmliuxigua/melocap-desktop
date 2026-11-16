package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.concurrent.thread

enum class GpuEncoder(val codecName: String, val displayName: String) {
    NVENC("h264_nvenc", "NVIDIA NVENC"),
    QSV("h264_qsv", "Intel QuickSync"),
    AMF("h264_amf", "AMD AMF"),
    CPU("libx264", "CPU (x264)");

    fun encoderArgs(): List<String> = when (this) {
        NVENC -> listOf("-c:v", "h264_nvenc", "-preset", "p4", "-cq", "23")
        QSV -> listOf("-c:v", "h264_qsv", "-global_quality", "23")
        AMF -> listOf("-c:v", "h264_amf", "-rc", "cqp", "-qp_p", "23")
        CPU -> listOf("-c:v", "libx264", "-preset", "fast", "-crf", "23")
    }
}

data class FFmpegProgress(
    val timeMillis: Long = 0L,
    val speed: Float = 0f,
    val fps: Float = 0f,
    val percentage: Float = 0f,
)

object FFmpegEngine {

    private const val TAG = "FFmpegEngine"
    private const val ENCODER_PROBE_TIMEOUT_SEC = 10L
    private const val DURATION_PROBE_TIMEOUT_MILLIS = 15_000L
    private const val COVER_EXTRACT_TIMEOUT_SEC = 30L

    /** 按 ffmpeg 可执行路径分别缓存探测结果，修改路径后无需重启应用。 */
    private val cachedEncoders = ConcurrentHashMap<String, GpuEncoder>()

    /** 转义文件路径以安全嵌入 `-vf ass=...` 两级滤镜语法（处理 Windows 盘符冒号、引号、括号与逗号等）。 */
    internal fun escapeFilterPath(file: File): String = file.absolutePath
        .replace("\\", "/")
        .replace(":", "\\\\:")
        .replace("'", "\\\\\\'")
        .replace("[", "\\[")
        .replace("]", "\\]")
        .replace(",", "\\,")
        .replace(";", "\\;")

    internal fun assFilterFor(assFile: File): String = "ass=${escapeFilterPath(assFile)}"

    internal fun clearEncoderCacheForTest() {
        cachedEncoders.clear()
    }

    private val timePattern = Pattern.compile("""time=(\d{2}):(\d{2}):(\d{2})\.(\d{2,3})""")
    private val speedPattern = Pattern.compile("""speed=\s*([\d.]+)x""")
    private val fpsPattern = Pattern.compile("""fps=\s*([\d.]+)""")
    private val durationPattern = Pattern.compile("""Duration:\s*(\d{2}):(\d{2}):(\d{2})\.(\d{2,3})""")

    fun resolveFfmpegPath(configuredPath: String = ""): String {
        if (configuredPath.isNotBlank()) {
            val file = File(configuredPath)
            if (file.exists() && file.canExecute()) return file.absolutePath
        }

        val candidates = listOf(
            """C:\ffmpeg\ffmpeg-8.1.2-essentials_build\bin\ffmpeg.exe""",
            """C:\ffmpeg\bin\ffmpeg.exe""",
            """C:\Program Files\ffmpeg\bin\ffmpeg.exe""",
        )
        for (c in candidates) {
            val file = File(c)
            if (file.exists()) return file.absolutePath
        }

        return "ffmpeg"
    }

    fun resolveFfprobePath(ffmpegPath: String): String {
        val ffmpegFile = File(ffmpegPath)
        if (ffmpegFile.isAbsolute) {
            val probeCandidate = File(ffmpegFile.parentFile, "ffprobe.exe")
            if (probeCandidate.exists()) return probeCandidate.absolutePath
        }
        return "ffprobe"
    }

    suspend fun detectEncoder(ffmpegBin: String = resolveFfmpegPath()): GpuEncoder =
        withContext(Dispatchers.IO) {
            cachedEncoders[ffmpegBin]?.let { return@withContext it }

            val testOrder = listOf(GpuEncoder.NVENC, GpuEncoder.QSV, GpuEncoder.AMF)
            for (candidate in testOrder) {
                if (testEncoderAvailable(ffmpegBin, candidate.codecName)) {
                    AppLog.i(TAG, "硬件加速可用，已选择：${candidate.displayName}")
                    cachedEncoders[ffmpegBin] = candidate
                    return@withContext candidate
                }
            }

            AppLog.i(TAG, "未检测到可用的 GPU 编码器，降级使用 CPU libx264")
            val fallback = GpuEncoder.CPU
            cachedEncoders[ffmpegBin] = fallback
            fallback
        }

    private fun testEncoderAvailable(ffmpegBin: String, codec: String): Boolean {
        var process: Process? = null
        return try {
            process = ProcessBuilder(
                ffmpegBin,
                "-nostdin",
                "-f", "lavfi",
                "-i", "color=c=black:s=256x256:d=1",
                "-c:v", codec,
                "-f", "null",
                "-",
            ).redirectErrorStream(true).start()

            val buf = StringBuilder()
            val reader = thread(isDaemon = true, name = "ffmpeg-probe-enc") {
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                        val tmp = CharArray(1024)
                        while (true) {
                            val n = r.read(tmp)
                            if (n < 0) break
                            if (buf.length < 4096) buf.append(tmp, 0, minOf(n, 4096 - buf.length))
                        }
                    }
                }
            }
            val finished = process.waitFor(ENCODER_PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(500)
                AppLog.w(TAG, "编码器 $codec 测试超时，已强制终止")
                return false
            }
            reader.join(1_000)
            val exitCode = process.exitValue()
            if (exitCode == 0) {
                true
            } else {
                AppLog.i(TAG, "编码器 $codec 测试不可用 (exit=$exitCode): ${buf.toString().take(200)}")
                false
            }
        } catch (e: Exception) {
            false
        } finally {
            process?.let { if (it.isAlive) it.destroyForcibly() }
        }
    }

    suspend fun probeDurationMillis(inputFile: File, ffmpegBin: String = resolveFfmpegPath()): Long =
        withContext(Dispatchers.IO) {
            if (!inputFile.exists()) return@withContext 0L
            var process: Process? = null
            try {
                coroutineScope {
                    val proc = ProcessBuilder(
                        ffmpegBin,
                        "-nostdin",
                        "-i", inputFile.absolutePath,
                    ).redirectErrorStream(true).start()
                    process = proc

                    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                        if (proc.isAlive) proc.destroyForcibly()
                    }
                    val watchdog = launch {
                        delay(DURATION_PROBE_TIMEOUT_MILLIS)
                        if (proc.isAlive) {
                            proc.destroyForcibly()
                            AppLog.w(TAG, "获取文件时长超时，已终止探测：${inputFile.name}")
                        }
                    }

                    var durationMillis = 0L
                    try {
                        proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            for (line in lines) {
                                val m = durationPattern.matcher(line)
                                if (m.find()) {
                                    val h = m.group(1).toLong()
                                    val min = m.group(2).toLong()
                                    val s = m.group(3).toLong()
                                    val fracStr = m.group(4).padEnd(3, '0').take(3)
                                    val ms = fracStr.toLong()
                                    durationMillis = ((h * 3600 + min * 60 + s) * 1000) + ms
                                    break
                                }
                            }
                        }
                        proc.waitFor(3, TimeUnit.SECONDS)
                        durationMillis
                    } finally {
                        watchdog.cancel()
                        cancelHandle?.dispose()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "获取文件时长失败：${e.message}")
                0L
            } finally {
                process?.let { if (it.isAlive) it.destroyForcibly() }
            }
        }

    suspend fun execute(
        args: List<String>,
        ffmpegBin: String = resolveFfmpegPath(),
        totalDurationMillis: Long = 0L,
        onProgress: (FFmpegProgress) -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        val fullCommand = listOf(ffmpegBin, "-nostdin", "-hide_banner") + args
        AppLog.i(TAG, "执行 FFmpeg 命令：${fullCommand.joinToString(" ")}")

        val process = try {
            ProcessBuilder(fullCommand)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            AppLog.e(TAG, "启动 FFmpeg 进程失败：${e.message}", e)
            return@withContext false
        }

        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            if (process.isAlive) process.destroyForcibly()
        }
        try {
            val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
            var lastProgress = FFmpegProgress()

            while (true) {
                if (!currentCoroutineContext().isActive) {
                    process.destroyForcibly()
                    AppLog.i(TAG, "协程被取消，已强制终止 FFmpeg 进程")
                    return@withContext false
                }

                val line = reader.readLine() ?: break

                var updated = false
                val timeMatcher = timePattern.matcher(line)
                var currentMillis = lastProgress.timeMillis
                if (timeMatcher.find()) {
                    val h = timeMatcher.group(1).toLong()
                    val m = timeMatcher.group(2).toLong()
                    val s = timeMatcher.group(3).toLong()
                    val fracStr = timeMatcher.group(4).padEnd(3, '0').take(3)
                    val ms = fracStr.toLong()
                    currentMillis = ((h * 3600 + m * 60 + s) * 1000) + ms
                    updated = true
                }

                var speed = lastProgress.speed
                val speedMatcher = speedPattern.matcher(line)
                if (speedMatcher.find()) {
                    speed = speedMatcher.group(1).toFloatOrNull() ?: speed
                    updated = true
                }

                var fps = lastProgress.fps
                val fpsMatcher = fpsPattern.matcher(line)
                if (fpsMatcher.find()) {
                    fps = fpsMatcher.group(1).toFloatOrNull() ?: fps
                    updated = true
                }

                if (updated) {
                    val percentage = if (totalDurationMillis > 0L) {
                        (currentMillis.toFloat() / totalDurationMillis).coerceIn(0f, 1f)
                    } else 0f
                    lastProgress = FFmpegProgress(currentMillis, speed, fps, percentage)
                    onProgress(lastProgress)
                }
            }

            val exitCode = process.waitFor()
            if (exitCode == 0) {
                onProgress(FFmpegProgress(totalDurationMillis, lastProgress.speed, lastProgress.fps, 1f))
                AppLog.i(TAG, "FFmpeg 执行成功")
                true
            } else {
                AppLog.e(TAG, "FFmpeg 执行退出异常 code=$exitCode")
                false
            }
        } finally {
            cancelHandle?.dispose()
            if (process.isAlive) {
                process.destroyForcibly()
            }
        }
    }

    /**
     * 从视频文件截取一张关键帧封面图
     */
    suspend fun extractCover(
        inputFile: File,
        outputFile: File,
        offsetSeconds: Int = 3,
        ffmpegBin: String = resolveFfmpegPath(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!inputFile.exists()) return@withContext false
        val parent = outputFile.absoluteFile.parentFile?.apply { mkdirs() }
        val tmpFile = File.createTempFile(".cover.", ".jpg.tmp", parent)
        val cmd = listOf(
            ffmpegBin,
            "-nostdin",
            "-ss", offsetSeconds.coerceAtLeast(0).toString(),
            "-i", inputFile.absolutePath,
            "-vframes", "1",
            "-q:v", "2",
            "-f", "image2",
            "-y",
            tmpFile.absolutePath,
        )
        var proc: Process? = null
        try {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            proc = p
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                if (p.isAlive) p.destroyForcibly()
            }
            val drain = thread(isDaemon = true, name = "ffmpeg-cover-stderr") {
                runCatching { p.inputStream.copyTo(java.io.OutputStream.nullOutputStream()) }
            }
            try {
                val finished = p.waitFor(COVER_EXTRACT_TIMEOUT_SEC, TimeUnit.SECONDS)
                if (!finished) {
                    p.destroyForcibly()
                    drain.join(500)
                    AppLog.w(TAG, "提取封面缩略图超时：${inputFile.name}")
                    return@withContext false
                }
                drain.join(500)
                val ok = p.exitValue() == 0 && tmpFile.exists() && tmpFile.length() > 0L
                ok && AtomicFiles.promoteTemp(tmpFile, outputFile, replaceExisting = true)
            } finally {
                cancelHandle?.dispose()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "提取封面缩略图失败：${e.message}")
            false
        } finally {
            proc?.let { if (it.isAlive) it.destroyForcibly() }
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    /**
     * 截取视频切片（支持无损秒级提取或硬压制弹幕）
     */
    suspend fun cutClip(
        inputFile: File,
        outputFile: File,
        startSeconds: Long,
        durationSeconds: Long,
        burnDanmakuFile: File? = null,
        ffmpegBin: String = resolveFfmpegPath(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!inputFile.exists() || durationSeconds <= 0L) return@withContext false
        val parent = outputFile.absoluteFile.parentFile?.apply { mkdirs() }
        val tmpFile = File.createTempFile(".${outputFile.nameWithoutExtension}.", ".tmp", parent)

        val needBurn = burnDanmakuFile != null && burnDanmakuFile.exists()
        val cmdAttempts: List<Pair<String, List<String>>> = if (!needBurn) {
            listOf(
                "无损切片" to listOf(
                    ffmpegBin,
                    "-nostdin",
                    "-ss", startSeconds.coerceAtLeast(0L).toString(),
                    "-i", inputFile.absolutePath,
                    "-t", durationSeconds.toString(),
                    "-c", "copy",
                    "-avoid_negative_ts", "make_zero",
                    "-f", "mp4",
                    "-y",
                    tmpFile.absolutePath,
                )
            )
        } else {
            val vfString = assFilterFor(burnDanmakuFile!!)
            val primary = detectEncoder(ffmpegBin)
            val encoders = if (primary != GpuEncoder.CPU) {
                listOf(primary, GpuEncoder.CPU)
            } else {
                listOf(GpuEncoder.CPU)
            }
            encoders.map { enc ->
                enc.displayName to buildList {
                    add(ffmpegBin)
                    add("-nostdin")
                    add("-ss"); add(startSeconds.coerceAtLeast(0L).toString())
                    add("-i"); add(inputFile.absolutePath)
                    add("-t"); add(durationSeconds.toString())
                    add("-vf"); add(vfString)
                    addAll(enc.encoderArgs())
                    add("-c:a"); add("aac")
                    add("-b:a"); add("192k")
                    add("-f"); add("mp4")
                    add("-y")
                    add(tmpFile.absolutePath)
                }
            }
        }

        try {
            for ((label, cmd) in cmdAttempts) {
                if (tmpFile.exists()) tmpFile.delete()
                val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                    if (proc.isAlive) proc.destroyForcibly()
                }
                val output = try {
                    // 必须把 stderr 读干净：不读的话管道写满，FFmpeg 会阻塞在写日志上永远退不出去
                    val text = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val exitCode = proc.waitFor()
                    val produced = tmpFile.exists() && tmpFile.length() > 0L
                    if (exitCode == 0 && produced) {
                        if (AtomicFiles.promoteTemp(tmpFile, outputFile, replaceExisting = true)) {
                            return@withContext true
                        }
                        AppLog.w(TAG, "切片输出替换目标失败：${outputFile.absolutePath}")
                        return@withContext false
                    }
                    text
                } finally {
                    cancelHandle?.dispose()
                    if (proc.isAlive) proc.destroyForcibly()
                }
                AppLog.w(
                    TAG,
                    "切片导出失败（$label）：- ${startSeconds}s+${durationSeconds}s 输出=${outputFile.name}\n" +
                        output.lines().takeLast(6).joinToString("\n"),
                )
            }
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "截取视频切片失败：${e.message}", e)
            false
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }
}
