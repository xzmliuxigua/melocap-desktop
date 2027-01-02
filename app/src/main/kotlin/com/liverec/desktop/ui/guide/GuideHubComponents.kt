package com.liverec.desktop.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.components.AppSearchField
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.appleCardSurface
import com.liverec.desktop.ui.components.cursorRevealGlass
import com.liverec.desktop.ui.components.desktopFluidScale
import com.liverec.desktop.ui.components.desktopPressScale
import com.liverec.desktop.ui.components.desktopSmoothWheelScroll
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * 设置页分区标题旁的轻量「交互引导」触发按钮。
 */
@Composable
fun InlineGuideTrigger(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = tr("交互引导"),
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pillShape = RoundedCornerShape(8.dp)
    AppTooltip(text = tr("点此让软件手把手带你操作")) {
        Row(
            modifier = modifier
                .desktopPressScale(interaction, targetScale = 0.96f)
                .clip(pillShape)
                .background(if (hovered) AppleColors.AccentSoft else AppleColors.SubPanelBackground)
                .border(
                    0.7.dp,
                    if (hovered) AppleColors.Accent.copy(alpha = 0.42f) else AppleColors.HairlineBorder,
                    pillShape,
                )
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                contentDescription = null,
                tint = if (hovered) AppleColors.Accent else AppleColors.LabelSecondary,
                modifier = Modifier.size(13.5.dp),
            )
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (hovered) AppleColors.Accent else AppleColors.LabelSecondary,
                maxLines = 1,
            )
        }
    }
}

/**
 * 嵌入「设置 → 常规与系统」的新手与功能引导中心卡片。
 */
@Composable
fun GuideHubSection(
    completedTourIds: Set<String>,
    onStartTour: (GuideTourId, GuideStartSource) -> Unit,
    onOpenUsage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .appleCardSurface(AppDimens.RadiusCard)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppleColors.AccentSoft)
                    .border(0.7.dp, AppleColors.Accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Explore,
                    contentDescription = null,
                    tint = AppleColors.Accent,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr("新手与功能引导"),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                )
                Text(
                    text = tr("哪块功能不明白，点一下让软件自动跳转并逐步高亮演示"),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppleColors.LabelSecondary,
                )
            }
        }

        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.85.dp)

        GuideHubContent(
            completedTourIds = completedTourIds,
            query = "",
            onStartTour = onStartTour,
            onOpenUsage = onOpenUsage,
        )
    }
}

/**
 * 可从设置顶栏「功能引导」随时唤起的功能引导中心弹窗。
 */
