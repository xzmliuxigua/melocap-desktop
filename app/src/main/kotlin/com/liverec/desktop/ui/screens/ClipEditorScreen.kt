package com.liverec.desktop.ui.screens
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.danmaku.shiftTimestampsForDensity
import com.liverec.desktop.data.ClipEditorLayoutPrefs
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipMaterialResolver
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipProjectStore.WriteResult
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipAspectRatio
import com.liverec.desktop.editing.ClipAudioSegment
import com.liverec.desktop.editing.ClipCanvasSettings
import com.liverec.desktop.editing.ClipColorAdjust
import com.liverec.desktop.editing.ClipEditorSessionState
import com.liverec.desktop.editing.ClipMarker
import com.liverec.desktop.editing.ClipPipOverlay
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.ClipTextOverlay
import com.liverec.desktop.editing.ClipTransformSettings
import com.liverec.desktop.editing.ClipTransition
import com.liverec.desktop.editing.DEFAULT_PIP_OVERLAY_MILLIS
import com.liverec.desktop.editing.DEFAULT_TEXT_OVERLAY_MILLIS
import com.liverec.desktop.editing.resolveActiveTransition
import com.liverec.desktop.editing.resolveCanvasDimensions
import com.liverec.desktop.editing.sanitizeClipColorAdjust
import com.liverec.desktop.editing.sanitizeClipMarker
import com.liverec.desktop.editing.sanitizeClipPipOverlay
import com.liverec.desktop.editing.sanitizeClipTextOverlay
import com.liverec.desktop.editing.sanitizeClipTransform
import com.liverec.desktop.editing.sanitizeClipTransition
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.EditorHost
import com.liverec.desktop.editing.EditorHostRegistry
import com.liverec.desktop.editing.EditorReloadIpc
import com.liverec.desktop.editing.MainEditKind
import com.liverec.desktop.editing.bindAnchorAt
import com.liverec.desktop.editing.remapConnectedClipsForProject
import com.liverec.desktop.ui.editing.SourceRangeDialog
import com.liverec.desktop.editing.EditorSubtitleProgress
import com.liverec.desktop.editing.EditorSubtitleScope
import com.liverec.desktop.editing.ExportAudioSlice
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.editing.SpeechCutApplyResult
import com.liverec.desktop.editing.SpeechCutDocument
import com.liverec.desktop.editing.SpeechCutOptions
import com.liverec.desktop.editing.AudioWaveformCache
import com.liverec.desktop.editing.DEFAULT_NEW_SUBTITLE_MILLIS
import com.liverec.desktop.editing.EditorSubtitleItem
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS
import com.liverec.desktop.editing.UndoStack
import com.liverec.desktop.editing.WaveformPeaks
import com.liverec.desktop.editing.addCueAt
import com.liverec.desktop.editing.adjacentSeamMillis
import com.liverec.desktop.editing.canSplitCueAt
import com.liverec.desktop.editing.deleteCue
import com.liverec.desktop.editing.exportEditorItemsToSrt
import com.liverec.desktop.editing.importSrtToEditorItems
import com.liverec.desktop.editing.mergeWithNextCue
import com.liverec.desktop.editing.moveCue
import com.liverec.desktop.editing.shiftAllCues
import com.liverec.desktop.editing.splitCueAt
import com.liverec.desktop.editing.syncSubtitleItems
import com.liverec.desktop.editing.trimCue
import com.liverec.desktop.editing.unwrapSubtitleCues
import com.liverec.desktop.editing.updateCueText
import com.liverec.desktop.editing.updateCueTiming
import com.liverec.desktop.editing.appendClipSegment
import com.liverec.desktop.editing.applySpeechCut
import com.liverec.desktop.editing.buildSpeechCutDocument
import com.liverec.desktop.editing.canSplitAt
import com.liverec.desktop.editing.canTrimSegmentAtPlayhead
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.editing.clearProjectSubtitles
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.collectEntryCutRanges
import com.liverec.desktop.editing.collectFillerCutRanges
import com.liverec.desktop.editing.collectSilenceCutRanges
import com.liverec.desktop.editing.deleteSegment
import com.liverec.desktop.editing.deleteSegmentsByIds
import com.liverec.desktop.editing.duplicateSegmentsByIds
import com.liverec.desktop.editing.extractVideoFramePng
import com.liverec.desktop.editing.importExternalMedia
import com.liverec.desktop.editing.insertAtTime
import com.liverec.desktop.editing.loadProjectSubtitles
import com.liverec.desktop.editing.planExport
import com.liverec.desktop.editing.preserveDeletedSpeechCutEntries
import com.liverec.desktop.editing.projectGiftMarkers
import com.liverec.desktop.editing.projectSliceDanmakuItems
import com.liverec.desktop.editing.projectSubtitlesFile
import com.liverec.desktop.editing.recognizeTimelineSubtitles
import com.liverec.desktop.editing.BuiltInSfxItem
import com.liverec.desktop.editing.ClipAudioDucking
import com.liverec.desktop.editing.ClipAudioEnhance
import com.liverec.desktop.editing.ClipCompoundClip
import com.liverec.desktop.editing.ClipKeyframes
import com.liverec.desktop.editing.ClipSpeedCurve
import com.liverec.desktop.editing.CompoundClipsLogic
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.SfxSynthesizer
import com.liverec.desktop.editing.reorderSegments
import com.liverec.desktop.editing.reorderSegmentsGroup
import com.liverec.desktop.editing.reprojectTimelineMillisAfterCuts
import com.liverec.desktop.editing.resizeSegment
import com.liverec.desktop.editing.scaledDurationMillis
import com.liverec.desktop.editing.reprojectCuesAfterCuts
import com.liverec.desktop.editing.resolvePlayheadSegment
import com.liverec.desktop.editing.sanitizeClipAudioSegment
import com.liverec.desktop.editing.sanitizeFadePair
import com.liverec.desktop.editing.sanitizeSpeed
import com.liverec.desktop.editing.sanitizeVolume
import com.liverec.desktop.editing.saveProjectSubtitles
import com.liverec.desktop.editing.toggleSegmentsDisabledByIds
import com.liverec.desktop.editing.toggleSegmentsMutedByIds
import com.liverec.desktop.editing.segmentTimelineRangeOf
import com.liverec.desktop.editing.splitSegment
import com.liverec.desktop.editing.splitSegmentsAtSpeechBoundary
import com.liverec.desktop.editing.toggleSegmentDisabled
import com.liverec.desktop.editing.toggleSegmentMuted
import com.liverec.desktop.editing.toggleSegmentReversed
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.editing.trimSegmentToPlayhead
import com.liverec.desktop.editing.validateEditorSubtitleConfig
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleRange
import com.liverec.desktop.translate.remapCues
import com.liverec.desktop.translate.sliceCues
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.GuideDemoEditorSession
import com.liverec.desktop.ui.guide.GuideDemoFixtures
import com.liverec.desktop.ui.guide.GuideDemoStageOverlay
import com.liverec.desktop.ui.guide.LocalGuideAnchorRegistry
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.editing.ClipEditorWindowController
import com.liverec.desktop.ui.editing.DanmakuControlPanel
import com.liverec.desktop.ui.editing.LocalClipEditorWindowActions
import com.liverec.desktop.ui.editing.TransientEditorHandoff
import com.liverec.desktop.ui.editing.EditorLeftPanelMode
import com.liverec.desktop.ui.editing.EditorLeftPanelModeSwitch
import com.liverec.desktop.ui.editing.EditorShortcut
import com.liverec.desktop.ui.editing.EditorToolMode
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
import com.liverec.desktop.ui.editing.MaterialLibrarySessionState
import com.liverec.desktop.ui.editing.MaterialTab
import com.liverec.desktop.ui.editing.EmptyPreviewImageFlow
import com.liverec.desktop.ui.components.DesktopNativeFileDialog
import com.liverec.desktop.ui.editing.PreviewPanel
import com.liverec.desktop.ui.editing.PreviewPlayer
import com.liverec.desktop.ui.editing.slicesDifferOnlyByAudio
import com.liverec.desktop.ui.editing.computeScrubLocalMillis
import com.liverec.desktop.ui.editing.computeVideoFadeAlpha
import com.liverec.desktop.ui.editing.SUPPORTED_AUDIO_EXTENSIONS
import com.liverec.desktop.ui.editing.SUPPORTED_IMAGE_EXTENSIONS
import com.liverec.desktop.ui.editing.SUPPORTED_VIDEO_EXTENSIONS
import com.liverec.desktop.ui.editing.SpeechCutPanel
import com.liverec.desktop.ui.editing.SpeechCutSessionState
import com.liverec.desktop.ui.editing.SpeechCutSelectedSegmentInfo
import com.liverec.desktop.ui.editing.TimelineMetrics
import com.liverec.desktop.ui.editing.TimelineThumbnailCache
import com.liverec.desktop.ui.editing.TimelineView
import com.liverec.desktop.ui.editing.VerticalSplitter
import com.liverec.desktop.ui.editing.addedMaterialIds
import com.liverec.desktop.ui.editing.buildPreviewDuckingEnvelope
import com.liverec.desktop.ui.editing.catalogTabOf
import com.liverec.desktop.ui.editing.clampStageFraction
import com.liverec.desktop.ui.editing.clampThreeColumnWeights
import com.liverec.desktop.ui.editing.clipExportBlockingReason
import com.liverec.desktop.ui.editing.deleteUnusedProjectMedia
import com.liverec.desktop.ui.editing.dragLeftPanelSplitter
import com.liverec.desktop.ui.editing.dragRightPanelSplitter
import com.liverec.desktop.ui.editing.evaluatePreviewTransformAtPlayhead
import com.liverec.desktop.ui.editing.importCubeLutToProjectDir
import com.liverec.desktop.ui.editing.loadProjectMedia
import com.liverec.desktop.ui.editing.loadRecordingMaterials
import com.liverec.desktop.ui.editing.localizeEditorSubtitleMessage
import com.liverec.desktop.ui.editing.localizeEditorSubtitleStage
import com.liverec.desktop.ui.editing.minTimelineHeightDp
import com.liverec.desktop.ui.editing.rememberCoverFrameCache
import com.liverec.desktop.ui.editing.resolveVisibleThreeColumnWeights
import com.liverec.desktop.ui.editing.splitAudioSegmentAtTimelineMillis
import com.liverec.desktop.ui.editing.timecode
import com.liverec.desktop.ui.editing.updateAudioDuckingInProject
import com.liverec.desktop.ui.editing.updateAudioEnhanceInProject
import com.liverec.desktop.ui.editing.updateAudioKeyframesInProject
import com.liverec.desktop.ui.editing.updateSegmentKeyframesInProject
import com.liverec.desktop.ui.editing.updateVideoAudioEnhanceInProject
import com.liverec.desktop.ui.editing.updateVideoSpeedCurveInProject
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 用于在页面离开或切出组合树时兜底落盘，避免阻塞 UI 线程或因作用域取消丢改动。 */
private val editorSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private data class SessionDanmakuCacheKey(
    val dirPath: String,
    val fileSize: Long,
    val lastModified: Long,
)

private data class PlannedPreviewTimeline(
    val segments: List<ClipSegment> = emptyList(),
    val slices: List<ExportSlice> = emptyList(),
)

private fun structuralTimelineSegmentsEqual(a: List<ClipSegment>?, b: List<ClipSegment>?): Boolean {
    if (a === b) return true
    if (a == null || b == null || a.size != b.size) return false
    for (i in a.indices) {
        val s1 = a[i]
        val s2 = b[i]
        if (s1.id != s2.id || s1.source != s2.source || s1.disabled != s2.disabled) return false
        when {
            s1 is ClipSegment.Still && s2 is ClipSegment.Still ->
                if (s1.durationMillis != s2.durationMillis) return false
            s1 is ClipSegment.Video && s2 is ClipSegment.Video ->
                if (s1.range != s2.range || s1.speed != s2.speed || s1.reversed != s2.reversed || s1.speedCurve != s2.speedCurve) return false
            else -> return false
        }
    }
    return true
}

private fun structuralPreviewSignature(segments: List<ClipSegment>): String =
    segments.joinToString("|") { seg ->
        when (seg) {
            is ClipSegment.Still -> "${seg.id}:${seg.source.ref}:${seg.disabled}:${seg.durationMillis}:S"
            is ClipSegment.Video -> "${seg.id}:${seg.source.ref}:${seg.disabled}:${seg.inMillis}-${seg.outMillis}:${seg.speed}:${seg.reversed}:${seg.speedCurve?.hashCode() ?: 0}"
        }
    }

private fun mapSliceAudioBySegmentIntervals(
    slices: List<ExportSlice>,
    segments: List<ClipSegment>,
): List<ExportSlice> {
    if (slices.isEmpty() || segments.isEmpty()) return slices
    var segIdx = 0
    var segStart = 0L
    var segEnd = segments[0].durationMillis
    val segBySlice = slices.map { slice ->
        while (segIdx < segments.lastIndex && slice.atMillis >= segEnd) {
            segStart = segEnd
            segIdx++
            segEnd = segStart + segments[segIdx].durationMillis
        }
        segIdx
    }
    return slices.mapIndexed { i, slice ->
        val idx = segBySlice[i]
        val seg = segments.getOrNull(idx)
        if (seg is ClipSegment.Still) {
            slice.copy(transform = seg.transform, colorAdjust = seg.colorAdjust, keyframes = seg.keyframes)
        } else if (seg !is ClipSegment.Video) {
            slice
        } else {
            val isFirstOfSeg = i == 0 || segBySlice[i - 1] != idx
            val isLastOfSeg = i == slices.lastIndex || segBySlice[i + 1] != idx
            val sameSegSingle = isFirstOfSeg && isLastOfSeg
            val (vIn, vOut) = if (sameSegSingle) {
                sanitizeFadePair(seg.fadeInMillis, seg.fadeOutMillis, slice.durationMillis)
            } else {
                (if (isFirstOfSeg) seg.fadeInMillis.coerceIn(0L, slice.durationMillis) else 0L) to
                    (if (isLastOfSeg) seg.fadeOutMillis.coerceIn(0L, slice.durationMillis) else 0L)
            }
            val (aIn, aOut) = if (sameSegSingle) {
                sanitizeFadePair(seg.audioFadeInMillis, seg.audioFadeOutMillis, slice.durationMillis)
            } else {
                (if (isFirstOfSeg) seg.audioFadeInMillis.coerceIn(0L, slice.durationMillis) else 0L) to
                    (if (isLastOfSeg) seg.audioFadeOutMillis.coerceIn(0L, slice.durationMillis) else 0L)
            }
            slice.copy(
                volume = seg.volume,
                muted = seg.muted,
                fadeInMillis = vIn,
                fadeOutMillis = vOut,
                audioFadeInMillis = aIn,
                audioFadeOutMillis = aOut,
                transform = seg.transform,
                colorAdjust = seg.colorAdjust,
                audioEnhance = seg.audioEnhance,
                keyframes = if (sameSegSingle) seg.keyframes else slice.keyframes,
            )
        }
    }
}

/**
 * 剪辑工作台会话级弹幕缓存：按 `(sessionDir, fileSize, mtime)` 复用原始弹幕列表与场次平台，
 * 避免微调时间线或拖动弹幕样式/过滤滑块时反复从磁盘重读数万行 `danmaku.jsonl`。
 */
private object EditorSessionDanmakuCache {
    private const val MAX_SESSIONS = 4
    private val lock = Any()
    private val itemsByKey = object : LinkedHashMap<SessionDanmakuCacheKey, List<DanmakuItem>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SessionDanmakuCacheKey, List<DanmakuItem>>?): Boolean =
            size > MAX_SESSIONS
    }
    private val platformByKey = object : LinkedHashMap<SessionDanmakuCacheKey, PlatformId?>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SessionDanmakuCacheKey, PlatformId?>?): Boolean =
            size > MAX_SESSIONS
    }

    fun readDanmaku(dir: File): List<DanmakuItem> {
        val file = DanmakuStore.fileOf(dir)
        if (!file.isFile || file.length() <= 0L) return emptyList()
        val key = SessionDanmakuCacheKey(dir.absolutePath, file.length(), file.lastModified())
        synchronized(lock) { itemsByKey[key]?.let { return it } }
        val loaded = DanmakuStore.read(dir)
        synchronized(lock) { itemsByKey[key] = loaded }
        return loaded
    }

    fun readPlatform(dir: File): PlatformId? {
        val metaFile = File(dir, "session.json")
        val key = if (metaFile.isFile) {
            SessionDanmakuCacheKey(dir.absolutePath, metaFile.length(), metaFile.lastModified())
        } else {
            SessionDanmakuCacheKey(dir.absolutePath, -1L, -1L)
        }
        synchronized(lock) {
            if (platformByKey.containsKey(key)) return platformByKey[key]
        }
        val platform = SessionMetaStore.read(dir)?.platform
        synchronized(lock) { platformByKey[key] = platform }
        return platform
    }
}

private fun editingSessionPaths(rootDir: File, project: ClipProject?): Set<Path> {
    if (project == null) return emptySet()
    val out = LinkedHashSet<Path>()
    fun collect(source: ClipSource) {
        if (source.kind != ClipSourceKind.SESSION) return
        runCatching { RecordingStorage.resolveRelative(rootDir, source.ref)?.toPath() }.getOrNull()?.let { out.add(it) }
    }
    project.segments.forEach { collect(it.source) }
    project.audioSegments.forEach { collect(it.source) }
    project.pipOverlays.forEach { collect(it.source) }
    return out
}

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
    language: AppLanguage = AppLanguage.ZH_CN,
): EditorSpeechCutPreparation {
    if (projectSubtitlesStale) {
        return EditorSpeechCutPreparation(warning = I18nCatalog.tr(language, "时间线已手动调整，请重新识别字幕后再剪口播"))
    }
    if (document.utterances.isEmpty()) {
        return EditorSpeechCutPreparation(warning = I18nCatalog.tr(language, "请先点击上方「识别字幕」识别口播内容"))
    }
    val result = applySpeechCut(segments, cues, document, cutRanges, options)
    if (result.segments.isEmpty()) {
        return EditorSpeechCutPreparation(warning = I18nCatalog.tr(language, "该操作将清空全部时间线片段，已拦截保护草稿"))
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
                    val clampedLen = length.coerceAtMost(ClipProject.MAX_STILL_MILLIS)
                    result += segment.copy(
                        durationMillis = clampedLen,
                        transitionOut = if (localEnd == duration) segment.transitionOut else null,
                        keyframes = segment.keyframes.trimRange(localStart, clampedLen),
                    )
                }
            }
            is ClipSegment.Video -> {
                val outputLength = localEnd - localStart
                if (outputLength < MIN_VIDEO_MILLIS) continue
                val totalSrc = (segment.outMillis - segment.inMillis).coerceAtLeast(1L)
                val curve = segment.speedCurve
                val (sourceStart, sourceEnd, subCurve, outDur, valid) = if (curve != null) {
                    val srcOffStart = segment.timelineOffsetToSourceMillis(localStart)
                    val srcOffEnd = if (localEnd == duration) {
                        totalSrc
                    } else {
                        segment.timelineOffsetToSourceMillis(localEnd).coerceIn(srcOffStart, totalSrc)
                    }
                    val (sStart, sEnd) = if (segment.reversed) {
                        val se = (segment.outMillis - srcOffStart).coerceIn(segment.inMillis, segment.outMillis)
                        val ss = (segment.outMillis - srcOffEnd).coerceIn(segment.inMillis, se)
                        ss to se
                    } else {
                        val ss = (segment.inMillis + srcOffStart).coerceIn(segment.inMillis, segment.outMillis)
                        val se = (segment.inMillis + srcOffEnd).coerceIn(ss, segment.outMillis)
                        ss to se
                    }
                    val slicedCurve = curve.sliceForSubRange(
                        uStart = (srcOffStart.toDouble() / totalSrc.toDouble()).toFloat(),
                        uEnd = (srcOffEnd.toDouble() / totalSrc.toDouble()).toFloat(),
                        reversed = false,
                    )
                    val slicedDur = slicedCurve.outputDurationMillis((sEnd - sStart).coerceAtLeast(0L))
                    Tuple5(sStart, sEnd, slicedCurve as ClipSpeedCurve?, slicedDur, sEnd > sStart && slicedDur >= MIN_VIDEO_MILLIS)
                } else {
                    val speed = sanitizeSpeed(segment.speed).toDouble()
                    val (sStart, sEnd) = if (segment.reversed) {
                        val srcEnd = (segment.outMillis - (localStart * speed).roundToLong())
                            .coerceIn(segment.inMillis, segment.outMillis)
                        val srcStart = if (localEnd == duration) {
                            segment.inMillis
                        } else {
                            (segment.outMillis - (localEnd * speed).roundToLong()).coerceIn(segment.inMillis, srcEnd)
                        }
                        srcStart to srcEnd
                    } else {
                        val srcStart = (segment.inMillis + (localStart * speed).roundToLong())
                            .coerceIn(segment.inMillis, segment.outMillis)
                        val srcEnd = if (localEnd == duration) segment.outMillis else {
                            (segment.inMillis + (localEnd * speed).roundToLong()).coerceIn(srcStart, segment.outMillis)
                        }
                        srcStart to srcEnd
                    }
                    val minSourceLength = ceil(MIN_VIDEO_MILLIS.toDouble() * speed).toLong().coerceAtLeast(1L)
                    val dur = scaledDurationMillis(sEnd - sStart, sanitizeSpeed(segment.speed))
                    Tuple5(sStart, sEnd, null as ClipSpeedCurve?, dur, sEnd - sStart >= minSourceLength)
                }
                if (valid) {
                    val keepFadeIn = localStart == 0L
                    val keepFadeOut = localEnd == duration
                    val (vIn, vOut) = sanitizeFadePair(
                        if (keepFadeIn) segment.fadeInMillis else 0L,
                        if (keepFadeOut) segment.fadeOutMillis else 0L,
                        outDur,
                    )
                    val (aIn, aOut) = sanitizeFadePair(
                        if (keepFadeIn) segment.audioFadeInMillis else 0L,
                        if (keepFadeOut) segment.audioFadeOutMillis else 0L,
                        outDur,
                    )
                    result += segment.copy(
                        range = ClipRange(sourceStart, sourceEnd),
                        fadeInMillis = vIn,
                        fadeOutMillis = vOut,
                        audioFadeInMillis = aIn,
                        audioFadeOutMillis = aOut,
                        transitionOut = if (keepFadeOut) segment.transitionOut else null,
                        speedCurve = subCurve,
                        keyframes = segment.keyframes.trimRange(localStart, outDur),
                    )
                }
            }
        }
    }
    return result
}

