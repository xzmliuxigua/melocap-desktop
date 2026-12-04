package com.liverec.desktop.danmaku.bilibili

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** 仅允许 B站图床；不把报文中的任意 URL 变成播放器的下载目标。 */
fun normalizeBilibiliGiftIconUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val candidate = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    val uri = try {
        URI(candidate).parseServerAuthority()
    } catch (_: URISyntaxException) {
        return null
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    if (scheme != "https" && scheme != "http") return null
    if (uri.isOpaque || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (listOf("hdslb.com", "biliimg.com", "bilivideo.com").none { host == it || host.endsWith(".$it") }) {
        return null
    }
    val standardPort = if (scheme == "http") 80 else 443
    if (uri.port != -1 && uri.port != standardPort) return null
    if (uri.rawAuthority?.endsWith(":") == true) return null

    // 去掉原协议的标准端口再升级为 https；保留原始转义，避免把 %xx 二次编码。
    val suffix = uri.rawPath.orEmpty() +
        (uri.rawQuery?.let { "?$it" } ?: "") +
        (uri.rawFragment?.let { "#$it" } ?: "")
    return URI("https://$host$suffix").toASCIIString()
}

/** 兼容全局 list、房间金/银礼物列表及列表分组，不依赖网络或缓存。 */
fun parseGiftConfigJson(json: JSONObject): Map<Int, String> {
    if (json.optInt("code", 0) != 0) return emptyMap()
    val data = json.optJSONObject("data") ?: return emptyMap()
    val icons = LinkedHashMap<Int, String>()

    fun collect(node: Any?, depth: Int) {
        if (depth > 8) return
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i), depth + 1)
            is JSONObject -> {
                val id = node.optInt("id", 0).takeIf { it > 0 }
                    ?: node.optInt("gift_id", 0).takeIf { it > 0 }
                    ?: node.optInt("giftId", 0).takeIf { it > 0 }
                if (id != null) {
                    val icon = normalizeBilibiliGiftIconUrl(node.optString("img_basic", ""))
                        ?: normalizeBilibiliGiftIconUrl(node.optString("webp", ""))
                    if (icon != null) icons[id] = icon
                }
                for (key in listOf("list", "gift_list", "gold_list", "silver_list", "room_gift_list")) {
                    collect(node.opt(key), depth + 1)
                }
            }
        }
    }
    collect(data, 0)
    return icons
}

/** 进程内共享的图标表，预热由连接作用域启动，查询路径不联网、不挂起。 */
object BilibiliGiftCatalog {
    private val cache = BilibiliGiftCatalogCache()

    suspend fun warmUp(
        realRoomId: Long,
        fetcher: suspend (String) -> JSONObject = ::fetchGiftConfig,
    ) = cache.warmUp(realRoomId, fetcher)

    fun resolve(realRoomId: Long, giftId: Int): String? = cache.resolve(realRoomId, giftId)

    private suspend fun fetchGiftConfig(url: String): JSONObject = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", "https://live.bilibili.com/")
            .header("Accept", "application/json")
            .build()
        val call = Http.emoteClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!it.isSuccessful) throw IOException("礼物图标表 HTTP ${it.code}")
                        Result.success(JSONObject(it.body?.string().orEmpty()))
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                }
                cont.resumeWith(result)
            }
        })
    }
}

/** 实际共享缓存的实现；时钟、容量、请求器可注入，方便离线测试 TTL 与并发行为。 */
internal class BilibiliGiftCatalogCache(
    private val ttlMillis: Long = 30 * 60_000L,
    private val maxRooms: Int = 64,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Entry(val icons: Map<Int, String>, val loadedAtMillis: Long)

    private val lock = Any()
    private var global: Entry? = null
    private val rooms = LinkedHashMap<Long, Entry>()
    private val inFlight = HashSet<Long>()

    init {
        require(ttlMillis > 0L)
        require(maxRooms > 0)
    }

    suspend fun warmUp(realRoomId: Long, fetcher: suspend (String) -> JSONObject) {
        load(0L, fetcher)
        if (realRoomId > 0L) load(realRoomId, fetcher)
    }

    fun resolve(realRoomId: Long, giftId: Int): String? = synchronized(lock) {
        // TTL 决定下次预热是否刷新；静态图标过期后仍可先用旧快照，刷新失败不清空可用图标。
        rooms[realRoomId]?.icons?.get(giftId) ?: global?.icons?.get(giftId)
    }

    private suspend fun load(roomId: Long, fetcher: suspend (String) -> JSONObject) {
        val shouldFetch = synchronized(lock) {
            val entry = if (roomId == 0L) global else rooms[roomId]
            val elapsed = entry?.let { clockMillis() - it.loadedAtMillis }
            val fresh = elapsed != null && elapsed >= 0L && elapsed < ttlMillis
            !fresh && inFlight.add(roomId)
        }
        if (!shouldFetch) return
        try {
            val json = fetcher(CONFIG_URL + roomId)
            if (json.optInt("code", 0) != 0) {
                throw IOException("礼物图标表返回 code=${json.optInt("code", -1)}")
            }
            if (json.optJSONObject("data") == null) throw IOException("礼物图标表缺少有效 data")
            val entry = Entry(parseGiftConfigJson(json), clockMillis())
            synchronized(lock) {
                if (roomId == 0L) {
                    global = entry
                } else {
                    rooms.remove(roomId)
                    if (rooms.size >= maxRooms) {
                        val iterator = rooms.entries.iterator()
                        iterator.next()
                        iterator.remove()
                    }
                    rooms[roomId] = entry
                }
            }
        } catch (e: CancellationException) {
            // 连接结束正常取消自己的请求，不影响心跳或下一条连接的预热。
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "礼物图标表获取失败（房间 $roomId），继续记录无图标礼物：${e.message}", e)
        } finally {
            synchronized(lock) { inFlight.remove(roomId) }
        }
    }

    private companion object {
        const val TAG = "BilibiliGiftCatalog"
        const val CONFIG_URL = "https://api.live.bilibili.com/xlive/web-room/v1/giftPanel/giftConfig?platform=pc&room_id="
    }
}
