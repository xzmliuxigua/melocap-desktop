package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.*
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.screens.MonitorRoomAction
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.streamerBadgesOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.*
import org.junit.Test
import javax.swing.SwingUtilities

class StreamerBadgesTest {

    private fun sampleStreamer(
        autoRecord: Boolean = true,
        segmentMinutes: Int = SEGMENT_INHERIT,
        recordDanmaku: Int = DANMAKU_INHERIT,
        recordDanmakuGift: Int = INHERIT_SWITCH,
        recordDanmakuSuperChat: Int = INHERIT_SWITCH,
        autoConvertToMp4: Int = INHERIT_SWITCH,
        keepForever: Boolean = false,
    ) = Streamer(
        id = "streamer-1",
        platform = PlatformId.BILIBILI,
        roomInput = "12345",
        roomId = "12345",
        displayName = "测试主播",
        autoRecord = autoRecord,
        segmentMinutes = segmentMinutes,
        recordDanmaku = recordDanmaku,
        recordDanmakuGift = recordDanmakuGift,
        recordDanmakuSuperChat = recordDanmakuSuperChat,
        autoConvertToMp4 = autoConvertToMp4,
        keepForever = keepForever,
    )

    @Test
    fun `default streamer produces baseline badges`() {
        val badges = streamerBadgesOf(sampleStreamer())
        val texts = badges.map { it.text }
        assertEquals(listOf("自动录制", "分段:默认", "弹幕:默认"), texts)
        assertFalse(badges.any { it.isProtected })
    }

    @Test
    fun `keepForever adds protected teal badge`() {
        val badges = streamerBadgesOf(sampleStreamer(keepForever = true))
        val first = badges.first()
        assertEquals("永久保留", first.text)
        assertTrue(first.isProtected)
        assertTrue(first.active)
    }

    @Test
    fun `non-autoRecord produces alert-only badge`() {
        val badges = streamerBadgesOf(sampleStreamer(autoRecord = false))
        assertTrue(badges.any { it.text == "仅检测提醒" && !it.active })
    }

    @Test
    fun `custom segmentMinutes formats properly`() {
        val badges = streamerBadgesOf(sampleStreamer(segmentMinutes = 60))
        assertTrue(badges.any { it.text == "60m分段" })
    }

    @Test
    fun `danmaku switches format properly`() {
        val onBadges = streamerBadgesOf(sampleStreamer(recordDanmaku = DANMAKU_ON))
        assertTrue(onBadges.any { it.text == "弹幕:开" && it.active })

        val offBadges = streamerBadgesOf(sampleStreamer(recordDanmaku = DANMAKU_OFF))
        assertTrue(offBadges.any { it.text == "弹幕:关" && !it.active })
    }

    @Test
    fun `gift and superchat overrides reflected`() {
        val badges = streamerBadgesOf(
            sampleStreamer(
                recordDanmakuGift = SWITCH_OFF,
                recordDanmakuSuperChat = SWITCH_OFF,
            ),
        )
        val texts = badges.map { it.text }
        assertTrue(texts.contains("不录礼物"))
        assertTrue(texts.contains("不录SC"))
    }

    @Test
    fun `convert overrides reflected`() {
        val badges = streamerBadgesOf(
            sampleStreamer(
                autoConvertToMp4 = SWITCH_ON,
            ),
        )
        val texts = badges.map { it.text }
        assertTrue(texts.contains("自动转MP4"))
    }

