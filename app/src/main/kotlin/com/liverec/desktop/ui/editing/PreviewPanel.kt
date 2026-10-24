package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.io.File
import java.util.Locale

/**
 * 中栏预览：选中片段的第一帧 + 时间码 + 播放。
 *
 * 这里**不是**内嵌播放器（那要一套新的解码组件），而是「导出前先看一眼」的最小闭环：
 * 点播放仍走全屏播放器，看完返回还在原处。
 */
@Composable
fun PreviewPanel(
    coverPath: File?,
    label: String,
    playheadMs: Long,
    totalMs: Long,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmap = rememberFileBitmap(coverPath)

    Surface(color = EditorColors.Panel, shape = AppDimens.RadiusCard, modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(text = label.ifEmpty { "无预览" }, color = EditorColors.TextSecondary, fontSize = 13.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = timecode(playheadMs),
                    color = EditorColors.TextPrimary,
                    fontSize = 13.sp,
                    style = TabularNumberStyle,
                )
                IconButton(onClick = onPlay, modifier = Modifier.padding(horizontal = 10.dp).size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "播放成片",
                        tint = EditorColors.Accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text(
                    text = timecode(totalMs),
                    color = EditorColors.TextSecondary,
                    fontSize = 13.sp,
                    style = TabularNumberStyle,
                )
            }

            Text(
                text = label,
                color = EditorColors.TextSecondary,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** `hh:mm:ss`。剪辑页里时间码必须等宽，否则数字跳动时整行会左右抖。 */
internal fun timecode(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
    return String.format(
        Locale.ROOT,
        "%02d:%02d:%02d",
        totalSeconds / 3600,
        (totalSeconds % 3600) / 60,
        totalSeconds % 60,
    )
}
