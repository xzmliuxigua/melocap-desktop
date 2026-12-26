package com.liverec.desktop.multiview

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.decoderInputOptions
import com.liverec.desktop.player.terminatePlayerProcess
import com.liverec.desktop.player.videoLocation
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
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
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
    private val onFrame: (ImageBitmap?) -> Unit = {},
    private val onAudioLevel: (Float) -> Unit = {},
    private val onStateChanged: (TileRuntimeState) -> Unit,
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
        val reconnectAttempt: Int = 0,
        val recentDanmaku: List<MultiViewLiveDanmaku> = emptyList(),
    )

    private data class TrackedSkiaImage(
        val image: Image,
        val createdAtNanos: Long,
    )

    private val disposed = AtomicBoolean(false)
    private val stateLock = Any()
    private val skiaLock = Any()
    private val pendingClose = ArrayDeque<TrackedSkiaImage>(RETAINED_SKIA_FRAMES + 4)

    @Volatile private var currentProcess: Process? = null
    @Volatile private var currentServerSocket: ServerSocket? = null
    @Volatile private var currentClientSocket: Socket? = null
    @Volatile private var danmakuEnabled: Boolean = false
    @Volatile private var smoothedLevel: Float = 0f

    @Volatile private var videoJob: Job? = null
    private var danmakuJob: Job? = null
    private var lastPhase: MultiViewTilePhase = MultiViewTilePhase.CONNECTING
    private var lastMessage: String? = null
    private var lastQualityLabel: String? = null
    private var lastReconnectAttempt: Int = 0
    private val danmakuRing = ArrayDeque<MultiViewLiveDanmaku>(MAX_DANMAKU_ITEMS + 1)

    val isRunning: Boolean
        get() = !disposed.get() && videoJob?.isActive == true

    fun start(audioEnabled: Boolean, volume: Float, danmaku: Boolean) {
        if (disposed.get()) return
        audioMixer.configureChannel(slotIndex, audioEnabled, volume)
        synchronized(stateLock) {
            danmakuEnabled = danmaku
        }
        publishState(MultiViewTilePhase.CONNECTING, message = null, reconnectAttempt = 0)
        videoJob = scope.launch(Dispatchers.IO) {
            runStreamLoop()
        }
        if (danmaku) {
            startDanmakuJob()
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
                    danmakuJob?.cancel()
                    danmakuJob = null
                    danmakuRing.clear()
                }
                true
            }
        }
        if (!changed) return
        if (enabled) {
            startDanmakuJob()
        } else {
            publishState(lastPhase, lastMessage, lastQualityLabel, lastReconnectAttempt)
        }
    }

    fun stopAsync() {
        if (!disposed.compareAndSet(false, true)) return
        videoJob?.cancel()
        synchronized(stateLock) {
            danmakuJob?.cancel()
            danmakuJob = null
        }
        audioMixer.clearChannel(slotIndex)
        smoothedLevel = 0f
        onAudioLevel(0f)
        val proc = currentProcess
        currentProcess = null
        val srv = currentServerSocket
        currentServerSocket = null
        val cli = currentClientSocket
        currentClientSocket = null
        onFrame(null)
        submitCleanup {
            runCatching { cli?.close() }
            runCatching { srv?.close() }
            runCatching { proc?.terminatePlayerProcess() }
            runCatching { Thread.sleep(SKIA_CLOSE_GRACE_MS) }
            closeAllSkiaImages()
        }
    }

    private class LocalPlaybackStartException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private suspend fun runStreamLoop() {
        var failures = 0
        var preferredMode = if (streamer.platform == PlatformId.MISSEVAN) PipeMode.AUDIO_ONLY else PipeMode.DUAL_AV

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
                val stream = streamResolver(streamer, resolvedQuality)
                if (disposed.get()) return
                activeStreamUrl = stream.url
                val notifySuccess: () -> Unit = {
                    if (reportedSuccess.compareAndSet(false, true)) {
                        runCatching { onStreamSuccess(streamer, stream.url) }
                    }
                }

                val lowerUrl = stream.url.lowercase(Locale.ROOT)
                val isRtmp = stream.format == StreamFormat.RTMP ||
                    lowerUrl.startsWith("rtmp://") ||
                    lowerUrl.startsWith("rtmps://") ||
                    lowerUrl.startsWith("rtmpt://") ||
                    lowerUrl.startsWith("rtmpe://")
                val input = MediaInput.RemoteSingle(
                    url = stream.url,
                    displayName = streamer.label,
                    isLive = true,
                    headers = stream.headers,
                    isRtmp = isRtmp,
                )
                lastQualityLabel = stream.qualityLabel

                val outcome = pumpSingleConnection(input, preferredMode, notifySuccess)
                if (disposed.get()) return

                if (outcome.fallbackMode != null && outcome.fallbackMode != preferredMode) {
                    AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）自动切换为 ${outcome.fallbackMode}")
                    preferredMode = outcome.fallbackMode
                    continue
                }
                if (outcome.gotAnyMedia) {
                    notifySuccess()
                    failures = 1
                } else {
                    runCatching { onStreamFailure(streamer, stream.url, "multiview_no_media") }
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
    )

    private fun pumpSingleConnection(
        input: MediaInput.RemoteSingle,
        mode: PipeMode,
        onFirstMedia: () -> Unit = {},
    ): PumpOutcome {
        val needsVideo = mode != PipeMode.AUDIO_ONLY
        val needsAudio = mode != PipeMode.VIDEO_ONLY

        val server = if (needsVideo) {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply { soTimeout = ACCEPT_TIMEOUT_MS }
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

        if (mode == PipeMode.DUAL_AV && !gotVideoFrame && !disposed.get()) {
            if (gotAudioChunk.get()) {
                // 流容器声明含视频轨但实际无视频帧（如假视频头音频台），主动降级为 AUDIO_ONLY 避免每 15s 断音重连
                return PumpOutcome(gotAnyMedia = false, fallbackMode = PipeMode.AUDIO_ONLY)
            }
            val stderrSummary = synchronized(stderrLines) { stderrLines.joinToString("\n") }
            val fallback = detectFallbackModeFromStderr(stderrSummary)
            if (fallback != null) {
                return PumpOutcome(gotAnyMedia = false, fallbackMode = fallback)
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
                    // 快上升、平滑回落，还原专业音频电平表手感
                    val next = if (raw >= smoothedLevel) {
                        smoothedLevel * 0.25f + raw * 0.75f
                    } else {
                        smoothedLevel * 0.72f + raw * 0.28f
                    }
                    smoothedLevel = if (next < 0.015f) 0f else next
                    onAudioLevel(smoothedLevel)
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
        var gotFrame = false
        var lastEmitNanos = 0L
        val minEmitIntervalNanos = (1_000_000_000L / renderSpec.fps.coerceIn(5, 60)) / 2L

        try {
            val socket = waitForAccept(server, process)
            currentClientSocket = socket
            runCatching { server.close() }
            currentServerSocket = null

            socket.use { sock ->
                sock.receiveBufferSize = SOCKET_RECV_BUFFER
                sock.soTimeout = STREAM_READ_TIMEOUT_MS
                val stream = BufferedInputStream(sock.getInputStream(), SOCKET_RECV_BUFFER)
                val frameSize = renderSpec.frameBytes
                val pool = Array(2) { ByteArray(frameSize) }
                var slot = 0
                val imageInfo = ImageInfo(
                    renderSpec.width,
                    renderSpec.height,
                    ColorType.BGRA_8888,
                    ColorAlphaType.OPAQUE,
                )
                val rowBytes = renderSpec.width * 4

                while (!disposed.get()) {
                    val buf = pool[slot]
                    slot = (slot + 1) and 1
                    readFully(stream, buf)
                    if (disposed.get()) break

                    val nowNanos = System.nanoTime()
                    if (gotFrame && nowNanos - lastEmitNanos < minEmitIntervalNanos) {
                        continue
                    }
                    lastEmitNanos = nowNanos

                    val skiaImage = Image.makeRaster(imageInfo, buf, rowBytes)
                    val bitmap = try {
                        skiaImage.toComposeImageBitmap()
                    } catch (t: Throwable) {
                        runCatching { skiaImage.close() }
                        throw t
                    }
                    if (!trackSkiaImage(skiaImage, nowNanos)) {
                        break
                    }
                    onFrame(bitmap)

                    if (!gotFrame) {
                        gotFrame = true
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
        } catch (_: EOFException) {
            // 上游断流，交由外层重试或回退检测
        } catch (_: SocketTimeoutException) {
            if (!disposed.get()) {
                AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）超过 ${STREAM_READ_TIMEOUT_MS / 1000}s 无新帧，触发重连")
            }
        } catch (e: IOException) {
            if (!disposed.get() && !gotFrame) {
                // 等待 accept 期间提前退出，交给外层 stderr 回退检测（纯音频或无音轨）
                return false
            }
            throw e
        }
        return gotFrame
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
        onAudioLevel(0f)
        synchronized(stateLock) {
            danmakuJob?.cancel()
            danmakuJob = null
        }
        onFrame(null)
        submitCleanup {
            runCatching { Thread.sleep(SKIA_CLOSE_GRACE_MS) }
            closeAllSkiaImages()
        }
    }

    private fun startDanmakuJob() {
        val startedAt = System.currentTimeMillis()
        val client = DanmakuClients.create(streamer.platform) { System.currentTimeMillis() - startedAt } ?: return
        val job = scope.launch(Dispatchers.IO) {
            try {
                client.run(streamer.roomId) { item ->
                    if (disposed.get() || !danmakuEnabled) return@run
                    if (item.kind != DanmakuKind.CHAT && item.kind != DanmakuKind.SUPER_CHAT) return@run
                    val text = item.text.trim()
                    if (text.isEmpty()) return@run
                    val entry = MultiViewLiveDanmaku(
                        id = danmakuIdGen.incrementAndGet(),
                        user = item.user.trim(),
                        text = text,
                        colorRgb = 0xFFFFFF,
                        isSuperChat = item.kind == DanmakuKind.SUPER_CHAT,
                    )
                    synchronized(stateLock) {
                        if (danmakuRing.size >= MAX_DANMAKU_ITEMS) danmakuRing.removeFirst()
                        danmakuRing.addLast(entry)
                    }
                    publishState(lastPhase, lastMessage, lastQualityLabel, lastReconnectAttempt)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "监控室格 #$slotIndex 实时弹幕已停止：${e.message}")
            }
        }
        synchronized(stateLock) {
            if (disposed.get() || !danmakuEnabled) {
                job.cancel()
            } else {
                danmakuJob?.cancel()
                danmakuJob = job
            }
        }
    }

    private fun trackSkiaImage(image: Image, nowNanos: Long): Boolean {
        val evicted = mutableListOf<Image>()
        val accepted = synchronized(skiaLock) {
            if (disposed.get()) {
                evicted += image
                false
            } else {
                pendingClose.addLast(TrackedSkiaImage(image, nowNanos))
                while (pendingClose.size > RETAINED_SKIA_FRAMES &&
                    nowNanos - pendingClose.first().createdAtNanos >= MIN_SKIA_RETENTION_NANOS
                ) {
                    evicted += pendingClose.removeFirst().image
                }
                while (pendingClose.size > MAX_RETAINED_SKIA_FRAMES) {
                    evicted += pendingClose.removeFirst().image
                }
                true
            }
        }
        evicted.forEach { runCatching { it.close() } }
        return accepted
    }

    private fun closeAllSkiaImages() {
        val remaining = synchronized(skiaLock) {
            val copy = pendingClose.map { it.image }
            pendingClose.clear()
            copy
        }
        remaining.forEach { runCatching { it.close() } }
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
        private const val SOCKET_RECV_BUFFER = 2 shl 20
        private const val RETAINED_SKIA_FRAMES = 5
        private const val MAX_RETAINED_SKIA_FRAMES = 14
        private const val MIN_SKIA_RETENTION_NANOS = 200_000_000L
        private const val SKIA_CLOSE_GRACE_MS = 120L
        private const val VU_EMIT_INTERVAL_NANOS = 40_000_000L // ~25fps 平滑电平条
        private const val MAX_DANMAKU_ITEMS = 4
        private const val MAX_CONSECUTIVE_ERRORS = 6
        private const val INITIAL_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private val danmakuIdGen = AtomicLong(0L)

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
        ): List<String> = buildList {
            val location = input.videoLocation()
            val cleanW = (width / 2 * 2).coerceAtLeast(2)
            val cleanH = (height / 2 * 2).coerceAtLeast(2)
            val cleanFps = fps.coerceIn(5, 60)
            addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
            addAll(listOf("-fflags", "nobuffer", "-flags", "low_delay", "-analyzeduration", "2000000", "-probesize", "2500000"))
            val pathNoQuery = location.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            if (pathNoQuery.endsWith(".m3u8")) {
                addAll(listOf("-live_start_index", "-1"))
            }
            addAll(input.decoderInputOptions(location, 0L))
            addAll(listOf("-i", location))

            if (mode == PipeMode.DUAL_AV || mode == PipeMode.VIDEO_ONLY) {
                val vf = when (scaleMode) {
                    MultiViewScaleMode.COVER ->
                        "fps=$cleanFps,scale=$cleanW:$cleanH:force_original_aspect_ratio=increase:flags=bilinear," +
                            "crop=$cleanW:$cleanH,setsar=1"
                    MultiViewScaleMode.FIT ->
                        "fps=$cleanFps,scale=$cleanW:$cleanH:force_original_aspect_ratio=decrease:flags=bilinear," +
                            "pad=$cleanW:$cleanH:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1"
                }
                addAll(listOf("-map", "0:V:0", "-an", "-sn", "-dn", "-vf", vf))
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
