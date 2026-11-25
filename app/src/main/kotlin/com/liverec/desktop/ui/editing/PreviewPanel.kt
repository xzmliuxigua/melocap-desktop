package com.liverec.desktop.ui.editing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * 中栏预览：**实时播放**成片时间线，不再是一张封面帧。
 *
 * 画面来自 [PreviewPlayer]，它吃的切片表和导出是同一份（`planExport`），
 * 所以这里看到的就是导出后成片的样子 —— 裁剪、拼接、图片时长全都在内。
 *
 * 播放键控制的是预览自己，不跳去全屏播放器。想全屏看还有顶栏那条路。
 */
@Composable
fun PreviewPanel(
    frameFlow: StateFlow<ImageBitmap?>,
    playing: Boolean,
    label: String,
    playheadMs: Long,
    totalMs: Long,
    hasContent: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit = {},
    onSeekFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue> = emptyList(),
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig = com.liverec.desktop.data.SubtitleStyleConfig(),
    subtitleAdjusting: Boolean = false,
    onSubtitlePositionChange: ((Float, Int) -> Unit)? = null,
) {
    PreviewPanelShell(
        playing = playing,
        label = label,
        playheadMs = playheadMs,
        totalMs = totalMs,
        hasContent = hasContent,
        onTogglePlay = onTogglePlay,
        onSeek = onSeek,
        onSeekFinished = onSeekFinished,
        modifier = modifier,
    ) {
        val frame by frameFlow.collectAsState()
        PreviewVideoViewport(
            frame = frame,
            hasContent = hasContent,
            subtitleCues = subtitleCues,
            playheadMs = playheadMs,
            subtitleStyle = subtitleStyle,
            subtitleAdjusting = subtitleAdjusting,
            onSubtitlePositionChange = onSubtitlePositionChange,
        )
    }
}

@Composable
fun PreviewPanel(
    frame: ImageBitmap?,
    playing: Boolean,
    label: String,
    playheadMs: Long,
    totalMs: Long,
    hasContent: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit = {},
    onSeekFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue> = emptyList(),
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig = com.liverec.desktop.data.SubtitleStyleConfig(),
    subtitleAdjusting: Boolean = false,
    onSubtitlePositionChange: ((Float, Int) -> Unit)? = null,
) {
    PreviewPanelShell(
        playing = playing,
        label = label,
        playheadMs = playheadMs,
        totalMs = totalMs,
        hasContent = hasContent,
        onTogglePlay = onTogglePlay,
        onSeek = onSeek,
        onSeekFinished = onSeekFinished,
        modifier = modifier,
    ) {
        PreviewVideoViewport(
            frame = frame,
            hasContent = hasContent,
            subtitleCues = subtitleCues,
            playheadMs = playheadMs,
            subtitleStyle = subtitleStyle,
            subtitleAdjusting = subtitleAdjusting,
            onSubtitlePositionChange = onSubtitlePositionChange,
        )
    }
}

@Composable
private fun PreviewVideoViewport(
    frame: ImageBitmap?,
    hasContent: Boolean,
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue>,
    playheadMs: Long,
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig,
    subtitleAdjusting: Boolean,
    onSubtitlePositionChange: ((Float, Int) -> Unit)?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        when {
            frame != null -> Image(
                bitmap = frame,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            hasContent -> Text(
                text = "解码中…",
                color = EditorColors.TextSecondary,
                fontSize = 13.sp,
            )
            else -> Text(
                text = "加一段素材就能在这里预览",
                color = EditorColors.TextSecondary,
                fontSize = 13.sp,
            )
        }
        com.liverec.desktop.ui.components.SubtitleOverlay(
            cues = subtitleCues,
            positionMillis = playheadMs,
            bottomInset = 12,
            style = subtitleStyle,
            videoWidth = frame?.width ?: 1920,
            videoHeight = frame?.height ?: 1080,
            adjusting = subtitleAdjusting,
            onPositionChange = if (subtitleAdjusting) onSubtitlePositionChange else null,
        )
    }
}

@Composable
private fun PreviewPanelShell(
    playing: Boolean,
    label: String,
    playheadMs: Long,
    totalMs: Long,
    hasContent: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    modifier: Modifier,
    videoViewport: @Composable () -> Unit,
) {
    Surface(
        color = EditorColors.Panel,
        shape = AppDimens.RadiusCard,
        modifier = modifier
            .fillMaxSize()
            .border(0.8.dp, EditorColors.Divider, AppDimens.RadiusCard),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val viewportShape = RoundedCornerShape(10.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(viewportShape)
                    .border(0.7.dp, EditorColors.Divider, viewportShape),
            ) {
                videoViewport()
            }

            // 播放器预览进度条（可拖拽 / 可点击跳转）
            if (totalMs > 0L) {
                val progressFraction = (playheadMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .height(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Slider(
                        value = progressFraction,
                        onValueChange = { frac ->
                            onSeek((frac * totalMs).toLong().coerceIn(0L, totalMs))
                        },
                        onValueChangeFinished = onSeekFinished,
                        colors = androidx.compose.material3.SliderDefaults.colors(
                            thumbColor = EditorColors.Accent,
                            activeTrackColor = EditorColors.Accent,
                            inactiveTrackColor = EditorColors.Raised,
                        ),
                        modifier = Modifier.fillMaxWidth().height(14.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            ) {
                Text(
                    text = timecode(playheadMs),
                    color = EditorColors.TextPrimary,
                    fontSize = 12.5.sp,
                    style = TabularNumberStyle,
                )
                AppTooltip(text = if (playing) "暂停预览" else "播放预览") {
                    val playInteraction = remember { MutableInteractionSource() }
                    val playHovered by playInteraction.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    !hasContent -> EditorColors.Raised
                                    playHovered -> EditorColors.Accent.copy(alpha = 0.28f)
                                    else -> EditorColors.AccentSoft
                                },
                            )
                            .border(
                                width = 0.8.dp,
                                color = if (hasContent) EditorColors.Accent.copy(alpha = 0.48f) else EditorColors.Divider,
                                shape = CircleShape,
                            )
                            .hoverable(playInteraction)
                            .pointerHoverIcon(if (hasContent) PointerIcon.Hand else PointerIcon.Default)
                            .clickable(
                                interactionSource = playInteraction,
                                indication = null,
                                enabled = hasContent,
                                role = Role.Button,
                                onClick = onTogglePlay,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (playing) "暂停" else "播放",
                            tint = if (hasContent) EditorColors.Accent else EditorColors.TextSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Text(
                    text = timecode(totalMs),
                    color = EditorColors.TextSecondary,
                    fontSize = 12.5.sp,
                    style = TabularNumberStyle,
                )
            }

            Text(
                text = label,
                color = EditorColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** `hh:mm:ss`。剪辑页里时间码必须等宽，否则数字跳动时整行会左右抖。 */
internal fun timecode(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
    return String.format(
        Locale.ROOT,
        "%02d:%02d:%02d",
        totalSeconds / 3600,
        (totalSeconds % 3600) / 60,
        totalSeconds % 60,
    )
}
