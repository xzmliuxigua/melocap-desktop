package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.liverec.desktop.ui.components.AppTooltip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 通栏时间线：工具条 + 时间标尺 + 播放头 + 主轨。
 *
 * ## 手势优先级
 *
 * 每个片段块上叠了三种手势，必须**分区**而不是叠 `detectDragGestures`：
 * 左右各 8dp 的边缘手柄只做裁剪，块主体只做换位，未移动的按下—抬起才交给 tap。
 * 手柄画在内容之上，所以指针先落进手柄就再也到不了块主体的拖动。
 *
 * ## 为什么回调里要重新取 segments
 *
 * 拖动一个片段时，指针每一帧都会回调一次，而 `segments` 可能在这期间被
 * 撤销、删除、500ms 落盘回读换掉。闭包里捕获的是创建手势那一刻的列表，
 * 用它算 `clipOffsetOf(index)` 会拿到过期位置甚至越界。所以统一走
 * `rememberUpdatedState` 读最新值。
 */
@Composable
fun TimelineView(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    playheadMs: Long,
    pxPerSecond: Float,
    magnetEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    canSplit: Boolean,
    segmentCovers: Map<String, File>,
    coverCache: CoverFrameCache,
    onSelect: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onResizeStart: () -> Unit,
    onResize: (Int, TrimEdge, Long) -> Unit,
    onResizeEnd: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onFit: (Float) -> Unit,
    onToggleMagnet: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onTrackBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    danmakuTimestamps: List<Long> = emptyList(),
    danmakuCacheKey: String = "",
) {
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val segmentsState = rememberUpdatedState(segments)
    val pxState = rememberUpdatedState(pxPerSecond)
    var viewportPx by remember { mutableFloatStateOf(0f) }

    val totalMs = totalDurationMs(segments)
    val tailPaddingPx = with(density) { 240.dp.toPx() }
    val contentWidthPx = max(TimelineMetrics.xForTime(totalMs, pxPerSecond) + tailPaddingPx, viewportPx)
    val contentWidth = with(density) { contentWidthPx.toDp() }

    Surface(
        color = EditorColors.Track,
        shape = AppDimens.RadiusCard,
        modifier = modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                        val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                        if (delta != 0f) {
                            val zoom = TimelineMetrics.zoomForPxPerSecond(pxState.value)
                            onZoomChange((zoom - delta * 0.02f).coerceIn(0f, 1f))
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }
        },
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
            TimelineToolbar(
                magnetEnabled = magnetEnabled,
                pxPerSecond = pxPerSecond,
                canUndo = canUndo,
                canRedo = canRedo,
                canSplit = canSplit,
                hasSelection = selectedIndex in segments.indices,
                onUndo = onUndo,
                onRedo = onRedo,
                onSplit = onSplit,
                onDelete = onDelete,
                onToggleMagnet = onToggleMagnet,
                onFit = { onFit(viewportPx) },
                onZoomChange = onZoomChange,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(modifier = Modifier.fillMaxSize()) {
                TrackHead(segmentCount = segments.size)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds()
                        .onSizeChanged { viewportPx = it.width.toFloat() },
                ) {
                    Column(modifier = Modifier.fillMaxHeight().horizontalScroll(scroll)) {
                        // 播放头必须在滚动内容**里面**。放在外面手动减 `scroll.value` 时，
                        // 拉长片段会让 contentWidth 变大、滚动状态被重新夹取，
                        // 两者不同步就会出现「指针移不到拉长后的位置」。
                        Column(modifier = Modifier.width(contentWidth)) {
                            TimeRuler(
                                width = contentWidth,
                                pxPerSecond = pxPerSecond,
                                viewportStartPx = scroll.value.toFloat(),
                                viewportWidthPx = viewportPx,
                                onScrubStart = onScrubStart,
                                onScrubEnd = onScrubEnd,
                                onSeek = { timeMs ->
                                    onSeek(if (magnetEnabled) {
                                        TimelineMetrics.snapTime(timeMs, boundariesOf(segmentsState.value), pxPerSecond)
                                    } else {
                                        timeMs
                                    })
                                },
                            )

                            // 弹幕密度条。放在刻度与轨道之间、同一个滚动内容里，
                            // 所以它会跟着缩放与横向滚动自然对齐。
                            if (danmakuTimestamps.isNotEmpty()) {
                                DanmakuDensityStrip(
                                    timestamps = danmakuTimestamps,
                                    totalMillis = totalMs,
                                    height = 26.dp,
                                    playheadMillis = playheadMs,
                                    onSeek = { onSeek(it) },
                                    modifier = Modifier.width(contentWidth).padding(horizontal = 1.dp),
                                )
                            }
                            Box(modifier = Modifier.width(contentWidth).height(76.dp)) {
                                TrackContent(
                                    segments = segments,
                                    segmentsState = segmentsState,
                                    selectedIndex = selectedIndex,
                                    pxPerSecond = pxPerSecond,
                                    segmentCovers = segmentCovers,
                                    coverCache = coverCache,
                                    contentWidth = contentWidth,
                                    onSelect = onSelect,
                                    onSeek = { timeMs ->
                                        onSeek(if (magnetEnabled) {
                                            TimelineMetrics.snapTime(timeMs, boundariesOf(segmentsState.value), pxPerSecond)
                                        } else {
                                            timeMs
                                        })
                                    },
                                    onScrubStart = onScrubStart,
                                    onScrubEnd = onScrubEnd,
                                    onMove = onMove,
                                    onResizeStart = onResizeStart,
                                    onResize = onResize,
                                    onResizeEnd = onResizeEnd,
                                    onTrackBounds = onTrackBounds,
                                    magnetEnabled = magnetEnabled,
                                    playheadMs = playheadMs,
                                )

                                // 跟着内容一起滚动，不再手动减 scrollPx。
                                PlayheadOverlay(
                                    playheadMs = playheadMs,
                                    pxPerSecond = pxPerSecond,
                                    onScrubStart = onScrubStart,
                                    onScrubEnd = onScrubEnd,
                                    onSeek = onSeek,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun TimelineToolbar(
    magnetEnabled: Boolean,
    pxPerSecond: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    canSplit: Boolean,
    hasSelection: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onToggleMagnet: () -> Unit,
    onFit: () -> Unit,
    onZoomChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(34.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ToolIcon(Icons.AutoMirrored.Filled.Undo, "撤销", canUndo, onUndo)
        ToolIcon(Icons.AutoMirrored.Filled.Redo, "重做", canRedo, onRedo)
        ToolIcon(Icons.Default.ContentCut, "在播放头处分割", canSplit, onSplit)
        ToolIcon(Icons.Default.Delete, "删除选中片段", hasSelection, onDelete)

        Spacer(modifier = Modifier.width(8.dp))

        TimelineToolChip("磁吸", checked = magnetEnabled, onClick = onToggleMagnet)
        TimelineToolChip("适配", checked = false, onClick = onFit, action = true)

        Spacer(modifier = Modifier.weight(1f))

        Text(
            text = "${pxPerSecond.roundToInt()} px/s",
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
        Slider(
            value = TimelineMetrics.zoomForPxPerSecond(pxPerSecond),
            onValueChange = onZoomChange,
            valueRange = 0f..1f,
            modifier = Modifier.width(140.dp).padding(start = 6.dp),
        )
    }
}

@Composable
private fun ToolIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    AppTooltip(text = description) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                modifier = Modifier.size(16.dp),
                tint = if (enabled) EditorColors.TextPrimary else EditorColors.TextSecondary.copy(alpha = 0.35f),
            )
        }
    }
}

/**
 * 开关式小胶囊。
 *
 * 注意 [checked] 与 [enabled] 是**两件事**：
 * - [checked] 只管配色（开着绿底、关着灰底）；
 * - [enabled] 只管能不能点。
 *
 * 之前两者合并成一个参数，导致磁吸一旦关掉就再也点不开。
 */
@Composable
internal fun TimelineToolChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    /** 动作按钮（如「适配」）不是开关，不该亮绿底。 */
    action: Boolean = false,
) {
    val background = when {
        action -> EditorColors.Raised
        checked -> EditorColors.Accent
        else -> EditorColors.Raised
    }
    val textColor = when {
        action -> EditorColors.Accent
        checked -> MaterialTheme.colorScheme.onPrimary
        else -> EditorColors.TextSecondary
    }
    var focused by remember { mutableStateOf(false) }
    val control = if (action) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { onClick() })
    AppTooltip(if (action) "适配：在视口中显示完整剪辑时间线" else "磁吸：拖动时对齐到临近片段边缘与播放头") {
        Box(
            modifier = Modifier
                .height(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(background)
                .border(
                    width = if (focused) 1.5.dp else if (action) 1.dp else 0.dp,
                    color = if (focused) EditorColors.TextPrimary else if (action) EditorColors.Accent.copy(alpha = 0.5f) else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                )
                .onFocusChanged { focused = it.isFocused }
                .then(control)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = if (enabled) textColor else textColor.copy(alpha = 0.35f), fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun TrackHead(segmentCount: Int) {
    Column(
        modifier = Modifier
            .width(96.dp)
            .fillMaxHeight()
            .padding(end = 6.dp)
            .background(EditorColors.Raised, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("主轨", color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(
            text = "$segmentCount 段",
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun TimeRuler(
    width: Dp,
    pxPerSecond: Float,
    viewportStartPx: Float,
    viewportWidthPx: Float,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val stepSeconds = TimelineMetrics.rulerStepSeconds(pxPerSecond)
    val stepPx = stepSeconds * pxPerSecond
    val firstPx = (viewportStartPx - 120f).coerceAtLeast(0f)
    val lastPx = viewportStartPx + viewportWidthPx + 120f
    val firstStep = (firstPx / stepPx).toInt()
    val lastStep = (lastPx / stepPx).toInt()

    Box(
        modifier = Modifier
            .width(width)
            .height(22.dp)
            .pointerInput(pxPerSecond) {
                detectTapGestures { position ->
                    onSeek(TimelineMetrics.timeForX(position.x, pxPerSecond))
                }
            }
            .pointerInput(pxPerSecond) {
                var x = 0f
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        x = offset.x
                        onScrubStart()
                        onSeek(TimelineMetrics.timeForX(x, pxPerSecond))
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        x += dragAmount
                        onSeek(TimelineMetrics.timeForX(x, pxPerSecond))
                    },
                    onDragEnd = { onScrubEnd() },
                    onDragCancel = { onScrubEnd() },
                )
            },
    ) {
        for (index in firstStep..lastStep) {
            if (index < 0) continue
            val timeMs = index.toLong() * stepSeconds * 1000L
            val xPx = TimelineMetrics.xForTime(timeMs, pxPerSecond)
            Text(
                text = TimelineMetrics.formatRulerLabel(timeMs),
                color = EditorColors.TextSecondary,
                fontSize = 10.sp,
                style = TabularNumberStyle,
                modifier = Modifier
                    .offset(x = with(LocalDensity.current) { xPx.toDp() })
                    .padding(start = 3.dp),
            )
        }
    }
}

@Composable
private fun TrackContent(
    segments: List<ClipSegment>,
    segmentsState: State<List<ClipSegment>>,
    selectedIndex: Int,
    pxPerSecond: Float,
    segmentCovers: Map<String, File>,
    coverCache: CoverFrameCache,
    contentWidth: Dp,
    onSelect: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onResizeStart: () -> Unit,
    onResize: (Int, TrimEdge, Long) -> Unit,
    onResizeEnd: () -> Unit,
    onTrackBounds: (Rect) -> Unit,
    magnetEnabled: Boolean,
    playheadMs: Long,
) {
    val density = LocalDensity.current

    // 拖动中的布局预览：哪个片段在拖、它会落到第几位、插入线画在哪。
    // -1 表示没在拖，这时回归普通排布。
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dropSlot by remember { mutableIntStateOf(-1) }
    var dropLineX by remember { mutableFloatStateOf(0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val gapPx = with(density) { 2.dp.toPx() }
    val insetPx = with(density) { 2.dp.toPx() }
    val minHitPx = with(density) { TimelineMetrics.MIN_HIT_WIDTH_DP.dp.toPx() }
    val handlePx = with(density) { 8.dp.toPx() }

    Box(
        modifier = Modifier
            .width(contentWidth)
            .height(76.dp)
            .onGloballyPositioned { onTrackBounds(it.boundsInRoot()) }
            .background(EditorColors.Background, RoundedCornerShape(8.dp))
            .pointerInput(pxPerSecond) {
                detectTapGestures { position ->
                    onSeek(TimelineMetrics.timeForX(position.x, pxPerSecond))
                }
            }
            .pointerInput(pxPerSecond) {
                var x = 0f
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        x = offset.x
                        onScrubStart()
                        onSeek(TimelineMetrics.timeForX(x, pxPerSecond))
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        x += dragAmount
                        onSeek(TimelineMetrics.timeForX(x, pxPerSecond))
                    },
                    onDragEnd = { onScrubEnd() },
                    onDragCancel = { onScrubEnd() },
                )
            },
    ) {
        if (segments.isEmpty()) {
            Text(
                text = "把左边的素材拖到这里，或单击素材追加到末尾",
                color = EditorColors.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
            )
        } else {
            val widthsPx = segments.map { TimelineMetrics.xForTime(it.durationMillis, pxPerSecond) }

            // 每块「原本」的左上角 x（不含被拖块的位移），落点判定与插入线都基于它。
            val homeX = FloatArray(segments.size)
            run {
                var cursor = insetPx
                segments.indices.forEach { i ->
                    homeX[i] = cursor
                    cursor += widthsPx[i] + gapPx
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                // 如果有被拖动的块，在它原本的位置画一个半透明占位轮廓，让用户看清原位在哪
                if (draggingIndex in segments.indices) {
                    val w = widthsPx[draggingIndex]
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(homeX[draggingIndex].roundToInt(), 0) }
                            .width(with(density) { w.toDp() }.coerceAtLeast(2.dp))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(EditorColors.Raised.copy(alpha = 0.35f))
                            .border(1.dp, EditorColors.Divider.copy(alpha = 0.6f), RoundedCornerShape(6.dp)),
                    )
                }

                // 渲染分两层：
                //   1) 视觉层 ClipBlock 只画方块（等比宽度），不挂任何手势；
                //   2) 交互层按 clipHitGeometry 的命中区与手柄布局，窄片段也能点中、两端也能裁。
                // 两层都包在 key(segment.id) 里，但 pointerInput 的 key 带上 index，
                // 否则换位后 composable 存活而 index 不刷新，点击会作用到错误的块。
                segments.forEachIndexed { index, segment ->
                    key(segment.id) {
                        val w = widthsPx[index]
                        val isDragged = index == draggingIndex
                        val home = homeX[index]
                        val leftPx = if (isDragged) home + dragOffsetPx else home
                        val hit = TimelineMetrics.clipHitGeometry(
                            visualLeftPx = leftPx,
                            visualWidthPx = w,
                            minHitPx = minHitPx,
                            handlePx = handlePx,
                        )

                        ClipBlock(
                            index = index,
                            segment = segment,
                            selected = index == selectedIndex,
                            width = with(density) { w.toDp() }.coerceAtLeast(2.dp),
                            cover = segmentCovers[segment.id],
                            coverCache = coverCache,
                            dragging = isDragged,
                            modifier = Modifier
                                .offset { IntOffset(leftPx.roundToInt(), 0) }
                                .zIndex(if (isDragged) 10f else 1f)
                                .fillMaxHeight(),
                        )

                        // 命中框：点击选中 + 水平拖动换位
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(hit.hitLeftPx.roundToInt(), 0) }
                                .width(with(density) { hit.hitWidthPx.toDp() })
                                .fillMaxHeight()
                                .zIndex(if (isDragged) 11f else 2f)
                                .pointerInput(segment.id, index, pxPerSecond) {
                                    var total = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            total = 0f
                                            draggingIndex = index
                                            dragOffsetPx = 0f
                                            dropSlot = index
                                            dropLineX = homeX.getOrElse(index) { 0f }
                                        },
                                        onHorizontalDrag = { change, amount ->
                                            change.consume()
                                            total += amount
                                            // 磁吸：算落点之前把被拖块左缘吸到最近接缝。
                                            // 注意：total 必须纯累加手势位移，绝对不能用 snapped 倒写回 total。
                                            // 否则单帧微小位移（1~2px）永远小于 12px 阈值，片段会陷入磁吸陷阱永远拖不出来。
                                            val rawLeft = homeX[index] + total
                                            val effectiveLeft = if (magnetEnabled) {
                                                MagnetSnap.snapDropX(
                                                    draggedLeftPx = rawLeft,
                                                    seams = MagnetSnap.dropSeams(
                                                        homeX = homeX,
                                                        widthsPx = widthsPx,
                                                        draggingIndex = index,
                                                        gapPx = gapPx,
                                                        insetPx = insetPx,
                                                    ),
                                                )
                                            } else {
                                                rawLeft
                                            }
                                            val effectiveOffset = effectiveLeft - homeX[index]
                                            dragOffsetPx = effectiveOffset
                                            val target = TimelineMetrics.calculateDropTarget(
                                                homeX = homeX,
                                                widthsPx = widthsPx,
                                                draggingIndex = index,
                                                dragOffsetPx = effectiveOffset,
                                                gapPx = gapPx,
                                                insetPx = insetPx,
                                            )
                                            dropSlot = target.slotIndex
                                            dropLineX = target.indicatorX
                                        },
                                        onDragEnd = {
                                            val from = draggingIndex
                                            val target = dropSlot
                                            draggingIndex = -1
                                            dropSlot = -1
                                            dragOffsetPx = 0f
                                            val list = segmentsState.value
                                            if (from in list.indices && target in list.indices && target != from) {
                                                onMove(from, target)
                                            }
                                        },
                                        onDragCancel = {
                                            draggingIndex = -1
                                            dropSlot = -1
                                            dragOffsetPx = 0f
                                        },
                                    )
                                }
                                .pointerInput(segment.id, index) {
                                    detectTapGestures {
                                        onSelect(index)
                                    }
                                },
                        )

                        // 手柄：拖两端裁剪。拖动中隐藏，避免跟着命中框一起飘。
                        if (!isDragged) {
                            TrimHandle(
                                edge = TrimEdge.LEFT,
                                widthDp = with(density) { hit.handleWidthPx.toDp() },
                                pxPerSecond = pxPerSecond,
                                magnetEnabled = magnetEnabled,
                                magnetSnapshot = {
                                    val current = segmentsState.value
                                    MagnetSnap.edgeMillisOf(current, index, TrimEdge.LEFT) to
                                        MagnetSnap.trimCandidates(current, index, playheadMs)
                                },
                                modifier = Modifier
                                    .offset { IntOffset(hit.leftHandlePx.roundToInt(), 0) }
                                    .zIndex(3f),
                                onResizeStart = onResizeStart,
                                onResize = { delta -> onResize(index, TrimEdge.LEFT, delta) },
                                onResizeEnd = onResizeEnd,
                            )
                            TrimHandle(
                                edge = TrimEdge.RIGHT,
                                widthDp = with(density) { hit.handleWidthPx.toDp() },
                                pxPerSecond = pxPerSecond,
                                magnetEnabled = magnetEnabled,
                                magnetSnapshot = {
                                    val current = segmentsState.value
                                    MagnetSnap.edgeMillisOf(current, index, TrimEdge.RIGHT) to
                                        MagnetSnap.trimCandidates(current, index, playheadMs)
                                },
                                modifier = Modifier
                                    .offset { IntOffset(hit.rightHandlePx.roundToInt(), 0) }
                                    .zIndex(3f),
                                onResizeStart = onResizeStart,
                                onResize = { delta -> onResize(index, TrimEdge.RIGHT, delta) },
                                onResizeEnd = onResizeEnd,
                            )
                        }
                    }
                }

                // 插入线画在所有块之上（zIndex 15f），指示落点插槽
                if (draggingIndex in segments.indices && dropSlot >= 0) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset((dropLineX - 1.5f).roundToInt(), 0) }
                            .width(3.dp)
                            .zIndex(15f)
                            .fillMaxHeight()
                            .background(EditorColors.Accent),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClipBlock(
    index: Int,
    segment: ClipSegment,
    selected: Boolean,
    width: Dp,
    cover: File?,
    coverCache: CoverFrameCache,
    dragging: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(6.dp)
    val stroke = if (selected) EditorColors.ClipStroke else EditorColors.Divider

    Box(
        modifier = modifier
            .width(width)
            .graphicsLayer { alpha = if (dragging) 0.88f else 1f }
            .background(if (selected) EditorColors.ClipBase else EditorColors.Raised, shape)
            .border(if (dragging) 2.dp else if (selected) 2.dp else 1.dp, if (dragging) EditorColors.Accent else stroke, shape)
            .clip(shape),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (width >= 56.dp) {
                Text(
                    text = "第 ${index + 1} 段",
                    color = if (selected) EditorColors.TextPrimary else EditorColors.TextSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    style = TabularNumberStyle,
                    modifier = Modifier.background(if (selected) EditorColors.ClipBase else EditorColors.Raised)
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            Filmstrip(
                seed = segment.source.ref,
                cover = cover,
                modifier = Modifier.fillMaxSize(),
                cache = coverCache,
            )
        }

    }
}

/** 胶片条：能读到封面就平铺，读不到就画一层中性条纹（等比观感不依赖封面是否生成成功）。 */
@Composable
private fun Filmstrip(seed: String, cover: File?, modifier: Modifier, cache: CoverFrameCache) {
    val bitmap = rememberCoverBitmap(cache, video = null, still = cover)
    Box(modifier = modifier.clipToBounds()) {
        if (bitmap != null) {
            Row(modifier = Modifier.fillMaxSize()) {
                repeat(24) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxHeight().width(28.dp),
                    )
                }
            }
        } else {
            val tint = remember(seed) { EditorColors.ClipBase.copy(alpha = 0.85f) }
            Row(modifier = Modifier.fillMaxSize()) {
                repeat(24) {
                    Box(modifier = Modifier.fillMaxHeight().width(28.dp).background(tint))
                    Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(EditorColors.Background))
                }
            }
        }
    }
}

@Composable
private fun TrimHandle(
    edge: TrimEdge,
    modifier: Modifier,
    widthDp: Dp,
    pxPerSecond: Float,
    magnetEnabled: Boolean,
    /** 拖动开始时才取快照：边缘绝对位置 + 可吸附点。
     *
     * 不能在每次重组时重算 —— 拖动过程中片段时长一直在变，
     * 基准点跟着漂移的话，吸附会变成追着自己跑。 */
    magnetSnapshot: () -> Pair<Long, List<Long>>,
    onResizeStart: () -> Unit,
    onResize: (Long) -> Unit,
    onResizeEnd: () -> Unit,
) {
    Box(
        modifier = modifier
            .width(widthDp)
            .fillMaxHeight()
            .background(EditorColors.ClipStroke.copy(alpha = 0.18f))
            .pointerInput(edge, pxPerSecond, magnetEnabled) {
                var totalDragMs = 0f
                var appliedMs = 0L
                var edgeStartMillis = 0L
                var snapCandidates: List<Long> = emptyList()
                detectHorizontalDragGestures(
                    onDragStart = {
                        totalDragMs = 0f
                        appliedMs = 0L
                        val snapshot = magnetSnapshot()
                        edgeStartMillis = snapshot.first
                        snapCandidates = snapshot.second
                        onResizeStart()
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        totalDragMs += amount / pxPerSecond * 1000f
                        val rawEdge = edgeStartMillis + totalDragMs.toLong()
                        val targetEdge = if (magnetEnabled) {
                            MagnetSnap.snapEdge(
                                edgeMillis = rawEdge,
                                candidates = snapCandidates,
                                pxPerSecond = pxPerSecond,
                            )
                        } else {
                            rawEdge
                        }
                        val deltaToApply = targetEdge - (edgeStartMillis + appliedMs)
                        if (deltaToApply != 0L) {
                            onResize(deltaToApply)
                            appliedMs += deltaToApply
                        }
                    },
                    onDragEnd = { onResizeEnd() },
                    onDragCancel = { onResizeEnd() },
                )
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .height(20.dp)
                .background(EditorColors.ClipStroke, RoundedCornerShape(1.dp)),
        )
    }
}

/** 播放头手柄宽度（dp）。2dp 的线看着够，但鼠标根本抓不住。 */
private val PLAYHEAD_GRAB_WIDTH = 12.dp
private val PLAYHEAD_LINE_WIDTH = 3.dp

@Composable
private fun PlayheadOverlay(
    playheadMs: Long,
    pxPerSecond: Float,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val xPx = TimelineMetrics.xForTime(playheadMs, pxPerSecond)
    val latestPlayheadMs by rememberUpdatedState(playheadMs)
    val grabHalf = with(LocalDensity.current) { PLAYHEAD_GRAB_WIDTH.toPx() / 2f }
    val lineHalf = with(LocalDensity.current) { PLAYHEAD_LINE_WIDTH.toPx() / 2f }

    Box(modifier = Modifier.fillMaxSize().zIndex(20f)) {
        // 透明命中区：比线宽得多，鼠标落在附近就能抓住；拖它就能移动播放头。
        Box(
            modifier = Modifier
                .offset { IntOffset((xPx - grabHalf).roundToInt(), 0) }
                .width(PLAYHEAD_GRAB_WIDTH)
                .fillMaxHeight()
                .pointerInput(pxPerSecond) {
                    var x = 0f
                    detectDragGestures(
                        onDragStart = {
                            x = TimelineMetrics.xForTime(latestPlayheadMs, pxPerSecond)
                            onScrubStart()
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            x += amount.x
                            onSeek(TimelineMetrics.timeForX(x, pxPerSecond))
                        },
                        onDragEnd = { onScrubEnd() },
                        onDragCancel = { onScrubEnd() },
                    )
                },
        )
        // 竖线
        Box(
            modifier = Modifier
                .offset { IntOffset((xPx - lineHalf).roundToInt(), 0) }
                .width(PLAYHEAD_LINE_WIDTH)
                .fillMaxHeight()
                .background(EditorColors.Playhead),
        )
        // 顶部手柄
        Box(
            modifier = Modifier
                .offset { IntOffset((xPx - grabHalf).roundToInt(), 0) }
                .width(PLAYHEAD_GRAB_WIDTH)
                .height(10.dp)
                .background(EditorColors.Playhead, RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)),
        )
    }
}

private fun boundariesOf(segments: List<ClipSegment>): List<Long> {
    val result = ArrayList<Long>(segments.size + 1)
    var cursor = 0L
    result.add(0L)
    for (segment in segments) {
        cursor += segment.durationMillis
        result.add(cursor)
    }
    return result
}
