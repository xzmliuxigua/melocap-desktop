package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * 抖音直播取流。
 *
 * 主路径是 HTML SSR，第二级是 reflow。
 */
class DouyinPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.DOUYIN

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + DOUYIN_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        resolveDouyinRoomId(
            input,
            { url -> douyinRedirectLocation(client, url) },
            { url -> douyinLandingHtml(client, url) },
        )
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            when (val room = roomOf(roomId)) {
                null -> LiveState.Failure("抖音页面解析失败：房间 $roomId")
                else -> if (room.isLiving) LiveState.Living() else LiveState.Offline
            }
        } catch (e: DouyinBlockedException) {
            AppLog.w(DOUYIN_LOG_TAG, "房间 $roomId 被风控：响应是 HTTP 200 但 body 为空")
            LiveState.RateLimited()
        } catch (e: HttpStatusException) {
            if (e.code == 429 || e.code == 444) LiveState.RateLimited()
            else LiveState.Failure("HTTP ${e.code}", e)
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            val room = roomOf(roomId, forStream = true)
                ?: throw IOException("抖音页面解析失败：房间 $roomId（解析不出来不等于下播，不要停录）")

            if (!room.isLiving) {
                throw StreamNotAvailableException("房间 $roomId 没有在播（status=${room.status}）")
            }

            val picked = pickDouyinStream(room.flvPullUrl, room.hlsPullUrlMap, quality)
                ?: throw StreamNotAvailableException("房间 $roomId 在播但没有可用的流地址")

            AppLog.i(
                DOUYIN_LOG_TAG,
                "取流成功：房间 $roomId，请求档位 ${quality ?: "自动"}，" +
                    "实际 ${picked.key}" +
                    "（${picked.level?.let(::douyinQualityLabel) ?: "未收录的档位码"}），" +
                    "房间共 ${room.flvPullUrl.size} 档",
            )

            StreamInfo(
                url = picked.url,
                format = picked.format,
                headers = mapOf("User-Agent" to DOUYIN_UA),
                expiresAtMillis = parseDouyinExpiresAtMillis(picked.url),
                qualityLabel = picked.level?.let(::douyinQualityLabel),
                roomTitle = room.title,
                anchorName = room.nickname,
            )
        }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            roomOf(roomId)?.let { RoomInfo(title = it.title, anchorName = it.nickname, avatarUrl = it.avatarUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun roomOf(roomId: String, forStream: Boolean = false): DouyinRoom? =
        loadDouyinRoom(client, roomId, forStream = forStream)
}

/**
 * 风控：`HTTP 200` + 空 body。
 */
internal class DouyinBlockedException(message: String) : IOException(message)
