package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.formatLocalizedReplayDuration
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.screens.MonitorButton
import com.liverec.desktop.ui.screens.MonitorMetric
import com.liverec.desktop.ui.screens.MonitorRoomAction
import com.liverec.desktop.ui.screens.MonitorRowModel
import com.liverec.desktop.ui.screens.MonitorUiStatus
import com.liverec.desktop.ui.screens.monitorActionLabel
import com.liverec.desktop.ui.screens.monitorActions
import com.liverec.desktop.ui.screens.monitorTelemetry
import com.liverec.desktop.ui.screens.presentedStatus
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.skia.BlendMode as SkiaBlendMode
import org.jetbrains.skia.ColorFilter as SkiaColorFilter
import org.jetbrains.skia.ColorMatrix as SkiaColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter as SkiaImageFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader as SkiaShader
import org.jetbrains.skia.Surface as SkiaSurface
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val PassCardShape = RoundedCornerShape(AppDimens.RoomCardRadius)
internal val PassCardHeight = 174.dp
private val PassCardHoverSpring = spring<Float>(dampingRatio = 0.85f, stiffness = 280f)

/**
 * 卡片绘制期悬停/指针状态容器：
 * 仅在 `graphicsLayer` 与 `Canvas`/`drawWithCache` 阶段读取，鼠标划过卡片全程 0 组合期重组。
 */
private class PassCardHoverState {
    val hoverAlpha = Animatable(0f)
    var pointerX by mutableFloatStateOf(0f)
    var pointerY by mutableFloatStateOf(0f)
    var widthPx: Float = 1f
    var heightPx: Float = 1f
    var avatarWidthPx: Float = 0f

    fun normX(): Float = if (widthPx > 1f) ((pointerX / widthPx) * 2f - 1f).coerceIn(-1f, 1f) else 0f
    fun normY(): Float = if (heightPx > 1f) ((pointerY / heightPx) * 2f - 1f).coerceIn(-1f, 1f) else 0f
}

internal fun pastelLightCardTint(raw: Color, accent: Color): Color {
    val maxC = maxOf(raw.red, raw.green, raw.blue)
    val minC = minOf(raw.red, raw.green, raw.blue)
    val chroma = maxC - minC
    // 低饱和/暗灰头像先融入平台品牌色避免发灰发褐，再适度提亮作清透浅彩底色
    val hueReady = if (chroma < 0.10f || maxC < 0.30f) {
        lerp(raw, accent, 0.55f)
    } else {
        raw
    }
    val luma = 0.2126f * hueReady.red + 0.7152f * hueReady.green + 0.0722f * hueReady.blue
    return if (luma < 0.48f) {
        lerp(hueReady, Color.White, ((0.48f - luma) * 0.72f).coerceIn(0f, 0.42f))
    } else {
        hueReady
    }
}

internal fun roomCardBackdrop(
    size: Size,
    avatarWidth: Float,
    avatarColor: Color,
    platformAccent: Color,
    endColor: Color,
    dark: Boolean,
    selected: Boolean = false,
): List<Brush> {
    val tone = if (dark) avatarColor else pastelLightCardTint(avatarColor, endColor)
    val boost = if (selected) 0.02f else 0f
    val bridge = lerp(tone, endColor, 0.46f)
    return listOf(
        Brush.linearGradient(
            0f to tone.copy(alpha = 0.12f + boost),
            0.36f to tone.copy(alpha = 0.08f + boost),
            0.58f to bridge.copy(alpha = 0.055f + boost),
            0.8f to endColor.copy(alpha = 0.045f + boost),
            1f to platformAccent.copy(alpha = 0.055f + boost),
            end = Offset(size.width, size.height * 0.34f),
        ),
        Brush.radialGradient(
            0f to tone.copy(alpha = 0.065f),
            0.54f to bridge.copy(alpha = 0.032f),
            1f to Color.Transparent,
            center = Offset(avatarWidth * 0.92f, size.height * 0.5f),
            radius = (size.width * 0.46f).coerceAtLeast(1f),
        ),
    )
}

private fun computePassCardSplitPx(
    cardWidthPx: Int,
    density: Density,
    isDark: Boolean,
): Pair<Int, Int> = with(density) {
    val maxWidthDp = cardWidthPx.toDp()
    // 先限定头像 [112, 220]dp，再让右栏至少保住 196dp 操作区（窄卡双列时头像让位，最小保留 72dp）
    val avatarWidthDp = (maxWidthDp * 0.46f)
        .coerceIn(112.dp, 220.dp)
        .coerceAtMost((maxWidthDp - 196.dp).coerceAtLeast(72.dp))
    val avatarBleedWidthDp = if (isDark) {
        (avatarWidthDp + 58.dp).coerceAtMost(maxWidthDp * 0.72f)
    } else {
        // 浅色实体头像于右栏正文起笔（avatarWidthDp + 8dp）近旁完成溶出，窄双列卡下也不把暗头像渗到文本底下；整体柔彩由底层 1A 渐变渲染保证
        (avatarWidthDp + 10.dp).coerceAtMost(maxWidthDp * 0.62f)
    }
    avatarWidthDp.roundToPx() to avatarBleedWidthDp.roundToPx()
}

/**
 * 方案 B ③「真实头像融合通票双列卡」：
 * - 左半边无缝融合真实缓存头像（无缓存时优雅降级为同色系首字光环）
 * - 自动提取头像主体色调，向右侧自然过渡（深色沉稳降温、浅色纯净白底）
 * - 鼠标滑动时驱动 `PointerEventType.Move` 实时 GPU 追光、流光描边与轻量微抬升
 */
