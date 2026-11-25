package com.liverec.desktop.ui.player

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.theme.DesktopFontFamily

internal data class SuperChatOverlayInsets(
    val start: Float,
    val bottom: Float,
)

internal fun superChatOverlayInsets(view: Rect, boxHeight: Float): SuperChatOverlayInsets =
    SuperChatOverlayInsets(
        start = view.left + view.width * 0.025f,
        bottom = (boxHeight - view.bottom) + view.height * 0.04f,
    )

internal fun superChatOverlayCardWidth(view: Rect): Float {
    val scale = (minOf(view.width, view.height) / 720f).coerceIn(0.6f, 2.0f)
    return (240f * scale).coerceAtMost(view.width * 0.9f)
}

/**
 * 醒目留言（Super Chat）左下角分层悬浮卡片，与移动端 [SuperChatOverlay] 与 ASS 硬压制布局一致。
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
    modifier: Modifier = Modifier,
) {
    val activeSCs = remember(items, positionMillis / 250L) {
        SuperChatLogic.activeSuperChats(items, positionMillis, maxCount = 3)
    }
    if (activeSCs.isEmpty()) return

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val boxWidth = with(density) { maxWidth.toPx() }
        val boxHeight = with(density) { maxHeight.toPx() }
        if (boxWidth <= 0f || boxHeight <= 0f) return@BoxWithConstraints

        val view = fitVideoRect(boxWidth, boxHeight, videoWidth, videoHeight, resizeMode, rotation, zoom)
        val insets = superChatOverlayInsets(view, boxHeight)
        val cardWidth = superChatOverlayCardWidth(view)
        val bottomPx = maxOf(insets.bottom, extraBottomInsetPx)

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = with(density) { insets.start.toDp() },
                    bottom = with(density) { bottomPx.toDp() },
                )
                .width(with(density) { cardWidth.toDp() }),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            activeSCs.asReversed().forEach { sc ->
                SuperChatCard(sc)
            }
        }
    }
}

@Composable
private fun SuperChatCard(item: DanmakuItem) {
    val tierColors = remember(item.price) {
        SuperChatLogic.tierColorsFor(item.price)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(7.dp))
            .clip(RoundedCornerShape(7.dp))
            .border(1.dp, tierColors.headerBg.copy(alpha = 0.65f), RoundedCornerShape(7.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(tierColors.headerBg)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(17.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.user.firstOrNull()?.toString() ?: "U",
                    fontFamily = DesktopFontFamily,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
            Text(
                text = item.user.ifBlank { "观众" },
                fontFamily = DesktopFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = tierColors.headerText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = SuperChatLogic.formatPrice(item.price),
                fontFamily = DesktopFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = tierColors.headerText,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(tierColors.bodyBg)
                .padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Text(
                text = item.text,
                fontFamily = DesktopFontFamily,
                fontSize = 10.sp,
                color = tierColors.bodyText,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
