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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import com.liverec.desktop.data.formatReplayDurationLabel
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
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

private val PassCardShape = RoundedCornerShape(18.dp)
private val SpotlightCardShape = RoundedCornerShape(18.dp)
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
        // 浅色下严格在正文起点（avatarWidth + 8.dp）前收束溶出，避免头像灰影渗入文字底区
        (avatarWidthDp + 8.dp).coerceAtMost(maxWidthDp * 0.56f)
    }
    avatarWidthDp.roundToPx() to avatarBleedWidthDp.roundToPx()
}

/**
 * 方案 B ③「真实头像融合通票双列卡」：
 * - 左半边无缝融合真实缓存头像（无缓存时优雅降级为同色系首字光环）
 * - 自动提取头像主体色调，向右侧平台品牌色自然交融过渡
 * - 鼠标滑动时驱动 `PointerEventType.Move` 实时 GPU 追光、流光描边、微 3D 倾角与视差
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
) {
    val streamer = row.streamer
    val isDark = AppleColors.isDark
    val platformAccent = PlatformBrand.accentBarOf(streamer.platform, isDark)
    val platformSecondary = PlatformBrand.secondaryAccentOf(streamer.platform, isDark)
    val platformWord = PlatformBrand.brandWordOf(streamer.platform)
    val status = row.presentedStatus()
    val telemetry = monitorTelemetry(session)
    val isRecording = session?.phase == Phase.RECORDING
    // 录制中右上角打点胶囊（MonitorScreen.LiveCardMarkPill）宽度随标签数变化：
    // 「打点」约 55dp、「打点 · N」约 70dp、「打点 · NN」约 76dp（按等线粗体字宽估算），房间号据此让位
    val markCount = session?.markers?.size ?: 0
    val roomIdEndPadding = when {
        !isRecording -> 0.dp
        markCount >= 10 -> 90.dp
        markCount > 0 -> 78.dp
        else -> 62.dp
    }
    val replayHotkey = hotkeyLabel?.takeIf { isHotkeyTarget && it.isNotBlank() }
    val saveReplay = onSaveReplay ?: { onAction(MonitorRoomAction.SaveReplay) }
    val forwardCaptureReplay = onForwardCaptureReplay ?: { onAction(MonitorRoomAction.ForwardCaptureReplay) }
    val startReplay = onStartReplay ?: { onAction(MonitorRoomAction.StartReplay) }
    val stopReplay = onStopReplay ?: { onAction(MonitorRoomAction.StopReplay) }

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
        val cardContent: @Composable () -> Unit = {
            val cardModifier = Modifier
                .fillMaxWidth()
                .height(PassCardHeight)
                .then(if (isDragOverlay) Modifier else Modifier.testTag("monitor-row:${streamer.id}"))
                .pointerInput(motionEnabled) {
                    if (!motionEnabled) {
                        pointerHovered = false
                        hoverState.hoverAlpha.snapTo(0f)
                        return@pointerInput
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
                                                alphaJob?.cancel()
                                                alphaJob = launch {
                                                    hoverState.hoverAlpha.animateTo(1f, PassCardHoverSpring)
                                                }
                                            }
                                        }
                                    }
                                    PointerEventType.Exit -> {
                                        if (isHovered) {
                                            isHovered = false
                                            pointerHovered = false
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
                .graphicsLayer {
                    val g = if (motionEnabled) hoverState.hoverAlpha.value else 0f
                    if (g > 0.002f) {
                        rotationX = -hoverState.normY() * 2.8f * g
                        rotationY = hoverState.normX() * 3.2f * g
                        translationY = -g * 2.5.dp.toPx()
                        cameraDistance = 14f * density
                    }
                }
                .let { mod ->
                    if (!isDark) {
                        mod.shadow(
                            elevation = 3.dp,
                            shape = PassCardShape,
                            ambientColor = Color(0xFF141826).copy(alpha = 0.075f),
                            spotColor = Color(0xFF141826).copy(alpha = 0.11f),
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
                        if (selected || row.activeRecording) 1.25.dp else 1.0.dp
                    },
                    color = if (isDark) {
                        when {
                            selected -> platformAccent.copy(alpha = 0.62f)
                            row.activeRecording -> StatusColors.Recording.copy(alpha = 0.45f)
                            else -> hairlineBorder
                        }
                    } else {
                        when {
                            selected -> platformAccent.copy(alpha = 0.68f)
                            row.activeRecording -> StatusColors.Recording.copy(alpha = 0.54f)
                            else -> Color(0xFFD5DBE6)
                        }
                    },
                    shape = PassCardShape,
                )

            Layout(
                modifier = cardModifier,
                content = {
                    // 1. 裁切艺术背景层（点击挂载在背景层而非最外层，避免 clickable(mergeDescendants=true) 吞掉 monitor-pulse testTag）
                    Layout(
                        modifier = Modifier
                            .clip(PassCardShape)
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
                                    val staticBrushes = if (isDark) {
                                        val selBoost = if (selected) 0.05f else 0f
                                        listOf(
                                            Brush.linearGradient(
                                                0.00f to avatarColor.copy(alpha = 0.30f + selBoost),
                                                0.36f to avatarColor.copy(alpha = 0.26f + selBoost * 0.8f),
                                                0.56f to lerp(avatarColor, endColor, 0.45f).copy(alpha = 0.20f + selBoost * 0.5f),
                                                0.78f to endColor.copy(alpha = 0.18f + selBoost * 0.6f),
                                                1.00f to platformAccent.copy(alpha = 0.22f + selBoost),
                                                start = Offset(0f, 0f),
                                                end = Offset(size.width, size.height * 0.32f),
                                            ),
                                            Brush.radialGradient(
                                                0.00f to avatarColor.copy(alpha = 0.18f),
                                                0.52f to lerp(avatarColor, endColor, 0.50f).copy(alpha = 0.08f),
                                                1.00f to Color.Transparent,
                                                center = Offset(avatarWidthPxInt * 0.92f, size.height * 0.50f),
                                                radius = (size.width * 0.46f).coerceAtLeast(1f),
                                            ),
                                        )
                                    } else {
                                        val selBoost = if (selected) 0.024f else 0f
                                        listOf(
                                            Brush.horizontalGradient(
                                                0.00f to Color.Transparent,
                                                0.72f to Color.Transparent,
                                                0.90f to platformAccent.copy(alpha = 0.022f + selBoost * 0.4f),
                                                1.00f to platformAccent.copy(alpha = 0.048f + selBoost * 0.7f),
                                                startX = 0f,
                                                endX = size.width,
                                            ),
                                            Brush.radialGradient(
                                                0.00f to platformAccent.copy(alpha = 0.055f + selBoost * 0.6f),
                                                0.55f to platformAccent.copy(alpha = 0.018f + selBoost * 0.25f),
                                                1.00f to Color.Transparent,
                                                center = Offset(size.width, size.height * 0.92f),
                                                radius = (size.width * 0.30f).coerceAtLeast(1f),
                                            ),
                                        )
                                    }
                                    val hoverRadius = (if (isDark) 240.dp else 210.dp).toPx()
                                    val hoverTint = if (isDark) endColor else platformAccent
                                    val hoverPeakAlpha = if (isDark) 0.22f else 0.065f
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

                            // 1C + 1D + 1E. 光标聚光扫光 + 右下平台品牌水印锁 + 顶部高光与追光流光边框
                            Box(
                                modifier = Modifier.drawWithCache {
                                    val cornerPx = 18.dp.toPx()
                                    val cornerRadius = CornerRadius(cornerPx, cornerPx)
                                    val darkTopBrush = if (isDark) {
                                        Brush.verticalGradient(
                                            0.0f to Color.White.copy(alpha = 0.14f),
                                            0.38f to Color.Transparent,
                                        )
                                    } else {
                                        null
                                    }
                                    val stroke1 = Stroke(width = 1.dp.toPx())
                                    val strokeGlow = Stroke(width = (if (isDark) 1.6.dp else 1.4.dp).toPx())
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
                                        // 1D. 品牌水印锁
                                        drawContent()
                                        // 1E. 顶部受光高光内描边（仅深色保留，浅色去除防冲淡上边框）+ 光标追光流光边框
                                        if (darkTopBrush != null) {
                                            drawRoundRect(
                                                brush = darkTopBrush,
                                                cornerRadius = cornerRadius,
                                                style = stroke1,
                                            )
                                        }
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
                                                    cornerRadius = cornerRadius,
                                                    style = strokeGlow,
                                                )
                                            } else {
                                                if (!selected && !row.activeRecording) {
                                                    drawRoundRect(
                                                        color = platformAccent.copy(alpha = 0.24f * g),
                                                        cornerRadius = cornerRadius,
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
                                                    cornerRadius = cornerRadius,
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
                                        platformAccent.copy(alpha = 0.17f)
                                    } else {
                                        val baseWord = if (streamer.platform == PlatformId.DOUYIN) {
                                            lerp(Color(0xFF181C29), platformAccent, 0.32f)
                                        } else {
                                            lerp(platformAccent, lightBadgeInk, 0.32f)
                                        }
                                        baseWord.copy(alpha = 0.16f)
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
                                            size = 26.dp,
                                            alpha = 0.22f,
                                        )
                                        Text(
                                            text = platformWord,
                                            fontSize = 22.sp,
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
                // 顶行：平台色条 + 平台角标 + 房间号（非录制态占满右半边；录制中右端为「打点」留白；点击穿透到底层卡面 onDetails）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.width(3.dp).height(13.dp).clip(CircleShape).background(platformAccent))
                    PlatformBadge(streamer.platform)
                    Text(
                        text = streamer.roomId,
                        style = TabularNumberStyle,
                        fontSize = 11.sp,
                        color = if (isDark) AppleColors.LabelTertiary else Color(0xFF565C6E),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = roomIdEndPadding),
                    )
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
                                color = if (isDark) AppleColors.LabelSecondary else Color(0xFF4F5566),
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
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
                            MonitorMetric("已缓冲 ${replayBufferedDurationLabel(replaySession)}")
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
                                                fontSize = 11.sp,
                                                lineHeight = 14.sp,
                                                style = TabularNumberStyle,
                                                color = if (isDark) AppleColors.LabelTertiary else Color(0xFF6B7182),
                                            )
                                        }
                                        MonitorMetric(value)
                                    }
                                }
                            }

                            val hideWatchOnlyNote = row.uiStatus == MonitorUiStatus.WatchOnly &&
                                row.roomStatus.lastError.isNullOrBlank() &&
                                !row.roomStatus.rateLimited
                            val diagnosis = listOfNotNull(
                                telemetry.connectionMessage,
                                status.detail?.takeUnless { it == status.label || hideWatchOnlyNote },
                            ).joinToString(" · ").replace('\n', '·')
                            if (diagnosis.isNotEmpty()) {
                                Text(
                                    text = diagnosis,
                                    fontSize = 11.sp,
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

                // 底部动作条：保留通卡的留白，回放中替换为缓冲操作。
                if (replaySession != null) {
                    ReplayPassActions(replaySession, streamer.liveMode, replayHotkey, saveReplay, stopReplay, platformAccent)
                } else {
                    val (actionLabel, action) = when {
                        row.activeRecording -> "停止录制" to MonitorRoomAction.Stop
                        row.uiStatus == MonitorUiStatus.ReplayBuffering -> "停止缓冲" to MonitorRoomAction.StopReplay
                        row.uiStatus == MonitorUiStatus.Backoff || row.uiStatus == MonitorUiStatus.Dead -> "重新检测" to MonitorRoomAction.Check
                        row.uiStatus == MonitorUiStatus.WatchOnly -> "立即录制" to MonitorRoomAction.Start
                        streamer.liveMode == LiveTriggerMode.WATCH_ONLY -> "自动录制" to MonitorRoomAction.Resume
                        else -> "仅检测" to MonitorRoomAction.Pause
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    ) {
                        if (isDark) {
                            MonitorButton(
                                label = "在浏览器中打开",
                                onClick = { onAction(MonitorRoomAction.Open) },
                                ghost = true,
                            )
                            MonitorButton(
                                label = actionLabel,
                                onClick = { if (action == MonitorRoomAction.StopReplay) stopReplay() else onAction(action) },
                                danger = action == MonitorRoomAction.Stop,
                                tonal = true,
                            )
                        } else {
                            LightPassCardButton(
                                label = "在浏览器中打开",
                                onClick = { onAction(MonitorRoomAction.Open) },
                                accentTint = platformAccent,
                                ghost = true,
                            )
                            LightPassCardButton(
                                label = actionLabel,
                                onClick = { if (action == MonitorRoomAction.StopReplay) stopReplay() else onAction(action) },
                                accentTint = platformAccent,
                                danger = action == MonitorRoomAction.Stop,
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
        }
        if (isDragOverlay) {
            cardContent()
        } else {
            ContextMenuArea(items = {
                monitorActions(row, replaySession, isReplayPinned).map { action ->
                    ContextMenuItem(monitorActionLabel(action, replaySession, isReplayPinned)) {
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
            if (showDragHint) {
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
}

internal val ReplaySession.canSaveFromUi: Boolean
    get() = phase == ReplayPhase.BUFFERING && !isSaving

internal fun replayStopTooltip(replaySession: ReplaySession, liveMode: LiveTriggerMode): String =
    if (replaySession.automatic && liveMode == LiveTriggerMode.INSTANT_REPLAY) "停止缓冲，并将开播策略改为仅检测提醒"
    else "停止本次缓冲，不改变开播策略"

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
    StatusBadgePill(
        text = when (replaySession.phase) {
            ReplayPhase.PREPARING -> "准备回放"
            ReplayPhase.BUFFERING -> "回放缓冲中"
            ReplayPhase.STOPPING -> "回放收尾中"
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
    label: String = "保存回放",
) {
    val duration = formatReplayDurationLabel(replaySession.targetWindowSeconds)
    val tooltip = "最多保存最近 $duration 的回放，不中断缓冲" +
        (hotkeyLabel?.let { "\n全局热键：$it" } ?: "")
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
                text = if (replaySession.isSaving) "保存中…" else label,
                style = TabularNumberStyle,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (replaySession.manualCapturing) {
            val targetSeconds = replaySession.manualCaptureTargetSeconds
            val captureLabel = if (targetSeconds > 0) {
                "前瞻续录 +${replaySession.manualCaptureElapsedSeconds}/${targetSeconds}s"
            } else {
                "前瞻续录 +${replaySession.manualCaptureElapsedSeconds}s"
            }
            StatusBadgePill(
                text = captureLabel,
                color = StatusColors.Live,
                isPulsing = allowMotion,
                modifier = if (showTestTags) Modifier.testTag("replay-manual-capturing-badge") else Modifier,
            )
        } else {
            ReplayStatusBadge(replaySession, allowMotion)
            if (hotkeyLabel != null) {
                AppTooltip("全局热键：$hotkeyLabel", modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = hotkeyLabel,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelSecondary,
                        fontSize = 11.sp,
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

@Composable
private fun ReplayPassTelemetry(replaySession: ReplaySession, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "已缓冲 ${replayBufferedDurationLabel(replaySession)}",
            style = TabularNumberStyle,
            color = AppleColors.LabelPrimary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${Format.formatBytes(replaySession.bufferBytes)} · ${Format.formatBitrate(replaySession.kbps * 1_000L)}",
            style = TabularNumberStyle,
            color = AppleColors.LabelSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
            background = Color(0xFFF2F4F8),
            border = Color(0xFFD5DBE6),
            iconBg = Color(0xFFE3E7F0),
            iconTint = Color(0xFF5D6475),
            labelColor = Color(0xFF2B303E),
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
                    fontSize = 11.sp,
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
            tonal && danger -> if (hovered) Color(0xFFFFE2DF) else Color(0xFFFFF0EF)
            tonal -> if (hovered) lerp(Color(0xFFE7EBF3), accentTint, 0.08f) else Color(0xFFF1F3F8)
            danger -> if (hovered) Color(0xFFFFF0EF) else AppleColors.CardBackground
            else -> if (hovered) Color(0xFFF3F5FA) else AppleColors.CardBackground
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "light_pass_btn_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> focusColor
            ghost -> Color.Transparent
            tonal && danger -> if (hovered) AppleColors.SystemRed.copy(alpha = 0.54f) else Color(0xFFF3B8B3)
            tonal -> if (hovered) lerp(Color(0xFFBAC3D4), accentTint, 0.32f) else Color(0xFFD2D8E4)
            danger -> if (hovered) AppleColors.SystemRed.copy(alpha = 0.58f) else AppleColors.SystemRed.copy(alpha = 0.36f)
            else -> if (hovered) Color(0xFFBAC3D4) else Color(0xFFD2D8E4)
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
    val isDark = AppleColors.isDark
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
    ) {
        if (onStopReplay != null && replaySession.phase != ReplayPhase.STOPPING) {
            AppTooltip(replayStopTooltip(replaySession, liveMode)) {
                if (isDark) {
                    MonitorButton("停止缓冲", onStopReplay)
                } else {
                    LightPassCardButton("停止缓冲", onStopReplay, accentTint = platformAccent)
                }
            }
        }
        ReplaySaveButton(replaySession, hotkeyLabel, onSaveReplay)
    }
}

private data class BleedCacheKey(
    val avatarKey: String,
    val bmpIdentity: Int,
    val bmpWidth: Int,
    val bmpHeight: Int,
    val isDark: Boolean,
    val cleanLightSurface: Boolean,
    val splitMode: Boolean,
    val sharpFracBucket: Int,
    val widthBucket: Int,
    val heightBucket: Int,
    val dominantArgb: Int,
    val accentArgb: Int,
    val cardBgArgb: Int,
    val windowBgArgb: Int,
)

/**
 * 头像柔焦铺底后台预烘焙缓存（有界 LRU，单张低分辨率合成图 ~140–180KB，最大 16MB / 64 张）：
 * 将原本每张卡常驻的实时 GPU `Modifier.blur(12/16.dp)` 与双 `CompositingStrategy.Offscreen` + `DstIn` 蒙版
 * 一次性在后台 Skia 离屏光栅化为带羽化 Alpha 通道的静态 [ImageBitmap]，绘制期仅需单次 `drawImage`。
 */
