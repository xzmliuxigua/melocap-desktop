package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.core.UpdateMessageSegment
import com.liverec.desktop.core.isSafeHttpUrl
import com.liverec.desktop.core.parseUpdateMessageSegments
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 发现新版本时的更新弹窗（统一毛玻璃悬浮面板）。
 *
 * 支持正文内所有链接（Markdown 与纯网址）直接点击跳转、长说明滚动与文本选中复制，
 * 并自动聚合多条快捷跳转按钮，方便用户按需打开对应链接。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateDialog(
    updateInfo: RemoteUpdateInfo,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit = { DesktopUtils.openUrl(it) },
) {
    val resolvedLinks = remember(updateInfo) { updateInfo.resolvedLinks() }
    val showQuickLinks = resolvedLinks.isNotEmpty() && (
        resolvedLinks.size >= 2 ||
            updateInfo.links.isNotEmpty() ||
            resolvedLinks.any { it.url != updateInfo.primaryUrl }
        )
    val fallbackMessage = if (updateInfo.isDownloadAction) {
        tr("发现新版本，前往 GitHub 发布页查看更新内容并下载最新安装包。")
    } else {
        tr("发现新版本，快去看看最新介绍视频和获取方式吧！")
    }
    val displayMessage = updateInfo.message.ifBlank { fallbackMessage }
    val accentColor = AppleColors.Accent
    val annotatedMessage = remember(displayMessage, accentColor, onOpenUrl) {
        val segments = parseUpdateMessageSegments(displayMessage)
        buildAnnotatedString {
            for (segment in segments) {
                when (segment) {
                    is UpdateMessageSegment.PlainText -> append(segment.text)
                    is UpdateMessageSegment.Link -> {
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = segment.url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = accentColor,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                    hoveredStyle = SpanStyle(
                                        color = accentColor,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                ),
                                linkInteractionListener = {
                                    if (isSafeHttpUrl(segment.url)) {
                                        runCatching { onOpenUrl(segment.url) }
                                    }
                                },
                            ),
                        ) {
                            append(segment.displayText)
                        }
                    }
                }
            }
        }
    }

    DesktopModalDialog(
        onDismissRequest = {
            if (!updateInfo.forceUpdate) {
                onDismiss()
            }
        },
        title = updateInfo.title.ifBlank { tr("发现全新版本") },
        width = 500.dp,
        showCloseButton = !updateInfo.forceUpdate,
        dismissOnClickOutside = !updateInfo.forceUpdate,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val targetUrl = updateInfo.primaryUrl
                    if (isSafeHttpUrl(targetUrl)) {
                        runCatching { onOpenUrl(targetUrl) }
                    }
                    if (!updateInfo.forceUpdate) {
                        onDismiss()
                    }
                },
            ) {
                Text(
                    if (updateInfo.isDownloadAction) tr("前往下载新版本") else tr("去看看新视频"),
                    fontFamily = DesktopFontFamily,
                )
            }
        },
        dismissButton = if (!updateInfo.forceUpdate) {
            {
                DesktopSecondaryButton(onClick = onDismiss) {
                    Text(tr("稍后提醒"), fontFamily = DesktopFontFamily)
                }
            }
        } else {
            null
        },
    ) {
        if (updateInfo.versionName.isNotBlank()) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AppleColors.AccentSoft)
                    .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.28f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = tr("最新版本：{0}", updateInfo.versionName),
                    style = TabularNumberStyle,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.Accent,
                )
            }
        }
        val scrollState = rememberScrollState()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 300.dp),
        ) {
            SelectionContainer(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(end = if (scrollState.maxValue > 0) 10.dp else 0.dp),
            ) {
                Text(
                    text = annotatedMessage,
                    fontFamily = DesktopFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = AppleColors.LabelSecondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        if (showQuickLinks) {
            HorizontalDivider(
                color = AppleColors.HairlineBorder.copy(alpha = 0.55f),
                thickness = 0.6.dp,
            )
            Text(
                text = "相关链接",
                fontFamily = DesktopFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.LabelPrimary,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (link in resolvedLinks) {
                    DesktopSecondaryButton(
                        onClick = {
                            if (isSafeHttpUrl(link.url)) {
                                runCatching { onOpenUrl(link.url) }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Text(
                            text = link.label,
                            fontFamily = DesktopFontFamily,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
    }
}
