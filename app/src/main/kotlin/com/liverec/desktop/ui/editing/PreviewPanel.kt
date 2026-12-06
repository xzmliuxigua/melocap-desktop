package com.liverec.desktop.ui.editing

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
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
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.SuperChatMetrics
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.player.WebSuperChatStack
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.flow.StateFlow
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
    val superChat = DanmakuLayout.superChatMetricsFor(rect.width, rect.height, safeStyle.fontScale)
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
@Composable
fun PreviewPanel(
    frameFlow: StateFlow<ImageBitmap?>,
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
    canvasWidth: Int = 1920,
    canvasHeight: Int = 1080,
    onDanmakuStyleChange: ((DanmakuStyleConfig) -> Unit)? = null,
    onDanmakuFilterChange: ((DanmakuFilterConfig) -> Unit)? = null,
    onDanmakuTextEditingChange: (Boolean) -> Unit = {},
    danmakuPopoverExpanded: Boolean? = null,
    onDanmakuPopoverExpandedChange: ((Boolean) -> Unit)? = null,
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
        modifier = modifier,
    ) {
        val frame by frameFlow.collectAsState()
        PreviewVideoViewport(
            frame = frame,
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
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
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
    canvasWidth: Int = 1920,
    canvasHeight: Int = 1080,
    onDanmakuStyleChange: ((DanmakuStyleConfig) -> Unit)? = null,
    onDanmakuFilterChange: ((DanmakuFilterConfig) -> Unit)? = null,
    onDanmakuTextEditingChange: (Boolean) -> Unit = {},
    danmakuPopoverExpanded: Boolean? = null,
    onDanmakuPopoverExpandedChange: ((Boolean) -> Unit)? = null,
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
        modifier = modifier,
    ) {
        PreviewVideoViewport(
            frame = frame,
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
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
        )
    }
}