@Composable
internal fun PlatformPassCard(
    row: MonitorRowModel,
    label: String,
    entry: RoomDirectory.Entry?,
    session: RecordingSession?,
    allowMotion: Boolean,
    selected: Boolean,
    restoreFocus: Boolean,
    onFocusRestored: () -> Unit,
    onDetails: () -> Unit,
    onAction: (MonitorRoomAction) -> Unit,
    modifier: Modifier = Modifier,
    allowDiskAvatarLookup: Boolean = true,
    previewBitmap: ImageBitmap? = null,
    replaySession: ReplaySession? = null,
    isHotkeyTarget: Boolean = false,
    hotkeyLabel: String? = null,
    onSaveReplay: (() -> Unit)? = null,
    onStartReplay: (() -> Unit)? = null,
    onStopReplay: (() -> Unit)? = null,
    isReplayPinned: Boolean = false,
    onForwardCaptureReplay: (() -> Unit)? = null,
    isDragOverlay: Boolean = false,
    suppressHover: Boolean = false,
    showDragHint: Boolean = false,
    compact: Boolean = false,
    markOverlay: (@Composable () -> Unit)? = null,
) {
    val ms = LocalAppStrings.current.monitor
    val streamer = row.streamer
    val isDark = AppleColors.isDark
    val platformAccent = PlatformBrand.accentBarOf(streamer.platform, isDark)
    val platformSecondary = PlatformBrand.secondaryAccentOf(streamer.platform, isDark)
    val platformWord = PlatformBrand.brandWordOf(streamer.platform)
    val status = row.presentedStatus(ms)
    val telemetry = monitorTelemetry(session, ms)
    val isRecording = session?.phase == Phase.RECORDING
    val replayHotkey = hotkeyLabel?.takeIf { isHotkeyTarget && it.isNotBlank() }
    val saveReplay = onSaveReplay ?: { onAction(MonitorRoomAction.SaveReplay) }
    val forwardCaptureReplay = onForwardCaptureReplay ?: { onAction(MonitorRoomAction.ForwardCaptureReplay) }
    val startReplay = onStartReplay ?: { onAction(MonitorRoomAction.StartReplay) }
    val stopReplay = onStopReplay ?: { onAction(MonitorRoomAction.StopReplay) }
    val (actionLabel, primaryAction) = when {
        row.activeRecording -> ms.actionCardStopRecord to MonitorRoomAction.Stop
        row.uiStatus == MonitorUiStatus.ReplayBuffering -> ms.actionCardStopReplay to MonitorRoomAction.StopReplay
        row.uiStatus == MonitorUiStatus.Backoff || row.uiStatus == MonitorUiStatus.Dead -> ms.actionCardRetryCheck to MonitorRoomAction.Check
        row.uiStatus == MonitorUiStatus.WatchOnly -> ms.actionCardStartRecord to MonitorRoomAction.Start
        else -> ms.actionCardCheckNow to MonitorRoomAction.Check
    }
    val invokePrimary = { if (primaryAction == MonitorRoomAction.StopReplay) stopReplay() else onAction(primaryAction) }
    val isDangerAction = primaryAction == MonitorRoomAction.Stop
    val hideWatchOnlyNote = row.uiStatus == MonitorUiStatus.WatchOnly &&
        row.roomStatus.lastError.isNullOrBlank() && !row.roomStatus.rateLimited
    val diagnosis = listOfNotNull(
        telemetry.connectionMessage,
        status.detail?.takeUnless { it == status.label || hideWatchOnlyNote },
    ).joinToString(" · ").replace('\n', '·')

    val trigger = remember(streamer.id) { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            trigger.requestFocus()
            onFocusRestored()
        }
    }

    val avatarUrl = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }
    val baseVisual = rememberStreamerAvatarVisual(
        name = label,
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        avatarUrl = avatarUrl,
        allowDiskLookup = allowDiskAvatarLookup && previewBitmap == null,
    )
    val avatarVisual = remember(baseVisual, previewBitmap, streamer.id) {
        if (previewBitmap != null) {
            baseVisual.copy(
                bitmap = previewBitmap,
                dominantColor = AvatarPaletteCache.dominantColorOf("preview:${streamer.id}", previewBitmap, baseVisual.dominantColor),
                cacheKey = "preview:${streamer.id}",
            )
        } else {
            baseVisual
        }
    }
    val avatarColor = avatarVisual.dominantColor

    val motionEnabled = allowMotion && !suppressHover
    val hoverState = remember { PassCardHoverState() }
    var pointerHovered by remember { mutableStateOf(false) }
    val cardInteraction = remember { MutableInteractionSource() }
    val cardBg = AppleColors.CardBackground
    val hairlineBorder = AppleColors.HairlineBorder

    Box(modifier = modifier) {
        val cardContent: @Composable () -> Unit = card@{
            if (compact) {
                MonitorListRow(
                    row = row, label = label, avatar = avatarVisual, status = status,
                    telemetry = telemetry, diagnosis = diagnosis, title = entry?.title,
                    selected = selected, trigger = trigger, onDetails = onDetails,
                    isDragOverlay = isDragOverlay, suppressHover = suppressHover,
                    replaySession = replaySession,
                    badge = {
                        when {
                            replaySession != null -> ReplayPassStatus(replaySession, replayHotkey, allowMotion, !isDragOverlay)
                            isRecording -> StatusBadgePill(
                                text = status.label, color = StatusColors.Recording, isPulsing = allowMotion,
                                modifier = if (isDragOverlay) Modifier else Modifier.testTag("monitor-pulse:${streamer.id}"),
                            )
                            else -> DesktopStatusBadge(status.copy(detail = null))
                        }
                    },
                    actions = {
                        if (replaySession != null) {
                            ReplayPassActions(replaySession, streamer.liveMode, replayHotkey, saveReplay, stopReplay, platformAccent)
                        } else {
                            markOverlay?.invoke()
                            MonitorButton(actionLabel, invokePrimary, danger = isDangerAction, tonal = true)
                        }
                    },
                )
                return@card
            }
            val cardModifier = Modifier
                .fillMaxWidth()
                .height(PassCardHeight)
                .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-row:${streamer.id}"))
                .pointerInput(motionEnabled, showDragHint, suppressHover) {
                    if (!motionEnabled) {
                        hoverState.hoverAlpha.snapTo(0f)
                        if (!showDragHint || suppressHover) {
                            pointerHovered = false
                            return@pointerInput
                        }
                    }
                    coroutineScope {
                        var isHovered = false
                        var alphaJob: Job? = null
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                when (event.type) {
                                    PointerEventType.Enter, PointerEventType.Move -> {
                                        event.changes.firstOrNull()?.position?.let { pos ->
                                            hoverState.pointerX = pos.x
                                            hoverState.pointerY = pos.y
                                            if (!isHovered) {
                                                isHovered = true
                                                pointerHovered = true
                                                if (motionEnabled) {
                                                    alphaJob?.cancel()
                                                    alphaJob = launch {
                                                        hoverState.hoverAlpha.animateTo(1f, PassCardHoverSpring)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    PointerEventType.Exit -> {
                                        if (isHovered) {
                                            isHovered = false
                                            pointerHovered = false
                                            if (motionEnabled) {
                                                alphaJob?.cancel()
                                                alphaJob = launch {
                                                    hoverState.hoverAlpha.animateTo(0f, PassCardHoverSpring)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    val g = if (motionEnabled) hoverState.hoverAlpha.value else 0f
                    if (g > 0.002f) {
                        rotationX = -hoverState.normY() * 0.6f * g
                        rotationY = hoverState.normX() * 0.8f * g
                        translationY = -g * 1.dp.toPx()
                        cameraDistance = 14f * density
                    }
                }
                .let { mod ->
                    if (!isDark) {
                        val shadowAccent = lerp(Color(0xFF0F172A), platformAccent, 0.20f)
                        mod.softCardShadow(
                            shape = PassCardShape,
                            ambientColor = shadowAccent.copy(alpha = if (selected || row.activeRecording) 0.075f else 0.052f),
                            ambientBlur = 5.2.dp,
                            ambientOffsetY = 3.0.dp,
                            contactColor = Color(0xFF0F172A).copy(alpha = 0.055f),
                            contactBlur = 1.3.dp,
                            contactOffsetY = 1.0.dp,
                        )
                    } else mod
                }
                .clip(PassCardShape)
                // 底卡必须保持 100% 不透明，避免浅色模式下 Modifier.shadow 内部投影渗透成一块内嵌方框
                .background(cardBg)
                .border(
                    width = if (isDark) {
                        if (selected || row.activeRecording) 1.1.dp else 0.8.dp
                    } else {
                        if (selected || row.activeRecording) 1.25.dp else 0.95.dp
                    },
                    color = if (isDark) {
                        when {
                            selected -> platformAccent.copy(alpha = 0.62f)
                            row.activeRecording -> StatusColors.Recording.copy(alpha = 0.45f)
                            else -> hairlineBorder
                        }
                    } else {
                        when {
                            selected -> platformAccent.copy(alpha = 0.72f)
                            row.activeRecording -> StatusColors.Recording.copy(alpha = 0.56f)
                            else -> lerp(Color(0xFFC2CCDC), platformAccent, 0.18f)
                        }
                    },
                    shape = PassCardShape,
                )

            Box(modifier = cardModifier) {
                Layout(
                    modifier = Modifier.fillMaxSize(),
                    content = {
                        // 1. 艺术背景层（点击挂载在背景层而非最外层，避免 clickable(mergeDescendants=true) 吞掉 monitor-pulse testTag）
                        Layout(
                            modifier = Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = cardInteraction,
                                    indication = null,
                                    onClick = onDetails,
                                ),
                            content = {
                                // 1A. 背景氛围层：静态渐变缓存于 drawWithCache，悬停光晕仅在绘制期读 hoverState
                                Spacer(
                                    modifier = Modifier.drawWithCache {
                                        val endColor = platformSecondary ?: platformAccent
                                        val (avatarWidthPxInt, _) = computePassCardSplitPx(size.width.roundToInt(), this, isDark)
                                        val staticBrushes = roomCardBackdrop(
                                            size, avatarWidthPxInt.toFloat(), avatarColor, platformAccent, endColor, isDark, selected,
                                        )
                                        val hoverRadius = (if (isDark) 240.dp else 225.dp).toPx()
                                        val hoverTint = if (isDark) endColor else lerp(avatarColor, endColor, 0.50f)
                                        val hoverPeakAlpha = if (isDark) 0.12f else 0.08f
                                        onDrawBehind {
                                            for (brush in staticBrushes) {
                                                drawRect(brush = brush)
                                            }
                                            val g = if (motionEnabled) hoverState.hoverAlpha.value else 0f
                                            if (g > 0.01f) {
                                                drawRect(
                                                    brush = Brush.radialGradient(
                                                        colors = listOf(
                                                            hoverTint.copy(alpha = hoverPeakAlpha * g),
                                                            Color.Transparent,
                                                        ),
                                                        center = Offset(hoverState.pointerX, hoverState.pointerY),
                                                        radius = hoverRadius,
                                                    ),
                                                )
                                            }
                                        }
                                    },
                                )

                                // 1B. 左侧头像预烘焙柔焦融合层（无实时 Modifier.blur，无双 Offscreen）
                                PassAvatarBleedCore(
                                    visual = avatarVisual,
                                    isDark = isDark,
                                    staticGlowAlpha = 0f,
                                    staticNormX = 0f,
                                    staticNormY = 0f,
                                    hoverState = hoverState,
                                    allowMotion = motionEnabled,
                                    splitMode = true,
                                    focalWidth = null,
                                    focalWidthPxProvider = { hoverState.avatarWidthPx },
                                    platformAccent = platformSecondary ?: platformAccent,
                                    cleanLightSurface = true,
                                )

                                // 1C + 1D + 1E. 光标聚光扫光 + 平台品牌水印 + 顶部高光与追光流光边框
                                Box(
                                    modifier = Modifier.drawWithCache {
                                        val cornerPx = AppDimens.RoomCardRadius.toPx()
                                        val outerBorderPx = if (isDark) {
                                            if (selected || row.activeRecording) 1.1.dp else 0.8.dp
                                        } else {
                                            if (selected || row.activeRecording) 1.25.dp else 0.95.dp
                                        }.toPx()
                                        val topRimBrush = Brush.verticalGradient(
                                            0.0f to Color.White.copy(alpha = if (isDark) 0.14f else 0.76f),
                                            0.38f to Color.Transparent,
                                        )
                                        val stroke1 = Stroke(width = 1.dp.toPx())
                                        val strokeGlow = Stroke(width = (if (isDark) 1.6.dp else 1.4.dp).toPx())
                                        val innerInset = outerBorderPx + stroke1.width * 0.5f
                                        val innerTopLeft = Offset(innerInset, innerInset)
                                        val innerSize = Size(
                                            (size.width - innerInset * 2f).coerceAtLeast(1f),
                                            (size.height - innerInset * 2f).coerceAtLeast(1f),
                                        )
                                        val innerRadius = CornerRadius(
                                            (cornerPx - innerInset).coerceAtLeast(1f),
                                            (cornerPx - innerInset).coerceAtLeast(1f),
                                        )
                                        val glowInset = outerBorderPx + strokeGlow.width * 0.5f
                                        val glowTopLeft = Offset(glowInset, glowInset)
                                        val glowSize = Size(
                                            (size.width - glowInset * 2f).coerceAtLeast(1f),
                                            (size.height - glowInset * 2f).coerceAtLeast(1f),
                                        )
                                        val glowRadius = CornerRadius(
                                            (cornerPx - glowInset).coerceAtLeast(1f),
                                            (cornerPx - glowInset).coerceAtLeast(1f),
                                        )
                                        val sheenRadius = 195.dp.toPx()
                                        val lightBorderRadius = 185.dp.toPx()
                                        val rightTint = platformSecondary ?: platformAccent
                                        onDrawWithContent {
                                            val g = if (motionEnabled) hoverState.hoverAlpha.value else 0f
                                            // 1C. 实时鼠标聚光扫光层
                                            if (g > 0.01f) {
                                                val sheenColor = if (isDark) Color.White.copy(alpha = 0.13f * g) else Color.White.copy(alpha = 0.36f * g)
                                                val haloColor = platformAccent.copy(alpha = (if (isDark) 0.16f else 0.055f) * g)
                                                drawRect(
                                                    brush = Brush.radialGradient(
                                                        0.0f to sheenColor,
                                                        0.42f to haloColor,
                                                        1.0f to Color.Transparent,
                                                        center = Offset(hoverState.pointerX, hoverState.pointerY),
                                                        radius = sheenRadius,
                                                    ),
                                                )
                                            }
                                            // 1D. 品牌水印层
                                            drawContent()
                                            // 1E. 顶部受光高光内描边与光标追光流光边框（整体内缩至外层不透明边框以内，确保真实可见）
                                            drawRoundRect(
                                                brush = topRimBrush,
                                                topLeft = innerTopLeft,
                                                size = innerSize,
                                                cornerRadius = innerRadius,
                                                style = stroke1,
                                            )
                                            if (g > 0.01f) {
                                                if (isDark) {
                                                    drawRoundRect(
                                                        brush = Brush.radialGradient(
                                                            0.0f to Color.White.copy(alpha = 0.85f * g),
                                                            0.28f to avatarColor.copy(alpha = 0.95f * g),
                                                            0.60f to rightTint.copy(alpha = 0.92f * g),
                                                            1.0f to Color.Transparent,
                                                            center = Offset(hoverState.pointerX, hoverState.pointerY),
                                                            radius = sheenRadius,
                                                        ),
                                                        topLeft = glowTopLeft,
                                                        size = glowSize,
                                                        cornerRadius = glowRadius,
                                                        style = strokeGlow,
                                                    )
                                                } else {
                                                    if (!selected && !row.activeRecording) {
                                                        drawRoundRect(
                                                            color = platformAccent.copy(alpha = 0.24f * g),
                                                            topLeft = innerTopLeft,
                                                            size = innerSize,
                                                            cornerRadius = innerRadius,
                                                            style = stroke1,
                                                        )
                                                    }
                                                    drawRoundRect(
                                                        brush = Brush.radialGradient(
                                                            0.0f to platformAccent.copy(alpha = 0.58f * g),
                                                            0.48f to platformAccent.copy(alpha = 0.24f * g),
                                                            1.0f to Color.Transparent,
                                                            center = Offset(hoverState.pointerX, hoverState.pointerY),
                                                            radius = lightBorderRadius,
                                                        ),
                                                        topLeft = glowTopLeft,
                                                        size = glowSize,
                                                        cornerRadius = glowRadius,
                                                        style = strokeGlow,
                                                    )
                                                }
                                            }
                                        }
                                    },
                                ) {
                                    if (!isRecording && replaySession == null) {
                                        val lightBadgeInk = PlatformBrand.badgeColorsOf(streamer.platform, isDark = false).second
                                        val motifPrimary = if (isDark) {
                                            platformAccent
                                        } else {
                                            lerp(platformAccent, lightBadgeInk, 0.28f)
                                        }
                                        val motifSecondary = if (isDark) {
                                            platformSecondary
                                        } else {
                                            platformSecondary?.let { lerp(it, Color(0xFF007878), 0.35f) }
                                        }
                                        val wordColor = if (isDark) {
                                            platformAccent.copy(alpha = 0.11f)
                                        } else {
                                            val baseWord = if (streamer.platform == PlatformId.DOUYIN) {
                                                lerp(Color(0xFF181C29), platformAccent, 0.32f)
                                            } else {
                                                lerp(platformAccent, lightBadgeInk, 0.32f)
                                            }
                                            baseWord.copy(alpha = 0.105f)
                                        }
                                        Row(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(end = 14.dp, bottom = 46.dp)
                                                .graphicsLayer {
                                                    val g = if (motionEnabled) hoverState.hoverAlpha.value else 0f
                                                    alpha = if (isDark) (0.80f + g * 0.20f) else (0.86f + g * 0.14f)
                                                    if (g > 0.002f) {
                                                        translationX = hoverState.normX() * 5.dp.toPx() * g
                                                        translationY = hoverState.normY() * 2.5.dp.toPx() * g
                                                    }
                                                },
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            PlatformBrandMotif(
                                                platform = streamer.platform,
                                                color = motifPrimary,
                                                secondaryColor = motifSecondary,
                                                size = 21.dp,
                                                alpha = 0.16f,
                                            )
                                            Text(
                                                text = platformWord,
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontFamily = if (streamer.platform == PlatformId.MISSEVAN) FontFamily.Serif else MaterialTheme.typography.titleMedium.fontFamily,
                                                fontStyle = if (streamer.platform == PlatformId.HUYA || streamer.platform == PlatformId.MISSEVAN) FontStyle.Italic else FontStyle.Normal,
                                                color = wordColor,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            },
                        ) { bgMeasurables, bgConstraints ->
                            val w = bgConstraints.maxWidth
                            val h = bgConstraints.maxHeight
                            val (_, bleedW) = computePassCardSplitPx(w, this, isDark)
                            val fullConstraints = Constraints.fixed(w, h)
                            val bgAtmosphere = bgMeasurables[0].measure(fullConstraints)
                            val avatarBleed = bgMeasurables[1].measure(Constraints.fixed(bleedW.coerceIn(0, w), h))
                            val overlay = bgMeasurables[2].measure(fullConstraints)
                            layout(w, h) {
                                bgAtmosphere.placeRelative(0, 0)
                                avatarBleed.placeRelative(0, 0)
                                overlay.placeRelative(0, 0)
                            }
                        }

                        // 2. 右半边前景信息区：完整让出左半边头像，全栏清晰左对齐且不遮挡左侧头像
                        Column(
                            modifier = Modifier
                                .padding(end = 12.dp, top = 11.dp, bottom = 9.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            // 顶行：平台色条 + 平台角标 + 房间号 + 右侧弹性让位插槽（如打点胶囊）
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.width(3.dp).height(13.dp).clip(CircleShape).background(platformAccent))
                                PlatformBadge(streamer.platform)
                                Text(
                                    text = streamer.roomId,
                                    style = TabularNumberStyle,
                                    fontSize = 11.5.sp,
                                    color = AppleColors.LabelSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                markOverlay?.invoke()
                            }

                            // 中段：分为「主播名+标题」与「状态胶囊+实时遥测/历史诊断」两组
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(vertical = 1.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(trigger)
                                        .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-details:${streamer.id}"))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            role = Role.Button,
                                            onClick = onDetails,
                                        ),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = label,
                                        color = AppleColors.LabelPrimary,
                                        style = MaterialTheme.typography.bodyLarge,
                                        lineHeight = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    entry?.title?.takeIf { it.isNotBlank() && it != label }?.let { title ->
                                        Text(
                                            text = title,
                                            color = if (isDark) AppleColors.LabelSecondary else Color(0xFF474D5D),
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    if (replaySession != null) {
                                        ReplayPassStatus(replaySession, replayHotkey, allowMotion, showTestTags = !isDragOverlay)
                                        MonitorMetric(ms.replayBufferedFormat(replayBufferedDurationLabel(replaySession)))
                                        ReplayBufferProgress(replaySession, Modifier.height(3.dp))
                                    } else {
                                        if (isRecording) {
                                            StatusBadgePill(
                                                text = status.label,
                                                color = StatusColors.Recording,
                                                isPulsing = allowMotion,
                                                modifier = if (isDragOverlay) Modifier else Modifier.testTag("monitor-pulse:${streamer.id}"),
                                            )
                                        } else if (isDark) {
                                            DesktopStatusBadge(status.copy(detail = null))
                                        } else {
                                            LightPassStatusBadge(status.copy(detail = null))
                                        }

                                        val metricItems = listOfNotNull(telemetry.duration, telemetry.bitrate, telemetry.size)
                                        if (metricItems.isNotEmpty()) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                metricItems.forEachIndexed { idx, value ->
                                                    if (idx > 0) {
                                                        Text(
                                                            "·",
                                                            fontSize = 11.5.sp,
                                                            lineHeight = 14.sp,
                                                            style = TabularNumberStyle,
                                                            color = if (isDark) AppleColors.LabelTertiary else Color(0xFF4F5566),
                                                        )
                                                    }
                                                    MonitorMetric(value)
                                                }
                                            }
                                        }

                                        if (diagnosis.isNotEmpty()) {
                                            Text(
                                                text = diagnosis,
                                                fontSize = 11.5.sp,
                                                lineHeight = 14.sp,
                                                style = TabularNumberStyle,
                                                color = if (isDark) AppleColors.LabelSecondary else Color(0xFF4F5566),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }

                            // 底部动作条：保留通卡的留白与完整「在浏览器中打开」按钮，回放中替换为缓冲操作。
                            if (replaySession != null) {
                                ReplayPassActions(replaySession, streamer.liveMode, replayHotkey, saveReplay, stopReplay, platformAccent)
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                ) {
                                    if (isDark) {
                                        MonitorButton(
                                            label = ms.openInBrowser,
                                            onClick = { onAction(MonitorRoomAction.Open) },
                                            ghost = true,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        MonitorButton(
                                            label = actionLabel,
                                            onClick = invokePrimary,
                                            danger = isDangerAction,
                                            tonal = true,
                                        )
                                    } else {
                                        LightPassCardButton(
                                            label = ms.openInBrowser,
                                            onClick = { onAction(MonitorRoomAction.Open) },
                                            accentTint = platformAccent,
                                            ghost = true,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        LightPassCardButton(
                                            label = actionLabel,
                                            onClick = invokePrimary,
                                            accentTint = platformAccent,
                                            danger = isDangerAction,
                                            tonal = true,
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val cardW = constraints.maxWidth
                    val cardH = constraints.maxHeight
                    val (avatarWidthPx, _) = computePassCardSplitPx(cardW, this, isDark)
                    hoverState.widthPx = cardW.toFloat().coerceAtLeast(1f)
                    hoverState.heightPx = cardH.toFloat().coerceAtLeast(1f)
                    hoverState.avatarWidthPx = avatarWidthPx.toFloat()

                    val rightStartX = (avatarWidthPx + 8.dp.roundToPx()).coerceIn(0, cardW)
                    val bgPlaceable = measurables[0].measure(Constraints.fixed(cardW, cardH))
                    val fgPlaceable = measurables[1].measure(Constraints.fixed((cardW - rightStartX).coerceAtLeast(0), cardH))
                    layout(cardW, cardH) {
                        bgPlaceable.placeRelative(0, 0)
                        fgPlaceable.placeRelative(rightStartX, 0)
                    }
                }
                if (!isDragOverlay && showDragHint) {
                    CardDragGripBadge(
                        visible = pointerHovered && !suppressHover,
                        accentColor = platformAccent,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 8.dp, top = 8.dp),
                    )
                }
            }
        }
        if (isDragOverlay) {
            cardContent()
        } else {
            ContextMenuArea(items = {
                monitorActions(row, replaySession, isReplayPinned).map { action ->
                    ContextMenuItem(monitorActionLabel(action, replaySession, isReplayPinned, ms)) {
                        when (action) {
                            MonitorRoomAction.SaveReplay -> saveReplay()
                            MonitorRoomAction.ForwardCaptureReplay -> forwardCaptureReplay()
                            MonitorRoomAction.StartReplay -> startReplay()
                            MonitorRoomAction.StopReplay -> stopReplay()
                            else -> onAction(action)
                        }
                    }
                }
            }) {
                cardContent()
            }
        }
    }
}

internal val ReplaySession.canSaveFromUi: Boolean
    get() = phase == ReplayPhase.BUFFERING && !isSaving

internal fun replayStopTooltip(
    replaySession: ReplaySession,
    liveMode: LiveTriggerMode,
    ms: MonitorStrings = monitorStringsFor(AppLanguage.ZH_CN),
): String =
    if (replaySession.automatic && liveMode == LiveTriggerMode.INSTANT_REPLAY) ms.replayStopAutoTooltip
    else ms.replayStopManualTooltip

internal fun replayBufferedDurationLabel(replaySession: ReplaySession): String {
    val buffered = Format.formatClock(replaySession.bufferedMillis).removePrefix("00:")
    val target = Format.formatClock(replaySession.targetWindowSeconds * 1_000L).removePrefix("00:")
    return "$buffered / $target"
}

@Composable
internal fun ReplayBufferProgress(replaySession: ReplaySession, modifier: Modifier = Modifier.height(4.dp)) {
    val targetMillis = (replaySession.targetWindowSeconds * 1_000L).coerceAtLeast(1L)
    val fraction = (replaySession.bufferedMillis.toFloat() / targetMillis).coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { fraction },
        modifier = modifier.fillMaxWidth().clip(CircleShape),
        color = StatusColors.Info,
        trackColor = AppleColors.SurfaceElevated,
    )
}

@Composable
internal fun ReplayStatusBadge(replaySession: ReplaySession, allowMotion: Boolean) {
    val ms = LocalAppStrings.current.monitor
    StatusBadgePill(
        text = when (replaySession.phase) {
            ReplayPhase.PREPARING -> ms.replayBadgePreparing
            ReplayPhase.BUFFERING -> ms.replayBadgeBuffering
            ReplayPhase.STOPPING -> ms.replayBadgeStopping
        },
        color = StatusColors.Info,
        isPulsing = allowMotion && replaySession.phase == ReplayPhase.BUFFERING,
    )
}

@Composable
internal fun ReplaySaveButton(
    replaySession: ReplaySession,
    hotkeyLabel: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    label: String = LocalAppStrings.current.monitor.replaySaveLabel,
) {
    val ms = LocalAppStrings.current.monitor
    val duration = formatLocalizedReplayDuration(replaySession.targetWindowSeconds, ms)
    val tooltip = ms.replaySaveTooltip(duration, hotkeyLabel)
    AppTooltip(tooltip) {
        DesktopPrimaryButton(
            onClick = { onClick?.invoke() },
            modifier = modifier,
            enabled = replaySession.canSaveFromUi && onClick != null,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            if (replaySession.isSaving) {
                CircularProgressIndicator(Modifier.size(11.dp), color = LocalContentColor.current, strokeWidth = 1.5.dp)
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = if (replaySession.isSaving) ms.replaySavingLabel else label,
                style = TabularNumberStyle,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReplayPassStatus(
    replaySession: ReplaySession,
    hotkeyLabel: String?,
    allowMotion: Boolean,
    showTestTags: Boolean = true,
) {
    val ms = LocalAppStrings.current.monitor
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (replaySession.manualCapturing) {
            val targetSeconds = replaySession.manualCaptureTargetSeconds
            val captureLabel = ms.replayForwardShort(replaySession.manualCaptureElapsedSeconds, targetSeconds)
            StatusBadgePill(
                text = captureLabel,
                color = StatusColors.Live,
                isPulsing = allowMotion,
                modifier = if (showTestTags) Modifier.testTag("replay-manual-capturing-badge") else Modifier,
            )
        } else {
            ReplayStatusBadge(replaySession, allowMotion)
            if (hotkeyLabel != null) {
                AppTooltip(ms.replayHotkeyPrefix(hotkeyLabel), modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = hotkeyLabel,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(AppleColors.SurfaceElevated)
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

private data class LightStatusBadgePalette(
    val background: Color,
    val border: Color,
    val iconBg: Color,
    val iconTint: Color,
    val labelColor: Color,
)

@Composable
private fun LightPassStatusBadge(
    status: DesktopStatusModel,
    modifier: Modifier = Modifier,
) {
    val palette = when (status.tone) {
        DesktopStatusTone.Neutral -> LightStatusBadgePalette(
            background = Color(0xECFFFFFF),
            border = Color(0xFFC4CEDE),
            iconBg = Color(0xFFE7ECF5),
            iconTint = Color(0xFF565E70),
            labelColor = Color(0xFF232836),
        )
        DesktopStatusTone.Info -> LightStatusBadgePalette(
            background = Color(0xFFEEF5FF),
            border = Color(0xFFC2DAFA),
            iconBg = Color(0xFFDCEBFF),
            iconTint = Color(0xFF0A6CE0),
            labelColor = Color(0xFF143B6E),
        )
        DesktopStatusTone.Good -> LightStatusBadgePalette(
            background = Color(0xFFECF9F0),
            border = Color(0xFFB8E6C6),
            iconBg = Color(0xFFD6F3DF),
            iconTint = Color(0xFF178038),
            labelColor = Color(0xFF144D26),
        )
        DesktopStatusTone.Warning -> LightStatusBadgePalette(
            background = Color(0xFFFFF6E8),
            border = Color(0xFFF2D19E),
            iconBg = Color(0xFFFDEACC),
            iconTint = Color(0xFFB56200),
            labelColor = Color(0xFF6E3B00),
        )
        DesktopStatusTone.Critical -> LightStatusBadgePalette(
            background = Color(0xFFFFF0EF),
            border = Color(0xFFF5BFBA),
            iconBg = Color(0xFFFDE0DD),
            iconTint = Color(0xFFC92A22),
            labelColor = Color(0xFF7D1D18),
        )
    }
    val numberStyle = LocalTextStyle.current.merge(TabularNumberStyle)
    val badgeShape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(badgeShape)
            .background(palette.background)
            .border(0.9.dp, palette.border, badgeShape)
            .padding(horizontal = 8.dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(palette.iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = status.icon,
                contentDescription = null,
                tint = palette.iconTint,
                modifier = Modifier.size(11.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = status.label,
                color = palette.labelColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                style = numberStyle,
            )
            status.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(
                    text = detail,
                    color = Color(0xFF4F5566),
                    fontSize = 11.5.sp,
                    style = numberStyle,
                )
            }
        }
    }
}

@Composable
private fun LightPassCardButton(
    label: String,
    onClick: () -> Unit,
    accentTint: Color,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    ghost: Boolean = false,
    tonal: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }

    val shape = AppDimens.RadiusControl
    val focusColor = if (danger) AppleColors.SystemRed.copy(alpha = 0.50f) else AppleColors.Accent.copy(alpha = 0.55f)
    val ghostHoverBg = animateHoverWash(
        hovered = ghost && hovered,
        tint = Color(0xFF1A2238),
        tintAlpha = 0.055f,
    )

    val bg by animateColorAsState(
        targetValue = when {
            ghost -> Color.Transparent
            tonal && danger -> if (hovered) Color(0xF5FFE2DF) else Color(0xEEFFF0EF)
            tonal -> if (hovered) lerp(Color(0xFFFFFFFF), accentTint, 0.12f).copy(alpha = 0.96f) else Color.White.copy(alpha = 0.80f)
            danger -> if (hovered) Color(0xF5FFF0EF) else Color.White.copy(alpha = 0.84f)
            else -> if (hovered) Color(0xF5F6F8FC) else Color.White.copy(alpha = 0.84f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "light_pass_btn_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> focusColor
            ghost -> Color.Transparent
            tonal && danger -> if (hovered) AppleColors.SystemRed.copy(alpha = 0.56f) else Color(0xFFF3B8B3)
            tonal -> if (hovered) lerp(Color(0xFFB3BED0), accentTint, 0.42f) else lerp(Color(0xFFC4CEDE), accentTint, 0.18f)
            danger -> if (hovered) AppleColors.SystemRed.copy(alpha = 0.58f) else AppleColors.SystemRed.copy(alpha = 0.36f)
            else -> if (hovered) Color(0xFFB3BED0) else Color(0xFFC4CEDE)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "light_pass_btn_border",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            danger && ghost && hovered -> AppleColors.DangerText
            danger && ghost -> Color(0xFF4A5060)
            tonal && danger && hovered -> Color(0xFFB42318)
            danger -> AppleColors.DangerText
            ghost && hovered -> Color(0xFF141824)
            ghost -> Color(0xFF4A5060)
            else -> Color(0xFF141824)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "light_pass_btn_fg",
    )

    val borderWidth = if (focused) 1.2.dp else 0.9.dp
    Row(
        modifier = modifier
            .height(32.dp)
            .onFocusChanged { focused = it.isFocused }
            .desktopPressScale(interaction, targetScale = 0.97f)
            .clip(shape)
            .background(if (ghost) ghostHoverBg else bg)
            .then(
                if (!ghost || focused) {
                    Modifier.border(borderWidth, borderColor, shape)
                } else {
                    Modifier
                },
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = TabularNumberStyle,
            color = contentColor,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontWeight = if (tonal) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReplayPassActions(
    replaySession: ReplaySession,
    liveMode: LiveTriggerMode,
    hotkeyLabel: String?,
    onSaveReplay: (() -> Unit)?,
    onStopReplay: (() -> Unit)?,
    platformAccent: Color,
) {
    val ms = LocalAppStrings.current.monitor
    val isDark = AppleColors.isDark
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
    ) {
        if (onStopReplay != null && replaySession.phase != ReplayPhase.STOPPING) {
            AppTooltip(replayStopTooltip(replaySession, liveMode, ms)) {
                if (isDark) {
                    MonitorButton(ms.actionCardStopReplay, onStopReplay)
                } else {
                    LightPassCardButton(ms.actionCardStopReplay, onStopReplay, accentTint = platformAccent)
                }
            }
        }
        ReplaySaveButton(
            replaySession = replaySession,
            hotkeyLabel = hotkeyLabel,
            onClick = onSaveReplay,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

private data class MoodGlowKey(
    val avatarKey: String,
    val bmpIdentity: Int,
    val bmpWidth: Int,
    val bmpHeight: Int,
)

/**
 * 轻量头像柔焦氛围尾巴缓存（72×72 独立分辨率，约 20KB/张，最大 64 张）：
 * 与卡片渲染宽高彻底解耦，仅在 `bmp` 首次出现时异步生成一次极小模糊纹理，
 * 窗口拖拽拉伸或检视抽屉开关期间绝不按尺寸分桶重烘焙，杜绝变形与卡顿。
 */
private object PassAvatarMoodGlowCache {
    private const val MAX_ENTRIES = 64
    private const val GLOW_SIZE = 72
    private const val BLUR_SIGMA = 4.8f

    private data class Entry(
        val glow: ImageBitmap,
        val sourceRef: WeakReference<ImageBitmap>,
    )

    private val lock = Any()
    private val cache = LinkedHashMap<MoodGlowKey, Entry>(64, 0.75f, true)
    private val inFlight = HashMap<MoodGlowKey, Deferred<ImageBitmap?>>()
    private val bakeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun peek(key: MoodGlowKey, expectedSource: ImageBitmap): ImageBitmap? {
        synchronized(lock) {
            val entry = cache[key] ?: return null
            if (entry.sourceRef.get() !== expectedSource) {
                cache.remove(key)
                return null
            }
            return entry.glow
        }
    }

    suspend fun getOrBake(
        key: MoodGlowKey,
        source: ImageBitmap,
    ): ImageBitmap? {
        peek(key, source)?.let { return it }
        var created: Deferred<ImageBitmap?>? = null
        val job = synchronized(lock) {
            cache[key]?.let { entry ->
                if (entry.sourceRef.get() === source) {
                    return entry.glow
                }
            }
            inFlight[key] ?: bakeScope.async(start = CoroutineStart.LAZY) {
                try {
                    val glow = bakeMoodGlowBitmap(source)
                    if (glow != null) {
                        store(key, glow, source)
                    }
                    glow
                } finally {
                    synchronized(lock) {
                        inFlight.remove(key)
                    }
                }
            }.also {
                inFlight[key] = it
                created = it
            }
        }
        created?.start()
        return try {
            job.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun store(key: MoodGlowKey, glow: ImageBitmap, source: ImageBitmap) {
        synchronized(lock) {
            cache[key] = Entry(glow, WeakReference(source))
            while (cache.size > MAX_ENTRIES) {
                val iter = cache.entries.iterator()
                if (!iter.hasNext()) break
                iter.next()
                iter.remove()
            }
        }
    }

    private fun bakeMoodGlowBitmap(source: ImageBitmap): ImageBitmap? = runCatching {
        val srcImage = SkiaImage.makeFromBitmap(source.asSkiaBitmap())
        try {
            val srcRect = computeCropSrcRect(
                srcW = srcImage.width.toFloat(),
                srcH = srcImage.height.toFloat(),
                dstW = GLOW_SIZE.toFloat(),
                dstH = GLOW_SIZE.toFloat(),
                extraScale = 1.04f,
            )
            SkiaSurface.makeRasterN32Premul(GLOW_SIZE, GLOW_SIZE).use { tmpSrc ->
                tmpSrc.canvas.clear(0x00000000)
                SkiaPaint().use { p ->
                    p.isAntiAlias = true
                    tmpSrc.canvas.drawImageRect(
                        srcImage,
                        srcRect,
                        SkiaRect.makeWH(GLOW_SIZE.toFloat(), GLOW_SIZE.toFloat()),
                        SamplingMode.MITCHELL,
                        p,
                        true,
                    )
                }
                tmpSrc.makeImageSnapshot().use { snap ->
                    SkiaSurface.makeRasterN32Premul(GLOW_SIZE, GLOW_SIZE).use { blurred ->
                        blurred.canvas.clear(0x00000000)
                        SkiaPaint().use { blurPaint ->
                            SkiaImageFilter.makeBlur(BLUR_SIGMA, BLUR_SIGMA, FilterTileMode.CLAMP).use { blurFilter ->
                                blurPaint.imageFilter = blurFilter
                                blurred.canvas.drawImage(snap, 0f, 0f, blurPaint)
                            }
                        }
                        blurred.makeImageSnapshot().use { it.toComposeImageBitmap() }
                    }
                }
            }
        } finally {
            srcImage.close()
        }
    }.getOrNull()
}

private fun computeCropSrcRect(
    srcW: Float,
    srcH: Float,
    dstW: Float,
    dstH: Float,
    extraScale: Float = 1.04f,
): SkiaRect {
    val srcAspect = srcW / srcH.coerceAtLeast(1f)
    val dstAspect = dstW / dstH.coerceAtLeast(1f)
    val cropW: Float
    val cropH: Float
    if (srcAspect > dstAspect) {
        cropH = srcH / extraScale
        cropW = cropH * dstAspect
    } else {
        cropW = srcW / extraScale
        cropH = cropW / dstAspect
    }
    val left = ((srcW - cropW) * 0.5f).coerceAtLeast(0f)
    val top = ((srcH - cropH) * 0.5f).coerceAtLeast(0f)
    return SkiaRect.makeXYWH(left, top, cropW.coerceAtMost(srcW), cropH.coerceAtMost(srcH))
}

private object PassBleedMasks {
    val darkMoodToneFilter: SkiaColorFilter by lazy {
        SkiaColorFilter.makeMatrix(
            SkiaColorMatrix(
                0.62f, 0f, 0f, 0f, 0f,
                0f, 0.62f, 0f, 0f, 0f,
                0f, 0f, 0.62f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    val darkSharpToneFilter: SkiaColorFilter by lazy {
        SkiaColorFilter.makeMatrix(
            SkiaColorMatrix(
                0.78f, 0f, 0f, 0f, 0f,
                0f, 0.78f, 0f, 0f, 0f,
                0f, 0f, 0.78f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    private fun maskColors(alphas: FloatArray): IntArray = IntArray(alphas.size) { i ->
        val a = (alphas[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        a shl 24
    }

    val lightB1OverlayStops = floatArrayOf(0.00f, 0.58f, 0.82f, 1.00f)
    val lightB1MaskStops = floatArrayOf(0.00f, 0.64f, 0.74f, 0.83f, 0.91f, 0.97f, 1.00f)
    val lightB1MaskColors = maskColors(floatArrayOf(1.00f, 1.00f, 0.68f, 0.32f, 0.09f, 0.015f, 0.00f))
    val lightB2MaskStops = floatArrayOf(0.00f, 0.60f, 0.70f, 0.79f, 0.87f, 0.94f, 0.98f, 1.00f)
    val lightB2MaskColors = maskColors(floatArrayOf(1.00f, 1.00f, 0.82f, 0.50f, 0.18f, 0.03f, 0.00f, 0.00f))

    val stdB1OverlayStops = floatArrayOf(0.00f, 0.48f, 0.78f, 1.00f)
    val stdB1LightOverlayStops = floatArrayOf(0.00f, 0.48f, 0.76f, 1.00f)
    val stdB1HMaskStops = floatArrayOf(0.00f, 0.10f, 0.42f, 0.58f, 0.72f, 0.85f, 0.94f, 1.00f)
    val stdB1HMaskColors = maskColors(floatArrayOf(0.58f, 0.88f, 0.84f, 0.54f, 0.28f, 0.10f, 0.02f, 0.00f))
    val stdB1VMaskStops = floatArrayOf(0.00f, 0.12f, 0.22f, 0.78f, 0.88f, 1.00f)
    val stdB1VMaskColors = maskColors(floatArrayOf(0.60f, 0.94f, 1.00f, 1.00f, 0.94f, 0.60f))

    val stdB2VignetteStops = floatArrayOf(0.00f, 0.24f, 0.76f, 1.00f)
    val stdB2VignetteColors = intArrayOf(0x26101118, 0x00000000, 0x00000000, 0x26101118)
    val stdB2HMaskStops = floatArrayOf(0.00f, 0.06f, 0.13f, 0.19f, 0.42f, 0.54f, 0.66f, 0.77f, 0.87f, 0.95f, 1.00f)
    val stdB2HMaskColors = maskColors(floatArrayOf(0.34f, 0.68f, 0.93f, 1.00f, 1.00f, 0.85f, 0.58f, 0.30f, 0.11f, 0.025f, 0.00f))
    val stdB2VMaskStops = floatArrayOf(0.00f, 0.09f, 0.17f, 0.83f, 0.91f, 1.00f)
    val stdB2VMaskColors = maskColors(floatArrayOf(0.56f, 0.88f, 1.00f, 1.00f, 0.88f, 0.56f))

    val legacyVignetteStops = floatArrayOf(0.00f, 0.28f, 0.72f, 1.00f)
    val legacyVignetteColors = intArrayOf(0x55101118, 0x00000000, 0x00000000, 0x66101118)
    val legacyHOverlayStops = floatArrayOf(0.00f, 0.50f, 1.00f)
    val legacyLightHOverlayStops = floatArrayOf(0.00f, 0.68f, 1.00f)
    val legacyMaskStops = floatArrayOf(0.00f, 0.34f, 0.68f, 0.92f, 1.00f)
    val legacyMaskColors = maskColors(floatArrayOf(0.96f, 0.88f, 0.34f, 0.00f, 0.00f))
}

private fun drawSkiaSourceOrRadial(
    canvas: org.jetbrains.skia.Canvas,
    img: SkiaImage?,
    dstW: Float,
    dstH: Float,
    colorFilter: SkiaColorFilter?,
    extraScale: Float,
    radialCenterColor: Color,
    radialEdgeColor: Color,
    sampling: SamplingMode,
) {
    val dstRect = SkiaRect.makeWH(dstW, dstH)
    if (img != null && !img.isClosed) {
        val srcRect = computeCropSrcRect(
            srcW = img.width.toFloat(),
            srcH = img.height.toFloat(),
            dstW = dstW,
            dstH = dstH,
            extraScale = extraScale,
        )
        SkiaPaint().use { paint ->
            paint.isAntiAlias = true
            paint.colorFilter = colorFilter
            canvas.drawImageRect(img, srcRect, dstRect, sampling, paint, true)
        }
    } else {
        val cx = dstW * 0.5f
        val cy = dstH * 0.5f
        val radius = maxOf(dstW, dstH) * 0.72f
        SkiaPaint().use { paint ->
            SkiaShader.makeRadialGradient(
                cx,
                cy,
                radius,
                intArrayOf(radialCenterColor.toArgb(), radialEdgeColor.toArgb()),
                floatArrayOf(0f, 1f),
            ).use { shader ->
                paint.shader = shader
                canvas.drawRect(dstRect, paint)
            }
        }
    }
}

private fun applySkiaLinearMask(
    canvas: org.jetbrains.skia.Canvas,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    stops: FloatArray,
    maskColors: IntArray,
    rect: SkiaRect,
) {
    SkiaPaint().use { paint ->
        paint.isAntiAlias = true
        paint.blendMode = SkiaBlendMode.DST_IN
        SkiaShader.makeLinearGradient(x0, y0, x1, y1, maskColors, stops).use { shader ->
            paint.shader = shader
            // 外扩遮罩填充矩形，确保 Mitchell/线性抗锯齿在边界产生的亚像素也被完全乘零，消除 1px 接缝亮线。
            canvas.drawRect(
                SkiaRect.makeLTRB(rect.left - 4f, rect.top - 4f, rect.right + 8f, rect.bottom + 4f),
                paint,
            )
        }
    }
}

private fun applySkiaLinearOverlay(
    canvas: org.jetbrains.skia.Canvas,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    stops: FloatArray,
    colors: IntArray,
    rect: SkiaRect,
) {
    SkiaPaint().use { paint ->
        SkiaShader.makeLinearGradient(x0, y0, x1, y1, colors, stops).use { shader ->
            paint.shader = shader
            canvas.drawRect(rect, paint)
        }
    }
}

@Composable
internal fun PassAvatarBleed(
    visual: StreamerAvatarVisual,
    isDark: Boolean,
    glowAlpha: Float,
    normX: Float,
    normY: Float,
    modifier: Modifier = Modifier,
    splitMode: Boolean = false,
    focalWidth: Dp? = null,
    platformAccent: Color? = null,
    cleanLightSurface: Boolean = false,
) {
    PassAvatarBleedCore(
        visual = visual,
        isDark = isDark,
        staticGlowAlpha = glowAlpha,
        staticNormX = normX,
        staticNormY = normY,
        hoverState = null,
        allowMotion = true,
        modifier = modifier,
        splitMode = splitMode,
        focalWidth = focalWidth,
        focalWidthPxProvider = null,
        platformAccent = platformAccent,
        cleanLightSurface = cleanLightSurface,
    )
}

@Composable
private fun PassAvatarBleedCore(
    visual: StreamerAvatarVisual,
    isDark: Boolean,
    staticGlowAlpha: Float,
    staticNormX: Float,
    staticNormY: Float,
    hoverState: PassCardHoverState?,
    allowMotion: Boolean,
    modifier: Modifier = Modifier,
    splitMode: Boolean = false,
    focalWidth: Dp? = null,
    focalWidthPxProvider: (() -> Float)? = null,
    platformAccent: Color? = null,
    cleanLightSurface: Boolean = false,
) {
    val bmp = visual.bitmap
    val baseColor = visual.dominantColor
    if (bmp == null && splitMode) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            Layout(content = {
                Box(
                    Modifier.fillMaxSize().clip(CircleShape).background(baseColor.copy(alpha = 0.11f)).padding(6.dp)
                        .clip(CircleShape).background(baseColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(visual.glyph, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }) { children, constraints ->
                val slot = (focalWidthPxProvider?.invoke()?.roundToInt() ?: focalWidth?.roundToPx() ?: constraints.maxWidth)
                    .coerceIn(0, constraints.maxWidth)
                val diameter = minOf(80.dp.roundToPx(), (slot * 0.78f).roundToInt(), constraints.maxHeight)
                val avatar = children.single().measure(Constraints.fixed(diameter, diameter))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    avatar.placeRelative((slot - diameter) / 2, (constraints.maxHeight - diameter) / 2)
                }
            }
        }
        return
    }
    val blendAccent = platformAccent ?: baseColor
    val cardBg = AppleColors.CardBackground
    val windowBg = AppleColors.WindowBackground

    val glowKey = remember(visual.cacheKey, bmp) {
        bmp?.let {
            MoodGlowKey(
                avatarKey = visual.cacheKey,
                bmpIdentity = System.identityHashCode(it),
                bmpWidth = it.width,
                bmpHeight = it.height,
            )
        }
    }

    var moodGlowBitmap by remember(glowKey, bmp) {
        mutableStateOf(
            if (bmp != null && glowKey != null) PassAvatarMoodGlowCache.peek(glowKey, bmp) else null,
        )
    }

    LaunchedEffect(glowKey, bmp) {
        if (bmp != null && glowKey != null) {
            val cached = PassAvatarMoodGlowCache.peek(glowKey, bmp)
            if (cached != null) {
                moodGlowBitmap = cached
            } else {
                val baked = PassAvatarMoodGlowCache.getOrBake(glowKey, bmp)
                if (baked != null) {
                    moodGlowBitmap = baked
                }
            }
        } else {
            moodGlowBitmap = null
        }
    }

    val skiaSourceImage = remember(bmp) {
        bmp?.let { runCatching { SkiaImage.makeFromBitmap(it.asSkiaBitmap()) }.getOrNull() }
    }
    DisposableEffect(skiaSourceImage) {
        onDispose { skiaSourceImage?.close() }
    }

    val skiaGlowImage = remember(moodGlowBitmap) {
        moodGlowBitmap?.let { runCatching { SkiaImage.makeFromBitmap(it.asSkiaBitmap()) }.getOrNull() }
    }
    DisposableEffect(skiaGlowImage) {
        onDispose { skiaGlowImage?.close() }
    }

    Box(
        modifier = modifier.clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val parallaxModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val g = hoverState?.let { if (allowMotion) it.hoverAlpha.value else 0f } ?: staticGlowAlpha
                if (g > 0.002f) {
                    val nx = hoverState?.normX() ?: staticNormX
                    val ny = hoverState?.normY() ?: staticNormY
                    val scaleFactor = if (splitMode) (1.0f + g * 0.04f) else (1.0f + g * 0.06f)
                    scaleX = scaleFactor
                    scaleY = scaleFactor
                    // 按当前缩放单边富余量钳制视差位移，杜绝窄卡悬停时左/右/上/下缘露缝。
                    val marginX = size.width * (scaleFactor - 1f) * 0.45f
                    val marginY = size.height * (scaleFactor - 1f) * 0.45f
                    val maxDx = minOf(if (splitMode) 3.dp.toPx() else 5.dp.toPx(), marginX)
                    val maxDy = minOf(if (splitMode) 2.5.dp.toPx() else 4.dp.toPx(), marginY)
                    translationX = -nx * maxDx
                    translationY = -ny * maxDy
                }
            }

        // 实时 GPU 等比裁剪与 Skia 图层蒙版合成：随卡片宽度无极等比重算源矩形，绝不拉伸或滞后
        Canvas(modifier = parallaxModifier) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas
            val skiaCanvas = drawContext.canvas.nativeCanvas
            val fullRect = SkiaRect.makeWH(w, h)
            val srcImg = skiaSourceImage?.takeIf { !it.isClosed }
            val glowImg = skiaGlowImage?.takeIf { !it.isClosed } ?: srcImg

            if (splitMode) {
                if (!isDark && cleanLightSurface) {
                    // B1. 右侧柔焦过渡层（仅含真实位图时需氛围尾巴），末端纯白收尾不混色雾
                    val b1Save = skiaCanvas.saveLayer(fullRect, null)
                    try {
                        drawSkiaSourceOrRadial(
                            canvas = skiaCanvas,
                            img = glowImg,
                            dstW = w,
                            dstH = h,
                            colorFilter = null,
                            extraScale = 1.04f,
                            radialCenterColor = baseColor.copy(alpha = 0.94f),
                            radialEdgeColor = baseColor.copy(alpha = 0.72f),
                            sampling = SamplingMode.LINEAR,
                        )
                        applySkiaLinearOverlay(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = w,
                            y1 = 0f,
                            stops = PassBleedMasks.lightB1OverlayStops,
                            colors = intArrayOf(
                                0x00000000,
                                0x00000000,
                                lerp(pastelLightCardTint(baseColor, blendAccent), blendAccent, 0.42f).copy(alpha = 0.18f).toArgb(),
                                blendAccent.copy(alpha = 0.10f).toArgb(),
                            ),
                            rect = fullRect,
                        )
                        applySkiaLinearMask(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = w,
                            y1 = 0f,
                            stops = PassBleedMasks.lightB1MaskStops,
                            maskColors = PassBleedMasks.lightB1MaskColors,
                            rect = fullRect,
                        )
                    } finally {
                        skiaCanvas.restoreToCount(b1Save)
                    }

                    // B2. 清晰主体层：左/上/下 100% 饱和贴紧圆角，右侧平滑溶入纯净白底
                    val b2Save = skiaCanvas.saveLayer(fullRect, null)
                    try {
                        drawSkiaSourceOrRadial(
                            canvas = skiaCanvas,
                            img = srcImg,
                            dstW = w,
                            dstH = h,
                            colorFilter = null,
                            extraScale = 1.04f,
                            radialCenterColor = baseColor.copy(alpha = 0.96f),
                            radialEdgeColor = baseColor.copy(alpha = 0.78f),
                            sampling = SamplingMode.MITCHELL,
                        )
                        applySkiaLinearMask(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = w,
                            y1 = 0f,
                            stops = PassBleedMasks.lightB2MaskStops,
                            maskColors = PassBleedMasks.lightB2MaskColors,
                            rect = fullRect,
                        )
                    } finally {
                        skiaCanvas.restoreToCount(b2Save)
                    }
                } else {
                    val focalPx = when {
                        focalWidth != null -> focalWidth.toPx()
                        focalWidthPxProvider != null -> focalWidthPxProvider().takeIf { it > 0f }
                        else -> null
                    } ?: (w * 0.78f)
                    val sharpW = (focalPx + 24.dp.toPx()).coerceIn(minOf(32f, w), w)
                    val sharpRect = SkiaRect.makeWH(sharpW, h)

                    // B1. 宽幅虚化层把头像主色延伸至平台色区域
                    val b1Save = skiaCanvas.saveLayer(fullRect, null)
                    try {
                        drawSkiaSourceOrRadial(
                            canvas = skiaCanvas,
                            img = glowImg,
                            dstW = w,
                            dstH = h,
                            colorFilter = if (isDark) PassBleedMasks.darkMoodToneFilter else null,
                            extraScale = 1.04f,
                            radialCenterColor = baseColor.copy(alpha = if (isDark) 0.88f else 0.92f),
                            radialEdgeColor = baseColor.copy(alpha = if (isDark) 0.52f else 0.66f),
                            sampling = SamplingMode.LINEAR,
                        )
                        if (isDark) {
                            applySkiaLinearOverlay(
                                canvas = skiaCanvas,
                                x0 = 0f,
                                y0 = 0f,
                                x1 = w,
                                y1 = 0f,
                                stops = PassBleedMasks.stdB1OverlayStops,
                                colors = intArrayOf(
                                    0x00000000,
                                    0x00000000,
                                    lerp(baseColor, blendAccent, 0.40f).copy(alpha = 0.20f).toArgb(),
                                    cardBg.copy(alpha = 0.52f).toArgb(),
                                ),
                                rect = fullRect,
                            )
                        } else {
                            applySkiaLinearOverlay(
                                canvas = skiaCanvas,
                                x0 = 0f,
                                y0 = 0f,
                                x1 = w,
                                y1 = 0f,
                                stops = PassBleedMasks.stdB1LightOverlayStops,
                                colors = intArrayOf(
                                    0x00000000,
                                    0x00000000,
                                    lerp(baseColor, blendAccent, 0.45f).copy(alpha = 0.13f).toArgb(),
                                    blendAccent.copy(alpha = 0.05f).toArgb(),
                                ),
                                rect = fullRect,
                            )
                        }
                        applySkiaLinearMask(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = w,
                            y1 = 0f,
                            stops = PassBleedMasks.stdB1HMaskStops,
                            maskColors = PassBleedMasks.stdB1HMaskColors,
                            rect = fullRect,
                        )
                        applySkiaLinearMask(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = 0f,
                            y1 = h,
                            stops = PassBleedMasks.stdB1VMaskStops,
                            maskColors = PassBleedMasks.stdB1VMaskColors,
                            rect = fullRect,
                        )
                    } finally {
                        skiaCanvas.restoreToCount(b1Save)
                    }

                    // B2. 清晰核心左侧柔化，右侧逐渐溶入虚化层（始终按实时 sharpW × h 等比取样）
                    val b2LayerBounds = SkiaRect.makeLTRB(-2f, -2f, minOf(w, sharpW + 6f), h + 2f)
                    val b2Save = skiaCanvas.saveLayer(b2LayerBounds, null)
                    try {
                        drawSkiaSourceOrRadial(
                            canvas = skiaCanvas,
                            img = srcImg,
                            dstW = sharpW,
                            dstH = h,
                            colorFilter = if (isDark) PassBleedMasks.darkSharpToneFilter else null,
                            extraScale = 1.04f,
                            radialCenterColor = baseColor.copy(alpha = if (isDark) 0.90f else 0.94f),
                            radialEdgeColor = baseColor.copy(alpha = if (isDark) 0.58f else 0.72f),
                            sampling = SamplingMode.MITCHELL,
                        )
                        if (isDark) {
                            applySkiaLinearOverlay(
                                canvas = skiaCanvas,
                                x0 = 0f,
                                y0 = 0f,
                                x1 = 0f,
                                y1 = h,
                                stops = PassBleedMasks.stdB2VignetteStops,
                                colors = PassBleedMasks.stdB2VignetteColors,
                                rect = sharpRect,
                            )
                        }
                        applySkiaLinearMask(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = sharpW,
                            y1 = 0f,
                            stops = PassBleedMasks.stdB2HMaskStops,
                            maskColors = PassBleedMasks.stdB2HMaskColors,
                            rect = sharpRect,
                        )
                        applySkiaLinearMask(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = 0f,
                            y1 = h,
                            stops = PassBleedMasks.stdB2VMaskStops,
                            maskColors = PassBleedMasks.stdB2VMaskColors,
                            rect = sharpRect,
                        )
                    } finally {
                        skiaCanvas.restoreToCount(b2Save)
                    }
                }
            } else {
                val legacySave = skiaCanvas.saveLayer(fullRect, null)
                try {
                    drawSkiaSourceOrRadial(
                        canvas = skiaCanvas,
                        img = srcImg,
                        dstW = w,
                        dstH = h,
                        colorFilter = if (isDark) PassBleedMasks.darkSharpToneFilter else null,
                        extraScale = 1.12f,
                        radialCenterColor = baseColor.copy(alpha = if (isDark) 0.90f else 0.94f),
                        radialEdgeColor = baseColor.copy(alpha = if (isDark) 0.58f else 0.72f),
                        sampling = SamplingMode.MITCHELL,
                    )
                    if (isDark) {
                        applySkiaLinearOverlay(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = 0f,
                            y1 = h,
                            stops = PassBleedMasks.legacyVignetteStops,
                            colors = PassBleedMasks.legacyVignetteColors,
                            rect = fullRect,
                        )
                        applySkiaLinearOverlay(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = w,
                            y1 = 0f,
                            stops = PassBleedMasks.legacyHOverlayStops,
                            colors = intArrayOf(
                                windowBg.copy(alpha = 0.27f).toArgb(),
                                baseColor.copy(alpha = 0.28f).toArgb(),
                                cardBg.copy(alpha = 0.96f).toArgb(),
                            ),
                            rect = fullRect,
                        )
                    } else {
                        applySkiaLinearOverlay(
                            canvas = skiaCanvas,
                            x0 = 0f,
                            y0 = 0f,
                            x1 = w,
                            y1 = 0f,
                            stops = PassBleedMasks.legacyLightHOverlayStops,
                            colors = intArrayOf(
                                baseColor.copy(alpha = 0.05f).toArgb(),
                                baseColor.copy(alpha = 0.14f).toArgb(),
                                0x00000000,
                            ),
                            rect = fullRect,
                        )
                    }
                    applySkiaLinearMask(
                        canvas = skiaCanvas,
                        x0 = 0f,
                        y0 = 0f,
                        x1 = w,
                        y1 = 0f,
                        stops = PassBleedMasks.legacyMaskStops,
                        maskColors = PassBleedMasks.legacyMaskColors,
                        rect = fullRect,
                    )
                } finally {
                    skiaCanvas.restoreToCount(legacySave)
                }
            }
        }

        // 无真实头像位图时叠加清晰首字与双同心光环（零模糊、零 Offscreen）
        if (bmp == null) {
            Layout(
                modifier = parallaxModifier,
                content = {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width * 0.42f, size.height * 0.50f)
                        val outerAlpha = if (!isDark && cleanLightSurface) 0.18f else 0.16f
                        val innerAlpha = if (!isDark && cleanLightSurface) 0.28f else 0.24f
                        val outerFrac = if (splitMode) 0.32f else 0.34f
                        val innerFrac = if (splitMode) 0.22f else 0.23f
                        drawCircle(
                            color = Color.White.copy(alpha = outerAlpha),
                            radius = size.minDimension * outerFrac,
                            center = center,
                            style = Stroke(width = 1.4.dp.toPx()),
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = innerAlpha),
                            radius = size.minDimension * innerFrac,
                            center = center,
                            style = Stroke(width = 1.2.dp.toPx()),
                        )
                    }
                    Text(
                        text = visual.glyph,
                        color = Color.White.copy(alpha = if (!isDark && cleanLightSurface) 0.94f else 0.92f),
                        fontSize = if (splitMode) 32.sp else 30.sp,
                        fontWeight = FontWeight.Bold,
                    )
                },
            ) { measurables, constraints ->
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                val ringPlaceable = measurables[0].measure(Constraints.fixed(w, h))
                val glyphPlaceable = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
                val cx = (w * 0.42f).roundToInt()
                val cy = (h * 0.50f).roundToInt()
                layout(w, h) {
                    ringPlaceable.placeRelative(0, 0)
                    glyphPlaceable.placeRelative(
                        x = (cx - glyphPlaceable.width / 2).coerceIn(0, (w - glyphPlaceable.width).coerceAtLeast(0)),
                        y = (cy - glyphPlaceable.height / 2).coerceIn(0, (h - glyphPlaceable.height).coerceAtLeast(0)),
                    )
                }
            }
        }
    }
}

/**
 * 8 大直播平台的极简几何图腾符号（Skia Canvas 原生矢量绘制，无需外部图片资源）。
 */
@Composable
internal fun PlatformBrandMotif(
    platform: PlatformId,
    color: Color,
    secondaryColor: Color? = null,
    size: Dp = 20.dp,
    alpha: Float = 0.22f,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokePx = (w * 0.068f).coerceAtLeast(1.3f)
        val c1 = color.copy(alpha = alpha)
        val c2 = (secondaryColor ?: color).copy(alpha = alpha)

        when (platform) {
            PlatformId.BILIBILI -> {
                // 小电视双天线 + 圆角屏幕 + 眨眼
                drawLine(c1, Offset(w * 0.32f, h * 0.16f), Offset(w * 0.48f, h * 0.31f), strokePx, StrokeCap.Round)
                drawLine(c1, Offset(w * 0.68f, h * 0.16f), Offset(w * 0.52f, h * 0.31f), strokePx, StrokeCap.Round)
                drawRoundRect(
                    color = c1,
                    topLeft = Offset(w * 0.15f, h * 0.31f),
                    size = Size(w * 0.70f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                    style = Stroke(width = strokePx),
                )
                drawLine(c1, Offset(w * 0.36f, h * 0.55f), Offset(w * 0.44f, h * 0.55f), strokePx, StrokeCap.Round)
                drawLine(c1, Offset(w * 0.56f, h * 0.55f), Offset(w * 0.64f, h * 0.55f), strokePx, StrokeCap.Round)
            }
            PlatformId.DOUYIN -> {
                // 蓝青+霓红双色音符
                drawArc(
                    color = c2,
                    startAngle = 90f,
                    sweepAngle = 225f,
                    useCenter = false,
                    topLeft = Offset(w * 0.24f, h * 0.48f),
                    size = Size(w * 0.32f, h * 0.32f),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                drawLine(c2, Offset(w * 0.56f, h * 0.18f), Offset(w * 0.56f, h * 0.64f), strokePx, StrokeCap.Round)
                drawArc(
                    color = c1,
                    startAngle = 90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.56f, h * 0.08f),
                    size = Size(w * 0.38f, h * 0.32f),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
            PlatformId.HUYA -> {
                // 双斜锐切速度徽记
                val p1 = Path().apply {
                    moveTo(w * 0.20f, h * 0.82f)
                    lineTo(w * 0.48f, h * 0.18f)
                    lineTo(w * 0.64f, h * 0.18f)
                    lineTo(w * 0.36f, h * 0.82f)
                    close()
                }
                drawPath(p1, c1, style = Stroke(width = strokePx * 0.85f, join = StrokeJoin.Round))
                val p2 = Path().apply {
                    moveTo(w * 0.52f, h * 0.82f)
                    lineTo(w * 0.76f, h * 0.18f)
                    lineTo(w * 0.88f, h * 0.18f)
                    lineTo(w * 0.64f, h * 0.82f)
                    close()
                }
                drawPath(p2, color.copy(alpha = alpha * 0.55f))
            }
            PlatformId.DOUYU -> {
                // 双道正弦浪纹
                for (rowIdx in 0..1) {
                    val yBase = if (rowIdx == 0) h * 0.38f else h * 0.64f
                    val path = Path().apply {
                        moveTo(w * 0.12f, yBase)
                        cubicTo(w * 0.28f, yBase - h * 0.18f, w * 0.42f, yBase - h * 0.18f, w * 0.52f, yBase)
                        cubicTo(w * 0.64f, yBase + h * 0.18f, w * 0.78f, yBase + h * 0.18f, w * 0.88f, yBase)
                    }
                    drawPath(path, c1, style = Stroke(width = strokePx, cap = StrokeCap.Round))
                }
            }
            PlatformId.KUAISHOU -> {
                // 双联摄影机圆环
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.37f, h * 0.50f), style = Stroke(width = strokePx))
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.65f, h * 0.50f), style = Stroke(width = strokePx))
            }
            PlatformId.XIAOHONGSHU -> {
                // 圆角方形 + 十字星标
                drawRoundRect(
                    color = c1,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = Stroke(width = strokePx),
                )
                drawLine(c1, Offset(w * 0.33f, h * 0.50f), Offset(w * 0.67f, h * 0.50f), strokePx, StrokeCap.Round)
                drawLine(c1, Offset(w * 0.50f, h * 0.33f), Offset(w * 0.50f, h * 0.67f), strokePx, StrokeCap.Round)
            }
            PlatformId.CHANNELS -> {
                // 双重相交圆环（视频号意象）
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.40f, h * 0.44f), style = Stroke(width = strokePx))
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.60f, h * 0.56f), style = Stroke(width = strokePx))
            }
            PlatformId.MISSEVAN -> {
                // 电台三层广播声波弧
                val cx = w * 0.28f
                val cy = h * 0.72f
                drawCircle(c1, radius = w * 0.085f, center = Offset(cx, cy), style = Stroke(width = strokePx))
                for (rFrac in listOf(0.24f, 0.41f, 0.58f)) {
                    val r = w * rFrac
                    val steps = 8
                    val path = Path()
                    for (s in 0..steps) {
                        val rad = (-90.0 + (90.0 * s / steps)) * PI / 180.0
                        val px = cx + (r * cos(rad)).toFloat()
                        val py = cy + (r * sin(rad)).toFloat()
                        if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, c1, style = Stroke(width = strokePx * 0.9f, cap = StrokeCap.Round))
                }
            }
        }
    }
}
