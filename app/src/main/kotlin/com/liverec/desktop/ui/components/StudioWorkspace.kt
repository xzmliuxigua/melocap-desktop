package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

/**
 * Shared page shell for non-editor workspaces. It deliberately does not own scrolling;
 * callers retain ownership of their existing list/detail scroll states.
 */
@Composable
fun StudioWorkspace(
    title: String,
    description: String? = null,
    breadcrumb: String? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier) {
        DesktopPageHeader(
            title = title,
            description = description,
            breadcrumb = breadcrumb,
            actions = actions,
        )
        Spacer(Modifier.height(16.dp))
        content()
    }
}

@Composable
fun StudioBreadcrumb(section: String) {
    Text(tr("工作空间 / {0}", section), fontSize = 11.sp, color = AppleColors.LabelTertiary)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudioSummary(values: List<Pair<String, String>>) {
    if (values.isEmpty()) return
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        values.forEach { (label, value) ->
            Row(
                modifier = Modifier
                    .background(AppleColors.CardBackground, com.liverec.desktop.ui.theme.AppDimens.RadiusPill)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(label, fontSize = 11.5.sp, color = AppleColors.LabelSecondary)
                Text(
                    value,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    style = TabularNumberStyle,
                )
            }
        }
    }
}
