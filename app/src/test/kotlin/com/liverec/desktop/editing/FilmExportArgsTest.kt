package com.liverec.desktop.editing

import com.liverec.desktop.postprocess.GpuEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * FFmpeg 参数生成。
 *
 * 这一层出错的代价最大：参数错了要么导出直接失败（好查），要么
 * **导出成功但画面错位 / 音画不同步**（难查，要一帧帧看）。
 * 所以每个分支都钉一条断言。
 */
class FilmExportArgsTest {

    private val out = File("C:/tmp/film.mp4.tmp")
    private val canvas = Canvas(1280, 720, 30.0)

    private fun videoSlice(path: String, inMs: Long, durMs: Long) =
        ExportSlice(File(path), inMs, inMs + durMs, atMillis = 0L)

    private fun stillSlice(path: String, durMs: Long) =
        ExportSlice(File(path), 0L, durMs, atMillis = 0L, isStill = true)

    private fun ready(vararg slices: ExportSlice) = ExportPlan.Ready(
        slices = slices.toList(),
        notes = emptyList(),
        filmMillis = slices.sumOf { it.durationMillis },
        estimatedBytes = 0L,
    )

    private fun argsOf(plan: ExportPlan.Ready, shapes: List<SliceShape>): List<String> =
        buildExportArgs(plan, shapes, canvas, GpuEncoder.CPU, out)

    @Test
    fun `输入侧 ss 与 t 必须在 i 之前`() {
        val plan = ready(videoSlice("a.flv", 12_500, 8_000))
        val args = argsOf(plan, listOf(SliceShape(1280, 720, 30.0, true, true)))

        val ss = args.indexOf("-ss")
        val t = args.indexOf("-t")
        val i = args.indexOf("-i")
        assertTrue("ss 应在 i 之前", ss in 0 until i)
        assertTrue("t 应在 i 之前", t in 0 until i)
        assertEquals("12.500", args[ss + 1])
        assertEquals("8.000", args[t + 1])
    }

    @Test
    fun `图片用 loop 1 且带时长`() {
        val plan = ready(stillSlice("p.png", 3_000))
        val args = argsOf(plan, listOf(SliceShape(0, 0, 30.0, true, false)))

        val loop = args.indexOf("-loop")
        assertTrue("loop 应在 i 之前", loop >= 0 && loop < args.indexOf("-i"))
        assertEquals("1", args[loop + 1])
        assertTrue(args.contains("-framerate"))
        assertEquals("3.000", args[args.indexOf("-t") + 1])
    }

    @Test
    fun `只有无音轨的那一路插 anullsrc`() {
        val plan = ready(
            videoSlice("a.flv", 0, 2_000),   // 有音轨
            videoSlice("b.flv", 0, 3_000),   // 无音轨
        )
        val shapes = listOf(
            SliceShape(1280, 720, 30.0, true, true),
            SliceShape(1280, 720, 30.0, true, false),
        )
        val args = argsOf(plan, shapes)
        val anullCount = args.count { it.startsWith("anullsrc=") }
        assertEquals("只应补一个静音源", 1, anullCount)
    }

    @Test
    fun `图片也要补静音源`() {
        val plan = ready(stillSlice("p.png", 3_000))
        val args = argsOf(plan, listOf(SliceShape(0, 0, 30.0, true, false)))
        assertTrue(args.any { it.startsWith("anullsrc=") })
    }

    @Test
    fun `concat 的路数与切片数一致`() {
        val plan = ready(
            videoSlice("a.flv", 0, 1_000),
            videoSlice("b.flv", 0, 2_000),
            stillSlice("p.png", 3_000),
        )
        val shapes = listOf(
            SliceShape(1280, 720, 30.0, true, true),
            SliceShape(1280, 720, 30.0, true, true),
            SliceShape(0, 0, 30.0, true, false),
        )
        val graph = argsOf(plan, shapes)[argsOf(plan, shapes).indexOf("-filter_complex") + 1]
        assertTrue("filter 里应有 concat=n=3，实际：$graph", graph.contains("concat=n=3:v=1:a=1"))
    }

