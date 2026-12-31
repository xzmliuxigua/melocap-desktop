package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.min

enum class SplitSegmentRequestStatus {
    QUEUED,
    ALREADY_PENDING,
    NOT_READY,
    NOT_RECORDING,
    UNSUPPORTED,
}

sealed interface SplitSegmentOutcome {
    data class Completed(val file: File, val durationMillis: Long) : SplitSegmentOutcome
    data object TimedOut : SplitSegmentOutcome
    data object Cancelled : SplitSegmentOutcome
}

data class SplitSegmentSubmission(
    val status: SplitSegmentRequestStatus,
    val completion: Deferred<SplitSegmentOutcome>? = null,
)

interface FlvTagSink {
    /** 处理一条已完成时间戳归一化且脚本头已清理的 FLV Tag，返回写入/计费字节数。 */
    fun onTag(tag: FlvTag, outTs: Long, wallClockMillis: Long): Long

    /** 重连或原始时间戳大幅跳变导致流边界重置时回调。 */
    fun onStreamReset(reason: String) {}

    /** 拉流结束时收尾。 */
    fun close(finalOutTs: Long) {}
}

/**
 * FLV 直播流录制器。
 *
 * 核心机制：
 * 1. 全局输出时间轴单调递增，跨重连把服务端的计时接续在上一段末尾。
 * 2. 单分段文件时间轴归零（fileTs = outTs - segmentStartOutTs）。
 * 3. 分段对齐：分段到达设定时长后置位 pendingRotate，等待下一个关键帧（IDR）才切段，并重写缓存的 Sequence Headers（不按文件大小强制切段）。
 * 4. 防僵死与防跳变看门狗：流时间戳停滞超过 60s 主动断流重连；相邻 tag 时间戳前跳或回退超 15s 按断流重新计基准。
 * 5. 支持 FLV 直拉与 TS/HLS 经 FFmpeg 零重编码实时解复用为 FLV 管道。
 */
