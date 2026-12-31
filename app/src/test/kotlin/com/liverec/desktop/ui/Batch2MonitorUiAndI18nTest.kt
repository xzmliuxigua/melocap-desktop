package com.liverec.desktop.ui
import com.liverec.desktop.platform.localizedName
import com.liverec.desktop.platform.localizedShortBadge
import com.liverec.desktop.platform.localizedRoomPlaceholder
import com.liverec.desktop.data.localizedTitle
import com.liverec.desktop.data.localizedCompactTitle
import com.liverec.desktop.data.localizedDescription

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.DANMAKU_OFF
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySession
import com.liverec.desktop.ui.components.AddStreamerDialog
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.ManualRecordDialog
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.MonitorStrings
import com.liverec.desktop.ui.i18n.monitorStringsFor
import com.liverec.desktop.ui.screens.MonitorUiStatus
import com.liverec.desktop.ui.screens.MonitorRoomAction
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.StreamerBadge
import com.liverec.desktop.ui.screens.compactDisplayBadgesOf
import com.liverec.desktop.ui.screens.formatRelativeCheckTime
import com.liverec.desktop.ui.screens.localizeMonitorNote
import com.liverec.desktop.ui.screens.localizeQualityLabel
import com.liverec.desktop.ui.screens.localizedLabel
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

class Batch2MonitorUiAndI18nTest {

    private val cjkNonChineseLocales = setOf(
        AppLanguage.EN,
        AppLanguage.KO,
        AppLanguage.ES,
        AppLanguage.FR,
        AppLanguage.DE,
        AppLanguage.RU,
    )

    private fun String.containsHanzi(): Boolean = any { ch -> ch in '\u4E00'..'\u9FFF' }

