package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.EditorSubtitleItem
import com.liverec.desktop.editing.MAX_SUBTITLE_LANES
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.WaveformPeaks
import com.liverec.desktop.editing.assignSubtitleLanes
import com.liverec.desktop.editing.canSplitCueAt
import com.liverec.desktop.editing.sampleMaterialWaveformWindow
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay
import java.awt.Cursor
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 剪辑时间线工具模式（参考剪映 A 选择 / B 切割双模式）。 */
enum class EditorToolMode {
    /** 默认选择、移动与边缘裁剪模式 (A)。 */
    SELECT,

    /** 剃刀切割模式：点击视频片段或字幕块直接在此处一刀切开 (B)。 */
    RAZOR,
}

/** 单个字幕子轨高度（dp）。 */
internal val SUBTITLE_LANE_HEIGHT_DP: Dp = 32.dp

/** 多层重叠字幕子轨间距（dp）。 */
internal val SUBTITLE_LANE_GAP_DP: Dp = 2.dp

/** 计算给定字幕轨道实际渲染高度（dp），空轨或单层均占 34dp 保持轨道整齐稳定。 */
internal fun subtitleTrackHeightDp(laneCount: Int): Dp {
    val safeLanes = laneCount.coerceIn(1, MAX_SUBTITLE_LANES)
    return SUBTITLE_LANE_HEIGHT_DP * safeLanes + SUBTITLE_LANE_GAP_DP * (safeLanes - 1) + 2.dp
}

/**
 * 视口虚拟化独立字幕轨（参考剪映文字/字幕轨）：
 * - 支持多子轨自动避让（重叠字幕不互相盖死）；
 * - 单击选中并定位到播放头；双击直接就地编辑原文（带焦点守卫）；
 * - 拖拽主体整体移动时间位置、拖左右边缘调时长，接入跨轨磁吸参考线；
 * - 剃刀模式下单击字幕块任意位置直接一分为二；
 * - 右键支持编辑、分割、合并下一条、删除及空轨新建字幕。
 */
