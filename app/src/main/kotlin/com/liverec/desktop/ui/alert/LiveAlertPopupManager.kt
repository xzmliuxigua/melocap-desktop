package com.liverec.desktop.ui.alert

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.*
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JDialog
import javax.swing.SwingUtilities

/**
 * 多屏幕右下角开播悬浮弹窗管理器。
 *
 * 当检测到主播开播（仅检测提醒模式）时，在用户当前连接的**所有显示器**（主屏、副屏、扩展屏）
 * 的右下角同时弹出半透明悬浮卡片，带倒计时自动关闭与一键开录。
 */
object LiveAlertPopupManager {

    /** 针对同一个主播，在多个屏幕上弹出的所有 JDialog 实例集合 */
    private val activePopups = ConcurrentHashMap<String, MutableList<JDialog>>()

    /**
     * 已经由用户手动点 × 或操作关闭过的直播场次（`streamerId:lastLiveStartAtMillis`）。
     *
     * **必须在下播时清掉**：只有 B 站会填开播时间，抖音/虎牙/斗鱼/快手
     * 的场次键恒为 `id:0` —— 不清的话，用户点过一次 × 之后，
     * 这个房间本次运行内再也不会提醒。B 站每场都新增一个键，
     * 不清还会无界增长。清理入口是 [forgetDismissals]。
     */
    private val dismissedLiveKeys = ConcurrentHashMap.newKeySet<String>()
    private val actionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun sessionKeyOf(streamer: Streamer): String =
        "${streamer.id}:${streamer.lastLiveStartAtMillis}"

    internal fun markSessionDismissed(streamer: Streamer) {
        dismissedLiveKeys.add(sessionKeyOf(streamer))
    }

    internal fun isSessionDismissed(streamer: Streamer): Boolean =
        sessionKeyOf(streamer) in dismissedLiveKeys

    /**
     * 忘掉这些房间的已关闭记账。当它们不再处于「正该挂着开播通知」的状态时调用
     * （见 [com.liverec.desktop.monitor.LiveAlerts.settled]），下一场直播才能重新提醒。
     */
    fun forgetDismissals(streamerIds: Collection<String>) {
        if (streamerIds.isEmpty()) return
        val ids = streamerIds.toSet()
        dismissedLiveKeys.removeAll { key -> key.substringBefore(':') in ids }
    }

    /**
     * 计算某个屏幕右下角的弹窗坐标与尺寸，支持多主播并发弹窗按 [stackIndex] 向上错开堆叠。
     */
    fun calculateToastBounds(
        screenBounds: java.awt.Rectangle,
        insets: java.awt.Insets,
        toastWidth: Int = 360,
        toastHeight: Int = 138,
        margin: Int = 16,
        stackIndex: Int = 0,
        stackGap: Int = 10,
    ): java.awt.Rectangle {
        val x = screenBounds.x + screenBounds.width - insets.right - toastWidth - margin
        val bottomY = screenBounds.y + screenBounds.height - insets.bottom - toastHeight - margin
        val minY = screenBounds.y + insets.top + margin
        val y = (bottomY - stackIndex.coerceAtLeast(0) * (toastHeight + stackGap)).coerceAtLeast(minY)
        return java.awt.Rectangle(x, y, toastWidth, toastHeight)
    }

