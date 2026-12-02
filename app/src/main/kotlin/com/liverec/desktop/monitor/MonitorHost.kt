package com.liverec.desktop.monitor

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.SleepGuard
import com.liverec.desktop.core.shouldPreventSleep
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.PlaybackHistoryStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 桌面端监控宿主：把 [MonitorEngine] 的调度和 [RecordingController] 接在一起，
 * 让界面、系统托盘和后台任务能观察并控制全局监控状态。
 */
object MonitorHost {

    private const val TAG = "MonitorHost"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val initLock = Any()
    private val lifecycleLock = Any()
    private val cleanupMutex = Mutex()
    private val directoryStore = RoomDirectoryStore()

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

    private val shutdownRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private var wantedCollectorJob: Job? = null
    private var runnerJob: Job? = null
    private var mirrorJob: Job? = null
    private var currentEngine: MonitorEngine? = null

    /** 开播事件回调，供系统托盘或 Windows 通知弹窗使用 */
    var onLiveDetected: ((Streamer) -> Unit)? = null

    /**
     * 「只监控、不自动录」的房间开播回调。
     *
     * 与 [onLiveDetected] 分开：那个只在真正发起录制时触发（`Driver.record`），
     * 而只监控的房间永远不会走到那一步。去重与撤销由 [liveAlerts] 记账。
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

    fun init() {
        if (_store != null) return
        val storeInstance = synchronized(initLock) {
            if (_store != null) return
            MonitorStore().also { _store = it }
        }
        scope.launch(Dispatchers.IO) {
            AvatarCache.preloadFromDisk(storeInstance.streamers.value.map { it.sessionKey })
        }
        ConversionController.ensureRegistered()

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
            ffmpegPath = {
                com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath(
                    storeInstance.config.value.ffmpegPath,
                )
            },
        )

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
        RecordingStorage.migrateLegacyRoomDirs()

        // 恢复房间目录缓存并从现有录制目录回填资料
        scope.launch(Dispatchers.IO) {
            RoomDirectory.restore(directoryStore.load())
            AvatarCache.preloadFromDisk(RoomDirectory.entries.value.keys)
            RoomDirectory.seedFrom(RecordingStorage.sessions())
        }

        // 录制中阻止系统睡眠。两个输入都变时重算：用户可能在录制中途关掉这个开关，
        // 也可能把配置改回开着而录制还在跑。不做计数：只看「现在该不该持有保护」。
        scope.launch {
            combine(
                storeInstance.config,
                RecordingController.sessions,
            ) { cfg, sessions ->
                cfg.preventSleepWhileRecording to sessions.count {
                    it.phase == com.liverec.desktop.recorder.Phase.PREPARING ||
                        it.phase == com.liverec.desktop.recorder.Phase.RECORDING
                }
            }.collect { (enabled, active) ->
                SleepGuard.setPreventSleep(shouldPreventSleep(enabled, active))
            }
        }

        // 响应式维持 wanted 状态
        shutdownRequested.set(false)
        wantedCollectorJob?.cancel()
        wantedCollectorJob = scope.launch {
            combine(storeInstance.config, storeInstance.streamers) { cfg, list ->
                cfg.monitoringEnabled && list.any { it.enabled }
            }.collect { isWanted ->
                _wanted.value = isWanted
                if (shutdownRequested.get()) return@collect
                if (isWanted && !_running.value) {
                    startInternal()
                } else if (!isWanted && _running.value) {
                    stopInternal()
                }
            }
        }

        // 「只监控」房间的开播提醒记账。状态流每推一帧都重算一次，
        // 重复弹窗与漏报都由 [liveAlerts] 负责。
        scope.launch {
            combine(
                _statuses,
                storeInstance.streamers,
                RecordingController.sessions,
            ) { statuses, streamers, sessions ->
                Triple(statuses, streamers, sessions.mapTo(mutableSetOf()) { it.key })
            }.collect { (statuses, streamers, recordingKeys) ->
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
                    scope.launch(Dispatchers.IO) {
                        directoryStore.save(RoomDirectory.entries.value)
                    }
                },
            )
            currentEngine = engine
            val mirror = scope.launch { engine.statuses.collect { _statuses.value = it } }
            mirrorJob = mirror
            val runner = scope.launch { engine.run() }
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
                            RoomStatus(
                                streamerId = streamerId,
                                phase = if (streamer.autoRecord) MonitorPhase.QUEUED else MonitorPhase.WATCH_ONLY,
                                note = "正在直播中",
                                lastCheckAtMillis = System.currentTimeMillis(),
                            )
                        }
                        LiveState.Offline -> {
                            RoomStatus(
                                streamerId = streamerId,
                                phase = MonitorPhase.WAITING,
                                note = "未开播",
                                lastCheckAtMillis = System.currentTimeMillis(),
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
        scope.launch {
            val fetched = RoomDirectory.fetchMissing(listOf(streamer))
            if (fetched > 0) {
                withContext(Dispatchers.IO) { directoryStore.save(RoomDirectory.entries.value) }
            }
            currentEngine?.checkNow(streamer.id)
        }
    }

    /**
     * 用户在某路录制中点了「停止监控」。
     *
     * 必须先关掉 autoRecord 再停录制：引擎的调度循环一直在跑，如果顺序反过来，
     * 它会趁 store 还没更新时重新看到「直播中 + 自动录制」，把刚停掉的录制又拉起来。
     */
    fun pauseAutoRecord(id: String) {
        val streamer = store.find(id) ?: return
        store.setAutoRecord(id, false)
        RecordingController.stop(streamer.sessionKey)
        AppLog.i(TAG, "暂停自动录制：${streamer.label}（直播中也不会再自动开录）")
    }

    /** 恢复自动录制，并立刻补一次开播检测，免得等下一个轮询周期。 */
    fun resumeAutoRecord(id: String) {
        val streamer = store.find(id) ?: return
        store.setAutoRecord(id, true)
        checkNow(id)
        AppLog.i(TAG, "恢复自动录制：${streamer.label}")
    }

    fun removeStreamer(id: String) {
        val streamer = store.find(id)
        store.remove(id)
        streamer?.let { RecordingController.stop(it.sessionKey) }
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

    private object Driver : RecordingDriver {
        override val activeCount: Int get() = RecordingController.activeCount

        override fun isRecording(sessionKey: String): Boolean =
            RecordingController.isRecording(sessionKey)

        override val canRecord: Boolean get() = true

        override suspend fun record(streamer: Streamer) {
            if (store.config.value.desktopNotificationOnLive) {
                runCatching { onLiveDetected?.invoke(streamer) }
            }

            RecordingController.recordUntilDone(
                platform = streamer.platform,
                roomInput = streamer.roomId,
                key = streamer.sessionKey,
                streamerId = streamer.id,
                displayName = streamer.recordName,
                quality = streamer.quality,
                perRoomSegmentMinutes = streamer.segmentMinutes,
                perRoomRecordDanmaku = streamer.recordDanmaku,
                overrides = com.liverec.desktop.recorder.RoomOverrides.of(streamer),
            )

            // 单场录完异步触发自动清理
            scope.launch {
                cleanupMutex.withLock {
                    runCatching { RecordingCleaner.run(policy = store.config.value.cleanup) }
                        .onFailure { AppLog.w(TAG, "自动清理失败：${it.message}") }
                }
            }
        }

        override fun stop(sessionKey: String) = RecordingController.stop(sessionKey)
    }
}
