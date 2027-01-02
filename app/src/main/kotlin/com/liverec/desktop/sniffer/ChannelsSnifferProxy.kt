package com.liverec.desktop.sniffer

import com.liverec.desktop.core.AppLog
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class CapturedStreamFormat(val badge: String) {
    FLV("HTTP-FLV"),
    M3U8("HLS / M3U8"),
}

data class CapturedStream(
    val url: String,
    val host: String,
    val format: CapturedStreamFormat,
    val contentType: String?,
    val referer: String?,
    val userAgent: String?,
    val capturedAtMillis: Long = System.currentTimeMillis(),
) {
    val dedupKey: String
        get() {
            val clean = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            return if (clean.isNotBlank()) clean else url
        }
}

/**
 * 微信视频号与直播 CDN 选择性识别规则（保留向后兼容，敏感域名黑名单与 [SnifferClassifier] 统一）。
 */
object ChannelsStreamFilter {

    private val defaultAllowedSuffixes = listOf(
        "channels.weixin.qq.com",
        "video.qq.com",
        "live.qq.com",
        "tlivecdn.com",
        "myqcloud.com",
        "qcloud.com",
        "qcloudcdn.com",
        "tencent-cloud.net",
        "tcdnlive.com",
        "tcdnhw.com",
        "tc-live.com",
        "cdntips.com",
        "cdntips.net",
        "ovscdns.com",
        "ovscdns.net",
        "wswebcdn.com",
        "ourdvs.com",
    )

    private val defaultHostKeywords = listOf("liveplay", "tlive", "finder", "livecdn", "flv")

    private val broadAllowedSuffixes = listOf(
        "alicdn.com",
        "alikunlun.com",
        "bilivideo.com",
        "douyincdn.com",
        "huya.com",
        "douyucdn.cn",
        "kwimgs.com",
    )

    private val broadHostKeywords = listOf("live", "stream", "hls", "m3u8")

    private val ignoredExtensions = listOf(
        ".ts", ".m4s", ".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg",
        ".ico", ".js", ".css", ".html", ".htm", ".json", ".woff", ".woff2", ".ttf",
    )

    fun normalizeHost(rawHost: String): String = SnifferClassifier.normalizeHost(rawHost)

    fun shouldMitmHost(rawHost: String, broadMode: Boolean = false): Boolean {
        val host = normalizeHost(rawHost)
        if (SnifferClassifier.isHardDeniedHost(host)) return false
        if (defaultAllowedSuffixes.any { matchesSuffix(host, it) }) return true
        if (defaultHostKeywords.any { host.contains(it) }) return true
        if (broadMode) {
            if (broadAllowedSuffixes.any { matchesSuffix(host, it) }) return true
            if (broadHostKeywords.any { host.contains(it) }) return true
        }
        return false
    }

    fun classifyCapturedStream(
        url: String,
        statusCode: Int,
        contentType: String?,
    ): CapturedStreamFormat? {
        if (statusCode != 200 && statusCode != 206) return null
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val lowerUrl = trimmed.lowercase(Locale.ROOT)
        val pathPart = lowerUrl.substringBefore('?').substringBefore('#')
        val queryPart = lowerUrl.substringAfter('?', "").substringBefore('#')
        val cType = contentType.orEmpty().lowercase(Locale.ROOT)

        if (cType.contains("flv")) return CapturedStreamFormat.FLV
        if (cType.contains("mpegurl")) return CapturedStreamFormat.M3U8

        if (ignoredExtensions.any { pathPart.endsWith(it) }) return null

        if (pathPart.endsWith(".flv")) return CapturedStreamFormat.FLV
        if (pathPart.endsWith(".m3u8")) return CapturedStreamFormat.M3U8

        val looksLikeBinaryStream = cType.isEmpty() ||
            cType.startsWith("video/") ||
            cType.contains("octet-stream")
        if (looksLikeBinaryStream && (queryPart.contains("fmt=flv") || queryPart.contains("format=flv"))) {
            return CapturedStreamFormat.FLV
        }
        return null
    }

    private fun matchesSuffix(host: String, suffix: String): Boolean =
        host == suffix || host.endsWith(".$suffix")
}