    /**
     * 在所有屏幕右下角展示开播弹窗。
     *
     * 一场直播只提醒一次，一直停留直到用户主动点击 × 或操作按钮。
     */
    fun showAlertOnAllScreens(streamer: Streamer) {
        SwingUtilities.invokeLater {
            // 1. 如果当前场次已经被用户手动点 × 关掉了，本场直播不再重复弹窗打扰（只提醒一次）
            if (isSessionDismissed(streamer)) return@invokeLater
            // 2. 如果当前弹窗已经在屏幕上展示着，不重复创建
            if (activePopups.containsKey(streamer.id)) return@invokeLater

            // 发出系统蜂鸣提示音
            runCatching { Toolkit.getDefaultToolkit().beep() }

            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val devices = ge.screenDevices
            if (devices.isEmpty()) return@invokeLater

            val isDark = runCatching { MonitorHost.store.config.value.themeMode != "light" }.getOrDefault(true)
            val windowBg = if (isDark) DarkAppColors.cardBackground else LightAppColors.cardBackground
            val awtBg = java.awt.Color(
                (windowBg.red * 255).toInt(),
                (windowBg.green * 255).toInt(),
                (windowBg.blue * 255).toInt(),
            )
            val stackIndex = activePopups.size
            val dialogList = mutableListOf<JDialog>()
            val toastWidth = 360
            val toastHeight = 138
            val margin = 16

            devices.forEach { device ->
                runCatching {
                    val gc = device.defaultConfiguration
                    val bounds = gc.bounds
                    val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
                    val toastBounds = calculateToastBounds(
                        screenBounds = bounds,
                        insets = insets,
                        toastWidth = toastWidth,
                        toastHeight = toastHeight,
                        margin = margin,
                        stackIndex = stackIndex,
                    )

                    val closeAction = {
                        dismiss(streamer)
                    }

                    val dialog = JDialog().apply {
                        isUndecorated = true
                        isAlwaysOnTop = true
                        isResizable = false
                        focusableWindowState = true
                        background = awtBg
                        contentPane.background = awtBg
                        setBounds(toastBounds)

                        val panel = ComposePanel().apply {
                            background = awtBg
                            setContent {
                                LiveRecDesktopTheme(isDark = isDark) {
                                    LiveAlertPopupCard(
                                        streamer = streamer,
                                        onRecord = {
                                            dismiss(streamer)
                                            actionScope.launch {
                                                RecordingController.start(
                                                    platform = streamer.platform,
                                                    roomInput = streamer.roomId,
                                                    key = streamer.sessionKey,
                                                    streamerId = streamer.id,
                                                    displayName = streamer.displayName.ifBlank { streamer.roomId },
                                                    quality = streamer.quality,
                                                    perRoomSegmentMinutes = streamer.segmentMinutes,
                                                    perRoomRecordDanmaku = streamer.recordDanmaku,
                                                    overrides = com.liverec.desktop.recorder.RoomOverrides.of(streamer),
                                                )
                                            }
                                        },
                                        onOpenBrowser = {
                                            dismiss(streamer)
                                            val webUrl = com.liverec.desktop.platform.webUrlOf(streamer.platform, streamer.roomId)
                                            DesktopUtils.openUrl(webUrl)
                                        },
                                        onClose = closeAction,
                                    )
                                }
                            }
                        }

                        // AWT 窗口级鼠标点击双重保障：点击右上角 48x48 区域直接关闭，防止焦点被吃
                        val clickListener = object : java.awt.event.MouseAdapter() {
                            override fun mousePressed(e: java.awt.event.MouseEvent) {
                                if (e.x >= toastWidth - 48 && e.y <= 48) {
                                    closeAction()
                                }
                            }
                        }
                        panel.addMouseListener(clickListener)
                        addMouseListener(clickListener)

                        contentPane.add(panel)
                    }

                    dialog.isVisible = true
                    dialogList.add(dialog)
                }
            }

            if (dialogList.isNotEmpty()) {
                activePopups[streamer.id] = dialogList
            }
        }
    }

    /**
     * 关闭指定主播在所有屏幕上的弹窗，并记下本场已被用户关掉。
     */
    fun dismiss(streamer: Streamer) {
        dismiss(streamer.id, streamer.lastLiveStartAtMillis)
    }

