package com.liverec.desktop.upload

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.BilibiliUploadConfig
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

enum class UploadPhase {
    QUEUED,
    UPLOADING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class UploadTask(
    val id: String,
    val label: String,
    val files: List<File>,
    val sessionDir: File? = null,
    val metadata: BilibiliUploadMetadata,
    val phase: UploadPhase = UploadPhase.QUEUED,
    val progress: Float = 0f,
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val message: String? = null,
    val bvid: String? = null,
    val aid: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val completedAtMillis: Long = 0L,
) {
    val watchUrl: String?
        get() = bvid?.takeIf { it.isNotBlank() }?.let { "https://www.bilibili.com/video/$it" }
}

/**
 * B 站视频投稿后台队列控制器（支持录制/转封装后自动投稿与媒体库/导出作品手动投稿）。
 *
 * - 顺序单并发上传，避免高频并发触发 B 站风控；
 * - 入队即持有 `MediaPathLeases.Kind.UPLOAD` 共享租约，防止自动清理或手动删除误删上传中的视频；
 * - 退出程序时安全取消进行中的上传并释放租约。
 */
object BilibiliUploadController {

    private const val TAG = "BilibiliUpload"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val uploadGate = Semaphore(1)

    private val _tasks = MutableStateFlow<List<UploadTask>>(emptyList())
    val tasks: StateFlow<List<UploadTask>> = _tasks.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, AtomicReference<Call?>>()
    private val autoUploadedSessionKeys = ConcurrentHashMap<String, Long>()

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var registered = false

    @Volatile
    internal var uploaderProvider: () -> BilibiliUploader = { BilibiliUploader() }

    @Volatile
    internal var cookieProvider: () -> String? = { Credentials.cookieFor(PlatformId.BILIBILI) }

    val activeCount: Int
        get() = _tasks.value.count { it.phase == UploadPhase.QUEUED || it.phase == UploadPhase.UPLOADING }

    fun isSessionBusy(dir: File): Boolean {
        val target = RecordingStorage.normalizePathKey(dir)
        val prefix = "$target${File.separator}"
        return _tasks.value.any { task ->
            if (task.phase != UploadPhase.QUEUED && task.phase != UploadPhase.UPLOADING) return@any false
            val sessionKey = task.sessionDir?.let { RecordingStorage.normalizePathKey(it) }
            if (sessionKey == target) return@any true
            task.files.any { f ->
                val fk = RecordingStorage.normalizePathKey(f)
                fk == target || fk.startsWith(prefix)
            }
        }
    }

    fun ensureRegistered() {
        synchronized(lock) {
            if (registered) return
            registered = true
            RecordingController.addSessionFinishedListener { finishedDir, overrides ->
                onRecordingFinished(finishedDir, overrides)
            }
            ConversionController.addTransmuxCompletedListener { sessionDir, outputFile, overrides ->
                onTransmuxCompleted(sessionDir, outputFile, overrides)
            }
        }
    }

    private fun sessionCanonicalKey(dir: File): String =
        runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }

    private fun onRecordingFinished(sessionDir: File, overrides: RoomOverrides) {
        if (shuttingDown) return
        val config = MonitorHost.currentConfigOrNull() ?: return
        val uploadCfg = config.bilibiliUpload
        if (!effectiveSwitch(overrides.autoUploadBilibili, uploadCfg.autoUploadEnabled)) return

        // 若同时启用了自动转 MP4 且尚未生成 session.mp4，则等待转封装完成后再上传单 P MP4
        val willAutoTransmux = effectiveSwitch(overrides.autoConvertToMp4, config.autoConvertToMp4)
        val mp4 = File(sessionDir, RecordingStorage.MP4_NAME)
        if (willAutoTransmux && !(mp4.isFile && mp4.length() > 0L)) {
            AppLog.i(TAG, "已开启自动转 MP4，等待转封装完成后自动投稿：${sessionDir.name}")
            return
        }

        val targetFiles = if (mp4.isFile && mp4.length() > 0L) {
            listOf(mp4)
        } else {
            RecordingStorage.segments(sessionDir).filter { it.isFile && it.length() > 0L }
        }
        maybeAutoEnqueueSession(sessionDir, targetFiles, uploadCfg)
    }

