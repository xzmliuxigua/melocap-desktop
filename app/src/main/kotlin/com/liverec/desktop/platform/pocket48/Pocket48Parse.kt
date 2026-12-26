package com.liverec.desktop.platform.pocket48

import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.StreamFormat
import org.json.JSONObject

internal const val POCKET48_API_BASE = "https://pocketapi.48.cn"
internal const val POCKET48_SOURCE_BASE = "https://source.48.cn"
internal const val POCKET48_LIVE_LIST_PATH = "/live/api/v1/live/getLiveList"
internal const val POCKET48_LIVE_ONE_PATH = "/live/api/v1/live/getLiveOne"
internal const val POCKET48_STAR_DIR_PATH = "/user/api/v1/client/update/group_team_star"

internal const val POCKET48_UA = "PocketFans201807/7.1.0 (iPhone; iOS 16.6; Scale/2.00)"
internal const val POCKET48_APP_INFO =
    """{"vendor":"apple","deviceId":"F2BA149C-06DB-9843-31DE-36BF375E36F2","appVersion":"7.1.0","appBuild":"23051902","osVersion":"16.6.0","osType":"ios","deviceName":"iPhone XR","os":"ios"}"""

internal val POCKET48_QUALITY_LADDER: List<QualityOption> = listOf(
    QualityOption(0, "原画"),
)

internal sealed interface Pocket48InputRef {
    data class MemberUserId(val userId: String) : Pocket48InputRef
    data class LiveId(val liveId: String) : Pocket48InputRef
    data class MemberName(val query: String) : Pocket48InputRef
}

private val POCKET48_URL_REGEX = Regex(
    """(?:https?://)?(?:[a-z0-9-]+\.)?48\.cn(?:/[^\s"'<>()\[\],;!，。！？、）】]*)?""",
    RegexOption.IGNORE_CASE,
)
private val QUERY_USER_ID_REGEX = Regex("""(?:[?&])(?:userId|memberId|starId)=(\d{1,12})(?:[&#]|$)""", RegexOption.IGNORE_CASE)
private val QUERY_LIVE_ID_REGEX = Regex("""(?:[?&])(?:liveId|id)=(\d{15,22})(?:[&#]|$)""", RegexOption.IGNORE_CASE)
private val PATH_LIVE_ID_REGEX = Regex("""/(\d{15,22})(?:[/?#]|$)""")
private val PATH_USER_ID_REGEX = Regex("""/(?:member|user|star)/(\d{1,12})(?:[/?#]|$)""", RegexOption.IGNORE_CASE)
private val GROUP_PREFIX_REGEX = Regex("""^(?:SNH48|GNZ48|BEJ48|CKG48|CGT48|SHY48|IDFT|SNH48\s*GROUP)[-_\s·•]+""", RegexOption.IGNORE_CASE)

/**
 * 解析口袋48 房间输入：
 * - 1~12 位纯数字 → 成员 `userId`（如 `173539393`）
 * - 15~22 位纯数字 → 单场直播 `liveId`（后续反查所属成员 `userId`）
 * - `48.cn` 分享链接 / 含链接文案 → 提取 `userId` 或 `liveId`
 * - 成员姓名 / 队名+姓名（如 `国嘉睿`、`SNH48-国嘉睿`）→ 交全团目录反查 `userId`
 */
