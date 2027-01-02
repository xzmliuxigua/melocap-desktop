package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.player.formatDanmakuStyleBrief
import com.liverec.desktop.translate.formatStyleSummary
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.DesktopCheckbox
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 挑几段切片的状态机与界面组件，与移动端 E:\AI\record\app\src\main\java\com\liverec\ui\ClipPicker.kt 100% 对齐。
 */

internal const val MIN_CLIP_MILLIS = 1_000L
internal const val FINE_STEP_MILLIS = 1_000L
internal const val TIMELINE_PENDING_TOLERANCE_MS = 2_000L
internal const val TIMELINE_PENDING_TIMEOUT_MS = 1_500L

@Stable
class ClipPicker internal constructor(
    private val stateProvider: () -> ClipPickState,
    val onMark: (Long) -> Unit,
    val onUndo: () -> Unit,
    val onRemoveAt: (Int) -> Unit = {},
    val onDone: () -> Unit,
    val onInjectRange: (ClipRange) -> Unit = {},
) {
    private constructor(
        snapshot: ClipPickState,
        onMark: (Long) -> Unit,
        onUndo: () -> Unit,
        onRemoveAt: (Int) -> Unit,
        onDone: () -> Unit,
        onInjectRange: (ClipRange) -> Unit,
    ) : this(
        stateProvider = { snapshot },
        onMark = onMark,
        onUndo = onUndo,
        onRemoveAt = onRemoveAt,
        onDone = onDone,
        onInjectRange = onInjectRange,
    )

    constructor(
        ranges: List<ClipRange>,
        pendingStart: Long?,
        message: String?,
        onMark: (Long) -> Unit,
        onUndo: () -> Unit,
        onRemoveAt: (Int) -> Unit = {},
        onDone: () -> Unit,
        onInjectRange: (ClipRange) -> Unit = {},
    ) : this(
        snapshot = ClipPickState(ranges = ranges, pendingStart = pendingStart, message = message),
        onMark = onMark,
        onUndo = onUndo,
        onRemoveAt = onRemoveAt,
        onDone = onDone,
        onInjectRange = onInjectRange,
    )

    val ranges: List<ClipRange> get() = stateProvider().ranges
    val pendingStart: Long? get() = stateProvider().pendingStart
    val message: String? get() = stateProvider().message
}

data class ClipPickState(
    val ranges: List<ClipRange> = emptyList(),
    val pendingStart: Long? = null,
    val message: String? = null,
    /** 按用户实际标记先后记录的历史顺序，确保「撤销」总是撤回最近一次标记而非按时间轴最靠后的一段。 */
    val markHistory: List<ClipRange> = ranges,
) {
    fun withInjectedRange(range: ClipRange): ClipPickState {
        require(range.endMillis > range.startMillis) { "切片终点必须晚于起点" }
        val exists = ranges.any {
            it.startMillis == range.startMillis && it.endMillis == range.endMillis
        }
        return copy(
            ranges = (if (exists) ranges else ranges + range)
                .sortedWith(compareBy<ClipRange> { it.startMillis }.thenBy { it.endMillis }),
            pendingStart = null,
            message = null,
        )
    }

    fun markedAt(at: Long): ClipPickState {
        val start = pendingStart ?: return copy(pendingStart = at, message = null)
        return when {
            at <= start -> copy(message = "终点比起点还早，请往后播再标一次")
            at - start < MIN_CLIP_MILLIS ->
                copy(message = "这一段不到 ${MIN_CLIP_MILLIS / 1000} 秒，太短了，请往后多播一点再标终点")
            else -> {
                val added = ClipRange(start, at)
                copy(
                    ranges = (ranges + added).sortedBy { it.startMillis },
                    pendingStart = null,
                    message = null,
                    markHistory = markHistory + added,
                )
            }
        }
    }

    fun undone(): ClipPickState {
        if (pendingStart != null) {
            return copy(pendingStart = null, message = null)
        }
        if (ranges.isEmpty()) {
            return copy(pendingStart = null, message = null, markHistory = emptyList())
        }
        var remainingHistory = markHistory
        while (remainingHistory.isNotEmpty()) {
            val lastMarked = remainingHistory.last()
            remainingHistory = remainingHistory.dropLast(1)
            val idx = ranges.lastIndexOf(lastMarked)
            if (idx >= 0) {
                return copy(
                    ranges = ranges.filterIndexed { i, _ -> i != idx },
                    pendingStart = null,
                    message = null,
                    markHistory = remainingHistory,
                )
            }
        }
        return copy(
            ranges = ranges.dropLast(1),
            pendingStart = null,
            message = null,
            markHistory = emptyList(),
        )
    }

    fun removeAt(index: Int): ClipPickState {
        if (index !in ranges.indices) return copy(message = null)
        val removed = ranges[index]
        return copy(
            ranges = ranges.filterIndexed { i, _ -> i != index },
            markHistory = removeLastOccurrence(markHistory, removed),
            message = null,
        )
    }

    fun finish(onDone: (List<ClipRange>) -> Unit): ClipPickState =
        if (ranges.isEmpty()) {
            copy(message = "还没挑任何一段，先播到要开始的地方标个起点")
        } else {
            onDone(ranges)
            copy(message = null)
        }
}

