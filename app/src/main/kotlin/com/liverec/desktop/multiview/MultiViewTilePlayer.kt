package com.liverec.desktop.multiview

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.LiveDanmakuHub
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.player.LibMpvApi
import com.liverec.desktop.player.LibMpvRuntime
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.VideoColorSpace
import com.liverec.desktop.player.decoderInputOptions
import com.liverec.desktop.player.terminatePlayerProcess
import com.liverec.desktop.player.videoLocation
import com.liverec.desktop.recorder.LiveFlvRelayHub
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.min

/**
 * 专业导播级监控室单格播放器（单连接音画双管道架构）：
 * - 1 个直播间仅建立 1 条网络连接与 1 个 `ffmpeg.exe` 进程，同步解复用视频（TCP BGRA）与音频（`pipe:1` 48kHz PCM）；
 * - 彻底消除双连接音画不同步与 1~3 秒切声延迟：静音格照常计算 20ms RMS 电平驱动 VU 音频条，切 Solo < 20ms 瞬时出声；
 * - 支持 `FIT`（原比例完整显示）与 `COVER`（居中铺满裁切无黑边，专治抖音/口袋48 竖屏黑边）；
 * - 自动缺轨兜底：纯音频直播无缝回退 `AUDIO_ONLY`，无音轨直播无缝回退 `VIDEO_ONLY`。
 */
