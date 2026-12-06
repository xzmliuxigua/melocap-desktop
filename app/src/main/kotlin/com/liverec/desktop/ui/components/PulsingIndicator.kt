package com.liverec.desktop.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 苹果风格丝滑呼吸微动效指示灯。
 * 采用缓入缓出贝塞尔双层高斯光晕模拟，动作柔和优雅，杜绝生硬机械跳闪。
 */
@Composable
fun PulsingDot(
    color: Color = AppleColors.SystemRed,
    size: Dp = 6.dp,
    pulsing: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (pulsing) {
        val infiniteTransition = rememberInfiniteTransition(label = "apple_pulsing")
        val scale by infiniteTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 2.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulse_scale",
        )
        val alpha by infiniteTransition.animateFloat(
            initialValue = 0.55f,
            targetValue = 0.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulse_alpha",
        )

        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.size(size + 8.dp),
        ) {
            // 外圈柔和弥散光晕
            Box(
                modifier = Modifier
                    .size(size)
                    .scale(scale)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha)),
            )
            // 核心高纯度发光实心点
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.size(size + 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(color),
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
