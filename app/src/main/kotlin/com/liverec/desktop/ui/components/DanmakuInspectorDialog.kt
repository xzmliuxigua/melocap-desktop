package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DanmakuInspectorDialog(
    sessionDir: File,
    onDismissRequest: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var danmakuList by remember { mutableStateOf<List<DanmakuItem>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedKindFilter by remember { mutableStateOf<DanmakuKind?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()

    // 异步加载弹幕
    LaunchedEffect(sessionDir) {
        loading = true
        withContext(Dispatchers.IO) {
            val jsonlFile = File(sessionDir, "danmaku.jsonl")
            val items = mutableListOf<DanmakuItem>()
            if (jsonlFile.exists() && jsonlFile.length() > 0) {
                try {
                    BufferedReader(InputStreamReader(FileInputStream(jsonlFile), Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val l = line?.trim() ?: continue
                            if (l.isEmpty()) continue
                            try {
                                val obj = JSONObject(l)
                                items += DanmakuItem(
                                    atMillis = obj.optLong("t", 0L),
                                    text = obj.optString("x", ""),
                                    user = obj.optString("u", ""),
                                    uid = obj.optLong("i", 0L),
                                    kind = DanmakuKind.fromKey(obj.optString("k", "chat")),
                                    medalName = obj.optString("m").takeIf { it.isNotBlank() },
                                    medalLevel = obj.optInt("l", 0),
                                    price = obj.optInt("p", 0),
                                )
                            } catch (_: Exception) {}
                        }
                    }
                } catch (e: Exception) {
                    errorMessage = "读取弹幕文件失败：${e.message}"
                }
            } else {
                errorMessage = "未在该场次目录找到 danmaku.jsonl 文件"
            }
            danmakuList = items
        }
        loading = false
    }

    // 过滤弹幕
    val filteredDanmaku = remember(danmakuList, searchQuery, selectedKindFilter) {
        danmakuList.filter { item ->
            val matchKind = selectedKindFilter == null || item.kind == selectedKindFilter
            val matchSearch = searchQuery.isBlank() ||
                item.text.contains(searchQuery, ignoreCase = true) ||
                item.user.contains(searchQuery, ignoreCase = true) ||
                (item.medalName?.contains(searchQuery, ignoreCase = true) == true)
            matchKind && matchSearch
        }
    }

    // 统计指标
    val totalCount = danmakuList.size
    val uniqueUsers = remember(danmakuList) { danmakuList.map { it.user }.distinct().size }
    val maxTimestampMs = remember(danmakuList) { danmakuList.maxOfOrNull { it.atMillis } ?: 0L }
    val topUsers = remember(danmakuList) {
        danmakuList.groupingBy { it.user }.eachCount()
            .entries.sortedByDescending { it.value }.take(5)
    }

    // 按分钟分桶计算热度（最多取前 60 个桶或根据时长自适应）
    val minuteBuckets = remember(danmakuList, maxTimestampMs) {
        if (danmakuList.isEmpty()) emptyList()
        else {
            val totalMinutes = ((maxTimestampMs / 60000L) + 1).coerceAtLeast(1L).toInt().coerceAtMost(120)
            val counts = IntArray(totalMinutes)
            danmakuList.forEach { item ->
                val min = (item.atMillis / 60000L).toInt()
                if (min in 0 until totalMinutes) {
                    counts[min]++
                }
            }
            val maxCount = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
            counts.mapIndexed { index, count ->
                MinuteDensity(
                    minute = index,
                    count = count,
                    ratio = count.toFloat() / maxCount,
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.9f)
                .clip(RoundedCornerShape(16.dp)),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 顶部标题与关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timeline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column {
                            Text(
                                text = "弹幕时光机与统计检视器",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "目录：${sessionDir.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { DesktopUtils.openDirectory(sessionDir) },
                        ) {
                            Icon(imageVector = Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("打开目录")
                        }
                        IconButton(onClick = onDismissRequest) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "关闭")
                        }
                    }
                }

                // 指标看板
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatTile("弹幕总数", "$totalCount 条", Icons.Default.Chat)
                    VerticalDivider(modifier = Modifier.height(36.dp))
                    StatTile("互动用户数", "$uniqueUsers 人", Icons.Default.People)
                    VerticalDivider(modifier = Modifier.height(36.dp))
                    StatTile("录播覆盖时长", Format.formatDuration(maxTimestampMs / 1000), Icons.Default.Schedule)
                    if (topUsers.isNotEmpty()) {
                        VerticalDivider(modifier = Modifier.height(36.dp))
                        Column(horizontalAlignment = Alignment.Start) {
                            Text("发弹幕榜首", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${topUsers.first().key} (${topUsers.first().value}条)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 分钟级弹幕热度直方图
                if (minuteBuckets.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "高能弹幕密度波形图 (每分钟)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "波峰表示全场互动名场面/打赏高峰",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            minuteBuckets.forEach { bucket ->
                                val heightDp = (bucket.ratio * 40).coerceAtLeast(3f).dp
                                val isPeak = bucket.ratio > 0.75f
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(heightDp)
                                        .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                        .background(
                                            if (isPeak) MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f + bucket.ratio * 0.6f)
                                        )
                                        .clickable {
                                            searchQuery = ""
                                            val targetIndex = danmakuList.indexOfFirst { (it.atMillis / 60000L).toInt() == bucket.minute }
                                            if (targetIndex >= 0) {
                                                coroutineScope.launch {
                                                    listState.animateScrollToItem(targetIndex)
                                                }
                                            }
                                        },
                                )
                            }
                        }
                    }
                }

                // 筛选与搜索
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("搜索弹幕内容、用户名或粉丝牌") },
                        leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(imageVector = Icons.Default.Clear, contentDescription = "清空")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedKindFilter == null,
                            onClick = { selectedKindFilter = null },
                            label = { Text("全部") },
                        )
                        DanmakuKind.entries.filter { it != DanmakuKind.OTHER }.forEach { kind ->
                            FilterChip(
                                selected = selectedKindFilter == kind,
                                onClick = { selectedKindFilter = if (selectedKindFilter == kind) null else kind },
                                label = { Text(kindLabel(kind)) },
                            )
                        }
                    }
                }

                // 弹幕列表区
                if (loading) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (errorMessage != null) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(errorMessage ?: "", color = MaterialTheme.colorScheme.error)
                    }
                } else if (filteredDanmaku.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text("未找到匹配的弹幕内容", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(
                        "共匹配 ${filteredDanmaku.size} 条弹幕",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp)),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        items(filteredDanmaku) { item ->
                            DanmakuRow(item)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(title: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DanmakuRow(item: DanmakuItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 时间戳
        Text(
            text = formatTimestamp(item.atMillis),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(68.dp),
        )

        // 勋章/等级标签
        if (!item.medalName.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = "${item.medalName} ${item.medalLevel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        // 用户名
        Text(
            text = item.user,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )

        // 分隔
        Text(
            text = "：",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // 弹幕正文
        Text(
            text = item.text,
            style = MaterialTheme.typography.bodyMedium,
            color = when (item.kind) {
                DanmakuKind.SUPER_CHAT -> MaterialTheme.colorScheme.error
                DanmakuKind.GIFT -> MaterialTheme.colorScheme.tertiary
                DanmakuKind.MEMBER -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.weight(1f),
        )
    }
}

private data class MinuteDensity(
    val minute: Int,
    val count: Int,
    val ratio: Float,
)

private fun kindLabel(kind: DanmakuKind): String = when (kind) {
    DanmakuKind.CHAT -> "普通聊天"
    DanmakuKind.GIFT -> "礼物"
    DanmakuKind.SUPER_CHAT -> "醒目留言"
    DanmakuKind.MEMBER -> "大航海/舰长"
    DanmakuKind.OTHER -> "其他"
}

private fun formatTimestamp(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format("%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}
