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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.typographyCaptureName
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
import org.junit.Assert.assertNotNull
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
    fun `idle pass card subtly animates without pointer input and stays static when disabled`() {
        val s = Streamer(
            id = "idle-1",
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

        fun idleFramesDiffer(allowMotion: Boolean): Boolean {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(380, 200, Density(1f)) {
                    LiveRecDesktopTheme(isDark = true) {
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
            return try {
                frame(1_000_000_000L) // warmup
                val f1 = frame(1_200_000_000L)
                val f2 = frame(3_000_000_000L) // +1.8s later, no pointer ever enters
                !f1.contentEquals(f2)
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }

        assertTrue("Idle pass card must gently animate when allowMotion=true", idleFramesDiffer(allowMotion = true))
        assertFalse("Idle pass card must stay pixel-static when allowMotion=false", idleFramesDiffer(allowMotion = false))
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
                    val showcaseNodes = scene.semanticsNodes()
                    val p1Card = showcaseNodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-row:p1" }
                    val p1Mark = showcaseNodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-mark:p1" }
                    assertTrue(
                        "Recording mark pill must anchor at top-right of card (markX=${p1Mark.positionInRoot.x}, cardX=${p1Card.positionInRoot.x}, width=${p1Card.size.width})",
                        p1Mark.positionInRoot.x > p1Card.positionInRoot.x + p1Card.size.width * 0.6f,
                    )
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

    @Test
    fun `pass card text column starts clear of avatar bleed and hides watermark during recording`() {
        val syntheticAvatar = createSyntheticPortraitBitmap()
        val douyin = Streamer(
            id = "c-douyin",
            platform = PlatformId.DOUYIN,
            roomInput = "web:2412345678901234",
            roomId = "web:2412345678901234",
            displayName = "无能的名（三角洲行动）",
            autoRecord = false,
        )
        val biliRec = Streamer(
            id = "c-bili",
            platform = PlatformId.BILIBILI,
            roomInput = "21919321",
            roomId = "21919321",
            displayName = "HiiroVTuber",
        )
        val channels = Streamer(
            id = "c-channels",
            platform = PlatformId.CHANNELS,
            roomInput = "aHR0cHM6Ly9leGFtcGxlLmNvbS9saXZl",
            roomId = "aHR0cHM6Ly9leGFtcGxlLmNvbS9saXZl",
            displayName = "视频号主播",
        )

        val rows = listOf(
            MonitorRowModel(
                douyin,
                RoomStatus(douyin.id, MonitorPhase.WATCH_ONLY, note = "已开播（设了只监控，不会自动录）"),
                MonitorUiStatus.WatchOnly,
                false,
                douyin.displayName,
            ),
            MonitorRowModel(biliRec, RoomStatus(biliRec.id, MonitorPhase.WAITING, note = "未开播"), MonitorUiStatus.Recording, true, biliRec.displayName),
            MonitorRowModel(channels, RoomStatus(channels.id, MonitorPhase.WAITING, note = "未开播"), MonitorUiStatus.Offline, false, channels.displayName),
        )
        val biliSession = RecordingSession(
            key = biliRec.sessionKey,
            platform = PlatformId.BILIBILI,
            roomInput = "21919321",
            phase = Phase.RECORDING,
            qualityLabel = "原画",
            stats = RecorderStats(outputDurationMillis = 5_058_000L, kbps = 8400, bytesTotal = 4_200_000_000L),
        )
        val entries = listOf(
            RoomDirectory.Entry("正在直播间超长标题测试排版对齐", douyin.displayName, fetchedAtMillis = System.currentTimeMillis()),
            RoomDirectory.Entry("来了！！！等会新衣服！！！！", "HiiroVTuber", fetchedAtMillis = System.currentTimeMillis()),
            RoomDirectory.Entry("视频号 / 自定义流", "视频号主播", fetchedAtMillis = System.currentTimeMillis()),
        )

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(472, 580), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            modifier = Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PlatformPassCard(
                                row = rows[0],
                                label = douyin.displayName,
                                entry = entries[0],
                                session = null,
                                allowMotion = false,
                                selected = false,
                                restoreFocus = false,
                                onFocusRestored = {},
                                onDetails = {},
                                onAction = {},
                                allowDiskAvatarLookup = false,
                                previewBitmap = syntheticAvatar,
                            )
                            PlatformPassCard(
                                row = rows[1],
                                label = biliRec.displayName,
                                entry = entries[1],
                                session = biliSession,
                                allowMotion = false,
                                selected = true,
                                restoreFocus = false,
                                onFocusRestored = {},
                                onDetails = {},
                                onAction = {},
                                allowDiskAvatarLookup = false,
                                previewBitmap = syntheticAvatar,
                            )
                            PlatformPassCard(
                                row = rows[2],
                                label = channels.displayName,
                                entry = entries[2],
                                session = null,
                                allowMotion = false,
                                selected = false,
                                restoreFocus = false,
                                onFocusRestored = {},
                                onDetails = {},
                                onAction = {},
                                allowDiskAvatarLookup = false,
                                previewBitmap = null,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val nodes = scene.semanticsNodes()
                    fun findTag(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

                    for (id in listOf(douyin.id, biliRec.id, channels.id)) {
                        val cardNode = findTag("monitor-row:$id")
                        val detailsNode = findTag("monitor-details:$id")
                        val detailsOffsetInCard = detailsNode.positionInRoot.x - cardNode.positionInRoot.x
                        assertTrue(
                            "Details text for $id must start in right half (>= 44% of ${cardNode.size.width}, was $detailsOffsetInCard)",
                            detailsOffsetInCard >= cardNode.size.width * 0.44f,
                        )
                        assertTrue(
                            "Details column for $id must fit vertically inside card (${detailsNode.positionInRoot.y + detailsNode.size.height} <= ${cardNode.positionInRoot.y + cardNode.size.height})",
                            detailsNode.positionInRoot.y + detailsNode.size.height <= cardNode.positionInRoot.y + cardNode.size.height,
                        )
                    }

                    val allTexts = nodes.flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertFalse("Split avatar half must stay unobstructed without LIVE overlay", allTexts.contains("LIVE"))
                    assertTrue("WatchOnly card must show 仅监听 pill", allTexts.contains("仅监听"))
                    assertTrue(
                        "WatchOnly card must omit redundant small caption",
                        allTexts.none { "设了只监控" in it || "不会自动录" in it },
                    )
                    assertTrue("Cards must keep platform badges", allTexts.containsAll(listOf("抖音", "B站", "视频号")))
                    assertTrue("Non-recording Douyin card must retain DOUYIN watermark", allTexts.contains("DOUYIN"))
                    assertTrue("Non-recording Channels card must retain Channels watermark", allTexts.contains("Channels"))
                    assertFalse("Recording card must hide bilibili watermark cleanly", allTexts.contains("bilibili"))

                    // Verify Douyin long roomId stays within the right half without watermark collision
                    val douyinCard = findTag("monitor-row:${douyin.id}")
                    val douyinDetails = findTag("monitor-details:${douyin.id}")
                    val douyinOffsetInCard = douyinDetails.positionInRoot.x - douyinCard.positionInRoot.x
                    val layouts = mutableListOf<TextLayoutResult>()
                    val topRowNode = nodes.first { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == douyin.roomId } &&
                            node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
                    }
                    topRowNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    val roomLayout = layouts.first { it.layoutInput.text.text == douyin.roomId }
                    assertTrue(
                        "Long roomId width (${roomLayout.size.width}) must fit cleanly inside right half (${douyinCard.size.width - douyinOffsetInCard})",
                        roomLayout.size.width.toFloat() <= douyinCard.size.width - douyinOffsetInCard,
                    )

                    // Verify recording pulse, telemetry, and historical note still render inside the recording card bounds
                    val biliCard = findTag("monitor-row:${biliRec.id}")
                    val pulseNode = findTag("monitor-pulse:${biliRec.id}")
                    assertTrue(
                        "Recording pulse must stay inside card bottom",
                        pulseNode.positionInRoot.y + pulseNode.size.height <= biliCard.positionInRoot.y + biliCard.size.height,
                    )
                    assertTrue(allTexts.contains("录制中"))
                    assertTrue(allTexts.contains("01:24:18"))
                    assertTrue(allTexts.contains("8400 kbps"))
                    assertTrue(allTexts.any { "未开播" in it && "上次检测" in it })

                    scene.capture(if (dark) "pass-card-split-dark.png" else "pass-card-split-light.png")
                }
            }
        }
    }

    @Test
    fun `narrow two-column recording card keeps both action labels fully rendered`() {
        val streamer = Streamer(
            id = "narrow-rec",
            platform = PlatformId.BILIBILI,
            roomInput = "21919321",
            roomId = "21919321",
            displayName = "HiiroVTuber",
        )
        val row = MonitorRowModel(streamer, RoomStatus(streamer.id, MonitorPhase.RECORDING), MonitorUiStatus.Recording, true, streamer.displayName)
        val session = RecordingSession(
            key = streamer.sessionKey,
            platform = PlatformId.BILIBILI,
            roomInput = streamer.roomId,
            phase = Phase.RECORDING,
            qualityLabel = "原画",
            stats = RecorderStats(outputDurationMillis = 5_058_000L, kbps = 8400, bytesTotal = 4_200_000_000L),
        )
        val entry = RoomDirectory.Entry("来了 · 深夜歌回点歌台", "HiiroVTuber", fetchedAtMillis = System.currentTimeMillis())
        val avatar = createSyntheticPortraitBitmap()

        // 312×206 画布扣掉 16dp 内边距后卡片正好 280dp × 174dp：窗口约 1078–1136dp 时双列卡宽就落在 269–298dp
        forEachTypographyAppearance(312, 206, { dark ->
            LiveRecDesktopTheme(dark) {
                Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(16.dp)) {
                    PlatformPassCard(
                        row = row,
                        label = streamer.displayName,
                        entry = entry,
                        session = session,
                        allowMotion = false,
                        selected = false,
                        restoreFocus = false,
                        onFocusRestored = {},
                        onDetails = {},
                        onAction = {},
                        allowDiskAvatarLookup = false,
                        previewBitmap = avatar,
                    )
                }
            }
        }) { scene, dark, scale ->
            val card = scene.semanticsNodes().single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-row:${streamer.id}"
            }
            assertEquals("Fixture must be a 280dp narrow card", 280f * scale, card.size.width.toFloat(), 1f)
            for (label in listOf("在浏览器中打开", "停止录制")) {
                val layout = scene.layout(label)
                assertTrue(
                    "$label must render completely in a 280dp card (scale=$scale, size=${layout.size}, " +
                        "lineRight=${layout.getLineRight(0)}, lineEnd=${layout.getLineEnd(0)}, overflowHeight=${layout.didOverflowHeight})",
                    layout.getLineRight(0) <= layout.size.width + 1f &&
                        !layout.isLineEllipsized(0) &&
                        layout.getLineEnd(0) == label.length &&
                        !layout.didOverflowHeight,
                )
            }
            scene.capture(typographyCaptureName("pass-card-narrow", dark, scale))
        }
    }

    @Test
    fun `recording card room id stops left of the mark pill as the marker count grows`() {
        val roomId = "aHR0cHM6Ly9leGFtcGxlLmNvbS9saXZlL3Jvb20vMjAyNjEyMTFfdGVzdF9sb25nX3Jvb21faWQ"
        val streamer = Streamer(
            id = "mark-yield",
            platform = PlatformId.CHANNELS,
            roomInput = roomId,
            roomId = roomId,
            displayName = "视频号主播",
        )
        // 胶囊三档宽度（打点 / 打点 · N / 打点 · NN）各验一次，重点是「打点 · 12」
        for (count in listOf(0, 5, 12)) {
            val session = RecordingSession(
                key = streamer.sessionKey,
                platform = PlatformId.CHANNELS,
                roomInput = roomId,
                streamerId = streamer.id,
                // 给出名称后右侧检视栏显示主播名而不是房间号，房间号文字只会出现在卡片里
                displayName = streamer.displayName,
                phase = Phase.RECORDING,
                qualityLabel = "原画",
                stats = RecorderStats(outputDurationMillis = 2_825_000L, kbps = 6800, bytesTotal = 2_100_000_000L),
                markers = List(count) { i ->
                    SessionMarker(
                        id = "mark-$i",
                        positionMillis = (i + 1) * 60_000L,
                        label = "标记 #${i + 1}",
                        createdAtMillis = 1_700_000_000_000L + i,
                    )
                },
            )
            val pillText = if (count > 0) "打点 · $count" else "打点"
            for (dark in listOf(false, true)) {
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(1280, 820), 1f) {
                        LiveRecDesktopTheme(dark) {
                            Column(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                MonitorWorkbench(
                                    streamers = listOf(streamer),
                                    statuses = mapOf(streamer.id to RoomStatus(streamer.id, MonitorPhase.RECORDING)),
                                    activeSessions = listOf(session),
                                    directory = emptyMap(),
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
                        val nodes = scene.semanticsNodes()
                        fun findTag(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                        val card = findTag("monitor-row:${streamer.id}")
                        val mark = findTag("monitor-mark:${streamer.id}")
                        assertTrue(
                            "Mark pill must read $pillText",
                            mark.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == pillText },
                        )
                        val roomNode = nodes.first { node ->
                            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == roomId } &&
                                node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null &&
                                card.boundsInRoot.contains(node.boundsInRoot.center)
                        }
                        val layouts = mutableListOf<TextLayoutResult>()
                        roomNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                        val roomLayout = layouts.first { it.layoutInput.text.text == roomId }
                        // 本机 Skia 实测：房间号已被截断（didExceedMaxLines=true，首行只排到第 17/14/12 个字符）时
                        // isLineEllipsized(0) 仍返回 false，加长 roomId 也不会变；改用「完整宽度超出槽位 + 首行确实截断」作前置条件
                        val fullWidth = roomLayout.multiParagraph.intrinsics.maxIntrinsicWidth
                        assertTrue(
                            "Long room id must be truncated in its slot so the yield is exercised " +
                                "($count markers, fullWidth=$fullWidth, slot=${roomLayout.size.width}, lineEnd=${roomLayout.getLineEnd(0)})",
                            fullWidth > roomLayout.size.width && roomLayout.getLineEnd(0) < roomId.length,
                        )
                        val limit = mark.positionInRoot.x - 2f
                        val boundsRight = roomNode.positionInRoot.x + roomNode.size.width
                        val glyphRight = roomNode.positionInRoot.x + roomLayout.getLineRight(0)
                        assertTrue(
                            "Room id must stop left of $pillText (boundsRight=$boundsRight, glyphRight=$glyphRight, limit=$limit)",
                            boundsRight < limit && glyphRight < limit,
                        )
                        scene.capture("pass-card-mark-yield-$count-${if (dark) "dark" else "light"}.png")
                    }
                }
            }
        }
    }

    @Test
    fun `light mode pass card keeps right reading surface clean white and left avatar edges crisp without washout`() {
        val solidIndigo = createSolidAvatarBitmap(r = 42, g = 58, b = 118)
        val douyin = Streamer(
            id = "light-clean-dy",
            platform = PlatformId.DOUYIN,
            roomInput = "12345",
            roomId = "12345",
            displayName = "阿星",
            autoRecord = false,
        )
        val row = MonitorRowModel(
            streamer = douyin,
            roomStatus = RoomStatus(douyin.id, MonitorPhase.WAITING, note = "未开播"),
            uiStatus = MonitorUiStatus.Offline,
            activeRecording = false,
            searchableText = douyin.displayName,
        )

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(472, 206), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(16.dp)) {
                        PlatformPassCard(
                            row = row,
                            label = douyin.displayName,
                            entry = null,
                            session = null,
                            allowMotion = false,
                            selected = false,
                            restoreFocus = false,
                            onFocusRestored = {},
                            onDetails = {},
                            onAction = {},
                            allowDiskAvatarLookup = false,
                            previewBitmap = solidIndigo,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val card = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-row:${douyin.id}"
                }
                val cardLeft = card.positionInRoot.x.toInt()
                val cardTop = card.positionInRoot.y.toInt()
                assertEquals(440, card.size.width)
                assertEquals(174, card.size.height)

                val img = scene.snapshot()
                fun rgbAt(dx: Int, dy: Int): Triple<Int, Int, Int> {
                    val argb = img.getRGB(cardLeft + dx, cardTop + dy)
                    return Triple((argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF)
                }

                // 1. Right-half reading surface must retain luminous tinted pastel aura (visibly colored, never flat dead white or dark mud)
                val chromaSamples = listOf(310 to 42, 355 to 42, 395 to 42, 230 to 118, 270 to 118).map { (dx, dy) ->
                    val (r, g, b) = rgbAt(dx, dy)
                    assertTrue(
                        "Light card reading area ($dx,$dy) must stay luminous without muddy dark haze (rgb=$r,$g,$b)",
                        r >= 195 && g >= 195 && b >= 205,
                    )
                    maxOf(r, g, b) - minOf(r, g, b)
                }
                assertTrue(
                    "Light card reading surface must carry visible pastel color bleed (chromas=$chromaSamples)",
                    chromaSamples.any { it >= 10 },
                )

                // 2. Left, top, and bottom avatar edges inside the border must remain crisp and saturated (no milky washout)
                for ((edge, pt) in listOf("left" to (4 to 87), "top" to (60 to 4), "bottom" to (60 to 169))) {
                    val (r, g, b) = rgbAt(pt.first, pt.second)
                    assertTrue(
                        "Light card avatar $edge edge at ${pt.first},${pt.second} must stay crisp without white fog (rgb=$r,$g,$b)",
                        r <= 65 && g <= 80 && b in 98..140,
                    )
                }

                // 3. Top outer border must remain crisply defined (never washed out by a bright inner white highlight)
                val borderTop0 = rgbAt(260, 0)
                val borderTop1 = rgbAt(260, 1)
                val crispestRed = minOf(borderTop0.first, borderTop1.first)
                assertTrue(
                    "Light card top border must stay visibly structured (row0=$borderTop0, row1=$borderTop1)",
                    crispestRed <= 232,
                )

                // 4. Room ID, offline status pill label, and ghost button ink must meet WCAG AA contrast against the REAL tinted background
                fun luminance(r: Float, g: Float, b: Float): Double {
                    fun linear(c: Float): Double = if (c <= 0.04045f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
                    return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
                }
                fun contrastOnPixel(fg: Color, dx: Int, dy: Int): Double {
                    val (br, bg, bb) = rgbAt(dx, dy)
                    val lBg = luminance(br / 255f, bg / 255f, bb / 255f)
                    val lFg = luminance(fg.red, fg.green, fg.blue)
                    val hi = maxOf(lBg, lFg)
                    val lo = minOf(lBg, lFg)
                    return (hi + 0.05) / (lo + 0.05)
                }
                val roomColor = scene.layout("12345").layoutInput.style.color
                val offlineColor = scene.layout("未开播").layoutInput.style.color
                val openColor = scene.layout("在浏览器中打开").layoutInput.style.color
                val checkColor = scene.layout("立即检测").layoutInput.style.color
                assertTrue("Light roomId contrast on tinted bg must reach 4.5:1 (actual=${contrastOnPixel(roomColor, 310, 42)})", contrastOnPixel(roomColor, 310, 42) >= 4.5)
                assertTrue("Light offline pill contrast must reach 4.5:1", contrastOnPixel(offlineColor, 260, 100) >= 4.5)
                assertTrue("Light ghost action contrast on tinted bg must reach 4.5:1 (actual=${contrastOnPixel(openColor, 290, 146)})", contrastOnPixel(openColor, 290, 146) >= 4.5)
                val checkNode = scene.semanticsNodes().first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "立即检测" } == true
                }
                val checkBgX = (checkNode.boundsInRoot.left.toInt() - cardLeft + 4).coerceIn(0, 439)
                val checkBgY = (checkNode.boundsInRoot.top.toInt() - cardTop + 4).coerceIn(0, 173)
                assertTrue(
                    "Light safe action contrast must reach 4.5:1 (actual=${contrastOnPixel(checkColor, checkBgX, checkBgY)})",
                    contrastOnPixel(checkColor, checkBgX, checkBgY) >= 4.5,
                )

                scene.capture("pass-card-light-cleanliness.png")
            }
        }

        // 5. Narrow 256dp card (1030px desktop split with open inspector) must keep the text start zone free of dark avatar bleed
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(288, 206), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(16.dp)) {
                        PlatformPassCard(
                            row = row,
                            label = douyin.displayName,
                            entry = null,
                            session = null,
                            allowMotion = false,
                            selected = false,
                            restoreFocus = false,
                            onFocusRestored = {},
                            onDetails = {},
                            onAction = {},
                            allowDiskAvatarLookup = false,
                            previewBitmap = solidIndigo,
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                val card = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-row:${douyin.id}"
                }
                assertEquals(256, card.size.width)
                val img = scene.snapshot()
                val cardLeft = card.positionInRoot.x.toInt()
                val cardTop = card.positionInRoot.y.toInt()
                for (dx in listOf(80, 92, 108, 128)) {
                    // dy=52 位于顶部房间号与中部主播名之间的纯背景留白带，精准确认窄卡正文起笔区无暗色头像渗入
                    val argb = img.getRGB(cardLeft + dx, cardTop + 52)
                    val r = (argb ushr 16) and 0xFF
                    val g = (argb ushr 8) and 0xFF
                    val b = argb and 0xFF
                    assertTrue(
                        "Narrow 256dp light card text start zone ($dx,52) must stay luminous free of dark indigo bleed (rgb=$r,$g,$b)",
                        r >= 195 && g >= 195 && b >= 205,
                    )
                }
                scene.capture("pass-card-light-narrow-256.png")
            }
        }
    }

    private fun createSolidAvatarBitmap(r: Int, g: Int, b: Int): ImageBitmap {
        val w = 64
        val h = 64
        val bytes = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            val idx = i * 4
            bytes[idx] = b.toByte()
            bytes[idx + 1] = g.toByte()
            bytes[idx + 2] = r.toByte()
            bytes[idx + 3] = 255.toByte()
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }

    @Test
    fun `portrait bitmap preserves 1to1 square geometry across wide and narrow card widths`() {
        val targetBitmap = createSquareTargetAvatarBitmap()
        val streamer = Streamer(
            id = "aspect-check",
            platform = PlatformId.BILIBILI,
            roomInput = "21452505",
            roomId = "21452505",
            displayName = "等比头像验证",
            autoRecord = true,
        )
        val row = MonitorRowModel(
            streamer = streamer,
            roomStatus = RoomStatus(streamer.id, MonitorPhase.RECORDING),
            uiStatus = MonitorUiStatus.Recording,
            activeRecording = true,
            searchableText = streamer.displayName,
        )
        val cardWidthDp = androidx.compose.runtime.mutableStateOf(540.dp)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(560, 200), 1f) {
                LiveRecDesktopTheme(false) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppleColors.WindowBackground)
                            .padding(8.dp),
                    ) {
                        PlatformPassCard(
                            row = row,
                            label = "等比头像验证",
                            entry = null,
                            session = null,
                            allowMotion = false,
                            selected = false,
                            restoreFocus = false,
                            onFocusRestored = {},
                            onDetails = {},
                            onAction = {},
                            allowDiskAvatarLookup = false,
                            previewBitmap = targetBitmap,
                            modifier = Modifier.width(cardWidthDp.value),
                        )
                    }
                }
            }.use { scene ->
                fun measureSquareAspect(widthTag: String): Float {
                    scene.render()
                    val card = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "monitor-row:aspect-check"
                    }
                    val img = scene.snapshot()
                    val left0 = card.boundsInRoot.left.toInt().coerceAtLeast(0)
                    val top0 = card.boundsInRoot.top.toInt().coerceAtLeast(0)
                    val scanW = (card.boundsInRoot.width * 0.45f).toInt().coerceAtLeast(40)
                    val scanH = card.boundsInRoot.height.toInt().coerceAtLeast(80)
                    var minX = Int.MAX_VALUE
                    var maxX = Int.MIN_VALUE
                    var minY = Int.MAX_VALUE
                    var maxY = Int.MIN_VALUE
                    for (dy in 0 until scanH) {
                        for (dx in 0 until scanW) {
                            val argb = img.getRGB(left0 + dx, top0 + dy)
                            val r = (argb ushr 16) and 0xFF
                            val g = (argb ushr 8) and 0xFF
                            val b = argb and 0xFF
                            if (g >= 200 && b >= 200 && r <= 75) {
                                if (dx < minX) minX = dx
                                if (dx > maxX) maxX = dx
                                if (dy < minY) minY = dy
                                if (dy > maxY) maxY = dy
                            }
                        }
                    }
                    assertTrue("$widthTag 下居中青色标定方框应完整可见", maxX > minX && maxY > minY)
                    val boxW = maxX - minX + 1
                    val boxH = maxY - minY + 1
                    assertTrue("$widthTag 标定方框尺寸应足够采样 (${boxW}x${boxH})", boxW >= 24 && boxH >= 24)
                    return boxW.toFloat() / boxH.toFloat()
                }

                val wideRatio = measureSquareAspect("540dp")
                assertTrue("540dp 宽卡头像中心标定方框应保持 1:1 比例 (actual=$wideRatio)", wideRatio in 0.90f..1.11f)

                // 模拟抽屉展开或窗口窄化动态缩小卡片宽度，验证实时重算源裁剪区间零拉伸变形
                cardWidthDp.value = 300.dp
                val narrowRatio = measureSquareAspect("300dp")
                assertTrue("300dp 窄卡头像中心标定方框仍应保持 1:1 比例 (actual=$narrowRatio)", narrowRatio in 0.90f..1.11f)
            }
        }
    }

    private fun createSquareTargetAvatarBitmap(): ImageBitmap {
        val w = 120
        val h = 120
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val onBorder = (x in 42..77 && (y in 42..45 || y in 74..77)) ||
                    (y in 42..77 && (x in 42..45 || x in 74..77))
                if (onBorder) {
                    bytes[idx] = 255.toByte()
                    bytes[idx + 1] = 255.toByte()
                    bytes[idx + 2] = 0.toByte()
                } else {
                    bytes[idx] = 56.toByte()
                    bytes[idx + 1] = 34.toByte()
                    bytes[idx + 2] = 26.toByte()
                }
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }

    @Test
    fun `resize mode disables 3D tilt, ambient motion, and pulsing while keeping clean rendering and restoring on settle`() {
        val streamer = Streamer(
            id = "resize-opt-1",
            platform = PlatformId.BILIBILI,
            roomInput = "21919321",
            roomId = "21919321",
            displayName = "HiiroVTuber",
        )
        val syntheticAvatar = createSyntheticPortraitBitmap()
        val row = MonitorRowModel(
            streamer = streamer,
            roomStatus = RoomStatus(streamer.id, MonitorPhase.RECORDING),
            uiStatus = MonitorUiStatus.Recording,
            activeRecording = true,
            searchableText = streamer.displayName,
        )
        val session = RecordingSession(
            key = streamer.sessionKey,
            platform = PlatformId.BILIBILI,
            roomInput = "21919321",
            phase = Phase.RECORDING,
            qualityLabel = "原画",
            stats = RecorderStats(outputDurationMillis = 5_058_000L, kbps = 8400, bytesTotal = 4_200_000_000L),
        )

        // Simplified backdrop must emit only the primary diagonal brush while settled mode preserves full layered aura.
        assertEquals(
            1,
            roomCardBackdrop(Size(420f, 174f), 160f, Color(0xFF42A5F5), Color(0xFFFB7299), Color(0xFFFB7299), dark = true, simplified = true).size,
        )
        assertEquals(
            5,
            roomCardBackdrop(Size(420f, 174f), 160f, Color(0xFF42A5F5), Color(0xFFFB7299), Color(0xFFFB7299), dark = true, simplified = false).size,
        )
        assertEquals(
            1,
            roomCardBackdrop(Size(420f, 174f), 160f, Color(0xFF42A5F5), Color(0xFFFB7299), Color(0xFFFB7299), dark = false, simplified = true).size,
        )
        assertEquals(
            4,
            roomCardBackdrop(Size(420f, 174f), 160f, Color(0xFF42A5F5), Color(0xFFFB7299), Color(0xFFFB7299), dark = false, simplified = false).size,
        )

        for (dark in listOf(false, true)) {
            val resizingState = mutableStateOf(true)
            val widthState = mutableStateOf(440.dp)
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(480, 210, Density(1f)) {
                    LiveRecDesktopTheme(isDark = dark) {
                        CompositionLocalProvider(LocalIsWindowResizing provides resizingState.value) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(AppleColors.WindowBackground)
                                    .padding(12.dp),
                            ) {
                                PlatformPassCard(
                                    row = row,
                                    label = streamer.displayName,
                                    entry = RoomDirectory.Entry("深夜歌回", streamer.displayName, fetchedAtMillis = System.currentTimeMillis()),
                                    session = session,
                                    allowMotion = true,
                                    selected = false,
                                    restoreFocus = false,
                                    onFocusRestored = {},
                                    onDetails = {},
                                    onAction = {},
                                    allowDiskAvatarLookup = false,
                                    previewBitmap = syntheticAvatar,
                                    modifier = Modifier.width(widthState.value),
                                )
                            }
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
                            pixels = bitmap.getRGB(0, 0, 480, 210, null, 0, 480)
                        }
                    }
                }
                return pixels
            }
            try {
                // 1. Under LocalIsWindowResizing=true: idle frames & recording pulse stay pixel-static.
                var t = 1_000_000_000L
                frame(t)
                t += 200_000_000L
                val resizeIdleA = frame(t)
                t += 1_800_000_000L
                val resizeIdleB = frame(t)
                assertArrayEquals(
                    "dark=$dark: resize mode must pause ambient card motion and recording pulsing",
                    resizeIdleA,
                    resizeIdleB,
                )

                // 2. Under LocalIsWindowResizing=true: pointer glide must NOT trigger 3D tilt or hover glow.
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Enter, Offset(65f, 40f))
                    scene.sendPointerEvent(PointerEventType.Move, Offset(65f, 40f))
                }
                repeat(8) { t += 32_000_000L; frame(t) }
                t += 32_000_000L
                val resizeLeftHover = frame(t)

                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(310f, 40f))
                }
                repeat(8) { t += 32_000_000L; frame(t) }
                t += 32_000_000L
                val resizeRightHover = frame(t)
                assertArrayEquals(
                    "dark=$dark: resize mode must bypass 3D tilt and hover glow on pointer glide",
                    resizeLeftHover,
                    resizeRightHover,
                )

                // 3. Rapid width sweeps during resize render cleanly without throwing.
                for (w in listOf(420.dp, 380.dp, 340.dp, 300.dp, 440.dp)) {
                    SwingUtilities.invokeAndWait { widthState.value = w }
                    t += 16_000_000L
                    val sweepPixels = frame(t)
                    assertEquals(480 * 210, sweepPixels.size)
                }

                // 4. Settling resize (LocalIsWindowResizing -> false) immediately restores full motion.
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Exit, Offset(479f, 209f))
                    resizingState.value = false
                }
                t += 32_000_000L
                frame(t)
                t += 200_000_000L
                val settledA = frame(t)
                t += 1_800_000_000L
                val settledB = frame(t)
                assertFalse(
                    "dark=$dark: settling resize must restore idle ambient motion and recording pulse",
                    settledA.contentEquals(settledB),
                )
            } finally {
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }
    }

    @Test
    fun `pulsing dot and desktop card surfaces pause animations during window resize`() {
        val resizingState = mutableStateOf(true)
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(320, 180, Density(1f)) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalIsWindowResizing provides resizingState.value) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(AppleColors.WindowBackground)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp)
                                    .luminous3dCard(allowMotion = true)
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PulsingDot(color = AppleColors.SystemRed, pulsing = true)
                                Text("3D Card")
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .appleCardSurface()
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text("Settings Card")
                            }
                        }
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
                        pixels = bitmap.getRGB(0, 0, 320, 180, null, 0, 320)
                    }
                }
            }
            return pixels
        }
        try {
            var t = 1_000_000_000L
            frame(t)
            t += 200_000_000L
            val f1 = frame(t)
            t += 900_000_000L
            val f2 = frame(t)
            assertArrayEquals("PulsingDot, luminous3dCard, and appleCardSurface must stay static during resize", f1, f2)

            SwingUtilities.invokeAndWait { resizingState.value = false }
            t += 32_000_000L
            frame(t)
            t += 200_000_000L
            val s1 = frame(t)
            t += 900_000_000L
            val s2 = frame(t)
            assertFalse("Settling resize must restore PulsingDot and luminous3dCard animations", s1.contentEquals(s2))
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun `closed DesktopDropdown avoids recomposing during width resize and adopts latest width on open`() {
        val options = listOf("原画", "蓝光", "超清")
        val widthState = mutableStateOf(200.dp)
        var labelEvaluations = 0
        val labelFor: (String) -> String = { item ->
            labelEvaluations++
            item
        }
        val onSelect: (String) -> Unit = {}

        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(420, 220, Density(1f)) {
                LiveRecDesktopTheme(isDark = false) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppleColors.WindowBackground)
                            .padding(12.dp),
                    ) {
                        Box(modifier = Modifier.width(widthState.value)) {
                            DropdownResizeProbeSlot(
                                options = options,
                                selected = "原画",
                                labelFor = labelFor,
                                onSelect = onSelect,
                            )
                        }
                    }
                }
            }
        }
        try {
            var t = 1_000_000_000L
            SwingUtilities.invokeAndWait { scene.render(t).close() }
            val baselineCount = labelEvaluations
            assertTrue("Initial composition must render selected label once", baselineCount > 0)

            for (nextWidth in listOf(240.dp, 280.dp, 320.dp, 360.dp)) {
                SwingUtilities.invokeAndWait { widthState.value = nextWidth }
                t += 16_000_000L
                SwingUtilities.invokeAndWait { scene.render(t).close() }
            }
            assertEquals(
                "Resizing a closed DesktopDropdown must not trigger recompositions",
                baselineCount,
                labelEvaluations,
            )

            // Clicking the trigger must open the menu cleanly using the latest resized width (360dp).
            SwingUtilities.invokeAndWait {
                scene.sendPointerEvent(PointerEventType.Press, Offset(60f, 28f))
                scene.sendPointerEvent(PointerEventType.Release, Offset(60f, 28f))
            }
            t += 32_000_000L
            SwingUtilities.invokeAndWait { scene.render(t).close() }
            assertTrue(
                "Opening DesktopDropdown after resize must compose menu options",
                labelEvaluations > baselineCount,
            )
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }
}

@Composable
private fun DropdownResizeProbeSlot(
    options: List<String>,
    selected: String,
    labelFor: (String) -> String,
    onSelect: (String) -> Unit,
) {
    DesktopDropdown(
        options = options,
        selected = selected,
        labelFor = labelFor,
        onSelect = onSelect,
        modifier = Modifier.fillMaxWidth(),
    )
}
