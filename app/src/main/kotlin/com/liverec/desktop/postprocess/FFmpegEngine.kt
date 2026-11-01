package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern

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

    private val cachedEncoder = AtomicReference<GpuEncoder?>(null)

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
            cachedEncoder.get()?.let { return@withContext it }

            val testOrder = listOf(GpuEncoder.NVENC, GpuEncoder.QSV, GpuEncoder.AMF)
            for (candidate in testOrder) {
                if (testEncoderAvailable(ffmpegBin, candidate.codecName)) {
                    AppLog.i(TAG, "硬件加速可用，已选择：${candidate.displayName}")
                    cachedEncoder.set(candidate)
                    return@withContext candidate
                }
            }

            AppLog.i(TAG, "未检测到可用的 GPU 编码器，降级使用 CPU libx264")
            val fallback = GpuEncoder.CPU
            cachedEncoder.set(fallback)
            fallback
        }

    private fun testEncoderAvailable(ffmpegBin: String, codec: String): Boolean {
        return try {
            val process = ProcessBuilder(
                ffmpegBin,
                "-nostdin",
                "-f", "lavfi",
                "-i", "color=c=black:s=256x256:d=1",
                "-c:v", codec,
                "-f", "null",
                "-",
            ).redirectErrorStream(true).start()

            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            if (exitCode == 0) true
            else {
                AppLog.i(TAG, "编码器 $codec 测试不可用 (exit=$exitCode): ${output.take(200)}")
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun probeDurationMillis(inputFile: File, ffmpegBin: String = resolveFfmpegPath()): Long =
        withContext(Dispatchers.IO) {
            if (!inputFile.exists()) return@withContext 0L
            try {
                val process = ProcessBuilder(
                    ffmpegBin,
                    "-nostdin",
                    "-i", inputFile.absolutePath,
                ).redirectErrorStream(true).start()

                var durationMillis = 0L
                process.inputStream.bufferedReader().useLines { lines ->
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
                process.waitFor()
                durationMillis
            } catch (e: Exception) {
                AppLog.w(TAG, "获取文件时长失败：${e.message}")
                0L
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
        outputFile.parentFile?.mkdirs()
        val cmd = listOf(
            ffmpegBin,
            "-nostdin",
            "-ss", offsetSeconds.toString(),
            "-i", inputFile.absolutePath,
            "-vframes", "1",
            "-q:v", "2",
            "-y",
            outputFile.absolutePath,
        )
        try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val exitCode = proc.waitFor()
            exitCode == 0 && outputFile.exists() && outputFile.length() > 0
        } catch (e: Exception) {
            AppLog.w(TAG, "提取封面缩略图失败：${e.message}")
            false
        }
    }

    /**
     * 截取视频切片（支持无损秒级提取或硬压制字幕/弹幕）
     */
    suspend fun cutClip(
        inputFile: File,
        outputFile: File,
        startSeconds: Long,
        durationSeconds: Long,
        burnSubtitleFile: File? = null,
        burnDanmakuFile: File? = null,
        subtitleStyle: com.liverec.desktop.translate.SubtitleStyle = com.liverec.desktop.translate.SubtitleStyle.DEFAULT,
        ffmpegBin: String = resolveFfmpegPath(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!inputFile.exists()) return@withContext false
        outputFile.parentFile?.mkdirs()

        val needBurn = (burnSubtitleFile != null && burnSubtitleFile.exists()) ||
            (burnDanmakuFile != null && burnDanmakuFile.exists())

        val cmd = if (!needBurn) {
            listOf(
                ffmpegBin,
                "-nostdin",
                "-ss", startSeconds.toString(),
                "-i", inputFile.absolutePath,
                "-t", durationSeconds.toString(),
                "-c", "copy",
                "-avoid_negative_ts", "make_zero",
                "-y",
                outputFile.absolutePath,
            )
        } else {
            val filters = mutableListOf<String>()
            if (burnSubtitleFile != null && burnSubtitleFile.exists()) {
                val escapedSub = burnSubtitleFile.absolutePath
                    .replace("\\", "/")
                    .replace(":", "\\:")
                    .replace("'", "'\\''")
                val forceStyle = "FontSize=${subtitleStyle.assFontSize},PrimaryColour=${subtitleStyle.assPrimaryColour},Outline=1,Shadow=1,MarginV=${subtitleStyle.assMarginV}"
                filters += "subtitles='$escapedSub':force_style='$forceStyle'"
            }
            if (burnDanmakuFile != null && burnDanmakuFile.exists()) {
                val escapedDanmaku = burnDanmakuFile.absolutePath
                    .replace("\\", "/")
                    .replace(":", "\\:")
                    .replace("'", "'\\''")
                filters += "ass='$escapedDanmaku'"
            }
            val vfString = filters.joinToString(",")

            val encoder = detectEncoder(ffmpegBin)
            val encArgs = encoder.encoderArgs()

            buildList {
                add(ffmpegBin)
                add("-nostdin")
                add("-ss"); add(startSeconds.toString())
                add("-i"); add(inputFile.absolutePath)
                add("-t"); add(durationSeconds.toString())
                add("-vf"); add(vfString)
                addAll(encArgs)
                add("-c:a"); add("aac")
                add("-b:a"); add("192k")
                add("-f"); add("mp4")
                add("-y")
                add(outputFile.absolutePath)
            }
        }
        try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            // 必须把 stderr 读干净：不读的话管道写满，FFmpeg 会阻塞在写日志上永远退不出去
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val exitCode = proc.waitFor()
            val produced = outputFile.exists() && outputFile.length() > 0
            if (exitCode != 0 || !produced) {
                // 静默失败是这里最糟的形态：界面上只看到「已成功导出 0 个切片」，
                // 不知道是源文件没找到、关键帧对不上还是编码器炸了
                AppLog.w(
                    TAG,
                    "切片导出失败：exit=$exitCode 产物=${if (produced) outputFile.length() else 0}B " +
                        "- ${startSeconds}s+${durationSeconds}s 输出=${outputFile.name}\n" +
                        output.lines().takeLast(6).joinToString("\n"),
                )
            }
            exitCode == 0 && produced
        } catch (e: Exception) {
            AppLog.w(TAG, "截取视频切片失败：${e.message}", e)
            false
        }
    }
}
