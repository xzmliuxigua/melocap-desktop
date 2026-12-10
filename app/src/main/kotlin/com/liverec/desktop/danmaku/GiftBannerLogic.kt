package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.Color
import com.liverec.desktop.platform.PlatformId
import java.math.BigDecimal
import java.util.Locale

data class GiftBannerTierColors(
    val containerBg: Color,
    val accentBg: Color,
    val border: Color,
    val text: Color = Color.White,
    val subText: Color = Color(0xFFE8E8E8),
    val containerBgArgb: Int,
    val accentBgArgb: Int,
    val borderArgb: Int,
)

/** [totalCoin] 为有效付费金瓜子，不把银瓜子或盲盒标价混入金额。 */
data class GiftBannerEntry(
    val key: String,
    val startMillis: Long,
    val endMillis: Long,
    val lastUpdateMillis: Long,
    val user: String,
    val uid: Long,
    val kind: DanmakuKind,
    val giftName: String,
    val count: Int,
    val totalCoin: Long,
    val priceYuan: Double,
    val isSilver: Boolean,
    val guardLevel: Int,
    val iconUrl: String?,
    val blindBoxName: String?,
    val comboId: String?,
    val sourcePlatform: PlatformId?,
)

data class ActiveGiftBanner(val entry: GiftBannerEntry, val enterProgress: Float, val exitProgress: Float)

object GiftBannerLogic {
    const val MAX_VISIBLE = 4
    const val MAX_WIDTH_RATIO = 0.38f
    const val COMBO_MERGE_WINDOW_MS = 4_000L
    const val ENTER_MILLIS = 260L
    const val EXIT_MILLIS = 320L

    private val legacyCount = Regex("""\s+×(\d+)(?:月|天|年)?$""")

    private enum class Tier(val holdMillis: Long, container: Int, accent: Int, border: Int) {
        ROYAL(12_000L, 0xF26D1B2A.toInt(), 0xFFF4BD58.toInt(), 0xFFFFDA85.toInt()),
        CAPTAIN(10_000L, 0xF245266D.toInt(), 0xFFD2AEFA.toInt(), 0xFFF0D594.toInt()),
        GOLD(7_000L, 0xF276421B.toInt(), 0xFFFFB447.toInt(), 0xFFFFCF7B.toInt()),
        PAID(5_000L, 0xF2123D50.toInt(), 0xFF54D8E9.toInt(), 0xFF5CC9DD.toInt()),
        FREE(5_000L, 0xD92B3B4B.toInt(), 0xFFACC2D5.toInt(), 0xFF829BB0.toInt());

        val colors = GiftBannerTierColors(
            containerBg = Color(container),
            accentBg = Color(accent),
            border = Color(border),
            containerBgArgb = container,
            accentBgArgb = accent,
            borderArgb = border,
        )
    }

    private fun tierFor(priceYuan: Double, guardLevel: Int): Tier = when {
        guardLevel in 1..2 || priceYuan >= 1000.0 -> Tier.ROYAL
        guardLevel == 3 || priceYuan >= 198.0 -> Tier.CAPTAIN
        priceYuan >= 50.0 -> Tier.GOLD
        priceYuan > 0.0 -> Tier.PAID
        else -> Tier.FREE
    }

    fun holdMillisFor(priceYuan: Double, guardLevel: Int): Long = tierFor(priceYuan, guardLevel).holdMillis

    fun tierColorsFor(priceYuan: Double, guardLevel: Int, isSilver: Boolean = false): GiftBannerTierColors =
        tierFor(if (isSilver) 0.0 else priceYuan, guardLevel).colors

    fun guardLabel(guardLevel: Int): String? = when (guardLevel) {
        1 -> "总督"
        2 -> "提督"
        3 -> "舰长"
        else -> null
    }

    @Suppress("UNUSED_PARAMETER") // 上舰等级不等于实付价格，金额缺失时不猜价。
    fun formatYuan(priceYuan: Double, isSilver: Boolean = false, guardLevel: Int = 0): String = when {
        !priceYuan.isFinite() -> ""
        priceYuan <= 0.0 -> if (isSilver) "免费" else ""
        // 固定小数点，不受系统 locale 影响，也不丢亚元精度。
        else -> "¥${BigDecimal.valueOf(priceYuan).stripTrailingZeros().toPlainString()}"
    }

