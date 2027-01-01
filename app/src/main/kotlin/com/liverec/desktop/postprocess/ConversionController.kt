package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.ConcurrencyGate
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ConvertMode(val displayName: String) {
    TRANSMUX("无损转封装 MP4"),
    MKV_SUBTITLE("软字幕 MKV 封装"),
    BURN_DANMAKU("硬件加速弹幕硬压制"),
}

enum class ConvertPhase {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class ConvertTask(
    val id: String,
    val sessionDir: File,
    val mode: ConvertMode,
    val label: String,
    val phase: ConvertPhase = ConvertPhase.QUEUED,
    val progress: Float = 0f,
    val message: String? = null,
    val startedAtMillis: Long = System.currentTimeMillis(),
    val outputFile: File? = null,
    /** 本场录制带来的房间级覆盖项；手动发起的转换用默认（全继承）。 */
    val overrides: RoomOverrides = RoomOverrides(),
    val burnOptions: DanmakuBurnOptions = DanmakuBurnOptions(),
    val styleSnapshot: DanmakuStyleConfig? = null,
    /** 是否由录制完成自动触发；仅自动转封装完成时才通知自动投稿链路，防止手动转码误发旧录播。 */
    val automatic: Boolean = false,
)

object ConversionController {

    private const val TAG = "ConversionController"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private val _tasks = MutableStateFlow<List<ConvertTask>>(emptyList())
    val tasks: StateFlow<List<ConvertTask>> = _tasks.asStateFlow()

    private val runningJobs = mutableMapOf<String, Job>()
    private val sessionMutexes = ConcurrentHashMap<String, Mutex>()
    private val transmuxCompletedListeners = java.util.concurrent.CopyOnWriteArrayList<(File, File, RoomOverrides) -> Unit>()

    fun addTransmuxCompletedListener(listener: (sessionDir: File, outputFile: File, overrides: RoomOverrides) -> Unit) {
        transmuxCompletedListeners += listener
    }

    // 额度来自用户设置，而用户改这个值时很可能已经有任务在跑 ——
    // 所以闸门每次取号都现读配置，不用定容量的 Semaphore。见 [ConcurrencyGate]。
    private val gate = ConcurrencyGate {
        runCatching { MonitorHost.store.config.value.maxConcurrentConversions }.getOrDefault(2)
    }

    init {
        // 挂载到 RecordingController 的录制结束回调
        RecordingController.onSessionFinished = { finishedDir, overrides ->
            maybeAutoStart(finishedDir, overrides)
        }
        // 正在排队或转换中的会话目录受清理保护，避免转码中途被清理任务删掉
        RecordingCleaner.registerConvertingPathsProvider { activeConversionPaths() }
    }

    private fun activeConversionPaths(): Set<String> =
        _tasks.value
            .filter { it.phase == ConvertPhase.QUEUED || it.phase == ConvertPhase.RUNNING }
            .mapTo(mutableSetOf()) { normalizeDirPath(it.sessionDir) }

    private fun normalizeDirPath(dir: File): String =
        runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }

    /** 确保 `init` 在主进程启动时即执行，避免首次打开界面前录制结束漏掉自动转封装。 */
    private var configObserver: Job? = null

    fun ensureRegistered() {
        synchronized(lock) {
            if (configObserver == null) {
                configObserver = scope.launch {
                    MonitorHost.store.config.collect { gate.notifyLimitChanged() }
                }
            }
        }
    }

    val activeCount: Int
        get() = _tasks.value.count { it.phase == ConvertPhase.RUNNING || it.phase == ConvertPhase.QUEUED }

    fun maybeAutoStart(sessionDir: File, overrides: RoomOverrides = RoomOverrides()) {
        val config = runCatching { MonitorHost.store.config.value }.getOrNull() ?: return
        if (!effectiveSwitch(overrides.autoConvertToMp4, config.autoConvertToMp4)) return

        val targetMp4 = File(sessionDir, RecordingStorage.MP4_NAME)
        if (targetMp4.exists() && targetMp4.length() > 0L) {
            AppLog.i(TAG, "已存在转码产物，跳过自动转码：${sessionDir.name}")
            return
        }

        AppLog.i(TAG, "录制完成，自动触发无损转封装 MP4：${sessionDir.name}")
        enqueue(sessionDir, ConvertMode.TRANSMUX, overrides, automatic = true)
    }

