package com.liverec.desktop.ui.alert

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AvatarPaletteCache
import com.liverec.desktop.ui.components.PassAvatarBleed
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.PlatformBrandMotif
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.rememberStreamerAvatarVisual
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Point as SkiaPoint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Shader
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JDialog
import javax.swing.SwingUtilities
import javax.swing.Timer

internal const val FLOATING_CARD_WIDTH = 388
internal const val FLOATING_CARD_HEIGHT = 152
internal const val SHADOW_INSET_HORIZONTAL = 14
internal const val SHADOW_INSET_TOP = 10
internal const val SHADOW_INSET_BOTTOM = 16
internal const val FLOATING_WINDOW_WIDTH = FLOATING_CARD_WIDTH + SHADOW_INSET_HORIZONTAL * 2
internal const val FLOATING_WINDOW_HEIGHT = FLOATING_CARD_HEIGHT + SHADOW_INSET_TOP + SHADOW_INSET_BOTTOM

/**
 * 多屏幕右下角开播悬浮弹窗管理器。
 *
 * 当检测到主播开播（仅检测提醒模式）时，在用户当前连接的**所有显示器**（主屏、副屏、扩展屏）
 * 的右下角同时弹出透明悬空通票卡片，支持左半边真实头像融合、轻柔浮现与退场、指针悬停跟随及一键开录。
 */
object LiveAlertPopupManager {

    private data class PopupGroup(
        val dialogs: List<JDialog>,
        val dismissing: MutableState<Boolean>,
        var disposeTimer: Timer? = null,
    )

