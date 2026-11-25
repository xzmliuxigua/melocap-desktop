package com.liverec.desktop.danmaku.douyin

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.core.LogSecrets
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuUnavailableException
import com.liverec.desktop.danmaku.buildDanmakuSocketClient
import com.liverec.desktop.danmaku.runDanmakuReconnectLoop
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.douyin.DouyinHandshakeVerdict
import com.liverec.desktop.platform.douyin.DouyinSession
import com.liverec.desktop.platform.douyin.classifyHandshake
import com.liverec.desktop.platform.douyin.douyinFetchTtwid
import com.liverec.desktop.platform.douyin.douyinRoomId19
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 抖音弹幕客户端：只负责取前置数据、连接、心跳、回 ACK、重连。
 */
class DouyinDanmaku(
    private val positionMillis: () -> Long,
) : DanmakuClient {

    override val id: PlatformId = PlatformId.DOUYIN

    private val socketClient: OkHttpClient =
        buildDanmakuSocketClient(DouyinProtocol.HEARTBEAT_INTERVAL_MILLIS)

    @Volatile
    private var stopped = false

    @Volatile
    private var activeSocket: WebSocket? = null

    private val maskedNickLogged = AtomicBoolean(false)

    override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
        runDanmakuReconnectLoop(
            tag = TAG,
            isStopped = { stopped },
        ) {
            val resolved = resolveRoomId19(roomId)
            connectOnce(resolved, onItem)
        }
    }

    fun stop() {
        stopped = true
        activeSocket?.cancel()
    }

    private suspend fun resolveRoomId19(roomId: String): String =
        douyinRoomId19(Http.client, roomId)
            ?: throw DanmakuUnavailableException(
                "认不出的抖音房间号「$roomId」：既不是 web: 也不是 room: 前缀，无法判断该打哪个端点",
            )

    private suspend fun ttwidOrThrow(): String {
        DouyinSession.ttwid(System.currentTimeMillis())?.let { return it }

        val fetched = douyinFetchTtwid(Http.client)
        if (fetched == null) {
            AppLog.w(
                TAG,
                "拿不到抖音的匿名 cookie（live.douyin.com 的响应里没有它）—— " +
                    "可能被风控，也可能响应形态变了。缺了它握手会被拒 417，本场将没有弹幕",
            )
            throw IOException("拿不到抖音的匿名 cookie，握手必然被拒（417）")
        }
        return fetched
    }

    private suspend fun connectOnce(roomId19: String, onItem: (DanmakuItem) -> Unit): Int {
        val userCookie = com.liverec.desktop.data.Credentials
            .cookieFor(com.liverec.desktop.platform.PlatformId.DOUYIN)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val cookieHeader = when {
            userCookie == null -> "ttwid=${ttwidOrThrow()}"
            userCookie.contains("ttwid=", ignoreCase = true) -> userCookie
            else -> "$userCookie; ttwid=${ttwidOrThrow()}"
        }
        val uid = DouyinSession.userUniqueId()
        val signature = signDanmaku(roomId19, uid)
        val url = DouyinProtocol.danmakuWsUrl(roomId19, uid, signature)

        AppLog.i(TAG, "弹幕连接（房间 $roomId19，uid $uid）")

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Origin", DOUYIN_ORIGIN)
            .header("Referer", "$DOUYIN_ORIGIN/")
            .header("Cookie", cookieHeader)
            .build()

        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { cont ->
                val bridge = SocketBridge(cont, onItem)
                val socket = socketClient.newWebSocket(request, bridge)
                activeSocket = socket
                cont.invokeOnCancellation { socket.cancel() }
            }
        }
    }

    private inner class SocketBridge(
        private val cont: CancellableContinuation<Int>,
        private val onItem: (DanmakuItem) -> Unit,
    ) : WebSocketListener() {

        private var delivered = 0
        private val finished = AtomicBoolean(false)
        private val heartbeatMismatchLogged = AtomicBoolean(false)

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
            AppLog.i(TAG, "弹幕已连接，开始起心跳")

            heartbeatScope.launch {
                while (isActive) {
                    delay(DouyinProtocol.HEARTBEAT_INTERVAL_MILLIS)
                    val sent = runCatching {
                        webSocket.send(DouyinProtocol.HEARTBEAT_PAYLOAD.toByteString())
                    }.getOrDefault(false)

                    if (!sent) {
                        AppLog.i(TAG, "心跳发不出去，这条连接已经结束了")
                        return@launch
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val frame = DouyinProtocol.parseFrame(bytes.toByteArray()) ?: return

            warnIfHeartbeatMismatch(frame.heartbeatDurationSeconds)

            if (frame.needAck) {
                frame.internalExt?.let { ext ->
                    runCatching { webSocket.send(DouyinProtocol.ackFrame(ext, frame.logId).toByteString()) }
                }
            }

            if (frame.messages.isEmpty()) return

            val atMillis = positionMillis()
            for (item in DouyinProtocol.toItems(frame, atMillis)) {
                delivered++
                logMaskedNickOnce(item)
                onItem(item)
            }
        }

        private fun warnIfHeartbeatMismatch(seconds: Long?) {
            if (seconds == null || seconds <= 0) return
            if (seconds * 1000 == DouyinProtocol.HEARTBEAT_INTERVAL_MILLIS) return
            if (!heartbeatMismatchLogged.compareAndSet(false, true)) return
            AppLog.w(
                TAG,
                "服务端自报心跳 ${seconds}秒，客户端按 " +
                    "${DouyinProtocol.HEARTBEAT_INTERVAL_MILLIS / 1000}秒 发 —— " +
                    "读超时是按后者算的，可能对不上",
            )
        }

        private fun logMaskedNickOnce(item: DanmakuItem) {
            if (item.uid != MASKED_UID) return
            if (!maskedNickLogged.compareAndSet(false, true)) return
            AppLog.i(
                TAG,
                "这个房间的昵称被平台打码了（uid 恒为 $MASKED_UID）：抖音在匿名态下的行为，" +
                    "客户端无法还原。弹幕正文不受影响",
            )
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.header(HANDSHAKE_STATUS_HEADER)
            val msg = response?.header(HANDSHAKE_MSG_HEADER)
            val verdict = classifyHandshake(handshakeStatus = status, handshakeMsg = msg)

            if (verdict == DouyinHandshakeVerdict.UNKNOWN && (status != null || msg != null)) {
                AppLog.w(
                    TAG,
                    "握手被拒但认不出来：状态「${safeForLog(status.orEmpty())}」" +
                        "消息「${safeForLog(msg.orEmpty())}」",
                )
            }

            when (verdict) {
                DouyinHandshakeVerdict.SIGNATURE_REJECTED -> {
                    AppLog.e(TAG, "握手被拒：签名不被接受（$HANDSHAKE_STATUS_HEADER 415 DEVICE_BLOCKED）")
                    finish(
                        Result.failure(
                            DanmakuUnavailableException(
                                "抖音弹幕握手被拒：签名不被接受（415 DEVICE_BLOCKED）。" +
                                    "这通常意味着 X-Bogus 签名方案已变更",
                            ),
                        ),
                    )
                }

                DouyinHandshakeVerdict.TTWID_REJECTED -> {
                    DouyinSession.invalidate()
                    finish(
                        Result.failure(
                            IOException(
                                "抖音握手被拒：匿名 cookie 不被接受（$HANDSHAKE_STATUS_HEADER 417），" +
                                    "已作废，下次重连会重取",
                            ),
                        ),
                    )
                }

                else -> finish(
                    Result.failure(IOException("WebSocket 失败：${safeForLog(t.message.orEmpty())}", t)),
                )
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finish(Result.success(delivered))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            finish(Result.success(delivered))
        }
    }

    private companion object {
        const val TAG = "DouyinDanmaku"
        const val DOUYIN_ORIGIN = "https://live.douyin.com"
        const val HANDSHAKE_STATUS_HEADER = "Handshake-Status"
        const val HANDSHAKE_MSG_HEADER = "Handshake-Msg"
        const val MASKED_UID = 111111L
    }
}

internal fun safeForLog(text: String, maxLength: Int = 200): String {
    if (LogSecrets.findMarkers(text).isNotEmpty()) return "（内容看着像凭据，已略去）"
    return if (text.length <= maxLength) text else text.take(maxLength) + "…"
}
