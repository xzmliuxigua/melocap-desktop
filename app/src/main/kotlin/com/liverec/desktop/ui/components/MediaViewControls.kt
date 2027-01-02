package com.liverec.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.screens.MediaLoadState
import com.liverec.desktop.ui.screens.MediaViewMode
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
internal fun CompactViewSelector(mode: MediaViewMode, onChange: (MediaViewMode) -> Unit) {
    val labels = LocalAppStrings.current.library
    val entries = MediaViewMode.entries
    val slotWidth = 33.dp
    val selectedIndex = resolveSegmentedIndex(entries.size, entries.indexOf(mode))
    val indicatorOffsetState = animateDpAsState(
        targetValue = slotWidth * selectedIndex,
        animationSpec = AppMotion.ControlSpring,
        label = "compact_view_indicator",
    )
    val shape = RoundedCornerShape(6.dp)
    DockScope(preset = DockPreset.CompactToolbar) { viewDock ->
        Box(
            modifier = Modifier
                .clip(AppDimens.RadiusControl)
                .background(AppleColors.SurfaceElevated)
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusControl)
                .padding(3.dp)
                .dockPointerTrack(viewDock),
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(indicatorOffsetState.value.roundToPx(), 0) }
                    .size(slotWidth, 28.dp)
                    .clip(shape)
                    .background(AppleColors.CardBackground)
                    .border(0.6.dp, AppleColors.HairlineBorder, shape),
            )
            Row {
                entries.forEach { option ->
                    val active = mode == option
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val focused by interaction.collectIsFocusedAsState()
                    val grid = option == MediaViewMode.Grid
                    val label = if (grid) labels.viewGrid else labels.viewList
                    val iconTint by animateColorAsState(
                        targetValue = when {
                            active -> AppleColors.Accent
                            hovered -> AppleColors.LabelPrimary
                            else -> AppleColors.LabelSecondary
                        },
                        animationSpec = AppMotion.quickTween(),
                        label = "compact_view_tint_${option.name}",
                    )
                    AppTooltip(label) {
                        Box(
                            modifier = Modifier
                                .size(slotWidth, 28.dp)
                                .testTag("view-mode:${option.name}")
                                .desktopFluidScale(
                                    interaction,
                                    hoverScale = 1.12f,
                                    pressScale = 0.92f,
                                    liftDp = 0.dp,
                                    dockScaleCap = 1.14f,
                                )
                                .clip(shape)
                                .background(
                                    animateHoverWash(
                                        hovered = hovered && !active,
                                        lightAlpha = 0.04f,
                                        darkAlpha = 0.06f,
                                    ),
                                )
                                .keyboardFocusRing(focused, shape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .semantics { selected = active }
                                .clickable(interaction, indication = null, role = Role.Tab) { onChange(option) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (grid) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                                contentDescription = label,
                                tint = iconTint,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MediaViewSelector(mode: MediaViewMode, onChange: (MediaViewMode) -> Unit) {
    val ls = LocalAppStrings.current.library
    val gridLabel = ls.viewGrid
    val listLabel = ls.viewList
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val minSlotWidth = when (ls.language) {
        AppLanguage.ZH_CN, AppLanguage.ZH_TW, AppLanguage.KO -> 68.dp
        AppLanguage.EN, AppLanguage.JA, AppLanguage.ES, AppLanguage.FR, AppLanguage.DE -> 82.dp
        AppLanguage.RU -> 96.dp
    }
    val measuredSlotWidth = remember(gridLabel, listLabel, density) {
        val style = TextStyle(
            fontFamily = DesktopFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        val maxTextPx = maxOf(
            textMeasurer.measure(AnnotatedString(gridLabel), style = style).size.width,
            textMeasurer.measure(AnnotatedString(listLabel), style = style).size.width,
        )
        with(density) { maxTextPx.toDp() } + 34.dp
    }
    DesktopSegmentedControl(
        options = MediaViewMode.entries,
        selected = mode,
        labelFor = { if (it == MediaViewMode.Grid) gridLabel else listLabel },
        onSelect = onChange,
        iconFor = { if (it == MediaViewMode.Grid) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList },
        slotWidth = maxOf(minSlotWidth, measuredSlotWidth),
    )
}

internal enum class MediaLoadKind { LIBRARY, EXPORT }

@Composable
internal fun MediaLoadPanel(
    state: MediaLoadState,
    kind: String,
    error: Throwable?,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
    onClear: () -> Unit,
    loadKind: MediaLoadKind? = null,
    emptyAction: (@Composable () -> Unit)? = null,
) {
    val strings = LocalAppStrings.current
    val ls = strings.library
    val resolvedKind = loadKind ?: when {
        kind == "录播" -> MediaLoadKind.LIBRARY
        kind == "作品" || kind == "导出作品" -> MediaLoadKind.EXPORT
        else -> null
    }
    val isRecordingKind = resolvedKind == MediaLoadKind.LIBRARY
    val isExportKind = resolvedKind == MediaLoadKind.EXPORT

    when (state) {
        MediaLoadState.Loading -> DesktopStatePanel(DesktopContentState.Loading, modifier)
        MediaLoadState.Error -> {
            val errorTitle = when {
                isRecordingKind -> ls.loadErrorLibraryTitle
                isExportKind -> ls.loadErrorExportTitle
                ls.language == AppLanguage.ZH_CN -> "无法读取$kind"
                else -> ls.loadErrorExportTitle
            }
            val errorMessage = error?.message?.takeIf { it.isNotBlank() } ?: ls.loadErrorDefaultSubtitle
            DesktopStatePanel(
                state = DesktopContentState.Error(
                    title = errorTitle,
                    message = errorMessage,
                    retryLabel = strings.actionRetry,
                ),
                modifier = modifier,
                onRetry = onRetry,
            )
        }
        MediaLoadState.NoMatch -> {
            val noMatchTitle = when {
                isRecordingKind -> ls.noMatchLibraryTitle
                isExportKind -> ls.noMatchExportTitle
                ls.language == AppLanguage.ZH_CN -> "没有符合条件的$kind"
                else -> ls.noMatchExportTitle
            }
            DesktopStatePanel(
                state = DesktopContentState.Empty(Icons.Default.SearchOff, noMatchTitle, ls.noMatchSubtitle),
                modifier = modifier,
                action = {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(ls.actionClearFilter)
                    }
                },
            )
        }
        MediaLoadState.Empty -> {
            val emptyTitle = if (isRecordingKind) ls.emptyLibraryTitle else ls.emptyExportTitle
            val emptySubtitle = if (isRecordingKind) ls.emptyLibrarySubtitle else ls.emptyExportSubtitle
            DesktopStatePanel(
                state = DesktopContentState.Empty(Icons.Default.VideoLibrary, emptyTitle, emptySubtitle),
                modifier = modifier,
                action = emptyAction,
            )
        }
        MediaLoadState.Ready -> Unit
    }
}

/** Honest placeholder: it never substitutes a stock picture for actual media. */
@Composable
internal fun MediaThumbnailPlaceholder(loading: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val ls = LocalAppStrings.current.library
    Column(
        modifier.background(AppleColors.SurfaceElevated).padding(8.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = AppleColors.Accent, strokeWidth = 2.dp)
            Text(ls.thumbnailGenerating, color = AppleColors.LabelSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        } else {
            Icon(Icons.Default.VideoLibrary, null, Modifier.size(20.dp), tint = AppleColors.LabelSecondary)
            Text(ls.thumbnailUnavailable, color = AppleColors.LabelSecondary, fontSize = 11.sp, lineHeight = 16.sp)
            TextButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                modifier = Modifier.height(26.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(ls.retryThumbnail, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
    }
}

/**
 * 统一的高对比度视频时长角标（带时钟图标 + 等宽粗体数字），用于媒体库/导出/剪辑草稿封面及详情栏。
 */
@Composable
internal fun VideoDurationBadge(
    text: String,
    onImage: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val isDark = AppleColors.isDark
    val shape = RoundedCornerShape(if (compact) 5.dp else 7.dp)
    val bg = when {
        onImage -> DarkAppColors.windowBackground.copy(alpha = 0.88f)
        isDark -> AppleColors.SurfaceElevated
        else -> AppleColors.CardBackground.copy(alpha = 0.96f)
    }
    val border = when {
        onImage -> Color.White.copy(alpha = 0.24f)
        isDark -> Color.White.copy(alpha = 0.20f)
        else -> AppleColors.HairlineBorderLight
    }
    val ink = if (onImage) Color.White else AppleColors.LabelPrimary
    val iconTint = if (onImage) Color.White.copy(alpha = 0.92f) else AppleColors.Accent
    Row(
        modifier = modifier
            .shadow(
                elevation = if (onImage) 3.dp else 1.5.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (onImage) 0.35f else 0.12f),
                spotColor = Color.Black.copy(alpha = if (onImage) 0.45f else 0.16f),
            )
            .clip(shape)
            .background(bg)
            .border(width = 0.85.dp, color = border, shape = shape)
            .padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 2.5.dp else 3.5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Schedule,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(if (compact) 11.dp else 13.dp),
        )
        Text(
            text = text,
            fontSize = if (compact) 11.5.sp else 13.sp,
            fontWeight = FontWeight.Bold,
            color = ink,
            style = TabularNumberStyle,
            maxLines = 1,
        )
    }
}

/** Shared content-list language; file/session ownership stays in each screen's callbacks. */
@Composable
internal fun MediaListItem(
    title: String,
    description: String,
    metadata: String,
    thumbnail: ImageBitmap?,
    thumbnailLoading: Boolean,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
    onRetryThumbnail: () -> Unit,
    modifier: Modifier = Modifier,
    playable: Boolean = true,
    detailLabel: String = LocalAppStrings.current.library.listItemDetail,
    onActivate: () -> Unit = onDetail,
    durationLabel: String? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
) {
    val ls = LocalAppStrings.current.library
    val isDark = AppleColors.isDark
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val activeSelected = selectionMode && selected
    val bg by animateColorAsState(
        targetValue = when {
            activeSelected -> AppleColors.AccentSoft.copy(alpha = if (isDark) 0.58f else 0.78f)
            hovered -> AppleColors.CardHover
            else -> AppleColors.CardBackground
        },
        animationSpec = AppMotion.quickTween(),
        label = "media_list_item_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            activeSelected -> AppleColors.Accent.copy(alpha = 0.68f)
            hovered -> AppleColors.HairlineBorderLight
            else -> AppleColors.HairlineBorder
        },
        animationSpec = AppMotion.quickTween(),
        label = "media_list_item_border",
    )
    val effectiveOnClick = if (selectionMode && onToggleSelect != null) onToggleSelect else onActivate

    Row(
        modifier
            .fillMaxWidth()
            .desktopPressScale(interaction, targetScale = 0.992f)
            .luminous3dCard(
                shape = AppDimens.RadiusCard,
                accentColor = AppleColors.Accent,
                selected = activeSelected,
                maxTiltX = 2.2f,
                maxTiltY = 2.6f,
                liftDp = 2.dp,
                scaleBoost = 0.006f,
                showStarGlint = false,
                idleBreathEnabled = false,
                ambientSeed = title,
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics {
                contentDescription = "$title · $description"
                this[SemanticsProperties.Text] = listOf(AnnotatedString("$title · $description"))
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = effectiveOnClick,
            )
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            val checkShape = RoundedCornerShape(6.dp)
            val checkFill by animateColorAsState(
                targetValue = if (selected) AppleColors.Accent else AppleColors.SurfaceElevated.copy(alpha = 0.65f),
                animationSpec = AppMotion.quickTween(),
                label = "media_list_item_check_bg",
            )
            val checkBorder by animateColorAsState(
                targetValue = if (selected) AppleColors.Accent else AppleColors.HairlineBorderLight,
                animationSpec = AppMotion.quickTween(),
                label = "media_list_item_check_border",
            )
            AppTooltip(ls.selectionToggleTooltip) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(checkShape)
                        .background(checkFill)
                        .border(1.dp, checkBorder, checkShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = if (isDark) DarkAppColors.windowBackground else Color.White,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
        Box(Modifier.width(128.dp).height(78.dp).clip(AppDimens.RadiusControl)) {
            if (thumbnail != null) Image(thumbnail, ls.thumbnailSemanticDesc, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else MediaThumbnailPlaceholder(thumbnailLoading, onRetryThumbnail, Modifier.fillMaxSize())
            if (!durationLabel.isNullOrBlank()) {
                VideoDurationBadge(
                    text = durationLabel,
                    onImage = thumbnail != null,
                    compact = true,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AppTooltip(title) {
                Text(
                    title,
                    color = AppleColors.LabelPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                description,
                color = AppleColors.LabelSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                metadata,
                color = AppleColors.LabelSecondary,
                style = TabularNumberStyle,
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
        }
        if (!selectionMode) {
            AppTooltip(ls.listItemPlayTooltip) {
                IconButton(
                    onClick = onPlay,
                    enabled = playable,
                    modifier = Modifier.size(32.dp).pointerHoverIcon(if (playable) PointerIcon.Hand else PointerIcon.Default),
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        ls.listItemPlayTooltip,
                        tint = if (playable) AppleColors.Accent else AppleColors.LabelTertiary,
                    )
                }
            }
            DesktopSecondaryButton(onClick = onDetail, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(detailLabel, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}
