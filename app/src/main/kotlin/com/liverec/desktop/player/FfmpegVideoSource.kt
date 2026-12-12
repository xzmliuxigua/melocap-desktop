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
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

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
 * 换成 `tcp://127.0.0.1:<port>` 后，socket 缓冲可以自己调到 4MB，
 * 同样一帧只要 **4ms**（python 侧实测 246fps vs 管道 161fps，Java 侧差距更大）。
 * 端口用 `ServerSocket(0)` 让系统分配，只绑回环地址，不对外暴露。
 *
 * ## 为什么输出 BGRA 而不是 RGB24
 *
 * Skia 的 [org.jetbrains.skia.ColorType.BGRA_8888] 是原生布局，字节可以直接
 * 交给 [org.jetbrains.skia.Image.makeRaster]，中间一次色彩转换都不用做。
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
) {
    constructor(
        ffmpegPath: String,
        file: File,
        info: MediaInfo,
        poolSize: Int = 8,
        singleFrame: Boolean = false,
        maxWidth: Int = 0,
        fastSeek: Boolean = false,
    ) : this(ffmpegPath, MediaInput.LocalFile(file), info, poolSize, singleFrame, maxWidth, fastSeek)

    val outputWidth: Int
    val outputHeight: Int

    init {
        val (scaledW, scaledH) = computeScaledDimensions(info.width, info.height, maxWidth)
        outputWidth = scaledW
        outputHeight = scaledH
    }

    private val safeDimensions =
        outputWidth > 0 && outputHeight > 0 && outputWidth.toLong() * outputHeight <= Int.MAX_VALUE / 4L

    /** 单帧字节数。BGRA 每像素 4 字节；无效分辨率时为 0。 */
    val frameBytes: Int = if (safeDimensions) outputWidth * outputHeight * 4 else 0

    private val effectivePoolSize = poolSize.coerceAtLeast(1)

    private val lifecycleLock = Any()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var stream: InputStream? = null

    /**
     * 帧缓冲池。
     *
     * 每帧新分配 3.7MB 的话，30fps 就是 110MB/s 的分配率，G1 会被打爆。
     * 但缓冲不能只留一份：`Image.makeRaster` 交出后，缓冲必须等到对应 Image 被 close 之后才能复用。
     * [PlaybackController] 延迟 5 帧才释放 Image，默认给 8 个缓冲，留足余量；
     * 单帧追帧场景传入 `poolSize = 1`，避免每次寻帧额外分配 7 份闲置大数组。
     */
    private val framePool: Array<ByteArray> =
        if (frameBytes > 0) Array(effectivePoolSize) { ByteArray(frameBytes) } else emptyArray()
    private var poolCursor = 0

    internal val bufferPoolSize: Int get() = framePool.size

    /** 当前这次解码的起始位置，用于把帧序号换算成绝对时间。 */
    @Volatile
    var startMillis: Long = 0L
        private set

    @Volatile
    private var closed = false

    private var started = false

    /**
     * 从 [startMillis] 开始拉起解码进程（单次使用；一旦调用过 [stop] 即不可逆中止，绝不复活进程）。
     *
     * `-ss` 放在 `-i` 之前是输入侧 seek，配合 ffmpeg 默认开启的 accurate_seek，
     * 会先跳到最近关键帧再解码丢弃到目标位置，对直播录制产物（关键帧稀疏）比输出侧 seek 快得多。
     */
    fun start(startMillis: Long) {
        val server: ServerSocket
        val p: Process
        synchronized(lifecycleLock) {
            if (closed || started) return
            started = true
            if (frameBytes <= 0) {
                AppLog.w(TAG, "无效视频尺寸 ${info.width}x${info.height}，跳过解码：${input.playbackName}")
                return
            }
            this.startMillis = if (input.isLive) 0L else startMillis.coerceAtLeast(0L)
            try {
                // 创建和登记放在同一把锁里，stop() 返回后不会再冒出新进程。
                server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                serverSocket = server
                server.soTimeout = 300
                val scaleW = if (outputWidth != info.width || outputHeight != info.height) outputWidth else 0
                val scaleH = if (outputWidth != info.width || outputHeight != info.height) outputHeight else 0
                val args = buildFfmpegArgs(
                    ffmpegPath = ffmpegPath,
                    input = input,
                    startMillis = this.startMillis,
                    port = server.localPort,
                    singleFrame = singleFrame,
                    outputWidth = scaleW,
                    outputHeight = scaleH,
                    fastSeek = fastSeek,
                )
                val builder = ProcessBuilder(args)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                stripProxyEnvironment(builder.environment())
                p = builder.start()
                process = p
            } catch (e: Exception) {
                AppLog.w(TAG, "启动视频解码进程失败：${e.message}")
                stop()
                return
            }
        }

        // ffmpeg 起不来（文件损坏、参数错）时不能干等 15 秒，边等边看进程还活着没
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var accepted: Socket? = null
        while (accepted == null && System.nanoTime() - deadline < 0L && !closed) {
            accepted = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                if (!p.isAlive) {
                    AppLog.w(TAG, "ffmpeg 解码进程提前退出（exit=${runCatching { p.exitValue() }.getOrNull()}）")
                    break
                }
                null
            } catch (_: SocketException) {
                // stop() 并发关闭了 serverSocket
                break
            }
        }

        if (accepted == null) {
            if (!closed) AppLog.w(TAG, "连不上解码进程的数据端口，本次无法播放 ${input.playbackName}")
            stop()
            return
        }

        synchronized(lifecycleLock) {
            if (closed) {
                runCatching { accepted.close() }
                return
            }
            socket = accepted
            val recvBufferSize = if (singleFrame) frameBytes.coerceIn(MIN_SINGLE_FRAME_BUFFER, SOCKET_BUFFER) else SOCKET_BUFFER
            try {
                server.close()
                serverSocket = null
                accepted.receiveBufferSize = recvBufferSize
                accepted.tcpNoDelay = true
                stream = BufferedInputStream(accepted.getInputStream(), recvBufferSize)
            } catch (e: Exception) {
                AppLog.w(TAG, "连接视频帧管道失败：${e.message}")
                stop()
                return
            }
        }
        AppLog.i(TAG, "解码进程已启动：从 ${formatPlayerClock(this.startMillis)} 起读 ${input.playbackName}")
    }

    /**
     * 阻塞读一帧。返回 null 表示已到文件结尾或进程被关闭。
     *
     * 返回的数组来自缓冲池，**调用方不能长期持有**——下一次读会覆盖它。
     * 这是刻意的：播放器每帧都要把字节交给 Skia，多拷贝一次 3.7MB 纯属浪费。
     */
    fun readFrame(): ByteArray? {
        if (closed || frameBytes <= 0 || framePool.isEmpty()) return null
        val stream = stream ?: return null
        val buffer = framePool[poolCursor]
        poolCursor = (poolCursor + 1) % framePool.size

        var offset = 0
        try {
            while (offset < frameBytes) {
                val read = stream.read(buffer, offset, frameBytes - offset)
                if (read <= 0) return null
                offset += read
            }
        } catch (e: Exception) {
            if (!closed) AppLog.w(TAG, "读帧中断：${e.message}")
            return null
        }
        return buffer
    }

    /** 关闭监听和帧管道，唤醒 accept/read，再回收解码进程。可重复调用。 */
    fun stop() {
        synchronized(lifecycleLock) {
            closed = true
            runCatching { serverSocket?.close() }
            serverSocket = null
            runCatching { socket?.close() }
            socket = null
            runCatching { stream?.close() }
            stream = null
            process?.terminatePlayerProcess()
            process = null
        }
    }

    internal companion object {
        private const val TAG = "FfmpegVideo"

        /** socket 接收缓冲。给到 4MB，一帧 3.7MB 基本一次读完。 */
        private const val SOCKET_BUFFER = 4 shl 20

        /** 单帧追帧模式下的最小流缓冲（64KB）。 */
        private const val MIN_SINGLE_FRAME_BUFFER = 64 shl 10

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
        ): List<String> = buildList {
            val location = input.videoLocation()
            addAll(listOf(ffmpegPath, "-v", "error", "-nostdin", "-hide_banner"))
            if (fastSeek && singleFrame && !input.isLive && startMillis > 0L) {
                add("-noaccurate_seek")
            }
            addAll(input.decoderInputOptions(location, startMillis))
            val videoStream = if (input.isRemote) "0:V:0" else "0:v:0"
            addAll(listOf("-i", location, "-map", videoStream, "-an", "-sn", "-dn"))
            if (outputWidth > 0 && outputHeight > 0) {
                addAll(listOf("-vf", "scale=${outputWidth}:${outputHeight}:flags=fast_bilinear"))
            }
            if (singleFrame) addAll(listOf("-frames:v", "1"))
            addAll(listOf("-f", "rawvideo", "-pix_fmt", "bgra", "tcp://127.0.0.1:$port"))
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
