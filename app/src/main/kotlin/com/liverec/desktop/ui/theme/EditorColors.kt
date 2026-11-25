package com.liverec.desktop.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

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
    val Background = Color(0xFF0E1015)
    val Panel = Color(0xFF151820)
    val Raised = Color(0xFF202430)
    val Track = Color(0xFF12141B)
    val ClipBase = Color(0xFF132A1C)
    val ClipStroke = Color(0xFF34C759)
    val Accent = Color(0xFF34C759)
    val AccentSoft = Color(0xFF132D1D)
    val OnAccent = Color(0xFF051C0B)
    val TextPrimary = Color(0xFFF3F4F8)
    val TextSecondary = Color(0xFF989CAB)
    val Playhead = Color(0xFFFF453A)
    val Divider = Color(0xFF252936)
    val Danger = Color(0xFFFF5247)
}

/** 深色工作区外壳。只包住剪辑页，别在 MainWindow 顶层用。 */
@Composable
fun EditorTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppColors provides DarkAppColors) {
        MaterialTheme(
            typography = DesktopTypography,
            colorScheme = darkColorScheme(
                primary = EditorColors.Accent,
                onPrimary = EditorColors.OnAccent,
                background = EditorColors.Background,
                onBackground = EditorColors.TextPrimary,
                surface = EditorColors.Panel,
                onSurface = EditorColors.TextPrimary,
                surfaceVariant = EditorColors.Raised,
                onSurfaceVariant = EditorColors.TextSecondary,
                outline = EditorColors.Divider,
                error = EditorColors.Danger,
            ),
            shapes = androidx.compose.material3.Shapes(
                small = AppDimens.RadiusControl,
                medium = AppDimens.RadiusCard,
                large = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            ),
            content = {
                CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides EditorColors.TextPrimary) {
                    ProvideTextStyle(value = DesktopTypography.bodyMedium, content = content)
                }
            },
        )
    }
}
