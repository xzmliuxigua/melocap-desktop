package com.liverec.desktop.multiview

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.LiveDanmakuHub
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInput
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
    val slotIndex: Int,
    val streamer: Streamer,
    private val ffmpegPath: String,
    private val renderSpec: MultiViewRenderSpec,
    private val scaleMode: MultiViewScaleMode,
    private val previewQualityCode: Int,
    private val audioMixer: MultiViewAudioMixer,
    private val scope: CoroutineScope,
    private val submitCleanup: (() -> Unit) -> Unit,
    private val onFrame: (ManagedSkiaFrame?) -> Unit = {},
    private val onAudioLevel: (Float) -> Unit = {},
    private val onSurgeTriggered: (Float) -> Unit = {},
    private val onStateChanged: (TileRuntimeState) -> Unit,
    private val hwaccelPreference: String? = defaultHwaccel(),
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

    data class TileRuntimeState(
        val phase: MultiViewTilePhase,
        val message: String? = null,
        val qualityLabel: String? = null,
        val isLocalRelay: Boolean = false,
        val danmakuSurgeRatio: Float = 0f,
        val danmakuSurgeActive: Boolean = false,
        val reconnectAttempt: Int = 0,
        val recentDanmaku: List<MultiViewLiveDanmaku> = emptyList(),
    )

    private val disposed = AtomicBoolean(false)
    private val stateLock = Any()
    private val skiaLock = Any()
    private val pendingRelease = ArrayDeque<ManagedSkiaFrame>(RETAINED_SKIA_FRAMES + 2)

    @Volatile private var currentProcess: Process? = null
    @Volatile private var currentServerSocket: ServerSocket? = null
    @Volatile private var currentClientSocket: Socket? = null
    @Volatile private var currentPacer: MultiViewFramePacer? = null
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
    private var lastSurgeRatio: Float = 0f
    private var lastSurgeActive: Boolean = false
    private var lastReconnectAttempt: Int = 0
    private val danmakuRing = ArrayDeque<MultiViewLiveDanmaku>(MAX_DANMAKU_ITEMS + 1)

    val isRunning: Boolean
        get() = !disposed.get() && videoJob?.isActive == true

    fun start(audioEnabled: Boolean, volume: Float, danmaku: Boolean, initialDelayMs: Long = 0L) {
        if (disposed.get()) return
        audioMixer.configureChannel(slotIndex, audioEnabled, volume)
        synchronized(stateLock) {
            danmakuEnabled = danmaku
        }
        publishState(MultiViewTilePhase.CONNECTING, message = null, reconnectAttempt = 0)
        videoJob = scope.launch(Dispatchers.IO) {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
                if (disposed.get()) return@launch
            }
            runStreamLoop()
        }
        if (danmaku) {
            ensureDanmakuSubscribed()
        }
    }

    fun setAudio(enabled: Boolean, volume: Float) {
        if (disposed.get()) return
        audioMixer.configureChannel(slotIndex, enabled, volume)
    }

    fun setDanmaku(enabled: Boolean) {
        if (disposed.get()) return
        val changed = synchronized(stateLock) {
            if (danmakuEnabled == enabled) false
            else {
                danmakuEnabled = enabled
                if (!enabled) {
                    danmakuRing.clear()
                }
                true
            }
        }
        if (!changed) return
        if (enabled) {
            ensureDanmakuSubscribed()
        } else {
            republishCurrentState()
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
            danmakuSub.also { danmakuSub = null }
        }
        runCatching { subToClose?.close() }
        audioMixer.clearChannel(slotIndex)
        smoothedLevel = 0f
        lastEmittedLevel = 0f
        onAudioLevel(0f)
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
            runCatching { cli?.close() }
            runCatching { srv?.close() }
            runCatching { proc?.terminatePlayerProcess() }
            releaseAllSkiaFrames()
        }
    }

    private class LocalPlaybackStartException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private suspend fun runStreamLoop() {
        var failures = 0
        var preferredMode = if (streamer.platform == PlatformId.MISSEVAN) PipeMode.AUDIO_ONLY else PipeMode.DUAL_AV
        var activeHwaccel: String? = hwaccelPreference?.takeIf { it.isNotBlank() }
        var skipLocalRelayUntilNanos = 0L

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
                val localStream = if (System.nanoTime() >= skipLocalRelayUntilNanos) {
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
                val candidates = buildCandidateInputs(stream, streamer.label)
                var anyMediaInRound = false
                var switchedModeOrHwaccel = false

                candidateLoop@ for ((candIndex, candidate) in candidates.withIndex()) {
                    if (disposed.get()) return
                    activeStreamUrl = if (usingLocalRelay) null else candidate.url
                    val candReportedSuccess = AtomicBoolean(false)
                    val notifySuccess: () -> Unit = {
                        reportedSuccess.set(true)
                        if (!usingLocalRelay && candReportedSuccess.compareAndSet(false, true)) {
                            runCatching { onStreamSuccess(streamer, candidate.url) }
                        }
                        scheduleDanmakuRadarAttach()
                    }

                    val outcome = pumpSingleConnection(candidate, preferredMode, activeHwaccel, notifySuccess)
                    if (disposed.get()) return

                    if (outcome.fallbackMode != null && outcome.fallbackMode != preferredMode) {
                        AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）自动切换为 ${outcome.fallbackMode}")
                        preferredMode = outcome.fallbackMode
                        switchedModeOrHwaccel = true
                        break@candidateLoop
                    }
                    if (!outcome.gotAnyMedia && activeHwaccel != null && preferredMode != PipeMode.AUDIO_ONLY && outcome.hwaccelFailed) {
                        AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）硬件解码($activeHwaccel)不可用，自动回退多核软解")
                        activeHwaccel = null
                        switchedModeOrHwaccel = true
                        break@candidateLoop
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

                if (switchedModeOrHwaccel) continue
                if (usingLocalRelay) {
                    val ranLongEnough = (System.nanoTime() - roundStartNanos) >= LOCAL_RELAY_HEALTHY_NANOS
                    if (!anyMediaInRound || !ranLongEnough) {
                        // 本地中继无数据或秒断：冷却 10s 避开死循环，立刻回退平台直连并按正常退避保护
                        skipLocalRelayUntilNanos = System.nanoTime() + LOCAL_RELAY_COOLDOWN_NANOS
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

    private data class PumpOutcome(
        val gotAnyMedia: Boolean,
        val fallbackMode: PipeMode? = null,
        val hwaccelFailed: Boolean = false,
    )

    private fun pumpSingleConnection(
        input: MediaInput.RemoteSingle,
        mode: PipeMode,
        hwaccel: String?,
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

        val args = buildLiveArgs(
            ffmpegPath = ffmpegPath,
            input = input,
            mode = mode,
            videoPort = server?.localPort ?: 0,
            width = renderSpec.width,
            height = renderSpec.height,
            fps = renderSpec.fps,
            scaleMode = scaleMode,
            hwaccel = if (needsVideo) hwaccel else null,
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

        val stderrLines = ArrayDeque<String>(10)
        val stderrThread = thread(isDaemon = true, name = "liverec-mv-err-$slotIndex") {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val clean = line.trim()
                        if (clean.isEmpty()) continue
                        synchronized(stderrLines) {
                            if (stderrLines.size >= 10) stderrLines.removeFirst()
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
                gotVideoFrame = pumpVideoSocket(server!!, process, onFirstMedia)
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
            if (mode == PipeMode.DUAL_AV) {
                if (gotAudioChunk.get()) {
                    // 流容器声明含视频轨但实际无视频帧（如假视频头音频台），主动降级为 AUDIO_ONLY 避免每 15s 断音重连
                    return PumpOutcome(gotAnyMedia = false, fallbackMode = PipeMode.AUDIO_ONLY)
                }
                val fallback = detectFallbackModeFromStderr(stderrSummary)
                if (fallback != null) {
                    return PumpOutcome(gotAnyMedia = false, fallbackMode = fallback)
                }
            }
            if (needsVideo && !hwaccel.isNullOrBlank() && detectHwaccelFailureFromStderr(stderrSummary)) {
                return PumpOutcome(gotAnyMedia = false, hwaccelFailed = true)
            }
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
        onFirstMedia: () -> Unit = {},
    ): Boolean {
        val gotFrame = AtomicBoolean(false)
        val connectionActive = AtomicBoolean(true)
        val pacer = MultiViewFramePacer(
            frameBytes = renderSpec.frameBytes,
            targetFps = renderSpec.fps,
            capacity = MultiViewFramePacer.DEFAULT_CAPACITY,
        )
        currentPacer = pacer
        val imageInfo = ImageInfo(
            renderSpec.width,
            renderSpec.height,
            ColorType.BGRA_8888,
            ColorAlphaType.OPAQUE,
        )
        val rowBytes = renderSpec.width * 4

        val presenterThread = thread(isDaemon = true, name = "liverec-mv-pace-$slotIndex") {
            pacer.runPresentationLoop { bytes ->
                if (disposed.get() || !connectionActive.get()) return@runPresentationLoop
                val frame = ManagedSkiaFrame(Image.makeRaster(imageInfo, bytes, rowBytes))
                if (!trackSkiaFrame(frame)) {
                    return@runPresentationLoop
                }
                if (!connectionActive.get() || disposed.get()) {
                    return@runPresentationLoop
                }
                onFrame(frame)
                if (connectionActive.get() && gotFrame.compareAndSet(false, true)) {
                    onFirstMedia()
                    publishState(
                        MultiViewTilePhase.PLAYING,
                        message = null,
                        qualityLabel = lastQualityLabel,
                        reconnectAttempt = 0,
                    )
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
        val subToClose = synchronized(stateLock) {
            radarAttachJob?.cancel()
            radarAttachJob = null
            surgeDecayJob?.cancel()
            surgeDecayJob = null
            lastSurgeActive = false
            lastSurgeRatio = 0f
            danmakuSub.also { danmakuSub = null }
        }
        runCatching { subToClose?.close() }
        onFrame(null)
        submitCleanup {
            releaseAllSkiaFrames()
        }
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
        var shouldPublish = false
        var triggeredRatio: Float? = null

        if (danmakuEnabled && (item.kind == DanmakuKind.CHAT || item.kind == DanmakuKind.SUPER_CHAT)) {
            val text = item.text.trim()
            if (text.isNotEmpty()) {
                val entry = MultiViewLiveDanmaku(
                    id = danmakuIdGen.incrementAndGet(),
                    user = item.user.trim(),
                    text = text,
                    colorRgb = 0xFFFFFF,
                    isSuperChat = item.kind == DanmakuKind.SUPER_CHAT,
                )
                synchronized(stateLock) {
                    if (danmakuEnabled) {
                        if (danmakuRing.size >= MAX_DANMAKU_ITEMS) danmakuRing.removeFirst()
                        danmakuRing.addLast(entry)
                        shouldPublish = true
                    }
                }
            }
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
                shouldPublish = true
                triggeredRatio = ratio
            }
        }

        if (shouldPublish) {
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
                danmakuSurgeRatio = lastSurgeRatio,
                danmakuSurgeActive = lastSurgeActive,
                reconnectAttempt = lastReconnectAttempt,
                recentDanmaku = danmakuRing.toList(),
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
                danmakuSurgeRatio = lastSurgeRatio,
                danmakuSurgeActive = lastSurgeActive,
                reconnectAttempt = reconnectAttempt,
                recentDanmaku = danmakuRing.toList(),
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
        private const val SOCKET_RECV_BUFFER = 4 shl 20 // 4MB（大于单帧 720p BGRA 3.69MB）
        private const val RETAINED_SKIA_FRAMES = 3 // 当前帧 + 2 帧缓冲，配合引用计数零 use-after-free 且即时释放
        private const val VU_EMIT_INTERVAL_NANOS = 80_000_000L // ~12.5Hz 平滑电平条，减少无效整窗重绘
        private const val VU_CHANGE_DEADBAND = 0.02f
        private const val MAX_DANMAKU_ITEMS = 4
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
                lower.contains("device creation failed") ||
                lower.contains("hardware device") ||
                lower.contains("failed setup for format")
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
        ): List<String> = buildList {
            val location = input.videoLocation()
            val cleanW = (width / 2 * 2).coerceAtLeast(2)
            val cleanH = (height / 2 * 2).coerceAtLeast(2)
            val cleanFps = fps.coerceIn(5, 60)
            addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
            // 绝不加 -flags low_delay（会禁用 FF_THREAD_FRAME 帧级多线程，2K60 软解慢 3.5 倍）
            addAll(listOf("-fflags", "nobuffer", "-analyzeduration", "1500000", "-probesize", "2000000"))
            val cleanHwaccel = hwaccel?.trim()?.takeIf { it.isNotEmpty() && mode != PipeMode.AUDIO_ONLY }
            if (cleanHwaccel != null) {
                addAll(listOf("-hwaccel", cleanHwaccel))
            }
            val pathNoQuery = location.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            if (pathNoQuery.endsWith(".m3u8")) {
                addAll(listOf("-live_start_index", "-1"))
            }
            addAll(input.decoderInputOptions(location, 0L))
            addAll(listOf("-i", location))

            if (mode == PipeMode.DUAL_AV || mode == PipeMode.VIDEO_ONLY) {
                val vf = when (scaleMode) {
                    MultiViewScaleMode.COVER ->
                        "setpts=PTS-STARTPTS,fps=$cleanFps,scale=$cleanW:$cleanH:force_original_aspect_ratio=increase:flags=fast_bilinear," +
                            "crop=$cleanW:$cleanH,setsar=1"
                    MultiViewScaleMode.FIT ->
                        "setpts=PTS-STARTPTS,fps=$cleanFps,scale=$cleanW:$cleanH:force_original_aspect_ratio=decrease:flags=fast_bilinear," +
                            "pad=$cleanW:$cleanH:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1"
                }
                addAll(listOf("-map", "0:V:0", "-an", "-sn", "-dn", "-fps_mode", "passthrough", "-vf", vf))
                addAll(listOf("-f", "rawvideo", "-pix_fmt", "bgra", "tcp://127.0.0.1:$videoPort"))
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
