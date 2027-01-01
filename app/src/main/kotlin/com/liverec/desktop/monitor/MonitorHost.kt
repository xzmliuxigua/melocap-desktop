package com.liverec.desktop.monitor

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.SleepGuard
import com.liverec.desktop.core.shouldPreventSleep
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.PerRoomSurgePolicy
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.data.ReplayHotkeyAction
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.SkippedLiveSession
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.replay.ReplayStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Path

internal fun monitoringDemand(
    config: StateFlow<MonitorConfig>,
    streamers: StateFlow<List<Streamer>>,
    startupPaused: StateFlow<Boolean>,
): Flow<Boolean> = combine(
    config.map { it.monitoringEnabled }.distinctUntilChanged(),
    streamers.map { list -> list.any { it.enabled } }.distinctUntilChanged(),
    startupPaused,
) { enabled, hasRooms, paused -> enabled && hasRooms && !paused }.distinctUntilChanged()

/**
 * 桌面端监控宿主：把 [MonitorEngine] 的调度和 [RecordingController] 接在一起，
 * 让界面、系统托盘和后台任务能观察并控制全局监控状态。
 */
object MonitorHost {

    private data class ReplayPolicySnapshot(
        val durationSeconds: Int,
        val bufferStorageMode: ReplayBufferStorageMode,
        val perRoomDurationByKey: Map<String, Int>,
        val perRoomSurgeByKey: Map<String, PerRoomSurgePolicy>,
        val autoSaveOnSurge: Boolean,
        val surgeSensitivity: ReplaySurgeSensitivity,
        val surgeCooldownSeconds: Int,
        val surgeCustomEnabled: Boolean,
        val surgeWindowSeconds: Int,
        val surgeMinBurstCount: Int,
        val surgeMinMultiplier: Double,
        val surgePreSeconds: Int,
        val surgePostSeconds: Int,
        val surgeSmartExtend: Boolean,
        val surgeMaxPostSeconds: Int,
        val surgeSmartScoring: Boolean,
        val surgeBitrateLagCompensation: Boolean,
        val surgeQuietTailSeconds: Int,
        val surgeAutoBookmarks: Boolean,
        val manualIncrementalSave: Boolean,
        val hotkeyAction: ReplayHotkeyAction,
        val manualForwardPreSeconds: Int,
        val manualForwardPostSeconds: Int,
        val manualIncrementalOverlapSeconds: Int,
        val surgeBitrateLagMaxSeconds: Int,
    )

    private data class RecordingSegmentPolicySnapshot(
        val globalSegmentMinutes: Int,
        val perRoomByKey: Map<String, Int>,
        val perRoomById: Map<String, Int>,
    )

    private const val TAG = "MonitorHost"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val initLock = Any()
    private val lifecycleLock = Any()
    private val cleanupMutex = Mutex()
    private val replayCleanupQueueLock = Any()
    private val pendingReplayExcludePaths = mutableMapOf<Path, Any>()
    private val defaultDirectoryStore = RoomDirectoryStore()

    @Volatile
    private var directoryStoreOverrideForTest: RoomDirectoryStore? = null

    @Volatile
    private var skipNetworkSideEffectsForTest: Boolean = false

    private val directoryStore: RoomDirectoryStore
        get() = directoryStoreOverrideForTest ?: defaultDirectoryStore

    @Volatile
    private var _store: MonitorStore? = null
    val store: MonitorStore
        get() = _store ?: error("MonitorHost.init() 还没调用")

    fun currentConfigOrNull(): MonitorConfig? = _store?.config?.value

    val streamers: StateFlow<List<Streamer>> get() = store.streamers
    val config: StateFlow<MonitorConfig> get() = store.config

    private val _statuses = MutableStateFlow<Map<String, RoomStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, RoomStatus>> = _statuses.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _wanted = MutableStateFlow(false)
    val wanted: StateFlow<Boolean> = _wanted.asStateFlow()
    private val startupPaused = MutableStateFlow(false)

    private val shutdownRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private val initEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    private val initJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()
    private var replayStartupCleanupJob: Job? = null
    private var wantedCollectorJob: Job? = null
    private var runnerJob: Job? = null
    private var mirrorJob: Job? = null
    private var currentEngine: MonitorEngine? = null

    /** 派发开播录制或即时回放缓冲时的回调，供系统托盘通知使用。 */
    var onLiveDetected: ((Streamer) -> Unit)? = null

    /**
     * 「只监控、不自动录」的房间开播回调。
     *
     * 与 [onLiveDetected] 分开：只监控的房间不会自动开启录制或回放缓冲。
     * 去重与撤销由 [liveAlerts] 记账。
     */
    var onWatchOnlyLive: ((Streamer) -> Unit)? = null

    /**
     * 这些房间已经不该再挂着开播通知了（下播 / 开录 / 改设置 / 删除）。
     *
     * 调用方应据此清掉「用户已点 ×」的场次记账，否则下一场直播不会再提醒。
     */
    var onAlertsSettled: ((List<String>) -> Unit)? = null

    /** 上一帧开播提醒的记账，见 [liveAlerts]。只活在内存里。 */
    private var liveAlertState = LiveAlerts.NONE

    fun init(startPaused: Boolean = false, skipLegacyMigration: Boolean = false) {
        initInternal(
            storeFactory = { MonitorStore() },
            startPaused = startPaused,
            skipLegacyMigration = skipLegacyMigration,
            skipBackgroundDiskTasks = false,
            testDirectoryStore = null,
            skipNetworkSideEffects = false,
        )
    }

    internal fun initWithStoreForTest(
        store: MonitorStore,
        directoryStoreFile: File? = null,
        startPaused: Boolean = false,
        skipLegacyMigration: Boolean = true,
    ) {
        synchronized(initLock) {
            resetForTestLocked()
            initInternalLocked(
                storeFactory = { store },
                startPaused = startPaused,
                skipLegacyMigration = skipLegacyMigration,
                skipBackgroundDiskTasks = true,
                testDirectoryStore = directoryStoreFile?.let(::RoomDirectoryStore),
                skipNetworkSideEffects = true,
            )
        }
    }

