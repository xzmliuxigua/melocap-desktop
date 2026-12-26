package com.liverec.desktop.danmaku.douyu

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuUnavailableException
import com.liverec.desktop.danmaku.runDanmakuReconnectLoop
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.douyu.DOUYU_MOBILE_BASE
import com.liverec.desktop.platform.douyu.DOUYU_MOBILE_REFERER
import com.liverec.desktop.platform.douyu.DOUYU_MOBILE_UA
import com.liverec.desktop.platform.douyu.DOUYU_REFERER
import com.liverec.desktop.platform.douyu.DOUYU_UA
import com.liverec.desktop.platform.douyu.DOUYU_WEB_BASE
import com.liverec.desktop.platform.douyu.DouyuPlatform
import com.liverec.desktop.platform.douyu.DouyuRoomAliasCache
import com.liverec.desktop.platform.douyu.normalizeDouyuRoomId
import com.liverec.desktop.platform.douyu.parseDouyuRealRoomIdFromHtml
import com.liverec.desktop.platform.douyu.parseRoomInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import org.json.JSONObject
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

    @Volatile
    private var activeCall: Call? = null

    override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
        val rid = DouyuRoomAliasCache.get(roomId)
            ?: normalizeDouyuRoomId(roomId)
            ?: try {
                DouyuPlatform().normalizeRoomId(roomId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            ?: run {
                AppLog.e(TAG, "弹幕无法连接，放弃：认不出斗鱼房间号「$roomId」")
                return
            }

        var attempt = 0
        runDanmakuReconnectLoop(
            tag = TAG,
            isStopped = { stopped },
        ) {
            val curAttempt = attempt++
            val effectiveRid = DouyuRoomAliasCache.get(roomId) ?: DouyuRoomAliasCache.get(rid) ?: rid
            val delivered = connectOnce(effectiveRid, onItem, curAttempt)
            if (delivered > 0) attempt = 0
            delivered
        }
    }

    fun stop() {
        stopped = true
        runCatching { activeCall?.cancel() }
        runCatching { activeSocket?.close() }
    }

    private suspend fun connectOnce(
        roomId: String,
        onItem: (DanmakuItem) -> Unit,
        attempt: Int,
    ): Int = withContext(Dispatchers.IO) {
        val verifiedRoomId = verifyRoom(roomId)

        val host = DouyuProtocol.host(attempt)
        AppLog.i(TAG, "弹幕连接 $host:${DouyuProtocol.PORT}（房间 $verifiedRoomId）")

        val socket = Socket()
        activeSocket = socket
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            runCatching { socket.close() }
        }
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, DouyuProtocol.PORT), DouyuProtocol.CONNECT_TIMEOUT_MILLIS)
            Session(socket, verifiedRoomId, onItem).readLoop()
        } finally {
            cancelHandle?.dispose()
            activeSocket = null
            runCatching { socket.close() }
        }
    }

    private suspend fun executeCancellableGet(
        url: String,
        userAgent: String = DOUYU_UA,
        referer: String = DOUYU_REFERER,
    ): Pair<Int, String> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", referer)
            .build()

        val call = Http.client.newCall(request)
        activeCall = call
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        return try {
            call.execute().use { response ->
                response.code to response.body?.string().orEmpty()
            }
        } finally {
            cancelHandle?.dispose()
            if (activeCall === call) activeCall = null
        }
    }

    private suspend fun healRoomIdCancellable(alias: String): String? {
        val clean = alias.trim()
        if (!clean.matches(Regex("""^[A-Za-z0-9_-]{1,64}$"""))) return null
        if (DouyuRoomAliasCache.isRecentlyUnresolvable(clean)) return null
        val mobile = try {
            executeCancellableGet(
                url = "$DOUYU_MOBILE_BASE/$clean",
                userAgent = DOUYU_MOBILE_UA,
                referer = DOUYU_MOBILE_REFERER,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (mobile != null && mobile.first in 200..299) {
            parseDouyuRealRoomIdFromHtml(mobile.second)?.let { return it }
        }
        val web = try {
            executeCancellableGet(
                url = "$DOUYU_WEB_BASE/$clean",
                userAgent = DOUYU_UA,
                referer = DOUYU_REFERER,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val resolved = if (web != null && web.first in 200..299) parseDouyuRealRoomIdFromHtml(web.second) else null
        if (resolved == null) DouyuRoomAliasCache.markUnresolvable(clean)
        return resolved
    }

    private suspend fun verifyRoom(roomId: String): String {
        var targetId = DouyuRoomAliasCache.get(roomId) ?: roomId
        var (statusCode, text) = executeCancellableGet("$DOUYU_WEB_BASE/betard/$targetId")
        var info = if (statusCode in 200..299) parseRoomInfo(text) else null

        if (info == null && (statusCode == 404 || statusCode in 200..299)) {
            val healed = healRoomIdCancellable(roomId)
            if (healed != null && healed != targetId) {
                DouyuRoomAliasCache.put(roomId, healed)
                AppLog.i(TAG, "斗鱼弹幕自愈：靓号 $roomId -> 真实房间号 $healed")
                targetId = healed
                val retried = executeCancellableGet("$DOUYU_WEB_BASE/betard/$targetId")
                statusCode = retried.first
                text = retried.second
                info = if (statusCode in 200..299) parseRoomInfo(text) else null
            }
        }

        if (statusCode !in 200..299) {
            if (statusCode == 404) {
                throw DanmakuUnavailableException("房间 $targetId 不存在（HTTP 404）")
            }
            throw IOException("HTTP $statusCode @ betard/$targetId")
        }

        if (info == null) {
            val trimmed = text.trimStart()
            if (!trimmed.startsWith("{")) {
                throw IOException("betard/$targetId 响应非 JSON，可能被拦截（响应 ${text.length} 字节）")
            }
            val errorCode = runCatching { JSONObject(trimmed).optInt("error", 0) }.getOrDefault(0)
            if (errorCode == 0) {
                throw IOException("betard/$targetId 缺少房间数据（响应 ${text.length} 字节）")
            }
            throw DanmakuUnavailableException(
                "房间 $targetId 不存在（betard error=$errorCode，响应 ${text.length} 字节）",
            )
        }

        if (!info.isLiving) AppLog.w(TAG, "房间 ${info.roomId} 当前没在播（show_status=${info.showStatus}），照样连")
        return info.roomId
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
            var lastRecvAt = startedAt
            val chunk = ByteArray(READ_BUFFER_BYTES)

            while (true) {
                if (stopped || !currentCoroutineContext().isActive) break

                val now = System.currentTimeMillis()

                if (now - lastRecvAt >= SILENT_STALL_TIMEOUT_MILLIS) {
                    throw IOException(
                        "连续 ${SILENT_STALL_TIMEOUT_MILLIS / 1000} 秒未收到服务端数据，断开重连",
                    )
                }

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
                lastRecvAt = System.currentTimeMillis()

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

    private companion object {
        const val TAG = "DouyuDanmaku"
        const val READ_TICK_MILLIS = 5_000
        const val READ_BUFFER_BYTES = 8 * 1024
        const val JOIN_FALLBACK_MILLIS = 2_000L
        const val SILENT_STALL_TIMEOUT_MILLIS = 120_000L
    }
}
