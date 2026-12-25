package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val DOUYIN_LOG_TAG = "Douyin"
internal const val DOUYIN_APP_ID = "1128"
internal const val DOUYIN_TTWID_REGISTER_URL = "https://ttwid.bytedance.com/ttwid/union/register/"

internal const val DOUYIN_TTWID_REGISTER_BODY =
    """{"region":"cn","aid":6383,"needFid":false,"service":"https://www.douyin.com","union":true,"fid":""}"""

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val ttwidRegisterLock = Any()

/**
 * 匿名 `_hd` 720p 降级桶 `ttwid` 刷新冷却表（60 秒），防并发惊群重复注册。
 */
internal object DouyinTtwidRefreshCooldown {
    const val COOLDOWN_MILLIS = 60_000L

    private val lock = Any()
    private var lastRefreshAtMillis: Long = Long.MIN_VALUE

    fun tryAcquire(nowMillis: Long): Boolean = synchronized(lock) {
        if (lastRefreshAtMillis != Long.MIN_VALUE) {
            val elapsed = nowMillis - lastRefreshAtMillis
            if (elapsed in 0 until COOLDOWN_MILLIS) return false
        }
        lastRefreshAtMillis = nowMillis
        true
    }

    fun clear() = synchronized(lock) {
        lastRefreshAtMillis = Long.MIN_VALUE
    }
}

internal fun defaultDouyinUserCookie(): String? =
    Credentials.cookieFor(PlatformId.DOUYIN)?.trim()?.takeIf { it.isNotEmpty() }

internal fun cookieContainsTtwid(cookie: String?): Boolean {
    val text = cookie?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    for (segment in text.split(';')) {
        val eq = segment.indexOf('=')
        if (eq <= 0) continue
        if (segment.substring(0, eq).trim() != "ttwid") continue
        val value = segment.substring(eq + 1).trim().removeSurrounding("\"")
        if (value.length >= MIN_TTWID_LENGTH && value.none { it.isWhitespace() }) {
            return true
        }
    }
    return false
}

internal fun buildDouyinCookieHeader(userCookie: String?, cachedTtwid: String?): String? {
    val cleanUser = userCookie?.trim()?.trimEnd(';')?.trim()?.takeIf { it.isNotEmpty() }
    val cleanTtwid = cachedTtwid?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        cleanUser != null && cookieContainsTtwid(cleanUser) -> cleanUser
        cleanUser != null && cleanTtwid != null -> "$cleanUser; ttwid=$cleanTtwid"
        cleanUser != null -> cleanUser
        cleanTtwid != null -> "ttwid=$cleanTtwid"
        else -> null
    }
}

/**
 * 通过 `POST https://ttwid.bytedance.com/ttwid/union/register/` 获取真实匿名 `ttwid`
 * 并写入 `DouyinSession`（6h TTL）。失败时优雅降级返回 null，绝不阻塞主取流链路。
 */
internal fun registerDouyinTtwid(
    client: OkHttpClient,
    nowMillis: () -> Long = System::currentTimeMillis,
): String? = synchronized(ttwidRegisterLock) {
    registerDouyinTtwidLocked(client, nowMillis)
}