    private fun onTransmuxCompleted(sessionDir: File, outputFile: File, overrides: RoomOverrides) {
        if (shuttingDown) return
        val config = MonitorHost.currentConfigOrNull() ?: return
        val uploadCfg = config.bilibiliUpload
        if (!effectiveSwitch(overrides.autoUploadBilibili, uploadCfg.autoUploadEnabled)) return
        maybeAutoEnqueueSession(sessionDir, listOf(outputFile), uploadCfg)
    }

    private fun maybeAutoEnqueueSession(
        sessionDir: File,
        files: List<File>,
        uploadCfg: BilibiliUploadConfig,
    ) {
        val validFiles = files.filter { it.isFile && it.length() > 0L }
        if (validFiles.isEmpty()) return

        val meta = SessionMetaStore.read(sessionDir)
        val durationSec = (meta?.durationMillis ?: 0L) / 1000L
        if (uploadCfg.minDurationSeconds > 0 && meta != null && durationSec < uploadCfg.minDurationSeconds) {
            AppLog.i(TAG, "录播时长 ${durationSec}s 低于自动投稿门槛 ${uploadCfg.minDurationSeconds}s，跳过自动投稿：${sessionDir.name}")
            return
        }

        val key = sessionCanonicalKey(sessionDir)
        val now = System.currentTimeMillis()
        var duplicate = false
        autoUploadedSessionKeys.compute(key) { _, prev ->
            if (prev != null && now - prev < 10 * 60 * 1000L) {
                duplicate = true
                prev
            } else {
                now
            }
        }
        if (duplicate) {
            AppLog.i(TAG, "该场次已在自动投稿队列中，跳过重复入队：${sessionDir.name}")
            return
        }

        val metadata = buildSessionMetadata(sessionDir, uploadCfg)
        val label = metadata.title.ifBlank { sessionDir.name }
        enqueue(label = label, files = validFiles, sessionDir = sessionDir, metadata = metadata)
    }

    /**
     * 按优先级挑出场次待投稿视频文件：带弹幕 MP4 > 无损封装 MP4 > 软字幕 MKV > 原始分段 > 兜底视频。
     */
    fun pickUploadFilesForSession(sessionDir: File): List<File> {
        val preferred = listOf(
            File(sessionDir, RecordingStorage.DANMAKU_MP4_NAME),
            File(sessionDir, RecordingStorage.MP4_NAME),
            File(sessionDir, RecordingStorage.MKV_NAME),
        ).firstOrNull { it.isFile && it.length() > 0L }
        if (preferred != null) return listOf(preferred)
        return RecordingStorage.segments(sessionDir)
            .filter { it.isFile && it.length() > 0L }
            .ifEmpty { listOfNotNull(RecordingStorage.bestVideoIn(sessionDir)?.takeIf { it.isFile && it.length() > 0L }) }
    }

