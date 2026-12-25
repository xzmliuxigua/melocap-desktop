package com.liverec.desktop.ui.components

import com.liverec.desktop.data.Credentials
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformAuthRegistry
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.screens.localizeQualityLabel

/**
 * 当前支持登录解锁更高画质的平台集合（由 [PlatformAuthRegistry] 统一派生）。
 * 未登录时这些平台可能对高画质（原画/蓝光/2K/4K 等）降档限流。
 */
internal val LOGIN_SUPPORTED_PLATFORMS: Set<PlatformId>
    get() = PlatformAuthRegistry.qualityUnlockPlatforms

/**
 * 未登录时会被平台硬封在 4M 蓝光档位（rank = 50）的平台集合。
 * 自动档仅拿到 <= 50 时也应提示用户登录解锁更高画质。
 */
private val ANONYMOUS_BLUERAY_CAPPED_PLATFORMS: Set<PlatformId> = setOf(
    PlatformId.DOUYU,
)

private const val QUALITY_RANK_DOLBY = 90
private const val QUALITY_RANK_HDR = 85
private const val QUALITY_RANK_4K = 80
private const val QUALITY_RANK_2K = 70
private const val QUALITY_RANK_ORIGIN = 60
private const val QUALITY_RANK_BLUERAY_HIGH = 55
private const val QUALITY_RANK_BLUERAY = 50
private const val QUALITY_RANK_UHD = 40
private const val QUALITY_RANK_HD = 30
private const val QUALITY_RANK_SD = 20
private const val QUALITY_RANK_SMOOTH = 10

internal fun qualityLabelTierRank(label: String): Int {
    val s = label.trim().lowercase()
    if (s.isEmpty()) return -1
    val isBlueRay = "蓝光" in s || "藍光" in s || "bluray" in s || "blue_ray" in s
    val isHighBitrateBlueRay = isBlueRay && (
        "20m" in s || "10m" in s || "8m" in s || "质臻" in s || "質臻" in s
    )
    return when {
        "杜比" in s || "dolby" in s -> QUALITY_RANK_DOLBY
        "hdr" in s || "真彩" in s -> QUALITY_RANK_HDR
        "4k" in s || "2160" in s -> QUALITY_RANK_4K
        "2k" in s || "1440" in s || "wqhd" in s -> QUALITY_RANK_2K
        "原画" in s || "原畫" in s || "origin" in s || "source" in s -> QUALITY_RANK_ORIGIN
        isHighBitrateBlueRay -> QUALITY_RANK_BLUERAY_HIGH
        "20m" in s -> QUALITY_RANK_ORIGIN
        isBlueRay || "1080" in s || "fhd" in s || "质臻" in s || "質臻" in s ->
            QUALITY_RANK_BLUERAY
        "超清" in s || "uhd" in s || "720" in s -> QUALITY_RANK_UHD
        "高清" in s || "540" in s || s == "hd" -> QUALITY_RANK_HD
        "标清" in s || "標清" in s || "480" in s || s == "sd" -> QUALITY_RANK_SD
        "流畅" in s || "流暢" in s || "360" in s || "smooth" in s || s == "ld" -> QUALITY_RANK_SMOOTH
        else -> -1
    }
}

internal fun shouldSuggestLoginForDowngrade(
    platform: PlatformId?,
    hasLoginCookie: Boolean,
    requested: Int,
    requestedLabel: String,
    achievedLabel: String,
): Boolean {
    if (platform == null || platform !in LOGIN_SUPPORTED_PLATFORMS || hasLoginCookie) return false
    val achievedRank = qualityLabelTierRank(achievedLabel)
    val autoLowCap = if (platform in ANONYMOUS_BLUERAY_CAPPED_PLATFORMS) {
        QUALITY_RANK_BLUERAY
    } else {
        QUALITY_RANK_UHD
    }
    if (requested == QUALITY_AUTO) {
        return achievedRank in 1..autoLowCap
    }
    if (achievedLabel == requestedLabel) return false
    val requestedRank = qualityLabelTierRank(requestedLabel)
    return if (requestedRank > 0 && achievedRank > 0) {
        achievedRank < requestedRank
    } else {
        achievedRank in 1..autoLowCap
    }
}

/**
 * 「这个房间**现在**到底给到哪一档」。
 *
 * 平台是**按房间、按档位现算**的，一个只推一路 360p 的直播间，
 * 就算你是大会员也拿不到原画。在这之前，这个问题的唯一答案途径是
 * 「录一整场，然后去看显示第几档」—— 一次几分钟到几小时的反馈环。
 * 这个类型就是把它压成一次点击。
 */
internal sealed interface QualityProbe {

    /**
     * 问成了。
     *
     * [achievedLabel] 为 null 表示平台**没回报档位** —— 这跟「拿到了某档」
     * 和「没拿到」都不同，必须如实说成「不知道」，不能默认成成功。
     */
    data class Ok(val achievedLabel: String?) : QualityProbe

    /**
     * 房间没在播。
     *
     * 单独一个状态而不是并进 [Failed]：它不是故障，是**时机不对**。
     * 混进去的话，用户会以为自己哪里配错了，而正确做法是等开播。
     */
    data object Offline : QualityProbe

    /** 没问成。**不代表设置有问题。** */
    data class Failed(val reason: String) : QualityProbe
}

