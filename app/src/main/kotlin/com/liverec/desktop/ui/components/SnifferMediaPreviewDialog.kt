package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackAbRepeat
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackPhase
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.player.PlayerState
import com.liverec.desktop.player.formatPlayerClock
import com.liverec.desktop.player.formatSpeedLabel
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.sniffer.CapturedResource
import com.liverec.desktop.sniffer.SnifferPreviewSession
import com.liverec.desktop.sniffer.SnifferResourceKind
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.player.PlayerIconButton
import com.liverec.desktop.ui.player.PlayerPillButton
import com.liverec.desktop.ui.player.PlayerSeekBar
import com.liverec.desktop.ui.player.PlayerSurface
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DarkEditorPalette
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.LocalEditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.Locale
import kotlin.math.abs

private val PREVIEW_SPEED_CYCLE = listOf(1.0f, 1.25f, 1.5f, 2.0f)

/** 将剪贴板和下载队列的实际操作结果显示在当前预览内。 */
class SnifferPreviewActionFeedback internal constructor() {
    private class Message(val dedupKey: String, val text: String)
    private var message by mutableStateOf<Message?>(null)

    internal fun show(dedupKey: String, text: String) {
        message = Message(dedupKey, text)
    }

    @Composable
    internal fun Label(dedupKey: String, color: Color) {
        val current = message
        LaunchedEffect(current) {
            if (current != null) {
                delay(1_800L)
                if (message === current) message = null
            }
        }
        if (current != null && current.dedupKey == dedupKey) {
            Text(
                text = current.text,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = color,
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}

/**
 * 嗅探音视频与直播流内嵌预览弹窗：
 * - 优先使用已落盘的本地文件，否则经 [SnifferPreviewSession] 隔离本地网关直连试看（自动合并 DASH 音画轨）；
 * - 复用 [PlayerSurface] 与 [PlayerSeekBar]，支持空格播放/暂停、左右键 ±5s 快进退、M 键静音及倍速切换；
 * - 弹窗关闭时通过 `DisposableEffect` 确定性回收全部解码进程与本地代理端口。
 */
@Composable
fun SnifferMediaPreviewDialog(
    resource: CapturedResource,
    localFile: File? = null,
    onDismissRequest: () -> Unit,
    onCopyUrl: (CapturedResource) -> Unit,
    onDownload: (CapturedResource) -> Unit,
    onOpenFullPlayer: ((File) -> Unit)? = null,
    onOpenDir: ((File) -> Unit)? = null,
    isDownloading: Boolean = false,
    actionFeedback: SnifferPreviewActionFeedback? = null,
) {
    val configFlow = remember { runCatching { MonitorHost.config }.getOrNull() }
    val config = configFlow?.collectAsState()?.value
    val ffmpegPath = remember(config?.ffmpegPath) {
        FFmpegEngine.resolveFfmpegPath(config?.ffmpegPath.orEmpty())
    }

    val effectiveLocalFile = remember(localFile?.absolutePath, resource.dedupKey) {
        localFile?.takeIf { it.isFile && it.length() > 0L }
    }
    val sessionResult = remember(
        resource.dedupKey,
        resource.url,
        resource.cookieHeader,
        resource.companionAudioUrl,
        effectiveLocalFile?.absolutePath,
        ffmpegPath,
    ) {
        runCatching { SnifferPreviewSession.open(resource, effectiveLocalFile, ffmpegPath) }
    }
    val session = sessionResult.getOrNull()
    val initError = sessionResult.exceptionOrNull()?.message

    DisposableEffect(session) {
        session?.start(autoPlay = true)
        onDispose {
            session?.close()
        }
    }

    val playerState = if (session != null) {
        val stateWithoutPosition = remember(session) {
            session.state.map { it.copy(positionMillis = 0L) }.distinctUntilChanged()
        }
        stateWithoutPosition.collectAsState(initial = session.state.value.copy(positionMillis = 0L)).value
    } else {
        PlayerState(
            isLive = resource.kind == SnifferResourceKind.LIVE,
            isAudioOnly = resource.kind == SnifferResourceKind.AUDIO,
        )
    }

    val language = LocalAppLanguage.current
    val subtitleText = remember(resource, playerState.media, session?.isUsingLocalFile, effectiveLocalFile, language) {
        buildList {
            val badge = localizeSnifferBadge(language, resource.formatBadge.trim())
            if (badge.isNotEmpty()) add(badge)
            val codec = resource.codecLabel?.trim().orEmpty()
            if (codec.isNotEmpty() && !badge.contains(codec, ignoreCase = true)) {
                add(codec)
            }
            when {
                playerState.media.width > 0 && playerState.media.height > 0 ->
                    add("${playerState.media.width}×${playerState.media.height}")
                resource.qualityHeight > 0 ->
                    add("${resource.qualityHeight}P")
            }
            val sizeBytes = resource.contentLength.takeIf { it > 0L }
                ?: effectiveLocalFile?.length()?.takeIf { it > 0L }
                ?: 0L
            if (sizeBytes > 0L) {
                add(Format.formatBytes(sizeBytes))
            }
            add(
                if (session?.isUsingLocalFile == true) {
                    I18nCatalog.tr(language, "本地已下载")
                } else {
                    I18nCatalog.tr(language, "远程直连预览")
                },
            )
        }.joinToString(" · ")
    }

    val feedback = remember(actionFeedback) { actionFeedback ?: SnifferPreviewActionFeedback() }
    fun copyUrl() {
        onCopyUrl(resource)
        if (actionFeedback == null) feedback.show(resource.dedupKey, I18nCatalog.tr(language, "已复制"))
    }
    fun downloadMedia() {
        onDownload(resource)
        if (actionFeedback == null) feedback.show(resource.dedupKey, I18nCatalog.tr(language, "已加入下载队列"))
    }

    fun togglePlayback() {
        val active = session ?: return
        val cur = active.state.value
        if (cur.phase == PlaybackPhase.ENDED) {
            active.controller.play()
        } else {
            active.controller.togglePlay()
        }
    }

    DesktopModalDialog(
        onDismissRequest = onDismissRequest,
        title = resource.suggestedFilename,
        subtitle = subtitleText,
        width = 840.dp,
        maxHeight = 680.dp,
        showCloseButton = true,
        dismissOnClickOutside = true,
        // 允许音量滑块等子控件先处理自己的键盘输入。
        modifier = Modifier.onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            val active = session ?: return@onKeyEvent false
            when (event.key) {
                Key.DirectionLeft -> {
                    if (active.state.value.canSeek) active.controller.nudge(-5_000L)
                    true
                }
                Key.DirectionRight -> {
                    if (active.state.value.canSeek) active.controller.nudge(5_000L)
                    true
                }
                Key.M -> {
                    active.controller.toggleMute()
                    true
                }
                else -> false
            }
        },
        extraFooterStart = {
            DesktopGhostButton(onClick = { copyUrl() }) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(tr("复制直链"))
            }
            if (effectiveLocalFile != null && onOpenDir != null) {
                DesktopGhostButton(onClick = { onOpenDir(effectiveLocalFile) }) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(tr("打开位置"))
                }
            }
            if (effectiveLocalFile != null && onOpenFullPlayer != null) {
                DesktopTonalButton(
                    onClick = {
                        session?.close()
                        onDismissRequest()
                        onOpenFullPlayer(effectiveLocalFile)
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(tr("全屏播放"))
                }
            }
            feedback.Label(resource.dedupKey, AppleColors.LabelSecondary)
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismissRequest) {
                Text(tr("关闭预览"))
            }
        },
        confirmButton = if (session == null || !session.isUsingLocalFile) {
            {
                DesktopPrimaryButton(onClick = { downloadMedia() }, enabled = !isDownloading) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(if (isDownloading) tr("队列中") else tr("下载保存"))
                }
            }
        } else {
            null
        },
    ) {
        val focusRequester = remember { FocusRequester() }
        var bodyFocused by remember { mutableStateOf(false) }
        LaunchedEffect(session) {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
        CompositionLocalProvider(LocalEditorColors provides DarkEditorPalette) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { bodyFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (bodyFocused && event.type == KeyEventType.KeyDown && event.key == Key.Spacebar &&
                            session?.state?.value?.canControl == true
                        ) {
                            togglePlayback()
                            true
                        } else {
                            false
                        }
                    }
                    .focusable(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // ---- 播放视口 ----
                val viewportShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 180.dp, max = 380.dp)
                        .clip(viewportShape)
                        .background(Color(0xFF0E1015))
                        .border(0.9.dp, Color.White.copy(alpha = 0.12f), viewportShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (session == null || initError != null) {
                        PreviewErrorOverlay(
                            message = localizeSnifferDynamicMessage(
                                language,
                                SnifferPreviewSession.friendlyPreviewError(
                                    rawError = initError,
                                    isLive = resource.kind == SnifferResourceKind.LIVE,
                                ),
                            ),
                            hint = tr("可关闭预览后重新抓取网页，或尝试直接下载到本地播放"),
                            onRetry = null,
                            onDownload = ::downloadMedia,
                            isDownloading = isDownloading,
                        )
                    } else {
                        val clickInteraction = remember { MutableInteractionSource() }
                        if (playerState.isAudioOnly) {
                            PreviewAudioStage(
                                title = resource.suggestedFilename,
                                state = playerState,
                                onTogglePlay = { togglePlayback() },
                            )
                        } else {
                            SnifferPreviewVideoLayer(
                                frameFlow = session.frame,
                                media = playerState.media,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerHoverIcon(if (playerState.canControl) PointerIcon.Hand else PointerIcon.Default)
                                    .clickable(
                                        interactionSource = clickInteraction,
                                        indication = null,
                                        enabled = playerState.canControl,
                                        onClick = { togglePlayback() },
                                    ),
                            )

                            if (playerState.phase == PlaybackPhase.PAUSED || playerState.phase == PlaybackPhase.ENDED) {
                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.56f))
                                        .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(onClick = { togglePlayback() }),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (playerState.phase == PlaybackPhase.ENDED) {
                                            Icons.Default.Replay
                                        } else {
                                            Icons.Default.PlayArrow
                                        },
                                        contentDescription = tr("播放"),
                                        tint = Color.White,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                            }
                        }

                        if (playerState.isLive) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(12.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xCC111319))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                PulsingDot(color = AppleColors.SystemRed, size = 6.dp)
                                Text(
                                    text = tr("实时试看"),
                                    fontFamily = DesktopFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                        }

                        if (playerState.phase == PlaybackPhase.IDLE || playerState.phase == PlaybackPhase.PREPARING) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.42f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        color = EditorColors.Accent,
                                        strokeWidth = 2.8.dp,
                                        modifier = Modifier.size(32.dp),
                                    )
                                    Text(
                                        text = if (session.state.value.positionMillis > 0L) tr("正在缓冲…") else tr("正在连接并解析媒体流…"),
                                        fontFamily = DesktopFontFamily,
                                        fontSize = 12.sp,
                                        color = Color.White.copy(alpha = 0.86f),
                                    )
                                }
                            }
                        } else if (playerState.phase == PlaybackPhase.FAILED) {
                            PreviewErrorOverlay(
                                message = localizeSnifferDynamicMessage(
                                    language,
                                    SnifferPreviewSession.friendlyPreviewError(
                                        rawError = playerState.error,
                                        isLive = playerState.isLive,
                                    ),
                                ),
                                hint = null,
                                onRetry = { session.retry() },
                                onDownload = if (!session.isUsingLocalFile) {
                                    { downloadMedia() }
                                } else {
                                    null
                                },
                                isDownloading = isDownloading,
                            )
                        }
                    }
                }

                // ---- 暗色控制条（浅/深主题下均保证白色进度轨与控件清晰高对比）----
                if (session != null && initError == null) {
                    val controlShape = RoundedCornerShape(12.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF141720), controlShape)
                            .border(0.8.dp, Color.White.copy(alpha = 0.10f), controlShape)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // 只把 State 传给进度条和时钟，控制栏本身不读取逐帧位置。
                        val playbackState = session.state.collectAsState()
                        if (playerState.canSeek && playerState.durationMillis > 0L) {
                            SnifferPreviewSeekBar(playbackState, session)
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = if (playerState.isLive) {
                                        tr("实时流试看（不支持拖动进度）")
                                    } else {
                                        tr("当前流未报告总时长（支持实时播放与暂停）")
                                    },
                                    fontFamily = DesktopFontFamily,
                                    fontSize = 12.sp,
                                    color = Color.White.copy(alpha = 0.84f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PlayerIconButton(
                                icon = when {
                                    playerState.isPlaying -> Icons.Default.Pause
                                    playerState.phase == PlaybackPhase.ENDED -> Icons.Default.Replay
                                    else -> Icons.Default.PlayArrow
                                },
                                onClick = { togglePlayback() },
                                enabled = playerState.canControl,
                                contentDescription = when {
                                    playerState.isPlaying -> tr("暂停（Space）")
                                    playerState.phase == PlaybackPhase.ENDED -> tr("重新播放（Space）")
                                    else -> tr("播放（Space）")
                                },
                            )

                            SnifferPreviewClock(playbackState)

                            Spacer(modifier = Modifier.weight(1f))

                            if (!playerState.isLive) {
                                val speedEnabled = playerState.canSeek || !playerState.isPlaying
                                PlayerPillButton(
                                    text = formatSpeedLabel(playerState.speed),
                                    active = abs(playerState.speed - 1.0f) > 0.01f,
                                    enabled = speedEnabled,
                                    tooltip = tr("点击切换倍速（1.0× / 1.25× / 1.5× / 2.0×）"),
                                    onClick = {
                                        val nextSpeed = PREVIEW_SPEED_CYCLE.firstOrNull {
                                            it > playerState.speed + 0.01f
                                        } ?: PREVIEW_SPEED_CYCLE.first()
                                        session.controller.setSpeed(nextSpeed)
                                    },
                                )
                            }

                            PlayerIconButton(
                                icon = if (playerState.muted || playerState.volume <= 0f) {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                },
                                onClick = { session.controller.toggleMute() },
                                contentDescription = if (playerState.muted) tr("取消静音（M）") else tr("静音（M）"),
                            )

                            Slider(
                                value = if (playerState.muted) 0f else playerState.volume,
                                onValueChange = { next ->
                                    if (playerState.muted && next > 0f) {
                                        session.controller.toggleMute()
                                    }
                                    session.controller.setVolume(next)
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = EditorColors.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                                ),
                                modifier = Modifier
                                    .width(96.dp)
                                    .height(24.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnifferPreviewSeekBar(state: State<PlayerState>, session: SnifferPreviewSession) {
    val playback by state
    PlayerSeekBar(
        positionMillis = playback.positionMillis,
        durationMillis = playback.durationMillis,
        abRepeat = remember { PlaybackAbRepeat() },
        bookmarks = emptyList(),
        onSeek = { session.controller.seekTo(it) },
    )
}

@Composable
private fun SnifferPreviewClock(state: State<PlayerState>) {
    val playback by state
    val position = formatPlayerClock(playback.positionMillis)
    val label = if (!playback.isLive && playback.durationMillis > 0L) {
        "$position / ${formatPlayerClock(playback.durationMillis)}"
    } else {
        tr("已试看 {0}", position)
    }
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        style = TabularNumberStyle,
        color = Color.White.copy(alpha = 0.84f),
    )
}

/** 隔离 30fps 视频帧刷新，避免逐帧重组弹窗控制栏与按钮。 */
@Composable
private fun SnifferPreviewVideoLayer(
    frameFlow: StateFlow<ManagedSkiaFrame?>,
    media: MediaInfo,
    modifier: Modifier = Modifier,
) {
    val frameState = frameFlow.collectAsState()
    val skiaFrameProvider = remember(frameState) { { frameState.value } }
    PlayerSurface(
        frame = null,
        media = media,
        positionMillis = 0L,
        danmaku = emptyList(),
        danmakuEnabled = false,
        mirror = PlaybackMirrorMode.NORMAL,
        rotation = PlaybackRotation.ROTATION_0,
        zoom = PlaybackZoomLevel.ZOOM_100,
        nightFilter = PlaybackNightFilter.OFF,
        warmFilter = PlaybackWarmFilter.OFF,
        resizeMode = PlaybackResizeMode.FIT,
        skiaFrameProvider = skiaFrameProvider,
        modifier = modifier,
    )
}

@Composable
private fun PreviewAudioStage(
    title: String,
    state: PlayerState,
    onTogglePlay: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val interaction = remember { MutableInteractionSource() }
    val statusText = when (state.phase) {
        PlaybackPhase.PLAYING -> tr("播放中")
        PlaybackPhase.PAUSED -> tr("已暂停")
        PlaybackPhase.IDLE, PlaybackPhase.PREPARING -> tr("缓冲中")
        PlaybackPhase.ENDED -> tr("已播完")
        PlaybackPhase.FAILED -> tr("加载失败")
    }
    val audioMeta = remember(state.media, language) {
        buildList {
            state.media.audioCodec.takeIf { it.isNotBlank() }?.let { add(it.uppercase(Locale.ROOT)) }
            if (state.media.audioSampleRate > 0) add("${state.media.audioSampleRate / 1000} kHz")
            if (state.media.audioChannels > 0) {
                add(
                    if (state.media.audioChannels == 2) {
                        I18nCatalog.tr(language, "立体声")
                    } else {
                        I18nCatalog.format(language, "{0} 声道", state.media.audioChannels)
                    },
                )
            }
        }.joinToString(" · ")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF151926), Color(0xFF0E1015)),
                ),
            )
            .pointerHoverIcon(if (state.canControl) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = state.canControl,
                onClick = onTogglePlay,
            )
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(EditorColors.Accent.copy(alpha = 0.16f))
                    .border(1.dp, EditorColors.Accent.copy(alpha = 0.42f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = EditorColors.Accent,
                    modifier = Modifier.size(34.dp),
                )
            }
            Text(
                text = title,
                fontFamily = DesktopFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 520.dp),
            )
            if (audioMeta.isNotEmpty()) {
                Text(
                    text = audioMeta,
                    fontSize = 12.sp,
                    style = TabularNumberStyle,
                    color = Color.White.copy(alpha = 0.84f),
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (state.isPlaying) EditorColors.Accent.copy(alpha = 0.18f)
                        else Color.White.copy(alpha = 0.10f),
                    )
                    .border(
                        width = 0.6.dp,
                        color = if (state.isPlaying) EditorColors.Accent.copy(alpha = 0.45f)
                        else Color.White.copy(alpha = 0.14f),
                        shape = CircleShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    text = statusText,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (state.isPlaying) EditorColors.Accent else Color.White.copy(alpha = 0.88f),
                )
            }
        }
    }
}

