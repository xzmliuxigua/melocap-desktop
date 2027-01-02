package com.liverec.desktop.ui.editing

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import com.liverec.desktop.ui.components.DockPreset
import com.liverec.desktop.ui.components.DockScope
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.dockPointerTrack
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.BuiltInSfxCatalog
import com.liverec.desktop.editing.BuiltInSfxItem
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

/** 左栏素材库跨模式/跨折叠保留视图状态：滚动位置、检索词与当前高亮卡片。 */
@Stable
class MaterialLibrarySessionState(
    initialSearchQuery: String = "",
    initialHighlightedId: String? = null,
    val gridState: LazyGridState = LazyGridState(),
) {
    var searchQuery by mutableStateOf(initialSearchQuery)
    var highlightedId by mutableStateOf(initialHighlightedId)
}

/** 剪辑工作台左栏模式：素材库 | 智能剪口播（共享完整左栏高度）。 */
enum class EditorLeftPanelMode(val label: String) {
    MATERIALS("素材库"),
    SPEECH_CUT("剪口播"),
}

/** 左栏顶部剪映 12.0 风格「素材 | 剪口播」图标在上文字在下底线标签栏。 */
@Composable
fun EditorLeftPanelModeSwitch(
    mode: EditorLeftPanelMode,
    onModeChange: (EditorLeftPanelMode) -> Unit,
    subtitleCount: Int = 0,
    recognizing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    DockScope(preset = DockPreset.TabStrip) { modeDock ->
        val tabBounds = remember { mutableStateMapOf<EditorLeftPanelMode, Pair<Float, Float>>() }
        val indicatorCenterX = remember { Animatable(0f) }
        var lastMode by remember { mutableStateOf<EditorLeftPanelMode?>(null) }
        val targetBounds = tabBounds[mode]
        LaunchedEffect(mode, targetBounds) {
            val bounds = targetBounds ?: return@LaunchedEffect
            val targetCenter = bounds.first + bounds.second * 0.5f
            val prev = lastMode
            lastMode = mode
            if (prev == null || prev == mode || indicatorCenterX.value <= 0.5f) {
                indicatorCenterX.snapTo(targetCenter)
            } else {
                indicatorCenterX.animateTo(targetCenter, AppMotion.NavIndicatorSpring)
            }
        }
        val accent = EditorColors.Accent
        Box(modifier = modifier.height(44.dp).dockPointerTrack(modeDock)) {
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val cx = indicatorCenterX.value
                        if (cx <= 0.5f) return@drawBehind
                        val barW = 22.dp.toPx()
                        val barH = 2.dp.toPx()
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(cx - barW * 0.5f, size.height - barH),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barH * 0.5f, barH * 0.5f),
                        )
                    },
            )
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                EditorLeftPanelMode.entries.forEach { entry ->
                    val selected = entry == mode
                    val interaction = remember(entry) { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val ink by animateColorAsState(
                        targetValue = when {
                            selected -> EditorColors.Accent
                            hovered -> EditorColors.TextPrimary
                            else -> EditorColors.TextSecondary
                        },
                        animationSpec = AppMotion.quickTween(),
                        label = "editor_left_mode_ink_${entry.name}",
                    )
                    val icon = when (entry) {
                        EditorLeftPanelMode.MATERIALS -> Icons.Default.Folder
                        EditorLeftPanelMode.SPEECH_CUT -> Icons.Default.GraphicEq
                    }
                    val label = when {
                        entry == EditorLeftPanelMode.MATERIALS -> tr("素材")
                        entry == EditorLeftPanelMode.SPEECH_CUT && recognizing -> tr("剪口播…")
                        entry == EditorLeftPanelMode.SPEECH_CUT && subtitleCount > 0 -> tr("剪口播 ({0})", subtitleCount)
                        else -> tr(entry.label)
                    }
                    val tooltip = when (entry) {
                        EditorLeftPanelMode.MATERIALS -> tr("浏览录播场次、本地视频与图片素材")
                        EditorLeftPanelMode.SPEECH_CUT -> tr("剪映同款智能剪口播：识别字幕、一键去气口与水词")
                    }
                    AppTooltip(tooltip) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .widthIn(min = 58.dp)
                                .onPlaced { coords ->
                                    val b = coords.positionInParent().x to coords.size.width.toFloat()
                                    val prev = tabBounds[entry]
                                    if (prev == null || abs(prev.first - b.first) > 0.5f || abs(prev.second - b.second) > 0.5f) {
                                        tabBounds[entry] = b
                                    }
                                }
                                .desktopFluidScale(
                                    interaction,
                                    hoverScale = 1.06f,
                                    pressScale = 0.95f,
                                    liftDp = 0.dp,
                                    dockScaleCap = 1.08f,
                                )
                                .clip(EditorDimens.RadiusControl)
                                .cursorRevealGlass(
                                    shape = EditorDimens.RadiusControl,
                                    enabled = !selected,
                                    tintColor = EditorColors.Accent,
                                    fillPeakAlpha = if (EditorColors.isDark) 0.12f else 0.065f,
                                    borderPeakAlpha = if (EditorColors.isDark) 0.46f else 0.32f,
                                    minRadiusDp = 36.dp,
                                    maxRadiusDp = 64.dp,
                                )
                                .hoverable(interaction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onModeChange(entry) },
                                )
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(bottom = 2.dp),
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = label,
                                    color = ink,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    style = TabularNumberStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 左栏素材库：三个等分短标签 + 搜索过滤 + 异步导入进度 + 卡片网格。
 *
 * 卡片支持：
 * - 单击追加到时间线末尾（异步探测期间带按项防连点加载态）；
 * - 拖动把指针窗口坐标交给上层落点插轨；
 * - 悬浮 Tooltip 展示完整标题与元数据；
 * - 右键菜单（追加末尾、插在播放头、打开目录、删除未引用外部副本）。
 */
@Composable
fun MaterialLibraryPanel(
    items: List<MaterialItem>,
    loading: Boolean,
    addedIds: Set<String>,
    coverCache: CoverFrameCache,
    onAdd: (MaterialItem) -> Unit,
    onImport: (MaterialTab) -> Unit,
    onRefresh: (() -> Unit)? = null,
    onDrag: (MaterialItem, Offset) -> Unit,
    onDragEnd: (MaterialItem, Offset) -> Unit,
    onDragCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
    busyItemIds: Set<String> = emptySet(),
    importProgress: MaterialImportProgress? = null,
    onCancelImport: () -> Unit = {},
    onInsertAtPlayhead: ((MaterialItem) -> Unit)? = null,
    onOpenFolder: ((MaterialItem) -> Unit)? = null,
    onDeleteExternal: ((MaterialItem) -> Unit)? = null,
    onAddAsPip: ((MaterialItem) -> Unit)? = null,
    onOpenSourceRange: ((MaterialItem) -> Unit)? = null,
    onTextEditingChange: (Boolean) -> Unit = {},
    selectedTab: MaterialTab? = null,
    onTabChange: ((MaterialTab) -> Unit)? = null,
    embedded: Boolean = false,
    onCardHighlight: (() -> Unit)? = null,
    dragCancelToken: Int = 0,
    sessionState: MaterialLibrarySessionState = remember { MaterialLibrarySessionState() },
    allowCoverExtraction: Boolean = true,
    onAddBuiltInSfx: ((BuiltInSfxItem) -> Unit)? = null,
) {
    var internalTab by remember { mutableStateOf(MaterialTab.RECORDING) }
    var audioSubFilter by remember { mutableStateOf(0) } // 0=全部, 1=内置音效, 2=我的音频
    val tab = selectedTab ?: internalTab
    val setTab: (MaterialTab) -> Unit = { next ->
        internalTab = next
        onTabChange?.invoke(next)
    }
    val searchQuery = sessionState.searchQuery
    val highlightedId = sessionState.highlightedId
    val visible = remember(items, tab, searchQuery) { filterMaterials(items, tab, searchQuery) }
    val gridState = sessionState.gridState

    val currentOnTextEditingChange by rememberUpdatedState(onTextEditingChange)
    DisposableEffect(Unit) {
        onDispose { currentOnTextEditingChange(false) }
    }

    val panelContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 轻量扁平分类文字标签：无外框胶囊堆叠，接入 Dock 波浪悬停
            DockScope(preset = DockPreset.TabStrip) { matTabDock ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .dockPointerTrack(matTabDock),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MaterialTab.entries.forEach { entry ->
                        TabChip(
                            shortLabel = tr(entry.shortLabel),
                            fullLabel = tr(entry.label),
                            selected = entry == tab,
                            onClick = { setTab(entry) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 紧凑素材检索框（聚焦时自动暂停工作台单键快捷键）
            val localizedTabLabel = tr(tab.label)
            MaterialSearchField(
                value = searchQuery,
                onValueChange = { sessionState.searchQuery = it },
                placeholder = tr("搜索{0}…", localizedTabLabel),
                onFocusChanged = { currentOnTextEditingChange(it) },
            )

            if (tab == MaterialTab.AUDIO && onAddBuiltInSfx != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProMiniChip(
                        label = tr("全部"),
                        selected = audioSubFilter == 0,
                        onClick = { audioSubFilter = 0 },
                    )
                    ProMiniChip(
                        label = tr("内置音效 ({0})", BuiltInSfxCatalog.all.size),
                        selected = audioSubFilter == 1,
                        onClick = { audioSubFilter = 1 },
                    )
                    ProMiniChip(
                        label = tr("我的音频 ({0})", visible.size),
                        selected = audioSubFilter == 2,
                        onClick = { audioSubFilter = 2 },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("{0} 项", visible.size),
                    color = EditorColors.TextTertiary,
                    fontSize = 11.sp,
                    style = TabularNumberStyle,
                )
                Spacer(modifier = Modifier.weight(1f))
                if (tab == MaterialTab.RECORDING && onRefresh != null) {
                    val refreshInteraction = remember { MutableInteractionSource() }
                    val refreshHovered by refreshInteraction.collectIsHoveredAsState()
                    AppTooltip(tr("刷新录播场次列表（正在或刚结束的直播场次将立即显现）")) {
                        Row(
                            modifier = Modifier
                                .height(24.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(if (refreshHovered) EditorColors.Hover else EditorColors.Raised)
                                .hoverable(refreshInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = refreshInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = onRefresh,
                                )
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = tr("刷新录播场次"),
                                tint = EditorColors.TextSecondary,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = tr("刷新"),
                                color = EditorColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                } else if (tab != MaterialTab.RECORDING) {
                    val importInteraction = remember { MutableInteractionSource() }
                    val importHovered by importInteraction.collectIsHoveredAsState()
                    val importEnabled = importProgress == null
                    AppTooltip(tr("选择本地{0}导入当前草稿（支持多选或直接拖入窗口）", localizedTabLabel)) {
                        Row(
                            modifier = Modifier
                                .height(24.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(
                                    when {
                                        !importEnabled -> EditorColors.Raised.copy(alpha = 0.6f)
                                        importHovered -> EditorColors.AccentSoft
                                        else -> EditorColors.Raised
                                    },
                                )
                                .hoverable(importInteraction)
                                .pointerHoverIcon(if (importEnabled) PointerIcon.Hand else PointerIcon.Default)
                                .clickable(
                                    interactionSource = importInteraction,
                                    indication = null,
                                    enabled = importEnabled,
                                    role = Role.Button,
                                    onClick = { onImport(tab) },
                                )
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                tint = if (importEnabled) EditorColors.Accent else EditorColors.TextTertiary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (importEnabled) tr("导入文件") else tr("导入中…"),
                                color = if (importEnabled) EditorColors.Accent else EditorColors.TextTertiary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            if (importProgress != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.AccentSoft)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = tr("导入 {0}/{1} · {2}", importProgress.completed, importProgress.total, importProgress.currentName),
                            color = EditorColors.TextPrimary,
                            fontSize = 12.sp,
                            style = TabularNumberStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AppTooltip(tr("取消剩余导入")) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(EditorColors.Raised)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(role = Role.Button, onClick = onCancelImport),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = tr("取消导入"),
                                    tint = EditorColors.TextSecondary,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                        }
                    }
                    LinearProgressIndicator(
                        progress = { importProgress.fraction.coerceAtLeast(0.08f) },
                        modifier = Modifier.fillMaxWidth().height(2.dp).clip(CircleShape),
                        color = EditorColors.Accent,
                        trackColor = EditorColors.Raised,
                    )
                }
            }

            val showBuiltInSfxOnly = tab == MaterialTab.AUDIO && onAddBuiltInSfx != null &&
                (audioSubFilter == 1 || (audioSubFilter == 0 && visible.isEmpty() && !loading))
            val showAudioSplitBoth = tab == MaterialTab.AUDIO && onAddBuiltInSfx != null &&
                audioSubFilter == 0 && visible.isNotEmpty() && !loading

            when {
                loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = EditorColors.Accent, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                showBuiltInSfxOnly -> BuiltInSfxLibrarySection(
                    searchQuery = searchQuery,
                    onAddBuiltInSfx = onAddBuiltInSfx!!,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                showAudioSplitBoth -> Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(0.46f).fillMaxWidth()) {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(108.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(end = 8.dp, bottom = 4.dp),
                            modifier = Modifier.fillMaxSize().desktopSmoothWheelScroll(gridState),
                        ) {
                            items(visible, key = { it.id }) { item ->
                                val isAdded = item.id in addedIds
                                val isBusy = item.id in busyItemIds
                                val isHighlighted = item.id == highlightedId
                                MaterialCard(
                                    item = item,
                                    added = isAdded,
                                    highlighted = isHighlighted,
                                    busy = isBusy,
                                    coverCache = coverCache,
                                    onHighlight = {
                                        sessionState.highlightedId = item.id
                                        onCardHighlight?.invoke()
                                    },
                                    onAdd = {
                                        if (!isBusy) {
                                            sessionState.highlightedId = item.id
                                            onAdd(item)
                                        }
                                    },
                                    onInsertAtPlayhead = onInsertAtPlayhead?.let { cb -> { if (!isBusy) cb(item) } },
                                    onAddAsPip = null,
                                    onOpenSourceRange = onOpenSourceRange?.let { cb -> { if (!isBusy) cb(item) } },
                                    onOpenFolder = onOpenFolder?.let { cb -> { cb(item) } },
                                    onDeleteExternal = if (item.source.kind == ClipSourceKind.FILE && !isAdded && onDeleteExternal != null) {
                                        { onDeleteExternal(item) }
                                    } else {
                                        null
                                    },
                                    onDrag = { dragged, offset -> if (!isBusy) onDrag(dragged, offset) },
                                    onDragEnd = { dragged, offset -> if (!isBusy) onDragEnd(dragged, offset) },
                                    onDragCancel = onDragCancel,
                                    dragCancelToken = dragCancelToken,
                                    allowCoverExtraction = allowCoverExtraction,
                                )
                            }
                        }
                        AppVerticalScrollbar(
                            gridState = gridState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(EditorColors.Divider))
                    BuiltInSfxLibrarySection(
                        searchQuery = searchQuery,
                        onAddBuiltInSfx = onAddBuiltInSfx!!,
                        modifier = Modifier.weight(0.54f).fillMaxWidth(),
                    )
                }
                visible.isEmpty() -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) {
                        Icon(
                            imageVector = when {
                                searchQuery.isNotBlank() -> Icons.Default.Search
                                tab == MaterialTab.IMAGE -> Icons.Default.Image
                                tab == MaterialTab.AUDIO -> Icons.Default.MusicNote
                                else -> Icons.Default.Movie
                            },
                            contentDescription = null,
                            tint = if (tab == MaterialTab.AUDIO && searchQuery.isBlank()) {
                                EditorColors.Accent.copy(alpha = 0.8f)
                            } else {
                                EditorColors.TextTertiary
                            },
                            modifier = Modifier.size(26.dp),
                        )
                        Text(
                            text = when {
                                searchQuery.isNotBlank() -> tr("未找到匹配「{0}」的素材", searchQuery.trim())
                                tab == MaterialTab.RECORDING -> tr("录制根目录里没有可用的场次")
                                tab == MaterialTab.AUDIO -> tr("拖入或导入 MP3 / WAV / M4A / FLAC 背景音乐")
                                else -> tr("还没有导入过{0}，可点击右上角或直接拖入窗口", localizedTabLabel)
                            },
                            color = EditorColors.TextSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 16.sp,
                        )
                    }
                }
                else -> Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(108.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(end = 8.dp, bottom = 6.dp),
                        modifier = Modifier.fillMaxSize().desktopSmoothWheelScroll(gridState),
                    ) {
                        items(visible, key = { it.id }) { item ->
                            val isAdded = item.id in addedIds
                            val isBusy = item.id in busyItemIds
                            val isHighlighted = item.id == highlightedId
                            MaterialCard(
                                item = item,
                                added = isAdded,
                                highlighted = isHighlighted,
                                busy = isBusy,
                                coverCache = coverCache,
                                onHighlight = {
                                    sessionState.highlightedId = item.id
                                    onCardHighlight?.invoke()
                                },
                                onAdd = {
                                    if (!isBusy) {
                                        sessionState.highlightedId = item.id
                                        onAdd(item)
                                    }
                                },
                                onInsertAtPlayhead = onInsertAtPlayhead?.let { cb -> { if (!isBusy) cb(item) } },
                                onAddAsPip = if (item.tab != MaterialTab.AUDIO && onAddAsPip != null) {
                                    { if (!isBusy) onAddAsPip(item) }
                                } else {
                                    null
                                },
                                onOpenSourceRange = if (item.tab != MaterialTab.IMAGE && onOpenSourceRange != null) {
                                    { if (!isBusy) onOpenSourceRange(item) }
                                } else {
                                    null
                                },
                                onOpenFolder = onOpenFolder?.let { cb -> { cb(item) } },
                                onDeleteExternal = if (item.source.kind == ClipSourceKind.FILE && !isAdded && onDeleteExternal != null) {
                                    { onDeleteExternal(item) }
                                } else {
                                    null
                                },
                                onDrag = { dragged, offset -> if (!isBusy) onDrag(dragged, offset) },
                                onDragEnd = { dragged, offset -> if (!isBusy) onDragEnd(dragged, offset) },
                                onDragCancel = onDragCancel,
                                dragCancelToken = dragCancelToken,
                                allowCoverExtraction = allowCoverExtraction,
                            )
                        }
                    }
                    AppVerticalScrollbar(
                        gridState = gridState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
    }

    if (embedded) {
        Box(modifier = modifier.fillMaxSize()) {
            panelContent()
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(EditorColors.Panel),
        ) {
            panelContent()
        }
    }
}

@Composable
private fun MaterialSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onFocusChanged: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)
    DisposableEffect(Unit) {
        onDispose { currentOnFocusChanged(false) }
    }
    val shape = EditorDimens.RadiusControl
    val borderColor by animateColorAsState(
        targetValue = if (focused) EditorColors.Accent else Color.Transparent,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "mat_search_border",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(shape)
            .background(EditorColors.InputBackground)
            .then(if (focused) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = if (focused) EditorColors.Accent else EditorColors.TextTertiary,
            modifier = Modifier.size(13.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = DesktopFontFamily,
                fontSize = 12.sp,
                color = EditorColors.TextPrimary,
            ),
            cursorBrush = SolidColor(EditorColors.Accent),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { state ->
                    focused = state.isFocused
                    currentOnFocusChanged(state.isFocused)
                }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && value.isNotEmpty()) {
                        onValueChange("")
                        true
                    } else {
                        false
                    }
                },
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = EditorColors.TextTertiary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            AppTooltip(tr("清空搜索 (Esc)")) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(EditorColors.Raised)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onValueChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = tr("清空搜索"),
                        tint = EditorColors.TextSecondary,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TabChip(
    shortLabel: String,
    fullLabel: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (selected) EditorColors.AccentSoft else Color.Transparent,
        animationSpec = AppMotion.quickTween(),
        label = "material_tab_bg",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            selected -> EditorColors.Accent
            hovered -> EditorColors.TextPrimary
            else -> EditorColors.TextSecondary
        },
        animationSpec = AppMotion.quickTween(),
        label = "material_tab_ink",
    )
    Box(modifier = modifier) {
        AppTooltip(fullLabel) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .desktopFluidScale(
                        interaction,
                        hoverScale = 1.05f,
                        pressScale = 0.96f,
                        liftDp = 0.dp,
                        dockScaleCap = 1.06f,
                    )
                    .clip(EditorDimens.RadiusControl)
                    .background(bg)
                    .cursorRevealGlass(
                        shape = EditorDimens.RadiusControl,
                        enabled = !selected,
                        tintColor = EditorColors.Accent,
                        fillPeakAlpha = if (EditorColors.isDark) 0.12f else 0.065f,
                        borderPeakAlpha = if (EditorColors.isDark) 0.48f else 0.34f,
                        minRadiusDp = 32.dp,
                        maxRadiusDp = 56.dp,
                    )
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab,
                        onClick = onClick,
                    )
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = shortLabel,
                    color = textColor,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MaterialCard(
    item: MaterialItem,
    added: Boolean,
    highlighted: Boolean,
    busy: Boolean,
    coverCache: CoverFrameCache,
    onHighlight: () -> Unit,
    onAdd: () -> Unit,
    onInsertAtPlayhead: (() -> Unit)?,
    onAddAsPip: (() -> Unit)? = null,
    onOpenSourceRange: (() -> Unit)? = null,
    onOpenFolder: (() -> Unit)?,
    onDeleteExternal: (() -> Unit)?,
    onDrag: (MaterialItem, Offset) -> Unit,
    onDragEnd: (MaterialItem, Offset) -> Unit,
    onDragCancel: () -> Unit,
    dragCancelToken: Int,
    allowCoverExtraction: Boolean = true,
) {
    var originInRoot by remember { mutableStateOf(Offset.Zero) }
    var lastDrag by remember { mutableStateOf(Offset.Zero) }
    val cardInteraction = remember { MutableInteractionSource() }
    val hovered by cardInteraction.collectIsHoveredAsState()
    val cardHoverBg by animateColorAsState(
        targetValue = if (highlighted) EditorColors.AccentSoft.copy(alpha = 0.45f) else Color.Transparent,
        animationSpec = tween(AppMotion.QuickDurationMs),
        label = "mat_card_bg",
    )
    // 优先直读已有封面图（含录播 cover.jpg 与静态图片），仅在缺失且允许抽帧时才回退 FFmpeg 抽帧
    val bitmap = if (allowCoverExtraction) {
        rememberCoverBitmap(
            cache = coverCache,
            video = item.file.takeIf { item.tab != MaterialTab.IMAGE && item.tab != MaterialTab.AUDIO && item.coverFile == null },
            still = item.coverFile,
        )
    } else {
        null
    }

    val currentOnHighlight by rememberUpdatedState(onHighlight)
    val currentOnAdd by rememberUpdatedState(onAdd)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    val language = LocalAppLanguage.current
    val cardShape = EditorDimens.RadiusControl
    val addToTailLabel = tr("添加到时间线末尾")
    ContextMenuArea(
        items = {
            buildList {
                add(ContextMenuItem(I18nCatalog.tr(language, "追加到时间线末尾")) { currentOnAdd() })
                if (onInsertAtPlayhead != null) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "在播放头处插入")) { onInsertAtPlayhead() })
                }
                if (onAddAsPip != null) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "作为画中画 / 贴纸添加")) { onAddAsPip() })
                }
                if (onOpenSourceRange != null) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "打点选段 (I/O)…")) { onOpenSourceRange() })
                }
                if (onOpenFolder != null) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "在文件夹中显示")) { onOpenFolder() })
                }
                if (onDeleteExternal != null) {
                    add(ContextMenuItem(I18nCatalog.tr(language, "删除素材副本")) { onDeleteExternal() })
                }
            }
        },
    ) {
        AppTooltip(
            text = if (added) {
                tr("已在轨道（可再次添加）· {0} · {1}\n双击或点「+」添加到时间线，拖拽可插入指定位置", item.title, item.subtitle)
            } else {
                tr("{0} · {1}\n双击或点「+」添加到时间线，拖拽可插入指定位置", item.title, item.subtitle)
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { originInRoot = it.positionInRoot() }
                    .desktopFluidScale(cardInteraction, enabled = !busy, hoverScale = 1.018f, pressScale = 0.985f, joinDock = false)
                    .clip(cardShape)
                    .background(cardHoverBg)
                    .cursorRevealGlass(
                        shape = cardShape,
                        enabled = !busy,
                        tintColor = EditorColors.Accent,
                        fillPeakAlpha = if (EditorColors.isDark) 0.11f else 0.065f,
                        borderPeakAlpha = if (EditorColors.isDark) 0.56f else 0.40f,
                        minRadiusDp = 52.dp,
                        maxRadiusDp = 104.dp,
                        radiusFactor = 0.52f,
                        drawTopEdgeCatch = true,
                    )
                    .hoverable(cardInteraction)
                    .pointerHoverIcon(if (busy) PointerIcon.Default else PointerIcon.Hand)
                    .pointerInput(item.id, busy) {
                        if (busy) return@pointerInput
                        var lastTapUptime = 0L
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                            val now = up.uptimeMillis
                            val isDouble = lastTapUptime > 0L && (now - lastTapUptime) <= viewConfiguration.doubleTapTimeoutMillis
                            if (isDouble) {
                                lastTapUptime = 0L
                                currentOnAdd()
                            } else {
                                lastTapUptime = now
                                currentOnHighlight()
                            }
                        }
                    }
                    .pointerInput(item.id, busy, dragCancelToken) {
                        if (busy) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                            val dragChange = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                                ?: return@awaitEachGesture
                            lastDrag = dragChange.position
                            currentOnDrag(item, originInRoot + dragChange.position)
                            try {
                                val completed = drag(dragChange.id) { change ->
                                    change.consume()
                                    lastDrag = change.position
                                    currentOnDrag(item, originInRoot + lastDrag)
                                }
                                val dropPos = originInRoot + lastDrag
                                lastDrag = Offset.Zero
                                if (completed) {
                                    currentOnDragEnd(item, dropPos)
                                } else {
                                    currentOnDragCancel()
                                }
                            } catch (e: CancellationException) {
                                lastDrag = Offset.Zero
                                currentOnDragCancel()
                                throw e
                            }
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(EditorDimens.RadiusControl)
                        .background(EditorColors.Track)
                        .then(
                            if (highlighted) {
                                Modifier.border(1.2.dp, EditorColors.Accent, EditorDimens.RadiusControl)
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (item.tab == MaterialTab.AUDIO) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(EditorColors.Raised),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(EditorColors.AccentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = EditorColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        Icon(
                            imageVector = if (item.tab == MaterialTab.IMAGE) Icons.Default.Image else Icons.Default.Movie,
                            contentDescription = null,
                            tint = EditorColors.TextTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (added) {
                        Text(
                            text = tr("已在轨"),
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(4.dp)
                                .clip(EditorDimens.RadiusControl)
                                .background(Color.Black.copy(alpha = 0.62f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                    if ((hovered || highlighted) && !busy) {
                        val addInteraction = remember { MutableInteractionSource() }
                        val addHovered by addInteraction.collectIsHoveredAsState()
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp),
                        ) {
                            AppTooltip(addToTailLabel) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (addHovered) EditorColors.Accent else EditorColors.OverlaySurface,
                                        )
                                        .hoverable(addInteraction)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = addToTailLabel
                                            onClick {
                                                currentOnAdd()
                                                true
                                            }
                                        }
                                        .pointerInput(item.id) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                if (!currentEvent.isPrimaryMouseOrTouch(down)) return@awaitEachGesture
                                                down.consume()
                                                val up = waitForUpOrCancellation()
                                                if (up != null) {
                                                    up.consume()
                                                    currentOnAdd()
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = addToTailLabel,
                                        tint = if (addHovered) EditorColors.OnAccent else EditorColors.TextPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (busy) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = item.title,
                        color = EditorColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = item.subtitle,
                        color = EditorColors.TextTertiary,
                        fontSize = 11.sp,
                        style = TabularNumberStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