private object PassAvatarBleedCache {
    private const val MAX_ENTRIES = 64
    private const val MAX_BYTES = 24L * 1024 * 1024
    internal const val MAX_BAKE_LONG_EDGE = 360

    private data class Entry(
        val baked: ImageBitmap,
        val sourceRef: WeakReference<ImageBitmap>?,
        val bytes: Long,
    )

    private val lock = Any()
    private val cache = LinkedHashMap<BleedCacheKey, Entry>(64, 0.75f, true)
    private val inFlight = HashMap<BleedCacheKey, Deferred<ImageBitmap?>>()
    private val bakeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var totalBytes = 0L

    fun peek(key: BleedCacheKey, expectedSource: ImageBitmap?): ImageBitmap? {
        synchronized(lock) {
            val entry = cache[key] ?: return null
            if (expectedSource != null && entry.sourceRef?.get() !== expectedSource) {
                totalBytes -= entry.bytes
                cache.remove(key)
                return null
            }
            return entry.baked
        }
    }

    suspend fun getOrBake(
        key: BleedCacheKey,
        source: ImageBitmap?,
        dominantColor: Color,
        blendAccent: Color,
        cardBg: Color,
        windowBg: Color,
    ): ImageBitmap? {
        peek(key, source)?.let { return it }
        var created: Deferred<ImageBitmap?>? = null
        val job = synchronized(lock) {
            cache[key]?.let { entry ->
                if (source == null || entry.sourceRef?.get() === source) {
                    return entry.baked
                }
            }
            inFlight[key] ?: bakeScope.async(start = CoroutineStart.LAZY) {
                try {
                    val baked = bakeBleedBitmap(key, source, dominantColor, blendAccent, cardBg, windowBg)
                    if (baked != null) {
                        store(key, baked, source)
                    }
                    baked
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

    private fun store(key: BleedCacheKey, baked: ImageBitmap, source: ImageBitmap?) {
        val cost = baked.width.toLong() * baked.height * 4L
        if (cost > MAX_BYTES) return
        synchronized(lock) {
            cache.remove(key)?.let { totalBytes -= it.bytes }
            cache[key] = Entry(baked, source?.let(::WeakReference), cost)
            totalBytes += cost
            while (totalBytes > MAX_BYTES || cache.size > MAX_ENTRIES) {
                val iter = cache.entries.iterator()
                if (!iter.hasNext()) break
                val evicted = iter.next()
                totalBytes -= evicted.value.bytes
                iter.remove()
            }
        }
    }

    private fun bakeBleedBitmap(
        key: BleedCacheKey,
        source: ImageBitmap?,
        dominantColor: Color,
        blendAccent: Color,
        cardBg: Color,
        windowBg: Color,
    ): ImageBitmap? = runCatching {
        val dstW = key.widthBucket.coerceIn(32, MAX_BAKE_LONG_EDGE)
        val dstH = key.heightBucket.coerceIn(32, MAX_BAKE_LONG_EDGE)
        val blurScale = (dstH / 174f).coerceIn(0.75f, 2.0f)
        val srcImage = source?.let { SkiaImage.makeFromBitmap(it.asSkiaBitmap()) }
        try {
            SkiaSurface.makeRasterN32Premul(dstW, dstH).use { outSurface ->
                outSurface.canvas.clear(0x00000000)
                if (key.splitMode) {
                    if (!key.isDark && key.cleanLightSurface) {
                        bakeCleanLightSplit(outSurface, srcImage, dstW, dstH, blurScale, dominantColor, cardBg)
                    } else {
                        bakeStandardSplit(
                            outSurface = outSurface,
                            srcImage = srcImage,
                            dstW = dstW,
                            dstH = dstH,
                            blurScale = blurScale,
                            sharpFrac = (key.sharpFracBucket / 20f).coerceIn(0.45f, 1.0f),
                            isDark = key.isDark,
                            dominantColor = dominantColor,
                            blendAccent = blendAccent,
                            cardBg = cardBg,
                        )
                    }
                } else {
                    bakeLegacyBleed(
                        outSurface = outSurface,
                        srcImage = srcImage,
                        dstW = dstW,
                        dstH = dstH,
                        isDark = key.isDark,
                        dominantColor = dominantColor,
                        cardBg = cardBg,
                        windowBg = windowBg,
                    )
                }
                outSurface.makeImageSnapshot().use { it.toComposeImageBitmap() }
            }
        } finally {
            srcImage?.close()
        }
    }.getOrNull()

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

    private fun drawScaledSourceOrRadial(
        surface: SkiaSurface,
        srcImage: SkiaImage?,
        dstW: Int,
        dstH: Int,
        brightnessScale: Float,
        extraScale: Float,
        radialCenterColor: Color,
        radialEdgeColor: Color,
    ) {
        val canvas = surface.canvas
        val dstRect = SkiaRect.makeWH(dstW.toFloat(), dstH.toFloat())
        if (srcImage != null) {
            val srcRect = computeCropSrcRect(
                srcImage.width.toFloat(),
                srcImage.height.toFloat(),
                dstW.toFloat(),
                dstH.toFloat(),
                extraScale = extraScale,
            )
            SkiaPaint().use { paint ->
                paint.isAntiAlias = true
                val colorFilter = if (brightnessScale < 0.999f || brightnessScale > 1.001f) {
                    SkiaColorFilter.makeMatrix(
                        SkiaColorMatrix(
                            brightnessScale, 0f, 0f, 0f, 0f,
                            0f, brightnessScale, 0f, 0f, 0f,
                            0f, 0f, brightnessScale, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    )
                } else {
                    null
                }
                try {
                    paint.colorFilter = colorFilter
                    canvas.drawImageRect(srcImage, srcRect, dstRect, SamplingMode.MITCHELL, paint, true)
                } finally {
                    colorFilter?.close()
                }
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

    private fun drawBlurredInto(
        target: SkiaSurface,
        srcImage: SkiaImage?,
        dstW: Int,
        dstH: Int,
        blurRadiusPx: Float,
        brightnessScale: Float,
        radialCenterColor: Color,
        radialEdgeColor: Color,
    ) {
        // 先降采样至 1/3 尺寸执行高斯模糊，再双线性平滑放大回目标尺寸，耗时 <0.3ms 且边缘零暗晕。
        val smallW = (dstW / 3).coerceIn(32, 96)
        val smallH = (dstH / 3).coerceIn(24, 72)
        val sigma = (blurRadiusPx / 3f).coerceAtLeast(1.5f)
        SkiaSurface.makeRasterN32Premul(smallW, smallH).use { tmpSrc ->
            drawScaledSourceOrRadial(
                surface = tmpSrc,
                srcImage = srcImage,
                dstW = smallW,
                dstH = smallH,
                brightnessScale = brightnessScale,
                extraScale = 1.04f,
                radialCenterColor = radialCenterColor,
                radialEdgeColor = radialEdgeColor,
            )
            tmpSrc.makeImageSnapshot().use { smallSnap ->
                SkiaSurface.makeRasterN32Premul(smallW, smallH).use { blurredSmall ->
                    SkiaPaint().use { paint ->
                        SkiaImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP).use { blurFilter ->
                            paint.imageFilter = blurFilter
                            blurredSmall.canvas.drawImage(smallSnap, 0f, 0f, paint)
                        }
                    }
                    blurredSmall.makeImageSnapshot().use { blurredSnap ->
                        target.canvas.drawImageRect(
                            blurredSnap,
                            SkiaRect.makeWH(smallW.toFloat(), smallH.toFloat()),
                            SkiaRect.makeWH(dstW.toFloat(), dstH.toFloat()),
                            SamplingMode.LINEAR,
                            null,
                            true,
                        )
                    }
                }
            }
        }
    }

    private fun applyLinearMask(
        surface: SkiaSurface,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        stops: FloatArray,
        alphas: FloatArray,
        w: Int,
        h: Int,
    ) {
        val colors = IntArray(alphas.size) { i ->
            val a = (alphas[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            a shl 24
        }
        SkiaPaint().use { paint ->
            paint.blendMode = SkiaBlendMode.DST_IN
            SkiaShader.makeLinearGradient(x0, y0, x1, y1, colors, stops).use { shader ->
                paint.shader = shader
                surface.canvas.drawRect(SkiaRect.makeWH(w.toFloat(), h.toFloat()), paint)
            }
        }
    }

    private fun applyLinearOverlay(
        surface: SkiaSurface,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        stops: FloatArray,
        colors: IntArray,
        w: Int,
        h: Int,
    ) {
        SkiaPaint().use { paint ->
            SkiaShader.makeLinearGradient(x0, y0, x1, y1, colors, stops).use { shader ->
                paint.shader = shader
                surface.canvas.drawRect(SkiaRect.makeWH(w.toFloat(), h.toFloat()), paint)
            }
        }
    }

    private fun bakeCleanLightSplit(
        outSurface: SkiaSurface,
        srcImage: SkiaImage?,
        dstW: Int,
        dstH: Int,
        blurScale: Float,
        baseColor: Color,
        cardBg: Color,
    ) {
        // B1. 右侧柔焦过渡层，末端纯白收尾不混色雾
        SkiaSurface.makeRasterN32Premul(dstW, dstH).use { b1 ->
            drawBlurredInto(
                target = b1,
                srcImage = srcImage,
                dstW = dstW,
                dstH = dstH,
                blurRadiusPx = 12f * blurScale,
                brightnessScale = 1.0f,
                radialCenterColor = baseColor.copy(alpha = 0.94f),
                radialEdgeColor = baseColor.copy(alpha = 0.72f),
            )
            applyLinearOverlay(
                surface = b1,
                x0 = 0f,
                y0 = 0f,
                x1 = dstW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.58f, 0.82f, 1.00f),
                colors = intArrayOf(
                    0x00000000,
                    0x00000000,
                    cardBg.copy(alpha = 0.45f).toArgb(),
                    cardBg.copy(alpha = 0.92f).toArgb(),
                ),
                w = dstW,
                h = dstH,
            )
            applyLinearMask(
                surface = b1,
                x0 = 0f,
                y0 = 0f,
                x1 = dstW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.64f, 0.74f, 0.83f, 0.91f, 0.97f, 1.00f),
                alphas = floatArrayOf(1.00f, 1.00f, 0.68f, 0.32f, 0.09f, 0.015f, 0.00f),
                w = dstW,
                h = dstH,
            )
            b1.makeImageSnapshot().use { outSurface.canvas.drawImage(it, 0f, 0f) }
        }

        // B2. 清晰主体层：左/上/下 100% 饱和贴紧圆角，右侧平滑溶入纯净白底
        SkiaSurface.makeRasterN32Premul(dstW, dstH).use { b2 ->
            drawScaledSourceOrRadial(
                surface = b2,
                srcImage = srcImage,
                dstW = dstW,
                dstH = dstH,
                brightnessScale = 1.0f,
                extraScale = 1.04f,
                radialCenterColor = baseColor.copy(alpha = 0.96f),
                radialEdgeColor = baseColor.copy(alpha = 0.78f),
            )
            applyLinearMask(
                surface = b2,
                x0 = 0f,
                y0 = 0f,
                x1 = dstW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.60f, 0.70f, 0.79f, 0.87f, 0.94f, 0.98f, 1.00f),
                alphas = floatArrayOf(1.00f, 1.00f, 0.82f, 0.50f, 0.18f, 0.03f, 0.00f, 0.00f),
                w = dstW,
                h = dstH,
            )
            b2.makeImageSnapshot().use { outSurface.canvas.drawImage(it, 0f, 0f) }
        }
    }

    private fun bakeStandardSplit(
        outSurface: SkiaSurface,
        srcImage: SkiaImage?,
        dstW: Int,
        dstH: Int,
        blurScale: Float,
        sharpFrac: Float,
        isDark: Boolean,
        dominantColor: Color,
        blendAccent: Color,
        cardBg: Color,
    ) {
        val sharpW = (dstW * sharpFrac).roundToInt().coerceIn(32, dstW)
        val blurredTone = if (isDark) 0.62f else 1.0f
        val sharpTone = if (isDark) 0.78f else 1.0f

        // B1. 宽幅虚化层把头像主色延伸至平台色区域
        SkiaSurface.makeRasterN32Premul(dstW, dstH).use { b1 ->
            drawBlurredInto(
                target = b1,
                srcImage = srcImage,
                dstW = dstW,
                dstH = dstH,
                blurRadiusPx = 16f * blurScale,
                brightnessScale = blurredTone,
                radialCenterColor = dominantColor.copy(alpha = if (isDark) 0.88f else 0.92f),
                radialEdgeColor = dominantColor.copy(alpha = if (isDark) 0.52f else 0.66f),
            )
            if (isDark) {
                applyLinearOverlay(
                    surface = b1,
                    x0 = 0f,
                    y0 = 0f,
                    x1 = dstW.toFloat(),
                    y1 = 0f,
                    stops = floatArrayOf(0.00f, 0.48f, 0.78f, 1.00f),
                    colors = intArrayOf(
                        0x00000000,
                        0x00000000,
                        lerp(dominantColor, blendAccent, 0.40f).copy(alpha = 0.20f).toArgb(),
                        cardBg.copy(alpha = 0.52f).toArgb(),
                    ),
                    w = dstW,
                    h = dstH,
                )
            } else {
                applyLinearOverlay(
                    surface = b1,
                    x0 = 0f,
                    y0 = 0f,
                    x1 = dstW.toFloat(),
                    y1 = 0f,
                    stops = floatArrayOf(0.00f, 0.48f, 0.76f, 1.00f),
                    colors = intArrayOf(
                        0x00000000,
                        0x00000000,
                        lerp(dominantColor, blendAccent, 0.45f).copy(alpha = 0.13f).toArgb(),
                        blendAccent.copy(alpha = 0.05f).toArgb(),
                    ),
                    w = dstW,
                    h = dstH,
                )
            }
            applyLinearMask(
                surface = b1,
                x0 = 0f,
                y0 = 0f,
                x1 = dstW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.10f, 0.42f, 0.58f, 0.72f, 0.85f, 0.94f, 1.00f),
                alphas = floatArrayOf(0.58f, 0.88f, 0.84f, 0.54f, 0.28f, 0.10f, 0.02f, 0.00f),
                w = dstW,
                h = dstH,
            )
            applyLinearMask(
                surface = b1,
                x0 = 0f,
                y0 = 0f,
                x1 = 0f,
                y1 = dstH.toFloat(),
                stops = floatArrayOf(0.00f, 0.12f, 0.22f, 0.78f, 0.88f, 1.00f),
                alphas = floatArrayOf(0.60f, 0.94f, 1.00f, 1.00f, 0.94f, 0.60f),
                w = dstW,
                h = dstH,
            )
            b1.makeImageSnapshot().use { outSurface.canvas.drawImage(it, 0f, 0f) }
        }

        // B2. 清晰核心左侧柔化，右侧逐渐溶入虚化层
        SkiaSurface.makeRasterN32Premul(sharpW, dstH).use { b2 ->
            drawScaledSourceOrRadial(
                surface = b2,
                srcImage = srcImage,
                dstW = sharpW,
                dstH = dstH,
                brightnessScale = sharpTone,
                extraScale = 1.04f,
                radialCenterColor = dominantColor.copy(alpha = if (isDark) 0.90f else 0.94f),
                radialEdgeColor = dominantColor.copy(alpha = if (isDark) 0.58f else 0.72f),
            )
            if (isDark) {
                applyLinearOverlay(
                    surface = b2,
                    x0 = 0f,
                    y0 = 0f,
                    x1 = 0f,
                    y1 = dstH.toFloat(),
                    stops = floatArrayOf(0.00f, 0.24f, 0.76f, 1.00f),
                    colors = intArrayOf(0x26101118, 0x00000000, 0x00000000, 0x26101118),
                    w = sharpW,
                    h = dstH,
                )
            }
            applyLinearMask(
                surface = b2,
                x0 = 0f,
                y0 = 0f,
                x1 = sharpW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.06f, 0.13f, 0.19f, 0.42f, 0.54f, 0.66f, 0.77f, 0.87f, 0.95f, 1.00f),
                alphas = floatArrayOf(0.34f, 0.68f, 0.93f, 1.00f, 1.00f, 0.85f, 0.58f, 0.30f, 0.11f, 0.025f, 0.00f),
                w = sharpW,
                h = dstH,
            )
            applyLinearMask(
                surface = b2,
                x0 = 0f,
                y0 = 0f,
                x1 = 0f,
                y1 = dstH.toFloat(),
                stops = floatArrayOf(0.00f, 0.09f, 0.17f, 0.83f, 0.91f, 1.00f),
                alphas = floatArrayOf(0.56f, 0.88f, 1.00f, 1.00f, 0.88f, 0.56f),
                w = sharpW,
                h = dstH,
            )
            b2.makeImageSnapshot().use { outSurface.canvas.drawImage(it, 0f, 0f) }
        }
    }

    private fun bakeLegacyBleed(
        outSurface: SkiaSurface,
        srcImage: SkiaImage?,
        dstW: Int,
        dstH: Int,
        isDark: Boolean,
        dominantColor: Color,
        cardBg: Color,
        windowBg: Color,
    ) {
        drawScaledSourceOrRadial(
            surface = outSurface,
            srcImage = srcImage,
            dstW = dstW,
            dstH = dstH,
            brightnessScale = if (isDark) 0.78f else 1.0f,
            extraScale = 1.12f,
            radialCenterColor = dominantColor.copy(alpha = if (isDark) 0.90f else 0.94f),
            radialEdgeColor = dominantColor.copy(alpha = if (isDark) 0.58f else 0.72f),
        )
        if (isDark) {
            applyLinearOverlay(
                surface = outSurface,
                x0 = 0f,
                y0 = 0f,
                x1 = 0f,
                y1 = dstH.toFloat(),
                stops = floatArrayOf(0.00f, 0.28f, 0.72f, 1.00f),
                colors = intArrayOf(0x55101118, 0x00000000, 0x00000000, 0x66101118),
                w = dstW,
                h = dstH,
            )
            applyLinearOverlay(
                surface = outSurface,
                x0 = 0f,
                y0 = 0f,
                x1 = dstW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.50f, 1.00f),
                colors = intArrayOf(
                    windowBg.copy(alpha = 0.27f).toArgb(),
                    dominantColor.copy(alpha = 0.28f).toArgb(),
                    cardBg.copy(alpha = 0.96f).toArgb(),
                ),
                w = dstW,
                h = dstH,
            )
        } else {
            applyLinearOverlay(
                surface = outSurface,
                x0 = 0f,
                y0 = 0f,
                x1 = dstW.toFloat(),
                y1 = 0f,
                stops = floatArrayOf(0.00f, 0.68f, 1.00f),
                colors = intArrayOf(
                    dominantColor.copy(alpha = 0.05f).toArgb(),
                    dominantColor.copy(alpha = 0.14f).toArgb(),
                    0x00000000,
                ),
                w = dstW,
                h = dstH,
            )
        }
        applyLinearMask(
            surface = outSurface,
            x0 = 0f,
            y0 = 0f,
            x1 = dstW.toFloat(),
            y1 = 0f,
            stops = floatArrayOf(0.00f, 0.34f, 0.68f, 0.92f, 1.00f),
            alphas = floatArrayOf(0.96f, 0.88f, 0.34f, 0.00f, 0.00f),
            w = dstW,
            h = dstH,
        )
    }
}

/**
 * 严格按实际渲染区宽高比等比缩放至长边上限（360px），再将长边按 16px 粒度分桶并重算短边，
 * 避免 HiDPI（150%/200%）下独立夹断宽高导致的清晰头像人脸拉长变形，同时防止 1-2px 抖动重复烘焙。
 */
private fun computeProportionalBakeBucket(
    measuredW: Int,
    measuredH: Int,
    isDark: Boolean,
    cleanLightSurface: Boolean,
): Pair<Int, Int> {
    val maxLong = PassAvatarBleedCache.MAX_BAKE_LONG_EDGE
    val srcW = if (measuredW > 0 && measuredH > 0) measuredW else if (!isDark && cleanLightSurface) 210 else 242
    val srcH = if (measuredW > 0 && measuredH > 0) measuredH else 174
    val longRaw = maxOf(srcW, srcH)
    val clampedLong = longRaw.coerceAtMost(maxLong)
    val bucketLong = (((clampedLong + 8) / 16) * 16).coerceIn(96, maxLong)
    return if (srcW >= srcH) {
        val bucketH = (bucketLong.toFloat() * srcH.toFloat() / srcW.toFloat()).roundToInt().coerceIn(32, maxLong)
        bucketLong to bucketH
    } else {
        val bucketW = (bucketLong.toFloat() * srcW.toFloat() / srcH.toFloat()).roundToInt().coerceIn(32, maxLong)
        bucketW to bucketLong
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
    val density = LocalDensity.current
    val bmp = visual.bitmap
    val baseColor = visual.dominantColor
    val blendAccent = platformAccent ?: baseColor
    val cardBg = AppleColors.CardBackground
    val windowBg = AppleColors.WindowBackground

    var measuredSize by remember { mutableStateOf(IntSize.Zero) }
    val (widthBucket, heightBucket) = computeProportionalBakeBucket(
        measuredW = measuredSize.width,
        measuredH = measuredSize.height,
        isDark = isDark,
        cleanLightSurface = cleanLightSurface,
    )
    val sharpFracBucket = when {
        !splitMode || (!isDark && cleanLightSurface) -> 20
        measuredSize.width > 0 -> {
            val focalPx = when {
                focalWidth != null -> with(density) { focalWidth.toPx() }
                focalWidthPxProvider != null -> focalWidthPxProvider().takeIf { it > 0f }
                else -> null
            } ?: (measuredSize.width * 0.78f)
            val sharpPx = (focalPx + with(density) { 24.dp.toPx() }).coerceAtMost(measuredSize.width.toFloat())
            val frac = (sharpPx / measuredSize.width.toFloat()).coerceIn(0.45f, 1.0f)
            (frac * 20f).roundToInt().coerceIn(9, 20)
        }
        else -> 17
    }

    val cacheKey = remember(
        visual.cacheKey,
        bmp,
        isDark,
        cleanLightSurface,
        splitMode,
        sharpFracBucket,
        widthBucket,
        heightBucket,
        baseColor,
        blendAccent,
        cardBg,
        windowBg,
    ) {
        BleedCacheKey(
            avatarKey = visual.cacheKey,
            bmpIdentity = if (bmp != null) System.identityHashCode(bmp) else 0,
            bmpWidth = bmp?.width ?: 0,
            bmpHeight = bmp?.height ?: 0,
            isDark = isDark,
            cleanLightSurface = cleanLightSurface,
            splitMode = splitMode,
            sharpFracBucket = sharpFracBucket,
            widthBucket = widthBucket,
            heightBucket = heightBucket,
            dominantArgb = baseColor.toArgb(),
            accentArgb = blendAccent.toArgb(),
            cardBgArgb = cardBg.toArgb(),
            windowBgArgb = windowBg.toArgb(),
        )
    }

    var bakedBitmap by remember(visual.cacheKey, bmp, isDark, cleanLightSurface, splitMode) {
        mutableStateOf(PassAvatarBleedCache.peek(cacheKey, bmp))
    }

    LaunchedEffect(cacheKey, bmp) {
        val cached = PassAvatarBleedCache.peek(cacheKey, bmp)
        if (cached != null) {
            bakedBitmap = cached
        } else {
            val baked = PassAvatarBleedCache.getOrBake(
                key = cacheKey,
                source = bmp,
                dominantColor = baseColor,
                blendAccent = blendAccent,
                cardBg = cardBg,
                windowBg = windowBg,
            )
            if (baked != null) {
                bakedBitmap = baked
            }
        }
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { newSize ->
                if (measuredSize != newSize) measuredSize = newSize
            },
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

        val baked = bakedBitmap
        if (baked != null) {
            // 命中预烘焙缓存：单次 drawImage 完成柔焦+羽化+清晰核心，零实时模糊与离屏合成层
            Canvas(modifier = parallaxModifier) {
                val w = size.width.roundToInt().coerceAtLeast(1)
                val h = size.height.roundToInt().coerceAtLeast(1)
                drawImage(
                    image = baked,
                    dstSize = IntSize(w, h),
                    filterQuality = FilterQuality.Medium,
                )
            }
        } else {
            // 首帧后台预烘焙尚未完成时的轻量零模糊降级层（~1ms 后自动切换为预烘焙柔焦图）
            Canvas(modifier = parallaxModifier) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas
                if (bmp != null) {
                    val srcW = bmp.width.toFloat()
                    val srcH = bmp.height.toFloat()
                    val srcAspect = srcW / srcH.coerceAtLeast(1f)
                    val dstAspect = w / h.coerceAtLeast(1f)
                    val cropW: Float
                    val cropH: Float
                    if (srcAspect > dstAspect) {
                        cropH = srcH / 1.04f
                        cropW = cropH * dstAspect
                    } else {
                        cropW = srcW / 1.04f
                        cropH = cropW / dstAspect
                    }
                    val sx = ((srcW - cropW) * 0.5f).roundToInt().coerceIn(0, bmp.width - 1)
                    val sy = ((srcH - cropH) * 0.5f).roundToInt().coerceIn(0, bmp.height - 1)
                    val sw = cropW.roundToInt().coerceIn(1, bmp.width - sx)
                    val sh = cropH.roundToInt().coerceIn(1, bmp.height - sy)
                    drawImage(
                        image = bmp,
                        srcOffset = IntOffset(sx, sy),
                        srcSize = IntSize(sw, sh),
                        dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                        alpha = if (isDark) 0.78f else 1.0f,
                        filterQuality = FilterQuality.Medium,
                    )
                } else {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                baseColor.copy(alpha = if (isDark) 0.88f else 0.94f),
                                baseColor.copy(alpha = if (isDark) 0.56f else 0.74f),
                            ),
                            center = Offset(w * 0.42f, h * 0.50f),
                            radius = maxOf(w, h) * 0.75f,
                        ),
                    )
                }
                if (!isDark && cleanLightSurface) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.00f to Color.Transparent,
                            0.60f to Color.Transparent,
                            0.84f to cardBg.copy(alpha = 0.62f),
                            0.97f to cardBg,
                            1.00f to cardBg,
                            startX = 0f,
                            endX = w,
                        ),
                    )
                } else {
                    val edgeColor = if (isDark) cardBg else cardBg.copy(alpha = 0.86f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.00f to Color.Transparent,
                            0.46f to Color.Transparent,
                            0.82f to edgeColor.copy(alpha = 0.70f),
                            1.00f to edgeColor,
                            startX = 0f,
                            endX = w,
                        ),
                    )
                }
            }
        }

        // 无真实头像位图时叠加清晰首字与双同心光环（零模糊、零 Offscreen）
        if (bmp == null) {
            Box(
                modifier = parallaxModifier,
                contentAlignment = Alignment.Center,
            ) {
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
                    modifier = Modifier.padding(end = if (splitMode) 26.dp else 16.dp),
                )
            }
        }
    }
}

