package com.liverec.desktop.multiview

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClients
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.player.AudioOutput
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
import kotlin.math.min

/**
 * 监控室单格播放器：
 * - 零 `MediaProbe` 起播：FFmpeg 直接通过 `scale + pad + fps` 输出固定偶数画幅 `BGRA` 裸帧；
 * - 音画解耦 + 代际串行锁：切 Solo 或拖动音量条绝不重启画面，且消除并发双开/漏杀音频风险；
 * - Skia Native 时间窗 + 帧数双护盾：GOP 首包突发不挤爆在途绘制帧，退出与异常路径无原生内存泄漏；
 * - 支持纯音频平台/语音电台降级与单格按需轻量实时弹幕。
 */
internal class MultiViewTilePlayer(
    val slotIndex: Int,
    val streamer: Streamer,
    private val ffmpegPath: String,
    private val renderSpec: MultiViewRenderSpec,
    private val previewQualityCode: Int,
    private val scope: CoroutineScope,
    private val submitCleanup: (() -> Unit) -> Unit,
    private val onFrame: (ImageBitmap?) -> Unit = {},
    private val onStateChanged: (TileRuntimeState) -> Unit,
    private val streamResolver: suspend (Streamer, Int?) -> StreamInfo = { s, q ->
        Platforms.get(s.platform).resolveStream(s.roomId, q)
    },
) {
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
    private val audioLock = Any()
    private val skiaLock = Any()
    private val audioGeneration = AtomicLong(0L)
    private val pendingClose = ArrayDeque<TrackedSkiaImage>(RETAINED_SKIA_FRAMES + 4)

    @Volatile private var currentInput: MediaInput.RemoteSingle? = null
    @Volatile private var currentProcess: Process? = null
    @Volatile private var currentServerSocket: ServerSocket? = null
    @Volatile private var currentClientSocket: Socket? = null
    @Volatile private var audioOutput: AudioOutput? = null
    @Volatile private var audioWanted: Boolean = false
    @Volatile private var audioVolume: Float = 1f
    @Volatile private var audioStarting: Boolean = false
    @Volatile private var danmakuEnabled: Boolean = false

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
        synchronized(audioLock) {
            audioWanted = audioEnabled
            audioVolume = volume.coerceIn(0f, 1f)
        }
        synchronized(stateLock) {
            danmakuEnabled = danmaku
        }
        publishState(MultiViewTilePhase.CONNECTING, message = null, reconnectAttempt = 0)
        videoJob = scope.launch(Dispatchers.IO) {
            runVideoLoop()
        }
        if (danmaku) {
            startDanmakuJob()
        }
    }

    fun setAudio(enabled: Boolean, volume: Float) {
        if (disposed.get()) return
        val cleanVol = volume.coerceIn(0f, 1f)
        var toRelease: AudioOutput? = null
        var startInput: MediaInput.RemoteSingle? = null
        var startGen = 0L

        synchronized(audioLock) {
            if (disposed.get()) return
            audioWanted = enabled
            audioVolume = cleanVol
            val existing = audioOutput
            if (!enabled) {
                audioGeneration.incrementAndGet()
                audioStarting = false
                if (existing != null) {
                    audioOutput = null
                    toRelease = existing
                }
            } else if (existing != null) {
                existing.setVolume(cleanVol)
            } else if (!audioStarting) {
                val input = currentInput
                if (input != null) {
                    audioStarting = true
                    startInput = input
                    startGen = audioGeneration.incrementAndGet()
                }
            }
        }

        toRelease?.let { old -> submitCleanup { runCatching { old.release() } } }
        startInput?.let { input -> launchAudioStarter(input, startGen) }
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
        val audioToRelease: AudioOutput? = synchronized(audioLock) {
            audioGeneration.incrementAndGet()
            audioWanted = false
            audioStarting = false
            val old = audioOutput
            audioOutput = null
            old
        }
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
            runCatching { audioToRelease?.release() }
            runCatching { Thread.sleep(SKIA_CLOSE_GRACE_MS) }
            closeAllSkiaImages()
        }
    }

    private suspend fun runVideoLoop() {
        var failures = 0
        while (!disposed.get() && scope.isActive) {
            try {
                if (failures == 0) {
                    publishState(MultiViewTilePhase.CONNECTING, message = null, reconnectAttempt = 0)
                } else {
                    publishState(MultiViewTilePhase.RECONNECTING, message = null, reconnectAttempt = failures)
                }
                val resolvedQuality = previewQualityCode.takeIf { it != QUALITY_AUTO }
                val stream = streamResolver(streamer, resolvedQuality)
                if (disposed.get()) return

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
                currentInput = input
                lastQualityLabel = stream.qualityLabel

                restartAudioForNewInput(input)

                // 已知纯音频平台（猫耳 FM）直接进入纯音频监听卡
                if (streamer.platform == PlatformId.MISSEVAN) {
                    failures = 0
                    publishState(MultiViewTilePhase.AUDIO_ONLY, message = null, qualityLabel = stream.qualityLabel, reconnectAttempt = 0)
                    awaitAudioOnlyLifetime(stream)
                    continue
                }

                val gotAnyFrame = pumpSingleVideoStream(input)
                if (disposed.get()) return
                if (gotAnyFrame) {
                    failures = 1
                } else {
                    // 非猫耳 FM 的语音厅/纯音频直播：若视频解码无帧退出但独立音轨已正常出声，降级为纯音频监听卡而不报错杀音
                    val audioHealthy = synchronized(audioLock) {
                        val a = audioOutput
                        audioWanted && a != null && !a.failedBeforeSamples && !a.isExhausted
                    }
                    if (audioHealthy) {
                        failures = 0
                        onFrame(null)
                        publishState(MultiViewTilePhase.AUDIO_ONLY, message = null, qualityLabel = stream.qualityLabel, reconnectAttempt = 0)
                        awaitAudioOnlyLifetime(stream)
                        continue
                    }
                    failures++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: StreamNotAvailableException) {
                AppLog.i(TAG, "监控室格 #$slotIndex（${streamer.label}）暂未开播：${e.message}")
                teardownIdleResources()
                publishState(MultiViewTilePhase.OFFLINE, message = null, reconnectAttempt = 0)
                return
            } catch (e: Exception) {
                if (disposed.get()) return
                failures++
                AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）拉流异常（第 $failures 次）：${e.message}")
                if (failures >= MAX_CONSECUTIVE_ERRORS) {
                    teardownIdleResources()
                    publishState(MultiViewTilePhase.ERROR, message = null, reconnectAttempt = failures)
                    return
                }
            }

            if (disposed.get()) return
            val waitMs = backoffMillis(failures)
            publishState(MultiViewTilePhase.RECONNECTING, message = null, reconnectAttempt = failures)
            delay(waitMs)
        }
    }

    private fun teardownIdleResources() {
        stopAudioInternal()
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

    private suspend fun awaitAudioOnlyLifetime(stream: StreamInfo) {
        val totalWaitMs = if (stream.expiresAtMillis > 0L) {
            (stream.expiresAtMillis - System.currentTimeMillis()).coerceIn(30_000L, 15 * 60_000L)
        } else {
            10 * 60_000L
        }
        val deadline = System.currentTimeMillis() + totalWaitMs
        while (!disposed.get() && scope.isActive && System.currentTimeMillis() < deadline) {
            delay(AUDIO_HEALTH_POLL_MS)
            val needRestartAudio = synchronized(audioLock) {
                val a = audioOutput
                audioWanted && !audioStarting && a != null && (a.isExhausted || a.failedBeforeSamples)
            }
            if (needRestartAudio) {
                AppLog.i(TAG, "监控室格 #$slotIndex 纯音频流已断开，重新解析拉流")
                return
            }
        }
    }

    private fun pumpSingleVideoStream(input: MediaInput.RemoteSingle): Boolean {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply {
            soTimeout = ACCEPT_TIMEOUT_MS
        }
        currentServerSocket = server
        val args = buildLiveVideoArgs(
            ffmpegPath = ffmpegPath,
            input = input,
            port = server.localPort,
            width = renderSpec.width,
            height = renderSpec.height,
            fps = renderSpec.fps,
        )
        val process = try {
            ProcessBuilder(args)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .also { stripProxyEnv(it.environment()) }
                .start()
        } catch (e: Exception) {
            runCatching { server.close() }
            currentServerSocket = null
            throw IOException("FFmpeg start failed: ${e.message}", e)
        }
        currentProcess = process
        if (disposed.get()) {
            runCatching { server.close() }
            process.terminatePlayerProcess()
            currentProcess = null
            currentServerSocket = null
            return false
        }

        var gotFrame = false
        var lastAudioCheckNanos = System.nanoTime()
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
                    // 首包 GOP 突发时丢弃超频中间帧，避免短时间挤爆 Skia 原生保留窗导致绘制竞态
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
                        publishState(
                            MultiViewTilePhase.PLAYING,
                            message = null,
                            qualityLabel = lastQualityLabel,
                            reconnectAttempt = 0,
                        )
                    }

                    // 定期检查独立音轨健康状态，音轨单独断流时自动热重建音频
                    if (nowNanos - lastAudioCheckNanos >= AUDIO_HEALTH_CHECK_INTERVAL_NANOS) {
                        lastAudioCheckNanos = nowNanos
                        checkAndRecoverAudio(input)
                    }
                }
            }
        } catch (_: EOFException) {
            // 上游断流，交给外层重连循环
        } catch (_: SocketTimeoutException) {
            if (!disposed.get()) {
                AppLog.w(TAG, "监控室格 #$slotIndex（${streamer.label}）视频流超过 ${STREAM_READ_TIMEOUT_MS / 1000}s 无新帧，触发重连")
            }
        } finally {
            runCatching { currentClientSocket?.close() }
            currentClientSocket = null
            runCatching { server.close() }
            if (currentServerSocket === server) currentServerSocket = null
            if (currentProcess === process) currentProcess = null
            process.terminatePlayerProcess()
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
                    throw IOException("FFmpeg video exited early (exit=${runCatching { process.exitValue() }.getOrNull()})")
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

    private fun restartAudioForNewInput(input: MediaInput.RemoteSingle) {
        var oldAudio: AudioOutput? = null
        var startGen = 0L
        synchronized(audioLock) {
            if (disposed.get()) return
            oldAudio = audioOutput
            audioOutput = null
            if (audioWanted) {
                audioStarting = true
                startGen = audioGeneration.incrementAndGet()
            } else {
                audioStarting = false
                audioGeneration.incrementAndGet()
            }
        }
        oldAudio?.let { old -> submitCleanup { runCatching { old.release() } } }
        if (startGen > 0L) {
            launchAudioStarter(input, startGen)
        }
    }

    private fun checkAndRecoverAudio(input: MediaInput.RemoteSingle) {
        var oldAudio: AudioOutput? = null
        var startGen = 0L
        synchronized(audioLock) {
            if (disposed.get() || !audioWanted || audioStarting) return
            val existing = audioOutput ?: return
            if (!existing.isExhausted && !existing.failedBeforeSamples) return
            oldAudio = existing
            audioOutput = null
            audioStarting = true
            startGen = audioGeneration.incrementAndGet()
        }
        oldAudio?.let { old -> submitCleanup { runCatching { old.release() } } }
        if (startGen > 0L) {
            AppLog.i(TAG, "监控室格 #$slotIndex 独立音轨中断，正在热重建音频")
            launchAudioStarter(input, startGen)
        }
    }

    private fun launchAudioStarter(input: MediaInput.RemoteSingle, expectedGen: Long) {
        submitCleanup {
            val stillValid = synchronized(audioLock) {
                !disposed.get() && audioWanted && audioGeneration.get() == expectedGen
            }
            if (!stillValid) return@submitCleanup

            val initialVol = synchronized(audioLock) { audioVolume }
            val created = AudioOutput(ffmpegPath = ffmpegPath, input = input)
            created.setVolume(initialVol)
            created.start(startMillis = 0L, playbackSpeed = 1f, startPaused = false)

            var superseded: AudioOutput? = null
            val committed = synchronized(audioLock) {
                if (!disposed.get() && audioWanted && audioGeneration.get() == expectedGen) {
                    created.setVolume(audioVolume)
                    superseded = audioOutput
                    audioOutput = created
                    audioStarting = false
                    true
                } else {
                    if (audioGeneration.get() == expectedGen) audioStarting = false
                    false
                }
            }
            superseded?.let { runCatching { it.release() } }
            if (!committed) {
                runCatching { created.release() }
            }
        }
    }

    private fun stopAudioInternal() {
        val old = synchronized(audioLock) {
            audioGeneration.incrementAndGet()
            audioStarting = false
            val current = audioOutput
            audioOutput = null
            current
        } ?: return
        submitCleanup { runCatching { old.release() } }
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
                // 极端高帧率硬上限防 OOM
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
        private const val AUDIO_HEALTH_POLL_MS = 2_000L
        private const val AUDIO_HEALTH_CHECK_INTERVAL_NANOS = 4_000_000_000L
        private const val MAX_DANMAKU_ITEMS = 4
        private const val MAX_CONSECUTIVE_ERRORS = 6
        private const val INITIAL_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private val danmakuIdGen = AtomicLong(0L)

        internal fun buildLiveVideoArgs(
            ffmpegPath: String,
            input: MediaInput.RemoteSingle,
            port: Int,
            width: Int,
            height: Int,
            fps: Int,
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
            addAll(listOf("-i", location, "-map", "0:V:0", "-an", "-sn", "-dn"))
            addAll(
                listOf(
                    "-vf",
                    "scale=$cleanW:$cleanH:force_original_aspect_ratio=decrease:flags=fast_bilinear," +
                        "pad=$cleanW:$cleanH:(ow-iw)/2:(oh-ih)/2:color=black,fps=$cleanFps",
                ),
            )
            addAll(listOf("-f", "rawvideo", "-pix_fmt", "bgra", "tcp://127.0.0.1:$port"))
        }

        private fun stripProxyEnv(env: MutableMap<String, String>) {
            val blocked = setOf("http_proxy", "https_proxy", "all_proxy")
            env.keys.removeIf { it.lowercase(Locale.ROOT) in blocked }
        }
    }
}
