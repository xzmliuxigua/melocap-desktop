package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import com.liverec.desktop.ui.components.SubtitleSettingsContent
import com.liverec.desktop.ui.components.SubtitleSettingsRoute
import com.liverec.desktop.ui.screens.AboutScreen
import com.liverec.desktop.ui.screens.ConversionWorkbench
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.SettingsScreen
import com.liverec.desktop.ui.screens.SettingsTab
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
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
                        assertTrue("1160x720 must dock right inspector", scene.hasTag("monitor-context"))
                    } else {
                        assertTrue("980x640 must collapse right inspector", !scene.hasTag("monitor-context"))
                    }
                    scene.capture(fileName)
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
}