    /** 针对同一个主播，在多个屏幕上弹出的悬浮弹窗组 */
    private val activePopups = ConcurrentHashMap<String, PopupGroup>()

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
        screenBounds: Rectangle,
        insets: Insets,
        toastWidth: Int = 360,
        toastHeight: Int = 138,
        margin: Int = 16,
        stackIndex: Int = 0,
        stackGap: Int = 10,
    ): Rectangle {
        val x = screenBounds.x + screenBounds.width - insets.right - toastWidth - margin
        val bottomY = screenBounds.y + screenBounds.height - insets.bottom - toastHeight - margin
        val minY = screenBounds.y + insets.top + margin
        val y = (bottomY - stackIndex.coerceAtLeast(0) * (toastHeight + stackGap)).coerceAtLeast(minY)
        return Rectangle(x, y, toastWidth, toastHeight)
    }

    /**
     * 计算带透明投影外边距的浮空开播卡片窗体几何，确保堆叠窗口互不覆盖且投影边缘不被裁切。
     */
    internal fun calculateFloatingToastBounds(
        screenBounds: Rectangle,
        insets: Insets,
        stackIndex: Int = 0,
        supportsTranslucency: Boolean = true,
    ): Rectangle = if (supportsTranslucency) {
        calculateToastBounds(
            screenBounds = screenBounds,
            insets = insets,
            toastWidth = FLOATING_WINDOW_WIDTH,
            toastHeight = FLOATING_WINDOW_HEIGHT,
            margin = 4,
            stackIndex = stackIndex,
            stackGap = 0,
        )
    } else {
        calculateToastBounds(
            screenBounds = screenBounds,
            insets = insets,
            toastWidth = FLOATING_CARD_WIDTH,
            toastHeight = FLOATING_CARD_HEIGHT,
            margin = 16,
            stackIndex = stackIndex,
            stackGap = 12,
        )
    }

    /**
     * AWT 窗口级点击兜底命中区：与卡片右上角关闭按钮对齐，避开透明外边距与底部操作区。
     */
    internal fun isInCloseFallbackZone(
        x: Int,
        y: Int,
        windowWidth: Int,
        supportsTranslucency: Boolean,
    ): Boolean {
        val rightPad = if (supportsTranslucency) SHADOW_INSET_HORIZONTAL else 0
        val topPad = if (supportsTranslucency) SHADOW_INSET_TOP else 0
        val maxX = windowWidth - rightPad
        val minX = maxX - 46
        return x in minX..maxX && y in topPad..(topPad + 44)
    }

    /**
     * 在所有屏幕右下角展示开播悬浮通票卡片。
     *
     * 一场直播只提醒一次，一直停留直到用户主动点击 × 或操作按钮。
     */
    fun showAlertOnAllScreens(streamer: Streamer) {
        SwingUtilities.invokeLater {
            if (isSessionDismissed(streamer)) return@invokeLater
            if (activePopups.containsKey(streamer.id)) return@invokeLater

            runCatching { Toolkit.getDefaultToolkit().beep() }

            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val devices = ge.screenDevices
            if (devices.isEmpty()) return@invokeLater

            val initialDark = runCatching { MonitorHost.store.config.value.themeMode != "light" }.getOrDefault(true)
            val fallbackBg = if (initialDark) DarkAppColors.cardBackground else LightAppColors.cardBackground
            val awtBg = java.awt.Color(
                (fallbackBg.red * 255).toInt(),
                (fallbackBg.green * 255).toInt(),
                (fallbackBg.blue * 255).toInt(),
            )
            val stackIndex = activePopups.size
            val dismissingState = mutableStateOf(false)
            val dialogList = mutableListOf<JDialog>()

            devices.forEach { device ->
                runCatching {
                    val gc = device.defaultConfiguration
                    val bounds = gc.bounds
                    val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
                    val supportsTranslucency = runCatching {
                        device.isWindowTranslucencySupported(
                            GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT,
                        )
                    }.getOrDefault(false)
                    val toastBounds = calculateFloatingToastBounds(
                        screenBounds = bounds,
                        insets = insets,
                        stackIndex = stackIndex,
                        supportsTranslucency = supportsTranslucency,
                    )

                    val closeAction = {
                        dismiss(streamer)
                    }

                    val dialog = ComposeDialog(gc).apply {
                        isUndecorated = true
                        isResizable = false
                        type = Window.Type.UTILITY
                        isAlwaysOnTop = true
                        setAutoRequestFocus(false)
                        focusableWindowState = true
                        if (supportsTranslucency) {
                            // 必须在 isUndecorated=true 之后、窗口变成 displayable 之前开启逐像素透明
                            isTransparent = true
                        } else {
                            background = awtBg
                            contentPane.background = awtBg
                        }
                        setBounds(toastBounds)

                        setContent {
                            val config by MonitorHost.store.config.collectAsState()
                            val isDark = config.themeMode != "light"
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
                                                overrides = RoomOverrides.of(streamer),
                                            )
                                        }
                                    },
                                    onOpenBrowser = {
                                        dismiss(streamer)
                                        val webUrl = com.liverec.desktop.platform.webUrlOf(
                                            streamer.platform,
                                            streamer.roomId,
                                        )
                                        DesktopUtils.openUrl(webUrl)
                                    },
                                    onClose = closeAction,
                                    floatingCanvas = supportsTranslucency,
                                    allowMotion = true,
                                    dismissing = dismissingState.value,
                                )
                            }
                        }

                        // AWT 窗口级鼠标点击双重保障：点击右上角关闭热区直接关闭，防止未聚焦首击被吃
                        addMouseListener(object : MouseAdapter() {
                            override fun mousePressed(e: MouseEvent) {
                                if (isInCloseFallbackZone(e.x, e.y, toastBounds.width, supportsTranslucency)) {
                                    closeAction()
                                }
                            }
                        })
                    }

                    dialog.isVisible = true
                    dialogList.add(dialog)
                }
            }

            if (dialogList.isNotEmpty()) {
                activePopups[streamer.id] = PopupGroup(
                    dialogs = dialogList,
                    dismissing = dismissingState,
                )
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
     * 关闭指定主播在所有屏幕上的弹窗，先触发轻落淡出动画再销毁窗口句柄。
     *
     * @param liveStartAtMillis 传非空表示用户点 × 或操作关闭，本场直播将记入已关闭集合。
     */
    private fun dismiss(streamerId: String, liveStartAtMillis: Long?) {
        SwingUtilities.invokeLater {
            if (liveStartAtMillis != null) {
                dismissedLiveKeys.add("$streamerId:$liveStartAtMillis")
            }
            val group = activePopups[streamerId] ?: return@invokeLater
            if (group.dismissing.value) return@invokeLater

            group.dismissing.value = true
            group.disposeTimer?.stop()
            val timer = Timer(135) {
                val current = activePopups[streamerId]
                if (current === group) {
                    activePopups.remove(streamerId)
                }
                group.dialogs.forEach { dialog ->
                    runCatching {
                        dialog.isVisible = false
                        dialog.dispose()
                    }
                }
            }.apply {
                isRepeats = false
            }
            group.disposeTimer = timer
            timer.start()
        }
    }

    /**
     * 应用退出时立即关闭并释放全部开播弹窗。
     */
    fun dismissAll() {
        SwingUtilities.invokeLater {
            activePopups.values.forEach { group ->
                group.disposeTimer?.stop()
                group.dialogs.forEach { dialog ->
                    runCatching {
                        dialog.isVisible = false
                        dialog.dispose()
                    }
                }
            }
            activePopups.clear()
        }
    }
}

