package com.liverec.desktop.platform.douyu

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
import com.liverec.desktop.platform.bilibili.cookieNamesOf
import com.liverec.desktop.platform.executeCancellable
import com.liverec.desktop.platform.formatCookieHeader
import com.liverec.desktop.platform.parseSetCookiePairs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * 斗鱼原生纯 HTTP 扫码登录客户端。
 *
 * 协议链路（2026 实测验证）：
 * 1. `GET /lapi/did/api/get?client_id=1&callback=cb` 预取 32 位设备 ID（存入 `dy_did`）；
 * 2. `POST /scan/generateCode` (`client_id=1`) 生成二维码 `code` 与 `url`；
 * 3. 短轮询 `GET /japi/scan/auth?time=<ms>&code=<code>`：
 *    `error==-2` 待扫、`error==1` 已扫、`error==-1` 过期、`error==0` 确认；
 * 4. 确认后跟随 `data.url` 收集 `acf_auth`、`acf_uid`、`acf_ltkid`、`acf_stk` 等，
 *    并拼入步骤 1 预取的 `dy_did=<did>` 返回完整 Cookie（供 `DouyuPlatform` 复用同一 `dy_did`）。
 */
class DouyuQrLogin internal constructor(
    private val client: OkHttpClient,
    private val didUrl: String,
    private val generateUrl: String,
    private val pollUrl: String,
) : QrLoginClient {

    constructor(client: OkHttpClient = Http.client) : this(
        client = client,
        didUrl = DID_URL,
        generateUrl = GENERATE_URL,
        pollUrl = POLL_URL,
    )

    override val platform: PlatformId = PlatformId.DOUYU
    override val pollIntervalMillis: Long = DOUYU_POLL_INTERVAL_MILLIS

    override suspend fun generate(): QrTicket = withContext(Dispatchers.IO) {
        // ① 预取 32 位设备 ID
        val didReq = Request.Builder()
            .url(didUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", PASSPORT_REFERER)
            .header("Accept", "*/*")
            .build()

        val did = client.executeCancellable(didReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, didUrl)
            val bodyText = response.body?.string().orEmpty()
            val setCookies = parseSetCookiePairs(response.headers("Set-Cookie"))
            parseDouyuDidResponse(bodyText)
                ?: setCookies[CTX_DY_DID]?.takeIf { it.isNotBlank() }
                ?: throw IOException("斗鱼未返回有效设备 ID（dy_did）")
        }

        // ② 申请扫码二维码
        val form = FormBody.Builder()
            .add("client_id", "1")
            .build()
        val genReq = Request.Builder()
            .url(generateUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", PASSPORT_REFERER)
            .header("Origin", PASSPORT_ORIGIN)
            .header("Accept", "application/json, text/plain, */*")
            .header("Cookie", "$CTX_DY_DID=$did")
            .post(form)
            .build()

        val (code, qrUrl) = client.executeCancellable(genReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, generateUrl)
            val json = parseJsonObject(response.body?.string().orEmpty())
            parseDouyuGenerateResponse(json)
                ?: throw IOException("斗鱼未返回二维码内容（error=${json.optInt("error", -1)}）")
        }

        QrTicket(
            sessionKey = code,
            payload = QrPayload.Text(qrUrl),
            context = mapOf(CTX_DY_DID to did),
        )
    }

    override suspend fun poll(ticket: QrTicket): QrPollOutcome = withContext(Dispatchers.IO) {
        val did = ticket.context[CTX_DY_DID].orEmpty()
        val pollHttpUrl = pollUrl.toHttpUrl().newBuilder()
            .addQueryParameter("time", System.currentTimeMillis().toString())
            .addQueryParameter("code", ticket.sessionKey)
            .build()

        val pollReq = Request.Builder()
            .url(pollHttpUrl)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", PASSPORT_REFERER)
            .header("Accept", "application/json, text/plain, */*")
            .apply {
                if (did.isNotBlank()) header("Cookie", "$CTX_DY_DID=$did")
            }
            .build()

        val (parsed, pollSetCookies) = client.executeCancellable(pollReq).use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, pollHttpUrl.toString())
            val json = parseJsonObject(response.body?.string().orEmpty())
            parseDouyuPollResponse(json) to response.headers("Set-Cookie")
        }

        when (parsed) {
            is DouyuPollParsed.Waiting -> QrPollOutcome(QrPollState.Waiting)
            is DouyuPollParsed.Scanned -> QrPollOutcome(QrPollState.Scanned)
            is DouyuPollParsed.Expired -> QrPollOutcome(QrPollState.Expired)
            is DouyuPollParsed.Failed -> QrPollOutcome(QrPollState.Failed(parsed.code, parsed.message))
            is DouyuPollParsed.Confirmed -> {
                val cookie = collectConfirmCookies(
                    confirmUrl = parsed.confirmUrl,
                    did = did,
                    pollSetCookies = pollSetCookies,
                )
                if (cookie == null) {
                    AppLog.w(
                        TAG,
                        "斗鱼扫码确认成功，但未收集到核心认证 Cookie（poll Set-Cookie：${cookieNamesOf(pollSetCookies)}）",
                    )
                } else {
                    AppLog.i(TAG, "斗鱼扫码登录成功")
                }
                QrPollOutcome(QrPollState.Confirmed, cookie)
            }
        }
    }

    private suspend fun collectConfirmCookies(
        confirmUrl: String?,
        did: String,
        pollSetCookies: List<String>,
    ): String? {
        val collected = LinkedHashMap<String, String>()
        if (did.isNotBlank()) {
            collected[CTX_DY_DID] = did
        }
        collected.putAll(parseSetCookiePairs(pollSetCookies))

        val targetUrl = normalizeDouyuUrl(confirmUrl, pollUrl)
        if (!targetUrl.isNullOrBlank()) {
            val jar = CollectingCookieJar(collected)
            val followClient = client.newBuilder()
                .cookieJar(jar)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            val confirmReq = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", Http.DESKTOP_UA)
                .header("Referer", PASSPORT_REFERER)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            followClient.executeCancellable(confirmReq).use { response ->
                // 即使跳转终点返回非 2xx（极少见），此前跳转已写入的 Set-Cookie 仍可保留
                jar.putAll(parseSetCookiePairs(response.headers("Set-Cookie")))
            }
            collected.putAll(jar.snapshot())
        }

        if (did.isNotBlank() && collected[CTX_DY_DID].isNullOrBlank()) {
            collected[CTX_DY_DID] = did
        }

        return buildDouyuCookieString(collected)
    }

    private fun parseJsonObject(text: String): JSONObject =
        try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("斗鱼扫码响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }

    internal companion object {
        const val TAG = "DouyuQrLogin"
        const val CTX_DY_DID = "dy_did"
        const val DOUYU_POLL_INTERVAL_MILLIS = 2_000L
        const val PASSPORT_ORIGIN = "https://passport.douyu.com"
        const val PASSPORT_REFERER = "https://passport.douyu.com/"
        const val DID_URL = "https://passport.douyu.com/lapi/did/api/get?client_id=1&callback=cb"
        const val GENERATE_URL = "https://passport.douyu.com/scan/generateCode"
        const val POLL_URL = "https://passport.douyu.com/japi/scan/auth"
    }
}

