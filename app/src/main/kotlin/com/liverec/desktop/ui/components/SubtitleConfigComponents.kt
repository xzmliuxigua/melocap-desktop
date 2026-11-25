package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.StatusColors
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

enum class SubtitleBannerTone { INFO, SUCCESS, WARNING, ERROR }

internal fun copyToClipboard(text: String) {
    if (text.isBlank()) return
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}

@Composable
internal fun SubtitleSubPageHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DesktopSecondaryButton(
            onClick = onBack,
            contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                modifier = Modifier.size(15.dp),
                tint = AppleColors.LabelPrimary,
            )
            Spacer(Modifier.width(4.dp))
            Text("返回", fontSize = 12.sp, color = AppleColors.LabelPrimary)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = AppleColors.LabelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            trailing()
        }
    }
}

@Composable
internal fun SubtitleSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppleColors.LabelTertiary,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
internal fun SubtitleGroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun SubtitleDetailCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
internal fun SubtitleBrandAvatar(
    text: String,
    brandColor: Color,
    size: Dp = 36.dp,
    cornerRadius: Dp = 10.dp,
) {
    val label = text.ifBlank { "?" }
    val scale = when {
        label.length >= 4 -> 0.24f
        label.length == 3 -> 0.29f
        label.length == 2 -> 0.36f
        else -> 0.44f
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(brandColor.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = (size.value * scale).sp,
            fontWeight = FontWeight.Bold,
            color = brandColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun SubtitlePillBadge(
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = tint,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
internal fun SubtitleNoticeBanner(
    text: String,
    tone: SubtitleBannerTone,
    modifier: Modifier = Modifier,
) {
    val accent = when (tone) {
        SubtitleBannerTone.INFO -> AppleColors.Accent
        SubtitleBannerTone.SUCCESS -> AppleColors.SystemGreen
        SubtitleBannerTone.WARNING -> StatusColors.Queued
        SubtitleBannerTone.ERROR -> AppleColors.SystemRed
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(0.8.dp, accent.copy(alpha = 0.35f), AppDimens.RadiusControl),
        color = accent.copy(alpha = 0.08f),
        shape = AppDimens.RadiusControl,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = AppleColors.LabelPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

@Composable
internal fun <T> SubtitleTwoColumnGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    itemContent: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { item ->
                    itemContent(item, Modifier.weight(1f))
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun SubtitleEngineTile(
    title: String,
    miniSub: String,
    badge: String,
    brandColor: Color,
    avatarLetter: String,
    selected: Boolean,
    inUse: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusPill: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val borderColor by animateColorAsState(
        targetValue = when {
            selected -> brandColor
            hovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "tile_border",
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            selected -> brandColor.copy(alpha = 0.10f)
            hovered -> if (AppleColors.isDark) Color(0xFF21232C) else Color(0xFFF8F9FC)
            else -> AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "tile_bg",
    )

    Row(
        modifier = modifier
            .desktopPressScale(interaction, targetScale = 0.985f)
            .clip(AppDimens.RadiusCard)
            .background(bgColor)
            .border(if (selected) 1.5.dp else 0.8.dp, borderColor, AppDimens.RadiusCard)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SubtitleBrandAvatar(text = avatarLetter, brandColor = brandColor, size = 34.dp, cornerRadius = 9.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (inUse) {
                    SubtitlePillBadge(text = "当前", tint = AppleColors.SystemGreen)
                }
            }
            Text(
                text = miniSub,
                fontSize = 11.sp,
                color = AppleColors.LabelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (badge.isNotBlank()) {
                    Text(
                        text = badge,
                        fontSize = 10.5.sp,
                        color = brandColor,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                statusPill?.invoke()
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = brandColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun SubtitleFieldHeader(
    label: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.LabelSecondary,
        )
        if (!actionLabel.isNullOrBlank() && onActionClick != null) {
            Text(
                text = actionLabel,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.Accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onActionClick)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
internal fun SubtitleSecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    var revealed by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SubtitleFieldHeader(label = label, actionLabel = actionLabel, onActionClick = onActionClick)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            placeholder = { Text(placeholder, fontSize = 12.5.sp, color = AppleColors.LabelTertiary) },
            visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(
                    onClick = { revealed = !revealed },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        imageVector = if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (revealed) "隐藏密钥" else "显示密钥",
                        tint = AppleColors.LabelSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
            shape = AppDimens.RadiusControl,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AppleColors.Accent,
                unfocusedBorderColor = AppleColors.HairlineBorder,
                focusedTextColor = AppleColors.LabelPrimary,
                unfocusedTextColor = AppleColors.LabelPrimary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun SubtitleLabeledField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SubtitleFieldHeader(label = label, actionLabel = actionLabel, onActionClick = onActionClick)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            placeholder = { Text(placeholder, fontSize = 12.5.sp, color = AppleColors.LabelTertiary) },
            shape = AppDimens.RadiusControl,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AppleColors.Accent,
                unfocusedBorderColor = AppleColors.HairlineBorder,
                focusedTextColor = AppleColors.LabelPrimary,
                unfocusedTextColor = AppleColors.LabelPrimary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun SubtitleActionPair(
    secondaryLabel: String,
    onSecondary: () -> Unit,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryEnabled: Boolean = true,
    primaryEnabled: Boolean = true,
    primaryLoading: Boolean = false,
    secondaryDanger: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DesktopSecondaryButton(
            onClick = onSecondary,
            enabled = secondaryEnabled && !primaryLoading,
            danger = secondaryDanger,
            modifier = Modifier.height(34.dp),
        ) {
            Text(secondaryLabel, fontSize = 12.sp, maxLines = 1)
        }
        Button(
            onClick = onPrimary,
            enabled = primaryEnabled && !primaryLoading,
            shape = AppDimens.RadiusControl,
            colors = ButtonDefaults.buttonColors(
                containerColor = AppleColors.Accent,
                contentColor = Color.White,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            modifier = Modifier.height(34.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            if (primaryLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(primaryLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