    @Test
    fun `compact rows retain platform identity real telemetry and usable action columns`() {
        val a = sampleStreamer().copy(id = "z")
        val b = a.copy(id = "a", platform = PlatformId.DOUYIN)
        val c = a.copy(id = "m", roomId = "12346", displayName = "连接异常")
        val session = RecordingSession(
            key = "DOUYIN:12345", platform = b.platform, roomInput = b.roomInput,
            phase = Phase.RECORDING, qualityLabel = "原画",
            stats = RecorderStats(outputDurationMillis = 95_000, kbps = 1800, bytesTotal = 16L * 1024 * 1024),
        )
        forEachTypographyAppearance(980, 640, { dark ->
            fixture(
                dark, listOf(a, b, c), mapOf(
                    a.id to RoomStatus(a.id, MonitorPhase.RECORDING),
                    b.id to RoomStatus(b.id, MonitorPhase.WAITING, note = "未开播"),
                    c.id to RoomStatus(c.id, MonitorPhase.BACKOFF, lastError = "连接超时", rateLimited = true),
                ), sessions = listOf(session),
            )
        }) { scene, dark, scale ->
            val rows = listOf("z", "a", "m").map { scene.tagged("monitor-row:$it") }
            assertTrue(
                rows.zipWithNext().all { (first, next) ->
                    first.positionInRoot.y < next.positionInRoot.y ||
                        (first.positionInRoot.y == next.positionInRoot.y && first.positionInRoot.x < next.positionInRoot.x)
                },
            )
            assertTrue(rows[0].texts().containsAll(listOf("测试主播", "B站", "准备录制")))
            assertTrue(rows[1].texts().containsAll(listOf("测试主播", "抖音", "录制中", "00:01:35", "1800 kbps", "16 MB")))
            assertTrue("A lagging offline note must read as historical", rows[1].texts().contains("上次检测：未开播"))
            assertFalse(rows[0].texts().any { "kbps" in it || "00:00" in it })
            assertTrue(rows[2].texts().any { "连接超时" in it && "平台限流" in it })
            assertFalse(scene.hasTag("monitor-pulse:z"))
            assertTrue(scene.hasTag("monitor-pulse:a"))
            for (id in listOf("z", "a", "m")) {
                scene.tagged("monitor-row:$id").assertInsidePage(scale)
                scene.tagged("monitor-details:$id").assertInsidePage(scale)
            }
            assertTrue(rows[1].texts().containsAll(listOf("在浏览器中打开", "停止录制")))
            assertTrue(rows[2].texts().containsAll(listOf("在浏览器中打开", "重新检测")))
            assertTrue(scene.semanticsNodes().any { it.textsSelf().contains("录制中 1") })
            scene.capture(typographyCaptureName("monitor-compact", dark, scale))
        }
    }

    @Test
    fun `paused monitoring actions fit the actual minimum native client area`() {
        val autoRecord = mutableStateOf(false)
        val actions = mutableListOf<MonitorRoomAction>()
        forEachTypographyAppearance(958, 584, { dark ->
            val streamer = sampleStreamer(autoRecord = autoRecord.value)
                .copy(displayName = "合成验收超长中文名称仅末尾可区分".repeat(4))
            fixture(dark, listOf(streamer), emptyMap(), isMonitoring = false, onRoomAction = { _, act ->
                actions += act
                if (act == MonitorRoomAction.Resume) autoRecord.value = true
                if (act == MonitorRoomAction.Pause) autoRecord.value = false
            })
        }) { scene, dark, scale ->
            autoRecord.value = false
            scene.render()
            for (label in listOf("在浏览器中打开", "立即检测")) {
                val layout = scene.layout(label)
                assertTrue(
                    "$label must fit: size=${layout.size}, lineRight=${layout.getLineRight(0)}, lineBottom=${layout.getLineBottom(0)}",
                    layout.getLineRight(0) <= layout.size.width + 1f &&
                        layout.getLineBottom(0) <= layout.size.height + 1f &&
                        !layout.isLineEllipsized(0),
                )
            }
            scene.click("立即检测")
            assertEquals(MonitorRoomAction.Check, actions.last())
            autoRecord.value = true
            scene.render()
            val checkAfterLayout = scene.layout("立即检测")
            assertTrue("Idle auto-record card must retain safe Check button without flipping liveMode", checkAfterLayout.getLineRight(0) <= checkAfterLayout.size.width + 1f)
            scene.capture(typographyCaptureName("monitor-native-client", dark, scale))
        }
    }

