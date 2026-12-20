package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 发现新版本时的引流弹窗（统一毛玻璃悬浮面板）。
 *
 * 不在客户端内直接下载安装，而是引导用户跳转发布页查看更新演示与获取链接。
 */
@Composable
fun UpdateDialog(
    updateInfo: RemoteUpdateInfo,
    onDismiss: () -> Unit,
) {
    DesktopModalDialog(
        onDismissRequest = {
            if (!updateInfo.forceUpdate) {
                onDismiss()
            }
        },
        title = updateInfo.title.ifBlank { tr("发现全新版本") },
        width = 440.dp,
        showCloseButton = !updateInfo.forceUpdate,
        dismissOnClickOutside = !updateInfo.forceUpdate,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    val targetUrl = updateInfo.primaryUrl
                    if (targetUrl.isNotBlank()) {
                        runCatching { DesktopUtils.openUrl(targetUrl) }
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
        Text(
            text = updateInfo.message.ifBlank {
                if (updateInfo.isDownloadAction) {
                    tr("发现新版本，前往 GitHub 发布页查看更新内容并下载最新安装包。")
                } else {
                    tr("发现新版本，快去看看最新介绍视频和获取方式吧！")
                }
            },
            fontFamily = DesktopFontFamily,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = AppleColors.LabelSecondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
