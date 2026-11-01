package com.liverec.desktop.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * 动态应用配色契约（支持方案 A 剪映暗黑风 与 方案 B macOS 磨砂白 一键即时无缝切换）。
 */
class AppColors(
    val isDark: Boolean,
    val windowBackground: Color,
    val sidebarBackground: Color,
    val cardBackground: Color,
    val surfaceElevated: Color,
    val surfaceHover: Color,
    val hairlineBorder: Color,
    val hairlineBorderLight: Color,
    val hairlineActive: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val labelQuaternary: Color,
)

// 方案 B：macOS 原生磨砂白 (Light Mode)
val LightAppColors = AppColors(
    isDark = false,
    windowBackground = Color(0xFFF6F7F9),   // 柔和浅曜银灰 (System Gray 6)
    sidebarBackground = Color(0xFFECEEF2),  // 侧边栏通透轻曜白
    cardBackground = Color(0xFFFFFFFF),     // 悬浮纯白卡片
    surfaceElevated = Color(0xFFF1F3F6),    // 浅层抬升面板/输入框内嵌底色
    surfaceHover = Color(0xFFE6E8ED),       // 悬浮高亮反馈态
    hairlineBorder = Color(0xFFE2E4EA),     // 柔和 1px 细线
    hairlineBorderLight = Color(0xFFD6D9E0),
    hairlineActive = Color(0x6634C759),
    labelPrimary = Color(0xFF191B1F),       // 一级主标题/正文
    labelSecondary = Color(0xFF5E6470),     // 二级辅助描述
    labelTertiary = Color(0xFF888F9D),      // 三级次要说明
    labelQuaternary = Color(0xFFA5ACB8),    // 四级弱文本
)

// 方案 A：剪映/OBS/Linear 专业深色流媒体工作室 (Dark Mode - 强烈推荐)
val DarkAppColors = AppColors(
    isDark = true,
    windowBackground = Color(0xFF0C0D10),   // 深邃纯净底板 (Obsidian Canvas)
    sidebarBackground = Color(0xFF131418),  // 侧边栏暗夜磨砂灰
    cardBackground = Color(0xFF191B22),     // 悬浮暗调卡片 (提升与底板的明度阶梯)
    surfaceElevated = Color(0xFF232630),    // 抬升/输入框底色
    surfaceHover = Color(0xFF2C303D),       // 悬浮高亮反馈态
    hairlineBorder = Color(0xFF272A35),     // 发丝细边框
    hairlineBorderLight = Color(0xFF353947),
    hairlineActive = Color(0x8030D158),
    labelPrimary = Color(0xFFF6F7F9),       // 高纯度主文字
    labelSecondary = Color(0xFFA1A7B5),     // 次级描述灰 (清晰不刺眼)
    labelTertiary = Color(0xFF6C7383),      // 弱化标注
    labelQuaternary = Color(0xFF454B57),    // 占位弱文本
)

val LocalAppColors = staticCompositionLocalOf { DarkAppColors }

/**
 * 苹果 macOS / 剪映专业暗黑风 统一色彩访问点。
 *
 * 核心语义属性通过 `@Composable get()` 动态读取当前活跃主题，
 * 全项目已有的 490+ 处 `AppleColors.*` 调用全部免改动自动支持暗黑/浅色即时无缝切换！
 */
object AppleColors {
    val isDark: Boolean @Composable get() = LocalAppColors.current.isDark

    val WindowBackground: Color @Composable get() = LocalAppColors.current.windowBackground
    val SidebarBackground: Color @Composable get() = LocalAppColors.current.sidebarBackground
    val CardBackground: Color @Composable get() = LocalAppColors.current.cardBackground
    val SurfaceElevated: Color @Composable get() = LocalAppColors.current.surfaceElevated
    val SurfaceHover: Color @Composable get() = LocalAppColors.current.surfaceHover
    val HairlineBorder: Color @Composable get() = LocalAppColors.current.hairlineBorder
    val HairlineBorderLight: Color @Composable get() = LocalAppColors.current.hairlineBorderLight
    val HairlineActive: Color @Composable get() = LocalAppColors.current.hairlineActive