    private fun SemanticsNode.allText(): String =
        config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }

    private fun TypographyScene.findByTag(tag: String): SemanticsNode? =
        semanticsNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun TypographyScene.findText(text: String): SemanticsNode? =
        semanticsNodes().firstOrNull { it.allText() == text }

    private fun TypographyScene.assertNoVisualOverflow(text: String, context: String) {
        val node = semanticsNodes().firstOrNull {
            it.allText() == text && it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
        }
        assertNotNull("$context missing text node '$text'", node)
        val layouts = mutableListOf<TextLayoutResult>()
        node!!.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("$context missing text layout for '$text'", layouts.isNotEmpty())
        val layout = layouts.first()
        val lastLineIdx = (layout.lineCount - 1).coerceAtLeast(0)
        val clipped = layout.isLineEllipsized(lastLineIdx) ||
            layout.didOverflowHeight ||
            (layout.getLineRight(lastLineIdx) > layout.size.width + 1.5f)
        assertFalse(
            "$context clipped/ellipsized '$text' (ellipsized=${layout.isLineEllipsized(lastLineIdx)}, didH=${layout.didOverflowHeight}, right=${layout.getLineRight(lastLineIdx)}, size=${layout.size}, bounds=${node.boundsInRoot})",
            clipped,
        )
    }

    private fun sampleFixture(): Triple<List<Streamer>, Map<String, RoomStatus>, Pair<List<RecordingSession>, List<ReplaySession>>> {
        val now = System.currentTimeMillis()
        val streamers = listOf(
            Streamer(
                id = "s1",
                platform = PlatformId.BILIBILI,
                roomInput = "21452505",
                roomId = "21452505",
                displayName = "晚安星野",
                liveMode = LiveTriggerMode.FULL_RECORD,
                segmentMinutes = 30,
                keepForever = true,
            ),
            Streamer(
                id = "s2",
                platform = PlatformId.DOUYIN,
                roomInput = "88401293",
                roomId = "88401293",
                displayName = "林间小鹿鹿",
                liveMode = LiveTriggerMode.INSTANT_REPLAY,
                replayDurationSeconds = 60,
            ),
            Streamer(
                id = "s3",
                platform = PlatformId.HUYA,
                roomInput = "991234",
                roomId = "991234",
                displayName = "南风知意",
                autoRecord = true,
                liveMode = LiveTriggerMode.FULL_RECORD,
            ),
            Streamer(
                id = "s4",
                platform = PlatformId.KUAISHOU,
                roomInput = "ks778899",
                roomId = "ks778899",
                displayName = "北巷听雨",
                liveMode = LiveTriggerMode.FULL_RECORD,
            ),
        )
        val statuses = mapOf(
            "s1" to RoomStatus("s1", MonitorPhase.RECORDING, lastCheckAtMillis = now - 12_000L),
            "s2" to RoomStatus("s2", MonitorPhase.REPLAY_BUFFERING, lastCheckAtMillis = now - 8_000L),
            "s3" to RoomStatus("s3", MonitorPhase.WAITING, lastCheckAtMillis = now - 90_000L, note = "未开播"),
            "s4" to RoomStatus(
                "s4",
                MonitorPhase.BACKOFF,
                lastCheckAtMillis = now - 35_000L,
                nextCheckAtMillis = now + 45_000L,
                consecutiveFailures = 2,
                lastError = "429 Too Many Requests",
            ),
        )
        val recSessions = listOf(
            RecordingSession(
                key = streamers[0].sessionKey,
                platform = streamers[0].platform,
                roomInput = streamers[0].roomInput,
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(
                    outputDurationMillis = 3_620_000L,
                    kbps = 6800,
                    bytesTotal = 2_400_000_000L,
                ),
            ),
        )
        val replaySessions = listOf(
            ReplaySession(
                key = streamers[1].sessionKey,
                platform = streamers[1].platform,
                roomInput = streamers[1].roomInput,
                roomId = streamers[1].roomId,
                streamerId = streamers[1].id,
                displayName = streamers[1].displayName,
                automatic = true,
                phase = ReplayPhase.BUFFERING,
                targetWindowSeconds = 60,
                bufferedMillis = 45_000L,
                bufferBytes = 42_000_000L,
                kbps = 5400,
                danmakuBufferedCount = 128,
            ),
        )
        return Triple(streamers, statuses, recSessions to replaySessions)
    }

    @Test
    fun `all 9 languages expose complete MonitorStrings without Hanzi leaks in non-CJK locales`() {
        assertEquals(9, AppLanguage.entries.size)
        val zhCn = monitorStringsFor(AppLanguage.ZH_CN)

        for (lang in AppLanguage.entries) {
            val ms = monitorStringsFor(lang)
            assertEquals(lang, ms.language)

            // 反射校验全部 String 属性非空；对英文/韩文/欧语系确保零汉字残留
            val stringValues = MonitorStrings::class.java.declaredMethods
                .filter { it.parameterCount == 0 && it.returnType == String::class.java }
                .mapNotNull { method ->
                    val value = method.invoke(ms) as? String ?: return@mapNotNull null
                    method.name to value
                }
            assertTrue("MonitorStrings must expose string fields", stringValues.size > 100)
            for ((name, value) in stringValues) {
                assertTrue("${lang.code}.$name must not be blank", value.isNotBlank())
                if (name.startsWith("getStatus")) {
                    assertFalse("${lang.code}.$name must not hardcode ellipsis: '$value'", value.endsWith("…") || value.endsWith("..."))
                }
                if (lang in cjkNonChineseLocales) {
                    assertFalse(
                        "${lang.code}.$name leaked Hanzi: '$value'",
                        value.containsHanzi(),
                    )
                }
                if (lang == AppLanguage.JA) {
                    assertFalse("ja.$name leaked Chinese token '開播': '$value'", value.contains("開播"))
                    assertFalse("ja.$name leaked Chinese calque '部屋': '$value'", value.contains("部屋"))
                }
            }

            // 校验后端备注与画质多语言映射无简中漏翻
            val localizedNotes = listOfNotNull(
                localizeMonitorNote("未开播", ms),
                localizeMonitorNote("已开播（设了只监控，不会自动录）", ms),
                localizeMonitorNote("已开播，但并发额度已满（2/2）", ms),
                localizeMonitorNote("已开播，但当前条件不允许录制", ms),
                localizeMonitorNote("确认是否已下播…", ms),
                localizeMonitorNote("平台报告该房间不可用", ms),
                localizeMonitorNote("连续失败 3 次，退避中", ms),
            )
            assertEquals(7, localizedNotes.size)
            val localizedQualities = listOf("原画", "蓝光", "超清", "高清", "自动").map { localizeQualityLabel(it, ms) }
            if (lang != AppLanguage.ZH_CN && lang != AppLanguage.ZH_TW) {
                localizedQualities.forEach { q -> assertFalse("${lang.code} leaked raw quality '$q'", q in setOf("原画", "蓝光", "超清", "高清", "自动")) }
            }
            if (lang in cjkNonChineseLocales) {
                (localizedNotes + localizedQualities).forEach { sample ->
                    assertFalse("${lang.code} note/quality leaked Hanzi: '$sample'", sample.containsHanzi())
                }
            }

            // 校验动态格式化 lambda 与枚举映射
            val formattedSamples = listOf(
                ms.topBarStreamerCount(4),
                ms.filterAllLabel(4),
                ms.filterLiveLabel(2, 1),
                ms.filterRecordingLabel(1),
                ms.filterReplayLabel(1),
                ms.attentionCountLabel(2),
                ms.dialogRoomInvalidError("Test"),
                ms.relativeSecondsAgo(18),
                ms.relativeMinutesAgo(4),
                ms.relativeHoursAgo(2),
                ms.unitMinSec(3, 12),
                ms.surgeParamsSummary(3, 12, "2.5"),
                ms.detailLiveModePrefix("Auto"),
                formatRelativeCheckTime(System.currentTimeMillis() - 90_000L, ms, System.currentTimeMillis()),
            ) + MonitorUiStatus.entries.map { it.localizedLabel(ms) } +
                PlatformId.entries.flatMap {
                    listOf(
                        it.localizedName(ms),
                        it.localizedShortBadge(ms),
                        it.localizedRoomPlaceholder(ms),
                    )
                } +
                LiveTriggerMode.entries.flatMap {
                    listOf(
                        it.localizedTitle(ms),
                        it.localizedCompactTitle(ms),
                        it.localizedDescription(ms, 60),
                    )
                }

            for (sample in formattedSamples) {
                assertTrue("${lang.code} formatted sample must not be blank", sample.isNotBlank())
                assertFalse("${lang.code} unresolved placeholder in '$sample'", sample.contains("%s") || sample.contains("%d"))
                if (lang in cjkNonChineseLocales) {
                    assertFalse("${lang.code} lambda leaked Hanzi: '$sample'", sample.containsHanzi())
                }
            }

            if (lang != AppLanguage.ZH_CN) {
                assertNotEquals("${lang.code} topBarTitle matches ZH_CN", zhCn.topBarTitle, ms.topBarTitle)
                assertNotEquals("${lang.code} addStreamerLabel matches ZH_CN", zhCn.addStreamerLabel, ms.addStreamerLabel)
            }
        }
    }

    @Test
    fun `compactDisplayBadgesOf filters inherited defaults cleanly across all 9 languages`() {
        val allDefault = Streamer(
            id = "d1",
            platform = PlatformId.BILIBILI,
            roomInput = "1001",
            roomId = "1001",
            segmentMinutes = SEGMENT_INHERIT,
            recordDanmaku = DANMAKU_INHERIT,
            recordDanmakuGift = INHERIT_SWITCH,
            recordDanmakuSuperChat = INHERIT_SWITCH,
            autoConvertToMp4 = INHERIT_SWITCH,
        )
        val replayDefaultDanmaku = Streamer(
            id = "d2",
            platform = PlatformId.DOUYIN,
            roomInput = "1002",
            roomId = "1002",
            liveMode = LiveTriggerMode.INSTANT_REPLAY,
            segmentMinutes = SEGMENT_INHERIT,
            recordDanmaku = DANMAKU_INHERIT,
        )
        val customProtected = Streamer(
            id = "d3",
            platform = PlatformId.HUYA,
            roomInput = "1003",
            roomId = "1003",
            keepForever = true,
            segmentMinutes = 30,
            recordDanmaku = DANMAKU_OFF,
        )

        for (lang in AppLanguage.entries) {
            val ms = monitorStringsFor(lang)
            assertEquals(
                listOf(StreamerBadge(ms.badgeAllDefault, active = true)),
                compactDisplayBadgesOf(allDefault, includeLiveMode = true, ms = ms),
            )
            assertEquals(
                emptyList<StreamerBadge>(),
                compactDisplayBadgesOf(allDefault, includeLiveMode = false, ms = ms),
            )

            val replayBadges = compactDisplayBadgesOf(replayDefaultDanmaku, includeLiveMode = true, ms = ms).map { it.text }
            assertEquals(listOf(LiveTriggerMode.INSTANT_REPLAY.localizedTitle(ms)), replayBadges)
            assertFalse(replayBadges.contains(ms.badgeSegInherit))
            assertFalse(replayBadges.contains(ms.badgeDanmakuInherit))

            val customBadges = compactDisplayBadgesOf(customProtected, includeLiveMode = false, ms = ms).map { it.text }
            assertTrue(customBadges.contains(ms.badgeKeepForever))
            assertTrue(customBadges.contains(ms.badgeSegMinutes(30)))
            assertTrue(customBadges.contains(ms.badgeDanmakuOff))
        }
    }

    @Test
    fun `compact monitor keeps row actions independent and the inspector does not hide filters`() {
        val (streamers, statuses, sessions) = sampleFixture()
        val actions = mutableListOf<Pair<String, MonitorRoomAction>>()
        val marks = mutableListOf<String>()
        val strings = monitorStringsFor(AppLanguage.ZH_CN)
        forEachTypographyAppearance(1030, 680, { dark ->
            LiveRecDesktopTheme(dark) {
                CompositionLocalProvider(LocalWindowChromeActions provides WindowChromeActions(false, {}, {}, {})) {
                    Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        MacSidebar(
                            selected = NavItem.MONITOR, onSelect = {}, liveBadge = 2, recordingBadge = 1,
                            convertingBadge = 1, isMonitoring = true, totalKbps = 6800,
                            diskFreeBytes = 420_000_000_000L, diskTotalBytes = 1_000_000_000_000L,
                            diskRootPath = "E:/Recordings", isLowDisk = false, isDark = dark,
                            modifier = Modifier.width(196.dp).fillMaxHeight(),
                        )
                        Box(Modifier.weight(1f)) {
                            MonitorWorkbench(
                                streamers, statuses, sessions.first, emptyMap(), MonitorConfig(),
                                isMonitoring = true, allowRecordingPulse = false, onAdd = {}, onBatchCheck = {},
                                onManualRecord = {}, onSniffer = {}, onToggleScheduling = {}, onOpenSettings = {},
                                onRoomAction = { room, action -> actions += room.id to action },
                                onAddMarker = { marks += it.key }, wideThreshold = 820.dp, replaySessions = sessions.second,
                            )
                        }
                    }
                }
            }
        }) { scene, dark, scale ->
            fun tap(tag: String) = scene.pointerTap(checkNotNull(scene.findByTag(tag)) { tag }.boundsInRoot.center)
            actions.clear()
            marks.clear()
            tap("view-mode:List")
            assertEquals(true, scene.findByTag("view-mode:List")!!.config[SemanticsProperties.Selected])
            val bounds = streamers.map { scene.findByTag("monitor-row:${it.id}")!!.boundsInRoot }
            assertTrue(bounds.zipWithNext().all { (first, second) -> first.bottom < second.top })
            assertTrue(bounds.last().bottom <= 680 * scale)
            scene.capture(typographyCaptureName("monitor-list", dark, scale))
            tap("monitor-mark:s1")
            scene.pointerTap(scene.findText(strings.replaySaveLabel)!!.boundsInRoot.center)
            scene.pointerTap(scene.findText(strings.actionCardRetryCheck)!!.boundsInRoot.center)
            assertEquals(listOf(streamers.first().sessionKey), marks)
            assertEquals(listOf("s2" to MonitorRoomAction.SaveReplay, "s4" to MonitorRoomAction.Check), actions)
            assertNull(scene.findByTag("monitor-detail"))
            tap("monitor-details:s3")
            val inspector = scene.findByTag("monitor-detail")!!.boundsInRoot
            listOf("monitor-kpi-recording", "monitor-kpi-replay", "monitor-attention", "view-mode:Grid").forEach { tag ->
                val button = scene.findByTag(tag)!!
                assertTrue(tag, button.boundsInRoot.width >= button.size.width - 1f && button.boundsInRoot.right < inspector.left)
            }
            scene.capture(typographyCaptureName("monitor-list-inspector", dark, scale))
            tap("monitor-kpi-recording")
            tap("view-mode:Grid")
            assertNotNull(scene.findByTag("monitor-row:s1"))
            assertNull(scene.findByTag("monitor-row:s2"))
        }
    }

    @Test
    fun `monitor workbench defaults collapsed, supports filter, search, detail drawer, and compact 980x640`() {
        val (streamers, statuses, sessionsPair) = sampleFixture()
        val (recSessions, replaySessions) = sessionsPair
        val directory = mapOf(
            streamers[0].sessionKey to RoomDirectory.Entry("深夜杂谈 · 原画", "晚安星野", fetchedAtMillis = System.currentTimeMillis()),
            streamers[1].sessionKey to RoomDirectory.Entry("高能时刻回放中", "林间小鹿鹿", fetchedAtMillis = System.currentTimeMillis()),
        )
        val ms = monitorStringsFor(AppLanguage.ZH_CN)

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1160, 720), 1f) {
                    LiveRecDesktopTheme(isDark = dark, language = AppLanguage.ZH_CN) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MonitorWorkbench(
                                streamers = streamers,
                                statuses = statuses,
                                activeSessions = recSessions,
                                directory = directory,
                                config = MonitorConfig(),
                                isMonitoring = true,
                                allowRecordingPulse = false,
                                onAdd = {},
                                onBatchCheck = {},
                                onManualRecord = {},
                                onSniffer = {},
                                onToggleScheduling = {},
                                onRoomAction = { _, _ -> },
                                onOpenSettings = {},
                                wideThreshold = 820.dp,
                                replaySessions = replaySessions,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()

                    // 1) 右侧详情与概览检视栏默认折叠，底部浮动状态栏已移除
                    assertNull("默认应折叠右侧检视栏", scene.findByTag("monitor-context"))
                    assertNull("未点击卡片前不应展开详情面板", scene.findByTag("monitor-detail"))
                    assertNotNull("顶栏应显示精简计数副标题", scene.findText(ms.topBarStreamerCount(4)))
                    assertNotNull("顶栏应显示自动调度胶囊", scene.findText(ms.schedulingActive))
                    assertNotNull("顶栏应显示工具下拉菜单", scene.findText(ms.toolsMenuLabel))
                    assertNotNull("顶栏应显示添加主播按钮", scene.findText(ms.addStreamerLabel))

                    // 空闲卡片次按钮为安全的「立即检测」，已取消危险「仅检测」切换
                    assertNotNull("空闲卡片应提供立即检测安全动作", scene.findText(ms.actionCardCheckNow))
                    assertNull("卡片主操区不应再出现易误触的「仅检测」按钮", scene.findText("仅检测"))

                    scene.capture(if (dark) "batch2-monitor-zh-CN-dark.png" else "batch2-monitor-zh-CN-light.png")

                    if (dark) {
                        // 2) 点击主播卡片打开右侧详情，验证右列卡片不被抽屉遮挡且保持可读宽度，再点击返回收起
                        val s1BoundsBefore = scene.findByTag("monitor-row:s1")!!.boundsInRoot
                        val detailTrigger = scene.findByTag("monitor-details:s1")
                        assertNotNull("s1 详情触发区应存在", detailTrigger)
                        detailTrigger!!.config[SemanticsActions.OnClick].action?.invoke()
                        scene.render()

                        val detailNode = scene.findByTag("monitor-detail")
                        assertNotNull("点击卡片后应展开右侧详情抽屉", detailNode)
                        assertTrue("详情抽屉应完整贴合 1160dp 视口内", detailNode!!.boundsInRoot.right <= 1160f)
                        val s1BoundsAfter = scene.findByTag("monitor-row:s1")!!.boundsInRoot
                        val s2BoundsAfter = scene.findByTag("monitor-row:s2")!!.boundsInRoot
                        assertEquals("展开右侧详情抽屉时左侧卡片水平位置不应跳变", s1BoundsBefore.left, s1BoundsAfter.left, 0.5f)
                        assertEquals("展开右侧详情抽屉时左侧卡片垂直位置不应抖动", s1BoundsBefore.top, s1BoundsAfter.top, 0.5f)
                        assertTrue("右列卡片右侧应完整位于抽屉左缘之外不被遮挡", s2BoundsAfter.right <= detailNode.boundsInRoot.left - 8f)
                        assertTrue("展开抽屉后卡片仍应保持宽敞可读宽度", s2BoundsAfter.width >= 300f)
                        scene.capture("batch2-monitor-detail-dark.png")

                        scene.click(ms.detailCloseLabel)
                        assertNull("关闭详情后抽屉应自动收起", scene.findByTag("monitor-detail"))

                        // 3) 录制中胶囊筛选与恢复
                        scene.findByTag("monitor-kpi-recording")!!.config[SemanticsActions.OnClick].action?.invoke()
                        scene.render()
                        assertNotNull(scene.findByTag("monitor-row:s1"))
                        assertNull("选中录制中筛选后不应显示仅回放卡片", scene.findByTag("monitor-row:s2"))

                        scene.findByTag("monitor-kpi-recording")!!.config[SemanticsActions.OnClick].action?.invoke()
                        scene.render()
                        assertNotNull(scene.findByTag("monitor-row:s2"))

                        // 4) 顶部搜索栏过滤与清空恢复
                        val searchNode = scene.semanticsNodes().firstOrNull {
                            it.config.getOrNull(SemanticsActions.SetText) != null
                        }
                        assertNotNull("顶部应存在搜索输入框", searchNode)
                        searchNode!!.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("小鹿鹿"))
                        scene.render()
                        assertNotNull("搜索关键词应命中 s2", scene.findByTag("monitor-row:s2"))
                        assertNull("搜索关键词应过滤掉 s1", scene.findByTag("monitor-row:s1"))

                        searchNode.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(""))
                        scene.render()
                        assertNotNull("清空搜索后 s1 应恢复显示", scene.findByTag("monitor-row:s1"))
                    }
                }
            }
        }

        // 5) 980x640 窄屏窗口：顶栏筛选条不裁剪，且打开/关闭详情弹层后不残留选中态
        val replayTargetHistory = mutableListOf<String?>()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true, language = AppLanguage.ZH_CN) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        MonitorWorkbench(
                            streamers = streamers,
                            statuses = statuses,
                            activeSessions = recSessions,
                            directory = directory,
                            config = MonitorConfig(),
                            isMonitoring = true,
                            allowRecordingPulse = false,
                            onAdd = {},
                            onBatchCheck = {},
                            onManualRecord = {},
                            onSniffer = {},
                            onToggleScheduling = {},
                            onRoomAction = { _, _ -> },
                            onOpenSettings = {},
                            wideThreshold = 1000.dp,
                            replaySessions = replaySessions,
                            onReplayTargetSelected = { replayTargetHistory += it },
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                scene.assertNoVisualOverflow(ms.topBarTitle, "980x640 topBarTitle")
                scene.assertNoVisualOverflow(ms.addStreamerLabel, "980x640 addStreamerLabel")
                val addBtn = scene.findText(ms.addStreamerLabel)!!
                assertTrue("980x640 添加按钮右侧不可溢出窗口", addBtn.boundsInRoot.right <= 980f)
                scene.capture("batch2-monitor-980x640-dark.png")

                // 窄屏打开详情 -> 点击关闭弹层，验证 selectedId 被同步清空而非残留旧房间
                scene.findByTag("monitor-details:s1")!!.config[SemanticsActions.OnClick].action?.invoke()
                scene.render()
                assertEquals(streamers[0].sessionKey, replayTargetHistory.lastOrNull())
                scene.findByTag("monitor-dialog-close")!!.config[SemanticsActions.OnClick].action?.invoke()
                scene.render()
                assertNull("窄屏关闭详情弹层后必须重置 selectedReplayKey 为 null", replayTargetHistory.last())
            }
        }
    }

    @Test
    fun `renders MonitorWorkbench cleanly across all other 8 languages without clipping`() {
        val (streamers, statuses, sessionsPair) = sampleFixture()
        val (recSessions, replaySessions) = sessionsPair
        val directory = mapOf(
            streamers[0].sessionKey to RoomDirectory.Entry("Late Night Talk · Source", "Hoshino", fetchedAtMillis = System.currentTimeMillis()),
        )

        for (lang in AppLanguage.entries.filter { it != AppLanguage.ZH_CN }) {
            val ms = monitorStringsFor(lang)
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1160, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true, language = lang) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MonitorWorkbench(
                                streamers = streamers,
                                statuses = statuses,
                                activeSessions = recSessions,
                                directory = directory,
                                config = MonitorConfig(),
                                isMonitoring = true,
                                allowRecordingPulse = false,
                                onAdd = {},
                                onBatchCheck = {},
                                onManualRecord = {},
                                onSniffer = {},
                                onToggleScheduling = {},
                                onRoomAction = { _, _ -> },
                                onOpenSettings = {},
                                wideThreshold = 820.dp,
                                replaySessions = replaySessions,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.assertNoVisualOverflow(ms.topBarTitle, "${lang.code} topBarTitle")
                    scene.assertNoVisualOverflow(ms.toolsMenuLabel, "${lang.code} toolsMenuLabel")
                    scene.assertNoVisualOverflow(ms.addStreamerLabel, "${lang.code} addStreamerLabel")

                    val filterAll = scene.findText(ms.filterAllLabel(streamers.size))
                    val searchField = scene.semanticsNodes().firstOrNull {
                        it.config.getOrNull(SemanticsActions.SetText) != null
                    }
                    assertNotNull("${lang.code} filterAll missing", filterAll)
                    assertNotNull("${lang.code} searchField missing", searchField)
                    assertTrue(
                        "${lang.code} filter pills must not collide with search field",
                        filterAll!!.boundsInRoot.right < searchField!!.boundsInRoot.left,
                    )
                    if (lang == AppLanguage.DE) {
                        scene.findByTag("monitor-details:s1")!!.config[SemanticsActions.OnClick].action?.invoke()
                        scene.render()
                        assertNotNull(scene.findByTag("monitor-detail"))
                        assertNotNull("DE detail must localize quality label", scene.findText(ms.detailQualityLabel(ms.qualityLabelSource)))
                        assertNull("DE detail must not leak Chinese quality", scene.findText(ms.detailQualityLabel("原画")))
                        scene.click(ms.detailCloseLabel)
                    }
                    scene.capture("batch2-monitor-${lang.code}-dark.png")
                }
            }
        }
    }

    @Test
    fun `AddStreamerDialog removes surge sliders and ManualRecordDialog localizes cleanly`() {
        for (lang in listOf(AppLanguage.ZH_CN, AppLanguage.DE)) {
            val ms = monitorStringsFor(lang)
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1080, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true, language = lang) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            AddStreamerDialog(onDismissRequest = {})
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.click(ms.modeCompactReplay)
                    assertNotNull("${lang.code} AddStreamerDialog missing replay surge hint", scene.findText(ms.addDialogReplaySurgeHint))
                    assertNull("AddStreamerDialog 不应内嵌 3 条灵敏度滑块", scene.findText("触发时间窗"))
                    scene.capture("batch2-add-dialog-${lang.code}.png")

                    if (lang == AppLanguage.DE) {
                        val pickerBox = scene.findByTag("streamer-replay-duration-picker")!!
                        val pickerTrigger = pickerBox.children.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                        pickerTrigger.config[SemanticsActions.OnClick].action?.invoke()
                        scene.render()
                        assertNotNull("DE duration picker header must localize", scene.findText(ms.pickerInputTitle))
                        scene.assertNoVisualOverflow(ms.pickerApplyLabel, "DE duration picker apply")
                        assertNull("DE duration picker must not leak Chinese Apply", scene.findText("应用"))
                        scene.capture("batch2-duration-picker-de.png")
                    }
                }
            }
        }

        for (lang in listOf(AppLanguage.EN, AppLanguage.JA)) {
            val ms = monitorStringsFor(lang)
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1080, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true, language = lang) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            ManualRecordDialog(
                                onDismissRequest = {},
                                onStarted = {},
                                onOpenChannelsSniffer = {},
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.assertNoVisualOverflow(ms.manualDialogTitle, "${lang.code} manualDialogTitle")
                    scene.assertNoVisualOverflow(ms.manualDialogConfirm, "${lang.code} manualDialogConfirm")
                    scene.click(PlatformId.BILIBILI.localizedName(ms))
                    scene.click(PlatformId.CHANNELS.localizedName(ms))
                    scene.assertNoVisualOverflow(ms.manualDialogChannelsButton, "${lang.code} manualDialogChannelsButton")
                    scene.capture("batch2-manual-dialog-${lang.code}.png")
                }
            }
        }
    }
}
