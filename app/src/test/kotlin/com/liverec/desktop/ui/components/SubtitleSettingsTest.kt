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
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.translate.*
import com.liverec.desktop.ui.theme.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class SubtitleSettingsTest {
    private class SnapshotScene(width: Int,height: Int,content: @Composable ()->Unit) {
        val owners=mutableListOf<SemanticsOwner>()
        private val surface=Surface.makeRasterN32Premul(width,height)
        private val context=object: ComposeSceneContext {
            override val platformContext=object: PlatformContext by PlatformContext.Empty {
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
        fun render(time: Long): org.jetbrains.skia.Image {
            scene.render(surface.canvas.asComposeCanvas(),time)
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
    @Test fun cardsRenderInBothThemesAndButtonsDispatchCorrectActions() {
        val dir=Files.createTempDirectory("subtitle-settings").toFile()
        val exe=File(dir,"LiveTranslator.exe").apply {writeText("fixture")}
        val captures=System.getProperty("subtitle.captures")?.let(::File)?.apply {mkdirs()}
        try {
            for(dark in listOf(false,true)) SwingUtilities.invokeAndWait {
                var config by mutableStateOf(MonitorConfig())
                var state by mutableStateOf(TranslatorState(TranslatorStatus.READY,"已连接，本地字幕识别可用",exe,"v5.4.2","test",true))
                val opened=mutableListOf<Boolean>()
                var downloads=0;var refreshes=0;var browses=0
                val scene=SnapshotScene(742,640) {
                    LiveRecDesktopTheme(dark) {
                        Column(Modifier.fillMaxSize().background(AppleColors.WindowBackground).verticalScroll(rememberScrollState()).padding(16.dp)) {
                            SubtitleSettingsContent(config,state,onChange={config=it},onRefresh={refreshes++},
                                onOpen={opened+=it},onDownload={downloads++},onBrowse={browses++})
                        }
                    }
                }
                try {
                    render(scene)
                    val titles=nodes(scene).map(::text)
                    assertTrue(titles.containsAll(listOf("识别与翻译","字幕生成","字幕导出")))
                    click(scene,"打开西瓜翻译");click(scene,"语音识别与翻译模型")
                    click(scene,"下载电脑版");click(scene,"重新检测")
                    assertEquals(listOf(false,true),opened);assertEquals(1,downloads);assertEquals(1,refreshes)
                    click(scene,"高级连接设置");click(scene,"浏览…");assertEquals(1,browses)
                    val input=nodes(scene).first {it.config.getOrNull(SemanticsActions.SetText)!=null}
                    input.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString("E:/中文 路径/LiveTranslator.exe"))
                    render(scene);click(scene,"应用")
                    assertEquals("E:/中文 路径/LiveTranslator.exe",config.subtitleExecutablePath)
                    click(scene,"自动查找");assertEquals("",config.subtitleExecutablePath)
                    click(scene,"收起高级连接设置")
                    for(status in listOf(TranslatorStatus.READY,TranslatorStatus.MISSING,TranslatorStatus.UNSUPPORTED,TranslatorStatus.DEPENDENCY_MISSING,TranslatorStatus.CHECKING,TranslatorStatus.FAILED)) {
                        state=state.copy(status=status,message=when(status) {
                            TranslatorStatus.READY->"已连接，本地字幕识别可用"
                            TranslatorStatus.MISSING->"请先下载安装电脑版西瓜翻译"
                            TranslatorStatus.UNSUPPORTED->"已找到程序，字幕接口未验证，请更新兼容版本"
                            TranslatorStatus.DEPENDENCY_MISSING->"缺少本地识别模型，请在西瓜翻译中配置"
                            TranslatorStatus.CHECKING->"检测中…"
                            else->"字幕任务超时，请重试或检查西瓜翻译"
                        },executable=if(status==TranslatorStatus.MISSING) null else exe,
                            opensModels=status in listOf(TranslatorStatus.READY,TranslatorStatus.DEPENDENCY_MISSING))
                        render(scene)
                        assertTrue(nodes(scene).any {text(it)==state.message})
                        if(status==TranslatorStatus.CHECKING) {
                            assertTrue(nodes(scene).first {text(it)=="重新检测"}.config.contains(SemanticsProperties.Disabled))
                        }
                        captures?.let { output -> scene.render(System.nanoTime()).use {image -> image.encodeToData()!!.use {data ->
                            File(output,"subtitle-${if(dark) "dark" else "light"}-${status.name}.png").writeBytes(data.bytes)
                        } } }
                    }
                } finally {scene.close()}
            }
        } finally {dir.deleteRecursively()}
    }
}
