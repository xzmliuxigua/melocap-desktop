package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.formatCompactSecondsLabel
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import javax.swing.SwingUtilities

class DesktopDurationPickerTest {

    @Test
    fun `parseDurationInput and resolveCustomDuration support seconds m_ss minutes days and safe clamping`() {
        // Seconds: plain, m:ss, fullwidth colon, Chinese suffixes, decimal minutes
        assertEquals(90, parseDurationInput("90", DurationUnit.SECONDS))
        assertEquals(90, parseDurationInput("1:30", DurationUnit.SECONDS))
        assertEquals(90, parseDurationInput("1：30", DurationUnit.SECONDS))
        assertEquals(125, parseDurationInput("2:05", DurationUnit.SECONDS))
        assertEquals(90, parseDurationInput("1分30秒", DurationUnit.SECONDS))
        assertEquals(120, parseDurationInput("2分", DurationUnit.SECONDS))
        assertEquals(45, parseDurationInput("45s", DurationUnit.SECONDS))
        assertEquals(90, parseDurationInput("1.5", DurationUnit.SECONDS, inputInMinutes = true))
        assertEquals(120, parseDurationInput("2", DurationUnit.SECONDS, inputInMinutes = true))

        // Minutes & days
        assertEquals(45, parseDurationInput("45", DurationUnit.MINUTES))
        assertEquals(90, parseDurationInput("1.5小时", DurationUnit.MINUTES))
        assertEquals(90, parseDurationInput("1小时30分", DurationUnit.MINUTES))
        assertEquals(365, parseDurationInput("365天", DurationUnit.DAYS))

        // Blank and invalid never return 0
        assertNull(parseDurationInput("", DurationUnit.SECONDS))
        assertNull(parseDurationInput("   ", DurationUnit.SECONDS))
        assertNull(parseDurationInput("abc", DurationUnit.SECONDS))
        assertNull(resolveCustomDuration("", DurationUnit.SECONDS, false, 5, 1200))
        assertNull(resolveCustomDuration("not-a-number", DurationUnit.MINUTES, false, 5, 240))

        // Safe clamping
        assertEquals(5, resolveCustomDuration("1", DurationUnit.SECONDS, false, 5, 1200))
        assertEquals(5, resolveCustomDuration("-10", DurationUnit.SECONDS, false, 5, 1200))
        assertEquals(1200, resolveCustomDuration("9999", DurationUnit.SECONDS, false, 5, 1200))
        assertEquals(1, resolveCustomDuration("0", DurationUnit.DAYS, false, 1, 3650))
        assertEquals(3650, resolveCustomDuration("5000", DurationUnit.DAYS, false, 1, 3650))

        // Huge colon & compound inputs saturate to Int.MAX_VALUE instead of Long-overflowing to 0
        assertEquals(Int.MAX_VALUE, parseDurationInput("200000000000000000:00", DurationUnit.SECONDS))
        assertEquals(1200, resolveCustomDuration("200000000000000000:00", DurationUnit.SECONDS, false, 5, 1200))
        assertEquals(Int.MAX_VALUE, parseDurationInput("200000000000000000分30秒", DurationUnit.SECONDS))

        // Range hint formatting
        assertEquals("范围：5 秒 ~ 20 分钟", formatDurationRangeHint(5, 1200, DurationUnit.SECONDS))
        assertEquals("范围：5 分钟 ~ 240 分钟", formatDurationRangeHint(5, 240, DurationUnit.MINUTES))
        assertEquals("范围：1 天 ~ 3650 天", formatDurationRangeHint(1, 3650, DurationUnit.DAYS))
    }

