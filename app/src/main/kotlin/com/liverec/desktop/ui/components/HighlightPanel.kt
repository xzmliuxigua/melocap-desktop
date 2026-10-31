package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.analysis.HighlightSuggestion

/**
 * AI 爆点建议面板（右侧抽屉）。
 *
 * 与 [com.liverec.desktop.ui.player.PlayerSettingsSheet] 同一个形态、同一个理由：
 * Compose Desktop 的 Dialog 会抢走窗口焦点，关掉之后播放器的键盘快捷键就失效了。
 *
 * @param loading 正在调模型
 * @param error 失败原因（已是中文）；与 [items] 互斥
 * @param onPreview 试看：跳到起点
 * @param onAddToEditing 加入剪辑；为 null 时不显示该按钮（播放页就是这种情况）
 */
@Composable
fun HighlightPanel(
    items: List<HighlightSuggestion>,
    loading: Boolean,
    error: String?,
    onAnalyze: () -> Unit,
    onPreview: (HighlightSuggestion) -> Unit,
    onDismiss: () -> Unit,
    onAddToEditing: ((HighlightSuggestion) -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss,
            ),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(380.dp)
                .fillMaxHeight()
                .background(Color(0xFF111827))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { }
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "AI 爆点分析",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (loading) "分析中…" else "重新分析",
                    color = if (loading) Color.White.copy(alpha = 0.35f) else Color(0xFF6366F1),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !loading, onClick = onAnalyze)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                loading -> Box(
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.width(26.dp).height(26.dp),
                        color = Color(0xFF6366F1),
                        strokeWidth = 2.dp,
                    )
                }

                error != null -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = error,
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "点右上角重试，或去「设置 → AI 分析」检查 Base URL 与 Key。",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                    )
                }

                items.isEmpty() -> Column {
                    Text(
                        text = "点「重新分析」让模型看一遍弹幕与字幕。",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 12.sp,
                    )
                }

                else -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items.forEach { item ->
                        HighlightCard(
                            item = item,
                            onPreview = { onPreview(item) },
                            onAdd = onAddToEditing?.let { add -> { add(item) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HighlightCard(
    item: HighlightSuggestion,
    onPreview: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1B2230))
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${formatClock(item.startMillis)} - ${formatClock(item.endMillis)}",
                color = Color(0xFF93C5FD),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "热度 ${item.score}",
                color = Color(0xFFFBBF24),
                fontSize = 11.sp,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.title,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (item.reason.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = item.reason,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 11.sp,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip(text = "试看", onClick = onPreview)
            onAdd?.let { ActionChip(text = "加入剪辑", onClick = it) }
        }
    }
}

@Composable
private fun ActionChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF6366F1).copy(alpha = 0.18f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(text = text, color = Color(0xFFC7D2FE), fontSize = 11.sp)
    }
}