internal class MultiViewTilePlayer(
    slotIndex: Int,
    val streamer: Streamer,
    private val ffmpegPath: String,
    renderSpec: MultiViewRenderSpec,
    scaleMode: MultiViewScaleMode,
    private val previewQualityCode: Int,
    private val bypassLocalRelay: Boolean = false,
    private val audioMixer: MultiViewAudioMixer,
    private val scope: CoroutineScope,
    private val submitCleanup: (() -> Unit) -> Unit,
    private val onFrame: (ManagedSkiaFrame?) -> Unit = {},
    private val onAudioLevel: (Float) -> Unit = {},
    private val onHealthChanged: (MultiViewStreamHealth?) -> Unit = {},
    private val onDanmakuChanged: (List<MultiViewLiveDanmaku>) -> Unit = {},
    private val onLiveDanmakuChanged: (List<MultiViewLiveDanmakuEvent>) -> Unit = {},
    private val onRawDanmakuIncoming: ((Streamer, DanmakuItem) -> Unit)? = null,
    private val onSurgeTriggered: (Float) -> Unit = {},
    private val onStateChanged: (TileRuntimeState) -> Unit,
    initialAutoCatchUp: Boolean = false,
    initialAudioNormalize: Boolean = false,
    private val danmakuFilterProvider: () -> DanmakuFilterConfig = {
        MonitorHost.currentConfigOrNull()?.danmakuFilter ?: DanmakuFilterConfig()
    },
    private val hwaccelPreference: String? = defaultHwaccel(),
    private val mpvProvider: (String) -> LibMpvApi? = { ff -> LibMpvRuntime.loadOrNull(ff) },
    private val localRelayResolver: (Streamer) -> StreamInfo? = { s ->
        LiveFlvRelayHub.resolveLocalStream(s.sessionKey, "${s.platform.name}:${s.roomId}")
    },
    private val streamResolver: suspend (Streamer, Int?) -> StreamInfo = { s, q ->
        Platforms.get(s.platform).resolveStream(s.roomId, q)
    },
    private val onStreamFailure: (Streamer, String, String) -> Unit = { s, url, reason ->
        Platforms.get(s.platform).reportStreamFailure(s.roomId, url, reason)
    },
    private val onStreamSuccess: (Streamer, String) -> Unit = { s, url ->
        Platforms.get(s.platform).reportStreamSuccess(s.roomId, url)
    },
) {
    internal enum class PipeMode {
        DUAL_AV,
        AUDIO_ONLY,
        VIDEO_ONLY,
    }

    internal enum class VideoDecodeTier(val isNv12: Boolean, val hwaccelName: String?) {
        /** Windows 首选：d3d11va 硬解保留显存表面，先在显存句柄层 fps 降帧再 hwdownload NV12（省 72% CPU / 62.5% 流量）。 */
        D3D11_NV12(isNv12 = true, hwaccelName = "d3d11va"),
        /** B站 10-bit 真彩HDR 自动兜底：先在显存句柄层 fps 降帧再 hwdownload P010LE 转 NV12。 */
        D3D11_P010(isNv12 = true, hwaccelName = "d3d11va"),
        /** 通用回退：多核软解直出 NV12，由 GPU SkSL 着色器做色彩转换。 */
        SOFTWARE_NV12(isNv12 = true, hwaccelName = null),
        /** 极端显卡不支持 SkSL 着色器时的兜底 BGRA 路径。 */
        SOFTWARE_BGRA(isNv12 = false, hwaccelName = null),
    }

    data class TileRuntimeState(
        val phase: MultiViewTilePhase,
        val message: String? = null,
        val qualityLabel: String? = null,
        val isLocalRelay: Boolean = false,
        val candidateLineCount: Int = 1,
        val activeLineIndex: Int = 0,
        val danmakuSurgeRatio: Float = 0f,
        val danmakuSurgeActive: Boolean = false,
        val reconnectAttempt: Int = 0,
        val recentDanmaku: List<MultiViewLiveDanmaku> = emptyList(),
    )

    private enum class EngineMode {
        PENDING,
        LIBMPV,
        FFMPEG,
    }

    private val disposed = AtomicBoolean(false)
    private val stateLock = Any()
    private val sessionStateLock = Any()
    private val skiaLock = Any()
    private val pendingRelease = ArrayDeque<ManagedSkiaFrame>(RETAINED_SKIA_FRAMES + 2)

    @Volatile private var currentSlotIndex: Int = slotIndex
    @Volatile private var currentProcess: Process? = null
    @Volatile private var currentServerSocket: ServerSocket? = null
    @Volatile private var currentClientSocket: Socket? = null
    @Volatile private var currentPacer: MultiViewFramePacer? = null
    @Volatile private var currentMpvSession: LibMpvTileSession? = null
    @Volatile private var currentAudioEnabled: Boolean = false
    @Volatile private var currentVolume: Float = 1f
    @Volatile private var currentRenderSpec: MultiViewRenderSpec = renderSpec
    @Volatile private var currentScaleMode: MultiViewScaleMode = scaleMode
    @Volatile private var currentRenderSuspended: Boolean = false
    @Volatile private var currentAutoCatchUp: Boolean = initialAutoCatchUp
    @Volatile private var currentAudioNormalize: Boolean = initialAudioNormalize
    @Volatile private var engineMode: EngineMode = EngineMode.PENDING
    @Volatile private var preferredLineOffset: Int = 0
    @Volatile private var lineSwitchRequested: Boolean = false
    @Volatile private var skipLocalRelayUntilNanosVolatile: Long = 0L

    val slotIndex: Int
        get() = currentSlotIndex

    val supportsLiveEngineReuse: Boolean
        get() = !disposed.get() && engineMode != EngineMode.FFMPEG
    @Volatile private var danmakuEnabled: Boolean = false
    @Volatile private var smoothedLevel: Float = 0f
    @Volatile private var lastEmittedLevel: Float = -1f

    @Volatile private var videoJob: Job? = null
    private var danmakuSub: LiveDanmakuHub.Subscription? = null
    private var radarAttachJob: Job? = null
    private var surgeDecayJob: Job? = null
    private val surgeDetector: ReplayDanmakuSurgeDetector? = if (DanmakuClients.supports(streamer.platform)) {
        ReplayDanmakuSurgeDetector(
            sessionPlatform = streamer.platform,
            enabled = true,
            sensitivity = ReplaySurgeSensitivity.DEFAULT,
            cooldownSeconds = SURGE_COOLDOWN_SECONDS,
            warmupMillis = SURGE_WARMUP_MILLIS,
            minBufferedMillis = 0L,
            minCollectorWarmupMillis = SURGE_COLLECTOR_WARMUP_MILLIS,
            smartScoringEnabled = true,
        )
    } else {
        null
    }
    private var lastPhase: MultiViewTilePhase = MultiViewTilePhase.CONNECTING
    private var lastMessage: String? = null
    private var lastQualityLabel: String? = null
    @Volatile private var lastLocalRelay: Boolean = false
    @Volatile private var lastCandidateCount: Int = 1
    @Volatile private var lastActiveLineIndex: Int = 0
    private var lastSurgeRatio: Float = 0f
    private var lastSurgeActive: Boolean = false
    private var lastReconnectAttempt: Int = 0
    private val danmakuRing = ArrayDeque<MultiViewLiveDanmaku>(MAX_DANMAKU_ITEMS + 1)
    private val liveDanmakuRing = ArrayDeque<MultiViewLiveDanmakuEvent>(MAX_LIVE_DANMAKU_ITEMS + 1)
    private val liveDanmakuFilter = DanmakuFilter.LiveStreamFilter()

    val isRunning: Boolean
        get() = !disposed.get() && videoJob?.isActive == true

    /** 返回本播放器自身最新的运行态快照，供跨槽迁移时精确携带状态。 */
    fun currentRuntimeState(): TileRuntimeState = synchronized(stateLock) {
        TileRuntimeState(
            phase = lastPhase,
            message = lastMessage,
            qualityLabel = lastQualityLabel,
            isLocalRelay = lastLocalRelay,
            candidateLineCount = lastCandidateCount,
            activeLineIndex = lastActiveLineIndex,
            danmakuSurgeRatio = lastSurgeRatio,
            danmakuSurgeActive = lastSurgeActive,
            reconnectAttempt = lastReconnectAttempt,
            recentDanmaku = if (danmakuEnabled) danmakuRing.toList() else emptyList(),
        )
    }

    fun start(audioEnabled: Boolean, volume: Float, danmaku: Boolean, initialDelayMs: Long = 0L) {
        if (disposed.get()) return
        currentAudioEnabled = audioEnabled
        currentVolume = volume.coerceIn(0f, 1f)
        synchronized(stateLock) {
            danmakuEnabled = danmaku
        }
        publishState(MultiViewTilePhase.CONNECTING, message = null, reconnectAttempt = 0)
        // libmpv 动态库定位与加载放进 Dispatchers.IO，绝不在 Swing EDT 同步映射 128MB DLL 卡顿界面
        videoJob = scope.launch(Dispatchers.IO) {
            val mpvApi = runCatching { mpvProvider(ffmpegPath) }.getOrNull()
            val resolvedMode = if (mpvApi != null) EngineMode.LIBMPV else EngineMode.FFMPEG
            val abortBecauseSuspended = synchronized(sessionStateLock) {
                engineMode = resolvedMode
                if (disposed.get()) return@launch
                if (resolvedMode == EngineMode.FFMPEG) {
                    if (currentRenderSuspended) {
                        true
                    } else {
                        audioMixer.configureChannel(currentSlotIndex, currentAudioEnabled, currentVolume)
                        false
                    }
                } else {
                    audioMixer.clearChannel(currentSlotIndex)
                    false
                }
            }
            if (abortBecauseSuspended) return@launch
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
                if (disposed.get() || (resolvedMode == EngineMode.FFMPEG && currentRenderSuspended)) return@launch
            }
            runStreamLoop(mpvApi)
        }
        if (danmaku) {
            ensureDanmakuSubscribed()
        }
    }

    /** 跨槽迁移时热重绑槽位号（由控制器统一同步音频通道，避免互换槽位时互相覆盖）。 */
    fun rebindSlot(newSlotIndex: Int) {
        if (disposed.get()) return
        synchronized(sessionStateLock) {
            if (currentSlotIndex == newSlotIndex) return
            currentSlotIndex = newSlotIndex
            currentMpvSession?.updateSlotIndex(newSlotIndex)
        }
    }

    fun setAudio(enabled: Boolean, volume: Float) {
        if (disposed.get()) return
        synchronized(sessionStateLock) {
            currentAudioEnabled = enabled
            currentVolume = volume.coerceIn(0f, 1f)
            when (engineMode) {
                EngineMode.LIBMPV -> currentMpvSession?.updateAudio(enabled, currentVolume)
                EngineMode.FFMPEG -> audioMixer.configureChannel(currentSlotIndex, enabled, currentVolume)
                EngineMode.PENDING -> Unit
            }
        }
    }

    /** 若当前由进程内 `libmpv` 驱动（或正在完成 libmpv 启动），支持零重连瞬时切换 Fit / Cover。 */
    fun tryUpdateScaleModeLive(mode: MultiViewScaleMode): Boolean {
        if (disposed.get()) return false
        synchronized(sessionStateLock) {
            if (engineMode == EngineMode.FFMPEG) return false
            currentScaleMode = mode
            currentMpvSession?.updateScaleMode(mode)
            return true
        }
    }

    /** 若当前由进程内 `libmpv` 驱动（或正在完成 libmpv 启动），支持零重连瞬时热改输出分辨率与帧率。 */
    fun tryUpdateRenderSpecLive(spec: MultiViewRenderSpec): Boolean {
        if (disposed.get()) return false
        synchronized(sessionStateLock) {
            if (engineMode == EngineMode.FFMPEG) return false
            currentRenderSpec = spec
            currentMpvSession?.updateRenderSpec(spec)
            return true
        }
    }

    /** 暂停/恢复画面输出（仅对 `libmpv` 生效，用于聚焦保活其余格与切标签页热待机）。 */
    fun setRenderSuspended(suspended: Boolean) {
        if (disposed.get()) return
        synchronized(sessionStateLock) {
            currentRenderSuspended = suspended
            currentMpvSession?.setRenderSuspended(suspended)
        }
    }

    fun setAutoCatchUp(enabled: Boolean) {
        if (disposed.get()) return
        synchronized(sessionStateLock) {
            currentAutoCatchUp = enabled
            currentMpvSession?.setAutoCatchUp(enabled)
        }
    }

    fun setAudioNormalize(enabled: Boolean) {
        if (disposed.get()) return
        synchronized(sessionStateLock) {
            currentAudioNormalize = enabled
            currentMpvSession?.setAudioNormalize(enabled)
        }
    }

    fun triggerCatchUp(): Boolean {
        if (disposed.get()) return false
        val session = synchronized(sessionStateLock) { currentMpvSession } ?: return false
        session.triggerManualCatchUp()
        return true
    }

    /** 切换到下一条备用线路（同源中继中调用时短暂跳过中继并切平台备用线路）。 */
    fun switchNextLine(): Boolean {
        if (disposed.get()) return false
        val count = lastCandidateCount.coerceAtLeast(1)
        preferredLineOffset = (preferredLineOffset + 1) % count.coerceAtLeast(2)
        if (lastLocalRelay) {
            skipLocalRelayUntilNanosVolatile = System.nanoTime() + LOCAL_RELAY_COOLDOWN_NANOS
            lastLocalRelay = false
        }
        lineSwitchRequested = true
        val session = synchronized(sessionStateLock) { currentMpvSession }
        if (session != null) {
            session.requestStop()
        } else {
            runCatching { currentProcess?.terminatePlayerProcess() }
        }
        return true
    }

    /** 开录/开回放就绪后，将正在外网直连的 libmpv 预览平滑切至本地同源 FLV 通道（零黑屏省一半带宽）。 */
    fun trySwitchToLocalRelay(localStream: StreamInfo): Boolean {
        if (disposed.get() || bypassLocalRelay || lastLocalRelay) return false
        if (System.nanoTime() < skipLocalRelayUntilNanosVolatile) return false
        val session = synchronized(sessionStateLock) { currentMpvSession } ?: return false
        val switched = session.switchUrlSeamless(localStream.url, localRelay = true)
        if (switched) {
            lastLocalRelay = true
            if (!localStream.qualityLabel.isNullOrBlank()) {
                lastQualityLabel = localStream.qualityLabel
            }
            AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）已平滑切换至本地同源中继，释放重复外网拉流")
            republishCurrentState()
        }
        return switched
    }

    /** 实时更新弹幕过滤规则并立即裁剪已有聊天流/醒目留言缓存，确保屏蔽词/拉黑用户零滞留生效。 */
    fun reapplyDanmakuFilter(config: DanmakuFilterConfig) {
        if (disposed.get()) return
        val compiled = DanmakuFilter.compile(config)
        val snapshot: List<MultiViewLiveDanmakuEvent>? = synchronized(stateLock) {
            liveDanmakuFilter.updateConfig(config)
            if (!danmakuEnabled) return@synchronized null
            val before = liveDanmakuRing.size
            val iter = liveDanmakuRing.iterator()
            while (iter.hasNext()) {
                if (!compiled.acceptsStatic(iter.next().item)) {
                    iter.remove()
                }
            }
            if (liveDanmakuRing.size != before) liveDanmakuRing.toList() else null
        }
        if (snapshot != null && !disposed.get()) {
            onLiveDanmakuChanged(snapshot)
        }
    }

    fun setDanmaku(enabled: Boolean) {
        if (disposed.get()) return
        val changed = synchronized(stateLock) {
            if (danmakuEnabled == enabled) false
            else {
                danmakuEnabled = enabled
                if (!enabled) {
                    danmakuRing.clear()
                    liveDanmakuRing.clear()
                    liveDanmakuFilter.reset()
                }
                true
            }
        }
        if (!changed) return
        if (enabled) {
            ensureDanmakuSubscribed()
        } else {
            onDanmakuChanged(emptyList())
            onLiveDanmakuChanged(emptyList())
        }
    }

    fun stopAsync() {
        if (!disposed.compareAndSet(false, true)) return
        videoJob?.cancel()
        val subToClose = synchronized(stateLock) {
            radarAttachJob?.cancel()
            radarAttachJob = null
            surgeDecayJob?.cancel()
            surgeDecayJob = null
            danmakuRing.clear()
            liveDanmakuRing.clear()
            liveDanmakuFilter.reset()
            danmakuSub.also { danmakuSub = null }
        }
        audioMixer.clearChannel(slotIndex)
        smoothedLevel = 0f
        lastEmittedLevel = 0f
        onAudioLevel(0f)
        onHealthChanged(null)
        onDanmakuChanged(emptyList())
        onLiveDanmakuChanged(emptyList())
        val mpvSession = synchronized(sessionStateLock) {
            currentMpvSession.also { currentMpvSession = null }
        }
        val pacer = currentPacer
        currentPacer = null
        val proc = currentProcess
        currentProcess = null
        val srv = currentServerSocket
        currentServerSocket = null
        val cli = currentClientSocket
        currentClientSocket = null
        onFrame(null)
        pacer?.close()
        submitCleanup {
            runCatching { subToClose?.close() }
            runCatching { mpvSession?.requestStop() }
            runCatching { cli?.close() }
            runCatching { srv?.close() }
            runCatching { proc?.terminatePlayerProcess() }
            runCatching { mpvSession?.awaitFinished(2_000L) }
            releaseAllSkiaFrames()
        }
    }

    private class LocalPlaybackStartException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private suspend fun runStreamLoop(initialMpvApi: LibMpvApi?) {
        var mpvApi: LibMpvApi? = initialMpvApi
        var failures = 0
        var preferredMode = if (streamer.platform == PlatformId.MISSEVAN) PipeMode.AUDIO_ONLY else PipeMode.DUAL_AV
        var activeTier: VideoDecodeTier = resolveInitialDecodeTier(hwaccelPreference)

        while (!disposed.get() && scope.isActive) {
            var activeStreamUrl: String? = null
            val reportedSuccess = AtomicBoolean(false)
            try {
                if (failures == 0) {
                    publishState(MultiViewTilePhase.CONNECTING, message = null, reconnectAttempt = 0)
                } else {
                    publishState(MultiViewTilePhase.RECONNECTING, message = null, reconnectAttempt = failures)
                }
                val resolvedQuality = previewQualityCode.takeIf { it != QUALITY_AUTO }
                val localStream = if (!bypassLocalRelay && System.nanoTime() >= skipLocalRelayUntilNanosVolatile) {
                    runCatching { localRelayResolver(streamer) }.getOrNull()
                } else {
                    null
                }
                val usingLocalRelay: Boolean
                val stream = if (localStream != null) {
                    usingLocalRelay = true
                    localStream
                } else {
                    usingLocalRelay = false
                    streamResolver(streamer, resolvedQuality)
                }
                if (disposed.get()) return
                lastQualityLabel = stream.qualityLabel
                lastLocalRelay = usingLocalRelay

                val roundStartNanos = System.nanoTime()
                val rawCandidates = buildCandidateInputs(stream, streamer.label)
                lastCandidateCount = rawCandidates.size.coerceAtLeast(1)
                val startOffset = if (!usingLocalRelay && rawCandidates.size > 1) {
                    preferredLineOffset % rawCandidates.size
                } else {
                    0
                }
                val candidates = if (startOffset == 0) {
                    rawCandidates
                } else {
                    rawCandidates.drop(startOffset) + rawCandidates.take(startOffset)
                }
                var anyMediaInRound = false
                var switchedModeOrHwaccel = false

                candidateLoop@ for ((candIndex, candidate) in candidates.withIndex()) {
                    if (disposed.get()) return
                    lastActiveLineIndex = (startOffset + candIndex) % rawCandidates.size.coerceAtLeast(1)
                    activeStreamUrl = if (usingLocalRelay) null else candidate.url
                    val candReportedSuccess = AtomicBoolean(false)
                    val notifySuccess: () -> Unit = {
                        reportedSuccess.set(true)
                        if (!usingLocalRelay && candReportedSuccess.compareAndSet(false, true)) {
                            runCatching { onStreamSuccess(streamer, candidate.url) }
                        }
                        scheduleDanmakuRadarAttach()
                    }

                    val outcome = if (mpvApi != null) {
                        pumpWithLibMpv(
                            api = mpvApi,
                            input = candidate,
                            audioOnlyHint = preferredMode == PipeMode.AUDIO_ONLY,
                            isLocalRelay = usingLocalRelay,
                            onFirstMedia = notifySuccess,
                        )
                    } else {
                        pumpSingleConnection(candidate, preferredMode, activeTier, notifySuccess)
                    }
                    if (disposed.get()) return

                    if (outcome.libmpvInitFailed && mpvApi != null) {
                        AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）libmpv 运行期初始化失败，自动无缝回退 FFmpeg 管线")
                        mpvApi = null
                        val stopNow = synchronized(sessionStateLock) {
                            engineMode = EngineMode.FFMPEG
                            if (currentRenderSuspended) {
                                true
                            } else {
                                audioMixer.configureChannel(currentSlotIndex, currentAudioEnabled, currentVolume)
                                false
                            }
                        }
                        if (stopNow) return
                        switchedModeOrHwaccel = true
                        break@candidateLoop
                    }

                    if (outcome.fallbackMode != null && outcome.fallbackMode != preferredMode) {
                        AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）自动切换为 ${outcome.fallbackMode}")
                        preferredMode = outcome.fallbackMode
                        switchedModeOrHwaccel = true
                        break@candidateLoop
                    }
                    if (!outcome.gotAnyMedia && preferredMode != PipeMode.AUDIO_ONLY) {
                        val nextTier = nextDecodeTierOnFailure(
                            current = activeTier,
                            formatMismatch = outcome.hwDownloadFormatMismatch,
                            hwaccelFailed = outcome.hwaccelFailed,
                        )
                        if (nextTier != null) {
                            AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）解码通道 $activeTier 切换为 $nextTier")
                            activeTier = nextTier
                            switchedModeOrHwaccel = true
                            break@candidateLoop
                        }
                    }
                    if (outcome.gotAnyMedia) {
                        notifySuccess()
                        anyMediaInRound = true
                        break@candidateLoop
                    } else {
                        if (!usingLocalRelay) {
                            runCatching { onStreamFailure(streamer, candidate.url, "multiview_no_media") }
                        }
                        if (candIndex < candidates.lastIndex) {
                            AppLog.i(
                                TAG,
                                "监控室格 #$slotIndex（${streamer.label}）主节点无媒体数据，同轮切至备用线路 ${candIndex + 2}/${candidates.size}",
                            )
                        }
                    }
                }

                if (lineSwitchRequested) {
                    lineSwitchRequested = false
                    failures = 0
                    continue
                }
                if (switchedModeOrHwaccel) continue
                if (usingLocalRelay) {
                    val ranLongEnough = (System.nanoTime() - roundStartNanos) >= LOCAL_RELAY_HEALTHY_NANOS
                    if (!anyMediaInRound || !ranLongEnough) {
                        // 本地中继无数据或秒断：冷却 10s 避开死循环，立刻回退平台直连并按正常退避保护
                        skipLocalRelayUntilNanosVolatile = System.nanoTime() + LOCAL_RELAY_COOLDOWN_NANOS
                        lastLocalRelay = false
                        if (!anyMediaInRound) {
                            failures++
                            AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）本地同源通道暂不可用，冷却 10s 回退平台直连")
                            if (failures >= MAX_CONSECUTIVE_ERRORS) {
                                teardownIdleResources()
                                publishState(MultiViewTilePhase.ERROR, message = null, reconnectAttempt = failures)
                                return
                            }
                            delay(min(1_000L, backoffMillis(failures)))
                            continue
                        }
                    }
                }

                if (anyMediaInRound) {
                    val ranLongEnough = (System.nanoTime() - roundStartNanos) >= LOCAL_RELAY_HEALTHY_NANOS
                    failures = if (ranLongEnough) 1 else (failures + 1).coerceAtMost(MAX_CONSECUTIVE_ERRORS)
                } else {
                    failures++
                    if (failures >= MAX_CONSECUTIVE_ERRORS) {
                        AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）连续 $failures 次未收到媒体数据，停止重试")
                        teardownIdleResources()
                        publishState(MultiViewTilePhase.ERROR, message = null, reconnectAttempt = failures)
                        return
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: StreamNotAvailableException) {
                if (disposed.get()) return
                AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）暂未开播：${e.message}")
                teardownIdleResources()
                publishState(MultiViewTilePhase.OFFLINE, message = null, reconnectAttempt = 0)
                return
            } catch (e: Exception) {
                if (disposed.get()) return
                if (!reportedSuccess.get() && e !is LocalPlaybackStartException && scope.isActive) {
                    activeStreamUrl?.let { failedUrl ->
                        runCatching {
                            onStreamFailure(streamer, failedUrl, e.message ?: e.javaClass.simpleName)
                        }
                    }
                }
                failures++
                AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）拉流异常（第 $failures 次）：${e.message}")
                if (failures >= MAX_CONSECUTIVE_ERRORS) {
                    teardownIdleResources()
                    publishState(MultiViewTilePhase.ERROR, message = null, reconnectAttempt = failures)
                    return
                }
            }

            if (disposed.get()) return
            onAudioLevel(0f)
            val waitMs = backoffMillis(failures)
            publishState(MultiViewTilePhase.RECONNECTING, message = null, reconnectAttempt = failures)
            delay(waitMs)
        }
    }

    internal data class PumpOutcome(
        val gotAnyMedia: Boolean,
        val fallbackMode: PipeMode? = null,
        val hwaccelFailed: Boolean = false,
        val hwDownloadFormatMismatch: Boolean = false,
        val libmpvInitFailed: Boolean = false,
    )

    private fun pumpWithLibMpv(
        api: LibMpvApi,
        input: MediaInput.RemoteSingle,
        audioOnlyHint: Boolean,
        isLocalRelay: Boolean,
        onFirstMedia: () -> Unit,
    ): PumpOutcome {
        val session = LibMpvTileSession(
            api = api,
            slotIndex = slotIndex,
            label = streamer.label,
            renderSpec = currentRenderSpec,
            initialScaleMode = currentScaleMode,
            isLocalRelay = isLocalRelay,
            initialAudioEnabled = currentAudioEnabled,
            initialVolume = currentVolume,
            initialRenderSuspended = currentRenderSuspended,
            initialAutoCatchUp = currentAutoCatchUp,
            initialAudioNormalize = currentAudioNormalize,
            onAudioLevel = { lvl ->
                if (!disposed.get()) {
                    smoothedLevel = lvl
                    lastEmittedLevel = lvl
                    onAudioLevel(lvl)
                }
            },
            onHealthChanged = { health ->
                if (!disposed.get()) {
                    onHealthChanged(health)
                }
            },
            onFrame = { frame ->
                if (!trackSkiaFrame(frame) || disposed.get()) return@LibMpvTileSession
                onFrame(frame)
            },
            onFirstVideo = {
                if (disposed.get()) return@LibMpvTileSession
                // 异步回传状态更新，绝不在 libmpv 渲染线程同步抢占 MultiViewController.lock
                scope.launch(Dispatchers.Default) {
                    if (disposed.get()) return@launch
                    onFirstMedia()
                    val specNow = currentRenderSpec
                    AppLog.i(
                        TAG,
                        "监控室格 #$slotIndex（${streamer.label}）起播成功：engine=libmpv " +
                            "spec=${specNow.width}x${specNow.height}@${specNow.fps} " +
                            "quality=${lastQualityLabel ?: "-"} relay=$lastLocalRelay",
                    )
                    publishState(
                        MultiViewTilePhase.PLAYING,
                        message = null,
                        qualityLabel = lastQualityLabel,
                        reconnectAttempt = 0,
                    )
                }
            },
            onAudioOnly = {
                if (disposed.get()) return@LibMpvTileSession
                scope.launch(Dispatchers.Default) {
                    if (disposed.get()) return@launch
                    onFirstMedia()
                    onFrame(null)
                    publishState(
                        MultiViewTilePhase.AUDIO_ONLY,
                        message = null,
                        qualityLabel = lastQualityLabel,
                        reconnectAttempt = 0,
                    )
                }
            },
        )
        val shouldStop = synchronized(sessionStateLock) {
            if (disposed.get()) {
                true
            } else {
                currentMpvSession = session
                // 持 sessionStateLock 原子发布并补发最新槽位、音频、缩放、渲染规格、暂停态、自动追帧与响度均衡，杜绝 TOCTOU 覆盖
                session.updateSlotIndex(currentSlotIndex)
                session.updateAudio(currentAudioEnabled, currentVolume)
                session.updateScaleMode(currentScaleMode)
                session.updateRenderSpec(currentRenderSpec)
                session.setRenderSuspended(currentRenderSuspended)
                session.setAutoCatchUp(currentAutoCatchUp)
                session.setAudioNormalize(currentAudioNormalize)
                false
            }
        }
        if (shouldStop) {
            session.requestStop()
            return PumpOutcome(gotAnyMedia = false)
        }
        return try {
            val result = session.runBlocking(
                input = input,
                audioOnlyHint = audioOnlyHint,
                isDisposed = { disposed.get() },
            )
            PumpOutcome(gotAnyMedia = result.gotAnyMedia, libmpvInitFailed = result.initFailed)
        } finally {
            synchronized(sessionStateLock) {
                if (currentMpvSession === session) currentMpvSession = null
            }
        }
    }

    private fun pumpSingleConnection(
        input: MediaInput.RemoteSingle,
        mode: PipeMode,
        decodeTier: VideoDecodeTier,
        onFirstMedia: () -> Unit = {},
    ): PumpOutcome {
        val needsVideo = mode != PipeMode.AUDIO_ONLY
        val needsAudio = mode != PipeMode.VIDEO_ONLY

        val server = if (needsVideo) {
            ServerSocket().apply {
                receiveBufferSize = SOCKET_RECV_BUFFER
                soTimeout = ACCEPT_TIMEOUT_MS
                bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1)
            }
        } else {
            null
        }
        currentServerSocket = server

        val activeSpec = currentRenderSpec
        val activeScale = currentScaleMode
        val args = buildLiveArgs(
            ffmpegPath = ffmpegPath,
            input = input,
            mode = mode,
            videoPort = server?.localPort ?: 0,
            width = activeSpec.width,
            height = activeSpec.height,
            fps = activeSpec.fps,
            scaleMode = activeScale,
            hwaccel = if (needsVideo) decodeTier.hwaccelName else null,
            decodeTier = if (needsVideo) decodeTier else VideoDecodeTier.SOFTWARE_NV12,
        )

        val process = try {
            val pb = ProcessBuilder(args)
            if (!needsAudio) pb.redirectOutput(ProcessBuilder.Redirect.DISCARD)
            stripProxyEnv(pb.environment())
            pb.start()
        } catch (e: Exception) {
            runCatching { server?.close() }
            currentServerSocket = null
            throw LocalPlaybackStartException("FFmpeg start failed: ${e.message}", e)
        }
        currentProcess = process
        if (disposed.get()) {
            runCatching { server?.close() }
            process.terminatePlayerProcess()
            currentProcess = null
            currentServerSocket = null
            return PumpOutcome(gotAnyMedia = false)
        }

        val stderrLines = ArrayDeque<String>(STDERR_RING_CAPACITY)
        val stderrThread = thread(isDaemon = true, name = "liverec-mv-err-$slotIndex") {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val clean = line.trim()
                        if (clean.isEmpty()) continue
                        synchronized(stderrLines) {
                            if (stderrLines.size >= STDERR_RING_CAPACITY) stderrLines.removeFirst()
                            stderrLines.addLast(clean)
                        }
                    }
                }
            }
        }

        val gotAudioChunk = AtomicBoolean(false)
        val lastAudioActivityNanos = AtomicLong(System.nanoTime())
        val audioThread = if (needsAudio) {
            thread(isDaemon = true, name = "liverec-mv-pcm-$slotIndex") {
                pumpPcmStream(
                    process = process,
                    isAudioOnlyMode = mode == PipeMode.AUDIO_ONLY,
                    gotAudioFlag = gotAudioChunk,
                    lastActivityNanos = lastAudioActivityNanos,
                    onFirstMedia = onFirstMedia,
                )
            }
        } else {
            null
        }

        var gotVideoFrame = false
        try {
            if (mode == PipeMode.AUDIO_ONLY) {
                // 纯音频流增加无数据看门狗，避免 RTMP/HTTP 静默断链永久挂死
                val t = audioThread
                while (t != null && t.isAlive && !disposed.get()) {
                    t.join(1_000L)
                    if (!t.isAlive || disposed.get()) break
                    val idleNanos = System.nanoTime() - lastAudioActivityNanos.get()
                    val limitNanos = if (gotAudioChunk.get()) {
                        STREAM_READ_TIMEOUT_MS * 1_000_000L
                    } else {
                        ACCEPT_TOTAL_TIMEOUT_NANOS
                    }
                    if (idleNanos > limitNanos) {
                        AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）纯音频流超过 ${limitNanos / 1_000_000_000L}s 无新数据，触发重连")
                        break
                    }
                }
            } else {
                gotVideoFrame = pumpVideoSocket(server!!, process, decodeTier, activeSpec, onFirstMedia)
            }
        } finally {
            runCatching { currentClientSocket?.close() }
            currentClientSocket = null
            runCatching { server?.close() }
            if (currentServerSocket === server) currentServerSocket = null
            if (currentProcess === process) currentProcess = null
            process.terminatePlayerProcess()
            runCatching { audioThread?.join(300L) }
            runCatching { stderrThread.join(300L) }
            onAudioLevel(0f)
        }

        if (!gotVideoFrame && !disposed.get()) {
            val stderrSummary = synchronized(stderrLines) { stderrLines.joinToString("\n") }
            return classifyNoVideoFailure(
                mode = mode,
                decodeTier = decodeTier,
                gotAudioChunk = gotAudioChunk.get(),
                stderrSummary = stderrSummary,
            )
        }
        return PumpOutcome(gotAnyMedia = gotVideoFrame || gotAudioChunk.get())
    }

    private fun pumpPcmStream(
        process: Process,
        isAudioOnlyMode: Boolean,
        gotAudioFlag: AtomicBoolean,
        lastActivityNanos: AtomicLong,
        onFirstMedia: () -> Unit = {},
    ) {
        val buf = ByteArray(MultiViewAudioMixer.CHUNK_BYTES)
        var lastLevelEmitNanos = 0L
        try {
            val stream = BufferedInputStream(process.inputStream, MultiViewAudioMixer.CHUNK_BYTES * 4)
            while (!disposed.get()) {
                var offset = 0
                while (offset < buf.size) {
                    val n = stream.read(buf, offset, buf.size - offset)
                    if (n < 0) return
                    offset += n
                }
                if (disposed.get()) return
                val nowNanos = System.nanoTime()
                lastActivityNanos.set(nowNanos)
                if (gotAudioFlag.compareAndSet(false, true)) {
                    onFirstMedia()
                    if (isAudioOnlyMode) {
                        onFrame(null)
                        publishState(
                            MultiViewTilePhase.AUDIO_ONLY,
                            message = null,
                            qualityLabel = lastQualityLabel,
                            reconnectAttempt = 0,
                        )
                    }
                }
                audioMixer.pushPcm(slotIndex, buf)

                if (nowNanos - lastLevelEmitNanos >= VU_EMIT_INTERVAL_NANOS) {
                    lastLevelEmitNanos = nowNanos
                    val raw = MultiViewAudioMixer.computePcm16RmsLevel(buf, buf.size)
                    // 快上升、平滑回落，带 0.02f 死区减少无效整窗重绘
                    val next = if (raw >= smoothedLevel) {
                        smoothedLevel * 0.25f + raw * 0.75f
                    } else {
                        smoothedLevel * 0.72f + raw * 0.28f
                    }
                    val quantized = if (next < 0.015f) 0f else next
                    smoothedLevel = quantized
                    if (abs(quantized - lastEmittedLevel) >= VU_CHANGE_DEADBAND || (quantized == 0f && lastEmittedLevel != 0f)) {
                        lastEmittedLevel = quantized
                        onAudioLevel(quantized)
                    }
                }
            }
        } catch (_: IOException) {
            // 管道随进程关闭正常结束
        }
    }

    private fun pumpVideoSocket(
        server: ServerSocket,
        process: Process,
        decodeTier: VideoDecodeTier,
        activeSpec: MultiViewRenderSpec,
        onFirstMedia: () -> Unit = {},
    ): Boolean {
        val gotFrame = AtomicBoolean(false)
        val connectionActive = AtomicBoolean(true)
        val useNv12 = decodeTier.isNv12
        val frameSize = if (useNv12) activeSpec.nv12FrameBytes else activeSpec.frameBytes
        val pacer = MultiViewFramePacer(
            frameBytes = frameSize,
            targetFps = activeSpec.fps,
            capacity = MultiViewFramePacer.DEFAULT_CAPACITY,
        )
        currentPacer = pacer
        val bgraInfo = if (!useNv12) {
            ImageInfo(
                activeSpec.width,
                activeSpec.height,
                ColorType.BGRA_8888,
                ColorAlphaType.OPAQUE,
            )
        } else {
            null
        }
        val bgraRowBytes = activeSpec.width * 4
        var diagWindowStartNanos = System.nanoTime()
        var diagFramesInWindow = 0L
        var diagLastDropped = 0L
        var consecutiveBuildErrors = 0

        val presenterThread = thread(isDaemon = true, name = "liverec-mv-pace-$slotIndex") {
            pacer.runPresentationLoop { bytes ->
                if (disposed.get() || !connectionActive.get()) return@runPresentationLoop
                val frame = runCatching {
                    if (useNv12) {
                        ManagedSkiaFrame.fromNv12Bytes(
                            nv12Bytes = bytes,
                            width = activeSpec.width,
                            height = activeSpec.height,
                            colorSpace = VideoColorSpace.BT709,
                        )
                    } else {
                        ManagedSkiaFrame(Image.makeRaster(bgraInfo!!, bytes, bgraRowBytes))
                    }
                }.onFailure { err ->
                    consecutiveBuildErrors++
                    if (consecutiveBuildErrors == 1 || consecutiveBuildErrors >= MAX_CONSECUTIVE_FRAME_BUILD_ERRORS) {
                        AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）生成视频帧异常（连续 $consecutiveBuildErrors 次）：${err.message}")
                    }
                    if (consecutiveBuildErrors >= MAX_CONSECUTIVE_FRAME_BUILD_ERRORS) {
                        connectionActive.set(false)
                        pacer.close()
                        runCatching { currentClientSocket?.close() }
                    }
                }.getOrNull() ?: return@runPresentationLoop
                consecutiveBuildErrors = 0
                if (!trackSkiaFrame(frame)) {
                    return@runPresentationLoop
                }
                if (!connectionActive.get() || disposed.get()) {
                    return@runPresentationLoop
                }
                onFrame(frame)
                if (connectionActive.get() && gotFrame.compareAndSet(false, true)) {
                    onFirstMedia()
                    AppLog.i(
                        TAG,
                        "监控室格 #$slotIndex（${streamer.label}）起播成功：tier=$decodeTier " +
                            "spec=${activeSpec.width}x${activeSpec.height}@${activeSpec.fps} " +
                            "quality=${lastQualityLabel ?: "-"} relay=$lastLocalRelay",
                    )
                    publishState(
                        MultiViewTilePhase.PLAYING,
                        message = null,
                        qualityLabel = lastQualityLabel,
                        reconnectAttempt = 0,
                    )
                    diagWindowStartNanos = System.nanoTime()
                    diagFramesInWindow = 0L
                    diagLastDropped = pacer.droppedCount()
                } else {
                    diagFramesInWindow++
                    val now = System.nanoTime()
                    val elapsed = now - diagWindowStartNanos
                    if (elapsed >= DIAG_LOG_INTERVAL_NANOS) {
                        val actualFps = diagFramesInWindow * 1_000_000_000.0 / elapsed.toDouble()
                        val totalDropped = pacer.droppedCount()
                        val deltaDropped = totalDropped - diagLastDropped
                        AppLog.i(
                            TAG,
                            String.format(
                                Locale.ROOT,
                                "监控室格 #%d（%s）遥测：tier=%s target=%dx%d@%d actualFps=%.1f dropped=+%d(total=%d) q=%d relay=%s",
                                slotIndex,
                                streamer.label,
                                decodeTier.name,
                                activeSpec.width,
                                activeSpec.height,
                                activeSpec.fps,
                                actualFps,
                                deltaDropped,
                                totalDropped,
                                pacer.queuedCount(),
                                lastLocalRelay,
                            ),
                        )
                        diagWindowStartNanos = now
                        diagFramesInWindow = 0L
                        diagLastDropped = totalDropped
                    }
                }
            }
        }

        try {
            val socket = waitForAccept(server, process)
            currentClientSocket = socket
            runCatching { server.close() }
            currentServerSocket = null

            socket.use { sock ->
                sock.receiveBufferSize = SOCKET_RECV_BUFFER
                sock.tcpNoDelay = true
                sock.soTimeout = STREAM_READ_TIMEOUT_MS
                val stream = BufferedInputStream(sock.getInputStream(), SOCKET_RECV_BUFFER)

                while (!disposed.get()) {
                    val buf = pacer.borrowWriteBuffer()
                    try {
                        readFully(stream, buf)
                    } catch (t: Throwable) {
                        pacer.returnBuffer(buf)
                        throw t
                    }
                    if (disposed.get()) {
                        pacer.returnBuffer(buf)
                        break
                    }
                    pacer.enqueue(buf)
                }
            }
        } catch (_: EOFException) {
            // 上游断流，交由外层重试或回退检测
        } catch (_: SocketTimeoutException) {
            if (!disposed.get()) {
                AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）超过 ${STREAM_READ_TIMEOUT_MS / 1000}s 无新帧，触发重连")
            }
        } catch (e: IOException) {
            if (!disposed.get() && !gotFrame.get()) {
                // 等待 accept 期间提前退出，交给外层 stderr 回退检测（纯音频、无音轨或硬解不可用）
                return false
            }
            throw e
        } finally {
            connectionActive.set(false)
            pacer.close()
            if (currentPacer === pacer) currentPacer = null
            runCatching { presenterThread.join(400L) }
        }
        return gotFrame.get()
    }

    private fun waitForAccept(server: ServerSocket, process: Process): Socket {
        val deadline = System.nanoTime() + ACCEPT_TOTAL_TIMEOUT_NANOS
        while (!disposed.get()) {
            try {
                return server.accept()
            } catch (_: SocketTimeoutException) {
                if (!process.isAlive) {
                    throw IOException("FFmpeg exited early (exit=${runCatching { process.exitValue() }.getOrNull()})")
                }
                if (System.nanoTime() >= deadline) {
                    throw IOException("Timed out waiting for first live frame")
                }
            }
        }
        throw CancellationException("tile disposed")
    }

    private fun readFully(stream: BufferedInputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val n = stream.read(target, offset, target.size - offset)
            if (n < 0) throw EOFException("FFmpeg video stream EOF")
            offset += n
        }
    }

    private fun teardownIdleResources() {
        if (disposed.get()) return
        audioMixer.clearChannel(slotIndex)
        smoothedLevel = 0f
        lastEmittedLevel = 0f
        onAudioLevel(0f)
        onHealthChanged(null)
        onDanmakuChanged(emptyList())
        onLiveDanmakuChanged(emptyList())
        val subToClose = synchronized(stateLock) {
            radarAttachJob?.cancel()
            radarAttachJob = null
            surgeDecayJob?.cancel()
            surgeDecayJob = null
            lastSurgeActive = false
            lastSurgeRatio = 0f
            danmakuRing.clear()
            liveDanmakuRing.clear()
            liveDanmakuFilter.reset()
            danmakuSub.also { danmakuSub = null }
        }
        submitCleanup {
            runCatching { subToClose?.close() }
            releaseAllSkiaFrames()
        }
        onFrame(null)
    }

    private fun scheduleDanmakuRadarAttach() {
        if (disposed.get() || !DanmakuClients.supports(streamer.platform)) return
        synchronized(stateLock) {
            if (danmakuSub != null || radarAttachJob?.isActive == true) return
            radarAttachJob = scope.launch(Dispatchers.IO) {
                delay(RADAR_ATTACH_DELAY_MS)
                if (!disposed.get()) {
                    ensureDanmakuSubscribed()
                }
            }
        }
    }

    private fun ensureDanmakuSubscribed() {
        if (disposed.get() || !DanmakuClients.supports(streamer.platform)) return
        synchronized(stateLock) {
            if (danmakuSub != null) return
            danmakuSub = LiveDanmakuHub.subscribe(streamer.platform, streamer.roomId) { item ->
                handleIncomingDanmaku(item)
            }
        }
    }

    private fun handleIncomingDanmaku(item: DanmakuItem) {
        if (disposed.get()) return
        var danmakuSnapshot: List<MultiViewLiveDanmaku>? = null
        var liveEventsSnapshot: List<MultiViewLiveDanmakuEvent>? = null
        var shouldPublishState = false
        var triggeredRatio: Float? = null

        val filterCfg = danmakuFilterProvider()
        var passedWallFilter = true
        if (danmakuEnabled) {
            val nowMs = MultiViewDanmakuClock.nowMillis()
            val stamped = item.copy(atMillis = nowMs)
            synchronized(stateLock) {
                if (danmakuEnabled) {
                    liveDanmakuFilter.updateConfig(filterCfg)
                    if (liveDanmakuFilter.accept(stamped)) {
                        val seqId = danmakuIdGen.incrementAndGet()
                        liveDanmakuRing.addLast(MultiViewLiveDanmakuEvent(seqId = seqId, item = stamped))
                        while (liveDanmakuRing.isNotEmpty()) {
                            val head = liveDanmakuRing.first().item
                            val keepSc = head.kind == DanmakuKind.SUPER_CHAT &&
                                nowMs < head.atMillis + head.holdMillis.coerceAtLeast(30_000L)
                            if (!keepSc && nowMs - head.atMillis > LIVE_DANMAKU_RETENTION_MS) {
                                liveDanmakuRing.removeFirst()
                            } else {
                                break
                            }
                        }
                        if (liveDanmakuRing.size > MAX_LIVE_DANMAKU_ITEMS) {
                            val iter = liveDanmakuRing.iterator()
                            while (liveDanmakuRing.size > MAX_LIVE_DANMAKU_ITEMS && iter.hasNext()) {
                                val candidate = iter.next().item
                                val keepSc = candidate.kind == DanmakuKind.SUPER_CHAT &&
                                    nowMs < candidate.atMillis + candidate.holdMillis.coerceAtLeast(30_000L)
                                if (!keepSc) {
                                    iter.remove()
                                }
                            }
                            while (liveDanmakuRing.size > MAX_LIVE_DANMAKU_ITEMS) {
                                liveDanmakuRing.removeFirst()
                            }
                        }
                        liveEventsSnapshot = liveDanmakuRing.toList()
                    } else {
                        passedWallFilter = false
                    }
                }
            }
        }

        if (!disposed.get() && passedWallFilter) {
            onRawDanmakuIncoming?.invoke(streamer, item)
        }

        val detector = surgeDetector
        if (detector != null) {
            val decision = detector.onDanmaku(
                item = item,
                bufferedMillis = 60_000L,
                isBuffering = true,
                savingCount = 0,
                targetWindowMillis = 60_000L,
            )
            if (decision is ReplayDanmakuSurgeDetector.Decision.Triggered) {
                val ratio = decision.ratio.toFloat().coerceIn(1.5f, 99.9f)
                synchronized(stateLock) {
                    lastSurgeRatio = ratio
                    lastSurgeActive = true
                    surgeDecayJob?.cancel()
                    surgeDecayJob = scope.launch {
                        delay(SURGE_HIGHLIGHT_DURATION_MS)
                        if (disposed.get()) return@launch
                        val cleared = synchronized(stateLock) {
                            if (lastSurgeActive) {
                                lastSurgeActive = false
                                true
                            } else {
                                false
                            }
                        }
                        if (cleared) {
                            republishCurrentState()
                        }
                    }
                }
                shouldPublishState = true
                triggeredRatio = ratio
            }
        }

        if (liveEventsSnapshot != null && !disposed.get()) {
            onLiveDanmakuChanged(liveEventsSnapshot!!)
        }
        if (danmakuSnapshot != null && !disposed.get()) {
            onDanmakuChanged(danmakuSnapshot!!)
        }
        if (shouldPublishState) {
            republishCurrentState()
        }
        if (triggeredRatio != null && !disposed.get()) {
            onSurgeTriggered(triggeredRatio)
        }
    }

    private fun republishCurrentState() {
        val snap = synchronized(stateLock) {
            TileRuntimeState(
                phase = lastPhase,
                message = lastMessage,
                qualityLabel = lastQualityLabel,
                isLocalRelay = lastLocalRelay,
                candidateLineCount = lastCandidateCount,
                activeLineIndex = lastActiveLineIndex,
                danmakuSurgeRatio = lastSurgeRatio,
                danmakuSurgeActive = lastSurgeActive,
                reconnectAttempt = lastReconnectAttempt,
                recentDanmaku = emptyList(),
            )
        }
        if (!disposed.get()) {
            onStateChanged(snap)
        }
    }

    private fun trackSkiaFrame(frame: ManagedSkiaFrame): Boolean {
        val evicted = mutableListOf<ManagedSkiaFrame>()
        val accepted = synchronized(skiaLock) {
            if (disposed.get()) {
                evicted += frame
                false
            } else {
                pendingRelease.addLast(frame)
                while (pendingRelease.size > RETAINED_SKIA_FRAMES) {
                    evicted += pendingRelease.removeFirst()
                }
                true
            }
        }
        evicted.forEach { it.release() }
        return accepted
    }

    private fun releaseAllSkiaFrames() {
        val remaining = synchronized(skiaLock) {
            val copy = pendingRelease.toList()
            pendingRelease.clear()
            copy
        }
        remaining.forEach { it.release() }
    }

    private fun publishState(
        phase: MultiViewTilePhase,
        message: String? = null,
        qualityLabel: String? = lastQualityLabel,
        reconnectAttempt: Int = lastReconnectAttempt,
    ) {
        val snap = synchronized(stateLock) {
            lastPhase = phase
            lastMessage = message
            lastQualityLabel = qualityLabel
            lastReconnectAttempt = reconnectAttempt
            TileRuntimeState(
                phase = phase,
                message = message,
                qualityLabel = qualityLabel,
                isLocalRelay = lastLocalRelay,
                candidateLineCount = lastCandidateCount,
                activeLineIndex = lastActiveLineIndex,
                danmakuSurgeRatio = lastSurgeRatio,
                danmakuSurgeActive = lastSurgeActive,
                reconnectAttempt = reconnectAttempt,
                recentDanmaku = emptyList(),
            )
        }
        if (!disposed.get()) {
            onStateChanged(snap)
        }
    }

    private fun backoffMillis(failures: Int): Long {
        val exp = (failures - 1).coerceIn(0, 4)
        return min(INITIAL_BACKOFF_MS shl exp, MAX_BACKOFF_MS)
    }

    internal companion object {
        private const val TAG = "MultiViewTile"
        private const val ACCEPT_TIMEOUT_MS = 300
        private const val ACCEPT_TOTAL_TIMEOUT_NANOS = 15_000_000_000L
        private const val STREAM_READ_TIMEOUT_MS = 15_000
        private const val SOCKET_RECV_BUFFER = 4 shl 20 // 4MB（远大于单帧 1600x900 NV12 2.16MB）
        private const val RETAINED_SKIA_FRAMES = 3 // 当前帧 + 2 帧突发过渡余量（防止 60fps 突发或 UI 瞬顿触发过早释放闪黑，同时比原 4 帧省 25% 显存/原生内存）
        private const val STDERR_RING_CAPACITY = 40 // 保留完整双管道报错首行，避免 FFmpeg 收尾日志挤掉 [hwdownload]
        private const val MAX_CONSECUTIVE_FRAME_BUILD_ERRORS = 5
        private const val DIAG_LOG_INTERVAL_NANOS = 30_000_000_000L // 每 30 秒记录单格实测 FPS 与丢帧遥测
        private const val VU_EMIT_INTERVAL_NANOS = 80_000_000L // ~12.5Hz 平滑电平条，减少无效整窗重绘
        private const val VU_CHANGE_DEADBAND = 0.02f
        private const val MAX_DANMAKU_ITEMS = 4
        private const val MAX_LIVE_DANMAKU_ITEMS = 180
        private const val LIVE_DANMAKU_RETENTION_MS = 90_000L
        private const val RADAR_ATTACH_DELAY_MS = 1_500L
        private const val SURGE_WARMUP_MILLIS = 15_000L
        private const val SURGE_COLLECTOR_WARMUP_MILLIS = 10_000L
        private const val SURGE_COOLDOWN_SECONDS = 20
        private const val SURGE_HIGHLIGHT_DURATION_MS = 12_000L
        private const val MAX_CONSECUTIVE_ERRORS = 6
        private const val INITIAL_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val LOCAL_RELAY_COOLDOWN_NANOS = 10_000_000_000L
        private const val LOCAL_RELAY_HEALTHY_NANOS = 3_000_000_000L
        private val danmakuIdGen = AtomicLong(0L)

        internal fun defaultHwaccel(): String? {
            val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
            return if (os.contains("win")) "d3d11va" else null
        }

        internal fun resolveInitialDecodeTier(
            hwaccelPreference: String?,
            nv12Supported: Boolean = ManagedSkiaFrame.isNv12Supported(),
        ): VideoDecodeTier {
            if (!nv12Supported) return VideoDecodeTier.SOFTWARE_BGRA
            val cleanHw = hwaccelPreference?.trim()?.lowercase(Locale.ROOT)
            return if (cleanHw == "d3d11va") VideoDecodeTier.D3D11_NV12 else VideoDecodeTier.SOFTWARE_NV12
        }

        internal fun nextDecodeTierOnFailure(
            current: VideoDecodeTier,
            formatMismatch: Boolean,
            hwaccelFailed: Boolean,
        ): VideoDecodeTier? = when (current) {
            VideoDecodeTier.D3D11_NV12 -> when {
                formatMismatch -> VideoDecodeTier.D3D11_P010
                hwaccelFailed -> VideoDecodeTier.SOFTWARE_NV12
                else -> null
            }
            VideoDecodeTier.D3D11_P010 -> when {
                formatMismatch || hwaccelFailed -> VideoDecodeTier.SOFTWARE_NV12
                else -> null
            }
            VideoDecodeTier.SOFTWARE_NV12,
            VideoDecodeTier.SOFTWARE_BGRA,
            -> null
        }

        internal fun detectHwDownloadFormatMismatchFromStderr(stderr: String): Boolean {
            if (stderr.isBlank()) return false
            val lower = stderr.lowercase(Locale.ROOT)
            return lower.contains("invalid output format") && lower.contains("hwframe download") ||
                (lower.contains("hwdownload") && lower.contains("failed to configure output pad"))
        }

        internal fun buildCandidateInputs(stream: StreamInfo, displayName: String): List<MediaInput.RemoteSingle> {
            val result = ArrayList<MediaInput.RemoteSingle>(1 + stream.fallbacks.size)
            val seen = HashSet<String>()
            fun append(url: String, format: StreamFormat, headers: Map<String, String>) {
                val cleanUrl = url.trim()
                if (cleanUrl.isEmpty() || !seen.add(cleanUrl)) return
                val lowerUrl = cleanUrl.lowercase(Locale.ROOT)
                val isRtmp = format == StreamFormat.RTMP ||
                    lowerUrl.startsWith("rtmp://") ||
                    lowerUrl.startsWith("rtmps://") ||
                    lowerUrl.startsWith("rtmpt://") ||
                    lowerUrl.startsWith("rtmpe://")
                result += MediaInput.RemoteSingle(
                    url = cleanUrl,
                    displayName = displayName,
                    isLive = true,
                    headers = headers,
                    isRtmp = isRtmp,
                )
            }
            append(stream.url, stream.format, stream.headers)
            for (fb in stream.fallbacks) {
                append(fb.url, fb.format, fb.headers.ifEmpty { stream.headers })
            }
            return result
        }

        internal fun detectHwaccelFailureFromStderr(stderr: String): Boolean {
            if (stderr.isBlank()) return false
            val lower = stderr.lowercase(Locale.ROOT)
            return lower.contains("hwaccel") ||
                lower.contains("d3d11") ||
                lower.contains("dxva") ||
                lower.contains("hwdownload") ||
                lower.contains("device creation failed") ||
                lower.contains("hardware device") ||
                lower.contains("failed setup for format") ||
                lower.contains("impossible to convert between the formats") ||
                lower.contains("error reinitializing filters") ||
                lower.contains("error initializing filters")
        }

        /**
         * 统一判定“未收到任何视频帧”时的降级优先级（防双管道 10-bit HDR 被误降成纯音频）：
         * 1. 若 stderr 明确缺少视频轨/音轨（如 `0:v:0 matches no streams`），立即切换 `PipeMode`；
         * 2. 若当前仍在硬解通道（`D3D11_NV12` / `D3D11_P010`），优先识别 `hwdownload` 格式不匹配（10-bit HDR → `D3D11_P010`）
         *    或硬解/滤镜异常（→ `SOFTWARE_NV12`），绝不因音频轨先吐出 PCM 就提前短路成 `AUDIO_ONLY`；
         * 3. 仅当已落至软解仍只出音频不出画面（假视频头音频台）时，才降级 `PipeMode.AUDIO_ONLY`。
         */
        internal fun classifyNoVideoFailure(
            mode: PipeMode,
            decodeTier: VideoDecodeTier,
            gotAudioChunk: Boolean,
            stderrSummary: String,
        ): PumpOutcome {
            val needsVideo = mode != PipeMode.AUDIO_ONLY
            if (mode == PipeMode.DUAL_AV) {
                val explicitFallback = detectFallbackModeFromStderr(stderrSummary)
                if (explicitFallback != null) {
                    return PumpOutcome(gotAnyMedia = false, fallbackMode = explicitFallback)
                }
            }
            if (needsVideo && decodeTier.hwaccelName != null) {
                if (detectHwDownloadFormatMismatchFromStderr(stderrSummary)) {
                    return PumpOutcome(gotAnyMedia = false, hwDownloadFormatMismatch = true)
                }
                if (detectHwaccelFailureFromStderr(stderrSummary) || gotAudioChunk) {
                    return PumpOutcome(gotAnyMedia = false, hwaccelFailed = true)
                }
            }
            if (mode == PipeMode.DUAL_AV && gotAudioChunk) {
                return PumpOutcome(gotAnyMedia = false, fallbackMode = PipeMode.AUDIO_ONLY)
            }
            return PumpOutcome(gotAnyMedia = gotAudioChunk)
        }

        internal fun detectFallbackModeFromStderr(stderr: String): PipeMode? {
            if (stderr.isBlank()) return null
            val lower = stderr.lowercase(Locale.ROOT)
            if (lower.contains("0:v:0") && lower.contains("matches no streams")) {
                return PipeMode.AUDIO_ONLY
            }
            if (lower.contains("0:a:0") && lower.contains("matches no streams")) {
                return PipeMode.VIDEO_ONLY
            }
            if (lower.contains("out#1/s16le") && lower.contains("does not contain any stream")) {
                return PipeMode.VIDEO_ONLY
            }
            if (lower.contains("out#0/rawvideo") && lower.contains("does not contain any stream")) {
                return PipeMode.AUDIO_ONLY
            }
            return null
        }

        internal fun buildLiveArgs(
            ffmpegPath: String,
            input: MediaInput.RemoteSingle,
            mode: PipeMode,
            videoPort: Int,
            width: Int,
            height: Int,
            fps: Int,
            scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
            hwaccel: String? = null,
            decodeTier: VideoDecodeTier? = null,
        ): List<String> = buildList {
            val location = input.videoLocation()
            val cleanW = (width / 2 * 2).coerceAtLeast(2)
            val cleanH = (height / 2 * 2).coerceAtLeast(2)
            val cleanFps = fps.coerceIn(5, 60)
            val effectiveTier = decodeTier ?: when {
                mode == PipeMode.AUDIO_ONLY -> VideoDecodeTier.SOFTWARE_NV12
                hwaccel?.trim().equals("d3d11va", ignoreCase = true) -> VideoDecodeTier.D3D11_NV12
                else -> VideoDecodeTier.SOFTWARE_NV12
            }
            addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
            // 绝不加 -flags low_delay（禁用多线程软解）与 -fflags nobuffer（实测破坏 CDN 初始突发缓存，起播反慢 2.4s 且掉帧）
            addAll(listOf("-analyzeduration", "1500000", "-probesize", "2000000"))
            if (mode != PipeMode.AUDIO_ONLY) {
                when (effectiveTier) {
                    VideoDecodeTier.D3D11_NV12, VideoDecodeTier.D3D11_P010 -> {
                        // 显存保留 d3d11 表面，让 fps 滤镜先在显存句柄层面丢掉多余帧再 hwdownload，避免无意义 PCIe 回读
                        addAll(listOf("-hwaccel", "d3d11va", "-hwaccel_output_format", "d3d11"))
                    }
                    VideoDecodeTier.SOFTWARE_NV12, VideoDecodeTier.SOFTWARE_BGRA -> {
                        val customHw = hwaccel?.trim()?.takeIf { it.isNotEmpty() && !it.equals("d3d11va", ignoreCase = true) }
                        if (customHw != null) {
                            addAll(listOf("-hwaccel", customHw))
                        }
                    }
                }
            }
            val pathNoQuery = location.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            if (pathNoQuery.endsWith(".m3u8")) {
                addAll(listOf("-live_start_index", "-1"))
            }
            addAll(input.decoderInputOptions(location, 0L))
            addAll(listOf("-i", location))

            if (mode == PipeMode.DUAL_AV || mode == PipeMode.VIDEO_ONLY) {
                val hwDownloadStep = when (effectiveTier) {
                    VideoDecodeTier.D3D11_NV12 -> "hwdownload,format=nv12,"
                    VideoDecodeTier.D3D11_P010 -> "hwdownload,format=p010le,"
                    VideoDecodeTier.SOFTWARE_NV12, VideoDecodeTier.SOFTWARE_BGRA -> ""
                }
                val tailFmt = if (effectiveTier.isNv12) ",format=nv12" else ""
                val vf = when (scaleMode) {
                    MultiViewScaleMode.COVER ->
                        "setpts=PTS-STARTPTS,fps=$cleanFps,${hwDownloadStep}" +
                            "scale=$cleanW:$cleanH:force_original_aspect_ratio=increase:flags=fast_bilinear," +
                            "crop=$cleanW:$cleanH,setsar=1$tailFmt"
                    MultiViewScaleMode.FIT ->
                        "setpts=PTS-STARTPTS,fps=$cleanFps,${hwDownloadStep}" +
                            "scale=$cleanW:$cleanH:force_original_aspect_ratio=decrease:flags=fast_bilinear," +
                            "pad=$cleanW:$cleanH:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1$tailFmt"
                }
                val outPixFmt = if (effectiveTier.isNv12) "nv12" else "bgra"
                addAll(listOf("-map", "0:V:0", "-an", "-sn", "-dn", "-fps_mode", "passthrough", "-vf", vf))
                addAll(listOf("-f", "rawvideo", "-pix_fmt", outPixFmt, "tcp://127.0.0.1:$videoPort"))
            }

            if (mode == PipeMode.DUAL_AV || mode == PipeMode.AUDIO_ONLY) {
                addAll(
                    listOf(
                        "-map", "0:a:0", "-vn", "-sn", "-dn",
                        "-f", "s16le", "-acodec", "pcm_s16le",
                        "-ar", MultiViewAudioMixer.SAMPLE_RATE.toString(),
                        "-ac", MultiViewAudioMixer.CHANNELS.toString(),
                        "pipe:1",
                    ),
                )
            }
        }

        private fun stripProxyEnv(env: MutableMap<String, String>) {
            val blocked = setOf("http_proxy", "https_proxy", "all_proxy")
            env.keys.removeIf { it.lowercase(Locale.ROOT) in blocked }
        }
    }
}
