package com.liverec.desktop.platform.missevan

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
 * 猫耳FM（MissEvan，`fm.missevan.com`）语音直播录制平台实现。
 */
class MissevanPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.MISSEVAN

    override val qualityOptions: List<QualityOption> = listOf(
        QualityOption(QUALITY_AUTO, "原画（默认）"),
    )

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        normalizeMissevanRoomId(input)
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            when (val room = fetchRoom(roomId)) {
                is MissevanRoom.Living -> LiveState.Living(liveStartAtMillis = room.liveStartAtMillis)
                is MissevanRoom.Offline -> LiveState.Offline
                is MissevanRoom.Unavailable -> LiveState.Unavailable(room.reason)
                is MissevanRoom.Unrecognized -> LiveState.Failure(room.reason)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LiveState.Failure("猫耳FM检测异常: ${e.message}")
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo = withContext(Dispatchers.IO) {
        when (val room = fetchRoom(roomId)) {
            is MissevanRoom.Living -> {
                val streamUrl = room.flvUrl ?: room.hlsUrl
                    ?: throw StreamNotAvailableException("猫耳FM直播间 $roomId 未提供可用音频流")
                val streamFormat = if (room.flvUrl != null) StreamFormat.FLV else StreamFormat.TS

                StreamInfo(
                    url = streamUrl,
                    format = streamFormat,
                    headers = mapOf(
                        "User-Agent" to MISSEVAN_UA,
                        "Referer" to "https://fm.missevan.com/",
                    ),
                    qualityLabel = "原画",
                    roomTitle = room.title,
                    anchorName = room.authorName,
                )
            }
            is MissevanRoom.Offline -> throw StreamNotAvailableException("主播当前未开播")
            is MissevanRoom.Unavailable -> throw StreamNotAvailableException(room.reason)
            is MissevanRoom.Unrecognized -> throw IOException(room.reason)
        }
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            when (val room = fetchRoom(roomId)) {
                is MissevanRoom.Living -> RoomInfo(
                    title = room.title,
                    anchorName = room.authorName,
                    avatarUrl = room.avatarUrl,
                )
                is MissevanRoom.Offline -> {
                    if (room.title.isNotBlank() || room.authorName.isNotBlank() || !room.avatarUrl.isNullOrBlank()) {
                        RoomInfo(
                            title = room.title,
                            anchorName = room.authorName,
                            avatarUrl = room.avatarUrl,
                        )
                    } else null
                }
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "获取猫耳FM房间信息失败 $roomId: ${e.message}")
            null
        }
    }

    private fun fetchRoom(roomId: String): MissevanRoom {
        val url = "https://fm.missevan.com/api/v2/live/$roomId"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", MISSEVAN_UA)
            .header("Referer", "https://fm.missevan.com/")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 404) {
                    return MissevanRoom.Unavailable("直播间不存在 (404)")
                }
                throw HttpStatusException(response.code, url)
            }
            val body = response.body?.string().orEmpty()
            return parseMissevanRoom(body)
        }
    }

    companion object {
        private const val TAG = "MissevanPlatform"
        private const val MISSEVAN_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
