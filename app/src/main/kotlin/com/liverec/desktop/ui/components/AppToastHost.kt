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
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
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
) {
    LaunchedEffect(feedback, autoHideMillis, actionLabel) {
        if (feedback != null && feedback.tone != DesktopFeedbackTone.Error && !feedback.persistent) {
            delay(if (actionLabel != null) maxOf(autoHideMillis, 5_000L) else autoHideMillis)
            onDismiss()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn(tween(AppMotion.TabEnterMs, easing = AppMotion.EaseOutFluid)) +
                slideInVertically(tween(AppMotion.DrillEnterMs, easing = AppMotion.EaseDrawer)) { it / 2 } +
                scaleIn(tween(AppMotion.TabEnterMs, easing = AppMotion.EaseOutFluid), initialScale = 0.96f),
            exit = fadeOut(tween(AppMotion.PageExitMs, easing = AppMotion.EaseOutFluid)) +
                slideOutVertically(tween(AppMotion.DrillExitMs, easing = AppMotion.EaseOutFluid)) { it / 3 } +
                scaleOut(tween(AppMotion.PageExitMs, easing = AppMotion.EaseOutFluid), targetScale = 0.97f),
        ) {
            val current = feedback ?: return@AnimatedVisibility
            Row(
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 720.dp)
                    .shadow(12.dp, AppDimens.RadiusCard)
                    .clip(AppDimens.RadiusCard)
                    .background(current.tone.color.copy(alpha = 0.10f))
                    .border(0.8.dp, current.tone.color.copy(alpha = 0.44f), AppDimens.RadiusCard)
                    .padding(start = 14.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = current.tone.icon,
                    contentDescription = null,
                    tint = current.tone.color,
                )
                Text(
                    text = current.text,
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (actionLabel != null && onAction != null) {
                    TextButton(
                        onClick = { onAction(); onDismiss() },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            text = actionLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = current.tone.color,
                        )
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Text(
                        text = "关闭",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = current.tone.color,
                    )
                }
            }
        }
    }
}
