package com.liverec.desktop.multiview

import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.LiveDanmakuHub
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewPrefs
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.MultiViewScenePreset
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.StreamFallback
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.decoderInputOptions
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.LiveFlvRelayHub
import kotlinx.coroutines.delay
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO

class MultiViewTest {

    @Before
    fun setUp() {
        MultiViewController.resetForTest()
    }

    @After
    fun tearDown() {
        MultiViewController.resetForTest()
    }

    @Test
    fun `computeTileRenderSpec always produces even dimensions and sharper upgraded budgets`() {
        for (layout in MultiViewLayout.entries) {
            for (preset in MultiViewQualityPreset.entries) {
                for (slot in 0 until layout.slotCount) {
                    val spec = computeTileRenderSpec(layout, slot, preset, isFocused = false)
                    assertEquals("width must be even", 0, spec.width % 2)
                    assertEquals("height must be even", 0, spec.height % 2)
                    assertTrue(spec.fps in 18..30)
                    assertEquals(spec.width * spec.height * 4, spec.frameBytes)
                }
            }
        }
        val grid2x2 = computeTileRenderSpec(MultiViewLayout.GRID_2X2, 0, MultiViewQualityPreset.BALANCED)
        assertEquals(960, grid2x2.width)
        assertEquals(540, grid2x2.height)
        assertEquals(25, grid2x2.fps)

        val focusedHigh = computeTileRenderSpec(MultiViewLayout.GRID_3X3, 4, MultiViewQualityPreset.HIGH, isFocused = true)
        assertEquals(1600, focusedHigh.width)
        assertEquals(900, focusedHigh.height)
    }

