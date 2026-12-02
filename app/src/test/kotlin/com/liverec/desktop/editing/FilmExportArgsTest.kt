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
}
