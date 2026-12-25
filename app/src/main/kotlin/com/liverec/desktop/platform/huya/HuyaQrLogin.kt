package com.liverec.desktop.platform.huya

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.CollectingCookieJar
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QrLoginClient
import com.liverec.desktop.platform.QrPayload
import com.liverec.desktop.platform.QrPollOutcome
import com.liverec.desktop.platform.QrPollState
import com.liverec.desktop.platform.QrTicket
import com.liverec.desktop.platform.executeCancellable
import com.liverec.desktop.platform.formatCookieHeader
import com.liverec.desktop.platform.parseSetCookiePairs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * 虎牙原生纯 HTTP 扫码登录客户端（对齐现役 `HyUDBWebSDK-w1.0.js` v2.2 协议）。
 *
 * 协议链路（2026 实测验证）：
 * 1. `POST https://udblgn.huya.com/qrLgn/getQrId`（JSON 封包 `uri="70001"`、`version="2.2"`、
 *    `appId="5002"`、`byPass="3"`、`lcid="2052"`、`data={}`）获取 `qrId`，同时保存响应下发的
 *    `web_qrlogin_confirm_id` 会话 Cookie 供后续轮询回传；
 * 2. `GET https://udblgn.huya.com/qrLgn/getQrImg?k=<qrId>&appId=5002` 获取二维码 PNG 字节，
 *    封装为 [QrPayload.ImageBytes]；
 * 3. 短轮询 `POST https://udblgn.huya.com/qrLgn/tryQrLogin`（`uri="70003"`，携带步骤 1 的
 *    会话 Cookie）：`stage==0` 待扫、`stage==1` 已扫、`stage==2` 确认，提取 `yyuid`/`udb_uid`/
 *    `udb_biztoken`/`udb_oar`/`udb_passdata`/`udb_n` 拼装标准 Cookie。
 */
