package com.liverec.desktop.player

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.player.MediaInfoDialog
import com.liverec.desktop.ui.player.PlaybackMediaInfo
import com.liverec.desktop.ui.player.PlayerSettingsSheet
import com.liverec.desktop.ui.player.PlayerSettingsTab
import com.liverec.desktop.ui.player.shouldIgnorePlayerShortcutKey
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

/**
 * 播放器纯逻辑测试：A-B 状态机、书签、时钟格式化、atempo 链。
 *
 * 这些不碰文件、不碰进程，任何机器上都能跑，所以是回归的第一道防线。
 */
class PlaybackModelTest {

    // ------------------------------------------------------------ A-B 循环

    @Test
    fun `A-B 三段式：先标 A，再标 B，最后清除`() {
        var state = PlaybackAbRepeat()

        val first = stepAbRepeat(currentPositionMs = 10_000L, totalDurationMs = 100_000L, currentState = state)
        assertTrue(first is AbRepeatStepResult.StateChanged)
        state = (first as AbRepeatStepResult.StateChanged).newState
        assertEquals(10_000L, state.startMs)
        assertNull(state.endMs)
        assertTrue(state.isSettingEnd)

        val second = stepAbRepeat(currentPositionMs = 30_000L, totalDurationMs = 100_000L, currentState = state)
        state = (second as AbRepeatStepResult.StateChanged).newState
        assertEquals(10_000L, state.startMs)
        assertEquals(30_000L, state.endMs)
        assertTrue(state.isActive)

        val third = stepAbRepeat(currentPositionMs = 30_000L, totalDurationMs = 100_000L, currentState = state)
        state = (third as AbRepeatStepResult.StateChanged).newState
        assertTrue(state.isCleared)
    }

    @Test
    fun `终点在起点之前会被拒绝，且状态不变`() {
        val state = PlaybackAbRepeat(startMs = 20_000L, endMs = null)
        val result = stepAbRepeat(currentPositionMs = 5_000L, totalDurationMs = 100_000L, currentState = state)
        assertTrue(result is AbRepeatStepResult.Rejected)
        assertTrue((result as AbRepeatStepResult.Rejected).reason.contains("之后"))
    }

    @Test
    fun `区间短于 500 毫秒会被拒绝`() {
        val state = PlaybackAbRepeat(startMs = 20_000L, endMs = null)
        val result = stepAbRepeat(currentPositionMs = 20_300L, totalDurationMs = 100_000L, currentState = state)
        assertTrue(result is AbRepeatStepResult.Rejected)
        assertTrue((result as AbRepeatStepResult.Rejected).reason.contains("0.5"))
    }

    @Test
    fun `越过 B 点回跳 A，未越过不回跳`() {
        val state = PlaybackAbRepeat(startMs = 10_000L, endMs = 20_000L)
        assertEquals(10_000L, checkAbRepeatLoopTarget(20_000L, state))
        assertEquals(10_000L, checkAbRepeatLoopTarget(25_000L, state))
        assertNull(checkAbRepeatLoopTarget(19_999L, state))
        assertNull(checkAbRepeatLoopTarget(15_000L, PlaybackAbRepeat()))
    }

    // ------------------------------------------------------------ 书签

    @Test
    fun `书签按位置升序，1 秒内重复打点被忽略`() {
        var list = emptyList<PlaybackBookmark>()
        list = addBookmark(list, 30_000L)
        list = addBookmark(list, 10_000L)
        assertEquals(2, list.size)
        assertEquals(10_000L, list[0].positionMs)
        assertEquals(30_000L, list[1].positionMs)

        val afterDup = addBookmark(list, 10_400L)
        assertEquals(2, afterDup.size)
    }

    @Test
    fun `书签前后跳转`() {
        val list = listOf(
            PlaybackBookmark(positionMs = 10_000L),
            PlaybackBookmark(positionMs = 50_000L),
            PlaybackBookmark(positionMs = 90_000L),
        )
        assertEquals(50_000L, jumpBookmark(list, 20_000L, forward = true))
        assertEquals(10_000L, jumpBookmark(list, 20_000L, forward = false))
        assertNull(jumpBookmark(list, 95_000L, forward = true))
        assertNull(jumpBookmark(list, 5_000L, forward = false))
    }