    fun buildSessionMetadata(
        sessionDir: File,
        uploadCfg: BilibiliUploadConfig = MonitorHost.currentConfigOrNull()?.bilibiliUpload ?: BilibiliUploadConfig(),
    ): BilibiliUploadMetadata {
        val meta = SessionMetaStore.read(sessionDir)
        val anchor = meta?.anchorName?.takeIf { it.isNotBlank() }
            ?: meta?.displayName?.takeIf { it.isNotBlank() }
            ?: sessionDir.parentFile?.name
            ?: ""
        val roomId = meta?.roomId.orEmpty()
        val title = meta?.roomTitle.orEmpty()
        val platformName = meta?.platform?.displayName.orEmpty()
        val startedAt = meta?.startedAtMillis?.takeIf { it > 0L } ?: sessionDir.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()

        val renderedTitle = BilibiliUploader.renderTemplate(
            template = uploadCfg.titleTemplate,
            anchorName = anchor,
            roomId = roomId,
            title = title,
            platformName = platformName,
            atMillis = startedAt,
        ).ifBlank { "${anchor.ifBlank { "直播录像" }} $roomId".trim() }.take(80)

        val renderedSource = BilibiliUploader.renderTemplate(
            template = uploadCfg.sourceTemplate,
            anchorName = anchor,
            roomId = roomId,
            title = title,
            platformName = platformName,
            atMillis = startedAt,
        ).ifBlank { "$platformName $roomId".trim() }

        val renderedDesc = BilibiliUploader.renderTemplate(
            template = uploadCfg.descTemplate,
            anchorName = anchor,
            roomId = roomId,
            title = title,
            platformName = platformName,
            atMillis = startedAt,
        )

        val coverFile = if (uploadCfg.uploadCover) {
            listOf("cover.jpg", "cover.png", "cover.webp")
                .map { File(sessionDir, it) }
                .firstOrNull { it.isFile && it.length() > 0L }
        } else {
            null
        }

        return BilibiliUploadMetadata(
            title = renderedTitle,
            copyright = uploadCfg.copyright,
            source = renderedSource,
            tid = uploadCfg.tid,
            tags = uploadCfg.tags,
            desc = renderedDesc,
            coverFile = coverFile,
            line = uploadCfg.line,
        )
    }

    fun enqueue(
        label: String,
        files: List<File>,
        sessionDir: File? = null,
        metadata: BilibiliUploadMetadata,
    ): String {
        val id = UUID.randomUUID().toString()
        val validFiles = files.filter { it.isFile && it.length() > 0L }
        val totalBytes = validFiles.sumOf { it.length() }

        if (shuttingDown) {
            AppLog.i(TAG, "应用正在退出，拒绝入队投稿任务：$label")
            return id
        }
        if (validFiles.isEmpty()) {
            _tasks.update {
                it + UploadTask(
                    id = id,
                    label = label,
                    files = files,
                    sessionDir = sessionDir,
                    metadata = metadata,
                    phase = UploadPhase.FAILED,
                    message = "没有找到可上传的视频文件",
                    completedAtMillis = System.currentTimeMillis(),
                )
            }
            return id
        }

        val leaseTargets = buildList {
            addAll(validFiles)
            sessionDir?.let { add(it) }
            metadata.coverFile?.let { add(it) }
        }
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.UPLOAD, leaseTargets)
        if (lease == null) {
            _tasks.update {
                it + UploadTask(
                    id = id,
                    label = label,
                    files = validFiles,
                    sessionDir = sessionDir,
                    metadata = metadata,
                    phase = UploadPhase.FAILED,
                    totalBytes = totalBytes,
                    message = "视频文件正被删除或独占操作占用，请稍后重试",
                    completedAtMillis = System.currentTimeMillis(),
                )
            }
            return id
        }

        val task = UploadTask(
            id = id,
            label = label,
            files = validFiles,
            sessionDir = sessionDir,
            metadata = metadata,
            phase = UploadPhase.QUEUED,
            totalBytes = totalBytes,
            message = "等待上传…",
        )
        val callRef = AtomicReference<Call?>(null)

