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
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.appStringsFor

/**
 * 动态应用配色契约（支持方案 A 剪映暗黑风 与 方案 B macOS 磨砂白 一键即时无缝切换）。
 */
@Immutable
class AppColors(
    val isDark: Boolean,
    val windowBackground: Color,
    val sidebarBackground: Color,
    val cardBackground: Color,
    val subPanelBackground: Color,
    val surfaceElevated: Color,
    val surfaceHover: Color,
    val hairlineBorder: Color,
    val hairlineBorderLight: Color,
    val hairlineActive: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val labelQuaternary: Color,
    val cardHover: Color,
    val popoverSurface: Color,
    val inputWell: Color,
    val inputWellHover: Color,
    val inputWellFocused: Color,
    val accentHover: Color,
    val infoText: Color,
)

// 西瓜清润浅色主题 (Light Mode — 纯净冷雾画布衬托丝绒瓷白悬浮卡质感)
val LightAppColors = AppColors(
    isDark = false,
    windowBackground = Color(0xFFF3F5F8),
    sidebarBackground = Color(0xFFEAEEF4),  // 侧边栏柔和雾灰
    cardBackground = Color(0xFFFFFFFF),     // 纯净瓷白浮层卡片
    subPanelBackground = Color(0xFFF4F6FA), // 子设置内嵌浅槽（从白卡片内收区分从属关系）
    surfaceElevated = Color(0xFFE2E7F0),
    surfaceHover = Color(0xFFD5DDE8),
    hairlineBorder = Color(0xFFD6DDE7),
    hairlineBorderLight = Color(0xFFBCC7D8),
    hairlineActive = Color(0x700B754E),
    labelPrimary = Color(0xFF141B24),
    labelSecondary = Color(0xFF3A4556),
    labelTertiary = Color(0xFF525E70),
    labelQuaternary = Color(0xFF6B778A),    // 四级占位弱文本（保证浮层/输入框清晰可读）
    cardHover = Color(0xFFF7F9FC),
    popoverSurface = Color(0xFCFFFFFF),
    inputWell = Color(0xFFF1F4F9),
    inputWellHover = Color(0xFFF8FAFE),
    inputWellFocused = Color(0xFFFFFFFF),
    accentHover = Color(0xFF086240),
    infoText = Color(0xFF0956B5),
)

