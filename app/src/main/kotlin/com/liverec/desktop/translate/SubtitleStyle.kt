package com.liverec.desktop.translate

import androidx.compose.ui.graphics.Color

/**
 * 播放器与切片导出通用的字幕外观样式配置。
 */
data class SubtitleStyle(
    val sizeIndex: Int = 1, // 0: 小, 1: 标准, 2: 大, 3: 特大
    val colorIndex: Int = 0, // 0: 纯白, 1: 经典黄, 2: 荧光青, 3: 活力绿
    val bgIndex: Int = 0, // 0: 半透黑底, 1: 沉浸深底, 2: 仅阴影无底
    val positionIndex: Int = 0, // 0: 标准靠底, 1: 居中偏下, 2: 贴底紧凑
) {
    /** 播放器渲染使用的字号占视口高度比例 */
    val fontHeightRatio: Float
        get() = when (sizeIndex) {
            0 -> 0.035f
            1 -> 0.045f
            2 -> 0.058f
            3 -> 0.075f
            else -> 0.045f
        }

    /** 播放器渲染使用的文字颜色 */
    val composeColor: Color
        get() = when (colorIndex) {
            1 -> Color(0xFFFFEB3B) // 经典字幕黄
            2 -> Color(0xFF00E5FF) // 荧光青
            3 -> Color(0xFF30D158) // 活力绿
            else -> Color.White // 纯白
        }

    /** 播放器衬底背景透明度 */
    val bgAlpha: Float
        get() = when (bgIndex) {
            1 -> 0.75f // 沉浸深底
            2 -> 0.0f  // 仅阴影无底
            else -> 0.35f // 柔和半透
        }

    /** 播放器底部间距比例 */
    val bottomOffsetRatio: Float
        get() = when (positionIndex) {
            1 -> 0.22f // 居中偏下
            2 -> 0.08f // 贴底紧凑
            else -> 0.14f // 标准靠底
        }

    /** FFmpeg ASS/SRT 压制 force_style PrimaryColour (&H00BBGGRR) */
    val assPrimaryColour: String
        get() = when (colorIndex) {
            1 -> "&H0000FFFF" // 亮黄 (B:00, G:FF, R:FF)
            2 -> "&H00FFFF00" // 青色 (B:FF, G:FF, R:00)
            3 -> "&H0058D130" // 绿色 (B:58, G:D1, R:30)
            else -> "&H00FFFFFF" // 白色
        }

    /** FFmpeg ASS/SRT 压制字号大小 */
    val assFontSize: Int
        get() = when (sizeIndex) {
            0 -> 18
            1 -> 24
            2 -> 30
            3 -> 38
            else -> 24
        }

    /** FFmpeg ASS/SRT 压制下边距 */
    val assMarginV: Int
        get() = when (positionIndex) {
            1 -> 65
            2 -> 18
            else -> 32
        }

    companion object {
        val SIZE_OPTIONS = listOf("小", "标准", "大", "特大")
        val COLOR_OPTIONS = listOf("纯白", "经典黄", "荧光青", "活力绿")
        val BG_OPTIONS = listOf("半透黑底", "沉浸深底", "仅阴影无底")
        val POSITION_OPTIONS = listOf("标准靠底", "居中偏下", "贴底紧凑")

        val DEFAULT = SubtitleStyle()
    }
}
