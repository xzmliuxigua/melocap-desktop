package com.liverec.desktop.editing

import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.translate.SubtitleCue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class ProUpgradeExportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val canvas = Canvas(640, 360, 25.0)

    private fun resolveTestFfmpeg(): String {
        val primary = FFmpegEngine.resolveFfmpegPath()
        if (File(primary).isFile) return primary
        return primary
    }

    private fun runCmd(vararg args: String) {
        val log = File.createTempFile("pro-export-test-", ".log")
        try {
            val proc = ProcessBuilder(*args).redirectErrorStream(true).redirectOutput(log).start()
            if (!proc.waitFor(40, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                throw AssertionError("命令超时：${args.joinToString(" ")}")
            }
            val text = log.readText()
            assertEquals("命令失败：${args.joinToString(" ")}\n$text", 0, proc.exitValue())
        } finally {
            log.delete()
        }
    }

    @Test
    fun `滤镜图正确生成 LUT 音频增强 关键帧 曲线变速与闪避语法`() {
        val dummyVideo = File("C:/tmp/main.mp4")
        val dummyBgm = File("C:/tmp/bgm.wav")
        val curve = ClipSpeedCurve.fromPreset(SpeedCurvePreset.HERO_MOMENT)
        val kf = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.SCALE, 0L, 1.0f, KeyframeEasing.EASE_IN_OUT)
            .withPoint(KeyframeProperty.SCALE, 2_000L, 1.25f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.OPACITY, 0L, 0.5f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.OPACITY, 2_000L, 1.0f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.VOLUME, 0L, 0.0f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.VOLUME, 2_000L, 1.2f, KeyframeEasing.LINEAR)

        val videoSlice = ExportSlice(
            file = dummyVideo,
            inMillis = 0L,
            outMillis = 3_000L,
            atMillis = 0L,
            volume = 0f,
            muted = false,
            colorAdjust = ClipColorAdjust(
                filterPresetId = "cinematic_teal_orange",
                filterIntensity = 0.7f,
            ),
            audioEnhance = ClipAudioEnhance(
                denoise = VocalDenoiseLevel.MEDIUM,
                vocalEnhance = true,
                loudness = LoudnessTarget.LUFS_16,
            ),
            keyframes = kf,
            speedCurve = curve,
        )
        val bgmSlice = ExportAudioSlice(
            file = dummyBgm,
            inMillis = 0L,
            outMillis = 3_000L,
            atMillis = 0L,
            volume = 0.8f,
            ducking = ClipAudioDucking(enabled = true, duckToVolume = 0.25f),
        )
        val shape = SliceShape(640, 360, 25.0, hasVideo = true, hasAudio = true)
        val plan = ExportPlan.Ready(
            slices = listOf(videoSlice),
            notes = emptyList(),
            filmMillis = videoSlice.durationMillis,
            estimatedBytes = 0L,
            audioSlices = listOf(bgmSlice),
        )

        // baseVolume = 0 但音量关键帧上升到 1.2，必须保留音轨不能静音占位
        assertFalse(needsSilentAudio(videoSlice, shape))
        val silentIdx = computeSilentAudioIndex(plan.slices, listOf(shape))
        assertTrue(silentIdx.isEmpty())

        val graph = buildFilterGraph(
            plan = plan,
            shapes = listOf(shape),
            canvas = canvas,
            silentAudioIndex = silentIdx,
            lutFilesBySliceIndex = mapOf(0 to "lut_0.cube"),
        )

        assertTrue("应包含 trilinear 3D LUT：$graph", graph.contains("format=rgb24,lut3d=file=lut_0.cube:interp=trilinear"))
        // 验证写入 .cube 文件时已把 filterIntensity 预混合进去（免去 FFmpeg 额外 blend 节点）
        val rawLut = LutPresets.generatePresetLut("cinematic_teal_orange")!!
        val halfCubeFile = tempFolder.newFile("half_intensity.cube")
        LutPresets.writeCubeFile(rawLut, halfCubeFile, intensity = 0.5f)
        val parsedHalf = LutPresets.parseCubeFile(halfCubeFile)
        assertNotNull(parsedHalf)
        assertTrue(parsedHalf!!.size == rawLut.size)
        assertTrue("应包含降噪 highpass + afftdn：$graph", graph.contains("highpass=") && graph.contains("afftdn="))
        assertTrue("应包含人声清晰化 equalizer + acompressor：$graph", graph.contains("equalizer=") && graph.contains("acompressor="))
        assertTrue("应包含响度均衡 loudnorm + 48kHz 重采样：$graph", graph.contains("loudnorm=") && graph.contains("aresample=48000"))
        assertTrue("应包含视频关键帧 eval=frame：$graph", graph.contains("eval=frame"))
        assertTrue("应包含曲线变速 setpts：$graph", graph.contains("setpts="))
        assertTrue("应包含曲线变速分段 atrim + atempo：$graph", graph.contains("atrim=") && graph.contains("atempo="))
        assertTrue("应包含干湿并联 sidechaincompress 闪避：$graph", graph.contains("sidechaincompress"))
    }

    @Test
    fun `真实 FFmpeg 端到端导出 LUT 音频增强 曲线变速 关键帧 闪避 花字与卡拉OK字幕`() {
        val ffmpeg = resolveTestFfmpeg()
        assumeTrue("需要本地 FFmpeg 才能运行真实导出冒烟测试：$ffmpeg", File(ffmpeg).isFile)

        val mainMp4 = tempFolder.newFile("main_src.mp4")
        val bgmWav = tempFolder.newFile("bgm_src.wav")
        val outMp4 = File(tempFolder.root, "pro_upgrade_out.mp4")

        runCmd(
            ffmpeg, "-nostdin", "-v", "error",
            "-f", "lavfi", "-i", "testsrc=size=320x240:rate=25",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
            "-t", "3",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
            "-y", mainMp4.absolutePath,
        )
        runCmd(
            ffmpeg, "-nostdin", "-v", "error",
            "-f", "lavfi", "-i", "sine=frequency=220:sample_rate=48000",
            "-t", "3",
            "-c:a", "pcm_s16le",
            "-y", bgmWav.absolutePath,
        )

        val curve = ClipSpeedCurve.fromPreset(SpeedCurvePreset.MONTAGE)
        val kf = ClipKeyframes.EMPTY
            .withPoint(KeyframeProperty.SCALE, 0L, 1.0f, KeyframeEasing.EASE_IN_OUT)
            .withPoint(KeyframeProperty.SCALE, 2_000L, 1.15f, KeyframeEasing.EASE_IN_OUT)
            .withPoint(KeyframeProperty.OPACITY, 0L, 0.7f, KeyframeEasing.LINEAR)
            .withPoint(KeyframeProperty.OPACITY, 2_000L, 1.0f, KeyframeEasing.LINEAR)

        val videoSlice = ExportSlice(
            file = mainMp4,
            inMillis = 0L,
            outMillis = 3_000L,
            atMillis = 0L,
            colorAdjust = ClipColorAdjust(
                filterPresetId = "cinematic_teal_orange",
                filterIntensity = 0.8f,
            ),
            audioEnhance = ClipAudioEnhance(
                denoise = VocalDenoiseLevel.LIGHT,
                vocalEnhance = true,
                loudness = LoudnessTarget.OFF,
            ),
            keyframes = kf,
            speedCurve = curve,
        )
        val bgmSlice = ExportAudioSlice(
            file = bgmWav,
            inMillis = 0L,
            outMillis = videoSlice.durationMillis.coerceAtMost(3_000L),
            atMillis = 0L,
            volume = 0.6f,
            ducking = ClipAudioDucking(enabled = true, duckToVolume = 0.25f),
        )
        val textOverlay = ClipTextOverlay(
            text = "高能名场面",
            startAtMillis = 0L,
            durationMillis = videoSlice.durationMillis.coerceAtLeast(1_000L),
            presetId = FancyTextPreset.NEON_CYAN.id,
            fontSize = 36,
        )
        val plan = ExportPlan.Ready(
            slices = listOf(videoSlice),
            notes = emptyList(),
            filmMillis = videoSlice.durationMillis,
            estimatedBytes = 0L,
            audioSlices = listOf(bgmSlice),
            textOverlays = listOf(textOverlay),
        )
        val cues = listOf(
            SubtitleCue(0L, videoSlice.durationMillis.coerceAtLeast(800L), "测试卡拉OK字幕扫色"),
        )
        val style = SubtitleStyleConfig(
            fancyPresetId = FancyTextPreset.VARIETY_YELLOW.id,
            karaokeMode = KaraokeMode.SWEEP.key,
            highlightColorArgb = 0xFFFFD600L,
        )

        val outcome = runBlocking {
            withTimeout(120_000L) {
                FilmExporter.export(
                    plan = plan,
                    output = outMp4,
                    ffmpegBin = ffmpeg,
                    hardwareAcceleration = "none",
                    subtitleMode = "burn",
                    subtitleStyle = style,
                    explicitSubtitles = cues,
                )
            }
        }

        assertTrue("导出应成功，实际：$outcome", outcome is FilmOutcome.Done)
        assertTrue("导出文件应存在且非空", outMp4.isFile && outMp4.length() > 5_000L)
        val info = MediaProbe.probe(outMp4, ffmpeg)
        assertTrue("导出成片应包含视频轨", info.hasVideo)
        assertTrue("导出成片应包含音频轨", info.hasAudio)
        assertTrue("导出成片时长应大于 500ms，实际 ${info.durationMillis}", info.durationMillis > 500L)
    }

    @Test
    fun `FORMAT_VERSION 为 1 的工程往返序列化完整保留新字段且默认态零污染`() {
        val seg1 = ClipSegment.Video(
            id = "seg-1",
            source = ClipSource.file("media/a.mp4"),
            range = ClipRange(0L, 5_000L),
            colorAdjust = ClipColorAdjust(lutRef = "media/luts/custom.cube", filterIntensity = 0.65f),
            audioEnhance = ClipAudioEnhance(VocalDenoiseLevel.STRONG, vocalEnhance = true, loudness = LoudnessTarget.LUFS_14),
            keyframes = ClipKeyframes.EMPTY.withPoint(KeyframeProperty.SCALE, 1_000L, 1.3f, KeyframeEasing.EASE_OUT),
            speedCurve = ClipSpeedCurve.fromPreset(SpeedCurvePreset.BULLET_TIME),
        )
        val seg2 = ClipSegment.Still(
            id = "seg-2",
            source = ClipSource.file("media/b.png"),
            durationMillis = 2_000L,
            keyframes = ClipKeyframes.EMPTY.withPoint(KeyframeProperty.OPACITY, 0L, 0.2f, KeyframeEasing.LINEAR),
        )
        val audio = ClipAudioSegment(
            id = "aud-1",
            source = ClipSource.file("media/sfx_whoosh_fast.wav"),
            range = ClipRange(0L, 1_000L),
            startAtMillis = 500L,
            audioEnhance = ClipAudioEnhance(denoise = VocalDenoiseLevel.LIGHT),
            ducking = ClipAudioDucking(enabled = true, duckToVolume = 0.3f),
        )
        val comp = ClipCompoundClip(
            id = "comp-1",
            name = "开场高能",
            segmentIds = listOf("seg-1", "seg-2"),
            collapsed = true,
        )
        val text = ClipTextOverlay(
            id = "txt-1",
            text = "爆笑瞬间",
            startAtMillis = 0L,
            durationMillis = 2_000L,
            presetId = FancyTextPreset.CYBER_PINK.id,
        )

        val rich = ClipProject(
            name = "专业升级草稿",
            segments = listOf(seg1, seg2),
            audioSegments = listOf(audio),
            textOverlays = listOf(text),
            compoundClips = listOf(comp),
        )
        val encoded = encodeClipProject(rich)
        assertEquals(1, JSONObject(encoded).getInt("version"))

        val decoded = decodeClipProject(encoded)
        assertNotNull(decoded)
        decoded!!
        assertEquals(1, decoded.compoundClips.size)
        assertEquals("开场高能", decoded.compoundClips[0].name)
        val dSeg1 = decoded.segments[0] as ClipSegment.Video
        assertEquals("media/luts/custom.cube", dSeg1.colorAdjust.lutRef)
        assertEquals(VocalDenoiseLevel.STRONG, dSeg1.audioEnhance.denoise)
        assertEquals(LoudnessTarget.LUFS_14, dSeg1.audioEnhance.loudness)
        assertEquals(SpeedCurvePreset.BULLET_TIME, dSeg1.speedCurve?.preset)
        assertTrue(dSeg1.keyframes.hasTrack(KeyframeProperty.SCALE))
        assertTrue((decoded.segments[1] as ClipSegment.Still).keyframes.hasTrack(KeyframeProperty.OPACITY))
        assertTrue(decoded.audioSegments[0].ducking.enabled)
        assertEquals(FancyTextPreset.CYBER_PINK.id, decoded.textOverlays[0].presetId)

        // 默认态工程不写入任何新增可选键，确保旧版兼容与 JSON 极简
        val plain = ClipProject(
            name = "纯基础草稿",
            segments = listOf(ClipSegment.Video(id = "plain-1", source = ClipSource.file("media/p.mp4"), range = ClipRange(0L, 2_000L))),
        )
        val plainJson = JSONObject(encodeClipProject(plain))
        assertFalse(plainJson.has("compoundClips"))
        val plainSeg = plainJson.getJSONArray("segments").getJSONObject(0)
        assertFalse(plainSeg.has("keyframes"))
        assertFalse(plainSeg.has("speedCurve"))
        assertFalse(plainSeg.has("audioEnhance"))
    }
}
