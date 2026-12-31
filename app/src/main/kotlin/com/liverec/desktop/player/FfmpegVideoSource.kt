package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * 用 ffmpeg 子进程把视频解成裸帧。
 *
 * ## 为什么走管道而不是引入 VLC / JavaFX
 *
 * 这个项目本来就把 ffmpeg 当既定运行时依赖（转码、硬压制都要它），
 * 复用它解码等于零新增体积；而且 ffmpeg 读 FLV / MKV / MP4 全都行，
 * 移动端录下来的 `.flv.part` 抢救文件也能直接播，不用先转封装。
 *
 * ## 为什么走 TCP 而不是 stdout 管道（实测数据）
 *
 * 最初用的是 `ffmpeg ... -` 输出到 stdout。Windows 上这是匿名管道，
 * 单次 read 只能拿到几十 KB，一帧 1280×720×4 = 3.7MB 要跨 JVM/内核边界几十次。
 * 实测 Java 侧读一帧要 **43ms**，而 30fps 的预算只有 33ms —— 每帧都超时，
 * 画面永远追不上时钟，进度条卡在开头不动。
 *
 * 换成 `tcp://127.0.0.1:<port>` 后，socket 缓冲可按帧大小动态调大，
 * 再叠加连续播放模式下的 **D3D11VA 硬解 + NV12 裸帧（比 BGRA 省 62.5% 流量、省 70% CPU）**，
 * 1080p60/2K60 回放不再堵塞管道与 CPU。
 *
 * ## 倍速为什么不在 ffmpeg 侧做
 *
 * `setpts` 只改时间戳，rawvideo 流不传时间戳，改了也白改。
 * 真正决定「第 n 帧什么时候上屏」的是播放器的投递节奏（[PlaybackController] 按
 * `帧序号 ÷ (帧率 × 倍速)` 算目标时刻），所以视频侧恒定输出原速帧流。
 * 只有音频必须让 ffmpeg 用 `atempo` 变速——那才是真正改变样本数的操作。
 */
