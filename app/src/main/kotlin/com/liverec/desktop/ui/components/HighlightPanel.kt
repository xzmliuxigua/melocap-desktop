package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.analysis.HighlightSuggestion
import com.liverec.desktop.analysis.HighlightTemplate
import com.liverec.desktop.ui.Format

/** 面板宽度。调用方要在它出现时让出这么多宽度，所以对外公开。 */
val HIGHLIGHT_PANEL_WIDTH = 360.dp

/**
 * AI 爆点建议面板（右侧停靠栏）。
 *
 * ## 为什么是「停靠」而不是「浮层」
 *
 * 早期版本是「全屏半透明遮罩 + 悬浮抽屉」，遮罩把整个播放画面压暗了 ——
 * 而用户点开爆点建议的目的恰恰是**边看边挑**：看到一条建议想立刻对照画面确认，
 * 遮罩一压就什么都看不清了。现在它只是一个普通布局元素，由调用方放进 `Row`，
 * 画面用 `weight(1f)` 让出宽度，**一个像素都不重叠**。
 *
 * 这也顺带解决了点击穿透：没有遮罩，就不需要「点外面关闭」那层，播放器的
 * 键盘快捷键也不会被挡住。关闭靠右上角那颗 ×。
 *
 * 宽度 360dp 的理由：它是从画面里**切**出来的，不是浮在上面。窗口最小宽度
 * 980dp 时画面还剩 620dp，16:9 下高度够用。
 *
 * @param loading 正在调模型
 * @param error 失败原因（已是中文）；与 [items] 互斥
 * @param onPreview 试看：跳到起点
 * @param onAddToEditing 加入剪辑；为 null 时不显示该按钮（播放页就是这种情况）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HighlightPanel(
    items: List<HighlightSuggestion>,
    loading: Boolean,
    error: String?,
    onAnalyze: (HighlightTemplate) -> Unit,
    onPreview: (HighlightSuggestion) -> Unit,
    onDismiss: () -> Unit,
    onAddToEditing: ((HighlightSuggestion) -> Unit)? = null,
) {
    var selectedTemplate by remember { mutableStateOf(HighlightTemplate.DEFAULT) }

    Column(
        modifier = Modifier
            .width(HIGHLIGHT_PANEL_WIDTH)
            .fillMaxHeight()
            .background(Color(0xFF111827))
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (loading) "分析中…" else "重新分析",
                    color = if (loading) Color.White.copy(alpha = 0.35f) else Color(0xFF6366F1),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !loading) { onAnalyze(selectedTemplate) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                // 没有遮罩了，关闭必须有个明确的落点
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "收起",
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // 视频风格模板选择器
        Column(modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) {
            Text(
                text = "切片视频风格模板：",
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                HighlightTemplate.entries.forEach { tmpl ->
                    val isSel = selectedTemplate == tmpl
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSel) Color(0xFF6366F1).copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f))
                            .border(
                                0.6.dp,
                                if (isSel) Color(0xFF6366F1) else Color.Transparent,
                                RoundedCornerShape(6.dp),
                            )
                            .clickable { selectedTemplate = tmpl }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = tmpl.title,
                            fontSize = 11.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSel) Color(0xFF818CF8) else Color.White.copy(alpha = 0.7f),
                        )
                    }
                }
            }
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

@Composable
private fun HighlightCard(
    item: HighlightSuggestion,
    onPreview: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    var added by remember(item) { mutableStateOf(false) }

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
                text = "${Format.formatClock(item.startMillis)} - ${Format.formatClock(item.endMillis)}",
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
            onAdd?.let { add ->
                if (added) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF059669).copy(alpha = 0.2f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(text = "✓ 已添加", color = Color(0xFF6EE7B7), fontSize = 11.sp)
                    }
                } else {
                    ActionChip(text = "加入剪辑", onClick = {
                        added = true
                        add()
                    })
                }
            }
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
