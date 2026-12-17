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
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.player.MediaInfoDialog
import com.liverec.desktop.ui.player.PlaybackMediaInfo
import com.liverec.desktop.ui.player.PlayerAdjustSidebar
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
    fun `PlayerAdjustSidebar 仅展示弹幕与字幕调整并移除画面与操作标签`() {
        var activeTab = PlayerSettingsTab.DANMAKU
        var latestStyle = DanmakuStyleConfig(displayMode = DanmakuDisplayMode.CHAT_STREAM)
        var latestSubStyle = SubtitleStyleConfig()
        var savedSubtitleCount = 0

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(420, 820), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var tabState by remember { mutableStateOf(activeTab) }
                    var styleState by remember { mutableStateOf(latestStyle) }
                    var subState by remember { mutableStateOf(latestSubStyle) }
                    PlayerAdjustSidebar(
                        danmakuOn = true,
                        danmakuStyle = styleState,
                        onDanmakuStyleChange = {
                            styleState = it
                            latestStyle = it
                        },
                        allowSubtitleTools = true,
                        subtitleEnabled = true,
                        subtitleStyle = subState,
                        onSubtitleStyleChange = {
                            subState = it
                            latestSubStyle = it
                        },
                        onSaveSubtitleStyle = { savedSubtitleCount++ },
                        subtitleDirty = true,
                        activeTab = tabState,
                        onActiveTabChange = {
                            tabState = it
                            activeTab = it
                        },
                        onDismiss = {},
                    )
                }
            }.use { scene ->
                fun invokeTag(tag: String) {
                    val node = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                    assertTrue("节点 $tag 应可点击", node.config[SemanticsActions.OnClick].action?.invoke() == true)
                    scene.render()
                }
                scene.render()
                val texts = scene.semanticsNodes().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("侧边栏应包含弹幕样式标签", "弹幕样式" in texts)
                assertTrue("侧边栏应包含弹幕过滤标签", texts.any { it.startsWith("弹幕过滤") })
                assertTrue("侧边栏应包含字幕调整标签", "字幕调整" in texts)
                assertFalse("侧边栏不得再出现画面与操作标签", "画面与操作" in texts)
                assertTrue("弹幕样式页应按语义分组展示位置与区域", "位置与区域" in texts)

                // 切换出场动效
                invokeTag("player-danmaku-chat-anim-spring_up")
                assertEquals(DanmakuChatEnterAnim.SPRING_UP, latestStyle.effectiveChatEnterAnim)

                // 切到弹幕过滤标签
                invokeTag("player-settings-tab-FILTER")
                assertEquals(PlayerSettingsTab.FILTER, activeTab)

                // 切到字幕调整并点击保存
                invokeTag("player-settings-tab-SUBTITLE")
                assertEquals(PlayerSettingsTab.SUBTITLE, activeTab)
                invokeTag("player-subtitle-save-btn")
                assertEquals(1, savedSubtitleCount)
            }
        }
    }

    @Test
    fun `PlayerAdjustSidebar 输入框聚焦时隔离播放器单键快捷键`() {
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.M))
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.F))
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.Spacebar))
        assertTrue(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.DirectionLeft))
        assertFalse(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = true, key = Key.Escape))
        assertFalse(shouldIgnorePlayerShortcutKey(settingsOpen = true, settingsTextEditing = false, key = Key.M))
        assertFalse(shouldIgnorePlayerShortcutKey(settingsOpen = false, settingsTextEditing = true, key = Key.M))

        var textEditing = false
        val scrollTarget = mutableStateOf(0)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(420, 820), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    val sheetScroll = rememberScrollState()
                    LaunchedEffect(scrollTarget.value) {
                        sheetScroll.scrollTo(scrollTarget.value)
                    }
                    PlayerSettingsSheet(
                        danmakuOn = true,
                        onTextEditingChange = { textEditing = it },
                        onDismiss = {},
                        initialTab = PlayerSettingsTab.FILTER,
                        filterScrollState = sheetScroll,
                    )
                }
            }.use { scene ->
                scene.render()
                val kwInitial = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-danmaku-keyword-input"
                }
                scrollTarget.value = (kwInitial.positionInRoot.y - 300f).toInt().coerceAtLeast(0)
                scene.render()
                val kwNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-danmaku-keyword-input"
                }
                assertTrue("滚动后关键词输入框应位于可见视口内，bounds=${kwNode.boundsInRoot}", kwNode.boundsInRoot.height > 10f)
                scene.pointerDown(kwNode.boundsInRoot.center)
                scene.pointerUp(kwNode.boundsInRoot.center)
                scene.render()
                assertTrue("聚焦弹幕过滤输入框时必须通知输入态以隔离快捷键", textEditing)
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
