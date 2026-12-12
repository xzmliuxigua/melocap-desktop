package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay

/** Legacy text entry point. Plain messages remain informational and auto-dismiss. */
@Composable
fun AppToastHost(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    autoHideMillis: Long = 3_000L,
) {
    AppFeedbackToastHost(
        feedback = message?.let { FeedbackMessage(DesktopFeedbackTone.Info, it) },
        onDismiss = onDismiss,
        modifier = modifier,
        autoHideMillis = autoHideMillis,
    )
}

/** Separate typed entry point leaves legacy `AppToastHost(null, onDismiss)` unambiguous. */
@Composable
fun AppFeedbackToastHost(
    feedback: FeedbackMessage?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    autoHideMillis: Long = 3_000L,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    outerPaddingVertical: Dp = 18.dp,
    feedbackKey: Any? = feedback,
) {
    val hoverInteraction = remember { MutableInteractionSource() }
    val isHovered by hoverInteraction.collectIsHoveredAsState()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    var remainingMs by remember(feedbackKey, feedback, autoHideMillis, actionLabel) {
        mutableLongStateOf(
            if (actionLabel != null) maxOf(autoHideMillis, 5_000L) else autoHideMillis,
        )
    }

    LaunchedEffect(feedbackKey, feedback, autoHideMillis, actionLabel, isHovered) {
        if (feedback == null || feedback.tone == DesktopFeedbackTone.Error || feedback.persistent) return@LaunchedEffect
        if (isHovered) return@LaunchedEffect
        if (remainingMs <= 0L) {
            latestOnDismiss()
            return@LaunchedEffect
        }
        val startedAt = System.nanoTime()
        var completed = false
        try {
            delay(remainingMs)
            completed = true
            remainingMs = 0L
            latestOnDismiss()
        } finally {
            if (!completed) {
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
                remainingMs = (remainingMs - elapsedMs).coerceAtLeast(600L)
            }
        }
    }

    val isDark = AppleColors.isDark
    val strings = LocalAppStrings.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = outerPaddingVertical),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn(tween(200, easing = AppMotion.EaseOutFluid)) +
                slideInVertically(tween(220, easing = AppMotion.EaseDrawer)) { it / 2 } +
                scaleIn(tween(200, easing = AppMotion.EaseOutFluid), initialScale = 0.96f),
            exit = fadeOut(tween(150, easing = AppMotion.EaseOutFluid)) +
                slideOutVertically(tween(150, easing = AppMotion.EaseOutFluid)) { it / 3 } +
                scaleOut(tween(150, easing = AppMotion.EaseOutFluid), targetScale = 0.97f),
        ) {
            val current = feedback ?: return@AnimatedVisibility
            Row(
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 720.dp)
                    .shadow(
                        elevation = if (isDark) 16.dp else 10.dp,
                        shape = AppDimens.RadiusCard,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.10f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.48f else 0.16f),
                    )
                    .clip(AppDimens.RadiusCard)
                    .background(AppleColors.CardBackground)
                    .background(current.tone.color.copy(alpha = if (isDark) 0.11f else 0.08f))
                    .border(0.8.dp, current.tone.color.copy(alpha = 0.38f), AppDimens.RadiusCard)
                    .hoverable(hoverInteraction)
                    .padding(start = 14.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = current.tone.icon,
                    contentDescription = null,
                    tint = current.tone.color,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = current.text,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (actionLabel != null && onAction != null) {
                    ToastActionPill(
                        label = actionLabel,
                        tint = current.tone.color,
                        onClick = { onAction(); latestOnDismiss() },
                    )
                }
                ToastActionPill(
                    label = strings.actionClose,
                    tint = current.tone.color,
                    onClick = latestOnDismiss,
                )
            }
        }
    }
}

@Composable
private fun ToastActionPill(
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = animateHoverWash(hovered = hovered, tint = tint, tintAlpha = 0.14f)
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .height(28.dp)
            .desktopPressScale(interaction, targetScale = 0.96f)
            .clip(shape)
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
    }
}
