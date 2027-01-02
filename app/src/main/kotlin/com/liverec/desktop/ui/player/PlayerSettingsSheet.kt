package com.liverec.desktop.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.dockPointerTrack
import com.liverec.desktop.ui.components.resolveSegmentedIndex
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.data.SuperChatCornerPreset
import com.liverec.desktop.data.formatDanmakuOffsetLabel
import com.liverec.desktop.player.DANMAKU_AREA_PRESETS
import com.liverec.desktop.player.DANMAKU_DUPLICATE_WINDOW_PRESETS_MS
import com.liverec.desktop.player.DANMAKU_FONT_SCALE_PRESETS
import com.liverec.desktop.player.DANMAKU_MAX_PER_SECOND_PRESETS
import com.liverec.desktop.player.DANMAKU_OPACITY_PRESETS
import com.liverec.desktop.player.DANMAKU_SPEED_PRESETS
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
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.theme.LocalAppColors
import com.liverec.desktop.ui.theme.StatusColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlayerSettingsTab(val label: String) {
    DANMAKU("弹幕样式"),
    FILTER("弹幕过滤"),
    SUBTITLE("字幕调整"),
}

/**
 * 播放器右侧停靠侧边栏专属高对比调色板（隔离于剪辑工作台通用 EditorColors，
 * 避免侧栏底色与卡片底色撞色、暗灰次级文字发虚或受外部浅色主题泄漏影响）。
 */
@Immutable
private data class SidebarPalette(
    val sidebarBg: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val tabTrackBg: Color,
    val chipBg: Color,
    val chipBorder: Color,
    val chipText: Color,
    val chipSelectedBg: Color,
    val chipSelectedBorder: Color,
    val accent: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val sectionTitle: Color,
    val textSecondary: Color,
    val inputBg: Color,
    val inputBorder: Color,
    val placeholder: Color,
    val sliderInactive: Color,
    val danger: Color,
)

@Composable
private fun currentSidebarPalette(): SidebarPalette {
    val isDark = EditorColors.isDark
    val editorAccent = EditorColors.Accent
    val editorAccentSoft = EditorColors.AccentSoft
    val onAccent = EditorColors.OnAccent
    val danger = EditorColors.Danger
    return remember(isDark, editorAccent, editorAccentSoft, onAccent, danger) {
        if (isDark) {
            SidebarPalette(
                sidebarBg = Color(0xFF0F1219),
                cardBg = Color(0xFF1A1F2B),
                cardBorder = Color(0xFF30394C),
                tabTrackBg = Color(0xFF141822),
                chipBg = Color(0xFF252C3C),
                chipBorder = Color(0xFF3B455C),
                chipText = Color(0xFFF2F5FB),
                chipSelectedBg = Color(0xFF153825),
                chipSelectedBorder = Color(0xFF3FD97A).copy(alpha = 0.72f),
                accent = Color(0xFF56E38B),
                onAccent = onAccent,
                textPrimary = Color(0xFFF7F9FC),
                sectionTitle = Color(0xFFE7EDF6),
                textSecondary = Color(0xFFC2CAD8),
                inputBg = Color(0xFF121621),
                inputBorder = Color(0xFF364056),
                placeholder = Color(0xFF939EB2),
                sliderInactive = Color(0xFF2E3648),
                danger = danger,
            )
        } else {
            SidebarPalette(
                sidebarBg = Color(0xFFF1F4F9),
                cardBg = Color(0xFFFFFFFF),
                cardBorder = Color(0xFFC9D2E0),
                tabTrackBg = Color(0xFFE6EBF3),
                chipBg = Color(0xFFEBF0F7),
                chipBorder = Color(0xFFC4CEDE),
                chipText = Color(0xFF141A24),
                chipSelectedBg = editorAccentSoft,
                chipSelectedBorder = editorAccent.copy(alpha = 0.55f),
                accent = editorAccent,
                onAccent = onAccent,
                textPrimary = Color(0xFF111620),
                sectionTitle = Color(0xFF1D2636),
                textSecondary = Color(0xFF475266),
                inputBg = Color(0xFFF7F9FC),
                inputBorder = Color(0xFFBFCADB),
                placeholder = Color(0xFF616D82),
                sliderInactive = Color(0xFFD7DFEB),
                danger = danger,
            )
        }
    }
}

