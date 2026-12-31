package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.liverec.desktop.ui.components.PassAvatarBleed
import com.liverec.desktop.ui.components.StreamerAvatarVisual
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Surface
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.translate.BuiltInSubtitleState
import com.liverec.desktop.translate.BuiltInSubtitleStatus
import com.liverec.desktop.translate.GlossaryStore
import com.liverec.desktop.translate.SubtitleGlossary
import com.liverec.desktop.translate.SubtitleKeyStore
import com.liverec.desktop.translate.SubtitleKeys
import com.liverec.desktop.translate.SubtitleStorageUsage
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.player.PlaybackAbRepeat
import com.liverec.desktop.ui.alert.LiveAlertPopupCard
import com.liverec.desktop.ui.components.DesktopDropOverlay
import com.liverec.desktop.ui.components.DesktopDropdown
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.DesktopTextField
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.ModalBlurTracker
import com.liverec.desktop.ui.components.SubtitleSettingsContent
import com.liverec.desktop.ui.components.SubtitleSettingsRoute
import com.liverec.desktop.ui.components.WindowCaptionButtons
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.components.WindowDragHandleArea
import com.liverec.desktop.ui.components.desktopCanvasAtmosphere
import com.liverec.desktop.ui.player.PlayerClock
import com.liverec.desktop.ui.player.PlayerIconButton
import com.liverec.desktop.ui.player.PlayerPillButton
import com.liverec.desktop.ui.player.PlayerSeekBar
import com.liverec.desktop.ui.screens.AboutScreen
import com.liverec.desktop.ui.screens.ConversionWorkbench
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.SettingsScreen
import com.liverec.desktop.ui.screens.SettingsTab
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.swing.SwingUtilities

class Batch6UiRedesignTest {

    private fun TypographyScene.hasTag(tag: String): Boolean =
        semanticsNodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun sampleStreamers(): List<Streamer> = listOf(
        Streamer(
            id = "s1",
            platform = PlatformId.BILIBILI,
            roomInput = "21452505",
            roomId = "21452505",
            displayName = "晚安星野",
            keepForever = true,
        ),
        Streamer(
            id = "s2",
            platform = PlatformId.MISSEVAN,
            roomInput = "6678910",
            roomId = "6678910",
            displayName = "FM声优电台 · 云栖",
        ),
        Streamer(
            id = "s3",
            platform = PlatformId.DOUYIN,
            roomInput = "88401293",
            roomId = "88401293",
            displayName = "林间小鹿鹿",
            autoRecord = false,
        ),
        Streamer(
            id = "s4",
            platform = PlatformId.HUYA,
            roomInput = "520991",
            roomId = "520991",
            displayName = "夜行者阿凯",
        ),
    )

