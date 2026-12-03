package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.SuperChatMetrics
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlin.math.ceil
import kotlin.math.floor

internal data class SuperChatOverlayInsets(
    val start: Float,
    val bottom: Float,
)

internal fun superChatOverlayInsets(
    view: Rect,
    boxHeight: Float,
    fontScale: Float = DanmakuStyleConfig.DEFAULT_FONT_SCALE,
): SuperChatOverlayInsets {
    val metrics = DanmakuLayout.superChatMetricsFor(view.width, view.height, fontScale)
    return SuperChatOverlayInsets(
        start = view.left + metrics.xLeft,
        bottom = (boxHeight - view.bottom) + metrics.bottomMargin,
    )
}

internal fun superChatOverlayCardWidth(
    view: Rect,
    fontScale: Float = DanmakuStyleConfig.DEFAULT_FONT_SCALE,
): Float = DanmakuLayout.superChatMetricsFor(view.width, view.height, fontScale).cardWidth

/**
 * 醒目留言（Super Chat）左下角分层悬浮卡片。
 *
 * 严格限定在实际视频内容矩形 `(dx, dy, dw, dh)` 内渲染，所有尺寸、圆角、内边距与字号均复用
 * [DanmakuLayout.superChatMetricsFor]，并通过离屏单次合成应用 [DanmakuStyleConfig.opacity]，
 * 与 `DanmakuOverlayRenderer` 和 `DanmakuExport` 硬压制保持 1:1 一致。
 */
@Composable
fun SuperChatOverlay(
    items: List<DanmakuItem>,
    videoWidth: Int,
    videoHeight: Int,
    positionMillis: Long,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    extraBottomInsetPx: Float = 0f,
    style: DanmakuStyleConfig = DanmakuStyleConfig(),
    modifier: Modifier = Modifier,
    mirror: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
) {
    val safeStyle = remember(style) { style.sanitized() }
    if (!safeStyle.showSuperChat) return

    val scItems = remember(items) {
        items.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() }
    }
    val activeSCs = remember(scItems, positionMillis / 250L) {
        SuperChatLogic.activeSuperChats(scItems, positionMillis, maxCount = 3)
    }
    if (activeSCs.isEmpty()) return

    BoxWithConstraints(modifier) {
        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) return@BoxWithConstraints
        val density = LocalDensity.current
        val boxWidth = constraints.maxWidth.toFloat()
        val boxHeight = constraints.maxHeight.toFloat()

        val view = computeDanmakuViewportRect(
            containerWidthPx = boxWidth,
            containerHeightPx = boxHeight,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            mirror = mirror,
        )
        // 布局只接受整数像素；向内取整，避免分数缩放时卡片越过真实画幅边缘。
        val left = ceil(view.left).toInt()
        val top = ceil(view.top).toInt()
        val right = floor(view.right).toInt()
        val bottom = floor(view.bottom).toInt()
        if (right <= left || bottom <= top) return@BoxWithConstraints

        val metrics = remember(view, safeStyle.fontScale) {
            DanmakuLayout.superChatMetricsFor(
                videoWidthPx = view.width,
                videoHeightPx = view.height,
                fontScale = safeStyle.fontScale,
            )
        }
        val extraInsideView = (extraBottomInsetPx - (boxHeight - bottom)).coerceAtLeast(0f)
        val bottomInsideView = maxOf(metrics.bottomMargin, extraInsideView)

        Box(
            modifier = Modifier
                .absoluteOffset { IntOffset(left, top) }
                .size(
                    width = with(density) { (right - left).toDp() },
                    height = with(density) { (bottom - top).toDp() },
                )
                .clipToBounds(),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = with(density) { metrics.xLeft.toDp() },
                        bottom = with(density) { bottomInsideView.toDp() },
                    )
                    .width(with(density) { metrics.cardWidth.toDp() }),
                verticalArrangement = Arrangement.spacedBy(with(density) { metrics.cardGap.toDp() }),
            ) {
                // Column 自上而下布局；最新的一张最后绘制，贴住底部。
                activeSCs.forEach { sc ->
                    SuperChatCard(
                        item = sc,
                        metrics = metrics,
                        opacity = safeStyle.opacity,
                    )
                }
            }
        }
    }
}

@Composable
private fun SuperChatCard(
    item: DanmakuItem,
    metrics: SuperChatMetrics,
    opacity: Float,
) {
    val density = LocalDensity.current
    val tierColors = remember(item.price) {
        SuperChatLogic.tierColorsFor(item.price)
    }
    val shape = remember(metrics.cornerRadius, density) {
        RoundedCornerShape(with(density) { metrics.cornerRadius.toDp() })
    }
    val fontSizeSp = with(density) { metrics.fontSizePx.toSp() }
    val lineHeightSp = with(density) { metrics.lineHeightPx.toSp() }
    val headerHeightDp = with(density) { metrics.headerHeight.toDp() }
    val bodyPadXDp = with(density) { metrics.bodyPadX.toDp() }
    val bodyPadYDp = with(density) { metrics.bodyPadY.toDp() }
    val headerGapDp = with(density) { (8f * metrics.scale).toDp() }

    // 整张卡片通过离屏层统一应用一次 opacity，与 DanmakuOverlayRenderer.saveLayer 完全一致，避免底色与文字叠色透暗
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = opacity
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .clip(shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(headerHeightDp)
                .background(tierColors.headerBg)
                .padding(horizontal = bodyPadXDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(headerGapDp),
        ) {
            Text(
                text = item.user.ifBlank { "观众" },
                fontFamily = DesktopFontFamily,
                fontSize = fontSizeSp,
                fontWeight = FontWeight.Bold,
                color = tierColors.headerText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = SuperChatLogic.formatPrice(item.price),
                style = TabularNumberStyle,
                fontSize = fontSizeSp,
                fontWeight = FontWeight.Bold,
                color = tierColors.headerText,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(tierColors.bodyBg)
                .padding(horizontal = bodyPadXDp, vertical = bodyPadYDp),
        ) {
            Text(
                text = item.text,
                fontFamily = DesktopFontFamily,
                fontSize = fontSizeSp,
                lineHeight = lineHeightSp,
                color = tierColors.bodyText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
