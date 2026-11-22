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
    Text("工作空间 / $section", fontSize = 11.sp, color = AppleColors.LabelTertiary)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudioSummary(values: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
        FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            values.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, fontSize = 11.sp, color = AppleColors.LabelSecondary, modifier = Modifier.alignByBaseline())
                    Text(value, fontSize = 12.sp, fontWeight = FontWeight.Normal,
                        color = AppleColors.LabelPrimary, style = TabularNumberStyle, modifier = Modifier.alignByBaseline())
                }
            }
        }
        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
    }
}
