package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.PlaybackBoostSpeed
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.StatusColors

/**
 * 播放设置面板（右侧抽屉）。
 *
 * 为什么不用 Dialog：Compose Desktop 的 Dialog 会拿走窗口焦点，
 * 关掉之后播放器的键盘快捷键就失效了（得再点一下画面才恢复）。
 * 用覆盖层实现没有这个副作用。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerSettingsSheet(
    resizeMode: PlaybackResizeMode,
    rotation: PlaybackRotation,
    mirror: PlaybackMirrorMode,
    zoom: PlaybackZoomLevel,
    night: PlaybackNightFilter,
    warm: PlaybackWarmFilter,
    danmakuOn: Boolean,
    danmakuOpacity: DanmakuOpacity,
    danmakuArea: DanmakuArea,
    filterDuplicate: Boolean = true,
    timeDisplay: PlaybackTimeDisplayMode,
    nudgeStep: PlaybackNudgeStep,
    sleepTimer: PlaybackSleepTimer,
    abRepeatActive: Boolean,
    onResizeMode: (PlaybackResizeMode) -> Unit,
    onRotation: (PlaybackRotation) -> Unit,
    onMirror: (PlaybackMirrorMode) -> Unit,
    onZoom: (PlaybackZoomLevel) -> Unit,
    onNight: (PlaybackNightFilter) -> Unit,
    onWarm: (PlaybackWarmFilter) -> Unit,
    onDanmakuOn: (Boolean) -> Unit,
    onDanmakuOpacity: (DanmakuOpacity) -> Unit,
    onDanmakuArea: (DanmakuArea) -> Unit,
    onFilterDuplicateChange: (Boolean) -> Unit = {},
    onTimeDisplay: (PlaybackTimeDisplayMode) -> Unit,
    onNudgeStep: (PlaybackNudgeStep) -> Unit,
    onSleepTimer: (PlaybackSleepTimer) -> Unit,
    onClearAbRepeat: () -> Unit,
    onDismiss: () -> Unit,
    boostSpeed: PlaybackBoostSpeed = PlaybackBoostSpeed.BOOST_2X,
    onBoostSpeed: (PlaybackBoostSpeed) -> Unit = {},
    onOpenSubtitleStyle: (() -> Unit)? = null,
    onOpenMediaInfo: (() -> Unit)? = null,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss,
                ),
        )
        val sheetShape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(344.dp)
                .fillMaxHeight()
                .clip(sheetShape)
                .background(Color(0xEE141720))
                .border(0.8.dp, Color.White.copy(alpha = 0.14f), sheetShape)
                .pointerInput(Unit) { detectTapGestures { /* 阻止穿透而不合并内部语义 */ } }
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "播放设置",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "关闭",
                    color = EditorColors.Accent,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { onDismiss() },
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "快捷键：空格 播放/暂停 · ←→ 步进 · ↑↓ 音量 · [ ] 书签 · B 打点 · A A-B · I 属性 · F 全屏 · M 静音 · 长按画面极速",
                color = Color.White.copy(alpha = 0.42f),
                fontSize = 10.sp,
            )

            SectionTitle("画面")
            OptionRow(
                title = "填充方式",
                items = PlaybackResizeMode.entries.map { it.label },
                selectedIndex = resizeMode.ordinal,
                onPick = { onResizeMode(PlaybackResizeMode.entries[it]) },
            )
            OptionRow(
                title = "旋转",
                items = PlaybackRotation.entries.map { it.label },
                selectedIndex = rotation.ordinal,
                onPick = { onRotation(PlaybackRotation.entries[it]) },
            )
            OptionRow(
                title = "镜像",
                items = PlaybackMirrorMode.entries.map { it.label },
                selectedIndex = mirror.ordinal,
                onPick = { onMirror(PlaybackMirrorMode.entries[it]) },
            )
            OptionRow(
                title = "缩放",
                items = PlaybackZoomLevel.entries.map { it.label },
                selectedIndex = zoom.ordinal,
                onPick = { onZoom(PlaybackZoomLevel.entries[it]) },
            )

            SectionTitle("护眼")
            OptionRow(
                title = "暗光",
                items = PlaybackNightFilter.entries.map { it.label },
                selectedIndex = night.ordinal,
                onPick = { onNight(PlaybackNightFilter.entries[it]) },
            )
            OptionRow(
                title = "暖光",
                items = PlaybackWarmFilter.entries.map { it.label },
                selectedIndex = warm.ordinal,
                onPick = { onWarm(PlaybackWarmFilter.entries[it]) },
            )

            SectionTitle("弹幕")
            OptionRow(
                title = "显示弹幕",
                items = listOf("开", "关"),
                selectedIndex = if (danmakuOn) 0 else 1,
                onPick = { onDanmakuOn(it == 0) },
            )
            OptionRow(
                title = "不透明度",
                items = DanmakuOpacity.entries.map { it.label },
                selectedIndex = danmakuOpacity.ordinal,
                onPick = { onDanmakuOpacity(DanmakuOpacity.entries[it]) },
            )
            OptionRow(
                title = "占用区域",
                items = DanmakuArea.entries.map { it.label },
                selectedIndex = danmakuArea.ordinal,
                onPick = { onDanmakuArea(DanmakuArea.entries[it]) },
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(text = "刷屏去重与折叠", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
                    Text(
                        text = "连续重复弹幕合并显示 (xN)",
                        color = Color.White.copy(alpha = 0.4f),
                        fontSize = 10.sp,
                    )
                }
                androidx.compose.material3.Switch(
                    checked = filterDuplicate,
                    onCheckedChange = onFilterDuplicateChange,
                )
            }

            SectionTitle("操作")
            OptionRow(
                title = "快进/快退步长",
                items = PlaybackNudgeStep.entries.map { it.buttonText },
                selectedIndex = nudgeStep.ordinal,
                onPick = { onNudgeStep(PlaybackNudgeStep.entries[it]) },
            )
            OptionRow(
                title = "按住倍速（长按画面）",
                items = PlaybackBoostSpeed.entries.map { it.label },
                selectedIndex = boostSpeed.ordinal,
                onPick = { onBoostSpeed(PlaybackBoostSpeed.entries[it]) },
            )
            OptionRow(
                title = "时间显示",
                items = PlaybackTimeDisplayMode.entries.map { it.label },
                selectedIndex = timeDisplay.ordinal,
                onPick = { onTimeDisplay(PlaybackTimeDisplayMode.entries[it]) },
            )
            OptionRow(
                title = "睡眠定时",
                items = PlaybackSleepTimer.entries.map { it.label },
                selectedIndex = sleepTimer.ordinal,
                onPick = { onSleepTimer(PlaybackSleepTimer.entries[it]) },
            )

            if (onOpenSubtitleStyle != null || onOpenMediaInfo != null) {
                SectionTitle("工具")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    onOpenSubtitleStyle?.let { openStyle ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable {
                                    onDismiss()
                                    openStyle()
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("字幕视觉样式", color = EditorColors.TextPrimary, fontSize = 11.sp)
                        }
                    }
                    onOpenMediaInfo?.let { openInfo ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable {
                                    onDismiss()
                                    openInfo()
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("视频属性信息", color = EditorColors.TextPrimary, fontSize = 11.sp)
                        }
                    }
                }
            }

            if (abRepeatActive) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(StatusColors.Queued.copy(alpha = 0.14f))
                        .clickable { onClearAbRepeat() }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("清除 A-B 循环区间", color = StatusColors.Queued, fontSize = 12.sp)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
    Spacer(modifier = Modifier.height(10.dp))
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.5f),
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
    )
    Spacer(modifier = Modifier.height(6.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionRow(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(text = title, color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
        Spacer(modifier = Modifier.height(5.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .height(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            if (selected) EditorColors.Accent.copy(alpha = 0.28f)
                            else Color.White.copy(alpha = 0.07f),
                        )
                        .clickable { onPick(index) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        color = if (selected) EditorColors.TextPrimary else Color.White.copy(alpha = 0.7f),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
