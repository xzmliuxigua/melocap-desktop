package com.liverec.desktop.platform.pocket48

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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * 口袋48（Pocket48）共享缓存：
 * - 在播列表缓存 6 秒：单次 `getLiveList` 即覆盖全团正在直播的所有成员，避免多主播监控请求放大；
 * - 全团成员字典缓存 12 小时：支持直接按中文姓名反查 `userId`，以及离线成员头像/昵称秒级回显。
 */
internal object Pocket48Cache {
    private const val LIVE_LIST_TTL_MILLIS = 6_000L
    private const val STAR_DIR_TTL_MILLIS = 12L * 60 * 60 * 1000L

    private data class LiveListEntry(
        val items: List<Pocket48LiveItem>,
        val fetchedAtMillis: Long,
    )

    private data class StarDirectoryEntry(
        val stars: List<Pocket48Star>,
        val byId: Map<String, Pocket48Star>,
        val fetchedAtMillis: Long,
    )

    @Volatile
    private var liveListEntry: LiveListEntry? = null

    @Volatile
    private var starEntry: StarDirectoryEntry? = null

    internal val liveListMutex = Mutex()
    internal val starDirMutex = Mutex()

    fun freshLiveList(nowMillis: Long): List<Pocket48LiveItem>? {
        val entry = liveListEntry ?: return null
        return if (nowMillis - entry.fetchedAtMillis in 0L until LIVE_LIST_TTL_MILLIS) entry.items else null
    }

    fun updateLiveList(items: List<Pocket48LiveItem>, nowMillis: Long) {
        liveListEntry = LiveListEntry(items = items, fetchedAtMillis = nowMillis)
    }

    fun freshStars(nowMillis: Long): List<Pocket48Star>? {
        val entry = starEntry ?: return null
        return if (nowMillis - entry.fetchedAtMillis in 0L until STAR_DIR_TTL_MILLIS) entry.stars else null
    }

    fun starOf(userId: String, nowMillis: Long): Pocket48Star? {
        val entry = starEntry ?: return null
        return if (nowMillis - entry.fetchedAtMillis in 0L until STAR_DIR_TTL_MILLIS) entry.byId[userId] else null
    }

    fun updateStars(stars: List<Pocket48Star>, nowMillis: Long) {
        starEntry = StarDirectoryEntry(
            stars = stars,
            byId = stars.associateBy { it.userId },
            fetchedAtMillis = nowMillis,
        )
    }

    fun clear() {
        liveListEntry = null
        starEntry = null
    }
}

/**
 * 口袋48（SNH48 / GNZ48 / BEJ48 / CKG48 / CGT48）免登录直播监控与取流实现。
 */
