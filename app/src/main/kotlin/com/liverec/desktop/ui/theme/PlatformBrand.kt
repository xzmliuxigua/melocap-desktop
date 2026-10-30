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
    val Generic = Color(0xFF6366F1)

    fun colorOf(platform: PlatformId): Color = when (platform) {
        PlatformId.BILIBILI -> Bilibili
        PlatformId.DOUYIN -> Douyin
        PlatformId.HUYA -> Huya
        PlatformId.DOUYU -> Douyu
        PlatformId.KUAISHOU -> Kuaishou
        PlatformId.XIAOHONGSHU -> Xiaohongshu
        PlatformId.CHANNELS -> Channels
    }
}