// 西瓜清润深色主题 (Dark Mode — 深邃纯中性黑曜舞台衬托光学玻璃悬浮卡)
val DarkAppColors = AppColors(
    isDark = true,
    windowBackground = Color(0xFF0C0E14),
    sidebarBackground = Color(0xFF13141B),  // 侧边栏沉稳炭曜灰
    cardBackground = Color(0xFF181C24),
    subPanelBackground = Color(0xFF12151C), // 子设置内嵌深槽（与父卡片形成明确视觉分区）
    surfaceElevated = Color(0xFF232934),
    surfaceHover = Color(0xFF2E3644),
    hairlineBorder = Color(0xFF2A313E),
    hairlineBorderLight = Color(0xFF3E4858),
    hairlineActive = Color(0x882EC98A),
    labelPrimary = Color(0xFFF4F6FA),       // 高纯度主文字
    labelSecondary = Color(0xFFC2CBD8),
    labelTertiary = Color(0xFF96A3B6),
    labelQuaternary = Color(0xFF758196),    // 占位弱文本（保证深色表面清晰可读）
    cardHover = Color(0xFF202631),
    popoverSurface = Color(0xF51A1E28),
    inputWell = Color(0xFF12151D),
    inputWellHover = Color(0xFF171B24),
    inputWellFocused = Color(0xFF1D222E),
    accentHover = Color(0xFF4ADEA0),
    infoText = Color(0xFF60A5FA),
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
    val SubPanelBackground: Color @Composable get() = LocalAppColors.current.subPanelBackground
    val SurfaceElevated: Color @Composable get() = LocalAppColors.current.surfaceElevated
    val SurfaceHover: Color @Composable get() = LocalAppColors.current.surfaceHover
    val HairlineBorder: Color @Composable get() = LocalAppColors.current.hairlineBorder
    val HairlineBorderLight: Color @Composable get() = LocalAppColors.current.hairlineBorderLight
    val HairlineActive: Color @Composable get() = LocalAppColors.current.hairlineActive

    val LabelPrimary: Color @Composable get() = LocalAppColors.current.labelPrimary
    val LabelSecondary: Color @Composable get() = LocalAppColors.current.labelSecondary
    val LabelTertiary: Color @Composable get() = LocalAppColors.current.labelTertiary
    val LabelQuaternary: Color @Composable get() = LocalAppColors.current.labelQuaternary
    val CardHover: Color @Composable get() = LocalAppColors.current.cardHover
    val PopoverSurface: Color @Composable get() = LocalAppColors.current.popoverSurface
    val InputWell: Color @Composable get() = LocalAppColors.current.inputWell
    val InputWellHover: Color @Composable get() = LocalAppColors.current.inputWellHover
    val InputWellFocused: Color @Composable get() = LocalAppColors.current.inputWellFocused
    val AccentHover: Color @Composable get() = LocalAppColors.current.accentHover
    val InfoText: Color @Composable get() = LocalAppColors.current.infoText

    // 统一西瓜翡翠点缀色（低饱和高级质感）+ 在线/录制语义色
    val AccentLight = Color(0xFF0B754E)
    val AccentDark = Color(0xFF2EC98A)
    val SystemGreen = Color(0xFF1EAD64)
    val Accent: Color @Composable get() = if (isDark) AccentDark else AccentLight
    val AccentSoft: Color @Composable get() = if (isDark) Color(0xFF132D24) else Color(0xFFE3F5EC)
    val WarningText: Color @Composable get() = if (isDark) Color(0xFFFFB84D) else Color(0xFF8C4B00)
    val SuccessText: Color @Composable get() = Accent
    val DangerText: Color @Composable get() = if (isDark) Color(0xFFFF7A73) else Color(0xFFB8251C)
    val SystemRed = Color(0xFFF04438)
    val SystemBlue = Color(0xFF3B82F6)
    val SystemOrange = Color(0xFFF59E0B)
    val SystemIndigo = Color(0xFF6366F1)
    val SystemTeal = Color(0xFF2DD4BF)
    val SystemGray = Color(0xFF8E95A5)
}

/**
 * 语义化状态色彩兼容对象
 */
object StatusColors {
    val Recording = AppleColors.SystemRed
    val RecordingGlow = Color(0x33FF453A)
    val RecordingBg = Color(0x18FF453A)

    val Live = AppleColors.SystemGreen
    val LiveGlow = Color(0x331EAD64)
    val LiveBg = Color(0x181EAD64)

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
    val RoomCardRadius = 14.dp
    val ModalRadius = 16.dp
    val RadiusCard = RoundedCornerShape(12.dp)
    val RadiusControl = RoundedCornerShape(8.dp)
    val RadiusPill = RoundedCornerShape(8.dp)
    val RadiusCircle = CircleShape

    val HeightControlLarge = 40.dp
    val HeightControlMedium = 34.dp
    val HeightControlSmall = 28.dp
}

