package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.theme.AppleColors

@Composable
fun AiHighlightsComingSoon(modifier: Modifier = Modifier) {
    DesktopEmptyState(
        icon = Icons.Default.AutoAwesome,
        title = "敬请期待",
        subtitle = "AI 爆点分析将在后续版本开放",
        modifier = modifier,
    )
}

@Composable
internal fun AiHighlightsComingSoonPanel(onDismiss: () -> Unit, docked: Boolean, modifier: Modifier) {
    if (docked) {
        Surface(modifier, color = AppleColors.CardBackground) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("AI 爆点", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss) { Text("收起") }
                }
                AiHighlightsComingSoon()
            }
        }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text("AI 爆点") },
            text = { AiHighlightsComingSoon() },
            confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
    }
}
