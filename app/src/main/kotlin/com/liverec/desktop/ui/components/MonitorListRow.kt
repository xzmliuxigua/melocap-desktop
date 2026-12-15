package com.liverec.desktop.ui.components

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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val background = when {
        selected -> AppleColors.AccentSoft
        !suppressHover && hovered -> AppleColors.CardHover
        else -> AppleColors.CardBackground
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth()
            .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-row:${room.id}"))
            .clip(shape).background(background)
            .keyboardFocusRing(focused, shape)
            .border(1.dp, if (selected) AppleColors.HairlineActive else AppleColors.HairlineBorder, shape),
    ) {
        val narrow = maxWidth < 670.dp
        val actionWidth = when {
            row.activeRecording && narrow -> 196.dp
            row.activeRecording -> 224.dp
            narrow -> 164.dp
            else -> 194.dp
        }
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-details:${room.id}"))
                .focusRequester(trigger)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { this.selected = selected }
                .clickable(interaction, indication = null, role = Role.Button, onClick = onDetails)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!narrow) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(avatar.dominantColor), contentAlignment = Alignment.Center) {
                    if (avatar.bitmap != null) {
                        Image(avatar.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Text(avatar.glyph, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Column(Modifier.weight(0.43f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppTooltip(label) {
                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlatformBadge(room.platform)
                    Text(room.roomId, style = TabularNumberStyle, fontSize = 12.sp, maxLines = 1,
                        color = AppleColors.LabelSecondary, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.weight(0.57f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                badge()
                if (detail.isNotBlank()) {
                    AppTooltip(detail) {
                        Text(detail, style = TabularNumberStyle, color = detailInk, fontSize = 12.sp,
                            lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row(Modifier.width(actionWidth), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                actions()
            }
        }
    }
}
