package com.liverec.desktop.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipMaterialResolver
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.EditorSubtitleProgress
import com.liverec.desktop.editing.EditorSubtitleScope
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.editing.SpeechCutApplyResult
import com.liverec.desktop.editing.SpeechCutDocument
import com.liverec.desktop.editing.SpeechCutOptions
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS
import com.liverec.desktop.editing.UndoStack
import com.liverec.desktop.editing.appendClipSegment
import com.liverec.desktop.editing.applySpeechCut
import com.liverec.desktop.editing.buildSpeechCutDocument
import com.liverec.desktop.editing.canSplitAt
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.editing.clearProjectSubtitles
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.collectEntryCutRanges
import com.liverec.desktop.editing.collectFillerCutRanges
import com.liverec.desktop.editing.collectSilenceCutRanges
import com.liverec.desktop.editing.deleteSegment
import com.liverec.desktop.editing.importExternalMedia
import com.liverec.desktop.editing.insertAtTime
import com.liverec.desktop.editing.loadProjectSubtitles
import com.liverec.desktop.editing.planExport
import com.liverec.desktop.editing.preserveDeletedSpeechCutEntries
import com.liverec.desktop.editing.projectGiftMarkers
import com.liverec.desktop.editing.projectSliceDanmakuItems
import com.liverec.desktop.editing.projectSubtitlesFile
import com.liverec.desktop.editing.recognizeTimelineSubtitles
import com.liverec.desktop.editing.reorderSegments
import com.liverec.desktop.editing.reprojectTimelineMillisAfterCuts
import com.liverec.desktop.editing.resizeSegment
import com.liverec.desktop.editing.scaledDurationMillis
import com.liverec.desktop.editing.reprojectCuesAfterCuts
import com.liverec.desktop.editing.resolvePlayheadSegment
import com.liverec.desktop.editing.sanitizeSpeed
import com.liverec.desktop.editing.sanitizeVolume
import com.liverec.desktop.editing.saveProjectSubtitles
import com.liverec.desktop.editing.segmentTimelineRangeOf
import com.liverec.desktop.editing.splitSegment
import com.liverec.desktop.editing.splitSegmentsAtSpeechBoundary
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.editing.validateEditorSubtitleConfig
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.sliceCues
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.editing.EditorLeftPanelMode
import com.liverec.desktop.ui.editing.EditorLeftPanelModeSwitch
import com.liverec.desktop.ui.editing.EditorShortcut
import com.liverec.desktop.ui.editing.FRAME_STEP_MILLIS
import com.liverec.desktop.ui.editing.HorizontalSplitter
import com.liverec.desktop.ui.editing.InspectorPanel
import com.liverec.desktop.ui.editing.InspectorTab
import com.liverec.desktop.ui.editing.LARGE_STEP_MILLIS
import com.liverec.desktop.ui.editing.MagnetSnap
import com.liverec.desktop.ui.editing.MagnetTarget
import com.liverec.desktop.ui.editing.MaterialImportProgress
import com.liverec.desktop.ui.editing.MaterialItem
import com.liverec.desktop.ui.editing.MaterialLibraryPanel
import com.liverec.desktop.ui.editing.MaterialTab
import com.liverec.desktop.ui.editing.PreviewPanel
import com.liverec.desktop.ui.editing.PreviewPlayer
import com.liverec.desktop.ui.editing.SUPPORTED_IMAGE_EXTENSIONS
import com.liverec.desktop.ui.editing.SUPPORTED_VIDEO_EXTENSIONS
import com.liverec.desktop.ui.editing.SpeechCutPanel
import com.liverec.desktop.ui.editing.SpeechCutSelectedSegmentInfo
import com.liverec.desktop.ui.editing.TimelineMetrics
import com.liverec.desktop.ui.editing.TimelineView
import com.liverec.desktop.ui.editing.VerticalSplitter
import com.liverec.desktop.ui.editing.addedMaterialIds
import com.liverec.desktop.ui.editing.catalogTabOf
import com.liverec.desktop.ui.editing.clampStageFraction
import com.liverec.desktop.ui.editing.clampThreeColumnWeights
import com.liverec.desktop.ui.editing.deleteUnusedProjectMedia
import com.liverec.desktop.ui.editing.loadProjectMedia
import com.liverec.desktop.ui.editing.loadRecordingMaterials
import com.liverec.desktop.ui.editing.minTimelineHeightDp
import com.liverec.desktop.ui.editing.rememberCoverFrameCache
import com.liverec.desktop.ui.editing.shiftWeights
import com.liverec.desktop.ui.editing.timecode
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 用于在页面离开或切出组合树时兜底落盘，避免阻塞 UI 线程或因作用域取消丢改动。 */
private val editorSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** 剪辑工作台撤销/重做统一快照：同步保留时间线片段、项目字幕 (`editor_subtitles.jsonl`) 与剪口播文档（含已删条目视图）。 */
internal data class EditorUndoSnapshot(
    val project: ClipProject,
    val projectSubtitles: List<SubtitleCue>?,
    val speechCutDoc: SpeechCutDocument?,
    val timelineRevision: Long = 0L,
    val subtitlesTimelineRevision: Long? = timelineRevision.takeIf { projectSubtitles != null },
) {
    val projectSubtitlesStale: Boolean
        get() = projectSubtitles != null && subtitlesTimelineRevision != timelineRevision

    /** 撤销/重做不回退全局版本号，但保留字幕与时间线的版本差，准确还原失效状态。 */
    fun rebasedAt(revision: Long): EditorUndoSnapshot = copy(
        timelineRevision = revision,
        subtitlesTimelineRevision = subtitlesTimelineRevision?.let { it + (revision - timelineRevision) },
    )
}

/** 同一项目共用串行写锁；先在 UI 线程预留版本，迟到的旧保存不可覆盖新状态（包括 null）。 */
internal class EditorSubtitlePersistenceCoordinator(private val projectDir: File) {
    internal data class SaveRequest(val seq: Long, val cues: List<SubtitleCue>?)

    private val mutex = Mutex()
    private val subtitleSaveSeq = AtomicLong()

    fun reserve(cues: List<SubtitleCue>?): SaveRequest =
        SaveRequest(subtitleSaveSeq.incrementAndGet(), cues?.toList())

    suspend fun persist(request: SaveRequest): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (request.seq != subtitleSaveSeq.get()) return@withLock false
            if (request.cues == null) {
                if (!clearProjectSubtitles(projectDir)) {
                    throw IOException("无法清除草稿字幕，请检查文件权限或占用")
                }
            } else {
                saveProjectSubtitles(projectDir, request.cues)
            }
            true
        }
    }
}

private val editorSubtitlePersisters = ConcurrentHashMap<String, EditorSubtitlePersistenceCoordinator>()

internal data class EditorSpeechCutPreparation(
    val result: SpeechCutApplyResult? = null,
    val warning: String? = null,
)

/** 先完成无字幕/失效字幕/清空时间线三项保护，再允许 UI 提交剪口播结果。 */
internal fun prepareEditorSpeechCut(
    segments: List<ClipSegment>,
    cues: List<SubtitleCue>,
    document: SpeechCutDocument,
    cutRanges: List<ClipRange>,
    options: SpeechCutOptions = SpeechCutOptions(),
    projectSubtitlesStale: Boolean = false,
): EditorSpeechCutPreparation {
    if (projectSubtitlesStale) {
        return EditorSpeechCutPreparation(warning = "时间线已手动调整，请重新识别字幕后再剪口播")
    }
    if (document.utterances.isEmpty()) {
        return EditorSpeechCutPreparation(warning = "请先点击上方「识别字幕」识别口播内容")
    }
    val result = applySpeechCut(segments, cues, document, cutRanges, options)
    if (result.segments.isEmpty()) {
        return EditorSpeechCutPreparation(warning = "该操作将清空全部时间线片段，已拦截保护草稿")
    }
    return EditorSpeechCutPreparation(result = result)
}

/** 编辑器的烧录开关仅作显式覆盖；关闭时沿用全局 none/soft/burn，失效字幕绝不导出。 */
internal fun resolveEditorSubtitleExportMode(
    globalMode: String,
    burnSubtitles: Boolean,
    projectSubtitlesStale: Boolean = false,
): String = when {
    projectSubtitlesStale -> "none"
    burnSubtitles -> "burn"
    else -> globalMode
}

/** 仅供导出的临时区间快照，保留倍速/音量/静音；不经过草稿归一化，也不写回项目。 */
internal fun editorExportSegmentsForRange(
    segments: List<ClipSegment>,
    startMs: Long,
    endMs: Long,
): List<ClipSegment> {
    if (endMs <= startMs) return emptyList()
    val result = ArrayList<ClipSegment>()
    var cursor = 0L
    for (segment in segments) {
        val duration = segment.durationMillis
        val segmentStart = cursor
        cursor += duration
        if (segmentStart >= endMs) break
        val localStart = (maxOf(startMs, segmentStart) - segmentStart).coerceAtLeast(0L)
        val localEnd = minOf(endMs, cursor) - segmentStart
        if (localEnd <= localStart) continue
        when (segment) {
            is ClipSegment.Still -> {
                val length = localEnd - localStart
                if (length >= ClipProject.MIN_STILL_MILLIS) {
                    result += segment.copy(durationMillis = length.coerceAtMost(ClipProject.MAX_STILL_MILLIS))
                }
            }
            is ClipSegment.Video -> {
                val outputLength = localEnd - localStart
                if (outputLength < MIN_VIDEO_MILLIS) continue
                val speed = sanitizeSpeed(segment.speed).toDouble()
                val sourceStart = (segment.inMillis + (localStart * speed).roundToLong())
                    .coerceIn(segment.inMillis, segment.outMillis)
                val sourceEnd = if (localEnd == duration) segment.outMillis else {
                    (segment.inMillis + (localEnd * speed).roundToLong()).coerceIn(sourceStart, segment.outMillis)
                }
                val minSourceLength = ceil(MIN_VIDEO_MILLIS.toDouble() * speed).toLong().coerceAtLeast(1L)
                if (sourceEnd - sourceStart >= minSourceLength) {
                    result += segment.copy(range = ClipRange(sourceStart, sourceEnd))
                }
            }
        }
    }
    return result
}

/** 将可能存在已删除中间分段的场次部件合并成若干连续有效区间，避免把空洞带入剪辑轨。 */
internal fun contiguousMaterialRanges(
    parts: List<MaterialPart>,
    gapThresholdMillis: Long = 1_500L,
): List<ClipRange> {
    val valid = parts
        .filter { it.endMillis > it.startMillis && it.endMillis < UNKNOWN_MATERIAL_MILLIS }
        .sortedBy { it.startMillis }
    if (valid.isEmpty()) return emptyList()
    val ranges = ArrayList<ClipRange>()
    var curStart = valid.first().startMillis.coerceAtLeast(0L)
    var curEnd = valid.first().endMillis
    for (i in 1 until valid.size) {
        val next = valid[i]
        if (next.startMillis - curEnd <= gapThresholdMillis) {
            curEnd = maxOf(curEnd, next.endMillis)
        } else {
            if (curEnd > curStart) ranges += ClipRange(curStart, curEnd)
            curStart = next.startMillis.coerceAtLeast(0L)
            curEnd = next.endMillis
        }
    }
    if (curEnd > curStart) ranges += ClipRange(curStart, curEnd)
    return ranges
}

/** 根据指针落点时间计算外部素材在当前轨道中的插槽索引（0..segments.size）。 */
internal fun computeExternalDropSlot(segments: List<ClipSegment>, dropTimeMs: Long): Int {
    if (segments.isEmpty() || dropTimeMs <= 0L) return 0
    var cursor = 0L
    for ((index, seg) in segments.withIndex()) {
        val mid = cursor + seg.durationMillis / 2L
        if (dropTimeMs < mid) return index
        cursor += seg.durationMillis
    }
    return segments.size
}

/** 外部素材拖入主轨的落点解析结果。 */
internal data class ExternalDropPlacement(
    val timeMs: Long,
    val slotIndex: Int,
    val snapped: Boolean,
)

/**
 * 解析外部素材拖入主轨时的最终落点：
 * - 开启磁吸且未按住 `Alt` 临时关闭时，将指针时刻向片段边界（`0L` 及各段边界）与当前 [playheadMs] 磁吸；
 * - 关闭磁吸或按住 `Alt` 时，完全按原始 [rawTimeMs] 插入且不触发吸附。
 */
internal fun resolveExternalDropPlacement(
    segments: List<ClipSegment>,
    rawTimeMs: Long,
    playheadMs: Long,
    pxPerSecond: Float,
    magnetEnabled: Boolean,
    altBypass: Boolean = false,
): ExternalDropPlacement {
    val safeRawTimeMs = rawTimeMs.coerceAtLeast(0L)
    if (!magnetEnabled || altBypass) {
        return ExternalDropPlacement(
            timeMs = safeRawTimeMs,
            slotIndex = computeExternalDropSlot(segments, safeRawTimeMs),
            snapped = false,
        )
    }

    val targets = ArrayList<MagnetTarget>(segments.size + 2)
    val seenMillis = HashSet<Long>(segments.size + 2)
    var cursor = 0L
    if (seenMillis.add(0L)) {
        targets.add(MagnetTarget(0L, priority = 2))
    }
    for (seg in segments) {
        cursor += seg.durationMillis.coerceAtLeast(0L)
        if (seenMillis.add(cursor)) {
            targets.add(MagnetTarget(cursor, priority = 2))
        }
    }
    val safePlayheadMs = playheadMs.coerceAtLeast(0L)
    if (seenMillis.add(safePlayheadMs)) {
        targets.add(MagnetTarget(safePlayheadMs, priority = 2))
    }

    val snap = MagnetSnap.snapTargetsDetailed(
        edgeMillis = safeRawTimeMs,
        targets = targets,
        pxPerSecond = pxPerSecond,
    )
    return ExternalDropPlacement(
        timeMs = snap.millis,
        slotIndex = computeExternalDropSlot(segments, snap.millis),
        snapped = snap.snapped,
    )
}

/**
 * 基于裁剪起拖快照 [snapshotSegments] 与累计净偏移 [totalDeltaMs] 幂等计算第 [index] 段的裁剪结果，
 * 避免撞边界夹断后回拉误裁以及慢放倍速下的累计舍入漂移。
 */
internal fun applyResizeFromOrigin(
    snapshotSegments: List<ClipSegment>,
    index: Int,
    edge: TrimEdge,
    totalDeltaMs: Long,
    maxOutMillisOf: (ClipSegment.Video) -> Long,
): List<ClipSegment>? {
    val target = snapshotSegments.getOrNull(index) ?: return null
    val maxOut = (target as? ClipSegment.Video)?.let(maxOutMillisOf) ?: Long.MAX_VALUE
    val resized = resizeSegment(target, edge, totalDeltaMs, maxOutMillis = maxOut)
    return snapshotSegments.toMutableList().apply {
        set(index, resized)
    }
}