    fun enqueue(
        sessionDir: File,
        mode: ConvertMode,
        overrides: RoomOverrides = RoomOverrides(),
        burnOptions: DanmakuBurnOptions = DanmakuBurnOptions(),
        automatic: Boolean = false,
        styleSnapshot: DanmakuStyleConfig? = null,
    ): String {
        val id = UUID.randomUUID().toString()
        // 排队也是占用，先和实际删除竞争租约，再读取场次信息或向队列公开任务。
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.CONVERSION, listOf(sessionDir))
        val job = try {
            val reason = when {
                lease == null -> "录播目录正在执行删除或其他文件操作，请稍后重试"
                !sessionDir.isDirectory -> "录播目录不存在"
                else -> null
            }
            val meta = if (reason == null) SessionMetaStore.read(sessionDir) else null
            val task = ConvertTask(
                id = id,
                sessionDir = sessionDir,
                mode = mode,
                label = meta?.roomTitle ?: meta?.displayName ?: sessionDir.name,
                overrides = overrides,
                burnOptions = burnOptions,
                styleSnapshot = styleSnapshot,
                automatic = automatic,
            )
            if (lease == null || reason != null) {
                lease?.close()
                _tasks.update { it + task.copy(phase = ConvertPhase.FAILED, message = reason) }
                return id
            }

            val sessionKey = normalizeDirPath(task.sessionDir)
            val mutex = sessionMutexes.computeIfAbsent(sessionKey) { Mutex() }
            val handle = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    gate.withSlot {
                        mutex.withLock {
                            // 等待字幕队列排空，再与后续新增的字幕任务共用同一场次互斥锁。
                            com.liverec.desktop.translate.SubtitleService.queue.awaitIdle(task.sessionDir)
                            com.liverec.desktop.translate.SubtitleMediaLocks.forDir(task.sessionDir).withLock {
                                runTask(task, sessionKey, lease)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e(TAG, "转换任务失败：${e.message}", e)
                    mutate(id) { it.copy(phase = ConvertPhase.FAILED, message = e.message ?: "未知异常") }
                }
            }

            synchronized(lock) {
                runningJobs[id] = handle
                _tasks.update { it + task }
                handle.invokeOnCompletion { cause ->
                    // 也覆盖 LAZY 尚未启动、等待名额/字幕锁时的取消。close 可重复调用。
                    lease.close()
                    mutate(id) { existing ->
                        if (existing.phase != ConvertPhase.QUEUED && existing.phase != ConvertPhase.RUNNING) existing
                        else if (cause is CancellationException) existing.copy(phase = ConvertPhase.CANCELLED, message = "已取消")
                        else existing.copy(phase = ConvertPhase.FAILED, message = cause?.message ?: "转换已终止")
                    }
                    synchronized(lock) { runningJobs.remove(id) }
                }
            }
            handle
        } catch (e: Throwable) {
            lease?.close()
            throw e
        }
        job.start()
        return id
    }

    fun enqueueRemuxMp4(sessionDir: File): String = enqueue(sessionDir, ConvertMode.TRANSMUX)
    fun enqueueRemuxMkv(sessionDir: File): String = enqueue(sessionDir, ConvertMode.MKV_SUBTITLE)
    fun enqueueBurnDanmaku(sessionDir: File): String = enqueue(sessionDir, ConvertMode.BURN_DANMAKU)

    /** 重新入队失败或取消的任务，沿用原任务的房间覆盖项、自动标记、样式快照与压制图层。 */
    fun retry(id: String): String? {
        val task = _tasks.value.firstOrNull {
            it.id == id && (it.phase == ConvertPhase.FAILED || it.phase == ConvertPhase.CANCELLED)
        } ?: return null
        return enqueue(
            sessionDir = task.sessionDir,
            mode = task.mode,
            overrides = task.overrides,
            burnOptions = task.burnOptions,
            automatic = task.automatic,
            styleSnapshot = task.styleSnapshot,
        )
    }