    fun buildBanners(items: List<DanmakuItem>, sessionPlatform: PlatformId? = null): List<GiftBannerEntry> =
        groupEvents(items.asSequence().filter { it.isGiftBannerEvent(sessionPlatform) }, sessionPlatform)
            .map { it.entry }

    fun activeBanners(
        banners: List<GiftBannerEntry>,
        nowMillis: Long,
        maxCount: Int = MAX_VISIBLE,
    ): List<ActiveGiftBanner> {
        if (maxCount <= 0) return emptyList()
        return banners.filter { nowMillis >= it.startMillis && nowMillis < it.endMillis }
            .sortedBy { it.startMillis }
            .takeLast(maxCount)
            .map { entry ->
                ActiveGiftBanner(
                    entry = entry,
                    enterProgress = ((nowMillis - entry.startMillis) / ENTER_MILLIS.toFloat()).coerceIn(0f, 1f),
                    exitProgress = (1f - (entry.endMillis - nowMillis) / EXIT_MILLIS.toFloat()).coerceIn(0f, 1f),
                )
            }
    }

    fun sliceBannersForClip(
        items: List<DanmakuItem>,
        clipStartMs: Long,
        clipEndMs: Long,
        sessionPlatform: PlatformId? = null,
        offsetMillis: Long = 0L,
    ): List<DanmakuItem> {
        val effectiveStart = clipStartMs - offsetMillis
        val effectiveEnd = clipEndMs - offsetMillis
        if (effectiveStart >= effectiveEnd) return emptyList()
        val events = items.asSequence().filter { it.atMillis < effectiveEnd && it.isGiftBannerEvent(sessionPlatform) }
        val placements = mutableListOf<Pair<DanmakuItem, Int>>()
        val groups = groupEvents(events, sessionPlatform) { item, index -> placements += item to index }
        return placements.mapNotNull { (item, index) ->
            // 先按原时间计算连击续时，切片外的后续礼物不参与金额或续时。
            val start = maxOf(item.atMillis, effectiveStart)
            val end = minOf(groups[index].entry.endMillis, effectiveEnd)
            if (end <= start) null else item.copy(atMillis = start - effectiveStart, holdMillis = end - start)
        }
    }

    fun iconUrlsOf(items: List<DanmakuItem>, sessionPlatform: PlatformId? = null): List<String> =
        items.asSequence().filter { it.isGiftBannerEvent(sessionPlatform) }
            .mapNotNull { it.giftIconUrl() }.distinct().toList()

    internal data class BannerGroup(val entry: GiftBannerEntry, val eventCount: Int)

    /** 调用方先筛选事件；横幅与打点共用连击规则，事件条数与礼物件数分别保留。 */
    internal fun groupEvents(
        items: Sequence<DanmakuItem>,
        sessionPlatform: PlatformId?,
        onPlacement: ((DanmakuItem, Int) -> Unit)? = null,
    ): List<BannerGroup> {
        val groups = mutableListOf<BannerGroup>()
        val latest = mutableMapOf<ComboKey, Int>()
        for ((index, item) in items.sortedBy { it.atMillis }.withIndex()) {
            val entry = entryFor(item, sessionPlatform, index)
            val comboKey = comboKeyFor(item, entry)
            val prevIndex = comboKey?.let { latest[it] }?.takeIf {
                val prev = groups[it].entry
                item.atMillis <= addNonNegativeSaturated(prev.lastUpdateMillis, COMBO_MERGE_WINDOW_MS) &&
                    item.atMillis < prev.endMillis
            }
            val groupIndex = if (prevIndex != null) {
                val prev = groups[prevIndex]
                groups[prevIndex] = BannerGroup(merge(prev.entry, entry, item.holdMillis > 0L), prev.eventCount + 1)
                prevIndex
            } else {
                groups += BannerGroup(entry, 1)
                groups.lastIndex
            }
            if (comboKey != null) latest[comboKey] = groupIndex
            onPlacement?.invoke(item, groupIndex)
        }
        return groups
    }

