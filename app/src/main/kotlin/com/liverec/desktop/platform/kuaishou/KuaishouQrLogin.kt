package com.liverec.desktop.platform.kuaishou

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
import com.liverec.desktop.platform.parseCookieHeaderPairs
import com.liverec.desktop.platform.parseSetCookiePairs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 快手原生纯 HTTP 长轮询扫码登录客户端。
 *
 * 协议链路（2026 实测验证）：
 * 1. `POST /rest/c/infra/ks/qr/start` (`sid=kuaishou.live.web`) 获取 `qrUrl`/`imageData`、
 *    `qrLoginToken`、`qrLoginSignature`；
 * 2. 阶段 `"scan"` 长轮询 `POST /rest/c/infra/ks/qr/scanResult`（readTimeout >= 75s）：
 *    `result==1` 进入 `"accept"` 阶段返回 [QrPollState.Scanned]，超时温和返回 [QrPollState.Waiting]；
 * 3. 阶段 `"accept"` 长轮询 `POST /rest/c/infra/ks/qr/acceptResult` 拿 `qrToken`；
 * 4. `POST /pass/kuaishou/login/qr/callback` 换取 `kuaishou.live.web.at` + `passToken` + `userId`；
 * 5. `GET /rest/infra/sts?authToken=<at>&sid=kuaishou.live.web` 收集 `kuaishou.live.web_st`、
 *    `kuaishou.live.web_ph`、`userId`、`passToken`、`did` 返回完整 Cookie。
 */
