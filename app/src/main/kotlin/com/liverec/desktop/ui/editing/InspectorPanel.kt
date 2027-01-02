package com.liverec.desktop.ui.editing

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.dockPointerTrack
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipAspectRatio
import com.liverec.desktop.editing.ClipAudioDucking
import com.liverec.desktop.editing.ClipAudioEnhance
import com.liverec.desktop.editing.ClipAudioSegment
import com.liverec.desktop.editing.ClipBackgroundMode
import com.liverec.desktop.editing.ClipCanvasSettings
import com.liverec.desktop.editing.ClipColorAdjust
import com.liverec.desktop.editing.ClipCompoundClip
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipExportQuality
import com.liverec.desktop.editing.ClipFpsPreset
import com.liverec.desktop.editing.ClipKeyframes
import com.liverec.desktop.editing.ClipMarker
import com.liverec.desktop.editing.ClipPipOverlay
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipResolutionPreset
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSpeedCurve
import com.liverec.desktop.editing.ClipTextOverlay
import com.liverec.desktop.editing.ClipTransformSettings
import com.liverec.desktop.editing.ClipTransition
import com.liverec.desktop.editing.ClipTransitionType
import com.liverec.desktop.editing.CompoundClipsLogic
import com.liverec.desktop.editing.DEFAULT_TRANSITION_MILLIS
import com.liverec.desktop.editing.KeyframeEasing
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.MIN_TRANSITION_MILLIS
import com.liverec.desktop.editing.effectiveTransitionBetween
import com.liverec.desktop.editing.maxTransitionMillisBetween
import com.liverec.desktop.editing.sanitizeClipColorAdjust
import com.liverec.desktop.editing.sanitizeClipTransform
import com.liverec.desktop.editing.sanitizeClipTransition
import com.liverec.desktop.editing.resolveCanvasDimensions
import com.liverec.desktop.editing.EditorSubtitleItem
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.clipOffsetOf
import com.liverec.desktop.editing.sanitizeSpeed
import com.liverec.desktop.editing.totalDurationMs
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.SubtitleStyleEditorFields
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class InspectorTab(val label: String) {
    CLIP("片段"),
    OVERLAY("字幕弹幕"),
    EXPORT("导出"),
}

private val SUBTITLE_EXPORT_MODES: List<Pair<String?, String>> = listOf(
    null to "跟随全局",
    "none" to "不导出",
    "soft" to "软字幕",
    "burn" to "硬压制",
)

private val GPU_EXPORT_CHANNELS: List<Pair<String?, String>> = listOf(
    null to "跟随全局",
    "auto" to "自动探测",
    "nvenc" to "NVENC",
    "qsv" to "QSV",
    "amf" to "AMF",
)

private val SPEED_PRESETS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)
private val FADE_PRESETS_MILLIS = listOf(0L, 500L, 1_000L, 2_000L, 3_000L)
private val AUDIO_START_STEP_DELTAS = listOf(-1_000L to "-1s", -500L to "-0.5s", 500L to "+0.5s", 1_000L to "+1s")
private val VIDEO_TRIM_STEP_CHOICES: List<Pair<Long, String>> = listOf(
    100L to "0.1s",
    1_000L to "1s",
    5_000L to "5s",
)

private fun normalizeInspectorNumericText(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        append(
            when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                '．', '。' -> '.'
                '：' -> ':'
                '－' -> '-'
                else -> ch
            },
        )
    }
}

/** 规范化视频入点/出点输入：将全角数字/冒号/小数点归一化为 ASCII，仅保留数字、至多两个冒号与至多一个小数点。 */
internal fun sanitizeVideoTrimInput(raw: String): String {
    val normalized = normalizeInspectorNumericText(raw)
    val sb = StringBuilder(normalized.length)
    var colons = 0
    var hasDot = false
    for (ch in normalized) {
        when {
            ch in '0'..'9' -> sb.append(ch)
            ch == ':' && colons < 2 && !hasDot -> {
                sb.append(':')
                colons++
            }
            ch == '.' && !hasDot -> {
                if (sb.isEmpty() || sb.last() == ':') sb.append('0')
                sb.append('.')
                hasDot = true
            }
        }
    }
    return sb.toString()
}

/** 格式化视频入点/出点时间码：整秒为 `hh:mm:ss`，含亚秒精度时保留 1~2 位小数（如 `00:01:30.5`）。 */
internal fun formatVideoTrimTimecode(millis: Long): String {
    val safe = millis.coerceAtLeast(0L)
    val base = timecode(safe)
    val rem = safe % 1_000L
    if (rem == 0L) return base
    return if (rem % 100L == 0L) {
        "$base.${rem / 100L}"
    } else {
        val frac = String.format(Locale.ROOT, "%02d", (rem / 10.0).roundToInt().coerceIn(1, 99)).trimEnd('0')
        "$base.$frac"
    }
}

/**
 * 解析视频入点/出点输入：支持纯秒数（如 `12.5`、`90`、`12.5s`）、`mm:ss(.d)` 与 `hh:mm:ss(.d)`（含中文全角数字/标点）。
 * 非法、负值或越界分/秒格式返回 null。
 */
internal fun parseVideoTrimMillis(raw: String): Long? {
    val trimmed = normalizeInspectorNumericText(raw).trim()
        .removeSuffix("秒")
        .removeSuffix("s")
        .removeSuffix("S")
        .trim()
    if (trimmed.isEmpty() || trimmed.startsWith("-")) return null
    val parts = trimmed.split(':')
    val totalSeconds: Double = when (parts.size) {
        1 -> {
            val secs = parts[0].toDoubleOrNull() ?: return null
            if (!secs.isFinite() || secs < 0.0) return null
            secs
        }
        2 -> {
            val mins = parts[0].toLongOrNull() ?: return null
            val secs = parts[1].toDoubleOrNull() ?: return null
            if (mins < 0L || !secs.isFinite() || secs < 0.0 || secs >= 60.0) return null
            mins * 60.0 + secs
        }
        3 -> {
            val hours = parts[0].toLongOrNull() ?: return null
            val mins = parts[1].toLongOrNull() ?: return null
            val secs = parts[2].toDoubleOrNull() ?: return null
            if (hours < 0L || mins !in 0L..59L || !secs.isFinite() || secs < 0.0 || secs >= 60.0) return null
            hours * 3600.0 + mins * 60.0 + secs
        }
        else -> return null
    }
    val millis = (totalSeconds * 1000.0).roundToLong()
    return millis.takeIf { it >= 0L }
}

/**
 * 按片段当前区间与倍速最小源时长约束，将目标入点/出点安全钳位后换算为 `deltaMillis`：
 * 绝不让入点 >= 出点，绝不低于 0，且在提供 [maxSourceMillis] 时不超过源素材总时长。
 */
internal fun computeVideoTrimTargetDeltaMillis(
    segment: ClipSegment.Video,
    edge: TrimEdge,
    targetMillis: Long,
    maxSourceMillis: Long? = null,
): Long {
    val safeSpeed = sanitizeSpeed(segment.speed)
    val minSource = if (safeSpeed == 1f) {
        MIN_VIDEO_MILLIS
    } else {
        ceil(MIN_VIDEO_MILLIS.toDouble() * safeSpeed.toDouble()).toLong().coerceAtLeast(1L)
    }
    return when (edge) {
        TrimEdge.LEFT -> {
            val maxStart = (segment.outMillis - minSource).coerceAtLeast(0L)
            val clamped = targetMillis.coerceIn(0L, maxStart)
            clamped - segment.inMillis
        }
        TrimEdge.RIGHT -> {
            val minEnd = segment.inMillis + minSource
            val upper = maxSourceMillis?.coerceAtLeast(minEnd) ?: Long.MAX_VALUE
            val clamped = targetMillis.coerceIn(minEnd, upper)
            clamped - segment.outMillis
        }
    }
}

/** 规范化图片时长输入：全角归一化后仅保留 ASCII 数字与至多一个小数点，支持小数秒精确编辑。 */
internal fun sanitizeSecondsInput(raw: String): String {
    val normalized = normalizeInspectorNumericText(raw)
    val sb = StringBuilder(normalized.length)
    var hasDot = false
    for (ch in normalized) {
        when {
            ch in '0'..'9' -> sb.append(ch)
            ch == '.' && !hasDot -> {
                if (sb.isEmpty()) sb.append('0')
                sb.append('.')
                hasDot = true
            }
        }
    }
    return sb.toString()
}

/** 把图片毫秒时长格式化为输入框文本，避免整秒截断破坏用户的毫秒精调。 */
internal fun formatStillSecondsInput(durationMillis: Long): String {
    val clamped = durationMillis.coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
    return if (clamped % 1000L == 0L) {
        (clamped / 1000L).toString()
    } else {
        String.format(Locale.ROOT, "%.2f", clamped / 1000.0).trimEnd('0').trimEnd('.')
    }
}

/** 解析用户输入的图片秒数（支持全角数字/小数点）并夹到合法毫秒区间；输入非法返回 null。 */
internal fun parseStillDurationMillis(text: String): Long? {
    val secs = normalizeInspectorNumericText(text).trim().toDoubleOrNull() ?: return null
    if (!secs.isFinite() || secs <= 0.0) return null
    return (secs * 1000.0)
        .roundToLong()
        .coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
}

internal fun formatSpeedLabel(speed: Float): String {
    val rounded = (speed * 100f).roundToInt() / 100f
    return when {
        abs(rounded - rounded.roundToInt()) < 0.001f -> "${rounded.roundToInt()}x"
        abs(rounded * 10f - (rounded * 10f).roundToInt()) < 0.01f -> String.format(Locale.ROOT, "%.1fx", rounded)
        else -> String.format(Locale.ROOT, "%.2fx", rounded)
    }
}

private fun formatFadeLabel(millis: Long): String {
    val safe = millis.coerceAtLeast(0L)
    if (safe == 0L) return "0s"
    return if (safe % 1_000L == 0L) {
        "${safe / 1_000L}s"
    } else {
        String.format(Locale.ROOT, "%.2f", safe / 1000.0).trimEnd('0').trimEnd('.') + "s"
    }
}

/**
 * 右栏属性检查器：跟着选中片段切换。
 *
 * - 图片段：支持小数秒输入（仅在用户真正编辑脏改后按 segment.id 提交，消除失焦截断与跨段错改）+ ±1s 快捷微调；
 * - 视频段：提供入点/出点 ±1s 精调、恢复全长、音量（0%~200%）、静音开关、倍速（0.5x..2x）与分割/移位操作；
 * - 980×640 窄宽自适应：素材区间独立成行防省略截断，底部双按钮窄宽自动纵向堆叠。
 */
