package com.liverec.desktop.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * 苹果 macOS 纯白/磨砂通透质感 (Apple Frosted White & Vibrancy HIG) 视觉体系。
 * 以纯白曜银为基调，高对比度深墨字级，辅以柔和毛玻璃卡片分层与苹果系统语义色。
 */
object AppleColors {
    // 苹果系统语义色 (System Accent Colors - Light Mode)
    val SystemGreen = Color(0xFF34C759)    // 苹果经典生机绿 (主强调/开播)
    val SystemRed = Color(0xFFFF3B30)      // 苹果珊瑚朱红 (录制专属)
    val SystemBlue = Color(0xFF007AFF)     // 苹果深邃纯蓝 (系统重点)
    val SystemOrange = Color(0xFFFF9500)   // 苹果暖金琥珀 (排队/预警)
    val SystemIndigo = Color(0xFF5856D6)   // 苹果紫藤罗 (格式转换)
    val SystemTeal = Color(0xFF30B0C7)     // 苹果青瓷蓝 (存储容量)
    val SystemGray = Color(0xFF8E8E93)     // 苹果中度辅助灰

    // 苹果纯白主题高对比文字排版体系 (Apple Text Labels)
    val LabelPrimary = Color(0xFF1D1D1F)       // 一级主标题/正文 (纯黑曜墨，98%对比度)
    val LabelSecondary = Color(0xFF6E6E73)     // 二级辅助描述 (极清晰灰)
    val LabelTertiary = Color(0xFF86868B)      // 三级次要说明
    val LabelQuaternary = Color(0xFFA1A1A6)    // 四级占位/边框弱文本

    // 纯白通透磨砂玻璃材质分层 (Frosted Glass & Canvas)
    val WindowBackground = Color(0xFFF5F5F7)   // 窗口底层大画布：柔和浅曜银灰 (System Gray 6)
    val SidebarBackground = Color(0xFFFAFAFC)  // 侧边栏通透轻曜白
    val CardBackground = Color(0xFFFFFFFF)     // 悬浮核心卡片：纯白磨砂玻璃
    val SurfaceElevated = Color(0xFFEBEBF0)    // 浅层抬升面板/输入框内嵌底色
    val SurfaceHover = Color(0xFFE4E4E9)       // 悬浮高亮反馈态

    // 苹果精密发丝内线与毛玻璃边框 (Hairline Strokes - Light)
    val HairlineBorder = Color(0xFFE5E5EA)     // 柔和 1px 细线 (System Gray 4)
    val HairlineBorderLight = Color(0xFFECECEF)
    val HairlineActive = Color(0x6634C759)
}

/**
 * 语义化状态色彩兼容对象
 */
object StatusColors {
    val Recording = AppleColors.SystemRed
    val RecordingGlow = Color(0x33FF3B30)
    val RecordingBg = Color(0x18FF3B30)

    val Live = AppleColors.SystemGreen
    val LiveGlow = Color(0x3334C759)
    val LiveBg = Color(0x1834C759)

    val Queued = AppleColors.SystemOrange
    val QueuedBg = Color(0x18FF9500)

    val Conversion = AppleColors.SystemIndigo
    val Disk = AppleColors.SystemTeal
    val Offline = AppleColors.SystemGray
    val OfflineBg = Color(0x148E8E93)
    val Error = AppleColors.SystemRed

    val SurfaceLevel0 = AppleColors.WindowBackground
    val SurfaceLevel1 = AppleColors.CardBackground
    val SurfaceLevel2 = AppleColors.SurfaceElevated
    val SurfaceLevel3 = AppleColors.SurfaceHover

    val SurfaceBorder = AppleColors.HairlineBorder
    val SurfaceBorderLight = AppleColors.HairlineBorderLight
    val SurfaceBorderFocused = AppleColors.SystemGreen
}

/**
 * 苹果风格圆角与尺寸规格 (Continuous Squircles)
 */
object AppDimens {
    val RadiusCard = RoundedCornerShape(14.dp)     // 苹果标准卡片大圆角
    val RadiusControl = RoundedCornerShape(10.dp)  // 按钮与输入框中圆角
    val RadiusPill = RoundedCornerShape(20.dp)     // 胶囊药丸与分段控制器
    val RadiusCircle = CircleShape

    val HeightControlLarge = 42.dp
    val HeightControlMedium = 36.dp
    val HeightControlSmall = 28.dp
}

val DesktopFontFamily = FontFamily.SansSerif

val TabularNumberStyle = TextStyle(
    fontFamily = DesktopFontFamily,
    fontFeatureSettings = "tnum",
)

private val AppleWhiteColorScheme = lightColorScheme(
    primary = AppleColors.SystemGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8F8EE),
    onPrimaryContainer = Color(0xFF135A28),

    secondary = AppleColors.SystemBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE5F1FF),
    onSecondaryContainer = Color(0xFF004494),

    tertiary = AppleColors.SystemOrange,
    onTertiary = Color.White,

    background = AppleColors.WindowBackground,
    onBackground = AppleColors.LabelPrimary,

    surface = AppleColors.CardBackground,
    onSurface = AppleColors.LabelPrimary,
    surfaceVariant = AppleColors.SurfaceElevated,
    onSurfaceVariant = AppleColors.LabelSecondary,

    outline = AppleColors.HairlineBorder,
    outlineVariant = AppleColors.HairlineBorder,

    error = AppleColors.SystemRed,
    onError = Color.White,
)

@Composable
fun LiveRecDesktopTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppleWhiteColorScheme,
        content = content,
    )
}
