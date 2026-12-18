package com.liverec.desktop.ui.alert

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Insets
import java.awt.Rectangle
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
class LiveAlertPopupTest {

    private fun streamer(
        id: String = "test-streamer",
        platform: PlatformId = PlatformId.BILIBILI,
        displayName: String = "测试主播",
        startAtMillis: Long = 0L,
    ) = Streamer(
        id = id,
        platform = platform,
        roomInput = "12345",
        roomId = "12345",
        displayName = displayName,
        lastLiveStartAtMillis = startAtMillis,
    )

    @Test
    fun testBoundsCalculation() {
        val bounds = Rectangle(0, 0, 1920, 1080)
        val insets = Insets(0, 0, 48, 0)
        val toast = LiveAlertPopupManager.calculateToastBounds(bounds, insets, 360, 138, 16)
        assertEquals(1544, toast.x)
        assertEquals(878, toast.y)
        assertEquals(360, toast.width)
        assertEquals(138, toast.height)
    }

    @Test
    fun testDismissCleansUp() {
        val s = streamer()
        // Verify dismiss can be called safely even when no dialogs are active
        LiveAlertPopupManager.dismiss(s)
        LiveAlertPopupManager.dismissAll()
        LiveAlertPopupManager.forgetDismissals(listOf(s.id))
    }

    // ──────────────────────── 场次记账 ────────────────────────

    @Test
    fun `B站换场次后自动重新可弹`() {
        // 有开播时间时，场次键能自己区分两场直播
        val first = streamer(startAtMillis = 1_000L)
        LiveAlertPopupManager.markSessionDismissed(first)
        assertTrue(LiveAlertPopupManager.isSessionDismissed(first))

        val next = first.copy(lastLiveStartAtMillis = 2_000L)
        assertFalse("新场次不该沿用上一场的已关闭记账", LiveAlertPopupManager.isSessionDismissed(next))
    }

    @Test
    fun `没有开播时间的平台 场次结束后忘掉记账 下一场还会提醒`() {
        // 抖音/虎牙/斗鱼/快手 的 LiveState.Living() 不带开播时间，
        // lastLiveStartAtMillis 恒为 0 —— 场次键区分不了两场直播。
        // 若不在下播时清掉，用户点过一次 × 之后这个房间本次运行内再也不会提醒。
        val s = streamer(platform = PlatformId.DOUYU)
        LiveAlertPopupManager.markSessionDismissed(s)
        assertTrue(LiveAlertPopupManager.isSessionDismissed(s))

        LiveAlertPopupManager.forgetDismissals(listOf(s.id))
        assertFalse("下播后记账没清掉，下一场直播不会再提醒", LiveAlertPopupManager.isSessionDismissed(s))
    }

    @Test
    fun `忘掉记账只影响点名的房间`() {
        val a = streamer(id = "a")
        val b = streamer(id = "b")
        LiveAlertPopupManager.markSessionDismissed(a)
        LiveAlertPopupManager.markSessionDismissed(b)

        LiveAlertPopupManager.forgetDismissals(listOf("a"))

        assertFalse(LiveAlertPopupManager.isSessionDismissed(a))
        assertTrue("b 没在下播名单里，记账不该被连带清掉", LiveAlertPopupManager.isSessionDismissed(b))

        LiveAlertPopupManager.forgetDismissals(listOf("b"))
    }

    // ──────────────────────── 透明浮空几何与指针跟随 ────────────────────────

    @Test
    fun testFloatingBoundsAndStacking() {
        val screen = Rectangle(0, 0, 1920, 1080)
        val insets = Insets(30, 0, 48, 0)

        // 支持逐像素透明时预留投影缓冲，并发堆叠窗体零重叠
        val b0 = LiveAlertPopupManager.calculateFloatingToastBounds(screen, insets, stackIndex = 0, supportsTranslucency = true)
        val b1 = LiveAlertPopupManager.calculateFloatingToastBounds(screen, insets, stackIndex = 1, supportsTranslucency = true)
        assertEquals(FLOATING_WINDOW_WIDTH, b0.width)
        assertEquals(FLOATING_WINDOW_HEIGHT, b0.height)
        assertEquals(1920 - FLOATING_WINDOW_WIDTH - 4, b0.x)
        assertEquals(1080 - 48 - FLOATING_WINDOW_HEIGHT - 4, b0.y)
        assertEquals(b0.x, b1.x)
        assertEquals(FLOATING_WINDOW_HEIGHT, b0.y - b1.y)

        val clamped = LiveAlertPopupManager.calculateFloatingToastBounds(screen, insets, stackIndex = 50, supportsTranslucency = true)
        assertEquals(screen.y + insets.top + 4, clamped.y)

        // 不支持透明时的紧凑降级模式
        val opaque0 = LiveAlertPopupManager.calculateFloatingToastBounds(screen, insets, stackIndex = 0, supportsTranslucency = false)
        val opaque1 = LiveAlertPopupManager.calculateFloatingToastBounds(screen, insets, stackIndex = 1, supportsTranslucency = false)
        assertEquals(FLOATING_CARD_WIDTH, opaque0.width)
        assertEquals(FLOATING_CARD_HEIGHT, opaque0.height)
        assertEquals(FLOATING_CARD_HEIGHT + 12, opaque0.y - opaque1.y)
    }