    @Test
    fun `buildLiveArgs generates single-connection DUAL_AV, COVER crop, AUDIO_ONLY and RTMP-safe args`() {
        val httpInput = MediaInput.RemoteSingle(
            url = "https://live.example.com/stream.flv",
            displayName = "test",
            isLive = true,
            headers = linkedMapOf(
                "User-Agent" to "MeloCap\r\nInjected: bad",
                "Referer" to "https://live.bilibili.com/",
            ),
            isRtmp = false,
        )
        val httpOpts = httpInput.decoderInputOptions(httpInput.url, 0L)
        assertTrue(httpOpts.contains("-rw_timeout"))
        assertTrue(httpOpts.contains("-reconnect"))
        val headerIdx = httpOpts.indexOf("-headers")
        assertTrue(headerIdx >= 0)
        assertTrue(httpOpts[headerIdx + 1].contains("User-Agent: MeloCapInjected: bad\r\n"))

        val dualArgs = MultiViewTilePlayer.buildLiveArgs(
            ffmpegPath = "ffmpeg.exe",
            input = httpInput,
            mode = MultiViewTilePlayer.PipeMode.DUAL_AV,
            videoPort = 12345,
            width = 960,
            height = 540,
            fps = 25,
            scaleMode = MultiViewScaleMode.COVER,
            hwaccel = "d3d11va",
        )
        assertFalse("Must never pass -flags low_delay (disables FF_THREAD_FRAME)", dualArgs.contains("low_delay"))
        assertTrue(dualArgs.contains("-hwaccel"))
        assertTrue(dualArgs.contains("d3d11va"))
        assertTrue(dualArgs.contains("-fps_mode"))
        assertTrue(dualArgs.contains("passthrough"))
        assertTrue(dualArgs.contains("tcp://127.0.0.1:12345"))
        assertTrue(dualArgs.contains("pipe:1"))
        val vfArg = dualArgs.first { it.contains("force_original_aspect_ratio=increase") }
        assertTrue(vfArg.startsWith("setpts=PTS-STARTPTS,"))
        assertTrue(vfArg.contains("flags=fast_bilinear"))
        assertTrue(vfArg.contains("crop=960:540"))
        assertTrue(vfArg.contains("setsar=1"))
        assertTrue("fps filter should precede scale to save CPU", vfArg.indexOf("fps=25") < vfArg.indexOf("scale="))

        val audioOnlyArgs = MultiViewTilePlayer.buildLiveArgs(
            ffmpegPath = "ffmpeg.exe",
            input = httpInput,
            mode = MultiViewTilePlayer.PipeMode.AUDIO_ONLY,
            videoPort = 0,
            width = 640,
            height = 360,
            fps = 24,
            hwaccel = "d3d11va",
        )
        assertFalse(audioOnlyArgs.contains("-hwaccel"))
        assertFalse(audioOnlyArgs.contains("rawvideo"))
        assertEquals("pipe:1", audioOnlyArgs.last())

        // Same-round CDN fallback candidates deduplicate while inheriting headers
        val withFallbacks = StreamInfo(
            url = "https://cdn1.example.com/a.flv",
            format = StreamFormat.FLV,
            headers = mapOf("Referer" to "https://live.example.com/"),
            fallbacks = listOf(
                StreamFallback(url = "https://cdn1.example.com/a.flv", format = StreamFormat.FLV),
                StreamFallback(url = "https://cdn2.example.com/b.flv", format = StreamFormat.FLV),
            ),
        )
        val candidates = MultiViewTilePlayer.buildCandidateInputs(withFallbacks, "test")
        assertEquals(2, candidates.size)
        assertEquals("https://cdn2.example.com/b.flv", candidates[1].url)
        assertEquals("https://live.example.com/", candidates[1].headers["Referer"])
        assertTrue(MultiViewTilePlayer.detectHwaccelFailureFromStderr("Device creation failed: -12. d3d11va"))

        val hlsInput = MediaInput.RemoteSingle(url = "https://live.example.com/index.m3u8?k=1", isLive = true)
        val hlsArgs = MultiViewTilePlayer.buildLiveArgs(
            "ffmpeg.exe", hlsInput, MultiViewTilePlayer.PipeMode.DUAL_AV, 12346, 640, 360, 24,
        )
        assertTrue(hlsArgs.contains("-live_start_index"))

        val rtmpInput = MediaInput.RemoteSingle(
            url = "rtmp://idol.tv.48.cn/asia-snh48-4/snh48-173539393",
            isLive = true,
            headers = mapOf("User-Agent" to "ignored"),
            isRtmp = true,
        )
        val rtmpOpts = rtmpInput.decoderInputOptions(rtmpInput.url, 0L)
        assertFalse(rtmpOpts.contains("-headers"))
        assertFalse(rtmpOpts.contains("-rw_timeout"))

        assertEquals(
            MultiViewTilePlayer.PipeMode.VIDEO_ONLY,
            MultiViewTilePlayer.detectFallbackModeFromStderr("[out#1/s16le] Output file does not contain any stream"),
        )
        assertEquals(
            MultiViewTilePlayer.PipeMode.AUDIO_ONLY,
            MultiViewTilePlayer.detectFallbackModeFromStderr("Stream map '0:V:0' matches no streams."),
        )
    }

