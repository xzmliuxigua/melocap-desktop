package com.liverec.desktop.multiview

import androidx.compose.runtime.FloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.WindowsTimerPrecision
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewPrefs
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.MultiViewScenePreset
import com.liverec.desktop.data.MultiViewTileVisualTransform
import com.liverec.desktop.data.MultiViewWindowRect
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.LiveFlvRelayHub
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.replay.ReplayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 专业导播级多画面监控室控制器：
 * - 单连接音画双管道 + 共享软混音器：切 Solo 零重连 <20ms 出声，全格实时 VU 音频电平条 0 重组渲染；
 * - 主窗口页签与独立副屏窗口共享同一组解码器；隐藏到托盘/最小化/切离时自动释放解码器与声卡；
 * - 支持全局/单格「适应 Fit / 铺满 Cover」、鼠标拖拽换格、滚轮微调音量、命名场景预设与副屏置顶/尺寸记忆。
 */
object MultiViewController {

    private const val TAG = "MultiView"
    internal const val OFFLINE_REPLACE_GRACE_MS = 25_000L
    private const val OFFLINE_SWEEP_INTERVAL_MS = 5_000L
    internal const val AUTO_SURGE_FOCUS_COOLDOWN_MS = 15_000L
    private const val AUTO_PEAK_MARK_COOLDOWN_MS = 20_000L
    private const val MAX_WALL_CHAT_MESSAGES = 200
    internal const val TAB_STANDBY_GRACE_MS = 15_000L
    private const val VU_WAKE_MIN_INTERVAL_NANOS = 50_000_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cleanupThreadSeq = AtomicInteger(0)
    private val cleanupExecutor = Executors.newFixedThreadPool(3) { runnable ->
        Thread(runnable, "melocap-mv-clean-${cleanupThreadSeq.incrementAndGet()}").apply {
            isDaemon = true
        }
    }
    private val inFlightCleanups = ConcurrentLinkedQueue<Future<*>>()
    private val audioMixer = MultiViewAudioMixer(MultiViewPrefs.MAX_SLOTS)

    private val lock = Any()
    private val _state = MutableStateFlow(MultiViewUiState())
    val state: StateFlow<MultiViewUiState> = _state.asStateFlow()

    // 全墙聚合弹幕侧栏流（有界 200 条，仅聚合侧栏订阅，零全树重组）
    private val wallChatLock = Any()
    private val wallChatRing = ArrayDeque<MultiViewWallChatMessage>(MAX_WALL_CHAT_MESSAGES + 2)
    private val wallChatSeq = AtomicLong(0L)
    private val _wallChatMessages = MutableStateFlow<List<MultiViewWallChatMessage>>(emptyList())
    val wallChatMessages: StateFlow<List<MultiViewWallChatMessage>> = _wallChatMessages.asStateFlow()

