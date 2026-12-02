package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppleColors

/** 一体化 56.dp 桌面顶栏：左标题/副标 + 空白区内置无边框窗口拖拽，右侧页级动作与原生窗控按键。 */
@Composable
fun DesktopTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val chromeActions = LocalWindowChromeActions.current
    Column(modifier = modifier.fillMaxWidth().background(Color.Transparent)) {
        WindowDragHandleArea(
            modifier = Modifier.fillMaxWidth().height(56.dp),
            onDoubleClick = chromeActions?.onToggleMaximize,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(start = 24.dp, end = if (chromeActions != null) 14.dp else 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (onBack != null) {
                        DesktopSecondaryButton(
                            onClick = onBack,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                                modifier = Modifier.size(14.dp),
                                tint = AppleColors.LabelPrimary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("返回", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                        }
                    }
                    Text(
                        text = title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.25).sp,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    subtitle?.takeIf { it.isNotBlank() }?.let { text ->
                        Box(
                            modifier = Modifier
                                .width(1.5.dp)
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(AppleColors.HairlineBorderLight),
                        )
                        Text(
                            text = text,
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    actions()
                    if (chromeActions != null) {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .width(0.8.dp)
                                .height(16.dp)
                                .background(AppleColors.HairlineBorderLight.copy(alpha = 0.7f)),
                        )
                        WindowCaptionButtons()
                    }
                }
            }
        }
        HorizontalDivider(color = AppleColors.HairlineBorder.copy(alpha = 0.82f), thickness = 0.7.dp)
    }
}

/** Consistent title, optional breadcrumb/description, and a trailing action slot for app pages. */
@Composable
fun DesktopPageHeader(
    title: String,
    description: String?,
    breadcrumb: String?,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        breadcrumb?.takeIf { it.isNotBlank() }?.let { text ->
            StudioBreadcrumb(text)
            Spacer(Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                androidx.compose.material3.Text(
                    text = title,
                    fontSize = 20.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                description?.takeIf { it.isNotBlank() }?.let { text ->
                    Spacer(Modifier.height(3.dp))
                    androidx.compose.material3.Text(
                        text = text,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}