    private sealed interface ComboKey {
        data class Explicit(val id: String) : ComboKey
        data class ByGift(val uid: Long, val giftId: Int, val giftName: String) : ComboKey
    }

    private fun comboKeyFor(item: DanmakuItem, entry: GiftBannerEntry): ComboKey? {
        if (item.kind != DanmakuKind.GIFT) return null
        entry.comboId?.let { return ComboKey.Explicit(it) }
        val giftId = item.gift?.giftId?.takeIf { it > 0 } ?: 0
        return ComboKey.ByGift(item.uid, giftId, if (giftId == 0) entry.giftName else "")
    }

    private fun entryFor(item: DanmakuItem, sessionPlatform: PlatformId?, index: Int): GiftBannerEntry {
        val meta = item.gift
        val guardLevel = meta?.guardLevel?.takeIf { it in 1..3 }
            ?: if (item.kind == DanmakuKind.MEMBER) item.medalLevel else 0
        val metaName = meta?.giftName?.takeIf { it.isNotBlank() }
        val metaCount = meta?.count?.takeIf { it > 0 }
        val text = item.text.trim()
        val suffix = if (metaName == null || metaCount == null) legacyCount.find(text) else null
        val name = metaName ?: text.substring(0, suffix?.range?.first ?: text.length).ifBlank {
            if (item.kind == DanmakuKind.MEMBER) guardLabel(guardLevel) ?: "大航海" else "礼物"
        }
        val count = metaCount ?: suffix?.groupValues?.get(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val coin = item.giftPaidCoin()
        val yuan = coin / 1000.0
        val hold = item.holdMillis.takeIf { it > 0L } ?: holdMillisFor(yuan, guardLevel)
        return GiftBannerEntry(
            key = "gift:${item.atMillis}:$index",
            startMillis = item.atMillis,
            endMillis = addNonNegativeSaturated(item.atMillis, hold),
            lastUpdateMillis = item.atMillis,
            user = item.user,
            uid = item.uid,
            kind = item.kind,
            giftName = name,
            count = count,
            totalCoin = coin,
            priceYuan = yuan,
            isSilver = item.isSilverGift(),
            guardLevel = guardLevel,
            iconUrl = item.giftIconUrl(),
            blindBoxName = meta?.blindBoxName?.takeIf { it.isNotBlank() },
            comboId = meta?.comboId?.takeIf { it.isNotBlank() },
            sourcePlatform = meta?.sourcePlatform?.lowercase(Locale.ROOT)?.let { PlatformId.fromKey(it) }
                ?: sessionPlatform,
        )
    }

    private fun merge(prev: GiftBannerEntry, next: GiftBannerEntry, hasExplicitHold: Boolean): GiftBannerEntry {
        val coin = addNonNegativeSaturated(prev.totalCoin, next.totalCoin)
        val yuan = coin / 1000.0
        // 切片已给出有效停留时长，不能再强制按金额续时而越过切片末尾。
        val nextEnd = if (hasExplicitHold) {
            next.endMillis
        } else {
            addNonNegativeSaturated(next.startMillis, holdMillisFor(yuan, prev.guardLevel))
        }
        return prev.copy(
            endMillis = maxOf(prev.endMillis, nextEnd),
            lastUpdateMillis = next.lastUpdateMillis,
            count = (prev.count.toLong() + next.count).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            totalCoin = coin,
            priceYuan = yuan,
            isSilver = prev.isSilver && next.isSilver,
            iconUrl = prev.iconUrl ?: next.iconUrl,
            blindBoxName = prev.blindBoxName ?: next.blindBoxName,
        )
    }
}

private fun DanmakuItem.isSilverGift(): Boolean = gift?.coinType.equals("silver", ignoreCase = true)

internal fun DanmakuItem.giftPaidCoin(): Long = if (isSilverGift()) 0L else effectivePriceCoin()

internal fun addNonNegativeSaturated(value: Long, increment: Long): Long =
    minOf(value, Long.MAX_VALUE - increment) + increment