    // 每格独立帧 State、音频电平 FloatState、流诊断 State、关键词雷达提醒 State 与弹幕列表 State：仅局部画布/浮层读取，零全树重组
    private val slotFrameStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<ManagedSkiaFrame?>(null) }
    private val slotAudioLevelStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableFloatStateOf(0f) }
    private val slotHealthStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<MultiViewStreamHealth?>(null) }
    private val slotKeywordAlertStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<String?>(null) }
    private val slotKeywordAlertJobs = Array<Job?>(MultiViewPrefs.MAX_SLOTS) { null }
    private val slotDanmakuStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<List<MultiViewLiveDanmaku>>(emptyList()) }
    private val slotDanmakuEventStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<List<MultiViewLiveDanmakuEvent>>(emptyList()) }
    // 推转拉统一 VSync 采样信箱：4~9 路后台线程只写无锁槽位与脏位掩码，由 UI 单一 VSync 泵合并批刷，避免 150~328Hz 整窗重绘风暴
    private val stagedFrames = Array(MultiViewPrefs.MAX_SLOTS) { AtomicReference<ManagedSkiaFrame?>(null) }
    private val stagedAudioLevelBits = Array(MultiViewPrefs.MAX_SLOTS) { AtomicInteger(0) }
    private val slotDirtyMask = AtomicInteger(0)
    private val frameWakeSignal = Channel<Unit>(Channel.CONFLATED)
    private val activeUiPumpCount = AtomicInteger(0)
    private val lastVuWakeNanos = AtomicLong(0L)
    private val slotActivePlayerRefs = Array(MultiViewPrefs.MAX_SLOTS) { AtomicReference<MultiViewTilePlayer?>(null) }
    private val slotCallbackLocks = Array(MultiViewPrefs.MAX_SLOTS) { Any() }
    private var timerPrecisionLease: WindowsTimerPrecision.Lease? = null

    private data class ActiveTileEntry(
        val streamerId: String,
        val renderSpec: MultiViewRenderSpec,
        val scaleMode: MultiViewScaleMode,
        val previewQualityCode: Int,
        val streamQualityOverride: Int?,
        val qualityPreset: MultiViewQualityPreset,
        val player: MultiViewTilePlayer,
    )

    private val activeTiles = mutableMapOf<Int, ActiveTileEntry>()
    private val runtimeBySlot = mutableMapOf<Int, MultiViewTilePlayer.TileRuntimeState>()
    private val terminalErrorStreamerBySlot = mutableMapOf<Int, String>()
    private val multiListenSlots = mutableSetOf<Int>()
    private val danmakuEnabledSlots = mutableSetOf<Int>()
    private val danmakuStreamerIds = mutableSetOf<String>()
    private val pausedSlots = mutableSetOf<Int>()
    private val offlineSinceBySlot = mutableMapOf<Int, Long>()

    private var screenVisible = false
    private var poppedOut = false
    private var pipMode = false
    private var pipClickThrough = false
    private var shuttingDown = false
    private var initialized = false
    private var observerJob: Job? = null
    private var pendingVolumePersistJob: Job? = null
    private var pendingLayoutPersistJob: Job? = null
    private var offlineSweepJob: Job? = null
    private var standbyStopJob: Job? = null
    private var pendingDockToMain: Boolean = false
    private var dockFallbackJob: Job? = null

    private var layout: MultiViewLayout = MultiViewLayout.GRID_2X2
    private var qualityPreset: MultiViewQualityPreset = MultiViewQualityPreset.BALANCED
    private val tileQualityPresetOverrides = mutableMapOf<String, MultiViewQualityPreset>()
    private val tileStreamQualityOverrides = mutableMapOf<String, Int>()
    private var scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT
    private val tileScaleOverrides = mutableMapOf<String, MultiViewScaleMode>()
    private val tileVisualTransforms = mutableMapOf<String, MultiViewTileVisualTransform>()
    private var danmakuDisplayModeOverride: DanmakuDisplayMode? = null
    private val tileDanmakuModeOverrides = mutableMapOf<String, DanmakuDisplayMode>()
    private var danmakuStyleOverride: DanmakuStyleConfig? = null
    @Volatile private var danmakuFilterOverride: DanmakuFilterConfig? = null
    @Volatile private var compiledWallFilter: DanmakuFilter.CompiledFilter? = null
    @Volatile private var alertKeywordsSnapshot: List<String> = emptyList()
    private val alertKeywords = mutableListOf<String>()
    private val gridSplitRatios = mutableMapOf<String, Float>()
    private val freeformRects = mutableMapOf<Int, MultiViewWindowRect>()
    private var autoFillLive: Boolean = false
    private var autoReplaceOffline: Boolean = false
    private var directorCutMode: Boolean = true
    private var autoFocusOnSurge: Boolean = false
    private var autoPeakMarkOnSurge: Boolean = false
    private val lastAutoPeakMarkByStreamer = mutableMapOf<String, Long>()
    private var autoCatchUpLatency: Boolean = false
    private var showStreamHealthHud: Boolean = false
    private var audioNormalizeEnabled: Boolean = false
    private var multiListenDuckingEnabled: Boolean = false
    private var multiListenDuckRatio: Float = 0.25f
    private var relayListenerRegistered: Boolean = false
    private val relayReadyListener: (String) -> Unit = { readyKey ->
        onLocalRelayReady(readyKey)
    }
    private var lastAutoSurgeFocusMillis: Long = 0L
    private var soloMode: Boolean = true
    private var globalMuted: Boolean = false
    private var soloSlotIndex: Int = 0
    private var selectedSlotIndex: Int = 0
    private var focusedSlotIndex: Int? = null
    private var popoutAlwaysOnTop: Boolean = false
    private var popoutWidthDp: Int = 1200
    private var popoutHeightDp: Int = 740
    private var popoutX: Int? = null
    private var popoutY: Int? = null
    private var pipWidthDp: Int = 440
    private var pipHeightDp: Int = 260
    private var pipX: Int? = null
    private var pipY: Int? = null
    private var pipOpacity: Float = 0.94f
    private var hotkeysEnabled: Boolean = false
    private var hotkeyMute: String = MultiViewPrefs.DEFAULT_HOTKEY_MUTE
    private var hotkeyNextAudio: String = MultiViewPrefs.DEFAULT_HOTKEY_NEXT_AUDIO
    private var hotkeyMarker: String = MultiViewPrefs.DEFAULT_HOTKEY_MARKER
    private var hotkeySnapshot: String = MultiViewPrefs.DEFAULT_HOTKEY_SNAPSHOT
    private var hotkeyClickThrough: String = MultiViewPrefs.DEFAULT_HOTKEY_CLICK_THROUGH
    private val slotStreamerIds = MutableList(MultiViewPrefs.MAX_SLOTS) { "" }
    private val tileVolumes = mutableMapOf<String, Float>()
    private val scenes = mutableListOf<MultiViewScenePreset>()

    private var latestStreamers: List<Streamer> = emptyList()
    private var latestStatuses: Map<String, RoomStatus> = emptyMap()
    private var latestFfmpegPath: String = MonitorConfig.defaultFfmpegPath()
    internal var streamResolverOverrideForTest: (suspend (Streamer, Int?) -> com.liverec.desktop.platform.StreamInfo)? = null

    fun frameStateFor(slotIndex: Int): State<ManagedSkiaFrame?> =
        slotFrameStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun audioLevelStateFor(slotIndex: Int): FloatState =
        slotAudioLevelStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun healthStateFor(slotIndex: Int): State<MultiViewStreamHealth?> =
        slotHealthStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun keywordAlertStateFor(slotIndex: Int): State<String?> =
        slotKeywordAlertStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun clearWallChatMessages() {
        synchronized(wallChatLock) {
            wallChatRing.clear()
            _wallChatMessages.value = emptyList()
        }
    }

    fun danmakuStateFor(slotIndex: Int): State<List<MultiViewLiveDanmaku>> =
        slotDanmakuStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun danmakuEventsStateFor(slotIndex: Int): State<List<MultiViewLiveDanmakuEvent>> =
        slotDanmakuEventStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    internal fun hasPendingMediaUpdates(): Boolean = slotDirtyMask.get() != 0

    internal suspend fun awaitFrameSignal() {
        frameWakeSignal.receive()
    }

    /**
     * 注册监控室前端唯一 VSync 采样泵：挂载时立即同步已有暂存帧，卸载时自动归还计数。
     */
    internal fun registerUiFramePump(): AutoCloseable {
        activeUiPumpCount.incrementAndGet()
        syncStagedMediaToUi()
        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) {
                activeUiPumpCount.decrementAndGet()
            }
        }
    }

    /**
     * 在 Compose 单次 VSync 回调中批量同步所有脏格的最新视频帧与 VU 电平，
     * 将 4~9 路非同步刷新合并为 1 次 GPU 整窗提交。
     */
    internal fun syncStagedMediaToUi(): Boolean {
        val dirty = slotDirtyMask.getAndSet(0)
        if (dirty == 0) return false
        var updated = false
        for (idx in 0 until MultiViewPrefs.MAX_SLOTS) {
            if ((dirty and (1 shl idx)) == 0) continue
            synchronized(slotCallbackLocks[idx]) {
                val nextFrame = stagedFrames[idx].get()
                if (slotFrameStates[idx].value !== nextFrame) {
                    slotFrameStates[idx].value = nextFrame
                    updated = true
                }
                val nextLevel = Float.fromBits(stagedAudioLevelBits[idx].get())
                if (slotAudioLevelStates[idx].floatValue != nextLevel) {
                    slotAudioLevelStates[idx].floatValue = nextLevel
                    updated = true
                }
            }
        }
        return updated
    }

    internal fun stageFrameForTest(slotIndex: Int, frame: ManagedSkiaFrame?) {
        val idx = slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)
        stagedFrames[idx].set(frame)
        slotDirtyMask.getAndUpdate { it or (1 shl idx) }
        frameWakeSignal.trySend(Unit)
    }

    internal fun seedPlayingTileForTest(
        slotIndex: Int,
        frame: ManagedSkiaFrame?,
        qualityLabel: String? = null,
        audioLevel: Float = 0f,
        isLocalRelay: Boolean = false,
        danmakuSurgeActive: Boolean = false,
        danmaku: List<MultiViewLiveDanmaku> = emptyList(),
    ) {
        val idx = slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)
        val nowMs = MultiViewDanmakuClock.nowMillis()
        val liveEvents = danmaku.mapIndexed { i, entry ->
            val offsetMs = (danmaku.size - 1 - i) * 900L
            MultiViewLiveDanmakuEvent(
                seqId = entry.id,
                item = com.liverec.desktop.danmaku.DanmakuItem(
                    atMillis = nowMs - offsetMs,
                    text = entry.text,
                    user = entry.user,
                    uid = 0L,
                    kind = if (entry.isSuperChat) {
                        com.liverec.desktop.danmaku.DanmakuKind.SUPER_CHAT
                    } else {
                        com.liverec.desktop.danmaku.DanmakuKind.CHAT
                    },
                    price = if (entry.isSuperChat) 30 else 0,
                    holdMillis = if (entry.isSuperChat) 60_000L else 0L,
                ),
            )
        }
        synchronized(slotCallbackLocks[idx]) {
            stagedFrames[idx].set(frame)
            stagedAudioLevelBits[idx].set(audioLevel.toBits())
            slotFrameStates[idx].value = frame
            slotAudioLevelStates[idx].floatValue = audioLevel
            slotDanmakuStates[idx].value = danmaku
            slotDanmakuEventStates[idx].value = liveEvents
        }
        synchronized(lock) {
            val cur = _state.value
            if (idx in cur.tiles.indices) {
                val updated = cur.tiles.toMutableList()
                updated[idx] = updated[idx].copy(
                    phase = MultiViewTilePhase.PLAYING,
                    qualityLabel = qualityLabel,
                    isLocalRelay = isLocalRelay,
                    danmakuSurgeActive = danmakuSurgeActive,
                    danmakuEnabled = danmaku.isNotEmpty(),
                    recentDanmaku = danmaku,
                )
                _state.value = cur.copy(active = true, tiles = updated)
            }
        }
    }

    private fun submitCleanup(task: () -> Unit) {
        lateinit var futureRef: Future<*>
        val f = cleanupExecutor.submit {
            try {
                task()
            } finally {
                inFlightCleanups.remove(futureRef)
            }
        }
        futureRef = f
        inFlightCleanups.add(f)
    }

    @Volatile
    private var hostSyncDisabledForTest: Boolean = false

    fun ensureStarted() {
        synchronized(lock) {
            if (initialized || hostSyncDisabledForTest) return
            val cfg = MonitorHost.currentConfigOrNull() ?: return
            initialized = true
            loadPrefsLocked(cfg.multiViewPrefs)
            latestFfmpegPath = cfg.ffmpegPath
            latestStreamers = MonitorHost.streamers.value
            latestStatuses = MonitorHost.statuses.value
            observerJob = scope.launch {
                combine(
                    MonitorHost.streamers,
                    MonitorHost.statuses,
                    MonitorHost.config.map { it.ffmpegPath }.distinctUntilChanged(),
                ) { streamers, statuses, ffmpegPath ->
                    Triple(streamers, statuses, ffmpegPath)
                }.collect { (streamers, statuses, ffmpegPath) ->
                    onHostSnapshot(streamers, statuses, ffmpegPath)
                }
            }
            publishUiStateLocked()
        }
    }

    fun setScreenVisible(visible: Boolean) {
        ensureStarted()
        synchronized(lock) {
            var changed = screenVisible != visible
            screenVisible = visible
            if (visible && pendingDockToMain) {
                pendingDockToMain = false
                dockFallbackJob?.cancel()
                dockFallbackJob = null
                if (poppedOut) {
                    poppedOut = false
                    changed = true
                }
                if (pipMode) {
                    pipMode = false
                    pipClickThrough = false
                    changed = true
                }
            }
            if (!changed) return
            reconcileLocked()
        }
    }

    fun setPoppedOut(open: Boolean) {
        ensureStarted()
        synchronized(lock) {
            pendingDockToMain = false
            dockFallbackJob?.cancel()
            dockFallbackJob = null
            if (open && pipMode) {
                pipMode = false
                pipClickThrough = false
            }
            if (poppedOut == open) {
                publishUiStateLocked()
                return
            }
            poppedOut = open
            reconcileLocked()
        }
    }

    /** 切换极简悬浮画中画模式（与独立副屏互斥，切换时无缝复用活跃播放器零重连）。 */
    fun setPipMode(open: Boolean) {
        ensureStarted()
        synchronized(lock) {
            pendingDockToMain = false
            dockFallbackJob?.cancel()
            dockFallbackJob = null
            if (open) {
                poppedOut = false
                pipMode = true
            } else {
                pipMode = false
                pipClickThrough = false
            }
            reconcileLocked()
        }
    }

    fun setPipClickThrough(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            val next = enabled && pipMode
            if (pipClickThrough == next) return
            pipClickThrough = next
            publishUiStateLocked()
        }
    }

    fun setPipOpacity(opacity: Float) {
        ensureStarted()
        synchronized(lock) {
            val clamped = opacity.coerceIn(0.25f, 1f)
            if (kotlin.math.abs(pipOpacity - clamped) < 0.005f) return
            pipOpacity = clamped
            scheduleDebouncedLayoutPersistLocked()
            publishUiStateLocked()
        }
    }

    fun savePipBounds(x: Int, y: Int, widthDp: Int, heightDp: Int) {
        ensureStarted()
        synchronized(lock) {
            val w = widthDp.coerceIn(280, 1920)
            val h = heightDp.coerceIn(160, 1080)
            val cx = x.coerceIn(-10_000, 20_000)
            val cy = y.coerceIn(-10_000, 20_000)
            if (w == pipWidthDp && h == pipHeightDp && cx == pipX && cy == pipY) return
            pipWidthDp = w
            pipHeightDp = h
            pipX = cx
            pipY = cy
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setMultiViewHotkeys(
        enabled: Boolean = hotkeysEnabled,
        mute: String = hotkeyMute,
        nextAudio: String = hotkeyNextAudio,
        marker: String = hotkeyMarker,
        snapshot: String = hotkeySnapshot,
        clickThrough: String = hotkeyClickThrough,
    ) {
        ensureStarted()
        synchronized(lock) {
            hotkeysEnabled = enabled
            hotkeyMute = mute.trim().take(32)
            hotkeyNextAudio = nextAudio.trim().take(32)
            hotkeyMarker = marker.trim().take(32)
            hotkeySnapshot = snapshot.trim().take(32)
            hotkeyClickThrough = clickThrough.trim().take(32)
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    /** 后台全局热键：顺切到下一个有主播的格位发声（聚焦态则切聚焦格）。 */
    fun cycleNextAudioSlot(): Int? {
        ensureStarted()
        val nextSlot = synchronized(lock) {
            val bound = (0 until layout.slotCount).filter { slotStreamerIds[it].isNotEmpty() }
            if (bound.isEmpty()) return null
            val current = focusedSlotIndex ?: if (soloMode) soloSlotIndex else selectedSlotIndex
            val curIdx = bound.indexOf(current)
            bound[(curIdx + 1) % bound.size]
        }
        focusOrSelectDigitSlot(nextSlot)
        return nextSlot
    }

    /** 后台全局热键：对当前选中/聚焦且正在录制的格位写入高能打点。 */
    fun triggerActiveSlotLiveMarker(): String? {
        ensureStarted()
        val streamer = synchronized(lock) {
            val target = focusedSlotIndex ?: selectedSlotIndex.coerceIn(0, layout.slotCount - 1)
            val sid = slotStreamerIds.getOrNull(target)?.takeIf { it.isNotEmpty() } ?: return null
            latestStreamers.firstOrNull { it.id == sid }
        } ?: return null
        val rec = RecordingController.sessions.value.firstOrNull {
            it.phase == Phase.RECORDING && (it.key == streamer.sessionKey || it.streamerId == streamer.id)
        } ?: return null
        val deferred = RecordingController.submitAddLiveMarker(rec, label = null, source = MarkerSource.LIVE) ?: return null
        return if (deferred.isActive || deferred.isCompleted) streamer.label else null
    }

    /** 后台全局热键：对当前选中/聚焦且正在播放的格位抓拍截图并复制剪贴板。 */
    fun triggerActiveSlotSnapshot(): Boolean {
        ensureStarted()
        val (targetSlot, streamer) = synchronized(lock) {
            val target = focusedSlotIndex ?: selectedSlotIndex.coerceIn(0, layout.slotCount - 1)
            val sid = slotStreamerIds.getOrNull(target)?.takeIf { it.isNotEmpty() } ?: return false
            val st = latestStreamers.firstOrNull { it.id == sid } ?: return false
            target to st
        }
        val frame = synchronized(slotCallbackLocks[targetSlot]) {
            stagedFrames[targetSlot].get() ?: slotFrameStates[targetSlot].value
        } ?: return false
        val awtImage = frame.toAwtImageOrNull() ?: return false
        val rootPath = MonitorHost.currentConfigOrNull()?.recordingRootPath
        scope.launch(Dispatchers.IO) {
            runCatching {
                MultiViewSnapshot.captureAndCopy(
                    image = awtImage,
                    streamerName = streamer.label,
                    recordingRootPath = rootPath,
                    copyToClipboard = true,
                )
            }
        }
        return true
    }

    /**
     * 从独立监控窗或悬浮画中画召回主窗口：先保持原外窗活跃状态等待主窗挂载触发 `setScreenVisible(true)`，
     * 再无感关闭外部窗口（500ms 兜底超时），彻底消除召回瞬间 `isActiveLocked()` 瞬态跌零导致的音画卡顿或重连。
     */
    fun requestDockToMain() {
        ensureStarted()
        synchronized(lock) {
            if (!poppedOut && !pipMode) return
            val clearedClickThrough = pipClickThrough
            if (clearedClickThrough) {
                pipClickThrough = false
            }
            if (screenVisible) {
                pendingDockToMain = false
                dockFallbackJob?.cancel()
                dockFallbackJob = null
                poppedOut = false
                pipMode = false
                reconcileLocked()
                return
            }
            if (clearedClickThrough) {
                publishUiStateLocked()
            }
            pendingDockToMain = true
            dockFallbackJob?.cancel()
            dockFallbackJob = scope.launch {
                val me = coroutineContext[Job]
                kotlinx.coroutines.delay(500L)
                synchronized(lock) {
                    if (dockFallbackJob !== me) return@launch
                    dockFallbackJob = null
                    if (pendingDockToMain) {
                        pendingDockToMain = false
                        if (poppedOut || pipMode) {
                            poppedOut = false
                            pipMode = false
                            pipClickThrough = false
                            reconcileLocked()
                        }
                    }
                }
            }
        }
    }

    fun setPopoutAlwaysOnTop(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (popoutAlwaysOnTop == enabled) return
            popoutAlwaysOnTop = enabled
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun savePopoutSize(widthDp: Int, heightDp: Int) {
        ensureStarted()
        synchronized(lock) {
            val w = widthDp.coerceIn(760, 3840)
            val h = heightDp.coerceIn(480, 2160)
            if (w == popoutWidthDp && h == popoutHeightDp) return
            popoutWidthDp = w
            popoutHeightDp = h
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun savePopoutBounds(x: Int, y: Int, widthDp: Int, heightDp: Int) {
        ensureStarted()
        synchronized(lock) {
            val w = widthDp.coerceIn(760, 3840)
            val h = heightDp.coerceIn(480, 2160)
            val cx = x.coerceIn(-10_000, 20_000)
            val cy = y.coerceIn(-10_000, 20_000)
            if (w == popoutWidthDp && h == popoutHeightDp && cx == popoutX && cy == popoutY) return
            popoutWidthDp = w
            popoutHeightDp = h
            popoutX = cx
            popoutY = cy
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setLayout(newLayout: MultiViewLayout) {
        ensureStarted()
        synchronized(lock) {
            if (layout == newLayout) return
            layout = newLayout
            if (newLayout == MultiViewLayout.FREEFORM) {
                ensureFreeformRectsLocked()
            }
            if (soloSlotIndex >= layout.slotCount) soloSlotIndex = 0
            if (selectedSlotIndex >= layout.slotCount) selectedSlotIndex = soloSlotIndex
            if (focusedSlotIndex != null && focusedSlotIndex!! >= layout.slotCount) {
                focusedSlotIndex = null
            }
            multiListenSlots.retainAll { it in 0 until layout.slotCount }
            if (!soloMode && multiListenSlots.isEmpty()) {
                multiListenSlots += soloSlotIndex
            }
            syncDanmakuSlotsFromStreamersLocked()
            pausedSlots.retainAll { it in 0 until layout.slotCount }
            offlineSinceBySlot.keys.retainAll { it in 0 until layout.slotCount }
            terminalErrorStreamerBySlot.keys.retainAll { it in 0 until layout.slotCount }
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun setQualityPreset(preset: MultiViewQualityPreset) {
        ensureStarted()
        synchronized(lock) {
            if (qualityPreset == preset) return
            qualityPreset = preset
            terminalErrorStreamerBySlot.clear()
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    /** 为指定格位单独设置渲染/性能画质档位（传 null 恢复跟随监控室全局画质档位）。 */
    fun setSlotQualityPresetOverride(slotIndex: Int, preset: MultiViewQualityPreset?) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            val current = tileQualityPresetOverrides[sid]
            if (current == preset) return
            if (preset == null) tileQualityPresetOverrides.remove(sid) else tileQualityPresetOverrides[sid] = preset
            terminalErrorStreamerBySlot.remove(slotIndex)
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    /** 为指定格位单独设置上游直播清晰度代码（传 null 或 QUALITY_AUTO 恢复自动/跟随录制同源）。 */
    fun setSlotStreamQualityOverride(slotIndex: Int, qualityCode: Int?) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            val normalized = qualityCode?.takeIf { it != QUALITY_AUTO && it > 0 }
            val current = tileStreamQualityOverrides[sid]
            if (current == normalized) return
            if (normalized == null) tileStreamQualityOverrides.remove(sid) else tileStreamQualityOverrides[sid] = normalized
            terminalErrorStreamerBySlot.remove(slotIndex)
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    /** 一键重置单格的全部独立画质覆写，恢复跟随全局设置。 */
    fun resetSlotQualityOverrides(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            val removedA = tileQualityPresetOverrides.remove(sid) != null
            val removedB = tileStreamQualityOverrides.remove(sid) != null
            if (!removedA && !removedB) return
            terminalErrorStreamerBySlot.remove(slotIndex)
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    /** 更新网格分割线比例（拖拽中 persist=false 零落盘跟手，松手 persist=true 防抖落盘）。 */
    fun setGridSplitRatio(key: String, ratio: Float, persist: Boolean = false) {
        ensureStarted()
        synchronized(lock) {
            val cleanKey = key.trim()
            if (cleanKey.isEmpty()) return
            val clamped = ratio.coerceIn(0.22f, 0.78f)
            val prev = gridSplitRatios[cleanKey]
            if (prev != null && kotlin.math.abs(prev - clamped) < 0.001f && !persist) return
            gridSplitRatios[cleanKey] = clamped
            if (persist) scheduleDebouncedLayoutPersistLocked()
            publishUiStateLocked()
        }
    }

    fun resetGridSplitRatio(key: String) {
        ensureStarted()
        synchronized(lock) {
            if (gridSplitRatios.remove(key.trim()) != null) {
                persistPrefsLocked()
                publishUiStateLocked()
            }
        }
    }

    /** 自由窗口布局：实时更新单个子窗口位置与尺寸，松手后自动按窗口面积热更新 libmpv 清晰度并防抖持久化。 */
    fun updateFreeformRect(slotIndex: Int, rect: MultiViewWindowRect, persist: Boolean = false) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until MultiViewPrefs.MAX_SLOTS) return
            val sanitized = rect.sanitized()
            freeformRects[slotIndex] = sanitized
            if (persist) {
                scheduleDebouncedLayoutPersistLocked()
                val activeEntry = activeTiles[slotIndex]
                if (activeEntry != null && layout == MultiViewLayout.FREEFORM && focusedSlotIndex == null) {
                    val effectivePreset = effectiveQualityPresetLocked(activeEntry.streamerId)
                    val nextSpec = computeTileRenderSpec(
                        layout = layout,
                        slotIndex = slotIndex,
                        qualityPreset = effectivePreset,
                        isFocused = false,
                        freeformAreaFraction = sanitized.width * sanitized.height,
                    )
                    if (activeEntry.renderSpec != nextSpec && activeEntry.player.tryUpdateRenderSpecLive(nextSpec)) {
                        activeTiles[slotIndex] = activeEntry.copy(renderSpec = nextSpec)
                    }
                }
            }
            publishUiStateLocked()
        }
    }

    /** 自由窗口布局：将指定子窗口置顶到最前层并设为当前选中格。 */
    fun bringFreeformSlotToFront(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until MultiViewPrefs.MAX_SLOTS) return
            ensureFreeformRectsLocked()
            selectedSlotIndex = slotIndex
            val cur = freeformRects[slotIndex] ?: defaultFreeformRectForSlot(slotIndex, 4)
            val maxZ = freeformRects.values.maxOfOrNull { it.zIndex } ?: 0
            if (cur.zIndex < maxZ || maxZ == 0) {
                val nextZ = maxZ + 1
                freeformRects[slotIndex] = cur.copy(zIndex = nextZ)
                if (nextZ > 5_000) {
                    val ordered = freeformRects.entries.sortedBy { it.value.zIndex }
                    ordered.forEachIndexed { idx, (k, v) -> freeformRects[k] = v.copy(zIndex = idx) }
                }
                scheduleDebouncedLayoutPersistLocked()
            }
            publishUiStateLocked()
        }
    }

    /** 自由窗口布局：一键将所有已绑定（或默认 4 个）窗口整齐平铺排布。 */
    fun arrangeFreeformGrid() {
        ensureStarted()
        synchronized(lock) {
            val activeSlots = (0 until MultiViewPrefs.MAX_SLOTS).filter { slotStreamerIds[it].isNotEmpty() }
            val slotsToTile = if (activeSlots.isNotEmpty()) activeSlots else listOf(0, 1, 2, 3)
            val count = slotsToTile.size
            val cols = when {
                count <= 1 -> 1
                count <= 2 -> 2
                count <= 4 -> 2
                else -> 3
            }
            val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
            val gap = 0.012f
            val cellW = ((1f - gap * (cols + 1)) / cols).coerceIn(MultiViewWindowRect.MIN_SIZE, 1f)
            val cellH = ((1f - gap * (rows + 1)) / rows).coerceIn(MultiViewWindowRect.MIN_SIZE, 1f)
            slotsToTile.forEachIndexed { idx, slot ->
                val r = idx / cols
                val c = idx % cols
                val x = gap + c * (cellW + gap)
                val y = gap + r * (cellH + gap)
                freeformRects[slot] = MultiViewWindowRect(x, y, cellW, cellH, zIndex = idx).sanitized()
            }
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun selectSlot(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            if (selectedSlotIndex == slotIndex) return
            selectedSlotIndex = slotIndex
            if (!soloMode && multiListenDuckingEnabled) {
                syncAllAudioLocked()
            }
            publishUiStateLocked()
        }
    }

    /** 数字键 1~9：单格聚焦态直接切换聚焦到目标格，多格态切换对应格发声并同步更新选中格。 */
    fun focusOrSelectDigitSlot(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            if (focusedSlotIndex != null) {
                if (slotStreamerIds[slotIndex].isEmpty()) return
                focusedSlotIndex = slotIndex
                soloSlotIndex = slotIndex
                selectedSlotIndex = slotIndex
                if (!soloMode) multiListenSlots.add(slotIndex)
                var muteChanged = false
                if (globalMuted) {
                    globalMuted = false
                    audioMixer.setGlobalMuted(false)
                    muteChanged = true
                }
                latestStreamers.firstOrNull { it.id == slotStreamerIds[slotIndex] }?.let {
                    ReplayController.setSelectedTarget(it.sessionKey)
                }
                if (muteChanged) persistPrefsLocked()
                reconcileLocked()
                return
            }
        }
        selectAudioSlot(slotIndex)
    }

    /** 监控室独立弹幕模式切换（不改写全局播放器/录播压制配置）。 */
    fun setDanmakuDisplayModeOverride(mode: DanmakuDisplayMode?) {
        ensureStarted()
        synchronized(lock) {
            if (danmakuDisplayModeOverride == mode) return
            danmakuDisplayModeOverride = mode
            danmakuStyleOverride?.let { cur ->
                if (mode != null) danmakuStyleOverride = cur.copy(displayMode = mode).sanitized()
            }
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    /** 监控室独立弹幕样式就地调节（不修改全局播放器与录播硬压制配置）。 */
    fun setDanmakuStyleOverride(style: DanmakuStyleConfig?) {
        ensureStarted()
        synchronized(lock) {
            val clean = style?.sanitized()
            if (danmakuStyleOverride == clean) return
            danmakuStyleOverride = clean
            if (clean != null) {
                danmakuDisplayModeOverride = clean.displayMode
            }
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    /** 监控室独立弹幕过滤规则就地调节，立即生效于在屏弹幕缓存与聚合弹幕侧栏。 */
    fun setDanmakuFilterOverride(filter: DanmakuFilterConfig?) {
        ensureStarted()
        val (effectiveFilter, playersSnapshot) = synchronized(lock) {
            val clean = filter?.sanitized()
            if (danmakuFilterOverride == clean) return
            danmakuFilterOverride = clean
            val eff = clean ?: MonitorHost.currentConfigOrNull()?.danmakuFilter ?: DanmakuFilterConfig()
            compiledWallFilter = DanmakuFilter.compile(eff)
            persistPrefsLocked()
            publishUiStateLocked()
            eff to activeTiles.values.map { it.player }
        }
        playersSnapshot.forEach { it.reapplyDanmakuFilter(effectiveFilter) }
    }

    fun setAlertKeywords(keywords: List<String>) {
        ensureStarted()
        synchronized(lock) {
            val clean = keywords.asSequence()
                .map { it.trim().take(24) }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .take(24)
                .toList()
            if (alertKeywords == clean) return
            alertKeywords.clear()
            alertKeywords.addAll(clean)
            alertKeywordsSnapshot = clean
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setAutoPeakMarkOnSurge(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (autoPeakMarkOnSurge == enabled) return
            autoPeakMarkOnSurge = enabled
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setAudioNormalizeEnabled(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (audioNormalizeEnabled == enabled) return
            audioNormalizeEnabled = enabled
            activeTiles.values.forEach { it.player.setAudioNormalize(enabled) }
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setMultiListenDucking(enabled: Boolean, ratio: Float = multiListenDuckRatio) {
        ensureStarted()
        synchronized(lock) {
            val cleanRatio = ratio.coerceIn(0.10f, 0.70f)
            if (multiListenDuckingEnabled == enabled && kotlin.math.abs(multiListenDuckRatio - cleanRatio) < 0.005f) return
            multiListenDuckingEnabled = enabled
            multiListenDuckRatio = cleanRatio
            syncAllAudioLocked()
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    /** 单格独立弹幕模式覆写（传 null 恢复跟随监控室默认模式）。 */
    fun setSlotDanmakuDisplayModeOverride(slotIndex: Int, mode: DanmakuDisplayMode?) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            if (tileDanmakuModeOverrides[sid] == mode) return
            if (mode == null) tileDanmakuModeOverrides.remove(sid) else tileDanmakuModeOverrides[sid] = mode
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setAllSlotsDanmaku(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            var changed = false
            for (i in 0 until layout.slotCount) {
                val sid = slotStreamerIds[i].takeIf { it.isNotEmpty() } ?: continue
                val mutated = if (enabled) {
                    danmakuEnabledSlots.add(i) or danmakuStreamerIds.add(sid)
                } else {
                    danmakuEnabledSlots.remove(i) or danmakuStreamerIds.remove(sid)
                }
                if (mutated) changed = true
                activeTiles[i]?.player?.setDanmaku(enabled)
            }
            if (changed) {
                persistPrefsLocked()
                publishUiStateLocked()
            }
        }
    }

    fun setAllSlotsPaused(paused: Boolean) {
        ensureStarted()
        synchronized(lock) {
            var changed = false
            for (i in 0 until layout.slotCount) {
                if (slotStreamerIds[i].isEmpty()) continue
                val mutated = if (paused) pausedSlots.add(i) else pausedSlots.remove(i)
                if (mutated) {
                    changed = true
                    if (paused) offlineSinceBySlot.remove(i) else terminalErrorStreamerBySlot.remove(i)
                }
            }
            if (changed) {
                reconcileLocked()
            }
        }
    }

    fun setAutoCatchUpLatency(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (autoCatchUpLatency == enabled) return
            autoCatchUpLatency = enabled
            activeTiles.values.forEach { it.player.setAutoCatchUp(enabled) }
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setShowStreamHealthHud(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (showStreamHealthHud == enabled) return
            showStreamHealthHud = enabled
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun triggerSlotCatchUp(slotIndex: Int): Boolean {
        ensureStarted()
        val player = synchronized(lock) { activeTiles[slotIndex]?.player } ?: return false
        return player.triggerCatchUp()
    }

    fun switchSlotNextLine(slotIndex: Int): Boolean {
        ensureStarted()
        val player = synchronized(lock) {
            terminalErrorStreamerBySlot.remove(slotIndex)
            activeTiles[slotIndex]?.player
        }
        return if (player != null) {
            player.switchNextLine()
        } else {
            refreshSlot(slotIndex)
            true
        }
    }

    fun rotateSlot90(slotIndex: Int) = updateSlotVisualTransform(slotIndex) { cur ->
        cur.copy(rotationDegrees = (cur.rotationDegrees + 90) % 360)
    }

    fun toggleSlotMirror(slotIndex: Int) = updateSlotVisualTransform(slotIndex) { cur ->
        cur.copy(mirrored = !cur.mirrored)
    }

    fun toggleSlotNightDim(slotIndex: Int) = updateSlotVisualTransform(slotIndex) { cur ->
        cur.copy(nightDimmed = !cur.nightDimmed)
    }

    fun cycleSlotZoom(slotIndex: Int): Float? {
        var result: Float? = null
        updateSlotVisualTransform(slotIndex) { cur ->
            val next = when {
                cur.zoom < 1.35f -> 1.5f
                cur.zoom < 1.9f -> 2.0f
                else -> 1.0f
            }
            result = next
            cur.copy(zoom = next)
        }
        return result
    }

    fun resetSlotVisualTransform(slotIndex: Int) = updateSlotVisualTransform(slotIndex) {
        MultiViewTileVisualTransform()
    }

    private fun updateSlotVisualTransform(
        slotIndex: Int,
        transform: (MultiViewTileVisualTransform) -> MultiViewTileVisualTransform,
    ) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            val cur = tileVisualTransforms[sid] ?: MultiViewTileVisualTransform()
            val next = transform(cur).sanitized()
            if (next == cur) return
            if (next.isDefault) tileVisualTransforms.remove(sid) else tileVisualTransforms[sid] = next
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    private fun onLocalRelayReady(readyKey: String) {
        if (readyKey.isBlank()) return
        // 严禁在录制热线程 / RelayChannel.lock 上下文中同步抢占 MultiViewController.lock，一律切到后台 IO 协程查询并无感切换
        scope.launch(Dispatchers.IO) {
            val candidates = synchronized(lock) {
                if (!isActiveLocked()) return@launch
                activeTiles.values.filter { entry ->
                    val s = entry.player.streamer
                    entry.streamQualityOverride == null &&
                        (s.sessionKey == readyKey ||
                            "${s.platform.name}:${s.roomId}" == readyKey)
                }.map { it.player }
            }
            for (player in candidates) {
                val s = player.streamer
                val localStream = LiveFlvRelayHub.resolveLocalStream(
                    s.sessionKey,
                    "${s.platform.name}:${s.roomId}",
                )
                if (localStream != null) {
                    player.trySwitchToLocalRelay(localStream)
                }
            }
        }
    }

    fun setScaleMode(mode: MultiViewScaleMode) {
        ensureStarted()
        synchronized(lock) {
            if (scaleMode == mode && tileScaleOverrides.isEmpty()) return
            scaleMode = mode
            tileScaleOverrides.clear()
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun toggleSlotScaleMode(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            val current = effectiveScaleModeLocked(sid)
            val next = if (current == MultiViewScaleMode.FIT) MultiViewScaleMode.COVER else MultiViewScaleMode.FIT
            if (next == scaleMode) tileScaleOverrides.remove(sid) else tileScaleOverrides[sid] = next
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun saveScene(name: String): MultiViewScenePreset? {
        ensureStarted()
        val cleanName = name.trim().take(32)
        if (cleanName.isEmpty()) return null
        synchronized(lock) {
            val existingIdx = scenes.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
            val visibleIds = slotStreamerIds.take(layout.slotCount).filter { it.isNotEmpty() }.toSet()
            val preset = MultiViewScenePreset(
                id = if (existingIdx >= 0) scenes[existingIdx].id else UUID.randomUUID().toString(),
                name = cleanName,
                layout = layout,
                slotStreamerIds = slotStreamerIds.take(layout.slotCount).toList(),
                scaleMode = scaleMode,
                tileScaleOverrides = tileScaleOverrides.filterKeys { it in visibleIds },
                tileQualityPresetOverrides = tileQualityPresetOverrides.filterKeys { it in visibleIds },
                danmakuStreamerIds = danmakuEnabledSlots.mapNotNull { slotStreamerIds.getOrNull(it)?.takeIf(String::isNotEmpty) }.toSet(),
            ).sanitized()
            if (existingIdx >= 0) {
                scenes[existingIdx] = preset
            } else {
                if (scenes.size >= MultiViewPrefs.MAX_SCENES) scenes.removeAt(0)
                scenes += preset
            }
            persistPrefsLocked()
            publishUiStateLocked()
            return preset
        }
    }

    fun applyScene(sceneId: String): Boolean {
        ensureStarted()
        synchronized(lock) {
            val target = scenes.firstOrNull { it.id == sceneId } ?: return false
            layout = target.layout
            if (layout == MultiViewLayout.FREEFORM) {
                ensureFreeformRectsLocked()
            }
            scaleMode = target.scaleMode
            tileScaleOverrides.clear()
            tileScaleOverrides.putAll(target.tileScaleOverrides)
            tileQualityPresetOverrides.clear()
            if (target.tileQualityPresetOverrides.isNotEmpty()) {
                tileQualityPresetOverrides.putAll(target.tileQualityPresetOverrides)
            }
            focusedSlotIndex = null
            if (soloSlotIndex >= layout.slotCount) soloSlotIndex = 0
            selectedSlotIndex = soloSlotIndex
            val validIds = if (initialized) latestStreamers.mapTo(HashSet()) { it.id } else null
            for (i in slotStreamerIds.indices) {
                val candidate = target.slotStreamerIds.getOrNull(i).orEmpty()
                val cleaned = if (validIds != null && candidate.isNotEmpty() && candidate !in validIds) "" else candidate
                if (slotStreamerIds[i] != cleaned) {
                    runtimeBySlot.remove(i)
                    terminalErrorStreamerBySlot.remove(i)
                }
                slotStreamerIds[i] = cleaned
            }
            multiListenSlots.retainAll { it in 0 until layout.slotCount }
            if (!soloMode && multiListenSlots.isEmpty()) {
                multiListenSlots += soloSlotIndex
            }
            danmakuEnabledSlots.clear()
            for (i in 0 until layout.slotCount) {
                val sid = slotStreamerIds[i]
                if (sid.isNotEmpty()) {
                    if (sid in target.danmakuStreamerIds) {
                        danmakuEnabledSlots.add(i)
                        danmakuStreamerIds.add(sid)
                    } else {
                        danmakuStreamerIds.remove(sid)
                    }
                }
            }
            pausedSlots.clear()
            offlineSinceBySlot.clear()
            persistPrefsLocked()
            reconcileLocked()
            return true
        }
    }

    fun deleteScene(sceneId: String) {
        ensureStarted()
        synchronized(lock) {
            if (scenes.removeAll { it.id == sceneId }) {
                persistPrefsLocked()
                publishUiStateLocked()
            }
        }
    }

    fun setAutoFillLive(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (autoFillLive == enabled) return
            autoFillLive = enabled
            if (enabled) applyAutoFillLocked()
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun setAutoReplaceOffline(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (autoReplaceOffline == enabled) return
            autoReplaceOffline = enabled
            if (!enabled) {
                offlineSinceBySlot.clear()
                offlineSweepJob?.cancel()
                offlineSweepJob = null
            } else if (isActiveLocked()) {
                // 新开启时从当前时刻起重新累计 25 秒防抖，避免陈旧时间戳触发 0 秒误替
                offlineSinceBySlot.clear()
                val now = System.currentTimeMillis()
                updateOfflineTimersLocked(now)
            }
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun setDirectorCutMode(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (directorCutMode == enabled) return
            directorCutMode = enabled
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun setAutoFocusOnSurge(enabled: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (autoFocusOnSurge == enabled) return
            autoFocusOnSurge = enabled
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    /**
     * 导播切台：将指定副格与第 1 格主画面互换，并瞬时切声到第 1 格（同时唤醒若处于休眠态的主画面）。
     */
    fun promoteSlotToHeroAndListen(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            promoteSlotToHeroAndListenLocked(slotIndex)
        }
    }

    private fun promoteSlotToHeroAndListenLocked(slotIndex: Int) {
        if (slotIndex !in 0 until layout.slotCount) return
        val targetSid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
        if (slotIndex > 0) {
            swapSlotMetadataLocked(slotIndex, 0)
        }
        pausedSlots.remove(0)
        selectedSlotIndex = 0
        var prefsDirty = slotIndex > 0
        if (soloMode) {
            soloSlotIndex = 0
            if (globalMuted) {
                globalMuted = false
                audioMixer.setGlobalMuted(false)
                prefsDirty = true
            }
        } else {
            multiListenSlots.add(0)
            if (globalMuted) {
                globalMuted = false
                audioMixer.setGlobalMuted(false)
                prefsDirty = true
            }
        }
        latestStreamers.firstOrNull { it.id == targetSid }?.let { streamer ->
            ReplayController.setSelectedTarget(streamer.sessionKey)
        }
        if (prefsDirty) persistPrefsLocked()
        reconcileLocked()
    }

    private fun handleSlotSurge(
        slotIndex: Int,
        playerRef: MultiViewTilePlayer?,
        ratio: Float = 2f,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        var autoPeakStreamer: Streamer? = null
        synchronized(lock) {
            if (playerRef != null && activeTiles[slotIndex]?.player !== playerRef) return
            if (!isActiveLocked()) return
            if (slotIndex !in 0 until layout.slotCount) return
            if (slotIndex in pausedSlots || slotStreamerIds[slotIndex].isEmpty()) return

            val sid = slotStreamerIds[slotIndex]
            if (autoPeakMarkOnSurge) {
                val lastMarkAt = lastAutoPeakMarkByStreamer[sid] ?: 0L
                if (nowMillis - lastMarkAt >= AUTO_PEAK_MARK_COOLDOWN_MS) {
                    val st = latestStreamers.firstOrNull { it.id == sid }
                    if (st != null) {
                        lastAutoPeakMarkByStreamer[sid] = nowMillis
                        autoPeakStreamer = st
                    }
                }
            }

            if (!autoFocusOnSurge) return@synchronized
            if (focusedSlotIndex != null) return@synchronized
            if (nowMillis - lastAutoSurgeFocusMillis < AUTO_SURGE_FOCUS_COOLDOWN_MS) return@synchronized
            lastAutoSurgeFocusMillis = nowMillis
            if (layout.supportsDirectorCut && slotIndex > 0) {
                promoteSlotToHeroAndListenLocked(slotIndex)
            } else {
                var muteChanged = false
                selectedSlotIndex = slotIndex
                if (soloMode) {
                    soloSlotIndex = slotIndex
                } else {
                    multiListenSlots.add(slotIndex)
                }
                if (globalMuted) {
                    globalMuted = false
                    audioMixer.setGlobalMuted(false)
                    muteChanged = true
                }
                if (muteChanged) persistPrefsLocked()
                latestStreamers.firstOrNull { it.id == sid }?.let { streamer ->
                    ReplayController.setSelectedTarget(streamer.sessionKey)
                }
                syncAllAudioLocked()
                publishUiStateLocked()
            }
        }
        autoPeakStreamer?.let { st ->
            val rec = RecordingController.sessions.value.firstOrNull {
                it.phase == Phase.RECORDING && (it.key == st.sessionKey || it.streamerId == st.id)
            }
            if (rec != null) {
                val label = String.format(java.util.Locale.ROOT, "高能 %.1f×", ratio.coerceAtLeast(1.5f))
                RecordingController.submitAddLiveMarker(rec, label = label, source = MarkerSource.AUTO_PEAK)
            }
        }
    }

    internal fun handleWallDanmakuIncoming(slotIndex: Int, streamer: Streamer, item: DanmakuItem) {
        if (item.kind != DanmakuKind.CHAT && item.kind != DanmakuKind.SUPER_CHAT) return
        val cleanText = item.text.trim()
        if (cleanText.isEmpty()) return
        val filter = compiledWallFilter ?: run {
            val cfg = danmakuFilterOverride ?: MonitorHost.currentConfigOrNull()?.danmakuFilter
            if (cfg != null) DanmakuFilter.compile(cfg).also { compiledWallFilter = it } else null
        }
        if (filter != null && !filter.acceptsStatic(item)) return
        val keywords = alertKeywordsSnapshot
        val matched = if (keywords.isEmpty()) {
            null
        } else {
            keywords.firstOrNull { kw -> cleanText.contains(kw, ignoreCase = true) }
        }
        val shownName = RoomDirectory.entries.value[streamer.sessionKey]?.anchorName?.takeIf { it.isNotBlank() }
            ?: streamer.label
        val msg = MultiViewWallChatMessage(
            seqId = wallChatSeq.incrementAndGet(),
            slotIndex = slotIndex,
            streamerId = streamer.id,
            streamerName = shownName,
            platform = streamer.platform,
            user = item.user.trim().ifEmpty { "观众" },
            text = cleanText,
            isSuperChat = item.kind == DanmakuKind.SUPER_CHAT,
            matchedKeyword = matched,
            timestampMillis = System.currentTimeMillis(),
        )
        synchronized(wallChatLock) {
            if (wallChatRing.size >= MAX_WALL_CHAT_MESSAGES) wallChatRing.removeFirst()
            wallChatRing.addLast(msg)
            _wallChatMessages.value = wallChatRing.toList()
        }
        if (matched != null && slotIndex in 0 until MultiViewPrefs.MAX_SLOTS) {
            triggerSlotKeywordFlash(slotIndex, matched)
        }
    }

    private fun triggerSlotKeywordFlash(slotIndex: Int, keyword: String) {
        synchronized(slotCallbackLocks[slotIndex]) {
            slotKeywordAlertStates[slotIndex].value = keyword
            slotKeywordAlertJobs[slotIndex]?.cancel()
            slotKeywordAlertJobs[slotIndex] = scope.launch {
                kotlinx.coroutines.delay(5_000L)
                synchronized(slotCallbackLocks[slotIndex]) {
                    if (slotKeywordAlertStates[slotIndex].value == keyword) {
                        slotKeywordAlertStates[slotIndex].value = null
                    }
                }
            }
        }
    }

    internal fun notifySurgeForTest(slotIndex: Int, ratio: Float, nowMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (slotIndex in 0 until layout.slotCount) {
                val cur = runtimeBySlot[slotIndex] ?: MultiViewTilePlayer.TileRuntimeState(MultiViewTilePhase.PLAYING)
                runtimeBySlot[slotIndex] = cur.copy(
                    phase = MultiViewTilePhase.PLAYING,
                    danmakuSurgeRatio = ratio,
                    danmakuSurgeActive = true,
                )
            }
        }
        handleSlotSurge(slotIndex, playerRef = null, nowMillis = nowMillis)
        synchronized(lock) { publishUiStateLocked() }
    }

    /**
     * 单格休眠省流切换：休眠时彻底停止该格 FFmpeg 解码与网络拉流（0 CPU / 0 带宽），保留格位绑定；恢复时即时重连。
     */
    fun toggleSlotPaused(slotIndex: Int): Boolean? {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return null
            if (slotStreamerIds[slotIndex].isEmpty()) return null
            val nextPaused = slotIndex !in pausedSlots
            setSlotPausedLocked(slotIndex, nextPaused)
            return nextPaused
        }
    }

    fun setSlotPaused(slotIndex: Int, paused: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            if (slotStreamerIds[slotIndex].isEmpty()) return
            setSlotPausedLocked(slotIndex, paused)
        }
    }

    private fun setSlotPausedLocked(slotIndex: Int, paused: Boolean) {
        val changed = if (paused) pausedSlots.add(slotIndex) else pausedSlots.remove(slotIndex)
        if (!changed) return
        if (paused) {
            offlineSinceBySlot.remove(slotIndex)
        } else {
            terminalErrorStreamerBySlot.remove(slotIndex)
        }
        reconcileLocked()
    }

    fun setSoloMode(solo: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (soloMode == solo) return
            soloMode = solo
            if (!solo && multiListenSlots.isEmpty()) {
                multiListenSlots += soloSlotIndex
            }
            persistPrefsLocked()
            syncAllAudioLocked()
            publishUiStateLocked()
        }
    }

    fun toggleGlobalMute() {
        ensureStarted()
        synchronized(lock) {
            globalMuted = !globalMuted
            audioMixer.setGlobalMuted(globalMuted)
            persistPrefsLocked()
            syncAllAudioLocked()
            publishUiStateLocked()
        }
    }

    fun selectAudioSlot(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            selectedSlotIndex = slotIndex
            var muteChanged = false
            if (soloMode) {
                soloSlotIndex = slotIndex
                if (globalMuted) {
                    globalMuted = false
                    audioMixer.setGlobalMuted(false)
                    muteChanged = true
                }
            } else {
                if (slotIndex in multiListenSlots) {
                    multiListenSlots.remove(slotIndex)
                } else {
                    multiListenSlots.add(slotIndex)
                    if (globalMuted) {
                        globalMuted = false
                        audioMixer.setGlobalMuted(false)
                        muteChanged = true
                    }
                }
            }
            if (muteChanged) persistPrefsLocked()
            val sid = slotStreamerIds[slotIndex]
            latestStreamers.firstOrNull { it.id == sid }?.let { streamer ->
                ReplayController.setSelectedTarget(streamer.sessionKey)
            }
            syncAllAudioLocked()
            publishUiStateLocked()
        }
    }

    fun setSlotVolume(slotIndex: Int, volume: Float, persist: Boolean = true) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return
            tileVolumes[sid] = volume.coerceIn(0f, 1f)
            if (persist) persistPrefsLocked()
            syncSlotAudioLocked(slotIndex)
            publishUiStateLocked()
        }
    }

    fun adjustSlotVolumeBy(slotIndex: Int, delta: Float, unmuteOnRaise: Boolean = false): Float? {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return null
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return null
            val selectionChanged = selectedSlotIndex != slotIndex
            selectedSlotIndex = slotIndex
            val current = tileVolumes[sid] ?: 1f
            val next = (current + delta).coerceIn(0f, 1f)
            var unmuted = false
            if (unmuteOnRaise && delta > 0f) {
                if (globalMuted) {
                    globalMuted = false
                    audioMixer.setGlobalMuted(false)
                    unmuted = true
                }
                if (focusedSlotIndex == null) {
                    if (soloMode && soloSlotIndex != slotIndex) {
                        soloSlotIndex = slotIndex
                        unmuted = true
                    } else if (!soloMode && slotIndex !in multiListenSlots) {
                        multiListenSlots.add(slotIndex)
                        unmuted = true
                    }
                }
            }
            if (kotlin.math.abs(next - current) < 0.0005f && !unmuted && !selectionChanged) return next
            tileVolumes[sid] = next
            scheduleDebouncedPersistLocked()
            if (unmuted || (selectionChanged && !soloMode && multiListenDuckingEnabled)) {
                syncAllAudioLocked()
            } else {
                syncSlotAudioLocked(slotIndex)
            }
            publishUiStateLocked()
            return next
        }
    }

    private fun scheduleDebouncedPersistLocked() {
        pendingVolumePersistJob?.cancel()
        pendingVolumePersistJob = scope.launch {
            kotlinx.coroutines.delay(300L)
            synchronized(lock) {
                if (!shuttingDown) persistPrefsLocked()
            }
        }
    }

    private fun scheduleDebouncedLayoutPersistLocked() {
        pendingLayoutPersistJob?.cancel()
        pendingLayoutPersistJob = scope.launch {
            kotlinx.coroutines.delay(320L)
            synchronized(lock) {
                if (!shuttingDown) persistPrefsLocked()
            }
        }
    }

    fun commitSlotVolume() {
        ensureStarted()
        synchronized(lock) { persistPrefsLocked() }
    }

    fun toggleFocusSlot(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            focusedSlotIndex = if (focusedSlotIndex == slotIndex) null else slotIndex
            if (focusedSlotIndex != null) {
                soloSlotIndex = slotIndex
                selectedSlotIndex = slotIndex
                val sid = slotStreamerIds[slotIndex]
                latestStreamers.firstOrNull { it.id == sid }?.let { streamer ->
                    ReplayController.setSelectedTarget(streamer.sessionKey)
                }
            }
            reconcileLocked()
        }
    }

    fun clearFocusSlot() {
        synchronized(lock) {
            if (focusedSlotIndex == null) return
            focusedSlotIndex = null
            reconcileLocked()
        }
    }

    fun assignSlot(slotIndex: Int, streamerId: String?) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until MultiViewPrefs.MAX_SLOTS) return
            val clean = streamerId?.trim().orEmpty()
            if (clean.isNotEmpty()) {
                val existingIdx = slotStreamerIds.indexOf(clean)
                if (existingIdx in 0 until layout.slotCount && existingIdx != slotIndex) {
                    swapSlotMetadataLocked(slotIndex, existingIdx)
                } else {
                    if (existingIdx >= 0 && existingIdx != slotIndex) {
                        slotStreamerIds[existingIdx] = ""
                        runtimeBySlot.remove(existingIdx)
                        pausedSlots.remove(existingIdx)
                        offlineSinceBySlot.remove(existingIdx)
                    }
                    slotStreamerIds[slotIndex] = clean
                    runtimeBySlot.remove(slotIndex)
                    terminalErrorStreamerBySlot.remove(slotIndex)
                    pausedSlots.remove(slotIndex)
                    offlineSinceBySlot.remove(slotIndex)
                    if (clean in danmakuStreamerIds) {
                        danmakuEnabledSlots.add(slotIndex)
                    } else {
                        danmakuEnabledSlots.remove(slotIndex)
                    }
                    if (layout == MultiViewLayout.FREEFORM && slotIndex !in freeformRects) {
                        freeformRects[slotIndex] = defaultFreeformRectForSlot(slotIndex, freeformRects.size + 1)
                    }
                }
            } else {
                slotStreamerIds[slotIndex] = ""
                runtimeBySlot.remove(slotIndex)
                terminalErrorStreamerBySlot.remove(slotIndex)
                multiListenSlots.remove(slotIndex)
                danmakuEnabledSlots.remove(slotIndex)
                pausedSlots.remove(slotIndex)
                offlineSinceBySlot.remove(slotIndex)
                if (focusedSlotIndex == slotIndex) focusedSlotIndex = null
            }
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun assignFirstAvailableSlot(streamerId: String): MultiViewAssignResult? {
        ensureStarted()
        synchronized(lock) {
            val clean = streamerId.trim()
            if (clean.isEmpty()) return null
            val visibleRange = 0 until layout.slotCount
            val focus = focusedSlotIndex?.takeIf { it in visibleRange }
            val existing = slotStreamerIds.indexOf(clean)

            if (existing in visibleRange) {
                val woke = pausedSlots.remove(existing)
                terminalErrorStreamerBySlot.remove(existing)
                selectedSlotIndex = existing
                if (focus != null) {
                    focusedSlotIndex = existing
                    soloSlotIndex = existing
                    if (!soloMode) multiListenSlots.add(existing)
                    if (globalMuted) {
                        globalMuted = false
                        audioMixer.setGlobalMuted(false)
                        persistPrefsLocked()
                    }
                    latestStreamers.firstOrNull { it.id == clean }?.let { ReplayController.setSelectedTarget(it.sessionKey) }
                    reconcileLocked()
                    return MultiViewAssignResult(existing, MultiViewAssignAction.SWITCHED_EXISTING)
                }
                if (layout.supportsDirectorCut && directorCutMode && existing > 0) {
                    promoteSlotToHeroAndListenLocked(existing)
                    return MultiViewAssignResult(0, MultiViewAssignAction.PROMOTED_EXISTING)
                }
                soloSlotIndex = existing
                if (!soloMode) multiListenSlots.add(existing)
                var prefsDirty = false
                if (globalMuted) {
                    globalMuted = false
                    audioMixer.setGlobalMuted(false)
                    prefsDirty = true
                }
                latestStreamers.firstOrNull { it.id == clean }?.let { ReplayController.setSelectedTarget(it.sessionKey) }
                if (prefsDirty) persistPrefsLocked()
                if (woke) {
                    reconcileLocked()
                } else {
                    syncAllAudioLocked()
                    publishUiStateLocked()
                }
                return MultiViewAssignResult(existing, MultiViewAssignAction.SWITCHED_EXISTING)
            }

            val emptyIdx = visibleRange.firstOrNull { slotStreamerIds[it].isEmpty() }
            val targetIdx: Int
            val action: MultiViewAssignAction
            if (emptyIdx != null) {
                targetIdx = emptyIdx
                action = MultiViewAssignAction.FILLED_EMPTY
            } else {
                // 所有格位已满时直接替换当前正在观看/发声的格位，避免弹窗打断切台体验
                targetIdx = when {
                    focus != null -> focus
                    layout == MultiViewLayout.SINGLE || (layout.supportsDirectorCut && directorCutMode) -> 0
                    !soloMode && soloSlotIndex !in multiListenSlots ->
                        multiListenSlots.firstOrNull { it in visibleRange } ?: soloSlotIndex.coerceIn(0, layout.slotCount - 1)
                    else -> soloSlotIndex.coerceIn(0, layout.slotCount - 1)
                }
                action = MultiViewAssignAction.REPLACED_CURRENT
            }

            if (existing >= 0 && existing != targetIdx) {
                slotStreamerIds[existing] = ""
                runtimeBySlot.remove(existing)
                terminalErrorStreamerBySlot.remove(existing)
                pausedSlots.remove(existing)
                offlineSinceBySlot.remove(existing)
            }
            slotStreamerIds[targetIdx] = clean
            runtimeBySlot.remove(targetIdx)
            terminalErrorStreamerBySlot.remove(targetIdx)
            pausedSlots.remove(targetIdx)
            offlineSinceBySlot.remove(targetIdx)
            if (clean in danmakuStreamerIds) {
                danmakuEnabledSlots.add(targetIdx)
            } else {
                danmakuEnabledSlots.remove(targetIdx)
            }
            if (layout == MultiViewLayout.FREEFORM && targetIdx !in freeformRects) {
                freeformRects[targetIdx] = defaultFreeformRectForSlot(targetIdx, freeformRects.size + 1)
            }
            soloSlotIndex = targetIdx
            selectedSlotIndex = targetIdx
            if (!soloMode) multiListenSlots.add(targetIdx)
            if (focus != null) focusedSlotIndex = targetIdx
            if (globalMuted) {
                globalMuted = false
                audioMixer.setGlobalMuted(false)
            }
            latestStreamers.firstOrNull { it.id == clean }?.let { ReplayController.setSelectedTarget(it.sessionKey) }
            persistPrefsLocked()
            reconcileLocked()
            return MultiViewAssignResult(targetIdx, action)
        }
    }

    fun swapSlots(indexA: Int, indexB: Int) {
        ensureStarted()
        synchronized(lock) {
            if (indexA == indexB || indexA !in 0 until layout.slotCount || indexB !in 0 until layout.slotCount) return
            swapSlotMetadataLocked(indexA, indexB)
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    private fun swapSlotMetadataLocked(a: Int, b: Int) {
        val tmpId = slotStreamerIds[a]
        slotStreamerIds[a] = slotStreamerIds[b]
        slotStreamerIds[b] = tmpId

        if (soloSlotIndex == a) soloSlotIndex = b
        else if (soloSlotIndex == b) soloSlotIndex = a

        if (focusedSlotIndex == a) focusedSlotIndex = b
        else if (focusedSlotIndex == b) focusedSlotIndex = a

        val aMulti = a in multiListenSlots
        val bMulti = b in multiListenSlots
        if (aMulti != bMulti) {
            if (bMulti) multiListenSlots.add(a) else multiListenSlots.remove(a)
            if (aMulti) multiListenSlots.add(b) else multiListenSlots.remove(b)
        }

        val aDm = a in danmakuEnabledSlots
        val bDm = b in danmakuEnabledSlots
        if (aDm != bDm) {
            if (bDm) danmakuEnabledSlots.add(a) else danmakuEnabledSlots.remove(a)
            if (aDm) danmakuEnabledSlots.add(b) else danmakuEnabledSlots.remove(b)
        }

        val aPaused = a in pausedSlots
        val bPaused = b in pausedSlots
        if (aPaused != bPaused) {
            if (bPaused) pausedSlots.add(a) else pausedSlots.remove(a)
            if (aPaused) pausedSlots.add(b) else pausedSlots.remove(b)
        }

        val offA = offlineSinceBySlot.remove(a)
        val offB = offlineSinceBySlot.remove(b)
        if (offB != null) offlineSinceBySlot[a] = offB
        if (offA != null) offlineSinceBySlot[b] = offA

        val rA = runtimeBySlot.remove(a)
        val rB = runtimeBySlot.remove(b)
        if (rB != null) runtimeBySlot[a] = rB
        if (rA != null) runtimeBySlot[b] = rA

        val errA = terminalErrorStreamerBySlot.remove(a)
        val errB = terminalErrorStreamerBySlot.remove(b)
        if (errB != null) terminalErrorStreamerBySlot[a] = errB
        if (errA != null) terminalErrorStreamerBySlot[b] = errA

        if (selectedSlotIndex == a) selectedSlotIndex = b
        else if (selectedSlotIndex == b) selectedSlotIndex = a
    }

    fun fillLiveStreamers(): Int {
        ensureStarted()
        synchronized(lock) {
            val liveIds = liveStreamerIdsLocked()
            val updated = fillEmptySlotsWithLive(slotStreamerIds, layout.slotCount, liveIds)
            var added = 0
            for (i in 0 until layout.slotCount) {
                if (slotStreamerIds[i].isEmpty() && updated[i].isNotEmpty()) added++
                slotStreamerIds[i] = updated[i]
            }
            if (added > 0) {
                persistPrefsLocked()
                reconcileLocked()
            }
            return added
        }
    }

    fun clearAllSlots() {
        clearAllSlotsWithUndo()
    }

    fun clearAllSlotsWithUndo(): MultiViewClearSnapshot? {
        ensureStarted()
        synchronized(lock) {
            if (slotStreamerIds.all { it.isEmpty() }) return null
            val snapshot = MultiViewClearSnapshot(
                slotStreamerIds = slotStreamerIds.toList(),
                soloSlotIndex = soloSlotIndex,
                selectedSlotIndex = selectedSlotIndex,
                focusedSlotIndex = focusedSlotIndex,
                multiListenSlots = multiListenSlots.toSet(),
                danmakuEnabledSlots = danmakuEnabledSlots.toSet(),
                pausedSlots = pausedSlots.toSet(),
            )
            for (i in slotStreamerIds.indices) slotStreamerIds[i] = ""
            focusedSlotIndex = null
            multiListenSlots.clear()
            danmakuEnabledSlots.clear()
            pausedSlots.clear()
            offlineSinceBySlot.clear()
            terminalErrorStreamerBySlot.clear()
            runtimeBySlot.clear()
            persistPrefsLocked()
            reconcileLocked()
            return snapshot
        }
    }

    fun restoreClearedSlots(snapshot: MultiViewClearSnapshot) {
        ensureStarted()
        synchronized(lock) {
            for (i in slotStreamerIds.indices) {
                slotStreamerIds[i] = snapshot.slotStreamerIds.getOrNull(i).orEmpty()
            }
            soloSlotIndex = snapshot.soloSlotIndex.coerceIn(0, layout.slotCount - 1)
            selectedSlotIndex = snapshot.selectedSlotIndex.coerceIn(0, layout.slotCount - 1)
            focusedSlotIndex = snapshot.focusedSlotIndex?.takeIf { it in 0 until layout.slotCount && slotStreamerIds[it].isNotEmpty() }
            multiListenSlots.clear()
            multiListenSlots.addAll(snapshot.multiListenSlots.filter { it in 0 until layout.slotCount })
            danmakuEnabledSlots.clear()
            danmakuEnabledSlots.addAll(snapshot.danmakuEnabledSlots.filter { it in 0 until layout.slotCount })
            pausedSlots.clear()
            pausedSlots.addAll(snapshot.pausedSlots.filter { it in 0 until layout.slotCount })
            terminalErrorStreamerBySlot.clear()
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun toggleSlotDanmaku(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() }
            val enable = if (slotIndex in danmakuEnabledSlots) {
                danmakuEnabledSlots.remove(slotIndex)
                if (sid != null) danmakuStreamerIds.remove(sid)
                false
            } else {
                danmakuEnabledSlots.add(slotIndex)
                if (sid != null) danmakuStreamerIds.add(sid)
                true
            }
            activeTiles[slotIndex]?.player?.setDanmaku(enable)
            persistPrefsLocked()
            publishUiStateLocked()
        }
    }

    fun refreshSlot(slotIndex: Int) {
        ensureStarted()
        val sid = synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            pausedSlots.remove(slotIndex)
            offlineSinceBySlot.remove(slotIndex)
            terminalErrorStreamerBySlot.remove(slotIndex)
            stopTileLocked(slotIndex)
            slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() }
        }
        if (sid != null) {
            runCatching { MonitorHost.checkNow(sid) }
        }
        synchronized(lock) { reconcileLocked() }
    }

    fun shutdownAndAwait(timeoutMillis: Long = 2_000L) {
        val hadPendingVolumePersist = synchronized(lock) {
            val dirty = pendingVolumePersistJob?.isActive == true || pendingLayoutPersistJob?.isActive == true
            pendingVolumePersistJob?.cancel()
            pendingVolumePersistJob = null
            pendingLayoutPersistJob?.cancel()
            pendingLayoutPersistJob = null
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            standbyStopJob?.cancel()
            standbyStopJob = null
            pendingDockToMain = false
            dockFallbackJob?.cancel()
            dockFallbackJob = null
            if (dirty) persistPrefsLocked()
            shuttingDown = true
            screenVisible = false
            poppedOut = false
            pipMode = false
            pipClickThrough = false
            observerJob?.cancel()
            observerJob = null
            stopAllTilesLocked()
            timerPrecisionLease?.close()
            timerPrecisionLease = null
            if (relayListenerRegistered) {
                relayListenerRegistered = false
                LiveFlvRelayHub.removeReadyListener(relayReadyListener)
            }
            publishUiStateLocked()
            dirty
        }
        if (hadPendingVolumePersist) AppLog.i(TAG, "监控室退出前已落盘滚轮音量改动")
        audioMixer.setOutputActive(false)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceAtLeast(100L))
        val snapshot = inFlightCleanups.toList()
        for (future in snapshot) {
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0L) {
                AppLog.w(TAG, "监控室退出清理等待超时（仍有任务在途）")
                break
            }
            runCatching { future.get(remainingNanos, TimeUnit.NANOSECONDS) }
                .onFailure { AppLog.w(TAG, "监控室清理任务等待异常：${it.message}") }
        }
        // 等所有解码与 PCM 线程完全收尾后再次兜底关停声卡，杜绝 TOCTOU 残留
        audioMixer.stopOutput()
    }

    private fun onHostSnapshot(streamers: List<Streamer>, statuses: Map<String, RoomStatus>, ffmpegPath: String) {
        synchronized(lock) {
            if (shuttingDown) return
            latestStreamers = streamers
            latestStatuses = statuses
            latestFfmpegPath = ffmpegPath

            val validIds = streamers.mapTo(HashSet()) { it.id }
            var prefsMutated = false
            for (i in slotStreamerIds.indices) {
                if (slotStreamerIds[i].isNotEmpty() && slotStreamerIds[i] !in validIds) {
                    slotStreamerIds[i] = ""
                    runtimeBySlot.remove(i)
                    pausedSlots.remove(i)
                    offlineSinceBySlot.remove(i)
                    prefsMutated = true
                }
            }
            if (tileVolumes.keys.retainAll(validIds)) prefsMutated = true
            if (tileScaleOverrides.keys.retainAll(validIds)) prefsMutated = true
            if (tileVisualTransforms.keys.retainAll(validIds)) prefsMutated = true
            if (tileQualityPresetOverrides.keys.retainAll(validIds)) prefsMutated = true
            if (tileStreamQualityOverrides.keys.retainAll(validIds)) prefsMutated = true
            if (danmakuStreamerIds.retainAll(validIds)) prefsMutated = true
            if (tileDanmakuModeOverrides.keys.retainAll(validIds)) prefsMutated = true
            val now = System.currentTimeMillis()
            if (isActiveLocked()) {
                updateOfflineTimersLocked(now)
                if (autoFillLive && applyAutoFillLocked()) prefsMutated = true
                if (autoReplaceOffline && applyAutoReplaceOfflineLocked(now)) prefsMutated = true
            }
            if (prefsMutated) persistPrefsLocked()
            reconcileLocked()
        }
    }

    private fun isKnownOfflineLocked(streamerId: String): Boolean {
        val status = latestStatuses[streamerId] ?: return false
        return (status.phase == MonitorPhase.WAITING && status.lastCheckAtMillis > 0L) ||
            status.phase == MonitorPhase.DEAD
    }

    private fun isCheckingTransientLocked(streamerId: String): Boolean =
        latestStatuses[streamerId]?.phase == MonitorPhase.CHECKING

    private fun updateOfflineTimersLocked(nowMillis: Long) {
        if (!autoReplaceOffline) {
            offlineSinceBySlot.clear()
            return
        }
        val visibleSlots = 0 until layout.slotCount
        offlineSinceBySlot.keys.retainAll { it in visibleSlots }
        val focus = focusedSlotIndex?.takeIf { it in visibleSlots }
        for (i in visibleSlots) {
            val sid = slotStreamerIds[i]
            if (sid.isEmpty() || i == focus || i in pausedSlots) {
                offlineSinceBySlot.remove(i)
            } else if (isKnownOfflineLocked(sid)) {
                offlineSinceBySlot.putIfAbsent(i, nowMillis)
            } else if (isCheckingTransientLocked(sid)) {
                // 轮询期间瞬态进入 CHECKING：保留已有下播计时不清零，避免轮询间隔 <= 25s 时计时反复归零
            } else {
                offlineSinceBySlot.remove(i)
            }
        }
    }

    private fun clearHiddenDuplicateLocked(streamerId: String) {
        if (streamerId.isEmpty()) return
        for (h in layout.slotCount until MultiViewPrefs.MAX_SLOTS) {
            if (slotStreamerIds[h] == streamerId) {
                slotStreamerIds[h] = ""
                runtimeBySlot.remove(h)
                pausedSlots.remove(h)
                offlineSinceBySlot.remove(h)
            }
        }
    }

    private fun applyAutoReplaceOfflineLocked(
        nowMillis: Long,
        graceMillis: Long = OFFLINE_REPLACE_GRACE_MS,
    ): Boolean {
        val visibleSlots = 0 until layout.slotCount
        val focus = focusedSlotIndex?.takeIf { it in visibleSlots }
        val eligible = HashSet<Int>()
        for (i in visibleSlots) {
            if (i == focus || i in pausedSlots) continue
            val sid = slotStreamerIds[i]
            if (sid.isEmpty() || !isKnownOfflineLocked(sid)) continue
            val since = offlineSinceBySlot[i] ?: continue
            if (nowMillis - since >= graceMillis) {
                eligible += i
            }
        }
        if (eligible.isEmpty()) return false
        val updated = replaceOfflineSlotsWithLive(slotStreamerIds, layout.slotCount, eligible, liveStreamerIdsLocked())
        var changed = false
        for (i in visibleSlots) {
            val nextId = updated[i]
            if (slotStreamerIds[i] != nextId) {
                clearHiddenDuplicateLocked(nextId)
                slotStreamerIds[i] = nextId
                runtimeBySlot.remove(i)
                offlineSinceBySlot.remove(i)
                changed = true
                if (i == soloSlotIndex) {
                    latestStreamers.firstOrNull { it.id == nextId }?.let { streamer ->
                        ReplayController.setSelectedTarget(streamer.sessionKey)
                    }
                }
            }
        }
        return changed
    }

    private fun ensureOfflineSweepJobLocked() {
        val shouldRun = isActiveLocked() && autoReplaceOffline && offlineSinceBySlot.isNotEmpty()
        if (!shouldRun) {
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            return
        }
        if (offlineSweepJob?.isActive == true) return
        offlineSweepJob = scope.launch {
            val me = coroutineContext[Job]
            while (isActive) {
                kotlinx.coroutines.delay(OFFLINE_SWEEP_INTERVAL_MS)
                synchronized(lock) {
                    if (!isActive || offlineSweepJob !== me) return@launch
                    if (!isActiveLocked() || !autoReplaceOffline) {
                        offlineSweepJob = null
                        return@launch
                    }
                    val now = System.currentTimeMillis()
                    updateOfflineTimersLocked(now)
                    if (applyAutoReplaceOfflineLocked(now)) {
                        persistPrefsLocked()
                        reconcileLocked()
                    } else if (offlineSinceBySlot.isEmpty()) {
                        offlineSweepJob = null
                        return@launch
                    }
                }
            }
        }
    }

    internal fun setSnapshotAndEvaluateOfflineForTest(
        streamers: List<Streamer>,
        statuses: Map<String, RoomStatus>,
        nowMillis: Long,
        graceMillis: Long = OFFLINE_REPLACE_GRACE_MS,
    ): Boolean = synchronized(lock) {
        latestStreamers = streamers
        latestStatuses = statuses
        updateOfflineTimersLocked(nowMillis)
        val replaced = if (autoReplaceOffline) applyAutoReplaceOfflineLocked(nowMillis, graceMillis) else false
        publishUiStateLocked()
        replaced
    }

    private fun applyAutoFillLocked(): Boolean {
        val updated = fillEmptySlotsWithLive(slotStreamerIds, layout.slotCount, liveStreamerIdsLocked())
        var changed = false
        for (i in 0 until layout.slotCount) {
            val nextId = updated[i]
            if (slotStreamerIds[i] != nextId) {
                clearHiddenDuplicateLocked(nextId)
                slotStreamerIds[i] = nextId
                changed = true
                if (i == soloSlotIndex) {
                    latestStreamers.firstOrNull { it.id == nextId }?.let { streamer ->
                        ReplayController.setSelectedTarget(streamer.sessionKey)
                    }
                }
            }
        }
        return changed
    }

    private fun liveStreamerIdsLocked(): List<String> =
        latestStreamers.filter { isStreamerLiveLocked(it.id) }.map { it.id }

    private fun isStreamerLiveLocked(streamerId: String): Boolean {
        val status = latestStatuses[streamerId] ?: return false
        return status.phase == MonitorPhase.RECORDING ||
            status.phase == MonitorPhase.REPLAY_BUFFERING ||
            status.phase == MonitorPhase.WATCH_ONLY ||
            status.phase == MonitorPhase.QUEUED ||
            status.phase == MonitorPhase.SKIPPED
    }

    private fun effectiveScaleModeLocked(streamerId: String?): MultiViewScaleMode =
        streamerId?.let { tileScaleOverrides[it] } ?: scaleMode

    private fun effectiveQualityPresetLocked(streamerId: String?): MultiViewQualityPreset =
        streamerId?.let { tileQualityPresetOverrides[it] } ?: qualityPreset

    private fun effectiveFreeformAreaLocked(slotIndex: Int): Float? {
        if (layout != MultiViewLayout.FREEFORM) return null
        val rect = freeformRects[slotIndex] ?: defaultFreeformRectForSlot(slotIndex, 4)
        return (rect.width * rect.height).coerceIn(0.02f, 1f)
    }

    private fun defaultFreeformRectForSlot(slotIndex: Int, totalCount: Int): MultiViewWindowRect {
        val count = totalCount.coerceIn(1, MultiViewPrefs.MAX_SLOTS)
        val cols = when {
            count <= 1 -> 1
            count <= 4 -> 2
            else -> 3
        }
        val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
        val gap = 0.012f
        val cellW = ((1f - gap * (cols + 1)) / cols).coerceIn(MultiViewWindowRect.MIN_SIZE, 1f)
        val cellH = ((1f - gap * (rows + 1)) / rows).coerceIn(MultiViewWindowRect.MIN_SIZE, 1f)
        val r = (slotIndex / cols).coerceAtMost(rows - 1)
        val c = slotIndex % cols
        val x = gap + c * (cellW + gap)
        val y = gap + r * (cellH + gap)
        return MultiViewWindowRect(x, y, cellW, cellH, zIndex = slotIndex).sanitized()
    }

    private fun ensureFreeformRectsLocked() {
        val activeSlots = (0 until MultiViewPrefs.MAX_SLOTS).filter { slotStreamerIds[it].isNotEmpty() }
        val baseCount = activeSlots.size.coerceAtLeast(4)
        for (slot in 0 until MultiViewPrefs.MAX_SLOTS) {
            if (slot !in freeformRects) {
                freeformRects[slot] = defaultFreeformRectForSlot(slot, baseCount)
            }
        }
    }

    private fun syncDanmakuSlotsFromStreamersLocked() {
        danmakuEnabledSlots.retainAll { it in 0 until layout.slotCount }
        for (i in 0 until layout.slotCount) {
            val sid = slotStreamerIds[i]
            if (sid.isNotEmpty() && sid in danmakuStreamerIds) {
                danmakuEnabledSlots.add(i)
            }
        }
    }

    private fun isActiveLocked(): Boolean = !shuttingDown && (screenVisible || poppedOut || pipMode)

    private fun withSlotCallbackLocksLocked(sortedIndices: List<Int>, pos: Int = 0, block: () -> Unit) {
        if (pos >= sortedIndices.size) {
            block()
            return
        }
        synchronized(slotCallbackLocks[sortedIndices[pos]]) {
            withSlotCallbackLocksLocked(sortedIndices, pos + 1, block)
        }
    }

    private data class PlannedReuse(
        val fromSlot: Int,
        val entry: ActiveTileEntry,
        val suspended: Boolean,
        val newSpec: MultiViewRenderSpec,
        val newScale: MultiViewScaleMode,
        val newPreviewQ: Int,
        val newStreamQualityOverride: Int?,
        val newQualityPreset: MultiViewQualityPreset,
    )

    private data class PlannedNew(
        val slotIdx: Int,
        val streamer: Streamer,
        val spec: MultiViewRenderSpec,
        val scale: MultiViewScaleMode,
        val previewQ: Int,
        val streamQualityOverride: Int?,
        val effectivePreset: MultiViewQualityPreset,
    )

    private fun reconcileLocked() {
        val active = isActiveLocked()
        if (!active) {
            offlineSinceBySlot.clear()
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            if (shuttingDown) {
                audioMixer.setOutputActive(false)
            } else {
                // 切离页签时绝不在 EDT 同步阻塞等 350ms 声卡线程退出
                audioMixer.stopOutputAsync(::submitCleanup)
            }
            timerPrecisionLease?.close()
            timerPrecisionLease = null
            if (relayListenerRegistered) {
                relayListenerRegistered = false
                LiveFlvRelayHub.removeReadyListener(relayReadyListener)
            }

            if (shuttingDown || activeTiles.isEmpty()) {
                standbyStopJob?.cancel()
                standbyStopJob = null
                stopAllTilesLocked()
                publishUiStateLocked()
                return
            }

            // 切离监控室页签时：立刻清理 FFmpeg 回退进程与失效/暂停/下播格，并将存活的 libmpv 格转入静音+零光栅化 15s 热待机，
            // 15 秒内切回监控室瞬间恢复零重加载，超时后自动释放连接与内存。
            val validVisibleSlots = 0 until layout.slotCount
            activeTiles.entries.toList().forEach { (slotIdx, entry) ->
                val invalidNow = slotIdx !in validVisibleSlots ||
                    slotStreamerIds[slotIdx] != entry.streamerId ||
                    slotIdx in pausedSlots ||
                    isKnownOfflineLocked(entry.streamerId)
                if (invalidNow || !entry.player.isRunning || !entry.player.supportsLiveEngineReuse) {
                    stopTileLocked(slotIdx)
                } else {
                    entry.player.setAudio(enabled = false, volume = tileVolumes[entry.streamerId] ?: 1f)
                    entry.player.setRenderSuspended(true)
                }
            }
            if (activeTiles.isEmpty()) {
                standbyStopJob?.cancel()
                standbyStopJob = null
            } else if (standbyStopJob?.isActive != true) {
                standbyStopJob = scope.launch {
                    val me = coroutineContext[Job]
                    kotlinx.coroutines.delay(TAB_STANDBY_GRACE_MS)
                    synchronized(lock) {
                        if (standbyStopJob !== me) return@launch
                        standbyStopJob = null
                        if (!isActiveLocked()) {
                            stopAllTilesLocked()
                            publishUiStateLocked()
                        }
                    }
                }
            }
            publishUiStateLocked()
            return
        }

        standbyStopJob?.cancel()
        standbyStopJob = null
        if (!relayListenerRegistered) {
            relayListenerRegistered = true
            LiveFlvRelayHub.addReadyListener(relayReadyListener)
        }
        audioMixer.setOutputActive(true)
        audioMixer.setGlobalMuted(globalMuted)
        val streamerById = latestStreamers.associateBy { it.id }
        val ffmpegBin = FFmpegEngine.resolveFfmpegPath(latestFfmpegPath)
        val visibleSlots = 0 until layout.slotCount
        val focus = focusedSlotIndex?.takeIf { it in visibleSlots }

        val oldEntriesBySlot = LinkedHashMap(activeTiles)
        val reusablePool = LinkedHashMap<String, Pair<Int, ActiveTileEntry>>()
        for ((oldSlot, entry) in oldEntriesBySlot) {
            if (entry.player.isRunning) {
                reusablePool.putIfAbsent(entry.streamerId, oldSlot to entry)
            }
        }

        val plannedReuse = LinkedHashMap<Int, PlannedReuse>()
        val plannedNew = ArrayList<PlannedNew>()

        for (slotIdx in visibleSlots) {
            val sid = slotStreamerIds[slotIdx]
            val streamer = if (sid.isNotEmpty()) streamerById[sid] else null
            if (streamer == null) {
                runtimeBySlot.remove(slotIdx)
                terminalErrorStreamerBySlot.remove(slotIdx)
                continue
            }

            if (slotIdx in pausedSlots) {
                runtimeBySlot[slotIdx] = MultiViewTilePlayer.TileRuntimeState(MultiViewTilePhase.PAUSED)
                continue
            }

            if (isKnownOfflineLocked(sid)) {
                terminalErrorStreamerBySlot.remove(slotIdx)
                runtimeBySlot[slotIdx] = MultiViewTilePlayer.TileRuntimeState(MultiViewTilePhase.OFFLINE)
                continue
            }

            // 终态错误守卫：避免连续 6 次彻底失败后，下一次后台房间轮询强行拉起死循环重连
            if (terminalErrorStreamerBySlot[slotIdx] == sid) {
                val prevRuntime = runtimeBySlot[slotIdx]
                if (prevRuntime == null || prevRuntime.phase != MultiViewTilePhase.ERROR) {
                    runtimeBySlot[slotIdx] = MultiViewTilePlayer.TileRuntimeState(MultiViewTilePhase.ERROR)
                }
                continue
            }

            val isFocusedTile = focus == slotIdx
            val isHiddenByFocus = focus != null && slotIdx != focus
            val effectivePreset = effectiveQualityPresetLocked(sid)
            val streamQualityOverride = tileStreamQualityOverrides[sid]?.takeIf { it != QUALITY_AUTO }
            val freeformArea = effectiveFreeformAreaLocked(slotIdx)
            val spec = computeTileRenderSpec(
                layout = layout,
                slotIndex = slotIdx,
                qualityPreset = effectivePreset,
                isFocused = isFocusedTile,
                freeformAreaFraction = freeformArea,
            )
            val tileScale = effectiveScaleModeLocked(sid)
            val previewQ = pickPreviewQualityCode(
                platform = streamer.platform,
                isHeroOrFocused = isFocusedTile ||
                    (slotIdx == 0 && layout.hasHeroSlot) ||
                    (layout == MultiViewLayout.FREEFORM && (freeformArea ?: 0f) >= 0.42f),
                qualityPreset = effectivePreset,
                streamQualityOverride = streamQualityOverride,
            )

            val reusable = reusablePool[sid]
            val qualityCompatible = reusable != null &&
                reusable.second.qualityPreset == effectivePreset &&
                reusable.second.streamQualityOverride == streamQualityOverride
            if (isHiddenByFocus) {
                // 单格聚焦期间：已连上的 libmpv 其余格保持静音+零光栅化保活，退出聚焦瞬间恢复零重加载
                if (qualityCompatible && reusable!!.second.player.supportsLiveEngineReuse) {
                    reusablePool.remove(sid)
                    plannedReuse[slotIdx] = PlannedReuse(
                        fromSlot = reusable.first,
                        entry = reusable.second,
                        suspended = true,
                        newSpec = reusable.second.renderSpec,
                        newScale = reusable.second.scaleMode,
                        newPreviewQ = reusable.second.previewQualityCode,
                        newStreamQualityOverride = reusable.second.streamQualityOverride,
                        newQualityPreset = reusable.second.qualityPreset,
                    )
                }
                continue
            }

            if (qualityCompatible) {
                val prevEntry = reusable!!.second
                val specOk = prevEntry.renderSpec == spec || prevEntry.player.tryUpdateRenderSpecLive(spec)
                val scaleOk = specOk && (prevEntry.scaleMode == tileScale || prevEntry.player.tryUpdateScaleModeLive(tileScale))
                if (specOk && scaleOk) {
                    reusablePool.remove(sid)
                    plannedReuse[slotIdx] = PlannedReuse(
                        fromSlot = reusable.first,
                        entry = prevEntry,
                        suspended = false,
                        newSpec = spec,
                        newScale = tileScale,
                        newPreviewQ = previewQ,
                        newStreamQualityOverride = streamQualityOverride,
                        newQualityPreset = effectivePreset,
                    )
                    continue
                }
            }

            plannedNew += PlannedNew(
                slotIdx = slotIdx,
                streamer = streamer,
                spec = spec,
                scale = tileScale,
                previewQ = previewQ,
                streamQualityOverride = streamQualityOverride,
                effectivePreset = effectivePreset,
            )
        }

        val reusedPlayers = plannedReuse.values.map { it.entry.player }
        val playersToStop = oldEntriesBySlot.values
            .filter { old -> reusedPlayers.none { it === old.player } }
            .map { it.player }

        val touchedSlots = (
            oldEntriesBySlot.keys +
                plannedReuse.keys +
                plannedNew.map { it.slotIdx }
            ).distinct().sorted()

        if (touchedSlots.isNotEmpty()) {
            withSlotCallbackLocksLocked(touchedSlots) {
                val snapFrames = HashMap<Int, ManagedSkiaFrame?>()
                val snapAudioBits = HashMap<Int, Int>()
                val snapHealth = HashMap<Int, MultiViewStreamHealth?>()
                val snapDanmaku = HashMap<Int, List<MultiViewLiveDanmaku>>()
                val snapDanmakuEvents = HashMap<Int, List<MultiViewLiveDanmakuEvent>>()
                for (reuse in plannedReuse.values) {
                    val f = reuse.fromSlot
                    if (f !in snapFrames) {
                        snapFrames[f] = stagedFrames[f].get() ?: slotFrameStates[f].value
                        snapAudioBits[f] = stagedAudioLevelBits[f].get()
                        snapHealth[f] = slotHealthStates[f].value
                        snapDanmaku[f] = slotDanmakuStates[f].value
                        snapDanmakuEvents[f] = slotDanmakuEventStates[f].value
                    }
                }

                for (idx in touchedSlots) {
                    if (idx !in plannedReuse) {
                        slotActivePlayerRefs[idx].set(null)
                        stagedFrames[idx].set(null)
                        stagedAudioLevelBits[idx].set(0)
                        slotDirtyMask.getAndUpdate { it and (1 shl idx).inv() }
                        slotFrameStates[idx].value = null
                        slotAudioLevelStates[idx].floatValue = 0f
                        slotHealthStates[idx].value = null
                        slotKeywordAlertJobs[idx]?.cancel()
                        slotKeywordAlertJobs[idx] = null
                        slotKeywordAlertStates[idx].value = null
                        slotDanmakuStates[idx].value = emptyList()
                        slotDanmakuEventStates[idx].value = emptyList()
                    }
                }

                for ((slotIdx, reuse) in plannedReuse) {
                    val p = reuse.entry.player
                    if (reuse.fromSlot != slotIdx) {
                        p.rebindSlot(slotIdx)
                        val migratedFrame = snapFrames[reuse.fromSlot]
                        val migratedBits = snapAudioBits[reuse.fromSlot] ?: 0
                        val migratedHealth = snapHealth[reuse.fromSlot]
                        val migratedDm = snapDanmaku[reuse.fromSlot].orEmpty()
                        val migratedEvents = snapDanmakuEvents[reuse.fromSlot].orEmpty()
                        slotActivePlayerRefs[slotIdx].set(p)
                        stagedFrames[slotIdx].set(migratedFrame)
                        stagedAudioLevelBits[slotIdx].set(migratedBits)
                        slotDirtyMask.getAndUpdate { it and (1 shl slotIdx).inv() }
                        slotFrameStates[slotIdx].value = migratedFrame
                        slotAudioLevelStates[slotIdx].floatValue = Float.fromBits(migratedBits)
                        slotHealthStates[slotIdx].value = migratedHealth
                        slotDanmakuStates[slotIdx].value = migratedDm
                        slotDanmakuEventStates[slotIdx].value = migratedEvents
                    } else {
                        slotActivePlayerRefs[slotIdx].set(p)
                    }
                }
            }
        }

        playersToStop.forEach { it.stopAsync() }

        activeTiles.clear()
        for ((slotIdx, reuse) in plannedReuse) {
            activeTiles[slotIdx] = reuse.entry.copy(
                renderSpec = reuse.newSpec,
                scaleMode = reuse.newScale,
                previewQualityCode = reuse.newPreviewQ,
                streamQualityOverride = reuse.newStreamQualityOverride,
                qualityPreset = reuse.newQualityPreset,
            )
            runtimeBySlot[slotIdx] = reuse.entry.player.currentRuntimeState()
            reuse.entry.player.setRenderSuspended(reuse.suspended)
            reuse.entry.player.setAutoCatchUp(autoCatchUpLatency)
            reuse.entry.player.setAudioNormalize(audioNormalizeEnabled)
            reuse.entry.player.setDanmaku(slotIdx in danmakuEnabledSlots)
        }

        for (i in 0 until MultiViewPrefs.MAX_SLOTS) {
            if (i !in activeTiles && plannedNew.none { it.slotIdx == i }) {
                audioMixer.clearChannel(i)
                val keepPhase = runtimeBySlot[i]?.phase
                if (i !in visibleSlots || (keepPhase != MultiViewTilePhase.PAUSED && keepPhase != MultiViewTilePhase.OFFLINE && keepPhase != MultiViewTilePhase.ERROR)) {
                    runtimeBySlot.remove(i)
                }
            }
        }
        // FFmpeg 回退模式下清空即将新建与刚发生跨槽迁移槽位的旧 PCM 队列，杜绝串声或残留音频
        for (item in plannedNew) {
            audioMixer.clearChannel(item.slotIdx)
        }
        for ((slotIdx, reuse) in plannedReuse) {
            if (reuse.fromSlot != slotIdx) {
                audioMixer.clearChannel(slotIdx)
            }
        }

        syncAllAudioLocked()

        var startedCountInRound = 0
        for (item in plannedNew) {
            val slotIdx = item.slotIdx
            lateinit var playerRef: MultiViewTilePlayer
            val player = MultiViewTilePlayer(
                slotIndex = slotIdx,
                streamer = item.streamer,
                ffmpegPath = ffmpegBin,
                renderSpec = item.spec,
                scaleMode = item.scale,
                previewQualityCode = item.previewQ,
                bypassLocalRelay = item.streamQualityOverride != null,
                audioMixer = audioMixer,
                scope = scope,
                submitCleanup = ::submitCleanup,
                onFrame = { frame ->
                    val idx = playerRef.slotIndex
                    synchronized(slotCallbackLocks[idx]) {
                        if (slotActivePlayerRefs[idx].get() === playerRef) {
                            stagedFrames[idx].set(frame)
                            if (activeUiPumpCount.get() > 0 && frame != null) {
                                slotDirtyMask.getAndUpdate { it or (1 shl idx) }
                                frameWakeSignal.trySend(Unit)
                            } else {
                                slotFrameStates[idx].value = frame
                            }
                        }
                    }
                },
                onAudioLevel = { lvl ->
                    val idx = playerRef.slotIndex
                    synchronized(slotCallbackLocks[idx]) {
                        if (slotActivePlayerRefs[idx].get() === playerRef) {
                            val nextBits = lvl.toRawBits()
                            val prevBits = stagedAudioLevelBits[idx].getAndSet(nextBits)
                            if (activeUiPumpCount.get() > 0) {
                                slotDirtyMask.getAndUpdate { it or (1 shl idx) }
                                val silenceDrop = lvl <= 0f && prevBits != 0
                                val now = System.nanoTime()
                                val prevWake = lastVuWakeNanos.get()
                                if (silenceDrop ||
                                    (now - prevWake >= VU_WAKE_MIN_INTERVAL_NANOS &&
                                        lastVuWakeNanos.compareAndSet(prevWake, now))
                                ) {
                                    frameWakeSignal.trySend(Unit)
                                }
                            } else {
                                slotAudioLevelStates[idx].floatValue = lvl
                            }
                        }
                    }
                },
                onHealthChanged = { health ->
                    val idx = playerRef.slotIndex
                    synchronized(slotCallbackLocks[idx]) {
                        if (slotActivePlayerRefs[idx].get() === playerRef) {
                            slotHealthStates[idx].value = health
                        }
                    }
                },
                initialAutoCatchUp = autoCatchUpLatency,
                initialAudioNormalize = audioNormalizeEnabled,
                danmakuFilterProvider = {
                    danmakuFilterOverride ?: MonitorHost.currentConfigOrNull()?.danmakuFilter ?: DanmakuFilterConfig()
                },
                onDanmakuChanged = { list ->
                    val idx = playerRef.slotIndex
                    synchronized(slotCallbackLocks[idx]) {
                        if (slotActivePlayerRefs[idx].get() === playerRef) {
                            slotDanmakuStates[idx].value = list
                        }
                    }
                },
                onLiveDanmakuChanged = { list ->
                    val idx = playerRef.slotIndex
                    synchronized(slotCallbackLocks[idx]) {
                        if (slotActivePlayerRefs[idx].get() === playerRef) {
                            slotDanmakuEventStates[idx].value = list
                        }
                    }
                },
                onRawDanmakuIncoming = { st, item ->
                    val idx = playerRef.slotIndex
                    if (slotActivePlayerRefs[idx].get() === playerRef) {
                        handleWallDanmakuIncoming(idx, st, item)
                    }
                },
                onSurgeTriggered = { ratio ->
                    handleSlotSurge(playerRef.slotIndex, playerRef, ratio = ratio)
                },
                onStateChanged = { runtime ->
                    synchronized(lock) {
                        val idx = playerRef.slotIndex
                        val activeEntry = activeTiles[idx]
                        if (activeEntry?.player === playerRef) {
                            runtimeBySlot[idx] = runtime
                            if (runtime.phase == MultiViewTilePhase.ERROR) {
                                terminalErrorStreamerBySlot[idx] = activeEntry.streamerId
                            } else if (runtime.phase == MultiViewTilePhase.PLAYING || runtime.phase == MultiViewTilePhase.AUDIO_ONLY) {
                                terminalErrorStreamerBySlot.remove(idx)
                            }
                            publishUiStateLocked()
                        }
                    }
                },
                streamResolver = streamResolverOverrideForTest ?: { s, q ->
                    com.liverec.desktop.platform.Platforms.get(s.platform).resolveStream(s.roomId, q)
                },
            )
            playerRef = player
            slotActivePlayerRefs[slotIdx].set(player)
            activeTiles[slotIdx] = ActiveTileEntry(
                streamerId = item.streamer.id,
                renderSpec = item.spec,
                scaleMode = item.scale,
                previewQualityCode = item.previewQ,
                streamQualityOverride = item.streamQualityOverride,
                qualityPreset = item.effectivePreset,
                player = player,
            )
            val audioOn = shouldSlotEmitAudioLocked(slotIdx)
            val vol = tileVolumes[item.streamer.id] ?: 1f
            val dmOn = slotIdx in danmakuEnabledSlots
            // 多路同时起播按 150ms 阶梯错峰（上限 900ms），避免瞬间并发打穿快手/B站/抖音/小红书限流
            val staggerMs = (startedCountInRound * 150L).coerceAtMost(900L)
            startedCountInRound++
            player.start(audioEnabled = audioOn, volume = vol, danmaku = dmOn, initialDelayMs = staggerMs)
        }

        if (activeTiles.isNotEmpty()) {
            if (timerPrecisionLease == null) {
                timerPrecisionLease = WindowsTimerPrecision.acquire("multiview")
            }
        } else {
            timerPrecisionLease?.close()
            timerPrecisionLease = null
            if (relayListenerRegistered) {
                relayListenerRegistered = false
                LiveFlvRelayHub.removeReadyListener(relayReadyListener)
            }
        }

        updateOfflineTimersLocked(System.currentTimeMillis())
        ensureOfflineSweepJobLocked()
        publishUiStateLocked()
    }

    private fun shouldSlotEmitAudioLocked(slotIndex: Int): Boolean {
        if (globalMuted) return false
        if (slotIndex in pausedSlots) return false
        val visibleSlots = 0 until layout.slotCount
        val focus = focusedSlotIndex?.takeIf { it in visibleSlots }
        if (focus != null) return slotIndex == focus
        return if (soloMode) slotIndex == soloSlotIndex.coerceIn(0, layout.slotCount - 1) else slotIndex in multiListenSlots
    }

    private fun syncAllAudioLocked() {
        for (slotIdx in 0 until layout.slotCount) {
            syncSlotAudioLocked(slotIdx)
        }
    }

    private fun syncSlotAudioLocked(slotIndex: Int) {
        val entry = activeTiles[slotIndex] ?: return
        val enabled = isActiveLocked() && shouldSlotEmitAudioLocked(slotIndex)
        val baseVol = tileVolumes[entry.streamerId] ?: 1f
        val duckingActive = !soloMode &&
            focusedSlotIndex == null &&
            multiListenDuckingEnabled &&
            slotIndex != selectedSlotIndex.coerceIn(0, layout.slotCount - 1)
        val effectiveVol = if (duckingActive) (baseVol * multiListenDuckRatio).coerceIn(0f, 1f) else baseVol
        entry.player.setAudio(enabled = enabled, volume = effectiveVol)
    }

    internal fun activePlayerRefForTest(slotIndex: Int): Any? = synchronized(lock) {
        activeTiles[slotIndex]?.player
    }

    internal fun activeTileCountForTest(): Int = synchronized(lock) {
        activeTiles.size
    }

    internal fun hasPendingStandbyStopForTest(): Boolean = synchronized(lock) {
        standbyStopJob?.isActive == true
    }

    private fun stopTileLocked(slotIndex: Int) {
        val removed = activeTiles.remove(slotIndex)
        synchronized(slotCallbackLocks[slotIndex]) {
            slotActivePlayerRefs[slotIndex].set(null)
            stagedFrames[slotIndex].set(null)
            stagedAudioLevelBits[slotIndex].set(0)
            slotDirtyMask.getAndUpdate { it and (1 shl slotIndex).inv() }
            slotFrameStates[slotIndex].value = null
            slotAudioLevelStates[slotIndex].floatValue = 0f
            slotHealthStates[slotIndex].value = null
            slotKeywordAlertJobs[slotIndex]?.cancel()
            slotKeywordAlertJobs[slotIndex] = null
            slotKeywordAlertStates[slotIndex].value = null
            slotDanmakuStates[slotIndex].value = emptyList()
            slotDanmakuEventStates[slotIndex].value = emptyList()
        }
        removed?.player?.stopAsync()
        runtimeBySlot.remove(slotIndex)
    }

    private fun stopAllTilesLocked() {
        activeTiles.keys.toList().forEach { stopTileLocked(it) }
    }

    private fun publishUiStateLocked() {
        val count = layout.slotCount
        val focus = focusedSlotIndex?.takeIf { it in 0 until count }
        val activeNow = isActiveLocked()
        if (layout == MultiViewLayout.FREEFORM && freeformRects.isEmpty()) {
            ensureFreeformRectsLocked()
        }
        val tiles = List(count) { idx ->
            val sid = slotStreamerIds[idx].takeIf { it.isNotEmpty() }
            val runtime = runtimeBySlot[idx]
            val isPaused = sid != null && idx in pausedSlots
            val phase = when {
                sid == null -> MultiViewTilePhase.EMPTY
                isPaused -> MultiViewTilePhase.PAUSED
                !activeNow -> MultiViewTilePhase.OFFLINE
                runtime != null -> runtime.phase
                else -> MultiViewTilePhase.CONNECTING
            }
            val effectivePreset = effectiveQualityPresetLocked(sid)
            MultiViewTileSnapshot(
                slotIndex = idx,
                streamerId = sid,
                phase = phase,
                statusMessage = runtime?.message,
                audioEnabled = sid != null && shouldSlotEmitAudioLocked(idx),
                volume = sid?.let { tileVolumes[it] } ?: 1f,
                scaleMode = effectiveScaleModeLocked(sid),
                visualTransform = sid?.let { tileVisualTransforms[it] } ?: MultiViewTileVisualTransform(),
                paused = isPaused,
                danmakuEnabled = idx in danmakuEnabledSlots,
                danmakuDisplayModeOverride = sid?.let { tileDanmakuModeOverrides[it] },
                recentDanmaku = if (activeNow && !isPaused) runtime?.recentDanmaku.orEmpty() else emptyList(),
                qualityLabel = runtime?.qualityLabel,
                qualityPresetOverride = sid?.let { tileQualityPresetOverrides[it] },
                effectiveQualityPreset = effectivePreset,
                streamQualityOverride = sid?.let { tileStreamQualityOverrides[it] },
                candidateLineCount = runtime?.candidateLineCount ?: 1,
                activeLineIndex = runtime?.activeLineIndex ?: 0,
                isLocalRelay = activeNow && !isPaused && runtime?.isLocalRelay == true && phase == MultiViewTilePhase.PLAYING,
                danmakuSurgeRatio = if (activeNow && !isPaused) runtime?.danmakuSurgeRatio ?: 0f else 0f,
                danmakuSurgeActive = activeNow && !isPaused && runtime?.danmakuSurgeActive == true && phase == MultiViewTilePhase.PLAYING,
                renderSpec = computeTileRenderSpec(
                    layout = layout,
                    slotIndex = idx,
                    qualityPreset = effectivePreset,
                    isFocused = focus == idx,
                    freeformAreaFraction = effectiveFreeformAreaLocked(idx),
                ),
                reconnectAttempt = runtime?.reconnectAttempt ?: 0,
            )
        }
        _state.value = MultiViewUiState(
            layout = layout,
            qualityPreset = qualityPreset,
            scaleMode = scaleMode,
            autoFillLive = autoFillLive,
            autoReplaceOffline = autoReplaceOffline,
            directorCutMode = directorCutMode,
            autoFocusOnSurge = autoFocusOnSurge,
            autoPeakMarkOnSurge = autoPeakMarkOnSurge,
            autoCatchUpLatency = autoCatchUpLatency,
            showStreamHealthHud = showStreamHealthHud,
            audioNormalizeEnabled = audioNormalizeEnabled,
            multiListenDuckingEnabled = multiListenDuckingEnabled,
            multiListenDuckRatio = multiListenDuckRatio,
            soloMode = soloMode,
            globalMuted = globalMuted,
            soloSlotIndex = soloSlotIndex.coerceIn(0, count - 1),
            selectedSlotIndex = selectedSlotIndex.coerceIn(0, count - 1),
            focusedSlotIndex = focus,
            danmakuDisplayModeOverride = danmakuDisplayModeOverride,
            danmakuStyleOverride = danmakuStyleOverride,
            danmakuFilterOverride = danmakuFilterOverride,
            alertKeywords = alertKeywords.toList(),
            gridSplitRatios = gridSplitRatios.toMap(),
            freeformRects = freeformRects.toMap(),
            poppedOut = poppedOut,
            popoutAlwaysOnTop = popoutAlwaysOnTop,
            popoutWidthDp = popoutWidthDp,
            popoutHeightDp = popoutHeightDp,
            popoutX = popoutX,
            popoutY = popoutY,
            pipMode = pipMode,
            pipClickThrough = pipClickThrough,
            pipWidthDp = pipWidthDp,
            pipHeightDp = pipHeightDp,
            pipX = pipX,
            pipY = pipY,
            pipOpacity = pipOpacity,
            hotkeysEnabled = hotkeysEnabled,
            hotkeyMute = hotkeyMute,
            hotkeyNextAudio = hotkeyNextAudio,
            hotkeyMarker = hotkeyMarker,
            hotkeySnapshot = hotkeySnapshot,
            hotkeyClickThrough = hotkeyClickThrough,
            scenes = scenes.toList(),
            active = activeNow,
            tiles = tiles,
        )
    }

    private fun loadPrefsLocked(prefs: MultiViewPrefs) {
        val clean = prefs.sanitized()
        layout = clean.layout
        qualityPreset = clean.qualityPreset
        tileQualityPresetOverrides.clear()
        tileQualityPresetOverrides.putAll(clean.tileQualityPresetOverrides)
        tileStreamQualityOverrides.clear()
        tileStreamQualityOverrides.putAll(clean.tileStreamQualityOverrides)
        scaleMode = clean.scaleMode
        tileScaleOverrides.clear()
        tileScaleOverrides.putAll(clean.tileScaleOverrides)
        tileVisualTransforms.clear()
        tileVisualTransforms.putAll(clean.tileVisualTransforms)
        danmakuStreamerIds.clear()
        danmakuStreamerIds.addAll(clean.danmakuStreamerIds)
        danmakuDisplayModeOverride = clean.danmakuDisplayModeOverride
        tileDanmakuModeOverrides.clear()
        tileDanmakuModeOverrides.putAll(clean.tileDanmakuModeOverrides)
        danmakuStyleOverride = clean.danmakuStyleOverride
        danmakuFilterOverride = clean.danmakuFilterOverride
        compiledWallFilter = clean.danmakuFilterOverride?.let { DanmakuFilter.compile(it) }
        alertKeywords.clear()
        alertKeywords.addAll(clean.alertKeywords)
        alertKeywordsSnapshot = clean.alertKeywords
        gridSplitRatios.clear()
        gridSplitRatios.putAll(clean.gridSplitRatios)
        freeformRects.clear()
        freeformRects.putAll(clean.freeformRects)
        autoFillLive = clean.autoFillLive
        autoReplaceOffline = clean.autoReplaceOffline
        directorCutMode = clean.directorCutMode
        autoFocusOnSurge = clean.autoFocusOnSurge
        autoPeakMarkOnSurge = clean.autoPeakMarkOnSurge
        autoCatchUpLatency = clean.autoCatchUpLatency
        showStreamHealthHud = clean.showStreamHealthHud
        audioNormalizeEnabled = clean.audioNormalizeEnabled
        multiListenDuckingEnabled = clean.multiListenDuckingEnabled
        multiListenDuckRatio = clean.multiListenDuckRatio
        soloMode = clean.soloMode
        globalMuted = clean.muted
        popoutAlwaysOnTop = clean.popoutAlwaysOnTop
        popoutWidthDp = clean.popoutWidthDp
        popoutHeightDp = clean.popoutHeightDp
        popoutX = clean.popoutX
        popoutY = clean.popoutY
        pipWidthDp = clean.pipWidthDp
        pipHeightDp = clean.pipHeightDp
        pipX = clean.pipX
        pipY = clean.pipY
        pipOpacity = clean.pipOpacity
        hotkeysEnabled = clean.hotkeysEnabled
        hotkeyMute = clean.hotkeyMute
        hotkeyNextAudio = clean.hotkeyNextAudio
        hotkeyMarker = clean.hotkeyMarker
        hotkeySnapshot = clean.hotkeySnapshot
        hotkeyClickThrough = clean.hotkeyClickThrough
        scenes.clear()
        scenes.addAll(clean.scenes)
        for (i in slotStreamerIds.indices) {
            slotStreamerIds[i] = clean.slotStreamerIds.getOrNull(i).orEmpty()
        }
        syncDanmakuSlotsFromStreamersLocked()
        if (layout == MultiViewLayout.FREEFORM) {
            ensureFreeformRectsLocked()
        }
        tileVolumes.clear()
        tileVolumes.putAll(clean.tileVolumes)
        if (!soloMode && multiListenSlots.isEmpty()) {
            multiListenSlots += 0
        }
    }

    private fun persistPrefsLocked() {
        val snapshot = MultiViewPrefs(
            layout = layout,
            slotStreamerIds = slotStreamerIds.toList(),
            qualityPreset = qualityPreset,
            tileQualityPresetOverrides = tileQualityPresetOverrides.toMap(),
            tileStreamQualityOverrides = tileStreamQualityOverrides.toMap(),
            scaleMode = scaleMode,
            tileScaleOverrides = tileScaleOverrides.toMap(),
            tileVisualTransforms = tileVisualTransforms.toMap(),
            danmakuStreamerIds = danmakuStreamerIds.toSet(),
            danmakuDisplayModeOverride = danmakuDisplayModeOverride,
            tileDanmakuModeOverrides = tileDanmakuModeOverrides.toMap(),
            danmakuStyleOverride = danmakuStyleOverride,
            danmakuFilterOverride = danmakuFilterOverride,
            alertKeywords = alertKeywords.toList(),
            gridSplitRatios = gridSplitRatios.toMap(),
            freeformRects = freeformRects.toMap(),
            autoFillLive = autoFillLive,
            autoReplaceOffline = autoReplaceOffline,
            directorCutMode = directorCutMode,
            autoFocusOnSurge = autoFocusOnSurge,
            autoPeakMarkOnSurge = autoPeakMarkOnSurge,
            autoCatchUpLatency = autoCatchUpLatency,
            showStreamHealthHud = showStreamHealthHud,
            audioNormalizeEnabled = audioNormalizeEnabled,
            multiListenDuckingEnabled = multiListenDuckingEnabled,
            multiListenDuckRatio = multiListenDuckRatio,
            soloMode = soloMode,
            muted = globalMuted,
            tileVolumes = tileVolumes.toMap(),
            scenes = scenes.toList(),
            popoutAlwaysOnTop = popoutAlwaysOnTop,
            popoutWidthDp = popoutWidthDp,
            popoutHeightDp = popoutHeightDp,
            popoutX = popoutX,
            popoutY = popoutY,
            pipWidthDp = pipWidthDp,
            pipHeightDp = pipHeightDp,
            pipX = pipX,
            pipY = pipY,
            pipOpacity = pipOpacity,
            hotkeysEnabled = hotkeysEnabled,
            hotkeyMute = hotkeyMute,
            hotkeyNextAudio = hotkeyNextAudio,
            hotkeyMarker = hotkeyMarker,
            hotkeySnapshot = hotkeySnapshot,
            hotkeyClickThrough = hotkeyClickThrough,
        ).sanitized()
        if (!hostSyncDisabledForTest && MonitorHost.currentConfigOrNull() != null) {
            runCatching {
                MonitorHost.store.updateConfig { cfg ->
                    if (cfg.multiViewPrefs == snapshot) cfg else cfg.copy(multiViewPrefs = snapshot)
                }
            }
        }
    }

    internal fun resetForTest(disableHostSync: Boolean = false) {
        synchronized(lock) {
            hostSyncDisabledForTest = disableHostSync
            pendingVolumePersistJob?.cancel()
            pendingVolumePersistJob = null
            pendingLayoutPersistJob?.cancel()
            pendingLayoutPersistJob = null
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            standbyStopJob?.cancel()
            standbyStopJob = null
            pendingDockToMain = false
            dockFallbackJob?.cancel()
            dockFallbackJob = null
            stopAllTilesLocked()
            audioMixer.setOutputActive(false)
            timerPrecisionLease?.close()
            timerPrecisionLease = null
            if (relayListenerRegistered) {
                relayListenerRegistered = false
                LiveFlvRelayHub.removeReadyListener(relayReadyListener)
            }
            slotDirtyMask.set(0)
            lastVuWakeNanos.set(0L)
            for (i in 0 until MultiViewPrefs.MAX_SLOTS) {
                stagedFrames[i].set(null)
                stagedAudioLevelBits[i].set(0)
                slotFrameStates[i].value = null
                slotAudioLevelStates[i].floatValue = 0f
                slotHealthStates[i].value = null
                slotKeywordAlertJobs[i]?.cancel()
                slotKeywordAlertJobs[i] = null
                slotKeywordAlertStates[i].value = null
                slotDanmakuStates[i].value = emptyList()
                slotDanmakuEventStates[i].value = emptyList()
            }
            synchronized(wallChatLock) {
                wallChatRing.clear()
                _wallChatMessages.value = emptyList()
            }
            runtimeBySlot.clear()
            terminalErrorStreamerBySlot.clear()
            lastAutoPeakMarkByStreamer.clear()
            multiListenSlots.clear()
            danmakuEnabledSlots.clear()
            danmakuStreamerIds.clear()
            pausedSlots.clear()
            offlineSinceBySlot.clear()
            screenVisible = false
            poppedOut = false
            pipMode = false
            pipClickThrough = false
            shuttingDown = false
            initialized = false
            observerJob?.cancel()
            observerJob = null
            layout = MultiViewLayout.GRID_2X2
            qualityPreset = MultiViewQualityPreset.BALANCED
            tileQualityPresetOverrides.clear()
            tileStreamQualityOverrides.clear()
            scaleMode = MultiViewScaleMode.FIT
            tileScaleOverrides.clear()
            tileVisualTransforms.clear()
            danmakuDisplayModeOverride = null
            tileDanmakuModeOverrides.clear()
            danmakuStyleOverride = null
            danmakuFilterOverride = null
            compiledWallFilter = null
            alertKeywords.clear()
            alertKeywordsSnapshot = emptyList()
            gridSplitRatios.clear()
            freeformRects.clear()
            autoFillLive = false
            autoReplaceOffline = false
            directorCutMode = true
            autoFocusOnSurge = false
            autoPeakMarkOnSurge = false
            autoCatchUpLatency = false
            showStreamHealthHud = false
            audioNormalizeEnabled = false
            multiListenDuckingEnabled = false
            multiListenDuckRatio = 0.25f
            lastAutoSurgeFocusMillis = 0L
            soloMode = true
            globalMuted = false
            soloSlotIndex = 0
            selectedSlotIndex = 0
            focusedSlotIndex = null
            popoutAlwaysOnTop = false
            popoutWidthDp = 1200
            popoutHeightDp = 740
            popoutX = null
            popoutY = null
            pipWidthDp = 440
            pipHeightDp = 260
            pipX = null
            pipY = null
            pipOpacity = 0.94f
            hotkeysEnabled = false
            hotkeyMute = MultiViewPrefs.DEFAULT_HOTKEY_MUTE
            hotkeyNextAudio = MultiViewPrefs.DEFAULT_HOTKEY_NEXT_AUDIO
            hotkeyMarker = MultiViewPrefs.DEFAULT_HOTKEY_MARKER
            hotkeySnapshot = MultiViewPrefs.DEFAULT_HOTKEY_SNAPSHOT
            hotkeyClickThrough = MultiViewPrefs.DEFAULT_HOTKEY_CLICK_THROUGH
            scenes.clear()
            for (i in slotStreamerIds.indices) slotStreamerIds[i] = ""
            tileVolumes.clear()
            latestStreamers = emptyList()
            latestStatuses = emptyMap()
            streamResolverOverrideForTest = null
            publishUiStateLocked()
        }
    }
}