    /**
     * 关闭指定主播在所有屏幕上的弹窗。
     *
     * @param liveStartAtMillis 传非空表示用户点 × 或操作关闭，本场直播将记入已关闭集合。
     */
    private fun dismiss(streamerId: String, liveStartAtMillis: Long?) {
        SwingUtilities.invokeLater {
            if (liveStartAtMillis != null) {
                dismissedLiveKeys.add("$streamerId:$liveStartAtMillis")
            }
            val dialogs = activePopups.remove(streamerId) ?: return@invokeLater
            dialogs.forEach { dialog ->
                runCatching {
                    dialog.isVisible = false
                    dialog.dispose()
                }
            }
        }
    }

    /**
     * 关闭全部开播弹窗。
     */
    fun dismissAll() {
        SwingUtilities.invokeLater {
            activePopups.values.forEach { list ->
                list.forEach { runCatching { it.isVisible = false; it.dispose() } }
            }
            activePopups.clear()
        }
    }
}

@Composable
private fun LiveAlertPopupCard(
    streamer: Streamer,
    onRecord: () -> Unit,
    onOpenBrowser: () -> Unit,
    onClose: () -> Unit,
) {
    val liveTitle = RoomDirectory.titleOf(streamer.sessionKey)
    val avatarUrl = RoomDirectory.avatarUrlOf(streamer.sessionKey)
    val directory by RoomDirectory.entries.collectAsState()
    val labels = roomLabelsOf(
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        displayName = streamer.displayName.takeIf { it.isNotBlank() },
        directory = directory,
    )

    var avatarBitmap by remember(streamer.sessionKey, avatarUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(streamer.sessionKey, avatarUrl) {
        avatarBitmap = AvatarCache.getOrFetch(streamer.sessionKey, avatarUrl)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppleColors.CardBackground)
            .border(1.dp, AppleColors.HairlineBorderLight, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // 顶行：脉冲红点 + 标题 + 关闭按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PulsingDot(color = StatusColors.Queued, size = 8.dp, pulsing = true)
                    Text(
                        text = "开播提醒",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = StatusColors.Queued,
                    )
                    Text(text = "•", color = AppleColors.LabelTertiary, fontSize = 11.sp)
                    PlatformBadge(streamer.platform)
                }

                val closeInteraction = remember { MutableInteractionSource() }
                val closeHovered by closeInteraction.collectIsHoveredAsState()
                val closeBg by animateColorAsState(
                    targetValue = if (closeHovered) StatusColors.RecordingBg else AppleColors.SurfaceElevated,
                    animationSpec = tween(120),
                    label = "alert_close_bg",
                )
                val closeTint by animateColorAsState(
                    targetValue = if (closeHovered) AppleColors.SystemRed else AppleColors.LabelPrimary,
                    animationSpec = tween(120),
                    label = "alert_close_tint",
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(closeBg)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = closeInteraction, indication = null, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "关闭",
                        tint = closeTint,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            // 中行：头像 + 主播名 + 直播间标题
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(AppleColors.SurfaceElevated)
                        .border(1.dp, StatusColors.Queued.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val bm = avatarBitmap
                    if (bm != null) {
                        Image(
                            bitmap = bm,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        PlatformBadge(streamer.platform)
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = labels.main,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = liveTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                        fontSize = 11.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 底行：模式提示 + 快捷操作按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "开播提醒 · 一直停留直到点 ×",
                    fontSize = 10.sp,
                    color = AppleColors.LabelTertiary,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenBrowser,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        shape = AppDimens.RadiusControl,
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = AppleColors.SurfaceElevated),
                        border = androidx.compose.foundation.BorderStroke(0.6.dp, AppleColors.HairlineBorderLight),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Icon(
                            Icons.Default.OpenInBrowser,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = AppleColors.LabelPrimary,
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("去看看", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                    }

                    Button(
                        onClick = onRecord,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        shape = AppDimens.RadiusControl,
                        colors = ButtonDefaults.buttonColors(containerColor = StatusColors.Live),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Icon(
                            Icons.Default.FiberManualRecord,
                            contentDescription = null,
                            modifier = Modifier.size(10.dp),
                            tint = Color.White,
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("立即录制", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}
