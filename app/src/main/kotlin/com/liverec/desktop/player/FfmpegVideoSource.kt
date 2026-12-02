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
    private val file: File,
    private val info: MediaInfo,
    poolSize: Int = 8,
    private val singleFrame: Boolean = false,
) {

    private val safeDimensions =
        info.width > 0 && info.height > 0 && info.width.toLong() * info.height * 4L <= Int.MAX_VALUE

    /** 单帧字节数。BGRA 每像素 4 字节；无效分辨率时为 0。 */
    val frameBytes: Int = if (safeDimensions) info.width * info.height * 4 else 0

    private val effectivePoolSize = poolSize.coerceAtLeast(1)

    private val lifecycleLock = Any()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var input: InputStream? = null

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
        synchronized(lifecycleLock) {
            if (closed || started) return
            started = true
        }
        if (frameBytes <= 0) {
            AppLog.w(TAG, "无效视频尺寸 ${info.width}x${info.height}，跳过解码：${file.name}")
            return
        }
        this.startMillis = startMillis.coerceAtLeast(0L)

        // 先监听，再让 ffmpeg 连进来。端口交给系统分配，避免冲突
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        synchronized(lifecycleLock) {
            if (closed) {
                runCatching { server.close() }
                return
            }
            serverSocket = server
        }
        val port = server.localPort

        val args = mutableListOf(
            ffmpegPath,
            "-v", "error",
            "-nostdin",
            "-hide_banner",
        )
        if (this.startMillis > 0L) {
            args += listOf("-ss", formatSeconds(this.startMillis))
        }
        args += listOf(
            "-i", file.absolutePath,
            "-map", "0:v:0",
            "-an", "-sn", "-dn",
        )
        if (singleFrame) {
            args += listOf("-frames:v", "1")
        }
        args += listOf(
            "-f", "rawvideo",
            "-pix_fmt", "bgra",
            "tcp://127.0.0.1:$port",
        )

        val p = try {
            ProcessBuilder(args)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (e: Exception) {
            AppLog.w(TAG, "启动视频解码进程失败：${e.message}")
            stop()
            return
        }
        synchronized(lifecycleLock) {
            if (closed) {
                runCatching { p.destroyForcibly() }
                stop()
                return
            }
            process = p
        }

        // ffmpeg 起不来（文件损坏、参数错）时不能干等 15 秒，边等边看进程还活着没
        server.soTimeout = 300
        val deadline = System.currentTimeMillis() + 15_000L
        var accepted: Socket? = null
        while (accepted == null && System.currentTimeMillis() < deadline && !closed) {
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

        if (accepted == null || closed) {
            if (!closed) AppLog.w(TAG, "连不上解码进程的数据端口，本次无法播放 ${file.name}")
            runCatching { accepted?.close() }
            stop()
            return
        }

        val recvBufferSize = if (singleFrame && frameBytes > 0) {
            frameBytes.coerceIn(MIN_SINGLE_FRAME_BUFFER, SOCKET_BUFFER)
        } else {
            SOCKET_BUFFER
        }
        runCatching {
            accepted.receiveBufferSize = recvBufferSize
            accepted.tcpNoDelay = true
        }
        synchronized(lifecycleLock) {
            if (closed) {
                runCatching { accepted.close() }
                return
            }
            socket = accepted
            input = BufferedInputStream(accepted.getInputStream(), recvBufferSize)
        }
        AppLog.i(TAG, "解码进程已启动：从 ${formatPlayerClock(this.startMillis)} 起读 ${file.name}（port=$port）")
    }

    /**
     * 阻塞读一帧。返回 null 表示已到文件结尾或进程被关闭。
     *
     * 返回的数组来自缓冲池，**调用方不能长期持有**——下一次读会覆盖它。
     * 这是刻意的：播放器每帧都要把字节交给 Skia，多拷贝一次 3.7MB 纯属浪费。
     */
    fun readFrame(): ByteArray? {
        if (closed || frameBytes <= 0 || framePool.isEmpty()) return null
        val stream = input ?: return null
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

    /** 关掉进程。可重复调用。 */
    fun stop() {
        val inp: InputStream?
        val sock: Socket?
        val srv: ServerSocket?
        val proc: Process?
        synchronized(lifecycleLock) {
            closed = true
            inp = input
            input = null
            sock = socket
            socket = null
            srv = serverSocket
            serverSocket = null
            proc = process
            process = null
        }
        runCatching { inp?.close() }
        runCatching { sock?.close() }
        runCatching { srv?.close() }

        if (proc != null) {
            runCatching { proc.destroy() }
            val exited = runCatching { proc.waitFor(100, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (!exited) {
                runCatching { proc.destroyForcibly() }
                runCatching { proc.waitFor(200, TimeUnit.MILLISECONDS) }
            }
        }
    }

    private fun formatSeconds(millis: Long): String = "%.3f".format(Locale.ROOT, millis / 1000.0)

    private companion object {
        const val TAG = "FfmpegVideo"

        /** socket 接收缓冲。给到 4MB，一帧 3.7MB 基本一次读完。 */
        const val SOCKET_BUFFER = 4 shl 20

        /** 单帧追帧模式下的最小流缓冲（64KB）。 */
        const val MIN_SINGLE_FRAME_BUFFER = 64 shl 10
    }
}
