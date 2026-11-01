package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel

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
    timeDisplay: PlaybackTimeDisplayMode,
    nudgeStep: PlaybackNudgeStep,
    sleepTimer: PlaybackSleepTimer,
    abRepeatActive: Boolean,
    subtitleStyle: com.liverec.desktop.translate.SubtitleStyle = com.liverec.desktop.translate.SubtitleStyle.DEFAULT,
    onResizeMode: (PlaybackResizeMode) -> Unit,
    onRotation: (PlaybackRotation) -> Unit,
    onMirror: (PlaybackMirrorMode) -> Unit,
    onZoom: (PlaybackZoomLevel) -> Unit,
    onNight: (PlaybackNightFilter) -> Unit,
    onWarm: (PlaybackWarmFilter) -> Unit,
    onDanmakuOn: (Boolean) -> Unit,
    onDanmakuOpacity: (DanmakuOpacity) -> Unit,
    onDanmakuArea: (DanmakuArea) -> Unit,
    onSubtitleStyleChange: (com.liverec.desktop.translate.SubtitleStyle) -> Unit = {},
    onTimeDisplay: (PlaybackTimeDisplayMode) -> Unit,
    onNudgeStep: (PlaybackNudgeStep) -> Unit,
    onSleepTimer: (PlaybackSleepTimer) -> Unit,
    onClearAbRepeat: () -> Unit,
    onDismiss: () -> Unit,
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
                .width(340.dp)
                .fillMaxHeight()
                .background(Color(0xFF111827))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { /* 吞掉点击，别让遮罩收走 */ }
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
                    color = Color(0xFF818CF8),
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { onDismiss() },
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "快捷键：空格 播放/暂停 · ←→ 步进 · ↑↓ 音量 · B 书签 · A 标记 A-B · F 全屏 · M 静音",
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

            SectionTitle("字幕样式")
            OptionRow(
                title = "字号大小",
                items = com.liverec.desktop.translate.SubtitleStyle.SIZE_OPTIONS,
                selectedIndex = subtitleStyle.sizeIndex,
                onPick = { onSubtitleStyleChange(subtitleStyle.copy(sizeIndex = it)) },
            )
            OptionRow(
                title = "字体颜色",
                items = com.liverec.desktop.translate.SubtitleStyle.COLOR_OPTIONS,
                selectedIndex = subtitleStyle.colorIndex,
                onPick = { onSubtitleStyleChange(subtitleStyle.copy(colorIndex = it)) },
            )
            OptionRow(
                title = "背景衬底",
                items = com.liverec.desktop.translate.SubtitleStyle.BG_OPTIONS,
                selectedIndex = subtitleStyle.bgIndex,
                onPick = { onSubtitleStyleChange(subtitleStyle.copy(bgIndex = it)) },
            )
            OptionRow(
                title = "垂直位置",
                items = com.liverec.desktop.translate.SubtitleStyle.POSITION_OPTIONS,
                selectedIndex = subtitleStyle.positionIndex,
                onPick = { onSubtitleStyleChange(subtitleStyle.copy(positionIndex = it)) },
            )

            SectionTitle("操作")
            OptionRow(
                title = "快进/快退步长",
                items = PlaybackNudgeStep.entries.map { it.buttonText },
                selectedIndex = nudgeStep.ordinal,
                onPick = { onNudgeStep(PlaybackNudgeStep.entries[it]) },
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

            if (abRepeatActive) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                        .clickable { onClearAbRepeat() }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("清除 A-B 循环区间", color = Color(0xFFFCD34D), fontSize = 12.sp)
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
                            if (selected) Color(0xFF6366F1).copy(alpha = 0.28f)
                            else Color.White.copy(alpha = 0.07f),
                        )
                        .clickable { onPick(index) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        color = if (selected) Color(0xFFC7D2FE) else Color.White.copy(alpha = 0.7f),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
