package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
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
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.components.desktopPressScale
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

    Box(modifier = Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = 860.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 顶部大标题
        Column {
            Text(
                text = "关于西瓜录制",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = AppleColors.LabelPrimary,
                letterSpacing = (-0.3).sp,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "LiveRec Desktop · 纯粹、无声、7x24 小时可靠录制",
                fontSize = 13.sp,
                color = AppleColors.LabelSecondary,
            )
        }

        // 1. 作者信息与使用方法卡片 (对齐手机版 spec §7.6)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column {
                // 作者署名行：整行可点击直达 B站主页
                val authorInteraction = remember { MutableInteractionSource() }
                val authorHovered by authorInteraction.collectIsHoveredAsState()
                val authorBg by animateColorAsState(
                    targetValue = if (authorHovered) AppleColors.SurfaceElevated.copy(alpha = 0.55f) else Color.Transparent,
                    animationSpec = tween(AppMotion.QuickDurationMs),
                    label = "about_author_hover",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .desktopPressScale(authorInteraction, targetScale = 0.99f)
                        .background(authorBg)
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
                                color = AppleColors.SystemGreen,
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "本应用由 ${Author.NAME} 制作",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "B站个人主页：space.bilibili.com/1366321010",
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "访问主页",
                            fontSize = 12.sp,
                            color = AppleColors.SystemGreen,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = AppleColors.SystemGreen,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 使用方法入口行：整行可点击进入使用指南
                val usageInteraction = remember { MutableInteractionSource() }
                val usageHovered by usageInteraction.collectIsHoveredAsState()
                val usageBg by animateColorAsState(
                    targetValue = if (usageHovered) AppleColors.SurfaceElevated.copy(alpha = 0.55f) else Color.Transparent,
                    animationSpec = tween(AppMotion.QuickDurationMs),
                    label = "about_usage_hover",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .desktopPressScale(usageInteraction, targetScale = 0.99f)
                        .background(usageBg)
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
                                text = "使用方法与排坑指南",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                            )
                            Text(
                                text = "7x24 小时无人值守挂机必看注意事项与故障自查",
                                fontSize = 11.sp,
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
            }
        }

        // 2. 免责声明与系统行为规范卡片 (对齐手机版 Onboarding.kt 共享文案)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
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
                        text = "声明与使用规范",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                    )
                }
                Text(
                    text = DISCLAIMER_TEXT,
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    lineHeight = 18.sp,
                )
                Text(
                    text = "录制期间程序会通过 Windows API 阻止系统进入睡眠（屏幕仍可息屏），保证长时间后台挂机连续录制不中断。长时间录制建议保持电脑通电与网络稳定。",
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                    lineHeight = 18.sp,
                )
            }
        }

        // 3. 版本与更新检查卡片 (对齐手机版 VersionCard)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AboutPropertyRow("应用版本", AppVersion.NAME)
                    AboutPropertyRow("架构与规范", "GOP 关键帧对齐 · 时间戳归零 · 双端协议契约一致")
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
                    Column {
                        Text(
                            text = "检查云端更新",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                        )
                        if (statusMessage != null) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = statusMessage!!,
                                fontSize = 11.sp,
                                color = if (statusIsError) AppleColors.SystemRed else AppleColors.SystemGreen,
                            )
                        }
                    }

                    Button(
                        enabled = !isCheckingUpdate,
                        onClick = {
                            isCheckingUpdate = true
                            statusMessage = null
                            statusIsError = false
                            coroutineScope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    updateChecker.checkForUpdate(currentVersionCode = AppVersion.CODE)
                                }
                                isCheckingUpdate = false
                                when (result) {
                                    is UpdateCheckResult.HasUpdate -> manualUpdateInfo = result.info
                                    is UpdateCheckResult.AlreadyLatest -> {
                                        statusIsError = false
                                        statusMessage = "当前已是最新版本 (v${AppVersion.NAME})"
                                    }
                                    is UpdateCheckResult.Failed -> {
                                        statusIsError = true
                                        statusMessage = "检查更新失败：${result.reason}"
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                        shape = AppDimens.RadiusControl,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        if (isCheckingUpdate) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("检查中…", fontSize = 12.sp, color = Color.White)
                        } else {
                            Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("检查新版本", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }

        // 4. 桌面端存储路径与运行环境卡片
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Column {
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
                            text = "录播存储根目录",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = recordRoot.absolutePath,
                            fontSize = 11.sp,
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
                        Text("打开文件夹", fontSize = 12.sp, color = AppleColors.LabelPrimary)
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
                            text = "剪辑工程库目录",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = editingRoot.absolutePath,
                            fontSize = 11.sp,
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
                        Text("打开文件夹", fontSize = 12.sp, color = AppleColors.LabelPrimary)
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
                        text = "运行时环境",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = "Java ${System.getProperty("java.version")} · Skia GPU 加速",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = AppleColors.LabelSecondary,
                    )
                }
            }
        }
    }
    }
    AppVerticalScrollbar(
        scrollState = scrollState,
        modifier = Modifier.align(Alignment.CenterEnd),
    )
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
            fontFamily = FontFamily.Monospace,
            color = AppleColors.LabelPrimary,
        )
    }
}
