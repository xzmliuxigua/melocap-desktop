package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liverec.desktop.core.RemoteUpdateInfo
import java.awt.Desktop
import java.net.URI

/**
 * 发现新版本时的引流弹窗。
 *
 * 不在客户端内直接下载安装，而是引导用户跳转发布页查看更新演示与获取链接。
 */
@Composable
fun UpdateDialog(
    updateInfo: RemoteUpdateInfo,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {
            if (!updateInfo.forceUpdate) {
                onDismiss()
            }
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = updateInfo.title.ifBlank { "🎉 发现全新版本！" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (updateInfo.versionName.isNotBlank()) {
                    Text(
                        text = "最新版本：${updateInfo.versionName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = updateInfo.message.ifBlank {
                        "发现新版本，快去看看最新介绍视频和获取方式吧！"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val targetUrl = updateInfo.videoUrl
                    if (targetUrl.isNotBlank()) {
                        runCatching { Desktop.getDesktop().browse(URI(targetUrl)) }
                    }
                    if (!updateInfo.forceUpdate) {
                        onDismiss()
                    }
                },
            ) {
                Text("去看看新视频")
            }
        },
        dismissButton = {
            if (!updateInfo.forceUpdate) {
                TextButton(onClick = onDismiss) { Text("稍后提醒") }
            }
        },
    )
}