@Composable
private fun PreviewErrorOverlay(
    message: String,
    hint: String?,
    onRetry: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    isDownloading: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xD90E1015))
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF171A23))
                .border(0.8.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = AppleColors.SystemRed,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = message,
                fontFamily = DesktopFontFamily,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.92f),
                textAlign = TextAlign.Center,
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = Color.White.copy(alpha = 0.84f),
                    textAlign = TextAlign.Center,
                )
            }
            if (onRetry != null || onDownload != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRetry != null) {
                        PreviewOverlayActionButton(
                            icon = Icons.Default.Refresh,
                            label = tr("重试"),
                            accent = true,
                            onClick = onRetry,
                        )
                    }
                    if (onDownload != null) {
                        PreviewOverlayActionButton(
                            icon = Icons.Default.Download,
                            label = if (isDownloading) tr("队列中") else tr("下载到本地"),
                            accent = false,
                            onClick = onDownload,
                            enabled = !isDownloading,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewOverlayActionButton(
    icon: ImageVector,
    label: String,
    accent: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(8.dp)
    val bg = if (accent) EditorColors.Accent else Color.White.copy(alpha = 0.10f)
    val fg = if (accent) EditorColors.OnAccent else Color.White.copy(alpha = if (enabled) 0.92f else 0.40f)
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(bg)
            .then(if (accent) Modifier else Modifier.border(0.6.dp, Color.White.copy(alpha = 0.14f), shape))
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            fontFamily = DesktopFontFamily,
            fontSize = 12.sp,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
        )
    }
}
