package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.Color

/**
 * `:app` Compose 适配层：把 `:core-headless` 中的纯 `Int` ARGB 调色板映射为 Compose [Color]。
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

private fun SuperChatTierPalette.toCompose(): SuperChatTierColors = SuperChatTierColors(
    headerBg = Color(headerBgArgb),
    bodyBg = Color(bodyBgArgb),
    borderColor = Color(borderColorArgb),
    headerUserText = Color(headerUserTextArgb),
    headerPriceText = Color(headerPriceTextArgb),
    headerText = Color(headerTextArgb),
    bodyText = Color(bodyTextArgb),
)

val SuperChatLogic.BLUE_TIER: SuperChatTierColors get() = BLUE_PALETTE.toCompose()
val SuperChatLogic.TEAL_TIER: SuperChatTierColors get() = TEAL_PALETTE.toCompose()
val SuperChatLogic.GOLD_TIER: SuperChatTierColors get() = GOLD_PALETTE.toCompose()
val SuperChatLogic.ORANGE_TIER: SuperChatTierColors get() = ORANGE_PALETTE.toCompose()
val SuperChatLogic.RED_TIER: SuperChatTierColors get() = RED_PALETTE.toCompose()
val SuperChatLogic.MAGENTA_TIER: SuperChatTierColors get() = MAGENTA_PALETTE.toCompose()

fun SuperChatLogic.tierColorsFor(price: Int): SuperChatTierColors = tierPaletteFor(price).toCompose()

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

private fun GiftBannerTierPalette.toCompose(): GiftBannerTierColors = GiftBannerTierColors(
    containerBg = Color(containerBgArgb),
    accentBg = Color(accentBgArgb),
    border = Color(borderArgb),
    text = Color(textArgb),
    subText = Color(subTextArgb),
    containerBgArgb = containerBgArgb,
    accentBgArgb = accentBgArgb,
    borderArgb = borderArgb,
)

fun GiftBannerLogic.tierColorsFor(
    priceYuan: Double,
    guardLevel: Int,
    isSilver: Boolean = false,
): GiftBannerTierColors = tierPaletteFor(priceYuan, guardLevel, isSilver).toCompose()
