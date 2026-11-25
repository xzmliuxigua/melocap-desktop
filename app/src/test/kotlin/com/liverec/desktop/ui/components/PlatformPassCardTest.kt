package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.MonitorRowModel
import com.liverec.desktop.ui.screens.MonitorUiStatus
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
class PlatformPassCardTest {

    @Test
    fun `extractDominantAvatarColor ignores white background and preserves rich hue`() {
        val fallback = Color(0xFF1565C0)
        // Pure white + dark slate indigo pixels -> ignores white, keeps indigo hue
        val whiteAndIndigo = IntArray(400) { idx ->
            if (idx < 280) 0xFFFFFFFF.toInt() else 0xFF3E4570.toInt()
        }
        val indigoExtracted = extractDominantAvatarColor(whiteAndIndigo, fallback)
        assertTrue("Extracted color should emphasize blue channel over red for slate indigo", indigoExtracted.blue > indigoExtracted.red)
        assertTrue("Extracted color should not be near-white", indigoExtracted.red < 0.7f && indigoExtracted.green < 0.7f)

        // 70% sky blue + 30% warm yellow -> picks dominant sky blue instead of grayish mix
        val skyAndYellow = IntArray(400) { idx ->
            if (idx < 280) 0xFF42A5F5.toInt() else 0xFFFDD835.toInt()
        }
        val skyExtracted = extractDominantAvatarColor(skyAndYellow, fallback)
        assertTrue("Dominant hue bucket must select sky blue over yellow", skyExtracted.blue > skyExtracted.red)

        // Empty / all-transparent / all-white falls back gracefully
        assertEquals(fallback, extractDominantAvatarColor(IntArray(0), fallback))
        assertEquals(fallback, extractDominantAvatarColor(IntArray(100) { 0x00FF0000 }, fallback))
        assertEquals(fallback, extractDominantAvatarColor(IntArray(100) { 0xFFFFFFFF.toInt() }, fallback))
    }

