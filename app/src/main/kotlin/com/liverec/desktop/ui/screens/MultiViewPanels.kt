package com.liverec.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.HotkeyParser
import com.liverec.desktop.core.HotkeyStatus
import com.liverec.desktop.data.MultiViewPrefs
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.multiview.MultiViewUiState
import com.liverec.desktop.multiview.MultiViewWallChatMessage
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.awt.Cursor
import java.awt.MouseInfo
import java.awt.Window
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal const val MV_HOTKEY_MUTE = "mv_mute"
internal const val MV_HOTKEY_NEXT_AUDIO = "mv_next_audio"
internal const val MV_HOTKEY_MARKER = "mv_marker"
internal const val MV_HOTKEY_SNAPSHOT = "mv_snapshot"
internal const val MV_HOTKEY_CLICK_THROUGH = "mv_click_through"

val LocalMultiViewHotkeyStatuses = staticCompositionLocalOf<StateFlow<Map<String, HotkeyStatus>>> {
    MutableStateFlow(emptyMap())
}

/**
 * 监控室标题栏叶子级录制总吞吐微标：
 * 仅按在墙录制路数 + 0.1 MB/s 粒度去重订阅，未录制时不占位（保障标题拖动条宽距测试不受影响）。
 */
@Composable
internal fun MultiViewRecordingThroughputBadge(
    wallSessionKeys: Set<String>,
) {
    val summary by remember(wallSessionKeys) {
        RecordingController.sessions
            .map { sessions ->
                var count = 0
                var totalKbps = 0.0
                for (s in sessions) {
                    if (s.phase == Phase.RECORDING && (wallSessionKeys.isEmpty() || s.key in wallSessionKeys)) {
                        count++
                        totalKbps += s.stats.kbps.coerceAtLeast(0).toDouble()
                    }
                }
                val tenthsMbPerSec = ((totalKbps / 8_000.0) * 10.0).roundToInt()
                count to tenthsMbPerSec
            }
            .distinctUntilChanged()
    }.collectAsState(initial = 0 to 0)

    val (count, tenthsMb) = summary
    if (count <= 0) return

    val speedText = "${tenthsMb / 10}.${tenthsMb % 10} MB/s"
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(StatusColors.Recording.copy(alpha = 0.14f))
            .border(0.6.dp, StatusColors.Recording.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        PulsingDot(color = StatusColors.Recording, size = 5.5.dp)
        Text(
            text = tr("{0} 路录制 · {1}", count, speedText),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumberStyle,
            color = StatusColors.Recording,
            maxLines = 1,
        )
    }
}

/**
 * 叶子级关键词雷达命中浮层：仅订阅单格关键词状态，零父树重组；命中时显示琥珀高光边与雷达徽标。
 */
