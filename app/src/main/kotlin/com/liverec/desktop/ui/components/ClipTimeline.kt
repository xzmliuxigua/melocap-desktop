package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipSegment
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
 */
@Composable
fun ClipTimeline(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val widths = remember(segments) { segments.map { blockWidthOf(it) } }
    val widthsPx = remember(widths, density) { widths.map { with(density) { it.toPx() } } }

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
                onSelect = { onSelect(index) },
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
    onSelect: () -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    // 换位之后 index 会变，但手势不该被打断 —— 用 UpdatedState 拿到最新下标
    val currentIndex by rememberUpdatedState(index)
    val dragAccum = remember(segment.id) { mutableStateOf(0f) }

    val isStill = segment is ClipSegment.Still
    val accent = if (selected) AppleColors.SystemGreen else AppleColors.HairlineBorder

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
                .clickable(onClick = onSelect)
                .pointerInput(segment.id, widthsPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragAccum.value = 0f },
                        onDragEnd = { dragAccum.value = 0f },
                        onDragCancel = { dragAccum.value = 0f },
                    ) { change, dragAmount ->
                        change.consume()
                        dragAccum.value += dragAmount
                        val i = currentIndex
                        val accumulated = dragAccum.value
                        if (accumulated > 0f) {
                            val neighbour = widthsPx.getOrNull(i + 1)
                            if (neighbour != null && accumulated > (widthsPx[i] + neighbour) / 2f) {
                                dragAccum.value = 0f
                                onMove(i, i + 1)
                            }
                        } else if (accumulated < 0f) {
                            val neighbour = widthsPx.getOrNull(i - 1)
                            if (neighbour != null && -accumulated > (widthsPx[i] + neighbour) / 2f) {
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
