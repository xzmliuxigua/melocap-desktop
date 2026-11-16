package com.liverec.desktop.danmaku.kuaishou

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuUnavailableException
import com.liverec.desktop.danmaku.buildDanmakuSocketClient
import com.liverec.desktop.danmaku.runDanmakuReconnectLoop
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.kuaishou.KUAISHOU_UA
import com.liverec.desktop.platform.kuaishou.KUAISHOU_WEB_BASE
import com.liverec.desktop.platform.kuaishou.KuaishouPlatform
import com.liverec.desktop.platform.kuaishou.KuaishouRoom
import com.liverec.desktop.platform.kuaishou.KuaishouRoomCache
import com.liverec.desktop.platform.kuaishou.KuaishouWebSocketInfo
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 快手弹幕客户端：负责连接管理、握手进房、心跳保活、消息分发与自动重连。
 *
 * ## 限流预算与缓存复用原则
 *
 * 快手按房间端点限流极其严格（十几个请求即进冷却），重连绝不能放大成请求风暴。
 * 遵循 `spike/kuaishou_findings.md` 分支 A 规则：
 * 1. **优先复用手上与 [KuaishouRoomCache] 中的连接信息**；
 * 2. 正常录制链路刚执行过 `resolveStream`，缓存命中率接近 100%，零额外 HTTP 请求；
 * 3. 若缓存未命中，两次 HTTP 刷新之间**必须强制间隔 ≥ 60 秒**，避免秒级退避打穿限流桶；
 * 4. 若当前房间暂未返回可用 `websocketInfo`，温和退避，**绝不抛出未捕获异常打断视频录制**。
 */
