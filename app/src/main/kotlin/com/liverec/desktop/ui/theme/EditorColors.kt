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
    val waveformFill: Color = Color(0xFF5CE1A6),
    val waveformMuted: Color = Color(0xFF6B7280),
    val rulerHover: Color = Color(0xFF94A3B8),
    val seam: Color = Color(0xFF0D0D0D),
    val textTertiary: Color = Color(0xFF6E6E6E),
)

/** 剪辑工作台深色主题（对齐剪映 12.0 中性炭黑 + 克制青蓝单主色）。 */
val DarkEditorPalette = EditorPalette(
    isDark = true,
    background = Color(0xFF141414),
    panel = Color(0xFF1B1B1B),
    raised = Color(0xFF242424),
    hover = Color(0xFF2D2D2D),
    track = Color(0xFF171717),
    inputBackground = Color(0xFF141414),
    overlaySurface = Color(0xF51D1D1D),
    clipBase = Color(0xFF242424),
    clipStroke = Color(0xFF00C1CD),
    accent = Color(0xFF00C1CD),
    accentSoft = Color(0xFF122E31),
    onAccent = Color(0xFF051A1C),
    textPrimary = Color(0xFFEDEDED),
    textSecondary = Color(0xFF9E9E9E),
    playhead = Color(0xFFEDEDED),
    divider = Color(0xFF262626),
    danger = Color(0xFFF07C75),
    warning = Color(0xFFE0A44B),
    snapGuide = Color(0xFF00C1CD),
    subtitleClipBase = Color(0xFF332712),
    subtitleClipStroke = Color(0xFFD9A441),
    subtitleClipSelected = Color(0xFFF3CF87),
    waveformFill = Color(0xFFA6A6A6),
    waveformMuted = Color(0xFF5C5C5C),
    rulerHover = Color(0xFF8A8A8A),
    seam = Color(0xFF0D0D0D),
    textTertiary = Color(0xFF949494),
)

/** 剪辑工作台浅色主题（中性清润剪辑台，所有文本与导引线对比度 ≥ 4.5:1）。 */
val LightEditorPalette = EditorPalette(
    isDark = false,
    background = Color(0xFFF0F2F5),
    panel = Color(0xFFFFFFFF),
    raised = Color(0xFFF2F3F6),
    hover = Color(0xFFE7E9EE),
    track = Color(0xFFF6F7F9),
    inputBackground = Color(0xFFF2F3F6),
    overlaySurface = Color(0xF7FFFFFF),
    clipBase = Color(0xFFE6E9EE),
    clipStroke = Color(0xFF00656D),
    accent = Color(0xFF00656D),
    accentSoft = Color(0xFFE0F3F5),
    onAccent = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF17191F),
    textSecondary = Color(0xFF4F5663),
    playhead = Color(0xFF17191F),
    divider = Color(0xFFE3E5EA),
    danger = Color(0xFF9E1E16),
    warning = Color(0xFF8C4B00),
    snapGuide = Color(0xFF005B63),
    subtitleClipBase = Color(0xFFFBF0D9),
    subtitleClipStroke = Color(0xFFB07610),
    subtitleClipSelected = Color(0xFF7D5106),
    waveformFill = Color(0xFF6E7685),
    waveformMuted = Color(0xFFA3A9B5),
    rulerHover = Color(0xFF5A6270),
    seam = Color(0xFFE2E4E9),
    textTertiary = Color(0xFF5D6573),
)

/** 剪辑工作台统一圆角与缝隙规格（仅 2 档圆角：控件 6dp / 弹层 10dp；缝隙 4dp）。 */
object EditorDimens {
    val Seam = 4.dp
    val RadiusControl = RoundedCornerShape(6.dp)
    val RadiusOverlay = RoundedCornerShape(10.dp)
}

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
    val Seam: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.seam
    val TextTertiary: Color @Composable @ReadOnlyComposable get() = LocalEditorColors.current.textTertiary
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
    val appColors = remember(editorPalette) {
        AppColors(
            isDark = editorPalette.isDark,
            windowBackground = editorPalette.background,
            sidebarBackground = editorPalette.track,
            cardBackground = editorPalette.panel,
            subPanelBackground = editorPalette.track,
            surfaceElevated = editorPalette.raised,
            surfaceHover = editorPalette.hover,
            hairlineBorder = editorPalette.divider,
            hairlineBorderLight = editorPalette.hover,
            hairlineActive = editorPalette.accent.copy(alpha = 0.55f),
            labelPrimary = editorPalette.textPrimary,
            labelSecondary = editorPalette.textSecondary,
            labelTertiary = editorPalette.textTertiary,
            labelQuaternary = editorPalette.textTertiary,
            cardHover = editorPalette.hover,
            popoverSurface = editorPalette.overlaySurface,
            inputWell = editorPalette.inputBackground,
            inputWellHover = editorPalette.raised,
            inputWellFocused = editorPalette.raised,
            accentHover = editorPalette.accent,
            infoText = editorPalette.accent,
        )
    }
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
                small = EditorDimens.RadiusControl,
                medium = EditorDimens.RadiusOverlay,
                large = EditorDimens.RadiusOverlay,
            ),
            content = {
                CompositionLocalProvider(LocalContentColor provides editorPalette.textPrimary) {
                    ProvideTextStyle(value = DesktopTypography.bodyMedium, content = content)
                }
            },
        )
    }
}