    @Test
    fun `每一路都过完整的归一化链`() {
        val plan = ready(videoSlice("a.flv", 0, 1_000), videoSlice("b.flv", 0, 2_000))
        val shapes = listOf(
            SliceShape(1280, 720, 30.0, true, true),
            SliceShape(1280, 720, 30.0, true, true),
        )
        val args = argsOf(plan, shapes)
        val graph = args[args.indexOf("-filter_complex") + 1]

        assertEquals("scale 应出现两次", 2, Regex("scale=1280:720").findAll(graph).count())
        assertEquals("pad 应出现两次", 2, Regex("pad=1280:720").findAll(graph).count())
        assertTrue("视频链应在 fps 前归零 PTS 并用 trim=duration 裁齐", graph.contains("[0:v]setpts=PTS-STARTPTS,scale=1280:720") && graph.contains("trim=duration=1.000,setpts=PTS-STARTPTS[v0]"))
        assertTrue("音频链应先 asetpts 再 aresample async 与 atrim=duration", graph.contains("[0:a]asetpts=PTS-STARTPTS,aresample=48000:async=1:first_pts=0,aformat=sample_fmts=fltp:channel_layouts=stereo,apad,atrim=duration=1.000,asetpts=PTS-STARTPTS[a0]"))
        assertFalse("不得在 asetpts 之前使用绝对时间 atrim=0:", graph.contains("atrim=0:"))
        assertTrue("SAR 必须归一", graph.contains("setsar=1"))
    }

    @Test
    fun `输出是 mp4 tmp 且带 faststart`() {
        val plan = ready(videoSlice("a.flv", 0, 1_000))
        val args = argsOf(plan, listOf(SliceShape(1280, 720, 30.0, true, true)))
        assertEquals(out.absolutePath, args.last())
        assertTrue(args.last().endsWith(".mp4.tmp"))
        assertTrue(args.contains("+faststart"))
    }

    @Test
    fun `必须显式声明容器格式否则 tmp 扩展名让 ffmpeg 报 -22`() {
        // `.mp4.tmp` 的最后一个扩展名是 `.tmp`，ffmpeg 猜不出容器。
        // 这一行没了就是「所有编码通道都没能产出可用的文件」。
        val plan = ready(videoSlice("a.flv", 0, 1_000))
        val args = argsOf(plan, listOf(SliceShape(1280, 720, 30.0, true, true)))
        val f = args.indexOf("-f")
        assertTrue("应有 -f mp4", f >= 0 && args.getOrNull(f + 1) == "mp4")
        // 必须在输出路径之前
        assertTrue("-f 应在输出路径之前", f < args.lastIndex)
    }

    @Test
    fun `硬件编码器的参数被追加进去`() {
        val plan = ready(videoSlice("a.flv", 0, 1_000))
        val args = buildExportArgs(plan, listOf(SliceShape(1280, 720, 30.0, true, true)), canvas, GpuEncoder.NVENC, out)
        assertTrue(args.contains("h264_nvenc"))
        assertTrue(args.contains("yuv420p"))
    }

    @Test
    fun `画布取面积最大的视频切片且向下取偶`() {
        val canvas = canvasOf(
            listOf(
                SliceShape(320, 240, 25.0, true, false),   // 小表情包
                SliceShape(1921, 1081, 30.0, true, true),  // 1080p 但奇数
            ),
        )
        assertEquals(1920, canvas.width)
        assertEquals(1080, canvas.height)
        assertEquals(30.0, canvas.fps, 0.001)
    }

    @Test
    fun `没有任何视频时画布回退到 720p`() {
        val canvas = canvasOf(listOf(SliceShape(0, 0, 30.0, true, false)))
        assertEquals(1280, canvas.width)
        assertEquals(720, canvas.height)
    }

    @Test
    fun `fps 被夹在 24 到 60`() {
        assertEquals(60.0, canvasOf(listOf(SliceShape(1920, 1080, 120.0, true, true))).fps, 0.001)
        assertEquals(24.0, canvasOf(listOf(SliceShape(1920, 1080, 10.0, true, true))).fps, 0.001)
    }

    @Test
    fun `evenFloor 处理边界`() {
        assertEquals(2, evenFloor(0))
        assertEquals(2, evenFloor(1))
        assertEquals(2, evenFloor(2))
        assertEquals(2, evenFloor(3))
        assertEquals(1920, evenFloor(1921))
        assertEquals(1080, evenFloor(1080))
    }

    @Test
    fun `进度总时长用计划的 filmMillis`() {
        val plan = ready(videoSlice("a.flv", 0, 1_000), videoSlice("b.flv", 0, 2_500))
        assertEquals(3_500L, plan.filmMillis)
        assertFalse(plan.slices.isEmpty())
    }

