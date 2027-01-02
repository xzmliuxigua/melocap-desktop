package com.liverec.desktop.ui.player
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.player.PlaybackAbRepeat
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.player.PlaybackBookmark
import com.liverec.desktop.player.countActiveDanmakuFilters
import com.liverec.desktop.player.findNearestBookmarkInPixels
import com.liverec.desktop.player.formatDanmakuStyleBrief
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlin.math.abs
import kotlin.math.roundToInt

data class SeekBarHoverState(
    val positionMillis: Long,
    val anchorX: Float,
    val bookmark: PlaybackBookmark? = null,
)

internal fun resolveSeekBarHover(
    hoverX: Float?,
    barWidthPx: Float,
    durationMillis: Long,
    bookmarks: List<PlaybackBookmark>,
    hitRadiusPx: Float,
): SeekBarHoverState? {
    if (hoverX == null || barWidthPx <= 0f || durationMillis <= 0L) return null
    val clampedX = hoverX.coerceIn(0f, barWidthPx)
    val nearest = findNearestBookmarkInPixels(
        bookmarks = bookmarks,
        hoverX = clampedX,
        durationMillis = durationMillis,
        widthPx = barWidthPx,
        hitRadiusPx = hitRadiusPx,
    )
    if (nearest != null) {
        val bmX = barWidthPx * (nearest.positionMs.toFloat() / durationMillis.toFloat()).coerceIn(0f, 1f)
        return SeekBarHoverState(
            positionMillis = nearest.positionMs,
            anchorX = bmX,
            bookmark = nearest,
        )
    }
    val pos = ((clampedX / barWidthPx) * durationMillis).toLong().coerceIn(0L, durationMillis)
    return SeekBarHoverState(
        positionMillis = pos,
        anchorX = clampedX,
        bookmark = null,
    )
}

private fun findNearestGiftMarker(
    markers: List<GiftHighlightMarker>,
    x: Float,
    widthPx: Float,
    durationMillis: Long,
    tolerancePx: Float,
): GiftHighlightMarker? {
    if (!x.isFinite() || widthPx <= 0f || durationMillis <= 0L || markers.isEmpty()) return null
    return markers.minByOrNull {
        abs(it.atMillis.toFloat() / durationMillis * widthPx - x)
    }?.takeIf {
        abs(it.atMillis.toFloat() / durationMillis * widthPx - x) <= tolerancePx
    }
}

private fun seekMillisAtX(
    x: Float,
    widthPx: Float,
    durationMillis: Long,
): Long {
    if (!x.isFinite() || widthPx <= 0f || durationMillis <= 0L) return 0L
    val clampedX = x.coerceIn(0f, widthPx)
    return ((clampedX / widthPx) * durationMillis).toLong().coerceIn(0L, durationMillis)
}

private sealed interface SeekBarGestureOutcome {
    data object Cancelled : SeekBarGestureOutcome
    data class TapUp(val position: Offset) : SeekBarGestureOutcome
    data class DragStarted(val position: Offset) : SeekBarGestureOutcome
    data object LeftGiftTarget : SeekBarGestureOutcome
}

private suspend fun AwaitPointerEventScope.awaitSeekBarGestureOutcome(
    pointerId: PointerId,
    downPosition: Offset,
    touchSlop: Float,
    stopOnRadialSlop: Boolean,
    trackPrimaryButton: Boolean,
): SeekBarGestureOutcome {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointerId }
            ?: return SeekBarGestureOutcome.Cancelled
        if (trackPrimaryButton && event.buttons.isSecondaryPressed) {
            return SeekBarGestureOutcome.Cancelled
        }
        val primaryReleased = !change.pressed || (trackPrimaryButton && !event.buttons.isPrimaryPressed)
        if (primaryReleased) {
            if (change.isConsumed) return SeekBarGestureOutcome.Cancelled
            change.consume()
            return SeekBarGestureOutcome.TapUp(change.position)
        }
        if (change.isConsumed) return SeekBarGestureOutcome.Cancelled
        if (abs(change.position.x - downPosition.x) >= touchSlop) {
            change.consume()
            return SeekBarGestureOutcome.DragStarted(change.position)
        }
        if (stopOnRadialSlop && (change.position - downPosition).getDistance() >= touchSlop) {
            return SeekBarGestureOutcome.LeftGiftTarget
        }
    }
}

private class CachedSeekGiftMarker(
    val id: String,
    val x: Float,
    val color: Color,
    val diamondPath: Path,
)

/**
 * 播放器时间轴。
 *
 * ## 拖动时为什么不实时 seek
 *
 * 每次 seek 都要杀掉并重启 ffmpeg（`-ss` 是启动参数），一次重启 100~300ms。
 * 如果拖动过程中每移动一像素就 seek，画面会疯狂闪烁、进程反复启停。
 * 所以拖动期间只更新本地预览位置，**松手才真正 seek 一次**。
 */
