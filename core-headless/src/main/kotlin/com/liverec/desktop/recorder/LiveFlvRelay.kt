package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 录看同源非阻塞本地 FLV 扇出中继中心：
 * - 全应用仅懒启动 1 条回环监听端口（`127.0.0.1`），为每个活跃录制 / 即时回放会话暴露 `http://127.0.0.1:<port>/live/<key>.flv`；
 * - 严格保持关键帧 GOP 完整性：视频流必须先收到序列头与关键帧才缓存 GOP，长 GOP 超上限时标记截断并令新订阅者等下一 IDR，杜绝花屏；
 * - 锁内完成快照与订阅队列非阻塞入队，消除接缝重复帧；客户端由有界线程池托管，慢消费端按关键帧丢帧，**绝对不阻塞录制写盘**。
 */
object LiveFlvRelayHub {
    private const val TAG = "LiveFlvRelay"
    private const val MAX_GOP_TAGS = 720
    private const val MAX_GOP_BYTES = 16 * 1024 * 1024
    private const val SUBSCRIBER_QUEUE_CAPACITY = 640
    private const val REBASE_STEP_MS = 33L
    private const val REQUEST_HEADER_TIMEOUT_MS = 5_000
    private const val SOCKET_SEND_BUFFER = 1 shl 20
    private const val MAX_CONCURRENT_CLIENTS = 16

    private val serverLock = Any()
    private val channels = ConcurrentHashMap<String, RelayChannel>()
    private val externalRelays = ConcurrentHashMap<String, () -> StreamInfo?>()
    private val clientSeq = AtomicInteger(0)
    private val clientExecutor = ThreadPoolExecutor(
        0,
        MAX_CONCURRENT_CLIENTS,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(8),
        { r -> Thread(r, "melocap-flv-relay-client-${clientSeq.incrementAndGet()}").apply { isDaemon = true } },
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var listeningPort: Int = 0

    private data class TimestampedTag(
        val tag: FlvTag,
        val outTs: Long,
        val rebaseTimestamp: Boolean = false,
    )

    private class Subscriber(
        val id: Int,
        val socket: Socket,
        initialAwaitingKeyframe: Boolean,
    ) {
        val queue = ArrayBlockingQueue<TimestampedTag>(SUBSCRIBER_QUEUE_CAPACITY)
        val closed = AtomicBoolean(false)
        @Volatile var awaitingKeyframe: Boolean = initialAwaitingKeyframe
        /** 仅在 `RelayChannel.lock` 内读写：丢 GOP / 流重置后由第一条恢复入队的媒体 Tag 携带重锚标记。 */
        var pendingRebase: Boolean = false

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            queue.clear()
            runCatching { socket.close() }
        }
    }

