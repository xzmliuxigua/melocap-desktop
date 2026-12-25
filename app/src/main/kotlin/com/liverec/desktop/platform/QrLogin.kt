package com.liverec.desktop.platform

import com.liverec.desktop.data.sanitizeHttpCookieHeader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Collections
import kotlin.coroutines.resumeWithException

/**
 * 二维码内容载体：
 * - [Text]：由客户端本地调用 `QrCode.encode` 渲染矢量矩阵；
 * - [ImageBytes]：直接展示平台服务端下发的二维码图片字节（例如 PNG）。
 */
sealed interface QrPayload {
    data class Text(val content: String) : QrPayload

    data class ImageBytes(val bytes: ByteArray) : QrPayload {
        override fun equals(other: Any?): Boolean =
            this === other || (other is ImageBytes && bytes.contentEquals(other.bytes))

        override fun hashCode(): Int = bytes.contentHashCode()
    }
}

/**
 * 一次扫码登录会话的票据。
 *
 * [context] 用于跨轮询透传平台特定状态（例如斗鱼预取的 `dy_did`、快手的 `qrLoginSignature`、
 * 虎牙的 `web_qrlogin_confirm_id` 会话 Cookie 等）。
 */
data class QrTicket(
    val sessionKey: String,
    val payload: QrPayload,
    val context: Map<String, String> = emptyMap(),
)

/**
 * 扫码轮询状态机。
 */
sealed interface QrPollState {
    data object Waiting : QrPollState
    data object Scanned : QrPollState
    data object Expired : QrPollState
    data object Confirmed : QrPollState
    data class Failed(val code: Int, val message: String) : QrPollState
}

/**
 * 单次轮询结果：确认登录时附带标准 `k1=v1; k2=v2` 格式的 [cookie]。
 */
data class QrPollOutcome(
    val state: QrPollState,
    val cookie: String? = null,
)

/**
 * 多平台原生扫码登录统一契约。
 */
interface QrLoginClient {
    val platform: PlatformId
    val pollIntervalMillis: Long
    suspend fun generate(): QrTicket
    suspend fun poll(ticket: QrTicket): QrPollOutcome
}

/**
 * 支持协程取消即时中断在途 HTTP 请求的执行封装。
 *
 * 对快手这类 60 秒长轮询接口尤为关键：用户关闭扫码弹窗取消协程时，
 * 立即调用 `call.cancel()` 掐断底层连接，避免后台线程挂起几十秒。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun OkHttpClient.executeCancellable(request: Request): Response =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response) {
                        response.close()
                    }
                } else {
                    response.close()
                }
            }
        })
    }

/**
 * 从响应的 `Set-Cookie` 头列表提取 `name -> value` 映射（忽略过期删除指令和属性段）。
 */
internal fun parseSetCookiePairs(headers: List<String>): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for (header in headers) {
        val pair = header.substringBefore(';').trim()
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        val name = pair.substring(0, eq).trim()
        val value = pair.substring(eq + 1).trim().trim('"')
        if (name.isEmpty()) continue
        if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) continue
        result[name] = value
    }
    return result
}

/**
 * 从标准 `k1=v1; k2=v2` Cookie 串拆解键值对。
 */
internal fun parseCookieHeaderPairs(cookieHeader: String?): Map<String, String> {
    if (cookieHeader.isNullOrBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (segment in cookieHeader.split(';')) {
        val piece = segment.trim()
        val eq = piece.indexOf('=')
        if (eq <= 0) continue
        val name = piece.substring(0, eq).trim()
        val value = piece.substring(eq + 1).trim()
        if (name.isNotEmpty() && value.isNotEmpty()) {
            result[name] = value
        }
    }
    return result
}

/**
 * 按指定优先级顺序拼装标准 `k1=v1; k2=v2` Cookie 字符串。
 */
internal fun formatCookieHeader(
    cookies: Map<String, String>,
    preferredOrder: List<String> = emptyList(),
): String {
    if (cookies.isEmpty()) return ""
    val ordered = LinkedHashMap<String, String>()
    for (key in preferredOrder) {
        val value = cookies[key]?.trim()
        if (!value.isNullOrEmpty()) {
            ordered[key] = value
        }
    }
    for ((key, raw) in cookies) {
        val value = raw.trim()
        if (key.isNotBlank() && value.isNotEmpty() && !ordered.containsKey(key)) {
            ordered[key] = value
        }
    }
    return ordered.entries.mapNotNull { (k, v) ->
        val safeKey = sanitizeHttpCookieHeader(k) ?: return@mapNotNull null
        val safeVal = sanitizeHttpCookieHeader(v) ?: return@mapNotNull null
        "$safeKey=$safeVal"
    }.joinToString("; ")
}

/**
 * 用于登录跳转链路的内存级临时 CookieJar：
 * 收集每一次 302/200 跳转过程中服务端下发的 `Set-Cookie`，并在后续跳转自动回传。
 */
internal class CollectingCookieJar(
    initial: Map<String, String> = emptyMap(),
) : CookieJar {
    private val store: MutableMap<String, String> =
        Collections.synchronizedMap(LinkedHashMap<String, String>(initial))

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            val value = cookie.value.trim()
            if (cookie.name.isNotBlank() && value.isNotEmpty() && !value.equals("deleted", ignoreCase = true)) {
                store[cookie.name] = value
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val snapshot = synchronized(store) { store.toMap() }
        if (snapshot.isEmpty()) return emptyList()
        return snapshot.mapNotNull { (name, value) ->
            runCatching {
                Cookie.Builder()
                    .name(name)
                    .value(value)
                    .domain(url.host)
                    .path("/")
                    .build()
            }.getOrNull()
        }
    }

    fun putAll(pairs: Map<String, String>) {
        synchronized(store) {
            for ((k, v) in pairs) {
                if (k.isNotBlank() && v.isNotBlank()) {
                    store[k] = v
                }
            }
        }
    }

    fun snapshot(): Map<String, String> = synchronized(store) { LinkedHashMap(store) }
}
