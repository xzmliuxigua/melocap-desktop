package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipMarker
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipPipOverlay
import com.liverec.desktop.editing.ClipTextOverlay
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.MIN_OVERLAY_MILLIS
import com.liverec.desktop.editing.sanitizeClipPipOverlay
import com.liverec.desktop.editing.sanitizeClipTextOverlay
import com.liverec.desktop.editing.sanitizeColorHex
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val OVERLAY_TRACK_HEIGHT_DP = 26.dp

private val TEXT_COLOR_SWATCHES = listOf("#FFFFFF", "#FFE066", "#00C1CD", "#FF6B6B", "#70E088", "#1A1A1A")

private fun parseColorOrWhite(hex: String): Color {
    val clean = sanitizeColorHex(hex).removePrefix("#")
    return runCatching {
        Color(0xFF000000.toInt() or clean.toInt(16))
    }.getOrDefault(Color.White)
}

/** 标尺顶部的手动标记旗帜叠层（左键跳转、右键删除）。 */
@Composable
internal fun MarkerRulerOverlay(
    markers: List<ClipMarker>,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    onJumpToMarker: (Long) -> Unit,
    onDeleteMarker: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (markers.isEmpty()) return
    val density = LocalDensity.current
    val scrollPx = scrollPxState.value
    val effectiveVp = viewportWidthPx.coerceAtLeast(1280f)
    val flagW = 14.dp
    val flagWPx = with(density) { flagW.toPx() }
    val warnColor = EditorColors.Warning
    val language = LocalAppLanguage.current
    Box(modifier = modifier.fillMaxWidth().height(24.dp).clipToBounds()) {
        for (marker in markers) {
            val screenX = TimelineMetrics.xForTime(marker.atMillis, pxPerSecond) - scrollPx
            if (screenX < -flagWPx || screenX > effectiveVp + flagWPx) continue
            val tip = marker.label.ifBlank { tr("标记 · {0}", timecode(marker.atMillis)) }
            androidx.compose.runtime.key("marker-${marker.id}") {
                ContextMenuArea(
                    items = {
                        listOf(
                            ContextMenuItem(I18nCatalog.tr(language, "跳到此处")) { onJumpToMarker(marker.atMillis) },
                            ContextMenuItem(I18nCatalog.tr(language, "删除标记")) { onDeleteMarker(marker.id) },
                        )
                    },
                ) {
                    AppTooltip(tip) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset((screenX - flagWPx / 2f).roundToInt(), 0) }
                                .width(flagW)
                                .height(24.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button) { onJumpToMarker(marker.atMillis) },
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Canvas(modifier = Modifier.size(10.dp, 12.dp).padding(top = 1.dp)) {
                                val path = Path().apply {
                                    moveTo(0f, 0f)
                                    lineTo(size.width, 0f)
                                    lineTo(size.width, size.height * 0.62f)
                                    lineTo(size.width / 2f, size.height)
                                    lineTo(0f, size.height * 0.62f)
                                    close()
                                }
                                drawPath(path, color = warnColor)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 自由文字 / 水印轨道（非空时渲染）。 */
@Composable
internal fun TextOverlayTrackContent(
    overlays: List<ClipTextOverlay>,
    selectedId: String?,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    onSelect: (String) -> Unit,
    onMove: (id: String, newStartMs: Long) -> Unit,
    onDelete: (id: String) -> Unit,
    onToggleDisabled: (id: String) -> Unit,
    magnetActive: Boolean = false,
    snapTargets: List<MagnetTarget> = emptyList(),
    onSnapGuideChange: ((Long?) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val scrollPx = scrollPxState.value
    val effectiveVp = viewportWidthPx.coerceAtLeast(1280f)
    val latestMove by rememberUpdatedState(onMove)
    val latestPx by rememberUpdatedState(pxPerSecond)
    val latestMagnetActive by rememberUpdatedState(magnetActive)
    val latestSnapTargets by rememberUpdatedState(snapTargets)
    val latestSnapGuide by rememberUpdatedState(onSnapGuideChange)
    val snapThresholdPx = with(density) { 10.dp.toPx() }
    val language = LocalAppLanguage.current
    val kfColor = EditorColors.Warning
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(OVERLAY_TRACK_HEIGHT_DP)
            .background(EditorColors.Track)
            .clipToBounds(),
    ) {
        HorizontalDivider(
            color = EditorColors.Divider,
            thickness = 1.dp,
            modifier = Modifier.align(Alignment.BottomStart),
        )
        for (item in overlays) {
            val leftPx = TimelineMetrics.xForTime(item.startAtMillis, pxPerSecond) - scrollPx
            val widthPx = (TimelineMetrics.xForTime(item.durationMillis, pxPerSecond)).coerceAtLeast(with(density) { 26.dp.toPx() })
            if (leftPx + widthPx < -40f || leftPx > effectiveVp + 40f) continue
            androidx.compose.runtime.key("txt-${item.id}") {
                val isSelected = selectedId == item.id
                var dragDeltaPx by remember { mutableFloatStateOf(0f) }
                val originStart by rememberUpdatedState(item.startAtMillis)
                val bg = when {
                    item.disabled -> EditorColors.Raised.copy(alpha = 0.45f)
                    isSelected -> EditorColors.AccentSoft
                    else -> EditorColors.Raised
                }
                val border = if (isSelected) EditorColors.Accent else EditorColors.Warning.copy(alpha = 0.55f)
                ContextMenuArea(
                    items = {
                        listOf(
                            ContextMenuItem(I18nCatalog.tr(language, if (item.disabled) "启用" else "禁用")) { onToggleDisabled(item.id) },
                            ContextMenuItem(I18nCatalog.tr(language, "删除")) { onDelete(item.id) },
                        )
                    },
                ) {
                    val kfTimes = remember(item.keyframes) { item.keyframes.allTimesMillis() }
                    Row(
                        modifier = Modifier
                            .offset { IntOffset((leftPx + dragDeltaPx).roundToInt(), with(density) { 3.dp.roundToPx() }) }
                            .width(with(density) { widthPx.toDp() })
                            .height(20.dp)
                            .clip(EditorDimens.RadiusControl)
                            .background(bg)
                            .border(if (isSelected) 1.dp else 0.7.dp, border, EditorDimens.RadiusControl)
                            .alpha(if (item.disabled) 0.55f else 1f)
                            .drawWithContent {
                                drawContent()
                                if (kfTimes.isNotEmpty() && item.durationMillis > 0L) {
                                    val r = 2.4.dp.toPx()
                                    val cy = size.height - r - 1.dp.toPx()
                                    for (tMs in kfTimes) {
                                        val cx = (tMs.toFloat() / item.durationMillis.toFloat()).coerceIn(0f, 1f) * size.width
                                        val path = androidx.compose.ui.graphics.Path().apply {
                                            moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
                                        }
                                        drawPath(path, color = kfColor)
                                    }
                                }
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSelect(item.id) }
                            .pointerInput(item.id) {
                                var rawDeltaPx = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        rawDeltaPx = 0f
                                        dragDeltaPx = 0f
                                    },
                                    onDragCancel = {
                                        rawDeltaPx = 0f
                                        dragDeltaPx = 0f
                                        latestSnapGuide?.invoke(null)
                                    },
                                    onDragEnd = {
                                        val finalDeltaPx = dragDeltaPx
                                        rawDeltaPx = 0f
                                        dragDeltaPx = 0f
                                        latestSnapGuide?.invoke(null)
                                        val deltaMs = (finalDeltaPx / latestPx.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND) * 1000f).roundToLong()
                                        if (deltaMs != 0L) latestMove(item.id, (originStart + deltaMs).coerceAtLeast(0L))
                                    },
                                    onHorizontalDrag = { change, amount ->
                                        change.consume()
                                        rawDeltaPx += amount
                                        val safePx = latestPx.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND)
                                        val rawMs = (originStart + (rawDeltaPx / safePx * 1000f).roundToLong()).coerceAtLeast(0L)
                                        if (latestMagnetActive && latestSnapTargets.isNotEmpty()) {
                                            val snapped = MagnetSnap.snapTargetsDetailed(rawMs, latestSnapTargets, safePx, thresholdPx = snapThresholdPx)
                                            if (snapped.snapped) {
                                                dragDeltaPx = TimelineMetrics.xForTime(snapped.millis, safePx) - TimelineMetrics.xForTime(originStart, safePx)
                                                latestSnapGuide?.invoke(snapped.millis)
                                            } else {
                                                dragDeltaPx = rawDeltaPx
                                                latestSnapGuide?.invoke(null)
                                            }
                                        } else {
                                            dragDeltaPx = rawDeltaPx
                                            latestSnapGuide?.invoke(null)
                                        }
                                    },
                                )
                            }
                            .padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Default.Title, contentDescription = null, tint = EditorColors.Warning, modifier = Modifier.size(11.dp))
                        Text(
                            text = item.text.replace('\n', ' '),
                            color = EditorColors.TextPrimary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 画中画 / 图片 / 贴纸轨道（非空时渲染）。 */
@Composable
internal fun PipOverlayTrackContent(
    overlays: List<ClipPipOverlay>,
    selectedId: String?,
    labelOf: (ClipPipOverlay) -> String,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    onSelect: (String) -> Unit,
    onMove: (id: String, newStartMs: Long) -> Unit,
    onDelete: (id: String) -> Unit,
    onToggleDisabled: (id: String) -> Unit,
    magnetActive: Boolean = false,
    snapTargets: List<MagnetTarget> = emptyList(),
    onSnapGuideChange: ((Long?) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val scrollPx = scrollPxState.value
    val effectiveVp = viewportWidthPx.coerceAtLeast(1280f)
    val latestMove by rememberUpdatedState(onMove)
    val latestPx by rememberUpdatedState(pxPerSecond)
    val latestMagnetActive by rememberUpdatedState(magnetActive)
    val latestSnapTargets by rememberUpdatedState(snapTargets)
    val latestSnapGuide by rememberUpdatedState(onSnapGuideChange)
    val snapThresholdPx = with(density) { 10.dp.toPx() }
    val language = LocalAppLanguage.current
    val kfColor = EditorColors.Warning
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(OVERLAY_TRACK_HEIGHT_DP)
            .background(EditorColors.Track)
            .clipToBounds(),
    ) {
        HorizontalDivider(
            color = EditorColors.Divider,
            thickness = 1.dp,
            modifier = Modifier.align(Alignment.BottomStart),
        )
        for (item in overlays) {
            val leftPx = TimelineMetrics.xForTime(item.startAtMillis, pxPerSecond) - scrollPx
            val widthPx = (TimelineMetrics.xForTime(item.durationMillis, pxPerSecond)).coerceAtLeast(with(density) { 26.dp.toPx() })
            if (leftPx + widthPx < -40f || leftPx > effectiveVp + 40f) continue
            androidx.compose.runtime.key("pip-${item.id}") {
                val isSelected = selectedId == item.id
                var dragDeltaPx by remember { mutableFloatStateOf(0f) }
                val originStart by rememberUpdatedState(item.startAtMillis)
                val bg = when {
                    item.disabled -> EditorColors.Raised.copy(alpha = 0.45f)
                    isSelected -> EditorColors.AccentSoft
                    else -> EditorColors.Raised
                }
                val border = if (isSelected) EditorColors.Accent else EditorColors.Accent.copy(alpha = 0.6f)
                ContextMenuArea(
                    items = {
                        listOf(
                            ContextMenuItem(I18nCatalog.tr(language, if (item.disabled) "启用" else "禁用")) { onToggleDisabled(item.id) },
                            ContextMenuItem(I18nCatalog.tr(language, "删除")) { onDelete(item.id) },
                        )
                    },
                ) {
                    val kfTimes = remember(item.keyframes) { item.keyframes.allTimesMillis() }
                    Row(
                        modifier = Modifier
                            .offset { IntOffset((leftPx + dragDeltaPx).roundToInt(), with(density) { 3.dp.roundToPx() }) }
                            .width(with(density) { widthPx.toDp() })
                            .height(20.dp)
                            .clip(EditorDimens.RadiusControl)
                            .background(bg)
                            .border(if (isSelected) 1.dp else 0.7.dp, border, EditorDimens.RadiusControl)
                            .alpha(if (item.disabled) 0.55f else 1f)
                            .drawWithContent {
                                drawContent()
                                if (kfTimes.isNotEmpty() && item.durationMillis > 0L) {
                                    val r = 2.4.dp.toPx()
                                    val cy = size.height - r - 1.dp.toPx()
                                    for (tMs in kfTimes) {
                                        val cx = (tMs.toFloat() / item.durationMillis.toFloat()).coerceIn(0f, 1f) * size.width
                                        val path = androidx.compose.ui.graphics.Path().apply {
                                            moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
                                        }
                                        drawPath(path, color = kfColor)
                                    }
                                }
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSelect(item.id) }
                            .pointerInput(item.id) {
                                var rawDeltaPx = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        rawDeltaPx = 0f
                                        dragDeltaPx = 0f
                                    },
                                    onDragCancel = {
                                        rawDeltaPx = 0f
                                        dragDeltaPx = 0f
                                        latestSnapGuide?.invoke(null)
                                    },
                                    onDragEnd = {
                                        val finalDeltaPx = dragDeltaPx
                                        rawDeltaPx = 0f
                                        dragDeltaPx = 0f
                                        latestSnapGuide?.invoke(null)
                                        val deltaMs = (finalDeltaPx / latestPx.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND) * 1000f).roundToLong()
                                        if (deltaMs != 0L) latestMove(item.id, (originStart + deltaMs).coerceAtLeast(0L))
                                    },
                                    onHorizontalDrag = { change, amount ->
                                        change.consume()
                                        rawDeltaPx += amount
                                        val safePx = latestPx.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND)
                                        val rawMs = (originStart + (rawDeltaPx / safePx * 1000f).roundToLong()).coerceAtLeast(0L)
                                        if (latestMagnetActive && latestSnapTargets.isNotEmpty()) {
                                            val snapped = MagnetSnap.snapTargetsDetailed(rawMs, latestSnapTargets, safePx, thresholdPx = snapThresholdPx)
                                            if (snapped.snapped) {
                                                dragDeltaPx = TimelineMetrics.xForTime(snapped.millis, safePx) - TimelineMetrics.xForTime(originStart, safePx)
                                                latestSnapGuide?.invoke(snapped.millis)
                                            } else {
                                                dragDeltaPx = rawDeltaPx
                                                latestSnapGuide?.invoke(null)
                                            }
                                        } else {
                                            dragDeltaPx = rawDeltaPx
                                            latestSnapGuide?.invoke(null)
                                        }
                                    },
                                )
                            }
                            .padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, tint = EditorColors.Accent, modifier = Modifier.size(11.dp))
                        Text(
                            text = labelOf(item),
                            color = EditorColors.TextPrimary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 预览视口上的画中画 / 图片贴纸叠加层（支持实时拖拽定位）。 */
@Composable
internal fun PreviewPipOverlayLayer(
    overlays: List<ClipPipOverlay>,
    selectedId: String?,
    playheadMsProvider: () -> Long,
    contentWidth: Int,
    contentHeight: Int,
    resolveMaterial: ((com.liverec.desktop.editing.ClipSource) -> ClipMaterial?)?,
    onSelect: ((String) -> Unit)?,
    onMovePosition: ((id: String, posX: Float, posY: Float) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (overlays.isEmpty()) return
    val pipBitmapCache = remember {
        object : LinkedHashMap<String, ImageBitmap>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
                size > 24
        }
    }
    val activePips by remember(overlays, playheadMsProvider) {
        derivedStateOf {
            val ms = playheadMsProvider()
            overlays.filter { !it.disabled && ms in it.startAtMillis..it.endAtMillis }
        }
    }
    if (activePips.isEmpty()) return
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val cw = constraints.maxWidth.toFloat()
        val ch = constraints.maxHeight.toFloat()
        if (cw <= 1f || ch <= 1f) return@BoxWithConstraints
        val rect = computePreviewVideoContentRect(cw, ch, contentWidth, contentHeight)
        for (pip in activePips) {
            androidx.compose.runtime.key("preview-pip-${pip.id}") {
                val file = remember(pip.source, resolveMaterial) {
                    resolveMaterial?.invoke(pip.source)?.parts?.firstOrNull()?.file
                }
                val isStill = remember(file) {
                    file?.extension?.lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
                }
                val cacheKey = file?.absolutePath
                val initialCached = cacheKey?.let { pipBitmapCache[it] }
                val imgBitmap by produceState<ImageBitmap?>(initialCached, cacheKey, isStill) {
                    if (initialCached != null) {
                        value = initialCached
                        return@produceState
                    }
                    value = if (file != null && isStill && file.isFile) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                // 使用 Skia 解码以原生支持 WebP / PNG / JPG / GIF / BMP（JDK ImageIO 不支持 WebP）。
                                SkiaImage.makeFromEncoded(file.readBytes()).use { img -> img.toComposeImageBitmap() }
                            }.getOrNull() ?: runCatching { ImageIO.read(file)?.toComposeImageBitmap() }.getOrNull()
                        }?.also { bmp ->
                            if (cacheKey != null) pipBitmapCache[cacheKey] = bmp
                        }
                    } else null
                }
                val boxW = (rect.width * pip.scale.coerceIn(0.05f, 1.5f)).coerceAtLeast(24f)
                val aspect = imgBitmap?.let { if (it.height > 0) it.width.toFloat() / it.height.toFloat() else 16f / 9f } ?: (16f / 9f)
                val maxBoxH = rect.height * pip.scale.coerceIn(0.05f, 1.5f)
                val (drawW, drawH) = if (boxW / aspect <= maxBoxH) {
                    boxW to (boxW / aspect)
                } else {
                    (maxBoxH * aspect) to maxBoxH
                }
                var dragOffsetPx by remember { mutableStateOf(Offset.Zero) }
                val latestPos by rememberUpdatedState(pip.posX to pip.posY)
                val latestMove by rememberUpdatedState(onMovePosition)
                val centerX = rect.left + pip.posX * rect.width + dragOffsetPx.x
                val centerY = rect.top + pip.posY * rect.height + dragOffsetPx.y
                val isSelected = selectedId == pip.id

                val latestPlayhead by rememberUpdatedState(playheadMsProvider)
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (centerX - drawW / 2f).roundToInt(),
                                (centerY - drawH / 2f).roundToInt(),
                            )
                        }
                        .size(with(density) { drawW.toDp() }, with(density) { drawH.toDp() })
                        .graphicsLayer {
                            val kf = pip.keyframes
                            val localMs = (latestPlayhead() - pip.startAtMillis).coerceIn(0L, pip.durationMillis)
                            val effX = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.OFFSET_X)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.OFFSET_X, localMs, pip.posX)
                            } else pip.posX
                            val effY = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.OFFSET_Y)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.OFFSET_Y, localMs, pip.posY)
                            } else pip.posY
                            val effScale = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.SCALE)) {
                                (kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.SCALE, localMs, pip.scale) / pip.scale.coerceAtLeast(0.05f)).coerceIn(0.1f, 5f)
                            } else 1f
                            val effRot = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.ROTATION)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.ROTATION, localMs, pip.rotationDeg)
                            } else pip.rotationDeg
                            val effOpacity = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.OPACITY)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.OPACITY, localMs, pip.opacity)
                            } else pip.opacity
                            translationX = (effX - pip.posX) * rect.width
                            translationY = (effY - pip.posY) * rect.height
                            scaleX = effScale
                            scaleY = effScale
                            rotationZ = effRot
                            alpha = effOpacity.coerceIn(0f, 1f)
                        }
                        .then(
                            if (isSelected) Modifier.border(1.5.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                            else Modifier,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelect?.invoke(pip.id) }
                        .pointerInput(pip.id, rect.width, rect.height) {
                            if (latestMove == null) return@pointerInput
                            detectDragGestures(
                                onDragStart = { dragOffsetPx = Offset.Zero },
                                onDragCancel = { dragOffsetPx = Offset.Zero },
                                onDragEnd = {
                                    val nx = (latestPos.first + dragOffsetPx.x / rect.width.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    val ny = (latestPos.second + dragOffsetPx.y / rect.height.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    dragOffsetPx = Offset.Zero
                                    latestMove?.invoke(pip.id, nx, ny)
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffsetPx += amount
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = imgBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.65f))
                                .border(1.dp, Color.White.copy(alpha = 0.35f), EditorDimens.RadiusControl),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(Icons.Default.Movie, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Text(
                                    text = tr("画中画（导出合成）"),
                                    color = Color.White,
                                    fontSize = 9.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 预览视口上的自由文字 / 标题 / 水印叠加层（支持实时拖拽定位）。 */
@Composable
internal fun PreviewTextOverlayLayer(
    overlays: List<ClipTextOverlay>,
    selectedId: String?,
    playheadMsProvider: () -> Long,
    contentWidth: Int,
    contentHeight: Int,
    onSelect: ((String) -> Unit)?,
    onMovePosition: ((id: String, posX: Float, posY: Float) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (overlays.isEmpty()) return
    val activeTexts by remember(overlays, playheadMsProvider) {
        derivedStateOf {
            val ms = playheadMsProvider()
            overlays.filter { !it.disabled && ms in it.startAtMillis..it.endAtMillis }
        }
    }
    if (activeTexts.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val cw = constraints.maxWidth.toFloat()
        val ch = constraints.maxHeight.toFloat()
        if (cw <= 1f || ch <= 1f) return@BoxWithConstraints
        val rect = computePreviewVideoContentRect(cw, ch, contentWidth, contentHeight)
        val fontScale = rect.height / 1080f
        for (item in activeTexts) {
            androidx.compose.runtime.key("preview-txt-${item.id}") {
                var dragOffsetPx by remember { mutableStateOf(Offset.Zero) }
                val latestPos by rememberUpdatedState(item.posX to item.posY)
                val latestMove by rememberUpdatedState(onMovePosition)
                val centerX = rect.left + item.posX * rect.width + dragOffsetPx.x
                val centerY = rect.top + item.posY * rect.height + dragOffsetPx.y
                val isSelected = selectedId == item.id
                val textPx = (item.fontSize * fontScale).coerceIn(10f, 96f)
                val density = LocalDensity.current
                val textSp = with(density) { textPx.toSp() }
                val latestPlayhead by rememberUpdatedState(playheadMsProvider)
                val preset = remember(item.presetId) { com.liverec.desktop.editing.FancyTextPreset.fromId(item.presetId) }
                val useSkiaFancy = preset != com.liverec.desktop.editing.FancyTextPreset.CLASSIC
                val fancyBitmap = remember(
                    useSkiaFancy,
                    item.text,
                    preset,
                    textPx.roundToInt(),
                    item.colorHex,
                    (item.bgAlpha * 100f).roundToInt(),
                    rect.width.roundToInt(),
                ) {
                    if (!useSkiaFancy) null
                    else runCatching {
                        val rgb = com.liverec.desktop.editing.sanitizeColorHex(item.colorHex).removePrefix("#").toInt(16)
                        val argb = (0xFF shl 24) or rgb
                        com.liverec.desktop.editing.FancyTextSkiaRenderer.renderOverlayPng(
                            text = item.text,
                            preset = preset,
                            fontSizePx = textPx.coerceIn(12f, 120f),
                            primaryColorArgb = argb,
                            bgAlpha = item.bgAlpha,
                            maxWidthPx = (rect.width * 0.88f).roundToInt().coerceAtLeast(64),
                        ).use { rendered ->
                            if (rendered.pngBytes.isNotEmpty()) {
                                SkiaImage.makeFromEncoded(rendered.pngBytes).use { it.toComposeImageBitmap() }
                            } else null
                        }
                    }.getOrNull()
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            val x = (centerX - placeable.width / 2f).roundToInt()
                            val y = (centerY - placeable.height / 2f).roundToInt()
                            layout(placeable.width, placeable.height) { placeable.place(x, y) }
                        }
                        .graphicsLayer {
                            val kf = item.keyframes
                            val localMs = (latestPlayhead() - item.startAtMillis).coerceIn(0L, item.durationMillis)
                            val effX = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.OFFSET_X)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.OFFSET_X, localMs, item.posX)
                            } else item.posX
                            val effY = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.OFFSET_Y)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.OFFSET_Y, localMs, item.posY)
                            } else item.posY
                            val effScale = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.SCALE)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.SCALE, localMs, item.scale)
                            } else item.scale
                            val effRot = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.ROTATION)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.ROTATION, localMs, item.rotationDeg)
                            } else item.rotationDeg
                            val effOpacity = if (kf.hasTrack(com.liverec.desktop.editing.KeyframeProperty.OPACITY)) {
                                kf.evaluate(com.liverec.desktop.editing.KeyframeProperty.OPACITY, localMs, item.opacity)
                            } else item.opacity
                            translationX = (effX - item.posX) * rect.width
                            translationY = (effY - item.posY) * rect.height
                            scaleX = effScale.coerceIn(0.2f, 4f)
                            scaleY = effScale.coerceIn(0.2f, 4f)
                            rotationZ = effRot
                            alpha = effOpacity.coerceIn(0f, 1f)
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .pointerInput(item.id, rect.width, rect.height) {
                            if (latestMove == null) return@pointerInput
                            detectDragGestures(
                                onDragStart = { dragOffsetPx = Offset.Zero },
                                onDragCancel = { dragOffsetPx = Offset.Zero },
                                onDragEnd = {
                                    val nx = (latestPos.first + dragOffsetPx.x / rect.width.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    val ny = (latestPos.second + dragOffsetPx.y / rect.height.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    dragOffsetPx = Offset.Zero
                                    latestMove?.invoke(item.id, nx, ny)
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffsetPx += amount
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (fancyBitmap != null) {
                        Box(
                            modifier = Modifier
                                .then(
                                    if (isSelected) Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                                    else Modifier,
                                )
                                .clickable { onSelect?.invoke(item.id) },
                        ) {
                            Image(
                                bitmap = fancyBitmap,
                                contentDescription = item.text,
                                modifier = Modifier.size(
                                    with(density) { fancyBitmap.width.toDp() },
                                    with(density) { fancyBitmap.height.toDp() },
                                ),
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(EditorDimens.RadiusControl)
                                .background(Color.Black.copy(alpha = item.bgAlpha.coerceIn(0f, 1f)))
                                .then(
                                    if (isSelected) Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                                    else Modifier,
                                )
                                .clickable { onSelect?.invoke(item.id) }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = item.text,
                                color = parseColorOrWhite(item.colorHex),
                                fontSize = textSp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                fontFamily = DesktopFontFamily,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 检查器：自由文字 / 水印属性编辑卡。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextOverlayDetailsCard(
    overlay: ClipTextOverlay,
    onUpdate: (ClipTextOverlay) -> Unit,
    onDelete: (String) -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
    readPlayheadMs: () -> Long = { overlay.startAtMillis },
    onSeekPlayhead: ((Long) -> Unit)? = null,
) {
    var draftText by remember(overlay.id) { mutableStateOf(overlay.text) }
    LaunchedEffect(overlay.id, overlay.text) {
        if (draftText != overlay.text) draftText = overlay.text
    }
    val latestDraftText by rememberUpdatedState(draftText)
    val latestEditChange by rememberUpdatedState(onTextEditingChange)
    val latestOnUpdate by rememberUpdatedState(onUpdate)
    val latestOverlay by rememberUpdatedState(overlay)
    var wasFocused by remember { mutableStateOf(false) }
    var deleted by remember(overlay.id) { mutableStateOf(false) }

    fun effectiveDraftOverlay(): ClipTextOverlay {
        val current = latestOverlay
        val pending = latestDraftText
        return if (pending.isNotBlank()) current.copy(text = pending) else current
    }

    fun commitDraftIfChanged() {
        if (deleted) return
        val pending = latestDraftText
        if (pending.isBlank()) {
            draftText = latestOverlay.text
            return
        }
        if (pending != latestOverlay.text) {
            sanitizeClipTextOverlay(latestOverlay.copy(text = pending))?.let(latestOnUpdate)
        }
    }

    fun applyStyleUpdate(transform: (ClipTextOverlay) -> ClipTextOverlay) {
        val base = effectiveDraftOverlay()
        sanitizeClipTextOverlay(transform(base))?.let(latestOnUpdate)
    }

    DisposableEffect(overlay.id) {
        onDispose {
            commitDraftIfChanged()
            latestEditChange(false)
        }
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("自由文字 / 水印"), color = EditorColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = tr("删除"),
                color = EditorColors.Danger,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(EditorDimens.RadiusControl)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button) {
                        deleted = true
                        onDelete(overlay.id)
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        BasicTextField(
            value = draftText,
            onValueChange = { draftText = it },
            textStyle = TextStyle(fontFamily = DesktopFontFamily, fontSize = 12.sp, color = EditorColors.TextPrimary),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.InputBackground)
                .border(1.dp, EditorColors.Divider, EditorDimens.RadiusControl)
                .onFocusChanged {
                    if (wasFocused && !it.isFocused) commitDraftIfChanged()
                    wasFocused = it.isFocused
                    latestEditChange(it.isFocused)
                }
                .padding(8.dp),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("显示"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            DesktopSwitch(checked = !overlay.disabled, onCheckedChange = { applyStyleUpdate { o -> o.copy(disabled = !it) } })
        }
        FancyTextPresetRow(
            selectedPresetId = overlay.presetId,
            onSelectPreset = { preset -> applyStyleUpdate { o -> o.copy(presetId = preset.id) } },
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("文字颜色"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TEXT_COLOR_SWATCHES.forEach { hex ->
                    val active = sanitizeColorHex(overlay.colorHex) == hex
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(parseColorOrWhite(hex))
                            .border(if (active) 2.dp else 0.8.dp, if (active) EditorColors.Accent else EditorColors.Divider, CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { applyStyleUpdate { o -> o.copy(colorHex = hex) } },
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("字号"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Text("${overlay.fontSize}px", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(28, 36, 42, 56, 72).forEach { sz ->
                OverlayMiniChip("${sz}px", overlay.fontSize == sz) { applyStyleUpdate { o -> o.copy(fontSize = sz) } }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("停留时长"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Text("${String.format(Locale.ROOT, "%.1f", overlay.durationMillis / 1000.0)}s", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(2_000L, 3_000L, 5_000L, 10_000L, 30_000L).forEach { dur ->
                OverlayMiniChip("${dur / 1000L}s", overlay.durationMillis == dur) {
                    applyStyleUpdate { o -> o.copy(durationMillis = dur) }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("底色不透明度"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Text("${(overlay.bgAlpha * 100f).roundToInt()}%", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(0f, 0.35f, 0.6f, 0.85f).forEach { a ->
                OverlayMiniChip("${(a * 100f).roundToInt()}%", kotlin.math.abs(overlay.bgAlpha - a) < 0.03f) {
                    applyStyleUpdate { o -> o.copy(bgAlpha = a) }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("缩放"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${(overlay.scale * 100f).roundToInt()}%", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
                KeyframeDiamondControls(
                    property = KeyframeProperty.SCALE,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.scale,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> applyStyleUpdate { o -> o.copy(keyframes = kf) } },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sc ->
                OverlayMiniChip("${(sc * 100f).roundToInt()}%", kotlin.math.abs(overlay.scale - sc) < 0.03f) {
                    applyStyleUpdate { o -> o.copy(scale = sc) }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("旋转"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${overlay.rotationDeg.roundToInt()}°", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
                KeyframeDiamondControls(
                    property = KeyframeProperty.ROTATION,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.rotationDeg,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> applyStyleUpdate { o -> o.copy(keyframes = kf) } },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(-15f, 0f, 15f, -90f, 90f).forEach { deg ->
                OverlayMiniChip("${deg.roundToInt()}°", kotlin.math.abs(overlay.rotationDeg - deg) < 0.5f) {
                    applyStyleUpdate { o -> o.copy(rotationDeg = deg) }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("不透明度"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${(overlay.opacity * 100f).roundToInt()}%", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
                KeyframeDiamondControls(
                    property = KeyframeProperty.OPACITY,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.opacity,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> applyStyleUpdate { o -> o.copy(keyframes = kf) } },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(0f, 0.5f, 0.8f, 1.0f).forEach { op ->
                OverlayMiniChip("${(op * 100f).roundToInt()}%", kotlin.math.abs(overlay.opacity - op) < 0.03f) {
                    applyStyleUpdate { o -> o.copy(opacity = op) }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("位置关键帧"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("X", color = EditorColors.TextTertiary, fontSize = 10.sp)
                KeyframeDiamondControls(
                    property = KeyframeProperty.OFFSET_X,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.posX,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> applyStyleUpdate { o -> o.copy(keyframes = kf) } },
                    onSeekPlayhead = onSeekPlayhead,
                )
                Text("Y", color = EditorColors.TextTertiary, fontSize = 10.sp)
                KeyframeDiamondControls(
                    property = KeyframeProperty.OFFSET_Y,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.posY,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> applyStyleUpdate { o -> o.copy(keyframes = kf) } },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        Text(tr("拖动预览画面中的文字可直接调整位置"), color = EditorColors.TextTertiary, fontSize = 10.5.sp)
    }
}

/** 检查器：画中画 / 图片贴纸属性编辑卡。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PipOverlayDetailsCard(
    overlay: ClipPipOverlay,
    title: String,
    onUpdate: (ClipPipOverlay) -> Unit,
    onDelete: (String) -> Unit,
    readPlayheadMs: () -> Long = { overlay.startAtMillis },
    onSeekPlayhead: ((Long) -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("画中画 / 贴纸"), color = EditorColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = tr("删除"),
                color = EditorColors.Danger,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(EditorDimens.RadiusControl)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button) { onDelete(overlay.id) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Text(title, color = EditorColors.TextSecondary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("显示"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            DesktopSwitch(checked = !overlay.disabled, onCheckedChange = { onUpdate(overlay.copy(disabled = !it)) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("缩放"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${(overlay.scale * 100f).roundToInt()}%", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
                KeyframeDiamondControls(
                    property = KeyframeProperty.SCALE,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.scale,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> sanitizeClipPipOverlay(overlay.copy(keyframes = kf))?.let(onUpdate) },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(0.15f, 0.25f, 0.35f, 0.5f, 0.75f).forEach { s ->
                OverlayMiniChip("${(s * 100f).roundToInt()}%", kotlin.math.abs(overlay.scale - s) < 0.02f) {
                    sanitizeClipPipOverlay(overlay.copy(scale = s))?.let(onUpdate)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("旋转"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${overlay.rotationDeg.roundToInt()}°", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
                KeyframeDiamondControls(
                    property = KeyframeProperty.ROTATION,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.rotationDeg,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> sanitizeClipPipOverlay(overlay.copy(keyframes = kf))?.let(onUpdate) },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(-90f, -15f, 0f, 15f, 90f, 180f).forEach { deg ->
                OverlayMiniChip("${deg.roundToInt()}°", kotlin.math.abs(overlay.rotationDeg - deg) < 0.5f) {
                    sanitizeClipPipOverlay(overlay.copy(rotationDeg = deg))?.let(onUpdate)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("不透明度"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${(overlay.opacity * 100f).roundToInt()}%", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
                KeyframeDiamondControls(
                    property = KeyframeProperty.OPACITY,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.opacity,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> sanitizeClipPipOverlay(overlay.copy(keyframes = kf))?.let(onUpdate) },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(0.3f, 0.5f, 0.8f, 1.0f).forEach { o ->
                OverlayMiniChip("${(o * 100f).roundToInt()}%", kotlin.math.abs(overlay.opacity - o) < 0.02f) {
                    onUpdate(overlay.copy(opacity = o))
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("位置关键帧"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("X", color = EditorColors.TextTertiary, fontSize = 10.sp)
                KeyframeDiamondControls(
                    property = KeyframeProperty.OFFSET_X,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.posX,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> sanitizeClipPipOverlay(overlay.copy(keyframes = kf))?.let(onUpdate) },
                    onSeekPlayhead = onSeekPlayhead,
                )
                Text("Y", color = EditorColors.TextTertiary, fontSize = 10.sp)
                KeyframeDiamondControls(
                    property = KeyframeProperty.OFFSET_Y,
                    keyframes = overlay.keyframes,
                    segmentStartMs = overlay.startAtMillis,
                    segmentDurationMs = overlay.durationMillis,
                    currentValue = overlay.posY,
                    readPlayheadMs = readPlayheadMs,
                    onUpdateKeyframes = { kf -> sanitizeClipPipOverlay(overlay.copy(keyframes = kf))?.let(onUpdate) },
                    onSeekPlayhead = onSeekPlayhead,
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("停留时长"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Text("${String.format(Locale.ROOT, "%.1f", overlay.durationMillis / 1000.0)}s", color = EditorColors.TextPrimary, fontSize = 11.5.sp, style = TabularNumberStyle)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L).forEach { dur ->
                OverlayMiniChip("${dur / 1000L}s", overlay.durationMillis == dur) {
                    sanitizeClipPipOverlay(overlay.copy(durationMillis = dur.coerceAtLeast(MIN_OVERLAY_MILLIS)))?.let(onUpdate)
                }
            }
        }
        Text(tr("拖动预览画面中的贴纸可直接调整位置"), color = EditorColors.TextTertiary, fontSize = 10.5.sp)
    }
}

/** 叠加层面板里的快捷入口（添加文字 + 标记列表）。 */
@Composable
internal fun OverlayQuickToolsCard(
    markers: List<ClipMarker>,
    onAddTextOverlay: () -> Unit,
    onAddMarker: () -> Unit,
    onJumpToMarker: (Long) -> Unit,
    onDeleteMarker: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OverlayMiniChip(tr("添加文字"), false, modifier = Modifier.weight(1f), onClick = onAddTextOverlay)
            OverlayMiniChip(tr("添加标记 (Shift+M)"), false, modifier = Modifier.weight(1f), onClick = onAddMarker)
        }
        if (markers.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("时间线标记"), color = EditorColors.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                markers.forEach { marker ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(EditorDimens.RadiusControl)
                            .background(EditorColors.Raised)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onJumpToMarker(marker.atMillis) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Flag, contentDescription = null, tint = EditorColors.Warning, modifier = Modifier.size(11.dp))
                            Text(timecode(marker.atMillis), color = EditorColors.Accent, fontSize = 11.sp, style = TabularNumberStyle)
                            if (marker.label.isNotEmpty()) {
                                Text(marker.label, color = EditorColors.TextPrimary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = tr("删除标记"),
                            tint = EditorColors.TextTertiary,
                            modifier = Modifier
                                .size(14.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onDeleteMarker(marker.id) },
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
    }
}

@Composable
private fun OverlayMiniChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        selected -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    Box(
        modifier = modifier
            .clip(EditorDimens.RadiusControl)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) EditorColors.Accent else EditorColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
