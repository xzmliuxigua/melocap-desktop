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

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return@withContext null

        // 1. 如果是短链 (xhslink.com)，跟随重定向获取最终 URL
        if (isXhsShortLink(trimmed)) {
            val resolvedUrl = resolveShortLink(trimmed) ?: return@withContext null
            return@withContext extractXhsRoomId(resolvedUrl)
        }

        // 2. 普通网页链接或 ID
        extractXhsRoomId(trimmed)
    }

    private fun resolveShortLink(shortUrl: String): String? {
        val urlToFetch = if (!shortUrl.startsWith("http://") && !shortUrl.startsWith("https://")) {
            "https://$shortUrl"
        } else shortUrl

        val req = Request.Builder()
            .url(urlToFetch)
            .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148")
            .build()

        return try {
            client.newCall(req).execute().use { response ->
                response.request.url.toString()
            }
        } catch (e: Exception) {
            AppLog.w("XiaohongshuPlatform", "解析小红书短链重定向失败: $shortUrl", e)
            null
        }
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        val url = buildXhsShareInfoUrl(roomId)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:122.0) Gecko/20100101 Firefox/122.0")
            .header("Referer", "https://www.redelight.cn/hina/livestream/$roomId")
            .build()

        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext LiveState.Failure("HTTP ${resp.code}")
                }
                val body = resp.body?.string() ?: return@withContext LiveState.Failure("响应为空")
                val streamInfo = parseXhsStreamInfo(body, roomId)
                if (streamInfo != null) {
                    LiveState.Living()
                } else {
                    LiveState.Offline
                }
            }
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo = withContext(Dispatchers.IO) {
        val url = buildXhsShareInfoUrl(roomId)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:122.0) Gecko/20100101 Firefox/122.0")
            .header("Referer", "https://www.redelight.cn/hina/livestream/$roomId")
            .build()

        val body = try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                resp.body?.string() ?: throw IOException("小红书响应为空")
            }
        } catch (e: Exception) {
            throw IOException("请求小红书直播间详情失败: ${e.message}", e)
        }

        parseXhsStreamInfo(body, roomId) ?: throw StreamNotAvailableException("小红书主播当前未开播或房间已失效")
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
}
