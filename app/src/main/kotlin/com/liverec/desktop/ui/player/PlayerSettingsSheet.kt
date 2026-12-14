package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.formatDanmakuOffsetLabel
import com.liverec.desktop.player.DANMAKU_AREA_PRESETS
import com.liverec.desktop.player.DANMAKU_DUPLICATE_WINDOW_PRESETS_MS
import com.liverec.desktop.player.DANMAKU_FONT_SCALE_PRESETS
import com.liverec.desktop.player.DANMAKU_MAX_PER_SECOND_PRESETS
import com.liverec.desktop.player.DANMAKU_OPACITY_PRESETS
import com.liverec.desktop.player.DANMAKU_SPEED_PRESETS
import com.liverec.desktop.player.MAX_CUSTOM_NUDGE_SECONDS
import com.liverec.desktop.player.MAX_CUSTOM_SLEEP_MINUTES
import com.liverec.desktop.player.MIN_CUSTOM_NUDGE_SECONDS
import com.liverec.desktop.player.MIN_CUSTOM_SLEEP_MINUTES
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.player.countActiveDanmakuFilters
import com.liverec.desktop.player.formatDanmakuAreaReadout
import com.liverec.desktop.player.formatDanmakuScaleFactor
import com.liverec.desktop.player.parseCustomNudgeSeconds
import com.liverec.desktop.player.parseCustomSleepMinutes
import com.liverec.desktop.player.sanitizeCustomNudgeSeconds
import com.liverec.desktop.player.sanitizeCustomSleepMinutes
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlayerSettingsTab(val label: String) {
    DANMAKU("弹幕样式与过滤"),
    PLAYBACK("画面与操作"),
}

