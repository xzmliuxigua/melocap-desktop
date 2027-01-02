package com.liverec.desktop.ui.editing

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.nativeCanvas
import com.liverec.desktop.editing.ActiveTransitionState
import com.liverec.desktop.editing.ClipBackgroundMode
import com.liverec.desktop.editing.ClipColorAdjust
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipPipOverlay
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipTextOverlay
import com.liverec.desktop.editing.ClipTransformSettings
import com.liverec.desktop.editing.ClipTransitionType
import com.liverec.desktop.editing.sanitizeClipColorAdjust
import com.liverec.desktop.editing.sanitizeClipTransform
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.ColorFilter as SkiaColorFilter
import org.jetbrains.skia.ColorMatrix as SkiaColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter as SkiaImageFilter
import org.jetbrains.skia.Path as SkiaPath
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.drawManagedSkiaFrame
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.SuperChatMetrics
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.translate.SubtitleTrack
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DanmakuChatAdjustOverlay
import com.liverec.desktop.ui.components.DanmakuChatOverlay
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.WebSuperChatStack
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/** 预览容器内按 `ContentScale.Fit` 计算出的真实视频内容矩形 `(dx, dy, dw, dh)`（不含黑边）。 */
internal data class PreviewVideoContentRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/** 预览弹幕层 1:1 等比几何与渲染参数（与 `DanmakuOverlayRenderer` / `DanmakuExport` 逐项对齐）。 */
internal data class PreviewDanmakuMetrics(
    val rect: PreviewVideoContentRect,
    val fontSizePx: Float,
    val laneHeightPx: Float,
    val topMarginPx: Float,
    val outlineWidthPx: Float,
    val laneCount: Int,
    val travelMillis: Long,
    val fillAlpha: Float,
    val outlineAlpha: Float,
    val superChat: SuperChatMetrics,
)

/**
 * 精确计算与 `ContentScale.Fit` 一致的视频画面矩形 `(dx, dy, dw, dh)`。
 * 当尚未解码出帧时回退到项目画布宽高（默认 16:9），保证弹幕与 SC 绝不溢出到黑边区域。
 */
internal fun computePreviewVideoContentRect(
    containerWidth: Float,
    containerHeight: Float,
    contentWidth: Int,
    contentHeight: Int,
): PreviewVideoContentRect {
    if (!containerWidth.isFinite() || !containerHeight.isFinite() || containerWidth <= 0f || containerHeight <= 0f) {
        return PreviewVideoContentRect(0f, 0f, 0f, 0f)
    }
    val vw = if (contentWidth > 0 && contentHeight > 0) contentWidth.toFloat() else 16f
    val vh = if (contentWidth > 0 && contentHeight > 0) contentHeight.toFloat() else 9f
    val scale = minOf(containerWidth / vw, containerHeight / vh)
    val dw = (vw * scale).coerceIn(0f, containerWidth)
    val dh = (vh * scale).coerceIn(0f, containerHeight)
    val dx = (containerWidth - dw) * 0.5f
    val dy = (containerHeight - dh) * 0.5f
    return PreviewVideoContentRect(left = dx, top = dy, width = dw, height = dh)
}

/** 按视频实际内容高度 `dh` / 宽度 `dw` 推导与硬压制 1:1 严格一致的预览弹幕参数。 */
internal fun computePreviewDanmakuMetrics(
    containerWidth: Float,
    containerHeight: Float,
    contentWidth: Int,
    contentHeight: Int,
    style: DanmakuStyleConfig,
): PreviewDanmakuMetrics {
    val safeStyle = style.sanitized()
    val rect = computePreviewVideoContentRect(containerWidth, containerHeight, contentWidth, contentHeight)
    val fontSizePx = DanmakuLayout.fontSizeFor(rect.height, safeStyle.fontScale)
    val laneHeightPx = fontSizePx * DanmakuLayout.LANE_SPACING
    val topMarginPx = DanmakuLayout.topMarginFor(fontSizePx)
    val outlineWidthPx = DanmakuLayout.outlineWidthFor(fontSizePx)
    val laneCount = DanmakuLayout.laneCountFor(
        videoHeightPx = rect.height,
        laneHeightPx = laneHeightPx,
        areaRatio = safeStyle.areaRatio,
        topMarginPx = topMarginPx,
    )
    val travelMillis = DanmakuLayout.travelMillisFor(safeStyle.speedFactor)
    val superChat = DanmakuLayout.superChatMetricsFor(rect.width, rect.height, safeStyle)
    return PreviewDanmakuMetrics(
        rect = rect,
        fontSizePx = fontSizePx,
        laneHeightPx = laneHeightPx,
        topMarginPx = topMarginPx,
        outlineWidthPx = outlineWidthPx,
        laneCount = laneCount,
        travelMillis = travelMillis,
        fillAlpha = safeStyle.opacity,
        outlineAlpha = safeStyle.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR,
        superChat = superChat,
    )
}

/**
 * 中栏预览：**实时播放**成片时间线，不再是一张封面帧。
 *
 * 画面来自 [PreviewPlayer]，它吃的切片表和导出是同一份（`planExport`），
 * 所以这里看到的就是导出后成片的样子 —— 裁剪、拼接、倍速、图片时长以及 1:1 弹幕/SC/字幕叠层全都在内。
 *
 * 传入 [playheadMsProvider] 时将高频播放进度读取收敛到进度条、时间码、字幕与弹幕层内部，
 * 避免 30fps 播放期间触发整个工作台重组。
 */
internal val EmptyPreviewImageFlow: StateFlow<ImageBitmap?> = MutableStateFlow(null)