class HuyaQrLogin internal constructor(
    private val client: OkHttpClient,
    private val getQrIdUrl: String,
    private val getQrImgUrl: String,
    private val tryQrLoginUrl: String,
) : QrLoginClient {

    constructor(client: OkHttpClient = Http.client) : this(
        client = client,
        getQrIdUrl = GET_QR_ID_URL,
        getQrImgUrl = GET_QR_IMG_URL,
        tryQrLoginUrl = TRY_QR_LOGIN_URL,
    )

    override val platform: PlatformId = PlatformId.HUYA
    override val pollIntervalMillis: Long = HUYA_POLL_INTERVAL_MILLIS

    override suspend fun generate(): QrTicket = withContext(Dispatchers.IO) {
        // ① 申请 qrId 并收集 web_qrlogin_confirm_id 会话 Cookie
        val payload = buildUdbEnvelope(
            uri = URI_GET_QR_ID,
            data = JSONObject(),
        )
        val qrIdReq = Request.Builder()
            .url(getQrIdUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", UDB_REFERER)
            .header("Origin", UDB_ORIGIN)
            .header("Accept", "application/json, text/plain, */*")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (qrId, sessionCookies) = client.executeCancellable(qrIdReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, getQrIdUrl)
            val cookies = parseSetCookiePairs(response.headers("Set-Cookie"))
            val body = parseJsonObject(response.body?.string().orEmpty())
            val id = parseHuyaQrIdResponse(body)
                ?: throw IOException(
                    "虎牙未返回有效 qrId（returnCode=${readIntFlex(body, "returnCode", -1)}，" +
                        "${body.optString("description").ifBlank { body.optString("message") }}）",
                )
            id to cookies
        }

        val sessionCookieHeader = formatCookieHeader(sessionCookies)

        // ② 获取二维码 PNG 字节
        val imgHttpUrl = getQrImgUrl.toHttpUrl().newBuilder()
            .addQueryParameter("k", qrId)
            .addQueryParameter("appId", APP_ID)
            .build()
        val imgReq = Request.Builder()
            .url(imgHttpUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", UDB_REFERER)
            .apply {
                if (sessionCookieHeader.isNotBlank()) header("Cookie", sessionCookieHeader)
            }
            .build()

        val pngBytes = client.executeCancellable(imgReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, imgHttpUrl.toString())
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (bytes.isEmpty() || !isValidImageBytes(bytes)) {
                throw IOException("虎牙返回的二维码图片无效（${bytes.size} 字节）")
            }
            bytes
        }

        val context = if (sessionCookieHeader.isNotBlank()) {
            mapOf(CTX_SESSION_COOKIES to sessionCookieHeader)
        } else {
            emptyMap()
        }

        QrTicket(
            sessionKey = qrId,
            payload = QrPayload.ImageBytes(pngBytes),
            context = context,
        )
    }

    override suspend fun poll(ticket: QrTicket): QrPollOutcome = withContext(Dispatchers.IO) {
        val sessionCookies = ticket.context[CTX_SESSION_COOKIES].orEmpty()
        val data = JSONObject()
            .put("qrId", ticket.sessionKey)
            .put("remember", "1")
            .put("behavior", "")
            .put("page", HUYA_PAGE_URL)
        val payload = buildUdbEnvelope(
            uri = URI_TRY_QR_LOGIN,
            data = data,
        )
        val pollReq = Request.Builder()
            .url(tryQrLoginUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", UDB_REFERER)
            .header("Origin", UDB_ORIGIN)
            .header("Accept", "application/json, text/plain, */*")
            .apply {
                if (sessionCookies.isNotBlank()) header("Cookie", sessionCookies)
            }
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (body, setCookieHeaders) = client.executeCancellable(pollReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, tryQrLoginUrl)
            parseJsonObject(response.body?.string().orEmpty()) to response.headers("Set-Cookie")
        }

        when (val parsed = parseHuyaPollResponse(body)) {
            is HuyaPollParsed.Waiting -> QrPollOutcome(QrPollState.Waiting)
            is HuyaPollParsed.Scanned -> QrPollOutcome(QrPollState.Scanned)
            is HuyaPollParsed.Expired -> QrPollOutcome(QrPollState.Expired)
            is HuyaPollParsed.Failed -> QrPollOutcome(QrPollState.Failed(parsed.code, parsed.message))
            is HuyaPollParsed.Confirmed -> {
                val collected = LinkedHashMap<String, String>()
                // 优先采用服务端 Set-Cookie（已按 HTTP 头规范编码），body 字段仅作缺失补位，避免裸中文覆盖
                collected.putAll(parsed.bodyCookies)
                collected.putAll(parseSetCookiePairs(setCookieHeaders))

                if (parsed.domainUrls.isNotEmpty() &&
                    collected["udb_biztoken"].isNullOrBlank() &&
                    collected["udb_passdata"].isNullOrBlank()
                ) {
                    collectDomainCookies(parsed.domainUrls, collected)
                }

                val cookie = buildHuyaCookieString(collected)
                if (cookie == null) {
                    AppLog.w(TAG, "虎牙扫码确认成功，但未解析到核心认证 Cookie")
                } else {
                    AppLog.i(TAG, "虎牙扫码登录成功")
                }
                QrPollOutcome(QrPollState.Confirmed, cookie)
            }
        }
    }

    private suspend fun collectDomainCookies(
        domainUrls: List<String>,
        collected: MutableMap<String, String>,
    ) {
        val jar = CollectingCookieJar(collected)
        val followClient = client.newBuilder()
            .cookieJar(jar)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        for (rawUrl in domainUrls) {
            val url = rawUrl.trim()
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                continue
            }
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", Http.DESKTOP_UA)
                    .header("Referer", UDB_REFERER)
                    .build()
                followClient.executeCancellable(req).use { response ->
                    jar.putAll(parseSetCookiePairs(response.headers("Set-Cookie")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 单个跨域同步 URL 失败不阻断其余域名回写
            }
        }
        collected.putAll(jar.snapshot())
    }

    private fun buildUdbEnvelope(uri: String, data: JSONObject): JSONObject =
        JSONObject()
            .put("uri", uri)
            .put("version", UDB_VERSION)
            .put("context", "WB---")
            .put("appId", APP_ID)
            .put("lcid", LCID)
            .put("byPass", BY_PASS)
            .put("sdid", "")
            .put("requestId", System.currentTimeMillis().toString())
            .put("data", data)

    private fun parseJsonObject(text: String): JSONObject =
        try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("虎牙扫码响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }

    internal companion object {
        const val TAG = "HuyaQrLogin"
        const val HUYA_POLL_INTERVAL_MILLIS = 2_000L
        const val UDB_VERSION = "2.2"
        const val APP_ID = "5002"
        const val BY_PASS = "3"
        const val LCID = "2052"
        const val URI_GET_QR_ID = "70001"
        const val URI_TRY_QR_LOGIN = "70003"
        const val CTX_SESSION_COOKIES = "session_cookies"

        const val UDB_ORIGIN = "https://udblgn.huya.com"
        const val UDB_REFERER = "https://udblgn.huya.com/"
        const val HUYA_PAGE_URL = "https://www.huya.com/"
        const val GET_QR_ID_URL = "https://udblgn.huya.com/qrLgn/getQrId"
        const val GET_QR_IMG_URL = "https://udblgn.huya.com/qrLgn/getQrImg"
        const val TRY_QR_LOGIN_URL = "https://udblgn.huya.com/qrLgn/tryQrLogin"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

private val HUYA_COOKIE_ORDER = listOf(
    "yyuid",
    "udb_uid",
    "udb_biztoken",
    "udb_oar",
    "udb_passdata",
    "udb_n",
)

private val HUYA_CORE_AUTH_KEYS = setOf(
    "yyuid",
    "udb_uid",
    "udb_biztoken",
    "udb_passdata",
    "udb_oar",
)

private val HUYA_EXPIRED_RETURN_CODES = setOf(10101, 10102)
private val HUYA_EXPIRED_STAGES = setOf(3, 5, 6)

internal sealed interface HuyaPollParsed {
    data object Waiting : HuyaPollParsed
    data object Scanned : HuyaPollParsed
    data object Expired : HuyaPollParsed
    data class Confirmed(
        val bodyCookies: Map<String, String>,
        val domainUrls: List<String>,
    ) : HuyaPollParsed

    data class Failed(val code: Int, val message: String) : HuyaPollParsed
}

internal fun readIntFlex(json: JSONObject, key: String, defaultValue: Int): Int {
    if (!json.has(key) || json.isNull(key)) return defaultValue
    val raw = json.opt(key)
    return when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull() ?: defaultValue
        else -> defaultValue
    }
}

internal fun parseHuyaQrIdResponse(body: JSONObject): String? {
    if (readIntFlex(body, "returnCode", -1) != 0) return null
    val fromData = body.optJSONObject("data")?.optString("qrId")?.trim().orEmpty()
    if (fromData.isNotEmpty()) return fromData
    return body.optString("qrId").trim().takeIf { it.isNotEmpty() }
}

internal fun parseHuyaPollResponse(body: JSONObject): HuyaPollParsed {
    val returnCode = readIntFlex(body, "returnCode", -1)
    val description = body.optString("description").trim()
        .ifBlank { body.optString("message").trim() }

    if (returnCode != 0) {
        if (returnCode in HUYA_EXPIRED_RETURN_CODES ||
            description.contains("过期") ||
            description.contains("失效")
        ) {
            return HuyaPollParsed.Expired
        }
        return HuyaPollParsed.Failed(
            code = returnCode,
            message = description.ifBlank { "虎牙扫码接口返回 returnCode=$returnCode" },
        )
    }

    val data = body.optJSONObject("data")
        ?: return HuyaPollParsed.Failed(-1, "虎牙扫码响应缺少 data")

    return when (val stage = readIntFlex(data, "stage", -1)) {
        0 -> HuyaPollParsed.Waiting
        1 -> HuyaPollParsed.Scanned
        2 -> HuyaPollParsed.Confirmed(
            bodyCookies = extractHuyaBodyCookies(data),
            domainUrls = extractDomainUrls(data.optJSONArray("domainUrlList")),
        )
        in HUYA_EXPIRED_STAGES -> HuyaPollParsed.Expired
        4 -> HuyaPollParsed.Failed(4, description.ifBlank { "已在手机端取消登录" })
        else -> HuyaPollParsed.Failed(stage, description.ifBlank { "未知虎牙扫码阶段（stage=$stage）" })
    }
}

internal fun extractHuyaBodyCookies(data: JSONObject): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    fun putIfPresent(cookieKey: String, vararg jsonKeys: String) {
        for (jsonKey in jsonKeys) {
            val raw = data.opt(jsonKey)?.toString()?.trim().orEmpty()
            if (raw.isNotEmpty() && !raw.equals("null", ignoreCase = true) && raw != "0") {
                result[cookieKey] = raw
                return
            }
        }
    }
    putIfPresent("yyuid", "yyuid", "uid", "udb_uid")
    putIfPresent("udb_uid", "udb_uid", "uid", "yyuid")
    putIfPresent("udb_biztoken", "udb_biztoken", "biztoken", "bizToken")
    putIfPresent("udb_oar", "udb_oar", "oar")
    putIfPresent("udb_passdata", "udb_passdata", "passdata", "passData")
    putIfPresent("udb_n", "udb_n", "passport")
    return result
}

private fun extractDomainUrls(array: JSONArray?): List<String> {
    if (array == null || array.length() == 0) return emptyList()
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val u = array.optString(i).trim()
        if (u.isNotEmpty()) out += u
    }
    return out
}

internal fun isValidImageBytes(bytes: ByteArray): Boolean {
    if (bytes.size < 8) return false
    // PNG: 89 50 4E 47 0D 0A 1A 0A
    val isPng = bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte()
    // JPEG: FF D8 FF
    val isJpeg = bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte()
    // GIF: 47 49 46 38
    val isGif = bytes[0] == 0x47.toByte() &&
        bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() &&
        bytes[3] == 0x38.toByte()
    return isPng || isJpeg || isGif
}

internal fun buildHuyaCookieString(collected: Map<String, String>): String? {
    val filtered = LinkedHashMap<String, String>()
    for ((k, v) in collected) {
        val value = v.trim()
        if (value.isEmpty()) continue
        if (k.equals("web_qrlogin_confirm_id", ignoreCase = true)) continue
        if (k in HUYA_COOKIE_ORDER || k.startsWith("udb_", ignoreCase = true)) {
            filtered[k] = value
        }
    }
    if (HUYA_CORE_AUTH_KEYS.none { !filtered[it].isNullOrBlank() }) {
        return null
    }
    return formatCookieHeader(filtered, HUYA_COOKIE_ORDER).takeIf { it.isNotBlank() }
}