    @Test
    fun `apple macOS shell monitor renders cleanly in light dark and 980x640 minimum window`() {
        val streamers = sampleStreamers()
        val statuses = mapOf(
            "s1" to RoomStatus("s1", MonitorPhase.RECORDING),
            "s2" to RoomStatus("s2", MonitorPhase.RECORDING),
            "s3" to RoomStatus("s3", MonitorPhase.WATCH_ONLY),
            "s4" to RoomStatus("s4", MonitorPhase.BACKOFF, lastError = "连接超时，退避重试"),
        )
        val sessions = listOf(
            RecordingSession(
                key = streamers[0].sessionKey,
                platform = streamers[0].platform,
                roomInput = streamers[0].roomInput,
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(outputDurationMillis = 6_138_000L, kbps = 6800, bytesTotal = 4_820_000_000L),
            ),
            RecordingSession(
                key = streamers[1].sessionKey,
                platform = streamers[1].platform,
                roomInput = streamers[1].roomInput,
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(outputDurationMillis = 2_284_000L, kbps = 320, bytesTotal = 92_400_000L),
            ),
        )
        val directory = mapOf(
            streamers[0].sessionKey to RoomDirectory.Entry("深夜杂谈与弹幕点歌 · 1080P", "晚安星野", fetchedAtMillis = System.currentTimeMillis()),
            streamers[1].sessionKey to RoomDirectory.Entry("猫耳语音厅 · 睡前有声剧场", "云栖", fetchedAtMillis = System.currentTimeMillis()),
        )

        val targets = listOf(
            Triple(false, 1160 to 720, "batch6-monitor-shell-light-1160.png"),
            Triple(true, 1160 to 720, "batch6-monitor-shell-dark-1160.png"),
            Triple(false, 980 to 640, "batch6-monitor-shell-light-980.png"),
        )
        for ((dark, dims, fileName) in targets) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(dims.first, dims.second), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MacSidebar(
                                selected = NavItem.MONITOR,
                                onSelect = {},
                                liveBadge = 2,
                                recordingBadge = 2,
                                convertingBadge = 3,
                                isMonitoring = true,
                                totalKbps = 7120,
                                diskFreeBytes = 428_600_000_000L,
                                diskTotalBytes = 1_000_000_000_000L,
                                diskRootPath = "E:\\Recordings",
                                isLowDisk = false,
                                isDark = dark,
                                modifier = Modifier.width(204.dp).fillMaxHeight(),
                            )
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                MonitorWorkbench(
                                    streamers = streamers,
                                    statuses = statuses,
                                    activeSessions = sessions,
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
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val allTexts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue(allTexts.contains("晚安星野"))
                    assertTrue(allTexts.contains("猫耳FM"))
                    assertTrue(allTexts.contains("FM声优电台 · 云栖"))
                    if (dims.first >= 1160) {
                        assertFalse("Default workbench hides idle overview panel to keep cards wide", scene.hasTag("monitor-context"))
                        scene.capture(fileName)
                        val toggle = scene.semanticsNodes().single {
                            it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("切换检视栏")
                        }
                        assertTrue(toggle.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action?.invoke() == true)
                        scene.render()
                        assertTrue("1160x720 must dock right inspector when toggled", scene.hasTag("monitor-context"))
                    } else {
                        assertTrue("980x640 must collapse right inspector", !scene.hasTag("monitor-context"))
                        scene.capture(fileName)
                    }
                }
            }
        }
    }

    @Test
    fun `settings uses top pill tabs without nested left sidebar and switches to subtitle tab`() {
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1160, 720), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MacSidebar(
                                selected = NavItem.SETTINGS,
                                onSelect = {},
                                liveBadge = 2,
                                recordingBadge = 2,
                                convertingBadge = 1,
                                isMonitoring = true,
                                totalKbps = 2400,
                                diskFreeBytes = 428_600_000_000L,
                                diskTotalBytes = 1_000_000_000_000L,
                                diskRootPath = "E:\\Recordings",
                                isLowDisk = false,
                                isDark = dark,
                                modifier = Modifier.width(204.dp).fillMaxHeight(),
                            )
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                SettingsScreen(
                                    onOpenUsage = {},
                                    configFlow = MutableStateFlow(MonitorConfig()),
                                    streamersFlow = MutableStateFlow(sampleStreamers()),
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val nodes = scene.semanticsNodes()
                    val tab1 = nodes.first {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == SettingsTab.RECORDING.title }
                    }
                    val tab2 = nodes.first {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == SettingsTab.DANMAKU.title }
                    }
                    assertTrue(kotlin.math.abs(tab1.boundsInRoot.top - tab2.boundsInRoot.top) < 4f)
                    assertTrue(tab2.boundsInRoot.left > tab1.boundsInRoot.right)
                    scene.click(SettingsTab.SUBTITLE.title)
                    val texts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue(texts.any { it.contains("内置字幕引擎与组件") })
                    scene.capture(if (dark) "batch6-settings-subtitle-dark.png" else "batch6-settings-subtitle-light.png")
                }
            }
        }
    }

    @Test
    fun `unified task workbench and about hero render cleanly in both themes`() {
        val converts = listOf(
            ConvertTask("c1", File("E:/rec/s1"), ConvertMode.TRANSMUX, "晚安星野 · 无损转封装", ConvertPhase.RUNNING, 0.72f, "ffmpeg -c copy 处理中…"),
        )
        val exports = listOf(
            ExportJob("e1", "p1", "高光切片合辑", ExportPhase.COMPLETED, 1f, "已完成", File("E:/exports/clip.mp4")),
        )
        val subtitles = mapOf(
            "E:/rec/s2" to SubtitleTaskState("识别中", 0.65f, "seg_001.flv", busy = true),
        )
        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(960, 640), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Surface(color = AppleColors.WindowBackground) {
                            ConversionWorkbench(
                                tasks = converts,
                                maxConcurrent = 2,
                                onConcurrencyChange = {},
                                onCancelAll = {},
                                onClearHistory = {},
                                onRemove = {},
                                onCancel = {},
                                onRetry = {},
                                onOpenFolder = {},
                                onPlayOutput = {},
                                exportJobs = exports,
                                subtitleJobs = subtitles,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val texts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue(texts.any { it.contains("语音字幕") })
                    assertTrue(texts.any { it.contains("剪辑导出") })
                    scene.capture(if (dark) "batch6-queue-dark.png" else "batch6-queue-light.png")
                }
                TypographyScene(IntSize(960, 640), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Surface(color = AppleColors.WindowBackground) {
                            AboutScreen(onOpenUsage = {})
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.layout("西瓜录制 · MeloCap")
                    scene.capture(if (dark) "batch6-about-dark.png" else "batch6-about-light.png")
                }
            }
        }
    }

    @Test
    fun `built-in subtitle core engine screens render cleanly in both themes`() {
        val dir = java.nio.file.Files.createTempDirectory("batch6-subtitle-ui").toFile()
        val keyStore = SubtitleKeyStore(File(dir, "subtitle-keys.json"))
        val glossaryStore = GlossaryStore(File(dir, "subtitle-glossary.json")).apply {
            add("下饭操作", "Clumsy play", "游戏黑话")
            add("草", "lol", "日语弹幕感叹")
        }
        SubtitleKeys.init(keyStore)
        SubtitleGlossary.init(glossaryStore)
        val cfg = MonitorConfig(
            subtitleModuleEnabled = true,
            subtitleRecognizeOnly = false,
            subtitleTranslate = true,
            subtitleModel = MonitorConfig().subtitleModel.copy(
                enableTranslation = true,
                translationProvider = "DEEPSEEK",
                translationModel = "deepseek-chat",
            ),
        )
        val state = BuiltInSubtitleState(
            status = BuiltInSubtitleStatus.RUNTIME_MISSING,
            engineMode = "local",
            message = "内置本地引擎待导入",
            storage = SubtitleStorageUsage(dir, 0L, 0L, 0L, emptyList(), emptyList(), glossaryBytes = 128L, glossaryTermCount = 2),
        )
        val routes = listOf(
            SubtitleSettingsRoute.CORE_ENGINE to "core-hub",
            SubtitleSettingsRoute.ENGINE_PICKER to "engine-picker",
            SubtitleSettingsRoute.ASR_PICKER to "asr-picker",
            SubtitleSettingsRoute.GLOSSARY to "glossary",
        )
        try {
            for (dark in listOf(false, true)) {
                val suffix = if (dark) "dark" else "light"
                for ((route, slug) in routes) {
                    SwingUtilities.invokeAndWait {
                        TypographyScene(IntSize(960, 820), 1f) {
                            LiveRecDesktopTheme(dark) {
                                Surface(color = AppleColors.WindowBackground) {
                                    Column(
                                        Modifier.fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(24.dp),
                                    ) {
                                        SubtitleSettingsContent(
                                            config = cfg,
                                            state = state,
                                            onChange = {},
                                            initialRoute = route,
                                        )
                                    }
                                }
                            }
                        }.use { scene ->
                            scene.render()
                            scene.capture("batch6-subtitle-$slug-$suffix.png")
                        }
                    }
                }
            }
        } finally {
            SubtitleKeys.resetForTest()
            SubtitleGlossary.resetForTest()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `luxury shell modal drop overlay player hud and alert popup capture cleanly`() {
        val streamers = sampleStreamers()
        val statuses = mapOf(
            "s1" to RoomStatus("s1", MonitorPhase.RECORDING),
            "s3" to RoomStatus("s3", MonitorPhase.WATCH_ONLY),
            "s4" to RoomStatus("s4", MonitorPhase.BACKOFF, lastError = "连接超时，退避重试"),
        )
        val sessions = listOf(
            RecordingSession(
                key = streamers[0].sessionKey,
                platform = streamers[0].platform,
                roomInput = streamers[0].roomInput,
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(outputDurationMillis = 6_138_000L, kbps = 6800, bytesTotal = 4_820_000_000L),
            ),
        )
        val directory = mapOf(
            streamers[0].sessionKey to RoomDirectory.Entry("深夜杂谈与弹幕点歌 · 1080P", "晚安星野", fetchedAtMillis = System.currentTimeMillis()),
        )
        val chromeActions = WindowChromeActions(isMaximized = false, onMinimize = {}, onToggleMaximize = {}, onClose = {})

        for (dark in listOf(false, true)) {
            val suffix = if (dark) "dark" else "light"
            SwingUtilities.invokeAndWait {
                var addClicks = 0
                var navSelected: NavItem? = null
                // 1. Frameless shell with WindowCaptionButtons + single MonitorWorkbench
                TypographyScene(IntSize(1160, 720), 1f) {
                    LiveRecDesktopTheme(dark) {
                        CompositionLocalProvider(LocalWindowChromeActions provides chromeActions) {
                            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground).desktopCanvasAtmosphere()) {
                                MacSidebar(
                                    selected = NavItem.MONITOR,
                                    onSelect = { navSelected = it },
                                    liveBadge = 1,
                                    recordingBadge = 1,
                                    convertingBadge = 1,
                                    isMonitoring = true,
                                    totalKbps = 6800,
                                    diskFreeBytes = 428_600_000_000L,
                                    diskTotalBytes = 1_000_000_000_000L,
                                    diskRootPath = "E:\\Recordings",
                                    isLowDisk = false,
                                    isDark = dark,
                                    modifier = Modifier.width(204.dp).fillMaxHeight(),
                                )
                                Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    MonitorWorkbench(
                                        streamers = streamers,
                                        statuses = statuses,
                                        activeSessions = sessions,
                                        directory = directory,
                                        config = MonitorConfig(),
                                        isMonitoring = true,
                                        allowRecordingPulse = false,
                                        onAdd = { addClicks++ },
                                        onBatchCheck = {},
                                        onManualRecord = {},
                                        onSniffer = {},
                                        onToggleScheduling = {},
                                        onRoomAction = { _, _ -> },
                                        onOpenSettings = {},
                                        wideThreshold = 820.dp,
                                    )
                                }
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.capture("luxury-shell-monitor-$suffix.png")
                    scene.click("添加主播")
                    scene.click("录播媒体库")
                    assertTrue("Top bar action must remain clickable inside WindowDragHandleArea", addClicks == 1)
                    assertTrue("Sidebar item must remain clickable inside WindowDragHandleArea", navSelected == NavItem.LIBRARY)
                }

                // 2. Frosted modal over blurred backdrop
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(dark) {
                        val tracker = remember { ModalBlurTracker() }
                        CompositionLocalProvider(
                            LocalModalBlurTracker provides tracker,
                            LocalWindowChromeActions provides chromeActions,
                        ) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(AppleColors.WindowBackground)
                                    .desktopCanvasAtmosphere()
                                    .then(if (tracker.activeCount > 0) Modifier.blur(7.dp) else Modifier),
                            ) {
                                MonitorWorkbench(
                                    streamers = streamers,
                                    statuses = statuses,
                                    activeSessions = sessions,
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
                                )
                            }
                            DesktopModalDialog(
                                onDismissRequest = {},
                                title = "添加监控主播",
                                subtitle = "填入房间号或分享链接，开播自动监测与抓取",
                                width = 460.dp,
                                confirmButton = {
                                    DesktopPrimaryButton(onClick = {}) { Text("确认添加") }
                                },
                                dismissButton = {
                                    DesktopSecondaryButton(onClick = {}) { Text("取消") }
                                },
                            ) {
                                DesktopTextField(
                                    value = "https://live.bilibili.com/21452505",
                                    onValueChange = {},
                                    label = "直播间号或链接",
                                    placeholder = "粘贴 B站 / 抖音 / 虎牙 / 斗鱼等分享链接",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                DesktopDropdown(
                                    options = listOf("原画", "蓝光", "超清"),
                                    selected = "原画",
                                    labelFor = { it },
                                    onSelect = {},
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.layout("添加监控主播")
                    scene.capture("luxury-modal-blur-$suffix.png")
                }

                // 3. Drag-and-drop overlay
                TypographyScene(IntSize(980, 640), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            DesktopDropOverlay(visible = true, modifier = Modifier.fillMaxSize())
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.capture("luxury-drop-overlay-$suffix.png")
                }

                // 4. LiveAlertPopupCard
                TypographyScene(IntSize(400, 178), 1f) {
                    LiveRecDesktopTheme(dark) {
                        LiveAlertPopupCard(
                            streamer = streamers[0],
                            onRecord = {},
                            onOpenBrowser = {},
                            onClose = {},
                            floatingCanvas = true,
                            allowMotion = false,
                            allowDiskAvatarLookup = false,
                            previewLiveTitle = "深夜杂谈与弹幕点歌 · 1080P",
                        )
                    }
                }.use { scene ->
                    scene.render()
                    scene.capture("luxury-live-alert-$suffix.png")
                }
            }
        }

        // 5. Player HUD floating frosted dark capsules
        SwingUtilities.invokeAndWait {
            val chrome = WindowChromeActions(isMaximized = false, onMinimize = {}, onToggleMaximize = {}, onClose = {})
            TypographyScene(IntSize(1024, 580), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF0A0C12))) {
                            val topCapsuleShape = RoundedCornerShape(16.dp)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(topCapsuleShape)
                                        .background(Color(0xCC12141C))
                                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), topCapsuleShape)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, onClick = {}, contentDescription = "返回")
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("晚安星野 · 深夜杂谈与弹幕点歌", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text("第 1/2 段 · 1920×1080", color = Color.White.copy(alpha = 0.58f), fontSize = 10.sp)
                                    }
                                    PlayerPillButton("字幕", onClick = {}, active = true)
                                    Spacer(Modifier.width(4.dp))
                                    PlayerIconButton(Icons.Default.Info, onClick = {}, contentDescription = "视频属性")
                                    Spacer(Modifier.width(4.dp))
                                    PlayerIconButton(Icons.Default.Settings, onClick = {}, contentDescription = "播放设置")
                                    Spacer(Modifier.width(8.dp))
                                    WindowCaptionButtons(onDarkSurface = true)
                                }
                            }
                            val bottomCapsuleShape = RoundedCornerShape(18.dp)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(bottomCapsuleShape)
                                        .background(Color(0xD612141C))
                                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), bottomCapsuleShape)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                ) {
                                    PlayerSeekBar(
                                        positionMillis = 385_000L,
                                        durationMillis = 1_000_000L,
                                        abRepeat = PlaybackAbRepeat(startMs = 200_000L, endMs = 450_000L),
                                        bookmarks = emptyList(),
                                        onSeek = {},
                                    )
                                    Row(
                                        Modifier.fillMaxWidth().padding(top = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        PlayerIconButton(Icons.Default.Pause, onClick = {}, contentDescription = "暂停")
                                        PlayerClock(positionMillis = 385_000L, durationMillis = 1_000_000L, remaining = false)
                                        Spacer(Modifier.weight(1f))
                                        PlayerPillButton("1.25x", onClick = {}, active = true)
                                        PlayerPillButton("A-B 区间", onClick = {}, active = true)
                                        PlayerIconButton(Icons.AutoMirrored.Filled.VolumeUp, onClick = {}, contentDescription = "音量")
                                        PlayerIconButton(Icons.Default.ContentCut, onClick = {}, contentDescription = "切片")
                                        PlayerIconButton(Icons.Default.Fullscreen, onClick = {}, contentDescription = "全屏")
                                    }
                                }
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                scene.capture("luxury-player-hud-dark.png")
            }
        }
    }

    @Test
    fun `DesktopModalDialog exposes window caption controls above modal so frameless window stays movable and minimizable`() {
        var minimized = false
        var toggledMax = false
        SwingUtilities.invokeAndWait {
            val chrome = WindowChromeActions(
                isMaximized = false,
                onMinimize = { minimized = true },
                onToggleMaximize = { toggledMax = true },
                onClose = {},
            )
            TypographyScene(IntSize(1080, 720), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            DesktopModalDialog(
                                onDismissRequest = {},
                                title = "全能资源嗅探工作台",
                                subtitle = "验证弹窗打开期间顶部窗控与拖拽区可用",
                                width = 960.dp,
                                maxHeight = 680.dp,
                            ) {
                                Text("正文内容", color = AppleColors.LabelPrimary)
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                val minNode = nodes.firstOrNull {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("最小化窗口")
                }
                val maxNode = nodes.firstOrNull {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("最大化窗口")
                }
                val titleNode = nodes.firstOrNull {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { s -> s.text == "全能资源嗅探工作台" }
                }
                assertTrue("弹窗打开时仍应保留最小化窗控按钮", minNode != null && minNode.boundsInRoot.width > 0f)
                assertTrue("弹窗打开时仍应保留最大化/还原窗控按钮", maxNode != null && maxNode.boundsInRoot.width > 0f)
                assertTrue("弹窗标题应正常渲染且位于顶部窗控栏下方", titleNode != null && titleNode.boundsInRoot.top >= minNode!!.boundsInRoot.bottom)

                minNode!!.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.action?.invoke()
                maxNode!!.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.action?.invoke()
            }
        }
        assertTrue("弹窗打开期间点击最小化按钮应触发主窗口最小化", minimized)
        assertTrue("弹窗打开期间点击最大化按钮应触发主窗口最大化切换", toggledMax)
    }

    @Test
    fun `WindowDragHandleArea coalesces pointer drags into window location while preserving child clicks and double clicks`() {
        var childClicks = 0
        var doubleClicks = 0
        val mockCursor = java.awt.Point(240, 150)
        val awtWindow = java.awt.Window(null).apply { setBounds(100, 120, 980, 640) }
        val dragScope = object : androidx.compose.ui.window.WindowScope {
            override val window: java.awt.Window = awtWindow
        }
        try {
            javax.swing.SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(400, 80), 1f) {
                    LiveRecDesktopTheme(true) {
                        CompositionLocalProvider(LocalWindowDragScope provides dragScope) {
                            WindowDragHandleArea(
                                onDoubleClick = { doubleClicks++ },
                                pointerScreenProvider = { java.awt.Point(mockCursor) },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Row(Modifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .testTag("drag-child-btn")
                                            .size(80.dp, 36.dp)
                                            .clickable { childClicks++ },
                                    )
                                }
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()

                    // 1) 拖拽标题栏空白区应精确驱动 AWT 窗口坐标且不误触子按钮
                    scene.pointerDown(Offset(200f, 30f))
                    mockCursor.setLocation(265, 195)
                    scene.pointerMove(Offset(265f, 75f), primaryPressed = true)
                    mockCursor.setLocation(310, 225)
                    scene.pointerMove(Offset(310f, 105f), primaryPressed = true)
                    scene.pointerUp(Offset(310f, 105f))
                    scene.render()

                    assertEquals("空白区拖拽不应误触子按钮", 0, childClicks)
                    assertEquals("拖拽结束不应误触发双击最大化", 0, doubleClicks)
                    assertEquals("窗口 X 坐标应精确跟随屏幕指针位移", 170, awtWindow.x)
                    assertEquals("窗口 Y 坐标应精确跟随屏幕指针位移", 195, awtWindow.y)

                    // 2) 点击拖拽条内子按钮伴随 5dp 手抖时仍应正常触发 onClick 且窗口不动
                    mockCursor.setLocation(200, 140)
                    scene.pointerDown(Offset(40f, 26f))
                    mockCursor.setLocation(204, 143)
                    scene.pointerMove(Offset(44f, 29f), primaryPressed = true)
                    scene.pointerUp(Offset(44f, 29f))
                    scene.render()

                    assertEquals("点击拖拽条内子按钮轻滑不应被拖拽抢占", 1, childClicks)
                    assertEquals("子按钮轻滑点击不应改变窗口位置 X", 170, awtWindow.x)
                    assertEquals("子按钮轻滑点击不应改变窗口位置 Y", 195, awtWindow.y)

                    // 3) 快速双击子按钮仅触发两次按钮点击，绝不应触发窗口双击最大化
                    Thread.sleep(60)
                    scene.pointerDown(Offset(40f, 26f))
                    scene.pointerUp(Offset(40f, 26f))
                    scene.render()

                    assertEquals("快速双击子按钮第2下仍应命中按钮点击", 2, childClicks)
                    assertEquals("双击子按钮绝不应触发窗口最大化/还原", 0, doubleClicks)

                    // 4) 快速双击空白区应正常触发窗口双击最大化/还原
                    mockCursor.setLocation(300, 140)
                    scene.pointerDown(Offset(240f, 30f))
                    scene.pointerUp(Offset(240f, 30f))
                    scene.render()
                    Thread.sleep(60)
                    scene.pointerDown(Offset(240f, 30f))
                    scene.pointerUp(Offset(240f, 30f))
                    scene.render()

                    assertEquals("空白区双击不应误触子按钮", 2, childClicks)
                    assertEquals("空白区双击应准确触发最大化切换", 1, doubleClicks)
                }
            }
        } finally {
            awtWindow.dispose()
        }
    }

    @Test
    fun `monitor right drawer preserves two columns cleanly at 1030dp`() {
        val streamers = sampleStreamers()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1030, 680), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        MonitorWorkbench(
                            streamers = streamers,
                            statuses = emptyMap(),
                            activeSessions = emptyList(),
                            directory = emptyMap(),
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
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val s1Before = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s1"
                }
                val s2Before = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s2"
                }
                assertTrue("1030dp 下应找到 s1 详情入口", s1Before != null)
                assertTrue("1030dp 下应找到 s2 详情入口", s2Before != null)
                assertTrue(
                    "打开检视栏前 1030dp 应呈双列并排布局",
                    kotlin.math.abs(s1Before!!.boundsInRoot.top - s2Before!!.boundsInRoot.top) < 6f &&
                        s2Before.boundsInRoot.left > s1Before.boundsInRoot.right,
                )
                scene.capture("batch6-monitor-light-1030.png")

                s1Before.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action?.invoke()
                scene.render()

                val detail = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-detail"
                }
                val s1After = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s1"
                }
                val s2After = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s2"
                }
                assertTrue("点击详情后应显示右侧检视栏", detail != null)
                assertTrue("打开检视栏后 s1/s2 仍应存在", s1After != null && s2After != null)
                assertTrue(
                    "1030dp 展开检视栏后左区仍应保持双列不塌缩且不被检视栏遮挡",
                    kotlin.math.abs(s1After!!.boundsInRoot.top - s2After!!.boundsInRoot.top) < 6f &&
                        s2After.boundsInRoot.left > s1After.boundsInRoot.right &&
                        s2After.boundsInRoot.right <= detail!!.boundsInRoot.left + 2f,
                )
                scene.capture("batch6-monitor-light-1030-detail.png")
            }
        }
    }

    @Test
    fun `full desktop shell at 1030x680 with 196dp sidebar preserves two 255dp columns when inspector opens`() {
        val streamers = sampleStreamers()
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1030, 680), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                        Box(Modifier.width(196.8.dp).fillMaxHeight().background(AppleColors.SidebarBackground))
                        Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            MonitorWorkbench(
                                streamers = streamers,
                                statuses = emptyMap(),
                                activeSessions = emptyList(),
                                directory = emptyMap(),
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
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val s1Before = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s1"
                }
                val s2Before = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s2"
                }
                assertTrue("全壳 1030x680 下应呈现 s1/s2", s1Before != null && s2Before != null)
                assertTrue(
                    "全壳 1030x680 开检视栏前应为双列布局",
                    kotlin.math.abs(s1Before!!.boundsInRoot.top - s2Before!!.boundsInRoot.top) < 6f &&
                        s2Before.boundsInRoot.left > s1Before.boundsInRoot.right,
                )

                s1Before.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action?.invoke()
                scene.render()

                val detail = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-detail"
                }
                val s1After = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s1"
                }
                val s2After = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-details:s2"
                }
                assertTrue("全壳 1030x680 点击后应展开右侧检视栏", detail != null)
                assertTrue(
                    "全壳 1030x680（含 196.8dp 侧栏）展开检视栏后 255dp 窄卡仍应保持双列不塌缩且不被检视栏遮挡",
                    s1After != null &&
                        s2After != null &&
                        kotlin.math.abs(s1After.boundsInRoot.top - s2After.boundsInRoot.top) < 6f &&
                        s2After.boundsInRoot.left > s1After.boundsInRoot.right &&
                        s2After.boundsInRoot.right <= detail!!.boundsInRoot.left + 2f,
                )
                scene.capture("batch6-monitor-shell-light-1030-detail.png")
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun `monitor drawer transition animates smoothly without overlap jump or glow downgrade`() {
        val streamers = sampleStreamers()
        val size = IntSize(1160, 680)
        SwingUtilities.invokeAndWait {
            val owners = mutableListOf<SemanticsOwner>()
            val surface = Surface.makeRasterN32Premul(size.width, size.height)
            val context = object : ComposeSceneContext {
                override val platformContext = object : PlatformContext by PlatformContext.Empty {
                    override val windowInfo = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize = size
                    }
                    override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                        override fun onSemanticsOwnerAppended(owner: SemanticsOwner) { owners += owner }
                        override fun onSemanticsOwnerRemoved(owner: SemanticsOwner) { owners -= owner }
                        override fun onSemanticsChange(owner: SemanticsOwner) {}
                        override fun onLayoutChange(owner: SemanticsOwner, semanticsNodeId: Int) {}
                    }
                }
            }
            val scene = CanvasLayersComposeScene(density = Density(1f), size = size, composeSceneContext = context)
            try {
                scene.setContent {
                    LiveRecDesktopTheme(isDark = true) {
                        Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            Box(Modifier.width(196.8.dp).fillMaxHeight().background(AppleColors.SidebarBackground))
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                MonitorWorkbench(
                                    streamers = streamers,
                                    statuses = emptyMap(),
                                    activeSessions = emptyList(),
                                    directory = emptyMap(),
                                    config = MonitorConfig(),
                                    isMonitoring = true,
                                    allowRecordingPulse = true,
                                    onAdd = {},
                                    onBatchCheck = {},
                                    onManualRecord = {},
                                    onSniffer = {},
                                    onToggleScheduling = {},
                                    onRoomAction = { _, _ -> },
                                    onOpenSettings = {},
                                    wideThreshold = 820.dp,
                                )
                            }
                        }
                    }
                }
                var frameTime = System.nanoTime()
                fun step(deltaMs: Long = 16L) {
                    frameTime += deltaMs * 1_000_000L
                    surface.canvas.clear(org.jetbrains.skia.Color.TRANSPARENT)
                    scene.render(surface.canvas.asComposeCanvas(), frameTime)
                }
                fun nodes(): List<SemanticsNode> {
                    fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
                    return owners.flatMap { walk(it.rootSemanticsNode) }
                }
                fun findTag(tag: String): SemanticsNode? =
                    nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun maxRegionLuma(
                    x0Raw: Float,
                    x1Raw: Float,
                    y0Raw: Float,
                    y1Raw: Float,
                ): Double {
                    val x0 = x0Raw.toInt().coerceIn(0, size.width - 1)
                    val x1 = x1Raw.toInt().coerceIn(x0, size.width - 1)
                    val y0 = y0Raw.toInt().coerceIn(0, size.height - 1)
                    val y1 = y1Raw.toInt().coerceIn(y0, size.height - 1)
                    val w = (x1 - x0 + 1).coerceAtLeast(1)
                    val h = (y1 - y0 + 1).coerceAtLeast(1)
                    val region = Bitmap()
                    try {
                        region.allocN32Pixels(w, h)
                        assertTrue("读取离屏区域像素失败", surface.readPixels(region, x0, y0))
                        var maxLuma = 0.0
                        for (y in 0 until h) {
                            for (x in 0 until w) {
                                val argb = region.getColor(x, y)
                                val r = (argb shr 16) and 0xFF
                                val g = (argb shr 8) and 0xFF
                                val b = argb and 0xFF
                                val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                                if (luma > maxLuma) maxLuma = luma
                            }
                        }
                        return maxLuma
                    } finally {
                        region.close()
                    }
                }
                // 采样卡片顶沿中右玻璃高光带（仅非降级态绘制，LocalIsWindowResizing = true 时整条消失）。
                fun maxTopGlassRibbonLuma(cardBounds: androidx.compose.ui.geometry.Rect): Double = maxRegionLuma(
                    x0Raw = cardBounds.left + cardBounds.width * 0.65f,
                    x1Raw = cardBounds.left + cardBounds.width * 0.85f,
                    y0Raw = cardBounds.top + 1f,
                    y1Raw = cardBounds.top + 5f,
                )

                repeat(4) { step(16L) }
                val s1InitialBounds = findTag("monitor-row:s1")!!.boundsInRoot
                val s2InitialBounds = findTag("monitor-row:s2")!!.boundsInRoot
                val replayBefore = findTag("monitor-kpi-replay")!!.boundsInRoot
                val attentionBefore = findTag("monitor-attention")!!.boundsInRoot
                val baselineRibbonLuma = maxTopGlassRibbonLuma(s1InitialBounds)
                assertTrue("基线状态下卡片顶沿应绘制玻璃高光带 (luma=$baselineRibbonLuma)", baselineRibbonLuma > 150.0)

                val trigger = findTag("monitor-details:s1")!!
                assertTrue(trigger.config[SemanticsActions.OnClick].action?.invoke() == true)

                var prevS1Top = s1InitialBounds.top
                var prevDetailLeft = Float.MAX_VALUE
                var maxSingleFrameTopJump = 0f
                var sawIntermediateDrawer = false
                for (i in 0 until 24) {
                    step(16L)
                    val s1 = findTag("monitor-row:s1")!!
                    val s2 = findTag("monitor-row:s2")!!
                    val detail = findTag("monitor-detail")
                    val topDelta = kotlin.math.abs(s1.boundsInRoot.top - prevS1Top)
                    if (topDelta > maxSingleFrameTopJump) maxSingleFrameTopJump = topDelta
                    prevS1Top = s1.boundsInRoot.top
                    if (detail != null && detail.boundsInRoot.width > 0f) {
                        assertTrue(
                            "展开过渡第 $i 帧右列卡片不应被抽屉遮挡 (s2.right=${s2.boundsInRoot.right}, detail.left=${detail.boundsInRoot.left})",
                            s2.boundsInRoot.right <= detail.boundsInRoot.left + 2f,
                        )
                        if (detail.boundsInRoot.left > 910f && detail.boundsInRoot.left < 1155f) {
                            sawIntermediateDrawer = true
                            val midRibbonLuma = maxTopGlassRibbonLuma(s1.boundsInRoot)
                            assertTrue(
                                "抽屉滑行期间卡片不得降级卸掉顶沿玻璃高光带 (frame=$i, luma=$midRibbonLuma, base=$baselineRibbonLuma)",
                                midRibbonLuma > 140.0,
                            )
                        }
                        assertTrue(
                            "展开过渡中抽屉左缘应单调向左推进 (frame=$i, prev=$prevDetailLeft, cur=${detail.boundsInRoot.left})",
                            detail.boundsInRoot.left <= prevDetailLeft + 0.5f,
                        )
                        prevDetailLeft = detail.boundsInRoot.left
                    }
                }
                assertTrue("应采样到抽屉展开中间帧", sawIntermediateDrawer)
                assertTrue("单行切双行筛选栏过渡期间卡片首行单帧跳动应小于 20px (实际=$maxSingleFrameTopJump)", maxSingleFrameTopJump < 20f)
                val s1SettledOpenBounds = findTag("monitor-row:s1")!!.boundsInRoot
                val replayAfter = findTag("monitor-kpi-replay")!!.boundsInRoot
                val attentionAfter = findTag("monitor-attention")!!.boundsInRoot
                assertTrue(
                    "1160dp 含侧栏展开抽屉后筛选栏应确实从单行切换至双行 (init=${s1InitialBounds.top}, open=${s1SettledOpenBounds.top}, s1=$s1InitialBounds, s2=$s2InitialBounds, replayBefore=$replayBefore, attentionBefore=$attentionBefore, replayAfter=$replayAfter, attentionAfter=$attentionAfter)",
                    s1SettledOpenBounds.top > s1InitialBounds.top + 20f,
                )
                assertTrue("展开完成后应显示检视详情", findTag("monitor-detail") != null)

                val closeBtn = nodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { t -> t.text } == "关闭详情"
                }!!
                assertTrue(closeBtn.config[SemanticsActions.OnClick].action?.invoke() == true)
                var closeTopJump = 0f
                var prevCloseDetailLeft = findTag("monitor-detail")?.boundsInRoot?.left ?: 0f
                var sawClosingMidFrame = false
                for (i in 0 until 24) {
                    step(16L)
                    val s1 = findTag("monitor-row:s1")!!
                    val s2 = findTag("monitor-row:s2")!!
                    val detail = findTag("monitor-detail")
                    assertTrue("收起滑行期间不应闪切为总览面板", findTag("monitor-context") == null)
                    val topDelta = kotlin.math.abs(s1.boundsInRoot.top - prevS1Top)
                    if (topDelta > closeTopJump) closeTopJump = topDelta
                    prevS1Top = s1.boundsInRoot.top
                    if (detail != null && detail.boundsInRoot.width > 0f) {
                        assertTrue(
                            "收起过渡第 $i 帧右列卡片不应被抽屉遮挡",
                            s2.boundsInRoot.right <= detail.boundsInRoot.left + 2f,
                        )
                        assertTrue(
                            "收起过渡中抽屉左缘应单调向右退出 (frame=$i, prev=$prevCloseDetailLeft, cur=${detail.boundsInRoot.left})",
                            detail.boundsInRoot.left >= prevCloseDetailLeft - 0.5f,
                        )
                        prevCloseDetailLeft = detail.boundsInRoot.left
                        if (detail.boundsInRoot.left > 910f && detail.boundsInRoot.left < 1155f) {
                            sawClosingMidFrame = true
                            val midRibbonLuma = maxTopGlassRibbonLuma(s1.boundsInRoot)
                            assertTrue(
                                "收起滑行期间卡片不得降级卸掉顶沿玻璃高光带 (frame=$i, luma=$midRibbonLuma)",
                                midRibbonLuma > 140.0,
                            )
                        }
                    }
                }
                assertTrue("应采样到抽屉收起中间帧", sawClosingMidFrame)
                assertTrue("收起双行回单行期间卡片首行单帧跳动应小于 20px (实际=$closeTopJump)", closeTopJump < 20f)
                repeat(10) { step(30L) }
                assertTrue("收起完成后检视详情应卸载", findTag("monitor-detail") == null)
            } finally {
                scene.close()
                surface.close()
            }
        }
    }

    @Test
    fun `avatar bleed unit shaders render cleanly across widths and themes`() {
        val skiaBitmap = Bitmap().apply {
            allocN32Pixels(64, 64)
            erase(0xFF4A90E2.toInt())
        }
        val testAvatar: ImageBitmap = skiaBitmap.asComposeImageBitmap()
        try {
            val visual = StreamerAvatarVisual(
                bitmap = testAvatar,
                dominantColor = Color(0xFF4A90E2),
                glyph = "测",
                cacheKey = "unit-shader-test",
            )
            for (dark in listOf(false, true)) {
                for (splitMode in listOf(true, false)) {
                    for (widthDp in listOf(220, 168)) {
                        SwingUtilities.invokeAndWait {
                            TypographyScene(IntSize(widthDp, 174), 1f) {
                                LiveRecDesktopTheme(isDark = dark) {
                                    PassAvatarBleed(
                                        visual = visual,
                                        isDark = dark,
                                        glowAlpha = 0f,
                                        normX = 0f,
                                        normY = 0f,
                                        splitMode = splitMode,
                                        cleanLightSurface = !dark && splitMode,
                                        isFastResize = false,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }.use { scene ->
                                scene.render()
                                val img = scene.snapshot()
                                val sample = img.getRGB(16, img.height / 2)
                                assertTrue("单位着色器路径应输出可见非透明像素 (dark=$dark, split=$splitMode, w=$widthDp)", (sample ushr 24) > 0)
                            }
                        }
                    }
                }
            }
        } finally {
            skiaBitmap.close()
        }
    }
}
