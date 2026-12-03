package com.liverec.desktop.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.formatReplayDurationLabel
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.screens.MonitorButton
import com.liverec.desktop.ui.screens.MonitorMetric
import com.liverec.desktop.ui.screens.MonitorRoomAction
import com.liverec.desktop.ui.screens.MonitorRowModel
import com.liverec.desktop.ui.screens.MonitorUiStatus
import com.liverec.desktop.ui.screens.monitorActionLabel
import com.liverec.desktop.ui.screens.monitorActions
import com.liverec.desktop.ui.screens.monitorTelemetry
import com.liverec.desktop.ui.screens.presentedStatus
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val PassCardShape = RoundedCornerShape(18.dp)
private val SpotlightCardShape = RoundedCornerShape(18.dp)
internal val PassCardHeight = 174.dp

/**
 * 方案 B ③「真实头像融合通票双列卡」：
 * - 左半边无缝融合真实缓存头像（无缓存时优雅降级为同色系首字光环）
 * - 自动提取头像主体色调，向右侧平台品牌色自然交融过渡
 * - 鼠标滑动时驱动 `PointerEventType.Move` 实时 GPU 追光、流光描边、微 3D 倾角与视差
 */
@Composable
internal fun PlatformPassCard(
    row: MonitorRowModel,
    label: String,
    entry: RoomDirectory.Entry?,
    session: RecordingSession?,
    allowMotion: Boolean,
    selected: Boolean,
    restoreFocus: Boolean,
    onFocusRestored: () -> Unit,
    onDetails: () -> Unit,
    onAction: (MonitorRoomAction) -> Unit,
    modifier: Modifier = Modifier,
    allowDiskAvatarLookup: Boolean = true,
    previewBitmap: ImageBitmap? = null,
    replaySession: ReplaySession? = null,
    isHotkeyTarget: Boolean = false,
    hotkeyLabel: String? = null,
    onSaveReplay: (() -> Unit)? = null,
    onStartReplay: (() -> Unit)? = null,
    onStopReplay: (() -> Unit)? = null,
    isReplayPinned: Boolean = false,
) {
    val streamer = row.streamer
    val isDark = AppleColors.isDark
    val platformAccent = PlatformBrand.accentBarOf(streamer.platform, isDark)
    val platformSecondary = PlatformBrand.secondaryAccentOf(streamer.platform, isDark)
    val platformWord = PlatformBrand.brandWordOf(streamer.platform)
    val status = row.presentedStatus()
    val telemetry = monitorTelemetry(session)
    val isRecording = session?.phase == Phase.RECORDING
    // 录制中右上角打点胶囊（MonitorScreen.LiveCardMarkPill）宽度随标签数变化：
    // 「打点」约 55dp、「打点 · N」约 70dp、「打点 · NN」约 76dp（按等线粗体字宽估算），房间号据此让位
    val markCount = session?.markers?.size ?: 0
    val roomIdEndPadding = when {
        !isRecording -> 0.dp
        markCount >= 10 -> 90.dp
        markCount > 0 -> 78.dp
        else -> 62.dp
    }
    val replayHotkey = hotkeyLabel?.takeIf { isHotkeyTarget && it.isNotBlank() }
    val saveReplay = onSaveReplay ?: { onAction(MonitorRoomAction.SaveReplay) }
    val startReplay = onStartReplay ?: { onAction(MonitorRoomAction.StartReplay) }
    val stopReplay = onStopReplay ?: { onAction(MonitorRoomAction.StopReplay) }

    val trigger = remember(streamer.id) { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            trigger.requestFocus()
            onFocusRestored()
        }
    }

    val avatarUrl = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }
    val baseVisual = rememberStreamerAvatarVisual(
        name = label,
        platformKey = streamer.platform.key,
        roomId = streamer.roomId,
        avatarUrl = avatarUrl,
        allowDiskLookup = allowDiskAvatarLookup && previewBitmap == null,
    )
    val avatarVisual = remember(baseVisual, previewBitmap, streamer.id) {
        if (previewBitmap != null) {
            baseVisual.copy(
                bitmap = previewBitmap,
                dominantColor = AvatarPaletteCache.dominantColorOf("preview:${streamer.id}", previewBitmap, baseVisual.dominantColor),
            )
        } else {
            baseVisual
        }
    }
    val avatarColor = avatarVisual.dominantColor

    var cardSize by remember { mutableStateOf(IntSize(1, 1)) }
    var pointerHovered by remember { mutableStateOf(false) }
    var targetPointer by remember { mutableStateOf(Offset.Zero) }

    val motionEnabled = allowMotion
    val targetGlow = if (pointerHovered && motionEnabled) 1f else 0f
    val targetNormX = if (pointerHovered && motionEnabled && cardSize.width > 1) {
        ((targetPointer.x / cardSize.width.toFloat()) * 2f - 1f).coerceIn(-1f, 1f)
    } else 0f
    val targetNormY = if (pointerHovered && motionEnabled && cardSize.height > 1) {
        ((targetPointer.y / cardSize.height.toFloat()) * 2f - 1f).coerceIn(-1f, 1f)
    } else 0f
    val targetPxX = if (pointerHovered && motionEnabled) targetPointer.x else cardSize.width * 0.5f
    val targetPxY = if (pointerHovered && motionEnabled) targetPointer.y else cardSize.height * 0.5f

    val pointerSpring = remember { spring<Float>(dampingRatio = 0.85f, stiffness = 280f) }
    val glowAlpha by animateFloatAsState(targetGlow, pointerSpring, label = "pass_glow")
    val normX by animateFloatAsState(targetNormX, pointerSpring, label = "pass_nx")
    val normY by animateFloatAsState(targetNormY, pointerSpring, label = "pass_ny")
    val cursorX by animateFloatAsState(targetPxX, pointerSpring, label = "pass_cx")
    val cursorY by animateFloatAsState(targetPxY, pointerSpring, label = "pass_cy")

    val cardInteraction = remember { MutableInteractionSource() }

    Box(modifier = modifier) {
        ContextMenuArea(items = {
            monitorActions(row, replaySession, isReplayPinned).map { action ->
                ContextMenuItem(monitorActionLabel(action, replaySession, isReplayPinned)) {
                    when (action) {
                        MonitorRoomAction.SaveReplay -> saveReplay()
                        MonitorRoomAction.StartReplay -> startReplay()
                        MonitorRoomAction.StopReplay -> stopReplay()
                        else -> onAction(action)
                    }
                }
            }
        }) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PassCardHeight)
                    .testTag("monitor-row:${streamer.id}")
                .onSizeChanged { cardSize = it }
                .pointerInput(motionEnabled) {
                    if (!motionEnabled) {
                        pointerHovered = false
                        return@pointerInput
                    }
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Enter, PointerEventType.Move -> {
                                    event.changes.firstOrNull()?.position?.let { pos ->
                                        pointerHovered = true
                                        targetPointer = pos
                                    }
                                }
                                PointerEventType.Exit -> {
                                    pointerHovered = false
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    if (allowMotion && glowAlpha > 0.002f) {
                        rotationX = -normY * 2.8f
                        rotationY = normX * 3.2f
                        translationY = -glowAlpha * 2.5.dp.toPx()
                        cameraDistance = 14f * density
                    }
                }
                .let { mod ->
                    if (!isDark) {
                        mod.shadow(
                            elevation = (1.8f + glowAlpha * 3.2f).dp,
                            shape = PassCardShape,
                            ambientColor = avatarColor.copy(alpha = 0.08f + glowAlpha * 0.08f),
                            spotColor = platformAccent.copy(alpha = 0.10f + glowAlpha * 0.12f),
                        )
                    } else mod
                }
                .clip(PassCardShape)
                // 底卡必须保持 100% 不透明，避免浅色模式下 Modifier.shadow 内部投影渗透成一块内嵌方框
                .background(AppleColors.CardBackground)
                .border(
                    width = if (selected || row.activeRecording) 1.1.dp else 0.8.dp,
                    color = when {
                        selected -> platformAccent.copy(alpha = if (isDark) 0.62f else 0.52f)
                        row.activeRecording -> StatusColors.Recording.copy(alpha = if (isDark) 0.45f else 0.36f)
                        else -> AppleColors.HairlineBorder
                    },
                    shape = PassCardShape,
                ),
        ) {
            // 先限定头像 [112, 220]dp，再让右栏至少保住 196dp 操作区（窄卡双列时头像让位，最小保留 72dp）
            val avatarWidth = (maxWidth * 0.46f)
                .coerceIn(112.dp, 220.dp)
                .coerceAtMost((maxWidth - 196.dp).coerceAtLeast(72.dp))
            val avatarBleedWidth = (avatarWidth + 58.dp).coerceAtMost(maxWidth * 0.72f)

            // 1. 裁切艺术背景层：双色渐变交融 + 光标跟随光晕 + 左半边完整头像 + 指针追光 + 右下平台品牌锁 + 追光边框
            // 点击挂载在背景层而非最外层，避免 clickable(mergeDescendants=true) 吞掉子节点的 monitor-pulse testTag
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(PassCardShape)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = onDetails,
                    ),
            ) {
                // 1A. 双色渐变与径向色桥，衔接头像主色和平台色
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val selBoost = if (selected) 0.05f else 0f
                    val endColor = platformSecondary ?: platformAccent
                    drawRect(
                        brush = Brush.linearGradient(
                            0.00f to avatarColor.copy(alpha = (if (isDark) 0.30f else 0.17f) + selBoost),
                            0.36f to avatarColor.copy(alpha = (if (isDark) 0.26f else 0.15f) + selBoost * 0.8f),
                            0.56f to lerp(avatarColor, endColor, 0.45f).copy(alpha = (if (isDark) 0.20f else 0.115f) + selBoost * 0.5f),
                            0.78f to endColor.copy(alpha = (if (isDark) 0.18f else 0.095f) + selBoost * 0.6f),
                            1.00f to platformAccent.copy(alpha = (if (isDark) 0.22f else 0.12f) + selBoost),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height * 0.32f),
                        ),
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            0.00f to avatarColor.copy(alpha = if (isDark) 0.18f else 0.11f),
                            0.52f to lerp(avatarColor, endColor, 0.50f).copy(alpha = if (isDark) 0.08f else 0.05f),
                            1.00f to Color.Transparent,
                            center = Offset(avatarWidth.toPx() * 0.92f, size.height * 0.50f),
                            radius = size.width * 0.46f,
                        ),
                    )
                    if (glowAlpha > 0.01f) {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    endColor.copy(alpha = (if (isDark) 0.22f else 0.16f) * glowAlpha),
                                    Color.Transparent,
                                ),
                                center = Offset(cursorX, cursorY),
                                radius = 240.dp.toPx(),
                            ),
                        )
                    }
                }

                // 1B. 左侧头像以清晰核心和宽幅虚化层溶入卡面
                PassAvatarBleed(
                    visual = avatarVisual,
                    isDark = isDark,
                    glowAlpha = glowAlpha,
                    normX = normX,
                    normY = normY,
                    splitMode = true,
                    focalWidth = avatarWidth,
                    platformAccent = platformSecondary ?: platformAccent,
                    modifier = Modifier.align(Alignment.CenterStart).width(avatarBleedWidth).fillMaxHeight(),
                )

                // 1C. 实时鼠标聚光扫光层（跟随 cursorX / cursorY）
                if (glowAlpha > 0.01f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val sheenColor = if (isDark) Color.White.copy(alpha = 0.13f * glowAlpha) else Color.White.copy(alpha = 0.42f * glowAlpha)
                        val haloColor = platformAccent.copy(alpha = (if (isDark) 0.16f else 0.10f) * glowAlpha)
                        drawRect(
                            brush = Brush.radialGradient(
                                0.0f to sheenColor,
                                0.42f to haloColor,
                                1.0f to Color.Transparent,
                                center = Offset(cursorX, cursorY),
                                radius = 195.dp.toPx(),
                            ),
                        )
                    }
                }

                // 1D. 右下角动作区上方平台品牌水印锁（去掉分割线后自然浮在按钮上方）
                if (!isRecording && replaySession == null) {
                    val lockupAlpha = 0.80f + glowAlpha * 0.20f
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 46.dp)
                            .graphicsLayer {
                                alpha = lockupAlpha
                                if (allowMotion && glowAlpha > 0.002f) {
                                    translationX = normX * 5.dp.toPx()
                                    translationY = normY * 2.5.dp.toPx()
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlatformBrandMotif(
                            platform = streamer.platform,
                            color = platformAccent,
                            secondaryColor = platformSecondary,
                            size = 26.dp,
                            alpha = if (isDark) 0.22f else 0.14f,
                        )
                        Text(
                            text = platformWord,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = if (streamer.platform == PlatformId.MISSEVAN) FontFamily.Serif else MaterialTheme.typography.titleMedium.fontFamily,
                            fontStyle = if (streamer.platform == PlatformId.HUYA || streamer.platform == PlatformId.MISSEVAN) FontStyle.Italic else FontStyle.Normal,
                            color = platformAccent.copy(alpha = if (isDark) 0.17f else 0.11f),
                            maxLines = 1,
                        )
                    }
                }

                // 1E. 顶部受光高光内描边 + 光标追光流光边框
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cornerPx = 18.dp.toPx()
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0.0f to Color.White.copy(alpha = if (isDark) 0.14f else 0.72f),
                            0.38f to Color.Transparent,
                        ),
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    if (glowAlpha > 0.01f) {
                        val focusStop = Color.White.copy(alpha = (if (isDark) 0.85f else 0.92f) * glowAlpha)
                        val leftStop = avatarColor.copy(alpha = 0.95f * glowAlpha)
                        val rightStop = (platformSecondary ?: platformAccent).copy(alpha = 0.92f * glowAlpha)
                        drawRoundRect(
                            brush = Brush.radialGradient(
                                0.0f to focusStop,
                                0.28f to leftStop,
                                0.60f to rightStop,
                                1.0f to Color.Transparent,
                                center = Offset(cursorX, cursorY),
                                radius = 195.dp.toPx(),
                            ),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                            style = Stroke(width = 1.6.dp.toPx()),
                        )
                    }
                }
            }

            // 2. 右半边前景信息区：完整让出左半边头像，全栏清晰左对齐且不遮挡左侧头像
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PassCardHeight)
                    .padding(start = avatarWidth + 8.dp, end = 12.dp, top = 11.dp, bottom = 9.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // 顶行：平台色条 + 平台角标 + 房间号（非录制态占满右半边；录制中右端为「打点」留白；点击穿透到底层卡面 onDetails）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.width(3.dp).height(13.dp).clip(CircleShape).background(platformAccent))
                    PlatformBadge(streamer.platform)
                    Text(
                        text = streamer.roomId,
                        style = TabularNumberStyle,
                        fontSize = 11.sp,
                        color = AppleColors.LabelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = roomIdEndPadding),
                    )
                }

                // 中段：分为「主播名+标题」与「状态胶囊+实时遥测/历史诊断」两组
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 1.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(trigger)
                            .testTag("monitor-details:${streamer.id}")
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onDetails,
                            ),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = label,
                            color = AppleColors.LabelPrimary,
                            style = MaterialTheme.typography.bodyLarge,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        entry?.title?.takeIf { it.isNotBlank() && it != label }?.let { title ->
                            Text(
                                text = title,
                                color = AppleColors.LabelSecondary,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (replaySession != null) {
                            ReplayPassStatus(replaySession, replayHotkey, allowMotion)
                            MonitorMetric("已缓冲 ${replayBufferedDurationLabel(replaySession)}")
                            ReplayBufferProgress(replaySession, Modifier.height(3.dp))
                        } else {
                            if (isRecording) {
                                StatusBadgePill(
                                    text = status.label,
                                    color = StatusColors.Recording,
                                    isPulsing = allowMotion,
                                    modifier = Modifier.testTag("monitor-pulse:${streamer.id}"),
                                )
                            } else {
                                DesktopStatusBadge(status.copy(detail = null))
                            }

                            val metricItems = listOfNotNull(telemetry.duration, telemetry.bitrate, telemetry.size)
                            if (metricItems.isNotEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    metricItems.forEachIndexed { idx, value ->
                                        if (idx > 0) {
                                            Text(
                                                "·",
                                                fontSize = 11.sp,
                                                lineHeight = 14.sp,
                                                style = TabularNumberStyle,
                                                color = AppleColors.LabelTertiary,
                                            )
                                        }
                                        MonitorMetric(value)
                                    }
                                }
                            }

                            val hideWatchOnlyNote = row.uiStatus == MonitorUiStatus.WatchOnly &&
                                row.roomStatus.lastError.isNullOrBlank() &&
                                !row.roomStatus.rateLimited
                            val diagnosis = listOfNotNull(
                                telemetry.connectionMessage,
                                status.detail?.takeUnless { it == status.label || hideWatchOnlyNote },
                            ).joinToString(" · ").replace('\n', '·')
                            if (diagnosis.isNotEmpty()) {
                                Text(
                                    text = diagnosis,
                                    fontSize = 11.sp,
                                    style = TabularNumberStyle,
                                    color = AppleColors.LabelSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                // 底部动作条：保留通卡的留白，回放中替换为缓冲操作。
                if (replaySession != null) {
                    ReplayPassActions(replaySession, streamer.liveMode, replayHotkey, saveReplay, stopReplay)
                } else {
                    val (actionLabel, action) = when {
                        row.activeRecording -> "停止录制" to MonitorRoomAction.Stop
                        row.uiStatus == MonitorUiStatus.ReplayBuffering -> "停止缓冲" to MonitorRoomAction.StopReplay
                        row.uiStatus == MonitorUiStatus.Backoff || row.uiStatus == MonitorUiStatus.Dead -> "重新检测" to MonitorRoomAction.Check
                        row.uiStatus == MonitorUiStatus.WatchOnly -> "立即录制" to MonitorRoomAction.Start
                        streamer.liveMode == LiveTriggerMode.WATCH_ONLY -> "自动录制" to MonitorRoomAction.Resume
                        else -> "仅检测" to MonitorRoomAction.Pause
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    ) {
                        MonitorButton(
                            label = "在浏览器中打开",
                            onClick = { onAction(MonitorRoomAction.Open) },
                            ghost = true,
                        )
                        MonitorButton(
                            label = actionLabel,
                            onClick = { if (action == MonitorRoomAction.StopReplay) stopReplay() else onAction(action) },
                            danger = action == MonitorRoomAction.Stop,
                            tonal = true,
                        )
                    }
                }
            }
        }
        }
    }
}

