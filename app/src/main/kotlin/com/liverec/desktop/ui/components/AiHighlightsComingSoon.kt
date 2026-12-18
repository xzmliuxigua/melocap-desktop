package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.AppleColors

@Composable
fun AiHighlightsComingSoon(modifier: Modifier = Modifier) {
    DesktopEmptyState(
        icon = Icons.Default.AutoAwesome,
        title = tr("敬请期待"),
        subtitle = tr("AI 爆点分析将在后续版本开放"),
        modifier = modifier,
    )
}

@Composable
internal fun AiHighlightsComingSoonPanel(onDismiss: () -> Unit, docked: Boolean, modifier: Modifier) {
    if (docked) {
        Column(
            modifier = modifier.appleCardSurface(com.liverec.desktop.ui.theme.AppDimens.RadiusCard).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(tr("AI 爆点"), style = MaterialTheme.typography.titleMedium, color = AppleColors.LabelPrimary)
                DesktopGhostButton(onClick = onDismiss) { Text(tr("收起")) }
            }
            AiHighlightsComingSoon()
        }
    } else {
        DesktopModalDialog(
            onDismissRequest = onDismiss,
            title = tr("AI 爆点"),
            width = 420.dp,
            confirmButton = { DesktopSecondaryButton(onClick = onDismiss) { Text(tr("关闭")) } },
        ) {
            AiHighlightsComingSoon(Modifier.fillMaxWidth())
        }
    }
}
