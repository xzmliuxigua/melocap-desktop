package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.Author
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.UpdateCheckResult
import com.liverec.desktop.core.UpdateChecker
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.DISCLAIMER_TEXT
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopTopBar
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.components.WatermelonLogo
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

/**
 * 「关于」页面。
 *
 * 核心对齐移动端（E:\AI\record）关于规范（spec §7.6）：
 * - 作者署名行（可点击直达 B站主页，使用手机端同款头像）
 * - 使用说明入口（使用方法与排坑实录）
 * - 共享免责声明（DISCLAIMER_TEXT 单一真源）与系统行为规范
 * - 版本与云端更新检查
 * - 桌面端专属：录制存储目录、剪辑工程目录与环境参数
 */
@Composable
fun AboutScreen(onOpenUsage: () -> Unit) {
    val language = LocalAppLanguage.current
    val appStrings = LocalAppStrings.current
    val coroutineScope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val authorAvatar: ImageBitmap? by produceState<ImageBitmap?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val stream = Author::class.java.classLoader.getResourceAsStream("author_avatar.jpg")
                stream?.use {
                    SkiaImage.makeFromEncoded(it.readBytes()).toComposeImageBitmap()
                }
            }.getOrNull()
        }
    }

    val updateChecker = remember { UpdateChecker() }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var manualUpdateInfo by remember { mutableStateOf<com.liverec.desktop.core.RemoteUpdateInfo?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val checkUpdate: () -> Unit = {
        isCheckingUpdate = true
        statusMessage = null
        statusIsError = false
        coroutineScope.launch {
            val result = withContext(Dispatchers.IO) {
                updateChecker.checkForUpdate(
                    currentVersionCode = AppVersion.CODE,
                    currentVersionName = AppVersion.NAME,
                )
            }
            isCheckingUpdate = false
            when (result) {
                is UpdateCheckResult.HasUpdate -> manualUpdateInfo = result.info
                is UpdateCheckResult.AlreadyLatest -> {
                    statusIsError = false
                    statusMessage = I18nCatalog.format(language, "当前已是最新版本 (v{0})", AppVersion.NAME)
                }
                is UpdateCheckResult.Failed -> {
                    statusIsError = true
                    statusMessage = I18nCatalog.format(language, "检查更新失败：{0}", result.reason)
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DesktopTopBar(
            title = tr("关于西瓜录制"),
            subtitle = tr("MeloCap · 纯粹、无声、7x24 小时可靠录制"),
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .desktopSmoothWheelScroll(scrollState, pass = PointerEventPass.Main)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = 780.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val heroDark = AppleColors.isDark
            val heroAccent = AppleColors.Accent
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .appleCardSurface(AppDimens.RadiusCard, elevated = true),
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                heroAccent.copy(alpha = if (heroDark) 0.14f else 0.08f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.09f, size.height * 0.25f),
                            radius = size.width * 0.56f,
                        ),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    WatermelonLogo(size = 60.dp, drawBackground = true)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = tr("西瓜录制 · MeloCap"),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = "v${AppVersion.NAME}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.Accent,
                                style = TabularNumberStyle,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(AppleColors.AccentSoft)
                                    .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.30f), CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = tr("多平台无人值守直播录制与离线剪辑工作台"),
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }
            }

        // 1. 作者信息与使用方法卡片 (对齐手机版 spec §7.6)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(AppDimens.RadiusCard, revealOnHover = false),
        ) {
                // 作者署名行：整行可点击直达 B站主页（鼠标局部追光，不再整行铺灰）
                val authorInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .desktopFluidScale(authorInteraction, hoverScale = 1.0f, pressScale = 0.992f, joinDock = false)
                        .cursorRevealGlass(
                            shape = androidx.compose.ui.graphics.RectangleShape,
                            fillPeakAlpha = if (AppleColors.isDark) 0.085f else 0.048f,
                            borderPeakAlpha = if (AppleColors.isDark) 0.40f else 0.28f,
                            minRadiusDp = 90.dp,
                            maxRadiusDp = 150.dp,
                            radiusFactor = 0.34f,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = authorInteraction, indication = null) {
                            DesktopUtils.openUrl(Author.BILIBILI_HOME)
                        }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val avatar = authorAvatar
                    if (avatar != null) {
                        Image(
                            bitmap = avatar,
                            contentDescription = null,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .border(1.dp, AppleColors.HairlineBorder, CircleShape),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(AppleColors.SystemGreen.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "瓜",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppleColors.Accent,
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr("本应用由 {0} 制作", Author.NAME),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tr("B站个人主页：space.bilibili.com/1366321010"),
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = tr("访问主页"),
                            fontSize = 12.sp,
                            color = AppleColors.Accent,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = AppleColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 使用方法入口行：整行可点击进入使用指南（鼠标局部追光，不再整行铺灰）
                val usageInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .desktopFluidScale(usageInteraction, hoverScale = 1.0f, pressScale = 0.992f, joinDock = false)
                        .cursorRevealGlass(
                            shape = androidx.compose.ui.graphics.RectangleShape,
                            fillPeakAlpha = if (AppleColors.isDark) 0.085f else 0.048f,
                            borderPeakAlpha = if (AppleColors.isDark) 0.40f else 0.28f,
                            minRadiusDp = 90.dp,
                            maxRadiusDp = 150.dp,
                            radiusFactor = 0.34f,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = usageInteraction, indication = null, onClick = onOpenUsage)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            tint = AppleColors.LabelSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Column {
                            Text(
                                text = tr("使用方法与排坑指南"),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = tr("7x24 小时无人值守挂机必看注意事项与故障自查"),
                                fontSize = 12.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = AppleColors.LabelTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // GitHub 开源主页与发布页入口（鼠标局部追光，不再整行铺灰）
                val githubInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .desktopFluidScale(githubInteraction, hoverScale = 1.0f, pressScale = 0.992f, joinDock = false)
                        .cursorRevealGlass(
                            shape = androidx.compose.ui.graphics.RectangleShape,
                            fillPeakAlpha = if (AppleColors.isDark) 0.085f else 0.048f,
                            borderPeakAlpha = if (AppleColors.isDark) 0.40f else 0.28f,
                            minRadiusDp = 90.dp,
                            maxRadiusDp = 150.dp,
                            radiusFactor = 0.34f,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = githubInteraction, indication = null) {
                            DesktopUtils.openUrl(UpdateChecker.GITHUB_RELEASES_PAGE)
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = AppleColors.LabelSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Column {
                            Text(
                                text = tr("GitHub 开源主页与发布页"),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = "github.com/xzmliuxigua/melocap-desktop/releases",
                                fontSize = 12.sp,
                                style = TabularNumberStyle,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = tr("前往发布页"),
                            fontSize = 12.sp,
                            color = AppleColors.Accent,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = AppleColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

        // 2. 免责声明与系统行为规范卡片 (对齐手机版 Onboarding.kt 共享文案)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(AppDimens.RadiusCard)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = AppleColors.LabelSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = tr("声明与使用规范"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                    )
                }
                Text(
                    text = appStrings.onboardingCard1Body.ifBlank { DISCLAIMER_TEXT },
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    lineHeight = 18.sp,
                )
                Text(
                    text = tr("录制期间程序会通过 Windows API 阻止系统进入睡眠（屏幕仍可息屏），保证长时间后台挂机连续录制不中断。长时间录制建议保持电脑通电与网络稳定。"),
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    lineHeight = 18.sp,
                )
            }

        // 3. 版本与更新检查卡片 (对齐手机版 VersionCard)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(AppDimens.RadiusCard),
        ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AboutPropertyRow(tr("应用版本"), AppVersion.NAME)
                    AboutPropertyRow(tr("架构与规范"), tr("GOP 关键帧对齐 · 时间戳归零 · 双端协议契约一致"))
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(AppMotion.ExpandSpring)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(tr("检查云端更新"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AppleColors.LabelPrimary)
                        statusMessage?.let { message ->
                            Spacer(Modifier.height(6.dp))
                            com.liverec.desktop.ui.components.DesktopStatusBadge(
                                com.liverec.desktop.ui.components.DesktopStatusModel(
                                    if (statusIsError) tr("检查失败") else tr("已检查"),
                                    if (statusIsError) com.liverec.desktop.ui.components.DesktopStatusTone.Critical else com.liverec.desktop.ui.components.DesktopStatusTone.Good,
                                    if (statusIsError) Icons.Default.Error else Icons.Default.CheckCircle,
                                ))
                            Text(message, fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelPrimary)
                        }
                    }

                    DesktopPrimaryButton(
                        enabled = !isCheckingUpdate,
                        onClick = checkUpdate,
                    ) {
                        if (isCheckingUpdate) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(tr("检查中…"), fontSize = 12.sp)
                        } else {
                            Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(tr("检查新版本"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

        // 4. 桌面端存储路径与运行环境卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(AppDimens.RadiusCard),
        ) {
                val recordRoot = RecordingStorage.root()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = tr("录播存储根目录"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = recordRoot.absolutePath,
                            fontSize = 12.sp,
                            style = TabularNumberStyle,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openDirectory(recordRoot) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelPrimary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(tr("打开文件夹"), fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                val editingRoot = EditingStorage.root()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = tr("剪辑工程库目录"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = editingRoot.absolutePath,
                            fontSize = 12.sp,
                            style = TabularNumberStyle,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                    DesktopSecondaryButton(
                        onClick = { DesktopUtils.openDirectory(editingRoot) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppleColors.LabelPrimary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(tr("打开文件夹"), fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("运行时环境"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = tr("Java {0} · Skia GPU 加速", System.getProperty("java.version")),
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
        }
    }
    AppVerticalScrollbar(
        scrollState = scrollState,
        modifier = Modifier.align(Alignment.CenterEnd),
    )
    }
    }

    manualUpdateInfo?.let { info ->
        UpdateDialog(
            updateInfo = info,
            onDismiss = { manualUpdateInfo = null },
        )
    }
}

@Composable
private fun AboutPropertyRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = AppleColors.LabelSecondary,
        )
        Text(
            text = value,
            fontSize = 13.sp,
            style = TabularNumberStyle,
            color = AppleColors.LabelPrimary,
        )
    }
}
