package com.liverec.desktop.platform.xiaohongshu

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class XiaohongshuPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.XIAOHONGSHU

    override val qualityOptions: List<QualityOption> = listOf(
        QualityOption(QUALITY_AUTO, "原画（默认）"),
    )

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
            // 短链原样存下去：每次取流都重新跟随重定向，拿到最新的 xsec_token。
            return@withContext resolveShortLinkRoomId(trimmed) ?: trimmed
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
        val urlToFetch = if (!shortUrl.startsWith("http://") && !shortUrl.startsWith("https://")) {
            "https://$shortUrl"
        } else shortUrl

        val req = Request.Builder()
            .url(urlToFetch)
            .header("User-Agent", XHS_MOBILE_UA)
            .build()

        return try {
            client.newCall(req).execute().use { response ->
                response.request.url.toString()
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "解析小红书短链失败：$shortUrl", e)
            null
        }
    }

    private fun resolveShortLinkRoomId(shortUrl: String): String? {
        val resolved = resolveShortLink(shortUrl) ?: return null
        return extractXhsRoomId(resolved)
    }

    /**
     * 拿到直播间 SSR 页面 HTML。
     *
     * 必须用**移动端 UA**：桌面 UA 会拿到一个 223KB 的空壳 SPA，
     * 里面 `roomId: 0`、没有 `liveStream` 数据。移动端 UA 才会走 SSR 渲染。
     */
    private fun fetchLivePage(roomRef: String): String? {
        // roomRef 可能是短链，也可能是已解析的完整 URL。
        val pageUrl = if (isXhsShortLink(roomRef)) {
            resolveShortLink(roomRef) ?: return null
        } else {
            roomRef
        }

        val finalUrl = if (pageUrl.startsWith("http://") || pageUrl.startsWith("https://")) {
            pageUrl
        } else {
            // 只有 roomId时，拼不出带 token 的落地页。直接试普通页面，
            // 实测对正在直播的房间仍可能拿到数据。
            "https://www.xiaohongshu.com/livestream/$pageUrl"
        }

        val req = Request.Builder()
            .url(finalUrl)
            .header("User-Agent", XHS_MOBILE_UA)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    AppLog.w(TAG, "小红书直播页 HTTP ${resp.code}")
                    return null
                }
                resp.body?.string()
            }
        } catch (e: IOException) {
            AppLog.w(TAG, "抓小红书直播页失败：${e.message}")
            null
        }
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        val html = fetchLivePage(roomId)
            ?: return@withContext LiveState.Failure("无法获取小红书直播页")

        val info = parseXhsPageStream(html, roomId)
        if (info != null) {
            LiveState.Living()
        } else {
            // 页面能拿到但解析不出流，就是未开播或已下播。
            LiveState.Offline
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo = withContext(Dispatchers.IO) {
        val html = fetchLivePage(roomId)
            ?: throw IOException("无法获取小红书直播页")

        parseXhsPageStream(html, roomId)
            ?: throw StreamNotAvailableException("小红书主播当前未开播或房间已失效")
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val stream = resolveStream(roomId)
            RoomInfo(
                title = stream.roomTitle,
                anchorName = stream.anchorName,
            )
        }.getOrNull()
    }

    private companion object {
        const val TAG = "XiaohongshuPlatform"
    }
}
