package com.liverec.desktop.multiview

import androidx.compose.runtime.FloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.WindowsTimerPrecision
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewPrefs
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.MultiViewScenePreset
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.postprocess.FFmpegEngine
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

    // 每格独立帧 State、音频电平 FloatState 与弹幕列表 State：仅局部画布/浮层读取，零全树重组
    private val slotFrameStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<ManagedSkiaFrame?>(null) }
    private val slotAudioLevelStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableFloatStateOf(0f) }
    private val slotDanmakuStates = Array(MultiViewPrefs.MAX_SLOTS) { mutableStateOf<List<MultiViewLiveDanmaku>>(emptyList()) }
    // 推转拉统一 VSync 采样信箱：4~9 路后台线程只写无锁槽位与脏位掩码，由 UI 单一 VSync 泵合并批刷，避免 150~328Hz 整窗重绘风暴
    private val stagedFrames = Array(MultiViewPrefs.MAX_SLOTS) { AtomicReference<ManagedSkiaFrame?>(null) }
    private val stagedAudioLevelBits = Array(MultiViewPrefs.MAX_SLOTS) { AtomicInteger(0) }
    private val slotDirtyMask = AtomicInteger(0)
    private val frameWakeSignal = Channel<Unit>(Channel.CONFLATED)
    private val activeUiPumpCount = AtomicInteger(0)
    private val slotActivePlayerRefs = Array(MultiViewPrefs.MAX_SLOTS) { AtomicReference<MultiViewTilePlayer?>(null) }
    private val slotCallbackLocks = Array(MultiViewPrefs.MAX_SLOTS) { Any() }
    private var timerPrecisionLease: WindowsTimerPrecision.Lease? = null

    private data class ActiveTileEntry(
        val streamerId: String,
        val renderSpec: MultiViewRenderSpec,
        val scaleMode: MultiViewScaleMode,
        val previewQualityCode: Int,
        val player: MultiViewTilePlayer,
    )

    private val activeTiles = mutableMapOf<Int, ActiveTileEntry>()
    private val runtimeBySlot = mutableMapOf<Int, MultiViewTilePlayer.TileRuntimeState>()
    private val multiListenSlots = mutableSetOf<Int>()
    private val danmakuEnabledSlots = mutableSetOf<Int>()
    private val pausedSlots = mutableSetOf<Int>()
    private val offlineSinceBySlot = mutableMapOf<Int, Long>()

    private var screenVisible = false
    private var poppedOut = false
    private var shuttingDown = false
    private var initialized = false
    private var observerJob: Job? = null
    private var pendingVolumePersistJob: Job? = null
    private var offlineSweepJob: Job? = null

    private var layout: MultiViewLayout = MultiViewLayout.GRID_2X2
    private var qualityPreset: MultiViewQualityPreset = MultiViewQualityPreset.BALANCED
    private var scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT
    private val tileScaleOverrides = mutableMapOf<String, MultiViewScaleMode>()
    private var autoFillLive: Boolean = false
    private var autoReplaceOffline: Boolean = false
    private var directorCutMode: Boolean = false
    private var autoFocusOnSurge: Boolean = false
    private var lastAutoSurgeFocusMillis: Long = 0L
    private var soloMode: Boolean = true
    private var globalMuted: Boolean = false
    private var soloSlotIndex: Int = 0
    private var focusedSlotIndex: Int? = null
    private var popoutAlwaysOnTop: Boolean = false
    private var popoutWidthDp: Int = 1200
    private var popoutHeightDp: Int = 740
    private val slotStreamerIds = MutableList(MultiViewPrefs.MAX_SLOTS) { "" }
    private val tileVolumes = mutableMapOf<String, Float>()
    private val scenes = mutableListOf<MultiViewScenePreset>()

    private var latestStreamers: List<Streamer> = emptyList()
    private var latestStatuses: Map<String, RoomStatus> = emptyMap()
    private var latestFfmpegPath: String = MonitorConfig.defaultFfmpegPath()

    fun frameStateFor(slotIndex: Int): State<ManagedSkiaFrame?> =
        slotFrameStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun audioLevelStateFor(slotIndex: Int): FloatState =
        slotAudioLevelStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

    fun danmakuStateFor(slotIndex: Int): State<List<MultiViewLiveDanmaku>> =
        slotDanmakuStates[slotIndex.coerceIn(0, MultiViewPrefs.MAX_SLOTS - 1)]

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

    fun ensureStarted() {
        synchronized(lock) {
            if (initialized) return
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
            if (screenVisible == visible) return
            screenVisible = visible
            reconcileLocked()
        }
    }

    fun setPoppedOut(open: Boolean) {
        ensureStarted()
        synchronized(lock) {
            if (poppedOut == open) return
            poppedOut = open
            reconcileLocked()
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

    fun setLayout(newLayout: MultiViewLayout) {
        ensureStarted()
        synchronized(lock) {
            if (layout == newLayout) return
            layout = newLayout
            if (soloSlotIndex >= layout.slotCount) soloSlotIndex = 0
            if (focusedSlotIndex != null && focusedSlotIndex!! >= layout.slotCount) {
                focusedSlotIndex = null
            }
            multiListenSlots.retainAll { it in 0 until layout.slotCount }
            if (!soloMode && multiListenSlots.isEmpty()) {
                multiListenSlots += soloSlotIndex
            }
            danmakuEnabledSlots.retainAll { it in 0 until layout.slotCount }
            pausedSlots.retainAll { it in 0 until layout.slotCount }
            offlineSinceBySlot.keys.retainAll { it in 0 until layout.slotCount }
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun setQualityPreset(preset: MultiViewQualityPreset) {
        ensureStarted()
        synchronized(lock) {
            if (qualityPreset == preset) return
            qualityPreset = preset
            persistPrefsLocked()
            reconcileLocked()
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
            val preset = MultiViewScenePreset(
                id = if (existingIdx >= 0) scenes[existingIdx].id else UUID.randomUUID().toString(),
                name = cleanName,
                layout = layout,
                slotStreamerIds = slotStreamerIds.take(layout.slotCount).toList(),
                scaleMode = scaleMode,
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
            scaleMode = target.scaleMode
            tileScaleOverrides.clear()
            focusedSlotIndex = null
            if (soloSlotIndex >= layout.slotCount) soloSlotIndex = 0
            val validIds = if (initialized) latestStreamers.mapTo(HashSet()) { it.id } else null
            for (i in slotStreamerIds.indices) {
                val candidate = target.slotStreamerIds.getOrNull(i).orEmpty()
                val cleaned = if (validIds != null && candidate.isNotEmpty() && candidate !in validIds) "" else candidate
                if (slotStreamerIds[i] != cleaned) {
                    runtimeBySlot.remove(i)
                }
                slotStreamerIds[i] = cleaned
            }
            multiListenSlots.retainAll { it in 0 until layout.slotCount }
            if (!soloMode && multiListenSlots.isEmpty()) {
                multiListenSlots += soloSlotIndex
            }
            danmakuEnabledSlots.retainAll { it in 0 until layout.slotCount }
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

    private fun handleSlotSurge(slotIndex: Int, playerRef: MultiViewTilePlayer?, nowMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (playerRef != null && activeTiles[slotIndex]?.player !== playerRef) return
            if (!autoFocusOnSurge || !isActiveLocked()) return
            if (focusedSlotIndex != null) return
            if (slotIndex !in 0 until layout.slotCount) return
            if (slotIndex in pausedSlots || slotStreamerIds[slotIndex].isEmpty()) return
            if (nowMillis - lastAutoSurgeFocusMillis < AUTO_SURGE_FOCUS_COOLDOWN_MS) return
            lastAutoSurgeFocusMillis = nowMillis
            if (layout.supportsDirectorCut && slotIndex > 0) {
                promoteSlotToHeroAndListenLocked(slotIndex)
            } else {
                var muteChanged = false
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
                val sid = slotStreamerIds[slotIndex]
                latestStreamers.firstOrNull { it.id == sid }?.let { streamer ->
                    ReplayController.setSelectedTarget(streamer.sessionKey)
                }
                syncAllAudioLocked()
                publishUiStateLocked()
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

    fun adjustSlotVolumeBy(slotIndex: Int, delta: Float): Float? {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return null
            val sid = slotStreamerIds[slotIndex].takeIf { it.isNotEmpty() } ?: return null
            val current = tileVolumes[sid] ?: 1f
            val next = (current + delta).coerceIn(0f, 1f)
            if (kotlin.math.abs(next - current) < 0.0005f) return next
            tileVolumes[sid] = next
            scheduleDebouncedPersistLocked()
            syncSlotAudioLocked(slotIndex)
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
                    pausedSlots.remove(slotIndex)
                    offlineSinceBySlot.remove(slotIndex)
                }
            } else {
                slotStreamerIds[slotIndex] = ""
                runtimeBySlot.remove(slotIndex)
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

    fun assignFirstAvailableSlot(streamerId: String): Int? {
        ensureStarted()
        synchronized(lock) {
            val clean = streamerId.trim()
            if (clean.isEmpty()) return null
            val existing = slotStreamerIds.indexOf(clean)
            if (existing in 0 until layout.slotCount) {
                val woke = pausedSlots.remove(existing)
                soloSlotIndex = existing
                if (woke) {
                    reconcileLocked()
                } else {
                    syncAllAudioLocked()
                    publishUiStateLocked()
                }
                return existing
            }
            val emptyIdx = (0 until layout.slotCount).firstOrNull { slotStreamerIds[it].isEmpty() } ?: return null
            slotStreamerIds[emptyIdx] = clean
            pausedSlots.remove(emptyIdx)
            offlineSinceBySlot.remove(emptyIdx)
            if (existing >= 0) {
                slotStreamerIds[existing] = ""
                pausedSlots.remove(existing)
                offlineSinceBySlot.remove(existing)
            }
            persistPrefsLocked()
            reconcileLocked()
            return emptyIdx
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
        ensureStarted()
        synchronized(lock) {
            for (i in slotStreamerIds.indices) slotStreamerIds[i] = ""
            focusedSlotIndex = null
            multiListenSlots.clear()
            danmakuEnabledSlots.clear()
            pausedSlots.clear()
            offlineSinceBySlot.clear()
            runtimeBySlot.clear()
            persistPrefsLocked()
            reconcileLocked()
        }
    }

    fun toggleSlotDanmaku(slotIndex: Int) {
        ensureStarted()
        synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            val enable = if (slotIndex in danmakuEnabledSlots) {
                danmakuEnabledSlots.remove(slotIndex)
                false
            } else {
                danmakuEnabledSlots.add(slotIndex)
                true
            }
            activeTiles[slotIndex]?.player?.setDanmaku(enable)
            publishUiStateLocked()
        }
    }

    fun refreshSlot(slotIndex: Int) {
        ensureStarted()
        val sid = synchronized(lock) {
            if (slotIndex !in 0 until layout.slotCount) return
            pausedSlots.remove(slotIndex)
            offlineSinceBySlot.remove(slotIndex)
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
            val dirty = pendingVolumePersistJob?.isActive == true
            pendingVolumePersistJob?.cancel()
            pendingVolumePersistJob = null
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            if (dirty) persistPrefsLocked()
            shuttingDown = true
            screenVisible = false
            poppedOut = false
            observerJob?.cancel()
            observerJob = null
            stopAllTilesLocked()
            timerPrecisionLease?.close()
            timerPrecisionLease = null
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
            status.phase == MonitorPhase.QUEUED
    }

    private fun effectiveScaleModeLocked(streamerId: String?): MultiViewScaleMode =
        streamerId?.let { tileScaleOverrides[it] } ?: scaleMode

    private fun isActiveLocked(): Boolean = !shuttingDown && (screenVisible || poppedOut)

    private fun reconcileLocked() {
        val active = isActiveLocked()
        if (!active) {
            offlineSinceBySlot.clear()
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            stopAllTilesLocked()
            audioMixer.setOutputActive(false)
            timerPrecisionLease?.close()
            timerPrecisionLease = null
            publishUiStateLocked()
            return
        }

        audioMixer.setOutputActive(true)
        audioMixer.setGlobalMuted(globalMuted)
        val streamerById = latestStreamers.associateBy { it.id }
        val ffmpegBin = FFmpegEngine.resolveFfmpegPath(latestFfmpegPath)
        val visibleSlots = 0 until layout.slotCount

        activeTiles.keys.toList().forEach { idx ->
            if (idx !in visibleSlots) stopTileLocked(idx)
        }

        val focus = focusedSlotIndex?.takeIf { it in visibleSlots }
        var startedCountInRound = 0
        for (slotIdx in visibleSlots) {
            if (focus != null && slotIdx != focus) {
                stopTileLocked(slotIdx)
                continue
            }

            val sid = slotStreamerIds[slotIdx]
            val streamer = if (sid.isNotEmpty()) streamerById[sid] else null
            if (streamer == null) {
                stopTileLocked(slotIdx)
                continue
            }

            if (slotIdx in pausedSlots) {
                stopTileLocked(slotIdx)
                runtimeBySlot[slotIdx] = MultiViewTilePlayer.TileRuntimeState(MultiViewTilePhase.PAUSED)
                continue
            }

            if (isKnownOfflineLocked(sid)) {
                stopTileLocked(slotIdx)
                runtimeBySlot[slotIdx] = MultiViewTilePlayer.TileRuntimeState(MultiViewTilePhase.OFFLINE)
                continue
            }

            val isFocusedTile = focus == slotIdx
            val spec = computeTileRenderSpec(layout, slotIdx, qualityPreset, isFocused = isFocusedTile)
            val tileScale = effectiveScaleModeLocked(sid)
            val previewQ = pickPreviewQualityCode(
                platform = streamer.platform,
                isHeroOrFocused = isFocusedTile || (slotIdx == 0 && layout.hasHeroSlot),
                qualityPreset = qualityPreset,
            )

            val existing = activeTiles[slotIdx]
            if (existing != null &&
                existing.streamerId == sid &&
                existing.renderSpec == spec &&
                existing.previewQualityCode == previewQ &&
                existing.player.isRunning
            ) {
                if (existing.scaleMode == tileScale) {
                    syncSlotAudioLocked(slotIdx)
                    continue
                } else if (existing.player.tryUpdateScaleModeLive(tileScale)) {
                    activeTiles[slotIdx] = existing.copy(scaleMode = tileScale)
                    syncSlotAudioLocked(slotIdx)
                    continue
                }
            }

            stopTileLocked(slotIdx)
            lateinit var playerRef: MultiViewTilePlayer
            val player = MultiViewTilePlayer(
                slotIndex = slotIdx,
                streamer = streamer,
                ffmpegPath = ffmpegBin,
                renderSpec = spec,
                scaleMode = tileScale,
                previewQualityCode = previewQ,
                audioMixer = audioMixer,
                scope = scope,
                submitCleanup = ::submitCleanup,
                onFrame = { frame ->
                    synchronized(slotCallbackLocks[slotIdx]) {
                        if (slotActivePlayerRefs[slotIdx].get() === playerRef) {
                            stagedFrames[slotIdx].set(frame)
                            if (activeUiPumpCount.get() > 0 && frame != null) {
                                slotDirtyMask.getAndUpdate { it or (1 shl slotIdx) }
                                frameWakeSignal.trySend(Unit)
                            } else {
                                slotFrameStates[slotIdx].value = frame
                            }
                        }
                    }
                },
                onAudioLevel = { lvl ->
                    synchronized(slotCallbackLocks[slotIdx]) {
                        if (slotActivePlayerRefs[slotIdx].get() === playerRef) {
                            stagedAudioLevelBits[slotIdx].set(lvl.toRawBits())
                            if (activeUiPumpCount.get() > 0) {
                                slotDirtyMask.getAndUpdate { it or (1 shl slotIdx) }
                                frameWakeSignal.trySend(Unit)
                            } else {
                                slotAudioLevelStates[slotIdx].floatValue = lvl
                            }
                        }
                    }
                },
                onDanmakuChanged = { list ->
                    synchronized(slotCallbackLocks[slotIdx]) {
                        if (slotActivePlayerRefs[slotIdx].get() === playerRef) {
                            slotDanmakuStates[slotIdx].value = list
                        }
                    }
                },
                onSurgeTriggered = { _ ->
                    handleSlotSurge(slotIdx, playerRef)
                },
                onStateChanged = { runtime ->
                    synchronized(lock) {
                        if (activeTiles[slotIdx]?.player === playerRef) {
                            runtimeBySlot[slotIdx] = runtime
                            publishUiStateLocked()
                        }
                    }
                },
            )
            playerRef = player
            slotActivePlayerRefs[slotIdx].set(player)
            activeTiles[slotIdx] = ActiveTileEntry(
                streamerId = sid,
                renderSpec = spec,
                scaleMode = tileScale,
                previewQualityCode = previewQ,
                player = player,
            )
            val audioOn = shouldSlotEmitAudioLocked(slotIdx)
            val vol = tileVolumes[sid] ?: 1f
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
        val enabled = shouldSlotEmitAudioLocked(slotIndex)
        val vol = tileVolumes[entry.streamerId] ?: 1f
        entry.player.setAudio(enabled = enabled, volume = vol)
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
            slotDanmakuStates[slotIndex].value = emptyList()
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
            MultiViewTileSnapshot(
                slotIndex = idx,
                streamerId = sid,
                phase = phase,
                statusMessage = runtime?.message,
                audioEnabled = sid != null && shouldSlotEmitAudioLocked(idx),
                volume = sid?.let { tileVolumes[it] } ?: 1f,
                scaleMode = effectiveScaleModeLocked(sid),
                paused = isPaused,
                danmakuEnabled = idx in danmakuEnabledSlots,
                recentDanmaku = if (activeNow && !isPaused) runtime?.recentDanmaku.orEmpty() else emptyList(),
                qualityLabel = runtime?.qualityLabel,
                isLocalRelay = activeNow && !isPaused && runtime?.isLocalRelay == true && phase == MultiViewTilePhase.PLAYING,
                danmakuSurgeRatio = if (activeNow && !isPaused) runtime?.danmakuSurgeRatio ?: 0f else 0f,
                danmakuSurgeActive = activeNow && !isPaused && runtime?.danmakuSurgeActive == true && phase == MultiViewTilePhase.PLAYING,
                renderSpec = computeTileRenderSpec(layout, idx, qualityPreset, isFocused = focus == idx),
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
            soloMode = soloMode,
            globalMuted = globalMuted,
            soloSlotIndex = soloSlotIndex.coerceIn(0, count - 1),
            focusedSlotIndex = focus,
            poppedOut = poppedOut,
            popoutAlwaysOnTop = popoutAlwaysOnTop,
            popoutWidthDp = popoutWidthDp,
            popoutHeightDp = popoutHeightDp,
            scenes = scenes.toList(),
            active = activeNow,
            tiles = tiles,
        )
    }

    private fun loadPrefsLocked(prefs: MultiViewPrefs) {
        val clean = prefs.sanitized()
        layout = clean.layout
        qualityPreset = clean.qualityPreset
        scaleMode = clean.scaleMode
        tileScaleOverrides.clear()
        tileScaleOverrides.putAll(clean.tileScaleOverrides)
        autoFillLive = clean.autoFillLive
        autoReplaceOffline = clean.autoReplaceOffline
        directorCutMode = clean.directorCutMode
        autoFocusOnSurge = clean.autoFocusOnSurge
        soloMode = clean.soloMode
        globalMuted = clean.muted
        popoutAlwaysOnTop = clean.popoutAlwaysOnTop
        popoutWidthDp = clean.popoutWidthDp
        popoutHeightDp = clean.popoutHeightDp
        scenes.clear()
        scenes.addAll(clean.scenes)
        for (i in slotStreamerIds.indices) {
            slotStreamerIds[i] = clean.slotStreamerIds.getOrNull(i).orEmpty()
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
            scaleMode = scaleMode,
            tileScaleOverrides = tileScaleOverrides.toMap(),
            autoFillLive = autoFillLive,
            autoReplaceOffline = autoReplaceOffline,
            directorCutMode = directorCutMode,
            autoFocusOnSurge = autoFocusOnSurge,
            soloMode = soloMode,
            muted = globalMuted,
            tileVolumes = tileVolumes.toMap(),
            scenes = scenes.toList(),
            popoutAlwaysOnTop = popoutAlwaysOnTop,
            popoutWidthDp = popoutWidthDp,
            popoutHeightDp = popoutHeightDp,
        ).sanitized()
        if (MonitorHost.currentConfigOrNull() != null) {
            runCatching {
                MonitorHost.store.updateConfig { cfg ->
                    if (cfg.multiViewPrefs == snapshot) cfg else cfg.copy(multiViewPrefs = snapshot)
                }
            }
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            pendingVolumePersistJob?.cancel()
            pendingVolumePersistJob = null
            offlineSweepJob?.cancel()
            offlineSweepJob = null
            stopAllTilesLocked()
            audioMixer.setOutputActive(false)
            timerPrecisionLease?.close()
            timerPrecisionLease = null
            slotDirtyMask.set(0)
            for (i in 0 until MultiViewPrefs.MAX_SLOTS) {
                stagedFrames[i].set(null)
                stagedAudioLevelBits[i].set(0)
                slotFrameStates[i].value = null
                slotAudioLevelStates[i].floatValue = 0f
                slotDanmakuStates[i].value = emptyList()
            }
            runtimeBySlot.clear()
            multiListenSlots.clear()
            danmakuEnabledSlots.clear()
            pausedSlots.clear()
            offlineSinceBySlot.clear()
            screenVisible = false
            poppedOut = false
            shuttingDown = false
            initialized = false
            observerJob?.cancel()
            observerJob = null
            layout = MultiViewLayout.GRID_2X2
            qualityPreset = MultiViewQualityPreset.BALANCED
            scaleMode = MultiViewScaleMode.FIT
            tileScaleOverrides.clear()
            autoFillLive = false
            autoReplaceOffline = false
            directorCutMode = false
            autoFocusOnSurge = false
            lastAutoSurgeFocusMillis = 0L
            soloMode = true
            globalMuted = false
            soloSlotIndex = 0
            focusedSlotIndex = null
            popoutAlwaysOnTop = false
            popoutWidthDp = 1200
            popoutHeightDp = 740
            scenes.clear()
            for (i in slotStreamerIds.indices) slotStreamerIds[i] = ""
            tileVolumes.clear()
            latestStreamers = emptyList()
            latestStatuses = emptyMap()
            publishUiStateLocked()
        }
    }
}