    @Test
    fun `parseAndClampNumericReadout handles integers decimals clamping and rejects blank`() {
        assertNull(parseAndClampNumericReadout("", 3.0, 15.0, decimals = 0))
        assertNull(parseAndClampNumericReadout("xyz", 1.2, 6.0, decimals = 1))
        assertEquals(3.0, parseAndClampNumericReadout("1", 3.0, 15.0, decimals = 0)!!, 0.0001)
        assertEquals(15.0, parseAndClampNumericReadout("99", 3.0, 15.0, decimals = 0)!!, 0.0001)
        assertEquals(2.7, parseAndClampNumericReadout("2.74", 1.2, 6.0, decimals = 1)!!, 0.0001)
        assertEquals(0.35, parseAndClampNumericReadout("0.354", 0.10, 2.00, decimals = 2)!!, 0.0001)
    }

    @Test
    fun `preset selection custom input clamping colon parsing stepper and warning hint work in UI`() {
        var latestSelected = 30
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(420, 480), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var selected by remember { mutableIntStateOf(30) }
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(20.dp)) {
                        DesktopDurationPicker(
                            selected = selected,
                            presets = listOf(15, 30, 60, 120, 300),
                            minValue = 10,
                            maxValue = 1800,
                            unit = DurationUnit.SECONDS,
                            step = 5,
                            largeStep = 30,
                            labelFor = { formatCompactSecondsLabel(it) },
                            hintFor = { sec ->
                                if (sec < 20) "轮询间隔低于 20 秒可能增加风控风险" else null
                            },
                            onSelect = {
                                selected = it
                                latestSelected = it
                            },
                            modifier = Modifier.width(148.dp).testTag("test-picker"),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertFalse(scene.hasTag("duration-picker-popover"))

                // 1. Open, confirm no "快捷预设" wall and no numeric preset chip, then verify UI visual cleanliness
                scene.clickTag("test-picker")
                scene.settle()
                assertTrue(scene.hasTag("duration-picker-popover"))
                val popTexts = scene.nodeWithTag("duration-picker-popover").subtreeTexts()
                assertFalse("Numeric presets section must be removed", popTexts.any { it.contains("快捷预设") })
                assertFalse("Numeric preset chip 120s must not render", scene.hasTag("duration-picker-preset-120"))
                assertFalse("30s should not show <20s warning", scene.hasTag("duration-picker-hint"))

                // 2. Use m:ss input ("1:30" -> 90s)
                scene.setTextByTag("duration-picker-input", "1:30")
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(90, latestSelected)
                assertFalse("Popover should close after apply click", scene.hasTag("duration-picker-popover"))

                // 3. Reopen, verify dynamic warning hint for < 20s and low-bound clamping ("5" -> 10s)
                scene.clickTag("test-picker")
                scene.settle()
                scene.setTextByTag("duration-picker-input", "5")
                scene.settle()
                assertTrue("Warning hint must appear for <20s input", scene.hasTag("duration-picker-hint"))
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(10, latestSelected)

                // 4. Reopen, high-bound clamping ("9999" -> 1800s)
                scene.clickTag("test-picker")
                scene.settle()
                scene.setTextByTag("duration-picker-input", "9999")
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(1800, latestSelected)

                // 5. Reopen, blank input must not write 0 or mutate selection
                scene.clickTag("test-picker")
                scene.settle()
                scene.setTextByTag("duration-picker-input", "")
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(1800, latestSelected)

                // 6. Stepper − decreases from 1800 by step 5 -> 1795, then + increases back to 1800
                scene.setTextByTag("duration-picker-input", "60")
                scene.settle()
                scene.clickTag("duration-picker-minus")
                scene.settle()
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(55, latestSelected)

                scene.clickTag("test-picker")
                scene.settle()
                scene.clickTag("duration-picker-plus")
                scene.settle()
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(60, latestSelected)

                // 7. Unit toggle 秒 -> 分, enter 2.5 -> 150s
                scene.clickTag("test-picker")
                scene.settle()
                scene.clickTag("duration-picker-unit-minutes")
                scene.settle()
                scene.setTextByTag("duration-picker-input", "2.5")
                scene.clickTag("duration-picker-apply")
                scene.settle()
                assertEquals(150, latestSelected)
            }
        }
    }

    @Test
    fun `editable numeric readout commits clamped value on enter and cancels cleanly on escape`() {
        var committed = 2.5
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(320, 120), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var current by remember { mutableDoubleStateOf(2.5) }
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(16.dp)) {
                        EditableNumericReadout(
                            value = current,
                            minValue = 1.2,
                            maxValue = 6.0,
                            formattedText = "${String.format(Locale.ROOT, "%.1f", current)} 倍",
                            decimals = 1,
                            unitSuffix = "倍",
                            step = 0.1,
                            onCommit = {
                                current = it
                                committed = it
                            },
                            inputTag = "readout-input",
                            modifier = Modifier.testTag("readout-badge"),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertFalse(scene.hasTag("readout-input"))

                // Enter edit mode, type out-of-range value, press Enter -> clamped to 6.0
                scene.clickTag("readout-badge")
                scene.settle()
                assertTrue(scene.hasTag("readout-input"))
                scene.setTextByTag("readout-input", "9.9")
                scene.press(Key.Enter)
                scene.settle()
                assertEquals(6.0, committed, 0.001)
                assertFalse(scene.hasTag("readout-input"))

                // Re-enter edit mode, type 3.2, press Esc -> cancels without changing committed value
                scene.clickTag("readout-badge")
                scene.settle()
                scene.setTextByTag("readout-input", "3.2")
                scene.press(Key.Escape)
                scene.settle()
                assertEquals(6.0, committed, 0.001)
                assertFalse(scene.hasTag("readout-input"))
            }
        }
    }

    @Test
    fun `edit streamer dialog allows switching custom segment duration back to global inherit`() {
        var savedStreamer: Streamer? = null
        val customStreamer = Streamer(
            id = "s-1",
            platform = PlatformId.BILIBILI,
            roomInput = "21452505",
            roomId = "21452505",
            displayName = "测试主播",
            segmentMinutes = 60,
        )

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(640, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        EditStreamerDialog(
                            streamer = customStreamer,
                            onDismissRequest = {},
                            globalConfig = MonitorConfig(segmentMinutes = 30),
                            onSave = { savedStreamer = it },
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                assertTrue(scene.hasTag("streamer-segment-duration-picker"))

                // Open segment duration picker and verify SEGMENT_INHERIT preset exists
                scene.clickTag("streamer-segment-duration-picker")
                scene.settle()
                assertTrue(
                    "EditStreamerDialog must expose SEGMENT_INHERIT preset to switch back to global default",
                    scene.hasTag("duration-picker-preset-$SEGMENT_INHERIT"),
                )
                scene.clickTag("duration-picker-preset-$SEGMENT_INHERIT")
                scene.settle()

                // Click Save
                scene.click("保存")
                scene.settle()
                assertEquals(SEGMENT_INHERIT, savedStreamer?.segmentMinutes)
            }
        }
    }

    @Test
    fun `edit streamer dialog exposes per-room surge controls without 3-tier presets and saves per-room sensitivity`() {
        var savedStreamer: Streamer? = null
        val replayStreamer = Streamer(
            id = "s-replay",
            platform = PlatformId.BILIBILI,
            roomInput = "21452505",
            roomId = "21452505",
            displayName = "高能主播",
            liveMode = LiveTriggerMode.INSTANT_REPLAY,
            autoRecord = false,
        )

        for (dark in listOf(false, true)) {
            savedStreamer = null
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(640, 740), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            EditStreamerDialog(
                                streamer = replayStreamer,
                                onDismissRequest = {},
                                globalConfig = MonitorConfig(
                                    replayAutoSaveOnDanmakuSurge = true,
                                    replaySurgeWindowSeconds = 5,
                                    replaySurgeMinBurstCount = 8,
                                    replaySurgeMinMultiplier = 2.5,
                                ),
                                onSave = { savedStreamer = it },
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    val initialTexts = scene.allTexts()
                    assertFalse("EditStreamerDialog must not contain 高灵敏 preset (dark=$dark)", initialTexts.any { it == "高灵敏" })
                    assertFalse("EditStreamerDialog must not contain 高门槛 preset (dark=$dark)", initialTexts.any { it == "高门槛" })
                    assertTrue("Expected auto-save toggle in EditStreamerDialog (dark=$dark)", scene.hasTag("streamer-replay-surge-auto-mode"))
                    assertTrue("Expected sensitivity mode toggle in EditStreamerDialog (dark=$dark)", scene.hasTag("streamer-replay-surge-sensitivity-mode"))

                    // 切换到「单独设置本房」并修改最少弹幕条数
                    scene.click("单独设置本房")
                    scene.settle()
                    assertTrue("3-slider reset button must appear (dark=$dark)", scene.hasTag("streamer-replay-surge-reset-default"))
                    assertTrue("Window readout must appear (dark=$dark)", scene.hasTag("streamer-replay-surge-window-slider-readout"))
                    assertTrue("Burst readout must appear (dark=$dark)", scene.hasTag("streamer-replay-surge-burst-slider-readout"))
                    assertTrue("Multiplier readout must appear (dark=$dark)", scene.hasTag("streamer-replay-surge-multiplier-slider-readout"))
                    assertFalse("Floor slider readout must be removed (dark=$dark)", scene.hasTag("streamer-replay-surge-floor-slider-readout"))
                    scene.clickTag("streamer-replay-surge-burst-slider-readout")
                    scene.settle()
                    scene.setTextByTag("streamer-replay-surge-burst-slider-input", "18")
                    scene.press(Key.Enter)
                    scene.settle()
                    scene.capture(if (dark) "edit-streamer-per-room-surge-dark.png" else "edit-streamer-per-room-surge-light.png")

                    scene.click("保存")
                    scene.settle()
                    assertTrue("Per-room custom sensitivity flag must save as true", savedStreamer?.replaySurgeCustomEnabled == true)
                    assertEquals(18, savedStreamer?.replaySurgeMinBurstCount)
                }
            }
        }

        // 直接捕获展开的单直播间 3 滑块面板（验证无双层嵌套边框、滑块轨道与数值对比清晰）
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(520, 580), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(AppleColors.CardBackground)
                                .padding(16.dp),
                        ) {
                            StreamerReplaySurgeSection(
                                autoSave = com.liverec.desktop.data.INHERIT_SWITCH,
                                onAutoSaveChange = {},
                                customEnabled = true,
                                onCustomEnabledChange = {},
                                params = com.liverec.desktop.data.ReplaySurgeParams(4, 14, 3.0),
                                onParamsChange = {},
                                globalAutoSave = true,
                                globalParams = com.liverec.desktop.data.ReplaySurgeParams(),
                                recordDanmakuEnabled = false,
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    scene.capture(if (dark) "streamer-surge-section-dark.png" else "streamer-surge-section-light.png")
                }
            }
        }

        // 关闭本房间自动抓拍应隐藏灵敏度设置并持久化 SWITCH_OFF
        SwingUtilities.invokeAndWait {
            savedStreamer = null
            TypographyScene(IntSize(640, 740), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        EditStreamerDialog(
                            streamer = replayStreamer,
                            onDismissRequest = {},
                            globalConfig = MonitorConfig(replayAutoSaveOnDanmakuSurge = true),
                            onSave = { savedStreamer = it },
                        )
                    }
                }
            }.use { scene ->
                scene.settle()
                scene.click("关闭")
                scene.settle()
                assertFalse(
                    "Sensitivity mode must hide when per-room auto surge is switched off",
                    scene.hasTag("streamer-replay-surge-sensitivity-mode"),
                )
                scene.click("保存")
                scene.settle()
                assertEquals(SWITCH_OFF, savedStreamer?.replayAutoSaveOnSurge)
            }
        }
    }

    @Test
    fun `duration picker renders cleanly with zero visual overflow in both themes and densities`() {
        forEachTypographyAppearance(
            widthDp = 360,
            heightDp = 380,
            content = { dark ->
                LiveRecDesktopTheme(dark) {
                    var selected by remember { mutableIntStateOf(15) }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppleColors.WindowBackground)
                            .padding(16.dp),
                    ) {
                        DesktopDurationPicker(
                            selected = selected,
                            presets = listOf(15, 30, 60, 120, 300),
                            minValue = 10,
                            maxValue = 1800,
                            unit = DurationUnit.SECONDS,
                            labelFor = { formatCompactSecondsLabel(it) },
                            hintFor = { if (it < 20) "轮询间隔低于 20 秒可能增加平台限流或风控风险" else null },
                            onSelect = { selected = it },
                            modifier = Modifier.width(144.dp).testTag("visual-picker"),
                        )
                    }
                }
            },
        ) { scene, dark, scale ->
            scene.settle()
            val collapsedLayout = scene.layout("15 秒")
            assertFalse("Collapsed label must not overflow (dark=$dark, scale=$scale)", collapsedLayout.hasVisualOverflow)

            scene.clickTag("visual-picker")
            scene.settle()
            assertTrue("Popover must open (dark=$dark, scale=$scale)", scene.hasTag("duration-picker-popover"))
            assertTrue("Warning hint must display for 15s (dark=$dark, scale=$scale)", scene.hasTag("duration-picker-hint"))
            val applyLayout = scene.layout("应用")
            if (scale == 1f) {
                scene.capture(if (dark) "duration-picker-open-dark.png" else "duration-picker-open-light.png")
            }
            assertFalse(
                "Apply button text must not overflow (dark=$dark, scale=$scale, size=${applyLayout.size}, " +
                    "overflowW=${applyLayout.didOverflowWidth}, overflowH=${applyLayout.didOverflowHeight}, " +
                    "constraints=${applyLayout.layoutInput.constraints}, popover=${scene.nodeWithTag("duration-picker-popover").boundsInRoot})",
                applyLayout.hasVisualOverflow,
            )
            val rangeLayout = scene.layout("范围：10 秒 ~ 30 分钟")
            assertFalse("Range hint must not overflow (dark=$dark, scale=$scale)", rangeLayout.hasVisualOverflow)
        }

        // 同时验证仅保留特殊模式按钮（如「跟随全局默认」「不续录」）的弹窗在双主题下紧凑无溢出
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(360, 340), 1f) {
                    LiveRecDesktopTheme(dark) {
                        var selected by remember { mutableIntStateOf(0) }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(AppleColors.WindowBackground)
                                .padding(16.dp),
                        ) {
                            DesktopDurationPicker(
                                selected = selected,
                                presets = MonitorConfig.REPLAY_SURGE_POST_CHOICES,
                                minValue = 1,
                                maxValue = MonitorConfig.MAX_REPLAY_SURGE_POST_SECONDS,
                                unit = DurationUnit.SECONDS,
                                step = 5,
                                largeStep = 15,
                                customSeedValue = MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS,
                                labelFor = { if (it == 0) "不续录" else "$it 秒" },
                                onSelect = { selected = it },
                                modifier = Modifier.width(144.dp).testTag("special-picker"),
                            )
                        }
                    }
                }.use { scene ->
                    scene.settle()
                    scene.clickTag("special-picker")
                    scene.settle()
                    assertTrue("Out-of-range sentinel 0 (不续录) must render (dark=$dark)", scene.hasTag("duration-picker-preset-0"))
                    assertFalse("In-range numeric 20s preset must NOT render (dark=$dark)", scene.hasTag("duration-picker-preset-20"))
                    scene.capture(if (dark) "duration-picker-special-dark.png" else "duration-picker-special-light.png")
                }
            }
        }
    }

    @Test
    fun `popover selects all text commits dirty edits on outside dismiss preserves SEGMENT_NEVER cancels on Esc and commits stepper on Enter`() {
        var latestSelected = 30
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(420, 420), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var selected by remember { mutableIntStateOf(30) }
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(20.dp)) {
                        DesktopDurationPicker(
                            selected = selected,
                            presets = MonitorConfig.SEGMENT_MINUTE_CHOICES,
                            minValue = MonitorConfig.MIN_SEGMENT_MINUTES,
                            maxValue = MonitorConfig.MAX_SEGMENT_MINUTES,
                            unit = DurationUnit.MINUTES,
                            step = 5,
                            largeStep = 30,
                            customSeedValue = MonitorConfig.DEFAULT_SEGMENT_MINUTES,
                            labelFor = { if (it == SEGMENT_NEVER) "不切割" else "$it 分钟" },
                            onSelect = {
                                selected = it
                                latestSelected = it
                            },
                            modifier = Modifier.width(148.dp).testTag("seg-picker"),
                        )
                    }
                }
            }.use { scene ->
                scene.settle()

                // 1. 打开浮层时默认全选原数字（防止直接输 100 变成 30100）
                scene.clickTag("seg-picker")
                scene.settle()
                val inputNode = scene.nodeWithTag("duration-picker-input")
                assertEquals(TextRange(0, 2), inputNode.config.getOrNull(SemanticsProperties.TextSelectionRange))

                // 2. 输入 100 后直接点击弹窗外空白处（关闭浮层），必须自动提交 100 而不是静默丢弃
                scene.setTextByTag("duration-picker-input", "100")
                scene.pointerTap(Offset(390f, 390f))
                scene.settle()
                assertFalse(scene.hasTag("duration-picker-popover"))
                assertEquals(100, latestSelected)

                // 3. 输入 120 后按 Escape，必须取消且保持 100
                scene.clickTag("seg-picker")
                scene.settle()
                scene.setTextByTag("duration-picker-input", "120")
                scene.press(Key.Escape)
                scene.settle()
                assertFalse(scene.hasTag("duration-picker-popover"))
                assertEquals(100, latestSelected)

                // 4. 点 + 步进（100 -> 105），由于输入框仍保持焦点按 Enter 必须提交 105；且外部点击不劫持其他按钮回车
                scene.clickTag("seg-picker")
                scene.settle()
                scene.clickTag("duration-picker-plus")
                scene.settle()
                scene.press(Key.Enter)
                scene.settle()
                assertFalse(scene.hasTag("duration-picker-popover"))
                assertEquals(105, latestSelected)

                // 5. 设为「不切割」后再次打开但不做修改直接点外部关闭，必须保持「不切割」
                scene.clickTag("seg-picker")
                scene.settle()
                scene.clickTag("duration-picker-preset-$SEGMENT_NEVER")
                scene.settle()
                assertEquals(SEGMENT_NEVER, latestSelected)

                scene.clickTag("seg-picker")
                scene.settle()
                scene.pointerTap(Offset(390f, 390f))
                scene.settle()
                assertFalse(scene.hasTag("duration-picker-popover"))
                assertEquals(SEGMENT_NEVER, latestSelected)
            }
        }
    }

    private fun SemanticsNode.subtreeTexts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            children.flatMap { it.subtreeTexts() }

    private fun TypographyScene.allTexts(): List<String> =
        semanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }

    private fun TypographyScene.settle(rounds: Int = 3) {
        repeat(rounds) { render() }
    }

    private fun TypographyScene.hasTag(tag: String): Boolean =
        semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.nodeWithTag(tag: String): SemanticsNode =
        semanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            ?: throw AssertionError("Expected semantics node with testTag '$tag'")

    private fun TypographyScene.clickTag(tag: String) {
        val node = nodeWithTag(tag)
        val onClick = node.config.getOrNull(SemanticsActions.OnClick)
        if (onClick?.action != null) {
            assertTrue("'$tag' must be clickable", onClick.action?.invoke() == true)
            render()
        } else {
            pointerTap(node.boundsInRoot.center)
        }
    }

    private fun TypographyScene.setTextByTag(tag: String, text: String) {
        val node = nodeWithTag(tag)
        val setText = node.config.getOrNull(SemanticsActions.SetText)
            ?: throw AssertionError("Expected SetText semantics action on '$tag'")
        assertTrue("'$tag' must accept SetText", setText.action?.invoke(AnnotatedString(text)) == true)
        render()
    }
}