internal fun parsePocket48InputRef(input: String): Pocket48InputRef? {
    val text = input.trim()
    if (text.isEmpty()) return null

    if (text.all { it in '0'..'9' }) {
        return when (text.length) {
            in 1..12 -> Pocket48InputRef.MemberUserId(text)
            in 15..22 -> Pocket48InputRef.LiveId(text)
            else -> null
        }
    }

    val matchedUrl = POCKET48_URL_REGEX.find(text)?.value
    if (matchedUrl != null) {
        QUERY_USER_ID_REGEX.find(matchedUrl)?.groupValues?.get(1)?.let {
            return Pocket48InputRef.MemberUserId(it)
        }
        QUERY_LIVE_ID_REGEX.find(matchedUrl)?.groupValues?.get(1)?.let {
            return Pocket48InputRef.LiveId(it)
        }
        PATH_USER_ID_REGEX.find(matchedUrl)?.groupValues?.get(1)?.let {
            return Pocket48InputRef.MemberUserId(it)
        }
        PATH_LIVE_ID_REGEX.find(matchedUrl)?.groupValues?.get(1)?.let {
            return Pocket48InputRef.LiveId(it)
        }
        return null
    }

    if (text.contains("://") || text.contains('/')) return null
    if (text.length > 32) return null
    return Pocket48InputRef.MemberName(text)
}

internal fun normalizePocket48ResourceUrl(raw: String?): String? {
    val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        return clean
    }
    return if (clean.startsWith("/")) "$POCKET48_SOURCE_BASE$clean" else "$POCKET48_SOURCE_BASE/$clean"
}

internal data class Pocket48Star(
    val userId: String,
    val realName: String,
    val wbName: String,
    val groupName: String,
    val teamName: String,
    val avatarUrl: String?,
    val active: Boolean = true,
) {
    val displayAnchorName: String
        get() = wbName.takeIf { it.isNotBlank() }
            ?: if (groupName.isNotBlank() && realName.isNotBlank()) "$groupName-$realName" else realName.ifBlank { userId }
}

internal fun parsePocket48StarDirectory(text: String): List<Pocket48Star>? {
    val json = parseJsonOrNull(text) ?: return null
    if (json.optInt("status", -1) != 200) return null
    val content = json.optJSONObject("content") ?: return null
    val arr = content.optJSONArray("starInfo") ?: return emptyList()
    val out = ArrayList<Pocket48Star>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val uid = item.optString("userId").trim().takeIf { it.isNotEmpty() && it != "0" } ?: continue
        val realName = item.optString("realName").trim()
        val wbName = item.optString("wbName").trim()
        val groupName = item.optString("groupName").trim()
        val teamName = item.optString("teamName").trim()
        val avatar = normalizePocket48ResourceUrl(item.optString("avatar"))
        val active = item.optInt("status", 1) == 1 && !teamName.contains("毕业")
        out += Pocket48Star(
            userId = uid,
            realName = realName,
            wbName = wbName,
            groupName = groupName,
            teamName = teamName,
            avatarUrl = avatar,
            active = active,
        )
    }
    return out
}

internal fun matchPocket48StarByName(stars: List<Pocket48Star>, query: String): Pocket48Star? {
    val clean = query.trim()
    if (clean.isEmpty() || stars.isEmpty()) return null
    val stripped = GROUP_PREFIX_REGEX.replace(clean, "").trim()

    fun preferActive(candidates: List<Pocket48Star>): Pocket48Star? =
        candidates.firstOrNull { it.active } ?: candidates.firstOrNull()

    // 1. 精确匹配真实姓名、微博艺名或「分团-姓名」
    val exact = stars.filter { s ->
        s.realName.equals(clean, ignoreCase = true) ||
            s.wbName.equals(clean, ignoreCase = true) ||
            "${s.groupName}-${s.realName}".equals(clean, ignoreCase = true) ||
            (stripped.isNotEmpty() && s.realName.equals(stripped, ignoreCase = true))
    }
    preferActive(exact)?.let { return it }

    // 2. 唯一包含匹配（防止短单字误命中多名成员）
    if (stripped.length >= 2) {
        val partial = stars.filter { s ->
            s.realName.contains(stripped, ignoreCase = true) ||
                s.wbName.contains(clean, ignoreCase = true)
        }
        val activePartial = partial.filter { it.active }
        if (activePartial.size == 1) return activePartial.single()
        if (partial.size == 1) return partial.single()
    }
    return null
}

