package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import com.liverec.desktop.ui.components.DesktopSegmentedControl
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.analysis.AiHighlightsAvailability
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MarkerMutationResult
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.DanmakuBurnOptions
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppFeedbackToastHost
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.DesktopFeedbackTone
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.FeedbackMessage
import com.liverec.desktop.ui.components.HighlightAnalysisDialog
import com.liverec.desktop.ui.components.PlatformBadge
import com.liverec.desktop.ui.components.StreamerAvatar
import com.liverec.desktop.ui.components.SubtitleDialog
import com.liverec.desktop.ui.components.ThumbnailCache
import com.liverec.desktop.ui.components.VideoDurationBadge
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LibraryStrings
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.roomLabelsOf
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.RRect
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

internal data class BurnDanmakuLayerCounts(
    val normal: Int,
    val gifts: Int,
    val superChat: Int,
)

internal data class BurnDanmakuDialogState(
    val summary: SessionSummary,
    val counts: BurnDanmakuLayerCounts,
)

@Composable
internal fun BurnDanmakuOptionsDialog(
    counts: BurnDanmakuLayerCounts,
    onDismiss: () -> Unit,
    onStart: (DanmakuBurnOptions) -> Unit,
    initialDisplayMode: com.liverec.desktop.data.DanmakuDisplayMode =
        com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()?.danmakuStyle?.displayMode
            ?: com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING,
) {
    val strings = LocalAppStrings.current
    val ls = strings.library
    val language = LocalAppLanguage.current
    var selectedMode by remember(counts, initialDisplayMode) { mutableStateOf(initialDisplayMode) }
    var includeNormal by remember(counts) { mutableStateOf(counts.normal > 0) }
    var includeGiftBanners by remember(counts) { mutableStateOf(counts.gifts > 0) }
    var includeSuperChat by remember(counts) { mutableStateOf(counts.superChat > 0) }
    val canStart = (includeNormal && counts.normal > 0) ||
        (includeGiftBanners && counts.gifts > 0) ||
        (includeSuperChat && counts.superChat > 0)
    val isChatStream = selectedMode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM
    val normalLabel = if (isChatStream) I18nCatalog.tr(language, "聊天消息") else ls.burnLayerNormal
    val giftLabel = if (isChatStream) I18nCatalog.tr(language, "礼物与舰长") else ls.burnLayerGifts

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = ls.burnDialogTitle,
                color = AppleColors.LabelPrimary,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = ls.burnDialogSubtitle,
                    color = AppleColors.LabelSecondary,
                    fontSize = 12.5.sp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = tr("弹幕模式"),
                        color = AppleColors.LabelSecondary,
                        fontSize = 12.sp,
                    )
                    DesktopSegmentedControl(
                        options = listOf(
                            com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING,
                            com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM,
                        ),
                        selected = selectedMode,
                        labelFor = { mode ->
                            if (mode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM) {
                                I18nCatalog.tr(language, "右侧聊天流")
                            } else {
                                I18nCatalog.tr(language, "传统滚动")
                            }
                        },
                        onSelect = { selectedMode = it },
                        fillWidth = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                BurnDanmakuOptionRow(ls.burnOptionCount(normalLabel, counts.normal), counts.normal > 0, includeNormal) {
                    includeNormal = it
                }
                BurnDanmakuOptionRow(ls.burnOptionCount(giftLabel, counts.gifts), counts.gifts > 0, includeGiftBanners) {
                    includeGiftBanners = it
                }
                BurnDanmakuOptionRow(ls.burnOptionCount(ls.burnLayerSuperChat, counts.superChat), counts.superChat > 0, includeSuperChat) {
                    includeSuperChat = it
                }
            }
        },
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    onStart(
                        DanmakuBurnOptions(
                            includeNormal = includeNormal,
                            includeGiftBanners = includeGiftBanners,
                            includeSuperChat = includeSuperChat,
                            displayMode = selectedMode,
                        ),
                    )
                },
                enabled = canStart,
            ) {
                Text(ls.burnStartButton)
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) {
                Text(strings.actionCancel)
            }
        },
        containerColor = AppleColors.PopoverSurface,
    )
}

@Composable
private fun BurnDanmakuOptionRow(
    text: String,
    available: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppDimens.RadiusControl)
            .then(
                if (available) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onCheckedChange(!checked) }
                } else {
                    Modifier
                },
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange, enabled = available)
        Text(
            text = text,
            color = if (available) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
            fontSize = 12.sp,
        )
    }
}

private class SessionDetailShadowPaints private constructor(
    val primaryPaint: SkiaPaint,
    val primaryMask: MaskFilter,
    val accentPaint: SkiaPaint,
    val accentMask: MaskFilter,
) : RememberObserver {
    @Volatile
    var isClosed: Boolean = false
        private set

    override fun onRemembered() = Unit

    override fun onForgotten() {
        close()
    }

    override fun onAbandoned() {
        close()
    }

    fun close() {
        if (isClosed) return
        isClosed = true
        runCatching { primaryPaint.close() }
        runCatching { primaryMask.close() }
        runCatching { accentPaint.close() }
        runCatching { accentMask.close() }
    }

    companion object {
        fun create(
            primaryBlurPx: Float,
            primaryColorArgb: Int,
            accentBlurPx: Float,
            accentColorArgb: Int,
        ): SessionDetailShadowPaints {
            var primaryMask: MaskFilter? = null
            var primaryPaint: SkiaPaint? = null
            var accentMask: MaskFilter? = null
            var accentPaint: SkiaPaint? = null
            try {
                primaryMask = MaskFilter.makeBlur(FilterBlurMode.NORMAL, primaryBlurPx)
                primaryPaint = SkiaPaint().apply {
                    isAntiAlias = true
                    color = primaryColorArgb
                    maskFilter = primaryMask
                }
                accentMask = MaskFilter.makeBlur(FilterBlurMode.NORMAL, accentBlurPx)
                accentPaint = SkiaPaint().apply {
                    isAntiAlias = true
                    color = accentColorArgb
                    maskFilter = accentMask
                }
                return SessionDetailShadowPaints(primaryPaint, primaryMask, accentPaint, accentMask)
            } catch (t: Throwable) {
                runCatching { accentPaint?.close() }
                runCatching { accentMask?.close() }
                runCatching { primaryPaint?.close() }
                runCatching { primaryMask?.close() }
                throw t
            }
        }
    }
}

