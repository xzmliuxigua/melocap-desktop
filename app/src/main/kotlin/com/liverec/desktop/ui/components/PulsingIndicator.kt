package com.liverec.desktop.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 苹果风格丝滑呼吸微动效指示灯。
 * 动画值仅在单个 [Canvas] 的 DrawScope 内读取，实现 0 重组、0 每帧 Modifier 重建。
 */
@Composable
fun PulsingDot(
    color: Color = AppleColors.SystemRed,
    size: Dp = 6.dp,
    pulsing: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val activePulsing = pulsing && !LocalIsWindowResizing.current && !LocalIsWindowDragging.current
    if (activePulsing) {
        val infiniteTransition = rememberInfiniteTransition(label = "apple_pulsing")
        val progressState = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulse_progress",
        )

        Canvas(modifier = modifier.size(size + 8.dp)) {
            val coreRadius = size.toPx() * 0.5f
            val p = progressState.value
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