class KuaishouQrLogin internal constructor(
    private val client: OkHttpClient,
    private val startUrl: String,
    private val scanResultUrl: String,
    private val acceptResultUrl: String,
    private val callbackUrl: String,
    private val stsUrl: String,
    private val longPollReadTimeoutMillis: Long,
) : QrLoginClient {

    constructor(client: OkHttpClient = Http.client) : this(
        client = client,
        startUrl = START_URL,
        scanResultUrl = SCAN_RESULT_URL,
        acceptResultUrl = ACCEPT_RESULT_URL,
        callbackUrl = CALLBACK_URL,
        stsUrl = STS_URL,
        longPollReadTimeoutMillis = DEFAULT_LONG_POLL_READ_TIMEOUT_MILLIS,
    )

    override val platform: PlatformId = PlatformId.KUAISHOU
    override val pollIntervalMillis: Long = KUAISHOU_POLL_INTERVAL_MILLIS

    private enum class Stage { SCAN, ACCEPT }

    private data class SessionState(
        val stage: Stage,
        val cookies: Map<String, String>,
    )

    private val sessionStates = ConcurrentHashMap<String, SessionState>()

    private val longPollClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(longPollReadTimeoutMillis, TimeUnit.MILLISECONDS)
            .callTimeout(0L, TimeUnit.MILLISECONDS)
            .build()
    }

    override suspend fun generate(): QrTicket = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("sid", SID)
            .build()
        val request = Request.Builder()
            .url(startUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", LIVE_REFERER)
            .header("Origin", LIVE_ORIGIN)
            .header("Accept", "application/json, text/plain, */*")
            .post(form)
            .build()

        client.executeCancellable(request).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, startUrl)
            val initialCookies = parseSetCookiePairs(response.headers("Set-Cookie"))
            val body = parseJsonObject(response.body?.string().orEmpty())
            val start = parseKuaishouStartResponse(body)
                ?: throw IOException(
                    "快手未返回有效二维码（result=${body.optInt("result", -1)}，${body.optString("error_msg")}）",
                )

            if (sessionStates.size >= MAX_TRACKED_SESSIONS) {
                sessionStates.clear()
            }
            sessionStates[start.qrLoginToken] = SessionState(Stage.SCAN, initialCookies)

            val context = buildMap {
                put(CTX_TOKEN, start.qrLoginToken)
                put(CTX_SIGNATURE, start.qrLoginSignature)
                put(CTX_STAGE, STAGE_SCAN)
                initialCookies["did"]?.let { put("did", it) }
                val cookieHeader = formatCookieHeader(initialCookies)
                if (cookieHeader.isNotBlank()) put(CTX_COOKIES, cookieHeader)
            }

            QrTicket(
                sessionKey = start.qrLoginToken,
                payload = start.payload,
                context = context,
            )
        }
    }

    override suspend fun poll(ticket: QrTicket): QrPollOutcome = withContext(Dispatchers.IO) {
        val token = ticket.context[CTX_TOKEN]?.takeIf { it.isNotBlank() } ?: ticket.sessionKey
        val signature = ticket.context[CTX_SIGNATURE].orEmpty()
        val state = sessionStates[ticket.sessionKey] ?: SessionState(
            stage = if (ticket.context[CTX_STAGE] == STAGE_ACCEPT) Stage.ACCEPT else Stage.SCAN,
            cookies = parseCookieHeaderPairs(ticket.context[CTX_COOKIES]).let { map ->
                val did = ticket.context["did"]
                if (!did.isNullOrBlank() && !map.containsKey("did")) map + ("did" to did) else map
            },
        )

        when (state.stage) {
            Stage.SCAN -> pollScanStage(ticket.sessionKey, token, signature, state)
            Stage.ACCEPT -> pollAcceptStage(ticket.sessionKey, token, signature, state)
        }
    }

    private suspend fun pollScanStage(
        sessionKey: String,
        token: String,
        signature: String,
        state: SessionState,
    ): QrPollOutcome {
        val form = FormBody.Builder()
            .add("qrLoginToken", token)
            .add("qrLoginSignature", signature)
            .add("channelType", "UNKNOWN")
            .build()
        val request = buildPostRequest(scanResultUrl, form, state.cookies)

        val (body, newCookies) = try {
            longPollClient.executeCancellable(request).use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, scanResultUrl)
                parseJsonObject(response.body?.string().orEmpty()) to parseSetCookiePairs(response.headers("Set-Cookie"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            // 长轮询读超时不视为失败，温和返回等待扫码
            return QrPollOutcome(QrPollState.Waiting)
        }

        val mergedCookies = state.cookies + newCookies
        val result = body.optInt("result", -1)
        val errorMsg = body.optString("error_msg").trim()

        return when (result) {
            1 -> {
                sessionStates[sessionKey] = SessionState(Stage.ACCEPT, mergedCookies)
                QrPollOutcome(QrPollState.Scanned)
            }
            RESULT_EXPIRED_707, RESULT_EXPIRED_100400002 -> {
                sessionStates.remove(sessionKey)
                QrPollOutcome(QrPollState.Expired)
            }
            RESULT_CANCELLED -> {
                sessionStates.remove(sessionKey)
                QrPollOutcome(QrPollState.Failed(result, errorMsg.ifBlank { "已在手机端取消登录" }))
            }
            else -> {
                sessionStates[sessionKey] = state.copy(cookies = mergedCookies)
                QrPollOutcome(QrPollState.Failed(result, errorMsg.ifBlank { "快手扫码状态异常（result=$result）" }))
            }
        }
    }

    private suspend fun pollAcceptStage(
        sessionKey: String,
        token: String,
        signature: String,
        state: SessionState,
    ): QrPollOutcome {
        val form = FormBody.Builder()
            .add("qrLoginToken", token)
            .add("qrLoginSignature", signature)
            .add("sid", SID)
            .build()
        val request = buildPostRequest(acceptResultUrl, form, state.cookies)

        val (body, newCookies) = try {
            longPollClient.executeCancellable(request).use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, acceptResultUrl)
                parseJsonObject(response.body?.string().orEmpty()) to parseSetCookiePairs(response.headers("Set-Cookie"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            // 长轮询等待手机确认超时，继续保持已扫码态等待下一轮
            return QrPollOutcome(QrPollState.Scanned)
        }

        val mergedCookies = LinkedHashMap(state.cookies).apply { putAll(newCookies) }
        val result = body.optInt("result", -1)
        val errorMsg = body.optString("error_msg").trim()

        when (result) {
            1 -> Unit
            RESULT_EXPIRED_707, RESULT_EXPIRED_100400002 -> {
                sessionStates.remove(sessionKey)
                return QrPollOutcome(QrPollState.Expired)
            }
            RESULT_CANCELLED -> {
                sessionStates.remove(sessionKey)
                return QrPollOutcome(QrPollState.Failed(result, errorMsg.ifBlank { "已在手机端取消登录" }))
            }
            else -> {
                return QrPollOutcome(QrPollState.Failed(result, errorMsg.ifBlank { "等待手机确认失败（result=$result）" }))
            }
        }

        val qrToken = body.optString("qrToken").trim()
        if (qrToken.isEmpty()) {
            sessionStates.remove(sessionKey)
            return QrPollOutcome(QrPollState.Failed(-1, "快手未返回 qrToken"))
        }

        val finalCookie = exchangeCallbackAndSts(qrToken, mergedCookies)
        sessionStates.remove(sessionKey)
        if (finalCookie == null) {
            AppLog.w(TAG, "快手扫码确认成功，但未换取到核心登录 Cookie")
        } else {
            AppLog.i(TAG, "快手扫码登录成功")
        }
        return QrPollOutcome(QrPollState.Confirmed, finalCookie)
    }

    private suspend fun exchangeCallbackAndSts(
        qrToken: String,
        cookies: MutableMap<String, String>,
    ): String? {
        // ③ callback 换取 authToken + passToken + userId
        val callbackForm = FormBody.Builder()
            .add("qrToken", qrToken)
            .add("sid", SID)
            .build()
        val callbackReq = buildPostRequest(callbackUrl, callbackForm, cookies)

        val callbackBody = client.executeCancellable(callbackReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, callbackUrl)
            cookies.putAll(parseSetCookiePairs(response.headers("Set-Cookie")))
            parseJsonObject(response.body?.string().orEmpty())
        }

        if (callbackBody.optInt("result", -1) != 1) {
            val msg = callbackBody.optString("error_msg").ifBlank {
                "callback 返回 result=${callbackBody.optInt("result", -1)}"
            }
            throw IOException("快手登录回调失败：$msg")
        }

        callbackBody.optString("passToken").trim().takeIf { it.isNotEmpty() }?.let {
            cookies["passToken"] = it
        }
        callbackBody.opt("userId")
            ?.takeUnless { it === JSONObject.NULL }
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "0" && !it.equals("null", ignoreCase = true) }
            ?.let {
                cookies["userId"] = it
            }
        val authToken = callbackBody.optString(AUTH_TOKEN_FIELD).trim()
            .ifEmpty { callbackBody.optString("authToken").trim() }

        // ④ sts 换取 live.kuaishou.com 域会话 Cookie (kuaishou.live.web_st / kuaishou.live.web_ph)
        if (authToken.isNotEmpty()) {
            val jar = CollectingCookieJar(cookies)
            val stsClient = client.newBuilder()
                .cookieJar(jar)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            val stsHttpUrl = stsUrl.toHttpUrl().newBuilder()
                .addQueryParameter("authToken", authToken)
                .addQueryParameter("sid", SID)
                .build()
            val stsReq = Request.Builder()
                .url(stsHttpUrl)
                .header("User-Agent", Http.DESKTOP_UA)
                .header("Referer", LIVE_REFERER)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            stsClient.executeCancellable(stsReq).use { response ->
                if (!response.isSuccessful && response.code !in 300..399) {
                    throw HttpStatusException(response.code, stsUrl)
                }
                jar.putAll(parseSetCookiePairs(response.headers("Set-Cookie")))
            }
            cookies.putAll(jar.snapshot())
        }

        return buildKuaishouCookieString(cookies)
    }

    private fun buildPostRequest(
        url: String,
        form: FormBody,
        cookies: Map<String, String>,
    ): Request = Request.Builder()
        .url(url)
        .header("User-Agent", Http.DESKTOP_UA)
        .header("Referer", LIVE_REFERER)
        .header("Origin", LIVE_ORIGIN)
        .header("Accept", "application/json, text/plain, */*")
        .apply {
            val header = formatCookieHeader(cookies)
            if (header.isNotBlank()) header("Cookie", header)
        }
        .post(form)
        .build()

    private fun parseJsonObject(text: String): JSONObject =
        try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("快手扫码响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }

    internal companion object {
        const val TAG = "KuaishouQrLogin"
        const val SID = "kuaishou.live.web"
        const val AUTH_TOKEN_FIELD = "kuaishou.live.web.at"
        const val KUAISHOU_POLL_INTERVAL_MILLIS = 500L
        const val DEFAULT_LONG_POLL_READ_TIMEOUT_MILLIS = 75_000L
        private const val MAX_TRACKED_SESSIONS = 16

        const val CTX_TOKEN = "qrLoginToken"
        const val CTX_SIGNATURE = "qrLoginSignature"
        const val CTX_STAGE = "stage"
        const val CTX_COOKIES = "session_cookies"
        const val STAGE_SCAN = "scan"
        const val STAGE_ACCEPT = "accept"

        const val RESULT_EXPIRED_707 = 707
        const val RESULT_EXPIRED_100400002 = 100400002
        const val RESULT_CANCELLED = 100400004

        const val LIVE_ORIGIN = "https://live.kuaishou.com"
        const val LIVE_REFERER = "https://live.kuaishou.com/"
        const val START_URL = "https://id.kuaishou.com/rest/c/infra/ks/qr/start"
        const val SCAN_RESULT_URL = "https://id.kuaishou.com/rest/c/infra/ks/qr/scanResult"
        const val ACCEPT_RESULT_URL = "https://id.kuaishou.com/rest/c/infra/ks/qr/acceptResult"
        const val CALLBACK_URL = "https://id.kuaishou.com/pass/kuaishou/login/qr/callback"
        const val STS_URL = "https://live.kuaishou.com/rest/infra/sts"
    }
}

