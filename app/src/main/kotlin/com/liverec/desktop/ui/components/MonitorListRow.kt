package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.screens.MonitorRowModel
import com.liverec.desktop.ui.screens.MonitorTelemetry
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
internal fun MonitorListRow(
    row: MonitorRowModel,
    label: String,
    avatar: StreamerAvatarVisual,
    status: DesktopStatusModel,
    telemetry: MonitorTelemetry,
    diagnosis: String,
    title: String?,
    selected: Boolean,
    trigger: FocusRequester,
    onDetails: () -> Unit,
    isDragOverlay: Boolean,
    suppressHover: Boolean,
    replaySession: ReplaySession?,
    badge: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    val room = row.streamer
    val metrics = listOfNotNull(telemetry.duration, telemetry.bitrate, telemetry.size).joinToString("   ·   ")
    val detail = when {
        replaySession != null -> LocalAppStrings.current.monitor.replayBufferedFormat(replayBufferedDurationLabel(replaySession))
        metrics.isNotEmpty() -> metrics
        diagnosis.isNotBlank() -> diagnosis
        else -> title?.takeUnless { it == label }.orEmpty()
    }
    val detailInk = when {
        metrics.isNotEmpty() -> AppleColors.LabelPrimary
        status.tone == DesktopStatusTone.Warning -> AppleColors.WarningText
        status.tone == DesktopStatusTone.Critical -> AppleColors.DangerText
        else -> AppleColors.LabelSecondary
    }
    val background by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.AccentSoft
            !suppressHover && hovered -> AppleColors.CardHover
            else -> AppleColors.CardBackground
        },
        animationSpec = AppMotion.quickTween(),
        label = "monitor_row_bg",
    )
    // 自定义 Layout 替代逐行 BoxWithConstraints，窗口拉伸期 0 Subcomposition 且首帧列宽与窄窗隐藏头像语义完全一致。
    Box(
        modifier = Modifier.fillMaxWidth()
            .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-row:${room.id}"))
            .desktopFluidScale(
                interaction,
                enabled = !isDragOverlay && !suppressHover,
                hoverScale = 1.006f,
                pressScale = 0.992f,
                liftDp = (-1.5).dp,
                joinDock = false,
            )
            .clip(shape).background(background)
            .keyboardFocusRing(focused, shape)
            .border(1.dp, if (selected) AppleColors.HairlineActive else AppleColors.HairlineBorder, shape),
    ) {
        Layout(
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-details:${room.id}"))
                .focusRequester(trigger)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { this.selected = selected }
                .clickable(interaction, indication = null, role = Role.Button, onClick = onDetails),
            content = {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(avatar.dominantColor)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    if (avatar.bitmap != null) {
                        Image(avatar.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Text(avatar.glyph, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AppTooltip(label) {
                        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PlatformBadge(room.platform)
                        Text(room.roomId, style = TabularNumberStyle, fontSize = 12.sp, maxLines = 1,
                            color = AppleColors.LabelSecondary, overflow = TextOverflow.Ellipsis)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    badge()
                    if (detail.isNotBlank()) {
                        AppTooltip(detail) {
                            Text(detail, style = TabularNumberStyle, color = detailInk, fontSize = 12.sp,
                                lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    actions()
                }
            },
        ) { measurables, constraints ->
            val totalW = if (constraints.hasBoundedWidth) constraints.maxWidth else 670.dp.roundToPx()
            val narrow = totalW < 670.dp.roundToPx()
            val padH = 14.dp.roundToPx()
            val padV = 10.dp.roundToPx()
            val gap = 12.dp.roundToPx()
            val innerW = (totalW - padH * 2).coerceAtLeast(0)
            val actionWidthDp = when {
                row.activeRecording && narrow -> 196.dp
                row.activeRecording -> 224.dp
                narrow -> 164.dp
                else -> 194.dp
            }
            val actionW = actionWidthDp.roundToPx().coerceAtMost(innerW)
            val avatarSize = 40.dp.roundToPx()
            val maxInnerH = if (constraints.hasBoundedHeight) {
                (constraints.maxHeight - padV * 2).coerceAtLeast(0)
            } else {
                Constraints.Infinity
            }
            val remainingW = if (narrow) {
                (innerW - actionW - gap * 2).coerceAtLeast(0)
            } else {
                (innerW - avatarSize - actionW - gap * 3).coerceAtLeast(0)
            }
            val col1W = (remainingW * 0.43f).roundToInt()
            val col2W = (remainingW - col1W).coerceAtLeast(0)

            val avatarPlaceable = if (!narrow) {
                measurables[0].measure(Constraints.fixed(avatarSize, avatarSize))
            } else {
                null
            }
            val col1Placeable = measurables[1].measure(
                Constraints(minWidth = col1W, maxWidth = col1W, minHeight = 0, maxHeight = maxInnerH),
            )
            val col2Placeable = measurables[2].measure(
                Constraints(minWidth = col2W, maxWidth = col2W, minHeight = 0, maxHeight = maxInnerH),
            )
            val actionsPlaceable = measurables[3].measure(
                Constraints(minWidth = actionW, maxWidth = actionW, minHeight = 0, maxHeight = maxInnerH),
            )
            val contentH = maxOf(
                avatarPlaceable?.height ?: 0,
                col1Placeable.height,
                col2Placeable.height,
                actionsPlaceable.height,
            )
            val totalH = maxOf(72.dp.roundToPx(), contentH + padV * 2)
                .coerceIn(constraints.minHeight, constraints.maxHeight)

            layout(totalW.coerceIn(constraints.minWidth, constraints.maxWidth), totalH) {
                var x = padH
                if (avatarPlaceable != null) {
                    avatarPlaceable.placeRelative(x, (totalH - avatarPlaceable.height) / 2)
                    x += avatarPlaceable.width + gap
                }
                col1Placeable.placeRelative(x, (totalH - col1Placeable.height) / 2)
                x += col1W + gap
                col2Placeable.placeRelative(x, (totalH - col2Placeable.height) / 2)
                x += col2W + gap
                actionsPlaceable.placeRelative(x, (totalH - actionsPlaceable.height) / 2)
            }
        }
    }
}