    @Test
    fun testCloseFallbackZoneCoordinates() {
        // 透明模式下卡片右上角关闭区减去右侧 14px / 顶部 10px 阴影缓冲
        assertTrue(LiveAlertPopupManager.isInCloseFallbackZone(380, 30, FLOATING_WINDOW_WIDTH, supportsTranslucency = true))
        assertFalse(LiveAlertPopupManager.isInCloseFallbackZone(410, 30, FLOATING_WINDOW_WIDTH, supportsTranslucency = true))
        assertFalse(LiveAlertPopupManager.isInCloseFallbackZone(380, 4, FLOATING_WINDOW_WIDTH, supportsTranslucency = true))
        assertFalse(LiveAlertPopupManager.isInCloseFallbackZone(200, 30, FLOATING_WINDOW_WIDTH, supportsTranslucency = true))
        assertFalse(LiveAlertPopupManager.isInCloseFallbackZone(380, 125, FLOATING_WINDOW_WIDTH, supportsTranslucency = true))

        // 非透明降级模式下直接对齐右边缘与顶边缘
        assertTrue(LiveAlertPopupManager.isInCloseFallbackZone(366, 20, FLOATING_CARD_WIDTH, supportsTranslucency = false))
        assertFalse(LiveAlertPopupManager.isInCloseFallbackZone(366, 120, FLOATING_CARD_WIDTH, supportsTranslucency = false))
    }