internal data class KuaishouQrStart(
    val qrLoginToken: String,
    val qrLoginSignature: String,
    val payload: QrPayload,
)

private val KUAISHOU_COOKIE_ORDER = listOf(
    "kuaishou.live.web_st",
    "kuaishou.live.web_ph",
    "userId",
    "passToken",
    "did",
)

private val KUAISHOU_CORE_AUTH_KEYS = setOf(
    "kuaishou.live.web_st",
    "passToken",
)

internal fun parseKuaishouStartResponse(body: JSONObject): KuaishouQrStart? {
    if (body.optInt("result", -1) != 1) return null
    val token = body.optString("qrLoginToken").trim()
    val signature = body.optString("qrLoginSignature").trim()
    if (token.isEmpty() || signature.isEmpty()) return null

    val qrUrl = body.optString("qrUrl").trim()
    val payload: QrPayload = if (qrUrl.isNotEmpty()) {
        QrPayload.Text(qrUrl)
    } else {
        val rawImage = body.optString("imageData").trim()
        val decoded = decodeBase64Image(rawImage) ?: return null
        QrPayload.ImageBytes(decoded)
    }
    return KuaishouQrStart(
        qrLoginToken = token,
        qrLoginSignature = signature,
        payload = payload,
    )
}

internal fun decodeBase64Image(raw: String): ByteArray? {
    if (raw.isBlank()) return null
    val pure = raw.substringAfter("base64,", raw).replace("\\s+".toRegex(), "")
    if (pure.isEmpty()) return null
    return runCatching { Base64.getDecoder().decode(pure) }
        .getOrNull()
        ?.takeIf { it.isNotEmpty() }
}

internal fun buildKuaishouCookieString(collected: Map<String, String>): String? {
    val filtered = LinkedHashMap<String, String>()
    for ((k, v) in collected) {
        val value = v.trim()
        if (value.isEmpty()) continue
        if (k in KUAISHOU_COOKIE_ORDER || k.startsWith("kuaishou.", ignoreCase = true) || k == "didv") {
            filtered[k] = value
        }
    }
    if (KUAISHOU_CORE_AUTH_KEYS.none { !filtered[it].isNullOrBlank() }) {
        return null
    }
    return formatCookieHeader(filtered, KUAISHOU_COOKIE_ORDER).takeIf { it.isNotBlank() }
}
