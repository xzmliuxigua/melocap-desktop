package com.liverec.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowState
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.ui.shouldShowOnboarding
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.isDrillForwardTransition
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.player.PlayerScreen
import com.liverec.desktop.ui.screens.*
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay

enum class NavItem(
    val title: String,
    val icon: ImageVector,
) {
    MONITOR("主播监控", Icons.Default.LiveTv),
    LIBRARY("录播媒体库", Icons.Default.VideoLibrary),
    EDITING("剪辑专区", Icons.Default.ContentCut),
    EXPORT("导出作品", Icons.Default.MovieFilter),
    CONVERSION("转码队列", Icons.Default.Autorenew),
    SETTINGS("系统设置", Icons.Default.Settings),
    ABOUT("关于", Icons.Default.Info),
}

var onNavRequested: ((NavItem) -> Unit)? = null

@Composable
fun MainWindow(
    windowState: WindowState? = null,
    initialPlayback: PlaybackRequest? = null,
) {
    var selectedNav by remember { mutableStateOf(NavItem.MONITOR) }
    var usageOpen by remember { mutableStateOf(false) }
    // 剪辑工作台是页内层级：从列表进去、返回时回到列表，不接管侧边栏选中态
    var editingProjectId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        onNavRequested = {
            selectedNav = it
            usageOpen = false
        }
    }

    // 离开剪辑专区再回来时回到列表页。
    // 不重置的话，用户点去媒体库找一下素材再点回来，看到的是上次那个草稿的
    // 工作台 —— 而他刚才明明是从列表点进来的，会以为"列表不见了"。
    LaunchedEffect(selectedNav) {
        if (selectedNav != NavItem.EDITING) editingProjectId = null
    }

    // 首次启动向导：没确认过就整屏渲染向导，确认过就渲染原来的东西。
    val onboardingSeenAt by MonitorHost.store.onboardingSeenAtMillis.collectAsState()
    var onboardingDismissed by remember { mutableStateOf(false) }
    var playback by remember { mutableStateOf(initialPlayback) }

    val config by MonitorHost.config.collectAsState()
    val streamers by MonitorHost.streamers.collectAsState()
    val statuses by MonitorHost.statuses.collectAsState()
    val isMonitoring by MonitorHost.running.collectAsState()

    val sessions by RecordingController.sessions.collectAsState()
    val convertTasks by ConversionController.tasks.collectAsState()

    val liveCount = remember(streamers, statuses) {
        streamers.count {
            val phase = statuses[it.id]?.phase
            phase == MonitorPhase.RECORDING || phase == MonitorPhase.WATCH_ONLY || phase == MonitorPhase.QUEUED
        }
    }
    val recordingCount = sessions.size
    val convertingCount = ConversionController.activeCount

    val totalKbps = sessions.sumOf { it.stats.kbps }
    val rootDir = remember(config.recordingRootPath) { RecordingStorage.root() }
    val diskSpace by produceState(initialValue = 0L to 0L, rootDir, sessions) {
        while (true) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                rootDir.usableSpace to rootDir.totalSpace
            }
            delay(10_000L)
        }
    }
    val diskFreeBytes = diskSpace.first
    val diskTotalBytes = diskSpace.second
    val isLowDisk = diskFreeBytes in 1 until 10L * 1024 * 1024 * 1024

    val isDark = config.themeMode != "light"

    LiveRecDesktopTheme(isDark = isDark) {
        // 剪辑工作台整窗铺满：窗口最小 980dp，减掉 200dp 侧栏后按 40/32/28 分三栏，
        // 预览只剩两百多，撑不起剪映那样的开阔感。剪映本身也没有全局侧栏。
        if (selectedNav == NavItem.EDITING) {
            val projectId = editingProjectId
            if (projectId != null) {
                ClipEditorScreen(
                    projectId = projectId,
                    onBack = { editingProjectId = null },
                )
                return@LiveRecDesktopTheme
            }
        }

        if (!onboardingDismissed && shouldShowOnboarding(onboardingSeenAt)) {
            OnboardingScreen(
                onDone = {
                    onboardingDismissed = true
                    MonitorHost.store.markOnboardingSeen(System.currentTimeMillis())
                },
            )
            return@LiveRecDesktopTheme
        }

        // 播放器是**叠在上面的一层**，不是整窗替换。
        // 早先写成「playback != null 就渲染 PlayerScreen 并 return」，会把整个主工作区从
        // composition 里抽掉 —— 媒体库里点进某个房间再打开视频，退出时
        // 房间选中态与列表滚动位置全部丢失，只剩一个顶层。
        Box(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(AppleColors.WindowBackground),
        ) {
            // macOS 纯白磨砂侧边栏 (无红黄绿信号灯)
            MacSidebar(
                selected = selectedNav,
                onSelect = {
                    selectedNav = it
                    usageOpen = false
                },
                liveBadge = liveCount,
                recordingBadge = recordingCount,
                convertingBadge = convertingCount,
                isMonitoring = isMonitoring,
                totalKbps = totalKbps,
                diskFreeBytes = diskFreeBytes,
                diskTotalBytes = diskTotalBytes,
                diskRootPath = rootDir.absolutePath,
                isLowDisk = isLowDisk,
                isDark = isDark,
                modifier = Modifier
                    .width(216.dp)
                    .fillMaxHeight(),
            )

            // 侧栏与主工作区之间仅保留单条垂直发丝分割线（去掉四边闭合框）
            Box(
                modifier = Modifier
                    .width(0.8.dp)
                    .fillMaxHeight()
                    .background(AppleColors.HairlineBorder),
            )

            // 主工作区内容页面（平滑页面过渡 + 使用指南空间推进）
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(AppleColors.WindowBackground),
            ) {
                AnimatedContent(
                    targetState = usageOpen to selectedNav,
                    transitionSpec = {
                        if (initialState.first != targetState.first) {
                            AppMotion.drillTransitionSpec(
                                isForward = isDrillForwardTransition(initialState.first, targetState.first),
                            )
                        } else {
                            AppMotion.pageTransitionSpec()
                        }
                    },
                    label = "main_content_transition",
                ) { (isUsage, nav) ->
                    if (isUsage) {
                        UsageScreen(onBack = { usageOpen = false })
                    } else {
                        when (nav) {
                            NavItem.MONITOR -> MonitorScreen()
                            NavItem.LIBRARY -> LibraryScreen(onRequestPlay = { playback = it })
                            NavItem.EDITING -> {
                                EditingScreen(
                                    onOpenEditor = { editingProjectId = it },
                                    onRequestPlay = { playback = it },
                                )
                            }
                            NavItem.EXPORT -> ExportScreen(onRequestPlay = { playback = it })
                            NavItem.CONVERSION -> ConversionScreen()
                            NavItem.SETTINGS -> SettingsScreen(onOpenUsage = { usageOpen = true })
                            NavItem.ABOUT -> AboutScreen(onOpenUsage = { usageOpen = true })
                        }
                    }
                }
            }
        }

        // 播放器叠在主工作区之上。它自己是不透明的全屏黑底，
        // 底下的页面还在 composition 里 —— 返回时房间选中态与滚动位置原样还在。
        playback?.let { current ->
            PlayerScreen(
                files = current.files,
                sessionDir = current.sessionDir,
                title = current.title,
                subtitle = current.subtitle,
                startAtMillis = current.startAtMillis,
                initialClipping = current.isClipping,
                windowState = windowState,
                onBack = { playback = null },
            )
        }
        }
    }
}