    /** 挂起等待指定任务结束（完成/失败/取消）；若任务已被移除则返回 null。 */
    suspend fun awaitTask(id: String): ConvertTask? {
        val current = _tasks.value.firstOrNull { it.id == id } ?: return null
        if (current.phase != ConvertPhase.QUEUED && current.phase != ConvertPhase.RUNNING) return current
        return _tasks
            .first { list ->
                val found = list.firstOrNull { it.id == id }
                found == null || (found.phase != ConvertPhase.QUEUED && found.phase != ConvertPhase.RUNNING)
            }
            .firstOrNull { it.id == id }
    }

    fun cancel(id: String) {
        synchronized(lock) {
            runningJobs[id]?.cancel()
        }
        mutate(id) { it.copy(phase = ConvertPhase.CANCELLED, message = "已取消") }
    }

    fun cancelAll() {
        val keys = synchronized(lock) { runningJobs.keys.toList() }
        keys.forEach(::cancel)
    }

    fun remove(id: String) {
        cancel(id)
        _tasks.update { it.filterNot { t -> t.id == id } }
    }

    fun clearFinished() {
        _tasks.update { it.filter { t -> t.phase == ConvertPhase.RUNNING || t.phase == ConvertPhase.QUEUED } }
    }

    private suspend fun runTask(task: ConvertTask, sessionKey: String, lease: MediaPathLeases.Lease) {
        currentCoroutineContext().ensureActive()
        val activeRecDirs = RecordingController.activeSessionPaths()
            .mapTo(mutableSetOf()) { normalizeDirPath(File(it)) }
        if (sessionKey in activeRecDirs) {
            AppLog.w(TAG, "会话仍在录制中，拒绝启动转换：${task.label}")
            mutate(task.id) { it.copy(phase = ConvertPhase.FAILED, message = "该场次仍在录制中，请停止录制后再试") }
            return
        }

        mutate(task.id) { it.copy(phase = ConvertPhase.RUNNING, message = "处理中…") }
        AppLog.i(TAG, "开始执行转换任务：${task.mode.displayName} - ${task.label}")

        val config = runCatching { MonitorHost.store.config.value }.getOrNull()
        val ffmpegBin = config?.let { FFmpegEngine.resolveFfmpegPath(it.ffmpegPath) } ?: FFmpegEngine.resolveFfmpegPath()
        val hwAcc = config?.hardwareAcceleration ?: "auto"

        val resultFile = when (task.mode) {
            ConvertMode.TRANSMUX -> RemuxWorker.remuxToMp4(
                sessionDir = task.sessionDir,
                ffmpegBin = ffmpegBin,
                onProgress = { p -> mutate(task.id) { it.copy(progress = p) } },
            )
            ConvertMode.MKV_SUBTITLE -> RemuxWorker.remuxToMkvWithSubtitles(
                sessionDir = task.sessionDir,
                ffmpegBin = ffmpegBin,
                onProgress = { p -> mutate(task.id) { it.copy(progress = p) } },
            )
            ConvertMode.BURN_DANMAKU -> DanmakuBurnWorker.burnDanmaku(
                sessionDir = task.sessionDir,
                ffmpegBin = ffmpegBin,
                hwPreference = hwAcc,
                options = task.burnOptions,
                onProgress = { p -> mutate(task.id) { it.copy(progress = p) } },
                style = task.styleSnapshot,
            )
        }
        if (resultFile == null || !resultFile.isFile || resultFile.length() <= 0L) {
            mutate(task.id) { it.copy(phase = ConvertPhase.FAILED, message = "转换未成功生成目标文件") }
            return
        }

        // 产物验证以前继续持有共享租约，避免验证期间清理掉成品或源。
        if (task.mode == ConvertMode.TRANSMUX &&
            effectiveSwitch(task.overrides.deleteSourceAfterConvert, config?.deleteSourceAfterConvert == true)
        ) {
            val expectedDurationMillis = SessionMetaStore.read(task.sessionDir)?.durationMillis ?: 0L
            val probed = MediaProbe.probeCancellable(resultFile, ffmpegBin)
            val safeToDelete = shouldDeleteSourceSegments(
                metaDurationMillis = expectedDurationMillis,
                outputExists = resultFile.exists(),
                outputBytes = resultFile.length(),
                outputHasStream = probed.hasVideo || probed.hasAudio,
                outputDurationMillis = probed.durationMillis,
                hasVideo = probed.hasVideo,
                videoDurationMillis = probed.videoDurationMillis,
                audioDurationMillis = probed.audioDurationMillis,
            )
            if (safeToDelete) {
                val segments = RecordingStorage.segments(task.sessionDir)
                currentCoroutineContext().ensureActive()
                // 先放自己的共享租约，随后尝试独占全批；其它任务并发入队即保留全部分段。
                lease.close()
                val deletedBytes = deleteIdleSourceSegments(task.sessionDir, segments)
                if (deletedBytes == null) {
                    AppLog.i(TAG, "${task.label} 的录制源正在被其他任务占用，已保留全部 FLV 分段")
                } else if (deletedBytes > 0) {
                    AppLog.i(TAG, "已清理 FLV 源分段文件，释放 ${RecordingStorage.formatSize(deletedBytes)}")
                }
            } else {
                AppLog.w(
                    TAG,
                    "转封装产物校验未通过（hasStream=${probed.hasVideo || probed.hasAudio}, " +
                        "outDuration=${probed.durationMillis}ms, metaDuration=${expectedDurationMillis}ms），" +
                        "保留 FLV 源文件",
                )
            }
        }
        currentCoroutineContext().ensureActive()
        mutate(task.id) {
            it.copy(phase = ConvertPhase.COMPLETED, progress = 1f, message = "已完成", outputFile = resultFile)
        }
        RecordingStorage.notifyChanged()
        AppLog.i(TAG, "转换任务完成：${task.label} -> ${resultFile.name}")
        if (task.mode == ConvertMode.TRANSMUX && task.automatic) {
            transmuxCompletedListeners.forEach { listener ->
                runCatching { listener(task.sessionDir, resultFile, task.overrides) }
                    .onFailure { err -> AppLog.w(TAG, "转封装完成监听回调异常：${err.message}", err) }
            }
        }
    }