    @Test
    fun `GIF 使用 stream_loop 与 ignore_loop 而非 image2 的 loop 和 framerate`() {
        val plan = ready(stillSlice("meme.gif", 3_000))
        val args = argsOf(plan, listOf(SliceShape(480, 480, 30.0, true, false, isStill = true)))
        assertTrue("GIF 应使用 -stream_loop -1", args.contains("-stream_loop") && args[args.indexOf("-stream_loop") + 1] == "-1")
        assertTrue("GIF 应使用 -ignore_loop 0", args.contains("-ignore_loop") && args[args.indexOf("-ignore_loop") + 1] == "0")
        assertFalse("GIF 不得传 -loop", args.contains("-loop"))
        assertFalse("GIF 不得传 -framerate", args.contains("-framerate"))
    }

    @Test
    fun `普通静态图禁用 pattern_type 防止文件名中的百分号触发序列解析`() {
        val plan = ready(stillSlice("100%高光.png", 2_500))
        val args = argsOf(plan, listOf(SliceShape(1920, 1080, 30.0, true, false, isStill = true)))
        val patternIdx = args.indexOf("-pattern_type")
        assertTrue("静态图应禁用 pattern_type", patternIdx in 0 until args.indexOf("-i"))
        assertEquals("none", args[patternIdx + 1])
    }

    @Test
    fun `倍速与音量与静音正确映射到输入时长与滤镜链`() {
        val fastSlice = ExportSlice(File("fast.mp4"), 1_000L, 11_000L, atMillis = 0L, volume = 1.5f, muted = false, speed = 2.0f)
        val slowSlice = ExportSlice(File("slow.mp4"), 0L, 2_000L, atMillis = 5_000L, volume = 1.0f, muted = false, speed = 0.25f)
        val mutedSlice = ExportSlice(File("mute.mp4"), 0L, 3_000L, atMillis = 13_000L, volume = 1.0f, muted = true, speed = 1.0f)
        val plan = ready(fastSlice, slowSlice, mutedSlice)
        val shapes = listOf(
            SliceShape(1280, 720, 30.0, true, true),
            SliceShape(1280, 720, 30.0, true, true),
            SliceShape(1280, 720, 30.0, true, true),
        )
        val args = argsOf(plan, shapes)
        // 第一片源时长 10s、2x 输出 5s：输入 -t 必须用源时长 10.000
        assertEquals("10.000", args[args.indexOf("-t") + 1])
        // 静音片即使有原音轨也走 anullsrc
        assertEquals("静音片应补一个静音源", 1, args.count { it.startsWith("anullsrc=") })

        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue("2x 视频应设 setpts=(PTS-STARTPTS)/2.0：$graph", graph.contains("setpts=(PTS-STARTPTS)/2.0"))
        assertTrue("2x 音频应含 atempo=2.0 与 volume=1.5：$graph", graph.contains("atempo=2.0,volume=1.5,apad,atrim=duration=5.000"))
        assertTrue("0.25x 音频应级联两个 atempo=0.5：$graph", graph.contains("atempo=0.5,atempo=0.5,apad,atrim=duration=8.000"))
        assertTrue("静音片音频应走第 3 路静音源：$graph", graph.contains("[3:a]aresample=48000"))
    }

    @Test
    fun `atempo 级联覆盖边界倍速`() {
        assertEquals(emptyList<String>(), atempoFiltersFor(1.0f))
        assertEquals(listOf("atempo=0.5", "atempo=0.5"), atempoFiltersFor(0.25f))
        assertEquals(listOf("atempo=2.0", "atempo=2.0"), atempoFiltersFor(4.0f))
        assertEquals(listOf("atempo=2.0", "atempo=1.5"), atempoFiltersFor(3.0f))
        assertEquals(listOf("atempo=0.75"), atempoFiltersFor(0.75f))
    }

    @Test
    fun `纯图工程保留图片真实分辨率且混剪优先视频画布`() {
        val stillOnly = canvasOf(listOf(SliceShape(1920, 1080, 30.0, true, false, isStill = true)))
        assertEquals(1920, stillOnly.width)
        assertEquals(1080, stillOnly.height)

        val mixed = canvasOf(
            listOf(
                SliceShape(1920, 1080, 30.0, true, true, isStill = false),
                SliceShape(3840, 2160, 30.0, true, false, isStill = true),
            ),
        )
        assertEquals(1920, mixed.width)
        assertEquals(1080, mixed.height)
    }

