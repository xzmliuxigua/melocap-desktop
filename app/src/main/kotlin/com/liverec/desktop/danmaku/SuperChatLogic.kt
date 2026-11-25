package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.Color

/**
 * B站官方醒目留言（SC）按金额阶梯的配色体系：
 * - 30 ~ 49 元：经典蓝
 * - 50 ~ 99 元：青绿色
 * - 100 ~ 499 元：金黄色
 * - 500 ~ 999 元：橙红色
 * - 1000 元以上：艳红色
 */
data class SuperChatTierColors(
    val headerBg: Color,
    val bodyBg: Color,
    val headerText: Color = Color.White,
    val bodyText: Color = Color(0xFFF6F6F6),
)

object SuperChatLogic {

    const val DEFAULT_HOLD_MILLIS = 60_000L

    val BLUE_TIER = SuperChatTierColors(
        headerBg = Color(0xFF2A60B2),
        bodyBg = Color(0xF2183A6D),
    )
    val TEAL_TIER = SuperChatTierColors(
        headerBg = Color(0xFF00A381),
        bodyBg = Color(0xF2005C49),
    )
    val GOLD_TIER = SuperChatTierColors(
        headerBg = Color(0xFFE29A10),
        bodyBg = Color(0xF27D5209),
    )
    val ORANGE_TIER = SuperChatTierColors(
        headerBg = Color(0xFFE56024),
        bodyBg = Color(0xF28E3812),
    )
    val RED_TIER = SuperChatTierColors(
        headerBg = Color(0xFFE03D3D),
        bodyBg = Color(0xF2872020),
    )

    fun tierColorsFor(price: Int): SuperChatTierColors = when {
        price >= 1000 -> RED_TIER
        price >= 500 -> ORANGE_TIER
        price >= 100 -> GOLD_TIER
        price >= 50 -> TEAL_TIER
        else -> BLUE_TIER
    }

    /** B站官方 5 档 SC 金额色彩（0xAARRGGBB Int）：headerBg to bodyBg。 */
    fun tierColorsArgbFor(price: Int): Pair<Int, Int> = when {
        price >= 1000 -> 0xFFE03D3D.toInt() to 0xF2872020.toInt()
        price >= 500 -> 0xFFE56024.toInt() to 0xF28E3812.toInt()
        price >= 100 -> 0xFFE29A10.toInt() to 0xF27D5209.toInt()
        price >= 50 -> 0xFF00A381.toInt() to 0xF2005C49.toInt()
        else -> 0xFF2A60B2.toInt() to 0xF2183A6D.toInt()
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

    fun formatPrice(price: Int): String =
        if (price <= 0) "¥ 30" else "¥ $price"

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