class KuaishouDanmaku(
    /** 录像输出时间轴现在到哪儿了。基准是视频，不是墙钟。 */
    private val positionMillis: () -> Long,
    private val platform: KuaishouPlatform = KuaishouPlatform(),
) : DanmakuClient {

    override val id: PlatformId = PlatformId.KUAISHOU

    private val client: OkHttpClient =
        buildDanmakuSocketClient(KuaishouProtocol.DEFAULT_HEARTBEAT_INTERVAL_MS)

    @Volatile
    private var stopped = false

    @Volatile
    private var activeSocket: WebSocket? = null

    private var cachedWsInfo: KuaishouWebSocketInfo? = null
    private var rejectedWsInfo: KuaishouWebSocketInfo? = null
    private var cachedLiveStreamId: String? = null
    private var lastFetchMillis = 0L
    private var addressIndex = 0

    private val giftTracker = KuaishouGiftTracker()

    override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
        runDanmakuReconnectLoop(
            tag = TAG,
            isStopped = { stopped },
        ) { connectOnce(roomId, onItem) }
    }

    /** 停止弹幕采集并关闭底层连接。 */
    fun stop() {
        stopped = true
        activeSocket?.cancel()
    }

    private suspend fun connectOnce(roomId: String, onItem: (DanmakuItem) -> Unit): Int {
        val conn = withContext(Dispatchers.IO) {
            obtainConnectionInfo(roomId)
        } ?: return 0

        AppLog.i(TAG, "快手弹幕连接 ${conn.wsUrl}（房间 $roomId，liveStreamId ${conn.liveStreamId}）")

        val request = Request.Builder()
            .url(conn.wsUrl)
            .header("User-Agent", KUAISHOU_UA)
            .header("Origin", KUAISHOU_WEB_BASE)
            .header("Referer", "$KUAISHOU_WEB_BASE/u/$roomId")
            .build()

        return try {
            withContext(Dispatchers.IO) {
                suspendCancellableCoroutine { cont ->
                    val bridge = SocketBridge(cont, conn.token, conn.liveStreamId, onItem)
                    val socket = client.newWebSocket(request, bridge)
                    activeSocket = socket
                    cont.invokeOnCancellation { socket.cancel() }
                }
            }
        } catch (e: IOException) {
            onConnectionFailure(conn.wsInfo)
            throw e
        }
    }

    private fun onConnectionFailure(wsInfo: KuaishouWebSocketInfo) {
        val next = addressIndex + 1
        if (next < wsInfo.addresses.size) {
            addressIndex = next
        } else {
            addressIndex = 0
            if (cachedWsInfo == wsInfo) {
                rejectedWsInfo = wsInfo
                cachedWsInfo = null
                cachedLiveStreamId = null
            }
        }
    }

    private suspend fun obtainConnectionInfo(roomId: String): ConnectionInfo? {
        val now = System.currentTimeMillis()
        var cached = KuaishouRoomCache.lookup(roomId, now)

        when (cached) {
            is KuaishouRoom.Offline, is KuaishouRoom.Unavailable ->
                throw DanmakuUnavailableException("房间 $roomId 未开播或不可用，停止弹幕采集")
            is KuaishouRoom.RateLimited ->
                throw IOException("房间 $roomId 处于限流状态，退避重试")
            is KuaishouRoom.Living -> {
                val fresh = cached.webSocket
                if (fresh != null && (fresh != rejectedWsInfo || now - lastFetchMillis < MIN_REFRESH_INTERVAL_MILLIS)) {
                    if (fresh != cachedWsInfo) addressIndex = 0
                    cachedWsInfo = fresh
                    cached.liveStreamId?.let { cachedLiveStreamId = it }
                }
            }
            else -> Unit
        }

        // 缓存中没有可用 websocket 信息时，限频尝试请求一次
        if (cachedWsInfo?.usable != true) {
            if (now - lastFetchMillis < MIN_REFRESH_INTERVAL_MILLIS) {
                AppLog.w(TAG, "房间 $roomId 暂无可用弹幕信息，距上次请求不足 60 秒，等待冷却")
                throw IOException("快手弹幕连接信息未就绪，等待冷却")
            }
            lastFetchMillis = now
            rejectedWsInfo = null
            addressIndex = 0
            try {
                platform.checkLive(roomId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "刷新房间 $roomId 弹幕信息失败：${e.message}")
            }
            cached = KuaishouRoomCache.lookup(roomId, System.currentTimeMillis())
            when (cached) {
                is KuaishouRoom.Offline, is KuaishouRoom.Unavailable ->
                    throw DanmakuUnavailableException("房间 $roomId 未开播或不可用，停止弹幕采集")
                is KuaishouRoom.RateLimited ->
                    throw IOException("房间 $roomId 处于限流状态，退避重试")
                is KuaishouRoom.Living -> {
                    cached.webSocket?.let { cachedWsInfo = it }
                    cached.liveStreamId?.let { cachedLiveStreamId = it }
                }
                else -> Unit
            }
        }

        val wsInfo = cachedWsInfo
        if (wsInfo == null || !wsInfo.usable) {
            AppLog.w(TAG, "房间 $roomId 暂无可用 WebSocket 连接信息（token/地址为空）")
            throw IOException("暂无可用快手 WebSocket 连接信息")
        }

        val addresses = wsInfo.addresses
        if (addresses.isEmpty()) throw IOException("WebSocket 地址列表为空")
        val wsUrl = addresses[Math.floorMod(addressIndex, addresses.size)]
        val token = wsInfo.token.orEmpty()
        val streamId = cachedLiveStreamId ?: roomId

        return ConnectionInfo(wsUrl, token, streamId, wsInfo)
    }

    private data class ConnectionInfo(
        val wsUrl: String,
        val token: String,
        val liveStreamId: String,
        val wsInfo: KuaishouWebSocketInfo,
    )

    private inner class SocketBridge(
        private val cont: CancellableContinuation<Int>,
        private val token: String,
        private val liveStreamId: String,
        private val onItem: (DanmakuItem) -> Unit,
    ) : WebSocketListener() {

        private var delivered = 0
        private val finished = AtomicBoolean(false)

        @Volatile
        private var socket: WebSocket? = null

        private val heartbeatScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var heartbeatIntervalMs = KuaishouProtocol.DEFAULT_HEARTBEAT_INTERVAL_MS

        private fun finish(result: Result<Int>) {
            if (!finished.compareAndSet(false, true)) return
            heartbeatScope.cancel()
            runCatching { socket?.cancel() }
            activeSocket = null
            result.fold(
                onSuccess = { cont.resumeWith(Result.success(it)) },
                onFailure = { cont.resumeWith(Result.failure(it)) },
            )
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket

            // 发送进房握手报文 CSWebEnterRoom
            val enterMessage = KuaishouProtocol.buildEnterRoomMessage(token, liveStreamId)
            val sent = runCatching {
                webSocket.send(enterMessage.toByteString())
            }.getOrDefault(false)

            if (!sent) {
                finish(Result.failure(IOException("进房报文发送失败，连接已终止")))
                return
            }
            AppLog.i(TAG, "快手弹幕已连接，进房包已发送")

            // 启动定时心跳保活
            heartbeatScope.launch {
                while (isActive) {
                    delay(heartbeatIntervalMs)
                    val heartbeatPacket = KuaishouProtocol.buildHeartbeatMessage()
                    val success = runCatching {
                        webSocket.send(heartbeatPacket.toByteString())
                    }.getOrDefault(false)

                    if (!success) {
                        AppLog.i(TAG, "心跳发送失败，连接已终止")
                        return@launch
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val parsed = KuaishouProtocol.decodeSocketMessage(bytes.toByteArray()) ?: return

            when (parsed.payloadType) {
                KuaishouProtocol.PAYLOAD_SC_ENTER_ROOM_ACK -> {
                    val ackInterval = KuaishouProtocol.parseEnterRoomAck(parsed.payload)
                    heartbeatIntervalMs = ackInterval
                    AppLog.i(TAG, "收到进房应答，心跳间隔设为 ${ackInterval}ms")
                }

                KuaishouProtocol.PAYLOAD_SC_HEARTBEAT_ACK -> {
                    // 心跳应答回显，静默处理
                }

                KuaishouProtocol.PAYLOAD_SC_FEED_PUSH,
                KuaishouProtocol.PAYLOAD_SC_WEB_COMMENT_FEED -> {
                    val atMillis = positionMillis()
                    val items = KuaishouProtocol.parseFeedPush(
                        parsed.payloadType,
                        parsed.payload,
                        atMillis,
                        giftTracker,
                    )
                    for (item in items) {
                        delivered++
                        onItem(item)
                    }
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            finish(Result.failure(IOException("快手弹幕 WebSocket 失败：${t.message}", t)))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            finish(Result.success(delivered))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finish(Result.success(delivered))
        }
    }

    companion object {
        private const val TAG = "KuaishouDanmaku"
        private const val MIN_REFRESH_INTERVAL_MILLIS = 60_000L
    }
}
