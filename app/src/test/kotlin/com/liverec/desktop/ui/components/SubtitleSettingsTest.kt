package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.theme.*
import org.jetbrains.skia.Surface
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class SubtitleSettingsTest {
    private class SnapshotScene(width: Int, height: Int, content: @Composable () -> Unit) {
        val owners = mutableListOf<SemanticsOwner>()
        private val surface = Surface.makeRasterN32Premul(width, height)
        private val context = object : ComposeSceneContext {
            override val platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(owner: SemanticsOwner) { owners += owner }
                    override fun onSemanticsOwnerRemoved(owner: SemanticsOwner) { owners -= owner }
                    override fun onSemanticsChange(owner: SemanticsOwner) {}
                    override fun onLayoutChange(owner: SemanticsOwner, semanticsNodeId: Int) {}
                }
            }
        }
        private val scene = CanvasLayersComposeScene(density = Density(1f), size = IntSize(width, height), composeSceneContext = context)
        init { scene.setContent(content) }
        private var frameTime = System.nanoTime()
        fun render(time: Long): org.jetbrains.skia.Image {
            frameTime = maxOf(frameTime + 100_000_000L, time)
            surface.canvas.clear(org.jetbrains.skia.Color.TRANSPARENT)
            scene.render(surface.canvas.asComposeCanvas(), frameTime)
            return surface.makeImageSnapshot()
        }
        fun close() { scene.close(); surface.close() }
    }

    private fun nodes(scene: SnapshotScene): List<SemanticsNode> {
        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
        return scene.owners.flatMap { walk(it.rootSemanticsNode) }
    }

    private fun text(node: SemanticsNode) =
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    private fun render(scene: SnapshotScene) {
        repeat(3) { scene.render(System.nanoTime()).close() }
    }

    private fun click(scene: SnapshotScene, label: String) {
        val node = nodes(scene).first { text(it) == label && it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertNull("$label must be enabled", node.config.getOrNull(SemanticsProperties.Disabled))
        assertEquals(true, node.config[SemanticsActions.OnClick].action?.invoke())
        render(scene)
    }

    @Test
    fun builtInSettingsRendersInBothThemesSwitchesModeAndSupportsUninstallAndReenable() {
        val dir = Files.createTempDirectory("subtitle-settings-builtin").toFile()
        val rt = File(dir, "whisper-cli.exe").apply { writeBytes(ByteArray(128)) }
        val mdl = File(dir, "ggml-small.bin").apply { writeBytes(ByteArray(256)) }
        try {
            for (dark in listOf(false, true)) SwingUtilities.invokeAndWait {
                var config by mutableStateOf(MonitorConfig())
                val state by mutableStateOf(
                    BuiltInSubtitleState(
                        status = BuiltInSubtitleStatus.READY,
                        engineMode = "local",
                        message = "内置本地语音识别已就绪（引擎：whisper-cli.exe · 模型：ggml-small.bin）",
                        storage = SubtitleStorageUsage(dir, 128L, 256L, 64L, listOf(rt), listOf(mdl)),
                        selectedRuntime = rt,
                        selectedModel = mdl,
                    ),
                )
                var importsRuntime = 0
                var importsModelArchive = 0
                var importsModelFile = 0
                var importsModelDir = 0
                var opensDir = 0
                var refreshes = 0
                var clearsCache = 0
                var uninstalls = 0

                val scene = SnapshotScene(760, 860) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            Modifier.fillMaxSize().background(AppleColors.WindowBackground)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            SubtitleSettingsContent(
                                config = config,
                                state = state,
                                onChange = { config = it },
                                onRefresh = { refreshes++ },
                                onImportRuntime = { importsRuntime++ },
                                onImportModelArchive = { importsModelArchive++ },
                                onImportModelFile = { importsModelFile++ },
                                onImportModelDir = { importsModelDir++ },
                                onOpenStorageDir = { opensDir++ },
                                onClearCache = { clearsCache++ },
                                onRequestUninstall = { uninstalls++ },
                            )
                        }
                    }
                }
                try {
                    render(scene)
                    val allTexts = nodes(scene).map(::text)
                    assertTrue(allTexts.any { it.contains("快速上手引导") })
                    assertTrue(allTexts.containsAll(listOf("内置字幕引擎与组件", "字幕生成", "字幕导出")))
                    assertFalse(allTexts.any { it.contains("打开西瓜翻译") || it.contains("下载电脑版") })

                    click(scene, "导入离线引擎")
                    click(scene, "导入模型压缩包")
                    click(scene, "导入模型文件")
                    click(scene, "导入模型目录")
                    click(scene, "打开组件目录")
                    click(scene, "重新检测")
                    click(scene, "清理缓存")
                    click(scene, "卸载字幕组件并释放内存")
                    assertEquals(1, importsRuntime)
                    assertEquals(1, importsModelArchive)
                    assertEquals(1, importsModelFile)
                    assertEquals(1, importsModelDir)
                    assertEquals(1, opensDir)
                    assertEquals(1, refreshes)
                    assertEquals(1, clearsCache)
                    assertEquals(1, uninstalls)

                    click(scene, "云端 API 识别")
                    assertEquals("cloud", config.subtitleEngineMode)
                    assertEquals(com.liverec.desktop.data.AsrEngine.SILICONFLOW_ASR, config.subtitleModel.asrEngine)

                    // Simulate uninstalled state and re-enable button
                    config = config.copy(subtitleModuleEnabled = false, autoSubtitle = false)
                    render(scene)
                    assertTrue(nodes(scene).any { text(it) == "内置字幕模块已卸载关闭" })
                    click(scene, "重新启用字幕功能")
                    assertTrue(config.subtitleModuleEnabled)
                } finally {
                    scene.close()
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun multiLevelCoreEngineHubPickersAsrAndGlossaryRenderAndNavigate() {
        val dir = Files.createTempDirectory("subtitle-settings-multilevel").toFile()
        val keyStore = SubtitleKeyStore(File(dir, "subtitle-keys.json"))
        val glossaryStore = GlossaryStore(File(dir, "subtitle-glossary.json")).apply {
            add("下饭操作", "Clumsy play", "直播间黑话")
        }
        SubtitleKeys.init(keyStore)
        SubtitleGlossary.init(glossaryStore)
        try {
            val state = BuiltInSubtitleState(
                status = BuiltInSubtitleStatus.RUNTIME_MISSING,
                engineMode = "local",
                message = "未导入离线推理引擎",
                storage = SubtitleStorageUsage(dir, 0L, 0L, 0L, emptyList(), emptyList()),
            )
            for (dark in listOf(false, true)) SwingUtilities.invokeAndWait {
                val config = MonitorConfig(
                    subtitleModuleEnabled = true,
                    subtitleRecognizeOnly = false,
                    subtitleTranslate = true,
                    subtitleModel = MonitorConfig().subtitleModel.copy(
                        enableTranslation = true,
                        translationProvider = "DEEPSEEK",
                    ),
                )
                // 1. Level 0 -> Core Engine Hub (click CTA button)
                val hubScene = SnapshotScene(820, 760) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            Modifier.fillMaxSize().background(AppleColors.WindowBackground)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            SubtitleSettingsContent(
                                config = config,
                                state = state,
                                onChange = {},
                            )
                        }
                    }
                }
                try {
                    render(hubScene)
                    click(hubScene, "进入核心引擎配置")
                    val allPieces = nodes(hubScene).flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue(allPieces.containsAll(listOf(
                        "核心引擎配置", "语音识别 (ASR)", "翻译大模型",
                        "专业术语库", "音视频字幕仅识别不翻译",
                    )))
                    assertFalse(allPieces.contains("其他引擎"))
                    assertFalse(allPieces.contains("其他语音识别引擎"))
                } finally {
                    hubScene.close()
                }

                // 2. Engine Picker (Commercial vs Open-source tabs)
                val engScene = SnapshotScene(820, 920) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            Modifier.fillMaxSize().background(AppleColors.WindowBackground)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            SubtitleSettingsContent(
                                config = config,
                                state = state,
                                onChange = {},
                                initialRoute = SubtitleSettingsRoute.ENGINE_PICKER,
                            )
                        }
                    }
                }
                try {
                    render(engScene)
                    assertTrue(nodes(engScene).any { text(it) == "商业 API (6)" })
                    click(engScene, "开源 / 免密 (8)")
                    val openTexts = nodes(engScene).map(::text)
                    assertTrue(openTexts.any { it.contains("Hy-MT3") })
                    assertTrue(openTexts.any { it.contains("Seed-X") })
                    assertTrue(openTexts.any { it.contains("Sakura") })
                    assertTrue(openTexts.any { it.contains("TranslateGemma") })
                    assertTrue(openTexts.any { it.contains("Qwen3-8B") })
                    assertTrue(openTexts.any { it.contains("微软") })
                    assertTrue(openTexts.any { it == "Ollama 官网下载" })
                } finally {
                    engScene.close()
                }

                // 2b. Model Picker
                val mdlScene = SnapshotScene(820, 760) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            Modifier.fillMaxSize().background(AppleColors.WindowBackground)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            SubtitleSettingsContent(
                                config = config,
                                state = state,
                                onChange = {},
                                initialRoute = SubtitleSettingsRoute.MODEL_PICKER,
                            )
                        }
                    }
                }
                try {
                    render(mdlScene)
                    val mdlTexts = nodes(mdlScene).map(::text)
                    assertTrue(mdlTexts.any { it.contains("检查可用性") })
                    assertTrue(mdlTexts.any { it.contains("推荐预设模型") })
                } finally {
                    mdlScene.close()
                }

                // 3. ASR Picker (Local 6 + Cloud 4 + VAD sliders)
                val asrScene = SnapshotScene(820, 960) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            Modifier.fillMaxSize().background(AppleColors.WindowBackground)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            SubtitleSettingsContent(
                                config = config,
                                state = state,
                                onChange = {},
                                initialRoute = SubtitleSettingsRoute.ASR_PICKER,
                            )
                        }
                    }
                }
                try {
                    render(asrScene)
                    val localTexts = nodes(asrScene).map(::text)
                    assertTrue(localTexts.any { it == "本地开源模型 (6)" })
                    assertTrue(localTexts.any { it.contains("Parakeet v3") })
                    assertTrue(localTexts.any { it.contains("FireRedASR2") })
                    assertTrue(localTexts.any { it.contains("离线推理引擎") })
                    assertTrue(localTexts.any { it == "最小静音停顿切分时长" })
                    assertTrue(localTexts.any { it == "单句最长强制截断上限" })
                    click(asrScene, "云端 API (4)")
                    assertTrue(nodes(asrScene).any { text(it).contains("硅基流动") })
                    assertTrue(nodes(asrScene).any { text(it) == "保存并启用" })
                } finally {
                    asrScene.close()
                }

                // 4. Glossary View
                val glScene = SnapshotScene(820, 720) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            Modifier.fillMaxSize().background(AppleColors.WindowBackground)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            SubtitleSettingsContent(
                                config = config,
                                state = state,
                                onChange = {},
                                initialRoute = SubtitleSettingsRoute.GLOSSARY,
                            )
                        }
                    }
                }
                try {
                    render(glScene)
                    val glTexts = nodes(glScene).map(::text)
                    assertTrue(glTexts.any { it == "专业术语库" })
                    assertTrue(glTexts.any { it.contains("下饭操作") && it.contains("Clumsy play") })
                } finally {
                    glScene.close()
                }
            }
        } finally {
            SubtitleKeys.resetForTest()
            SubtitleGlossary.resetForTest()
            dir.deleteRecursively()
        }
    }
}
