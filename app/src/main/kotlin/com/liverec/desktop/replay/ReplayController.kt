package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.effectivePriceCoin
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.REPLAY_DURATION_INHERIT
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.effectiveRecordDanmaku
import com.liverec.desktop.data.effectiveReplayDurationSeconds
import com.liverec.desktop.data.effectiveSwitch
import com.liverec.desktop.data.sanitizeReplaySurgeCooldownSeconds
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.recorder.FlvRecorder
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.FlvTagSink
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class ReplayPhase { PREPARING, BUFFERING, STOPPING }

internal const val STREAM_STALL_THRESHOLD_MILLIS = 4_000L

internal fun isReplayStreamActive(
    running: Boolean,
    lastTagAtMillis: Long,
    nowMillis: Long,
): Boolean {
    if (!running || lastTagAtMillis <= 0L || nowMillis < lastTagAtMillis) return false
    return nowMillis - lastTagAtMillis <= STREAM_STALL_THRESHOLD_MILLIS
}

/** Tracks stream activity transitions across the recorder monitor and danmaku callback threads. */
internal class ReplayStreamStallTracker {
    private var streamWasStalled = false

    /** Runs [onResumed] once on recovery, before any observer can treat the stream as active. */
    @Synchronized
    fun observe(streamIsActive: Boolean, onResumed: () -> Unit = {}): Boolean {
        if (!streamIsActive) {
            streamWasStalled = true
            return false
        }
        if (streamWasStalled) {
            onResumed()
            streamWasStalled = false
        }
        return true
    }
}

data class ReplaySession(
    val key: String,
    val platform: PlatformId,
    val roomInput: String,
    val roomId: String? = null,
    val streamerId: String? = null,
    val displayName: String? = null,
    val automatic: Boolean = false,
    val phase: ReplayPhase = ReplayPhase.PREPARING,
    val title: String? = null,
    val anchorName: String? = null,
    val requestedQuality: Int = QUALITY_AUTO,
    val qualityLabel: String? = null,
    val targetWindowSeconds: Int = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS,
    val bufferedMillis: Long = 0L,
    val bufferBytes: Long = 0L,
    val kbps: Int = 0,
    val danmakuBufferedCount: Int = 0,
    val savingCount: Int = 0,
    val lastSavedFile: File? = null,
    val lastSavedSessionDir: File? = null,
    val lastSavedAtMillis: Long = 0L,
    val message: String? = null,
    val startedAtMillis: Long = 0L,
) {
    val label: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: anchorName?.takeIf { it.isNotBlank() }
            ?: roomId
            ?: roomInput

    val isSaving: Boolean get() = savingCount > 0
}

sealed interface ReplaySaveEvent {
    data class Saved(
        val sessionKey: String,
        val platform: PlatformId,
        val roomId: String,
        val streamerId: String?,
        val label: String,
        val sessionDir: File,
        val file: File,
        val assFile: File?,
        val durationMillis: Long,
        val sizeBytes: Long,
        val viaHotkey: Boolean,
        val autoTriggered: Boolean = false,
        val triggerReason: String? = null,
    ) : ReplaySaveEvent

    data class Failed(
        val sessionKey: String?,
        val label: String?,
        val reason: String,
        val viaHotkey: Boolean,
        val autoTriggered: Boolean = false,
    ) : ReplaySaveEvent
}

/** 多路即时回放控制器；录制流、弹幕采集与回放导出彼此独立。 */
object ReplayController {
    private const val TAG = "ReplayController"
    private const val STATS_REFRESH_MILLIS = 500L
    private const val DANMAKU_JOIN_TIMEOUT_MILLIS = 3_000L

    private class Handle(
        val key: String,
        val bufferDir: File,
        val buffer: ReplayChunkBuffer,
        val danmakuBuffer: ReplayDanmakuBuffer?,
        val surgeDetector: ReplayDanmakuSurgeDetector?,
        val recorder: FlvRecorder,
        val directoryKey: String,
    ) {
        val inFlightExports = AtomicInteger(0)
        var stopped: Boolean = false // guarded by lock
        var finalOutTs: Long = 0L
        val cleanupStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val globalInFlightExports = AtomicInteger(0)
    private val jobs = mutableMapOf<String, Job>()
    private val handles = mutableMapOf<String, Handle>()
    private val drainingHandles = mutableListOf<Handle>()

    private val _sessions = MutableStateFlow<List<ReplaySession>>(emptyList())
    val sessions: StateFlow<List<ReplaySession>> = _sessions.asStateFlow()

    private val _saveEvents = MutableSharedFlow<ReplaySaveEvent>(extraBufferCapacity = 32)
    val saveEvents: SharedFlow<ReplaySaveEvent> = _saveEvents.asSharedFlow()

    private val _pinnedTargetKey = MutableStateFlow<String?>(null)
    val pinnedTargetKey: StateFlow<String?> = _pinnedTargetKey.asStateFlow()

    private val _selectedTargetKey = MutableStateFlow<String?>(null)
    val selectedTargetKey: StateFlow<String?> = _selectedTargetKey.asStateFlow()

    @Volatile
    private var shuttingDown = false

    @Volatile
    private var replayDurationSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS }

