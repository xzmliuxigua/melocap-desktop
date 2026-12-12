package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/** Shared semantic tones for persistent entity and task status. */
enum class DesktopStatusTone(
    val label: String,
    val icon: ImageVector,
    val color: androidx.compose.ui.graphics.Color,
    val background: androidx.compose.ui.graphics.Color,
) {
    Neutral("状态", Icons.Default.RemoveCircleOutline, StatusColors.Offline, StatusColors.OfflineBg),
    Info("提示", Icons.Default.Info, StatusColors.Info, StatusColors.InfoBg),
    Good("正常", Icons.Default.CheckCircle, StatusColors.Live, StatusColors.LiveBg),
    Warning("需注意", Icons.Default.Warning, StatusColors.Queued, StatusColors.QueuedBg),
    Critical("严重", Icons.Default.Error, StatusColors.Error, StatusColors.RecordingBg),
}

data class DesktopStatusModel(
    val label: String,
    val tone: DesktopStatusTone,
    val icon: ImageVector,
    val detail: String? = null,
)

/** Severity for transient feedback. Error feedback is persistent until dismissed. */
enum class DesktopFeedbackTone(
    val icon: ImageVector,
    val color: androidx.compose.ui.graphics.Color,
) {
    Info(Icons.Default.Info, StatusColors.Info),
    Success(Icons.Default.CheckCircle, StatusColors.Live),
    Warning(Icons.Default.Warning, StatusColors.Queued),
    Error(Icons.Default.Error, StatusColors.Error),
}

data class FeedbackMessage(
    val tone: DesktopFeedbackTone,
    val text: String,
    val persistent: Boolean = false,
)

sealed interface DesktopContentState {
    data object Loading : DesktopContentState
    data class Empty(
        val icon: ImageVector,
        val title: String,
        val subtitle: String,
    ) : DesktopContentState

    data class Error(
        val title: String,
        val message: String,
        val retryLabel: String = "重试",
    ) : DesktopContentState
}

@Composable
fun DesktopStatusBadge(
    status: DesktopStatusModel,
    modifier: Modifier = Modifier,
) {
    val numberStyle = LocalTextStyle.current.merge(TabularNumberStyle)
    val badgeShape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(badgeShape)
            .background(status.tone.background)
            .border(0.7.dp, status.tone.color.copy(alpha = 0.24f), badgeShape)
            .padding(horizontal = 8.dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(status.tone.color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = status.icon,
                contentDescription = null,
                tint = status.tone.color,
                modifier = Modifier.size(11.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = status.label,
                color = AppleColors.LabelPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                style = numberStyle,
            )
            status.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(
                    text = detail,
                    color = AppleColors.LabelSecondary,
                    fontSize = 11.sp,
                    style = numberStyle,
                )
            }
        }
    }
}

@Composable
fun DesktopStatePanel(
    state: DesktopContentState,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (state) {
                DesktopContentState.Loading -> {
                    CircularProgressIndicator(
                        color = AppleColors.Accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = LocalAppStrings.current.stateLoading,
                        color = AppleColors.LabelSecondary,
                        fontSize = 13.sp,
                    )
                }

                is DesktopContentState.Empty -> {
                    StateIcon(state.icon, AppleColors.Accent)
                    Text(
                        text = state.title,
                        color = AppleColors.LabelPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = state.subtitle,
                        color = AppleColors.LabelSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                    action?.let {
                        Spacer(modifier = Modifier.size(2.dp))
                        it()
                    }
                }

                is DesktopContentState.Error -> {
                    StateIcon(Icons.Default.Error, StatusColors.Error)
                    Text(
                        text = state.title,
                        color = AppleColors.LabelPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    // Error copy is intentionally unbounded so diagnostic details are not lost.
                    Text(
                        text = state.message,
                        color = AppleColors.LabelSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                    if (onRetry != null) {
                        val retryText = if (state.retryLabel == "重试") {
                            LocalAppStrings.current.actionRetry
                        } else {
                            state.retryLabel
                        }
                        DesktopTonalButton(
                            onClick = onRetry,
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(retryText, color = AppleColors.Accent, fontSize = 12.sp)
                        }
                    }
                    action?.invoke()
                }
            }
        }
    }
}

@Composable
private fun StateIcon(icon: ImageVector, tint: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.06f))
            .border(0.8.dp, tint.copy(alpha = 0.14f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.14f))
                .border(0.7.dp, tint.copy(alpha = 0.24f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}