    @Test
    fun `删除书签只删指定 id`() {
        val a = PlaybackBookmark(positionMs = 1_000L)
        val b = PlaybackBookmark(positionMs = 2_000L)
        val rest = removeBookmark(listOf(a, b), a.id)
        assertEquals(1, rest.size)
        assertEquals(b.id, rest[0].id)
    }

    @Test
    fun `章节文本导出格式`() {
        val list = listOf(
            PlaybackBookmark(positionMs = 65_000L, label = "开团"),
            PlaybackBookmark(positionMs = 5_000L, label = "开场"),
        )
        val text = formatBookmarkChapters(list)
        assertEquals("00:05 开场\n01:05 开团", text)
    }

    // ------------------------------------------------------------ 格式化

    @Test
    fun `时钟格式：不足一小时 mm ss，超过一小时 h mm ss`() {
        assertEquals("00:00", formatPlayerClock(0L))
        assertEquals("00:09", formatPlayerClock(9_800L))
        assertEquals("01:05", formatPlayerClock(65_000L))
        assertEquals("1:00:00", formatPlayerClock(3_600_000L))
        assertEquals("2:03:04", formatPlayerClock(7_384_000L))
        assertEquals("00:00", formatPlayerClock(-5_000L))
    }

    @Test
    fun `倍速标签`() {
        assertEquals("1.0×", formatSpeedLabel(1f))
        assertEquals("0.5×", formatSpeedLabel(0.5f))
        assertEquals("1.25×", formatSpeedLabel(1.25f))
        assertEquals("2.0×", formatSpeedLabel(2f))
    }

    // ------------------------------------------------------------ 状态

    @Test
    fun `播放相位与可控制判定`() {
        assertTrue(PlayerState(phase = PlaybackPhase.PLAYING).isPlaying)
        assertFalse(PlayerState(phase = PlaybackPhase.PAUSED).isPlaying)
        assertTrue(PlayerState(phase = PlaybackPhase.ENDED).canControl)
        assertFalse(PlayerState(phase = PlaybackPhase.PREPARING).canControl)
    }

    @Test
    fun `媒体宽高比`() {
        val info = MediaInfo(1920, 1080, 30.0, 0L, true, true, "h264", "aac")
        assertEquals(16f / 9f, info.aspectRatio, 0.001f)
        assertNotNull(MediaInfo.EMPTY)
        assertEquals(16f / 9f, MediaInfo.EMPTY.aspectRatio, 0.001f)
    }

    // ------------------------------------------------------------ 自定义睡眠定时 & 快进步长

    @Test
    fun `既有睡眠定时与快进步长枚举保持完全兼容`() {
        assertEquals(
            listOf(
                PlaybackSleepTimer.OFF,
                PlaybackSleepTimer.MINUTES_15,
                PlaybackSleepTimer.MINUTES_30,
                PlaybackSleepTimer.MINUTES_60,
                PlaybackSleepTimer.END_OF_SEGMENT,
            ),
            PlaybackSleepTimer.entries,
        )
        assertFalse(PlaybackSleepTimer.OFF.isActive)
        assertTrue(PlaybackSleepTimer.MINUTES_15.isActive)
        assertEquals(30 * 60 * 1000L, PlaybackSleepTimer.MINUTES_30.durationMillis)
        assertEquals("播完", PlaybackSleepTimer.END_OF_SEGMENT.label)

        assertEquals(
            listOf(
                PlaybackNudgeStep.STEP_10S,
                PlaybackNudgeStep.STEP_5S,
                PlaybackNudgeStep.STEP_1S,
                PlaybackNudgeStep.STEP_FRAME,
            ),
            PlaybackNudgeStep.entries,
        )
        assertEquals(PlaybackNudgeStep.STEP_10S, PlaybackNudgeStep.DEFAULT)
        assertEquals(40L, PlaybackNudgeStep.STEP_FRAME.millis)
    }

