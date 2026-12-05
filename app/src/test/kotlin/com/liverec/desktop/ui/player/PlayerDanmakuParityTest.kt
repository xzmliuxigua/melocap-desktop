package com.liverec.desktop.ui.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.danmaku.densityBuckets
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackNudgeStep
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackSleepTimer
import com.liverec.desktop.player.PlaybackTimeDisplayMode
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import com.liverec.desktop.recorder.SegmentSpan
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.screens.DanmakuSettingsTab
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

class PlayerDanmakuParityTest {

    private fun saveCaptureIfRequested(image: BufferedImage, fileName: String) {
        val rawPath = System.getProperty("player.parity.captures")?.takeIf { it.isNotBlank() }
            ?: System.getenv("PLAYER_PARITY_CAPTURES")?.takeIf { it.isNotBlank() }
            ?: return
        val dir = File(rawPath)
        dir.mkdirs()
        ImageIO.write(image, "png", File(dir, fileName))
    }

    private fun clickByTag(scene: TypographyScene, tag: String) {
        val node = scene.semanticsNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }
        assertNotNull("TestTag '$tag' must exist", node)
        val action = node!!.config.getOrNull(SemanticsActions.OnClick)
        assertNotNull("TestTag '$tag' must be clickable", action)
        assertTrue("Click on '$tag' must succeed", action!!.action?.invoke() == true)
        scene.render()
    }

    private fun allTexts(scene: TypographyScene): List<String> = scene.semanticsNodes().flatMap { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    }

    @Test
    fun `computeDanmakuViewportRect 和 DanmakuLayout 在 720p 1080p 4K 横竖屏留黑边场景下与硬压制 1比1 一致`() {
        val videoResolutions = listOf(
            1280 to 720,
            1920 to 1080,
            3840 to 2160,
            1080 to 1920, // 竖屏 9:16
        )
        val previewContainers = listOf(
            800f to 600f,   // 4:3 letterbox for 16:9 / pillarbox for 9:16
            960f to 720f,   // 4:3 letterbox
            1600f to 600f,  // ultrawide pillarbox
            1280f to 720f,  // 16:9 standard (pillarbox for 9:16)
        )
        val fontScales = listOf(0.5f, 0.6f, 0.8f, 1.0f, 1.25f, 1.5f, 1.8f, 2.0f)
        val areaRatios = listOf(0.25f, 0.50f, 0.75f, 0.80f, 1.0f)
        val speedFactors = listOf(0.6f, 1.0f, 1.6f)

        for ((vw, vh) in videoResolutions) {
            for ((cw, ch) in previewContainers) {
                val rect = computeDanmakuViewportRect(
                    containerWidthPx = cw,
                    containerHeightPx = ch,
                    videoWidth = vw,
                    videoHeight = vh,
                    resizeMode = PlaybackResizeMode.FIT,
                )
                assertTrue("rect width must be positive", rect.width > 0f)
                assertTrue("rect height must be positive", rect.height > 0f)
                assertEquals(
                    "FIT 模式内容矩形必须严格保持原视频宽高比 (${vw}x$vh in ${cw}x$ch)",
                    vw.toFloat() / vh.toFloat(),
                    rect.width / rect.height,
                    1e-3f,
                )
                assertTrue("rect 不得越出容器边界", rect.left >= -1e-3f && rect.top >= -1e-3f && rect.right <= cw + 1e-3f && rect.bottom <= ch + 1e-3f)

                for (fontScale in fontScales) {
                    val style = DanmakuStyleConfig(
                        fontScale = fontScale,
                        opacity = 0.85f,
                        areaRatio = 0.75f,
                        speedFactor = 1.25f,
                    )
                    val preview = computeDanmakuMetrics(rect, style)
                    DanmakuOverlayRenderer(
                        videoWidth = vw,
                        videoHeight = vh,
                        items = emptyList(),
                        emoteImages = emptyMap(),
                        style = style,
                    ).use { burn ->
                        assertEquals(
                            "fontSizePx/dh 必须与烧录 fontSize/videoHeight 1:1 一致 ($vw×$vh scale=$fontScale)",
                            burn.fontSize / vh.toFloat(),
                            preview.fontSizePx / rect.height,
                            1e-4f,
                        )
                        assertEquals(
                            "topMargin/dh 必须与烧录一致",
                            burn.topMargin / vh.toFloat(),
                            preview.topMarginPx / rect.height,
                            1e-4f,
                        )
                        assertEquals(
                            "outlineWidth/dh 必须与烧录一致",
                            burn.outline / vh.toFloat(),
                            preview.outlineWidthPx / rect.height,
                            1e-4f,
                        )
                        val previewExactLanes = ((rect.height * style.sanitized().areaRatio - preview.topMarginPx)
                            .coerceAtLeast(preview.laneHeightPx) / preview.laneHeightPx)
                        val burnExactLanes = ((vh.toFloat() * style.sanitized().areaRatio - burn.topMargin)
                            .coerceAtLeast(burn.laneHeight) / burn.laneHeight)
                        assertEquals(
                            "连续轨道高度比必须与烧录 1:1 一致（禁止双重 0.8 折减）",
                            burnExactLanes,
                            previewExactLanes,
                            1e-4f,
                        )
                        val nearIntegerBoundary = kotlin.math.abs(burnExactLanes - kotlin.math.round(burnExactLanes)) < 1e-4f
                        if (nearIntegerBoundary) {
                            assertTrue(
                                "Float32 整除边界允许至多 1 ULP 差：burn=${burn.laneCount} preview=${preview.laneCount}",
                                kotlin.math.abs(burn.laneCount - preview.laneCount) <= 1,
                            )
                        } else {
                            assertEquals(
                                "laneCount 必须与烧录 1:1 一致 ($vw×$vh scale=$fontScale)",
                                burn.laneCount,
                                preview.laneCount,
                            )
                        }
                        assertEquals(
                            "travelMillis 必须与烧录 1:1 一致",
                            burn.travelMillis,
                            preview.travelMillis,
                        )
                    }
                }
            }
        }

        // 额外验证所有 areaRatio 与 speedFactor 组合（1080p in 960x720 letterboxed）
        val rect1080 = computeDanmakuViewportRect(960f, 720f, 1920, 1080, PlaybackResizeMode.FIT)
        assertEquals(Rect(0f, 90f, 960f, 630f), rect1080)
        for (area in areaRatios) {
            for (speed in speedFactors) {
                val style = DanmakuStyleConfig(areaRatio = area, speedFactor = speed)
                val preview = computeDanmakuMetrics(rect1080, style)
                DanmakuOverlayRenderer(1920, 1080, emptyList(), emptyMap(), style = style).use { burn ->
                    assertEquals("area=$area 轨道数必须与烧录一致", burn.laneCount, preview.laneCount)
                    assertEquals("speed=$speed 滚动时长必须与烧录一致", burn.travelMillis, preview.travelMillis)
                }
            }
        }

        // 验证 FILL / ZOOM / ROTATION_90 几何边界
        val fillRect = computeDanmakuViewportRect(960f, 720f, 1920, 1080, PlaybackResizeMode.FILL)
        assertEquals(Rect(0f, 0f, 960f, 720f), fillRect)

        val zoomRect = computeDanmakuViewportRect(960f, 720f, 1920, 1080, PlaybackResizeMode.ZOOM)
        assertEquals(Rect(0f, 0f, 960f, 720f), zoomRect)

        val rotatedRect = computeDanmakuViewportRect(1280f, 720f, 1920, 1080, PlaybackResizeMode.FIT, PlaybackRotation.ROTATION_90)
        // 先画满 1280x720，再旋转为 720x1280 并裁掉上下超出视口的部分。
        assertEquals(Rect(280f, 0f, 1000f, 720f), rotatedRect)
    }

    @Test
    fun `旋转 90 和 270 度时弹幕视口匹配播放器实际像素边界`() {
        SwingUtilities.invokeAndWait {
            data class Case(
                val frame: ImageBitmap,
                val mode: PlaybackResizeMode,
                val zoom: PlaybackZoomLevel,
                val mirror: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
            )
            val size = IntSize(400, 240)
            val landscape = solidFrame(320, 180, Color.White)
            val portrait = solidFrame(180, 320, Color.White)
            val cases = listOf(
                Case(landscape, PlaybackResizeMode.FIT, PlaybackZoomLevel.ZOOM_100),
                Case(landscape, PlaybackResizeMode.FIT, PlaybackZoomLevel.ZOOM_125),
                Case(portrait, PlaybackResizeMode.ZOOM, PlaybackZoomLevel.ZOOM_125),
                Case(landscape, PlaybackResizeMode.FILL, PlaybackZoomLevel.ZOOM_150),
                // 53px 宽的画面取整后偏离中心半像素，放大后可分辨镜像先于旋转。
                Case(solidFrame(106, 480, Color.White), PlaybackResizeMode.FIT, PlaybackZoomLevel.ZOOM_300, PlaybackMirrorMode.MIRRORED),
            )
            for (rotation in listOf(PlaybackRotation.ROTATION_90, PlaybackRotation.ROTATION_270)) {
                for ((frame, mode, zoom, mirror) in cases) {
                    TypographyScene(size, 1f) {
                        PlayerSurface(
                            frame = frame,
                            media = MediaInfo.EMPTY,
                            positionMillis = 0L,
                            danmaku = emptyList(),
                            danmakuEnabled = false,
                            mirror = mirror,
                            rotation = rotation,
                            zoom = zoom,
                            nightFilter = PlaybackNightFilter.OFF,
                            warmFilter = PlaybackWarmFilter.OFF,
                            resizeMode = mode,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }.use { scene ->
                        scene.render()
                        val rendered = visibleFrameBounds(scene.snapshot())
                        val view = computeDanmakuViewportRect(
                            size.width.toFloat(), size.height.toFloat(), frame.width, frame.height, mode, rotation, zoom, mirror,
                        )
                        val label = "$rotation / $mode / $zoom / $mirror"
                        // 光栅像素的边缘与浮点矩形最多相差一个像素。
                        assertEquals("$label left", rendered.left, view.left, 1f)
                        assertEquals("$label top", rendered.top, view.top, 1f)
                        assertEquals("$label right", rendered.right, view.right, 1f)
                        assertEquals("$label bottom", rendered.bottom, view.bottom, 1f)
                    }
                }
            }
        }
    }

    @Test
    fun `半透明弹幕先合成描边和填充再叠到视频上`() {
        SwingUtilities.invokeAndWait {
            val frame = solidFrame(640, 360, Color(0xFF808080))
            val items = listOf(DanmakuItem(1_000L, "BOLD LETTERS", "fixture", 1L))
            var opacity by mutableStateOf(1f)
            TypographyScene(IntSize(640, 360), 1f) {
                PlayerSurface(
                    frame = frame,
                    media = MediaInfo.EMPTY,
                    positionMillis = 5_000L,
                    danmaku = items,
                    danmakuEnabled = true,
                    danmakuStyle = DanmakuStyleConfig(fontScale = 1.5f, opacity = opacity),
                    mirror = PlaybackMirrorMode.NORMAL,
                    rotation = PlaybackRotation.ROTATION_0,
                    zoom = PlaybackZoomLevel.ZOOM_100,
                    nightFilter = PlaybackNightFilter.OFF,
                    warmFilter = PlaybackWarmFilter.OFF,
                    resizeMode = PlaybackResizeMode.FIT,
                    modifier = Modifier.fillMaxSize(),
                )
            }.use { scene ->
                scene.render()
                val opaque = scene.snapshot()
                opacity = 0.5f
                scene.render()
                val translucent = scene.snapshot()
                var glyphPixels = 0
                for (y in 0 until opaque.height) for (x in 0 until opaque.width) {
                    val full = opaque.getRGB(x, y) and 0xFF
                    if (full <= 160) continue
                    val half = translucent.getRGB(x, y) and 0xFF
                    assertEquals("字形像素 ($x, $y) 只应混合一次", (full + 128) * 0.5f, half.toFloat(), 3f)
                    glyphPixels++
                }
                assertTrue("必须实际渲染出字形", glyphPixels > 50)
            }
        }
    }

    @Test
    fun `醒目留言最新卡片贴底且旧卡片依次上移`() {
        val cards = listOf(
            DanmakuItem(1_000L, "Old card", "A", 1L, DanmakuKind.SUPER_CHAT, price = 30),
            DanmakuItem(2_000L, "Middle card", "B", 2L, DanmakuKind.SUPER_CHAT, price = 50),
            DanmakuItem(3_000L, "New card", "C", 3L, DanmakuKind.SUPER_CHAT, price = 100),
        )
        SwingUtilities.invokeAndWait {
            var position by mutableStateOf(1_000L)
            TypographyScene(IntSize(640, 360), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    SuperChatOverlay(cards, 640, 360, position, modifier = Modifier.fillMaxSize())
                }
            }.use { scene ->
                fun bottomOf(text: String) = scene.semanticsNodes().single { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
                }.boundsInRoot.bottom

                scene.render()
                val anchor = bottomOf("Old card")
                position = 3_000L
                scene.render()
                val oldest = bottomOf("Old card")
                val middle = bottomOf("Middle card")
                val newest = bottomOf("New card")
                assertTrue("醒目留言应由上到下从旧到新", oldest < middle && middle < newest)
                assertEquals("最新卡片应占据原贴底位置", anchor, newest, 1f)
            }
        }
    }

    @Test
    fun `删段后的弹幕使用实际播放时长而非分段表时长计算偏移`() = runBlocking {
        val files = listOf(File("seg_000.flv"), File("seg_002.flv"))
        val meta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "fixture",
            startedAtMillis = 1L,
            segments = listOf(
                SegmentSpan("seg_000.flv", 0L, 10_000L),
                SegmentSpan("seg_001.flv", 10_000L, 10_000L),
                SegmentSpan("seg_002.flv", 20_000L, 10_000L),
            ),
        )
        val source = listOf(
            DanmakuItem(2_000L, "first", "fixture", 1L),
            DanmakuItem(15_000L, "deleted", "fixture", 1L),
            DanmakuItem(23_000L, "last", "fixture", 1L),
        )
        val aligned = remapSegmentDanmakuForPlayback(source, files, meta) { file ->
            if (file == files.first()) 9_750L else 10_000L
        }
        assertEquals(listOf(source.first(), source.last().copy(atMillis = 12_750L)), aligned)
        val clip = sliceDanmakuForClip(aligned, 12_000L, 14_000L, includeNormal = true, includeSuperChat = false)
        assertEquals(listOf(source.last().copy(atMillis = 750L)), clip)
    }

    private fun solidFrame(width: Int, height: Int, color: Color): ImageBitmap =
        ImageBitmap(width, height).also { frame ->
            Canvas(frame).drawRect(Rect(0f, 0f, width.toFloat(), height.toFloat()), Paint().apply { this.color = color })
        }

    private fun visibleFrameBounds(image: BufferedImage): Rect {
        var left = image.width
        var top = image.height
        var right = 0
        var bottom = 0
        for (y in 0 until image.height) for (x in 0 until image.width) {
            if ((image.getRGB(x, y) and 0xFFFFFF) == 0) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
        assertTrue("必须实际绘制出视频帧", right > left && bottom > top)
        return Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    }

    @Test
    fun `透明度缩放与 SC 卡片相对视频画幅比例与烧录 1比1 一致`() {
        val previewRect = computeDanmakuViewportRect(960f, 720f, 1920, 1080, PlaybackResizeMode.FIT)
        for (opacity in listOf(0.2f, 0.5f, 0.75f, 0.85f, 1.0f)) {
            val style = DanmakuStyleConfig(opacity = opacity)
            val preview = computeDanmakuMetrics(previewRect, style)
            DanmakuOverlayRenderer(1920, 1080, emptyList(), emptyMap(), style = style).use { burn ->
                assertEquals(opacity, preview.fillAlpha, 1e-5f)
                assertEquals(opacity, preview.emoteAlpha, 1e-5f)
                assertEquals(opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR, preview.strokeAlpha, 1e-5f)
                assertEquals(burn.opacityAlphaByte / 255f, preview.fillAlpha, 1f / 255f + 1e-4f)
                assertEquals(burn.outlineAlphaByte / 255f, preview.strokeAlpha, 1f / 255f + 1e-4f)
            }
        }

        // SC 相对比例在 720p / 1080p / 4K 与预览窗口内严格一致
        for ((vw, vh) in listOf(1280 to 720, 1920 to 1080, 3840 to 2160)) {
            val view = computeDanmakuViewportRect(960f, 720f, vw, vh, PlaybackResizeMode.FIT)
            for (scale in listOf(0.6f, 1.0f, 1.5f)) {
                val previewSc = DanmakuLayout.superChatMetricsFor(view.width, view.height, scale)
                val burnSc = DanmakuLayout.superChatMetricsFor(vw.toFloat(), vh.toFloat(), scale)
                assertEquals("SC cardWidth/dw ($vw×$vh scale=$scale)", burnSc.cardWidth / vw, previewSc.cardWidth / view.width, 1e-4f)
                assertEquals("SC xLeft/dw", burnSc.xLeft / vw, previewSc.xLeft / view.width, 1e-4f)
                assertEquals("SC bottomMargin/dh", burnSc.bottomMargin / vh, previewSc.bottomMargin / view.height, 1e-4f)
                assertEquals("SC fontSize/dh", burnSc.fontSizePx / vh, previewSc.fontSizePx / view.height, 1e-4f)
                assertEquals("SC headerHeight/dh", burnSc.headerHeight / vh, previewSc.headerHeight / view.height, 1e-4f)
                assertEquals("SC cardGap/dh", burnSc.cardGap / vh, previewSc.cardGap / view.height, 1e-4f)
                assertEquals("SC avatarSize/dh", burnSc.avatarSize / vh, previewSc.avatarSize / view.height, 1e-4f)
                assertEquals("SC borderWidth/dh", burnSc.borderWidth / vh, previewSc.borderWidth / view.height, 1e-4f)
                assertEquals("SC headerUserFontSize/dh", burnSc.headerUserFontSizePx / vh, previewSc.headerUserFontSizePx / view.height, 1e-4f)
                assertEquals("SC headerPriceFontSize/dh", burnSc.headerPriceFontSizePx / vh, previewSc.headerPriceFontSizePx / view.height, 1e-4f)
            }
        }
    }

    @Test
    fun `PlayerSurface 与 SuperChatOverlay 在黑边信箱视口内严格裁切不溢出黑边`() {
        val frame = ImageBitmap(320, 180).also { bmp ->
            val paint = Paint()
            Canvas(bmp).apply {
                // 深蓝灰背景模拟真实视频内容区，与纯黑 letterbox 明显区分
                paint.color = Color(0xFF1A2232)
                drawRect(Rect(0f, 0f, 320f, 180f), paint)
                paint.color = Color(0xFF233047)
                drawRect(Rect(0f, 90f, 320f, 180f), paint)
            }
        }
        val items = listOf(
            DanmakuItem(1_000L, "这一波操作太帅了！1:1 预览与烧录完全一致", "观众A", 101L, DanmakuKind.CHAT),
            DanmakuItem(1_500L, "字号 125% · 透明度 85% · 严格裁切在视频画面内", "观众B", 102L, DanmakuKind.CHAT),
            DanmakuItem(2_200L, "送出 火箭 ×1", "土豪C", 103L, DanmakuKind.GIFT),
            DanmakuItem(2_600L, "高能预警 666666", "舰长D", 104L, DanmakuKind.MEMBER),
            DanmakuItem(
                atMillis = 500L,
                text = "主播这局太精彩了，剪进高光切片记得把弹幕和 SC 一起烧录进去！",
                user = "西瓜头号粉丝",
                uid = 888L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 100,
                holdMillis = 60_000L,
            ),
        )
        val style = DanmakuStyleConfig(
            fontScale = 1.25f,
            opacity = 0.85f,
            areaRatio = 0.75f,
            speedFactor = 1.0f,
            showNormal = true,
            showSuperChat = true,
        )

        SwingUtilities.invokeAndWait {
            // 960x720 渲染 16:9 (320x180) -> 视频内容区精确位于 y=[90, 630)，上下各 90px 纯黑 letterbox
            TypographyScene(IntSize(960, 720), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    Box(Modifier.fillMaxSize()) {
                        PlayerSurface(
                            frame = frame,
                            media = MediaInfo(
                                width = 1920,
                                height = 1080,
                                fps = 60.0,
                                durationMillis = 60_000L,
                                hasVideo = true,
                                hasAudio = true,
                                videoCodec = "h264",
                                audioCodec = "aac",
                            ),
                            positionMillis = 4_800L,
                            danmaku = items,
                            danmakuEnabled = true,
                            danmakuStyle = style,
                            mirror = PlaybackMirrorMode.NORMAL,
                            rotation = PlaybackRotation.ROTATION_0,
                            zoom = PlaybackZoomLevel.ZOOM_100,
                            nightFilter = PlaybackNightFilter.OFF,
                            warmFilter = PlaybackWarmFilter.OFF,
                            resizeMode = PlaybackResizeMode.FIT,
                            modifier = Modifier.fillMaxSize(),
                        )
                        SuperChatOverlay(
                            items = items,
                            videoWidth = 1920,
                            videoHeight = 1080,
                            positionMillis = 4_800L,
                            resizeMode = PlaybackResizeMode.FIT,
                            style = style,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val shot = scene.snapshot()
                saveCaptureIfRequested(shot, "player-surface-danmaku-parity.png")

                // 检查上下黑边带 [0..84] 与 [636..719] 绝无任何弹幕/SC 溢出亮像素
                var topLeaks = 0
                for (y in 0 until 85) {
                    for (x in 0 until shot.width) {
                        if ((shot.getRGB(x, y) and 0x00FFFFFF) != 0) topLeaks++
                    }
                }
                var bottomLeaks = 0
                for (y in 636 until shot.height) {
                    for (x in 0 until shot.width) {
                        if ((shot.getRGB(x, y) and 0x00FFFFFF) != 0) bottomLeaks++
                    }
                }
                assertEquals("顶部黑边区不得有任何弹幕像素溢出", 0, topLeaks)
                assertEquals("底部黑边区不得有任何 SC/弹幕像素溢出", 0, bottomLeaks)

                // 检查视频内容区上半部分确有高亮弹幕像素、左下角确有金色 SC 卡片像素
                var brightDanmakuPixels = 0
                for (y in 95 until 360) {
                    for (x in 0 until shot.width) {
                        val rgb = shot.getRGB(x, y)
                        val r = (rgb ushr 16) and 0xFF
                        val g = (rgb ushr 8) and 0xFF
                        val b = rgb and 0xFF
                        if (r > 180 && g > 180 && b > 180) brightDanmakuPixels++
                    }
                }
                assertTrue("视频内容区内应可见高亮弹幕像素，实际=$brightDanmakuPixels", brightDanmakuPixels > 200)

                var goldScPixels = 0
                for (y in 460 until 625) {
                    for (x in 15 until 360) {
                        val rgb = shot.getRGB(x, y)
                        val r = (rgb ushr 16) and 0xFF
                        val g = (rgb ushr 8) and 0xFF
                        val b = rgb and 0xFF
                        if (r > 160 && g > 100 && b < 80) goldScPixels++
                    }
                }
                assertTrue("视频内容区左下角应可见 SC 卡片像素，实际=$goldScPixels", goldScPixels > 500)
            }
        }
    }

    @Test
    fun `PlayerSettingsSheet 样式与过滤控件正确更新配置并实时标出非法正则`() {
        var latestStyle = DanmakuStyleConfig()
        var latestFilter = DanmakuFilterConfig(
            blockedKeywords = listOf("剧透", "广告"),
            blockedRegexes = listOf("^打卡\\d+$", "(a+)+", "[unclosed"),
            blockedUsers = listOf("刷屏机器人", "uid:9527"),
            collapseDuplicates = true,
            duplicateWindowMillis = 3_000L,
            maxPerSecond = 20,
        )
        val previewFrame = ImageBitmap(320, 180).also { bmp ->
            val paint = Paint()
            Canvas(bmp).apply {
                paint.color = Color(0xFF1A2232)
                drawRect(Rect(0f, 0f, 320f, 180f), paint)
                paint.color = Color(0xFF233047)
                drawRect(Rect(0f, 90f, 320f, 180f), paint)
            }
        }
        val sampleDanmaku = listOf(
            DanmakuItem(1_000L, "这一波操作太帅了！实时预览 1:1", "观众A", 1L, DanmakuKind.CHAT),
            DanmakuItem(1_800L, "字号透明度拖动即时生效", "观众B", 2L, DanmakuKind.CHAT),
            DanmakuItem(500L, "SC 醒目留言实时同步透明度", "头号粉丝", 88L, DanmakuKind.SUPER_CHAT, price = 100, holdMillis = 60_000L),
        )
        val scrollTarget = mutableStateOf(0)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1024, 780), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var styleState by remember { mutableStateOf(latestStyle) }
                    var filterState by remember { mutableStateOf(latestFilter) }
                    val sheetScroll = rememberScrollState()
                    LaunchedEffect(scrollTarget.value) {
                        sheetScroll.scrollTo(scrollTarget.value)
                    }
                    Box(Modifier.fillMaxSize()) {
                        PlayerSurface(
                            frame = previewFrame,
                            media = MediaInfo(1920, 1080, 60.0, 60_000L, true, true, "h264", "aac"),
                            positionMillis = 4_600L,
                            danmaku = sampleDanmaku,
                            danmakuEnabled = true,
                            danmakuStyle = styleState,
                            mirror = PlaybackMirrorMode.NORMAL,
                            rotation = PlaybackRotation.ROTATION_0,
                            zoom = PlaybackZoomLevel.ZOOM_100,
                            nightFilter = PlaybackNightFilter.OFF,
                            warmFilter = PlaybackWarmFilter.OFF,
                            resizeMode = PlaybackResizeMode.FIT,
                            modifier = Modifier.fillMaxSize(),
                        )
                        SuperChatOverlay(
                            items = sampleDanmaku,
                            videoWidth = 1920,
                            videoHeight = 1080,
                            positionMillis = 4_600L,
                            resizeMode = PlaybackResizeMode.FIT,
                            style = styleState,
                            modifier = Modifier.fillMaxSize(),
                        )
                        PlayerSettingsSheet(
                            resizeMode = PlaybackResizeMode.FIT,
                            rotation = PlaybackRotation.ROTATION_0,
                            mirror = PlaybackMirrorMode.NORMAL,
                            zoom = PlaybackZoomLevel.ZOOM_100,
                            night = PlaybackNightFilter.OFF,
                            warm = PlaybackWarmFilter.OFF,
                            danmakuOn = true,
                            danmakuStyle = styleState,
                            danmakuFilter = filterState,
                            timeDisplay = PlaybackTimeDisplayMode.TOTAL,
                            nudgeStep = PlaybackNudgeStep.DEFAULT,
                            sleepTimer = PlaybackSleepTimer.OFF,
                            abRepeatActive = false,
                            onResizeMode = {},
                            onRotation = {},
                            onMirror = {},
                            onZoom = {},
                            onNight = {},
                            onWarm = {},
                            onDanmakuOn = {},
                            onDanmakuStyleChange = { styleState = it; latestStyle = it },
                            onDanmakuFilterChange = { filterState = it; latestFilter = it },
                            onTimeDisplay = {},
                            onNudgeStep = {},
                            onSleepTimer = {},
                            onClearAbRepeat = {},
                            onDismiss = {},
                            initialTab = PlayerSettingsTab.DANMAKU,
                            filteredDanmakuCount = 128,
                            rawDanmakuCount = 160,
                            scrollState = sheetScroll,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                saveCaptureIfRequested(scene.snapshot(), "player-settings-sheet-style.png")

                // 滚动到过滤区块截图（展示正则错误提醒、重复时间窗、纯表情/纯符号、字数与 SC 豁免限流）
                scrollTarget.value = 680
                scene.render()
                saveCaptureIfRequested(scene.snapshot(), "player-settings-sheet-filter.png")

                // 点击样式快捷档位：1.5x 字号、50% 透明度、半屏区域、1.25x 速度
                clickByTag(scene, "player-danmaku-font-preset-1.5x")
                clickByTag(scene, "player-danmaku-opacity-preset-50%")
                clickByTag(scene, "player-danmaku-area-半屏")
                clickByTag(scene, "player-danmaku-speed-preset-1.25x")

                assertEquals(1.5f, latestStyle.fontScale, 1e-4f)
                assertEquals(0.5f, latestStyle.opacity, 1e-4f)
                assertEquals(0.5f, latestStyle.areaRatio, 1e-4f)
                assertEquals(1.25f, latestStyle.speedFactor, 1e-4f)

                // 检查非法与 ReDoS 正则实时错误提示
                val errorNode = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "player-danmaku-regex-error"
                }
                assertNotNull("存在非法正则时必须展示实时告警", errorNode)
                val texts = allTexts(scene)
                assertTrue(texts.any { it.contains("(a+)+") && it.contains("[unclosed") })
                assertTrue(texts.any { it.contains("SC") && it.contains("豁免") })

                // 切换重复弹幕合并开关
                clickByTag(scene, "player-danmaku-collapse-switch")
                assertFalse(latestFilter.collapseDuplicates)
            }
        }
    }

    @Test
    fun `SettingsScreen 全局弹幕页同步更新 danmakuStyle danmakuFilter 与旧去重开关并校验非法正则`() {
        var currentConfig = MonitorConfig(
            filterDuplicateDanmaku = true,
            danmakuFilter = DanmakuFilterConfig(
                blockedKeywords = listOf("剧透"),
                blockedRegexes = listOf("(a+)+", "正常正则\\d+"),
                blockedUsers = listOf("uid:10086"),
                collapseDuplicates = true,
                maxPerSecond = 20,
            ),
        )
        val scrollTarget = mutableStateOf(0)

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(900, 860), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var cfg by remember { mutableStateOf(currentConfig) }
                    val scrollState = rememberScrollState()
                    LaunchedEffect(scrollTarget.value) {
                        scrollState.scrollTo(scrollTarget.value)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppleColors.WindowBackground)
                            .verticalScroll(scrollState)
                            .padding(24.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
                    ) {
                        DanmakuSettingsTab(
                            config = cfg,
                            onUpdateConfig = { transform ->
                                cfg = transform(cfg).sanitized()
                                currentConfig = cfg
                            },
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                saveCaptureIfRequested(scene.snapshot(), "settings-danmaku-style-dark.png")

                scrollTarget.value = 960
                scene.render()
                saveCaptureIfRequested(scene.snapshot(), "settings-danmaku-filter-dark.png")

                // 点击全局样式快捷档位
                clickByTag(scene, "settings-danmaku-font-1.25x")
                clickByTag(scene, "settings-danmaku-opacity-75%")
                clickByTag(scene, "settings-danmaku-area-3/4")
                clickByTag(scene, "settings-danmaku-speed-1.25x")
                clickByTag(scene, "settings-danmaku-show-sc")

                assertEquals(1.25f, currentConfig.danmakuStyle.fontScale, 1e-4f)
                assertEquals(0.75f, currentConfig.danmakuStyle.opacity, 1e-4f)
                assertEquals(0.75f, currentConfig.danmakuStyle.areaRatio, 1e-4f)
                assertEquals(1.25f, currentConfig.danmakuStyle.speedFactor, 1e-4f)
                assertFalse(currentConfig.danmakuStyle.showSuperChat)

                // 切换去重开关 -> 同步更新 danmakuFilter.collapseDuplicates 与遗留 filterDuplicateDanmaku
                clickByTag(scene, "settings-danmaku-collapse-switch")
                assertFalse(currentConfig.danmakuFilter.collapseDuplicates)
                assertFalse(currentConfig.filterDuplicateDanmaku)

                // 验证非法正则告警可见
                val errorNode = scene.semanticsNodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "settings-danmaku-regex-error"
                }
                assertNotNull("全局设置页必须标出非法正则提示", errorNode)
                assertTrue(allTexts(scene).any { it.contains("(a+)+") })
            }
        }
    }

    @Test
    fun `DanmakuFilter 统一过滤播放器叠层与密度直方图且 SC 豁免每秒限流`() {
        val emoteSpec = mapOf("[大笑]" to EmoteSpec("https://example.com/laugh.png", "[大笑]"))
        val raw = buildList {
            // 1. 应被屏蔽的规则项
            add(DanmakuItem(1_000L, "这是剧透弹幕", "u1", 1L, DanmakuKind.CHAT))
            add(DanmakuItem(1_100L, "打卡999", "u2", 2L, DanmakuKind.CHAT))
            add(DanmakuItem(1_200L, "正常话但用户在黑名单", "坏人", 999L, DanmakuKind.CHAT))
            add(DanmakuItem(1_300L, "[大笑]", "u3", 3L, DanmakuKind.CHAT, emotes = emoteSpec))
            add(DanmakuItem(1_400L, "???...", "u4", 4L, DanmakuKind.CHAT))
            // 2. 应保留的合法数字串（666 不被误杀为纯符号）
            add(DanmakuItem(1_500L, "666", "u5", 5L, DanmakuKind.CHAT))
            // 3. 高能 200ms 内 10 条不同普通弹幕 + 2 条 SC，验证限流 3 条/秒且 SC 完全豁免
            for (k in 0 until 10) {
                add(DanmakuItem(5_000L + k * 20L, "高能瞬间第${k}条", "v$k", 100L + k, DanmakuKind.CHAT))
            }
            add(DanmakuItem(5_050L, "老板一号 SC 不能丢", "老板1", 701L, DanmakuKind.SUPER_CHAT, price = 100))
            add(DanmakuItem(5_150L, "老板二号 SC 也豁免", "老板2", 702L, DanmakuKind.SUPER_CHAT, price = 500))
        }

        val filter = DanmakuFilterConfig(
            blockedKeywords = listOf("剧透"),
            blockedRegexes = listOf("^打卡\\d+$", "(a+)+"), // 含一条非法 ReDoS 正则应安全忽略
            blockedUsers = listOf("uid:999"),
            collapseDuplicates = false,
            filterEmoteOnly = true,
            filterSymbolOnly = true,
            maxPerSecond = 3,
        )

        val filtered = DanmakuFilter.apply(raw, filter)
        assertTrue("666 应保留", filtered.any { it.text == "666" })
        assertFalse("关键词命中应过滤", filtered.any { it.text.contains("剧透") })
        assertFalse("合法正则命中应过滤", filtered.any { it.text == "打卡999" })
        assertFalse("UID 黑名单应过滤", filtered.any { it.uid == 999L })
        assertFalse("纯表情应过滤", filtered.any { it.text == "[大笑]" })
        assertFalse("纯符号应过滤", filtered.any { it.text == "???..." })

        val burstNormal = filtered.filter { it.atMillis in 5_000L..5_999L && it.kind != DanmakuKind.SUPER_CHAT }
        val burstSc = filtered.filter { it.atMillis in 5_000L..5_999L && it.kind == DanmakuKind.SUPER_CHAT }
        assertEquals("高能 1 秒窗普通弹幕应严格限流至 3 条", 3, burstNormal.size)
        assertEquals("2 条 SC 必须完全豁免每秒密度限流", 2, burstSc.size)

        // 密度直方图与过滤后的弹幕严格同源
        val buckets = densityBuckets(
            timestamps = filtered.map { it.atMillis },
            totalMillis = 10_000L,
            targetBucketCount = 10,
        )
        assertEquals(filtered.size, buckets.sumOf { it.count })

        // 验证 sliceDanmakuForClip 支持按 speedFactor 调整回溯窗口
        val slowTravel = DanmakuLayout.travelMillisFor(0.6f) // ~13333ms
        val fastTravel = DanmakuLayout.travelMillisFor(1.6f) // 5000ms
        val clipItems = listOf(DanmakuItem(10_000L, "切入前滚入", "u", 1L, DanmakuKind.CHAT))
        assertEquals(
            1,
            sliceDanmakuForClip(clipItems, startMs = 20_000L, endMs = 30_000L, includeNormal = true, includeSuperChat = false, travelMillis = slowTravel).size,
        )
        assertEquals(
            0,
            sliceDanmakuForClip(clipItems, startMs = 20_000L, endMs = 30_000L, includeNormal = true, includeSuperChat = false, travelMillis = fastTravel).size,
        )
    }

    @Test
    fun `ClipConfirmDialog 勾选烧录弹幕时展示 1比1 同步实时摘要`() {
        val style = DanmakuStyleConfig(fontScale = 1.25f, opacity = 0.75f, areaRatio = 0.50f, speedFactor = 1.25f)
        val filter = DanmakuFilterConfig(blockedKeywords = listOf("剧透"), maxPerSecond = 20)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(760, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    ClipConfirmDialog(
                        label = "高光切片",
                        ranges = listOf(ClipRange(10_000L, 45_000L)),
                        burnDanmaku = true,
                        hasDanmaku = true,
                        onBurnChange = {},
                        onRemove = {},
                        onDismiss = {},
                        onStart = {},
                        danmakuStyle = style,
                        danmakuFilter = filter,
                    )
                }
            }.use { scene ->
                scene.render()
                val texts = allTexts(scene)
                assertTrue(texts.any { it.contains("字号 125%") && it.contains("透明度 75%") && it.contains("与预览 1:1 一致") })
                assertTrue(texts.any { it.contains("关键词 1 项") && it.contains("SC 豁免") })
            }
        }
    }

    @Test
    fun `WebSuperChatStack 1比1 还原 B站网页版双行头像卡片并支持头像缓存与首字占位`() = runBlocking {
        val tempAvatarDir = java.nio.file.Files.createTempDirectory("web_sc_avatar_test").toFile()
        val prevOverride = EmoteImages.avatarCacheDirOverride
        EmoteImages.avatarCacheDirOverride = tempAvatarDir
        val faceUrl = "https://i0.hdslb.com/bfs/face/web_sc_50_test_${System.nanoTime()}.png"

        try {
            // 生成带辨识度环形图案的头像 PNG 预置进独立头像缓存
            val avatarBytes = org.jetbrains.skia.Surface.makeRaster(
                org.jetbrains.skia.ImageInfo(96, 96, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL),
            ).use { surface ->
                val c = surface.canvas
                c.clear(0xFFFB7299.toInt()) // B站粉底
                org.jetbrains.skia.Paint().use { p ->
                    p.isAntiAlias = true
                    p.color = 0xFFFFFFFF.toInt()
                    c.drawCircle(48f, 38f, 16f, p)
                    c.drawCircle(48f, 76f, 26f, p)
                }
                surface.makeImageSnapshot().use { it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes }
            }
            File(tempAvatarDir, EmoteImages.cacheName(faceUrl)).writeBytes(avatarBytes)
            EmoteImages.preloadProgressiveAvatars(listOf(faceUrl), cacheDir = tempAvatarDir) {}

            val scCards = listOf(
                // 上：30元（price=0 兜底 300电池）+ 无头像 URL（首字圆形占位）
                DanmakuItem(
                    atMillis = 1_000L,
                    text = "无头像时展示同色调首字圆形占位，金额<=0按30元兜底显示300电池",
                    user = "林深见鹿",
                    uid = 101L,
                    kind = DanmakuKind.SUPER_CHAT,
                    price = 0,
                    holdMillis = 60_000L,
                ),
                // 中：50元（1:1 参考图档位 #DBFFFD + #427D9E + 真实头像 + 500电池）
                DanmakuItem(
                    atMillis = 2_000L,
                    text = "谢谢主播今晚的精彩直播！这段高能操作真的太帅了，50元醒目留言两行折行省略测试超长正文溢出末尾省略号效果",
                    user = "西瓜直播头号大舰长用户名超长省略测试",
                    uid = 102L,
                    kind = DanmakuKind.SUPER_CHAT,
                    price = 50,
                    holdMillis = 60_000L,
                    userFaceUrl = faceUrl,
                ),
                // 下：1000元（#FFD8D8 + #E54D4D + 10000电池）
                DanmakuItem(
                    atMillis = 3_000L,
                    text = "10000电池支持一波，排面拉满！",
                    user = "Apex榜一",
                    uid = 103L,
                    kind = DanmakuKind.SUPER_CHAT,
                    price = 1000,
                    holdMillis = 60_000L,
                    userFaceUrl = faceUrl,
                ),
            )

            SwingUtilities.invokeAndWait {
                val frame = ImageBitmap(640, 360).also { bmp ->
                    val paint = Paint()
                    Canvas(bmp).apply {
                        paint.color = Color(0xFF141821)
                        drawRect(Rect(0f, 0f, 640f, 360f), paint)
                        paint.color = Color(0xFF1E2634)
                        drawRect(Rect(0f, 180f, 640f, 360f), paint)
                    }
                }
                TypographyScene(IntSize(1280, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF101218))) {
                            PlayerSurface(
                                frame = frame,
                                media = MediaInfo(1280, 720, 60.0, 60_000L, true, true, "h264", "aac"),
                                positionMillis = 4_000L,
                                danmaku = scCards,
                                danmakuEnabled = true,
                                danmakuStyle = DanmakuStyleConfig(opacity = 1.0f),
                                mirror = PlaybackMirrorMode.NORMAL,
                                rotation = PlaybackRotation.ROTATION_0,
                                zoom = PlaybackZoomLevel.ZOOM_100,
                                nightFilter = PlaybackNightFilter.OFF,
                                warmFilter = PlaybackWarmFilter.OFF,
                                resizeMode = PlaybackResizeMode.FIT,
                                modifier = Modifier.fillMaxSize(),
                            )
                            SuperChatOverlay(
                                items = scCards,
                                videoWidth = 1280,
                                videoHeight = 720,
                                positionMillis = 4_000L,
                                style = DanmakuStyleConfig(opacity = 1.0f),
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val shot = scene.snapshot()
                    saveCaptureIfRequested(shot, "web-sc-card-verify.png")
                    System.getProperty("sc.verify.capture")?.takeIf { it.isNotBlank() }?.let { path ->
                        val outFile = File(path)
                        outFile.parentFile?.mkdirs()
                        ImageIO.write(shot, "png", outFile)
                    }

                    val texts = allTexts(scene)
                    assertTrue("应显示 300电池（price<=0 兜底）", "300电池" in texts)
                    assertTrue("应显示 500电池", "500电池" in texts)
                    assertTrue("应显示 10000电池", "10000电池" in texts)
                    assertFalse("不应再出现旧 ¥ 价格格式", texts.any { it.contains("¥") })
                    assertFalse("不应出现交互式三点假按钮", texts.any { it == "⋮" || it == "•••" || it == "..." })

                    // 验证 50 元卡片顶栏 #DBFFFD、正文 #427D9E 与圆形头像粉底像素均真实绘制在左下区域
                    var hasHeaderCyan = false
                    var hasBodyTeal = false
                    var hasAvatarPink = false
                    for (y in 280 until 710) {
                        for (x in 15 until 320) {
                            val rgb = shot.getRGB(x, y)
                            val r = (rgb ushr 16) and 0xFF
                            val g = (rgb ushr 8) and 0xFF
                            val b = rgb and 0xFF
                            if (r in 205..232 && g >= 242 && b >= 240) hasHeaderCyan = true
                            if (r in 55..80 && g in 112..138 && b in 145..172) hasBodyTeal = true
                            if (r >= 235 && g in 95..135 && b in 135..175) hasAvatarPink = true
                        }
                    }
                    assertTrue("50元卡片应绘制 #DBFFFD 浅色顶栏", hasHeaderCyan)
                    assertTrue("50元卡片应绘制 #427D9E 深色正文/边框", hasBodyTeal)
                    assertTrue("50元卡片应绘制真实圆形头像", hasAvatarPink)
                }
            }
        } finally {
            EmoteImages.avatarCacheDirOverride = prevOverride
            tempAvatarDir.deleteRecursively()
        }
    }
}