    @Test
    fun `stderr 摘要跳过笼统收尾行并提取核心原因`() {
        val summary = FilmExporter.summarizeFfmpegError(
            listOf(
                "Input #0, mp4",
                "[h264_nvenc @ 0x1] OpenEncodeSessionEx failed: out of memory (10)",
                "Error opening output file out.mp4.tmp",
                "Conversion failed!",
            ),
        )
        assertTrue("应提取 NVENC 具体报错，实际：$summary", summary?.contains("OpenEncodeSessionEx") == true)
    }

    @Test
    fun `淡入淡出与独立音频混音滤镜顺序正确且字幕输入下标后移`() {
        val vSlice = ExportSlice(
            file = File("v.mp4"),
            inMillis = 0L,
            outMillis = 10_000L,
            atMillis = 0L,
            fadeInMillis = 1_000L,
            fadeOutMillis = 2_000L,
            audioFadeInMillis = 500L,
            audioFadeOutMillis = 1_500L,
        )
        val bgm = ExportAudioSlice(
            file = File("bgm.mp3"),
            inMillis = 1_000L,
            outMillis = 7_000L,
            atMillis = 2_000L,
            volume = 0.5f,
            fadeInMillis = 1_000L,
            fadeOutMillis = 1_500L,
        )
        val plan = ExportPlan.Ready(
            slices = listOf(vSlice),
            notes = emptyList(),
            filmMillis = 10_000L,
            estimatedBytes = 0L,
            audioSlices = listOf(bgm),
        )
        val args = buildExportArgs(
            plan = plan,
            shapes = listOf(SliceShape(1280, 720, 30.0, true, true)),
            canvas = canvas,
            encoder = GpuEncoder.CPU,
            output = out,
            subtitleFile = File("sub.srt"),
            subtitleMode = "soft",
        )
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue("视频应带 fade=t=in 与 fade=t=out：$graph", graph.contains("fade=t=in:st=0:d=1.000,fade=t=out:st=8.000:d=2.000[v0]"))
        assertTrue("主音频应带 afade=t=in 与 afade=t=out：$graph", graph.contains("afade=t=in:st=0:d=0.500,afade=t=out:st=8.500:d=1.500[a0]"))
        val bgmFadeIdx = graph.indexOf("afade=t=in:st=0:d=1.000")
        val bgmDelayIdx = graph.indexOf("adelay=2000|2000")
        assertTrue("BGM afade 必须在 adelay 之前：$graph", bgmFadeIdx in 0 until bgmDelayIdx)
        assertTrue("amix 必须禁用归一化且防跳音：$graph", graph.contains("amix=inputs=2:duration=first:dropout_transition=0:normalize=0,alimiter=limit=0.99:level=disabled[aout]"))
        assertTrue("软字幕输入下标应为 2（0=视频, 1=BGM）：$args", args.contains("2:s:0"))
    }

    @Test
    fun `画幅规格与画质CRF正确写入FFmpeg参数`() {
        val portraitCanvas = canvasOf(
            listOf(SliceShape(1920, 1080, 30.0, true, true)),
            ClipCanvasSettings(
                aspectRatio = ClipAspectRatio.PORTRAIT_9_16,
                resolution = ClipResolutionPreset.P1080,
                fps = ClipFpsPreset.FPS60,
                quality = ClipExportQuality.ULTRA,
            ),
        )
        assertEquals(1080, portraitCanvas.width)
        assertEquals(1920, portraitCanvas.height)
        assertEquals(60.0, portraitCanvas.fps, 0.001)
        val args = buildExportArgs(
            plan = ready(videoSlice("a.mp4", 0L, 2_000L)),
            shapes = listOf(SliceShape(1920, 1080, 30.0, true, true)),
            canvas = portraitCanvas,
            encoder = GpuEncoder.CPU,
            output = out,
            qualityCrf = ClipExportQuality.ULTRA.crf,
        )
        val crfIdx = args.indexOf("-crf")
        assertTrue("应写入超清 CRF=16：$args", crfIdx >= 0 && args[crfIdx + 1] == "16")
    }

