package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.editing.ClipMaterialResolver
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.formatClock
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

/**
 * Final Cut Pro 风格素材源入出点打点选段（3-Point Insert）对话框。
 *
 * 允许在拖入长录播前先用 `I` / `O` 圈选精确源时间区间 `[inMs, outMs]`，
 * 再一键「追加到末尾」、「播放头插入」或「作为画中画添加」。
 */
@Composable
fun SourceRangeDialog(
    item: MaterialItem,
    resolver: ClipMaterialResolver?,
    ffmpegPath: String,
    onDismiss: () -> Unit,
    onAppendRange: (ClipRange) -> Unit,
    onInsertAtPlayheadRange: (ClipRange) -> Unit,
    onAddAsPipRange: ((ClipRange) -> Unit)? = null,
) {
    val probedDurationMs by produceState<Long?>(initialValue = null, key1 = item.id, key2 = ffmpegPath) {
        value = withContext(Dispatchers.IO) {
            val mat = runCatching { resolver?.resolve(item.source) }.getOrNull()
            val matDur = mat?.parts?.maxOfOrNull { it.endMillis }
                ?.takeIf { it in 1L until Long.MAX_VALUE }
            if (matDur != null) {
                matDur
            } else {
                val p = runCatching { MediaProbe.probe(item.file, ffmpegPath) }.getOrNull()
                p?.durationMillis?.takeIf { it > 0L } ?: 0L
            }
        }
    }

    val coverBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = item.coverFile?.absolutePath) {
        val cf = item.coverFile ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { SkiaImage.makeFromEncoded(cf.readBytes()).toComposeImageBitmap() }.getOrNull()
        }
    }

    val totalMs = (probedDurationMs ?: 0L).coerceAtLeast(0L)
    var inMs by remember(item.id) { mutableLongStateOf(0L) }
    var outMs by remember(item.id) { mutableLongStateOf(0L) }
    var outInitialized by remember(item.id) { mutableStateOf(false) }
    var cursorMs by remember(item.id) { mutableLongStateOf(0L) }
    var validationTip by remember(item.id) { mutableStateOf<String?>(null) }
    if (!outInitialized && totalMs > 0L) {
        outMs = totalMs
        outInitialized = true
    }

    val effectiveOutMs = if (outMs > inMs) outMs else totalMs
    val selectedDurationMs = (effectiveOutMs - inMs).coerceAtLeast(0L)
    val canCommit = totalMs >= MIN_VIDEO_MILLIS && selectedDurationMs >= MIN_VIDEO_MILLIS

    fun setInAtCursor() {
        val clamped = cursorMs.coerceIn(0L, (totalMs - MIN_VIDEO_MILLIS).coerceAtLeast(0L))
        inMs = clamped
        if (outMs <= clamped + MIN_VIDEO_MILLIS) outMs = totalMs
        validationTip = null
    }

    fun setOutAtCursor() {
        val clamped = cursorMs.coerceIn(MIN_VIDEO_MILLIS, totalMs.coerceAtLeast(MIN_VIDEO_MILLIS))
        outMs = clamped
        if (inMs >= clamped - MIN_VIDEO_MILLIS) inMs = 0L
        validationTip = null
    }

    fun commitRange(action: (ClipRange) -> Unit) {
        if (!canCommit) {
            validationTip = "所选区间太短，至少需要 ${MIN_VIDEO_MILLIS}ms"
            return
        }
        action(ClipRange(inMs, effectiveOutMs))
        onDismiss()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 520.dp, max = 640.dp)
                .fillMaxWidth(0.62f)
                .clip(RoundedCornerShape(8.dp))
                .background(EditorColors.Panel)
                .border(1.dp, EditorColors.Divider, RoundedCornerShape(8.dp))
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (ev.key) {
                        Key.I -> { setInAtCursor(); true }
                        Key.O -> { setOutAtCursor(); true }
                        Key.Escape -> { onDismiss(); true }
                        else -> false
                    }
                }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    tint = EditorColors.Accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = tr("源素材打点选段 (I/O)"),
                        color = EditorColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = item.title,
                        color = EditorColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AppTooltip(tr("关闭 (Esc)")) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = tr("关闭"), tint = EditorColors.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(EditorDimens.RadiusControl)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = coverBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Movie, contentDescription = null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(36.dp))
                        Text(
                            text = if (probedDurationMs == null) tr("正在读取素材时长…") else tr("拖动下方滑块定位入点 (I) 与出点 (O)"),
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "IN ${formatClock(inMs)}",
                            color = EditorColors.Accent,
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                        )
                        Text(
                            text = "${tr("选段")} ${formatClock(selectedDurationMs)}",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                        )
                        Text(
                            text = "OUT ${formatClock(effectiveOutMs)}",
                            color = EditorColors.Accent,
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }

            if (totalMs > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${tr("当前位置")} ${formatClock(cursorMs)}",
                            color = EditorColors.TextPrimary,
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                        )
                        Text(
                            text = "${tr("总时长")} ${formatClock(totalMs)}",
                            color = EditorColors.TextSecondary,
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                        )
                    }
                    Slider(
                        value = (cursorMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { cursorMs = (it * totalMs).toLong().coerceIn(0L, totalMs) },
                        colors = SliderDefaults.colors(
                            thumbColor = EditorColors.Accent,
                            activeTrackColor = EditorColors.Accent,
                            inactiveTrackColor = EditorColors.Divider,
                        ),
                    )
                    // 选段可视化范围条
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(EditorColors.Raised),
                    ) {
                        val startFrac = (inMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                        val endFrac = (effectiveOutMs.toFloat() / totalMs.toFloat()).coerceIn(startFrac, 1f)
                        Row(Modifier.fillMaxWidth()) {
                            if (startFrac > 0.001f) Spacer(Modifier.weight(startFrac))
                            val span = (endFrac - startFrac).coerceAtLeast(0.01f)
                            Box(
                                Modifier
                                    .weight(span)
                                    .height(6.dp)
                                    .background(EditorColors.Accent.copy(alpha = 0.78f)),
                            )
                            val tail = (1f - endFrac).coerceAtLeast(0f)
                            if (tail > 0.001f) Spacer(Modifier.weight(tail))
                        }
                    }
                }
            } else if (probedDurationMs != null) {
                Text(
                    text = tr("无法探测该素材时长，请先确认文件完整或直接追加到轨道。"),
                    color = EditorColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }

            if (validationTip != null) {
                Text(validationTip.orEmpty(), color = EditorColors.Warning, fontSize = 11.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallActionChip(label = tr("设为入点 (I)"), onClick = { setInAtCursor() }, enabled = totalMs > 0L)
                SmallActionChip(label = tr("设为出点 (O)"), onClick = { setOutAtCursor() }, enabled = totalMs > 0L)
                SmallActionChip(
                    label = tr("重置"),
                    onClick = {
                        inMs = 0L
                        outMs = totalMs
                        cursorMs = 0L
                        validationTip = null
                    },
                    enabled = totalMs > 0L,
                )
                Spacer(Modifier.weight(1f))
                if (onAddAsPipRange != null && item.tab != MaterialTab.AUDIO) {
                    val pipAllowed = canCommit && inMs == 0L
                    AppTooltip(
                        if (inMs > 0L) tr("画中画暂不支持非零入点，请将入点设为 00:00")
                        else tr("以选段时长添加为画中画"),
                    ) {
                        OutlinedButton(
                            onClick = { commitRange(onAddAsPipRange) },
                            enabled = pipAllowed,
                        ) {
                            Text(tr("画中画"), fontSize = 12.sp)
                        }
                    }
                }
                OutlinedButton(
                    onClick = { commitRange(onInsertAtPlayheadRange) },
                    enabled = canCommit,
                ) {
                    Text(tr("播放头插入"), fontSize = 12.sp)
                }
                Button(
                    onClick = { commitRange(onAppendRange) },
                    enabled = canCommit,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EditorColors.Accent,
                        contentColor = Color.Black,
                    ),
                ) {
                    Text(tr("追加末尾"), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun SmallActionChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(EditorDimens.RadiusControl)
            .background(if (enabled) EditorColors.Raised else EditorColors.Raised.copy(alpha = 0.4f))
            .border(1.dp, EditorColors.Divider, EditorDimens.RadiusControl)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = if (enabled) EditorColors.TextPrimary else EditorColors.TextTertiary,
        )
    }
}
