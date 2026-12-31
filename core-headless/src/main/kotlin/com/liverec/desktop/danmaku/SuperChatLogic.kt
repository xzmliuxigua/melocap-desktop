package com.liverec.desktop.danmaku

import java.util.Locale

/**
 * B站官方网页版醒目留言（SC）按金额阶梯的纯 ARGB 配色体系（零 Compose 依赖）。
 */
data class SuperChatTierPalette(
    val headerBgArgb: Int,
    val bodyBgArgb: Int,
    val borderColorArgb: Int = bodyBgArgb,
    val headerUserTextArgb: Int = 0xFF5F6867.toInt(),
    val headerPriceTextArgb: Int = 0xFF1A1A1A.toInt(),
    val headerTextArgb: Int = headerPriceTextArgb,
    val bodyTextArgb: Int = 0xFFFFFFFF.toInt(),
)

object SuperChatLogic {

    const val DEFAULT_HOLD_MILLIS = 60_000L

    val BLUE_PALETTE = SuperChatTierPalette(
        headerBgArgb = 0xFFEDF5FF.toInt(),
        bodyBgArgb = 0xFF2A60B2.toInt(),
        borderColorArgb = 0xFF2A60B2.toInt(),
        headerUserTextArgb = 0xFF606975.toInt(),
        headerPriceTextArgb = 0xFF1A1A1A.toInt(),
    )
    val TEAL_PALETTE = SuperChatTierPalette(
        headerBgArgb = 0xFFDBFFFD.toInt(),
        bodyBgArgb = 0xFF427D9E.toInt(),
        borderColorArgb = 0xFF427D9E.toInt(),
        headerUserTextArgb = 0xFF5F6867.toInt(),
        headerPriceTextArgb = 0xFF1A1A1A.toInt(),
    )
    val GOLD_PALETTE = SuperChatTierPalette(
        headerBgArgb = 0xFFFFF1C5.toInt(),
        bodyBgArgb = 0xFFE2B52B.toInt(),
        borderColorArgb = 0xFFE2B52B.toInt(),
        headerUserTextArgb = 0xFF6C624B.toInt(),
        headerPriceTextArgb = 0xFF1A1A1A.toInt(),
    )
    val ORANGE_PALETTE = SuperChatTierPalette(
        headerBgArgb = 0xFFFFEAD2.toInt(),
        bodyBgArgb = 0xFFE09443.toInt(),
        borderColorArgb = 0xFFE09443.toInt(),
        headerUserTextArgb = 0xFF6D5F52.toInt(),
        headerPriceTextArgb = 0xFF1A1A1A.toInt(),
    )
    val RED_PALETTE = SuperChatTierPalette(
        headerBgArgb = 0xFFFFD8D8.toInt(),
        bodyBgArgb = 0xFFE54D4D.toInt(),
        borderColorArgb = 0xFFE54D4D.toInt(),
        headerUserTextArgb = 0xFF6D5757.toInt(),
        headerPriceTextArgb = 0xFF1A1A1A.toInt(),
    )
    val MAGENTA_PALETTE = SuperChatTierPalette(
        headerBgArgb = 0xFFFFDBE5.toInt(),
        bodyBgArgb = 0xFFAB1A32.toInt(),
        borderColorArgb = 0xFFAB1A32.toInt(),
        headerUserTextArgb = 0xFF6B565D.toInt(),
        headerPriceTextArgb = 0xFF1A1A1A.toInt(),
    )

    fun tierPaletteFor(price: Int): SuperChatTierPalette = when {
        price >= 2000 -> MAGENTA_PALETTE
        price >= 1000 -> RED_PALETTE
        price >= 500 -> ORANGE_PALETTE
        price >= 100 -> GOLD_PALETTE
        price >= 50 -> TEAL_PALETTE
        else -> BLUE_PALETTE
    }

    /** B站官方 6 档 SC 金额色彩（0xAARRGGBB Int）：headerBg to bodyBg。 */
    fun tierColorsArgbFor(price: Int): Pair<Int, Int> {
        val tier = tierPaletteFor(price)
        return tier.headerBgArgb to tier.bodyBgArgb
    }

    fun effectiveHoldMillis(item: DanmakuItem): Long =
        if (item.holdMillis > 0L) item.holdMillis else DEFAULT_HOLD_MILLIS

    fun isSuperChatActive(item: DanmakuItem, currentMs: Long): Boolean {
        if (item.kind != DanmakuKind.SUPER_CHAT) return false
        val duration = effectiveHoldMillis(item)
        return currentMs >= item.atMillis && currentMs < (item.atMillis + duration)
    }

    fun activeSuperChats(
        items: List<DanmakuItem>,
        currentMs: Long,
        maxCount: Int = 3,
    ): List<DanmakuItem> {
        if (items.isEmpty()) return emptyList()
        return items
            .filter { isSuperChatActive(it, currentMs) }
            .sortedBy { it.atMillis }
            .take(maxCount)
    }

    /** 格式化 B 站网页版 SC 电池数（`price * 10 + "电池"`，`price <= 0` 按 30 元兜底显示 `"300电池"`）。 */
    fun formatBattery(price: Int): String {
        val effectivePrice = if (price <= 0) 30L else price.toLong()
        return "${effectivePrice * 10L}电池"
    }

    /** 保留旧方法兼容既有调用；网页版 SC 卡片与 ASS 导出请统一使用 [formatBattery]。 */
    fun formatPrice(price: Int): String =
        if (price <= 0) "¥ 30" else "¥ $price"

    /** 取用户名首字符用于无头像/加载失败时的圆形占位头像。 */
    fun avatarInitial(user: String): String {
        val trimmed = user.trim()
        if (trimmed.isEmpty()) return "观"
        val end = trimmed.offsetByCodePoints(0, 1)
        return trimmed.substring(0, end).uppercase(Locale.ROOT)
    }

    fun ellipsizeText(
        text: String,
        maxWidth: Float,
        measure: (String) -> Float,
    ): String {
        if (maxWidth <= 0f) return ""
        if (measure(text) <= maxWidth) return text
        var end = text.length
        while (end > 0) {
            val candidate = text.substring(0, end) + "…"
            if (measure(candidate) <= maxWidth) return candidate
            end--
        }
        return ""
    }

    fun wrapText(
        text: String,
        maxWidth: Float,
        maxLines: Int = 2,
        measure: (String) -> Float,
    ): List<String> {
        if (text.isBlank() || maxWidth <= 0f || maxLines <= 0) return emptyList()
        val lines = mutableListOf<String>()
        var remaining = text
        while (remaining.isNotEmpty() && lines.size < maxLines) {
            if (lines.size == maxLines - 1) {
                lines.add(ellipsizeText(remaining, maxWidth, measure))
                break
            }
            if (measure(remaining) <= maxWidth) {
                lines.add(remaining)
                break
            }
            var split = remaining.length
            while (split > 0 && measure(remaining.substring(0, split)) > maxWidth) {
                split--
            }
            if (split == 0) {
                split = 1
            }
            lines.add(remaining.substring(0, split))
            remaining = remaining.substring(split)
        }
        return lines.filter { it.isNotEmpty() }
    }
}
