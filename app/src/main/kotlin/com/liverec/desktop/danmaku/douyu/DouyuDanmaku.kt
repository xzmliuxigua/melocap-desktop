package com.liverec.desktop.danmaku.douyu

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuUnavailableException
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.douyu.DOUYU_UA
import com.liverec.desktop.platform.douyu.DOUYU_WEB_BASE
import com.liverec.desktop.platform.douyu.normalizeDouyuRoomId
import com.liverec.desktop.platform.douyu.parseRoomInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * 斗鱼弹幕客户端：只负责校验房间、连接、登录、加房、心跳、重连。
 */
class DouyuDanmaku(
    private val positionMillis: () -> Long,
) : DanmakuClient {

    override val id: PlatformId = PlatformId.DOUYU

    @Volatile
    private var stopped = false

    @Volatile
    private var activeSocket: Socket? = null

    override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
        val rid = normalizeDouyuRoomId(roomId) ?: run {
            AppLog.e(TAG, "弹幕无法连接，放弃：认不出斗鱼房间号「$roomId」")
            return
        }

        var consecutiveFailures = 0
        var attempt = 0

        while (!stopped && currentCoroutineContext().isActive) {
            var delivered = 0
            try {
                delivered = connectOnce(rid, onItem, attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DanmakuUnavailableException) {
                AppLog.e(TAG, "弹幕无法连接，放弃：${e.message}")
                return
            } catch (e: Exception) {
                if (stopped) AppLog.i(TAG, "弹幕连接已停止")
                else AppLog.w(TAG, "弹幕连接中断：${e.message}", e)
            }

            if (stopped || !currentCoroutineContext().isActive) break

            if (delivered > 0) {
                consecutiveFailures = 0
                attempt = 0
            } else {
                consecutiveFailures++
                attempt++
            }

            if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                AppLog.e(TAG, "连续 $consecutiveFailures 次弹幕连接失败，停止采集（录制继续）")
                return
            }

            val wait = backoffMillis(consecutiveFailures)
            AppLog.i(TAG, "${wait / 1000} 秒后重连弹幕（连续失败 $consecutiveFailures 次）")
            delay(wait)
        }
    }

    fun stop() {
        stopped = true
        runCatching { activeSocket?.close() }
    }

    private suspend fun connectOnce(
        roomId: String,
        onItem: (DanmakuItem) -> Unit,
        attempt: Int,
    ): Int = withContext(Dispatchers.IO) {
        verifyRoom(roomId)

        val host = DouyuProtocol.host(attempt)
        AppLog.i(TAG, "弹幕连接 $host:${DouyuProtocol.PORT}（房间 $roomId）")

        val socket = Socket()
        activeSocket = socket
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, DouyuProtocol.PORT), DouyuProtocol.CONNECT_TIMEOUT_MILLIS)
            Session(socket, roomId, onItem).readLoop()
        } finally {
            activeSocket = null
            runCatching { socket.close() }
        }
    }

    private fun verifyRoom(roomId: String) {
        val request = Request.Builder()
            .url("$DOUYU_WEB_BASE/betard/$roomId")
            .header("User-Agent", DOUYU_UA)
            .build()

        val text = Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} @ betard/$roomId")
            response.body?.string().orEmpty()
        }

        val info = parseRoomInfo(text)
            ?: throw DanmakuUnavailableException(
                "房间 $roomId 不存在（betard 没有返回房间信息，响应 ${text.length} 字节）",
            )

        if (!info.isLiving) AppLog.w(TAG, "房间 $roomId 当前没在播（show_status=${info.showStatus}），照样连")
    }

    private inner class Session(
        private val socket: Socket,
        private val roomId: String,
        private val onItem: (DanmakuItem) -> Unit,
    ) {

        private val out: OutputStream = socket.getOutputStream()
        private val input: InputStream = socket.getInputStream()
        private val reader = DouyuFrameReader()

        private var delivered = 0
        private var joined = false
        private var warnedSilent = false
        private var reportedDiscards = 0L

        suspend fun readLoop(): Int {
            socket.soTimeout = READ_TICK_MILLIS

            send(DouyuProtocol.loginPacket(roomId))
            AppLog.i(TAG, "已连接，登录包已发出")

            var nextJoinAt = System.currentTimeMillis() + JOIN_FALLBACK_MILLIS
            var nextHeartbeatAt = System.currentTimeMillis() + DouyuProtocol.HEARTBEAT_INTERVAL_MILLIS
            val startedAt = System.currentTimeMillis()
            val chunk = ByteArray(READ_BUFFER_BYTES)

            while (true) {
                if (stopped || !currentCoroutineContext().isActive) break

                val now = System.currentTimeMillis()

                if (!joined && now >= nextJoinAt) join("没等到 loginres，兜底")

                if (now >= nextHeartbeatAt) {
                    nextHeartbeatAt = now + DouyuProtocol.HEARTBEAT_INTERVAL_MILLIS

                    if (!warnedSilent && delivered == 0 && now - startedAt >= DouyuProtocol.SILENT_WARN_MILLIS) {
                        warnedSilent = true
                        AppLog.w(
                            TAG,
                            "连接 ${(now - startedAt) / 1000} 秒还没收到任何弹幕 —— 房间冷清，或者房间号不对",
                        )
                    }

                    send(DouyuProtocol.heartbeatPacket())
                }

                val n = try {
                    input.read(chunk)
                } catch (e: SocketTimeoutException) {
                    continue
                }

                if (n < 0) break

                handle(reader.feed(chunk.copyOf(n)))
            }

            reportDiscards()
            return delivered
        }

        private fun join(why: String) {
            if (joined) return
            joined = true
            send(DouyuProtocol.joinGroupPacket(roomId))
            AppLog.i(TAG, "加房包已发出（$why）")
        }

        private fun send(packet: ByteArray) {
            out.write(packet)
            out.flush()
        }

        private fun handle(payloads: List<ByteArray>) {
            if (payloads.isEmpty()) {
                reportDiscards()
                return
            }

            val atMillis = positionMillis()

            for (payload in payloads) {
                val map = Stt.decode(payload.decodeToString())

                when (map["type"]) {
                    DouyuProtocol.TYPE_LOGIN_RES -> join("收到 loginres")
                    DouyuProtocol.TYPE_MRKL, DouyuProtocol.TYPE_PING_REQ -> Unit
                    else -> {
                        val item = DouyuProtocol.toItem(map, atMillis) ?: continue
                        delivered++
                        onItem(item)
                    }
                }
            }

            reportDiscards()
        }

        private fun reportDiscards() {
            val total = reader.discardedPackets
            if (total > reportedDiscards) {
                AppLog.w(TAG, "弹幕流错位，累计丢弃 ${total - reportedDiscards} 次（共 $total 次）")
                reportedDiscards = total
            }
        }
    }

    private fun backoffMillis(failures: Int): Long {
        val exponent = (failures - 1).coerceIn(0, 5)
        return minOf(INITIAL_BACKOFF_MILLIS shl exponent, MAX_BACKOFF_MILLIS)
    }

    private companion object {
        const val TAG = "DouyuDanmaku"
        const val READ_TICK_MILLIS = 5_000
        const val READ_BUFFER_BYTES = 8 * 1024
        const val JOIN_FALLBACK_MILLIS = 2_000L
        const val MAX_CONSECUTIVE_FAILURES = 8
        const val INITIAL_BACKOFF_MILLIS = 2_000L
        const val MAX_BACKOFF_MILLIS = 60_000L
    }
}
