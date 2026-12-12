package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily

/**
 * 紧凑桌面端搜索框：解决 Material3 `OutlinedTextField` 在 `36~38dp` 工具栏高度下文本基线与占位符被垂直裁切的问题。
 * 支持悬浮反馈、焦点动画边框与 `Esc` 一键清空。
 */
@Composable
fun AppSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    shape: Shape = AppDimens.RadiusControl,
) {
    val focusInteraction = remember { MutableInteractionSource() }
    val hoverInteraction = remember { MutableInteractionSource() }
    val isFocused by focusInteraction.collectIsFocusedAsState()
    val isHovered by hoverInteraction.collectIsHoveredAsState()

    val borderColor by animateColorAsState(
        targetValue = when {
            isFocused -> AppleColors.Accent
            isHovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = tween(140),
        label = "search_border",
    )

    Row(
        modifier = modifier
            .height(AppDimens.HeightControlMedium)
            .clip(shape)
            .background(AppleColors.CardBackground)
            .border(if (isFocused) 1.2.dp else 0.8.dp, borderColor, shape)
            .hoverable(hoverInteraction)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = if (isFocused) AppleColors.Accent else AppleColors.LabelTertiary,
        )

        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            interactionSource = focusInteraction,
            textStyle = TextStyle(
                fontFamily = DesktopFontFamily,
                fontSize = 12.5.sp,
                color = AppleColors.LabelPrimary,
            ),
            cursorBrush = SolidColor(AppleColors.Accent),
            modifier = Modifier
                .weight(1f)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && value.isNotEmpty()) {
                        onValueChange("")
                        true
                    } else {
                        false
                    }
                },
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 12.sp,
                            color = AppleColors.LabelTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )

        if (value.isNotEmpty()) {
            val ms = LocalAppStrings.current.monitor
            AppTooltip(ms.searchClearTooltip) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(AppleColors.CardBackground.copy(alpha = 0.7f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onValueChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = ms.searchClearDesc,
                        modifier = Modifier.size(12.dp),
                        tint = AppleColors.LabelSecondary,
                    )
                }
            }
        }
    }
}