class FfmpegVideoSource(
    private val ffmpegPath: String,
    private val input: MediaInput,
    private val info: MediaInfo,
    poolSize: Int = 8,
    private val singleFrame: Boolean = false,
    maxWidth: Int = 0,
    private val fastSeek: Boolean = false,
    preferNv12: Boolean = false,
    private val preferHwaccel: Boolean = false,
) {
    constructor(
        ffmpegPath: String,
        file: File,
        info: MediaInfo,
        poolSize: Int = 8,
        singleFrame: Boolean = false,
        maxWidth: Int = 0,
        fastSeek: Boolean = false,
        preferNv12: Boolean = false,
        preferHwaccel: Boolean = false,
    ) : this(
        ffmpegPath = ffmpegPath,
        input = MediaInput.LocalFile(file),
        info = info,
        poolSize = poolSize,
        singleFrame = singleFrame,
        maxWidth = maxWidth,
        fastSeek = fastSeek,
        preferNv12 = preferNv12,
        preferHwaccel = preferHwaccel,
    )

    internal enum class DecodeTier(val isNv12: Boolean, val hwaccelName: String?) {
        D3D11_NV12(isNv12 = true, hwaccelName = "d3d11va"),
        D3D11_P010(isNv12 = true, hwaccelName = "d3d11va"),
        SOFTWARE_NV12(isNv12 = true, hwaccelName = null),
        SOFTWARE_BGRA(isNv12 = false, hwaccelName = null),
    }

    val outputWidth: Int
    val outputHeight: Int

    init {
        val (scaledW, scaledH) = computeScaledDimensions(info.width, info.height, maxWidth)
        outputWidth = scaledW
        outputHeight = scaledH
    }

    private val safeDimensions =
        outputWidth > 0 && outputHeight > 0 && outputWidth.toLong() * outputHeight <= Int.MAX_VALUE / 4L

    /** 当前是否输出 NV12 裸帧（每像素 1.5 字节，由 GPU SkSL 着色器直绘）。 */
    val useNv12: Boolean = preferNv12 &&
        !singleFrame &&
        safeDimensions &&
        outputWidth >= 2 &&
        outputHeight >= 2 &&
        (outputWidth and 1) == 0 &&
        (outputHeight and 1) == 0

    /** 单帧字节数。NV12 每像素 1.5 字节，BGRA 每像素 4 字节；无效分辨率时为 0。 */
    val frameBytes: Int = when {
        !safeDimensions -> 0
        useNv12 -> ManagedSkiaFrame.nv12FrameBytes(outputWidth, outputHeight)
        else -> outputWidth * outputHeight * 4
    }

    private val effectivePoolSize = poolSize.coerceAtLeast(1)

    private val lifecycleLock = Any()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var flvFeedSession: FlvFeedSession? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var stream: InputStream? = null

    /**
     * 帧缓冲池。
     *
     * 每帧新分配 3~8MB 的话，60fps 会把 G1 打爆；复用缓冲池并在 `ManagedSkiaFrame` 构造完
     * （原生拷贝完成）后即可安全复用，杜绝每帧巨型数组分配。
     */
    private val framePool: Array<ByteArray> =
        if (frameBytes > 0) Array(effectivePoolSize) { ByteArray(frameBytes) } else emptyArray()
    private var poolCursor = 0
    private val prefetchedFirstFrame = AtomicReference<ByteArray?>(null)

    internal val bufferPoolSize: Int get() = framePool.size

    /** 当前这次解码的起始位置，用于把帧序号换算成绝对时间。 */
    @Volatile
    var startMillis: Long = 0L
        private set

    /** 实际起播命中的解码档位（用于诊断日志）。 */
    @Volatile
    internal var activeDecodeTier: DecodeTier = if (useNv12) DecodeTier.SOFTWARE_NV12 else DecodeTier.SOFTWARE_BGRA
        private set

    @Volatile
    private var closed = false

    private var started = false

    /**
     * 从 [startMillis] 开始拉起解码进程（单次使用；一旦调用过 [stop] 即不可逆中止，绝不复活进程）。
     *
     * 当启用硬解时，按 `D3D11_NV12 → D3D11_P010(10-bit HDR) → SOFTWARE_NV12` 阶梯自动建链，
     * 单步失败仅耗时 <80ms，确保任意编码（H.264/HEVC 8-bit/10-bit/AV1）都能零报错起播。
     */
    fun start(startMillis: Long) {
        start(startMillis, precomputedFlvPlan = null, skipAutoFlvLocate = false)
    }

    internal fun start(
        startMillis: Long,
        precomputedFlvPlan: FlvSeekPlan?,
        skipAutoFlvLocate: Boolean = false,
    ) {
        synchronized(lifecycleLock) {
            if (closed || started) return
            started = true
            if (frameBytes <= 0) {
                AppLog.w(TAG, "无效视频尺寸 ${info.width}x${info.height}，跳过解码：${input.playbackName}")
                return
            }
            this.startMillis = if (input.isLive) 0L else startMillis.coerceAtLeast(0L)
        }

        val scaleW = if (outputWidth != info.width || outputHeight != info.height) outputWidth else 0
        val scaleH = if (outputWidth != info.width || outputHeight != info.height) outputHeight else 0
        val tiers = buildTierLadder(
            useNv12 = useNv12,
            preferHwaccel = preferHwaccel && !singleFrame,
            videoCodec = info.videoCodec,
            width = info.width,
            height = info.height,
        )

        val localFile = (input as? MediaInput.LocalFile)?.file?.takeIf { !input.isLive }
        val initialFlvPlan = when {
            precomputedFlvPlan != null -> precomputedFlvPlan
            skipAutoFlvLocate || localFile == null -> null
            else -> FlvFastSeeker.locate(localFile, this.startMillis, requireVideoKeyframe = true)
        }

        fun tryStartLadder(flvPlan: FlvSeekPlan?): Boolean {
            for ((idx, tier) in tiers.withIndex()) {
                if (closed) return false
                val attempt = tryStartWithTier(tier, scaleW, scaleH, flvPlan)
                if (attempt.connected) {
                    activeDecodeTier = tier
                    val modeLabel = if (flvPlan != null) "flv-fast(kf=${flvPlan.keyframeOffset},delta=${flvPlan.deltaMillis}ms)" else "direct"
                    AppLog.i(
                        TAG,
                        "解码进程已启动：从 ${formatPlayerClock(this.startMillis)} 起读 ${input.playbackName} " +
                            "(${outputWidth}x${outputHeight}, tier=$tier, seek=$modeLabel)",
                    )
                    return true
                }
                if (closed) return false
                val hasMore = idx < tiers.lastIndex
                if (hasMore && shouldRetryNextTier(tier, attempt.stderrSummary)) {
                    AppLog.i(TAG, "播放器解码通道 $tier 不适配（${input.playbackName}），自动切换下一档位 ${tiers[idx + 1]}")
                    continue
                }
                break
            }
            return false
        }

        if (tryStartLadder(initialFlvPlan)) return
        if (initialFlvPlan != null && !closed) {
            AppLog.w(TAG, "FLV 快速定位起播失败，自动回退常规模式：${input.playbackName}")
            if (tryStartLadder(flvPlan = null)) return
        }

        if (!closed) {
            AppLog.w(TAG, "连不上解码进程的数据端口，本次无法播放 ${input.playbackName}")
            stop()
        }
    }

    private data class StartAttempt(
        val connected: Boolean,
        val stderrSummary: String = "",
    )

    private fun tryStartWithTier(
        tier: DecodeTier,
        scaleW: Int,
        scaleH: Int,
        flvSeekPlan: FlvSeekPlan? = null,
    ): StartAttempt {
        val server: ServerSocket
        val p: Process
        var localFeed: FlvFeedSession? = null
        synchronized(lifecycleLock) {
            if (closed) return StartAttempt(connected = false)
            try {
                server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                serverSocket = server
                server.soTimeout = 300
                val args = buildFfmpegArgs(
                    ffmpegPath = ffmpegPath,
                    input = input,
                    startMillis = this.startMillis,
                    port = server.localPort,
                    singleFrame = singleFrame,
                    outputWidth = scaleW,
                    outputHeight = scaleH,
                    fastSeek = fastSeek,
                    decodeTier = tier,
                    flvSeekPlan = flvSeekPlan,
                )
                val builder = ProcessBuilder(args)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                if (tier.hwaccelName == null) {
                    builder.redirectError(ProcessBuilder.Redirect.DISCARD)
                }
                stripProxyEnvironment(builder.environment())
                p = builder.start()
                process = p
                if (flvSeekPlan != null) {
                    localFeed = FlvFastSeeker.startFeeder(
                        plan = flvSeekPlan,
                        targetOutput = p.outputStream,
                        singleFrameOnly = singleFrame && fastSeek,
                        threadName = "liverec-flv-vfeed",
                    )
                    flvFeedSession = localFeed
                }
            } catch (e: Exception) {
                AppLog.w(TAG, "启动视频解码进程失败（tier=$tier）：${e.message}")
                cleanupAttemptLocked()
                return StartAttempt(connected = false, stderrSummary = e.message.orEmpty())
            }
        }

        val stderrLines = ArrayDeque<String>(8)
        val stderrThread = if (tier.hwaccelName != null) {
            thread(isDaemon = true, name = "liverec-player-err") {
                runCatching {
                    p.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        for (line in lines) {
                            val clean = line.trim()
                            if (clean.isEmpty()) continue
                            synchronized(stderrLines) {
                                if (stderrLines.size >= 8) stderrLines.removeFirst()
                                stderrLines.addLast(clean)
                            }
                        }
                    }
                }
            }
        } else {
            null
        }

        // ffmpeg 起不来（文件损坏、参数错或 10-bit 硬解格式不匹配）时边等边看进程还活着没
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var accepted: Socket? = null
        while (accepted == null && System.nanoTime() - deadline < 0L && !closed) {
            accepted = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                if (!p.isAlive) {
                    break
                }
                null
            } catch (_: SocketException) {
                break
            }
        }

        if (accepted == null) {
            synchronized(lifecycleLock) {
                if (process === p) {
                    cleanupAttemptLocked()
                } else {
                    localFeed?.markClosed()
                    runCatching { server.close() }
                    runCatching { p.terminatePlayerProcess() }
                    localFeed?.close()
                }
            }
            runCatching { stderrThread?.join(200L) }
            val summary = synchronized(stderrLines) { stderrLines.joinToString("\n") }
            return StartAttempt(connected = false, stderrSummary = summary)
        }

        val activeStream: InputStream
        synchronized(lifecycleLock) {
            if (closed) {
                runCatching { accepted.close() }
                return StartAttempt(connected = false)
            }
            socket = accepted
            val recvBufferSize = if (singleFrame) {
                frameBytes.coerceIn(MIN_SINGLE_FRAME_BUFFER, SOCKET_BUFFER)
            } else {
                maxOf(SOCKET_BUFFER, (frameBytes * 2).coerceAtMost(MAX_SOCKET_BUFFER))
            }
            try {
                server.close()
                serverSocket = null
                accepted.receiveBufferSize = recvBufferSize
                accepted.tcpNoDelay = true
                activeStream = BufferedInputStream(accepted.getInputStream(), recvBufferSize)
                stream = activeStream
            } catch (e: Exception) {
                AppLog.w(TAG, "连接视频帧管道失败：${e.message}")
                cleanupAttemptLocked()
                return StartAttempt(connected = false, stderrSummary = e.message.orEmpty())
            }
        }

        // FFmpeg 会先建连 TCP 输出端再初始化 hwdownload/硬解滤镜；硬件档位或 FLV 快速定位必须实收首帧才算起播成功，
        // 遇 10-bit HDR (p010le) / 4:4:4 / 驱动拒绝或快速定位异常时能立刻捕获 EOF 并无感切至下一档位/常规模式，并加超时防止卡死。
        if (tier.hwaccelName != null || flvSeekPlan != null) {
            runCatching { accepted.soTimeout = FIRST_FRAME_TIMEOUT_MS }
            val firstBuf = readOneFrameFrom(activeStream)
            if (firstBuf == null) {
                synchronized(lifecycleLock) {
                    if (process === p) {
                        cleanupAttemptLocked()
                    } else {
                        localFeed?.markClosed()
                        runCatching { p.terminatePlayerProcess() }
                        localFeed?.close()
                    }
                }
                runCatching { stderrThread?.join(200L) }
                val summary = synchronized(stderrLines) { stderrLines.joinToString("\n") }
                return StartAttempt(connected = false, stderrSummary = summary)
            }
            synchronized(lifecycleLock) {
                if (closed || process !== p) {
                    return StartAttempt(connected = false)
                }
                runCatching { accepted.soTimeout = 0 }
                prefetchedFirstFrame.set(firstBuf)
            }
        }
        return StartAttempt(connected = true)
    }

    private fun readOneFrameFrom(inputStream: InputStream): ByteArray? {
        if (closed || frameBytes <= 0 || framePool.isEmpty()) return null
        val buffer = framePool[poolCursor]
        poolCursor = (poolCursor + 1) % framePool.size
        var offset = 0
        try {
            while (offset < frameBytes) {
                val read = inputStream.read(buffer, offset, frameBytes - offset)
                if (read <= 0) return null
                offset += read
            }
        } catch (e: Exception) {
            if (!closed) AppLog.w(TAG, "读帧中断：${e.message}")
            return null
        }
        return buffer
    }

    private fun cleanupAttemptLocked() {
        prefetchedFirstFrame.set(null)
        val feed = flvFeedSession
        flvFeedSession = null
        feed?.markClosed()
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { socket?.close() }
        socket = null
        runCatching { stream?.close() }
        stream = null
        process?.terminatePlayerProcess()
        process = null
        feed?.close()
    }

    /**
     * 阻塞读一帧。返回 null 表示已到文件结尾或进程被关闭。
     *
     * 返回的数组来自缓冲池，**调用方不能长期持有**——下一次读会覆盖它。
     * 这是刻意的：播放器每帧都要把字节交给 Skia，多拷贝一次整帧纯属浪费。
     */
    fun readFrame(): ByteArray? {
        if (closed || frameBytes <= 0 || framePool.isEmpty()) return null
        prefetchedFirstFrame.getAndSet(null)?.let { return it }
        val active = stream ?: return null
        return readOneFrameFrom(active)
    }

    /** 关闭监听和帧管道，唤醒 accept/read，再回收解码进程。可重复调用。 */
    fun stop() {
        synchronized(lifecycleLock) {
            closed = true
            cleanupAttemptLocked()
        }
    }

    internal companion object {
        private const val TAG = "FfmpegVideo"

        /** socket 接收缓冲基线（4MB）。 */
        private const val SOCKET_BUFFER = 4 shl 20

        /** 2K/4K 高分辨率接收缓冲上限（16MB），避免单帧拆包多次内核拷贝。 */
        private const val MAX_SOCKET_BUFFER = 16 shl 20

        /** 单帧追帧模式下的最小流缓冲（64KB）。 */
        private const val MIN_SINGLE_FRAME_BUFFER = 64 shl 10

        /** 硬解档位首帧实收校验超时（12s），避免异常 RTMP/远端卡流无限阻塞 start() 与 commandMutex。 */
        private const val FIRST_FRAME_TIMEOUT_MS = 12_000

        private val D3D11VA_SUPPORTED_CODECS = setOf("h264", "hevc", "h265", "vp9", "av1")
        private const val MIN_HWACCEL_DIMENSION = 128

        internal fun isWindowsHost(): Boolean =
            System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")

        internal fun isD3d11HwaccelEligible(videoCodec: String?, width: Int, height: Int): Boolean {
            if (width in 1 until MIN_HWACCEL_DIMENSION || height in 1 until MIN_HWACCEL_DIMENSION) {
                return false
            }
            val clean = videoCodec?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return clean.isEmpty() || clean in D3D11VA_SUPPORTED_CODECS
        }

        internal fun buildTierLadder(
            useNv12: Boolean,
            preferHwaccel: Boolean,
            isWindows: Boolean = isWindowsHost(),
            videoCodec: String? = null,
            width: Int = 0,
            height: Int = 0,
        ): List<DecodeTier> = when {
            !useNv12 -> listOf(DecodeTier.SOFTWARE_BGRA)
            preferHwaccel && isWindows && isD3d11HwaccelEligible(videoCodec, width, height) -> listOf(
                DecodeTier.D3D11_NV12,
                DecodeTier.D3D11_P010,
                DecodeTier.SOFTWARE_NV12,
            )
            else -> listOf(DecodeTier.SOFTWARE_NV12)
        }

        internal fun shouldRetryNextTier(current: DecodeTier, stderr: String): Boolean {
            if (current.hwaccelName == null) return false
            if (stderr.isBlank()) return true
            val lower = stderr.lowercase(Locale.ROOT)
            // 如果是文件不存在/网络拒绝/无视频流等输入自身故障，无需白跑下一解码档位
            if (lower.contains("no such file") ||
                lower.contains("404 not found") ||
                lower.contains("403 forbidden") ||
                lower.contains("matches no streams")
            ) {
                return false
            }
            return true
        }

        internal fun computeScaledDimensions(width: Int, height: Int, maxWidth: Int): Pair<Int, Int> {
            if (width <= 0 || height <= 0 || maxWidth <= 0 || width <= maxWidth) {
                return width to height
            }
            val outW = (maxWidth / 2 * 2).coerceAtLeast(2)
            val scaledH = ((height.toLong() * outW.toLong()) / width.toLong()).toInt()
            val outH = (scaledH / 2 * 2).coerceAtLeast(2)
            return outW to outH
        }

        internal fun buildFfmpegArgs(
            ffmpegPath: String,
            input: MediaInput,
            startMillis: Long,
            port: Int,
            singleFrame: Boolean = false,
            outputWidth: Int = 0,
            outputHeight: Int = 0,
            fastSeek: Boolean = false,
            decodeTier: DecodeTier = DecodeTier.SOFTWARE_BGRA,
            flvSeekPlan: FlvSeekPlan? = null,
        ): List<String> = buildList {
            if (flvSeekPlan != null) {
                addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
                if (!singleFrame && (decodeTier == DecodeTier.D3D11_NV12 || decodeTier == DecodeTier.D3D11_P010)) {
                    addAll(listOf("-hwaccel", "d3d11va", "-hwaccel_output_format", "d3d11"))
                }
                addAll(listOf("-f", "flv", "-i", "pipe:0"))
                if (!(fastSeek && singleFrame) && flvSeekPlan.deltaMillis > 0L) {
                    addAll(listOf("-ss", "%.3f".format(Locale.ROOT, flvSeekPlan.deltaMillis / 1000.0)))
                }
                addAll(listOf("-map", "0:v:0", "-an", "-sn", "-dn"))
            } else {
                val location = input.videoLocation()
                addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
                if (fastSeek && singleFrame && !input.isLive && startMillis > 0L) {
                    add("-noaccurate_seek")
                }
                if (!singleFrame && (decodeTier == DecodeTier.D3D11_NV12 || decodeTier == DecodeTier.D3D11_P010)) {
                    addAll(listOf("-hwaccel", "d3d11va", "-hwaccel_output_format", "d3d11"))
                }
                addAll(input.decoderInputOptions(location, startMillis))
                val videoStream = if (input.isRemote) "0:V:0" else "0:v:0"
                addAll(listOf("-i", location, "-map", videoStream, "-an", "-sn", "-dn"))
            }

            val filters = buildList {
                when (decodeTier) {
                    DecodeTier.D3D11_NV12 -> add("hwdownload,format=nv12")
                    DecodeTier.D3D11_P010 -> add("hwdownload,format=p010le")
                    DecodeTier.SOFTWARE_NV12, DecodeTier.SOFTWARE_BGRA -> Unit
                }
                if (outputWidth > 0 && outputHeight > 0) {
                    add("scale=${outputWidth}:${outputHeight}:flags=fast_bilinear")
                }
                if (decodeTier == DecodeTier.D3D11_P010 || decodeTier == DecodeTier.SOFTWARE_NV12) {
                    add("format=nv12")
                }
            }
            if (filters.isNotEmpty()) {
                addAll(listOf("-vf", filters.joinToString(",")))
            }
            if (singleFrame) addAll(listOf("-frames:v", "1"))
            val outPixFmt = if (decodeTier.isNv12) "nv12" else "bgra"
            addAll(listOf("-f", "rawvideo", "-pix_fmt", outPixFmt, "tcp://127.0.0.1:$port"))
        }
    }
}

