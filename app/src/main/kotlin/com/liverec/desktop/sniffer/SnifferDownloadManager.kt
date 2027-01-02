package com.liverec.desktop.sniffer

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class SnifferDownloadPhase(val label: String) {
    QUEUED("排队中"),
    RUNNING("下载中"),
    COMPLETED("已完成"),
    FAILED("失败"),
    CANCELLED("已取消"),
}

data class SnifferDownloadTask(
    val id: String,
    val resource: CapturedResource,
    val outputDir: File,
    val targetFileName: String,
    val phase: SnifferDownloadPhase = SnifferDownloadPhase.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = resource.contentLength,
    val speedBytesPerSec: Long = 0L,
    val outputFile: File? = null,
    val errorMessage: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float?
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

/**
 * 双通道并发资源下载任务中心：
 * - 直播流（HTTP-FLV / HLS M3U8）走本地媒体网关和 FFmpeg 无损分片封装，支持即时「停止并保存」；
 * - 视频 / 音频 / 图片 / 常规文件走 OkHttp 原生流式直下，仅同源透传内存 Cookie（跨站/降级重定向自动剥离），原子落盘不覆写重名文件。
 */
class SnifferDownloadManager(
    httpClient: OkHttpClient = SnifferHttpTransport.createDirectClient(),
    private val ffmpegResolver: () -> String = {
        val configured = runCatching { MonitorHost.store.config.value.ffmpegPath }.getOrDefault("")
        FFmpegEngine.resolveFfmpegPath(configured)
    },
    private val defaultBaseDirProvider: () -> File = { defaultSnifferRoot() },
    maxConcurrent: Int = 3,
    private val onResourceSizeResolved: (dedupKey: String, sizeBytes: Long) -> Unit = { _, _ -> },
) {
    private val httpClient = SnifferHttpTransport.createDirectClient(httpClient)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(maxConcurrent.coerceIn(1, 8))
    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, MutableSet<Call>>()
    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val gracefulStopFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val cancelledTaskIds = ConcurrentHashMap.newKeySet<String>()

    private val _tasks = MutableStateFlow<List<SnifferDownloadTask>>(emptyList())
    val tasks: StateFlow<List<SnifferDownloadTask>> = _tasks.asStateFlow()

    private val _customSaveDir = MutableStateFlow<File?>(null)
    val customSaveDir: StateFlow<File?> = _customSaveDir.asStateFlow()

    fun effectiveRootDir(): File = _customSaveDir.value ?: defaultBaseDirProvider()

    fun setCustomSaveDir(dir: File?) {
        _customSaveDir.value = dir
    }

    fun targetDirFor(kind: SnifferResourceKind): File {
        val custom = _customSaveDir.value
        return if (custom != null) custom else File(defaultBaseDirProvider(), kind.folderName)
    }

    fun enqueue(resource: CapturedResource, overrideDir: File? = null): String {
        val id = UUID.randomUUID().toString()
        val outDir = overrideDir ?: targetDirFor(resource.kind)
        val task = SnifferDownloadTask(
            id = id,
            resource = resource,
            outputDir = outDir,
            targetFileName = resource.suggestedFilename,
            phase = SnifferDownloadPhase.QUEUED,
            totalBytes = resource.contentLength,
        )
        _tasks.update { appendAndTrimTasks(it, task) }
        launchTask(task)
        return id
    }

    fun enqueueBatch(resources: List<CapturedResource>, overrideDir: File? = null): List<String> =
        resources.map { enqueue(it, overrideDir) }

    /** 探测任意直链的真实类型、大小与文件名（支持协程即时取消与安全重定向）。 */
    suspend fun probeUrl(rawUrl: String): Pair<CapturedResource?, String> = withContext(Dispatchers.IO) {
        val target = rawUrl.trim()
        if (!ResourceSnifferEngine.isValidUrl(target)) {
            return@withContext null to "请输入合法的 http:// 或 https:// 协议网络链接"
        }
        val ua = Http.DESKTOP_UA
        val context = SnifferRequestContext(target, userAgent = ua)
        val headAttempt = try {
            openForDownload(context, method = "HEAD").use { resp ->
                ProbeMeta(
                    code = resp.code,
                    finalUrl = resp.request.url.toString(),
                    contentType = resp.header("Content-Type"),
                    contentDisposition = resp.header("Content-Disposition"),
                    contentLength = resp.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: -1L,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }

        val needsRangeFallback = headAttempt == null ||
            headAttempt.code in setOf(400, 403, 405, 406, 501) ||
            (headAttempt.code in 200..299 && headAttempt.contentLength <= 0L)
        val finalMeta = if (needsRangeFallback) {
            try {
                openForDownload(context, rangeHeader = "bytes=0-0").use { resp ->
                    val rangeTotal = resp.header("Content-Range")
                        ?.substringAfterLast('/')
                        ?.trim()
                        ?.toLongOrNull()
                        ?.takeIf { it > 0L }
                    val length = if (resp.code == 206) {
                        rangeTotal ?: -1L
                    } else {
                        rangeTotal ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
                    }
                    if (resp.code in 200..299 || headAttempt == null || headAttempt.code !in 200..299) {
                        ProbeMeta(
                            code = resp.code,
                            finalUrl = resp.request.url.toString(),
                            contentType = resp.header("Content-Type") ?: headAttempt?.contentType,
                            contentDisposition = resp.header("Content-Disposition") ?: headAttempt?.contentDisposition,
                            contentLength = if (length > 0L) length else headAttempt?.contentLength ?: -1L,
                        )
                    } else {
                        headAttempt
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                headAttempt
            }
        } else {
            headAttempt
        }

        val effectiveUrl = finalMeta?.finalUrl ?: target
        val host = runCatching { java.net.URI(effectiveUrl).host.orEmpty() }.getOrDefault("")
        if (finalMeta == null) {
            val fallbackClass = SnifferClassifier.classify(effectiveUrl, 200, null)
                ?: ResourceClassification(SnifferResourceKind.FILE, "FILE", "bin")
            val res = CapturedResource(
                id = UUID.randomUUID().toString(),
                url = effectiveUrl,
                host = host,
                kind = fallbackClass.kind,
                formatBadge = fallbackClass.formatBadge,
                extension = fallbackClass.extension,
                contentType = null,
                contentLength = -1L,
                suggestedFilename = SnifferClassifier.deriveFilename(effectiveUrl, null, fallbackClass),
                userAgent = ua,
            )
            return@withContext res to "未能探测到响应头，已按 ${fallbackClass.kind.label} (${fallbackClass.formatBadge}) 准备直接尝试下载"
        }

        if (finalMeta.code !in 200..299) {
            return@withContext null to "探测失败：服务器返回 HTTP ${finalMeta.code}（链接可能已过期、需鉴权或禁止访问）"
        }

        val classification = SnifferClassifier.classify(
            url = effectiveUrl,
            statusCode = finalMeta.code,
            contentType = finalMeta.contentType,
            contentDisposition = finalMeta.contentDisposition,
            contentLength = finalMeta.contentLength,
        ) ?: ResourceClassification(SnifferResourceKind.FILE, "FILE", "bin")

        val resource = CapturedResource(
            id = UUID.randomUUID().toString(),
            url = effectiveUrl,
            host = host,
            kind = classification.kind,
            formatBadge = classification.formatBadge,
            extension = classification.extension,
            contentType = finalMeta.contentType,
            contentLength = finalMeta.contentLength,
            suggestedFilename = SnifferClassifier.deriveFilename(effectiveUrl, finalMeta.contentDisposition, classification),
            userAgent = ua,
        )
        val sizeStr = if (finalMeta.contentLength > 0L) "${(finalMeta.contentLength / 1024).coerceAtLeast(1)} KB" else "未知/流式"
        resource to "探测成功：${classification.kind.label} (${classification.formatBadge}) · 大小：$sizeStr · 文件名：${resource.suggestedFilename}"
    }

    /** 对直播流 FFmpeg 任务执行优雅停止并保留已录完的 MP4 文件。 */
    fun stopAndSaveLive(taskId: String) {
        gracefulStopFlags[taskId]?.set(true)
        val proc = activeProcesses[taskId] ?: return
        scope.launch {
            runCatching {
                proc.outputStream.write("q\n".toByteArray(Charsets.US_ASCII))
                proc.outputStream.flush()
            }
            val exited = runCatching { proc.waitFor(10, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited && proc.isAlive) {
                proc.destroyForcibly()
            }
        }
    }

    fun cancel(taskId: String) {
        cancelledTaskIds.add(taskId)
        gracefulStopFlags[taskId]?.set(false)
        activeCalls.remove(taskId)?.forEach { runCatching { it.cancel() } }
        activeProcesses.remove(taskId)?.let { proc ->
            if (proc.isAlive) proc.destroyForcibly()
        }
        runningJobs.remove(taskId)?.cancel()
        updateTask(taskId) {
            if (it.phase == SnifferDownloadPhase.QUEUED || it.phase == SnifferDownloadPhase.RUNNING) {
                it.copy(phase = SnifferDownloadPhase.CANCELLED, speedBytesPerSec = 0L, errorMessage = null)
            } else it
        }
    }

    fun retry(taskId: String) {
        var taskToStart: SnifferDownloadTask? = null
        _tasks.update { list ->
            taskToStart = null
            list.map { cur ->
                if (cur.id == taskId && cur.phase != SnifferDownloadPhase.RUNNING && cur.phase != SnifferDownloadPhase.QUEUED) {
                    val reset = cur.copy(
                        phase = SnifferDownloadPhase.QUEUED,
                        downloadedBytes = 0L,
                        speedBytesPerSec = 0L,
                        outputFile = null,
                        errorMessage = null,
                    )
                    taskToStart = reset
                    reset
                } else cur
            }
        }
        val toLaunch = taskToStart ?: return
        cancelledTaskIds.remove(taskId)
        launchTask(toLaunch)
    }

    fun clearFinished() {
        _tasks.update { list ->
            list.filter { it.phase == SnifferDownloadPhase.QUEUED || it.phase == SnifferDownloadPhase.RUNNING }
        }
    }

    fun cancelAll() {
        val ids = LinkedHashSet<String>()
        _tasks.value
            .filter { it.phase == SnifferDownloadPhase.QUEUED || it.phase == SnifferDownloadPhase.RUNNING }
            .forEach { ids.add(it.id) }
        ids.addAll(runningJobs.keys)
        ids.addAll(activeCalls.keys)
        ids.addAll(activeProcesses.keys)
        ids.forEach { cancel(it) }
    }

    private fun launchTask(task: SnifferDownloadTask) {
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                semaphore.withPermit {
                    if (!isActive || task.id in cancelledTaskIds) throw CancellationException()
                    updateTask(task.id) { it.copy(phase = SnifferDownloadPhase.RUNNING, errorMessage = null) }
                    if (task.resource.kind == SnifferResourceKind.LIVE) {
                        executeFfmpegLiveDownload(task)
                    } else if (!task.resource.companionAudioUrl.isNullOrBlank()) {
                        executeDashMuxDownload(task)
                    } else {
                        executeDirectHttpDownload(task)
                    }
                }
            } catch (_: CancellationException) {
                updateTask(task.id) {
                    if (it.phase != SnifferDownloadPhase.COMPLETED) {
                        it.copy(phase = SnifferDownloadPhase.CANCELLED, speedBytesPerSec = 0L, errorMessage = null)
                    } else it
                }
            } catch (e: Exception) {
                if (task.id in cancelledTaskIds || !isActive) {
                    updateTask(task.id) {
                        if (it.phase != SnifferDownloadPhase.COMPLETED) {
                            it.copy(phase = SnifferDownloadPhase.CANCELLED, speedBytesPerSec = 0L, errorMessage = null)
                        } else it
                    }
                } else {
                    AppLog.w(TAG, "嗅探资源下载失败（${e.javaClass.simpleName}）")
                    updateTask(task.id) {
                        it.copy(
                            phase = SnifferDownloadPhase.FAILED,
                            speedBytesPerSec = 0L,
                            errorMessage = e.message ?: "下载失败",
                        )
                    }
                }
            } finally {
                activeCalls.remove(task.id)
                runningJobs.remove(task.id, job)
            }
        }
        runningJobs[task.id] = job
        job.start()
    }

    private suspend fun executeDashMuxDownload(task: SnifferDownloadTask) {
        val video = task.resource.toVideoRequestContext()
        val audio = task.resource.toCompanionAudioRequestContext() ?: throw IOException("缺少伴随音轨地址")
        val finalFile = SnifferDashMuxer.executeDashMuxDownload(
            task = task,
            ffmpegBin = ffmpegResolver(),
            openVideoStream = {
                val referer = video.referer?.takeUnless {
                    it.startsWith("https://", true) && video.url.startsWith("http://", true)
                }
                openForDownload(video.copy(referer = referer), taskId = task.id)
            },
            openAudioStream = {
                val referer = audio.referer?.takeUnless {
                    it.startsWith("https://", true) && audio.url.startsWith("http://", true)
                }
                openForDownload(audio.copy(referer = referer), taskId = task.id)
            },
            onProgress = { downloaded, total, speed ->
                updateTask(task.id) {
                    it.copy(
                        downloadedBytes = downloaded,
                        totalBytes = if (total > 0L) total else it.totalBytes,
                        speedBytesPerSec = speed,
                    )
                }
            },
            onProcessStarted = { proc -> activeProcesses[task.id] = proc },
            onProcessEnded = { proc -> activeProcesses.remove(task.id, proc) },
            isCancelled = { task.id in cancelledTaskIds },
        )

        val finalSize = finalFile.length()
        if (finalSize > 0L) {
            runCatching { onResourceSizeResolved(task.resource.dedupKey, finalSize) }
        }
        updateTask(task.id) {
            it.copy(
                phase = SnifferDownloadPhase.COMPLETED,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                speedBytesPerSec = 0L,
                outputFile = finalFile,
                targetFileName = finalFile.name,
                errorMessage = null,
            )
        }
    }

    private suspend fun executeDirectHttpDownload(task: SnifferDownloadTask) = withContext(Dispatchers.IO) {
        task.outputDir.mkdirs()
        val (baseName, dotExt) = splitBaseAndDotExt(task.targetFileName, task.resource.extension)
        val tmpFile = File.createTempFile(".sniffer_", ".tmp", task.outputDir)
        try {
            openForDownload(task.resource.toVideoRequestContext(), taskId = task.id).use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("服务器返回 HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("响应体为空")
                val total = resp.header("Content-Length")?.toLongOrNull()
                    ?: body.contentLength().takeIf { it > 0L }
                    ?: task.totalBytes
                updateTask(task.id) { it.copy(totalBytes = total) }
                if (total > 0L && task.resource.contentLength <= 0L) {
                    runCatching { onResourceSizeResolved(task.resource.dedupKey, total) }
                }

                val buf = ByteArray(32 * 1024)
                var downloaded = 0L
                var lastSampleBytes = 0L
                var lastSampleAt = System.currentTimeMillis()

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { fos ->
                        while (true) {
                            if (!isActive || task.id in cancelledTaskIds) throw CancellationException()
                            val n = input.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            val elapsed = now - lastSampleAt
                            if (elapsed >= 300L) {
                                val speed = ((downloaded - lastSampleBytes) * 1000L) / elapsed.coerceAtLeast(1L)
                                lastSampleBytes = downloaded
                                lastSampleAt = now
                                updateTask(task.id) {
                                    it.copy(downloadedBytes = downloaded, speedBytesPerSec = speed)
                                }
                            }
                        }
                        fos.flush()
                    }
                }

                if (!isActive || task.id in cancelledTaskIds) throw CancellationException()
                if (downloaded <= 0L) throw IOException("下载文件为空（0 字节）")
                val finalFile = AtomicFiles.moveUnique(tmpFile, task.outputDir, baseName, dotExt)
                    ?: throw IOException("无法落盘保存目标文件")

                val resolvedSize = finalFile.length().takeIf { it > 0L } ?: downloaded
                if (resolvedSize > 0L) {
                    runCatching { onResourceSizeResolved(task.resource.dedupKey, resolvedSize) }
                }
                updateTask(task.id) {
                    it.copy(
                        phase = SnifferDownloadPhase.COMPLETED,
                        downloadedBytes = downloaded,
                        totalBytes = resolvedSize,
                        speedBytesPerSec = 0L,
                        outputFile = finalFile,
                        targetFileName = finalFile.name,
                        errorMessage = null,
                    )
                }
            }
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private suspend fun openForDownload(
        context: SnifferRequestContext,
        method: String = "GET",
        rangeHeader: String? = null,
        taskId: String? = null,
    ): Response = SnifferHttpTransport.openWithSafeRedirects(
        client = httpClient,
        context = context,
        method = method,
        rangeHeader = rangeHeader,
        maxRedirects = MAX_REDIRECT_HOPS,
        onCallCreated = taskId?.let { id ->
            { call: Call ->
                val calls = activeCalls.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }
                calls.add(call)
                if (id in cancelledTaskIds) {
                    calls.remove(call)
                    throw CancellationException()
                }
            }
        },
    )

    private suspend fun executeFfmpegLiveDownload(task: SnifferDownloadTask) = withContext(Dispatchers.IO) {
        task.outputDir.mkdirs()
        val (baseName, _) = splitBaseAndDotExt(task.targetFileName, "mp4")
        val tmpFile = File.createTempFile(".sniffer_live_", ".mp4.tmp", task.outputDir)
        val stopGracefully = AtomicBoolean(false)
        gracefulStopFlags[task.id] = stopGracefully
        var proc: Process? = null
        var gateway: SnifferMediaGateway? = null
        var cancelHook: kotlinx.coroutines.DisposableHandle? = null
        try {
            val ffmpegBin = ffmpegResolver()
            val mediaGateway = SnifferMediaGateway().also { gateway = it }
            val endpoint = mediaGateway.register(task.resource.toVideoRequestContext(), task.resource.extension)
            val args = buildFfmpegLiveArgs(
                targetUrl = endpoint.localUrl,
                outputPath = tmpFile.absolutePath,
                referer = null,
                userAgent = null,
            )
            if (!isActive || task.id in cancelledTaskIds) throw CancellationException()
            val startedProc = ProcessBuilder(listOf(ffmpegBin) + args)
                .redirectErrorStream(true)
                // FFmpeg 诊断可能回显含会话令牌的本地 URL，不能转存到日志或任务错误。
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .apply {
                    environment().keys.removeIf { key -> LIVE_PROXY_ENV.any { it.equals(key, true) } }
                }
                .start()
            proc = startedProc
            activeProcesses[task.id] = startedProc
            cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause != null && startedProc.isAlive) {
                    startedProc.destroyForcibly()
                }
            }
            if (!isActive || task.id in cancelledTaskIds) {
                startedProc.destroyForcibly()
                throw CancellationException()
            }

            val progressJob = launch {
                var lastBytes = 0L
                var lastAt = System.currentTimeMillis()
                while (startedProc.isAlive) {
                    delay(500L)
                    val cur = if (tmpFile.exists()) tmpFile.length() else lastBytes
                    val now = System.currentTimeMillis()
                    val speed = ((cur - lastBytes).coerceAtLeast(0L) * 1000L) / (now - lastAt).coerceAtLeast(1L)
                    lastBytes = cur
                    lastAt = now
                    updateTask(task.id) { it.copy(downloadedBytes = cur, speedBytesPerSec = speed) }
                }
            }

            val exitCode = try {
                kotlinx.coroutines.runInterruptible { startedProc.waitFor() }
            } finally {
                progressJob.cancel()
            }

            if (task.id in cancelledTaskIds || (!stopGracefully.get() && !isActive)) {
                throw CancellationException()
            }

            val okToSave = (exitCode == 0 || stopGracefully.get()) && tmpFile.exists() && tmpFile.length() > 0L
            if (!okToSave) {
                throw IOException("FFmpeg 退出码 $exitCode，未能保存流文件")
            }
            val finalSize = tmpFile.length()
            val finalFile = AtomicFiles.moveUnique(tmpFile, task.outputDir, baseName, ".mp4")
                ?: throw IOException("无法原子保存 MP4 文件")

            updateTask(task.id) {
                it.copy(
                    phase = SnifferDownloadPhase.COMPLETED,
                    downloadedBytes = finalSize,
                    totalBytes = finalSize,
                    speedBytesPerSec = 0L,
                    outputFile = finalFile,
                    targetFileName = finalFile.name,
                    errorMessage = null,
                )
            }
        } finally {
            cancelHook?.dispose()
            proc?.let { p ->
                activeProcesses.remove(task.id, p)
                if (p.isAlive) p.destroyForcibly()
            }
            gateway?.close()
            gracefulStopFlags.remove(task.id, stopGracefully)
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private fun updateTask(id: String, transform: (SnifferDownloadTask) -> SnifferDownloadTask) {
        _tasks.update { list ->
            list.map { if (it.id == id) transform(it) else it }
        }
    }

    private data class ProbeMeta(
        val code: Int,
        val finalUrl: String,
        val contentType: String?,
        val contentDisposition: String?,
        val contentLength: Long,
    )

    companion object {
        private const val TAG = "SnifferDownloadManager"
        private const val DIR_NAME = "LiveRecSniffer"
        private const val MAX_HISTORY_TASKS = 80
        private const val MAX_REDIRECT_HOPS = 5
        private val LIVE_PROXY_ENV = setOf("http_proxy", "https_proxy", "all_proxy")

        val shared: SnifferDownloadManager by lazy {
            SnifferDownloadManager(
                onResourceSizeResolved = { dedupKey, sizeBytes ->
                    WebPageSnifferService.updateResourceSize(dedupKey, sizeBytes, overwriteExisting = true)
                    ChannelsSnifferService.updateResourceSize(dedupKey, sizeBytes, overwriteExisting = true)
                },
            )
        }

        fun defaultSnifferRoot(recordingsRoot: File = RecordingStorage.root()): File {
            val abs = recordingsRoot.absoluteFile
            return File(abs.parentFile ?: abs, DIR_NAME)
        }

        /** 保留全部活跃（排队中/下载中）任务，仅对已结束历史条目裁剪至 [MAX_HISTORY_TASKS]。 */
        internal fun appendAndTrimTasks(
            existing: List<SnifferDownloadTask>,
            newTask: SnifferDownloadTask,
            maxFinished: Int = MAX_HISTORY_TASKS,
        ): List<SnifferDownloadTask> {
            val combined = listOf(newTask) + existing
            val result = ArrayList<SnifferDownloadTask>(combined.size)
            var finishedKept = 0
            for (item in combined) {
                val isActive = item.phase == SnifferDownloadPhase.QUEUED || item.phase == SnifferDownloadPhase.RUNNING
                if (isActive) {
                    result.add(item)
                } else if (finishedKept < maxFinished) {
                    result.add(item)
                    finishedKept++
                }
            }
            return result
        }

        /** 仅保留合法 HTTP 头可打印 ASCII 字符与水平制表符，防止 OkHttp / ProcessBuilder 抛异常或头注入。 */
        internal fun sanitizeHeaderValue(value: String?): String? {
            if (value == null) return null
            val sb = StringBuilder(value.length)
            for (c in value) {
                if (c == '\t' || c in '\u0020'..'\u007e') {
                    sb.append(c)
                }
            }
            return sb.toString().trim().takeIf { it.isNotEmpty() }
        }

        internal fun buildFfmpegLiveArgs(
            targetUrl: String,
            outputPath: String,
            referer: String?,
            userAgent: String?,
        ): List<String> {
            val args = mutableListOf("-y")
            val headers = buildString {
                sanitizeHeaderValue(referer)?.let { append("Referer: ").append(it).append("\r\n") }
                sanitizeHeaderValue(userAgent)?.let { append("User-Agent: ").append(it).append("\r\n") }
            }
            if (headers.isNotEmpty()) {
                args.add("-headers")
                args.add(headers)
            }
            args.addAll(
                listOf(
                    "-i", targetUrl,
                    "-c", "copy",
                    // 使用分片 MP4（fMP4），按 q 优雅退出或中途强制结束均秒停且文件可直接播放不损坏
                    "-movflags", "+frag_keyframe+empty_moov+default_base_moof",
                    "-f", "mp4",
                    outputPath,
                ),
            )
            return args
        }

        internal fun splitBaseAndDotExt(filename: String, fallbackExt: String): Pair<String, String> {
            val safe = SnifferClassifier.sanitizeFilename(filename).ifBlank { "sniffer_item.$fallbackExt" }
            val dot = safe.lastIndexOf('.')
            return if (dot > 0 && dot < safe.lastIndex) {
                SnifferClassifier.guardSafeBaseName(safe.substring(0, dot)) to safe.substring(dot)
            } else {
                SnifferClassifier.guardSafeBaseName(safe) to ".${fallbackExt.trimStart('.')}"
            }
        }
    }
}