    /** 如果任何分段（包括还没打开的后段）被占用，则一段也不删。 */
    internal fun deleteIdleSourceSegments(sessionDir: File, segments: List<File>): Long? {
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, segments + sessionDir) ?: return null
        return lease.use {
            segments.sumOf { file -> val size = file.length(); if (file.delete()) size else 0L }
        }
    }

    internal fun shouldDeleteSourceSegments(
        metaDurationMillis: Long,
        outputExists: Boolean,
        outputBytes: Long,
        outputHasStream: Boolean,
        outputDurationMillis: Long,
        hasVideo: Boolean = true,
        videoDurationMillis: Long = 0L,
        audioDurationMillis: Long = 0L,
    ): Boolean {
        if (!outputExists || outputBytes <= 0L) return false
        if (!outputHasStream || outputDurationMillis <= 0L) return false
        // 严格防截断：成品总时长必须达到元数据记录时长的 90% 以上
        if (metaDurationMillis > 10_000L && outputDurationMillis < (metaDurationMillis * 9L) / 10L) return false
        // 若视频轨自身时长明显短于元数据或音频轨，说明后半段丢画面/绿屏截断，绝不删原始 FLV
        if (hasVideo && videoDurationMillis > 0L) {
            if (metaDurationMillis > 10_000L && videoDurationMillis < (metaDurationMillis * 9L) / 10L) return false
            if (audioDurationMillis > 10_000L && videoDurationMillis < (audioDurationMillis * 9L) / 10L) return false
        }
        return true
    }

    private fun mutate(id: String, transform: (ConvertTask) -> ConvertTask) {
        _tasks.update { current ->
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) current
            else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}
