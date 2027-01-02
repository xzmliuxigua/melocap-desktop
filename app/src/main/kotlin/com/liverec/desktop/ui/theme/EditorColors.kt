package com.liverec.desktop.ui.theme

import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.components.AppleContextMenuRepresentation

/**
 * 剪辑工作台深/浅双主题调色板契约。
 *
 * 保持 `EditorColors.*` 语义访问点不变：
 * - 在 `EditorTheme` 内部自动跟随主应用 `LocalAppColors`（深/浅双主题无缝切换，右键菜单同步适配）；
 * - 在播放器暗色视频 HUD 等未包裹 `EditorTheme` 的调用方，默认落到 [DarkEditorPalette] 保证暗底高对比度。
 */
@Immutable
data class EditorPalette(
    val isDark: Boolean,
    val background: Color,
    val panel: Color,
    val raised: Color,
    val hover: Color,
    val track: Color,
    val inputBackground: Color,
    val overlaySurface: Color,
    val clipBase: Color,
    val clipStroke: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val playhead: Color,
    val divider: Color,
    val danger: Color,
    val warning: Color,
    val snapGuide: Color = Color(0xFF38BDF8),
    val subtitleClipBase: Color = Color(0xFF362810),
    val subtitleClipStroke: Color = Color(0xFFF5B041),
    val subtitleClipSelected: Color = Color(0xFFFFD07B),
    val waveformFill: Color = Color(0xFF34D399),
    val waveformMuted: Color = Color(0xFF6B7280),
    val rulerHover: Color = Color(0xFF94A3B8),
)

/** 剪辑工作台深色主题（与主应用统一的深邃黑曜舞台 + 克制西瓜翡翠）。 */
val DarkEditorPalette = EditorPalette(
    isDark = true,
    background = Color(0xFF0C0E14),
    panel = Color(0xFF141720),
    raised = Color(0xFF1E2330),
    hover = Color(0xFF283040),
    track = Color(0xFF10131A),
    inputBackground = Color(0xFF11141C),
    overlaySurface = Color(0xF5161A24),
    clipBase = Color(0xFF122921),
    clipStroke = Color(0xFF2EC98A),
    accent = Color(0xFF2EC98A),
    accentSoft = Color(0xFF132D24),
    onAccent = Color(0xFF042216),
    textPrimary = Color(0xFFF4F6FA),
    textSecondary = Color(0xFFB8C2D2),
    playhead = Color(0xFFF04438),
    divider = Color(0xFF262D3B),
    danger = Color(0xFFFF7A73),
    warning = Color(0xFFFFB84D),
    snapGuide = Color(0xFF38BDF8),
    subtitleClipBase = Color(0xFF362810),
    subtitleClipStroke = Color(0xFFF5B041),
    subtitleClipSelected = Color(0xFFFFD07B),
    waveformFill = Color(0xFF34D399),
    waveformMuted = Color(0xFF6B7280),
    rulerHover = Color(0xFF94A3B8),
)

/** 剪辑工作台浅色主题（与主应用统一的冷雾白舞台 + 克制西瓜翡翠，所有文本与导引线对比度 ≥ 4.5:1）。 */
val LightEditorPalette = EditorPalette(
    isDark = false,
    background = Color(0xFFF3F5F8),
    panel = Color(0xFFFFFFFF),
    raised = Color(0xFFE7ECF3),
    hover = Color(0xFFDCE3EE),
    track = Color(0xFFF7F9FC),
    inputBackground = Color(0xFFF4F6FA),
    overlaySurface = Color(0xF7FFFFFF),
    clipBase = Color(0xFFE0F4EC),
    clipStroke = Color(0xFF0B754E),
    accent = Color(0xFF0B754E),
    accentSoft = Color(0xFFE3F5EC),
    onAccent = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF141B24),
    textSecondary = Color(0xFF475264),
    playhead = Color(0xFFD92D20),
    divider = Color(0xFFD6DDE7),
    danger = Color(0xFFB8251C),
    warning = Color(0xFF8C4B00),
    snapGuide = Color(0xFF0369A1),
    subtitleClipBase = Color(0xFFFEF3C7),
    subtitleClipStroke = Color(0xFFB45309),
    subtitleClipSelected = Color(0xFF92400E),
    waveformFill = Color(0xFF0D8A5B),
    waveformMuted = Color(0xFF9CA3AF),
    rulerHover = Color(0xFF475569),
)