@Composable
fun PreviewPanel(
    frameFlow: StateFlow<ImageBitmap?> = EmptyPreviewImageFlow,
    playing: Boolean,
    label: String,
    playheadMs: Long = 0L,
    totalMs: Long,
    hasContent: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit = {},
    onSeekFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    skiaFrameFlow: StateFlow<ManagedSkiaFrame?>? = null,
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue> = emptyList(),
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig = com.liverec.desktop.data.SubtitleStyleConfig(),
    subtitleAdjusting: Boolean = false,
    onSubtitlePositionChange: ((Float, Int) -> Unit)? = null,
    playheadMsProvider: (() -> Long)? = null,
    showDanmaku: Boolean = false,
    showSubtitles: Boolean = true,
    danmakuItems: List<DanmakuItem> = emptyList(),
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    danmakuEmoteBitmaps: Map<String, ImageBitmap> = emptyMap(),
    danmakuAvatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    canvasWidth: Int = 1920,
    canvasHeight: Int = 1080,
    onDanmakuStyleChange: ((DanmakuStyleConfig) -> Unit)? = null,
    onDanmakuFilterChange: ((DanmakuFilterConfig) -> Unit)? = null,
    onDanmakuTextEditingChange: (Boolean) -> Unit = {},
    danmakuPopoverExpanded: Boolean? = null,
    onDanmakuPopoverExpandedChange: ((Boolean) -> Unit)? = null,
    shuttleSpeed: Float = 0f,
    currentSliceDisabled: Boolean = false,
    chatAdjusting: Boolean = false,
    onChatStylePreview: ((DanmakuStyleConfig) -> Unit)? = null,
    onChatStyleCommit: ((DanmakuStyleConfig) -> Unit)? = null,
    onChatAdjustReset: (() -> Unit)? = null,
    onChatAdjustDone: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onSuperChatStylePreview: ((DanmakuStyleConfig) -> Unit)? = null,
    onSuperChatStyleCommit: ((DanmakuStyleConfig) -> Unit)? = null,
    onSuperChatAdjustReset: (() -> Unit)? = null,
    onSuperChatAdjustDone: (() -> Unit)? = null,
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    videoFadeAlpha: Float = 0f,
    lockCanvasAspect: Boolean = false,
    videoTransform: ClipTransformSettings = ClipTransformSettings(),
    videoColorAdjust: ClipColorAdjust = ClipColorAdjust(),
    activeSegmentId: String? = null,
    onTransformDragPreview: ((segmentId: String, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onTransformDragCommit: ((segmentId: String, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onTransformDragCancel: ((segmentId: String) -> Unit)? = null,
    activeTransition: ActiveTransitionState? = null,
    pipOverlays: List<ClipPipOverlay> = emptyList(),
    textOverlays: List<ClipTextOverlay> = emptyList(),
    selectedPipOverlayId: String? = null,
    selectedTextOverlayId: String? = null,
    resolveOverlayMaterial: ((ClipSource) -> ClipMaterial?)? = null,
    onSelectPipOverlay: ((String) -> Unit)? = null,
    onMovePipOverlayPosition: ((id: String, posX: Float, posY: Float) -> Unit)? = null,
    onSelectTextOverlay: ((String) -> Unit)? = null,
    onMoveTextOverlayPosition: ((id: String, posX: Float, posY: Float) -> Unit)? = null,
    hasAnyTransitions: Boolean = true,
    videoTransformProvider: (() -> ClipTransformSettings)? = null,
    resolveLutFile: ((String) -> java.io.File?)? = null,
) {
    val readPlayhead: () -> Long = playheadMsProvider ?: { playheadMs }
    PreviewPanelShell(
        playing = playing,
        label = label,
        playheadMsProvider = readPlayhead,
        totalMs = totalMs,
        hasContent = hasContent,
        onTogglePlay = onTogglePlay,
        onSeek = onSeek,
        onSeekFinished = onSeekFinished,
        danmakuStyle = danmakuStyle,
        danmakuFilter = danmakuFilter,
        onDanmakuStyleChange = onDanmakuStyleChange,
        onDanmakuFilterChange = onDanmakuFilterChange,
        onDanmakuTextEditingChange = onDanmakuTextEditingChange,
        danmakuPopoverExpanded = danmakuPopoverExpanded,
        onDanmakuPopoverExpandedChange = onDanmakuPopoverExpandedChange,
        onStartChatAdjust = onStartChatAdjust,
        onStartSuperChatAdjust = onStartSuperChatAdjust,
        lockCanvasAspect = lockCanvasAspect,
        canvasWidth = canvasWidth,
        canvasHeight = canvasHeight,
        modifier = modifier,
    ) {
        val frameState = frameFlow.collectAsState()
        val skiaFrameState = skiaFrameFlow?.collectAsState()
        PreviewVideoViewport(
            frameState = frameState,
            skiaFrameState = skiaFrameState,
            hasContent = hasContent,
            subtitleCues = subtitleCues,
            playheadMsProvider = readPlayhead,
            subtitleStyle = subtitleStyle,
            subtitleAdjusting = subtitleAdjusting,
            onSubtitlePositionChange = onSubtitlePositionChange,
            showDanmaku = showDanmaku,
            showSubtitles = showSubtitles,
            danmakuItems = danmakuItems,
            danmakuStyle = danmakuStyle,
            danmakuEmoteBitmaps = danmakuEmoteBitmaps,
            danmakuAvatarBitmaps = danmakuAvatarBitmaps,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            shuttleSpeed = shuttleSpeed,
            currentSliceDisabled = currentSliceDisabled,
            chatAdjusting = chatAdjusting,
            onChatStylePreview = onChatStylePreview,
            onChatStyleCommit = onChatStyleCommit,
            onChatAdjustReset = onChatAdjustReset,
            onChatAdjustDone = onChatAdjustDone,
            superChatAdjusting = superChatAdjusting,
            onSuperChatStylePreview = onSuperChatStylePreview,
            onSuperChatStyleCommit = onSuperChatStyleCommit,
            onSuperChatAdjustReset = onSuperChatAdjustReset,
            onSuperChatAdjustDone = onSuperChatAdjustDone,
            onTogglePlay = onTogglePlay,
            videoFadeAlpha = videoFadeAlpha,
            lockCanvasAspect = lockCanvasAspect,
            videoTransform = videoTransform,
            videoColorAdjust = videoColorAdjust,
            activeSegmentId = activeSegmentId,
            onTransformDragPreview = onTransformDragPreview,
            onTransformDragCommit = onTransformDragCommit,
            onTransformDragCancel = onTransformDragCancel,
            activeTransition = activeTransition,
            pipOverlays = pipOverlays,
            textOverlays = textOverlays,
            selectedPipOverlayId = selectedPipOverlayId,
            selectedTextOverlayId = selectedTextOverlayId,
            resolveOverlayMaterial = resolveOverlayMaterial,
            onSelectPipOverlay = onSelectPipOverlay,
            onMovePipOverlayPosition = onMovePipOverlayPosition,
            onSelectTextOverlay = onSelectTextOverlay,
            onMoveTextOverlayPosition = onMoveTextOverlayPosition,
            hasAnyTransitions = hasAnyTransitions,
            videoTransformProvider = videoTransformProvider,
            resolveLutFile = resolveLutFile,
        )
    }
}

@Composable
fun PreviewPanel(
    frame: ImageBitmap?,
    playing: Boolean,
    label: String,
    playheadMs: Long = 0L,
    totalMs: Long,
    hasContent: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit = {},
    onSeekFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue> = emptyList(),
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig = com.liverec.desktop.data.SubtitleStyleConfig(),
    subtitleAdjusting: Boolean = false,
    onSubtitlePositionChange: ((Float, Int) -> Unit)? = null,
    playheadMsProvider: (() -> Long)? = null,
    showDanmaku: Boolean = false,
    showSubtitles: Boolean = true,
    danmakuItems: List<DanmakuItem> = emptyList(),
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    danmakuEmoteBitmaps: Map<String, ImageBitmap> = emptyMap(),
    danmakuAvatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    canvasWidth: Int = 1920,
    canvasHeight: Int = 1080,
    onDanmakuStyleChange: ((DanmakuStyleConfig) -> Unit)? = null,
    onDanmakuFilterChange: ((DanmakuFilterConfig) -> Unit)? = null,
    onDanmakuTextEditingChange: (Boolean) -> Unit = {},
    danmakuPopoverExpanded: Boolean? = null,
    onDanmakuPopoverExpandedChange: ((Boolean) -> Unit)? = null,
    shuttleSpeed: Float = 0f,
    currentSliceDisabled: Boolean = false,
    chatAdjusting: Boolean = false,
    onChatStylePreview: ((DanmakuStyleConfig) -> Unit)? = null,
    onChatStyleCommit: ((DanmakuStyleConfig) -> Unit)? = null,
    onChatAdjustReset: (() -> Unit)? = null,
    onChatAdjustDone: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onSuperChatStylePreview: ((DanmakuStyleConfig) -> Unit)? = null,
    onSuperChatStyleCommit: ((DanmakuStyleConfig) -> Unit)? = null,
    onSuperChatAdjustReset: (() -> Unit)? = null,
    onSuperChatAdjustDone: (() -> Unit)? = null,
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
) {
    val readPlayhead: () -> Long = playheadMsProvider ?: { playheadMs }
    val frameState = rememberUpdatedState(frame)
    PreviewPanelShell(
        playing = playing,
        label = label,
        playheadMsProvider = readPlayhead,
        totalMs = totalMs,
        hasContent = hasContent,
        onTogglePlay = onTogglePlay,
        onSeek = onSeek,
        onSeekFinished = onSeekFinished,
        danmakuStyle = danmakuStyle,
        danmakuFilter = danmakuFilter,
        onDanmakuStyleChange = onDanmakuStyleChange,
        onDanmakuFilterChange = onDanmakuFilterChange,
        onDanmakuTextEditingChange = onDanmakuTextEditingChange,
        danmakuPopoverExpanded = danmakuPopoverExpanded,
        onDanmakuPopoverExpandedChange = onDanmakuPopoverExpandedChange,
        onStartChatAdjust = onStartChatAdjust,
        onStartSuperChatAdjust = onStartSuperChatAdjust,
        canvasWidth = canvasWidth,
        canvasHeight = canvasHeight,
        modifier = modifier,
    ) {
        PreviewVideoViewport(
            frameState = frameState,
            hasContent = hasContent,
            subtitleCues = subtitleCues,
            playheadMsProvider = readPlayhead,
            subtitleStyle = subtitleStyle,
            subtitleAdjusting = subtitleAdjusting,
            onSubtitlePositionChange = onSubtitlePositionChange,
            showDanmaku = showDanmaku,
            showSubtitles = showSubtitles,
            danmakuItems = danmakuItems,
            danmakuStyle = danmakuStyle,
            danmakuEmoteBitmaps = danmakuEmoteBitmaps,
            danmakuAvatarBitmaps = danmakuAvatarBitmaps,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            shuttleSpeed = shuttleSpeed,
            currentSliceDisabled = currentSliceDisabled,
            chatAdjusting = chatAdjusting,
            onChatStylePreview = onChatStylePreview,
            onChatStyleCommit = onChatStyleCommit,
            onChatAdjustReset = onChatAdjustReset,
            onChatAdjustDone = onChatAdjustDone,
            superChatAdjusting = superChatAdjusting,
            onSuperChatStylePreview = onSuperChatStylePreview,
            onSuperChatStyleCommit = onSuperChatStyleCommit,
            onSuperChatAdjustReset = onSuperChatAdjustReset,
            onSuperChatAdjustDone = onSuperChatAdjustDone,
            onTogglePlay = onTogglePlay,
        )
    }
}

@Composable
private fun PreviewVideoViewport(
    frameState: State<ImageBitmap?>,
    hasContent: Boolean,
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue>,
    playheadMsProvider: () -> Long,
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig,
    subtitleAdjusting: Boolean,
    onSubtitlePositionChange: ((Float, Int) -> Unit)?,
    showDanmaku: Boolean,
    showSubtitles: Boolean,
    danmakuItems: List<DanmakuItem>,
    danmakuStyle: DanmakuStyleConfig,
    danmakuEmoteBitmaps: Map<String, ImageBitmap>,
    danmakuAvatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    canvasWidth: Int,
    canvasHeight: Int,
    shuttleSpeed: Float = 0f,
    currentSliceDisabled: Boolean = false,
    chatAdjusting: Boolean = false,
    onChatStylePreview: ((DanmakuStyleConfig) -> Unit)? = null,
    onChatStyleCommit: ((DanmakuStyleConfig) -> Unit)? = null,
    onChatAdjustReset: (() -> Unit)? = null,
    onChatAdjustDone: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onSuperChatStylePreview: ((DanmakuStyleConfig) -> Unit)? = null,
    onSuperChatStyleCommit: ((DanmakuStyleConfig) -> Unit)? = null,
    onSuperChatAdjustReset: (() -> Unit)? = null,
    onSuperChatAdjustDone: (() -> Unit)? = null,
    onTogglePlay: (() -> Unit)? = null,
    skiaFrameState: State<ManagedSkiaFrame?>? = null,
    videoFadeAlpha: Float = 0f,
    lockCanvasAspect: Boolean = false,
    videoTransform: ClipTransformSettings = ClipTransformSettings(),
    videoColorAdjust: ClipColorAdjust = ClipColorAdjust(),
    activeSegmentId: String? = null,
    onTransformDragPreview: ((segmentId: String, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onTransformDragCommit: ((segmentId: String, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onTransformDragCancel: ((segmentId: String) -> Unit)? = null,
    activeTransition: ActiveTransitionState? = null,
    pipOverlays: List<ClipPipOverlay> = emptyList(),
    textOverlays: List<ClipTextOverlay> = emptyList(),
    selectedPipOverlayId: String? = null,
    selectedTextOverlayId: String? = null,
    resolveOverlayMaterial: ((ClipSource) -> ClipMaterial?)? = null,
    onSelectPipOverlay: ((String) -> Unit)? = null,
    onMovePipOverlayPosition: ((id: String, posX: Float, posY: Float) -> Unit)? = null,
    onSelectTextOverlay: ((String) -> Unit)? = null,
    onMoveTextOverlayPosition: ((id: String, posX: Float, posY: Float) -> Unit)? = null,
    hasAnyTransitions: Boolean = true,
    videoTransformProvider: (() -> ClipTransformSettings)? = null,
    resolveLutFile: ((String) -> java.io.File?)? = null,
) {
    // 视频帧仅在独立 Canvas 绘制期读取；宽高和有无帧通过 derivedStateOf 隔离，避免 30fps 帧更新连带重组弹幕与字幕叠层
    val contentSize by remember(frameState, skiaFrameState, canvasWidth, canvasHeight, lockCanvasAspect) {
        derivedStateOf {
            if (lockCanvasAspect && canvasWidth > 0 && canvasHeight > 0) {
                IntSize(canvasWidth, canvasHeight)
            } else {
                val sf = skiaFrameState?.value
                val f = frameState.value
                val w = sf?.width?.takeIf { it > 0 } ?: f?.width?.takeIf { it > 0 } ?: canvasWidth
                val h = sf?.height?.takeIf { it > 0 } ?: f?.height?.takeIf { it > 0 } ?: canvasHeight
                IntSize(w, h)
            }
        }
    }
    val hasFrame by remember(frameState, skiaFrameState) {
        derivedStateOf { skiaFrameState?.value != null || frameState.value != null }
    }
    // 视频预览视口底色保持纯黑以保画面对比度，空态文案用浅色保证深/浅主题下都清晰可读
    val onVideoInk = Color.White.copy(alpha = 0.72f)
    val cleanTransform = remember(videoTransform) { sanitizeClipTransform(videoTransform) }
    val latestVideoTransformProvider by rememberUpdatedState(videoTransformProvider)
    val cleanColorAdjust = remember(videoColorAdjust) { sanitizeClipColorAdjust(videoColorAdjust) }
    val skiaColorMatrixValues = remember(cleanColorAdjust) { buildSkiaColorMatrix(cleanColorAdjust) }
    val skiaColorFilter = remember(skiaColorMatrixValues) {
        skiaColorMatrixValues?.let { SkiaColorFilter.makeMatrix(SkiaColorMatrix(*it)) }
    }
    DisposableEffect(skiaColorFilter) {
        onDispose { skiaColorFilter?.close() }
    }
    val composeColorFilter = remember(skiaColorMatrixValues) {
        skiaColorMatrixValues?.let { mat ->
            val composeMat = mat.copyOf()
            composeMat[4] *= 255f
            composeMat[9] *= 255f
            composeMat[14] *= 255f
            composeMat[19] *= 255f
            ColorFilter.colorMatrix(ColorMatrix(composeMat))
        }
    }
    val resolvedLut = remember(cleanColorAdjust.filterPresetId, cleanColorAdjust.lutRef, resolveLutFile) {
        when {
            !cleanColorAdjust.lutRef.isNullOrBlank() ->
                resolveLutFile?.invoke(cleanColorAdjust.lutRef)?.let(com.liverec.desktop.editing.LutPresets::parseCubeFile)
            !cleanColorAdjust.filterPresetId.isNullOrBlank() ->
                com.liverec.desktop.editing.LutPresets.generatePresetLut(cleanColorAdjust.filterPresetId)
            else -> null
        }
    }
    val skiaLutFilter = remember(resolvedLut, cleanColorAdjust.filterIntensity) {
        if (resolvedLut != null && cleanColorAdjust.filterIntensity > 0.001f) {
            com.liverec.desktop.editing.LutPresets.createSkiaLutImageFilter(resolvedLut, cleanColorAdjust.filterIntensity)
        } else {
            null
        }
    }
    DisposableEffect(skiaLutFilter) {
        onDispose { skiaLutFilter?.close() }
    }
    val skiaSharpenFilter = remember(cleanColorAdjust.sharpen) {
        val sh = cleanColorAdjust.sharpen
        if (sh < 0.001f) {
            null
        } else {
            val k = (sh * 0.45f).coerceIn(0f, 0.45f)
            val kernel = floatArrayOf(0f, -k, 0f, -k, 1f + 4f * k, -k, 0f, -k, 0f)
            runCatching {
                SkiaImageFilter.makeMatrixConvolution(
                    3,
                    3,
                    kernel,
                    1f,
                    0f,
                    1,
                    1,
                    FilterTileMode.CLAMP,
                    false,
                    null,
                    null,
                )
            }.getOrNull()
        }
    }
    DisposableEffect(skiaSharpenFilter) {
        onDispose { skiaSharpenFilter?.close() }
    }
    val skiaComposedPostFilter = remember(skiaLutFilter, skiaSharpenFilter) {
        when {
            skiaLutFilter != null && skiaSharpenFilter != null ->
                runCatching { SkiaImageFilter.makeCompose(skiaSharpenFilter, skiaLutFilter) }.getOrNull()
            else -> null
        }
    }
    DisposableEffect(skiaComposedPostFilter) {
        onDispose { skiaComposedPostFilter?.close() }
    }
    val effectiveSkiaImageFilter = skiaComposedPostFilter ?: skiaSharpenFilter ?: skiaLutFilter
    var viewportPixelSize by remember { mutableStateOf(IntSize.Zero) }
    val blurSigma = remember(cleanTransform.backgroundMode, viewportPixelSize) {
        if (cleanTransform.backgroundMode != ClipBackgroundMode.BLUR) 0f
        else (minOf(viewportPixelSize.width, viewportPixelSize.height).toFloat() / 28f).coerceIn(6f, 22f)
    }
    val skiaBlurFilter = remember(blurSigma) {
        if (blurSigma <= 0.1f) null
        else runCatching { SkiaImageFilter.makeBlur(blurSigma, blurSigma, FilterTileMode.CLAMP) }.getOrNull()
    }
    DisposableEffect(skiaBlurFilter) {
        onDispose { skiaBlurFilter?.close() }
    }

    // 几何转场（叠化/擦除/推入/圆形打开）通过 snapshotFlow 监听帧流锁存前段尾帧，
    // 避免在 Composable 函数体直读帧状态破坏 30fps 重组隔离；离开窗口/卸载成对释放。
    var latchedOutgoingRef by remember { mutableStateOf<ManagedSkiaFrame?>(null) }
    var latchedOutgoingSegId by remember { mutableStateOf<String?>(null) }
    val latestTransition by rememberUpdatedState(activeTransition)
    val latestActiveSegId by rememberUpdatedState(activeSegmentId)
    LaunchedEffect(skiaFrameState, hasAnyTransitions) {
        if (skiaFrameState == null || !hasAnyTransitions) {
            if (latchedOutgoingRef != null) {
                latchedOutgoingRef?.release()
                latchedOutgoingRef = null
                latchedOutgoingSegId = null
            }
            return@LaunchedEffect
        }
        androidx.compose.runtime.snapshotFlow {
            Triple(latestTransition, latestActiveSegId, skiaFrameState.value)
        }.collect { (tr, segId, frameNow) ->
            val isGeom = tr != null && tr.type.xfadeName != null
            if (!isGeom) {
                if (latchedOutgoingRef != null) {
                    latchedOutgoingRef?.release()
                    latchedOutgoingRef = null
                    latchedOutgoingSegId = null
                }
                return@collect
            }
            if (tr.progress < 0.5f && segId == tr.fromSegmentId && frameNow != null) {
                if (frameNow !== latchedOutgoingRef) {
                    if (frameNow.tryAcquire()) {
                        latchedOutgoingRef?.release()
                        latchedOutgoingRef = frameNow
                        latchedOutgoingSegId = tr.fromSegmentId
                    }
                }
            } else if (latchedOutgoingSegId != tr.fromSegmentId) {
                if (latchedOutgoingRef != null) {
                    latchedOutgoingRef?.release()
                    latchedOutgoingRef = null
                    latchedOutgoingSegId = null
                }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            latchedOutgoingRef?.release()
            latchedOutgoingRef = null
            latchedOutgoingSegId = null
        }
    }

    val activeChatAdjusting = showDanmaku && chatAdjusting && danmakuStyle.sanitized().displayMode == DanmakuDisplayMode.CHAT_STREAM
    val activeSuperChatAdjusting = showDanmaku && superChatAdjusting && !activeChatAdjusting
    val currentCanTogglePlay by rememberUpdatedState(hasContent && onTogglePlay != null)
    val currentOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val currentCanDragTransform by rememberUpdatedState(
        hasFrame && activeSegmentId != null && onTransformDragPreview != null && !subtitleAdjusting && !activeChatAdjusting && !activeSuperChatAdjusting,
    )
    val currentActiveSegmentId by rememberUpdatedState(activeSegmentId)
    val currentTransform by rememberUpdatedState(cleanTransform)
    val currentContentSize by rememberUpdatedState(contentSize)
    val currentOnDragPreview by rememberUpdatedState(onTransformDragPreview)
    val currentOnDragCommit by rememberUpdatedState(onTransformDragCommit)
    val currentOnDragCancel by rememberUpdatedState(onTransformDragCancel)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportPixelSize = it }
            .background(Color.Black)
            .then(if (currentCanTogglePlay) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val touchSlop = viewConfiguration.touchSlop
                    val startPos = down.position
                    val dragSegId = currentActiveSegmentId
                    val startOffsetX = currentTransform.offsetX
                    val startOffsetY = currentTransform.offsetY
                    var dragging = false
                    var committed = false
                    var lastOffsetX = startOffsetX
                    var lastOffsetY = startOffsetY
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (dragging && dragSegId != null) {
                                    committed = true
                                    currentOnDragCommit?.invoke(dragSegId, lastOffsetX, lastOffsetY)
                                } else if (!change.isConsumed && currentCanTogglePlay) {
                                    currentOnTogglePlay?.invoke()
                                }
                                break
                            }
                            if (currentCanDragTransform && dragSegId != null) {
                                val totalDx = change.position.x - startPos.x
                                val totalDy = change.position.y - startPos.y
                                if (!dragging && kotlin.math.hypot(totalDx.toDouble(), totalDy.toDouble()) >= touchSlop) {
                                    dragging = true
                                }
                                if (dragging) {
                                    change.consume()
                                    val canvasRect = computePreviewVideoContentRect(
                                        size.width.toFloat(),
                                        size.height.toFloat(),
                                        currentContentSize.width,
                                        currentContentSize.height,
                                    )
                                    val cw = canvasRect.width.coerceAtLeast(1f)
                                    val ch = canvasRect.height.coerceAtLeast(1f)
                                    lastOffsetX = (startOffsetX + totalDx / cw).coerceIn(-1f, 1f)
                                    lastOffsetY = (startOffsetY + totalDy / ch).coerceIn(-1f, 1f)
                                    currentOnDragPreview?.invoke(dragSegId, lastOffsetX, lastOffsetY)
                                }
                            }
                        }
                    } finally {
                        if (dragging && !committed && dragSegId != null) {
                            currentOnDragCancel?.invoke(dragSegId)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            hasFrame -> Canvas(modifier = Modifier.fillMaxSize()) {
                val t = latestVideoTransformProvider?.invoke()?.let(::sanitizeClipTransform) ?: cleanTransform
                val sf = skiaFrameState?.value
                if (sf != null) {
                    if (sf.width <= 0 || sf.height <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
                    val canvasRect = if (lockCanvasAspect) {
                        computePreviewVideoContentRect(size.width, size.height, contentSize.width, contentSize.height)
                    } else {
                        computePreviewVideoContentRect(size.width, size.height, sf.width, sf.height)
                    }
                    clipRect(canvasRect.left, canvasRect.top, canvasRect.right, canvasRect.bottom) {
                        val trNow = activeTransition
                        val outFrame = latchedOutgoingRef?.takeIf {
                            trNow != null && trNow.type.xfadeName != null &&
                                trNow.progress >= 0.5f && latchedOutgoingSegId == trNow.fromSegmentId &&
                                it !== sf
                        }
                        val q = if (trNow != null && trNow.progress >= 0.5f) ((trNow.progress - 0.5f) * 2f).coerceIn(0f, 1f) else 0f
                        val slideInOffsetX = if (outFrame != null && trNow?.type == ClipTransitionType.SLIDE_LEFT) (1f - q) * canvasRect.width else 0f
                        val native = drawContext.canvas.nativeCanvas
                        val savedIn = native.save()
                        try {
                            if (slideInOffsetX != 0f) native.translate(slideInOffsetX, 0f)
                            if (t.backgroundMode == ClipBackgroundMode.BLUR && skiaBlurFilter != null) {
                                val coverRect = computePreviewVideoCoverRect(canvasRect.width, canvasRect.height, sf.width, sf.height)
                                drawManagedSkiaFrame(
                                    frame = sf,
                                    dstLeft = canvasRect.left + coverRect.left,
                                    dstTop = canvasRect.top + coverRect.top,
                                    dstWidth = coverRect.width,
                                    dstHeight = coverRect.height,
                                    colorFilter = skiaColorFilter,
                                    imageFilter = skiaBlurFilter,
                                    alpha = 1f,
                                )
                            }
                            if (t.isDefault) {
                                val fitRect = computePreviewVideoContentRect(canvasRect.width, canvasRect.height, sf.width, sf.height)
                                drawManagedSkiaFrame(
                                    frame = sf,
                                    dstLeft = canvasRect.left + fitRect.left,
                                    dstTop = canvasRect.top + fitRect.top,
                                    dstWidth = fitRect.width,
                                    dstHeight = fitRect.height,
                                    colorFilter = skiaColorFilter,
                                    imageFilter = effectiveSkiaImageFilter,
                                    alpha = 1f,
                                )
                            } else {
                                val fitRect = computePreviewVideoContentRect(canvasRect.width, canvasRect.height, sf.width, sf.height)
                                val cx = (canvasRect.left + canvasRect.width / 2f) + t.offsetX * canvasRect.width
                                val cy = (canvasRect.top + canvasRect.height / 2f) + t.offsetY * canvasRect.height
                                val saved = native.save()
                                try {
                                    native.translate(cx, cy)
                                    if (kotlin.math.abs(t.rotationDeg) >= 0.01f) {
                                        native.rotate(t.rotationDeg)
                                    }
                                    native.scale(
                                        t.scale * if (t.flipH) -1f else 1f,
                                        t.scale * if (t.flipV) -1f else 1f,
                                    )
                                    drawManagedSkiaFrame(
                                        frame = sf,
                                        dstLeft = -fitRect.width / 2f,
                                        dstTop = -fitRect.height / 2f,
                                        dstWidth = fitRect.width,
                                        dstHeight = fitRect.height,
                                        colorFilter = skiaColorFilter,
                                        imageFilter = effectiveSkiaImageFilter,
                                        alpha = t.opacity,
                                    )
                                } finally {
                                    native.restoreToCount(saved)
                                }
                            }
                        } finally {
                            native.restoreToCount(savedIn)
                        }

                        if (outFrame != null && trNow != null && q < 0.999f) {
                            val outFit = computePreviewVideoContentRect(canvasRect.width, canvasRect.height, outFrame.width, outFrame.height)
                            val savedOut = native.save()
                            try {
                                val outAlpha = when (trNow.type) {
                                    ClipTransitionType.DISSOLVE -> (1f - q).coerceIn(0f, 1f)
                                    else -> 1f
                                }
                                when (trNow.type) {
                                    ClipTransitionType.WIPE_LEFT -> {
                                        val keepW = canvasRect.width * (1f - q)
                                        native.clipRect(org.jetbrains.skia.Rect.makeXYWH(canvasRect.left, canvasRect.top, keepW, canvasRect.height))
                                    }
                                    ClipTransitionType.SLIDE_LEFT -> {
                                        native.translate(-q * canvasRect.width, 0f)
                                    }
                                    ClipTransitionType.CIRCLE_OPEN -> {
                                        val cx = canvasRect.left + canvasRect.width / 2f
                                        val cy = canvasRect.top + canvasRect.height / 2f
                                        val maxR = kotlin.math.hypot((canvasRect.width / 2f).toDouble(), (canvasRect.height / 2f).toDouble()).toFloat()
                                        val r = (q * maxR).coerceAtLeast(1f)
                                        val path = SkiaPath().addCircle(cx, cy, r)
                                        try {
                                            native.clipPath(path, ClipMode.DIFFERENCE, true)
                                        } finally {
                                            path.close()
                                        }
                                    }
                                    else -> Unit
                                }
                                drawManagedSkiaFrame(
                                    frame = outFrame,
                                    dstLeft = canvasRect.left + outFit.left,
                                    dstTop = canvasRect.top + outFit.top,
                                    dstWidth = outFit.width,
                                    dstHeight = outFit.height,
                                    alpha = outAlpha,
                                )
                            } finally {
                                native.restoreToCount(savedOut)
                            }
                        }
                    }
                    return@Canvas
                }
                val bmp = frameState.value ?: return@Canvas
                if (bmp.width <= 0 || bmp.height <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
                val canvasRect = if (lockCanvasAspect) {
                    computePreviewVideoContentRect(size.width, size.height, contentSize.width, contentSize.height)
                } else {
                    computePreviewVideoContentRect(size.width, size.height, bmp.width, bmp.height)
                }
                val fitRect = computePreviewVideoContentRect(canvasRect.width, canvasRect.height, bmp.width, bmp.height)
                clipRect(canvasRect.left, canvasRect.top, canvasRect.right, canvasRect.bottom) {
                    val native = drawContext.canvas.nativeCanvas
                    val saved = native.save()
                    try {
                        if (!t.isDefault) {
                            native.translate(
                                (canvasRect.left + canvasRect.width / 2f) + t.offsetX * canvasRect.width,
                                (canvasRect.top + canvasRect.height / 2f) + t.offsetY * canvasRect.height,
                            )
                            if (kotlin.math.abs(t.rotationDeg) >= 0.01f) native.rotate(t.rotationDeg)
                            native.scale(
                                t.scale * if (t.flipH) -1f else 1f,
                                t.scale * if (t.flipV) -1f else 1f,
                            )
                            drawImage(
                                image = bmp,
                                dstOffset = IntOffset((-fitRect.width / 2f).roundToInt(), (-fitRect.height / 2f).roundToInt()),
                                dstSize = IntSize(
                                    fitRect.width.roundToInt().coerceAtLeast(1),
                                    fitRect.height.roundToInt().coerceAtLeast(1),
                                ),
                                alpha = t.opacity.coerceIn(0f, 1f),
                                colorFilter = composeColorFilter,
                                filterQuality = FilterQuality.Low,
                            )
                        } else {
                            drawImage(
                                image = bmp,
                                dstOffset = IntOffset((canvasRect.left + fitRect.left).roundToInt(), (canvasRect.top + fitRect.top).roundToInt()),
                                dstSize = IntSize(
                                    fitRect.width.roundToInt().coerceAtLeast(1),
                                    fitRect.height.roundToInt().coerceAtLeast(1),
                                ),
                                colorFilter = composeColorFilter,
                                filterQuality = FilterQuality.Low,
                            )
                        }
                    } finally {
                        native.restoreToCount(saved)
                    }
                }
            }
            hasContent -> Text(
                text = tr("解码中…"),
                color = onVideoInk,
                fontSize = 12.sp,
            )
            else -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.28f),
                    modifier = Modifier.size(30.dp),
                )
                Text(
                    text = tr("加一段素材就能在这里预览"),
                    color = onVideoInk,
                    fontSize = 12.sp,
                )
            }
        }

        if (videoFadeAlpha > 0.001f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = videoFadeAlpha.coerceIn(0f, 1f))),
            )
        }

        val trVeil = activeTransition
        if (trVeil != null && (trVeil.type == ClipTransitionType.FADE_BLACK || trVeil.type == ClipTransitionType.FADE_WHITE)) {
            val veilAlpha = if (trVeil.progress <= 0.5f) trVeil.progress * 2f else (1f - trVeil.progress) * 2f
            if (veilAlpha > 0.001f) {
                val veilColor = if (trVeil.type == ClipTransitionType.FADE_WHITE) Color.White else Color.Black
                Canvas(modifier = Modifier.matchParentSize()) {
                    val rect = computePreviewVideoContentRect(size.width, size.height, contentSize.width, contentSize.height)
                    drawRect(
                        color = veilColor.copy(alpha = veilAlpha.coerceIn(0f, 1f)),
                        topLeft = Offset(rect.left, rect.top),
                        size = Size(rect.width, rect.height),
                    )
                }
            }
        }

        if (pipOverlays.isNotEmpty() && !activeChatAdjusting && !activeSuperChatAdjusting) {
            PreviewPipOverlayLayer(
                overlays = pipOverlays,
                selectedId = selectedPipOverlayId,
                playheadMsProvider = playheadMsProvider,
                contentWidth = contentSize.width,
                contentHeight = contentSize.height,
                resolveMaterial = resolveOverlayMaterial,
                onSelect = onSelectPipOverlay,
                onMovePosition = onMovePipOverlayPosition,
            )
        }

        if (showDanmaku && (danmakuItems.isNotEmpty() || activeChatAdjusting || activeSuperChatAdjusting)) {
            PreviewDanmakuOverlay(
                items = danmakuItems,
                playheadMsProvider = playheadMsProvider,
                style = danmakuStyle,
                contentWidth = contentSize.width,
                contentHeight = contentSize.height,
                emoteBitmaps = danmakuEmoteBitmaps,
                avatarBitmaps = danmakuAvatarBitmaps,
                showSampleWhenEmpty = activeChatAdjusting,
                showSampleSuperChat = activeSuperChatAdjusting,
                modifier = Modifier.testTag("preview_danmaku_overlay"),
            )
        }

        if (showSubtitles) {
            PreviewSubtitleLayer(
                subtitleCues = subtitleCues,
                playheadMsProvider = playheadMsProvider,
                subtitleStyle = subtitleStyle,
                frameWidth = contentSize.width,
                frameHeight = contentSize.height,
                subtitleAdjusting = subtitleAdjusting && !activeChatAdjusting && !activeSuperChatAdjusting,
                onSubtitlePositionChange = onSubtitlePositionChange,
                modifier = Modifier.testTag("preview_subtitle_overlay"),
            )
        }

        if (textOverlays.isNotEmpty() && !activeChatAdjusting && !activeSuperChatAdjusting) {
            PreviewTextOverlayLayer(
                overlays = textOverlays,
                selectedId = selectedTextOverlayId,
                playheadMsProvider = playheadMsProvider,
                contentWidth = contentSize.width,
                contentHeight = contentSize.height,
                onSelect = onSelectTextOverlay,
                onMovePosition = onMoveTextOverlayPosition,
            )
        }

        if (activeChatAdjusting) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds()) {
                val containerW = constraints.maxWidth.toFloat()
                val containerH = constraints.maxHeight.toFloat()
                if (containerW > 1f && containerH > 1f) {
                    val contentRect = computePreviewVideoContentRect(
                        containerWidth = containerW,
                        containerHeight = containerH,
                        contentWidth = contentSize.width,
                        contentHeight = contentSize.height,
                    )
                    DanmakuChatAdjustOverlay(
                        viewportRect = androidx.compose.ui.geometry.Rect(
                            contentRect.left,
                            contentRect.top,
                            contentRect.right,
                            contentRect.bottom,
                        ),
                        style = danmakuStyle,
                        onStylePreview = { onChatStylePreview?.invoke(it) },
                        onStyleCommit = { onChatStyleCommit?.invoke(it) },
                        onReset = { onChatAdjustReset?.invoke() },
                        onDone = onChatAdjustDone,
                    )
                }
            }
        }

        if (activeSuperChatAdjusting) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds()) {
                val containerW = constraints.maxWidth.toFloat()
                val containerH = constraints.maxHeight.toFloat()
                if (containerW > 1f && containerH > 1f) {
                    val contentRect = computePreviewVideoContentRect(
                        containerWidth = containerW,
                        containerHeight = containerH,
                        contentWidth = contentSize.width,
                        contentHeight = contentSize.height,
                    )
                    com.liverec.desktop.ui.components.SuperChatAdjustOverlay(
                        viewportRect = androidx.compose.ui.geometry.Rect(
                            contentRect.left,
                            contentRect.top,
                            contentRect.right,
                            contentRect.bottom,
                        ),
                        style = danmakuStyle,
                        onStylePreview = { onSuperChatStylePreview?.invoke(it) },
                        onStyleCommit = { onSuperChatStyleCommit?.invoke(it) },
                        onReset = { onSuperChatAdjustReset?.invoke() },
                        onDone = onSuperChatAdjustDone,
                    )
                }
            }
        }

        if (currentSliceDisabled) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .border(0.6.dp, Color.White.copy(alpha = 0.16f), EditorDimens.RadiusControl)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = tr("当前片段已隐藏，导出时将自动跳过"),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        if (kotlin.math.abs(shuttleSpeed) > 0.05f) {
            val absMag = kotlin.math.abs(shuttleSpeed)
            val magText = if (absMag < 0.95f) {
                String.format(java.util.Locale.US, "%.1f", absMag)
            } else {
                absMag.roundToInt().coerceAtLeast(1).toString()
            }
            val badgeText = if (shuttleSpeed > 0f) "▶▶ ${magText}×" else "◀◀ -${magText}×"
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(Color.Black.copy(alpha = 0.80f))
                    .border(0.6.dp, EditorColors.Accent.copy(alpha = 0.50f), EditorDimens.RadiusControl)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = badgeText,
                    color = if (EditorColors.isDark) EditorColors.Accent else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TabularNumberStyle,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 剪辑预览 1:1 等比弹幕与 SC 叠加层：
 * 严格裁剪在 `ContentScale.Fit` 视频内容矩形 `(dx, dy, dw, dh)` 内，
 * 字号、轨高、顶距、描边、轨道数、滚动耗时、透明度与 SC 尺寸全部共用 [DanmakuLayout] 统一公式。
 */
@Composable
private fun PreviewDanmakuOverlay(
    items: List<DanmakuItem>,
    playheadMsProvider: () -> Long,
    style: DanmakuStyleConfig,
    contentWidth: Int,
    contentHeight: Int,
    emoteBitmaps: Map<String, ImageBitmap>,
    avatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    showSampleWhenEmpty: Boolean = false,
    showSampleSuperChat: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val safeStyle = remember(style) { style.sanitized() }
    val isChatStream = safeStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
    val hasChatGifts = remember(items, isChatStream, safeStyle.chatShowGifts) {
        isChatStream && safeStyle.chatShowGifts && items.any { DanmakuChatLayout.isGiftOrMemberEvent(it) }
    }
    if (!safeStyle.showNormal && !safeStyle.showSuperChat && !hasChatGifts && !showSampleWhenEmpty && !showSampleSuperChat) return

    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        if (containerW <= 0f || containerH <= 0f) return@BoxWithConstraints

        val metrics = remember(containerW, containerH, contentWidth, contentHeight, safeStyle) {
            computePreviewDanmakuMetrics(
                containerWidth = containerW,
                containerHeight = containerH,
                contentWidth = contentWidth,
                contentHeight = contentHeight,
                style = safeStyle,
            )
        }
        val rect = metrics.rect
        if (rect.width <= 1f || rect.height <= 1f) return@BoxWithConstraints
        val shiftedPlayheadProvider = remember(playheadMsProvider, safeStyle.offsetMillis) {
            if (safeStyle.offsetMillis == 0L) playheadMsProvider
            else ({ playheadMsProvider() - safeStyle.offsetMillis })
        }

        if (isChatStream) {
            DanmakuChatOverlay(
                items = items,
                playheadMsProvider = shiftedPlayheadProvider,
                viewportRect = androidx.compose.ui.geometry.Rect(rect.left, rect.top, rect.right, rect.bottom),
                style = safeStyle,
                emoteBitmaps = emoteBitmaps,
                avatarBitmaps = avatarBitmaps,
                includeGifts = true,
                showSampleWhenEmpty = showSampleWhenEmpty,
            )
        } else if (safeStyle.showNormal) {
            PreviewScrollingDanmakuLayer(
                items = items,
                playheadMsProvider = shiftedPlayheadProvider,
                metrics = metrics,
                emoteBitmaps = emoteBitmaps,
            )
        }

        if (safeStyle.showSuperChat || showSampleSuperChat) {
            PreviewSuperChatLayer(
                items = items,
                playheadMsProvider = shiftedPlayheadProvider,
                metrics = metrics,
                showSampleWhenEmpty = showSampleSuperChat,
            )
        }
    }
}

