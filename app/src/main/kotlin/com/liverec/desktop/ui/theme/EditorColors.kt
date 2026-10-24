package com.liverec.desktop.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 剪辑工作台的深色 token。
 *
 * 只给剪辑页用（`EditorTheme` 局部包裹），其他页面仍是浅色 Apple 主题 ——
 * 剪映是深色，而剪辑时画面本身才是最亮的东西，深底能把注意力留在预览上。
 *
 * 全部集中在这里：想切回浅色只改这一个文件，不用去 Screen 里翻硬编码色值
 * （AGENTS.md §5.1 禁止在 Screen 里写字面十六进制）。
 */
object EditorColors {
    val Background = Color(0xFF1B1B1F)
    val Panel = Color(0xFF242428)
    val Raised = Color(0xFF2B2B31)
    val Track = Color(0xFF202024)
    val ClipBase = Color(0xFF2B3A3A)
    val ClipStroke = Color(0xFF34C759)
    val Accent = Color(0xFF34C759)
    val TextPrimary = Color(0xFFE5E5EA)
    val TextSecondary = Color(0xFF9A9AA2)
    val Playhead = Color(0xFFFF3B30)
    val Divider = Color(0xFF32323A)
    val Danger = Color(0xFFFF453A)
}

/** 深色工作区外壳。只包住剪辑页，别在 MainWindow 顶层用。 */
@Composable
fun EditorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = EditorColors.Accent,
            onPrimary = Color(0xFF08170C),
            background = EditorColors.Background,
            onBackground = EditorColors.TextPrimary,
            surface = EditorColors.Panel,
            onSurface = EditorColors.TextPrimary,
            surfaceVariant = EditorColors.Raised,
            onSurfaceVariant = EditorColors.TextSecondary,
            outline = EditorColors.Divider,
            error = EditorColors.Danger,
        ),
        content = content,
    )
}
