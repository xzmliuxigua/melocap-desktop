package com.liverec.desktop.platform.douyin

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.HttpStatusException
import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

internal const val DOUYIN_LOG_TAG = "Douyin"
internal const val DOUYIN_APP_ID = "1128"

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

internal fun douyinGetText(client: OkHttpClient, url: String): String {
    val userCookie = Credentials.cookieFor(PlatformId.DOUYIN)?.trim()?.takeIf { it.isNotEmpty() }
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", DOUYIN_UA)
        .apply {
            if (userCookie != null) header("Cookie", userCookie)
        }
        .build()

    client.newCall(request).execute().use { response ->
        DouyinSession.observeSetCookie(response.headers("Set-Cookie"), System.currentTimeMillis())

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
): DouyinRoom? = withContext(Dispatchers.IO) {
    DouyinRoomCache.lookup(roomId, System.currentTimeMillis(), forStream = forStream)?.let {
        return@withContext it
    }

        val endpoint = douyinEndpointOf(roomId) ?: run {
            AppLog.w(DOUYIN_LOG_TAG, "房间号缺少前缀（$roomId），无法判断该打哪个端点")
            return@withContext null
        }

        val room = endpoint.parse(douyinGetText(client, endpoint.url))
        if (room != null) DouyinRoomCache.store(roomId, room, System.currentTimeMillis())
        room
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