internal fun safeCanonicalPath(file: File): String =
    runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

/**
 * 点开一格之后的通透玻璃浮层详情卡。
 *
 * 配合柔和半透明压暗遮罩与弥散阴影呈现悬浮层次（零全屏实时模糊）：
 * 顶部预览图 + 主播身份 + 4 栏紧凑元数据条 + 实时任务状态 + 主动作区
 * + 可展开原始分段 + 打点标签清单 + 「查看与剪辑」「转码与字幕」两组留白动作排布。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionDetailSheet(
    summary: SessionSummary,
    directory: Map<String, RoomDirectory.Entry>,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onOpenFolder: () -> Unit,
    onInspectDanmaku: () -> Unit,
    onOpenClipDialog: () -> Unit,
    onRemuxMp4: () -> Unit,
    onRemuxMkv: () -> Unit,
    onBurnDanmaku: () -> Unit,
    onOpenProperties: () -> Unit,
    onOpenExternal: () -> Unit,
    onDelete: () -> Unit,
    isKeepForever: Boolean = false,
    isRecording: Boolean = false,
    coverThumbnail: File? = null,
    previewBitmap: ImageBitmap? = null,
    hasDanmakuOverride: Boolean? = null,
    existingClipsOverride: Int? = null,
    allowMotion: Boolean = true,
    onPlayAt: ((SessionMarker) -> Unit)? = null,
    markersOverride: List<SessionMarker>? = null,
    visible: Boolean = true,
    onPlaySegment: ((File) -> Unit)? = null,
    segmentsOverride: List<File>? = null,
    onRefreshLibrary: () -> Unit = {},
    onOpenSubtitleSettings: (() -> Unit)? = null,
    externalChildOverlayOpen: Boolean = false,
) {
    val strings = LocalAppStrings.current
    val ls = strings.library
    val detailCoroutineScope = rememberCoroutineScope()
    var subtitleFiles by remember(summary.dir.absolutePath) { mutableStateOf<List<File>?>(null) }
    subtitleFiles?.let { files ->
        SubtitleDialog(
            files = files,
            sessionDir = summary.dir,
            onDismiss = { subtitleFiles = null },
            onChanged = onRefreshLibrary,
            onOpenSubtitleSettings = onOpenSubtitleSettings?.let { open ->
                {
                    subtitleFiles = null
                    onDismiss()
                    open()
                }
            },
        )
    }
    var highlightsFiles by remember(summary.dir.absolutePath) { mutableStateOf<List<File>?>(null) }
    highlightsFiles?.let { files ->
        HighlightAnalysisDialog(files, summary.dir, onDismiss = { highlightsFiles = null })
    }
    var activeEditingMarkerIds by remember(summary.dir.absolutePath) { mutableStateOf<Set<String>>(emptySet()) }
    val childDialogOpen = subtitleFiles != null || highlightsFiles != null || externalChildOverlayOpen
    val markerEditing = activeEditingMarkerIds.isNotEmpty()

    val isDark = AppleColors.isDark
    val labels = roomLabelsOf(summary, directory, ls)
    val platformOrNull = PlatformId.fromKey(summary.platformKey)
    val platform = platformOrNull ?: PlatformId.BILIBILI
    val platformAccent = platformOrNull?.let { PlatformBrand.accentBarOf(it, isDark) } ?: AppleColors.Accent
    val dirEntry = directory[summary.dir.absolutePath] ?: directory["${summary.platformKey}:${summary.roomId}"]
    val avatarUrl = dirEntry?.avatarUrl?.takeIf { it.isNotBlank() && !dirEntry.isStale(System.currentTimeMillis()) }

    val sessionCanonical = remember(summary.dir.absolutePath) { safeCanonicalPath(summary.dir) }
    val activeConvertTask by remember(sessionCanonical) {
        ConversionController.tasks
            .map { tasks ->
                tasks.firstOrNull { task ->
                    (task.phase == ConvertPhase.RUNNING || task.phase == ConvertPhase.QUEUED) &&
                        safeCanonicalPath(task.sessionDir) == sessionCanonical
                }
            }
            .distinctUntilChanged()
    }.collectAsState(initial = null)
    val subtitleBusy by remember(sessionCanonical) {
        SubtitleService.jobs
            .map { jobs ->
                jobs[sessionCanonical]?.busy == true ||
                    runCatching { SubtitleService.queue.isBusy(summary.dir) }.getOrDefault(false)
            }
            .distinctUntilChanged()
    }.collectAsState(initial = runCatching { SubtitleService.queue.isBusy(summary.dir) }.getOrDefault(false))

    val mediaStateRefreshKey = listOf(
        summary.dir.absolutePath,
        summary.lastModifiedMillis,
        summary.segmentCount,
        summary.occupiedBytes,
        activeConvertTask?.phase,
        subtitleBusy,
    )
    val hasDanmaku by produceState(initialValue = hasDanmakuOverride ?: false, key1 = mediaStateRefreshKey, key2 = hasDanmakuOverride) {
        value = hasDanmakuOverride ?: withContext(Dispatchers.IO) {
            File(summary.dir, RecordingStorage.DANMAKU_JSONL_NAME).exists() ||
                RecordingStorage.danmakuAssIn(summary.dir).exists()
        }
    }
    val existingClipsCount by produceState(initialValue = existingClipsOverride ?: 0, key1 = mediaStateRefreshKey, key2 = existingClipsOverride) {
        value = existingClipsOverride ?: withContext(Dispatchers.IO) {
            RecordingStorage.clipsIn(summary.dir).size
        }
    }
    val segments by produceState(
        initialValue = segmentsOverride.orEmpty(),
        key1 = mediaStateRefreshKey,
        key2 = segmentsOverride,
    ) {
        value = segmentsOverride ?: withContext(Dispatchers.IO) {
            RecordingStorage.segments(summary.dir)
        }
    }
    var segmentsExpanded by remember(summary.dir.absolutePath) { mutableStateOf(false) }

    var markerFeedback by remember(summary.dir) { mutableStateOf<FeedbackMessage?>(null) }
    fun persistMarker(actionLabel: String, success: String, block: () -> MarkerMutationResult) {
        val write = SessionMarkerStore.submit(summary.dir, block)
        detailCoroutineScope.launch {
            markerFeedback = try {
                if (write.await().target == null) {
                    FeedbackMessage(DesktopFeedbackTone.Error, ls.markerNotFoundError(actionLabel))
                } else {
                    FeedbackMessage(DesktopFeedbackTone.Success, success)
                }
            } catch (failure: IOException) {
                AppLog.w("LibraryDetailSheet", "${actionLabel}标签失败：${summary.dir.name}", failure)
                FeedbackMessage(DesktopFeedbackTone.Error, ls.markerWriteFailedError(actionLabel))
            }
        }
    }

    val markerRevision by SessionMarkerStore.revision.collectAsState()
    val markers by produceState(
        initialValue = markersOverride ?: emptyList(),
        key1 = summary.dir.absolutePath,
        key2 = markerRevision,
        key3 = markersOverride,
    ) {
        value = markersOverride ?: withContext(Dispatchers.IO) {
            SessionMarkerStore.read(summary.dir)
        }
    }

    val initialCoverBitmap = remember(summary.dir.absolutePath, coverThumbnail?.absolutePath, previewBitmap) {
        previewBitmap ?: ThumbnailCache.peek((coverThumbnail ?: RecordingStorage.coverJpgIn(summary.dir)).absolutePath)
    }
    val coverBitmap by produceState<ImageBitmap?>(
        initialValue = initialCoverBitmap,
        key1 = summary.dir.absolutePath,
        key2 = coverThumbnail?.absolutePath,
        key3 = previewBitmap,
    ) {
        if (previewBitmap != null) {
            value = previewBitmap
            return@produceState
        }
        val targetFile = coverThumbnail ?: RecordingStorage.coverJpgIn(summary.dir)
        val memHit = ThumbnailCache.peek(targetFile.absolutePath)
        if (memHit != null) {
            value = memHit
        }
        val fresh = withContext(Dispatchers.IO) {
            targetFile.takeIf { it.isFile && it.length() > 0L }?.let(ThumbnailCache::load)
        }
        if (value !== fresh) {
            value = fresh
        }
    }

    var entered by remember(allowMotion) { mutableStateOf(!allowMotion) }
    LaunchedEffect(allowMotion, visible) {
        if (visible) entered = true
    }
    val shown = visible && (!allowMotion || entered)
    // 入场/退场弹簧延后至 graphicsLayer 绘制阶段读取，避免动画每帧重组整张详情浮层
    val enterScaleState = animateFloatAsState(
        targetValue = if (!allowMotion && visible) 1f else if (shown) 1f else 0.965f,
        animationSpec = if (allowMotion) AppMotion.ModalScaleSpring else snap(),
        label = "detail_sheet_scale",
    )
    val enterOffsetYState = animateDpAsState(
        targetValue = if (!allowMotion && visible) 0.dp else if (shown) 0.dp else 12.dp,
        animationSpec = if (allowMotion) AppMotion.ModalOffsetSpring else snap(),
        label = "detail_sheet_offset_y",
    )
    val enterAlphaState = animateFloatAsState(
        targetValue = if (!allowMotion && visible) 1f else if (shown) 1f else 0f,
        animationSpec = if (allowMotion) {
            tween(
                durationMillis = if (visible) AppMotion.ModalFadeMs else AppMotion.QuickDurationMs,
                easing = AppMotion.EaseOutFluid,
            )
        } else {
            snap()
        },
        label = "detail_sheet_alpha",
    )

    val density = LocalDensity.current
    val shadowPaints = remember(isDark, platformAccent, density) {
        SessionDetailShadowPaints.create(
            primaryBlurPx = with(density) { 14.dp.toPx() },
            primaryColorArgb = Color.Black.copy(alpha = if (isDark) 0.54f else 0.18f).toArgb(),
            accentBlurPx = with(density) { 10.dp.toPx() },
            accentColorArgb = platformAccent.copy(alpha = if (isDark) 0.15f else 0.08f).toArgb(),
        )
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(visible, childDialogOpen, markerEditing) {
        if (visible && !childDialogOpen && !markerEditing) {
            runCatching { focusRequester.requestFocus() }
            withFrameNanos { }
            if (visible && !childDialogOpen && !markerEditing) {
                runCatching { focusRequester.requestFocus() }
            }
        }
    }

    val sheetShape = RoundedCornerShape(22.dp)
    val frostedBg = AppleColors.PopoverSurface
    val insetBg = AppleColors.SubPanelBackground.copy(alpha = if (isDark) 0.78f else 0.94f)
    val rimTop = if (isDark) AppleColors.HairlineBorderLight.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.96f)
    val rimBottom = if (isDark) AppleColors.HairlineBorder.copy(alpha = 0.65f) else AppleColors.HairlineBorderLight.copy(alpha = 0.85f)
    val startedAtText = remember(summary.startedAtMillis) { Format.formatTimestamp(summary.startedAtMillis) }
    val showSegmentsSection = segments.size > 1 || (segmentsOverride != null && segments.isNotEmpty())

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (visible && !childDialogOpen && !markerEditing && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
    ) {
        // 柔和半透明压暗遮罩层（点击空白即退出，零全屏实时模糊开销）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = enterAlphaState.value }
                .background(Color.Black.copy(alpha = if (isDark) 0.54f else 0.28f))
                .then(
                    if (visible) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        )
                    } else {
                        Modifier
                    },
                ),
        )

        // 居中的通透玻璃浮层卡
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(24.dp)
                .widthIn(max = 580.dp)
                .heightIn(max = 680.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val s = enterScaleState.value
                    scaleX = s
                    scaleY = s
                    translationY = enterOffsetYState.value.toPx()
                    alpha = enterAlphaState.value
                },
        ) {
            // Skia 多层弥散悬空投影
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val rPx = 22.dp.toPx()
                        val rect = RRect.makeXYWH(0f, 0f, size.width, size.height, rPx)
                        val primaryOffsetY = 8.dp.toPx()
                        val accentOffsetY = 4.dp.toPx()
                        onDrawBehind {
                            if (shadowPaints.isClosed ||
                                shadowPaints.primaryPaint.isClosed ||
                                shadowPaints.accentPaint.isClosed
                            ) {
                                return@onDrawBehind
                            }
                            drawIntoCanvas { canvas ->
                                val skCanvas = canvas.nativeCanvas
                                skCanvas.save()
                                skCanvas.translate(0f, primaryOffsetY)
                                skCanvas.drawRRect(rect, shadowPaints.primaryPaint)
                                skCanvas.restore()

                                skCanvas.save()
                                skCanvas.translate(0f, accentOffsetY)
                                skCanvas.drawRRect(rect, shadowPaints.accentPaint)
                                skCanvas.restore()
                            }
                        }
                    },
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(sheetShape)
                    .background(frostedBg)
                    // 仅吞掉落在浮层空白处的未消费点击，防止穿透关闭底层遮罩，不干扰子按钮点击判定
                    .pointerInput(visible) {
                        if (visible) {
                            detectTapGestures { }
                        }
                    }
                    .border(
                        width = 0.85.dp,
                        brush = Brush.verticalGradient(listOf(rimTop, rimBottom)),
                        shape = sheetShape,
                    ),
            ) {
                // 顶部环境氛围微光
                Spacer(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val leftGlow = Brush.radialGradient(
                                colors = listOf(
                                    platformAccent.copy(alpha = if (isDark) 0.13f else 0.07f),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.12f, 0f),
                                radius = (size.width * 0.72f).coerceAtLeast(1f),
                            )
                            val rightGlow = Brush.radialGradient(
                                colors = listOf(
                                    AppleColors.SystemGreen.copy(alpha = if (isDark) 0.08f else 0.04f),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.88f, size.height * 0.10f),
                                radius = (size.width * 0.60f).coerceAtLeast(1f),
                            )
                            onDrawBehind {
                                drawRect(brush = leftGlow)
                                drawRect(brush = rightGlow)
                            }
                        },
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // 1. 头部：封面缩略图/头像 + 平台徽标 + 主播与场次标题 + 关闭按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val bm = coverBitmap
                        if (bm != null) {
                            Image(
                                bitmap = bm,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 88.dp, height = 54.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .border(0.7.dp, AppleColors.HairlineBorder, RoundedCornerShape(11.dp)),
                            )
                        } else {
                            StreamerAvatar(
                                name = labels.main,
                                platformKey = summary.platformKey,
                                roomId = summary.roomId,
                                avatarUrl = avatarUrl,
                                size = 52.dp,
                                shape = RoundedCornerShape(13.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PlatformBadge(platform)
                                Text(
                                    text = labels.main,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppleColors.LabelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                summary.meta?.durationMillis?.takeIf { it > 0L }?.let { ms ->
                                    VideoDurationBadge(
                                        text = detailDurationBadge(ms, ls),
                                        onImage = false,
                                    )
                                }
                            }
                            Text(
                                text = summary.meta?.roomTitle?.takeIf { it.isNotBlank() } ?: labels.sub,
                                fontSize = 12.sp,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        AppTooltip(ls.detailCloseTooltip) {
                            val closeInteraction = remember { MutableInteractionSource() }
                            val closeHovered by closeInteraction.collectIsHoveredAsState()
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .desktopFluidScale(closeInteraction, hoverScale = 1.10f, pressScale = 0.92f)
                                    .clip(CircleShape)
                                    .background(AppleColors.SubPanelBackground.copy(alpha = if (isDark) 0.7f else 0.9f))
                                    .cursorRevealGlass(
                                        shape = CircleShape,
                                        fillPeakAlpha = if (isDark) 0.16f else 0.085f,
                                        borderPeakAlpha = if (isDark) 0.56f else 0.42f,
                                        minRadiusDp = 30.dp,
                                        maxRadiusDp = 42.dp,
                                    )
                                    .border(0.6.dp, AppleColors.HairlineBorder.copy(alpha = 0.8f), CircleShape)
                                    .hoverable(closeInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = closeInteraction,
                                        indication = null,
                                        role = Role.Button,
                                        onClick = { if (visible) onDismiss() },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = strings.actionClose,
                                    tint = if (closeHovered) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }

                    // 2. 4 栏内嵌紧凑元数据条
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(insetBg)
                            .border(0.65.dp, AppleColors.HairlineBorder.copy(alpha = if (isDark) 0.6f else 0.85f), RoundedCornerShape(13.dp))
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SessionStatColumn(
                            label = ls.statStartTime,
                            value = startedAtText,
                            modifier = Modifier.weight(1.42f),
                        )
                        SessionStatDivider()
                        SessionStatColumn(
                            label = if (summary.isInstantReplay) ls.statSourceLabel else ls.statSegmentsLabel,
                            value = if (summary.isInstantReplay) ls.badgeInstantReplay else ls.statSegmentsValue(summary.segmentCount),
                            modifier = Modifier.weight(0.76f),
                        )
                        SessionStatDivider()
                        SessionStatColumn(
                            label = if (summary.totalBytes > 0L) ls.statRecordedSize else ls.statMediaSize,
                            value = Format.formatBytes(
                                if (summary.totalBytes > 0L) summary.totalBytes
                                else summary.mp4Bytes.takeIf { it > 0L } ?: summary.occupiedBytes,
                            ),
                            modifier = Modifier.weight(0.91f),
                        )
                        SessionStatDivider()
                        SessionStatColumn(
                            label = ls.statOccupiedSize,
                            value = Format.formatBytes(summary.occupiedBytes),
                            modifier = Modifier.weight(0.91f),
                        )
                    }

                    // 3. 可选状态、衍生文件与实时任务胶囊条
                    val convertTask = activeConvertTask
                    val hasDerivedBadges = isKeepForever ||
                        isRecording ||
                        summary.isInstantReplay ||
                        summary.hasMp4 ||
                        summary.hasMkv ||
                        summary.hasDanmakuMp4 ||
                        existingClipsCount > 0 ||
                        markers.isNotEmpty() ||
                        summary.incomplete ||
                        convertTask != null ||
                        subtitleBusy
                    if (hasDerivedBadges) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (summary.isInstantReplay) SessionMetaPill(ls.badgeInstantReplay, StatusColors.Info)
                                if (isKeepForever) SessionMetaPill(ls.badgeKeepForever, AppleColors.SystemTeal)
                                if (summary.hasMp4) SessionMetaPill(ls.pillMp4(Format.formatBytes(summary.mp4Bytes)), AppleColors.Accent)
                                if (summary.hasMkv) SessionMetaPill(ls.pillMkv(Format.formatBytes(summary.mkvBytes)), AppleColors.SystemIndigo)
                                if (summary.hasDanmakuMp4) SessionMetaPill(ls.pillBurned(Format.formatBytes(summary.danmakuMp4Bytes)), AppleColors.SystemOrange)
                                if (existingClipsCount > 0) SessionMetaPill(ls.pillClips(existingClipsCount), AppleColors.SystemBlue)
                                if (markers.isNotEmpty()) SessionMetaPill(ls.pillMarkers(markers.size), AppleColors.Accent)
                                if (isRecording) {
                                    SessionMetaPill(ls.pillRecordingNowFull, StatusColors.Recording)
                                } else if (summary.incomplete) {
                                    SessionMetaPill(ls.pillIncompleteFull, AppleColors.SystemRed)
                                }
                                if (convertTask != null) {
                                    when (convertTask.phase) {
                                        ConvertPhase.QUEUED -> SessionMetaPill(ls.taskQueueConverting, AppleColors.SystemOrange)
                                        ConvertPhase.RUNNING -> {
                                            val pct = (convertTask.progress.coerceIn(0f, 1f) * 100).roundToInt()
                                            SessionMetaPill("${ls.taskRunningConverting} · $pct%", AppleColors.SystemBlue)
                                        }
                                        else -> Unit
                                    }
                                }
                                if (subtitleBusy) SessionMetaPill(ls.taskSubtitleBusy, AppleColors.SystemIndigo)
                            }
                            if (convertTask?.phase == ConvertPhase.RUNNING) {
                                LinearProgressIndicator(
                                    progress = { convertTask.progress.coerceIn(0f, 1f) },
                                    color = AppleColors.Accent,
                                    trackColor = AppleColors.SurfaceElevated,
                                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                                )
                            }
                        }
                    }

                    // 4. 顶部主动作栏（FlowRow 自适应换行，中文单行对齐且多语言长词不截断）
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopPrimaryButton(
                            onClick = onPlay,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            modifier = Modifier.height(35.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(ls.actionPlay, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        if (summary.hasVideo) {
                            DesktopSecondaryButton(
                                onClick = onOpenExternal,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier.height(35.dp),
                            ) {
                                Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(ls.actionExternalPlayer, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        DesktopSecondaryButton(
                            onClick = onOpenFolder,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.height(35.dp),
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(ls.actionOpenFolder, fontSize = 12.sp, maxLines = 1)
                        }
                        Spacer(Modifier.weight(1f))
                        DesktopGhostButton(
                            onClick = onDelete,
                            danger = true,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(35.dp),
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(ls.actionDeleteSession, fontSize = 12.sp, maxLines = 1)
                        }
                    }

                    HorizontalDivider(
                        color = AppleColors.HairlineBorder.copy(alpha = 0.72f),
                        thickness = 0.7.dp,
                    )

                    // 5. 原始分段可折叠按段点播区（仅多分段场次或显式传入分段时显示）
                    if (showSegmentsSection) {
                        SessionSegmentsExpandableSection(
                            segments = segments,
                            expanded = segmentsExpanded,
                            allowMotion = allowMotion,
                            insetBg = insetBg,
                            onToggleExpand = { segmentsExpanded = !segmentsExpanded },
                            onPlaySegment = { file -> onPlaySegment?.invoke(file) ?: onPlay() },
                            ls = ls,
                        )
                        HorizontalDivider(
                            color = AppleColors.HairlineBorder.copy(alpha = 0.72f),
                            thickness = 0.7.dp,
                        )
                    }

                    // 6. 打点标签清单
                    if (markers.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().testTag("session-detail-markers"),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = ls.markersSectionTitle(markers.size),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TabularNumberStyle,
                                    color = AppleColors.LabelSecondary,
                                )
                                Text(
                                    text = ls.markersSectionHint,
                                    fontSize = 12.sp,
                                    color = AppleColors.LabelSecondary,
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 176.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(insetBg)
                                    .verticalScroll(rememberScrollState())
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                markers.forEach { marker ->
                                    key(marker.id) {
                                        SessionMarkerDetailRow(
                                            marker = marker,
                                            playable = summary.hasVideo,
                                            editable = markersOverride == null,
                                            onPlayAt = {
                                                if (summary.hasVideo) onPlayAt?.invoke(marker) ?: onPlay()
                                            },
                                            onRename = { newLabel ->
                                                persistMarker(ls.markerActionRename, ls.markerRenameSuccess(newLabel)) {
                                                    SessionMarkerStore.rename(summary.dir, marker.id, newLabel)
                                                }
                                            },
                                            onRemove = {
                                                persistMarker(ls.markerActionRemove, ls.markerRemoveSuccess(marker.label)) {
                                                    SessionMarkerStore.remove(summary.dir, marker.id)
                                                }
                                            },
                                            onEditingChanged = { isEditing ->
                                                activeEditingMarkerIds = if (isEditing) {
                                                    activeEditingMarkerIds + marker.id
                                                } else {
                                                    activeEditingMarkerIds - marker.id
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(
                            color = AppleColors.HairlineBorder.copy(alpha = 0.72f),
                            thickness = 0.7.dp,
                        )
                    }

                    // 7. 两组清晰归类的次级操作区
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(
                                text = ls.sectionInspectAndClip,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelSecondary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (hasDanmaku) DetailAction(ls.actionInspectDanmaku, Icons.Default.Timeline, onInspectDanmaku)
                                DetailAction(ls.actionHighlightClip, Icons.Default.ContentCut, onOpenClipDialog)
                                DetailAction(ls.actionVideoProperties, Icons.Default.Info, onOpenProperties)
                                LibraryAiHighlightsAction {
                                    detailCoroutineScope.launch {
                                        highlightsFiles = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
                                    }
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(
                                text = ls.sectionTranscodeAndSubtitle,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppleColors.LabelSecondary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DetailAction(ls.actionRemuxMp4, Icons.Default.Movie, onRemuxMp4, enabled = !isRecording && summary.segmentCount > 0)
                                DetailAction(ls.actionRemuxMkv, Icons.Default.Subtitles, onRemuxMkv, enabled = !isRecording)
                                DetailAction(ls.actionBurnDanmaku, Icons.Default.LocalFireDepartment, onBurnDanmaku, enabled = !isRecording)
                                DetailAction(ls.actionSpeechSubtitle, Icons.Default.Subtitles, {
                                    detailCoroutineScope.launch {
                                        subtitleFiles = withContext(Dispatchers.IO) { playbackRequestOf(summary).files }
                                    }
                                })
                                var preparedUpload by remember(summary.dir) {
                                    mutableStateOf<Triple<List<File>, com.liverec.desktop.upload.BilibiliUploadMetadata, Long>?>(null)
                                }
                                DetailAction(
                                    label = tr("投稿到 B 站"),
                                    icon = Icons.Default.CloudUpload,
                                    enabled = !isRecording && summary.hasVideo,
                                    onClick = {
                                        detailCoroutineScope.launch {
                                            val prepared = withContext(Dispatchers.IO) {
                                                val files = com.liverec.desktop.upload.BilibiliUploadController
                                                    .pickUploadFilesForSession(summary.dir)
                                                if (files.isEmpty()) {
                                                    null
                                                } else {
                                                    val meta = com.liverec.desktop.upload.BilibiliUploadController
                                                        .buildSessionMetadata(summary.dir)
                                                    Triple(files, meta, files.sumOf { it.length() })
                                                }
                                            }
                                            if (prepared != null) {
                                                preparedUpload = prepared
                                            }
                                        }
                                    },
                                )
                                preparedUpload?.let { (uploadFiles, initialMeta, totalBytes) ->
                                    val uploadLang = LocalAppLanguage.current
                                    com.liverec.desktop.ui.components.BilibiliUploadDialog(
                                        files = uploadFiles,
                                        initialMetadata = initialMeta,
                                        sessionDir = summary.dir,
                                        precomputedTotalBytes = totalBytes,
                                        onDismissRequest = { preparedUpload = null },
                                        onSubmitted = {
                                            markerFeedback = FeedbackMessage(
                                                DesktopFeedbackTone.Success,
                                                I18nCatalog.tr(uploadLang, "已加入 B 站投稿队列，可在转码队列查看进度"),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        AppFeedbackToastHost(
            feedback = markerFeedback,
            onDismiss = { markerFeedback = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun SessionSegmentsExpandableSection(
    segments: List<File>,
    expanded: Boolean,
    allowMotion: Boolean,
    insetBg: Color,
    onToggleExpand: () -> Unit,
    onPlaySegment: (File) -> Unit,
    ls: LibraryStrings,
) {
    val isDark = AppleColors.isDark
    val headerInteraction = remember { MutableInteractionSource() }
    val headerHovered by headerInteraction.collectIsHoveredAsState()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (allowMotion) AppMotion.PressSpring else snap(),
        label = "segments_chevron",
    )
    val headerShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("session-detail-segments-toggle")
                .clip(headerShape)
                .background(insetBg)
                .cursorRevealGlass(
                    shape = headerShape,
                    enabled = allowMotion,
                    fillPeakAlpha = if (isDark) 0.095f else 0.052f,
                    borderPeakAlpha = if (isDark) 0.48f else 0.36f,
                    minRadiusDp = 70.dp,
                    maxRadiusDp = 128.dp,
                    radiusFactor = 0.40f,
                )
                .border(
                    width = 0.6.dp,
                    color = AppleColors.HairlineBorder.copy(alpha = if (isDark) 0.55f else 0.78f),
                    shape = headerShape,
                )
                .hoverable(headerInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = headerInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onToggleExpand,
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.ViewStream,
                contentDescription = null,
                tint = AppleColors.Accent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = ls.segmentsSectionTitle(segments.size),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = AppleColors.LabelPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) ls.segmentsCollapseAction else ls.segmentsExpandAction,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AppleColors.Accent,
            )
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = AppleColors.LabelSecondary,
                modifier = Modifier.size(16.dp).rotate(chevronRotation),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = if (allowMotion) expandVertically(AppMotion.ExpandSpring) + fadeIn(AppMotion.quickTween()) else androidx.compose.animation.EnterTransition.None,
            exit = if (allowMotion) shrinkVertically(AppMotion.quickTween()) + fadeOut(AppMotion.quickExitTween()) else androidx.compose.animation.ExitTransition.None,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(insetBg)
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                segments.forEachIndexed { index, file ->
                    key(file.absolutePath) {
                        val rowInteraction = remember { MutableInteractionSource() }
                        val rowHovered by rowInteraction.collectIsHoveredAsState()
                        val segShape = RoundedCornerShape(9.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("session-detail-segment:${file.name}")
                                .clip(segShape)
                                .background(AppleColors.CardBackground.copy(alpha = if (isDark) 0.56f else 0.88f))
                                .cursorRevealGlass(
                                    shape = segShape,
                                    enabled = allowMotion,
                                    fillPeakAlpha = if (isDark) 0.10f else 0.056f,
                                    borderPeakAlpha = if (isDark) 0.48f else 0.34f,
                                    minRadiusDp = 64.dp,
                                    maxRadiusDp = 120.dp,
                                    radiusFactor = 0.42f,
                                )
                                .hoverable(rowInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onPlaySegment(file) },
                                )
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = ls.segmentItemLabel(index + 1, file.name),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.LabelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = Format.formatBytes(file.length()),
                                fontSize = 12.sp,
                                style = TabularNumberStyle,
                                color = AppleColors.LabelSecondary,
                                maxLines = 1,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = ls.segmentPlayAction,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (rowHovered) AppleColors.Accent else AppleColors.LabelSecondary,
                                )
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = if (rowHovered) AppleColors.Accent else AppleColors.LabelTertiary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun detailDurationBadge(durationMillis: Long, ls: LibraryStrings): String =
    if (durationMillis > 0L) Format.formatClock(durationMillis) else ls.durationUnknown

@Composable
private fun SessionStatColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = AppleColors.LabelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppleColors.LabelPrimary,
            style = TabularNumberStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SessionStatDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 10.dp)
            .width(0.7.dp)
            .height(24.dp)
            .background(AppleColors.HairlineBorder.copy(alpha = 0.8f)),
    )
}

@Composable
private fun sessionMetaPillInk(tint: Color): Color {
    val isDark = AppleColors.isDark
    return when (tint) {
        AppleColors.Accent -> AppleColors.SuccessText
        AppleColors.SystemOrange -> AppleColors.WarningText
        AppleColors.SystemBlue, StatusColors.Info -> AppleColors.InfoText
        AppleColors.SystemRed -> AppleColors.DangerText
        AppleColors.SystemTeal -> if (isDark) lerp(tint, Color.White, 0.18f) else lerp(tint, AppleColors.LabelPrimary, 0.54f)
        AppleColors.SystemIndigo -> if (isDark) lerp(tint, Color.White, 0.38f) else lerp(tint, AppleColors.LabelPrimary, 0.30f)
        else -> if (isDark) lerp(tint, Color.White, 0.25f) else lerp(tint, AppleColors.LabelPrimary, 0.48f)
    }
}

@Composable
private fun SessionMetaPill(text: String, tint: Color) {
    val isDark = AppleColors.isDark
    val ink = sessionMetaPillInk(tint)
    Box(
        modifier = Modifier
            .clip(AppDimens.RadiusPill)
            .background(tint.copy(alpha = if (isDark) 0.16f else 0.10f))
            .border(0.6.dp, ink.copy(alpha = if (isDark) 0.34f else 0.24f), AppDimens.RadiusPill)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = ink,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    DesktopSecondaryButton(
        onClick = onClick,
        enabled = enabled,
        danger = danger,
        contentPadding = PaddingValues(horizontal = 11.dp),
        modifier = Modifier.height(33.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(13.5.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
internal fun LibraryAiHighlightsAction(onClick: () -> Unit) {
    val strings = LocalAppStrings.current
    val availability = AiHighlightsAvailability
    val label = if (strings.language == AppLanguage.ZH_CN) {
        availability.actionLabel
    } else {
        strings.library.aiHighlightsComingSoon
    }
    DetailAction(
        label = label,
        icon = Icons.Default.AutoAwesome,
        onClick = { if (availability.enabled) onClick() },
        enabled = availability.enabled,
    )
}

@Composable
private fun SessionMarkerDetailRow(
    marker: SessionMarker,
    playable: Boolean,
    editable: Boolean,
    onPlayAt: () -> Unit,
    onRename: (String) -> Unit,
    onRemove: () -> Unit,
    onEditingChanged: (Boolean) -> Unit = {},
) {
    val strings = LocalAppStrings.current
    val ls = strings.library
    val ms = strings.monitor
    val isDark = AppleColors.isDark
    var editing by remember(marker.id) { mutableStateOf(false) }
    var draft by remember(marker.id, marker.label) { mutableStateOf(marker.label) }
    val focusRequester = remember(marker.id) { FocusRequester() }
    LaunchedEffect(editing) {
        onEditingChanged(editing)
        if (editing) runCatching { focusRequester.requestFocus() }
    }
    DisposableEffect(marker.id) {
        onDispose { onEditingChanged(false) }
    }

    val rowShape = RoundedCornerShape(9.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val clock = Format.formatClock(marker.positionMillis)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(AppleColors.CardBackground.copy(alpha = if (isDark) 0.56f else 0.88f))
            .cursorRevealGlass(
                shape = rowShape,
                enabled = !editing,
                fillPeakAlpha = if (isDark) 0.10f else 0.056f,
                borderPeakAlpha = if (isDark) 0.48f else 0.34f,
                minRadiusDp = 64.dp,
                maxRadiusDp = 120.dp,
                radiusFactor = 0.42f,
            )
            .hoverable(interaction)
            .then(
                if (!editing && playable) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onPlayAt,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag("session-detail-marker:${marker.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = clock,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            style = TabularNumberStyle,
            color = AppleColors.Accent,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(AppleColors.AccentSoft)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        val (sourceLabel, sourceColor, sourceBg) = when (marker.source) {
            MarkerSource.LIVE -> Triple(ls.markerSourceLive, AppleColors.SuccessText, StatusColors.LiveBg)
            MarkerSource.PLAYBACK -> Triple(ls.markerSourceBookmark, AppleColors.InfoText, StatusColors.InfoBg)
            MarkerSource.AUTO_PEAK -> Triple(ls.markerSourcePeak, AppleColors.WarningText, StatusColors.QueuedBg)
        }
        Text(
            text = sourceLabel,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = sourceColor,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(sourceBg)
                .padding(horizontal = 5.dp, vertical = 1.5.dp),
        )
        if (editing) {
            fun commit() {
                val trimmed = draft.trim()
                if (trimmed.isNotEmpty() && trimmed != marker.label) {
                    onRename(trimmed)
                } else {
                    draft = marker.label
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
                    fontSize = 12.sp,
                    color = AppleColors.LabelPrimary,
                ),
                cursorBrush = SolidColor(AppleColors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .clip(RoundedCornerShape(5.dp))
                    .background(AppleColors.InputWellFocused)
                    .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Enter -> { commit(); true }
                                Key.Escape -> { draft = marker.label; editing = false; true }
                                else -> false
                            }
                        } else {
                            false
                        }
                    },
            )
            AppTooltip(ms.markerSaveTooltip) {
                Box(
                    modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand).clickable { commit() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Check, contentDescription = ms.markerSaveDesc, tint = AppleColors.Accent, modifier = Modifier.size(13.dp))
                }
            }
            AppTooltip(ms.markerCancelTooltip) {
                Box(
                    modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand).clickable { draft = marker.label; editing = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, contentDescription = ms.markerCancelDesc, tint = AppleColors.LabelTertiary, modifier = Modifier.size(13.dp))
                }
            }
        } else {
            Text(
                text = marker.label,
                fontSize = 12.sp,
                color = AppleColors.LabelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (editable) {
                AppTooltip(ms.markerRenameTooltip) {
                    Box(
                        modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { draft = marker.label; editing = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = ms.markerRenameDesc, tint = AppleColors.LabelSecondary, modifier = Modifier.size(12.dp))
                    }
                }
                AppTooltip(ms.markerDeleteTooltip) {
                    Box(
                        modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = ms.markerDeleteDesc, tint = AppleColors.DangerText, modifier = Modifier.size(13.dp))
                    }
                }
            }
            if (playable) {
                AppTooltip(ls.markerPlayTooltip(clock)) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = ls.markerPlayDesc,
                        tint = if (hovered) AppleColors.Accent else AppleColors.LabelTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}
