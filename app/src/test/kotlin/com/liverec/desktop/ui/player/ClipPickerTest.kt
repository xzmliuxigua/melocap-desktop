package com.liverec.desktop.ui.player

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

class ClipPickerTest {

    @Test
    fun `undone removes the most recently marked range instead of chronologically last range`() {
        // 先标后半段 [10s..20s]，再标前半段 [2s..5s]
        val state = ClipPickState()
            .markedAt(10_000L)
            .markedAt(20_000L)
            .markedAt(2_000L)
            .markedAt(5_000L)

        // ranges 按时间排序展示：[2s..5s, 10s..20s]
        assertEquals(
            listOf(ClipRange(2_000L, 5_000L), ClipRange(10_000L, 20_000L)),
            state.ranges,
        )

        // 撤销应撤回最近标记的 [2s..5s]，保留先标的 [10s..20s]
        val afterFirstUndo = state.undone()
        assertEquals(listOf(ClipRange(10_000L, 20_000L)), afterFirstUndo.ranges)

        // 再次撤销才移除 [10s..20s]
        val afterSecondUndo = afterFirstUndo.undone()
        assertTrue(afterSecondUndo.ranges.isEmpty())
    }

    @Test
    fun `undone cancels pendingStart first without losing existing mark history`() {
        val state = ClipPickState()
            .markedAt(20_000L)
            .markedAt(30_000L)
            .markedAt(5_000L)
            .markedAt(8_000L)
            .markedAt(12_000L) // pendingStart

        assertEquals(12_000L, state.pendingStart)

        val cancelPending = state.undone()
        assertNull(cancelPending.pendingStart)
        assertEquals(
            listOf(ClipRange(5_000L, 8_000L), ClipRange(20_000L, 30_000L)),
            cancelPending.ranges,
        )

        // 取消 pendingStart 后的下一次撤销仍撤回最近完成的 [5s..8s]
        val undoLastRange = cancelPending.undone()
        assertEquals(listOf(ClipRange(20_000L, 30_000L)), undoLastRange.ranges)
    }

    @Test
    fun `removeAt keeps markHistory aligned and duplicate ranges undo one occurrence at a time`() {
        val state = ClipPickState()
            .markedAt(10_000L).markedAt(15_000L)
            .markedAt(2_000L).markedAt(4_000L)
            .markedAt(2_000L).markedAt(4_000L) // 重复区间

        assertEquals(3, state.ranges.size)

        // 撤回一次只删掉一个重复的 [2s..4s]
        val afterUndoOne = state.undone()
        assertEquals(
            listOf(ClipRange(2_000L, 4_000L), ClipRange(10_000L, 15_000L)),
            afterUndoOne.ranges,
        )

        // 手动删除排序后下标 0 的 [2s..4s]，再撤销应撤回剩下的 [10s..15s]
        val afterManualRemove = afterUndoOne.removeAt(0)
        assertEquals(listOf(ClipRange(10_000L, 15_000L)), afterManualRemove.ranges)
        assertTrue(afterManualRemove.undone().ranges.isEmpty())
    }

    @Test
    fun `shouldClearPendingSeek clears on target arrival or large external jump without premature unlock`() {
        // 发起寻帧前播放头在 10s，目标 50s；正常播进 10.5s 仍在原地误差内，保持 pending 不回闪
        assertFalse(
            shouldClearPendingSeek(
                pendingTargetMs = 50_000L,
                pendingOriginPlayheadMs = 10_000L,
                currentPlayheadMs = 10_500L,
            ),
        )

        // 落到目标 2s 容差内，立刻解除
        assertTrue(
            shouldClearPendingSeek(
                pendingTargetMs = 50_000L,
                pendingOriginPlayheadMs = 10_000L,
                currentPlayheadMs = 48_500L,
            ),
        )

        // 稀疏关键帧导致实际落在 43s（距目标 7s > 2s），但已相对起点 10s 大幅跳变，立刻解除不卡死
        assertTrue(
            shouldClearPendingSeek(
                pendingTargetMs = 50_000L,
                pendingOriginPlayheadMs = 10_000L,
                currentPlayheadMs = 43_000L,
            ),
        )

        // 用户中途按快捷键回退到 3s，相对起点跳变 > 2s，同样立刻解除
        assertTrue(
            shouldClearPendingSeek(
                pendingTargetMs = 50_000L,
                pendingOriginPlayheadMs = 10_000L,
                currentPlayheadMs = 3_000L,
            ),
        )
    }