/** 播放子进程只写管道，不需要保留输出文件；关闭时直接终止整棵进程树。 */
internal fun Process.terminatePlayerProcess() {
    val children = runCatching { descendants().use { it.toList() } }.getOrElse {
        AppLog.w("PlayerProcess", "无法枚举子进程：${it.message}")
        emptyList()
    }
    val root = toHandle()
    val handles = children.asReversed() + root
    for (handle in handles) {
        runCatching {
            if (handle.isAlive) {
                if (handle == root) destroyForcibly() else handle.destroyForcibly()
            }
        }.onFailure {
            AppLog.w("PlayerProcess", "终止进程 ${handle.pid()} 失败：${it.message}")
        }
    }

    var interrupted = Thread.interrupted()
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500L)
    try {
        for (handle in handles) {
            while (handle.isAlive) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) break
                try {
                    handle.onExit().get(remaining, TimeUnit.NANOSECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                } catch (_: TimeoutException) {
                    break
                } catch (e: Exception) {
                    AppLog.w("PlayerProcess", "等待进程 ${handle.pid()} 退出失败：${e.message}")
                    break
                }
            }
            if (handle.isAlive) AppLog.w("PlayerProcess", "进程 ${handle.pid()} 未在关闭预算内退出")
        }
    } finally {
        if (interrupted) Thread.currentThread().interrupt()
    }
}
