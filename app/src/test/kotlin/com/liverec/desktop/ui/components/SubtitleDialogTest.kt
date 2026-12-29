package com.liverec.desktop.ui.components

import androidx.compose.ui.ExperimentalComposeUiApi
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
import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.translate.BuiltInSubtitleState
import com.liverec.desktop.translate.BuiltInSubtitleStatus
import com.liverec.desktop.translate.SubtitleStorageUsage
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class SubtitleDialogTest {

    private class DialogScene(width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit) {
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
        fun render() {
            repeat(3) {
                frameTime += 100_000_000L
                surface.canvas.clear(org.jetbrains.skia.Color.TRANSPARENT)
                scene.render(surface.canvas.asComposeCanvas(), frameTime)
                surface.makeImageSnapshot().close()
            }
        }
        fun close() { scene.close(); surface.close() }
    }

    private fun nodes(scene: DialogScene): List<SemanticsNode> {
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        return scene.owners.flatMap { walk(it.rootSemanticsNode) }
    }

    private fun text(node: SemanticsNode) =
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    private fun click(scene: DialogScene, label: String) {
        val node = nodes(scene).first { text(it) == label && it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertEquals(true, node.config[SemanticsActions.OnClick].action?.invoke())
        scene.render()
    }

    @Test
    fun authFailureReplacesMisleadingReadyHeadlineAndOffersDirectSettingsJump() {
        val emptyUsage = SubtitleStorageUsage(File("."), 0L, 0L, 0L, emptyList(), emptyList())
        val readyCloudState = BuiltInSubtitleState(
            status = BuiltInSubtitleStatus.READY,
            engineMode = "cloud",
            message = "硅基流动 ASR 已就绪（模型：Qwen/Qwen3-ASR-1.7B）",
            storage = emptyUsage,
        )
        val err401 = SubtitleTaskState(
            busy = false,
            phase = "失败",
            message = "云端识别请求失败（HTTP 401，模型 Qwen/Qwen3-ASR-1.7B，分片 2.9s，92KB）：Token is invalid.",
        )
        assertTrue(isSubtitleAuthFailure(err401))

        for (dark in listOf(false, true)) SwingUtilities.invokeAndWait {
            var openedSettings = 0
            val scene = DialogScene(620, 520) {
                LiveRecDesktopTheme(dark) {
                    SubtitleDialogContent(
                        subtitleTitle = "20261226_232658",
                        config = MonitorConfig(
                            subtitleEngineMode = "cloud",
                            subtitleModel = MonitorConfig().subtitleModel.copy(asrEngine = AsrEngine.SILICONFLOW_ASR),
                        ),
                        engineState = readyCloudState,
                        inspecting = false,
                        importingAsset = false,
                        taskState = err401,
                        cueCount = 0,
                        busy = false,
                        launching = false,
                        canGenerate = true,
                        canImportSrt = true,
                        message = "",
                        onDismiss = {},
                        onGenerate = {},
                        onCancelTask = {},
                        onImportSrt = {},
                        onImportRuntime = {},
                        onImportModelArchive = {},
                        onOpenRuntimeDir = {},
                        onEnableNetwork = {},
                        onEnableModule = {},
                        onRefreshInspect = {},
                        onOpenSubtitleSettings = { openedSettings++ },
                    )
                }
            }
            try {
                scene.render()
                val allTexts = nodes(scene).map(::text)
                assertTrue(allTexts.any { it.contains("云端鉴权失败") })
                assertFalse("Should not show misleading 已就绪 headline on HTTP 401", allTexts.any { it.contains("硅基流动 ASR 已就绪") })
                click(scene, "前往更换 API Key")
                assertEquals(1, openedSettings)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun missingModelAndDisabledNetworkSurfaceDirectRecoveryButtons() {
        val emptyUsage = SubtitleStorageUsage(File("."), 0L, 0L, 0L, emptyList(), emptyList())
        SwingUtilities.invokeAndWait {
            var importedModel = 0
            var openedSettings = 0
            val modelMissingScene = DialogScene(620, 520) {
                LiveRecDesktopTheme(isDark = true) {
                    SubtitleDialogContent(
                        subtitleTitle = "demo",
                        config = MonitorConfig(subtitleEngineMode = "local"),
                        engineState = BuiltInSubtitleState(
                            status = BuiltInSubtitleStatus.MODEL_MISSING,
                            engineMode = "local",
                            message = "未导入本地识别模型",
                            storage = emptyUsage,
                        ),
                        inspecting = false,
                        importingAsset = false,
                        taskState = null,
                        cueCount = 0,
                        busy = false,
                        launching = false,
                        canGenerate = true,
                        canImportSrt = true,
                        message = "",
                        onDismiss = {},
                        onGenerate = {},
                        onCancelTask = {},
                        onImportSrt = {},
                        onImportRuntime = {},
                        onImportModelArchive = { importedModel++ },
                        onOpenRuntimeDir = {},
                        onEnableNetwork = {},
                        onEnableModule = {},
                        onRefreshInspect = {},
                        onOpenSubtitleSettings = { openedSettings++ },
                    )
                }
            }
            try {
                modelMissingScene.render()
                click(modelMissingScene, "导入模型包 (.zip)")
                click(modelMissingScene, "前往语音字幕设置")
                assertEquals(1, importedModel)
                assertEquals(1, openedSettings)
            } finally {
                modelMissingScene.close()
            }

            var enabledNetwork = 0
            val cloudNoNetScene = DialogScene(620, 520) {
                LiveRecDesktopTheme(isDark = false) {
                    SubtitleDialogContent(
                        subtitleTitle = "demo",
                        config = MonitorConfig(subtitleEngineMode = "cloud", subtitleAllowNetwork = false),
                        engineState = BuiltInSubtitleState(
                            status = BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING,
                            engineMode = "cloud",
                            message = "在线语音识别需先开启「允许联网（在线识别与翻译）」开关",
                            storage = emptyUsage,
                        ),
                        inspecting = false,
                        importingAsset = false,
                        taskState = null,
                        cueCount = 0,
                        busy = false,
                        launching = false,
                        canGenerate = true,
                        canImportSrt = true,
                        message = "",
                        onDismiss = {},
                        onGenerate = {},
                        onCancelTask = {},
                        onImportSrt = {},
                        onImportRuntime = {},
                        onImportModelArchive = {},
                        onOpenRuntimeDir = {},
                        onEnableNetwork = { enabledNetwork++ },
                        onEnableModule = {},
                        onRefreshInspect = {},
                        onOpenSubtitleSettings = {},
                    )
                }
            }
            try {
                cloudNoNetScene.render()
                click(cloudNoNetScene, "一键开启联网")
                assertEquals(1, enabledNetwork)
            } finally {
                cloudNoNetScene.close()
            }

            // Switching to local mode with MODEL_MISSING must NOT show stale cloud auth failure headline
            val localAfter401Scene = DialogScene(620, 520) {
                LiveRecDesktopTheme(isDark = true) {
                    SubtitleDialogContent(
                        subtitleTitle = "demo",
                        config = MonitorConfig(subtitleEngineMode = "local"),
                        engineState = BuiltInSubtitleState(
                            status = BuiltInSubtitleStatus.MODEL_MISSING,
                            engineMode = "local",
                            message = "未导入本地识别模型",
                            storage = emptyUsage,
                        ),
                        inspecting = false,
                        importingAsset = false,
                        taskState = SubtitleTaskState(busy = false, phase = "失败", message = "HTTP 401: Token is invalid."),
                        cueCount = 0,
                        busy = false,
                        launching = false,
                        canGenerate = true,
                        canImportSrt = true,
                        message = "",
                        onDismiss = {},
                        onGenerate = {},
                        onCancelTask = {},
                        onImportSrt = {},
                        onImportRuntime = {},
                        onImportModelArchive = {},
                        onOpenRuntimeDir = {},
                        onEnableNetwork = {},
                        onEnableModule = {},
                        onRefreshInspect = {},
                        onOpenSubtitleSettings = {},
                    )
                }
            }
            try {
                localAfter401Scene.render()
                val localTexts = nodes(localAfter401Scene).map(::text)
                assertFalse("Stale cloud 401 must not override local MODEL_MISSING header", localTexts.any { it.contains("云端鉴权失败") })
                assertTrue(localTexts.any { it.contains("导入模型包 (.zip)") })
            } finally {
                localAfter401Scene.close()
            }
        }
    }
}