/** 将覆盖全时间线的字幕剔除已禁用片段空洞，重映射至仅包含启用片段的导出时间轴。 */
internal fun remapSubtitlesForEnabledSegments(
    cues: List<SubtitleCue>,
    segments: List<ClipSegment>,
): List<SubtitleCue> {
    if (cues.isEmpty() || segments.none { it.disabled }) return cues
    val ranges = ArrayList<SubtitleRange>(segments.size)
    var srcCursor = 0L
    var outCursor = 0L
    for (seg in segments) {
        val dur = seg.durationMillis.coerceAtLeast(0L)
        if (!seg.disabled && dur > 0L) {
            ranges += SubtitleRange(startMillis = srcCursor, endMillis = srcCursor + dur, atMillis = outCursor)
            outCursor += dur
        }
        srcCursor += dur
    }
    if (ranges.isEmpty()) return emptyList()
    return remapCues(cues, ranges)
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
 * - 非 `EXIT_TEXT_EDIT` 命令在预览阶段即刻消费，并记录已消费的 `KeyDown`，在对应 `KeyUp` 到来时一并吞掉；
 *   尤其对 `Key.Spacebar`，非输入态下无论之前焦点是否在工具栏/属性栏按钮上，均吞掉 `KeyUp` 防止 Compose 1.7 `clickable` 误激活删除按钮；
 * - 文本输入态下的 `Esc` (`EXIT_TEXT_EDIT`) 放行给聚焦输入框先自行处理（改名取消 / 搜索清空），
 *   仅当子树均未消费时才在冒泡阶段触发兜底退出文本编辑。
 */
internal fun Modifier.editorRootKeyShortcuts(
    enabled: Boolean,
    textEditing: Boolean,
    onShortcut: (EditorShortcut) -> Unit,
): Modifier = composed {
    val currentEnabled by rememberUpdatedState(enabled)
    val currentTextEditing by rememberUpdatedState(textEditing)
    val currentOnShortcut by rememberUpdatedState(onShortcut)
    val consumedDownKeys = remember { HashSet<Key>() }

    LaunchedEffect(enabled, textEditing) {
        if (!enabled || textEditing) consumedDownKeys.clear()
    }

    fun resolveKeyDown(event: KeyEvent): EditorShortcut? {
        if (!currentEnabled || event.type != KeyEventType.KeyDown) return null
        return EditorShortcut.resolveKey(
            key = event.key,
            ctrl = event.isCtrlPressed,
            shift = event.isShiftPressed,
            textEditing = currentTextEditing,
            alt = event.isAltPressed,
        )
    }

    this
        .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyUp) {
                if (consumedDownKeys.remove(event.key)) return@onPreviewKeyEvent true
                if (
                    currentEnabled &&
                    !currentTextEditing &&
                    !event.isCtrlPressed &&
                    !event.isAltPressed &&
                    !event.isShiftPressed &&
                    event.key == Key.Spacebar
                ) {
                    return@onPreviewKeyEvent true
                }
                return@onPreviewKeyEvent false
            }
            val shortcut = resolveKeyDown(event) ?: return@onPreviewKeyEvent false
            if (shortcut == EditorShortcut.EXIT_TEXT_EDIT) return@onPreviewKeyEvent false
            consumedDownKeys.add(event.key)
            currentOnShortcut(shortcut)
            true
        }
        .onKeyEvent { event ->
            val shortcut = resolveKeyDown(event)
            if (shortcut == EditorShortcut.EXIT_TEXT_EDIT) {
                currentOnShortcut(shortcut)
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
    showSubtitleTrack: Boolean = false,
    preferredFraction: Float = ClipEditorLayoutPrefs.DEFAULT_STAGE_FRACTION,
    onPreferredFractionChange: ((Float) -> Unit)? = null,
    stage: @Composable (Modifier) -> Unit,
    timeline: @Composable (Modifier) -> Unit,
) {
    var internalFraction by remember { mutableFloatStateOf(preferredFraction) }
    val activePreferredFraction = if (onPreferredFractionChange != null) preferredFraction else internalFraction
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val dividerHeight = EditorDimens.Seam
    val minStageHeight = 160.dp
    val minTimelineHeight = (minTimelineHeightDp(hasDanmaku, showSubtitleTrack = showSubtitleTrack) + if (hasGiftMarkers) 28f else 0f).dp
    BoxWithConstraints(modifier.fillMaxSize()) {
        val netHeightPx = (constraints.maxHeight - with(density) { dividerHeight.roundToPx() }).toFloat()
        val minTimelinePx = with(density) { minTimelineHeight.roundToPx().toFloat() }
        val minStagePx = with(density) { minStageHeight.roundToPx().toFloat() }
        val compact = netHeightPx < minStagePx + minTimelinePx
        fun stageWeight(requested: Float) =
            clampStageFraction(requested, netHeightPx, minTimelinePx).coerceAtLeast(minStagePx / netHeightPx)
        val fraction = if (compact) null else stageWeight(activePreferredFraction)
        Column(Modifier.fillMaxSize().then(if (compact) Modifier.verticalScroll(scroll) else Modifier)) {
            stage(if (fraction == null) Modifier.height(minStageHeight) else Modifier.weight(fraction))
            if (fraction == null) {
                Spacer(Modifier.height(dividerHeight))
            } else {
                HorizontalSplitter(
                    onDelta = { dy ->
                        val nextFraction = stageWeight(stageWeight(activePreferredFraction) + dy / netHeightPx)
                        internalFraction = nextFraction
                        onPreferredFractionChange?.invoke(nextFraction)
                    },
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
    demoSession: GuideDemoEditorSession? = null,
    guideForceSpeechCut: Boolean = false,
    editorHost: EditorHost? = null,
) {
    val activeHost = editorHost ?: EditorHostRegistry.current()
    val isStandaloneHost = activeHost.isStandalone
    val isDemo = demoSession != null
    val guideActive = LocalGuideAnchorRegistry.current?.activeTourRunning == true
    val modalBlurCount = LocalModalBlurTracker.current.activeCount
    val suppressEditorKeys = guideActive || modalBlurCount > 0
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val latestLanguage by rememberUpdatedState(language)
    val activeProjectId by rememberUpdatedState(projectId)
    val standaloneConfigState = remember { MutableStateFlow(com.liverec.desktop.data.MonitorConfig()) }
    val config by (if (isStandaloneHost) standaloneConfigState else MonitorHost.config).collectAsState()
    val resolvedFfmpegPath by produceState<String?>(initialValue = null, key1 = config.ffmpegPath, key2 = isDemo, key3 = activeHost) {
        if (isDemo) {
            value = null
        } else {
            value = withContext(Dispatchers.IO) {
                if (isStandaloneHost) activeHost.resolveFfmpegPath()
                else FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
            }
        }
    }
    val ffmpegPath = resolvedFfmpegPath ?: config.ffmpegPath
    val editorRoot = remember(projectId, activeHost) { activeHost.recordingsRoot() }
    val store = remember(activeHost) { activeHost.projectsStore() }
    val projectDir = remember(projectId, activeHost) { activeHost.projectDir(projectId) }
    val subtitlePersister = remember(projectDir, isDemo) {
        if (isDemo) null
        else editorSubtitlePersisters.computeIfAbsent(projectDir.absolutePath) {
            EditorSubtitlePersistenceCoordinator(projectDir)
        }
    }
    val resolver = remember(editorRoot, projectDir, resolvedFfmpegPath, isDemo) {
        if (isDemo) null
        else resolvedFfmpegPath?.let { path -> ClipMaterialResolver(editorRoot, projectDir) { path } }
    }
    val projectsRootKey = remember(activeHost) {
        MediaScreenCache.rootKeyFor(EditingStorage.projectsRootOf(activeHost.editingRoot()))
    }
    val coverCache = rememberCoverFrameCache(File(projectDir, ".cache/covers"))
    val previewPlayer = remember(projectId, resolvedFfmpegPath, isDemo) {
        if (isDemo) null
        else resolvedFfmpegPath?.let { PreviewPlayer(it) }
    }
    val demoFrameFlow = remember(demoSession) {
        MutableStateFlow<ImageBitmap?>(if (demoSession != null) GuideDemoFixtures.demoBackdropBitmap() else null)
    }
    var demoPlaying by remember(demoSession) { mutableStateOf(false) }
    var demoDanmakuStyle by remember(demoSession) {
        mutableStateOf(DanmakuStyleConfig(showNormal = true, showSuperChat = true).sanitized())
    }
    var demoDanmakuFilter by remember(demoSession) {
        mutableStateOf(DanmakuFilterConfig(collapseDuplicates = false).sanitized())
    }
    var demoSubtitleStyle by remember(demoSession) { mutableStateOf(config.subtitleStyle.sanitized()) }
    val effectiveDanmakuStyle = if (isDemo) demoDanmakuStyle else config.danmakuStyle
    val effectiveDanmakuFilter = if (isDemo) demoDanmakuFilter else config.danmakuFilter
    val effectiveSubtitleStyle = if (isDemo) demoSubtitleStyle else config.subtitleStyle
    val updateEditorDanmakuStyle: (DanmakuStyleConfig) -> Unit = { next ->
        val clean = next.sanitized()
        if (isDemo) demoDanmakuStyle = clean
        else if (isStandaloneHost) standaloneConfigState.value = standaloneConfigState.value.copy(danmakuStyle = clean)
        else MonitorHost.store.updateConfig { it.copy(danmakuStyle = clean) }
    }
    val updateEditorDanmakuFilter: (DanmakuFilterConfig) -> Unit = { next ->
        val clean = next.sanitized()
        if (isDemo) demoDanmakuFilter = clean
        else if (isStandaloneHost) standaloneConfigState.value = standaloneConfigState.value.copy(danmakuFilter = clean, filterDuplicateDanmaku = clean.collapseDuplicates)
        else MonitorHost.store.updateConfig {
            it.copy(
                danmakuFilter = clean,
                filterDuplicateDanmaku = clean.collapseDuplicates,
            )
        }
    }
    val updateEditorSubtitleStyle: (SubtitleStyleConfig) -> Unit = { next ->
        val clean = next.sanitized()
        if (isDemo) demoSubtitleStyle = clean
        else if (isStandaloneHost) standaloneConfigState.value = standaloneConfigState.value.copy(subtitleStyle = clean)
        else MonitorHost.store.updateConfig { it.copy(subtitleStyle = clean) }
    }
    val emptyPlayingFlow = remember { MutableStateFlow(false) }
    val previewPlaying by (previewPlayer?.playing ?: emptyPlayingFlow).collectAsState()
    val effectivePlaying = if (isDemo) demoPlaying else previewPlaying
    val emptyShuttleFlow = remember { MutableStateFlow(0f) }
    val shuttleSpeed by (previewPlayer?.shuttleSpeed ?: emptyShuttleFlow).collectAsState()

    var project by remember(projectId, demoSession) { mutableStateOf(demoSession?.project) }
    var timelineRevision by remember(projectId) { mutableLongStateOf(0L) }
    var subtitlesTimelineRevision by remember(projectId) { mutableStateOf<Long?>(null) }
    var loading by remember(projectId, isDemo) { mutableStateOf(!isDemo) }
    var selectedIndex by remember(projectId) { mutableIntStateOf(0) }
    var selectedIds by remember(projectId) { mutableStateOf<Set<String>>(emptySet()) }
    var selectionAnchorIndex by remember(projectId) { mutableIntStateOf(0) }
    val playheadMsState = remember(projectId, demoSession) {
        mutableLongStateOf(if (demoSession != null) GuideDemoFixtures.DEMO_INITIAL_POSITION_MS else 0L)
    }
    val readPlayheadMs = remember(playheadMsState) { { playheadMsState.longValue } }
    val stableInspectorHost = remember(projectId) { StableInspectorHost() }
    var pxPerSecond by remember(projectId) { mutableFloatStateOf(TimelineMetrics.DEFAULT_PX_PER_SECOND) }
    var magnetEnabled by remember { mutableStateOf(true) }
    var altPressed by remember(projectId) { mutableStateOf(false) }
    var kKeyPressed by remember(projectId) { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            altPressed = false
            kKeyPressed = false
        }
    }
    var exportOptions by remember(projectId) { mutableStateOf(ClipExportOptions(burnGiftBanners = false)) }
    var activeInspectorTab by remember(projectId) { mutableStateOf(InspectorTab.CLIP) }
    var markInMs by remember(projectId) { mutableStateOf<Long?>(null) }
    var markOutMs by remember(projectId) { mutableStateOf<Long?>(null) }
    var exportMarkedRangeOnly by remember(projectId) { mutableStateOf(false) }
    var showGiftHighlights by remember(projectId, isDemo) { mutableStateOf(isDemo) }
    var giftHighlightsUserToggled by remember(projectId, isDemo) { mutableStateOf(isDemo) }
    var showDanmaku by remember(projectId) { mutableStateOf(true) }
    var showSubtitles by remember(projectId) { mutableStateOf(true) }
    var danmakuPopoverOpen by remember(projectId) { mutableStateOf(false) }
    var shortcutHelpOpen by remember(projectId) { mutableStateOf(false) }
    var highlightSource by remember(projectId) { mutableStateOf<ClipSegment.Video?>(null) }
    var highlightFiles by remember(projectId) { mutableStateOf<List<File>>(emptyList()) }
    var highlightDir by remember(projectId) { mutableStateOf<File?>(null) }
    var leftPanelMode by remember(projectId, guideForceSpeechCut) {
        mutableStateOf(if (guideForceSpeechCut) EditorLeftPanelMode.SPEECH_CUT else EditorLeftPanelMode.MATERIALS)
    }
    LaunchedEffect(guideForceSpeechCut) {
        if (guideForceSpeechCut) {
            leftPanelMode = EditorLeftPanelMode.SPEECH_CUT
        }
    }
    val materialSessionState = remember(projectId) { MaterialLibrarySessionState() }
    val speechCutSessionState = remember(projectId) { SpeechCutSessionState() }
    var speechCutOptions by remember(projectId) { mutableStateOf(SpeechCutOptions()) }
    var projectSubtitles by remember(projectId, demoSession) { mutableStateOf(demoSession?.subtitles) }
    val projectSubtitlesStale by remember(projectId) {
        derivedStateOf { projectSubtitles != null && subtitlesTimelineRevision != timelineRevision }
    }
    var mappedSessionSubtitles by remember(projectId) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var speechCutDoc by remember(projectId) { mutableStateOf<SpeechCutDocument?>(null) }
    var autoSpeechCutDoc by remember(projectId) { mutableStateOf(SpeechCutDocument(emptyList(), 0L)) }
    var speechCutRebuildJob by remember(projectId) { mutableStateOf<Job?>(null) }
    var subtitleProgress by remember(projectId) { mutableStateOf<EditorSubtitleProgress?>(null) }
    var subtitleRecognitionError by remember(projectId) { mutableStateOf<String?>(null) }
    var activeSubtitleJob by remember(projectId) { mutableStateOf<Job?>(null) }
    var subtitleRecognitionSeq by remember(projectId) { mutableLongStateOf(0L) }
    var planningExport by remember(projectId) { mutableStateOf(false) }
    var feedback by remember(projectId) { mutableStateOf<FeedbackMessage?>(null) }
    val showFeedback by rememberUpdatedState<(FeedbackMessage) -> Unit>({ feedback = it })
    var dirty by remember(projectId) { mutableStateOf(false) }
    var saveFailed by remember(projectId) { mutableStateOf(false) }
    val trackScrollPxRef = remember(projectId) { floatArrayOf(0f) }
    var sourceMaxDurations by remember(projectId) { mutableStateOf<Map<ClipSource, Long>>(emptyMap()) }
    val resolvedMaterials = remember(projectId) {
        java.util.concurrent.ConcurrentHashMap<ClipSource, ClipMaterial>()
    }
    var materialsRevision by remember(projectId) { mutableLongStateOf(0L) }
    val waveformCache = remember { AudioWaveformCache() }
    val thumbCache = remember { TimelineThumbnailCache() }
    var waveformPeaksByPath by remember(projectId) { mutableStateOf<Map<String, WaveformPeaks>>(emptyMap()) }
    var subtitleItems by remember(projectId) { mutableStateOf<List<EditorSubtitleItem>>(emptyList()) }
    var selectedSubtitleId by remember(projectId) { mutableStateOf<String?>(null) }
    var subtitleTrackSelected by remember(projectId) { mutableStateOf(false) }
    var selectedAudioId by remember(projectId) { mutableStateOf<String?>(null) }
    // 按前段 ID 绑定选中接缝，增删/重排/撤销后不指错接缝。
    var selectedTransitionFromSegId by remember(projectId) { mutableStateOf<String?>(null) }
    var selectedTextOverlayId by remember(projectId) { mutableStateOf<String?>(null) }
    var selectedPipOverlayId by remember(projectId) { mutableStateOf<String?>(null) }
    var clipboardSegments by remember(projectId) { mutableStateOf<List<ClipSegment>>(emptyList()) }
    val draftTransformOverrideState = remember(projectId) { mutableStateOf<Pair<String, ClipTransformSettings>?>(null) }
    var draftTransformOverride by draftTransformOverrideState
    val draftColorAdjustOverrideState = remember(projectId) { mutableStateOf<Pair<String, ClipColorAdjust>?>(null) }
    var draftColorAdjustOverride by draftColorAdjustOverrideState
    var subtitleTrackLocked by remember(projectId) { mutableStateOf(false) }
    var mainTrackLocked by remember(projectId) { mutableStateOf(false) }
    var mainTrackMuted by remember(projectId) { mutableStateOf(false) }
    var connectedClipsFollow by remember(projectId) { mutableStateOf(true) }
    var sourceRangeItem by remember(projectId) { mutableStateOf<MaterialItem?>(null) }
    var externalReloadTick by remember(projectId) { mutableLongStateOf(0L) }
    val lastResizeEdgeRef = remember(projectId) { arrayOf<TrimEdge?>(null) }
    var toolMode by remember(projectId) { mutableStateOf(EditorToolMode.SELECT) }
    var subtitleGestureSnapshot by remember(projectId) { mutableStateOf<EditorUndoSnapshot?>(null) }
    var subtitleGestureOriginItems by remember(projectId) { mutableStateOf<List<EditorSubtitleItem>?>(null) }
    val lastCommittedCuesRef = remember(projectId) { arrayOfNulls<List<SubtitleCue>>(1) }
    var subtitlePersistDebounceJob by remember(projectId) { mutableStateOf<Job?>(null) }
    val pendingSubtitleFlushRef = remember(projectId) { arrayOfNulls<List<SubtitleCue>>(1) }
    var subtitleTextSessionPushedId by remember(projectId) { mutableStateOf<String?>(null) }
    var draftSubtitleStyle by remember(projectId) {
        mutableStateOf<com.liverec.desktop.data.SubtitleStyleConfig?>(null)
    }
    val activeSubtitleStyle = remember(draftSubtitleStyle, effectiveSubtitleStyle) {
        (draftSubtitleStyle ?: effectiveSubtitleStyle).sanitized()
    }
    val activeSubtitles = remember(projectSubtitles, mappedSessionSubtitles) {
        projectSubtitles ?: mappedSessionSubtitles
    }
    LaunchedEffect(activeSubtitles) {
        if (activeSubtitles !== lastCommittedCuesRef[0]) {
            subtitleItems = syncSubtitleItems(activeSubtitles, subtitleItems)
            if (selectedSubtitleId != null && subtitleItems.none { it.id == selectedSubtitleId }) {
                selectedSubtitleId = null
            }
        }
    }
    val subtitleStyleDirty = draftSubtitleStyle != null && activeSubtitleStyle != effectiveSubtitleStyle.sanitized()
    val subtitleAdjusting = activeInspectorTab == InspectorTab.OVERLAY
    var chatAdjusting by remember(projectId) { mutableStateOf(false) }
    var superChatAdjusting by remember(projectId) { mutableStateOf(false) }
    var draftDanmakuStyle by remember(projectId) { mutableStateOf<DanmakuStyleConfig?>(null) }
    val latestChatAdjusting by rememberUpdatedState(chatAdjusting)
    val latestSuperChatAdjusting by rememberUpdatedState(superChatAdjusting)
    val latestDraftDanmakuStyle by rememberUpdatedState(draftDanmakuStyle)
    val activeDanmakuStyle = remember(chatAdjusting, superChatAdjusting, draftDanmakuStyle, effectiveDanmakuStyle) {
        (if (chatAdjusting || superChatAdjusting) (draftDanmakuStyle ?: effectiveDanmakuStyle) else effectiveDanmakuStyle).sanitized()
    }
    fun flushChatAdjustDraft() {
        if (isDemo) return
        if (!latestChatAdjusting && !latestSuperChatAdjusting) return
        val pending = latestDraftDanmakuStyle ?: return
        updateEditorDanmakuStyle(pending)
    }
    fun finishChatAdjust(commit: Boolean = true) {
        if (!chatAdjusting) return
        val pending = draftDanmakuStyle
        chatAdjusting = false
        draftDanmakuStyle = null
        if (commit && pending != null) {
            updateEditorDanmakuStyle(pending)
        }
    }
    fun finishSuperChatAdjust(commit: Boolean = true) {
        if (!superChatAdjusting) return
        val pending = draftDanmakuStyle
        superChatAdjusting = false
        draftDanmakuStyle = null
        if (commit && pending != null) {
            updateEditorDanmakuStyle(pending)
        }
    }
    fun startChatAdjust() {
        finishSuperChatAdjust(commit = true)
        danmakuPopoverOpen = false
        showDanmaku = true
        val initial = effectiveDanmakuStyle.sanitized().let {
            if (it.displayMode == DanmakuDisplayMode.CHAT_STREAM) it else it.copy(displayMode = DanmakuDisplayMode.CHAT_STREAM)
        }
        draftDanmakuStyle = initial
        chatAdjusting = true
    }
    fun startSuperChatAdjust() {
        finishChatAdjust(commit = true)
        danmakuPopoverOpen = false
        showDanmaku = true
        val initial = effectiveDanmakuStyle.sanitized().let {
            if (it.showSuperChat) it else it.copy(showSuperChat = true)
        }
        draftDanmakuStyle = initial
        superChatAdjusting = true
    }
    val focusManager = LocalFocusManager.current
    val parentWindow = LocalWindowDragScope.current?.window

    val storageRevision by RecordingStorage.revision.collectAsState()
    var materials by remember(projectId, demoSession) { mutableStateOf(demoSession?.materials.orEmpty()) }
    var materialsLoading by remember(projectId, isDemo) { mutableStateOf(!isDemo) }
    var materialsLoaded by remember(projectId, isDemo) { mutableStateOf(isDemo) }
    var mediaVersion by remember(projectId) { mutableIntStateOf(0) }
    var materialTab by remember(projectId) { mutableStateOf(MaterialTab.RECORDING) }
    var busyMaterialIds by remember(projectId) { mutableStateOf<Set<String>>(emptySet()) }
    var importProgress by remember(projectId) { mutableStateOf<MaterialImportProgress?>(null) }
    var activeImportJob by remember(projectId) { mutableStateOf<Job?>(null) }

    var renamingTitle by remember(projectId) { mutableStateOf(false) }

    // 按 segment.id 增量维护封面映射与签名，避免拖拽或改属性时整轨闪白
    var segmentCovers by remember(projectId) { mutableStateOf<Map<String, File>>(emptyMap()) }
    val coverSignatures = remember(projectId) { mutableMapOf<String, String>() }
    var rawDanmakuTimestamps by remember(projectId, demoSession) {
        mutableStateOf(demoSession?.danmaku?.map { it.atMillis }.orEmpty())
    }
    var rawProjectedDanmaku by remember(projectId, demoSession) {
        mutableStateOf(demoSession?.danmaku.orEmpty())
    }
    var previewDanmakuPlatform by remember(projectId, demoSession) {
        mutableStateOf(demoSession?.platform)
    }
    var previewDanmakuItems by remember(projectId, demoSession) {
        mutableStateOf(demoSession?.danmaku.orEmpty())
    }
    var rawSessionDanmakuCount by remember(projectId, demoSession) {
        mutableIntStateOf(demoSession?.danmaku?.size ?: 0)
    }
    var previewDanmakuEmotes by remember(projectId) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var previewDanmakuAvatars by remember(projectId) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var rawGiftMarkers by remember(projectId, demoSession) {
        mutableStateOf(demoSession?.giftMarkers.orEmpty())
    }
    LaunchedEffect(rawGiftMarkers.isNotEmpty()) {
        if (!giftHighlightsUserToggled) {
            showGiftHighlights = rawGiftMarkers.isNotEmpty()
        }
    }

    var trackBounds by remember { mutableStateOf<Rect?>(null) }
    var timelineBounds by remember { mutableStateOf<Rect?>(null) }
    var dragGhost by remember { mutableStateOf<Pair<MaterialItem, Offset>?>(null) }
    var dragCancelSeq by remember(projectId) { mutableIntStateOf(0) }
    var editorRootOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val splitterThicknessPx = with(density) { EditorDimens.Seam.toPx() }
    val fitRightMarginPx = with(density) { TimelineMetrics.FIT_RIGHT_MARGIN_DP.dp.toPx() }

    // 上半工作台折叠状态与本机持久化布局权重（示例模式强制三栏展开且不覆写用户偏好）
    val initialLayout = remember(isDemo) {
        if (isDemo) ClipEditorLayoutPrefs().sanitized() else config.clipEditorLayout.sanitized()
    }
    var leftCollapsed by remember(isDemo) { mutableStateOf(initialLayout.leftCollapsed) }
    var inspectorCollapsed by remember(isDemo) { mutableStateOf(initialLayout.inspectorCollapsed) }
    LaunchedEffect(guideForceSpeechCut) {
        if (guideForceSpeechCut) leftCollapsed = false
    }
    var preferredStageFraction by remember(isDemo) { mutableFloatStateOf(initialLayout.stageFraction) }
    var materialWeight by remember(isDemo) { mutableFloatStateOf(initialLayout.materialWeight) }
    var previewWeight by remember(isDemo) { mutableFloatStateOf(initialLayout.previewWeight) }
    var inspectorWeight by remember(isDemo) { mutableFloatStateOf(initialLayout.inspectorWeight) }

    val currentLayoutSnapshot by rememberUpdatedState(
        ClipEditorLayoutPrefs(
            leftCollapsed = leftCollapsed,
            inspectorCollapsed = inspectorCollapsed,
            stageFraction = preferredStageFraction,
            materialWeight = materialWeight,
            previewWeight = previewWeight,
            inspectorWeight = inspectorWeight,
        ).sanitized(),
    )
    val storedLayoutSnapshot by rememberUpdatedState(config.clipEditorLayout.sanitized())
    fun flushLayoutPrefs() {
        if (isDemo || isStandaloneHost) return
        val next = currentLayoutSnapshot
        if (next != storedLayoutSnapshot) {
            MonitorHost.store.updateConfig { latest ->
                if (latest.clipEditorLayout.sanitized() == next) latest
                else latest.copy(clipEditorLayout = next)
            }
        }
    }

    LaunchedEffect(
        isDemo,
        isStandaloneHost,
        leftCollapsed,
        inspectorCollapsed,
        preferredStageFraction,
        materialWeight,
        previewWeight,
        inspectorWeight,
    ) {
        if (isDemo || isStandaloneHost) return@LaunchedEffect
        val nextLayout = currentLayoutSnapshot
        if (nextLayout != config.clipEditorLayout.sanitized()) {
            delay(350)
            MonitorHost.store.updateConfig { latest ->
                if (latest.clipEditorLayout.sanitized() == nextLayout) latest
                else latest.copy(clipEditorLayout = nextLayout)
            }
        }
    }

    var upperRowWidthPx by remember { mutableFloatStateOf(1160f) }
    var timelineViewportPx by remember { mutableFloatStateOf(0f) }

    val fullThreeColumnWidthPx = (upperRowWidthPx - splitterThicknessPx * 2f).coerceAtLeast(1f)
    val activeSplitterWidthPx = splitterThicknessPx * ((if (!leftCollapsed) 1f else 0f) + (if (!inspectorCollapsed) 1f else 0f))
    val collapsedRailPx = with(density) { (28.dp + EditorDimens.Seam).toPx() } * ((if (leftCollapsed) 1f else 0f) + (if (inspectorCollapsed) 1f else 0f))
    val safeUpperWidthPx = (upperRowWidthPx - activeSplitterWidthPx - collapsedRailPx).coerceAtLeast(1f)
    val minMaterialWeight = (with(density) { 200.dp.toPx() } / fullThreeColumnWidthPx).coerceIn(0.18f, 0.30f)
    val minPreviewWeight = (with(density) { 300.dp.toPx() } / fullThreeColumnWidthPx).coerceIn(0.28f, 0.56f)
    val minInspectorWeight = (with(density) { 200.dp.toPx() } / fullThreeColumnWidthPx).coerceIn(0.18f, 0.30f)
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

    val undo = remember(projectId) { UndoStack<EditorUndoSnapshot>(capacity = 80) }
    var resizeSnapshot by remember(projectId) { mutableStateOf<EditorUndoSnapshot?>(null) }

    // 编辑器根节点焦点与多输入框编辑态（用 Set 隔离多个输入源，避免焦点交接竞争）
    val editorFocus = remember { FocusRequester() }
    var activeTextEditors by remember(projectId) { mutableStateOf<Set<String>>(emptySet()) }
    val textEditing = activeTextEditors.isNotEmpty()
    fun setTextEditing(source: String, editing: Boolean) {
        activeTextEditors = if (editing) activeTextEditors + source else activeTextEditors - source
    }
    fun clearTextFocusIfEditing() {
        if (textEditing || renamingTitle) {
            renamingTitle = false
            focusManager.clearFocus()
            activeTextEditors = emptySet()
            runCatching { editorFocus.requestFocus() }
        }
    }

    fun syncSingleSelection(
        index: Int,
        currentSegments: List<ClipSegment> = project?.segments.orEmpty(),
    ) {
        if (currentSegments.isEmpty()) {
            selectedIndex = 0
            selectedIds = emptySet()
            selectionAnchorIndex = 0
            return
        }
        val clamped = index.coerceIn(0, currentSegments.lastIndex)
        selectedIndex = clamped
        selectedIds = setOf(currentSegments[clamped].id)
        selectionAnchorIndex = clamped
    }

    fun syncSelectionAfterSegmentsChange(
        currentSegments: List<ClipSegment>,
        fallbackIndex: Int = selectedIndex,
    ) {
        if (currentSegments.isEmpty()) {
            selectedIndex = 0
            selectedIds = emptySet()
            selectionAnchorIndex = 0
            return
        }
        val validIds = selectedIds.filterTo(LinkedHashSet()) { id -> currentSegments.any { it.id == id } }
        if (validIds.isNotEmpty()) {
            val primarySeg = currentSegments.getOrNull(fallbackIndex)
            val primaryIdx = if (primarySeg != null && primarySeg.id in validIds) {
                fallbackIndex
            } else {
                currentSegments.indexOfFirst { it.id in validIds }.coerceAtLeast(0)
            }
            selectedIndex = primaryIdx
            selectedIds = validIds
            selectionAnchorIndex = selectionAnchorIndex.coerceIn(0, currentSegments.lastIndex)
        } else {
            syncSingleSelection(fallbackIndex, currentSegments)
        }
    }

    fun resolveBatchIds(currentSegments: List<ClipSegment>): Set<String> {
        if (currentSegments.isEmpty()) return emptySet()
        val valid = selectedIds.filterTo(LinkedHashSet()) { id -> currentSegments.any { it.id == id } }
        if (valid.isNotEmpty()) return valid
        val fallback = currentSegments.getOrNull(selectedIndex)?.id ?: return emptySet()
        return setOf(fallback)
    }

    fun selectSegment(index: Int, ctrl: Boolean, shift: Boolean) {
        val currentSegments = project?.segments.orEmpty()
        if (index !in currentSegments.indices) return
        when {
            shift -> {
                val anchor = selectionAnchorIndex.coerceIn(0, currentSegments.lastIndex)
                val lo = minOf(anchor, index)
                val hi = maxOf(anchor, index)
                val rangeIds = currentSegments.subList(lo, hi + 1).mapTo(LinkedHashSet()) { it.id }
                selectedIds = if (ctrl) {
                    selectedIds.filterTo(LinkedHashSet()) { id -> currentSegments.any { it.id == id } } + rangeIds
                } else {
                    rangeIds
                }
                selectedIndex = index
            }
            ctrl -> {
                val currentValid = resolveBatchIds(currentSegments).toMutableSet()
                val clickedId = currentSegments[index].id
                if (clickedId in currentValid) {
                    if (currentValid.size > 1) {
                        currentValid.remove(clickedId)
                        selectedIds = currentValid
                        if (selectedIndex == index) {
                            selectedIndex = currentSegments.indexOfFirst { it.id in currentValid }.coerceAtLeast(0)
                        }
                        selectionAnchorIndex = selectedIndex
                    }
                } else {
                    currentValid.add(clickedId)
                    selectedIds = currentValid
                    selectedIndex = index
                    selectionAnchorIndex = index
                }
            }
            else -> syncSingleSelection(index, currentSegments)
        }
    }

    fun selectAllSegments() {
        val currentSegments = project?.segments.orEmpty()
        if (currentSegments.isEmpty()) return
        selectedIds = currentSegments.mapTo(LinkedHashSet()) { it.id }
        selectedIndex = selectedIndex.coerceIn(0, currentSegments.lastIndex)
        selectionAnchorIndex = 0
        val tip = if (currentSegments.size == 1) {
            I18nCatalog.tr(latestLanguage, "已选中全部 1 段片段")
        } else {
            I18nCatalog.format(latestLanguage, "已全选 {0} 段片段（按 Esc 取消多选）", currentSegments.size)
        }
        feedback = FeedbackMessage(DesktopFeedbackTone.Info, tip)
    }

    fun clearMultiSelect() {
        syncSingleSelection(selectedIndex, project?.segments.orEmpty())
    }
    LaunchedEffect(renamingTitle) {
        if (!renamingTitle) setTextEditing("title", false)
    }
    LaunchedEffect(danmakuPopoverOpen) {
        if (!danmakuPopoverOpen) setTextEditing("danmaku-filter", false)
    }
    LaunchedEffect(leftPanelMode, leftCollapsed) {
        if (leftCollapsed || leftPanelMode != EditorLeftPanelMode.MATERIALS) setTextEditing("search", false)
        if (leftCollapsed || leftPanelMode != EditorLeftPanelMode.SPEECH_CUT) setTextEditing("speech-search", false)
    }
    LaunchedEffect(selectedIndex, activeInspectorTab, inspectorCollapsed) {
        if (inspectorCollapsed || activeInspectorTab != InspectorTab.CLIP) setTextEditing("still", false)
        if (inspectorCollapsed || activeInspectorTab != InspectorTab.OVERLAY) {
            setTextEditing("subtitle-search", false)
            setTextEditing("subtitle-source", false)
            setTextEditing("subtitle-tr", false)
            setTextEditing("subtitle-start", false)
            setTextEditing("subtitle-end", false)
        }
    }

    val exportRunning by remember(projectId) {
        EditingExportController.jobs
            .map { latestExportJobFor(it, projectId)?.phase == ExportPhase.RUNNING }
            .distinctUntilChanged()
    }.collectAsState(initial = false)

    fun undoSnapshot(currentProject: ClipProject): EditorUndoSnapshot = EditorUndoSnapshot(
        currentProject, projectSubtitles, speechCutDoc, timelineRevision, subtitlesTimelineRevision,
    )

    // 所有时间线入口（含拖拽、Undo/Redo）统一在此递增，纯音量/静音调整保持时间线结构与标记不变。
    fun setTimelineProject(next: ClipProject?) {
        val structuralChanged = !structuralTimelineSegmentsEqual(project?.segments, next?.segments)
        if (structuralChanged) {
            timelineRevision++
            // 礼物区间属于当时的时间轴快照，改片段/倍速或撤销重做后必须重新选取。
            exportMarkedRangeOnly = false
            markInMs = null
            markOutMs = null
        }
        project = next
    }

    LaunchedEffect(projectId, demoSession) {
        if (demoSession != null) {
            setTimelineProject(demoSession.project)
            projectSubtitles = demoSession.subtitles
            subtitlesTimelineRevision = timelineRevision
            speechCutDoc = null
            loading = false
            syncSingleSelection(0, demoSession.project.segments)
            return@LaunchedEffect
        }
        val (loaded, loadedSubtitles) = withContext(Dispatchers.IO) {
            MediaScreenCache.awaitPendingProjectSaves(projectsRootKey)
            val proj = store.read(projectId)
            val subFile = projectSubtitlesFile(projectDir)
            val cues = if (subFile.isFile) loadProjectSubtitles(projectDir) else null
            proj to cues
        }
        setTimelineProject(loaded)
        loaded?.let { proj ->
            val st = proj.editorState
            val maxDur = proj.durationMillis
            val validIn = st.markInMillis?.coerceIn(0L, maxDur)
            val validOut = st.markOutMillis?.coerceIn(0L, maxDur)
            val validExportRange = st.exportMarkedRangeOnly && validIn != null && validOut != null && validOut > validIn
            markInMs = validIn
            markOutMs = validOut
            exportMarkedRangeOnly = validExportRange
            mainTrackMuted = st.mainTrackMuted
            mainTrackLocked = st.mainTrackLocked
            subtitleTrackLocked = st.subtitleTrackLocked
            showSubtitles = st.showSubtitles
            showDanmaku = st.showDanmaku
            showGiftHighlights = st.showGiftHighlights
            connectedClipsFollow = st.connectedClipsFollow
            if (!st.isDefault) {
                giftHighlightsUserToggled = true
            }
            exportOptions = exportOptions.copy(
                subtitleMode = st.subtitleMode,
                hardwareAcceleration = st.hardwareAcceleration,
                burnDanmaku = st.burnDanmaku,
                includeNormalDanmaku = st.includeNormalDanmaku,
                includeSuperChat = st.includeSuperChat,
                burnGiftBanners = st.burnGiftBanners,
                canvasSettings = proj.canvasSettings,
            )
            // 先把归一化后的状态回写内存基线，避免刚打开旧草稿就被自动保存判定为 dirty。
            val normalizedState = st.copy(
                markInMillis = validIn,
                markOutMillis = validOut,
                exportMarkedRangeOnly = validExportRange,
            )
            if (normalizedState != st) {
                project = proj.copy(editorState = normalizedState)
            }
        }
        projectSubtitles = loadedSubtitles
        subtitlesTimelineRevision = loadedSubtitles?.let { timelineRevision }
        speechCutDoc = null
        loading = false
        val loadedSegments = loaded?.segments.orEmpty()
        syncSingleSelection(0, loadedSegments)
        ClipEditorWindowController.consumeHandoff(projectId)?.let { handoff ->
            val maxDur = loaded?.durationMillis ?: 0L
            playheadMsState.longValue = handoff.playheadMs.coerceIn(0L, maxDur)
            if (handoff.pxPerSecond.isFinite() && handoff.pxPerSecond > 0f) {
                pxPerSecond = handoff.pxPerSecond
            }
            leftPanelMode = handoff.leftPanelMode
            activeInspectorTab = handoff.activeInspectorTab
            undo.restoreState(handoff.undoItems, handoff.redoItems)
            if (loadedSegments.isNotEmpty()) {
                val validIds = handoff.selectedIds.filterTo(LinkedHashSet()) { id ->
                    loadedSegments.any { it.id == id }
                }
                if (validIds.isNotEmpty()) {
                    val primaryIdx = handoff.selectedIndex.coerceIn(0, loadedSegments.lastIndex)
                    selectedIndex = if (loadedSegments[primaryIdx].id in validIds) {
                        primaryIdx
                    } else {
                        loadedSegments.indexOfFirst { it.id in validIds }.coerceAtLeast(0)
                    }
                    selectedIds = validIds
                    selectionAnchorIndex = selectedIndex
                } else {
                    syncSingleSelection(handoff.selectedIndex, loadedSegments)
                }
            }
        }
    }

    LaunchedEffect(externalReloadTick) {
        if (externalReloadTick == 0L || isDemo) return@LaunchedEffect
        if (dirty) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                I18nCatalog.tr(latestLanguage, "检测到外部 AI/CLI 修改，当前有未保存改动，请保存或重开草稿以同步"),
            )
            return@LaunchedEffect
        }
        val (reloaded, reloadedSubs) = withContext(Dispatchers.IO) {
            val proj = store.read(projectId)
            val subFile = projectSubtitlesFile(projectDir)
            val cues = if (subFile.isFile) loadProjectSubtitles(projectDir) else null
            proj to cues
        }
        if (reloaded != null) {
            setTimelineProject(reloaded)
            connectedClipsFollow = reloaded.editorState.connectedClipsFollow
            projectSubtitles = reloadedSubs
            subtitlesTimelineRevision = reloadedSubs?.let { timelineRevision }
            speechCutRebuildJob?.cancel()
            speechCutDoc = null
            undo.reset()
            syncSelectionAfterSegmentsChange(reloaded.segments)
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                I18nCatalog.tr(latestLanguage, "已自动同步外部 AI/CLI 草稿更新"),
            )
        }
    }

    DisposableEffect(activeHost, projectId, isDemo) {
        if (isDemo) return@DisposableEffect onDispose {}
        val server = EditorReloadIpc.startServer(activeHost.editingRoot()) { changedId ->
            if (changedId == null || changedId == projectId) {
                javax.swing.SwingUtilities.invokeLater { externalReloadTick++ }
            }
        }
        onDispose {
            server?.close()
        }
    }

    LaunchedEffect(
        loading,
        isDemo,
        markInMs,
        markOutMs,
        exportMarkedRangeOnly,
        mainTrackMuted,
        mainTrackLocked,
        subtitleTrackLocked,
        showSubtitles,
        showDanmaku,
        showGiftHighlights,
        connectedClipsFollow,
        exportOptions,
    ) {
        if (loading || isDemo) return@LaunchedEffect
        val cur = project ?: return@LaunchedEffect
        val nextState = ClipEditorSessionState(
            markInMillis = markInMs,
            markOutMillis = markOutMs,
            exportMarkedRangeOnly = exportMarkedRangeOnly,
            mainTrackMuted = mainTrackMuted,
            mainTrackLocked = mainTrackLocked,
            subtitleTrackLocked = subtitleTrackLocked,
            showSubtitles = showSubtitles,
            showDanmaku = showDanmaku,
            showGiftHighlights = showGiftHighlights,
            subtitleMode = exportOptions.subtitleMode,
            hardwareAcceleration = exportOptions.hardwareAcceleration,
            burnDanmaku = exportOptions.burnDanmaku,
            includeNormalDanmaku = exportOptions.includeNormalDanmaku,
            includeSuperChat = exportOptions.includeSuperChat,
            burnGiftBanners = exportOptions.burnGiftBanners,
            connectedClipsFollow = connectedClipsFollow,
        )
        if (nextState != cur.editorState) {
            project = cur.copy(editorState = nextState, updatedAtMillis = System.currentTimeMillis())
            dirty = true
        }
    }

    LaunchedEffect(mediaVersion, storageRevision, editorRoot, projectDir, isDemo) {
        if (isDemo) return@LaunchedEffect
        // 仅首次加载展示转圈；后续后台切段或手动刷新静默更新，不卸载列表也不打断拖拽/滚动
        if (!materialsLoaded) {
            materialsLoading = true
        }
        val fresh = withContext(Dispatchers.IO) {
            loadRecordingMaterials(editorRoot) + loadProjectMedia(projectDir)
        }
        if (fresh != materials) {
            materials = fresh
        }
        materialsLoaded = true
        materialsLoading = false
    }

    val latestProject by rememberUpdatedState(project)

    // 改动后 500ms 防抖落盘（拖拽裁剪期间暂停落盘；示例模式纯内存不写盘）
    LaunchedEffect(dirty, project, resizeSnapshot, isDemo) {
        if (isDemo || !dirty || resizeSnapshot != null) return@LaunchedEffect
        val snapshot = project ?: return@LaunchedEffect
        val version = store.reserveWrite(projectId) ?: return@LaunchedEffect
        delay(500)
        val stamped = snapshot.copy(updatedAtMillis = System.currentTimeMillis())
        val result = withContext(Dispatchers.IO) {
            store.writeReserved(projectId, stamped, version)
        }
        when (result) {
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.WRITTEN -> {
                MediaScreenCache.upsertEditingProjectEntry(
                    projectsRootKey,
                    ClipProjectEntry(projectId, stamped, stamped.updatedAtMillis),
                )
                if (latestProject === snapshot) {
                    dirty = false
                    saveFailed = false
                }
            }
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.SKIPPED_STALE -> Unit
            com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED -> {
                saveFailed = true
            }
        }
    }

    fun persistProjectSubtitlesAsync(cues: List<SubtitleCue>?) {
        if (isDemo) return
        val persister = subtitlePersister ?: return
        val request = persister.reserve(cues)
        val savedProjectId = projectId
        val subJob = editorSaveScope.launch {
            try {
                persister.persist(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("ClipEditorScreen", "草稿字幕保存失败：${e.message}", e)
                withContext(Dispatchers.Main) {
                    if (activeProjectId == savedProjectId) {
                        val detail = e.message?.let { localizeEditorSubtitleMessage(latestLanguage, it) }
                            ?: I18nCatalog.tr(latestLanguage, "请检查磁盘空间或文件权限")
                        showFeedback(
                            FeedbackMessage(
                                DesktopFeedbackTone.Warning,
                                I18nCatalog.format(latestLanguage, "草稿字幕保存失败：{0}", detail),
                            ),
                        )
                    }
                }
            }
        }
        MediaScreenCache.registerPendingProjectSave(projectsRootKey, subJob)
    }

    fun saveNow(showToast: Boolean) {
        if (showToast) clearTextFocusIfEditing()
        if (isDemo) {
            if (showToast) feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "示例草稿仅在内存中体验，不会写入硬盘"))
            return
        }
        val pendingSubs = pendingSubtitleFlushRef[0]
        if (pendingSubs != null) {
            pendingSubtitleFlushRef[0] = null
            subtitlePersistDebounceJob?.cancel()
            persistProjectSubtitlesAsync(pendingSubs)
        }
        val snapshot = latestProject ?: return
        val version = store.reserveWrite(projectId) ?: return
        val stamped = snapshot.copy(updatedAtMillis = System.currentTimeMillis())
        val saveJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.writeReserved(projectId, stamped, version)
            }
            when (result) {
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.WRITTEN -> {
                    MediaScreenCache.upsertEditingProjectEntry(
                        projectsRootKey,
                        ClipProjectEntry(projectId, stamped, stamped.updatedAtMillis),
                    )
                    if (latestProject === snapshot) {
                        dirty = false
                        saveFailed = false
                    }
                    if (showToast) feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "草稿已保存"))
                }
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.SKIPPED_STALE -> Unit
                com.liverec.desktop.editing.ClipProjectStore.WriteResult.FAILED -> {
                    saveFailed = true
                    if (showToast) feedback = FeedbackMessage(DesktopFeedbackTone.Error, I18nCatalog.tr(latestLanguage, "保存失败，请检查磁盘空间或文件权限"))
                }
            }
        }
        MediaScreenCache.registerPendingProjectSave(projectsRootKey, saveJob)
    }

    fun flushIfDirty() {
        if (isDemo || !dirty) return
        val snapshot = project ?: return
        val version = store.reserveWrite(projectId) ?: return
        dirty = false
        val targetId = projectId
        val stamped = snapshot.copy(updatedAtMillis = System.currentTimeMillis())
        val pendingFlushToken = Any()
        val pendingPaths = editingSessionPaths(editorRoot, stamped)
        RecordingCleaner.registerEditingDraftPathsProvider(pendingFlushToken) { pendingPaths }
        val flushJob = editorSaveScope.launch {
            var result: WriteResult? = null
            try {
                result = store.writeReserved(targetId, stamped, version)
                when (result) {
                    WriteResult.WRITTEN -> {
                        MediaScreenCache.upsertEditingProjectEntry(
                            projectsRootKey,
                            ClipProjectEntry(targetId, stamped, stamped.updatedAtMillis),
                        )
                    }
                    WriteResult.FAILED -> saveFailed = true
                    WriteResult.SKIPPED_STALE -> Unit
                }
            } finally {
                RecordingCleaner.unregisterEditingDraftPathsProvider(pendingFlushToken)
            }
        }
        MediaScreenCache.registerPendingProjectSave(projectsRootKey, flushJob)
    }

    DisposableEffect(projectId, editorRoot, isDemo) {
        if (isDemo) {
            return@DisposableEffect onDispose {
                activeImportJob?.cancel()
                activeSubtitleJob?.cancel()
                speechCutRebuildJob?.cancel()
            }
        }
        val token = Any()
        RecordingCleaner.registerEditingDraftPathsProvider(token) { editingSessionPaths(editorRoot, project) }
        val windowFlushToken = ClipEditorWindowController.registerFlushHook(projectId) {
            previewPlayer?.pause()
            val (undoItems, redoItems) = undo.exportState()
            ClipEditorWindowController.stashHandoff(
                TransientEditorHandoff(
                    projectId = projectId,
                    playheadMs = playheadMsState.longValue,
                    pxPerSecond = pxPerSecond,
                    selectedIndex = selectedIndex,
                    selectedIds = selectedIds,
                    leftPanelMode = leftPanelMode,
                    activeInspectorTab = activeInspectorTab,
                    undoItems = undoItems,
                    redoItems = redoItems,
                ),
            )
            pendingSubtitleFlushRef[0]?.let { cues ->
                pendingSubtitleFlushRef[0] = null
                subtitlePersistDebounceJob?.cancel()
                persistProjectSubtitlesAsync(cues)
            }
            flushChatAdjustDraft()
            flushLayoutPrefs()
            flushIfDirty()
        }
        onDispose {
            ClipEditorWindowController.unregisterFlushHook(windowFlushToken)
            activeImportJob?.cancel()
            activeSubtitleJob?.cancel()
            speechCutRebuildJob?.cancel()
            // 先立即冲刷本机布局、聊天流草稿、防抖字幕与待落盘快照，再移除编辑器本身的草稿保护。
            pendingSubtitleFlushRef[0]?.let { cues ->
                pendingSubtitleFlushRef[0] = null
                subtitlePersistDebounceJob?.cancel()
                persistProjectSubtitlesAsync(cues)
            }
            flushChatAdjustDraft()
            flushLayoutPrefs()
            flushIfDirty()
            RecordingCleaner.unregisterEditingDraftPathsProvider(token)
            ClipEditorWindowController.notifyHostDisposed(projectId)
        }
    }

    DisposableEffect(previewPlayer) {
        onDispose { previewPlayer?.release() }
    }

    fun mutate(transform: (ClipProject) -> ClipProject) {
        val current = project ?: return
        val rawNext = transform(current)
        if (rawNext.segments == current.segments && rawNext.audioSegments == current.audioSegments &&
            rawNext.canvasSettings == current.canvasSettings && rawNext.name == current.name &&
            rawNext.textOverlays == current.textOverlays && rawNext.pipOverlays == current.pipOverlays &&
            rawNext.markers == current.markers && rawNext.compoundClips == current.compoundClips
        ) return
        val reconciledCompounds = if (rawNext.compoundClips != current.compoundClips) {
            CompoundClipsLogic.sanitize(rawNext.compoundClips, rawNext.segments)
        } else if (rawNext.segments != current.segments && rawNext.compoundClips.isNotEmpty()) {
            CompoundClipsLogic.reconcileAfterSegmentsChanged(current.segments, rawNext.segments, rawNext.compoundClips)
        } else {
            rawNext.compoundClips
        }
        val next = if (reconciledCompounds != rawNext.compoundClips) {
            rawNext.copy(compoundClips = reconciledCompounds)
        } else rawNext
        undo.push(undoSnapshot(current))
        resizeSnapshot = null
        speechCutRebuildJob?.cancel()
        val stamped = next.copy(updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        speechCutDoc = null
        dirty = true
        syncSelectionAfterSegmentsChange(stamped.segments)
        if (selectedAudioId != null && stamped.audioSegments.none { it.id == selectedAudioId }) {
            selectedAudioId = null
        }
        if (selectedTextOverlayId != null && stamped.textOverlays.none { it.id == selectedTextOverlayId }) {
            selectedTextOverlayId = null
        }
        if (selectedPipOverlayId != null && stamped.pipOverlays.none { it.id == selectedPipOverlayId }) {
            selectedPipOverlayId = null
        }
        if (selectedTransitionFromSegId != null) {
            val idx = stamped.segments.indexOfFirst { it.id == selectedTransitionFromSegId }
            if (idx !in 0 until (stamped.segments.size - 1) ||
                stamped.segments[idx].disabled || stamped.segments[idx + 1].disabled
            ) {
                selectedTransitionFromSegId = null
            }
        }
        if (draftTransformOverride != null && stamped.segments.none { it.id == draftTransformOverride!!.first }) {
            draftTransformOverride = null
        }
        if (draftColorAdjustOverride != null && stamped.segments.none { it.id == draftColorAdjustOverride!!.first }) {
            draftColorAdjustOverride = null
        }
        val clampedPlayhead = playheadMsState.longValue.coerceIn(0L, stamped.durationMillis)
        if (clampedPlayhead != playheadMsState.longValue) {
            playheadMsState.longValue = clampedPlayhead
            previewPlayer?.seekTo(clampedPlayhead)
        }
    }

    fun mutateAudioOnly(transform: (ClipProject) -> ClipProject) {
        val current = project ?: return
        val next = transform(current)
        if (next.segments == current.segments && next.audioSegments == current.audioSegments &&
            next.canvasSettings == current.canvasSettings && next.name == current.name &&
            next.textOverlays == current.textOverlays && next.pipOverlays == current.pipOverlays &&
            next.markers == current.markers && next.compoundClips == current.compoundClips
        ) return
        undo.push(undoSnapshot(current))
        resizeSnapshot = null
        val stamped = next.copy(updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        dirty = true
        syncSelectionAfterSegmentsChange(stamped.segments)
        if (selectedAudioId != null && stamped.audioSegments.none { it.id == selectedAudioId }) {
            selectedAudioId = null
        }
        if (selectedTextOverlayId != null && stamped.textOverlays.none { it.id == selectedTextOverlayId }) {
            selectedTextOverlayId = null
        }
        if (selectedPipOverlayId != null && stamped.pipOverlays.none { it.id == selectedPipOverlayId }) {
            selectedPipOverlayId = null
        }
        if (selectedTransitionFromSegId != null) {
            val idx = stamped.segments.indexOfFirst { it.id == selectedTransitionFromSegId }
            if (idx !in 0 until (stamped.segments.size - 1) ||
                stamped.segments[idx].disabled || stamped.segments[idx + 1].disabled
            ) {
                selectedTransitionFromSegId = null
            }
        }
    }

    fun renameProjectInline(newRawName: String) {
        val current = project ?: return
        val cleaned = cleanProjectName(newRawName).ifBlank { current.name }
        if (cleaned == current.name) return
        setTimelineProject(current.copy(name = cleaned, updatedAtMillis = System.currentTimeMillis()))
        dirty = true
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已重命名为「{0}」", cleaned))
    }

    fun recognizeSubtitles(
        targetScope: EditorSubtitleScope,
        forceReRecognize: Boolean,
    ) {
        val currentProj = project ?: return
        val activeResolver = resolver ?: return
        if (currentProj.segments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "请先向时间线添加视频素材后再识别字幕"))
            return
        }
        if (activeSubtitleJob?.isActive == true) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "正在识别字幕，请等待完成或先点击取消"))
            return
        }
        if (resizeSnapshot != null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "请先结束时间线裁剪，再识别字幕"))
            return
        }
        val recordingsRoot = activeHost.recordingsRoot()
        if (forceReRecognize) {
            val checkErr = runCatching { validateEditorSubtitleConfig(config, recordingsRoot) }.exceptionOrNull()
            if (checkErr != null) {
                val msg = checkErr.message ?: I18nCatalog.tr(latestLanguage, "内置字幕模块尚未就绪")
                subtitleRecognitionError = msg
                leftPanelMode = EditorLeftPanelMode.SPEECH_CUT
                val localizedMsg = localizeEditorSubtitleMessage(latestLanguage, msg)
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Warning,
                    I18nCatalog.format(latestLanguage, "{0}（请前往「设置 → 语音字幕」完成配置）", localizedMsg),
                )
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
                    materialOf = { source -> activeResolver.resolve(source) },
                    onProgress = { progress ->
                        if (isCurrentRequest() && timelineRevision == capturedRevision) subtitleProgress = progress
                    },
                    persistToDisk = false,
                    baseCues = effectiveSubtitles,
                )
                if (!isActive || activeProjectId != capturedProjectId || timelineRevision != capturedRevision ||
                    subtitleRecognitionSeq != requestSeq
                ) {
                    showFeedback(
                        FeedbackMessage(
                            DesktopFeedbackTone.Warning,
                            I18nCatalog.tr(latestLanguage, "识别期间已切换项目或调整时间线，结果已丢弃，请重新识别"),
                        ),
                    )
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
                speechCutRebuildJob?.cancel()
                projectSubtitles = result.cues
                subtitlesTimelineRevision = if (subtitlesSynchronized) capturedRevision else capturedSubtitlesRevision
                speechCutDoc = null
                subtitleRecognitionError = null
                persistProjectSubtitlesAsync(result.cues)
                val lang = latestLanguage
                val summary = buildString {
                    append(I18nCatalog.format(lang, "字幕识别完成，共 {0} 条", result.cues.size))
                    if (result.newlyRecognizedCount > 0 || result.reusedSessionCount > 0) {
                        append(I18nCatalog.format(lang, "（新识别 {0} · 复用 {1}）", result.newlyRecognizedCount, result.reusedSessionCount))
                    }
                    if (result.warnings.isNotEmpty()) {
                        append("；")
                        append(localizeEditorSubtitleMessage(lang, result.warnings.first()))
                    }
                    if (!subtitlesSynchronized) append(I18nCatalog.tr(lang, "；仍有失效区间，请重新识别全部字幕"))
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
                    val message = if (activeProjectId == capturedProjectId) {
                        I18nCatalog.tr(latestLanguage, "已取消字幕识别")
                    } else {
                        I18nCatalog.tr(latestLanguage, "已切换项目，本次字幕识别结果未提交")
                    }
                    showFeedback(FeedbackMessage(DesktopFeedbackTone.Info, message))
                }
                throw e
            } catch (e: IllegalStateException) {
                if (isCurrentRequest()) {
                    val msg = e.message ?: I18nCatalog.tr(latestLanguage, "内置字幕模块尚未就绪")
                    subtitleRecognitionError = msg
                    val localizedMsg = localizeEditorSubtitleMessage(latestLanguage, msg)
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Warning,
                        I18nCatalog.format(latestLanguage, "{0}（请前往「设置 → 语音字幕」完成配置）", localizedMsg),
                    )
                }
            } catch (e: Exception) {
                if (isCurrentRequest()) {
                    val msg = e.message ?: I18nCatalog.tr(latestLanguage, "字幕识别异常")
                    subtitleRecognitionError = msg
                    val localizedMsg = localizeEditorSubtitleMessage(latestLanguage, msg)
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Error,
                        I18nCatalog.format(latestLanguage, "字幕识别失败：{0}", localizedMsg),
                    )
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
        clearTextFocusIfEditing()
        if (isDemo) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                I18nCatalog.tr(latestLanguage, "示例模式仅供体验，新建草稿后可真实导出成片"),
            )
            return
        }
        val current = project ?: return
        val activeResolver = resolver ?: return
        val latestJobRunning = latestExportJobFor(EditingExportController.jobs.value, projectId)?.phase == ExportPhase.RUNNING
        if (planningExport || exportRunning || latestJobRunning) return
        clipExportBlockingReason(exportOptions, latestLanguage)?.let { reason ->
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, reason)
            activeInspectorTab = InspectorTab.EXPORT
            return
        }

        val inMs = markInMs
        val outMs = markOutMs
        if (exportMarkedRangeOnly && (inMs == null || outMs == null || outMs <= inMs)) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "导出区间无效，请重新设置入点和出点"))
            return
        }
        val exportSegments = if (exportMarkedRangeOnly) {
            editorExportSegmentsForRange(current.segments, inMs!!, outMs!!)
        } else {
            current.segments.toList()
        }
        if (exportSegments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "标记区间内没有可导出的片段"))
            return
        }

        // 区间导出只规划临时片段副本；不替换、不落盘 current/project 草稿。
        val effectiveExportSegments = if (mainTrackMuted) {
            exportSegments.map { seg -> if (seg is ClipSegment.Video) seg.copy(muted = true) else seg }
        } else {
            exportSegments
        }
        val auxExport = if (exportMarkedRangeOnly) {
            sliceAuxiliaryTracksForRange(current, inMs!!, outMs!!)
        } else {
            SlicedAuxiliaryTracks(current.audioSegments, current.textOverlays, current.pipOverlays, current.markers)
        }
        val exportProject = current.copy(
            segments = effectiveExportSegments,
            audioSegments = auxExport.audioSegments,
            textOverlays = auxExport.textOverlays,
            pipOverlays = auxExport.pipOverlays,
            markers = auxExport.markers,
        )
        val configuredSubtitleMode = exportOptions.subtitleMode?.trim()?.takeIf { it.isNotEmpty() }
        val effectiveSubMode = if (projectSubtitlesStale) {
            "none"
        } else {
            configuredSubtitleMode ?: resolveEditorSubtitleExportMode(
                globalMode = config.subtitleExportMode,
                burnSubtitles = false,
                projectSubtitlesStale = false,
            )
        }
        val subtitlesSnapshot = if (projectSubtitlesStale) {
            emptyList()
        } else if (exportMarkedRangeOnly) {
            remapSubtitlesForEnabledSegments(sliceCues(activeSubtitles, inMs!!, outMs!!), exportSegments)
        } else {
            remapSubtitlesForEnabledSegments(activeSubtitles.toList(), exportSegments)
        }
        val hasExplicitSubtitles = !projectSubtitlesStale &&
            (projectSubtitles != null || effectiveSubMode == "burn")
        val styleSnapshot = config.danmakuStyle.sanitized()
        val filterSnapshot = config.danmakuFilter.sanitized()
        val optionsSnapshot = exportOptions.copy(
            subtitleMode = effectiveSubMode,
            subtitleStyle = exportOptions.subtitleStyle ?: activeSubtitleStyle.takeIf { subtitleStyleDirty },
            canvasSettings = current.canvasSettings,
        )
        val explicitSubtitleSnapshot = if (hasExplicitSubtitles) subtitlesSnapshot else null
        val selectedDanmakuStyle = styleSnapshot
        val selectedDanmakuFilter = filterSnapshot

        planningExport = true
        scope.launch {
            try {
                val plan = withContext(Dispatchers.IO) {
                    planExport(
                        project = exportProject,
                        materialOf = { source -> activeResolver.resolve(source) },
                        includeDisabled = false,
                        lutFileOf = { ref -> activeResolver.resolveLutFile(ref) },
                    )
                }
                if (plan !is ExportPlan.Ready) {
                    val reason = (plan as ExportPlan.Blocked).problems.joinToString("；") {
                        localizeEditorExportMessage(latestLanguage, it)
                    }
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, reason)
                    return@launch
                }
                val id = EditingExportController.start(
                    projectId = projectId,
                    projectName = current.name,
                    plan = plan,
                    filmsDir = activeHost.filmsRoot(),
                    options = optionsSnapshot,
                    segmentsForDanmaku = exportSegments.filterNot { it.disabled },
                    burnDanmaku = optionsSnapshot.burnDanmaku,
                    danmakuStyle = selectedDanmakuStyle,
                    danmakuFilter = selectedDanmakuFilter,
                    subtitleModeOverride = effectiveSubMode,
                    explicitSubtitles = explicitSubtitleSnapshot,
                )
                if (id == null) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, I18nCatalog.tr(latestLanguage, "这份剪辑暂时无法导出，请检查素材状态"))
                } else if (plan.notes.isNotEmpty()) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Info,
                        plan.notes.joinToString("；") { localizeEditorExportMessage(latestLanguage, it) },
                    )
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
        val activeResolver = resolver ?: return emptyList()
        if (item.source.kind == ClipSourceKind.SESSION) {
            val resolved = withContext(Dispatchers.IO) { activeResolver.resolve(item.source) }
            if (resolved != null) {
                if (!resolved.hasVideo) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "这是纯音频文件，剪辑需要带画面的素材"))
                    return emptyList()
                }
                val ranges = contiguousMaterialRanges(resolved.parts)
                if (ranges.isNotEmpty()) {
                    val maxEnd = ranges.maxOf { it.endMillis }
                    resolvedMaterials[item.source] = resolved
                    sourceMaxDurations = sourceMaxDurations + (item.source to maxEnd)
                    return ranges.map { range -> ClipSegment.Video(source = item.source, range = range) }
                }
            }
        }
        val info = withContext(Dispatchers.IO) {
            MediaProbe.probe(item.file, ffmpegPath)
        }
        if (info.durationMillis <= 0L) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "这份素材量不出时长，可能文件还没写完或已损坏"))
            return emptyList()
        }
        if (!info.hasVideo) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "这是纯音频文件，剪辑需要带画面的素材"))
            return emptyList()
        }
        sourceMaxDurations = sourceMaxDurations + (item.source to info.durationMillis)
        return listOf(ClipSegment.Video(source = item.source, range = ClipRange(0L, info.durationMillis)))
    }

    fun addAudioSegment(item: MaterialItem, startAtMs: Long) {
        if (item.id in busyMaterialIds) return
        busyMaterialIds = busyMaterialIds + item.id
        scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { MediaProbe.probe(item.file, ffmpegPath) }
                if (!info.hasAudio || info.durationMillis <= 0L) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Warning,
                        I18nCatalog.tr(latestLanguage, "无法读取音频时长或该文件没有音轨"),
                    )
                    return@launch
                }
                val newSeg = ClipAudioSegment(
                    source = item.source,
                    range = ClipRange(0L, info.durationMillis),
                    startAtMillis = startAtMs.coerceAtLeast(0L),
                )
                mutateAudioOnly { proj -> proj.copy(audioSegments = proj.audioSegments + newSeg) }
                selectedAudioId = newSeg.id
                subtitleTrackSelected = false
                activeInspectorTab = InspectorTab.CLIP
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Success,
                    I18nCatalog.tr(latestLanguage, "已添加到独立音频轨"),
                )
            } finally {
                busyMaterialIds = busyMaterialIds - item.id
            }
        }
    }

    fun deleteAudioById(audioId: String) {
        mutateAudioOnly { proj ->
            proj.copy(audioSegments = proj.audioSegments.filterNot { it.id == audioId })
        }
        if (selectedAudioId == audioId) selectedAudioId = null
    }

    fun addToEnd(item: MaterialItem) {
        if (item.tab == MaterialTab.AUDIO) {
            addAudioSegment(item, playheadMsState.longValue)
            return
        }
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
                val currentSegments = project?.segments.orEmpty()
                syncSingleSelection((currentSegments.lastIndex).coerceAtLeast(0), currentSegments)
                if (added.size > 1) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Info,
                        I18nCatalog.format(latestLanguage, "检测到已删除分段，已自动拆分为 {0} 段连续片段", added.size),
                    )
                }
            } finally {
                busyMaterialIds = busyMaterialIds - item.id
            }
        }
    }

    fun insertAt(item: MaterialItem, timeMs: Long) {
        if (item.tab == MaterialTab.AUDIO) {
            addAudioSegment(item, timeMs)
            return
        }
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
                    remapConnectedClipsForProject(proj, list, MainEditKind.INSERT)
                }
                val updated = project?.segments.orEmpty()
                if (insertedAt in updated.indices) {
                    syncSingleSelection(insertedAt, updated)
                    val targetMs = clipOffsetOf(updated, insertedAt).coerceIn(0L, project?.durationMillis ?: 0L)
                    playheadMsState.longValue = targetMs
                    previewPlayer?.seekTo(targetMs)
                }
                if (added.size > 1) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Info,
                        I18nCatalog.format(latestLanguage, "检测到已删除分段，已自动拆分为 {0} 段连续片段", added.size),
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
        val hitRect = timelineBounds ?: trackBounds ?: return null
        if (!hitRect.contains(position)) return null
        val timeBaseRect = trackBounds ?: hitRect
        val rawTimeMs = TimelineMetrics.dropTimeForPointer(
            pointerX = position.x,
            trackLeftPx = timeBaseRect.left,
            scrollPx = trackScrollPxRef[0],
            pxPerSecond = pxPerSecond,
        )
        return resolveExternalDropPlacement(
            segments = currentSegments,
            rawTimeMs = rawTimeMs,
            playheadMs = playheadMsState.longValue,
            pxPerSecond = pxPerSecond,
            magnetEnabled = magnetEnabled,
            altBypass = altBypass,
        )
    }

    fun dropAt(item: MaterialItem, position: Offset) {
        val placement = externalPlacementAt(position, project?.segments.orEmpty(), altBypass = altPressed)
        if (placement == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "请将素材拖放到下方时间线区域，或双击素材 / 点击「+」追加"))
            return
        }
        insertAt(item, placement.timeMs)
    }

    fun importExternalFiles(files: List<File>) {
        if (isDemo) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                I18nCatalog.tr(latestLanguage, "示例模式仅供体验，新建草稿后可导入真实素材"),
            )
            return
        }
        if (files.isEmpty()) return
        if (activeImportJob?.isActive == true) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "正在导入素材，请等待当前批次完成"))
            return
        }
        activeImportJob = scope.launch {
            var successCount = 0
            var failCount = 0
            var subtitleWarn: String? = null
            try {
                val supported = withContext(Dispatchers.IO) {
                    files.filter { it.isFile && catalogTabOf(it.name) != null }
                }
                if (supported.isEmpty()) {
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Warning,
                        I18nCatalog.tr(latestLanguage, "未找到支持的视频、图片或音频文件"),
                    )
                    return@launch
                }
                val firstTab = catalogTabOf(supported.first().name)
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
                val lang = latestLanguage
                feedback = when {
                    successCount > 0 && failCount == 0 && subtitleWarn == null -> FeedbackMessage(
                        DesktopFeedbackTone.Success,
                        if (successCount == 1) {
                            I18nCatalog.tr(lang, "已导入 1 个素材")
                        } else {
                            I18nCatalog.format(lang, "已批量导入 {0} 个素材", successCount)
                        },
                    )
                    successCount > 0 -> FeedbackMessage(
                        DesktopFeedbackTone.Warning,
                        buildString {
                            append(I18nCatalog.format(lang, "已导入 {0} 个素材", successCount))
                            if (failCount > 0) append(I18nCatalog.format(lang, "，{0} 个失败", failCount))
                            if (subtitleWarn != null) append(I18nCatalog.format(lang, "（字幕复制失败：{0}）", subtitleWarn))
                        },
                    )
                    else -> FeedbackMessage(DesktopFeedbackTone.Error, I18nCatalog.tr(lang, "导入失败：无法读取选中文件或文件内容为空"))
                }
            } catch (_: CancellationException) {
                if (successCount > 0) {
                    mediaVersion++
                    feedback = FeedbackMessage(
                        DesktopFeedbackTone.Info,
                        I18nCatalog.format(latestLanguage, "已取消剩余导入（已完成 {0} 个）", successCount),
                    )
                } else {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已取消素材导入"))
                }
            } finally {
                importProgress = null
                activeImportJob = null
            }
        }
    }

    // 注册工作台独占拖放处理器：剪辑页打开期间从资源管理器拖入的文件直接批量导入素材库（示例模式仅提示不写盘）
    val latestImportExternalFiles by rememberUpdatedState(::importExternalFiles)
    val latestOnRegisterDropHandler by rememberUpdatedState(onRegisterDropHandler)
    DisposableEffect(projectId, isDemo) {
        val handler: (List<File>) -> Unit = { dropped -> latestImportExternalFiles(dropped) }
        latestOnRegisterDropHandler(handler)
        onDispose { latestOnRegisterDropHandler(null) }
    }

    fun importFile(tab: MaterialTab) {
        if (isDemo) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                I18nCatalog.tr(latestLanguage, "示例模式仅供体验，新建草稿后可导入真实素材"),
            )
            return
        }
        val lang = latestLanguage
        val picked = DesktopNativeFileDialog.pickOpenFiles(
            title = when (tab) {
                MaterialTab.IMAGE -> I18nCatalog.tr(lang, "选择图片（可多选）")
                MaterialTab.AUDIO -> I18nCatalog.tr(lang, "选择音频（可多选）")
                else -> I18nCatalog.tr(lang, "选择视频（可多选）")
            },
            extensions = when (tab) {
                MaterialTab.IMAGE -> SUPPORTED_IMAGE_EXTENSIONS.toList()
                MaterialTab.AUDIO -> SUPPORTED_AUDIO_EXTENSIONS.toList()
                else -> SUPPORTED_VIDEO_EXTENSIONS.toList()
            },
            filterDescription = when (tab) {
                MaterialTab.IMAGE -> I18nCatalog.tr(lang, "图片文件")
                MaterialTab.AUDIO -> I18nCatalog.tr(lang, "音频文件")
                else -> I18nCatalog.tr(lang, "视频文件")
            },
            owner = parentWindow,
        )
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        if (picked.isEmpty()) return
        importExternalFiles(picked)
    }

    // 增量封面加载：按 segment.id 保留未改动段封面不闪白，批量回传合并状态减少高频重组
    val previewProject = resizeSnapshot?.project ?: project
    val coverKey = remember(previewProject?.segments) {
        previewProject?.segments
            ?.joinToString("|") { seg ->
                val inMs = (seg as? ClipSegment.Video)?.inMillis ?: 0L
                "${seg.id}:$inMs:${seg.source.ref}"
            }
            .orEmpty()
    }
    LaunchedEffect(coverKey, projectDir, resolver) {
        val activeResolver = resolver ?: return@LaunchedEffect
        val segmentsList = previewProject?.segments.orEmpty().take(48)
        val liveIds = segmentsList.mapTo(mutableSetOf()) { it.id }
        coverSignatures.keys.retainAll(liveIds)
        if (segmentCovers.keys.any { it !in liveIds }) {
            segmentCovers = segmentCovers.filterKeys { it in liveIds }
        }
        val sigSnapshot = HashMap(coverSignatures)
        val coversSnapshot = segmentCovers
        val missingTargets = withContext(Dispatchers.IO) {
            segmentsList.mapNotNull { seg ->
                val inMs = (seg as? ClipSegment.Video)?.inMillis ?: 0L
                val sig = "$inMs:${seg.source.ref}"
                if (sigSnapshot[seg.id] == sig && coversSnapshot[seg.id]?.isFile == true) {
                    null
                } else {
                    Triple(seg, inMs, sig)
                }
            }
        }
        if (missingTargets.isEmpty()) return@LaunchedEffect
        val batch = mutableMapOf<String, File>()
        val batchSigs = mutableMapOf<String, String>()
        for ((seg, inMs, sig) in missingTargets) {
            val frame: File? = withContext(Dispatchers.IO) {
                when (seg) {
                    is ClipSegment.Still -> {
                        if (seg.source.kind == ClipSourceKind.FILE) {
                            RecordingStorage.resolveRelative(projectDir, seg.source.ref)?.takeIf { it.isFile }
                        } else null
                    }
                    is ClipSegment.Video -> {
                        val material = resolvedMaterials[seg.source] ?: activeResolver.resolve(seg.source)?.also {
                            resolvedMaterials[seg.source] = it
                        }
                        if (material != null) coverCache.frameForMaterial(material, inMs) else null
                    }
                }
            }
            if (frame != null) {
                batch[seg.id] = frame
                batchSigs[seg.id] = sig
            }
            if (batch.size >= 4) {
                coverSignatures.putAll(batchSigs)
                segmentCovers = segmentCovers + batch
                batch.clear()
                batchSigs.clear()
            }
        }
        if (batch.isNotEmpty()) {
            coverSignatures.putAll(batchSigs)
            segmentCovers = segmentCovers + batch
        }
    }

    val current = project
    val segments = current?.segments.orEmpty()
    val audioSegments = current?.audioSegments.orEmpty()
    val textOverlays = current?.textOverlays.orEmpty()
    val pipOverlays = current?.pipOverlays.orEmpty()
    val markers = current?.markers.orEmpty()
    val addedIds = remember(segments, audioSegments, pipOverlays) {
        addedMaterialIds(segments, audioSegments, pipOverlays)
    }
    val videoSources = remember(segments, pipOverlays) {
        (segments.filterIsInstance<ClipSegment.Video>().map { it.source } + pipOverlays.map { it.source }).distinct()
    }
    LaunchedEffect(videoSources, resolver, storageRevision) {
        val activeResolver = resolver ?: return@LaunchedEffect
        val targets = videoSources.filter {
            it !in sourceMaxDurations || !resolvedMaterials.containsKey(it) || it.kind == ClipSourceKind.SESSION
        }
        if (targets.isEmpty()) return@LaunchedEffect
        val resolvedPair = withContext(Dispatchers.IO) {
            val maxDur = mutableMapOf<ClipSource, Long>()
            val mats = mutableMapOf<ClipSource, ClipMaterial>()
            for (src in targets) {
                val mat = activeResolver.resolve(src) ?: continue
                mats[src] = mat
                val maxEnd = mat.parts
                    .map { it.endMillis }
                    .filter { it > 0L && it < UNKNOWN_MATERIAL_MILLIS }
                    .maxOrNull() ?: 0L
                if (maxEnd > 0L) maxDur[src] = maxEnd
            }
            maxDur to mats
        }
        if (resolvedPair.second.isNotEmpty()) {
            resolvedMaterials.putAll(resolvedPair.second)
            materialsRevision++
        }
        if (resolvedPair.first.isNotEmpty()) {
            val changed = resolvedPair.first.any { (k, v) -> sourceMaxDurations[k] != v }
            if (changed) {
                sourceMaxDurations = sourceMaxDurations + resolvedPair.first
            }
        }
    }

    val segmentMaterials = remember(segments, materialsRevision) {
        buildMap<String, ClipMaterial> {
            for (seg in segments) {
                resolvedMaterials[seg.source]?.let { put(seg.id, it) }
            }
        }
    }

    LaunchedEffect(materialsRevision, waveformCache) {
        val videoFiles = resolvedMaterials.values
            .flatMap { it.parts }
            .map { it.file }
            .distinctBy { it.absolutePath }
        val pending = videoFiles.filter { it.absolutePath !in waveformPeaksByPath }
        for (file in pending) {
            val peeked = waveformCache.peek(file)
            if (peeked != null) {
                waveformPeaksByPath = waveformPeaksByPath + (file.absolutePath to peeked)
            }
            // 在 IO 线程做文件指纹复核，同名覆盖或增长中的录播文件自动刷新波形
            val extracted = waveformCache.peaksFor(file)
            if (extracted !== peeked) {
                waveformPeaksByPath = waveformPeaksByPath + (file.absolutePath to extracted)
            }
        }
    }

    val effectiveSelectedIds = remember(segments, selectedIds, selectedIndex) {
        val valid = selectedIds.filterTo(LinkedHashSet()) { id -> segments.any { it.id == id } }
        valid.ifEmpty {
            segments.getOrNull(selectedIndex)?.let { setOf(it.id) } ?: emptySet()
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

    // 使用 derivedStateOf 收敛 playheadMsState 读取，避免 30fps 播放触发整个剪辑工作台重组
    val canSplitNow by remember(segments) {
        derivedStateOf { canSplitAt(segments, playheadMsState.longValue) }
    }
    val canTrimLeftNow by remember(segments) {
        derivedStateOf { canTrimSegmentAtPlayhead(segments, playheadMsState.longValue, TrimEdge.LEFT) }
    }
    val canTrimRightNow by remember(segments) {
        derivedStateOf { canTrimSegmentAtPlayhead(segments, playheadMsState.longValue, TrimEdge.RIGHT) }
    }
    val currentSliceDisabled by remember(segments) {
        derivedStateOf {
            val idx = resolvePlayheadSegment(segments, playheadMsState.longValue)?.first
            idx != null && segments.getOrNull(idx)?.disabled == true
        }
    }

    // 外部素材库拖入轨道时实时解析磁吸落点与槽位高亮竖线：
    // 仅在 dragGhost != null 时才按需读取 playheadMsState.longValue，彻底消除预览播放期间 30fps 根重组泄漏
    val externalDropPlacement by remember(
        timelineBounds,
        trackBounds,
        pxPerSecond,
        segments,
        magnetEnabled,
        altPressed,
    ) {
        derivedStateOf {
            val pos = dragGhost?.second ?: return@derivedStateOf null
            externalPlacementAt(pos, segments, altBypass = altPressed)
        }
    }
    val totalTrackDurationMs = remember(segments) { totalDurationMs(segments) }
    val danmakuOffsetMs = config.danmakuStyle.sanitized().offsetMillis
    // 裁边拖拽期间冻结弹幕密度图与礼物打点总时长，避免每移动 1px 重建 8192px Skia 密度位图
    val densityDurationMs = if (resizeSnapshot != null) {
        previewProject?.durationMillis ?: totalTrackDurationMs
    } else {
        totalTrackDurationMs
    }
    val danmakuTimestamps = remember(rawDanmakuTimestamps, densityDurationMs, danmakuOffsetMs) {
        shiftTimestampsForDensity(rawDanmakuTimestamps, densityDurationMs, danmakuOffsetMs)
    }
    val giftMarkers = remember(rawGiftMarkers, densityDurationMs, danmakuOffsetMs) {
        GiftMarkers.shiftMarkers(rawGiftMarkers, densityDurationMs, danmakuOffsetMs)
    }
    val externalDropInsertIndex = externalDropPlacement?.slotIndex
    val externalDropTimeMs = externalDropPlacement?.let { minOf(it.timeMs, totalTrackDurationMs) }
    val externalDropSnapped = externalDropPlacement?.snapped == true

    // 预览与导出共用 planExport 切片表，与对应 segments 快照原子打包；纯音量/静音修改直接热更新不重建管线
    var plannedPreview by remember(projectId) { mutableStateOf(PlannedPreviewTimeline()) }
    val previewSlices = plannedPreview.slices
    val previewMediaFilesKey = remember(previewSlices) {
        previewSlices.map { it.file.absolutePath to it.isStill }.distinct()
    }
    var probedBaseCanvas by remember(projectId) { mutableStateOf<Triple<Int, Int, Double>?>(null) }
    LaunchedEffect(previewMediaFilesKey, resolvedFfmpegPath) {
        if (previewSlices.isEmpty()) {
            probedBaseCanvas = null
            return@LaunchedEffect
        }
        val bin = resolvedFfmpegPath ?: return@LaunchedEffect
        val videoFiles = previewSlices.filterNot { it.isStill }.map { it.file }.distinct()
        if (videoFiles.isNotEmpty()) {
            val best = withContext(Dispatchers.IO) {
                videoFiles.mapNotNull { f ->
                    runCatching { MediaProbe.probe(f, bin) }.getOrNull()
                }.filter { it.hasVideo && it.width > 0 && it.height > 0 }
                    .maxByOrNull { it.width.toLong() * it.height }
            }
            if (best != null) {
                val fps = best.fps.takeIf { it in 1.0..120.0 }?.coerceIn(24.0, 60.0) ?: 30.0
                probedBaseCanvas = Triple(best.width, best.height, fps)
            }
        } else {
            // 纯图片工程与 FilmExporter.canvasOf 对齐：取最大面积图片的真实分辨率。
            val stillFiles = previewSlices.filter { it.isStill }.map { it.file }.distinct()
            val bestStill = withContext(Dispatchers.IO) {
                stillFiles.mapNotNull { f ->
                    runCatching { MediaProbe.probeImageDimensions(f, bin) }.getOrNull()
                }.filter { it.first > 0 && it.second > 0 }
                    .maxByOrNull { it.first.toLong() * it.second }
            }
            probedBaseCanvas = bestStill?.let { Triple(it.first, it.second, 30.0) }
        }
    }
    val effectiveBaseCanvas = probedBaseCanvas ?: Triple(1280, 720, 30.0)
    val plannedStructuralKey = remember(plannedPreview.segments) {
        structuralPreviewSignature(plannedPreview.segments)
    }
    fun previewAudioOnly(segId: String, volume: Float, muted: Boolean) {
        val currentSlices = plannedPreview.slices
        if (currentSlices.isEmpty()) return
        val range = segmentTimelineRangeOf(plannedPreview.segments, segId) ?: return
        val cleanVol = sanitizeVolume(volume)
        var changed = false
        val updatedSlices = currentSlices.map { slice ->
            if (slice.atMillis in range.startMillis until range.endMillis &&
                (slice.volume != cleanVol || slice.muted != muted)
            ) {
                changed = true
                slice.copy(volume = cleanVol, muted = muted)
            } else {
                slice
            }
        }
        if (!changed) return
        plannedPreview = plannedPreview.copy(slices = updatedSlices)
        val activePlayer = previewPlayer ?: return
        val playerSlices = if (mainTrackMuted) updatedSlices.map { it.copy(muted = true) } else updatedSlices
        if (!activePlayer.updateSliceAudio(playerSlices)) {
            activePlayer.setSlices(playerSlices, project?.durationMillis ?: 0L)
        }
    }
    LaunchedEffect(previewProject?.segments, resolver, previewPlayer, mainTrackMuted) {
        val p = previewProject ?: return@LaunchedEffect
        val activeResolver = resolver ?: return@LaunchedEffect
        val activePlayer = previewPlayer ?: return@LaunchedEffect
        val prevPlanned = plannedPreview
        if (prevPlanned.slices.isNotEmpty() && structuralTimelineSegmentsEqual(prevPlanned.segments, p.segments)) {
            val updatedSlices = mapSliceAudioBySegmentIntervals(prevPlanned.slices, p.segments)
            plannedPreview = PlannedPreviewTimeline(segments = p.segments, slices = updatedSlices)
            val playerSlices = if (mainTrackMuted) updatedSlices.map { it.copy(muted = true) } else updatedSlices
            if (!activePlayer.updateSliceAudio(playerSlices)) {
                activePlayer.setSlices(playerSlices, p.durationMillis)
            }
            return@LaunchedEffect
        }
        val slices = withContext(Dispatchers.IO) {
            val plan = planExport(
                project = p,
                materialOf = { source -> activeResolver.resolve(source) },
                includeDisabled = true,
                lutFileOf = { ref -> activeResolver.resolveLutFile(ref) },
            )
            (plan as? ExportPlan.Ready)?.slices.orEmpty()
        }
        mappedSessionSubtitles = withContext(Dispatchers.IO) {
            try {
                com.liverec.desktop.translate.mapSliceSubtitles(slices)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Warning,
                    I18nCatalog.format(latestLanguage, "字幕读取失败：{0}", e.message.orEmpty()),
                )
                emptyList()
            }
        }
        plannedPreview = PlannedPreviewTimeline(segments = p.segments, slices = slices)
        val playerSlices = if (mainTrackMuted) slices.map { it.copy(muted = true) } else slices
        activePlayer.setSlices(playerSlices, p.durationMillis)
    }

    LaunchedEffect(audioSegments, previewProject?.durationMillis, resolver, previewPlayer, isDemo) {
        val activePlayer = previewPlayer ?: return@LaunchedEffect
        val activeResolver = resolver
        if (isDemo || audioSegments.isEmpty() || activeResolver == null) {
            activePlayer.setAudioSlices(emptyList())
            return@LaunchedEffect
        }
        val filmMs = previewProject?.durationMillis ?: 0L
        val resolved = withContext(Dispatchers.IO) {
            val out = ArrayList<ExportAudioSlice>()
            for (raw in audioSegments) {
                val seg = sanitizeClipAudioSegment(raw) ?: continue
                val mat = activeResolver.resolve(seg.source) ?: continue
                if (!mat.hasAudio) continue
                val parts = mat.parts.filter { it.endMillis > it.startMillis }
                if (parts.isEmpty()) continue
                val maxByFilm = if (filmMs > 0L) seg.inMillis + (filmMs - seg.startAtMillis).coerceAtLeast(0L) else seg.outMillis
                val effectiveEndWanted = minOf(seg.outMillis, maxByFilm)
                if (effectiveEndWanted <= seg.inMillis) continue
                val group = ArrayList<ExportAudioSlice>(parts.size)
                var cursorAt = seg.startAtMillis
                for (part in parts) {
                    val partEnd = if (part.endMillis == UNKNOWN_MATERIAL_MILLIS) effectiveEndWanted else minOf(effectiveEndWanted, part.endMillis)
                    val start = maxOf(seg.inMillis, part.startMillis)
                    if (partEnd <= start) continue
                    val partDur = partEnd - start
                    group += ExportAudioSlice(
                        file = part.file,
                        inMillis = part.mediaOffsetMillis + (start - part.startMillis).coerceAtLeast(0L),
                        outMillis = part.mediaOffsetMillis + (partEnd - part.startMillis).coerceAtLeast(0L),
                        atMillis = cursorAt,
                        volume = seg.volume,
                        muted = seg.muted,
                        disabled = seg.disabled,
                        audioEnhance = seg.audioEnhance,
                        keyframes = seg.keyframes.trimRange(
                            (cursorAt - seg.startAtMillis).coerceAtLeast(0L),
                            partDur,
                        ),
                        ducking = seg.ducking,
                    )
                    cursorAt += partDur
                }
                if (group.size == 1) {
                    val only = group[0]
                    val (fIn, fOut) = sanitizeFadePair(seg.fadeInMillis, seg.fadeOutMillis, only.durationMillis)
                    group[0] = only.copy(fadeInMillis = fIn, fadeOutMillis = fOut)
                } else if (group.size > 1) {
                    val first = group[0]
                    val last = group[group.lastIndex]
                    group[0] = first.copy(fadeInMillis = seg.fadeInMillis.coerceIn(0L, first.durationMillis))
                    group[group.lastIndex] = last.copy(fadeOutMillis = seg.fadeOutMillis.coerceIn(0L, last.durationMillis))
                }
                out += group
            }
            out
        }
        activePlayer.setAudioSlices(resolved)
    }

    LaunchedEffect(previewPlayer, segments, segmentMaterials, waveformPeaksByPath, audioSegments) {
        val activePlayer = previewPlayer ?: return@LaunchedEffect
        val hasDucking = audioSegments.any { !it.disabled && !it.muted && it.ducking.enabled }
        if (!hasDucking || segments.isEmpty() || waveformPeaksByPath.isEmpty()) {
            activePlayer.setDuckingEnvelopeProvider(null)
        } else {
            val totalMs = totalDurationMs(segments)
            val segSnap = segments
            val matSnap = segmentMaterials
            val peaksSnap = waveformPeaksByPath
            activePlayer.setDuckingEnvelopeProvider { audioSlice ->
                buildPreviewDuckingEnvelope(
                    segments = segSnap,
                    segmentMaterials = matSnap,
                    waveformPeaksByPath = peaksSnap,
                    totalDurationMs = totalMs,
                    ducking = audioSlice.ducking,
                )
            }
        }
    }

    // 会话级缓存弹幕读盘 + 单次时间线投影：绑定结构签名，纯音量/静音调整零重读零重投
    LaunchedEffect(plannedStructuralKey, resolver, resolvedFfmpegPath) {
        val activeResolver = resolver ?: return@LaunchedEffect
        val activeFfmpeg = resolvedFfmpegPath ?: return@LaunchedEffect
        val snapshotSegments = plannedPreview.segments
        val snapshotSlices = plannedPreview.slices
        if (snapshotSlices.isEmpty() && snapshotSegments.isEmpty()) {
            rawProjectedDanmaku = emptyList()
            previewDanmakuPlatform = null
            rawSessionDanmakuCount = 0
            rawGiftMarkers = emptyList()
            return@LaunchedEffect
        }
        val (projectedRaw, computedGifts, resolvedPlatform) = withContext(Dispatchers.IO) {
            val materialCache = HashMap<ClipSource, com.liverec.desktop.editing.ClipMaterial?>()
            val cachedMaterial: (ClipSource) -> com.liverec.desktop.editing.ClipMaterial? = { source ->
                materialCache.getOrPut(source) { activeResolver.resolve(source) }
            }
            val durationCache = HashMap<String, Long>()
            val cachedDuration: (File) -> Long = { part ->
                durationCache.getOrPut(part.absolutePath) {
                    MediaProbe.probe(part, activeFfmpeg).durationMillis
                }
            }
            val localDanmakuCache = HashMap<String, List<DanmakuItem>>()
            val cachedReadDanmaku: (File) -> List<DanmakuItem> = { dir ->
                localDanmakuCache.getOrPut(dir.absolutePath) {
                    EditorSessionDanmakuCache.readDanmaku(dir)
                }
            }
            val raw = if (snapshotSlices.isEmpty()) {
                emptyList()
            } else {
                projectSliceDanmakuItems(
                    slices = snapshotSlices,
                    reader = cachedReadDanmaku,
                    durationOf = cachedDuration,
                    includeNormal = true,
                    includeSuperChat = true,
                    style = null,
                    filter = null,
                    includeGiftBanners = true,
                )
            }
            val totalDurationForGifts = snapshotSegments.sumOf { segment ->
                val video = segment as? ClipSegment.Video
                    ?: return@sumOf segment.durationMillis
                val parts = cachedMaterial(video.source)?.parts.orEmpty()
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
            val gifts = projectGiftMarkers(
                segments = snapshotSegments,
                totalDurationMillis = totalDurationForGifts,
                reader = cachedReadDanmaku,
                platformOf = EditorSessionDanmakuCache::readPlatform,
                materialOf = cachedMaterial,
            )
            val slicePlatforms = snapshotSlices.asSequence()
                .filter { !it.isStill && it.sourceDurationMillis > 0L }
                .mapNotNull { com.liverec.desktop.editing.defaultDanmakuSessionDirOf(it.file) }
                .distinctBy { it.absolutePath }
                .filter { cachedReadDanmaku(it).isNotEmpty() }
                .map { EditorSessionDanmakuCache.readPlatform(it) }
                .toSet()
            val singlePlatform = slicePlatforms.singleOrNull()
            Triple(raw, gifts, singlePlatform)
        }
        rawProjectedDanmaku = projectedRaw
        previewDanmakuPlatform = resolvedPlatform
        rawSessionDanmakuCount = projectedRaw.size
        rawGiftMarkers = computedGifts
    }

    // 样式开关与过滤规则变更时，仅在后台内存过滤已投影弹幕（过滤变更 150ms 防抖；字号/透明度/速度调节零触发）
    var lastFilteredProjectionRef by remember(projectId) { mutableStateOf<List<DanmakuItem>?>(null) }
    LaunchedEffect(
        rawProjectedDanmaku,
        effectiveDanmakuStyle.showNormal,
        effectiveDanmakuStyle.showSuperChat,
        effectiveDanmakuStyle.displayMode,
        effectiveDanmakuStyle.chatShowGifts,
        effectiveDanmakuFilter,
    ) {
        val currentRaw = rawProjectedDanmaku
        if (currentRaw.isEmpty()) {
            lastFilteredProjectionRef = currentRaw
            previewDanmakuItems = emptyList()
            rawDanmakuTimestamps = emptyList()
            return@LaunchedEffect
        }
        val isNewProjection = currentRaw !== lastFilteredProjectionRef
        lastFilteredProjectionRef = currentRaw
        if (!isNewProjection) delay(150)
        val showNormal = effectiveDanmakuStyle.showNormal
        val showSuperChat = effectiveDanmakuStyle.showSuperChat
        val keepChatGifts = effectiveDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM &&
            effectiveDanmakuStyle.chatShowGifts
        val filterSnap = effectiveDanmakuFilter.sanitized()
        val (filteredItems, timestamps) = withContext(Dispatchers.Default) {
            val byKind = when {
                !showNormal && !showSuperChat && !keepChatGifts -> emptyList()
                showNormal && showSuperChat -> currentRaw
                else -> currentRaw.filter { item ->
                    when (item.kind) {
                        DanmakuKind.SUPER_CHAT -> showSuperChat
                        DanmakuKind.GIFT, DanmakuKind.MEMBER -> showNormal || keepChatGifts
                        else -> showNormal
                    }
                }
            }
            val filtered = DanmakuFilter.apply(byKind, filterSnap)
            filtered to filtered.map { it.atMillis }
        }
        previewDanmakuItems = filteredItems
        rawDanmakuTimestamps = timestamps
    }

    // 预览开启弹幕时渐进预载表情位图（与播放器及 Skia 压制保持 1:1 表情对齐；示例模式纯内存跳过联网）
    LaunchedEffect(showDanmaku, previewDanmakuItems, isDemo) {
        if (isDemo || !showDanmaku || previewDanmakuItems.isEmpty()) return@LaunchedEffect
        EmoteImages.preloadProgressive(previewDanmakuItems) { loaded ->
            previewDanmakuEmotes = loaded
        }
    }

    // 聊天流模式开启头像时渐进预载 64px 缩图头像（含 B 站 UID 批量解析补齐；示例模式跳过联网与缓存落盘）
    val needPreviewChatAvatars = !isDemo && showDanmaku &&
        activeDanmakuStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM &&
        activeDanmakuStyle.chatShowAvatar
    LaunchedEffect(needPreviewChatAvatars, previewDanmakuItems, previewDanmakuPlatform, isDemo) {
        if (isDemo || !needPreviewChatAvatars || previewDanmakuItems.isEmpty()) {
            previewDanmakuAvatars = emptyMap()
            return@LaunchedEffect
        }
        try {
            EmoteImages.preloadProgressiveChatAvatarsForItems(
                items = previewDanmakuItems,
                sessionPlatform = previewDanmakuPlatform,
            ) { loaded ->
                previewDanmakuAvatars = loaded
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("ClipEditorScreen", "加载剪辑预览聊天流头像失败：${e.message}")
        }
    }

    // 智能剪口播文档：保留已删条目快照（经由 applySpeechCut / Undo 维护），无快照时在后台线程构建；裁剪/字幕拖拽期间暂停
    LaunchedEffect(speechCutDoc, activeSubtitles, totalTrackDurationMs, speechCutOptions, resizeSnapshot, subtitleGestureSnapshot) {
        if (speechCutDoc != null || resizeSnapshot != null || subtitleGestureSnapshot != null) return@LaunchedEffect
        if (activeSubtitles.isEmpty()) {
            autoSpeechCutDoc = SpeechCutDocument(emptyList(), totalTrackDurationMs.coerceAtLeast(0L))
            return@LaunchedEffect
        }
        val built = withContext(Dispatchers.Default) {
            buildSpeechCutDocument(
                cues = activeSubtitles,
                totalDurationMillis = totalTrackDurationMs,
                options = speechCutOptions,
            )
        }
        autoSpeechCutDoc = built
    }
    val effectiveSpeechCutDoc = speechCutDoc ?: autoSpeechCutDoc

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
        val activePlayer = previewPlayer ?: return@LaunchedEffect
        activePlayer.positionMillis.collect { pos ->
            if (activePlayer.playing.value) playheadMsState.longValue = pos
        }
    }

    var isScrubbing by remember(projectId) { mutableStateOf(false) }
    fun seekTo(timeMs: Long, syncSelection: Boolean = true) {
        val total = project?.durationMillis ?: 0L
        val clamped = timeMs.coerceIn(0L, total)
        playheadMsState.longValue = clamped
        previewPlayer?.seekTo(clamped)
        if (syncSelection) {
            val currentSegments = project?.segments.orEmpty()
            if (resolveBatchIds(currentSegments).size <= 1) {
                resolvePlayheadSegment(currentSegments, clamped)?.let { (index, _) ->
                    syncSingleSelection(index, currentSegments)
                }
            }
        }
    }

    val demoPlayheadFlow = remember(demoSession) {
        MutableStateFlow(if (demoSession != null) GuideDemoFixtures.DEMO_INITIAL_POSITION_MS else 0L)
    }
    LaunchedEffect(demoSession) {
        if (demoSession == null) return@LaunchedEffect
        snapshotFlow { playheadMsState.longValue }.collect { demoPlayheadFlow.value = it }
    }
    LaunchedEffect(demoSession, demoPlaying) {
        val ds = demoSession ?: return@LaunchedEffect
        if (!demoPlaying) return@LaunchedEffect
        while (true) {
            delay(50L)
            val total = project?.durationMillis ?: ds.project.durationMillis
            if (total <= 0L) continue
            val next = playheadMsState.longValue + 50L
            playheadMsState.longValue = if (next >= total) 0L else next
        }
    }

    LaunchedEffect(
        projectId,
        loading,
        textEditing,
        danmakuPopoverOpen,
        highlightSource,
        shortcutHelpOpen,
        windowFocused,
        suppressEditorKeys,
    ) {
        if (!suppressEditorKeys && !loading && project != null && windowFocused && !textEditing && !danmakuPopoverOpen && highlightSource == null && !shortcutHelpOpen) {
            runCatching { editorFocus.requestFocus() }
        }
    }

    fun markIn() {
        val current = project ?: return
        if (current.segments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "请先添加素材后再设置入点"))
            return
        }
        val nextIn = playheadMsState.longValue.coerceIn(0L, current.durationMillis)
        markInMs = nextIn
        exportMarkedRangeOnly = markOutMs != null && markOutMs!! > nextIn
        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(latestLanguage, "已设入点 {0}", Format.formatClock(nextIn)))
    }

    fun markOut() {
        val current = project ?: return
        if (current.segments.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "请先添加素材后再设置出点"))
            return
        }
        val nextOut = playheadMsState.longValue.coerceIn(0L, current.durationMillis)
        markOutMs = nextOut
        exportMarkedRangeOnly = markInMs != null && nextOut > markInMs!!
        feedback = FeedbackMessage(
            if (markInMs != null && nextOut > markInMs!!) DesktopFeedbackTone.Success else DesktopFeedbackTone.Warning,
            if (markInMs != null && nextOut > markInMs!!) {
                I18nCatalog.format(latestLanguage, "已设出点 {0}", Format.formatClock(nextOut))
            } else {
                I18nCatalog.format(latestLanguage, "已设出点 {0}；出点必须晚于入点", Format.formatClock(nextOut))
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
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "礼物高光区间为空，无法预填导出范围"))
            return
        }
        seekTo(marker.atMillis)
        markInMs = start
        markOutMs = end
        exportMarkedRangeOnly = true
        exportOptions = exportOptions.copy(burnDanmaku = true, burnGiftBanners = true)
        activeInspectorTab = InspectorTab.EXPORT
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已预填礼物高光导出区间；确认后再点击「导出成片」"))
    }

    fun setMarksToSegment(index: Int) {
        val currentSegments = project?.segments.orEmpty()
        if (index !in currentSegments.indices) return
        val start = clipOffsetOf(currentSegments, index)
        markInMs = start
        markOutMs = start + currentSegments[index].durationMillis
        syncSingleSelection(index, currentSegments)
        exportMarkedRangeOnly = currentSegments[index].durationMillis > 0L
        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(latestLanguage, "已设第 {0} 段为入出点区间", index + 1))
    }

    fun extractRangeBetween(startMs: Long, endMs: Long) {
        val current = project ?: return
        val start = startMs.coerceIn(0L, current.durationMillis)
        val end = endMs.coerceIn(0L, current.durationMillis)
        if (end <= start) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "出点必须晚于入点"))
            return
        }
        val extracted = editorExportSegmentsForRange(current.segments, start, end)
        if (extracted.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "所选区间太短，无法提取有效片段"))
            return
        }
        val aux = sliceAuxiliaryTracksForRange(current, start, end)
        mutate {
            it.copy(
                segments = extracted,
                audioSegments = aux.audioSegments,
                textOverlays = aux.textOverlays,
                pipOverlays = aux.pipOverlays,
                markers = aux.markers,
            )
        }
        syncSingleSelection(0, project?.segments.orEmpty())
        seekTo(0L)
        clearMarks()
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            I18nCatalog.format(latestLanguage, "已提取区间（{0} 段 · {1}）", extracted.size, Format.formatDuration(totalDurationMs(extracted))),
        )
    }

    fun extractRangeFromMarks() {
        val start = markInMs
        val end = markOutMs
        if (start == null || end == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "请先设置入点和出点"))
            return
        }
        extractRangeBetween(start, end)
    }

    fun beginTimelineScrub() {
        isScrubbing = true
        previewPlayer?.beginScrub()
    }

    fun endTimelineScrub() {
        isScrubbing = false
        previewPlayer?.endScrub()
        val currentSegments = project?.segments.orEmpty()
        if (resolveBatchIds(currentSegments).size <= 1) {
            resolvePlayheadSegment(currentSegments, playheadMsState.longValue)?.let { (index, _) ->
                syncSingleSelection(index, currentSegments)
            }
        }
    }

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
                feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已加入剪辑"))
            },
        )
    }

    fun splitAtTimelineMillis(targetMs: Long) {
        val currentSegments = project?.segments.orEmpty()
        val located = resolvePlayheadSegment(currentSegments, targetMs)
        val index = located?.first
        val target = index?.let { currentSegments.getOrNull(it) }
        val halves = located?.let { (_, offset) -> target?.let { splitSegment(it, offset) } }
        when {
            located == null -> feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "先把播放头点到要切开的位置"))
            halves == null -> feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                if (target is ClipSegment.Still) {
                    I18nCatalog.tr(latestLanguage, "图片每段至少要 1 秒，播放头离两端都太近了")
                } else {
                    I18nCatalog.format(latestLanguage, "最少保留 {0} 毫秒，播放头再挪开一点", MIN_VIDEO_MILLIS)
                },
            )
            index != null -> {
                val (first, second) = halves
                val oldId = target?.id.orEmpty()
                mutate {
                    val list = it.segments.toMutableList()
                    list[index] = first
                    list.add(index + 1, second)
                    val remapped = remapConnectedClipsForProject(it, list, MainEditKind.SPLIT)
                    val nextCompounds = if (oldId.isNotEmpty() && remapped.compoundClips.isNotEmpty()) {
                        CompoundClipsLogic.splitCompoundAtSegmentSplit(
                            compounds = remapped.compoundClips,
                            oldSegmentId = oldId,
                            leftSegmentId = first.id,
                            rightSegmentId = second.id,
                            splitCollapsedCompound = true,
                        )
                    } else remapped.compoundClips
                    remapped.copy(compoundClips = nextCompounds)
                }
                syncSingleSelection(index + 1, project?.segments.orEmpty())
                seekTo(targetMs, syncSelection = false)
            }
        }
    }

    fun splitAtPlayhead() {
        splitAtTimelineMillis(playheadMsState.longValue)
    }

    fun applySpeechCutMutation(cutRanges: List<ClipRange>, actionLabel: String) {
        val currentProj = project ?: return
        val lang = latestLanguage
        val preparation = prepareEditorSpeechCut(
            segments = currentProj.segments,
            cues = activeSubtitles,
            document = effectiveSpeechCutDoc,
            cutRanges = cutRanges,
            options = speechCutOptions,
            projectSubtitlesStale = projectSubtitlesStale,
            language = lang,
        )
        val res = preparation.result
        if (res == null) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Warning,
                preparation.warning ?: I18nCatalog.format(lang, "{0}：无法执行", actionLabel),
            )
            return
        }
        if (cutRanges.isEmpty() || res.appliedCutRanges.isEmpty() || res.segments == currentProj.segments) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                I18nCatalog.format(lang, "{0}：目标区间过短，未产生可裁除改动", actionLabel),
            )
            return
        }
        undo.push(undoSnapshot(currentProj))
        resizeSnapshot = null
        speechCutRebuildJob?.cancel()
        val stamped = remapConnectedClipsForProject(currentProj, res.segments, MainEditKind.DELETE)
            .copy(updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        lastCommittedCuesRef[0] = null
        projectSubtitles = res.cues
        subtitlesTimelineRevision = timelineRevision
        speechCutDoc = res.document
        dirty = true
        persistProjectSubtitlesAsync(res.cues)
        syncSelectionAfterSegmentsChange(stamped.segments)
        if (selectedTransitionFromSegId != null) {
            val tIdx = stamped.segments.indexOfFirst { it.id == selectedTransitionFromSegId }
            if (tIdx !in 0 until (stamped.segments.size - 1) ||
                stamped.segments[tIdx].disabled || stamped.segments[tIdx + 1].disabled
            ) {
                selectedTransitionFromSegId = null
            }
        }
        if (draftTransformOverride != null && stamped.segments.none { it.id == draftTransformOverride!!.first }) {
            draftTransformOverride = null
        }
        if (draftColorAdjustOverride != null && stamped.segments.none { it.id == draftColorAdjustOverride!!.first }) {
            draftColorAdjustOverride = null
        }
        val projectedPlayhead = reprojectTimelineMillisAfterCuts(playheadMsState.longValue, res.appliedCutRanges)
            .coerceIn(0L, stamped.durationMillis)
        playheadMsState.longValue = projectedPlayhead
        previewPlayer?.seekTo(projectedPlayhead)
        val removedSec = String.format(java.util.Locale.US, "%.1fs", res.removedDurationMillis / 1000.0)
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            I18nCatalog.format(lang, "{0}：已删减 {1}，按 Ctrl+Z 可撤销", actionLabel, removedSec),
        )
    }

    fun splitAtSpeechBoundary(timelineMillis: Long) {
        val currentProj = project ?: return
        if (projectSubtitlesStale) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "时间线已手动调整，请重新识别字幕后再剪口播"))
            return
        }
        val nextSegments = splitSegmentsAtSpeechBoundary(currentProj.segments, timelineMillis)
        if (nextSegments == currentProj.segments) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "该口播边界紧邻片段端头，无法再分割"))
            return
        }
        val subtitlesWereCurrent = projectSubtitles != null && !projectSubtitlesStale
        undo.push(undoSnapshot(currentProj))
        resizeSnapshot = null
        val stamped = remapConnectedClipsForProject(currentProj, nextSegments, MainEditKind.SPLIT)
            .copy(updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        if (subtitlesWereCurrent) subtitlesTimelineRevision = timelineRevision
        dirty = true
        seekTo(timelineMillis)
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已在 {0} 处分割片段", timecode(timelineMillis)))
    }

    fun commitSubtitleItems(
        nextItems: List<EditorSubtitleItem>,
        pushUndo: Boolean = true,
        clearSpeechCut: Boolean = true,
        debouncePersist: Boolean = false,
        alignRevision: Boolean = !projectSubtitlesStale,
    ) {
        val currentProj = project ?: return
        if (pushUndo) {
            undo.push(undoSnapshot(currentProj))
        }
        subtitleItems = nextItems
        val nextCues = unwrapSubtitleCues(nextItems)
        lastCommittedCuesRef[0] = nextCues
        projectSubtitles = nextCues
        if (alignRevision) {
            subtitlesTimelineRevision = timelineRevision
        }
        if (clearSpeechCut) {
            speechCutRebuildJob?.cancel()
            speechCutDoc = null
        }
        dirty = true
        subtitlePersistDebounceJob?.cancel()
        if (debouncePersist) {
            pendingSubtitleFlushRef[0] = nextCues
            subtitlePersistDebounceJob = scope.launch {
                kotlinx.coroutines.delay(300)
                if (pendingSubtitleFlushRef[0] === nextCues) {
                    pendingSubtitleFlushRef[0] = null
                }
                persistProjectSubtitlesAsync(nextCues)
            }
        } else {
            pendingSubtitleFlushRef[0] = null
            persistProjectSubtitlesAsync(nextCues)
        }
    }

    fun realignSubtitlesToTimeline() {
        val currentProj = project ?: return
        undo.push(undoSnapshot(currentProj))
        val materialized = projectSubtitles ?: activeSubtitles
        val synced = syncSubtitleItems(materialized, subtitleItems)
        subtitleItems = synced
        val nextCues = unwrapSubtitleCues(synced)
        lastCommittedCuesRef[0] = nextCues
        projectSubtitles = nextCues
        subtitlesTimelineRevision = timelineRevision
        speechCutRebuildJob?.cancel()
        speechCutDoc = null
        dirty = true
        subtitlePersistDebounceJob?.cancel()
        persistProjectSubtitlesAsync(nextCues)
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            I18nCatalog.tr(latestLanguage, "已按当前位置对齐字幕，可继续微调时间或文字"),
        )
    }

    fun addSubtitleAt(startMillis: Long) {
        if (subtitleTrackLocked) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "字幕轨已锁定，请先解锁后再编辑"))
            return
        }
        val baseItems = if (projectSubtitles == null && subtitleItems.isEmpty() && activeSubtitles.isNotEmpty()) {
            syncSubtitleItems(activeSubtitles)
        } else {
            subtitleItems
        }
        val (next, created) = addCueAt(
            items = baseItems,
            startMillis = startMillis,
            durationMillis = DEFAULT_NEW_SUBTITLE_MILLIS,
            source = I18nCatalog.tr(latestLanguage, "新字幕"),
            totalDurationMs = project?.durationMillis,
        )
        commitSubtitleItems(next, pushUndo = true)
        selectedSubtitleId = created.id
        subtitleTrackSelected = true
        activeInspectorTab = InspectorTab.OVERLAY
        inspectorCollapsed = false
        showSubtitles = true
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            I18nCatalog.tr(latestLanguage, "已在播放头新建字幕，可直接修改文本与时间"),
        )
    }

    fun updateSubtitleTextById(id: String, source: String, translation: String) {
        if (subtitleTrackLocked) return
        val next = updateCueText(subtitleItems, id, source, translation)
        if (next !== subtitleItems) {
            val needUndo = subtitleTextSessionPushedId != id
            if (needUndo) subtitleTextSessionPushedId = id
            commitSubtitleItems(next, pushUndo = needUndo, debouncePersist = true)
        }
    }

    fun updateSubtitleTimingById(id: String, startMillis: Long, endMillis: Long) {
        if (subtitleTrackLocked) return
        val next = updateCueTiming(subtitleItems, id, startMillis, endMillis, totalDurationMs = project?.durationMillis)
        if (next !== subtitleItems) {
            commitSubtitleItems(next, pushUndo = true)
        }
    }

    fun splitSubtitleByIdAt(id: String, millis: Long) {
        if (subtitleTrackLocked) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "字幕轨已锁定，请先解锁后再分割"))
            return
        }
        val (next, rightId) = splitCueAt(subtitleItems, id, millis)
        if (rightId == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "分割点过近字幕边缘，请移至字幕中间再试"))
            return
        }
        commitSubtitleItems(next, pushUndo = true)
        selectedSubtitleId = rightId
        subtitleTrackSelected = true
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已分割字幕"))
    }

    fun mergeSubtitleWithNextById(id: String) {
        if (subtitleTrackLocked) return
        val (next, keptId) = mergeWithNextCue(subtitleItems, id)
        if (keptId == null) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已是最后一条字幕，无法继续合并"))
            return
        }
        commitSubtitleItems(next, pushUndo = true)
        selectedSubtitleId = keptId
        subtitleTrackSelected = true
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已合并下一条字幕"))
    }

    fun deleteSubtitleById(id: String) {
        if (subtitleTrackLocked) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "字幕轨已锁定，请先解锁后再删除"))
            return
        }
        val next = deleteCue(subtitleItems, id)
        if (next.size == subtitleItems.size) return
        commitSubtitleItems(next, pushUndo = true)
        if (selectedSubtitleId == id) {
            selectedSubtitleId = null
            subtitleTrackSelected = false
        }
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已删除字幕"))
    }

    fun shiftAllSubtitlesBy(deltaMillis: Long) {
        if (subtitleTrackLocked || subtitleItems.isEmpty()) return
        val next = shiftAllCues(subtitleItems, deltaMillis, totalDurationMs = project?.durationMillis)
        commitSubtitleItems(next, pushUndo = true)
        val label = if (deltaMillis > 0) "+${deltaMillis / 1000.0}s" else "${deltaMillis / 1000.0}s"
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            I18nCatalog.format(latestLanguage, "已将全部字幕整体偏移 {0}", label),
        )
    }

    fun importSubtitlesFromSrt() {
        if (subtitleTrackLocked) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "字幕轨已锁定，请先解锁后再编辑"))
            return
        }
        val file = DesktopNativeFileDialog.pickOpenFile(
            title = I18nCatalog.tr(latestLanguage, "导入 SRT 字幕"),
            extensions = listOf("srt"),
            filterDescription = "SRT (*.srt)",
        ) ?: return
        val imported = runCatching {
            importSrtToEditorItems(file.readText(Charsets.UTF_8))
        }.getOrElse { err ->
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Error,
                I18nCatalog.format(latestLanguage, "导入 SRT 失败：{0}", err.message ?: "读取失败"),
            )
            return
        }
        if (imported.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "未在该 SRT 中解析出有效字幕"))
            return
        }
        commitSubtitleItems(imported, pushUndo = true)
        selectedSubtitleId = imported.firstOrNull()?.id
        showSubtitles = true
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Success,
            I18nCatalog.format(latestLanguage, "已导入 {0} 条字幕", imported.size),
        )
    }

    fun exportSubtitlesToSrt() {
        if (subtitleItems.isEmpty()) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "当前没有可导出的字幕"))
            return
        }
        val defaultName = ((project?.name ?: "subtitles").replace(Regex("""[\\/:*?"<>|]"""), "_")) + ".srt"
        val rawTarget = DesktopNativeFileDialog.pickSaveFile(
            title = I18nCatalog.tr(latestLanguage, "导出 SRT 字幕"),
            defaultFileName = defaultName,
            extensions = listOf("srt"),
            filterDescription = "SRT (*.srt)",
        ) ?: return
        val target = if (rawTarget.name.lowercase().endsWith(".srt")) rawTarget else File(rawTarget.parentFile, rawTarget.name + ".srt")
        runCatching {
            target.writeText(exportEditorItemsToSrt(subtitleItems), Charsets.UTF_8)
        }.onSuccess {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Success,
                I18nCatalog.format(latestLanguage, "已导出字幕：{0}", target.name),
            )
        }.onFailure { err ->
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Error,
                I18nCatalog.format(latestLanguage, "导出 SRT 失败：{0}", err.message ?: "写入失败"),
            )
        }
    }

    fun duplicateSegmentAt(index: Int) {
        val segment = project?.segments?.getOrNull(index) ?: return
        val duplicateId = java.util.UUID.randomUUID().toString()
        val duplicate = when (segment) {
            is ClipSegment.Video -> segment.copy(id = duplicateId)
            is ClipSegment.Still -> segment.copy(id = duplicateId)
        }
        mutate { current ->
            remapConnectedClipsForProject(
                current,
                current.segments.toMutableList().apply { add(index + 1, duplicate) },
                MainEditKind.INSERT,
            )
        }
        syncSingleSelection(index + 1, project?.segments.orEmpty())
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已复制第 {0} 段", index + 1))
    }

    fun duplicateSelected() {
        val currentProj = project ?: return
        val currentSegments = currentProj.segments
        val ids = resolveBatchIds(currentSegments)
        if (ids.size <= 1) {
            val targetIdx = currentSegments.indexOfFirst { it.id in ids }
                .takeIf { it >= 0 } ?: selectedIndex
            duplicateSegmentAt(targetIdx)
            return
        }
        val oldIds = currentSegments.mapTo(HashSet()) { it.id }
        val nextSegments = duplicateSegmentsByIds(currentSegments, ids)
        if (nextSegments == currentSegments) return
        mutate { remapConnectedClipsForProject(it, nextSegments, MainEditKind.INSERT) }
        val updated = project?.segments.orEmpty()
        val newIds = updated.filter { it.id !in oldIds }.mapTo(LinkedHashSet()) { it.id }
        if (newIds.isNotEmpty()) {
            val firstNew = updated.indexOfFirst { it.id in newIds }.coerceAtLeast(0)
            selectedIds = newIds
            selectedIndex = firstNew
            selectionAnchorIndex = firstNew
        }
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已批量复制 {0} 段", newIds.size))
    }

    fun deleteSelected() {
        val currentProj = project ?: return
        val currentSegments = currentProj.segments
        if (currentSegments.isEmpty()) return
        val ids = resolveBatchIds(currentSegments)
        if (ids.size > 1) {
            val firstIdx = currentSegments.indexOfFirst { it.id in ids }.coerceAtLeast(0)
            val deletedStartMs = clipOffsetOf(currentSegments, firstIdx)
            val nextSegments = deleteSegmentsByIds(currentSegments, ids)
            if (nextSegments == currentSegments) return
            undo.push(undoSnapshot(currentProj))
            resizeSnapshot = null
            speechCutRebuildJob?.cancel()
            val stamped = remapConnectedClipsForProject(currentProj, nextSegments, MainEditKind.DELETE)
                .copy(updatedAtMillis = System.currentTimeMillis())
            setTimelineProject(stamped)
            speechCutDoc = null
            dirty = true
            syncSingleSelection(
                firstIdx.coerceIn(0, (stamped.segments.size - 1).coerceAtLeast(0)),
                stamped.segments,
            )
            seekTo(deletedStartMs.coerceIn(0L, stamped.durationMillis), syncSelection = false)
            if (!textEditing) runCatching { editorFocus.requestFocus() }
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(latestLanguage, "已批量删除 {0} 段（按 Ctrl+Z 可撤销）", ids.size))
            return
        }
        val idx = currentSegments.indexOfFirst { it.id in ids }
            .takeIf { it >= 0 } ?: selectedIndex
        if (idx !in currentSegments.indices) return
        val deletedStartMs = clipOffsetOf(currentSegments, idx)
        val nextSegments = deleteSegment(currentSegments, idx)
        undo.push(undoSnapshot(currentProj))
        resizeSnapshot = null
        speechCutRebuildJob?.cancel()
        val stamped = remapConnectedClipsForProject(currentProj, nextSegments, MainEditKind.DELETE)
            .copy(updatedAtMillis = System.currentTimeMillis())
        setTimelineProject(stamped)
        speechCutDoc = null
        dirty = true
        syncSingleSelection(idx.coerceIn(0, (stamped.segments.size - 1).coerceAtLeast(0)), stamped.segments)
        seekTo(deletedStartMs.coerceIn(0L, stamped.durationMillis), syncSelection = false)
        if (!textEditing) runCatching { editorFocus.requestFocus() }
    }

    fun moveSegment(from: Int, to: Int) {
        mutate { remapConnectedClipsForProject(it, reorderSegments(it.segments, from, to), MainEditKind.MOVE) }
        val updatedSegments = project?.segments.orEmpty()
        if (to in updatedSegments.indices) {
            syncSingleSelection(to, updatedSegments)
            seekTo(clipOffsetOf(updatedSegments, to), syncSelection = false)
        }
    }

    fun undoOnce() {
        val currentProject = project ?: return
        val previous = undo.undo(undoSnapshot(currentProject))
        if (previous != null) {
            speechCutRebuildJob?.cancel()
            subtitlePersistDebounceJob?.cancel()
            subtitleTextSessionPushedId = null
            lastCommittedCuesRef[0] = null
            draftTransformOverride = null
            draftColorAdjustOverride = null
            setTimelineProject(previous.project)
            val restored = previous.rebasedAt(timelineRevision)
            projectSubtitles = restored.projectSubtitles
            subtitlesTimelineRevision = restored.subtitlesTimelineRevision
            speechCutDoc = restored.speechCutDoc
            dirty = true
            persistProjectSubtitlesAsync(restored.projectSubtitles)
            syncSelectionAfterSegmentsChange(restored.project.segments)
            if (selectedAudioId != null && restored.project.audioSegments.none { it.id == selectedAudioId }) {
                selectedAudioId = null
            }
            if (selectedTextOverlayId != null && restored.project.textOverlays.none { it.id == selectedTextOverlayId }) {
                selectedTextOverlayId = null
            }
            if (selectedPipOverlayId != null && restored.project.pipOverlays.none { it.id == selectedPipOverlayId }) {
                selectedPipOverlayId = null
            }
            if (selectedTransitionFromSegId != null) {
                val idx = restored.project.segments.indexOfFirst { it.id == selectedTransitionFromSegId }
                if (idx !in 0 until (restored.project.segments.size - 1) ||
                    restored.project.segments[idx].disabled || restored.project.segments[idx + 1].disabled
                ) {
                    selectedTransitionFromSegId = null
                }
            }
            exportOptions = exportOptions.copy(canvasSettings = restored.project.canvasSettings)
            seekTo(playheadMsState.longValue.coerceIn(0L, restored.project.durationMillis), syncSelection = false)
        }
    }

    fun redoOnce() {
        val currentProject = project ?: return
        val next = undo.redo(undoSnapshot(currentProject))
        if (next != null) {
            speechCutRebuildJob?.cancel()
            subtitlePersistDebounceJob?.cancel()
            subtitleTextSessionPushedId = null
            lastCommittedCuesRef[0] = null
            draftTransformOverride = null
            draftColorAdjustOverride = null
            setTimelineProject(next.project)
            val restored = next.rebasedAt(timelineRevision)
            projectSubtitles = restored.projectSubtitles
            subtitlesTimelineRevision = restored.subtitlesTimelineRevision
            speechCutDoc = restored.speechCutDoc
            dirty = true
            persistProjectSubtitlesAsync(restored.projectSubtitles)
            syncSelectionAfterSegmentsChange(restored.project.segments)
            if (selectedAudioId != null && restored.project.audioSegments.none { it.id == selectedAudioId }) {
                selectedAudioId = null
            }
            if (selectedTextOverlayId != null && restored.project.textOverlays.none { it.id == selectedTextOverlayId }) {
                selectedTextOverlayId = null
            }
            if (selectedPipOverlayId != null && restored.project.pipOverlays.none { it.id == selectedPipOverlayId }) {
                selectedPipOverlayId = null
            }
            if (selectedTransitionFromSegId != null) {
                val idx = restored.project.segments.indexOfFirst { it.id == selectedTransitionFromSegId }
                if (idx !in 0 until (restored.project.segments.size - 1) ||
                    restored.project.segments[idx].disabled || restored.project.segments[idx + 1].disabled
                ) {
                    selectedTransitionFromSegId = null
                }
            }
            exportOptions = exportOptions.copy(canvasSettings = restored.project.canvasSettings)
            seekTo(playheadMsState.longValue.coerceIn(0L, restored.project.durationMillis), syncSelection = false)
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

    fun trimToPlayhead(edge: TrimEdge) {
        val currentProj = project ?: return
        val res = trimSegmentToPlayhead(currentProj.segments, playheadMsState.longValue, edge)
        if (res == null) {
            feedback = FeedbackMessage(
                DesktopFeedbackTone.Info,
                if (edge == TrimEdge.LEFT) {
                    I18nCatalog.tr(latestLanguage, "当前位置无法向左裁剪（保留右侧不足最小时长）")
                } else {
                    I18nCatalog.tr(latestLanguage, "当前位置无法向右裁剪（保留左侧不足最小时长）")
                },
            )
            return
        }
        val (nextSegments, nextPlayhead) = res
        val located = resolvePlayheadSegment(currentProj.segments, playheadMsState.longValue)
        val editKind = if (edge == TrimEdge.LEFT) MainEditKind.TRIM_LEFT else MainEditKind.TRIM_RIGHT
        mutate { remapConnectedClipsForProject(it, nextSegments, editKind) }
        located?.first?.let { idx -> syncSingleSelection(idx, project?.segments.orEmpty()) }
        seekTo(nextPlayhead, syncSelection = false)
        if (!textEditing) runCatching { editorFocus.requestFocus() }
    }

    fun toggleDisableAt(index: Int) {
        val currentSeg = project?.segments?.getOrNull(index) ?: return
        val nextHidden = !currentSeg.disabled
        mutate { it.copy(segments = toggleSegmentDisabled(it.segments, index)) }
        syncSingleSelection(index, project?.segments.orEmpty())
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Info,
            if (nextHidden) {
                I18nCatalog.format(latestLanguage, "已隐藏第 {0} 段（导出时将跳过）", index + 1)
            } else {
                I18nCatalog.format(latestLanguage, "已重新启用第 {0} 段", index + 1)
            },
        )
    }

    fun toggleDisableSelected() {
        val currentSegments = project?.segments.orEmpty()
        val ids = resolveBatchIds(currentSegments)
        if (ids.size <= 1) {
            val targetIdx = currentSegments.indexOfFirst { it.id in ids }
                .takeIf { it >= 0 } ?: selectedIndex
            toggleDisableAt(targetIdx)
            return
        }
        val nextSegments = toggleSegmentsDisabledByIds(currentSegments, ids)
        if (nextSegments == currentSegments) return
        val nextHidden = nextSegments.filter { it.id in ids }.all { it.disabled }
        mutate { remapConnectedClipsForProject(it, nextSegments, MainEditKind.INSERT) }
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Info,
            if (nextHidden) {
                I18nCatalog.format(latestLanguage, "已批量隐藏 {0} 段（导出时将跳过）", ids.size)
            } else {
                I18nCatalog.format(latestLanguage, "已批量启用 {0} 段", ids.size)
            },
        )
    }

    fun toggleReverseAt(index: Int) {
        val currentSeg = project?.segments?.getOrNull(index) as? ClipSegment.Video ?: return
        val turningOn = !currentSeg.reversed
        mutate { it.copy(segments = toggleSegmentReversed(it.segments, index)) }
        syncSingleSelection(index, project?.segments.orEmpty())
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = if (turningOn && currentSeg.sourceDurationMillis > 180_000L) {
            FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "已开启倒放（超过 3 分钟片段导出需更多内存与时间）"))
        } else {
            FeedbackMessage(
                DesktopFeedbackTone.Info,
                if (turningOn) {
                    I18nCatalog.format(latestLanguage, "第 {0} 段已开启倒放", index + 1)
                } else {
                    I18nCatalog.format(latestLanguage, "第 {0} 段已恢复正放", index + 1)
                },
            )
        }
    }

    fun toggleMuteAt(index: Int) {
        val currentSeg = project?.segments?.getOrNull(index) as? ClipSegment.Video ?: return
        val turningMuted = !currentSeg.muted
        mutateAudioOnly { it.copy(segments = toggleSegmentMuted(it.segments, index)) }
        syncSingleSelection(index, project?.segments.orEmpty())
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Info,
            if (turningMuted) {
                I18nCatalog.format(latestLanguage, "已静音第 {0} 段", index + 1)
            } else {
                I18nCatalog.format(latestLanguage, "已恢复第 {0} 段声音", index + 1)
            },
        )
    }

    fun toggleMuteSelected() {
        val currentSegments = project?.segments.orEmpty()
        val ids = resolveBatchIds(currentSegments)
        if (ids.size <= 1) {
            val targetIdx = currentSegments.indexOfFirst { it.id in ids }
                .takeIf { it >= 0 } ?: selectedIndex
            toggleMuteAt(targetIdx)
            return
        }
        val nextSegments = toggleSegmentsMutedByIds(currentSegments, ids)
        if (nextSegments == currentSegments) {
            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "所选片段均为图片，无音轨可静音"))
            return
        }
        val selectedVideos = nextSegments.filterIsInstance<ClipSegment.Video>().filter { it.id in ids }
        val turningMuted = selectedVideos.all { it.muted }
        mutateAudioOnly { it.copy(segments = nextSegments) }
        if (!textEditing) runCatching { editorFocus.requestFocus() }
        feedback = FeedbackMessage(
            DesktopFeedbackTone.Info,
            if (turningMuted) {
                I18nCatalog.format(latestLanguage, "已批量静音 {0} 段视频", selectedVideos.size)
            } else {
                I18nCatalog.format(latestLanguage, "已批量恢复 {0} 段声音", selectedVideos.size)
            },
        )
    }

    var freezingFrame by remember(projectId) { mutableStateOf(false) }
    fun freezeFrameAtPlayhead() {
        if (freezingFrame) return
        val currentProj = project ?: return
        val activeResolver = resolver ?: return
        val ffmpegBin = resolvedFfmpegPath ?: return
        val playhead = playheadMsState.longValue
        val located = resolvePlayheadSegment(currentProj.segments, playhead)
        val segIndex = located?.first ?: selectedIndex.takeIf { it in currentProj.segments.indices } ?: return
        val seg = currentProj.segments.getOrNull(segIndex) ?: return
        val targetSegId = seg.id
        val segStart = clipOffsetOf(currentProj.segments, segIndex)
        val localOffsetInSeg = (playhead.coerceIn(segStart, segStart + seg.durationMillis) - segStart)
        freezingFrame = true
        previewPlayer?.pause()
        scope.launch {
            try {
                val stillSource: ClipSource? = when (seg) {
                    is ClipSegment.Still -> seg.source
                    is ClipSegment.Video -> {
                        val extractedName = "freeze_${System.currentTimeMillis()}.png"
                        val outFile = File(File(projectDir, "media"), extractedName)
                        val ok = withContext(Dispatchers.IO) {
                            // 单独针对选中片段规划切片，彻底避开接缝归属前段及预览缓存滞后问题。
                            val singlePlan = planExport(
                                ClipProject(currentProj.name, listOf(seg)),
                                { activeResolver.resolve(it) },
                                includeDisabled = true,
                            ) as? ExportPlan.Ready ?: return@withContext false
                            val videoSlices = singlePlan.slices.filter { !it.isStill }
                            if (videoSlices.isEmpty()) return@withContext false
                            val clampedLocal = localOffsetInSeg.coerceIn(0L, singlePlan.filmMillis)
                            val targetSlice = videoSlices.firstOrNull {
                                clampedLocal >= it.atMillis && clampedLocal < it.atMillis + it.durationMillis
                            } ?: videoSlices.last()
                            val localMs = computeScrubLocalMillis(clampedLocal, targetSlice)
                            extractVideoFramePng(ffmpegBin, targetSlice.file, localMs, outFile)
                        }
                        if (ok) ClipSource.file("media/$extractedName") else null
                    }
                }
                if (stillSource == null) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Error, I18nCatalog.tr(latestLanguage, "未能抽取当前画面作为定格帧"))
                    return@launch
                }
                if (seg is ClipSegment.Video) mediaVersion++
                val latestProj = project ?: return@launch
                val latestIdx = latestProj.segments.indexOfFirst { it.id == targetSegId }
                val insertAtMs = if (latestIdx >= 0) {
                    val latestSeg = latestProj.segments[latestIdx]
                    (clipOffsetOf(latestProj.segments, latestIdx) + localOffsetInSeg.coerceIn(0L, latestSeg.durationMillis))
                        .coerceIn(0L, latestProj.durationMillis)
                } else {
                    playheadMsState.longValue.coerceIn(0L, latestProj.durationMillis)
                }
                val stillSeg = ClipSegment.Still(source = stillSource, durationMillis = 3_000L)
                var insertedIdx = -1
                mutate { proj ->
                    val res = insertAtTime(proj.segments, insertAtMs, stillSeg)
                    insertedIdx = res.insertedIndex
                    remapConnectedClipsForProject(proj, res.segments, MainEditKind.INSERT)
                }
                if (insertedIdx >= 0) {
                    val updated = project?.segments.orEmpty()
                    syncSingleSelection(insertedIdx, updated)
                    if (insertedIdx in updated.indices) {
                        seekTo(clipOffsetOf(updated, insertedIdx), syncSelection = false)
                    }
                }
                if (!textEditing) runCatching { editorFocus.requestFocus() }
                feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已在播放头插入 3 秒定格帧，按 Ctrl+Z 可撤销"))
            } finally {
                freezingFrame = false
            }
        }
    }

    fun deleteActiveSelection() {
        val curProj = project
        val selSubId = selectedSubtitleId
        val selAudioId = selectedAudioId?.takeIf { id -> curProj?.audioSegments?.any { it.id == id } == true }
        val selTextId = selectedTextOverlayId?.takeIf { id -> curProj?.textOverlays?.any { it.id == id } == true }
        val selPipId = selectedPipOverlayId?.takeIf { id -> curProj?.pipOverlays?.any { it.id == id } == true }
        val selSeamSegId = selectedTransitionFromSegId?.takeIf { id ->
            val segs = curProj?.segments.orEmpty()
            val idx = segs.indexOfFirst { it.id == id }
            idx in 0 until (segs.size - 1)
        }
        if (selectedAudioId != null && selAudioId == null) selectedAudioId = null
        if (selectedTextOverlayId != null && selTextId == null) selectedTextOverlayId = null
        if (selectedPipOverlayId != null && selPipId == null) selectedPipOverlayId = null
        if (selectedTransitionFromSegId != null && selSeamSegId == null) selectedTransitionFromSegId = null

        when {
            subtitleTrackSelected && selSubId != null -> deleteSubtitleById(selSubId)
            selTextId != null -> {
                mutateAudioOnly { it.copy(textOverlays = it.textOverlays.filterNot { t -> t.id == selTextId }) }
                selectedTextOverlayId = null
            }
            selPipId != null -> {
                mutateAudioOnly { it.copy(pipOverlays = it.pipOverlays.filterNot { p -> p.id == selPipId }) }
                selectedPipOverlayId = null
            }
            selSeamSegId != null -> {
                mutateAudioOnly { updateSegmentTransitionInProject(it, selSeamSegId, null) }
                selectedTransitionFromSegId = null
            }
            selAudioId != null -> deleteAudioById(selAudioId)
            mainTrackLocked -> feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再删除"))
            else -> deleteSelected()
        }
    }

    fun handleShortcut(shortcut: EditorShortcut) {
        if (shortcutHelpOpen) {
            if (shortcut == EditorShortcut.SHOW_HELP || shortcut == EditorShortcut.BACK) {
                shortcutHelpOpen = false
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已关闭快捷键速查"))
            }
            return
        }
        when (shortcut) {
            EditorShortcut.TOGGLE_PLAY -> if (isDemo) demoPlaying = !demoPlaying else previewPlayer?.togglePlay()
            EditorShortcut.SPLIT -> {
                val selSub = selectedSubtitleId?.let { id -> subtitleItems.firstOrNull { it.id == id } }
                if (subtitleTrackSelected && selSub != null && canSplitCueAt(selSub, playheadMsState.longValue)) {
                    splitSubtitleByIdAt(selSub.id, playheadMsState.longValue)
                } else if (mainTrackLocked) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再分割"))
                } else {
                    splitAtPlayhead()
                }
            }
            EditorShortcut.DELETE -> deleteActiveSelection()
            EditorShortcut.TOOL_SELECT -> {
                toolMode = EditorToolMode.SELECT
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已切回选择指针工具 (A)"))
            }
            EditorShortcut.TOOL_RAZOR -> {
                toolMode = if (toolMode == EditorToolMode.RAZOR) EditorToolMode.SELECT else EditorToolMode.RAZOR
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Info,
                    if (toolMode == EditorToolMode.RAZOR) {
                        I18nCatalog.tr(latestLanguage, "已切换到剃刀切割工具：单击片段或字幕直接切开 (B)")
                    } else {
                        I18nCatalog.tr(latestLanguage, "已切回选择指针工具 (A)")
                    },
                )
            }
            EditorShortcut.UNDO -> undoOnce()
            EditorShortcut.REDO -> redoOnce()
            EditorShortcut.NUDGE_LEFT -> {
                if (!isDemo && previewPlayer != null) {
                    previewPlayer.stepFrame(forward = false)
                } else {
                    seekTo(playheadMsState.longValue - FRAME_STEP_MILLIS)
                }
            }
            EditorShortcut.NUDGE_RIGHT -> {
                if (!isDemo && previewPlayer != null) {
                    previewPlayer.stepFrame(forward = true)
                } else {
                    seekTo(playheadMsState.longValue + FRAME_STEP_MILLIS)
                }
            }
            EditorShortcut.STEP_BACK_LARGE -> seekTo(playheadMsState.longValue - LARGE_STEP_MILLIS)
            EditorShortcut.STEP_FORWARD_LARGE -> seekTo(playheadMsState.longValue + LARGE_STEP_MILLIS)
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
            EditorShortcut.TRIM_LEFT_TO_PLAYHEAD -> if (mainTrackLocked) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再分割"))
            } else {
                trimToPlayhead(TrimEdge.LEFT)
            }
            EditorShortcut.TRIM_RIGHT_TO_PLAYHEAD -> if (mainTrackLocked) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再分割"))
            } else {
                trimToPlayhead(TrimEdge.RIGHT)
            }
            EditorShortcut.SHUTTLE_REVERSE -> {
                if (kKeyPressed) previewPlayer?.shuttleSlow(-1) else previewPlayer?.shuttleBackward()
            }
            EditorShortcut.SHUTTLE_PAUSE -> previewPlayer?.shuttlePause()
            EditorShortcut.SHUTTLE_FORWARD -> {
                if (kKeyPressed) previewPlayer?.shuttleSlow(+1) else previewPlayer?.shuttleForward()
            }
            EditorShortcut.COMPOUND_PACK -> stableInspectorHost.onPackCompoundClip()
            EditorShortcut.COMPOUND_UNPACK -> stableInspectorHost.onUnpackSelectedCompoundClip()
            EditorShortcut.DUPLICATE -> if (mainTrackLocked) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再编辑"))
            } else {
                duplicateSelected()
            }
            EditorShortcut.COPY -> {
                val chosen = segments.filter { it.id in effectiveSelectedIds }
                if (chosen.isNotEmpty()) {
                    clipboardSegments = cloneSegmentsWithFreshIds(chosen)
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.format(latestLanguage, "已复制 {0} 段片段到剪贴板 (Ctrl+V 粘贴)", chosen.size))
                }
            }
            EditorShortcut.PASTE -> {
                if (mainTrackLocked) {
                    feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再编辑"))
                } else if (clipboardSegments.isNotEmpty()) {
                    val toPaste = cloneSegmentsWithFreshIds(clipboardSegments)
                    val insertAtMs = playheadMsState.longValue.coerceIn(0L, project?.durationMillis ?: 0L)
                    mutate { proj ->
                        var list = proj.segments
                        var cursor = insertAtMs
                        for (seg in toPaste) {
                            val res = insertAtTime(list, cursor, seg)
                            list = res.segments
                            cursor = clipOffsetOf(list, res.insertedIndex) + seg.durationMillis
                        }
                        remapConnectedClipsForProject(proj, list, MainEditKind.INSERT)
                    }
                    feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已在播放头粘贴 {0} 段片段", toPaste.size))
                }
            }
            EditorShortcut.ADD_MARKER -> {
                val at = playheadMsState.longValue.coerceAtLeast(0L)
                val marker = sanitizeClipMarker(ClipMarker(atMillis = at, label = ""))
                mutateAudioOnly { proj ->
                    proj.copy(markers = (proj.markers + marker).sortedBy { it.atMillis })
                }
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已在播放头添加标记"))
            }
            EditorShortcut.TOGGLE_DISABLE -> if (mainTrackLocked) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再编辑"))
            } else {
                toggleDisableSelected()
            }
            EditorShortcut.TOGGLE_MUTE -> if (mainTrackLocked) {
                feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再编辑"))
            } else {
                toggleMuteSelected()
            }
            EditorShortcut.JUMP_START -> seekTo(0L)
            EditorShortcut.JUMP_END -> seekTo(project?.durationMillis ?: 0L)
            EditorShortcut.PREV_SEAM -> seekTo(adjacentSeamMillis(project?.segments.orEmpty(), playheadMsState.longValue, forward = false))
            EditorShortcut.NEXT_SEAM -> seekTo(adjacentSeamMillis(project?.segments.orEmpty(), playheadMsState.longValue, forward = true))
            EditorShortcut.MARK_IN -> markIn()
            EditorShortcut.MARK_OUT -> markOut()
            EditorShortcut.CLEAR_MARKS -> clearMarks()
            EditorShortcut.SELECT_ALL -> selectAllSegments()
            EditorShortcut.TOGGLE_MAGNET -> {
                magnetEnabled = !magnetEnabled
                feedback = FeedbackMessage(
                    DesktopFeedbackTone.Info,
                    if (magnetEnabled) {
                        I18nCatalog.tr(latestLanguage, "已开启时间线磁吸")
                    } else {
                        I18nCatalog.tr(latestLanguage, "已关闭时间线磁吸")
                    },
                )
            }
            EditorShortcut.SHOW_HELP -> shortcutHelpOpen = !shortcutHelpOpen
            EditorShortcut.EXIT_TEXT_EDIT -> {
                renamingTitle = false
                focusManager.clearFocus()
                activeTextEditors = emptySet()
                runCatching { editorFocus.requestFocus() }
            }
            EditorShortcut.BACK -> {
                when {
                    toolMode == EditorToolMode.RAZOR -> {
                        toolMode = EditorToolMode.SELECT
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已切回选择指针工具 (A)"))
                    }
                    shortcutHelpOpen -> {
                        shortcutHelpOpen = false
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已关闭快捷键速查"))
                    }
                    chatAdjusting -> {
                        finishChatAdjust(commit = true)
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已保存聊天流位置与大小"))
                    }
                    superChatAdjusting -> {
                        finishSuperChatAdjust(commit = true)
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已保存 SC 位置"))
                    }
                    danmakuPopoverOpen -> danmakuPopoverOpen = false
                    highlightSource != null -> highlightSource = null
                    dragGhost != null -> {
                        dragGhost = null
                        dragCancelSeq++
                    }
                    resolveBatchIds(project?.segments.orEmpty()).size > 1 -> {
                        clearMultiSelect()
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已取消多选，再按 Esc 可返回剪辑列表"))
                    }
                    markInMs != null || markOutMs != null -> {
                        clearMarks()
                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已清除入出点标记，再按 Esc 可返回剪辑列表"))
                    }
                    else -> {
                        flushLayoutPrefs()
                        flushIfDirty()
                        onBack()
                    }
                }
            }
        }
    }

    fun previewTrimEdgeFrame(seg: ClipSegment?, edge: TrimEdge) {
        val video = seg as? ClipSegment.Video ?: return
        val mat = resolvedMaterials[video.source] ?: return
        val targetMs = if (!video.reversed) {
            when (edge) {
                TrimEdge.LEFT -> video.inMillis
                TrimEdge.RIGHT -> (video.outMillis - 40L).coerceAtLeast(video.inMillis)
            }
        } else {
            when (edge) {
                TrimEdge.LEFT -> (video.outMillis - 40L).coerceAtLeast(video.inMillis)
                TrimEdge.RIGHT -> video.inMillis
            }
        }
        val part = mat.parts.firstOrNull { targetMs >= it.startMillis && targetMs < it.endMillis }
            ?: mat.parts.lastOrNull { it.endMillis > it.startMillis }
            ?: return
        val localMs = (targetMs - part.startMillis).coerceIn(0L, (part.endMillis - part.startMillis - 1L).coerceAtLeast(0L))
        previewPlayer?.previewSourceFrame(part.file, localMs)
    }

    val exportBlockingReason = clipExportBlockingReason(exportOptions, language)

    EditorTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EditorColors.Background)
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
                    if (event.key == Key.K) {
                        when (event.type) {
                            KeyEventType.KeyDown -> if (!textEditing) kKeyPressed = true
                            KeyEventType.KeyUp -> kKeyPressed = false
                            else -> Unit
                        }
                    }
                    false
                }
                .editorRootKeyShortcuts(
                    enabled = !suppressEditorKeys && !loading && project != null && (isDemo || (previewPlayer != null && resolver != null)),
                    textEditing = textEditing,
                    onShortcut = { handleShortcut(it) },
                )
                .focusRequester(editorFocus)
                .focusable()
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
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var pressConsumed = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    pressConsumed = event.changes.any { it.isConsumed }
                                }
                                PointerEventType.Release -> {
                                    if (!pressConsumed &&
                                        (textEditing || renamingTitle) &&
                                        event.changes.any { !it.isConsumed }
                                    ) {
                                        clearTextFocusIfEditing()
                                    }
                                    pressConsumed = false
                                }
                                PointerEventType.Exit -> {
                                    if (!event.changes.any { it.pressed }) {
                                        pressConsumed = false
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                .onGloballyPositioned {
                    editorRootOrigin = it.positionInRoot()
                },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ── 顶栏（46dp，扁平边到边 + 1dp Seam 底缝，带窗口拖拽区与窗控前分割线） ──
                ClipEditorTopBar(
                    title = current?.name ?: if (loading) tr("读取中…") else tr("草稿不可用"),
                    subtitle = when {
                        current != null -> tr("{0} 段 · {1}", current.segments.size, Format.formatDuration(current.durationMillis))
                        loading -> tr("读取中…")
                        else -> tr("草稿文件不存在或已损坏")
                    },
                    canRename = current != null,
                    renamingTitle = renamingTitle && current != null,
                    onBack = { finishChatAdjust(commit = true); finishSuperChatAdjust(commit = true); flushLayoutPrefs(); flushIfDirty(); onBack() },
                    onStartRename = { renamingTitle = true },
                    onCommitRename = { updated ->
                        renameProjectInline(updated)
                        renamingTitle = false
                        setTextEditing("title", false)
                        runCatching { editorFocus.requestFocus() }
                    },
                    onCancelRename = {
                        renamingTitle = false
                        setTextEditing("title", false)
                        runCatching { editorFocus.requestFocus() }
                    },
                    onTitleFocusChanged = { setTextEditing("title", it) },
                    hasVideoSegment = selectedSegment is ClipSegment.Video,
                    onAiHighlightsClick = {
                        val origin = selectedSegment as? ClipSegment.Video ?: return@ClipEditorTopBar
                        val activeResolver = resolver ?: return@ClipEditorTopBar
                        previewPlayer?.pause()
                        scope.launch {
                            val material = withContext(Dispatchers.IO) { activeResolver.resolve(origin.source) }
                            if (material == null) {
                                feedback = FeedbackMessage(DesktopFeedbackTone.Warning, I18nCatalog.tr(latestLanguage, "素材不可用"))
                                return@launch
                            }
                            highlightFiles = material.parts.map { it.file }
                            highlightDir = if (origin.source.kind == ClipSourceKind.SESSION) highlightFiles.firstOrNull()?.parentFile else null
                            highlightSource = origin
                        }
                    },
                    showGiftHighlights = showGiftHighlights,
                    giftHighlightCount = giftMarkers.size,
                    onToggleGiftHighlights = {
                        giftHighlightsUserToggled = true
                        showGiftHighlights = !showGiftHighlights
                    },
                    showDanmaku = showDanmaku,
                    danmakuCount = previewDanmakuItems.size,
                    danmakuPopoverOpen = danmakuPopoverOpen,
                    onToggleDanmaku = {
                        val nextShow = !showDanmaku
                        if (!nextShow) {
                            finishChatAdjust(commit = true)
                            finishSuperChatAdjust(commit = true)
                        }
                        showDanmaku = nextShow
                    },
                    onToggleDanmakuPopover = { danmakuPopoverOpen = !danmakuPopoverOpen },
                    danmakuPopover = {
                        EditorDanmakuPopover(
                            expanded = danmakuPopoverOpen,
                            onDismissRequest = { danmakuPopoverOpen = false },
                            style = activeDanmakuStyle,
                            filter = effectiveDanmakuFilter,
                            burnDanmaku = exportOptions.burnDanmaku,
                            onStyleChange = { nextStyle ->
                                val clean = nextStyle.sanitized()
                                if (chatAdjusting && clean.displayMode != DanmakuDisplayMode.CHAT_STREAM) {
                                    finishChatAdjust(commit = false)
                                } else if (superChatAdjusting && !clean.showSuperChat) {
                                    finishSuperChatAdjust(commit = false)
                                } else if (chatAdjusting || superChatAdjusting) {
                                    draftDanmakuStyle = clean
                                }
                                updateEditorDanmakuStyle(clean)
                            },
                            onFilterChange = { nextFilter ->
                                updateEditorDanmakuFilter(nextFilter)
                            },
                            onTextEditingChange = { setTextEditing("danmaku-filter", it) },
                            onStartChatAdjust = { startChatAdjust() },
                            onStartSuperChatAdjust = { startSuperChatAdjust() },
                            onGoToExportSettings = {
                                danmakuPopoverOpen = false
                                activeInspectorTab = InspectorTab.EXPORT
                            },
                        )
                    },
                    showSubtitles = showSubtitles,
                    subtitleCount = activeSubtitles.size,
                    onToggleSubtitles = { showSubtitles = !showSubtitles },
                    canExport = current != null && segments.isNotEmpty() && !planningExport && !exportRunning && exportBlockingReason == null,
                    exportRunning = exportRunning,
                    planningExport = planningExport,
                    onExportClick = { exportNow() },
                    dirty = dirty,
                    saveFailed = saveFailed,
                    onSaveStatusClick = { saveNow(showToast = true) },
                    shortcutHelpOpen = shortcutHelpOpen,
                    onToggleShortcutHelp = { shortcutHelpOpen = !shortcutHelpOpen },
                    exportBlockedReason = exportBlockingReason,
                )

                // ── 工作区主体容器（所有侧边浮层与 Toast 均在此容器内，绝不遮盖顶栏与窗控按钮） ──
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(EditorColors.Seam),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (saveFailed) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .clip(EditorDimens.RadiusControl)
                                    .background(EditorColors.Danger.copy(alpha = if (EditorColors.isDark) 0.14f else 0.10f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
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
                                    text = tr("草稿保存失败，请检查磁盘空间或文件权限"),
                                    fontSize = 12.sp,
                                    color = EditorColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                EditorFlatButton(
                                    onClick = { saveNow(showToast = true) },
                                    background = EditorColors.Raised,
                                    hoverBackground = EditorColors.Hover,
                                    contentColor = EditorColors.TextPrimary,
                                    height = 24.dp,
                                    horizontalPadding = 10.dp,
                                ) {
                                    Text(tr("重试保存"), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        ProjectExportBannerHost(
                            projectId = projectId,
                            onOpenFolder = { file ->
                                val dir = file.parentFile ?: activeHost.filmsRoot()
                                scope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(dir) }
                            },
                            onGoToExports = {
                                flushIfDirty()
                                onNavigateToExports()
                            },
                        )

                        if (subtitleProgress != null && leftPanelMode != EditorLeftPanelMode.SPEECH_CUT) {
                            SubtitleProgressBanner(
                                progress = subtitleProgress!!,
                                onOpenSpeechCut = { leftPanelMode = EditorLeftPanelMode.SPEECH_CUT },
                                onCancel = { activeSubtitleJob?.cancel() },
                            )
                        }

                        when {
                            loading || (!isDemo && (previewPlayer == null || resolver == null)) -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                                        text = tr("无法打开该剪辑草稿"),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = EditorColors.TextPrimary,
                                    )
                                    Text(
                                        text = tr("草稿文件可能已被删除、移动或损坏，请返回列表重新选择。"),
                                        fontSize = 12.sp,
                                        color = EditorColors.TextSecondary,
                                    )
                                    EditorFlatButton(
                                        onClick = onBack,
                                        background = EditorColors.Accent,
                                        hoverBackground = androidx.compose.ui.graphics.lerp(EditorColors.Accent, Color.Black, if (EditorColors.isDark) 0.08f else 0.14f),
                                        contentColor = EditorColors.OnAccent,
                                        height = 30.dp,
                                        horizontalPadding = 16.dp,
                                    ) {
                                        Text(tr("返回剪辑列表"), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                            else -> {
                                val showDensityStripInTimeline = showDanmaku && (
                                    rawDanmakuTimestamps.isNotEmpty() || (showGiftHighlights && rawGiftMarkers.isNotEmpty())
                                )
                                val showGiftStripInTimeline = showGiftHighlights && rawGiftMarkers.isNotEmpty()
                                val inspectorHostImpl = object : ClipEditorInspectorHost {
                                    override fun onJumpTo() {
                                        val currentSegments = project?.segments.orEmpty()
                                        val idx = selectedIndex
                                        if (idx in currentSegments.indices) seekTo(clipOffsetOf(currentSegments, idx))
                                    }
                                    override fun onDelete() = deleteActiveSelection()
                                    override fun onTextEditingChange(editing: Boolean) = setTextEditing("still", editing)
                                    override fun onStillDurationChangeById(segId: String, millis: Long) =
                                        mutate { updateStillDurationInProject(it, segId, millis) }
                                    override fun onVideoTrimById(segId: String, edge: TrimEdge, sourceDeltaMs: Long) =
                                        mutate { trimVideoInProject(it, segId, edge, sourceDeltaMs, sourceMaxDurations) }
                                    override fun onVideoResetTrimById(segId: String) =
                                        mutate { resetVideoTrimInProject(it, segId, sourceMaxDurations) }
                                    override fun onVideoAudioPreviewById(segId: String, volume: Float, muted: Boolean) =
                                        previewAudioOnly(segId, volume, muted)
                                    override fun onVideoAudioSpeedChangeById(segId: String, volume: Float, muted: Boolean, speed: Float) {
                                        val cleanVol = sanitizeVolume(volume)
                                        val cleanSpeed = sanitizeSpeed(speed)
                                        val existing = project?.segments?.firstOrNull { it.id == segId } as? ClipSegment.Video
                                        if (existing != null && existing.speed == cleanSpeed) {
                                            if (existing.volume == cleanVol && existing.muted == muted) {
                                                previewAudioOnly(segId, cleanVol, muted)
                                            } else {
                                                mutateAudioOnly { updateVideoAudioInProject(it, segId, cleanVol, muted) }
                                            }
                                        } else {
                                            mutate { updateVideoAudioSpeedInProject(it, segId, cleanVol, muted, cleanSpeed) }
                                        }
                                    }
                                    override fun onSplit() = splitAtPlayhead()
                                    override fun onMoveLeft() { if (selectedIndex > 0) moveSegment(selectedIndex, selectedIndex - 1) }
                                    override fun onMoveRight() { if (selectedIndex < segments.lastIndex) moveSegment(selectedIndex, selectedIndex + 1) }
                                    override fun onTrimLeftToPlayhead() = trimToPlayhead(TrimEdge.LEFT)
                                    override fun onTrimRightToPlayhead() = trimToPlayhead(TrimEdge.RIGHT)
                                    override fun onFreezeFrame() = freezeFrameAtPlayhead()
                                    override fun onToggleReverseById(segId: String) {
                                        val idx = project?.segments?.indexOfFirst { it.id == segId } ?: -1
                                        if (idx >= 0) toggleReverseAt(idx)
                                    }
                                    override fun onToggleDisabledById(segId: String) {
                                        val idx = project?.segments?.indexOfFirst { it.id == segId } ?: -1
                                        if (idx >= 0) toggleDisableAt(idx)
                                    }
                                    override fun onRecognizeSegmentSubtitles(segId: String, force: Boolean) =
                                        recognizeSubtitles(EditorSubtitleScope.Segment(segId), force)
                                    override fun onSelectTab(tab: InspectorTab) {
                                        if (tab == InspectorTab.OVERLAY && draftSubtitleStyle == null) {
                                            draftSubtitleStyle = effectiveSubtitleStyle
                                        }
                                        activeInspectorTab = tab
                                    }
                                    override fun onSubtitleStyleChange(style: SubtitleStyleConfig) {
                                        draftSubtitleStyle = style.sanitized()
                                    }
                                    override fun onSaveSubtitleStyle() {
                                        val savedStyle = activeSubtitleStyle.sanitized()
                                        updateEditorSubtitleStyle(savedStyle)
                                        draftSubtitleStyle = null
                                        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, if (isDemo) "示例模式：已应用临时字幕样式" else "字幕样式已保存到全局配置"))
                                    }
                                    override fun onResetSubtitleStyle() {
                                        val defaultStyle = SubtitleStyleConfig()
                                        draftSubtitleStyle = if (defaultStyle == effectiveSubtitleStyle.sanitized()) null else defaultStyle
                                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已恢复默认字幕样式"))
                                    }
                                    override fun onExportOptionsChange(options: ClipExportOptions) { exportOptions = options }
                                    override fun onExportClick() = exportNow()
                                    override fun onClearExportRange() = clearExportMarkedRange()
                                    override fun onOpenDanmakuSettings() { danmakuPopoverOpen = true }
                                    override fun onStartChatAdjust() {
                                        if (chatAdjusting) finishChatAdjust(commit = true) else startChatAdjust()
                                    }
                                    override fun onStartSuperChatAdjust() {
                                        if (superChatAdjusting) finishSuperChatAdjust(commit = true) else startSuperChatAdjust()
                                    }
                                    override fun onBatchMute() = toggleMuteSelected()
                                    override fun onBatchDisable() = toggleDisableSelected()
                                    override fun onBatchDuplicate() = duplicateSelected()
                                    override fun onBatchDelete() = deleteSelected()
                                    override fun onClearMultiSelect() = clearMultiSelect()
                                    override fun onCollapse() {
                                        clearTextFocusIfEditing()
                                        inspectorCollapsed = true
                                    }
                                    override fun onSubtitleFieldTextEditingChange(key: String, focused: Boolean) {
                                        setTextEditing(key, focused)
                                        if (!focused && (key == "subtitle-source" || key == "subtitle-tr")) {
                                            subtitleTextSessionPushedId = null
                                            subtitlePersistDebounceJob?.cancel()
                                            persistProjectSubtitlesAsync(unwrapSubtitleCues(subtitleItems))
                                        }
                                    }
                                    override fun onSubtitleTextEditSessionStart(id: String) { subtitleTextSessionPushedId = null }
                                    override fun onRealignSubtitles() = realignSubtitlesToTimeline()
                                    override fun onSelectSubtitle(id: String) {
                                        selectedSubtitleId = id
                                        selectedAudioId = null
                                        selectedTextOverlayId = null
                                        selectedPipOverlayId = null
                                        selectedTransitionFromSegId = null
                                        subtitleTrackSelected = true
                                    }
                                    override fun onSeekToMillis(ms: Long) = seekTo(ms)
                                    override fun onAddSubtitleAtPlayhead() = addSubtitleAt(playheadMsState.longValue)
                                    override fun onUpdateSubtitleText(id: String, src: String, trText: String) = updateSubtitleTextById(id, src, trText)
                                    override fun onUpdateSubtitleTiming(id: String, s: Long, e: Long) = updateSubtitleTimingById(id, s, e)
                                    override fun onSplitSubtitleAtPlayhead(id: String) = splitSubtitleByIdAt(id, playheadMsState.longValue)
                                    override fun onMergeNextSubtitle(id: String) = mergeSubtitleWithNextById(id)
                                    override fun onDeleteSubtitle(id: String) = deleteSubtitleById(id)
                                    override fun onShiftAllSubtitles(delta: Long) = shiftAllSubtitlesBy(delta)
                                    override fun onImportSrt() = importSubtitlesFromSrt()
                                    override fun onExportSrt() = exportSubtitlesToSrt()
                                    override fun onVideoFadesChangeById(segId: String, vIn: Long, vOut: Long, aIn: Long, aOut: Long) =
                                        mutateAudioOnly { updateVideoFadesInProject(it, segId, vIn, vOut, aIn, aOut) }
                                    override fun onAudioVolumeMuteChange(audioId: String, vol: Float, muted: Boolean) =
                                        mutateAudioOnly { updateAudioVolumeMuteInProject(it, audioId, vol, muted) }
                                    override fun onAudioFadesChange(audioId: String, fIn: Long, fOut: Long) =
                                        mutateAudioOnly { updateAudioFadesInProject(it, audioId, fIn, fOut) }
                                    override fun onAudioStartChange(audioId: String, startMs: Long) =
                                        mutateAudioOnly { updateAudioStartInProject(it, audioId, startMs) }
                                    override fun onAudioDisabledChange(audioId: String, disabled: Boolean) =
                                        mutateAudioOnly { updateAudioDisabledInProject(it, audioId, disabled) }
                                    override fun onJumpToAudio(audioId: String) {
                                        audioSegments.firstOrNull { it.id == audioId }?.let {
                                            seekTo(it.startAtMillis.coerceIn(0L, current.durationMillis), syncSelection = false)
                                        }
                                    }
                                    override fun onDeleteAudio(audioId: String) = deleteAudioById(audioId)
                                    override fun onCanvasSettingsChange(nextSettings: ClipCanvasSettings) {
                                        mutateAudioOnly { it.copy(canvasSettings = nextSettings) }
                                        exportOptions = exportOptions.copy(canvasSettings = nextSettings)
                                    }
                                    override fun onSegmentTransformPreview(segId: String, t: ClipTransformSettings) {
                                        draftTransformOverride = segId to sanitizeClipTransform(t)
                                    }
                                    override fun onSegmentTransformCommit(segId: String, t: ClipTransformSettings) {
                                        if (draftTransformOverride?.first == segId) draftTransformOverride = null
                                        mutateAudioOnly { updateSegmentTransformInProject(it, segId, t) }
                                    }
                                    override fun onSegmentTransformPreviewCancel(segId: String) {
                                        if (draftTransformOverride?.first == segId) draftTransformOverride = null
                                    }
                                    override fun onSegmentColorAdjustPreview(segId: String, c: ClipColorAdjust) {
                                        draftColorAdjustOverride = segId to sanitizeClipColorAdjust(c)
                                    }
                                    override fun onSegmentColorAdjustCommit(segId: String, c: ClipColorAdjust) {
                                        if (draftColorAdjustOverride?.first == segId) draftColorAdjustOverride = null
                                        mutateAudioOnly { updateSegmentColorAdjustInProject(it, segId, c) }
                                    }
                                    override fun onSegmentColorAdjustPreviewCancel(segId: String) {
                                        if (draftColorAdjustOverride?.first == segId) draftColorAdjustOverride = null
                                    }
                                    override fun onSelectTransition(seamIdx: Int) {
                                        selectedAudioId = null
                                        selectedSubtitleId = null
                                        subtitleTrackSelected = false
                                        selectedTransitionFromSegId = segments.getOrNull(seamIdx)?.id
                                        activeInspectorTab = InspectorTab.CLIP
                                    }
                                    override fun onClearSelectedTransition() { selectedTransitionFromSegId = null }
                                    override fun onTransitionChange(segId: String, tr: ClipTransition?) =
                                        mutateAudioOnly { updateSegmentTransitionInProject(it, segId, tr) }
                                    override fun onUpdateTextOverlay(overlay: ClipTextOverlay) {
                                        val clean = sanitizeClipTextOverlay(overlay) ?: return
                                        mutateAudioOnly { proj ->
                                            proj.copy(textOverlays = proj.textOverlays.map { if (it.id == clean.id) clean else it })
                                        }
                                    }
                                    override fun onDeleteTextOverlay(id: String) {
                                        mutateAudioOnly { proj -> proj.copy(textOverlays = proj.textOverlays.filterNot { it.id == id }) }
                                        if (selectedTextOverlayId == id) selectedTextOverlayId = null
                                    }
                                    override fun onUpdatePipOverlay(overlay: ClipPipOverlay) {
                                        val clean = sanitizeClipPipOverlay(overlay) ?: return
                                        mutateAudioOnly { proj ->
                                            proj.copy(pipOverlays = proj.pipOverlays.map { if (it.id == clean.id) clean else it })
                                        }
                                    }
                                    override fun onDeletePipOverlay(id: String) {
                                        mutateAudioOnly { proj -> proj.copy(pipOverlays = proj.pipOverlays.filterNot { it.id == id }) }
                                        if (selectedPipOverlayId == id) selectedPipOverlayId = null
                                    }
                                    override fun onAddTextOverlay() {
                                        val txt = ClipTextOverlay(
                                            text = I18nCatalog.tr(latestLanguage, "输入文字"),
                                            startAtMillis = playheadMsState.longValue.coerceAtLeast(0L),
                                            durationMillis = DEFAULT_TEXT_OVERLAY_MILLIS,
                                        )
                                        mutateAudioOnly { it.copy(textOverlays = it.textOverlays + txt) }
                                        subtitleTrackSelected = false
                                        selectedAudioId = null
                                        selectedPipOverlayId = null
                                        selectedTransitionFromSegId = null
                                        selectedTextOverlayId = txt.id
                                        activeInspectorTab = InspectorTab.CLIP
                                    }
                                    override fun onAddMarker() {
                                        val marker = sanitizeClipMarker(ClipMarker(atMillis = playheadMsState.longValue.coerceAtLeast(0L)))
                                        mutateAudioOnly { it.copy(markers = (it.markers + marker).sortedBy { m -> m.atMillis }) }
                                    }
                                    override fun onJumpToMarker(atMillis: Long) = seekTo(atMillis, syncSelection = false)
                                    override fun onDeleteMarker(id: String) {
                                        mutateAudioOnly { it.copy(markers = it.markers.filterNot { m -> m.id == id }) }
                                    }
                                    override fun onDetachAudioById(segId: String) {
                                        val seg = project?.segments?.firstOrNull { it.id == segId } as? ClipSegment.Video ?: return
                                        if (kotlin.math.abs(seg.speed - 1f) > 0.001f || seg.reversed) {
                                            feedback = FeedbackMessage(
                                                DesktopFeedbackTone.Warning,
                                                I18nCatalog.tr(latestLanguage, "变速或倒放片段暂不支持分离音频，请先恢复 1x 正放"),
                                            )
                                            return
                                        }
                                        var createdAudioId: String? = null
                                        mutateAudioOnly { proj ->
                                            val res = detachVideoAudioInProject(proj, segId)
                                            createdAudioId = res.second
                                            res.first
                                        }
                                        if (createdAudioId != null) {
                                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已分离音轨到独立音频轨，原视频已静音"))
                                        }
                                    }
                                    override fun onPackCompoundClip() {
                                        if (mainTrackLocked) {
                                            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "主轨已锁定，请先解锁后再编辑"))
                                            return
                                        }
                                        val chosenIds = effectiveSelectedIds
                                        if (chosenIds.isEmpty()) return
                                        var createdName: String? = null
                                        mutate { proj ->
                                            val res = CompoundClipsLogic.pack(proj, proj.compoundClips, chosenIds)
                                            createdName = res.created?.name
                                            res.project.copy(segments = res.segments, compoundClips = res.compounds)
                                        }
                                        createdName?.let { name ->
                                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已打包为复合片段「{0}」", name))
                                        }
                                    }
                                    override fun onToggleCompoundCollapsed(compoundId: String) {
                                        mutateAudioOnly { proj ->
                                            val cur = proj.compoundClips.firstOrNull { it.id == compoundId } ?: return@mutateAudioOnly proj
                                            proj.copy(compoundClips = CompoundClipsLogic.setCollapsed(proj.compoundClips, compoundId, !cur.collapsed))
                                        }
                                    }
                                    override fun onUnpackCompoundClip(compoundId: String) {
                                        mutateAudioOnly { proj ->
                                            proj.copy(compoundClips = CompoundClipsLogic.unpack(proj.compoundClips, compoundId))
                                        }
                                        feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已解包复合片段"))
                                    }
                                    override fun onUnpackSelectedCompoundClip() {
                                        val proj = project ?: return
                                        val segId = selectedSegment?.id ?: effectiveSelectedIds.firstOrNull() ?: return
                                        val comp = CompoundClipsLogic.findBySegmentId(proj.compoundClips, segId) ?: return
                                        onUnpackCompoundClip(comp.id)
                                    }
                                    override fun onSegmentKeyframesChangeById(segId: String, keyframes: ClipKeyframes) {
                                        mutateAudioOnly { updateSegmentKeyframesInProject(it, segId, keyframes) }
                                    }
                                    override fun onVideoSpeedCurveChangeById(segId: String, speedCurve: ClipSpeedCurve?) {
                                        mutate { updateVideoSpeedCurveInProject(it, segId, speedCurve) }
                                    }
                                    override fun onVideoAudioEnhanceChangeById(segId: String, enhance: ClipAudioEnhance) {
                                        mutateAudioOnly { updateVideoAudioEnhanceInProject(it, segId, enhance) }
                                    }
                                    override fun onAudioEnhanceChange(audioId: String, enhance: ClipAudioEnhance) {
                                        mutateAudioOnly { updateAudioEnhanceInProject(it, audioId, enhance) }
                                    }
                                    override fun onAudioDuckingChange(audioId: String, ducking: ClipAudioDucking) {
                                        mutateAudioOnly { updateAudioDuckingInProject(it, audioId, ducking) }
                                    }
                                    override fun onAudioKeyframesChange(audioId: String, keyframes: ClipKeyframes) {
                                        mutateAudioOnly { updateAudioKeyframesInProject(it, audioId, keyframes) }
                                    }
                                    override fun onImportCubeLutById(segId: String) {
                                        if (isDemo) return
                                        val picked = DesktopNativeFileDialog.pickOpenFile(
                                            title = I18nCatalog.tr(latestLanguage, "导入 3D LUT (.cube)"),
                                            extensions = listOf("cube"),
                                            filterDescription = "3D LUT (*.cube)",
                                        ) ?: return
                                        scope.launch {
                                            val relRef = withContext(Dispatchers.IO) {
                                                importCubeLutToProjectDir(projectDir, picked)
                                            }
                                            if (relRef == null) {
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Error, I18nCatalog.tr(latestLanguage, "无效的 .cube LUT 文件"))
                                                return@launch
                                            }
                                            mutateAudioOnly { proj ->
                                                val seg = proj.segments.firstOrNull { it.id == segId } ?: return@mutateAudioOnly proj
                                                val baseColor = when (seg) {
                                                    is ClipSegment.Video -> seg.colorAdjust
                                                    is ClipSegment.Still -> seg.colorAdjust
                                                }
                                                updateSegmentColorAdjustInProject(proj, segId, baseColor.copy(lutRef = relRef, filterPresetId = null))
                                            }
                                            feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.format(latestLanguage, "已应用 3D LUT「{0}」", picked.name))
                                        }
                                    }
                                    override fun onMarqueeSelect(ids: Set<String>, additive: Boolean) {
                                        val currentSegs = project?.segments.orEmpty()
                                        if (currentSegs.isEmpty()) return
                                        subtitleTrackSelected = false
                                        selectedAudioId = null
                                        selectedTextOverlayId = null
                                        selectedPipOverlayId = null
                                        selectedTransitionFromSegId = null
                                        val nextIds = if (additive) (selectedIds + ids) else ids
                                        val valid = nextIds.filterTo(LinkedHashSet()) { id -> currentSegs.any { it.id == id } }
                                        selectedIds = valid
                                        val firstIdx = currentSegs.indexOfFirst { it.id in valid }
                                        if (firstIdx >= 0) selectedIndex = firstIdx
                                    }
                                    override fun onMoveSegmentGroup(ids: Set<String>, targetIndex: Int) {
                                        if (mainTrackLocked || ids.isEmpty()) return
                                        mutate { proj ->
                                            val nextSegs = reorderSegmentsGroup(proj.segments, ids, targetIndex)
                                            remapConnectedClipsForProject(proj, nextSegs, MainEditKind.MOVE)
                                        }
                                    }
                                    override fun onSplitAudioAtMillis(audioId: String, timelineMs: Long) {
                                        var didSplit = false
                                        mutateAudioOnly { proj ->
                                            val next = splitAudioSegmentAtTimelineMillis(proj, audioId, timelineMs)
                                            if (next != null) {
                                                didSplit = true
                                                next
                                            } else proj
                                        }
                                        if (didSplit) {
                                            feedback = FeedbackMessage(DesktopFeedbackTone.Info, I18nCatalog.tr(latestLanguage, "已切分音频片段"))
                                        }
                                    }
                                    override fun onAddBuiltInSfx(item: BuiltInSfxItem) {
                                        if (isDemo) return
                                        val insertAtMs = playheadMsState.longValue.coerceAtLeast(0L)
                                        scope.launch {
                                            val materialized = withContext(Dispatchers.IO) {
                                                runCatching { SfxSynthesizer.ensureMaterializedInProject(projectDir, item.id) }.getOrNull()
                                            } ?: return@launch
                                            val (_, relRef) = materialized
                                            val audioSeg = sanitizeClipAudioSegment(
                                                ClipAudioSegment(
                                                    source = ClipSource(ClipSourceKind.FILE, relRef),
                                                    range = ClipRange(0L, item.durationMillis),
                                                    startAtMillis = insertAtMs,
                                                    volume = 1f,
                                                ),
                                            ) ?: return@launch
                                            mutateAudioOnly { proj ->
                                                proj.copy(audioSegments = proj.audioSegments + audioSeg)
                                            }
                                            selectedAudioId = audioSeg.id
                                            subtitleTrackSelected = false
                                            selectedTextOverlayId = null
                                            selectedPipOverlayId = null
                                            selectedTransitionFromSegId = null
                                            activeInspectorTab = InspectorTab.CLIP
                                            mediaVersion++
                                            feedback = FeedbackMessage(
                                                DesktopFeedbackTone.Success,
                                                I18nCatalog.format(latestLanguage, "已插入音效「{0}」", I18nCatalog.tr(latestLanguage, item.nameZh)),
                                            )
                                        }
                                    }
                                }
                                stableInspectorHost.current = inspectorHostImpl
                                ClipEditorSplitLayout(
                                    hasDanmaku = showDensityStripInTimeline,
                                    modifier = Modifier.weight(1f),
                                    hasGiftMarkers = showGiftStripInTimeline,
                                    showSubtitleTrack = true,
                                    preferredFraction = preferredStageFraction,
                                    onPreferredFractionChange = { preferredStageFraction = it },
                                    stage = { stageSize ->
                                    // ── 工作区：左栏（可折叠）/ 预览 / 右栏（可折叠） ──
                                    val (visibleMaterialW, visiblePreviewW, visibleInspectorW) = resolveVisibleThreeColumnWeights(
                                        material = materialWeight,
                                        preview = previewWeight,
                                        inspector = inspectorWeight,
                                        leftCollapsed = leftCollapsed,
                                        inspectorCollapsed = inspectorCollapsed,
                                    )
                                    Row(
                                        modifier = stageSize
                                            .fillMaxWidth()
                                            .onGloballyPositioned {
                                                upperRowWidthPx = it.size.width.toFloat().coerceAtLeast(100f)
                                            }
                                            .guideAnchor(GuideAnchorId.EDITOR_THREE_COL_STAGE),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (leftCollapsed) {
                                            CollapsedPanelRail(
                                                label = if (leftPanelMode == EditorLeftPanelMode.SPEECH_CUT) tr("口播") else tr("素材"),
                                                expandIcon = Icons.AutoMirrored.Filled.LastPage,
                                                tooltip = tr("展开左侧素材与剪口播面板"),
                                                onExpand = { leftCollapsed = false },
                                            )
                                            Spacer(modifier = Modifier.width(EditorDimens.Seam))
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .weight(visibleMaterialW)
                                                    .fillMaxSize()
                                                    .background(EditorColors.Panel)
                                                    .guideAnchor(GuideAnchorId.EDITOR_LEFT_PANEL),
                                            ) {
                                                Column(modifier = Modifier.fillMaxSize()) {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(start = 6.dp, end = 6.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                        ) {
                                                            EditorLeftPanelModeSwitch(
                                                                mode = leftPanelMode,
                                                                onModeChange = { leftPanelMode = it },
                                                                subtitleCount = activeSubtitles.size,
                                                                recognizing = subtitleProgress != null,
                                                                modifier = Modifier.weight(1f),
                                                            )
                                                            PanelCollapseIconButton(
                                                                icon = Icons.Default.FirstPage,
                                                                tooltip = tr("折叠左侧素材/口播栏（扩大预览与时间线空间）"),
                                                                contentDescription = tr("折叠左侧栏"),
                                                                onClick = {
                                                                    clearTextFocusIfEditing()
                                                                    leftCollapsed = true
                                                                },
                                                            )
                                                        }
                                                        HorizontalDivider(
                                                            color = EditorColors.Divider,
                                                            thickness = 1.dp,
                                                        )
                                                    }
                                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                                        AnimatedContent(
                                                            targetState = leftPanelMode,
                                                            transitionSpec = {
                                                                AppMotion.tabFadeSpec(
                                                                    direction = targetState.ordinal.compareTo(initialState.ordinal),
                                                                )
                                                            },
                                                            label = "editor_left_panel_mode",
                                                        ) { activeLeftMode ->
                                                        when (activeLeftMode) {
                                                            EditorLeftPanelMode.MATERIALS -> MaterialLibraryPanel(
                                                                items = materials,
                                                                loading = materialsLoading,
                                                                addedIds = addedIds,
                                                                coverCache = coverCache,
                                                                onAdd = { addToEnd(it) },
                                                                onImport = { importFile(it) },
                                                                onRefresh = { mediaVersion++ },
                                                                onDrag = { item, position -> dragGhost = item to position },
                                                                onDragEnd = { item, position ->
                                                                    dragGhost = null
                                                                    dropAt(item, position)
                                                                },
                                                                onDragCancel = { dragGhost = null },
                                                                busyItemIds = busyMaterialIds,
                                                                importProgress = importProgress,
                                                                onCancelImport = { activeImportJob?.cancel() },
                                                                onInsertAtPlayhead = { insertAt(it, playheadMsState.longValue) },
                                                                onOpenSourceRange = { sourceRangeItem = it },
                                                                onAddAsPip = { item ->
                                                                    val pip = sanitizeClipPipOverlay(
                                                                        ClipPipOverlay(
                                                                            source = item.source,
                                                                            startAtMillis = playheadMsState.longValue.coerceAtLeast(0L),
                                                                            durationMillis = DEFAULT_PIP_OVERLAY_MILLIS,
                                                                        ),
                                                                    )
                                                                    if (pip != null) {
                                                                        mutateAudioOnly { it.copy(pipOverlays = it.pipOverlays + pip) }
                                                                        subtitleTrackSelected = false
                                                                        selectedAudioId = null
                                                                        selectedTextOverlayId = null
                                                                        selectedTransitionFromSegId = null
                                                                        selectedPipOverlayId = pip.id
                                                                        activeInspectorTab = InspectorTab.CLIP
                                                                        feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已添加为画中画 / 贴纸"))
                                                                    }
                                                                },
                                                                onOpenFolder = if (isDemo) null else { item ->
                                                                    val targetDir = item.file.parentFile ?: projectDir
                                                                    scope.launch(Dispatchers.IO) { DesktopUtils.openDirectory(targetDir) }
                                                                },
                                                                onDeleteExternal = if (isDemo) null else { item ->
                                                                    scope.launch {
                                                                        val usedIds = addedMaterialIds(
                                                                            project?.segments.orEmpty(),
                                                                            project?.audioSegments.orEmpty(),
                                                                            project?.pipOverlays.orEmpty(),
                                                                        )
                                                                        val ok = withContext(Dispatchers.IO) {
                                                                            deleteUnusedProjectMedia(projectDir, item, usedIds)
                                                                        }
                                                                        if (ok) {
                                                                            mediaVersion++
                                                                            feedback = FeedbackMessage(
                                                                                DesktopFeedbackTone.Success,
                                                                                I18nCatalog.format(latestLanguage, "已删除素材副本「{0}」", item.title),
                                                                            )
                                                                        } else {
                                                                            feedback = FeedbackMessage(
                                                                                DesktopFeedbackTone.Warning,
                                                                                I18nCatalog.tr(latestLanguage, "无法删除：素材正在轨道中使用或被占用"),
                                                                            )
                                                                        }
                                                                    }
                                                                },
                                                                onTextEditingChange = { setTextEditing("search", it) },
                                                                selectedTab = materialTab,
                                                                onTabChange = { materialTab = it },
                                                                embedded = true,
                                                                onCardHighlight = { clearTextFocusIfEditing() },
                                                                dragCancelToken = dragCancelSeq,
                                                                sessionState = materialSessionState,
                                                                allowCoverExtraction = !isDemo,
                                                                onAddBuiltInSfx = if (isDemo) null else stableInspectorHost::onAddBuiltInSfx,
                                                            )
                                                            EditorLeftPanelMode.SPEECH_CUT -> SpeechCutPanel(
                                                                document = effectiveSpeechCutDoc,
                                                                options = speechCutOptions,
                                                                onOptionsChange = { nextOpts ->
                                                                    val sanitized = nextOpts.sanitized()
                                                                    speechCutOptions = sanitized
                                                                    val baseDeleted = effectiveSpeechCutDoc.deletedEntries
                                                                    val cuesSnapshot = activeSubtitles
                                                                    val durationSnapshot = totalTrackDurationMs
                                                                    val capturedRevision = timelineRevision
                                                                    speechCutRebuildJob?.cancel()
                                                                    speechCutRebuildJob = scope.launch {
                                                                        val rebuilt = withContext(Dispatchers.Default) {
                                                                            preserveDeletedSpeechCutEntries(
                                                                                rebuilt = buildSpeechCutDocument(
                                                                                    cues = cuesSnapshot,
                                                                                    totalDurationMillis = durationSnapshot,
                                                                                    options = sanitized,
                                                                                ),
                                                                                deletedEntries = baseDeleted,
                                                                            )
                                                                        }
                                                                        if (timelineRevision == capturedRevision && speechCutOptions == sanitized) {
                                                                            speechCutDoc = rebuilt
                                                                        }
                                                                    }
                                                                },
                                                                playheadMsProvider = readPlayheadMs,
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
                                                                    applySpeechCutMutation(ranges, I18nCatalog.tr(latestLanguage, "一键去气口"))
                                                                },
                                                                onCutFillers = {
                                                                    val ranges = collectFillerCutRanges(effectiveSpeechCutDoc)
                                                                    applySpeechCutMutation(ranges, I18nCatalog.tr(latestLanguage, "一键去水词"))
                                                                },
                                                                onDeleteEntries = { ids ->
                                                                    val ranges = collectEntryCutRanges(effectiveSpeechCutDoc, ids, speechCutOptions)
                                                                    applySpeechCutMutation(ranges, I18nCatalog.tr(latestLanguage, "删减口播片段"))
                                                                },
                                                                onSplitAtMillis = { boundaryMs -> splitAtSpeechBoundary(boundaryMs) },
                                                                canUndo = undo.canUndo,
                                                                onUndo = { undoOnce() },
                                                                onTextEditingChange = { setTextEditing("speech-search", it) },
                                                                embedded = true,
                                                                sessionState = speechCutSessionState,
                                                            )
                                                        }
                                                        }
                                                    }
                                                }
                                            }

                                            VerticalSplitter(
                                                onDelta = { dx ->
                                                    val (m, p, i) = dragLeftPanelSplitter(
                                                        material = materialWeight,
                                                        preview = previewWeight,
                                                        inspector = inspectorWeight,
                                                        delta = dx / safeUpperWidthPx,
                                                        minMaterial = minMaterialWeight,
                                                        minPreview = minPreviewWeight,
                                                        minInspector = minInspectorWeight,
                                                        inspectorCollapsed = inspectorCollapsed,
                                                    )
                                                    materialWeight = m
                                                    previewWeight = p
                                                    inspectorWeight = i
                                                },
                                            )
                                        }

                                        ClipEditorPreviewPane(
                                            isDemo = isDemo,
                                            demoFrameFlow = demoFrameFlow,
                                            previewPlayer = previewPlayer,
                                            demoPlayheadFlow = demoPlayheadFlow,
                                            effectivePlaying = effectivePlaying,
                                            segments = segments,
                                            previewSlices = previewSlices,
                                            selectedSegment = selectedSegment,
                                            selectedIndex = selectedIndex,
                                            readPlayheadMs = readPlayheadMs,
                                            totalDurationMillis = current.durationMillis,
                                            canvasSettings = current.canvasSettings,
                                            effectiveBaseCanvas = effectiveBaseCanvas,
                                            hasProbedBaseCanvas = probedBaseCanvas != null,
                                            draftTransformOverrideState = draftTransformOverrideState,
                                            draftColorAdjustOverrideState = draftColorAdjustOverrideState,
                                            onTogglePlay = {
                                                if (isDemo) demoPlaying = !demoPlaying else previewPlayer?.togglePlay()
                                            },
                                            onSeek = { targetMs ->
                                                if (!isScrubbing) beginTimelineScrub()
                                                seekTo(targetMs, syncSelection = false)
                                            },
                                            onSeekFinished = { endTimelineScrub() },
                                            subtitleCues = activeSubtitles,
                                            subtitleStyle = activeSubtitleStyle,
                                            subtitleAdjusting = showSubtitles && subtitleAdjusting,
                                            onSubtitlePositionChange = { xPct, yPct ->
                                                draftSubtitleStyle = (draftSubtitleStyle ?: effectiveSubtitleStyle)
                                                    .copy(posXPercent = xPct, posYPercent = yPct)
                                                    .sanitized()
                                            },
                                            showDanmaku = showDanmaku,
                                            showSubtitles = showSubtitles,
                                            danmakuItems = previewDanmakuItems,
                                            danmakuStyle = activeDanmakuStyle,
                                            danmakuFilter = effectiveDanmakuFilter,
                                            danmakuEmoteBitmaps = previewDanmakuEmotes,
                                            danmakuAvatarBitmaps = previewDanmakuAvatars,
                                            shuttleSpeed = shuttleSpeed,
                                            currentSliceDisabled = currentSliceDisabled,
                                            chatAdjusting = chatAdjusting,
                                            onChatStylePreview = { draftDanmakuStyle = it.sanitized() },
                                            onChatStyleCommit = { next ->
                                                val clean = next.sanitized()
                                                draftDanmakuStyle = clean
                                                updateEditorDanmakuStyle(clean)
                                            },
                                            onChatAdjustReset = {
                                                val reset = activeDanmakuStyle.resetChatLayout()
                                                draftDanmakuStyle = reset
                                                updateEditorDanmakuStyle(reset)
                                            },
                                            onChatAdjustDone = {
                                                finishChatAdjust(commit = true)
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "聊天流位置与大小已保存"))
                                            },
                                            superChatAdjusting = superChatAdjusting,
                                            onSuperChatStylePreview = { draftDanmakuStyle = it.sanitized() },
                                            onSuperChatStyleCommit = { next ->
                                                val clean = next.sanitized()
                                                draftDanmakuStyle = clean
                                                updateEditorDanmakuStyle(clean)
                                            },
                                            onSuperChatAdjustReset = {
                                                val reset = activeDanmakuStyle.resetSuperChatLayout()
                                                draftDanmakuStyle = reset
                                                updateEditorDanmakuStyle(reset)
                                            },
                                            onSuperChatAdjustDone = {
                                                finishSuperChatAdjust(commit = true)
                                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "SC 位置与大小已保存"))
                                            },
                                            onStartChatAdjust = { startChatAdjust() },
                                            onStartSuperChatAdjust = { startSuperChatAdjust() },
                                            onTransformDragPreview = { segId, ox, oy ->
                                                val seg = segments.firstOrNull { it.id == segId } ?: return@ClipEditorPreviewPane
                                                val base = when (seg) {
                                                    is ClipSegment.Video -> seg.transform
                                                    is ClipSegment.Still -> seg.transform
                                                }
                                                val currentBase = draftTransformOverride?.takeIf { it.first == segId }?.second ?: base
                                                draftTransformOverride = segId to sanitizeClipTransform(currentBase.copy(offsetX = ox, offsetY = oy))
                                            },
                                            onTransformDragCommit = { segId, ox, oy ->
                                                val seg = segments.firstOrNull { it.id == segId } ?: run {
                                                    if (draftTransformOverride?.first == segId) draftTransformOverride = null
                                                    return@ClipEditorPreviewPane
                                                }
                                                val base = when (seg) {
                                                    is ClipSegment.Video -> seg.transform
                                                    is ClipSegment.Still -> seg.transform
                                                }
                                                val currentBase = draftTransformOverride?.takeIf { it.first == segId }?.second ?: base
                                                val next = sanitizeClipTransform(currentBase.copy(offsetX = ox, offsetY = oy))
                                                if (draftTransformOverride?.first == segId) draftTransformOverride = null
                                                mutateAudioOnly { proj ->
                                                    proj.copy(
                                                        segments = proj.segments.map { s ->
                                                            if (s.id != segId) s
                                                            else when (s) {
                                                                is ClipSegment.Video -> s.copy(transform = next)
                                                                is ClipSegment.Still -> s.copy(transform = next)
                                                            }
                                                        },
                                                    )
                                                }
                                            },
                                            onTransformDragCancel = { segId ->
                                                if (draftTransformOverride?.first == segId) draftTransformOverride = null
                                            },
                                            pipOverlays = pipOverlays,
                                            textOverlays = textOverlays,
                                            selectedPipOverlayId = selectedPipOverlayId,
                                            selectedTextOverlayId = selectedTextOverlayId,
                                            resolveOverlayMaterial = { src -> resolvedMaterials[src] },
                                            onSelectPipOverlay = { id ->
                                                subtitleTrackSelected = false
                                                selectedAudioId = null
                                                selectedTextOverlayId = null
                                                selectedTransitionFromSegId = null
                                                selectedPipOverlayId = id
                                                activeInspectorTab = InspectorTab.CLIP
                                            },
                                            onMovePipOverlayPosition = { id, px, py ->
                                                mutateAudioOnly { proj ->
                                                    proj.copy(pipOverlays = proj.pipOverlays.map { if (it.id == id) it.copy(posX = px, posY = py) else it })
                                                }
                                            },
                                            onSelectTextOverlay = { id ->
                                                subtitleTrackSelected = false
                                                selectedAudioId = null
                                                selectedPipOverlayId = null
                                                selectedTransitionFromSegId = null
                                                selectedTextOverlayId = id
                                                activeInspectorTab = InspectorTab.CLIP
                                            },
                                            onMoveTextOverlayPosition = { id, px, py ->
                                                mutateAudioOnly { proj ->
                                                    proj.copy(textOverlays = proj.textOverlays.map { if (it.id == id) it.copy(posX = px, posY = py) else it })
                                                }
                                            },
                                            resolveLutFile = resolver?.let { r -> r::resolveLutFile },
                                            modifier = Modifier.weight(visiblePreviewW).fillMaxSize(),
                                        )

                                        if (inspectorCollapsed) {
                                            Spacer(modifier = Modifier.width(EditorDimens.Seam))
                                            CollapsedPanelRail(
                                                label = tr("属性"),
                                                expandIcon = Icons.Default.FirstPage,
                                                tooltip = tr("展开右侧属性检视栏"),
                                                onExpand = { inspectorCollapsed = false },
                                            )
                                        } else {
                                            VerticalSplitter(
                                                onDelta = { dx ->
                                                    val (m, p, i) = dragRightPanelSplitter(
                                                        material = materialWeight,
                                                        preview = previewWeight,
                                                        inspector = inspectorWeight,
                                                        delta = dx / safeUpperWidthPx,
                                                        minMaterial = minMaterialWeight,
                                                        minPreview = minPreviewWeight,
                                                        minInspector = minInspectorWeight,
                                                        leftCollapsed = leftCollapsed,
                                                    )
                                                    materialWeight = m
                                                    previewWeight = p
                                                    inspectorWeight = i
                                                },
                                            )

                                            ClipEditorInspectorPane(
                                                segments = segments,
                                                selectedIndex = selectedIndex,
                                                materialLabel = selectedMaterialLabel,
                                                canResetTrim = canResetSelectedTrim,
                                                canSplit = canSplitNow,
                                                canTrimLeft = canTrimLeftNow,
                                                canTrimRight = canTrimRightNow,
                                                subtitleRecognizing = subtitleProgress != null,
                                                selectedSegmentHasSubtitles = selectedSegmentHasSubtitles,
                                                activeTab = activeInspectorTab,
                                                subtitleStyle = activeSubtitleStyle,
                                                subtitleCues = activeSubtitles,
                                                subtitleStyleDirty = subtitleStyleDirty,
                                                exportOptions = exportOptions,
                                                canExport = segments.isNotEmpty() && !planningExport && !exportRunning,
                                                globalHardwareAcceleration = config.hardwareAcceleration,
                                                exportMarkedRangeOnly = exportMarkedRangeOnly,
                                                exportMarkInMs = markInMs,
                                                exportMarkOutMs = markOutMs,
                                                showSubtitlesPreview = showSubtitles,
                                                subtitlesStale = projectSubtitlesStale,
                                                danmakuStyle = activeDanmakuStyle,
                                                danmakuFilter = effectiveDanmakuFilter,
                                                chatAdjusting = chatAdjusting,
                                                superChatAdjusting = superChatAdjusting,
                                                selectedCount = effectiveSelectedIds.size,
                                                hasSelectedVideo = segments.any { seg -> seg is ClipSegment.Video && seg.id in effectiveSelectedIds },
                                                subtitleItems = subtitleItems,
                                                selectedSubtitleId = selectedSubtitleId,
                                                readPlayheadMs = readPlayheadMs,
                                                selectedAudioSegment = audioSegments.firstOrNull { it.id == selectedAudioId },
                                                selectedAudioTitle = selectedAudioTitleOf(audioSegments, materials, selectedAudioId),
                                                canvasSettings = current.canvasSettings,
                                                baseCanvasWidth = effectiveBaseCanvas.first,
                                                baseCanvasHeight = effectiveBaseCanvas.second,
                                                baseCanvasFps = effectiveBaseCanvas.third,
                                                selectedTransitionIndex = findSelectedSeamIndex(segments, selectedTransitionFromSegId),
                                                textOverlays = textOverlays,
                                                pipOverlays = pipOverlays,
                                                markers = markers,
                                                selectedTextOverlayId = selectedTextOverlayId,
                                                selectedPipOverlayId = selectedPipOverlayId,
                                                selectedPipTitle = selectedPipTitleOf(pipOverlays, materials, selectedPipOverlayId),
                                                compoundClips = current.compoundClips,
                                                host = stableInspectorHost,
                                                modifier = Modifier.weight(visibleInspectorW).fillMaxSize(),
                                            )
                                        }
                                    }
                                }) { timelineSize ->
                                    // ── 通栏虚拟化时间线 ──
                                    TimelineView(
                                        segments = segments,
                                        selectedIndex = selectedIndex,
                                        selectedIds = effectiveSelectedIds,
                                        playheadMsProvider = readPlayheadMs,
                                        pxPerSecond = pxPerSecond,
                                        magnetEnabled = magnetEnabled,
                                        canUndo = undo.canUndo,
                                        canRedo = undo.canRedo,
                                        canSplit = canSplitNow,
                                        segmentCovers = segmentCovers,
                                        coverCache = coverCache,
                                        danmakuTimestamps = danmakuTimestamps,
                                        onSelect = { index ->
                                            clearTextFocusIfEditing()
                                            subtitleTrackSelected = false
                                            selectedAudioId = null
                                            selectedTextOverlayId = null
                                            selectedPipOverlayId = null
                                            selectedTransitionFromSegId = null
                                            syncSingleSelection(index, segments)
                                        },
                                        onSelectWithModifiers = { index, ctrl, shift ->
                                            clearTextFocusIfEditing()
                                            subtitleTrackSelected = false
                                            selectedAudioId = null
                                            selectedTextOverlayId = null
                                            selectedPipOverlayId = null
                                            selectedTransitionFromSegId = null
                                            selectSegment(index, ctrl, shift)
                                        },
                                        onSeek = {
                                            clearTextFocusIfEditing()
                                            seekTo(it, syncSelection = !isScrubbing)
                                        },
                                        onScrubStart = {
                                            clearTextFocusIfEditing()
                                            beginTimelineScrub()
                                        },
                                        onScrubEnd = { endTimelineScrub() },
                                        onMove = { from, to -> moveSegment(from, to) },
                                        onResizeStart = {
                                            previewPlayer?.pause()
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
                                                lastResizeEdgeRef[0] = edge
                                                setTimelineProject(
                                                    currentProject.copy(
                                                        segments = updated,
                                                        updatedAtMillis = System.currentTimeMillis(),
                                                    ),
                                                )
                                                dirty = true
                                                previewTrimEdgeFrame(updated.getOrNull(index), edge)
                                            }
                                        },
                                        onResizeEnd = {
                                            previewPlayer?.endTrimPreview()
                                            val snapshot = resizeSnapshot
                                            val latestProj = project
                                            if (snapshot != null && latestProj != null && snapshot.project.segments != latestProj.segments) {
                                                val kind = if (lastResizeEdgeRef[0] == TrimEdge.LEFT) MainEditKind.TRIM_LEFT else MainEditKind.TRIM_RIGHT
                                                val remapped = remapConnectedClipsForProject(snapshot.project, latestProj.segments, kind)
                                                setTimelineProject(remapped.copy(updatedAtMillis = System.currentTimeMillis()))
                                                undo.push(snapshot)
                                                speechCutRebuildJob?.cancel()
                                                speechCutDoc = null
                                            }
                                            lastResizeEdgeRef[0] = null
                                            resizeSnapshot = null
                                            seekTo(playheadMsState.longValue.coerceIn(0L, project?.durationMillis ?: 0L), syncSelection = false)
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
                                        onSplitAtMillis = { targetMs -> splitAtTimelineMillis(targetMs) },
                                        onDelete = { deleteActiveSelection() },
                                        onUndo = { undoOnce() },
                                        onRedo = { redoOnce() },
                                        onTrackBounds = { trackBounds = it },
                                        onTimelineBounds = { timelineBounds = it },
                                        onTrackScrollPx = { trackScrollPxRef[0] = it },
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
                                                    lastResizeEdgeRef[0] = edge
                                                    setTimelineProject(
                                                        latestProject.copy(
                                                            segments = updated,
                                                            updatedAtMillis = System.currentTimeMillis(),
                                                        ),
                                                    )
                                                    dirty = true
                                                    previewTrimEdgeFrame(updated.getOrNull(index), edge)
                                                }
                                            }
                                        },
                                        altBypassOverride = altPressed,
                                        markInMs = markInMs,
                                        markOutMs = markOutMs,
                                        onMarkIn = { markIn() },
                                        onMarkOut = { markOut() },
                                        onClearMarks = { clearMarks() },
                                        isPlaying = effectivePlaying,
                                        onExtractRange = { extractRangeFromMarks() },
                                        onDuplicate = { idx -> duplicateSegmentAt(idx) },
                                        onSetMarksToSegment = { idx -> setMarksToSegment(idx) },
                                        giftMarkers = giftMarkers,
                                        onGiftMarkerClick = { marker -> seekTo(marker.atMillis) },
                                        onApplyGiftRange = { marker -> applyGiftRangeToExport(marker) },
                                        showDanmaku = showDanmaku,
                                        showGiftHighlights = showGiftHighlights,
                                        onTrimLeftToPlayhead = { trimToPlayhead(TrimEdge.LEFT) },
                                        onTrimRightToPlayhead = { trimToPlayhead(TrimEdge.RIGHT) },
                                        onFreezeFrame = { freezeFrameAtPlayhead() },
                                        onToggleReverse = { idx -> toggleReverseAt(idx) },
                                        onToggleDisable = { idx -> toggleDisableAt(idx) },
                                        onToggleDisableSelected = { toggleDisableSelected() },
                                        onToggleMute = { idx -> toggleMuteAt(idx) },
                                        canTrimLeft = canTrimLeftNow,
                                        canTrimRight = canTrimRightNow,
                                        subtitleItems = subtitleItems,
                                        showSubtitleTrack = true,
                                        selectedSubtitleId = selectedSubtitleId,
                                        subtitleTrackHidden = !showSubtitles,
                                        subtitleTrackLocked = subtitleTrackLocked,
                                        mainTrackLocked = mainTrackLocked,
                                        mainTrackMuted = mainTrackMuted,
                                        toolMode = toolMode,
                                        onToolModeChange = { nextMode -> toolMode = nextMode },
                                        onToggleSubtitleHidden = { showSubtitles = !showSubtitles },
                                        onToggleSubtitleLocked = { subtitleTrackLocked = !subtitleTrackLocked },
                                        onToggleMainLocked = { mainTrackLocked = !mainTrackLocked },
                                        onToggleMainMuted = {
                                            mainTrackMuted = !mainTrackMuted
                                        },
                                        onSelectSubtitle = { id ->
                                            selectedSubtitleId = id
                                            selectedAudioId = null
                                            selectedTextOverlayId = null
                                            selectedPipOverlayId = null
                                            selectedTransitionFromSegId = null
                                            subtitleTrackSelected = true
                                            activeInspectorTab = InspectorTab.OVERLAY
                                        },
                                        onSubtitleGestureStart = {
                                            subtitleGestureSnapshot = project?.let(::undoSnapshot)
                                            subtitleGestureOriginItems = subtitleItems
                                        },
                                        onSubtitleGestureEnd = {
                                            val snap = subtitleGestureSnapshot
                                            val changed = snap != null && subtitleGestureOriginItems != subtitleItems
                                            if (changed) {
                                                undo.push(snap!!)
                                                speechCutRebuildJob?.cancel()
                                                speechCutDoc = null
                                                pendingSubtitleFlushRef[0] = null
                                                subtitlePersistDebounceJob?.cancel()
                                                persistProjectSubtitlesAsync(unwrapSubtitleCues(subtitleItems))
                                            }
                                            subtitleGestureSnapshot = null
                                            subtitleGestureOriginItems = null
                                        },
                                        onMoveSubtitleFromOrigin = { id, totalDeltaMs ->
                                            val origin = subtitleGestureOriginItems ?: subtitleItems
                                            val next = moveCue(origin, id, totalDeltaMs, totalDurationMs = project?.durationMillis)
                                            if (next != subtitleItems) {
                                                commitSubtitleItems(
                                                    next,
                                                    pushUndo = false,
                                                    clearSpeechCut = false,
                                                    debouncePersist = true,
                                                )
                                            }
                                        },
                                        onTrimSubtitleFromOrigin = { id, edge, totalDeltaMs ->
                                            val origin = subtitleGestureOriginItems ?: subtitleItems
                                            val next = trimCue(origin, id, edge, totalDeltaMs, totalDurationMs = project?.durationMillis)
                                            if (next != subtitleItems) {
                                                commitSubtitleItems(
                                                    next,
                                                    pushUndo = false,
                                                    clearSpeechCut = false,
                                                    debouncePersist = true,
                                                )
                                            }
                                        },
                                        onCommitSubtitleText = { id, text ->
                                            val cur = subtitleItems.firstOrNull { it.id == id }
                                            if (cur != null && cur.source != text) {
                                                val next = updateCueText(subtitleItems, id, text, cur.translation)
                                                commitSubtitleItems(next, pushUndo = true)
                                            }
                                        },
                                        onSplitSubtitleAt = { id, ms -> splitSubtitleByIdAt(id, ms) },
                                        onMergeNextSubtitle = { id -> mergeSubtitleWithNextById(id) },
                                        onDeleteSubtitle = { id -> deleteSubtitleById(id) },
                                        onAddSubtitleAt = { ms -> addSubtitleAt(ms) },
                                        onTextEditingChange = { editing -> setTextEditing("subtitle-inline", editing) },
                                        segmentMaterials = segmentMaterials,
                                        waveformPeaksByPath = waveformPeaksByPath,
                                        thumbCache = thumbCache,
                                        showWaveforms = true,
                                        showMultiFrameThumbs = true,
                                        onToggleDanmakuCollapse = { showDanmaku = false },
                                        audioSegments = audioSegments,
                                        selectedAudioId = selectedAudioId,
                                        audioLabelOf = { seg ->
                                            materials.firstOrNull { it.source == seg.source }?.title
                                                ?: seg.source.ref.substringAfterLast('/')
                                        },
                                        onSelectAudio = { id ->
                                            clearTextFocusIfEditing()
                                            selectedAudioId = id
                                            if (id != null) {
                                                subtitleTrackSelected = false
                                                selectedTextOverlayId = null
                                                selectedPipOverlayId = null
                                                selectedTransitionFromSegId = null
                                                activeInspectorTab = InspectorTab.CLIP
                                            }
                                        },
                                        onMoveAudio = { audioId, newStartMs ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(
                                                    audioSegments = proj.audioSegments.map {
                                                        if (it.id == audioId) it.copy(startAtMillis = newStartMs.coerceAtLeast(0L)) else it
                                                    },
                                                )
                                            }
                                        },
                                        onDeleteAudio = { audioId -> deleteAudioById(audioId) },
                                        onToggleAudioMute = { audioId ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(
                                                    audioSegments = proj.audioSegments.map {
                                                        if (it.id == audioId) it.copy(muted = !it.muted) else it
                                                    },
                                                )
                                            }
                                        },
                                        onToggleAudioDisabled = { audioId ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(
                                                    audioSegments = proj.audioSegments.map {
                                                        if (it.id == audioId) it.copy(disabled = !it.disabled) else it
                                                    },
                                                )
                                            }
                                        },
                                        selectedTransitionIndex = selectedTransitionFromSegId?.let { id ->
                                            segments.indexOfFirst { it.id == id }.takeIf { it in 0 until (segments.size - 1) }
                                        },
                                        onSelectTransition = { seamIdx ->
                                            clearTextFocusIfEditing()
                                            selectedAudioId = null
                                            selectedSubtitleId = null
                                            selectedTextOverlayId = null
                                            selectedPipOverlayId = null
                                            subtitleTrackSelected = false
                                            selectedTransitionFromSegId = segments.getOrNull(seamIdx)?.id
                                            activeInspectorTab = InspectorTab.CLIP
                                        },
                                        markers = markers,
                                        onJumpToMarker = stableInspectorHost::onJumpToMarker,
                                        onDeleteMarker = stableInspectorHost::onDeleteMarker,
                                        textOverlays = textOverlays,
                                        pipOverlays = pipOverlays,
                                        selectedTextOverlayId = selectedTextOverlayId,
                                        selectedPipOverlayId = selectedPipOverlayId,
                                        onSelectTextOverlay = { id ->
                                            clearTextFocusIfEditing()
                                            subtitleTrackSelected = false
                                            selectedAudioId = null
                                            selectedPipOverlayId = null
                                            selectedTransitionFromSegId = null
                                            selectedTextOverlayId = id
                                            activeInspectorTab = InspectorTab.CLIP
                                        },
                                        onMoveTextOverlay = { id, ms ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(
                                                    textOverlays = proj.textOverlays.mapNotNull {
                                                        if (it.id == id) sanitizeClipTextOverlay(it.copy(startAtMillis = ms)) else it
                                                    },
                                                )
                                            }
                                        },
                                        onDeleteTextOverlay = stableInspectorHost::onDeleteTextOverlay,
                                        onToggleTextOverlayDisabled = { id ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(textOverlays = proj.textOverlays.map { if (it.id == id) it.copy(disabled = !it.disabled) else it })
                                            }
                                        },
                                        pipLabelOf = { pip ->
                                            materials.firstOrNull { it.source == pip.source }?.title
                                                ?: pip.source.ref.substringAfterLast('/')
                                        },
                                        onSelectPipOverlay = { id ->
                                            clearTextFocusIfEditing()
                                            subtitleTrackSelected = false
                                            selectedAudioId = null
                                            selectedTextOverlayId = null
                                            selectedTransitionFromSegId = null
                                            selectedPipOverlayId = id
                                            activeInspectorTab = InspectorTab.CLIP
                                        },
                                        onMovePipOverlay = { id, ms ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(
                                                    pipOverlays = proj.pipOverlays.mapNotNull {
                                                        if (it.id == id) sanitizeClipPipOverlay(it.copy(startAtMillis = ms)) else it
                                                    },
                                                )
                                            }
                                        },
                                        onDeletePipOverlay = stableInspectorHost::onDeletePipOverlay,
                                        onTogglePipOverlayDisabled = { id ->
                                            mutateAudioOnly { proj ->
                                                proj.copy(pipOverlays = proj.pipOverlays.map { if (it.id == id) it.copy(disabled = !it.disabled) else it })
                                            }
                                        },
                                        onAddTextOverlay = stableInspectorHost::onAddTextOverlay,
                                        onAddMarker = stableInspectorHost::onAddMarker,
                                        connectedClipsFollow = connectedClipsFollow,
                                        onToggleConnectedFollow = { connectedClipsFollow = !connectedClipsFollow },
                                        compoundClips = current.compoundClips,
                                        onMarqueeSelect = stableInspectorHost::onMarqueeSelect,
                                        onMoveSegmentGroup = stableInspectorHost::onMoveSegmentGroup,
                                        onBatchMute = stableInspectorHost::onBatchMute,
                                        onBatchDisable = stableInspectorHost::onBatchDisable,
                                        onBatchDuplicate = stableInspectorHost::onBatchDuplicate,
                                        onBatchDelete = stableInspectorHost::onBatchDelete,
                                        onPackCompoundClip = stableInspectorHost::onPackCompoundClip,
                                        onToggleCompoundCollapsed = stableInspectorHost::onToggleCompoundCollapsed,
                                        onUnpackCompoundClip = stableInspectorHost::onUnpackCompoundClip,
                                        onSplitAudioAtMillis = stableInspectorHost::onSplitAudioAtMillis,
                                        modifier = timelineSize
                                            .fillMaxWidth()
                                            .guideAnchor(GuideAnchorId.EDITOR_TIMELINE_AREA),
                                    )
                                }
                            }
                        }
                    }

                    if (shortcutHelpOpen) {
                        EditorShortcutHelpOverlay(
                            onDismiss = { shortcutHelpOpen = false },
                        )
                    }

                    sourceRangeItem?.let { rangeTarget ->
                        SourceRangeDialog(
                            item = rangeTarget,
                            resolver = resolver,
                            ffmpegPath = ffmpegPath,
                            onDismiss = { sourceRangeItem = null },
                            onAppendRange = { r ->
                                if (rangeTarget.tab == MaterialTab.AUDIO) {
                                    val startAt = project?.durationMillis ?: 0L
                                    val (aid, aoff) = bindAnchorAt(startAt, project?.segments.orEmpty())
                                    val seg = ClipAudioSegment(
                                        source = rangeTarget.source,
                                        range = r,
                                        startAtMillis = startAt,
                                        anchorSegmentId = aid,
                                        anchorOffsetMillis = aoff,
                                    )
                                    mutateAudioOnly { it.copy(audioSegments = it.audioSegments + seg) }
                                } else {
                                    val seg = ClipSegment.Video(source = rangeTarget.source, range = r)
                                    mutate { it.copy(segments = it.segments + seg) }
                                }
                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已按打点选段追加到末尾"))
                            },
                            onInsertAtPlayheadRange = { r ->
                                val atMs = playheadMsState.longValue
                                if (rangeTarget.tab == MaterialTab.AUDIO) {
                                    val (aid, aoff) = bindAnchorAt(atMs, project?.segments.orEmpty())
                                    val seg = ClipAudioSegment(
                                        source = rangeTarget.source,
                                        range = r,
                                        startAtMillis = atMs,
                                        anchorSegmentId = aid,
                                        anchorOffsetMillis = aoff,
                                    )
                                    mutateAudioOnly { it.copy(audioSegments = it.audioSegments + seg) }
                                } else {
                                    val seg = ClipSegment.Video(source = rangeTarget.source, range = r)
                                    mutate { remapConnectedClipsForProject(it, insertAtTime(it.segments, atMs, seg).segments, MainEditKind.INSERT) }
                                }
                                feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已按打点选段插入到播放头"))
                            },
                            onAddAsPipRange = { r ->
                                val atMs = playheadMsState.longValue.coerceAtLeast(0L)
                                val (aid, aoff) = bindAnchorAt(atMs, project?.segments.orEmpty())
                                val pip = sanitizeClipPipOverlay(
                                    ClipPipOverlay(
                                        source = rangeTarget.source,
                                        startAtMillis = atMs,
                                        durationMillis = (r.endMillis - r.startMillis).coerceAtLeast(300L),
                                        anchorSegmentId = aid,
                                        anchorOffsetMillis = aoff,
                                    ),
                                )
                                if (pip != null) {
                                    mutateAudioOnly { it.copy(pipOverlays = it.pipOverlays + pip) }
                                    feedback = FeedbackMessage(DesktopFeedbackTone.Success, I18nCatalog.tr(latestLanguage, "已按打点选段添加为画中画"))
                                }
                            },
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
                    snapped -> tr("松手插入 · 已吸附 {0}", Format.formatDuration(placement!!.timeMs))
                    overTrack -> tr("松手插入 · {0}", Format.formatDuration(placement!!.timeMs))
                    else -> tr("拖到下方时间线释放")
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
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.OverlaySurface)
                        .border(
                            width = if (snapped) 1.5.dp else 1.dp,
                            color = accentColor,
                            shape = EditorDimens.RadiusControl,
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        color = EditorColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = hintText,
                        color = hintColor,
                        fontSize = 12.sp,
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
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    val shape = EditorDimens.RadiusControl

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    DisposableEffect(Unit) {
        onDispose { currentOnFocusChanged(false) }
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
        AppTooltip(tr("保存名称 (Enter)")) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(EditorColors.AccentSoft)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button) { commitOnce() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Check, contentDescription = tr("保存名称"), tint = EditorColors.Accent, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/**
 * 剪辑工作台精简顶栏：返回 + 行内可改名标题 + AI 爆点占位 + 集中视图开关胶囊组 + 导出成片 + 窗口控制。
 */
@Composable
internal fun ClipEditorTopBar(
    title: String,
    subtitle: String,
    canRename: Boolean,
    renamingTitle: Boolean,
    onBack: () -> Unit,
    onStartRename: () -> Unit,
    onCommitRename: (String) -> Unit,
    onCancelRename: () -> Unit,
    onTitleFocusChanged: (Boolean) -> Unit,
    hasVideoSegment: Boolean,
    onAiHighlightsClick: () -> Unit,
    showGiftHighlights: Boolean,
    giftHighlightCount: Int,
    onToggleGiftHighlights: () -> Unit,
    showDanmaku: Boolean,
    danmakuCount: Int,
    danmakuPopoverOpen: Boolean,
    onToggleDanmaku: () -> Unit,
    onToggleDanmakuPopover: () -> Unit,
    danmakuPopover: @Composable () -> Unit = {},
    showSubtitles: Boolean,
    subtitleCount: Int,
    onToggleSubtitles: () -> Unit,
    canExport: Boolean,
    exportRunning: Boolean,
    planningExport: Boolean,
    onExportClick: () -> Unit,
    dirty: Boolean = false,
    saveFailed: Boolean = false,
    onSaveStatusClick: (() -> Unit)? = null,
    shortcutHelpOpen: Boolean = false,
    onToggleShortcutHelp: (() -> Unit)? = null,
    exportBlockedReason: String? = null,
) {
    val editorChromeActions = LocalWindowChromeActions.current
    val editorWindowActions = LocalClipEditorWindowActions.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(EditorColors.Panel),
    ) {
    WindowDragHandleArea(
        modifier = Modifier.fillMaxWidth().height(45.dp),
        onDoubleClick = editorChromeActions?.onToggleMaximize,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(45.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppTooltip(text = tr("返回剪辑列表 (Esc)")) {
                val backInteraction = remember { MutableInteractionSource() }
                val backHovered by backInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(EditorDimens.RadiusControl)
                        .background(if (backHovered) EditorColors.Hover else Color.Transparent)
                        .hoverable(backInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = backInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = onBack,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = tr("返回剪辑列表"),
                        tint = if (backHovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                if (renamingTitle && canRename) {
                    InlineTitleField(
                        initial = title,
                        onCommit = onCommitRename,
                        onCancel = onCancelRename,
                        onFocusChanged = onTitleFocusChanged,
                    )
                } else {
                    val titleInteraction = remember { MutableInteractionSource() }
                    val titleHovered by titleInteraction.collectIsHoveredAsState()
                    AppTooltip(if (canRename) tr("点击重命名剪辑草稿") else "") {
                        Row(
                            modifier = Modifier
                                .clip(EditorDimens.RadiusControl)
                                .background(if (titleHovered && canRename) EditorColors.Hover else Color.Transparent)
                                .hoverable(titleInteraction)
                                .pointerHoverIcon(if (canRename) PointerIcon.Hand else PointerIcon.Default)
                                .clickable(
                                    interactionSource = titleInteraction,
                                    indication = null,
                                    enabled = canRename,
                                    onClick = onStartRename,
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = EditorColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (canRename) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = tr("重命名草稿"),
                                    tint = if (titleHovered) EditorColors.Accent else EditorColors.TextTertiary,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        color = EditorColors.TextTertiary,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (canRename) {
                        SaveStatusBadge(
                            dirty = dirty,
                            saveFailed = saveFailed,
                            onSaveClick = onSaveStatusClick,
                        )
                    }
                }
            }

            if (com.liverec.desktop.analysis.AiHighlightsAvailability.enabled) {
                ClipAiHighlightsAction(hasVideoSegment, onAiHighlightsClick)
            }

            Box(modifier = Modifier.guideAnchor(GuideAnchorId.EDITOR_TOP_OVERLAY_EXPORT_GROUP)) {
            EditorViewToggleGroup(
                showGiftHighlights = showGiftHighlights,
                giftHighlightCount = giftHighlightCount,
                onToggleGiftHighlights = onToggleGiftHighlights,
                showDanmaku = showDanmaku,
                danmakuCount = danmakuCount,
                danmakuPopoverOpen = danmakuPopoverOpen,
                onToggleDanmaku = onToggleDanmaku,
                onToggleDanmakuPopover = onToggleDanmakuPopover,
                danmakuPopover = danmakuPopover,
                showSubtitles = showSubtitles,
                subtitleCount = subtitleCount,
                onToggleSubtitles = onToggleSubtitles,
            )
            }

            if (onToggleShortcutHelp != null) {
                val helpInteraction = remember { MutableInteractionSource() }
                val helpHovered by helpInteraction.collectIsHoveredAsState()
                val helpBg = when {
                    shortcutHelpOpen -> EditorColors.AccentSoft
                    helpHovered -> EditorColors.Hover
                    else -> Color.Transparent
                }
                AppTooltip(tr("快捷键速查表 (?)")) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(EditorDimens.RadiusControl)
                            .background(helpBg)
                            .hoverable(helpInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = helpInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = onToggleShortcutHelp,
                            )
                            .testTag("btn_shortcut_help")
                            .guideAnchor(GuideAnchorId.EDITOR_SHORTCUT_HELP_BUTTON),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "?",
                            color = when {
                                shortcutHelpOpen -> EditorColors.Accent
                                helpHovered -> EditorColors.TextPrimary
                                else -> EditorColors.TextSecondary
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            val exportButton: @Composable () -> Unit = {
                EditorFlatButton(
                    onClick = onExportClick,
                    enabled = canExport,
                    background = EditorColors.Accent,
                    hoverBackground = androidx.compose.ui.graphics.lerp(EditorColors.Accent, Color.Black, if (EditorColors.isDark) 0.08f else 0.14f),
                    disabledBackground = EditorColors.Raised,
                    contentColor = EditorColors.OnAccent,
                    disabledContentColor = EditorColors.TextTertiary,
                    height = 28.dp,
                    horizontalPadding = 12.dp,
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = when {
                            exportRunning -> tr("导出中…")
                            planningExport -> tr("准备中…")
                            else -> tr("导出成片")
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            if (!exportBlockedReason.isNullOrBlank()) {
                AppTooltip(exportBlockedReason) { exportButton() }
            } else {
                exportButton()
            }

            if (editorWindowActions != null && editorWindowActions.canPopout) {
                if (editorWindowActions.isPopoutWindow && editorWindowActions.onToggleAlwaysOnTop != null) {
                    val pinInteraction = remember { MutableInteractionSource() }
                    val pinHovered by pinInteraction.collectIsHoveredAsState()
                    val pinBg = when {
                        editorWindowActions.alwaysOnTop -> EditorColors.AccentSoft
                        pinHovered -> EditorColors.Hover
                        else -> Color.Transparent
                    }
                    AppTooltip(
                        if (editorWindowActions.alwaysOnTop) tr("取消窗口置顶") else tr("窗口置顶"),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(pinBg)
                                .hoverable(pinInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = pinInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = editorWindowActions.onToggleAlwaysOnTop,
                                )
                                .testTag("btn_editor_popout_pin"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = if (editorWindowActions.alwaysOnTop) tr("取消窗口置顶") else tr("窗口置顶"),
                                tint = when {
                                    editorWindowActions.alwaysOnTop -> EditorColors.Accent
                                    pinHovered -> EditorColors.TextPrimary
                                    else -> EditorColors.TextSecondary
                                },
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                val popInteraction = remember { MutableInteractionSource() }
                val popHovered by popInteraction.collectIsHoveredAsState()
                AppTooltip(
                    if (editorWindowActions.isPopoutWindow) tr("召回到主窗口") else tr("弹出为独立窗口"),
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(EditorDimens.RadiusControl)
                            .background(if (popHovered) EditorColors.Hover else Color.Transparent)
                            .hoverable(popInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = popInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = editorWindowActions.onTogglePopout,
                            )
                            .testTag("btn_editor_popout_toggle"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (editorWindowActions.isPopoutWindow) {
                                Icons.AutoMirrored.Filled.CallReceived
                            } else {
                                Icons.AutoMirrored.Filled.OpenInNew
                            },
                            contentDescription = if (editorWindowActions.isPopoutWindow) tr("召回到主窗口") else tr("弹出为独立窗口"),
                            tint = if (popHovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }

            if (editorChromeActions != null) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .width(1.dp)
                        .height(14.dp)
                        .background(EditorColors.Divider),
                )
                WindowCaptionButtons()
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(EditorColors.Seam),
    )
    }
}

/** 顶栏集中视图开关胶囊组：礼物高能 / 弹幕（含样式过滤与导出设置入口）/ 字幕。 */
@Composable
internal fun EditorViewToggleGroup(
    showGiftHighlights: Boolean,
    giftHighlightCount: Int,
    onToggleGiftHighlights: () -> Unit,
    showDanmaku: Boolean,
    danmakuCount: Int,
    danmakuPopoverOpen: Boolean,
    onToggleDanmaku: () -> Unit,
    onToggleDanmakuPopover: () -> Unit,
    showSubtitles: Boolean,
    subtitleCount: Int,
    onToggleSubtitles: () -> Unit,
    modifier: Modifier = Modifier,
    danmakuPopover: @Composable () -> Unit = {},
) {
    val giftAccent = EditorColors.Accent
    Row(
        modifier = modifier
            .height(28.dp)
            .testTag("editor_view_toggle_group"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        EditorViewTogglePill(
            label = tr("礼物高能"),
            checked = showGiftHighlights,
            tooltip = when {
                giftHighlightCount <= 0 -> tr("当前时间线暂无礼物高能数据（点击可预设显示状态）")
                showGiftHighlights -> tr("已显示礼物高能条与高能菱形（共 {0} 处），点击隐藏", giftHighlightCount)
                else -> tr("点击显示礼物高能条与高能菱形（共 {0} 处）", giftHighlightCount)
            },
            indicatorColor = if (showGiftHighlights) giftAccent else null,
            onToggle = onToggleGiftHighlights,
            modifier = Modifier.testTag("toggle_gift_highlights"),
        )

        Box(modifier = Modifier.padding(horizontal = 2.dp).width(1.dp).height(12.dp).background(EditorColors.Divider))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            EditorViewTogglePill(
                label = tr("弹幕"),
                checked = showDanmaku,
                tooltip = when {
                    danmakuCount <= 0 -> if (showDanmaku) tr("已开启弹幕预览与时间线密度条（当前时间线暂无弹幕）") else tr("已关闭弹幕预览与时间线密度条")
                    showDanmaku -> tr("已显示预览弹幕与时间线密度条（共 {0} 条），点击隐藏", danmakuCount)
                    else -> tr("点击显示预览弹幕与时间线密度条（共 {0} 条）", danmakuCount)
                },
                onToggle = onToggleDanmaku,
                modifier = Modifier.testTag("toggle_danmaku"),
            )

            Box {
                val settingsInteraction = remember { MutableInteractionSource() }
                val settingsHovered by settingsInteraction.collectIsHoveredAsState()
                val settingsBg = when {
                    danmakuPopoverOpen -> EditorColors.AccentSoft
                    settingsHovered -> EditorColors.Hover
                    else -> Color.Transparent
                }
                val settingsInk = when {
                    danmakuPopoverOpen -> EditorColors.Accent
                    settingsHovered -> EditorColors.TextPrimary
                    else -> EditorColors.TextSecondary
                }
                AppTooltip(tr("弹幕样式、过滤与导出烧录入口")) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(EditorDimens.RadiusControl)
                            .background(settingsBg)
                            .hoverable(settingsInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = settingsInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = onToggleDanmakuPopover,
                            )
                            .testTag("btn_danmaku_settings"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = tr("弹幕样式与过滤设置"),
                            tint = settingsInk,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                danmakuPopover()
            }
        }

        Box(modifier = Modifier.padding(horizontal = 2.dp).width(1.dp).height(12.dp).background(EditorColors.Divider))

        EditorViewTogglePill(
            label = tr("字幕"),
            checked = showSubtitles,
            tooltip = when {
                subtitleCount <= 0 -> if (showSubtitles) tr("已开启预览画面字幕叠层（当前暂无字幕，可在左侧「剪口播」识别）") else tr("已隐藏预览画面字幕叠层")
                showSubtitles -> tr("已显示预览画面字幕叠层（共 {0} 条），点击隐藏；样式请在右栏「属性 → 字幕弹幕」调整", subtitleCount)
                else -> tr("点击显示预览画面字幕叠层（共 {0} 条）", subtitleCount)
            },
            onToggle = onToggleSubtitles,
            modifier = Modifier.testTag("toggle_subtitles"),
        )
    }
}

@Composable
private fun EditorViewTogglePill(
    label: String,
    checked: Boolean,
    tooltip: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    indicatorColor: Color? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        checked -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> Color.Transparent
    }
    val ink = when {
        checked -> EditorColors.Accent
        hovered -> EditorColors.TextPrimary
        else -> EditorColors.TextSecondary
    }
    AppTooltip(tooltip) {
        Row(
            modifier = modifier
                .height(26.dp)
                .clip(EditorDimens.RadiusControl)
                .background(bg)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .toggleable(
                    value = checked,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Switch,
                    onValueChange = { onToggle() },
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (indicatorColor != null) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .graphicsLayer { rotationZ = 45f }
                        .background(indicatorColor, RoundedCornerShape(1.dp)),
                )
            }
            Text(
                text = label,
                color = ink,
                fontSize = 12.sp,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** 顶栏弹幕设置弹出层：复用 1:1 样式与过滤面板，并附带直达右栏「导出」页的快捷入口。 */
@Composable
private fun EditorDanmakuPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    style: DanmakuStyleConfig,
    filter: DanmakuFilterConfig,
    burnDanmaku: Boolean,
    onStyleChange: (DanmakuStyleConfig) -> Unit,
    onFilterChange: (DanmakuFilterConfig) -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    onGoToExportSettings: () -> Unit,
) {
    if (!expanded) return
    val positionProvider = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val margin = 10
                val rawX = anchorBounds.right - popupContentSize.width
                val x = rawX.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                val belowY = anchorBounds.bottom + 8
                val aboveY = anchorBounds.top - popupContentSize.height - 8
                val y = if (belowY + popupContentSize.height <= windowSize.height - margin || aboveY < margin) {
                    belowY.coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin))
                } else {
                    aboveY
                }
                return IntOffset(x, y)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Column(
            modifier = Modifier.width(348.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DanmakuControlPanel(
                style = style,
                filter = filter,
                onStyleChange = onStyleChange,
                onFilterChange = onFilterChange,
                onClose = onDismissRequest,
                onTextEditingChange = onTextEditingChange,
                onStartChatAdjust = onStartChatAdjust,
                onStartSuperChatAdjust = onStartSuperChatAdjust,
                maxHeight = 460.dp,
            )
            val footerShape = EditorDimens.RadiusOverlay
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(footerShape)
                    .background(EditorColors.OverlaySurface)
                    .border(0.8.dp, EditorColors.Divider, footerShape)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (burnDanmaku) tr("成片导出：已开启弹幕烧录") else tr("成片导出：未开启弹幕烧录"),
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                )
                Text(
                    text = tr("导出烧录设置 →"),
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button, onClick = onGoToExportSettings)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun SubtitleProgressBanner(
    progress: EditorSubtitleProgress,
    onOpenSpeechCut: () -> Unit,
    onCancel: () -> Unit,
) {
    val language = LocalAppLanguage.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(EditorDimens.RadiusControl)
            .background(EditorColors.AccentSoft)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = EditorColors.Accent)
            Text(
                text = tr("字幕识别 · {0}", localizeEditorSubtitleStage(language, progress.stage)),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.Accent,
            )
            Text(
                text = localizeEditorSubtitleMessage(language, progress.message),
                fontSize = 12.sp,
                color = EditorColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(progress.fraction.coerceIn(0f, 1f) * 100f).toInt()}%",
                fontSize = 12.sp,
                color = EditorColors.TextSecondary,
                style = TabularNumberStyle,
            )
            EditorFlatButton(
                onClick = onOpenSpeechCut,
                background = EditorColors.Panel,
                hoverBackground = EditorColors.Hover,
                contentColor = EditorColors.TextPrimary,
                height = 24.dp,
                horizontalPadding = 8.dp,
            ) {
                Text(tr("查看剪口播"), fontSize = 12.sp)
            }
            EditorFlatButton(
                onClick = onCancel,
                background = Color.Transparent,
                hoverBackground = EditorColors.Danger.copy(alpha = 0.14f),
                contentColor = EditorColors.Danger,
                height = 24.dp,
                horizontalPadding = 8.dp,
            ) {
                Text(tr("取消"), fontSize = 12.sp)
            }
        }
        LinearProgressIndicator(
            progress = { progress.fraction.coerceIn(0.04f, 1f) },
            modifier = Modifier.fillMaxWidth().height(2.dp).clip(CircleShape),
            color = EditorColors.Accent,
            trackColor = EditorColors.Raised,
        )
    }
}

@Composable
private fun ProjectExportBannerHost(
    projectId: String,
    onOpenFolder: (File) -> Unit,
    onGoToExports: () -> Unit,
) {
    val activeJob by remember(projectId) {
        EditingExportController.jobs.map { latestExportJobFor(it, projectId) }
    }.collectAsState(initial = null)
    activeJob?.let { job ->
        ExportBanner(
            phase = job.phase,
            progress = job.progress,
            message = job.message,
            output = job.output,
            onCancel = { EditingExportController.cancel(job.id) },
            onDismiss = { EditingExportController.dismiss(job.id) },
            onOpenFolder = onOpenFolder,
            onGoToExports = onGoToExports,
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
    val language = LocalAppLanguage.current
    val (tint, title) = when (phase) {
        ExportPhase.RUNNING -> EditorColors.Accent to tr("正在导出成片")
        ExportPhase.COMPLETED -> EditorColors.Accent to tr("导出完成")
        ExportPhase.FAILED -> EditorColors.Danger to tr("导出失败")
        ExportPhase.CANCELLED -> EditorColors.TextSecondary to tr("已取消")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(EditorDimens.RadiusControl)
            .background(tint.copy(alpha = if (EditorColors.isDark) 0.12f else 0.09f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
                    text = localizeEditorExportMessage(language, message),
                    fontSize = 12.sp,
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
                fontSize = 12.sp,
                color = EditorColors.TextSecondary,
                style = TabularNumberStyle,
            )
            when (phase) {
                ExportPhase.RUNNING -> {
                    EditorFlatButton(
                        onClick = onCancel,
                        background = Color.Transparent,
                        hoverBackground = EditorColors.Danger.copy(alpha = 0.14f),
                        contentColor = EditorColors.Danger,
                        height = 24.dp,
                        horizontalPadding = 8.dp,
                    ) {
                        Text(tr("取消"), fontSize = 12.sp)
                    }
                }
                ExportPhase.COMPLETED -> {
                    if (output != null) {
                        EditorFlatButton(
                            onClick = { onOpenFolder(output) },
                            background = EditorColors.Raised,
                            hoverBackground = EditorColors.Hover,
                            contentColor = EditorColors.TextPrimary,
                            height = 24.dp,
                            horizontalPadding = 8.dp,
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr("打开目录"), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    EditorFlatButton(
                        onClick = onGoToExports,
                        background = EditorColors.Raised,
                        hoverBackground = EditorColors.Hover,
                        contentColor = EditorColors.TextPrimary,
                        height = 24.dp,
                        horizontalPadding = 8.dp,
                    ) {
                        Icon(Icons.Default.MovieFilter, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("查看导出作品"), fontSize = 12.sp, maxLines = 1)
                    }
                    EditorFlatButton(
                        onClick = onDismiss,
                        background = Color.Transparent,
                        hoverBackground = EditorColors.Hover,
                        contentColor = EditorColors.TextSecondary,
                        height = 24.dp,
                        horizontalPadding = 8.dp,
                    ) {
                        Text(tr("收起"), fontSize = 12.sp)
                    }
                }
                else -> {
                    EditorFlatButton(
                        onClick = onDismiss,
                        background = Color.Transparent,
                        hoverBackground = EditorColors.Hover,
                        contentColor = EditorColors.TextSecondary,
                        height = 24.dp,
                        horizontalPadding = 8.dp,
                    ) {
                        Text(tr("收起"), fontSize = 12.sp)
                    }
                }
            }
        }
        if (phase == ExportPhase.RUNNING) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp).clip(CircleShape),
                color = tint,
                trackColor = tint.copy(alpha = 0.18f),
            )
        }
    }
}

@Composable
internal fun ClipAiHighlightsAction(hasVideo: Boolean, onClick: () -> Unit) {
    val availability = com.liverec.desktop.analysis.AiHighlightsAvailability
    EditorFlatButton(
        onClick = { if (availability.enabled && hasVideo) onClick() },
        enabled = availability.enabled && hasVideo,
        background = Color.Transparent,
        hoverBackground = EditorColors.Hover,
        disabledBackground = Color.Transparent,
        contentColor = EditorColors.TextSecondary,
        disabledContentColor = EditorColors.TextTertiary,
        height = 26.dp,
        horizontalPadding = 8.dp,
    ) {
        Text(tr(availability.actionLabel), fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun EditorFlatButton(
    onClick: () -> Unit,
    background: Color,
    hoverBackground: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    disabledBackground: Color = EditorColors.Raised.copy(alpha = 0.6f),
    disabledContentColor: Color = EditorColors.TextTertiary,
    height: androidx.compose.ui.unit.Dp = 28.dp,
    horizontalPadding: androidx.compose.ui.unit.Dp = 10.dp,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        !enabled -> disabledBackground
        hovered -> hoverBackground
        else -> background
    }
    val fg = if (enabled) contentColor else disabledContentColor
    Row(
        modifier = modifier
            .height(height)
            .clip(EditorDimens.RadiusControl)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides fg,
        ) {
            content()
        }
    }
}

@Composable
private fun SaveStatusBadge(
    dirty: Boolean,
    saveFailed: Boolean,
    onSaveClick: (() -> Unit)?,
) {
    val label = when {
        saveFailed -> tr("保存失败 · 重试")
        dirty -> tr("待保存")
        else -> tr("已自动保存")
    }
    val tint = when {
        saveFailed -> EditorColors.Danger
        dirty -> EditorColors.Warning
        else -> EditorColors.TextTertiary
    }
    val clickableSave = (saveFailed || dirty) && onSaveClick != null
    Row(
        modifier = Modifier
            .clip(EditorDimens.RadiusControl)
            .then(
                if (clickableSave) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(role = Role.Button) {
                        onSaveClick?.invoke()
                    }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(tint),
        )
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun PanelCollapseIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tooltip: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .desktopFluidScale(interaction, hoverScale = 1.13f, pressScale = 0.92f)
                .clip(EditorDimens.RadiusControl)
                .cursorRevealGlass(
                    shape = EditorDimens.RadiusControl,
                    fillPeakAlpha = if (EditorColors.isDark) 0.14f else 0.08f,
                    borderPeakAlpha = if (EditorColors.isDark) 0.52f else 0.38f,
                    minRadiusDp = 28.dp,
                    maxRadiusDp = 38.dp,
                )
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
                contentDescription = contentDescription,
                tint = if (hovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun CollapsedPanelRail(
    label: String,
    expandIcon: androidx.compose.ui.graphics.vector.ImageVector,
    tooltip: String,
    onExpand: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    AppTooltip(tooltip) {
        Column(
            modifier = Modifier
                .width(28.dp)
                .fillMaxHeight()
                .background(if (hovered) EditorColors.Hover else EditorColors.Panel)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onExpand,
                )
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = expandIcon,
                contentDescription = tooltip,
                tint = if (hovered) EditorColors.Accent else EditorColors.TextSecondary,
                modifier = Modifier.size(14.dp),
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                label.forEach { ch ->
                    Text(
                        text = ch.toString(),
                        color = if (hovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorShortcutHelpOverlay(onDismiss: () -> Unit) {
    val overlayFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { overlayFocus.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .focusRequester(overlayFocus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .testTag("editor_shortcut_help_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 380.dp, max = 580.dp)
                .fillMaxWidth(0.84f)
                .heightIn(max = 580.dp)
                .clip(EditorDimens.RadiusOverlay)
                .background(EditorColors.OverlaySurface)
                .border(0.8.dp, EditorColors.Divider, EditorDimens.RadiusOverlay)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("工作台快捷键速查"),
                        color = EditorColors.TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = tr("光标位于搜索框或数字输入框时，单键自动让行文字输入"),
                        color = EditorColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                EditorFlatButton(
                    onClick = onDismiss,
                    background = Color.Transparent,
                    hoverBackground = EditorColors.Hover,
                    contentColor = EditorColors.TextSecondary,
                    height = 28.dp,
                    horizontalPadding = 8.dp,
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("关闭 (Esc)"), fontSize = 12.sp)
                }
            }

            HorizontalDivider(color = EditorColors.Divider, thickness = 0.7.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ShortcutHelpGroup(
                        title = tr("播放与导航"),
                        entries = listOf(
                            "Space" to tr("播放 / 暂停预览"),
                            "J / K / L" to tr("倒放减速 / 暂停 / 最高 8× 倍速"),
                            "K + J / L" to tr("0.5× 慢速倒放 / 慢放"),
                            "← / →" to tr("原生逐帧微调"),
                            "Shift + ← / →" to tr("大步快退 / 快进（±1s）"),
                            "[ / ] / ↑ / ↓" to tr("跳到上一 / 下一接缝"),
                            "Home / End" to tr("跳到开头 / 末尾"),
                        ),
                    )
                    ShortcutHelpGroup(
                        title = tr("标记与视图"),
                        entries = listOf(
                            "I / O" to tr("设导出入点 / 出点"),
                            "Shift + M" to tr("在播放头添加标记"),
                            "Alt + X" to tr("清除入出点标记"),
                            "N" to tr("切换时间线磁吸"),
                            "Ctrl + = / - / 0" to tr("放大 / 缩小 / 全片适配"),
                        ),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ShortcutHelpGroup(
                        title = tr("剪辑与片段"),
                        entries = listOf(
                            "S / Ctrl + B" to tr("在播放头处分割"),
                            "Q / W" to tr("裁剪至播放头左 / 右侧"),
                            "V / M" to tr("隐藏/启用 · 静音/恢复"),
                            "Ctrl + D" to tr("复制选中片段"),
                            "Ctrl + C / Ctrl + V" to tr("复制 / 粘贴到播放头"),
                            "Ctrl + G / Ctrl + Shift + G" to tr("打包 / 解包复合片段"),
                            "Ctrl + A" to tr("全选时间线片段"),
                            "Delete / Backspace" to tr("删除选中片段"),
                        ),
                    )
                    ShortcutHelpGroup(
                        title = tr("草稿与帮助"),
                        entries = listOf(
                            "Ctrl + Z / Ctrl + Y" to tr("撤销 / 重做（含字幕/口播）"),
                            "Ctrl + S" to tr("立即保存草稿"),
                            "?" to tr("打开或关闭快捷键速查"),
                            "Esc" to tr("逐级退阶浮层/多选/标记或返回"),
                        ),
                    )
                }
            }
        }
    }
}

private val EXPORT_SEG_PROBLEM_REGEX = Regex("""^第 (\d+) 段：(.+)$""")
private val EXPORT_USING_ENC_REGEX = Regex("""^使用 (.+) 编码导出$""")
private val EXPORT_FALLBACK_ENC_REGEX = Regex("""^(.+) 不可用，切换 (.+) 重试$""")
private val EXPORT_TIMEOUT_REGEX = Regex("""^导出超时：任务运行超过 (\d+) 分钟$""")
private val EXPORT_DONE_NOTES_REGEX = Regex("""^已完成（(.+)）$""")

private fun localizeEditorExportMessage(language: AppLanguage, raw: String): String {
    if (raw.isBlank() || language == AppLanguage.ZH_CN) return raw
    EXPORT_SEG_PROBLEM_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "第 {0} 段：{1}",
            m.groupValues[1],
            I18nCatalog.tr(language, m.groupValues[2]),
        )
    }
    EXPORT_USING_ENC_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "使用 {0} 编码导出", m.groupValues[1])
    }
    EXPORT_FALLBACK_ENC_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(
            language,
            "{0} 不可用，切换 {1} 重试",
            I18nCatalog.tr(language, m.groupValues[1]),
            m.groupValues[2],
        )
    }
    EXPORT_TIMEOUT_REGEX.matchEntire(raw)?.let { m ->
        return I18nCatalog.format(language, "导出超时：任务运行超过 {0} 分钟", m.groupValues[1])
    }
    EXPORT_DONE_NOTES_REGEX.matchEntire(raw)?.let { m ->
        val translatedNotes = m.groupValues[1].split("；").joinToString(" · ") { part ->
            localizeEditorExportMessage(language, part.trim())
        }
        return I18nCatalog.format(language, "已完成（{0}）", translatedNotes)
    }
    return I18nCatalog.tr(language, raw)
}

@Composable
private fun ShortcutHelpGroup(
    title: String,
    entries: List<Pair<String, String>>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            color = EditorColors.Accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        entries.forEach { (keys, desc) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = desc,
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Text(
                    text = keys,
                    color = EditorColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumberStyle,
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.Raised)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

// ── 从 stage lambda 抽出的纯项目编辑函数，避免 Compose 单方法突破 JVM 65,535 字节上限 ──

private fun updateStillDurationInProject(project: ClipProject, segId: String, millis: Long): ClipProject {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Still ?: return project
    val list = project.segments.toMutableList()
    list[idx] = resizeSegment(target, TrimEdge.RIGHT, millis - target.durationMillis)
    return project.copy(segments = list)
}

private fun trimVideoInProject(
    project: ClipProject,
    segId: String,
    edge: TrimEdge,
    sourceDeltaMs: Long,
    sourceMaxDurations: Map<ClipSource, Long>,
): ClipProject {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Video ?: return project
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
    if (nextRange == target.range) return project
    val list = project.segments.toMutableList()
    list[idx] = target.copy(range = nextRange)
    return project.copy(segments = list)
}

private fun resetVideoTrimInProject(
    project: ClipProject,
    segId: String,
    sourceMaxDurations: Map<ClipSource, Long>,
): ClipProject {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Video ?: return project
    val maxOut = sourceMaxDurations[target.source] ?: return project
    val fullRange = ClipRange(0L, maxOut)
    if (target.range == fullRange) return project
    val list = project.segments.toMutableList()
    list[idx] = target.copy(range = fullRange)
    return project.copy(segments = list)
}

private fun updateVideoAudioInProject(project: ClipProject, segId: String, cleanVol: Float, muted: Boolean): ClipProject {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Video ?: return project
    val list = project.segments.toMutableList()
    list[idx] = target.copy(volume = cleanVol, muted = muted)
    return project.copy(segments = list)
}

private fun updateVideoAudioSpeedInProject(
    project: ClipProject,
    segId: String,
    cleanVol: Float,
    muted: Boolean,
    cleanSpeed: Float,
): ClipProject {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Video ?: return project
    if (target.volume == cleanVol && target.muted == muted && target.speed == cleanSpeed) return project
    val list = project.segments.toMutableList()
    list[idx] = target.copy(volume = cleanVol, muted = muted, speed = cleanSpeed)
    return if (target.speed != cleanSpeed) {
        remapConnectedClipsForProject(project, list, MainEditKind.SPEED_SCALE)
    } else {
        project.copy(segments = list)
    }
}

private fun updateVideoFadesInProject(
    project: ClipProject,
    segId: String,
    vIn: Long,
    vOut: Long,
    aIn: Long,
    aOut: Long,
): ClipProject {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Video ?: return project
    val (svIn, svOut) = sanitizeFadePair(vIn, vOut, target.durationMillis)
    val (saIn, saOut) = sanitizeFadePair(aIn, aOut, target.durationMillis)
    if (target.fadeInMillis == svIn && target.fadeOutMillis == svOut &&
        target.audioFadeInMillis == saIn && target.audioFadeOutMillis == saOut
    ) return project
    val list = project.segments.toMutableList()
    list[idx] = target.copy(
        fadeInMillis = svIn,
        fadeOutMillis = svOut,
        audioFadeInMillis = saIn,
        audioFadeOutMillis = saOut,
    )
    return project.copy(segments = list)
}

private fun selectedAudioTitleOf(
    audioSegments: List<ClipAudioSegment>,
    materials: List<MaterialItem>,
    selectedAudioId: String?,
): String {
    val seg = audioSegments.firstOrNull { it.id == selectedAudioId } ?: return ""
    return materials.firstOrNull { it.source == seg.source }?.title
        ?: seg.source.ref.substringAfterLast('/')
}

private fun updateAudioVolumeMuteInProject(project: ClipProject, audioId: String, vol: Float, muted: Boolean): ClipProject {
    val cleanVol = sanitizeVolume(vol)
    return project.copy(
        audioSegments = project.audioSegments.map {
            if (it.id == audioId) it.copy(volume = cleanVol, muted = muted) else it
        },
    )
}

private fun updateAudioFadesInProject(project: ClipProject, audioId: String, fIn: Long, fOut: Long): ClipProject =
    project.copy(
        audioSegments = project.audioSegments.map {
            if (it.id == audioId) {
                val (sIn, sOut) = sanitizeFadePair(fIn, fOut, it.durationMillis)
                it.copy(fadeInMillis = sIn, fadeOutMillis = sOut)
            } else it
        },
    )

private fun updateAudioStartInProject(project: ClipProject, audioId: String, startMs: Long): ClipProject =
    project.copy(
        audioSegments = project.audioSegments.map {
            if (it.id == audioId) it.copy(startAtMillis = startMs.coerceAtLeast(0L)) else it
        },
    )

private fun updateAudioDisabledInProject(project: ClipProject, audioId: String, disabled: Boolean): ClipProject =
    project.copy(
        audioSegments = project.audioSegments.map {
            if (it.id == audioId) it.copy(disabled = disabled) else it
        },
    )

private fun updateSegmentTransformInProject(project: ClipProject, segId: String, t: ClipTransformSettings): ClipProject {
    val clean = sanitizeClipTransform(t)
    return project.copy(
        segments = project.segments.map { s ->
            if (s.id != segId) s
            else when (s) {
                is ClipSegment.Video -> s.copy(transform = clean)
                is ClipSegment.Still -> s.copy(transform = clean)
            }
        },
    )
}

private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

private fun updateSegmentColorAdjustInProject(project: ClipProject, segId: String, c: ClipColorAdjust): ClipProject {
    val clean = sanitizeClipColorAdjust(c)
    return project.copy(
        segments = project.segments.map { s ->
            if (s.id != segId) s
            else when (s) {
                is ClipSegment.Video -> s.copy(colorAdjust = clean)
                is ClipSegment.Still -> s.copy(colorAdjust = clean)
            }
        },
    )
}

private fun updateSegmentTransitionInProject(project: ClipProject, segId: String, tr: ClipTransition?): ClipProject {
    val clean = sanitizeClipTransition(tr)
    return project.copy(
        segments = project.segments.map { s ->
            if (s.id != segId) s
            else when (s) {
                is ClipSegment.Video -> s.copy(transitionOut = clean)
                is ClipSegment.Still -> s.copy(transitionOut = clean)
            }
        },
    )
}

private fun findSelectedSeamIndex(segments: List<ClipSegment>, fromSegId: String?): Int? =
    fromSegId?.let { id -> segments.indexOfFirst { it.id == id }.takeIf { it in 0 until (segments.size - 1) } }

private interface ClipEditorInspectorHost {
    fun onJumpTo()
    fun onDelete()
    fun onTextEditingChange(editing: Boolean)
    fun onStillDurationChangeById(segId: String, millis: Long)
    fun onVideoTrimById(segId: String, edge: TrimEdge, sourceDeltaMs: Long)
    fun onVideoResetTrimById(segId: String)
    fun onVideoAudioPreviewById(segId: String, volume: Float, muted: Boolean)
    fun onVideoAudioSpeedChangeById(segId: String, volume: Float, muted: Boolean, speed: Float)
    fun onSplit()
    fun onMoveLeft()
    fun onMoveRight()
    fun onTrimLeftToPlayhead()
    fun onTrimRightToPlayhead()
    fun onFreezeFrame()
    fun onToggleReverseById(segId: String)
    fun onToggleDisabledById(segId: String)
    fun onRecognizeSegmentSubtitles(segId: String, force: Boolean)
    fun onSelectTab(tab: InspectorTab)
    fun onSubtitleStyleChange(style: SubtitleStyleConfig)
    fun onSaveSubtitleStyle()
    fun onResetSubtitleStyle()
    fun onExportOptionsChange(options: ClipExportOptions)
    fun onExportClick()
    fun onClearExportRange()
    fun onOpenDanmakuSettings()
    fun onStartChatAdjust()
    fun onStartSuperChatAdjust()
    fun onBatchMute()
    fun onBatchDisable()
    fun onBatchDuplicate()
    fun onBatchDelete()
    fun onClearMultiSelect()
    fun onCollapse()
    fun onSubtitleFieldTextEditingChange(key: String, focused: Boolean)
    fun onSubtitleTextEditSessionStart(id: String)
    fun onRealignSubtitles()
    fun onSelectSubtitle(id: String)
    fun onSeekToMillis(ms: Long)
    fun onAddSubtitleAtPlayhead()
    fun onUpdateSubtitleText(id: String, src: String, trText: String)
    fun onUpdateSubtitleTiming(id: String, s: Long, e: Long)
    fun onSplitSubtitleAtPlayhead(id: String)
    fun onMergeNextSubtitle(id: String)
    fun onDeleteSubtitle(id: String)
    fun onShiftAllSubtitles(delta: Long)
    fun onImportSrt()
    fun onExportSrt()
    fun onVideoFadesChangeById(segId: String, vIn: Long, vOut: Long, aIn: Long, aOut: Long)
    fun onAudioVolumeMuteChange(audioId: String, vol: Float, muted: Boolean)
    fun onAudioFadesChange(audioId: String, fIn: Long, fOut: Long)
    fun onAudioStartChange(audioId: String, startMs: Long)
    fun onAudioDisabledChange(audioId: String, disabled: Boolean)
    fun onJumpToAudio(audioId: String)
    fun onDeleteAudio(audioId: String)
    fun onCanvasSettingsChange(nextSettings: ClipCanvasSettings)
    fun onSegmentTransformPreview(segId: String, t: ClipTransformSettings)
    fun onSegmentTransformCommit(segId: String, t: ClipTransformSettings)
    fun onSegmentTransformPreviewCancel(segId: String)
    fun onSegmentColorAdjustPreview(segId: String, c: ClipColorAdjust)
    fun onSegmentColorAdjustCommit(segId: String, c: ClipColorAdjust)
    fun onSegmentColorAdjustPreviewCancel(segId: String)
    fun onSelectTransition(seamIdx: Int)
    fun onClearSelectedTransition()
    fun onTransitionChange(segId: String, tr: ClipTransition?)
    fun onUpdateTextOverlay(overlay: ClipTextOverlay)
    fun onDeleteTextOverlay(id: String)
    fun onUpdatePipOverlay(overlay: ClipPipOverlay)
    fun onDeletePipOverlay(id: String)
    fun onAddTextOverlay()
    fun onAddMarker()
    fun onJumpToMarker(atMillis: Long)
    fun onDeleteMarker(id: String)
    fun onDetachAudioById(segId: String)
    fun onPackCompoundClip()
    fun onToggleCompoundCollapsed(compoundId: String)
    fun onUnpackCompoundClip(compoundId: String)
    fun onUnpackSelectedCompoundClip()
    fun onSegmentKeyframesChangeById(segId: String, keyframes: ClipKeyframes)
    fun onVideoSpeedCurveChangeById(segId: String, speedCurve: ClipSpeedCurve?)
    fun onVideoAudioEnhanceChangeById(segId: String, enhance: ClipAudioEnhance)
    fun onAudioEnhanceChange(audioId: String, enhance: ClipAudioEnhance)
    fun onAudioDuckingChange(audioId: String, ducking: ClipAudioDucking)
    fun onAudioKeyframesChange(audioId: String, keyframes: ClipKeyframes)
    fun onImportCubeLutById(segId: String)
    fun onMarqueeSelect(ids: Set<String>, additive: Boolean)
    fun onMoveSegmentGroup(ids: Set<String>, targetIndex: Int)
    fun onSplitAudioAtMillis(audioId: String, timelineMs: Long)
    fun onAddBuiltInSfx(item: BuiltInSfxItem)
}

@Composable
private fun ClipEditorInspectorPane(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    materialLabel: String?,
    canResetTrim: Boolean,
    canSplit: Boolean,
    canTrimLeft: Boolean,
    canTrimRight: Boolean,
    subtitleRecognizing: Boolean,
    selectedSegmentHasSubtitles: Boolean,
    activeTab: InspectorTab,
    subtitleStyle: SubtitleStyleConfig,
    subtitleCues: List<SubtitleCue>,
    subtitleStyleDirty: Boolean,
    exportOptions: ClipExportOptions,
    canExport: Boolean,
    globalHardwareAcceleration: String?,
    exportMarkedRangeOnly: Boolean,
    exportMarkInMs: Long?,
    exportMarkOutMs: Long?,
    showSubtitlesPreview: Boolean,
    subtitlesStale: Boolean,
    danmakuStyle: DanmakuStyleConfig,
    danmakuFilter: DanmakuFilterConfig,
    chatAdjusting: Boolean,
    superChatAdjusting: Boolean,
    selectedCount: Int,
    hasSelectedVideo: Boolean,
    subtitleItems: List<EditorSubtitleItem>,
    selectedSubtitleId: String?,
    readPlayheadMs: () -> Long,
    selectedAudioSegment: ClipAudioSegment?,
    selectedAudioTitle: String,
    canvasSettings: ClipCanvasSettings,
    baseCanvasWidth: Int,
    baseCanvasHeight: Int,
    baseCanvasFps: Double,
    selectedTransitionIndex: Int?,
    textOverlays: List<ClipTextOverlay>,
    pipOverlays: List<ClipPipOverlay>,
    markers: List<ClipMarker>,
    selectedTextOverlayId: String?,
    selectedPipOverlayId: String?,
    selectedPipTitle: String,
    compoundClips: List<ClipCompoundClip> = emptyList(),
    host: ClipEditorInspectorHost,
    modifier: Modifier = Modifier,
) {
    InspectorPanel(
        segments = segments,
        selectedIndex = selectedIndex,
        materialLabel = materialLabel,
        onJumpTo = host::onJumpTo,
        onDelete = host::onDelete,
        onTextEditingChange = host::onTextEditingChange,
        onStillDurationChangeById = host::onStillDurationChangeById,
        onVideoTrimById = host::onVideoTrimById,
        onVideoResetTrimById = host::onVideoResetTrimById,
        onVideoAudioPreviewById = host::onVideoAudioPreviewById,
        onVideoAudioSpeedChangeById = host::onVideoAudioSpeedChangeById,
        canResetTrim = canResetTrim,
        canSplit = canSplit,
        onSplit = host::onSplit,
        onMoveLeft = host::onMoveLeft,
        onMoveRight = host::onMoveRight,
        onTrimLeftToPlayhead = host::onTrimLeftToPlayhead,
        onTrimRightToPlayhead = host::onTrimRightToPlayhead,
        onFreezeFrame = host::onFreezeFrame,
        onToggleReverseById = host::onToggleReverseById,
        onToggleDisabledById = host::onToggleDisabledById,
        canTrimLeft = canTrimLeft,
        canTrimRight = canTrimRight,
        subtitleRecognizing = subtitleRecognizing,
        selectedSegmentHasSubtitles = selectedSegmentHasSubtitles,
        onRecognizeSegmentSubtitles = host::onRecognizeSegmentSubtitles,
        activeTab = activeTab,
        onSelectTab = host::onSelectTab,
        subtitleStyle = subtitleStyle,
        subtitleCues = subtitleCues,
        subtitleStyleDirty = subtitleStyleDirty,
        onSubtitleStyleChange = host::onSubtitleStyleChange,
        onSaveSubtitleStyle = host::onSaveSubtitleStyle,
        onResetSubtitleStyle = host::onResetSubtitleStyle,
        exportOptions = exportOptions,
        onExportOptionsChange = host::onExportOptionsChange,
        onExportClick = host::onExportClick,
        canExport = canExport,
        globalHardwareAcceleration = globalHardwareAcceleration,
        exportMarkedRangeOnly = exportMarkedRangeOnly,
        exportMarkInMs = exportMarkInMs,
        exportMarkOutMs = exportMarkOutMs,
        onClearExportRange = host::onClearExportRange,
        showSubtitlesPreview = showSubtitlesPreview,
        subtitlesStale = subtitlesStale,
        danmakuStyle = danmakuStyle,
        danmakuFilter = danmakuFilter,
        onOpenDanmakuSettings = host::onOpenDanmakuSettings,
        chatAdjusting = chatAdjusting,
        onStartChatAdjust = host::onStartChatAdjust,
        superChatAdjusting = superChatAdjusting,
        onStartSuperChatAdjust = host::onStartSuperChatAdjust,
        selectedCount = selectedCount,
        onBatchMute = host::onBatchMute.takeIf { hasSelectedVideo },
        onBatchDisable = host::onBatchDisable,
        onBatchDuplicate = host::onBatchDuplicate,
        onBatchDelete = host::onBatchDelete,
        onClearMultiSelect = host::onClearMultiSelect,
        onCollapse = host::onCollapse,
        subtitleItems = subtitleItems,
        selectedSubtitleId = selectedSubtitleId,
        readPlayheadMs = readPlayheadMs,
        onSubtitleFieldTextEditingChange = host::onSubtitleFieldTextEditingChange,
        onSubtitleTextEditSessionStart = host::onSubtitleTextEditSessionStart,
        onRealignSubtitles = host::onRealignSubtitles,
        onSelectSubtitle = host::onSelectSubtitle,
        onSeekToMillis = host::onSeekToMillis,
        onAddSubtitleAtPlayhead = host::onAddSubtitleAtPlayhead,
        onUpdateSubtitleText = host::onUpdateSubtitleText,
        onUpdateSubtitleTiming = host::onUpdateSubtitleTiming,
        onSplitSubtitleAtPlayhead = host::onSplitSubtitleAtPlayhead,
        onMergeNextSubtitle = host::onMergeNextSubtitle,
        onDeleteSubtitle = host::onDeleteSubtitle,
        onShiftAllSubtitles = host::onShiftAllSubtitles,
        onImportSrt = host::onImportSrt,
        onExportSrt = host::onExportSrt,
        onVideoFadesChangeById = host::onVideoFadesChangeById,
        selectedAudioSegment = selectedAudioSegment,
        selectedAudioTitle = selectedAudioTitle,
        onAudioVolumeMuteChange = host::onAudioVolumeMuteChange,
        onAudioFadesChange = host::onAudioFadesChange,
        onAudioStartChange = host::onAudioStartChange,
        onAudioDisabledChange = host::onAudioDisabledChange,
        onJumpToAudio = host::onJumpToAudio,
        onDeleteAudio = host::onDeleteAudio,
        canvasSettings = canvasSettings,
        onCanvasSettingsChange = host::onCanvasSettingsChange,
        baseCanvasWidth = baseCanvasWidth,
        baseCanvasHeight = baseCanvasHeight,
        baseCanvasFps = baseCanvasFps,
        onSegmentTransformPreview = host::onSegmentTransformPreview,
        onSegmentTransformCommit = host::onSegmentTransformCommit,
        onSegmentTransformPreviewCancel = host::onSegmentTransformPreviewCancel,
        onSegmentColorAdjustPreview = host::onSegmentColorAdjustPreview,
        onSegmentColorAdjustCommit = host::onSegmentColorAdjustCommit,
        onSegmentColorAdjustPreviewCancel = host::onSegmentColorAdjustPreviewCancel,
        selectedTransitionIndex = selectedTransitionIndex,
        onSelectTransition = host::onSelectTransition,
        onClearSelectedTransition = host::onClearSelectedTransition,
        onTransitionChange = host::onTransitionChange,
        textOverlays = textOverlays,
        pipOverlays = pipOverlays,
        markers = markers,
        selectedTextOverlayId = selectedTextOverlayId,
        selectedPipOverlayId = selectedPipOverlayId,
        selectedPipTitle = selectedPipTitle,
        onUpdateTextOverlay = host::onUpdateTextOverlay,
        onDeleteTextOverlay = host::onDeleteTextOverlay,
        onUpdatePipOverlay = host::onUpdatePipOverlay,
        onDeletePipOverlay = host::onDeletePipOverlay,
        onAddTextOverlay = host::onAddTextOverlay,
        onAddMarker = host::onAddMarker,
        onJumpToMarker = host::onJumpToMarker,
        onDeleteMarker = host::onDeleteMarker,
        onDetachAudioById = host::onDetachAudioById,
        compoundClips = compoundClips,
        onPackCompoundClip = host::onPackCompoundClip,
        onToggleCompoundCollapsed = host::onToggleCompoundCollapsed,
        onUnpackCompoundClip = host::onUnpackCompoundClip,
        onSegmentKeyframesChangeById = host::onSegmentKeyframesChangeById,
        onVideoSpeedCurveChangeById = host::onVideoSpeedCurveChangeById,
        onVideoAudioEnhanceChangeById = host::onVideoAudioEnhanceChangeById,
        onAudioEnhanceChange = host::onAudioEnhanceChange,
        onAudioDuckingChange = host::onAudioDuckingChange,
        onAudioKeyframesChange = host::onAudioKeyframesChange,
        onImportCubeLutById = host::onImportCubeLutById,
        modifier = modifier,
    )
}

private fun selectedPipTitleOf(
    pipOverlays: List<ClipPipOverlay>,
    materials: List<MaterialItem>,
    selectedPipId: String?,
): String {
    val pip = pipOverlays.firstOrNull { it.id == selectedPipId } ?: return ""
    return materials.firstOrNull { it.source == pip.source }?.title
        ?: pip.source.ref.substringAfterLast('/')
}

private fun cloneSegmentsWithFreshIds(list: List<ClipSegment>): List<ClipSegment> =
    list.map { seg ->
        val newId = java.util.UUID.randomUUID().toString()
        when (seg) {
            is ClipSegment.Video -> seg.copy(id = newId)
            is ClipSegment.Still -> seg.copy(id = newId)
        }
    }

private data class SlicedAuxiliaryTracks(
    val audioSegments: List<ClipAudioSegment>,
    val textOverlays: List<ClipTextOverlay>,
    val pipOverlays: List<ClipPipOverlay>,
    val markers: List<ClipMarker>,
)

private fun sliceAuxiliaryTracksForRange(
    project: ClipProject,
    rangeStart: Long,
    rangeEnd: Long,
): SlicedAuxiliaryTracks {
    val slicedAudio = project.audioSegments.mapNotNull { seg ->
        val segStart = seg.startAtMillis
        val segEnd = segStart + seg.durationMillis
        val ovStart = maxOf(segStart, rangeStart)
        val ovEnd = minOf(segEnd, rangeEnd)
        if (ovEnd <= ovStart) return@mapNotNull null
        val cutHead = ovStart - segStart
        val cutTail = segEnd - ovEnd
        val newIn = seg.inMillis + cutHead
        val newOut = seg.outMillis - cutTail
        val (fIn, fOut) = sanitizeFadePair(
            if (cutHead == 0L) seg.fadeInMillis else 0L,
            if (cutTail == 0L) seg.fadeOutMillis else 0L,
            newOut - newIn,
        )
        seg.copy(
            range = ClipRange(newIn, newOut),
            startAtMillis = ovStart - rangeStart,
            fadeInMillis = fIn,
            fadeOutMillis = fOut,
            keyframes = seg.keyframes.trimRange(cutHead, (newOut - newIn).coerceAtLeast(0L)),
        )
    }
    val slicedText = project.textOverlays.mapNotNull { t ->
        val ovStart = maxOf(t.startAtMillis, rangeStart)
        val ovEnd = minOf(t.endAtMillis, rangeEnd)
        if (ovEnd <= ovStart) null
        else sanitizeClipTextOverlay(
            t.copy(
                startAtMillis = ovStart - rangeStart,
                durationMillis = ovEnd - ovStart,
                keyframes = t.keyframes.trimRange(ovStart - t.startAtMillis, ovEnd - ovStart),
            ),
        )
    }
    val slicedPip = project.pipOverlays.mapNotNull { p ->
        val ovStart = maxOf(p.startAtMillis, rangeStart)
        val ovEnd = minOf(p.endAtMillis, rangeEnd)
        if (ovEnd <= ovStart) null
        else sanitizeClipPipOverlay(
            p.copy(
                startAtMillis = ovStart - rangeStart,
                durationMillis = ovEnd - ovStart,
                keyframes = p.keyframes.trimRange(ovStart - p.startAtMillis, ovEnd - ovStart),
            ),
        )
    }
    val slicedMarkers = project.markers.mapNotNull { m ->
        if (m.atMillis !in rangeStart..rangeEnd) null
        else sanitizeClipMarker(m.copy(atMillis = m.atMillis - rangeStart))
    }.sortedBy { it.atMillis }
    return SlicedAuxiliaryTracks(slicedAudio, slicedText, slicedPip, slicedMarkers)
}

private fun detachVideoAudioInProject(project: ClipProject, segId: String): Pair<ClipProject, String?> {
    val idx = project.segments.indexOfFirst { it.id == segId }
    val target = project.segments.getOrNull(idx) as? ClipSegment.Video ?: return project to null
    val startAt = clipOffsetOf(project.segments, idx)
    val volPoints = target.keyframes.points(KeyframeProperty.VOLUME)
    val detachedKeyframes = if (volPoints.isNotEmpty()) {
        ClipKeyframes(mapOf(KeyframeProperty.VOLUME to volPoints))
    } else {
        ClipKeyframes.EMPTY
    }
    val audio = sanitizeClipAudioSegment(
        ClipAudioSegment(
            id = java.util.UUID.randomUUID().toString(),
            source = target.source,
            range = target.range,
            startAtMillis = startAt,
            volume = target.volume,
            muted = false,
            fadeInMillis = target.audioFadeInMillis,
            fadeOutMillis = target.audioFadeOutMillis,
            disabled = false,
            audioEnhance = target.audioEnhance,
            keyframes = detachedKeyframes,
        ),
    ) ?: return project to null
    val nextSegs = project.segments.toMutableList()
    nextSegs[idx] = target.copy(muted = true)
    return project.copy(segments = nextSegs, audioSegments = project.audioSegments + audio) to audio.id
}

/**
 * 稳定引用的 Inspector 宿主代理：跨重组保持对象身份不变，避免每次状态更新都迫使 3959 行 InspectorPanel 无法 skip。
 */
private class StableInspectorHost : ClipEditorInspectorHost {
    @Volatile
    lateinit var current: ClipEditorInspectorHost

    override fun onJumpTo() = current.onJumpTo()
    override fun onDelete() = current.onDelete()
    override fun onTextEditingChange(editing: Boolean) = current.onTextEditingChange(editing)
    override fun onStillDurationChangeById(segId: String, millis: Long) = current.onStillDurationChangeById(segId, millis)
    override fun onVideoTrimById(segId: String, edge: TrimEdge, sourceDeltaMs: Long) = current.onVideoTrimById(segId, edge, sourceDeltaMs)
    override fun onVideoResetTrimById(segId: String) = current.onVideoResetTrimById(segId)
    override fun onVideoAudioPreviewById(segId: String, volume: Float, muted: Boolean) = current.onVideoAudioPreviewById(segId, volume, muted)
    override fun onVideoAudioSpeedChangeById(segId: String, volume: Float, muted: Boolean, speed: Float) = current.onVideoAudioSpeedChangeById(segId, volume, muted, speed)
    override fun onSplit() = current.onSplit()
    override fun onMoveLeft() = current.onMoveLeft()
    override fun onMoveRight() = current.onMoveRight()
    override fun onTrimLeftToPlayhead() = current.onTrimLeftToPlayhead()
    override fun onTrimRightToPlayhead() = current.onTrimRightToPlayhead()
    override fun onFreezeFrame() = current.onFreezeFrame()
    override fun onToggleReverseById(segId: String) = current.onToggleReverseById(segId)
    override fun onToggleDisabledById(segId: String) = current.onToggleDisabledById(segId)
    override fun onRecognizeSegmentSubtitles(segId: String, force: Boolean) = current.onRecognizeSegmentSubtitles(segId, force)
    override fun onSelectTab(tab: InspectorTab) = current.onSelectTab(tab)
    override fun onSubtitleStyleChange(style: SubtitleStyleConfig) = current.onSubtitleStyleChange(style)
    override fun onSaveSubtitleStyle() = current.onSaveSubtitleStyle()
    override fun onResetSubtitleStyle() = current.onResetSubtitleStyle()
    override fun onExportOptionsChange(options: ClipExportOptions) = current.onExportOptionsChange(options)
    override fun onExportClick() = current.onExportClick()
    override fun onClearExportRange() = current.onClearExportRange()
    override fun onOpenDanmakuSettings() = current.onOpenDanmakuSettings()
    override fun onStartChatAdjust() = current.onStartChatAdjust()
    override fun onStartSuperChatAdjust() = current.onStartSuperChatAdjust()
    override fun onBatchMute() = current.onBatchMute()
    override fun onBatchDisable() = current.onBatchDisable()
    override fun onBatchDuplicate() = current.onBatchDuplicate()
    override fun onBatchDelete() = current.onBatchDelete()
    override fun onClearMultiSelect() = current.onClearMultiSelect()
    override fun onCollapse() = current.onCollapse()
    override fun onSubtitleFieldTextEditingChange(key: String, focused: Boolean) = current.onSubtitleFieldTextEditingChange(key, focused)
    override fun onSubtitleTextEditSessionStart(id: String) = current.onSubtitleTextEditSessionStart(id)
    override fun onRealignSubtitles() = current.onRealignSubtitles()
    override fun onSelectSubtitle(id: String) = current.onSelectSubtitle(id)
    override fun onSeekToMillis(ms: Long) = current.onSeekToMillis(ms)
    override fun onAddSubtitleAtPlayhead() = current.onAddSubtitleAtPlayhead()
    override fun onUpdateSubtitleText(id: String, src: String, trText: String) = current.onUpdateSubtitleText(id, src, trText)
    override fun onUpdateSubtitleTiming(id: String, s: Long, e: Long) = current.onUpdateSubtitleTiming(id, s, e)
    override fun onSplitSubtitleAtPlayhead(id: String) = current.onSplitSubtitleAtPlayhead(id)
    override fun onMergeNextSubtitle(id: String) = current.onMergeNextSubtitle(id)
    override fun onDeleteSubtitle(id: String) = current.onDeleteSubtitle(id)
    override fun onShiftAllSubtitles(delta: Long) = current.onShiftAllSubtitles(delta)
    override fun onImportSrt() = current.onImportSrt()
    override fun onExportSrt() = current.onExportSrt()
    override fun onVideoFadesChangeById(segId: String, vIn: Long, vOut: Long, aIn: Long, aOut: Long) = current.onVideoFadesChangeById(segId, vIn, vOut, aIn, aOut)
    override fun onAudioVolumeMuteChange(audioId: String, vol: Float, muted: Boolean) = current.onAudioVolumeMuteChange(audioId, vol, muted)
    override fun onAudioFadesChange(audioId: String, fIn: Long, fOut: Long) = current.onAudioFadesChange(audioId, fIn, fOut)
    override fun onAudioStartChange(audioId: String, startMs: Long) = current.onAudioStartChange(audioId, startMs)
    override fun onAudioDisabledChange(audioId: String, disabled: Boolean) = current.onAudioDisabledChange(audioId, disabled)
    override fun onJumpToAudio(audioId: String) = current.onJumpToAudio(audioId)
    override fun onDeleteAudio(audioId: String) = current.onDeleteAudio(audioId)
    override fun onCanvasSettingsChange(nextSettings: ClipCanvasSettings) = current.onCanvasSettingsChange(nextSettings)
    override fun onSegmentTransformPreview(segId: String, t: ClipTransformSettings) = current.onSegmentTransformPreview(segId, t)
    override fun onSegmentTransformCommit(segId: String, t: ClipTransformSettings) = current.onSegmentTransformCommit(segId, t)
    override fun onSegmentTransformPreviewCancel(segId: String) = current.onSegmentTransformPreviewCancel(segId)
    override fun onSegmentColorAdjustPreview(segId: String, c: ClipColorAdjust) = current.onSegmentColorAdjustPreview(segId, c)
    override fun onSegmentColorAdjustCommit(segId: String, c: ClipColorAdjust) = current.onSegmentColorAdjustCommit(segId, c)
    override fun onSegmentColorAdjustPreviewCancel(segId: String) = current.onSegmentColorAdjustPreviewCancel(segId)
    override fun onSelectTransition(seamIdx: Int) = current.onSelectTransition(seamIdx)
    override fun onClearSelectedTransition() = current.onClearSelectedTransition()
    override fun onTransitionChange(segId: String, tr: ClipTransition?) = current.onTransitionChange(segId, tr)
    override fun onUpdateTextOverlay(overlay: ClipTextOverlay) = current.onUpdateTextOverlay(overlay)
    override fun onDeleteTextOverlay(id: String) = current.onDeleteTextOverlay(id)
    override fun onUpdatePipOverlay(overlay: ClipPipOverlay) = current.onUpdatePipOverlay(overlay)
    override fun onDeletePipOverlay(id: String) = current.onDeletePipOverlay(id)
    override fun onAddTextOverlay() = current.onAddTextOverlay()
    override fun onAddMarker() = current.onAddMarker()
    override fun onJumpToMarker(atMillis: Long) = current.onJumpToMarker(atMillis)
    override fun onDeleteMarker(id: String) = current.onDeleteMarker(id)
    override fun onDetachAudioById(segId: String) = current.onDetachAudioById(segId)
    override fun onPackCompoundClip() = current.onPackCompoundClip()
    override fun onToggleCompoundCollapsed(compoundId: String) = current.onToggleCompoundCollapsed(compoundId)
    override fun onUnpackCompoundClip(compoundId: String) = current.onUnpackCompoundClip(compoundId)
    override fun onUnpackSelectedCompoundClip() = current.onUnpackSelectedCompoundClip()
    override fun onSegmentKeyframesChangeById(segId: String, keyframes: ClipKeyframes) = current.onSegmentKeyframesChangeById(segId, keyframes)
    override fun onVideoSpeedCurveChangeById(segId: String, speedCurve: ClipSpeedCurve?) = current.onVideoSpeedCurveChangeById(segId, speedCurve)
    override fun onVideoAudioEnhanceChangeById(segId: String, enhance: ClipAudioEnhance) = current.onVideoAudioEnhanceChangeById(segId, enhance)
    override fun onAudioEnhanceChange(audioId: String, enhance: ClipAudioEnhance) = current.onAudioEnhanceChange(audioId, enhance)
    override fun onAudioDuckingChange(audioId: String, ducking: ClipAudioDucking) = current.onAudioDuckingChange(audioId, ducking)
    override fun onAudioKeyframesChange(audioId: String, keyframes: ClipKeyframes) = current.onAudioKeyframesChange(audioId, keyframes)
    override fun onImportCubeLutById(segId: String) = current.onImportCubeLutById(segId)
    override fun onMarqueeSelect(ids: Set<String>, additive: Boolean) = current.onMarqueeSelect(ids, additive)
    override fun onMoveSegmentGroup(ids: Set<String>, targetIndex: Int) = current.onMoveSegmentGroup(ids, targetIndex)
    override fun onSplitAudioAtMillis(audioId: String, timelineMs: Long) = current.onSplitAudioAtMillis(audioId, timelineMs)
    override fun onAddBuiltInSfx(item: BuiltInSfxItem) = current.onAddBuiltInSfx(item)
}

/**
 * 独立非内联预览栏宿主：彻底把播放头 30fps 派生状态（淡入淡出、转场、当前片段）与滑块草稿覆盖
 * 隔离在预览栏内部，杜绝播放或拖拽调色/变换滑块时牵连左侧素材库与右侧 3959 行属性检视栏全量重组。
 */
@Composable
private fun ClipEditorPreviewPane(
    isDemo: Boolean,
    demoFrameFlow: kotlinx.coroutines.flow.StateFlow<ImageBitmap?>,
    previewPlayer: PreviewPlayer?,
    demoPlayheadFlow: kotlinx.coroutines.flow.StateFlow<Long>,
    effectivePlaying: Boolean,
    segments: List<ClipSegment>,
    previewSlices: List<ExportSlice>,
    selectedSegment: ClipSegment?,
    selectedIndex: Int,
    readPlayheadMs: () -> Long,
    totalDurationMillis: Long,
    canvasSettings: ClipCanvasSettings,
    effectiveBaseCanvas: Triple<Int, Int, Double>,
    hasProbedBaseCanvas: Boolean,
    draftTransformOverrideState: androidx.compose.runtime.State<Pair<String, ClipTransformSettings>?>,
    draftColorAdjustOverrideState: androidx.compose.runtime.State<Pair<String, ClipColorAdjust>?>,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    subtitleCues: List<SubtitleCue>,
    subtitleStyle: SubtitleStyleConfig,
    subtitleAdjusting: Boolean,
    onSubtitlePositionChange: (Float, Int) -> Unit,
    showDanmaku: Boolean,
    showSubtitles: Boolean,
    danmakuItems: List<DanmakuItem>,
    danmakuStyle: DanmakuStyleConfig,
    danmakuFilter: DanmakuFilterConfig,
    danmakuEmoteBitmaps: Map<String, ImageBitmap>,
    danmakuAvatarBitmaps: Map<String, ImageBitmap>,
    shuttleSpeed: Float,
    currentSliceDisabled: Boolean,
    chatAdjusting: Boolean,
    onChatStylePreview: (DanmakuStyleConfig) -> Unit,
    onChatStyleCommit: (DanmakuStyleConfig) -> Unit,
    onChatAdjustReset: () -> Unit,
    onChatAdjustDone: () -> Unit,
    superChatAdjusting: Boolean,
    onSuperChatStylePreview: (DanmakuStyleConfig) -> Unit,
    onSuperChatStyleCommit: (DanmakuStyleConfig) -> Unit,
    onSuperChatAdjustReset: () -> Unit,
    onSuperChatAdjustDone: () -> Unit,
    onStartChatAdjust: () -> Unit,
    onStartSuperChatAdjust: () -> Unit,
    onTransformDragPreview: (String, Float, Float) -> Unit,
    onTransformDragCommit: (String, Float, Float) -> Unit,
    onTransformDragCancel: (String) -> Unit,
    pipOverlays: List<ClipPipOverlay>,
    textOverlays: List<ClipTextOverlay>,
    selectedPipOverlayId: String?,
    selectedTextOverlayId: String?,
    resolveOverlayMaterial: (ClipSource) -> ClipMaterial?,
    onSelectPipOverlay: (String) -> Unit,
    onMovePipOverlayPosition: (String, Float, Float) -> Unit,
    onSelectTextOverlay: (String) -> Unit,
    onMoveTextOverlayPosition: (String, Float, Float) -> Unit,
    resolveLutFile: ((String) -> File?)? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        val hasAnyTransitions = remember(segments) {
            segments.any {
                when (it) {
                    is ClipSegment.Video -> it.transitionOut != null
                    is ClipSegment.Still -> it.transitionOut != null
                }
            }
        }
        val hasAnyFades = remember(previewSlices) {
            previewSlices.any { it.fadeInMillis > 0L || it.fadeOutMillis > 0L }
        }
        val previewVideoFadeAlpha by remember(previewSlices, readPlayheadMs, hasAnyFades) {
            derivedStateOf {
                if (!hasAnyFades) 0f
                else {
                    val ms = readPlayheadMs()
                    val activeSlice = previewSlices.firstOrNull {
                        ms >= it.atMillis && ms < it.atMillis + it.durationMillis
                    } ?: previewSlices.lastOrNull()?.takeIf { ms == it.atMillis + it.durationMillis }
                    computeVideoFadeAlpha(activeSlice, ms)
                }
            }
        }
        val resolvedPreviewCanvas = remember(canvasSettings, effectiveBaseCanvas) {
            resolveCanvasDimensions(
                effectiveBaseCanvas.first,
                effectiveBaseCanvas.second,
                effectiveBaseCanvas.third,
                canvasSettings,
            )
        }
        val activePlayheadSegment by remember(segments, readPlayheadMs) {
            derivedStateOf {
                if (segments.isEmpty()) null
                else {
                    val ms = readPlayheadMs()
                    var cursor = 0L
                    segments.firstOrNull { seg ->
                        val end = cursor + seg.durationMillis
                        val hit = ms >= cursor && ms < end
                        cursor = end
                        hit
                    } ?: segments.lastOrNull()
                }
            }
        }
        val draftTransformOverride = draftTransformOverrideState.value
        val draftColorAdjustOverride = draftColorAdjustOverrideState.value
        val activePlayheadTransform = remember(activePlayheadSegment, draftTransformOverride) {
            val seg = activePlayheadSegment ?: return@remember ClipTransformSettings()
            if (draftTransformOverride != null && draftTransformOverride.first == seg.id) {
                draftTransformOverride.second
            } else {
                when (seg) {
                    is ClipSegment.Video -> seg.transform
                    is ClipSegment.Still -> seg.transform
                }
            }
        }
        val activePlayheadColorAdjust = remember(activePlayheadSegment, draftColorAdjustOverride) {
            val seg = activePlayheadSegment ?: return@remember ClipColorAdjust()
            if (draftColorAdjustOverride != null && draftColorAdjustOverride.first == seg.id) {
                draftColorAdjustOverride.second
            } else {
                when (seg) {
                    is ClipSegment.Video -> seg.colorAdjust
                    is ClipSegment.Still -> seg.colorAdjust
                }
            }
        }
        val activePlayheadTransition by remember(segments, readPlayheadMs, hasAnyTransitions) {
            derivedStateOf {
                if (!hasAnyTransitions) null else resolveActiveTransition(segments, readPlayheadMs())
            }
        }
        PreviewPanel(
            frameFlow = if (isDemo) demoFrameFlow else EmptyPreviewImageFlow,
            skiaFrameFlow = if (isDemo) null else previewPlayer?.frame,
            playing = effectivePlaying,
            label = selectedSegment?.let {
                tr("第 {0} 段 · {1}", selectedIndex + 1, Format.formatDuration(it.durationMillis))
            } ?: tr("加一段素材就能在这里预览"),
            playheadMsProvider = readPlayheadMs,
            totalMs = totalDurationMillis,
            hasContent = if (isDemo) segments.isNotEmpty() else previewSlices.isNotEmpty(),
            onTogglePlay = onTogglePlay,
            onSeek = onSeek,
            onSeekFinished = onSeekFinished,
            subtitleCues = subtitleCues,
            subtitleStyle = subtitleStyle,
            subtitleAdjusting = subtitleAdjusting,
            onSubtitlePositionChange = onSubtitlePositionChange,
            showDanmaku = showDanmaku,
            showSubtitles = showSubtitles,
            danmakuItems = danmakuItems,
            danmakuStyle = danmakuStyle,
            danmakuFilter = danmakuFilter,
            danmakuEmoteBitmaps = danmakuEmoteBitmaps,
            danmakuAvatarBitmaps = danmakuAvatarBitmaps,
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
            onStartChatAdjust = onStartChatAdjust,
            onStartSuperChatAdjust = onStartSuperChatAdjust,
            videoFadeAlpha = previewVideoFadeAlpha,
            canvasWidth = resolvedPreviewCanvas.width,
            canvasHeight = resolvedPreviewCanvas.height,
            lockCanvasAspect = canvasSettings.aspectRatio != ClipAspectRatio.AUTO || (hasProbedBaseCanvas && segments.isNotEmpty()),
            videoTransform = activePlayheadTransform,
            videoColorAdjust = activePlayheadColorAdjust,
            activeSegmentId = activePlayheadSegment?.id,
            onTransformDragPreview = onTransformDragPreview,
            onTransformDragCommit = onTransformDragCommit,
            onTransformDragCancel = onTransformDragCancel,
            activeTransition = activePlayheadTransition,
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
            videoTransformProvider = {
                evaluatePreviewTransformAtPlayhead(segments, draftTransformOverrideState.value, readPlayheadMs())
            },
            resolveLutFile = resolveLutFile,
            modifier = Modifier.fillMaxSize(),
        )
        if (isDemo) {
            GuideDemoStageOverlay(
                positionMillisFlow = demoPlayheadFlow,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 8.dp, bottom = 56.dp),
            )
        }
    }
}
