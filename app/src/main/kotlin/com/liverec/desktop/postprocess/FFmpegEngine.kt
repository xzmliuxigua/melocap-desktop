package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.editing.secondsOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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

    fun encoderArgs(): List<String> = encoderArgs(23)

    fun encoderArgs(qualityCrf: Int): List<String> {
        val q = qualityCrf.coerceIn(10, 40).toString()
        return when (this) {
            NVENC -> listOf("-c:v", "h264_nvenc", "-preset", "p4", "-cq", q)
            QSV -> listOf("-c:v", "h264_qsv", "-global_quality", q)
            AMF -> listOf("-c:v", "h264_amf", "-rc", "cqp", "-qp_p", q)
            CPU -> listOf("-c:v", "libx264", "-preset", "fast", "-crf", q)
        }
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
    private const val COVER_SCALE_FILTER = "scale='min(640,iw)':-2"
    private const val MAX_PATH_CACHE_ENTRIES = 64

    private data class BundledDiscoveryKey(
        val jpackageAppPath: String?,
        val composeResourcesDir: String?,
        val userDir: String?,
    )

    private data class ResolvedPathCacheKey(
        val inputPath: String,
        val discoveryKey: BundledDiscoveryKey,
    )

    private data class CachedToolPath(
        val path: String,
        val checkExecutable: Boolean,
    ) {
        fun isStillValid(): Boolean {
            if (path == "ffmpeg" || path == "ffprobe") return false
            val file = File(path)
            return file.isFile && (!checkExecutable || file.canExecute())
        }
    }

    private val defaultSystemFfmpegCandidates = listOf(
        File("""C:\ffmpeg\ffmpeg-8.1.2-essentials_build\bin\ffmpeg.exe"""),
        File("""C:\ffmpeg\bin\ffmpeg.exe"""),
        File("""C:\Program Files\ffmpeg\bin\ffmpeg.exe"""),
    )

    private val processLauncherFile: File? by lazy {
        runCatching {
            ProcessHandle.current().info().command().orElse(null)
        }.onFailure {
            AppLog.w(TAG, "读取当前程序路径失败：${it.message}", it)
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { File(it) }
    }

    private val codeLocationDir: File? by lazy {
        val codeSourceFile = runCatching {
            FFmpegEngine::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { File(it) }
        }.onFailure {
            AppLog.w(TAG, "读取应用代码目录失败：${it.message}", it)
        }.getOrNull()
        codeSourceFile?.let { if (it.isDirectory) it else it.absoluteFile.parentFile }
    }

    @Volatile
    private var cachedBundledToolDirs: Pair<BundledDiscoveryKey, List<File>>? = null

    private val cachedFfmpegPaths = ConcurrentHashMap<ResolvedPathCacheKey, CachedToolPath>()
    private val cachedFfprobePaths = ConcurrentHashMap<ResolvedPathCacheKey, CachedToolPath>()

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

    internal fun clearPathCacheForTest() {
        cachedBundledToolDirs = null
        cachedFfmpegPaths.clear()
        cachedFfprobePaths.clear()
    }

    private val timePattern = Pattern.compile("""time=(\d{2}):(\d{2}):(\d{2})\.(\d{2,3})""")
    private val speedPattern = Pattern.compile("""speed=\s*([\d.]+)x""")
    private val fpsPattern = Pattern.compile("""fps=\s*([\d.]+)""")
    private val durationPattern = Pattern.compile("""Duration:\s*(\d{2}):(\d{2}):(\d{2})\.(\d{2,3})""")
    private val progressOnlyPattern = Pattern.compile("""^\s*(?:frame=|size=).*time=.*(?:bitrate=|speed=)""")
    private const val STDERR_TAIL_LINES = 20

    private fun currentBundledDiscoveryKey(): BundledDiscoveryKey = BundledDiscoveryKey(
        jpackageAppPath = System.getProperty("jpackage.app-path"),
        composeResourcesDir = System.getProperty("compose.application.resources.dir"),
        userDir = System.getProperty("user.dir"),
    )

    /** 按安装目录、Compose 资源目录、当前进程、代码位置与工作目录的顺序发现随包工具目录（进程级缓存）。 */
    internal fun discoverBundledToolDirs(): List<File> = discoverBundledToolDirs(bypassCache = false)

    private fun discoverBundledToolDirs(bypassCache: Boolean): List<File> {
        val key = currentBundledDiscoveryKey()
        if (!bypassCache) {
            cachedBundledToolDirs?.let { (cachedKey, dirs) ->
                if (cachedKey == key) return dirs
            }
        }
        val computed = computeBundledToolDirs(key)
        cachedBundledToolDirs = key to computed
        return computed
    }

    private fun computeBundledToolDirs(key: BundledDiscoveryKey): List<File> {
        val directories = linkedSetOf<File>()

        fun addDirectory(directory: File?) {
            if (directory?.isDirectory == true) {
                directories += directory.absoluteFile.toPath().normalize().toFile()
            }
        }

        fun addLauncherDirectories(launcher: File?) {
            val parent = launcher?.absoluteFile?.parentFile ?: return
            addDirectory(parent)
            addDirectory(File(parent, "app"))
            addDirectory(File(parent, "bin"))
        }

        fun propertyFile(value: String?): File? = value
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).absoluteFile }

        addLauncherDirectories(propertyFile(key.jpackageAppPath))

        val resourcesDir = propertyFile(key.composeResourcesDir)
        addDirectory(resourcesDir)
        addDirectory(resourcesDir?.parentFile)
        addDirectory(resourcesDir?.parentFile?.parentFile)

        addLauncherDirectories(processLauncherFile)

        val codeDir = codeLocationDir
        addDirectory(codeDir)
        addDirectory(codeDir?.parentFile)

        val workingDir = propertyFile(key.userDir)
        addDirectory(workingDir)
        addDirectory(workingDir?.let { File(it, "bin") })

        return directories.toList()
    }

    /** 仅查进程内存缓存返回已解析的 FFmpeg 路径，零磁盘 I/O，供界面首帧作稳定初值。 */
    fun peekCachedFfmpegPath(configuredPath: String = ""): String? {
        val cacheKey = ResolvedPathCacheKey(configuredPath, currentBundledDiscoveryKey())
        return cachedFfmpegPaths[cacheKey]?.path
    }

    fun resolveFfmpegPath(configuredPath: String = ""): String {
        val discoveryKey = currentBundledDiscoveryKey()
        val cacheKey = ResolvedPathCacheKey(configuredPath, discoveryKey)
        val configuredFile = configuredPath.takeIf { it.isNotBlank() && it != "ffmpeg" }?.let { File(it) }
        cachedFfmpegPaths[cacheKey]?.let { cached ->
            val configuredAppeared = configuredFile != null &&
                cached.path != configuredFile.absolutePath &&
                configuredFile.isFile &&
                configuredFile.canExecute()
            if (!configuredAppeared && cached.isStillValid()) return cached.path
            cachedFfmpegPaths.remove(cacheKey, cached)
        }
        val bundledDirs = discoverBundledToolDirs(bypassCache = false)
        var resolved = resolveFfmpegPath(
            configuredPath,
            bundledDirs,
            defaultSystemFfmpegCandidates,
        )
        if (resolved == "ffmpeg") {
            // 运行中可能新装了工具目录，绕过目录缓存复检一次，且绝不缓存兜底字符串 "ffmpeg"
            val freshBundled = discoverBundledToolDirs(bypassCache = true)
            resolved = resolveFfmpegPath(configuredPath, freshBundled, defaultSystemFfmpegCandidates)
            if (resolved == "ffmpeg") {
                cachedBundledToolDirs = null
                return resolved
            }
        }
        val matchedConfigured = configuredFile != null && resolved == configuredFile.absolutePath
        if (cachedFfmpegPaths.size >= MAX_PATH_CACHE_ENTRIES) {
            cachedFfmpegPaths.clear()
        }
        cachedFfmpegPaths[cacheKey] = CachedToolPath(resolved, checkExecutable = matchedConfigured)
        return resolved
    }

    internal fun resolveFfmpegPath(
        configuredPath: String,
        bundledDirs: List<File>,
        systemCandidates: List<File>,
    ): String {
        if (configuredPath.isNotBlank()) {
            val file = File(configuredPath)
            if (file.isFile && file.canExecute()) return file.absolutePath
        }

        val toolNames = if (System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) {
            listOf("ffmpeg.exe")
        } else {
            listOf("ffmpeg.exe", "ffmpeg")
        }
        for (directory in bundledDirs) {
            for (name in toolNames) {
                val file = File(directory, name)
                if (file.isFile) return file.absolutePath
            }
        }
        for (file in systemCandidates) {
            if (file.isFile) return file.absolutePath
        }

        return "ffmpeg"
    }

    fun resolveFfprobePath(ffmpegPath: String): String {
        val discoveryKey = currentBundledDiscoveryKey()
        val cacheKey = ResolvedPathCacheKey(ffmpegPath, discoveryKey)
        val parentDir = File(ffmpegPath).parentFile
        cachedFfprobePaths[cacheKey]?.let { cached ->
            val higherPrioritySiblingExists = if (parentDir != null) {
                val siblingExe = File(parentDir, "ffprobe.exe")
                val siblingNoExt = File(parentDir, "ffprobe")
                (cached.path != siblingExe.absolutePath && siblingExe.isFile) ||
                    (cached.path != siblingExe.absolutePath && cached.path != siblingNoExt.absolutePath && siblingNoExt.isFile)
            } else {
                false
            }
            if (!higherPrioritySiblingExists && cached.isStillValid()) return cached.path
            cachedFfprobePaths.remove(cacheKey, cached)
        }
        var resolved = resolveFfprobePath(ffmpegPath, discoverBundledToolDirs(bypassCache = false))
        if (resolved == "ffprobe") {
            val freshBundled = discoverBundledToolDirs(bypassCache = true)
            resolved = resolveFfprobePath(ffmpegPath, freshBundled)
            if (resolved == "ffprobe") {
                cachedBundledToolDirs = null
                return resolved
            }
        }
        if (cachedFfprobePaths.size >= MAX_PATH_CACHE_ENTRIES) {
            cachedFfprobePaths.clear()
        }
        cachedFfprobePaths[cacheKey] = CachedToolPath(resolved, checkExecutable = false)
        return resolved
    }

    internal fun resolveFfprobePath(ffmpegPath: String, bundledDirs: List<File>): String {
        val directories = listOfNotNull(File(ffmpegPath).parentFile) + bundledDirs
        for (directory in directories) {
            for (name in listOf("ffprobe.exe", "ffprobe")) {
                val file = File(directory, name)
                if (file.isFile) return file.absolutePath
            }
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
        onStderrTail: ((List<String>) -> Unit)? = null,
        workingDirectory: File? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val fullCommand = listOf(ffmpegBin, "-nostdin", "-hide_banner") + args
        AppLog.i(TAG, "执行 FFmpeg 命令：${fullCommand.joinToString(" ")}")

        val process = try {
            ProcessBuilder(fullCommand)
                .apply { if (workingDirectory != null) directory(workingDirectory) }
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            val msg = "启动 FFmpeg 进程失败：${e.message}"
            AppLog.e(TAG, msg, e)
            onStderrTail?.invoke(listOf(msg))
            return@withContext false
        }

        coroutineScope {
            var completed = false
            val cancelWatch = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!completed && process.isAlive) {
                        process.destroyForcibly()
                    }
                }
            }
            val errorTail = ArrayDeque<String>(STDERR_TAIL_LINES + 1)
            try {
                val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
                var lastProgress = FFmpegProgress()

                while (true) {
                    if (!currentCoroutineContext().isActive) {
                        process.destroyForcibly()
                        AppLog.i(TAG, "协程被取消，已强制终止 FFmpeg 进程")
                        throw kotlinx.coroutines.CancellationException("FFmpeg 执行已取消")
                    }

                    val line = try {
                        reader.readLine()
                    } catch (e: java.io.IOException) {
                        if (!currentCoroutineContext().isActive) {
                            throw kotlinx.coroutines.CancellationException("FFmpeg 执行已取消", e)
                        }
                        null
                    } ?: break

                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty() && !progressOnlyPattern.matcher(trimmed).find()) {
                        if (errorTail.size >= STDERR_TAIL_LINES) errorTail.removeFirst()
                        errorTail.addLast(trimmed)
                    }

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

                if (!currentCoroutineContext().isActive) {
                    throw kotlinx.coroutines.CancellationException("FFmpeg 执行已取消")
                }

                val exitCode = process.waitFor()
                if (exitCode == 0) {
                    onProgress(FFmpegProgress(totalDurationMillis, lastProgress.speed, lastProgress.fps, 1f))
                    AppLog.i(TAG, "FFmpeg 执行成功")
                    true
                } else {
                    val tailList = errorTail.toList()
                    val detail = if (tailList.isNotEmpty()) "\n" + tailList.joinToString("\n") else ""
                    AppLog.e(TAG, "FFmpeg 执行退出异常 code=$exitCode$detail")
                    onStderrTail?.invoke(tailList)
                    false
                }
            } finally {
                completed = true
                cancelWatch.cancel()
                if (process.isAlive) {
                    process.destroyForcibly()
                }
                // Windows 上 TerminateProcess 异步释放文件句柄，必须短暂等待子进程彻底退出，避免紧接着删 .tmp 失败
                runCatching { process.waitFor(3, TimeUnit.SECONDS) }
            }
        }
    }

    internal fun extractCoverArgs(
        inputFile: File,
        outputFile: File,
        offsetSeconds: Int = 3,
        ffmpegBin: String = resolveFfmpegPath(),
    ): List<String> = listOf(
        ffmpegBin,
        "-nostdin",
        "-ss", offsetSeconds.coerceAtLeast(0).toString(),
        "-i", inputFile.absolutePath,
        "-vframes", "1",
        "-vf", COVER_SCALE_FILTER,
        "-q:v", "2",
        "-f", "image2",
        "-y",
        outputFile.absolutePath,
    )

    /**
     * 从视频文件截取一张关键帧封面图（按最大 640px 宽等比缩放，控制缩略图体积与解码内存）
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
        val cmd = extractCoverArgs(inputFile, tmpFile, offsetSeconds, ffmpegBin)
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
    ): Boolean = cutClipMillis(inputFile, outputFile, TimeUnit.SECONDS.toMillis(startSeconds),
        TimeUnit.SECONDS.toMillis(durationSeconds), burnDanmakuFile, ffmpegBin)

    internal fun cutClipTimeArgs(inputFile: File, startMillis: Long, durationMillis: Long): List<String> =
        listOf("-ss", secondsOf(startMillis.coerceAtLeast(0)), "-i", inputFile.absolutePath, "-t", secondsOf(durationMillis))

    /** 流复制仍由关键帧决定实际解码边界；不额外把选区起点或时长截断到秒。 */
    suspend fun cutClipMillis(
        inputFile: File,
        outputFile: File,
        startMillis: Long,
        durationMillis: Long,
        burnDanmakuFile: File? = null,
        ffmpegBin: String = resolveFfmpegPath(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!inputFile.isFile || durationMillis <= 0L) return@withContext false
        val timeArgs = cutClipTimeArgs(inputFile, startMillis, durationMillis)
        val parent = outputFile.absoluteFile.parentFile?.apply { mkdirs() }
        val tmpFile = File.createTempFile(".${outputFile.nameWithoutExtension}.", ".tmp", parent)

        val needBurn = burnDanmakuFile != null && burnDanmakuFile.exists()
        val cmdAttempts: List<Pair<String, List<String>>> = if (!needBurn) {
            listOf(
                "无损切片" to (listOf(ffmpegBin, "-nostdin") + timeArgs + listOf(
                    "-c", "copy",
                    "-avoid_negative_ts", "make_zero",
                    "-f", "mp4",
                    "-y",
                    tmpFile.absolutePath,
                ))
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
                    addAll(timeArgs)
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
                currentCoroutineContext().ensureActive()
                if (tmpFile.exists()) tmpFile.delete()
                val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
                val outputBuf = StringBuilder()
                val readerThread = thread(isDaemon = true, name = "ffmpeg-cut-drain") {
                    runCatching {
                        proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            lines.forEach { line ->
                                synchronized(outputBuf) {
                                    if (outputBuf.length > 8192) outputBuf.delete(0, outputBuf.length - 4096)
                                    outputBuf.appendLine(line)
                                }
                            }
                        }
                    }
                }
                val output = try {
                    while (!proc.waitFor(100, TimeUnit.MILLISECONDS)) {
                        currentCoroutineContext().ensureActive()
                    }
                    readerThread.join(1_500)
                    val exitCode = proc.exitValue()
                    val produced = tmpFile.exists() && tmpFile.length() > 0L
                    if (exitCode == 0 && produced) {
                        currentCoroutineContext().ensureActive()
                        if (AtomicFiles.promoteTemp(tmpFile, outputFile, replaceExisting = false)) {
                            return@withContext true
                        }
                        AppLog.w(TAG, "切片输出替换目标失败：${outputFile.absolutePath}")
                        return@withContext false
                    }
                    synchronized(outputBuf) { outputBuf.toString() }
                } finally {
                    if (proc.isAlive) {
                        proc.destroyForcibly()
                        runCatching { proc.waitFor(2, TimeUnit.SECONDS) }
                    }
                }
                AppLog.w(
                    TAG,
                    "切片导出失败（$label）：${startMillis}ms+${durationMillis}ms 输出=${outputFile.name}\n" +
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

    /** 切片音频抽取结果：区分正常产出、源切片均无音轨与执行失败。 */
    enum class AudioExtractStatus {
        OK,
        NO_AUDIO,
        FAILED,
    }

    /**
     * 构造切片区间音频抽取滤镜图与命令：
     * - 与 [com.liverec.desktop.editing.FilmExporter] 对齐：缺音轨切片用等长 `anullsrc` 占位，
     *   每段统一 `apad + atrim=duration=<sliceDur> + asetpts=PTS-STARTPTS`，保证识别出的字幕时间戳与成片严格同步；
     * - 多段时优先通过 [filterScriptFile] 传 `-filter_complex_script`，避开 Windows 32KB 命令行长度上限。
     */
    internal fun buildSlicesAudioWavFilterGraph(
        slices: List<com.liverec.desktop.editing.ExportSlice>,
        hasAudioFlags: List<Boolean> = List(slices.size) { true },
    ): String {
        val mediaSlices = slices.filterNot { it.isStill }
        require(mediaSlices.isNotEmpty()) { "没有可抽取音频的视频片段" }
        fun fmtSec(ms: Long): String = String.format(java.util.Locale.US, "%.3f", ms.coerceAtLeast(1L) / 1000.0)
        return buildString {
            mediaSlices.forEachIndexed { i, s ->
                val dur = fmtSec(s.durationMillis)
                append("[$i:a]aresample=16000,aformat=sample_fmts=s16:channel_layouts=mono,apad,atrim=duration=$dur,asetpts=PTS-STARTPTS[a$i];")
            }
            mediaSlices.indices.forEach { i -> append("[a$i]") }
            append("concat=n=${mediaSlices.size}:v=0:a=1[aout]")
        }
    }

    internal fun buildSlicesAudioWavArgs(
        slices: List<com.liverec.desktop.editing.ExportSlice>,
        outputWav: File,
        ffmpegBin: String = resolveFfmpegPath(),
        hasAudioFlags: List<Boolean> = List(slices.size) { true },
        filterScriptFile: File? = null,
    ): List<String> {
        val pairs = slices.mapIndexedNotNull { idx, s ->
            if (s.isStill) null else s to (hasAudioFlags.getOrElse(idx) { true })
        }
        require(pairs.isNotEmpty()) { "没有可抽取音频的视频片段" }
        fun fmtSec(ms: Long): String = String.format(java.util.Locale.US, "%.3f", ms.coerceAtLeast(0L) / 1000.0)
        fun fmtDur(ms: Long): String = String.format(java.util.Locale.US, "%.3f", ms.coerceAtLeast(1L) / 1000.0)

        if (pairs.size == 1) {
            val (s, hasAudio) = pairs[0]
            val dur = fmtDur(s.durationMillis)
            return buildList {
                add(ffmpegBin)
                add("-nostdin")
                add("-y")
                if (hasAudio) {
                    add("-ss"); add(fmtSec(s.inMillis))
                    add("-t"); add(dur)
                    add("-i"); add(s.file.absolutePath)
                } else {
                    add("-f"); add("lavfi")
                    add("-t"); add(dur)
                    add("-i"); add("anullsrc=channel_layout=mono:sample_rate=16000")
                }
                add("-vn")
                add("-af"); add("aresample=16000,aformat=sample_fmts=s16:channel_layouts=mono,apad,atrim=duration=$dur,asetpts=PTS-STARTPTS")
                add("-ac"); add("1")
                add("-ar"); add("16000")
                add("-c:a"); add("pcm_s16le")
                add("-f"); add("wav")
                add(outputWav.absolutePath)
            }
        }
        val mediaSlices = pairs.map { it.first }
        val mediaAudioFlags = pairs.map { it.second }
        val filter = buildSlicesAudioWavFilterGraph(mediaSlices, mediaAudioFlags)
        return buildList {
            add(ffmpegBin)
            add("-nostdin")
            add("-y")
            pairs.forEach { (s, hasAudio) ->
                val dur = fmtDur(s.durationMillis)
                if (hasAudio) {
                    add("-ss"); add(fmtSec(s.inMillis))
                    add("-t"); add(dur)
                    add("-i"); add(s.file.absolutePath)
                } else {
                    add("-f"); add("lavfi")
                    add("-t"); add(dur)
                    add("-i"); add("anullsrc=channel_layout=mono:sample_rate=16000")
                }
            }
            if (filterScriptFile != null) {
                add("-filter_complex_script"); add(filterScriptFile.absolutePath)
            } else {
                add("-filter_complex"); add(filter)
            }
            add("-map"); add("[aout]")
            add("-ac"); add("1")
            add("-ar"); add("16000")
            add("-c:a"); add("pcm_s16le")
            add("-f"); add("wav")
            add(outputWav.absolutePath)
        }
    }

    /**
     * 将选中的切片区间合并抽取为临时 16kHz 单声道 WAV，逐段对齐静音补齐并与协程取消联动即时终止 FFmpeg。
     */
    suspend fun extractSlicesAudioWavStatus(
        slices: List<com.liverec.desktop.editing.ExportSlice>,
        outputWav: File,
        ffmpegBin: String = resolveFfmpegPath(),
    ): AudioExtractStatus = withContext(Dispatchers.IO) {
        val mediaSlices = slices.filterNot { it.isStill }
        if (mediaSlices.isEmpty()) return@withContext AudioExtractStatus.NO_AUDIO

        val hasAudioCache = HashMap<String, Boolean>()
        val hasAudioFlags = mediaSlices.map { s ->
            currentCoroutineContext().ensureActive()
            val key = s.file.absolutePath
            hasAudioCache.getOrPut(key) {
                com.liverec.desktop.player.MediaProbe.probe(s.file, ffmpegBin).hasAudio
            }
        }
        if (hasAudioFlags.none { it }) {
            return@withContext AudioExtractStatus.NO_AUDIO
        }

        outputWav.absoluteFile.parentFile?.mkdirs()
        if (outputWav.exists()) outputWav.delete()
        var filterScript: File? = null
        try {
            if (mediaSlices.size > 1) {
                filterScript = File.createTempFile("liverec-clip-audio-", ".filters.txt")
                filterScript.writeText(buildSlicesAudioWavFilterGraph(mediaSlices, hasAudioFlags), Charsets.UTF_8)
            }
            val cmd = buildSlicesAudioWavArgs(
                slices = mediaSlices,
                outputWav = outputWav,
                ffmpegBin = ffmpegBin,
                hasAudioFlags = hasAudioFlags,
                filterScriptFile = filterScript,
            )
            currentCoroutineContext().ensureActive()
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val outputBuf = StringBuilder()
            val readerThread = thread(isDaemon = true, name = "ffmpeg-wav-drain") {
                runCatching {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            synchronized(outputBuf) {
                                if (outputBuf.length > 8192) outputBuf.delete(0, outputBuf.length - 4096)
                                outputBuf.appendLine(line)
                            }
                        }
                    }
                }
            }
            try {
                while (!proc.waitFor(100, TimeUnit.MILLISECONDS)) {
                    currentCoroutineContext().ensureActive()
                }
                readerThread.join(1_500)
                val exitCode = proc.exitValue()
                val ok = exitCode == 0 && outputWav.isFile && outputWav.length() > 44L
                if (!ok) {
                    val tail = synchronized(outputBuf) { outputBuf.toString() }
                    AppLog.w(
                        TAG,
                        "切片音频抽取失败（exit=$exitCode）：\n" + tail.lines().takeLast(6).joinToString("\n"),
                    )
                    AudioExtractStatus.FAILED
                } else {
                    AudioExtractStatus.OK
                }
            } finally {
                if (proc.isAlive) {
                    proc.destroyForcibly()
                    runCatching { proc.waitFor(2, TimeUnit.SECONDS) }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (outputWav.exists()) outputWav.delete()
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "切片音频抽取异常：${e.message}", e)
            AudioExtractStatus.FAILED
        } finally {
            filterScript?.delete()
        }
    }

    suspend fun extractSlicesAudioWav(
        slices: List<com.liverec.desktop.editing.ExportSlice>,
        outputWav: File,
        ffmpegBin: String = resolveFfmpegPath(),
    ): Boolean = extractSlicesAudioWavStatus(slices, outputWav, ffmpegBin) == AudioExtractStatus.OK
}
