package com.liverec.desktop.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay

/**
 * 苹果风格丝滑呼吸微动效指示灯。
 * 动画值仅在单个 [Canvas] 的 DrawScope 内读取，实现 0 重组、0 每帧 Modifier 重建；
 * 真实高刷桌面窗下节流至 30Hz，彻底杜绝录制期 5dp 小红点迫使 180Hz 屏每秒全窗重绘 180 次。
 */
@Composable
fun PulsingDot(
    color: Color = AppleColors.SystemRed,
    size: Dp = 6.dp,
    pulsing: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val hasRealWindow = LocalWindowDragScope.current != null
    val isFocused = !hasRealWindow || LocalWindowInfo.current.isWindowFocused
    val activePulsing = pulsing &&
        LocalTabActive.current &&
        isFocused &&
        !LocalIsWindowResizing.current &&
        !LocalIsWindowDragging.current
    if (activePulsing) {
        val progressState = remember { mutableFloatStateOf(0f) }
        LaunchedEffect(hasRealWindow) {
            var lastNanos = 0L
            var rawProgress = 0f
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        val dtMs = ((frameNanos - lastNanos) / 1_000_000f).coerceIn(0f, 120f)
                        rawProgress = (rawProgress + dtMs / 1600f) % 1f
                        progressState.floatValue = FastOutSlowInEasing.transform(rawProgress)
                    }
                    lastNanos = frameNanos
                }
                if (hasRealWindow) delay(33L)
            }
        }

        Canvas(modifier = modifier.size(size + 8.dp)) {
            val coreRadius = size.toPx() * 0.5f
            val p = progressState.floatValue
            val pulseAlpha = 0.55f * (1f - p)
            if (pulseAlpha > 0.001f) {
                val pulseScale = 1.0f + 1.2f * p
                drawCircle(
                    color = color.copy(alpha = pulseAlpha),
                    radius = coreRadius * pulseScale,
                )
            }
            drawCircle(
                color = color,
                radius = coreRadius,
            )
        }
    } else {
        Canvas(modifier = modifier.size(size + 8.dp)) {
            drawCircle(
                color = color,
                radius = size.toPx() * 0.5f,
            )
        }
    }
}

/**
 * 苹果风格全胶囊微光状态药丸徽标 (Cupertino Pill Badge)。
 */
@Composable
fun StatusBadgePill(
    text: String,
    color: Color,
    isPulsing: Boolean = false,
    extraContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.12f))
            .border(0.6.dp, color.copy(alpha = 0.22f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        PulsingDot(
            color = color,
            size = 5.dp,
            pulsing = isPulsing,
        )
        Text(
            text = text,
            color = com.liverec.desktop.ui.theme.AppleColors.LabelPrimary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        extraContent?.invoke()
    }
}
