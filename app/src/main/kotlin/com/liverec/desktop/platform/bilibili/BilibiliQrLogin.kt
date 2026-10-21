package com.liverec.desktop.platform.bilibili

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.HttpStatusException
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
class BilibiliQrLogin(
    private val client: OkHttpClient = Http.client,
) {

    suspend fun generate(): QrTicket = withContext(Dispatchers.IO) {
        val body = execute(GENERATE_URL).use(::jsonOf)
        parseQrGenerate(body)
            ?: throw IOException("B站 没有返回二维码内容（code=${body.optInt("code", -1)}）")
    }

    suspend fun poll(key: String): QrPollOutcome = withContext(Dispatchers.IO) {
        val url = POLL_URL.toHttpUrl().newBuilder()
            .addQueryParameter("qrcode_key", key)
            .build()
        execute(url.toString()).use { response ->
            val setCookies = response.headers("Set-Cookie")
            val state = parseQrPoll(jsonOf(response))
            val cookie = if (state is QrPollState.Confirmed) sessdataFromSetCookie(setCookies) else null
            if (state is QrPollState.Confirmed) {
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

    private fun execute(url: String): Response {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", "https://www.bilibili.com/")
            .header("Accept", "application/json, text/plain, */*")
            .build()

        val response = client.newCall(request).execute()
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

fun cookieNamesOf(headers: List<String>): String =
    headers.mapNotNull { header ->
        header.substringBefore(';').substringBefore('=', "").trim().takeIf { it.isNotEmpty() }
    }.joinToString(",").ifEmpty { "（一条都没有）" }

const val POLL_INTERVAL_MILLIS = 2_000L

data class QrTicket(val key: String, val url: String)

sealed interface QrPollState {
    data object Waiting : QrPollState
    data object Scanned : QrPollState
    data object Expired : QrPollState
    data object Confirmed : QrPollState
    data class Failed(val code: Int, val message: String) : QrPollState
}

data class QrPollOutcome(val state: QrPollState, val cookie: String?)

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
        return QrPollState.Failed(outer, body.optString("message").ifBlank { "接口返回 code=$outer" })
    }
    val data = body.optJSONObject("data")
        ?: return QrPollState.Failed(outer, "响应里没有 data")
    return when (val code = data.optInt("code", -1)) {
        0 -> QrPollState.Confirmed
        86_101 -> QrPollState.Waiting
        86_090 -> QrPollState.Scanned
        86_038 -> QrPollState.Expired
        else -> QrPollState.Failed(code, data.optString("message").ifBlank { "未知状态码 $code" })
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
