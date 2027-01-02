package com.liverec.desktop.ui.editing

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.dockPointerTrack
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import androidx.compose.ui.zIndex
import com.liverec.desktop.danmaku.DensityBucket
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.danmaku.densityBucketsFor
import com.liverec.desktop.editing.ClipAudioSegment
import com.liverec.desktop.editing.ClipCompoundClip
import com.liverec.desktop.editing.ClipMarker
import com.liverec.desktop.editing.ClipPipOverlay
import com.liverec.desktop.editing.ClipTextOverlay
import com.liverec.desktop.editing.CompoundClipsLogic
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.effectiveTransitionBetween
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.EditorSubtitleItem
import com.liverec.desktop.editing.MAX_SUBTITLE_LANES
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.WaveformPeaks
import com.liverec.desktop.editing.assignSubtitleLanes
import com.liverec.desktop.editing.canSplitAt
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.sanitizeSpeed
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.bucketPixelRange
import com.liverec.desktop.ui.components.formatClock
import com.liverec.desktop.ui.components.windowedDensityBuckets
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private class TimelineWheelDriver {
    var remainingPx: Float = 0f
    var animJob: Job? = null

    fun cancel() {
        remainingPx = 0f
        animJob?.cancel()
        animJob = null
    }
}

private class CoordsHolder(var coords: LayoutCoordinates? = null)

private data class ActiveTrimOverlayInfo(
    val segmentId: String,
    val edge: TrimEdge,
    val startDurationMs: Long,
)

/**
 * 通栏时间线：工具条 + 单 Canvas 时间标尺 + 视口级弹幕密度条 + 虚拟化主轨 + 播放头 + 水平滚动条。
 *
 * ## 视口虚拟化架构（彻底消除 Compose 262,142 px 尺寸崩溃）
 *
 * 旧实现把 `Modifier.width(contentWidth)` 放进 `horizontalScroll`：4 小时录播在 `160 px/s` 下
 * 宽达 2,304,000 px（默认 `24 px/s` 超 3 小时 2 分钟即超 `262,142 px`），会直接触发 Compose
 * `Constraints` 位打包上限抛异常闪退。
 *
 * 现改为**固定视口宽度 + 自维护 `scrollPx`**：
 * - overscan 只选待处理的片段；绘制块与命中框都裁到真实视口；
 * - 仅渲染 `[scrollPx, scrollPx + viewportPx]` 内可见片段、视口裁切后的胶片瓦片、单 Canvas 标尺
 *   以及视口局部弹幕分桶；
 * - 每个片段起止坐标严格由累计毫秒换算（零 `gapPx`/`insetPx` 累计漂移），视觉缝隙仅在绘制层内缩；
 * - 播放头通过 [playheadMsProvider] 在 `offset{}` 阶段延迟读取，避免 30fps 播放引发整轨重组。
 * @param onZoomChange 缩放比例变更回调，参数为新的 `pxPerSecond` 值（由动态最小缩放下限至 [TimelineMetrics.MAX_PX_PER_SECOND] 映射）。
 */
