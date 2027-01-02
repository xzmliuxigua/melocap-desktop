package com.liverec.desktop.ui.editing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.liverec.desktop.ui.components.DesktopSlider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SuperChatCornerPreset
import com.liverec.desktop.data.formatDanmakuOffsetLabel
import com.liverec.desktop.player.DANMAKU_DUPLICATE_WINDOW_PRESETS_MS
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopSwitch
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.DarkEditorPalette
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.theme.LightEditorPalette
import com.liverec.desktop.ui.theme.LocalAppColors
import com.liverec.desktop.ui.theme.LocalEditorColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class DanmakuControlTab(val label: String) {
    STYLE("样式"),
    FILTER("过滤"),
}

private val AREA_RATIO_OPTIONS = listOf(
    0.25f to "1/4",
    0.50f to "半屏",
    0.75f to "3/4",
    1.00f to "满屏",
)

private val FONT_SCALE_PRESETS = listOf(0.75f to "75%", 1.0f to "100%", 1.25f to "125%", 1.5f to "150%")
private val OPACITY_PRESETS = listOf(0.40f to "40%", 0.65f to "65%", 0.85f to "85%", 1.0f to "100%")
private val SPEED_PRESETS = listOf(0.75f to "0.75x", 1.0f to "1.0x", 1.25f to "1.25x", 1.5f to "1.5x")
private val DUPLICATE_WINDOW_PRESETS = DANMAKU_DUPLICATE_WINDOW_PRESETS_MS.map { it to "${it / 1000L}s" }
private val DENSITY_LIMIT_PRESETS = listOf(0 to "不限", 5 to "5/s", 10 to "10/s", 20 to "20/s", 30 to "30/s")

private fun normalizeDanmakuNumericText(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        append(
            when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                '．', '。' -> '.'
                '－' -> '-'
                else -> ch
            },
        )
    }
}

/** 解析重复弹幕合并窗口秒数（支持小数如 `2.5` 与全角数字标点），非法返回 null，合法自动钳位至 `500..15000ms`。 */
internal fun parseDanmakuDuplicateWindowMillis(raw: String): Long? {
    val normalized = normalizeDanmakuNumericText(raw).trim()
        .removeSuffix("秒")
        .removeSuffix("s")
        .removeSuffix("S")
        .trim()
    val secs = normalized.toDoubleOrNull() ?: return null
    if (!secs.isFinite() || secs < 0.0) return null
    return (secs * 1000.0).roundToLong().coerceIn(
        DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS,
        DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS,
    )
}

internal fun formatDanmakuDuplicateWindowSec(millis: Long): String {
    val clamped = millis.coerceIn(
        DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS,
        DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS,
    )
    return if (clamped % 100L == 0L) {
        String.format(Locale.US, "%.1fs", clamped / 1000.0)
    } else {
        String.format(Locale.US, "%.2f", clamped / 1000.0).trimEnd('0').trimEnd('.') + "s"
    }
}

private fun sanitizeDanmakuDecimalSeconds(raw: String): String {
    val normalized = normalizeDanmakuNumericText(raw)
    val sb = StringBuilder(normalized.length)
    var hasDot = false
    for (ch in normalized) {
        when {
            ch in '0'..'9' -> sb.append(ch)
            ch == '.' && !hasDot -> {
                if (sb.isEmpty()) sb.append('0')
                sb.append('.')
                hasDot = true
            }
        }
    }
    return sb.toString()
}

private fun sanitizeDanmakuAsciiDigits(raw: String, maxLength: Int): String =
    normalizeDanmakuNumericText(raw).filter { it in '0'..'9' }.take(maxLength)

/** 统计当前启用的弹幕过滤项数量，供 Tab 徽标展示。 */
internal fun activeDanmakuFilterCount(filter: DanmakuFilterConfig): Int {
    val clean = filter.sanitized()
    var count = 0
    if (clean.blockedKeywords.isNotEmpty()) count++
    if (clean.blockedRegexes.isNotEmpty()) count++
    if (clean.blockedUsers.isNotEmpty()) count++
    if (clean.collapseDuplicates) count++
    if (clean.filterEmoteOnly) count++
    if (clean.filterSymbolOnly) count++
    if (clean.minTextLength > 0 || clean.maxTextLength > 0) count++
    if (clean.maxPerSecond > 0) count++
    return count
}

/**
 * 剪辑预览栏锚定的弹幕样式/过滤弹出浮层。
 * 优先弹出在触发按钮上方，自动避让窗口边界；点击外部或按 Esc 关闭。
 */
@Composable
fun DanmakuControlPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    style: DanmakuStyleConfig,
    filter: DanmakuFilterConfig,
    onStyleChange: (DanmakuStyleConfig) -> Unit,
    onFilterChange: (DanmakuFilterConfig) -> Unit,
    onTextEditingChange: (Boolean) -> Unit = {},
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    initialTab: DanmakuControlTab = DanmakuControlTab.STYLE,
    subtitle: String? = null,
    useDarkTheme: Boolean? = null,
) {
    if (!expanded) return

    val positionProvider = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val margin = 10
                val rawX = anchorBounds.right - popupContentSize.width
                val x = rawX.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                val aboveY = anchorBounds.top - popupContentSize.height - 8
                val belowY = anchorBounds.bottom + 8
                val y = if (aboveY >= margin) {
                    aboveY
                } else {
                    belowY.coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin))
                }
                return IntOffset(x, y)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        DanmakuControlPanel(
            style = style,
            filter = filter,
            onStyleChange = onStyleChange,
            onFilterChange = onFilterChange,
            onClose = onDismissRequest,
            onTextEditingChange = onTextEditingChange,
            onStartChatAdjust = onStartChatAdjust?.let { start ->
                {
                    onDismissRequest()
                    start()
                }
            },
            onStartSuperChatAdjust = onStartSuperChatAdjust?.let { start ->
                {
                    onDismissRequest()
                    start()
                }
            },
            initialTab = initialTab,
            maxHeight = 528.dp,
            subtitle = subtitle,
            useDarkTheme = useDarkTheme,
        )
    }
}

