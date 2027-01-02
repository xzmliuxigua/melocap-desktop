package com.liverec.desktop.ui.editing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipAudioDucking
import com.liverec.desktop.editing.ClipAudioEnhance
import com.liverec.desktop.editing.ClipColorAdjust
import com.liverec.desktop.editing.ClipKeyframes
import com.liverec.desktop.editing.ClipSpeedCurve
import com.liverec.desktop.editing.FancyTextPreset
import com.liverec.desktop.editing.KaraokeMode
import com.liverec.desktop.editing.KeyframeEasing
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.LoudnessTarget
import com.liverec.desktop.editing.LutPresets
import com.liverec.desktop.editing.SpeedCurvePoint
import com.liverec.desktop.editing.SpeedCurvePreset
import com.liverec.desktop.editing.VocalDenoiseLevel
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.formatClock
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 检视器属性行右侧微型关键帧控制器（`◇ / ◆` 打帧/删帧 + `<` `>` 跳帧 + 缓动切换）。
 *
 * 刻意在微型子组件内部读取 `readPlayheadMs()`，避免 30fps 播放时钟连带重组整棵检视器树。
 */
@Composable
internal fun KeyframeDiamondControls(
    property: KeyframeProperty,
    keyframes: ClipKeyframes,
    segmentStartMs: Long,
    segmentDurationMs: Long,
    currentValue: Float,
    readPlayheadMs: () -> Long,
    onUpdateKeyframes: (ClipKeyframes) -> Unit,
    onSeekPlayhead: ((Long) -> Unit)? = null,
) {
    val points = remember(keyframes, property) { keyframes.points(property) }
    val localMs by remember(segmentStartMs, segmentDurationMs, readPlayheadMs) {
        derivedStateOf { (readPlayheadMs() - segmentStartMs).coerceIn(0L, segmentDurationMs.coerceAtLeast(0L)) }
    }
    val activePoint = remember(points, localMs) {
        points.firstOrNull { abs(it.timeMillis - localMs) <= 40L }
    }
    val prevPoint = remember(points, localMs) {
        points.lastOrNull { it.timeMillis < localMs - 40L }
    }
    val nextPoint = remember(points, localMs) {
        points.firstOrNull { it.timeMillis > localMs + 40L }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (points.isNotEmpty() && onSeekPlayhead != null) {
            AppTooltip(tr("上一个关键帧")) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(EditorDimens.RadiusControl)
                        .pointerHoverIcon(if (prevPoint != null) PointerIcon.Hand else PointerIcon.Default)
                        .clickable(enabled = prevPoint != null) {
                            prevPoint?.let { onSeekPlayhead(segmentStartMs + it.timeMillis) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronLeft,
                        contentDescription = null,
                        tint = if (prevPoint != null) EditorColors.TextSecondary else EditorColors.TextTertiary.copy(alpha = 0.35f),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        AppTooltip(if (activePoint != null) tr("移除当前时刻关键帧") else tr("在播放头处添加关键帧")) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(EditorDimens.RadiusControl)
                    .background(if (activePoint != null) EditorColors.AccentSoft else Color.Transparent)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        val nextKf = if (activePoint != null) {
                            keyframes.removePointNear(property, localMs, toleranceMs = 40L)
                        } else {
                            keyframes.withPoint(property, localMs, currentValue, KeyframeEasing.EASE_IN_OUT)
                        }
                        onUpdateKeyframes(nextKf)
                    },
                contentAlignment = Alignment.Center,
            ) {
                val filled = activePoint != null
                val hasAny = points.isNotEmpty()
                val color = when {
                    filled -> EditorColors.Accent
                    hasAny -> EditorColors.Warning
                    else -> EditorColors.TextTertiary
                }
                Canvas(modifier = Modifier.size(9.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val r = size.minDimension * 0.44f
                    val diamond = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    if (filled) {
                        drawPath(diamond, color = color)
                    } else {
                        drawPath(diamond, color = color, style = Stroke(width = 1.3.dp.toPx()))
                    }
                }
            }
        }

        if (points.isNotEmpty() && onSeekPlayhead != null) {
            AppTooltip(tr("下一个关键帧")) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(EditorDimens.RadiusControl)
                        .pointerHoverIcon(if (nextPoint != null) PointerIcon.Hand else PointerIcon.Default)
                        .clickable(enabled = nextPoint != null) {
                            nextPoint?.let { onSeekPlayhead(segmentStartMs + it.timeMillis) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = if (nextPoint != null) EditorColors.TextSecondary else EditorColors.TextTertiary.copy(alpha = 0.35f),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        if (activePoint != null) {
            val nextEasing = when (activePoint.easing) {
                KeyframeEasing.LINEAR -> KeyframeEasing.EASE_IN_OUT
                KeyframeEasing.EASE_IN_OUT -> KeyframeEasing.EASE_OUT
                KeyframeEasing.EASE_OUT -> KeyframeEasing.EASE_IN
                KeyframeEasing.EASE_IN -> KeyframeEasing.LINEAR
            }
            AppTooltip(tr("点击切换缓动曲线")) {
                Box(
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.Raised)
                        .border(0.6.dp, EditorColors.Divider, EditorDimens.RadiusControl)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            onUpdateKeyframes(
                                keyframes.withPoint(property, activePoint.timeMillis, activePoint.value, nextEasing),
                            )
                        }
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = tr(activePoint.easing.labelZh),
                        fontSize = 9.sp,
                        color = EditorColors.Accent,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 曲线变速交互编辑器：内置 6 套剪映预设 + 可拖拽控制点画布 + 实时原时长→变速后时长读数。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeedCurveEditorSection(
    sourceDurationMillis: Long,
    speedCurve: ClipSpeedCurve?,
    onChangeCurve: (ClipSpeedCurve?) -> Unit,
) {
    val activeCurve = remember(speedCurve) { speedCurve?.sanitized() }
    val displayPoints = remember(activeCurve) {
        activeCurve?.points ?: listOf(SpeedCurvePoint(0f, 1f), SpeedCurvePoint(1f, 1f))
    }
    var draftPoints by remember(activeCurve) { mutableStateOf(displayPoints) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    val latestDraft by rememberUpdatedState(draftPoints)
    val latestCommit by rememberUpdatedState(onChangeCurve)

    val outDurationMs = remember(draftPoints, sourceDurationMillis) {
        ClipSpeedCurve(SpeedCurvePreset.CUSTOM, draftPoints).outputDurationMillis(sourceDurationMillis)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val presetOptions = listOf(
                SpeedCurvePreset.NONE,
                SpeedCurvePreset.MONTAGE,
                SpeedCurvePreset.HERO_MOMENT,
                SpeedCurvePreset.BULLET_TIME,
                SpeedCurvePreset.JUMP_CUT,
                SpeedCurvePreset.FLASH_IN,
                SpeedCurvePreset.FLASH_OUT,
            )
            for (preset in presetOptions) {
                val selected = (activeCurve == null && preset == SpeedCurvePreset.NONE) ||
                    (activeCurve?.preset == preset)
                ProMiniChip(
                    label = tr(preset.labelZh),
                    selected = selected,
                    onClick = {
                        if (preset == SpeedCurvePreset.NONE) {
                            onChangeCurve(null)
                        } else {
                            onChangeCurve(ClipSpeedCurve.fromPreset(preset))
                        }
                    },
                )
            }
        }

        // 交互式变速曲线画布（纵轴 0.2×..6.0×，横轴归一化源进度 0..1）
        val accent = EditorColors.Accent
        val divider = EditorColors.Divider
        val textTertiary = EditorColors.TextTertiary
        val textPrimary = EditorColors.TextPrimary
        val trackBg = EditorColors.Track
        val minSpd = 0.2f
        val maxSpd = 6.0f
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.Track)
                .border(0.7.dp, divider, EditorDimens.RadiusControl)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(sourceDurationMillis) {
                    detectTapGestures(
                        onDoubleTap = { pos ->
                            val padX = 12.dp.toPx()
                            val padY = 12.dp.toPx()
                            val w = (size.width - padX * 2f).coerceAtLeast(1f)
                            val h = (size.height - padY * 2f).coerceAtLeast(1f)
                            val pts = latestDraft
                            // 若双击已有中间点则删除，否则新增控制点
                            val hitIdx = pts.indexOfFirst { pt ->
                                val px = padX + pt.normSource * w
                                val py = padY + (1f - ((pt.speed - minSpd) / (maxSpd - minSpd)).coerceIn(0f, 1f)) * h
                                hypot((pos.x - px).toDouble(), (pos.y - py).toDouble()) <= 14.dp.toPx()
                            }
                            if (hitIdx in 1 until pts.lastIndex) {
                                val next = pts.filterIndexed { i, _ -> i != hitIdx }
                                draftPoints = next
                                latestCommit(ClipSpeedCurve(SpeedCurvePreset.CUSTOM, next).sanitized())
                            } else if (pts.size < 10) {
                                val u = ((pos.x - padX) / w).coerceIn(0.05f, 0.95f)
                                val spd = (minSpd + (1f - ((pos.y - padY) / h).coerceIn(0f, 1f)) * (maxSpd - minSpd))
                                    .coerceIn(ClipSpeedCurve.MIN_CURVE_SPEED, ClipSpeedCurve.MAX_CURVE_SPEED)
                                val next = (pts + SpeedCurvePoint(u, spd)).sortedBy { it.normSource }
                                draftPoints = next
                                latestCommit(ClipSpeedCurve(SpeedCurvePreset.CUSTOM, next).sanitized())
                            }
                        },
                    )
                }
                .pointerInput(sourceDurationMillis) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            val padX = 12.dp.toPx()
                            val padY = 12.dp.toPx()
                            val w = (size.width - padX * 2f).coerceAtLeast(1f)
                            val h = (size.height - padY * 2f).coerceAtLeast(1f)
                            val pts = latestDraft
                            var best = -1
                            var bestDist = 18.dp.toPx()
                            pts.forEachIndexed { idx, pt ->
                                val px = padX + pt.normSource * w
                                val py = padY + (1f - ((pt.speed - minSpd) / (maxSpd - minSpd)).coerceIn(0f, 1f)) * h
                                val d = hypot((pos.x - px).toDouble(), (pos.y - py).toDouble()).toFloat()
                                if (d < bestDist) {
                                    bestDist = d
                                    best = idx
                                }
                            }
                            draggingIndex = best
                        },
                        onDragEnd = {
                            if (draggingIndex >= 0) {
                                draggingIndex = -1
                                latestCommit(ClipSpeedCurve(SpeedCurvePreset.CUSTOM, latestDraft).sanitized())
                            }
                        },
                        onDragCancel = { draggingIndex = -1 },
                        onDrag = { change, _ ->
                            val idx = draggingIndex
                            if (idx !in latestDraft.indices) return@detectDragGestures
                            change.consume()
                            val padX = 12.dp.toPx()
                            val padY = 12.dp.toPx()
                            val w = (size.width - padX * 2f).coerceAtLeast(1f)
                            val h = (size.height - padY * 2f).coerceAtLeast(1f)
                            val pts = latestDraft.toMutableList()
                            val pos = change.position
                            val newSpd = (minSpd + (1f - ((pos.y - padY) / h).coerceIn(0f, 1f)) * (maxSpd - minSpd))
                                .coerceIn(ClipSpeedCurve.MIN_CURVE_SPEED, ClipSpeedCurve.MAX_CURVE_SPEED)
                            val newU = when (idx) {
                                0 -> 0f
                                pts.lastIndex -> 1f
                                else -> {
                                    val leftLim = (pts[idx - 1].normSource + 0.03f).coerceAtMost(0.95f)
                                    val rightLim = (pts[idx + 1].normSource - 0.03f).coerceAtLeast(leftLim)
                                    ((pos.x - padX) / w).coerceIn(leftLim, rightLim)
                                }
                            }
                            pts[idx] = SpeedCurvePoint(newU, newSpd)
                            draftPoints = pts
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val padX = 12.dp.toPx()
                val padY = 12.dp.toPx()
                val w = (size.width - padX * 2f).coerceAtLeast(1f)
                val h = (size.height - padY * 2f).coerceAtLeast(1f)
                fun yForSpeed(v: Float): Float =
                    padY + (1f - ((v - minSpd) / (maxSpd - minSpd)).coerceIn(0f, 1f)) * h

                // 1.0x 基准虚线
                val y1x = yForSpeed(1f)
                drawLine(
                    color = textTertiary.copy(alpha = 0.45f),
                    start = Offset(padX, y1x),
                    end = Offset(padX + w, y1x),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)),
                )

                val pts = draftPoints
                if (pts.size >= 2) {
                    val curvePath = Path()
                    val fillPath = Path()
                    pts.forEachIndexed { idx, pt ->
                        val x = padX + pt.normSource * w
                        val y = yForSpeed(pt.speed)
                        if (idx == 0) {
                            curvePath.moveTo(x, y)
                            fillPath.moveTo(x, padY + h)
                            fillPath.lineTo(x, y)
                        } else {
                            curvePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(padX + w, padY + h)
                    fillPath.close()
                    drawPath(fillPath, color = accent.copy(alpha = 0.14f))
                    drawPath(curvePath, color = accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))

                    pts.forEachIndexed { idx, pt ->
                        val x = padX + pt.normSource * w
                        val y = yForSpeed(pt.speed)
                        val active = idx == draggingIndex
                        drawCircle(
                            color = if (active) textPrimary else accent,
                            radius = if (active) 5.5.dp.toPx() else 4.2.dp.toPx(),
                            center = Offset(x, y),
                        )
                        drawCircle(
                            color = trackBg,
                            radius = 2.dp.toPx(),
                            center = Offset(x, y),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("拖拽点调速 · 双击增删点"),
                fontSize = 10.sp,
                color = EditorColors.TextTertiary,
            )
            Text(
                text = "${formatClock(sourceDurationMillis)} → ${formatClock(outDurationMs)}",
                fontSize = 10.5.sp,
                color = EditorColors.Accent,
                fontWeight = FontWeight.Medium,
                style = TabularNumberStyle,
            )
        }
    }
}

/**
 * 滤镜 / 3D LUT 预设与自定义 `.cube` 导入区（挂在调色面板顶部，支持 0..100% 强度滑块实时预览）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterLutPickerSection(
    colorAdjust: ClipColorAdjust,
    onPreviewColor: (ClipColorAdjust) -> Unit,
    onCommitColor: (ClipColorAdjust) -> Unit,
    onImportCubeLut: (() -> Unit)? = null,
) {
    val clean = remember(colorAdjust) { colorAdjust }
    val hasActiveFilter = !clean.filterPresetId.isNullOrBlank() || !clean.lutRef.isNullOrBlank()
    val lutName = remember(clean.lutRef) {
        clean.lutRef?.substringAfterLast('/')?.substringAfterLast('\\')
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("滤镜与 3D LUT"),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            )
            if (onImportCubeLut != null) {
                Row(
                    modifier = Modifier
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.Raised)
                        .border(0.6.dp, EditorColors.Divider, EditorDimens.RadiusControl)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onImportCubeLut)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.FolderOpen, null, tint = EditorColors.Accent, modifier = Modifier.size(12.dp))
                    Text(tr("导入 .cube"), fontSize = 10.5.sp, color = EditorColors.TextPrimary)
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ProMiniChip(
                label = tr("原图"),
                selected = !hasActiveFilter,
                onClick = {
                    onCommitColor(clean.copy(filterPresetId = null, lutRef = null, filterIntensity = 1f))
                },
            )
            for (preset in LutPresets.all) {
                val selected = clean.lutRef == null && clean.filterPresetId == preset.id
                ProMiniChip(
                    label = tr(preset.labelZh),
                    selected = selected,
                    onClick = {
                        onCommitColor(clean.copy(filterPresetId = preset.id, lutRef = null))
                    },
                )
            }
        }

        if (lutName != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(EditorDimens.RadiusControl)
                    .background(EditorColors.AccentSoft)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "LUT: $lutName",
                    fontSize = 10.5.sp,
                    color = EditorColors.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = tr("清除"),
                    fontSize = 10.5.sp,
                    color = EditorColors.TextSecondary,
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onCommitColor(clean.copy(lutRef = null)) },
                )
            }
        }

        AnimatedVisibility(visible = hasActiveFilter) {
            var draftIntensity by remember(clean.filterPresetId, clean.lutRef, clean.filterIntensity) {
                mutableStateOf(clean.filterIntensity)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("滤镜强度"), fontSize = 11.sp, color = EditorColors.TextSecondary)
                    Text(
                        text = "${(draftIntensity * 100f).roundToInt()}%",
                        fontSize = 11.sp,
                        color = EditorColors.TextPrimary,
                        style = TabularNumberStyle,
                    )
                }
                Slider(
                    value = draftIntensity,
                    onValueChange = { v ->
                        draftIntensity = v
                        onPreviewColor(clean.copy(filterIntensity = v))
                    },
                    onValueChangeFinished = {
                        onCommitColor(clean.copy(filterIntensity = draftIntensity))
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = EditorColors.Accent,
                        activeTrackColor = EditorColors.Accent,
                    ),
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                )
            }
        }
    }
}

/**
 * 音频增强套件（人声降噪 / 人声清晰化 / 响度均衡）+ 可选 BGM 自动闪避区。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioEnhanceAndDuckingSection(
    enhance: ClipAudioEnhance,
    onChangeEnhance: (ClipAudioEnhance) -> Unit,
    ducking: ClipAudioDucking? = null,
    onChangeDucking: ((ClipAudioDucking) -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(EditorDimens.RadiusControl)
            .background(EditorColors.Raised.copy(alpha = 0.55f))
            .border(0.6.dp, EditorColors.Divider, EditorDimens.RadiusControl)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Default.GraphicEq, null, tint = EditorColors.Accent, modifier = Modifier.size(14.dp))
            Text(
                text = tr("人声与音频增强"),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("人声降噪"), fontSize = 10.5.sp, color = EditorColors.TextSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (lv in VocalDenoiseLevel.entries) {
                    ProMiniChip(
                        label = tr(lv.labelZh),
                        selected = enhance.denoise == lv,
                        onClick = { onChangeEnhance(enhance.copy(denoise = lv)) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr("人声清晰化"), fontSize = 11.sp, color = EditorColors.TextPrimary)
                Text(tr("提亮人声频段并柔和压缩动态"), fontSize = 10.sp, color = EditorColors.TextTertiary)
            }
            Switch(
                checked = enhance.vocalEnhance,
                onCheckedChange = { onChangeEnhance(enhance.copy(vocalEnhance = it)) },
                colors = SwitchDefaults.colors(checkedThumbColor = EditorColors.OnAccent, checkedTrackColor = EditorColors.Accent),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("响度均衡"), fontSize = 10.5.sp, color = EditorColors.TextSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (target in LoudnessTarget.entries) {
                    ProMiniChip(
                        label = tr(target.labelZh),
                        selected = enhance.loudness == target,
                        onClick = { onChangeEnhance(enhance.copy(loudness = target)) },
                    )
                }
            }
        }

        if (ducking != null && onChangeDucking != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.7.dp)
                    .background(EditorColors.Divider),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("人声自动闪避"), fontSize = 11.sp, color = EditorColors.TextPrimary)
                    Text(tr("主轨有人声时自动柔和压低此配乐"), fontSize = 10.sp, color = EditorColors.TextTertiary)
                }
                Switch(
                    checked = ducking.enabled,
                    onCheckedChange = { onChangeDucking(ducking.copy(enabled = it)) },
                    colors = SwitchDefaults.colors(checkedThumbColor = EditorColors.OnAccent, checkedTrackColor = EditorColors.Accent),
                )
            }
            AnimatedVisibility(visible = ducking.enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("闪避目标音量"), fontSize = 10.5.sp, color = EditorColors.TextSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        for ((vol, label) in listOf(0.15f to "15%", 0.25f to "25%", 0.35f to "35%", 0.50f to "50%")) {
                            ProMiniChip(
                                label = label,
                                selected = abs(ducking.duckToVolume - vol) < 0.03f,
                                onClick = { onChangeDucking(ducking.copy(duckToVolume = vol)) },
                            )
                        }
                    }
                    Text(tr("恢复平滑度"), fontSize = 10.5.sp, color = EditorColors.TextSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        for ((relMs, label) in listOf(220L to "快速", 450L to "自然", 800L to "柔和")) {
                            ProMiniChip(
                                label = tr(label),
                                selected = abs(ducking.releaseMillis - relMs) <= 60L,
                                onClick = { onChangeDucking(ducking.copy(releaseMillis = relMs)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 自由文字花字样式选择器（7 套预设，预览与导出 Skia PNG 1:1 对齐）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FancyTextPresetRow(
    selectedPresetId: String,
    onSelectPreset: (FancyTextPreset) -> Unit,
) {
    val active = remember(selectedPresetId) { FancyTextPreset.fromId(selectedPresetId) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(tr("花字样式模板"), fontSize = 11.sp, color = EditorColors.TextSecondary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            for (preset in FancyTextPreset.entries) {
                ProMiniChip(
                    label = tr(preset.labelZh),
                    selected = preset == active,
                    onClick = { onSelectPreset(preset) },
                )
            }
        }
    }
}

/** 字幕样式面板扩展：花字预设 + 卡拉 OK 逐字高亮模式与高亮色。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KaraokeSubtitleStyleSection(
    style: SubtitleStyleConfig,
    onUpdateStyle: (SubtitleStyleConfig) -> Unit,
) {
    val clean = remember(style) { style.sanitized() }
    val activePreset = remember(clean.fancyPresetId) { FancyTextPreset.fromId(clean.fancyPresetId) }
    val activeKaraoke = remember(clean.karaokeMode) { KaraokeMode.fromKey(clean.karaokeMode) }
    val highlightSwatches = remember {
        listOf(
            0xFFFFD600L to "明黄",
            0xFF38BDF8L to "天青",
            0xFFFF5C8AL to "樱粉",
            0xFF4ADE80L to "青柠",
            0xFFFF8A3DL to "暖橙",
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(EditorDimens.RadiusControl)
            .background(EditorColors.Raised.copy(alpha = 0.55f))
            .border(0.6.dp, EditorColors.Divider, EditorDimens.RadiusControl)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FancyTextPresetRow(
            selectedPresetId = activePreset.id,
            onSelectPreset = { onUpdateStyle(clean.copy(fancyPresetId = it.id)) },
        )

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(tr("逐字高亮动效"), fontSize = 11.sp, color = EditorColors.TextSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (mode in KaraokeMode.entries) {
                    ProMiniChip(
                        label = tr(mode.labelZh),
                        selected = activeKaraoke == mode,
                        onClick = { onUpdateStyle(clean.copy(karaokeMode = mode.key)) },
                    )
                }
            }
        }

        AnimatedVisibility(visible = activeKaraoke != KaraokeMode.OFF) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("高亮色"), fontSize = 10.5.sp, color = EditorColors.TextSecondary)
                for ((argb, label) in highlightSwatches) {
                    val selected = clean.highlightColorArgb == argb
                    AppTooltip(tr(label)) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color(argb.toInt()))
                                .border(
                                    width = if (selected) 2.dp else 0.8.dp,
                                    color = if (selected) EditorColors.Accent else EditorColors.Divider,
                                    shape = CircleShape,
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onUpdateStyle(clean.copy(highlightColorArgb = argb)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProMiniChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(EditorDimens.RadiusControl)
            .background(if (selected) EditorColors.AccentSoft else EditorColors.Raised)
            .border(
                width = if (selected) 1.dp else 0.6.dp,
                color = if (selected) EditorColors.Accent else EditorColors.Divider,
                shape = EditorDimens.RadiusControl,
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) EditorColors.Accent else EditorColors.TextPrimary,
            maxLines = 1,
        )
    }
}
