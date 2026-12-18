package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.sniffer.CapturedResource
import com.liverec.desktop.sniffer.LoadedSnifferImage
import com.liverec.desktop.sniffer.SnifferImageRepository
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private enum class LightboxZoomMode {
    FIT,
    ACTUAL_100,
    CUSTOM,
}

internal fun clampLightboxZoom(zoom: Float, minZoom: Float = 0.25f): Float =
    if (zoom.isNaN()) 1.0f else zoom.coerceIn(minZoom, 6.0f)

internal fun clampLightboxIndex(index: Int, size: Int): Int =
    if (size <= 0) 0 else index.coerceIn(0, size - 1)

internal fun computeLightboxFitScale(
    viewportWidth: Float,
    viewportHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
): Float {
    if (!viewportWidth.isFinite() || !viewportHeight.isFinite() ||
        viewportWidth <= 0f || viewportHeight <= 0f ||
        imageWidth <= 0 || imageHeight <= 0
    ) {
        return 1f
    }
    return minOf(viewportWidth / imageWidth.toFloat(), viewportHeight / imageHeight.toFloat())
        .coerceAtMost(1f)
}

/**
 * 嗅探图片高清灯箱查看器：
 * - 暗黑影院级沉浸画布，支持滚轮缩放、拖拽平移、双击/快捷键 0 在「适应窗口 ↔ 1:1 原比例」间切换；
 * - 支持左右键/边缘箭头翻页、Esc 关闭，以及预捕缩略图占位与 401/403 友好重试引导。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SnifferImageLightboxDialog(
    images: List<CapturedResource>,
    initialIndex: Int,
    preCapturedThumbnails: Map<String, ImageBitmap>,
    localFilesByDedupKey: Map<String, File> = emptyMap(),
    onDismissRequest: () -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onDownload: (CapturedResource) -> Unit,
    imageRepository: SnifferImageRepository = SnifferImageRepository.shared,
    downloadingDedupKeys: Set<String> = emptySet(),
    actionFeedback: SnifferPreviewActionFeedback? = null,
) {
    if (images.isEmpty()) {
        LaunchedEffect(Unit) { onDismissRequest() }
        return
    }

    val blurTracker = LocalModalBlurTracker.current
    DisposableEffect(blurTracker) {
        blurTracker.enter()
        onDispose { blurTracker.exit() }
    }

    var currentIndex by remember(images, initialIndex) {
        mutableIntStateOf(clampLightboxIndex(initialIndex, images.size))
    }
    val safeIndex = clampLightboxIndex(currentIndex, images.size)
    val current = images[safeIndex]
    val localFile = localFilesByDedupKey[current.dedupKey]?.takeIf { it.isFile }
    val preCapturedThumb = preCapturedThumbnails[current.dedupKey]

    var loadedImage by remember(current.dedupKey) { mutableStateOf<LoadedSnifferImage?>(null) }
    var isLoading by remember(current.dedupKey) { mutableStateOf(true) }
    var loadError by remember(current.dedupKey) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(current.dedupKey) { mutableIntStateOf(0) }

    var zoomMode by remember(safeIndex) { mutableStateOf(LightboxZoomMode.FIT) }
    var customScale by remember(safeIndex) { mutableFloatStateOf(1.0f) }
    var panOffset by remember(safeIndex) { mutableStateOf(Offset.Zero) }
    var latestFitScale by remember(safeIndex) { mutableFloatStateOf(1.0f) }

    LaunchedEffect(current.dedupKey, localFile?.absolutePath, reloadNonce, imageRepository) {
        isLoading = true
        loadError = null
        val result = if (localFile != null && localFile.isFile) {
            val localResult = imageRepository.loadLocalImage(localFile, maxEdgePx = 2400)
            if (localResult.isSuccess) localResult else imageRepository.loadFullImage(current, maxEdgePx = 2400)
        } else {
            imageRepository.loadFullImage(current, maxEdgePx = 2400)
        }
        result.fold(
            onSuccess = { loaded ->
                loadedImage = loaded
                loadError = null
                isLoading = false
            },
            onFailure = { err ->
                loadedImage = null
                loadError = formatLightboxError(err.message)
                isLoading = false
            },
        )
    }

    val displayBitmap = loadedImage?.bitmap ?: if (isLoading) preCapturedThumb else null
    val effectiveMinZoom = minOf(0.25f, latestFitScale)
    val effectiveScale = when (zoomMode) {
        LightboxZoomMode.FIT -> latestFitScale
        LightboxZoomMode.ACTUAL_100 -> 1.0f
        LightboxZoomMode.CUSTOM -> clampLightboxZoom(customScale, minZoom = effectiveMinZoom)
    }

    fun zoomBy(factor: Float, fitScale: Float = latestFitScale) {
        if (displayBitmap == null) return
        val minZoom = minOf(0.25f, fitScale)
        val base = when (zoomMode) {
            LightboxZoomMode.FIT -> fitScale
            LightboxZoomMode.ACTUAL_100 -> 1.0f
            LightboxZoomMode.CUSTOM -> clampLightboxZoom(customScale, minZoom = minZoom)
        }
        customScale = clampLightboxZoom(base * factor, minZoom = minZoom)
        zoomMode = LightboxZoomMode.CUSTOM
    }

    fun toggleFitAndActual() {
        if (displayBitmap == null) return
        panOffset = Offset.Zero
        if (zoomMode == LightboxZoomMode.FIT) {
            zoomMode = LightboxZoomMode.ACTUAL_100
            customScale = 1.0f
        } else {
            zoomMode = LightboxZoomMode.FIT
            customScale = 1.0f
        }
    }

    val language = LocalAppLanguage.current
    val isDownloading = current.dedupKey in downloadingDedupKeys
    val feedback = remember(actionFeedback) { actionFeedback ?: SnifferPreviewActionFeedback() }
    fun copyUrl() {
        onCopyUrl(current)
        if (actionFeedback == null) feedback.show(current.dedupKey, I18nCatalog.tr(language, "已复制"))
    }
    fun downloadImage() {
        onDownload(current)
        if (actionFeedback == null) feedback.show(current.dedupKey, I18nCatalog.tr(language, "已加入下载队列"))
    }

    val metaLine = remember(loadedImage, current, localFile, language) {
        val loaded = loadedImage
        if (loaded != null) {
            buildList {
                add("${loaded.originalWidth} × ${loaded.originalHeight}")
                if (loaded.formatLabel.isNotBlank()) add(loaded.formatLabel)
                if (loaded.byteSize > 0L) add(Format.formatBytes(loaded.byteSize))
                if (localFile != null) add(I18nCatalog.tr(language, "本地已保存"))
            }.joinToString(" · ")
        } else {
            buildList {
                if (current.formatBadge.isNotBlank()) add(localizeSnifferBadge(language, current.formatBadge))
                if (current.contentLength > 0L) add(Format.formatBytes(current.contentLength))
                if (localFile != null) add(I18nCatalog.tr(language, "本地已保存"))
            }.joinToString(" · ")
        }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
        val backdropInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.88f))
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            onDismissRequest()
                            true
                        }
                        Key.DirectionLeft -> {
                            if (safeIndex > 0) currentIndex = safeIndex - 1
                            true
                        }
                        Key.DirectionRight -> {
                            if (safeIndex < images.lastIndex) currentIndex = safeIndex + 1
                            true
                        }
                        Key.Equals, Key.Plus, Key.NumPadAdd -> {
                            zoomBy(1.25f)
                            true
                        }
                        Key.Minus, Key.NumPadSubtract -> {
                            zoomBy(1f / 1.25f)
                            true
                        }
                        Key.Zero, Key.NumPad0 -> {
                            toggleFitAndActual()
                            true
                        }
                        else -> false
                    }
                }
                .focusable(),
        ) {
            // 点击暗黑背景关闭灯箱
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = backdropInteraction,
                        indication = null,
                        onClick = onDismissRequest,
                    ),
            )

            Column(modifier = Modifier.fillMaxSize()) {
                // ---- 顶部信息栏 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xD9101218))
                        .pointerInput(Unit) { detectTapGestures { /* 拦截顶部栏点击穿透 */ } }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = current.suggestedFilename,
                            fontFamily = DesktopFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (metaLine.isNotEmpty()) {
                            Text(
                                text = metaLine,
                                fontSize = 12.sp,
                                style = TabularNumberStyle,
                                color = Color.White.copy(alpha = 0.84f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(0.6.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${safeIndex + 1} / ${images.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                            color = Color.White.copy(alpha = 0.90f),
                        )
                    }

                    LightboxIconButton(
                        icon = Icons.Default.Close,
                        tooltip = tr("关闭预览（Esc）"),
                        onClick = onDismissRequest,
                    )
                }
                HorizontalDivider(
                    color = Color.White.copy(alpha = 0.10f),
                    thickness = 0.6.dp,
                )

                // ---- 中央图片画布与左右翻页箭头 ----
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val stageHorizontalPadding = if (images.size > 1) 68.dp else 24.dp
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = stageHorizontalPadding, vertical = 14.dp)
                            .clipToBounds(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val viewportW = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else 0f
                        val viewportH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else 0f
                        val bmp = displayBitmap
                        val naturalW = loadedImage?.originalWidth?.takeIf { it > 0 } ?: bmp?.width ?: 0
                        val naturalH = loadedImage?.originalHeight?.takeIf { it > 0 } ?: bmp?.height ?: 0
                        val stageFitScale = computeLightboxFitScale(viewportW, viewportH, naturalW, naturalH)
                        val stageScale = when (zoomMode) {
                            LightboxZoomMode.FIT -> stageFitScale
                            LightboxZoomMode.ACTUAL_100 -> 1.0f
                            LightboxZoomMode.CUSTOM -> clampLightboxZoom(customScale, minZoom = minOf(0.25f, stageFitScale))
                        }
                        val drawW = naturalW * stageScale
                        val drawH = naturalH * stageScale
                        val maxPanX = ((drawW - viewportW) / 2f).coerceAtLeast(0f)
                        val maxPanY = ((drawH - viewportH) / 2f).coerceAtLeast(0f)
                        val clampedPan = Offset(
                            x = panOffset.x.coerceIn(-maxPanX, maxPanX),
                            y = panOffset.y.coerceIn(-maxPanY, maxPanY),
                        )
                        SideEffect {
                            latestFitScale = stageFitScale
                            // 缩小时保留校正后的位置，避免再放大时旧偏移跳回来。
                            panOffset = clampedPan
                        }
                        val canPan = maxPanX > 0.5f || maxPanY > 0.5f
                        val imageBounds = if (bmp != null && drawW > 0f && drawH > 0f) {
                            val left = (viewportW - drawW) / 2f + clampedPan.x
                            val top = (viewportH - drawH) / 2f + clampedPan.y
                            Rect(left, top, left + drawW, top + drawH)
                        } else {
                            Rect.Zero
                        }

                        val currentMaxPanX by rememberUpdatedState(maxPanX)
                        val currentMaxPanY by rememberUpdatedState(maxPanY)
                        val currentStageFitScale by rememberUpdatedState(stageFitScale)
                        val currentZoomBy by rememberUpdatedState<(Float, Float) -> Unit> { factor, fitScale ->
                            zoomBy(factor, fitScale)
                        }
                        val currentBounds by rememberUpdatedState(imageBounds)
                        val currentHasBitmap by rememberUpdatedState(bmp != null)
                        val currentToggle by rememberUpdatedState { toggleFitAndActual() }
                        val currentDismiss by rememberUpdatedState(onDismissRequest)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerHoverIcon(if (canPan) PointerIcon.Hand else PointerIcon.Default)
                                .onPointerEvent(PointerEventType.Scroll) { event ->
                                    if (!currentHasBitmap) return@onPointerEvent
                                    val deltaY = event.changes.fold(0f) { acc, change -> acc + change.scrollDelta.y }
                                    if (deltaY != 0f) {
                                        event.changes.forEach { it.consume() }
                                        val factor = if (deltaY < 0f) 1.15f else 1f / 1.15f
                                        currentZoomBy(factor, currentStageFitScale)
                                    }
                                }
                                .pointerInput(safeIndex, current.dedupKey) {
                                    detectDragGestures { change, dragAmount ->
                                        if (currentMaxPanX > 0.5f || currentMaxPanY > 0.5f) {
                                            change.consume()
                                            val baseX = panOffset.x.coerceIn(-currentMaxPanX, currentMaxPanX)
                                            val baseY = panOffset.y.coerceIn(-currentMaxPanY, currentMaxPanY)
                                            panOffset = Offset(
                                                x = (baseX + dragAmount.x).coerceIn(-currentMaxPanX, currentMaxPanX),
                                                y = (baseY + dragAmount.y).coerceIn(-currentMaxPanY, currentMaxPanY),
                                            )
                                        }
                                    }
                                }
                                .pointerInput(safeIndex, current.dedupKey) {
                                    detectTapGestures(
                                        onTap = { tapOffset ->
                                            if (!currentBounds.contains(tapOffset)) {
                                                currentDismiss()
                                            }
                                        },
                                        onDoubleTap = { tapOffset ->
                                            if (currentHasBitmap && currentBounds.contains(tapOffset)) {
                                                currentToggle()
                                            }
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null) {
                                val alphaFormat = remember(loadedImage?.formatLabel, current.extension) {
                                    val fmt = (loadedImage?.formatLabel ?: current.extension).uppercase(Locale.ROOT)
                                    fmt in setOf("PNG", "WEBP", "GIF", "SVG", "ICO", "AVIF", "HEIF")
                                }
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val left = (size.width - drawW) / 2f + clampedPan.x
                                    val top = (size.height - drawH) / 2f + clampedPan.y
                                    val dstW = drawW.roundToInt().coerceAtLeast(1)
                                    val dstH = drawH.roundToInt().coerceAtLeast(1)
                                    val filterQuality = if (drawW < bmp.width * 0.5f || drawH < bmp.height * 0.5f) {
                                        FilterQuality.Medium
                                    } else {
                                        FilterQuality.High
                                    }

                                    if (alphaFormat) {
                                        val visLeft = left.coerceAtLeast(0f)
                                        val visTop = top.coerceAtLeast(0f)
                                        val visRight = (left + drawW).coerceAtMost(size.width)
                                        val visBottom = (top + drawH).coerceAtMost(size.height)
                                        if (visRight > visLeft && visBottom > visTop) {
                                            clipRect(visLeft, visTop, visRight, visBottom) {
                                                drawRect(
                                                    color = Color(0xFF20232C),
                                                    topLeft = Offset(left, top),
                                                    size = Size(drawW, drawH),
                                                )
                                                val cellPx = 16.dp.toPx().coerceAtLeast(12f)
                                                val firstCol = ((visLeft - left) / cellPx).toInt().coerceAtLeast(0)
                                                val lastCol = ((visRight - left) / cellPx).toInt()
                                                val firstRow = ((visTop - top) / cellPx).toInt().coerceAtLeast(0)
                                                val lastRow = ((visBottom - top) / cellPx).toInt()
                                                for (row in firstRow..lastRow) {
                                                    val cellTop = top + row * cellPx
                                                    val cellH = minOf(cellPx, top + drawH - cellTop)
                                                    if (cellH <= 0f) continue
                                                    for (col in firstCol..lastCol) {
                                                        if ((row + col) % 2 == 0) continue
                                                        val cellLeft = left + col * cellPx
                                                        val cellW = minOf(cellPx, left + drawW - cellLeft)
                                                        if (cellW <= 0f) continue
                                                        drawRect(
                                                            color = Color(0xFF2B2F3B),
                                                            topLeft = Offset(cellLeft, cellTop),
                                                            size = Size(cellW, cellH),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    drawImage(
                                        image = bmp,
                                        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                                        dstSize = IntSize(dstW, dstH),
                                        filterQuality = filterQuality,
                                    )
                                    drawRect(
                                        color = Color.White.copy(alpha = 0.12f),
                                        topLeft = Offset(left, top),
                                        size = Size(drawW, drawH),
                                        style = Stroke(width = 1f),
                                    )
                                }

                                if (isLoading) {
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(Color(0xD612151E))
                                            .border(0.7.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            color = AppleColors.AccentDark,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = tr("正在加载高清原图…"),
                                            fontFamily = DesktopFontFamily,
                                            fontSize = 12.sp,
                                            color = Color.White.copy(alpha = 0.90f),
                                        )
                                    }
                                }
                            } else if (isLoading) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        color = AppleColors.AccentDark,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(30.dp),
                                    )
                                    Text(
                                        text = tr("正在加载高清原图…"),
                                        fontFamily = DesktopFontFamily,
                                        fontSize = 12.5.sp,
                                        color = Color.White.copy(alpha = 0.88f),
                                    )
                                }
                            } else if (loadError != null) {
                                Column(
                                    modifier = Modifier
                                        .widthIn(max = 420.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xEB171A23))
                                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                                        .pointerInput(Unit) { detectTapGestures { /* 拦截卡片内点击 */ } }
                                        .padding(horizontal = 24.dp, vertical = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.BrokenImage,
                                        contentDescription = null,
                                        tint = AppleColors.SystemRed.copy(alpha = 0.90f),
                                        modifier = Modifier.size(34.dp),
                                    )
                                    Text(
                                        text = tr("原图加载失败"),
                                        fontFamily = DesktopFontFamily,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                    )
                                    Text(
                                        text = localizeSnifferDynamicMessage(language, loadError.orEmpty()),
                                        fontFamily = DesktopFontFamily,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        color = Color.White.copy(alpha = 0.84f),
                                        textAlign = TextAlign.Center,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        LightboxDockButton(
                                            icon = Icons.Default.Refresh,
                                            label = tr("重试"),
                                            accent = true,
                                            onClick = { reloadNonce++ },
                                        )
                                        LightboxDockButton(
                                            icon = Icons.Default.Download,
                                            label = if (isDownloading) tr("队列中") else tr("下载原图"),
                                            enabled = !isDownloading,
                                            onClick = { downloadImage() },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (images.size > 1) {
                        LightboxNavArrow(
                            icon = Icons.Default.ChevronLeft,
                            tooltip = tr("上一张（←）"),
                            enabled = safeIndex > 0,
                            onClick = { if (safeIndex > 0) currentIndex = safeIndex - 1 },
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 14.dp),
                        )
                        LightboxNavArrow(
                            icon = Icons.Default.ChevronRight,
                            tooltip = tr("下一张（→）"),
                            enabled = safeIndex < images.lastIndex,
                            onClick = { if (safeIndex < images.lastIndex) currentIndex = safeIndex + 1 },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 14.dp),
                        )
                    }
                }

                // ---- 底部悬浮控制坞 ----
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val dockShape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .clip(dockShape)
                            .background(Color(0xE6141720))
                            .border(0.8.dp, Color.White.copy(alpha = 0.14f), dockShape)
                            .pointerInput(Unit) { detectTapGestures { /* 拦截控制坞点击穿透 */ } }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (images.size > 1) {
                            LightboxIconButton(
                                icon = Icons.Default.ChevronLeft,
                                tooltip = tr("上一张（←）"),
                                enabled = safeIndex > 0,
                                onClick = { if (safeIndex > 0) currentIndex = safeIndex - 1 },
                            )
                            LightboxIconButton(
                                icon = Icons.Default.ChevronRight,
                                tooltip = tr("下一张（→）"),
                                enabled = safeIndex < images.lastIndex,
                                onClick = { if (safeIndex < images.lastIndex) currentIndex = safeIndex + 1 },
                            )
                            LightboxDockDivider()
                        }

                        LightboxIconButton(
                            icon = Icons.Default.ZoomOut,
                            tooltip = tr("缩小（-）"),
                            enabled = displayBitmap != null && effectiveScale > effectiveMinZoom + 0.001f,
                            onClick = { zoomBy(1f / 1.25f) },
                        )
                        Text(
                            text = "${(effectiveScale * 100f).roundToInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                            color = Color.White.copy(alpha = 0.88f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(46.dp),
                        )
                        LightboxIconButton(
                            icon = Icons.Default.ZoomIn,
                            tooltip = tr("放大（+）"),
                            enabled = displayBitmap != null && effectiveScale < 5.99f,
                            onClick = { zoomBy(1.25f) },
                        )
                        LightboxDockButton(
                            icon = Icons.Default.FitScreen,
                            label = if (zoomMode == LightboxZoomMode.FIT) tr("1:1 原比例") else tr("适应窗口"),
                            tooltip = tr("切换适应窗口 / 1:1 原比例（快捷键 0 / 双击画面）"),
                            enabled = displayBitmap != null,
                            onClick = { toggleFitAndActual() },
                        )

                        LightboxDockDivider()

                        LightboxDockButton(
                            icon = Icons.Default.ContentCopy,
                            label = tr("复制直链"),
                            onClick = { copyUrl() },
                        )

                        if (localFile != null) {
                            Row(
                                modifier = Modifier
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AppleColors.AccentDark.copy(alpha = 0.16f))
                                    .border(0.6.dp, AppleColors.AccentDark.copy(alpha = 0.36f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = AppleColors.AccentDark,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = tr("已保存"),
                                    fontFamily = DesktopFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppleColors.AccentDark,
                                )
                            }
                        } else {
                            LightboxDockButton(
                                icon = Icons.Default.Download,
                                label = if (isDownloading) tr("队列中") else tr("下载原图"),
                                enabled = !isDownloading,
                                accent = true,
                                onClick = { downloadImage() },
                            )
                        }
                        feedback.Label(current.dedupKey, Color.White.copy(alpha = 0.88f))
                    }
                }
            }
        }
    }
}