class Pocket48Platform(
    private val client: OkHttpClient = Http.client,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : LivePlatform {

    override val id: PlatformId = PlatformId.POCKET48

    override val qualityOptions: List<QualityOption> =
        listOf(QualityOption(QUALITY_AUTO, "自动（最高可用）")) + POCKET48_QUALITY_LADDER

    override suspend fun normalizeRoomId(input: String): String? = withContext(Dispatchers.IO) {
        val ref = parsePocket48InputRef(input) ?: return@withContext null
        when (ref) {
            is Pocket48InputRef.MemberUserId -> {
                // 4~12 位纯数字 userId 直接规范透传（避免全团目录缓存过期/缺新成员或离线时阻断既有主播开录）
                if (ref.userId.length >= 4) return@withContext ref.userId
                val star = runCatchingNoCancel { fetchStarDirectory() }?.firstOrNull { it.userId == ref.userId }
                if (star != null) return@withContext star.userId
                val liveHit = runCatchingNoCancel { fetchActiveLiveList(forceRefresh = false) }
                    ?.firstOrNull { it.userId == ref.userId }
                if (liveHit != null) return@withContext liveHit.userId
                val recordHit = runCatchingNoCancel { fetchMemberHistory(ref.userId) }
                    ?.firstOrNull { it.userId == ref.userId }
                recordHit?.userId
            }
            is Pocket48InputRef.LiveId -> {
                val detail = runCatchingNoCancel { fetchLiveDetail(ref.liveId) }
                detail?.userId?.also {
                    AppLog.i(TAG, "口袋48 分享/场次 ID ${ref.liveId} 已解析为成员 userId=$it")
                }
            }
            is Pocket48InputRef.MemberName -> {
                val stars = runCatchingNoCancel { fetchStarDirectory() } ?: return@withContext null
                matchPocket48StarByName(stars, ref.query)?.userId?.also {
                    AppLog.i(TAG, "口袋48 成员名「${ref.query}」已解析为 userId=$it")
                }
            }
        }
    }

    override suspend fun checkLive(roomId: String): LiveState = withContext(Dispatchers.IO) {
        val cleanId = roomId.trim()
        if (cleanId.isEmpty()) return@withContext LiveState.Unavailable("口袋48 成员 ID 为空")
        try {
            val lives = fetchActiveLiveList(forceRefresh = false)
            val hit = lives.firstOrNull { it.userId == cleanId && !it.review }
            if (hit != null) {
                LiveState.Living(
                    liveStartAtMillis = hit.ctimeMillis,
                    liveSessionId = hit.liveId.takeIf { it.isNotBlank() },
                )
            } else {
                LiveState.Offline
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 429) LiveState.RateLimited() else LiveState.Failure("HTTP ${e.code}", e)
        } catch (e: IOException) {
            LiveState.Failure("网络异常：${e.message}", e)
        } catch (e: Exception) {
            LiveState.Failure("查询口袋48 状态失败：${e.message}", e)
        }
    }

    override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo = withContext(Dispatchers.IO) {
        val cleanId = roomId.trim()
        var hit = fetchActiveLiveList(forceRefresh = false).firstOrNull { it.userId == cleanId && !it.review }
        if (hit == null) {
            hit = fetchActiveLiveList(forceRefresh = true).firstOrNull { it.userId == cleanId && !it.review }
        }
        val activeLive = hit ?: throw StreamNotAvailableException("口袋48 成员 $cleanId 当前未开播")

        val detail = fetchLiveDetail(activeLive.liveId)
            ?: throw IOException("获取口袋48 直播详情失败（liveId=${activeLive.liveId}）")
        if (detail.review) {
            throw StreamNotAvailableException("口袋48 场次 ${activeLive.liveId} 已转为回放")
        }
        val streamUrl = detail.playStreamPath?.takeIf { it.isNotBlank() }
            ?: throw StreamNotAvailableException("口袋48 场次 ${activeLive.liveId} 尚未返回可用流地址")

        val format = resolvePocket48StreamFormat(streamUrl)
        val headers = if (format == StreamFormat.RTMP) {
            emptyMap()
        } else {
            mapOf("User-Agent" to POCKET48_UA)
        }
        AppLog.i(TAG, "口袋48 取流成功：userId=$cleanId liveId=${activeLive.liveId} format=$format")

        StreamInfo(
            url = streamUrl,
            format = format,
            headers = headers,
            qualityLabel = "原画",
            roomTitle = detail.title ?: activeLive.title,
            anchorName = detail.userName ?: activeLive.nickname,
        )
    }

    override suspend fun roomInfo(roomId: String): RoomInfo? = withContext(Dispatchers.IO) {
        val cleanId = roomId.trim()
        if (cleanId.isEmpty()) return@withContext null

        val liveHit = runCatchingNoCancel { fetchActiveLiveList(forceRefresh = false) }
            ?.firstOrNull { it.userId == cleanId }
        val star = Pocket48Cache.starOf(cleanId, nowMillis())
            ?: runCatchingNoCancel { fetchStarDirectory() }?.firstOrNull { it.userId == cleanId }

        if (liveHit != null || star != null) {
            return@withContext RoomInfo(
                title = liveHit?.title,
                anchorName = liveHit?.nickname ?: star?.displayAnchorName,
                avatarUrl = liveHit?.avatarUrl ?: star?.avatarUrl,
            )
        }

        val recent = runCatchingNoCancel { fetchMemberHistory(cleanId) }
            ?.firstOrNull { it.userId == cleanId }
            ?: return@withContext null
        RoomInfo(
            title = recent.title,
            anchorName = recent.nickname,
            avatarUrl = recent.avatarUrl,
        )
    }

    private suspend fun fetchActiveLiveList(forceRefresh: Boolean): List<Pocket48LiveItem> {
        val now = nowMillis()
        if (!forceRefresh) {
            Pocket48Cache.freshLiveList(now)?.let { return it }
        }
        return Pocket48Cache.liveListMutex.withLock {
            if (!forceRefresh) {
                Pocket48Cache.freshLiveList(nowMillis())?.let { return@withLock it }
            }
            val body = JSONObject()
                .put("debug", true)
                .put("next", "0")
                .put("record", false)
                .put("groupId", 0)
                .put("teamId", 0)
                .toString()
            val text = postJson("$POCKET48_API_BASE$POCKET48_LIVE_LIST_PATH", body)
            val parsed = parsePocket48LiveList(text)
                ?: throw IOException("口袋48 直播列表响应异常：${text.take(120)}")
            Pocket48Cache.updateLiveList(parsed, nowMillis())
            parsed
        }
    }

    private fun fetchMemberHistory(userId: String): List<Pocket48LiveItem> {
        val numericUid = userId.toLongOrNull() ?: return emptyList()
        val body = JSONObject()
            .put("debug", true)
            .put("next", "0")
            .put("record", true)
            .put("userId", numericUid)
            .toString()
        val text = postJson("$POCKET48_API_BASE$POCKET48_LIVE_LIST_PATH", body)
        return parsePocket48LiveList(text).orEmpty()
    }

    private fun fetchLiveDetail(liveId: String): Pocket48LiveDetail? {
        val body = JSONObject().put("liveId", liveId).toString()
        val text = postJson("$POCKET48_API_BASE$POCKET48_LIVE_ONE_PATH", body)
        return parsePocket48LiveDetail(text)
    }

    private suspend fun fetchStarDirectory(): List<Pocket48Star> {
        Pocket48Cache.freshStars(nowMillis())?.let { return it }
        return Pocket48Cache.starDirMutex.withLock {
            Pocket48Cache.freshStars(nowMillis())?.let { return@withLock it }
            val text = postJson("$POCKET48_API_BASE$POCKET48_STAR_DIR_PATH", "{}")
            val parsed = parsePocket48StarDirectory(text)
                ?: throw IOException("口袋48 成员目录响应异常：${text.take(120)}")
            Pocket48Cache.updateStars(parsed, nowMillis())
            parsed
        }
    }

    private fun postJson(url: String, jsonBody: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", POCKET48_UA)
            .header("appInfo", POCKET48_APP_INFO)
            .header("Accept", "*/*")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code, url)
            return response.body?.string().orEmpty()
        }
    }

    private inline fun <T> runCatchingNoCancel(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "口袋48 辅助请求失败：${e.message}")
        null
    }

    private companion object {
        const val TAG = "Pocket48"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