private fun removeLastOccurrence(list: List<ClipRange>, target: ClipRange): List<ClipRange> {
    val idx = list.lastIndexOf(target)
    if (idx < 0) return list
    return list.filterIndexed { i, _ -> i != idx }
}

internal fun shouldClearPendingSeek(
    pendingTargetMs: Long,
    pendingOriginPlayheadMs: Long?,
    currentPlayheadMs: Long,
    toleranceMs: Long = TIMELINE_PENDING_TOLERANCE_MS,
): Boolean {
    if (kotlin.math.abs(currentPlayheadMs - pendingTargetMs) <= toleranceMs) return true
    if (pendingOriginPlayheadMs != null &&
        kotlin.math.abs(currentPlayheadMs - pendingOriginPlayheadMs) > toleranceMs
    ) {
        return true
    }
    return false
}

@Composable
fun rememberClipPicker(
    key: Any?,
    onDone: (List<ClipRange>) -> Unit,
    initial: ClipPickState = ClipPickState(),
): ClipPicker {
    val stateHolder = remember(key) { mutableStateOf(initial) }
    val latestOnDone by rememberUpdatedState(onDone)
    return remember(key, stateHolder) {
        ClipPicker(
            stateProvider = { stateHolder.value },
            onMark = { stateHolder.value = stateHolder.value.markedAt(it) },
            onUndo = { stateHolder.value = stateHolder.value.undone() },
            onRemoveAt = { stateHolder.value = stateHolder.value.removeAt(it) },
            onDone = { stateHolder.value = stateHolder.value.finish { latestOnDone(it) } },
            onInjectRange = { stateHolder.value = stateHolder.value.withInjectedRange(it) },
        )
    }
}

internal fun fineStepTarget(
    currentMillis: Long,
    stepMillis: Long,
    totalMillis: Long,
): Long = (currentMillis + stepMillis).coerceIn(0L, totalMillis.coerceAtLeast(0L))

internal fun previewTargetPosition(
    pendingStart: Long?,
    ranges: List<ClipRange>,
): Long? = pendingStart ?: ranges.lastOrNull()?.startMillis

internal fun formatPreviewButtonLabel(
    pendingStart: Long?,
    ranges: List<ClipRange>,
    language: AppLanguage = AppLanguage.ZH_CN,
): String? = when {
    pendingStart != null -> I18nCatalog.tr(language, "回看起点")
    ranges.isNotEmpty() -> I18nCatalog.format(language, "试看第{0}段", ranges.size)
    else -> null
}

/**
 * 播放器下方的时间线展示条：标过的段为彩色带编号色块，未标记为底槽，压有播放头。
 */