/** 后台线程快速估算弹幕排轨宽度（不触碰主线程 TextMeasurer / AWT 字体锁），区分宽/窄拉丁字符与代理对表情并留余量防止重叠或左缘提前截断。 */
private fun estimatePreviewDanmakuWidth(text: String, fontSizePx: Float): Float {
    if (text.isEmpty() || !fontSizePx.isFinite() || fontSizePx <= 0f) return 0f
    var units = 0f
    var i = 0
    val len = text.length
    while (i < len) {
        val ch = text[i]
        units += when {
            Character.isHighSurrogate(ch) -> {
                if (i + 1 < len && Character.isLowSurrogate(text[i + 1])) i++
                1.20f
            }
            ch == ' ' || ch == '.' || ch == ',' || ch == ':' || ch == ';' || ch == '!' ||
                ch == '|' || ch == '\'' || ch == '`' -> 0.34f
            ch == 'i' || ch == 'j' || ch == 'l' || ch == 'f' || ch == 't' || ch == 'r' ||
                ch == 'I' || ch == 'J' -> 0.36f
            ch == 'W' || ch == 'M' -> 0.98f
            ch == '@' || ch == '%' -> 0.92f
            ch == 'w' || ch == 'm' -> 0.82f
            ch == 'D' || ch == 'G' || ch == 'H' || ch == 'N' || ch == 'O' || ch == 'Q' || ch == 'U' -> 0.78f
            ch == 'F' || ch == 'L' || ch == 'T' -> 0.58f
            ch in 'A'..'Z' -> 0.70f
            ch in 'a'..'z' || ch in '0'..'9' -> 0.58f
            ch == '&' || ch == '#' || ch == '$' || ch == '+' || ch == '=' || ch == '~' ||
                ch == '^' || ch == '<' || ch == '>' || ch == '_' -> 0.72f
            ch.code in 0x21..0x7E -> 0.58f
            ch.code >= 0x2E80 -> 1.02f
            ch.code in 0x2000..0x27BF -> 0.95f
            else -> 0.78f
        }
        i++
    }
    return (units * fontSizePx * 1.04f).coerceAtLeast(fontSizePx * 0.5f)
}

