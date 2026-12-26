package com.liverec.desktop.ui

import com.liverec.desktop.platform.PlatformId

/**
 * 平台筛选条的纯数据。
 *
 * 逐字移植自移动端 `ui/PlatformFilter.kt`。监控页和录播媒体库共用一份 ——
 * 两个页面各写一遍，就是又要出现「两套实现」。
 */
data class PlatformTab(
    /** `null` = 「全部」那一项。 */
    val platform: PlatformId?,
    val label: String,
    val count: Int,
)

/**
 * 标签的顺序。**固定**，不按计数排 —— 顺序要是跟着计数走，
 * 每录一场标签就换个位置，用户第二次点就点错了。
 */
val PLATFORM_TAB_ORDER: List<PlatformId> = listOf(
    PlatformId.BILIBILI,
    PlatformId.DOUYIN,
    PlatformId.HUYA,
    PlatformId.DOUYU,
    PlatformId.KUAISHOU,
    PlatformId.XIAOHONGSHU,
    PlatformId.CHANNELS,
    PlatformId.MISSEVAN,
    PlatformId.POCKET48,
)

/**
 * 由「每个平台多少个」造出筛选条。
 *
 * - 「全部」永远排第一个，计数是 [totalCount]；
 * - **只有计数 > 0 的平台才出现**：多一个写着 0 的标签只会让人点进去发现是空的；
 * - 传空 map 得到 `[全部 0]`，不是空列表 —— 筛选条本身要一直在。
 *
 * [totalCount] 必填而不是默认取 `counts.values.sum()`：因为**那正是出过错的地方** ——
 * 认不出平台的场次进不了任何一家的计数，而「全部」那一档是原样返回的。
 */
fun platformTabsOf(
    counts: Map<PlatformId, Int>,
    totalCount: Int,
    allLabel: String = "全部",
    platformLabel: (PlatformId) -> String = { it.displayName },
): List<PlatformTab> =
    buildList {
        add(PlatformTab(platform = null, label = allLabel, count = totalCount))
        PLATFORM_TAB_ORDER.forEach { platform ->
            val count = counts[platform] ?: 0
            if (count > 0) add(PlatformTab(platform, platformLabel(platform), count))
        }
    }

/**
 * 筛选态里选中的平台现在还成不成立：不成立就落回「全部」（`null`）。
 *
 * 不这么做的话，用户删掉最后一个抖音录制之后会看到一个
 * **空列表**，而标签栏上「抖音」那一项已经消失了 ——
 * 界面上看不出是「筛没了」还是「东西真的没了」。
 */
fun resolveSelectedPlatform(tabs: List<PlatformTab>, selected: PlatformId?): PlatformId? =
    selected.takeIf { p -> p == null || tabs.any { it.platform == p } }