    @Test
    fun testContinuousPointerGlideAndStaticMode() {
        val s = streamer(id = "alert-glide-1", platform = PlatformId.BILIBILI, displayName = "罗太又破防了")
        val avatar = createPortraitBitmap(subjectR = 92, subjectG = 114, subjectB = 214, whiteBackdrop = true)

        fun renderAndGlide(allowMotion: Boolean): Boolean {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(FLOATING_WINDOW_WIDTH, FLOATING_WINDOW_HEIGHT, Density(1f)) {
                    LiveRecDesktopTheme(isDark = false) {
                        LiveAlertPopupCard(
                            streamer = s,
                            onRecord = {},
                            onOpenBrowser = {},
                            onClose = {},
                            floatingCanvas = true,
                            allowMotion = allowMotion,
                            allowDiskAvatarLookup = false,
                            previewBitmap = avatar,
                            previewLiveTitle = "我吃好了 · 深夜杂谈",
                        )
                    }
                }
            }

            fun frame(timeNanos: Long): IntArray {
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(timeNanos).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bitmap = ImageIO.read(data.bytes.inputStream())
                            pixels = bitmap.getRGB(
                                0,
                                0,
                                FLOATING_WINDOW_WIDTH,
                                FLOATING_WINDOW_HEIGHT,
                                null,
                                0,
                                FLOATING_WINDOW_WIDTH,
                            )
                        }
                    }
                }
                return pixels
            }

            var t = 1_000_000_000L
            fun advanceFrames(count: Int = 10) {
                repeat(count) {
                    t += 32_000_000L
                    frame(t)
                }
            }

            return try {
                // 等待浮入与一次性扫光完结，纯测连续悬停指针追光
                advanceFrames(26)
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Enter, Offset(72f, 84f))
                    scene.sendPointerEvent(PointerEventType.Move, Offset(72f, 84f))
                }
                advanceFrames(8)
                t += 32_000_000L
                val leftHover = frame(t)

                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(290f, 92f))
                }
                advanceFrames(8)
                t += 32_000_000L
                val rightHover = frame(t)
                !leftHover.contentEquals(rightHover)
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }

        assertTrue("开启交互动效时指针滑过卡片应持续更新追光与视差", renderAndGlide(allowMotion = true))
        assertFalse("关闭动效时悬浮提醒卡片应保持像素静止", renderAndGlide(allowMotion = false))
    }

    @Test
    fun testIdleAmbientMotionAfterArrivalAndStaticWhenDisabled() {
        val s = streamer(id = "alert-idle-1", platform = PlatformId.DOUYIN, displayName = "飞天狙")
        val avatar = createPortraitBitmap(subjectR = 0, subjectG = 194, subjectB = 188, whiteBackdrop = false)

        fun idleAfterArrivalDiffers(allowMotion: Boolean): Boolean {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(FLOATING_WINDOW_WIDTH, FLOATING_WINDOW_HEIGHT, Density(1f)) {
                    LiveRecDesktopTheme(isDark = true) {
                        LiveAlertPopupCard(
                            streamer = s,
                            onRecord = {},
                            onOpenBrowser = {},
                            onClose = {},
                            floatingCanvas = true,
                            allowMotion = allowMotion,
                            allowDiskAvatarLookup = false,
                            previewBitmap = avatar,
                            previewLiveTitle = "常驻微动效验证",
                        )
                    }
                }
            }
            fun frame(timeNanos: Long): IntArray {
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(timeNanos).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bitmap = ImageIO.read(data.bytes.inputStream())
                            pixels = bitmap.getRGB(
                                0,
                                0,
                                FLOATING_WINDOW_WIDTH,
                                FLOATING_WINDOW_HEIGHT,
                                null,
                                0,
                                FLOATING_WINDOW_WIDTH,
                            )
                        }
                    }
                }
                return pixels
            }
            return try {
                // 先推进过一次性弹出与扫光期（>1s），再在不移动鼠标的情况下采样 1.8s 后的画面
                var t = 1_000_000_000L
                repeat(35) {
                    t += 40_000_000L
                    frame(t)
                }
                val f1 = frame(t + 100_000_000L)
                val f2 = frame(t + 1_900_000_000L)
                !f1.contentEquals(f2)
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }

        assertTrue("开播提醒弹窗在静止态应保持常驻 3D 流光微动效", idleAfterArrivalDiffers(allowMotion = true))
        assertFalse("关闭动效时开播提醒弹窗静止态必须保持完全静止", idleAfterArrivalDiffers(allowMotion = false))
    }

    @Test
    fun renderLiveAlertPopupCaptures() {
        val whiteBackdropAvatar = createPortraitBitmap(subjectR = 92, subjectG = 114, subjectB = 214, whiteBackdrop = true)
        val douyinAvatar = createPortraitBitmap(subjectR = 0, subjectG = 194, subjectB = 188, whiteBackdrop = false)

        val alerts = listOf(
            Triple(
                streamer(id = "cap-bili", platform = PlatformId.BILIBILI, displayName = "罗太又破防了"),
                whiteBackdropAvatar,
                "我吃好了 · 深夜闲聊点歌台",
            ),
            Triple(
                streamer(id = "cap-dy", platform = PlatformId.DOUYIN, displayName = "飞天狙想要努力变胖"),
                douyinAvatar,
                "巅峰赛冲分中 · 欢迎进直播间",
            ),
            Triple(
                streamer(id = "cap-hy", platform = PlatformId.HUYA, displayName = "寅子大表哥"),
                null,
                "主线推进中 · 今晚不通关不下播",
            ),
        )

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                val backdropColors = if (dark) {
                    listOf(Color(0xFF141824), Color(0xFF0E1017))
                } else {
                    listOf(Color(0xFFE9EDF5), Color(0xFFDDE4F0))
                }
                TypographyScene(IntSize(460, 560), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.verticalGradient(backdropColors))
                                .padding(horizontal = 22.dp, vertical = 13.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                alerts.forEach { (s, bmp, title) ->
                                    Box(modifier = Modifier.size(FLOATING_WINDOW_WIDTH.dp, FLOATING_WINDOW_HEIGHT.dp)) {
                                        LiveAlertPopupCard(
                                            streamer = s,
                                            onRecord = {},
                                            onOpenBrowser = {},
                                            onClose = {},
                                            floatingCanvas = true,
                                            allowMotion = true,
                                            allowDiskAvatarLookup = false,
                                            previewBitmap = bmp,
                                            previewLiveTitle = title,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    // 将鼠标停在中间卡片，验证悬停微抬、双色流光边与底部按钮无溢出行
                    scene.hover(230, 270)
                    scene.capture(if (dark) "live-alert-floating-dark.png" else "live-alert-floating-light.png")
                    for (name in listOf("罗太又破防了", "飞天狙想要努力变胖", "寅子大表哥")) {
                        val layout = scene.layout(name)
                        val diag = "label='$name' size=${layout.size} mp=${layout.multiParagraph.width}x${layout.multiParagraph.height} ellipsized=${layout.isLineEllipsized(0)}"
                        assertFalse(diag, layout.hasVisualOverflow)
                        assertFalse(diag, layout.isLineEllipsized(0))
                    }
                }
            }
        }
    }

    private fun createPortraitBitmap(
        subjectR: Int,
        subjectG: Int,
        subjectB: Int,
        whiteBackdrop: Boolean,
    ): ImageBitmap {
        val w = 64
        val h = 64
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val dx = (x - 32) / 18f
                val dy = (y - 30) / 22f
                val inSubject = dx * dx + dy * dy <= 1.0f || (x in 16..48 && y in 42..60)
                if (inSubject) {
                    val shade = 0.85f + 0.15f * (1f - y / h.toFloat())
                    bytes[idx] = (subjectB * shade).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 1] = (subjectG * shade).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 2] = (subjectR * shade).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 3] = 255.toByte()
                } else if (whiteBackdrop) {
                    bytes[idx] = 255.toByte()
                    bytes[idx + 1] = 255.toByte()
                    bytes[idx + 2] = 255.toByte()
                    bytes[idx + 3] = 255.toByte()
                } else {
                    bytes[idx] = (subjectB * 0.45f).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 1] = (subjectG * 0.45f).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 2] = (subjectR * 0.45f).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 3] = 255.toByte()
                }
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }
}
