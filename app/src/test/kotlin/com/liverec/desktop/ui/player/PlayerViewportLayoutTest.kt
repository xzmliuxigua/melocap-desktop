package com.liverec.desktop.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.TypographyScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

class PlayerViewportLayoutTest {
    @Test
    fun `可见控制栏和展开的剪辑工具都不盖住视频上下缘`() {
        SwingUtilities.invokeAndWait {
            for (scale in listOf(1f, 1.5f)) {
                val size = IntSize((980 * scale).toInt(), (640 * scale).toInt())
                val visible = mutableStateOf(true)
                val expanded = mutableStateOf(false)
                var top = Rect.Zero
                var bottom = Rect.Zero
                var video = Rect.Zero
                val frame = ImageBitmap(160, 90)
                val paint = Paint()
                Canvas(frame).apply {
                    paint.color = Color.White
                    drawRect(Rect(0f, 0f, 160f, 90f), paint)
                    paint.color = Color.Magenta
                    drawRect(Rect(0f, 0f, 160f, 8f), paint)
                    paint.color = Color.Cyan
                    drawRect(Rect(0f, 82f, 160f, 90f), paint)
                }
                TypographyScene(size, scale) {
                    PlayerViewportLayout(
                        topBar = {
                            if (visible.value) {
                                Box(Modifier.fillMaxWidth().height(64.dp).background(Color.DarkGray)
                                    .onGloballyPositioned { top = it.boundsInRoot() })
                            }
                        },
                        bottomBar = {
                            if (visible.value) {
                                Box(Modifier.fillMaxWidth().height(if (expanded.value) 210.dp else 84.dp)
                                    .background(Color.DarkGray).onGloballyPositioned { bottom = it.boundsInRoot() })
                            }
                        },
                    ) {
                        PlayerSurface(
                            frame = frame,
                            media = MediaInfo.EMPTY,
                            positionMillis = 0L,
                            danmaku = emptyList(),
                            danmakuEnabled = false,
                            danmakuOpacity = DanmakuOpacity.OPACITY_100,
                            danmakuArea = DanmakuArea.FULL,
                            mirror = PlaybackMirrorMode.NORMAL,
                            rotation = PlaybackRotation.ROTATION_0,
                            zoom = PlaybackZoomLevel.ZOOM_100,
                            nightFilter = PlaybackNightFilter.OFF,
                            warmFilter = PlaybackWarmFilter.OFF,
                            resizeMode = PlaybackResizeMode.FIT,
                            modifier = Modifier.fillMaxSize().onGloballyPositioned { video = it.boundsInRoot() },
                        )
                    }
                }.use { scene ->
                    fun checkVisibleChrome() {
                        assertEquals("上栏不得侵入视频区 ($scale)", top.bottom, video.top, 1f)
                        assertEquals("下栏不得侵入视频区 ($scale)", bottom.top, video.bottom, 1f)
                        assertTrue(video.height > 0f)
                        // 画幅应完整等比缩放，而不是用两块面板盖掉边缘像素。
                        val shot = scene.snapshot()
                        val x = size.width / 2
                        fun includes(rgb: Int) = (video.top.toInt() until video.bottom.toInt()).any { y ->
                            shot.getRGB(x, y) and 0x00ffffff == rgb
                        }
                        assertTrue("顶部彩条可见 ($scale)", includes(0x00ff00ff))
                        assertTrue("底部彩条可见 ($scale)", includes(0x0000ffff))
                    }
                    scene.render()
                    checkVisibleChrome()
                    val normalHeight = video.height

                    expanded.value = true
                    scene.render()
                    checkVisibleChrome()
                    assertEquals(126f * scale, normalHeight - video.height, 1f)

                    visible.value = false
                    scene.render()
                    assertEquals(Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()), video)
                }
            }
        }
    }
}