/** 保持三栏总和为 1f 并各自满足当前窗口下的最小安全权重（委托 [com.liverec.desktop.ui.editing.clampThreeColumnWeights]）。 */
internal fun clampThreeColumnWeights(
    material: Float,
    preview: Float,
    inspector: Float,
    minMaterial: Float,
    minPreview: Float,
    minInspector: Float,
): Triple<Float, Float, Float> = com.liverec.desktop.ui.editing.clampThreeColumnWeights(
    material = material,
    preview = preview,
    inspector = inspector,
    minMaterial = minMaterial,
    minPreview = minPreview,
    minInspector = minInspector,
)

/**
 * 工作台根节点快捷键分流器：
 * - 非 `EXIT_TEXT_EDIT` 命令在预览阶段即刻消费；
 * - 文本输入态下的 `Esc` (`EXIT_TEXT_EDIT`) 放行给聚焦输入框先自行处理（改名取消 / 搜索清空），
 *   仅当子树均未消费时才在冒泡阶段触发兜底退出文本编辑。
 */
internal fun Modifier.editorRootKeyShortcuts(
    enabled: Boolean,
    textEditing: Boolean,
    onShortcut: (EditorShortcut) -> Unit,
): Modifier {
    fun resolveKeyDown(event: KeyEvent): EditorShortcut? {
        if (!enabled || event.type != KeyEventType.KeyDown) return null
        return EditorShortcut.resolve(
            key = event.key.toString(),
            ctrl = event.isCtrlPressed,
            shift = event.isShiftPressed,
            textEditing = textEditing,
            alt = event.isAltPressed,
        )
    }
    return this
        .onPreviewKeyEvent { event ->
            val shortcut = resolveKeyDown(event) ?: return@onPreviewKeyEvent false
            if (shortcut == EditorShortcut.EXIT_TEXT_EDIT) return@onPreviewKeyEvent false
            onShortcut(shortcut)
            true
        }
        .onKeyEvent { event ->
            val shortcut = resolveKeyDown(event)
            if (shortcut == EditorShortcut.EXIT_TEXT_EDIT) {
                onShortcut(shortcut)
                true
            } else {
                false
            }
        }
}

