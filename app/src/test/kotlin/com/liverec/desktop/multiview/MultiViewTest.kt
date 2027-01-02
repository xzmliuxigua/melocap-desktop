package com.liverec.desktop.multiview

import com.liverec.desktop.core.WindowsTimerPrecision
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
import com.liverec.desktop.player.LibMpvRuntime
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.VideoColorSpace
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
import org.junit.Assert.assertSame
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
        MultiViewController.resetForTest(disableHostSync = true)
    }

    @After
    fun tearDown() {
        MultiViewController.resetForTest(disableHostSync = false)
    }

    @Test
    fun `computeTileRenderSpec always produces even dimensions and 60Hz integer-divisor framerates`() {
        val allowedFps = setOf(15, 20, 30, 60)
        for (layout in MultiViewLayout.entries) {
            for (preset in MultiViewQualityPreset.entries) {
                for (slot in 0 until layout.slotCount) {
                    val spec = computeTileRenderSpec(layout, slot, preset, isFocused = false)
                    assertEquals("width must be even", 0, spec.width % 2)
                    assertEquals("height must be even", 0, spec.height % 2)
                    assertTrue("fps=${spec.fps} must evenly divide 60Hz/180Hz", spec.fps in allowedFps)
                    assertEquals(spec.width * spec.height * 4, spec.frameBytes)
                    assertEquals(spec.width * spec.height * 3 / 2, spec.nv12FrameBytes)
                }
            }
        }
        val grid2x2 = computeTileRenderSpec(MultiViewLayout.GRID_2X2, 0, MultiViewQualityPreset.BALANCED)
        assertEquals(960, grid2x2.width)
        assertEquals(540, grid2x2.height)
        assertEquals(30, grid2x2.fps)

        val heroBalanced = computeTileRenderSpec(MultiViewLayout.ONE_PLUS_TWO, 0, MultiViewQualityPreset.BALANCED)
        assertEquals(1280, heroBalanced.width)
        assertEquals(720, heroBalanced.height)
        assertEquals(60, heroBalanced.fps)

        val grid2x2High = computeTileRenderSpec(MultiViewLayout.GRID_2X2, 2, MultiViewQualityPreset.HIGH)
        assertEquals(1280, grid2x2High.width)
        assertEquals(720, grid2x2High.height)
        assertEquals(60, grid2x2High.fps)

        val focusedHigh = computeTileRenderSpec(MultiViewLayout.GRID_3X3, 4, MultiViewQualityPreset.HIGH, isFocused = true)
        assertEquals(1600, focusedHigh.width)
        assertEquals(900, focusedHigh.height)
        assertEquals(60, focusedHigh.fps)
    }

    @Test
    fun `LibMpvTileSession frame rate throttle preserves full 30fps and 60fps without halving to 15fps or 20fps`() {
        // 1) 60fps target passes every frame without throttling
        assertEquals(0L, LibMpvTileSession.computeMinUploadIntervalNanos(60))

        // 2) 30fps stream (33.33ms cadence with +/-5ms jitter) at target=30fps must skip ZERO frames (not drop to 15fps)
        val min30 = LibMpvTileSession.computeMinUploadIntervalNanos(30)
        var lastStart = 0L
        var rendered30 = 0
        val jitterMs = longArrayOf(0, -4, 3, -5, 4, -3, 5, -2, 2, -4)
        for (i in 0 until 60) {
            val wakeNanos = 1_000_000_000L + i * 33_333_333L + jitterMs[i % jitterMs.size] * 1_000_000L
            if (!LibMpvTileSession.shouldSkipFrameForTargetFps(lastStart, wakeNanos, min30)) {
                lastStart = wakeNanos
                rendered30++
            }
        }
        assertEquals("30fps source targeting 30fps must never halve to 15fps", 60, rendered30)

        // 3) 60fps stream (16.67ms cadence) at target=30fps must render exact 30fps (30 of 60 frames, not 20fps)
        lastStart = 0L
        var rendered60to30 = 0
        for (i in 0 until 60) {
            val wakeNanos = 1_000_000_000L + i * 16_666_667L
            if (!LibMpvTileSession.shouldSkipFrameForTargetFps(lastStart, wakeNanos, min30)) {
                lastStart = wakeNanos
                rendered60to30++
            }
        }
        assertEquals("60fps source targeting 30fps must deliver exact 30fps", 30, rendered60to30)

        // 4) 60fps stream at target=15fps (ECO dense 3x3) must render exact 15fps (15 of 60 frames)
        val min15 = LibMpvTileSession.computeMinUploadIntervalNanos(15)
        lastStart = 0L
        var rendered60to15 = 0
        for (i in 0 until 60) {
            val wakeNanos = 1_000_000_000L + i * 16_666_667L
            if (!LibMpvTileSession.shouldSkipFrameForTargetFps(lastStart, wakeNanos, min15)) {
                lastStart = wakeNanos
                rendered60to15++
            }
        }
        assertEquals("60fps source targeting 15fps must deliver exact 15fps", 15, rendered60to15)
    }

    @Test
    fun `buildLiveArgs generates D3D11 VRAM-side fps drop, NV12, 10-bit P010 fallback and RTMP-safe args`() {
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
            fps = 30,
            scaleMode = MultiViewScaleMode.COVER,
            hwaccel = "d3d11va",
        )
        assertFalse("Must never pass -flags low_delay (disables FF_THREAD_FRAME)", dualArgs.contains("low_delay"))
        assertTrue(dualArgs.contains("-hwaccel"))
        assertTrue(dualArgs.contains("d3d11va"))
        assertTrue(dualArgs.contains("-hwaccel_output_format"))
        assertTrue(dualArgs.contains("d3d11"))
        assertTrue(dualArgs.contains("-fps_mode"))
        assertTrue(dualArgs.contains("passthrough"))
        assertTrue(dualArgs.contains("nv12"))
        assertTrue(dualArgs.contains("tcp://127.0.0.1:12345"))
        assertTrue(dualArgs.contains("pipe:1"))
        val vfArg = dualArgs.first { it.contains("force_original_aspect_ratio=increase") }
        assertTrue(vfArg.startsWith("setpts=PTS-STARTPTS,"))
        assertTrue(vfArg.contains("flags=fast_bilinear"))
        assertTrue(vfArg.contains("crop=960:540"))
        assertTrue(vfArg.contains("setsar=1"))
        assertTrue(vfArg.contains("hwdownload,format=nv12"))
        assertTrue("fps filter must precede hwdownload to drop excess frames in VRAM", vfArg.indexOf("fps=30") < vfArg.indexOf("hwdownload"))
        assertTrue("hwdownload must precede CPU scale", vfArg.indexOf("hwdownload") < vfArg.indexOf("scale="))

        // 10-bit HEVC HDR (Bilibili 真彩HDR) P010LE fallback tier
        val p010Args = MultiViewTilePlayer.buildLiveArgs(
            ffmpegPath = "ffmpeg.exe",
            input = httpInput,
            mode = MultiViewTilePlayer.PipeMode.VIDEO_ONLY,
            videoPort = 12349,
            width = 1280,
            height = 720,
            fps = 30,
            scaleMode = MultiViewScaleMode.FIT,
            decodeTier = MultiViewTilePlayer.VideoDecodeTier.D3D11_P010,
        )
        val p010Vf = p010Args[p010Args.indexOf("-vf") + 1]
        assertTrue(p010Vf.contains("fps=30,hwdownload,format=p010le,scale="))
        assertTrue(p010Vf.endsWith(",format=nv12"))

        // Decode tier fallback ladder checks
        assertTrue(
            MultiViewTilePlayer.detectHwDownloadFormatMismatchFromStderr(
                "[hwdownload @ 0001] Invalid output format nv12 for hwframe download.",
            ),
        )
        assertEquals(
            MultiViewTilePlayer.VideoDecodeTier.D3D11_P010,
            MultiViewTilePlayer.nextDecodeTierOnFailure(
                MultiViewTilePlayer.VideoDecodeTier.D3D11_NV12,
                formatMismatch = true,
                hwaccelFailed = false,
            ),
        )
        assertEquals(
            MultiViewTilePlayer.VideoDecodeTier.SOFTWARE_NV12,
            MultiViewTilePlayer.nextDecodeTierOnFailure(
                MultiViewTilePlayer.VideoDecodeTier.D3D11_P010,
                formatMismatch = true,
                hwaccelFailed = false,
            ),
        )
        assertEquals(
            MultiViewTilePlayer.VideoDecodeTier.SOFTWARE_NV12,
            MultiViewTilePlayer.nextDecodeTierOnFailure(
                MultiViewTilePlayer.VideoDecodeTier.D3D11_NV12,
                formatMismatch = false,
                hwaccelFailed = true,
            ),
        )
        assertNull(
            MultiViewTilePlayer.nextDecodeTierOnFailure(
                MultiViewTilePlayer.VideoDecodeTier.SOFTWARE_NV12,
                formatMismatch = true,
                hwaccelFailed = true,
            ),
        )

        val audioOnlyArgs = MultiViewTilePlayer.buildLiveArgs(
            ffmpegPath = "ffmpeg.exe",
            input = httpInput,
            mode = MultiViewTilePlayer.PipeMode.AUDIO_ONLY,
            videoPort = 0,
            width = 640,
            height = 360,
            fps = 30,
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

    @Test
    fun `ManagedSkiaFrame NV12 SkSL shader accurately converts BT709 colors and releases cleanly`() {
        assertTrue("Skiko runtime must support NV12 SkSL shader", ManagedSkiaFrame.isNv12Supported())

        fun solidNv12(w: Int, h: Int, y: Int, u: Int, v: Int): ByteArray {
            val out = ByteArray(w * h * 3 / 2)
            val yLen = w * h
            out.fill(y.toByte(), 0, yLen)
            var idx = yLen
            while (idx + 1 < out.size) {
                out[idx] = u.toByte()
                out[idx + 1] = v.toByte()
                idx += 2
            }
            return out
        }

        // Known BT.709 limited-range NV12 test colors: (name, Y, U, V, expectedR, expectedG, expectedB)
        data class ColorCase(val name: String, val y: Int, val u: Int, val v: Int, val er: Int, val eg: Int, val eb: Int)
        val cases = listOf(
            ColorCase("Black", 16, 128, 128, 0, 0, 0),
            ColorCase("White", 235, 128, 128, 255, 255, 255),
            ColorCase("Red", 63, 102, 240, 255, 0, 0),
            ColorCase("Green", 173, 42, 26, 0, 255, 0),
            ColorCase("Blue", 32, 240, 118, 0, 0, 255),
        )

        for (c in cases) {
            val frame = ManagedSkiaFrame.fromNv12Bytes(
                nv12Bytes = solidNv12(16, 16, c.y, c.u, c.v),
                width = 16,
                height = 16,
                colorSpace = VideoColorSpace.BT709,
            )
            try {
                assertTrue(frame.isNv12)
                val img = frame.toAwtImageOrNull()
                assertNotNull("NV12 frame ${c.name} must render to BufferedImage", img)
                val rgb = img!!.getRGB(8, 8)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                assertTrue("${c.name} R expected ~${c.er} got $r", kotlin.math.abs(r - c.er) <= 6)
                assertTrue("${c.name} G expected ~${c.eg} got $g", kotlin.math.abs(g - c.eg) <= 6)
                assertTrue("${c.name} B expected ~${c.eb} got $b", kotlin.math.abs(b - c.eb) <= 6)
            } finally {
                frame.release()
                assertTrue("NV12 native images must close on zero refs", frame.isReleased)
            }
        }
    }

    @Test
    fun `WindowsTimerPrecision refcounts leases idempotently and cleans up on shutdown`() {
        var beginCalls = 0
        var endCalls = 0
        WindowsTimerPrecision.installBackendForTest(
            object : WindowsTimerPrecision.Backend {
                override fun beginPeriod(periodMs: Int): Boolean {
                    assertEquals(1, periodMs)
                    beginCalls++
                    return true
                }

                override fun endPeriod(periodMs: Int): Boolean {
                    assertEquals(1, periodMs)
                    endCalls++
                    return true
                }
            },
        )
        try {
            val l1 = WindowsTimerPrecision.acquire("t1")
            val l2 = WindowsTimerPrecision.acquire("t2")
            assertEquals(1, beginCalls)
            assertEquals(0, endCalls)
            assertTrue(WindowsTimerPrecision.isActive)

            // Double close on l1 must be idempotent and NOT drop count below 1
            l1.close()
            l1.close()
            assertEquals(1, WindowsTimerPrecision.activeLeaseCount)
            assertEquals(0, endCalls)

            l2.close()
            assertEquals(0, WindowsTimerPrecision.activeLeaseCount)
            assertEquals(1, endCalls)
            assertFalse(WindowsTimerPrecision.isActive)

            // Shutdown force-restores leaked leases
            WindowsTimerPrecision.acquire("leaked")
            assertEquals(2, beginCalls)
            WindowsTimerPrecision.shutdown()
            assertEquals(2, endCalls)
            assertFalse(WindowsTimerPrecision.isActive)
        } finally {
            WindowsTimerPrecision.installBackendForTest(null)
        }
    }

    @Test
    fun `MultiViewFramePacer absorbs 28-frame CDN burst with zero drops and VSync mailbox batches slots`() {
        val pacer = MultiViewFramePacer(frameBytes = 16, targetFps = 60, capacity = MultiViewFramePacer.DEFAULT_CAPACITY)
        val presented = mutableListOf<Byte>()
        val presenter = Thread {
            pacer.runPresentationLoop(
                nowNanosProvider = System::nanoTime,
                parkNanosStrategy = { /* synthetic fast test: no real sleep */ },
            ) { bytes ->
                presented += bytes[0]
            }
        }
        presenter.start()
        try {
            for (i in 1..28) {
                val buf = pacer.borrowWriteBuffer()
                buf[0] = i.toByte()
                assertTrue(pacer.enqueue(buf))
            }
            val deadline = System.currentTimeMillis() + 1_500L
            while (presented.size < 28 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L)
            }
            assertEquals("All 28 burst frames must be absorbed without dropping", 28, presented.size)
            assertEquals(0L, pacer.droppedCount())
        } finally {
            pacer.close()
            presenter.join(500L)
        }

        // Unified VSync staging mailbox batches multiple dirty slots in one call
        val f0 = ManagedSkiaFrame(SkiaImage.makeRaster(ImageInfo(4, 4, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), ByteArray(4 * 4 * 4), 16))
        val f2 = ManagedSkiaFrame(SkiaImage.makeRaster(ImageInfo(4, 4, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), ByteArray(4 * 4 * 4), 16))
        try {
            assertFalse(MultiViewController.hasPendingMediaUpdates())
            MultiViewController.stageFrameForTest(0, f0)
            MultiViewController.stageFrameForTest(2, f2)
            assertTrue(MultiViewController.hasPendingMediaUpdates())
            assertTrue(MultiViewController.syncStagedMediaToUi())
            assertFalse(MultiViewController.hasPendingMediaUpdates())
            assertEquals(f0, MultiViewController.frameStateFor(0).value)
            assertEquals(f2, MultiViewController.frameStateFor(2).value)
            assertFalse("Second sync with no new frames must be a no-op", MultiViewController.syncStagedMediaToUi())
        } finally {
            MultiViewController.resetForTest()
            f0.release()
            f2.release()
        }
    }

    @Test
    fun `classifyNoVideoFailure never demotes 10-bit HDR or hwaccel failure to AUDIO_ONLY when audio PCM arrives first`() {
        // Bilibili 10-bit HDR dual-output: PCM arrives first, then hwdownload fails with invalid nv12 -> must step to D3D11_P010
        val hdrOutcome = MultiViewTilePlayer.classifyNoVideoFailure(
            mode = MultiViewTilePlayer.PipeMode.DUAL_AV,
            decodeTier = MultiViewTilePlayer.VideoDecodeTier.D3D11_NV12,
            gotAudioChunk = true,
            stderrSummary = "[hwdownload @ 0001] Invalid output format nv12 for hwframe download.\n[vf#0:0] Error reinitializing filters!",
        )
        assertNull("10-bit HDR must NOT demote to AUDIO_ONLY", hdrOutcome.fallbackMode)
        assertTrue(hdrOutcome.hwDownloadFormatMismatch)

        // Hardware filter graph mismatch (e.g. H.264 4:4:4) with PCM already received -> must step to SOFTWARE_NV12
        val hwFilterOutcome = MultiViewTilePlayer.classifyNoVideoFailure(
            mode = MultiViewTilePlayer.PipeMode.DUAL_AV,
            decodeTier = MultiViewTilePlayer.VideoDecodeTier.D3D11_NV12,
            gotAudioChunk = true,
            stderrSummary = "Impossible to convert between the formats supported by the filter 'Parsed_fps_1' and the filter 'auto_scale_0'",
        )
        assertNull(hwFilterOutcome.fallbackMode)
        assertTrue(hwFilterOutcome.hwaccelFailed)

        // Genuine audio-only stream (no video stream in container) -> immediate AUDIO_ONLY regardless of decode tier
        val genuineAudioOnly = MultiViewTilePlayer.classifyNoVideoFailure(
            mode = MultiViewTilePlayer.PipeMode.DUAL_AV,
            decodeTier = MultiViewTilePlayer.VideoDecodeTier.D3D11_NV12,
            gotAudioChunk = false,
            stderrSummary = "Stream map '0:V:0' matches no streams.",
        )
        assertEquals(MultiViewTilePlayer.PipeMode.AUDIO_ONLY, genuineAudioOnly.fallbackMode)

        // Fake video header audio radio after already falling back to software decode -> demote to AUDIO_ONLY
        val swFakeVideoOutcome = MultiViewTilePlayer.classifyNoVideoFailure(
            mode = MultiViewTilePlayer.PipeMode.DUAL_AV,
            decodeTier = MultiViewTilePlayer.VideoDecodeTier.SOFTWARE_NV12,
            gotAudioChunk = true,
            stderrSummary = "",
        )
        assertEquals(MultiViewTilePlayer.PipeMode.AUDIO_ONLY, swFakeVideoOutcome.fallbackMode)
    }

    @Test
    fun `LibMpvRuntime discovery, 64-byte stride alignment, header sanitization and real libmpv frame render`() {
        assertEquals(64, LibMpvTileSession.align64(4))
        assertEquals(2560, LibMpvTileSession.align64(640 * 4))
        assertEquals(3456, LibMpvTileSession.align64(854 * 4))
        assertEquals("Referer: https://live.bilibili.com/", LibMpvTileSession.sanitizeHeaderPart("Referer: https://live.bilibili.com/\r\n"))

        val tempDir = Files.createTempDirectory("melocap-mpv-loc").toFile()
        try {
            val fakeDll = File(tempDir, "libmpv-2.dll").apply { writeBytes(byteArrayOf(0)) }
            val candidates = LibMpvRuntime.discoverCandidates(
                ffmpegPath = File(tempDir, "ffmpeg.exe").absolutePath,
                isWindows = true,
                explicitProp = null,
                explicitEnv = null,
                userDir = tempDir.absolutePath,
            )
            assertTrue("Expected discovered libmpv-2.dll in candidates", candidates.contains(fakeDll.absolutePath))
        } finally {
            tempDir.deleteRecursively()
        }

        // If libmpv-2.dll is installed on this host, verify real end-to-end frame decode + ManagedSkiaFrame render + clean teardown
        val api = LibMpvRuntime.loadOrNull() ?: return
        val ffmpeg = com.liverec.desktop.postprocess.FFmpegEngine.resolveFfmpegPath("")
        val sampleMp4 = Files.createTempFile("melocap-mpv-sample-", ".mp4").toFile()
        try {
            val gen = ProcessBuilder(
                ffmpeg, "-v", "error", "-y",
                "-f", "lavfi", "-i", "color=c=0x2288EE:s=320x180:r=30:d=4.0",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo:d=4.0",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest", sampleMp4.absolutePath,
            ).redirectErrorStream(true).start()
            if (!gen.waitFor(10, TimeUnit.SECONDS) || gen.exitValue() != 0) return

            val frames = CopyOnWriteArrayList<ManagedSkiaFrame>()
            val gotFirst = CountDownLatch(1)
            val gotResized = CountDownLatch(1)
            val session = LibMpvTileSession(
                api = api,
                slotIndex = 0,
                label = "unit-test",
                renderSpec = MultiViewRenderSpec(320, 180, 30),
                initialScaleMode = MultiViewScaleMode.FIT,
                isLocalRelay = false,
                initialAudioEnabled = false,
                initialVolume = 0f,
                onFrame = { f ->
                    frames += f
                    gotFirst.countDown()
                    if (f.width == 480 && f.height == 270) {
                        gotResized.countDown()
                    }
                },
                onFirstVideo = { gotFirst.countDown() },
                onAudioOnly = {},
            )
            val worker = Thread {
                session.runBlocking(
                    input = MediaInput.RemoteSingle(url = sampleMp4.absolutePath, isLive = false),
                    audioOnlyHint = false,
                    isDisposed = { false },
                )
            }
            worker.start()
            try {
                assertTrue("libmpv must render at least 1 frame", gotFirst.await(8, TimeUnit.SECONDS))
                // Dynamic live updates (audio, scaleMode, slotIndex, renderSpec resize) while playing must NOT reconnect or crash
                session.updateSlotIndex(2)
                session.updateAudio(false, 0.5f)
                session.updateScaleMode(MultiViewScaleMode.COVER)
                session.updateRenderSpec(MultiViewRenderSpec(480, 270, 30))
                assertTrue("libmpv must live-resize to 480x270 without reconnecting", gotResized.await(4, TimeUnit.SECONDS))

                // Suspend render -> frame emissions pause while stream stays alive, then resume immediately
                session.setRenderSuspended(true)
                Thread.sleep(150L)
                val countWhileSuspended = frames.size
                Thread.sleep(200L)
                assertTrue(
                    "Suspended libmpv session should stop emitting frames (before=$countWhileSuspended after=${frames.size})",
                    frames.size <= countWhileSuspended + 1,
                )
                session.setRenderSuspended(false)
                val countBeforeResume = frames.size
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (frames.size <= countBeforeResume && System.nanoTime() < deadline) {
                    Thread.sleep(30L)
                }
                assertTrue("Resumed libmpv session must emit fresh frames without reconnect", frames.size > countBeforeResume)
            } finally {
                session.requestStop()
                assertTrue("libmpv session must finish cleanly on stop", session.awaitFinished(4_000L))
                worker.join(2_000L)
            }
            assertTrue("Expected rendered ManagedSkiaFrame(s)", frames.isNotEmpty())
            val sampleAwt = frames.last().toAwtImageOrNull()
            assertNotNull("libmpv rgb0 frame must convert cleanly to AWT snapshot", sampleAwt)
            assertEquals(480, sampleAwt!!.width)
            assertEquals(270, sampleAwt.height)
            // Verify color roughly matches 0x2288EE (R≈34, G≈136, B≈238, A=255) confirming rgb0 -> RGB_888X is opaque and NOT R/B swapped!
            val rgb = sampleAwt.getRGB(240, 135)
            val a = (rgb ushr 24) and 0xFF
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            assertTrue("Frame must be opaque and Blue channel must dominate over Red (no R/B swap): a=$a r=$r g=$g b=$b", a == 255 && b > 180 && r < 90 && g in 95..175)
            frames.forEach { it.release() }
        } finally {
            sampleMp4.delete()
        }
    }

    @Test
    fun `directorCutMode defaults to true, migrates v1 config once, and preserves explicit v2 false`() {
        assertTrue("New MultiViewPrefs must enable directorCutMode by default", MultiViewPrefs().directorCutMode)
        assertTrue("Controller default directorCutMode must be true", MultiViewController.state.value.directorCutMode)

        // Legacy v1 JSON (no prefsVersion, directorCutMode=false) migrates once to true
        val legacyJson = """{"multiViewPrefs":{"layout":"one_plus_two","directorCutMode":false}}"""
        val migrated = ConfigCodec.decodeConfig(org.json.JSONObject(legacyJson)).multiViewPrefs
        assertEquals(MultiViewPrefs.CURRENT_PREFS_VERSION, migrated.prefsVersion)
        assertTrue("Legacy v1 config must migrate directorCutMode to true once", migrated.directorCutMode)

        // Explicit v2 JSON with directorCutMode=false must stay false on roundtrip
        val disabledV2 = MultiViewPrefs(directorCutMode = false)
        val roundtripped = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(MonitorConfig(multiViewPrefs = disabledV2))).multiViewPrefs
        assertFalse("Explicitly disabled v2 directorCutMode must stay false", roundtripped.directorCutMode)
    }

    @Test
    fun `assignFirstAvailableSlot replaces current slot when full and promotes sub-tile in director cut`() {
        // 1) SINGLE layout full -> clicking another streamer replaces slot 0 immediately
        MultiViewController.setLayout(MultiViewLayout.SINGLE)
        val r1 = MultiViewController.assignFirstAvailableSlot("s1")
        assertEquals(MultiViewAssignResult(0, MultiViewAssignAction.FILLED_EMPTY), r1)
        val r2 = MultiViewController.assignFirstAvailableSlot("s2")
        assertEquals(MultiViewAssignResult(0, MultiViewAssignAction.REPLACED_CURRENT), r2)
        assertEquals(listOf("s2"), MultiViewController.state.value.tiles.map { it.streamerId })

        // 2) 1+2 layout with default directorCutMode=true:
        //    - clicking already-assigned sub-tile promotes it to hero slot 0
        //    - clicking unassigned streamer when full replaces hero slot 0
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        MultiViewController.assignSlot(0, "a")
        MultiViewController.assignSlot(1, "b")
        MultiViewController.assignSlot(2, "c")
        val promoted = MultiViewController.assignFirstAvailableSlot("c")
        assertEquals(MultiViewAssignResult(0, MultiViewAssignAction.PROMOTED_EXISTING), promoted)
        assertEquals(listOf("c", "b", "a"), MultiViewController.state.value.tiles.map { it.streamerId })

        val replacedHero = MultiViewController.assignFirstAvailableSlot("d")
        assertEquals(MultiViewAssignResult(0, MultiViewAssignAction.REPLACED_CURRENT), replacedHero)
        assertEquals(listOf("d", "b", "a"), MultiViewController.state.value.tiles.map { it.streamerId })

        // 3) 2x2 full -> replaces active soloSlotIndex; focused mode -> replaces focusedSlotIndex
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        MultiViewController.assignSlot(0, "x0")
        MultiViewController.assignSlot(1, "x1")
        MultiViewController.assignSlot(2, "x2")
        MultiViewController.assignSlot(3, "x3")
        MultiViewController.selectAudioSlot(2)
        val replacedSolo = MultiViewController.assignFirstAvailableSlot("x4")
        assertEquals(MultiViewAssignResult(2, MultiViewAssignAction.REPLACED_CURRENT), replacedSolo)
        assertEquals("x4", MultiViewController.state.value.tiles[2].streamerId)
        assertEquals(2, MultiViewController.state.value.soloSlotIndex)

        // Clicking an already-assigned streamer in 2x2 switches audio to it
        val switched = MultiViewController.assignFirstAvailableSlot("x1")
        assertEquals(MultiViewAssignResult(1, MultiViewAssignAction.SWITCHED_EXISTING), switched)
        assertEquals(1, MultiViewController.state.value.soloSlotIndex)

        // Focused slot replacement
        MultiViewController.toggleFocusSlot(3)
        val replacedFocused = MultiViewController.assignFirstAvailableSlot("x5")
        assertEquals(MultiViewAssignResult(3, MultiViewAssignAction.REPLACED_CURRENT), replacedFocused)
        assertEquals("x5", MultiViewController.state.value.tiles[3].streamerId)
        assertEquals(3, MultiViewController.state.value.focusedSlotIndex)
    }

    @Test
    fun `reconcile reuses active players across swap, promote, layout change, focus and tab standby without reload`() {
        val s1 = Streamer(id = "s1", platform = PlatformId.BILIBILI, roomInput = "101", roomId = "101")
        val s2 = Streamer(id = "s2", platform = PlatformId.BILIBILI, roomInput = "102", roomId = "102")
        val s3 = Streamer(id = "s3", platform = PlatformId.BILIBILI, roomInput = "103", roomId = "103")
        val t0 = System.currentTimeMillis()
        val statuses = mapOf(
            "s1" to RoomStatus("s1", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
            "s2" to RoomStatus("s2", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
            "s3" to RoomStatus("s3", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
        )
        MultiViewController.streamResolverOverrideForTest = { _, _ ->
            kotlinx.coroutines.delay(60_000L)
            throw com.liverec.desktop.platform.StreamNotAvailableException("cancelled")
        }
        MultiViewController.setSnapshotAndEvaluateOfflineForTest(listOf(s1, s2, s3), statuses, nowMillis = t0)
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        MultiViewController.assignSlot(0, "s1")
        MultiViewController.assignSlot(1, "s2")
        MultiViewController.assignSlot(2, "s3")
        MultiViewController.setScreenVisible(true)

        val p1 = MultiViewController.activePlayerRefForTest(0)
        val p2 = MultiViewController.activePlayerRefForTest(1)
        val p3 = MultiViewController.activePlayerRefForTest(2)
        assertNotNull(p1)
        assertNotNull(p2)
        assertNotNull(p3)

        // 1) Swap slots 0 <-> 2: exact same player instances migrate with zero reload
        MultiViewController.swapSlots(0, 2)
        assertSame("s3 player must migrate to slot 0 without reload", p3, MultiViewController.activePlayerRefForTest(0))
        assertSame("s1 player must migrate to slot 2 without reload", p1, MultiViewController.activePlayerRefForTest(2))
        assertSame("s2 player must remain untouched at slot 1", p2, MultiViewController.activePlayerRefForTest(1))

        // 2) Director-cut promote sub-tile 1 to hero slot 0: zero reload
        MultiViewController.promoteSlotToHeroAndListen(1)
        assertSame("s2 player must promote to slot 0 without reload", p2, MultiViewController.activePlayerRefForTest(0))
        assertSame("s3 player must move to slot 1 without reload", p3, MultiViewController.activePlayerRefForTest(1))

        // 3) Layout change 1+2 -> 2x2 -> 1+5: all 3 players reused without reload
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        assertSame(p2, MultiViewController.activePlayerRefForTest(0))
        assertSame(p3, MultiViewController.activePlayerRefForTest(1))
        assertSame(p1, MultiViewController.activePlayerRefForTest(2))
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_FIVE)
        assertSame(p2, MultiViewController.activePlayerRefForTest(0))
        assertSame(p3, MultiViewController.activePlayerRefForTest(1))
        assertSame(p1, MultiViewController.activePlayerRefForTest(2))

        // 4) Single-tile focus & exit focus: focused tile + other tiles stay alive without reload
        MultiViewController.toggleFocusSlot(1)
        assertSame(p3, MultiViewController.activePlayerRefForTest(1))
        assertSame("Non-focused tile must stay warm-standby during focus", p2, MultiViewController.activePlayerRefForTest(0))
        assertSame("Non-focused tile must stay warm-standby during focus", p1, MultiViewController.activePlayerRefForTest(2))
        MultiViewController.clearFocusSlot()
        assertSame(p2, MultiViewController.activePlayerRefForTest(0))
        assertSame(p3, MultiViewController.activePlayerRefForTest(1))
        assertSame(p1, MultiViewController.activePlayerRefForTest(2))

        // 5) Leaving MultiView tab enters 30s warm standby; returning reuses all players with zero reload
        MultiViewController.setScreenVisible(false)
        assertFalse(MultiViewController.state.value.active)
        assertTrue("Leaving MultiView must arm 30s standby stop timer", MultiViewController.hasPendingStandbyStopForTest())
        assertSame(p2, MultiViewController.activePlayerRefForTest(0))
        MultiViewController.setScreenVisible(true)
        assertTrue(MultiViewController.state.value.active)
        assertFalse("Returning to MultiView must cancel standby timer", MultiViewController.hasPendingStandbyStopForTest())
        assertSame(p2, MultiViewController.activePlayerRefForTest(0))
        assertSame(p3, MultiViewController.activePlayerRefForTest(1))
        assertSame(p1, MultiViewController.activePlayerRefForTest(2))

        // 5b) Popout -> dock to main window keeps active=true and reuses exact players without transient drop
        MultiViewController.setPoppedOut(true)
        MultiViewController.setScreenVisible(false)
        assertTrue(MultiViewController.state.value.active)
        MultiViewController.requestDockToMain()
        assertTrue("poppedOut must stay true until main window mounts MultiView", MultiViewController.state.value.poppedOut)
        assertTrue("active must never transiently drop during dock-to-main", MultiViewController.state.value.active)
        MultiViewController.setScreenVisible(true)
        assertFalse("poppedOut must clear once main window becomes visible", MultiViewController.state.value.poppedOut)
        assertTrue(MultiViewController.state.value.active)
        assertSame(p2, MultiViewController.activePlayerRefForTest(0))
        assertSame(p3, MultiViewController.activePlayerRefForTest(1))
        assertSame(p1, MultiViewController.activePlayerRefForTest(2))

        // 6) Explicit quality preset change DOES recreate players to request new upstream quality
        MultiViewController.setQualityPreset(MultiViewQualityPreset.HIGH)
        val p2High = MultiViewController.activePlayerRefForTest(0)
        assertNotNull(p2High)
        assertTrue("Explicit quality preset change must recreate player", p2High !== p2)
    }

    @Test
    fun `per-tile independent quality overrides only recreate target slot and roundtrip via ConfigCodec`() {
        val s1 = Streamer(id = "q1", platform = PlatformId.BILIBILI, roomInput = "201", roomId = "201")
        val s2 = Streamer(id = "q2", platform = PlatformId.BILIBILI, roomInput = "202", roomId = "202")
        val t0 = System.currentTimeMillis()
        val statuses = mapOf(
            "q1" to RoomStatus("q1", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
            "q2" to RoomStatus("q2", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = t0),
        )
        MultiViewController.streamResolverOverrideForTest = { _, _ ->
            kotlinx.coroutines.delay(60_000L)
            throw com.liverec.desktop.platform.StreamNotAvailableException("cancelled")
        }
        MultiViewController.setSnapshotAndEvaluateOfflineForTest(listOf(s1, s2), statuses, nowMillis = t0)
        MultiViewController.setLayout(MultiViewLayout.DUAL)
        MultiViewController.assignSlot(0, "q1")
        MultiViewController.assignSlot(1, "q2")
        MultiViewController.setScreenVisible(true)

        val p0Before = MultiViewController.activePlayerRefForTest(0)
        val p1Before = MultiViewController.activePlayerRefForTest(1)
        assertNotNull(p0Before)
        assertNotNull(p1Before)

        // Setting per-tile render quality on slot 1 recreates ONLY slot 1; slot 0 stays completely untouched
        MultiViewController.setSlotQualityPresetOverride(1, MultiViewQualityPreset.HIGH)
        assertSame("Untouched slot 0 must NOT reload when slot 1 changes quality", p0Before, MultiViewController.activePlayerRefForTest(0))
        val p1AfterPreset = MultiViewController.activePlayerRefForTest(1)
        assertNotNull(p1AfterPreset)
        assertTrue("Slot 1 must recreate for independent preset", p1AfterPreset !== p1Before)
        assertEquals(MultiViewQualityPreset.HIGH, MultiViewController.state.value.tiles[1].qualityPresetOverride)
        assertNull(MultiViewController.state.value.tiles[0].qualityPresetOverride)

        // Setting per-tile upstream stream quality on slot 0 recreates ONLY slot 0
        MultiViewController.setSlotStreamQualityOverride(0, 10000)
        assertSame("Slot 1 must stay untouched when slot 0 changes upstream quality", p1AfterPreset, MultiViewController.activePlayerRefForTest(1))
        assertEquals(10000, MultiViewController.state.value.tiles[0].streamQualityOverride)
        assertEquals(
            10000,
            pickPreviewQualityCode(PlatformId.BILIBILI, isHeroOrFocused = false, qualityPreset = MultiViewQualityPreset.ECO, streamQualityOverride = 10000),
        )

        // ConfigCodec roundtrip preserves per-tile quality, danmaku persistence, split ratios, freeform rects & popout coords
        val prefs = MultiViewPrefs(
            layout = MultiViewLayout.FREEFORM,
            tileQualityPresetOverrides = mapOf("q1" to MultiViewQualityPreset.HIGH, "q2" to MultiViewQualityPreset.ECO),
            tileStreamQualityOverrides = mapOf("q1" to 10000),
            danmakuStreamerIds = setOf("q1"),
            danmakuDisplayModeOverride = com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM,
            tileDanmakuModeOverrides = mapOf("q2" to com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING),
            gridSplitRatios = mapOf("one_plus_two_x" to 0.72f),
            freeformRects = mapOf(0 to com.liverec.desktop.data.MultiViewWindowRect(0.05f, 0.08f, 0.55f, 0.60f, zIndex = 3)),
            popoutX = 1920,
            popoutY = 48,
        )
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(MonitorConfig(multiViewPrefs = prefs))).multiViewPrefs
        assertEquals(MultiViewLayout.FREEFORM, decoded.layout)
        assertEquals(MultiViewQualityPreset.HIGH, decoded.tileQualityPresetOverrides["q1"])
        assertEquals(10000, decoded.tileStreamQualityOverrides["q1"])
        assertEquals(setOf("q1"), decoded.danmakuStreamerIds)
        assertEquals(com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM, decoded.danmakuDisplayModeOverride)
        assertEquals(com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING, decoded.tileDanmakuModeOverrides["q2"])
        assertEquals(0.72f, decoded.gridSplitRatios["one_plus_two_x"] ?: 0f, 0.002f)
        assertEquals(3, decoded.freeformRects[0]?.zIndex)
        assertEquals(1920, decoded.popoutX)
        assertEquals(48, decoded.popoutY)
    }

    @Test
    fun `freeform windows, grid split ratios, focus digit switching, danmaku independence and libmpv VU math behave deterministically`() {
        // 1) Freeform window z-ordering, resize, arrange and magnetic snapping
        MultiViewController.setLayout(MultiViewLayout.FREEFORM)
        MultiViewController.assignSlot(0, "f1")
        MultiViewController.assignSlot(1, "f2")
        MultiViewController.updateFreeformRect(0, com.liverec.desktop.data.MultiViewWindowRect(0.02f, 0.02f, 0.65f, 0.70f, 1), persist = true)
        MultiViewController.bringFreeformSlotToFront(0)
        val z0 = MultiViewController.state.value.freeformRects[0]!!.zIndex
        val z1 = MultiViewController.state.value.freeformRects[1]!!.zIndex
        assertTrue("Brought-to-front window must sit above sibling (z0=$z0, z1=$z1)", z0 > z1)
        MultiViewController.arrangeFreeformGrid()
        val r0 = MultiViewController.state.value.freeformRects[0]!!
        val r1 = MultiViewController.state.value.freeformRects[1]!!
        assertTrue("Auto-arranged 2 freeform windows must not overlap horizontally", r0.x + r0.width <= r1.x + 0.001f)

        // 2) Grid split ratio custom & reset
        MultiViewController.setGridSplitRatio("dual_x", 0.70f, persist = true)
        assertEquals(0.70f, MultiViewController.state.value.gridSplitRatios["dual_x"] ?: 0f, 0.001f)
        MultiViewController.resetGridSplitRatio("dual_x")
        assertNull(MultiViewController.state.value.gridSplitRatios["dual_x"])

        // 3) Focus digit switching & multi-listen selectedSlotIndex tracking
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        MultiViewController.setSoloMode(false)
        MultiViewController.selectAudioSlot(1)
        assertEquals(1, MultiViewController.state.value.selectedSlotIndex)
        MultiViewController.toggleFocusSlot(0)
        assertEquals(0, MultiViewController.state.value.focusedSlotIndex)
        MultiViewController.focusOrSelectDigitSlot(1)
        assertEquals("Digit key in focus mode must switch focused slot directly", 1, MultiViewController.state.value.focusedSlotIndex)
        assertEquals(1, MultiViewController.state.value.selectedSlotIndex)

        // 4) Monitoring room independent danmaku mode & per-slot override
        MultiViewController.setDanmakuDisplayModeOverride(com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM)
        MultiViewController.setSlotDanmakuDisplayModeOverride(0, com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING)
        assertEquals(com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM, MultiViewController.state.value.danmakuDisplayModeOverride)
        assertEquals(com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING, MultiViewController.state.value.tiles[0].danmakuDisplayModeOverride)

        // 5) libmpv VU dBFS conversion
        assertEquals(0f, LibMpvTileSession.dbfsToVuLevel(-60f), 0.001f)
        assertEquals(0f, LibMpvTileSession.dbfsToVuLevel(LibMpvTileSession.parseAudioDbValue("-inf")!!), 0.001f)
        assertTrue("Normal speech (-20 dBFS) should map into visible mid-high VU range", LibMpvTileSession.dbfsToVuLevel(-20f) in 0.65f..0.80f)
        assertEquals(1f, LibMpvTileSession.dbfsToVuLevel(-3f), 0.001f)
    }

    @Test
    fun `stage 2 to 5 prefs roundtrip via ConfigCodec preserves strip layouts, transforms, danmaku overrides, audio pro, pip and hotkeys`() {
        val prefs = MultiViewPrefs(
            layout = MultiViewLayout.STRIP_1X4,
            tileVisualTransforms = mapOf(
                "s1" to com.liverec.desktop.data.MultiViewTileVisualTransform(
                    rotationDegrees = 90,
                    mirrored = true,
                    zoom = 2.0f,
                    nightDimmed = true,
                ),
            ),
            autoCatchUpLatency = true,
            showStreamHealthHud = true,
            autoPeakMarkOnSurge = true,
            danmakuStyleOverride = com.liverec.desktop.data.DanmakuStyleConfig(
                displayMode = com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM,
                fontScale = 1.25f,
                opacity = 0.72f,
            ),
            danmakuFilterOverride = com.liverec.desktop.data.DanmakuFilterConfig(
                blockedKeywords = listOf("广告", "刷屏"),
                collapseDuplicates = true,
            ),
            alertKeywords = listOf("抽奖", "口令"),
            audioNormalizeEnabled = true,
            multiListenDuckingEnabled = true,
            multiListenDuckRatio = 0.30f,
            pipWidthDp = 520,
            pipHeightDp = 310,
            pipX = 1280,
            pipY = 640,
            pipOpacity = 0.65f,
            hotkeysEnabled = true,
            hotkeyMute = "Ctrl+Alt+F1",
            hotkeyNextAudio = "Ctrl+Alt+F2",
            hotkeyMarker = "Ctrl+Alt+F3",
            hotkeySnapshot = "Ctrl+Alt+F4",
            hotkeyClickThrough = "Ctrl+Alt+F5",
            scenes = listOf(
                MultiViewScenePreset(
                    id = "sc-strip",
                    name = "竖屏四联",
                    layout = MultiViewLayout.STRIP_1X4,
                    slotStreamerIds = listOf("s1", "s2", "s3", "s4"),
                    scaleMode = MultiViewScaleMode.COVER,
                    tileScaleOverrides = mapOf("s2" to MultiViewScaleMode.FIT),
                    tileQualityPresetOverrides = mapOf("s1" to MultiViewQualityPreset.HIGH),
                    danmakuStreamerIds = setOf("s1", "s3"),
                ),
            ),
        )
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(MonitorConfig(multiViewPrefs = prefs))).multiViewPrefs
        assertEquals(MultiViewLayout.STRIP_1X4, decoded.layout)
        val vt = decoded.tileVisualTransforms["s1"]
        assertNotNull(vt)
        assertEquals(90, vt!!.rotationDegrees)
        assertTrue(vt.mirrored)
        assertEquals(2.0f, vt.zoom, 0.001f)
        assertTrue(vt.nightDimmed)
        assertTrue(decoded.autoCatchUpLatency)
        assertTrue(decoded.showStreamHealthHud)
        assertTrue(decoded.autoPeakMarkOnSurge)
        assertEquals(1.25f, decoded.danmakuStyleOverride?.fontScale ?: 0f, 0.001f)
        assertEquals(listOf("广告", "刷屏"), decoded.danmakuFilterOverride?.blockedKeywords)
        assertEquals(listOf("抽奖", "口令"), decoded.alertKeywords)
        assertTrue(decoded.audioNormalizeEnabled)
        assertTrue(decoded.multiListenDuckingEnabled)
        assertEquals(0.30f, decoded.multiListenDuckRatio, 0.005f)
        assertEquals(520, decoded.pipWidthDp)
        assertEquals(310, decoded.pipHeightDp)
        assertEquals(1280, decoded.pipX)
        assertEquals(640, decoded.pipY)
        assertEquals(0.65f, decoded.pipOpacity, 0.005f)
        assertTrue(decoded.hotkeysEnabled)
        assertEquals("Ctrl+Alt+F1", decoded.hotkeyMute)
        assertEquals("Ctrl+Alt+F5", decoded.hotkeyClickThrough)
        val sc = decoded.scenes.single()
        assertEquals(MultiViewScaleMode.FIT, sc.tileScaleOverrides["s2"])
        assertEquals(MultiViewQualityPreset.HIGH, sc.tileQualityPresetOverrides["s1"])
        assertEquals(setOf("s1", "s3"), sc.danmakuStreamerIds)
    }

    @Test
    fun `LibMpvTileSession catch-up speed hysteresis prevents oscillation in auto and manual modes`() {
        // Auto mode hysteresis: engage > 3.8s -> 1.16x, stay engaged until <= 1.8s -> 1.0x
        assertEquals(1.0f, LibMpvTileSession.computeNextCatchUpSpeed(2.5f, currentSpeed = 1.0f, autoEnabled = true, manualRequested = false), 0.001f)
        assertEquals(1.16f, LibMpvTileSession.computeNextCatchUpSpeed(4.2f, currentSpeed = 1.0f, autoEnabled = true, manualRequested = false), 0.001f)
        assertEquals(1.16f, LibMpvTileSession.computeNextCatchUpSpeed(2.4f, currentSpeed = 1.16f, autoEnabled = true, manualRequested = false), 0.001f)
        assertEquals(1.0f, LibMpvTileSession.computeNextCatchUpSpeed(1.6f, currentSpeed = 1.16f, autoEnabled = true, manualRequested = false), 0.001f)

        // Manual catch-up: engage > 1.15s -> 1.25x, stop <= 1.15s -> 1.0x
        assertEquals(1.25f, LibMpvTileSession.computeNextCatchUpSpeed(2.1f, currentSpeed = 1.0f, autoEnabled = false, manualRequested = true), 0.001f)
        assertEquals(1.0f, LibMpvTileSession.computeNextCatchUpSpeed(0.9f, currentSpeed = 1.25f, autoEnabled = false, manualRequested = true), 0.001f)
    }

    @Test
    fun `undo clear, visual transforms, wall chat aggregation, keyword radar, pip exclusivity and hotkeys behave deterministically`() {
        // 1) Undo clear preserves bindings, audio selection, danmaku and paused slots
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        MultiViewController.assignSlot(0, "u0")
        MultiViewController.assignSlot(1, "u1")
        MultiViewController.assignSlot(2, "u2")
        MultiViewController.selectAudioSlot(1)
        MultiViewController.toggleSlotDanmaku(1)
        MultiViewController.setSlotPaused(2, true)
        val snap = MultiViewController.clearAllSlotsWithUndo()
        assertNotNull(snap)
        assertTrue(MultiViewController.state.value.tiles.all { it.streamerId == null })
        MultiViewController.restoreClearedSlots(snap!!)
        val restored = MultiViewController.state.value
        assertEquals("u0", restored.tiles[0].streamerId)
        assertEquals("u1", restored.tiles[1].streamerId)
        assertEquals("u2", restored.tiles[2].streamerId)
        assertEquals(1, restored.soloSlotIndex)
        assertTrue(restored.tiles[1].danmakuEnabled)
        assertTrue(restored.tiles[2].paused)

        // 2) Visual transforms mutate & reset cleanly
        MultiViewController.rotateSlot90(0)
        MultiViewController.toggleSlotMirror(0)
        val zoom1 = MultiViewController.cycleSlotZoom(0)
        MultiViewController.toggleSlotNightDim(0)
        val vt = MultiViewController.state.value.tiles[0].visualTransform
        assertEquals(90, vt.rotationDegrees)
        assertTrue(vt.mirrored)
        assertEquals(1.5f, zoom1 ?: 0f, 0.001f)
        assertTrue(vt.nightDimmed)
        MultiViewController.resetSlotVisualTransform(0)
        assertTrue(MultiViewController.state.value.tiles[0].visualTransform.isDefault)

        // 3) Aggregated wall chat caps at 200 messages & triggers keyword radar alert
        MultiViewController.setAlertKeywords(listOf("抽奖", "口令"))
        val dummyStreamer = Streamer(id = "u0", platform = PlatformId.BILIBILI, roomInput = "1001", roomId = "1001", displayName = "测试主播")
        for (i in 1..205) {
            MultiViewController.handleWallDanmakuIncoming(
                slotIndex = 0,
                streamer = dummyStreamer,
                item = DanmakuItem(atMillis = i * 100L, text = "普通弹幕 #$i", user = "观众$i", uid = i.toLong()),
            )
        }
        MultiViewController.handleWallDanmakuIncoming(
            slotIndex = 0,
            streamer = dummyStreamer,
            item = DanmakuItem(atMillis = 99999L, text = "快参与抽奖领红包！", user = "房管", uid = 999L),
        )
        val msgs = MultiViewController.wallChatMessages.value
        assertEquals(200, msgs.size)
        assertEquals("抽奖", msgs.last().matchedKeyword)
        assertEquals("抽奖", MultiViewController.keywordAlertStateFor(0).value)
        MultiViewController.clearWallChatMessages()
        assertTrue(MultiViewController.wallChatMessages.value.isEmpty())

        // 4) PiP exclusivity with poppedOut, click-through auto-reset, and cycleNextAudioSlot
        MultiViewController.setPoppedOut(true)
        assertTrue(MultiViewController.state.value.poppedOut)
        assertTrue(MultiViewController.state.value.active)
        MultiViewController.setPipMode(true)
        assertFalse("Entering PiP must clear poppedOut", MultiViewController.state.value.poppedOut)
        assertTrue(MultiViewController.state.value.pipMode)
        assertTrue("PiP must keep MultiView active", MultiViewController.state.value.active)
        MultiViewController.setPipClickThrough(true)
        assertTrue(MultiViewController.state.value.pipClickThrough)
        MultiViewController.setPipMode(false)
        assertFalse("Exiting PiP must always clear click-through", MultiViewController.state.value.pipClickThrough)

        // cycleNextAudioSlot skips empty slot 3 and wraps cleanly
        MultiViewController.selectAudioSlot(0)
        assertEquals(1, MultiViewController.cycleNextAudioSlot())
        assertEquals(2, MultiViewController.cycleNextAudioSlot())
        assertEquals(0, MultiViewController.cycleNextAudioSlot())

        // 5) All 5 default MultiView global hotkeys parse cleanly via HotkeyParser
        for (hk in listOf(
            MultiViewPrefs.DEFAULT_HOTKEY_MUTE,
            MultiViewPrefs.DEFAULT_HOTKEY_NEXT_AUDIO,
            MultiViewPrefs.DEFAULT_HOTKEY_MARKER,
            MultiViewPrefs.DEFAULT_HOTKEY_SNAPSHOT,
            MultiViewPrefs.DEFAULT_HOTKEY_CLICK_THROUGH,
        )) {
            assertNotNull("Default hotkey '$hk' must be valid in HotkeyParser", com.liverec.desktop.core.HotkeyParser.parse(hk))
        }

        // 6) LiveFlvRelayHub ready listener fires when an external relay registers & notifyExternalRelayReady
        val notified = CopyOnWriteArrayList<String>()
        val listener: (String) -> Unit = { notified += it }
        val provider: () -> StreamInfo? = {
            StreamInfo(url = "http://127.0.0.1:19999/live.flv", format = StreamFormat.FLV)
        }
        LiveFlvRelayHub.addReadyListener(listener)
        try {
            LiveFlvRelayHub.registerExternalRelay("test:relay_key", provider)
            assertTrue("Ready listener must fire on external relay registration", "test:relay_key" in notified)
            LiveFlvRelayHub.notifyExternalRelayReady("test:daemon_late_key")
            assertTrue("notifyExternalRelayReady must notify listeners", "test:daemon_late_key" in notified)
        } finally {
            LiveFlvRelayHub.removeReadyListener(listener)
            LiveFlvRelayHub.unregisterExternalRelay("test:relay_key", provider)
        }

        // 7) Blind-review regressions: wall chat respects danmakuFilterOverride, applyScene clears stale quality overrides, PiP requestDockToMain is seamless
        MultiViewController.setDanmakuFilterOverride(
            com.liverec.desktop.data.DanmakuFilterConfig(
                blockedKeywords = listOf("广告"),
                blockedUsers = listOf("拉黑用户"),
            ),
        )
        MultiViewController.clearWallChatMessages()
        MultiViewController.handleWallDanmakuIncoming(
            slotIndex = 0,
            streamer = dummyStreamer,
            item = DanmakuItem(atMillis = 1L, text = "免费广告抽奖", user = "普通人", uid = 1L),
        )
        MultiViewController.handleWallDanmakuIncoming(
            slotIndex = 0,
            streamer = dummyStreamer,
            item = DanmakuItem(atMillis = 2L, text = "正常弹幕", user = "拉黑用户", uid = 2L),
        )
        MultiViewController.handleWallDanmakuIncoming(
            slotIndex = 0,
            streamer = dummyStreamer,
            item = DanmakuItem(atMillis = 3L, text = "正常消息通过", user = "正常人", uid = 3L),
        )
        assertEquals(listOf("正常消息通过"), MultiViewController.wallChatMessages.value.map { it.text })

        // applyScene clears stale per-tile quality overrides
        MultiViewController.setSlotQualityPresetOverride(0, MultiViewQualityPreset.HIGH)
        val scPlain = MultiViewController.saveScene("普通场景")!!
        MultiViewController.setSlotQualityPresetOverride(1, MultiViewQualityPreset.ECO)
        assertTrue(MultiViewController.applyScene(scPlain.id))
        assertNull("applyScene must clear stale quality preset overrides not in target scene", MultiViewController.state.value.tiles[1].qualityPresetOverride)

        // PiP requestDockToMain clears clickThrough immediately and keeps active=true until main window mounts
        MultiViewController.setScreenVisible(false)
        MultiViewController.setPipMode(true)
        MultiViewController.setPipClickThrough(true)
        MultiViewController.requestDockToMain()
        assertFalse("requestDockToMain must clear pipClickThrough immediately", MultiViewController.state.value.pipClickThrough)
        assertTrue("pipMode must stay active until setScreenVisible(true)", MultiViewController.state.value.active)
        MultiViewController.setScreenVisible(true)
        assertFalse("pipMode must turn off once main window mounts", MultiViewController.state.value.pipMode)
        assertTrue(MultiViewController.state.value.active)
    }
}
