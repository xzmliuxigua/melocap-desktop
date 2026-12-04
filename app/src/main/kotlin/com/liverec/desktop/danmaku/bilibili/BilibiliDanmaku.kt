package com.liverec.desktop.danmaku.bilibili

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuUnavailableException
import com.liverec.desktop.danmaku.buildDanmakuSocketClient
import com.liverec.desktop.danmaku.runDanmakuReconnectLoop
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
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
 * B站弹幕客户端：只负责连接、心跳、重连和取 token。
 */
class BilibiliDanmaku(
    private val positionMillis: () -> Long,
) : DanmakuClient {

    override val id: PlatformId = PlatformId.BILIBILI

    private val client: OkHttpClient = buildDanmakuSocketClient(HEARTBEAT_MILLIS)

    @Volatile
    private var stopped = false

    @Volatile
    private var activeSocket: WebSocket? = null

    @Volatile
    private var activeCall: Call? = null

    private var hostCursor = 0

    override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
        runDanmakuReconnectLoop(
            tag = TAG,
            isStopped = { stopped },
        ) { connectOnce(roomId, onItem) }
    }

    fun stop() {
        stopped = true
        activeCall?.cancel()
        activeSocket?.cancel()
    }

    private suspend fun connectOnce(roomId: String, onItem: (DanmakuItem) -> Unit): Int {
        val (realRoomId, identity, info) = withContext(Dispatchers.IO) {
            val real = roomInit(roomId)
            val b3 = runCatching { buvid3() }.getOrNull()
            val sessdata = Credentials.cookieFor(PlatformId.BILIBILI)
            val nav = nav(b3, sessdata)
            val id = danmakuIdentity(nav.uid, b3, sessdata)

            if (id.anonymous && !sessdata.isNullOrBlank()) {
                AppLog.w(TAG, "B站 凭据没能认出登录身份，本次弹幕按匿名连接（用户名会是 *）")
            }

            Triple(real, id, danmuInfo(real, id, nav))
        }
        if (info.hosts.isEmpty()) {
            throw IOException("getDanmuInfo 没有返回任何服务器地址")
        }
        val host = info.hosts[Math.floorMod(hostCursor++, info.hosts.size)]

        AppLog.i(
            TAG,
            "弹幕连接 ${host.host}:${host.wssPort}（房间 $realRoomId，" +
                "身份 ${if (identity.anonymous) "匿名" else "已登录 uid=${identity.uid}"}）",
        )

        val request = Request.Builder()
            .url("wss://${host.host}:${host.wssPort}/sub")
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Origin", "https://live.bilibili.com")
            .header("Referer", "https://live.bilibili.com/")
            .apply { identity.cookie?.let { header("Cookie", it) } }
            .build()

        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { cont ->
                val bridge = SocketBridge(cont, realRoomId, identity.uid, info.token, onItem)
                val socket = try {
                    client.newWebSocket(request, bridge)
                } catch (e: Exception) {
                    bridge.cancelBackgroundWork()
                    throw e
                }
                activeSocket = socket
                cont.invokeOnCancellation {
                    bridge.cancelBackgroundWork()
                    socket.cancel()
                }
            }
        }
    }

    private inner class SocketBridge(
        private val cont: CancellableContinuation<Int>,
        private val realRoomId: Long,
        private val uid: Long,
        private val token: String,
        private val onItem: (DanmakuItem) -> Unit,
    ) : WebSocketListener() {

        private var delivered = 0
        private val finished = AtomicBoolean(false)
        private val splitter = FrameSplitter()
        private val giftTracker = BilibiliGiftTracker()
        private val warnedUnsupported = mutableSetOf<String>()

        private fun warnUnsupported(cmd: String) {
            if (!warnedUnsupported.add(cmd)) return
            AppLog.w(TAG, "弹幕 $cmd 的 data.pb 是 base64 protobuf，当前构建不支持，这类消息不会入库")
        }

        @Volatile
        private var socket: WebSocket? = null

        private val heartbeatScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        init {
            // connectOnce 已解析出真实房间号；目录预热不阻塞建连、认证或心跳。
            heartbeatScope.launch { BilibiliGiftCatalog.warmUp(realRoomId) }
        }

        fun cancelBackgroundWork() {
            heartbeatScope.cancel()
        }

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
            webSocket.send(
                DanmakuProtocol
                    .packet(DanmakuProtocol.OP_AUTH, authBody(), DanmakuProtocol.PROTOVER_RAW)
                    .toByteString(),
            )
            AppLog.i(TAG, "弹幕已连接，认证包已发出")

            heartbeatScope.launch {
                while (isActive) {
                    delay(HEARTBEAT_MILLIS)
                    val sent = runCatching {
                        webSocket.send(
                            DanmakuProtocol
                                .packet(
                                    DanmakuProtocol.OP_HEARTBEAT,
                                    ByteArray(0),
                                    DanmakuProtocol.PROTOVER_RAW,
                                )
                                .toByteString(),
                        )
                    }.getOrDefault(false)

                    if (!sent) {
                        AppLog.i(TAG, "心跳发不出去，这条连接已经结束了")
                        return@launch
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val result = try {
                splitter.feed(bytes.toByteArray())
            } catch (e: Exception) {
                AppLog.w(TAG, "弹幕拆包失败：${e.message}", e)
                return
            }
            if (result.corrupt) {
                AppLog.w(TAG, "弹幕包头不自洽，已丢弃缓冲重新对齐（正常流不会出现）")
            }
            for (packet in result.packets) handle(packet)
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

        private fun handle(packet: Packet) {
            when (packet.protover) {
                DanmakuProtocol.PROTOVER_NONE,
                DanmakuProtocol.PROTOVER_RAW,
                -> route(packet.op, packet.body)

                DanmakuProtocol.PROTOVER_ZLIB -> {
                    val inner = try {
                        DanmakuProtocol.expand(packet.protover, packet.body).orEmpty()
                    } catch (e: Exception) {
                        AppLog.w(TAG, "弹幕 zlib 解压失败：${e.message}", e)
                        emptyList()
                    }
                    for (p in inner) route(p.op, p.body)
                }

                DanmakuProtocol.PROTOVER_BROTLI -> {
                    AppLog.e(TAG, "服务端下发了 brotli（protover=3），当前构建不支持；弹幕会缺失")
                }

                else -> AppLog.w(TAG, "未知 protover=${packet.protover}，忽略")
            }
        }

        private fun route(op: Int, body: ByteArray) {
            when (op) {
                DanmakuProtocol.OP_AUTH_REPLY -> {
                    val code = runCatching {
                        JSONObject(String(body, Charsets.UTF_8)).optInt("code", -1)
                    }.getOrDefault(-1)
                    if (code != 0) {
                        finish(Result.failure(IOException("弹幕认证被拒 code=$code（将刷新 token 重试）")))
                    }
                }

                DanmakuProtocol.OP_HEARTBEAT_REPLY -> Unit

                DanmakuProtocol.OP_MESSAGE -> {
                    when (
                        val parsed = DanmakuParser.parse(
                            json = String(body, Charsets.UTF_8),
                            atMillis = positionMillis(),
                            giftIconResolver = { BilibiliGiftCatalog.resolve(realRoomId, it) },
                            giftTracker = giftTracker,
                        )
                    ) {
                        is Parsed.Item -> {
                            delivered++
                            onItem(parsed.value)
                        }

                        is Parsed.Unsupported -> warnUnsupported(parsed.cmd)

                        Parsed.Ignored -> Unit
                    }
                }

                else -> Unit
            }
        }

        private fun authBody(): ByteArray = authBodyOf(realRoomId, token, uid)
    }

    private suspend fun roomInit(roomId: String): Long {
        val body = getJson("$ROOM_INIT_URL?id=$roomId")
        val code = body.optInt("code", -1)
        when (code) {
            0 -> Unit
            60004 -> throw DanmakuUnavailableException("room_init 房间不存在 code=60004")
            else -> throw IOException("room_init 失败 code=$code（将重试）")
        }
        val real = body.optJSONObject("data")?.optLong("room_id", 0L) ?: 0L
        if (real <= 0L) throw IOException("room_init 没给出真实房间号（将重试）")
        return real
    }

    private class Host(val host: String, val wssPort: Int)

    private class DanmuInfo(val token: String, val hosts: List<Host>)

    private suspend fun danmuInfo(realRoomId: Long, identity: DanmakuIdentity, nav: NavInfo): DanmuInfo {
        val query = Wbi.signedQuery(
            params = mapOf("id" to realRoomId.toString(), "type" to "0"),
            imgKey = nav.imgKey,
            subKey = nav.subKey,
            wts = System.currentTimeMillis() / 1000,
        )
        val body = get("$DANMU_INFO_URL?$query", identity.cookie)
        val code = body.optInt("code", -1)
        if (code != 0) {
            val hadBuvid3 = cachedBuvid3 != null
            if (code == -352 || code == -412) {
                cachedBuvid3 = null
            }
            throw IOException(
                "getDanmuInfo 失败 code=$code（-352=风控拦截；" +
                    "本机 buvid3 ${if (hadBuvid3) "已获取（已重置）" else "缺失"}）",
            )
        }
        val data = body.optJSONObject("data") ?: throw IOException("getDanmuInfo 没有 data")
        val token = data.optString("token", "")
        if (token.isEmpty()) throw IOException("getDanmuInfo 没给 token")

        val hosts = mutableListOf<Host>()
        val list = data.optJSONArray("host_list")
        if (list != null) {
            for (i in 0 until list.length()) {
                val h = list.optJSONObject(i) ?: continue
                val name = h.optString("host", "").takeIf { it.isNotEmpty() } ?: continue
                val port = h.optInt("wss_port", 0).takeIf { it > 0 } ?: continue
                hosts.add(Host(name, port))
            }
        }
        return DanmuInfo(token, hosts.distinctBy { it.host to it.wssPort })
    }

    private class NavInfo(val imgKey: String, val subKey: String, val uid: Long)

    private suspend fun nav(buvid3: String?, sessdata: String?): NavInfo {
        val body = get(NAV_URL, buildCookie(buvid3, sessdata))
        val wbi = body.optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw IOException("nav 没有返回 wbi_img")
        val imgKey = cutKey(wbi.optString("img_url", ""))
        val subKey = cutKey(wbi.optString("sub_url", ""))
        if (imgKey.length < 32 || subKey.length < 32) {
            throw IOException("Wbi 密钥长度异常：imgKey=${imgKey.length} subKey=${subKey.length}")
        }
        return NavInfo(imgKey, subKey, navUidOf(body))
    }

    private fun cutKey(url: String): String {
        val slash = url.lastIndexOf('/')
        val dot = url.lastIndexOf('.')
        if (slash < 0 || dot <= slash) return ""
        return url.substring(slash + 1, dot)
    }

    @Volatile
    private var cachedBuvid3: String? = null

    private suspend fun buvid3(): String {
        cachedBuvid3?.let { return it }
        val body = get(SPI_URL, cookie = null)
        val b3 = body.optJSONObject("data")?.optString("b_3", "") ?: ""
        if (b3.isEmpty()) throw IOException("finger/spi 没有返回 b_3")
        cachedBuvid3 = b3
        return b3
    }

    private suspend fun getJson(url: String): JSONObject = get(url, cookieHeader())

    private suspend fun get(url: String, cookie: String?): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", "https://live.bilibili.com/")
            .header("Accept", "application/json, text/plain, */*")
            .apply { cookie?.takeIf { it.isNotEmpty() }?.let { header("Cookie", it) } }
            .build()

        val call = client.newCall(request)
        activeCall = call
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} @ $url")
                val text = response.body?.string().orEmpty()
                return try {
                    JSONObject(text)
                } catch (e: Exception) {
                    throw IOException("响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
                }
            }
        } finally {
            cancelHandle?.dispose()
            if (activeCall === call) activeCall = null
        }
    }

    private suspend fun cookieHeader(): String? = buildCookie(
        runCatching { buvid3() }.getOrNull(),
        Credentials.cookieFor(PlatformId.BILIBILI),
    )

    internal companion object {
        const val TAG = "BilibiliDanmaku"
        const val HEARTBEAT_MILLIS = 30_000L
        const val ROOM_INIT_URL = "https://api.live.bilibili.com/room/v1/Room/room_init"
        const val DANMU_INFO_URL =
            "https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo"
        const val NAV_URL = "https://api.bilibili.com/x/web-interface/nav"
        const val SPI_URL = "https://api.bilibili.com/x/frontend/finger/spi"
    }
}
