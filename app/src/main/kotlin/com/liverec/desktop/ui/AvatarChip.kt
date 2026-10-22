package com.liverec.desktop.ui

import androidx.compose.ui.graphics.Color

/**
 * 一个主播头像色块该画什么：**哪个字 + 哪个色号**。
 *
 * 纯数据、不含 Compose 类型，所以能在 JVM 上直接打表测。
 *
 * 逐字移植自移动端 `ui/AvatarChip.kt` + `ui/theme/AvatarTones.kt`。
 *
 * @param glyph 画在色块里的那一个字符。**可能不止一个 `Char`** —— emoji 是
 *   代理对，`length == 2`。
 * @param toneIndex `AvatarTones` 的下标，保证落在 `0 until AVATAR_TONE_COUNT`。
 */
data class AvatarChip(val glyph: String, val toneIndex: Int)

/**
 * 由名字算出头像色块。
 *
 * ## 颜色必须是名字的纯函数
 *
 * 按「列表里的位置」取色的话，删掉一个房间会让后面所有房间**集体换色** ——
 * 用户会把颜色变了读成「这个房间出问题了」。
 *
 * [String.hashCode] 是 Java 规范钉死的，跨进程、跨平台稳定；
 * 但它是 **Int 且可以为负**，所以取模走 `floorMod` —— 直接 `%` 会得到负下标。
 *
 * ## 首字怎么取
 *
 * 先 `trimStart` 再按 **code point** 取：用 `charAt(0)` 的话，「🌸小美」这种名字会被切出半个代理对。
 */
fun avatarChipOf(name: String): AvatarChip {
    val glyph = name.trimStart()
        .uppercase()
        .takeIf { it.isNotEmpty() }
        ?.let { String(Character.toChars(it.codePointAt(0))) }
        ?: "?"
    return AvatarChip(glyph = glyph, toneIndex = Math.floorMod(name.hashCode(), AVATAR_TONE_COUNT))
}

/**
 * 头像色块的调色板。全部是深色底 + 白字，对比度均 >= 4.5。
 *
 * 和移动端逐色一致（两端看到的头像颜色相同）。
 */
val AvatarTones: List<Color> = listOf(
    Color(0xFFC2185B), // 粉
    Color(0xFFBF360C), // 橙
    Color(0xFF8D6E00), // 黄 —— 全表最紧的一档，4.81
    Color(0xFF2E7D32), // 绿
    Color(0xFF00695C), // 青
    Color(0xFF1565C0), // 蓝
    Color(0xFF512DA8), // 紫
    Color(0xFF4E342E), // 棕
)

/** `floorMod` 的模数。 */
val AVATAR_TONE_COUNT: Int get() = AvatarTones.size
