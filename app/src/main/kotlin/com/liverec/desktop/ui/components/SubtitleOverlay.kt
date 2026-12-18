package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.translate.SUBTITLE_REFERENCE_WIDTH
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleTrack
import com.liverec.desktop.translate.calculateSubtitleBoxX
import com.liverec.desktop.translate.calculateSubtitleBoxY
import com.liverec.desktop.ui.player.fitVideoRect
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.EditorColors
import kotlin.math.roundToInt

/**
 * 字幕叠层组件：与硬压制 ASS 共用参考坐标（360 虚拟画幅比例 + 百分比位置）。
 * 支持自由拖动定位与自定义字号/对齐/颜色/底色透明度/阴影。
 */
@Composable
fun SubtitleOverlay(
    cues: List<SubtitleCue>,
    positionMillis: Long,
    modifier: Modifier = Modifier,
    bottomInset: Int = 24,
    style: SubtitleStyleConfig = SubtitleStyleConfig(),
    videoWidth: Int = 0,
    videoHeight: Int = 0,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    adjusting: Boolean = false,
    onPositionChange: ((Float, Int) -> Unit)? = null,
) {
    val track = remember(cues) { SubtitleTrack(cues) }
    val cue = track.at(positionMillis)
        ?: if (adjusting || onPositionChange != null) {
            SubtitleCue(0L, Long.MAX_VALUE, tr("字幕预览（鼠标按住可拖动位置）"), "Subtitle Preview")
        } else {
            null
        }
        ?: return

    val clean = remember(style) { style.sanitized() }
    val density = LocalDensity.current
    val latestPositionChange by rememberUpdatedState(onPositionChange)
    var measuredBox by remember { mutableStateOf(IntSize.Zero) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val availW = constraints.maxWidth.toFloat()
        val availH = constraints.maxHeight.toFloat()
        if (availW <= 0f || availH <= 0f) return@BoxWithConstraints

        val rect = fitVideoRect(availW, availH, videoWidth, videoHeight, resizeMode, rotation, zoom)
        val frameW = rect.width.coerceAtLeast(1f)
        val frameH = rect.height.coerceAtLeast(1f)
        val refScale = (frameW / SUBTITLE_REFERENCE_WIDTH).coerceIn(0.6f, 4f)
        val scaledFontSp = with(density) { (clean.fontSizeSp * refScale).coerceIn(11f, 64f).toSp() }
        val scaledSubFontSp = with(density) { (clean.fontSizeSp * 0.86f * refScale).coerceIn(10f, 56f).toSp() }
        val maxBoxWidthDp = with(density) { (frameW * 0.92f).toDp() }
        val textAlign = when (clean.alignMode) {
            SubtitleAlign.LEFT -> TextAlign.Start
            SubtitleAlign.CENTER -> TextAlign.Center
            SubtitleAlign.RIGHT -> TextAlign.End
        }
        val boxW = measuredBox.width.toFloat().coerceAtLeast(1f)
        val boxH = measuredBox.height.toFloat().coerceAtLeast(1f)
        val relX = calculateSubtitleBoxX(frameW.roundToInt(), boxW, clean.alignMode, clean.posXPercent)
        val relY = calculateSubtitleBoxY(frameH.roundToInt(), clean.posYPercent, boxH)
        val absLeft = rect.left + relX
        var absTop = rect.top + relY
        if (!adjusting && onPositionChange == null && bottomInset > 0) {
            val insetPx = with(density) { bottomInset.dp.toPx() }
            val maxAllowedTop = (availH - insetPx - boxH).coerceAtLeast(rect.top)
            if (absTop > maxAllowedTop && clean.posYPercent >= 65) {
                absTop = maxAllowedTop
            }
        }

        val latestOrigin by rememberUpdatedState(Offset(absLeft, absTop))
        val latestRect by rememberUpdatedState(rect)
        val latestBoxSize by rememberUpdatedState(Offset(boxW, boxH))

        val shadow = if (clean.hasShadow) {
            Shadow(color = Color.Black.copy(alpha = 0.9f), offset = Offset(0f, 1.5f), blurRadius = 3f)
        } else null
        val bgAlpha = clean.bgOpacityPercent / 100f
        val primaryColor = Color((clean.textColorArgb and 0xFFFFFFFFL).toInt())

        Box(
            modifier = Modifier
                .offset { IntOffset(absLeft.roundToInt(), absTop.roundToInt()) }
                .onSizeChanged { measuredBox = it }
                .widthIn(max = maxBoxWidthDp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = bgAlpha))
                .then(
                    if (adjusting || onPositionChange != null) {
                        Modifier
                            .border(1.2.dp, EditorColors.Accent.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    waitForUpOrCancellation()?.consume()
                                }
                            }
                            .pointerInput(frameW, frameH) {
                                var pointerStart = Offset.Zero
                                var centerStart = Offset.Zero
                                detectDragGestures(
                                    onDragStart = { local ->
                                        pointerStart = latestOrigin + local
                                        centerStart = latestOrigin + Offset(latestBoxSize.x / 2f, latestBoxSize.y / 2f)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val delta = latestOrigin + change.position - pointerStart
                                        val center = centerStart + delta
                                        val r = latestRect
                                        val xPct = ((center.x - r.left) * 100f / r.width.coerceAtLeast(1f))
                                            .coerceIn(0f, 100f)
                                        val yPct = ((center.y - r.top) * 100f / r.height.coerceAtLeast(1f))
                                            .roundToInt().coerceIn(0, 100)
                                        latestPositionChange?.invoke(xPct, yPct)
                                    },
                                )
                            }
                    } else Modifier,
                )
                .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Column(horizontalAlignment = when (clean.alignMode) {
                SubtitleAlign.LEFT -> androidx.compose.ui.Alignment.Start
                SubtitleAlign.CENTER -> androidx.compose.ui.Alignment.CenterHorizontally
                SubtitleAlign.RIGHT -> androidx.compose.ui.Alignment.End
            }) {
                if (cue.source.isNotBlank()) {
                    Text(
                        text = cue.source,
                        style = TextStyle(
                            color = primaryColor,
                            fontFamily = DesktopFontFamily,
                            fontSize = scaledFontSp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = textAlign,
                            shadow = shadow,
                        ),
                    )
                }
                if (cue.translation.isNotBlank()) {
                    Text(
                        text = cue.translation,
                        style = TextStyle(
                            color = Color(0xFFFFE082),
                            fontFamily = DesktopFontFamily,
                            fontSize = scaledSubFontSp,
                            fontWeight = FontWeight.Medium,
                            textAlign = textAlign,
                            shadow = shadow,
                        ),
                    )
                }
            }
        }
    }
}
