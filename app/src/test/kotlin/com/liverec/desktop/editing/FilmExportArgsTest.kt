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
        assertEquals("setpts 应出现四次（每路音视各一）", 4, Regex("setpts=PTS-STARTPTS").findAll(graph).count())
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
}