@Composable
private fun PreviewVideoViewport(
    frame: ImageBitmap?,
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
    canvasWidth: Int,
    canvasHeight: Int,
) {
    val contentW = frame?.width?.takeIf { it > 0 } ?: canvasWidth
    val contentH = frame?.height?.takeIf { it > 0 } ?: canvasHeight
    // 视频预览视口底色保持纯黑以保画面对比度，空态文案用浅色保证深/浅主题下都清晰可读
    val onVideoInk = Color.White.copy(alpha = 0.72f)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        when {
            frame != null -> Image(
                bitmap = frame,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            hasContent -> Text(
                text = "解码中…",
                color = onVideoInk,
                fontSize = 13.sp,
            )
            else -> Text(
                text = "加一段素材就能在这里预览",
                color = onVideoInk,
                fontSize = 13.sp,
            )
        }

        if (showDanmaku && danmakuItems.isNotEmpty()) {
            PreviewDanmakuOverlay(
                items = danmakuItems,
                playheadMsProvider = playheadMsProvider,
                style = danmakuStyle,
                contentWidth = contentW,
                contentHeight = contentH,
                emoteBitmaps = danmakuEmoteBitmaps,
                modifier = Modifier.testTag("preview_danmaku_overlay"),
            )
        }

        if (showSubtitles) {
            PreviewSubtitleLayer(
                subtitleCues = subtitleCues,
                playheadMsProvider = playheadMsProvider,
                subtitleStyle = subtitleStyle,
                frameWidth = contentW,
                frameHeight = contentH,
                subtitleAdjusting = subtitleAdjusting,
                onSubtitlePositionChange = onSubtitlePositionChange,
                modifier = Modifier.testTag("preview_subtitle_overlay"),
            )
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
    modifier: Modifier = Modifier,
) {
    val safeStyle = remember(style) { style.sanitized() }
    if (!safeStyle.showNormal && !safeStyle.showSuperChat) return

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

        if (safeStyle.showNormal) {
            PreviewScrollingDanmakuLayer(
                items = items,
                playheadMsProvider = playheadMsProvider,
                metrics = metrics,
                emoteBitmaps = emoteBitmaps,
            )
        }

        if (safeStyle.showSuperChat) {
            PreviewSuperChatLayer(
                items = items,
                playheadMsProvider = playheadMsProvider,
                metrics = metrics,
            )
        }
    }
}

private class PreviewMeasuredDanmaku(
    val layoutsByText: MutableMap<String, TextLayoutResult>,
    val measureExact: (String) -> Float,
    val lineHeightPx: Float,
)

private class PreviewPreparedDanmaku(
    val track: DanmakuTrack,
    val layoutsByText: Map<String, TextLayoutResult>,
    val lineHeightPx: Float,
)

@Composable
private fun PreviewScrollingDanmakuLayer(
    items: List<DanmakuItem>,
    playheadMsProvider: () -> Long,
    metrics: PreviewDanmakuMetrics,
    emoteBitmaps: Map<String, ImageBitmap>,
) {
    val scrolling = remember(items) { items.filter { it.kind != DanmakuKind.SUPER_CHAT && it.text.isNotEmpty() } }
    if (scrolling.isEmpty()) return

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val fontSp = with(density) { metrics.fontSizePx.toSp() }

    val measuredText = remember(scrolling, metrics.fontSizePx) {
        val textStyle = TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = fontSp,
            fontWeight = FontWeight.Medium,
        )
        val layouts = HashMap<String, TextLayoutResult>()
        val measureExact: (String) -> Float = { text ->
            layouts.getOrPut(text) { textMeasurer.measure(text, textStyle) }.size.width.toFloat()
        }
        val sampleLineHeight = layouts.getOrPut("汉") { textMeasurer.measure("汉", textStyle) }
            .size.height.toFloat().coerceAtLeast(metrics.fontSizePx)
        scrolling.forEach { item ->
            if (item.text.isNotEmpty()) measureExact(item.text)
        }
        PreviewMeasuredDanmaku(layouts, measureExact, sampleLineHeight)
    }

    val prepared = remember(
        measuredText,
        metrics.laneCount,
        metrics.rect.width,
        metrics.fontSizePx,
        metrics.laneHeightPx,
        metrics.travelMillis,
        emoteBitmaps,
    ) {
        val track = DanmakuTrack.build(
            source = scrolling,
            laneCount = metrics.laneCount,
            viewWidthPx = metrics.rect.width,
            textSizePx = metrics.fontSizePx,
            measure = measuredText.measureExact,
            emoteAspects = EmoteImages.aspectsOfBitmaps(emoteBitmaps),
            laneHeightPx = metrics.laneHeightPx,
            travelMillis = metrics.travelMillis,
        )
        PreviewPreparedDanmaku(track, measuredText.layoutsByText, measuredText.lineHeightPx)
    }

    val layerPaint = remember { Paint() }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val nowMillis = playheadMsProvider()
        val rect = metrics.rect
        val track = prepared.track
        val travel = metrics.travelMillis
        val fromMillis = nowMillis - travel
        val stroke = Stroke(width = metrics.outlineWidthPx * 2f)
        val outlineColor = Color.Black.copy(alpha = DanmakuLayout.OUTLINE_ALPHA_FACTOR)

        clipRect(rect.left, rect.top, rect.right, rect.bottom) {
            track.forEachVisible(fromMillis, nowMillis) { i ->
                val lane = track.laneAt(i)
                val laneSpan = track.laneSpanAt(i)
                val x = track.xAt(i, nowMillis, rect.left, rect.width)
                val y = rect.top + metrics.topMarginPx + lane * metrics.laneHeightPx
                val bandHeight = laneSpan * metrics.laneHeightPx
                val itemWidth = track.widthAt(i).coerceAtLeast(1f)
                val itemColor = Color(DanmakuExport.rgbFor(track.items[i].kind) or (0xFF shl 24))
                val textY = y + DanmakuTrack.centeredOffsetInBand(bandHeight, prepared.lineHeightPx)
                val layerPad = metrics.outlineWidthPx + 2f
                val layerBounds = Rect(
                    left = x - layerPad,
                    top = y - layerPad,
                    right = x + itemWidth + layerPad,
                    bottom = y + maxOf(bandHeight, prepared.lineHeightPx) + layerPad,
                )
                layerPaint.alpha = metrics.fillAlpha
                drawContext.canvas.saveLayer(layerBounds, layerPaint)
                try {
                    for (s in 0 until track.segmentCountAt(i)) {
                        val segX = track.segmentXAt(i, s, x)
                        when (val seg = track.segmentAt(i, s)) {
                            is Segment.Text -> {
                                val layout = prepared.layoutsByText[seg.text]
                                if (layout != null) {
                                    drawText(
                                        textLayoutResult = layout,
                                        topLeft = Offset(segX, textY),
                                        color = outlineColor,
                                        drawStyle = stroke,
                                    )
                                    drawText(
                                        textLayoutResult = layout,
                                        topLeft = Offset(segX, textY),
                                        color = itemColor,
                                    )
                                }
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
                                        filterQuality = quality,
                                    )
                                } else {
                                    val fallbackLayout = prepared.layoutsByText[seg.fallbackText]
                                    if (fallbackLayout != null) {
                                        drawText(
                                            textLayoutResult = fallbackLayout,
                                            topLeft = Offset(segX, textY),
                                            color = outlineColor,
                                            drawStyle = stroke,
                                        )
                                        drawText(
                                            textLayoutResult = fallbackLayout,
                                            topLeft = Offset(segX, textY),
                                            color = itemColor,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    drawContext.canvas.restore()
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
) {
    val scItems = remember(items) {
        items.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() }.sortedBy { it.atMillis }
    }
    if (scItems.isEmpty()) return

    val nowMillis = playheadMsProvider()
    val activeSCs = remember(scItems, nowMillis) {
        SuperChatLogic.activeSuperChats(scItems, nowMillis, maxCount = 3)
    }
    if (activeSCs.isEmpty()) return

    val density = LocalDensity.current
    val rect = metrics.rect
    val sc = metrics.superChat
    val rectWidthDp = with(density) { rect.width.toDp() }
    val rectHeightDp = with(density) { rect.height.toDp() }
    val startPadDp = with(density) { sc.xLeft.toDp() }
    val bottomPadDp = with(density) { sc.bottomMargin.toDp() }

    Box(
        modifier = Modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(width = rectWidthDp, height = rectHeightDp)
            .clipToBounds(),
    ) {
        WebSuperChatStack(
            activeSCs = activeSCs,
            metrics = sc,
            opacity = metrics.fillAlpha,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = startPadDp, bottom = bottomPadDp),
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
    com.liverec.desktop.ui.components.SubtitleOverlay(
        cues = subtitleCues,
        positionMillis = playheadMsProvider(),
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
        shape = AppDimens.RadiusCard,
        modifier = modifier
            .fillMaxSize()
            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxHeight < 270.dp
            val wide = maxWidth >= 420.dp
            val outerPad = if (compact) 8.dp else 12.dp
            val itemGap = if (compact) 4.dp else 8.dp
            val playBtnSize = if (compact) 28.dp else 34.dp
            val playIconSize = if (compact) 16.dp else 19.dp
            val showDanmakuSettings = onDanmakuStyleChange != null || onDanmakuFilterChange != null

            Column(
                modifier = Modifier.fillMaxSize().padding(outerPad),
                verticalArrangement = Arrangement.spacedBy(itemGap),
            ) {
                val viewportShape = RoundedCornerShape(10.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(viewportShape)
                        .border(0.7.dp, EditorColors.Divider, viewportShape),
                ) {
                    videoViewport()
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (showDanmakuSettings) {
                        Arrangement.spacedBy(8.dp)
                    } else {
                        Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                    },
                ) {
                    if (showDanmakuSettings && wide) {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
                    ) {
                        PreviewCurrentTimecode(playheadMsProvider = playheadMsProvider)
                        AppTooltip(text = if (playing) "暂停预览 (Space)" else "播放预览 (Space)") {
                            val playInteraction = remember { MutableInteractionSource() }
                            val playHovered by playInteraction.collectIsHoveredAsState()
                            Box(
                                modifier = Modifier
                                    .size(playBtnSize)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            !hasContent -> EditorColors.Raised
                                            playHovered -> EditorColors.Accent.copy(alpha = 0.24f)
                                            else -> EditorColors.AccentSoft
                                        },
                                    )
                                    .border(
                                        width = 0.8.dp,
                                        color = if (hasContent) EditorColors.Accent.copy(alpha = 0.48f) else EditorColors.Divider,
                                        shape = CircleShape,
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
                                    contentDescription = if (playing) "暂停" else "播放",
                                    tint = if (hasContent) EditorColors.Accent else EditorColors.TextSecondary,
                                    modifier = Modifier.size(playIconSize),
                                )
                            }
                        }
                        Text(
                            text = timecode(totalMs),
                            color = EditorColors.TextSecondary,
                            fontSize = 12.5.sp,
                            style = TabularNumberStyle,
                        )
                    }

                    if (showDanmakuSettings) {
                        Spacer(modifier = Modifier.weight(1f))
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
                            )
                        }
                    }
                }

                if (!compact || label.isNotBlank()) {
                    Text(
                        text = label,
                        color = EditorColors.TextSecondary,
                        fontSize = if (compact) 10.5.sp else 11.sp,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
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
    val shape = RoundedCornerShape(8.dp)
    val sizeDp = if (compact) 26.dp else 28.dp
    val bg = when {
        active -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val border = if (active) EditorColors.Accent.copy(alpha = 0.58f) else EditorColors.Divider
    val ink = if (active) EditorColors.Accent else EditorColors.TextSecondary

    AppTooltip("弹幕样式与过滤设置") {
        Box(
            modifier = Modifier
                .size(sizeDp)
                .clip(shape)
                .background(bg)
                .border(0.8.dp, border, shape)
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
                contentDescription = "弹幕样式与过滤设置",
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
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val active = enabled && (hovered || dragging)
    val trackHeightDp by animateDpAsState(
        targetValue = if (active) 5.dp else 3.5.dp,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "preview_seek_track",
    )
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (active) 6.dp else 4.5.dp,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "preview_seek_thumb",
    )

    val progressFraction = if (totalMs > 0L) {
        (playheadMsProvider().toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val activeTrackColor = if (enabled) EditorColors.Accent else EditorColors.TextSecondary.copy(alpha = 0.45f)
    val inactiveTrackColor = EditorColors.Raised
    val thumbHaloColor = EditorColors.Accent.copy(alpha = 0.24f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(24.dp)
            .hoverable(interactionSource, enabled = enabled)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(progressFraction, 0f..1f)
                if (!enabled) {
                    disabled()
                } else {
                    setProgress { targetFrac ->
                        val dur = latestTotalMs
                        if (!latestEnabled || dur <= 0L) {
                            false
                        } else {
                            val clamped = targetFrac.coerceIn(0f, 1f)
                            latestOnSeek((clamped * dur).toLong().coerceIn(0L, dur))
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
            val trackH = trackHeightDp.toPx()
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

            val thumbR = thumbRadiusDp.toPx()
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
    Text(
        text = timecode(playheadMsProvider()),
        color = EditorColors.TextPrimary,
        fontSize = 12.5.sp,
        style = TabularNumberStyle,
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
