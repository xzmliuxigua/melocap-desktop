package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import org.junit.Rule

/**
 * 导出计划的三条硬规则（素材缺失不能静默跳过 / 截断必须有人话 / 不跨素材换算坐标）。
 *
 * 这些算错的表现是成片里画面错位，而验证成本是「录一场、剪一段、导出、一帧丧看」。
 */
class ProjectExportPlanTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun part(file: File, startMs: Long, endMs: Long) = MaterialPart(file, startMs, endMs)

    private fun video(ref: String, inMs: Long, outMs: Long) =
        ClipSegment.Video(id = "v-$ref-$inMs", source = ClipSource.session(ref), range = ClipRange(inMs, outMs))

    @Test
    fun `素材整个找不到时拦下并点名第几段`() {
        val project = ClipProject(
            name = "x",
            segments = listOf(video("good", 0, 1000), video("missing", 0, 1000)),
        )
        val file = tempFolder.newFile("a.flv")
        val plan = planExport(project) { source ->
            if (source.ref == "good") ClipMaterial(listOf(part(file, 0, 1000))) else null
        }
        assertTrue(plan is ExportPlan.Blocked)
        val problems = (plan as ExportPlan.Blocked).problems
        assertEquals(1, problems.size)
        assertTrue("应点名第 2 段，实际：$problems", problems[0].contains("第 2 段"))
    }

    @Test
    fun `要的区间超过素材时截断并留下提示`() {
        val project = ClipProject(name = "x", segments = listOf(video("s", 0, 10_000)))
        val file = tempFolder.newFile("a.flv")
        // 素材只有 4 秒，用户要 10 秒
        val plan = planExport(project) { ClipMaterial(listOf(part(file, 0, 4_000))) }
        assertTrue(plan is ExportPlan.Ready)
        val ready = plan as ExportPlan.Ready
        assertEquals(4_000L, ready.filmMillis)
        assertTrue("应有截断提示，实际：${ready.notes}", ready.notes.any { it.contains("末尾") })
    }

    @Test
    fun `跨分段时拆成多片且坐标正确`() {
        val seg1 = tempFolder.newFile("seg_000.flv")
        val seg2 = tempFolder.newFile("seg_001.flv")
        // 整场：seg1 占 0..5000，seg2 占 5000..9000
        val project = ClipProject(name = "x", segments = listOf(video("s", 3_000, 8_000)))
        val plan = planExport(project) {
            ClipMaterial(listOf(part(seg1, 0, 5_000), part(seg2, 5_000, 9_000)), seekable = false)
        }
        assertTrue(plan is ExportPlan.Ready)
        val slices = (plan as ExportPlan.Ready).slices
        assertEquals(2, slices.size)

        // 第一片：seg1 的 3000..5000（文件内坐标），摆在成片 0
        assertEquals(seg1, slices[0].file)
        assertEquals(3_000L, slices[0].inMillis)
        assertEquals(5_000L, slices[0].outMillis)
        assertEquals(0L, slices[0].atMillis)

        // 第二片：seg2 的 0..3000（它自己的时间轴），摆在成片 2000
        assertEquals(seg2, slices[1].file)
        assertEquals(0L, slices[1].inMillis)
        assertEquals(3_000L, slices[1].outMillis)
        assertEquals(2_000L, slices[1].atMillis)

        assertEquals(5_000L, (plan as ExportPlan.Ready).filmMillis)
    }

    @Test
    fun `纯音频素材被拦下并点名第几段`() {
        // 导入的 mp3 能量出时长，但没有画面。以前一路走到 FFmpeg，
        // 报的是「所有编码通道都没能产出可用的文件」—— 跟音频毫无关系
        val project = ClipProject(
            name = "x",
            segments = listOf(
                video("good", 0, 1_000),
                ClipSegment.Video(id = "a", source = ClipSource.file("media/song.mp3"), range = ClipRange(0, 5_000)),
            ),
        )
        val plan = planExport(project) { source ->
            if (source.kind == ClipSourceKind.FILE) {
                ClipMaterial(listOf(part(tempFolder.newFile("song.mp3"), 0, 5_000)), hasVideo = false)
            } else {
                ClipMaterial(listOf(part(tempFolder.newFile("v.flv"), 0, 1_000)))
            }
        }
        assertTrue(plan is ExportPlan.Blocked)
        val problems = (plan as ExportPlan.Blocked).problems
        assertEquals(1, problems.size)
        assertTrue("应点名第 2 段，实际：$problems", problems[0].contains("第 2 段"))
        assertTrue("应说明没有画面，实际：$problems", problems[0].contains("没有画面"))
    }

    @Test
    fun `纯音频不影响图片段`() {
        val pic = tempFolder.newFile("p.png")
        val project = ClipProject(
            name = "x",
            segments = listOf(
                ClipSegment.Still(id = "still", source = ClipSource.file("media/p.png"), durationMillis = 3_000),
            ),
        )
        val plan = planExport(project) {
            ClipMaterial(listOf(part(pic, 0, UNKNOWN_MATERIAL_MILLIS)), hasVideo = false)
        }
        assertTrue(plan is ExportPlan.Ready)
    }

    @Test
    fun `正好落在分段边界上只算后一个分段`() {
        val seg1 = tempFolder.newFile("s0.flv")
        val seg2 = tempFolder.newFile("s1.flv")
        val project = ClipProject(name = "x", segments = listOf(video("s", 5_000, 7_000)))
        val plan = planExport(project) {
            ClipMaterial(listOf(part(seg1, 0, 5_000), part(seg2, 5_000, 9_000)))
        }
        val slices = (plan as ExportPlan.Ready).slices
        assertEquals(1, slices.size)
        assertEquals(seg2, slices[0].file)
        assertEquals(0L, slices[0].inMillis)
    }

    @Test
    fun `图片占用用户选的时长`() {
        val pic = tempFolder.newFile("p.png")
        val project = ClipProject(
            name = "x",
            segments = listOf(
                video("s", 0, 1_000),
                ClipSegment.Still(id = "still", source = ClipSource.file("media/p.png"), durationMillis = 3_000),
            ),
        )
        val plan = planExport(project) { source ->
            when (source.kind) {
                ClipSourceKind.SESSION -> ClipMaterial(listOf(part(tempFolder.newFile("v.flv"), 0, 1_000)))
                ClipSourceKind.FILE -> ClipMaterial(listOf(part(pic, 0, UNKNOWN_MATERIAL_MILLIS)))
            }
        }
        val ready = plan as ExportPlan.Ready
        assertEquals(2, ready.slices.size)
        assertTrue(ready.slices[1].isStill)
        assertEquals(0L, ready.slices[1].inMillis)
        assertEquals(3_000L, ready.slices[1].outMillis)
        assertEquals(1_000L, ready.slices[1].atMillis)
        assertEquals(4_000L, ready.filmMillis)
    }

    @Test
    fun `空工程拦下`() {
        val plan = planExport(ClipProject(name = "x")) { null }
        assertTrue(plan is ExportPlan.Blocked)
    }

    @Test
    fun `一片都切不出来时拦下而不是给空成片`() {
        val file = tempFolder.newFile("a.flv")
        // 要 10..20 秒，但素材只有 0..5 秒
        val project = ClipProject(name = "x", segments = listOf(video("s", 10_000, 20_000)))
        val plan = planExport(project) { ClipMaterial(listOf(part(file, 0, 5_000))) }
        assertTrue(plan is ExportPlan.Blocked)
    }

    @Test
    fun `长度未知的素材按整份估算磁盘占用`() {
        val file = tempFolder.newFile("a.mp4")
        file.writeBytes(ByteArray(1024 * 100))
        val project = ClipProject(name = "x", segments = listOf(video("s", 0, 10_000)))
        val plan = planExport(project) { ClipMaterial(listOf(part(file, 0, UNKNOWN_MATERIAL_MILLIS))) }
        val ready = plan as ExportPlan.Ready
        assertEquals(1024L * 100, ready.estimatedBytes)
    }

    @Test
    fun `有效时长的素材按比例估算`() {
        val file = tempFolder.newFile("a.flv")
        file.writeBytes(ByteArray(1000))
        val project = ClipProject(name = "x", segments = listOf(video("s", 0, 5_000)))
        // 素材 10 秒、取一半
        val plan = planExport(project) { ClipMaterial(listOf(part(file, 0, 10_000))) }
        assertEquals(500L, (plan as ExportPlan.Ready).estimatedBytes)
    }

    @Test
    fun `多段成片时长是各段之和`() {
        val f1 = tempFolder.newFile("a.flv")
        val f2 = tempFolder.newFile("b.flv")
        val project = ClipProject(
            name = "x",
            segments = listOf(video("a", 0, 1_000), video("b", 0, 2_000), video("a", 1_000, 4_000)),
        )
        val plan = planExport(project) { source ->
            when (source.ref) {
                "a" -> ClipMaterial(listOf(part(f1, 0, 5_000)))
                else -> ClipMaterial(listOf(part(f2, 0, 5_000)))
            }
        }
        assertNotNull(plan)
        assertEquals(1_000L + 2_000L + 3_000L, (plan as ExportPlan.Ready).filmMillis)
    }

    @Test
    fun `planExport 透传音量静音倍速并按输出时长推进切片起点`() {
        val f1 = tempFolder.newFile("fast.mp4")
        val f2 = tempFolder.newFile("normal.mp4")
        val seg1 = ClipSegment.Video(
            id = "s1",
            source = ClipSource.session("a"),
            range = ClipRange(0L, 10_000L),
            volume = 1.4f,
            muted = true,
            speed = 2.0f,
        )
        val seg2 = ClipSegment.Video(
            id = "s2",
            source = ClipSource.session("b"),
            range = ClipRange(0L, 4_000L),
            volume = 0.8f,
            muted = false,
            speed = 0.5f,
        )
        val plan = planExport(ClipProject("speed", listOf(seg1, seg2))) { src ->
            if (src.ref == "a") ClipMaterial(listOf(part(f1, 0L, 10_000L)))
            else ClipMaterial(listOf(part(f2, 0L, 4_000L)))
        } as ExportPlan.Ready

        assertEquals(2, plan.slices.size)
        assertEquals(0L, plan.slices[0].atMillis)
        assertEquals(10_000L, plan.slices[0].sourceDurationMillis)
        assertEquals(5_000L, plan.slices[0].durationMillis)
        assertEquals(1.4f, plan.slices[0].volume, 0.001f)
        assertTrue(plan.slices[0].muted)
        assertEquals(2.0f, plan.slices[0].speed, 0.001f)

        assertEquals(5_000L, plan.slices[1].atMillis)
        assertEquals(4_000L, plan.slices[1].sourceDurationMillis)
        assertEquals(8_000L, plan.slices[1].durationMillis)
        assertEquals(13_000L, plan.filmMillis)
    }

    @Test
    fun `中间删段空洞给出缺失分段提示而非误报超出末尾`() {
        val seg0 = tempFolder.newFile("seg_000.flv")
        val seg2 = tempFolder.newFile("seg_002.flv")
        val project = ClipProject("gap", listOf(video("s", 0L, 30_000L)))
        val plan = planExport(project) {
            ClipMaterial(listOf(part(seg0, 0L, 10_000L), part(seg2, 20_000L, 30_000L)))
        } as ExportPlan.Ready
        assertEquals(20_000L, plan.filmMillis)
        assertTrue("应提示已删除分段，实际：${plan.notes}", plan.notes.any { it.contains("已删除分段") })
    }
}