val LocalEditorColors = staticCompositionLocalOf { DarkEditorPalette }

/**
 * 剪辑工作台统一语义色访问点（AGENTS.md §5.1 禁止在 Screen 内硬编码十六进制色值）。
 */
object EditorColors {
    val isDark: Boolean @Composable @ReadOnlyComposable get() = LocalEditorColors.current.isDark
    val Background: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.background
    val Panel: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.panel
    val Raised: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.raised
    val Hover: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.hover
    val Track: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.track
    val InputBackground: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.inputBackground
    val OverlaySurface: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.overlaySurface
    val ClipBase: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.clipBase
    val ClipStroke: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.clipStroke
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.accent
    val AccentSoft: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.accentSoft
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.onAccent
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.textPrimary
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.textSecondary
    val Playhead: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.playhead
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.divider
    val Danger: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.danger
    val Warning: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.warning
    val SnapGuide: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.snapGuide
    val SubtitleClipBase: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.subtitleClipBase
    val SubtitleClipStroke: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.subtitleClipStroke
    val SubtitleClipSelected: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.subtitleClipSelected
    val WaveformFill: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.waveformFill
    val WaveformMuted: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.waveformMuted
    val RulerHover: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.rulerHover
}

/**
 * 剪辑工作区主题外壳：自动跟随主应用深/浅主题，同步提供 `LocalEditorColors`、
 * `LocalAppColors`、`LocalContextMenuRepresentation` 与 Material3 色彩体系，
 * 杜绝浅色模式下右键菜单出现白底白字或进出工作台闪烁。
 */
@Composable
fun EditorTheme(
    isDark: Boolean = LocalAppColors.current.isDark,
    content: @Composable () -> Unit,
) {
    val editorPalette = if (isDark) DarkEditorPalette else LightEditorPalette
    val appColors = if (isDark) DarkAppColors else LightAppColors
    val contextMenuRep = remember(isDark) { AppleContextMenuRepresentation(isDark) }
    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = editorPalette.accent,
            secondary = editorPalette.accent,
            onPrimary = editorPalette.onAccent,
            background = editorPalette.background,
            onBackground = editorPalette.textPrimary,
            surface = editorPalette.panel,
            onSurface = editorPalette.textPrimary,
            surfaceVariant = editorPalette.raised,
            onSurfaceVariant = editorPalette.textSecondary,
            outline = editorPalette.divider,
            error = editorPalette.danger,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = editorPalette.accent,
            secondary = editorPalette.accent,
            onPrimary = editorPalette.onAccent,
            background = editorPalette.background,
            onBackground = editorPalette.textPrimary,
            surface = editorPalette.panel,
            onSurface = editorPalette.textPrimary,
            surfaceVariant = editorPalette.raised,
            onSurfaceVariant = editorPalette.textSecondary,
            outline = editorPalette.divider,
            error = editorPalette.danger,
            onError = Color.White,
        )
    }

    CompositionLocalProvider(
        LocalAppColors provides appColors,
        LocalEditorColors provides editorPalette,
        LocalContextMenuRepresentation provides contextMenuRep,
        LocalContentColor provides editorPalette.textPrimary,
    ) {
        MaterialTheme(
            typography = DesktopTypography,
            colorScheme = colorScheme,
            shapes = Shapes(
                small = AppDimens.RadiusControl,
                medium = AppDimens.RadiusCard,
                large = RoundedCornerShape(14.dp),
            ),
            content = {
                CompositionLocalProvider(LocalContentColor provides editorPalette.textPrimary) {
                    ProvideTextStyle(value = DesktopTypography.bodyMedium, content = content)
                }
            },
        )
    }
}