    @Volatile
    private var replayMaxBufferBytesProvider: () -> Long = { MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES }

    @Volatile
    private var recordDanmakuProvider: () -> Boolean = { true }

    @Volatile
    private var recordDanmakuGiftProvider: () -> Boolean = { false }

    @Volatile
    private var minGiftPriceRmbProvider: () -> Int = { 1 }

    @Volatile
    private var recordDanmakuSuperChatProvider: () -> Boolean = { true }

    @Volatile
    private var filterDuplicateDanmakuProvider: () -> Boolean = { true }

    @Volatile
    private var replayAutoSaveOnDanmakuSurgeProvider: () -> Boolean = { true }

    @Volatile
    private var replaySurgeSensitivityProvider: () -> ReplaySurgeSensitivity = { ReplaySurgeSensitivity.DEFAULT }

    @Volatile
    private var replaySurgeCooldownSecondsProvider: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS }

    @Volatile
    private var ffmpegPathProvider: () -> String = {
        com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()
    }

    val activeCount: Int
        get() = _sessions.value.count { it.phase == ReplayPhase.PREPARING || it.phase == ReplayPhase.BUFFERING }

    val activeExportCount: Int
        get() = globalInFlightExports.get()

    val hasActiveExports: Boolean
        get() = globalInFlightExports.get() > 0

    fun isBuffering(key: String): Boolean = _sessions.value.any {
        it.key == key && (it.phase == ReplayPhase.PREPARING || it.phase == ReplayPhase.BUFFERING)
    }

    fun session(key: String): ReplaySession? = _sessions.value.firstOrNull { it.key == key }

    /** 包含正在缓冲的目录以及仍被导出快照引用的已停止目录。 */
    fun activeBufferDirs(): Set<File> = synchronized(lock) {
        (handles.values + drainingHandles).mapTo(linkedSetOf()) { it.bufferDir }
    }

    fun setSelectedTarget(key: String?) {
        _selectedTargetKey.value = key
    }

    fun setPinnedTarget(key: String?) {
        _pinnedTargetKey.value = key
    }

    fun togglePinnedTarget(key: String) {
        _pinnedTargetKey.value = if (_pinnedTargetKey.value == key) null else key
    }

    fun resolveHotkeyTarget(): ReplaySession? = selectHotkeyTarget(
        sessions = _sessions.value,
        pinnedKey = _pinnedTargetKey.value,
        selectedKey = _selectedTargetKey.value,
    )

    fun configure(
        replayDurationSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS },
        replayMaxBufferBytes: () -> Long = { MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES },
        recordDanmaku: () -> Boolean = { true },
        recordDanmakuGift: () -> Boolean = { false },
        minGiftPriceRmb: () -> Int = { 1 },
        recordDanmakuSuperChat: () -> Boolean = { true },
        filterDuplicateDanmaku: () -> Boolean = { true },
        ffmpegPath: () -> String = {
            com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath()
        },
        replayAutoSaveOnDanmakuSurge: () -> Boolean = { true },
        replaySurgeSensitivity: () -> ReplaySurgeSensitivity = { ReplaySurgeSensitivity.DEFAULT },
        replaySurgeCooldownSeconds: () -> Int = { MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS },
    ) {
        replayDurationSecondsProvider = replayDurationSeconds
        replayMaxBufferBytesProvider = replayMaxBufferBytes
        recordDanmakuProvider = recordDanmaku
        recordDanmakuGiftProvider = recordDanmakuGift
        minGiftPriceRmbProvider = minGiftPriceRmb
        recordDanmakuSuperChatProvider = recordDanmakuSuperChat
        filterDuplicateDanmakuProvider = filterDuplicateDanmaku
        ffmpegPathProvider = ffmpegPath
        replayAutoSaveOnDanmakuSurgeProvider = replayAutoSaveOnDanmakuSurge
        replaySurgeSensitivityProvider = replaySurgeSensitivity
        replaySurgeCooldownSecondsProvider = replaySurgeCooldownSeconds
    }

    /** 全局设置修改后立即调整现有缓冲区与激增检测策略，不必重启正在进行的回放。 */
    fun applyConfigUpdate(
        globalDurationSeconds: Int,
        maxBufferBytes: Long,
        perRoomDurationByKey: Map<String, Int> = emptyMap(),
        autoSaveOnDanmakuSurge: Boolean = replayAutoSaveOnDanmakuSurgeProvider(),
        surgeSensitivity: ReplaySurgeSensitivity = replaySurgeSensitivityProvider(),
        surgeCooldownSeconds: Int = replaySurgeCooldownSecondsProvider(),
    ) {
        val cleanCooldown = sanitizeReplaySurgeCooldownSeconds(surgeCooldownSeconds)
        val durations = mutableMapOf<String, Int>()
        synchronized(lock) {
            val updated = _sessions.value.map { session ->
                if (session.phase == ReplayPhase.STOPPING) return@map session
                val perRoom = perRoomDurationByKey[session.key] ?: REPLAY_DURATION_INHERIT
                val seconds = effectiveReplayDurationSeconds(perRoom, globalDurationSeconds)
                durations[session.key] = seconds
                session.copy(targetWindowSeconds = seconds)
            }
            _sessions.value = updated
            for ((key, handle) in handles) {
                if (handle.stopped) continue
                val seconds = durations[key] ?: effectiveReplayDurationSeconds(
                    perRoomDurationByKey[key] ?: REPLAY_DURATION_INHERIT,
                    globalDurationSeconds,
                )
                handle.buffer.updateLimits(seconds * 1_000L, maxBufferBytes.coerceAtLeast(0L))
                handle.danmakuBuffer?.updateWindow(seconds * 1_000L)
                handle.surgeDetector?.updateConfig(
                    enabled = autoSaveOnDanmakuSurge,
                    sensitivity = surgeSensitivity,
                    cooldownSeconds = cleanCooldown,
                )
            }
            // 新句柄在同一把锁内读取这些 provider 后发布；配置快照也必须在锁内一并替换。
            replayDurationSecondsProvider = { globalDurationSeconds }
            replayMaxBufferBytesProvider = { maxBufferBytes.coerceAtLeast(0L) }
            replayAutoSaveOnDanmakuSurgeProvider = { autoSaveOnDanmakuSurge }
            replaySurgeSensitivityProvider = { surgeSensitivity }
            replaySurgeCooldownSecondsProvider = { cleanCooldown }
        }
    }

    fun start(
        platform: PlatformId,
        roomInput: String,
        key: String = "${platform.key}:${roomInput.trim()}",
        streamerId: String? = null,
        displayName: String? = null,
        automatic: Boolean = false,
        quality: Int = QUALITY_AUTO,
        perRoomReplayDurationSeconds: Int = REPLAY_DURATION_INHERIT,
        perRoomRecordDanmaku: Int = DANMAKU_INHERIT,
        overrides: RoomOverrides = RoomOverrides(),
    ): Boolean {
        val targetSeconds = runCatching {
            effectiveReplayDurationSeconds(perRoomReplayDurationSeconds, replayDurationSecondsProvider())
        }.getOrElse { error ->
            AppLog.w(TAG, "读取回放时长配置失败，使用默认值：${error.message}", error)
            MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS
        }
        val maxBytes = runCatching { replayMaxBufferBytesProvider().coerceAtLeast(0L) }
            .getOrElse { error ->
                AppLog.w(TAG, "读取回放容量配置失败，使用默认值：${error.message}", error)
                MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES
            }
        val initial = ReplaySession(
            key = key,
            platform = platform,
            roomInput = roomInput,
            streamerId = streamerId,
            displayName = displayName,
            automatic = automatic,
            requestedQuality = quality,
            targetWindowSeconds = targetSeconds,
            startedAtMillis = System.currentTimeMillis(),
            message = "正在解析房间号…",
        )
        val job = synchronized(lock) {
            if (shuttingDown) {
                AppLog.i(TAG, "应用正在退出，拒绝启动即时回放：$key")
                return false
            }
            if (jobs.containsKey(key)) {
                AppLog.w(TAG, "$key 已在即时回放缓冲中，忽略本次请求")
                return false
            }
            if (RecordingController.isRecording(key)) {
                AppLog.w(TAG, "$key 正在完整录制，拒绝同时启动即时回放")
                return false
            }
            _sessions.update { current -> current.filterNot { it.key == key } + initial }
            scope.launch {
                runSession(
                    key = key,
                    platform = platform,
                    roomInput = roomInput,
                    streamerId = streamerId,
                    displayName = displayName,
                    automatic = automatic,
                    quality = quality,
                    perRoomReplayDurationSeconds = perRoomReplayDurationSeconds,
                    perRoomRecordDanmaku = perRoomRecordDanmaku,
                    overrides = overrides,
                    maxBufferBytes = maxBytes,
                )
            }.also { jobs[key] = it }
        }
        job.invokeOnCompletion {
            synchronized(lock) {
                if (jobs[key] === job) jobs.remove(key)
            }
            removeSessionIfFinished(key)
        }
        return true
    }

    suspend fun bufferUntilDone(
        platform: PlatformId,
        roomInput: String,
        key: String,
        streamerId: String,
        displayName: String?,
        perRoomReplayDurationSeconds: Int,
        perRoomRecordDanmaku: Int,
        quality: Int = QUALITY_AUTO,
        overrides: RoomOverrides = RoomOverrides(),
    ) {
        if (!start(
                platform = platform,
                roomInput = roomInput,
                key = key,
                streamerId = streamerId,
                displayName = displayName,
                automatic = true,
                quality = quality,
                perRoomReplayDurationSeconds = perRoomReplayDurationSeconds,
                perRoomRecordDanmaku = perRoomRecordDanmaku,
                overrides = overrides,
            )
        ) return
        val job = synchronized(lock) { jobs[key] }
        job?.join()
    }

    fun saveReplay(
        key: String,
        viaHotkey: Boolean = false,
        autoTriggered: Boolean = false,
        triggerReason: String? = null,
    ): Boolean {
        val captured: Triple<Handle, ReplaySnapshot, ReplaySession>
        val frozenDanmaku: List<DanmakuItem>
        synchronized(lock) {
            val handle = handles[key]
            val sessionSnapshot = _sessions.value.firstOrNull { it.key == key }
            if (handle == null || sessionSnapshot == null || handle.stopped ||
                sessionSnapshot.phase != ReplayPhase.BUFFERING
            ) {
                if (autoTriggered) {
                    AppLog.i(TAG, "$key 弹幕激增自动保存跳过：缓冲区未就绪")
                } else {
                    emitFailure(key, sessionSnapshot?.label, "该主播目前没有可保存的即时回放缓冲", viaHotkey, autoTriggered)
                }
                return false
            }
            if (autoTriggered && sessionSnapshot.savingCount > 0) {
                AppLog.i(TAG, "$key 弹幕激增自动保存跳过：已有 ${sessionSnapshot.savingCount} 个回放正在保存")
                return false
            }
            handle.inFlightExports.incrementAndGet()
            val snapshot = try {
                handle.buffer.captureSnapshot(sessionSnapshot.targetWindowSeconds * 1_000L)
            } catch (error: Exception) {
                handle.inFlightExports.decrementAndGet()
                AppLog.w(TAG, "建立回放快照失败：${error.message}", error)
                if (!autoTriggered) {
                    emitFailure(key, sessionSnapshot.label, error.message ?: "建立回放快照失败", viaHotkey, autoTriggered)
                }
                return false
            }
            if (snapshot == null) {
                handle.inFlightExports.decrementAndGet()
                if (autoTriggered) {
                    AppLog.i(TAG, "$key 弹幕激增自动保存跳过：当前回放缓冲暂无可保存画面")
                } else {
                    emitFailure(key, sessionSnapshot.label, "当前回放缓冲暂无可保存画面", viaHotkey, autoTriggered)
                }
                return false
            }
            if (!autoTriggered) {
                // 手动保存同步记录冷却基点，避免紧接着抵达的迟到弹幕再次自动连存同一片段。
                handle.surgeDetector?.markSaved(handle.recorder.stats.value.outputDurationMillis)
            }
            frozenDanmaku = try {
                handle.danmakuBuffer?.snapshotSlice(snapshot.sliceStartOutTs, snapshot.sliceEndOutTs).orEmpty()
            } catch (error: Exception) {
                AppLog.w(TAG, "复制回放弹幕快照失败，继续保存媒体：${error.message}", error)
                emptyList()
            }
            captured = Triple(handle, snapshot, sessionSnapshot)
            mutate(key) { it.copy(savingCount = it.savingCount + 1, message = null) }
        }

        val (handle, snapshot, sessionSnapshot) = captured
        globalInFlightExports.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            try {
                val label = sessionSnapshot.label
                val anchorName = sessionSnapshot.anchorName?.takeIf { it.isNotBlank() }
                    ?: sessionSnapshot.displayName?.takeIf { it.isNotBlank() }
                    ?: label
                val streamerId = sessionSnapshot.streamerId
                val metadata = ReplayExportMetadata(
                    platform = sessionSnapshot.platform,
                    roomId = sessionSnapshot.roomId?.takeIf { it.isNotBlank() } ?: sessionSnapshot.roomInput,
                    anchorName = anchorName,
                    displayName = sessionSnapshot.displayName,
                    roomTitle = sessionSnapshot.title,
                    qualityLabel = sessionSnapshot.qualityLabel,
                    automatic = sessionSnapshot.automatic,
                    filterDuplicateDanmaku = runCatching(filterDuplicateDanmakuProvider).getOrDefault(true),
                )
                val exportResult = try {
                    ReplayExporter.exportSnapshot(
                        snapshot = snapshot,
                        danmakuItems = frozenDanmaku,
                        metadata = metadata,
                        ffmpegPath = runCatching { ffmpegPathProvider() }
                            .getOrElse { com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath() },
                        recordingsRoot = RecordingStorage.root(),
                    )
                } catch (error: Throwable) {
                    // exporter 自身应封装异常；此兜底保证意外异常仍释放快照引用。
                    snapshot.release()
                    Result.failure(error)
                }

                val outcome = exportResult.getOrNull()
                synchronized(lock) {
                    if (outcome != null) {
                        if (autoTriggered) {
                            AppLog.i(
                                TAG,
                                "$key 弹幕激增自动保存完成：${outcome.file.name}（${outcome.durationMillis / 1000}s，${triggerReason ?: "弹幕激增"}）",
                            )
                        }
                        mutate(key) {
                            it.copy(
                                savingCount = (it.savingCount - 1).coerceAtLeast(0),
                                lastSavedFile = outcome.file,
                                lastSavedSessionDir = outcome.sessionDir,
                                lastSavedAtMillis = System.currentTimeMillis(),
                                message = null,
                            )
                        }
                        _saveEvents.tryEmit(
                            ReplaySaveEvent.Saved(
                                sessionKey = key,
                                platform = sessionSnapshot.platform,
                                roomId = sessionSnapshot.roomId?.takeIf { it.isNotBlank() }
                                    ?: sessionSnapshot.roomInput,
                                streamerId = streamerId,
                                label = label,
                                sessionDir = outcome.sessionDir,
                                file = outcome.file,
                                assFile = outcome.assFile,
                                durationMillis = outcome.durationMillis,
                                sizeBytes = outcome.sizeBytes,
                                viaHotkey = viaHotkey,
                                autoTriggered = autoTriggered,
                                triggerReason = triggerReason,
                            ),
                        )
                    } else {
                        val reason = exportResult.exceptionOrNull()?.message ?: "即时回放导出失败"
                        if (autoTriggered) {
                            AppLog.w(TAG, "$key 弹幕激增自动保存失败：$reason")
                        }
                        mutate(key) { it.copy(savingCount = (it.savingCount - 1).coerceAtLeast(0), message = reason) }
                        emitFailure(key, label, reason, viaHotkey, autoTriggered)
                    }
                }
            } finally {
                val cleanup = synchronized(lock) {
                    val count = handle.inFlightExports.decrementAndGet()
                    globalInFlightExports.decrementAndGet()
                    check(count >= 0) { "回放导出引用计数下溢：${handle.key}" }
                    takeCleanupLocked(handle)
                }
                cleanup?.let(::cleanupHandle)
                removeSessionIfFinished(key)
            }
        }
        return true
    }

    fun saveActiveTargetReplay(viaHotkey: Boolean = true): Boolean {
        val target = resolveHotkeyTarget()
        if (target == null) {
            emitFailure(null, null, "当前没有正在进行即时回放缓冲的主播", viaHotkey)
            return false
        }
        return saveReplay(target.key, viaHotkey)
    }

    fun saveAllReplays(viaHotkey: Boolean = false): Int {
        val keys = _sessions.value.filter { it.phase == ReplayPhase.BUFFERING }.map { it.key }
        return keys.count { saveReplay(it, viaHotkey) }
    }

    fun stop(key: String) {
        val job = synchronized(lock) { jobs[key] } ?: return
        _sessions.update { current ->
            current.map { if (it.key == key) it.copy(phase = ReplayPhase.STOPPING, message = "正在结束回放缓冲…") else it }
        }
        AppLog.i(TAG, "收到停止即时回放请求：$key")
        val recorder = synchronized(lock) { handles[key]?.recorder }
        if (recorder != null) {
            recorder.stop()
            scope.launch {
                delay(5_000L)
                if (job.isActive) {
                    AppLog.w(TAG, "即时回放收尾超时，强制取消任务：$key")
                    job.cancel()
                }
            }
        } else {
            job.cancel()
        }
    }

    fun stopAll() {
        val keys = synchronized(lock) { jobs.keys.toList() }
        keys.forEach(::stop)
    }

    suspend fun stopAllAndJoin(timeoutMillis: Long = 5_000L) {
        val activeJobs = synchronized(lock) { jobs.values.toList() }
        if (activeJobs.isEmpty()) return
        stopAll()
        withTimeoutOrNull(timeoutMillis.coerceAtLeast(0L)) { activeJobs.joinAll() }
    }

    fun beginShutdown() {
        shuttingDown = true
    }

    internal fun resetShutdownForTest() {
        shuttingDown = false
    }

    private suspend fun runSession(
        key: String,
        platform: PlatformId,
        roomInput: String,
        streamerId: String?,
        displayName: String?,
        automatic: Boolean,
        quality: Int,
        perRoomReplayDurationSeconds: Int,
        perRoomRecordDanmaku: Int,
        overrides: RoomOverrides,
        maxBufferBytes: Long,
    ) {
        var bufferDir: File? = null
        var buffer: ReplayChunkBuffer? = null
        var danmakuBuffer: ReplayDanmakuBuffer? = null
        var handle: Handle? = null
        var danmakuJob: Job? = null
        var statsJob: Job? = null
        var cleanEnd = false
        var finalOutTs = 0L
        val lastInfo = AtomicReference<StreamInfo?>(null)
        try {
            val live = Platforms.get(platform)
            val roomId = live.normalizeRoomId(roomInput)
                ?: throw IllegalArgumentException("认不出这个房间号：$roomInput")
            mutate(key) { it.copy(roomId = roomId, message = "正在检查开播状态…") }

            val directoryKey = RoomDirectory.keyOf(platform, roomId)
            when (val status = live.checkLive(roomId)) {
                is LiveState.Living -> Unit
                LiveState.Offline -> {
                    mutate(key) { it.copy(message = "房间 $roomId 当前未开播") }
                    return
                }
                is LiveState.Unavailable -> throw IllegalStateException(status.reason)
                is LiveState.RateLimited -> throw IllegalStateException(
                    "被平台限流了，${status.retryAfterMillis / 60_000} 分钟后再试",
                )
                is LiveState.Failure -> throw IllegalStateException(status.reason, status.cause)
            }

            val anchorName = displayName?.takeIf { it.isNotBlank() && it != roomId && it != roomInput }
                ?: RoomDirectory.anchorOf(directoryKey)?.takeIf { it.isNotBlank() }
                ?: runCatching { live.roomInfo(roomId)?.anchorName }.getOrNull()?.takeIf { it.isNotBlank() }
            if (anchorName != null) {
                RoomDirectory.remember(directoryKey, RoomInfo(anchorName = anchorName))
            }
            val title = RoomDirectory.titleOf(directoryKey)
            val targetSeconds = effectiveReplayDurationSeconds(perRoomReplayDurationSeconds, replayDurationSecondsProvider())
            mutate(key) {
                it.copy(
                    message = "正在创建回放缓冲…",
                    anchorName = anchorName ?: it.anchorName,
                    title = title ?: it.title,
                    targetWindowSeconds = targetSeconds,
                )
            }

            val dir = ReplayStorage.newBufferDir(key)
            bufferDir = dir
            val chunkBuffer = ReplayChunkBuffer(
                bufferDir = dir,
                windowMillis = targetSeconds * 1_000L,
                maxBufferBytes = maxBufferBytes,
            )
            buffer = chunkBuffer
            val enableDanmaku = effectiveRecordDanmaku(perRoomRecordDanmaku, recordDanmakuProvider())
            val replayDanmaku = if (enableDanmaku) {
                ReplayDanmakuBuffer(targetSeconds * 1_000L, sessionPlatform = platform)
            } else null
            danmakuBuffer = replayDanmaku
            val surgeDetector = if (enableDanmaku) {
                ReplayDanmakuSurgeDetector(
                    sessionPlatform = platform,
                    enabled = runCatching(replayAutoSaveOnDanmakuSurgeProvider).getOrDefault(true),
                    sensitivity = runCatching(replaySurgeSensitivityProvider).getOrDefault(ReplaySurgeSensitivity.DEFAULT),
                    cooldownSeconds = runCatching(replaySurgeCooldownSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS),
                )
            } else null

            val lastTagAtMillis = AtomicLong(0L)
            val replayTagSink = object : FlvTagSink {
                override fun onTag(tag: FlvTag, outTs: Long, wallClockMillis: Long): Long {
                    lastTagAtMillis.set(wallClockMillis)
                    return chunkBuffer.onTag(tag, outTs, wallClockMillis)
                }

                override fun onStreamReset(reason: String) = chunkBuffer.onStreamReset(reason)

                override fun close(finalOutTs: Long) = chunkBuffer.close(finalOutTs)
            }
            val recorder = FlvRecorder(
                sessionDir = dir,
                resolve = {
                    live.resolveStream(roomId, quality.takeIf { it != QUALITY_AUTO })
                        .also(lastInfo::set)
                },
                ffmpegBinProvider = { ffmpegPathProvider() },
                tagSink = replayTagSink,
            )
            val replayHandle = Handle(key, dir, chunkBuffer, replayDanmaku, surgeDetector, recorder, directoryKey)
            handle = replayHandle
            synchronized(lock) {
                // 配置可能在 PREPARING 阶段变更；发布句柄前再用最新窗口/容量/激增检测策略对齐一次。
                val latestWindowSeconds = session(key)?.targetWindowSeconds ?: targetSeconds
                val latestMaxBytes = runCatching { replayMaxBufferBytesProvider().coerceAtLeast(0L) }
                    .getOrDefault(maxBufferBytes)
                chunkBuffer.updateLimits(latestWindowSeconds * 1_000L, latestMaxBytes)
                replayDanmaku?.updateWindow(latestWindowSeconds * 1_000L)
                surgeDetector?.updateConfig(
                    enabled = runCatching(replayAutoSaveOnDanmakuSurgeProvider).getOrDefault(true),
                    sensitivity = runCatching(replaySurgeSensitivityProvider).getOrDefault(ReplaySurgeSensitivity.DEFAULT),
                    cooldownSeconds = runCatching(replaySurgeCooldownSecondsProvider)
                        .getOrDefault(MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS),
                )
                handles[key] = replayHandle
            }

            statsJob = scope.launch {
                while (isActive) {
                    val stats = recorder.stats.value
                    val stream = lastInfo.get()
                    stream?.let { info ->
                        val infoTitle = info.roomTitle?.takeIf { it.isNotBlank() }
                        val infoAnchor = info.anchorName?.takeIf { it.isNotBlank() }
                        if (infoTitle != null || infoAnchor != null) {
                            RoomDirectory.remember(directoryKey, RoomInfo(title = infoTitle, anchorName = infoAnchor))
                        }
                    }
                    val snapshotStats = chunkBuffer.snapshotStats()
                    mutate(key) {
                        it.copy(
                            bufferedMillis = snapshotStats.bufferedMillis,
                            bufferBytes = snapshotStats.bufferBytes,
                            kbps = stats.kbps,
                            danmakuBufferedCount = replayDanmaku?.bufferedCount() ?: 0,
                            title = stream?.roomTitle?.takeIf { value -> value.isNotBlank() } ?: it.title,
                            anchorName = stream?.anchorName?.takeIf { value -> value.isNotBlank() } ?: it.anchorName,
                            qualityLabel = stream?.qualityLabel ?: it.qualityLabel,
                        )
                    }
                    delay(STATS_REFRESH_MILLIS)
                }
            }

            if (replayDanmaku != null) {
                danmakuJob = scope.launch {
                    collectReplayDanmaku(
                        sessionKey = key,
                        recorder = recorder,
                        lastTagAtMillis = lastTagAtMillis,
                        roomId = roomId,
                        platform = platform,
                        target = replayDanmaku,
                        surgeDetector = surgeDetector,
                        buffer = chunkBuffer,
                        overrides = overrides,
                    )
                }
            } else {
                AppLog.i(TAG, "$key 关闭了弹幕采集，仅缓冲媒体")
            }

            mutate(key) { it.copy(phase = ReplayPhase.BUFFERING, message = null) }
            recorder.run()
            finalOutTs = recorder.stats.value.outputDurationMillis
            cleanEnd = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLog.e(TAG, "即时回放缓冲失败：${error.message}", error)
            mutate(key) { it.copy(message = error.message ?: error.javaClass.simpleName) }
        } finally {
            withContext(NonCancellable) {
                statsJob?.cancelAndJoin()
                danmakuJob?.cancel()
                danmakuJob?.let { withTimeoutOrNull(DANMAKU_JOIN_TIMEOUT_MILLIS) { it.join() } }
                finalOutTs = maxOf(finalOutTs, handle?.recorder?.stats?.value?.outputDurationMillis ?: 0L)
                buffer?.close(finalOutTs)
                _sessions.update { current ->
                    current.map { session ->
                        if (session.key == key) session.copy(phase = ReplayPhase.STOPPING, message = session.message ?: "回放缓冲已结束")
                        else session
                    }
                }
                val cleanup = synchronized(lock) {
                    handle?.let {
                        it.finalOutTs = finalOutTs
                        it.stopped = true
                        takeCleanupLocked(it)
                    }
                }
                if (cleanup != null) {
                    cleanupHandle(cleanup)
                } else if (handle == null) {
                    bufferDir?.let(ReplayStorage::deleteQuietly)
                }
                if (handle == null && cleanEnd) AppLog.i(TAG, "即时回放缓冲结束：$key")
            }
        }
    }

    private suspend fun collectReplayDanmaku(
        sessionKey: String,
        recorder: FlvRecorder,
        lastTagAtMillis: AtomicLong,
        roomId: String,
        platform: PlatformId,
        target: ReplayDanmakuBuffer,
        surgeDetector: ReplayDanmakuSurgeDetector?,
        buffer: ReplayChunkBuffer,
        overrides: RoomOverrides,
    ) {
        recorder.stats.first { it.firstTagAtMillis > 0L }
        val position: () -> Long = { recorder.stats.value.outputDurationMillis }
        val client = DanmakuClients.create(platform, position) ?: run {
            AppLog.i(TAG, "${platform.displayName} 的弹幕还没实现，本场回放只缓存媒体")
            return
        }
        surgeDetector?.markCollectorStarted(position())
        val streamStallTracker = ReplayStreamStallTracker()
        fun observeStreamActivity(): Boolean {
            val active = isReplayStreamActive(
                running = recorder.stats.value.running,
                lastTagAtMillis = lastTagAtMillis.get(),
                nowMillis = System.currentTimeMillis(),
            )
            return streamStallTracker.observe(active) {
                surgeDetector?.markCollectorStarted(position())
            }
        }
        val allowGift = effectiveSwitch(overrides.recordDanmakuGift, runCatching(recordDanmakuGiftProvider).getOrDefault(false))
        val allowSuperChat = effectiveSwitch(
            overrides.recordDanmakuSuperChat,
            runCatching(recordDanmakuSuperChatProvider).getOrDefault(true),
        )
        val minPrice = runCatching(minGiftPriceRmbProvider).getOrDefault(1).coerceAtLeast(0)
        val streamMonitor = scope.launch {
            while (isActive) {
                observeStreamActivity()
                delay(STATS_REFRESH_MILLIS)
            }
        }
        try {
            client.run(roomId) { item: DanmakuItem ->
                val videoStreamActive = observeStreamActivity()
                if (item.kind == DanmakuKind.GIFT) {
                    if (!allowGift) return@run
                    // 零门槛包含免费银瓜子；其他平台未知价保留，已知价按金瓜子精度比较。
                    if (minPrice > 0 && item.price != DanmakuItem.PRICE_UNKNOWN &&
                        item.effectivePriceCoin() < minPrice.toLong() * 1000L
                    ) return@run
                }
                if (item.kind == DanmakuKind.SUPER_CHAT && !allowSuperChat) return@run
                target.append(item)

                if (surgeDetector != null && videoStreamActive) {
                    val sessionState = session(sessionKey)
                    val bufferStats = buffer.snapshotStats()
                    val isBuffering = sessionState?.phase == ReplayPhase.BUFFERING && bufferStats.hasContent
                    val targetWindowMillis = (sessionState?.targetWindowSeconds ?: MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS) * 1_000L
                    val decision = surgeDetector.onDanmaku(
                        item = item,
                        bufferedMillis = bufferStats.bufferedMillis,
                        isBuffering = isBuffering,
                        savingCount = sessionState?.savingCount ?: 0,
                        targetWindowMillis = targetWindowMillis,
                    )
                    if (decision is ReplayDanmakuSurgeDetector.Decision.Triggered) {
                        AppLog.i(TAG, "$sessionKey 检测到弹幕激增（${decision.summary}），自动触发保存即时回放")
                        saveReplay(
                            key = sessionKey,
                            viaHotkey = false,
                            autoTriggered = true,
                            triggerReason = decision.summary,
                        )
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLog.w(TAG, "回放弹幕采集结束：${error.message}", error)
        } finally {
            withContext(NonCancellable) { streamMonitor.cancelAndJoin() }
        }
    }

    private fun takeCleanupLocked(handle: Handle): Handle? {
        if (!handle.stopped) return null
        if (handle.inFlightExports.get() > 0) {
            if (handles[handle.key] === handle) handles.remove(handle.key)
            if (handle !in drainingHandles) drainingHandles += handle
            return null
        }
        if (!handle.cleanupStarted.compareAndSet(false, true)) return null
        if (handles[handle.key] === handle) handles.remove(handle.key)
        drainingHandles.remove(handle)
        return handle
    }

    private fun cleanupHandle(handle: Handle) {
        handle.danmakuBuffer?.clear()
        ReplayStorage.deleteQuietly(handle.bufferDir)
    }

    private fun removeSessionIfFinished(key: String) {
        val remove = synchronized(lock) {
            handles[key] == null && jobs[key] == null
        }
        if (remove) _sessions.update { current -> current.filterNot { it.key == key } }
    }

    private fun emitFailure(
        key: String?,
        label: String?,
        reason: String,
        viaHotkey: Boolean,
        autoTriggered: Boolean = false,
    ) {
        _saveEvents.tryEmit(ReplaySaveEvent.Failed(key, label, reason, viaHotkey, autoTriggered))
    }

    private fun mutate(key: String, transform: (ReplaySession) -> ReplaySession) {
        _sessions.update { current ->
            val index = current.indexOfFirst { it.key == key }
            if (index < 0) current
            else current.toMutableList().apply { this[index] = transform(this[index]) }
        }
    }
}

/** 可直接单测的热键选路规则。 */
internal fun selectHotkeyTarget(
    sessions: List<ReplaySession>,
    pinnedKey: String?,
    selectedKey: String?,
): ReplaySession? {
    val buffering = sessions.filter { it.phase == ReplayPhase.BUFFERING }
    if (buffering.size == 1) return buffering.single()
    if (buffering.isEmpty()) return null
    return buffering.firstOrNull { it.key == pinnedKey }
        ?: buffering.firstOrNull { it.key == selectedKey }
        ?: buffering.maxByOrNull { it.startedAtMillis }
}
