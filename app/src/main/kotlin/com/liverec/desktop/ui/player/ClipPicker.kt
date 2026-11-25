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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 挑几段切片的状态机与界面组件，与移动端 E:\AI\record\app\src\main\java\com\liverec\ui\ClipPicker.kt 100% 对齐。
 */

internal const val MIN_CLIP_MILLIS = 1_000L
internal const val FINE_STEP_MILLIS = 1_000L

class ClipPicker(
    val ranges: List<ClipRange>,
    val pendingStart: Long?,
    val message: String?,
    val onMark: (Long) -> Unit,
    val onUndo: () -> Unit,
    val onRemoveAt: (Int) -> Unit = {},
    val onDone: () -> Unit,
)

data class ClipPickState(
    val ranges: List<ClipRange> = emptyList(),
    val pendingStart: Long? = null,
    val message: String? = null,
) {
    fun markedAt(at: Long): ClipPickState {
        val start = pendingStart ?: return copy(pendingStart = at, message = null)
        return when {
            at <= start -> copy(message = "终点比起点还早，请往后播再标一次")
            at - start < MIN_CLIP_MILLIS ->
                copy(message = "这一段不到 ${MIN_CLIP_MILLIS / 1000} 秒，太短了，请往后多播一点再标终点")
            else -> copy(
                ranges = (ranges + ClipRange(start, at)).sortedBy { it.startMillis },
                pendingStart = null,
                message = null,
            )
        }
    }

    fun undone(): ClipPickState = copy(
        ranges = if (pendingStart != null) ranges else ranges.dropLast(1),
        pendingStart = null,
        message = null,
    )

    fun removeAt(index: Int): ClipPickState = copy(
        ranges = ranges.filterIndexed { i, _ -> i != index },
        message = null,
    )

    fun finish(onDone: (List<ClipRange>) -> Unit): ClipPickState =
        if (ranges.isEmpty()) {
            copy(message = "还没挑任何一段，先播到要开始的地方标个起点")
        } else {
            onDone(ranges)
            copy(message = null)
        }
}