@Composable
fun InspectorPanel(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    materialLabel: String?,
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    onStillDurationChange: (Long) -> Unit = {},
    onTextEditingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    onStillDurationChangeById: ((segmentId: String, millis: Long) -> Unit)? = null,
    onVideoTrimById: ((segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit)? = null,
    onVideoResetTrimById: ((segmentId: String) -> Unit)? = null,
    onVideoAudioSpeedChangeById: ((segmentId: String, volume: Float, muted: Boolean, speed: Float) -> Unit)? = null,
    onVideoAudioPreviewById: ((segmentId: String, volume: Float, muted: Boolean) -> Unit)? = null,
    canResetTrim: Boolean = false,
    canSplit: Boolean = false,
    onSplit: (() -> Unit)? = null,
    onMoveLeft: (() -> Unit)? = null,
    onMoveRight: (() -> Unit)? = null,
    onTrimLeftToPlayhead: (() -> Unit)? = null,
    onTrimRightToPlayhead: (() -> Unit)? = null,
    onFreezeFrame: (() -> Unit)? = null,
    onToggleReverseById: ((segmentId: String) -> Unit)? = null,
    onToggleDisabledById: ((segmentId: String) -> Unit)? = null,
    canTrimLeft: Boolean = false,
    canTrimRight: Boolean = false,
    subtitleRecognizing: Boolean = false,
    selectedSegmentHasSubtitles: Boolean = false,
    onRecognizeSegmentSubtitles: ((segmentId: String, forceReRecognize: Boolean) -> Unit)? = null,
    activeTab: InspectorTab = InspectorTab.CLIP,
    onSelectTab: (InspectorTab) -> Unit = {},
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    subtitleCues: List<SubtitleCue> = emptyList(),
    subtitleStyleDirty: Boolean = false,
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    onSaveSubtitleStyle: () -> Unit = {},
    onResetSubtitleStyle: () -> Unit = {},
    exportOptions: ClipExportOptions = ClipExportOptions(),
    onExportOptionsChange: (ClipExportOptions) -> Unit = {},
    onExportClick: () -> Unit = {},
    canExport: Boolean = segments.isNotEmpty(),
    globalHardwareAcceleration: String? = null,
    exportMarkedRangeOnly: Boolean = false,
    exportMarkInMs: Long? = null,
    exportMarkOutMs: Long? = null,
    onClearExportRange: () -> Unit = {},
    showSubtitlesPreview: Boolean = true,
    subtitlesStale: Boolean = false,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    onOpenDanmakuSettings: (() -> Unit)? = null,
    chatAdjusting: Boolean = false,
    onStartChatAdjust: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    selectedCount: Int = if (selectedIndex in segments.indices) 1 else 0,
    onBatchMute: (() -> Unit)? = null,
    onBatchDisable: (() -> Unit)? = null,
    onBatchDuplicate: (() -> Unit)? = null,
    onBatchDelete: (() -> Unit)? = null,
    onClearMultiSelect: (() -> Unit)? = null,
    onCollapse: (() -> Unit)? = null,
    subtitleItems: List<EditorSubtitleItem> = emptyList(),
    selectedSubtitleId: String? = null,
    playheadMs: Long = 0L,
    onRealignSubtitles: (() -> Unit)? = null,
    onSelectSubtitle: ((String) -> Unit)? = null,
    onSeekToMillis: ((Long) -> Unit)? = null,
    onAddSubtitleAtPlayhead: (() -> Unit)? = null,
    onUpdateSubtitleText: ((String, String, String) -> Unit)? = null,
    onUpdateSubtitleTiming: ((String, Long, Long) -> Unit)? = null,
    onSplitSubtitleAtPlayhead: ((String) -> Unit)? = null,
    onMergeNextSubtitle: ((String) -> Unit)? = null,
    onDeleteSubtitle: ((String) -> Unit)? = null,
    onShiftAllSubtitles: ((Long) -> Unit)? = null,
    onImportSrt: (() -> Unit)? = null,
    onExportSrt: (() -> Unit)? = null,
    readPlayheadMs: () -> Long = { playheadMs },
    onSubtitleFieldTextEditingChange: (String, Boolean) -> Unit = { _, f -> onTextEditingChange(f) },
    onSubtitleTextEditSessionStart: (String) -> Unit = {},
    onVideoFadesChangeById: ((segmentId: String, fadeInMillis: Long, fadeOutMillis: Long, audioFadeInMillis: Long, audioFadeOutMillis: Long) -> Unit)? = null,
    selectedAudioSegment: ClipAudioSegment? = null,
    selectedAudioTitle: String = "",
    onAudioVolumeMuteChange: ((audioId: String, volume: Float, muted: Boolean) -> Unit)? = null,
    onAudioFadesChange: ((audioId: String, fadeInMillis: Long, fadeOutMillis: Long) -> Unit)? = null,
    onAudioStartChange: ((audioId: String, startAtMillis: Long) -> Unit)? = null,
    onAudioDisabledChange: ((audioId: String, disabled: Boolean) -> Unit)? = null,
    onJumpToAudio: ((audioId: String) -> Unit)? = null,
    onDeleteAudio: ((audioId: String) -> Unit)? = null,
    canvasSettings: ClipCanvasSettings = ClipCanvasSettings(),
    onCanvasSettingsChange: ((ClipCanvasSettings) -> Unit)? = null,
    baseCanvasWidth: Int = 1280,
    baseCanvasHeight: Int = 720,
    baseCanvasFps: Double = 30.0,
    onSegmentTransformPreview: ((segmentId: String, transform: ClipTransformSettings) -> Unit)? = null,
    onSegmentTransformCommit: ((segmentId: String, transform: ClipTransformSettings) -> Unit)? = null,
    onSegmentTransformPreviewCancel: ((segmentId: String) -> Unit)? = null,
    onSegmentColorAdjustPreview: ((segmentId: String, colorAdjust: ClipColorAdjust) -> Unit)? = null,
    onSegmentColorAdjustCommit: ((segmentId: String, colorAdjust: ClipColorAdjust) -> Unit)? = null,
    onSegmentColorAdjustPreviewCancel: ((segmentId: String) -> Unit)? = null,
    selectedTransitionIndex: Int? = null,
    onSelectTransition: ((seamIndex: Int) -> Unit)? = null,
    onTransitionChange: ((segmentId: String, transition: ClipTransition?) -> Unit)? = null,
    onClearSelectedTransition: (() -> Unit)? = null,
    textOverlays: List<ClipTextOverlay> = emptyList(),
    pipOverlays: List<ClipPipOverlay> = emptyList(),
    markers: List<ClipMarker> = emptyList(),
    selectedTextOverlayId: String? = null,
    selectedPipOverlayId: String? = null,
    selectedPipTitle: String = "",
    onUpdateTextOverlay: ((ClipTextOverlay) -> Unit)? = null,
    onDeleteTextOverlay: ((String) -> Unit)? = null,
    onUpdatePipOverlay: ((ClipPipOverlay) -> Unit)? = null,
    onDeletePipOverlay: ((String) -> Unit)? = null,
    onAddTextOverlay: (() -> Unit)? = null,
    onAddMarker: (() -> Unit)? = null,
    onJumpToMarker: ((Long) -> Unit)? = null,
    onDeleteMarker: ((String) -> Unit)? = null,
    onDetachAudioById: ((segmentId: String) -> Unit)? = null,
    compoundClips: List<ClipCompoundClip> = emptyList(),
    onPackCompoundClip: (() -> Unit)? = null,
    onToggleCompoundCollapsed: ((compoundId: String) -> Unit)? = null,
    onUnpackCompoundClip: ((compoundId: String) -> Unit)? = null,
    onSegmentKeyframesChangeById: ((segmentId: String, keyframes: ClipKeyframes) -> Unit)? = null,
    onVideoSpeedCurveChangeById: ((segmentId: String, speedCurve: ClipSpeedCurve?) -> Unit)? = null,
    onVideoAudioEnhanceChangeById: ((segmentId: String, enhance: ClipAudioEnhance) -> Unit)? = null,
    onAudioEnhanceChange: ((audioId: String, enhance: ClipAudioEnhance) -> Unit)? = null,
    onAudioDuckingChange: ((audioId: String, ducking: ClipAudioDucking) -> Unit)? = null,
    onAudioKeyframesChange: ((audioId: String, keyframes: ClipKeyframes) -> Unit)? = null,
    onImportCubeLutById: ((segmentId: String) -> Unit)? = null,
) {
    val segment = segments.getOrNull(selectedIndex)
    var currentTab by remember { mutableStateOf(activeTab) }
    var lastExternalTab by remember { mutableStateOf(activeTab) }
    if (activeTab != lastExternalTab) {
        lastExternalTab = activeTab
        currentTab = activeTab
    }
    val scrollState = rememberScrollState()
    LaunchedEffect(currentTab) { scrollState.scrollTo(0) }

    Surface(
        color = EditorColors.Panel,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 单行下划线标签头：融合标题与折叠按钮，对齐剪映 12.0 扁平检查器顶栏
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp),
            ) {
                val fitsEvenly = maxWidth >= 252.dp
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DockScope(preset = DockPreset.TabStrip) { inspectorTabDock ->
                        val tabBounds = remember { mutableStateMapOf<InspectorTab, Pair<Float, Float>>() }
                        val underlineX = remember { Animatable(0f) }
                        val underlineW = remember { Animatable(0f) }
                        var lastInspectorTab by remember { mutableStateOf<InspectorTab?>(null) }
                        val targetBounds = tabBounds[currentTab]
                        LaunchedEffect(currentTab, targetBounds) {
                            val bounds = targetBounds ?: return@LaunchedEffect
                            val (tx, tw) = bounds
                            val prev = lastInspectorTab
                            lastInspectorTab = currentTab
                            if (prev == null || prev == currentTab || underlineW.value <= 0.5f) {
                                underlineX.snapTo(tx)
                                underlineW.snapTo(tw)
                            } else {
                                coroutineScope {
                                    launch { underlineX.animateTo(tx, AppMotion.NavIndicatorSpring) }
                                    launch { underlineW.animateTo(tw, AppMotion.NavIndicatorSpring) }
                                }
                            }
                        }
                        val accentBar = EditorColors.Accent
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(
                                    if (fitsEvenly) Modifier else Modifier.horizontalScroll(rememberScrollState()),
                                )
                                .dockPointerTrack(inspectorTabDock),
                        ) {
                            Spacer(
                                modifier = Modifier
                                    .matchParentSize()
                                    .drawBehind {
                                        val w = underlineW.value
                                        if (w <= 1f) return@drawBehind
                                        val inset = 6.dp.toPx().coerceAtMost(w * 0.25f)
                                        val barH = 2.dp.toPx()
                                        drawRoundRect(
                                            color = accentBar,
                                            topLeft = Offset(underlineX.value + inset, size.height - barH),
                                            size = Size((w - inset * 2f).coerceAtLeast(2f), barH),
                                            cornerRadius = CornerRadius(barH * 0.5f, barH * 0.5f),
                                        )
                                    },
                            )
                            Row(
                                modifier = if (fitsEvenly) Modifier.fillMaxSize() else Modifier.fillMaxHeight(),
                                horizontalArrangement = if (fitsEvenly) Arrangement.spacedBy(2.dp) else Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                InspectorTab.entries.forEach { tab ->
                                    val tabLabel = when (tab) {
                                        InspectorTab.CLIP -> tr("片段")
                                        InspectorTab.OVERLAY -> tr("字幕弹幕")
                                        InspectorTab.EXPORT -> tr("导出")
                                    }
                                    InspectorTabPill(
                                        label = tabLabel,
                                        selected = currentTab == tab,
                                        onClick = {
                                            currentTab = tab
                                            onSelectTab(tab)
                                        },
                                        useSharedUnderline = true,
                                        modifier = (if (fitsEvenly) Modifier.weight(1f) else Modifier)
                                            .onPlaced { coords ->
                                                val b = coords.positionInParent().x to coords.size.width.toFloat()
                                                val prev = tabBounds[tab]
                                                if (prev == null || abs(prev.first - b.first) > 0.5f || abs(prev.second - b.second) > 0.5f) {
                                                    tabBounds[tab] = b
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                    if (onCollapse != null) {
                        val collapseInteraction = remember { MutableInteractionSource() }
                        val collapseHovered by collapseInteraction.collectIsHoveredAsState()
                        AppTooltip(tr("折叠属性检视栏（扩大预览与时间线空间）")) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .desktopFluidScale(collapseInteraction, hoverScale = 1.13f, pressScale = 0.92f)
                                    .clip(EditorDimens.RadiusControl)
                                    .cursorRevealGlass(
                                        shape = EditorDimens.RadiusControl,
                                        fillPeakAlpha = if (EditorColors.isDark) 0.14f else 0.08f,
                                        borderPeakAlpha = if (EditorColors.isDark) 0.52f else 0.38f,
                                        minRadiusDp = 26.dp,
                                        maxRadiusDp = 36.dp,
                                    )
                                    .hoverable(collapseInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = collapseInteraction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = onCollapse,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.LastPage,
                                    contentDescription = tr("折叠属性检视栏"),
                                    tint = if (collapseHovered) EditorColors.TextPrimary else EditorColors.TextSecondary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        AppMotion.tabFadeSpec(
                            direction = targetState.ordinal.compareTo(initialState.ordinal),
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "inspector_tab_body",
                ) { activeInspectorTab ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopSmoothWheelScroll(scrollState)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (activeInspectorTab) {
                        InspectorTab.CLIP -> {
                            val activeTextOverlay = selectedTextOverlayId?.let { id -> textOverlays.firstOrNull { it.id == id } }
                            val activePipOverlay = selectedPipOverlayId?.let { id -> pipOverlays.firstOrNull { it.id == id } }
                            val seamIdx = selectedTransitionIndex
                            val seamPrev = seamIdx?.let { segments.getOrNull(it) }
                            val seamNext = seamIdx?.let { segments.getOrNull(it + 1) }
                            if (activeTextOverlay != null && onUpdateTextOverlay != null && onDeleteTextOverlay != null) {
                                TextOverlayDetailsCard(
                                    overlay = activeTextOverlay,
                                    onUpdate = onUpdateTextOverlay,
                                    onDelete = onDeleteTextOverlay,
                                    onTextEditingChange = onTextEditingChange,
                                    readPlayheadMs = readPlayheadMs,
                                    onSeekPlayhead = onSeekToMillis,
                                )
                            } else if (activePipOverlay != null && onUpdatePipOverlay != null && onDeletePipOverlay != null) {
                                PipOverlayDetailsCard(
                                    overlay = activePipOverlay,
                                    title = selectedPipTitle,
                                    onUpdate = onUpdatePipOverlay,
                                    onDelete = onDeletePipOverlay,
                                    readPlayheadMs = readPlayheadMs,
                                    onSeekPlayhead = onSeekToMillis,
                                )
                            } else if (seamPrev != null && seamNext != null && onTransitionChange != null) {
                                TransitionDetails(
                                    seamIndex = seamIdx,
                                    prevSegment = seamPrev,
                                    nextSegment = seamNext,
                                    onChange = onTransitionChange,
                                    onBack = onClearSelectedTransition,
                                )
                            } else if (selectedAudioSegment != null) {
                                AudioSegmentDetails(
                                    audio = selectedAudioSegment,
                                    title = selectedAudioTitle,
                                    onVolumeMuteChange = onAudioVolumeMuteChange,
                                    onFadesChange = onAudioFadesChange,
                                    onStartChange = onAudioStartChange,
                                    onDisabledChange = onAudioDisabledChange,
                                    onEnhanceChange = onAudioEnhanceChange,
                                    onDuckingChange = onAudioDuckingChange,
                                    onKeyframesChange = onAudioKeyframesChange,
                                    readPlayheadMs = readPlayheadMs,
                                    onSeekPlayhead = onSeekToMillis,
                                )
                            } else if (segment == null) {
                                if (onCanvasSettingsChange != null) {
                                    DraftCanvasSettingsCard(
                                        settings = canvasSettings,
                                        onChange = onCanvasSettingsChange,
                                        baseWidth = baseCanvasWidth,
                                        baseHeight = baseCanvasHeight,
                                        baseFps = baseCanvasFps,
                                        showDivider = true,
                                    )
                                }
                                EmptyState(segments)
                            } else {
                                if (selectedCount > 1 && onBatchDelete != null) {
                                    BatchSelectionCard(
                                        selectedCount = selectedCount,
                                        onBatchMute = onBatchMute,
                                        onBatchDisable = onBatchDisable,
                                        onBatchDuplicate = onBatchDuplicate,
                                        onBatchDelete = onBatchDelete,
                                        onPackCompoundClip = onPackCompoundClip,
                                        onClearMultiSelect = onClearMultiSelect,
                                    )
                                }
                                SegmentDetails(
                                    index = selectedIndex,
                                    totalCount = segments.size,
                                    segment = segment,
                                    offsetMs = clipOffsetOf(segments, selectedIndex),
                                    materialLabel = materialLabel,
                                    onJumpTo = onJumpTo,
                                    onDelete = onDelete,
                                    onStillDurationChange = onStillDurationChange,
                                    onStillDurationChangeById = onStillDurationChangeById,
                                    onVideoTrimById = onVideoTrimById,
                                    onVideoResetTrimById = onVideoResetTrimById,
                                    onVideoAudioSpeedChangeById = onVideoAudioSpeedChangeById,
                                    onVideoAudioPreviewById = onVideoAudioPreviewById,
                                    onVideoFadesChangeById = onVideoFadesChangeById,
                                    canResetTrim = canResetTrim,
                                    canSplit = canSplit,
                                    onSplit = onSplit,
                                    onMoveLeft = onMoveLeft,
                                    onMoveRight = onMoveRight,
                                    onToggleReverseById = onToggleReverseById,
                                    onToggleDisabledById = onToggleDisabledById,
                                    onTextEditingChange = onTextEditingChange,
                                    subtitleRecognizing = subtitleRecognizing,
                                    selectedSegmentHasSubtitles = selectedSegmentHasSubtitles,
                                    onRecognizeSegmentSubtitles = onRecognizeSegmentSubtitles,
                                    onTransformPreview = onSegmentTransformPreview,
                                    onTransformCommit = onSegmentTransformCommit,
                                    onTransformPreviewCancel = onSegmentTransformPreviewCancel,
                                    onColorAdjustPreview = onSegmentColorAdjustPreview,
                                    onColorAdjustCommit = onSegmentColorAdjustCommit,
                                    onColorAdjustPreviewCancel = onSegmentColorAdjustPreviewCancel,
                                    nextSegment = segments.getOrNull(selectedIndex + 1),
                                    onEditTransitionOut = onSelectTransition?.takeIf { selectedIndex in 0 until segments.lastIndex }
                                        ?.let { handler -> { handler(selectedIndex) } },
                                    onDetachAudioById = onDetachAudioById,
                                    ownerCompound = CompoundClipsLogic.findBySegmentId(compoundClips, segment.id),
                                    onToggleCompoundCollapsed = onToggleCompoundCollapsed,
                                    onUnpackCompoundClip = onUnpackCompoundClip,
                                    onSegmentKeyframesChangeById = onSegmentKeyframesChangeById,
                                    onVideoSpeedCurveChangeById = onVideoSpeedCurveChangeById,
                                    onVideoAudioEnhanceChangeById = onVideoAudioEnhanceChangeById,
                                    onImportCubeLutById = onImportCubeLutById,
                                    readPlayheadMs = readPlayheadMs,
                                    onSeekPlayhead = onSeekToMillis,
                                )
                            }
                        }
                        InspectorTab.OVERLAY -> {
                            if (onAddTextOverlay != null && onAddMarker != null && onJumpToMarker != null && onDeleteMarker != null) {
                                OverlayQuickToolsCard(
                                    markers = markers,
                                    onAddTextOverlay = onAddTextOverlay,
                                    onAddMarker = onAddMarker,
                                    onJumpToMarker = onJumpToMarker,
                                    onDeleteMarker = onDeleteMarker,
                                )
                            }
                            OverlayInspectorTab(
                                subtitleStyle = subtitleStyle,
                                subtitleCues = subtitleCues,
                                subtitleStyleDirty = subtitleStyleDirty,
                                showSubtitlesPreview = showSubtitlesPreview,
                                subtitlesStale = subtitlesStale,
                                danmakuStyle = danmakuStyle,
                                danmakuFilter = danmakuFilter,
                                burnDanmaku = exportOptions.burnDanmaku,
                                onSubtitleStyleChange = onSubtitleStyleChange,
                                onSaveSubtitleStyle = onSaveSubtitleStyle,
                                onResetSubtitleStyle = onResetSubtitleStyle,
                                onOpenDanmakuSettings = onOpenDanmakuSettings,
                                chatAdjusting = chatAdjusting,
                                onStartChatAdjust = onStartChatAdjust,
                                superChatAdjusting = superChatAdjusting,
                                onStartSuperChatAdjust = onStartSuperChatAdjust,
                                onGoToExportTab = {
                                    currentTab = InspectorTab.EXPORT
                                    onSelectTab(InspectorTab.EXPORT)
                                },
                                subtitleItems = subtitleItems,
                                selectedSubtitleId = selectedSubtitleId,
                                playheadMs = playheadMs,
                                onRealignSubtitles = onRealignSubtitles,
                                onSelectSubtitle = onSelectSubtitle,
                                onSeekToMillis = onSeekToMillis,
                                onAddSubtitleAtPlayhead = onAddSubtitleAtPlayhead,
                                onUpdateSubtitleText = onUpdateSubtitleText,
                                onUpdateSubtitleTiming = onUpdateSubtitleTiming,
                                onSplitSubtitleAtPlayhead = onSplitSubtitleAtPlayhead,
                                onMergeNextSubtitle = onMergeNextSubtitle,
                                onDeleteSubtitle = onDeleteSubtitle,
                                onShiftAllSubtitles = onShiftAllSubtitles,
                                onImportSrt = onImportSrt,
                                onExportSrt = onExportSrt,
                                readPlayheadMs = readPlayheadMs,
                                onTextEditingChange = onTextEditingChange,
                                onSubtitleFieldTextEditingChange = onSubtitleFieldTextEditingChange,
                                onSubtitleTextEditSessionStart = onSubtitleTextEditSessionStart,
                            )
                        }
                        InspectorTab.EXPORT -> ExportInspectorTab(
                            segments = segments,
                            subtitleCues = subtitleCues,
                            subtitlesStale = subtitlesStale,
                            exportOptions = exportOptions,
                            onExportOptionsChange = onExportOptionsChange,
                            onExportClick = onExportClick,
                            canExport = canExport,
                            globalHardwareAcceleration = globalHardwareAcceleration,
                            exportMarkedRangeOnly = exportMarkedRangeOnly,
                            exportMarkInMs = exportMarkInMs,
                            exportMarkOutMs = exportMarkOutMs,
                            onClearExportRange = onClearExportRange,
                            onOpenDanmakuSettings = onOpenDanmakuSettings,
                            onGoToOverlayTab = {
                                currentTab = InspectorTab.OVERLAY
                                onSelectTab(InspectorTab.OVERLAY)
                            },
                            canvasSettings = canvasSettings,
                            onCanvasSettingsChange = onCanvasSettingsChange,
                            baseCanvasWidth = baseCanvasWidth,
                            baseCanvasHeight = baseCanvasHeight,
                            baseCanvasFps = baseCanvasFps,
                        )
                    }
                }
                }
                if (scrollState.maxValue > 0) {
                    AppVerticalScrollbar(
                        scrollState = scrollState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(vertical = 6.dp, horizontal = 3.dp),
                    )
                }
            }

            // 片段标签保留主线常驻底栏，编辑文字/画中画/转场卡片时卡片自带删除与返回，避免误删主轨视频段。
            if (currentTab == InspectorTab.CLIP) {
                val hasActiveTextOverlay = selectedTextOverlayId != null && textOverlays.any { it.id == selectedTextOverlayId }
                val hasActivePipOverlay = selectedPipOverlayId != null && pipOverlays.any { it.id == selectedPipOverlayId }
                val hasActiveSeam = selectedTransitionIndex != null &&
                    segments.getOrNull(selectedTransitionIndex) != null &&
                    segments.getOrNull(selectedTransitionIndex + 1) != null
                if (hasActiveTextOverlay || hasActivePipOverlay || hasActiveSeam) {
                    // 专属编辑卡片内部自带操作按钮，不展示主轨片段底栏。
                } else if (selectedAudioSegment != null) {
                    HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
                    InspectorFooterActions(
                        onJumpTo = { onJumpToAudio?.invoke(selectedAudioSegment.id) },
                        onDelete = { onDeleteAudio?.invoke(selectedAudioSegment.id) },
                        jumpEnabled = onJumpToAudio != null,
                        deleteEnabled = onDeleteAudio != null,
                    )
                } else if (segment != null) {
                    HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
                    InspectorFooterActions(
                        onJumpTo = onJumpTo,
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectorTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    useSharedUnderline: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val textColor by animateColorAsState(
        targetValue = when {
            selected -> EditorColors.Accent
            hovered -> EditorColors.TextPrimary
            else -> EditorColors.TextSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "inspector_tab_ink",
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .desktopFluidScale(
                interaction,
                hoverScale = 1.055f,
                pressScale = 0.96f,
                liftDp = 0.dp,
                dockScaleCap = 1.07f,
            )
            .clip(EditorDimens.RadiusControl)
            .cursorRevealGlass(
                shape = EditorDimens.RadiusControl,
                enabled = !selected,
                tintColor = EditorColors.Accent,
                fillPeakAlpha = if (EditorColors.isDark) 0.11f else 0.06f,
                borderPeakAlpha = if (EditorColors.isDark) 0.44f else 0.30f,
                minRadiusDp = 34.dp,
                maxRadiusDp = 58.dp,
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected && !useSharedUnderline) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .height(2.dp)
                    .background(EditorColors.Accent),
            )
        }
    }
}

@Composable
private fun OverlayInspectorTab(
    subtitleStyle: SubtitleStyleConfig,
    subtitleCues: List<SubtitleCue>,
    subtitleStyleDirty: Boolean,
    showSubtitlesPreview: Boolean,
    subtitlesStale: Boolean,
    danmakuStyle: DanmakuStyleConfig,
    danmakuFilter: DanmakuFilterConfig,
    burnDanmaku: Boolean,
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit,
    onSaveSubtitleStyle: () -> Unit,
    onResetSubtitleStyle: () -> Unit,
    onOpenDanmakuSettings: (() -> Unit)?,
    chatAdjusting: Boolean = false,
    onStartChatAdjust: (() -> Unit)? = null,
    superChatAdjusting: Boolean = false,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    onGoToExportTab: () -> Unit,
    subtitleItems: List<EditorSubtitleItem> = emptyList(),
    selectedSubtitleId: String? = null,
    playheadMs: Long = 0L,
    onRealignSubtitles: (() -> Unit)? = null,
    onSelectSubtitle: ((String) -> Unit)? = null,
    onSeekToMillis: ((Long) -> Unit)? = null,
    onAddSubtitleAtPlayhead: (() -> Unit)? = null,
    onUpdateSubtitleText: ((String, String, String) -> Unit)? = null,
    onUpdateSubtitleTiming: ((String, Long, Long) -> Unit)? = null,
    onSplitSubtitleAtPlayhead: ((String) -> Unit)? = null,
    onMergeNextSubtitle: ((String) -> Unit)? = null,
    onDeleteSubtitle: ((String) -> Unit)? = null,
    onShiftAllSubtitles: ((Long) -> Unit)? = null,
    onImportSrt: (() -> Unit)? = null,
    onExportSrt: (() -> Unit)? = null,
    readPlayheadMs: () -> Long = { playheadMs },
    onTextEditingChange: (Boolean) -> Unit = {},
    onSubtitleFieldTextEditingChange: (String, Boolean) -> Unit = { _, f -> onTextEditingChange(f) },
    onSubtitleTextEditSessionStart: (String) -> Unit = {},
) {
    InspectorCardGroup {
        InfoRow(
            tr("时间线字幕"),
            when {
                subtitlesStale -> tr("{0} 条（已失效，待重识）", subtitleCues.size)
                subtitleCues.isEmpty() -> tr("暂无字幕")
                else -> tr("{0} 条", subtitleCues.size)
            },
        )
        InfoRow(tr("样式状态"), if (subtitleStyleDirty) tr("待保存修改") else tr("已同步全局"))
    }

    if (onAddSubtitleAtPlayhead != null && onUpdateSubtitleText != null && onUpdateSubtitleTiming != null) {
        SubtitleEditorSection(
            subtitleItems = subtitleItems,
            selectedSubtitleId = selectedSubtitleId,
            readPlayheadMs = readPlayheadMs,
            subtitlesStale = subtitlesStale,
            onRealignSubtitles = { onRealignSubtitles?.invoke() },
            onSelectSubtitle = { id -> onSelectSubtitle?.invoke(id) },
            onSeekTo = { ms -> onSeekToMillis?.invoke(ms) },
            onAddSubtitleAtPlayhead = onAddSubtitleAtPlayhead,
            onUpdateText = onUpdateSubtitleText,
            onUpdateTiming = onUpdateSubtitleTiming,
            onSplitSubtitleAtPlayhead = { id -> onSplitSubtitleAtPlayhead?.invoke(id) },
            onMergeNextSubtitle = { id -> onMergeNextSubtitle?.invoke(id) },
            onDeleteSubtitle = { id -> onDeleteSubtitle?.invoke(id) },
            onShiftAll = { delta -> onShiftAllSubtitles?.invoke(delta) },
            onImportSrt = { onImportSrt?.invoke() },
            onExportSrt = { onExportSrt?.invoke() },
            onTextEditingChange = onTextEditingChange,
            onFieldTextEditingChange = onSubtitleFieldTextEditingChange,
            onTextEditSessionStart = onSubtitleTextEditSessionStart,
        )
    }

    Text(
        text = if (showSubtitlesPreview) {
            tr("文本与时间随当前草稿实时保存；支持在预览画面直接拖动字幕位置，硬压制导出按当前样式渲染。")
        } else {
            tr("当前预览已关闭「字幕」叠加层，可在顶栏开启「字幕」查看实时样式效果。")
        },
        color = if (showSubtitlesPreview) EditorColors.TextTertiary else EditorColors.Warning,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    )

    SubtitleStyleEditorFields(
        style = subtitleStyle,
        onChange = onSubtitleStyleChange,
        useEditorPalette = true,
    )

    KaraokeSubtitleStyleSection(
        style = subtitleStyle,
        onUpdateStyle = onSubtitleStyleChange,
    )

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppTooltip(tr("恢复字幕默认样式")) {
            InspectorFlatButton(
                onClick = onResetSubtitleStyle,
                modifier = Modifier.weight(1f).height(28.dp),
            ) {
                Text(tr("恢复默认"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        AppTooltip(tr("将字幕样式保存到全局配置")) {
            InspectorAccentButton(
                onClick = onSaveSubtitleStyle,
                enabled = subtitleStyleDirty,
                modifier = Modifier.weight(1f).height(28.dp),
            ) {
                Text(
                    if (subtitleStyleDirty) tr("保存样式") else tr("已保存"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)

    InspectorCardGroup(showDivider = false) {
        val cleanDanmakuStyle = danmakuStyle.sanitized()
        val filterCount = activeDanmakuFilterCount(danmakuFilter)
        if (onOpenDanmakuSettings != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tr("弹幕样式与过滤"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    val scScaleSummary = if (cleanDanmakuStyle.hasCustomSuperChatScale) {
                        " · SC ${(cleanDanmakuStyle.effectiveSuperChatScale * 100f).roundToInt()}%"
                    } else {
                        ""
                    }
                    Text(
                        text = tr("字号 {0}% · 过滤 {1} 项", (cleanDanmakuStyle.fontScale * 100f).roundToInt(), filterCount) + scScaleSummary,
                        color = EditorColors.TextTertiary,
                        fontSize = 11.sp,
                        style = TabularNumberStyle,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (cleanDanmakuStyle.displayMode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM && onStartChatAdjust != null) {
                        InspectorChip(
                            label = if (chatAdjusting) tr("完成调位") else tr("调位置"),
                            selected = chatAdjusting,
                            onClick = onStartChatAdjust,
                        )
                    }
                    if (onStartSuperChatAdjust != null) {
                        InspectorChip(
                            label = if (superChatAdjusting) tr("完成 SC") else tr("SC 位置"),
                            selected = superChatAdjusting,
                            onClick = onStartSuperChatAdjust,
                        )
                    }
                    InspectorChip(label = tr("调整"), selected = false, onClick = onOpenDanmakuSettings)
                }
            }
            InspectorHairline()
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("导出压制设置"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (burnDanmaku) tr("已开启弹幕烧录（在导出页管理）") else tr("字幕导出模式与弹幕烧录统一在导出页配置"),
                    color = EditorColors.TextTertiary,
                    fontSize = 11.sp,
                )
            }
            InspectorChip(label = tr("去导出页"), selected = false, onClick = onGoToExportTab)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportInspectorTab(
    segments: List<ClipSegment>,
    subtitleCues: List<SubtitleCue>,
    subtitlesStale: Boolean,
    exportOptions: ClipExportOptions,
    onExportOptionsChange: (ClipExportOptions) -> Unit,
    onExportClick: () -> Unit,
    canExport: Boolean,
    globalHardwareAcceleration: String?,
    exportMarkedRangeOnly: Boolean,
    exportMarkInMs: Long?,
    exportMarkOutMs: Long?,
    onClearExportRange: () -> Unit,
    onOpenDanmakuSettings: (() -> Unit)?,
    onGoToOverlayTab: () -> Unit,
    canvasSettings: ClipCanvasSettings = ClipCanvasSettings(),
    onCanvasSettingsChange: ((ClipCanvasSettings) -> Unit)? = null,
    baseCanvasWidth: Int = 1280,
    baseCanvasHeight: Int = 720,
    baseCanvasFps: Double = 30.0,
) {
    val language = LocalAppLanguage.current
    val hasValidExportRange = exportMarkedRangeOnly && exportMarkInMs != null &&
        exportMarkOutMs != null && exportMarkOutMs > exportMarkInMs
    val currentMode = exportOptions.subtitleMode?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    val currentHw = exportOptions.hardwareAcceleration?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    val normalizedGlobalHw = globalHardwareAcceleration?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    val effectiveHw = currentHw ?: normalizedGlobalHw ?: "auto"
    val gpuEnabled = effectiveHw != "none"
    val globalHwLabel = hardwareAccelerationLabel(language, normalizedGlobalHw)
    val gpuSubtitle = when {
        currentHw == null && normalizedGlobalHw == "none" ->
            tr("跟随系统设置 (CPU x264)，未启用 GPU 加速")
        currentHw == null && normalizedGlobalHw != null ->
            tr("跟随系统设置 ({0})，不可用时自动回退 CPU x264", globalHwLabel)
        currentHw == null ->
            tr("跟随系统设置 (默认自动探测)，不可用时自动回退 CPU x264")
        gpuEnabled ->
            tr("硬件编码不可用时自动回退 CPU x264")
        else ->
            tr("已切为仅 CPU (x264) 软件编码")
    }

    if (hasValidExportRange) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.AccentSoft)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = tr("仅导出标记区间 {0} – {1}（原草稿保持完整）", exportRangeTimecode(exportMarkInMs!!), exportRangeTimecode(exportMarkOutMs!!)),
                color = EditorColors.Accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 15.sp,
                style = TabularNumberStyle,
            )
            InspectorFlatButton(
                onClick = onClearExportRange,
                modifier = Modifier.fillMaxWidth().height(28.dp),
            ) {
                Text(tr("清除区间，改为导出整条时间轴"), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    // 0. 画幅与导出规格（对齐剪映草稿参数）
    if (onCanvasSettingsChange != null) {
        DraftCanvasSettingsCard(
            settings = canvasSettings,
            onChange = onCanvasSettingsChange,
            baseWidth = baseCanvasWidth,
            baseHeight = baseCanvasHeight,
            baseFps = baseCanvasFps,
            showDivider = true,
        )
    }

    // 1. 字幕导出方式
    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("字幕导出模式"),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            InspectorChip(label = tr("字幕样式"), selected = false, onClick = onGoToOverlayTab)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SUBTITLE_EXPORT_MODES.forEach { (modeKey, _) ->
                InspectorOptionChip(
                    label = localizeSubtitleExportMode(language, modeKey),
                    selected = currentMode == modeKey,
                    onClick = { onExportOptionsChange(exportOptions.copy(subtitleMode = modeKey)) },
                )
            }
        }
        Text(
            text = when {
                subtitlesStale -> tr("时间线已手动调整，现有字幕已失效；导出将自动跳过字幕，请先在「剪口播」重新识别")
                currentMode == "none" -> tr("不导出字幕轨道，也不生成外挂 SRT")
                currentMode == "soft" -> tr("内嵌可开关软字幕轨道，并附带同名 .srt")
                currentMode == "burn" -> if (subtitleCues.isEmpty()) {
                    tr("硬压制模式：当前时间线暂无字幕，导出时将自动跳过")
                } else {
                    tr("按当前字幕样式硬压制到视频画面（共 {0} 条）", subtitleCues.size)
                }
                else -> tr("跟随系统设置中的「剪辑成片字幕」偏好")
            },
            color = if (subtitlesStale) EditorColors.Warning else EditorColors.TextTertiary,
            fontSize = 11.sp,
            lineHeight = 14.sp,
        )
    }

    // 2. 高能弹幕压制
    InspectorCardGroup {
        InspectorSwitchRow(
            title = tr("烧录高能弹幕"),
            subtitle = tr("将时间轴投影的弹幕压制进成片画面"),
            checked = exportOptions.burnDanmaku,
            onCheckedChange = { onExportOptionsChange(exportOptions.copy(burnDanmaku = it)) },
        )
        if (onOpenDanmakuSettings != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                InspectorChip(label = tr("调整弹幕样式与过滤"), selected = false, onClick = onOpenDanmakuSettings)
            }
        }
        AnimatedVisibility(
            visible = exportOptions.burnDanmaku,
            enter = fadeIn(tween(AppMotion.QuickDurationMs)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(AppMotion.QuickDurationMs)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InspectorHairline()
                InspectorSwitchRow(
                    title = tr("包含普通弹幕"),
                    subtitle = null,
                    checked = exportOptions.includeNormalDanmaku,
                    onCheckedChange = { onExportOptionsChange(exportOptions.copy(includeNormalDanmaku = it)) },
                )
                InspectorSwitchRow(
                    title = tr("包含醒目留言 (SC)"),
                    subtitle = null,
                    checked = exportOptions.includeSuperChat,
                    onCheckedChange = { onExportOptionsChange(exportOptions.copy(includeSuperChat = it)) },
                )
                InspectorSwitchRow(
                    title = tr("压制礼物横幅"),
                    subtitle = tr("显示符合条件的 B站礼物与大航海横幅（SC 仍由上方开关控制）"),
                    checked = exportOptions.burnGiftBanners,
                    onCheckedChange = { onExportOptionsChange(exportOptions.copy(burnGiftBanners = it)) },
                )
            }
        }
    }

    // 3. GPU 加速开关与通道选择
    InspectorCardGroup {
        InspectorSwitchRow(
            title = tr("GPU 硬件加速"),
            subtitle = gpuSubtitle,
            checked = gpuEnabled,
            onCheckedChange = { enabled ->
                onExportOptionsChange(
                    exportOptions.copy(hardwareAcceleration = if (enabled) "auto" else "none"),
                )
            },
        )
        AnimatedVisibility(
            visible = gpuEnabled,
            enter = fadeIn(tween(AppMotion.QuickDurationMs)) + expandVertically(AppMotion.ExpandSpring),
            exit = fadeOut(tween(AppMotion.QuickDurationMs)) + shrinkVertically(AppMotion.ExpandSpring),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InspectorHairline()
                Text(
                    text = tr("编码后端"),
                    color = EditorColors.TextSecondary,
                    fontSize = 11.5.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GPU_EXPORT_CHANNELS.forEach { (hwKey, hwLabel) ->
                        val chipLabel = when (hwKey) {
                            null -> tr("跟随全局")
                            "auto" -> tr("自动探测")
                            else -> hwLabel
                        }
                        InspectorOptionChip(
                            label = chipLabel,
                            selected = currentHw == hwKey,
                            onClick = { onExportOptionsChange(exportOptions.copy(hardwareAcceleration = hwKey)) },
                        )
                    }
                }
            }
        }
    }

    // 4. 导出摘要
    val modeSummary = localizeSubtitleExportMode(language, currentMode)
    val selectedDanmakuTypes = buildList {
        if (exportOptions.includeNormalDanmaku) add(tr("普通弹幕"))
        if (exportOptions.includeSuperChat) add("SC")
        if (exportOptions.burnGiftBanners) add(tr("礼物横幅"))
    }
    val hasSelectedDanmakuType = selectedDanmakuTypes.isNotEmpty()
    val danmakuSummary = when {
        !exportOptions.burnDanmaku -> tr("关闭")
        hasSelectedDanmakuType -> selectedDanmakuTypes.joinToString(" + ")
        else -> tr("未选类型")
    }
    val exportBlockingReason = clipExportBlockingReason(exportOptions, language)
    val exportEnabled = canExport && exportBlockingReason == null
    val hwSummary = when (currentHw) {
        "none" -> "CPU (x264)"
        null -> if (normalizedGlobalHw != null) tr("跟随全局 ({0})", globalHwLabel) else tr("跟随全局")
        "auto" -> tr("自动探测")
        else -> GPU_EXPORT_CHANNELS.firstOrNull { it.first == currentHw }?.second ?: currentHw.uppercase(Locale.ROOT)
    }

    InspectorCardGroup(showDivider = false) {
        InfoRow(tr("成片片段"), tr("{0} 段", segments.size))
        InfoRow(
            tr("成片总时长"),
            timecode(if (hasValidExportRange) exportMarkOutMs!! - exportMarkInMs!! else totalDurationMs(segments)),
        )
        InfoRow(tr("字幕方案"), modeSummary)
        InfoRow(tr("弹幕压制"), danmakuSummary)
        if (exportOptions.burnDanmaku && !hasSelectedDanmakuType) {
            Text(
                text = tr("请至少选择普通弹幕、SC 或礼物横幅中的一项。"),
                color = EditorColors.Danger,
                fontSize = 11.sp,
            )
        }
        if (hasValidExportRange) {
            InfoRow(tr("导出范围"), "${exportRangeTimecode(exportMarkInMs!!)} – ${exportRangeTimecode(exportMarkOutMs!!)}")
        }
        InfoRow(tr("编码通道"), hwSummary)
        val outSpec = resolveCanvasDimensions(baseCanvasWidth, baseCanvasHeight, baseCanvasFps, canvasSettings)
        InfoRow(
            tr("输出规格"),
            "${outSpec.width} × ${outSpec.height} · ${outSpec.fps.toInt()}fps · ${tr(canvasSettings.quality.label)}",
        )
    }

    InspectorAccentButton(
        onClick = onExportClick,
        enabled = exportEnabled,
        modifier = Modifier.fillMaxWidth().height(32.dp),
    ) {
        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(tr("导出成片"), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private fun exportRangeTimecode(millis: Long): String =
    TimelineMetrics.formatRulerLabel(millis)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftCanvasSettingsCard(
    settings: ClipCanvasSettings,
    onChange: (ClipCanvasSettings) -> Unit,
    baseWidth: Int,
    baseHeight: Int,
    baseFps: Double,
    showDivider: Boolean,
) {
    val resolved = resolveCanvasDimensions(baseWidth, baseHeight, baseFps, settings)
    InspectorCardGroup(showDivider = showDivider) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("草稿参数"),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${resolved.width}×${resolved.height} · ${resolved.fps.toInt()}fps",
                color = EditorColors.TextTertiary,
                fontSize = 11.sp,
                style = TabularNumberStyle,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("画幅比例"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ClipAspectRatio.entries.forEach { ratio ->
                    InspectorOptionChip(
                        label = if (ratio == ClipAspectRatio.AUTO) tr("自适应") else ratio.label,
                        selected = settings.aspectRatio == ratio,
                        onClick = { onChange(settings.copy(aspectRatio = ratio)) },
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("分辨率"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ClipResolutionPreset.entries.forEach { res ->
                    InspectorOptionChip(
                        label = if (res == ClipResolutionPreset.AUTO) tr("自适应") else res.label,
                        selected = settings.resolution == res,
                        onClick = { onChange(settings.copy(resolution = res)) },
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("帧率"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ClipFpsPreset.entries.forEach { preset ->
                    InspectorOptionChip(
                        label = if (preset == ClipFpsPreset.AUTO) tr("自适应") else preset.label,
                        selected = settings.fps == preset,
                        onClick = { onChange(settings.copy(fps = preset)) },
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("画质"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ClipExportQuality.entries.forEach { q ->
                    InspectorOptionChip(
                        label = tr(q.label),
                        selected = settings.quality == q,
                        onClick = { onChange(settings.copy(quality = q)) },
                    )
                }
            }
        }
    }
}

private fun localizeSubtitleExportMode(language: AppLanguage, modeKey: String?): String = when (modeKey) {
    "none" -> I18nCatalog.tr(language, "不导出")
    "soft" -> I18nCatalog.tr(language, "软字幕")
    "burn" -> I18nCatalog.tr(language, "硬压制")
    else -> I18nCatalog.tr(language, "跟随全局")
}

private fun hardwareAccelerationLabel(language: AppLanguage, hw: String?): String = when (hw) {
    "none" -> "CPU x264"
    "nvenc" -> "NVENC"
    "qsv" -> "QSV"
    "amf" -> "AMF"
    "auto", null -> I18nCatalog.tr(language, "自动探测")
    else -> hw.uppercase(Locale.ROOT)
}

@Composable
private fun InspectorOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            selected -> EditorColors.AccentSoft
            hovered -> EditorColors.Hover
            else -> EditorColors.Raised
        },
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "inspector_chip_bg",
    )
    Box(
        modifier = Modifier
            .clip(EditorDimens.RadiusControl)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 4.5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) EditorColors.Accent else EditorColors.TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun InspectorSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = EditorColors.TextTertiary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
            }
        }
        DesktopSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun EmptyState(segments: List<ClipSegment>) {
    val total = totalDurationMs(segments)
    InspectorCardGroup {
        InfoRow(tr("状态"), tr("未选中片段"))
        InfoRow(tr("段数"), "${segments.size}")
        InfoRow(tr("总时长"), timecode(total))
    }
    Text(
        text = tr("单击时间线上的片段即可查看与精调区间、音量、倍速等参数。"),
        color = EditorColors.TextTertiary,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchSelectionCard(
    selectedCount: Int,
    onBatchMute: (() -> Unit)?,
    onBatchDisable: (() -> Unit)?,
    onBatchDuplicate: (() -> Unit)?,
    onBatchDelete: () -> Unit,
    onPackCompoundClip: (() -> Unit)? = null,
    onClearMultiSelect: (() -> Unit)?,
) {
    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("已选 {0} 段", selectedCount),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
            if (onClearMultiSelect != null) {
                InspectorChip(
                    label = tr("取消多选"),
                    selected = false,
                    onClick = onClearMultiSelect,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (onPackCompoundClip != null) {
                InspectorChip(label = tr("打包复合片段 (Ctrl+G)"), selected = false, onClick = onPackCompoundClip)
            }
            if (onBatchMute != null) {
                InspectorChip(label = tr("批量静音 (M)"), selected = false, onClick = onBatchMute)
            }
            if (onBatchDisable != null) {
                InspectorChip(label = tr("批量隐藏 (V)"), selected = false, onClick = onBatchDisable)
            }
            if (onBatchDuplicate != null) {
                InspectorChip(label = tr("批量复制 (Ctrl+D)"), selected = false, onClick = onBatchDuplicate)
            }
            InspectorChip(label = tr("批量删除 (Del)"), selected = false, onClick = onBatchDelete)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentDetails(
    index: Int,
    totalCount: Int,
    segment: ClipSegment,
    offsetMs: Long,
    materialLabel: String?,
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    onStillDurationChange: (Long) -> Unit,
    onStillDurationChangeById: ((segmentId: String, millis: Long) -> Unit)?,
    onVideoTrimById: ((segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit)?,
    onVideoResetTrimById: ((segmentId: String) -> Unit)?,
    onVideoAudioSpeedChangeById: ((segmentId: String, volume: Float, muted: Boolean, speed: Float) -> Unit)?,
    onVideoAudioPreviewById: ((segmentId: String, volume: Float, muted: Boolean) -> Unit)? = null,
    onVideoFadesChangeById: ((segmentId: String, fadeInMillis: Long, fadeOutMillis: Long, audioFadeInMillis: Long, audioFadeOutMillis: Long) -> Unit)? = null,
    canResetTrim: Boolean,
    canSplit: Boolean,
    onSplit: (() -> Unit)?,
    onMoveLeft: (() -> Unit)?,
    onMoveRight: (() -> Unit)?,
    onToggleReverseById: ((segmentId: String) -> Unit)?,
    onToggleDisabledById: ((segmentId: String) -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
    subtitleRecognizing: Boolean = false,
    selectedSegmentHasSubtitles: Boolean = false,
    onRecognizeSegmentSubtitles: ((segmentId: String, forceReRecognize: Boolean) -> Unit)? = null,
    onTransformPreview: ((segmentId: String, transform: ClipTransformSettings) -> Unit)? = null,
    onTransformCommit: ((segmentId: String, transform: ClipTransformSettings) -> Unit)? = null,
    onTransformPreviewCancel: ((segmentId: String) -> Unit)? = null,
    onColorAdjustPreview: ((segmentId: String, colorAdjust: ClipColorAdjust) -> Unit)? = null,
    onColorAdjustCommit: ((segmentId: String, colorAdjust: ClipColorAdjust) -> Unit)? = null,
    onColorAdjustPreviewCancel: ((segmentId: String) -> Unit)? = null,
    nextSegment: ClipSegment? = null,
    onEditTransitionOut: (() -> Unit)? = null,
    onDetachAudioById: ((segmentId: String) -> Unit)? = null,
    ownerCompound: ClipCompoundClip? = null,
    onToggleCompoundCollapsed: ((compoundId: String) -> Unit)? = null,
    onUnpackCompoundClip: ((compoundId: String) -> Unit)? = null,
    onSegmentKeyframesChangeById: ((segmentId: String, keyframes: ClipKeyframes) -> Unit)? = null,
    onVideoSpeedCurveChangeById: ((segmentId: String, speedCurve: ClipSpeedCurve?) -> Unit)? = null,
    onVideoAudioEnhanceChangeById: ((segmentId: String, enhance: ClipAudioEnhance) -> Unit)? = null,
    onImportCubeLutById: ((segmentId: String) -> Unit)? = null,
    readPlayheadMs: () -> Long = { offsetMs },
    onSeekPlayhead: ((Long) -> Unit)? = null,
) {
    if (ownerCompound != null && (onToggleCompoundCollapsed != null || onUnpackCompoundClip != null)) {
        InspectorCardGroup {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("复合片段 · {0} ({1}段)", ownerCompound.name, ownerCompound.segmentIds.size),
                    color = EditorColors.Accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (onToggleCompoundCollapsed != null) {
                    InspectorChip(
                        label = if (ownerCompound.collapsed) tr("展开内部精修") else tr("折叠收纳"),
                        selected = !ownerCompound.collapsed,
                        onClick = { onToggleCompoundCollapsed(ownerCompound.id) },
                    )
                }
                if (onUnpackCompoundClip != null) {
                    InspectorChip(
                        label = tr("解包 (Ctrl+Shift+G)"),
                        selected = false,
                        onClick = { onUnpackCompoundClip(ownerCompound.id) },
                    )
                }
            }
        }
    }
    // 1. 片段核心摘要置顶：无需滑到底部即可核对段位、时长与素材区间
    InspectorCardGroup {
        InfoRow(
            tr("片段 · 类型"),
            tr("第 {0}/{1} 段 · {2}", index + 1, totalCount, if (segment is ClipSegment.Still) tr("图片") else tr("视频")),
        )
        InfoRow(tr("成片时长"), tr("{0} 秒", String.format(Locale.ROOT, "%.2f", segment.durationMillis / 1000.0)))
        InfoRow(tr("时间线起点"), timecode(offsetMs))
        if (segment is ClipSegment.Video) {
            InfoBlockRow(
                label = tr("素材区间"),
                value = "${formatVideoTrimTimecode(segment.inMillis)} → ${formatVideoTrimTimecode(segment.outMillis)}",
            )
        }
        if (!materialLabel.isNullOrBlank()) {
            InfoRow(tr("素材"), materialLabel)
        }
    }

    // 2. 片段排序与分割快捷操作（裁左/裁右/定格统一保留在下方时间线工具条，避免上下重复堆叠）
    if (onSplit != null || onMoveLeft != null || onMoveRight != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onSplit != null) {
                InspectorMiniAction(
                    icon = Icons.Default.ContentCut,
                    label = tr("分割"),
                    tooltip = tr("在播放头处分割 (S)"),
                    enabled = canSplit,
                    onClick = onSplit,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMoveLeft != null) {
                InspectorMiniAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = tr("前移"),
                    tooltip = tr("将当前片段向前移动一位"),
                    enabled = index > 0,
                    onClick = onMoveLeft,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMoveRight != null) {
                InspectorMiniAction(
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                    label = tr("后移"),
                    tooltip = tr("将当前片段向后移动一位"),
                    enabled = index < totalCount - 1,
                    onClick = onMoveRight,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    when (segment) {
        is ClipSegment.Still -> {
            // 以片段 id 为 key 隔离实例：切换到另一张图片时旧实例在不接收新片段重组的前提下卸载，
            // 未提交的输入只会按它自己的片段 id 落盘，绝不串写到新选中的片段。
            key(segment.id) {
                StillDurationSection(
                    segment = segment,
                    onStillDurationChange = onStillDurationChange,
                    onStillDurationChangeById = onStillDurationChangeById,
                    onTextEditingChange = onTextEditingChange,
                )
            }
        }
        is ClipSegment.Video -> {
            if (onVideoAudioSpeedChangeById != null) {
                // 音量与静音控制（拖动滑块先预览，松手再提交撤销栈与落盘）
                InspectorCardGroup {
                    var draftVolume by remember(segment.id, segment.volume, segment.muted) {
                        mutableStateOf<Float?>(null)
                    }
                    var draftMuted by remember(segment.id, segment.volume, segment.muted) {
                        mutableStateOf<Boolean?>(null)
                    }
                    val shownVol = draftVolume ?: segment.volume
                    val shownMuted = draftMuted ?: segment.muted
                    val effectiveVolume = if (shownMuted) 0f else shownVol
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("音量"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (onSegmentKeyframesChangeById != null) {
                                KeyframeDiamondControls(
                                    property = KeyframeProperty.VOLUME,
                                    keyframes = segment.keyframes,
                                    segmentStartMs = offsetMs,
                                    segmentDurationMs = segment.durationMillis,
                                    currentValue = effectiveVolume,
                                    readPlayheadMs = readPlayheadMs,
                                    onUpdateKeyframes = { kf -> onSegmentKeyframesChangeById(segment.id, kf) },
                                    onSeekPlayhead = onSeekPlayhead,
                                )
                            }
                            Text(
                                text = if (shownMuted) tr("已静音") else "${(shownVol * 100f).roundToInt()}%",
                                color = if (shownMuted) EditorColors.Danger else EditorColors.Accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TabularNumberStyle,
                            )
                            if (shownMuted || abs(shownVol - 1f) > 0.01f) {
                                val resetVolInteraction = remember { MutableInteractionSource() }
                                val resetVolHovered by resetVolInteraction.collectIsHoveredAsState()
                                AppTooltip(tr("重置为 100% 音量")) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(EditorDimens.RadiusControl)
                                            .background(if (resetVolHovered) EditorColors.Hover else EditorColors.Raised)
                                            .hoverable(resetVolInteraction)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(
                                                interactionSource = resetVolInteraction,
                                                indication = null,
                                                role = Role.Button,
                                            ) {
                                                draftVolume = null
                                                draftMuted = null
                                                onVideoAudioSpeedChangeById(segment.id, 1f, false, segment.speed)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = tr("重置音量"),
                                            tint = EditorColors.TextSecondary,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                            val muteInteraction = remember { MutableInteractionSource() }
                            val muteHovered by muteInteraction.collectIsHoveredAsState()
                            AppTooltip(if (shownMuted) tr("取消静音 (M)") else tr("静音当前片段 (M)")) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(EditorDimens.RadiusControl)
                                        .background(
                                            when {
                                                shownMuted -> EditorColors.Danger.copy(alpha = if (muteHovered) 0.24f else 0.16f)
                                                muteHovered -> EditorColors.Hover
                                                else -> EditorColors.Raised
                                            },
                                        )
                                        .hoverable(muteInteraction)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = muteInteraction,
                                            indication = null,
                                            role = Role.Switch,
                                        ) {
                                            draftVolume = null
                                            draftMuted = null
                                            onVideoAudioSpeedChangeById(segment.id, segment.volume, !segment.muted, segment.speed)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (shownMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = if (shownMuted) tr("取消静音") else tr("静音"),
                                        tint = if (shownMuted) EditorColors.Danger else EditorColors.TextPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    InspectorSlimSlider(
                        value = effectiveVolume.coerceIn(0f, 2f),
                        onValueChange = { nextVol ->
                            val snapped = ((nextVol * 20f).roundToInt() / 20f).coerceIn(0f, 2f)
                            val nextMuted = snapped <= 0.001f
                            val storedVol = if (nextMuted) (draftVolume ?: segment.volume).coerceAtLeast(0.05f) else snapped
                            draftVolume = storedVol
                            draftMuted = nextMuted
                            val previewHandler = onVideoAudioPreviewById
                            if (previewHandler != null) {
                                previewHandler(segment.id, storedVol, nextMuted)
                            } else {
                                onVideoAudioSpeedChangeById(segment.id, storedVol, nextMuted, segment.speed)
                            }
                        },
                        onValueChangeFinished = {
                            val finalVol = draftVolume
                            val finalMuted = draftMuted
                            draftVolume = null
                            draftMuted = null
                            if (finalVol != null && finalMuted != null) {
                                onVideoAudioSpeedChangeById(segment.id, finalVol, finalMuted, segment.speed)
                                if (onSegmentKeyframesChangeById != null && segment.keyframes.hasTrack(KeyframeProperty.VOLUME)) {
                                    val localMs = (readPlayheadMs() - offsetMs).coerceIn(0L, segment.durationMillis)
                                    val effVal = if (finalMuted) 0f else finalVol
                                    onSegmentKeyframesChangeById(
                                        segment.id,
                                        segment.keyframes.withPoint(KeyframeProperty.VOLUME, localMs, effVal, KeyframeEasing.EASE_IN_OUT),
                                    )
                                }
                            }
                        },
                        valueRange = 0f..2f,
                        activeColor = if (shownMuted) EditorColors.TextSecondary else EditorColors.Accent,
                        inactiveColor = EditorColors.Hover,
                        thumbColor = if (shownMuted) EditorColors.TextSecondary else EditorColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth().height(18.dp),
                    )
                    if (onVideoFadesChangeById != null) {
                        val dur = segment.durationMillis.coerceAtLeast(0L)
                        InspectorHairline()
                        FadePresetRow(
                            label = tr("音频淡入"),
                            valueMillis = segment.audioFadeInMillis,
                            maxMillis = dur,
                            onSelect = { nextIn ->
                                val clampedIn = nextIn.coerceIn(0L, dur)
                                val clampedOut = segment.audioFadeOutMillis.coerceAtMost((dur - clampedIn).coerceAtLeast(0L))
                                onVideoFadesChangeById(
                                    segment.id,
                                    segment.fadeInMillis,
                                    segment.fadeOutMillis,
                                    clampedIn,
                                    clampedOut,
                                )
                            },
                        )
                        FadePresetRow(
                            label = tr("音频淡出"),
                            valueMillis = segment.audioFadeOutMillis,
                            maxMillis = dur,
                            onSelect = { nextOut ->
                                val clampedOut = nextOut.coerceIn(0L, dur)
                                val clampedIn = segment.audioFadeInMillis.coerceAtMost((dur - clampedOut).coerceAtLeast(0L))
                                onVideoFadesChangeById(
                                    segment.id,
                                    segment.fadeInMillis,
                                    segment.fadeOutMillis,
                                    clampedIn,
                                    clampedOut,
                                )
                            },
                        )
                    }
                }

                if (onVideoAudioEnhanceChangeById != null) {
                    AudioEnhanceAndDuckingSection(
                        enhance = segment.audioEnhance,
                        onChangeEnhance = { nextEnh -> onVideoAudioEnhanceChangeById(segment.id, nextEnh) },
                    )
                }

                // 倍速选择（支持常规匀变速与曲线变速双向切换）
                InspectorCardGroup {
                    var curveSpeedTab by remember(segment.id) { mutableStateOf(segment.speedCurve != null) }
                    LaunchedEffect(segment.speedCurve != null) {
                        if (segment.speedCurve != null) curveSpeedTab = true
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("倍速"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (onVideoSpeedCurveChangeById != null) {
                                ProMiniChip(
                                    label = tr("常规"),
                                    selected = !curveSpeedTab,
                                    onClick = { curveSpeedTab = false },
                                )
                                ProMiniChip(
                                    label = tr("曲线"),
                                    selected = curveSpeedTab,
                                    onClick = { curveSpeedTab = true },
                                )
                            } else {
                                Text(
                                    text = formatSpeedLabel(segment.speed),
                                    color = EditorColors.Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TabularNumberStyle,
                                )
                            }
                        }
                    }
                    if (curveSpeedTab && onVideoSpeedCurveChangeById != null) {
                        SpeedCurveEditorSection(
                            sourceDurationMillis = (segment.outMillis - segment.inMillis).coerceAtLeast(1L),
                            speedCurve = segment.speedCurve,
                            onChangeCurve = { nextCurve -> onVideoSpeedCurveChangeById(segment.id, nextCurve) },
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            SPEED_PRESETS.forEach { preset ->
                                val selected = segment.speedCurve == null && abs(segment.speed - preset) < 0.01f
                                InspectorChip(
                                    label = formatSpeedLabel(preset),
                                    selected = selected,
                                    onClick = {
                                        if (segment.speedCurve != null) {
                                            onVideoSpeedCurveChangeById?.invoke(segment.id, null)
                                        }
                                        if (!selected) {
                                            onVideoAudioSpeedChangeById(segment.id, segment.volume, segment.muted, preset)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (onVideoTrimById != null) {
                var trimStepMillis by remember { mutableLongStateOf(1_000L) }
                key(segment.id) {
                    VideoTrimSection(
                        segment = segment,
                        stepMillis = trimStepMillis,
                        onSelectStepMillis = { trimStepMillis = it },
                        canResetTrim = canResetTrim,
                        onVideoTrimById = onVideoTrimById,
                        onVideoResetTrimById = onVideoResetTrimById,
                        onTextEditingChange = onTextEditingChange,
                    )
                }
            }
        }
    }

    val hasVideoFadeSection = segment is ClipSegment.Video && onVideoFadesChangeById != null
    val hasTransformSection = onTransformCommit != null
    val hasColorAdjustSection = onColorAdjustCommit != null
    val hasSubRecognizeSection = segment is ClipSegment.Video && onRecognizeSegmentSubtitles != null
    if (onToggleDisabledById != null || (segment is ClipSegment.Video && onToggleReverseById != null)) {
        InspectorCardGroup(showDivider = hasVideoFadeSection || hasTransformSection || hasColorAdjustSection || hasSubRecognizeSection) {
            if (segment is ClipSegment.Video && onToggleReverseById != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Replay,
                                contentDescription = null,
                                tint = if (segment.reversed) EditorColors.Accent else EditorColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(tr("视频倒放"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(tr("画面与音频从末尾向开头倒序播放"), color = EditorColors.TextTertiary, fontSize = 11.sp)
                    }
                    DesktopSwitch(
                        checked = segment.reversed,
                        onCheckedChange = { onToggleReverseById(segment.id) },
                    )
                }
            }
            if (onToggleDisabledById != null) {
                if (segment is ClipSegment.Video && onToggleReverseById != null) {
                    InspectorHairline()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.VisibilityOff,
                                contentDescription = null,
                                tint = if (segment.disabled) EditorColors.Danger else EditorColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(tr("隐藏片段 (V)"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(tr("预览跳过且成片导出时自动排除"), color = EditorColors.TextTertiary, fontSize = 11.sp)
                    }
                    DesktopSwitch(
                        checked = segment.disabled,
                        onCheckedChange = { onToggleDisabledById(segment.id) },
                    )
                }
            }
        }
    }

    if (hasVideoFadeSection) {
        val videoSegment = segment as ClipSegment.Video
        val fadesHandler = onVideoFadesChangeById!!
        val dur = videoSegment.durationMillis.coerceAtLeast(0L)
        InspectorCardGroup(showDivider = hasTransformSection || hasColorAdjustSection || hasSubRecognizeSection) {
            FadePresetRow(
                label = tr("画面淡入"),
                valueMillis = videoSegment.fadeInMillis,
                maxMillis = dur,
                onSelect = { nextIn ->
                    val clampedIn = nextIn.coerceIn(0L, dur)
                    val clampedOut = videoSegment.fadeOutMillis.coerceAtMost((dur - clampedIn).coerceAtLeast(0L))
                    fadesHandler(
                        videoSegment.id,
                        clampedIn,
                        clampedOut,
                        videoSegment.audioFadeInMillis,
                        videoSegment.audioFadeOutMillis,
                    )
                },
            )
            InspectorHairline()
            FadePresetRow(
                label = tr("画面淡出"),
                valueMillis = videoSegment.fadeOutMillis,
                maxMillis = dur,
                onSelect = { nextOut ->
                    val clampedOut = nextOut.coerceIn(0L, dur)
                    val clampedIn = videoSegment.fadeInMillis.coerceAtMost((dur - clampedOut).coerceAtLeast(0L))
                    fadesHandler(
                        videoSegment.id,
                        clampedIn,
                        clampedOut,
                        videoSegment.audioFadeInMillis,
                        videoSegment.audioFadeOutMillis,
                    )
                },
            )
        }
    }

    val segmentTransform = when (segment) {
        is ClipSegment.Video -> segment.transform
        is ClipSegment.Still -> segment.transform
    }
    val segmentColorAdjust = when (segment) {
        is ClipSegment.Video -> segment.colorAdjust
        is ClipSegment.Still -> segment.colorAdjust
    }
    val segmentKeyframes = when (segment) {
        is ClipSegment.Video -> segment.keyframes
        is ClipSegment.Still -> segment.keyframes
    }
    if (hasTransformSection) {
        key(segment.id) {
            VideoTransformSection(
                segmentId = segment.id,
                transform = segmentTransform,
                onPreview = onTransformPreview,
                onCommit = onTransformCommit!!,
                onPreviewCancel = onTransformPreviewCancel,
                showDivider = hasColorAdjustSection || hasSubRecognizeSection,
                segmentStartMs = offsetMs,
                segmentDurationMs = segment.durationMillis,
                keyframes = segmentKeyframes,
                onUpdateKeyframes = onSegmentKeyframesChangeById?.let { cb -> { kf -> cb(segment.id, kf) } },
                readPlayheadMs = readPlayheadMs,
                onSeekPlayhead = onSeekPlayhead,
            )
        }
    }
    if (hasColorAdjustSection) {
        key(segment.id) {
            VideoColorAdjustSection(
                segmentId = segment.id,
                colorAdjust = segmentColorAdjust,
                onPreview = onColorAdjustPreview,
                onCommit = onColorAdjustCommit!!,
                onPreviewCancel = onColorAdjustPreviewCancel,
                showDivider = hasSubRecognizeSection || (nextSegment != null && onEditTransitionOut != null),
                onImportCubeLut = onImportCubeLutById?.let { cb -> { cb(segment.id) } },
            )
        }
    }
    if (nextSegment != null && !segment.disabled && !nextSegment.disabled && onEditTransitionOut != null) {
        val activeTr = effectiveTransitionBetween(segment, nextSegment)
        val trSummary = activeTr?.let {
            "${tr(it.type.label)} · ${String.format(Locale.ROOT, "%.1fs", it.durationMillis / 1000.0)}"
        } ?: tr("无")
        InspectorCardGroup(showDivider = hasSubRecognizeSection) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(EditorDimens.RadiusControl)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onEditTransitionOut,
                    )
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("段尾转场"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "$trSummary ›",
                    color = if (activeTr != null) EditorColors.Accent else EditorColors.TextSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumberStyle,
                )
            }
        }
    }

    if (segment is ClipSegment.Video && onDetachAudioById != null) {
        InspectorCardGroup(showDivider = hasSubRecognizeSection) {
            InspectorMiniAction(
                icon = Icons.Default.MusicNote,
                label = tr("分离音频"),
                tooltip = tr("将此视频的音轨提取到独立音频轨，并将原视频静音"),
                enabled = true,
                onClick = { onDetachAudioById(segment.id) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (hasSubRecognizeSection) {
        val videoSegment = segment as ClipSegment.Video
        val recognizeAction = onRecognizeSegmentSubtitles!!
        InspectorCardGroup(showDivider = false) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("片段字幕"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (selectedSegmentHasSubtitles) tr("已有字幕") else tr("未识别"),
                    color = if (selectedSegmentHasSubtitles) EditorColors.Accent else EditorColors.TextSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InspectorMiniAction(
                    icon = Icons.Default.Subtitles,
                    label = if (subtitleRecognizing) tr("识别中…") else tr("识别当前片段"),
                    tooltip = tr("直连内置语音引擎识别第 {0} 段（{1}），保留其余段已有字幕", index + 1, timecode(videoSegment.durationMillis)),
                    enabled = !subtitleRecognizing,
                    onClick = { recognizeAction(videoSegment.id, false) },
                    modifier = Modifier.weight(1f),
                )
                if (selectedSegmentHasSubtitles) {
                    InspectorMiniAction(
                        icon = Icons.Default.Refresh,
                        label = tr("重识"),
                        tooltip = tr("忽略缓存，重新识别第 {0} 段字幕", index + 1),
                        enabled = !subtitleRecognizing,
                        onClick = { recognizeAction(videoSegment.id, true) },
                        modifier = Modifier.widthIn(min = 64.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoTransformSection(
    segmentId: String,
    transform: ClipTransformSettings,
    onPreview: ((segmentId: String, transform: ClipTransformSettings) -> Unit)?,
    onCommit: (segmentId: String, transform: ClipTransformSettings) -> Unit,
    onPreviewCancel: ((segmentId: String) -> Unit)? = null,
    showDivider: Boolean,
    segmentStartMs: Long = 0L,
    segmentDurationMs: Long = 0L,
    keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    onUpdateKeyframes: ((ClipKeyframes) -> Unit)? = null,
    readPlayheadMs: () -> Long = { segmentStartMs },
    onSeekPlayhead: ((Long) -> Unit)? = null,
) {
    var expanded by remember(segmentId) { mutableStateOf(!transform.isDefault || !keyframes.isEmpty) }
    var draft by remember(segmentId, transform) { mutableStateOf(sanitizeClipTransform(transform)) }
    val latestCancel by rememberUpdatedState(onPreviewCancel)
    DisposableEffect(segmentId) {
        onDispose { latestCancel?.invoke(segmentId) }
    }

    fun pushPreview(next: ClipTransformSettings) {
        val clean = sanitizeClipTransform(next)
        draft = clean
        onPreview?.invoke(segmentId, clean)
    }

    fun commit(next: ClipTransformSettings, autoKeyProp: KeyframeProperty? = null, autoKeyVal: Float? = null) {
        val clean = sanitizeClipTransform(next)
        draft = clean
        onCommit(segmentId, clean)
        if (autoKeyProp != null && autoKeyVal != null && onUpdateKeyframes != null && keyframes.hasTrack(autoKeyProp)) {
            val localMs = (readPlayheadMs() - segmentStartMs).coerceIn(0L, segmentDurationMs.coerceAtLeast(0L))
            onUpdateKeyframes(keyframes.withPoint(autoKeyProp, localMs, autoKeyVal, KeyframeEasing.EASE_IN_OUT))
        }
    }

    InspectorCardGroup(showDivider = showDivider) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(EditorDimens.RadiusControl)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = { expanded = !expanded },
                )
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (expanded) "▾" else "▸",
                    color = EditorColors.TextSecondary,
                    fontSize = 11.sp,
                )
                Text(
                    text = tr("画面变换"),
                    color = EditorColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!draft.isDefault) {
                    Text(
                        text = tr("已调整"),
                        color = EditorColors.Accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (!draft.isDefault) {
                Text(
                    text = tr("重置"),
                    color = EditorColors.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = { commit(ClipTransformSettings()) },
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(150)) + fadeIn(tween(120)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(100)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InspectorLabeledSlider(
                    label = tr("缩放"),
                    valueText = "${(draft.scale * 100f).roundToInt()}%",
                    value = draft.scale.coerceIn(0.1f, 4.0f),
                    valueRange = 0.1f..4.0f,
                    onValueChange = { pushPreview(draft.copy(scale = it)) },
                    onValueChangeFinished = { commit(draft, KeyframeProperty.SCALE, draft.scale) },
                    trailingHeader = onUpdateKeyframes?.let { cb ->
                        {
                            KeyframeDiamondControls(
                                property = KeyframeProperty.SCALE,
                                keyframes = keyframes,
                                segmentStartMs = segmentStartMs,
                                segmentDurationMs = segmentDurationMs,
                                currentValue = draft.scale,
                                readPlayheadMs = readPlayheadMs,
                                onUpdateKeyframes = cb,
                                onSeekPlayhead = onSeekPlayhead,
                            )
                        }
                    },
                )
                InspectorLabeledSlider(
                    label = tr("水平位置"),
                    valueText = formatSignedPercent(draft.offsetX),
                    value = draft.offsetX.coerceIn(-1f, 1f),
                    valueRange = -1f..1f,
                    onValueChange = { pushPreview(draft.copy(offsetX = it)) },
                    onValueChangeFinished = { commit(draft, KeyframeProperty.OFFSET_X, draft.offsetX) },
                    trailingHeader = onUpdateKeyframes?.let { cb ->
                        {
                            KeyframeDiamondControls(
                                property = KeyframeProperty.OFFSET_X,
                                keyframes = keyframes,
                                segmentStartMs = segmentStartMs,
                                segmentDurationMs = segmentDurationMs,
                                currentValue = draft.offsetX,
                                readPlayheadMs = readPlayheadMs,
                                onUpdateKeyframes = cb,
                                onSeekPlayhead = onSeekPlayhead,
                            )
                        }
                    },
                )
                InspectorLabeledSlider(
                    label = tr("垂直位置"),
                    valueText = formatSignedPercent(draft.offsetY),
                    value = draft.offsetY.coerceIn(-1f, 1f),
                    valueRange = -1f..1f,
                    onValueChange = { pushPreview(draft.copy(offsetY = it)) },
                    onValueChangeFinished = { commit(draft, KeyframeProperty.OFFSET_Y, draft.offsetY) },
                    trailingHeader = onUpdateKeyframes?.let { cb ->
                        {
                            KeyframeDiamondControls(
                                property = KeyframeProperty.OFFSET_Y,
                                keyframes = keyframes,
                                segmentStartMs = segmentStartMs,
                                segmentDurationMs = segmentDurationMs,
                                currentValue = draft.offsetY,
                                readPlayheadMs = readPlayheadMs,
                                onUpdateKeyframes = cb,
                                onSeekPlayhead = onSeekPlayhead,
                            )
                        }
                    },
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InspectorLabeledSlider(
                        label = tr("旋转"),
                        valueText = "${draft.rotationDeg.roundToInt()}°",
                        value = draft.rotationDeg.coerceIn(-180f, 180f),
                        valueRange = -180f..180f,
                        onValueChange = { pushPreview(draft.copy(rotationDeg = it)) },
                        onValueChangeFinished = { commit(draft, KeyframeProperty.ROTATION, draft.rotationDeg) },
                        trailingHeader = onUpdateKeyframes?.let { cb ->
                            {
                                KeyframeDiamondControls(
                                    property = KeyframeProperty.ROTATION,
                                    keyframes = keyframes,
                                    segmentStartMs = segmentStartMs,
                                    segmentDurationMs = segmentDurationMs,
                                    currentValue = draft.rotationDeg,
                                    readPlayheadMs = readPlayheadMs,
                                    onUpdateKeyframes = cb,
                                    onSeekPlayhead = onSeekPlayhead,
                                )
                            }
                        },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        InspectorChip(
                            label = "-90°",
                            selected = abs(draft.rotationDeg + 90f) < 0.5f,
                            onClick = { commit(draft.copy(rotationDeg = -90f), KeyframeProperty.ROTATION, -90f) },
                        )
                        InspectorChip(
                            label = "0°",
                            selected = abs(draft.rotationDeg) < 0.5f,
                            onClick = { commit(draft.copy(rotationDeg = 0f), KeyframeProperty.ROTATION, 0f) },
                        )
                        InspectorChip(
                            label = "+90°",
                            selected = abs(draft.rotationDeg - 90f) < 0.5f,
                            onClick = { commit(draft.copy(rotationDeg = 90f), KeyframeProperty.ROTATION, 90f) },
                        )
                        InspectorChip(
                            label = "180°",
                            selected = abs(abs(draft.rotationDeg) - 180f) < 0.5f,
                            onClick = { commit(draft.copy(rotationDeg = 180f), KeyframeProperty.ROTATION, 180f) },
                        )
                    }
                }
                InspectorLabeledSlider(
                    label = tr("不透明度"),
                    valueText = "${(draft.opacity * 100f).roundToInt()}%",
                    value = draft.opacity.coerceIn(0f, 1f),
                    valueRange = 0f..1f,
                    onValueChange = { pushPreview(draft.copy(opacity = it)) },
                    onValueChangeFinished = { commit(draft, KeyframeProperty.OPACITY, draft.opacity) },
                    trailingHeader = onUpdateKeyframes?.let { cb ->
                        {
                            KeyframeDiamondControls(
                                property = KeyframeProperty.OPACITY,
                                keyframes = keyframes,
                                segmentStartMs = segmentStartMs,
                                segmentDurationMs = segmentDurationMs,
                                currentValue = draft.opacity,
                                readPlayheadMs = readPlayheadMs,
                                onUpdateKeyframes = cb,
                                onSeekPlayhead = onSeekPlayhead,
                            )
                        }
                    },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    InspectorChip(
                        label = tr("水平翻转"),
                        selected = draft.flipH,
                        onClick = { commit(draft.copy(flipH = !draft.flipH)) },
                    )
                    InspectorChip(
                        label = tr("垂直翻转"),
                        selected = draft.flipV,
                        onClick = { commit(draft.copy(flipV = !draft.flipV)) },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("画布背景"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ClipBackgroundMode.entries.forEach { mode ->
                            InspectorChip(
                                label = tr(mode.label),
                                selected = draft.backgroundMode == mode,
                                onClick = {
                                    if (draft.backgroundMode != mode) {
                                        commit(draft.copy(backgroundMode = mode))
                                    }
                                },
                            )
                        }
                    }
                }
                Text(
                    text = tr("拖动预览画面可直接移动位置"),
                    color = EditorColors.TextTertiary,
                    fontSize = 10.5.sp,
                )
            }
        }
    }
}

@Composable
private fun VideoColorAdjustSection(
    segmentId: String,
    colorAdjust: ClipColorAdjust,
    onPreview: ((segmentId: String, colorAdjust: ClipColorAdjust) -> Unit)?,
    onCommit: (segmentId: String, colorAdjust: ClipColorAdjust) -> Unit,
    onPreviewCancel: ((segmentId: String) -> Unit)? = null,
    showDivider: Boolean,
    onImportCubeLut: (() -> Unit)? = null,
) {
    var expanded by remember(segmentId) { mutableStateOf(!colorAdjust.isDefault) }
    var draft by remember(segmentId, colorAdjust) { mutableStateOf(sanitizeClipColorAdjust(colorAdjust)) }
    val latestCancel by rememberUpdatedState(onPreviewCancel)
    DisposableEffect(segmentId) {
        onDispose { latestCancel?.invoke(segmentId) }
    }

    fun pushPreview(next: ClipColorAdjust) {
        val clean = sanitizeClipColorAdjust(next)
        draft = clean
        onPreview?.invoke(segmentId, clean)
    }

    fun commit(next: ClipColorAdjust) {
        val clean = sanitizeClipColorAdjust(next)
        draft = clean
        onCommit(segmentId, clean)
    }

    InspectorCardGroup(showDivider = showDivider) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(EditorDimens.RadiusControl)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = { expanded = !expanded },
                )
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (expanded) "▾" else "▸",
                    color = EditorColors.TextSecondary,
                    fontSize = 11.sp,
                )
                Text(
                    text = tr("基础调色"),
                    color = EditorColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!draft.isDefault) {
                    Text(
                        text = tr("已调整"),
                        color = EditorColors.Accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (!draft.isDefault) {
                Text(
                    text = tr("重置"),
                    color = EditorColors.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = { commit(ClipColorAdjust()) },
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(150)) + fadeIn(tween(120)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(100)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterLutPickerSection(
                    colorAdjust = draft,
                    onPreviewColor = { pushPreview(it) },
                    onCommitColor = { commit(it) },
                    onImportCubeLut = onImportCubeLut,
                )
                InspectorHairline()
                InspectorLabeledSlider(
                    label = tr("亮度"),
                    valueText = formatSignedInt((draft.brightness * 100f).roundToInt()),
                    value = draft.brightness.coerceIn(-1f, 1f),
                    valueRange = -1f..1f,
                    onValueChange = { pushPreview(draft.copy(brightness = it)) },
                    onValueChangeFinished = { commit(draft) },
                )
                InspectorLabeledSlider(
                    label = tr("对比度"),
                    valueText = formatSignedInt((draft.contrast * 100f).roundToInt()),
                    value = draft.contrast.coerceIn(-1f, 1f),
                    valueRange = -1f..1f,
                    onValueChange = { pushPreview(draft.copy(contrast = it)) },
                    onValueChangeFinished = { commit(draft) },
                )
                InspectorLabeledSlider(
                    label = tr("饱和度"),
                    valueText = formatSignedInt((draft.saturation * 100f).roundToInt()),
                    value = draft.saturation.coerceIn(-1f, 1f),
                    valueRange = -1f..1f,
                    onValueChange = { pushPreview(draft.copy(saturation = it)) },
                    onValueChangeFinished = { commit(draft) },
                )
                InspectorLabeledSlider(
                    label = tr("色温"),
                    valueText = formatSignedInt((draft.temperature * 100f).roundToInt()),
                    value = draft.temperature.coerceIn(-1f, 1f),
                    valueRange = -1f..1f,
                    onValueChange = { pushPreview(draft.copy(temperature = it)) },
                    onValueChangeFinished = { commit(draft) },
                )
                InspectorLabeledSlider(
                    label = tr("锐化"),
                    valueText = "${(draft.sharpen * 100f).roundToInt()}",
                    value = draft.sharpen.coerceIn(0f, 1f),
                    valueRange = 0f..1f,
                    onValueChange = { pushPreview(draft.copy(sharpen = it)) },
                    onValueChangeFinished = { commit(draft) },
                )
            }
        }
    }
}

@Composable
private fun InspectorLabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    trailingHeader: (@Composable () -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = EditorColors.TextSecondary, fontSize = 11.5.sp, maxLines = 1)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = valueText,
                    color = EditorColors.TextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumberStyle,
                    maxLines = 1,
                )
                trailingHeader?.invoke()
            }
        }
        InspectorSlimSlider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            activeColor = EditorColors.Accent,
            inactiveColor = EditorColors.Divider,
            thumbColor = EditorColors.TextPrimary,
            modifier = Modifier.fillMaxWidth().height(18.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransitionDetails(
    seamIndex: Int,
    prevSegment: ClipSegment,
    nextSegment: ClipSegment,
    onChange: (segmentId: String, transition: ClipTransition?) -> Unit,
    onBack: (() -> Unit)?,
) {
    val maxMs = maxTransitionMillisBetween(prevSegment.durationMillis, nextSegment.durationMillis)
    val rawTr = when (prevSegment) {
        is ClipSegment.Video -> prevSegment.transitionOut
        is ClipSegment.Still -> prevSegment.transitionOut
    }
    val cleanTr = sanitizeClipTransition(rawTr)
    val curType = cleanTr?.type ?: ClipTransitionType.NONE
    val curDurMs = (cleanTr?.durationMillis ?: DEFAULT_TRANSITION_MILLIS)
        .coerceIn(MIN_TRANSITION_MILLIS, maxOf(MIN_TRANSITION_MILLIS, maxMs))
    var draftDurMs by remember(prevSegment.id, curDurMs) { mutableLongStateOf(curDurMs) }

    InspectorCardGroup(showDivider = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("接缝转场"),
                color = EditorColors.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (onBack != null) {
                Text(
                    text = tr("返回片段"),
                    color = EditorColors.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = onBack,
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            text = tr("第 {0} 段 → 第 {1} 段", seamIndex + 1, seamIndex + 2),
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
    }

    if (maxMs < MIN_TRANSITION_MILLIS) {
        Text(
            text = tr("相邻片段过短（不足 0.4s），暂无法添加转场"),
            color = EditorColors.TextTertiary,
            fontSize = 11.5.sp,
        )
        return
    }

    InspectorCardGroup(showDivider = curType != ClipTransitionType.NONE) {
        Text(tr("转场类型"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ClipTransitionType.entries.forEach { type ->
                InspectorChip(
                    label = tr(type.label),
                    selected = curType == type,
                    onClick = {
                        if (type == ClipTransitionType.NONE) {
                            onChange(prevSegment.id, null)
                        } else {
                            val clamped = draftDurMs.coerceIn(MIN_TRANSITION_MILLIS, maxMs)
                            onChange(prevSegment.id, ClipTransition(type, clamped))
                        }
                    },
                )
            }
        }
    }

    if (curType != ClipTransitionType.NONE) {
        InspectorCardGroup(showDivider = false) {
            InspectorLabeledSlider(
                label = tr("转场时长"),
                valueText = "${String.format(Locale.ROOT, "%.1f", draftDurMs / 1000.0)}s",
                value = draftDurMs.toFloat().coerceIn(MIN_TRANSITION_MILLIS.toFloat(), maxMs.toFloat()),
                valueRange = MIN_TRANSITION_MILLIS.toFloat()..maxOf(MIN_TRANSITION_MILLIS + 10f, maxMs.toFloat()),
                onValueChange = { draftDurMs = it.roundToLong().coerceIn(MIN_TRANSITION_MILLIS, maxMs) },
                onValueChangeFinished = {
                    val snapped = ((draftDurMs / 50.0).roundToLong() * 50L).coerceIn(MIN_TRANSITION_MILLIS, maxMs)
                    draftDurMs = snapped
                    onChange(prevSegment.id, ClipTransition(curType, snapped))
                },
            )
            Text(
                text = tr("最大可用 {0}s · 居中过渡不影响字幕弹幕对齐", String.format(Locale.ROOT, "%.1f", maxMs / 1000.0)),
                color = EditorColors.TextTertiary,
                fontSize = 10.5.sp,
                style = TabularNumberStyle,
            )
            InspectorChip(
                label = tr("移除转场"),
                selected = false,
                onClick = { onChange(prevSegment.id, null) },
            )
        }
    }
}

private fun formatSignedPercent(v: Float): String {
    val pct = (v * 100f).roundToInt()
    return if (pct > 0) "+$pct%" else "$pct%"
}

private fun formatSignedInt(v: Int): String = if (v > 0) "+$v" else "$v"

internal fun clipExportBlockingReason(
    options: ClipExportOptions,
    language: AppLanguage = AppLanguage.ZH_CN,
): String? {
    if (!options.burnDanmaku) return null
    val hasType = options.includeNormalDanmaku || options.includeSuperChat || options.burnGiftBanners
    return if (hasType) null else I18nCatalog.tr(language, "已开启弹幕压制，请先在导出页勾选普通弹幕、SC 或礼物横幅中的至少一项")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FadePresetRow(
    label: String,
    valueMillis: Long,
    maxMillis: Long,
    onSelect: (Long) -> Unit,
) {
    val safeMax = maxMillis.coerceAtLeast(0L)
    val clampedValue = valueMillis.coerceIn(0L, safeMax)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = formatFadeLabel(clampedValue),
                color = if (clampedValue > 0L) EditorColors.Accent else EditorColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            FADE_PRESETS_MILLIS.forEach { preset ->
                val enabled = preset == 0L || preset <= safeMax
                val selected = enabled && abs(clampedValue - preset) <= 25L
                InspectorChip(
                    label = formatFadeLabel(preset),
                    selected = selected,
                    enabled = enabled,
                    onClick = {
                        if (!selected) onSelect(preset)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioSegmentDetails(
    audio: ClipAudioSegment,
    title: String,
    onVolumeMuteChange: ((audioId: String, volume: Float, muted: Boolean) -> Unit)?,
    onFadesChange: ((audioId: String, fadeInMillis: Long, fadeOutMillis: Long) -> Unit)?,
    onStartChange: ((audioId: String, startAtMillis: Long) -> Unit)?,
    onDisabledChange: ((audioId: String, disabled: Boolean) -> Unit)?,
    onEnhanceChange: ((audioId: String, enhance: ClipAudioEnhance) -> Unit)? = null,
    onDuckingChange: ((audioId: String, ducking: ClipAudioDucking) -> Unit)? = null,
    onKeyframesChange: ((audioId: String, keyframes: ClipKeyframes) -> Unit)? = null,
    readPlayheadMs: () -> Long = { audio.startAtMillis },
    onSeekPlayhead: ((Long) -> Unit)? = null,
) {
    val displayTitle = title.ifBlank { audio.source.ref.substringAfterLast('/') }
    val hasStart = onStartChange != null
    val hasVolume = onVolumeMuteChange != null
    val hasFades = onFadesChange != null
    val hasDisabled = onDisabledChange != null

    InspectorCardGroup(showDivider = hasStart || hasVolume || hasFades || hasDisabled) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = EditorColors.Accent,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = tr("独立音频"),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        InfoRow(tr("素材"), displayTitle)
        InfoRow(tr("成片时长"), tr("{0} 秒", String.format(Locale.ROOT, "%.2f", audio.durationMillis / 1000.0)))
        InfoBlockRow(
            label = tr("素材区间"),
            value = "${formatVideoTrimTimecode(audio.inMillis)} → ${formatVideoTrimTimecode(audio.outMillis)}",
        )
    }

    if (onStartChange != null) {
        InspectorCardGroup(showDivider = hasVolume || hasFades || hasDisabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("时间线起点"),
                    color = EditorColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = formatVideoTrimTimecode(audio.startAtMillis),
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TabularNumberStyle,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                AUDIO_START_STEP_DELTAS.forEach { (deltaMs, label) ->
                    InspectorChip(
                        label = label,
                        selected = false,
                        enabled = deltaMs > 0L || audio.startAtMillis > 0L,
                        onClick = {
                            onStartChange(audio.id, (audio.startAtMillis + deltaMs).coerceAtLeast(0L))
                        },
                    )
                }
                InspectorChip(
                    label = "0s",
                    selected = audio.startAtMillis == 0L,
                    enabled = audio.startAtMillis > 0L,
                    onClick = { onStartChange(audio.id, 0L) },
                )
            }
        }
    }

    if (onVolumeMuteChange != null) {
        InspectorCardGroup(showDivider = hasFades || hasDisabled) {
            var draftVolume by remember(audio.id, audio.volume, audio.muted) {
                mutableStateOf<Float?>(null)
            }
            var draftMuted by remember(audio.id, audio.volume, audio.muted) {
                mutableStateOf<Boolean?>(null)
            }
            val shownVol = draftVolume ?: audio.volume
            val shownMuted = draftMuted ?: audio.muted
            val effectiveVolume = if (shownMuted) 0f else shownVol
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("音量"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onKeyframesChange != null) {
                        KeyframeDiamondControls(
                            property = KeyframeProperty.VOLUME,
                            keyframes = audio.keyframes,
                            segmentStartMs = audio.startAtMillis,
                            segmentDurationMs = audio.durationMillis,
                            currentValue = effectiveVolume,
                            readPlayheadMs = readPlayheadMs,
                            onUpdateKeyframes = { kf -> onKeyframesChange(audio.id, kf) },
                            onSeekPlayhead = onSeekPlayhead,
                        )
                    }
                    Text(
                        text = if (shownMuted) tr("已静音") else "${(shownVol * 100f).roundToInt()}%",
                        color = if (shownMuted) EditorColors.Danger else EditorColors.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TabularNumberStyle,
                    )
                    if (shownMuted || abs(shownVol - 1f) > 0.01f) {
                        val resetVolInteraction = remember { MutableInteractionSource() }
                        val resetVolHovered by resetVolInteraction.collectIsHoveredAsState()
                        AppTooltip(tr("重置为 100% 音量")) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(EditorDimens.RadiusControl)
                                    .background(if (resetVolHovered) EditorColors.Hover else EditorColors.Raised)
                                    .hoverable(resetVolInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = resetVolInteraction,
                                        indication = null,
                                        role = Role.Button,
                                    ) {
                                        draftVolume = null
                                        draftMuted = null
                                        onVolumeMuteChange(audio.id, 1f, false)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = tr("重置音量"),
                                    tint = EditorColors.TextSecondary,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                    val muteInteraction = remember { MutableInteractionSource() }
                    val muteHovered by muteInteraction.collectIsHoveredAsState()
                    AppTooltip(if (shownMuted) tr("取消静音") else tr("静音")) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(
                                    when {
                                        shownMuted -> EditorColors.Danger.copy(alpha = if (muteHovered) 0.24f else 0.16f)
                                        muteHovered -> EditorColors.Hover
                                        else -> EditorColors.Raised
                                    },
                                )
                                .hoverable(muteInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = muteInteraction,
                                    indication = null,
                                    role = Role.Switch,
                                ) {
                                    draftVolume = null
                                    draftMuted = null
                                    onVolumeMuteChange(audio.id, audio.volume, !audio.muted)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (shownMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (shownMuted) tr("取消静音") else tr("静音"),
                                tint = if (shownMuted) EditorColors.Danger else EditorColors.TextPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            InspectorSlimSlider(
                value = effectiveVolume.coerceIn(0f, 2f),
                onValueChange = { nextVol ->
                    val snapped = ((nextVol * 20f).roundToInt() / 20f).coerceIn(0f, 2f)
                    val nextMuted = snapped <= 0.001f
                    val storedVol = if (nextMuted) (draftVolume ?: audio.volume).coerceAtLeast(0.05f) else snapped
                    draftVolume = storedVol
                    draftMuted = nextMuted
                },
                onValueChangeFinished = {
                    val finalVol = draftVolume
                    val finalMuted = draftMuted
                    draftVolume = null
                    draftMuted = null
                    if (finalVol != null && finalMuted != null &&
                        (finalVol != audio.volume || finalMuted != audio.muted)
                    ) {
                        onVolumeMuteChange(audio.id, finalVol, finalMuted)
                        if (onKeyframesChange != null && audio.keyframes.hasTrack(KeyframeProperty.VOLUME)) {
                            val localMs = (readPlayheadMs() - audio.startAtMillis).coerceIn(0L, audio.durationMillis)
                            val effVal = if (finalMuted) 0f else finalVol
                            onKeyframesChange(
                                audio.id,
                                audio.keyframes.withPoint(KeyframeProperty.VOLUME, localMs, effVal, KeyframeEasing.EASE_IN_OUT),
                            )
                        }
                    }
                },
                valueRange = 0f..2f,
                activeColor = if (shownMuted) EditorColors.TextSecondary else EditorColors.Accent,
                inactiveColor = EditorColors.Hover,
                thumbColor = if (shownMuted) EditorColors.TextSecondary else EditorColors.TextPrimary,
                modifier = Modifier.fillMaxWidth().height(18.dp),
            )
        }
    }

    if (onFadesChange != null) {
        val dur = audio.durationMillis.coerceAtLeast(0L)
        InspectorCardGroup(showDivider = hasDisabled) {
            FadePresetRow(
                label = tr("音频淡入"),
                valueMillis = audio.fadeInMillis,
                maxMillis = dur,
                onSelect = { nextIn ->
                    val clampedIn = nextIn.coerceIn(0L, dur)
                    val clampedOut = audio.fadeOutMillis.coerceAtMost((dur - clampedIn).coerceAtLeast(0L))
                    onFadesChange(audio.id, clampedIn, clampedOut)
                },
            )
            InspectorHairline()
            FadePresetRow(
                label = tr("音频淡出"),
                valueMillis = audio.fadeOutMillis,
                maxMillis = dur,
                onSelect = { nextOut ->
                    val clampedOut = nextOut.coerceIn(0L, dur)
                    val clampedIn = audio.fadeInMillis.coerceAtMost((dur - clampedOut).coerceAtLeast(0L))
                    onFadesChange(audio.id, clampedIn, clampedOut)
                },
            )
        }
    }

    if (onEnhanceChange != null || onDuckingChange != null) {
        AudioEnhanceAndDuckingSection(
            enhance = audio.audioEnhance,
            onChangeEnhance = { nextEnh -> onEnhanceChange?.invoke(audio.id, nextEnh) },
            ducking = if (onDuckingChange != null) audio.ducking else null,
            onChangeDucking = onDuckingChange?.let { cb -> { nextDuck -> cb(audio.id, nextDuck) } },
        )
    }

    if (onDisabledChange != null) {
        InspectorCardGroup(showDivider = false) {
            InspectorSwitchRow(
                title = tr("禁用音频"),
                subtitle = tr("预览跳过且成片导出时自动排除"),
                checked = audio.disabled,
                onCheckedChange = { onDisabledChange(audio.id, it) },
            )
        }
    }
}

@Composable
private fun InspectorFooterActions(
    onJumpTo: () -> Unit,
    onDelete: () -> Unit,
    jumpEnabled: Boolean = true,
    deleteEnabled: Boolean = true,
) {
    // 对称等高扁平底栏：窄宽时自动纵向堆叠，980×640 最小窗口下绝不裁切文字
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (maxWidth >= 176.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InspectorFlatButton(
                    onClick = onJumpTo,
                    enabled = jumpEnabled,
                    modifier = Modifier.weight(1f).height(28.dp),
                ) {
                    Text(tr("跳到此段"), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                InspectorFlatButton(
                    onClick = onDelete,
                    enabled = deleteEnabled,
                    danger = true,
                    modifier = Modifier.weight(1f).height(28.dp),
                ) {
                    Text(tr("删除这一段"), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InspectorFlatButton(
                    onClick = onJumpTo,
                    enabled = jumpEnabled,
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                ) {
                    Text(tr("跳到此段"), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                InspectorFlatButton(
                    onClick = onDelete,
                    enabled = deleteEnabled,
                    danger = true,
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                ) {
                    Text(tr("删除这一段"), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun StillDurationSection(
    segment: ClipSegment.Still,
    onStillDurationChange: (Long) -> Unit,
    onStillDurationChangeById: ((segmentId: String, millis: Long) -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
) {
    val currentSegment by rememberUpdatedState(segment)
    val currentOnLegacyChange by rememberUpdatedState(onStillDurationChange)
    val currentOnByIdChange by rememberUpdatedState(onStillDurationChangeById)
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    var text by remember(segment.id, segment.durationMillis) {
        mutableStateOf(formatStillSecondsInput(segment.durationMillis))
    }
    var dirtyInput by remember(segment.id, segment.durationMillis) { mutableStateOf(false) }
    var wasFocused by remember(segment.id) { mutableStateOf(false) }
    var focused by remember(segment.id) { mutableStateOf(false) }

    fun applyDuration(targetId: String, millis: Long) {
        val clamped = millis.coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
        val byId = currentOnByIdChange
        if (byId != null) {
            byId(targetId, clamped)
        } else {
            currentOnLegacyChange(clamped)
        }
    }

    // 本实例只服务于创建它的那一个片段（外层 key(segment.id) 保证），显式捕获其 id，
    // 卸载时的收尾提交绝不依赖会被新选中片段刷新的 currentSegment.id。
    val ownerId = remember { segment.id }
    val focusManager = LocalFocusManager.current

    fun commitStillDuration() {
        val latest = currentSegment
        if (!dirtyInput) {
            // 未发生用户输入时绝不写回，防止失焦误截断毫秒精度并污染撤销栈
            return
        }
        val parsed = parseStillDurationMillis(text)
        dirtyInput = false
        if (parsed != null) {
            text = formatStillSecondsInput(parsed)
            if (latest.id == ownerId && parsed != latest.durationMillis) {
                applyDuration(ownerId, parsed)
            }
        } else if (latest.id == ownerId) {
            text = formatStillSecondsInput(latest.durationMillis)
        }
    }

    fun cancelStillInput() {
        dirtyInput = false
        text = formatStillSecondsInput(currentSegment.durationMillis)
    }

    DisposableEffect(ownerId) {
        onDispose {
            if (dirtyInput) {
                commitStillDuration()
            }
            currentOnTextEditingChange(false)
        }
    }

    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("显示时长（秒）"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                InspectorChip(
                    label = "-1s",
                    selected = false,
                    onClick = {
                        val base = if (dirtyInput) {
                            parseStillDurationMillis(text) ?: currentSegment.durationMillis
                        } else {
                            currentSegment.durationMillis
                        }
                        val nextMillis = (base - 1_000L).coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
                        dirtyInput = false
                        text = formatStillSecondsInput(nextMillis)
                        applyDuration(ownerId, nextMillis)
                    },
                )
                InspectorChip(
                    label = "+1s",
                    selected = false,
                    onClick = {
                        val base = if (dirtyInput) {
                            parseStillDurationMillis(text) ?: currentSegment.durationMillis
                        } else {
                            currentSegment.durationMillis
                        }
                        val nextMillis = (base + 1_000L).coerceIn(ClipProject.MIN_STILL_MILLIS, ClipProject.MAX_STILL_MILLIS)
                        dirtyInput = false
                        text = formatStillSecondsInput(nextMillis)
                        applyDuration(ownerId, nextMillis)
                    },
                )
            }
        }

        val inputStyle = TabularNumberStyle.copy(
            fontFamily = DesktopFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = EditorColors.TextPrimary,
        )
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val cleaned = sanitizeSecondsInput(raw)
                if (cleaned != text) {
                    text = cleaned
                    dirtyInput = true
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                commitStillDuration()
                focusManager.clearFocus()
            }),
            textStyle = inputStyle,
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { state ->
                    val isNowFocused = state.isFocused
                    if (wasFocused && !isNowFocused) {
                        commitStillDuration()
                    }
                    wasFocused = isNowFocused
                    focused = isNowFocused
                    currentOnTextEditingChange(isNowFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            commitStillDuration()
                            focusManager.clearFocus()
                            true
                        }
                        Key.Escape -> {
                            cancelStillInput()
                            focusManager.clearFocus()
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 30.dp)
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.InputBackground)
                        .then(
                            if (focused) {
                                Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    inner()
                }
            },
        )
        Text(
            text = tr("范围 {0} 秒 .. {1} 分钟（支持小数秒）", ClipProject.MIN_STILL_MILLIS / 1000, ClipProject.MAX_STILL_MILLIS / 1000 / 60),
            color = EditorColors.TextTertiary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun VideoTrimSection(
    segment: ClipSegment.Video,
    stepMillis: Long,
    onSelectStepMillis: (Long) -> Unit,
    canResetTrim: Boolean,
    onVideoTrimById: (segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit,
    onVideoResetTrimById: ((segmentId: String) -> Unit)?,
    onTextEditingChange: (Boolean) -> Unit,
) {
    val stepLabel = VIDEO_TRIM_STEP_CHOICES.firstOrNull { it.first == stepMillis }?.second ?: "1s"
    var inFocused by remember(segment.id) { mutableStateOf(false) }
    var outFocused by remember(segment.id) { mutableStateOf(false) }
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    LaunchedEffect(inFocused, outFocused) {
        currentOnTextEditingChange(inFocused || outFocused)
    }
    DisposableEffect(segment.id) {
        onDispose { currentOnTextEditingChange(false) }
    }

    InspectorCardGroup {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("区间精调"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            if (onVideoResetTrimById != null && canResetTrim) {
                AppTooltip(tr("恢复到该素材完整起止范围")) {
                    InspectorChip(
                        label = tr("恢复全长"),
                        selected = false,
                        onClick = { onVideoResetTrimById(segment.id) },
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(tr("步长"), color = EditorColors.TextSecondary, fontSize = 11.5.sp)
            Spacer(Modifier.weight(1f))
            VIDEO_TRIM_STEP_CHOICES.forEach { (ms, label) ->
                InspectorChip(
                    label = label,
                    selected = stepMillis == ms,
                    onClick = { onSelectStepMillis(ms) },
                    modifier = Modifier.testTag("inspector-trim-step-$label"),
                )
            }
        }
        VideoTrimEdgeRow(
            label = tr("入点"),
            segment = segment,
            edge = TrimEdge.LEFT,
            valueMillis = segment.inMillis,
            stepMillis = stepMillis,
            stepLabel = stepLabel,
            tagPrefix = "inspector-trim-in",
            onVideoTrimById = onVideoTrimById,
            onFocusChanged = { inFocused = it },
        )
        VideoTrimEdgeRow(
            label = tr("出点"),
            segment = segment,
            edge = TrimEdge.RIGHT,
            valueMillis = segment.outMillis,
            stepMillis = stepMillis,
            stepLabel = stepLabel,
            tagPrefix = "inspector-trim-out",
            onVideoTrimById = onVideoTrimById,
            onFocusChanged = { outFocused = it },
        )
        Text(
            text = tr("可直输秒数（如 12.5）或时间码（如 01:30）"),
            color = EditorColors.TextTertiary,
            fontSize = 11.sp,
            style = TabularNumberStyle,
        )
    }
}

@Composable
private fun VideoTrimEdgeRow(
    label: String,
    segment: ClipSegment.Video,
    edge: TrimEdge,
    valueMillis: Long,
    stepMillis: Long,
    stepLabel: String,
    tagPrefix: String,
    onVideoTrimById: (segmentId: String, edge: TrimEdge, deltaMillis: Long) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
) {
    val currentSegment by rememberUpdatedState(segment)
    val currentOnTrim by rememberUpdatedState(onVideoTrimById)
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    val ownerId = remember { segment.id }
    val focusManager = LocalFocusManager.current

    var text by remember(segment.id, valueMillis) {
        mutableStateOf(formatVideoTrimTimecode(valueMillis))
    }
    var dirtyInput by remember(segment.id, valueMillis) { mutableStateOf(false) }
    var wasFocused by remember(segment.id) { mutableStateOf(false) }
    var focused by remember(segment.id) { mutableStateOf(false) }

    fun currentEdgeMillis(seg: ClipSegment.Video): Long =
        if (edge == TrimEdge.LEFT) seg.inMillis else seg.outMillis

    fun commitTrimInput() {
        val latest = currentSegment
        if (!dirtyInput) return
        val raw = text
        dirtyInput = false
        val currentMs = currentEdgeMillis(latest)
        val parsed = parseVideoTrimMillis(raw)
        // 先还原为当前真实值；若父层接受/钳位到新位置，随后的重组会自动刷新为新时间码，
        // 若已触达素材时长边界而未变化，也不会残留越界假值。
        text = formatVideoTrimTimecode(currentMs)
        if (parsed != null && latest.id == ownerId) {
            val delta = computeVideoTrimTargetDeltaMillis(latest, edge, parsed)
            if (delta != 0L) {
                currentOnTrim(ownerId, edge, delta)
            }
        }
    }

    fun cancelTrimInput() {
        dirtyInput = false
        text = formatVideoTrimTimecode(currentEdgeMillis(currentSegment))
    }

    fun applyStep(signedStepMillis: Long) {
        val latest = currentSegment
        val currentMs = currentEdgeMillis(latest)
        val baseMs = if (dirtyInput) {
            dirtyInput = false
            val parsed = parseVideoTrimMillis(text)
            text = formatVideoTrimTimecode(currentMs)
            parsed ?: currentMs
        } else {
            currentMs
        }
        val target = baseMs + signedStepMillis
        val delta = computeVideoTrimTargetDeltaMillis(latest, edge, target)
        if (delta != 0L && latest.id == ownerId) {
            currentOnTrim(ownerId, edge, delta)
        }
    }

    DisposableEffect(ownerId) {
        onDispose {
            if (dirtyInput) {
                commitTrimInput()
            }
            currentOnFocusChanged(false)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = EditorColors.TextSecondary, fontSize = 11.5.sp, maxLines = 1)
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val cleaned = sanitizeVideoTrimInput(raw).take(12)
                if (cleaned != text) {
                    text = cleaned
                    dirtyInput = true
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (dirtyInput) {
                    commitTrimInput()
                } else {
                    focusManager.clearFocus()
                }
            }),
            textStyle = TabularNumberStyle.copy(
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .weight(1f)
                .testTag("$tagPrefix-input")
                .onFocusChanged { state ->
                    val isNowFocused = state.isFocused
                    if (wasFocused && !isNowFocused) {
                        commitTrimInput()
                    }
                    wasFocused = isNowFocused
                    focused = isNowFocused
                    currentOnFocusChanged(isNowFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            if (dirtyInput) {
                                commitTrimInput()
                            } else {
                                focusManager.clearFocus()
                            }
                            true
                        }
                        Key.Escape -> {
                            cancelTrimInput()
                            focusManager.clearFocus()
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
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.InputBackground)
                        .then(
                            if (focused) {
                                Modifier.border(1.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    inner()
                }
            },
        )
        InspectorChip(
            label = "−",
            selected = false,
            onClick = { applyStep(-stepMillis) },
            modifier = Modifier
                .semantics { contentDescription = "$label -$stepLabel" }
                .testTag("$tagPrefix-minus"),
        )
        InspectorChip(
            label = "+",
            selected = false,
            onClick = { applyStep(stepMillis) },
            modifier = Modifier
                .semantics { contentDescription = "$label +$stepLabel" }
                .testTag("$tagPrefix-plus"),
        )
    }
}

@Composable
private fun InspectorFlatButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        !enabled -> EditorColors.Raised.copy(alpha = 0.45f)
        danger && hovered -> EditorColors.Danger.copy(alpha = 0.16f)
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val ink = when {
        !enabled -> EditorColors.TextTertiary
        danger -> EditorColors.Danger
        else -> EditorColors.TextPrimary
    }
    Row(
        modifier = modifier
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
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides ink,
        ) {
            content()
        }
    }
}

@Composable
private fun InspectorAccentButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        !enabled -> EditorColors.Raised
        hovered -> androidx.compose.ui.graphics.lerp(EditorColors.Accent, Color.Black, if (EditorColors.isDark) 0.08f else 0.14f)
        else -> EditorColors.Accent
    }
    val ink = if (enabled) EditorColors.OnAccent else EditorColors.TextTertiary
    Row(
        modifier = modifier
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
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides ink,
        ) {
            content()
        }
    }
}

@Composable
private fun InspectorMiniAction(
    icon: ImageVector,
    label: String,
    tooltip: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        !enabled -> EditorColors.Raised.copy(alpha = 0.45f)
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    Box(modifier = modifier) {
        AppTooltip(tooltip) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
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
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                val ink = if (enabled) EditorColors.TextPrimary else EditorColors.TextTertiary
                Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
                Text(label, color = ink, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun InspectorChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        !enabled -> EditorColors.Raised.copy(alpha = 0.45f)
        selected -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val ink = when {
        !enabled -> EditorColors.TextTertiary
        selected -> EditorColors.Accent
        else -> EditorColors.TextPrimary
    }
    Box(
        modifier = modifier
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
            .padding(horizontal = 7.dp, vertical = 3.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun InspectorCardGroup(
    showDivider: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
        if (showDivider) {
            HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
        }
    }
}

@Composable
private fun InspectorHairline() {
    HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = EditorColors.TextSecondary,
            fontSize = 11.5.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 宽文本参数（如起止时间码区间）独立成行展示，980×640 窄宽下不触发省略号截断。 */
@Composable
private fun InfoBlockRow(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = EditorColors.TextSecondary,
            fontSize = 11.5.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = EditorColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 剪映式细轨滑块（3dp 轨道 + 圆形游标，与预览进度条和时间轴缩放条风格一致）。 */
@Composable
private fun InspectorSlimSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    activeColor: Color,
    inactiveColor: Color,
    thumbColor: Color,
    modifier: Modifier = Modifier,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val latestValue by rememberUpdatedState(value)
    val latestChange by rememberUpdatedState(onValueChange)
    val latestFinished by rememberUpdatedState(onValueChangeFinished)
    val keyStep = (span / 40f).coerceAtLeast(0.05f)

    fun emitAt(x: Float, widthPx: Float, thumbPadPx: Float) {
        val usable = (widthPx - thumbPadPx * 2f).coerceAtLeast(1f)
        val f = ((x - thumbPadPx) / usable).coerceIn(0f, 1f)
        latestChange(valueRange.start + f * span)
    }

    Canvas(
        modifier = modifier
            .hoverable(interaction)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.DirectionLeft, Key.DirectionDown -> {
                        latestChange((latestValue - keyStep).coerceIn(valueRange.start, valueRange.endInclusive))
                        latestFinished()
                        true
                    }
                    Key.DirectionRight, Key.DirectionUp -> {
                        latestChange((latestValue + keyStep).coerceIn(valueRange.start, valueRange.endInclusive))
                        latestFinished()
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(valueRange.start, valueRange.endInclusive), valueRange)
                setProgress { target ->
                    latestChange(target.coerceIn(valueRange.start, valueRange.endInclusive))
                    latestFinished()
                    true
                }
            }
            .pointerInput(valueRange) {
                val padPx = 5.5.dp.toPx()
                detectTapGestures { offset ->
                    emitAt(offset.x, size.width.toFloat(), padPx)
                    latestFinished()
                }
            }
            .pointerInput(valueRange) {
                val padPx = 5.5.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        emitAt(offset.x, size.width.toFloat(), padPx)
                    },
                    onDragEnd = {
                        dragging = false
                        latestFinished()
                    },
                    onDragCancel = {
                        dragging = false
                        latestFinished()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        emitAt(change.position.x, size.width.toFloat(), padPx)
                    },
                )
            },
    ) {
        val active = hovered || dragging || focused
        val startX = 5.5.dp.toPx()
        val thumbR = if (active) 5.5.dp.toPx() else 4.5.dp.toPx()
        val trackH = 3.dp.toPx()
        val trackY = (size.height - trackH) / 2f
        val usableW = (size.width - startX * 2f).coerceAtLeast(1f)
        val thumbX = startX + usableW * fraction
        val r = CornerRadius(trackH / 2f, trackH / 2f)

        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(startX, trackY),
            size = Size(usableW, trackH),
            cornerRadius = r,
        )
        if (fraction > 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(startX, trackY),
                size = Size((usableW * fraction).coerceAtLeast(trackH), trackH),
                cornerRadius = r,
            )
        }
        if (focused) {
            drawCircle(
                color = activeColor.copy(alpha = 0.28f),
                radius = thumbR + 3.dp.toPx(),
                center = Offset(thumbX, size.height / 2f),
            )
        }
        drawCircle(
            color = if (active) activeColor else thumbColor,
            radius = thumbR,
            center = Offset(thumbX, size.height / 2f),
        )
    }
}
