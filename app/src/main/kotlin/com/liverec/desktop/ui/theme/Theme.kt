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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight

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
    windowBackground = Color(0xFFF5F6F9),   // 清爽中性浅底
    sidebarBackground = Color(0xFFEEF0F5),  // 侧边栏柔和浅雾灰
    cardBackground = Color(0xFFFFFFFF),     // 纯净白卡片
    surfaceElevated = Color(0xFFE6E9F0),    // 控件/输入框内嵌底色
    surfaceHover = Color(0xFFDCE0E8),       // 悬浮高亮反馈态
    hairlineBorder = Color(0xFFDFE3EB),     // 柔和 1px 细线
    hairlineBorderLight = Color(0xFFCAD1DE),
    hairlineActive = Color(0x660E744E),
    labelPrimary = Color(0xFF151922),       // 一级主标题/正文
    labelSecondary = Color(0xFF555F71),     // 二级辅助描述
    labelTertiary = Color(0xFF707B8E),      // 三级次要说明
    labelQuaternary = Color(0xFF96A0B2),    // 四级弱文本
)

// 方案 A：剪映/OBS/Linear 专业深色流媒体工作室 (Dark Mode - 强烈推荐)
val DarkAppColors = AppColors(
    isDark = true,
    windowBackground = Color(0xFF111317),   // 纯净深炭底板 (Neutral Obsidian)
    sidebarBackground = Color(0xFF161920),  // 侧边栏深邃静谧灰
    cardBackground = Color(0xFF1C2028),     // 抬升卡片 (与底板清晰分层)
    surfaceElevated = Color(0xFF242933),    // 控件/输入框底色
    surfaceHover = Color(0xFF2C323F),       // 悬浮高亮反馈态
    hairlineBorder = Color(0xFF2B313D),     // 发丝细边框
    hairlineBorderLight = Color(0xFF3E4656),
    hairlineActive = Color(0x7842D697),
    labelPrimary = Color(0xFFECEFF4),       // 高纯度主文字
    labelSecondary = Color(0xFFA0A9B8),     // 次级描述灰 (清晰不刺眼)
    labelTertiary = Color(0xFF7D8798),      // 弱化标注
    labelQuaternary = Color(0xFF565F6F),    // 占位弱文本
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

    // 系统语义高亮色（双模共用，录制红与西瓜翠绿）
    val SystemGreen = Color(0xFF0E744E)
    val AccentDark = Color(0xFF42D697)
    val Accent: Color @Composable get() = if (isDark) AccentDark else SystemGreen
    val AccentSoft: Color @Composable get() = if (isDark) Color(0xFF183529) else Color(0xFFE1F3EB)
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

    val Info = AppleColors.SystemBlue
    val InfoBg = Color(0x180A84FF)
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
    val SurfaceBorderFocused: Color @Composable get() = AppleColors.Accent
}

/**
 * 现代化圆角与尺寸规格 (Continuous Squircles)
 */
object AppDimens {
    val RadiusCard = RoundedCornerShape(10.dp)
    val RadiusControl = RoundedCornerShape(7.dp)
    val RadiusPill = RoundedCornerShape(7.dp)
    val RadiusCircle = CircleShape

    val HeightControlLarge = 40.dp
    val HeightControlMedium = 34.dp
    val HeightControlSmall = 28.dp
}

// Compose Desktop 必须显式指定 Windows UI 中文字体；SansSerif 在不同运行环境
// 可能回退到另一套拉丁字体，造成中文、英文和数字的字面风格不一致。
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val DesktopFontFamily = FontFamily("Microsoft YaHei UI")

val DesktopTypography: androidx.compose.material3.Typography by lazy {
    fun text(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
        fontFamily = DesktopFontFamily,
        fontSize = size.sp,
        lineHeight = height.sp,
        fontWeight = weight,
        letterSpacing = 0.sp,
    )
    androidx.compose.material3.Typography(
        displayLarge = text(42, 52), displayMedium = text(36, 46), displaySmall = text(30, 40),
        headlineLarge = text(28, 38, FontWeight.Bold),
        headlineMedium = text(24, 34, FontWeight.Bold), headlineSmall = text(20, 28, FontWeight.Bold),
        titleLarge = text(18, 26, FontWeight.Bold), titleMedium = text(15, 22, FontWeight.Bold),
        titleSmall = text(13, 20, FontWeight.Bold),
        bodyLarge = text(14, 21), bodyMedium = text(13, 20), bodySmall = text(12, 18),
        labelLarge = text(13, 18), labelMedium = text(12, 17), labelSmall = text(11, 16),
    )
}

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
            primary = AppleColors.AccentDark,
            secondary = AppleColors.AccentDark,
            onPrimary = Color(0xFF0A1F16),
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
            secondary = AppleColors.SystemGreen,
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
            typography = DesktopTypography,
            shapes = androidx.compose.material3.Shapes(
                small = AppDimens.RadiusControl,
                medium = AppDimens.RadiusCard,
                large = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            ),
            content = content,
        )
    }
}