    @Test
    fun `MultiViewAudioMixer mixes multiple PCM16 streams with saturation clamp and computes RMS VU level`() {
        fun sampleBuf(sample: Short): ByteArray {
            val out = ByteArray(16)
            for (i in 0 until 8) {
                out[i * 2] = (sample.toInt() and 0xFF).toByte()
                out[i * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
            }
            return out
        }

        val ch1 = sampleBuf(20_000)
        val ch2 = sampleBuf(20_000)
        val mixed = ByteArray(16)
        MultiViewAudioMixer.mixPcm16(listOf(ch1 to 1.0f, ch2 to 1.0f), mixed)
        val firstMixed = ((mixed[1].toInt() shl 8) or (mixed[0].toInt() and 0xFF))
        assertEquals(Short.MAX_VALUE.toInt(), firstMixed)

        val silenceLvl = MultiViewAudioMixer.computePcm16RmsLevel(ByteArray(16))
        val speechLvl = MultiViewAudioMixer.computePcm16RmsLevel(sampleBuf(8_000))
        val loudLvl = MultiViewAudioMixer.computePcm16RmsLevel(sampleBuf(24_000))
        assertEquals(0f, silenceLvl, 0.001f)
        assertTrue(speechLvl in 0.25f..0.85f)
        assertTrue(loudLvl > speechLvl)

        // Gated outputAllowed prevents stale pushPcm from spawning mixer after stopOutput
        val mixer = MultiViewAudioMixer(4)
        mixer.setOutputActive(false)
        mixer.configureChannel(0, enabled = true, volume = 1f)
        mixer.pushPcm(0, ByteArray(MultiViewAudioMixer.CHUNK_BYTES))
        mixer.stopOutput()
    }

    @Test
    fun `ConfigCodec persists upgraded MultiViewPrefs scenes and scale modes while ConfigTransfer isolates desktop layout`() {
        val scene = MultiViewScenePreset(
            id = "sc1",
            name = "晚间 DD",
            layout = MultiViewLayout.ONE_PLUS_TWO,
            slotStreamerIds = listOf("a", "b", "c"),
            scaleMode = MultiViewScaleMode.COVER,
        )
        val prefs = MultiViewPrefs(
            layout = MultiViewLayout.ONE_PLUS_FIVE,
            slotStreamerIds = listOf("a", "", "b", "a"),
            qualityPreset = MultiViewQualityPreset.HIGH,
            scaleMode = MultiViewScaleMode.COVER,
            tileScaleOverrides = mapOf("b" to MultiViewScaleMode.FIT),
            autoFillLive = true,
            autoReplaceOffline = true,
            directorCutMode = true,
            autoFocusOnSurge = true,
            soloMode = false,
            muted = true,
            tileVolumes = mapOf("a" to 0.75f, "b" to 1.5f),
            scenes = listOf(scene),
            popoutAlwaysOnTop = true,
            popoutWidthDp = 1440,
            popoutHeightDp = 860,
        )
        val clean = prefs.sanitized()
        assertEquals(listOf("a", "", "b"), clean.slotStreamerIds)
        assertEquals(1f, clean.tileVolumes["b"]!!, 0.001f)

        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(MonitorConfig(multiViewPrefs = prefs)))
        assertEquals(clean, decoded.multiViewPrefs)

        val exported = ConfigTransfer.export(MonitorConfig(multiViewPrefs = prefs), emptyList(), 1_700_000_000_000L)
        assertFalse(exported.contains("\"multiViewPrefs\""))
        val parsed = ConfigTransfer.parse(exported)!!
        val localPrefs = MultiViewPrefs(layout = MultiViewLayout.GRID_3X3, slotStreamerIds = listOf("local1"))
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(multiViewPrefs = localPrefs), parsed)
        assertEquals(localPrefs.sanitized(), applied.multiViewPrefs)
    }

    @Test
    fun `MultiViewController supports scale override, wheel volume delta, scenes save-apply-delete and swap`() {
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        MultiViewController.assignSlot(0, "s1")
        MultiViewController.assignSlot(2, "s2")
        MultiViewController.setScaleMode(MultiViewScaleMode.FIT)
        MultiViewController.toggleSlotScaleMode(2)
        assertEquals(MultiViewScaleMode.FIT, MultiViewController.state.value.tiles[0].scaleMode)
        assertEquals(MultiViewScaleMode.COVER, MultiViewController.state.value.tiles[2].scaleMode)

        // Wheel volume adjustment
        val vol = MultiViewController.adjustSlotVolumeBy(2, -0.15f)
        assertNotNull(vol)
        assertEquals(0.85f, vol!!, 0.001f)

        // Scene preset save -> mutate -> apply -> delete
        val saved = MultiViewController.saveScene("比赛 4 屏")
        assertNotNull(saved)
        MultiViewController.setLayout(MultiViewLayout.SINGLE)
        MultiViewController.clearAllSlots()
        assertEquals(listOf(null), MultiViewController.state.value.tiles.map { it.streamerId })

        assertTrue(MultiViewController.applyScene(saved!!.id))
        assertEquals(MultiViewLayout.GRID_2X2, MultiViewController.state.value.layout)
        assertEquals(listOf("s1", null, "s2", null), MultiViewController.state.value.tiles.map { it.streamerId })

        MultiViewController.deleteScene(saved.id)
        assertTrue(MultiViewController.state.value.scenes.isEmpty())

        // Always-on-top & popout size
        MultiViewController.setPopoutAlwaysOnTop(true)
        MultiViewController.savePopoutSize(1360, 820)
        assertTrue(MultiViewController.state.value.popoutAlwaysOnTop)
        assertEquals(1360, MultiViewController.state.value.popoutWidthDp)
        assertEquals(820, MultiViewController.state.value.popoutHeightDp)

        // Swap moves solo and danmaku cleanly
        MultiViewController.selectAudioSlot(2)
        MultiViewController.toggleSlotDanmaku(2)
        MultiViewController.swapSlots(2, 0)
        assertEquals(0, MultiViewController.state.value.soloSlotIndex)
        assertTrue(MultiViewController.state.value.tiles[0].danmakuEnabled)
        assertFalse(MultiViewController.state.value.tiles[2].danmakuEnabled)

        MultiViewController.setLayout(MultiViewLayout.DUAL)
        assertNull(MultiViewController.state.value.focusedSlotIndex)
    }

    @Test
    fun `assignSlot from hidden slot never leaks focus or solo out of bounds and applyScene trims multiListen`() {
        MultiViewController.setLayout(MultiViewLayout.GRID_3X3)
        MultiViewController.assignSlot(0, "s0")
        MultiViewController.assignSlot(5, "s5")
        MultiViewController.setSoloMode(false)
        MultiViewController.selectAudioSlot(5)
        MultiViewController.toggleSlotDanmaku(5)

        // Shrink layout to 2x2: s5 stays in hidden slot 5
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        MultiViewController.toggleFocusSlot(0)
        assertEquals(0, MultiViewController.state.value.focusedSlotIndex)

        // Assigning s5 into visible slot 0 must NOT swap focus/solo to hidden slot 5
        MultiViewController.assignSlot(0, "s5")
        assertEquals(0, MultiViewController.state.value.focusedSlotIndex)
        assertEquals(0, MultiViewController.state.value.soloSlotIndex)
        assertTrue(MultiViewController.state.value.tiles[0].audioEnabled)

        // Save a small 1x2 scene, then switch to 3x3 with multi-listen on slot 7, then apply small scene
        MultiViewController.clearFocusSlot()
        MultiViewController.setLayout(MultiViewLayout.DUAL)
        MultiViewController.assignSlot(0, "a1")
        MultiViewController.assignSlot(1, "a2")
        val smallScene = MultiViewController.saveScene("双屏")!!

        MultiViewController.setLayout(MultiViewLayout.GRID_3X3)
        MultiViewController.setSoloMode(false)
        MultiViewController.selectAudioSlot(7)
        MultiViewController.toggleSlotDanmaku(7)

        assertTrue(MultiViewController.applyScene(smallScene.id))
        assertEquals(MultiViewLayout.DUAL, MultiViewController.state.value.layout)
        // Multi-listen fell back to visible slot 0 instead of going completely silent
        assertTrue(MultiViewController.state.value.tiles.any { it.audioEnabled })

        // Wheel volume boundary clamps cleanly
        assertEquals(1f, MultiViewController.adjustSlotVolumeBy(0, 0.05f)!!, 0.001f)
    }

    @Test
    fun `director cut mode promotes sub-tile to hero with audio, pause frees tile and follows swap`() {
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        MultiViewController.assignSlot(0, "hero-old")
        MultiViewController.assignSlot(1, "sub-1")
        MultiViewController.assignSlot(2, "sub-2")

        MultiViewController.setDirectorCutMode(true)
        assertTrue(MultiViewController.state.value.directorCutMode)

        // Pause slot 2 (eco mode): phase becomes PAUSED and audio disabled
        assertEquals(true, MultiViewController.toggleSlotPaused(2))
        assertTrue(MultiViewController.state.value.tiles[2].paused)
        assertEquals(MultiViewTilePhase.PAUSED, MultiViewController.state.value.tiles[2].phase)
        assertFalse(MultiViewController.state.value.tiles[2].audioEnabled)

        // Swapping slot 2 with slot 1 moves pause state cleanly to slot 1
        MultiViewController.swapSlots(2, 1)
        assertTrue(MultiViewController.state.value.tiles[1].paused)
        assertFalse(MultiViewController.state.value.tiles[2].paused)

        // Director cut promoting paused slot 1 to slot 0 wakes it up, swaps to hero, and switches audio to slot 0
        MultiViewController.toggleGlobalMute()
        assertTrue(MultiViewController.state.value.globalMuted)
        MultiViewController.promoteSlotToHeroAndListen(1)
        val afterCut = MultiViewController.state.value
        assertEquals("sub-2", afterCut.tiles[0].streamerId)
        assertEquals("hero-old", afterCut.tiles[1].streamerId)
        assertFalse(afterCut.tiles[0].paused)
        assertFalse(afterCut.globalMuted)
        assertEquals(0, afterCut.soloSlotIndex)
        assertTrue(afterCut.tiles[0].audioEnabled)
    }

    @Test
    fun `autoReplaceOffline respects 25s grace period and skips focused or paused slots`() {
        val s1 = Streamer(id = "s1", platform = PlatformId.BILIBILI, roomInput = "101", roomId = "101")
        val s2 = Streamer(id = "s2", platform = PlatformId.BILIBILI, roomInput = "102", roomId = "102")
        val s3 = Streamer(id = "s3", platform = PlatformId.BILIBILI, roomInput = "103", roomId = "103")
        val s4 = Streamer(id = "s4", platform = PlatformId.BILIBILI, roomInput = "104", roomId = "104")
        val all = listOf(s1, s2, s3, s4)

        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        MultiViewController.assignSlot(0, "s1")
        MultiViewController.assignSlot(1, "s2")
        MultiViewController.assignSlot(2, "s3")
        MultiViewController.setAutoReplaceOffline(true)
        // Manually pause slot 2 -> must never be auto-replaced even if offline > 25s
        MultiViewController.setSlotPaused(2, true)

        val t0 = 1_700_000_000_000L
        val statuses = mapOf(
            "s1" to RoomStatus("s1", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
            "s2" to RoomStatus("s2", phase = MonitorPhase.WAITING, lastCheckAtMillis = t0),
            "s3" to RoomStatus("s3", phase = MonitorPhase.WAITING, lastCheckAtMillis = t0),
            "s4" to RoomStatus("s4", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
        )

        // First observation at t0 starts timer -> no replacement yet
        assertFalse(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, statuses, nowMillis = t0))
        assertEquals("s2", MultiViewController.state.value.tiles[1].streamerId)

        // Transient CHECKING polling tick at t0 + 15s must preserve the timer instead of resetting it
        val checkingStatuses = statuses + ("s2" to RoomStatus("s2", phase = MonitorPhase.CHECKING, lastCheckAtMillis = t0))
        assertFalse(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, checkingStatuses, nowMillis = t0 + 15_000L))
        assertEquals("s2", MultiViewController.state.value.tiles[1].streamerId)

        // Even past 25s while mid-CHECKING, wait until WAITING confirms offline
        assertFalse(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, checkingStatuses, nowMillis = t0 + 26_000L))
        assertEquals("s2", MultiViewController.state.value.tiles[1].streamerId)

        // Once WAITING confirms offline at t0 + 26.5s (timer kept from t0) -> slot 1 replaced by live s4; paused slot 2 stays s3
        assertTrue(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, statuses, nowMillis = t0 + 26_500L))
        assertEquals("s4", MultiViewController.state.value.tiles[1].streamerId)
        assertEquals("s3", MultiViewController.state.value.tiles[2].streamerId)
        assertTrue(MultiViewController.state.value.tiles[2].paused)

        // Hidden duplicate slot must be cleared when auto-replace pulls a streamer from a hidden slot (>= slotCount)
        MultiViewController.setLayout(MultiViewLayout.GRID_3X3)
        MultiViewController.assignSlot(5, "s1")
        MultiViewController.assignSlot(0, "s2")
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        // Disabling clears timers; snapshots while disabled must NOT pre-age timers for instant 0s replacement
        MultiViewController.setAutoReplaceOffline(false)
        assertFalse(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, statuses, nowMillis = t0 + 50_000L))
        MultiViewController.setAutoReplaceOffline(true)
        assertFalse(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, statuses, nowMillis = t0 + 100_000L))
        assertTrue(MultiViewController.setSnapshotAndEvaluateOfflineForTest(all, statuses, nowMillis = t0 + 126_000L))
        assertEquals("s1", MultiViewController.state.value.tiles[0].streamerId)
        MultiViewController.setLayout(MultiViewLayout.GRID_3X3)
        // Hidden slot 5 was cleared so s1 never duplicates on layout expansion
        assertNull(MultiViewController.state.value.tiles[5].streamerId)
    }

    @Test
    fun `MultiViewSnapshot writes PNG to sibling LiveRecScreenshots directory outside recording root`() {
        assertFalse(MultiViewLayout.SINGLE.supportsDirectorCut)
        assertTrue(MultiViewLayout.ONE_PLUS_TWO.supportsDirectorCut)
        assertTrue(MultiViewLayout.ONE_PLUS_FIVE.supportsDirectorCut)
        assertFalse(MultiViewLayout.GRID_2X2.supportsDirectorCut)

        // Drive root (e.g. D:\) must never write LiveRecScreenshots inside the drive root itself
        val driveRoot = File.listRoots().firstOrNull()
        if (driveRoot != null) {
            val resolved = MultiViewSnapshot.resolveScreenshotsDirectory(driveRoot.absolutePath)
            assertNotEquals(
                File(driveRoot, "LiveRecScreenshots").canonicalPath,
                resolved.canonicalPath,
            )
            assertEquals("LiveRecScreenshots", resolved.name)
        }

        val tempParent = Files.createTempDirectory("melocap-mv-snap").toFile()
        try {
            val recRoot = File(tempParent, "Recordings").apply { mkdirs() }
            // Trailing "." segment must normalize to sibling, not Recordings\LiveRecScreenshots
            val normalizedSibling = MultiViewSnapshot.resolveScreenshotsDirectory(File(recRoot, ".").path)
            assertEquals(File(tempParent, "LiveRecScreenshots").canonicalPath, normalizedSibling.canonicalPath)

            val img = BufferedImage(64, 36, BufferedImage.TYPE_INT_ARGB).apply {
                val g = createGraphics()
                g.color = Color(0x1E, 0x88, 0xE5)
                g.fillRect(0, 0, 64, 36)
                g.dispose()
            }
            val result = MultiViewSnapshot.captureAndCopy(
                image = img,
                streamerName = "测试:主播/名字*",
                recordingRootPath = recRoot.absolutePath,
                copyToClipboard = false,
                nowMillis = 1_700_000_000_000L,
            )
            assertTrue("PNG file must exist", result.file.isFile)
            assertEquals("LiveRecScreenshots", result.file.parentFile.name)
            assertEquals(tempParent.canonicalPath, result.file.parentFile.parentFile.canonicalPath)
            assertFalse("Snapshot must NOT be written inside recording root", result.file.canonicalPath.startsWith(recRoot.canonicalPath))
            assertTrue(result.file.name.startsWith("测试_主播_名字_"))
            val decoded = ImageIO.read(result.file)
            assertNotNull(decoded)
            assertEquals(64, decoded.width)
            assertEquals(36, decoded.height)
        } finally {
            tempParent.deleteRecursively()
        }
    }

    @Test
    fun `ManagedSkiaFrame refcounting prevents premature native close and releases cleanly on zero refs`() {
        val pixels = ByteArray(16 * 16 * 4) { 0x40 }
        val info = ImageInfo(16, 16, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val raw = SkiaImage.makeRaster(info, pixels, 16 * 4)
        val frame = ManagedSkiaFrame(raw)

        assertFalse(frame.isReleased)
        assertTrue(frame.tryAcquire())
        // Owner releases while render thread still holds 1 ref -> native image must stay alive!
        frame.release()
        assertFalse(frame.isReleased)
        assertFalse(raw.isClosed)
        assertNotNull(frame.toAwtImageOrNull())
        // Render thread finishes -> native image closes immediately
        frame.release()
        assertTrue(frame.isReleased)
        assertTrue(raw.isClosed)
        assertFalse(frame.tryAcquire())
        assertNull(frame.toAwtImageOrNull())
    }

    @Test
    fun `MultiViewFramePacer paces burst arrivals smoothly without violent min-interval frame dropping`() {
        val pacer = MultiViewFramePacer(frameBytes = 16, targetFps = 30, capacity = 6)
        val presented = mutableListOf<Byte>()
        val presenter = Thread {
            pacer.runPresentationLoop { bytes ->
                presented += bytes[0]
            }
        }
        presenter.start()
        try {
            // Simulate a 6-frame HTTP-FLV burst arriving within 1ms
            for (i in 1..6) {
                val buf = pacer.borrowWriteBuffer()
                buf[0] = i.toByte()
                assertTrue(pacer.enqueue(buf))
            }
            val deadline = System.currentTimeMillis() + 1_500L
            while (presented.size < 6 && System.currentTimeMillis() < deadline) {
                Thread.sleep(15L)
            }
            assertEquals("All 6 burst frames must be smoothly presented instead of dropped", listOf<Byte>(1, 2, 3, 4, 5, 6), presented)
            assertEquals(0L, pacer.droppedCount())
        } finally {
            pacer.close()
            presenter.join(500L)
        }

        // BALANCED side tiles downshift quality while hero/focused and HIGH stay QUALITY_AUTO
        assertEquals(QUALITY_AUTO, pickPreviewQualityCode(PlatformId.BILIBILI, isHeroOrFocused = true, qualityPreset = MultiViewQualityPreset.BALANCED))
        assertEquals(QUALITY_AUTO, pickPreviewQualityCode(PlatformId.BILIBILI, isHeroOrFocused = false, qualityPreset = MultiViewQualityPreset.HIGH))
        assertNotEquals(QUALITY_AUTO, pickPreviewQualityCode(PlatformId.BILIBILI, isHeroOrFocused = false, qualityPreset = MultiViewQualityPreset.BALANCED))
    }

    @Test
    fun `LiveFlvRelayHub fans out normalized FLV over loopback HTTP without blocking publisher`() {
        val key = "bilibili:relay_test_${System.nanoTime()}"
        val channel = LiveFlvRelayHub.openChannel(key, "原画")
        try {
            // Before any media tag arrives, preview is not yet advertised
            assertNull(LiveFlvRelayHub.resolveLocalStream(key))

            val videoCfg = FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x64))
            val interFrame = FlvTag(Flv.TAG_VIDEO, 4500L, byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, 0x09, 0x08))
            val keyframe = FlvTag(Flv.TAG_VIDEO, 5000L, byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, 0x11, 0x22))
            channel.onTag(videoCfg, 0L)
            // Inter-frame before first keyframe must NOT mark relay ready
            channel.onTag(interFrame, 4500L)
            assertNull(LiveFlvRelayHub.resolveLocalStream(key))
            channel.onTag(keyframe, 5000L)

            val localStream = LiveFlvRelayHub.resolveLocalStream(key)
            assertNotNull("Local FLV relay URL should be available after first keyframe", localStream)
            assertTrue(localStream!!.url.startsWith("http://127.0.0.1:"))
            assertEquals("原画", localStream.qualityLabel)

            // Loopback local relay must disable FFmpeg HTTP -reconnect for instant EOF fallback
            val relayInput = MediaInput.RemoteSingle(url = localStream.url, isLive = true)
            val relayOpts = relayInput.decoderInputOptions(localStream.url, 0L)
            assertFalse("Loopback relay URL must not pass -reconnect", relayOpts.contains("-reconnect"))

            val conn = (URL(localStream.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2_000
                readTimeout = 2_000
            }
            try {
                assertEquals(200, conn.responseCode)
                val header = ByteArray(13)
                var read = 0
                val inp = conn.inputStream
                while (read < header.size) {
                    val n = inp.read(header, read, header.size - read)
                    assertTrue("Expected valid 13-byte FLV header", n > 0)
                    read += n
                }
                assertEquals('F'.code.toByte(), header[0])
                assertEquals('L'.code.toByte(), header[1])
                assertEquals('V'.code.toByte(), header[2])
            } finally {
                conn.disconnect()
            }
        } finally {
            channel.close()
        }
        assertNull(LiveFlvRelayHub.resolveLocalStream(key))
    }

    @Test
    fun `LiveDanmakuHub shares one underlying client per room and cleans up when last subscriber leaves`() {
        val clientsCreated = AtomicInteger(0)
        val deliveredA = CopyOnWriteArrayList<String>()
        val deliveredB = CopyOnWriteArrayList<String>()
        val gotBoth = CountDownLatch(2)

        LiveDanmakuHub.clientFactoryOverride = { _, _ ->
            clientsCreated.incrementAndGet()
            object : DanmakuClient {
                override val id: PlatformId = PlatformId.BILIBILI
                override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
                    delay(40L)
                    onItem(DanmakuItem(atMillis = 100L, user = "u1", uid = 1L, text = "666", kind = DanmakuKind.CHAT))
                    delay(10_000L)
                }
            }
        }
        try {
            val subA = LiveDanmakuHub.subscribe(PlatformId.BILIBILI, "998877") {
                deliveredA += it.text
                gotBoth.countDown()
            }
            val subB = LiveDanmakuHub.subscribe(PlatformId.BILIBILI, "998877") {
                deliveredB += it.text
                gotBoth.countDown()
            }
            assertTrue("Both subscribers should receive danmaku", gotBoth.await(3, TimeUnit.SECONDS))
            assertEquals("Two subscribers on the same room must share 1 connection", 1, clientsCreated.get())
            assertEquals(listOf("666"), deliveredA)
            assertEquals(listOf("666"), deliveredB)
            assertEquals(2, LiveDanmakuHub.subscriberCount(PlatformId.BILIBILI, "998877"))

            subA.close()
            assertEquals(1, LiveDanmakuHub.subscriberCount(PlatformId.BILIBILI, "998877"))
            subB.close()
            assertEquals(0, LiveDanmakuHub.subscriberCount(PlatformId.BILIBILI, "998877"))
            assertEquals(0, LiveDanmakuHub.activeRoomCount())
        } finally {
            LiveDanmakuHub.clientFactoryOverride = null
            LiveDanmakuHub.shutdown()
        }
    }

    @Test
    fun `autoFocusOnSurge promotes exploding sub-tile to hero with 15s cooldown anti-thrash`() {
        MultiViewController.setScreenVisible(true)
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        MultiViewController.assignSlot(0, "s0")
        MultiViewController.assignSlot(1, "s1")
        MultiViewController.assignSlot(2, "s2")
        MultiViewController.setAutoFocusOnSurge(true)

        val t0 = 1_700_000_000_000L
        MultiViewController.notifySurgeForTest(slotIndex = 2, ratio = 3.6f, nowMillis = t0)
        val afterFirst = MultiViewController.state.value
        assertEquals("s2", afterFirst.tiles[0].streamerId)
        assertEquals(0, afterFirst.soloSlotIndex)

        // Second surge 5s later (< 15s cooldown) must NOT thrash slot 0 away
        MultiViewController.notifySurgeForTest(slotIndex = 1, ratio = 4.2f, nowMillis = t0 + 5_000L)
        assertEquals("s2", MultiViewController.state.value.tiles[0].streamerId)

        // Third surge 16s later (>= 15s cooldown) promotes slot 1 cleanly
        MultiViewController.notifySurgeForTest(slotIndex = 1, ratio = 4.5f, nowMillis = t0 + 16_000L)
        assertEquals("s1", MultiViewController.state.value.tiles[0].streamerId)
    }
}