/**
 * 播放器右侧停靠调整侧边栏（弹幕样式 + 弹幕过滤 + 字幕调整）。
 *
 * 位于播放器外层 `Row` 右侧独立停靠，打开时左侧视频等比完整展示、绝不遮挡画面或右侧聊天流。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerAdjustSidebar(
    danmakuOn: Boolean,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    onDanmakuOn: (Boolean) -> Unit = {},
    onDanmakuStyleChange: (DanmakuStyleConfig) -> Unit = {},
    onDanmakuFilterChange: (DanmakuFilterConfig) -> Unit = {},
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    chatAdjusting: Boolean = false,
    superChatAdjusting: Boolean = false,
    giftBannersOn: Boolean = true,
    onGiftBannersOn: (Boolean) -> Unit = {},
    hasGiftBanners: Boolean = false,
    superChatOn: Boolean = true,
    onSuperChatOn: (Boolean) -> Unit = {},
    hasSuperChat: Boolean = false,
    filteredDanmakuCount: Int = 0,
    rawDanmakuCount: Int = 0,
    allowSubtitleTools: Boolean = false,
    subtitleEnabled: Boolean = false,
    onSubtitleEnabled: (Boolean) -> Unit = {},
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    onSaveSubtitleStyle: (() -> Unit)? = null,
    onResetSubtitleDraft: (() -> Unit)? = null,
    subtitleDirty: Boolean = false,
    onOpenSubtitleManager: (() -> Unit)? = null,
    activeTab: PlayerSettingsTab = PlayerSettingsTab.DANMAKU,
    onActiveTabChange: (PlayerSettingsTab) -> Unit = {},
    onDismiss: () -> Unit,
    onTextEditingChange: (Boolean) -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
    filterScrollState: ScrollState = rememberScrollState(),
    modifier: Modifier = Modifier,
) {
    val availableTabs = remember(allowSubtitleTools) {
        if (allowSubtitleTools) {
            listOf(PlayerSettingsTab.DANMAKU, PlayerSettingsTab.FILTER, PlayerSettingsTab.SUBTITLE)
        } else {
            listOf(PlayerSettingsTab.DANMAKU, PlayerSettingsTab.FILTER)
        }
    }
    var localTab by remember(activeTab, availableTabs) {
        mutableStateOf(if (activeTab in availableTabs) activeTab else availableTabs.first())
    }
    LaunchedEffect(activeTab, availableTabs) {
        val next = if (activeTab in availableTabs) activeTab else availableTabs.first()
        if (localTab != next) localTab = next
    }
    val subtitleScrollState = rememberScrollState()
    val safeStyle = remember(danmakuStyle) { danmakuStyle.sanitized() }
    val safeFilter = remember(danmakuFilter) { danmakuFilter.sanitized() }
    val activeFilterCount = remember(safeFilter) { countActiveDanmakuFilters(safeFilter) }
    var focusedFields by remember { mutableStateOf(emptySet<String>()) }
    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)

    fun setFieldFocused(fieldKey: String, focused: Boolean) {
        val next = if (focused) focusedFields + fieldKey else focusedFields - fieldKey
        if (next != focusedFields) {
            focusedFields = next
            currentOnTextEditingChange(next.isNotEmpty())
        }
    }

    LaunchedEffect(localTab) {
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

    val isDark = EditorColors.isDark
    val palette = currentSidebarPalette()

    CompositionLocalProvider(
        LocalAppColors provides if (isDark) DarkAppColors else LightAppColors,
        LocalContentColor provides palette.textPrimary,
    ) {
        Row(
            modifier = modifier
                .width(368.dp)
                .fillMaxHeight()
                .background(palette.sidebarBg)
                .pointerInput(Unit) { detectTapGestures { /* 阻止穿透而不合并内部语义 */ } }
                .testTag("player-adjust-sidebar"),
        ) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(palette.cardBorder),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (allowSubtitleTools) tr("弹幕与字幕") else tr("弹幕调整"),
                        fontFamily = DesktopFontFamily,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeShape = RoundedCornerShape(6.dp)
                    Text(
                        text = tr("收起"),
                        fontFamily = DesktopFontFamily,
                        color = palette.accent,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .desktopFluidScale(closeInteraction, hoverScale = 1.07f, pressScale = 0.94f)
                            .clip(closeShape)
                            .cursorRevealGlass(
                                shape = closeShape,
                                isDarkOverride = true,
                                tintColor = palette.accent,
                                fillPeakAlpha = 0.15f,
                                borderPeakAlpha = 0.48f,
                                minRadiusDp = 32.dp,
                                maxRadiusDp = 52.dp,
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = closeInteraction, indication = null) { onDismiss() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("player-sidebar-close"),
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                DockScope(preset = DockPreset.TabStrip) { tabDock ->
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.tabTrackBg)
                            .border(0.8.dp, palette.cardBorder, RoundedCornerShape(10.dp))
                            .padding(3.dp)
                            .dockPointerTrack(tabDock),
                    ) {
                        val gap = 4.dp
                        val count = availableTabs.size.coerceAtLeast(1)
                        val slotWidth = ((maxWidth - gap * (count - 1)) / count).coerceAtLeast(0.dp)
                        val selectedIndex = resolveSegmentedIndex(availableTabs.size, availableTabs.indexOf(localTab))
                        val indicatorOffsetState = animateDpAsState(
                            targetValue = (slotWidth + gap) * selectedIndex,
                            animationSpec = AppMotion.ControlSpring,
                            label = "player_settings_tab_indicator",
                        )
                        val tabPillShape = RoundedCornerShape(7.dp)
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(indicatorOffsetState.value.roundToPx(), 0) }
                                .width(slotWidth)
                                .height(34.dp)
                                .clip(tabPillShape)
                                .background(palette.chipSelectedBg)
                                .border(0.8.dp, palette.chipSelectedBorder, tabPillShape),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            availableTabs.forEach { tab ->
                                val selected = localTab == tab
                                val interaction = remember(tab) { MutableInteractionSource() }
                                val hovered by interaction.collectIsHoveredAsState()
                                val localizedTab = tr(tab.label)
                                val tabText = if (tab == PlayerSettingsTab.FILTER && activeFilterCount > 0) {
                                    "$localizedTab·$activeFilterCount"
                                } else {
                                    localizedTab
                                }
                                val ink by animateColorAsState(
                                    targetValue = when {
                                        selected -> palette.accent
                                        hovered -> palette.textPrimary
                                        else -> palette.textSecondary
                                    },
                                    animationSpec = AppMotion.quickTween(),
                                    label = "player_settings_tab_ink_${tab.name}",
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .desktopFluidScale(
                                            interaction,
                                            hoverScale = 1.04f,
                                            pressScale = 0.96f,
                                            liftDp = 0.dp,
                                            dockScaleCap = 1.055f,
                                        )
                                        .clip(tabPillShape)
                                        .cursorRevealGlass(
                                            shape = tabPillShape,
                                            enabled = !selected,
                                            tintColor = palette.accent,
                                            fillPeakAlpha = 0.11f,
                                            borderPeakAlpha = 0.48f,
                                            minRadiusDp = 42.dp,
                                            maxRadiusDp = 72.dp,
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = interaction, indication = null) {
                                            localTab = tab
                                            onActiveTabChange(tab)
                                        }
                                        .testTag("player-settings-tab-${tab.name}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = tabText,
                                        style = TabularNumberStyle.copy(fontFamily = DesktopFontFamily),
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = ink,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                AnimatedContent(
                    targetState = localTab,
                    transitionSpec = {
                        AppMotion.tabFadeSpec(
                            direction = targetState.ordinal.compareTo(initialState.ordinal),
                        )
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    label = "player_settings_tab_body",
                ) { activeTab ->
                val activeScroll = when (activeTab) {
                    PlayerSettingsTab.DANMAKU -> scrollState
                    PlayerSettingsTab.FILTER -> filterScrollState
                    PlayerSettingsTab.SUBTITLE -> subtitleScrollState
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(activeScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (activeTab) {
                        PlayerSettingsTab.DANMAKU -> {
                            PlayerDanmakuStyleBody(
                                danmakuOn = danmakuOn,
                                style = safeStyle,
                                filteredCount = filteredDanmakuCount,
                                rawCount = rawDanmakuCount,
                                giftBannersOn = giftBannersOn,
                                onGiftBannersOn = onGiftBannersOn,
                                hasGiftBanners = hasGiftBanners,
                                superChatOn = superChatOn,
                                onSuperChatOn = onSuperChatOn,
                                hasSuperChat = hasSuperChat,
                                onDanmakuOn = onDanmakuOn,
                                onStyleChange = { onDanmakuStyleChange(it.sanitized()) },
                                onStartChatAdjust = onStartChatAdjust,
                                onStartSuperChatAdjust = onStartSuperChatAdjust,
                                chatAdjusting = chatAdjusting,
                                superChatAdjusting = superChatAdjusting,
                            )
                        }

                        PlayerSettingsTab.FILTER -> {
                            PlayerDanmakuFilterBody(
                                filter = safeFilter,
                                activeFilterCount = activeFilterCount,
                                filteredCount = filteredDanmakuCount,
                                rawCount = rawDanmakuCount,
                                onFilterChange = { onDanmakuFilterChange(it.sanitized()) },
                                onFieldFocusChange = ::setFieldFocused,
                            )
                        }

                        PlayerSettingsTab.SUBTITLE -> {
                            PlayerSubtitleSettingsBody(
                                subtitleEnabled = subtitleEnabled,
                                onSubtitleEnabled = onSubtitleEnabled,
                                style = subtitleStyle,
                                onStyleChange = onSubtitleStyleChange,
                                onSave = onSaveSubtitleStyle,
                                onResetDraft = onResetSubtitleDraft,
                                dirty = subtitleDirty,
                                onOpenSubtitleManager = onOpenSubtitleManager,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
                }
            }
        }
    }
}

@Composable
private fun SidebarSectionCard(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val palette = currentSidebarPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardBg)
            .border(0.8.dp, palette.cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 11.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontFamily = DesktopFontFamily,
                color = palette.sectionTitle,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    fontFamily = DesktopFontFamily,
                    color = palette.accent,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onAction)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        content()
    }
}

@Composable
private fun PlayerSubtitleSettingsBody(
    subtitleEnabled: Boolean,
    onSubtitleEnabled: (Boolean) -> Unit,
    style: SubtitleStyleConfig,
    onStyleChange: (SubtitleStyleConfig) -> Unit,
    onSave: (() -> Unit)?,
    onResetDraft: (() -> Unit)?,
    dirty: Boolean,
    onOpenSubtitleManager: (() -> Unit)?,
) {
    val clean = style.sanitized()
    val palette = currentSidebarPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardBg)
            .border(0.8.dp, palette.cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = tr("显示字幕"),
                fontFamily = DesktopFontFamily,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
            Text(
                text = tr("可直接拖动左侧画面中的字幕框"),
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = palette.textSecondary,
            )
        }
        SheetSwitch(
            checked = subtitleEnabled,
            onCheckedChange = onSubtitleEnabled,
            modifier = Modifier.testTag("player-subtitle-master-switch"),
        )
    }

    if (dirty && (onSave != null || onResetDraft != null)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(palette.chipSelectedBg)
                .border(0.8.dp, palette.chipSelectedBorder, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("样式已修改"),
                fontFamily = DesktopFontFamily,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                color = palette.accent,
                modifier = Modifier.weight(1f),
            )
            if (onResetDraft != null) {
                DesktopSecondaryButton(
                    onClick = onResetDraft,
                    modifier = Modifier.height(32.dp).testTag("player-subtitle-revert-btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(tr("还原"), fontSize = 12.5.sp)
                }
            }
            if (onSave != null) {
                DesktopPrimaryButton(
                    onClick = onSave,
                    modifier = Modifier.height(32.dp).testTag("player-subtitle-save-btn"),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text(tr("保存"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    SidebarSectionCard(title = tr("位置与对齐")) {
        SubtitlePositionFields(
            style = clean,
            onChange = onStyleChange,
            useEditorPalette = true,
        )
    }

    SidebarSectionCard(title = tr("字体与外观")) {
        SubtitleAppearanceFields(
            style = clean,
            onChange = onStyleChange,
            useEditorPalette = true,
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DesktopSecondaryButton(
            onClick = { onStyleChange(SubtitleStyleConfig()) },
            modifier = Modifier.weight(1f).height(32.dp).testTag("player-subtitle-reset-default"),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text(tr("恢复默认"), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onOpenSubtitleManager != null) {
            DesktopSecondaryButton(
                onClick = onOpenSubtitleManager,
                modifier = Modifier.weight(1f).height(32.dp).testTag("player-subtitle-open-dialog"),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(tr("管理 / 识别字幕"), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * 兼容旧单测与独立调用的包装入口：现已移除「画面与操作」标签，仅承载弹幕与字幕调整。
 */
@Composable
fun PlayerSettingsSheet(
    @Suppress("UNUSED_PARAMETER") resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    @Suppress("UNUSED_PARAMETER") rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    @Suppress("UNUSED_PARAMETER") mirror: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
    @Suppress("UNUSED_PARAMETER") zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    @Suppress("UNUSED_PARAMETER") night: PlaybackNightFilter = PlaybackNightFilter.OFF,
    @Suppress("UNUSED_PARAMETER") warm: PlaybackWarmFilter = PlaybackWarmFilter.OFF,
    danmakuOn: Boolean,
    danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),
    @Suppress("UNUSED_PARAMETER") timeDisplay: PlaybackTimeDisplayMode = PlaybackTimeDisplayMode.TOTAL,
    @Suppress("UNUSED_PARAMETER") nudgeStep: PlaybackNudgeStep = PlaybackNudgeStep.DEFAULT,
    @Suppress("UNUSED_PARAMETER") sleepTimer: PlaybackSleepTimer = PlaybackSleepTimer.OFF,
    @Suppress("UNUSED_PARAMETER") abRepeatActive: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onResizeMode: (PlaybackResizeMode) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onRotation: (PlaybackRotation) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onMirror: (PlaybackMirrorMode) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onZoom: (PlaybackZoomLevel) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onNight: (PlaybackNightFilter) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onWarm: (PlaybackWarmFilter) -> Unit = {},
    onDanmakuOn: (Boolean) -> Unit = {},
    onDanmakuStyleChange: (DanmakuStyleConfig) -> Unit = {},
    onDanmakuFilterChange: (DanmakuFilterConfig) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onTimeDisplay: (PlaybackTimeDisplayMode) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onNudgeStep: (PlaybackNudgeStep) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onSleepTimer: (PlaybackSleepTimer) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onClearAbRepeat: () -> Unit = {},
    onDismiss: () -> Unit,
    @Suppress("UNUSED_PARAMETER") boostSpeed: PlaybackBoostSpeed = PlaybackBoostSpeed.BOOST_2X,
    @Suppress("UNUSED_PARAMETER") onBoostSpeed: (PlaybackBoostSpeed) -> Unit = {},
    allowSubtitleTools: Boolean = false,
    subtitleEnabled: Boolean = false,
    onSubtitleEnabled: (Boolean) -> Unit = {},
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    onSaveSubtitleStyle: (() -> Unit)? = null,
    onResetSubtitleDraft: (() -> Unit)? = null,
    subtitleDirty: Boolean = false,
    onOpenSubtitleStyle: (() -> Unit)? = null,
    onStartChatAdjust: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onOpenMediaInfo: (() -> Unit)? = null,
    initialTab: PlayerSettingsTab = PlayerSettingsTab.DANMAKU,
    onActiveTabChange: (PlayerSettingsTab) -> Unit = {},
    filteredDanmakuCount: Int = 0,
    rawDanmakuCount: Int = 0,
    scrollState: ScrollState = rememberScrollState(),
    filterScrollState: ScrollState = rememberScrollState(),
    giftBannersOn: Boolean = true,
    onGiftBannersOn: (Boolean) -> Unit = {},
    hasGiftBanners: Boolean = false,
    superChatOn: Boolean = true,
    onSuperChatOn: (Boolean) -> Unit = {},
    hasSuperChat: Boolean = false,
    @Suppress("UNUSED_PARAMETER") customNudgeSeconds: Int? = null,
    @Suppress("UNUSED_PARAMETER") onCustomNudgeSeconds: (Int) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") customSleepMinutes: Int? = null,
    @Suppress("UNUSED_PARAMETER") onCustomSleepMinutes: (Int) -> Unit = {},
    onTextEditingChange: (Boolean) -> Unit = {},
) {
    val enableSubtitles = allowSubtitleTools || onOpenSubtitleStyle != null
    Box(modifier = Modifier.fillMaxSize()) {
        PlayerAdjustSidebar(
            danmakuOn = danmakuOn,
            danmakuStyle = danmakuStyle,
            danmakuFilter = danmakuFilter,
            onDanmakuOn = onDanmakuOn,
            onDanmakuStyleChange = onDanmakuStyleChange,
            onDanmakuFilterChange = onDanmakuFilterChange,
            onStartChatAdjust = onStartChatAdjust,
            giftBannersOn = giftBannersOn,
            onGiftBannersOn = onGiftBannersOn,
            hasGiftBanners = hasGiftBanners,
            superChatOn = superChatOn,
            onSuperChatOn = onSuperChatOn,
            hasSuperChat = hasSuperChat,
            filteredDanmakuCount = filteredDanmakuCount,
            rawDanmakuCount = rawDanmakuCount,
            allowSubtitleTools = enableSubtitles,
            subtitleEnabled = subtitleEnabled,
            onSubtitleEnabled = onSubtitleEnabled,
            subtitleStyle = subtitleStyle,
            onSubtitleStyleChange = onSubtitleStyleChange,
            onSaveSubtitleStyle = onSaveSubtitleStyle ?: onOpenSubtitleStyle,
            onResetSubtitleDraft = onResetSubtitleDraft,
            subtitleDirty = subtitleDirty,
            activeTab = initialTab,
            onActiveTabChange = onActiveTabChange,
            onDismiss = onDismiss,
            onTextEditingChange = onTextEditingChange,
            scrollState = scrollState,
            filterScrollState = filterScrollState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerDanmakuStyleBody(
    danmakuOn: Boolean,
    style: DanmakuStyleConfig,
    filteredCount: Int,
    rawCount: Int,
    giftBannersOn: Boolean,
    onGiftBannersOn: (Boolean) -> Unit,
    hasGiftBanners: Boolean,
    superChatOn: Boolean,
    onSuperChatOn: (Boolean) -> Unit,
    hasSuperChat: Boolean,
    onDanmakuOn: (Boolean) -> Unit,
    onStyleChange: (DanmakuStyleConfig) -> Unit,
    onStartChatAdjust: (() -> Unit)? = null,
    onStartSuperChatAdjust: (() -> Unit)? = null,
    chatAdjusting: Boolean = false,
    superChatAdjusting: Boolean = false,
) {
    val language = LocalAppLanguage.current
    val cleanStyle = style.sanitized()
    val isChatMode = cleanStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM
    val palette = currentSidebarPalette()

    // 顶部总控条
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardBg)
            .border(0.8.dp, palette.cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = tr("显示弹幕"),
                fontFamily = DesktopFontFamily,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
            Text(
                text = if (rawCount > 0) tr("当前 {0} / {1} 条 · 修改同步导出", filteredCount, rawCount) else tr("修改实时生效并同步导出"),
                style = TabularNumberStyle,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = palette.textSecondary,
            )
        }
        SheetSwitch(
            checked = danmakuOn,
            onCheckedChange = onDanmakuOn,
            modifier = Modifier.testTag("player-danmaku-master-switch"),
        )
    }

    // ==================== 卡片 1：外观与字号 ====================
    SidebarSectionCard(
        title = tr("外观与字号"),
        actionLabel = if (cleanStyle != DanmakuStyleConfig()) tr("恢复默认") else null,
        onAction = { onStyleChange(DanmakuStyleConfig()) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SheetChip(
                label = tr("传统滚动"),
                selected = !isChatMode,
                onClick = { onStyleChange(cleanStyle.copy(displayMode = DanmakuDisplayMode.SCROLLING)) },
                modifier = Modifier.weight(1f).testTag("player-danmaku-mode-scrolling"),
            )
            SheetChip(
                label = tr("右侧聊天流"),
                selected = isChatMode,
                onClick = { onStyleChange(cleanStyle.copy(displayMode = DanmakuDisplayMode.CHAT_STREAM)) },
                modifier = Modifier.weight(1f).testTag("player-danmaku-mode-chat_stream"),
            )
        }

        if (isChatMode) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DanmakuChatStyle.entries.forEach { option ->
                    SheetChip(
                        label = tr(option.label),
                        selected = cleanStyle.chatStyle == option,
                        onClick = { onStyleChange(cleanStyle.copy(chatStyle = option)) },
                        modifier = Modifier.weight(1f).testTag("player-danmaku-chat-style-${option.id}"),
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DanmakuChatLayoutMode.entries.forEach { layout ->
                    SheetChip(
                        label = tr(layout.label),
                        selected = cleanStyle.chatLayout == layout,
                        onClick = { onStyleChange(cleanStyle.copy(chatLayout = layout)) },
                        modifier = Modifier.weight(1f).testTag("player-danmaku-chat-layout-${layout.id}"),
                    )
                }
            }
            if (cleanStyle.chatStyle != DanmakuChatStyle.MINIMAL) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SheetSliderHeader(
                        title = if (cleanStyle.chatStyle == DanmakuChatStyle.PANEL) tr("面板深浅") else tr("气泡深浅"),
                        readout = "${(cleanStyle.chatBgOpacity * 100f).roundToInt()}%",
                    )
                    SheetSlider(
                        value = cleanStyle.chatBgOpacity,
                        valueRange = DanmakuStyleConfig.MIN_CHAT_BG_OPACITY..DanmakuStyleConfig.MAX_CHAT_BG_OPACITY,
                        onValueChange = { raw ->
                            val snapped = ((raw * 20f).roundToInt() / 20f)
                                .coerceIn(DanmakuStyleConfig.MIN_CHAT_BG_OPACITY, DanmakuStyleConfig.MAX_CHAT_BG_OPACITY)
                            onStyleChange(cleanStyle.copy(chatBgOpacity = snapped))
                        },
                        modifier = Modifier.testTag("player-danmaku-chat-bg-opacity-slider"),
                    )
                }
            }
        }

        // 字号缩放
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val fontPct = (cleanStyle.fontScale * 100f).roundToInt()
            SheetSliderHeader(
                title = tr("字号缩放"),
                readout = "$fontPct% (${formatDanmakuScaleFactor(cleanStyle.fontScale)})",
            )
            SheetSlider(
                value = cleanStyle.fontScale,
                valueRange = DanmakuStyleConfig.MIN_FONT_SCALE..DanmakuStyleConfig.MAX_FONT_SCALE,
                onValueChange = { raw ->
                    val stepped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_FONT_SCALE, DanmakuStyleConfig.MAX_FONT_SCALE)
                    onStyleChange(cleanStyle.copy(fontScale = stepped))
                },
                modifier = Modifier.testTag("player-danmaku-font-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DANMAKU_FONT_SCALE_PRESETS.forEach { (value, label) ->
                    SheetChip(
                        label = label,
                        selected = abs(cleanStyle.fontScale - value) < 0.025f,
                        onClick = { onStyleChange(cleanStyle.copy(fontScale = value)) },
                        modifier = Modifier.testTag("player-danmaku-font-preset-$label"),
                    )
                }
            }
        }

        // 整体不透明度
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val opacityPct = (cleanStyle.opacity * 100f).roundToInt()
            SheetSliderHeader(title = tr("整体不透明度"), readout = "$opacityPct%")
            SheetSlider(
                value = cleanStyle.opacity,
                valueRange = DanmakuStyleConfig.MIN_OPACITY..DanmakuStyleConfig.MAX_OPACITY,
                onValueChange = { raw ->
                    val stepped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_OPACITY, DanmakuStyleConfig.MAX_OPACITY)
                    onStyleChange(cleanStyle.copy(opacity = stepped))
                },
                modifier = Modifier.testTag("player-danmaku-opacity-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DANMAKU_OPACITY_PRESETS.forEach { (value, label) ->
                    SheetChip(
                        label = label,
                        selected = abs(cleanStyle.opacity - value) < 0.025f,
                        onClick = { onStyleChange(cleanStyle.copy(opacity = value)) },
                        modifier = Modifier.testTag("player-danmaku-opacity-preset-$label"),
                    )
                }
            }
        }

        // 聊天流精细排版（平铺折叠区，避免卡片套卡片）
        if (isChatMode) {
            var advancedChatExpanded by remember { mutableStateOf(false) }
            HorizontalDivider(color = palette.cardBorder, thickness = 0.8.dp)
            val fineSummary = tr(
                "圆角 {0} · 间距 {1} · {2}行 · {3}条",
                cleanStyle.chatCornerRadius.roundToInt(),
                formatDanmakuScaleFactor(cleanStyle.chatLineSpacing),
                cleanStyle.chatMaxLines,
                cleanStyle.chatMaxItems,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { advancedChatExpanded = !advancedChatExpanded }
                    .padding(vertical = 3.dp)
                    .testTag("player-danmaku-chat-fine-toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("更多排版微调"),
                        fontFamily = DesktopFontFamily,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                    )
                    Text(
                        text = fineSummary,
                        style = TabularNumberStyle,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = palette.textSecondary,
                    )
                }
                Text(
                    text = if (advancedChatExpanded) tr("收起") else tr("展开"),
                    fontFamily = DesktopFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accent,
                )
            }
            if (advancedChatExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (cleanStyle.chatStyle != DanmakuChatStyle.MINIMAL) {
                        SheetSliderHeader(title = tr("圆角大小"), readout = "${cleanStyle.chatCornerRadius.roundToInt()}")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf(0f to "直角", 6f to "微圆", 10f to "柔和", 16f to "胶囊").forEach { (r, label) ->
                                SheetChip(
                                    label = tr(label),
                                    selected = abs(cleanStyle.chatCornerRadius - r) < 1.5f,
                                    onClick = { onStyleChange(cleanStyle.copy(chatCornerRadius = r)) },
                                    modifier = Modifier.testTag("player-danmaku-chat-corner-${r.roundToInt()}"),
                                )
                            }
                        }
                    }
                    SheetSliderHeader(title = tr("消息间距"), readout = formatDanmakuScaleFactor(cleanStyle.chatLineSpacing))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(0.65f to "紧凑", 1.0f to "标准", 1.35f to "宽松").forEach { (sp, label) ->
                            SheetChip(
                                label = tr(label),
                                selected = abs(cleanStyle.chatLineSpacing - sp) < 0.10f,
                                onClick = { onStyleChange(cleanStyle.copy(chatLineSpacing = sp)) },
                            )
                        }
                    }
                    SheetSliderHeader(title = tr("单条最多行数"), readout = tr("{0} 行", cleanStyle.chatMaxLines))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(1, 2, 3, 4, 5).forEach { lines ->
                            SheetChip(
                                label = tr("{0}行", lines),
                                selected = cleanStyle.chatMaxLines == lines,
                                onClick = { onStyleChange(cleanStyle.copy(chatMaxLines = lines)) },
                            )
                        }
                    }
                    SheetSliderHeader(title = tr("同屏条数上限"), readout = tr("{0} 条", cleanStyle.chatMaxItems))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(12, 18, 24, 36, 48).forEach { count ->
                            SheetChip(
                                label = tr("{0}条", count),
                                selected = cleanStyle.chatMaxItems == count,
                                onClick = { onStyleChange(cleanStyle.copy(chatMaxItems = count)) },
                            )
                        }
                    }
                }
            }
        }
    }

    // ==================== 卡片 2：显示内容（仅普通弹幕元素；SC 独立成卡）====================
    val scActive = cleanStyle.showSuperChat && (!hasSuperChat || superChatOn)
    val toggleSc: (Boolean) -> Unit = { next ->
        onSuperChatOn(next)
        onStyleChange(cleanStyle.copy(showSuperChat = next))
    }
    SidebarSectionCard(title = tr("显示内容")) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SheetChip(
                label = if (isChatMode) tr("普通弹幕") else tr("滚动弹幕"),
                selected = cleanStyle.showNormal,
                onClick = { onStyleChange(cleanStyle.copy(showNormal = !cleanStyle.showNormal)) },
                modifier = Modifier.testTag("player-danmaku-show-normal"),
            )
            if (isChatMode) {
                SheetChip(
                    label = tr("头像"),
                    selected = cleanStyle.chatShowAvatar,
                    onClick = { onStyleChange(cleanStyle.copy(chatShowAvatar = !cleanStyle.chatShowAvatar)) },
                    modifier = Modifier.testTag("player-danmaku-chat-show-avatar"),
                )
                SheetChip(
                    label = tr("昵称"),
                    selected = cleanStyle.chatShowUser,
                    onClick = { onStyleChange(cleanStyle.copy(chatShowUser = !cleanStyle.chatShowUser)) },
                    modifier = Modifier.testTag("player-danmaku-chat-show-user"),
                )
                SheetChip(
                    label = tr("勋章"),
                    selected = cleanStyle.chatShowMedal,
                    onClick = { onStyleChange(cleanStyle.copy(chatShowMedal = !cleanStyle.chatShowMedal)) },
                    modifier = Modifier.testTag("player-danmaku-chat-show-medal"),
                )
                val chatGiftsActive = cleanStyle.chatShowGifts && (!hasGiftBanners || giftBannersOn)
                SheetChip(
                    label = tr("礼物"),
                    selected = chatGiftsActive,
                    onClick = {
                        val next = !chatGiftsActive
                        onGiftBannersOn(next)
                        onStyleChange(cleanStyle.copy(chatShowGifts = next))
                    },
                    modifier = Modifier.testTag("player-danmaku-chat-show-gifts"),
                )
                SheetChip(
                    label = tr("顶渐隐"),
                    selected = cleanStyle.chatFadeTop,
                    onClick = { onStyleChange(cleanStyle.copy(chatFadeTop = !cleanStyle.chatFadeTop)) },
                    modifier = Modifier.testTag("player-danmaku-chat-fade-top"),
                )
            } else {
                SheetChip(
                    label = tr("礼物 / 上舰横幅"),
                    selected = giftBannersOn,
                    onClick = { onGiftBannersOn(!giftBannersOn) },
                    modifier = Modifier.testTag("player-danmaku-show-gifts"),
                )
            }
        }
    }

    // ==================== 卡片 3：位置与区域（仅管理弹幕自身布局）====================
    SidebarSectionCard(title = tr("位置与区域")) {
        if (isChatMode) {
            if (onStartChatAdjust != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SheetChip(
                        label = if (chatAdjusting) tr("完成聊天流调整") else tr("拖拽画面调位置与大小"),
                        selected = chatAdjusting,
                        onClick = onStartChatAdjust,
                        modifier = Modifier.weight(1f).testTag("player-danmaku-chat-adjust-btn"),
                    )
                    if (cleanStyle.hasCustomChatPosition) {
                        SheetChip(
                            label = tr("复位"),
                            selected = false,
                            onClick = { onStyleChange(cleanStyle.resetChatLayout()) },
                            modifier = Modifier.testTag("player-danmaku-chat-reset-pos"),
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SheetSliderHeader(
                    title = tr("列宽占比"),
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
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SheetSliderHeader(
                title = if (isChatMode) tr("区域高度") else tr("显示区域"),
                readout = formatDanmakuAreaReadout(cleanStyle.areaRatio, language),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DANMAKU_AREA_PRESETS.forEach { (ratio, label) ->
                    SheetChip(
                        label = if (label == "半屏" || label == "满屏") tr(label) else label,
                        selected = abs(cleanStyle.areaRatio - ratio) < 0.025f,
                        onClick = { onStyleChange(cleanStyle.copy(areaRatio = ratio)) },
                        modifier = Modifier.testTag("player-danmaku-area-$label"),
                    )
                }
            }
        }
    }

    // ==================== 卡片 4：醒目留言 (SC) 独立可折叠卡片 ====================
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardBg)
            .border(0.8.dp, palette.cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 11.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = tr("醒目留言 (SC)"),
                    fontFamily = DesktopFontFamily,
                    color = palette.sectionTitle,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!scActive) {
                    Text(
                        text = tr("已关闭，开启后可调大小与贴边位置"),
                        fontFamily = DesktopFontFamily,
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (scActive && cleanStyle.hasCustomSuperChatLayout) {
                    Text(
                        text = tr("复位 SC"),
                        fontFamily = DesktopFontFamily,
                        color = palette.accent,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onStyleChange(cleanStyle.resetSuperChatLayout()) }
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                            .testTag("player-sc-reset-pos"),
                    )
                }
                SheetSwitch(
                    checked = scActive,
                    onCheckedChange = toggleSc,
                    modifier = Modifier.testTag("player-danmaku-show-sc"),
                )
            }
        }

        if (scActive) {
            val scScale = cleanStyle.effectiveSuperChatScale
            val scScalePct = (scScale * 100f).roundToInt()
            val scScaleReadout = if (cleanStyle.hasCustomSuperChatScale) {
                tr("{0}% · 独立", scScalePct)
            } else {
                tr("{0}% · 跟随弹幕", scScalePct)
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SheetSliderHeader(title = tr("SC 大小"), readout = scScaleReadout)
                SheetSlider(
                    value = scScale,
                    valueRange = DanmakuStyleConfig.MIN_SC_SCALE..DanmakuStyleConfig.MAX_SC_SCALE,
                    onValueChange = { raw ->
                        val stepped = ((raw * 20f).roundToInt() / 20f)
                            .coerceIn(DanmakuStyleConfig.MIN_SC_SCALE, DanmakuStyleConfig.MAX_SC_SCALE)
                        onStyleChange(cleanStyle.copy(superChatScale = stepped))
                    },
                    modifier = Modifier.testTag("player-sc-scale-slider"),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    listOf(0.75f to "75%", 1.0f to "100%", 1.25f to "125%", 1.5f to "150%").forEach { (preset, label) ->
                        SheetChip(
                            label = label,
                            selected = cleanStyle.hasCustomSuperChatScale && abs(scScale - preset) < 0.025f,
                            onClick = { onStyleChange(cleanStyle.copy(superChatScale = preset)) },
                            modifier = Modifier.testTag("player-sc-scale-preset-$label"),
                        )
                    }
                    if (cleanStyle.hasCustomSuperChatScale) {
                        SheetChip(
                            label = tr("跟随弹幕"),
                            selected = false,
                            onClick = { onStyleChange(cleanStyle.copy(superChatScale = null)) },
                            modifier = Modifier.testTag("player-sc-scale-follow"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val activeScCorner = cleanStyle.matchedSuperChatCorner()
                val scPosReadout = activeScCorner?.let { I18nCatalog.tr(language, it.label) }
                    ?: if (cleanStyle.hasCustomSuperChatPosition) tr("自定义") else tr("默认左下")
                SheetSliderHeader(title = tr("SC 位置"), readout = scPosReadout)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SuperChatCornerPreset.entries.forEach { corner ->
                        SheetChip(
                            label = I18nCatalog.tr(language, corner.label),
                            selected = activeScCorner == corner,
                            onClick = { onStyleChange(cleanStyle.withSuperChatCorner(corner)) },
                            modifier = Modifier.testTag("player-sc-corner-${corner.id}"),
                        )
                    }
                }
                if (onStartSuperChatAdjust != null) {
                    SheetChip(
                        label = if (superChatAdjusting) tr("完成 SC 调整") else tr("拖拽画面调大小与位置"),
                        selected = superChatAdjusting,
                        onClick = onStartSuperChatAdjust,
                        modifier = Modifier.fillMaxWidth().testTag("player-sc-adjust-btn"),
                    )
                }
            }
        }
    }

    // ==================== 卡片 4：动效与同步 ====================
    SidebarSectionCard(title = tr("动效与同步")) {
        if (isChatMode) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SheetSliderHeader(title = tr("出场动效"), readout = tr(cleanStyle.effectiveChatEnterAnim.label))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    DanmakuChatEnterAnim.entries.forEach { anim ->
                        SheetChip(
                            label = tr(anim.label),
                            selected = cleanStyle.effectiveChatEnterAnim == anim,
                            onClick = { onStyleChange(cleanStyle.withChatEnterAnim(anim)) },
                            modifier = Modifier.testTag("player-danmaku-chat-anim-${anim.id}"),
                        )
                    }
                }
            }
        }

        // 滚动速度 / 上推节奏
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val travelSec = String.format(Locale.ROOT, "%.1fs", DanmakuLayout.travelMillisFor(cleanStyle.speedFactor) / 1000.0)
            val staySec = String.format(
                Locale.ROOT,
                "%.0fs",
                (DanmakuChatLayout.BASE_WINDOW_MILLIS / cleanStyle.speedFactor.toDouble()).coerceIn(8_000.0, 45_000.0) / 1000.0,
            )
            SheetSliderHeader(
                title = if (isChatMode) tr("上推节奏") else tr("滚动速度"),
                readout = if (isChatMode) {
                    tr("{0} · 停留 {1}", formatDanmakuScaleFactor(cleanStyle.speedFactor), staySec)
                } else {
                    tr("{0} · 滚屏 {1}", formatDanmakuScaleFactor(cleanStyle.speedFactor), travelSec)
                },
            )
            SheetSlider(
                value = cleanStyle.speedFactor,
                valueRange = DanmakuStyleConfig.MIN_SPEED_FACTOR..DanmakuStyleConfig.MAX_SPEED_FACTOR,
                onValueChange = { raw ->
                    val stepped = ((raw * 20f).roundToInt() / 20f)
                        .coerceIn(DanmakuStyleConfig.MIN_SPEED_FACTOR, DanmakuStyleConfig.MAX_SPEED_FACTOR)
                    onStyleChange(cleanStyle.copy(speedFactor = stepped))
                },
                modifier = Modifier.testTag("player-danmaku-speed-slider"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DANMAKU_SPEED_PRESETS.forEach { (speed, label) ->
                    SheetChip(
                        label = label,
                        selected = abs(cleanStyle.speedFactor - speed) < 0.025f,
                        onClick = { onStyleChange(cleanStyle.copy(speedFactor = speed)) },
                        modifier = Modifier.testTag("player-danmaku-speed-preset-$label"),
                    )
                }
            }
        }

        // 弹幕时间偏移
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SheetSliderHeader(
                title = tr("时间同步偏移"),
                readout = formatDanmakuOffsetLabel(cleanStyle.offsetMillis, language),
            )
            SheetSlider(
                value = cleanStyle.offsetMillis.toFloat().coerceIn(-30_000f, 30_000f),
                valueRange = -30_000f..30_000f,
                onValueChange = { raw ->
                    val snapped = ((raw / 500f).roundToInt() * 500L)
                        .coerceIn(DanmakuStyleConfig.MIN_OFFSET_MILLIS, DanmakuStyleConfig.MAX_OFFSET_MILLIS)
                    onStyleChange(cleanStyle.copy(offsetMillis = snapped))
                },
                modifier = Modifier.testTag("player-danmaku-offset-slider"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("← 弹幕提前"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
                Text(
                    text = tr("弹幕延后 →"),
                    fontFamily = DesktopFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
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
                        label = if (isReset) tr(label) else label,
                        selected = isReset && cleanStyle.offsetMillis == 0L,
                        onClick = {
                            val next = if (isReset) 0L else {
                                (cleanStyle.offsetMillis + delta).coerceIn(
                                    DanmakuStyleConfig.MIN_OFFSET_MILLIS,
                                    DanmakuStyleConfig.MAX_OFFSET_MILLIS,
                                )
                            }
                            onStyleChange(cleanStyle.copy(offsetMillis = next))
                        },
                        modifier = Modifier.testTag("player-danmaku-offset-$label"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerDanmakuFilterBody(
    filter: DanmakuFilterConfig,
    activeFilterCount: Int,
    filteredCount: Int,
    rawCount: Int,
    onFilterChange: (DanmakuFilterConfig) -> Unit,
    onFieldFocusChange: (fieldKey: String, focused: Boolean) -> Unit,
) {
    val palette = currentSidebarPalette()
    // 顶部过滤状态概览条
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardBg)
            .border(0.8.dp, palette.cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = if (activeFilterCount > 0) tr("已启用 {0} 项屏蔽规则", activeFilterCount) else tr("弹幕屏蔽与防刷屏"),
                fontFamily = DesktopFontFamily,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
            Text(
                text = if (rawCount > 0) tr("过滤后保留 {0} / {1} 条", filteredCount, rawCount) else tr("规则同步应用于播放与导出"),
                style = TabularNumberStyle,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = palette.textSecondary,
            )
        }
        if (filter != DanmakuFilterConfig()) {
            Text(
                text = tr("重置过滤"),
                fontFamily = DesktopFontFamily,
                color = palette.accent,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onFilterChange(DanmakuFilterConfig()) }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("player-danmaku-filter-reset"),
            )
        }
    }

    // ==================== 卡片 1：刷屏与限流 ====================
    SidebarSectionCard(title = tr("刷屏与限流")) {
        SheetToggleRow(
            title = tr("重复弹幕合并 (xN)"),
            subtitle = tr("合并时间窗内刷屏的相同弹幕"),
            checked = filter.collapseDuplicates,
            onCheckedChange = { onFilterChange(filter.copy(collapseDuplicates = it)) },
            switchTag = "player-danmaku-collapse-switch",
        )
        if (filter.collapseDuplicates) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val windowSec = tr("{0} 秒", String.format(Locale.ROOT, "%.1f", filter.duplicateWindowMillis / 1000.0))
                SheetSliderHeader(title = tr("合并时间窗"), readout = windowSec)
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
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    DANMAKU_DUPLICATE_WINDOW_PRESETS_MS.forEach { ms ->
                        SheetChip(
                            label = "${ms / 1000L}s",
                            selected = filter.duplicateWindowMillis == ms,
                            onClick = { onFilterChange(filter.copy(duplicateWindowMillis = ms)) },
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = tr("快速屏蔽"),
                fontFamily = DesktopFontFamily,
                color = palette.textPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                SheetChip(
                    label = tr("屏蔽纯表情"),
                    selected = filter.filterEmoteOnly,
                    onClick = { onFilterChange(filter.copy(filterEmoteOnly = !filter.filterEmoteOnly)) },
                    modifier = Modifier.testTag("player-danmaku-emote-only-switch"),
                )
                SheetChip(
                    label = tr("屏蔽纯符号"),
                    selected = filter.filterSymbolOnly,
                    onClick = { onFilterChange(filter.copy(filterSymbolOnly = !filter.filterSymbolOnly)) },
                    modifier = Modifier.testTag("player-danmaku-symbol-only-switch"),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SheetSliderHeader(
                title = tr("每秒密度上限"),
                readout = if (filter.maxPerSecond <= 0) tr("不限") else tr("{0} 条/秒", filter.maxPerSecond),
            )
            Text(
                text = tr("限制高能刷屏遮挡画面 · 醒目留言（SC）豁免限流"),
                fontFamily = DesktopFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = palette.textSecondary,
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
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                DANMAKU_MAX_PER_SECOND_PRESETS.forEach { limit ->
                    val label = if (limit == 0) tr("不限") else tr("{0}条/秒", limit)
                    SheetChip(
                        label = label,
                        selected = filter.maxPerSecond == limit,
                        onClick = { onFilterChange(filter.copy(maxPerSecond = limit)) },
                        modifier = Modifier.testTag("player-danmaku-rate-$limit"),
                    )
                }
            }
        }
    }

    // ==================== 卡片 2：允许类型 ====================
    SidebarSectionCard(title = tr("允许显示类型")) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SheetChip(
                label = tr("聊天"),
                selected = filter.allowChat,
                onClick = { onFilterChange(filter.copy(allowChat = !filter.allowChat)) },
            )
            SheetChip(
                label = tr("礼物"),
                selected = filter.allowGift,
                onClick = { onFilterChange(filter.copy(allowGift = !filter.allowGift)) },
            )
            SheetChip(
                label = "SC",
                selected = filter.allowSuperChat,
                onClick = { onFilterChange(filter.copy(allowSuperChat = !filter.allowSuperChat)) },
            )
            SheetChip(
                label = tr("舰长"),
                selected = filter.allowMember,
                onClick = { onFilterChange(filter.copy(allowMember = !filter.allowMember)) },
            )
            SheetChip(
                label = tr("其他"),
                selected = filter.allowOther,
                onClick = { onFilterChange(filter.copy(allowOther = !filter.allowOther)) },
            )
        }
    }

    // ==================== 卡片 3：精准屏蔽 ====================
    SidebarSectionCard(title = tr("精准屏蔽")) {
        var keywordsDraft by remember { mutableStateOf(filter.blockedKeywords.joinToString(", ")) }
        LaunchedEffect(filter.blockedKeywords) {
            if (DanmakuFilter.parseKeywords(keywordsDraft) != filter.blockedKeywords) {
                keywordsDraft = filter.blockedKeywords.joinToString(", ")
            }
        }
        SheetTextField(
            label = tr("关键词屏蔽（逗号或换行分隔）"),
            badge = if (filter.blockedKeywords.isNotEmpty()) tr("{0} 项", filter.blockedKeywords.size) else null,
            value = keywordsDraft,
            placeholder = tr("例如：剧透, 广告, 刷屏词"),
            onValueChange = { raw ->
                keywordsDraft = raw
                onFilterChange(filter.copy(blockedKeywords = DanmakuFilter.parseKeywords(raw)))
            },
            minLines = 2,
            fieldTag = "player-danmaku-keyword-input",
            onFocusChanged = { onFieldFocusChange("danmaku-keywords", it) },
        )

        var usersDraft by remember { mutableStateOf(filter.blockedUsers.joinToString(", ")) }
        LaunchedEffect(filter.blockedUsers) {
            if (DanmakuFilter.parseUsers(usersDraft) != filter.blockedUsers) {
                usersDraft = filter.blockedUsers.joinToString(", ")
            }
        }
        SheetTextField(
            label = tr("屏蔽用户 / UID（逗号或换行分隔）"),
            badge = if (filter.blockedUsers.isNotEmpty()) tr("{0} 个", filter.blockedUsers.size) else null,
            value = usersDraft,
            placeholder = tr("例如：刷屏小号, 123456, uid:998877"),
            onValueChange = { raw ->
                usersDraft = raw
                onFilterChange(filter.copy(blockedUsers = DanmakuFilter.parseUsers(raw)))
            },
            minLines = 1,
            fieldTag = "player-danmaku-user-input",
            onFocusChanged = { onFieldFocusChange("danmaku-users", it) },
        )

        var regexDraft by remember { mutableStateOf(filter.blockedRegexes.joinToString("\n")) }
        LaunchedEffect(filter.blockedRegexes) {
            if (DanmakuFilter.parseRegexes(regexDraft) != filter.blockedRegexes) {
                regexDraft = filter.blockedRegexes.joinToString("\n")
            }
        }
        val parsedRegexes = remember(regexDraft) { DanmakuFilter.parseRegexes(regexDraft) }
        val invalidRegexes = remember(parsedRegexes) { DanmakuFilter.findInvalidRegexes(parsedRegexes) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SheetTextField(
                label = tr("正则屏蔽（每行一条，支持 {m,n}）"),
                badge = when {
                    invalidRegexes.isNotEmpty() -> tr("{0} 条无效", invalidRegexes.size)
                    parsedRegexes.isNotEmpty() -> tr("{0} 条生效", parsedRegexes.size)
                    else -> null
                },
                isError = invalidRegexes.isNotEmpty(),
                value = regexDraft,
                placeholder = tr("例如：^打卡\\d+$\n免费领.*福利"),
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
                        .clip(RoundedCornerShape(7.dp))
                        .background(palette.danger.copy(alpha = 0.14f))
                        .border(0.8.dp, palette.danger.copy(alpha = 0.50f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                        .testTag("player-danmaku-regex-error"),
                ) {
                    Text(
                        text = tr("正则语法无效或存在 ReDoS 风险（已安全忽略）：{0}", invalidRegexes.joinToString("、")),
                        fontFamily = DesktopFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = palette.danger,
                    )
                }
            }
        }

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
                label = tr("最小字数（0 不限）"),
                value = minLenDraft,
                placeholder = tr("不限"),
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
                label = tr("最大字数（0 不限）"),
                value = maxLenDraft,
                placeholder = tr("不限"),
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
    }
}

@Composable
private fun SheetSliderHeader(title: String, readout: String) {
    val palette = currentSidebarPalette()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontFamily = DesktopFontFamily,
            color = palette.textPrimary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = readout,
            style = TabularNumberStyle,
            color = palette.accent,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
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
    val palette = currentSidebarPalette()
    Slider(
        value = value.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = onValueChange,
        valueRange = valueRange,
        colors = SliderDefaults.colors(
            thumbColor = palette.accent,
            activeTrackColor = palette.accent,
            inactiveTrackColor = palette.sliderInactive,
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
    val palette = currentSidebarPalette()
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .heightIn(min = 30.dp)
            .clip(shape)
            .background(if (selected) palette.chipSelectedBg else palette.chipBg)
            .border(
                width = 0.8.dp,
                color = if (selected) palette.chipSelectedBorder else palette.chipBorder,
                shape = shape,
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TabularNumberStyle,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = if (selected) palette.accent else palette.chipText,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
    val palette = currentSidebarPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontFamily = DesktopFontFamily,
                color = palette.textPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                fontFamily = DesktopFontFamily,
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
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
    val palette = currentSidebarPalette()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = palette.onAccent,
            checkedTrackColor = palette.accent,
            uncheckedThumbColor = palette.textSecondary,
            uncheckedTrackColor = palette.sliderInactive,
            uncheckedBorderColor = palette.chipBorder,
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
    val palette = currentSidebarPalette()
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    DisposableEffect(fieldTag ?: label) {
        onDispose { currentOnFocusChanged(false) }
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (isError) palette.danger else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (badge != null) {
                Text(
                    text = badge,
                    style = TabularNumberStyle,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = if (isError) palette.danger else palette.accent,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 6.dp),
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
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = palette.textPrimary,
            ),
            cursorBrush = SolidColor(if (isError) palette.danger else palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (minLines <= 1) 34.dp else 54.dp)
                .clip(shape)
                .background(palette.inputBg)
                .border(
                    width = 0.9.dp,
                    color = if (isError) palette.danger else palette.inputBorder,
                    shape = shape,
                )
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .onFocusChanged { currentOnFocusChanged(it.isFocused || it.hasFocus) }
                .let { if (fieldTag != null) it.testTag(fieldTag) else it },
            decorationBox = { inner ->
                Box(contentAlignment = if (minLines <= 1) Alignment.CenterStart else Alignment.TopStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontFamily = DesktopFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = palette.placeholder,
                        )
                    }
                    inner()
                }
            },
        )
    }
}