// 优先选用 Windows 原生 Microsoft YaHei UI（11–14sp 实心像素密度达 68%–74%，
// 远高于 DengXian 细体的 27%–34%，在 100%–150% DPI 下正文与辅助文字均清晰锐利）；
// 缺失时按序回退 Microsoft YaHei / DengXian。
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val DesktopFontFamily: FontFamily by lazy { resolveDesktopFontFamily() }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun resolveDesktopFontFamily(): FontFamily {
    val preferred = runCatching {
        val fm = org.jetbrains.skia.FontMgr.default
        listOf("Microsoft YaHei UI", "Microsoft YaHei", "DengXian").firstOrNull { candidate ->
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
    fun text(
        size: Int,
        height: Int,
        weight: FontWeight = FontWeight.Normal,
        tracking: Float = 0f,
    ) = TextStyle(
        fontFamily = DesktopFontFamily,
        fontSize = size.sp,
        lineHeight = height.sp,
        fontWeight = weight,
        letterSpacing = tracking.sp,
    )
    androidx.compose.material3.Typography(
        displayLarge = text(42, 52, FontWeight.SemiBold, -0.4f),
        displayMedium = text(36, 46, FontWeight.SemiBold, -0.3f),
        displaySmall = text(30, 40, FontWeight.SemiBold, -0.25f),
        headlineLarge = text(28, 38, FontWeight.Bold, -0.25f),
        headlineMedium = text(24, 34, FontWeight.Bold, -0.2f),
        headlineSmall = text(20, 28, FontWeight.Bold, -0.15f),
        titleLarge = text(18, 26, FontWeight.Bold, -0.1f),
        titleMedium = text(15, 22, FontWeight.SemiBold),
        titleSmall = text(13, 20, FontWeight.SemiBold),
        bodyLarge = text(14, 21),
        bodyMedium = text(13, 20),
        bodySmall = text(12, 18),
        labelLarge = text(13, 18, FontWeight.Medium),
        labelMedium = text(12, 17, FontWeight.Medium),
        labelSmall = text(12, 17),
    )
}

val TabularNumberStyle = TextStyle(
    fontFamily = DesktopFontFamily,
    fontFeatureSettings = "tnum",
)

private val DarkMaterialColorScheme = darkColorScheme(
    primary = AppleColors.AccentDark,
    secondary = AppleColors.AccentDark,
    onPrimary = Color(0xFF042216),
    background = DarkAppColors.windowBackground,
    onBackground = DarkAppColors.labelPrimary,
    surface = DarkAppColors.cardBackground,
    onSurface = DarkAppColors.labelPrimary,
    surfaceVariant = DarkAppColors.surfaceElevated,
    onSurfaceVariant = DarkAppColors.labelSecondary,
    surfaceContainerLowest = DarkAppColors.windowBackground,
    surfaceContainerLow = DarkAppColors.sidebarBackground,
    surfaceContainer = DarkAppColors.cardBackground,
    surfaceContainerHigh = DarkAppColors.cardBackground,
    surfaceContainerHighest = DarkAppColors.surfaceElevated,
    outline = DarkAppColors.hairlineBorder,
    inverseSurface = Color(0xFFF4F5F7),
    inverseOnSurface = Color(0xFF13151C),
    error = AppleColors.SystemRed,
    onError = Color.White,
)

private val LightMaterialColorScheme = lightColorScheme(
    primary = AppleColors.AccentLight,
    secondary = AppleColors.AccentLight,
    onPrimary = Color.White,
    background = LightAppColors.windowBackground,
    onBackground = LightAppColors.labelPrimary,
    surface = LightAppColors.cardBackground,
    onSurface = LightAppColors.labelPrimary,
    surfaceVariant = LightAppColors.surfaceElevated,
    onSurfaceVariant = LightAppColors.labelSecondary,
    surfaceContainerLowest = LightAppColors.windowBackground,
    surfaceContainerLow = LightAppColors.sidebarBackground,
    surfaceContainer = LightAppColors.cardBackground,
    surfaceContainerHigh = LightAppColors.cardBackground,
    surfaceContainerHighest = LightAppColors.surfaceElevated,
    outline = LightAppColors.hairlineBorder,
    inverseSurface = Color(0xFF1D202B),
    inverseOnSurface = Color(0xFFF4F5F7),
    error = AppleColors.SystemRed,
    onError = Color.White,
)

private val DesktopShapes = androidx.compose.material3.Shapes(
    small = AppDimens.RadiusControl,
    medium = AppDimens.RadiusCard,
    large = RoundedCornerShape(16.dp),
)

@Composable
fun LiveRecDesktopTheme(
    isDark: Boolean = true,
    language: AppLanguage = AppLanguage.ZH_CN,
    content: @Composable () -> Unit,
) {
    val colors = if (isDark) DarkAppColors else LightAppColors
    val materialScheme = if (isDark) DarkMaterialColorScheme else LightMaterialColorScheme
    val contextMenuRep = remember(isDark) { AppleContextMenuRepresentation(isDark) }
    val strings = remember(language) { appStringsFor(language) }

    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalAppLanguage provides language,
        LocalAppStrings provides strings,
        LocalContextMenuRepresentation provides contextMenuRep,
        androidx.compose.material3.LocalContentColor provides colors.labelPrimary,
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = DesktopTypography,
            shapes = DesktopShapes,
            content = {
                CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides colors.labelPrimary) {
                    ProvideTextStyle(value = DesktopTypography.bodyMedium, content = content)
                }
            },
        )
    }
}
