package com.liverec.desktop.platform.kuaishou

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * 快手直播取流。
 */
class KuaishouPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.KUAISHOU

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + KUAISHOU_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = normalizeKuaishouRoomId(input)

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            when (val room = roomOf(roomId)) {
                is KuaishouRoom.Living -> LiveState.Living()
                is KuaishouRoom.Offline -> LiveState.Offline
                is KuaishouRoom.RateLimited -> {
                    AppLog.w(TAG, "房间 $roomId 被限流：${room.title ?: "无标题"}")
                    LiveState.RateLimited()
                }
                is KuaishouRoom.Unavailable ->
                    LiveState.Unavailable(room.title ?: "房间不可用（errorType=${room.type}）")
                is KuaishouRoom.Unrecognized ->
                    LiveState.Failure("快手页面解析失败：${room.reason}")
            }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code == 429) LiveState.RateLimited()
                else LiveState.Failure("HTTP ${e.code}", e)
            } catch (e: IOException) {
                LiveState.Failure("网络异常：${e.message}", e)
            } catch (e: Exception) {
                LiveState.Failure("查询失败：${e.message}", e)
            }
        }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            when (val room = roomOf(roomId, forStream = true)) {
                is KuaishouRoom.Living -> {
                    val picked = pickKuaishouRepresentation(room.qualities, quality)
                        ?: throw StreamNotAvailableException("房间 $roomId 没有可用的档位")
                    val resolvedLabel = kuaishouQualityLabel(picked.level) ?: picked.name

                    AppLog.i(
                        TAG,
                        "取流成功：房间 $roomId，请求档位 ${quality ?: "自动"}，" +
                            "实际 level=${picked.level}（${resolvedLabel ?: "未收录的档位码"}），" +
                            "codec=${picked.codec}，bitrate=${picked.bitrate}，房间共 ${room.qualities.size} 档",
                    )
                    if (room.needLoginToWatchHd) {
                        AppLog.w(TAG, "房间 $roomId 标记 needLoginToWatchHD=true —— 本机无此样本，不拦截")
                    }
                    if (room.webSocket?.usable != true) {
                        AppLog.w(TAG, "房间 $roomId 没给出可用的 websocketInfo，弹幕将不可用（取流不受影响）")
                    }

                    StreamInfo(
                        url = picked.url,
                        format = StreamFormat.FLV,
                        headers = mapOf("User-Agent" to KUAISHOU_UA),
                        expiresAtMillis = parseKuaishouExpiresAtMillis(picked.url),
                        qualityLabel = resolvedLabel,
                        roomTitle = room.authorName,
                        anchorName = room.authorName,
                    )
                }

                is KuaishouRoom.Offline ->
                    throw StreamNotAvailableException("房间 $roomId 没有可用的流")
                is KuaishouRoom.Unavailable ->
                    throw StreamNotAvailableException("房间 $roomId 不可用（errorType=${room.type}）")
                is KuaishouRoom.RateLimited ->
                    throw IOException("快手限流：${room.title ?: "无标题"}（稍后重试，不要当成下播）")
                is KuaishouRoom.Unrecognized ->
                    throw IOException("快手页面解析失败：${room.reason}")
            }
        }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            val room = roomOf(roomId)
            val (authorName, avatarUrl) = when (room) {
                is KuaishouRoom.Living -> room.authorName to room.avatarUrl
                is KuaishouRoom.Offline -> room.authorName to room.avatarUrl
                else -> null to null
            }
            if (authorName == null && avatarUrl == null) null
            else RoomInfo(title = authorName, anchorName = authorName, avatarUrl = avatarUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun roomOf(roomId: String, forStream: Boolean = false): KuaishouRoom {
        val now = System.currentTimeMillis()
        KuaishouRoomCache.lookup(roomId, now, forStream = forStream)?.let { return it }

        val cooling = KuaishouCooldown.remainingMillis(now, roomId)
        if (cooling > 0) {
            val minutes = (cooling + 59_999) / 60_000
            return KuaishouRoom.RateLimited("本地限流冷却中，跳过本次请求（还剩 $minutes 分钟）")
        }

        val html = try {
            getText("$KUAISHOU_WEB_BASE/u/$roomId")
        } catch (e: HttpStatusException) {
            if (e.code == 429) {
                KuaishouCooldown.record(System.currentTimeMillis(), roomId)
            }
            throw e
        }
        val room = parseKuaishouPage(html)
        val after = System.currentTimeMillis()

        when (room) {
            is KuaishouRoom.RateLimited -> KuaishouCooldown.record(after, roomId)
            is KuaishouRoom.Living,
            is KuaishouRoom.Offline,
            is KuaishouRoom.Unavailable,
            -> {
                KuaishouCooldown.clear(roomId)
                KuaishouRoomCache.store(roomId, room, after)
            }
            is KuaishouRoom.Unrecognized -> Unit
        }
        return room
    }

    private fun getText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", KUAISHOU_UA)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Kuaishou"
    }
}
