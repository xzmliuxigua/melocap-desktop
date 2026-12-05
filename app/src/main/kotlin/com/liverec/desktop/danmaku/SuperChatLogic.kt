package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Locale

/**
 * B站官方网页版醒目留言（SC）按金额阶梯的配色体系（浅色顶栏 + 同色调边框 + 深色正文）：
 * - 30 ~ 49 元：经典蓝 (`#EDF5FF` / `#2A60B2`)
 * - 50 ~ 99 元：青绿色 (`#DBFFFD` / `#427D9E`)
 * - 100 ~ 499 元：金黄色 (`#FFF1C5` / `#E2B52B`)
 * - 500 ~ 999 元：橙红色 (`#FFEAD2` / `#E09443`)
 * - 1000 ~ 1999 元：正红色 (`#FFD8D8` / `#E54D4D`)
 * - 2000 元以上：深品红 (`#FFDBE5` / `#AB1A32`)
 */
data class SuperChatTierColors(
    val headerBg: Color,
    val bodyBg: Color,
    val borderColor: Color = bodyBg,
    val headerUserText: Color = Color(0xFF5F6867),
    val headerPriceText: Color = Color(0xFF1A1A1A),
    val headerText: Color = headerPriceText,
    val bodyText: Color = Color.White,
)

object SuperChatLogic {

    const val DEFAULT_HOLD_MILLIS = 60_000L

    val BLUE_TIER = SuperChatTierColors(
        headerBg = Color(0xFFEDF5FF),
        bodyBg = Color(0xFF2A60B2),
        borderColor = Color(0xFF2A60B2),
        headerUserText = Color(0xFF606975),
        headerPriceText = Color(0xFF1A1A1A),
    )
    val TEAL_TIER = SuperChatTierColors(
        headerBg = Color(0xFFDBFFFD),
        bodyBg = Color(0xFF427D9E),
        borderColor = Color(0xFF427D9E),
        headerUserText = Color(0xFF5F6867),
        headerPriceText = Color(0xFF1A1A1A),
    )
    val GOLD_TIER = SuperChatTierColors(
        headerBg = Color(0xFFFFF1C5),
        bodyBg = Color(0xFFE2B52B),
        borderColor = Color(0xFFE2B52B),
        headerUserText = Color(0xFF6C624B),
        headerPriceText = Color(0xFF1A1A1A),
    )
    val ORANGE_TIER = SuperChatTierColors(
        headerBg = Color(0xFFFFEAD2),
        bodyBg = Color(0xFFE09443),
        borderColor = Color(0xFFE09443),
        headerUserText = Color(0xFF6D5F52),
        headerPriceText = Color(0xFF1A1A1A),
    )
    val RED_TIER = SuperChatTierColors(
        headerBg = Color(0xFFFFD8D8),
        bodyBg = Color(0xFFE54D4D),
        borderColor = Color(0xFFE54D4D),
        headerUserText = Color(0xFF6D5757),
        headerPriceText = Color(0xFF1A1A1A),
    )
    val MAGENTA_TIER = SuperChatTierColors(
        headerBg = Color(0xFFFFDBE5),
        bodyBg = Color(0xFFAB1A32),
        borderColor = Color(0xFFAB1A32),
        headerUserText = Color(0xFF6B565D),
        headerPriceText = Color(0xFF1A1A1A),
    )

    fun tierColorsFor(price: Int): SuperChatTierColors = when {
        price >= 2000 -> MAGENTA_TIER
        price >= 1000 -> RED_TIER
        price >= 500 -> ORANGE_TIER
        price >= 100 -> GOLD_TIER
        price >= 50 -> TEAL_TIER
        else -> BLUE_TIER
    }

    /** B站官方 6 档 SC 金额色彩（0xAARRGGBB Int）：headerBg to bodyBg。 */
    fun tierColorsArgbFor(price: Int): Pair<Int, Int> {
        val tier = tierColorsFor(price)
        return tier.headerBg.toArgb() to tier.bodyBg.toArgb()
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