@Composable
fun GuideHubDialog(
    completedTourIds: Set<String>,
    onStartTour: (GuideTourId, GuideStartSource) -> Unit,
    onOpenUsage: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val scrollState = rememberScrollState()

    DesktopModalDialog(
        onDismissRequest = onDismiss,
        title = tr("功能交互引导中心"),
        subtitle = tr("选一个你想了解的功能，软件会自动跳转页面并逐步高亮演示"),
        width = 680.dp,
        maxHeight = 610.dp,
        modifier = Modifier.testTag("guide-hub-dialog"),
        extraFooterStart = {
            DesktopSecondaryButton(
                onClick = {
                    onDismiss()
                    onOpenUsage()
                },
            ) {
                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(tr("查看文字版手册"), fontSize = 12.sp)
            }
        },
        confirmButton = {
            DesktopPrimaryButton(onClick = onDismiss) {
                Text(tr("关闭"), fontSize = 12.sp)
            }
        },
    ) {
        AppSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = tr("搜索你想学习的功能引导…"),
            modifier = Modifier.fillMaxWidth().testTag("guide-hub-search"),
        )
        Spacer(Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .desktopSmoothWheelScroll(scrollState, pass = PointerEventPass.Main)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GuideHubContent(
                    completedTourIds = completedTourIds,
                    query = query,
                    onStartTour = { id, source ->
                        onDismiss()
                        onStartTour(id, source)
                    },
                    onOpenUsage = {
                        onDismiss()
                        onOpenUsage()
                    },
                    showUsageFooter = false,
                )
            }
            AppVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun GuideHubContent(
    completedTourIds: Set<String>,
    query: String,
    onStartTour: (GuideTourId, GuideStartSource) -> Unit,
    onOpenUsage: () -> Unit,
    showUsageFooter: Boolean = true,
) {
    val language = LocalAppLanguage.current
    val trimmed = query.trim()

    val overviewTour = GuideCatalog.overviewTour
    val overviewMatches = trimmed.isEmpty() ||
        I18nCatalog.tr(language, overviewTour.titleKey).contains(trimmed, ignoreCase = true) ||
        I18nCatalog.tr(language, overviewTour.summaryKey).contains(trimmed, ignoreCase = true) ||
        overviewTour.steps.any { step ->
            I18nCatalog.tr(language, step.titleKey).contains(trimmed, ignoreCase = true) ||
                I18nCatalog.tr(language, step.descriptionKey).contains(trimmed, ignoreCase = true)
        }

    val filteredFeatureTours = remember(trimmed, language) {
        if (trimmed.isEmpty()) {
            GuideCatalog.featureTours
        } else {
            GuideCatalog.featureTours.filter { tour ->
                I18nCatalog.tr(language, tour.titleKey).contains(trimmed, ignoreCase = true) ||
                    I18nCatalog.tr(language, tour.summaryKey).contains(trimmed, ignoreCase = true) ||
                    (tour.category != null && I18nCatalog.tr(language, tour.category.titleKey).contains(trimmed, ignoreCase = true)) ||
                    tour.steps.any { step ->
                        I18nCatalog.tr(language, step.titleKey).contains(trimmed, ignoreCase = true) ||
                            I18nCatalog.tr(language, step.descriptionKey).contains(trimmed, ignoreCase = true)
                    }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (overviewMatches) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppleColors.AccentSoft.copy(alpha = if (AppleColors.isDark) 0.52f else 0.72f))
                    .border(0.75.dp, AppleColors.Accent.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(AppleColors.Accent.copy(alpha = if (AppleColors.isDark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = overviewTour.icon,
                        contentDescription = null,
                        tint = AppleColors.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = I18nCatalog.tr(language, overviewTour.titleKey),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppleColors.LabelPrimary,
                        )
                        if (overviewTour.id.storageKey in completedTourIds) {
                            GuideLearnedBadge()
                        }
                    }
                    Text(
                        text = I18nCatalog.tr(language, overviewTour.summaryKey),
                        fontSize = 12.sp,
                        color = AppleColors.LabelSecondary,
                    )
                }
                DesktopSecondaryButton(
                    onClick = { onStartTour(overviewTour.id, GuideStartSource.SETTINGS_HUB) },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(30.dp).testTag("guide-replay-overview"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(tr("重新引导"), fontSize = 12.sp, maxLines = 1)
                }
            }
        }

        if (filteredFeatureTours.isEmpty() && !overviewMatches) {
            Text(
                text = tr("没有找到匹配的功能引导，试试换个关键词"),
                fontSize = 12.5.sp,
                color = AppleColors.LabelTertiary,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            GuideCategory.entries.forEach { category ->
                val categoryTours = filteredFeatureTours.filter { it.category == category }
                if (categoryTours.isEmpty()) return@forEach
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = I18nCatalog.tr(language, category.titleKey),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppleColors.LabelTertiary,
                    )
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val twoCols = maxWidth >= 520.dp
                        if (twoCols) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                categoryTours.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        pair.forEach { tour ->
                                            GuideTourTile(
                                                tour = tour,
                                                learned = tour.id.storageKey in completedTourIds,
                                                onClick = { onStartTour(tour.id, GuideStartSource.SETTINGS_HUB) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                categoryTours.forEach { tour ->
                                    GuideTourTile(
                                        tour = tour,
                                        learned = tour.id.storageKey in completedTourIds,
                                        onClick = { onStartTour(tour.id, GuideStartSource.SETTINGS_HUB) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showUsageFooter) {
            val usageInteraction = remember { MutableInteractionSource() }
            val usageHovered by usageInteraction.collectIsHoveredAsState()
            val footerShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(footerShape)
                    .cursorRevealGlass(
                        shape = footerShape,
                        fillPeakAlpha = if (AppleColors.isDark) 0.10f else 0.056f,
                        borderPeakAlpha = if (AppleColors.isDark) 0.42f else 0.30f,
                        minRadiusDp = 56.dp,
                        maxRadiusDp = 110.dp,
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = usageInteraction, indication = null, role = Role.Button, onClick = onOpenUsage)
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    tint = AppleColors.LabelTertiary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = tr("想看文字版排查手册？前往「使用方法」"),
                    fontSize = 12.sp,
                    color = if (usageHovered) AppleColors.Accent else AppleColors.LabelSecondary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = AppleColors.LabelTertiary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun GuideTourTile(
    tour: GuideTour,
    learned: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val language = LocalAppLanguage.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tileShape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .desktopFluidScale(interaction, hoverScale = 1.018f, pressScale = 0.985f, joinDock = false)
            .clip(tileShape)
            .background(AppleColors.SubPanelBackground.copy(alpha = if (AppleColors.isDark) 0.88f else 0.94f))
            .cursorRevealGlass(
                shape = tileShape,
                fillPeakAlpha = if (AppleColors.isDark) 0.11f else 0.06f,
                borderPeakAlpha = if (AppleColors.isDark) 0.56f else 0.44f,
                minRadiusDp = 70.dp,
                maxRadiusDp = 132.dp,
                radiusFactor = 0.48f,
                drawTopEdgeCatch = true,
            )
            .border(
                0.75.dp,
                AppleColors.HairlineBorder,
                tileShape,
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("guide-tour-tile-${tour.id.storageKey}"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(AppleColors.AccentSoft)
                .border(0.6.dp, AppleColors.Accent.copy(alpha = 0.24f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tour.icon,
                contentDescription = null,
                tint = AppleColors.Accent,
                modifier = Modifier.size(15.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = I18nCatalog.tr(language, tour.titleKey),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = tr("{0} 步", tour.steps.size),
                    style = TabularNumberStyle,
                    fontSize = 11.sp,
                    color = AppleColors.LabelTertiary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.65f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
                if (learned) {
                    GuideLearnedBadge()
                }
            }
            Text(
                text = I18nCatalog.tr(language, tour.summaryKey),
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = AppleColors.LabelSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GuideLearnedBadge() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = AppleColors.SuccessText,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = tr("已学过"),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = AppleColors.SuccessText,
            maxLines = 1,
        )
    }
}