internal val ReplaySession.canSaveFromUi: Boolean
    get() = phase == ReplayPhase.BUFFERING && !isSaving

internal fun replayStopTooltip(replaySession: ReplaySession, liveMode: LiveTriggerMode): String =
    if (replaySession.automatic && liveMode == LiveTriggerMode.INSTANT_REPLAY) "停止缓冲，并将开播策略改为仅检测提醒"
    else "停止本次缓冲，不改变开播策略"

internal fun replayBufferedDurationLabel(replaySession: ReplaySession): String {
    val buffered = Format.formatClock(replaySession.bufferedMillis).removePrefix("00:")
    val target = Format.formatClock(replaySession.targetWindowSeconds * 1_000L).removePrefix("00:")
    return "$buffered / $target"
}

@Composable
internal fun ReplayBufferProgress(replaySession: ReplaySession, modifier: Modifier = Modifier.height(4.dp)) {
    val targetMillis = (replaySession.targetWindowSeconds * 1_000L).coerceAtLeast(1L)
    val fraction = (replaySession.bufferedMillis.toFloat() / targetMillis).coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { fraction },
        modifier = modifier.fillMaxWidth().clip(CircleShape),
        color = StatusColors.Info,
        trackColor = AppleColors.SurfaceElevated,
    )
}

