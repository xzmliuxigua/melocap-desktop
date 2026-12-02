package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class)
class ThemeTransitionTest {

    @Test
    fun `computeMaxRevealRadius covers farthest corner from any click origin`() {
        val size = Size(1000f, 600f)
        val rCorner = computeMaxRevealRadius(Offset(0f, 600f), size)
        assertTrue("左下角起点半径必须覆盖右上角（约 1166px），实际=$rCorner", rCorner > 1166f && rCorner < 1185f)

        val rCenter = computeMaxRevealRadius(Offset(500f, 300f), size)
        assertTrue("中心起点半径必须覆盖四角（约 583px），实际=$rCenter", rCenter > 583f && rCenter < 600f)
    }

    @Test
    fun `dawn bloom expands outward and velvet eclipse contracts inward cleanly via GPU GraphicsLayer`() {
        var themeMode by mutableStateOf("dark")
        var controller: ThemeTransitionController? = null
        lateinit var scene: ImageComposeScene

        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(400, 300, Density(1f)) {
                LiveRecDesktopTheme(isDark = themeMode != "light") {
                    ThemeTransitionHost(
                        currentThemeMode = themeMode,
                        onCommitTheme = { themeMode = it },
                        allowMotionOverride = true,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        controller = LocalThemeTransitionController.current
                        // 包含子 graphicsLayer 验证 GPU Picture 录制能稳定冻结旧主题不随子层突变
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = 0.99f }
                                .background(AppleColors.WindowBackground),
                        )
                    }
                }
            }
        }

        fun renderPixels(timeNanos: Long): IntArray {
            lateinit var pixels: IntArray
            SwingUtilities.invokeAndWait {
                scene.render(timeNanos).use { img ->
                    img.encodeToData()!!.use { data ->
                        val bmp = ImageIO.read(data.bytes.inputStream())
                        pixels = bmp.getRGB(0, 0, 400, 300, null, 0, 400)
                    }
                }
            }
            return pixels
        }

        fun lumaAt(pixels: IntArray, x: Int, y: Int): Int {
            val rgb = pixels[y * 400 + x]
            val r = (rgb ushr 16) and 0xFF
            val g = (rgb ushr 8) and 0xFF
            val b = rgb and 0xFF
            return (r * 299 + g * 587 + b * 114) / 1000
        }

        try {
            var t = 1_000_000_000L
            val darkFrame = renderPixels(t)
            assertTrue("初始深色画面应偏暗", lumaAt(darkFrame, 30, 270) < 40)
            assertNotNull(controller)

            // 1. 深 -> 浅（晨曦破晓：由左下角向外扩散）
            SwingUtilities.invokeAndWait {
                controller!!.requestThemeChange("light", Offset(30f, 270f))
            }

            var sawDawnOutwardSplit = false
            repeat(35) {
                t += 16_000_000L
                val frame = renderPixels(t)
                val nearLuma = lumaAt(frame, 36, 264)   // 点击起点附近应先亮起
                val farLuma = lumaAt(frame, 370, 24)    // 右上远角仍为冻结深色
                if (nearLuma > 210 && farLuma < 45) {
                    sawDawnOutwardSplit = true
                }
            }
            assertTrue("深→浅晨曦破晓途中，起点附近应先变浅色而右上远角仍为旧深色", sawDawnOutwardSplit)

            // 推完剩余时长（总计 > 1000ms）进入纯浅色
            repeat(35) {
                t += 20_000_000L
                renderPixels(t)
            }
            val settledLight = renderPixels(t + 20_000_000L)
            assertEquals("light", themeMode)
            assertTrue(lumaAt(settledLight, 36, 264) > 230)
            assertTrue(lumaAt(settledLight, 370, 24) > 230)

            // 2. 浅 -> 深（暮色收拢：浅色向左下角收缩，右上远角先沉入夜色）
            t += 40_000_000L
            SwingUtilities.invokeAndWait {
                controller!!.requestThemeChange("dark", Offset(30f, 270f))
            }

            var sawEclipseInwardSplit = false
            repeat(35) {
                t += 16_000_000L
                val frame = renderPixels(t)
                val nearLuma = lumaAt(frame, 36, 264)   // 按钮光球附近保持浅色到最后
                val farLuma = lumaAt(frame, 370, 24)    // 右上远角先沉入深色
                if (farLuma < 45 && nearLuma > 210) {
                    sawEclipseInwardSplit = true
                }
            }
            assertTrue("浅→深暮色收拢途中，右上远角应先沉入深色而左下按钮光球仍为旧浅色", sawEclipseInwardSplit)

            repeat(35) {
                t += 20_000_000L
                renderPixels(t)
            }
            val settledDark = renderPixels(t + 20_000_000L)
            assertEquals("dark", themeMode)
            assertTrue(lumaAt(settledDark, 36, 264) < 40)
            assertTrue(lumaAt(settledDark, 370, 24) < 40)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun `reduced motion falls back to uniform crossfade without radial clipping`() {
        var themeMode by mutableStateOf("dark")
        var controller: ThemeTransitionController? = null
        lateinit var scene: ImageComposeScene

        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(320, 240, Density(1f)) {
                LiveRecDesktopTheme(isDark = themeMode != "light") {
                    ThemeTransitionHost(
                        currentThemeMode = themeMode,
                        onCommitTheme = { themeMode = it },
                        allowMotionOverride = false,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        controller = LocalThemeTransitionController.current
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(AppleColors.WindowBackground),
                        )
                    }
                }
            }
        }

        fun renderPixels(timeNanos: Long): IntArray {
            lateinit var pixels: IntArray
            SwingUtilities.invokeAndWait {
                scene.render(timeNanos).use { img ->
                    img.encodeToData()!!.use { data ->
                        val bmp = ImageIO.read(data.bytes.inputStream())
                        pixels = bmp.getRGB(0, 0, 320, 240, null, 0, 320)
                    }
                }
            }
            return pixels
        }

        fun lumaAt(pixels: IntArray, x: Int, y: Int): Int {
            val rgb = pixels[y * 320 + x]
            val r = (rgb ushr 16) and 0xFF
            val g = (rgb ushr 8) and 0xFF
            val b = rgb and 0xFF
            return (r * 299 + g * 587 + b * 114) / 1000
        }

        try {
            var t = 1_000_000_000L
            renderPixels(t)
            SwingUtilities.invokeAndWait {
                controller!!.requestThemeChange("light", Offset(20f, 220f))
            }

            var sawUniformMidFrame = false
            repeat(20) {
                t += 16_000_000L
                val frame = renderPixels(t)
                val nearLuma = lumaAt(frame, 20, 220)
                val farLuma = lumaAt(frame, 300, 20)
                if (nearLuma in 50..210 && abs(nearLuma - farLuma) <= 4) {
                    sawUniformMidFrame = true
                }
            }
            assertTrue("减弱动效模式应走全屏均匀淡变，而非圆形空间扩散", sawUniformMidFrame)

            repeat(12) {
                t += 20_000_000L
                renderPixels(t)
            }
            val finalFrame = renderPixels(t + 20_000_000L)
            assertEquals("light", themeMode)
            assertTrue(lumaAt(finalFrame, 300, 20) > 230)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test(timeout = 10_000L)
    fun `rapid repeated theme clicks mid-animation with live mutating state never freeze or leak layers`() {
        var themeMode by mutableStateOf("dark")
        var pulseAlpha by mutableStateOf(0.95f)
        var controller: ThemeTransitionController? = null
        lateinit var scene: ImageComposeScene

        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(320, 240, Density(1f)) {
                LiveRecDesktopTheme(isDark = themeMode != "light") {
                    ThemeTransitionHost(
                        currentThemeMode = themeMode,
                        onCommitTheme = { themeMode = it },
                        allowMotionOverride = true,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        controller = LocalThemeTransitionController.current
                        // 模拟真实界面里持续变化的动画状态（如 PulsingDot / 图标旋转）
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = pulseAlpha }
                                .background(AppleColors.WindowBackground),
                        )
                    }
                }
            }
        }

        fun renderPixels(timeNanos: Long): IntArray {
            lateinit var pixels: IntArray
            SwingUtilities.invokeAndWait {
                scene.render(timeNanos).use { img ->
                    img.encodeToData()!!.use { data ->
                        val bmp = ImageIO.read(data.bytes.inputStream())
                        pixels = bmp.getRGB(0, 0, 320, 240, null, 0, 320)
                    }
                }
            }
            return pixels
        }

        fun lumaAt(pixels: IntArray, x: Int, y: Int): Int {
            val rgb = pixels[y * 320 + x]
            val r = (rgb ushr 16) and 0xFF
            val g = (rgb ushr 8) and 0xFF
            val b = rgb and 0xFF
            return (r * 299 + g * 587 + b * 114) / 1000
        }

        try {
            var t = 1_000_000_000L
            renderPixels(t)
            assertNotNull(controller)

            // 连续在动效中途疯狂点击 12 次（每 2 帧 / 32ms 切一次主题，每次点击远短于 860ms 动画）
            for (click in 1..12) {
                val target = if (click % 2 == 1) "light" else "dark"
                SwingUtilities.invokeAndWait {
                    controller!!.requestThemeChange(target, Offset(24f, 216f))
                }
                repeat(2) {
                    t += 16_000_000L
                    SwingUtilities.invokeAndWait {
                        pulseAlpha = if (pulseAlpha > 0.96f) 0.94f else 0.98f
                    }
                    renderPixels(t)
                }
            }

            // 推完最后一次动效（第 12 次目标为 dark），并继续驱动 live state 验证无任何快照反馈风暴
            repeat(60) {
                t += 20_000_000L
                SwingUtilities.invokeAndWait {
                    pulseAlpha = if (pulseAlpha > 0.96f) 0.94f else 0.98f
                }
                renderPixels(t)
            }

            val settled = renderPixels(t + 20_000_000L)
            assertEquals("第 12 次连点后最终应稳定在 dark 主题", "dark", themeMode)
            assertTrue("稳定后左下像素应为深色", lumaAt(settled, 24, 216) < 45)
            assertTrue("稳定后右上像素应为深色", lumaAt(settled, 296, 24) < 45)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