private fun formatLightboxError(rawMessage: String?, language: AppLanguage = AppLanguage.ZH_CN): String {
    val msg = rawMessage?.trim().orEmpty()
    if (msg.contains("401") || msg.contains("403")) {
        return I18nCatalog.tr(language, "图片访问被拒绝（401/403），登录态可能已过期或存在防盗链，可点「弹窗登录并重抓」后再试")
    }
    return if (msg.isBlank()) {
        I18nCatalog.tr(language, "原图加载失败，可点「重试」或先下载到本地查看")
    } else {
        localizeSnifferDynamicMessage(language, msg)
    }
}

@Composable
private fun LightboxDockDivider() {
    Spacer(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .width(1.dp)
            .height(16.dp)
            .background(Color.White.copy(alpha = 0.14f)),
    )
}

@Composable
private fun LightboxIconButton(
    icon: ImageVector,
    tooltip: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered && enabled) Color.White.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "lightbox_icon_bg",
    )
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.28f)
        hovered -> Color.White
        else -> Color.White.copy(alpha = 0.86f)
    }
    AppTooltip(text = tooltip) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .desktopPressScale(interaction, enabled = enabled, targetScale = 0.94f)
                .clip(RoundedCornerShape(8.dp))
                .background(bg)
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = tooltip,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun LightboxDockButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tooltip: String = "",
    enabled: Boolean = true,
    accent: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            accent && !enabled -> AppleColors.AccentDark.copy(alpha = 0.32f)
            accent && hovered -> Color(0xFF4AD96E)
            accent -> AppleColors.AccentDark
            hovered && enabled -> Color.White.copy(alpha = 0.16f)
            else -> Color.White.copy(alpha = 0.08f)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "lightbox_dock_btn_bg",
    )
    val fg = when {
        accent -> Color(0xFF051C0B)
        !enabled -> Color.White.copy(alpha = 0.30f)
        else -> Color.White.copy(alpha = 0.92f)
    }
    val shape = RoundedCornerShape(8.dp)
    AppTooltip(text = tooltip) {
        Row(
            modifier = Modifier
                .height(30.dp)
                .desktopPressScale(interaction, enabled = enabled, targetScale = 0.96f)
                .clip(shape)
                .background(bg)
                .then(
                    if (accent) Modifier else Modifier.border(0.6.dp, Color.White.copy(alpha = 0.14f), shape),
                )
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LightboxNavArrow(
    icon: ImageVector,
    tooltip: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> Color(0x55141720)
            hovered -> Color(0xE6222736)
            else -> Color(0xBA141720)
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "lightbox_nav_bg",
    )
    Box(modifier = modifier) {
        AppTooltip(text = tooltip) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .desktopPressScale(interaction, enabled = enabled, targetScale = 0.93f)
                    .clip(CircleShape)
                    .background(bg)
                    .border(
                        width = 0.8.dp,
                        color = Color.White.copy(alpha = if (enabled) 0.18f else 0.07f),
                        shape = CircleShape,
                    )
                    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                    .then(
                        if (enabled) Modifier else Modifier.pointerInput(Unit) {
                            detectTapGestures { /* 禁用的箭头也不能点穿到背景。 */ }
                        },
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = tooltip,
                    tint = Color.White.copy(alpha = if (enabled) 0.92f else 0.25f),
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