@Composable
internal fun ReplayStatusBadge(replaySession: ReplaySession, allowMotion: Boolean) {
    StatusBadgePill(
        text = when (replaySession.phase) {
            ReplayPhase.PREPARING -> "准备回放"
            ReplayPhase.BUFFERING -> "回放缓冲中"
            ReplayPhase.STOPPING -> "回放收尾中"
        },
        color = StatusColors.Info,
        isPulsing = allowMotion && replaySession.phase == ReplayPhase.BUFFERING,
    )
}

@Composable
internal fun ReplaySaveButton(
    replaySession: ReplaySession,
    hotkeyLabel: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    label: String = "保存回放",
) {
    val duration = formatReplayDurationLabel(replaySession.targetWindowSeconds)
    val tooltip = "最多保存最近 $duration 的回放，不中断缓冲" +
        (hotkeyLabel?.let { "\n全局热键：$it" } ?: "")
    AppTooltip(tooltip) {
        DesktopPrimaryButton(
            onClick = { onClick?.invoke() },
            modifier = modifier,
            enabled = replaySession.canSaveFromUi && onClick != null,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            if (replaySession.isSaving) {
                CircularProgressIndicator(Modifier.size(11.dp), color = LocalContentColor.current, strokeWidth = 1.5.dp)
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = if (replaySession.isSaving) "保存中…" else label,
                style = TabularNumberStyle,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReplayPassStatus(replaySession: ReplaySession, hotkeyLabel: String?, allowMotion: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ReplayStatusBadge(replaySession, allowMotion)
        if (hotkeyLabel != null) {
            AppTooltip("全局热键：$hotkeyLabel", modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = hotkeyLabel,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(AppleColors.SurfaceElevated)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun ReplayPassTelemetry(replaySession: ReplaySession, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "已缓冲 ${replayBufferedDurationLabel(replaySession)}",
            style = TabularNumberStyle,
            color = AppleColors.LabelPrimary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${Format.formatBytes(replaySession.bufferBytes)} · ${Format.formatBitrate(replaySession.kbps * 1_000L)}",
            style = TabularNumberStyle,
            color = AppleColors.LabelSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReplayPassActions(
    replaySession: ReplaySession,
    liveMode: LiveTriggerMode,
    hotkeyLabel: String?,
    onSaveReplay: (() -> Unit)?,
    onStopReplay: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
    ) {
        if (onStopReplay != null && replaySession.phase != ReplayPhase.STOPPING) {
            AppTooltip(replayStopTooltip(replaySession, liveMode)) {
                MonitorButton("停止缓冲", onStopReplay)
            }
        }
        ReplaySaveButton(replaySession, hotkeyLabel, onSaveReplay)
    }
}

@Composable
internal fun PassAvatarBleed(
    visual: StreamerAvatarVisual,
    isDark: Boolean,
    glowAlpha: Float,
    normX: Float,
    normY: Float,
    modifier: Modifier = Modifier,
    splitMode: Boolean = false,
    focalWidth: Dp? = null,
    platformAccent: Color? = null,
) {
    if (splitMode) {
        BoxWithConstraints(modifier = modifier.clipToBounds(), contentAlignment = Alignment.CenterStart) {
            val sharpWidth = ((focalWidth ?: (maxWidth * 0.78f)) + 24.dp).coerceAtMost(maxWidth)
            val blendAccent = platformAccent ?: visual.dominantColor
            val bmp = visual.bitmap
            val baseColor = visual.dominantColor
            val darkToneFactor = if (isDark) (0.78f + glowAlpha * 0.09f) else (1.0f + glowAlpha * 0.02f)
            val colorMatrix = remember(darkToneFactor) {
                ColorMatrix().apply { setToScale(darkToneFactor, darkToneFactor, darkToneFactor, 1f) }
            }
            val blurredDarkTone = if (isDark) (0.62f + glowAlpha * 0.08f) else (1.0f + glowAlpha * 0.02f)
            val blurredColorMatrix = remember(blurredDarkTone) {
                ColorMatrix().apply { setToScale(blurredDarkTone, blurredDarkTone, blurredDarkTone, 1f) }
            }
            val parallaxMod = Modifier.fillMaxSize().clipToBounds().graphicsLayer {
                val scaleFactor = 1.04f + glowAlpha * 0.04f
                scaleX = scaleFactor
                scaleY = scaleFactor
                translationX = -normX * 3f.dp.toPx()
                translationY = -normY * 2.5f.dp.toPx()
            }

            // B1. 宽幅虚化层把头像主色延伸至平台色区域
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0.00f to Color.Black.copy(alpha = 0.58f),
                                0.10f to Color.Black.copy(alpha = 0.88f),
                                0.42f to Color.Black.copy(alpha = 0.84f),
                                0.58f to Color.Black.copy(alpha = 0.54f),
                                0.72f to Color.Black.copy(alpha = 0.28f),
                                0.85f to Color.Black.copy(alpha = 0.10f),
                                0.94f to Color.Black.copy(alpha = 0.02f),
                                1.00f to Color.Transparent,
                                startX = 0f,
                                endX = size.width,
                            ),
                            topLeft = Offset(-8f, -8f),
                            size = Size(size.width + 16f, size.height + 16f),
                            blendMode = BlendMode.DstIn,
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.00f to Color.Black.copy(alpha = 0.60f),
                                0.12f to Color.Black.copy(alpha = 0.94f),
                                0.22f to Color.Black,
                                0.78f to Color.Black,
                                0.88f to Color.Black.copy(alpha = 0.94f),
                                1.00f to Color.Black.copy(alpha = 0.60f),
                                startY = 0f,
                                endY = size.height,
                            ),
                            topLeft = Offset(-8f, -8f),
                            size = Size(size.width + 16f, size.height + 16f),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.Center,
                        colorFilter = ColorFilter.colorMatrix(blurredColorMatrix),
                        modifier = parallaxMod.blur(16.dp, BlurredEdgeTreatment.Unbounded),
                    )
                } else {
                    Box(
                        modifier = parallaxMod.blur(16.dp, BlurredEdgeTreatment.Unbounded).background(
                            Brush.radialGradient(
                                colors = listOf(
                                    baseColor.copy(alpha = if (isDark) 0.88f else 0.92f),
                                    baseColor.copy(alpha = if (isDark) 0.52f else 0.66f),
                                ),
                                center = Offset.Unspecified,
                            ),
                        ),
                    )
                }

                val tint = if (isDark) {
                    Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        0.48f to Color.Transparent,
                        0.78f to lerp(baseColor, blendAccent, 0.40f).copy(alpha = 0.20f),
                        1.00f to AppleColors.CardBackground.copy(alpha = 0.52f),
                    )
                } else {
                    Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        0.48f to Color.Transparent,
                        0.76f to lerp(baseColor, blendAccent, 0.45f).copy(alpha = 0.13f),
                        1.00f to blendAccent.copy(alpha = 0.05f),
                    )
                }
                Box(Modifier.fillMaxSize().background(tint))
            }

            // B2. 清晰核心左侧柔化，右侧逐渐溶入虚化层
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(sharpWidth)
                    .fillMaxHeight()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0.00f to Color.Black.copy(alpha = 0.34f),
                                0.06f to Color.Black.copy(alpha = 0.68f),
                                0.13f to Color.Black.copy(alpha = 0.93f),
                                0.19f to Color.Black,
                                0.42f to Color.Black,
                                0.54f to Color.Black.copy(alpha = 0.85f),
                                0.66f to Color.Black.copy(alpha = 0.58f),
                                0.77f to Color.Black.copy(alpha = 0.30f),
                                0.87f to Color.Black.copy(alpha = 0.11f),
                                0.95f to Color.Black.copy(alpha = 0.025f),
                                1.00f to Color.Transparent,
                                startX = 0f,
                                endX = size.width,
                            ),
                            topLeft = Offset(-8f, -8f),
                            size = Size(size.width + 16f, size.height + 16f),
                            blendMode = BlendMode.DstIn,
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.00f to Color.Black.copy(alpha = 0.56f),
                                0.09f to Color.Black.copy(alpha = 0.88f),
                                0.17f to Color.Black,
                                0.83f to Color.Black,
                                0.91f to Color.Black.copy(alpha = 0.88f),
                                1.00f to Color.Black.copy(alpha = 0.56f),
                                startY = 0f,
                                endY = size.height,
                            ),
                            topLeft = Offset(-8f, -8f),
                            size = Size(size.width + 16f, size.height + 16f),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.Center,
                        colorFilter = ColorFilter.colorMatrix(colorMatrix),
                        modifier = parallaxMod,
                    )
                } else {
                    Box(
                        modifier = parallaxMod.background(
                            Brush.radialGradient(
                                colors = listOf(
                                    baseColor.copy(alpha = if (isDark) 0.90f else 0.94f),
                                    baseColor.copy(alpha = if (isDark) 0.58f else 0.72f),
                                ),
                                center = Offset.Unspecified,
                            ),
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width * 0.42f, size.height * 0.50f)
                            drawCircle(
                                color = Color.White.copy(alpha = 0.16f),
                                radius = size.minDimension * 0.32f,
                                center = center,
                                style = Stroke(width = 1.4.dp.toPx()),
                            )
                            drawCircle(
                                color = Color.White.copy(alpha = 0.24f),
                                radius = size.minDimension * 0.22f,
                                center = center,
                                style = Stroke(width = 1.2.dp.toPx()),
                            )
                        }
                        Text(
                            text = visual.glyph,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(end = 26.dp),
                        )
                    }
                }
                if (isDark) {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0.0f to Color(0x26101118),
                                0.24f to Color.Transparent,
                                0.76f to Color.Transparent,
                                1.0f to Color(0x26101118),
                            ),
                        ),
                    )
                }
            }
        }
        return
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.0f to Color.Black.copy(alpha = 0.96f),
                        0.34f to Color.Black.copy(alpha = 0.88f),
                        0.68f to Color.Black.copy(alpha = 0.34f),
                        0.92f to Color.Transparent,
                        1.0f to Color.Transparent,
                        startX = 0f,
                        endX = size.width,
                    ),
                    topLeft = Offset(-8f, -8f),
                    size = Size(size.width + 16f, size.height + 16f),
                    blendMode = BlendMode.DstIn,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val parallaxMod = Modifier.fillMaxSize().clipToBounds().graphicsLayer {
            val scaleFactor = 1.12f + glowAlpha * 0.06f
            scaleX = scaleFactor
            scaleY = scaleFactor
            translationX = -normX * 5f.dp.toPx()
            translationY = -normY * 4f.dp.toPx()
        }
        val bmp = visual.bitmap
        if (bmp != null) {
            val darkToneFactor = if (isDark) (0.78f + glowAlpha * 0.09f) else (1.0f + glowAlpha * 0.02f)
            val colorMatrix = remember(darkToneFactor) {
                ColorMatrix().apply { setToScale(darkToneFactor, darkToneFactor, darkToneFactor, 1f) }
            }
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
                colorFilter = ColorFilter.colorMatrix(colorMatrix),
                modifier = parallaxMod,
            )
        } else {
            // 无缓存图片时渲染柔光渐变首字兜底层，延续通票左融合视觉体验
            val baseColor = visual.dominantColor
            Box(
                modifier = parallaxMod.background(
                    Brush.radialGradient(
                        colors = listOf(
                            baseColor.copy(alpha = if (isDark) 0.90f else 0.94f),
                            baseColor.copy(alpha = if (isDark) 0.58f else 0.72f),
                        ),
                        center = Offset.Unspecified,
                    ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width * 0.42f, size.height * 0.50f)
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f),
                        radius = size.minDimension * 0.34f,
                        center = center,
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.24f),
                        radius = size.minDimension * 0.23f,
                        center = center,
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                }
                Text(
                    text = visual.glyph,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
        }

        // 暗黑模式与白底头像边缘柔和面纱
        if (isDark) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x55101118),
                            0.28f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1.0f to Color(0x66101118),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to AppleColors.WindowBackground.copy(alpha = 0.27f),
                            0.50f to visual.dominantColor.copy(alpha = 0.28f),
                            1.0f to AppleColors.CardBackground.copy(alpha = 0.96f),
                        ),
                    ),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to visual.dominantColor.copy(alpha = 0.05f),
                            0.68f to visual.dominantColor.copy(alpha = 0.14f),
                            1.0f to Color.Transparent,
                        ),
                    ),
            )
        }
    }
}

