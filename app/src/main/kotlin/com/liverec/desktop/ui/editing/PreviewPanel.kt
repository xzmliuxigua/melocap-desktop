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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.text.style.TextAlign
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
 * 所以这里看到的就是导出后成片的样子 —— 裁剪、拼接、倍速、图片时长全都在内。
 *
 * 传入 [playheadMsProvider] 时将高频播放进度读取收敛到进度条、时间码与字幕层内部，
 * 避免 30fps 播放期间触发整个工作台重组。
 */
@Composable
fun PreviewPanel(
    frameFlow: StateFlow<ImageBitmap?>,
    playing: Boolean,
    label: String,
    playheadMs: Long = 0L,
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
    playheadMsProvider: (() -> Long)? = null,
) {
    val readPlayhead: () -> Long = playheadMsProvider ?: { playheadMs }
    PreviewPanelShell(
        playing = playing,
        label = label,
        playheadMsProvider = readPlayhead,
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
            playheadMsProvider = readPlayhead,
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
    playheadMs: Long = 0L,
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
    playheadMsProvider: (() -> Long)? = null,
) {
    val readPlayhead: () -> Long = playheadMsProvider ?: { playheadMs }
    PreviewPanelShell(
        playing = playing,
        label = label,
        playheadMsProvider = readPlayhead,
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
            playheadMsProvider = readPlayhead,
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
    playheadMsProvider: () -> Long,
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig,
    subtitleAdjusting: Boolean,
    onSubtitlePositionChange: ((Float, Int) -> Unit)?,
) {
    // 视频预览视口底色保持纯黑以保画面对比度，空态文案用浅色保证深/浅主题下都清晰可读
    val onVideoInk = Color.White.copy(alpha = 0.72f)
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
                color = onVideoInk,
                fontSize = 13.sp,
            )
            else -> Text(
                text = "加一段素材就能在这里预览",
                color = onVideoInk,
                fontSize = 13.sp,
            )
        }
        PreviewSubtitleLayer(
            subtitleCues = subtitleCues,
            playheadMsProvider = playheadMsProvider,
            subtitleStyle = subtitleStyle,
            frameWidth = frame?.width ?: 1920,
            frameHeight = frame?.height ?: 1080,
            subtitleAdjusting = subtitleAdjusting,
            onSubtitlePositionChange = onSubtitlePositionChange,
        )
    }
}

@Composable
private fun PreviewSubtitleLayer(
    subtitleCues: List<com.liverec.desktop.translate.SubtitleCue>,
    playheadMsProvider: () -> Long,
    subtitleStyle: com.liverec.desktop.data.SubtitleStyleConfig,
    frameWidth: Int,
    frameHeight: Int,
    subtitleAdjusting: Boolean,
    onSubtitlePositionChange: ((Float, Int) -> Unit)?,
) {
    com.liverec.desktop.ui.components.SubtitleOverlay(
        cues = subtitleCues,
        positionMillis = playheadMsProvider(),
        bottomInset = 12,
        style = subtitleStyle,
        videoWidth = frameWidth,
        videoHeight = frameHeight,
        adjusting = subtitleAdjusting,
        onPositionChange = if (subtitleAdjusting) onSubtitlePositionChange else null,
    )
}

@Composable
private fun PreviewPanelShell(
    playing: Boolean,
    label: String,
    playheadMsProvider: () -> Long,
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
        androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxHeight < 270.dp
            val outerPad = if (compact) 8.dp else 12.dp
            val itemGap = if (compact) 4.dp else 8.dp
            val playBtnSize = if (compact) 28.dp else 34.dp
            val playIconSize = if (compact) 16.dp else 19.dp
            Column(
                modifier = Modifier.fillMaxSize().padding(outerPad),
                verticalArrangement = Arrangement.spacedBy(itemGap),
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

                if (totalMs > 0L) {
                    PreviewProgressBar(
                        playheadMsProvider = playheadMsProvider,
                        totalMs = totalMs,
                        onSeek = onSeek,
                        onSeekFinished = onSeekFinished,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                ) {
                    PreviewCurrentTimecode(playheadMsProvider = playheadMsProvider)
                    AppTooltip(text = if (playing) "暂停预览 (Space)" else "播放预览 (Space)") {
                        val playInteraction = remember { MutableInteractionSource() }
                        val playHovered by playInteraction.collectIsHoveredAsState()
                        Box(
                            modifier = Modifier
                                .size(playBtnSize)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !hasContent -> EditorColors.Raised
                                        playHovered -> EditorColors.Accent.copy(alpha = 0.24f)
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
                                modifier = Modifier.size(playIconSize),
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

                if (!compact || label.isNotBlank()) {
                    Text(
                        text = label,
                        color = EditorColors.TextSecondary,
                        fontSize = if (compact) 10.5.sp else 11.sp,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewProgressBar(
    playheadMsProvider: () -> Long,
    totalMs: Long,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
) {
    val progressFraction = (playheadMsProvider().toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Slider(
            value = progressFraction,
            onValueChange = { frac ->
                onSeek((frac * totalMs).toLong().coerceIn(0L, totalMs))
            },
            onValueChangeFinished = onSeekFinished,
            colors = SliderDefaults.colors(
                thumbColor = EditorColors.Accent,
                activeTrackColor = EditorColors.Accent,
                inactiveTrackColor = EditorColors.Raised,
            ),
            modifier = Modifier.fillMaxWidth().height(14.dp),
        )
    }
}

@Composable
private fun PreviewCurrentTimecode(playheadMsProvider: () -> Long) {
    Text(
        text = timecode(playheadMsProvider()),
        color = EditorColors.TextPrimary,
        fontSize = 12.5.sp,
        style = TabularNumberStyle,
    )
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
