package com.liverec.desktop.platform.channels

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Base64

class ChannelsPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.CHANNELS

    override val qualityOptions: List<QualityOption> = listOf(
        QualityOption(QUALITY_AUTO, "原画（默认）"),
    )

    override suspend fun normalizeRoomId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        // 1. 如果是 HTTP/HTTPS 链接
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return urlToRoomId(trimmed)
        }

        // 2. 如果已经是 Base64URL 编码过的 roomId，验证其是否能解码为 HTTP URL
        val decoded = roomIdToUrl(trimmed)
        if (decoded.startsWith("http://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }

        return null
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        val url = roomIdToUrl(roomId)
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return@withContext LiveState.Unavailable("非法的直链地址")
        }

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .header("Referer", "https://channels.weixin.qq.com/")
            .head()
            .build()

        try {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful || resp.code in 200..399) {
                    LiveState.Living()
                } else {
                    LiveState.Offline
                }
            }
        } catch (e: Exception) {
            // 有的推流服务器不支持 HEAD，回退使用 GET 只读前 1 字节
            try {
                val getReq = req.newBuilder().get().header("Range", "bytes=0-1").build()
                client.newCall(getReq).execute().use { resp ->
                    if (resp.isSuccessful || resp.code == 206) {
                        LiveState.Living()
                    } else {
                        LiveState.Offline
                    }
                }
            } catch (e2: Exception) {
                LiveState.Failure("无法连接直播流：${e2.message}", e2)
            }
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo = withContext(Dispatchers.IO) {
        val url = roomIdToUrl(roomId)
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw StreamNotAvailableException("非法的直链地址：$roomId")
        }

        val format = if (url.contains(".m3u8", ignoreCase = true)) StreamFormat.TS else StreamFormat.FLV

        StreamInfo(
            url = url,
            format = format,
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
                "Referer" to "https://channels.weixin.qq.com/",
            ),
            roomTitle = "视频号 / 网络直播直链",
            anchorName = "视频号主播",
        )
    }

    override suspend fun roomInfo(roomId: String): RoomInfo = RoomInfo(
        title = "视频号 / 自定义流",
        anchorName = "视频号主播",
    )

    companion object {
        fun urlToRoomId(url: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray(Charsets.UTF_8))

        fun roomIdToUrl(roomId: String): String = try {
            String(Base64.getUrlDecoder().decode(roomId), Charsets.UTF_8)
        } catch (_: Exception) {
            roomId
        }
    }
}