@Composable
internal fun TileKeywordAlertOverlay(
    slotIndex: Int,
    modifier: Modifier = Modifier,
) {
    val keyword = MultiViewController.keywordAlertStateFor(slotIndex).value
    AnimatedVisibility(
        visible = keyword != null,
        enter = fadeIn(tween(120, easing = AppMotion.EaseOutFluid)),
        exit = fadeOut(tween(260, easing = AppMotion.EaseOutFluid)),
        modifier = modifier,
    ) {
        val label = keyword.orEmpty()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(2.dp, StatusColors.Queued.copy(alpha = 0.92f), RoundedCornerShape(8.dp)),
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 8.dp, top = 30.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(StatusColors.Queued.copy(alpha = 0.94f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = tr("命中：{0}", label),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 快速标签高能打点弹窗（支持单格打点与全墙同步打点，预设标签一键直发，回车即刻提交）。
 */
@Composable
internal fun MultiViewQuickMarkerDialog(
    targetTitle: String,
    isWallSync: Boolean,
    wallRecordingCount: Int,
    onSubmit: (label: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val language = LocalAppLanguage.current
    var labelText by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val presets = remember(language) {
        listOf(
            I18nCatalog.tr(language, "名场面"),
            I18nCatalog.tr(language, "唱歌"),
            I18nCatalog.tr(language, "爆笑"),
            I18nCatalog.tr(language, "翻车"),
            I18nCatalog.tr(language, "高燃"),
            I18nCatalog.tr(language, "金句"),
        )
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = if (isWallSync) {
            tr("全墙同步高能打点（{0} 路录制中）", wallRecordingCount)
        } else {
            tr("记录高能打点 · {0}", targetTitle)
        },
        width = 410.dp,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = { onSubmit(labelText.trim().takeIf { it.isNotEmpty() }) },
            ) {
                Icon(Icons.Default.Flag, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(tr("立即打点"))
            }
        },
        dismissButton = {
            DesktopSecondaryButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = tr("点击常用标签一键写入，或输入自定义备注按回车提交（留空则写入普通高能点）："),
                fontSize = 11.5.sp,
                color = AppleColors.LabelSecondary,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presets.forEach { tag ->
                    AppTooltip(tr("点击立即以「{0}」打点", tag)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(AppleColors.AccentSoft)
                                .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
                                .clickable { onSubmit(tag) }
                                .padding(horizontal = 10.dp, vertical = 4.5.dp),
                        ) {
                            Text(
                                text = tag,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppleColors.Accent,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            DesktopTextField(
                value = labelText,
                onValueChange = { labelText = it.take(40) },
                label = tr("打点标签（可选）"),
                placeholder = tr("例如：五杀翻盘 / 新歌首唱"),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                            onSubmit(labelText.trim().takeIf { it.isNotEmpty() })
                            true
                        } else {
                            false
                        }
                    },
            )
        }
    }
}

/**
 * 右侧抽屉「聚合弹幕与关键词雷达」面板：
 * 零额外连接，直接汇聚监控墙全部活跃弹幕格消息，支持关键词高亮雷达提醒与点击定位切声。
 */
@Composable
internal fun MultiViewWallChatTab(
    alertKeywords: List<String>,
    onUpdateKeywords: (List<String>) -> Unit,
    onJumpToSlot: (Int) -> Unit,
    onOpenDanmakuStyle: () -> Unit,
    onClearMessages: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val messages by MultiViewController.wallChatMessages.collectAsState()
    var keywordInput by remember { mutableStateOf("") }
    var onlyAlertHits by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
    val quickKeywordPresets = remember(language) {
        listOf(
            I18nCatalog.tr(language, "抽奖"),
            I18nCatalog.tr(language, "口令"),
            I18nCatalog.tr(language, "上号"),
        )
    }

    val shownMessages = remember(messages, onlyAlertHits) {
        if (onlyAlertHits) messages.filter { it.matchedKeyword != null || it.isSuperChat } else messages
    }

    // 处于底部附近时自动平滑跟随最新消息
    val lastSeq = shownMessages.lastOrNull()?.seqId
    LaunchedEffect(lastSeq) {
        if (shownMessages.isNotEmpty()) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = lastVisible >= (shownMessages.size - 4).coerceAtLeast(0)
            if (nearBottom) {
                listState.scrollToItem(shownMessages.lastIndex)
            }
        }
    }

    fun addKeyword(raw: String) {
        val clean = raw.trim().take(24)
        if (clean.isEmpty()) return
        if (alertKeywords.none { it.equals(clean, ignoreCase = true) }) {
            onUpdateKeywords(alertKeywords + clean)
        }
        keywordInput = ""
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 关键词雷达设置区
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(AppleColors.SubPanelBackground)
                .border(0.6.dp, AppleColors.HairlineBorder.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Radar,
                        contentDescription = null,
                        tint = if (alertKeywords.isNotEmpty()) StatusColors.Queued else AppleColors.LabelTertiary,
                        modifier = Modifier.size(13.5.dp),
                    )
                    Text(
                        text = tr("关键词雷达提醒"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    AppTooltip(tr("监控室弹幕样式与屏蔽设置")) {
                        IconButton(onClick = onOpenDanmakuStyle, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Outlined.Tune, contentDescription = tr("监控室弹幕样式与屏蔽设置"), modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                        }
                    }
                    AppTooltip(tr("清空聚合记录")) {
                        IconButton(onClick = onClearMessages, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = tr("清空聚合记录"), modifier = Modifier.size(14.dp), tint = AppleColors.LabelSecondary)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppSearchField(
                    value = keywordInput,
                    onValueChange = { keywordInput = it.take(24) },
                    placeholder = tr("输入提醒词回车添加…"),
                    modifier = Modifier
                        .weight(1f)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                                addKeyword(keywordInput)
                                true
                            } else {
                                false
                            }
                        },
                )
                AppTooltip(tr("添加提醒词")) {
                    IconButton(
                        onClick = { addKeyword(keywordInput) },
                        enabled = keywordInput.trim().isNotEmpty(),
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            Icons.Default.AddCircleOutline,
                            contentDescription = tr("添加提醒词"),
                            tint = if (keywordInput.trim().isNotEmpty()) AppleColors.Accent else AppleColors.LabelTertiary,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            // 已添加关键词 + 快捷预设
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                alertKeywords.forEach { kw ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(StatusColors.Queued.copy(alpha = 0.16f))
                            .border(0.6.dp, StatusColors.Queued.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                            .padding(start = 7.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = kw,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = StatusColors.Queued,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = tr("移除"),
                            tint = StatusColors.Queued,
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .clickable { onUpdateKeywords(alertKeywords.filterNot { it == kw }) },
                        )
                    }
                }
                quickKeywordPresets.filter { p -> alertKeywords.none { it.equals(p, ignoreCase = true) } }.forEach { preset ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(AppleColors.SurfaceHover.copy(alpha = 0.7f))
                            .clickable { addKeyword(preset) }
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "+ $preset",
                            fontSize = 10.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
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
                    text = tr("已汇聚 {0} 条消息", shownMessages.size),
                    fontSize = 10.5.sp,
                    style = TabularNumberStyle,
                    color = AppleColors.LabelTertiary,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (onlyAlertHits) StatusColors.Queued.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable { onlyAlertHits = !onlyAlertHits }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (onlyAlertHits) tr("仅看命中/醒目 ✓") else tr("仅看命中/醒目"),
                        fontSize = 10.5.sp,
                        fontWeight = if (onlyAlertHits) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (onlyAlertHits) StatusColors.Queued else AppleColors.LabelSecondary,
                    )
                }
            }
        }

        if (shownMessages.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Forum,
                        contentDescription = null,
                        tint = AppleColors.LabelQuaternary,
                        modifier = Modifier.size(26.dp),
                    )
                    Text(
                        text = if (onlyAlertHits) {
                            tr("暂无命中提醒词或醒目留言")
                        } else {
                            tr("开启任意格位弹幕后，全墙消息将实时汇聚于此")
                        },
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelTertiary,
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(shownMessages, key = { it.seqId }) { msg ->
                    WallChatMessageCard(
                        msg = msg,
                        timeText = timeFormatter.format(Date(msg.timestampMillis)),
                        onClick = { onJumpToSlot(msg.slotIndex) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WallChatMessageCard(
    msg: MultiViewWallChatMessage,
    timeText: String,
    onClick: () -> Unit,
) {
    val isHit = msg.matchedKeyword != null
    val bg = when {
        isHit -> StatusColors.Queued.copy(alpha = 0.14f)
        msg.isSuperChat -> AppleColors.AccentSoft
        else -> AppleColors.CardBackground
    }
    val border = when {
        isHit -> StatusColors.Queued.copy(alpha = 0.55f)
        msg.isSuperChat -> AppleColors.Accent.copy(alpha = 0.4f)
        else -> AppleColors.HairlineBorder.copy(alpha = 0.6f)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(0.6.dp, border, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.5.dp)
                    .clip(CircleShape)
                    .background(PlatformBrand.colorOf(msg.platform)),
            )
            Text(
                text = "${msg.slotIndex + 1}·${msg.streamerName}",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppleColors.LabelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (isHit) {
                Text(
                    text = msg.matchedKeyword!!,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(StatusColors.Queued)
                        .padding(horizontal = 4.dp, vertical = 0.5.dp),
                    maxLines = 1,
                )
            } else if (msg.isSuperChat) {
                Text(
                    text = "SC",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(AppleColors.Accent.copy(alpha = 0.16f))
                        .padding(horizontal = 4.dp, vertical = 0.5.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = timeText,
                fontSize = 9.5.sp,
                style = TabularNumberStyle,
                color = AppleColors.LabelQuaternary,
            )
        }
        Text(
            text = "${msg.user}：${msg.text}",
            fontSize = 11.5.sp,
            color = AppleColors.LabelPrimary,
            lineHeight = 16.sp,
        )
    }
}

/**
 * 监控室后台全局热键配置弹窗（打游戏/切浏览器时直接静音、切声、打点、截图、开关画中画穿透）。
 */
@Composable
internal fun MultiViewGlobalHotkeysDialog(
    mvState: MultiViewUiState,
    onSave: (
        enabled: Boolean,
        mute: String,
        nextAudio: String,
        marker: String,
        snapshot: String,
        clickThrough: String,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val statuses by LocalMultiViewHotkeyStatuses.current.collectAsState()
    var enabled by remember(mvState.hotkeysEnabled) { mutableStateOf(mvState.hotkeysEnabled) }
    var muteKey by remember(mvState.hotkeyMute) { mutableStateOf(mvState.hotkeyMute) }
    var nextAudioKey by remember(mvState.hotkeyNextAudio) { mutableStateOf(mvState.hotkeyNextAudio) }
    var markerKey by remember(mvState.hotkeyMarker) { mutableStateOf(mvState.hotkeyMarker) }
    var snapshotKey by remember(mvState.hotkeySnapshot) { mutableStateOf(mvState.hotkeySnapshot) }
    var clickThroughKey by remember(mvState.hotkeyClickThrough) { mutableStateOf(mvState.hotkeyClickThrough) }
    var recordingRowId by remember { mutableStateOf<String?>(null) }

    val rows = listOf(
        Triple(MV_HOTKEY_MUTE, tr("全局静音 / 取消静音"), muteKey to { v: String -> muteKey = v }),
        Triple(MV_HOTKEY_NEXT_AUDIO, tr("切下一格发声"), nextAudioKey to { v: String -> nextAudioKey = v }),
        Triple(MV_HOTKEY_MARKER, tr("当前格快速高能打点"), markerKey to { v: String -> markerKey = v }),
        Triple(MV_HOTKEY_SNAPSHOT, tr("当前格截图并复制"), snapshotKey to { v: String -> snapshotKey = v }),
        Triple(MV_HOTKEY_CLICK_THROUGH, tr("开关画中画鼠标穿透"), clickThroughKey to { v: String -> clickThroughKey = v }),
    )

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("监控室全局热键"),
        width = 470.dp,
        confirmButton = {
            DesktopPrimaryButton(
                onClick = {
                    onSave(enabled, muteKey, nextAudioKey, markerKey, snapshotKey, clickThroughKey)
                    onDismiss()
                },
            ) { Text(tr("保存并生效")) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopGhostButton(
                    onClick = {
                        muteKey = MultiViewPrefs.DEFAULT_HOTKEY_MUTE
                        nextAudioKey = MultiViewPrefs.DEFAULT_HOTKEY_NEXT_AUDIO
                        markerKey = MultiViewPrefs.DEFAULT_HOTKEY_MARKER
                        snapshotKey = MultiViewPrefs.DEFAULT_HOTKEY_SNAPSHOT
                        clickThroughKey = MultiViewPrefs.DEFAULT_HOTKEY_CLICK_THROUGH
                        recordingRowId = null
                    },
                ) { Text(tr("恢复默认")) }
                DesktopSecondaryButton(onClick = onDismiss) { Text(tr("取消")) }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppleColors.SubPanelBackground)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("启用后台全局热键"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelPrimary,
                    )
                    Text(
                        text = tr("切到游戏或浏览器时无需切窗即可静音、切声、打点或解除画中画穿透"),
                        fontSize = 11.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
                DesktopSwitch(checked = enabled, onCheckedChange = { enabled = it })
            }

            rows.forEach { (id, title, statePair) ->
                val (value, setter) = statePair
                val isRecording = recordingRowId == id
                val status = statuses[id]
                HotkeyBindingRow(
                    title = title,
                    hotkeyText = value,
                    isRecording = isRecording,
                    enabled = enabled,
                    status = status,
                    onStartRecord = { recordingRowId = if (isRecording) null else id },
                    onCaptured = { captured ->
                        setter(captured)
                        recordingRowId = null
                    },
                    onClear = {
                        setter("")
                        if (isRecording) recordingRowId = null
                    },
                )
            }

            Text(
                text = tr("提示：点击右侧键位框后按下组合键（如 Ctrl+Alt+M）即可录入；按 Backspace 清空，按 Esc 取消录入。"),
                fontSize = 11.sp,
                color = AppleColors.LabelTertiary,
            )
        }
    }
}

@Composable
private fun HotkeyBindingRow(
    title: String,
    hotkeyText: String,
    isRecording: Boolean,
    enabled: Boolean,
    status: HotkeyStatus?,
    onStartRecord: () -> Unit,
    onCaptured: (String) -> Unit,
    onClear: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isRecording) {
        if (isRecording) runCatching { focusRequester.requestFocus() }
    }

    val statusBadge: Pair<String, Color>? = when {
        !enabled || hotkeyText.isBlank() -> null
        status is HotkeyStatus.Registered -> tr("已生效") to StatusColors.Live
        status is HotkeyStatus.Conflict -> tr("冲突") to StatusColors.Recording
        status is HotkeyStatus.Invalid -> tr("无效") to StatusColors.Queued
        status is HotkeyStatus.Unsupported -> tr("不支持") to AppleColors.LabelTertiary
        else -> null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                color = if (enabled) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
            )
            if (status is HotkeyStatus.Conflict && enabled) {
                Text(
                    text = status.reason,
                    fontSize = 10.sp,
                    color = StatusColors.Recording,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (statusBadge != null) {
            Text(
                text = statusBadge.first,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = statusBadge.second,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(statusBadge.second.copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
            )
        }

        Box(
            modifier = Modifier
                .width(126.dp)
                .height(28.dp)
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    if (!isRecording || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.key == Key.Escape) {
                        onStartRecord()
                        return@onPreviewKeyEvent true
                    }
                    if (ev.key == Key.Backspace && !ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed && !ev.isMetaPressed) {
                        onClear()
                        return@onPreviewKeyEvent true
                    }
                    val spec = HotkeyParser.fromComposeKey(
                        keyCode = ev.key.nativeKeyCode,
                        isCtrl = ev.isCtrlPressed,
                        isAlt = ev.isAltPressed,
                        isShift = ev.isShiftPressed,
                        isMeta = ev.isMetaPressed,
                    )
                    if (spec != null) {
                        onCaptured(spec.displayText)
                    }
                    true
                }
                .clip(RoundedCornerShape(6.dp))
                .background(if (isRecording) AppleColors.AccentSoft else AppleColors.SurfaceElevated)
                .border(
                    width = if (isRecording) 1.dp else 0.7.dp,
                    color = if (isRecording) AppleColors.Accent else AppleColors.HairlineBorder,
                    shape = RoundedCornerShape(6.dp),
                )
                .clickable(onClick = onStartRecord)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when {
                    isRecording -> tr("请按键…")
                    hotkeyText.isBlank() -> tr("未设置")
                    else -> hotkeyText
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
                color = when {
                    isRecording -> AppleColors.Accent
                    hotkeyText.isBlank() -> AppleColors.LabelQuaternary
                    enabled -> AppleColors.LabelPrimary
                    else -> AppleColors.LabelTertiary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 极简悬浮画中画（PiP）顶部悬停控制胶囊：
 * 平时完全隐身，鼠标移入窗口顶部时浮现，支持原生拖动、静音、切声、阶梯调透、鼠标穿透与召回。
 */
@Composable
internal fun PipFloatingControlBar(
    visible: Boolean,
    globalMuted: Boolean,
    opacity: Float,
    clickThrough: Boolean,
    clickThroughHotkey: String,
    window: Window?,
    onToggleMute: () -> Unit,
    onNextAudio: () -> Unit,
    onCycleOpacity: () -> Unit,
    onToggleClickThrough: () -> Unit,
    onExpandToPopout: () -> Unit,
    onDockToMain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(130, easing = AppMotion.EaseOutFluid)),
        exit = fadeOut(tween(160, easing = AppMotion.EaseOutFluid)),
        modifier = modifier,
    ) {
        val opacityPercent = (opacity * 100f).roundToInt()
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xE60D1016))
                .border(0.7.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                .padding(horizontal = 8.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            AppTooltip(tr("按住拖动悬浮画中画")) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)))
                        .pointerInput(window) {
                            detectDragGestures(
                                onDragStart = {
                                    if (window != null) {
                                        WindowsNativeWindowOps.beginNativeDrag(window)
                                    }
                                },
                                onDrag = { change, _ -> change.consume() },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.DragIndicator,
                        contentDescription = tr("按住拖动悬浮画中画"),
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            PipActionIconButton(
                icon = if (globalMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                tooltip = if (globalMuted) tr("取消静音") else tr("全局静音"),
                tint = if (globalMuted) StatusColors.Recording else Color.White,
                onClick = onToggleMute,
            )
            PipActionIconButton(
                icon = Icons.Default.SkipNext,
                tooltip = tr("切下一格发声"),
                onClick = onNextAudio,
            )

            AppTooltip(tr("点击循环调节透明度（100% / 85% / 65% / 45%）")) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(onClick = onCycleOpacity)
                        .padding(horizontal = 6.dp, vertical = 2.5.dp),
                ) {
                    Text(
                        text = "$opacityPercent%",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TabularNumberStyle,
                        color = Color.White,
                    )
                }
            }

            val ctTip = if (clickThroughHotkey.isNotBlank()) {
                tr("开启鼠标穿透（可用托盘菜单、主窗口按钮或 {0} 随时关闭）", clickThroughHotkey)
            } else {
                tr("开启鼠标穿透（可用系统托盘菜单或主窗口按钮随时关闭）")
            }
            PipActionIconButton(
                icon = if (clickThrough) Icons.Default.Lock else Icons.Outlined.TouchApp,
                tooltip = ctTip,
                tint = if (clickThrough) StatusColors.Queued else Color.White,
                onClick = onToggleClickThrough,
            )
            PipActionIconButton(
                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                tooltip = tr("展开为完整独立监控室"),
                onClick = onExpandToPopout,
            )
            PipActionIconButton(
                icon = Icons.AutoMirrored.Filled.CallReceived,
                tooltip = tr("关闭画中画并召回主窗口"),
                onClick = onDockToMain,
            )
        }
    }
}

@Composable
private fun PipActionIconButton(
    icon: ImageVector,
    tooltip: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    AppTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = tooltip,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * 极简画中画无边框窗口专用 8 向边缘缩放热区（最小尺寸 280x160，独立于主窗 980x640 最小限制）。
 */
@Composable
internal fun BoxScope.PipWindowEdgeResizer(
    window: Window?,
    minWidth: Int = 280,
    minHeight: Int = 160,
    onBoundsCommitted: (x: Int, y: Int, w: Int, h: Int) -> Unit,
) {
    if (window == null) return
    val edge = 5.dp
    val corner = 11.dp

    @Composable
    fun Handle(
        alignment: Alignment,
        modifier: Modifier,
        cursorType: Int,
        edges: Int,
    ) {
        Box(
            modifier = modifier
                .align(alignment)
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursorType)))
                .pointerInput(window, edges) {
                    var startMouseX = 0
                    var startMouseY = 0
                    var startX = 0
                    var startY = 0
                    var startW = 0
                    var startH = 0
                    detectDragGestures(
                        onDragStart = {
                            val pt = MouseInfo.getPointerInfo()?.location
                            startMouseX = pt?.x ?: 0
                            startMouseY = pt?.y ?: 0
                            val b = window.bounds
                            startX = b.x
                            startY = b.y
                            startW = b.width
                            startH = b.height
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val pt = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                            val dx = pt.x - startMouseX
                            val dy = pt.y - startMouseY
                            var nx = startX
                            var ny = startY
                            var nw = startW
                            var nh = startH
                            if ((edges and WindowsNativeWindowOps.EDGE_LEFT) != 0) {
                                nw = (startW - dx).coerceAtLeast(minWidth)
                                nx = startX + (startW - nw)
                            }
                            if ((edges and WindowsNativeWindowOps.EDGE_RIGHT) != 0) {
                                nw = (startW + dx).coerceAtLeast(minWidth)
                            }
                            if ((edges and WindowsNativeWindowOps.EDGE_TOP) != 0) {
                                nh = (startH - dy).coerceAtLeast(minHeight)
                                ny = startY + (startH - nh)
                            }
                            if ((edges and WindowsNativeWindowOps.EDGE_BOTTOM) != 0) {
                                nh = (startH + dy).coerceAtLeast(minHeight)
                            }
                            window.setBounds(nx, ny, nw, nh)
                        },
                        onDragEnd = {
                            val b = window.bounds
                            onBoundsCommitted(b.x, b.y, b.width, b.height)
                        },
                    )
                },
        )
    }

    Handle(Alignment.TopCenter, Modifier.fillMaxWidth().padding(horizontal = corner).height(edge), Cursor.N_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_TOP)
    Handle(Alignment.BottomCenter, Modifier.fillMaxWidth().padding(horizontal = corner).height(edge), Cursor.S_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_BOTTOM)
    Handle(Alignment.CenterStart, Modifier.fillMaxHeight().padding(vertical = corner).width(edge), Cursor.W_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_LEFT)
    Handle(Alignment.CenterEnd, Modifier.fillMaxHeight().padding(vertical = corner).width(edge), Cursor.E_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_RIGHT)
    Handle(Alignment.TopStart, Modifier.size(corner), Cursor.NW_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_TOP or WindowsNativeWindowOps.EDGE_LEFT)
    Handle(Alignment.TopEnd, Modifier.size(corner), Cursor.NE_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_TOP or WindowsNativeWindowOps.EDGE_RIGHT)
    Handle(Alignment.BottomStart, Modifier.size(corner), Cursor.SW_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_BOTTOM or WindowsNativeWindowOps.EDGE_LEFT)
    Handle(Alignment.BottomEnd, Modifier.size(corner), Cursor.SE_RESIZE_CURSOR, WindowsNativeWindowOps.EDGE_BOTTOM or WindowsNativeWindowOps.EDGE_RIGHT)
}