    class RelayChannel constructor(
        val key: String,
        initialQualityLabel: String?,
    ) : AutoCloseable {
        private val lock = Any()
        private val closed = AtomicBoolean(false)
        private val subscribers = CopyOnWriteArrayList<Subscriber>()

        @Volatile var qualityLabel: String? = initialQualityLabel
            private set

        @Volatile var hasMedia: Boolean = false
            private set

        @Volatile var videoReady: Boolean = true
            private set

        private var scriptTag: FlvTag? = null
        private var videoConfig: FlvTag? = null
        private var audioConfig: FlvTag? = null
        private var seenVideo: Boolean = false
        private var awaitingGopStart: Boolean = false
        private var gopTruncated: Boolean = false
        private var notifiedReady: Boolean = false
        private val currentGop = ArrayDeque<TimestampedTag>(64)
        private var currentGopBytes: Int = 0

        val isOpen: Boolean get() = !closed.get()
        val isReadyForPreview: Boolean get() = !closed.get() && hasMedia && videoReady
        val subscriberCount: Int get() = subscribers.size

        fun updateQualityLabel(label: String?) {
            val clean = label?.trim()?.takeIf { it.isNotEmpty() } ?: return
            qualityLabel = clean
        }

        fun onStreamReset() {
            if (closed.get()) return
            synchronized(lock) {
                currentGop.clear()
                currentGopBytes = 0
                gopTruncated = false
                awaitingGopStart = seenVideo
                for (sub in subscribers) {
                    sub.queue.clear()
                    sub.awaitingKeyframe = seenVideo
                    sub.pendingRebase = true
                }
            }
        }

        /**
         * 由录制/回放拉流线程调用：在锁内执行微秒级内存更新与非阻塞入队，消除快照/实时接缝重复帧。
         */
        fun onTag(tag: FlvTag, outTs: Long) {
            if (closed.get() || tag.isVideoSequenceEnd) return
            val entry = TimestampedTag(tag, outTs)
            var isHeaderUpdate = false
            var becameReady = false

            synchronized(lock) {
                if (closed.get()) return
                if (tag.isVideo && !seenVideo) {
                    seenVideo = true
                    // 刚确认存在视频轨：清掉此前误收的纯音频帧，等待首个视频关键帧再建立 GOP
                    currentGop.clear()
                    currentGopBytes = 0
                    gopTruncated = false
                    awaitingGopStart = true
                    hasMedia = false
                    videoReady = videoConfig != null
                    notifiedReady = false
                }
                when {
                    tag.isScript -> {
                        scriptTag = tag
                        isHeaderUpdate = true
                    }
                    tag.isVideoConfig -> {
                        val prev = videoConfig
                        if (prev != null && prev.data.contentEquals(tag.data)) return
                        videoConfig = tag
                        videoReady = true
                        isHeaderUpdate = true
                    }
                    tag.isAudioConfig -> {
                        val prev = audioConfig
                        if (prev != null && prev.data.contentEquals(tag.data)) return
                        audioConfig = tag
                        isHeaderUpdate = true
                    }
                    else -> {
                        if (seenVideo) {
                            if (tag.isVideo && tag.isKeyframe) {
                                currentGop.clear()
                                currentGopBytes = 0
                                gopTruncated = false
                                awaitingGopStart = false
                                if (videoConfig != null) {
                                    hasMedia = true
                                }
                            }
                            if (!awaitingGopStart && !gopTruncated) {
                                if (currentGop.size < MAX_GOP_TAGS && currentGopBytes + tag.data.size <= MAX_GOP_BYTES) {
                                    currentGop.addLast(entry)
                                    currentGopBytes += tag.data.size
                                } else {
                                    // 长 GOP 超上限：清空残缺缓存并标记截断，新订阅者将等待下一关键帧确保零花屏
                                    currentGop.clear()
                                    currentGopBytes = 0
                                    gopTruncated = true
                                }
                            }
                        } else if (tag.isAudio) {
                            hasMedia = true
                            videoReady = true
                            while (currentGop.size >= 40) {
                                currentGopBytes -= currentGop.removeFirst().tag.data.size
                            }
                            currentGop.addLast(entry)
                            currentGopBytes += tag.data.size
                        }
                    }
                }

                if (!notifiedReady && hasMedia && videoReady && !closed.get()) {
                    notifiedReady = true
                    becameReady = true
                }

                if (subscribers.isNotEmpty()) {
                    for (sub in subscribers) {
                        if (sub.closed.get()) continue
                        if (sub.awaitingKeyframe) {
                            if (isHeaderUpdate) {
                                // 序列头照常下发
                            } else if ((seenVideo && tag.isVideo && tag.isKeyframe) || (!seenVideo && tag.isAudio)) {
                                sub.awaitingKeyframe = false
                            } else {
                                continue
                            }
                        }
                        val toOffer = if (!isHeaderUpdate && sub.pendingRebase) {
                            entry.copy(rebaseTimestamp = true)
                        } else {
                            entry
                        }
                        if (!sub.queue.offer(toOffer)) {
                            // 慢消费端背压保护：清空积压并等待下一关键帧恢复，重锚标记绑定到恢复后的首条媒体 Tag
                            sub.queue.clear()
                            sub.awaitingKeyframe = seenVideo
                            sub.pendingRebase = true
                            if (isHeaderUpdate) {
                                sub.queue.offer(entry)
                            } else if (!seenVideo || (tag.isVideo && tag.isKeyframe)) {
                                if (sub.queue.offer(entry.copy(rebaseTimestamp = true))) {
                                    sub.pendingRebase = false
                                    if (tag.isVideo && tag.isKeyframe) sub.awaitingKeyframe = false
                                }
                            }
                        } else if (toOffer.rebaseTimestamp) {
                            sub.pendingRebase = false
                        }
                    }
                }
            }
            if (becameReady) {
                notifyRelayReady(key)
            }
        }

        fun attachAndServe(socket: Socket) {
            if (closed.get()) {
                runCatching { socket.close() }
                return
            }
            val sub: Subscriber
            val initSnapshot: InitSnapshot
            synchronized(lock) {
                if (closed.get()) {
                    runCatching { socket.close() }
                    return
                }
                val canReplayGop = currentGop.isNotEmpty() && !gopTruncated && (!seenVideo || videoConfig != null)
                val waitForKeyframe = seenVideo && !canReplayGop
                sub = Subscriber(clientSeq.incrementAndGet(), socket, initialAwaitingKeyframe = waitForKeyframe)
                initSnapshot = InitSnapshot(
                    scriptTag = scriptTag,
                    videoConfig = videoConfig,
                    audioConfig = audioConfig,
                    gop = if (canReplayGop) currentGop.toList() else emptyList(),
                    hasVideo = seenVideo,
                )
                subscribers += sub
            }

            try {
                socket.tcpNoDelay = true
                socket.sendBufferSize = SOCKET_SEND_BUFFER
                val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
                val httpHeader = (
                    "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: video/x-flv\r\n" +
                        "Cache-Control: no-store\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
                out.write(httpHeader)

                val headerBuf = ByteArrayOutputStream(16 * 1024)
                Flv.writeFileHeader(headerBuf)
                initSnapshot.scriptTag?.let { Flv.writeTag(headerBuf, it, 0L) }
                initSnapshot.videoConfig?.let { Flv.writeTag(headerBuf, it, 0L) }
                initSnapshot.audioConfig?.let { Flv.writeTag(headerBuf, it, 0L) }

                var baseOutTs: Long = -1L
                var lastSentTs: Long = 0L
                for (item in initSnapshot.gop) {
                    if (baseOutTs < 0L) baseOutTs = item.outTs
                    val rel = (item.outTs - baseOutTs).coerceAtLeast(lastSentTs)
                    lastSentTs = rel
                    Flv.writeTag(headerBuf, item.tag, rel)
                }
                out.write(headerBuf.toByteArray())
                out.flush()

                var sentMedia = initSnapshot.gop.isNotEmpty()
                while (!closed.get() && !sub.closed.get()) {
                    val item = sub.queue.take()
                    if (closed.get() || sub.closed.get()) break
                    val tag = item.tag
                    if (tag.isScript || tag.isVideoConfig || tag.isAudioConfig) {
                        Flv.writeTag(out, tag, lastSentTs)
                        out.flush()
                        continue
                    }
                    if (!sentMedia) {
                        if (initSnapshot.hasVideo && !(tag.isVideo && tag.isKeyframe)) {
                            continue
                        }
                        baseOutTs = item.outTs
                        sentMedia = true
                    } else if (item.rebaseTimestamp) {
                        // 重锚标记随恢复后的首条媒体 Tag 精确送达，把音视频共享基准平滑对齐至 lastSentTs + 33ms
                        baseOutTs = item.outTs - (lastSentTs + REBASE_STEP_MS)
                    }
                    if (baseOutTs < 0L) baseOutTs = item.outTs
                    val rel = (item.outTs - baseOutTs).coerceAtLeast(lastSentTs)
                    lastSentTs = rel
                    Flv.writeTag(out, tag, rel)
                    if (sub.queue.isEmpty() || tag.isKeyframe) {
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // 客户端断开或通道关闭属正常退出
            } finally {
                subscribers.remove(sub)
                sub.close()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            channels.remove(key, this)
            synchronized(lock) {
                currentGop.clear()
                currentGopBytes = 0
            }
            val copy = subscribers.toList()
            subscribers.clear()
            copy.forEach { it.close() }
        }
    }

    private data class InitSnapshot(
        val scriptTag: FlvTag?,
        val videoConfig: FlvTag?,
        val audioConfig: FlvTag?,
        val gop: List<TimestampedTag>,
        val hasVideo: Boolean,
    )

    fun openChannel(key: String, qualityLabel: String? = null): RelayChannel {
        ensureServerStarted()
        val channel = RelayChannel(key, qualityLabel)
        val previous = channels.put(key, channel)
        previous?.close()
        return channel
    }

    private val readyListeners = CopyOnWriteArrayList<(String) -> Unit>()

    fun addReadyListener(listener: (String) -> Unit) {
        readyListeners.addIfAbsent(listener)
    }

    fun removeReadyListener(listener: (String) -> Unit) {
        readyListeners.remove(listener)
    }

    private fun notifyRelayReady(key: String) {
        for (listener in readyListeners) {
            runCatching { listener(key) }
        }
    }

    fun notifyExternalRelayReady(key: String) {
        val clean = key.trim()
        if (clean.isNotEmpty()) {
            notifyRelayReady(clean)
        }
    }

    fun registerExternalRelay(key: String, provider: () -> StreamInfo?) {
        val clean = key.trim()
        if (clean.isNotEmpty()) {
            externalRelays[clean] = provider
            if (runCatching { provider() }.getOrNull() != null) {
                notifyRelayReady(clean)
            }
        }
    }

    fun unregisterExternalRelay(key: String, provider: () -> StreamInfo?) {
        val clean = key.trim()
        if (clean.isNotEmpty()) externalRelays.remove(clean, provider)
    }

    fun resolveLocalStream(vararg candidateKeys: String): StreamInfo? {
        // 优先查询托管于轻后台进程的外部本地 FLV 中继
        for (raw in candidateKeys) {
            val k = raw.trim()
            if (k.isEmpty()) continue
            val external = externalRelays[k]?.invoke()
            if (external != null) return external
        }
        val port = listeningPort
        if (port <= 0) return null
        for (raw in candidateKeys) {
            val k = raw.trim()
            if (k.isEmpty()) continue
            val ch = channels[k] ?: continue
            if (!ch.isReadyForPreview) continue
            val encoded = URLEncoder.encode(ch.key, StandardCharsets.UTF_8.name())
            return StreamInfo(
                url = "http://127.0.0.1:$port/live/$encoded.flv",
                format = StreamFormat.FLV,
                qualityLabel = ch.qualityLabel,
            )
        }
        return null
    }

    fun shutdown() {
        val all = channels.values.toList()
        channels.clear()
        all.forEach { it.close() }
        val srv: ServerSocket?
        val t: Thread?
        synchronized(serverLock) {
            srv = serverSocket
            serverSocket = null
            t = acceptThread
            acceptThread = null
            listeningPort = 0
        }
        runCatching { srv?.close() }
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(300L) }
        }
    }

    private fun ensureServerStarted() {
        if (serverSocket != null && listeningPort > 0) return
        synchronized(serverLock) {
            if (serverSocket != null && listeningPort > 0) return
            val srv = ServerSocket()
            srv.reuseAddress = true
            srv.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16)
            serverSocket = srv
            listeningPort = srv.localPort
            acceptThread = thread(isDaemon = true, name = "melocap-flv-relay-accept") {
                runAcceptLoop(srv)
            }
            AppLog.i(TAG, "本地录看同源 FLV 扇出服务已就绪：127.0.0.1:$listeningPort")
        }
    }

    private fun runAcceptLoop(srv: ServerSocket) {
        while (!srv.isClosed) {
            val sock = try {
                srv.accept()
            } catch (_: Exception) {
                break
            }
            try {
                clientExecutor.execute { handleClient(sock) }
            } catch (_: RejectedExecutionException) {
                writeStatusAndClose(sock, "503 Service Unavailable")
            }
        }
    }

    private fun handleClient(sock: Socket) {
        try {
            sock.soTimeout = REQUEST_HEADER_TIMEOUT_MS
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII))
            val requestLine = reader.readLine() ?: run {
                runCatching { sock.close() }
                return
            }
            var headerLines = 0
            while (headerLines < 64) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                headerLines++
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2 || !parts[0].equals("GET", ignoreCase = true)) {
                writeStatusAndClose(sock, "405 Method Not Allowed")
                return
            }
            val rawPath = parts[1].substringBefore('?')
            if (!rawPath.startsWith("/live/") || !rawPath.endsWith(".flv")) {
                writeStatusAndClose(sock, "404 Not Found")
                return
            }
            val encodedKey = rawPath.removePrefix("/live/").removeSuffix(".flv")
            val decodedKey = runCatching {
                URLDecoder.decode(encodedKey, StandardCharsets.UTF_8.name())
            }.getOrDefault(encodedKey)
            val channel = channels[decodedKey]
            if (channel == null || !channel.isOpen) {
                writeStatusAndClose(sock, "404 Not Found")
                return
            }
            sock.soTimeout = 0
            channel.attachAndServe(sock)
        } catch (_: Exception) {
            runCatching { sock.close() }
        }
    }

    private fun writeStatusAndClose(sock: Socket, status: String) {
        runCatching {
            val body = "HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            sock.getOutputStream().write(body.toByteArray(StandardCharsets.US_ASCII))
            sock.getOutputStream().flush()
        }
        runCatching { sock.close() }
    }
}
