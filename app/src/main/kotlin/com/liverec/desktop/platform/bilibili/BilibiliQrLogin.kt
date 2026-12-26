package com.liverec.desktop.platform.bilibili

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QrLoginClient
import com.liverec.desktop.platform.QrPayload
import com.liverec.desktop.platform.QrPollState as PlatformQrPollState
import com.liverec.desktop.platform.executeCancellable
import com.liverec.desktop.platform.formatCookieHeader
import com.liverec.desktop.platform.parseSetCookiePairs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/**
 * B站 扫码登录客户端。
 */
class BilibiliQrLogin internal constructor(
    private val client: OkHttpClient,
    private val generateUrl: String,
    private val pollUrl: String,
) {
    constructor(client: OkHttpClient = Http.client) : this(client, GENERATE_URL, POLL_URL)

    suspend fun generate(): QrTicket = withContext(Dispatchers.IO) {
        val body = execute(generateUrl).use(::jsonOf)
        parseQrGenerate(body)
            ?: throw IOException("B站 没有返回二维码内容（code=${body.optInt("code", -1)}）")
    }

    suspend fun poll(key: String): QrPollOutcome = withContext(Dispatchers.IO) {
        val url = pollUrl.toHttpUrl().newBuilder()
            .addQueryParameter("qrcode_key", key)
            .build()
        execute(url.toString()).use { response ->
            val setCookies = response.headers("Set-Cookie")
            val state = parseQrPoll(jsonOf(response))
            val cookie = if (state is PlatformQrPollState.Confirmed) bilibiliCookieFromSetCookie(setCookies) else null
            if (state is PlatformQrPollState.Confirmed) {
                if (cookie == null) {
                    AppLog.w(
                        TAG,
                        "扫码确认了，但响应头里没有 SESSDATA" +
                            "（收到 ${setCookies.size} 条 Set-Cookie：${cookieNamesOf(setCookies)}）",
                    )
                } else {
                    AppLog.i(TAG, "扫码登录成功")
                }
            }
            QrPollOutcome(state, cookie)
        }
    }

    private suspend fun execute(url: String): Response {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", "https://www.bilibili.com/")
            .header("Accept", "application/json, text/plain, */*")
            .build()

        val response = client.executeCancellable(request)
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw HttpStatusException(code, url)
        }
        return response
    }

    private fun jsonOf(response: Response): JSONObject {
        val text = response.body?.string() ?: ""
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }
    }

    private companion object {
        const val TAG = "BilibiliQrLogin"
        const val GENERATE_URL = "https://passport.bilibili.com/x/passport-login/web/qrcode/generate"
        const val POLL_URL = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll"
    }
}

/**
 * 将既有 [BilibiliQrLogin] 适配为统一多平台 [QrLoginClient] 契约。
 */
class BilibiliQrLoginClient(
    private val delegate: BilibiliQrLogin = BilibiliQrLogin(),
) : QrLoginClient {

    constructor(client: OkHttpClient) : this(BilibiliQrLogin(client))

    override val platform: PlatformId = PlatformId.BILIBILI
    override val pollIntervalMillis: Long = POLL_INTERVAL_MILLIS

    override suspend fun generate(): com.liverec.desktop.platform.QrTicket {
        val legacy = delegate.generate()
        return com.liverec.desktop.platform.QrTicket(
            sessionKey = legacy.key,
            payload = QrPayload.Text(legacy.url),
        )
    }

    override suspend fun poll(ticket: com.liverec.desktop.platform.QrTicket): QrPollOutcome =
        delegate.poll(ticket.sessionKey)
}

fun BilibiliQrLogin.asQrLoginClient(): QrLoginClient = BilibiliQrLoginClient(this)

fun cookieNamesOf(headers: List<String>): String =
    headers.mapNotNull { header ->
        header.substringBefore(';').substringBefore('=', "").trim().takeIf { it.isNotEmpty() }
    }.joinToString(",").ifEmpty { "（一条都没有）" }

const val POLL_INTERVAL_MILLIS = 2_000L

data class QrTicket(val key: String, val url: String)

typealias QrPollState = com.liverec.desktop.platform.QrPollState
typealias QrPollOutcome = com.liverec.desktop.platform.QrPollOutcome

fun parseQrGenerate(body: JSONObject): QrTicket? {
    if (body.optInt("code", -1) != 0) return null
    val data = body.optJSONObject("data") ?: return null
    val key = data.optString("qrcode_key").trim()
    val url = data.optString("url").trim()
    if (key.isEmpty() || url.isEmpty()) return null
    if (!url.contains(key)) return null
    return QrTicket(key, url)
}

fun parseQrPoll(body: JSONObject): QrPollState {
    val outer = body.optInt("code", -1)
    if (outer != 0) {
        return PlatformQrPollState.Failed(outer, body.optString("message").ifBlank { "接口返回 code=$outer" })
    }
    val data = body.optJSONObject("data")
        ?: return PlatformQrPollState.Failed(outer, "响应里没有 data")
    return when (val code = data.optInt("code", -1)) {
        0 -> PlatformQrPollState.Confirmed
        86_101 -> PlatformQrPollState.Waiting
        86_090 -> PlatformQrPollState.Scanned
        86_038 -> PlatformQrPollState.Expired
        else -> PlatformQrPollState.Failed(code, data.optString("message").ifBlank { "未知状态码 $code" })
    }
}

fun sessdataFromSetCookie(headers: List<String>): String? {
    for (header in headers) {
        for (segment in header.split(';')) {
            val piece = segment.trim()
            if (!piece.substringBefore('=', "").equals("SESSDATA", ignoreCase = true)) continue
            val value = piece.substringAfter('=', "").trim().trim('"')
            if (value.isNotEmpty()) return "SESSDATA=$value"
        }
    }
    return null
}

private val BILIBILI_AUTH_COOKIE_KEYS = listOf(
    "SESSDATA",
    "bili_jct",
    "DedeUserID",
    "DedeUserID__ckMd5",
    "sid",
)

/**
 * 完整提取 B 站扫码登录下发的认证 Cookie（保留 `SESSDATA` 与创作中心投稿必需的 `bili_jct` / `DedeUserID`）。
 */
fun bilibiliCookieFromSetCookie(headers: List<String>): String? {
    val pairs = parseSetCookiePairs(headers)
    if (pairs.keys.none { it.equals("SESSDATA", ignoreCase = true) }) return null
    val filtered = LinkedHashMap<String, String>()
    for (preferred in BILIBILI_AUTH_COOKIE_KEYS) {
        val hit = pairs.entries.firstOrNull { it.key.equals(preferred, ignoreCase = true) }
        if (hit != null && hit.value.isNotEmpty()) {
            filtered[preferred] = hit.value
        }
    }
    return formatCookieHeader(filtered).takeIf { it.isNotEmpty() }
}
