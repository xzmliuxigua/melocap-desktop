package com.liverec.desktop.platform.huya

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
import org.json.JSONObject
import java.io.IOException

/**
 * 虎牙直播取流。
 */
class HuyaPlatform(
    private val client: OkHttpClient = Http.client,
) : LivePlatform {

    override val id: PlatformId = PlatformId.HUYA

    override val qualityOptions: List<QualityOption> = listOf(
        QualityOption(QUALITY_AUTO, "自动（最高可用）"),
        QualityOption(10000, "蓝光10M"),
        QualityOption(8000, "蓝光8M"),
        QualityOption(4000, "蓝光4M"),
        QualityOption(2000, "超清"),
        QualityOption(500, "流畅"),
    )

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        parseBareRoomId(input)?.let { digits ->
            if (!shouldRetryBareIdAsUid(checkLive(digits))) return@withContext digits
            AppLog.i(TAG, "房间 $digits 不存在，按主播 uid 再试一次")
            return@withContext resolveSlug(digits)
        }
        val slug = parseHostSlug(input) ?: return@withContext null
        resolveSlug(slug)
    }

    private fun resolveSlug(slug: String): String? = try {
        parseProfileRoomFromPage(getText(HUYA_WEB_BASE + slug, Http.DESKTOP_UA))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "解析主播名 $slug 的房间页失败：${e.message}", e)
        null
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            parseLiveStatus(fetchRoom(roomId))
        } catch (e: HttpStatusException) {
            if (e.code == 429) LiveState.RateLimited() else LiveState.Failure("HTTP ${e.code}", e)
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
        withContext(Dispatchers.IO) {
            val json = try {
                fetchRoom(roomId)
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) {
                    throw StreamNotAvailableException("房间 $roomId 不存在：HTTP ${e.code}")
                }
                throw IOException("房间 $roomId 查询失败：HTTP ${e.code}", e)
            }

            when (val state = parseLiveStatus(json)) {
                is LiveState.Living -> Unit
                is LiveState.Unavailable -> throw StreamNotAvailableException(state.reason)
                LiveState.Offline -> throw StreamNotAvailableException("房间 $roomId 没在播")
                is LiveState.RateLimited -> throw IOException("被虎牙限流了")
                is LiveState.Failure -> throw IOException(state.reason, state.cause)
            }

            val flv = json.optJSONObject("data")?.optJSONObject("stream")?.optJSONObject("flv")
            val line = pickStreamLine(flv)
                ?: throw StreamNotAvailableException("没有可用线路（线路全被禁用或房间未开播）")
            val rawUrl = line.optString("url")

            val uid = parsePresenterUid(json)
                ?: throw IOException("响应里没有主播 uid，无法计算签名")

            val signed = buildAnticodeQuery(rawUrl, uid, System.currentTimeMillis())
            val url = if (signed != null) {
                rawUrl.substringBefore('?') + "?" + signed
            } else {
                AppLog.w(TAG, "算不出签名，退回平台原始地址（该地址实测只能拉 4–8 秒）")
                rawUrl
            }

            val availableQualities = parseQualityOptions(json)
            val code = qualityCodeFor(availableQualities, quality)
            val finalUrl = if (code != null) {
                val sep = if ('?' in url) '&' else '?'
                "$url${sep}ratio=$code"
            } else {
                url
            }
            val qualityLabel = code?.let { c ->
                availableQualities.firstOrNull { it.code == c }?.label
                    ?: qualityOptions.firstOrNull { it.code == c }?.label
            } ?: availableQualities.firstOrNull()?.label

            AppLog.i(
                TAG,
                "取流成功：线路 ${line.optString("cdnType")}（优先级 ${line.optInt("webPriorityRate")}）" +
                    "，签名${if (signed != null) "已重算" else "未重算"}，" +
                    "档位码 ${code ?: "未指定"}",
            )

            StreamInfo(
                url = finalUrl,
                format = StreamFormat.FLV,
                headers = streamHeaders(),
                expiresAtMillis = parseExpiry(queryValue(finalUrl, "wsTime")),
                qualityLabel = qualityLabel,
                roomTitle = parseRoomTitle(json),
                anchorName = parseAnchorName(json),
            )
        }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        try {
            val json = fetchRoom(roomId)
            RoomInfo(
                title = parseRoomTitle(json),
                anchorName = parseAnchorName(json),
                avatarUrl = parseAvatarUrl(json),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun streamHeaders(): Map<String, String> = mapOf(
        "User-Agent" to Http.MOBILE_UA,
        "Referer" to HUYA_WEB_BASE,
    )

    private fun fetchRoom(roomId: String): JSONObject {
        if (roomId.isEmpty() || !roomId.all(Char::isDigit)) {
            throw IOException("房间号必须是纯数字，实际是「$roomId」")
        }
        return getJson(HUYA_PROFILE_ROOM_URL + roomId)
    }

    private fun getJson(url: String): JSONObject {
        val text = getText(url, Http.MOBILE_UA)
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("响应不是合法 JSON（前 120 字符）：${text.take(120)}", e)
        }
    }

    private fun getText(url: String, userAgent: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", HUYA_WEB_BASE)
            .header("Accept", "application/json, text/plain, */*")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Huya"
    }
}
