package com.liverec.desktop.ui.player
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.ActiveGiftBanner
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.GiftBannerEntry
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle

/** 播放器右下角礼物/大航海渐变横幅，与左下角 SC 卡片按视频可视矩形定位。 */
@Composable
fun GiftBannerOverlay(
    items: List<DanmakuItem>,
    videoWidth: Int,
    videoHeight: Int,
    positionMillis: Long,
    giftIconBitmaps: Map<String, ImageBitmap>,
    modifier: Modifier = Modifier,
    sessionPlatform: PlatformId? = null,
    extraBottomInsetPx: Float = 0f,
    precomputedBanners: List<GiftBannerEntry>? = null,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
) {
    val banners = remember(precomputedBanners, items, sessionPlatform) {
        precomputedBanners ?: GiftBannerLogic.buildBanners(items, sessionPlatform)
    }
    val active = remember(banners, positionMillis / 250L) {
        GiftBannerLogic.activeBanners(banners, positionMillis, GiftBannerLogic.MAX_VISIBLE)
    }
    if (active.isEmpty()) return

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val boxWidth = with(density) { maxWidth.toPx() }
        val boxHeight = with(density) { maxHeight.toPx() }
        if (boxWidth <= 0f || boxHeight <= 0f) return@BoxWithConstraints

        val videoRect = fitVideoRect(boxWidth, boxHeight, videoWidth, videoHeight, PlaybackResizeMode.FIT)
        if (videoRect.width <= 0f || videoRect.height <= 0f) return@BoxWithConstraints

        val rightInset = videoRect.width * 0.025f
        val bottomInset = (boxHeight - videoRect.bottom) + videoRect.height * 0.04f + extraBottomInsetPx.coerceAtLeast(0f)
        val nominalWidth = videoRect.width * GiftBannerLogic.MAX_WIDTH_RATIO
        // 仅当 SC 启用且仍位于左下角时为其预留空间；SC 移到其它角落后恢复完整宽度。
        val scMetrics = DanmakuLayout.superChatMetricsFor(videoRect.width, videoRect.height, danmakuStyle)
        val scInBottomLeft = danmakuStyle.showSuperChat &&
            DanmakuLayout.superChatOccupiesBottomLeft(scMetrics, videoRect.width, videoRect.height)
        val leftScWidth = if (scInBottomLeft) scMetrics.cardWidth else 0f
        val horizontalGap = if (scInBottomLeft) with(density) { 8.dp.toPx() } else 0f
        val clearRightWidth = (videoRect.width - videoRect.width * 0.05f - leftScWidth - horizontalGap)
            .coerceAtLeast(0f)
        val cardWidthPx = minOf(nominalWidth, clearRightWidth)
        if (cardWidthPx <= 0f) return@BoxWithConstraints

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = with(density) { (boxWidth - videoRect.right + rightInset).toDp() },
                    bottom = with(density) { bottomInset.toDp() },
                )
                .width(with(density) { cardWidthPx.toDp() }),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.End,
        ) {
            active.forEach { banner ->
                key(banner.entry.key) {
                    GiftBannerCard(
                        banner = banner,
                        icon = banner.entry.iconUrl?.let(giftIconBitmaps::get),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun GiftBannerCard(
    banner: ActiveGiftBanner,
    icon: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    val entry = banner.entry
    val tier = remember(entry.priceYuan, entry.guardLevel, entry.isSilver) {
        GiftBannerLogic.tierColorsFor(entry.priceYuan, entry.guardLevel, entry.isSilver)
    }
    val enter by animateFloatAsState(
        targetValue = banner.enterProgress,
        animationSpec = tween(durationMillis = 220),
        label = "giftBannerEnter",
    )
    val exit by animateFloatAsState(
        targetValue = banner.exitProgress,
        animationSpec = tween(durationMillis = 220),
        label = "giftBannerExit",
    )
    val badge = when (entry.guardLevel) {
        1 -> tr("总")
        2 -> tr("提")
        3 -> tr("舰")
        else -> tr("礼")
    }
    val sourceLabel = entry.blindBoxName?.takeIf { it.isNotBlank() }
        ?: GiftBannerLogic.guardLabel(entry.guardLevel)?.let { tr(it) }

    Row(
        modifier = modifier
            .graphicsLayer {
                alpha = (enter * (1f - exit)).coerceIn(0f, 1f)
                translationX = (1f - enter) * 14.dp.toPx() + exit * 8.dp.toPx()
            }
            .shadow(4.dp, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.horizontalGradient(listOf(tier.accentBg.copy(alpha = 0.32f), tier.containerBg, tier.containerBg)),
            )
            .border(1.dp, tier.border.copy(alpha = 0.82f), RoundedCornerShape(10.dp))
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = entry.giftName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Brush.verticalGradient(listOf(tier.accentBg, tier.containerBg)))
                    .border(1.dp, tier.border.copy(alpha = 0.65f), RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(badge, fontFamily = DesktopFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tier.text)
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = entry.user.ifBlank { tr("观众") },
                    fontFamily = DesktopFontFamily,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tier.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (sourceLabel != null) {
                    Text(
                        text = sourceLabel,
                        fontFamily = DesktopFontFamily,
                        fontSize = 8.sp,
                        color = tier.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(tier.accentBg.copy(alpha = 0.72f))
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = "${entry.giftName} ×${entry.count.coerceAtLeast(1)}",
                fontFamily = DesktopFontFamily,
                fontSize = 10.sp,
                color = tier.subText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val rawAmount = GiftBannerLogic.formatYuan(entry.priceYuan, entry.isSilver, entry.guardLevel)
        val amount = if (rawAmount == "免费") tr("免费") else rawAmount
        if (amount.isNotEmpty()) {
            Text(
                text = amount,
                fontFamily = DesktopFontFamily,
                fontSize = 9.sp,
                style = TabularNumberStyle,
                fontWeight = FontWeight.Bold,
                color = tier.text,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(tier.accentBg.copy(alpha = 0.76f))
                    .padding(horizontal = 5.dp, vertical = 3.dp),
            )
        }
    }
}