/** 用顶栏和横幅下面的实际约束分栏。空间不足时给两个面板有限高度，整体滚动。 */
@Composable
internal fun ClipEditorSplitLayout(
    hasDanmaku: Boolean,
    modifier: Modifier = Modifier,
    hasGiftMarkers: Boolean = false,
    stage: @Composable (Modifier) -> Unit,
    timeline: @Composable (Modifier) -> Unit,
) {
    var preferredFraction by remember { mutableFloatStateOf(0.60f) }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val dividerHeight = 8.dp
    val minStageHeight = 160.dp
    val minTimelineHeight = (minTimelineHeightDp(hasDanmaku || hasGiftMarkers) + if (hasGiftMarkers) 28f else 0f).dp
    BoxWithConstraints(modifier.fillMaxSize()) {
        val netHeightPx = (constraints.maxHeight - with(density) { dividerHeight.roundToPx() }).toFloat()
        val minTimelinePx = with(density) { minTimelineHeight.roundToPx().toFloat() }
        val minStagePx = with(density) { minStageHeight.roundToPx().toFloat() }
        val compact = netHeightPx < minStagePx + minTimelinePx
        fun stageWeight(requested: Float) =
            clampStageFraction(requested, netHeightPx, minTimelinePx).coerceAtLeast(minStagePx / netHeightPx)
        val fraction = if (compact) null else stageWeight(preferredFraction)
        Column(Modifier.fillMaxSize().then(if (compact) Modifier.verticalScroll(scroll) else Modifier)) {
            stage(if (fraction == null) Modifier.height(minStageHeight) else Modifier.weight(fraction))
            if (fraction == null) {
                Spacer(Modifier.height(dividerHeight))
            } else {
                HorizontalSplitter(
                    onDelta = { dy -> preferredFraction = stageWeight(stageWeight(preferredFraction) + dy / netHeightPx) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
            timeline(if (fraction == null) Modifier.height(minTimelineHeight) else Modifier.weight(1f - fraction))
        }
        if (compact) {
            AppVerticalScrollbar(scrollState = scroll, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

/**
 * 剪辑工作台（剪映式三栏 + 通栏虚拟化时间线布局）。
 *
 * - 深/浅双主题由 [EditorTheme] 自动跟随主应用主题，右键菜单同步适配；
 * - 字幕样式侧边浮层锚定在顶栏下方，绝不遮盖窗口控制按钮或导出按钮；
 * - 外部文件拖入窗口时直接批量导入当前草稿素材库，不再误触发全局播放器。
 */
@Composable
fun ClipEditorScreen(
    projectId: String,
    onBack: () -> Unit,
    onNavigateToExports: () -> Unit = {},
    onRegisterDropHandler: (((List<File>) -> Unit)?) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val activeProjectId by rememberUpdatedState(projectId)
    val config by MonitorHost.config.collectAsState()
    val ffmpegPath = remember(config.ffmpegPath) {
        FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
    }
    val store = remember { EditingStorage.projects() }
    val projectDir = remember(projectId) { EditingStorage.projectDir(projectId) }
    val subtitlePersister = remember(projectDir) {
        editorSubtitlePersisters.computeIfAbsent(projectDir.absolutePath) {
            EditorSubtitlePersistenceCoordinator(projectDir)
        }
    }
    val resolver = remember(projectDir, ffmpegPath) {
        ClipMaterialResolver(RecordingStorage.root(), projectDir) { ffmpegPath }
    }
    val coverCache = rememberCoverFrameCache(File(projectDir, ".cache/covers"))
    val previewPlayer = remember(projectId, ffmpegPath) { PreviewPlayer(ffmpegPath) }
    val previewPlaying by previewPlayer.playing.collectAsState()

    var project by remember(projectId) { mutableStateOf<ClipProject?>(null) }
    var timelineRevision by remember(projectId) { mutableLongStateOf(0L) }
    var subtitlesTimelineRevision by remember(projectId) { mutableStateOf<Long?>(null) }
    var loading by remember(projectId) { mutableStateOf(true) }
    var selectedIndex by remember(projectId) { mutableIntStateOf(0) }
    var playheadMs by remember(projectId) { mutableLongStateOf(0L) }
    var pxPerSecond by remember(projectId) { mutableFloatStateOf(TimelineMetrics.DEFAULT_PX_PER_SECOND) }
    var magnetEnabled by remember { mutableStateOf(true) }
    var altPressed by remember(projectId) { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (!windowFocused) altPressed = false
    }
    var exportOptions by remember(projectId) { mutableStateOf(ClipExportOptions(burnGiftBanners = false)) }
    val burnDanmaku = exportOptions.burnDanmaku
    var burnSubtitles by remember(projectId) { mutableStateOf(config.subtitleExportMode == "burn") }
    var activeInspectorTab by remember(projectId) { mutableStateOf(InspectorTab.CLIP) }
    var markInMs by remember(projectId) { mutableStateOf<Long?>(null) }
    var markOutMs by remember(projectId) { mutableStateOf<Long?>(null) }
    var exportMarkedRangeOnly by remember(projectId) { mutableStateOf(false) }
    var showDanmaku by remember(projectId) { mutableStateOf(true) }
    var danmakuPopoverOpen by remember(projectId) { mutableStateOf(false) }
    var leftPanelMode by remember(projectId) { mutableStateOf(EditorLeftPanelMode.MATERIALS) }
    var speechCutOptions by remember(projectId) { mutableStateOf(SpeechCutOptions()) }
    var projectSubtitles by remember(projectId) { mutableStateOf<List<SubtitleCue>?>(null) }
    val projectSubtitlesStale by remember(projectId) {
        derivedStateOf { projectSubtitles != null && subtitlesTimelineRevision != timelineRevision }
    }
    var mappedSessionSubtitles by remember(projectId) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var speechCutDoc by remember(projectId) { mutableStateOf<SpeechCutDocument?>(null) }
    var subtitleProgress by remember(projectId) { mutableStateOf<EditorSubtitleProgress?>(null) }
    var subtitleRecognitionError by remember(projectId) { mutableStateOf<String?>(null) }
    var activeSubtitleJob by remember(projectId) { mutableStateOf<Job?>(null) }
    var subtitleRecognitionSeq by remember(projectId) { mutableLongStateOf(0L) }
    var topBarRecognizeMenuExpanded by remember(projectId) { mutableStateOf(false) }
    var planningExport by remember(projectId) { mutableStateOf(false) }
    var feedback by remember(projectId) { mutableStateOf<FeedbackMessage?>(null) }
    val showFeedback by rememberUpdatedState<(FeedbackMessage) -> Unit>({ feedback = it })
    var dirty by remember(projectId) { mutableStateOf(false) }
    var saveFailed by remember(projectId) { mutableStateOf(false) }
    var trackScrollPx by remember(projectId) { mutableFloatStateOf(0f) }
    var sourceMaxDurations by remember(projectId) { mutableStateOf<Map<ClipSource, Long>>(emptyMap()) }
    var subtitleAdjusting by remember(projectId) { mutableStateOf(false) }
    var draftSubtitleStyle by remember(projectId) {
        mutableStateOf<com.liverec.desktop.data.SubtitleStyleConfig?>(null)
    }
    val activeSubtitleStyle = remember(draftSubtitleStyle, config.subtitleStyle) {
        (draftSubtitleStyle ?: config.subtitleStyle).sanitized()
    }
    val activeSubtitles = remember(projectSubtitles, mappedSessionSubtitles) {
        projectSubtitles ?: mappedSessionSubtitles
    }
    val subtitleStyleDirty = draftSubtitleStyle != null && activeSubtitleStyle != config.subtitleStyle.sanitized()
    val effectiveSubtitleAdjusting = subtitleAdjusting || activeInspectorTab == InspectorTab.OVERLAY
    val focusManager = LocalFocusManager.current
    val parentWindow = LocalWindowDragScope.current?.window

    var materials by remember(projectId) { mutableStateOf<List<MaterialItem>>(emptyList()) }
    var materialsLoading by remember(projectId) { mutableStateOf(true) }
    var mediaVersion by remember(projectId) { mutableIntStateOf(0) }
    var materialTab by remember(projectId) { mutableStateOf(MaterialTab.RECORDING) }
    var busyMaterialIds by remember(projectId) { mutableStateOf<Set<String>>(emptySet()) }
    var importProgress by remember(projectId) { mutableStateOf<MaterialImportProgress?>(null) }
    var activeImportJob by remember(projectId) { mutableStateOf<Job?>(null) }

    var renamingTitle by remember(projectId) { mutableStateOf(false) }

    // 按 segment.id 增量维护封面映射与签名，避免拖拽或改属性时整轨闪白
    var segmentCovers by remember(projectId) { mutableStateOf<Map<String, File>>(emptyMap()) }
    val coverSignatures = remember(projectId) { mutableMapOf<String, String>() }
    var danmakuTimestamps by remember(projectId) { mutableStateOf<List<Long>>(emptyList()) }
    var previewDanmakuItems by remember(projectId) { mutableStateOf<List<DanmakuItem>>(emptyList()) }
    var rawSessionDanmakuCount by remember(projectId) { mutableIntStateOf(0) }
    var previewDanmakuEmotes by remember(projectId) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var giftMarkers by remember(projectId) { mutableStateOf<List<GiftHighlightMarker>>(emptyList()) }

    var trackBounds by remember { mutableStateOf<Rect?>(null) }
    var dragGhost by remember { mutableStateOf<Pair<MaterialItem, Offset>?>(null) }
    var editorRootOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val splitterThicknessPx = with(density) { 8.dp.toPx() }
    val fitRightMarginPx = with(density) { TimelineMetrics.FIT_RIGHT_MARGIN_DP.dp.toPx() }

    // 上半工作台三栏权重
    var materialWeight by remember { mutableFloatStateOf(0.22f) }
    var previewWeight by remember { mutableFloatStateOf(0.54f) }
    var inspectorWeight by remember { mutableFloatStateOf(0.24f) }

    var upperRowWidthPx by remember { mutableFloatStateOf(1160f) }
    var timelineViewportPx by remember { mutableFloatStateOf(0f) }

    val safeUpperWidthPx = (upperRowWidthPx - splitterThicknessPx * 2f).coerceAtLeast(1f)
    val minMaterialWeight = (with(density) { 200.dp.toPx() } / safeUpperWidthPx).coerceIn(0.18f, 0.30f)
    val minPreviewWeight = (with(density) { 300.dp.toPx() } / safeUpperWidthPx).coerceIn(0.28f, 0.56f)
    val minInspectorWeight = (with(density) { 200.dp.toPx() } / safeUpperWidthPx).coerceIn(0.18f, 0.30f)
    LaunchedEffect(minMaterialWeight, minPreviewWeight, minInspectorWeight) {
        val (m, p, i) = clampThreeColumnWeights(
            material = materialWeight,
            preview = previewWeight,
            inspector = inspectorWeight,
            minMaterial = minMaterialWeight,
            minPreview = minPreviewWeight,
            minInspector = minInspectorWeight,
        )
        materialWeight = m
        previewWeight = p
        inspectorWeight = i
    }

    val undo = remember(projectId) { UndoStack<EditorUndoSnapshot>(capacity = 30) }
    var resizeSnapshot by remember(projectId) { mutableStateOf<EditorUndoSnapshot?>(null) }

    // 编辑器根节点焦点与多输入框编辑态（用 Set 隔离多个输入源，避免焦点交接竞争）
    val editorFocus = remember { FocusRequester() }
    var activeTextEditors by remember(projectId) { mutableStateOf<Set<String>>(emptySet()) }
    val textEditing = activeTextEditors.isNotEmpty()
    fun setTextEditing(source: String, editing: Boolean) {
        activeTextEditors = if (editing) activeTextEditors + source else activeTextEditors - source
    }
    LaunchedEffect(projectId, loading) {
        if (!loading && project != null) runCatching { editorFocus.requestFocus() }
    }

    val jobs by EditingExportController.jobs.collectAsState()
    val job = latestExportJobFor(jobs, projectId)

    fun undoSnapshot(currentProject: ClipProject): EditorUndoSnapshot = EditorUndoSnapshot(
        currentProject, projectSubtitles, speechCutDoc, timelineRevision, subtitlesTimelineRevision,
    )

    // 所有时间线入口（含拖拽、Undo/Redo）统一在此递增，不能用回退版本号恢复历史状态。
    fun setTimelineProject(next: ClipProject?) {
        if (project?.segments != next?.segments) {
            timelineRevision++
            // 礼物区间属于当时的时间轴快照，改片段/倍速或撤销重做后必须重新选取。
            exportMarkedRangeOnly = false
            markInMs = null
            markOutMs = null
        }
        project = next
    }

    LaunchedEffect(projectId) {
        val (loaded, loadedSubtitles) = withContext(Dispatchers.IO) {
            val proj = store.read(projectId)
            val subFile = projectSubtitlesFile(projectDir)
            val cues = if (subFile.isFile) loadProjectSubtitles(projectDir) else null
            proj to cues
        }
        setTimelineProject(loaded)
        projectSubtitles = loadedSubtitles
        subtitlesTimelineRevision = loadedSubtitles?.let { timelineRevision }
        speechCutDoc = null
        loading = false
        selectedIndex = 0
    }

    LaunchedEffect(mediaVersion, projectDir) {
        materialsLoading = true
        materials = withContext(Dispatchers.IO) {
            loadRecordingMaterials(RecordingStorage.root()) + loadProjectMedia(projectDir)
        }
        materialsLoading = false
    }

    // 改动后 500ms 防抖落盘
    LaunchedEffect(dirty, project) {
        if (!dirty) return@LaunchedEffect
        val snapshot = project ?: return@LaunchedEffect
        val version = store.reserveWrite(projectId) ?: return@LaunchedEffect
        delay(500)
        val result = withContext(Dispatchers.IO) {
            store.writeReserved(projectId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()), version)
        }
        when (result) {
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.WRITTEN -> {
                dirty = false
                saveFailed = false
            }
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.SKIPPED_STALE -> Unit
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED -> {
                saveFailed = true
            }
        }
    }

    val latestProject by rememberUpdatedState(project)
    val latestDirty by rememberUpdatedState(dirty)

    fun saveNow(showToast: Boolean) {
        val snapshot = latestProject ?: return
        val version = store.reserveWrite(projectId) ?: return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.writeReserved(projectId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()), version)
            }
            when (result) {
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.WRITTEN -> {
                    dirty = false
                    saveFailed = false
                    if (showToast) feedback = FeedbackMessage(DesktopFeedbackTone.Success, "草稿已保存")
                }
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.SKIPPED_STALE -> Unit
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED -> {
                    saveFailed = true
                    if (showToast) feedback = FeedbackMessage(DesktopFeedbackTone.Error, "保存失败，请检查磁盘空间或文件权限")
                }
            }
        }
    }

    fun flushIfDirty() {
        if (!latestDirty) return
        val snapshot = latestProject ?: return
        val version = store.reserveWrite(projectId) ?: return
        dirty = false
        val targetId = projectId
        editorSaveScope.launch {
            val result = store.writeReserved(targetId, snapshot.copy(updatedAtMillis = System.currentTimeMillis()), version)
            if (result == com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED) {
                saveFailed = true
            }
        }
    }

    fun persistProjectSubtitlesAsync(cues: List<SubtitleCue>?) {
        val request = subtitlePersister.reserve(cues)
        val savedProjectId = projectId
        editorSaveScope.launch {
            try {
                subtitlePersister.persist(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("ClipEditorScreen", "草稿字幕保存失败：${e.message}", e)
                withContext(Dispatchers.Main) {
                    if (activeProjectId == savedProjectId) {
                        showFeedback(FeedbackMessage(DesktopFeedbackTone.Warning, "草稿字幕保存失败：${e.message ?: "请检查磁盘空间或文件权限"}"))
                    }
                }
            }
        }
    }

    DisposableEffect(projectId) {
        onDispose {
            activeImportJob?.cancel()
            activeSubtitleJob?.cancel()
            flushIfDirty()
        }
    }

    DisposableEffect(previewPlayer) {
        onDispose { previewPlayer.release() }
    }

    fun mutate(transform: (ClipProject) -> ClipProject) {
        val current = project ?: return
        val next = transform(current)
        if (next.segments == current.segments && next.name == current.name) return
        undo.push(undoSnapshot(current))
        resizeSnapshot = null
        val stamped = next.copy(updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        speechCutDoc = null
        dirty = true
        selectedIndex = selectedIndex.coerceIn(0, (stamped.segments.size - 1).coerceAtLeast(0))
        playheadMs = playheadMs.coerceIn(0L, stamped.durationMillis)
    }

    fun renameProjectInline(newRawName: String) {
        val current = project ?: return
        val cleaned = cleanProjectName(newRawName).ifBlank { current.name }
        if (cleaned == current.name) return
        setTimelineProject(current.copy(name = cleaned, updatedAtMillis = System.currentTimeMillis()))
        dirty = true
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已重命名为「$cleaned」")
    }

    fun recognizeSubtitles(
        targetScope: EditorSubtitleScope,
        forceReRecognize: Boolean,
    ) {
        val currentProj = project ?: return
        if (currentProj.segments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "请先向时间线添加视频素材后再识别字幕")
            return
        }
        if (activeSubtitleJob?.isActive == true) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "正在识别字幕，请等待完成或先点击取消")
            return
        }
        if (resizeSnapshot != null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "请先结束时间线裁剪，再识别字幕")
            return
        }
        val recordingsRoot = RecordingStorage.root()
        if (forceReRecognize) {
            val checkErr = runCatching { validateEditorSubtitleConfig(config, recordingsRoot) }.exceptionOrNull()
            if (checkErr != null) {
                val msg = checkErr.message ?: "内置字幕模块尚未就绪"
                subtitleRecognitionError = msg
                leftPanelMode = EditorLeftPanelMode.SPEECH_CUT
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "$msg（请前往「设置 → 语音字幕」完成配置）")
                return
            }
        }
        subtitleRecognitionError = null
        leftPanelMode = EditorLeftPanelMode.SPEECH_CUT
        val capturedProjectId = projectId
        val capturedRevision = timelineRevision
        val capturedSubtitlesRevision = subtitlesTimelineRevision
        val capturedSubtitlesStale = projectSubtitlesStale
        val effectiveSubtitles = (projectSubtitles ?: mappedSessionSubtitles).toList()
        val requestSeq = ++subtitleRecognitionSeq
        subtitleProgress = EditorSubtitleProgress("规划时间线", 0, 0, 0f, "正在分析时间线视频切片…")
        activeSubtitleJob = scope.launch {
            fun isCurrentRequest(): Boolean =
                activeProjectId == capturedProjectId && subtitleRecognitionSeq == requestSeq

            try {
                val result = recognizeTimelineSubtitles(
                    project = currentProj,
                    projectDir = projectDir,
                    recordingsRoot = recordingsRoot,
                    config = config,
                    scope = targetScope,
                    forceReRecognize = forceReRecognize,
                    materialOf = { source -> resolver.resolve(source) },
                    onProgress = { progress ->
                        if (isCurrentRequest() && timelineRevision == capturedRevision) subtitleProgress = progress
                    },
                    persistToDisk = false,
                    baseCues = effectiveSubtitles,
                )
                if (!isActive || activeProjectId != capturedProjectId || timelineRevision != capturedRevision ||
                    subtitleRecognitionSeq != requestSeq
                ) {
                    showFeedback(FeedbackMessage(DesktopFeedbackTone.Warning, "识别期间已切换项目或调整时间线，结果已丢弃，请重新识别"))
                    return@launch
                }
                val commitProject = project ?: return@launch
                // 失效字幕做局部重识或部分失败时，未替换的旧时间戳仍然无效，不能冒充全量更新。
                val allOldCuesReplaced = effectiveSubtitles.all { cue ->
                    result.replacedRanges.any { it.startMillis <= cue.startMillis && it.endMillis >= cue.endMillis }
                }
                val subtitlesSynchronized = !capturedSubtitlesStale ||
                    (targetScope == EditorSubtitleScope.All && result.allSlicesSucceeded && allOldCuesReplaced)
                undo.push(undoSnapshot(commitProject))
                projectSubtitles = result.cues
                subtitlesTimelineRevision = if (subtitlesSynchronized) capturedRevision else capturedSubtitlesRevision
                speechCutDoc = null
                subtitleRecognitionError = null
                persistProjectSubtitlesAsync(result.cues)
                val summary = buildString {
                    append("字幕识别完成，共 ${result.cues.size} 条")
                    if (result.newlyRecognizedCount > 0 || result.reusedSessionCount > 0) {
                        append("（新识别 ${result.newlyRecognizedCount} · 复用 ${result.reusedSessionCount}）")
                    }
                    if (result.warnings.isNotEmpty()) {
                        append("；")
                        append(result.warnings.first())
                    }
                    if (!subtitlesSynchronized) append("；仍有失效区间，请重新识别全部字幕")
                }
                feedback = FeedbackMessage(
                    when {
                        !subtitlesSynchronized || result.warnings.isNotEmpty() -> DesktopFeedbackTone.Warning
                        result.cues.isNotEmpty() -> DesktopFeedbackTone.Success
                        else -> DesktopFeedbackTone.Info
                    },
                    summary,
                )
            } catch (e: CancellationException) {
                if (subtitleRecognitionSeq == requestSeq) {
                    val message = if (activeProjectId == capturedProjectId) "已取消字幕识别" else "已切换项目，本次字幕识别结果未提交"
                    showFeedback(FeedbackMessage(DesktopFeedbackTone.Info, message))
                }
                throw e
            } catch (e: IllegalStateException) {
                if (isCurrentRequest()) {
                    val msg = e.message ?: "内置字幕模块尚未就绪"
                    subtitleRecognitionError = msg
                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "$msg（请前往「设置 → 语音字幕」完成配置）")
                }
            } catch (e: Exception) {
                if (isCurrentRequest()) {
                    val msg = e.message ?: "字幕识别异常"
                    subtitleRecognitionError = msg
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, "字幕识别失败：$msg")
                }
            } finally {
                if (isCurrentRequest()) {
                    subtitleProgress = null
                    activeSubtitleJob = null
                }
            }
        }
    }

    fun exportNow() {
        val current = project ?: return
        if (planningExport || job?.phase == ExportPhase.RUNNING) return

        val inMs = markInMs
        val outMs = markOutMs
        if (exportMarkedRangeOnly && (inMs == null || outMs == null || outMs <= inMs)) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "导出区间无效，请重新设置入点和出点")
            return
        }
        val exportSegments = if (exportMarkedRangeOnly) {
            editorExportSegmentsForRange(current.segments, inMs!!, outMs!!)
        } else {
            current.segments.toList()
        }
        if (exportSegments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "标记区间内没有可导出的片段")
            return
        }

        // 区间导出只规划临时片段副本；不替换、不落盘 current/project 草稿。
        val exportProject = current.copy(segments = exportSegments)
        val configuredSubtitleMode = exportOptions.subtitleMode?.trim()?.takeIf { it.isNotEmpty() }
        val effectiveSubMode = if (projectSubtitlesStale) {
            "none"
        } else {
            configuredSubtitleMode ?: resolveEditorSubtitleExportMode(
                globalMode = config.subtitleExportMode,
                burnSubtitles = burnSubtitles,
                projectSubtitlesStale = false,
            )
        }
        val subtitlesSnapshot = if (projectSubtitlesStale) {
            emptyList()
        } else if (exportMarkedRangeOnly) {
            sliceCues(activeSubtitles, inMs!!, outMs!!)
        } else {
            activeSubtitles.toList()
        }
        val hasExplicitSubtitles = !projectSubtitlesStale &&
            (projectSubtitles != null || burnSubtitles || effectiveSubMode == "burn")
        val styleSnapshot = config.danmakuStyle.sanitized()
        val filterSnapshot = config.danmakuFilter.sanitized()
        val optionsSnapshot = exportOptions.copy(
            subtitleMode = effectiveSubMode,
            subtitleStyle = exportOptions.subtitleStyle ?: activeSubtitleStyle.takeIf { subtitleStyleDirty },
        )
        val explicitSubtitleSnapshot = if (hasExplicitSubtitles) subtitlesSnapshot else null
        val selectedDanmakuStyle = styleSnapshot
        val selectedDanmakuFilter = filterSnapshot

        planningExport = true
        scope.launch {
            try {
                val plan = withContext(Dispatchers.IO) {
                    planExport(exportProject) { source -> resolver.resolve(source) }
                }
                if (plan !is ExportPlan.Ready) {
                    val reason = (plan as ExportPlan.Blocked).problems.joinToString("；")
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, reason)
                    return@launch
                }
                val id = EditingExportController.start(
                    projectId = projectId,
                    projectName = current.name,
                    plan = plan,
                    filmsDir = ExportLibrary.root(),
                    options = optionsSnapshot,
                    segmentsForDanmaku = exportSegments,
                    burnDanmaku = optionsSnapshot.burnDanmaku,
                    danmakuStyle = selectedDanmakuStyle,
                    danmakuFilter = selectedDanmakuFilter,
                    subtitleModeOverride = effectiveSubMode,
                    explicitSubtitles = explicitSubtitleSnapshot,
                )
                if (id == null) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, "这份剪辑暂时无法导出，请检查素材状态")
                } else if (plan.notes.isNotEmpty()) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, plan.notes.joinToString("；"))
                }
            } finally {
                planningExport = false
            }
        }
    }

    /** 构造素材切片列表。录播场次含已删中间分段时自动按连续 MaterialPart 拆成多段。 */
    suspend fun segmentsFor(item: MaterialItem): List<ClipSegment> {
        if (item.tab == MaterialTab.IMAGE) {
            return listOf(ClipSegment.Still(source = item.source, durationMillis = 3_000L))
        }
        if (item.source.kind == ClipSourceKind.SESSION) {
            val resolved = withContext(Dispatchers.IO) { resolver.resolve(item.source) }
            if (resolved != null) {
                if (!resolved.hasVideo) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "这是纯音频文件，剪辑需要带画面的素材")
                    return emptyList()
                }
                val ranges = contiguousMaterialRanges(resolved.parts)
                if (ranges.isNotEmpty()) {
                    val maxEnd = ranges.maxOf { it.endMillis }
                    sourceMaxDurations = sourceMaxDurations + (item.source to maxEnd)
                    return ranges.map { range -> ClipSegment.Video(source = item.source, range = range) }
                }
            }
        }
        val info = withContext(Dispatchers.IO) {
            MediaProbe.probe(item.file, ffmpegPath)
        }
        if (info.durationMillis <= 0L) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "这份素材量不出时长，可能文件还没写完或已损坏")
            return emptyList()
        }
        if (!info.hasVideo) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "这是纯音频文件，剪辑需要带画面的素材")
            return emptyList()
        }
        sourceMaxDurations = sourceMaxDurations + (item.source to info.durationMillis)
        return listOf(ClipSegment.Video(source = item.source, range = ClipRange(0L, info.durationMillis)))
    }

    fun addToEnd(item: MaterialItem) {
        if (item.id in busyMaterialIds) return
        busyMaterialIds = busyMaterialIds + item.id
        scope.launch {
            try {
                val added = segmentsFor(item)
                if (added.isEmpty()) return@launch
                mutate { proj ->
                    val nextSegments = added.fold(proj.segments) { acc, seg -> appendClipSegment(acc, seg) }
                    proj.copy(segments = nextSegments)
                }
                selectedIndex = (project?.segments?.lastIndex ?: 0).coerceAtLeast(0)
                if (added.size > 1) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Info,
                        "检测到已删除分段，已自动拆分为 ${added.size} 段连续片段",
                    )
                }
            } finally {
                busyMaterialIds = busyMaterialIds - item.id
            }
        }
    }

    fun insertAt(item: MaterialItem, timeMs: Long) {
        if (item.id in busyMaterialIds) return
        busyMaterialIds = busyMaterialIds + item.id
        scope.launch {
            try {
                val added = segmentsFor(item)
                if (added.isEmpty()) return@launch
                var insertedAt = -1
                var cursorTime = timeMs
                mutate { proj ->
                    var list = proj.segments
                    for (seg in added) {
                        val res = insertAtTime(list, cursorTime, seg)
                        list = res.segments
                        if (insertedAt < 0) insertedAt = res.insertedIndex
                        cursorTime = clipOffsetOf(list, res.insertedIndex) + seg.durationMillis
                    }
                    proj.copy(segments = list)
                }
                val updated = project?.segments.orEmpty()
                if (insertedAt in updated.indices) {
                    selectedIndex = insertedAt
                    playheadMs = clipOffsetOf(updated, insertedAt)
                }
                if (added.size > 1) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Info,
                        "检测到已删除分段，已自动拆分为 ${added.size} 段连续片段",
                    )
                }
            } finally {
                busyMaterialIds = busyMaterialIds - item.id
            }
        }
    }

    fun externalPlacementAt(
        position: Offset,
        currentSegments: List<ClipSegment>,
        altBypass: Boolean = altPressed,
    ): ExternalDropPlacement? {
        val rect = trackBounds ?: return null
        if (!rect.contains(position)) return null
        val rawTimeMs = TimelineMetrics.dropTimeForPointer(
            pointerX = position.x,
            trackLeftPx = rect.left,
            scrollPx = trackScrollPx,
            pxPerSecond = pxPerSecond,
        )
        return resolveExternalDropPlacement(
            segments = currentSegments,
            rawTimeMs = rawTimeMs,
            playheadMs = playheadMs,
            pxPerSecond = pxPerSecond,
            magnetEnabled = magnetEnabled,
            altBypass = altBypass,
        )
    }

    fun dropAt(item: MaterialItem, position: Offset) {
        val placement = externalPlacementAt(position, project?.segments.orEmpty(), altBypass = altPressed)
        if (placement == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "请将素材拖放到下方主轨区域，或单击素材直接追加")
            return
        }
        insertAt(item, placement.timeMs)
    }

    fun importExternalFiles(files: List<File>) {
        val supported = files.filter { it.isFile && catalogTabOf(it.name) != null }
        if (supported.isEmpty()) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                "未找到支持的视频或图片文件（支持 MP4/FLV/MKV/MOV/TS/PNG/JPG/WEBP/GIF）",
            )
            return
        }
        if (activeImportJob?.isActive == true) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "正在导入素材，请等待当前批次完成")
            return
        }
        val firstTab = catalogTabOf(supported.first().name)
        activeImportJob = scope.launch {
            var successCount = 0
            var failCount = 0
            var subtitleWarn: String? = null
            try {
                for ((idx, picked) in supported.withIndex()) {
                    if (!isActive) break
                    importProgress = MaterialImportProgress(idx, supported.size, picked.name)
                    val landed = importExternalMedia(
                        projectDir = projectDir,
                        originalName = picked.name,
                        atMillis = System.currentTimeMillis(),
                        open = { runCatching { picked.inputStream() }.getOrNull() },
                    )
                    if (landed == null) {
                        failCount++
                        continue
                    }
                    successCount++
                    try {
                        withContext(Dispatchers.IO) { com.liverec.desktop.translate.copySubtitleSidecar(picked, landed) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        subtitleWarn = e.message
                    }
                    importProgress = MaterialImportProgress(idx + 1, supported.size, picked.name)
                    mediaVersion++
                }
                if (firstTab != null && successCount > 0) {
                    materialTab = firstTab
                }
                feedback = when {
                    successCount > 0 && failCount == 0 && subtitleWarn == null -> FeedbackMessage(
                        DesktopFeedbackTone.Success,
                        if (successCount == 1) "已导入 1 个素材" else "已批量导入 $successCount 个素材",
                    )
                    successCount > 0 -> FeedbackMessage(
                        DesktopFeedbackTone.Warning,
                        buildString {
                            append("已导入 $successCount 个素材")
                            if (failCount > 0) append("，$failCount 个失败")
                            if (subtitleWarn != null) append("（字幕复制失败：$subtitleWarn）")
                        },
                    )
                    else -> FeedbackMessage(DesktopFeedbackTone.Error, "导入失败：无法读取选中文件或文件内容为空")
                }
            } catch (_: CancellationException) {
                if (successCount > 0) {
                    mediaVersion++
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已取消剩余导入（已完成 $successCount 个）")
                } else {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已取消素材导入")
                }
            } finally {
                importProgress = null
                activeImportJob = null
            }
        }
    }

    // 注册工作台独占拖放处理器：剪辑页打开期间从资源管理器拖入的文件直接批量导入素材库
    val latestImportExternalFiles by rememberUpdatedState(::importExternalFiles)
    val latestOnRegisterDropHandler by rememberUpdatedState(onRegisterDropHandler)
    DisposableEffect(projectId) {
        val handler: (List<File>) -> Unit = { dropped -> latestImportExternalFiles(dropped) }
        latestOnRegisterDropHandler(handler)
        onDispose { latestOnRegisterDropHandler(null) }
    }

    fun importFile(tab: MaterialTab) {
        val filter = when (tab) {
            MaterialTab.IMAGE -> FileNameExtensionFilter("图片文件", *SUPPORTED_IMAGE_EXTENSIONS.toTypedArray())
            else -> FileNameExtensionFilter("视频文件", *SUPPORTED_VIDEO_EXTENSIONS.toTypedArray())
        }
        val chooser = JFileChooser().apply {
            dialogTitle = if (tab == MaterialTab.IMAGE) "选择图片（可多选）" else "选择视频（可多选）"
            fileSelectionMode = JFileChooser.FILES_ONLY
            isMultiSelectionEnabled = true
            fileFilter = filter
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(parentWindow) != JFileChooser.APPROVE_OPTION) return
        val picked = chooser.selectedFiles?.toList()?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(chooser.selectedFile)
        if (picked.isEmpty()) return
        importExternalFiles(picked)
    }

    // 增量封面加载：按 segment.id 保留未改动段封面不闪白，视频段改用 frameForMaterial 按入点定位真实分片
    val previewProject = resizeSnapshot?.project ?: project
    val coverKey = previewProject?.segments
        ?.joinToString("|") { seg ->
            val inMs = (seg as? ClipSegment.Video)?.inMillis ?: 0L
            "${seg.id}:$inMs:${seg.source.ref}"
        }
        .orEmpty()
    LaunchedEffect(coverKey, projectDir) {
        val segmentsList = previewProject?.segments.orEmpty().take(48)
        val liveIds = segmentsList.mapTo(mutableSetOf()) { it.id }
        coverSignatures.keys.retainAll(liveIds)
        if (segmentCovers.keys.any { it !in liveIds }) {
            segmentCovers = segmentCovers.filterKeys { it in liveIds }
        }
        for (segment in segmentsList) {
            val inMs = (segment as? ClipSegment.Video)?.inMillis ?: 0L
            val sig = "$inMs:${segment.source.ref}"
            if (coverSignatures[segment.id] == sig && segmentCovers[segment.id]?.isFile == true) {
                continue
            }
            val frame: File? = when (segment) {
                is ClipSegment.Still -> {
                    if (segment.source.kind == ClipSourceKind.FILE) {
                        withContext(Dispatchers.IO) {
                            RecordingStorage.resolveRelative(projectDir, segment.source.ref)
                                ?.takeIf { it.isFile }
                        }
                    } else null
                }
                is ClipSegment.Video -> {
                    val material = withContext(Dispatchers.IO) { resolver.resolve(segment.source) }
                    if (material != null) {
                        coverCache.frameForMaterial(material, segment.inMillis)
                    } else null
                }
            }
            if (frame != null) {
                coverSignatures[segment.id] = sig
                segmentCovers = segmentCovers + (segment.id to frame)
            }
        }
    }
    LaunchedEffect(project?.segments, resolver) {
        val snapshot = project
        val snapshotSegments = snapshot?.segments.orEmpty()
        giftMarkers = withContext(Dispatchers.IO) {
            val duration = snapshotSegments.sumOf { segment ->
                val video = segment as? ClipSegment.Video
                    ?: return@sumOf segment.durationMillis
                val parts = resolver.resolve(video.source)?.parts.orEmpty()
                    .filter { it.endMillis > it.startMillis }
                if (parts.isEmpty()) {
                    video.durationMillis
                } else {
                    parts.sumOf { part ->
                        val start = maxOf(video.inMillis, part.startMillis)
                        val end = minOf(video.outMillis, part.endMillis)
                        if (end > start) scaledDurationMillis(end - start, video.speed) else 0L
                    }
                }
            }
            projectGiftMarkers(
                segments = snapshotSegments,
                totalDurationMillis = duration,
                materialOf = { source -> resolver.resolve(source) },
            )
        }
    }

    val current = project
    val segments = current?.segments.orEmpty()
    LaunchedEffect(coverKey, resolver) {
        val videoSources = segments.filterIsInstance<ClipSegment.Video>().map { it.source }.distinct()
        val missing = videoSources.filter { it !in sourceMaxDurations }
        if (missing.isEmpty()) return@LaunchedEffect
        val resolved = withContext(Dispatchers.IO) {
            missing.mapNotNull { src ->
                val mat = resolver.resolve(src) ?: return@mapNotNull null
                val maxEnd = mat.parts
                    .map { it.endMillis }
                    .filter { it > 0L && it < UNKNOWN_MATERIAL_MILLIS }
                    .maxOrNull() ?: 0L
                if (maxEnd > 0L) src to maxEnd else null
            }.toMap()
        }
        if (resolved.isNotEmpty()) {
            sourceMaxDurations = sourceMaxDurations + resolved
        }
    }

    val selectedSegment = segments.getOrNull(selectedIndex)
    val selectedMaterialLabel = remember(selectedSegment, materials) {
        selectedSegment?.let { seg ->
            materials.firstOrNull { it.source.ref == seg.source.ref }?.title ?: seg.source.ref.substringAfterLast('/')
        }
    }
    val canResetSelectedTrim = remember(selectedSegment, sourceMaxDurations) {
        val video = selectedSegment as? ClipSegment.Video ?: return@remember false
        val maxEnd = sourceMaxDurations[video.source] ?: return@remember false
        video.inMillis > 0L || video.outMillis < maxEnd
    }

    // 使用 derivedStateOf 收敛 playheadMs 读取，避免 30fps 播放触发整个剪辑工作台重组
    val canSplitNow by remember(segments) {
        derivedStateOf { canSplitAt(segments, playheadMs) }
    }

    // 外部素材库拖入轨道时实时解析磁吸落点与槽位高亮竖线
    val externalDropPlacement = remember(
        dragGhost,
        trackBounds,
        trackScrollPx,
        pxPerSecond,
        segments,
        playheadMs,
        magnetEnabled,
        altPressed,
    ) {
        val pos = dragGhost?.second ?: return@remember null
        externalPlacementAt(pos, segments, altBypass = altPressed)
    }
    val totalTrackDurationMs = remember(segments) { totalDurationMs(segments) }
    val externalDropInsertIndex = externalDropPlacement?.slotIndex
    val externalDropTimeMs = externalDropPlacement?.let { minOf(it.timeMs, totalTrackDurationMs) }
    val externalDropSnapped = externalDropPlacement?.snapped == true

    // 预览与导出共用 planExport 切片表
    var previewSlices by remember(projectId) { mutableStateOf<List<ExportSlice>>(emptyList()) }
    LaunchedEffect(previewProject?.segments, resolver) {
        val p = previewProject ?: return@LaunchedEffect
        val slices = withContext(Dispatchers.IO) {
            val plan = planExport(p) { source -> resolver.resolve(source) }
            (plan as? ExportPlan.Ready)?.slices.orEmpty()
        }
        mappedSessionSubtitles = withContext(Dispatchers.IO) {
            try {
                com.liverec.desktop.translate.mapSliceSubtitles(slices)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "字幕读取失败：${e.message}")
                emptyList()
            }
        }
        previewSlices = slices
        previewPlayer.setSlices(slices, p.durationMillis)
    }

    // 统一经由 TimelineDanmaku.projectSliceDanmakuItems 投影并过滤弹幕，
    // 保证预览叠加层与底部弹幕密度条对过滤规则 100% 实时同步。
    LaunchedEffect(previewSlices, config.danmakuStyle, config.danmakuFilter, ffmpegPath) {
        if (previewSlices.isEmpty()) {
            rawSessionDanmakuCount = 0
            previewDanmakuItems = emptyList()
            danmakuTimestamps = emptyList()
            return@LaunchedEffect
        }
        val styleSnap = config.danmakuStyle.sanitized()
        val filterSnap = config.danmakuFilter.sanitized()
        val (rawCount, filteredItems) = withContext(Dispatchers.IO) {
            val readerCache = HashMap<String, List<DanmakuItem>>()
            val durationCache = HashMap<String, Long>()
            val cachedReader: (File) -> List<DanmakuItem> = { dir ->
                readerCache.getOrPut(dir.absolutePath) {
                    if (DanmakuStore.hasDanmaku(dir)) DanmakuStore.read(dir) else emptyList()
                }
            }
            val cachedDuration: (File) -> Long = { part ->
                durationCache.getOrPut(part.absolutePath) {
                    MediaProbe.probe(part, ffmpegPath).durationMillis
                }
            }
            val raw = projectSliceDanmakuItems(
                slices = previewSlices,
                reader = cachedReader,
                durationOf = cachedDuration,
                includeNormal = true,
                includeSuperChat = true,
                style = null,
                filter = null,
            )
            val filtered = projectSliceDanmakuItems(
                slices = previewSlices,
                reader = cachedReader,
                durationOf = cachedDuration,
                includeNormal = true,
                includeSuperChat = true,
                style = styleSnap,
                filter = filterSnap,
            )
            raw.size to filtered
        }
        rawSessionDanmakuCount = rawCount
        previewDanmakuItems = filteredItems
        danmakuTimestamps = filteredItems.map { it.atMillis }
    }

    // 预览开启弹幕时渐进预载表情位图（与播放器及 Skia 压制保持 1:1 表情对齐）
    LaunchedEffect(showDanmaku, previewDanmakuItems) {
        if (!showDanmaku || previewDanmakuItems.isEmpty()) return@LaunchedEffect
        EmoteImages.preloadProgressive(previewDanmakuItems) { loaded ->
            previewDanmakuEmotes = loaded
        }
    }

    // 智能剪口播文档：保留已删条目快照（经由 applySpeechCut / Undo 维护），无快照时按当前字幕与配置构建
    val effectiveSpeechCutDoc = remember(speechCutDoc, activeSubtitles, totalTrackDurationMs, speechCutOptions) {
        speechCutDoc ?: buildSpeechCutDocument(
            cues = activeSubtitles,
            totalDurationMillis = totalTrackDurationMs,
            options = speechCutOptions,
        )
    }

    val selectedSegmentInfo = remember(selectedSegment, selectedIndex) {
        selectedSegment?.let { seg ->
            SpeechCutSelectedSegmentInfo(
                segmentId = seg.id,
                index = selectedIndex,
                durationMillis = seg.durationMillis,
                isVideo = seg is ClipSegment.Video,
            )
        }
    }

    val selectedSegmentHasSubtitles = remember(selectedSegment, segments, activeSubtitles) {
        val seg = selectedSegment ?: return@remember false
        val range = segmentTimelineRangeOf(segments, seg.id) ?: return@remember false
        activeSubtitles.any { it.endMillis > range.startMillis && it.startMillis < range.endMillis }
    }

    LaunchedEffect(previewPlayer) {
        previewPlayer.positionMillis.collect { pos ->
            if (previewPlayer.playing.value) playheadMs = pos
        }
    }

    var isScrubbing by remember(projectId) { mutableStateOf(false) }
    fun seekTo(timeMs: Long) {
        val total = project?.durationMillis ?: 0L
        playheadMs = timeMs.coerceIn(0L, total)
        previewPlayer.seekTo(playheadMs)
        resolvePlayheadSegment(project?.segments.orEmpty(), playheadMs)?.let { (index, _) ->
            selectedIndex = index
        }
    }

    fun markIn() {
        val current = project ?: return
        if (current.segments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "请先添加素材后再设置入点")
            return
        }
        markInMs = playheadMs.coerceIn(0L, current.durationMillis)
        exportMarkedRangeOnly = false
        feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已设入点 ${Format.formatClock(markInMs!!)}")
    }

    fun markOut() {
        val current = project ?: return
        if (current.segments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "请先添加素材后再设置出点")
            return
        }
        markOutMs = playheadMs.coerceIn(0L, current.durationMillis)
        exportMarkedRangeOnly = false
        feedback = FeedbackMessage(
            if (markInMs != null && markOutMs!! > markInMs!!) DesktopFeedbackTone.Success else DesktopFeedbackTone.Warning,
            if (markInMs != null && markOutMs!! > markInMs!!) {
                "已设出点 ${Format.formatClock(markOutMs!!)}"
            } else {
                "已设出点 ${Format.formatClock(markOutMs!!)}；出点必须晚于入点"
            },
        )
    }

    fun clearMarks() {
        markInMs = null
        markOutMs = null
        exportMarkedRangeOnly = false
    }

    fun clearExportMarkedRange() {
        clearMarks()
        activeInspectorTab = InspectorTab.EXPORT
    }

    fun applyGiftRangeToExport(marker: GiftHighlightMarker) {
        val current = project ?: return
        val start = marker.clipStartMs.coerceIn(0L, current.durationMillis)
        val end = marker.clipEndMs.coerceIn(0L, current.durationMillis)
        if (end <= start) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "礼物高光区间为空，无法预填导出范围")
            return
        }
        seekTo(marker.atMillis)
        markInMs = start
        markOutMs = end
        exportMarkedRangeOnly = true
        exportOptions = exportOptions.copy(burnDanmaku = true, burnGiftBanners = true)
        subtitleAdjusting = false
        activeInspectorTab = InspectorTab.EXPORT
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已预填礼物高光导出区间；确认后再点击「导出成片」")
    }

    fun setMarksToSegment(index: Int) {
        val currentSegments = project?.segments.orEmpty()
        if (index !in currentSegments.indices) return
        val start = clipOffsetOf(currentSegments, index)
        markInMs = start
        markOutMs = start + currentSegments[index].durationMillis
        selectedIndex = index
        exportMarkedRangeOnly = false
        feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已设第 ${index + 1} 段为入出点区间")
    }

    fun extractRangeBetween(startMs: Long, endMs: Long) {
        val current = project ?: return
        val start = startMs.coerceIn(0L, current.durationMillis)
        val end = endMs.coerceIn(0L, current.durationMillis)
        if (end <= start) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "出点必须晚于入点")
            return
        }
        val extracted = editorExportSegmentsForRange(current.segments, start, end)
        if (extracted.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "所选区间太短，无法提取有效片段")
            return
        }
        mutate { it.copy(segments = extracted) }
        selectedIndex = 0
        seekTo(0L)
        clearMarks()
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            "已提取区间（${extracted.size} 段 · ${Format.formatDuration(totalDurationMs(extracted))}）",
        )
    }

    fun extractRangeFromMarks() {
        val start = markInMs
        val end = markOutMs
        if (start == null || end == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "请先设置入点和出点")
            return
        }
        extractRangeBetween(start, end)
    }

    fun beginTimelineScrub() {
        isScrubbing = true
        previewPlayer.beginScrub()
    }

    fun endTimelineScrub() {
        isScrubbing = false
        previewPlayer.endScrub()
    }

    var highlightSource by remember { mutableStateOf<ClipSegment.Video?>(null) }
    var highlightFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var highlightDir by remember { mutableStateOf<File?>(null) }
    highlightSource?.let { origin ->
        com.liverec.desktop.ui.components.HighlightAnalysisDialog(
            highlightFiles,
            highlightDir,
            onDismiss = { highlightSource = null },
            onAdd = { suggestion ->
                mutate { p ->
                    p.copy(
                        segments = p.segments + ClipSegment.Video(
                            id = java.util.UUID.randomUUID().toString(),
                            source = origin.source,
                            range = ClipRange(suggestion.startMillis, suggestion.endMillis),
                        ),
                    )
                }
                feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已加入剪辑")
            },
        )
    }

    fun splitAtPlayhead() {
        val currentSegments = project?.segments.orEmpty()
        val located = resolvePlayheadSegment(currentSegments, playheadMs)
        val index = located?.first
        val target = index?.let { currentSegments.getOrNull(it) }
        val halves = located?.let { (_, offset) -> target?.let { splitSegment(it, offset) } }
        when {
            located == null -> feedback = FeedbackMessage(DesktopFeedbackTone.Info, "先把播放头点到要切开的位置")
            halves == null -> feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                if (target is ClipSegment.Still) {
                    "图片每段至少要 1 秒，播放头离两端都太近了"
                } else {
                    "最少保留 $MIN_VIDEO_MILLIS 毫秒，播放头再挪开一点"
                },
            )
            index != null -> {
                val (first, second) = halves
                mutate {
                    val list = it.segments.toMutableList()
                    list[index] = first
                    list.add(index + 1, second)
                    it.copy(segments = list)
                }
                selectedIndex = index + 1
            }
        }
    }

    fun applySpeechCutMutation(cutRanges: List<ClipRange>, actionLabel: String) {
        val currentProj = project ?: return
        val preparation = prepareEditorSpeechCut(
            segments = currentProj.segments,
            cues = activeSubtitles,
            document = effectiveSpeechCutDoc,
            cutRanges = cutRanges,
            options = speechCutOptions,
            projectSubtitlesStale = projectSubtitlesStale,
        )
        val res = preparation.result
        if (res == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, preparation.warning ?: "$actionLabel：无法执行")
            return
        }
        if (cutRanges.isEmpty() || res.appliedCutRanges.isEmpty() || res.segments == currentProj.segments) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "$actionLabel：目标区间过短，未产生可裁除改动")
            return
        }
        undo.push(undoSnapshot(currentProj))
        resizeSnapshot = null
        val stamped = currentProj.copy(
            segments = res.segments,
            updatedAtMillis = System.currentTimeMillis(),
        )
        setTimelineProject(stamped)
        projectSubtitles = res.cues
        subtitlesTimelineRevision = timelineRevision
        speechCutDoc = res.document
        dirty = true
        persistProjectSubtitlesAsync(res.cues)
        selectedIndex = selectedIndex.coerceIn(0, (stamped.segments.size - 1).coerceAtLeast(0))
        val projectedPlayhead = reprojectTimelineMillisAfterCuts(playheadMs, res.appliedCutRanges)
            .coerceIn(0L, stamped.durationMillis)
        playheadMs = projectedPlayhead
        previewPlayer.seekTo(projectedPlayhead)
        val removedSec = String.format(java.util.Locale.US, "%.1fs", res.removedDurationMillis / 1000.0)
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "$actionLabel：已删减 $removedSec，按 Ctrl+Z 可撤销")
    }

    fun splitAtSpeechBoundary(timelineMillis: Long) {
        val currentProj = project ?: return
        if (projectSubtitlesStale) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "时间线已手动调整，请重新识别字幕后再剪口播")
            return
        }
        val nextSegments = splitSegmentsAtSpeechBoundary(currentProj.segments, timelineMillis)
        if (nextSegments == currentProj.segments) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, "该口播边界紧邻片段端头，无法再分割")
            return
        }
        val subtitlesWereCurrent = projectSubtitles != null && !projectSubtitlesStale
        undo.push(undoSnapshot(currentProj))
        resizeSnapshot = null
        val stamped = currentProj.copy(segments = nextSegments, updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        if (subtitlesWereCurrent) subtitlesTimelineRevision = timelineRevision
        dirty = true
        seekTo(timelineMillis)
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已在 ${timecode(timelineMillis)} 处分割片段")
    }

    fun duplicateSegmentAt(index: Int) {
        val segment = project?.segments?.getOrNull(index) ?: return
        val duplicateId = java.util.UUID.randomUUID().toString()
        val duplicate = when (segment) {
            is ClipSegment.Video -> segment.copy(id = duplicateId)
            is ClipSegment.Still -> segment.copy(id = duplicateId)
        }
        mutate { current ->
            current.copy(segments = current.segments.toMutableList().apply { add(index + 1, duplicate) })
        }
        selectedIndex = index + 1
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已复制第 ${index + 1} 段")
    }

    fun deleteSelected() {
        val currentProj = project ?: return
        val currentSegments = currentProj.segments
        val idx = selectedIndex
        val target = currentSegments.getOrNull(idx) ?: return
        val targetRange = segmentTimelineRangeOf(currentSegments, target.id)
        val nextSegments = deleteSegment(currentSegments, idx)
        undo.push(undoSnapshot(currentProj))
        resizeSnapshot = null
        val stamped = currentProj.copy(segments = nextSegments, updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        speechCutDoc = null
        dirty = true
        selectedIndex = selectedIndex.coerceIn(0, (stamped.segments.size - 1).coerceAtLeast(0))
        playheadMs = playheadMs.coerceIn(0L, stamped.durationMillis)
    }

    fun moveSegment(from: Int, to: Int) {
        mutate { it.copy(segments = reorderSegments(it.segments, from, to)) }
        val updatedSegments = project?.segments.orEmpty()
        if (to in updatedSegments.indices) {
            selectedIndex = to
            playheadMs = clipOffsetOf(updatedSegments, to)
        }
    }

    fun undoOnce() {
        val currentProject = project ?: return
        val previous = undo.undo(undoSnapshot(currentProject))
        if (previous != null) {
            setTimelineProject(previous.project)
            val restored = previous.rebasedAt(timelineRevision)
            projectSubtitles = restored.projectSubtitles
            subtitlesTimelineRevision = restored.subtitlesTimelineRevision
            speechCutDoc = restored.speechCutDoc
            dirty = true
            persistProjectSubtitlesAsync(restored.projectSubtitles)
            selectedIndex = selectedIndex.coerceIn(0, (restored.project.segments.size - 1).coerceAtLeast(0))
            playheadMs = playheadMs.coerceIn(0L, restored.project.durationMillis)
        }
    }

    fun redoOnce() {
        val currentProject = project ?: return
        val next = undo.redo(undoSnapshot(currentProject))
        if (next != null) {
            setTimelineProject(next.project)
            val restored = next.rebasedAt(timelineRevision)
            projectSubtitles = restored.projectSubtitles
            subtitlesTimelineRevision = restored.subtitlesTimelineRevision
            speechCutDoc = restored.speechCutDoc
            dirty = true
            persistProjectSubtitlesAsync(restored.projectSubtitles)
            selectedIndex = selectedIndex.coerceIn(0, (restored.project.segments.size - 1).coerceAtLeast(0))
            playheadMs = playheadMs.coerceIn(0L, restored.project.durationMillis)
        }
    }

    fun adjustZoomBy(step: Float) {
        val minPx = TimelineMetrics.effectiveMinPxPerSecond(
            totalMillis = project?.durationMillis ?: 0L,
            viewportPx = TimelineMetrics.usableViewportPx(timelineViewportPx, fitRightMarginPx),
        )
        val zoom = TimelineMetrics.zoomForPxPerSecond(pxPerSecond, minPx)
        pxPerSecond = TimelineMetrics.pxPerSecondForZoom((zoom + step).coerceIn(0f, 1f), minPx)
    }

    fun fitTimelineToViewport(viewportPx: Float = timelineViewportPx) {
        val total = project?.durationMillis ?: 0L
        pxPerSecond = TimelineMetrics.fitPxPerSecond(
            totalMillis = total,
            viewportPx = TimelineMetrics.usableViewportPx(viewportPx, fitRightMarginPx),
        )
    }

    fun handleShortcut(shortcut: EditorShortcut) {
        when (shortcut) {
            EditorShortcut.TOGGLE_PLAY -> previewPlayer.togglePlay()
            EditorShortcut.SPLIT -> splitAtPlayhead()
            EditorShortcut.DELETE -> deleteSelected()
            EditorShortcut.UNDO -> undoOnce()
            EditorShortcut.REDO -> redoOnce()
            EditorShortcut.NUDGE_LEFT -> seekTo(playheadMs - FRAME_STEP_MILLIS)
            EditorShortcut.NUDGE_RIGHT -> seekTo(playheadMs + FRAME_STEP_MILLIS)
            EditorShortcut.STEP_BACK_LARGE -> seekTo(playheadMs - LARGE_STEP_MILLIS)
            EditorShortcut.STEP_FORWARD_LARGE -> seekTo(playheadMs + LARGE_STEP_MILLIS)
            EditorShortcut.SAVE -> saveNow(showToast = true)
            EditorShortcut.ZOOM_IN -> adjustZoomBy(0.10f)
            EditorShortcut.ZOOM_OUT -> adjustZoomBy(-0.10f)
            EditorShortcut.ZOOM_RESET -> {
                if ((project?.durationMillis ?: 0L) > 0L && timelineViewportPx > 0f) {
                    fitTimelineToViewport(timelineViewportPx)
                } else {
                    pxPerSecond = TimelineMetrics.DEFAULT_PX_PER_SECOND
                }
            }
            EditorShortcut.EXIT_TEXT_EDIT -> {
                renamingTitle = false
                focusManager.clearFocus()
                activeTextEditors = emptySet()
                runCatching { editorFocus.requestFocus() }
            }
            EditorShortcut.BACK -> {
                when {
                    danmakuPopoverOpen -> {
                        danmakuPopoverOpen = false
                    }
                    subtitleAdjusting -> {
                        draftSubtitleStyle = null
                        subtitleAdjusting = false
                    }
                    else -> {
                        flushIfDirty()
                        onBack()
                    }
                }
            }
        }
    }

    EditorTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EditorColors.Background)
                .focusRequester(editorFocus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    val isAltKey = event.key == Key.AltLeft || event.key == Key.AltRight
                    val nextAlt = when {
                        isAltKey && event.type == KeyEventType.KeyDown -> true
                        isAltKey && event.type == KeyEventType.KeyUp -> false
                        else -> event.isAltPressed
                    }
                    if (altPressed != nextAlt) {
                        altPressed = nextAlt
                    }
                    false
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
                            if (altPressed != nextAlt) {
                                altPressed = nextAlt
                            }
                        }
                    }
                }
                .editorRootKeyShortcuts(
                    enabled = !loading && project != null,
                    textEditing = textEditing,
                    onShortcut = { handleShortcut(it) },
                )
                .onGloballyPositioned {
                    editorRootOrigin = it.positionInRoot()
                },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ── 顶栏（54dp，带窗口拖拽区与右侧窗控前分割线） ──
                val editorChromeActions = LocalWindowChromeActions.current
                WindowDragHandleArea(
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    onDoubleClick = editorChromeActions?.onToggleMaximize,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppTooltip(text = "返回剪辑列表 (Esc)") {
                            val backInteraction = remember { MutableInteractionSource() }
                            val backHovered by backInteraction.collectIsHoveredAsState()
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (backHovered) EditorColors.Raised else EditorColors.Panel)
                                    .border(
                                        width = 0.8.dp,
                                        color = if (backHovered) EditorColors.Accent.copy(alpha = 0.50f) else EditorColors.Divider,
                                        shape = RoundedCornerShape(9.dp),
                                    )
                                    .hoverable(backInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = backInteraction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = { flushIfDirty(); onBack() },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "返回剪辑列表",
                                    tint = EditorColors.TextPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        // 行内可重命名项目标题 + 时长副标
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            if (renamingTitle && current != null) {
                                InlineTitleField(
                                    initial = current.name,
                                    onCommit = { updated ->
                                        renameProjectInline(updated)
                                        renamingTitle = false
                                        setTextEditing("title", false)
                                        runCatching { editorFocus.requestFocus() }
                                    },
                                    onCancel = {
                                        renamingTitle = false
                                        setTextEditing("title", false)
                                        runCatching { editorFocus.requestFocus() }
                                    },
                                    onFocusChanged = { setTextEditing("title", it) },
                                )
                            } else {
                                val titleInteraction = remember { MutableInteractionSource() }
                                val titleHovered by titleInteraction.collectIsHoveredAsState()
                                AppTooltip(if (current != null) "点击重命名剪辑草稿" else "") {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (titleHovered && current != null) EditorColors.Raised.copy(alpha = 0.7f) else androidx.compose.ui.graphics.Color.Transparent)
                                            .hoverable(titleInteraction)
                                            .pointerHoverIcon(if (current != null) PointerIcon.Hand else PointerIcon.Default)
                                            .clickable(
                                                interactionSource = titleInteraction,
                                                indication = null,
                                                enabled = current != null,
                                                onClick = { renamingTitle = true },
                                            )
                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Text(
                                            text = current?.name ?: if (loading) "读取中…" else "草稿不可用",
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = EditorColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (current != null) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "重命名草稿",
                                                tint = if (titleHovered) EditorColors.Accent else EditorColors.TextSecondary.copy(alpha = 0.6f),
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = when {
                                    current != null -> "${current.segments.size} 段 · ${Format.formatDuration(current.durationMillis)}"
                                    loading -> "读取中…"
                                    else -> "草稿文件不存在或已损坏"
                                },
                                fontSize = 11.sp,
                                color = EditorColors.TextSecondary,
                                style = TabularNumberStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                            )
                        }

                        ClipAiHighlightsAction(selectedSegment is ClipSegment.Video) {
                            val origin = selectedSegment as? ClipSegment.Video ?: return@ClipAiHighlightsAction
                            previewPlayer.pause()
                            scope.launch {
                                val material = withContext(Dispatchers.IO) { resolver.resolve(origin.source) }
                                if (material == null) {
                                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "素材不可用")
                                    return@launch
                                }
                                highlightFiles = material.parts.map { it.file }
                                highlightDir = if (origin.source.kind == ClipSourceKind.SESSION) highlightFiles.firstOrNull()?.parentFile else null
                                highlightSource = origin
                            }
                        }

                        // 剪辑工作台直连识别字幕（全部 / 选中片段 / 重新识别）
                        TopBarRecognizeSubtitlesButton(
                            expanded = topBarRecognizeMenuExpanded,
                            onExpandedChange = { topBarRecognizeMenuExpanded = it },
                            enabled = current != null && segments.isNotEmpty() && subtitleProgress == null,
                            recognizing = subtitleProgress != null,
                            hasSubtitles = activeSubtitles.isNotEmpty(),
                            selectedSegment = selectedSegmentInfo,
                            onRecognize = { scopeKind, force -> recognizeSubtitles(scopeKind, force) },
                        )

                        // 同步弹幕烧录开关（过滤后有可烧录弹幕时启用，导出按 1:1 样式与过滤规则硬压制）
                        val hasFilteredDanmaku = previewDanmakuItems.isNotEmpty()
                        val hasGiftHighlights = giftMarkers.isNotEmpty()
                        BurnDanmakuChip(
                            checked = burnDanmaku && (hasFilteredDanmaku || hasGiftHighlights),
                            enabled = (hasFilteredDanmaku || hasGiftHighlights) && current != null,
                            filteredOutAll = !hasFilteredDanmaku && rawSessionDanmakuCount > 0 && !hasGiftHighlights,
                            rawCount = rawSessionDanmakuCount,
                            onToggle = { exportOptions = exportOptions.copy(burnDanmaku = !burnDanmaku) },
                        )

                        // 同步字幕烧录开关（支持烧录剪辑项目 editor_subtitles.jsonl）
                        val hasAnySubtitles = activeSubtitles.isNotEmpty()
                        BurnSubtitlesChip(
                            checked = burnSubtitles && hasAnySubtitles,
                            enabled = hasAnySubtitles && current != null,
                            subtitleCount = activeSubtitles.size,
                            onToggle = { burnSubtitles = !burnSubtitles },
                        )

                        DesktopSecondaryButton(
                            onClick = {
                                if (subtitleAdjusting) {
                                    draftSubtitleStyle = null
                                    subtitleAdjusting = false
                                } else {
                                    draftSubtitleStyle = config.subtitleStyle
                                    subtitleAdjusting = true
                                }
                            },
                            enabled = current != null,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text(if (subtitleAdjusting) "收起字幕" else "字幕样式", fontSize = 12.sp, maxLines = 1)
                        }

                        DesktopPrimaryButton(
                            onClick = { exportNow() },
                            enabled = current != null && segments.isNotEmpty() && !planningExport && job?.phase != ExportPhase.RUNNING,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = when {
                                    job?.phase == ExportPhase.RUNNING -> "导出中…"
                                    planningExport -> "准备中…"
                                    else -> "导出成片"
                                },
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }

                        if (editorChromeActions != null) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .width(0.8.dp)
                                    .height(16.dp)
                                    .background(EditorColors.Divider),
                            )
                            WindowCaptionButtons()
                        }
                    }
                }
                HorizontalDivider(color = EditorColors.Divider, thickness = 0.8.dp)

                // ── 工作区主体容器（所有侧边浮层与 Toast 均在此容器内，绝不遮盖顶栏与窗控按钮） ──
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 8.dp),
                    ) {
                        if (saveFailed) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(EditorColors.Danger.copy(alpha = 0.14f))
                                    .border(0.7.dp, EditorColors.Danger.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = EditorColors.Danger,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "草稿保存失败，请检查磁盘空间或文件权限",
                                    fontSize = 11.sp,
                                    color = EditorColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                DesktopSecondaryButton(
                                    onClick = { saveNow(showToast = true) },
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.height(26.dp),
                                ) {
                                    Text("重试保存", fontSize = 11.sp)
                                }
                            }
                        }

                        job?.let { activeJob ->
                            ExportBanner(
                                phase = activeJob.phase,
                                progress = activeJob.progress,
                                message = activeJob.message,
                                output = activeJob.output,
                                onCancel = { EditingExportController.cancel(activeJob.id) },
                                onDismiss = { EditingExportController.dismiss(activeJob.id) },
                                onOpenFolder = { file ->
                                    val dir = file.parentFile ?: ExportLibrary.root()
                                    DesktopUtils.openDirectory(dir)
                                },
                                onGoToExports = {
                                    flushIfDirty()
                                    onNavigateToExports()
                                },
                            )
                        }

                        if (subtitleProgress != null && leftPanelMode != EditorLeftPanelMode.SPEECH_CUT) {
                            SubtitleProgressBanner(
                                progress = subtitleProgress!!,
                                onOpenSpeechCut = { leftPanelMode = EditorLeftPanelMode.SPEECH_CUT },
                                onCancel = { activeSubtitleJob?.cancel() },
                            )
                        }

                        when {
                            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = EditorColors.Accent)
                            }
                            current == null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(24.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = EditorColors.Danger,
                                        modifier = Modifier.size(34.dp),
                                    )
                                    Text(
                                        text = "无法打开该剪辑草稿",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = EditorColors.TextPrimary,
                                    )
                                    Text(
                                        text = "草稿文件可能已被删除、移动或损坏，请返回列表重新选择。",
                                        fontSize = 12.sp,
                                        color = EditorColors.TextSecondary,
                                    )
                                    DesktopPrimaryButton(
                                        onClick = onBack,
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Text("返回剪辑列表", fontSize = 12.sp)
                                    }
                                }
                            }
                            else -> {
                                val hasDanmaku = danmakuTimestamps.isNotEmpty()
                                ClipEditorSplitLayout(
                                    hasDanmaku = hasDanmaku,
                                    modifier = Modifier.weight(1f),
                                    hasGiftMarkers = giftMarkers.isNotEmpty(),
                                    stage = { stageSize ->
                                    // ── 工作区：素材 / 预览 / 属性（按安全 dp 下限水平拉伸） ──
                                    Row(
                                        modifier = stageSize
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp)
                                            .onGloballyPositioned {
                                                upperRowWidthPx = it.size.width.toFloat().coerceAtLeast(100f)
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Surface(
                                            color = EditorColors.Panel,
                                            shape = AppDimens.RadiusCard,
                                            modifier = Modifier
                                                .weight(materialWeight)
                                                .fillMaxSize()
                                                .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
                                        ) {
                                            Column(modifier = Modifier.fillMaxSize()) {
                                                EditorLeftPanelModeSwitch(
                                                    mode = leftPanelMode,
                                                    onModeChange = { leftPanelMode = it },
                                                    subtitleCount = activeSubtitles.size,
                                                    recognizing = subtitleProgress != null,
                                                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp),
                                                )
                                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                                    when (leftPanelMode) {
                                                        EditorLeftPanelMode.MATERIALS -> MaterialLibraryPanel(
                                                            items = materials,
                                                            loading = materialsLoading,
                                                            addedIds = addedMaterialIds(segments),
                                                            coverCache = coverCache,
                                                            onAdd = { addToEnd(it) },
                                                            onImport = { importFile(it) },
                                                            onDrag = { item, position -> dragGhost = item to position },
                                                            onDragEnd = { item, position ->
                                                                dragGhost = null
                                                                dropAt(item, position)
                                                            },
                                                            onDragCancel = { dragGhost = null },
                                                            busyItemIds = busyMaterialIds,
                                                            importProgress = importProgress,
                                                            onCancelImport = { activeImportJob?.cancel() },
                                                            onInsertAtPlayhead = { insertAt(it, playheadMs) },
                                                            onOpenFolder = { item ->
                                                                val targetDir = item.file.parentFile ?: projectDir
                                                                DesktopUtils.openDirectory(targetDir)
                                                            },
                                                            onDeleteExternal = { item ->
                                                                scope.launch {
                                                                    val usedIds = addedMaterialIds(project?.segments.orEmpty())
                                                                    val ok = withContext(Dispatchers.IO) {
                                                                        deleteUnusedProjectMedia(projectDir, item, usedIds)
                                                                    }
                                                                    if (ok) {
                                                                        mediaVersion++
                                                                        feedback = FeedbackMessage(DesktopFeedbackTone.Success, "已删除素材副本「${item.title}」")
                                                                    } else {
                                                                        feedback = FeedbackMessage(DesktopFeedbackTone.Warning, "无法删除：素材正在轨道中使用或被占用")
                                                                    }
                                                                }
                                                            },
                                                            onTextEditingChange = { setTextEditing("search", it) },
                                                            selectedTab = materialTab,
                                                            onTabChange = { materialTab = it },
                                                            embedded = true,
                                                        )
                                                        EditorLeftPanelMode.SPEECH_CUT -> SpeechCutPanel(
                                                            document = effectiveSpeechCutDoc,
                                                            options = speechCutOptions,
                                                            onOptionsChange = { nextOpts ->
                                                                val sanitized = nextOpts.sanitized()
                                                                speechCutOptions = sanitized
                                                                speechCutDoc = preserveDeletedSpeechCutEntries(
                                                                    rebuilt = buildSpeechCutDocument(
                                                                        cues = activeSubtitles,
                                                                        totalDurationMillis = totalTrackDurationMs,
                                                                        options = sanitized,
                                                                    ),
                                                                    deletedEntries = effectiveSpeechCutDoc.deletedEntries,
                                                                )
                                                            },
                                                            playheadMsProvider = { playheadMs },
                                                            hasSegments = segments.isNotEmpty(),
                                                            hasSubtitles = activeSubtitles.isNotEmpty(),
                                                            subtitlesStale = projectSubtitlesStale,
                                                            selectedSegment = selectedSegmentInfo,
                                                            recognitionProgress = subtitleProgress,
                                                            recognitionError = subtitleRecognitionError,
                                                            onDismissRecognitionError = { subtitleRecognitionError = null },
                                                            onRecognize = { scopeKind, force -> recognizeSubtitles(scopeKind, force) },
                                                            onCancelRecognition = { activeSubtitleJob?.cancel() },
                                                            onSeek = { targetMs -> seekTo(targetMs) },
                                                            onCutSilences = {
                                                                val ranges = collectSilenceCutRanges(effectiveSpeechCutDoc, speechCutOptions)
                                                                applySpeechCutMutation(ranges, "一键去气口")
                                                            },
                                                            onCutFillers = {
                                                                val ranges = collectFillerCutRanges(effectiveSpeechCutDoc)
                                                                applySpeechCutMutation(ranges, "一键去水词")
                                                            },
                                                            onDeleteEntries = { ids ->
                                                                val ranges = collectEntryCutRanges(effectiveSpeechCutDoc, ids, speechCutOptions)
                                                                applySpeechCutMutation(ranges, "删减口播片段")
                                                            },
                                                            onSplitAtMillis = { boundaryMs -> splitAtSpeechBoundary(boundaryMs) },
                                                            canUndo = undo.canUndo,
                                                            onUndo = { undoOnce() },
                                                            onTextEditingChange = { setTextEditing("speech-search", it) },
                                                            embedded = true,
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        VerticalSplitter(
                                            onDelta = { dx ->
                                                val (m, p) = shiftWeights(
                                                    left = materialWeight,
                                                    right = previewWeight,
                                                    delta = dx / safeUpperWidthPx,
                                                    leftRange = minMaterialWeight..0.55f,
                                                    rightRange = minPreviewWeight..0.68f,
                                                )
                                                materialWeight = m
                                                previewWeight = p
                                            },
                                        )

                                        PreviewPanel(
                                            frameFlow = previewPlayer.frame,
                                            playing = previewPlaying,
                                            label = selectedSegment?.let {
                                                "第 ${selectedIndex + 1} 段 · ${Format.formatDuration(it.durationMillis)}"
                                            } ?: "加一段素材就能在这里预览",
                                            playheadMsProvider = { playheadMs },
                                            totalMs = current.durationMillis,
                                            hasContent = previewSlices.isNotEmpty(),
                                            onTogglePlay = { previewPlayer.togglePlay() },
                                            onSeek = { targetMs ->
                                                if (!isScrubbing) beginTimelineScrub()
                                                seekTo(targetMs)
                                            },
                                            onSeekFinished = { endTimelineScrub() },
                                            subtitleCues = activeSubtitles,
                                            subtitleStyle = activeSubtitleStyle,
                                            subtitleAdjusting = subtitleAdjusting,
                                            onSubtitlePositionChange = { xPct, yPct ->
                                                draftSubtitleStyle = (draftSubtitleStyle ?: config.subtitleStyle)
                                                    .copy(posXPercent = xPct, posYPercent = yPct)
                                                    .sanitized()
                                            },
                                            showDanmaku = showDanmaku,
                                            hasDanmaku = rawSessionDanmakuCount > 0 || previewDanmakuItems.isNotEmpty(),
                                            danmakuItems = previewDanmakuItems,
                                            danmakuStyle = config.danmakuStyle,
                                            danmakuFilter = config.danmakuFilter,
                                            danmakuEmoteBitmaps = previewDanmakuEmotes,
                                            onToggleShowDanmaku = { showDanmaku = !showDanmaku },
                                            onDanmakuStyleChange = { nextStyle ->
                                                MonitorHost.store.updateConfig { it.copy(danmakuStyle = nextStyle.sanitized()) }
                                            },
                                            onDanmakuFilterChange = { nextFilter ->
                                                val clean = nextFilter.sanitized()
                                                MonitorHost.store.updateConfig {
                                                    it.copy(
                                                        danmakuFilter = clean,
                                                        filterDuplicateDanmaku = clean.collapseDuplicates,
                                                    )
                                                }
                                            },
                                            onDanmakuTextEditingChange = { setTextEditing("danmaku-filter", it) },
                                            danmakuPopoverExpanded = danmakuPopoverOpen,
                                            onDanmakuPopoverExpandedChange = { danmakuPopoverOpen = it },
                                            modifier = Modifier.weight(previewWeight).fillMaxSize(),
                                        )

                                        VerticalSplitter(
                                            onDelta = { dx ->
                                                val (p, i) = shiftWeights(
                                                    left = previewWeight,
                                                    right = inspectorWeight,
                                                    delta = dx / safeUpperWidthPx,
                                                    leftRange = minPreviewWeight..0.68f,
                                                    rightRange = minInspectorWeight..0.48f,
                                                )
                                                previewWeight = p
                                                inspectorWeight = i
                                            },
                                        )

                                        InspectorPanel(
                                            segments = segments,
                                            selectedIndex = selectedIndex,
                                            materialLabel = selectedMaterialLabel,
                                            onJumpTo = {
                                                val currentSegments = project?.segments.orEmpty()
                                                val idx = selectedIndex
                                                if (idx in currentSegments.indices) {
                                                    seekTo(clipOffsetOf(currentSegments, idx))
                                                }
                                            },
                                            onDelete = { deleteSelected() },
                                            onTextEditingChange = { setTextEditing("still", it) },
                                            onStillDurationChangeById = { segId, millis ->
                                                mutate { currentProject ->
                                                    val idx = currentProject.segments.indexOfFirst { it.id == segId }
                                                    val target = currentProject.segments.getOrNull(idx) as? ClipSegment.Still
                                                        ?: return@mutate currentProject
                                                    val list = currentProject.segments.toMutableList()
                                                    list[idx] = resizeSegment(target, TrimEdge.RIGHT, millis - target.durationMillis)
                                                    currentProject.copy(segments = list)
                                                }
                                            },
                                            onVideoTrimById = { segId, edge, sourceDeltaMs ->
                                                mutate { currentProject ->
                                                    val idx = currentProject.segments.indexOfFirst { it.id == segId }
                                                    val target = currentProject.segments.getOrNull(idx) as? ClipSegment.Video
                                                        ?: return@mutate currentProject
                                                    val maxOut = sourceMaxDurations[target.source] ?: Long.MAX_VALUE
                                                    val safeSpeed = sanitizeSpeed(target.speed)
                                                    val minSource = if (safeSpeed == 1f) {
                                                        MIN_VIDEO_MILLIS
                                                    } else {
                                                        ceil(MIN_VIDEO_MILLIS.toDouble() * safeSpeed.toDouble()).toLong().coerceAtLeast(1L)
                                                    }
                                                    val nextRange = when (edge) {
                                                        TrimEdge.LEFT -> {
                                                            val maxStart = (target.outMillis - minSource).coerceAtLeast(0L)
                                                            val nextIn = (target.inMillis + sourceDeltaMs).coerceIn(0L, maxStart)
                                                            ClipRange(nextIn, maxOf(target.outMillis, nextIn + minSource))
                                                        }
                                                        TrimEdge.RIGHT -> {
                                                            val maxBound = maxOut.coerceAtLeast(target.inMillis + minSource)
                                                            val nextOut = (target.outMillis + sourceDeltaMs).coerceIn(target.inMillis + minSource, maxBound)
                                                            ClipRange(target.inMillis, nextOut)
                                                        }
                                                    }
                                                    if (nextRange == target.range) return@mutate currentProject
                                                    val list = currentProject.segments.toMutableList()
                                                    list[idx] = target.copy(range = nextRange)
                                                    currentProject.copy(segments = list)
                                                }
                                            },
                                            onVideoResetTrimById = { segId ->
                                                mutate { currentProject ->
                                                    val idx = currentProject.segments.indexOfFirst { it.id == segId }
                                                    val target = currentProject.segments.getOrNull(idx) as? ClipSegment.Video
                                                        ?: return@mutate currentProject
                                                    val maxOut = sourceMaxDurations[target.source] ?: return@mutate currentProject
                                                    val fullRange = ClipRange(0L, maxOut)
                                                    if (target.range == fullRange) return@mutate currentProject
                                                    val list = currentProject.segments.toMutableList()
                                                    list[idx] = target.copy(range = fullRange)
                                                    currentProject.copy(segments = list)
                                                }
                                            },
                                            onVideoAudioSpeedChangeById = { segId, volume, muted, speed ->
                                                mutate { currentProject ->
                                                    val idx = currentProject.segments.indexOfFirst { it.id == segId }
                                                    val target = currentProject.segments.getOrNull(idx) as? ClipSegment.Video
                                                        ?: return@mutate currentProject
                                                    val cleanVol = sanitizeVolume(volume)
                                                    val cleanSpeed = sanitizeSpeed(speed)
                                                    if (target.volume == cleanVol && target.muted == muted && target.speed == cleanSpeed) {
                                                        return@mutate currentProject
                                                    }
                                                    val list = currentProject.segments.toMutableList()
                                                    list[idx] = target.copy(
                                                        volume = cleanVol,
                                                        muted = muted,
                                                        speed = cleanSpeed,
                                                    )
                                                    currentProject.copy(segments = list)
                                                }
                                            },
                                            canResetTrim = canResetSelectedTrim,
                                            canSplit = canSplitNow,
                                            onSplit = { splitAtPlayhead() },
                                            onMoveLeft = { if (selectedIndex > 0) moveSegment(selectedIndex, selectedIndex - 1) },
                                            onMoveRight = { if (selectedIndex < segments.lastIndex) moveSegment(selectedIndex, selectedIndex + 1) },
                                            subtitleRecognizing = subtitleProgress != null,
                                            selectedSegmentHasSubtitles = selectedSegmentHasSubtitles,
                                            onRecognizeSegmentSubtitles = { segId, force ->
                                                recognizeSubtitles(EditorSubtitleScope.Segment(segId), force)
                                            },
                                            activeTab = activeInspectorTab,
                                            onSelectTab = { tab ->
                                                if (tab == InspectorTab.OVERLAY && draftSubtitleStyle == null) {
                                                    draftSubtitleStyle = config.subtitleStyle
                                                }
                                                subtitleAdjusting = tab == InspectorTab.OVERLAY
                                                activeInspectorTab = tab
                                            },
                                            subtitleStyle = activeSubtitleStyle,
                                            subtitleCues = activeSubtitles,
                                            subtitleStyleDirty = subtitleStyleDirty,
                                            onSubtitleStyleChange = { style -> draftSubtitleStyle = style.sanitized() },
                                            onSaveSubtitleStyle = {
                                                val savedStyle = activeSubtitleStyle.sanitized()
                                                MonitorHost.store.updateConfig { it.copy(subtitleStyle = savedStyle) }
                                                draftSubtitleStyle = null
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, "字幕样式已保存到全局配置")
                                            },
                                            onResetSubtitleStyle = {
                                                val defaultStyle = SubtitleStyleConfig()
                                                draftSubtitleStyle = if (defaultStyle == config.subtitleStyle.sanitized()) null else defaultStyle
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Info, "已恢复默认字幕样式")
                                            },
                                            exportOptions = exportOptions,
                                            onExportOptionsChange = { exportOptions = it },
                                            onExportClick = { exportNow() },
                                            canExport = segments.isNotEmpty() && !planningExport &&
                                                job?.phase != ExportPhase.RUNNING,
                                            globalHardwareAcceleration = config.hardwareAcceleration,
                                            exportMarkedRangeOnly = exportMarkedRangeOnly,
                                            exportMarkInMs = markInMs,
                                            exportMarkOutMs = markOutMs,
                                            onClearExportRange = { clearExportMarkedRange() },
                                            modifier = Modifier.weight(inspectorWeight).fillMaxSize(),
                                        )
                                    }
                                }) { timelineSize ->
                                    // ── 通栏虚拟化时间线 ──
                                    TimelineView(
                                        segments = segments,
                                        selectedIndex = selectedIndex,
                                        playheadMsProvider = { playheadMs },
                                        pxPerSecond = pxPerSecond,
                                        magnetEnabled = magnetEnabled,
                                        canUndo = undo.canUndo,
                                        canRedo = undo.canRedo,
                                        canSplit = canSplitNow,
                                        segmentCovers = segmentCovers,
                                        coverCache = coverCache,
                                        danmakuTimestamps = danmakuTimestamps,
                                        onSelect = { index -> selectedIndex = index },
                                        onSeek = { seekTo(it) },
                                        onScrubStart = { beginTimelineScrub() },
                                        onScrubEnd = { endTimelineScrub() },
                                        onMove = { from, to -> moveSegment(from, to) },
                                        onResizeStart = {
                                            if (resizeSnapshot == null) resizeSnapshot = project?.let(::undoSnapshot)
                                        },
                                        onResize = { index, edge, delta ->
                                            val currentProject = project
                                            val target = currentProject?.segments?.getOrNull(index)
                                            if (currentProject != null && target != null) {
                                                val updated = currentProject.segments.toMutableList()
                                                val maxOut = (target as? ClipSegment.Video)
                                                    ?.let { sourceMaxDurations[it.source] }
                                                    ?: Long.MAX_VALUE
                                                updated[index] = resizeSegment(target, edge, delta, maxOutMillis = maxOut)
                                                setTimelineProject(
                                                    currentProject.copy(
                                                        segments = updated,
                                                        updatedAtMillis = System.currentTimeMillis(),
                                                    ),
                                                )
                                                dirty = true
                                            }
                                        },
                                        onResizeEnd = {
                                            val snapshot = resizeSnapshot
                                            if (snapshot != null && snapshot.project.segments != project?.segments) {
                                                undo.push(snapshot)
                                                speechCutDoc = null
                                            }
                                            resizeSnapshot = null
                                            playheadMs = playheadMs.coerceIn(0L, project?.durationMillis ?: 0L)
                                        },
                                        onZoomChange = { nextPxPerSecond ->
                                            pxPerSecond = nextPxPerSecond
                                        },
                                        onFit = { viewportPx ->
                                            timelineViewportPx = viewportPx
                                            fitTimelineToViewport(viewportPx)
                                        },
                                        onToggleMagnet = { magnetEnabled = !magnetEnabled },
                                        onSplit = { splitAtPlayhead() },
                                        onDelete = { deleteSelected() },
                                        onUndo = { undoOnce() },
                                        onRedo = { redoOnce() },
                                        onTrackBounds = { trackBounds = it },
                                        onTrackScrollPx = { trackScrollPx = it },
                                        onViewportWidthPx = { timelineViewportPx = it },
                                        onQuickSave = { saveNow(showToast = true) },
                                        externalDropInsertIndex = externalDropInsertIndex,
                                        externalDropTimeMs = externalDropTimeMs,
                                        externalDropSnapped = externalDropSnapped,
                                        onResizeFromOrigin = { index, edge, totalDeltaMs ->
                                            val originProject = resizeSnapshot?.project ?: project
                                            if (originProject != null) {
                                                if (resizeSnapshot == null) resizeSnapshot = undoSnapshot(originProject)
                                                val updated = applyResizeFromOrigin(
                                                    snapshotSegments = originProject.segments,
                                                    index = index,
                                                    edge = edge,
                                                    totalDeltaMs = totalDeltaMs,
                                                    maxOutMillisOf = { sourceMaxDurations[it.source] ?: Long.MAX_VALUE },
                                                )
                                                val latestProject = project ?: originProject
                                                if (updated != null && updated != latestProject.segments) {
                                                    setTimelineProject(
                                                        latestProject.copy(
                                                            segments = updated,
                                                            updatedAtMillis = System.currentTimeMillis(),
                                                        ),
                                                    )
                                                    dirty = true
                                                }
                                            }
                                        },
                                        altBypassOverride = altPressed,
                                        markInMs = markInMs,
                                        markOutMs = markOutMs,
                                        onMarkIn = { markIn() },
                                        onMarkOut = { markOut() },
                                        onExtractRange = { extractRangeFromMarks() },
                                        onDuplicate = { idx -> duplicateSegmentAt(idx) },
                                        onSetMarksToSegment = { idx -> setMarksToSegment(idx) },
                                        giftMarkers = giftMarkers,
                                        onGiftMarkerClick = { marker -> seekTo(marker.atMillis) },
                                        onApplyGiftRange = { marker -> applyGiftRangeToExport(marker) },
                                        modifier = timelineSize
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 字幕样式微调浮层位于顶栏下方，绝不覆盖右上角窗控按钮与「导出成片」
                    if (subtitleAdjusting) {
                        com.liverec.desktop.ui.player.SubtitleStylePanel(
                            style = activeSubtitleStyle,
                            onChange = { draftSubtitleStyle = it },
                            onSave = {
                                val savedStyle = (draftSubtitleStyle ?: config.subtitleStyle).sanitized()
                                MonitorHost.store.updateConfig { it.copy(subtitleStyle = savedStyle) }
                                draftSubtitleStyle = null
                                subtitleAdjusting = false
                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, "字幕样式已保存")
                            },
                            onCancel = {
                                draftSubtitleStyle = null
                                subtitleAdjusting = false
                            },
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }

                    // 分语义自动淡出 Toast，不永久抢占工作台垂直高度
                    AppFeedbackToastHost(
                        feedback = feedback,
                        onDismiss = { feedback = null },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }

            // 素材拖到轨道时的跟随卡片：挂在根 Overlay Box，可悬浮覆盖三栏与时间线之上
            dragGhost?.let { (item, position) ->
                val placement = externalDropPlacement
                val overTrack = placement != null
                val snapped = placement?.snapped == true
                val accentColor = when {
                    snapped -> EditorColors.SnapGuide
                    overTrack -> EditorColors.Accent
                    else -> EditorColors.Divider
                }
                val hintText = when {
                    snapped -> "松手插入 · 已吸附 ${Format.formatDuration(placement!!.timeMs)}"
                    overTrack -> "松手插入到第 ${placement!!.slotIndex + 1} 位"
                    else -> "拖到下方主轨释放"
                }
                val hintColor = when {
                    snapped -> EditorColors.SnapGuide
                    overTrack -> EditorColors.Accent
                    else -> EditorColors.TextSecondary
                }
                Column(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (position.x - editorRootOrigin.x + 12f).roundToInt(),
                                (position.y - editorRootOrigin.y + 12f).roundToInt(),
                            )
                        }
                        .widthIn(min = 132.dp, max = 220.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(EditorColors.OverlaySurface)
                        .border(
                            width = if (snapped) 1.5.dp else 1.dp,
                            color = accentColor,
                            shape = RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        color = EditorColors.TextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = hintText,
                        color = hintColor,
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

@Composable
internal fun InlineTitleField(
    initial: String,
    onCommit: (String) -> Unit,
    onCancel: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
) {
    var fieldValue by remember(initial) {
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(0, initial.length)))
    }
    var wasFocused by remember { mutableStateOf(false) }
    // 单次决议：Enter/按钮提交或 Esc 取消后，随之而来的失焦/卸载绝不再二次提交
    val finished = remember(initial) { booleanArrayOf(false) }
    val commitOnce: () -> Unit = {
        if (!finished[0]) {
            finished[0] = true
            onCommit(fieldValue.text)
        }
    }
    val cancelOnce: () -> Unit = {
        if (!finished[0]) {
            finished[0] = true
            onCancel()
        }
    }
    val focusRequester = remember { FocusRequester() }
    val shape = RoundedCornerShape(7.dp)

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        BasicTextField(
            value = fieldValue,
            onValueChange = { next ->
                val clamped = next.text.take(ClipProject.MAX_NAME_LENGTH)
                fieldValue = if (clamped.length == next.text.length) {
                    next
                } else {
                    next.copy(
                        text = clamped,
                        selection = TextRange(
                            next.selection.start.coerceAtMost(clamped.length),
                            next.selection.end.coerceAtMost(clamped.length),
                        ),
                    )
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commitOnce() }),
            textStyle = TextStyle(
                fontFamily = DesktopFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                    if (wasFocused && !state.isFocused) {
                        commitOnce()
                    }
                    wasFocused = state.isFocused
                    onFocusChanged(state.isFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            commitOnce()
                            true
                        }
                        Key.Escape -> {
                            cancelOnce()
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .clip(shape)
                        .background(EditorColors.InputBackground)
                        .border(1.1.dp, EditorColors.Accent, shape)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    inner()
                }
            },
        )
        AppTooltip("保存名称 (Enter)") {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(EditorColors.AccentSoft)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button) { commitOnce() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Check, contentDescription = "保存名称", tint = EditorColors.Accent, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun TopBarRecognizeSubtitlesButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    enabled: Boolean,
    recognizing: Boolean,
    hasSubtitles: Boolean,
    selectedSegment: SpeechCutSelectedSegmentInfo?,
    onRecognize: (EditorSubtitleScope, Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(9.dp)
    val bg = when {
        recognizing -> EditorColors.AccentSoft
        !enabled -> EditorColors.Panel
        hovered -> EditorColors.Hover
        else -> EditorColors.Panel
    }
    val border = when {
        recognizing -> EditorColors.Accent.copy(alpha = 0.58f)
        !enabled -> EditorColors.Divider.copy(alpha = 0.6f)
        else -> EditorColors.Divider
    }
    val ink = when {
        recognizing -> EditorColors.Accent
        !enabled -> EditorColors.TextSecondary.copy(alpha = 0.50f)
        hovered -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }
    val canRecognizeSelected = selectedSegment != null && selectedSegment.isVideo
    val selectedSegHint = when {
        selectedSegment == null -> "请先在时间线选中一个片段"
        !selectedSegment.isVideo -> "当前选中片段为静态图片，无语音"
        else -> "第 ${selectedSegment.index + 1} 段 · ${timecode(selectedSegment.durationMillis)}"
    }

    Box {
        AppTooltip(if (recognizing) "正在识别字幕，可在左侧剪口播面板查看进度与取消" else "直连内置字幕引擎识别全部或当前选中片段") {
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .clip(shape)
                    .background(bg)
                    .border(0.8.dp, border, shape)
                    .hoverable(interaction)
                    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = { onExpandedChange(true) },
                    )
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Subtitles,
                    contentDescription = "识别字幕",
                    tint = ink,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (recognizing) "识别中…" else "识别字幕",
                    color = ink,
                    fontSize = 11.5.sp,
                    fontWeight = if (recognizing) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(13.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { onExpandedChange(false) },
            containerColor = EditorColors.OverlaySurface,
            border = BorderStroke(0.8.dp, EditorColors.Divider),
            shape = RoundedCornerShape(10.dp),
        ) {
            DropdownMenuItem(
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("识别全部", color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text("整条时间线所有视频段（优先复用场次字幕）", color = EditorColors.TextSecondary, fontSize = 10.sp)
                    }
                },
                onClick = {
                    onExpandedChange(false)
                    onRecognize(EditorSubtitleScope.All, false)
                },
            )
            AppTooltip(if (canRecognizeSelected) "仅识别并更新当前选中片段的字幕区间" else selectedSegHint) {
                DropdownMenuItem(
                    enabled = canRecognizeSelected,
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "识别当前片段",
                                color = if (canRecognizeSelected) EditorColors.TextPrimary else EditorColors.TextSecondary.copy(alpha = 0.55f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = selectedSegHint,
                                color = EditorColors.TextSecondary.copy(alpha = if (canRecognizeSelected) 0.9f else 0.55f),
                                fontSize = 10.sp,
                                style = TabularNumberStyle,
                            )
                        }
                    },
                    onClick = {
                        val seg = selectedSegment ?: return@DropdownMenuItem
                        onExpandedChange(false)
                        onRecognize(EditorSubtitleScope.Segment(seg.segmentId), false)
                    },
                )
            }
            if (hasSubtitles) {
                HorizontalDivider(
                    color = EditorColors.Divider,
                    thickness = 0.6.dp,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
                DropdownMenuItem(
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("重新识别全部", color = EditorColors.Warning, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text("忽略场次缓存，强制重新语音识别", color = EditorColors.TextSecondary, fontSize = 10.sp)
                        }
                    },
                    onClick = {
                        onExpandedChange(false)
                        onRecognize(EditorSubtitleScope.All, true)
                    },
                )
                DropdownMenuItem(
                    enabled = canRecognizeSelected,
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "重新识别当前片段",
                                color = if (canRecognizeSelected) EditorColors.Warning else EditorColors.TextSecondary.copy(alpha = 0.55f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = selectedSegHint,
                                color = EditorColors.TextSecondary.copy(alpha = if (canRecognizeSelected) 0.9f else 0.55f),
                                fontSize = 10.sp,
                                style = TabularNumberStyle,
                            )
                        }
                    },
                    onClick = {
                        val seg = selectedSegment ?: return@DropdownMenuItem
                        onExpandedChange(false)
                        onRecognize(EditorSubtitleScope.Segment(seg.segmentId), true)
                    },
                )
            }
        }
    }
}

@Composable
private fun BurnDanmakuChip(
    checked: Boolean,
    enabled: Boolean,
    filteredOutAll: Boolean = false,
    rawCount: Int = 0,
    onToggle: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(9.dp)
    val bg = when {
        !enabled -> EditorColors.Panel
        checked -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Panel
    }
    val border = when {
        !enabled -> EditorColors.Divider.copy(alpha = 0.6f)
        checked -> EditorColors.Accent.copy(alpha = 0.58f)
        else -> EditorColors.Divider
    }
    val ink = when {
        !enabled -> EditorColors.TextSecondary.copy(alpha = 0.50f)
        checked -> EditorColors.Accent
        else -> EditorColors.TextSecondary
    }
    val tooltip = when {
        filteredOutAll -> "当前过滤规则已屏蔽全部弹幕（原始共 $rawCount 条），可在预览栏调整弹幕过滤"
        !enabled -> "当前时间线没有录制弹幕可烧录"
        checked -> "已开启同步弹幕烧录：导出成片将按当前 1:1 样式与过滤规则硬压制弹幕"
        else -> "开启后导出成片时按当前样式与过滤规则同步烧录录播弹幕"
    }
    AppTooltip(tooltip) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(shape)
                .background(bg)
                .border(0.8.dp, border, shape)
                .hoverable(interaction)
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Switch,
                    onClick = onToggle,
                )
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Subtitles,
                contentDescription = "烧录弹幕",
                tint = ink,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "烧录弹幕",
                color = ink,
                fontSize = 11.5.sp,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BurnSubtitlesChip(
    checked: Boolean,
    enabled: Boolean,
    subtitleCount: Int,
    onToggle: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(9.dp)
    val bg = when {
        !enabled -> EditorColors.Panel
        checked -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Panel
    }
    val border = when {
        !enabled -> EditorColors.Divider.copy(alpha = 0.6f)
        checked -> EditorColors.Accent.copy(alpha = 0.58f)
        else -> EditorColors.Divider
    }
    val ink = when {
        !enabled -> EditorColors.TextSecondary.copy(alpha = 0.50f)
        checked -> EditorColors.Accent
        else -> EditorColors.TextSecondary
    }
    val tooltip = when {
        !enabled -> "当前项目暂无字幕，可先点击「识别字幕」"
        checked -> "已开启字幕烧录：导出成片将硬压制当前 $subtitleCount 条项目字幕"
        else -> "开启后导出成片时硬压制当前 $subtitleCount 条项目字幕（关闭时导出为外挂/软字幕）"
    }
    AppTooltip(tooltip) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(shape)
                .background(bg)
                .border(0.8.dp, border, shape)
                .hoverable(interaction)
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Switch,
                    onClick = onToggle,
                )
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Default.ClosedCaption,
                contentDescription = "烧录字幕",
                tint = ink,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "烧录字幕",
                color = ink,
                fontSize = 11.5.sp,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SubtitleProgressBanner(
    progress: EditorSubtitleProgress,
    onOpenSpeechCut: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(EditorColors.AccentSoft)
            .border(0.7.dp, EditorColors.Accent.copy(alpha = 0.38f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = EditorColors.Accent)
            Text(
                text = "字幕识别 · ${progress.stage}",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.Accent,
            )
            Text(
                text = progress.message,
                fontSize = 11.sp,
                color = EditorColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(progress.fraction.coerceIn(0f, 1f) * 100f).toInt()}%",
                fontSize = 11.sp,
                color = EditorColors.TextSecondary,
                style = TabularNumberStyle,
            )
            DesktopSecondaryButton(
                onClick = onOpenSpeechCut,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.height(24.dp),
            ) {
                Text("查看剪口播", fontSize = 10.5.sp)
            }
            DesktopGhostButton(
                onClick = onCancel,
                danger = true,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.height(24.dp),
            ) {
                Text("取消", fontSize = 10.5.sp)
            }
        }
        LinearProgressIndicator(
            progress = { progress.fraction.coerceIn(0.04f, 1f) },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = EditorColors.Accent,
            trackColor = EditorColors.Raised,
        )
    }
}