    @Test
    fun `自定义睡眠定时支持 1 至 480 分钟解析钳位与状态计算`() {
        assertEquals(1, sanitizeCustomSleepMinutes(0))
        assertEquals(1, sanitizeCustomSleepMinutes(-20))
        assertEquals(45, sanitizeCustomSleepMinutes(45))
        assertEquals(480, sanitizeCustomSleepMinutes(999))

        assertNull(parseCustomSleepMinutes(""))
        assertNull(parseCustomSleepMinutes("   "))
        assertNull(parseCustomSleepMinutes("abc"))
        assertEquals(1, parseCustomSleepMinutes("0"))
        assertEquals(75, parseCustomSleepMinutes(" 75 "))
        assertEquals(45, parseCustomSleepMinutes("４５"))
        assertEquals(480, parseCustomSleepMinutes("600"))

        val off = PlaybackSleepTimerSpec.OFF
        assertFalse(off.isActive)
        assertFalse(off.isCustom)
        assertEquals(0L, off.durationMillis)
        assertEquals("定时", off.label)

        val endOfSeg = PlaybackSleepTimerSpec.preset(PlaybackSleepTimer.END_OF_SEGMENT)
        assertTrue(endOfSeg.isActive)
        assertTrue(endOfSeg.isEndOfSegment)
        assertFalse(endOfSeg.isCustom)

        val custom45 = PlaybackSleepTimerSpec.custom(45)
        assertTrue(custom45.isActive)
        assertTrue(custom45.isCustom)
        assertFalse(custom45.isEndOfSegment)
        assertEquals(45, custom45.effectiveCustomMinutes)
        assertEquals(45 * 60_000L, custom45.durationMillis)
        assertEquals("45 分", custom45.label)

        val clamped = PlaybackSleepTimerSpec.custom(999)
        assertEquals(480, clamped.effectiveCustomMinutes)
        assertEquals(480 * 60_000L, clamped.durationMillis)
    }

    @Test
    fun `自定义快进步长支持 1 至 120 秒解析钳位与文案生成`() {
        assertEquals(1, sanitizeCustomNudgeSeconds(0))
        assertEquals(1, sanitizeCustomNudgeSeconds(-3))
        assertEquals(15, sanitizeCustomNudgeSeconds(15))
        assertEquals(120, sanitizeCustomNudgeSeconds(300))

        assertNull(parseCustomNudgeSeconds(""))
        assertNull(parseCustomNudgeSeconds("xyz"))
        assertEquals(1, parseCustomNudgeSeconds("0"))
        assertEquals(3, parseCustomNudgeSeconds("3"))
        assertEquals(15, parseCustomNudgeSeconds("１５"))
        assertEquals(30, parseCustomNudgeSeconds("30"))
        assertEquals(120, parseCustomNudgeSeconds("250"))

        val frame = PlaybackNudgeStepSpec.preset(PlaybackNudgeStep.STEP_FRAME)
        assertFalse(frame.isCustom)
        assertEquals(40L, frame.millis)
        assertEquals("−1 帧", frame.minusText)
        assertEquals("+1 帧", frame.plusText)
        assertEquals("帧", frame.buttonText)

        val custom15 = PlaybackNudgeStepSpec.custom(15)
        assertTrue(custom15.isCustom)
        assertEquals(15, custom15.effectiveCustomSeconds)
        assertEquals(15_000L, custom15.millis)
        assertEquals("−15 秒", custom15.minusText)
        assertEquals("+15 秒", custom15.plusText)
        assertEquals("15s", custom15.buttonText)
    }