    val LabelPrimary: Color @Composable get() = LocalAppColors.current.labelPrimary
    val LabelSecondary: Color @Composable get() = LocalAppColors.current.labelSecondary
    val LabelTertiary: Color @Composable get() = LocalAppColors.current.labelTertiary
    val LabelQuaternary: Color @Composable get() = LocalAppColors.current.labelQuaternary

    // 系统语义高亮色（双模共用，录制红与生机绿）
    val SystemGreen = Color(0xFF30D158)
    val SystemRed = Color(0xFFFF453A)
    val SystemBlue = Color(0xFF0A84FF)
    val SystemOrange = Color(0xFFFF9F0A)
    val SystemIndigo = Color(0xFF5E5CE6)
    val SystemTeal = Color(0xFF40C8E0)
    val SystemGray = Color(0xFF8E8E93)
}

/**
 * 语义化状态色彩兼容对象
 */
object StatusColors {
    val Recording = AppleColors.SystemRed
    val RecordingGlow = Color(0x33FF453A)
    val RecordingBg = Color(0x18FF453A)

    val Live = AppleColors.SystemGreen
    val LiveGlow = Color(0x3330D158)
    val LiveBg = Color(0x1830D158)

    val Queued = AppleColors.SystemOrange
    val QueuedBg = Color(0x18FF9F0A)

    val Conversion = AppleColors.SystemIndigo
    val Disk = AppleColors.SystemTeal
    val Offline = AppleColors.SystemGray
    val OfflineBg = Color(0x148E8E93)
    val Error = AppleColors.SystemRed

    val SurfaceLevel0: Color @Composable get() = AppleColors.WindowBackground
    val SurfaceLevel1: Color @Composable get() = AppleColors.CardBackground
    val SurfaceLevel2: Color @Composable get() = AppleColors.SurfaceElevated
    val SurfaceLevel3: Color @Composable get() = AppleColors.SurfaceHover

    val SurfaceBorder: Color @Composable get() = AppleColors.HairlineBorder
    val SurfaceBorderLight: Color @Composable get() = AppleColors.HairlineBorderLight
    val SurfaceBorderFocused = AppleColors.SystemGreen
}

/**
 * 现代化圆角与尺寸规格 (Continuous Squircles)
 */
object AppDimens {
    val RadiusCard = RoundedCornerShape(12.dp)
    val RadiusControl = RoundedCornerShape(8.dp)
    val RadiusPill = RoundedCornerShape(16.dp)
    val RadiusCircle = CircleShape

    val HeightControlLarge = 40.dp
    val HeightControlMedium = 34.dp
    val HeightControlSmall = 28.dp
}

val DesktopFontFamily = FontFamily.SansSerif

val TabularNumberStyle = TextStyle(
    fontFamily = DesktopFontFamily,
    fontFeatureSettings = "tnum",
)

@Composable
fun LiveRecDesktopTheme(
    isDark: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = if (isDark) DarkAppColors else LightAppColors
    val materialScheme = if (isDark) {
        darkColorScheme(
            primary = AppleColors.SystemGreen,
            onPrimary = Color.White,
            background = colors.windowBackground,
            onBackground = colors.labelPrimary,
            surface = colors.cardBackground,
            onSurface = colors.labelPrimary,
            surfaceVariant = colors.surfaceElevated,
            onSurfaceVariant = colors.labelSecondary,
            outline = colors.hairlineBorder,
            error = AppleColors.SystemRed,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = AppleColors.SystemGreen,
            onPrimary = Color.White,
            background = colors.windowBackground,
            onBackground = colors.labelPrimary,
            surface = colors.cardBackground,
            onSurface = colors.labelPrimary,
            surfaceVariant = colors.surfaceElevated,
            onSurfaceVariant = colors.labelSecondary,
            outline = colors.hairlineBorder,
            error = AppleColors.SystemRed,
            onError = Color.White,
        )
    }

    CompositionLocalProvider(LocalAppColors provides colors) {
        MaterialTheme(
            colorScheme = materialScheme,
            content = content,
        )
    }
}