@Composable
fun rememberClipPicker(
    key: Any?,
    onDone: (List<ClipRange>) -> Unit,
    initial: ClipPickState = ClipPickState(),
): ClipPicker {
    var state by remember(key) { mutableStateOf(initial) }
    return ClipPicker(
        ranges = state.ranges,
        pendingStart = state.pendingStart,
        message = state.message,
        onMark = { state = state.markedAt(it) },
        onUndo = { state = state.undone() },
        onRemoveAt = { state = state.removeAt(it) },
        onDone = { state = state.finish(onDone) },
    )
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
): String? = when {
    pendingStart != null -> "回看起点"
    ranges.isNotEmpty() -> "试看第${ranges.size}段"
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
) {
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf<Long?>(null) }
    var pending by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(playheadMillis) {
        val target = pending
        if (target != null && kotlin.math.abs(playheadMillis - target) <= 2000L) {
            pending = null
        }
    }

    val shownTime = dragging ?: pending ?: playheadMillis

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(totalMillis) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val t = timeAtX(offset.x, totalMillis, size.width.toFloat())
                        dragging = t
                        onScrub(t)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val t = timeAtX(change.position.x, totalMillis, size.width.toFloat())
                        dragging = t
                        onScrub(t)
                    },
                    onDragEnd = {
                        val finalTime = dragging ?: shownTime
                        dragging = null
                        pending = finalTime
                        onScrubEnd(finalTime)
                    },
                    onDragCancel = {
                        dragging = null
                    },
                )
            }
            .pointerInput(totalMillis) {
                detectTapGestures { offset ->
                    val t = timeAtX(offset.x, totalMillis, size.width.toFloat())
                    pending = t
                    onScrubEnd(t)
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
) {
    val pending = picker.pendingStart
    val spans = picker.ranges.map { TimelineSpan(it.startMillis, it.endMillis) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.8f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 时间轴色块
        TimelineBar(
            spans = spans,
            totalMillis = totalMillis,
            playheadMillis = positionMillis,
            highlightIndex = spanIndexAtTime(spans, positionMillis),
            provisional = pending?.let { TimelineSpan(it, positionMillis) },
            onScrubEnd = onSeek,
        )

        // 引导提示与错误提示
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (pending == null) {
                    "挑几段拼起来：播到要开始的地方，按「标记起点」"
                } else {
                    "已定起点 ${Format.formatClock(pending)} —— 播到要结束的地方，按「标记终点」"
                },
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.9f),
            )
            if (picker.message != null) {
                Text(
                    text = picker.message,
                    fontSize = 12.sp,
                    color = AppleColors.SystemRed,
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
                onClick = { picker.onMark(positionMillis) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (pending == null) AppleColors.SystemGreen else AppleColors.SystemBlue,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (pending == null) "标记起点" else "标记终点",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }

            OutlinedButton(
                onClick = { onSeek(fineStepTarget(positionMillis, -FINE_STEP_MILLIS, totalMillis)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("⏮ -1s", fontSize = 12.sp, color = Color.White)
            }

            OutlinedButton(
                onClick = { onSeek(fineStepTarget(positionMillis, FINE_STEP_MILLIS, totalMillis)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("+1s ⏭", fontSize = 12.sp, color = Color.White)
            }

            val previewTarget = previewTargetPosition(pending, picker.ranges)
            val previewLabel = formatPreviewButtonLabel(pending, picker.ranges)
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
                Text("撤销", fontSize = 12.sp, color = if (pending != null || picker.ranges.isNotEmpty()) Color.White else Color.Gray)
            }

            Button(
                onClick = picker.onDone,
                colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (picker.ranges.isEmpty()) "完成" else "完成（${picker.ranges.size} 段）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
}

/**
 * 挑完切片后的确认弹窗，支持勾选是否烧录弹幕、删除某一段。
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
) {
    val totalDuration = ranges.sumOf { (it.endMillis - it.startMillis).coerceAtLeast(0L) }
    val needReencode = (burnDanmaku && hasDanmaku) || (burnSuperChat && hasSuperChat) || (burnSubtitles && hasSubtitles)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("剪辑「$label」", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "挑了 ${ranges.size} 个片段，合计时长 ${Format.formatClock(totalDuration)}",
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
                            Text("删除", color = AppleColors.SystemRed, fontSize = 12.sp)
                        }
                    }
                }

                HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = if (hasDanmaku) Modifier.clickable { onBurnChange(!burnDanmaku) } else Modifier,
                ) {
                    Checkbox(
                        checked = burnDanmaku && hasDanmaku,
                        onCheckedChange = onBurnChange,
                        enabled = hasDanmaku,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (hasDanmaku) "将普通滚动弹幕烧录进画面（需重编码）" else "这一场没有抓到普通弹幕，烧不了",
                        fontSize = 12.sp,
                        color = if (hasDanmaku) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = if (hasSuperChat) Modifier.clickable { onBurnSuperChatChange(!burnSuperChat) } else Modifier,
                ) {
                    Checkbox(
                        checked = burnSuperChat && hasSuperChat,
                        onCheckedChange = onBurnSuperChatChange,
                        enabled = hasSuperChat,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (hasSuperChat) "将醒目留言（SC）烧录进画面（左下角渐变卡片）" else "这一场没有抓到醒目留言（SC）",
                        fontSize = 12.sp,
                        color = if (hasSuperChat) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = if (hasSubtitles) Modifier.clickable { onBurnSubtitlesChange(!burnSubtitles) } else Modifier,
                ) {
                    Checkbox(
                        checked = burnSubtitles && hasSubtitles,
                        onCheckedChange = onBurnSubtitlesChange,
                        enabled = hasSubtitles,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (hasSubtitles) "将字幕烧录进画面（按当前自定义位置与样式硬编码）" else "这一场尚未生成字幕，烧不了",
                        fontSize = 12.sp,
                        color = if (hasSubtitles) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                    )
                }

                Text(
                    text = if (needReencode) {
                        "已启用画面烧录：将按当前显卡硬件/CPU 自动重编码并归档至「导出作品」。"
                    } else {
                        "无损切片将按关键帧瞬时导出至录像目录（clip_001.mp4…）并归档至「导出作品」。"
                    },
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = ranges.isNotEmpty(),
                onClick = onStart,
                colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
            ) {
                Text("开始剪辑", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = AppleColors.LabelSecondary)
            }
        },
    )
}