    @Test
    fun `PlayerSettingsSheet 抽屉内联自定义步长与睡眠定时无需弹窗即可生效`() {
        var latestNudge = PlaybackNudgeStepSpec.DEFAULT
        var latestSleep = PlaybackSleepTimerSpec.OFF
        val scrollTarget = mutableStateOf(0)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(520, 820), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var nudge by remember { mutableStateOf(latestNudge) }
                    var sleep by remember { mutableStateOf(latestSleep) }
                    val sheetScroll = rememberScrollState()
                    LaunchedEffect(scrollTarget.value) {
                        sheetScroll.scrollTo(scrollTarget.value)
                    }
                    PlayerSettingsSheet(
                        resizeMode = PlaybackResizeMode.FIT,
                        rotation = PlaybackRotation.ROTATION_0,
                        mirror = PlaybackMirrorMode.NORMAL,
                        zoom = PlaybackZoomLevel.ZOOM_100,
                        night = PlaybackNightFilter.OFF,
                        warm = PlaybackWarmFilter.OFF,
                        danmakuOn = false,
                        timeDisplay = PlaybackTimeDisplayMode.TOTAL,
                        nudgeStep = nudge.preset,
                        sleepTimer = sleep.preset,
                        customNudgeSeconds = nudge.effectiveCustomSeconds,
                        customSleepMinutes = sleep.effectiveCustomMinutes,
                        abRepeatActive = false,
                        onResizeMode = {},
                        onRotation = {},
                        onMirror = {},
                        onZoom = {},
                        onNight = {},
                        onWarm = {},
                        onDanmakuOn = {},
                        onTimeDisplay = {},
                        onNudgeStep = {
                            nudge = PlaybackNudgeStepSpec.preset(it)
                            latestNudge = nudge
                        },
                        onCustomNudgeSeconds = {
                            nudge = PlaybackNudgeStepSpec.custom(it)
                            latestNudge = nudge
                        },
                        onSleepTimer = {
                            sleep = PlaybackSleepTimerSpec.preset(it)
                            latestSleep = sleep
                        },
                        onCustomSleepMinutes = {
                            sleep = PlaybackSleepTimerSpec.custom(it)
                            latestSleep = sleep
                        },
                        onClearAbRepeat = {},
                        onDismiss = {},
                        initialTab = PlayerSettingsTab.PLAYBACK,
                        scrollState = sheetScroll,
                    )
                }
            }.use { scene ->
                fun clickTag(tag: String) {
                    val node = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                    scene.pointerDown(node.boundsInRoot.center)
                    scene.pointerUp(node.boundsInRoot.center)
                    scene.render()
                }
                fun hasTag(tag: String) = scene.semanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag
                }

                scene.render()
                // 滚到「操作」区，确保快进步长与睡眠定时均在可视区域内
                scrollTarget.value = 10_000
                scene.render()
                assertFalse(hasTag("player-nudge-custom-row"))
                assertFalse(hasTag("player-sleep-custom-row"))

                // 1) 内联展开快进步长自定义，步进 +1 并应用（默认 15 -> 16s）
                clickTag("player-nudge-custom-chip")
                assertTrue("点击自定义芯片应在抽屉内联展开步长输入行", hasTag("player-nudge-custom-row"))
                clickTag("player-nudge-custom-plus")
                clickTag("player-nudge-custom-confirm")
                assertEquals(16, latestNudge.effectiveCustomSeconds)
                assertEquals(16_000L, latestNudge.millis)
                assertFalse("应用后应收起内联步长输入行", hasTag("player-nudge-custom-row"))

                // 2) 内联展开睡眠定时自定义，直接输入 90 分钟并按 Enter 开始
                scrollTarget.value = 10_001
                scene.render()
                clickTag("player-sleep-custom-chip")
                assertTrue("点击自定义芯片应在抽屉内联展开定时输入行", hasTag("player-sleep-custom-row"))
                scrollTarget.value = 10_002
                scene.render()
                val sleepInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-sleep-custom-input"
                }
                sleepInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("90"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(90, latestSleep.effectiveCustomMinutes)
                assertEquals(90 * 60_000L, latestSleep.durationMillis)
                assertFalse("开始后应收起内联定时输入行", hasTag("player-sleep-custom-row"))

                // 3) 切回预设芯片应清除自定义值
                clickTag("player-nudge-preset-1")
                assertNull(latestNudge.effectiveCustomSeconds)
                assertEquals(PlaybackNudgeStep.STEP_5S, latestNudge.preset)

                clickTag("player-sleep-preset-0")
                assertNull(latestSleep.effectiveCustomMinutes)
                assertEquals(PlaybackSleepTimer.OFF, latestSleep.preset)
            }
        }
    }

    @Test
    fun `PlayerSettingsSheet 空白自定义输入不误提交且输入态隔离播放器单键快捷键`() {
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.M))
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.F))
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.Spacebar))
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.DirectionLeft))
        assertFalse(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.Escape))
        assertFalse(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = false, key = Key.M))
        assertFalse(shouldIgnorePlayerShortcutKey(settingsOpen = false, settingsTextEditing = true, key = Key.M))

        var customSleepCalls = 0
        var lastCustomSleep = -1
        var customNudgeCalls = 0
        var textEditing = false
        val scrollTarget = mutableStateOf(0)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(520, 820), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    val sheetScroll = rememberScrollState()
                    LaunchedEffect(scrollTarget.value) {
                        sheetScroll.scrollTo(scrollTarget.value)
                    }
                    PlayerSettingsSheet(
                        resizeMode = PlaybackResizeMode.FIT,
                        rotation = PlaybackRotation.ROTATION_0,
                        mirror = PlaybackMirrorMode.NORMAL,
                        zoom = PlaybackZoomLevel.ZOOM_100,
                        night = PlaybackNightFilter.OFF,
                        warm = PlaybackWarmFilter.OFF,
                        danmakuOn = false,
                        timeDisplay = PlaybackTimeDisplayMode.TOTAL,
                        nudgeStep = PlaybackNudgeStep.DEFAULT,
                        sleepTimer = PlaybackSleepTimer.OFF,
                        abRepeatActive = false,
                        onResizeMode = {},
                        onRotation = {},
                        onMirror = {},
                        onZoom = {},
                        onNight = {},
                        onWarm = {},
                        onDanmakuOn = {},
                        onTimeDisplay = {},
                        onNudgeStep = {},
                        onCustomNudgeSeconds = { customNudgeCalls++ },
                        onSleepTimer = {},
                        onCustomSleepMinutes = {
                            customSleepCalls++
                            lastCustomSleep = it
                        },
                        onTextEditingChange = { textEditing = it },
                        onClearAbRepeat = {},
                        onDismiss = {},
                        initialTab = PlayerSettingsTab.PLAYBACK,
                        scrollState = sheetScroll,
                    )
                }
            }.use { scene ->
                fun clickTag(tag: String) {
                    val node = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                    scene.pointerDown(node.boundsInRoot.center)
                    scene.pointerUp(node.boundsInRoot.center)
                    scene.render()
                }
                fun hasTag(tag: String) = scene.semanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag
                }

                scene.render()
                scrollTarget.value = 10_000
                scene.render()

                // 1) 展开自定义睡眠定时 -> 聚焦自动上报输入态
                clickTag("player-sleep-custom-chip")
                scrollTarget.value = 10_001
                scene.render()
                assertTrue("展开并聚焦自定义输入框时必须通知输入态以隔离快捷键", textEditing)

                // 2) 清空输入框 -> 点「开始」和按 Enter 均不得静默提交默认值 45 分
                val sleepInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-sleep-custom-input"
                }
                sleepInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(""))
                scene.render()
                clickTag("player-sleep-custom-confirm")
                scene.press(Key.Enter)
                assertEquals("空白输入不得静默提交默认睡眠定时", 0, customSleepCalls)
                assertTrue("空白提交被拒后输入行应保持展开", hasTag("player-sleep-custom-row"))

                // 3) 按 Esc 仅收起内联行并自动复位输入态
                scene.press(Key.Escape)
                assertFalse("按 Esc 应收起内联输入行", hasTag("player-sleep-custom-row"))
                assertFalse("收起内联输入行后必须复位输入态", textEditing)

                // 4) 全角数字「４５」正常归一化并提交为 45 分钟
                clickTag("player-sleep-custom-chip")
                scrollTarget.value = 10_002
                scene.render()
                val fwInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-sleep-custom-input"
                }
                fwInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("４５"))
                scene.render()
                scene.press(Key.Enter)
                assertEquals(1, customSleepCalls)
                assertEquals(45, lastCustomSleep)
                assertFalse("提交收起后必须复位输入态", textEditing)

                // 5) 自定义快进步长清空同样不得静默提交默认 15 秒
                clickTag("player-nudge-custom-chip")
                val nudgeInput = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-nudge-custom-input"
                }
                nudgeInput.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(""))
                scene.render()
                clickTag("player-nudge-custom-confirm")
                scene.press(Key.Enter)
                assertEquals("空白输入不得静默提交默认步长", 0, customNudgeCalls)
            }
        }
    }

    @Test
    fun `MediaInfoDialog 正确展示自定义睡眠定时标签`() {
        val customSleep = PlaybackSleepTimerSpec.custom(45)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(520, 680), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    MediaInfoDialog(
                        info = PlaybackMediaInfo(
                            title = "自定义定时验证",
                            sleepTimer = customSleep.preset,
                            sleepTimerLabel = customSleep.takeIf { it.isActive }?.label,
                        ),
                        onDismiss = {},
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("自定义睡眠定时激活时媒体信息弹窗应展示睡眠定时行，actual=$texts", "睡眠定时" in texts)
                assertTrue("应展示自定义分钟标签 45 分，actual=$texts", "45 分" in texts)
            }
        }
    }
}