/**
 * 方案 B 顶部「正在录制焦点」双列高能脉冲卡：突出码率、录制时长与快捷操作，绝不复刻主列表测试 tag。
 */
@Composable
internal fun RecordingSpotlightCard(
    row: MonitorRowModel,
    label: String,
    entry: RoomDirectory.Entry?,
    session: RecordingSession?,
    allowMotion: Boolean,
    selected: Boolean,
    onDetails: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    replaySession: ReplaySession? = null,
    isHotkeyTarget: Boolean = false,
    hotkeyLabel: String? = null,
    onSaveReplay: (() -> Unit)? = null,
    onStartReplay: (() -> Unit)? = null,
    onStopReplay: (() -> Unit)? = null,
) {
    val streamer = row.streamer
    val replayHotkey = hotkeyLabel?.takeIf { isHotkeyTarget && it.isNotBlank() }
    val isDark = AppleColors.isDark
    val platformAccent = PlatformBrand.accentBarOf(streamer.platform, isDark)
    val platformSecondary = PlatformBrand.secondaryAccentOf(streamer.platform, isDark)
    val telemetry = monitorTelemetry(session)

    val hoverState = remember { PassCardHoverState() }

    val avatar = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(allowMotion) {
                if (!allowMotion) {
                    hoverState.hoverAlpha.snapTo(0f)
                    return@pointerInput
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
                                            alphaJob?.cancel()
                                            alphaJob = launch {
                                                hoverState.hoverAlpha.animateTo(1f, PassCardHoverSpring)
                                            }
                                        }
                                    }
                                }
                                PointerEventType.Exit -> {
                                    if (isHovered) {
                                        isHovered = false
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
            .let { mod ->
                if (!isDark) {
                    mod.shadow(
                        elevation = 1.5.dp,
                        shape = SpotlightCardShape,
                        ambientColor = Color.Black.copy(alpha = 0.05f),
                        spotColor = platformAccent.copy(alpha = 0.12f),
                    )
                } else mod
            }
            .clip(SpotlightCardShape)
            .background(AppleColors.CardBackground)
            .border(
                width = if (selected) 1.25.dp else 0.8.dp,
                color = if (selected) platformAccent.copy(alpha = if (isDark) 0.62f else 0.52f) else AppleColors.HairlineBorder,
                shape = SpotlightCardShape,
            )
            .clickable(onClick = onDetails),
    ) {
        // 右侧极淡平台光晕 + 左侧平台光柱 + 鼠标追光（静态笔刷缓存于 drawWithCache，指针追光绘制期读取）
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val staticGlowBrush = Brush.radialGradient(
                        colors = listOf(
                            platformAccent.copy(alpha = (if (isDark) 0.14f else 0.10f) + if (selected) 0.05f else 0f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.90f, size.height * 0.45f),
                        radius = (size.width * 0.65f).coerceAtLeast(1f),
                    )
                    val barTop = 12.dp.toPx()
                    val barWidth = 3.5.dp.toPx()
                    val barHeight = (size.height - 24.dp.toPx()).coerceAtLeast(8f)
                    val barCorner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    val hoverRadius = 200.dp.toPx()
                    val whitePeak = if (isDark) 0.09f else 0.28f
                    onDrawBehind {
                        drawRect(brush = staticGlowBrush)
                        drawRoundRect(
                            color = platformAccent,
                            topLeft = Offset(0f, barTop),
                            size = Size(barWidth, barHeight),
                            cornerRadius = barCorner,
                        )
                        val g = if (allowMotion) hoverState.hoverAlpha.value else 0f
                        if (g > 0.01f) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = whitePeak * g),
                                        platformAccent.copy(alpha = 0.10f * g),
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

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StreamerAvatar(
                        name = label,
                        size = 38.dp,
                        platformKey = streamer.platform.key,
                        roomId = streamer.roomId,
                        avatarUrl = avatar,
                        shape = RoundedCornerShape(11.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = label,
                                color = AppleColors.LabelPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            PlatformBrandMotif(
                                platform = streamer.platform,
                                color = platformAccent,
                                secondaryColor = platformSecondary,
                                size = 14.dp,
                                alpha = 0.88f,
                            )
                            Text(
                                text = PlatformBrand.brandWordOf(streamer.platform),
                                color = PlatformBrand.badgeColorsOf(streamer.platform, isDark).second,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        val subTitle = entry?.title?.takeIf { it.isNotBlank() && it != label } ?: "正在持续拉流写入…"
                        Text(
                            text = subTitle,
                            color = AppleColors.LabelSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(StatusColors.RecordingBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PulsingDot(color = StatusColors.Recording, size = 5.dp, pulsing = allowMotion)
                    Text("REC", color = AppleColors.DangerText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 遥测与迷你脉冲波形条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.55f else 0.72f))
                    .border(0.6.dp, AppleColors.HairlineBorder, RoundedCornerShape(11.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val primaryMetric = listOfNotNull(telemetry.bitrate, telemetry.duration).joinToString(" · ").ifEmpty { "正在准备拉流" }
                    Text(
                        text = primaryMetric,
                        color = AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    val secMetric = listOfNotNull(
                        session?.qualityLabel?.takeIf { it.isNotBlank() },
                        telemetry.size,
                    ).joinToString(" · ").ifEmpty { "实时分段写盘中" }
                    Text(
                        text = secMetric,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                Row(
                    modifier = Modifier.height(22.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val barHeights = listOf(8, 13, 11, 18, 15, 21, 14, 17)
                    barHeights.forEachIndexed { idx, h ->
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(h.dp)
                                .clip(CircleShape)
                                .background(
                                    if (idx >= 4) AppleColors.Accent else AppleColors.Accent.copy(alpha = 0.28f),
                                ),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (streamer.recordDanmaku != 0) "自动弹幕采集就绪" else "纯净视频流录制中",
                    color = AppleColors.Accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopTonalButton(onClick = onDetails, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text("查看", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    DesktopSecondaryButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text("停止", fontSize = 11.5.sp, maxLines = 1)
                    }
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
