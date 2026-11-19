package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.screens.LibraryAiHighlightsAction
import com.liverec.desktop.ui.screens.ClipAiHighlightsAction
import com.liverec.desktop.ui.player.PlayerAiHighlightsAction
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.theme.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class AiHighlightsComingSoonTest {
    private class SnapshotScene(width: Int,height: Int,content: @Composable ()->Unit) {
        val owners=mutableListOf<SemanticsOwner>()
        private val surface=Surface.makeRasterN32Premul(width,height)
        private val context=object: ComposeSceneContext {
            override val platformContext=object: PlatformContext by PlatformContext.Empty {
                override val windowInfo = object: androidx.compose.ui.platform.WindowInfo {
                    override val isWindowFocused: Boolean = true
                    override val containerSize: IntSize = IntSize(width,height)
                }
                override val semanticsOwnerListener=object: PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(owner: SemanticsOwner) {owners+=owner}
                    override fun onSemanticsOwnerRemoved(owner: SemanticsOwner) {owners-=owner}
                    override fun onSemanticsChange(owner: SemanticsOwner) {}
                    override fun onLayoutChange(owner: SemanticsOwner,semanticsNodeId: Int) {}
                }
            }
        }
        private val scene=CanvasLayersComposeScene(density=Density(1f),size=IntSize(width,height),composeSceneContext=context)
        init {scene.setContent(content)}
        private var frameTime=System.nanoTime()
        fun render(time: Long): org.jetbrains.skia.Image {
            frameTime=maxOf(frameTime+100_000_000L,time)
            surface.canvas.clear(org.jetbrains.skia.Color.TRANSPARENT)
            scene.render(surface.canvas.asComposeCanvas(),frameTime)
            return surface.makeImageSnapshot()
        }
        fun close() {scene.close();surface.close()}
    }

    private fun nodes(scene: SnapshotScene): List<SemanticsNode> {
        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node)+node.children.flatMap(::walk)
        return scene.owners.flatMap {walk(it.rootSemanticsNode)}
    }
    private fun text(node: SemanticsNode)=node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") {it.text}.orEmpty()
    private fun render(scene: SnapshotScene) {repeat(3) {scene.render(System.nanoTime()).close()}}
    private fun click(scene: SnapshotScene,label: String) {
        val node=nodes(scene).first {text(it)==label && it.config.getOrNull(SemanticsActions.OnClick)!=null}
        assertNull("$label must be enabled",node.config.getOrNull(SemanticsProperties.Disabled))
        assertEquals(true,node.config[SemanticsActions.OnClick].action?.invoke())
        render(scene)
    }
    @Test fun settingsAndPanelsShowOnlyComingSoonWithoutBackendInitialization() {
        for (dark in listOf(false,true)) for (kind in listOf("settings","modal","docked")) SwingUtilities.invokeAndWait {
            var dismissed=0
            val scene=SnapshotScene(980,640) { LiveRecDesktopTheme(dark) {
                androidx.compose.material3.Surface(color=AppleColors.WindowBackground) {
                    when(kind) {
                        "settings" -> AiModelSettings()
                        else -> HighlightAnalysisDialog(emptyList(),null,{dismissed++},docked=kind=="docked")
                    }
                }
            }}
            try {
                render(scene)
                val labels=nodes(scene).map(::text)
                assertTrue(labels.any {it.contains("敬请期待")})
                assertFalse(labels.any {it in listOf("开始分析","添加模型","测试","编辑","导入 SRT")})
                if(kind!="settings") {click(scene,if(kind=="modal") "关闭" else "收起");assertEquals(1,dismissed)}
                System.getProperty("ai.captures")?.let { path ->
                    val out=File(path).apply {mkdirs()}
                    scene.render(System.nanoTime()).use { image -> image.encodeToData()!!.use {data ->
                        File(out,"ai-$kind-${if(dark) "dark" else "light"}.png").writeBytes(data.bytes)
                    }}
                }
            } finally {scene.close()}
        }
    }
    @Test fun allThreeActionsAreDisabledAndDoNotPauseOrResolveMaterials() = SwingUtilities.invokeAndWait {
        var effects=0
        val scene=SnapshotScene(980,640) {LiveRecDesktopTheme(true) {
            Column {
                LibraryAiHighlightsAction {effects++}
                PlayerAiHighlightsAction {effects++}
                ClipAiHighlightsAction(true) {effects++}
            }
        }}
        try {
            render(scene)
            val buttons=nodes(scene).filter {text(it)=="AI 爆点 · 敬请期待" && it.config.getOrNull(SemanticsActions.OnClick)!=null}
            assertEquals(3,buttons.size)
            buttons.forEach {
                assertTrue(it.config.contains(SemanticsProperties.Disabled))
                it.config[SemanticsActions.OnClick].action?.invoke()
            }
            assertEquals(0,effects)
        } finally {scene.close()}
    }
}