private fun registerDouyinTtwidLocked(
    client: OkHttpClient,
    nowMillis: () -> Long,
): String? {
    return try {
        val registerClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(DOUYIN_TTWID_REGISTER_URL)
            .header("User-Agent", DOUYIN_UA)
            .header("Referer", DOUYIN_REFERER)
            .post(DOUYIN_TTWID_REGISTER_BODY.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        registerClient.newCall(request).execute().use { response ->
            val ttwid = DouyinSession.observeSetCookie(response.headers("Set-Cookie"), nowMillis())
            if (ttwid == null && !response.isSuccessful) {
                AppLog.w(DOUYIN_LOG_TAG, "注册匿名 ttwid 返回 HTTP ${response.code}，降级继续请求")
            }
            ttwid
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(DOUYIN_LOG_TAG, "注册匿名 ttwid 失败，降级继续请求：${e.message}")
        null
    }
}

internal fun ensureDouyinTtwid(
    client: OkHttpClient,
    nowMillis: () -> Long = System::currentTimeMillis,
    forceRefresh: Boolean = false,
): String? {
    if (!forceRefresh) {
        DouyinSession.ttwid(nowMillis())?.let { return it }
    }
    return synchronized(ttwidRegisterLock) {
        if (!forceRefresh) {
            DouyinSession.ttwid(nowMillis())?.let { return@synchronized it }
        }
        registerDouyinTtwidLocked(client, nowMillis)
    }
}

internal class DouyinRoomEndpoint(
    val url: String,
    val parse: (String) -> DouyinRoom?,
)

internal fun douyinEndpointOf(roomId: String): DouyinRoomEndpoint? = when {
    roomId.startsWith(DOUYIN_PREFIX_ROOM) -> DouyinRoomEndpoint(
        "$DOUYIN_REFLOW_BASE/webcast/room/reflow/info/" +
            "?room_id=${roomId.substringAfter(':')}&app_id=$DOUYIN_APP_ID&live_id=1",
        ::parseReflowRoom,
    )

    roomId.startsWith(DOUYIN_PREFIX_WEB) -> DouyinRoomEndpoint(
        "$DOUYIN_LIVE_BASE/${roomId.substringAfter(':')}",
        ::parseSsrRoom,
    )

    else -> null
}

internal fun douyinGetText(
    client: OkHttpClient,
    url: String,
    nowMillis: () -> Long = System::currentTimeMillis,
    cookieProvider: () -> String? = ::defaultDouyinUserCookie,
    forceRefreshTtwid: Boolean = false,
): String {
    val userCookie = cookieProvider()?.trim()?.takeIf { it.isNotEmpty() }
    val ttwid = if (cookieContainsTtwid(userCookie)) {
        null
    } else {
        ensureDouyinTtwid(client, nowMillis, forceRefresh = forceRefreshTtwid)
    }
    val cookieHeader = buildDouyinCookieHeader(userCookie, ttwid)

    val request = Request.Builder()
        .url(url)
        .header("User-Agent", DOUYIN_UA)
        .header("Referer", DOUYIN_REFERER)
        .apply {
            if (cookieHeader != null) header("Cookie", cookieHeader)
        }
        .build()

    client.newCall(request).execute().use { response ->
        DouyinSession.observeSetCookie(response.headers("Set-Cookie"), nowMillis())

        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) throw HttpStatusException(response.code, url)
        if (body.isEmpty()) throw DouyinBlockedException("抖音返回 HTTP 200 但 body 为空：$url")
        return body
    }
}

internal fun douyinRedirectLocation(client: OkHttpClient, url: String): String? = try {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", DOUYIN_UA)
        .build()

    client.newBuilder().followRedirects(false).build().newCall(request).execute().use { response ->
        response.header("Location")
    }
} catch (e: Exception) {
    AppLog.w(DOUYIN_LOG_TAG, "跟分享短链 $url 的跳转失败：${e.message}", e)
    null
}

internal fun douyinLandingHtml(client: OkHttpClient, url: String): String? = try {
    douyinGetText(client, url)
} catch (e: Exception) {
    AppLog.w(DOUYIN_LOG_TAG, "取分享落地页 $url 失败：${e.message}", e)
    null
}

internal suspend fun loadDouyinRoom(
    client: OkHttpClient,
    roomId: String,
    forStream: Boolean = false,
    nowMillis: () -> Long = System::currentTimeMillis,
    cookieProvider: () -> String? = ::defaultDouyinUserCookie,
): DouyinRoom? = withContext(Dispatchers.IO) {
    DouyinRoomCache.lookup(roomId, nowMillis(), forStream = forStream)?.let {
        return@withContext it
    }

    val endpoint = douyinEndpointOf(roomId) ?: run {
        AppLog.w(DOUYIN_LOG_TAG, "房间号缺少前缀（$roomId），无法判断该打哪个端点")
        return@withContext null
    }

    val userCookie = cookieProvider()?.trim()?.takeIf { it.isNotEmpty() }
    var room = endpoint.parse(
        douyinGetText(client, endpoint.url, nowMillis = nowMillis, cookieProvider = { userCookie }),
    ) ?: return@withContext null

    // 1. 匿名 `_hd` 720p 降级桶自愈（仅无用户登录 Cookie 时生效，带 60s 冷却）
    if (userCookie == null && isDouyinHdDowngradeBucket(room)) {
        if (DouyinTtwidRefreshCooldown.tryAcquire(nowMillis())) {
            val upgraded = tryRefreshFromHdBucket(client, endpoint, room, nowMillis)
            if (upgraded != null) {
                AppLog.i(DOUYIN_LOG_TAG, "房间 $roomId 命中匿名 _hd 720p 降级桶，刷新 ttwid 重试后画质已升级")
                room = upgraded
            }
        }
    }

    // 2. SSR → reflow/info 补全：已拿到开播 19 位 roomId 但缺有效 stream_data 或缺原画时补调一次
    if (roomId.startsWith(DOUYIN_PREFIX_WEB) && needsReflowSupplement(room)) {
        room = supplementRoomFromReflow(client, roomId, room, nowMillis, userCookie)
    }

    DouyinRoomCache.store(roomId, room, nowMillis())
    room
}

private fun tryRefreshFromHdBucket(
    client: OkHttpClient,
    endpoint: DouyinRoomEndpoint,
    before: DouyinRoom,
    nowMillis: () -> Long,
): DouyinRoom? = try {
    val refreshedTtwid = registerDouyinTtwid(client, nowMillis)
    if (refreshedTtwid == null) {
        null
    } else {
        val retried = endpoint.parse(
            douyinGetText(
                client,
                endpoint.url,
                nowMillis = nowMillis,
                cookieProvider = { null },
                forceRefreshTtwid = false,
            ),
        )
        if (retried != null && isDouyinQualityUpgrade(before, retried)) retried else null
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    AppLog.w(DOUYIN_LOG_TAG, "匿名 _hd 降级桶刷新 ttwid 重试失败，保留原结果：${e.message}")
    null
}

private fun supplementRoomFromReflow(
    client: OkHttpClient,
    webRoomId: String,
    ssrRoom: DouyinRoom,
    nowMillis: () -> Long,
    userCookie: String?,
): DouyinRoom {
    val rid19 = ssrRoom.roomId ?: return ssrRoom
    val reflowEndpoint = douyinEndpointOf(DOUYIN_PREFIX_ROOM + rid19) ?: return ssrRoom
    return try {
        val reflowRoom = reflowEndpoint.parse(
            douyinGetText(
                client,
                reflowEndpoint.url,
                nowMillis = nowMillis,
                cookieProvider = { userCookie },
            ),
        )
        if (reflowRoom != null && reflowRoom.isLiving) {
            val merged = mergeDouyinRooms(ssrRoom, reflowRoom)
            if (merged.source == DouyinRoomSourceKind.MERGED) {
                AppLog.i(
                    DOUYIN_LOG_TAG,
                    "房间 $webRoomId SSR 缺完整原画流，已补调 reflow/info(room_id=$rid19) 合并 " +
                        "${merged.streamCandidates.size} 条 stream_data 候选",
                )
            }
            merged
        } else {
            ssrRoom
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(DOUYIN_LOG_TAG, "房间 $webRoomId 补调 reflow/info 失败，保留 SSR 结果：${e.message}")
        ssrRoom
    }
}

internal fun douyinRoomId19FromPrefix(roomId: String): String? {
    if (!roomId.startsWith(DOUYIN_PREFIX_ROOM)) return null
    if (normalizeDouyinRoomId(roomId) != roomId) return null
    return roomId.substringAfter(':')
}

internal suspend fun douyinRoomId19(client: OkHttpClient, roomId: String): String? {
    douyinRoomId19FromPrefix(roomId)?.let { return it }
    if (!roomId.startsWith(DOUYIN_PREFIX_WEB)) return null

    val room = loadDouyinRoom(client, roomId)
        ?: throw IOException("抖音房间页解析失败：$roomId（解析不出来不等于下播，也不等于房间号无效）")

    return room.roomId
        ?: throw IOException("抖音房间页里没有 id_str（房间 $roomId）：拿不到 19 位 room_id 就连不上弹幕")
}
