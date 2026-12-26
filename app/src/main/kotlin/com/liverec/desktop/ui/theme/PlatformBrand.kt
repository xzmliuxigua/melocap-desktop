package com.liverec.desktop.ui.theme

import androidx.compose.ui.graphics.Color
import com.liverec.desktop.platform.PlatformId

object PlatformBrand {
    val Bilibili = Color(0xFFFB7299)
    val Douyin = Color(0xFFFE2C55)
    val Huya = Color(0xFFFF7800)
    val Douyu = Color(0xFFFF5D23)
    val Kuaishou = Color(0xFFFF4500)
    val Xiaohongshu = Color(0xFFFF2442)
    val Channels = Color(0xFF07C160)
    val Missevan = Color(0xFFF45B41)
    val Pocket48 = Color(0xFF35B5F5)
    val Generic = Color(0xFF6366F1)

    fun colorOf(platform: PlatformId): Color = when (platform) {
        PlatformId.BILIBILI -> Bilibili
        PlatformId.DOUYIN -> Douyin
        PlatformId.HUYA -> Huya
        PlatformId.DOUYU -> Douyu
        PlatformId.KUAISHOU -> Kuaishou
        PlatformId.XIAOHONGSHU -> Xiaohongshu
        PlatformId.CHANNELS -> Channels
        PlatformId.MISSEVAN -> Missevan
        PlatformId.POCKET48 -> Pocket48
    }

    fun brandWordOf(platform: PlatformId): String = when (platform) {
        PlatformId.BILIBILI -> "bilibili"
        PlatformId.DOUYIN -> "DOUYIN"
        PlatformId.HUYA -> "HUYA"
        PlatformId.DOUYU -> "DOUYU"
        PlatformId.KUAISHOU -> "KUAISHOU"
        PlatformId.XIAOHONGSHU -> "REDnote"
        PlatformId.CHANNELS -> "Channels"
        PlatformId.MISSEVAN -> "MissEvan"
        PlatformId.POCKET48 -> "Pocket48"
    }

    fun badgeColorsOf(platform: PlatformId, isDark: Boolean): Pair<Color, Color> = when (platform) {
        PlatformId.BILIBILI -> if (isDark) {
            Color(0x26FF8FB0) to Color(0xFFFFB3C8)
        } else {
            Color(0x1EFB7299) to Color(0xFFB8355E)
        }
        PlatformId.DOUYIN -> if (isDark) {
            Color(0x269AA0B5) to Color(0xFFD8DCE8)
        } else {
            Color(0x1A181C29) to Color(0xFF181C29)
        }
        PlatformId.HUYA -> if (isDark) {
            Color(0x26FFA333) to Color(0xFFFFC98A)
        } else {
            Color(0x1FFF8A00) to Color(0xFF964F00)
        }
        PlatformId.DOUYU -> if (isDark) {
            Color(0x26FF8552) to Color(0xFFFFB08A)
        } else {
            Color(0x1EFF5D23) to Color(0xFFB53204)
        }
        PlatformId.KUAISHOU -> if (isDark) {
            Color(0x26FF7A3D) to Color(0xFFFFB08A)
        } else {
            Color(0x1EFF4906) to Color(0xFFB23102)
        }
        PlatformId.XIAOHONGSHU -> if (isDark) {
            Color(0x28FF5C72) to Color(0xFFFFABB6)
        } else {
            Color(0x1CFF2442) to Color(0xFFB4162D)
        }
        PlatformId.CHANNELS -> if (isDark) {
            Color(0x2632D74B) to Color(0xFF86EFAC)
        } else {
            Color(0x1B07C160) to Color(0xFF076B36)
        }
        PlatformId.MISSEVAN -> if (isDark) {
            Color(0x26FF7861) to Color(0xFFFFB5A6)
        } else {
            Color(0x1EF45B41) to Color(0xFF9E250F)
        }
        PlatformId.POCKET48 -> if (isDark) {
            Color(0x2656CCFF) to Color(0xFFA6E4FF)
        } else {
            Color(0x1E35B5F5) to Color(0xFF0D6E9E)
        }
    }

    fun accentBarOf(platform: PlatformId, isDark: Boolean): Color = when (platform) {
        PlatformId.BILIBILI -> if (isDark) Color(0xFFFF8FB0) else Color(0xFFFB7299)
        PlatformId.DOUYIN -> Color(0xFFFE2C55)
        PlatformId.HUYA -> if (isDark) Color(0xFFFFA333) else Color(0xFFFF8A00)
        PlatformId.DOUYU -> if (isDark) Color(0xFFFF8552) else Color(0xFFFF5D23)
        PlatformId.KUAISHOU -> if (isDark) Color(0xFFFF7A3D) else Color(0xFFFF4906)
        PlatformId.XIAOHONGSHU -> if (isDark) Color(0xFFFF5C72) else Color(0xFFFF2442)
        PlatformId.CHANNELS -> if (isDark) Color(0xFF34D399) else Color(0xFF07C160)
        PlatformId.MISSEVAN -> if (isDark) Color(0xFFFF7861) else Color(0xFFF45B41)
        PlatformId.POCKET48 -> if (isDark) Color(0xFF56CCFF) else Color(0xFF35B5F5)
    }

    fun secondaryAccentOf(platform: PlatformId, isDark: Boolean): Color? = when (platform) {
        PlatformId.DOUYIN -> if (isDark) Color(0xFF00F2EA) else Color(0xFF00C2BC)
        else -> null
    }
}