    @Test
    fun `画面变换模糊背景与基础调色正确生成FFmpeg滤镜链`() {
        val colorOnly = ExportSlice(
            file = File("v.mp4"),
            inMillis = 0L,
            outMillis = 5_000L,
            atMillis = 0L,
            colorAdjust = ClipColorAdjust(brightness = 0.2f, contrast = 0.3f, saturation = -0.2f, temperature = 0.5f, sharpen = 0.5f),
        )
        val colorGraph = buildFilterGraph(
            plan = ExportPlan.Ready(listOf(colorOnly), emptyList(), 5_000L, 0L),
            shapes = listOf(SliceShape(1280, 720, 30.0, true, true)),
            canvas = canvas,
            silentAudioIndex = emptyMap(),
        )
        assertTrue("调色应先切 rgb24 并含 lutrgb：$colorGraph", colorGraph.contains("format=rgb24,lutrgb=r='clip(val*1.3+12.75,0,255)'"))
        assertTrue("饱和度与色温应合并为单次 colorchannelmixer：$colorGraph", colorGraph.contains("colorchannelmixer=rr=") && colorGraph.contains(":rg=") && colorGraph.contains(":bb="))
        assertTrue("锐化应含 unsharp：$colorGraph", colorGraph.contains("unsharp=5:5:0.9:5:5:0.0"))
        assertFalse("纯调色不应再使用仅 Y 轴的 eq 或触发 boxblur：$colorGraph", colorGraph.contains("eq=") || colorGraph.contains("boxblur"))

        val tinyBlur = buildFilterGraph(
            plan = ExportPlan.Ready(
                listOf(
                    ExportSlice(
                        file = File("tiny.mp4"),
                        inMillis = 0L,
                        outMillis = 2_000L,
                        atMillis = 0L,
                        transform = ClipTransformSettings(scale = 0.5f, backgroundMode = ClipBackgroundMode.BLUR),
                    ),
                ),
                emptyList(),
                2_000L,
                0L,
            ),
            shapes = listOf(SliceShape(2, 2, 30.0, true, true)),
            canvas = Canvas(2, 2, 30.0),
            silentAudioIndex = emptyMap(),
        )
        assertFalse("极小画布 2x2 必须跳过非法 boxblur：$tinyBlur", tinyBlur.contains("boxblur"))

        val transformed = ExportSlice(
            file = File("v.mp4"),
            inMillis = 0L,
            outMillis = 5_000L,
            atMillis = 0L,
            transform = ClipTransformSettings(
                scale = 0.5f,
                offsetX = 0.25f,
                offsetY = -0.1f,
                rotationDeg = 90f,
                flipH = true,
                flipV = false,
                opacity = 0.8f,
                backgroundMode = ClipBackgroundMode.BLUR,
            ),
            colorAdjust = ClipColorAdjust(brightness = 0.1f),
        )
        val tGraph = buildFilterGraph(
            plan = ExportPlan.Ready(listOf(transformed), emptyList(), 5_000L, 0L),
            shapes = listOf(SliceShape(1280, 720, 30.0, true, true)),
            canvas = canvas,
            silentAudioIndex = emptyMap(),
        )
        assertTrue("模糊背景应含 split 与 boxblur：$tGraph", tGraph.contains("split[bgsrc0][fgsrc0]") && tGraph.contains("boxblur="))
        assertTrue("水平翻转与 0.5 倍缩放应生效：$tGraph", tGraph.contains("hflip,scale=640:360:force_original_aspect_ratio=decrease"))
        assertTrue("透明度与旋转应走 rgba 与透明底：$tGraph", tGraph.contains("format=rgba,colorchannelmixer=aa=0.8,rotate="))
        assertTrue("叠加偏移应为 (W-w)/2+320 与 (H-h)/2-72：$tGraph", tGraph.contains("overlay=x=(W-w)/2+320:y=(H-h)/2-72:"))
        assertFalse("不应引入冲突标签 [vout]：$tGraph", tGraph.contains("[vout][v0]"))

        val blackBg = transformed.copy(transform = transformed.transform.copy(backgroundMode = ClipBackgroundMode.BLACK, flipH = false, flipV = true, rotationDeg = 0f, opacity = 1f))
        val bGraph = buildFilterGraph(
            plan = ExportPlan.Ready(listOf(blackBg), emptyList(), 5_000L, 0L),
            shapes = listOf(SliceShape(1280, 720, 30.0, true, true)),
            canvas = canvas,
            silentAudioIndex = emptyMap(),
        )
        assertTrue("纯黑背景应使用 color 源：$bGraph", bGraph.contains("color=c=black:s=1280x720:"))
        assertTrue("垂直翻转应生效：$bGraph", bGraph.contains("vflip,scale=640:360"))
    }