@Composable
fun TimelineBar(
    spans: List<TimelineSpan>,
    totalMillis: Long,
    playheadMillis: Long,
    modifier: Modifier = Modifier,
    highlightIndex: Int? = null,
    provisional: TimelineSpan? = null,
    onScrub: (Long) -> Unit = {},
    onScrubEnd: (Long) -> Unit = {},
    onScrubCancel: () -> Unit = {},
) {
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf<Long?>(null) }
    var pending by remember { mutableStateOf<Long?>(null) }
    var pendingOriginPlayhead by remember { mutableStateOf<Long?>(null) }
    var pendingNonce by remember { mutableStateOf(0L) }

    val latestTotalMillis by rememberUpdatedState(totalMillis)
    val latestPlayhead by rememberUpdatedState(playheadMillis)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestOnScrubCancel by rememberUpdatedState(onScrubCancel)

    LaunchedEffect(playheadMillis, pending) {
        val target = pending
        if (target != null && shouldClearPendingSeek(target, pendingOriginPlayhead, playheadMillis)) {
            pending = null
            pendingOriginPlayhead = null
        }
    }

    // 超时兜底：若关键帧落点偏差大或播放器暂停未动，最多 1.5 秒自动解除 pending，避免播放头白线永久卡死
    LaunchedEffect(pending, pendingNonce) {
        if (pending != null) {
            delay(TIMELINE_PENDING_TIMEOUT_MS)
            pending = null
            pendingOriginPlayhead = null
        }
    }

    val shownTime = dragging ?: pending ?: playheadMillis

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        pending = null
                        pendingOriginPlayhead = null
                        val t = timeAtX(offset.x, latestTotalMillis, size.width.toFloat())
                        dragging = t
                        latestOnScrub(t)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val t = timeAtX(change.position.x, latestTotalMillis, size.width.toFloat())
                        dragging = t
                        latestOnScrub(t)
                    },
                    onDragEnd = {
                        val finalTime = dragging ?: latestPlayhead
                        dragging = null
                        pendingOriginPlayhead = latestPlayhead
                        pending = finalTime
                        pendingNonce++
                        latestOnScrubEnd(finalTime)
                    },
                    onDragCancel = {
                        dragging = null
                        latestOnScrubCancel()
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val t = timeAtX(offset.x, latestTotalMillis, size.width.toFloat())
                    pendingOriginPlayhead = latestPlayhead
                    pending = t
                    pendingNonce++
                    latestOnScrubEnd(t)
                }
            },
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val rects = remember(spans, totalMillis, widthPx) { layoutTimeline(spans, totalMillis, widthPx) }

        // 底槽
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.15f))
                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(6.dp)),
        )

        // 已经标好的各段色块
        rects.forEach { rect ->
            val w = rect.widthPx.coerceAtLeast(3f)
            val current = rect.index == highlightIndex
            Box(
                Modifier
                    .offset(x = with(density) { rect.leftPx.toDp() })
                    .width(with(density) { w.toDp() })
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(AppleColors.SystemGreen.copy(alpha = 0.85f))
                    .then(
                        if (current) Modifier.border(1.5.dp, Color.White, RoundedCornerShape(4.dp))
                        else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (w >= 18f) {
                    Text(
                        text = "${rect.index + 1}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        // 正在标的半段（起点已定、终点跟播放头走）
        provisional?.let { pend ->
            val start = minOf(pend.startMillis, pend.endMillis)
            val end = maxOf(pend.startMillis, pend.endMillis)
            val left = xOfTime(start, totalMillis, widthPx)
            val right = xOfTime(end, totalMillis, widthPx)
            val w = (right - left).coerceAtLeast(3f)
            if (w > 0f) {
                Box(
                    Modifier
                        .offset(x = with(density) { left.toDp() })
                        .width(with(density) { w.toDp() })
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(AppleColors.SystemGreen.copy(alpha = 0.35f))
                        .border(1.dp, AppleColors.SystemGreen, RoundedCornerShape(4.dp)),
                )
            }
        }

        // 播放头竖线
        val headX = xOfTime(shownTime, totalMillis, widthPx)
        Box(
            Modifier
                .offset(x = with(density) { (headX - 1f).toDp() })
                .width(2.5.dp)
                .fillMaxHeight()
                .background(Color.White),
        )
    }
}

/**
 * 播放器底部的切片标记工具条。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipMarkBar(
    picker: ClipPicker,
    positionMillis: Long,
    totalMillis: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    livePositionProvider: () -> Long = { positionMillis },
    onStepFrame: ((Boolean) -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val pending = picker.pendingStart
    val spans = picker.ranges.map { TimelineSpan(it.startMillis, it.endMillis) }
    var scrubbingMillis by remember { mutableStateOf<Long?>(null) }
    val activePositionMillis = scrubbingMillis ?: positionMillis

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.8f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 时间轴色块（拖动中通过 onScrub 实时联动预选区拉伸与高亮段）
        TimelineBar(
            spans = spans,
            totalMillis = totalMillis,
            playheadMillis = positionMillis,
            highlightIndex = spanIndexAtTime(spans, activePositionMillis),
            provisional = pending?.let { TimelineSpan(it, activePositionMillis) },
            onScrub = { scrubbingMillis = it },
            onScrubEnd = { target ->
                scrubbingMillis = null
                onSeek(target)
            },
            onScrubCancel = { scrubbingMillis = null },
        )

        // 引导提示与错误提示
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (pending == null) {
                    tr("挑几段拼起来：播到要开始的地方，按「标记起点」")
                } else {
                    tr("已定起点 {0} —— 播到要结束的地方，按「标记终点」", Format.formatClock(pending))
                },
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.9f),
            )
            picker.message?.let { errorMessage ->
                Text(
                    text = I18nCatalog.tr(language, errorMessage),
                    fontSize = 12.sp,
                    color = AppleColors.DangerText,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 操作按钮行
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(
                onClick = { picker.onMark(livePositionProvider()) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (pending == null) Color(0xFF147A33) else Color(0xFF1967D2),
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (pending == null) tr("标记起点") else tr("标记终点"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }

            OutlinedButton(
                onClick = { onSeek(fineStepTarget(livePositionProvider(), -FINE_STEP_MILLIS, totalMillis)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("⏮ -1s", fontSize = 12.sp, color = Color.White)
            }

            if (onStepFrame != null) {
                OutlinedButton(
                    onClick = { onStepFrame(false) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(tr("−1 帧"), fontSize = 12.sp, color = Color.White)
                }

                OutlinedButton(
                    onClick = { onStepFrame(true) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(tr("+1 帧"), fontSize = 12.sp, color = Color.White)
                }
            }

            OutlinedButton(
                onClick = { onSeek(fineStepTarget(livePositionProvider(), FINE_STEP_MILLIS, totalMillis)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("+1s ⏭", fontSize = 12.sp, color = Color.White)
            }

            val previewTarget = previewTargetPosition(pending, picker.ranges)
            val previewLabel = formatPreviewButtonLabel(pending, picker.ranges, language)
            if (previewTarget != null && previewLabel != null) {
                OutlinedButton(
                    onClick = { onSeek(previewTarget) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("▶ $previewLabel", fontSize = 12.sp, color = Color.White)
                }
            }

            OutlinedButton(
                enabled = pending != null || picker.ranges.isNotEmpty(),
                onClick = picker.onUndo,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(tr("撤销"), fontSize = 12.sp, color = if (pending != null || picker.ranges.isNotEmpty()) Color.White else Color.Gray)
            }

            Button(
                onClick = picker.onDone,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF147A33)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (picker.ranges.isEmpty()) tr("完成") else tr("完成（{0} 段）", picker.ranges.size),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
}

/**
 * 生成切片确认弹窗中「烧录弹幕」下方展示的实时样式与过滤摘要。
 * 返回 `(样式主摘要, 可选过滤规则副摘要)`。
 */
internal fun formatClipDanmakuBurnSummary(
    style: DanmakuStyleConfig,
    filter: DanmakuFilterConfig,
    language: AppLanguage = AppLanguage.ZH_CN,
): Pair<String, String?> {
    val cleanStyle = style.sanitized()
    val cleanFilter = filter.sanitized()
    val styleLine = I18nCatalog.format(
        language,
        "同步当前弹幕样式：{0} · 与预览 1:1 一致",
        formatDanmakuStyleBrief(cleanStyle, language),
    )
    val filterParts = buildList {
        if (cleanFilter.collapseDuplicates) {
            val sec = String.format(Locale.ROOT, "%.1fs", cleanFilter.duplicateWindowMillis / 1000.0)
            add(I18nCatalog.format(language, "去重合并({0})", sec))
        }
        if (cleanFilter.blockedKeywords.isNotEmpty()) add(I18nCatalog.format(language, "关键词 {0} 项", cleanFilter.blockedKeywords.size))
        if (cleanFilter.blockedRegexes.isNotEmpty()) add(I18nCatalog.format(language, "正则 {0} 条", cleanFilter.blockedRegexes.size))
        if (cleanFilter.blockedUsers.isNotEmpty()) add(I18nCatalog.format(language, "屏蔽用户 {0} 个", cleanFilter.blockedUsers.size))
        if (cleanFilter.filterEmoteOnly) add(I18nCatalog.tr(language, "屏蔽纯表情"))
        if (cleanFilter.filterSymbolOnly) add(I18nCatalog.tr(language, "屏蔽纯符号"))
        if (cleanFilter.minTextLength > 0 || cleanFilter.maxTextLength > 0) {
            val unlimited = I18nCatalog.tr(language, "不限")
            val minLabel = if (cleanFilter.minTextLength > 0) "${cleanFilter.minTextLength}" else unlimited
            val maxLabel = if (cleanFilter.maxTextLength > 0) "${cleanFilter.maxTextLength}" else unlimited
            add(I18nCatalog.format(language, "字数 {0}~{1}", minLabel, maxLabel))
        }
        if (cleanFilter.maxPerSecond > 0) add(I18nCatalog.format(language, "限流 {0} 条/秒（SC 豁免）", cleanFilter.maxPerSecond))
    }
    val filterLine = filterParts.takeIf { it.isNotEmpty() }?.let {
        I18nCatalog.format(language, "已同步过滤规则：{0}", it.joinToString(" · "))
    }
    return styleLine to filterLine
}

/**
 * 挑完切片后的确认弹窗，支持勾选烧录弹幕/SC、烧录已有字幕或自动识别所选片段字幕并烧录，
 * 勾选字幕烧录后可直接调整字幕样式与画面位置。
 */
@Composable
fun ClipConfirmDialog(
    label: String,
    ranges: List<ClipRange>,
    burnDanmaku: Boolean,
    hasDanmaku: Boolean,
    onBurnChange: (Boolean) -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
    onStart: () -> Unit,
    burnSuperChat: Boolean = false,
    hasSuperChat: Boolean = false,
    onBurnSuperChatChange: (Boolean) -> Unit = {},
    burnSubtitles: Boolean = false,
    hasSubtitles: Boolean = false,
    onBurnSubtitlesChange: (Boolean) -> Unit = {},
    burnGiftBanners: Boolean = false,
    hasGiftBanners: Boolean = false,
    onBurnGiftBannersChange: (Boolean) -> Unit = {},
    autoRecognizeSubtitles: Boolean = false,
    canAutoRecognizeSubtitles: Boolean = false,
    subtitleEngineHint: String? = null,
    onAutoRecognizeSubtitlesChange: (Boolean) -> Unit = {},
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    isRecordingSession: Boolean = true,
    allowSubtitleTools: Boolean = true,
    onAdjustSubtitleStyle: (() -> Unit)? = null,
    onOpenSubtitleConfig: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val totalDuration = ranges.sumOf { (it.endMillis - it.startMillis).coerceAtLeast(0L) }
    val effectiveBurnDanmaku = (burnDanmaku && hasDanmaku) || (burnSuperChat && hasSuperChat)
    val effectiveBurnExistingSub = burnSubtitles && hasSubtitles
    val effectiveAutoRecognizeSub = allowSubtitleTools && autoRecognizeSubtitles && !hasSubtitles && canAutoRecognizeSubtitles
    val effectiveBurnSub = effectiveBurnExistingSub || effectiveAutoRecognizeSub
    val effectiveBurnGiftBanners = burnGiftBanners && hasGiftBanners
    val needReencode = effectiveBurnDanmaku || effectiveBurnSub || effectiveBurnGiftBanners

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("剪辑「{0}」", label),
        width = 500.dp,
        confirmButton = {
            DesktopPrimaryButton(
                enabled = ranges.isNotEmpty(),
                onClick = onStart,
            ) {
                Text(tr("开始剪辑"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) {
                Text(tr("取消"))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = tr("挑了 {0} 个片段，合计时长 {1}", ranges.size, Format.formatClock(totalDuration)),
                style = MaterialTheme.typography.bodyMedium,
                color = AppleColors.LabelPrimary,
            )

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            ranges.forEachIndexed { i, range ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${i + 1}. ${Format.formatClock(range.startMillis)} – ${Format.formatClock(range.endMillis)}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelPrimary,
                    )
                    TextButton(
                        onClick = { onRemove(i) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(tr("删除"), color = AppleColors.SystemRed, fontSize = 12.sp)
                    }
                }
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (hasDanmaku) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onBurnChange(!burnDanmaku) } else Modifier,
            ) {
                DesktopCheckbox(
                    checked = burnDanmaku && hasDanmaku,
                    onCheckedChange = onBurnChange,
                    enabled = hasDanmaku,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        hasDanmaku -> tr("将普通滚动弹幕烧录进画面（需重编码）")
                        isRecordingSession -> tr("这一场没有抓到普通弹幕，烧不了")
                        else -> tr("当前视频无弹幕文件，不可烧录")
                    },
                    fontSize = 12.sp,
                    color = if (hasDanmaku) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (hasSuperChat) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onBurnSuperChatChange(!burnSuperChat) } else Modifier,
            ) {
                DesktopCheckbox(
                    checked = burnSuperChat && hasSuperChat,
                    onCheckedChange = onBurnSuperChatChange,
                    enabled = hasSuperChat,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        hasSuperChat -> tr("将醒目留言（SC）烧录进画面（按当前样式位置）")
                        isRecordingSession -> tr("这一场没有抓到醒目留言（SC）")
                        else -> tr("当前视频无醒目留言（SC）数据")
                    },
                    fontSize = 12.sp,
                    color = if (hasSuperChat) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (hasGiftBanners) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onBurnGiftBannersChange(!burnGiftBanners) }
                } else {
                    Modifier
                },
            ) {
                DesktopCheckbox(
                    checked = effectiveBurnGiftBanners,
                    onCheckedChange = onBurnGiftBannersChange,
                    enabled = hasGiftBanners,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        hasGiftBanners -> tr("将礼物与大航海横幅烧录进画面（右下角渐变横幅）")
                        isRecordingSession -> tr("这一场没有抓到可渲染的礼物或大航海事件")
                        else -> tr("当前视频无礼物或大航海事件数据")
                    },
                    fontSize = 12.sp,
                    color = if (hasGiftBanners) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                )
            }

            if (effectiveBurnDanmaku) {
                val (styleLine, filterLine) = remember(danmakuStyle, danmakuFilter, language) {
                    formatClipDanmakuBurnSummary(danmakuStyle, danmakuFilter, language)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.72f))
                        .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = styleLine,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TabularNumberStyle,
                        color = AppleColors.LabelPrimary,
                    )
                    if (filterLine != null) {
                        Text(
                            text = filterLine,
                            fontSize = 11.5.sp,
                            style = TabularNumberStyle,
                            color = AppleColors.LabelSecondary,
                        )
                    }
                }
            }

            if (hasSubtitles) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onBurnSubtitlesChange(!burnSubtitles) },
                ) {
                    DesktopCheckbox(
                        checked = burnSubtitles,
                        onCheckedChange = onBurnSubtitlesChange,
                        enabled = true,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (allowSubtitleTools) {
                            tr("将字幕烧录进画面（按当前自定义位置与样式硬编码）")
                        } else {
                            tr("将已有字幕烧录进画面（需重编码）")
                        },
                        fontSize = 12.sp,
                        color = AppleColors.LabelPrimary,
                    )
                }
            } else if (allowSubtitleTools) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = if (canAutoRecognizeSubtitles) {
                            Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { onAutoRecognizeSubtitlesChange(!autoRecognizeSubtitles) }
                        } else {
                            Modifier
                        },
                    ) {
                        DesktopCheckbox(
                            checked = effectiveAutoRecognizeSub,
                            onCheckedChange = onAutoRecognizeSubtitlesChange,
                            enabled = canAutoRecognizeSubtitles,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (canAutoRecognizeSubtitles) {
                                tr("识别所选片段字幕并烧录进画面（需重编码）")
                            } else {
                                tr("识别所选片段字幕并烧录进画面（字幕引擎未就绪）")
                            },
                            fontSize = 12.sp,
                            color = if (canAutoRecognizeSubtitles) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                        )
                    }
                    if (!canAutoRecognizeSubtitles) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = subtitleEngineHint?.takeIf { it.isNotBlank() }?.let { I18nCatalog.tr(language, it) }
                                    ?: tr("请先在「设置 → 语音字幕」完成引擎与联网/模型配置"),
                                fontSize = 12.sp,
                                color = AppleColors.LabelSecondary,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            if (onOpenSubtitleConfig != null) {
                                DesktopGhostButton(
                                    onClick = onOpenSubtitleConfig,
                                    modifier = Modifier.height(28.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text(tr("查看字幕配置"), fontSize = 12.sp)
                                }
                            }
                        }
                    } else if (!effectiveAutoRecognizeSub && !subtitleEngineHint.isNullOrBlank()) {
                        Text(
                            text = tr("{0} · 仅识别所选片段，不耗时扫描整场", I18nCatalog.tr(language, subtitleEngineHint)),
                            fontSize = 12.sp,
                            color = AppleColors.LabelSecondary,
                            modifier = Modifier.padding(start = 34.dp),
                        )
                    }
                }
            }

            if (effectiveBurnSub && allowSubtitleTools) {
                val styleSummary = remember(subtitleStyle, language) { formatStyleSummary(subtitleStyle.sanitized(), language) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.72f))
                        .border(0.8.dp, AppleColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = tr("字幕烧录样式与位置"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                        )
                        Text(
                            text = styleSummary,
                            fontSize = 12.sp,
                            style = TabularNumberStyle,
                            color = AppleColors.LabelSecondary,
                        )
                        if (effectiveAutoRecognizeSub && !subtitleEngineHint.isNullOrBlank()) {
                            Text(
                                text = tr("引擎：{0}（仅识别所选片段）", I18nCatalog.tr(language, subtitleEngineHint)),
                                fontSize = 11.5.sp,
                                color = AppleColors.LabelSecondary,
                            )
                        }
                    }
                    if (onAdjustSubtitleStyle != null) {
                        DesktopSecondaryButton(
                            onClick = onAdjustSubtitleStyle,
                            modifier = Modifier.height(30.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text(tr("调整样式与位置"), fontSize = 12.sp)
                        }
                    }
                }
            }

            Text(
                text = when {
                    effectiveAutoRecognizeSub ->
                        tr("已启用片段字幕识别与画面烧录：任务将进入「转码队列」实时显示识别与压制步骤，完成后自动归档至「导出作品」。")
                    needReencode ->
                        tr("已启用画面烧录：任务将进入「转码队列」实时显示压制进度，完成后自动归档至「导出作品」。")
                    else ->
                        tr("无损切片将进入「转码队列」极速导出并自动归档至「导出作品」。")
                },
                fontSize = 12.sp,
                color = AppleColors.LabelSecondary,
            )
        }
    }
}