/**
 * 播放设置面板（右侧抽屉）。
 *
 * 为什么不用 Dialog：Compose Desktop 的 Dialog 会拿走窗口焦点，
 * 关掉之后播放器的键盘快捷键就失效了（得再点一下画面才恢复）。
 * 用覆盖层实现没有这个副作用。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerSettingsSheet(
    resizeMode: PlaybackResizeMode,
    rotation: PlaybackRotation,
    mirror: PlaybackMirrorMode,
    zoom: PlaybackZoomLevel,
    night: PlaybackNightFilter,
    warm: PlaybackWarmFilter,
    danmakuOn: Boolean,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    timeDisplay: PlaybackTimeDisplayMode,
    nudgeStep: PlaybackNudgeStep,
    sleepTimer: PlaybackSleepTimer,
    abRepeatActive: Boolean,
    onResizeMode: (PlaybackResizeMode) -> Unit,
    onRotation: (PlaybackRotation) -> Unit,
    onMirror: (PlaybackMirrorMode) -> Unit,
    onZoom: (PlaybackZoomLevel) -> Unit,
    onNight: (PlaybackNightFilter) -> Unit,
    onWarm: (PlaybackWarmFilter) -> Unit,
    onDanmakuOn: (Boolean) -> Unit,
    onDanmakuStyleChange: (DanmakuStyleConfig) -> Unit = {},
    onDanmakuFilterChange: (DanmakuFilterConfig) -> Unit = {},
    onTimeDisplay: (PlaybackTimeDisplayMode) -> Unit,
    onNudgeStep: (PlaybackNudgeStep) -> Unit,
    onSleepTimer: (PlaybackSleepTimer) -> Unit,
    onClearAbRepeat: () -> Unit,
    onDismiss: () -> Unit,
    boostSpeed: PlaybackBoostSpeed = PlaybackBoostSpeed.BOOST_2X,
    onBoostSpeed: (PlaybackBoostSpeed) -> Unit = {},
    onOpenSubtitleStyle: (() -> Unit)? = null,
    onStartChatAdjust: (() -> Unit)? = null,
    onOpenMediaInfo: (() -> Unit)? = null,
    initialTab: PlayerSettingsTab = PlayerSettingsTab.DANMAKU,
    filteredDanmakuCount: Int = 0,
    rawDanmakuCount: Int = 0,
    scrollState: ScrollState = rememberScrollState(),
    giftBannersOn: Boolean = true,
    onGiftBannersOn: (Boolean) -> Unit = {},
    hasGiftBanners: Boolean = false,
    superChatOn: Boolean = true,
    onSuperChatOn: (Boolean) -> Unit = {},
    hasSuperChat: Boolean = false,
    customNudgeSeconds: Int? = null,
    onCustomNudgeSeconds: (Int) -> Unit = {},
    customSleepMinutes: Int? = null,
    onCustomSleepMinutes: (Int) -> Unit = {},
    onTextEditingChange: (Boolean) -> Unit = {},
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    val safeStyle = remember(danmakuStyle) { danmakuStyle.sanitized() }
    val safeFilter = remember(danmakuFilter) { danmakuFilter.sanitized() }
    var focusedFields by remember { mutableStateOf(emptySet<String>()) }
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    fun setFieldFocused(fieldKey: String, focused: Boolean) {
        val next = if (focused) focusedFields + fieldKey else focusedFields - fieldKey
        if (next != focusedFields) {
            focusedFields = next
            currentOnTextEditingChange(next.isNotEmpty())
        }
    }

    LaunchedEffect(activeTab) {
        if (focusedFields.isNotEmpty()) {
            focusedFields = emptySet()
            currentOnTextEditingChange(false)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            focusedFields = emptySet()
            currentOnTextEditingChange(false)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss,
                ),
        )
        val sheetShape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(396.dp)
                .fillMaxHeight()
                .clip(sheetShape)
                .background(EditorColors.OverlaySurface)
                .border(0.8.dp, EditorColors.Divider, sheetShape)
                .pointerInput(Unit) { detectTapGestures { /* 阻止穿透而不合并内部语义 */ } }
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "播放设置",
                    fontFamily = DesktopFontFamily,
                    color = EditorColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "关闭",
                    fontFamily = DesktopFontFamily,
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onDismiss() }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 顶部分栏切换：弹幕样式与过滤 | 画面与操作
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(EditorColors.Track)
                    .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(10.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlayerSettingsTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) EditorColors.AccentSoft else Color.Transparent)
                            .border(
                                width = if (selected) 0.7.dp else 0.dp,
                                color = if (selected) EditorColors.Accent.copy(alpha = 0.5f) else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { activeTab = tab }
                            .testTag("player-settings-tab-${tab.name}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            fontFamily = DesktopFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) EditorColors.Accent else EditorColors.TextSecondary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
            ) {
                when (activeTab) {
                    PlayerSettingsTab.DANMAKU -> {
                        PlayerDanmakuSettingsBody(
                            danmakuOn = danmakuOn,
                            style = safeStyle,
                            filter = safeFilter,
                            filteredCount = filteredDanmakuCount,
                            rawCount = rawDanmakuCount,
                            onDanmakuOn = onDanmakuOn,
                            onStyleChange = { onDanmakuStyleChange(it.sanitized()) },
                            onFilterChange = { onDanmakuFilterChange(it.sanitized()) },
                            onStartChatAdjust = onStartChatAdjust?.let { start ->
                                {
                                    onDismiss()
                                    start()
                                }
                            },
                            onFieldFocusChange = ::setFieldFocused,
                        )
                        SectionHeaderWithAction(title = "事件叠层", actionLabel = null, onAction = {})
                        PlayerOverlayToggleRow(
                            title = if (safeStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) "礼物/上舰内联展示" else "礼物/上舰横幅",
                            description = when {
                                !hasGiftBanners -> "这一场没有可显示的礼物或大航海事件"
                                safeStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM -> "在右侧聊天流中内联显示礼物与大航海事件"
                                else -> "右下角显示礼物与大航海事件"
                            },
                            checked = giftBannersOn,
                            enabled = hasGiftBanners,
                            onCheckedChange = onGiftBannersOn,
                        )
                        PlayerOverlayToggleRow(
                            title = "醒目留言 SC",
                            description = if (hasSuperChat) "左下角显示醒目留言卡片" else "这一场没有抓到醒目留言（SC）",
                            checked = superChatOn,
                            enabled = hasSuperChat,
                            onCheckedChange = onSuperChatOn,
                        )
                    }

                    PlayerSettingsTab.PLAYBACK -> {
                        Text(
                            text = "快捷键：空格 播放/暂停 · ←→ 步进 · ↑↓ 音量 · [ ] 书签 · B 打点 · A A-B · I 属性 · F 全屏 · M 静音 · 长按画面极速",
                            fontFamily = DesktopFontFamily,
                            color = EditorColors.TextSecondary,
                            fontSize = 10.sp,
                        )

                        SectionTitle("画面")
                        OptionRow(
                            title = "填充方式",
                            items = PlaybackResizeMode.entries.map { it.label },
                            selectedIndex = resizeMode.ordinal,
                            onPick = { onResizeMode(PlaybackResizeMode.entries[it]) },
                        )
                        OptionRow(
                            title = "旋转",
                            items = PlaybackRotation.entries.map { it.label },
                            selectedIndex = rotation.ordinal,
                            onPick = { onRotation(PlaybackRotation.entries[it]) },
                        )
                        OptionRow(
                            title = "镜像",
                            items = PlaybackMirrorMode.entries.map { it.label },
                            selectedIndex = mirror.ordinal,
                            onPick = { onMirror(PlaybackMirrorMode.entries[it]) },
                        )
                        OptionRow(
                            title = "缩放",
                            items = PlaybackZoomLevel.entries.map { it.label },
                            selectedIndex = zoom.ordinal,
                            onPick = { onZoom(PlaybackZoomLevel.entries[it]) },
                        )

                        SectionTitle("护眼")
                        OptionRow(
                            title = "暗光",
                            items = PlaybackNightFilter.entries.map { it.label },
                            selectedIndex = night.ordinal,
                            onPick = { onNight(PlaybackNightFilter.entries[it]) },
                        )
                        OptionRow(
                            title = "暖光",
                            items = PlaybackWarmFilter.entries.map { it.label },
                            selectedIndex = warm.ordinal,
                            onPick = { onWarm(PlaybackWarmFilter.entries[it]) },
                        )

                        SectionTitle("操作")
                        PlayerCustomDurationOptionRow(
                            title = "快进/快退步长",
                            presetLabels = PlaybackNudgeStep.entries.map { it.buttonText },
                            selectedPresetIndex = if (customNudgeSeconds != null) -1 else nudgeStep.ordinal,
                            customActiveValue = customNudgeSeconds?.let(::sanitizeCustomNudgeSeconds),
                            customChipText = customNudgeSeconds?.let { "自定义 (${sanitizeCustomNudgeSeconds(it)}s)" } ?: "自定义",
                            defaultDraftValue = customNudgeSeconds?.let(::sanitizeCustomNudgeSeconds) ?: 15,
                            minValue = MIN_CUSTOM_NUDGE_SECONDS,
                            maxValue = MAX_CUSTOM_NUDGE_SECONDS,
                            step = 1,
                            shiftStep = 5,
                            unitSuffix = "秒",
                            confirmLabel = "应用",
                            rangeHint = "自定义步长范围 $MIN_CUSTOM_NUDGE_SECONDS~$MAX_CUSTOM_NUDGE_SECONDS 秒（↑↓ 微调，Enter 应用）",
                            chipTagPrefix = "player-nudge",
                            parseValue = ::parseCustomNudgeSeconds,
                            onPickPreset = { onNudgeStep(PlaybackNudgeStep.entries[it]) },
                            onConfirmCustom = onCustomNudgeSeconds,
                            onInputFocusChange = { focused -> setFieldFocused("player-nudge", focused) },
                        )
                        OptionRow(
                            title = "按住倍速（长按画面）",
                            items = PlaybackBoostSpeed.entries.map { it.label },
                            selectedIndex = boostSpeed.ordinal,
                            onPick = { onBoostSpeed(PlaybackBoostSpeed.entries[it]) },
                        )
                        OptionRow(
                            title = "时间显示",
                            items = PlaybackTimeDisplayMode.entries.map { it.label },
                            selectedIndex = timeDisplay.ordinal,
                            onPick = { onTimeDisplay(PlaybackTimeDisplayMode.entries[it]) },
                        )
                        PlayerCustomDurationOptionRow(
                            title = "睡眠定时",
                            presetLabels = PlaybackSleepTimer.entries.map { it.label },
                            selectedPresetIndex = if (customSleepMinutes != null) -1 else sleepTimer.ordinal,
                            customActiveValue = customSleepMinutes?.let(::sanitizeCustomSleepMinutes),
                            customChipText = customSleepMinutes?.let { "自定义 (${sanitizeCustomSleepMinutes(it)}分)" } ?: "自定义",
                            defaultDraftValue = customSleepMinutes?.let(::sanitizeCustomSleepMinutes) ?: 45,
                            minValue = MIN_CUSTOM_SLEEP_MINUTES,
                            maxValue = MAX_CUSTOM_SLEEP_MINUTES,
                            step = 1,
                            shiftStep = 10,
                            unitSuffix = "分",
                            confirmLabel = "开始",
                            rangeHint = "自定义定时范围 $MIN_CUSTOM_SLEEP_MINUTES~$MAX_CUSTOM_SLEEP_MINUTES 分钟（↑↓ 微调，Enter 开始）",
                            chipTagPrefix = "player-sleep",
                            parseValue = ::parseCustomSleepMinutes,
                            onPickPreset = { onSleepTimer(PlaybackSleepTimer.entries[it]) },
                            onConfirmCustom = onCustomSleepMinutes,
                            onInputFocusChange = { focused -> setFieldFocused("player-sleep", focused) },
                        )

                        if (onOpenSubtitleStyle != null || onOpenMediaInfo != null) {
                            SectionTitle("工具")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                onOpenSubtitleStyle?.let { openStyle ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(EditorColors.Raised)
                                            .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(8.dp))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable {
                                                onDismiss()
                                                openStyle()
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("字幕视觉样式", color = EditorColors.TextPrimary, fontSize = 11.sp)
                                    }
                                }
                                onOpenMediaInfo?.let { openInfo ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(EditorColors.Raised)
                                            .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(8.dp))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable {
                                                onDismiss()
                                                openInfo()
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("视频属性信息", color = EditorColors.TextPrimary, fontSize = 11.sp)
                                    }
                                }
                            }
                        }

                        if (abRepeatActive) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StatusColors.QueuedBg)
                                    .border(0.6.dp, StatusColors.Queued.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { onClearAbRepeat() }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("清除 A-B 循环区间", color = StatusColors.Queued, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerDanmakuSettingsBody(
    danmakuOn: Boolean,
    style: DanmakuStyleConfig,
    filter: DanmakuFilterConfig,
    filteredCount: Int,
    rawCount: Int,
    onDanmakuOn: (Boolean) -> Unit,
    onStyleChange: (DanmakuStyleConfig) -> Unit,
    onFilterChange: (DanmakuFilterConfig) -> Unit,
    onStartChatAdjust: (() -> Unit)? = null,
    onFieldFocusChange: (fieldKey: String, focused: Boolean) -> Unit,
) {
    // 顶部状态概览条：实时显示过滤命中数与 1:1 同步说明
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(EditorColors.Panel)
            .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "预览与烧录 1:1 同步",
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = EditorColors.TextPrimary,
            )
            Text(
                text = if (rawCount > 0) "当前展示 $filteredCount / $rawCount 条（含密度条）" else "修改立即保存并同步至切片烧录",
                style = TabularNumberStyle,
                fontSize = 10.sp,
                color = EditorColors.TextSecondary,
            )
        }
        SheetSwitch(
            checked = danmakuOn,
            onCheckedChange = onDanmakuOn,
            modifier = Modifier.testTag("player-danmaku-master-switch"),
        )
    }

    // ==================== 弹幕样式 ====================
    val cleanStyle = style.sanitized()
    val isChatMode = cleanStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
    SectionHeaderWithAction(
        title = "弹幕样式",
        actionLabel = if (style != DanmakuStyleConfig()) "恢复默认" else null,
        onAction = { onStyleChange(DanmakuStyleConfig()) },
    )

    // 弹幕形式（传统滚动 / 右侧聊天流）
    SheetSliderHeader(
        title = "弹幕形式",
        readout = if (isChatMode) "右侧聊天流" else "传统滚动",
    )
    Spacer(Modifier.height(5.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SheetChip(
            label = "传统滚动",
            selected = !isChatMode,
            onClick = { onStyleChange(cleanStyle.copy(displayMode = DanmakuDisplayMode.SCROLLING)) },
            modifier = Modifier.weight(1f).testTag("player-danmaku-mode-scrolling"),
        )
        SheetChip(
            label = "右侧聊天流",
            selected = isChatMode,
            onClick = { onStyleChange(cleanStyle.copy(displayMode = DanmakuDisplayMode.CHAT_STREAM)) },
            modifier = Modifier.weight(1f).testTag("player-danmaku-mode-chat_stream"),
        )
    }
    if (isChatMode) {
        Spacer(Modifier.height(5.dp))
        Text(
            text = "礼物/上舰融入右侧聊天流，SC 保留左下角；外部 .ass 字幕仍为传统滚动",
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextSecondary,
            fontSize = 10.sp,
        )
        Spacer(Modifier.height(8.dp))
        SheetSliderHeader(
            title = "列宽占比",
            readout = "${(cleanStyle.chatWidthRatio * 100f).roundToInt()}%",
        )
        SheetSlider(
            value = cleanStyle.chatWidthRatio,
            valueRange = DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO..DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO,
            onValueChange = { raw ->
                val snapped = ((raw * 50f).roundToInt() / 50f)
                    .coerceIn(DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO, DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO)
                onStyleChange(cleanStyle.copy(chatWidthRatio = snapped))
            },
            modifier = Modifier.testTag("player-danmaku-chat-width-slider"),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(0.18f to "18%", 0.24f to "24%", 0.36f to "36%", 0.48f to "48%").forEach { (ratio, label) ->
                SheetChip(
                    label = label,
                    selected = abs(cleanStyle.chatWidthRatio - ratio) < 0.015f,
                    onClick = { onStyleChange(cleanStyle.copy(chatWidthRatio = ratio)) },
                    modifier = Modifier.testTag("player-danmaku-chat-width-$label"),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onStartChatAdjust != null) {
                SheetChip(
                    label = "画面内拖拽调位置与大小",
                    selected = true,
                    onClick = onStartChatAdjust,
                    modifier = Modifier.weight(1f).testTag("player-danmaku-chat-adjust-btn"),
                )
            }
            if (cleanStyle.hasCustomChatPosition) {
                SheetChip(
                    label = "恢复默认位置",
                    selected = false,
                    onClick = { onStyleChange(cleanStyle.resetChatLayout()) },
                    modifier = Modifier.testTag("player-danmaku-chat-reset-pos"),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        SheetToggleRow(
            title = "显示彩色昵称",
            subtitle = "发送者颜色固定；匿名、* 与 (xN) 自动隐藏",
            checked = cleanStyle.chatShowUser,
            onCheckedChange = { onStyleChange(cleanStyle.copy(chatShowUser = it)) },
            switchTag = "player-danmaku-chat-show-user",
        )
        SheetToggleRow(
            title = "顶部渐隐",
            subtitle = "最上方消息随高度平滑淡出",
            checked = cleanStyle.chatFadeTop,
            onCheckedChange = { onStyleChange(cleanStyle.copy(chatFadeTop = it)) },
            switchTag = "player-danmaku-chat-fade-top",
        )
    }
    Spacer(Modifier.height(10.dp))

    // 字号大小 slider + presets
    val fontPct = (style.fontScale * 100f).roundToInt()
    SheetSliderHeader(
        title = "字号缩放",
        readout = "$fontPct% (${formatDanmakuScaleFactor(style.fontScale)})",
    )
    SheetSlider(
        value = style.fontScale,
        valueRange = DanmakuStyleConfig.MIN_FONT_SCALE..DanmakuStyleConfig.MAX_FONT_SCALE,
        onValueChange = { raw ->
            val stepped = ((raw * 20f).roundToInt() / 20f)
                .coerceIn(DanmakuStyleConfig.MIN_FONT_SCALE, DanmakuStyleConfig.MAX_FONT_SCALE)
            onStyleChange(style.copy(fontScale = stepped))
        },
        modifier = Modifier.testTag("player-danmaku-font-slider"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DANMAKU_FONT_SCALE_PRESETS.forEach { (value, label) ->
            SheetChip(
                label = label,
                selected = abs(style.fontScale - value) < 0.025f,
                onClick = { onStyleChange(style.copy(fontScale = value)) },
                modifier = Modifier.testTag("player-danmaku-font-preset-$label"),
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // 不透明度 slider + presets
    val opacityPct = (style.opacity * 100f).roundToInt()
    SheetSliderHeader(
        title = "不透明度",
        readout = "$opacityPct%",
    )
    SheetSlider(
        value = style.opacity,
        valueRange = DanmakuStyleConfig.MIN_OPACITY..DanmakuStyleConfig.MAX_OPACITY,
        onValueChange = { raw ->
            val stepped = ((raw * 20f).roundToInt() / 20f)
                .coerceIn(DanmakuStyleConfig.MIN_OPACITY, DanmakuStyleConfig.MAX_OPACITY)
            onStyleChange(style.copy(opacity = stepped))
        },
        modifier = Modifier.testTag("player-danmaku-opacity-slider"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DANMAKU_OPACITY_PRESETS.forEach { (value, label) ->
            SheetChip(
                label = label,
                selected = abs(style.opacity - value) < 0.025f,
                onClick = { onStyleChange(style.copy(opacity = value)) },
                modifier = Modifier.testTag("player-danmaku-opacity-preset-$label"),
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // 显示区域 / 聊天流高度 presets
    SheetSliderHeader(
        title = if (isChatMode) "聊天流高度" else "显示区域",
        readout = formatDanmakuAreaReadout(style.areaRatio),
    )
    Spacer(Modifier.height(5.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DANMAKU_AREA_PRESETS.forEach { (ratio, label) ->
            SheetChip(
                label = label,
                selected = abs(style.areaRatio - ratio) < 0.025f,
                onClick = { onStyleChange(style.copy(areaRatio = ratio)) },
                modifier = Modifier.testTag("player-danmaku-area-$label"),
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // 滚动速度 / 上推节奏 slider + presets
    val travelSec = String.format(Locale.ROOT, "%.1fs", DanmakuLayout.travelMillisFor(style.speedFactor) / 1000.0)
    val staySec = String.format(
        Locale.ROOT,
        "%.0fs",
        (DanmakuChatLayout.BASE_WINDOW_MILLIS / cleanStyle.speedFactor.toDouble()).coerceIn(8_000.0, 45_000.0) / 1000.0,
    )
    SheetSliderHeader(
        title = if (isChatMode) "上推节奏" else "滚动速度",
        readout = if (isChatMode) {
            "${formatDanmakuScaleFactor(cleanStyle.speedFactor)} · 停留 $staySec"
        } else {
            "${formatDanmakuScaleFactor(style.speedFactor)} · 滚屏 $travelSec"
        },
    )
    SheetSlider(
        value = style.speedFactor,
        valueRange = DanmakuStyleConfig.MIN_SPEED_FACTOR..DanmakuStyleConfig.MAX_SPEED_FACTOR,
        onValueChange = { raw ->
            val stepped = ((raw * 20f).roundToInt() / 20f)
                .coerceIn(DanmakuStyleConfig.MIN_SPEED_FACTOR, DanmakuStyleConfig.MAX_SPEED_FACTOR)
            onStyleChange(style.copy(speedFactor = stepped))
        },
        modifier = Modifier.testTag("player-danmaku-speed-slider"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DANMAKU_SPEED_PRESETS.forEach { (speed, label) ->
            SheetChip(
                label = label,
                selected = abs(style.speedFactor - speed) < 0.025f,
                onClick = { onStyleChange(style.copy(speedFactor = speed)) },
                modifier = Modifier.testTag("player-danmaku-speed-preset-$label"),
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // 弹幕时间偏移（负数提前、正数延后）
    SheetSliderHeader(
        title = "弹幕时间偏移",
        readout = formatDanmakuOffsetLabel(style.offsetMillis),
    )
    SheetSlider(
        value = style.offsetMillis.toFloat().coerceIn(-30_000f, 30_000f),
        valueRange = -30_000f..30_000f,
        onValueChange = { raw ->
            val snapped = ((raw / 500f).roundToInt() * 500L)
                .coerceIn(DanmakuStyleConfig.MIN_OFFSET_MILLIS, DanmakuStyleConfig.MAX_OFFSET_MILLIS)
            onStyleChange(style.copy(offsetMillis = snapped))
        },
        modifier = Modifier.testTag("player-danmaku-offset-slider"),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "← 弹幕提前（往前）",
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextSecondary,
            fontSize = 10.sp,
        )
        Text(
            text = "弹幕延后（往后）→",
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextSecondary,
            fontSize = 10.sp,
        )
    }
    Spacer(Modifier.height(5.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(
            -5_000L to "-5s",
            -1_000L to "-1s",
            -500L to "-0.5s",
            0L to "归零",
            500L to "+0.5s",
            1_000L to "+1s",
            5_000L to "+5s",
        ).forEach { (delta, label) ->
            val isReset = delta == 0L
            SheetChip(
                label = label,
                selected = isReset && style.offsetMillis == 0L,
                onClick = {
                    val next = if (isReset) 0L else {
                        (style.offsetMillis + delta).coerceIn(
                            DanmakuStyleConfig.MIN_OFFSET_MILLIS,
                            DanmakuStyleConfig.MAX_OFFSET_MILLIS,
                        )
                    }
                    onStyleChange(style.copy(offsetMillis = next))
                },
                modifier = Modifier.testTag("player-danmaku-offset-$label"),
            )
        }
    }

    Spacer(Modifier.height(8.dp))

    SheetToggleRow(
        title = if (isChatMode) "显示常规聊天与礼物弹幕" else "显示常规滚动弹幕",
        subtitle = if (isChatMode) "控制画面右侧聊天流中的聊天、礼物与上舰消息" else "控制画面上方的横向滚动弹幕",
        checked = style.showNormal,
        onCheckedChange = { onStyleChange(style.copy(showNormal = it)) },
        switchTag = "player-danmaku-show-normal",
    )
    SheetToggleRow(
        title = "显示醒目留言（SC）",
        subtitle = "控制画面左下角的 SC 悬浮卡片",
        checked = style.showSuperChat,
        onCheckedChange = { onStyleChange(style.copy(showSuperChat = it)) },
        switchTag = "player-danmaku-show-sc",
    )

    // ==================== 弹幕过滤 ====================
    val activeFilterCount = remember(filter) { countActiveDanmakuFilters(filter) }
    SectionHeaderWithAction(
        title = if (activeFilterCount > 0) "弹幕过滤（已启用 $activeFilterCount 项）" else "弹幕过滤",
        actionLabel = if (filter != DanmakuFilterConfig()) "重置过滤" else null,
        onAction = { onFilterChange(DanmakuFilterConfig()) },
    )

    // 弹幕类型过滤
    Text(
        text = "允许显示类型",
        fontFamily = DesktopFontFamily,
        color = EditorColors.TextSecondary,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(5.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SheetChip(
            label = "聊天",
            selected = filter.allowChat,
            onClick = { onFilterChange(filter.copy(allowChat = !filter.allowChat)) },
        )
        SheetChip(
            label = "礼物",
            selected = filter.allowGift,
            onClick = { onFilterChange(filter.copy(allowGift = !filter.allowGift)) },
        )
        SheetChip(
            label = "SC",
            selected = filter.allowSuperChat,
            onClick = { onFilterChange(filter.copy(allowSuperChat = !filter.allowSuperChat)) },
        )
        SheetChip(
            label = "舰长",
            selected = filter.allowMember,
            onClick = { onFilterChange(filter.copy(allowMember = !filter.allowMember)) },
        )
        SheetChip(
            label = "其他",
            selected = filter.allowOther,
            onClick = { onFilterChange(filter.copy(allowOther = !filter.allowOther)) },
        )
    }

    Spacer(Modifier.height(10.dp))

    // 关键词屏蔽
    var keywordsDraft by remember { mutableStateOf(filter.blockedKeywords.joinToString(", ")) }
    LaunchedEffect(filter.blockedKeywords) {
        if (DanmakuFilter.parseKeywords(keywordsDraft) != filter.blockedKeywords) {
            keywordsDraft = filter.blockedKeywords.joinToString(", ")
        }
    }
    SheetTextField(
        label = "关键词屏蔽（逗号或换行分隔）",
        badge = if (filter.blockedKeywords.isNotEmpty()) "${filter.blockedKeywords.size} 项" else null,
        value = keywordsDraft,
        placeholder = "例如：剧透, 广告, 刷屏词",
        onValueChange = { raw ->
            keywordsDraft = raw
            onFilterChange(filter.copy(blockedKeywords = DanmakuFilter.parseKeywords(raw)))
        },
        minLines = 2,
        fieldTag = "player-danmaku-keyword-input",
        onFocusChanged = { onFieldFocusChange("danmaku-keywords", it) },
    )

    Spacer(Modifier.height(8.dp))

    // 正则屏蔽 + 实时合法性 / ReDoS 校验
    var regexDraft by remember { mutableStateOf(filter.blockedRegexes.joinToString("\n")) }
    LaunchedEffect(filter.blockedRegexes) {
        if (DanmakuFilter.parseRegexes(regexDraft) != filter.blockedRegexes) {
            regexDraft = filter.blockedRegexes.joinToString("\n")
        }
    }
    val parsedRegexes = remember(regexDraft) { DanmakuFilter.parseRegexes(regexDraft) }
    val invalidRegexes = remember(parsedRegexes) { DanmakuFilter.findInvalidRegexes(parsedRegexes) }
    SheetTextField(
        label = "正则屏蔽（每行一条，支持 {m,n}）",
        badge = when {
            invalidRegexes.isNotEmpty() -> "${invalidRegexes.size} 条无效"
            parsedRegexes.isNotEmpty() -> "${parsedRegexes.size} 条生效"
            else -> null
        },
        isError = invalidRegexes.isNotEmpty(),
        value = regexDraft,
        placeholder = "例如：^打卡\\d+$\n免费领.*福利",
        onValueChange = { raw ->
            regexDraft = raw
            onFilterChange(filter.copy(blockedRegexes = DanmakuFilter.parseRegexes(raw)))
        },
        minLines = 2,
        fieldTag = "player-danmaku-regex-input",
        onFocusChanged = { onFieldFocusChange("danmaku-regex", it) },
    )
    if (invalidRegexes.isNotEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(EditorColors.Danger.copy(alpha = 0.14f))
                .border(0.6.dp, EditorColors.Danger.copy(alpha = 0.45f), RoundedCornerShape(7.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp)
                .testTag("player-danmaku-regex-error"),
        ) {
            Text(
                text = "正则语法无效或存在 ReDoS 风险（已安全忽略）：${invalidRegexes.joinToString("、")}",
                fontFamily = DesktopFontFamily,
                fontSize = 10.sp,
                color = EditorColors.Danger,
            )
        }
    }

    Spacer(Modifier.height(8.dp))

    // 屏蔽用户 / UID
    var usersDraft by remember { mutableStateOf(filter.blockedUsers.joinToString(", ")) }
    LaunchedEffect(filter.blockedUsers) {
        if (DanmakuFilter.parseUsers(usersDraft) != filter.blockedUsers) {
            usersDraft = filter.blockedUsers.joinToString(", ")
        }
    }
    SheetTextField(
        label = "屏蔽用户 / UID（逗号或换行分隔）",
        badge = if (filter.blockedUsers.isNotEmpty()) "${filter.blockedUsers.size} 个" else null,
        value = usersDraft,
        placeholder = "例如：刷屏小号, 123456, uid:998877",
        onValueChange = { raw ->
            usersDraft = raw
            onFilterChange(filter.copy(blockedUsers = DanmakuFilter.parseUsers(raw)))
        },
        minLines = 1,
        fieldTag = "player-danmaku-user-input",
        onFocusChanged = { onFieldFocusChange("danmaku-users", it) },
    )

    Spacer(Modifier.height(8.dp))

    // 重复弹幕合并 + 窗口秒数
    SheetToggleRow(
        title = "重复弹幕合并折叠 (xN)",
        subtitle = "同步全局「弹幕刷屏去重」，合并时间窗内相同弹幕",
        checked = filter.collapseDuplicates,
        onCheckedChange = { onFilterChange(filter.copy(collapseDuplicates = it)) },
        switchTag = "player-danmaku-collapse-switch",
    )
    if (filter.collapseDuplicates) {
        val windowSec = String.format(Locale.ROOT, "%.1f 秒", filter.duplicateWindowMillis / 1000.0)
        SheetSliderHeader(
            title = "重复合并时间窗",
            readout = windowSec,
        )
        SheetSlider(
            value = filter.duplicateWindowMillis.toFloat(),
            valueRange = DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS.toFloat()..DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS.toFloat(),
            onValueChange = { raw ->
                val snapped = (((raw / 500f).roundToInt()) * 500L)
                    .coerceIn(DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS, DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS)
                onFilterChange(filter.copy(duplicateWindowMillis = snapped))
            },
            modifier = Modifier.testTag("player-danmaku-dup-window-slider"),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DANMAKU_DUPLICATE_WINDOW_PRESETS_MS.forEach { ms ->
                val label = "${ms / 1000L}s"
                SheetChip(
                    label = label,
                    selected = filter.duplicateWindowMillis == ms,
                    onClick = { onFilterChange(filter.copy(duplicateWindowMillis = ms)) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }

    // 屏蔽纯表情 / 纯符号
    SheetToggleRow(
        title = "屏蔽纯表情弹幕",
        subtitle = "过滤仅含表情包、[表情] 或纯 Emoji 的弹幕",
        checked = filter.filterEmoteOnly,
        onCheckedChange = { onFilterChange(filter.copy(filterEmoteOnly = it)) },
        switchTag = "player-danmaku-emote-only-switch",
    )
    SheetToggleRow(
        title = "屏蔽纯符号弹幕",
        subtitle = "过滤 ??? / ... 等纯标点（保留 666 / www）",
        checked = filter.filterSymbolOnly,
        onCheckedChange = { onFilterChange(filter.copy(filterSymbolOnly = it)) },
        switchTag = "player-danmaku-symbol-only-switch",
    )

    Spacer(Modifier.height(6.dp))

    // 最小 / 最大字数限制
    var minLenDraft by remember { mutableStateOf(if (filter.minTextLength > 0) filter.minTextLength.toString() else "") }
    var maxLenDraft by remember { mutableStateOf(if (filter.maxTextLength > 0) filter.maxTextLength.toString() else "") }
    LaunchedEffect(filter.minTextLength) {
        val parsed = minLenDraft.toIntOrNull() ?: 0
        if (parsed != filter.minTextLength) {
            minLenDraft = if (filter.minTextLength > 0) filter.minTextLength.toString() else ""
        }
    }
    LaunchedEffect(filter.maxTextLength) {
        val parsed = maxLenDraft.toIntOrNull() ?: 0
        if (parsed != filter.maxTextLength) {
            maxLenDraft = if (filter.maxTextLength > 0) filter.maxTextLength.toString() else ""
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SheetTextField(
            label = "最小字数（0 不限）",
            value = minLenDraft,
            placeholder = "不限",
            onValueChange = { raw ->
                val digits = sanitizeSheetAsciiDigits(raw, maxLength = 3)
                minLenDraft = digits
                val value = digits.toIntOrNull()?.coerceIn(0, DanmakuFilterConfig.MAX_TEXT_LENGTH_LIMIT) ?: 0
                onFilterChange(filter.copy(minTextLength = value))
            },
            minLines = 1,
            numeric = true,
            fieldTag = "player-danmaku-min-length",
            onFocusChanged = { onFieldFocusChange("danmaku-min-len", it) },
            modifier = Modifier.weight(1f),
        )
        SheetTextField(
            label = "最大字数（0 不限）",
            value = maxLenDraft,
            placeholder = "不限",
            onValueChange = { raw ->
                val digits = sanitizeSheetAsciiDigits(raw, maxLength = 3)
                maxLenDraft = digits
                val value = digits.toIntOrNull()?.coerceIn(0, DanmakuFilterConfig.MAX_TEXT_LENGTH_LIMIT) ?: 0
                onFilterChange(filter.copy(maxTextLength = value))
            },
            minLines = 1,
            numeric = true,
            fieldTag = "player-danmaku-max-length",
            onFocusChanged = { onFieldFocusChange("danmaku-max-len", it) },
            modifier = Modifier.weight(1f),
        )
    }

    Spacer(Modifier.height(10.dp))

    // 每秒密度上限（SC 豁免）
    SheetSliderHeader(
        title = "每秒密度上限",
        readout = if (filter.maxPerSecond <= 0) "不限" else "${filter.maxPerSecond} 条/秒",
    )
    Text(
        text = "限制高能刷屏遮挡画面 · 醒目留言（SC）豁免限流",
        fontFamily = DesktopFontFamily,
        fontSize = 10.sp,
        color = EditorColors.TextSecondary,
    )
    SheetSlider(
        value = filter.maxPerSecond.coerceAtMost(100).toFloat(),
        valueRange = 0f..100f,
        onValueChange = { raw ->
            onFilterChange(filter.copy(maxPerSecond = raw.roundToInt().coerceIn(0, 100)))
        },
        modifier = Modifier.testTag("player-danmaku-rate-slider"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DANMAKU_MAX_PER_SECOND_PRESETS.forEach { limit ->
            val label = if (limit == 0) "不限" else "${limit}条/秒"
            SheetChip(
                label = label,
                selected = filter.maxPerSecond == limit,
                onClick = { onFilterChange(filter.copy(maxPerSecond = limit)) },
                modifier = Modifier.testTag("player-danmaku-rate-$limit"),
            )
        }
    }
}

@Composable
private fun PlayerOverlayToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                color = if (enabled) AppleColors.LabelPrimary else AppleColors.LabelTertiary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = description,
                color = AppleColors.LabelSecondary.copy(alpha = if (enabled) 0.78f else 0.62f),
                fontSize = 10.sp,
            )
        }
        androidx.compose.material3.Switch(
            checked = checked && enabled,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(modifier = Modifier.height(14.dp))
    HorizontalDivider(color = EditorColors.Divider)
    Spacer(modifier = Modifier.height(9.dp))
    Text(
        text = text,
        fontFamily = DesktopFontFamily,
        color = EditorColors.TextSecondary,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
    )
    Spacer(modifier = Modifier.height(6.dp))
}

@Composable
private fun SectionHeaderWithAction(
    title: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Spacer(modifier = Modifier.height(12.dp))
    HorizontalDivider(color = EditorColors.Divider)
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
        if (actionLabel != null) {
            Text(
                text = actionLabel,
                fontFamily = DesktopFontFamily,
                color = EditorColors.Accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
}

@Composable
private fun SheetSliderHeader(title: String, readout: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = readout,
            style = TabularNumberStyle,
            color = EditorColors.Accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SheetSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Slider(
        value = value.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = onValueChange,
        valueRange = valueRange,
        colors = SliderDefaults.colors(
            thumbColor = EditorColors.Accent,
            activeTrackColor = EditorColors.Accent,
            inactiveTrackColor = EditorColors.Raised,
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp),
    )
}

@Composable
private fun SheetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(25.dp)
            .clip(shape)
            .background(if (selected) EditorColors.AccentSoft else EditorColors.Raised)
            .border(
                width = 0.6.dp,
                color = if (selected) EditorColors.Accent.copy(alpha = 0.55f) else EditorColors.Divider,
                shape = shape,
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TabularNumberStyle,
            fontSize = 10.5.sp,
            color = if (selected) EditorColors.Accent else EditorColors.TextPrimary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun SheetToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                fontFamily = DesktopFontFamily,
                color = EditorColors.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                fontFamily = DesktopFontFamily,
                color = EditorColors.TextSecondary,
                fontSize = 10.sp,
            )
        }
        SheetSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (switchTag != null) Modifier.testTag(switchTag) else Modifier,
        )
    }
}

@Composable
private fun SheetSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = EditorColors.OnAccent,
            checkedTrackColor = EditorColors.Accent,
            uncheckedThumbColor = EditorColors.TextSecondary,
            uncheckedTrackColor = EditorColors.Raised,
            uncheckedBorderColor = EditorColors.Divider,
        ),
        modifier = modifier,
    )
}

private fun sanitizeSheetAsciiDigits(raw: String, maxLength: Int): String {
    val sb = StringBuilder(raw.length.coerceAtMost(maxLength))
    for (ch in raw) {
        val ascii = when (ch) {
            in '0'..'9' -> ch
            in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
            else -> continue
        }
        sb.append(ascii)
        if (sb.length >= maxLength) break
    }
    return sb.toString()
}

@Composable
private fun SheetTextField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    isError: Boolean = false,
    minLines: Int = 1,
    numeric: Boolean = false,
    fieldTag: String? = null,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    DisposableEffect(fieldTag ?: label) {
        onDispose { currentOnFocusChanged(false) }
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontFamily = DesktopFontFamily,
                fontSize = 10.5.sp,
                color = if (isError) EditorColors.Danger else EditorColors.TextSecondary,
            )
            if (badge != null) {
                Text(
                    text = badge,
                    style = TabularNumberStyle,
                    fontSize = 10.sp,
                    color = if (isError) EditorColors.Danger else EditorColors.Accent,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        val shape = RoundedCornerShape(8.dp)
        val baseStyle = if (numeric) TabularNumberStyle else TextStyle(fontFamily = DesktopFontFamily)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = minLines <= 1,
            minLines = minLines,
            maxLines = if (minLines <= 1) 1 else 4,
            textStyle = baseStyle.copy(
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(if (isError) EditorColors.Danger else EditorColors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (minLines <= 1) 30.dp else 48.dp)
                .clip(shape)
                .background(EditorColors.InputBackground)
                .border(
                    width = 0.8.dp,
                    color = if (isError) EditorColors.Danger else EditorColors.Divider,
                    shape = shape,
                )
                .padding(horizontal = 9.dp, vertical = 6.dp)
                .onFocusChanged { currentOnFocusChanged(it.isFocused) }
                .let { if (fieldTag != null) it.testTag(fieldTag) else it },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.TopStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontFamily = DesktopFontFamily,
                            fontSize = 11.sp,
                            color = EditorColors.TextSecondary.copy(alpha = 0.55f),
                        )
                    }
                    inner()
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionRow(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(
            text = title,
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(modifier = Modifier.height(5.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items.forEachIndexed { index, label ->
                SheetChip(
                    label = label,
                    selected = index == selectedIndex,
                    onClick = { onPick(index) },
                )
            }
        }
    }
}

/**
 * 播放器设置抽屉内联自定义时长选项行（严禁弹 Dialog，防止丢快捷键焦点）：
 * 预设芯片行末附带「自定义」芯片，点击在行内展开 1 行紧凑步进与直输控制。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerCustomDurationOptionRow(
    title: String,
    presetLabels: List<String>,
    selectedPresetIndex: Int,
    customActiveValue: Int?,
    customChipText: String,
    defaultDraftValue: Int,
    minValue: Int,
    maxValue: Int,
    step: Int,
    shiftStep: Int,
    unitSuffix: String,
    confirmLabel: String,
    rangeHint: String,
    chipTagPrefix: String,
    parseValue: (String) -> Int?,
    onPickPreset: (Int) -> Unit,
    onConfirmCustom: (Int) -> Unit,
    onInputFocusChange: (Boolean) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    var draftField by remember(customActiveValue) {
        val text = (customActiveValue ?: defaultDraftValue).toString()
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    val focusRequester = remember { FocusRequester() }
    val currentOnInputFocusChange by rememberUpdatedState(onInputFocusChange)
    val parsedDraft = parseValue(draftField.text)
    val canConfirm = parsedDraft != null

    LaunchedEffect(expanded) {
        if (expanded) {
            val initialText = (customActiveValue ?: defaultDraftValue).toString()
            draftField = TextFieldValue(initialText, TextRange(0, initialText.length))
            runCatching { focusRequester.requestFocus() }
        } else {
            currentOnInputFocusChange(false)
        }
    }

    DisposableEffect(chipTagPrefix) {
        onDispose { currentOnInputFocusChange(false) }
    }

    fun stepDraft(delta: Int) {
        val current = parseValue(draftField.text) ?: customActiveValue ?: defaultDraftValue
        val next = (current + delta).coerceIn(minValue, maxValue)
        val nextText = next.toString()
        draftField = TextFieldValue(nextText, TextRange(nextText.length))
    }

    fun commitDraft() {
        val parsed = parseValue(draftField.text) ?: return
        val nextText = parsed.toString()
        draftField = TextFieldValue(nextText, TextRange(nextText.length))
        onConfirmCustom(parsed)
        currentOnInputFocusChange(false)
        expanded = false
    }

    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(
            text = title,
            fontFamily = DesktopFontFamily,
            color = EditorColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(modifier = Modifier.height(5.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presetLabels.forEachIndexed { index, label ->
                SheetChip(
                    label = label,
                    selected = index == selectedPresetIndex,
                    onClick = {
                        expanded = false
                        onPickPreset(index)
                    },
                    modifier = Modifier.testTag("$chipTagPrefix-preset-$index"),
                )
            }
            SheetChip(
                label = customChipText,
                selected = customActiveValue != null || expanded,
                onClick = { expanded = !expanded },
                modifier = Modifier.testTag("$chipTagPrefix-custom-chip"),
            )
        }

        if (expanded) {
            DisposableEffect(Unit) {
                onDispose { currentOnInputFocusChange(false) }
            }
            Spacer(modifier = Modifier.height(6.dp))
            val panelShape = RoundedCornerShape(10.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(panelShape)
                    .background(EditorColors.Panel)
                    .border(0.7.dp, EditorColors.Accent.copy(alpha = 0.42f), panelShape)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
                    .testTag("$chipTagPrefix-custom-row"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    InlineStepperButton(
                        label = "−",
                        onClick = { stepDraft(-step) },
                        modifier = Modifier.testTag("$chipTagPrefix-custom-minus"),
                    )
                    val inputShape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                            .clip(inputShape)
                            .background(EditorColors.InputBackground)
                            .border(0.8.dp, EditorColors.Divider, inputShape)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BasicTextField(
                            value = draftField,
                            onValueChange = { next ->
                                val digits = sanitizeSheetAsciiDigits(next.text, maxLength = 3)
                                val start = next.selection.start.coerceIn(0, digits.length)
                                val end = next.selection.end.coerceIn(0, digits.length)
                                draftField = next.copy(text = digits, selection = TextRange(start, end))
                            },
                            singleLine = true,
                            textStyle = TabularNumberStyle.copy(
                                fontFamily = DesktopFontFamily,
                                fontSize = 11.5.sp,
                                color = EditorColors.TextPrimary,
                                textAlign = TextAlign.End,
                            ),
                            cursorBrush = SolidColor(EditorColors.Accent),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { commitDraft() }),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .onFocusChanged { currentOnInputFocusChange(it.isFocused) }
                                .testTag("$chipTagPrefix-custom-input")
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (event.key) {
                                        Key.Enter, Key.NumPadEnter -> {
                                            commitDraft()
                                            true
                                        }
                                        Key.Escape -> {
                                            currentOnInputFocusChange(false)
                                            expanded = false
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            stepDraft(if (event.isShiftPressed) shiftStep else step)
                                            true
                                        }
                                        Key.DirectionDown -> {
                                            stepDraft(-(if (event.isShiftPressed) shiftStep else step))
                                            true
                                        }
                                        else -> false
                                    }
                                },
                        )
                        Text(
                            text = unitSuffix,
                            fontFamily = DesktopFontFamily,
                            fontSize = 10.5.sp,
                            color = EditorColors.TextSecondary,
                        )
                    }
                    InlineStepperButton(
                        label = "+",
                        onClick = { stepDraft(step) },
                        modifier = Modifier.testTag("$chipTagPrefix-custom-plus"),
                    )
                    val applyShape = RoundedCornerShape(7.dp)
                    Box(
                        modifier = Modifier
                            .height(26.dp)
                            .clip(applyShape)
                            .background(if (canConfirm) EditorColors.Accent else EditorColors.Raised)
                            .then(
                                if (canConfirm) Modifier
                                else Modifier.border(0.7.dp, EditorColors.Divider, applyShape),
                            )
                            .pointerHoverIcon(if (canConfirm) PointerIcon.Hand else PointerIcon.Default)
                            .clickable(enabled = canConfirm, onClick = ::commitDraft)
                            .padding(horizontal = 10.dp)
                            .testTag("$chipTagPrefix-custom-confirm"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = confirmLabel,
                            fontFamily = DesktopFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canConfirm) EditorColors.OnAccent else EditorColors.TextSecondary.copy(alpha = 0.55f),
                        )
                    }
                }
                Text(
                    text = rangeHint,
                    fontFamily = DesktopFontFamily,
                    fontSize = 10.sp,
                    color = EditorColors.TextSecondary,
                    style = TabularNumberStyle,
                )
            }
        }
    }
}

@Composable
private fun InlineStepperButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = modifier
            .width(26.dp)
            .height(26.dp)
            .clip(shape)
            .background(EditorColors.Raised)
            .border(0.7.dp, EditorColors.Divider, shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TabularNumberStyle,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = EditorColors.TextPrimary,
        )
    }
}