/**
 * 方案 B 顶部「正在录制焦点」双列高能脉冲卡：突出码率、录制时长与快捷操作，绝不复刻主列表测试 tag。
 */
@Composable
internal fun RecordingSpotlightCard(
    row: MonitorRowModel,
    label: String,
    entry: RoomDirectory.Entry?,
    session: RecordingSession?,
    allowMotion: Boolean,
    selected: Boolean,
    onDetails: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    replaySession: ReplaySession? = null,
    isHotkeyTarget: Boolean = false,
    hotkeyLabel: String? = null,
    onSaveReplay: (() -> Unit)? = null,
    onStartReplay: (() -> Unit)? = null,
    onStopReplay: (() -> Unit)? = null,
) {
    val streamer = row.streamer
    val replayHotkey = hotkeyLabel?.takeIf { isHotkeyTarget && it.isNotBlank() }
    val isDark = AppleColors.isDark
    val platformAccent = PlatformBrand.accentBarOf(streamer.platform, isDark)
    val platformSecondary = PlatformBrand.secondaryAccentOf(streamer.platform, isDark)
    val telemetry = monitorTelemetry(session)

    var hovered by remember { mutableStateOf(false) }
    var cursorPos by remember { mutableStateOf(Offset.Zero) }
    val glowAlpha by animateFloatAsState(
        targetValue = if (hovered && allowMotion) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 280f),
        label = "spotlight_glow",
    )

    val avatar = entry?.avatarUrl?.takeIf { it.isNotBlank() && !entry.isStale(System.currentTimeMillis()) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(allowMotion) {
                if (!allowMotion) {
                    hovered = false
                    return@pointerInput
                }
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                event.changes.firstOrNull()?.position?.let {
                                    hovered = true
                                    cursorPos = it
                                }
                            }
                            PointerEventType.Exit -> hovered = false
                        }
                    }
                }
            }
            .let { mod ->
                if (!isDark) {
                    mod.shadow(
                        elevation = (1.5f + glowAlpha * 2f).dp,
                        shape = SpotlightCardShape,
                        ambientColor = Color.Black.copy(alpha = 0.05f),
                        spotColor = platformAccent.copy(alpha = 0.12f),
                    )
                } else mod
            }
            .clip(SpotlightCardShape)
            .background(AppleColors.CardBackground)
            .border(
                width = if (selected) 1.25.dp else 0.8.dp,
                color = if (selected) platformAccent.copy(alpha = if (isDark) 0.62f else 0.52f) else AppleColors.HairlineBorder,
                shape = SpotlightCardShape,
            )
            .clickable(onClick = onDetails),
    ) {
        // 右侧极淡平台光晕 + 左侧平台光柱 + 鼠标追光
        Canvas(modifier = Modifier.matchParentSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        platformAccent.copy(alpha = (if (isDark) 0.14f else 0.10f) + if (selected) 0.05f else 0f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.90f, size.height * 0.45f),
                    radius = size.width * 0.65f,
                ),
            )
            drawRoundRect(
                color = platformAccent,
                topLeft = Offset(0f, 12.dp.toPx()),
                size = Size(3.5.dp.toPx(), (size.height - 24.dp.toPx()).coerceAtLeast(8f)),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )
            if (glowAlpha > 0.01f) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (if (isDark) 0.09f else 0.28f) * glowAlpha),
                            platformAccent.copy(alpha = 0.10f * glowAlpha),
                            Color.Transparent,
                        ),
                        center = cursorPos,
                        radius = 200.dp.toPx(),
                    ),
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StreamerAvatar(
                        name = label,
                        size = 38.dp,
                        platformKey = streamer.platform.key,
                        roomId = streamer.roomId,
                        avatarUrl = avatar,
                        shape = RoundedCornerShape(11.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = label,
                                color = AppleColors.LabelPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            PlatformBrandMotif(
                                platform = streamer.platform,
                                color = platformAccent,
                                secondaryColor = platformSecondary,
                                size = 14.dp,
                                alpha = 0.88f,
                            )
                            Text(
                                text = PlatformBrand.brandWordOf(streamer.platform),
                                color = PlatformBrand.badgeColorsOf(streamer.platform, isDark).second,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        val subTitle = entry?.title?.takeIf { it.isNotBlank() && it != label } ?: "正在持续拉流写入…"
                        Text(
                            text = subTitle,
                            color = AppleColors.LabelSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(StatusColors.RecordingBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PulsingDot(color = StatusColors.Recording, size = 5.dp, pulsing = allowMotion)
                    Text("REC", color = AppleColors.DangerText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 遥测与迷你脉冲波形条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(AppleColors.SurfaceElevated.copy(alpha = if (isDark) 0.55f else 0.72f))
                    .border(0.6.dp, AppleColors.HairlineBorder, RoundedCornerShape(11.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val primaryMetric = listOfNotNull(telemetry.bitrate, telemetry.duration).joinToString(" · ").ifEmpty { "正在准备拉流" }
                    Text(
                        text = primaryMetric,
                        color = AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    val secMetric = listOfNotNull(
                        session?.qualityLabel?.takeIf { it.isNotBlank() },
                        telemetry.size,
                    ).joinToString(" · ").ifEmpty { "实时分段写盘中" }
                    Text(
                        text = secMetric,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                Row(
                    modifier = Modifier.height(22.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val barHeights = listOf(8, 13, 11, 18, 15, 21, 14, 17)
                    barHeights.forEachIndexed { idx, h ->
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(h.dp)
                                .clip(CircleShape)
                                .background(
                                    if (idx >= 4) AppleColors.Accent else AppleColors.Accent.copy(alpha = 0.28f),
                                ),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (streamer.recordDanmaku != 0) "自动弹幕采集就绪" else "纯净视频流录制中",
                    color = AppleColors.Accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopTonalButton(onClick = onDetails, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text("查看", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    DesktopSecondaryButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text("停止", fontSize = 11.5.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * 8 大直播平台的极简几何图腾符号（Skia Canvas 原生矢量绘制，无需外部图片资源）。
 */
@Composable
internal fun PlatformBrandMotif(
    platform: PlatformId,
    color: Color,
    secondaryColor: Color? = null,
    size: Dp = 20.dp,
    alpha: Float = 0.22f,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokePx = (w * 0.068f).coerceAtLeast(1.3f)
        val c1 = color.copy(alpha = alpha)
        val c2 = (secondaryColor ?: color).copy(alpha = alpha)

        when (platform) {
            PlatformId.BILIBILI -> {
                // 小电视双天线 + 圆角屏幕 + 眨眼
                drawLine(c1, Offset(w * 0.32f, h * 0.16f), Offset(w * 0.48f, h * 0.31f), strokePx, StrokeCap.Round)
                drawLine(c1, Offset(w * 0.68f, h * 0.16f), Offset(w * 0.52f, h * 0.31f), strokePx, StrokeCap.Round)
                drawRoundRect(
                    color = c1,
                    topLeft = Offset(w * 0.15f, h * 0.31f),
                    size = Size(w * 0.70f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                    style = Stroke(width = strokePx),
                )
                drawLine(c1, Offset(w * 0.36f, h * 0.55f), Offset(w * 0.44f, h * 0.55f), strokePx, StrokeCap.Round)
                drawLine(c1, Offset(w * 0.56f, h * 0.55f), Offset(w * 0.64f, h * 0.55f), strokePx, StrokeCap.Round)
            }
            PlatformId.DOUYIN -> {
                // 蓝青+霓红双色音符
                drawArc(
                    color = c2,
                    startAngle = 90f,
                    sweepAngle = 225f,
                    useCenter = false,
                    topLeft = Offset(w * 0.24f, h * 0.48f),
                    size = Size(w * 0.32f, h * 0.32f),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                drawLine(c2, Offset(w * 0.56f, h * 0.18f), Offset(w * 0.56f, h * 0.64f), strokePx, StrokeCap.Round)
                drawArc(
                    color = c1,
                    startAngle = 90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.56f, h * 0.08f),
                    size = Size(w * 0.38f, h * 0.32f),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
            PlatformId.HUYA -> {
                // 双斜锐切速度徽记
                val p1 = Path().apply {
                    moveTo(w * 0.20f, h * 0.82f)
                    lineTo(w * 0.48f, h * 0.18f)
                    lineTo(w * 0.64f, h * 0.18f)
                    lineTo(w * 0.36f, h * 0.82f)
                    close()
                }
                drawPath(p1, c1, style = Stroke(width = strokePx * 0.85f, join = StrokeJoin.Round))
                val p2 = Path().apply {
                    moveTo(w * 0.52f, h * 0.82f)
                    lineTo(w * 0.76f, h * 0.18f)
                    lineTo(w * 0.88f, h * 0.18f)
                    lineTo(w * 0.64f, h * 0.82f)
                    close()
                }
                drawPath(p2, color.copy(alpha = alpha * 0.55f))
            }
            PlatformId.DOUYU -> {
                // 双道正弦浪纹
                for (rowIdx in 0..1) {
                    val yBase = if (rowIdx == 0) h * 0.38f else h * 0.64f
                    val path = Path().apply {
                        moveTo(w * 0.12f, yBase)
                        cubicTo(w * 0.28f, yBase - h * 0.18f, w * 0.42f, yBase - h * 0.18f, w * 0.52f, yBase)
                        cubicTo(w * 0.64f, yBase + h * 0.18f, w * 0.78f, yBase + h * 0.18f, w * 0.88f, yBase)
                    }
                    drawPath(path, c1, style = Stroke(width = strokePx, cap = StrokeCap.Round))
                }
            }
            PlatformId.KUAISHOU -> {
                // 双联摄影机圆环
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.37f, h * 0.50f), style = Stroke(width = strokePx))
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.65f, h * 0.50f), style = Stroke(width = strokePx))
            }
            PlatformId.XIAOHONGSHU -> {
                // 圆角方形 + 十字星标
                drawRoundRect(
                    color = c1,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = Stroke(width = strokePx),
                )
                drawLine(c1, Offset(w * 0.33f, h * 0.50f), Offset(w * 0.67f, h * 0.50f), strokePx, StrokeCap.Round)
                drawLine(c1, Offset(w * 0.50f, h * 0.33f), Offset(w * 0.50f, h * 0.67f), strokePx, StrokeCap.Round)
            }
            PlatformId.CHANNELS -> {
                // 双重相交圆环（视频号意象）
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.40f, h * 0.44f), style = Stroke(width = strokePx))
                drawCircle(c1, radius = w * 0.20f, center = Offset(w * 0.60f, h * 0.56f), style = Stroke(width = strokePx))
            }
            PlatformId.MISSEVAN -> {
                // 电台三层广播声波弧
                val cx = w * 0.28f
                val cy = h * 0.72f
                drawCircle(c1, radius = w * 0.085f, center = Offset(cx, cy), style = Stroke(width = strokePx))
                for (rFrac in listOf(0.24f, 0.41f, 0.58f)) {
                    val r = w * rFrac
                    val steps = 8
                    val path = Path()
                    for (s in 0..steps) {
                        val rad = (-90.0 + (90.0 * s / steps)) * PI / 180.0
                        val px = cx + (r * cos(rad)).toFloat()
                        val py = cy + (r * sin(rad)).toFloat()
                        if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, c1, style = Stroke(width = strokePx * 0.9f, cap = StrokeCap.Round))
                }
            }
        }
    }
}