@Composable
fun TimelineView(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    playheadMs: Long = 0L,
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
    onTrackScrollPx: (Float) -> Unit = {},
    playheadMsProvider: (() -> Long)? = null,
    onQuickSave: () -> Unit = {},
    externalDropInsertIndex: Int? = null,
    externalDropTimeMs: Long? = null,
    externalDropSnapped: Boolean = false,
    onResizeFromOrigin: ((index: Int, edge: TrimEdge, totalDeltaMs: Long) -> Unit)? = null,
    altBypassOverride: Boolean = false,
    onViewportWidthPx: (Float) -> Unit = {},
    markInMs: Long? = null,
    markOutMs: Long? = null,
    onMarkIn: (() -> Unit)? = null,
    onMarkOut: (() -> Unit)? = null,
    onExtractRange: (() -> Unit)? = null,
    onDuplicate: ((Int) -> Unit)? = null,
    onSetMarksToSegment: ((Int) -> Unit)? = null,
    giftMarkers: List<GiftHighlightMarker> = emptyList(),
    onGiftMarkerClick: ((GiftHighlightMarker) -> Unit)? = null,
    onApplyGiftRange: ((GiftHighlightMarker) -> Unit)? = null,
    showDanmaku: Boolean = true,
    showGiftHighlights: Boolean = true,
    onTrimLeftToPlayhead: (() -> Unit)? = null,
    onTrimRightToPlayhead: (() -> Unit)? = null,
    onFreezeFrame: (() -> Unit)? = null,
    onToggleReverse: ((Int) -> Unit)? = null,
    onToggleDisable: ((Int) -> Unit)? = null,
    onToggleMute: ((Int) -> Unit)? = null,
    canTrimLeft: Boolean = false,
    canTrimRight: Boolean = false,
    isPlaying: Boolean = false,
    onClearMarks: (() -> Unit)? = null,
    selectedIds: Set<String> = emptySet(),
    onSelectWithModifiers: ((index: Int, ctrl: Boolean, shift: Boolean) -> Unit)? = null,
    onSplitAtMillis: ((Long) -> Unit)? = null,
    onTimelineBounds: ((Rect) -> Unit)? = null,
    onToggleDisableSelected: (() -> Unit)? = null,
    subtitleItems: List<EditorSubtitleItem> = emptyList(),
    showSubtitleTrack: Boolean = false,
    selectedSubtitleId: String? = null,
    subtitleTrackHidden: Boolean = false,
    subtitleTrackLocked: Boolean = false,
    mainTrackLocked: Boolean = false,
    mainTrackMuted: Boolean = false,
    toolMode: EditorToolMode = EditorToolMode.SELECT,
    onToolModeChange: ((EditorToolMode) -> Unit)? = null,
    onToggleSubtitleHidden: (() -> Unit)? = null,
    onToggleSubtitleLocked: (() -> Unit)? = null,
    onToggleMainLocked: (() -> Unit)? = null,
    onToggleMainMuted: (() -> Unit)? = null,
    onSelectSubtitle: ((String) -> Unit)? = null,
    onSubtitleGestureStart: (() -> Unit)? = null,
    onSubtitleGestureEnd: (() -> Unit)? = null,
    onMoveSubtitleFromOrigin: ((String, Long) -> Unit)? = null,
    onTrimSubtitleFromOrigin: ((String, TrimEdge, Long) -> Unit)? = null,
    onCommitSubtitleText: ((String, String) -> Unit)? = null,
    onSplitSubtitleAt: ((String, Long) -> Unit)? = null,
    onMergeNextSubtitle: ((String) -> Unit)? = null,
    onDeleteSubtitle: ((String) -> Unit)? = null,
    onAddSubtitleAt: ((Long) -> Unit)? = null,
    onTextEditingChange: ((Boolean) -> Unit)? = null,
    segmentMaterials: Map<String, ClipMaterial> = emptyMap(),
    waveformPeaksByPath: Map<String, WaveformPeaks> = emptyMap(),
    thumbCache: TimelineThumbnailCache? = null,
    showWaveforms: Boolean = true,
    showMultiFrameThumbs: Boolean = true,
    onToggleDanmakuCollapse: (() -> Unit)? = null,
    audioSegments: List<ClipAudioSegment> = emptyList(),
    selectedAudioId: String? = null,
    audioLabelOf: ((ClipAudioSegment) -> String)? = null,
    onSelectAudio: ((String?) -> Unit)? = null,
    onMoveAudio: ((audioId: String, newStartAtMillis: Long) -> Unit)? = null,
    onDeleteAudio: ((audioId: String) -> Unit)? = null,
    onToggleAudioMute: ((audioId: String) -> Unit)? = null,
    onToggleAudioDisabled: ((audioId: String) -> Unit)? = null,
    selectedTransitionIndex: Int? = null,
    onSelectTransition: ((seamIndex: Int) -> Unit)? = null,
    markers: List<ClipMarker> = emptyList(),
    onJumpToMarker: ((Long) -> Unit)? = null,
    onDeleteMarker: ((String) -> Unit)? = null,
    textOverlays: List<ClipTextOverlay> = emptyList(),
    pipOverlays: List<ClipPipOverlay> = emptyList(),
    selectedTextOverlayId: String? = null,
    selectedPipOverlayId: String? = null,
    onSelectTextOverlay: ((String) -> Unit)? = null,
    onMoveTextOverlay: ((id: String, newStartMs: Long) -> Unit)? = null,
    onDeleteTextOverlay: ((String) -> Unit)? = null,
    onToggleTextOverlayDisabled: ((String) -> Unit)? = null,
    pipLabelOf: ((ClipPipOverlay) -> String)? = null,
    onSelectPipOverlay: ((String) -> Unit)? = null,
    onMovePipOverlay: ((id: String, newStartMs: Long) -> Unit)? = null,
    onDeletePipOverlay: ((String) -> Unit)? = null,
    onTogglePipOverlayDisabled: ((String) -> Unit)? = null,
    onAddTextOverlay: (() -> Unit)? = null,
    onAddMarker: (() -> Unit)? = null,
    connectedClipsFollow: Boolean = true,
    onToggleConnectedFollow: (() -> Unit)? = null,
    compoundClips: List<ClipCompoundClip> = emptyList(),
    onMarqueeSelect: ((ids: Set<String>, additive: Boolean) -> Unit)? = null,
    onMoveSegmentGroup: ((selectedIds: Set<String>, targetIndex: Int) -> Unit)? = null,
    onBatchMute: (() -> Unit)? = null,
    onBatchDisable: (() -> Unit)? = null,
    onBatchDuplicate: (() -> Unit)? = null,
    onBatchDelete: (() -> Unit)? = null,
    onPackCompoundClip: (() -> Unit)? = null,
    onToggleCompoundCollapsed: ((compoundId: String) -> Unit)? = null,
    onUnpackCompoundClip: ((compoundId: String) -> Unit)? = null,
    onSplitAudioAtMillis: ((audioId: String, timelineMillis: Long) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val wheelDriver = remember { TimelineWheelDriver() }

    val latestPlayheadMs by rememberUpdatedState(playheadMs)
    val latestProvider by rememberUpdatedState(playheadMsProvider)
    val readPlayheadMs: () -> Long = remember {
        { latestProvider?.invoke() ?: latestPlayheadMs }
    }

    val segmentsState = rememberUpdatedState(segments)
    val pxState = rememberUpdatedState(pxPerSecond)
    val liveZoomPxRef = remember { floatArrayOf(pxPerSecond) }
    val isPlayingState = rememberUpdatedState(isPlaying)
    val rawMagnetState = rememberUpdatedState(magnetEnabled)
    val altPressedState = remember { mutableStateOf(false) }
    val altOverrideState = rememberUpdatedState(altBypassOverride)
    val isMagnetCurrentlyActive: () -> Boolean = remember {
        { MagnetSnap.isMagnetActive(rawMagnetState.value, altPressedState.value || altOverrideState.value) }
    }
    val effectiveMagnetEnabled = MagnetSnap.isMagnetActive(magnetEnabled, altPressedState.value || altBypassOverride)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnZoomChange by rememberUpdatedState(onZoomChange)
    val currentOnFit by rememberUpdatedState(onFit)
    val currentOnTrackScrollPx by rememberUpdatedState(onTrackScrollPx)
    val currentOnTimelineBounds by rememberUpdatedState(onTimelineBounds)

    var viewportPx by remember { mutableFloatStateOf(0f) }
    var surfaceLeftInRoot by remember { mutableFloatStateOf(0f) }
    var viewportLeftInRoot by remember { mutableFloatStateOf(0f) }
    val rawScrollPxState = remember { mutableFloatStateOf(0f) }
    val isUserScrubbingState = remember { mutableStateOf(false) }
    val isInternalDraggingState = remember { mutableStateOf(false) }
    val snapGuideTimeMsState = remember { mutableStateOf<Long?>(null) }
    val snapGuideKindState = remember { mutableStateOf<SnapTargetKind?>(null) }
    val snapThresholdPx = with(density) { 10.dp.toPx() }
    val snapThresholdPxState = rememberUpdatedState(snapThresholdPx)
    val lastRawScrubMs = remember { mutableStateOf<Long?>(null) }
    val activeTrackReeval = remember { mutableStateOf<(() -> Unit)?>(null) }
    val edgeScrollPointerRootX = remember { mutableStateOf<Float?>(null) }
    val activeEdgeReeval = remember { mutableStateOf<(() -> Unit)?>(null) }
    val edgeZonePx = with(density) { 40.dp.toPx() }
    val edgeZonePxState = rememberUpdatedState(edgeZonePx)
    val viewportLeftInRootState = rememberUpdatedState(viewportLeftInRoot)
    val externalDropTimeMsState = rememberUpdatedState(externalDropTimeMs)
    val externalDropSnappedState = rememberUpdatedState(externalDropSnapped)
    val activeSnapGuideMsState = remember {
        derivedStateOf {
            snapGuideTimeMsState.value
                ?: externalDropTimeMsState.value?.takeIf { !isInternalDraggingState.value && externalDropSnappedState.value }
        }
    }

    val totalMs = remember(segments) { totalDurationMs(segments) }
    val totalMsState = rememberUpdatedState(totalMs)
    val seamsMillis = remember(segments) { boundariesOf(segments) }
    val seamsMillisState = rememberUpdatedState(seamsMillis)
    val seamTargets = remember(seamsMillis) {
        seamsMillis.map { MagnetTarget(it, priority = 2, kind = SnapTargetKind.SEAM) }
    }
    val seamTargetsState = rememberUpdatedState(seamTargets)
    val activeGiftMarkers = remember(giftMarkers, showGiftHighlights) {
        if (showGiftHighlights) giftMarkers else emptyList()
    }
    val activeDanmakuTimestamps = remember(danmakuTimestamps, showDanmaku) {
        if (showDanmaku) danmakuTimestamps else emptyList()
    }
    val danmakuPeakMillis = remember(activeDanmakuTimestamps, totalMs) {
        MagnetSnap.extractDanmakuPeakMillis(activeDanmakuTimestamps, totalMs)
    }
    val danmakuPeakMillisState = rememberUpdatedState(danmakuPeakMillis)
    val danmakuPeakTargets = remember(danmakuPeakMillis) {
        danmakuPeakMillis.map { MagnetTarget(it, priority = 0, kind = SnapTargetKind.DANMAKU_PEAK) }
    }
    val markerTimesMillis = remember(markers) { markers.map { it.atMillis } }
    val extraSnapMillis = remember(markerTimesMillis, markInMs, markOutMs, activeGiftMarkers) {
        buildList(markerTimesMillis.size + activeGiftMarkers.size + 2) {
            addAll(markerTimesMillis)
            markInMs?.let { add(it) }
            markOutMs?.let { add(it) }
            for (g in activeGiftMarkers) add(g.atMillis)
        }.distinct()
    }
    val extraSnapMillisState = rememberUpdatedState(extraSnapMillis)
    val markerAndIoTargets = remember(markerTimesMillis, markInMs, markOutMs) {
        buildList(markerTimesMillis.size + 2) {
            markInMs?.let { add(MagnetTarget(it, priority = 2, kind = SnapTargetKind.MARK_IO)) }
            markOutMs?.let { add(MagnetTarget(it, priority = 2, kind = SnapTargetKind.MARK_IO)) }
            for (m in markerTimesMillis) add(MagnetTarget(m, priority = 1, kind = SnapTargetKind.MARKER))
        }
    }
    val dragSnapTargets = remember(seamTargets, markerAndIoTargets, danmakuPeakTargets) {
        seamTargets + markerAndIoTargets + danmakuPeakTargets
    }
    val dragSnapTargetsState = rememberUpdatedState(dragSnapTargets)
    val overlayPeerTargets = remember(seamsMillis, markerTimesMillis, markInMs, markOutMs, danmakuPeakMillis) {
        { peerEdges: List<Long> ->
            MagnetSnap.overlaySnapTargets(
                seamsMillis = seamsMillis,
                playheadMs = readPlayheadMs(),
                markerTimesMs = markerTimesMillis,
                markInMs = markInMs,
                markOutMs = markOutMs,
                peerEdgesMs = peerEdges,
                danmakuPeaksMs = danmakuPeakMillis,
            )
        }
    }
    val hoverTimeMsState = remember { mutableStateOf<Long?>(null) }
    val subtitleLaneCount = remember(subtitleItems) {
        (assignSubtitleLanes(subtitleItems, MAX_SUBTITLE_LANES).maxOfOrNull { it.lane + 1 } ?: 1)
            .coerceIn(1, MAX_SUBTITLE_LANES)
    }
    val tailPaddingPx = with(density) { 48.dp.toPx() }
    val tailPaddingPxState = rememberUpdatedState(tailPaddingPx)
    val wheelStepPx = with(density) { 84.dp.toPx() }
    val wheelStepPxState = rememberUpdatedState(wheelStepPx)
    val fitRightMarginPx = with(density) { TimelineMetrics.FIT_RIGHT_MARGIN_DP.dp.toPx() }
    val usableViewportPx = TimelineMetrics.usableViewportPx(viewportPx, fitRightMarginPx)
    val usableViewportPxState = rememberUpdatedState(usableViewportPx)
    val minPxPerSecond = remember(totalMs, usableViewportPx) {
        TimelineMetrics.effectiveMinPxPerSecond(totalMs, usableViewportPx)
    }
    val minPxState = rememberUpdatedState(minPxPerSecond)
    val mediaWidthPx = TimelineMetrics.xForTime(totalMs, pxPerSecond)
    val mediaWidthPxState = rememberUpdatedState(mediaWidthPx)
    val contentWidthPx = TimelineMetrics.scrollContentWidthPx(mediaWidthPx, viewportPx, usableViewportPx, tailPaddingPx)
    val maxScrollPx = (contentWidthPx - viewportPx).coerceAtLeast(0f)

    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            altPressedState.value = false
        }
    }

    val viewportPxState = rememberUpdatedState(viewportPx)
    val onViewportWidthPxState by rememberUpdatedState(onViewportWidthPx)
    val contentWidthPxState = rememberUpdatedState(contentWidthPx)
    val maxScrollPxState = rememberUpdatedState(maxScrollPx)
    val scrollPxState = remember {
        derivedStateOf { rawScrollPxState.floatValue.coerceIn(0f, maxScrollPxState.value) }
    }
    var didInitialAutoFit by remember(segments.isEmpty()) { mutableStateOf(false) }

    // 记录前一次缩放与已主动锚定过的目标 pxPerSecond，让外部快捷键缩放（Ctrl++/-/0、适配）也能精准锚定
    var prevPxPerSecond by remember { mutableFloatStateOf(pxPerSecond) }
    var pendingAnchoredPx by remember { mutableStateOf<Float?>(null) }

    // 首次打开长视频剪辑或拖入首段长素材时，如果当前默认 24 px/s 无法装进一屏且尚未手动缩放到别处，
    // 自动按当前视口宽度缩放到恰好完整概览整条时间线（短片 <= 一屏时保持 24 px/s 不强行拉宽）。
    LaunchedEffect(viewportPx, totalMs, didInitialAutoFit) {
        if (!didInitialAutoFit && viewportPx > 1f && totalMs > 0L) {
            didInitialAutoFit = true
            val defaultWidthPx = TimelineMetrics.xForTime(totalMs, TimelineMetrics.DEFAULT_PX_PER_SECOND)
            if (TimelineMetrics.exceedsFitWidth(defaultWidthPx, usableViewportPx) &&
                abs(pxState.value - TimelineMetrics.DEFAULT_PX_PER_SECOND) < 0.05f
            ) {
                rawScrollPxState.floatValue = 0f
                pendingAnchoredPx = TimelineMetrics.fitPxPerSecond(totalMs, usableViewportPx)
                currentOnFit(viewportPx)
            }
        }
    }

    SideEffect {
        if (pxPerSecond != prevPxPerSecond) {
            if (pxPerSecond != pendingAnchoredPx) {
                wheelDriver.cancel()
                rawScrollPxState.floatValue = TimelineMetrics.externalZoomScrollPx(
                    rawScrollPx = rawScrollPxState.floatValue,
                    playheadMs = readPlayheadMs(),
                    totalMs = totalMs,
                    oldPxPerSecond = prevPxPerSecond,
                    newPxPerSecond = pxPerSecond,
                    tailPaddingPx = tailPaddingPx,
                    viewportWidthPx = viewportPx,
                    usableViewportPx = usableViewportPx,
                )
            }
            pendingAnchoredPx = null
            prevPxPerSecond = pxPerSecond
        }
        if (pendingAnchoredPx == null) {
            liveZoomPxRef[0] = pxPerSecond
        }
    }

    LaunchedEffect(maxScrollPx) {
        if (rawScrollPxState.floatValue > maxScrollPx) {
            rawScrollPxState.floatValue = maxScrollPx
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { scrollPxState.value }.collect { s ->
            currentOnTrackScrollPx(s)
        }
    }

    // 播放或键盘微调时自动跟随播放头（用户手动拖拽播放头时让位）
    LaunchedEffect(Unit) {
        var prevPos = -1L
        snapshotFlow { readPlayheadMs() }.collect { pos ->
            val vp = viewportPxState.value
            if (prevPos >= 0L && pos != prevPos && !isUserScrubbingState.value && vp > 0f) {
                val phX = TimelineMetrics.xForTime(pos, pxState.value)
                val nextScroll = TimelineMetrics.followPlayheadScrollPx(
                    playheadX = phX,
                    currentScrollPx = scrollPxState.value,
                    viewportWidthPx = vp,
                    contentWidthPx = contentWidthPxState.value,
                    isPlaying = isPlayingState.value,
                )
                if (abs(nextScroll - scrollPxState.value) > 0.5f) {
                    wheelDriver.cancel()
                    rawScrollPxState.floatValue = nextScroll
                }
            }
            prevPos = pos
        }
    }

    fun seekWithSnap(rawTimeMs: Long, isDrag: Boolean) {
        val total = totalMsState.value
        val clampedRaw = if (total > 0L) rawTimeMs.coerceIn(0L, total) else rawTimeMs.coerceAtLeast(0L)
        lastRawScrubMs.value = if (isDrag) clampedRaw else null
        if (isMagnetCurrentlyActive()) {
            val res = if (isDrag) {
                MagnetSnap.snapTargetsDetailed(
                    edgeMillis = clampedRaw,
                    targets = dragSnapTargetsState.value,
                    pxPerSecond = pxState.value,
                    thresholdPx = snapThresholdPxState.value,
                    maxThresholdMillis = 650L,
                )
            } else {
                // 单击标尺/空轨使用更克制的磁吸，且仅靠近接缝时轻吸
                MagnetSnap.snapTargetsDetailed(
                    edgeMillis = clampedRaw,
                    targets = seamTargetsState.value,
                    pxPerSecond = pxState.value,
                    thresholdPx = (snapThresholdPxState.value * 0.7f).coerceAtLeast(6f),
                    maxThresholdMillis = 220L,
                )
            }
            snapGuideTimeMsState.value = if (isDrag && res.snapped) res.millis else null
            snapGuideKindState.value = if (isDrag && res.snapped) res.kind else null
            currentOnSeek(res.millis)
        } else {
            snapGuideTimeMsState.value = null
            snapGuideKindState.value = null
            currentOnSeek(clampedRaw)
        }
    }

    LaunchedEffect(effectiveMagnetEnabled) {
        val activeRaw = lastRawScrubMs.value
        val trackReeval = activeTrackReeval.value
        if (isUserScrubbingState.value && activeRaw != null) {
            seekWithSnap(activeRaw, isDrag = true)
        } else if (trackReeval != null) {
            trackReeval()
        } else if (!effectiveMagnetEnabled) {
            snapGuideTimeMsState.value = null
            snapGuideKindState.value = null
        }
    }

    fun applyAnchoredZoomPx(newPx: Float, anchorViewportX: Float) {
        val oldPx = liveZoomPxRef[0].takeIf { it.isFinite() && it > 0f } ?: pxState.value
        val vp = viewportPxState.value
        val newMediaW = TimelineMetrics.xForTime(totalMsState.value, newPx)
        val newContentW = TimelineMetrics.scrollContentWidthPx(newMediaW, vp, usableViewportPxState.value, tailPaddingPxState.value)
        wheelDriver.cancel()
        pendingAnchoredPx = newPx
        liveZoomPxRef[0] = newPx
        rawScrollPxState.floatValue = TimelineMetrics.anchoredScrollPx(
            currentScrollPx = rawScrollPxState.floatValue,
            anchorViewportX = anchorViewportX,
            oldPxPerSecond = oldPx,
            newPxPerSecond = newPx,
            contentWidthPx = newContentW,
            viewportWidthPx = vp,
        )
        currentOnZoomChange(newPx)
    }

    fun applyAnchoredZoom(newZoom: Float, anchorViewportX: Float) {
        val clampedZoom = newZoom.coerceIn(0f, 1f)
        val newPx = TimelineMetrics.pxPerSecondForZoom(clampedZoom, minPxState.value)
        applyAnchoredZoomPx(newPx, anchorViewportX)
    }

    fun triggerSmoothHorizontalScroll(deltaPx: Float) {
        if (!deltaPx.isFinite() || deltaPx == 0f) return
        val maxS = maxScrollPxState.value
        if (maxS <= 0f) return
        val cur = scrollPxState.value
        if ((deltaPx > 0f && cur >= maxS - 0.5f) || (deltaPx < 0f && cur <= 0.5f)) {
            if (abs(wheelDriver.remainingPx) < 0.5f) return
        }
        val reverses = (wheelDriver.remainingPx > 0f && deltaPx < 0f) ||
            (wheelDriver.remainingPx < 0f && deltaPx > 0f)
        val base = if (reverses || !wheelDriver.remainingPx.isFinite()) 0f else wheelDriver.remainingPx
        wheelDriver.remainingPx = (base + deltaPx).coerceIn(-2400f, 2400f)

        if (wheelDriver.animJob?.isActive != true) {
            wheelDriver.animJob = scope.launch {
                var lastNanos = 0L
                while (abs(wheelDriver.remainingPx) > 0f) {
                    val step = withFrameNanos { frameNanos ->
                        val dt = if (lastNanos == 0L) {
                            1f / 60f
                        } else {
                            ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                        }
                        lastNanos = frameNanos
                        val rem = wheelDriver.remainingPx
                        if (!rem.isFinite() || abs(rem) <= 0.5f) {
                            wheelDriver.remainingPx = 0f
                            if (rem.isFinite()) rem else 0f
                        } else {
                            val alpha = 1f - exp(-18f * dt)
                            val s = rem * alpha
                            val next = rem - s
                            if (abs(next) <= 0.5f) {
                                wheelDriver.remainingPx = 0f
                                rem
                            } else {
                                wheelDriver.remainingPx = next
                                s
                            }
                        }
                    }
                    if (step != 0f) {
                        val limit = maxScrollPxState.value
                        val before = rawScrollPxState.floatValue
                        val after = (before + step).coerceIn(0f, limit)
                        rawScrollPxState.floatValue = after
                        if (abs(after - before) < 0.01f && abs(step) >= 0.5f) {
                            wheelDriver.remainingPx = 0f
                            break
                        }
                    }
                }
            }
        }
    }

    val handleScrubStart = remember {
        {
            isUserScrubbingState.value = true
            wheelDriver.cancel()
            currentOnScrubStart()
        }
    }
    val handleScrubEnd = remember {
        {
            isUserScrubbingState.value = false
            lastRawScrubMs.value = null
            snapGuideTimeMsState.value = null
            currentOnScrubEnd()
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { edgeScrollPointerRootX.value != null }.collect { active ->
            if (!active) return@collect
            var lastNanos = 0L
            while (edgeScrollPointerRootX.value != null) {
                val pointerX = edgeScrollPointerRootX.value ?: break
                withFrameNanos { frameNanos ->
                    val dt = if (lastNanos == 0L) {
                        1f / 60f
                    } else {
                        ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    }
                    lastNanos = frameNanos
                    val vp = viewportPxState.value
                    val maxS = maxScrollPxState.value
                    if (vp > 0f && maxS > 0f) {
                        val vpLeft = viewportLeftInRootState.value
                        val vpRight = vpLeft + vp
                        val zone = edgeZonePxState.value.coerceAtMost(vp * 0.25f)
                        if (zone > 1f) {
                            val speedPxPerSec = when {
                                pointerX < vpLeft + zone -> {
                                    val depth = ((vpLeft + zone - pointerX) / zone).coerceIn(0f, 1f)
                                    -(120f + 520f * depth)
                                }
                                pointerX > vpRight - zone -> {
                                    val depth = ((pointerX - (vpRight - zone)) / zone).coerceIn(0f, 1f)
                                    120f + 520f * depth
                                }
                                else -> 0f
                            }
                            if (speedPxPerSec != 0f) {
                                val cur = rawScrollPxState.floatValue.coerceIn(0f, maxS)
                                val next = (cur + speedPxPerSec * dt).coerceIn(0f, maxS)
                                if (abs(next - cur) > 0.01f) {
                                    wheelDriver.cancel()
                                    rawScrollPxState.floatValue = next
                                    activeEdgeReeval.value?.invoke()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Surface(
        color = EditorColors.Track,
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInRoot()
                surfaceLeftInRoot = bounds.left
                currentOnTimelineBounds?.invoke(bounds)
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val anyPressed = event.changes.any { it.pressed }
                        val nextAlt = if (event.type == PointerEventType.Exit && !anyPressed) {
                            false
                        } else {
                            event.keyboardModifiers.isAltPressed
                        }
                        if (altPressedState.value != nextAlt) {
                            altPressedState.value = nextAlt
                        }
                        if (event.type == PointerEventType.Scroll) {
                            val firstChange = event.changes.firstOrNull() ?: continue
                            val mods = event.keyboardModifiers
                            if (mods.isCtrlPressed || mods.isMetaPressed) {
                                val deltaY = event.changes.fold(0f) { acc, c -> acc + c.scrollDelta.y }
                                if (deltaY != 0f) {
                                    val vp = viewportPxState.value
                                    val anchorInVp = (surfaceLeftInRoot + firstChange.position.x - viewportLeftInRoot)
                                        .coerceIn(0f, vp.coerceAtLeast(1f))
                                    val factor = 1.18f.pow((-deltaY).coerceIn(-3f, 3f))
                                    val basePx = liveZoomPxRef[0].takeIf { it.isFinite() && it > 0f } ?: pxState.value
                                    val nextPx = TimelineMetrics.stepZoomPxPerSecond(basePx, factor, minPxState.value)
                                    applyAnchoredZoomPx(nextPx, anchorInVp)
                                }
                                event.changes.forEach { it.consume() }
                            } else {
                                var dx = 0f
                                var dy = 0f
                                for (c in event.changes) {
                                    dx += c.scrollDelta.x
                                    dy += c.scrollDelta.y
                                }
                                val axisDelta = if (abs(dx) > abs(dy)) dx else dy
                                if (axisDelta != 0f && maxScrollPxState.value > 0f) {
                                    triggerSmoothHorizontalScroll(axisDelta * wheelStepPxState.value)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var panning = false
                    var lastX = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val first = event.changes.firstOrNull() ?: continue
                        if (!panning) {
                            if (event.type == PointerEventType.Press && event.buttons.isTertiaryPressed) {
                                panning = true
                                lastX = first.position.x
                                wheelDriver.cancel()
                                event.changes.forEach { it.consume() }
                            }
                        } else {
                            if (!event.buttons.isTertiaryPressed ||
                                event.type == PointerEventType.Release ||
                                event.type == PointerEventType.Exit
                            ) {
                                panning = false
                                if (event.type == PointerEventType.Release) {
                                    event.changes.forEach { it.consume() }
                                }
                            } else if (event.type == PointerEventType.Move) {
                                val x = first.position.x
                                val dx = x - lastX
                                lastX = x
                                if (dx != 0f && maxScrollPxState.value > 0f) {
                                    rawScrollPxState.floatValue = (rawScrollPxState.floatValue - dx)
                                        .coerceIn(0f, maxScrollPxState.value)
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
    ) {
        val selectedSeg = segments.getOrNull(selectedIndex)
        Column(modifier = Modifier.fillMaxSize().padding(bottom = 2.dp)) {
            TimelineToolbar(
                magnetEnabled = magnetEnabled,
                pxPerSecond = pxPerSecond,
                minPxPerSecond = minPxPerSecond,
                canUndo = canUndo,
                canRedo = canRedo,
                canSplit = canSplit,
                hasSelection = selectedIndex in segments.indices,
                selectedIndex = selectedIndex,
                selectedIsVideo = selectedSeg is ClipSegment.Video,
                selectedReversed = (selectedSeg as? ClipSegment.Video)?.reversed == true,
                selectedDisabled = selectedSeg?.disabled == true,
                canTrimLeft = canTrimLeft,
                canTrimRight = canTrimRight,
                markInMs = markInMs,
                markOutMs = markOutMs,
                onMarkIn = onMarkIn,
                onMarkOut = onMarkOut,
                onExtractRange = onExtractRange,
                onClearMarks = onClearMarks,
                onUndo = onUndo,
                onRedo = onRedo,
                onSplit = onSplit,
                onDelete = onDelete,
                onTrimLeftToPlayhead = onTrimLeftToPlayhead,
                onTrimRightToPlayhead = onTrimRightToPlayhead,
                onFreezeFrame = onFreezeFrame,
                onToggleReverse = onToggleReverse,
                onToggleDisable = onToggleDisable,
                onToggleDisableSelected = onToggleDisableSelected,
                onQuickSave = onQuickSave,
                onToggleMagnet = onToggleMagnet,
                onAddTextOverlay = onAddTextOverlay,
                onAddMarker = onAddMarker,
                connectedClipsFollow = connectedClipsFollow,
                onToggleConnectedFollow = onToggleConnectedFollow,
                toolMode = toolMode,
                onToolModeChange = onToolModeChange,
                mainTrackLocked = mainTrackLocked,
                readPlayheadMs = readPlayheadMs,
                totalMs = totalMs,
                onFit = {
                    wheelDriver.cancel()
                    rawScrollPxState.floatValue = 0f
                    val fitPx = TimelineMetrics.fitPxPerSecond(totalMsState.value, usableViewportPx)
                    pendingAnchoredPx = fitPx
                    liveZoomPxRef[0] = fitPx
                    onFit(viewportPx)
                },
                onStepZoom = { factor ->
                    val vp = viewportPx
                    val basePx = liveZoomPxRef[0].takeIf { it.isFinite() && it > 0f } ?: pxState.value
                    val phX = TimelineMetrics.xForTime(readPlayheadMs(), basePx)
                    val phLocal = phX - rawScrollPxState.floatValue
                    val anchor = if (phLocal in 0f..vp) phLocal else vp / 2f
                    val nextPx = TimelineMetrics.stepZoomPxPerSecond(basePx, factor, minPxState.value)
                    applyAnchoredZoomPx(nextPx, anchor)
                },
                onZoomChange = { newZoom ->
                    val vp = viewportPx
                    val phX = TimelineMetrics.xForTime(readPlayheadMs(), pxState.value)
                    val phLocal = phX - scrollPxState.value
                    val anchor = if (phLocal in 0f..vp) phLocal else vp / 2f
                    applyAnchoredZoom(newZoom, anchor)
                },
            )

            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(EditorColors.Divider))

            Row(modifier = Modifier.fillMaxWidth().weight(1f).padding(end = 10.dp)) {
                val showGiftStrip = activeGiftMarkers.isNotEmpty() && totalMs > 0L
                val showDensityStrip = showDanmaku && (danmakuTimestamps.isNotEmpty() || activeGiftMarkers.isNotEmpty())
                val showDensityRow = showDensityStrip && totalMs > 0L && mediaWidthPx > 0f
                val trackScrollVert = rememberScrollState()
                val audioLaneLayout = remember(audioSegments) { assignAudioLanes(audioSegments) }
                TrackHead(
                    segmentCount = segments.size,
                    showDensityRow = showDensityRow,
                    showGiftMarkerTrack = showGiftStrip,
                    showSubtitleTrack = showSubtitleTrack,
                    subtitleCount = subtitleItems.size,
                    subtitleLaneCount = subtitleLaneCount,
                    subtitleHidden = subtitleTrackHidden,
                    subtitleLocked = subtitleTrackLocked,
                    mainLocked = mainTrackLocked,
                    mainMuted = mainTrackMuted,
                    onToggleSubtitleHidden = onToggleSubtitleHidden,
                    onToggleSubtitleLocked = onToggleSubtitleLocked,
                    onAddSubtitle = onAddSubtitleAt?.let { add -> { add(readPlayheadMs()) } },
                    onToggleMainLocked = onToggleMainLocked,
                    onToggleMainMuted = onToggleMainMuted,
                    onToggleDanmakuCollapse = onToggleDanmakuCollapse,
                    verticalScrollState = trackScrollVert,
                    audioSegmentCount = audioSegments.size,
                    audioLaneCount = audioLaneLayout.second,
                    textOverlayCount = textOverlays.size,
                    pipOverlayCount = pipOverlays.size,
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds()
                        .onSizeChanged {
                            val w = it.width.toFloat()
                            viewportPx = w
                            onViewportWidthPxState(w)
                        }
                        .onGloballyPositioned { viewportLeftInRoot = it.boundsInRoot().left },
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(trackScrollVert),
                            ) {
                            val effectiveViewport = if (viewportPx > 0f) viewportPx else 1280f
                            // 标尺、弹幕密度条与主轨共用同一外层盒，让播放头红帽延展至标尺下沿、磁吸导引线跨出标尺底缘向下贯通
                            val currentToolModeState = rememberUpdatedState(toolMode)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pointerInput(Unit) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                                if (currentToolModeState.value != EditorToolMode.RAZOR) continue
                                                when (ev.type) {
                                                    PointerEventType.Move, PointerEventType.Enter -> {
                                                        val pos = ev.changes.firstOrNull()?.position ?: continue
                                                        val contentX = (pos.x + scrollPxState.value).coerceAtLeast(0f)
                                                        val rawMs = TimelineMetrics.timeForX(contentX, pxState.value)
                                                        val snappedMs = if (isMagnetCurrentlyActive()) {
                                                            val targets = dragSnapTargetsState.value + MagnetTarget(
                                                                readPlayheadMs(),
                                                                priority = 2,
                                                                kind = SnapTargetKind.PLAYHEAD,
                                                            )
                                                            MagnetSnap.snapTargetsDetailed(
                                                                edgeMillis = rawMs,
                                                                targets = targets,
                                                                pxPerSecond = pxState.value,
                                                                thresholdPx = snapThresholdPxState.value,
                                                                maxThresholdMillis = 450L,
                                                            ).millis
                                                        } else {
                                                            rawMs
                                                        }
                                                        hoverTimeMsState.value = snappedMs
                                                    }
                                                    PointerEventType.Exit -> hoverTimeMsState.value = null
                                                    else -> Unit
                                                }
                                            }
                                        }
                                    },
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Box(modifier = Modifier.fillMaxWidth().height(24.dp)) {
                                        TimeRuler(
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPx = viewportPx,
                                            mediaWidthPxState = mediaWidthPxState,
                                            onScrubStart = handleScrubStart,
                                            onScrubEnd = handleScrubEnd,
                                            onSeek = { timeMs, dragging -> seekWithSnap(timeMs, isDrag = dragging) },
                                            onHoverTime = { hoverTimeMsState.value = it },
                                            onEdgeDragRootX = { edgeScrollPointerRootX.value = it },
                                            onRegisterEdgeReeval = { activeEdgeReeval.value = it },
                                        )
                                        if (markers.isNotEmpty() && onJumpToMarker != null && onDeleteMarker != null) {
                                            MarkerRulerOverlay(
                                                markers = markers,
                                                pxPerSecond = pxPerSecond,
                                                scrollPxState = scrollPxState,
                                                viewportWidthPx = viewportPx,
                                                onJumpToMarker = onJumpToMarker,
                                                onDeleteMarker = onDeleteMarker,
                                                modifier = Modifier.zIndex(4f),
                                            )
                                        }
                                    }

                                    val showAnyTimelineStrip = (showDensityStrip && totalMs > 0L && mediaWidthPx > 0f) || showGiftStrip
                                    if (showAnyTimelineStrip) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .guideAnchor(GuideAnchorId.EDITOR_TIMELINE_DENSITY_GIFTS),
                                        ) {
                                    if (showDensityStrip && totalMs > 0L && mediaWidthPx > 0f) {
                                        val maxBufferW = minOf(
                                            mediaWidthPx,
                                            maxOf(effectiveViewport * 3f, effectiveViewport).coerceAtMost(8000f),
                                        )
                                        fun computeDensityBufferWindow(scroll: Float): Pair<Float, Float> {
                                            if (mediaWidthPx <= maxBufferW) return 0f to mediaWidthPx
                                            val halfPad = ((maxBufferW - effectiveViewport) / 2f).coerceAtLeast(0f)
                                            val start = (scroll - halfPad).coerceIn(0f, (mediaWidthPx - maxBufferW).coerceAtLeast(0f))
                                            return start to (start + maxBufferW).coerceAtMost(mediaWidthPx)
                                        }
                                        var bakedWindow by remember(mediaWidthPx, effectiveViewport) {
                                            mutableStateOf(
                                                Snapshot.withoutReadObservation {
                                                    computeDensityBufferWindow(scrollPxState.value)
                                                },
                                            )
                                        }
                                        LaunchedEffect(mediaWidthPx, effectiveViewport, maxBufferW) {
                                            if (mediaWidthPx > maxBufferW) {
                                                snapshotFlow {
                                                    val s = scrollPxState.value
                                                    val w = bakedWindow
                                                    val vpEnd = (s + effectiveViewport).coerceAtMost(mediaWidthPx)
                                                    val outLeft = s < w.first && w.first > 0f
                                                    val outRight = vpEnd > w.second && w.second < mediaWidthPx
                                                    if (outLeft || outRight) s else null
                                                }.collect { needScroll ->
                                                    if (needScroll != null) {
                                                        bakedWindow = computeDensityBufferWindow(needScroll)
                                                    }
                                                }
                                            }
                                        }
                                        val dividerLineColor = EditorColors.Divider
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(30.dp)
                                                .background(EditorColors.Track)
                                                .drawBehind {
                                                    val stroke = 1.dp.toPx()
                                                    drawRect(
                                                        color = dividerLineColor,
                                                        topLeft = Offset(0f, size.height - stroke),
                                                        size = Size(size.width, stroke),
                                                    )
                                                }
                                                .clipToBounds()
                                                .testTag("timeline_danmaku_strip"),
                                        ) {
                                            val bakedStart = bakedWindow.first.coerceIn(0f, mediaWidthPx)
                                            val bakedEnd = bakedWindow.second.coerceIn(bakedStart, mediaWidthPx)
                                            val bakedWidthPx = (bakedEnd - bakedStart).coerceAtLeast(0f)
                                            if (bakedWidthPx >= 1f) {
                                                val startFrac = (bakedStart / mediaWidthPx).coerceIn(0f, 1f)
                                                val endFrac = (bakedEnd / mediaWidthPx).coerceIn(startFrac, 1f)
                                                val onDensitySeek = remember(totalMsState) {
                                                    { targetMs: Long ->
                                                        snapGuideTimeMsState.value = null
                                                        val total = totalMsState.value
                                                        val directMs = if (total > 0L) {
                                                            targetMs.coerceIn(0L, total)
                                                        } else {
                                                            targetMs.coerceAtLeast(0L)
                                                        }
                                                        currentOnSeek(directMs)
                                                    }
                                                }
                                                val visibleLeftProvider = remember(bakedStart, scrollPxState) {
                                                    { (scrollPxState.value - bakedStart).coerceAtLeast(0f) }
                                                }
                                                CalmTimelineDensityStrip(
                                                    timestamps = danmakuTimestamps,
                                                    totalMillis = totalMs,
                                                    height = 30.dp,
                                                    onSeek = onDensitySeek,
                                                    viewportStartFraction = startFrac,
                                                    viewportEndFraction = endFrac,
                                                    giftMarkers = activeGiftMarkers,
                                                    onGiftMarkerClick = onGiftMarkerClick,
                                                    onGiftMarkerClip = onApplyGiftRange,
                                                    visibleWidthPx = effectiveViewport.roundToInt().coerceAtLeast(1),
                                                    visibleLeftInStripProvider = visibleLeftProvider,
                                                    modifier = Modifier
                                                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                                        .offset { IntOffset((bakedStart - scrollPxState.value).roundToInt(), 0) }
                                                        .width(with(density) { bakedWidthPx.toDp() }.coerceAtLeast(1.dp)),
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }

                                    if (showGiftStrip) {
                                        GiftMarkerStrip(
                                            markers = activeGiftMarkers,
                                            totalMillis = totalMs,
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPxState = viewportPxState,
                                            onMarkerClick = onGiftMarkerClick,
                                            onApplyRange = onApplyGiftRange,
                                            modifier = Modifier.fillMaxWidth().testTag("timeline_gift_strip"),
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }
                                        }
                                    }

                                    if (textOverlays.isNotEmpty()) {
                                        val textSnapTargets = remember(seamsMillis, markerTimesMillis, markInMs, markOutMs, danmakuPeakMillis, textOverlays, readPlayheadMs()) {
                                            overlayPeerTargets(textOverlays.flatMap { listOf(it.startAtMillis, it.endAtMillis) })
                                        }
                                        TextOverlayTrackContent(
                                            overlays = textOverlays,
                                            selectedId = selectedTextOverlayId,
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPx = viewportPx,
                                            onSelect = { onSelectTextOverlay?.invoke(it) },
                                            onMove = { id, ms -> onMoveTextOverlay?.invoke(id, ms) },
                                            onDelete = { onDeleteTextOverlay?.invoke(it) },
                                            onToggleDisabled = { onToggleTextOverlayDisabled?.invoke(it) },
                                            magnetActive = effectiveMagnetEnabled,
                                            snapTargets = textSnapTargets,
                                            onSnapGuideChange = { ms ->
                                                snapGuideTimeMsState.value = ms
                                                snapGuideKindState.value = null
                                            },
                                        )
                                    }

                                    if (pipOverlays.isNotEmpty()) {
                                        val pipSnapTargets = remember(seamsMillis, markerTimesMillis, markInMs, markOutMs, danmakuPeakMillis, pipOverlays, readPlayheadMs()) {
                                            overlayPeerTargets(pipOverlays.flatMap { listOf(it.startAtMillis, it.endAtMillis) })
                                        }
                                        PipOverlayTrackContent(
                                            overlays = pipOverlays,
                                            selectedId = selectedPipOverlayId,
                                            labelOf = { pip -> pipLabelOf?.invoke(pip) ?: pip.source.ref.substringAfterLast('/') },
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPx = viewportPx,
                                            onSelect = { onSelectPipOverlay?.invoke(it) },
                                            onMove = { id, ms -> onMovePipOverlay?.invoke(id, ms) },
                                            onDelete = { onDeletePipOverlay?.invoke(it) },
                                            onToggleDisabled = { onTogglePipOverlayDisabled?.invoke(it) },
                                            magnetActive = effectiveMagnetEnabled,
                                            snapTargets = pipSnapTargets,
                                            onSnapGuideChange = { ms ->
                                                snapGuideTimeMsState.value = ms
                                                snapGuideKindState.value = null
                                            },
                                        )
                                    }

                                    if (showSubtitleTrack) {
                                        SubtitleTrackContent(
                                            items = subtitleItems,
                                            selectedSubtitleId = selectedSubtitleId,
                                            laneCount = subtitleLaneCount,
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPx = viewportPx,
                                            toolMode = toolMode,
                                            locked = subtitleTrackLocked,
                                            hidden = subtitleTrackHidden,
                                            seamsMillisState = seamsMillisState,
                                            danmakuPeakMillisState = danmakuPeakMillisState,
                                            isMagnetActive = isMagnetCurrentlyActive,
                                            readPlayheadMs = readPlayheadMs,
                                            onSnapGuide = { snapGuideTimeMsState.value = it },
                                            onSelectSubtitle = { id -> onSelectSubtitle?.invoke(id) },
                                            onSeek = { ms -> seekWithSnap(ms, isDrag = false) },
                                            onEditGestureStart = { onSubtitleGestureStart?.invoke() },
                                            onEditGestureEnd = { onSubtitleGestureEnd?.invoke() },
                                            onMoveSubtitleFromOrigin = { id, delta -> onMoveSubtitleFromOrigin?.invoke(id, delta) },
                                            onTrimSubtitleFromOrigin = { id, edge, delta -> onTrimSubtitleFromOrigin?.invoke(id, edge, delta) },
                                            onCommitInlineText = { id, text -> onCommitSubtitleText?.invoke(id, text) },
                                            onSplitSubtitleAt = { id, ms -> onSplitSubtitleAt?.invoke(id, ms) },
                                            onMergeNextSubtitle = { id -> onMergeNextSubtitle?.invoke(id) },
                                            onDeleteSubtitle = { id -> onDeleteSubtitle?.invoke(id) },
                                            onAddSubtitleAt = { ms -> onAddSubtitleAt?.invoke(ms) },
                                            onTextEditingChange = { editing -> onTextEditingChange?.invoke(editing) },
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }

                                    Box(modifier = Modifier.fillMaxWidth().height(76.dp)) {
                                        TrackContent(
                                            segments = segments,
                                            segmentsState = segmentsState,
                                            seamsMillisState = seamsMillisState,
                                            danmakuPeakMillisState = danmakuPeakMillisState,
                                            selectedIndex = selectedIndex,
                                            selectedIds = selectedIds,
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPx = viewportPx,
                                            mediaWidthPxState = mediaWidthPxState,
                                            segmentCovers = segmentCovers,
                                            coverCache = coverCache,
                                            segmentMaterials = segmentMaterials,
                                            waveformPeaksByPath = waveformPeaksByPath,
                                            thumbCache = thumbCache,
                                            showWaveforms = showWaveforms,
                                            showMultiFrameThumbs = showMultiFrameThumbs,
                                            toolMode = toolMode,
                                            mainTrackLocked = mainTrackLocked,
                                            mainTrackMuted = mainTrackMuted,
                                            onSelect = onSelect,
                                            onSelectWithModifiers = onSelectWithModifiers,
                                            onSeek = { timeMs, dragging -> seekWithSnap(timeMs, isDrag = dragging) },
                                            onScrubStart = handleScrubStart,
                                            onScrubEnd = handleScrubEnd,
                                            onMove = onMove,
                                            onResizeStart = onResizeStart,
                                            onResize = onResize,
                                            onResizeFromOrigin = onResizeFromOrigin,
                                            onResizeEnd = onResizeEnd,
                                            onTrackBounds = onTrackBounds,
                                            isMagnetActive = isMagnetCurrentlyActive,
                                            readPlayheadMs = readPlayheadMs,
                                            onSnapGuide = {
                                                snapGuideTimeMsState.value = it
                                                if (it == null) snapGuideKindState.value = null
                                            },
                                            onSnapGuideKind = { snapGuideKindState.value = it },
                                            extraSnapMillisState = extraSnapMillisState,
                                            snapThresholdPx = snapThresholdPx,
                                            compoundClips = compoundClips,
                                            onMarqueeSelect = onMarqueeSelect,
                                            onMoveSegmentGroup = onMoveSegmentGroup,
                                            onBatchMute = onBatchMute,
                                            onBatchDisable = onBatchDisable,
                                            onBatchDuplicate = onBatchDuplicate,
                                            onBatchDelete = onBatchDelete,
                                            onPackCompoundClip = onPackCompoundClip,
                                            onToggleCompoundCollapsed = onToggleCompoundCollapsed,
                                            onUnpackCompoundClip = onUnpackCompoundClip,
                                            onInternalDraggingChange = { isInternalDraggingState.value = it },
                                            onRegisterActiveReeval = { activeTrackReeval.value = it },
                                            onEdgeDragRootX = { edgeScrollPointerRootX.value = it },
                                            onRegisterEdgeReeval = { activeEdgeReeval.value = it },
                                            externalDropInsertIndex = externalDropInsertIndex,
                                            externalDropTimeMs = externalDropTimeMs,
                                            externalDropSnapped = externalDropSnapped,
                                            onDuplicate = onDuplicate,
                                            onSetMarksToSegment = onSetMarksToSegment,
                                            onSplit = onSplit,
                                            onSplitAtMillis = onSplitAtMillis,
                                            onDelete = onDelete,
                                            canSplit = canSplit,
                                            onTrimLeftToPlayhead = onTrimLeftToPlayhead,
                                            onTrimRightToPlayhead = onTrimRightToPlayhead,
                                            onFreezeFrame = onFreezeFrame,
                                            onToggleReverse = onToggleReverse,
                                            onToggleDisable = onToggleDisable,
                                            onToggleMute = onToggleMute,
                                            canTrimLeft = canTrimLeft,
                                            canTrimRight = canTrimRight,
                                            selectedTransitionIndex = selectedTransitionIndex,
                                            onSelectTransition = onSelectTransition,
                                        )
                                    }

                                    if (audioSegments.isNotEmpty()) {
                                        AudioTrackContent(
                                            audioSegments = audioSegments,
                                            selectedAudioId = selectedAudioId,
                                            pxPerSecond = pxPerSecond,
                                            scrollPxState = scrollPxState,
                                            viewportWidthPx = viewportPx,
                                            audioLabelOf = audioLabelOf,
                                            onSelectAudio = onSelectAudio,
                                            onMoveAudio = onMoveAudio,
                                            onDeleteAudio = onDeleteAudio,
                                            onToggleAudioMute = onToggleAudioMute,
                                            onToggleAudioDisabled = onToggleAudioDisabled,
                                            toolMode = toolMode,
                                            isMagnetActive = isMagnetCurrentlyActive,
                                            snapTargetsProvider = { excludeId ->
                                                val peerEdges = audioSegments
                                                    .filter { it.id != excludeId }
                                                    .flatMap { listOf(it.startAtMillis, it.startAtMillis + it.durationMillis) }
                                                overlayPeerTargets(peerEdges)
                                            },
                                            snapThresholdPx = snapThresholdPx,
                                            onSnapGuide = { ms, kind ->
                                                snapGuideTimeMsState.value = ms
                                                snapGuideKindState.value = kind
                                            },
                                            onSplitAudioAtMillis = onSplitAudioAtMillis,
                                        )
                                    }
                                }

                                if (markInMs != null || markOutMs != null) {
                                    MarkRangeOverlay(
                                        markInMs = markInMs,
                                        markOutMs = markOutMs,
                                        pxPerSecond = pxPerSecond,
                                        scrollPxState = scrollPxState,
                                        rulerHeight = 24.dp,
                                        modifier = Modifier.matchParentSize(),
                                    )
                                }

                                // 播放头：通过 readPlayheadMs 在 offset 阶段延迟读取，避免 30fps 重组整轨
                                PlayheadOverlay(
                                    readPlayheadMs = readPlayheadMs,
                                    pxPerSecond = pxPerSecond,
                                    scrollPxState = scrollPxState,
                                    mediaWidthPxState = mediaWidthPxState,
                                    snapGuideTimeMsState = activeSnapGuideMsState,
                                    isUserScrubbingState = isUserScrubbingState,
                                    onScrubStart = handleScrubStart,
                                    onScrubEnd = handleScrubEnd,
                                    onSeek = { timeMs -> seekWithSnap(timeMs, isDrag = true) },
                                    onEdgeDragRootX = { edgeScrollPointerRootX.value = it },
                                    onRegisterEdgeReeval = { activeEdgeReeval.value = it },
                                    modifier = Modifier.matchParentSize(),
                                )

                                // 磁吸参考竖线（zIndex 22f 高于 PlayheadOverlay 的 20f）：跨出标尺底缘向下贯穿弹幕条与主轨
                                SnapGuideOverlay(
                                    guideMsState = activeSnapGuideMsState,
                                    guideKindState = snapGuideKindState,
                                    pxPerSecond = pxPerSecond,
                                    scrollPxState = scrollPxState,
                                    viewportWidthPxState = viewportPxState,
                                    rulerHeight = 24.dp,
                                    modifier = Modifier.matchParentSize().zIndex(22f),
                                )

                                // 鼠标悬浮标尺预览竖线与精确时间码气泡（剃刀模式下全轨红线 + 剪开提示）
                                HoverGuideOverlay(
                                    hoverTimeMsState = hoverTimeMsState,
                                    pxPerSecond = pxPerSecond,
                                    scrollPxState = scrollPxState,
                                    viewportWidthPxState = viewportPxState,
                                    rulerHeight = 24.dp,
                                    suppressedByScrubState = isUserScrubbingState,
                                    suppressedByDragState = isInternalDraggingState,
                                    toolMode = toolMode,
                                    modifier = Modifier.matchParentSize().zIndex(19f),
                                )
                            }
                            }
                            if (trackScrollVert.maxValue > 0) {
                                com.liverec.desktop.ui.components.AppVerticalScrollbar(
                                    scrollState = trackScrollVert,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                )
                            }
                        }

                        TimelineHorizontalScrollbar(
                            scrollPxState = scrollPxState,
                            contentWidthPx = contentWidthPx,
                            viewportWidthPx = viewportPx,
                            onScrollTo = { next ->
                                wheelDriver.cancel()
                                rawScrollPxState.floatValue = next.coerceIn(0f, maxScrollPxState.value)
                            },
                            modifier = Modifier.fillMaxWidth().height(10.dp),
                        )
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
    minPxPerSecond: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    canSplit: Boolean,
    hasSelection: Boolean,
    selectedIndex: Int,
    selectedIsVideo: Boolean,
    selectedReversed: Boolean,
    selectedDisabled: Boolean,
    canTrimLeft: Boolean,
    canTrimRight: Boolean,
    markInMs: Long?,
    markOutMs: Long?,
    onMarkIn: (() -> Unit)?,
    onMarkOut: (() -> Unit)?,
    onExtractRange: (() -> Unit)?,
    onClearMarks: (() -> Unit)? = null,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onTrimLeftToPlayhead: (() -> Unit)?,
    onTrimRightToPlayhead: (() -> Unit)?,
    onFreezeFrame: (() -> Unit)?,
    onToggleReverse: ((Int) -> Unit)?,
    onToggleDisable: ((Int) -> Unit)?,
    onToggleDisableSelected: (() -> Unit)? = null,
    onQuickSave: () -> Unit,
    onToggleMagnet: () -> Unit,
    onAddTextOverlay: (() -> Unit)? = null,
    onAddMarker: (() -> Unit)? = null,
    connectedClipsFollow: Boolean = true,
    onToggleConnectedFollow: (() -> Unit)? = null,
    onFit: () -> Unit,
    onZoomChange: (Float) -> Unit,
    toolMode: EditorToolMode = EditorToolMode.SELECT,
    onToolModeChange: ((EditorToolMode) -> Unit)? = null,
    mainTrackLocked: Boolean = false,
    readPlayheadMs: () -> Long = { 0L },
    totalMs: Long = 0L,
    onStepZoom: ((Float) -> Unit)? = null,
) {
    val toolbarScroll = rememberScrollState()
    val hasDisableHandler = onToggleDisableSelected != null || onToggleDisable != null
    val neededToolbarDp = 310f +
        (if (onToolModeChange != null) 66f else 0f) +
        (if (onTrimLeftToPlayhead != null) 30f else 0f) +
        (if (onTrimRightToPlayhead != null) 30f else 0f) +
        (if (onFreezeFrame != null) 30f else 0f) +
        (if (onToggleReverse != null) 30f else 0f) +
        (if (hasDisableHandler) 30f else 0f) +
        (if (onMarkIn != null) 56f else 0f) +
        (if (onMarkOut != null) 56f else 0f) +
        (if (markInMs != null && markOutMs != null && markOutMs > markInMs && onExtractRange != null) 62f else 0f) +
        (if ((markInMs != null || markOutMs != null) && onClearMarks != null) 56f else 0f) +
        (if (onAddTextOverlay != null) 56f else 0f) +
        (if (onAddMarker != null) 46f else 0f) +
        (if (onToggleConnectedFollow != null) 54f else 0f)
    Row(
        modifier = Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val needsScroll = maxWidth < neededToolbarDp.dp
            DockScope(preset = DockPreset.CompactToolbar) { timelineDock ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (needsScroll) Modifier.horizontalScroll(toolbarScroll) else Modifier)
                    .dockPointerTrack(timelineDock),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
            if (onToolModeChange != null) {
                ToolIcon(
                    icon = Icons.Default.NearMe,
                    description = tr("选择指针工具 (A)"),
                    enabled = true,
                    onClick = { onToolModeChange(EditorToolMode.SELECT) },
                    active = toolMode == EditorToolMode.SELECT,
                )
                ToolIcon(
                    icon = Icons.Default.ContentCut,
                    description = tr("剃刀切割工具：单击片段或字幕直接切开 (B)"),
                    enabled = true,
                    onClick = {
                        onToolModeChange(
                            if (toolMode == EditorToolMode.RAZOR) EditorToolMode.SELECT else EditorToolMode.RAZOR,
                        )
                    },
                    active = toolMode == EditorToolMode.RAZOR,
                )
                Box(modifier = Modifier.padding(horizontal = 4.dp).width(1.dp).height(14.dp).background(EditorColors.Divider))
            }
            ToolIcon(Icons.AutoMirrored.Filled.Undo, tr("撤销 (Ctrl+Z)"), canUndo, onUndo)
            ToolIcon(Icons.AutoMirrored.Filled.Redo, tr("重做 (Ctrl+Y)"), canRedo, onRedo)
            ToolIcon(Icons.Default.Save, tr("保存草稿 (Ctrl+S)"), true, onQuickSave)
            Box(modifier = Modifier.padding(horizontal = 4.dp).width(1.dp).height(14.dp).background(EditorColors.Divider))
            SplitAtPlayheadButton(
                description = tr("在播放头处分割 (S)"),
                enabled = canSplit && !mainTrackLocked,
                onClick = onSplit,
            )
            ToolIcon(Icons.Default.Delete, tr("删除选中片段 (Delete)"), hasSelection && !mainTrackLocked, onDelete)
            if (onTrimLeftToPlayhead != null) {
                ToolIcon(Icons.Default.FirstPage, tr("裁剪至播放头左侧 (Q)"), canTrimLeft && !mainTrackLocked, onTrimLeftToPlayhead)
            }
            if (onTrimRightToPlayhead != null) {
                ToolIcon(Icons.AutoMirrored.Filled.LastPage, tr("裁剪至播放头右侧 (W)"), canTrimRight && !mainTrackLocked, onTrimRightToPlayhead)
            }
            if (onFreezeFrame != null) {
                ToolIcon(Icons.Default.PhotoCamera, tr("在播放头定格 (3s)"), hasSelection && !mainTrackLocked, onFreezeFrame)
            }
            if (onToggleReverse != null) {
                ToolIcon(
                    icon = Icons.Default.Replay,
                    description = if (selectedReversed) tr("关闭视频倒放") else tr("开启视频倒放"),
                    enabled = selectedIsVideo && !mainTrackLocked,
                    onClick = { onToggleReverse(selectedIndex) },
                    active = selectedIsVideo && selectedReversed,
                )
            }
            val toggleDisableHandler = onToggleDisableSelected ?: onToggleDisable?.let { cb -> { cb(selectedIndex) } }
            if (toggleDisableHandler != null) {
                ToolIcon(
                    icon = if (selectedDisabled) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    description = if (selectedDisabled) tr("启用选中片段 (V)") else tr("隐藏选中片段 (V)"),
                    enabled = hasSelection && !mainTrackLocked,
                    onClick = toggleDisableHandler,
                    active = hasSelection && selectedDisabled,
                )
            }
            Box(modifier = Modifier.padding(horizontal = 4.dp).width(1.dp).height(14.dp).background(EditorColors.Divider))

            if (onMarkIn != null) {
                TimelineToolChip(
                    label = tr("设入点"),
                    checked = markInMs != null,
                    onClick = onMarkIn,
                    action = true,
                    tooltip = markInMs?.let { tr("入点 {0} (I)", TimelineMetrics.formatRulerLabel(it)) } ?: tr("将播放头设为导出区间入点 (I)"),
                )
            }
            if (onMarkOut != null) {
                TimelineToolChip(
                    label = tr("设出点"),
                    checked = markOutMs != null,
                    onClick = onMarkOut,
                    action = true,
                    tooltip = markOutMs?.let { tr("出点 {0} (O)", TimelineMetrics.formatRulerLabel(it)) } ?: tr("将播放头设为导出区间出点 (O)"),
                )
            }
            val hasValidMarkedRange = markInMs != null && markOutMs != null && markOutMs > markInMs
            if (hasValidMarkedRange && onExtractRange != null) {
                TimelineToolChip(
                    label = tr("提取区间"),
                    checked = false,
                    onClick = onExtractRange,
                    action = true,
                    tooltip = tr("将标记区间提取成新的草稿时间线"),
                )
            }
            if ((markInMs != null || markOutMs != null) && onClearMarks != null) {
                TimelineToolChip(
                    label = tr("清区间"),
                    checked = false,
                    onClick = onClearMarks,
                    action = true,
                    tooltip = tr("清除入点与出点标记 (Alt+X)"),
                )
            }
            Box(modifier = Modifier.padding(horizontal = 4.dp).width(1.dp).height(14.dp).background(EditorColors.Divider))

            TimelineToolChip(
                label = tr("磁吸"),
                checked = magnetEnabled,
                onClick = onToggleMagnet,
                tooltip = tr("磁吸：拖动播放头、片段与裁剪边缘时对齐接缝（按住 Alt 拖动临时关闭，N 键切换）"),
            )
            TimelineToolChip(
                label = tr("适配"),
                checked = false,
                onClick = onFit,
                action = true,
                tooltip = tr("适配：在视口中显示完整剪辑时间线 (Ctrl+0)"),
            )
            if (onAddTextOverlay != null) {
                TimelineToolChip(
                    label = tr("加文字"),
                    checked = false,
                    onClick = onAddTextOverlay,
                    action = true,
                    tooltip = tr("在播放头添加自由文字 / 水印"),
                )
            }
            if (onAddMarker != null) {
                TimelineToolChip(
                    label = tr("标记"),
                    checked = false,
                    onClick = onAddMarker,
                    action = true,
                    tooltip = tr("在播放头添加时间线标记 (Shift+M)"),
                )
            }
            if (onToggleConnectedFollow != null) {
                TimelineToolChip(
                    label = tr("关联"),
                    checked = connectedClipsFollow,
                    onClick = onToggleConnectedFollow,
                    action = false,
                    tooltip = tr("FCP 关联跟随：主轨增删移拆裁时，音频/文字/画中画/标记同步跟随"),
                )
            }
            }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TimelineTimecodeBadge(readPlayheadMs = readPlayheadMs, totalMs = totalMs)
            Box(modifier = Modifier.padding(horizontal = 2.dp).width(1.dp).height(14.dp).background(EditorColors.Divider))
            if (onStepZoom != null) {
                ToolIcon(
                    icon = Icons.Default.Remove,
                    description = tr("缩小时间线 (Ctrl+-)"),
                    enabled = pxPerSecond > minPxPerSecond + 1e-4f,
                    onClick = { onStepZoom(1f / 1.25f) },
                )
            }
            TimelineZoomSlider(
                value = TimelineMetrics.zoomForPxPerSecond(pxPerSecond, minPxPerSecond),
                onValueChange = onZoomChange,
                modifier = Modifier.width(88.dp),
            )
            if (onStepZoom != null) {
                ToolIcon(
                    icon = Icons.Default.Add,
                    description = tr("放大时间线 (Ctrl++)"),
                    enabled = pxPerSecond < TimelineMetrics.MAX_PX_PER_SECOND - 0.1f,
                    onClick = { onStepZoom(1.25f) },
                )
            }
        }
    }
}

@Composable
private fun ToolIcon(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (active && enabled) EditorColors.AccentSoft else Color.Transparent,
        animationSpec = AppMotion.quickTween(),
        label = "timeline_tool_icon_bg",
    )
    val tint by animateColorAsState(
        targetValue = when {
            !enabled -> EditorColors.TextSecondary.copy(alpha = 0.42f)
            active -> EditorColors.Accent
            hovered -> EditorColors.TextPrimary
            else -> EditorColors.TextSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "timeline_tool_icon_tint",
    )
    AppTooltip(text = description) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = enabled,
                    hoverScale = 1.14f,
                    pressScale = 0.91f,
                    liftDp = 0.dp,
                    dockScaleCap = 1.16f,
                )
                .clip(EditorDimens.RadiusControl)
                .background(bg)
                .cursorRevealGlass(
                    shape = EditorDimens.RadiusControl,
                    enabled = enabled,
                    tintColor = if (active) EditorColors.Accent else null,
                    fillPeakAlpha = if (EditorColors.isDark) 0.14f else 0.08f,
                    borderPeakAlpha = if (EditorColors.isDark) 0.52f else 0.38f,
                    minRadiusDp = 26.dp,
                    maxRadiusDp = 36.dp,
                )
                .hoverable(interaction)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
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
                contentDescription = description,
                modifier = Modifier.size(15.dp),
                tint = tint,
            )
        }
    }
}

/**
 * 播放头处分割按钮（与剃刀剪刀工具视觉区分）：两侧片段方括号 + 中央垂直切线，对齐剪映分割语义。
 */
@Composable
private fun SplitAtPlayheadButton(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tint by animateColorAsState(
        targetValue = when {
            !enabled -> EditorColors.TextSecondary.copy(alpha = 0.42f)
            hovered -> EditorColors.TextPrimary
            else -> EditorColors.TextSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "timeline_split_tint",
    )
    AppTooltip(text = description) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = enabled,
                    hoverScale = 1.14f,
                    pressScale = 0.91f,
                    liftDp = 0.dp,
                    dockScaleCap = 1.16f,
                )
                .clip(EditorDimens.RadiusControl)
                .cursorRevealGlass(
                    shape = EditorDimens.RadiusControl,
                    enabled = enabled,
                    fillPeakAlpha = if (EditorColors.isDark) 0.14f else 0.08f,
                    borderPeakAlpha = if (EditorColors.isDark) 0.52f else 0.38f,
                    minRadiusDp = 26.dp,
                    maxRadiusDp = 36.dp,
                )
                .hoverable(interaction)
                .semantics { contentDescription = description }
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(14.dp)) {
                val stroke = 1.4.dp.toPx()
                val w = size.width
                val h = size.height
                val midX = w / 2f
                val gap = 2.dp.toPx()
                val top = 2.8.dp.toPx()
                val bot = h - 2.8.dp.toPx()
                val corner = 1.2.dp.toPx()
                val bracketPath = Path().apply {
                    moveTo(midX - gap, top)
                    lineTo(corner + stroke / 2f, top)
                    lineTo(stroke / 2f, top + corner)
                    lineTo(stroke / 2f, bot - corner)
                    lineTo(corner + stroke / 2f, bot)
                    lineTo(midX - gap, bot)

                    moveTo(midX + gap, top)
                    lineTo(w - corner - stroke / 2f, top)
                    lineTo(w - stroke / 2f, top + corner)
                    lineTo(w - stroke / 2f, bot - corner)
                    lineTo(w - corner - stroke / 2f, bot)
                    lineTo(midX + gap, bot)
                }
                drawPath(
                    path = bracketPath,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawLine(
                    color = tint,
                    start = Offset(midX, 0.8.dp.toPx()),
                    end = Offset(midX, h - 0.8.dp.toPx()),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/**
 * 极简细轨缩放滑块：2dp 低调轨道 + 9dp 小圆点滑块（悬停/拖拽放大至 11dp），支持点击定位、拖拽与无障碍调节。
 */
@Composable
private fun TimelineZoomSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clamped = value.coerceIn(0f, 1f)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val currentClamped by rememberUpdatedState(clamped)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val trackColor = EditorColors.Divider
    val activeTrackColor = EditorColors.Accent
    val thumbColor = if (dragging || focused) EditorColors.Accent else EditorColors.TextPrimary
    val haloColor = EditorColors.Accent.copy(alpha = if (dragging || focused) 0.28f else if (hovered) 0.16f else 0f)
    val density = LocalDensity.current
    val thumbPadPx = with(density) { 5.dp.toPx() }
    val zoomLabel = tr("时间线缩放")

    Box(
        modifier = modifier
            .height(24.dp)
            .hoverable(interaction)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.DirectionLeft, Key.DirectionDown -> {
                        currentOnValueChange((currentClamped - 0.05f).coerceIn(0f, 1f))
                        true
                    }
                    Key.DirectionRight, Key.DirectionUp -> {
                        currentOnValueChange((currentClamped + 0.05f).coerceIn(0f, 1f))
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics {
                contentDescription = zoomLabel
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
                setProgress { target ->
                    val next = target.coerceIn(0f, 1f)
                    currentOnValueChange(next)
                    true
                }
            }
            .pointerInput(Unit) {
                fun dispatch(localX: Float) {
                    val usable = (size.width - thumbPadPx * 2f).coerceAtLeast(1f)
                    val next = ((localX - thumbPadPx) / usable).coerceIn(0f, 1f)
                    currentOnValueChange(next)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    dragging = true
                    down.consume()
                    dispatch(down.position.x)
                    try {
                        horizontalDrag(down.id) { change ->
                            change.consume()
                            dispatch(change.position.x)
                        }
                    } finally {
                        dragging = false
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val midY = size.height / 2f
            val trackH = 2.dp.toPx()
            val startX = thumbPadPx
            val endX = (size.width - thumbPadPx).coerceAtLeast(startX)
            val usable = (endX - startX).coerceAtLeast(0f)
            val thumbX = startX + usable * clamped
            val r = CornerRadius(trackH / 2f, trackH / 2f)

            drawRoundRect(
                color = trackColor,
                topLeft = Offset(startX, midY - trackH / 2f),
                size = Size(usable, trackH),
                cornerRadius = r,
            )
            if (thumbX > startX) {
                drawRoundRect(
                    color = activeTrackColor,
                    topLeft = Offset(startX, midY - trackH / 2f),
                    size = Size(thumbX - startX, trackH),
                    cornerRadius = r,
                )
            }
            if (haloColor.alpha > 0f) {
                drawCircle(
                    color = haloColor,
                    radius = 8.dp.toPx(),
                    center = Offset(thumbX, midY),
                )
            }
            drawCircle(
                color = thumbColor,
                radius = if (dragging || hovered) 5.dp.toPx() else 4.dp.toPx(),
                center = Offset(thumbX, midY),
            )
        }
    }
}

/**
 * 扁平低调工具开关/按钮（对齐剪映 12.0）：
 * 静息态无边框透明，悬停态 `EditorColors.Hover`，激活态 `EditorColors.AccentSoft` + `EditorColors.Accent` 文案。
 */
@Composable
internal fun TimelineToolChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    /** 动作按钮（如「适配」）默认不亮起，仅在 [checked]=true 时显示激活态。 */
    action: Boolean = false,
    tooltip: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background by animateColorAsState(
        targetValue = when {
            checked && enabled -> EditorColors.AccentSoft
            checked -> EditorColors.AccentSoft.copy(alpha = 0.55f)
            else -> Color.Transparent
        },
        animationSpec = AppMotion.quickTween(),
        label = "timeline_chip_bg",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            checked -> EditorColors.Accent
            hovered && enabled -> EditorColors.TextPrimary
            else -> EditorColors.TextSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "timeline_chip_text",
    )
    var focused by remember { mutableStateOf(false) }
    val control = if (action) {
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier.toggleable(
            value = checked,
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = { onClick() },
        )
    }
    val chipContent: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .height(24.dp)
                .desktopFluidScale(
                    interaction,
                    enabled = enabled,
                    hoverScale = 1.06f,
                    pressScale = 0.94f,
                    liftDp = 0.dp,
                    dockScaleCap = 1.07f,
                )
                .clip(EditorDimens.RadiusControl)
                .background(background)
                .cursorRevealGlass(
                    shape = EditorDimens.RadiusControl,
                    enabled = enabled,
                    tintColor = if (checked) EditorColors.Accent else null,
                    fillPeakAlpha = if (EditorColors.isDark) 0.13f else 0.07f,
                    borderPeakAlpha = if (EditorColors.isDark) 0.50f else 0.36f,
                    minRadiusDp = 32.dp,
                    maxRadiusDp = 54.dp,
                )
                .hoverable(interaction)
                .border(
                    width = if (focused) 1.5.dp else 0.dp,
                    color = if (focused) EditorColors.Accent else Color.Transparent,
                    shape = EditorDimens.RadiusControl,
                )
                .onFocusChanged { focused = it.isFocused }
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .then(control)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (enabled) textColor else textColor.copy(alpha = 0.45f),
                fontSize = 11.5.sp,
                fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal,
                lineHeight = 16.sp,
                maxLines = 1,
            )
        }
    }
    if (tooltip != null) {
        AppTooltip(tooltip) { chipContent() }
    } else {
        chipContent()
    }
}

/** 入出点范围覆盖在视口坐标上，不创建整条时间线宽度的布局节点。 */
@Composable
private fun MarkRangeOverlay(
    markInMs: Long?,
    markOutMs: Long?,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    rulerHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val fill = EditorColors.Accent.copy(alpha = 0.14f)
    val edge = EditorColors.Accent.copy(alpha = 0.92f)
    Canvas(modifier = modifier.clipToBounds()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val scrollPx = scrollPxState.value
        val y = rulerHeight.toPx().coerceIn(0f, size.height)
        val startX = markInMs?.let { TimelineMetrics.xForTime(it.coerceAtLeast(0L), pxPerSecond) - scrollPx }
        val endX = markOutMs?.let { TimelineMetrics.xForTime(it.coerceAtLeast(0L), pxPerSecond) - scrollPx }
        if (startX != null && endX != null && endX > startX) {
            val left = startX.coerceIn(0f, size.width)
            val right = endX.coerceIn(0f, size.width)
            if (right > left) drawRect(fill, Offset(left, y), Size(right - left, size.height - y))
        }
        val lineWidth = 1.5.dp.toPx()
        startX?.takeIf { it in -lineWidth..(size.width + lineWidth) }?.let { x ->
            drawLine(edge, Offset(x, y), Offset(x, size.height), lineWidth)
        }
        endX?.takeIf { it in -lineWidth..(size.width + lineWidth) }?.let { x ->
            drawLine(edge, Offset(x, y), Offset(x, size.height), lineWidth)
        }
    }
}

/** 低饱和度时间线弹幕密度条（纯 EditorColors 语义色，复用视口高精分桶与礼物高光交互）。 */
@Composable
private fun CalmTimelineDensityStrip(
    timestamps: List<Long>,
    totalMillis: Long,
    height: Dp,
    onSeek: ((Long) -> Unit)?,
    viewportStartFraction: Float,
    viewportEndFraction: Float,
    giftMarkers: List<GiftHighlightMarker>,
    onGiftMarkerClick: ((GiftHighlightMarker) -> Unit)?,
    onGiftMarkerClip: ((GiftHighlightMarker) -> Unit)?,
    visibleWidthPx: Int?,
    visibleLeftInStripProvider: (() -> Float)?,
    modifier: Modifier = Modifier,
) {
    if ((timestamps.isEmpty() && giftMarkers.isEmpty()) || totalMillis <= 0L) return

    val startFrac = viewportStartFraction.coerceIn(0f, 1f)
    val endFrac = viewportEndFraction.coerceIn(startFrac, 1f)
    val isWindowed = startFrac > 0.0001f || endFrac < 0.9999f

    val sortedTimestamps = remember(timestamps, isWindowed) {
        if (!isWindowed) {
            timestamps
        } else {
            var sorted = true
            for (i in 1 until timestamps.size) {
                if (timestamps[i] < timestamps[i - 1]) {
                    sorted = false
                    break
                }
            }
            if (sorted) timestamps else timestamps.sorted()
        }
    }
    val windowStartMs = if (isWindowed) (startFrac.toDouble() * totalMillis.toDouble()).toLong().coerceIn(0L, totalMillis) else 0L
    val windowEndMs = if (isWindowed) (endFrac.toDouble() * totalMillis.toDouble()).toLong().coerceIn(windowStartMs, totalMillis) else totalMillis
    val windowDurationMs = (windowEndMs - windowStartMs).coerceAtLeast(1L)

    val normalBarColor = EditorColors.TextTertiary
    val peakBarColor = EditorColors.Accent
    val burstBarColor = EditorColors.Warning
    val markerColor = EditorColors.Warning.copy(alpha = 0.85f)
    val markerLineColor = EditorColors.Warning.copy(alpha = 0.45f)
    val tooltipBg = EditorColors.OverlaySurface
    val tooltipBorder = EditorColors.Divider
    val tooltipTextColor = EditorColors.TextPrimary

    val measurer = rememberTextMeasurer()
    val language = LocalAppLanguage.current
    val currentLanguage by rememberUpdatedState(language)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnGiftMarkerClick by rememberUpdatedState(onGiftMarkerClick)
    val currentOnGiftMarkerClip by rememberUpdatedState(onGiftMarkerClip)
    val currentVisibleWidthPx by rememberUpdatedState(visibleWidthPx)
    val currentVisibleLeftProvider by rememberUpdatedState(visibleLeftInStripProvider)
    val hoverXState = remember { mutableStateOf<Float?>(null) }

    val tooltipStyle = remember(tooltipTextColor) {
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 10.sp,
            color = tooltipTextColor,
            fontFeatureSettings = "tnum",
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(height)) {
        val widthPx = constraints.maxWidth
        val buckets = remember(sortedTimestamps, totalMillis, widthPx, isWindowed, windowStartMs, windowEndMs) {
            if (!isWindowed) {
                densityBucketsFor(sortedTimestamps, totalMillis, widthPx)
            } else {
                windowedDensityBuckets(
                    sortedTimestamps = sortedTimestamps,
                    totalMillis = totalMillis,
                    windowStartMs = windowStartMs,
                    windowEndMs = windowEndMs,
                    viewportPx = widthPx,
                )
            }
        }
        val visibleMarkers = remember(giftMarkers, windowStartMs, windowEndMs) {
            giftMarkers.filter { it.atMillis in windowStartMs..windowEndMs }
        }
        if (buckets.isEmpty() && visibleMarkers.isEmpty() && !isWindowed) return@BoxWithConstraints

        val density = LocalDensity.current
        val markerTolerancePx = with(density) { 10.dp.toPx() }
        val markerRadiusPx = with(density) { 2.8.dp.toPx() }
        val currentBuckets by rememberUpdatedState(buckets)
        val currentMarkers by rememberUpdatedState(visibleMarkers)
        val currentWidthPx by rememberUpdatedState(widthPx)
        val currentWindowStartMs by rememberUpdatedState(windowStartMs)
        val currentWindowEndMs by rememberUpdatedState(windowEndMs)
        val currentWindowDurationMs by rememberUpdatedState(windowDurationMs)
        val currentMarkerTolerancePx by rememberUpdatedState(markerTolerancePx)

        fun timeToX(ms: Long, w: Float): Float {
            if (w <= 0f) return 0f
            return (((ms - currentWindowStartMs).toDouble() / currentWindowDurationMs.toDouble()) * w)
                .toFloat()
                .coerceIn(0f, w)
        }

        fun xToTime(x: Float, w: Float): Long {
            if (w <= 0f) return currentWindowStartMs
            val frac = (x / w).coerceIn(0f, 1f).toDouble()
            return (currentWindowStartMs + (currentWindowDurationMs.toDouble() * frac).roundToLong())
                .coerceIn(currentWindowStartMs, currentWindowEndMs)
        }

        fun markerAt(x: Float, w: Float): GiftHighlightMarker? {
            if (currentMarkers.isEmpty() || w <= 0f) return null
            return currentMarkers
                .map { it to abs(timeToX(it.atMillis, w) - x) }
                .filter { it.second <= currentMarkerTolerancePx }
                .minByOrNull { it.second }
                ?.first
        }

        fun bucketAt(ms: Long): DensityBucket? {
            if (currentBuckets.isEmpty()) return null
            var lo = 0
            var hi = currentBuckets.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val b = currentBuckets[mid]
                when {
                    ms < b.startMillis -> hi = mid - 1
                    ms >= b.endMillis -> lo = mid + 1
                    else -> return b
                }
            }
            return currentBuckets.lastOrNull { it.endMillis == ms }
        }

        val tooltipCache = remember(widthPx, tooltipStyle, measurer) {
            object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                    size > 64
            }
        }

        val contextMenuItems = remember(hoverXState) {
            {
                val hx = hoverXState.value
                val clip = currentOnGiftMarkerClip
                val w = currentWidthPx
                if (hx != null && clip != null && w > 0) {
                    val m = markerAt(hx, w.toFloat())
                    if (m != null) listOf(ContextMenuItem(I18nCatalog.tr(currentLanguage, "按此切高光")) { clip(m) })
                    else emptyList()
                } else {
                    emptyList()
                }
            }
        }

        ContextMenuArea(items = contextMenuItems) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerHoverIcon(
                        if (onSeek != null || onGiftMarkerClick != null || onGiftMarkerClip != null) PointerIcon.Hand
                        else PointerIcon.Default,
                    )
                    .pointerInput(totalMillis, markerTolerancePx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                            if (size.width <= 0) return@awaitEachGesture
                            val marker = markerAt(up.position.x, size.width.toFloat())
                            val onMarker = currentOnGiftMarkerClick
                            if (marker != null && onMarker != null) {
                                onMarker(marker)
                            } else {
                                currentOnSeek?.invoke(xToTime(up.position.x, size.width.toFloat()))
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                when (event.type) {
                                    PointerEventType.Exit, PointerEventType.Scroll -> {
                                        if (hoverXState.value != null) hoverXState.value = null
                                    }
                                    PointerEventType.Enter, PointerEventType.Move, PointerEventType.Press, PointerEventType.Release -> {
                                        val pos = event.changes.firstOrNull()?.position
                                        val nextX = if (pos == null || size.width <= 0 ||
                                            pos.x < 0f || pos.x > size.width.toFloat() ||
                                            pos.y < 0f || pos.y > size.height.toFloat()
                                        ) null else pos.x
                                        if (hoverXState.value != nextX) hoverXState.value = nextX
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    },
            ) {
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                val usableHeight = (size.height - 10.dp.toPx()).coerceAtLeast(4f)
                val gap = 1.dp.toPx()
                val bottomPad = 1.dp.toPx()
                val baseLineY = size.height - bottomPad

                for (bucket in currentBuckets) {
                    if (bucket.count == 0) continue
                    val (x0, x1) = bucketPixelRange(bucket, currentWindowStartMs, currentWindowDurationMs, size.width)
                    val drawW = (x1 - x0 - gap).coerceAtLeast(1f)
                    val h = (bucket.ratio * usableHeight).coerceAtLeast(2f)
                    val barColor = when {
                        bucket.ratio >= 0.92f -> burstBarColor.copy(alpha = 0.72f)
                        bucket.ratio >= 0.72f -> peakBarColor.copy(alpha = 0.55f + (bucket.ratio - 0.72f) * 0.85f)
                        else -> normalBarColor.copy(alpha = 0.22f + bucket.ratio * 0.30f)
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x0, baseLineY - h),
                        size = Size(drawW, h),
                        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                    )
                }

                val r = markerRadiusPx.coerceAtMost(size.height / 2f)
                val strokeW = 1.dp.toPx()
                for (marker in currentMarkers) {
                    val x = timeToX(marker.atMillis, size.width)
                    drawLine(
                        color = markerLineColor,
                        start = Offset(x, r * 2f + 1.dp.toPx()),
                        end = Offset(x, baseLineY),
                        strokeWidth = strokeW,
                    )
                    val diamond = Path().apply {
                        moveTo(x, 1.dp.toPx())
                        lineTo(x + r, 1.dp.toPx() + r)
                        lineTo(x, 1.dp.toPx() + r * 2f)
                        lineTo(x - r, 1.dp.toPx() + r)
                        close()
                    }
                    drawPath(path = diamond, color = markerColor)
                }

                val hx = hoverXState.value ?: return@Canvas
                val hoverMs = xToTime(hx, size.width)
                val hoverBucket = bucketAt(hoverMs)
                val hoverMarker = markerAt(hx, size.width)
                val lang = currentLanguage
                val label = if (hoverMarker != null) {
                    val base = "${formatClock(hoverMarker.atMillis)} · ${hoverMarker.title}"
                    if (currentOnGiftMarkerClip != null) I18nCatalog.format(lang, "{0} · 右键切高光", base) else base
                } else {
                    hoverBucket?.let { I18nCatalog.format(lang, "{0} · {1} 条", formatClock(it.startMillis), it.count) }
                } ?: return@Canvas

                val boundsW = if (currentVisibleWidthPx != null) minOf(currentVisibleWidthPx!!, size.width.toInt()) else size.width.toInt()
                if (boundsW <= 12) return@Canvas
                val padX = 5.dp.toPx()
                val padY = 2.dp.toPx()
                val cacheKey = "$boundsW|$label"
                val layout = tooltipCache[cacheKey] ?: measurer.measure(
                    label,
                    tooltipStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = (boundsW - padX * 2f).toInt().coerceAtLeast(1)),
                ).also { tooltipCache[cacheKey] = it }
                val boxW = layout.size.width + padX * 2f
                val boxH = (layout.size.height + padY * 2f).coerceAtMost(size.height - 2.dp.toPx())
                val visLeft = currentVisibleLeftProvider?.invoke()?.coerceIn(0f, size.width) ?: 0f
                val visWidth = currentVisibleWidthPx?.toFloat() ?: size.width
                val visRight = (visLeft + visWidth).coerceIn(visLeft, size.width)
                val left = (hx - boxW / 2f).coerceIn(visLeft, (visRight - boxW).coerceAtLeast(visLeft))
                val top = 1.dp.toPx()
                val cr = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                drawRoundRect(color = tooltipBg, topLeft = Offset(left, top), size = Size(boxW, boxH), cornerRadius = cr)
                drawRoundRect(color = tooltipBorder, topLeft = Offset(left, top), size = Size(boxW, boxH), cornerRadius = cr, style = Stroke(width = 0.8.dp.toPx()))
                drawText(layout, topLeft = Offset(left + padX, top + (boxH - layout.size.height) / 2f))
            }
        }
    }
}

/** 礼物打点与主轨共用视口坐标，绝不创建整场录播宽度的布局节点。 */
@Composable
private fun GiftMarkerStrip(
    markers: List<GiftHighlightMarker>,
    totalMillis: Long,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPxState: State<Float>,
    onMarkerClick: ((GiftHighlightMarker) -> Unit)?,
    onApplyRange: ((GiftHighlightMarker) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (totalMillis <= 0L || markers.isEmpty()) return
    val language = LocalAppLanguage.current
    val density = LocalDensity.current
    val markerColor = EditorColors.Warning
    val dividerColor = EditorColors.Divider
    val maxChipWidth = 112.dp
    val maxChipWidthPx = with(density) { maxChipWidth.toPx() }
    val topOffsetPx = with(density) { 1.dp.roundToPx() }
    Box(
        modifier = modifier
            .height(24.dp)
            .clipToBounds()
            .background(EditorColors.Track)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRect(
                    color = dividerColor,
                    topLeft = Offset(0f, size.height - stroke),
                    size = Size(size.width, stroke),
                )
            },
    ) {
        markers.forEach { marker ->
            key(marker.id) {
                val amount = GiftBannerLogic.formatYuan(marker.totalYuan).removePrefix("¥")
                val rangeText = "${TimelineMetrics.formatRulerLabel(marker.clipStartMs)} – ${TimelineMetrics.formatRulerLabel(marker.clipEndMs)}"
                val tooltip = buildString {
                    append(marker.title)
                    if (marker.subtitle.isNotBlank()) append("\n").append(marker.subtitle)
                    append("\n").append(I18nCatalog.format(language, "推荐区间：{0}", rangeText))
                }
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val xPx = TimelineMetrics.xForTime(marker.atMillis.coerceIn(0L, totalMillis), pxPerSecond) -
                                scrollPxState.value
                            val vp = viewportWidthPxState.value
                            layout(placeable.width, placeable.height) {
                                if (xPx >= -maxChipWidthPx && xPx <= vp) {
                                    placeable.placeRelative(xPx.roundToInt(), topOffsetPx)
                                } else {
                                    placeable.placeRelative(-100_000, -100_000)
                                }
                            }
                        }
                        .widthIn(max = maxChipWidth),
                ) {
                    AppTooltip(text = tooltip) {
                        ContextMenuArea(
                            items = {
                                buildList {
                                    if (onMarkerClick != null) {
                                        add(ContextMenuItem(I18nCatalog.tr(language, "定位到此处")) { onMarkerClick(marker) })
                                    }
                                    if (onApplyRange != null) {
                                        add(ContextMenuItem(I18nCatalog.tr(language, "套用高光区间到导出（不改草稿）")) { onApplyRange(marker) })
                                    }
                                }
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .height(21.dp)
                                    .clip(EditorDimens.RadiusControl)
                                    .background(if (hovered) EditorColors.Hover else Color.Transparent)
                                    .hoverable(interaction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                        enabled = onMarkerClick != null,
                                        role = Role.Button,
                                    ) { onMarkerClick?.invoke(marker) }
                                    .padding(horizontal = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .graphicsLayer { rotationZ = 45f }
                                        .background(markerColor.copy(alpha = if (hovered) 1f else 0.78f)),
                                )
                                Text(
                                    text = amount.ifBlank { marker.title.take(6) },
                                    color = if (hovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TabularNumberStyle,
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
private fun TrackHead(
    segmentCount: Int,
    showDensityRow: Boolean,
    showGiftMarkerTrack: Boolean,
    verticalScrollState: androidx.compose.foundation.ScrollState,
    showSubtitleTrack: Boolean = false,
    subtitleCount: Int = 0,
    subtitleLaneCount: Int = 1,
    subtitleHidden: Boolean = false,
    subtitleLocked: Boolean = false,
    mainLocked: Boolean = false,
    mainMuted: Boolean = false,
    onToggleSubtitleHidden: (() -> Unit)? = null,
    onToggleSubtitleLocked: (() -> Unit)? = null,
    onAddSubtitle: (() -> Unit)? = null,
    onToggleMainLocked: (() -> Unit)? = null,
    onToggleMainMuted: (() -> Unit)? = null,
    onToggleDanmakuCollapse: (() -> Unit)? = null,
    audioSegmentCount: Int = 0,
    audioLaneCount: Int = 1,
    textOverlayCount: Int = 0,
    pipOverlayCount: Int = 0,
) {
    val giftColor = EditorColors.Warning
    val dividerColor = EditorColors.Divider
    val hasInteractiveTrackControls = showSubtitleTrack ||
        onToggleSubtitleHidden != null ||
        onToggleSubtitleLocked != null ||
        onAddSubtitle != null ||
        onToggleMainLocked != null ||
        onToggleMainMuted != null ||
        onToggleDanmakuCollapse != null
    // 无交互控件时保持 90.dp（等于旧 80.dp 轨头 + 10.dp 左边距），确保视口自动适配宽度的像素契约一致
    val headWidth = if (hasInteractiveTrackControls) 120.dp else 90.dp
    Column(
        modifier = Modifier
            .width(headWidth)
            .fillMaxHeight()
            .background(EditorColors.Panel)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRect(
                    color = dividerColor,
                    topLeft = Offset(size.width - stroke, 0f),
                    size = Size(stroke, size.height),
                )
            },
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(verticalScrollState),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .drawBehind {
                        val stroke = 1.dp.toPx()
                        drawRect(
                            color = dividerColor,
                            topLeft = Offset(0f, size.height - stroke),
                            size = Size(size.width, stroke),
                        )
                    }
                    .padding(start = 10.dp, end = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = tr("时间刻度"),
                    color = EditorColors.TextSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showDensityRow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .drawBehind {
                            val stroke = 1.dp.toPx()
                            drawRect(
                                color = dividerColor,
                                topLeft = Offset(0f, size.height - stroke),
                                size = Size(size.width, stroke),
                            )
                        }
                        .padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = tr("弹幕高能"),
                        color = EditorColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (onToggleDanmakuCollapse != null) {
                        TrackHeadMiniIcon(
                            icon = Icons.Default.ExpandLess,
                            tooltip = tr("收起弹幕密度条"),
                            active = false,
                            onClick = onToggleDanmakuCollapse,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
            if (showGiftMarkerTrack) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .drawBehind {
                            val stroke = 1.dp.toPx()
                            drawRect(
                                color = dividerColor,
                                topLeft = Offset(0f, size.height - stroke),
                                size = Size(size.width, stroke),
                            )
                        }
                        .padding(start = 10.dp, end = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = tr("礼物打点"),
                        color = giftColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
            if (textOverlayCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(OVERLAY_TRACK_HEIGHT_DP)
                        .drawBehind {
                            val stroke = 1.dp.toPx()
                            drawRect(dividerColor, Offset(0f, size.height - stroke), Size(size.width, stroke))
                        }
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(tr("文字"), color = EditorColors.Warning, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    Text("$textOverlayCount", color = EditorColors.TextTertiary, fontSize = 9.5.sp, style = TabularNumberStyle)
                }
            }
            if (pipOverlayCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(OVERLAY_TRACK_HEIGHT_DP)
                        .drawBehind {
                            val stroke = 1.dp.toPx()
                            drawRect(dividerColor, Offset(0f, size.height - stroke), Size(size.width, stroke))
                        }
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(tr("画中画"), color = EditorColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    Text("$pipOverlayCount", color = EditorColors.TextTertiary, fontSize = 9.5.sp, style = TabularNumberStyle)
                }
            }
            if (showSubtitleTrack) {
                val subHeight = subtitleTrackHeightDp(subtitleLaneCount)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(subHeight)
                        .drawBehind {
                            val stroke = 1.dp.toPx()
                            drawRect(
                                color = dividerColor,
                                topLeft = Offset(0f, size.height - stroke),
                                size = Size(size.width, stroke),
                            )
                        }
                        .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Subtitles,
                                contentDescription = null,
                                tint = EditorColors.SubtitleClipStroke,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = tr("字幕"),
                                color = EditorColors.TextPrimary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                            if (onAddSubtitle != null) {
                                TrackHeadMiniIcon(
                                    icon = Icons.Default.Add,
                                    tooltip = tr("在播放头新建字幕"),
                                    active = false,
                                    onClick = onAddSubtitle,
                                )
                            }
                            if (onToggleSubtitleHidden != null) {
                                TrackHeadMiniIcon(
                                    icon = if (subtitleHidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    tooltip = if (subtitleHidden) tr("显示字幕轨预览") else tr("隐藏字幕轨预览"),
                                    active = subtitleHidden,
                                    onClick = onToggleSubtitleHidden,
                                )
                            }
                            if (onToggleSubtitleLocked != null) {
                                TrackHeadMiniIcon(
                                    icon = if (subtitleLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                    tooltip = if (subtitleLocked) tr("解锁字幕轨") else tr("锁定字幕轨（防误拖）"),
                                    active = subtitleLocked,
                                    onClick = onToggleSubtitleLocked,
                                )
                            }
                        }
                    }
                    if (subHeight >= 46.dp) {
                        Text(
                            text = tr("{0} 条", subtitleCount),
                            color = EditorColors.TextSecondary,
                            fontSize = 10.sp,
                            style = TabularNumberStyle,
                            modifier = Modifier.padding(top = 2.dp, start = 1.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .drawBehind {
                        val stroke = 1.dp.toPx()
                        drawRect(
                            color = dividerColor,
                            topLeft = Offset(0f, size.height - stroke),
                            size = Size(size.width, stroke),
                        )
                    }
                    .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (showGiftMarkerTrack) tr("主轨 · 高能") else tr("主轨"),
                        color = if (showGiftMarkerTrack) giftColor else EditorColors.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "$segmentCount",
                        color = EditorColors.TextSecondary,
                        fontSize = 10.5.sp,
                        style = TabularNumberStyle,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onToggleMainMuted != null) {
                        TrackHeadMiniIcon(
                            icon = if (mainMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            tooltip = if (mainMuted) tr("取消主轨静音") else tr("主轨一键静音"),
                            active = mainMuted,
                            onClick = onToggleMainMuted,
                        )
                    }
                    if (onToggleMainLocked != null) {
                        TrackHeadMiniIcon(
                            icon = if (mainLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            tooltip = if (mainLocked) tr("解锁主轨") else tr("锁定主轨（防误拖误切）"),
                            active = mainLocked,
                            onClick = onToggleMainLocked,
                        )
                    }
                }
            }
            if (audioSegmentCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(audioTrackHeightDp(audioLaneCount.coerceAtLeast(1)).dp)
                        .drawBehind {
                            val stroke = 1.dp.toPx()
                            drawRect(
                                color = dividerColor,
                                topLeft = Offset(0f, size.height - stroke),
                                size = Size(size.width, stroke),
                            )
                        }
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = EditorColors.Accent,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = tr("音频"),
                        color = EditorColors.TextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "$audioSegmentCount",
                        color = EditorColors.TextSecondary,
                        fontSize = 10.sp,
                        style = TabularNumberStyle,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
}

private const val AUDIO_LANE_HEIGHT_DP = 28
private const val AUDIO_LANE_GAP_DP = 2
private const val AUDIO_TRACK_PAD_V_DP = 2
private const val MAX_AUDIO_LANES = 4

internal data class AudioLaneAssignment(
    val segment: ClipAudioSegment,
    val lane: Int,
)

/** 贪心多泳道排布：重叠的独立音频片段自动错层排列，避免互相遮挡。 */
internal fun assignAudioLanes(segments: List<ClipAudioSegment>): Pair<List<AudioLaneAssignment>, Int> {
    if (segments.isEmpty()) return emptyList<AudioLaneAssignment>() to 0
    val sorted = segments.sortedWith(compareBy<ClipAudioSegment> { it.startAtMillis }.thenBy { it.id })
    val laneEndMs = LongArray(MAX_AUDIO_LANES) { Long.MIN_VALUE }
    val out = ArrayList<AudioLaneAssignment>(sorted.size)
    var maxLane = 0
    for (seg in sorted) {
        val start = seg.startAtMillis.coerceAtLeast(0L)
        val end = start + seg.durationMillis.coerceAtLeast(1L)
        var picked = -1
        for (l in 0 until MAX_AUDIO_LANES) {
            if (laneEndMs[l] <= start) {
                picked = l
                break
            }
        }
        val lane = if (picked >= 0) picked else (laneEndMs.indices.minByOrNull { laneEndMs[it] } ?: 0)
        laneEndMs[lane] = maxOf(laneEndMs[lane], end)
        if (lane > maxLane) maxLane = lane
        out += AudioLaneAssignment(seg, lane)
    }
    return out to (maxLane + 1)
}

internal fun audioTrackHeightDp(laneCount: Int): Int {
    if (laneCount <= 0) return 0
    return AUDIO_TRACK_PAD_V_DP * 2 + laneCount * AUDIO_LANE_HEIGHT_DP + (laneCount - 1) * AUDIO_LANE_GAP_DP
}

@Composable
private fun AudioTrackContent(
    audioSegments: List<ClipAudioSegment>,
    selectedAudioId: String?,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    audioLabelOf: ((ClipAudioSegment) -> String)?,
    onSelectAudio: ((String?) -> Unit)?,
    onMoveAudio: ((audioId: String, newStartAtMillis: Long) -> Unit)?,
    onDeleteAudio: ((audioId: String) -> Unit)?,
    onToggleAudioMute: ((audioId: String) -> Unit)?,
    onToggleAudioDisabled: ((audioId: String) -> Unit)?,
    toolMode: EditorToolMode = EditorToolMode.SELECT,
    isMagnetActive: () -> Boolean = { false },
    snapTargetsProvider: ((excludeAudioId: String) -> List<MagnetTarget>)? = null,
    snapThresholdPx: Float = 10f,
    onSnapGuide: ((Long?, SnapTargetKind?) -> Unit)? = null,
    onSplitAudioAtMillis: ((audioId: String, timelineMillis: Long) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val language = LocalAppLanguage.current
    val laneLayout = remember(audioSegments) { assignAudioLanes(audioSegments) }
    val assignments = laneLayout.first
    val laneCount = laneLayout.second.coerceAtLeast(1)
    val trackHeightDp = audioTrackHeightDp(laneCount).dp
    val effectiveViewport = if (viewportWidthPx > 0f) viewportWidthPx else 1280f
    val scrollPx = scrollPxState.value
    val minBarWidthPx = with(density) { 8.dp.toPx() }
    val basePadTopPx = with(density) { (AUDIO_TRACK_PAD_V_DP + 2).dp.roundToPx() }
    val laneStepPx = with(density) { (AUDIO_LANE_HEIGHT_DP + AUDIO_LANE_GAP_DP).dp.roundToPx() }
    val minLabelWidthPx = with(density) { 26.dp.toPx() }
    val minVolumeWidthPx = with(density) { 64.dp.toPx() }
    val dividerColor = EditorColors.Divider
    val accentColor = EditorColors.Accent
    val accentSoft = EditorColors.AccentSoft
    val warningColor = EditorColors.Warning

    var draggingAudioId by remember { mutableStateOf<String?>(null) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }

    val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
    val currentOnSelectAudio by rememberUpdatedState(onSelectAudio)
    val currentOnMoveAudio by rememberUpdatedState(onMoveAudio)
    val currentOnDeleteAudio by rememberUpdatedState(onDeleteAudio)
    val currentOnToggleAudioMute by rememberUpdatedState(onToggleAudioMute)
    val currentOnToggleAudioDisabled by rememberUpdatedState(onToggleAudioDisabled)
    val currentToolMode by rememberUpdatedState(toolMode)
    val currentIsMagnetActive by rememberUpdatedState(isMagnetActive)
    val currentSnapTargetsProvider by rememberUpdatedState(snapTargetsProvider)
    val currentSnapThresholdPx by rememberUpdatedState(snapThresholdPx)
    val currentOnSnapGuide by rememberUpdatedState(onSnapGuide)
    val currentOnSplitAudio by rememberUpdatedState(onSplitAudioAtMillis)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(trackHeightDp)
            .background(EditorColors.Track)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRect(
                    color = dividerColor,
                    topLeft = Offset(0f, size.height - stroke),
                    size = Size(size.width, stroke),
                )
            }
            .clipToBounds()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    if (!up.isConsumed) {
                        currentOnSelectAudio?.invoke(null)
                    }
                }
            },
    ) {
        assignments.forEach { assignment ->
            val seg = assignment.segment
            val topOffsetPx = basePadTopPx + assignment.lane * laneStepPx
            val isDraggingThisPre = seg.id == draggingAudioId
            val rawLeftPre = TimelineMetrics.xForTime(seg.startAtMillis.coerceAtLeast(0L), pxPerSecond)
            val rawWidthPre = TimelineMetrics.xForTime(seg.durationMillis.coerceAtLeast(0L), pxPerSecond)
                .coerceAtLeast(minBarWidthPx)
            val contentLeftPre = if (isDraggingThisPre) (rawLeftPre + dragOffsetPx).coerceAtLeast(0f) else rawLeftPre
            val slicePre = TimelineMetrics.viewportSlice(contentLeftPre, rawWidthPre, scrollPx, effectiveViewport)
            if (slicePre.widthPx <= 0f && !isDraggingThisPre) return@forEach
            key(seg.id) {
                val isSelected = seg.id == selectedAudioId
                val isDraggingThis = isDraggingThisPre
                val rawWidthPx = rawWidthPre
                val contentLeftPx = contentLeftPre
                val slice = slicePre

                val localLeft = contentLeftPx - scrollPx
                val showsLeftEdge = localLeft >= -0.5f
                val showsRightEdge = localLeft + rawWidthPx <= effectiveViewport + 0.5f
                val barShape = RoundedCornerShape(
                    topStart = if (showsLeftEdge) 4.dp else 0.dp,
                    bottomStart = if (showsLeftEdge) 4.dp else 0.dp,
                    topEnd = if (showsRightEdge) 4.dp else 0.dp,
                    bottomEnd = if (showsRightEdge) 4.dp else 0.dp,
                )
                val borderColor = if (isSelected) accentColor else accentColor.copy(alpha = 0.55f)
                val borderWidth = if (isSelected) 1.5.dp else 1.dp
                val label = audioLabelOf?.invoke(seg) ?: seg.source.ref.substringAfterLast('/')
                val currentStartAtMs by rememberUpdatedState(seg.startAtMillis)
                val nonDefaultVolume = !seg.muted && abs(seg.volume - 1f) > 0.01f
                val volumeText = if (nonDefaultVolume) "${(seg.volume * 100f).roundToInt()}%" else null
                val fadeInRatio = if (seg.durationMillis > 0L) (seg.fadeInMillis.toFloat() / seg.durationMillis.toFloat()).coerceIn(0f, 1f) else 0f
                val fadeOutRatio = if (seg.durationMillis > 0L) (seg.fadeOutMillis.toFloat() / seg.durationMillis.toFloat()).coerceIn(0f, 1f) else 0f
                val barCoords = remember(seg.id) { CoordsHolder() }

                ContextMenuArea(
                    items = {
                        buildList {
                            if (currentOnToggleAudioMute != null) {
                                add(
                                    ContextMenuItem(I18nCatalog.tr(language, if (seg.muted) "取消静音" else "静音")) {
                                        currentOnToggleAudioMute?.invoke(seg.id)
                                    },
                                )
                            }
                            if (currentOnToggleAudioDisabled != null) {
                                add(
                                    ContextMenuItem(I18nCatalog.tr(language, if (seg.disabled) "启用" else "禁用")) {
                                        currentOnToggleAudioDisabled?.invoke(seg.id)
                                    },
                                )
                            }
                            if (currentOnDeleteAudio != null) {
                                add(
                                    ContextMenuItem(I18nCatalog.tr(language, "删除")) {
                                        currentOnDeleteAudio?.invoke(seg.id)
                                    },
                                )
                            }
                        }
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(slice.leftPx.roundToInt(), topOffsetPx) }
                            .width(with(density) { slice.widthPx.toDp() }.coerceAtLeast(1.dp))
                            .height(24.dp)
                            .onGloballyPositioned { barCoords.coords = it }
                            .zIndex(if (isDraggingThis) 10f else if (isSelected) 2f else 1f)
                            .graphicsLayer { alpha = if (seg.muted || seg.disabled) 0.45f else 1f }
                            .clip(barShape)
                            .background(accentSoft)
                            .drawBehind {
                                val fadeTint = accentColor.copy(alpha = 0.22f)
                                if (fadeInRatio > 0f && showsLeftEdge) {
                                    val w = (rawWidthPx * fadeInRatio).coerceAtMost(size.width)
                                    val p = Path().apply {
                                        moveTo(0f, 0f)
                                        lineTo(w, 0f)
                                        lineTo(0f, size.height)
                                        close()
                                    }
                                    drawPath(p, color = fadeTint)
                                }
                                if (fadeOutRatio > 0f && showsRightEdge) {
                                    val w = (rawWidthPx * fadeOutRatio).coerceAtMost(size.width)
                                    val p = Path().apply {
                                        moveTo(size.width, 0f)
                                        lineTo(size.width - w, 0f)
                                        lineTo(size.width, size.height)
                                        close()
                                    }
                                    drawPath(p, color = fadeTint)
                                }
                                val volKfs = seg.keyframes.points(KeyframeProperty.VOLUME)
                                if (volKfs.isNotEmpty() && seg.durationMillis > 0L) {
                                    val sliceStartOffset = (slice.leftPx - localLeft).coerceAtLeast(0f)
                                    fun xForLocalMs(ms: Long): Float =
                                        TimelineMetrics.xForTime(ms, pxPerSecond) - sliceStartOffset
                                    fun yForVol(v: Float): Float =
                                        size.height * (1f - (v / 2f).coerceIn(0.05f, 0.95f))
                                    val linePath = Path()
                                    volKfs.forEachIndexed { idx, pt ->
                                        val px = xForLocalMs(pt.timeMillis)
                                        val py = yForVol(pt.value)
                                        if (idx == 0) linePath.moveTo(px, py) else linePath.lineTo(px, py)
                                    }
                                    if (volKfs.size >= 2) {
                                        drawPath(linePath, color = warningColor.copy(alpha = 0.85f), style = Stroke(width = 1.2.dp.toPx()))
                                    }
                                    val dr = 2.4.dp.toPx()
                                    for (pt in volKfs) {
                                        val cx = xForLocalMs(pt.timeMillis)
                                        if (cx in -dr..(size.width + dr)) {
                                            val cy = yForVol(pt.value)
                                            val dPath = Path().apply {
                                                moveTo(cx, cy - dr); lineTo(cx + dr, cy); lineTo(cx, cy + dr); lineTo(cx - dr, cy); close()
                                            }
                                            drawPath(dPath, color = warningColor)
                                        }
                                    }
                                }
                            }
                            .border(borderWidth, borderColor, barShape)
                            .pointerHoverIcon(
                                when {
                                    toolMode == EditorToolMode.RAZOR -> PointerIcon(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR))
                                    onMoveAudio != null -> PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR))
                                    else -> PointerIcon.Hand
                                },
                            )
                            .semantics {
                                role = Role.Button
                                contentDescription = label
                            }
                            .pointerInput(seg.id) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                                    val downCoords = barCoords.coords
                                    val downRootX = if (downCoords != null && downCoords.isAttached) {
                                        downCoords.localToRoot(down.position).x
                                    } else {
                                        Float.NaN
                                    }
                                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                        if (currentToolMode == EditorToolMode.SELECT) change.consume()
                                    }
                                    if (drag == null) {
                                        val upChange = currentEvent.changes.firstOrNull { it.id == down.id && !it.pressed }
                                        if (upChange != null) {
                                            upChange.consume()
                                            if (currentToolMode == EditorToolMode.RAZOR && currentOnSplitAudio != null) {
                                                val safePx = currentPxPerSecond.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND)
                                                val tapContentX = (slice.leftPx + scrollPxState.value + upChange.position.x).coerceAtLeast(0f)
                                                var cutMs = TimelineMetrics.timeForX(tapContentX, safePx)
                                                if (currentIsMagnetActive()) {
                                                    val targets = currentSnapTargetsProvider?.invoke(seg.id).orEmpty()
                                                    if (targets.isNotEmpty()) {
                                                        val snapped = MagnetSnap.snapTargetsDetailed(
                                                            cutMs, targets, safePx, thresholdPx = currentSnapThresholdPx, maxThresholdMillis = 450L,
                                                        )
                                                        if (snapped.snapped) cutMs = snapped.millis
                                                    }
                                                }
                                                currentOnSplitAudio?.invoke(seg.id, cutMs)
                                            } else {
                                                currentOnSelectAudio?.invoke(seg.id)
                                            }
                                        }
                                        return@awaitEachGesture
                                    }
                                    if (currentToolMode == EditorToolMode.RAZOR) return@awaitEachGesture
                                    currentOnSelectAudio?.invoke(seg.id)
                                    val moveHandler = currentOnMoveAudio ?: return@awaitEachGesture
                                    val startAtMs = currentStartAtMs.coerceAtLeast(0L)
                                    val durMs = seg.durationMillis.coerceAtLeast(0L)
                                    val scalePx = currentPxPerSecond.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND)
                                    val minOffsetPx = -TimelineMetrics.xForTime(startAtMs, scalePx)
                                    var rawDragPx = drag.position.x - down.position.x
                                    val startDragCoords = barCoords.coords
                                    if (downRootX.isFinite() && startDragCoords != null && startDragCoords.isAttached) {
                                        rawDragPx = startDragCoords.localToRoot(drag.position).x - downRootX
                                    }
                                    fun computeSnappedOffset(rawPx: Float): Float {
                                        val clampedRawPx = rawPx.coerceAtLeast(minOffsetPx)
                                        if (!currentIsMagnetActive()) {
                                            currentOnSnapGuide?.invoke(null, null)
                                            return clampedRawPx
                                        }
                                        val targets = currentSnapTargetsProvider?.invoke(seg.id).orEmpty()
                                        if (targets.isEmpty()) {
                                            currentOnSnapGuide?.invoke(null, null)
                                            return clampedRawPx
                                        }
                                        val rawStartMs = (startAtMs + (clampedRawPx.toDouble() / scalePx.toDouble() * 1000.0).roundToLong()).coerceAtLeast(0L)
                                        val leftSnap = MagnetSnap.snapTargetsDetailed(rawStartMs, targets, scalePx, thresholdPx = currentSnapThresholdPx, maxThresholdMillis = 650L)
                                        val rightSnap = MagnetSnap.snapTargetsDetailed(rawStartMs + durMs, targets, scalePx, thresholdPx = currentSnapThresholdPx, maxThresholdMillis = 650L)
                                        val pickedStartMs = when {
                                            leftSnap.snapped && rightSnap.snapped -> {
                                                val dl = abs(leftSnap.millis - rawStartMs)
                                                val dr = abs(rightSnap.millis - (rawStartMs + durMs))
                                                if (dl <= dr) {
                                                    currentOnSnapGuide?.invoke(leftSnap.millis, leftSnap.kind)
                                                    leftSnap.millis
                                                } else {
                                                    currentOnSnapGuide?.invoke(rightSnap.millis, rightSnap.kind)
                                                    (rightSnap.millis - durMs).coerceAtLeast(0L)
                                                }
                                            }
                                            leftSnap.snapped -> {
                                                currentOnSnapGuide?.invoke(leftSnap.millis, leftSnap.kind)
                                                leftSnap.millis
                                            }
                                            rightSnap.snapped -> {
                                                currentOnSnapGuide?.invoke(rightSnap.millis, rightSnap.kind)
                                                (rightSnap.millis - durMs).coerceAtLeast(0L)
                                            }
                                            else -> {
                                                currentOnSnapGuide?.invoke(null, null)
                                                return clampedRawPx
                                            }
                                        }
                                        return (TimelineMetrics.xForTime(pickedStartMs, scalePx) - TimelineMetrics.xForTime(startAtMs, scalePx))
                                            .coerceAtLeast(minOffsetPx)
                                    }
                                    draggingAudioId = seg.id
                                    dragOffsetPx = computeSnappedOffset(rawDragPx)
                                    try {
                                        val completed = horizontalDrag(drag.id) { change ->
                                            val fallbackDx = change.positionChange().x
                                            change.consume()
                                            val coords = barCoords.coords
                                            rawDragPx = if (downRootX.isFinite() && coords != null && coords.isAttached) {
                                                coords.localToRoot(change.position).x - downRootX
                                            } else {
                                                rawDragPx + fallbackDx
                                            }
                                            dragOffsetPx = computeSnappedOffset(rawDragPx)
                                        }
                                        if (completed && scalePx > 0f) {
                                            val finalOffset = dragOffsetPx.coerceAtLeast(minOffsetPx)
                                            val deltaMs = (finalOffset.toDouble() / scalePx.toDouble() * 1000.0).roundToLong()
                                            if (deltaMs != 0L) {
                                                moveHandler(seg.id, (startAtMs + deltaMs).coerceAtLeast(0L))
                                            }
                                        }
                                    } finally {
                                        draggingAudioId = null
                                        dragOffsetPx = 0f
                                        currentOnSnapGuide?.invoke(null, null)
                                    }
                                }
                            }
                            .padding(horizontal = 5.dp),
                    ) {
                        if (slice.widthPx >= minLabelWidthPx) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(11.dp),
                                )
                                Text(
                                    text = label,
                                    color = EditorColors.TextPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (seg.ducking.enabled && slice.widthPx >= minVolumeWidthPx) {
                                    Text(
                                        text = tr("闪避"),
                                        color = warningColor,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                                if (seg.disabled) {
                                    Icon(
                                        imageVector = Icons.Default.VisibilityOff,
                                        contentDescription = null,
                                        tint = EditorColors.TextSecondary,
                                        modifier = Modifier.size(10.dp),
                                    )
                                } else if (seg.muted) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.VolumeOff,
                                        contentDescription = null,
                                        tint = EditorColors.TextSecondary,
                                        modifier = Modifier.size(10.dp),
                                    )
                                } else if (volumeText != null && slice.widthPx >= minVolumeWidthPx) {
                                    Text(
                                        text = volumeText,
                                        color = EditorColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                        style = TabularNumberStyle,
                                        maxLines = 1,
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
private fun TrackHeadMiniIcon(
    icon: ImageVector,
    tooltip: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        active -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> Color.Transparent
    }
    val tint = when {
        active -> EditorColors.Accent
        hovered -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }
    AppTooltip(text = tooltip) {
        Box(
            modifier = Modifier
                .size(18.dp)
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
                imageVector = icon,
                contentDescription = tooltip,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
private fun TimelineTimecodeBadge(
    readPlayheadMs: () -> Long,
    totalMs: Long,
) {
    // 按 100ms 十分之一秒取整，避免 30fps/60fps 播放期间逐毫秒无意义重组
    val currentTenths by remember(readPlayheadMs) {
        derivedStateOf { (readPlayheadMs().coerceAtLeast(0L) + 50L) / 100L }
    }
    val currentMs = currentTenths * 100L
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.padding(horizontal = 4.dp),
    ) {
        Text(
            text = TimelineMetrics.formatPreciseTimecode(currentMs),
            color = EditorColors.Accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            maxLines = 1,
        )
        Text(
            text = "/ ${TimelineMetrics.formatRulerLabel(totalMs)}",
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

/**
 * 单 Canvas 虚拟化时间标尺：只绘制视口内可见的主/次刻度与时间码，零 Composable 节点开销。
 */
@Composable
private fun TimeRuler(
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    mediaWidthPxState: State<Float>,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Long, Boolean) -> Unit,
    onHoverTime: (Long?) -> Unit = {},
    onEdgeDragRootX: (Float?) -> Unit = {},
    onRegisterEdgeReeval: ((() -> Unit)?) -> Unit = {},
) {
    val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnHoverTime by rememberUpdatedState(onHoverTime)
    val currentOnEdgeDragRootX by rememberUpdatedState(onEdgeDragRootX)
    val currentOnRegisterEdgeReeval by rememberUpdatedState(onRegisterEdgeReeval)
    val rulerCoords = remember { CoordsHolder() }

    // 在 Composable 作用域捕获双主题颜色，安全传给非 Composable DrawScope
    val labelColor = EditorColors.TextTertiary
    val majorTickColor = EditorColors.TextTertiary.copy(alpha = 0.65f)
    val minorTickColor = EditorColors.Divider
    val dividerColor = EditorColors.Divider
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(labelColor) {
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 10.5.sp,
            color = labelColor,
            fontFeatureSettings = "tnum",
        )
    }
    val labelLayoutCache = remember(measurer, labelStyle) {
        object : LinkedHashMap<String, TextLayoutResult>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                size > 128
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .clipToBounds()
            .onGloballyPositioned { rulerCoords.coords = it }
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Move, PointerEventType.Enter -> {
                                val pos = event.changes.firstOrNull()?.position
                                if (pos != null) {
                                    val contentX = TimelineMetrics.clampPlayheadContentX(
                                        pos.x + scrollPxState.value,
                                        mediaWidthPxState.value,
                                    )
                                    currentOnHoverTime(TimelineMetrics.timeForX(contentX, currentPxPerSecond))
                                }
                            }
                            PointerEventType.Exit -> currentOnHoverTime(null)
                            else -> Unit
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                fun seekAt(localX: Float, isDrag: Boolean) {
                    val contentX = TimelineMetrics.clampPlayheadContentX(
                        localX + scrollPxState.value,
                        mediaWidthPxState.value,
                    )
                    currentOnSeek(TimelineMetrics.timeForX(contentX, currentPxPerSecond), isDrag)
                }
                fun seekAtRoot(rootX: Float) {
                    val coords = rulerCoords.coords
                    if (rootX.isFinite() && coords != null && coords.isAttached) {
                        seekAt(rootX - coords.boundsInRoot().left, true)
                    }
                }
                // 按下标尺瞬间跳帧并进入连续寻帧，无需等待抬手或越过 touch slop（对齐剪映 / FCP 手感）
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    down.consume()
                    var scrubActive = true
                    var edgeScrollArmed = false
                    var lastRootX = Float.NaN
                    try {
                        currentOnScrubStart()
                        seekAt(down.position.x, false)
                        horizontalDrag(down.id) { change ->
                            change.consume()
                            val moveCoords = rulerCoords.coords
                            if (moveCoords != null && moveCoords.isAttached) {
                                lastRootX = moveCoords.localToRoot(change.position).x
                                if (!edgeScrollArmed) {
                                    edgeScrollArmed = true
                                    currentOnRegisterEdgeReeval { if (lastRootX.isFinite()) seekAtRoot(lastRootX) }
                                }
                                currentOnEdgeDragRootX(lastRootX)
                            }
                            seekAt(change.position.x, true)
                        }
                    } finally {
                        if (scrubActive) {
                            scrubActive = false
                            if (edgeScrollArmed) {
                                currentOnEdgeDragRootX(null)
                                currentOnRegisterEdgeReeval(null)
                            }
                            currentOnScrubEnd()
                        }
                    }
                }
            },
    ) {
        if (size.width <= 0f || pxPerSecond <= 0f) return@Canvas
        val scrollPx = scrollPxState.value
        val stepSeconds = TimelineMetrics.rulerStepSeconds(pxPerSecond)
        val stepPx = stepSeconds * pxPerSecond
        val effectiveViewport = if (viewportWidthPx > 0f) viewportWidthPx else size.width
        val firstPx = (scrollPx - 120f).coerceAtLeast(0f)
        val lastPx = scrollPx + effectiveViewport + 120f
        val firstStep = (firstPx / stepPx).toInt().coerceAtLeast(0)
        val lastStep = (lastPx / stepPx).toInt().coerceAtLeast(firstStep)

        val tickWidth = 1.dp.toPx().coerceAtLeast(1f)
        val majorHeight = 7.dp.toPx()
        val minorHeight = 3.5.dp.toPx()
        val subDivisions = TimelineMetrics.rulerSubdivisions(pxPerSecond, stepSeconds)
        val subStepMs = (stepSeconds.toLong() * 1000L) / subDivisions.toLong()
        val labelPadX = 4.dp.toPx()
        val labelTopY = 2.dp.toPx()
        val dividerHeight = 1.dp.toPx()
        val minLabelGapPx = 6.dp.toPx()
        var lastDrawnLabelRight = Float.NEGATIVE_INFINITY

        for (index in firstStep..lastStep) {
            val timeMs = index.toLong() * stepSeconds * 1000L
            val screenX = TimelineMetrics.xForTime(timeMs, pxPerSecond) - scrollPx

            if (screenX in -120f..(size.width + 40f)) {
                val labelText = TimelineMetrics.formatRulerLabel(timeMs)
                val layout = labelLayoutCache[labelText]
                    ?: measurer.measure(labelText, labelStyle).also { labelLayoutCache[labelText] = it }
                val drawLeft = screenX + labelPadX
                if (drawLeft >= lastDrawnLabelRight + minLabelGapPx && drawLeft + layout.size.width <= size.width + 40f) {
                    drawText(layout, topLeft = Offset(drawLeft, labelTopY))
                    lastDrawnLabelRight = drawLeft + layout.size.width.toFloat()
                }
                drawRect(
                    color = majorTickColor,
                    topLeft = Offset(screenX, size.height - majorHeight),
                    size = Size(tickWidth, majorHeight),
                )
            }

            if (subStepMs > 0L) {
                for (sub in 1 until subDivisions) {
                    val subScreenX = TimelineMetrics.xForTime(timeMs + sub * subStepMs, pxPerSecond) - scrollPx
                    if (subScreenX in -4f..(size.width + 4f)) {
                        val isHalf = subDivisions % 2 == 0 && sub == subDivisions / 2
                        val h = if (isHalf) minorHeight * 1.35f else minorHeight
                        drawRect(
                            color = minorTickColor,
                            topLeft = Offset(subScreenX, size.height - h),
                            size = Size(tickWidth, h),
                        )
                    }
                }
            }
        }

        drawRect(
            color = dividerColor,
            topLeft = Offset(0f, size.height - dividerHeight),
            size = Size(size.width, dividerHeight),
        )
    }
}

@Composable
private fun TrackContent(
    segments: List<ClipSegment>,
    segmentsState: State<List<ClipSegment>>,
    seamsMillisState: State<List<Long>>,
    danmakuPeakMillisState: State<List<Long>>,
    selectedIndex: Int,
    selectedIds: Set<String> = emptySet(),
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPx: Float,
    mediaWidthPxState: State<Float>,
    segmentCovers: Map<String, File>,
    coverCache: CoverFrameCache,
    segmentMaterials: Map<String, ClipMaterial> = emptyMap(),
    waveformPeaksByPath: Map<String, WaveformPeaks> = emptyMap(),
    thumbCache: TimelineThumbnailCache? = null,
    showWaveforms: Boolean = true,
    showMultiFrameThumbs: Boolean = true,
    toolMode: EditorToolMode = EditorToolMode.SELECT,
    mainTrackLocked: Boolean = false,
    mainTrackMuted: Boolean = false,
    onSelect: (Int) -> Unit,
    onSelectWithModifiers: ((index: Int, ctrl: Boolean, shift: Boolean) -> Unit)? = null,
    onSeek: (Long, Boolean) -> Unit,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onResizeStart: () -> Unit,
    onResize: (Int, TrimEdge, Long) -> Unit,
    onResizeFromOrigin: ((Int, TrimEdge, Long) -> Unit)?,
    onResizeEnd: () -> Unit,
    onTrackBounds: (Rect) -> Unit,
    isMagnetActive: () -> Boolean,
    readPlayheadMs: () -> Long,
    onSnapGuide: (Long?) -> Unit,
    onSnapGuideKind: (SnapTargetKind?) -> Unit = {},
    extraSnapMillisState: State<List<Long>> = remember { mutableStateOf(emptyList()) },
    snapThresholdPx: Float = 10f,
    compoundClips: List<ClipCompoundClip> = emptyList(),
    onMarqueeSelect: ((ids: Set<String>, additive: Boolean) -> Unit)? = null,
    onMoveSegmentGroup: ((selectedIds: Set<String>, targetIndex: Int) -> Unit)? = null,
    onBatchMute: (() -> Unit)? = null,
    onBatchDisable: (() -> Unit)? = null,
    onBatchDuplicate: (() -> Unit)? = null,
    onBatchDelete: (() -> Unit)? = null,
    onPackCompoundClip: (() -> Unit)? = null,
    onToggleCompoundCollapsed: ((compoundId: String) -> Unit)? = null,
    onUnpackCompoundClip: ((compoundId: String) -> Unit)? = null,
    onInternalDraggingChange: (Boolean) -> Unit,
    onRegisterActiveReeval: ((() -> Unit)?) -> Unit,
    onEdgeDragRootX: (Float?) -> Unit = {},
    onRegisterEdgeReeval: ((() -> Unit)?) -> Unit = {},
    externalDropInsertIndex: Int?,
    externalDropTimeMs: Long?,
    externalDropSnapped: Boolean,
    onDuplicate: ((Int) -> Unit)?,
    onSetMarksToSegment: ((Int) -> Unit)?,
    onSplit: () -> Unit,
    onSplitAtMillis: ((Long) -> Unit)? = null,
    onDelete: () -> Unit,
    canSplit: Boolean,
    onTrimLeftToPlayhead: (() -> Unit)? = null,
    onTrimRightToPlayhead: (() -> Unit)? = null,
    onFreezeFrame: (() -> Unit)? = null,
    onToggleReverse: ((Int) -> Unit)? = null,
    onToggleDisable: ((Int) -> Unit)? = null,
    onToggleMute: ((Int) -> Unit)? = null,
    canTrimLeft: Boolean = false,
    canTrimRight: Boolean = false,
    selectedTransitionIndex: Int? = null,
    onSelectTransition: ((seamIndex: Int) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val language = LocalAppLanguage.current

    var draggingIndex by remember { mutableIntStateOf(-1) }
    var draggingGroupIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var marqueeRect by remember { mutableStateOf<MarqueeSelectionRect?>(null) }
    var resizingIndex by remember { mutableIntStateOf(-1) }
    var activeTrimOverlay by remember { mutableStateOf<ActiveTrimOverlayInfo?>(null) }
    var hoveredSegmentId by remember { mutableStateOf<String?>(null) }
    var dropSlot by remember { mutableIntStateOf(-1) }
    var dropLineX by remember { mutableFloatStateOf(0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }

    val effectiveViewport = viewportWidthPx.coerceAtLeast(0f)
    val gapPx = with(density) { 2.dp.toPx() }
    val minHitPx = with(density) { TimelineMetrics.MIN_HIT_WIDTH_DP.dp.toPx() }
    val handlePx = with(density) { 8.dp.toPx() }
    val scrollPx = scrollPxState.value
    var trackLeftInRoot by remember { mutableFloatStateOf(Float.NaN) }
    val trackCoordsHolder = remember { CoordsHolder() }
    val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnSelectWithModifiers by rememberUpdatedState(onSelectWithModifiers)
    val currentToolMode by rememberUpdatedState(toolMode)
    val currentMainLocked by rememberUpdatedState(mainTrackLocked)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnDuplicate by rememberUpdatedState(onDuplicate)
    val currentOnSetMarksToSegment by rememberUpdatedState(onSetMarksToSegment)
    val currentOnSplit by rememberUpdatedState(onSplit)
    val currentOnSplitAtMillis by rememberUpdatedState(onSplitAtMillis)
    val currentOnDelete by rememberUpdatedState(onDelete)
    val currentCanSplit by rememberUpdatedState(canSplit)
    val currentOnTrimLeft by rememberUpdatedState(onTrimLeftToPlayhead)
    val currentOnTrimRight by rememberUpdatedState(onTrimRightToPlayhead)
    val currentOnFreeze by rememberUpdatedState(onFreezeFrame)
    val currentOnToggleReverse by rememberUpdatedState(onToggleReverse)
    val currentOnToggleDisable by rememberUpdatedState(onToggleDisable)
    val currentOnToggleMute by rememberUpdatedState(onToggleMute)
    val currentCanTrimLeft by rememberUpdatedState(canTrimLeft)
    val currentCanTrimRight by rememberUpdatedState(canTrimRight)
    val currentOnResizeFromOrigin by rememberUpdatedState(onResizeFromOrigin)
    val currentIsMagnetActive by rememberUpdatedState(isMagnetActive)
    val currentReadPlayheadMs by rememberUpdatedState(readPlayheadMs)
    val currentOnSnapGuide by rememberUpdatedState(onSnapGuide)
    val currentOnSnapGuideKind by rememberUpdatedState(onSnapGuideKind)
    val currentSnapThresholdPx by rememberUpdatedState(snapThresholdPx)
    val currentSelectedIds by rememberUpdatedState(selectedIds)
    val currentCompoundClips by rememberUpdatedState(compoundClips)
    val currentOnMarqueeSelect by rememberUpdatedState(onMarqueeSelect)
    val currentOnMoveSegmentGroup by rememberUpdatedState(onMoveSegmentGroup)
    val currentOnBatchMute by rememberUpdatedState(onBatchMute)
    val currentOnBatchDisable by rememberUpdatedState(onBatchDisable)
    val currentOnBatchDuplicate by rememberUpdatedState(onBatchDuplicate)
    val currentOnBatchDelete by rememberUpdatedState(onBatchDelete)
    val currentOnPackCompoundClip by rememberUpdatedState(onPackCompoundClip)
    val currentOnToggleCompoundCollapsed by rememberUpdatedState(onToggleCompoundCollapsed)
    val currentOnUnpackCompoundClip by rememberUpdatedState(onUnpackCompoundClip)
    val currentOnInternalDraggingChange by rememberUpdatedState(onInternalDraggingChange)
    val currentOnRegisterActiveReeval by rememberUpdatedState(onRegisterActiveReeval)
    val currentOnEdgeDragRootX by rememberUpdatedState(onEdgeDragRootX)
    val currentOnRegisterEdgeReeval by rememberUpdatedState(onRegisterEdgeReeval)

    val emptyDropHighlight = segments.isEmpty() && (externalDropTimeMs != null || externalDropInsertIndex != null)
    val spans = remember(segments, pxPerSecond) {
        if (segments.isEmpty()) emptyList()
        else TimelineMetrics.layoutSegmentSpans(segments.map { it.durationMillis }, pxPerSecond)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .clipToBounds()
            .onGloballyPositioned { coords ->
                trackCoordsHolder.coords = coords
                val bounds = coords.boundsInRoot()
                trackLeftInRoot = bounds.left
                onTrackBounds(bounds)
            }
            .background(EditorColors.Background)
            .then(
                if (emptyDropHighlight) {
                    val borderColor = if (externalDropSnapped) EditorColors.SnapGuide else EditorColors.Accent
                    Modifier.border(1.5.dp, borderColor, EditorDimens.RadiusControl)
                } else {
                    Modifier
                },
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    val contentX = TimelineMetrics.clampPlayheadContentX(
                        up.position.x + scrollPxState.value,
                        mediaWidthPxState.value,
                    )
                    currentOnSeek(TimelineMetrics.timeForX(contentX, currentPxPerSecond), false)
                }
            }
            .pointerInput(Unit) {
                fun seekAt(localX: Float) {
                    val contentX = TimelineMetrics.clampPlayheadContentX(
                        localX + scrollPxState.value,
                        mediaWidthPxState.value,
                    )
                    currentOnSeek(TimelineMetrics.timeForX(contentX, currentPxPerSecond), true)
                }
                fun seekAtRoot(rootX: Float) {
                    val coords = trackCoordsHolder.coords
                    if (rootX.isFinite() && coords != null && coords.isAttached) {
                        seekAt(rootX - coords.boundsInRoot().left)
                    }
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val additiveMarquee = currentEvent.keyboardModifiers.isShiftPressed ||
                        currentEvent.keyboardModifiers.isCtrlPressed ||
                        currentEvent.keyboardModifiers.isMetaPressed
                    val canMarquee = segmentsState.value.isNotEmpty() &&
                        currentOnMarqueeSelect != null &&
                        currentToolMode == EditorToolMode.SELECT &&
                        !currentMainLocked
                    if (canMarquee) {
                        val drag = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            ?: return@awaitEachGesture
                        val startPos = down.position
                        var curRect = MarqueeSelectionRect(startPos.x, startPos.y, drag.position.x, drag.position.y)
                        marqueeRect = curRect
                        currentOnInternalDraggingChange(true)
                        fun applyMarqueeSelection(r: MarqueeSelectionRect) {
                            if (!r.isDragSignificant) return
                            val listNow = segmentsState.value
                            val liveSpans = TimelineMetrics.layoutSegmentSpans(listNow.map { it.durationMillis }, currentPxPerSecond)
                            val pairs = listNow.indices.map { i ->
                                val s = liveSpans[i]
                                listNow[i].id to (s.leftPx..s.rightPx)
                            }
                            val sPx = scrollPxState.value
                            val hitIds = computeMarqueeIntersectedIds(pairs, r.left + sPx, r.right + sPx)
                            currentOnMarqueeSelect?.invoke(hitIds, additiveMarquee)
                        }
                        try {
                            applyMarqueeSelection(curRect)
                            drag(drag.id) { change ->
                                change.consume()
                                curRect = curRect.copy(currentX = change.position.x, currentY = change.position.y)
                                marqueeRect = curRect
                                applyMarqueeSelection(curRect)
                            }
                        } finally {
                            marqueeRect = null
                            currentOnInternalDraggingChange(false)
                        }
                        return@awaitEachGesture
                    }
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                    } ?: return@awaitEachGesture
                    var scrubActive = true
                    var lastRootX = Float.NaN
                    try {
                        val coords = trackCoordsHolder.coords
                        lastRootX = if (coords != null && coords.isAttached) coords.localToRoot(drag.position).x else Float.NaN
                        if (lastRootX.isFinite()) currentOnEdgeDragRootX(lastRootX)
                        currentOnRegisterEdgeReeval { if (lastRootX.isFinite()) seekAtRoot(lastRootX) }
                        currentOnScrubStart()
                        seekAt(drag.position.x)
                        horizontalDrag(drag.id) { change ->
                            change.consume()
                            val moveCoords = trackCoordsHolder.coords
                            if (moveCoords != null && moveCoords.isAttached) {
                                lastRootX = moveCoords.localToRoot(change.position).x
                                currentOnEdgeDragRootX(lastRootX)
                            }
                            seekAt(change.position.x)
                        }
                    } finally {
                        if (scrubActive) {
                            scrubActive = false
                            currentOnEdgeDragRootX(null)
                            currentOnRegisterEdgeReeval(null)
                            currentOnScrubEnd()
                        }
                    }
                }
            },
    ) {
        if (segments.isEmpty()) {
            Text(
                text = if (emptyDropHighlight) tr("松手添加到时间线") else tr("把左边的素材拖到这里，或双击素材 / 点击「+」添加到时间线"),
                color = if (emptyDropHighlight) {
                    if (externalDropSnapped) EditorColors.SnapGuide else EditorColors.Accent
                } else {
                    EditorColors.TextSecondary
                },
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
            )
        } else {
            // 零累计漂移：每段严格按累计时间换算 [leftPx, rightPx]
            val homeX = remember(spans) { FloatArray(spans.size) { spans[it].leftPx } }
            val widthsPx = remember(spans) { spans.map { it.widthPx } }
            val currentHomeX by rememberUpdatedState(homeX)
            val currentWidthsPx by rememberUpdatedState(widthsPx)

            val visibleRange = TimelineMetrics.visibleSegmentIndices(
                spans = spans,
                viewportStartPx = scrollPx,
                viewportWidthPx = effectiveViewport,
                overscanPx = 120f,
            )
            val resolvedCompounds = remember(compoundClips, segments) {
                compoundClips.mapNotNull { comp ->
                    val range = CompoundClipsLogic.memberIndexRange(comp, segments) ?: return@mapNotNull null
                    comp to range
                }
            }
            val collapsedHiddenIndices = remember(resolvedCompounds) {
                buildSet {
                    for ((comp, range) in resolvedCompounds) {
                        if (comp.collapsed) {
                            for (i in range) add(i)
                        }
                    }
                }
            }
            val renderIndices = remember(visibleRange, draggingIndex, resizingIndex, segments.size, collapsedHiddenIndices) {
                val list = ArrayList<Int>(
                    (if (visibleRange.isEmpty()) 0 else visibleRange.last - visibleRange.first + 1) + 2,
                )
                if (!visibleRange.isEmpty()) {
                    for (i in visibleRange) {
                        if (i !in collapsedHiddenIndices) list.add(i)
                    }
                }
                if (draggingIndex in segments.indices && draggingIndex !in visibleRange && draggingIndex !in collapsedHiddenIndices) {
                    list.add(draggingIndex)
                }
                if (resizingIndex in segments.indices && resizingIndex !in visibleRange && resizingIndex != draggingIndex && resizingIndex !in collapsedHiddenIndices) {
                    list.add(resizingIndex)
                }
                list
            }

            Box(modifier = Modifier.fillMaxSize()) {
                // 被拖动块原位的半透明占位轮廓（同样裁切到视口宽度防大段超限）
                val activeDraggingIndex = draggingIndex
                if (activeDraggingIndex in segments.indices) {
                    val slice = TimelineMetrics.clipBlockVisualSlice(
                        contentLeftPx = homeX[activeDraggingIndex],
                        contentWidthPx = widthsPx[activeDraggingIndex],
                        gapPx = gapPx,
                        viewportStartPx = scrollPx,
                        viewportWidthPx = effectiveViewport,
                    )
                    if (slice != null) {
                        val phShape = RoundedCornerShape(
                            topStart = if (slice.showsLeftEdge) 6.dp else 0.dp,
                            bottomStart = if (slice.showsLeftEdge) 6.dp else 0.dp,
                            topEnd = if (slice.showsRightEdge) 6.dp else 0.dp,
                            bottomEnd = if (slice.showsRightEdge) 6.dp else 0.dp,
                        )
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(slice.screenLeftPx.roundToInt(), 0) }
                                .width(with(density) { slice.clippedWidthPx.toDp() })
                                .fillMaxHeight()
                                .clip(phShape)
                                .background(EditorColors.Raised.copy(alpha = 0.35f))
                                .border(1.dp, EditorColors.Divider.copy(alpha = 0.6f), phShape),
                        )
                    }
                }

                fun viewportSlice(left: Float, width: Float) =
                    TimelineMetrics.viewportSlice(left, width, scrollPx, effectiveViewport)

                renderIndices.forEach { index ->
                    val segment = segments[index]
                    key(segment.id) {
                        val w = widthsPx[index]
                        val isDragged = index == draggingIndex || segment.id in draggingGroupIds
                        val isResizingThis = index == resizingIndex
                        val isSelected = index == selectedIndex || segment.id in selectedIds
                        val isHoveredOrSelected = isSelected || hoveredSegmentId == segment.id || isResizingThis
                        val home = homeX[index]
                        val contentLeftPx = if (isDragged) home + dragOffsetPx else home

                        val visualSlice = TimelineMetrics.clipBlockVisualSlice(
                            contentLeftPx = contentLeftPx,
                            contentWidthPx = w,
                            gapPx = gapPx,
                            viewportStartPx = scrollPx,
                            viewportWidthPx = effectiveViewport,
                        )

                        if (visualSlice != null) {
                            val visLeftRatio = if (w > 0f) ((scrollPx + visualSlice.screenLeftPx - contentLeftPx) / w).coerceIn(0f, 1f) else 0f
                            val visRightRatio = if (w > 0f) ((scrollPx + visualSlice.screenLeftPx + visualSlice.clippedWidthPx - contentLeftPx) / w).coerceIn(visLeftRatio, 1f) else 1f
                            val videoSeg = segment as? ClipSegment.Video
                            ClipBlock(
                                index = index,
                                selected = isSelected,
                                width = with(density) { visualSlice.clippedWidthPx.toDp() },
                                tilePhasePx = visualSlice.tilePhasePx,
                                showsLeftEdge = visualSlice.showsLeftEdge,
                                showsRightEdge = visualSlice.showsRightEdge,
                                cover = segmentCovers[segment.id],
                                coverCache = coverCache,
                                dragging = isDragged,
                                reversed = videoSeg?.reversed == true,
                                disabled = segment.disabled,
                                muted = mainTrackMuted || videoSeg?.muted == true,
                                segment = segment,
                                material = if (showMultiFrameThumbs || showWaveforms) segmentMaterials[segment.id] else null,
                                waveformPeaksByPath = if (showWaveforms) waveformPeaksByPath else emptyMap(),
                                thumbCache = if (showMultiFrameThumbs) thumbCache else null,
                                screenLeftPx = visualSlice.screenLeftPx,
                                clippedWidthPx = visualSlice.clippedWidthPx,
                                totalBlockWidthPx = w,
                                visibleLeftRatio = visLeftRatio,
                                visibleRightRatio = visRightRatio,
                                volume = videoSeg?.volume ?: 1f,
                                modifier = Modifier
                                    .offset { IntOffset(visualSlice.screenLeftPx.roundToInt(), 0) }
                                    .zIndex(if (isDragged) 10f else 1f)
                                    .fillMaxHeight(),
                            )
                        }

                        val hit = TimelineMetrics.clipHitGeometry(
                            visualLeftPx = contentLeftPx,
                            visualWidthPx = w,
                            minHitPx = minHitPx,
                            handlePx = handlePx,
                        )

                        val hitSlice = viewportSlice(hit.hitLeftPx, hit.hitWidthPx)
                        // 起拖后即使完全移出视口也保留零宽输入节点，直到本次手势结束。
                        if (hitSlice.widthPx > 0f || isDragged) {
                            val hitBoxCoords = remember(segment.id) { CoordsHolder() }
                            var lastTapCtrl by remember(segment.id) { mutableStateOf(false) }
                            var lastTapShift by remember(segment.id) { mutableStateOf(false) }
                            var lastRightClickTimeMs by remember(segment.id) { mutableStateOf<Long?>(null) }
                            ContextMenuArea(
                                items = {
                                    val latest = segmentsState.value
                                    if (index !in latest.indices) emptyList() else buildList {
                                        val segNow = latest[index]
                                        val multiSel = currentSelectedIds
                                        val isMultiContext = multiSel.size > 1 && segNow.id in multiSel
                                        if (isMultiContext) {
                                            currentOnPackCompoundClip?.let { pack ->
                                                add(ContextMenuItem(I18nCatalog.format(language, "打包为复合片段 ({0}段 · Ctrl+G)", multiSel.size)) { pack() })
                                            }
                                            currentOnBatchDuplicate?.let { dup ->
                                                add(ContextMenuItem(I18nCatalog.format(language, "批量复制 ({0}段 · Ctrl+D)", multiSel.size)) { dup() })
                                            }
                                            currentOnBatchMute?.let { mute ->
                                                add(ContextMenuItem(I18nCatalog.format(language, "批量静音 ({0}段 · M)", multiSel.size)) { mute() })
                                            }
                                            currentOnBatchDisable?.let { dis ->
                                                add(ContextMenuItem(I18nCatalog.format(language, "批量隐藏 ({0}段 · V)", multiSel.size)) { dis() })
                                            }
                                            currentOnBatchDelete?.let { del ->
                                                add(ContextMenuItem(I18nCatalog.format(language, "批量删除 ({0}段 · Del)", multiSel.size)) { del() })
                                            }
                                        } else {
                                        val rightClickMs = lastRightClickTimeMs
                                        add(ContextMenuItem(I18nCatalog.tr(language, "跳到此处")) {
                                            val currentSegments = segmentsState.value
                                            if (index in currentSegments.indices) {
                                                currentOnSelectWithModifiers?.invoke(index, false, false) ?: currentOnSelect(index)
                                                val segStart = clipOffsetOf(currentSegments, index)
                                                val segEnd = segStart + currentSegments[index].durationMillis
                                                val targetMs = rightClickMs?.coerceIn(segStart, segEnd) ?: segStart
                                                currentOnSeek(targetMs, false)
                                            }
                                        })
                                        add(ContextMenuItem(I18nCatalog.tr(language, "选择片段")) {
                                            currentOnSelectWithModifiers?.invoke(index, false, false) ?: currentOnSelect(index)
                                        })
                                        val ownerComp = CompoundClipsLogic.findBySegmentId(currentCompoundClips, segNow.id)
                                        if (ownerComp != null) {
                                            currentOnToggleCompoundCollapsed?.let { toggleComp ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, if (ownerComp.collapsed) "展开复合片段" else "折叠复合片段")) { toggleComp(ownerComp.id) })
                                            }
                                            currentOnUnpackCompoundClip?.let { unpackComp ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "解包复合片段 (Ctrl+Shift+G)")) { unpackComp(ownerComp.id) })
                                            }
                                        } else {
                                            currentOnPackCompoundClip?.let { pack ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "打包为复合片段 (Ctrl+G)")) {
                                                    currentOnSelectWithModifiers?.invoke(index, false, false) ?: currentOnSelect(index)
                                                    pack()
                                                })
                                            }
                                        }
                                        val splitTargetMs = rightClickMs ?: currentReadPlayheadMs()
                                        val canSplitAtRightClick = rightClickMs != null && canSplitAt(latest, rightClickMs)
                                        if (canSplitAtRightClick) {
                                            add(ContextMenuItem(I18nCatalog.tr(language, "在此处分割 (S)")) {
                                                val handler = currentOnSplitAtMillis
                                                if (handler != null) {
                                                    handler(rightClickMs!!)
                                                } else {
                                                    currentOnSeek(rightClickMs!!, false)
                                                    currentOnSplit()
                                                }
                                            })
                                        } else if (currentCanSplit || index == selectedIndex) {
                                            add(ContextMenuItem(I18nCatalog.tr(language, "在播放头处分割 (S)")) { currentOnSplit() })
                                        }
                                        if (currentCanTrimLeft) {
                                            currentOnTrimLeft?.let { trimLeft ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "裁剪至播放头左侧 (Q)")) { trimLeft() })
                                            }
                                        }
                                        if (currentCanTrimRight) {
                                            currentOnTrimRight?.let { trimRight ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "裁剪至播放头右侧 (W)")) { trimRight() })
                                            }
                                        }
                                        currentOnFreeze?.let { freeze ->
                                            add(ContextMenuItem(I18nCatalog.tr(language, "在播放头定格 (3s)")) {
                                                currentOnSelect(index)
                                                freeze()
                                            })
                                        }
                                        currentOnSetMarksToSegment?.let { setRange ->
                                            add(ContextMenuItem(I18nCatalog.tr(language, "设为入出点区间")) { setRange(index) })
                                        }
                                        currentOnDuplicate?.let { duplicate ->
                                            add(ContextMenuItem(I18nCatalog.tr(language, "复制片段副本 (Ctrl+D)")) { duplicate(index) })
                                        }
                                        if (segNow is ClipSegment.Video) {
                                            currentOnToggleReverse?.let { toggleReverse ->
                                                add(ContextMenuItem(if (segNow.reversed) I18nCatalog.tr(language, "关闭倒放") else I18nCatalog.tr(language, "开启倒放")) { toggleReverse(index) })
                                            }
                                            currentOnToggleMute?.let { toggleMute ->
                                                add(ContextMenuItem(if (segNow.muted) I18nCatalog.tr(language, "取消静音 (M)") else I18nCatalog.tr(language, "静音片段 (M)")) { toggleMute(index) })
                                            }
                                        }
                                        currentOnToggleDisable?.let { toggleDisable ->
                                            add(ContextMenuItem(if (segNow.disabled) I18nCatalog.tr(language, "启用片段 (V)") else I18nCatalog.tr(language, "隐藏片段 (V)")) { toggleDisable(index) })
                                        }
                                        add(ContextMenuItem(I18nCatalog.tr(language, "删除片段")) {
                                            val currentSegments = segmentsState.value
                                            if (index in currentSegments.indices) {
                                                currentOnSelect(index)
                                                currentOnDelete()
                                            }
                                        })
                                        }
                                    }
                                },
                            ) {
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(hitSlice.leftPx.roundToInt(), 0) }
                                    .width(with(density) { hitSlice.widthPx.toDp() })
                                    .fillMaxHeight()
                                    .zIndex(if (isDragged) 11f else 2f)
                                    .onGloballyPositioned { hitBoxCoords.coords = it }
                                    .pointerHoverIcon(
                                        when {
                                            mainTrackLocked -> PointerIcon.Default
                                            toolMode == EditorToolMode.RAZOR -> PointerIcon(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR))
                                            else -> PointerIcon.Default
                                        },
                                    )
                                    .pointerInput(segment.id, index) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                when (event.type) {
                                                    PointerEventType.Enter -> hoveredSegmentId = segment.id
                                                    PointerEventType.Exit -> if (hoveredSegmentId == segment.id) hoveredSegmentId = null
                                                    PointerEventType.Press -> {
                                                        lastTapCtrl = event.keyboardModifiers.isCtrlPressed ||
                                                            event.keyboardModifiers.isMetaPressed
                                                        lastTapShift = event.keyboardModifiers.isShiftPressed
                                                        if (event.buttons.isSecondaryPressed) {
                                                            val coords = hitBoxCoords.coords
                                                            val firstPos = event.changes.firstOrNull()?.position
                                                            val listNow = segmentsState.value
                                                            if (coords != null && coords.isAttached &&
                                                                firstPos != null && trackLeftInRoot.isFinite() &&
                                                                index in listNow.indices
                                                            ) {
                                                                val rootX = coords.localToRoot(firstPos).x
                                                                val contentX = (rootX - trackLeftInRoot + scrollPxState.value).coerceAtLeast(0f)
                                                                val segStart = clipOffsetOf(listNow, index)
                                                                val segEnd = segStart + listNow[index].durationMillis
                                                                lastRightClickTimeMs = TimelineMetrics
                                                                    .timeForX(contentX, currentPxPerSecond)
                                                                    .coerceIn(segStart, segEnd)
                                                            }
                                                        }
                                                    }
                                                    else -> Unit
                                                }
                                            }
                                        }
                                    }
                                    .pointerInput(segment.id) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                                            val downCoords = hitBoxCoords.coords
                                            val downRootX = if (downCoords != null && downCoords.isAttached) {
                                                downCoords.localToRoot(down.position).x
                                            } else {
                                                Float.NaN
                                            }
                                            val downScrollPx = scrollPxState.value
                                            var total = 0f
                                            var pointerRootX = downRootX
                                            var hasLeftOrigin = false
                                            var dragStarted = false
                                            var singleScrubStarted = false
                                            fun liveIndex(): Int = segmentsState.value.indexOfFirst { it.id == segment.id }

                                            fun applyClipDrag() {
                                                if (downRootX.isFinite() && pointerRootX.isFinite()) {
                                                    total = (pointerRootX - downRootX) + (scrollPxState.value - downScrollPx)
                                                }
                                                if (abs(total) > MagnetSnap.ORIGIN_HYSTERESIS_PX) {
                                                    hasLeftOrigin = true
                                                }
                                                val curIdx = liveIndex()
                                                val latestHome = currentHomeX
                                                val latestWidths = currentWidthsPx
                                                val latestSeamsMs = seamsMillisState.value
                                                if (curIdx !in latestHome.indices || curIdx !in latestWidths.indices) return
                                                val rawLeft = latestHome[curIdx] + total
                                                val effectiveLeft = if (currentIsMagnetActive()) {
                                                    val snapRes = MagnetSnap.snapSegmentDrag(
                                                        rawLeftPx = rawLeft,
                                                        segmentWidthPx = latestWidths[curIdx],
                                                        seamsMillis = latestSeamsMs,
                                                        draggingIndex = curIdx,
                                                        playheadMs = currentReadPlayheadMs(),
                                                        pxPerSecond = currentPxPerSecond,
                                                        hasLeftOrigin = hasLeftOrigin,
                                                        thresholdPx = currentSnapThresholdPx,
                                                        maxThresholdMillis = 650L,
                                                        extraTargetsMs = extraSnapMillisState.value,
                                                        danmakuPeaksMs = danmakuPeakMillisState.value,
                                                    )
                                                    currentOnSnapGuide(snapRes.guideTimeMillis)
                                                    currentOnSnapGuideKind(snapRes.kind)
                                                    snapRes.leftPx
                                                } else {
                                                    currentOnSnapGuide(null)
                                                    currentOnSnapGuideKind(null)
                                                    rawLeft
                                                }
                                                val effectiveOffset = effectiveLeft - latestHome[curIdx]
                                                dragOffsetPx = effectiveOffset
                                                val pointerContentX = if (pointerRootX.isFinite() && trackLeftInRoot.isFinite()) {
                                                    (pointerRootX - trackLeftInRoot + scrollPxState.value).coerceAtLeast(0f)
                                                } else {
                                                    latestHome[curIdx] + effectiveOffset + latestWidths[curIdx] / 2f
                                                }
                                                val target = TimelineMetrics.calculateDropTargetByPointerX(
                                                    homeX = latestHome,
                                                    widthsPx = latestWidths,
                                                    draggingIndex = curIdx,
                                                    pointerContentX = pointerContentX,
                                                    gapPx = 0f,
                                                    insetPx = 0f,
                                                )
                                                dropSlot = target.slotIndex
                                                dropLineX = target.indicatorX
                                            }

                                            fun seekSingleClipScrub() {
                                                val curIdx = liveIndex().coerceAtLeast(0)
                                                val contentX = if (pointerRootX.isFinite() && trackLeftInRoot.isFinite()) {
                                                    TimelineMetrics.clampPlayheadContentX(
                                                        pointerRootX - trackLeftInRoot + scrollPxState.value,
                                                        mediaWidthPxState.value,
                                                    )
                                                } else {
                                                    TimelineMetrics.clampPlayheadContentX(
                                                        (currentHomeX.getOrElse(curIdx) { 0f } + down.position.x + total).coerceAtLeast(0f),
                                                        mediaWidthPxState.value,
                                                    )
                                                }
                                                currentOnSeek(TimelineMetrics.timeForX(contentX, currentPxPerSecond), true)
                                            }

                                            try {
                                                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                                    if (!currentMainLocked && currentToolMode == EditorToolMode.SELECT) {
                                                        change.consume()
                                                    }
                                                }
                                                if (drag != null) {
                                                    if (currentMainLocked || currentToolMode != EditorToolMode.SELECT) {
                                                        return@awaitEachGesture
                                                    }
                                                    if (segmentsState.value.size <= 1) {
                                                        singleScrubStarted = true
                                                        currentOnScrubStart()
                                                        if (pointerRootX.isFinite()) currentOnEdgeDragRootX(pointerRootX)
                                                        currentOnRegisterEdgeReeval { seekSingleClipScrub() }

                                                        fun updateSingleScrub(change: PointerInputChange, fallbackDeltaX: Float) {
                                                            val coords = hitBoxCoords.coords
                                                            if (downRootX.isFinite() && coords != null && coords.isAttached) {
                                                                val curRootX = coords.localToRoot(change.position).x
                                                                pointerRootX = curRootX
                                                                total = curRootX - downRootX
                                                                currentOnEdgeDragRootX(curRootX)
                                                            } else {
                                                                total += fallbackDeltaX
                                                                if (pointerRootX.isFinite()) pointerRootX += fallbackDeltaX
                                                            }
                                                            seekSingleClipScrub()
                                                        }

                                                        updateSingleScrub(drag, drag.position.x - down.position.x)
                                                        horizontalDrag(drag.id) { change ->
                                                            val dx = change.positionChange().x
                                                            change.consume()
                                                            updateSingleScrub(change, dx)
                                                        }
                                                    } else {
                                                        val startIdx = liveIndex()
                                                        if (startIdx < 0) return@awaitEachGesture
                                                        dragStarted = true
                                                        draggingIndex = startIdx
                                                        val groupIds = if (segment.id in currentSelectedIds && currentSelectedIds.size > 1 && currentOnMoveSegmentGroup != null) {
                                                            currentSelectedIds
                                                        } else {
                                                            emptySet()
                                                        }
                                                        draggingGroupIds = groupIds
                                                        currentOnInternalDraggingChange(true)
                                                        dragOffsetPx = 0f
                                                        dropSlot = startIdx
                                                        dropLineX = currentHomeX.getOrElse(startIdx) { 0f }
                                                        if (pointerRootX.isFinite()) currentOnEdgeDragRootX(pointerRootX)
                                                        currentOnRegisterActiveReeval { applyClipDrag() }
                                                        currentOnRegisterEdgeReeval { applyClipDrag() }

                                                        fun updateFromChange(change: PointerInputChange, fallbackDeltaX: Float) {
                                                            val coords = hitBoxCoords.coords
                                                            if (downRootX.isFinite() && coords != null && coords.isAttached) {
                                                                val curRootX = coords.localToRoot(change.position).x
                                                                pointerRootX = curRootX
                                                                total = (curRootX - downRootX) + (scrollPxState.value - downScrollPx)
                                                                currentOnEdgeDragRootX(curRootX)
                                                            } else {
                                                                total += fallbackDeltaX
                                                                if (pointerRootX.isFinite()) pointerRootX += fallbackDeltaX
                                                            }
                                                            applyClipDrag()
                                                        }

                                                        updateFromChange(drag, drag.position.x - down.position.x)
                                                        val completed = horizontalDrag(drag.id) { change ->
                                                            val dx = change.positionChange().x
                                                            change.consume()
                                                            updateFromChange(change, dx)
                                                        }
                                                        if (completed) {
                                                            val from = draggingIndex
                                                            val target = dropSlot
                                                            val list = segmentsState.value
                                                            val activeGroup = draggingGroupIds
                                                            if (activeGroup.size > 1 && currentOnMoveSegmentGroup != null && target in list.indices) {
                                                                currentOnMoveSegmentGroup?.invoke(activeGroup, target)
                                                            } else if (from in list.indices && target in list.indices && target != from) {
                                                                currentOnMove(from, target)
                                                            }
                                                        }
                                                    }
                                                }
                                            } finally {
                                                if (singleScrubStarted) {
                                                    currentOnEdgeDragRootX(null)
                                                    currentOnRegisterEdgeReeval(null)
                                                    currentOnScrubEnd()
                                                }
                                                if (dragStarted) {
                                                    currentOnRegisterActiveReeval(null)
                                                    currentOnEdgeDragRootX(null)
                                                    currentOnRegisterEdgeReeval(null)
                                                    draggingIndex = -1
                                                    draggingGroupIds = emptySet()
                                                    currentOnInternalDraggingChange(false)
                                                    dropSlot = -1
                                                    dragOffsetPx = 0f
                                                    currentOnSnapGuide(null)
                                                    currentOnSnapGuideKind(null)
                                                }
                                            }
                                        }
                                    }
                                    .pointerInput(segment.id, index) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                            val tapOffset = up.position
                                            if (currentToolMode == EditorToolMode.RAZOR && !currentMainLocked) {
                                                val listNow = segmentsState.value
                                                if (index in listNow.indices) {
                                                    val segStart = clipOffsetOf(listNow, index)
                                                    val segEnd = segStart + listNow[index].durationMillis
                                                    val coords = hitBoxCoords.coords
                                                    val rawClickedMs = if (coords != null && coords.isAttached && trackLeftInRoot.isFinite()) {
                                                        val rootX = coords.localToRoot(tapOffset).x
                                                        val contentX = (rootX - trackLeftInRoot + scrollPxState.value).coerceAtLeast(0f)
                                                        TimelineMetrics.timeForX(contentX, currentPxPerSecond).coerceIn(segStart, segEnd)
                                                    } else {
                                                        segStart
                                                    }
                                                    val clickedMs = if (currentIsMagnetActive()) {
                                                        val targets = buildList {
                                                            add(MagnetTarget(currentReadPlayheadMs(), priority = 2, kind = SnapTargetKind.PLAYHEAD))
                                                            for (m in extraSnapMillisState.value) add(MagnetTarget(m, priority = 1, kind = SnapTargetKind.MARKER))
                                                            for (p in danmakuPeakMillisState.value) add(MagnetTarget(p, priority = 0, kind = SnapTargetKind.DANMAKU_PEAK))
                                                        }
                                                        MagnetSnap.snapTargetsDetailed(
                                                            rawClickedMs, targets, currentPxPerSecond,
                                                            thresholdPx = currentSnapThresholdPx, maxThresholdMillis = 450L,
                                                        ).millis.coerceIn(segStart, segEnd)
                                                    } else {
                                                        rawClickedMs
                                                    }
                                                    val splitHandler = currentOnSplitAtMillis
                                                    if (splitHandler != null) {
                                                        splitHandler(clickedMs)
                                                    } else {
                                                        currentOnSeek(clickedMs, false)
                                                        currentOnSplit()
                                                    }
                                                }
                                                return@awaitEachGesture
                                            }
                                            val modHandler = currentOnSelectWithModifiers
                                            if ((lastTapCtrl || lastTapShift) && modHandler != null) {
                                                modHandler(index, lastTapCtrl, lastTapShift)
                                            } else {
                                                modHandler?.invoke(index, false, false) ?: currentOnSelect(index)
                                                val listNow = segmentsState.value
                                                if (index in listNow.indices) {
                                                    val segStart = clipOffsetOf(listNow, index)
                                                    val segEnd = segStart + listNow[index].durationMillis
                                                    val coords = hitBoxCoords.coords
                                                    val clickedMs = if (coords != null && coords.isAttached && trackLeftInRoot.isFinite()) {
                                                        val rootX = coords.localToRoot(tapOffset).x
                                                        val contentX = (rootX - trackLeftInRoot + scrollPxState.value).coerceAtLeast(0f)
                                                        TimelineMetrics.timeForX(contentX, currentPxPerSecond).coerceIn(segStart, segEnd)
                                                    } else {
                                                        segStart
                                                    }
                                                    currentOnSeek(clickedMs, false)
                                                }
                                            }
                                        }
                                    },
                            )
                            }
                        }

                        // 左右裁剪手柄：常驻命中热区（未悬停/未选中时仅隐藏视觉条，锁定或剃刀模式隐藏）
                        if (!isDragged && !mainTrackLocked && toolMode == EditorToolMode.SELECT) {
                            val leftHandle = viewportSlice(hit.leftHandlePx, hit.handleWidthPx)
                            if (leftHandle.widthPx > 0f || isResizingThis) {
                                TrimHandle(
                                    segmentId = segment.id,
                                    index = index,
                                    edge = TrimEdge.LEFT,
                                    widthDp = with(density) { leftHandle.widthPx.toDp() },
                                    pxPerSecond = pxPerSecond,
                                    emphasized = isHoveredOrSelected,
                                    segmentsState = segmentsState,
                                    danmakuPeakMillisState = danmakuPeakMillisState,
                                    extraSnapMillisState = extraSnapMillisState,
                                    snapThresholdPx = currentSnapThresholdPx,
                                    scrollPxState = scrollPxState,
                                    isMagnetActive = currentIsMagnetActive,
                                    readPlayheadMs = currentReadPlayheadMs,
                                    modifier = Modifier
                                        .offset { IntOffset(leftHandle.leftPx.roundToInt(), 0) }
                                        .zIndex(3f),
                                    onResizeStart = {
                                        resizingIndex = index
                                        activeTrimOverlay = ActiveTrimOverlayInfo(segment.id, TrimEdge.LEFT, segment.durationMillis)
                                        onResizeStart()
                                    },
                                    onResize = { delta -> onResize(index, TrimEdge.LEFT, delta) },
                                    onResizeFromOrigin = currentOnResizeFromOrigin?.let { handler ->
                                        { totalDelta -> handler(index, TrimEdge.LEFT, totalDelta) }
                                    },
                                    onResizeEnd = {
                                        resizingIndex = -1
                                        activeTrimOverlay = null
                                        currentOnSnapGuide(null)
                                        currentOnSnapGuideKind(null)
                                        onResizeEnd()
                                    },
                                    onSnapGuide = { ms, kind ->
                                        currentOnSnapGuide(ms)
                                        currentOnSnapGuideKind(kind)
                                    },
                                    onRegisterActiveReeval = currentOnRegisterActiveReeval,
                                    onEdgeDragRootX = currentOnEdgeDragRootX,
                                    onRegisterEdgeReeval = currentOnRegisterEdgeReeval,
                                )
                            }

                            val rightHandle = viewportSlice(hit.rightHandlePx, hit.handleWidthPx)
                            if (rightHandle.widthPx > 0f || isResizingThis) {
                                TrimHandle(
                                    segmentId = segment.id,
                                    index = index,
                                    edge = TrimEdge.RIGHT,
                                    widthDp = with(density) { rightHandle.widthPx.toDp() },
                                    pxPerSecond = pxPerSecond,
                                    emphasized = isHoveredOrSelected,
                                    segmentsState = segmentsState,
                                    danmakuPeakMillisState = danmakuPeakMillisState,
                                    extraSnapMillisState = extraSnapMillisState,
                                    snapThresholdPx = currentSnapThresholdPx,
                                    scrollPxState = scrollPxState,
                                    isMagnetActive = currentIsMagnetActive,
                                    readPlayheadMs = currentReadPlayheadMs,
                                    modifier = Modifier
                                        .offset { IntOffset(rightHandle.leftPx.roundToInt(), 0) }
                                        .zIndex(3f),
                                    onResizeStart = {
                                        resizingIndex = index
                                        activeTrimOverlay = ActiveTrimOverlayInfo(segment.id, TrimEdge.RIGHT, segment.durationMillis)
                                        onResizeStart()
                                    },
                                    onResize = { delta -> onResize(index, TrimEdge.RIGHT, delta) },
                                    onResizeFromOrigin = currentOnResizeFromOrigin?.let { handler ->
                                        { totalDelta -> handler(index, TrimEdge.RIGHT, totalDelta) }
                                    },
                                    onResizeEnd = {
                                        resizingIndex = -1
                                        activeTrimOverlay = null
                                        currentOnSnapGuide(null)
                                        currentOnSnapGuideKind(null)
                                        onResizeEnd()
                                    },
                                    onSnapGuide = { ms, kind ->
                                        currentOnSnapGuide(ms)
                                        currentOnSnapGuideKind(kind)
                                    },
                                    onRegisterActiveReeval = currentOnRegisterActiveReeval,
                                    onEdgeDragRootX = currentOnEdgeDragRootX,
                                    onRegisterEdgeReeval = currentOnRegisterEdgeReeval,
                                )
                            }
                        }
                    }
                }

                // 复合片段折叠块与展开态面包屑顶框渲染
                for ((comp, range) in resolvedCompounds) {
                    val firstSpan = spans.getOrNull(range.first) ?: continue
                    val lastSpan = spans.getOrNull(range.last) ?: continue
                    val groupLeftPx = firstSpan.leftPx
                    val groupWidthPx = (lastSpan.rightPx - firstSpan.leftPx).coerceAtLeast(1f)
                    val fallbackAccent = EditorColors.Accent
                    val compColor = remember(comp.colorHex, fallbackAccent) {
                        val hex = comp.colorHex.removePrefix("#")
                        runCatching { Color(0xFF000000.toInt() or hex.toInt(16)) }.getOrDefault(fallbackAccent)
                    }
                    if (comp.collapsed) {
                        val compIds = comp.segmentIds.toSet()
                        val isCompDragged = draggingGroupIds == compIds && draggingGroupIds.isNotEmpty()
                        val isCompSelected = comp.segmentIds.any { it in selectedIds } || (selectedIndex in range)
                        val compContentLeft = if (isCompDragged) groupLeftPx + dragOffsetPx else groupLeftPx
                        val compSlice = TimelineMetrics.clipBlockVisualSlice(
                            contentLeftPx = compContentLeft,
                            contentWidthPx = groupWidthPx,
                            gapPx = gapPx,
                            viewportStartPx = scrollPx,
                            viewportWidthPx = effectiveViewport,
                        )
                        if (compSlice != null) {
                            key("compound-collapsed-${comp.id}") {
                                val compShape = RoundedCornerShape(
                                    topStart = if (compSlice.showsLeftEdge) 6.dp else 0.dp,
                                    bottomStart = if (compSlice.showsLeftEdge) 6.dp else 0.dp,
                                    topEnd = if (compSlice.showsRightEdge) 6.dp else 0.dp,
                                    bottomEnd = if (compSlice.showsRightEdge) 6.dp else 0.dp,
                                )
                                val compCoords = remember(comp.id) { CoordsHolder() }
                                val compTotalDurMs = remember(segments, range) {
                                    var sum = 0L
                                    for (i in range) sum += segments[i].durationMillis
                                    sum
                                }
                                ContextMenuArea(
                                    items = {
                                        buildList {
                                            currentOnToggleCompoundCollapsed?.let { toggle ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "展开复合片段")) { toggle(comp.id) })
                                            }
                                            currentOnUnpackCompoundClip?.let { unpack ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "解包复合片段 (Ctrl+Shift+G)")) { unpack(comp.id) })
                                            }
                                            currentOnBatchDelete?.let { del ->
                                                add(ContextMenuItem(I18nCatalog.tr(language, "删除复合片段")) {
                                                    currentOnMarqueeSelect?.invoke(compIds, false)
                                                    del()
                                                })
                                            }
                                        }
                                    },
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .offset { IntOffset(compSlice.screenLeftPx.roundToInt(), 0) }
                                            .width(with(density) { compSlice.clippedWidthPx.toDp() })
                                            .fillMaxHeight()
                                            .zIndex(if (isCompDragged) 11f else 4f)
                                            .onGloballyPositioned { compCoords.coords = it }
                                            .clip(compShape)
                                            .background(EditorColors.Raised)
                                            .border(
                                                width = if (isCompSelected || isCompDragged) 1.6.dp else 1.dp,
                                                color = if (isCompSelected || isCompDragged) compColor else compColor.copy(alpha = 0.65f),
                                                shape = compShape,
                                            )
                                            .pointerHoverIcon(
                                                when {
                                                    mainTrackLocked -> PointerIcon.Default
                                                    toolMode == EditorToolMode.RAZOR -> PointerIcon(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR))
                                                    else -> PointerIcon.Hand
                                                },
                                            )
                                            .pointerInput(comp.id, range) {
                                                var lastClickUptime = 0L
                                                awaitEachGesture {
                                                    val down = awaitFirstDown(requireUnconsumed = false)
                                                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                                                    val downCoords = compCoords.coords
                                                    val downRootX = if (downCoords != null && downCoords.isAttached) {
                                                        downCoords.localToRoot(down.position).x
                                                    } else Float.NaN
                                                    val downScrollPx = scrollPxState.value
                                                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                                        if (!currentMainLocked && currentToolMode == EditorToolMode.SELECT) change.consume()
                                                    }
                                                    if (drag == null) {
                                                        val up = currentEvent.changes.firstOrNull { it.id == down.id && !it.pressed } ?: return@awaitEachGesture
                                                        up.consume()
                                                        if (currentToolMode == EditorToolMode.RAZOR && !currentMainLocked) {
                                                            val coords = compCoords.coords
                                                            val cutMs = if (coords != null && coords.isAttached && trackLeftInRoot.isFinite()) {
                                                                val rootX = coords.localToRoot(up.position).x
                                                                val cx = (rootX - trackLeftInRoot + scrollPxState.value).coerceAtLeast(0f)
                                                                TimelineMetrics.timeForX(cx, currentPxPerSecond)
                                                            } else {
                                                                clipOffsetOf(segmentsState.value, range.first)
                                                            }
                                                            currentOnSplitAtMillis?.invoke(cutMs)
                                                        } else {
                                                            val now = up.uptimeMillis
                                                            if (now - lastClickUptime in 1L..340L && currentOnToggleCompoundCollapsed != null) {
                                                                lastClickUptime = 0L
                                                                currentOnToggleCompoundCollapsed?.invoke(comp.id)
                                                            } else {
                                                                lastClickUptime = now
                                                                currentOnMarqueeSelect?.invoke(compIds, false)
                                                                currentOnSelect(range.first)
                                                            }
                                                        }
                                                        return@awaitEachGesture
                                                    }
                                                    if (currentMainLocked || currentToolMode != EditorToolMode.SELECT || currentOnMoveSegmentGroup == null) {
                                                        return@awaitEachGesture
                                                    }
                                                    var totalPx = 0f
                                                    var pointerRootX = downRootX
                                                    draggingIndex = range.first
                                                    draggingGroupIds = compIds
                                                    currentOnInternalDraggingChange(true)
                                                    dragOffsetPx = 0f
                                                    dropSlot = range.first
                                                    dropLineX = groupLeftPx
                                                    try {
                                                        fun updateCompDrag(ch: PointerInputChange, dx: Float) {
                                                            val c = compCoords.coords
                                                            if (downRootX.isFinite() && c != null && c.isAttached) {
                                                                pointerRootX = c.localToRoot(ch.position).x
                                                                totalPx = (pointerRootX - downRootX) + (scrollPxState.value - downScrollPx)
                                                            } else {
                                                                totalPx += dx
                                                            }
                                                            dragOffsetPx = totalPx
                                                            val pointerContentX = if (pointerRootX.isFinite() && trackLeftInRoot.isFinite()) {
                                                                (pointerRootX - trackLeftInRoot + scrollPxState.value).coerceAtLeast(0f)
                                                            } else groupLeftPx + totalPx + groupWidthPx / 2f
                                                            val target = TimelineMetrics.calculateDropTargetByPointerX(
                                                                homeX = currentHomeX,
                                                                widthsPx = currentWidthsPx,
                                                                draggingIndex = range.first,
                                                                pointerContentX = pointerContentX,
                                                                gapPx = 0f,
                                                                insetPx = 0f,
                                                            )
                                                            dropSlot = target.slotIndex
                                                            dropLineX = target.indicatorX
                                                        }
                                                        updateCompDrag(drag, drag.position.x - down.position.x)
                                                        val ok = horizontalDrag(drag.id) { ch ->
                                                            val dx = ch.positionChange().x
                                                            ch.consume()
                                                            updateCompDrag(ch, dx)
                                                        }
                                                        if (ok && dropSlot in segmentsState.value.indices) {
                                                            currentOnMoveSegmentGroup?.invoke(compIds, dropSlot)
                                                        }
                                                    } finally {
                                                        draggingIndex = -1
                                                        draggingGroupIds = emptySet()
                                                        dragOffsetPx = 0f
                                                        dropSlot = -1
                                                        currentOnInternalDraggingChange(false)
                                                    }
                                                }
                                            },
                                    ) {
                                        Column(modifier = Modifier.fillMaxSize()) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .background(compColor),
                                            )
                                            Column(
                                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(EditorDimens.RadiusControl)
                                                            .background(compColor.copy(alpha = 0.22f))
                                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                                    ) {
                                                        Text(
                                                            text = tr("复合 · {0}段", comp.segmentIds.size),
                                                            color = compColor,
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                    Text(
                                                        text = comp.name,
                                                        color = EditorColors.TextPrimary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                Text(
                                                    text = "${formatClock(compTotalDurMs)} · ${tr("双击展开内部编辑")}",
                                                    color = EditorColors.TextTertiary,
                                                    fontSize = 9.5.sp,
                                                    style = TabularNumberStyle,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // 展开态复合片段：顶部细彩条与迷你 [收起] / [解包] 胶囊
                        val bracketSlice = TimelineMetrics.viewportSlice(groupLeftPx, groupWidthPx, scrollPx, effectiveViewport)
                        if (bracketSlice.widthPx > 0f) {
                            key("compound-expanded-${comp.id}") {
                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(bracketSlice.leftPx.roundToInt(), 0) }
                                        .width(with(density) { bracketSlice.widthPx.toDp() })
                                        .height(18.dp)
                                        .zIndex(7f)
                                        .drawBehind {
                                            drawRect(color = compColor, topLeft = Offset.Zero, size = Size(size.width, 2.dp.toPx()))
                                        },
                                ) {
                                    if (bracketSlice.widthPx >= with(density) { 96.dp.toPx() }) {
                                        Row(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(start = 4.dp, top = 2.dp)
                                                .clip(EditorDimens.RadiusControl)
                                                .background(EditorColors.OverlaySurface.copy(alpha = 0.92f))
                                                .border(0.6.dp, compColor.copy(alpha = 0.7f), EditorDimens.RadiusControl)
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Text(comp.name, color = compColor, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            currentOnToggleCompoundCollapsed?.let { toggle ->
                                                Text(
                                                    text = tr("收起"),
                                                    color = EditorColors.TextPrimary,
                                                    fontSize = 9.sp,
                                                    modifier = Modifier
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable { toggle(comp.id) },
                                                )
                                            }
                                            currentOnUnpackCompoundClip?.let { unpack ->
                                                Text(
                                                    text = tr("解包"),
                                                    color = EditorColors.TextSecondary,
                                                    fontSize = 9.sp,
                                                    modifier = Modifier
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable { unpack(comp.id) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 鼠标框选半透明选区叠层
                if (marqueeRect != null) {
                    TimelineMarqueeOverlay(
                        rect = marqueeRect,
                        modifier = Modifier.matchParentSize().zIndex(18f),
                    )
                }

                // 相邻片段接缝转场角标（仅多段、未锁轨、非剃刀模式、非隐藏、未拖拽且两侧宽度充足时显示，zIndex 5f）
                if (onSelectTransition != null && !mainTrackLocked && toolMode != EditorToolMode.RAZOR &&
                    segments.size >= 2 && activeDraggingIndex == -1 && resizingIndex == -1
                ) {
                    val badgeSizeDp = 18.dp
                    val badgeSizePx = with(density) { badgeSizeDp.toPx() }
                    val minNeighborWidthPx = with(density) { 28.dp.toPx() }
                    for (seamIdx in 0 until segments.lastIndex) {
                        val leftSpan = spans.getOrNull(seamIdx) ?: continue
                        val rightSpan = spans.getOrNull(seamIdx + 1) ?: continue
                        if (leftSpan.widthPx < minNeighborWidthPx || rightSpan.widthPx < minNeighborWidthPx) continue
                        val prevSeg = segments[seamIdx]
                        val nextSeg = segments[seamIdx + 1]
                        if (prevSeg.disabled || nextSeg.disabled) continue
                        val screenSeamX = rightSpan.leftPx - scrollPx
                        if (screenSeamX < -badgeSizePx || screenSeamX > effectiveViewport + badgeSizePx) continue
                        val activeTr = effectiveTransitionBetween(prevSeg, nextSeg)
                        val isSelectedSeam = selectedTransitionIndex == seamIdx
                        key("seam-tr-${prevSeg.id}-${nextSeg.id}") {
                            val seamInteraction = remember { MutableInteractionSource() }
                            val seamHovered by seamInteraction.collectIsHoveredAsState()
                            val badgeBg = when {
                                isSelectedSeam -> EditorColors.Accent
                                activeTr != null -> EditorColors.AccentSoft
                                seamHovered -> EditorColors.Hover
                                else -> EditorColors.Raised.copy(alpha = 0.85f)
                            }
                            val badgeBorder = when {
                                isSelectedSeam || activeTr != null -> EditorColors.Accent
                                seamHovered -> EditorColors.TextSecondary
                                else -> EditorColors.Divider
                            }
                            val iconTint = when {
                                isSelectedSeam -> EditorColors.OnAccent
                                activeTr != null -> EditorColors.Accent
                                else -> EditorColors.TextSecondary
                            }
                            AppTooltip(
                                text = activeTr?.let { tr("转场：{0} · {1}s", tr(it.type.label), String.format(Locale.ROOT, "%.1f", it.durationMillis / 1000.0)) }
                                    ?: tr("点击添加片段转场"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .offset { IntOffset((screenSeamX - badgeSizePx / 2f).roundToInt(), 0) }
                                        .size(badgeSizeDp)
                                        .zIndex(5f)
                                        .clip(EditorDimens.RadiusControl)
                                        .background(badgeBg)
                                        .border(if (isSelectedSeam || activeTr != null) 1.dp else 0.7.dp, badgeBorder, EditorDimens.RadiusControl)
                                        .hoverable(seamInteraction)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = seamInteraction,
                                            indication = null,
                                            role = Role.Button,
                                            onClick = { onSelectTransition(seamIdx) },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Canvas(modifier = Modifier.size(10.dp)) {
                                        if (activeTr != null) {
                                            val midY = size.height / 2f
                                            val path = Path().apply {
                                                moveTo(0f, 0f)
                                                lineTo(size.width, size.height)
                                                lineTo(size.width, 0f)
                                                lineTo(0f, size.height)
                                                close()
                                            }
                                            drawPath(path, color = iconTint)
                                            drawLine(iconTint, Offset(size.width / 2f, 0f), Offset(size.width / 2f, midY * 2f), strokeWidth = 1.dp.toPx())
                                        } else {
                                            val c = Offset(size.width / 2f, size.height / 2f)
                                            val arm = size.minDimension * 0.34f
                                            val sw = 1.4.dp.toPx()
                                            drawLine(iconTint, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), strokeWidth = sw, cap = StrokeCap.Round)
                                            drawLine(iconTint, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), strokeWidth = sw, cap = StrokeCap.Round)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 内部拖拽换位插入线（zIndex 15f）
                if (activeDraggingIndex in segments.indices && dropSlot >= 0) {
                    val indicatorScreenX = dropLineX - scrollPx
                    if (indicatorScreenX in -8f..(effectiveViewport + 8f)) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset((indicatorScreenX - 1.5f).roundToInt(), 0) }
                                .width(3.dp)
                                .zIndex(15f)
                                .fillMaxHeight()
                                .background(EditorColors.Accent),
                        )
                    }
                }

                // 拖动边缘裁剪时的实时时长/入出点浮标
                val trimOverlay = activeTrimOverlay
                val trimmedSeg = if (trimOverlay != null && resizingIndex in segments.indices) {
                    segments[resizingIndex].takeIf { it.id == trimOverlay.segmentId }
                } else {
                    null
                }
                if (trimOverlay != null && trimmedSeg != null) {
                    val deltaMs = trimmedSeg.durationMillis - trimOverlay.startDurationMs
                    val deltaSign = if (deltaMs >= 0L) "+" else "-"
                    val deltaSecText = String.format(Locale.ROOT, "%s%.1fs", deltaSign, abs(deltaMs) / 1000.0)
                    val pillText = when (trimmedSeg) {
                        is ClipSegment.Video -> {
                            val srcMs = when {
                                !trimmedSeg.reversed && trimOverlay.edge == TrimEdge.LEFT -> trimmedSeg.inMillis
                                !trimmedSeg.reversed && trimOverlay.edge == TrimEdge.RIGHT -> trimmedSeg.outMillis
                                trimOverlay.edge == TrimEdge.LEFT -> trimmedSeg.outMillis
                                else -> trimmedSeg.inMillis
                            }
                            "${TimelineMetrics.formatSnapGuideTime(srcMs)} ($deltaSecText) · ${TimelineMetrics.formatSnapGuideTime(trimmedSeg.durationMillis)}"
                        }
                        is ClipSegment.Still -> "$deltaSecText · ${TimelineMetrics.formatSnapGuideTime(trimmedSeg.durationMillis)}"
                    }
                    val edgeContentX = if (trimOverlay.edge == TrimEdge.LEFT) homeX[resizingIndex] else homeX[resizingIndex] + widthsPx[resizingIndex]
                    val maxPillX = (effectiveViewport - with(density) { 148.dp.toPx() }).coerceAtLeast(4f)
                    val pillScreenX = (edgeContentX - scrollPx + with(density) { 6.dp.toPx() }).coerceIn(4f, maxPillX)
                    Text(
                        text = pillText,
                        color = EditorColors.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        modifier = Modifier
                            .offset { IntOffset(pillScreenX.roundToInt(), with(density) { 4.dp.roundToPx() }) }
                            .zIndex(18f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(EditorColors.OverlaySurface)
                            .border(0.8.dp, EditorColors.Accent.copy(alpha = 0.75f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // 外部素材库拖入轨道时的未吸附落点插入高亮竖线（已吸附时由外层 zIndex 22f 的 SnapGuideOverlay 渲染，不被播放头遮挡）
        if (draggingIndex < 0 && !externalDropSnapped && (externalDropTimeMs != null || externalDropInsertIndex != null)) {
            val insertContentX = when {
                externalDropTimeMs != null -> TimelineMetrics.xForTime(externalDropTimeMs.coerceAtLeast(0L), pxPerSecond)
                spans.isEmpty() || (externalDropInsertIndex ?: 0) <= 0 -> 0f
                externalDropInsertIndex!! >= spans.size -> spans.last().rightPx
                else -> spans[externalDropInsertIndex].leftPx
            }
            val insertScreenX = insertContentX - scrollPx
            if (insertScreenX in -8f..(effectiveViewport + 8f)) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset((insertScreenX - 1.5f).roundToInt(), 0) }
                        .width(3.dp)
                        .zIndex(16f)
                        .fillMaxHeight()
                        .background(EditorColors.Accent, RoundedCornerShape(1.5.dp)),
                )
            }
        }
    }
}

@Composable
private fun ClipBlock(
    index: Int,
    selected: Boolean,
    width: Dp,
    tilePhasePx: Float,
    showsLeftEdge: Boolean,
    showsRightEdge: Boolean,
    cover: File?,
    coverCache: CoverFrameCache,
    dragging: Boolean,
    reversed: Boolean = false,
    disabled: Boolean = false,
    muted: Boolean = false,
    segment: ClipSegment? = null,
    material: ClipMaterial? = null,
    waveformPeaksByPath: Map<String, WaveformPeaks> = emptyMap(),
    thumbCache: TimelineThumbnailCache? = null,
    screenLeftPx: Float = 0f,
    clippedWidthPx: Float = 0f,
    totalBlockWidthPx: Float = 0f,
    visibleLeftRatio: Float = 0f,
    visibleRightRatio: Float = 1f,
    volume: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val leftRadius = if (showsLeftEdge) 6.dp else 0.dp
    val rightRadius = if (showsRightEdge) 6.dp else 0.dp
    val shape = RoundedCornerShape(
        topStart = leftRadius,
        bottomStart = leftRadius,
        topEnd = rightRadius,
        bottomEnd = rightRadius,
    )
    val stroke = if (selected || dragging) EditorColors.Accent else EditorColors.Divider

    Box(
        modifier = modifier
            .width(width)
            .graphicsLayer {
                alpha = when {
                    dragging && disabled -> 0.55f
                    dragging -> 0.88f
                    disabled -> 0.48f
                    else -> 1f
                }
            }
            .background(EditorColors.Raised, shape)
            .border(
                width = if (dragging || selected) 1.5.dp else 0.75.dp,
                color = stroke,
                shape = shape,
            )
            .clip(shape),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (width >= 56.dp) {
                Row(
                    modifier = Modifier
                        .background(EditorColors.Panel)
                        .fillMaxWidth()
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = tr("第 {0} 段", index + 1),
                        color = if (selected) EditorColors.TextPrimary else EditorColors.TextSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        style = TabularNumberStyle,
                    )
                    if (width >= 82.dp) {
                        val isCurveSpeed = (segment as? ClipSegment.Video)?.speedCurve != null
                        if (disabled) {
                            Text(
                                text = tr("已隐藏"),
                                color = EditorColors.Danger,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        } else if (reversed) {
                            Text(
                                text = tr("倒放"),
                                color = EditorColors.Accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        } else if (isCurveSpeed) {
                            Text(
                                text = tr("曲线变速"),
                                color = EditorColors.Warning,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        } else if (muted) {
                            Text(
                                text = tr("静音"),
                                color = EditorColors.TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                val videoSeg = segment as? ClipSegment.Video
                if (videoSeg != null && material != null && thumbCache != null && clippedWidthPx > 0f) {
                    val fallbackBmp = rememberCoverBitmap(coverCache, video = null, still = cover)
                    val tint = EditorColors.Raised
                    val sepColor = EditorColors.Divider
                    MultiFrameFilmstrip(
                        material = material,
                        thumbCache = thumbCache,
                        fallbackCoverBitmap = fallbackBmp,
                        screenLeftPx = screenLeftPx,
                        clippedWidthPx = clippedWidthPx,
                        tilePhasePx = tilePhasePx,
                        totalBlockWidthPx = totalBlockWidthPx,
                        inMillis = videoSeg.inMillis,
                        outMillis = videoSeg.outMillis,
                        reversed = videoSeg.reversed,
                        tint = tint,
                        sepColor = sepColor,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Filmstrip(
                        cover = cover,
                        tilePhasePx = tilePhasePx,
                        modifier = Modifier.fillMaxSize(),
                        cache = coverCache,
                    )
                }
                if (videoSeg != null && material != null && waveformPeaksByPath.isNotEmpty() && width >= 18.dp) {
                    AudioWaveformOverlay(
                        material = material,
                        peaksByPath = waveformPeaksByPath,
                        inMillis = videoSeg.inMillis,
                        outMillis = videoSeg.outMillis,
                        volume = volume,
                        muted = muted,
                        reversed = videoSeg.reversed,
                        visibleLeftRatio = visibleLeftRatio,
                        visibleRightRatio = visibleRightRatio,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .fillMaxHeight(0.32f)
                            .background(EditorColors.Track.copy(alpha = 0.52f)),
                    )
                }
                val kfTimes = remember(segment) {
                    when (segment) {
                        is ClipSegment.Video -> segment.keyframes.allTimesMillis()
                        is ClipSegment.Still -> segment.keyframes.allTimesMillis()
                        null -> emptyList()
                    }
                }
                if (kfTimes.isNotEmpty() && segment != null && segment.durationMillis > 0L) {
                    val kfColor = EditorColors.Warning
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val r = 2.8.dp.toPx()
                        val cy = size.height - r - 2.dp.toPx()
                        val spanRatio = (visibleRightRatio - visibleLeftRatio).coerceAtLeast(1e-4f)
                        for (tMs in kfTimes) {
                            val norm = (tMs.toFloat() / segment.durationMillis.toFloat()).coerceIn(0f, 1f)
                            if (norm < visibleLeftRatio - 0.02f || norm > visibleRightRatio + 0.02f) continue
                            val cx = ((norm - visibleLeftRatio) / spanRatio) * size.width
                            val dPath = Path().apply {
                                moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
                            }
                            drawPath(dPath, color = kfColor)
                        }
                    }
                }
                if (disabled) {
                    val hatchColor = EditorColors.Seam.copy(alpha = 0.45f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val step = 12.dp.toPx()
                        var x = -size.height
                        while (x < size.width + size.height) {
                            drawLine(
                                color = hatchColor,
                                start = Offset(x, size.height),
                                end = Offset(x + size.height, 0f),
                                strokeWidth = 2.dp.toPx(),
                            )
                            x += step
                        }
                    }
                }
            }
        }
    }
}

/**
 * 视口裁切胶片条：仅绘制当前可见裁片内的瓦片，并用 [tilePhasePx] 锁死内容相位，
 * 滚动超长片段时不漂移、每帧绘制调用固定在十余次以内。
 */
@Composable
private fun Filmstrip(
    cover: File?,
    tilePhasePx: Float,
    modifier: Modifier,
    cache: CoverFrameCache,
) {
    val bitmap = rememberCoverBitmap(cache, video = null, still = cover)
    // 在 Composable 作用域预先读取双主题颜色，避免 DrawScope 访问 @Composable 属性
    val tint = EditorColors.Raised
    val sepColor = EditorColors.Divider

    Canvas(modifier = modifier.clipToBounds()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        if (bitmap != null) {
            val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()
            val tileW = (size.height * aspect).coerceIn(16f, size.height * 2f)
            val dstW = ceil(tileW).toInt().coerceAtLeast(1)
            val dstH = ceil(size.height).toInt().coerceAtLeast(1)
            val phase = ((tilePhasePx % tileW) + tileW) % tileW
            var x = -phase
            while (x < size.width) {
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset(x.roundToInt(), 0),
                    dstSize = IntSize(dstW, dstH),
                )
                x += tileW
            }
        } else {
            val tileW = 28.dp.toPx().coerceAtLeast(8f)
            val gapW = 1.dp.toPx().coerceAtLeast(1f)
            val step = tileW + gapW
            val phase = ((tilePhasePx % step) + step) % step
            var x = -phase
            while (x < size.width) {
                val drawLeft = x.coerceAtLeast(0f)
                val drawRight = minOf(x + tileW, size.width)
                if (drawRight > drawLeft) {
                    drawRect(
                        color = tint,
                        topLeft = Offset(drawLeft, 0f),
                        size = Size(drawRight - drawLeft, size.height),
                    )
                }
                val sepLeft = (x + tileW).coerceAtLeast(0f)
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

@Composable
private fun TrimHandle(
    segmentId: String,
    index: Int,
    edge: TrimEdge,
    modifier: Modifier,
    widthDp: Dp,
    pxPerSecond: Float,
    emphasized: Boolean,
    segmentsState: State<List<ClipSegment>>,
    danmakuPeakMillisState: State<List<Long>>,
    extraSnapMillisState: State<List<Long>> = remember { mutableStateOf(emptyList()) },
    snapThresholdPx: Float = 10f,
    scrollPxState: State<Float>,
    isMagnetActive: () -> Boolean,
    readPlayheadMs: () -> Long,
    onResizeStart: () -> Unit,
    onResize: (Long) -> Unit,
    onResizeFromOrigin: ((Long) -> Unit)?,
    onResizeEnd: () -> Unit,
    onSnapGuide: (Long?, SnapTargetKind?) -> Unit,
    onRegisterActiveReeval: ((() -> Unit)?) -> Unit,
    onEdgeDragRootX: (Float?) -> Unit = {},
    onRegisterEdgeReeval: ((() -> Unit)?) -> Unit = {},
) {
    val currentIsMagnetActive by rememberUpdatedState(isMagnetActive)
    val currentReadPlayheadMs by rememberUpdatedState(readPlayheadMs)
    val currentOnResizeStart by rememberUpdatedState(onResizeStart)
    val currentOnResize by rememberUpdatedState(onResize)
    val currentOnResizeFromOrigin by rememberUpdatedState(onResizeFromOrigin)
    val currentOnResizeEnd by rememberUpdatedState(onResizeEnd)
    val currentOnSnapGuide by rememberUpdatedState(onSnapGuide)
    val currentOnRegisterActiveReeval by rememberUpdatedState(onRegisterActiveReeval)
    val currentOnEdgeDragRootX by rememberUpdatedState(onEdgeDragRootX)
    val currentOnRegisterEdgeReeval by rememberUpdatedState(onRegisterEdgeReeval)

    val hoverInteraction = remember { MutableInteractionSource() }
    val hovered = hoverInteraction.collectIsHoveredAsState().value
    val visibleBar = emphasized || hovered
    val handleBg = animateColorAsState(
        when {
            hovered -> EditorColors.Accent.copy(alpha = 0.24f)
            visibleBar -> EditorColors.ClipStroke.copy(alpha = 0.08f)
            else -> Color.Transparent
        },
    ).value
    val barColor = animateColorAsState(
        when {
            hovered -> EditorColors.Accent
            visibleBar -> EditorColors.ClipStroke.copy(alpha = 0.72f)
            else -> Color.Transparent
        },
    ).value

    val currentIndex by rememberUpdatedState(index)
    val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
    val handleCoords = remember(segmentId, edge) { CoordsHolder() }
    Box(
        modifier = modifier
            .width(widthDp)
            .fillMaxHeight()
            .onGloballyPositioned { handleCoords.coords = it }
            .hoverable(hoverInteraction)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .background(handleBg)
            .pointerInput(segmentId, edge) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val downCoords = handleCoords.coords
                    val downRootX = if (downCoords != null && downCoords.isAttached) {
                        downCoords.localToRoot(down.position).x
                    } else {
                        Float.NaN
                    }
                    val downScrollPx = scrollPxState.value
                    var curRootX = downRootX
                    var totalDragPx = 0.0
                    var hasLeftOrigin = false
                    var startDurationMs = 0L
                    var segmentSpeed = 1f
                    var edgeStartMillis = 0L
                    var startSegmentsSnapshot: List<ClipSegment> = emptyList()
                    var startSelfIndex = currentIndex
                    var lastObservedSegments: List<ClipSegment>? = null
                    var inFlightDelta = 0L
                    var lastDispatchedQuantizedDelta = 0L
                    var lastDispatchedUptime = -1L
                    var lastOriginDeltaDispatched = 0L
                    var lastEventUptime = -1L
                    var resizeStarted = false

                    fun applyTrim(uptimeMs: Long) {
                        if (abs(totalDragPx) > MagnetSnap.ORIGIN_HYSTERESIS_PX) {
                            hasLeftOrigin = true
                        }
                        val livePx = currentPxPerSecond.coerceAtLeast(TimelineMetrics.ABSOLUTE_MIN_PX_PER_SECOND)
                        val rawDeltaMs = (totalDragPx / livePx.toDouble() * 1000.0).roundToLong()
                        val rawEdge = edgeStartMillis + rawDeltaMs
                        var snapped = false
                        val targetEdge = if (currentIsMagnetActive()) {
                            val targets = MagnetSnap.trimTargets(
                                segments = startSegmentsSnapshot,
                                selfIndex = startSelfIndex,
                                playheadMs = currentReadPlayheadMs(),
                                edgeStartMillis = edgeStartMillis,
                                hasLeftOrigin = hasLeftOrigin,
                                danmakuPeaksMs = danmakuPeakMillisState.value,
                                extraTargetsMs = extraSnapMillisState.value,
                            )
                            val snapRes = MagnetSnap.snapTargetsDetailed(
                                edgeMillis = rawEdge,
                                targets = targets,
                                pxPerSecond = livePx,
                                thresholdPx = snapThresholdPx,
                                maxThresholdMillis = 650L,
                                clampNonNegative = false,
                            )
                            snapped = snapRes.snapped
                            currentOnSnapGuide(if (snapRes.snapped) snapRes.millis else null, if (snapRes.snapped) snapRes.kind else null)
                            snapRes.millis
                        } else {
                            currentOnSnapGuide(null, null)
                            rawEdge
                        }

                        val desiredTotalDelta = targetEdge - edgeStartMillis
                        val originHandler = currentOnResizeFromOrigin
                        if (originHandler != null) {
                            // 优先基于起拖快照幂等计算总偏移，彻底消除撞边界后回拉误差与慢放震荡
                            val deltaToDispatch = if (snapped) {
                                desiredTotalDelta
                            } else {
                                MagnetSnap.quantizeTrimTotalDelta(desiredTotalDelta, segmentSpeed)
                            }
                            if (deltaToDispatch != lastOriginDeltaDispatched) {
                                lastOriginDeltaDispatched = deltaToDispatch
                                originHandler(deltaToDispatch)
                            }
                            return
                        }

                        // 兼容未提供 onResizeFromOrigin 的旧调用方
                        val currentList = segmentsState.value
                        if (currentList !== lastObservedSegments) {
                            lastObservedSegments = currentList
                            inFlightDelta = 0L
                        } else if (lastDispatchedUptime >= 0L && uptimeMs >= 0L && (uptimeMs - lastDispatchedUptime) >= 120L) {
                            inFlightDelta = 0L
                        }
                        val currentSeg = currentList.firstOrNull { it.id == segmentId } ?: currentList.getOrNull(currentIndex)
                        val actualApplied = if (currentSeg != null) {
                            MagnetSnap.actualTrimAppliedMillis(startDurationMs, currentSeg.durationMillis, edge)
                        } else {
                            0L
                        }
                        val step = MagnetSnap.resolveTrimResizeStep(
                            desiredTotalDelta = desiredTotalDelta,
                            actualApplied = actualApplied,
                            inFlightDelta = inFlightDelta,
                            speed = segmentSpeed,
                            lastDispatchedQuantizedDelta = lastDispatchedQuantizedDelta,
                        )
                        if (step.deltaToApply != 0L) {
                            currentOnResize(step.deltaToApply)
                            inFlightDelta += step.deltaToApply
                            lastDispatchedUptime = uptimeMs
                            lastDispatchedQuantizedDelta = step.quantizedDesiredDelta
                        } else if (segmentSpeed < 1f && step.quantizedDesiredDelta != lastDispatchedQuantizedDelta) {
                            lastDispatchedQuantizedDelta = step.quantizedDesiredDelta
                        }
                    }

                    try {
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                            change.consume()
                        }
                        if (drag != null) {
                            resizeStarted = true
                            val currentList = segmentsState.value
                            startSegmentsSnapshot = currentList
                            lastObservedSegments = currentList
                            startSelfIndex = currentList.indexOfFirst { it.id == segmentId }.takeIf { it >= 0 } ?: currentIndex
                            val seg = currentList.getOrNull(startSelfIndex)
                            startDurationMs = seg?.durationMillis ?: 0L
                            segmentSpeed = (seg as? ClipSegment.Video)?.speed?.let { sanitizeSpeed(it) } ?: 1f
                            edgeStartMillis = MagnetSnap.edgeMillisOf(currentList, startSelfIndex, edge)
                            currentOnResizeStart()
                            if (curRootX.isFinite()) currentOnEdgeDragRootX(curRootX)
                            val reevalTrim = {
                                if (downRootX.isFinite() && curRootX.isFinite()) {
                                    totalDragPx = (curRootX - downRootX).toDouble() + (scrollPxState.value - downScrollPx).toDouble()
                                }
                                applyTrim(lastEventUptime)
                            }
                            currentOnRegisterActiveReeval(reevalTrim)
                            currentOnRegisterEdgeReeval(reevalTrim)

                            fun updateFromChange(change: PointerInputChange, fallbackDeltaX: Float) {
                                lastEventUptime = change.uptimeMillis
                                val coords = handleCoords.coords
                                if (downRootX.isFinite() && coords != null && coords.isAttached) {
                                    curRootX = coords.localToRoot(change.position).x
                                    totalDragPx = (curRootX - downRootX).toDouble() + (scrollPxState.value - downScrollPx).toDouble()
                                    currentOnEdgeDragRootX(curRootX)
                                } else {
                                    totalDragPx += fallbackDeltaX.toDouble()
                                    if (curRootX.isFinite()) curRootX += fallbackDeltaX
                                }
                                applyTrim(change.uptimeMillis)
                            }

                            updateFromChange(drag, drag.position.x - down.position.x)
                            horizontalDrag(drag.id) { change ->
                                val dx = change.positionChange().x
                                change.consume()
                                updateFromChange(change, dx)
                            }
                        }
                    } finally {
                        if (resizeStarted) {
                            currentOnRegisterActiveReeval(null)
                            currentOnEdgeDragRootX(null)
                            currentOnRegisterEdgeReeval(null)
                            currentOnSnapGuide(null, null)
                            currentOnResizeEnd()
                        }
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .height(20.dp)
                .background(barColor, RoundedCornerShape(1.dp)),
        )
    }
}

/** 播放头手柄宽度（dp）。在独立坐标下保持 14.dp 舒适抓手并严格收束在 24.dp 标尺内，不压住弹幕高能条。 */
private val PLAYHEAD_GRAB_WIDTH = 14.dp
private val PLAYHEAD_LINE_WIDTH = 1.5.dp
private val PLAYHEAD_CAP_WIDTH = 10.dp
private val PLAYHEAD_CAP_HEIGHT = 9.dp
private val PLAYHEAD_RULER_OVERLAP_TOP = 14.dp
internal val TIME_RULER_HEIGHT = 24.dp
internal val PLAYHEAD_CAP_HALO_PAD = 2.dp
internal val PLAYHEAD_OVERLAY_TOP_PADDING = (PLAYHEAD_RULER_OVERLAP_TOP - PLAYHEAD_CAP_HALO_PAD).coerceAtLeast(0.dp)
internal val PLAYHEAD_GRAB_HEIGHT = (TIME_RULER_HEIGHT - PLAYHEAD_OVERLAY_TOP_PADDING).coerceAtLeast(12.dp)
internal val PLAYHEAD_GRAB_BOTTOM_DP: Dp = PLAYHEAD_OVERLAY_TOP_PADDING + PLAYHEAD_GRAB_HEIGHT

@Composable
private fun PlayheadOverlay(
    readPlayheadMs: () -> Long,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    mediaWidthPxState: State<Float>,
    snapGuideTimeMsState: State<Long?>,
    isUserScrubbingState: State<Boolean>,
    onScrubStart: () -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Long) -> Unit,
    onEdgeDragRootX: (Float?) -> Unit = {},
    onRegisterEdgeReeval: ((() -> Unit)?) -> Unit = {},
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnEdgeDragRootX by rememberUpdatedState(onEdgeDragRootX)
    val currentOnRegisterEdgeReeval by rememberUpdatedState(onRegisterEdgeReeval)
    val grabHalf = with(LocalDensity.current) { PLAYHEAD_GRAB_WIDTH.toPx() / 2f }
    val lineHalf = with(LocalDensity.current) { PLAYHEAD_LINE_WIDTH.toPx() / 2f }
    val capHaloPad = PLAYHEAD_CAP_HALO_PAD
    val capCanvasW = PLAYHEAD_CAP_WIDTH + capHaloPad * 2
    val capCanvasH = PLAYHEAD_CAP_HEIGHT + capHaloPad * 2
    val grabHeight = PLAYHEAD_GRAB_HEIGHT
    val overlayTopPadding = PLAYHEAD_OVERLAY_TOP_PADDING
    val capCenterX = with(LocalDensity.current) { capCanvasW.toPx() / 2f }
    val playheadColor = EditorColors.Playhead
    val snapGuideColor = EditorColors.SnapGuide

    Box(
        modifier = modifier
            .zIndex(20f)
            .padding(top = overlayTopPadding)
            .clipToBounds(),
    ) {
        val grabCoords = remember { CoordsHolder() }
        // 透明抓手（14.dp × 红帽高度）：仅覆盖标尺底缘红帽区域，绝不拦截下方弹幕条或裁剪手柄点击
        Box(
            modifier = Modifier
                .offset {
                    val screenX = TimelineMetrics.xForTime(readPlayheadMs(), currentPxPerSecond) - scrollPxState.value
                    IntOffset((screenX - grabHalf).roundToInt(), 0)
                }
                .width(PLAYHEAD_GRAB_WIDTH)
                .height(grabHeight)
                .onGloballyPositioned { grabCoords.coords = it }
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                        val initialContentX = TimelineMetrics.clampPlayheadContentX(
                            TimelineMetrics.xForTime(readPlayheadMs(), currentPxPerSecond),
                            mediaWidthPxState.value,
                        )
                        val initialScrollPx = scrollPxState.value
                        val downCoords = grabCoords.coords
                        val downRootX = if (downCoords != null && downCoords.isAttached) {
                            downCoords.localToRoot(down.position).x
                        } else {
                            Float.NaN
                        }
                        var fallbackContentX = initialContentX
                        var lastRootX = downRootX
                        var scrubStarted = false
                        try {
                            val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            }
                            if (drag != null) {
                                scrubStarted = true
                                currentOnScrubStart()
                                if (lastRootX.isFinite()) currentOnEdgeDragRootX(lastRootX)
                                currentOnRegisterEdgeReeval {
                                    if (lastRootX.isFinite()) {
                                        val deltaRoot = lastRootX - downRootX
                                        val scrollDelta = scrollPxState.value - initialScrollPx
                                        val nextContentX = TimelineMetrics.clampPlayheadContentX(
                                            initialContentX + deltaRoot + scrollDelta,
                                            mediaWidthPxState.value,
                                        )
                                        currentOnSeek(TimelineMetrics.timeForX(nextContentX, currentPxPerSecond))
                                    }
                                }
                                fun seekFromChange(change: PointerInputChange, fallbackDeltaX: Float) {
                                    val coords = grabCoords.coords
                                    val nextContentX = if (downRootX.isFinite() && coords != null && coords.isAttached) {
                                        val curRootX = coords.localToRoot(change.position).x
                                        lastRootX = curRootX
                                        currentOnEdgeDragRootX(curRootX)
                                        val deltaRoot = curRootX - downRootX
                                        val scrollDelta = scrollPxState.value - initialScrollPx
                                        TimelineMetrics.clampPlayheadContentX(
                                            initialContentX + deltaRoot + scrollDelta,
                                            mediaWidthPxState.value,
                                        )
                                    } else {
                                        fallbackContentX = TimelineMetrics.clampPlayheadContentX(
                                            fallbackContentX + fallbackDeltaX,
                                            mediaWidthPxState.value,
                                        )
                                        fallbackContentX
                                    }
                                    currentOnSeek(TimelineMetrics.timeForX(nextContentX, currentPxPerSecond))
                                }
                                seekFromChange(drag, drag.position.x - down.position.x)
                                horizontalDrag(drag.id) { change ->
                                    val dx = change.positionChange().x
                                    change.consume()
                                    seekFromChange(change, dx)
                                }
                            }
                        } finally {
                            if (scrubStarted) {
                                currentOnEdgeDragRootX(null)
                                currentOnRegisterEdgeReeval(null)
                                currentOnScrubEnd()
                            }
                        }
                    }
                },
        )
        // 竖线
        Box(
            modifier = Modifier
                .offset {
                    val screenX = TimelineMetrics.xForTime(readPlayheadMs(), currentPxPerSecond) - scrollPxState.value
                    IntOffset((screenX - lineHalf).roundToInt(), 0)
                }
                .padding(top = capHaloPad)
                .width(PLAYHEAD_LINE_WIDTH)
                .fillMaxHeight()
                .background(playheadColor),
        )
        // 加高顶部红帽（位于标尺下沿，预留上下 2.dp 光晕边距防顶裁切，吸住时同步高亮）
        val capPath = remember { Path() }
        Canvas(
            modifier = Modifier
                .offset {
                    val screenX = TimelineMetrics.xForTime(readPlayheadMs(), currentPxPerSecond) - scrollPxState.value
                    IntOffset((screenX - capCenterX).roundToInt(), 0)
                }
                .size(capCanvasW, capCanvasH),
        ) {
            val padPx = capHaloPad.toPx()
            val w = PLAYHEAD_CAP_WIDTH.toPx()
            val h = PLAYHEAD_CAP_HEIGHT.toPx()
            val left = padPx
            val right = padPx + w
            val top = padPx
            val bottom = top + h
            val cx = padPx + w / 2f
            val shoulderY = top + h * 0.58f
            capPath.reset()
            capPath.moveTo(left + 1.5.dp.toPx(), top)
            capPath.lineTo(right - 1.5.dp.toPx(), top)
            capPath.lineTo(right, top + 1.5.dp.toPx())
            capPath.lineTo(right, shoulderY)
            capPath.lineTo(cx, bottom)
            capPath.lineTo(left, shoulderY)
            capPath.lineTo(left, top + 1.5.dp.toPx())
            capPath.close()
            val guideMs = snapGuideTimeMsState.value
            val isSnapped = guideMs != null &&
                (isUserScrubbingState.value || abs(guideMs - readPlayheadMs()) <= 1L)
            if (isSnapped) {
                drawPath(
                    path = capPath,
                    color = snapGuideColor.copy(alpha = 0.45f),
                    style = Stroke(width = 3.dp.toPx()),
                )
            }
            drawPath(path = capPath, color = playheadColor)
            if (isSnapped) {
                drawPath(
                    path = capPath,
                    color = snapGuideColor,
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }
        }
        // 拖动播放头时跟随显示的精确时间码悬浮胶囊（纯 Canvas 延迟读状态，拖动期零重组）
        val scrubPillBg = EditorColors.Playhead
        val scrubPillFg = EditorColors.Background
        val scrubPillMeasurer = rememberTextMeasurer()
        val scrubPillStyle = remember(scrubPillFg) {
            TextStyle(
                fontFamily = DesktopFontFamily,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = scrubPillFg,
                fontFeatureSettings = "tnum",
            )
        }
        val scrubPillCache = remember(scrubPillMeasurer, scrubPillStyle) {
            object : LinkedHashMap<String, TextLayoutResult>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                    size > 32
            }
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (!isUserScrubbingState.value) return@Canvas
            val pillMs = readPlayheadMs().coerceAtLeast(0L)
            val screenX = TimelineMetrics.xForTime(pillMs, currentPxPerSecond) - scrollPxState.value
            val label = TimelineMetrics.formatPreciseTimecode(pillMs)
            val layout = scrubPillCache[label]
                ?: scrubPillMeasurer.measure(label, scrubPillStyle).also { scrubPillCache[label] = it }
            val padH = 5.dp.toPx()
            val padV = 1.dp.toPx()
            val boxW = layout.size.width + padH * 2f
            val boxH = layout.size.height + padV * 2f
            val leftX = (screenX - boxW * 0.5f).coerceIn(2f, (size.width - boxW - 2f).coerceAtLeast(2f))
            drawRoundRect(
                color = scrubPillBg,
                topLeft = Offset(leftX, 0f),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            drawText(layout, topLeft = Offset(leftX + padH, padV))
        }
    }
}

/** 鼠标悬浮时间标尺时的细弱预览导引线与时间码气泡（纯 Canvas 绘制，移动鼠标零重组）。 */
@Composable
private fun HoverGuideOverlay(
    hoverTimeMsState: State<Long?>,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPxState: State<Float>,
    rulerHeight: Dp,
    suppressedByScrubState: State<Boolean>,
    suppressedByDragState: State<Boolean>,
    toolMode: EditorToolMode = EditorToolMode.SELECT,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val isRazor = toolMode == EditorToolMode.RAZOR
    val lineColor = if (isRazor) EditorColors.Danger.copy(alpha = 0.92f) else EditorColors.RulerHover.copy(alpha = 0.55f)
    val labelBg = EditorColors.OverlaySurface
    val labelFg = if (isRazor) EditorColors.Danger else EditorColors.TextPrimary
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(labelFg) {
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 9.5.sp,
            color = labelFg,
            fontFeatureSettings = "tnum",
        )
    }
    val labelCache = remember(measurer, labelStyle, isRazor, language) {
        object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                size > 64
        }
    }

    Canvas(modifier = modifier.clipToBounds()) {
        if (suppressedByScrubState.value || suppressedByDragState.value) return@Canvas
        val hoverMs = hoverTimeMsState.value ?: return@Canvas
        val screenX = TimelineMetrics.xForTime(hoverMs, pxPerSecond) - scrollPxState.value
        val vp = viewportWidthPxState.value.takeIf { it > 0f } ?: size.width
        if (screenX < -2f || screenX > vp + 2f) return@Canvas

        val rulerPx = rulerHeight.toPx()
        val strokePx = if (isRazor) 1.5.dp.toPx() else 1.dp.toPx()
        drawLine(
            color = lineColor,
            start = Offset(screenX, rulerPx),
            end = Offset(screenX, size.height),
            strokeWidth = strokePx,
        )

        val tc = TimelineMetrics.formatPreciseTimecode(hoverMs)
        val text = if (isRazor) I18nCatalog.format(language, "剪开 {0}", tc) else tc
        val layout = labelCache[text]
            ?: measurer.measure(text, labelStyle).also { labelCache[text] = it }
        val padH = 4.dp.toPx()
        val padV = 1.dp.toPx()
        val boxW = layout.size.width + padH * 2f
        val boxH = layout.size.height + padV * 2f
        val topY = 2.dp.toPx()
        val leftX = if (vp > boxW + 8f) (screenX + 6f).coerceIn(4f, vp - boxW - 4f) else screenX + 6f
        val radius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        drawRoundRect(
            color = labelBg,
            topLeft = Offset(leftX, topY),
            size = Size(boxW, boxH),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = lineColor,
            topLeft = Offset(leftX, topY),
            size = Size(boxW, boxH),
            cornerRadius = radius,
            style = Stroke(width = 0.6.dp.toPx()),
        )
        drawText(layout, topLeft = Offset(leftX + padH, topY + padV))
    }
}

/**
 * 磁吸高亮参考竖线层（`zIndex(22f)` 高于 `PlayheadOverlay` 的 `20f`）：
 * 跨出标尺底缘向下贯穿弹幕条与主轨（4.dp 光晕 + 1.5.dp 亮芯 + 顶部菱形 + 顶端微标）。
 */
@Composable
private fun SnapGuideOverlay(
    guideMsState: State<Long?>,
    guideKindState: State<SnapTargetKind?>? = null,
    pxPerSecond: Float,
    scrollPxState: State<Float>,
    viewportWidthPxState: State<Float>,
    rulerHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val snapColor = EditorColors.SnapGuide
    val labelBg = EditorColors.OverlaySurface
    val outlineColor = EditorColors.Background
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(snapColor) {
        TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = snapColor,
            fontFeatureSettings = "tnum",
        )
    }
    val labelCache = remember(measurer, labelStyle, language) {
        object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                size > 64
        }
    }

    Canvas(modifier = modifier.clipToBounds()) {
        val guideMs = guideMsState.value ?: return@Canvas
        val guideKind = guideKindState?.value
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val guideX = TimelineMetrics.xForTime(guideMs, pxPerSecond) - scrollPxState.value
        val viewportWidthPx = viewportWidthPxState.value
        val effectiveVp = if (viewportWidthPx > 0f) minOf(viewportWidthPx, size.width) else size.width
        if (guideX !in -8f..(effectiveVp + 8f)) return@Canvas

        val rulerBottomPx = rulerHeight.toPx().coerceAtMost(size.height)
        val diamondCenterY = (rulerBottomPx - 5.dp.toPx()).coerceAtLeast(6.dp.toPx())
        val glowWidth = 4.dp.toPx()
        val coreWidth = 1.5.dp.toPx()
        val lineHeight = (size.height - diamondCenterY).coerceAtLeast(0f)

        // 4.dp 半透明光晕竖线
        drawRect(
            color = snapColor.copy(alpha = 0.28f),
            topLeft = Offset(guideX - glowWidth / 2f, diamondCenterY),
            size = Size(glowWidth, lineHeight),
        )
        // 1.5.dp 高对比亮芯竖线
        drawRect(
            color = snapColor,
            topLeft = Offset(guideX - coreWidth / 2f, diamondCenterY),
            size = Size(coreWidth, lineHeight),
        )

        // 顶部小菱形指示
        val r = 4.dp.toPx()
        val diamond = Path().apply {
            moveTo(guideX, diamondCenterY - r)
            lineTo(guideX + r, diamondCenterY)
            lineTo(guideX, diamondCenterY + r)
            lineTo(guideX - r, diamondCenterY)
            close()
        }
        drawPath(path = diamond, color = snapColor)
        drawPath(path = diamond, color = outlineColor.copy(alpha = 0.7f), style = Stroke(width = 1.dp.toPx()))

        // 导引线顶端旁极简时间码小标签（含语义吸附类别，自动防越右边界）
        val timeText = TimelineMetrics.formatSnapGuideTime(guideMs)
        val labelText = if (guideKind != null) {
            I18nCatalog.format(language, "吸附 {0} {1}", I18nCatalog.tr(language, guideKind.labelZh), timeText)
        } else {
            I18nCatalog.format(language, "吸附 {0}", timeText)
        }
        val layout = labelCache[labelText]
            ?: measurer.measure(labelText, labelStyle).also { labelCache[labelText] = it }
        val padX = 5.dp.toPx()
        val padY = 2.dp.toPx()
        val pillW = layout.size.width + padX * 2f
        val pillH = layout.size.height + padY * 2f
        val gap = 6.dp.toPx()
        val margin = 2.dp.toPx()
        val candidateX = if (guideX + gap + pillW <= effectiveVp - margin) {
            guideX + gap
        } else {
            guideX - gap - pillW
        }
        val pillLeft = candidateX.coerceIn(margin, (effectiveVp - pillW - margin).coerceAtLeast(margin))
        val pillTop = 2.dp.toPx()
        val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

        drawRoundRect(
            color = labelBg,
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillW, pillH),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = snapColor.copy(alpha = 0.85f),
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillW, pillH),
            cornerRadius = corner,
            style = Stroke(width = 0.9.dp.toPx()),
        )
        drawText(
            textLayoutResult = layout,
            topLeft = Offset(pillLeft + padX, pillTop + padY),
        )
    }
}

/**
 * 双向绑定的时间线水平滚动条：支持拖动手柄与点击轨道槽快速定位，
 * 在整个内容无需滚动时保留等高浅底槽，避免缩放切换时布局上下跳动。
 */
@Composable
private fun TimelineHorizontalScrollbar(
    scrollPxState: State<Float>,
    contentWidthPx: Float,
    viewportWidthPx: Float,
    onScrollTo: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val maxScroll = contentWidthPx - viewportWidthPx
    if (viewportWidthPx <= 0f || maxScroll <= 0f) {
        Spacer(modifier) // 保留轨道高度，但不绘制或挂载可拖动的滚动条。
        return
    }
    val minThumbPx = with(density) { 36.dp.toPx() }.coerceAtMost(viewportWidthPx)
    val currentMinThumbPx by rememberUpdatedState(minThumbPx)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }

    val currentMaxScroll by rememberUpdatedState(maxScroll)
    val currentContentWidth by rememberUpdatedState(contentWidthPx)
    val currentViewportWidth by rememberUpdatedState(viewportWidthPx)
    val currentOnScrollTo by rememberUpdatedState(onScrollTo)

    val trackColor = if (hovered || dragging) EditorColors.Hover.copy(alpha = 0.25f) else Color.Transparent
    val thumbColor = when {
        dragging -> EditorColors.Accent.copy(alpha = 0.85f)
        hovered -> EditorColors.TextTertiary.copy(alpha = 0.65f)
        else -> EditorColors.TextTertiary.copy(alpha = 0.35f)
    }

    Box(
        modifier = modifier
            .padding(top = 3.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(trackColor)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics {
                horizontalScrollAxisRange = ScrollAxisRange({ scrollPxState.value }, { currentMaxScroll })
                scrollBy { x, _ ->
                    val before = scrollPxState.value
                    val next = (before + x).coerceIn(0f, currentMaxScroll)
                    if (next != before) currentOnScrollTo(next)
                    next != before
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    val maxS = currentMaxScroll
                    if (maxS <= 1f || size.width <= 0) return@awaitEachGesture
                    val trackW = size.width.toFloat()
                    val thumbW = (currentViewportWidth / currentContentWidth * trackW).coerceIn(currentMinThumbPx, trackW)
                    val travel = (trackW - thumbW).coerceAtLeast(1f)
                    val fraction = ((up.position.x - thumbW / 2f) / travel).coerceIn(0f, 1f)
                    currentOnScrollTo(fraction * maxS)
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                    } ?: return@awaitEachGesture
                    dragging = true
                    var startScroll = scrollPxState.value
                    var totalDrag = drag.position.x - down.position.x
                    try {
                        val initMaxS = currentMaxScroll
                        if (initMaxS > 1f && size.width > 0 && totalDrag != 0f) {
                            val trackW = size.width.toFloat()
                            val thumbW = (currentViewportWidth / currentContentWidth * trackW).coerceIn(currentMinThumbPx, trackW)
                            val travel = (trackW - thumbW).coerceAtLeast(1f)
                            val deltaScroll = (totalDrag / travel) * initMaxS
                            currentOnScrollTo((startScroll + deltaScroll).coerceIn(0f, initMaxS))
                        }
                        horizontalDrag(drag.id) { change ->
                            val amount = change.positionChange().x
                            change.consume()
                            val maxS = currentMaxScroll
                            if (maxS <= 1f || size.width <= 0) return@horizontalDrag
                            totalDrag += amount
                            val trackW = size.width.toFloat()
                            val thumbW = (currentViewportWidth / currentContentWidth * trackW).coerceIn(currentMinThumbPx, trackW)
                            val travel = (trackW - thumbW).coerceAtLeast(1f)
                            val deltaScroll = (totalDrag / travel) * maxS
                            currentOnScrollTo((startScroll + deltaScroll).coerceIn(0f, maxS))
                        }
                    } finally {
                        dragging = false
                    }
                }
            },
    ) {
        val thumbW = (viewportWidthPx / contentWidthPx * viewportWidthPx).coerceIn(minThumbPx, viewportWidthPx)
        Box(
            modifier = Modifier
                .offset {
                    val thumbX = (scrollPxState.value / maxScroll).coerceIn(0f, 1f) * (viewportWidthPx - thumbW)
                    IntOffset(thumbX.roundToInt(), 0)
                }
                .width(with(density) { thumbW.toDp() })
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(thumbColor),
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

internal fun PointerEvent.isPrimaryMouseOrTouch(down: PointerInputChange): Boolean =
    down.type != PointerType.Mouse ||
        (!buttons.isSecondaryPressed &&
            !buttons.isTertiaryPressed &&
            (buttons.isPrimaryPressed || !buttons.areAnyPressed))