internal data class Pocket48LiveItem(
    val liveId: String,
    val userId: String,
    val nickname: String?,
    val title: String?,
    val avatarUrl: String?,
    val coverUrl: String?,
    val liveType: Int,
    val liveMode: Int,
    val review: Boolean,
    val ctimeMillis: Long,
)

internal fun parsePocket48LiveList(text: String): List<Pocket48LiveItem>? {
    val json = parseJsonOrNull(text) ?: return null
    if (json.optInt("status", -1) != 200) return null
    val content = json.optJSONObject("content") ?: return null
    val arr = content.optJSONArray("liveList") ?: return emptyList()
    val out = ArrayList<Pocket48LiveItem>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val liveId = item.optString("liveId").trim().takeIf { it.isNotEmpty() } ?: continue
        val userInfo = item.optJSONObject("userInfo")
        val userId = userInfo?.optString("userId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.optString("userId").trim().takeIf { it.isNotEmpty() }
            ?: continue
        val nickname = userInfo?.optString("nickname")?.trim()?.takeIf { it.isNotEmpty() }
        val avatar = normalizePocket48ResourceUrl(userInfo?.optString("avatar"))
        val cover = normalizePocket48ResourceUrl(item.optString("coverPath"))
        val title = item.optString("title").trim().takeIf { it.isNotEmpty() }
        val ctime = item.optString("ctime").trim().toLongOrNull() ?: item.optLong("ctime", 0L)
        out += Pocket48LiveItem(
            liveId = liveId,
            userId = userId,
            nickname = nickname,
            title = title,
            avatarUrl = avatar,
            coverUrl = cover,
            liveType = item.optInt("liveType", 1),
            liveMode = item.optInt("liveMode", 0),
            review = item.optBoolean("review", false),
            ctimeMillis = ctime.coerceAtLeast(0L),
        )
    }
    return out
}

internal data class Pocket48LiveDetail(
    val liveId: String,
    val userId: String?,
    val userName: String?,
    val avatarUrl: String?,
    val title: String?,
    val playStreamPath: String?,
    val roomId: String?,
    val liveType: Int,
    val review: Boolean,
)

internal fun parsePocket48LiveDetail(text: String): Pocket48LiveDetail? {
    val json = parseJsonOrNull(text) ?: return null
    if (json.optInt("status", -1) != 200) return null
    val content = json.optJSONObject("content") ?: return null
    val liveId = content.optString("liveId").trim().takeIf { it.isNotEmpty() } ?: return null
    val user = content.optJSONObject("user")
    val stream = content.optString("playStreamPath").trim().takeIf { it.isNotEmpty() }
        ?: content.optString("mergeStreamUrl").trim().takeIf { it.isNotEmpty() }
    return Pocket48LiveDetail(
        liveId = liveId,
        userId = user?.optString("userId")?.trim()?.takeIf { it.isNotEmpty() },
        userName = user?.optString("userName")?.trim()?.takeIf { it.isNotEmpty() },
        avatarUrl = normalizePocket48ResourceUrl(user?.optString("userAvatar")),
        title = content.optString("title").trim().takeIf { it.isNotEmpty() },
        playStreamPath = stream,
        roomId = content.optString("roomId").trim().takeIf { it.isNotEmpty() },
        liveType = content.optInt("liveType", 1),
        review = content.optBoolean("review", false),
    )
}

internal fun resolvePocket48StreamFormat(streamUrl: String): StreamFormat {
    val lower = streamUrl.trim().lowercase()
    if (lower.startsWith("rtmp://") || lower.startsWith("rtmps://")) return StreamFormat.RTMP
    val withoutQuery = lower.substringBefore('?').substringBefore('#')
    if (withoutQuery.endsWith(".flv")) return StreamFormat.FLV
    return StreamFormat.TS
}

private fun parseJsonOrNull(text: String): JSONObject? =
    try {
        JSONObject(text)
    } catch (_: Exception) {
        null
    }