@Composable
fun PlayerSeekBar(
    positionMillis: Long,
    durationMillis: Long,
    abRepeat: PlaybackAbRepeat,
    bookmarks: List<PlaybackBookmark>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    giftMarkers: List<GiftHighlightMarker> = emptyList(),
    onGiftMarkerClick: ((GiftHighlightMarker) -> Unit)? = null,
    onGiftMarkerClip: ((GiftHighlightMarker) -> Unit)? = null,
    positionMillisProvider: (() -> Long)? = null,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragPreview by remember { mutableStateOf(0L) }
    val hoverXState = remember { mutableStateOf<Float?>(null) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }
    val hoverInteraction = remember { MutableInteractionSource() }
    val hoveredState = hoverInteraction.collectIsHoveredAsState()
    val activeState = remember(hoverInteraction) { derivedStateOf { hoveredState.value || dragging } }

    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 10.dp.toPx() }
    val markerTolerancePx = with(density) { 10.dp.toPx() }
    val markerRadiusPx = with(density) { 5.dp.toPx() }
    val textMeasurer = rememberTextMeasurer()
    val visibleMarkers = remember(giftMarkers, durationMillis) {
        if (durationMillis <= 0L) emptyList()
        else giftMarkers.filter { it.atMillis in 0L..durationMillis }
    }
    val latestBarWidthPx by rememberUpdatedState(barWidthPx)
    val latestDurationMillis by rememberUpdatedState(durationMillis)
    val latestBookmarks by rememberUpdatedState(bookmarks)
    val latestVisibleMarkers by rememberUpdatedState(visibleMarkers)
    val latestHitRadiusPx by rememberUpdatedState(hitRadiusPx)
    val latestMarkerTolerancePx by rememberUpdatedState(markerTolerancePx)
    // 悬停相关状态全部包裹在 derivedStateOf 中，不在 PlayerSeekBar 组合阶段解包 .value，消除鼠标移动触发的整条重组与 drawWithCache 失效。
    val hoverInfoState = remember(hoverXState) {
        derivedStateOf {
            resolveSeekBarHover(
                hoverX = hoverXState.value,
                barWidthPx = latestBarWidthPx,
                durationMillis = latestDurationMillis,
                bookmarks = latestBookmarks,
                hitRadiusPx = latestHitRadiusPx,
            )
        }
    }
    val hoverMarkerState = remember(hoverXState) {
        derivedStateOf {
            hoverXState.value?.let { x ->
                findNearestGiftMarker(
                    markers = latestVisibleMarkers,
                    x = x,
                    widthPx = latestBarWidthPx,
                    durationMillis = latestDurationMillis,
                    tolerancePx = latestMarkerTolerancePx,
                )
            }
        }
    }
    val hoverMarkerTooltipStyle = remember {
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 9.sp,
            color = Color.White,
        )
    }
    val hoverMarkerPaddingPx = with(density) { 5.dp.toPx() }
    val hoverMarkerLayoutState = remember(hoverMarkerState, hoverMarkerPaddingPx, textMeasurer) {
        derivedStateOf {
            val marker = hoverMarkerState.value ?: return@derivedStateOf null
            val maxW = (latestBarWidthPx - hoverMarkerPaddingPx * 2f).toInt().coerceAtLeast(1)
            textMeasurer.measure(
                text = "${marker.title}\n${marker.subtitle}",
                style = hoverMarkerTooltipStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                constraints = Constraints(maxWidth = maxW),
            )
        }
    }
    val dragPreviewX = if (dragging && durationMillis > 0L && barWidthPx > 0f) {
        barWidthPx * (dragPreview.toFloat() / durationMillis.toFloat()).coerceIn(0f, 1f)
    } else null
    val dragHoverInfo = remember(dragging, dragPreviewX, barWidthPx, durationMillis, bookmarks, hitRadiusPx) {
        if (!dragging || dragPreviewX == null) null
        else resolveSeekBarHover(dragPreviewX, barWidthPx, durationMillis, bookmarks, hitRadiusPx)
    }
    val latestDragHoverInfo by rememberUpdatedState(dragHoverInfo)
    val hoveredBookmarkIdState = remember(hoverInfoState) {
        derivedStateOf { (if (dragging) latestDragHoverInfo else hoverInfoState.value)?.bookmark?.id }
    }
    val activeForAnim by activeState
    val animatedTrackDpState = animateDpAsState(
        targetValue = if (activeForAnim) 6.5.dp else 4.dp,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "seekbar_track",
    )
    val animatedThumbDpState = animateDpAsState(
        targetValue = if (activeForAnim) 7.dp else 5.dp,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "seekbar_thumb",
    )

    val latestPositionMillis by rememberUpdatedState(positionMillis)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestOnGiftMarkerClick by rememberUpdatedState(onGiftMarkerClick)
    val latestOnGiftMarkerClip by rememberUpdatedState(onGiftMarkerClip)
    val fallbackPositionProvider = remember { { latestPositionMillis } }
    val effectivePositionProvider: () -> Long = positionMillisProvider ?: fallbackPositionProvider

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .onSizeChanged { barWidthPx = it.width.toFloat() }
            .hoverable(hoverInteraction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = event.changes.firstOrNull()?.position
                        val inBounds = pointer != null &&
                            size.width > 0 && size.height > 0 &&
                            pointer.x in 0f..size.width.toFloat() &&
                            pointer.y in 0f..size.height.toFloat()
                        hoverXState.value = if (event.type == PointerEventType.Exit || pointer == null || !inBounds) null else pointer.x
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val isPrimaryDown = down.type != PointerType.Mouse ||
                        (!currentEvent.buttons.isSecondaryPressed &&
                            (currentEvent.buttons.isPrimaryPressed || !currentEvent.buttons.areAnyPressed))
                    if (!isPrimaryDown) return@awaitEachGesture
                    val trackPrimaryButton = down.type == PointerType.Mouse && currentEvent.buttons.isPrimaryPressed

                    val initialDuration = latestDurationMillis
                    val initialWidth = size.width
                    if (initialDuration <= 0L || initialWidth <= 0) return@awaitEachGesture

                    val pointerId = down.id
                    val downPosition = down.position
                    val touchSlop = viewConfiguration.touchSlop
                    val downGiftMarker = findNearestGiftMarker(
                        markers = latestVisibleMarkers,
                        x = downPosition.x,
                        widthPx = initialWidth.toFloat(),
                        durationMillis = initialDuration,
                        tolerancePx = latestMarkerTolerancePx,
                    )

                    var dragCompleted = false
                    var finalDragTarget = 0L

                    try {
                        val outcome: SeekBarGestureOutcome = if (downGiftMarker != null && latestOnGiftMarkerClip != null) {
                            val timed = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                awaitSeekBarGestureOutcome(
                                    pointerId = pointerId,
                                    downPosition = downPosition,
                                    touchSlop = touchSlop,
                                    stopOnRadialSlop = true,
                                    trackPrimaryButton = trackPrimaryButton,
                                )
                            }
                            when (timed) {
                                null -> {
                                    if (latestDurationMillis > 0L &&
                                        latestVisibleMarkers.any { it.id == downGiftMarker.id }
                                    ) {
                                        latestOnGiftMarkerClip?.invoke(downGiftMarker)
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            if (trackPrimaryButton && event.buttons.isSecondaryPressed) break
                                            val primaryStillPressed = if (trackPrimaryButton) {
                                                event.buttons.isPrimaryPressed && event.changes.any { it.pressed }
                                            } else {
                                                event.changes.any { it.pressed }
                                            }
                                            event.changes.forEach { it.consume() }
                                            if (!primaryStillPressed) break
                                        }
                                    }
                                    SeekBarGestureOutcome.Cancelled
                                }
                                SeekBarGestureOutcome.LeftGiftTarget -> {
                                    awaitSeekBarGestureOutcome(
                                        pointerId = pointerId,
                                        downPosition = downPosition,
                                        touchSlop = touchSlop,
                                        stopOnRadialSlop = false,
                                        trackPrimaryButton = trackPrimaryButton,
                                    )
                                }
                                else -> timed
                            }
                        } else {
                            awaitSeekBarGestureOutcome(
                                pointerId = pointerId,
                                downPosition = downPosition,
                                touchSlop = touchSlop,
                                stopOnRadialSlop = false,
                                trackPrimaryButton = trackPrimaryButton,
                            )
                        }

                        when (outcome) {
                            is SeekBarGestureOutcome.TapUp -> {
                                val dur = latestDurationMillis
                                val width = size.width
                                val tapMarginPx = 16.dp.toPx()
                                val inVerticalBounds = outcome.position.y in (-tapMarginPx)..(size.height + tapMarginPx)
                                if (inVerticalBounds && dur > 0L && width > 0) {
                                    val giftMarker = findNearestGiftMarker(
                                        markers = latestVisibleMarkers,
                                        x = outcome.position.x,
                                        widthPx = width.toFloat(),
                                        durationMillis = dur,
                                        tolerancePx = latestMarkerTolerancePx,
                                    )
                                    val onGiftClick = latestOnGiftMarkerClick
                                    if (giftMarker != null && onGiftClick != null) {
                                        onGiftClick(giftMarker)
                                    } else {
                                        val hit = resolveSeekBarHover(
                                            hoverX = outcome.position.x,
                                            barWidthPx = width.toFloat(),
                                            durationMillis = dur,
                                            bookmarks = latestBookmarks,
                                            hitRadiusPx = latestHitRadiusPx,
                                        )
                                        val target = hit?.bookmark?.positionMs
                                            ?: seekMillisAtX(outcome.position.x, width.toFloat(), dur)
                                        latestOnSeek(target)
                                    }
                                }
                            }
                            is SeekBarGestureOutcome.DragStarted -> {
                                val startDur = latestDurationMillis
                                val startWidth = size.width
                                if (startDur > 0L && startWidth > 0) {
                                    dragging = true
                                    finalDragTarget = seekMillisAtX(outcome.position.x, startWidth.toFloat(), startDur)
                                    dragPreview = finalDragTarget
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        if (change.isConsumed) break
                                        if (trackPrimaryButton && event.buttons.isSecondaryPressed) break
                                        val dur = latestDurationMillis
                                        val width = size.width
                                        val primaryReleased = !change.pressed ||
                                            (trackPrimaryButton && !event.buttons.isPrimaryPressed)
                                        if (primaryReleased) {
                                            if (dur > 0L && width > 0) {
                                                finalDragTarget = seekMillisAtX(change.position.x, width.toFloat(), dur)
                                                dragPreview = finalDragTarget
                                            }
                                            change.consume()
                                            dragCompleted = true
                                            break
                                        }
                                        if (change.position != change.previousPosition) {
                                            if (dur > 0L && width > 0) {
                                                finalDragTarget = seekMillisAtX(change.position.x, width.toFloat(), dur)
                                                dragPreview = finalDragTarget
                                            }
                                            change.consume()
                                        }
                                    }
                                }
                            }
                            SeekBarGestureOutcome.Cancelled,
                            SeekBarGestureOutcome.LeftGiftTarget,
                            -> Unit
                        }
                    } finally {
                        dragging = false
                    }

                    if (dragCompleted && latestDurationMillis > 0L) {
                        latestOnSeek(finalDragTarget)
                    }
                }
            }
    ) {
        val accentColor = EditorColors.Accent
        val liveMarkerColor = StatusColors.Live
        val playbackMarkerColor = EditorColors.SnapGuide
        val autoPeakMarkerColor = StatusColors.Queued
        val activeDrag = dragging
        val activeDragPreview = dragPreview
        val latestDragging by rememberUpdatedState(activeDrag)
        val latestDragPreview by rememberUpdatedState(activeDragPreview)
        val latestAbRepeat by rememberUpdatedState(abRepeat)
        val latestHoverMarkerPaddingPx by rememberUpdatedState(hoverMarkerPaddingPx)
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .drawWithCache {
                    val cy = size.height / 2f
                    val progressBrush = Brush.horizontalGradient(
                        colors = listOf(accentColor, androidx.compose.ui.graphics.lerp(accentColor, Color.White, 0.28f)),
                        startX = 0f,
                        endX = size.width.coerceAtLeast(1f),
                    )
                    val markerCenterY = cy + 8.dp.toPx()
                    val markerStemStrokePx = 1.5.dp.toPx()
                    val hoverMarkerOutlineStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                    val tooltipCornerRadius = CornerRadius(5.dp.toPx())
                    val cachedGiftMarkers = if (durationMillis > 0L && visibleMarkers.isNotEmpty()) {
                        visibleMarkers.map { marker ->
                            val x = size.width * (marker.atMillis.toFloat() / durationMillis).coerceIn(0f, 1f)
                            val color = GiftBannerLogic.tierColorsFor(
                                marker.totalYuan,
                                if (marker.hasMember) 3 else 0,
                            ).accentBg
                            val r = markerRadiusPx
                            val diamond = Path().apply {
                                moveTo(x, markerCenterY - r)
                                lineTo(x + r, markerCenterY)
                                lineTo(x, markerCenterY + r)
                                lineTo(x - r, markerCenterY)
                                close()
                            }
                            CachedSeekGiftMarker(marker.id, x, color, diamond)
                        }
                    } else {
                        emptyList()
                    }
                    val stemTopDelta = 5.dp.toPx()
                    val stemBottomDelta = 2.dp.toPx()
                    val headCenterDelta = 6.5.dp.toPx()
                    val hoveredStemWidth = 2.4.dp.toPx()
                    val normalStemWidth = 1.8.dp.toPx()
                    val hoveredGlowRadius = 7.dp.toPx()
                    val hoveredHeadRadius = 4.2.dp.toPx()
                    val normalHeadRadius = 3.2.dp.toPx()
                    val hoveredDotRadius = 1.5.dp.toPx()
                    val normalDotRadius = 1.1.dp.toPx()
                    val thumbGlowExtra = 4.dp.toPx()
                    val thumbInnerInset = 2.dp.toPx()

                    onDrawBehind {
                        val isActiveNow = activeState.value
                        val shown = if (latestDragging) latestDragPreview else effectivePositionProvider()
                        val ratio = if (durationMillis > 0L) (shown.toFloat() / durationMillis).coerceIn(0f, 1f) else 0f
                        val trackHeight = animatedTrackDpState.value.toPx()
                        val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

                        // 底轨
                        drawRoundRect(
                            color = Color.White.copy(alpha = if (isActiveNow) 0.24f else 0.18f),
                            topLeft = Offset(0f, cy - trackHeight / 2f),
                            size = Size(size.width, trackHeight),
                            cornerRadius = radius,
                        )

                        // A-B 区间
                        val curAb = latestAbRepeat
                        if (curAb.isActive && durationMillis > 0L) {
                            val startRatio = ((curAb.startMs ?: 0L).toFloat() / durationMillis).coerceIn(0f, 1f)
                            val endRatio = ((curAb.endMs ?: 0L).toFloat() / durationMillis).coerceIn(startRatio, 1f)
                            drawRoundRect(
                                color = StatusColors.Queued.copy(alpha = 0.45f),
                                topLeft = Offset(size.width * startRatio, cy - trackHeight / 2f),
                                size = Size(size.width * (endRatio - startRatio), trackHeight),
                                cornerRadius = radius,
                            )
                        }

                        // 已播渐变进度（复用 drawWithCache 渐变画笔）
                        if (ratio > 0f) {
                            drawRoundRect(
                                brush = progressBrush,
                                topLeft = Offset(0f, cy - trackHeight / 2f),
                                size = Size(size.width * ratio, trackHeight),
                                cornerRadius = radius,
                            )
                        }

                        // 直播打点、播放书签与自动高能峰值刻度（竖签 + 顶部高亮标记头）
                        if (durationMillis > 0L && bookmarks.isNotEmpty()) {
                            val hoveredBookmarkId = hoveredBookmarkIdState.value
                            val stemTop = cy - trackHeight / 2f - stemTopDelta
                            val stemBottom = cy + trackHeight / 2f + stemBottomDelta
                            val headY = cy - trackHeight / 2f - headCenterDelta
                            bookmarks.forEach { bm ->
                                val x = size.width * (bm.positionMs.toFloat() / durationMillis).coerceIn(0f, 1f)
                                val isHoveredMarker = bm.id == hoveredBookmarkId
                                val markerColor = when (bm.source) {
                                    MarkerSource.LIVE -> liveMarkerColor
                                    MarkerSource.PLAYBACK -> playbackMarkerColor
                                    MarkerSource.AUTO_PEAK -> autoPeakMarkerColor
                                }
                                drawLine(
                                    color = markerColor.copy(alpha = if (isHoveredMarker) 1f else 0.90f),
                                    start = Offset(x, stemTop),
                                    end = Offset(x, stemBottom),
                                    strokeWidth = if (isHoveredMarker) hoveredStemWidth else normalStemWidth,
                                    cap = StrokeCap.Round,
                                )
                                val headCenter = Offset(x, headY)
                                if (isHoveredMarker) {
                                    drawCircle(
                                        color = markerColor.copy(alpha = 0.34f),
                                        radius = hoveredGlowRadius,
                                        center = headCenter,
                                    )
                                }
                                drawCircle(
                                    color = markerColor,
                                    radius = if (isHoveredMarker) hoveredHeadRadius else normalHeadRadius,
                                    center = headCenter,
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = if (isHoveredMarker) hoveredDotRadius else normalDotRadius,
                                    center = headCenter,
                                )
                            }
                        }

                        // 礼物高光菱形标记（复用 drawWithCache 缓存 Path）
                        if (cachedGiftMarkers.isNotEmpty()) {
                            val stemStartY = cy + trackHeight / 2f
                            val stemEndY = markerCenterY - markerRadiusPx
                            val hoveredId = hoverMarkerState.value?.id
                            cachedGiftMarkers.forEach { cached ->
                                drawLine(
                                    color = cached.color,
                                    start = Offset(cached.x, stemStartY),
                                    end = Offset(cached.x, stemEndY),
                                    strokeWidth = markerStemStrokePx,
                                )
                                drawPath(cached.diamondPath, cached.color)
                                if (hoveredId == cached.id) {
                                    drawPath(
                                        cached.diamondPath,
                                        Color.White.copy(alpha = 0.9f),
                                        style = hoverMarkerOutlineStroke,
                                    )
                                }
                            }
                        }

                        hoverMarkerLayoutState.value?.let { layout ->
                            val pad = latestHoverMarkerPaddingPx
                            val boxWidth = layout.size.width + pad * 2f
                            val boxHeight = layout.size.height + pad
                            val left = ((hoverXState.value ?: 0f) - boxWidth / 2f)
                                .coerceIn(0f, (size.width - boxWidth).coerceAtLeast(0f))
                            drawRoundRect(
                                color = Color(0xE622252D),
                                topLeft = Offset(left, 0f),
                                size = Size(boxWidth, boxHeight),
                                cornerRadius = tooltipCornerRadius,
                            )
                            drawText(layout, topLeft = Offset(left + pad, pad / 2f))
                        }

                        // 拖柄（悬浮/拖拽时微放大并泛柔和光晕）
                        val thumbX = size.width * ratio
                        val thumbPx = animatedThumbDpState.value.toPx()
                        if (isActiveNow) {
                            drawCircle(
                                color = accentColor.copy(alpha = 0.28f),
                                radius = thumbPx + thumbGlowExtra,
                                center = Offset(thumbX, cy),
                            )
                        }
                        drawCircle(color = Color.White, radius = thumbPx, center = Offset(thumbX, cy))
                        drawCircle(
                            color = accentColor,
                            radius = (thumbPx - thumbInnerInset).coerceAtLeast(thumbInnerInset),
                            center = Offset(thumbX, cy),
                        )
                    }
                },
        )

        SeekBarHoverBubbleSlot(
            dragging = dragging,
            dragPreview = dragPreview,
            dragPreviewX = dragPreviewX,
            dragHoverInfo = dragHoverInfo,
            hoverInfoState = hoverInfoState,
            durationMillis = durationMillis,
            barWidthPx = barWidthPx,
        )
    }
}

