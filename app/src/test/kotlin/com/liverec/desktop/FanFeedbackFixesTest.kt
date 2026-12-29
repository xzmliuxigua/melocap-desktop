package com.liverec.desktop

import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.ui.editing.PLAYHEAD_GRAB_BOTTOM_DP
import com.liverec.desktop.ui.editing.TIME_RULER_HEIGHT
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

class FanFeedbackFixesTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `ConfigCodec round-trips card3dEffectsEnabled and uiRenderApi with safe defaults`() {
        val defaultCfg = MonitorConfig()
        assertTrue("卡片 3D 动效默认应为开启", defaultCfg.card3dEffectsEnabled)
        assertEquals(MonitorConfig.UI_RENDER_API_AUTO, defaultCfg.uiRenderApi)

        val encodedDefault = ConfigCodec.encodeConfig(defaultCfg)
        val decodedDefault = ConfigCodec.decodeConfig(encodedDefault)
        assertTrue(decodedDefault.card3dEffectsEnabled)
        assertEquals(MonitorConfig.UI_RENDER_API_AUTO, decodedDefault.uiRenderApi)

        val customCfg = defaultCfg.copy(
            card3dEffectsEnabled = false,
            uiRenderApi = MonitorConfig.UI_RENDER_API_OPENGL,
        )
        val decodedCustom = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(customCfg))
        assertFalse(decodedCustom.card3dEffectsEnabled)
        assertEquals(MonitorConfig.UI_RENDER_API_OPENGL, decodedCustom.uiRenderApi)

        val swCfg = defaultCfg.copy(uiRenderApi = "SOFTWARE")
        assertEquals(MonitorConfig.UI_RENDER_API_SOFTWARE, swCfg.sanitized().uiRenderApi)

        val badCfg = defaultCfg.copy(uiRenderApi = "vulkan-unknown")
        assertEquals(MonitorConfig.UI_RENDER_API_AUTO, badCfg.sanitized().uiRenderApi)
    }

    @Test
    fun `startup skiko render api resolver maps configured values safely`() {
        assertEquals("DIRECT3D", resolveStartupSkikoRenderApi(null))
        assertEquals("DIRECT3D", resolveStartupSkikoRenderApi("auto"))
        assertEquals("DIRECT3D", resolveStartupSkikoRenderApi("direct3d"))
        assertEquals("DIRECT3D", resolveStartupSkikoRenderApi("unknown"))
        assertEquals("OPENGL", resolveStartupSkikoRenderApi("opengl"))
        assertEquals("SOFTWARE", resolveStartupSkikoRenderApi("software"))

        val missing = File(temp.root, "missing.json")
        assertEquals(MonitorConfig.UI_RENDER_API_AUTO, readConfiguredUiRenderApi(missing))

        val monitorJson = File(temp.root, "monitor.json")
        monitorJson.writeText("""{"version":1,"config":{"uiRenderApi":"opengl"}}""")
        assertEquals(MonitorConfig.UI_RENDER_API_OPENGL, readConfiguredUiRenderApi(monitorJson))

        monitorJson.writeText("""{not valid json""")
        assertEquals(MonitorConfig.UI_RENDER_API_AUTO, readConfiguredUiRenderApi(monitorJson))
    }

    @Test
    fun `playhead grab handle stays strictly within time ruler height`() {
        assertTrue(
            "播放头抓手底边（$PLAYHEAD_GRAB_BOTTOM_DP）不能压住标尺（$TIME_RULER_HEIGHT）下方的弹幕高能条",
            PLAYHEAD_GRAB_BOTTOM_DP <= TIME_RULER_HEIGHT,
        )
    }

    @Test
    fun `DanmakuDensityStrip renders cleanly with zero-recomposition hover layer`() {
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(640, 60), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    DanmakuDensityStrip(
                        timestamps = listOf(1_000L, 1_500L, 5_000L, 5_200L, 5_400L, 12_000L),
                        totalMillis = 20_000L,
                        height = 30.dp,
                        onDarkSurface = true,
                        onSeek = {},
                    )
                }
            }.use { scene ->
                scene.render()
            }
        }
    }
}