    @Test
    fun `reduced motion freezes the real recording indicator without removing its status text`() {
        val s = sampleStreamer()
        val session = RecordingSession(s.sessionKey, s.platform, s.roomInput, phase = Phase.RECORDING)
        val allowPulse = mutableStateOf(true)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                fixture(false, listOf(s), emptyMap(), sessions = listOf(session), allowRecordingPulse = allowPulse.value)
            }.use { scene ->
                fun badgePixels(): IntArray {
                    val badge = scene.tagged("monitor-pulse:${s.id}")
                    assertTrue("录制中" in badge.texts())
                    val origin = badge.positionInRoot
                    val (w, h) = badge.size
                    return scene.snapshot().getRGB(origin.x.toInt(), origin.y.toInt(), w, h, null, 0, w)
                }
                scene.render()
                val moving = badgePixels()
                scene.render()
                assertFalse("Actual recording should pulse when motion is enabled", moving.contentEquals(badgePixels()))
                allowPulse.value = false
                scene.render()
                val still = badgePixels()
                scene.render()
                assertArrayEquals("Reduced motion must not animate the badge", still, badgePixels())
            }
        }
    }

    @Test
    fun `keyboard opens exact compact detail and Escape restores that trigger after phase changes`() {
        val prefix = "仅在末尾能区分的超长主播名".repeat(12)
        val first = sampleStreamer().copy(id = "z", displayName = "${prefix}甲")
        val second = first.copy(id = "a", platform = PlatformId.DOUYIN, displayName = "${prefix}乙")
        val statuses = mutableStateOf(mapOf(first.id to RoomStatus(first.id, MonitorPhase.CHECKING)))
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) { fixture(false, listOf(first, second), statuses.value) }.use { scene ->
                scene.render()
                scene.tabTo("monitor-details:a")
                scene.press(Key.Enter)
                val detail = scene.tagged("monitor-detail")
                assertFalse(detail.texts().contains(first.displayName))
                val name = detail.descendants().single { second.displayName in it.textsSelf() }
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(name.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
                assertFalse(layouts.single().hasVisualOverflow)
                assertTrue(scene.tagged("monitor-dialog-close").isFocused())
                statuses.value = mapOf(first.id to RoomStatus(first.id, MonitorPhase.DEAD, lastError = "连接失败"))
                scene.render()
                scene.capture("monitor-detail-long-name-light-100.png")
                scene.press(Key.Escape)
                assertFalse(scene.hasTag("monitor-detail"))
                assertTrue(scene.tagged("monitor-details:a").isFocused())
                assertFalse(scene.tagged("monitor-details:z").isFocused())
                scene.press(Key.Enter)
                assertTrue(scene.tagged("monitor-detail").texts().contains(second.displayName))
            }
        }
    }

    @Test
    fun `attention exposes the correct retry and listen only actions even with no search matches`() {
        val problem = sampleStreamer().copy(id = "failed")
        val watch = problem.copy(id = "watch", platform = PlatformId.DOUYIN, autoRecord = false)
        val calls = mutableListOf<Pair<String, MonitorRoomAction>>()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1470, 960), 1.5f) {
                fixture(true, listOf(problem, watch), mapOf(
                    problem.id to RoomStatus(problem.id, MonitorPhase.DEAD, lastError = "连接失败"),
                    watch.id to RoomStatus(watch.id, MonitorPhase.WATCH_ONLY),
                ), onRoomAction = { streamer, action -> calls += streamer.id to action })
            }.use { scene ->
                scene.render()
                assertTrue(scene.tagged("monitor-kpi-recording").config[SemanticsActions.OnClick].action?.invoke() == true)
                scene.render()
                assertFalse(scene.hasTag("monitor-row:failed"))
                assertTrue(scene.semanticsNodes().any { "没有符合条件的主播" in it.textsSelf() })
                scene.tagged("monitor-attention").assertInsidePage(1.5f)
                scene.tabTo("monitor-attention")
                scene.press(Key.Enter)
                assertTrue(scene.tagged("monitor-context").texts().containsAll(listOf("需要关注", "连接失败", "仅监听")))
                scene.capture("monitor-attention-no-matches-dark-150.png")
                scene.tabTo("monitor-retry:failed")
                scene.press(Key.Enter)
                scene.tabTo("monitor-start:watch")
                scene.press(Key.Enter)
                assertEquals(listOf("failed" to MonitorRoomAction.Check, "watch" to MonitorRoomAction.Start), calls)
                scene.press(Key.Escape)
                assertTrue(scene.tagged("monitor-attention").isFocused())
            }
        }
    }

    @Test
    fun `wide detail stays in panel and empty compact view retains add action`() {
        val s = sampleStreamer()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1380, 640), 1f) { fixture(false, listOf(s), emptyMap()) }.use { scene ->
                scene.render()
                assertFalse("Default wide workbench collapses overview inspector until requested", scene.hasTag("monitor-context"))
                val toggleNode = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("切换检视栏")
                }
                assertTrue(toggleNode.config[SemanticsActions.OnClick].action?.invoke() == true)
                scene.render()
                assertTrue(scene.hasTag("monitor-context"))
                scene.tabTo("monitor-details:${s.id}")
                scene.press(Key.Enter)
                val detailTexts = scene.tagged("monitor-detail").texts()
                assertTrue(detailTexts.containsAll(listOf(
                    "测试主播", "快捷操作", "编辑主播配置",
                    "在浏览器中打开直播间", "复制直播间链接", "删除此主播",
                )))
                assertTrue(scene.tagged("monitor-detail").positionInRoot.x > scene.tagged("monitor-row:${s.id}").positionInRoot.x)
                scene.capture("monitor-wide-detail-light-100.png")
            }
            TypographyScene(IntSize(980, 640), 1f) { fixture(false, emptyList(), emptyMap()) }.use { scene ->
                scene.render()
                assertTrue(scene.semanticsNodes().any { "尚未添加任何监控主播" in it.textsSelf() })
                assertTrue(scene.semanticsNodes().any { "添加主播" in it.textsSelf() && it.config.getOrNull(SemanticsActions.OnClick) != null })
            }
        }
    }

    @Test
    fun `all live filter retains active current and legacy sessions while engine phase lags`() {
        val streamer = sampleStreamer()
        for (phase in listOf(MonitorPhase.WAITING, MonitorPhase.BACKOFF)) {
            for (key in listOf(streamer.sessionKey, "BILIBILI:${streamer.roomId}")) {
                val session = RecordingSession(key = key, platform = streamer.platform, roomInput = streamer.roomInput,
                    phase = Phase.RECORDING, stats = RecorderStats(outputDurationMillis = 1000L, bytesTotal = 1024L))
                forEachTypographyAppearance(980, 640, { dark ->
                    fixture(dark, listOf(streamer), mapOf(streamer.id to RoomStatus(streamer.id, phase, note = "未开播")), sessions = listOf(session))
                }) { scene, _, _ ->
                    assertTrue(scene.hasTag("monitor-row:${streamer.id}"))
                    scene.click("直播中 1")
                    assertTrue("Actual recording must stay in the all-live filter", scene.hasTag("monitor-row:${streamer.id}"))
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun fixture(
        dark: Boolean,
        streamers: List<Streamer>,
        statuses: Map<String, RoomStatus>,
        sessions: List<RecordingSession> = emptyList(),
        directory: Map<String, RoomDirectory.Entry> = emptyMap(),
        allowRecordingPulse: Boolean = false,
        isMonitoring: Boolean = true,
        onRoomAction: (Streamer, MonitorRoomAction) -> Unit = { _, _ -> },
    ) {
        LiveRecDesktopTheme(isDark = dark) {
            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                Spacer(Modifier.width(191.dp)) // MainWindow's sidebar + divider, without starting the app.
                Box(Modifier.weight(1f)) {
                    MonitorWorkbench(
                        streamers = streamers, statuses = statuses, activeSessions = sessions, directory = directory,
                        config = MonitorConfig(), isMonitoring = isMonitoring, allowRecordingPulse = allowRecordingPulse,
                        onAdd = {}, onBatchCheck = {}, onManualRecord = {}, onSniffer = {}, onToggleScheduling = {},
                        onRoomAction = onRoomAction, onOpenSettings = {},
                    )
                }
            }
        }
    }

    private fun TypographyScene.tagged(tag: String): SemanticsNode =
        semanticsNodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.hasTag(tag: String): Boolean =
        semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.tabTo(tag: String) {
        repeat(60) {
            if (tagged(tag).isFocused()) return
            press(Key.Tab)
        }
        fail("Tab never focused $tag; focused: ${semanticsNodes().filter { it.isFocused() }.map { it.config.getOrNull(SemanticsProperties.TestTag) to it.textsSelf() }}")
    }

    private fun SemanticsNode.assertInsidePage(scale: Float) {
        val x = positionInRoot.x
        val y = positionInRoot.y
        assertTrue("$x + ${size.width} horizontally outside the content area", x >= 190 * scale && x + size.width <= 980 * scale && size.width > 0)
        assertTrue("$y + ${size.height} vertically outside the fixture", y >= 0 && y + size.height <= 640 * scale && size.height > 0)
    }

    private fun SemanticsNode.isFocused() = config.getOrNull(SemanticsProperties.Focused) == true
    private fun SemanticsNode.textsSelf() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.descendants() }
    private fun SemanticsNode.texts(): List<String> = descendants().flatMap { it.textsSelf() }.toList()
}