/**
 * 悬浮玻璃通票式开播提醒卡片：
 * - 左半边无缝融合主播真实头像（无缓存时优雅降级为同色首字光环）
 * - 自动提取头像主色向右侧平台品牌色对角交融
 * - 支持透明浮窗多层高斯悬空投影、弹出微抬扫光与鼠标滑移 3D 追光交互
 */
@Composable
internal fun LiveAlertPopupCard(
    streamer: Streamer,
    onRecord: () -> Unit,
    onOpenBrowser: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    floatingCanvas: Boolean = true,
    allowMotion: Boolean = true,
    dismissing: Boolean = false,
    allowDiskAvatarLookup: Boolean = true,
    previewBitmap: ImageBitmap? = null,
    previewLiveTitle: String? = null,
) {
    val isDark = AppleColors.isDark
    val platformAccent = PlatformBrand.accentBarOf(streamer.platform, isDark)
    val platformSecondary = PlatformBrand.secondaryAccentOf(streamer.platform, isDark)
    val platformWord = PlatformBrand.brandWordOf(streamer.platform)

    val directory by RoomDirectory.entries.collectAsState()
    val dirEntry = directory[streamer.sessionKey]
    val liveTitle = previewLiveTitle?.takeIf { it.isNotBlank() }
        ?: dirEntry?.title?.takeIf { it.isNotBlank() }
        ?: RoomDirectory.titleOf(streamer.sessionKey)?.takeIf { it.isNotBlank() }
    val avatarUrl = dirEntry?.avatarUrl?.takeIf { it.isNotBlank() && !dirEntry.isStale(System.currentTimeMillis()) }
        ?: RoomDirectory.avatarUrlOf(streamer.sessionKey)

    val labels = roomLabelsOf(
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        displayName = streamer.displayName.takeIf { it.isNotBlank() },
        directory = directory,
    )

    val baseVisual = rememberStreamerAvatarVisual(
        name = labels.main,
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        avatarUrl = avatarUrl,
        allowDiskLookup = allowDiskAvatarLookup && previewBitmap == null,
    )
    val avatarVisual = remember(baseVisual, previewBitmap, streamer.id) {
        if (previewBitmap != null) {
            baseVisual.copy(
                bitmap = previewBitmap,
                dominantColor = AvatarPaletteCache.dominantColorOf(
                    "alert:${streamer.id}",
                    previewBitmap,
                    baseVisual.dominantColor,
                ),
            )
        } else {
            baseVisual
        }
    }
    val avatarColor = avatarVisual.dominantColor

    // 浮现 / 轻落退场动画（无动效模式直接保持静止可见）
    var entered by remember(allowMotion) { mutableStateOf(!allowMotion) }
    val arrivalShimmer = remember { Animatable(0f) }
    LaunchedEffect(allowMotion) {
        if (allowMotion) {
            entered = true
            arrivalShimmer.snapTo(0f)
            arrivalShimmer.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            )
        } else {
            entered = true
            arrivalShimmer.snapTo(0f)
        }
    }

    val enterScale by animateFloatAsState(
        targetValue = when {
            !allowMotion -> 1f
            dismissing -> 0.95f
            entered -> 1f
            else -> 0.94f
        },
        animationSpec = if (dismissing) {
            tween(durationMillis = 120, easing = FastOutSlowInEasing)
        } else {
            spring(dampingRatio = 0.78f, stiffness = 360f)
        },
        label = "alert_enter_scale",
    )
    val enterTranslationDp by animateDpAsState(
        targetValue = when {
            !allowMotion -> 0.dp
            dismissing -> 8.dp
            entered -> 0.dp
            else -> 14.dp
        },
        animationSpec = if (dismissing) {
            tween(durationMillis = 120, easing = FastOutSlowInEasing)
        } else {
            spring(dampingRatio = 0.78f, stiffness = 360f)
        },
        label = "alert_enter_y",
    )
    val enterAlpha by animateFloatAsState(
        targetValue = when {
            !allowMotion -> if (dismissing) 0f else 1f
            dismissing -> 0f
            entered -> 1f
            else -> 0f
        },
        animationSpec = tween(
            durationMillis = if (dismissing) 120 else 180,
            easing = FastOutSlowInEasing,
        ),
        label = "alert_enter_alpha",
    )

    // 鼠标在卡片内滑动时的持续追光、微 3D 倾角与反向视差
    var cardWidthPx by remember { mutableStateOf(1) }
    var cardHeightPx by remember { mutableStateOf(1) }
    var pointerHovered by remember { mutableStateOf(false) }
    var targetPointer by remember { mutableStateOf(Offset.Zero) }

    val motionEnabled = allowMotion && !dismissing
    val targetGlow = if (pointerHovered && motionEnabled) 1f else 0f
    val targetNormX = if (pointerHovered && motionEnabled && cardWidthPx > 1) {
        ((targetPointer.x / cardWidthPx.toFloat()) * 2f - 1f).coerceIn(-1f, 1f)
    } else 0f
    val targetNormY = if (pointerHovered && motionEnabled && cardHeightPx > 1) {
        ((targetPointer.y / cardHeightPx.toFloat()) * 2f - 1f).coerceIn(-1f, 1f)
    } else 0f
    val targetPxX = if (pointerHovered && motionEnabled) targetPointer.x else cardWidthPx * 0.5f
    val targetPxY = if (pointerHovered && motionEnabled) targetPointer.y else cardHeightPx * 0.5f

    val pointerSpring = remember { spring<Float>(dampingRatio = 0.85f, stiffness = 280f) }
    val glowAlpha by animateFloatAsState(targetGlow, pointerSpring, label = "alert_glow")
    val normX by animateFloatAsState(targetNormX, pointerSpring, label = "alert_nx")
    val normY by animateFloatAsState(targetNormY, pointerSpring, label = "alert_ny")
    val cursorX by animateFloatAsState(targetPxX, pointerSpring, label = "alert_cx")
    val cursorY by animateFloatAsState(targetPxY, pointerSpring, label = "alert_cy")

    val cardShape = if (floatingCanvas) RoundedCornerShape(20.dp) else RoundedCornerShape(14.dp)
    val cornerDp = if (floatingCanvas) 20.dp else 14.dp
    val baseBgAlpha = if (!floatingCanvas) 1f else if (isDark) 0.94f else 0.96f
    val frostedCardBg = AppleColors.CardBackground.copy(alpha = baseBgAlpha)

    Box(
        modifier = modifier
            .fillMaxSize()
            // 先套用整体浮入/浮出图形层，再留出内部阴影外边距，避免淡入/淡出瞬间裁剪掉外圈投影
            .graphicsLayer {
                alpha = enterAlpha
                scaleX = enterScale
                scaleY = enterScale
                translationY = enterTranslationDp.toPx()
            }
            .let { mod ->
                if (floatingCanvas) {
                    mod.padding(
                        start = SHADOW_INSET_HORIZONTAL.dp,
                        end = SHADOW_INSET_HORIZONTAL.dp,
                        top = SHADOW_INSET_TOP.dp,
                        bottom = SHADOW_INSET_BOTTOM.dp,
                    )
                } else mod
            },
    ) {
        // 1. 透明浮窗下的多层高斯悬空投影（留在卡片底层平面，衬托上方悬停上浮）
        if (floatingCanvas) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val radiusPx = cornerDp.toPx()
                val shadowBounds = RRect.makeXYWH(0f, 0f, w, h, radiusPx)
                val dyHover = glowAlpha * 0.6.dp.toPx()

                drawIntoCanvas { canvas ->
                    val skCanvas = canvas.nativeCanvas

                    // 1A. 柔和环境扩散投影（4.0 + 3*3.8 = 15.4dp <= 16dp，严格不截断）
                    val ambientOffsetY = 4.0.dp.toPx() + dyHover
                    val ambientSigma = 3.8.dp.toPx()
                    val ambientAlpha = if (isDark) 0.44f else 0.16f
                    Paint().use { paint ->
                        paint.isAntiAlias = true
                        paint.color = Color.Black.copy(alpha = ambientAlpha).toArgb()
                        MaskFilter.makeBlur(FilterBlurMode.NORMAL, ambientSigma).use { blur ->
                            paint.maskFilter = blur
                            skCanvas.save()
                            skCanvas.translate(0f, ambientOffsetY)
                            skCanvas.drawRRect(shadowBounds, paint)
                            skCanvas.restore()
                        }
                    }

                    // 1B. 头像主色与平台品牌色双频微光晕
                    val tintAlpha = (if (isDark) 0.22f else 0.13f) + glowAlpha * 0.08f
                    val haloOffsetY = 3.0.dp.toPx() + dyHover
                    val haloSigma = 3.8.dp.toPx()
                    Paint().use { paint ->
                        paint.isAntiAlias = true
                        Shader.makeLinearGradient(
                            SkiaPoint(0f, 0f),
                            SkiaPoint(w, 0f),
                            intArrayOf(
                                avatarColor.copy(alpha = tintAlpha).toArgb(),
                                platformAccent.copy(alpha = tintAlpha).toArgb(),
                            ),
                        ).use { shader ->
                            MaskFilter.makeBlur(FilterBlurMode.NORMAL, haloSigma).use { blur ->
                                paint.shader = shader
                                paint.maskFilter = blur
                                skCanvas.save()
                                skCanvas.translate(0f, haloOffsetY)
                                skCanvas.drawRRect(shadowBounds, paint)
                                skCanvas.restore()
                            }
                        }
                    }

                    // 1C. 近距贴合轮廓阴影，增强悬浮卡片下缘立体感
                    val contactOffsetY = 1.4.dp.toPx()
                    val contactSigma = 1.4.dp.toPx()
                    val contactAlpha = if (isDark) 0.28f else 0.09f
                    Paint().use { paint ->
                        paint.isAntiAlias = true
                        paint.color = Color.Black.copy(alpha = contactAlpha).toArgb()
                        MaskFilter.makeBlur(FilterBlurMode.NORMAL, contactSigma).use { blur ->
                            paint.maskFilter = blur
                            skCanvas.save()
                            skCanvas.translate(0f, contactOffsetY)
                            skCanvas.drawRRect(shadowBounds, paint)
                            skCanvas.restore()
                        }
                    }
                }
            }
        }

        // 2. 悬浮通票卡片本体（带实时指针追光、微 3D 倾角与反向视差）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(motionEnabled) {
                    cardWidthPx = size.width
                    cardHeightPx = size.height
                    if (!motionEnabled) {
                        pointerHovered = false
                        return@pointerInput
                    }
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Enter, PointerEventType.Move -> {
                                    event.changes.firstOrNull()?.position?.let { pos ->
                                        pointerHovered = true
                                        targetPointer = pos
                                    }
                                }
                                PointerEventType.Exit -> {
                                    pointerHovered = false
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    if (allowMotion && glowAlpha > 0.002f && !dismissing) {
                        rotationX = -normY * 2.4f
                        rotationY = normX * 2.8f
                        translationY = -glowAlpha * 2.5.dp.toPx()
                        cameraDistance = 14f * density
                    }
                }
                .clip(cardShape)
                .background(frostedCardBg)
                .border(
                    width = 0.8.dp,
                    color = if (isDark) AppleColors.HairlineBorderLight.copy(alpha = 0.72f) else AppleColors.HairlineBorder,
                    shape = cardShape,
                ),
        ) {
            // 2A. 裁切艺术背景层：对角双色渐变 + 左半羽化头像 + 到达高光 + 实时聚光 + 右下平台品牌锁 + 玻璃高光与流光描边
            Box(modifier = Modifier.matchParentSize().clip(cardShape)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val leftAlpha = if (isDark) 0.25f else 0.12f
                    val midAlpha = if (isDark) 0.10f else 0.05f
                    val rightAlpha = if (isDark) 0.20f else 0.10f
                    val endColor = platformSecondary ?: platformAccent
                    val gradientColors = if (platformSecondary != null) {
                        listOf(
                            avatarColor.copy(alpha = leftAlpha),
                            avatarColor.copy(alpha = midAlpha),
                            platformSecondary.copy(alpha = if (isDark) 0.13f else 0.06f),
                            platformAccent.copy(alpha = rightAlpha),
                        )
                    } else {
                        listOf(
                            avatarColor.copy(alpha = leftAlpha),
                            avatarColor.copy(alpha = midAlpha),
                            platformAccent.copy(alpha = rightAlpha * 0.55f),
                            platformAccent.copy(alpha = rightAlpha),
                        )
                    }
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = gradientColors,
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height * 0.38f),
                        ),
                    )
                    if (glowAlpha > 0.01f) {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    endColor.copy(alpha = (if (isDark) 0.22f else 0.16f) * glowAlpha),
                                    Color.Transparent,
                                ),
                                center = Offset(cursorX, cursorY),
                                radius = 230.dp.toPx(),
                            ),
                        )
                    }
                }

                // 2B. 左半边无缝羽化融合主播真实头像
                PassAvatarBleed(
                    visual = avatarVisual,
                    isDark = isDark,
                    glowAlpha = glowAlpha,
                    normX = normX,
                    normY = normY,
                    modifier = Modifier.align(Alignment.CenterStart).width(104.dp).fillMaxHeight(),
                )

                // 2C. 一次性刚弹出时的对角微光扫过 + 鼠标移动聚光
                val shimmerFrac = arrivalShimmer.value
                if (allowMotion && shimmerFrac in 0.01f..0.99f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val t = shimmerFrac * 1.6f - 0.3f
                        val bandStart = Offset(size.width * (t - 0.28f), 0f)
                        val bandEnd = Offset(size.width * (t + 0.28f), size.height)
                        val peakAlpha = (if (isDark) 0.11f else 0.28f) * kotlin.math.sin(shimmerFrac * kotlin.math.PI).toFloat()
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = peakAlpha),
                                    Color.Transparent,
                                ),
                                start = bandStart,
                                end = bandEnd,
                            ),
                        )
                    }
                }
                if (glowAlpha > 0.01f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val sheenColor = if (isDark) Color.White.copy(alpha = 0.12f * glowAlpha) else Color.White.copy(alpha = 0.40f * glowAlpha)
                        val haloColor = platformAccent.copy(alpha = (if (isDark) 0.16f else 0.10f) * glowAlpha)
                        drawRect(
                            brush = Brush.radialGradient(
                                0.0f to sheenColor,
                                0.42f to haloColor,
                                1.0f to Color.Transparent,
                                center = Offset(cursorX, cursorY),
                                radius = 195.dp.toPx(),
                            ),
                        )
                    }
                }

                // 2D. 右下角平台图腾与艺术字水印锁（反方向轻微视差，位于按钮上方绝不重叠）
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 44.dp)
                        .graphicsLayer {
                            alpha = 0.80f + glowAlpha * 0.20f
                            if (allowMotion && glowAlpha > 0.002f) {
                                translationX = normX * 5.dp.toPx()
                                translationY = normY * 2.5.dp.toPx()
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlatformBrandMotif(
                        platform = streamer.platform,
                        color = platformAccent,
                        secondaryColor = platformSecondary,
                        size = 28.dp,
                        alpha = if (isDark) 0.26f else 0.17f,
                    )
                    Text(
                        text = platformWord,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = if (streamer.platform == PlatformId.MISSEVAN) FontFamily.Serif else MaterialTheme.typography.titleMedium.fontFamily,
                        fontStyle = if (streamer.platform == PlatformId.HUYA || streamer.platform == PlatformId.MISSEVAN) FontStyle.Italic else FontStyle.Normal,
                        color = platformAccent.copy(alpha = if (isDark) 0.21f else 0.14f),
                        maxLines = 1,
                    )
                }

                // 2E. 顶部玻璃受光高光边 + 悬停双色流光边框
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cornerPx = cornerDp.toPx()
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0.0f to Color.White.copy(alpha = if (isDark) 0.16f else 0.85f),
                            0.18f to Color.White.copy(alpha = if (isDark) 0.04f else 0.14f),
                            0.42f to Color.Transparent,
                            1.0f to Color.Transparent,
                            startY = 0f,
                            endY = size.height,
                        ),
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        style = Stroke(width = 1.0.dp.toPx()),
                    )
                    if (glowAlpha > 0.01f) {
                        val focusStop = Color.White.copy(alpha = (if (isDark) 0.85f else 0.92f) * glowAlpha)
                        val leftStop = avatarColor.copy(alpha = 0.95f * glowAlpha)
                        val rightStop = (platformSecondary ?: platformAccent).copy(alpha = 0.92f * glowAlpha)
                        drawRoundRect(
                            brush = Brush.radialGradient(
                                0.0f to focusStop,
                                0.28f to leftStop,
                                0.60f to rightStop,
                                1.0f to Color.Transparent,
                                center = Offset(cursorX, cursorY),
                                radius = 195.dp.toPx(),
                            ),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                            style = Stroke(width = 1.6.dp.toPx()),
                        )
                    }
                }
            }

            // 2F. 头像左下角磨砂 LIVE 状态胶囊
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 10.dp, bottom = 10.dp)
                    .clip(CircleShape)
                    .background(Color(0xD914161D))
                    .border(0.6.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PulsingDot(color = StatusColors.Live, size = 5.dp, pulsing = allowMotion && !dismissing)
                Text(
                    text = "LIVE",
                    color = Color.White,
                    fontFamily = DesktopFontFamily,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            // 3. 前景内容区：向右缩进 84.dp 让出左半纯正融合头像
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 84.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // 顶行：平台色条 + 脉冲开播提示 + 平台徽章 + 磨砂关闭按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(platformAccent),
                        )
                        PulsingDot(
                            color = StatusColors.Queued,
                            size = 7.dp,
                            pulsing = allowMotion && !dismissing,
                        )
                        Text(
                            text = "开播提醒",
                            fontFamily = DesktopFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = StatusColors.Queued,
                            maxLines = 1,
                        )
                        PlatformBadge(streamer.platform)
                    }

                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeHovered by closeInteraction.collectIsHoveredAsState()
                    val closeBg by animateColorAsState(
                        targetValue = when {
                            closeHovered -> StatusColors.RecordingBg
                            isDark -> Color.White.copy(alpha = 0.08f)
                            else -> Color.Black.copy(alpha = 0.055f)
                        },
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "alert_close_bg",
                    )
                    val closeTint by animateColorAsState(
                        targetValue = if (closeHovered) AppleColors.SystemRed else AppleColors.LabelPrimary,
                        animationSpec = tween(AppMotion.QuickDurationMs),
                        label = "alert_close_tint",
                    )
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .desktopPressScale(closeInteraction, targetScale = 0.94f)
                            .clip(CircleShape)
                            .background(closeBg)
                            .border(0.6.dp, AppleColors.HairlineBorderLight.copy(alpha = 0.8f), CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = closeInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = onClose,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "关闭",
                            tint = closeTint,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                // 中行：主播昵称 + 直播标题
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = labels.main,
                        fontFamily = DesktopFontFamily,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = liveTitle ?: labels.sub,
                        fontFamily = DesktopFontFamily,
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 底区：发丝分隔线 + 常驻提示 + 快捷按钮
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    HorizontalDivider(
                        color = AppleColors.HairlineBorder.copy(alpha = 0.6f),
                        thickness = 0.6.dp,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "常驻提醒 · 点 × 关闭",
                            fontFamily = DesktopFontFamily,
                            fontSize = 10.sp,
                            color = AppleColors.LabelTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AlertCompactActionButton(
                                label = "去看看",
                                primary = false,
                                isDark = isDark,
                                onClick = onOpenBrowser,
                            )
                            AlertCompactActionButton(
                                label = "立即录制",
                                primary = true,
                                isDark = isDark,
                                onClick = onRecord,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCompactActionButton(
    label: String,
    primary: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val secondaryAlpha by animateFloatAsState(
        targetValue = when {
            isDark && hovered -> 0.15f
            isDark -> 0.09f
            hovered -> 0.11f
            else -> 0.06f
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "alert_action_secondary_alpha",
    )
    val primaryBg by animateColorAsState(
        targetValue = when {
            hovered && isDark -> Color(0xFF4AD96E)
            hovered -> Color(0xFF0E5A1C)
            else -> AppleColors.Accent
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "alert_action_primary_bg",
    )
    val bg = if (primary) {
        primaryBg
    } else {
        (if (isDark) Color.White else Color.Black).copy(alpha = secondaryAlpha)
    }
    val contentColor = if (primary) {
        if (isDark) Color(0xFF051C0B) else Color.White
    } else {
        AppleColors.LabelPrimary
    }
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = Modifier
            .height(26.dp)
            .desktopPressScale(interaction, targetScale = 0.96f)
            .clip(shape)
            .background(bg)
            .let { mod ->
                if (!primary) mod.border(0.7.dp, AppleColors.HairlineBorderLight, shape) else mod
            }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                PaddingValues(
                    horizontal = if (primary) 10.dp else 9.dp,
                    vertical = 0.dp,
                ),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (primary) Icons.Default.FiberManualRecord else Icons.Default.OpenInBrowser,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(if (primary) 9.dp else 11.5.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            color = contentColor,
            fontFamily = DesktopFontFamily,
            fontSize = 11.sp,
            fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}