/**
 * 问一次平台：这个房间现在给什么档。
 *
 * ## 为什么要先 [LivePlatform.checkLive]
 *
 * 直接调 [LivePlatform.resolveStream] 也能测，但没在播时它抛的异常和
 * 「开播了但没有可录的格式」是**同一个异常、同一句话**。
 * 那样界面就只能说「没测成」，而用户没法判断该等一会儿还是该去改设置。
 */
internal suspend fun probeQuality(
    live: LivePlatform,
    roomId: String,
    quality: Int,
): QualityProbe {
    // checkLive 自己也可能因为断网/超时抛出来，那不是 LiveState 能表达的
    val state = try {
        live.checkLive(roomId)
    } catch (e: Exception) {
        return QualityProbe.Failed(e.message ?: e.javaClass.simpleName)
    }

    return when (state) {
        is LiveState.Living -> try {
            // 0 是「自动」的哨兵值，不是合法档位。传下去会让平台按 qn=0 请求，
            // 所以和取流链路一样在这里换掉
            val info = live.resolveStream(roomId, quality.takeIf { it != QUALITY_AUTO })
            QualityProbe.Ok(info.qualityLabel)
        } catch (e: Exception) {
            QualityProbe.Failed(e.message ?: e.javaClass.simpleName)
        }

        LiveState.Offline -> QualityProbe.Offline

        // 限流必须和其它失败分开说：处置方式是「等」，不是「重试」——
        // 越急着重试越糟
        is LiveState.RateLimited -> QualityProbe.Failed("被平台限流了，过一阵再试")

        is LiveState.Unavailable -> QualityProbe.Failed(state.reason)
        is LiveState.Failure -> QualityProbe.Failed(state.reason)
    }
}

/**
 * 探测结果 → 界面文案。
 *
 * 当平台支持登录（如 B站 / 抖音）且当前未配置登录 Cookie，同时实测画质明显低于目标时，
 * 主动提示用户前往系统设置登录账号以解锁更高画质；否则仅如实说明探测到的房间档位事实。
 *
 * @param requested 用户选的档位码（[QUALITY_AUTO] 表示不指定）
 * @param platform 所属平台（用于判断是否支持登录及读取登录状态）
 * @param hasLoginCookie 当前是否已配置该平台的登录 Cookie（默认读取 [Credentials.cookieFor]）
 */
internal fun qualityProbeText(
    requested: Int,
    requestedLabel: String,
    probe: QualityProbe,
    language: AppLanguage = AppLanguage.ZH_CN,
    platform: PlatformId? = null,
    hasLoginCookie: Boolean = platform != null && !Credentials.cookieFor(platform).isNullOrBlank(),
): String {
    val ms = monitorStringsFor(language)
    val locReq = localizeQualityLabel(requestedLabel, ms)
    return when (probe) {
        is QualityProbe.Failed -> {
            val localizedReason = if (probe.reason == "被平台限流了，过一阵再试") {
                I18nCatalog.tr(language, "被平台限流了，过一阵再试")
            } else {
                probe.reason
            }
            I18nCatalog.format(
                language,
                "没测成：{0}。这不代表你的设置有问题，过一会儿再试一次。",
                localizedReason,
            )
        }

        QualityProbe.Offline ->
            I18nCatalog.tr(language, "这个房间现在没在播 —— 等它开播了再测。")

        is QualityProbe.Ok -> {
            val achieved = probe.achievedLabel
            val locAchieved = achieved?.let { localizeQualityLabel(it, ms) }
            val suggestLogin = achieved != null && shouldSuggestLoginForDowngrade(
                platform = platform,
                hasLoginCookie = hasLoginCookie,
                requested = requested,
                requestedLabel = requestedLabel,
                achievedLabel = achieved,
            )
            when {
                // 「不知道」必须说成不知道。默认成成功的话，用户会拿着一个没验证过的
                // 结论去录一整场
                locAchieved == null ->
                    I18nCatalog.tr(language, "测通了，但平台这次没回报画质档位，看不出实际给到哪一档。")

                // 自动档：若支持登录的平台未登录且只给到偏低档位，提示登录解锁更高画质
                requested == QUALITY_AUTO && suggestLogin ->
                    I18nCatalog.format(
                        language,
                        "自动：这个房间目前给到「{0}」。当前未登录，可前往系统设置登录账号以解锁更高画质。",
                        locAchieved,
                    )

                // 选「自动」就没有「你要的那一档」可言，拿到什么都是对的 ——
                // 这时候报「没达到预期」是凭空造一个预期出来
                requested == QUALITY_AUTO ->
                    I18nCatalog.format(
                        language,
                        "自动：这个房间现在给到「{0}」—— 这是它当前愿意给的最高一档。",
                        locAchieved,
                    )

                achieved == requestedLabel ->
                    I18nCatalog.format(language, "已按你选的给到「{0}」。", locAchieved)

                suggestLogin ->
                    I18nCatalog.format(
                        language,
                        "你要「{0}」，这个房间目前只给到「{1}」。当前未登录，可前往系统设置登录账号以解锁更高画质。",
                        locReq,
                        locAchieved,
                    )

                // 已登录或平台不支持登录时：给哪一档由房间公布的那几档决定
                else ->
                    I18nCatalog.format(
                        language,
                        "你要「{0}」，这个房间现在只有「{1}」—— 给哪一档由房间自己公布的那几档决定，跟这里选什么无关。想要更高的话只能换房间，或者接受这一档。",
                        locReq,
                        locAchieved,
                    )
            }
        }
    }
}
