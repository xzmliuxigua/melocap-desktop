package com.liverec.desktop.ui.components

import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.screens.localizeQualityLabel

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
 * ## 为什么不归因到「你没登录」
 *
 * 实测确认给哪一档由房间公布的 `accept_qn` 决定。
 * 指使没登录的用户去填凭据，而那个人房间本来就只有超清；
 * 他填完、再测、发现还是超清，于是**从此不再相信**任何一句关于凭据的提示。
 * 归因错了比不归因更糟，所以现在只说探测到的事实。
 *
 * @param requested 用户选的档位码（[QUALITY_AUTO] 表示不指定）
 */
internal fun qualityProbeText(
    requested: Int,
    requestedLabel: String,
    probe: QualityProbe,
    language: AppLanguage = AppLanguage.ZH_CN,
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
            when {
                // 「不知道」必须说成不知道。默认成成功的话，用户会拿着一个没验证过的
                // 结论去录一整场
                locAchieved == null ->
                    I18nCatalog.tr(language, "测通了，但平台这次没回报画质档位，看不出实际给到哪一档。")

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

                // 归因只说这一条：给哪一档是房间公布的那几档决定的，这里选什么都改不了它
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
