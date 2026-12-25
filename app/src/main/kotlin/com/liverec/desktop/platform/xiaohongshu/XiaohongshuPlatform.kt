package com.liverec.desktop.platform.xiaohongshu

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

class XiaohongshuPlatform(
    private val client: OkHttpClient = Http.client,
    private val cookieProvider: () -> String? = { Credentials.cookieFor(PlatformId.XIAOHONGSHU) },
) : LivePlatform {

    override val id: PlatformId = PlatformId.XIAOHONGSHU

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + XHS_QUALITY_LADDER

    /**
     * 房间标识可能是三种形式：
     * 1. `xhslink.com/o/xxx` 短链（用户常见形态）；
     * 2. 带 `xsec_token` 的完整落地页 URL；
     * 3. 纯数字 roomId。
     *
     * 这里只做形式归一：短链保留原样（真正解析在取流时做，
     * 因为它带有会过期的 token，不能缓存成固定值）。
     */
    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return@withContext null

        if (isXhsShortLink(trimmed)) {
            val shortUrl = extractXhsShortUrl(trimmed) ?: return@withContext null
            // 验证短链确实能跳到直播间后再保留短链，避免把整段分享文案写入配置或丢弃 xsec_token。
            val resolved = resolveShortLinkRoomId(shortUrl) ?: return@withContext null
            AppLog.i(TAG, "小红书短链校验成功：$shortUrl -> $resolved")
            return@withContext shortUrl
        }

        // 带 xsec_token 的完整落地页 URL：保留完整 URL 供 fetchLivePage 带 token 请求 SSR 页面
        if ((trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) &&
            !trimmed.contains(' ') &&
            !trimmed.contains('\n') &&
            trimmed.contains("xiaohongshu.com", ignoreCase = true) &&
            trimmed.contains("xsec_token=", ignoreCase = true) &&
            extractXhsRoomId(trimmed) != null
        ) {
            return@withContext trimmed
        }

        extractXhsRoomId(trimmed)
    }

    /**
     * 短链 → 真实落地页 URL。
     *
     * 为什么要拿完整 URL 而不是只拿 roomId：落地页需要 `xsec_token`
     * 才能抓到 SSR 数据，而 token 是跟随重定向时才能拿到的。
     */
    private fun resolveShortLink(shortUrl: String): String? {
        val urlToFetch = if (!shortUrl.startsWith("http://", ignoreCase = true) &&
            !shortUrl.startsWith("https://", ignoreCase = true)
        ) {
            "https://$shortUrl"
        } else {
            shortUrl
        }

        val req = Request.Builder()
            .url(urlToFetch)
            .header("User-Agent", XHS_MOBILE_UA)
            .build()

        return try {
            client.newCall(req).execute().use { response ->
                response.request.url.toString()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "解析小红书短链失败：$shortUrl", e)
            null
        }
    }

    private fun resolveShortLinkRoomId(shortUrl: String): String? {
        val resolved = resolveShortLink(shortUrl) ?: return null
        return extractXhsRoomId(resolved)
    }

    private sealed interface PageFetch {
        data class Html(val body: String) : PageFetch
        data object RateLimited : PageFetch
        data class Failed(val reason: String, val cause: Throwable? = null) : PageFetch
    }

    /**
     * 拿到直播间 SSR 页面 HTML。
     *
     * 必须用**移动端 UA**：桌面 UA 会拿到一个 223KB 的空壳 SPA，
     * 里面 `roomId: 0`、没有 `liveStream` 数据。移动端 UA 才会走 SSR 渲染。
     */
    private fun fetchLivePage(roomRef: String): PageFetch {
        // roomRef 可能是短链，也可能是已解析的完整 URL。
        val pageUrl = if (isXhsShortLink(roomRef)) {
            val clean = extractXhsShortUrl(roomRef)
                ?: return PageFetch.Failed("非法的小红书短链：$roomRef")
            resolveShortLink(clean) ?: return PageFetch.Failed("小红书短链重定向失败")
        } else {
            roomRef
        }

        val finalUrl = if (pageUrl.startsWith("http://", ignoreCase = true) ||
            pageUrl.startsWith("https://", ignoreCase = true)
        ) {
            pageUrl
        } else {
            // 只有 roomId 时，拼不出带 token 的落地页。直接试普通页面，
            // 实测对正在直播的房间仍可能拿到数据。
            "https://www.xiaohongshu.com/livestream/$pageUrl"
        }

        return try {
            val reqBuilder = Request.Builder()
                .url(finalUrl)
                .header("User-Agent", XHS_MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml")
            cookieHeader()?.let { reqBuilder.header("Cookie", it) }
            val req = reqBuilder.build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) {
                    AppLog.w(TAG, "小红书直播页限流 HTTP 429")
                    return PageFetch.RateLimited
                }
                if (!resp.isSuccessful) {
                    AppLog.w(TAG, "小红书直播页 HTTP ${resp.code}")
                    return PageFetch.Failed("小红书直播页 HTTP ${resp.code}")
                }
                val body = resp.body?.string()
                if (body.isNullOrEmpty()) {
                    PageFetch.Failed("小红书直播页返回空响应")
                } else {
                    PageFetch.Html(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            AppLog.w(TAG, "抓小红书直播页失败：${e.message}")
            PageFetch.Failed("抓小红书直播页失败：${e.message}", e)
        } catch (e: Exception) {
            AppLog.w(TAG, "抓小红书直播页异常：${e.message}")
            PageFetch.Failed("抓小红书直播页异常：${e.message}", e)
        }
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        when (val res = fetchLivePage(roomId)) {
            PageFetch.RateLimited -> LiveState.RateLimited()
            is PageFetch.Failed -> LiveState.Failure(res.reason, res.cause)
            is PageFetch.Html -> {
                val root = extractXhsInitialState(res.body)
                if (root == null || root.optJSONObject("liveStream") == null) {
                    return@withContext LiveState.Failure("小红书页面未返回直播状态（可能触发风控或页面结构变更）")
                }
                if (parseXhsPageStream(res.body, roomId) != null) {
                    LiveState.Living()
                } else {
                    LiveState.Offline
                }
            }
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo = withContext(Dispatchers.IO) {
        when (val res = fetchLivePage(roomId)) {
            PageFetch.RateLimited -> throw IOException("小红书请求被限流（HTTP 429），稍后重试")
            is PageFetch.Failed -> throw IOException(res.reason, res.cause)
            is PageFetch.Html -> {
                val root = extractXhsInitialState(res.body)
                if (root == null || root.optJSONObject("liveStream") == null) {
                    throw IOException("小红书页面未返回直播状态（可能被拦截）")
                }
                val stream = parseXhsPageStream(res.body, roomId, quality)
                    ?: throw StreamNotAvailableException("小红书主播当前未开播或房间已失效")
                val safeStream = stream.copy(
                    headers = stream.headers.filterKeys { !it.equals("Cookie", ignoreCase = true) },
                )
                AppLog.i(
                    TAG,
                    "取流成功：房间 $roomId，请求档位 ${quality ?: "自动"}，" +
                        "实际画质 ${safeStream.qualityLabel ?: "未知"}（${safeStream.format}）",
                )
                safeStream
            }
        }
    }

    override suspend fun verifyCredential(): CredentialCheck = withContext(Dispatchers.IO) {
        val cookie = cookieHeader() ?: return@withContext CredentialCheck.NotSet
        if (extractXhsCookieValue(cookie, "web_session") == null) {
            return@withContext CredentialCheck.NotLoggedIn
        }
        try {
            val req = Request.Builder()
                .url(XHS_VERIFY_URL)
                .header("User-Agent", Http.DESKTOP_UA)
                .header("Referer", "https://www.xiaohongshu.com/")
                .header("Origin", "https://www.xiaohongshu.com")
                .header("Accept", "application/json, text/plain, */*")
                .header("Cookie", cookie)
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) return@withContext CredentialCheck.NotLoggedIn
                if (resp.code == 406 || resp.code == 461) {
                    return@withContext CredentialCheck.Valid(
                        who = null,
                        note = "已检测到 web_session（接口需前端签名，已完成字段校验）",
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext CredentialCheck.Failed("HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                parseXhsVerifyResponse(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 401) CredentialCheck.NotLoggedIn
            else CredentialCheck.Failed("HTTP ${e.code}")
        } catch (e: IOException) {
            CredentialCheck.Failed("网络异常：${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            CredentialCheck.Failed("验证失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            val stream = resolveStream(roomId)
            RoomInfo(
                title = stream.roomTitle,
                anchorName = stream.anchorName,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun cookieHeader(): String? =
        cookieProvider()?.let(::sanitizeHttpCookieHeader)

    private companion object {
        const val TAG = "XiaohongshuPlatform"
        const val XHS_VERIFY_URL = "https://edith.xiaohongshu.com/api/sns/web/v2/user/me"
    }
}

internal fun extractXhsCookieValue(cookie: String?, key: String): String? {
    val text = cookie?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    for (segment in text.split(';')) {
        val eq = segment.indexOf('=')
        if (eq <= 0) continue
        if (!segment.substring(0, eq).trim().equals(key, ignoreCase = true)) continue
        val v = segment.substring(eq + 1).trim().removeSurrounding("\"").trim()
        if (v.isNotEmpty()) return v
    }
    return null
}

internal fun parseXhsVerifyResponse(text: String): CredentialCheck {
    val json = runCatching { JSONObject(text) }.getOrNull()
        ?: return CredentialCheck.Failed("小红书响应非 JSON（可能被拦截）")

    val code = json.optInt("code", -1)
    val success = json.optBoolean("success", false)
    val msg = json.optString("msg").ifBlank { json.optString("message") }.trim()

    if (code == -100 || code == -101 || code == 401 || "登录" in msg || "失效" in msg || "过期" in msg) {
        return CredentialCheck.NotLoggedIn
    }

    if (success || code == 0) {
        val data = json.optJSONObject("data")
        if (data?.optBoolean("guest", false) == true) {
            return CredentialCheck.NotLoggedIn
        }
        val who = data?.optString("nickname")?.trim()?.takeIf { it.isNotEmpty() }
            ?: data?.optString("red_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: data?.optString("user_id")?.trim()?.takeIf { it.isNotEmpty() }
        return CredentialCheck.Valid(who = who)
    }

    return CredentialCheck.Failed(
        buildString {
            append("小红书返回 code=").append(code)
            if (msg.isNotEmpty()) append("：").append(msg)
        },
    )
}