    @Test
    fun `片段转场混排生成零漂移tpad加xfade与闪黑闪白滤镜链`() {
        val s0 = ExportSlice(
            file = File("a.mp4"),
            inMillis = 0L,
            outMillis = 3_000L,
            atMillis = 0L,
            transitionOut = ClipTransition(ClipTransitionType.WIPE_LEFT, 600L),
        )
        val s1 = ExportSlice(
            file = File("b.mp4"),
            inMillis = 0L,
            outMillis = 4_000L,
            atMillis = 3_000L,
            transitionOut = ClipTransition(ClipTransitionType.FADE_WHITE, 800L),
        )
        val s2 = ExportSlice(
            file = File("c.mp4"),
            inMillis = 0L,
            outMillis = 2_000L,
            atMillis = 7_000L,
        )
        val graph = buildFilterGraph(
            plan = ExportPlan.Ready(listOf(s0, s1, s2), emptyList(), 9_000L, 0L),
            shapes = List(3) { SliceShape(1280, 720, 30.0, true, true) },
            canvas = canvas,
            silentAudioIndex = emptyMap(),
        )
        assertTrue("s0 尾应补 clone 帧 0.300s 且统一 timebase：$graph", graph.contains("tpad=stop_mode=clone:stop_duration=0.300,settb=AVTB[vg0]"))
        assertTrue("s1 首补 clone 帧 0.300s 且尾做闪白 fade：$graph", graph.contains("fade=t=out:st=3.600:d=0.400:c=white,tpad=start_mode=clone:start_duration=0.300,settb=AVTB[vg1]"))
        assertTrue("s2 首应做闪白 fade 且统一 timebase：$graph", graph.contains("fade=t=in:st=0:d=0.400:c=white,settb=AVTB[vg2]"))
        assertTrue("s0->s1 应使用 xfade wipeleft offset=2.700 且保持 AVTB：$graph", graph.contains("[vg0][vg1]xfade=transition=wipeleft:duration=0.600:offset=2.700,settb=AVTB[vx0]"))
        assertTrue("s1->s2 闪白应无缝 concat 并保持 AVTB 到 [vout]：$graph", graph.contains("[vx0][vg2]concat=n=2:v=1:a=0,settb=AVTB[vout]"))
        assertTrue("音频应同步 afade 后 concat 到 [aout]：$graph", graph.contains("[ag0][ag1][ag2]concat=n=3:v=0:a=1[aout]"))
        assertFalse("中间节点不得含 [vout]：$graph", graph.contains("[vout]["))
    }

    @Test
    fun `画中画叠加滤镜正确偏移输入下标与enable区间`() {
        val pip = ExportPipSlice(
            file = File("logo.png"),
            startAtMillis = 1_000L,
            durationMillis = 3_000L,
            posX = 0.8f,
            posY = 0.2f,
            scale = 0.25f,
            opacity = 0.8f,
            isStill = true,
        )
        val plan = ExportPlan.Ready(
            slices = listOf(videoSlice("a.mp4", 0L, 6_000L)),
            notes = emptyList(),
            filmMillis = 6_000L,
            estimatedBytes = 0L,
            pipSlices = listOf(pip),
        )
        val args = buildExportArgs(
            plan = plan,
            shapes = listOf(SliceShape(1280, 720, 30.0, true, true)),
            canvas = canvas,
            encoder = GpuEncoder.CPU,
            output = out,
        )
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue("应包含 PiP 缩放透明与时间偏移：$graph", graph.contains("[1:v]scale=320:180:force_original_aspect_ratio=decrease,format=rgba,colorchannelmixer=aa=0.8,setpts=PTS-STARTPTS+1.000/TB[pip0]"))
        assertTrue("应包含 enable 区间与居中坐标：$graph", graph.contains("overlay=x=1024-(w/2):y=144-(h/2):enable='between(t,1.000,4.000)':eof_action=pass[vout]"))
        assertTrue("静态 PNG 应走 image2 loop 1：$args", args.contains("image2") && args.any { it.endsWith("logo.png") })
    }
}