@Composable
private fun MacSidebar(
    selected: NavItem,
    onSelect: (NavItem) -> Unit,
    liveBadge: Int,
    recordingBadge: Int,
    convertingBadge: Int,
    isMonitoring: Boolean,
    totalKbps: Int,
    diskFreeBytes: Long,
    diskTotalBytes: Long,
    diskRootPath: String,
    isLowDisk: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = AppleColors.SidebarBackground,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 20.dp, horizontal = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // 顶部品牌 Logo 与标题 (纯净精致，无三色信号灯)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    com.liverec.desktop.ui.components.WatermelonLogo(
                        size = 36.dp,
                        drawBackground = true,
                    )

                    Column {
                        Text(
                            text = "西瓜录制",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.LabelPrimary,
                            letterSpacing = 0.2.sp,
                        )
                        Text(
                            text = "LiveRec Desktop",
                            fontSize = 11.sp,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                // 侧边导航选项
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NavItem.entries.forEach { item ->
                        val isSelected = selected == item
                        val badge = when (item) {
                            NavItem.MONITOR -> if (liveBadge > 0) "$liveBadge 直播" else null
                            NavItem.CONVERSION -> if (convertingBadge > 0) "$convertingBadge 队列" else null
                            else -> null
                        }

                        val badgeColor = when (item) {
                            NavItem.MONITOR -> AppleColors.SystemGreen
                            NavItem.CONVERSION -> AppleColors.SystemIndigo
                            else -> AppleColors.SystemGreen
                        }

                        MacSidebarItem(
                            item = item,
                            selected = isSelected,
                            badge = badge,
                            badgeColor = badgeColor,
                            onClick = { onSelect(item) },
                        )
                    }
                }
            }

            // 底部运行心跳与微型大盘指示
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1. 运行态胶囊：录制中显示红点与总吞吐，空闲时显示监控状态
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(AppDimens.RadiusPill)
                        .background(AppleColors.CardBackground)
                        .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusPill)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .fillMaxWidth(),
                ) {
                    if (recordingBadge > 0) {
                        PulsingDot(
                            color = AppleColors.SystemRed,
                            size = 6.dp,
                            pulsing = true,
                        )
                        val speedText = if (totalKbps > 0) "${Format.formatBytes((totalKbps * 1024L) / 8L)}/s" else ""
                        Text(
                            text = "$recordingBadge 路录制中" + (if (speedText.isNotEmpty()) " · $speedText" else ""),
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                            color = AppleColors.SystemRed,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        PulsingDot(
                            color = if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelTertiary,
                            size = 6.dp,
                            pulsing = false,
                        )
                        Text(
                            text = if (isMonitoring) "监控调度中" else "监控已暂停",
                            fontSize = 11.sp,
                            color = if (isMonitoring) AppleColors.SystemGreen else AppleColors.LabelSecondary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                // 2. 磁盘微型安全条
                val diskTooltip = if (diskTotalBytes > 0L) {
                    "已用 ${Format.formatBytes(diskTotalBytes - diskFreeBytes)} / 共 ${Format.formatBytes(diskTotalBytes)} · $diskRootPath"
                } else {
                    diskRootPath
                }
                com.liverec.desktop.ui.components.AppTooltip(text = diskTooltip) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AppleColors.CardBackground.copy(alpha = 0.7f))
                            .border(
                                0.8.dp,
                                if (isLowDisk) AppleColors.SystemRed.copy(alpha = 0.6f) else AppleColors.HairlineBorder,
                                RoundedCornerShape(8.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isLowDisk) "空间严重不足" else "录制盘剩余",
                                fontSize = 11.sp,
                                color = if (isLowDisk) AppleColors.SystemRed else AppleColors.LabelTertiary,
                                fontWeight = if (isLowDisk) FontWeight.Bold else FontWeight.Normal,
                            )
                            Text(
                                text = Format.formatBytes(diskFreeBytes),
                                fontSize = 11.sp,
                                style = TabularNumberStyle,
                                color = if (isLowDisk) AppleColors.SystemRed else AppleColors.LabelSecondary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        val usedFraction = if (diskTotalBytes > 0) {
                            ((diskTotalBytes - diskFreeBytes).toFloat() / diskTotalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        val smoothUsedFraction by animateFloatAsState(
                            targetValue = usedFraction,
                            animationSpec = AppMotion.ProgressSpring,
                            label = "disk_used_fraction",
                        )
                        LinearProgressIndicator(
                            progress = { smoothUsedFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = if (isLowDisk) AppleColors.SystemRed else AppleColors.SystemGreen,
                            trackColor = AppleColors.HairlineBorder,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = AppVersion.display,
                        style = TabularNumberStyle,
                        fontSize = 11.sp,
                        color = AppleColors.LabelTertiary,
                    )
                    com.liverec.desktop.ui.components.AppTooltip(
                        text = if (isDark) "切换到浅色主题" else "切换到深色主题",
                    ) {
                        val themeInteraction = remember { MutableInteractionSource() }
                        val themeHovered by themeInteraction.collectIsHoveredAsState()
                        val themeBg by animateColorAsState(
                            targetValue = if (themeHovered) AppleColors.SurfaceHover else AppleColors.SurfaceElevated,
                            animationSpec = tween(AppMotion.QuickDurationMs),
                            label = "theme_toggle_bg",
                        )
                        Row(
                            modifier = Modifier
                                .desktopPressScale(themeInteraction, targetScale = 0.96f)
                                .clip(AppDimens.RadiusPill)
                                .background(themeBg)
                                .border(0.6.dp, AppleColors.HairlineBorder, AppDimens.RadiusPill)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = themeInteraction, indication = null) {
                                    val nextMode = if (isDark) "light" else "dark"
                                    MonitorHost.store.updateConfig { it.copy(themeMode = nextMode) }
                                }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Default.DarkMode else Icons.Default.LightMode,
                                contentDescription = null,
                                tint = AppleColors.LabelSecondary,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = if (isDark) "深色" else "浅色",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MacSidebarItem(
    item: NavItem,
    selected: Boolean,
    badge: String?,
    badgeColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val bgColor by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.CardBackground
            isHovered -> AppleColors.SurfaceElevated.copy(alpha = 0.65f)
            else -> Color.Transparent
        },
        animationSpec = tween(140),
        label = "nav_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) AppleColors.HairlineBorder else Color.Transparent,
        animationSpec = tween(140),
        label = "nav_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.LabelPrimary
            isHovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = tween(140),
        label = "nav_text",
    )
    val iconColor by animateColorAsState(
        targetValue = when {
            selected -> AppleColors.SystemGreen
            isHovered -> AppleColors.LabelPrimary
            else -> AppleColors.LabelSecondary
        },
        animationSpec = tween(140),
        label = "nav_icon",
    )

    val indicatorHeight by animateDpAsState(
        targetValue = if (selected) 16.dp else 0.dp,
        animationSpec = AppMotion.ControlSpring,
        label = "nav_indicator_h",
    )
    val contentOffset by animateDpAsState(
        targetValue = if (selected) 2.dp else 0.dp,
        animationSpec = AppMotion.ControlSpring,
        label = "nav_content_offset",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .desktopPressScale(interactionSource, targetScale = 0.98f)
            .clip(AppDimens.RadiusControl)
            .background(bgColor)
            .border(0.8.dp, borderColor, AppDimens.RadiusControl)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.offset(x = contentOffset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (indicatorHeight > 0.dp) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(indicatorHeight)
                            .clip(CircleShape)
                            .background(AppleColors.SystemGreen),
                    )
                }
            }
            Icon(
                imageVector = item.icon,
                contentDescription = item.title,
                tint = iconColor,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = item.title,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = textColor,
                letterSpacing = 0.1.sp,
            )
        }

        if (badge != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(AppDimens.RadiusPill)
                    .background(badgeColor.copy(alpha = 0.12f))
                    .border(0.6.dp, badgeColor.copy(alpha = 0.28f), AppDimens.RadiusPill)
                    .padding(horizontal = 7.dp, vertical = 1.5.dp),
            ) {
                Text(
                    text = badge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor,
                    style = TabularNumberStyle,
                )
            }
        }
    }
}
