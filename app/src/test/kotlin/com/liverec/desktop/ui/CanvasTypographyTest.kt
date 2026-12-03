package com.liverec.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.components.DanmakuDensityStrip
import com.liverec.desktop.ui.player.PlayerSurface
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import kotlin.math.abs

class CanvasTypographyTest {
    @Test
    fun hoveredDensityLabelDrawsMixedTextInTheUiTypeface() {
        forEachTypographyAppearance(440, 64, content = { dark ->
            LiveRecDesktopTheme(dark) {
                Surface(color = AppleColors.WindowBackground) {
                    DanmakuDensityStrip(timestamps = listOf(6000L, 6001L, 6002L), totalMillis = 10000L)
                }
            }
        }) { scene, dark, scale ->
            // Hover the first (empty) bucket. The only ink in the left crop is the tooltip's text.
            scene.hover(2, 18)
            scene.capture(typographyCaptureName("density-tooltip", dark, scale))
            val reference = referenceInk(140, 44, scale, lightInk = dark) {
                LiveRecDesktopTheme(dark) {
                    Surface(color = AppleColors.WindowBackground) {
                        ReferenceLabel(
                            "00:00 · 0 条",
                            TextStyle(fontFamily = DesktopFontFamily, fontSize = 10.sp, color = AppleColors.LabelPrimary),
                            AppleColors.CardBackground.copy(alpha = 0.96f),
                        )
                    }
                }
            }
            val actual = scene.snapshot().ink(lightInk = dark, maxX = (140 * scale).toInt())
            assertSameInk("density tooltip at ${scale}x, dark=$dark", reference, actual)
        }
    }

    @Test
    fun playerDanmakuDrawsMixedTextInTheUiTypefaceAtMediumWeight() {
        val message = "直播测试 GOP 01:23:45 / 60 FPS"
        val items = listOf(DanmakuItem(atMillis = 1000L, text = message, user = "fixture", uid = 1))
        forEachTypographyAppearance(640, 360, content = { dark ->
            LiveRecDesktopTheme(dark) {
                PlayerSurface(
                    frame = null,
                    media = MediaInfo.EMPTY,
                    positionMillis = 5000L,
                    danmaku = items,
                    danmakuEnabled = true,
                    danmakuOpacity = DanmakuOpacity.OPACITY_100,
                    danmakuArea = DanmakuArea.HALF,
                    mirror = PlaybackMirrorMode.NORMAL,
                    rotation = PlaybackRotation.ROTATION_0,
                    zoom = PlaybackZoomLevel.ZOOM_100,
                    nightFilter = PlaybackNightFilter.OFF,
                    warmFilter = PlaybackWarmFilter.OFF,
                    resizeMode = PlaybackResizeMode.FIT,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }) { scene, dark, scale ->
            scene.capture(typographyCaptureName("player-danmaku", dark, scale))
            // Use the player's proportional size: 11.25px at 1x, 16.875px at 1.5x.
            val fontPx = DanmakuLayout.fontSizeFor(360f * scale, 1.0f)
            // At half travel this fixture is positioned using TextMeasurer's measured width.
            // Match the player's horizontal raster phase for thin glyphs.
            val reference = referenceInk(640, 44, scale, lightInk = true) {
                ReferenceLabel(
                    message,
                    TextStyle(fontFamily = DesktopFontFamily, fontSize = (fontPx / scale).sp, fontWeight = FontWeight.Medium, color = Color.White),
                    Color.Black,
                    centerInWidth = 640f * scale,
                )
            }
            assertSameInk("player danmaku at ${scale}x, dark=$dark", reference, scene.snapshot().ink(lightInk = true))
        }
    }

    private fun referenceInk(width: Int, height: Int, scale: Float, lightInk: Boolean, content: @Composable () -> Unit): Ink =
        TypographyScene(IntSize((width * scale).toInt(), (height * scale).toInt()), scale, content).use {
            it.render()
            it.snapshot().ink(lightInk)
        }

    private fun assertSameInk(name: String, expected: Ink, actual: Ink) {
        assertTrue("$name must draw visible glyphs", expected.pixels.size > 15 && actual.pixels.size > 15)
        assertTrue("$name ink width ${actual.width} should match ${expected.width}", abs(expected.width - actual.width) <= 1)
        // Ignore placement; allow small antialiasing differences from fractional canvas positions.
        val overlap = expected.pixels.count(actual.pixels::contains).toDouble() / (expected.pixels union actual.pixels).size
        assertTrue("$name has only $overlap overlap with the UI font's glyphs", overlap >= 0.85)
    }
}

@Composable
private fun ReferenceLabel(
    text: String,
    style: TextStyle,
    background: Color,
    origin: Offset = Offset(6f, 3f),
    centerInWidth: Float? = null,
) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize()) {
        drawRect(background)
        val layout = measurer.measure(text, style)
        val topLeft = if (centerInWidth != null) {
            Offset((centerInWidth - layout.size.width) / 2f, 0f)
        } else {
            origin
        }
        drawText(layout, topLeft = topLeft)
    }
}

private data class Ink(val width: Int, val pixels: Set<Pair<Int, Int>>)

private fun BufferedImage.ink(lightInk: Boolean, maxX: Int = width): Ink {
    val points = buildList {
        for (y in 0 until height) for (x in 0 until maxX) {
            val rgb = getRGB(x, y)
            if ((rgb ushr 24) < 128) continue
            val r = (rgb ushr 16) and 255
            val g = (rgb ushr 8) and 255
            val b = rgb and 255
            if ((r + g * 2 + b >= 520) == lightInk) add(x to y)
        }
    }
    if (points.isEmpty()) return Ink(0, emptySet())
    val left = points.minOf { it.first }
    val top = points.minOf { it.second }
    return Ink(points.maxOf { it.first } + 1 - left, points.mapTo(mutableSetOf()) { (x, y) -> (x - left) to (y - top) })
}
