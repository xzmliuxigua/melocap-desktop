package com.liverec.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.delay

/**
 * 底部居中轻量反馈提示条（取代各页面裸放导致浮于左上角遮挡标题的 Snackbar）。
 */
@Composable
fun AppToastHost(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    autoHideMillis: Long = 3_000L,
) {
    LaunchedEffect(message) {
        if (message != null) {
            delay(autoHideMillis)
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
            visible = message != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            Row(
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 560.dp)
                    .shadow(12.dp, AppDimens.RadiusCard)
                    .clip(AppDimens.RadiusCard)
                    .background(AppleColors.CardBackground)
                    .border(0.8.dp, AppleColors.HairlineBorderLight, AppDimens.RadiusCard)
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = AppleColors.SystemGreen,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = message.orEmpty(),
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Text(
                        text = "关闭",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.SystemGreen,
                    )
                }
            }
        }
    }
}