    internal fun resetForTest() {
        synchronized(initLock) {
            resetForTestLocked()
        }
    }

    private fun resetForTestLocked() {
        initEpoch.incrementAndGet()
        shutdown()
        val jobs = initJobs.toList()
        initJobs.clear()
        jobs.forEach { it.cancel() }
        replayStartupCleanupJob?.cancel()
        replayStartupCleanupJob = null
        wantedCollectorJob?.cancel()
        wantedCollectorJob = null
        _store = null
        directoryStoreOverrideForTest = null
        skipNetworkSideEffectsForTest = false
        com.liverec.desktop.recorder.RecordingStorage.onRoomDirMigrated = null
        com.liverec.desktop.core.BundledToolPaths.ffmpegPathOverride = null
        _statuses.value = emptyMap()
        _running.value = false
        _wanted.value = false
        startupPaused.value = false
        shutdownRequested.set(false)
        liveAlertState = LiveAlerts.NONE
        onLiveDetected = null
        onWatchOnlyLive = null
        onAlertsSettled = null
    }

    private fun initInternal(
        storeFactory: () -> MonitorStore,
        startPaused: Boolean,
        skipLegacyMigration: Boolean,
        skipBackgroundDiskTasks: Boolean,
        testDirectoryStore: RoomDirectoryStore?,
        skipNetworkSideEffects: Boolean,
    ) {
        if (_store != null) return
        synchronized(initLock) {
            initInternalLocked(
                storeFactory = storeFactory,
                startPaused = startPaused,
                skipLegacyMigration = skipLegacyMigration,
                skipBackgroundDiskTasks = skipBackgroundDiskTasks,
                testDirectoryStore = testDirectoryStore,
                skipNetworkSideEffects = skipNetworkSideEffects,
            )
        }
    }

