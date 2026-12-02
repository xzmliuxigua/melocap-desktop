package com.liverec.desktop.ui.theme

import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.liverec.desktop.ui.components.AppleContextMenuRepresentation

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

// 西瓜清润浅色主题 (Light Mode — 对齐移动端清润薄荷卡片阶梯)
val LightAppColors = AppColors(
    isDark = false,
    windowBackground = Color(0xFFF5F6FA),   // 清润灰白画布
    sidebarBackground = Color(0xFFECEFF4),  // 侧边栏柔和薄荷雾灰
    cardBackground = Color(0xFFFFFFFF),     // 纯净白浮层卡片
    surfaceElevated = Color(0xFFE3E7EE),    // 控件/分段槽底色
    surfaceHover = Color(0xFFD8DDE6),       // 悬浮反馈态
    hairlineBorder = Color(0xFFE3E6EE),     // 极细柔边
    hairlineBorderLight = Color(0xFFD1D6E0),
    hairlineActive = Color(0x59156E25),
    labelPrimary = Color(0xFF0D0D12),       // 一级墨黑文本
    labelSecondary = Color(0xFF5E606B),     // 二级描述
    labelTertiary = Color(0xFF7D808D),      // 三级次要说明
    labelQuaternary = Color(0xFFA8ABB6),    // 四级占位弱文本
)

// 西瓜清润深色主题 (Dark Mode — 对齐移动端极夜墨黑)
val DarkAppColors = AppColors(
    isDark = true,
    windowBackground = Color(0xFF0E0F14),   // 极夜墨黑画布
    sidebarBackground = Color(0xFF14151C),  // 侧边栏深炭蓝灰
    cardBackground = Color(0xFF1A1B22),     // 卡片抬升层
    surfaceElevated = Color(0xFF22242E),    // 控件/分段槽底色
    surfaceHover = Color(0xFF2B2D3A),       // 悬浮反馈态
    hairlineBorder = Color(0xFF262834),     // 发丝细边框
    hairlineBorderLight = Color(0xFF363949),
    hairlineActive = Color(0x7834C759),
    labelPrimary = Color(0xFFF2F2F5),       // 高纯度主文字
    labelSecondary = Color(0xFFA0A0AE),     // 次级描述灰
    labelTertiary = Color(0xFF7B7D8E),      // 弱化标注
    labelQuaternary = Color(0xFF595B6A),    // 占位弱文本
)

val LocalAppColors = staticCompositionLocalOf { DarkAppColors }

/**
 * Apple macOS Sequoia 极简风统一色彩访问点。
 *
 * 核心语义属性通过 `@Composable get()` 动态读取当前活跃主题，
 * 全项目已有的 `AppleColors.*` 调用全部自动支持深浅即时无缝切换。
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

    // 西瓜皮绿主点缀色 + 在线/录制语义色
    val AccentLight = Color(0xFF156E25)
    val AccentDark = Color(0xFF34C759)
    val SystemGreen = Color(0xFF20B438)
    val Accent: Color @Composable get() = if (isDark) AccentDark else AccentLight
    val AccentSoft: Color @Composable get() = if (isDark) Color(0xFF122B1A) else Color(0xFFE3F4E7)
    val WarningText: Color @Composable get() = if (isDark) Color(0xFFFFB340) else Color(0xFFA25A00)
    val SuccessText: Color @Composable get() = if (isDark) Color(0xFF4ADE80) else Color(0xFF156E25)
    val DangerText: Color @Composable get() = if (isDark) Color(0xFFFF6961) else Color(0xFFCB3026)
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
 * Apple macOS 连续圆角与尺寸规格
 */
object AppDimens {
    val RadiusCard = RoundedCornerShape(16.dp)
    val RadiusControl = RoundedCornerShape(10.dp)
    val RadiusPill = RoundedCornerShape(10.dp)
    val RadiusCircle = CircleShape

    val HeightControlLarge = 40.dp
    val HeightControlMedium = 34.dp
    val HeightControlSmall = 28.dp
}

// Windows 上 Microsoft YaHei UI Bold (msyhbd.ttc) 的 gasp 仅含 7（缺对称平滑），
// 在 Skia/DirectWrite 12–16sp UI 字号下会导致「备份」「从」「清除凭据」等加粗汉字挤压变形。
// 优先选用 Windows 10/11 原生等线（DengXian，gasp=15 全对称平滑且 0-9 数字原生等宽），
// 缺失时自动回退 Microsoft YaHei UI / Microsoft YaHei。
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val DesktopFontFamily: FontFamily by lazy { resolveDesktopFontFamily() }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun resolveDesktopFontFamily(): FontFamily {
    val preferred = runCatching {
        val fm = org.jetbrains.skia.FontMgr.default
        listOf("DengXian", "Microsoft YaHei UI", "Microsoft YaHei").firstOrNull { candidate ->
            val tf = fm.matchFamilyStyle(candidate, org.jetbrains.skia.FontStyle.BOLD)
            try {
                tf != null && tf.familyName.equals(candidate, ignoreCase = true)
            } finally {
                tf?.close()
            }
        }
    }.getOrNull()
    return FontFamily(preferred ?: "Microsoft YaHei UI")
}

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
            onPrimary = Color(0xFF051C0B),
            background = colors.windowBackground,
            onBackground = colors.labelPrimary,
            surface = colors.cardBackground,
            onSurface = colors.labelPrimary,
            surfaceVariant = colors.surfaceElevated,
            onSurfaceVariant = colors.labelSecondary,
            surfaceContainerLowest = colors.windowBackground,
            surfaceContainerLow = colors.sidebarBackground,
            surfaceContainer = colors.cardBackground,
            surfaceContainerHigh = colors.cardBackground,
            surfaceContainerHighest = colors.surfaceElevated,
            outline = colors.hairlineBorder,
            error = AppleColors.SystemRed,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = AppleColors.AccentLight,
            secondary = AppleColors.AccentLight,
            onPrimary = Color.White,
            background = colors.windowBackground,
            onBackground = colors.labelPrimary,
            surface = colors.cardBackground,
            onSurface = colors.labelPrimary,
            surfaceVariant = colors.surfaceElevated,
            onSurfaceVariant = colors.labelSecondary,
            surfaceContainerLowest = colors.windowBackground,
            surfaceContainerLow = colors.sidebarBackground,
            surfaceContainer = colors.cardBackground,
            surfaceContainerHigh = colors.cardBackground,
            surfaceContainerHighest = colors.surfaceElevated,
            outline = colors.hairlineBorder,
            error = AppleColors.SystemRed,
            onError = Color.White,
        )
    }

    val contextMenuRep = remember(isDark) { AppleContextMenuRepresentation(isDark) }

    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalContextMenuRepresentation provides contextMenuRep,
        androidx.compose.material3.LocalContentColor provides colors.labelPrimary,
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = DesktopTypography,
            shapes = androidx.compose.material3.Shapes(
                small = AppDimens.RadiusControl,
                medium = AppDimens.RadiusCard,
                large = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            ),
            content = {
                CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides colors.labelPrimary) {
                    ProvideTextStyle(value = DesktopTypography.bodyMedium, content = content)
                }
            },
        )
    }
}
