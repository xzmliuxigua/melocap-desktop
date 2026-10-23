package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.resolvePlayheadSegment
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/** 时间线上一秒占多少 dp。夹在 [MIN_BLOCK_WIDTH]..[MAX_BLOCK_WIDTH] 之间。 */
private const val DP_PER_SECOND = 14f
private val MIN_BLOCK_WIDTH = 76.dp
private val MAX_BLOCK_WIDTH = 320.dp

private fun blockWidthOf(segment: ClipSegment): Dp =
    (segment.durationMillis / 1000f * DP_PER_SECOND).dp.coerceIn(MIN_BLOCK_WIDTH, MAX_BLOCK_WIDTH)

/**
 * 横向时间线。每一段一个带编号的块。
 *
 * ## 换位为什么是双轨
 *
 * 拖拽是直觉操作，但**块窄的时候鼠标拖不准** —— 一段 1 秒的画面只有 76dp 宽，
 * 而落点判据是「相邻两块宽度之和的一半」，在 150% 缩放的屏幕上这不到 60 像素。
 * 所以每块下面还挂着 ←/→ 两个按钮：拖不动的时候有个确定能用的办法。
 *
 * ## 落点判据
 *
 * 拖拽累计量超过「本块 + 目标块宽度之和的一半」才换位，和 Android 端
 * `dragTargetIndex` 一致。不这么做的话，手指一抖就换位，用户会觉得自己在跟时间线打架。
 * ## 播放头为什么画在块里
 *
 * 时间线是横向滚动的，块宽还被夹在 76..320dp，所以整条线的总像素宽
 * 跟时间不成正比。但**单块内部** x 与时间是严格线性的。
 * 于是每块自己算「播放头在不在我这一段里」，在就画一条竖线 —— 不需要知道总宽度，
 * 也不受横向滚动影响。
 *
 * ## 点选和拖拽换位怎么共存
 *
 * 两个手势检测器挂在同一个节点上：`detectTapGestures` 负责 seek，
 * `detectHorizontalDragGestures` 负责换位。tap 带触摸阈值，一旦水平位移超阈值它就自己
 * 放弃，不会把一次拖拽误判成一次点击。这和播放器进度条是同一套行为。
 */
@Composable
fun ClipTimeline(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    /** 成片全局时间轴上的播放头位置。 */
    playheadMs: Long,
    onSelect: (Int) -> Unit,
    /** 点中第 [index] 块的某一处：该块内偏移 [offsetInSegmentMs]。 */
    onSeek: (index: Int, offsetInSegmentMs: Long) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val widths = remember(segments) { segments.map { blockWidthOf(it) } }
    val widthsPx = remember(widths, density) { widths.map { with(density) { it.toPx() } } }
    // 播放头落在哪一段、段内多深 —— 用剪辑逻辑层那同一个函数判定，
    // 免得「时间线画在哪儿」和「分割切在哪儿」各算一套、接缝处对不上
    val located = remember(segments, playheadMs) { resolvePlayheadSegment(segments, playheadMs) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        segments.forEachIndexed { index, segment ->
            ClipBlock(
                index = index,
                segment = segment,
                width = widths[index],
                widthsPx = widthsPx,
                selected = index == selectedIndex,
                // 只有 resolvePlayheadSegment 指定的那一段画线；接缝处只归后一段
                playheadOffsetMs = located?.takeIf { it.first == index }?.second,
                onSelect = { onSelect(index) },
                onSeek = { fraction -> onSeek(index, (fraction * segment.durationMillis).toLong()) },
                onMove = onMove,
            )
        }
    }
}

