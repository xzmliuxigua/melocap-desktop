package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.translate.SubtitleBridge
import com.liverec.desktop.ui.theme.AppleColors
import java.io.File

/**
 * 生成翻译字幕前的确认。
 *
 * 为什么要弹这个而不是直接开工：压制要把整条视频重编码一遍，
 * 几十分钟的录播可能要跑很久，磁盘也会多一份。它不能是一个
 * 误触就开始的默认行为。
 */
@Composable
fun SubtitleTranslateDialog(
    video: File,
    onDismiss: () -> Unit,
    onConfirm: (burn: Boolean) -> Unit,
) {
    // 默认不压制：只出 .srt 是几秒的事，压制是几分钟的事
    var burn by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("生成翻译字幕", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = video.name,
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    maxLines = 2,
                )
                Text(
                    text = "识别画面里的语音并翻译，字幕会存为与视频同名的 .srt，" +
                        "双击视频时播放器会自动挂载。",
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = burn, onValueChange = { burn = it })
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = burn, onCheckedChange = { burn = it })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("另存一份压到画面的版本", fontSize = 13.sp)
                        Text(
                            text = SubtitleBridge.burnedFor(video).name,
                            fontSize = 10.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }

                if (burn) {
                    Text(
                        text = "需要把整条视频重编码一遍，耗时可能比识别本身还长。",
                        fontSize = 11.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(burn) }) { Text("开始") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