@Composable
private fun SeekBarHoverBubbleSlot(
    dragging: Boolean,
    dragPreview: Long,
    dragPreviewX: Float?,
    dragHoverInfo: SeekBarHoverState?,
    hoverInfoState: State<SeekBarHoverState?>,
    durationMillis: Long,
    barWidthPx: Float,
) {
    val activeTooltip = if (dragging) {
        SeekBarHoverState(
            positionMillis = dragPreview,
            anchorX = dragPreviewX ?: 0f,
            bookmark = dragHoverInfo?.bookmark,
        )
    } else {
        hoverInfoState.value
    }
    if (activeTooltip != null && durationMillis > 0L && barWidthPx > 0f) {
        SeekBarHoverBubble(hover = activeTooltip, barWidthPx = barWidthPx)
    }
}

@Composable
private fun SeekBarHoverBubble(
    hover: SeekBarHoverState,
    barWidthPx: Float,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 8.dp.roundToPx() }
    val fallbackWidthPx = with(density) { 64.dp.roundToPx() }
    val fallbackHeightPx = with(density) { 26.dp.roundToPx() }
    var bubbleSize by remember { mutableStateOf(IntSize.Zero) }

    val bm = hover.bookmark
    val markerColor = when (bm?.source) {
        MarkerSource.LIVE -> StatusColors.Live
        MarkerSource.PLAYBACK -> EditorColors.SnapGuide
        MarkerSource.AUTO_PEAK -> StatusColors.Queued
        null -> EditorColors.TextPrimary
    }
    val autoPeakBadge = when (bm?.source) {
        MarkerSource.LIVE, MarkerSource.PLAYBACK, null -> null
        MarkerSource.AUTO_PEAK -> tr("高能峰值")
    }
    // 同容器轻量绝对定位层：仅更新 placement 阶段的 offset，彻底消灭 Popup 按 anchorX 逐像素重建。
    Box(
        modifier = Modifier
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .offset {
                val maxW = barWidthPx.roundToInt().coerceAtLeast(0)
                val w = if (bubbleSize.width > 0) bubbleSize.width else fallbackWidthPx
                val h = if (bubbleSize.height > 0) bubbleSize.height else fallbackHeightPx
                val targetX = hover.anchorX.roundToInt() - w / 2
                val maxX = (maxW - w).coerceAtLeast(0)
                IntOffset(targetX.coerceIn(0, maxX), -(h + gapPx))
            }
            .onSizeChanged { bubbleSize = it },
    ) {
        Surface(
            shape = RoundedCornerShape(9.dp),
            color = EditorColors.OverlaySurface,
            border = BorderStroke(
                width = 0.8.dp,
                color = if (bm != null) markerColor.copy(alpha = 0.55f) else EditorColors.Divider,
            ),
            shadowElevation = 6.dp,
            modifier = Modifier.testTag("seekbar-hover-popup"),
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (bm != null) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(markerColor),
                    )
                }
                Text(
                    text = formatPlayerClock(hover.positionMillis),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TabularNumberStyle,
                    color = if (bm != null) markerColor else EditorColors.TextPrimary,
                )
                if (bm != null) {
                    if (autoPeakBadge != null) {
                        Text(
                            text = autoPeakBadge,
                            fontFamily = DesktopFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = markerColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(markerColor.copy(alpha = 0.16f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                    if (bm.label != autoPeakBadge) {
                        Text(
                            text = bm.label,
                            fontFamily = DesktopFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = EditorColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 播放器书签与直播打点标签管理面板内容（支持新增、跳转、改名、删除与导出章节）。
 */
@Composable
fun PlayerBookmarkMenuContent(
    bookmarks: List<PlaybackBookmark>,
    positionMillis: Long,
    onAddHere: () -> Unit,
    onJumpPrevious: () -> Unit,
    onJumpNext: () -> Unit,
    onExportChapters: () -> Unit,
    onSeek: (Long) -> Unit,
    onRename: (id: String, newLabel: String) -> Unit,
    onRemove: (id: String) -> Unit,
    onCloseMenu: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(min = 276.dp, max = 340.dp)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("标签与书签 ({0})", bookmarks.size),
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = EditorColors.TextPrimary,
            )
            Text(
                text = tr("快捷键 B"),
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                color = EditorColors.TextSecondary,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(EditorColors.AccentSoft)
                .border(0.7.dp, EditorColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable {
                    onAddHere()
                    onCloseMenu()
                }
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .testTag("player-bookmark-add"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Default.BookmarkAdd, contentDescription = null, tint = EditorColors.Accent, modifier = Modifier.size(15.dp))
            Text(
                text = tr("在此处打点 ({0})", formatPlayerClock(positionMillis)),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = EditorColors.TextPrimary,
            )
        }

        if (bookmarks.isEmpty()) {
            Text(
                text = tr("还没有打点标签（按 B 随时标记当前时刻）"),
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                color = EditorColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BookmarkQuickActionPill(
                    icon = Icons.Default.SkipPrevious,
                    label = tr("上一个 ["),
                    onClick = { onJumpPrevious(); onCloseMenu() },
                    modifier = Modifier.weight(1f),
                )
                BookmarkQuickActionPill(
                    icon = Icons.Default.SkipNext,
                    label = tr("下一个 ]"),
                    onClick = { onJumpNext(); onCloseMenu() },
                    modifier = Modifier.weight(1f),
                )
                BookmarkQuickActionPill(
                    icon = Icons.Default.ContentCopy,
                    label = tr("导出章节"),
                    accent = true,
                    onClick = { onExportChapters(); onCloseMenu() },
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(color = EditorColors.Divider)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                bookmarks.forEach { bm ->
                    PlayerBookmarkRow(
                        bookmark = bm,
                        onSeek = {
                            onSeek(bm.positionMs)
                            onCloseMenu()
                        },
                        onRename = { newLabel -> onRename(bm.id, newLabel) },
                        onRemove = { onRemove(bm.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookmarkQuickActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val shape = RoundedCornerShape(7.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (accent) EditorColors.AccentSoft else EditorColors.Raised)
            .border(0.6.dp, if (accent) EditorColors.Accent.copy(alpha = 0.45f) else EditorColors.Divider, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (accent) EditorColors.Accent else EditorColors.TextSecondary,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = label,
            fontFamily = DesktopFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent) EditorColors.Accent else EditorColors.TextPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlayerBookmarkRow(
    bookmark: PlaybackBookmark,
    onSeek: () -> Unit,
    onRename: (String) -> Unit,
    onRemove: () -> Unit,
) {
    var editing by remember(bookmark.id) { mutableStateOf(false) }
    var draft by remember(bookmark.id, bookmark.label) { mutableStateOf(bookmark.label) }
    val focusRequester = remember(bookmark.id) { FocusRequester() }
    LaunchedEffect(editing) {
        if (editing) runCatching { focusRequester.requestFocus() }
    }

    val tagColor = when (bookmark.source) {
        MarkerSource.LIVE -> StatusColors.Live
        MarkerSource.PLAYBACK -> EditorColors.SnapGuide
        MarkerSource.AUTO_PEAK -> StatusColors.Queued
    }
    val sourceLabel = when (bookmark.source) {
        MarkerSource.LIVE -> tr("直播")
        MarkerSource.PLAYBACK -> tr("书签")
        MarkerSource.AUTO_PEAK -> tr("高能峰值")
    }
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(EditorColors.Raised.copy(alpha = 0.72f))
            .border(0.6.dp, EditorColors.Divider, shape)
            .then(
                if (!editing) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onSeek)
                } else Modifier,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("player-bookmark-row:${bookmark.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = formatPlayerClock(bookmark.positionMs),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            color = tagColor,
        )
        Text(
            text = sourceLabel,
            fontFamily = DesktopFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = tagColor,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(tagColor.copy(alpha = 0.16f))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
        if (editing) {
            fun commit() {
                val trimmed = draft.trim()
                if (trimmed.isNotEmpty() && trimmed != bookmark.label) {
                    onRename(trimmed)
                } else {
                    draft = bookmark.label
                }
                editing = false
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                textStyle = TextStyle(
                    fontFamily = DesktopFontFamily,
                    fontSize = 11.5.sp,
                    color = EditorColors.TextPrimary,
                ),
                cursorBrush = SolidColor(EditorColors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .clip(RoundedCornerShape(5.dp))
                    .background(EditorColors.InputBackground)
                    .border(0.8.dp, EditorColors.Accent.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Enter -> { commit(); true }
                                Key.Escape -> { draft = bookmark.label; editing = false; true }
                                else -> false
                            }
                        } else false
                    },
            )
            PlayerIconButton(
                icon = Icons.Default.Check,
                onClick = { commit() },
                contentDescription = tr("保存标签名"),
                modifier = Modifier.size(24.dp),
            )
            PlayerIconButton(
                icon = Icons.Default.Close,
                onClick = {
                    draft = bookmark.label
                    editing = false
                },
                contentDescription = tr("取消编辑"),
                modifier = Modifier.size(24.dp),
            )
        } else {
            Text(
                text = bookmark.label,
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                color = EditorColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            PlayerIconButton(
                icon = Icons.Default.Edit,
                onClick = {
                    draft = bookmark.label
                    editing = true
                },
                contentDescription = tr("重命名标签"),
                modifier = Modifier.size(24.dp),
            )
            PlayerIconButton(
                icon = Icons.Default.Close,
                onClick = onRemove,
                contentDescription = tr("删除书签"),
                modifier = Modifier.size(24.dp),
            )
/*
                drawRoundRect(
                    color = EditorColors.Accent,
                    topLeft = Offset(0f, cy - trackHeight / 2f),
                    size = Size(size.width * ratio, trackHeight),
                    cornerRadius = radius,
                )

                bookmarks.forEach { bm ->
                    if (durationMillis > 0) {
                        val x = size.width * (bm.positionMs.toFloat() / durationMillis).coerceIn(0f, 1f)
                        drawCircle(
                            color = StatusColors.Live,
                            radius = 2.5.dp.toPx(),
                            center = Offset(x, cy - trackHeight / 2f - 5.dp.toPx()),
                        )
                    }
                }

                visibleMarkers.forEach { marker ->
                    val x = size.width * (marker.atMillis.toFloat() / durationMillis).coerceIn(0f, 1f)
                    val markerColor = GiftBannerLogic.tierColorsFor(marker.totalYuan, if (marker.hasMember) 3 else 0).accentBg
                    val r = markerRadiusPx
                    val markerCenterY = cy + 8.dp.toPx()
                    drawLine(
                        color = markerColor,
                        start = Offset(x, cy + trackHeight / 2f),
                        end = Offset(x, markerCenterY - r),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                    val diamond = Path().apply {
                        moveTo(x, markerCenterY - r)
                        lineTo(x + r, markerCenterY)
                        lineTo(x, markerCenterY + r)
                        lineTo(x - r, markerCenterY)
                        close()
                    }
                    drawPath(diamond, markerColor)
                    if (hoverMarker?.id == marker.id) {
                        drawPath(diamond, Color.White.copy(alpha = 0.9f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                    }
                }

                hoverMarker?.let { marker ->
                    val tooltip = "${marker.title}\n${marker.subtitle}"
                    val padding = 5.dp.toPx()
                    val style = TextStyle(
                        fontFamily = DesktopFontFamily,
                        fontSize = 9.sp,
                        color = Color.White,
                    )
                    val layout = textMeasurer.measure(
                        text = tooltip,
                        style = style,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 2,
                        constraints = Constraints(maxWidth = (size.width - padding * 2).toInt().coerceAtLeast(1)),
                    )
                    val boxWidth = layout.size.width + padding * 2
                    val boxHeight = layout.size.height + padding
                    val left = (hoverX - boxWidth / 2).coerceIn(0f, (size.width - boxWidth).coerceAtLeast(0f))
                    drawRoundRect(
                        color = Color(0xE622252D),
                        topLeft = Offset(left, 0f),
                        size = Size(boxWidth, boxHeight),
                        cornerRadius = CornerRadius(5.dp.toPx()),
                    )
                    drawText(layout, topLeft = Offset(left + padding, padding / 2f))
                }

                val thumbX = size.width * ratio
                drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(thumbX, cy))
                drawCircle(color = EditorColors.Accent, radius = 4.dp.toPx(), center = Offset(thumbX, cy))
            }
*/
        }
    }
}

/**
 * 控制栏用的图标按钮。
 *
 * 不直接用 `IconButton`：Material 的 IconButton 最小尺寸 48dp，
 * 播放器控制栏一排放十个就撑爆了，桌面端鼠标点击 28dp 完全够。
 */
@Composable
fun PlayerIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.44f)
        active -> EditorColors.Accent
        hovered -> Color.White
        else -> Color.White.copy(alpha = 0.88f)
    }
    val bg by animateColorAsState(
        targetValue = if (active) EditorColors.Accent.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "player_icon_bg",
    )
    var focused by remember { mutableStateOf(false) }
    val btnShape = RoundedCornerShape(8.dp)
    AppTooltip(text = contentDescription.orEmpty()) {
        Box(
            modifier = modifier
                .size(30.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = enabled,
                    hoverScale = 1.18f,
                    pressScale = 0.92f,
                    dockScaleCap = 1.24f,
                )
                .clip(btnShape)
                .background(bg)
                .cursorRevealGlass(
                    shape = btnShape,
                    enabled = enabled,
                    isDarkOverride = true,
                    tintColor = if (active) EditorColors.Accent else null,
                    fillPeakAlpha = if (active) 0.22f else 0.18f,
                    borderPeakAlpha = if (active) 0.68f else 0.56f,
                    minRadiusDp = 28.dp,
                    maxRadiusDp = 40.dp,
                )
                .border(if (focused) 1.5.dp else 0.dp, if (focused) EditorColors.Accent else Color.Transparent, btnShape)
                .onFocusChanged { focused = it.isFocused }
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .semantics { selected = active }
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
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * 播放器底栏书签与标签触发按钮：无标签时显示简洁图标按钮，有标签时附加高对比度等宽数量徽标。
 */
@Composable
fun PlayerBookmarkTriggerButton(
    count: Int,
    menuExpanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) {
        PlayerIconButton(
            icon = Icons.Default.BookmarkBorder,
            onClick = onClick,
            modifier = modifier.testTag("player-bookmark-button"),
            active = menuExpanded,
            contentDescription = tr("标签与书签（按 B 快速打点）"),
        )
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = EditorColors.Accent.copy(alpha = if (hovered || menuExpanded) 0.24f else 0.16f),
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "player_bookmark_trigger_bg",
    )
    val shape = RoundedCornerShape(8.dp)
    val description = tr("标签与书签（共 {0} 个，按 B 快速打点）", count)
    AppTooltip(text = description) {
        Row(
            modifier = modifier
                .height(30.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = true,
                    hoverScale = 1.12f,
                    pressScale = 0.93f,
                    dockScaleCap = 1.16f,
                )
                .clip(shape)
                .background(bg)
                .border(
                    width = if (focused) 1.5.dp else 0.6.dp,
                    color = if (focused) EditorColors.Accent else EditorColors.Accent.copy(alpha = 0.45f),
                    shape = shape,
                )
                .onFocusChanged { focused = it.isFocused }
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { selected = true }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 7.dp)
                .testTag("player-bookmark-button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Bookmark,
                contentDescription = description,
                tint = EditorColors.Accent,
                modifier = Modifier.size(16.dp),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(EditorColors.Accent)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
                    .testTag("player-bookmark-badge"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = count.toString(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    style = TabularNumberStyle,
                    color = EditorColors.OnAccent,
                )
            }
        }
    }
}

/**
 * 播放器顶栏弹幕快捷控制组：
 * - 左侧按钮一键开关弹幕，悬浮 Tooltip 实时汇报当前字号/透明度/区域/速度与过滤命中数；
 * - 右侧快捷按钮直达弹幕样式与过滤抽屉，存在自定义过滤规则时显示醒目小圆点徽标。
 */
@Composable
fun PlayerDanmakuQuickControls(
    enabled: Boolean,
    style: DanmakuStyleConfig,
    filter: DanmakuFilterConfig,
    filteredCount: Int,
    rawCount: Int,
    onToggleEnabled: () -> Unit,
    onOpenDanmakuSettings: () -> Unit,
    modifier: Modifier = Modifier,
    chatAdjusting: Boolean = false,
    onAdjustChatLayout: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val activeFilterCount = remember(filter) { countActiveDanmakuFilters(filter) }
    val cleanStyle = remember(style) { style.sanitized() }
    val styleBrief = remember(cleanStyle, language) { formatDanmakuStyleBrief(cleanStyle, language) }
    val toggleTooltip = buildString {
        append(if (enabled) tr("关闭弹幕") else tr("开启弹幕"))
        append(" · ")
        append(styleBrief)
        if (rawCount > 0) {
            append(tr(" · 显示 {0}/{1} 条", filteredCount, rawCount))
        }
    }
    val settingsTooltip = if (activeFilterCount > 0) {
        tr("弹幕样式与过滤（{0} · 已启用 {1} 项过滤）", styleBrief, activeFilterCount)
    } else {
        tr("弹幕样式与过滤（{0}）", styleBrief)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PlayerIconButton(
            icon = Icons.Default.ClosedCaption,
            onClick = onToggleEnabled,
            active = enabled,
            contentDescription = toggleTooltip,
            modifier = Modifier.testTag("player-danmaku-toggle"),
        )
        Box {
            PlayerIconButton(
                icon = Icons.Default.Tune,
                onClick = onOpenDanmakuSettings,
                active = activeFilterCount > 0,
                contentDescription = settingsTooltip,
                modifier = Modifier.testTag("player-danmaku-settings-trigger"),
            )
            if (activeFilterCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 4.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(EditorColors.Accent),
                )
            }
        }
        if (cleanStyle.displayMode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM && onAdjustChatLayout != null) {
            PlayerPillButton(
                text = if (chatAdjusting) tr("完成调位") else tr("调位置"),
                onClick = onAdjustChatLayout,
                active = chatAdjusting,
                tooltip = tr("直接在画面中拖拽调整聊天流位置与大小"),
                modifier = Modifier.testTag("player-danmaku-chat-adjust-quick"),
            )
        }
    }
}

/** 带文字的胶囊按钮（倍速、AB、步长这类需要显示当前值的）。 */
@Composable
fun PlayerPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    tooltip: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (active) EditorColors.Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "player_pill_bg",
    )
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.44f)
        active -> EditorColors.TextPrimary
        else -> Color.White.copy(alpha = 0.88f)
    }
    val pillShape = RoundedCornerShape(8.dp)
    AppTooltip(text = tooltip.orEmpty()) {
        Box(
            modifier = modifier
                .height(26.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = enabled,
                    hoverScale = 1.07f,
                    pressScale = 0.94f,
                    dockScaleCap = 1.10f,
                )
                .clip(pillShape)
                .background(bg)
                .cursorRevealGlass(
                    shape = pillShape,
                    enabled = enabled,
                    isDarkOverride = true,
                    tintColor = if (active) EditorColors.Accent else null,
                    fillPeakAlpha = if (active) 0.20f else 0.17f,
                    borderPeakAlpha = if (active) 0.66f else 0.54f,
                    minRadiusDp = 34.dp,
                    maxRadiusDp = 56.dp,
                )
                .border(
                    width = 0.6.dp,
                    color = if (active) EditorColors.Accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f),
                    shape = pillShape,
                )
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                )
                .padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                fontSize = 12.sp,
                style = TabularNumberStyle,
                fontWeight = FontWeight.Medium,
                color = fg,
            )
        }
    }
}

/** 时间显示：总时长 / 剩余倒计时两种模式（对齐移动端 `PlaybackTimeDisplayMode`）。 */
@Composable
fun PlayerClock(
    positionMillis: Long,
    durationMillis: Long,
    remaining: Boolean,
    modifier: Modifier = Modifier,
) {
    val text = if (remaining) {
        "-${formatPlayerClock((durationMillis - positionMillis).coerceAtLeast(0L))} / ${formatPlayerClock(durationMillis)}"
    } else {
        "${formatPlayerClock(positionMillis)} / ${formatPlayerClock(durationMillis)}"
    }
    Text(
        text = text,
        fontSize = 12.sp,
        style = TabularNumberStyle,
        color = Color.White.copy(alpha = 0.90f),
        fontWeight = FontWeight.Medium,
        modifier = modifier,
    )
}

/** 控制栏里的一组按钮之间的分隔。 */
@Composable
fun PlayerDivider() {
    Spacer(
        modifier = Modifier
            .width(1.dp)
            .height(14.dp)
            .background(Color.White.copy(alpha = 0.12f)),
    )
}

/** 顶部/底部浮层的统一渐变底，保证浅色画面上文字也能看清。 */
@Composable
fun PlayerScrim(
    modifier: Modifier = Modifier,
    top: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.background(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                colors = if (top) {
                    listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                } else {
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                },
            ),
        ),
    ) {
        content()
    }
}