class FlvRecorder(
    private val sessionDir: File,
    private val resolve: suspend () -> StreamInfo,
    private val client: OkHttpClient = Http.client,
    @Volatile
    private var segmentMillis: Long = DEFAULT_SEGMENT_MILLIS,
    @Suppress("UNUSED_PARAMETER") maxSegmentBytes: Long = DEFAULT_MAX_SEGMENT_BYTES,
    private val stallTimeoutMillis: Long = STALL_TIMEOUT_MILLIS,
    private val ffmpegBinProvider: () -> String = {
        com.liverec.desktop.core.BundledToolPaths.resolveFfmpegPath("")
    },
    private val tagSink: FlvTagSink? = null,
    private val pipeIdleTimeoutMillis: Long = PIPE_IDLE_TIMEOUT_MILLIS,
    private val onStreamFailure: ((StreamInfo, String) -> Unit)? = null,
    private val onStreamSuccess: ((StreamInfo) -> Unit)? = null,
) {

    // 保留原来以 FFmpeg provider 尾随 lambda 传参的写法。
    constructor(
        sessionDir: File,
        resolve: suspend () -> StreamInfo,
        client: OkHttpClient = Http.client,
        segmentMillis: Long = DEFAULT_SEGMENT_MILLIS,
        maxSegmentBytes: Long = DEFAULT_MAX_SEGMENT_BYTES,
        stallTimeoutMillis: Long = STALL_TIMEOUT_MILLIS,
        ffmpegBinProvider: () -> String,
    ) : this(
        sessionDir,
        resolve,
        client,
        segmentMillis,
        maxSegmentBytes,
        stallTimeoutMillis,
        ffmpegBinProvider,
        null,
        PIPE_IDLE_TIMEOUT_MILLIS,
        null,
        null,
    )

    private val _stats = MutableStateFlow(RecorderStats())
    val stats: StateFlow<RecorderStats> = _stats.asStateFlow()

    /**
     * 每个已完成分段的时长（文件名 → 毫秒）。
     *
     * 用 `maxOutputTs` 差值而不是 `SegmentWriter.durationMillis()`：后者是 `last-first`，
     * 每段会丢一个帧间隔，长场次累计下来会漂出几百毫秒，
     * 字幕与密度图都会跟着错位。
     */
    private val finishedSpans = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Long>>())

    /**
     * 一个分段正式落盘后回调（文件，该段在整场时间轴上的起点）。
     * 录制期自动字幕挂在这里；不设回调时什么都不发生。
     * **回调必须非阻塞** —— 它在录制主循环的收尾路径上。
     */
    @Volatile
    var onSegmentClosed: ((File, Long) -> Unit)? = null

    /**
     * 可选本地录看同源扇出钩子：每次归一化 FLV Tag 与流边界重置时做非阻塞内存推送，绝不影响写盘速度。
     */
    @Volatile
    var onRelayTag: ((FlvTag, Long) -> Unit)? = null

    @Volatile
    var onRelayReset: (() -> Unit)? = null

    /** 拷一份已完成分段的「文件名 → 时长」，按完成顺序。 */
    fun segmentDurations(): List<Pair<String, Long>> = synchronized(finishedSpans) { finishedSpans.toList() }

    /** 自首个实际写入的媒体帧起的标签时间轴位置。录制、弹幕与字幕各自的时基不变。 */
    fun currentTimelineMillis(): Long = markerPositionMillis

    /** 当前全局输出时间轴位置（毫秒），供弹幕等对时使用，不受状态流节流影响。 */
    fun currentOutputDurationMillis(): Long = maxOutputTs.coerceAtLeast(0L)

    /** 是否已有手动切段请求正在等待下一个关键帧。 */
    fun isSplitPending(): Boolean = pendingManualSplit.get() != null

    /**
     * 录制运行期热更新目标分段时长（毫秒）。传 `<= 0` 或 [Long.MAX_VALUE] 表示不切割。
     * 调短且当前分段已超限时会在下一个关键帧无损切段；调长或改为不切割则撤销挂起的定时切段。
     */
    fun updateSegmentMillis(newSegmentMillis: Long) {
        val normalized = if (newSegmentMillis <= 0L) Long.MAX_VALUE else newSegmentMillis
        val previous = segmentMillis
        if (previous == normalized) return
        segmentMillis = normalized
        val desc = if (normalized == Long.MAX_VALUE) "不切割" else "${normalized / 1000}s"
        val prevDesc = if (previous == Long.MAX_VALUE) "不切割" else "${previous / 1000}s"
        AppLog.i(TAG, "分段时长已实时更新：$prevDesc → $desc")
    }

    /**
     * 请求在下一个关键帧（视频 IDR / 纯音频帧）无损切出当前分段并无缝开启下一段。
     * 即使当前配置为「不切割」也生效；首帧媒体负载尚未落盘时返回 [SplitSegmentRequestStatus.NOT_READY]。
     */
    fun requestSegmentSplit(): SplitSegmentSubmission {
        if (tagSink != null) return SplitSegmentSubmission(SplitSegmentRequestStatus.UNSUPPORTED)
        if (!running || stopped) return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_RECORDING)
        if (!segmentReadyForSplit) return SplitSegmentSubmission(SplitSegmentRequestStatus.NOT_READY)
        val deferred = CompletableDeferred<SplitSegmentOutcome>()
        if (!pendingManualSplit.compareAndSet(null, deferred)) {
            return SplitSegmentSubmission(SplitSegmentRequestStatus.ALREADY_PENDING, pendingManualSplit.get())
        }
        // 竞态兜底（完整 Dekker 屏障）：若恰好在 CAS 之后进入停录、收尾或切段重置，立即回滚避免遗留到新分段或永久挂起
        if (!running || stopped || !segmentReadyForSplit) {
            if (pendingManualSplit.compareAndSet(deferred, null)) {
                deferred.complete(SplitSegmentOutcome.Cancelled)
                val status = if (!running || stopped) {
                    SplitSegmentRequestStatus.NOT_RECORDING
                } else {
                    SplitSegmentRequestStatus.NOT_READY
                }
                return SplitSegmentSubmission(status)
            }
        }
        AppLog.i(TAG, "已登记手动切段请求，等待下一个关键帧无损封口")
        return SplitSegmentSubmission(SplitSegmentRequestStatus.QUEUED, deferred)
    }

    /**
     * 超时取消指定的挂起切段请求：仅当当前仍是该次请求时原子清空，避免误取消后续新的切段请求。
     */
    fun cancelPendingSplitAsTimedOut(expected: CompletableDeferred<SplitSegmentOutcome>): Boolean {
        if (pendingManualSplit.compareAndSet(expected, null)) {
            AppLog.w(TAG, "手动切段等待关键帧超时，已自动取消等待")
            expected.complete(SplitSegmentOutcome.TimedOut)
            publishStatsNow()
            return true
        }
        return false
    }

    var onFinishing: (() -> Unit)? = null
    private var firstMarkerFrameOutTs: Long? = null
    private val pendingManualSplit = AtomicReference<CompletableDeferred<SplitSegmentOutcome>?>(null)

    @Volatile
    private var segmentReadyForSplit = false

    @Volatile
    private var running = false

    @Volatile
    private var startedAtMillis = 0L

    @Volatile
    private var firstTagAtMillis = 0L

    @Volatile
    private var bytesTotal = 0L

    @Volatile
    private var currentSegmentBytes = 0L

    @Volatile
    private var segmentsOpened = 0

    @Volatile
    private var segmentsFinished = 0

    @Volatile
    private var reconnects = 0

    @Volatile
    private var reconnecting = false

    @Volatile
    private var reconnectAttempt = 0

    @Volatile
    private var kbps = 0

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var markerPositionMillis = 0L

    private var lastStatsPublishNanos = 0L

    @Volatile
    private var stopped = false

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeProcess: Process? = null

    private var segment: SegmentWriter? = null
    private var segmentSeq = 0
    private var segmentHasFrames = false
    private var segmentMediaFrames = 0

    @Volatile
    private var maxOutputTs = -1L
    private var connectionOffset = 0L
    private var hasConnectedBefore = false
    private var segmentStartOutTs = 0L

    private var pendingRotate = false
    private var pendingRotateArmedOutTs = -1L
    private var lastVideoMediaOutTs = -1L
    var videoAbsentFallbackMillis: Long = VIDEO_ABSENT_FALLBACK_MILLIS
    private var pendingConfigRotate = false
    private var awaitingKeyframeAfterReset = false
    private var awaitingVideoKeyframe = false
    private var headerDeclaresVideo = false
    private var seenVideo = false
    private var segmentHasVideoConfig = false
    private var segmentHasAudioConfig = false
    private var tagsSeen = 0L
    private var connectionTagsSeen = 0L

    private var scriptTag: FlvTag? = null
    private var videoConfig: FlvTag? = null
    private var audioConfig: FlvTag? = null

    private var lastSpeedSampleAt = 0L
    private var lastSpeedSampleBytes = 0L

    suspend fun run() {
        val startedAt = System.currentTimeMillis()
        startedAtMillis = startedAt
        running = true
        publishStatsNow()
        lastSpeedSampleAt = startedAt
        if (tagSink == null) AppLog.i(TAG, "开始录制 → ${sessionDir.absolutePath}")
        else AppLog.i(TAG, "开始缓存 FLV 流")

        var consecutiveFailures = 0
        var deadConnections = 0
        try {
            while (!stopped && currentCoroutineContext().isActive) {
                var healthyInRound = false
                var allCandidatesClosedShort = false
                try {
                    val info = resolve()
                    val candidates = buildCandidateStreams(info)
                    var triedAny = false
                    var everyTriedClosedShort = true

                    for ((index, entry) in candidates.withIndex()) {
                        if (stopped || !currentCoroutineContext().isActive) break
                        val candidate = entry.info
                        triedAny = true
                        if (index == 0) {
                            AppLog.i(TAG, "取到流：${candidate.qualityLabel ?: candidate.format} ${candidate.url.take(80)}…")
                        } else {
                            val labelSuffix = entry.label
                                ?.takeIf { it.isNotBlank() }
                                ?.let { "（$it）" }
                                ?: ""
                            AppLog.i(
                                TAG,
                                "切换备用线路 $index/${candidates.size - 1}$labelSuffix：${candidate.url.take(80)}…",
                            )
                        }

                        var attemptPulled = 0L
                        var attemptClosedByServer = false
                        var attemptError: Exception? = null
                        val reportedHealthy = AtomicBoolean(false)
                        val markHealthy: () -> Unit = {
                            if (reportedHealthy.compareAndSet(false, true)) {
                                runCatching { onStreamSuccess?.invoke(candidate) }
                            }
                        }
                        try {
                            val result = pullOnce(candidate, markHealthy)
                            attemptPulled = result.bytes
                            attemptClosedByServer = result.closedByServer
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: StreamNotAvailableException) {
                            throw e
                        } catch (e: Exception) {
                            attemptError = e
                            if (!stopped) {
                                lastError = e.message ?: e.javaClass.simpleName
                                publishStatsNow()
                                AppLog.w(TAG, "拉流中断：${e.message}", e)
                            }
                        }

                        if (stopped || !currentCoroutineContext().isActive) {
                            everyTriedClosedShort = false
                            break
                        }

                        if (reportedHealthy.get() || attemptPulled >= HEALTHY_BYTES) {
                            healthyInRound = true
                            everyTriedClosedShort = false
                            markHealthy()
                            // 当前线路已稳定拉流；即使后续因 IOException 断流也不误冷却或复用陈旧备用流，直接重新 resolve()
                            break
                        }

                        val isShortServerClose = attemptError == null && attemptClosedByServer
                        if (!isShortServerClose) {
                            everyTriedClosedShort = false
                        }

                        val failureReason = when {
                            attemptError != null -> attemptError.message ?: attemptError.javaClass.simpleName
                            attemptClosedByServer -> "server_eof_short(${attemptPulled}B)"
                            else -> "unhealthy_disconnect(${attemptPulled}B)"
                        }
                        runCatching { onStreamFailure?.invoke(candidate, failureReason) }

                        if (index < candidates.lastIndex) {
                            AppLog.w(
                                TAG,
                                "当前线路拉流异常（$failureReason），同轮立即尝试下一条备用线路（${index + 1}/${candidates.size - 1}）",
                            )
                        }
                    }

                    allCandidatesClosedShort = triedAny && everyTriedClosedShort && !healthyInRound
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: StreamNotAvailableException) {
                    AppLog.i(TAG, "平台报告没有可用流（${e.message}），判定直播已结束")
                    lastError = e.message
                    publishStatsNow()
                    break
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    publishStatsNow()
                    AppLog.w(TAG, "拉流中断：${e.message}", e)
                }

                if (stopped || !currentCoroutineContext().isActive) break

                deadConnections = if (allCandidatesClosedShort) deadConnections + 1 else 0
                if (deadConnections >= MAX_DEAD_CONNECTIONS) {
                    AppLog.i(TAG, "连续 $deadConnections 次连上就被关闭，判定直播已结束")
                    break
                }

                if (healthyInRound) consecutiveFailures = 0 else consecutiveFailures++
                reconnects++
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    val message = "连续 $consecutiveFailures 次拉流失败，停止录制"
                    lastError = message
                    reconnecting = false
                    reconnectAttempt = 0
                    publishStatsNow()
                    AppLog.e(TAG, message)
                    break
                }

                reconnecting = true
                reconnectAttempt = consecutiveFailures.coerceAtLeast(1)
                kbps = 0
                publishStatsNow()

                val wait = backoffMillis(consecutiveFailures)
                AppLog.i(TAG, "${wait / 1000} 秒后重连（连续失败 $consecutiveFailures 次）")
                delay(wait)
            }
        } finally {
            reconnecting = false
            reconnectAttempt = 0
            if (tagSink == null) {
                try {
                    onFinishing?.invoke()
                } finally {
                    closeSegment()
                }
            } else {
                try {
                    tagSink.close(maxOutputTs.coerceAtLeast(0L))
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    AppLog.w(TAG, "FLV Tag Sink 收尾失败：${e.message}", e)
                }
            }
            val outputMillis = maxOutputTs.coerceAtLeast(0L)
            running = false
            segmentReadyForSplit = false
            pendingManualSplit.getAndSet(null)?.complete(SplitSegmentOutcome.Cancelled)
            kbps = 0
            currentSegmentBytes = 0L
            publishStatsNow()
            AppLog.i(
                TAG,
                "录制结束，共 ${RecordingStorage.formatSize(bytesTotal)}，" +
                    "$segmentsFinished 个分段，视频时长 ${outputMillis / 1000}s",
            )
        }
    }

    private fun terminateProcessTree(proc: Process) {
        runCatching {
            proc.toHandle().descendants().forEach { child ->
                runCatching { child.destroyForcibly() }
            }
        }
        runCatching { if (proc.isAlive) proc.destroyForcibly() }
        runCatching { proc.inputStream.close() }
    }

    fun stop() {
        stopped = true
        activeCall?.cancel()
        activeProcess?.let(::terminateProcessTree)
    }

    private data class CandidateStream(
        val info: StreamInfo,
        val label: String?,
    )

    private fun buildCandidateStreams(primary: StreamInfo): List<CandidateStream> {
        if (primary.fallbacks.isEmpty()) return listOf(CandidateStream(primary, null))
        val out = ArrayList<CandidateStream>(1 + primary.fallbacks.size)
        val seen = HashSet<String>(1 + primary.fallbacks.size)
        out += CandidateStream(primary, null)
        seen += primary.url
        for (fb in primary.fallbacks) {
            if (fb.url.isBlank() || !seen.add(fb.url)) continue
            out += CandidateStream(
                info = primary.copy(
                    url = fb.url,
                    format = fb.format,
                    headers = fb.headers,
                    fallbacks = emptyList(),
                ),
                label = fb.label,
            )
        }
        return out
    }

    private suspend fun pullOnce(info: StreamInfo, onHealthy: () -> Unit): PullResult = withContext(Dispatchers.IO) {
        if (info.format == StreamFormat.TS ||
            info.format == StreamFormat.RTMP ||
            info.url.startsWith("rtmp://", ignoreCase = true) ||
            info.url.startsWith("rtmps://", ignoreCase = true)
        ) {
            return@withContext pullTsOnce(info, onHealthy)
        }
        val request = Request.Builder()
            .url(info.url)
            .apply {
                info.headers.forEach { (name, value) ->
                    // 纵深防御：CDN 拉流绝不允许携带账号 Cookie
                    if (!name.equals("Cookie", ignoreCase = true)) {
                        header(name, value)
                    }
                }
            }
            .build()

        val call = client.newCall(request)
        activeCall = call
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} ${response.message}")
                }
                val served = response.request.url
                val origin = info.url.toHttpUrlOrNull()
                val hop = if (origin != null && served.host != origin.host) {
                    "（经重定向 → ${served.host}）"
                } else {
                    ""
                }
                AppLog.i(TAG, "连接建立：HTTP ${response.code} ${response.header("Content-Type") ?: ""}$hop")

                val body = response.body ?: throw IOException("HTTP 响应体为空")
                consumeFlvSource(body.source(), onHealthy)
            }
        } finally {
            activeCall = null
        }
    }

    private suspend fun pullTsOnce(info: StreamInfo, onHealthy: () -> Unit): PullResult {
        val ffmpegBin = ffmpegBinProvider()
        val isRtmp = info.format == StreamFormat.RTMP ||
            info.url.startsWith("rtmp://", ignoreCase = true) ||
            info.url.startsWith("rtmps://", ignoreCase = true)
        val cmd = buildList {
            add(ffmpegBin)
            add("-nostdin")
            add("-hide_banner")
            add("-loglevel"); add("error")
            val safeHeaders = info.headers.filterKeys { !it.equals("Cookie", ignoreCase = true) }
            if (!isRtmp && safeHeaders.isNotEmpty()) {
                val headerText = safeHeaders.entries.joinToString("\r\n") { (k, v) ->
                    "${k.replace("\r", "").replace("\n", "")}: ${v.replace("\r", "").replace("\n", "")}"
                } + "\r\n"
                add("-headers"); add(headerText)
            }
            if (!isRtmp) {
                add("-rw_timeout"); add("15000000")
            }
            add("-i"); add(info.url)
            add("-c"); add("copy")
            add("-f"); add("flv")
            add("pipe:1")
        }
        AppLog.i(TAG, if (isRtmp) "启动 FFmpeg RTMP→FLV 管道拉流" else "启动 FFmpeg TS→FLV 管道拉流")
        val process = ProcessBuilder(cmd)
            .redirectErrorStream(false)
            .start()
        activeProcess = process
        val cancelHandle = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
            if (cause != null) terminateProcessTree(process)
        }
        if (stopped || !currentCoroutineContext().isActive) {
            cancelHandle?.dispose()
            activeProcess = null
            terminateProcessTree(process)
            return PullResult(0L, closedByServer = false)
        }

        val stderrTail = ArrayDeque<String>(12)
        val stderrThread = thread(isDaemon = true, name = "ffmpeg-ts-stderr") {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val clean = line.trim()
                        if (clean.isEmpty()) continue
                        synchronized(stderrTail) {
                            if (stderrTail.size >= 12) stderrTail.removeFirst()
                            stderrTail.addLast(clean)
                        }
                    }
                }
            }
        }

        val lastPipeActivityNanos = AtomicLong(System.nanoTime())
        val pipeWatchdogTriggered = AtomicBoolean(false)

        try {
            val trackedStream: InputStream = object : FilterInputStream(process.inputStream) {
                override fun read(): Int {
                    val v = super.read()
                    if (v >= 0) lastPipeActivityNanos.set(System.nanoTime())
                    return v
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n > 0) lastPipeActivityNanos.set(System.nanoTime())
                    return n
                }
            }
            val source = trackedStream.source().buffer()
            var streamError: IOException? = null
            val result = coroutineScope {
                val watchdogJob = if (pipeIdleTimeoutMillis > 0L) {
                    val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(pipeIdleTimeoutMillis)
                    val pollMillis = minOf(1_000L, (pipeIdleTimeoutMillis / 4L).coerceAtLeast(50L))
                    launch(Dispatchers.Default) {
                        while (!stopped && isActive) {
                            delay(pollMillis)
                            if (System.nanoTime() - lastPipeActivityNanos.get() >= timeoutNanos) {
                                pipeWatchdogTriggered.set(true)
                                AppLog.w(
                                    TAG,
                                    "FFmpeg 拉流管道已 ${pipeIdleTimeoutMillis / 1000}s 未输出新数据，强制终止僵死子进程并触发重连",
                                )
                                terminateProcessTree(process)
                                break
                            }
                        }
                    }
                } else {
                    null
                }
                try {
                    consumeFlvSource(source, onHealthy)
                } catch (e: IOException) {
                    if (stopped) return@coroutineScope PullResult(0L, closedByServer = false)
                    streamError = e
                    PullResult(0L, closedByServer = false)
                } finally {
                    watchdogJob?.cancel()
                    runCatching { source.close() }
                }
            }
            if (pipeWatchdogTriggered.get() && !stopped) {
                stderrThread.join(500)
                val detail = synchronized(stderrTail) { stderrTail.joinToString(" | ") }
                val suffix = if (detail.isNotEmpty()) "：$detail" else ""
                throw IOException("FFmpeg 拉流管道超过 ${pipeIdleTimeoutMillis / 1000}s 无数据$suffix", streamError)
            }
            val exited = process.waitFor(3, TimeUnit.SECONDS)
            if (exited && !stopped && process.exitValue() != 0 && result.bytes == 0L) {
                stderrThread.join(500)
                val detail = synchronized(stderrTail) { stderrTail.joinToString(" | ") }
                throw IOException("FFmpeg TS 拉流退出 code=${process.exitValue()}: $detail", streamError)
            }
            if (streamError != null) throw streamError
            return result
        } finally {
            cancelHandle?.dispose()
            activeProcess = null
            terminateProcessTree(process)
            stderrThread.join(500)
        }
    }

    private suspend fun consumeFlvSource(
        source: BufferedSource,
        onHealthy: () -> Unit = {},
    ): PullResult {
        var pulled = 0L
        var healthyNotified = false
        var firstTagOfConnection = true
        var closedByServer = false

        val connectionWallStart = System.currentTimeMillis()
        var tagsThisConnection = 0L
        var firstRawTs = 0L
        var lastRawTs = 0L
        var lastAdvanceWall = connectionWallStart
        var jumps = 0

        try {
            val reader = FlvReader(source)
            reader.readFileHeader()
            headerDeclaresVideo = reader.headerHasVideo
            connectionTagsSeen = 0L

            while (!stopped && currentCoroutineContext().isActive) {
                val tag = reader.readTag()
                if (tag == null) {
                    closedByServer = true
                    break
                }
                val now = System.currentTimeMillis()
                val isNonMediaMetadata = tag.isScript ||
                    tag.isVideoConfig ||
                    tag.isAudioConfig ||
                    tag.isVideoSequenceEnd ||
                    tag.isVideoCommandFrame
                if (firstTagOfConnection && isNonMediaMetadata) {
                    if (firstTagAtMillis == 0L) {
                        firstTagAtMillis = now
                        publishStatsNow()
                    }
                    tagsThisConnection++
                    if (tagSink == null) {
                        pulled += handleTag(tag)
                        segment?.syncIfDue()
                    } else {
                        val normalizedTag = if (tag.isScript) Flv.sanitizeScriptTag(tag) else tag
                        val outTs = maxOutputTs.coerceAtLeast(0L)
                        onRelayTag?.invoke(normalizedTag, outTs)
                        val written = tagSink.onTag(normalizedTag, outTs, now)
                        pulled += written
                        bytesTotal += written
                        publishStatsThrottled()
                    }
                    continue
                }
                val skipJumpCheck = !firstTagOfConnection && isNonMediaMetadata
                if (firstTagOfConnection) firstRawTs = tag.timestamp

                val delta = tag.timestamp - lastRawTs
                val jumped = !firstTagOfConnection && !skipJumpCheck &&
                    (delta > MAX_TS_STEP_MILLIS || delta < -MAX_TS_STEP_MILLIS)

                if (firstTagOfConnection || jumped) {
                    if (jumped) {
                        jumps++
                        AppLog.w(
                            TAG,
                            "流时间戳跳变 ${delta / 1000}s" +
                                "（本连接第 $tagsThisConnection 条 tag，" +
                                "墙钟才走了 ${(now - connectionWallStart) / 1000}s），" +
                                "按断流重新计基准",
                        )
                    }
                    connectionOffset = (maxOutputTs + 1) - tag.timestamp
                    lastRawTs = tag.timestamp
                    lastAdvanceWall = now
                    if (firstTagOfConnection) {
                        if (reconnecting) {
                            reconnecting = false
                            reconnectAttempt = 0
                            publishStatsNow()
                        }
                        if (hasConnectedBefore && tagSink == null && segment != null && segmentMediaFrames > 0) {
                            // 真正重连拿到新连接数据后再无损封口上一分段，既隔离新旧流 SPS/PPS，
                            // 又不打断直播正常结束时 onFinishing -> closeSegment 的收尾顺序。
                            AppLog.i(TAG, "重连收到新流数据，无损封口上一分段以隔离新旧流编码参数")
                            pendingRotate = false
                            pendingRotateArmedOutTs = -1L
                            pendingConfigRotate = false
                            closeSegment()
                            awaitingKeyframeAfterReset = true
                            awaitingVideoKeyframe = false
                        }
                        if (firstTagAtMillis == 0L) {
                            firstTagAtMillis = now
                            publishStatsNow()
                        }
                    }
                    if (tagSink != null) {
                        when {
                            jumped -> tagSink.onStreamReset("timestamp_jump")
                            hasConnectedBefore -> tagSink.onStreamReset("reconnect")
                        }
                    }
                    if (jumped || hasConnectedBefore) {
                        onRelayReset?.invoke()
                    }
                    hasConnectedBefore = true
                    firstTagOfConnection = false
                } else if (!skipJumpCheck && tag.timestamp > lastRawTs) {
                    lastRawTs = tag.timestamp
                    lastAdvanceWall = now
                } else if (now - lastAdvanceWall >= stallTimeoutMillis) {
                    AppLog.w(
                        TAG,
                        "流时间戳已 ${(now - lastAdvanceWall) / 1000}s 没有前进" +
                            "（本连接已收 ${RecordingStorage.formatSize(pulled)}、" +
                            "$tagsThisConnection 条 tag），判定僵死，主动重连",
                    )
                    break
                }

                tagsThisConnection++
                if (tagSink == null) {
                    pulled += handleTag(tag)
                    segment?.syncIfDue()
                } else {
                    val normalizedTag = if (tag.isScript) Flv.sanitizeScriptTag(tag) else tag
                    val outTs = (normalizedTag.timestamp + connectionOffset).coerceAtLeast(maxOutputTs)
                    maxOutputTs = outTs
                    onRelayTag?.invoke(normalizedTag, outTs)
                    val written = tagSink.onTag(normalizedTag, outTs, now)
                    pulled += written
                    bytesTotal += written
                    publishStatsThrottled()
                }
                if (!healthyNotified && pulled >= HEALTHY_BYTES) {
                    healthyNotified = true
                    onHealthy()
                }
                updateSpeed(now)
            }
        } finally {
            val wallMillis = System.currentTimeMillis() - connectionWallStart
            if (tagsThisConnection > 0) {
                publishStatsNow()
                AppLog.i(
                    TAG,
                    "本次连接对账：墙钟 ${wallMillis / 1000}s / 流时钟 " +
                        "${(lastRawTs - firstRawTs) / 1000}s" +
                        "（原始时间戳 ${firstRawTs / 1000}s → ${lastRawTs / 1000}s），" +
                        "$tagsThisConnection 条 tag，跳变 $jumps 次",
                )
            }
        }
        return PullResult(pulled, closedByServer)
    }

    private data class PullResult(val bytes: Long, val closedByServer: Boolean)

    private fun handleTag(tag: FlvTag): Long {
        tagsSeen++
        connectionTagsSeen++
        val normalizedTag = if (tag.isScript) Flv.sanitizeScriptTag(tag) else tag
        // 丢弃视频序列结束标记与信息/命令帧（FrameType == 5），避免污染分段或误判为有视频轨
        if (normalizedTag.isVideoSequenceEnd || normalizedTag.isVideoCommandFrame) return 0L

        if (normalizedTag.isVideoConfig || normalizedTag.isVideoMediaFrame) seenVideo = true
        if (normalizedTag.isScript) {
            scriptTag = normalizedTag
            onRelayTag?.invoke(normalizedTag, maxOutputTs)
            // 已有活跃分段时，避免把新连接/中途下发的 scriptTag 写进旧段中间
            if (segment != null && segmentMediaFrames > 0) return 0L
        }

        if (normalizedTag.isVideoConfig) {
            val prev = videoConfig
            val changed = prev != null && !prev.data.contentEquals(normalizedTag.data)
            videoConfig = normalizedTag
            if (changed) onRelayReset?.invoke()
            onRelayTag?.invoke(normalizedTag, maxOutputTs)
            if (segment != null && segmentMediaFrames > 0) {
                if (changed) {
                    AppLog.w(TAG, "检测到视频编码序列头（SPS/PPS）变化，等待下一关键帧无损切新分段")
                    pendingConfigRotate = true
                    awaitingKeyframeAfterReset = true
                    return 0L
                }
                if (!segmentHasVideoConfig) {
                    AppLog.w(TAG, "纯音频启动后收到视频序列头，等待下一关键帧无损切新分段")
                    pendingConfigRotate = true
                    awaitingKeyframeAfterReset = true
                    return 0L
                }
                // 仅重复下发相同序列头时不开启丢帧等待，避免定时/手动切段窗口丢失当前 GOP 帧
                return 0L
            }
            if (segment == null) return 0L
        }

        if (normalizedTag.isAudioConfig) {
            val prev = audioConfig
            val changed = prev != null && !prev.data.contentEquals(normalizedTag.data)
            audioConfig = normalizedTag
            if (changed) onRelayReset?.invoke()
            onRelayTag?.invoke(normalizedTag, maxOutputTs)
            if (segment != null && segmentMediaFrames > 0) {
                if (changed) {
                    AppLog.w(TAG, "检测到音频编码序列头变化，等待下一关键帧无损切新分段")
                    pendingConfigRotate = true
                    awaitingKeyframeAfterReset = true
                    return 0L
                }
                if (segmentHasAudioConfig) return 0L
            }
            if (segment == null) return 0L
        }

        val expectVideo = expectsVideo()
        val hasManualSplit = pendingManualSplit.get() != null
        val currentSegment = segment
        if (currentSegment != null && segmentMediaFrames > 0) {
            refreshPendingRotate(currentSegment)
        }
        val audioFallbackAllowed = pendingRotate &&
            !pendingConfigRotate &&
            expectVideo &&
            seenVideo &&
            pendingRotateArmedOutTs >= 0L &&
            maxOutputTs - pendingRotateArmedOutTs >= videoAbsentFallbackMillis &&
            (lastVideoMediaOutTs < 0L || maxOutputTs - lastVideoMediaOutTs >= videoAbsentFallbackMillis)
        val canRotateNow = normalizedTag.canStartSegment(if (audioFallbackAllowed) false else expectVideo)
        if (segment == null) {
            if (!canOpenSegment(normalizedTag)) return 0L
            segment = openSegment()
            awaitingKeyframeAfterReset = false
            awaitingVideoKeyframe = false
        } else if ((pendingRotate || pendingConfigRotate || hasManualSplit) &&
            segmentMediaFrames > 0 &&
            canRotateNow
        ) {
            val openedViaAudioFallback = audioFallbackAllowed && normalizedTag.isAudio && seenVideo
            if (openedViaAudioFallback) {
                AppLog.w(TAG, "视频轨道已超过 ${videoAbsentFallbackMillis / 1000}s 无新帧，按音频帧无损切出当前分段；后续视频帧将等待关键帧恢复")
            }
            val nextOutTs = (normalizedTag.timestamp + connectionOffset).coerceAtLeast(maxOutputTs)
            // 先关闭切段就绪标志再取出等待者，配合 requestSegmentSplit 内的回滚屏障杜绝切段窗口内的新请求泄露到新分段
            segmentReadyForSplit = false
            val splitWaiter = pendingManualSplit.getAndSet(null)
            pendingRotate = false
            pendingRotateArmedOutTs = -1L
            pendingConfigRotate = false
            awaitingKeyframeAfterReset = false
            val outcome = closeSegment(endOutTs = nextOutTs, deferManualSplitCompletion = true)
            try {
                segment = openSegment()
                awaitingVideoKeyframe = openedViaAudioFallback
            } finally {
                splitWaiter?.complete(outcome)
            }
        } else if (awaitingKeyframeAfterReset) {
            // 新旧配置切换窗口内、在下一关键帧到达前丢弃以新配置编码的孤立帧，防止花屏/绿屏
            return 0L
        } else if (awaitingVideoKeyframe && normalizedTag.isVideoMediaFrame) {
            // 音频兜底切段后若视频恢复，必须等到下一个 IDR 关键帧才恢复写入视频轨，严格遵守 GOP 对齐
            if (!normalizedTag.isKeyframe) return 0L
            awaitingVideoKeyframe = false
        }

        val active = segment ?: return 0L
        val written = writeTagTo(active, normalizedTag)
        refreshPendingRotate(active)
        return written
    }

    private fun refreshPendingRotate(active: SegmentWriter) {
        val targetSegmentMillis = segmentMillis
        if (targetSegmentMillis in 1L until Long.MAX_VALUE) {
            val activeDuration = active.durationMillis()
            if (!pendingRotate && activeDuration >= targetSegmentMillis) {
                pendingRotate = true
                pendingRotateArmedOutTs = maxOutputTs
                AppLog.i(
                    TAG,
                    "当前分段已达设定时长（${activeDuration / 1000}s / ${targetSegmentMillis / 1000}s），等待下一关键帧无损切段",
                )
            } else if (pendingRotate && activeDuration < targetSegmentMillis) {
                pendingRotate = false
                pendingRotateArmedOutTs = -1L
            }
        } else if (pendingRotate) {
            pendingRotate = false
            pendingRotateArmedOutTs = -1L
        }
    }

    /**
     * 文件头声明有视频位但尚未真正收到任何视频 tag 时，最多等待 [HEADER_VIDEO_PROBE_TAGS] 条 tag（约 2.5s 音频）；
     * 真视频流在前数条 tag 即会收到视频序列头并置位 [seenVideo]，而纯音频 CDN（固定写 `TypeFlags=0x05`）仍会在探测窗口后正常开段。
     */
    private fun expectsVideo(): Boolean =
        seenVideo || (headerDeclaresVideo && connectionTagsSeen <= HEADER_VIDEO_PROBE_TAGS)

    private fun canOpenSegment(tag: FlvTag): Boolean {
        val expectVideo = expectsVideo()
        if (expectVideo) {
            if (!tag.isVideo || !tag.isKeyframe) return false
            return videoConfig != null || tagsSeen > CONFIG_FALLBACK_TAGS
        }
        if (!tag.canStartSegment(false)) return false
        val hasCodecConfig = videoConfig != null || audioConfig != null
        return hasCodecConfig || tagsSeen > CONFIG_FALLBACK_TAGS
    }

    private fun writeTagTo(seg: SegmentWriter, tag: FlvTag): Long {
        val outTs = (tag.timestamp + connectionOffset).coerceAtLeast(maxOutputTs)
        maxOutputTs = outTs
        if (!segmentHasFrames) {
            segmentHasFrames = true
            segmentStartOutTs = outTs
        }
        seg.writeTag(tag, outTs - segmentStartOutTs)
        if (!tag.isScript && !tag.isVideoConfig && !tag.isAudioConfig) {
            onRelayTag?.invoke(tag, outTs)
        }
        if (tag.isVideoConfig) segmentHasVideoConfig = true
        if (tag.isAudioConfig) segmentHasAudioConfig = true
        if (tag.isVideoMediaFrame) lastVideoMediaOutTs = outTs

        if ((tag.isVideo || tag.isAudio) && !tag.isVideoConfig && !tag.isAudioConfig && tag.data.isNotEmpty()) {
            segmentMediaFrames++
            segmentReadyForSplit = true
            val origin = firstMarkerFrameOutTs ?: outTs.also { firstMarkerFrameOutTs = it }
            markerPositionMillis = outTs - origin
        }
        val written = tag.data.size + 15L
        bytesTotal += written
        currentSegmentBytes = seg.bytes
        publishStatsThrottled()
        return written
    }

    private fun openSegment(): SegmentWriter {
        val name = "seg_%03d.flv".format(segmentSeq++)
        val writer = SegmentWriter(File(sessionDir, "$name.part"), File(sessionDir, name))
        try {
            scriptTag?.let { writer.writeTag(it, 0L) }
            videoConfig?.let { writer.writeTag(it, 0L) }
            audioConfig?.let { writer.writeTag(it, 0L) }
        } catch (t: Throwable) {
            writer.abandon()
            throw t
        }

        segmentHasFrames = false
        segmentMediaFrames = 0
        segmentReadyForSplit = false
        segmentHasVideoConfig = videoConfig != null
        segmentHasAudioConfig = audioConfig != null
        segmentsOpened++
        currentSegmentBytes = writer.bytes
        publishStatsNow()
        AppLog.i(TAG, "开新分段 $name")
        return writer
    }

    private fun closeSegment(
        endOutTs: Long = maxOutputTs,
        deferManualSplitCompletion: Boolean = false,
    ): SplitSegmentOutcome {
        segmentReadyForSplit = false
        val seg = segment
        val waiter = if (deferManualSplitCompletion) null else pendingManualSplit.getAndSet(null)
        if (seg == null) {
            waiter?.complete(SplitSegmentOutcome.Cancelled)
            return SplitSegmentOutcome.Cancelled
        }
        segment = null
        segmentMediaFrames = 0
        pendingRotateArmedOutTs = -1L
        awaitingVideoKeyframe = false
        // 时长必须在 finish() 之前取，而且用整场输出时间轴的差值（切段时衔接下段首帧起点，消除帧间隔误差）
        val spanEnd = endOutTs
        val spanStart = segmentStartOutTs
        val finished = seg.finish()
        return if (finished != null) {
            val span = (spanEnd - spanStart).coerceAtLeast(0L)
            synchronized(finishedSpans) { finishedSpans.add(finished.name to span) }
            segmentsFinished++
            currentSegmentBytes = 0L
            publishStatsNow()
            runCatching { onSegmentClosed?.invoke(finished, spanStart) }
            val outcome = SplitSegmentOutcome.Completed(finished, span)
            waiter?.complete(outcome)
            AppLog.i(
                TAG,
                "分段收尾 ${finished.name} ${RecordingStorage.formatSize(finished.length())} " +
                    "${seg.durationMillis() / 1000}s",
            )
            outcome
        } else {
            currentSegmentBytes = 0L
            seg.abandon()
            publishStatsNow()
            waiter?.complete(SplitSegmentOutcome.Cancelled)
            SplitSegmentOutcome.Cancelled
        }
    }

    private fun updateSpeed(now: Long) {
        val elapsed = now - lastSpeedSampleAt
        if (elapsed < SPEED_SAMPLE_MILLIS) return
        val bytes = bytesTotal
        val nextKbps = ((bytes - lastSpeedSampleBytes) * 8 / elapsed).toInt()
        lastSpeedSampleAt = now
        lastSpeedSampleBytes = bytes
        kbps = nextKbps
        publishStatsThrottled()
    }

    private fun buildStatsSnapshot(): RecorderStats = RecorderStats(
        running = running,
        startedAtMillis = startedAtMillis,
        firstTagAtMillis = firstTagAtMillis,
        outputDurationMillis = maxOutputTs.coerceAtLeast(0L),
        bytesTotal = bytesTotal,
        segmentsOpened = segmentsOpened,
        segmentsFinished = segmentsFinished,
        reconnects = reconnects,
        currentSegmentBytes = currentSegmentBytes,
        kbps = kbps,
        lastError = lastError,
        markerPositionMillis = markerPositionMillis,
        splitPending = pendingManualSplit.get() != null,
        reconnecting = reconnecting,
        reconnectAttempt = reconnectAttempt,
    )

    private val statsLock = Any()

    private fun publishStatsNow() {
        synchronized(statsLock) {
            lastStatsPublishNanos = System.nanoTime()
            _stats.value = buildStatsSnapshot()
        }
    }

    private fun publishStatsThrottled() {
        synchronized(statsLock) {
            val nowNanos = System.nanoTime()
            if (lastStatsPublishNanos == 0L || nowNanos - lastStatsPublishNanos >= STATS_PUBLISH_INTERVAL_NANOS) {
                lastStatsPublishNanos = nowNanos
                _stats.value = buildStatsSnapshot()
            }
        }
    }

    private fun backoffMillis(failures: Int): Long {
        val exponent = (failures - 1).coerceIn(0, 5)
        return min(INITIAL_BACKOFF_MILLIS shl exponent, MAX_BACKOFF_MILLIS)
    }

    companion object {
        private const val TAG = "FlvRecorder"
        const val DEFAULT_SEGMENT_MILLIS = 30L * 60 * 1000
        const val DEFAULT_MAX_SEGMENT_BYTES = Long.MAX_VALUE

        private const val HEALTHY_BYTES = 256 * 1024L
        private const val MAX_CONSECUTIVE_FAILURES = 8
        private const val MAX_TS_STEP_MILLIS = 15_000L
        const val STALL_TIMEOUT_MILLIS = 60_000L
        const val PIPE_IDLE_TIMEOUT_MILLIS = 35_000L
        const val DEFAULT_SPLIT_TIMEOUT_MILLIS = 15_000L

        private const val MAX_DEAD_CONNECTIONS = 2
        private const val INITIAL_BACKOFF_MILLIS = 2_000L
        private const val MAX_BACKOFF_MILLIS = 60_000L
        private const val SPEED_SAMPLE_MILLIS = 2_000L
        private const val STATS_PUBLISH_INTERVAL_NANOS = 250_000_000L
        private const val HEADER_VIDEO_PROBE_TAGS = 120L
        private const val CONFIG_FALLBACK_TAGS = 300L
        const val VIDEO_ABSENT_FALLBACK_MILLIS = 30_000L
    }
}

data class RecorderStats(
    val running: Boolean = false,
    val startedAtMillis: Long = 0L,
    val firstTagAtMillis: Long = 0L,
    val outputDurationMillis: Long = 0L,
    val bytesTotal: Long = 0L,
    val segmentsOpened: Int = 0,
    val segmentsFinished: Int = 0,
    val reconnects: Int = 0,
    val currentSegmentBytes: Long = 0L,
    val kbps: Int = 0,
    val lastError: String? = null,
    val markerPositionMillis: Long = 0L,
    val splitPending: Boolean = false,
    val reconnecting: Boolean = false,
    val reconnectAttempt: Int = 0,
)
