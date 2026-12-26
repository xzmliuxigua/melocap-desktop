package com.liverec.desktop.multiview

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewPrefs
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.player.MediaInput
import com.liverec.desktop.player.decoderInputOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
    fun `computeTileRenderSpec always produces even dimensions and scales down cleanly for denser grids`() {
        for (layout in MultiViewLayout.entries) {
            for (preset in MultiViewQualityPreset.entries) {
                for (slot in 0 until layout.slotCount) {
                    val spec = computeTileRenderSpec(layout, slot, preset, isFocused = false)
                    assertEquals("width must be even", 0, spec.width % 2)
                    assertEquals("height must be even", 0, spec.height % 2)
                    assertTrue(spec.fps in 12..30)
                    assertEquals(spec.width * spec.height * 4, spec.frameBytes)
                }
            }
        }
        val singleSpec = computeTileRenderSpec(MultiViewLayout.SINGLE, 0, MultiViewQualityPreset.BALANCED)
        val grid2x2Spec = computeTileRenderSpec(MultiViewLayout.GRID_2X2, 1, MultiViewQualityPreset.BALANCED)
        val grid3x3Spec = computeTileRenderSpec(MultiViewLayout.GRID_3X3, 4, MultiViewQualityPreset.BALANCED)
        assertTrue(singleSpec.width > grid2x2Spec.width)
        assertTrue(grid2x2Spec.width > grid3x3Spec.width)

        // Hero slot in 1+5 receives a larger budget than its secondary slots
        val hero = computeTileRenderSpec(MultiViewLayout.ONE_PLUS_FIVE, 0, MultiViewQualityPreset.BALANCED)
        val sub = computeTileRenderSpec(MultiViewLayout.ONE_PLUS_FIVE, 3, MultiViewQualityPreset.BALANCED)
        assertTrue(hero.width > sub.width)

        // Focused small slot boosts to high-res budget
        val focused = computeTileRenderSpec(MultiViewLayout.GRID_3X3, 4, MultiViewQualityPreset.BALANCED, isFocused = true)
        assertEquals(1280, focused.width)
        assertEquals(720, focused.height)
    }

    @Test
    fun `decoderInputOptions and buildLiveVideoArgs inject headers for HTTP and omit HTTP-only flags for RTMP`() {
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
        val headerVal = httpOpts[headerIdx + 1]
        assertTrue(headerVal.contains("User-Agent: MeloCapInjected: bad\r\n"))
        assertTrue(headerVal.contains("Referer: https://live.bilibili.com/\r\n"))

        val videoArgs = MultiViewTilePlayer.buildLiveVideoArgs("ffmpeg.exe", httpInput, 12345, 640, 360, 24)
        assertTrue(videoArgs.contains("-fflags"))
        assertTrue(videoArgs.contains("nobuffer"))
        assertTrue(videoArgs.any { it.contains("scale=640:360") && it.contains("pad=640:360") && it.contains("fps=24") })
        assertEquals("tcp://127.0.0.1:12345", videoArgs.last())

        val hlsInput = MediaInput.RemoteSingle(
            url = "https://live.example.com/index.m3u8?token=1",
            displayName = "hls",
            isLive = true,
        )
        val hlsArgs = MultiViewTilePlayer.buildLiveVideoArgs("ffmpeg.exe", hlsInput, 12346, 640, 360, 24)
        assertTrue(hlsArgs.contains("-live_start_index"))

        val rtmpInput = MediaInput.RemoteSingle(
            url = "rtmp://idol.tv.48.cn/asia-snh48-4/snh48-173539393",
            displayName = "pocket48",
            isLive = true,
            headers = mapOf("User-Agent" to "should-be-ignored"),
            isRtmp = true,
        )
        val rtmpOpts = rtmpInput.decoderInputOptions(rtmpInput.url, 0L)
        assertFalse(rtmpOpts.contains("-headers"))
        assertFalse(rtmpOpts.contains("-rw_timeout"))
        assertFalse(rtmpOpts.contains("-reconnect"))
    }

    @Test
    fun `fillEmptySlotsWithLive preserves assigned slots and deduplicates live candidates`() {
        val filled = fillEmptySlotsWithLive(
            currentSlots = listOf("s1", "", "s3", ""),
            slotCount = 4,
            liveStreamerIds = listOf("s3", "s2", "s1", "s4", "s5"),
        )
        assertEquals(listOf("s1", "s2", "s3", "s4"), filled)
    }

    @Test
    fun `ConfigCodec persists MultiViewPrefs and ConfigTransfer isolates desktop layout across devices`() {
        val prefs = MultiViewPrefs(
            layout = MultiViewLayout.ONE_PLUS_FIVE,
            slotStreamerIds = listOf("a", "", "b", "a"),
            qualityPreset = MultiViewQualityPreset.ECO,
            autoFillLive = true,
            soloMode = false,
            muted = true,
            tileVolumes = mapOf("a" to 0.75f, "b" to 1.5f),
        )
        val clean = prefs.sanitized()
        assertEquals(listOf("a", "", "b"), clean.slotStreamerIds)
        assertEquals(1f, clean.tileVolumes["b"]!!, 0.001f)

        val encoded = ConfigCodec.encodeConfig(MonitorConfig(multiViewPrefs = prefs))
        val decoded = ConfigCodec.decodeConfig(encoded)
        assertEquals(clean, decoded.multiViewPrefs)

        // Cross-device export strips multiViewPrefs; import keeps local layout intact
        val exported = ConfigTransfer.export(MonitorConfig(multiViewPrefs = prefs), emptyList(), 1_700_000_000_000L)
        assertFalse(exported.contains("\"multiViewPrefs\""))
        val parsed = ConfigTransfer.parse(exported)!!
        val localPrefs = MultiViewPrefs(layout = MultiViewLayout.GRID_3X3, slotStreamerIds = listOf("local1"))
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(multiViewPrefs = localPrefs), parsed)
        assertEquals(localPrefs.sanitized(), applied.multiViewPrefs)
    }

    @Test
    fun `MultiViewController manages slot assignment, swap, focus, audio mode and popout lifecycle`() {
        MultiViewController.setLayout(MultiViewLayout.GRID_2X2)
        MultiViewController.assignSlot(0, "s1")
        MultiViewController.assignSlot(2, "s2")
        assertEquals(listOf("s1", null, "s2", null), MultiViewController.state.value.tiles.map { it.streamerId })

        // Assigning existing streamer s2 to slot 0 swaps slots 0 and 2
        MultiViewController.assignSlot(0, "s2")
        assertEquals(listOf("s2", null, "s1", null), MultiViewController.state.value.tiles.map { it.streamerId })

        // Focus & audio solo routing
        MultiViewController.selectAudioSlot(2)
        assertEquals(2, MultiViewController.state.value.soloSlotIndex)
        assertTrue(MultiViewController.state.value.tiles[2].audioEnabled)
        assertFalse(MultiViewController.state.value.tiles[0].audioEnabled)

        // Swapping slots moves soloSlotIndex and danmakuEnabled together with the streamer
        MultiViewController.toggleSlotDanmaku(2)
        assertTrue(MultiViewController.state.value.tiles[2].danmakuEnabled)
        MultiViewController.swapSlots(2, 0)
        assertEquals(0, MultiViewController.state.value.soloSlotIndex)
        assertTrue(MultiViewController.state.value.tiles[0].danmakuEnabled)
        assertFalse(MultiViewController.state.value.tiles[2].danmakuEnabled)
        MultiViewController.swapSlots(0, 2)

        MultiViewController.toggleGlobalMute()
        assertFalse(MultiViewController.state.value.tiles[2].audioEnabled)
        MultiViewController.toggleGlobalMute()
        assertTrue(MultiViewController.state.value.tiles[2].audioEnabled)

        // Switching layout to DUAL clamps soloSlotIndex safely
        MultiViewController.toggleFocusSlot(2)
        assertEquals(2, MultiViewController.state.value.focusedSlotIndex)
        MultiViewController.setLayout(MultiViewLayout.DUAL)
        assertEquals(0, MultiViewController.state.value.soloSlotIndex)
        assertNull(MultiViewController.state.value.focusedSlotIndex)

        // Popout keeps controller active even when main screen is not visible
        MultiViewController.setScreenVisible(false)
        assertFalse(MultiViewController.state.value.active)
        MultiViewController.setPoppedOut(true)
        assertTrue(MultiViewController.state.value.active)
        assertTrue(MultiViewController.state.value.poppedOut)
        MultiViewController.setPoppedOut(false)
        assertFalse(MultiViewController.state.value.active)
    }
}