        val job = try {
            val handle = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    uploadGate.withPermit {
                        mutate(id) {
                            it.copy(phase = UploadPhase.UPLOADING, message = "正在连接 B 站上传通道…")
                        }
                        val result = uploaderProvider().uploadAndSubmit(
                            files = validFiles,
                            metadata = metadata,
                            rawCookie = cookieProvider(),
                            onProgress = { snap ->
                                mutate(id) {
                                    it.copy(
                                        phase = UploadPhase.UPLOADING,
                                        progress = snap.fraction,
                                        uploadedBytes = snap.uploadedBytes,
                                        totalBytes = snap.totalBytes,
                                        speedBytesPerSec = snap.speedBytesPerSec,
                                        message = snap.stageMessage,
                                    )
                                }
                            },
                            registerCall = { call -> callRef.set(call) },
                        )
                        mutate(id) {
                            it.copy(
                                phase = UploadPhase.COMPLETED,
                                progress = 1f,
                                uploadedBytes = totalBytes,
                                speedBytesPerSec = 0L,
                                bvid = result.bvid,
                                aid = result.aid,
                                message = if (result.bvid.isNotBlank()) "投稿成功：${result.bvid}" else "投稿成功",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e(TAG, "B 站投稿失败（$label）：${e.message}", e)
                    mutate(id) {
                        it.copy(
                            phase = UploadPhase.FAILED,
                            speedBytesPerSec = 0L,
                            message = e.message ?: "上传失败",
                            completedAtMillis = System.currentTimeMillis(),
                        )
                    }
                }
            }

            synchronized(lock) {
                if (shuttingDown) {
                    lease.close()
                    handle.cancel()
                    AppLog.i(TAG, "应用正在退出，拒绝入队投稿任务：$label")
                    return id
                }
                jobs[id] = handle
                activeCalls[id] = callRef
                _tasks.update { it + task }
                handle.invokeOnCompletion { cause ->
                    // 即使在 LAZY 未启动或排队等待前被取消，也会确定性释放租约与清理登记表
                    lease.close()
                    activeCalls.remove(id)?.getAndSet(null)?.cancel()
                    mutate(id) { existing ->
                        if (existing.phase != UploadPhase.QUEUED && existing.phase != UploadPhase.UPLOADING) {
                            existing
                        } else if (cause is CancellationException) {
                            existing.copy(
                                phase = UploadPhase.CANCELLED,
                                speedBytesPerSec = 0L,
                                message = "已取消投稿",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        } else {
                            existing.copy(
                                phase = UploadPhase.FAILED,
                                speedBytesPerSec = 0L,
                                message = cause?.message ?: "上传已终止",
                                completedAtMillis = System.currentTimeMillis(),
                            )
                        }
                    }
                    synchronized(lock) { jobs.remove(id) }
                }
            }
            handle
        } catch (t: Throwable) {
            lease.close()
            throw t
        }
        job.start()
        return id
    }

    fun retry(taskId: String): String? {
        val old = synchronized(lock) {
            val found = _tasks.value.firstOrNull {
                it.id == taskId && (it.phase == UploadPhase.FAILED || it.phase == UploadPhase.CANCELLED)
            } ?: return null
            _tasks.update { list -> list.filterNot { it.id == taskId } }
            found
        }
        return enqueue(
            label = old.label,
            files = old.files,
            sessionDir = old.sessionDir,
            metadata = old.metadata,
        )
    }

    fun cancel(taskId: String) {
        activeCalls[taskId]?.get()?.cancel()
        synchronized(lock) { jobs[taskId] }?.cancel()
    }

    fun remove(taskId: String) {
        cancel(taskId)
        _tasks.update { list -> list.filterNot { it.id == taskId } }
    }

    fun clearFinished() {
        _tasks.update { list ->
            list.filter { it.phase == UploadPhase.QUEUED || it.phase == UploadPhase.UPLOADING }
        }
    }

    fun beginShutdown() {
        shuttingDown = true
    }

    fun cancelAll() {
        val snapshotJobs = synchronized(lock) { jobs.values.toList() }
        activeCalls.values.forEach { ref -> runCatching { ref.get()?.cancel() } }
        snapshotJobs.forEach { it.cancel() }
    }

    internal fun resetForTest() {
        cancelAll()
        shuttingDown = false
        _tasks.value = emptyList()
        autoUploadedSessionKeys.clear()
        uploaderProvider = { BilibiliUploader() }
        cookieProvider = { Credentials.cookieFor(PlatformId.BILIBILI) }
    }

    private fun mutate(id: String, transform: (UploadTask) -> UploadTask) {
        _tasks.update { list ->
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) list else list.toMutableList().apply { this[idx] = transform(this[idx]) }
        }
    }
}
