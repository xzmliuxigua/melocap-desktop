package com.liverec.desktop.platform.kuaishou

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.CredentialCheck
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * 快手直播取流。
 */
class KuaishouPlatform(
    private val client: OkHttpClient = Http.client,
    private val cookieProvider: () -> String? = { Credentials.cookieFor(PlatformId.KUAISHOU) },
) : LivePlatform {

    override val id: PlatformId = PlatformId.KUAISHOU

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + KUAISHOU_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = normalizeKuaishouRoomId(input)

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        try {
            when (val room = roomOf(roomId)) {
                is KuaishouRoom.Living -> LiveState.Living(
                    liveSessionId = room.liveStreamId?.takeIf { it.isNotBlank() },
                )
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
                        headers = kuaishouCdnHeaders(),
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

    override suspend fun verifyCredential(): CredentialCheck = withContext(Dispatchers.IO) {
        val cookie = cookieHeader() ?: return@withContext CredentialCheck.NotSet
        try {
            val request = Request.Builder()
                .url(KUAISHOU_VERIFY_URL)
                .header("User-Agent", KUAISHOU_UA)
                .header("Referer", "$KUAISHOU_WEB_BASE/")
                .header("Origin", KUAISHOU_WEB_BASE)
                .header("Accept", "application/json, text/plain, */*")
                .header("Cookie", cookie)
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code == 401) return@withContext CredentialCheck.NotLoggedIn
                if (!response.isSuccessful) return@withContext CredentialCheck.Failed("HTTP ${response.code}")
                val body = response.body?.string().orEmpty()
                parseKuaishouVerifyResponse(body, cookie)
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

    private fun cookieHeader(): String? =
        cookieProvider()?.let(::sanitizeHttpCookieHeader)

    private fun getText(url: String): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", KUAISHOU_UA)
        cookieHeader()?.let { builder.header("Cookie", it) }

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Kuaishou"
        const val KUAISHOU_VERIFY_URL = "$KUAISHOU_WEB_BASE/live_api/baseuser/userInfo"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * 快手 CDN 拉流请求头：严禁附带任何账号 `Cookie`。
 */
internal fun kuaishouCdnHeaders(): Map<String, String> = mapOf(
    "User-Agent" to KUAISHOU_UA,
)

internal fun parseKuaishouVerifyResponse(text: String, cookie: String): CredentialCheck {
    val json = runCatching { JSONObject(text) }.getOrNull()
        ?: return CredentialCheck.Failed("快手响应非 JSON（可能被拦截）")

    val topResult = json.optInt("result", 0)
    if (topResult == 400002 || topResult == 400010) {
        return CredentialCheck.Failed("触发快手风控或限流（result=$topResult）")
    }
    if (topResult == 6001 || topResult == 100110000) {
        return CredentialCheck.NotLoggedIn
    }

    val data = json.optJSONObject("data")
        ?: return if (topResult == 1) {
            CredentialCheck.Valid(who = extractKuaishouCookieUser(cookie))
        } else {
            CredentialCheck.Failed("快手响应缺少 data")
        }

    val dataResult = data.optInt("result", 0)
    if (dataResult == 400002 || dataResult == 400010) {
        return CredentialCheck.Failed("触发快手风控或验证码（result=$dataResult）")
    }
    if (dataResult == 6001) {
        return CredentialCheck.NotLoggedIn
    }

    val kshell = data.optJSONObject("kshellBalance")
    val kshellResult = kshell?.optInt("result", 0) ?: 0
    val kshellMsg = kshell?.optString("error_msg").orEmpty()
    if (kshellResult == 6001 || "登录失效" in kshellMsg || "重新登录" in kshellMsg || "未登录" in kshellMsg) {
        return CredentialCheck.NotLoggedIn
    }

    val userObj = data.optJSONObject("ownerInfo")
        ?: data.optJSONObject("userInfo")
        ?: data
    val nickname = firstNonBlankField(userObj, "name", "nickName", "nickname", "user_name", "userName")
        ?: firstNonBlankField(data.optJSONObject("userInfo"), "name", "nickName", "nickname", "user_name", "userName")
    val uid = firstValidIdField(userObj, "id", "userId", "originUserId", "principalId", "kwaiId")
        ?: firstValidIdField(data.optJSONObject("userInfo"), "id", "userId", "originUserId", "principalId", "kwaiId")

    if (nickname != null || uid != null) {
        return CredentialCheck.Valid(who = nickname ?: "UID $uid")
    }
    if (kshell != null && kshellResult == 1) {
        return CredentialCheck.Valid(who = extractKuaishouCookieUser(cookie))
    }
    return CredentialCheck.NotLoggedIn
}

private fun firstNonBlankField(obj: JSONObject?, vararg keys: String): String? {
    if (obj == null) return null
    for (k in keys) {
        if (obj.isNull(k)) continue
        val v = obj.optString(k).trim()
        if (v.isNotEmpty()) return v
    }
    return null
}

private fun firstValidIdField(obj: JSONObject?, vararg keys: String): String? {
    if (obj == null) return null
    for (k in keys) {
        if (obj.isNull(k)) continue
        val v = obj.opt(k)?.toString()?.trim().orEmpty()
        if (v.isNotEmpty() && v != "0" && !v.equals("null", ignoreCase = true)) return v
    }
    return null
}

private fun extractKuaishouCookieUser(cookie: String): String? {
    for (segment in cookie.split(';')) {
        val eq = segment.indexOf('=')
        if (eq <= 0) continue
        if (!segment.substring(0, eq).trim().equals("userId", ignoreCase = true)) continue
        val v = segment.substring(eq + 1).trim().removeSurrounding("\"").trim()
        if (v.isNotEmpty() && v != "0") return "UID $v"
    }
    return null
}