@Composable
private fun ClipBlock(
    index: Int,
    segment: ClipSegment,
    width: Dp,
    widthsPx: List<Float>,
    selected: Boolean,
    /** 播放头落在这一段里时的段内偏移；不在这段里时为 `null`。 */
    playheadOffsetMs: Long?,
    onSelect: () -> Unit,
    /** 参数是点击位置在块内的比例（0..1）。 */
    onSeek: (fraction: Float) -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    // 换位之后 index 会变，但手势不该被打断 —— 用 UpdatedState 拿到最新下标与宽度表。
    // 回调也要包：它们捕获了组合时的 index，pointerInput 的 key 不含 index，
    // 不包的话换位后点一下会选中**旧位置**那一段
    val currentIndex by rememberUpdatedState(index)
    val currentWidths by rememberUpdatedState(widthsPx)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val dragAccum = remember(segment.id) { mutableStateOf(0f) }

    val isStill = segment is ClipSegment.Still
    val accent = if (selected) AppleColors.SystemGreen else AppleColors.HairlineBorder
    // 实际渲染宽度。`width.toPx()` 是请求宽度，但布局可能因约束而略有出入；
    // seek 要把点击位置换算成时间，用真实宽度才不会系统性偏移
    var measuredWidthPx by remember(segment.id) { mutableStateOf(0f) }
    val widthPx = if (measuredWidthPx > 0f) measuredWidthPx else with(LocalDensity.current) { width.toPx() }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .width(width)
                .height(88.dp)
                .clip(AppDimens.RadiusControl)
                .background(
                    if (selected) AppleColors.SystemGreen.copy(alpha = 0.10f)
                    else AppleColors.SurfaceElevated,
                )
                .border(if (selected) 1.6.dp else 0.8.dp, accent, AppDimens.RadiusControl)
                .onSizeChanged { measuredWidthPx = it.width.toFloat() }
                // 播放头竖线。必须在 padding 之前，否则整体偏移 8dp
                .drawBehind {
                    val offset = playheadOffsetMs ?: return@drawBehind
                    val duration = segment.durationMillis
                    if (duration <= 0L) return@drawBehind
                    val x = (offset.toFloat() / duration * size.width)
                        .coerceIn(0f, size.width)
                    val strokeWidth = 2.dp.toPx()
                    drawRect(
                        color = AppleColors.SystemGreen,
                        topLeft = Offset(x - strokeWidth / 2f, 0f),
                        size = Size(strokeWidth, size.height),
                    )
                }
                // 点一下 = 选中 + 把播放头挪到点击处。
                // 必须用 detectTapGestures 而不是 clickable：后者只给回调不给坐标，
                // 算不出点在了段内哪个位置。
                .pointerInput(segment.id) {
                    detectTapGestures { tapOffset ->
                        currentOnSelect()
                        if (widthPx > 0f) {
                            currentOnSeek((tapOffset.x / widthPx).coerceIn(0f, 1f))
                        }
                    }
                }
                .pointerInput(segment.id) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragAccum.value = 0f },
                        onDragEnd = { dragAccum.value = 0f },
                        onDragCancel = { dragAccum.value = 0f },
                    ) { change, dragAmount ->
                        change.consume()
                        dragAccum.value += dragAmount
                        val i = currentIndex
                        val px = currentWidths
                        val accumulated = dragAccum.value
                        if (accumulated > 0f) {
                            val neighbour = px.getOrNull(i + 1)
                            if (neighbour != null && accumulated > (px[i] + neighbour) / 2f) {
                                dragAccum.value = 0f
                                onMove(i, i + 1)
                            }
                        } else if (accumulated < 0f) {
                            val neighbour = px.getOrNull(i - 1)
                            if (neighbour != null && -accumulated > (px[i] + neighbour) / 2f) {
                                dragAccum.value = 0f
                                onMove(i, i - 1)
                            }
                        }
                    }
                }
                .padding(8.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(AppDimens.RadiusCircle)
                            .background(
                                if (selected) AppleColors.SystemGreen
                                else AppleColors.CardBackground,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (index + 1).toString(),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) androidx.compose.ui.graphics.Color.White
                            else AppleColors.LabelSecondary,
                            style = TabularNumberStyle,
                        )
                    }
                    Icon(
                        imageVector = if (isStill) Icons.Default.Image else Icons.Default.Movie,
                        contentDescription = null,
                        tint = AppleColors.LabelTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = if (isStill) "图片" else "第 ${index + 1} 段",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = Format.formatDuration(segment.durationMillis),
                    fontSize = 10.sp,
                    color = AppleColors.LabelSecondary,
                    style = TabularNumberStyle,
                )
            }
        }

        Row(
            modifier = Modifier.padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TinyMoveButton(
                icon = Icons.Default.ChevronLeft,
                description = "前移",
                enabled = index > 0,
                onClick = { onMove(index, index - 1) },
            )
            Text(
                text = "换位",
                fontSize = 9.sp,
                color = AppleColors.LabelQuaternary,
            )
            TinyMoveButton(
                icon = Icons.Default.ChevronRight,
                description = "后移",
                enabled = index < widthsPx.size - 1,
                onClick = { onMove(index, index + 1) },
            )
        }
    }
}

@Composable
private fun TinyMoveButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(AppDimens.RadiusControl)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) AppleColors.LabelSecondary else AppleColors.LabelQuaternary.copy(alpha = 0.4f),
            modifier = Modifier.size(14.dp),
        )
    }
}
