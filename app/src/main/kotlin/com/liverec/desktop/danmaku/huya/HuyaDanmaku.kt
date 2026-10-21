package com.liverec.desktop.danmaku.huya

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuUnavailableException
import com.liverec.desktop.danmaku.buildDanmakuSocketClient
import com.liverec.desktop.danmaku.runDanmakuReconnectLoop
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.huya.HUYA_PROFILE_ROOM_URL
import com.liverec.desktop.platform.huya.HUYA_STATUS_NO_SUCH_ROOM
import com.liverec.desktop.platform.huya.HUYA_WEB_BASE
import com.liverec.desktop.platform.huya.parsePresenterUid
import kotlinx.coroutines.CancellableContinuation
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
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 虎牙弹幕客户端：只负责取主播 uid、连接、注册、心跳、重连。
 */
class HuyaDanmaku(
    private val positionMillis: () -> Long,
) : DanmakuClient {

    override val id: PlatformId = PlatformId.HUYA

    private val client: OkHttpClient =
        buildDanmakuSocketClient(HuyaProtocol.HEARTBEAT_INTERVAL_MILLIS)

    @Volatile
    private var stopped = false

    @Volatile
    private var activeSocket: WebSocket? = null

    override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
        runDanmakuReconnectLoop(
            tag = TAG,
            isStopped = { stopped },
        ) { connectOnce(roomId, onItem) }
    }

    fun stop() {
        stopped = true
        activeSocket?.cancel()
    }

    private suspend fun connectOnce(roomId: String, onItem: (DanmakuItem) -> Unit): Int {
        val presenterUid = withContext(Dispatchers.IO) { presenterUid(roomId) }
        AppLog.i(TAG, "弹幕连接 ${HuyaProtocol.WS_URL}（房间 $roomId，主播 uid $presenterUid）")

        val request = Request.Builder()
            .url(HuyaProtocol.WS_URL)
            .header("User-Agent", Http.MOBILE_UA)
            .header("Origin", HUYA_WEB_BASE.trimEnd('/'))
            .header("Referer", HUYA_WEB_BASE)
            .build()

        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { cont ->
                val bridge = SocketBridge(cont, presenterUid, onItem)
                val socket = client.newWebSocket(request, bridge)
                activeSocket = socket
                cont.invokeOnCancellation { socket.cancel() }
            }
        }
    }

    private inner class SocketBridge(
        private val cont: CancellableContinuation<Int>,
        private val presenterUid: String,
        private val onItem: (DanmakuItem) -> Unit,
    ) : WebSocketListener() {

        private var delivered = 0
        private val finished = AtomicBoolean(false)

        @Volatile
        private var socket: WebSocket? = null

        private val heartbeatScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

            val registered = runCatching {
                webSocket.send(HuyaProtocol.registerPacket(presenterUid).toByteString())
            }.getOrDefault(false)

            if (!registered) {
                finish(Result.failure(IOException("注册包发不出去，这条连接已经结束了")))
                return
            }
            AppLog.i(TAG, "弹幕已连接，注册包已发出（不等应答）")

            heartbeatScope.launch {
                while (isActive) {
                    delay(HuyaProtocol.HEARTBEAT_INTERVAL_MILLIS)
                    val sent = runCatching {
                        webSocket.send(HuyaProtocol.heartbeatPacket().toByteString())
                    }.getOrDefault(false)

                    if (!sent) {
                        AppLog.i(TAG, "心跳发不出去，这条连接已经结束了")
                        return@launch
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val frame = HuyaProtocol.parseFrame(bytes.toByteArray()) ?: return

            when (frame.cmd) {
                HuyaProtocol.CMD_REGISTER_ACK ->
                    AppLog.i(TAG, "收到注册应答 cmd=17")

                HuyaProtocol.CMD_HEARTBEAT_ACK -> Unit

                else -> {
                    if (frame.pushes.isEmpty()) return
                    val atMillis = positionMillis()
                    for (item in HuyaProtocol.toItems(frame, atMillis)) {
                        delivered++
                        onItem(item)
                    }
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            finish(Result.failure(IOException("WebSocket 失败：${t.message}", t)))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finish(Result.success(delivered))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            finish(Result.success(delivered))
        }
    }

    private fun presenterUid(roomId: String): String {
        if (roomId.isEmpty() || !roomId.all(Char::isDigit)) {
            throw DanmakuUnavailableException("虎牙房间号必须是纯数字，实际是「$roomId」")
        }

        val request = Request.Builder()
            .url(HUYA_PROFILE_ROOM_URL + roomId)
            .header("User-Agent", Http.MOBILE_UA)
            .header("Referer", HUYA_WEB_BASE)
            .header("Accept", "application/json, text/plain, */*")
            .build()

        val text = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} @ profileRoom")
            response.body?.string().orEmpty()
        }

        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("profileRoom 响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }

        if (json.optInt("status", 0) == HUYA_STATUS_NO_SUCH_ROOM) {
            throw DanmakuUnavailableException("房间 $roomId 不存在（status=422）")
        }

        return parsePresenterUid(json)?.toString()
            ?: throw IOException("profileRoom 没有返回主播 uid")
    }

    private companion object {
        const val TAG = "HuyaDanmaku"
    }
}