@Composable
internal fun SubtitleTrackContent(
    items: List<EditorSubtitleItem>,
    selectedSubtitleId: String?,
    laneCount: Int,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    toolMode: EditorToolMode,
    locked: Boolean,
    hidden: Boolean,
    seamsMillisState: State<List<Long>>,
    danmakuPeakMillisState: State<List<Long>>,
    isMagnetActive: () -> Boolean,
    readPlayheadMs: () -> Long,
    onSnapGuide: (Long?) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onSeek: (Long) -> Unit,
    onEditGestureStart: () -> Unit,
    onEditGestureEnd: () -> Unit,
    onMoveSubtitleFromOrigin: (id: String, totalDeltaMs: Long) -> Unit,
    onTrimSubtitleFromOrigin: (id: String, edge: TrimEdge, totalDeltaMs: Long) -> Unit,
    onCommitInlineText: (id: String, source: String) -> Unit,
    onSplitSubtitleAt: (id: String, millis: Long) -> Unit,
    onMergeNextSubtitle: (id: String) -> Unit,
    onDeleteSubtitle: (id: String) -> Unit,
    onAddSubtitleAt: (millis: Long) -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val language = LocalAppLanguage.current
    val assignments = remember(items) { assignSubtitleLanes(items, MAX_SUBTITLE_LANES) }
    val scrollPx = scrollPxState.value
    val effectiveViewport = if (viewportWidthPx > 0f) viewportWidthPx else 1280f
    val minX = scrollPx - 120f
    val maxX = scrollPx + effectiveViewport + 120f

    val latestItems by rememberUpdatedState(items)
    val latestPx by rememberUpdatedState(pxPerSecond)
    val latestToolMode by rememberUpdatedState(toolMode)
    val latestLocked by rememberUpdatedState(locked)
    val latestIsMagnet by rememberUpdatedState(isMagnetActive)
    val latestReadPlayhead by rememberUpdatedState(readPlayheadMs)
    val latestOnSnapGuide by rememberUpdatedState(onSnapGuide)
    val latestOnSelect by rememberUpdatedState(onSelectSubtitle)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestOnGestureStart by rememberUpdatedState(onEditGestureStart)
    val latestOnGestureEnd by rememberUpdatedState(onEditGestureEnd)
    val latestOnMove by rememberUpdatedState(onMoveSubtitleFromOrigin)
    val latestOnTrim by rememberUpdatedState(onTrimSubtitleFromOrigin)
    val latestOnCommitText by rememberUpdatedState(onCommitInlineText)
    val latestOnSplit by rememberUpdatedState(onSplitSubtitleAt)
    val latestOnMerge by rememberUpdatedState(onMergeNextSubtitle)
    val latestOnDelete by rememberUpdatedState(onDeleteSubtitle)
    val latestOnAdd by rememberUpdatedState(onAddSubtitleAt)
    val latestOnTextEditing by rememberUpdatedState(onTextEditingChange)

    var editingSubtitleId by remember { mutableStateOf<String?>(null) }
    var activeGestureSubtitleId by remember { mutableStateOf<String?>(null) }
    var emptyRightClickMs by remember { mutableLongStateOf(0L) }
    var trackCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val handleWidthDp = 6.dp
    val handleWidthPx = with(density) { handleWidthDp.toPx() }
    val minHitPx = with(density) { TimelineMetrics.MIN_HIT_WIDTH_DP.dp.toPx() }
    val trackHeight = subtitleTrackHeightDp(laneCount)
    val laneStridePx = with(density) { (SUBTITLE_LANE_HEIGHT_DP + SUBTITLE_LANE_GAP_DP).toPx() }
    val trackBg = EditorColors.Track.copy(alpha = if (hidden) 0.42f else 1f)
    val dividerColor = EditorColors.Divider

    // 双击判定记录
    var lastClickId by remember { mutableStateOf<String?>(null) }
    var lastClickTimeNs by remember { mutableLongStateOf(0L) }

    ContextMenuArea(
        items = {
            if (latestLocked) {
                emptyList()
            } else {
                listOf(
                    ContextMenuItem(I18nCatalog.tr(language, "在此处新建字幕")) {
                        latestOnAdd(emptyRightClickMs)
                    },
                )
            }
        },
    ) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(trackHeight)
                .background(trackBg)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawRect(
                        color = dividerColor,
                        topLeft = Offset(0f, size.height - stroke),
                        size = Size(size.width, stroke),
                    )
                }
                .clipToBounds()
                .testTag("timeline_subtitle_track")
                .onGloballyPositioned { trackCoords = it }
                .pointerHoverIcon(
                    if (toolMode == EditorToolMode.RAZOR && !locked) {
                        PointerIcon(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR))
                    } else {
                        PointerIcon.Default
                    },
                )
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                val pos = event.changes.firstOrNull()?.position
                                if (pos != null) {
                                    val contentX = (pos.x + scrollPxState.value).coerceAtLeast(0f)
                                    emptyRightClickMs = TimelineMetrics.timeForX(contentX, latestPx)
                                }
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                        if (!up.isConsumed && editingSubtitleId != null) {
                            editingSubtitleId = null
                        }
                        if (!up.isConsumed) {
                            val contentX = (up.position.x + scrollPxState.value).coerceAtLeast(0f)
                            latestOnSeek(TimelineMetrics.timeForX(contentX, latestPx))
                        }
                    }
                },
        ) {
            if (assignments.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = tr("暂无字幕 —— 右键此处或点击左侧「+」新建，也可从「剪口播」自动识别"),
                        color = EditorColors.TextTertiary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            for (assignment in assignments) {
                val item = assignment.item
                val isActiveGesture = item.id == activeGestureSubtitleId
                val leftPx = TimelineMetrics.xForTime(item.startMillis, pxPerSecond)
                val rightPx = TimelineMetrics.xForTime(item.endMillis, pxPerSecond)
                val widthPx = (rightPx - leftPx).coerceAtLeast(2f)
                if (!isActiveGesture && (rightPx < minX || leftPx > maxX)) continue
                // 必须在进入内联 @Composable 的 key(...) 前过滤不可见项，禁止在 key 内使用 return@key
                // （Kotlin 2.0.21 + Compose 编译器会残留 $$$$$NON_LOCAL_RETURN$$$$$."<anonymous>" 导致 JVM ClassFormatError）
                val visSlice = TimelineMetrics.viewportSlice(leftPx, widthPx, scrollPx, effectiveViewport)
                if (!isActiveGesture && visSlice.widthPx <= 0f) continue

                key(item.id) {
                    val isSelected = item.id == selectedSubtitleId
                    val isInlineEditing = item.id == editingSubtitleId
                    val hit = TimelineMetrics.clipHitGeometry(
                        visualLeftPx = leftPx,
                        visualWidthPx = widthPx,
                        minHitPx = minHitPx,
                        handlePx = handleWidthPx,
                    )

                    val latestVisLeftPx by rememberUpdatedState(visSlice.leftPx)
                    val latestIsInlineEditing by rememberUpdatedState(isInlineEditing)
                    val topPx = 1f + assignment.lane * laneStridePx
                    var lastRightClickMs by remember(item.id) { mutableLongStateOf(item.startMillis) }
                    val blockCoords = remember(item.id) { arrayOfNulls<LayoutCoordinates>(1) }

                    val bgColor = when {
                        isSelected -> EditorColors.SubtitleClipBase.copy(alpha = if (hidden) 0.38f else 0.82f)
                        else -> EditorColors.SubtitleClipBase.copy(alpha = if (hidden) 0.28f else 0.65f)
                    }
                    val borderColor = when {
                        isSelected -> EditorColors.SubtitleClipSelected
                        else -> EditorColors.SubtitleClipStroke.copy(alpha = if (hidden) 0.38f else 0.68f)
                    }

                    val interactionSource = remember { MutableInteractionSource() }
                    val hovered by interactionSource.collectIsHoveredAsState()

                    val cueOtherEdges: () -> List<Long> = {
                        latestItems.asSequence()
                            .filter { it.id != item.id }
                            .flatMap { sequenceOf(it.startMillis, it.endMillis) }
                            .toList()
                    }

                    ContextMenuArea(
                        items = {
                            val listNow = latestItems
                            val idx = listNow.indexOfFirst { it.id == item.id }
                            val current = if (idx >= 0) listNow[idx] else item
                            val splitTarget = if (canSplitCueAt(current, lastRightClickMs)) {
                                lastRightClickMs
                            } else {
                                latestReadPlayhead()
                            }
                            buildList {
                                add(ContextMenuItem(I18nCatalog.tr(language, "编辑字幕文本")) {
                                    latestOnSelect(current.id)
                                    editingSubtitleId = current.id
                                })
                                add(ContextMenuItem(I18nCatalog.tr(language, "跳到字幕开头")) {
                                    latestOnSelect(current.id)
                                    latestOnSeek(current.startMillis)
                                })
                                if (!latestLocked && canSplitCueAt(current, splitTarget)) {
                                    add(ContextMenuItem(I18nCatalog.tr(language, "在此处分割字幕")) {
                                        latestOnSplit(current.id, splitTarget)
                                    })
                                }
                                if (!latestLocked && idx >= 0 && idx + 1 < listNow.size) {
                                    add(ContextMenuItem(I18nCatalog.tr(language, "合并下一条字幕")) {
                                        latestOnMerge(current.id)
                                    })
                                }
                                if (!latestLocked) {
                                    add(ContextMenuItem(I18nCatalog.tr(language, "新建字幕")) {
                                        latestOnAdd(lastRightClickMs)
                                    })
                                    add(ContextMenuItem(I18nCatalog.tr(language, "删除字幕")) {
                                        latestOnDelete(current.id)
                                    })
                                }
                            }
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(visSlice.leftPx.roundToInt(), topPx.roundToInt()) }
                                .width(with(density) { visSlice.widthPx.toDp() })
                                .height(SUBTITLE_LANE_HEIGHT_DP)
                                .zIndex(if (isInlineEditing) 18f else if (isSelected) 6f else 2f)
                                .graphicsLayer { alpha = if (hidden) 0.45f else 1f }
                                .clip(RoundedCornerShape(4.dp))
                                .background(bgColor, RoundedCornerShape(4.dp))
                                .border(if (isSelected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(4.dp))
                                .hoverable(interactionSource)
                                .onGloballyPositioned { blockCoords[0] = it }
                                .pointerHoverIcon(
                                    when {
                                        locked -> PointerIcon.Default
                                        toolMode == EditorToolMode.RAZOR -> PointerIcon(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR))
                                        else -> PointerIcon.Hand
                                    },
                                )
                                .pointerInput(item.id) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                                val pos = event.changes.firstOrNull()?.position
                                                if (pos != null) {
                                                    val contentX = (latestVisLeftPx + pos.x + scrollPxState.value).coerceAtLeast(0f)
                                                    lastRightClickMs = TimelineMetrics.timeForX(contentX, latestPx)
                                                }
                                            }
                                        }
                                    }
                                }
                                .pointerInput(item.id) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                                        if (latestIsInlineEditing) return@awaitEachGesture
                                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                            if (!latestLocked && latestToolMode == EditorToolMode.SELECT) {
                                                change.consume()
                                            }
                                        }
                                        if (drag == null) {
                                            // 仅处理真实的左键抬起（排除垂直滚动/取消），并消费 up 事件防父轨覆盖
                                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                            up.consume()
                                            val currentItem = latestItems.firstOrNull { it.id == item.id } ?: return@awaitEachGesture
                                            if (latestToolMode == EditorToolMode.RAZOR && !latestLocked) {
                                                val clickContentX = latestVisLeftPx + up.position.x + scrollPxState.value
                                                val splitMs = TimelineMetrics.timeForX(clickContentX.coerceAtLeast(0f), latestPx)
                                                latestOnSelect(currentItem.id)
                                                latestOnSplit(currentItem.id, splitMs)
                                                return@awaitEachGesture
                                            }
                                            latestOnSelect(currentItem.id)
                                            val nowNs = System.nanoTime()
                                            val isDoubleClick = lastClickId == currentItem.id && (nowNs - lastClickTimeNs) <= 380_000_000L
                                            lastClickId = currentItem.id
                                            lastClickTimeNs = nowNs
                                            if (isDoubleClick && !latestLocked) {
                                                editingSubtitleId = currentItem.id
                                            } else {
                                                latestOnSeek(currentItem.startMillis)
                                            }
                                            return@awaitEachGesture
                                        }
                                        if (latestLocked || latestToolMode != EditorToolMode.SELECT) return@awaitEachGesture
                                        val startItem = latestItems.firstOrNull { it.id == item.id } ?: return@awaitEachGesture
                                        val startStartMs = startItem.startMillis
                                        val durMs = startItem.durationMillis
                                        var cumulativePx = drag.position.x - down.position.x
                                        activeGestureSubtitleId = item.id
                                        latestOnSelect(item.id)
                                        latestOnGestureStart()
                                        try {
                                            fun applyDragDelta() {
                                                val rawDeltaMs = ((cumulativePx.toDouble() / latestPx.toDouble()) * 1000.0).roundToLong()
                                                val desiredStartMs = (startStartMs + rawDeltaMs).coerceAtLeast(0L)
                                                val finalDeltaMs = if (latestIsMagnet()) {
                                                    val targets = MagnetSnap.subtitleSnapTargets(
                                                        seamsMillis = seamsMillisState.value,
                                                        playheadMs = latestReadPlayhead(),
                                                        otherSubtitleEdgesMs = cueOtherEdges(),
                                                        danmakuPeaksMs = danmakuPeakMillisState.value,
                                                    )
                                                    val leftSnap = MagnetSnap.snapTargetsDetailed(desiredStartMs, targets, latestPx)
                                                    val rightSnap = MagnetSnap.snapTargetsDetailed(desiredStartMs + durMs, targets, latestPx)
                                                    when {
                                                        leftSnap.snapped && (!rightSnap.snapped || abs(leftSnap.millis - desiredStartMs) <= abs(rightSnap.millis - (desiredStartMs + durMs))) -> {
                                                            latestOnSnapGuide(leftSnap.millis)
                                                            leftSnap.millis - startStartMs
                                                        }
                                                        rightSnap.snapped -> {
                                                            latestOnSnapGuide(rightSnap.millis)
                                                            (rightSnap.millis - durMs) - startStartMs
                                                        }
                                                        else -> {
                                                            latestOnSnapGuide(null)
                                                            rawDeltaMs
                                                        }
                                                    }
                                                } else {
                                                    latestOnSnapGuide(null)
                                                    rawDeltaMs
                                                }
                                                latestOnMove(item.id, finalDeltaMs)
                                            }
                                            applyDragDelta()
                                            horizontalDrag(drag.id) { change ->
                                                val dx = change.position.x - change.previousPosition.x
                                                change.consume()
                                                cumulativePx += dx
                                                applyDragDelta()
                                            }
                                        } finally {
                                            if (activeGestureSubtitleId == item.id) activeGestureSubtitleId = null
                                            latestOnSnapGuide(null)
                                            latestOnGestureEnd()
                                        }
                                    }
                                },
                        ) {
                            if (isInlineEditing) {
                                InlineSubtitleTextEditor(
                                    initialText = item.source,
                                    onCommit = { text ->
                                        latestOnCommitText(item.id, text)
                                        editingSubtitleId = null
                                    },
                                    onCancel = { editingSubtitleId = null },
                                    onTextEditingChange = latestOnTextEditing,
                                )
                            } else {
                                val displayLabel = remember(item.source, item.translation) {
                                    when {
                                        item.source.isNotBlank() && item.translation.isNotBlank() ->
                                            "${item.source.replace('\n', ' ')} / ${item.translation.replace('\n', ' ')}"
                                        item.source.isNotBlank() -> item.source.replace('\n', ' ')
                                        else -> item.translation.replace('\n', ' ')
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = displayLabel,
                                        color = EditorColors.TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            // 左右裁剪手柄（仅选择模式且未锁定时显示；拖拽中始终保留手柄不卸载防断手）
                            if (!locked && toolMode == EditorToolMode.SELECT && !isInlineEditing && (isSelected || hovered || isActiveGesture) && (visSlice.widthPx >= 18f || isActiveGesture)) {
                                SubtitleTrimHandle(
                                    itemId = item.id,
                                    edge = TrimEdge.LEFT,
                                    widthDp = handleWidthDp,
                                    modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight(),
                                    latestItems = { latestItems },
                                    pxPerSecond = { latestPx },
                                    seamsMillisState = seamsMillisState,
                                    danmakuPeakMillisState = danmakuPeakMillisState,
                                    otherEdges = cueOtherEdges,
                                    isMagnetActive = { latestIsMagnet() },
                                    readPlayheadMs = { latestReadPlayhead() },
                                    onSnapGuide = latestOnSnapGuide,
                                    onSelect = { latestOnSelect(item.id) },
                                    onGestureStart = {
                                        activeGestureSubtitleId = item.id
                                        latestOnGestureStart()
                                    },
                                    onGestureEnd = {
                                        if (activeGestureSubtitleId == item.id) activeGestureSubtitleId = null
                                        latestOnGestureEnd()
                                    },
                                    onTrimFromOrigin = latestOnTrim,
                                )
                                SubtitleTrimHandle(
                                    itemId = item.id,
                                    edge = TrimEdge.RIGHT,
                                    widthDp = handleWidthDp,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                    latestItems = { latestItems },
                                    pxPerSecond = { latestPx },
                                    seamsMillisState = seamsMillisState,
                                    danmakuPeakMillisState = danmakuPeakMillisState,
                                    otherEdges = cueOtherEdges,
                                    isMagnetActive = { latestIsMagnet() },
                                    readPlayheadMs = { latestReadPlayhead() },
                                    onSnapGuide = latestOnSnapGuide,
                                    onSelect = { latestOnSelect(item.id) },
                                    onGestureStart = {
                                        activeGestureSubtitleId = item.id
                                        latestOnGestureStart()
                                    },
                                    onGestureEnd = {
                                        if (activeGestureSubtitleId == item.id) activeGestureSubtitleId = null
                                        latestOnGestureEnd()
                                    },
                                    onTrimFromOrigin = latestOnTrim,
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
private fun SubtitleTrimHandle(
    itemId: String,
    edge: TrimEdge,
    widthDp: Dp,
    modifier: Modifier,
    latestItems: () -> List<EditorSubtitleItem>,
    pxPerSecond: () -> Float,
    seamsMillisState: State<List<Long>>,
    danmakuPeakMillisState: State<List<Long>>,
    otherEdges: () -> List<Long>,
    isMagnetActive: () -> Boolean,
    readPlayheadMs: () -> Long,
    onSnapGuide: (Long?) -> Unit,
    onSelect: () -> Unit,
    onGestureStart: () -> Unit,
    onGestureEnd: () -> Unit,
    onTrimFromOrigin: (id: String, edge: TrimEdge, totalDeltaMs: Long) -> Unit,
) {
    val barColor = EditorColors.SubtitleClipSelected
    Box(
        modifier = modifier
            .width(widthDp)
            .background(barColor.copy(alpha = 0.25f))
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(itemId, edge) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    down.consume()
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                        ?: return@awaitEachGesture
                    val startItem = latestItems().firstOrNull { it.id == itemId } ?: return@awaitEachGesture
                    val startEdgeMs = if (edge == TrimEdge.LEFT) startItem.startMillis else startItem.endMillis
                    var cumulativePx = drag.position.x - down.position.x
                    onSelect()
                    onGestureStart()
                    try {
                        fun applyTrim() {
                            val px = pxPerSecond()
                            val rawDeltaMs = ((cumulativePx.toDouble() / px.toDouble()) * 1000.0).roundToLong()
                            val desiredEdgeMs = (startEdgeMs + rawDeltaMs).coerceAtLeast(0L)
                            val deltaMs = if (isMagnetActive()) {
                                val targets = MagnetSnap.subtitleSnapTargets(
                                    seamsMillis = seamsMillisState.value,
                                    playheadMs = readPlayheadMs(),
                                    otherSubtitleEdgesMs = otherEdges(),
                                    danmakuPeaksMs = danmakuPeakMillisState.value,
                                )
                                val snapped = MagnetSnap.snapTargetsDetailed(desiredEdgeMs, targets, px)
                                onSnapGuide(if (snapped.snapped) snapped.millis else null)
                                if (snapped.snapped) snapped.millis - startEdgeMs else rawDeltaMs
                            } else {
                                onSnapGuide(null)
                                rawDeltaMs
                            }
                            onTrimFromOrigin(itemId, edge, deltaMs)
                        }
                        applyTrim()
                        horizontalDrag(drag.id) { change ->
                            val dx = change.position.x - change.previousPosition.x
                            change.consume()
                            cumulativePx += dx
                            applyTrim()
                        }
                    } finally {
                        onSnapGuide(null)
                        onGestureEnd()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(14.dp)
                .background(barColor, RoundedCornerShape(1.dp)),
        )
    }
}

@Composable
private fun InlineSubtitleTextEditor(
    initialText: String,
    onCommit: (String) -> Unit,
    onCancel: () -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    val focusRequester = remember { FocusRequester() }
    val latestOnTextEditing by rememberUpdatedState(onTextEditingChange)
    DisposableEffect(Unit) {
        onDispose {
            latestOnTextEditing(false)
        }
    }
    LaunchedEffect(Unit) {
        delay(20)
        runCatching { focusRequester.requestFocus() }
    }
    BasicTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        textStyle = TextStyle(
            color = EditorColors.TextPrimary,
            fontFamily = DesktopFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        ),
        cursorBrush = SolidColor(EditorColors.Accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onCommit(text) }),
        modifier = Modifier
            .fillMaxSize()
            .background(EditorColors.InputBackground, RoundedCornerShape(4.dp))
            .border(1.4.dp, EditorColors.Accent, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { onTextEditingChange(it.isFocused) }
            .onPreviewKeyEvent { evt ->
                if (evt.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (evt.key) {
                    Key.Escape -> {
                        onTextEditingChange(false)
                        onCancel()
                        true
                    }
                    Key.Enter, Key.NumPadEnter -> {
                        onTextEditingChange(false)
                        onCommit(text)
                        true
                    }
                    else -> false
                }
            },
    )
}

/**
 * 主视频轨底部对称音频波形叠加（参考剪映）：
 * - 跟随片段 `volume`、`muted`、`speed`、`reversed` 与整轨静音实时渲染；
 * - 仅绘制视口裁切后的可见窗口柱状，零额外节点开销。
 */
@Composable
internal fun AudioWaveformOverlay(
    material: ClipMaterial?,
    peaksByPath: Map<String, WaveformPeaks>,
    inMillis: Long,
    outMillis: Long,
    volume: Float,
    muted: Boolean,
    reversed: Boolean,
    visibleLeftRatio: Float,
    visibleRightRatio: Float,
    modifier: Modifier = Modifier,
) {
    if (material == null || outMillis <= inMillis || peaksByPath.isEmpty()) return
    val activeColor = EditorColors.WaveformFill.copy(alpha = 0.78f)
    val mutedColor = EditorColors.WaveformMuted.copy(alpha = 0.38f)
    val barColor = if (muted) mutedColor else activeColor
    val effectiveVolume = if (muted) 0.35f else volume.coerceIn(0f, 2f)
    val safeStartRatio = visibleLeftRatio.coerceIn(0f, 1f)
    val safeEndRatio = visibleRightRatio.coerceIn(safeStartRatio, 1f)
    val spanMs = outMillis - inMillis
    val winStart = inMillis + (spanMs * if (reversed) (1f - safeEndRatio) else safeStartRatio).roundToLong()
    val winEnd = inMillis + (spanMs * if (reversed) (1f - safeStartRatio) else safeEndRatio).roundToLong()
    if (winEnd <= winStart) return

    // 缓存最近一次采样结果并按单柱时间步长网格对齐，消除滚屏重绘时的重复计算与波形柱闪烁
    val waveSampleCache = remember {
        object {
            var materialRef: ClipMaterial? = null
            var peaksRef: Map<String, WaveformPeaks>? = null
            var qStart: Long = -1L
            var qEnd: Long = -1L
            var count: Int = -1
            var reversed: Boolean = false
            var samples: FloatArray = FloatArray(0)
        }
    }

    Canvas(modifier = modifier.clipToBounds()) {
        if (size.width < 6f || size.height < 6f) return@Canvas
        val barWidthPx = 2.dp.toPx()
        val gapPx = 1.dp.toPx()
        val stepPx = barWidthPx + gapPx
        val count = (size.width / stepPx).toInt().coerceIn(1, 240)
        val msPerBar = ((winEnd - winStart) / count.coerceAtLeast(1)).coerceAtLeast(40L)
        val qStart = ((winStart / msPerBar) * msPerBar).coerceAtLeast(inMillis)
        val qEnd = (((winEnd + msPerBar - 1L) / msPerBar) * msPerBar).coerceAtMost(outMillis).coerceAtLeast(qStart + 1L)
        val samples = if (
            waveSampleCache.materialRef === material &&
            waveSampleCache.peaksRef === peaksByPath &&
            waveSampleCache.qStart == qStart &&
            waveSampleCache.qEnd == qEnd &&
            waveSampleCache.count == count &&
            waveSampleCache.reversed == reversed
        ) {
            waveSampleCache.samples
        } else {
            sampleMaterialWaveformWindow(
                material = material,
                peaksByPath = peaksByPath,
                inMillis = qStart,
                outMillis = qEnd,
                barCount = count,
                reversed = reversed,
            ).also {
                waveSampleCache.materialRef = material
                waveSampleCache.peaksRef = peaksByPath
                waveSampleCache.qStart = qStart
                waveSampleCache.qEnd = qEnd
                waveSampleCache.count = count
                waveSampleCache.reversed = reversed
                waveSampleCache.samples = it
            }
        }
        if (samples.isEmpty()) return@Canvas
        val midY = size.height * 0.5f
        val maxHalfH = (size.height * 0.46f).coerceAtLeast(1f)
        val baselineColor = barColor.copy(alpha = barColor.alpha * 0.45f)
        drawLine(
            color = baselineColor,
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 0.8.dp.toPx(),
        )
        val corner = CornerRadius(1.dp.toPx(), 1.dp.toPx())
        for (i in samples.indices) {
            val raw = samples[i] * effectiveVolume
            if (raw <= 0.001f) continue
            val amp = raw.coerceIn(0.04f, 1f)
            val halfH = amp * maxHalfH
            val x = i * stepPx
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, midY - halfH),
                size = Size(barWidthPx, (halfH * 2f).coerceAtLeast(1.5f)),
                cornerRadius = corner,
            )
        }
    }
}

/**
 * 真·逐时间多帧胶片条（参考剪映）：
 * - 优先绘制 [thumbCache] 按时间戳抽取的 64px 缩略图；
 * - 未解码完成的槽位自动回退到片段单帧 [fallbackCoverBitmap]，杜绝白框或闪烁。
 */
@Composable
internal fun MultiFrameFilmstrip(
    material: ClipMaterial?,
    thumbCache: TimelineThumbnailCache?,
    fallbackCoverBitmap: ImageBitmap?,
    screenLeftPx: Float,
    clippedWidthPx: Float,
    tilePhasePx: Float,
    totalBlockWidthPx: Float,
    inMillis: Long,
    outMillis: Long,
    reversed: Boolean,
    tint: Color,
    sepColor: Color,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var loadedVersion by remember { mutableLongStateOf(0L) }

    val refAspect = fallbackCoverBitmap?.let {
        it.width.toFloat() / it.height.coerceAtLeast(1).toFloat()
    } ?: (16f / 9f)
    val materialKey = remember(material) { material?.parts?.firstOrNull()?.file?.absolutePath }
    val slotBitmaps = remember(materialKey) {
        object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
                size > 96
        }
    }

    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val actualHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val drawTileW = (actualHeightPx * refAspect).coerceIn(20f, actualHeightPx * 2.1f)
        val slots = remember(
            material,
            clippedWidthPx,
            tilePhasePx,
            drawTileW,
            totalBlockWidthPx,
            inMillis,
            outMillis,
            reversed,
        ) {
            if (material == null || thumbCache == null) emptyList()
            else computeVisibleFilmstripSlots(
                screenLeftPx = 0f,
                clippedWidthPx = clippedWidthPx,
                tilePhasePx = tilePhasePx,
                tileWidthPx = drawTileW,
                totalBlockWidthPx = totalBlockWidthPx,
                inMillis = inMillis,
                outMillis = outMillis,
                reversed = reversed,
            )
        }

        // 仅按量化后的 (文件绝对路径, 2秒时间桶) 集合去重作为协程 key，剔除会随滚动每像素变化的 drawLeftPx，
        // 彻底杜绝平滑滚屏时每帧取消并强杀进行中 FFmpeg 缩略图进程。
        val resolvedSlotTargets = remember(material, slots) {
            if (material == null || slots.isEmpty()) {
                emptyList()
            } else {
                val seen = LinkedHashSet<String>(slots.size)
                val out = ArrayList<Triple<File, Long, String>>(slots.size)
                for (slot in slots) {
                    val target = resolveMaterialFrameTarget(material, slot.sourceMillis) ?: continue
                    val qMs = quantizeThumbMillis(target.second)
                    val keyStr = "${target.first.absolutePath}|$qMs"
                    if (seen.add(keyStr)) {
                        out += Triple(target.first, qMs, keyStr)
                    }
                }
                out
            }
        }
        val slotTargetKeyList = remember(resolvedSlotTargets) {
            resolvedSlotTargets.map { it.third }
        }

        LaunchedEffect(materialKey, thumbCache, slotTargetKeyList) {
            if (material == null || thumbCache == null || resolvedSlotTargets.isEmpty()) return@LaunchedEffect
            val pending = ArrayList<Triple<File, Long, String>>()
            val toVerify = ArrayList<Triple<File, Long, String>>()
            for (entry in resolvedSlotTargets) {
                val (file, qMs, keyStr) = entry
                if (slotBitmaps.containsKey(keyStr)) continue
                val peeked = thumbCache.peekBitmap(file, qMs)
                if (peeked != null) {
                    slotBitmaps[keyStr] = peeked
                    loadedVersion++
                    toVerify += entry
                } else {
                    pending += entry
                }
            }
            if (pending.isEmpty() && toVerify.isEmpty()) return@LaunchedEffect
            delay(80)
            for ((file, qMs, keyStr) in pending) {
                if (slotBitmaps.containsKey(keyStr)) continue
                val bmp = thumbCache.loadBitmap(file, qMs)
                if (bmp != null) {
                    slotBitmaps[keyStr] = bmp
                    loadedVersion++
                }
            }
            // 对先用路径缓存首屏占位的槽位，后台按文件指纹复核一次，覆盖同名更新文件时自动刷新
            for ((file, qMs, keyStr) in toVerify) {
                val bmp = thumbCache.loadBitmap(file, qMs)
                if (bmp != null && bmp !== slotBitmaps[keyStr]) {
                    slotBitmaps[keyStr] = bmp
                    loadedVersion++
                }
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            // 订阅 loadedVersion 以便新帧就绪时自动重绘
            @Suppress("UNUSED_VARIABLE")
            val tick = loadedVersion
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val dstW = ceil(drawTileW).toInt().coerceAtLeast(1)
            val dstH = ceil(size.height).toInt().coerceAtLeast(1)
            if (material != null && thumbCache != null && slots.isNotEmpty()) {
                for (slot in slots) {
                    val target = resolveMaterialFrameTarget(material, slot.sourceMillis)
                    val keyStr = target?.let { "${it.first.absolutePath}|${quantizeThumbMillis(it.second)}" }
                    val bmp = keyStr?.let { slotBitmaps[it] } ?: fallbackCoverBitmap
                    val drawX = slot.drawLeftPx.roundToInt()
                    val drawW = ceil(slot.widthPx).toInt().coerceAtLeast(1)
                    if (bmp != null) {
                        drawImage(
                            image = bmp,
                            dstOffset = IntOffset(drawX, 0),
                            dstSize = IntSize(drawW, dstH),
                        )
                    } else {
                        drawRect(
                            color = tint,
                            topLeft = Offset(slot.drawLeftPx, 0f),
                            size = Size((slot.widthPx - 1f).coerceAtLeast(1f), size.height),
                        )
                    }
                }
            } else if (fallbackCoverBitmap != null) {
                val phase = ((tilePhasePx % drawTileW) + drawTileW) % drawTileW
                var x = -phase
                while (x < size.width) {
                    drawImage(
                        image = fallbackCoverBitmap,
                        dstOffset = IntOffset(x.roundToInt(), 0),
                        dstSize = IntSize(dstW, dstH),
                    )
                    x += drawTileW
                }
            } else {
                val fallbackW = 28.dp.toPx().coerceAtLeast(8f)
                val gapW = 1.dp.toPx().coerceAtLeast(1f)
                val step = fallbackW + gapW
                val phase = ((tilePhasePx % step) + step) % step
                var x = -phase
                while (x < size.width) {
                    val drawLeft = x.coerceAtLeast(0f)
                    val drawRight = minOf(x + fallbackW, size.width)
                    if (drawRight > drawLeft) {
                        drawRect(
                            color = tint,
                            topLeft = Offset(drawLeft, 0f),
                            size = Size(drawRight - drawLeft, size.height),
                        )
                    }
                    val sepLeft = (x + fallbackW).coerceAtLeast(0f)
                    val sepRight = minOf(x + step, size.width)
                    if (sepRight > sepLeft) {
                        drawRect(
                            color = sepColor,
                            topLeft = Offset(sepLeft, 0f),
                            size = Size(sepRight - sepLeft, size.height),
                        )
                    }
                    x += step
                }
            }
        }
    }
}