/**
 * 弹幕样式 + 过滤完整配置面板（独立可测、可直接嵌入浮层或抽屉）。
 *
 * - **样式**：字号大小、透明度、显示区域（1/4 / 半屏 / 3/4 / 满屏）、滚动速度、常规弹幕开关、SC 醒目留言开关；
 * - **过滤**：关键词、正则（实时标红无效/高危规则）、屏蔽用户/UID、重复弹幕合并 + 窗口秒数、纯表情/纯符号屏蔽、
 *   字数范围（最小/最大）、每秒密度上限（SC 醒目留言豁免）。
 */
@Composable
fun DanmakuControlPanel(
    style: DanmakuStyleConfig,
    filter: DanmakuFilterConfig,
    onStyleChange: (DanmakuStyleConfig) -> Unit,
    onFilterChange: (DanmakuFilterConfig) -> Unit,
    onClose: (() -> Unit)? = null,
    onTextEditingChange: (Boolean) -> Unit = {},
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    initialTab: DanmakuControlTab = DanmakuControlTab.STYLE,
    maxHeight: androidx.compose.ui.unit.Dp = 560.dp,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    useDarkTheme: Boolean? = null,
) {
    val cleanStyle = remember(style) { style.sanitized() }
    val cleanFilter = remember(filter) { filter.sanitized() }
    var activeTab by remember { mutableStateOf(initialTab) }
    val activeFilterRules = remember(cleanFilter) { activeDanmakuFilterCount(cleanFilter) }
    val scrollState = rememberScrollState()
    val isDark = useDarkTheme ?: EditorColors.isDark
    val panelShape = EditorDimens.RadiusOverlay

    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)
    DisposableEffect(Unit) {
        onDispose { currentOnTextEditingChange(false) }
    }

    CompositionLocalProvider(
        LocalAppColors provides if (isDark) DarkAppColors else LightAppColors,
        LocalEditorColors provides if (isDark) DarkEditorPalette else LightEditorPalette,
    ) {
        Column(
            modifier = modifier
                .width(348.dp)
                .heightIn(max = maxHeight)
                .shadow(
                    elevation = if (isDark) 20.dp else 12.dp,
                    shape = panelShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.10f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.48f else 0.16f),
                )
                .clip(panelShape)
                .background(EditorColors.OverlaySurface)
                .border(0.8.dp, EditorColors.Divider, panelShape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ── 顶栏：标题 + 关闭按钮 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = tr("弹幕样式与过滤"),
                        color = EditorColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = subtitle ?: tr("与 1:1 预览及成片硬压制导出实时同步"),
                        color = EditorColors.TextTertiary,
                        fontSize = 11.5.sp,
                    )
                }
                if (onClose != null) {
                    AppTooltip(tr("关闭弹幕控制面板")) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(EditorDimens.RadiusControl)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button, onClick = onClose),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = tr("关闭"),
                                tint = EditorColors.TextSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }

        // ── 下划线 Tab 切换：样式 | 过滤 ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DanmakuControlTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val tabLabel = tr(tab.label)
                val label = if (tab == DanmakuControlTab.FILTER && activeFilterRules > 0) {
                    "$tabLabel ($activeFilterRules)"
                } else {
                    tabLabel
                }
                Column(
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Tab) { activeTab = tab },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = label,
                        color = if (selected) EditorColors.Accent else EditorColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        style = TabularNumberStyle,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(2.dp)
                            .background(if (selected) EditorColors.Accent else Color.Transparent),
                    )
                }
            }
        }

        HorizontalDivider(color = EditorColors.Divider, thickness = 1.dp)

        // ── 可滚动正文 ──
        Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopSmoothWheelScroll(scrollState)
                    .verticalScroll(scrollState)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (activeTab) {
                    DanmakuControlTab.STYLE -> DanmakuStyleSection(
                        style = cleanStyle,
                        onStyleChange = { onStyleChange(it.sanitized()) },
                        onStartChatAdjust = onStartChatAdjust,
                        onStartSuperChatAdjust = onStartSuperChatAdjust,
                    )
                    DanmakuControlTab.FILTER -> DanmakuFilterSection(
                        filter = cleanFilter,
                        onFilterChange = { onFilterChange(it.sanitized()) },
                        onTextEditingChange = currentOnTextEditingChange,
                    )
                }
            }
            if (scrollState.maxValue > 0) {
                AppVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DanmakuStyleSection(
    style: DanmakuStyleConfig,
    onStyleChange: (DanmakuStyleConfig) -> Unit,
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
) {
    val language = LocalAppLanguage.current
    val clean = style.sanitized()
    val isChatMode = clean.displayMode == DanmakuDisplayMode.CHAT_STREAM

    // 0. 弹幕形式
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("弹幕形式"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (isChatMode) tr("右侧聊天流") else tr("传统滚动"),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            PopoverOptionChip(
                label = tr("传统滚动"),
                selected = !isChatMode,
                onClick = { onStyleChange(clean.copy(displayMode = DanmakuDisplayMode.SCROLLING)) },
                modifier = Modifier.weight(1f).testTag("editor-danmaku-mode-scrolling"),
            )
            PopoverOptionChip(
                label = tr("右侧聊天流"),
                selected = isChatMode,
                onClick = { onStyleChange(clean.copy(displayMode = DanmakuDisplayMode.CHAT_STREAM)) },
                modifier = Modifier.weight(1f).testTag("editor-danmaku-mode-chat_stream"),
            )
        }
        if (isChatMode) {
            var advancedChatExpanded by remember { mutableStateOf(false) }

            // 外观风格（3 选 1）与排版方式（2 选 1）
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DanmakuChatStyle.entries.forEach { option ->
                    PopoverOptionChip(
                        label = tr(option.label),
                        selected = clean.chatStyle == option,
                        onClick = { onStyleChange(clean.copy(chatStyle = option)) },
                        modifier = Modifier.weight(1f).testTag("editor-danmaku-chat-style-${option.id}"),
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DanmakuChatLayoutMode.entries.forEach { layout ->
                    PopoverOptionChip(
                        label = tr(layout.label),
                        selected = clean.chatLayout == layout,
                        onClick = { onStyleChange(clean.copy(chatLayout = layout)) },
                        modifier = Modifier.weight(1f).testTag("editor-danmaku-chat-layout-${layout.id}"),
                    )
                }
            }

            // 5 项显示元素紧凑开关
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                PopoverOptionChip(
                    label = tr("头像"),
                    selected = clean.chatShowAvatar,
                    onClick = { onStyleChange(clean.copy(chatShowAvatar = !clean.chatShowAvatar)) },
                    modifier = Modifier.testTag("editor-danmaku-chat-show-avatar"),
                )
                PopoverOptionChip(
                    label = tr("昵称"),
                    selected = clean.chatShowUser,
                    onClick = { onStyleChange(clean.copy(chatShowUser = !clean.chatShowUser)) },
                    modifier = Modifier.testTag("editor-danmaku-chat-show-user"),
                )
                PopoverOptionChip(
                    label = tr("勋章"),
                    selected = clean.chatShowMedal,
                    onClick = { onStyleChange(clean.copy(chatShowMedal = !clean.chatShowMedal)) },
                    modifier = Modifier.testTag("editor-danmaku-chat-show-medal"),
                )
                PopoverOptionChip(
                    label = tr("礼物"),
                    selected = clean.chatShowGifts,
                    onClick = { onStyleChange(clean.copy(chatShowGifts = !clean.chatShowGifts)) },
                    modifier = Modifier.testTag("editor-danmaku-chat-show-gifts"),
                )
                PopoverOptionChip(
                    label = tr("顶渐隐"),
                    selected = clean.chatFadeTop,
                    onClick = { onStyleChange(clean.copy(chatFadeTop = !clean.chatFadeTop)) },
                    modifier = Modifier.testTag("editor-danmaku-chat-fade-top"),
                )
            }

            // 出场动效（6 选 1）
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("出场动效"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(tr(clean.effectiveChatEnterAnim.label), color = EditorColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    DanmakuChatEnterAnim.entries.forEach { anim ->
                        PopoverOptionChip(
                            label = tr(anim.label),
                            selected = clean.effectiveChatEnterAnim == anim,
                            onClick = { onStyleChange(clean.withChatEnterAnim(anim)) },
                            modifier = Modifier.testTag("editor-danmaku-chat-anim-${anim.id}"),
                        )
                    }
                }
            }

            if (clean.chatStyle != DanmakuChatStyle.MINIMAL) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (clean.chatStyle == DanmakuChatStyle.PANEL) tr("面板深浅") else tr("气泡深浅"),
                            color = EditorColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${(clean.chatBgOpacity * 100f).roundToInt()}%",
                            color = EditorColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumberStyle,
                        )
                    }
                    DesktopSlider(
                        value = clean.chatBgOpacity,
                        onValueChange = { raw ->
                            val snapped = ((raw * 20f).roundToInt() / 20f)
                                .coerceIn(DanmakuStyleConfig.MIN_CHAT_BG_OPACITY, DanmakuStyleConfig.MAX_CHAT_BG_OPACITY)
                            onStyleChange(clean.copy(chatBgOpacity = snapped))
                        },
                        valueRange = DanmakuStyleConfig.MIN_CHAT_BG_OPACITY..DanmakuStyleConfig.MAX_CHAT_BG_OPACITY,
                        activeTrackColor = EditorColors.Accent,
                        inactiveTrackColor = EditorColors.Raised,
                        modifier = Modifier.fillMaxWidth().height(22.dp).testTag("editor-danmaku-chat-bg-opacity-slider"),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("列宽占比"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "${(clean.chatWidthRatio * 100f).roundToInt()}%",
                        color = EditorColors.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TabularNumberStyle,
                    )
                }
                DesktopSlider(
                    value = clean.chatWidthRatio,
                    onValueChange = { raw ->
                        val snapped = ((raw * 50f).roundToInt() / 50f)
                            .coerceIn(DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO, DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO)
                        onStyleChange(clean.copy(chatWidthRatio = snapped))
                    },
                    valueRange = DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO..DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO,
                    activeTrackColor = EditorColors.Accent,
                    inactiveTrackColor = EditorColors.Raised,
                    modifier = Modifier.fillMaxWidth().height(22.dp).testTag("editor-danmaku-chat-width-slider"),
                )
            }
            if (onStartChatAdjust != null || clean.hasCustomChatPosition) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onStartChatAdjust != null) {
                        PopoverOptionChip(
                            label = tr("拖拽画面调位置与大小"),
                            selected = true,
                            onClick = onStartChatAdjust,
                            modifier = Modifier.weight(1f).testTag("editor-danmaku-chat-adjust-btn"),
                        )
                    }
                    if (clean.hasCustomChatPosition) {
                        PopoverOptionChip(
                            label = tr("复位"),
                            selected = false,
                            onClick = { onStyleChange(clean.resetChatLayout()) },
                            modifier = Modifier.testTag("editor-danmaku-chat-reset-pos"),
                        )
                    }
                }
            }

            // 可折叠精细排版
            val spacingText = String.format(java.util.Locale.ROOT, "%.1fx", clean.chatLineSpacing)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(7.dp))
                    .background(EditorColors.Panel)
                    .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(7.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { advancedChatExpanded = !advancedChatExpanded }
                    .padding(horizontal = 9.dp, vertical = 6.dp)
                    .testTag("editor-danmaku-chat-fine-toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("精细排版"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = tr("圆角 {0} · 间距 {1} · {2}行 · {3}条", clean.chatCornerRadius.roundToInt(), spacingText, clean.chatMaxLines, clean.chatMaxItems),
                        color = EditorColors.TextSecondary,
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                    )
                }
                Text(
                    text = if (advancedChatExpanded) tr("收起 ▲") else tr("展开 ▼"),
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (advancedChatExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(EditorColors.Panel.copy(alpha = 0.65f))
                        .border(0.6.dp, EditorColors.Divider, RoundedCornerShape(7.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (clean.chatStyle != DanmakuChatStyle.MINIMAL) {
                        Text(tr("圆角大小"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf(0f to "直角", 6f to "微圆", 10f to "柔和", 16f to "胶囊").forEach { (r, label) ->
                                PopoverOptionChip(
                                    label = tr(label),
                                    selected = abs(clean.chatCornerRadius - r) < 1.5f,
                                    onClick = { onStyleChange(clean.copy(chatCornerRadius = r)) },
                                    modifier = Modifier.testTag("editor-danmaku-chat-corner-${r.roundToInt()}"),
                                )
                            }
                        }
                    }
                    Text(tr("消息间距"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(0.65f to "紧凑", 1.0f to "标准", 1.35f to "宽松").forEach { (sp, label) ->
                            PopoverOptionChip(
                                label = tr(label),
                                selected = abs(clean.chatLineSpacing - sp) < 0.10f,
                                onClick = { onStyleChange(clean.copy(chatLineSpacing = sp)) },
                            )
                        }
                    }
                    Text(tr("单条最多行数"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(1, 2, 3, 4, 5).forEach { lines ->
                            PopoverOptionChip(
                                label = tr("{0}行", lines),
                                selected = clean.chatMaxLines == lines,
                                onClick = { onStyleChange(clean.copy(chatMaxLines = lines)) },
                            )
                        }
                    }
                    Text(tr("同屏条数上限"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(12, 18, 24, 36, 48).forEach { count ->
                            PopoverOptionChip(
                                label = tr("{0}条", count),
                                selected = clean.chatMaxItems == count,
                                onClick = { onStyleChange(clean.copy(chatMaxItems = count)) },
                            )
                        }
                    }
                }
            }
        }
    }

    HorizontalDivider(color = EditorColors.Divider, thickness = 0.6.dp)

    // 1. 字号大小
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("字号大小"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = "${(style.fontScale * 100f).roundToInt()}%",
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                style = TabularNumberStyle,
            )
        }
        DesktopSlider(
            value = style.fontScale,
            onValueChange = { raw ->
                val snapped = ((raw * 20f).roundToInt() / 20f)
                    .coerceIn(DanmakuStyleConfig.MIN_FONT_SCALE, DanmakuStyleConfig.MAX_FONT_SCALE)
                onStyleChange(style.copy(fontScale = snapped))
            },
            valueRange = DanmakuStyleConfig.MIN_FONT_SCALE..DanmakuStyleConfig.MAX_FONT_SCALE,
            activeTrackColor = EditorColors.Accent,
            inactiveTrackColor = EditorColors.Raised,
            modifier = Modifier.fillMaxWidth().height(22.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            FONT_SCALE_PRESETS.forEach { (preset, label) ->
                PopoverOptionChip(
                    label = label,
                    selected = abs(style.fontScale - preset) < 0.03f,
                    onClick = { onStyleChange(style.copy(fontScale = preset)) },
                )
            }
        }
    }

    // 2. 透明度
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("不透明度"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = "${(style.opacity * 100f).roundToInt()}%",
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                style = TabularNumberStyle,
            )
        }
        DesktopSlider(
            value = style.opacity,
            onValueChange = { raw ->
                val snapped = ((raw * 20f).roundToInt() / 20f)
                    .coerceIn(DanmakuStyleConfig.MIN_OPACITY, DanmakuStyleConfig.MAX_OPACITY)
                onStyleChange(style.copy(opacity = snapped))
            },
            valueRange = DanmakuStyleConfig.MIN_OPACITY..DanmakuStyleConfig.MAX_OPACITY,
            activeTrackColor = EditorColors.Accent,
            inactiveTrackColor = EditorColors.Raised,
            modifier = Modifier.fillMaxWidth().height(22.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            OPACITY_PRESETS.forEach { (preset, label) ->
                PopoverOptionChip(
                    label = label,
                    selected = abs(style.opacity - preset) < 0.03f,
                    onClick = { onStyleChange(style.copy(opacity = preset)) },
                )
            }
        }
    }

    // 3. 显示区域 / 聊天流高度
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isChatMode) tr("聊天流高度") else tr("显示区域"),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "${(style.areaRatio * 100f).roundToInt()}%",
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            AREA_RATIO_OPTIONS.forEach { (ratio, label) ->
                val selected = abs(style.areaRatio - ratio) < 0.06f
                PopoverOptionChip(
                    label = if (label == "半屏" || label == "满屏") tr(label) else label,
                    selected = selected,
                    onClick = { onStyleChange(style.copy(areaRatio = ratio)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 4. 滚动速度 / 上推节奏
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val travelSec = DanmakuLayout.travelMillisFor(style.speedFactor) / 1000.0
        val chatStaySec = (DanmakuChatLayout.BASE_WINDOW_MILLIS / clean.speedFactor.toDouble())
            .coerceIn(8_000.0, 45_000.0) / 1000.0
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isChatMode) tr("上推节奏") else tr("滚动速度"),
                color = EditorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = if (isChatMode) {
                    tr("{0} · 停留 {1}", String.format(Locale.US, "%.2fx", clean.speedFactor), String.format(Locale.US, "%.0fs", chatStaySec))
                } else {
                    "${String.format(Locale.US, "%.2fx", style.speedFactor)} · ${String.format(Locale.US, "%.1fs", travelSec)}"
                },
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
        }
        DesktopSlider(
            value = style.speedFactor,
            onValueChange = { raw ->
                val snapped = ((raw * 20f).roundToInt() / 20f)
                    .coerceIn(DanmakuStyleConfig.MIN_SPEED_FACTOR, DanmakuStyleConfig.MAX_SPEED_FACTOR)
                onStyleChange(style.copy(speedFactor = snapped))
            },
            valueRange = DanmakuStyleConfig.MIN_SPEED_FACTOR..DanmakuStyleConfig.MAX_SPEED_FACTOR,
            activeTrackColor = EditorColors.Accent,
            inactiveTrackColor = EditorColors.Raised,
            modifier = Modifier.fillMaxWidth().height(22.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SPEED_PRESETS.forEach { (preset, label) ->
                PopoverOptionChip(
                    label = label,
                    selected = abs(style.speedFactor - preset) < 0.03f,
                    onClick = { onStyleChange(style.copy(speedFactor = preset)) },
                )
            }
        }
    }

    // 5. 弹幕时间偏移（提前 / 延后）
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("弹幕时间偏移"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = formatDanmakuOffsetLabel(style.offsetMillis, language),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
        }
        DesktopSlider(
            value = style.offsetMillis.toFloat().coerceIn(-30_000f, 30_000f),
            onValueChange = { raw ->
                val snapped = ((raw / 500f).roundToInt() * 500L)
                    .coerceIn(DanmakuStyleConfig.MIN_OFFSET_MILLIS, DanmakuStyleConfig.MAX_OFFSET_MILLIS)
                onStyleChange(style.copy(offsetMillis = snapped))
            },
            valueRange = -30_000f..30_000f,
            activeTrackColor = EditorColors.Accent,
            inactiveTrackColor = EditorColors.Raised,
            modifier = Modifier.fillMaxWidth().height(22.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("← 提前（往前）"),
                fontFamily = DesktopFontFamily,
                color = EditorColors.TextSecondary,
                fontSize = 12.sp,
            )
            Text(
                text = tr("延后（往后）→"),
                fontFamily = DesktopFontFamily,
                color = EditorColors.TextSecondary,
                fontSize = 12.sp,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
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
                PopoverOptionChip(
                    label = if (isReset) tr("归零") else label,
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
                )
            }
        }
    }

    HorizontalDivider(color = EditorColors.Divider, thickness = 0.6.dp)

    // 5. 常规弹幕 & SC 开关
    PopoverSwitchRow(
        title = if (isChatMode) tr("常规聊天与礼物弹幕") else tr("常规滚动弹幕"),
        subtitle = if (isChatMode) tr("控制普通聊天、礼物与舰长在右侧聊天流中的显示") else tr("控制普通聊天、礼物与舰长滚动弹幕显示"),
        checked = style.showNormal,
        onCheckedChange = { onStyleChange(style.copy(showNormal = it)) },
    )
    PopoverSwitchRow(
        title = tr("SC 醒目留言"),
        subtitle = tr("开启后可调独立大小与贴边位置，与成片硬压制同比例"),
        checked = style.showSuperChat,
        onCheckedChange = { onStyleChange(style.copy(showSuperChat = it)) },
    )
    if (style.showSuperChat) {
        val scScale = style.effectiveSuperChatScale
        val scScalePct = (scScale * 100f).roundToInt()
        val scScaleReadout = if (style.hasCustomSuperChatScale) {
            tr("{0}% · 独立", scScalePct)
        } else {
            tr("{0}% · 跟随弹幕", scScalePct)
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("SC 大小"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = scScaleReadout,
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TabularNumberStyle,
                )
            }
            DesktopSlider(
                value = scScale,
                onValueChange = { raw ->
                    val snapped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_SC_SCALE, DanmakuStyleConfig.MAX_SC_SCALE)
                    onStyleChange(style.copy(superChatScale = snapped))
                },
                valueRange = DanmakuStyleConfig.MIN_SC_SCALE..DanmakuStyleConfig.MAX_SC_SCALE,
                activeTrackColor = EditorColors.Accent,
                inactiveTrackColor = EditorColors.Raised,
                modifier = Modifier.fillMaxWidth().height(22.dp).testTag("editor-sc-scale-slider"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(0.75f to "75%", 1.0f to "100%", 1.25f to "125%", 1.5f to "150%").forEach { (preset, label) ->
                    PopoverOptionChip(
                        label = label,
                        selected = style.hasCustomSuperChatScale && abs(scScale - preset) < 0.025f,
                        onClick = { onStyleChange(style.copy(superChatScale = preset)) },
                        modifier = Modifier.testTag("editor-sc-scale-preset-$label"),
                    )
                }
                if (style.hasCustomSuperChatScale) {
                    PopoverOptionChip(
                        label = tr("跟随弹幕"),
                        selected = false,
                        onClick = { onStyleChange(style.copy(superChatScale = null)) },
                        modifier = Modifier.testTag("editor-sc-scale-follow"),
                    )
                }
            }
        }

        val activeScCorner = style.matchedSuperChatCorner()
        val scPosReadout = activeScCorner?.let { I18nCatalog.tr(language, it.label) }
            ?: if (style.hasCustomSuperChatPosition) tr("自定义") else tr("默认左下")
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("SC 位置"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = scPosReadout,
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SuperChatCornerPreset.entries.forEach { corner ->
                    PopoverOptionChip(
                        label = I18nCatalog.tr(language, corner.label),
                        selected = activeScCorner == corner,
                        onClick = { onStyleChange(style.withSuperChatCorner(corner)) },
                        modifier = Modifier.testTag("editor-sc-corner-${corner.id}"),
                    )
                }
            }
            if (onStartSuperChatAdjust != null || style.hasCustomSuperChatLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onStartSuperChatAdjust != null) {
                        PopoverOptionChip(
                            label = tr("拖拽画面调大小与位置"),
                            selected = true,
                            onClick = onStartSuperChatAdjust,
                            modifier = Modifier.weight(1f).testTag("editor-sc-adjust-btn"),
                        )
                    }
                    if (style.hasCustomSuperChatLayout) {
                        PopoverOptionChip(
                            label = tr("复位 SC"),
                            selected = false,
                            onClick = { onStyleChange(style.resetSuperChatLayout()) },
                            modifier = Modifier.testTag("editor-sc-reset-pos"),
                        )
                    }
                }
            }
        }
    }

    PopoverFlatButton(
        onClick = { onStyleChange(DanmakuStyleConfig()) },
        icon = Icons.Default.Refresh,
        label = tr("恢复默认样式"),
        modifier = Modifier.fillMaxWidth().height(30.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DanmakuFilterSection(
    filter: DanmakuFilterConfig,
    onFilterChange: (DanmakuFilterConfig) -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
) {
    var keywordsText by remember(filter.blockedKeywords) {
        mutableStateOf(filter.blockedKeywords.joinToString("\n"))
    }
    var regexText by remember(filter.blockedRegexes) {
        mutableStateOf(filter.blockedRegexes.joinToString("\n"))
    }
    var usersText by remember(filter.blockedUsers) {
        mutableStateOf(filter.blockedUsers.joinToString("\n"))
    }
    var minLenText by remember(filter.minTextLength) {
        mutableStateOf(if (filter.minTextLength > 0) filter.minTextLength.toString() else "")
    }
    var maxLenText by remember(filter.maxTextLength) {
        mutableStateOf(if (filter.maxTextLength > 0) filter.maxTextLength.toString() else "")
    }
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)
    var activeFilterFields by remember { mutableStateOf<Set<String>>(emptySet()) }
    fun markFilterField(id: String, editing: Boolean) {
        val next = if (editing) activeFilterFields + id else activeFilterFields - id
        if (next != activeFilterFields) {
            activeFilterFields = next
            currentOnTextEditingChange(next.isNotEmpty())
        }
    }
    DisposableEffect(Unit) {
        onDispose { currentOnTextEditingChange(false) }
    }

    val parsedRegexes = remember(regexText) { DanmakuFilter.parseRegexes(regexText) }
    val invalidRegexes = remember(parsedRegexes) { DanmakuFilter.findInvalidRegexes(parsedRegexes) }

    // 1. 关键词屏蔽
    PopoverRuleTextField(
        label = tr("关键词屏蔽"),
        hint = tr("每行或逗号分隔，不区分大小写"),
        value = keywordsText,
        onValueChange = { raw ->
            keywordsText = raw
            val parsed = DanmakuFilter.parseKeywords(raw)
            if (parsed != filter.blockedKeywords) {
                onFilterChange(filter.copy(blockedKeywords = parsed))
            }
        },
        onFocusChanged = { markFilterField("keywords", it) },
    )

    // 2. 正则屏蔽 + 实时无效/高危规则标红提醒
    PopoverRuleTextField(
        label = tr("正则屏蔽"),
        hint = tr("每行一条正则（支持 {m,n}），高危回溯规则将被安全忽略"),
        value = regexText,
        isError = invalidRegexes.isNotEmpty(),
        onValueChange = { raw ->
            regexText = raw
            val parsed = DanmakuFilter.parseRegexes(raw)
            if (parsed != filter.blockedRegexes) {
                onFilterChange(filter.copy(blockedRegexes = parsed))
            }
        },
        onFocusChanged = { markFilterField("regex", it) },
    )
    if (invalidRegexes.isNotEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(EditorDimens.RadiusControl)
                .background(EditorColors.Danger.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = EditorColors.Danger,
                modifier = Modifier.padding(top = 1.dp).size(12.dp),
            )
            Text(
                text = tr("无效或高危正则（已忽略）：{0}", invalidRegexes.joinToString(tr("、"))),
                color = EditorColors.Danger,
                fontSize = 12.sp,
                lineHeight = 14.sp,
            )
        }
    }

    // 3. 屏蔽用户 / UID
    PopoverRuleTextField(
        label = tr("屏蔽用户 / UID"),
        hint = tr("用户名或数字 UID，逗号或换行分隔"),
        value = usersText,
        onValueChange = { raw ->
            usersText = raw
            val parsed = DanmakuFilter.parseUsers(raw)
            if (parsed != filter.blockedUsers) {
                onFilterChange(filter.copy(blockedUsers = parsed))
            }
        },
        onFocusChanged = { markFilterField("users", it) },
    )

    HorizontalDivider(color = EditorColors.Divider, thickness = 0.6.dp)

    // 4. 重复弹幕合并 + 窗口秒数
    PopoverSwitchRow(
        title = tr("合并重复弹幕"),
        subtitle = tr("时间窗内相同内容折叠显示为 (xN)"),
        checked = filter.collapseDuplicates,
        onCheckedChange = { onFilterChange(filter.copy(collapseDuplicates = it)) },
    )
    if (filter.collapseDuplicates) {
        val windowSec = filter.duplicateWindowMillis / 1000f
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("重复合并窗口"), color = EditorColors.TextSecondary, fontSize = 12.sp)
                EditableDuplicateWindowReadout(
                    millis = filter.duplicateWindowMillis,
                    onCommitMillis = { nextMs ->
                        if (nextMs != filter.duplicateWindowMillis) {
                            onFilterChange(filter.copy(duplicateWindowMillis = nextMs))
                        }
                    },
                    onTextEditingChange = { markFilterField("dup-window", it) },
                )
            }
            DesktopSlider(
                value = windowSec.coerceIn(0.5f, 15f),
                onValueChange = { sec ->
                    val ms = ((sec * 2f).roundToInt() * 500L)
                        .coerceIn(DanmakuFilterConfig.MIN_DUPLICATE_WINDOW_MILLIS, DanmakuFilterConfig.MAX_DUPLICATE_WINDOW_MILLIS)
                    onFilterChange(filter.copy(duplicateWindowMillis = ms))
                },
                valueRange = 0.5f..15f,
                activeTrackColor = EditorColors.Accent,
                inactiveTrackColor = EditorColors.Raised,
                modifier = Modifier.fillMaxWidth().height(22.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DUPLICATE_WINDOW_PRESETS.forEach { (ms, label) ->
                    PopoverOptionChip(
                        label = label,
                        selected = filter.duplicateWindowMillis == ms,
                        onClick = { onFilterChange(filter.copy(duplicateWindowMillis = ms)) },
                    )
                }
            }
        }
    }

    // 5. 屏蔽纯表情 & 纯符号
    PopoverSwitchRow(
        title = tr("屏蔽纯表情弹幕"),
        subtitle = tr("过滤仅含表情图、[表情] 或 Emoji 的弹幕"),
        checked = filter.filterEmoteOnly,
        onCheckedChange = { onFilterChange(filter.copy(filterEmoteOnly = it)) },
    )
    PopoverSwitchRow(
        title = tr("屏蔽纯符号弹幕"),
        subtitle = tr("过滤 ???、... 等无有效文字的符号刷屏"),
        checked = filter.filterSymbolOnly,
        onCheckedChange = { onFilterChange(filter.copy(filterSymbolOnly = it)) },
    )

    // 6. 字数范围（最小 / 最大）
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("字数范围（0 或留空为不限）"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactNumberField(
                label = tr("最少"),
                value = minLenText,
                onValueChange = { raw ->
                    val digits = sanitizeDanmakuAsciiDigits(raw, 3)
                    minLenText = digits
                    val num = digits.toIntOrNull()?.coerceIn(0, DanmakuFilterConfig.MAX_TEXT_LENGTH_LIMIT) ?: 0
                    onFilterChange(filter.copy(minTextLength = num))
                },
                onFocusChanged = { markFilterField("min-len", it) },
                modifier = Modifier.weight(1f),
            )
            Text("—", color = EditorColors.TextSecondary, fontSize = 12.sp)
            CompactNumberField(
                label = tr("最多"),
                value = maxLenText,
                onValueChange = { raw ->
                    val digits = sanitizeDanmakuAsciiDigits(raw, 3)
                    maxLenText = digits
                    val num = digits.toIntOrNull()?.coerceIn(0, DanmakuFilterConfig.MAX_TEXT_LENGTH_LIMIT) ?: 0
                    onFilterChange(filter.copy(maxTextLength = num))
                },
                onFocusChanged = { markFilterField("max-len", it) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 7. 每秒密度上限（标注 SC 豁免）
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("每秒密度上限"), color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (filter.maxPerSecond <= 0) tr("不限") else tr("{0} 条/秒", filter.maxPerSecond),
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
        }
        Text(
            text = tr("高能刷屏时限制普通弹幕条数（SC 醒目留言豁免限流）"),
            color = EditorColors.TextSecondary,
            fontSize = 12.sp,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            DENSITY_LIMIT_PRESETS.forEach { (limit, label) ->
                PopoverOptionChip(
                    label = if (limit == 0) tr("不限") else label,
                    selected = filter.maxPerSecond == limit,
                    onClick = { onFilterChange(filter.copy(maxPerSecond = limit)) },
                )
            }
        }
    }

    PopoverFlatButton(
        onClick = { onFilterChange(DanmakuFilterConfig()) },
        icon = Icons.Default.Refresh,
        label = tr("重置过滤规则"),
        modifier = Modifier.fillMaxWidth().height(30.dp),
    )
}