    private fun initInternalLocked(
        storeFactory: () -> MonitorStore,
        startPaused: Boolean,
        skipLegacyMigration: Boolean,
        skipBackgroundDiskTasks: Boolean,
        testDirectoryStore: RoomDirectoryStore?,
        skipNetworkSideEffects: Boolean,
    ) {
        if (_store != null) return
        val epoch = initEpoch.incrementAndGet()
        startupPaused.value = startPaused
        directoryStoreOverrideForTest = testDirectoryStore
        skipNetworkSideEffectsForTest = skipNetworkSideEffects
        val storeInstance = storeFactory().also { _store = it }
        if (initEpoch.get() != epoch) return
        com.liverec.desktop.core.SleepGuard.registerBackend(com.liverec.desktop.core.Win32SleepGuardBackend)
        com.liverec.desktop.core.BundledToolPaths.ffmpegPathOverride = { FFmpegEngine.resolveFfmpegPath(it) }
        com.liverec.desktop.recorder.RecordingStorage.onRoomDirMigrated = { rootDir, folderRenames, sessionRenames ->
            val store = com.liverec.desktop.editing.EditingStorage.projects(rootDir)
            for (entry in store.list()) {
                var changed = false
                val updatedSegments = entry.project.segments.map { segment ->
                    if (segment is com.liverec.desktop.editing.ClipSegment.Video &&
                        segment.source.kind == com.liverec.desktop.editing.ClipSourceKind.SESSION
                    ) {
                        val ref = segment.source.ref
                        val newRef = com.liverec.desktop.recorder.RecordingStorage.remapSessionRef(
                            ref, folderRenames, sessionRenames,
                        )
                        if (newRef != ref) {
                            changed = true
                            segment.copy(source = com.liverec.desktop.editing.ClipSource.session(newRef))
                        } else {
                            segment
                        }
                    } else {
                        segment
                    }
                }
                if (changed) {
                    store.write(entry.id, entry.project.copy(segments = updatedSegments))
                    AppLog.i(TAG, "已随目录迁移同步更新剪辑草稿引用：${entry.project.name} (${entry.id})")
                }
            }
        }
        val activeRecordingPaths = RecordingController::activeSessionPaths
        RecordingCleaner.registerActivePathsProvider {
            activeRecordingPaths() + synchronized(replayCleanupQueueLock) {
                pendingReplayExcludePaths.keys.map { it.toString() }
            }
        }
        RecordingCleaner.registerSubtitleActivePathsProvider {
            com.liverec.desktop.translate.SubtitleService.activePaths()
        }
        RecordingCleaner.registerEditingDraftScanner { rootDir ->
            val protectedPaths = LinkedHashSet<java.nio.file.Path>()
            var uncertain = false
            runCatching {
                val projectsRoot = com.liverec.desktop.editing.EditingStorage.projectsRoot(rootDir)
                if (java.nio.file.Files.notExists(projectsRoot.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    return@runCatching
                }
                val dirs = projectsRoot.listFiles() ?: error("无法列出剪辑草稿目录：${projectsRoot.absolutePath}")
                val store = com.liverec.desktop.editing.EditingStorage.projects(rootDir)
                for (dir in dirs) {
                    if (java.nio.file.Files.isRegularFile(dir.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue
                    val projectFile = File(dir, com.liverec.desktop.editing.ClipProjectStore.FILE_NAME)
                    if (java.nio.file.Files.notExists(projectFile.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue
                    val project = store.read(dir.name)
                    if (project == null) {
                        uncertain = true
                        AppLog.w(TAG, "无法读取剪辑草稿：${projectFile.absolutePath}")
                        continue
                    }
                    for (segment in project.segments) {
                        if (segment.source.kind == com.liverec.desktop.editing.ClipSourceKind.SESSION) {
                            val resolved = com.liverec.desktop.recorder.RecordingStorage.resolveRelative(rootDir, segment.source.ref)
                            if (resolved != null) {
                                val canon = runCatching { resolved.canonicalPath }.getOrElse { resolved.absolutePath }
                                protectedPaths.add(File(canon).toPath().normalize())
                            }
                        }
                    }
                }
            }.onFailure { e ->
                uncertain = true
                AppLog.w(TAG, "扫描剪辑草稿引用路径失败：${e.message}", e)
            }
            RecordingCleaner.DraftScanResult(protectedPaths, uncertain)
        }
        if (!skipBackgroundDiskTasks) {
            initJobs += scope.launch(Dispatchers.IO) {
                AvatarCache.preloadFromDisk(storeInstance.streamers.value.map { it.sessionKey })
            }
        }
        ConversionController.ensureRegistered()
        com.liverec.desktop.upload.BilibiliUploadController.ensureRegistered()

        val ffmpegPath = { FFmpegEngine.resolveFfmpegPath(storeInstance.config.value.ffmpegPath) }
        // 配置 RecordingController 的分段与弹幕全局偏好
        RecordingController.configure(
            segmentMinutes = { storeInstance.config.value.segmentMinutes },
            recordDanmaku = { storeInstance.config.value.recordDanmaku },
            onLostContent = { lost ->
                AppLog.w(TAG, "检测到录制内容严重丢失：${lost / 1000}s，可能网络发生长时间中断")
            },
            recordDanmakuGift = { storeInstance.config.value.recordDanmakuGift },
            minGiftPriceRmb = { storeInstance.config.value.minGiftPriceRmb },
            recordDanmakuSuperChat = { storeInstance.config.value.recordDanmakuSuperChat },
            filterDuplicateDanmaku = { storeInstance.config.value.filterDuplicateDanmaku },
            ffmpegPath = ffmpegPath,
            latestPerRoomSegmentMinutes = { streamerId, key ->
                val list = storeInstance.streamers.value
                (streamerId?.let { id -> list.firstOrNull { it.id == id } }
                    ?: list.firstOrNull { it.sessionKey == key })?.segmentMinutes
            },
        )
        ReplayController.configure(
            replayDurationSeconds = { storeInstance.config.value.replayDurationSeconds },
            replayMaxBufferBytes = { 0L },
            replayBufferStorageMode = { storeInstance.config.value.replayBufferStorageMode },
            recordDanmaku = { storeInstance.config.value.recordDanmaku },
            recordDanmakuGift = { storeInstance.config.value.recordDanmakuGift },
            minGiftPriceRmb = { storeInstance.config.value.minGiftPriceRmb },
            recordDanmakuSuperChat = { storeInstance.config.value.recordDanmakuSuperChat },
            filterDuplicateDanmaku = { storeInstance.config.value.filterDuplicateDanmaku },
            ffmpegPath = ffmpegPath,
            replayAutoSaveOnDanmakuSurge = { storeInstance.config.value.replayAutoSaveOnDanmakuSurge },
            replaySurgeSensitivity = { storeInstance.config.value.replaySurgeSensitivity },
            replaySurgeCooldownSeconds = { storeInstance.config.value.replaySurgeCooldownSeconds },
            replaySurgeCustomEnabled = { true },
            replaySurgeWindowSeconds = { storeInstance.config.value.replaySurgeWindowSeconds },
            replaySurgeMinBurstCount = { storeInstance.config.value.replaySurgeMinBurstCount },
            replaySurgeMinMultiplier = { storeInstance.config.value.replaySurgeMinMultiplier },
            replaySurgePreSeconds = { storeInstance.config.value.replaySurgePreSeconds },
            replaySurgePostSeconds = { storeInstance.config.value.replaySurgePostSeconds },
            replaySurgeSmartExtend = { storeInstance.config.value.replaySurgeSmartExtend },
            replaySurgeMaxPostSeconds = { storeInstance.config.value.replaySurgeMaxPostSeconds },
            replaySurgeSmartScoring = { storeInstance.config.value.replaySurgeSmartScoring },
            replaySurgeBitrateLagCompensation = { storeInstance.config.value.replaySurgeBitrateLagCompensation },
            replaySurgeQuietTailSeconds = { storeInstance.config.value.replaySurgeQuietTailSeconds },
            replaySurgeAutoBookmarks = { storeInstance.config.value.replaySurgeAutoBookmarks },
            replayManualIncrementalSave = { storeInstance.config.value.replayManualIncrementalSave },
            replayHotkeyAction = { storeInstance.config.value.replayHotkeyAction },
            replayManualForwardPreSeconds = { MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW },
            replayManualForwardPostSeconds = { storeInstance.config.value.replayManualForwardPostSeconds },
            replayManualIncrementalOverlapSeconds = { storeInstance.config.value.replayManualIncrementalOverlapSeconds },
            replaySurgeBitrateLagMaxSeconds = { storeInstance.config.value.replaySurgeBitrateLagMaxSeconds },
            perRoomSurgePolicyByKey = { storeInstance.streamers.value.associate { it.sessionKey to it.replaySurgePolicy() } },
            onReplayExported = { dir -> scheduleReplayCleanupAfterExport(dir) },
        )

        replayStartupCleanupJob = if (skipBackgroundDiskTasks) {
            null
        } else {
            scope.launch(Dispatchers.IO) {
                runCatching { ReplayStorage.cleanupStaleBuffers(activeDirs = ReplayController.activeBufferDirs()) }
                    .onSuccess { if (it > 0) AppLog.i(TAG, "已清理 $it 个残留的即时回放临时目录") }
                    .onFailure { AppLog.w(TAG, "清理残留即时回放目录失败：${it.message}", it) }
            }.also { initJobs += it }
        }

        // 覆盖项按会话键索引；房间资料或其他设置的变化不必重新裁剪缓冲区。
        initJobs += scope.launch(Dispatchers.IO) {
            combine(storeInstance.config, storeInstance.streamers) { cfg, streamers ->
                ReplayPolicySnapshot(
                    durationSeconds = cfg.replayDurationSeconds,
                    bufferStorageMode = cfg.replayBufferStorageMode,
                    perRoomDurationByKey = streamers.associate { it.sessionKey to it.replayDurationSeconds },
                    perRoomSurgeByKey = streamers.associate { it.sessionKey to it.replaySurgePolicy() },
                    autoSaveOnSurge = cfg.replayAutoSaveOnDanmakuSurge,
                    surgeSensitivity = cfg.replaySurgeSensitivity,
                    surgeCooldownSeconds = cfg.replaySurgeCooldownSeconds,
                    surgeCustomEnabled = true,
                    surgeWindowSeconds = cfg.replaySurgeWindowSeconds,
                    surgeMinBurstCount = cfg.replaySurgeMinBurstCount,
                    surgeMinMultiplier = cfg.replaySurgeMinMultiplier,
                    surgePreSeconds = cfg.replaySurgePreSeconds,
                    surgePostSeconds = cfg.replaySurgePostSeconds,
                    surgeSmartExtend = cfg.replaySurgeSmartExtend,
                    surgeMaxPostSeconds = cfg.replaySurgeMaxPostSeconds,
                    surgeSmartScoring = cfg.replaySurgeSmartScoring,
                    surgeBitrateLagCompensation = cfg.replaySurgeBitrateLagCompensation,
                    surgeQuietTailSeconds = cfg.replaySurgeQuietTailSeconds,
                    surgeAutoBookmarks = cfg.replaySurgeAutoBookmarks,
                    manualIncrementalSave = cfg.replayManualIncrementalSave,
                    hotkeyAction = cfg.replayHotkeyAction,
                    manualForwardPreSeconds = MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW,
                    manualForwardPostSeconds = cfg.replayManualForwardPostSeconds,
                    manualIncrementalOverlapSeconds = cfg.replayManualIncrementalOverlapSeconds,
                    surgeBitrateLagMaxSeconds = cfg.replaySurgeBitrateLagMaxSeconds,
                )
            }.distinctUntilChanged().collect { policy ->
                ReplayController.applyConfigUpdate(
                    globalDurationSeconds = policy.durationSeconds,
                    maxBufferBytes = 0L,
                    perRoomDurationByKey = policy.perRoomDurationByKey,
                    autoSaveOnDanmakuSurge = policy.autoSaveOnSurge,
                    surgeSensitivity = policy.surgeSensitivity,
                    surgeCooldownSeconds = policy.surgeCooldownSeconds,
                    surgeCustomEnabled = policy.surgeCustomEnabled,
                    surgeWindowSeconds = policy.surgeWindowSeconds,
                    surgeMinBurstCount = policy.surgeMinBurstCount,
                    surgeMinMultiplier = policy.surgeMinMultiplier,
                    surgePreSeconds = policy.surgePreSeconds,
                    surgePostSeconds = policy.surgePostSeconds,
                    surgeSmartExtend = policy.surgeSmartExtend,
                    surgeMaxPostSeconds = policy.surgeMaxPostSeconds,
                    surgeSmartScoring = policy.surgeSmartScoring,
                    surgeBitrateLagCompensation = policy.surgeBitrateLagCompensation,
                    surgeQuietTailSeconds = policy.surgeQuietTailSeconds,
                    surgeAutoBookmarks = policy.surgeAutoBookmarks,
                    manualIncrementalSave = policy.manualIncrementalSave,
                    hotkeyAction = policy.hotkeyAction,
                    manualForwardPreSeconds = policy.manualForwardPreSeconds,
                    manualForwardPostSeconds = policy.manualForwardPostSeconds,
                    manualIncrementalOverlapSeconds = policy.manualIncrementalOverlapSeconds,
                    surgeBitrateLagMaxSeconds = policy.surgeBitrateLagMaxSeconds,
                    storageMode = policy.bufferStorageMode,
                    perRoomSurgeByKey = policy.perRoomSurgeByKey,
                )
            }
        }

        // 实时推送分段时长变更到活跃录制，避免开录后再改全局或单主播分段时长不生效。
        initJobs += scope.launch(Dispatchers.IO) {
            combine(storeInstance.config, storeInstance.streamers) { cfg, streamers ->
                RecordingSegmentPolicySnapshot(
                    globalSegmentMinutes = cfg.segmentMinutes,
                    perRoomByKey = streamers.associate { it.sessionKey to it.segmentMinutes },
                    perRoomById = streamers.associate { it.id to it.segmentMinutes },
                )
            }.distinctUntilChanged().collect { policy ->
                RecordingController.applySegmentConfigUpdate(
                    globalSegmentMinutes = policy.globalSegmentMinutes,
                    perRoomSegmentMinutesByKey = policy.perRoomByKey,
                    perRoomSegmentMinutesById = policy.perRoomById,
                )
            }
        }

        // 注册自动清理的主播永久保留解析器
        RecordingCleaner.registerKeepForeverResolver { summary ->
            val platformKey = summary.meta?.platform?.key ?: summary.platformKey
            val roomId = summary.meta?.roomId ?: summary.roomId
            storeInstance.streamers.value.any { s ->
                s.platform.key == platformKey && s.roomId == roomId && s.keepForever
            }
        }

        // 迁移必须跑在下面那个扫描**启动之前**，而且要同步完成。
        // Windows 下只要目录里有一个文件句柄开着（`sessions()` 正在读
        // session.json），整个目录就改不了名 —— 这个竞态一度让 55 场录播没被迁移。
        // 放在 `scope.launch` 里也不行：两个协程在 IO 池里的执行顺序不可预测。
        if (skipLegacyMigration) {
            AppLog.i(TAG, "检测到活跃后台会话或查询异常，跳过本次启动旧目录迁移以避免文件竞争")
        } else {
            RecordingStorage.migrateLegacyRoomDirs()
        }

        // 恢复房间目录缓存并从现有录制目录回填资料（仅按需在展示时解码历史房头像，避免把数百个历史头像常驻内存）
        if (!skipBackgroundDiskTasks) {
            initJobs += scope.launch(Dispatchers.IO) {
                RoomDirectory.restore(directoryStore.load())
                RoomDirectory.seedFrom(RecordingStorage.sessions())
            }
        }

        // 录制或回放缓冲活跃时按配置阻止睡眠；仅派生关键开关与活跃相位状态并去重，避免高频重复调用系统 API。
        initJobs += scope.launch {
            combine(
                storeInstance.config.map { it.preventSleepWhileRecording }.distinctUntilChanged(),
                RecordingController.sessions.map(::hasActiveRecordingSession).distinctUntilChanged(),
                ReplayController.sessions.map(::hasActiveReplaySession).distinctUntilChanged(),
            ) { preventSleepEnabled, hasActiveRecording, hasActiveReplay ->
                val activeCount = (if (hasActiveRecording) 1 else 0) + (if (hasActiveReplay) 1 else 0)
                shouldPreventSleep(preventSleepEnabled, activeCount)
            }.distinctUntilChanged().collect { preventSleep ->
                SleepGuard.setPreventSleep(preventSleep)
            }
        }

        // 响应式维持 wanted 状态
        shutdownRequested.set(false)
        wantedCollectorJob?.cancel()
        wantedCollectorJob = scope.launch {
            monitoringDemand(storeInstance.config, storeInstance.streamers, startupPaused).collect { isWanted ->
                _wanted.value = isWanted
                if (shutdownRequested.get()) return@collect
                if (isWanted && !_running.value) {
                    startInternal()
                } else if (!isWanted && _running.value) {
                    stopInternal()
                }
            }
        }.also { initJobs += it }

        // 「只监控」房间的开播提醒记账。仅在状态相位、只监控列表或活跃会话键集合变化时重算，
        // 不随录制字节数/时长跳动高频分配集合。重复弹窗与漏报由 [liveAlerts] 负责。
        initJobs += scope.launch {
            val statusPhases = _statuses.distinctUntilChanged(::sameRoomStatusPhases)
            val watchOnlyStreamers = storeInstance.streamers
                .map { list -> list.filter { it.liveMode == LiveTriggerMode.WATCH_ONLY } }
                .distinctUntilChanged()
            val recordingKeys = RecordingController.sessions
                .distinctUntilChanged(::sameRecordingSessionKeys)
                .map { sessions ->
                    if (sessions.isEmpty()) emptySet() else sessions.mapTo(HashSet(sessions.size)) { it.key }
                }
                .distinctUntilChanged()
            val replayKeys = ReplayController.sessions
                .distinctUntilChanged(::sameReplaySessionKeys)
                .map { replaySessions ->
                    if (replaySessions.isEmpty()) emptySet() else replaySessions.mapTo(HashSet(replaySessions.size)) { it.key }
                }
                .distinctUntilChanged()
            combine(
                statusPhases,
                watchOnlyStreamers,
                recordingKeys,
                replayKeys,
            ) { statuses, streamers, recKeys, repKeys ->
                val activeKeys = when {
                    recKeys.isEmpty() -> repKeys
                    repKeys.isEmpty() -> recKeys
                    else -> HashSet<String>(recKeys.size + repKeys.size).apply {
                        addAll(recKeys)
                        addAll(repKeys)
                    }
                }
                Triple(statuses, streamers, activeKeys)
            }.distinctUntilChanged().collect { (statuses, streamers, recordingKeys) ->
                val result = liveAlerts(
                    notified = liveAlertState.notified,
                    streamers = streamers,
                    statuses = statuses,
                    recordingKeys = recordingKeys,
                )
                liveAlertState = result
                result.fresh.forEach { streamer ->
                    AppLog.i(TAG, "开播提醒（只监控）：${streamer.label}")
                    runCatching { onWatchOnlyLive?.invoke(streamer) }
                }
                if (result.settled.isNotEmpty()) {
                    runCatching { onAlertsSettled?.invoke(result.settled) }
                }
            }
        }
    }

    fun startIfWanted() {
        if (wanted.value) {
            startInternal()
        } else {
            AppLog.i(TAG, "监控总开关关闭或没有启用的房间，不启动监控")
        }
    }

    /** 用户主动点击开启监控：同步更新持久化配置，并拉起调度引擎 */
    fun start() {
        shutdownRequested.set(false)
        store.updateConfig { it.copy(monitoringEnabled = true) }
        startupPaused.value = false
        startInternal()
    }

    /** 用户主动点击暂停监控：同步更新持久化配置，并停止调度引擎 */
    fun stop() {
        store.updateConfig { it.copy(monitoringEnabled = false) }
        stopInternal()
    }

    /** 仅因应用退出而停止调度引擎，不改写用户持久化的 `monitoringEnabled` 偏好。 */
    fun shutdown() {
        shutdownRequested.set(true)
        wantedCollectorJob?.cancel()
        wantedCollectorJob = null
        stopInternal()
    }

    internal fun clearShutdownForTest() {
        shutdownRequested.set(false)
    }

    private fun startInternal() {
        synchronized(lifecycleLock) {
            if (shutdownRequested.get() || runnerJob != null) return
            val engine = MonitorEngine(
                store = store,
                driver = Driver,
                onDirectoryUpdated = {
                    if (skipNetworkSideEffectsForTest) return@MonitorEngine
                    scope.launch(Dispatchers.IO) {
                        directoryStore.save(RoomDirectory.entries.value)
                    }
                },
            )
            currentEngine = engine
            val mirror = scope.launch { engine.statuses.collect { _statuses.value = it } }
            mirrorJob = mirror
            val runner = scope.launch {
                // 上次异常退出的目录清理完，再允许自动调度创建新回放目录。
                replayStartupCleanupJob?.join()
                engine.run()
            }
            runnerJob = runner
            _running.value = true
            runner.invokeOnCompletion {
                mirror.cancel()
                synchronized(lifecycleLock) {
                    if (runnerJob === runner) {
                        runnerJob = null
                        mirrorJob = null
                        currentEngine = null
                        _running.value = false
                        _statuses.value = emptyMap()
                    }
                }
            }
            AppLog.i(TAG, "桌面端自动监控调度已启动")
        }
    }

    private fun stopInternal() {
        synchronized(lifecycleLock) {
            val runner = runnerJob ?: return
            runnerJob = null
            mirrorJob?.cancel()
            mirrorJob = null
            currentEngine = null
            _running.value = false
            _statuses.value = emptyMap()
            runner.cancel()
            AppLog.i(TAG, "桌面端自动监控调度已停止")
        }
    }

    /** 立即触发对某个主播的开播检测（无论调度引擎处于运行还是暂停态） */
    fun checkNow(streamerId: String) {
        val engine = currentEngine
        if (engine != null) {
            engine.checkNow(streamerId)
        } else {
            val streamer = store.find(streamerId) ?: return
            scope.launch {
                try {
                    val platform = Platforms.get(streamer.platform)
                    val state = platform.checkLive(streamer.roomId)
                    val status = when (state) {
                        is LiveState.Living -> {
                            val now = System.currentTimeMillis()
                            val skipped = store.skippedSession(streamerId)
                            if (skipped != null) {
                                if (streamer.liveMode == LiveTriggerMode.WATCH_ONLY ||
                                    MonitorEngine.isNewLiveSession(skipped, state.liveStartAtMillis, state.liveSessionId, now)
                                ) {
                                    store.clearSkippedLive(streamerId)
                                } else {
                                    val nextSkippedAt = if (now < skipped.skippedAtMillis) now else skipped.skippedAtMillis
                                    val nextStart = if (skipped.liveStartAtMillis <= 0L && state.liveStartAtMillis > 0L) {
                                        state.liveStartAtMillis
                                    } else {
                                        skipped.liveStartAtMillis
                                    }
                                    val nextSessionId = if (skipped.liveSessionId.isNullOrBlank() && !state.liveSessionId.isNullOrBlank()) {
                                        state.liveSessionId
                                    } else {
                                        skipped.liveSessionId
                                    }
                                    if (nextSkippedAt != skipped.skippedAtMillis ||
                                        nextStart != skipped.liveStartAtMillis ||
                                        nextSessionId != skipped.liveSessionId ||
                                        skipped.offlineSinceMillis > 0L
                                    ) {
                                        store.updateSkippedLive(streamerId) {
                                            it.copy(
                                                skippedAtMillis = nextSkippedAt,
                                                liveStartAtMillis = nextStart,
                                                liveSessionId = nextSessionId,
                                                offlineSinceMillis = 0L,
                                            )
                                        }
                                    }
                                    RoomStatus(
                                        streamerId = streamerId,
                                        phase = MonitorPhase.SKIPPED,
                                        note = MonitorEngine.NOTE_SKIPPED,
                                        lastCheckAtMillis = now,
                                        liveSessionId = state.liveSessionId ?: skipped.liveSessionId,
                                        liveStartAtMillis = if (state.liveStartAtMillis > 0L) state.liveStartAtMillis else skipped.liveStartAtMillis,
                                    ).also {
                                        _statuses.update { map -> map + (streamerId to it) }
                                        RoomDirectory.fetchMissing(listOf(streamer))
                                        return@launch
                                    }
                                }
                            }
                            RoomStatus(
                                streamerId = streamerId,
                                phase = if (streamer.liveMode == LiveTriggerMode.WATCH_ONLY) {
                                    MonitorPhase.WATCH_ONLY
                                } else {
                                    MonitorPhase.QUEUED
                                },
                                note = "正在直播中",
                                lastCheckAtMillis = now,
                                liveSessionId = state.liveSessionId,
                                liveStartAtMillis = state.liveStartAtMillis,
                            )
                        }
                        LiveState.Offline -> {
                            val now = System.currentTimeMillis()
                            val skipped = store.skippedSession(streamerId)
                            if (skipped != null) {
                                if (skipped.offlineSinceMillis <= 0L || now < skipped.offlineSinceMillis) {
                                    store.updateSkippedLive(streamerId) { it.copy(offlineSinceMillis = now) }
                                    _statuses.update { map ->
                                        map + (
                                            streamerId to RoomStatus(
                                                streamerId = streamerId,
                                                phase = MonitorPhase.SKIPPED,
                                                note = MonitorEngine.NOTE_SKIPPED,
                                                lastCheckAtMillis = now,
                                            )
                                        )
                                    }
                                    return@launch
                                } else if (now - skipped.offlineSinceMillis < MonitorEngine.OFFLINE_CONFIRM_MILLIS) {
                                    _statuses.update { map ->
                                        map + (
                                            streamerId to RoomStatus(
                                                streamerId = streamerId,
                                                phase = MonitorPhase.SKIPPED,
                                                note = MonitorEngine.NOTE_SKIPPED,
                                                lastCheckAtMillis = now,
                                            )
                                        )
                                    }
                                    return@launch
                                } else {
                                    store.clearSkippedLive(streamerId)
                                }
                            }
                            RoomStatus(
                                streamerId = streamerId,
                                phase = MonitorPhase.WAITING,
                                note = "未开播",
                                lastCheckAtMillis = now,
                            )
                        }
                        is LiveState.Unavailable -> RoomStatus(streamerId = streamerId, phase = MonitorPhase.DEAD, lastError = state.reason)
                        is LiveState.RateLimited -> RoomStatus(streamerId = streamerId, phase = MonitorPhase.BACKOFF, lastError = "平台限流")
                        is LiveState.Failure -> RoomStatus(streamerId = streamerId, phase = MonitorPhase.BACKOFF, lastError = state.reason)
                    }
                    _statuses.update { it + (streamerId to status) }
                    RoomDirectory.fetchMissing(listOf(streamer))
                } catch (e: Exception) {
                    AppLog.w(TAG, "检测主播 ${streamer.label} 异常: ${e.message}")
                }
            }
        }
    }

    fun addStreamer(streamer: Streamer) {
        store.upsert(streamer)
        if (!store.config.value.monitoringEnabled) {
            store.updateConfig { it.copy(monitoringEnabled = true) }
        }
        AppLog.i(TAG, "添加监控：${streamer.platform.displayName} ${streamer.label}")

        // 加完立刻发起一次房间资料补全并立即发起检测
        if (skipNetworkSideEffectsForTest) {
            currentEngine?.checkNow(streamer.id)
            return
        }
        initJobs += scope.launch {
            val fetched = RoomDirectory.fetchMissing(listOf(streamer))
            if (fetched > 0) {
                withContext(Dispatchers.IO) { directoryStore.save(RoomDirectory.entries.value) }
            }
            currentEngine?.checkNow(streamer.id)
        }
    }

    /** 先更新开播方式，再停止不匹配的会话，避免调度引擎重启刚停止的任务。 */
    fun setLiveMode(id: String, mode: LiveTriggerMode) {
        val streamer = store.find(id) ?: return
        store.setLiveMode(id, mode)
        if (mode != LiveTriggerMode.FULL_RECORD) RecordingController.stop(streamer.sessionKey)
        if (mode != LiveTriggerMode.INSTANT_REPLAY) ReplayController.stop(streamer.sessionKey)
        if (mode != LiveTriggerMode.WATCH_ONLY) checkNow(id)
        AppLog.i(TAG, "开播处理方式：${streamer.label} · ${mode.displayName}")
    }

    fun pauseAutoRecord(id: String) = setLiveMode(id, LiveTriggerMode.WATCH_ONLY)

    /** 跳过本场直播：干净收尾当前录制/回放并保留原本自动处理模式，下场开播或确认下播后自动恢复。 */
    fun skipCurrentLive(id: String): Boolean {
        val streamer = store.find(id) ?: return false
        if (streamer.liveMode == LiveTriggerMode.WATCH_ONLY) return false
        val currentStatus = _statuses.value[id]
        val now = System.currentTimeMillis()
        // 仅使用当前在线状态确认过的开播时间，避免把上一场残留的 lastLiveStartAtMillis 写进跳过记录导致误解除
        val liveStart = currentStatus?.liveStartAtMillis ?: 0L
        store.skipCurrentLive(
            id,
            SkippedLiveSession(
                skippedAtMillis = now,
                liveStartAtMillis = liveStart,
                liveSessionId = currentStatus?.liveSessionId,
                offlineSinceMillis = 0L,
            ),
        )
        val engine = currentEngine
        if (engine != null) {
            engine.markSkipped(id)
        } else {
            _statuses.update { current ->
                current + (
                    id to RoomStatus(
                        streamerId = id,
                        phase = MonitorPhase.SKIPPED,
                        lastCheckAtMillis = currentStatus?.lastCheckAtMillis ?: now,
                        note = MonitorEngine.NOTE_SKIPPED,
                        liveSessionId = currentStatus?.liveSessionId,
                        liveStartAtMillis = liveStart,
                    )
                )
            }
        }
        RecordingController.stop(streamer.sessionKey)
        val legacyKey = "${streamer.platform.name}:${streamer.roomId}"
        if (legacyKey != streamer.sessionKey) {
            RecordingController.stop(legacyKey)
        }
        ReplayController.stop(streamer.sessionKey)
        AppLog.i(TAG, "跳过本场直播：${streamer.label}（保留 ${streamer.liveMode.displayName}，下次开播自动恢复）")
        return true
    }

    /** 取消「跳过本场直播」；可选立即触发复查以恢复当前场次录制或回放。 */
    fun cancelSkipCurrentLive(id: String, triggerCheck: Boolean = true): Boolean {
        if (!store.isSkippedLive(id)) return false
        store.clearSkippedLive(id)
        val engine = currentEngine
        if (triggerCheck) {
            if (engine != null) {
                engine.clearSkippedAndCheckNow(id)
            } else {
                _statuses.update { it - id }
                checkNow(id)
            }
        } else if (engine == null) {
            _statuses.update { current ->
                val existing = current[id]
                if (existing?.phase == MonitorPhase.SKIPPED) {
                    current + (id to existing.copy(phase = MonitorPhase.WAITING, note = null))
                } else {
                    current
                }
            }
        }
        AppLog.i(TAG, "取消跳过本场：${store.find(id)?.label ?: id}")
        return true
    }

    /** 恢复自动录制，并立刻补一次开播检测，免得等下一个轮询周期。 */
    fun resumeAutoRecord(id: String) = setLiveMode(id, LiveTriggerMode.FULL_RECORD)

    /** 持久化拖拽后的主播卡片排序。 */
    fun reorderStreamers(orderedIds: List<String>) = store.reorderStreamers(orderedIds)

    fun removeStreamer(id: String) {
        val streamer = store.find(id)
        store.remove(id)
        streamer?.let {
            RecordingController.stop(it.sessionKey)
            ReplayController.stop(it.sessionKey)
        }
        AppLog.i(TAG, "移除监控：${streamer?.label ?: id}")
    }

    suspend fun flush() {
        withContext(NonCancellable + Dispatchers.IO) {
            _store?.flush()
            PlaybackHistoryStore.flush()
            directoryStore.save(RoomDirectory.entries.value)
        }
    }

    suspend fun shutdownAndFlush(timeoutMillis: Long = 2_000L) {
        shutdown()
        withTimeoutOrNull(timeoutMillis) { flush() }
    }

    fun flushInBackground() {
        scope.launch { flush() }
    }

    suspend fun runRecordingCleanupNow(): RecordingCleaner.Report = withContext(Dispatchers.IO) {
        cleanupMutex.withLock {
            val cfg = config.value
            RecordingCleaner.run(
                policy = cfg.cleanup,
                excludeInstantReplays = cfg.replayCleanup.effective,
            )
        }
    }

    suspend fun runReplayCleanupNow(): RecordingCleaner.Report = withContext(Dispatchers.IO) {
        cleanupMutex.withLock {
            val cfg = config.value
            RecordingCleaner.runReplayCleanup(policy = cfg.replayCleanup)
        }
    }

    private fun scheduleReplayCleanupAfterExport(exportedDir: File) {
        val cfg = currentConfigOrNull() ?: return
        if (!cfg.replayCleanup.effective) return
        val excludedPath = runCatching { exportedDir.canonicalFile.toPath() }
            .getOrElse { exportedDir.toPath().toAbsolutePath().normalize() }
        synchronized(replayCleanupQueueLock) {
            pendingReplayExcludePaths[excludedPath] = Any()
        }
        scope.launch(Dispatchers.IO) {
            cleanupMutex.withLock {
                val protectedPaths = mutableSetOf<Path>()
                while (true) {
                    val batch = synchronized(replayCleanupQueueLock) { pendingReplayExcludePaths.toMap() }
                    if (batch.isEmpty()) return@withLock
                    protectedPaths += batch.keys
                    val policy = currentConfigOrNull()?.replayCleanup
                    if (policy?.effective == true) {
                        runCatching {
                            RecordingCleaner.runReplayCleanup(policy = policy, excludePaths = protectedPaths.toSet())
                        }.onSuccess { report ->
                            if (report.deletedCount > 0 || !report.ok) {
                                AppLog.i(
                                    TAG,
                                    "回放导出后自动清理完成：删除 ${report.deletedCount} 条，" +
                                        "释放 ${RecordingStorage.formatSize(report.deletedBytes)}" +
                                        if (report.failures.isNotEmpty()) "，失败 ${report.failures.size} 项" else "",
                                )
                            }
                        }.onFailure { error ->
                            AppLog.w(TAG, "回放导出后自动清理失败：${error.message}", error)
                        }
                    }
                    synchronized(replayCleanupQueueLock) {
                        // 同一路径可能在本轮清理时再次入队，按本轮取出的登记移除。
                        batch.forEach { (path, entry) -> pendingReplayExcludePaths.remove(path, entry) }
                    }
                }
            }
        }
    }

    private fun hasActiveRecordingSession(sessions: List<RecordingSession>): Boolean {
        for (i in sessions.indices) {
            val phase = sessions[i].phase
            if (phase == Phase.PREPARING || phase == Phase.RECORDING) return true
        }
        return false
    }

    private fun hasActiveReplaySession(sessions: List<ReplaySession>): Boolean {
        for (i in sessions.indices) {
            val phase = sessions[i].phase
            if (phase == ReplayPhase.PREPARING || phase == ReplayPhase.BUFFERING) return true
        }
        return false
    }

    private fun sameRecordingSessionKeys(old: List<RecordingSession>, new: List<RecordingSession>): Boolean {
        if (old === new) return true
        if (old.size != new.size) return false
        for (i in old.indices) {
            if (old[i].key != new[i].key) return false
        }
        return true
    }

    private fun sameReplaySessionKeys(old: List<ReplaySession>, new: List<ReplaySession>): Boolean {
        if (old === new) return true
        if (old.size != new.size) return false
        for (i in old.indices) {
            if (old[i].key != new[i].key) return false
        }
        return true
    }

    private fun sameRoomStatusPhases(old: Map<String, RoomStatus>, new: Map<String, RoomStatus>): Boolean {
        if (old === new) return true
        if (old.size != new.size) return false
        for ((id, status) in old) {
            if (new[id]?.phase != status.phase) return false
        }
        return true
    }

    private object Driver : RecordingDriver {
        override val activeCount: Int get() = RecordingController.activeCount
        override val activeReplayCount: Int get() = ReplayController.activeCount

        override fun isRecording(sessionKey: String): Boolean =
            RecordingController.isRecording(sessionKey)

        override fun isBuffering(sessionKey: String): Boolean =
            ReplayController.isBuffering(sessionKey) || ReplayController.session(sessionKey)?.phase == ReplayPhase.PREPARING

        override val canRecord: Boolean get() = true

        private fun notifyLive(streamer: Streamer) {
            if (store.config.value.desktopNotificationOnLive) {
                runCatching { onLiveDetected?.invoke(streamer) }
                    .onFailure { AppLog.w(TAG, "开播通知失败：${it.message}", it) }
            }
        }

        override suspend fun record(streamer: Streamer) {
            notifyLive(streamer)
            RecordingController.recordUntilDone(
                platform = streamer.platform,
                roomInput = streamer.roomId,
                key = streamer.sessionKey,
                streamerId = streamer.id,
                displayName = streamer.recordName,
                quality = streamer.quality,
                perRoomSegmentMinutes = streamer.segmentMinutes,
                perRoomRecordDanmaku = streamer.recordDanmaku,
                overrides = RoomOverrides.of(streamer),
            )

            // 单场录完异步触发自动清理；开启回放独立清理池时，普通清理跳过即时回放。
            scope.launch(Dispatchers.IO) {
                cleanupMutex.withLock {
                    val cfg = store.config.value
                    runCatching {
                        RecordingCleaner.run(
                            policy = cfg.cleanup,
                            excludeInstantReplays = cfg.replayCleanup.effective,
                        )
                    }.onFailure { AppLog.w(TAG, "自动清理失败：${it.message}", it) }
                }
            }
        }

        override fun stop(sessionKey: String) = RecordingController.stop(sessionKey)

        override suspend fun bufferReplay(streamer: Streamer) {
            notifyLive(streamer)
            ReplayController.bufferUntilDone(
                platform = streamer.platform,
                roomInput = streamer.roomId,
                key = streamer.sessionKey,
                streamerId = streamer.id,
                displayName = streamer.recordName,
                perRoomReplayDurationSeconds = streamer.replayDurationSeconds,
                perRoomRecordDanmaku = streamer.recordDanmaku,
                quality = streamer.quality,
                overrides = RoomOverrides.of(streamer),
            )
        }

        override fun stopReplay(sessionKey: String) = ReplayController.stop(sessionKey)
    }
}