/**
 * 轻量本地 HTTP/HTTPS 全能资源嗅探代理：
 * - 仅绑定 `127.0.0.1`；
 * - 支持全网资源嗅探（严格排除网银/登录/聊天/内网等敏感域名）与仅视频号直播两种捕获范围；
 * - 覆盖直播流（FLV/M3U8）、视频（MP4/WebM）、音频、图片（顺带流式 tee 缩略图）与常规文件；
 * - 使用 JDK 21 虚拟线程并追踪全部活跃 Socket，上游 TLS 强制启用 `HTTPS` 主机名校验。
 */
class ChannelsSnifferProxy(
    private val caAuthority: LocalCaAuthority,
    private val upstreamProxy: UpstreamProxy? = null,
    private val broadMode: Boolean = false,
    private val captureScope: SnifferCaptureScope? = null,
    private val bindPort: Int = 0,
    private val hostFilterOverride: ((String) -> Boolean)? = null,
    private val upstreamSocketFactory: ((String, Int) -> Socket)? = null,
    private val upstreamSslSocketFactory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    private val onCaptured: (CapturedStream) -> Unit = {},
    private val onResourceCaptured: ((CapturedResource, ByteArray?) -> Unit)? = null,
) {
    private val running = AtomicBoolean(false)
    private val bypassedHosts = ConcurrentHashMap.newKeySet<String>()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var executor: ExecutorService? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: 0

    fun clearBypassedHosts() {
        bypassedHosts.clear()
    }

    fun start(): Int {
        check(running.compareAndSet(false, true)) { "ChannelsSnifferProxy 已在运行" }
        val ss = ServerSocket(bindPort, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        val pool = Executors.newVirtualThreadPerTaskExecutor()
        executor = pool
        val thread = Thread({
            while (running.get()) {
                val client = try {
                    ss.accept()
                } catch (_: IOException) {
                    break
                }
                if (!running.get()) {
                    runCatching { client.close() }
                    break
                }
                runCatching {
                    pool.execute { handleClient(client) }
                }.onFailure {
                    runCatching { client.close() }
                }
            }
        }, "channels-sniffer-accept").apply { isDaemon = true }
        acceptThread = thread
        thread.start()
        val scopeLabel = captureScope?.label ?: if (broadMode) "扩大直播" else "仅视频号"
        AppLog.i(TAG, "本地资源嗅探代理已启动：127.0.0.1:${ss.localPort}（模式=$scopeLabel，上游=${upstreamProxy?.displayAddress ?: "直连"}）")
        return ss.localPort
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSockets.forEach { sock -> runCatching { sock.close() } }
        activeSockets.clear()
        runCatching { executor?.shutdownNow() }
        executor = null
        acceptThread = null
        bypassedHosts.clear()
        AppLog.i(TAG, "本地资源嗅探代理已停止")
    }

    private fun <T : Socket> trackSocket(socket: T): T {
        activeSockets.add(socket)
        if (!running.get()) {
            runCatching { socket.close() }
        }
        return socket
    }

    private fun releaseSocket(socket: Socket?) {
        socket ?: return
        activeSockets.remove(socket)
        runCatching { socket.close() }
    }

    private fun shouldMitm(host: String): Boolean {
        val norm = ChannelsStreamFilter.normalizeHost(host)
        if (norm in bypassedHosts) return false
        hostFilterOverride?.let { return it(norm) }
        val scope = captureScope
        return if (scope != null) {
            SnifferClassifier.shouldMitmHost(norm, scope)
        } else {
            ChannelsStreamFilter.shouldMitmHost(norm, broadMode)
        }
    }

    private fun handleClient(client: Socket) {
        trackSocket(client)
        try {
            client.soTimeout = SOCKET_READ_TIMEOUT_MS
            // 直接从未缓冲流读取首条 HTTP/CONNECT 请求头，避免 CONNECT 后预读吞掉客户端管道化的 TLS ClientHello 字节
            val rawStream = client.getInputStream()
            val rawOut = BufferedOutputStream(client.getOutputStream(), BUFFER_SIZE)

            val requestHead = readHttpHead(rawStream) ?: return
            val parts = requestHead.startLine.split(' ')
            if (parts.size < 3) return
            val method = parts[0].uppercase(Locale.ROOT)
            val target = parts[1]

            if (method == "CONNECT") {
                val (host, port) = parseHostPort(target, defaultPort = 443)
                if (!shouldMitm(host)) {
                    // 透传模式先连通上游再回 200，上游不通则准确回 502 Bad Gateway
                    val upstream = try {
                        openUpstreamRawSocket(host, port)
                    } catch (_: Exception) {
                        runCatching {
                            rawOut.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                            rawOut.flush()
                        }
                        return
                    }
                    try {
                        rawOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                        rawOut.flush()
                        pipeBidirectional(
                            client = client,
                            clientIn = BufferedInputStream(rawStream, BUFFER_SIZE),
                            clientOut = rawOut,
                            upstream = upstream,
                            upstreamIn = upstream.getInputStream(),
                            upstreamOut = upstream.getOutputStream(),
                        )
                    } finally {
                        releaseSocket(upstream)
                    }
                } else {
                    rawOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    rawOut.flush()
                    handleMitmConnect(client, host, port)
                }
            } else {
                relayHttpRequest(
                    clientSocket = client,
                    requestHead = requestHead,
                    clientIn = BufferedInputStream(rawStream, BUFFER_SIZE),
                    clientOut = rawOut,
                    scheme = "http",
                    defaultHost = null,
                    defaultPort = 80,
                    tlsUpstream = false,
                    lockHostPort = false,
                )
            }
        } catch (_: IOException) {
            // 客户端断开连接属正常现象
        } catch (e: Exception) {
            AppLog.w(TAG, "代理连接处理异常：${e.message}")
        } finally {
            releaseSocket(client)
        }
    }

    private fun handleMitmConnect(client: Socket, host: String, port: Int) {
        val cleanHost = host.trimEnd('.')
        val norm = ChannelsStreamFilter.normalizeHost(cleanHost)
        var wrapped: SSLSocket? = null
        val sslSocket = try {
            val ctx = caAuthority.sslContextForHost(cleanHost)
            val created = (ctx.socketFactory.createSocket(client, cleanHost, port, true) as SSLSocket).apply {
                useClientMode = false
                soTimeout = SOCKET_READ_TIMEOUT_MS
            }
            wrapped = created
            trackSocket(created)
            created.startHandshake()
            created
        } catch (e: Exception) {
            releaseSocket(wrapped)
            // 仅真正 TLS 证书/握手拒绝才加入本次透传旁路，避免浏览器取消空闲预连接误封域名
            if (running.get() && e is SSLException) {
                bypassedHosts.add(norm)
                AppLog.w(TAG, "目标域名 [$norm] TLS 握手未通过，已自动加入本次透传旁路：${e.message}")
            }
            return
        }

        try {
            val tlsIn = BufferedInputStream(sslSocket.inputStream, BUFFER_SIZE)
            val tlsOut = BufferedOutputStream(sslSocket.outputStream, BUFFER_SIZE)
            val head = readHttpHead(tlsIn) ?: return
            relayHttpRequest(
                clientSocket = sslSocket,
                requestHead = head,
                clientIn = tlsIn,
                clientOut = tlsOut,
                scheme = "https",
                defaultHost = cleanHost,
                defaultPort = port,
                tlsUpstream = true,
                lockHostPort = true,
            )
        } finally {
            releaseSocket(sslSocket)
        }
    }

    private fun pipeBidirectional(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstream: Socket,
        upstreamIn: InputStream,
        upstreamOut: OutputStream,
    ) {
        upstream.soTimeout = 0
        client.soTimeout = 0
        val pool = executor ?: return
        val c2u = pool.submit {
            runCatching { copyRaw(clientIn, upstreamOut) }
            if (upstream !is SSLSocket) {
                runCatching { upstream.shutdownOutput() }
            } else {
                // SSLSocket 不支持半关闭，客户端先关时主动关闭上游以解除反方向阻塞
                runCatching { upstream.close() }
            }
        }
        try {
            copyRaw(upstreamIn, clientOut)
        } finally {
            runCatching { if (client !is SSLSocket) client.shutdownOutput() }
            runCatching { c2u.get(HALF_CLOSE_GRACE_MS, TimeUnit.MILLISECONDS) }.onFailure {
                c2u.cancel(true)
            }
            runCatching { upstream.close() }
            runCatching { client.close() }
        }
    }

    private fun relayHttpRequest(
        clientSocket: Socket,
        requestHead: HttpHead,
        clientIn: InputStream,
        clientOut: OutputStream,
        scheme: String,
        defaultHost: String?,
        defaultPort: Int,
        tlsUpstream: Boolean,
        lockHostPort: Boolean,
    ) {
        val parts = requestHead.startLine.split(' ')
        if (parts.size < 3) return
        val method = parts[0]
        val rawTarget = parts[1]
        val version = parts[2]

        val resolved = resolveTarget(
            scheme = scheme,
            rawTarget = rawTarget,
            hostHeader = requestHead.header("host"),
            defaultHost = defaultHost,
            defaultPort = defaultPort,
            lockHostPort = lockHostPort,
        ) ?: return

        val isWebSocketUpgrade = requestHead.header("upgrade")?.equals("websocket", ignoreCase = true) == true
        val expectsContinue = requestHead.header("expect")?.contains("100-continue", ignoreCase = true) == true

        val upstream = openUpstreamSocket(resolved.host, resolved.port, tls = tlsUpstream)
        try {
            upstream.soTimeout = SOCKET_READ_TIMEOUT_MS
            val upOut = BufferedOutputStream(upstream.getOutputStream(), BUFFER_SIZE)
            val upIn = BufferedInputStream(upstream.getInputStream(), BUFFER_SIZE)

            val sb = StringBuilder()
            sb.append(method).append(' ').append(resolved.pathAndQuery).append(' ').append(version).append("\r\n")
            var hasHost = false
            for ((name, value) in requestHead.headers) {
                val lower = name.lowercase(Locale.ROOT)
                if (lower == "proxy-connection" || lower == "keep-alive") continue
                if (lower == "expect" && expectsContinue) continue
                if (lower == "connection" && !isWebSocketUpgrade) continue
                if (lower == "host") hasHost = true
                sb.append(name).append(": ").append(value).append("\r\n")
            }
            if (!hasHost) {
                val hostVal = if (resolved.port == defaultPort) formatHostOnly(resolved.host) else formatHostPort(resolved.host, resolved.port)
                sb.append("Host: ").append(hostVal).append("\r\n")
            }
            if (!isWebSocketUpgrade) {
                sb.append("Connection: close\r\n")
            }
            sb.append("\r\n")
            upOut.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            upOut.flush()

            if (expectsContinue) {
                clientOut.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                clientOut.flush()
            }

            val reqTransferEncoding = requestHead.header("transfer-encoding").orEmpty().lowercase(Locale.ROOT)
            val reqContentLength = requestHead.header("content-length")?.trim()?.toLongOrNull() ?: 0L
            if (reqTransferEncoding.contains("chunked")) {
                copyChunkedStream(clientIn, upOut, tee = null)
            } else if (reqContentLength > 0L) {
                copyFixedLength(clientIn, upOut, reqContentLength, tee = null)
            }
            upOut.flush()

            // 透传 100 Continue / 103 Early Hints 等全部 1xx 临时响应（101 协议升级除外）
            var respHead = readHttpHead(upIn) ?: return
            while (true) {
                val interim = parseStatusCode(respHead.startLine)
                if (interim !in 100..199 || interim == 101) break
                if (interim != 100 || !expectsContinue) {
                    writeHead(clientOut, respHead, forceClose = false)
                }
                respHead = readHttpHead(upIn) ?: return
            }

            val statusCode = parseStatusCode(respHead.startLine)
            if (statusCode == 101 && isWebSocketUpgrade) {
                writeHead(clientOut, respHead, forceClose = false)
                pipeBidirectional(
                    client = clientSocket,
                    clientIn = clientIn,
                    clientOut = clientOut,
                    upstream = upstream,
                    upstreamIn = upIn,
                    upstreamOut = upOut,
                )
                return
            }

            val contentType = respHead.header("content-type")
            val contentDisposition = respHead.header("content-disposition")
            val contentEncoding = respHead.header("content-encoding").orEmpty().trim().lowercase(Locale.ROOT)
            val respCl = respHead.header("content-length")?.trim()?.toLongOrNull()
            val rangeTotal = parseContentRangeTotal(respHead.header("content-range"))
            val totalLength = if (statusCode == 206) {
                rangeTotal ?: -1L
            } else {
                rangeTotal ?: respCl ?: -1L
            }
            val effectiveScope = captureScope ?: SnifferCaptureScope.CHANNELS_ONLY
            // 明文 HTTP 同样跳过敏感与本地主机，绝不收集其资源或 Cookie
            val allowSniffThisHost = !SnifferClassifier.isHardDeniedHost(resolved.host)

            val classification = if (allowSniffThisHost && method.equals("GET", ignoreCase = true)) {
                SnifferClassifier.classify(
                    url = resolved.fullUrl,
                    statusCode = statusCode,
                    contentType = contentType,
                    contentDisposition = contentDisposition,
                    contentLength = totalLength,
                    scope = effectiveScope,
                )
            } else null

            val resource = classification?.let { cls ->
                val effectiveLength = if (cls.kind == SnifferResourceKind.LIVE && cls.formatBadge == "HLS") {
                    -1L
                } else totalLength
                CapturedResource(
                    id = UUID.randomUUID().toString(),
                    url = resolved.fullUrl,
                    host = resolved.host,
                    kind = cls.kind,
                    formatBadge = cls.formatBadge,
                    extension = cls.extension,
                    contentType = contentType,
                    contentLength = effectiveLength,
                    suggestedFilename = SnifferClassifier.deriveFilename(resolved.fullUrl, contentDisposition, cls),
                    referer = requestHead.header("referer"),
                    userAgent = requestHead.header("user-agent"),
                    cookieHeader = requestHead.cookieHeader(),
                )
            }

            // 兼容旧回调（直播流即时触发）
            if (resource != null && resource.kind == SnifferResourceKind.LIVE) {
                resource.toLegacyStreamOrNull()?.let { legacy ->
                    runCatching { onCaptured(legacy) }
                }
            }

            // 仅对完整 200 OK、未压缩且 ≤ 2MB 的图片响应体在流式透传时顺手采样做本地缩略图（不采样 206 分段）
            val shouldTeeImage = resource != null &&
                statusCode == 200 &&
                resource.kind == SnifferResourceKind.IMAGE &&
                onResourceCaptured != null &&
                (contentEncoding.isEmpty() || contentEncoding == "identity") &&
                (respCl == null || respCl in 1L..MAX_THUMB_TEE_BYTES)

            if (resource != null && !shouldTeeImage) {
                runCatching { onResourceCaptured?.invoke(resource, null) }
            }

            writeHead(clientOut, respHead, forceClose = true)
            if (method.equals("HEAD", ignoreCase = true) || statusCode in listOf(204, 304) || statusCode in 100..199) {
                return
            }

            // 直播流、音视频渐进下载与 SSE/长轮询解除 20s 读超时，防止中途断开
            val lowerMime = contentType.orEmpty().lowercase(Locale.ROOT)
            val isLongStream = resource?.kind in setOf(
                SnifferResourceKind.LIVE,
                SnifferResourceKind.VIDEO,
                SnifferResourceKind.AUDIO,
            ) || lowerMime.contains("text/event-stream")
            if (isLongStream) {
                upstream.soTimeout = 0
            }

            val tee = if (shouldTeeImage) BoundedTeeBuffer(MAX_THUMB_TEE_BYTES) else null
            val byteCounter = LongArray(1)
            val respTe = respHead.header("transfer-encoding").orEmpty().lowercase(Locale.ROOT)
            val completedCleanly = when {
                respTe.contains("chunked") -> copyChunkedStream(upIn, clientOut, tee = tee, counter = byteCounter)
                respCl != null && respCl >= 0L -> copyFixedLength(upIn, clientOut, respCl, tee = tee, counter = byteCounter)
                else -> {
                    copyRaw(upIn, clientOut, tee = tee, counter = byteCounter)
                    true
                }
            }
            clientOut.flush()

            val transferredBytes = byteCounter[0]
            if (resource != null && shouldTeeImage) {
                val sampledBytes = if (completedCleanly) tee?.toBytesOrNull() else null
                val actualBytes = when {
                    sampledBytes != null -> sampledBytes.size.toLong()
                    completedCleanly && transferredBytes > 0L -> transferredBytes
                    else -> -1L
                }
                // 对未知 Content-Length（chunked/raw）的 <1KB 极小埋点像素图在采样完成后二次过滤
                if (resource.contentLength < 0L && actualBytes in 1L until 1024L) {
                    return
                }
                val finalRes = if (resource.contentLength < 0L && actualBytes > 0L) {
                    resource.copy(contentLength = actualBytes)
                } else {
                    resource
                }
                runCatching { onResourceCaptured?.invoke(finalRes, sampledBytes) }
            } else if (resource != null && completedCleanly && statusCode == 200 &&
                resource.kind != SnifferResourceKind.LIVE && resource.contentLength <= 0L &&
                (contentEncoding.isEmpty() || contentEncoding == "identity") && transferredBytes > 0L
            ) {
                runCatching { onResourceCaptured?.invoke(resource.copy(contentLength = transferredBytes), null) }
            }
        } finally {
            releaseSocket(upstream)
        }
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val total = header.substringAfterLast('/', "").trim()
        return total.toLongOrNull()?.takeIf { it > 0L }
    }

    private class BoundedTeeBuffer(private val limitBytes: Int) {
        private var out: ByteArrayOutputStream? = ByteArrayOutputStream(8192)
        private var overflowed = false

        fun write(buf: ByteArray, offset: Int, len: Int) {
            if (overflowed || len <= 0) return
            val cur = out ?: return
            if (cur.size() + len > limitBytes) {
                overflowed = true
                out = null
                return
            }
            cur.write(buf, offset, len)
        }

        fun toBytesOrNull(): ByteArray? = if (overflowed) null else out?.toByteArray()?.takeIf { it.isNotEmpty() }
    }

    private fun openUpstreamRawSocket(host: String, port: Int): Socket {
        upstreamSocketFactory?.let { return trackSocket(it(host, port)) }
        val upstream = upstreamProxy
        if (upstream != null && !upstream.shouldBypass(host)) {
            val sock = trackSocket(Socket())
            try {
                sock.connect(InetSocketAddress(upstream.host, upstream.port), CONNECT_TIMEOUT_MS)
                sock.soTimeout = SOCKET_READ_TIMEOUT_MS
                val targetAuthority = formatHostPort(host, port)
                val out = sock.getOutputStream()
                val req = "CONNECT $targetAuthority HTTP/1.1\r\nHost: $targetAuthority\r\n\r\n"
                out.write(req.toByteArray(Charsets.ISO_8859_1))
                out.flush()
                val head = readHttpHead(sock.getInputStream())
                    ?: throw IOException("上游代理未返回 CONNECT 响应")
                val code = parseStatusCode(head.startLine)
                if (code !in 200..299) {
                    throw IOException("上游代理拒绝隧道请求：HTTP $code")
                }
                return sock
            } catch (e: Exception) {
                releaseSocket(sock)
                throw e
            }
        }
        val direct = trackSocket(Socket())
        try {
            direct.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            return direct
        } catch (e: Exception) {
            releaseSocket(direct)
            throw e
        }
    }

    private fun openUpstreamSocket(host: String, port: Int, tls: Boolean): Socket {
        val cleanHost = host.trimEnd('.')
        val raw = openUpstreamRawSocket(cleanHost, port)
        if (!tls) return raw
        var ssl: SSLSocket? = null
        return try {
            val created = trackSocket(upstreamSslSocketFactory.createSocket(raw, cleanHost, port, true) as SSLSocket)
            ssl = created
            val params = created.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            if (!LocalCaAuthority.isIpLiteral(cleanHost) && cleanHost.isNotBlank()) {
                runCatching { SNIHostName(cleanHost) }.getOrNull()?.let { sni ->
                    params.serverNames = listOf(sni)
                }
            }
            created.sslParameters = params
            created.soTimeout = SOCKET_READ_TIMEOUT_MS
            created.startHandshake()
            activeSockets.remove(raw)
            created
        } catch (e: Exception) {
            releaseSocket(ssl)
            releaseSocket(raw)
            throw e
        }
    }

    private data class HttpHead(
        val startLine: String,
        val headers: List<Pair<String, String>>,
    ) {
        fun header(name: String): String? =
            headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

        fun cookieHeader(): String? =
            headers.asSequence()
                .filter { it.first.equals("cookie", ignoreCase = true) }
                .map { it.second.trim().trimEnd(';') }
                .filter { it.isNotEmpty() }
                .joinToString("; ")
                .ifEmpty { null }
    }

    private data class ResolvedTarget(
        val host: String,
        val port: Int,
        val pathAndQuery: String,
        val fullUrl: String,
    )

    private fun resolveTarget(
        scheme: String,
        rawTarget: String,
        hostHeader: String?,
        defaultHost: String?,
        defaultPort: Int,
        lockHostPort: Boolean,
    ): ResolvedTarget? {
        if (rawTarget.startsWith("http://", ignoreCase = true) || rawTarget.startsWith("https://", ignoreCase = true)) {
            val parsed = parseAbsoluteHttpUrl(rawTarget) ?: return null
            val host = if (lockHostPort && !defaultHost.isNullOrBlank()) defaultHost else parsed.host
            val port = if (lockHostPort && !defaultHost.isNullOrBlank()) defaultPort else parsed.port
            val isDefaultPort = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
            val authority = if (isDefaultPort) formatHostOnly(host) else formatHostPort(host, port)
            return ResolvedTarget(
                host = host,
                port = port,
                pathAndQuery = parsed.pathAndQuery,
                fullUrl = "$scheme://$authority${parsed.pathAndQuery}",
            )
        }

        val (host, port) = when {
            lockHostPort && !defaultHost.isNullOrBlank() -> defaultHost to defaultPort
            !hostHeader.isNullOrBlank() -> parseHostPort(hostHeader, defaultPort)
            !defaultHost.isNullOrBlank() -> defaultHost to defaultPort
            else -> return null
        }
        val path = if (rawTarget.startsWith("/")) rawTarget else "/$rawTarget"
        val isDefaultPort = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        val authority = if (isDefaultPort) formatHostOnly(host) else formatHostPort(host, port)
        return ResolvedTarget(
            host = host,
            port = port,
            pathAndQuery = path,
            fullUrl = "$scheme://$authority$path",
        )
    }

    private fun parseAbsoluteHttpUrl(rawTarget: String): ResolvedTarget? {
        runCatching { URI(rawTarget) }.getOrNull()?.let { uri ->
            val host = uri.host?.trim('[', ']')?.takeIf { it.isNotBlank() }
            if (host != null) {
                val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
                val rawPath = uri.rawPath.orEmpty().ifEmpty { "/" }
                val pathAndQuery = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"
                return ResolvedTarget(host = host, port = port, pathAndQuery = pathAndQuery, fullUrl = rawTarget)
            }
        }
        // 兜底解析包含未转义 | / { / } 等特殊查询字符的真实线上 URL
        val scheme = rawTarget.substringBefore("://").lowercase(Locale.ROOT)
        val rest = rawTarget.substringAfter("://", "")
        if (rest.isBlank()) return null
        val slashIdx = rest.indexOf('/')
        val authority = if (slashIdx >= 0) rest.substring(0, slashIdx) else rest
        val pathAndQuery = if (slashIdx >= 0) rest.substring(slashIdx) else "/"
        val defaultPort = if (scheme == "https") 443 else 80
        val (host, port) = parseHostPort(authority, defaultPort)
        if (host.isBlank()) return null
        return ResolvedTarget(host = host, port = port, pathAndQuery = pathAndQuery, fullUrl = rawTarget)
    }

    private fun formatHostOnly(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    private fun formatHostPort(host: String, port: Int): String =
        "${formatHostOnly(host)}:$port"

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
        val clean = authority.trim()
        if (clean.startsWith("[")) {
            val endBracket = clean.indexOf(']')
            if (endBracket > 0) {
                val host = clean.substring(1, endBracket)
                val port = clean.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colon = clean.lastIndexOf(':')
        if (colon > 0 && colon < clean.lastIndex) {
            val port = clean.substring(colon + 1).toIntOrNull()
            if (port != null) return clean.substring(0, colon) to port
        }
        return clean to defaultPort
    }

    private fun readHttpHead(input: InputStream): HttpHead? {
        val startLine = readAsciiLine(input) ?: return null
        if (startLine.isEmpty()) return null
        val headers = ArrayList<Pair<String, String>>(16)
        var totalBytes = startLine.length
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            totalBytes += line.length
            if (totalBytes > MAX_HEADER_BYTES) throw IOException("HTTP 头部过大")
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers.add(line.substring(0, colon).trim() to line.substring(colon + 1).trim())
            }
        }
        return HttpHead(startLine = startLine, headers = headers)
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                buf.write(b)
                if (buf.size() > MAX_LINE_BYTES) throw IOException("HTTP 头行过长")
            }
        }
        return buf.toString(Charsets.ISO_8859_1.name())
    }

    private fun writeHead(output: OutputStream, head: HttpHead, forceClose: Boolean) {
        val sb = StringBuilder()
        sb.append(head.startLine).append("\r\n")
        for ((name, value) in head.headers) {
            val lower = name.lowercase(Locale.ROOT)
            if (forceClose && (lower == "connection" || lower == "keep-alive" || lower == "proxy-connection")) continue
            sb.append(name).append(": ").append(value).append("\r\n")
        }
        if (forceClose) {
            sb.append("Connection: close\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    private fun parseStatusCode(statusLine: String): Int =
        statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0

    private fun copyRaw(
        input: InputStream,
        output: OutputStream,
        tee: BoundedTeeBuffer? = null,
        counter: LongArray? = null,
    ) {
        val buf = ByteArray(BUFFER_SIZE)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            if (input.available() == 0) output.flush()
            tee?.write(buf, 0, n)
            if (counter != null) counter[0] += n
        }
        output.flush()
    }

    private fun copyFixedLength(
        input: InputStream,
        output: OutputStream,
        totalBytes: Long,
        tee: BoundedTeeBuffer? = null,
        counter: LongArray? = null,
    ): Boolean {
        val buf = ByteArray(BUFFER_SIZE)
        var remaining = totalBytes
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, toRead)
            if (n <= 0) {
                output.flush()
                return false
            }
            output.write(buf, 0, n)
            if (input.available() == 0) output.flush()
            tee?.write(buf, 0, n)
            if (counter != null) counter[0] += n
            remaining -= n
        }
        output.flush()
        return true
    }

    private fun copyChunkedStream(
        input: InputStream,
        output: OutputStream,
        tee: BoundedTeeBuffer? = null,
        counter: LongArray? = null,
    ): Boolean {
        val buf = ByteArray(BUFFER_SIZE)
        while (true) {
            val sizeLine = readAsciiLine(input) ?: return false
            output.write((sizeLine + "\r\n").toByteArray(Charsets.ISO_8859_1))
            val chunkSize = sizeLine.substringBefore(';').trim().toLongOrNull(16) ?: return false
            if (chunkSize < 0L) return false
            if (chunkSize == 0L) {
                while (true) {
                    val trailer = readAsciiLine(input) ?: return false
                    output.write((trailer + "\r\n").toByteArray(Charsets.ISO_8859_1))
                    if (trailer.isEmpty()) break
                }
                output.flush()
                return true
            }
            var remaining = chunkSize
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) return false
                output.write(buf, 0, n)
                tee?.write(buf, 0, n)
                if (counter != null) counter[0] += n
                remaining -= n
            }
            val crlf = readAsciiLine(input) ?: return false
            output.write((crlf + "\r\n").toByteArray(Charsets.ISO_8859_1))
            if (input.available() == 0) output.flush()
        }
    }

    companion object {
        private const val TAG = "ChannelsSnifferProxy"
        private const val BUFFER_SIZE = 16 * 1024
        private const val MAX_THUMB_TEE_BYTES = 2 * 1024 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val SOCKET_READ_TIMEOUT_MS = 20_000
        private const val HALF_CLOSE_GRACE_MS = 1_500L
        private const val MAX_LINE_BYTES = 16 * 1024
        private const val MAX_HEADER_BYTES = 64 * 1024
    }
}
