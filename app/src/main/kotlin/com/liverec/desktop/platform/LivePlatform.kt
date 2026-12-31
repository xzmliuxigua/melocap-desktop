package com.liverec.desktop.platform

import com.liverec.desktop.platform.channels.ChannelsPlatform
import com.liverec.desktop.ui.i18n.MonitorStrings
import java.io.IOException

enum class PlatformId(val displayName: String, val key: String) {
    BILIBILI("B站", "bilibili"),
    HUYA("虎牙", "huya"),
    DOUYU("斗鱼", "douyu"),
    KUAISHOU("快手", "kuaishou"),
    DOUYIN("抖音", "douyin"),
    XIAOHONGSHU("小红书", "xiaohongshu"),
    CHANNELS("视频号", "channels"),
    MISSEVAN("猫耳FM", "missevan"),
    POCKET48("口袋48", "pocket48"),
    ;

    fun localizedName(ms: MonitorStrings): String = ms.platformNames[this] ?: displayName

    fun localizedShortBadge(ms: MonitorStrings): String = ms.platformShortBadges[this] ?: localizedName(ms)

    fun localizedRoomPlaceholder(ms: MonitorStrings): String = ms.platformPlaceholders[this].orEmpty()

    companion object {
        fun fromKey(key: String): PlatformId? = entries.firstOrNull { it.key == key }
    }
}

fun webUrlOf(platform: PlatformId, roomId: String): String = when (platform) {
    PlatformId.BILIBILI -> "https://live.bilibili.com/$roomId"
    PlatformId.DOUYIN -> when {
        roomId.startsWith("web:") -> "https://live.douyin.com/${roomId.removePrefix("web:")}"
        roomId.startsWith("room:") -> "https://webcast.amemv.com/douyin/webcast/reflow/${roomId.removePrefix("room:")}"
        else -> "https://live.douyin.com/$roomId"
    }
    PlatformId.HUYA -> "https://www.huya.com/$roomId"
    PlatformId.DOUYU -> "https://www.douyu.com/$roomId"
    PlatformId.KUAISHOU -> "https://live.kuaishou.com/u/$roomId"
    PlatformId.XIAOHONGSHU -> when {
        roomId.startsWith("http://", ignoreCase = true) || roomId.startsWith("https://", ignoreCase = true) -> roomId
        roomId.contains("xhslink.com", ignoreCase = true) -> "https://$roomId"
        else -> "https://www.xiaohongshu.com/livestream/$roomId"
    }
    PlatformId.CHANNELS -> {
        val decoded = ChannelsPlatform.roomIdToUrl(roomId)
        when {
            decoded.startsWith("http://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true) -> decoded
            roomId.startsWith("http://", ignoreCase = true) || roomId.startsWith("https://", ignoreCase = true) -> roomId
            else -> "https://channels.weixin.qq.com"
        }
    }
    PlatformId.MISSEVAN -> "https://fm.missevan.com/live/$roomId"
    PlatformId.POCKET48 -> "https://h5.48.cn/"
}

enum class StreamFormat { FLV, TS, RTMP }

const val QUALITY_AUTO = -1

data class QualityOption(val code: Int, val label: String)

fun List<QualityOption>.labelOf(code: Int): String =
    firstOrNull { it.code == code }?.label
        ?: firstOrNull { it.code == QUALITY_AUTO }?.label
        ?: "自动"

data class StreamFallback(
    val url: String,
    val format: StreamFormat,
    val headers: Map<String, String> = emptyMap(),
    val label: String? = null,
)

data class StreamInfo(
    val url: String,
    val format: StreamFormat,
    val headers: Map<String, String> = emptyMap(),
    val expiresAtMillis: Long = 0L,
    val qualityLabel: String? = null,
    val roomTitle: String? = null,
    val anchorName: String? = null,
    val fallbacks: List<StreamFallback> = emptyList(),
)

data class RoomInfo(
    val title: String? = null,
    val anchorName: String? = null,
    val avatarUrl: String? = null,
)

sealed interface CredentialCheck {
    data class Valid(val who: String?, val note: String? = null) : CredentialCheck
    data object NotLoggedIn : CredentialCheck
    data object NotSet : CredentialCheck
    data object Unsupported : CredentialCheck
    data class Failed(val reason: String) : CredentialCheck
}

class StreamNotAvailableException(message: String) : IOException(message)
class RoomUnavailableException(message: String) : Exception(message)
class HttpStatusException(val code: Int, url: String) : IOException("HTTP $code @ $url")

sealed interface LiveState {
    data class Living(
        val liveStartAtMillis: Long = 0L,
        val liveSessionId: String? = null,
    ) : LiveState
    data object Offline : LiveState
    data class RateLimited(val retryAfterMillis: Long = 30 * 60 * 1000L) : LiveState
    data class Unavailable(val reason: String) : LiveState
    data class Failure(val reason: String, val cause: Throwable? = null) : LiveState
}

interface LivePlatform {
    val id: PlatformId
    val qualityOptions: List<QualityOption>

    suspend fun normalizeRoomId(input: String): String?
    suspend fun checkLive(roomId: String): LiveState
    suspend fun roomInfo(roomId: String): RoomInfo? = null
    suspend fun resolveStream(roomId: String, quality: Int? = null): StreamInfo
    suspend fun verifyCredential(): CredentialCheck = CredentialCheck.Unsupported

    /**
     * 录制器或监控播放器在实际拉流遇到 403、0 秒断流或节点异常时上报，
     * 平台可据此短时冷却故障 CDN 节点，使后续取流优先切至备用线路。
     */
    fun reportStreamFailure(roomId: String, url: String, reason: String) {}

    /**
     * 录制器或监控播放器在某线路稳定拉流成功后上报，可用于提前解除该节点的临时冷却。
     */
    fun reportStreamSuccess(roomId: String, url: String) {}
}