private val DOUYU_DID_REGEX = Regex("""^[0-9a-fA-F]{16,64}$""")

private val DOUYU_COOKIE_ORDER = listOf(
    "acf_auth",
    "acf_uid",
    "acf_ltkid",
    "acf_stk",
    "acf_username",
    "acf_nickname",
    "acf_biz",
    "dy_did",
)

private val DOUYU_CORE_AUTH_KEYS = setOf("acf_auth", "acf_uid", "acf_ltkid", "acf_stk")

internal sealed interface DouyuPollParsed {
    data object Waiting : DouyuPollParsed
    data object Scanned : DouyuPollParsed
    data object Expired : DouyuPollParsed
    data class Confirmed(val confirmUrl: String?) : DouyuPollParsed
    data class Failed(val code: Int, val message: String) : DouyuPollParsed
}

internal fun parseDouyuDidResponse(raw: String): String? {
    val trimmed = raw.trim()
    val start = trimmed.indexOf('{')
    val end = trimmed.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val json = runCatching { JSONObject(trimmed.substring(start, end + 1)) }.getOrNull() ?: return null
    if (json.optInt("error", -1) != 0) return null
    val did = json.optJSONObject("data")?.optString("did")?.trim().orEmpty()
    return did.takeIf { it.isNotEmpty() && DOUYU_DID_REGEX.matches(it) }
}

internal fun parseDouyuGenerateResponse(body: JSONObject): Pair<String, String>? {
    if (body.optInt("error", -1) != 0) return null
    val data = body.optJSONObject("data") ?: return null
    val code = data.optString("code").trim()
    val url = data.optString("url").trim()
    if (code.isEmpty() || url.isEmpty()) return null
    return code to url
}

internal fun parseDouyuPollResponse(body: JSONObject): DouyuPollParsed {
    val error = body.optInt("error", Int.MIN_VALUE)
    return when (error) {
        -2 -> DouyuPollParsed.Waiting
        1 -> DouyuPollParsed.Scanned
        -1 -> DouyuPollParsed.Expired
        0 -> {
            val dataObj = body.optJSONObject("data")
            val urlFromObj = dataObj?.optString("url")?.trim()?.takeIf { it.isNotEmpty() }
            val urlFromStr = body.optString("data").trim()
                .takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) || it.startsWith("//") }
            DouyuPollParsed.Confirmed(urlFromObj ?: urlFromStr)
        }
        else -> {
            val msg = body.optString("msg").ifBlank {
                body.optString("message").ifBlank { "斗鱼扫码接口返回 error=$error" }
            }
            DouyuPollParsed.Failed(error, msg)
        }
    }
}

internal fun normalizeDouyuUrl(raw: String?, baseUrl: String? = null): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) -> trimmed
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("/") && !baseUrl.isNullOrBlank() ->
            runCatching { baseUrl.toHttpUrl().resolve(trimmed)?.toString() }.getOrNull()
        else -> null
    }
}

internal fun buildDouyuCookieString(collected: Map<String, String>): String? {
    val filtered = LinkedHashMap<String, String>()
    for ((k, v) in collected) {
        val value = v.trim()
        if (value.isEmpty()) continue
        if (k in DOUYU_COOKIE_ORDER || k.startsWith("acf_", ignoreCase = true)) {
            filtered[k] = value
        }
    }
    if (DOUYU_CORE_AUTH_KEYS.none { !filtered[it].isNullOrBlank() }) {
        return null
    }
    return formatCookieHeader(filtered, DOUYU_COOKIE_ORDER).takeIf { it.isNotBlank() }
}
