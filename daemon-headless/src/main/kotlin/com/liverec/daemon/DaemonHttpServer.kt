package com.liverec.daemon

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.RoomIdValidator
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 零第三方框架纯 Kotlin HTTP/1.1 + RFC 6455 WebSocket 本地控制面服务器：
 * - 仅绑定 `127.0.0.1` 随机端口；
 * - 所有 HTTP 与 WebSocket 路由强制常量时间校验 `X-MeloCap-Token`（失败一律返回 401）；
 * - WS 连接关闭 readTimeout，自动回复 PONG 并每 15 秒发送保活 PING；
 * - 避免引入 Netty/Ktor/Jetty，大幅降低轻后台 Metaspace 与 RSS 占用。
 */
internal class DaemonHttpServer(
    private val token: String,
    private val sessionManager: DaemonSessionManager,
    private val monitorService: DaemonMonitorService,
    private val onShutdownRequested: () -> Unit,
    private val startedAtMillis: Long = System.currentTimeMillis(),
    private val trayController: DaemonTrayController = NoopDaemonTrayController,
) {
    private val serverSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 50)
    }

    val port: Int get() = serverSocket.localPort
    private val running = AtomicBoolean(false)
    private val tokenBytes = token.toByteArray(StandardCharsets.UTF_8)
    private val wsClients = CopyOnWriteArrayList<WsClient>()
    private val executor = java.util.concurrent.ThreadPoolExecutor(
        2,
        MAX_HTTP_WORKERS,
        30L,
        TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(64),
        { r -> Thread(r, "melocap-daemon-http").apply { isDaemon = true } },
    ).apply { allowCoreThreadTimeOut(true) }
    private val pingScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "melocap-daemon-ws-ping").apply { isDaemon = true }
    }

    fun hasWsClients(): Boolean = wsClients.isNotEmpty()

    @Volatile
    private var acceptThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        acceptThread = thread(isDaemon = true, name = "melocap-daemon-accept") {
            while (running.get() && !serverSocket.isClosed) {
                val sock = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                executor.execute { handleConnection(sock) }
            }
        }
        pingScheduler.scheduleAtFixedRate(
            { sendKeepalivePings() },
            WS_PING_INTERVAL_SECONDS,
            WS_PING_INTERVAL_SECONDS,
            TimeUnit.SECONDS,
        )
    }

    fun broadcastEvent(eventJson: JSONObject) {
        val text = eventJson.toString()
        val dead = ArrayList<WsClient>()
        for (client in wsClients) {
            if (!client.sendText(text)) {
                dead += client
            }
        }
        if (dead.isNotEmpty()) {
            wsClients.removeAll(dead.toSet())
            dead.forEach { it.closeSilently() }
        }
    }

    fun close() {
        if (!running.compareAndSet(true, false)) return
        pingScheduler.shutdownNow()
        wsClients.forEach { it.closeSilently() }
        wsClients.clear()
        runCatching { serverSocket.close() }
        executor.shutdownNow()
        runCatching { acceptThread?.join(500L) }
    }

    private fun handleConnection(sock: Socket) {
        var upgraded = false
        try {
            sock.tcpNoDelay = true
            sock.soTimeout = HTTP_READ_TIMEOUT_MS
            val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val output = BufferedOutputStream(sock.getOutputStream(), 16 * 1024)

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                sendJson(output, 400, errorJson("Malformed request line"))
                return
            }
            val method = parts[0].uppercase()
            val rawTarget = parts[1]
            val path = rawTarget.substringBefore('?')
            val headers = LinkedHashMap<String, String>()
            var headerCount = 0
            var sawBlankTerminator = false
            while (headerCount < MAX_HEADERS) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) {
                    sawBlankTerminator = true
                    break
                }
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
                headerCount++
            }
            if (!sawBlankTerminator) {
                sendJson(output, 400, errorJson("Incomplete HTTP headers"))
                return
            }

            // 强制鉴权：所有 HTTP 与 WebSocket 路由（含 /health）都必须通过常量时间 token 校验；query token 仅限 WS 握手兜底
            val providedToken = headers[DaemonProtocol.TOKEN_HEADER.lowercase()]
                ?: if (method == "GET" && path == "/v1/sessions/ws") extractQueryParam(rawTarget, "token") else null
            if (!isAuthorized(providedToken)) {
                sendJson(output, 401, errorJson("Unauthorized"))
                return
            }

            val upgradeHeader = headers["upgrade"]
            if (method == "GET" && path == "/v1/sessions/ws" && upgradeHeader.equals("websocket", ignoreCase = true)) {
                handleWebSocketUpgrade(sock, input, output, headers)
                upgraded = true
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                sendJson(output, 413, errorJson("Request body too large"))
                return
            }
            val bodyBytes = if (contentLength > 0) readFully(input, contentLength) else ByteArray(0)
            val bodyText = if (bodyBytes.isNotEmpty()) String(bodyBytes, StandardCharsets.UTF_8) else ""

            dispatchHttp(method, path, bodyText, output)
        } catch (_: IOException) {
            // 断开或超时属正常网络事件
        } catch (e: Exception) {
            AppLog.w(TAG, "处理请求异常：${e.message}")
        } finally {
            if (!upgraded) {
                runCatching { sock.close() }
            }
        }
    }

    private fun dispatchHttp(method: String, path: String, bodyText: String, out: OutputStream) {
        when {
            method == "GET" && path == "/health" -> {
                val rt = Runtime.getRuntime()
                sendJson(
                    out,
                    200,
                    JSONObject()
                        .put("ok", true)
                        .put("pid", ProcessHandle.current().pid())
                        .put("uptimeMillis", (System.currentTimeMillis() - startedAtMillis).coerceAtLeast(0L))
                        .put("activeSessions", sessionManager.activeCount())
                        .put("monitorRunning", monitorService.isRunning())
                        .put("heapUsedBytes", rt.totalMemory() - rt.freeMemory())
                        .put("heapTotalBytes", rt.totalMemory())
                        .put("protocolVersion", DaemonProtocol.PROTOCOL_VERSION),
                )
            }

            method == "GET" && path == "/v1/sessions" -> {
                sendJsonArray(out, 200, sessionManager.listSummaries())
            }

            method == "POST" && path == "/v1/sessions/start" -> {
                val obj = parseJsonObject(bodyText) ?: return sendJson(out, 400, errorJson("Invalid JSON body"))
                val req = parseStartRequest(obj)
                if (req.isFailure) {
                    return sendJson(out, 400, errorJson(req.exceptionOrNull()?.message ?: "Bad request"))
                }
                val started = sessionManager.startSession(req.getOrThrow())
                if (started.isSuccess) {
                    sendJson(out, 200, started.getOrThrow())
                } else {
                    val err = started.exceptionOrNull()
                    val code = when (err) {
                        is SecurityException -> 403
                        is IllegalArgumentException -> 400
                        else -> 409
                    }
                    sendJson(out, code, errorJson(err?.message ?: "Failed to start session"))
                }
            }

            method == "POST" && path == "/v1/detach-all" -> {
                val count = sessionManager.detachAll()
                sendJson(out, 200, JSONObject().put("detachedCount", count))
            }

            method == "POST" && path.startsWith("/v1/sessions/") && path.endsWith("/stop") -> {
                val id = path.removePrefix("/v1/sessions/").removeSuffix("/stop")
                if (!validateSessionId(id)) return sendJson(out, 400, errorJson("Invalid session id"))
                if (sessionManager.stopSession(id)) {
                    sendJson(out, 200, JSONObject().put("status", "stopping"))
                } else {
                    sendJson(out, 404, errorJson("Session not found"))
                }
            }

            method == "POST" && path.startsWith("/v1/sessions/") && path.endsWith("/split") -> {
                val id = path.removePrefix("/v1/sessions/").removeSuffix("/split")
                if (!validateSessionId(id)) return sendJson(out, 400, errorJson("Invalid session id"))
                val status = sessionManager.requestSplit(id)
                if (status != null) {
                    sendJson(out, 200, JSONObject().put("status", status))
                } else {
                    sendJson(out, 404, errorJson("Session not found"))
                }
            }

            method == "PATCH" && path.startsWith("/v1/sessions/") && path.endsWith("/segment") -> {
                val id = path.removePrefix("/v1/sessions/").removeSuffix("/segment")
                if (!validateSessionId(id)) return sendJson(out, 400, errorJson("Invalid session id"))
                val obj = parseJsonObject(bodyText) ?: return sendJson(out, 400, errorJson("Invalid JSON body"))
                if (!obj.has("segmentMinutes") || obj.isNull("segmentMinutes")) {
                    return sendJson(out, 400, errorJson("Missing segmentMinutes"))
                }
                val segWire = obj.optInt("segmentMinutes", 0)
                if (sessionManager.updateSegmentMinutes(id, segWire)) {
                    sendJson(out, 200, JSONObject().put("ok", true))
                } else {
                    sendJson(out, 404, errorJson("Session not found"))
                }
            }

            method == "POST" && path.startsWith("/v1/sessions/") && path.endsWith("/detach") -> {
                val id = path.removePrefix("/v1/sessions/").removeSuffix("/detach")
                if (!validateSessionId(id)) return sendJson(out, 400, errorJson("Invalid session id"))
                if (sessionManager.detachSession(id)) {
                    sendJson(out, 200, JSONObject().put("status", "detached"))
                } else {
                    sendJson(out, 404, errorJson("Session not found"))
                }
            }

            method == "GET" && path == "/v1/monitor/config" -> {
                sendJson(out, 200, monitorService.currentConfigJson())
            }

            method == "PUT" && path == "/v1/monitor/config" -> {
                val obj = parseJsonObject(bodyText) ?: return sendJson(out, 400, errorJson("Invalid JSON body"))
                val result = monitorService.applyConfigJson(obj)
                if (result.isSuccess) {
                    sendJson(out, 200, result.getOrThrow())
                } else {
                    sendJson(out, 400, errorJson(result.exceptionOrNull()?.message ?: "Invalid monitor config"))
                }
            }

            method == "GET" && path == "/v1/monitor/status" -> {
                sendJson(out, 200, monitorService.currentStatusJson())
            }

            method == "POST" && path == "/v1/monitor/check-now" -> {
                val obj = if (bodyText.isNotBlank()) parseJsonObject(bodyText) else null
                val streamerId = obj?.optString("streamerId", "")?.takeIf { it.isNotBlank() }
                monitorService.checkNow(streamerId)
                sendJson(out, 200, JSONObject().put("status", "checking"))
            }

            method == "POST" && path == "/v1/monitor/disarm" -> {
                val status = monitorService.disarm()
                sendJson(out, 200, status)
            }

            method == "POST" && path == "/v1/tray/show" -> {
                val obj = if (bodyText.isNotBlank()) parseJsonObject(bodyText) else null
                val language = obj?.optString("language", "")?.takeIf { it.isNotBlank() }
                trayController.show(language)
                sendJson(out, 200, JSONObject().put("visible", trayController.isVisible))
            }

            method == "POST" && path == "/v1/tray/hide" -> {
                trayController.hide()
                sendJson(out, 200, JSONObject().put("visible", trayController.isVisible))
            }

            method == "POST" && path == "/v1/shutdown" -> {
                sendJson(out, 200, JSONObject().put("status", "shutting_down"))
                thread(isDaemon = true, name = "melocap-daemon-shutdown-trigger") {
                    runCatching { Thread.sleep(50L) }
                    onShutdownRequested()
                }
            }

            else -> sendJson(out, 404, errorJson("Not found: $method $path"))
        }
    }

    private fun parseStartRequest(obj: JSONObject): Result<StartSessionRequest> {
        val platformKey = obj.optString("platform", "").trim().lowercase()
        val platform = PlatformId.fromKey(platformKey)
            ?: return Result.failure(IllegalArgumentException("不支持的平台：$platformKey"))
        val roomId = obj.optString("roomId", "").trim()
        val check = RoomIdValidator.validateRoomId(roomId)
        if (check is RoomIdValidator.Result.Invalid) {
            return Result.failure(IllegalArgumentException(check.reason))
        }
        val sessionDir = obj.optString("sessionDir", "").trim()
        if (sessionDir.isEmpty()) {
            return Result.failure(IllegalArgumentException("sessionDir 不能为空"))
        }
        val rawSeg = obj.optInt("segmentMinutes", MonitorConfig.DEFAULT_SEGMENT_MINUTES)
        val segWire = DaemonProtocol.normalizeSegmentMinutesForWire(rawSeg)
        return Result.success(
            StartSessionRequest(
                sessionId = obj.optString("sessionId", "").takeIf { it.isNotBlank() },
                relayKey = obj.optString("relayKey", "").ifBlank { "${platform.key}:$roomId" },
                platform = platform,
                roomId = roomId,
                streamerId = obj.optString("streamerId", "").takeIf { it.isNotBlank() },
                displayName = obj.optString("displayName", "").takeIf { it.isNotBlank() },
                sessionDir = sessionDir,
                quality = obj.optInt("quality", QUALITY_AUTO),
                qualityLabel = obj.optString("qualityLabel", "").takeIf { it.isNotBlank() },
                roomTitle = obj.optString("roomTitle", "").takeIf { it.isNotBlank() },
                anchorName = obj.optString("anchorName", "").takeIf { it.isNotBlank() },
                automatic = obj.optBoolean("automatic", false),
                segmentMinutesWire = segWire,
                recordDanmaku = obj.optBoolean("recordDanmaku", true),
                recordDanmakuGift = obj.optBoolean("recordDanmakuGift", false),
                minGiftPriceRmb = obj.optInt("minGiftPriceRmb", MonitorConfig.DEFAULT_MIN_GIFT_PRICE_RMB).coerceAtLeast(0),
                recordDanmakuSuperChat = obj.optBoolean("recordDanmakuSuperChat", true),
                filterDuplicateDanmaku = obj.optBoolean("filterDuplicateDanmaku", true),
                danmakuStyle = DaemonMonitorConfigState.decodeDanmakuStyle(obj.optJSONObject("danmakuStyle"), DanmakuStyleConfig()),
                danmakuFilter = DaemonMonitorConfigState.decodeDanmakuFilter(obj.optJSONObject("danmakuFilter"), DanmakuFilterConfig()),
                ffmpegPath = obj.optString("ffmpegPath", "").takeIf { it.isNotBlank() },
                detachOnDisconnect = obj.optBoolean("detachOnDisconnect", true),
                initialStream = DaemonStreamSpec.fromJson(obj.optJSONObject("initialStream")),
                recordingRoot = obj.optString("recordingRoot", "").takeIf { it.isNotBlank() },
                enableDanmakuClient = obj.optBoolean("enableDanmakuClient", true),
            ),
        )
    }

    private fun handleWebSocketUpgrade(
        sock: Socket,
        input: BufferedInputStream,
        output: BufferedOutputStream,
        headers: Map<String, String>,
    ) {
        val wsKey = headers["sec-websocket-key"]
        if (wsKey.isNullOrBlank()) {
            sendJson(output, 400, errorJson("Missing Sec-WebSocket-Key"))
            runCatching { sock.close() }
            return
        }
        val accept = computeWebSocketAccept(wsKey)
        val response = (
            "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)
        output.write(response)
        output.flush()

        // 关闭 readTimeout，配合 15 秒心跳与 Pong 超时（45s）淘汰僵死半开连接
        sock.soTimeout = 0
        val client = WsClient(sock, output)
        // 先发送初始快照再加入广播列表，避免并发 session_ended 抢在 snapshot 之前送达
        val snapshotOk = client.sendText(
            JSONObject()
                .put("event", "snapshot")
                .put("sessions", sessionManager.listSummaries())
                .put("monitor", monitorService.currentStatusJson())
                .toString(),
        )
        if (!snapshotOk) {
            client.closeSilently()
            return
        }
        wsClients += client

        try {
            readWebSocketLoop(input, client)
        } catch (_: Exception) {
            // 对端正常或异常断开
        } finally {
            wsClients.remove(client)
            client.closeSilently()
            if (wsClients.isEmpty()) {
                sessionManager.onUiClientDisconnected()
            }
        }
    }

    private fun readWebSocketLoop(input: InputStream, client: WsClient) {
        var fragBuffer: ByteArrayOutputStream? = null
        var fragOpcode = 0
        while (running.get() && !client.closed.get()) {
            val b0 = input.read()
            if (b0 < 0) break
            val b1 = input.read()
            if (b1 < 0) break
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val ext = readFully(input, 2)
                len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
            } else if (len == 127L) {
                val ext = readFully(input, 8)
                len = 0L
                for (i in 0 until 8) {
                    len = (len shl 8) or (ext[i].toLong() and 0xFFL)
                }
            }
            if (len < 0L || len > MAX_WS_FRAME_BYTES) {
                client.sendClose(1009)
                break
            }
            val maskKey = if (masked) readFully(input, 4) else null
            val payload = if (len > 0L) readFully(input, len.toInt()) else ByteArray(0)
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                }
            }

            when (opcode) {
                0x8 -> { // Close
                    client.sendClose(1000)
                    break
                }
                0x9 -> { // Ping -> Pong
                    client.markPong()
                    client.sendControl(0xA, payload)
                }
                0xA -> { // Pong
                    client.markPong()
                }
                0x0 -> { // Continuation
                    val buf = fragBuffer ?: continue
                    if (buf.size().toLong() + payload.size > MAX_WS_FRAME_BYTES) {
                        fragBuffer = null
                        client.sendClose(1009)
                        break
                    }
                    buf.write(payload)
                    if (fin && fragOpcode == 0x1) {
                        val text = buf.toString(StandardCharsets.UTF_8.name())
                        fragBuffer = null
                        handleWsText(text, client)
                    } else if (fin) {
                        fragBuffer = null
                    }
                }
                0x1 -> { // Text
                    if (fin) {
                        handleWsText(String(payload, StandardCharsets.UTF_8), client)
                    } else {
                        fragOpcode = 0x1
                        fragBuffer = ByteArrayOutputStream().apply { write(payload) }
                    }
                }
                else -> Unit
            }
        }
    }

    private fun handleWsText(text: String, client: WsClient) {
        val obj = parseJsonObject(text) ?: return
        when (obj.optString("cmd")) {
            "ping" -> client.sendText(JSONObject().put("event", "pong").put("t", System.currentTimeMillis()).toString())
            "list" -> client.sendText(JSONObject().put("event", "snapshot").put("sessions", sessionManager.listSummaries()).toString())
            "detach_all" -> {
                val count = sessionManager.detachAll()
                client.sendText(JSONObject().put("event", "detached_all").put("count", count).toString())
            }
        }
    }

    private fun sendKeepalivePings() {
        val nowNanos = System.nanoTime()
        val dead = ArrayList<WsClient>()
        for (client in wsClients) {
            if (nowNanos - client.lastPongNanos > WS_PONG_TIMEOUT_NANOS ||
                !client.sendControl(0x9, byteArrayOf('k'.code.toByte()))
            ) {
                dead += client
            }
        }
        if (dead.isNotEmpty()) {
            wsClients.removeAll(dead.toSet())
            dead.forEach { it.closeSilently() }
        }
    }

    private fun isAuthorized(provided: String?): Boolean {
        if (provided.isNullOrEmpty()) return false
        return MessageDigest.isEqual(tokenBytes, provided.toByteArray(StandardCharsets.UTF_8))
    }

    private fun validateSessionId(id: String): Boolean =
        id.isNotBlank() && id.length <= 128 && id.none { it == '/' || it == '\\' || it < ' ' } && !id.contains("..")

    private fun computeWebSocketAccept(key: String): String {
        val magic = key.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val hash = MessageDigest.getInstance("SHA-1").digest(magic.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(hash)
    }

    private fun extractQueryParam(rawTarget: String, name: String): String? {
        val qIdx = rawTarget.indexOf('?')
        if (qIdx < 0) return null
        val query = rawTarget.substring(qIdx + 1)
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq)
            if (k == name) {
                return runCatching {
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8.name())
                }.getOrNull()
            }
        }
        return null
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString(StandardCharsets.US_ASCII.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                buf.write(b)
                if (buf.size() > MAX_HEADER_LINE_BYTES) throw IOException("Header line too long")
            }
        }
        return buf.toString(StandardCharsets.US_ASCII.name())
    }

    private fun readFully(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(out, offset, length - offset)
            if (n < 0) throw EOFException("Unexpected EOF")
            offset += n
        }
        return out
    }

    private fun parseJsonObject(raw: String): JSONObject? = runCatching { JSONObject(raw) }.getOrNull()

    private fun errorJson(msg: String): JSONObject = JSONObject().put("error", msg)

    private fun sendJson(out: OutputStream, status: Int, json: JSONObject) =
        sendRawJson(out, status, json.toString())

    private fun sendJsonArray(out: OutputStream, status: Int, arr: JSONArray) =
        sendRawJson(out, status, arr.toString())

    private fun sendRawJson(out: OutputStream, status: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            else -> "Error"
        }
        val headers = (
            "HTTP/1.1 $status $reason\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)
        out.write(headers)
        out.write(bytes)
        out.flush()
    }

    private class WsClient(
        private val socket: Socket,
        private val out: OutputStream,
    ) {
        private val writeLock = Any()
        val closed = AtomicBoolean(false)

        @Volatile
        var lastPongNanos: Long = System.nanoTime()
            private set

        fun markPong() {
            lastPongNanos = System.nanoTime()
        }

        fun sendText(text: String): Boolean = sendFrame(0x1, text.toByteArray(StandardCharsets.UTF_8))

        fun sendControl(opcode: Int, payload: ByteArray): Boolean = sendFrame(opcode, payload.take(125).toByteArray())

        fun sendClose(code: Int) {
            val payload = byteArrayOf(((code ushr 8) and 0xFF).toByte(), (code and 0xFF).toByte())
            sendFrame(0x8, payload)
        }

        private fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
            if (closed.get()) return false
            return try {
                synchronized(writeLock) {
                    if (closed.get()) return false
                    out.write(0x80 or (opcode and 0x0F))
                    val len = payload.size
                    when {
                        len <= 125 -> out.write(len)
                        len <= 65535 -> {
                            out.write(126)
                            out.write((len ushr 8) and 0xFF)
                            out.write(len and 0xFF)
                        }
                        else -> {
                            out.write(127)
                            val lenLong = len.toLong()
                            for (shift in 56 downTo 0 step 8) {
                                out.write(((lenLong ushr shift) and 0xFFL).toInt())
                            }
                        }
                    }
                    if (payload.isNotEmpty()) out.write(payload)
                    out.flush()
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        fun closeSilently() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { socket.close() }
        }
    }

    companion object {
        private const val TAG = "DaemonHttpServer"
        private const val HTTP_READ_TIMEOUT_MS = 10_000
        private const val MAX_HEADERS = 64
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val MAX_BODY_BYTES = 4 * 1024 * 1024
        private const val MAX_WS_FRAME_BYTES = 2 * 1024 * 1024L
        private const val WS_PING_INTERVAL_SECONDS = 15L
        private const val WS_PONG_TIMEOUT_NANOS = 45_000_000_000L
        private const val MAX_HTTP_WORKERS = 32
    }
}