    @Test
    fun `continuous pointer glide updates glow and stops cleanly when motion is disabled`() {
        val s = Streamer(
            id = "glide-1",
            platform = PlatformId.BILIBILI,
            roomInput = "21919321",
            roomId = "21919321",
            displayName = "HiiroVTuber",
        )
        val syntheticAvatar = createSyntheticPortraitBitmap()
        val row = MonitorRowModel(
            streamer = s,
            roomStatus = RoomStatus(s.id, MonitorPhase.WAITING, note = "未开播"),
            uiStatus = MonitorUiStatus.Offline,
            activeRecording = false,
            searchableText = s.displayName,
        )

        fun renderAndGlide(allowMotion: Boolean): Boolean {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(380, 200, Density(1f)) {
                    LiveRecDesktopTheme(isDark = false) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(12.dp)) {
                            PlatformPassCard(
                                row = row,
                                label = "HiiroVTuber",
                                entry = null,
                                session = null,
                                allowMotion = allowMotion,
                                selected = false,
                                restoreFocus = false,
                                onFocusRestored = {},
                                onDetails = {},
                                onAction = {},
                                allowDiskAvatarLookup = false,
                                previewBitmap = syntheticAvatar,
                            )
                        }
                    }
                }
            }
            fun frame(timeNanos: Long): IntArray {
                lateinit var pixels: IntArray
                SwingUtilities.invokeAndWait {
                    scene.render(timeNanos).use { image ->
                        image.encodeToData()!!.use { data ->
                            val bitmap = ImageIO.read(data.bytes.inputStream())
                            pixels = bitmap.getRGB(0, 0, 380, 200, null, 0, 380)
                        }
                    }
                }
                return pixels
            }
            var t = 1_000_000_000L
            fun advanceFrames() {
                repeat(10) {
                    t += 32_000_000L
                    frame(t)
                }
            }
            return try {
                advanceFrames()
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Enter, Offset(55f, 34f))
                    scene.sendPointerEvent(PointerEventType.Move, Offset(55f, 34f))
                }
                advanceFrames()
                t += 32_000_000L
                val leftHover = frame(t)

                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(245f, 34f))
                }
                advanceFrames()
                t += 32_000_000L
                val rightHover = frame(t)
                !leftHover.contentEquals(rightHover)
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }

        assertTrue("Pointer movement across card must continuously update visual glow/tilt", renderAndGlide(allowMotion = true))
        assertFalse("Disabled motion must keep pointer card visuals static", renderAndGlide(allowMotion = false))
    }

    @Test
    fun `render pass card showcase captures with synthetic photo and fallback in light and dark themes`() {
        val syntheticAvatar = createSyntheticPortraitBitmap()
        assertEquals(64, syntheticAvatar.width)

        val streamers = listOf(
            Streamer(id = "p1", platform = PlatformId.BILIBILI, roomInput = "21919321", roomId = "21919321", displayName = "HiiroVTuber"),
            Streamer(id = "p2", platform = PlatformId.HUYA, roomInput = "21669525", roomId = "21669525", displayName = "雨说体育徐静雨"),
            Streamer(id = "p3", platform = PlatformId.DOUYIN, roomInput = "23197314", roomId = "23197314", displayName = "飞天狙想要努力变胖", autoRecord = false),
            Streamer(id = "p4", platform = PlatformId.XIAOHONGSHU, roomInput = "5705212028", roomId = "5705212028", displayName = "Amandaa"),
        )
        val statuses = mapOf(
            "p1" to RoomStatus("p1", MonitorPhase.RECORDING),
            "p2" to RoomStatus("p2", MonitorPhase.RECORDING),
            "p3" to RoomStatus("p3", MonitorPhase.WATCH_ONLY),
            "p4" to RoomStatus("p4", MonitorPhase.WAITING, note = "未开播"),
        )
        val sessions = listOf(
            RecordingSession(
                key = streamers[0].sessionKey,
                platform = PlatformId.BILIBILI,
                roomInput = "21919321",
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(outputDurationMillis = 5_058_000L, kbps = 8400, bytesTotal = 4_200_000_000L),
            ),
            RecordingSession(
                key = streamers[1].sessionKey,
                platform = PlatformId.HUYA,
                roomInput = "21669525",
                phase = Phase.RECORDING,
                qualityLabel = "蓝光",
                stats = RecorderStats(outputDurationMillis = 2_825_000L, kbps = 6800, bytesTotal = 2_100_000_000L),
            ),
        )
        val directory = mapOf(
            streamers[0].sessionKey to RoomDirectory.Entry("来了 · 深夜歌回点歌台", "HiiroVTuber", fetchedAtMillis = System.currentTimeMillis()),
            streamers[1].sessionKey to RoomDirectory.Entry("崩坏星穹铁道 · 高难解说", "徐静雨", fetchedAtMillis = System.currentTimeMillis()),
        )

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1280, 820), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Column(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MonitorWorkbench(
                                streamers = streamers,
                                statuses = statuses,
                                activeSessions = sessions,
                                directory = directory,
                                config = MonitorConfig(),
                                isMonitoring = true,
                                allowRecordingPulse = false,
                                onAdd = {},
                                onBatchCheck = {},
                                onManualRecord = {},
                                onSniffer = {},
                                onToggleScheduling = {},
                                onRoomAction = { _, _ -> },
                                onOpenSettings = {},
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val cardHeights = listOf("p1", "p2", "p3", "p4").map { id ->
                        scene.semanticsNodes()
                            .single { it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-row:$id" }
                            .size.height
                    }.distinct()
                    assertEquals("All pass cards must share identical fixed height regardless of status", 1, cardHeights.size)
                    scene.capture(if (dark) "pass-card-showcase-dark.png" else "pass-card-showcase-light.png")
                }

                // 验证真实图片位图在浅/深色卡片左半边的融合过渡与白底防刺眼遮罩
                TypographyScene(IntSize(820, 220), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Row(
                            modifier = Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PlatformPassCard(
                                row = MonitorRowModel(streamers[0], statuses["p1"]!!, MonitorUiStatus.Recording, true, streamers[0].displayName),
                                label = streamers[0].displayName,
                                entry = directory[streamers[0].sessionKey],
                                session = sessions[0],
                                allowMotion = true,
                                selected = true,
                                restoreFocus = false,
                                onFocusRestored = {},
                                onDetails = {},
                                onAction = {},
                                allowDiskAvatarLookup = false,
                                previewBitmap = syntheticAvatar,
                                modifier = Modifier.weight(1f),
                            )
                            PlatformPassCard(
                                row = MonitorRowModel(streamers[3], statuses["p4"]!!, MonitorUiStatus.Offline, false, streamers[3].displayName),
                                label = streamers[3].displayName,
                                entry = null,
                                session = null,
                                allowMotion = true,
                                selected = false,
                                restoreFocus = false,
                                onFocusRestored = {},
                                onDetails = {},
                                onAction = {},
                                allowDiskAvatarLookup = false,
                                previewBitmap = null,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.hover(145, 92)
                    scene.capture(if (dark) "pass-card-photo-dark.png" else "pass-card-photo-light.png")
                }
            }
        }
    }

    private fun createSyntheticPortraitBitmap(): ImageBitmap {
        val w = 64
        val h = 64
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                // BGRA premultiplied
                val inSubject = x in 14..50 && y in 12..56
                if (inSubject) {
                    bytes[idx] = 114.toByte()     // B
                    bytes[idx + 1] = 92.toByte()  // G
                    bytes[idx + 2] = 214.toByte() // R
                    bytes[idx + 3] = 255.toByte() // A
                } else {
                    bytes[idx] = 255.toByte()
                    bytes[idx + 1] = 255.toByte()
                    bytes[idx + 2] = 255.toByte()
                    bytes[idx + 3] = 255.toByte()
                }
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }

    @Test
    fun `ghost buttons keep transparent background and hover wash never flashes dark mid-transition`() {
        val pinkCardBg = Color(0xFFFFE5EE)
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(360, 140, Density(1f)) {
                LiveRecDesktopTheme(isDark = false) {
                    Column(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(70.dp)
                                .background(pinkCardBg)
                                .padding(horizontal = 16.dp),
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.CenterStart),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DesktopGhostButton(
                                    onClick = {},
                                    modifier = Modifier.width(120.dp),
                                ) { Text("在浏览器中打开") }
                                DesktopTonalButton(
                                    onClick = {},
                                    modifier = Modifier.width(96.dp),
                                ) { Text("自动录制") }
                            }
                        }
                        val rowInteraction = remember { MutableInteractionSource() }
                        val rowHovered by rowInteraction.collectIsHoveredAsState()
                        val rowWash = animateHoverWash(hovered = rowHovered)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(70.dp)
                                .background(Color.White)
                                .background(rowWash)
                                .hoverable(rowInteraction)
                                .clickable(interactionSource = rowInteraction, indication = null, onClick = {}),
                        )
                    }
                }
            }
        }
        fun pixelAt(timeNanos: Long, x: Int, y: Int): Int {
            var argb = 0
            SwingUtilities.invokeAndWait {
                scene.render(timeNanos).use { image ->
                    image.encodeToData()!!.use { data ->
                        val bitmap = ImageIO.read(data.bytes.inputStream())
                        argb = bitmap.getRGB(x, y)
                    }
                }
            }
            return argb
        }
        fun red(argb: Int) = (argb ushr 16) and 0xFF
        fun green(argb: Int) = (argb ushr 8) and 0xFF

        try {
            var t = 1_000_000_000L
            repeat(3) { t += 16_000_000L; pixelAt(t, 18, 21) }

            val ghostRest = pixelAt(t, 28, 21)
            val tonalRest = pixelAt(t, 156, 21)
            val rowRest = pixelAt(t, 50, 105)
            assertEquals("Ghost button rest must expose pink card background", 0xFFFFE5EE.toInt(), ghostRest)
            assertTrue("Tonal button must blend pink hue rather than flat gray", red(tonalRest) - green(tonalRest) > 15)
            assertEquals("White list row must rest pure white", 0xFFFFFFFF.toInt(), rowRest)

            // Hover ghost button -> must NOT draw a gray box
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Enter, Offset(60f, 35f))
                scene.sendPointerEvent(PointerEventType.Move, Offset(60f, 35f))
            }
            repeat(12) { t += 16_000_000L; pixelAt(t, 28, 21) }
            assertEquals("Ghost button hover must stay transparent without a gray box", 0xFFFFE5EE.toInt(), pixelAt(t, 28, 21))

            // Hover tonal button -> translucent frosted tint darkens subtly while keeping pink harmony
            SwingUtilities.invokeAndWait { scene.sendPointerEvent(PointerEventType.Move, Offset(190f, 35f)) }
            repeat(12) { t += 16_000_000L; pixelAt(t, 156, 21) }
            val tonalHover = pixelAt(t, 156, 21)
            assertTrue("Tonal hover must visibly deepen subtly", red(tonalHover) < red(tonalRest))
            assertTrue("Tonal hover must keep card hue harmony", red(tonalHover) - green(tonalHover) > 15)

            // Hover white row -> capture every frame through transition to guarantee zero dark midpoint flash
            SwingUtilities.invokeAndWait { scene.sendPointerEvent(PointerEventType.Move, Offset(50f, 105f)) }
            val rowTransitionReds = mutableListOf<Int>()
            repeat(12) {
                t += 16_000_000L
                rowTransitionReds += red(pixelAt(t, 50, 105))
            }
            val settledRed = rowTransitionReds.last()
            assertTrue("Row hover wash should gently darken from white (255 -> $settledRed)", settledRed in 238..250)
            for (r in rowTransitionReds) {
                assertTrue(
                    "Row transition frame R=$r dipped darker than settled R=$settledRed (frames=$rowTransitionReds)",
                    r >= settledRed - 1 && r <= 255,
                )
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}