@Composable
private fun PopoverFlatButton(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        modifier = modifier
            .clip(EditorDimens.RadiusControl)
            .background(if (hovered) EditorColors.Hover else EditorColors.Raised)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = EditorColors.TextSecondary, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PopoverOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = EditorDimens.RadiusControl
    val bg = when {
        selected -> EditorColors.AccentSoft
        hovered -> EditorColors.Hover
        else -> EditorColors.Raised
    }
    val ink = if (selected) EditorColors.Accent else EditorColors.TextPrimary
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun PopoverSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchModifier: Modifier = Modifier,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                color = EditorColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DesktopSwitch(checked = checked, onCheckedChange = onCheckedChange, modifier = switchModifier)
    }
}

@Composable
private fun PopoverRuleTextField(
    label: String,
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    isError: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    DisposableEffect(Unit) {
        onDispose { currentOnFocusChanged(false) }
    }
    val shape = RoundedCornerShape(8.dp)
    val borderColor = when {
        isError -> EditorColors.Danger
        focused -> EditorColors.Accent
        else -> EditorColors.Divider
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = EditorColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = TextStyle(
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(if (isError) EditorColors.Danger else EditorColors.Accent),
            maxLines = 3,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { state ->
                    focused = state.isFocused
                    currentOnFocusChanged(state.isFocused)
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 34.dp, max = 54.dp)
                        .clip(shape)
                        .background(EditorColors.InputBackground)
                        .border(if (focused || isError) 1.1.dp else 0.7.dp, borderColor, shape)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = hint,
                            color = EditorColors.TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun EditableDuplicateWindowReadout(
    millis: Long,
    onCommitMillis: (Long) -> Unit,
    onTextEditingChange: (Boolean) -> Unit,
) {
    val displayText = formatDanmakuDuplicateWindowSec(millis)
    val initialEditText = displayText.removeSuffix("s")
    var editing by remember { mutableStateOf(false) }
    var fieldValue by remember(initialEditText) {
        mutableStateOf(TextFieldValue(initialEditText, TextRange(0, initialEditText.length)))
    }
    var wasFocused by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    LaunchedEffect(editing) {
        if (editing) {
            wasFocused = false
            cancelled = false
            fieldValue = TextFieldValue(initialEditText, TextRange(0, initialEditText.length))
            runCatching { focusRequester.requestFocus() }
        }
    }

    fun commit() {
        if (!editing) return
        val raw = fieldValue.text
        editing = false
        if (wasFocused) {
            wasFocused = false
            currentOnTextEditingChange(false)
        }
        if (!cancelled) {
            parseDanmakuDuplicateWindowMillis(raw)?.let(onCommitMillis)
        }
    }

    fun cancel() {
        cancelled = true
        editing = false
        if (wasFocused) {
            wasFocused = false
            currentOnTextEditingChange(false)
        }
    }

    if (editing) {
        DisposableEffect(Unit) {
            onDispose {
                if (wasFocused) {
                    wasFocused = false
                    currentOnTextEditingChange(false)
                }
            }
        }
        val shape = RoundedCornerShape(6.dp)
        Row(
            modifier = Modifier
                .height(22.dp)
                .clip(shape)
                .background(EditorColors.InputBackground)
                .border(1.dp, EditorColors.Accent, shape)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicTextField(
                value = fieldValue,
                onValueChange = { next ->
                    val cleaned = sanitizeDanmakuDecimalSeconds(next.text).take(5)
                    val start = next.selection.start.coerceIn(0, cleaned.length)
                    val end = next.selection.end.coerceIn(0, cleaned.length)
                    fieldValue = next.copy(text = cleaned, selection = TextRange(start, end))
                },
                singleLine = true,
                textStyle = TabularNumberStyle.copy(
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = EditorColors.TextPrimary,
                    textAlign = TextAlign.End,
                ),
                cursorBrush = SolidColor(EditorColors.Accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier
                    .width(40.dp)
                    .focusRequester(focusRequester)
                    .testTag("danmaku-dup-window-input")
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            wasFocused = true
                            currentOnTextEditingChange(true)
                        } else if (wasFocused) {
                            wasFocused = false
                            currentOnTextEditingChange(false)
                            if (editing) {
                                commit()
                            }
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                commit()
                                true
                            }
                            Key.Escape -> {
                                cancel()
                                true
                            }
                            else -> false
                        }
                    },
            )
            Text(
                text = "s",
                color = EditorColors.TextSecondary,
                fontSize = 12.sp,
                style = TabularNumberStyle,
            )
        }
    } else {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val shape = RoundedCornerShape(6.dp)
        Box(
            modifier = Modifier
                .clip(shape)
                .background(if (hovered) EditorColors.AccentSoft else EditorColors.Raised.copy(alpha = 0.7f))
                .border(
                    width = 0.7.dp,
                    color = if (hovered) EditorColors.Accent.copy(alpha = 0.6f) else EditorColors.Divider,
                    shape = shape,
                )
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = { editing = true },
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .testTag("danmaku-dup-window-readout"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = displayText,
                color = EditorColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularNumberStyle,
            )
        }
    }
}

@Composable
private fun CompactNumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    DisposableEffect(Unit) {
        onDispose { currentOnFocusChanged(false) }
    }
    val shape = RoundedCornerShape(7.dp)
    Row(
        modifier = modifier
            .height(28.dp)
            .clip(shape)
            .background(EditorColors.InputBackground)
            .border(if (focused) 1.dp else 0.7.dp, if (focused) EditorColors.Accent else EditorColors.Divider, shape)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = EditorColors.TextSecondary, fontSize = 12.sp)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TabularNumberStyle.copy(fontSize = 12.sp, color = EditorColors.TextPrimary),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { state ->
                    focused = state.isFocused
                    currentOnFocusChanged(state.isFocused)
                },
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(tr("不限"), color = EditorColors.TextSecondary.copy(alpha = 0.85f), fontSize = 12.sp)
                    }
                    inner()
                }
            },
        )
    }
}