    @Test
    fun `ClipConfirmDialog 无字幕但引擎就绪时可勾选识别烧录并打开样式位置调节`() {
        var adjustClicked = false
        var startClicked = false
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(760, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    ClipConfirmDialog(
                        label = "17点瑞典烽火世界杯积分赛第二轮",
                        ranges = listOf(ClipRange(8_000L, 452_000L)),
                        burnDanmaku = true,
                        hasDanmaku = true,
                        onBurnChange = {},
                        onRemove = {},
                        onDismiss = {},
                        onStart = { startClicked = true },
                        hasSubtitles = false,
                        autoRecognizeSubtitles = true,
                        canAutoRecognizeSubtitles = true,
                        subtitleEngineHint = "SenseVoice 本地离线识别已就绪",
                        onAutoRecognizeSubtitlesChange = {},
                        subtitleStyle = SubtitleStyleConfig(
                            posYPercent = 82,
                            fontSizeSp = 18,
                            alignMode = SubtitleAlign.CENTER,
                        ),
                        onAdjustSubtitleStyle = { adjustClicked = true },
                    )
                }
            }.use { scene ->
                scene.render()
                scene.layout("识别所选片段字幕并烧录进画面（需重编码）")
                scene.layout("字幕烧录样式与位置")
                scene.capture("clip-confirm-recognize-dark.png")
                scene.click("调整样式与位置")
                scene.click("开始剪辑")
            }
        }
        assertTrue("点击「调整样式与位置」应触发回调", adjustClicked)
        assertTrue("点击「开始剪辑」应触发回调", startClicked)
    }

    @Test
    fun `ClipConfirmDialog 字幕引擎未就绪时展示明确原因与配置入口`() {
        var openConfigClicked = false
        val hint = "在线语音识别需先开启「允许字幕模块联网」开关"
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(760, 560), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    ClipConfirmDialog(
                        label = "测试录播",
                        ranges = listOf(ClipRange(0L, 30_000L)),
                        burnDanmaku = false,
                        hasDanmaku = true,
                        onBurnChange = {},
                        onRemove = {},
                        onDismiss = {},
                        onStart = {},
                        hasSubtitles = false,
                        autoRecognizeSubtitles = false,
                        canAutoRecognizeSubtitles = false,
                        subtitleEngineHint = hint,
                        onOpenSubtitleConfig = { openConfigClicked = true },
                    )
                }
            }.use { scene ->
                scene.render()
                scene.layout("识别所选片段字幕并烧录进画面（字幕引擎未就绪）")
                scene.layout(hint)
                scene.click("查看字幕配置")
            }
        }
        assertTrue("点击「查看字幕配置」应触发回调", openConfigClicked)
    }

    @Test
    fun `ClipConfirmDialog 独立视频无弹幕时不显示这一场没有抓到话术`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(760, 560), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    ClipConfirmDialog(
                        label = "导出作品",
                        ranges = listOf(ClipRange(0L, 15_000L)),
                        burnDanmaku = false,
                        hasDanmaku = false,
                        onBurnChange = {},
                        onRemove = {},
                        onDismiss = {},
                        onStart = {},
                        hasSuperChat = false,
                        hasSubtitles = false,
                        isRecordingSession = false,
                    )
                }
            }.use { scene ->
                scene.render()
                scene.layout("当前视频无弹幕文件，不可烧录")
                scene.layout("当前视频无醒目留言（SC）数据")
            }
        }
    }

    @Test
    fun `ClipConfirmDialog 导出成片无字幕且禁用字幕工具时彻底隐去字幕识别与样式入口`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(760, 560), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    ClipConfirmDialog(
                        label = "导出成片",
                        ranges = listOf(ClipRange(0L, 15_000L)),
                        burnDanmaku = false,
                        hasDanmaku = false,
                        onBurnChange = {},
                        onRemove = {},
                        onDismiss = {},
                        onStart = {},
                        hasSuperChat = false,
                        hasSubtitles = false,
                        autoRecognizeSubtitles = true,
                        canAutoRecognizeSubtitles = true,
                        subtitleEngineHint = "SenseVoice 本地离线识别已就绪",
                        isRecordingSession = false,
                        allowSubtitleTools = false,
                        onAdjustSubtitleStyle = {},
                        onOpenSubtitleConfig = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue(texts.any { it.contains("当前视频无弹幕文件，不可烧录") })
                assertFalse(texts.any { it.contains("识别所选片段字幕") })
                assertFalse(texts.any { it.contains("查看字幕配置") })
                assertFalse(texts.any { it.contains("字幕烧录样式与位置") })
                assertFalse(texts.any { it.contains("调整样式与位置") })
            }
        }
    }

    @Test
    fun `ClipConfirmDialog 导出成片已有字幕且禁用字幕工具时保留已有字幕勾选并隐藏样式入口`() {
        var toggled = false
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(760, 560), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    ClipConfirmDialog(
                        label = "带历史字幕的成片",
                        ranges = listOf(ClipRange(0L, 20_000L)),
                        burnDanmaku = false,
                        hasDanmaku = false,
                        onBurnChange = {},
                        onRemove = {},
                        onDismiss = {},
                        onStart = {},
                        burnSubtitles = true,
                        hasSubtitles = true,
                        onBurnSubtitlesChange = { toggled = true },
                        isRecordingSession = false,
                        allowSubtitleTools = false,
                        onAdjustSubtitleStyle = {},
                        onOpenSubtitleConfig = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue(texts.any { it.contains("将已有字幕烧录进画面（需重编码）") })
                assertTrue(texts.any { it.contains("已启用画面烧录") })
                assertFalse(texts.any { it.contains("识别所选片段字幕") })
                assertFalse(texts.any { it.contains("字幕烧录样式与位置") })
                assertFalse(texts.any { it.contains("调整样式与位置") })
                scene.click("将已有字幕烧录进画面（需重编码）")
            }
        }
        assertTrue("已有历史字幕时仍应允许勾选烧录已有字幕", toggled)
    }

    @Test
    fun `ClipMarkBar 渲染逐帧微调按钮并触发前进后退回调`() {
        val steps = mutableListOf<Boolean>()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(900, 260), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    val picker = rememberClipPicker(key = "frame-step-test", onDone = {})
                    ClipMarkBar(
                        picker = picker,
                        positionMillis = 5_000L,
                        totalMillis = 30_000L,
                        onSeek = {},
                        onStepFrame = { steps += it },
                    )
                }
            }.use { scene ->
                scene.render()
                scene.click("−1 帧")
                scene.click("+1 帧")
            }
        }
        assertEquals(listOf(false, true), steps)
    }

    @Test
    fun `MediaInfoDialog 展示当前播放引擎信息`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(520, 680), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    MediaInfoDialog(
                        info = PlaybackMediaInfo(
                            title = "测试录播",
                            width = 1920,
                            height = 1080,
                            fps = 60.0,
                            playbackEngine = com.liverec.desktop.player.PlaybackEngineKind.LIBMPV,
                        ),
                        onDismiss = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("属性弹窗应显示「播放引擎」行：$texts", "播放引擎" in texts)
                assertTrue("属性弹窗应显示 libmpv 引擎状态：$texts", "libmpv（进程内）" in texts)
            }
        }
    }
}