private const val MAX_VISIBLE_LAYOUT_CACHE = 512

private data class PreparedPreviewTrack(
    val track: DanmakuTrack,
    val source: List<DanmakuItem>,
    val travelMillis: Long,
)

@Composable
private fun PreviewScrollingDanmakuLayer(
    items: List<DanmakuItem>,
    playheadMsProvider: () -> Long,
    metrics: PreviewDanmakuMetrics,
    emoteBitmaps: Map<String, ImageBitmap>,
) {
    val scrolling = remember(items) {
        items.filter { it.kind != DanmakuKind.SUPER_CHAT && it.text.isNotEmpty() && !it.isGiftBannerEvent() }
    }
    if (scrolling.isEmpty()) return

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val fontSp = with(density) { metrics.fontSizePx.toSp() }
    val textStyle = remember(fontSp) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = fontSp,
            fontWeight = FontWeight.Medium,
        )
    }
    val sampleLineHeight = remember(textStyle, textMeasurer, metrics.fontSizePx) {
        textMeasurer.measure("汉", textStyle).size.height.toFloat().coerceAtLeast(metrics.fontSizePx)
    }
    val layoutCache = remember(textStyle, density) {
        object : LinkedHashMap<String, TextLayoutResult>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                size > MAX_VISIBLE_LAYOUT_CACHE
        }
    }
    val outlineStroke = remember(metrics.outlineWidthPx) {
        Stroke(width = metrics.outlineWidthPx * 2f)
    }

    var prepared by remember { mutableStateOf<PreparedPreviewTrack?>(null) }
    val widthBucket = metrics.rect.width.roundToInt()
    val fontBucket = metrics.fontSizePx.roundToInt()
    val laneHeightBucket = metrics.laneHeightPx.roundToInt()
    LaunchedEffect(
        scrolling,
        metrics.laneCount,
        widthBucket,
        fontBucket,
        laneHeightBucket,
        metrics.travelMillis,
        emoteBitmaps,
    ) {
        if (metrics.laneCount <= 0 || metrics.rect.width <= 1f) {
            prepared = null
            return@LaunchedEffect
        }
        // 首次构建或弹幕列表变化（切换过滤条件/编辑时间线）时立即重建，期间沿用旧轨道避免清屏 1–2 帧；
        // 仅窗口缩放或拖动样式滑块时防抖 80ms，避免后台频繁重建轨道。
        val existing = prepared
        if (existing != null) {
            delay(80L)
        }
        val fontPx = metrics.fontSizePx
        val laneCount = metrics.laneCount
        val viewWidthPx = metrics.rect.width
        val laneHeightPx = metrics.laneHeightPx
        val travelMillis = metrics.travelMillis
        val emotesSnapshot = emoteBitmaps
        val built = withContext(Dispatchers.Default) {
            DanmakuTrack.build(
                source = scrolling,
                laneCount = laneCount,
                viewWidthPx = viewWidthPx,
                textSizePx = fontPx,
                measure = { text -> estimatePreviewDanmakuWidth(text, fontPx) },
                emoteAspects = EmoteImages.aspectsOfBitmaps(emotesSnapshot),
                laneHeightPx = laneHeightPx,
                travelMillis = travelMillis,
            )
        }
        prepared = PreparedPreviewTrack(
            track = built,
            source = scrolling,
            travelMillis = travelMillis,
        )
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val snapshot = prepared ?: return@Canvas
        val track = snapshot.track
        val nowMillis = playheadMsProvider()
        val rect = metrics.rect
        val travel = snapshot.travelMillis
        val fromMillis = nowMillis - travel
        val fillAlpha = metrics.fillAlpha.coerceIn(0f, 1f)
        val outlineColor = Color.Black.copy(alpha = metrics.outlineAlpha.coerceIn(0f, 1f))
        val maxLanes = metrics.laneCount

        clipRect(rect.left, rect.top, rect.right, rect.bottom) {
            track.forEachVisible(fromMillis, nowMillis) { i ->
                val lane = track.laneAt(i)
                val laneSpan = track.laneSpanAt(i)
                if (lane < 0 || lane + laneSpan > maxLanes) return@forEachVisible
                val x = track.xAt(i, nowMillis, rect.left, rect.width)
                val y = rect.top + metrics.topMarginPx + lane * metrics.laneHeightPx
                val bandHeight = laneSpan * metrics.laneHeightPx
                val itemColor = Color(DanmakuExport.rgbFor(track.items[i].kind) or (0xFF shl 24))
                    .copy(alpha = fillAlpha)
                val textY = y + DanmakuTrack.centeredOffsetInBand(bandHeight, sampleLineHeight)
                var segX = x
                val segCount = track.segmentCountAt(i)
                for (s in 0 until segCount) {
                    when (val seg = track.segmentAt(i, s)) {
                        is Segment.Text -> {
                            val layout = layoutCache.getOrPut(seg.text) {
                                textMeasurer.measure(seg.text, textStyle)
                            }
                            drawText(
                                textLayoutResult = layout,
                                topLeft = Offset(segX, textY),
                                color = outlineColor,
                                drawStyle = outlineStroke,
                            )
                            drawText(
                                textLayoutResult = layout,
                                topLeft = Offset(segX, textY),
                                color = itemColor,
                            )
                            segX += layout.size.width.toFloat()
                        }
                        is Segment.Emote -> {
                            val bmp = emoteBitmaps[seg.url]
                            if (bmp != null) {
                                val emoteTopF = y + DanmakuTrack.centeredOffsetInBand(bandHeight, seg.height)
                                val w = seg.width.roundToInt().coerceAtLeast(1)
                                val h = seg.height.roundToInt().coerceAtLeast(1)
                                val quality = if (bmp.width > w * 2f || bmp.height > h * 2f) {
                                    FilterQuality.Medium
                                } else {
                                    FilterQuality.High
                                }
                                drawImage(
                                    image = bmp,
                                    dstOffset = IntOffset(segX.roundToInt(), emoteTopF.roundToInt()),
                                    dstSize = IntSize(w, h),
                                    alpha = fillAlpha,
                                    filterQuality = quality,
                                )
                                segX += seg.width
                            } else {
                                val fallbackLayout = layoutCache.getOrPut(seg.fallbackText) {
                                    textMeasurer.measure(seg.fallbackText, textStyle)
                                }
                                drawText(
                                    textLayoutResult = fallbackLayout,
                                    topLeft = Offset(segX, textY),
                                    color = outlineColor,
                                    drawStyle = outlineStroke,
                                )
                                drawText(
                                    textLayoutResult = fallbackLayout,
                                    topLeft = Offset(segX, textY),
                                    color = itemColor,
                                )
                                segX += fallbackLayout.size.width.toFloat()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewSuperChatLayer(
    items: List<DanmakuItem>,
    playheadMsProvider: () -> Long,
    metrics: PreviewDanmakuMetrics,
    showSampleWhenEmpty: Boolean = false,
) {
    val scItems = remember(items) {
        items.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() }.sortedBy { it.atMillis }
    }
    if (scItems.isEmpty() && !showSampleWhenEmpty) return

    val currentPlayheadProvider by rememberUpdatedState(playheadMsProvider)
    val realActiveSCs by remember(scItems) {
        derivedStateOf {
            val quantizedMs = (currentPlayheadProvider() / 250L) * 250L
            SuperChatLogic.activeSuperChats(scItems, quantizedMs, maxCount = 3)
        }
    }
    val sampleUser = tr("示例观众")
    val sampleText = tr("拖动即可调整醒目留言 SC 显示位置")
    val activeSCs = if (realActiveSCs.isNotEmpty()) {
        realActiveSCs
    } else if (showSampleWhenEmpty) {
        remember(sampleUser, sampleText) {
            com.liverec.desktop.ui.player.samplePreviewSuperChats(sampleUser, sampleText)
        }
    } else {
        emptyList()
    }
    if (activeSCs.isEmpty()) return

    val density = LocalDensity.current
    val rect = metrics.rect
    val sc = metrics.superChat
    val innerW = rect.width.roundToInt().coerceAtLeast(1)
    val innerH = rect.height.roundToInt().coerceAtLeast(1)
    val rectWidthDp = with(density) { innerW.toDp() }
    val rectHeightDp = with(density) { innerH.toDp() }
    val cardWidthPx = sc.cardWidth.roundToInt().coerceAtLeast(1)
    val maxOffsetX = (innerW - cardWidthPx).coerceAtLeast(0)
    val offsetX = sc.xLeft.roundToInt().coerceIn(0, maxOffsetX)
    var stackHeightPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(width = rectWidthDp, height = rectHeightDp)
            .clipToBounds(),
    ) {
        val maxStackOffsetY = (innerH - stackHeightPx).coerceAtLeast(0)
        val stackModifier = if (sc.stackDownwards) {
            val offsetY = sc.topMargin.roundToInt().coerceIn(0, maxStackOffsetY)
            Modifier
                .align(Alignment.TopStart)
                .onSizeChanged { stackHeightPx = it.height }
                .offset { IntOffset(offsetX, offsetY) }
        } else {
            val bottomOffset = sc.bottomMargin.roundToInt().coerceIn(0, maxStackOffsetY)
            Modifier
                .align(Alignment.BottomStart)
                .onSizeChanged { stackHeightPx = it.height }
                .offset { IntOffset(offsetX, -bottomOffset) }
        }
        WebSuperChatStack(
            activeSCs = activeSCs,
            metrics = sc,
            opacity = metrics.fillAlpha,
            modifier = stackModifier,
        )
    }
}

@Composable
private fun PreviewSubtitleLayer(
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue>,
    playheadMsProvider: () -> Long,
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig,
    frameWidth: Int,
    frameHeight: Int,
    subtitleAdjusting: Boolean,
    onSubtitlePositionChange: ((Float, Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val track = remember(subtitleCues) { SubtitleTrack(subtitleCues) }
    val currentPlayheadProvider by rememberUpdatedState(playheadMsProvider)
    val cleanSubStyle = remember(subtitleStyle) { subtitleStyle.sanitized() }
    val useSkiaFancyKaraoke = !subtitleAdjusting &&
        com.liverec.desktop.editing.KaraokeSubtitleStreamSession.shouldUseSkiaSubtitleStream(cleanSubStyle)
    if (useSkiaFancyKaraoke) {
        Canvas(modifier = modifier) {
            if (size.width <= 1f || size.height <= 1f) return@Canvas
            val nowMs = currentPlayheadProvider()
            val cue = track.at(nowMs) ?: return@Canvas
            val contentRect = computePreviewVideoContentRect(size.width, size.height, frameWidth, frameHeight)
            if (contentRect.width <= 4f || contentRect.height <= 4f) return@Canvas
            val span = (cue.endMillis - cue.startMillis).coerceAtLeast(1L)
            val progress = ((nowMs - cue.startMillis).toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f)
            val fontSizePx = (contentRect.height * (cleanSubStyle.fontSizeSp.toFloat() / 360f)).coerceIn(12f, 84f)
            val native = drawContext.canvas.nativeCanvas
            val saved = native.save()
            try {
                native.translate(contentRect.left, contentRect.top)
                com.liverec.desktop.editing.FancyTextSkiaRenderer.renderKaraokeSubtitleToCanvas(
                    canvas = native,
                    cueText = cue.source,
                    translationText = cue.translation,
                    progress = progress,
                    mode = com.liverec.desktop.editing.KaraokeMode.fromKey(cleanSubStyle.karaokeMode),
                    preset = com.liverec.desktop.editing.FancyTextPreset.fromId(cleanSubStyle.fancyPresetId),
                    fontSizePx = fontSizePx,
                    primaryColorArgb = cleanSubStyle.textColorArgb.toInt(),
                    highlightColorArgb = cleanSubStyle.highlightColorArgb.toInt(),
                    bgAlpha = (cleanSubStyle.bgOpacityPercent / 100f).coerceIn(0f, 1f),
                    canvasWidth = contentRect.width.roundToInt().coerceAtLeast(2),
                    canvasHeight = contentRect.height.roundToInt().coerceAtLeast(2),
                    yAnchorFraction = (cleanSubStyle.posYPercent / 100f).coerceIn(0.08f, 0.94f),
                )
            } finally {
                native.restoreToCount(saved)
            }
        }
        return
    }
    val activeCue by remember(track) {
        derivedStateOf { track.at(currentPlayheadProvider()) }
    }
    val activeCueList = remember(activeCue) { activeCue?.let(::listOf).orEmpty() }
    com.liverec.desktop.ui.components.SubtitleOverlay(
        cues = activeCueList,
        positionMillis = activeCue?.startMillis ?: 0L,
        modifier = modifier,
        bottomInset = 12,
        style = subtitleStyle,
        videoWidth = frameWidth,
        videoHeight = frameHeight,
        adjusting = subtitleAdjusting,
        onPositionChange = if (subtitleAdjusting) onSubtitlePositionChange else null,
    )
}

@Composable
private fun PreviewPanelShell(
    playing: Boolean,
    label: String,
    playheadMsProvider: () -> Long,
    totalMs: Long,
    hasContent: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    danmakuStyle: DanmakuStyleConfig,
    danmakuFilter: DanmakuFilterConfig,
    onDanmakuStyleChange: ((DanmakuStyleConfig) -> Unit)?,
    onDanmakuFilterChange: ((DanmakuFilterConfig) -> Unit)?,
    onDanmakuTextEditingChange: (Boolean) -> Unit,
    danmakuPopoverExpanded: Boolean?,
    onDanmakuPopoverExpandedChange: ((Boolean) -> Unit)?,
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    lockCanvasAspect: Boolean = false,
    canvasWidth: Int = 1920,
    canvasHeight: Int = 1080,
    modifier: Modifier,
    videoViewport: @Composable () -> Unit,
) {
    var internalPopoverOpen by remember { mutableStateOf(false) }
    val popoverOpen = danmakuPopoverExpanded ?: internalPopoverOpen
    val setPopoverOpen: (Boolean) -> Unit = { next ->
        internalPopoverOpen = next
        onDanmakuPopoverExpandedChange?.invoke(next)
    }

    Surface(
        color = EditorColors.Panel,
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxHeight < 270.dp
            val viewportPad = if (compact) 4.dp else 6.dp
            val playBtnSize = if (compact) 28.dp else 30.dp
            val playIconSize = if (compact) 16.dp else 18.dp
            val transportHeight = if (compact) 38.dp else 40.dp
            val showDanmakuSettings = onDanmakuStyleChange != null || onDanmakuFilterChange != null
            val wideTransport = maxWidth >= 360.dp
            val showInlineLabel = label.isNotBlank() && maxWidth >= 300.dp

            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(start = viewportPad, end = viewportPad, top = viewportPad, bottom = if (totalMs > 0L) 2.dp else viewportPad),
                    contentAlignment = Alignment.Center,
                ) {
                    if (lockCanvasAspect && canvasWidth > 0 && canvasHeight > 0) {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            val ratio = canvasWidth.toFloat() / canvasHeight.toFloat()
                            val fitByWidth = maxWidth / ratio <= maxHeight
                            val frameMod = if (fitByWidth) {
                                Modifier.width(maxWidth).height((maxWidth / ratio).coerceAtMost(maxHeight))
                            } else {
                                Modifier.width((maxHeight * ratio).coerceAtMost(maxWidth)).height(maxHeight)
                            }
                            Box(modifier = frameMod) {
                                videoViewport()
                            }
                        }
                    } else {
                        videoViewport()
                    }
                }

                if (totalMs > 0L) {
                    PreviewProgressBar(
                        playheadMsProvider = playheadMsProvider,
                        totalMs = totalMs,
                        onSeek = onSeek,
                        onSeekFinished = onSeekFinished,
                        enabled = hasContent && totalMs > 0L,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(EditorColors.Divider),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(transportHeight)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = if (wideTransport) Modifier.weight(1f) else Modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start),
                    ) {
                        PreviewCurrentTimecode(playheadMsProvider = playheadMsProvider)
                        Text(
                            text = "/",
                            color = EditorColors.TextTertiary,
                            fontSize = 11.5.sp,
                            style = TabularNumberStyle,
                        )
                        Text(
                            text = timecode(totalMs),
                            color = EditorColors.TextTertiary,
                            fontSize = 12.sp,
                            style = TabularNumberStyle,
                            maxLines = 1,
                        )
                    }

                    if (!wideTransport) {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    AppTooltip(text = if (playing) tr("暂停预览 (Space)") else tr("播放预览 (Space)")) {
                        val playInteraction = remember { MutableInteractionSource() }
                        val playHovered by playInteraction.collectIsHoveredAsState()
                        Box(
                            modifier = Modifier
                                .size(playBtnSize)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !hasContent -> EditorColors.Raised
                                        playHovered -> EditorColors.TextPrimary.copy(alpha = 0.86f)
                                        else -> EditorColors.TextPrimary
                                    },
                                )
                                .hoverable(playInteraction)
                                .pointerHoverIcon(if (hasContent) PointerIcon.Hand else PointerIcon.Default)
                                .clickable(
                                    interactionSource = playInteraction,
                                    indication = null,
                                    enabled = hasContent,
                                    role = Role.Button,
                                    onClick = onTogglePlay,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playing) tr("暂停") else tr("播放"),
                                tint = if (hasContent) EditorColors.Panel else EditorColors.TextTertiary,
                                modifier = Modifier.size(playIconSize),
                            )
                        }
                    }

                    if (wideTransport || showDanmakuSettings) {
                        Row(
                            modifier = if (wideTransport) Modifier.weight(1f) else Modifier,
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        ) {
                            if (wideTransport && showInlineLabel) {
                                Text(
                                    text = label,
                                    color = EditorColors.TextTertiary,
                                    fontSize = 11.sp,
                                    style = TabularNumberStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            if (showDanmakuSettings) {
                                Box {
                                    PreviewDanmakuSettingsButton(
                                        active = popoverOpen,
                                        compact = compact,
                                        onClick = { setPopoverOpen(!popoverOpen) },
                                    )
                                    DanmakuControlPopover(
                                        expanded = popoverOpen,
                                        onDismissRequest = { setPopoverOpen(false) },
                                        style = danmakuStyle,
                                        filter = danmakuFilter,
                                        onStyleChange = { next -> onDanmakuStyleChange?.invoke(next) },
                                        onFilterChange = { next -> onDanmakuFilterChange?.invoke(next) },
                                        onTextEditingChange = onDanmakuTextEditingChange,
                                        onStartChatAdjust = onStartChatAdjust,
                                        onStartSuperChatAdjust = onStartSuperChatAdjust,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewDanmakuSettingsButton(
    active: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val sizeDp = if (compact) 26.dp else 28.dp
    val bg = when {
        active -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> Color.Transparent
    }
    val ink = when {
        active -> EditorColors.Accent
        hovered -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }

    AppTooltip(tr("弹幕样式与过滤设置")) {
        Box(
            modifier = Modifier
                .size(sizeDp)
                .clip(EditorDimens.RadiusControl)
                .background(bg)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = tr("弹幕样式与过滤设置"),
                tint = ink,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
internal fun PreviewProgressBar(
    playheadMsProvider: () -> Long,
    totalMs: Long,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val latestTotalMs by rememberUpdatedState(totalMs)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestOnSeekFinished by rememberUpdatedState(onSeekFinished)
    val latestPlayheadProvider by rememberUpdatedState(playheadMsProvider)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val active = enabled && (hovered || dragging)
    val trackHeightDpState = animateDpAsState(
        targetValue = if (active) 4.dp else 2.5.dp,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "preview_seek_track",
    )
    val thumbRadiusDpState = animateDpAsState(
        targetValue = if (active) 5.5.dp else 3.5.dp,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "preview_seek_thumb",
    )

    val activeTrackColor = if (enabled) EditorColors.Accent else EditorColors.TextTertiary
    val inactiveTrackColor = EditorColors.Hover
    val thumbHaloColor = EditorColors.Accent.copy(alpha = 0.22f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(20.dp)
            .hoverable(interactionSource, enabled = enabled)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .semantics {
                if (!enabled) {
                    disabled()
                } else {
                    setProgress { targetFrac ->
                        val targetDur = latestTotalMs
                        if (!latestEnabled || targetDur <= 0L) {
                            false
                        } else {
                            val clamped = targetFrac.coerceIn(0f, 1f)
                            latestOnSeek((clamped * targetDur).toLong().coerceIn(0L, targetDur))
                            latestOnSeekFinished()
                            true
                        }
                    }
                }
            }
            .then(
                if (enabled) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!latestEnabled) return@awaitEachGesture
                            val isPrimaryDown = down.type != PointerType.Mouse ||
                                (!currentEvent.buttons.isSecondaryPressed &&
                                    (currentEvent.buttons.isPrimaryPressed || !currentEvent.buttons.areAnyPressed))
                            if (!isPrimaryDown) return@awaitEachGesture
                            val trackPrimaryButton =
                                down.type == PointerType.Mouse && currentEvent.buttons.isPrimaryPressed

                            val dur = latestTotalMs
                            val width = size.width
                            if (dur <= 0L || width <= 0) return@awaitEachGesture

                            fun millisForX(x: Float): Long {
                                val w = size.width.toFloat()
                                val total = latestTotalMs
                                if (!x.isFinite() || w <= 0f || total <= 0L) return 0L
                                return ((x.coerceIn(0f, w) / w) * total).toLong().coerceIn(0L, total)
                            }

                            val pointerId = down.id
                            down.consume()
                            dragging = true
                            var lastSentMs = millisForX(down.position.x)
                            try {
                                latestOnSeek(lastSentMs)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (!latestEnabled) break
                                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                    if (change.isConsumed) break
                                    if (trackPrimaryButton && event.buttons.isSecondaryPressed) break
                                    if (!change.pressed) {
                                        if (latestTotalMs > 0L && size.width > 0) {
                                            val endMs = millisForX(change.position.x)
                                            if (endMs != lastSentMs) {
                                                lastSentMs = endMs
                                                latestOnSeek(endMs)
                                            }
                                        }
                                        change.consume()
                                        break
                                    }
                                    if (trackPrimaryButton && !event.buttons.isPrimaryPressed) break
                                    if (change.position != change.previousPosition) {
                                        if (latestTotalMs > 0L && size.width > 0) {
                                            val nextMs = millisForX(change.position.x)
                                            if (nextMs != lastSentMs) {
                                                lastSentMs = nextMs
                                                latestOnSeek(nextMs)
                                            }
                                        }
                                        change.consume()
                                    }
                                }
                            } finally {
                                dragging = false
                                latestOnSeekFinished()
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .testTag("preview_progress_bar"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val dur = latestTotalMs
            val progressFraction = if (dur > 0L) {
                (latestPlayheadProvider().toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val trackH = trackHeightDpState.value.toPx()
            val cy = size.height / 2f
            val corner = CornerRadius(trackH / 2f, trackH / 2f)

            drawRoundRect(
                color = inactiveTrackColor,
                topLeft = Offset(0f, cy - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = corner,
            )

            val activeW = size.width * progressFraction
            if (activeW > 0f) {
                drawRoundRect(
                    color = activeTrackColor,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(activeW, trackH),
                    cornerRadius = corner,
                )
            }

            val thumbR = thumbRadiusDpState.value.toPx()
            val thumbX = activeW.coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
            if (active) {
                drawCircle(
                    color = thumbHaloColor,
                    radius = thumbR + 3.5.dp.toPx(),
                    center = Offset(thumbX, cy),
                )
            }
            drawCircle(
                color = activeTrackColor,
                radius = thumbR,
                center = Offset(thumbX, cy),
            )
        }
    }
}

@Composable
private fun PreviewCurrentTimecode(playheadMsProvider: () -> Long) {
    val currentProvider by rememberUpdatedState(playheadMsProvider)
    val wholeSeconds by remember {
        derivedStateOf { currentProvider().coerceAtLeast(0L) / 1000L }
    }
    Text(
        text = timecode(wholeSeconds * 1000L),
        color = EditorColors.Accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        style = TabularNumberStyle,
        maxLines = 1,
    )
}

/** `hh:mm:ss`。剪辑页里时间码必须等宽，否则数字跳动时整行会左右抖。 */
internal fun timecode(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
    return String.format(
        Locale.ROOT,
        "%02d:%02d:%02d",
        totalSeconds / 3600,
        (totalSeconds % 3600) / 60,
        totalSeconds % 60,
    )
}

/** 等比覆盖（cover）计算背景模糊层绘制矩形（居中超出裁剪）。 */
internal fun computePreviewVideoCoverRect(
    containerWidth: Float,
    containerHeight: Float,
    contentWidth: Int,
    contentHeight: Int,
): androidx.compose.ui.geometry.Rect {
    if (containerWidth <= 0f || containerHeight <= 0f || contentWidth <= 0 || contentHeight <= 0) {
        return androidx.compose.ui.geometry.Rect.Zero
    }
    val scale = maxOf(containerWidth / contentWidth.toFloat(), containerHeight / contentHeight.toFloat())
    val w = contentWidth.toFloat() * scale
    val h = contentHeight.toFloat() * scale
    val left = (containerWidth - w) / 2f
    val top = (containerHeight - h) / 2f
    return androidx.compose.ui.geometry.Rect(left, top, left + w, top + h)
}

/** 4×5 RGBA 颜色矩阵乘法（`a * b`，Skia `[0, 1]` 归一化空间）。 */
internal fun multiplyColorMatrix4x5(a: FloatArray, b: FloatArray): FloatArray {
    val out = FloatArray(20)
    for (row in 0 until 4) {
        val rOff = row * 5
        for (col in 0 until 4) {
            out[rOff + col] =
                a[rOff + 0] * b[0 + col] +
                a[rOff + 1] * b[5 + col] +
                a[rOff + 2] * b[10 + col] +
                a[rOff + 3] * b[15 + col]
        }
        out[rOff + 4] =
            a[rOff + 0] * b[4] +
            a[rOff + 1] * b[9] +
            a[rOff + 2] * b[14] +
            a[rOff + 3] * b[19] +
            a[rOff + 4]
    }
    return out
}

/**
 * 构建与 `FilmExporter.buildColorAdjustFilterSteps` 对齐的 Skia `[0, 1]` 4×5 颜色矩阵；
 * 仅存在锐化或全部默认时返回 `null`。
 */
internal fun buildSkiaColorMatrix(raw: ClipColorAdjust): FloatArray? {
    val c = sanitizeClipColorAdjust(raw)
    val hasMatrix = kotlin.math.abs(c.brightness) >= 0.0001f ||
        kotlin.math.abs(c.contrast) >= 0.0001f ||
        kotlin.math.abs(c.saturation) >= 0.0001f ||
        kotlin.math.abs(c.temperature) >= 0.0001f
    if (!hasMatrix) return null

    // 1. eq：对比度 + 亮度
    val k = (1f + c.contrast).coerceIn(0f, 2f)
    val bOff = 0.5f * (1f - k) + c.brightness
    var mat = floatArrayOf(
        k, 0f, 0f, 0f, bOff,
        0f, k, 0f, 0f, bOff,
        0f, 0f, k, 0f, bOff,
        0f, 0f, 0f, 1f, 0f,
    )

    // 2. eq：饱和度（BT.709 亮度权重）
    if (kotlin.math.abs(c.saturation) >= 0.0001f) {
        val s = (1f + c.saturation).coerceIn(0f, 2f)
        val sr = (1f - s) * 0.2126f
        val sg = (1f - s) * 0.7152f
        val sb = (1f - s) * 0.0722f
        val satMat = floatArrayOf(
            sr + s, sg, sb, 0f, 0f,
            sr, sg + s, sb, 0f, 0f,
            sr, sg, sb + s, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        mat = multiplyColorMatrix4x5(satMat, mat)
    }

    // 3. colorchannelmixer：色温（正暖负冷）
    if (kotlin.math.abs(c.temperature) >= 0.0001f) {
        val t = c.temperature
        val rr = (1f + 0.22f * t).coerceIn(0.5f, 1.5f)
        val gg = (1f + 0.04f * t).coerceIn(0.5f, 1.5f)
        val bb = (1f - 0.22f * t).coerceIn(0.5f, 1.5f)
        val tempMat = floatArrayOf(
            rr, 0f, 0f, 0f, 0f,
            0f, gg, 0f, 0f, 0f,
            0f, 0f, bb, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        mat = multiplyColorMatrix4x5(tempMat, mat)
    }
    return mat
}