@Composable
private fun ExportBanner(
    phase: ExportPhase,
    progress: Float,
    message: String?,
    output: File?,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenFolder: (File) -> Unit,
    onGoToExports: () -> Unit,
) {
    val (tint, title) = when (phase) {
        ExportPhase.RUNNING -> EditorColors.Accent to "正在导出成片"
        ExportPhase.COMPLETED -> EditorColors.ClipStroke to "导出完成"
        ExportPhase.FAILED -> EditorColors.Danger to "导出失败"
        ExportPhase.CANCELLED -> EditorColors.TextSecondary to "已取消"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = if (EditorColors.isDark) 0.12f else 0.10f))
            .border(0.7.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (phase == ExportPhase.RUNNING) {
                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = tint)
            }
            Text(text = title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint)
            if (!message.isNullOrBlank()) {
                Text(
                    text = message,
                    fontSize = 11.sp,
                    color = EditorColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            Text(
                text = "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                fontSize = 11.sp,
                color = EditorColors.TextSecondary,
                style = TabularNumberStyle,
            )
            when (phase) {
                ExportPhase.RUNNING -> {
                    DesktopGhostButton(
                        onClick = onCancel,
                        danger = true,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Text("取消", fontSize = 11.sp)
                    }
                }
                ExportPhase.COMPLETED -> {
                    if (output != null) {
                        DesktopSecondaryButton(
                            onClick = { onOpenFolder(output) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.height(26.dp),
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("打开目录", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    DesktopSecondaryButton(
                        onClick = onGoToExports,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Icon(Icons.Default.MovieFilter, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("查看导出作品", fontSize = 11.sp, maxLines = 1)
                    }
                    DesktopGhostButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Text("收起", fontSize = 11.sp)
                    }
                }
                else -> {
                    DesktopGhostButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Text("收起", fontSize = 11.sp)
                    }
                }
            }
        }
        if (phase == ExportPhase.RUNNING) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                color = tint,
                trackColor = tint.copy(alpha = 0.18f),
            )
        }
    }
}

@Composable
internal fun ClipAiHighlightsAction(hasVideo: Boolean, onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    DesktopGhostButton(
        enabled = availability.enabled && hasVideo,
        onClick = { if (availability.enabled && hasVideo) onClick() },
        contentPadding = PaddingValues(horizontal = 8.dp),
        modifier = Modifier.height(30.dp),
    ) {
        Text(availability.actionLabel, fontSize = 11.5.sp, maxLines = 1)
    }
}
