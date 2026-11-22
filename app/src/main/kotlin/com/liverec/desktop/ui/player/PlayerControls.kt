package com.liverec.desktop.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.player.PlaybackAbRepeat
import com.liverec.desktop.player.PlaybackBookmark
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlin.math.roundToInt

/**
 * 播放器时间轴。
 *
 * ## 拖动时为什么不实时 seek
 *
 * 每次 seek 都要杀掉并重启 ffmpeg（`-ss` 是启动参数），一次重启 100~300ms。
 * 如果拖动过程中每移动一像素就 seek，画面会疯狂闪烁、进程反复启停。
 * 所以拖动期间只更新本地预览位置，**松手才真正 seek 一次**。
 */
@Composable
fun PlayerSeekBar(
    positionMillis: Long,
    durationMillis: Long,
    abRepeat: PlaybackAbRepeat,
    bookmarks: List<PlaybackBookmark>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragPreview by remember { mutableStateOf(0L) }

    val shown = if (dragging) dragPreview else positionMillis
    val ratio = if (durationMillis > 0) (shown.toFloat() / durationMillis).coerceIn(0f, 1f) else 0f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(durationMillis) {
                detectTapGestures { offset ->
                    if (durationMillis > 0 && size.width > 0) {
                        onSeek((offset.x / size.width * durationMillis).toLong())
                    }
                }
            }
            .pointerInput(durationMillis) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (durationMillis > 0 && size.width > 0) {
                            dragging = true
                            dragPreview = (offset.x / size.width * durationMillis)
                                .toLong().coerceIn(0L, durationMillis)
                        }
                    },
                    onDragEnd = {
                        dragging = false
                        onSeek(dragPreview)
                    },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    if (durationMillis > 0 && size.width > 0) {
                        dragPreview = (change.position.x / size.width * durationMillis)
                            .toLong().coerceIn(0L, durationMillis)
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(28.dp)) {
            val trackHeight = 4.dp.toPx()
            val cy = size.height / 2f
            val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // 底轨
            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(0f, cy - trackHeight / 2f),
                size = Size(size.width, trackHeight),
                cornerRadius = radius,
            )

            // A-B 区间
            if (abRepeat.isActive && durationMillis > 0) {
                val startRatio = (abRepeat.startMs ?: 0L).toFloat() / durationMillis
                val endRatio = (abRepeat.endMs ?: 0L).toFloat() / durationMillis
                drawRoundRect(
                    color = StatusColors.Queued.copy(alpha = 0.45f),
                    topLeft = Offset(size.width * startRatio, cy - trackHeight / 2f),
                    size = Size(size.width * (endRatio - startRatio), trackHeight),
                    cornerRadius = radius,
                )
            }

            // 已播进度
            drawRoundRect(
                color = EditorColors.Accent,
                topLeft = Offset(0f, cy - trackHeight / 2f),
                size = Size(size.width * ratio, trackHeight),
                cornerRadius = radius,
            )

            // 书签刻度
            bookmarks.forEach { bm ->
                if (durationMillis > 0) {
                    val x = size.width * (bm.positionMs.toFloat() / durationMillis).coerceIn(0f, 1f)
                    drawCircle(
                        color = StatusColors.Live,
                        radius = 2.5.dp.toPx(),
                        center = Offset(x, cy - trackHeight / 2f - 5.dp.toPx()),
                    )
                }
            }

            // 拖柄
            val thumbX = size.width * ratio
            drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(thumbX, cy))
            drawCircle(color = EditorColors.Accent, radius = 4.dp.toPx(), center = Offset(thumbX, cy))
        }
    }
}

/**
 * 控制栏用的图标按钮。
 *
 * 不直接用 `IconButton`：Material 的 IconButton 最小尺寸 48dp，
 * 播放器控制栏一排放十个就撑爆了，桌面端鼠标点击 28dp 完全够。
 */
@Composable
fun PlayerIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.28f)
        active -> EditorColors.Accent
        else -> Color.White.copy(alpha = 0.88f)
    }
    var focused by remember { mutableStateOf(false) }
    AppTooltip(text = contentDescription.orEmpty()) {
        Box(
            modifier = modifier
                .size(30.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (active) EditorColors.Accent.copy(alpha = 0.16f) else Color.Transparent)
                .border(if (focused) 1.5.dp else 0.dp, if (focused) EditorColors.Accent else Color.Transparent, RoundedCornerShape(7.dp))
                .onFocusChanged { focused = it.isFocused }
                .semantics { selected = active }
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 带文字的胶囊按钮（倍速、AB、步长这类需要显示当前值的）。 */
@Composable
fun PlayerPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val bg = if (active) EditorColors.Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f)
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.28f)
        active -> EditorColors.TextPrimary
        else -> Color.White.copy(alpha = 0.85f)
    }
    Box(
        modifier = modifier
            .height(26.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            style = TabularNumberStyle,
            fontWeight = FontWeight.Medium,
            color = fg,
        )
    }
}

/** 时间显示：总时长 / 剩余倒计时两种模式（对齐移动端 `PlaybackTimeDisplayMode`）。 */
@Composable
fun PlayerClock(
    positionMillis: Long,
    durationMillis: Long,
    remaining: Boolean,
    modifier: Modifier = Modifier,
) {
    val text = if (remaining) {
        "-${formatPlayerClock((durationMillis - positionMillis).coerceAtLeast(0L))} / ${formatPlayerClock(durationMillis)}"
    } else {
        "${formatPlayerClock(positionMillis)} / ${formatPlayerClock(durationMillis)}"
    }
    Text(
        text = text,
        fontSize = 11.sp,
        style = TabularNumberStyle,
        color = Color.White.copy(alpha = 0.75f),
        fontWeight = FontWeight.Medium,
        modifier = modifier,
    )
}

/** 控制栏里的一组按钮之间的分隔。 */
@Composable
fun PlayerDivider() {
    Spacer(
        modifier = Modifier
            .width(1.dp)
            .height(14.dp)
            .background(Color.White.copy(alpha = 0.12f)),
    )
}

/** 顶部/底部浮层的统一渐变底，保证浅色画面上文字也能看清。 */
@Composable
fun PlayerScrim(
    modifier: Modifier = Modifier,
    top: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.background(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                colors = if (top) {
                    listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                } else {
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                },
            ),
        ),
    ) {
        content()
    }
}
