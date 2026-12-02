package com.liverec.desktop.export

import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.data.CleanupCandidate
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.QuickClipExportRequest
import com.liverec.desktop.editing.formatQuickClipSummary
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.screens.ConversionWorkbench
import com.liverec.desktop.ui.screens.UnifiedTaskKind
import com.liverec.desktop.ui.screens.activeBackgroundTaskCount
import com.liverec.desktop.ui.screens.mapExtraUnifiedTasks
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

class QuickClipAndQueueTest {

    @Test
    fun `无损参数保留毫秒和亚秒时长`() {
        val input = File("source.mp4")
        assertEquals(listOf("-ss", "1.875", "-i", input.absolutePath, "-t", "0.249"),
            FFmpegEngine.cutClipTimeArgs(input, 1875L, 249L))
        assertEquals("0.000", FFmpegEngine.cutClipTimeArgs(input, 0L, 1L)[1])
    }

    @Test
    fun `同选区的样式 识别配置 字幕时间和弹幕类别各自影响指纹`() {
        val chat = DanmakuItem(1000L, "hi", "A", 1L, DanmakuKind.CHAT)
        val req = QuickClipExportRequest(title = "clip", files = listOf(File("one.mp4")),
            ranges = listOf(ClipRange(0, 3000)), burnSubtitles = true, autoRecognizeSubtitles = true,
            burnDanmaku = true, burnSuperChat = true, danmaku = listOf(chat),
            existingSubtitles = listOf(SubtitleCue(100, 400, "cue")), ffmpegPath = "ffmpeg")
        val fp = EditingExportController::quickClipFingerprint
        val original = fp(req)
        assertEquals(original, fp(req.copy()))
        val variants = listOf(
            req.copy(subtitleStyle = req.subtitleStyle.copy(hasShadow = !req.subtitleStyle.hasShadow)),
            req.copy(configSnapshot = req.configSnapshot.copy(subtitleLanguage = "fr")),
            req.copy(existingSubtitles = listOf(SubtitleCue(110, 410, "cue"))),
            req.copy(existingSubtitles = emptyList()), req.copy(danmaku = emptyList()),
            req.copy(danmaku = listOf(chat.copy(kind = DanmakuKind.SUPER_CHAT))),
        )
        assertEquals(variants.size + 1, (variants.map(fp) + original).distinct().size)
    }

    @Test
    fun `多段导出租约同时保护清理计划和转封装删源`() {
        val root = Files.createTempDirectory("leased-recording").toFile()
        try {
            val dir = File(root, "recording").apply { mkdirs() }
            val segments = listOf("seg_001.flv", "seg_002.flv").map { n -> File(dir, n).apply { writeText("src") } }
            val stalePlan = listOf(CleanupCandidate(dir.path, 0L, 6L, active = false))
            checkNotNull(EditingExportController.leaseInputs(segments, dir)).use {
                assertTrue(EditingExportController.isSessionBusy(File(dir, ".")))
                assertTrue(EditingExportController.isInputBusy(segments.last()))
                assertFalse(EditingExportController.isSessionBusy(File(root, "recording-2")))
                assertEquals(0, RecordingCleaner.deleteSessions(root, stalePlan).deletedCount)
                assertNull(ConversionController.deleteIdleSourceSegments(dir, segments))
                assertTrue(segments.all { it.isFile })
            }
            // 剪辑项目只列了文件，没有显式提供会话目录：尚未打开的后段也足以保护整场。
            checkNotNull(EditingExportController.leaseInputs(listOf(segments.last()))).use {
                assertTrue(EditingExportController.isSessionBusy(dir))
                assertNull(ConversionController.deleteIdleSourceSegments(dir, segments))
                assertFalse(ExportLibrary.deleteItem(checkNotNull(ExportLibrary.parse(segments.last()))).deleted)
            }
            assertFalse(EditingExportController.isSessionBusy(dir))
            assertEquals(6L, checkNotNull(ConversionController.deleteIdleSourceSegments(dir, segments)))
            assertTrue(segments.none { it.exists() })
        } finally { root.deleteRecursively() }
    }

    @Test
    fun `buildSlicesAudioWavArgs 单段与多段均输出 16kHz 单声道 WAV 参数`() {
        val seg0 = File("E:/rec/seg_000.flv")
        val seg1 = File("E:/rec/seg_001.flv")
        val outWav = File("E:/tmp/clip.wav")

        val single = FFmpegEngine.buildSlicesAudioWavArgs(
            slices = listOf(ExportSlice(seg0, inMillis = 8_500L, outMillis = 20_500L, atMillis = 0L)),
            outputWav = outWav,
            ffmpegBin = "ffmpeg",
        )
        assertTrue(single.contains("-ss"))
        assertTrue(single.contains("8.500"))
        assertTrue(single.contains("12.000"))
        assertTrue(single.contains("16000"))
        assertTrue(single.contains("pcm_s16le"))
        assertEquals(outWav.absolutePath, single.last())

        val multi = FFmpegEngine.buildSlicesAudioWavArgs(
            slices = listOf(
                ExportSlice(seg0, inMillis = 50_000L, outMillis = 60_000L, atMillis = 0L),
                ExportSlice(seg1, inMillis = 0L, outMillis = 15_000L, atMillis = 10_000L),
            ),
            outputWav = outWav,
            ffmpegBin = "ffmpeg",
            hasAudioFlags = listOf(false, true),
            filterScriptFile = File("E:/tmp/audio.filters.txt"),
        )
        assertTrue("无音轨切片应自动补 anullsrc", multi.any { it.contains("anullsrc=") })
        assertTrue("多段应支持 -filter_complex_script 避免 Win32 命令行超长", multi.contains("-filter_complex_script"))
        val filterGraph = FFmpegEngine.buildSlicesAudioWavFilterGraph(
            slices = listOf(
                ExportSlice(seg0, inMillis = 50_000L, outMillis = 60_000L, atMillis = 0L),
                ExportSlice(seg1, inMillis = 0L, outMillis = 15_000L, atMillis = 10_000L),
            ),
            hasAudioFlags = listOf(false, true),
        )
        assertTrue("每段音频必须 apad+atrim 对齐成片时长防跨段偏移", filterGraph.contains("apad,atrim=duration=10.000"))
        assertTrue(filterGraph.contains("concat=n=2:v=0:a=1[aout]"))
        assertTrue(multi.contains("[aout]"))
    }

    @Test
    fun `选区外有字幕但所选区间无字幕时仍正确识别并烧录且同请求去重指纹稳定`() {
        val tmp = Files.createTempDirectory("clip-fp-test").toFile()
        try {
            val subDir = File(tmp, "sessionA").apply { mkdirs() }
            val aliasDir = File(tmp, "sub/../sessionA")
            val reqA = QuickClipExportRequest(
                title = "场次",
                sessionDir = subDir,
                files = emptyList(),
                ranges = listOf(ClipRange(60_000L, 90_000L)),
                // 仅有 0~10s 的字幕，与 60~90s 选区无交集
                existingSubtitles = listOf(SubtitleCue(0L, 10_000L, "片头")),
                autoRecognizeSubtitles = true,
            )
            val reqAlias = reqA.copy(sessionDir = aliasDir)
            assertEquals("1 段（00:30）· 识别并烧录字幕", formatQuickClipSummary(reqA))
            assertEquals(
                com.liverec.desktop.editing.EditingExportController.quickClipFingerprint(reqA),
                com.liverec.desktop.editing.EditingExportController.quickClipFingerprint(reqAlias),
            )
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `formatQuickClipSummary 准确汇总片段数、时长与烧录识别选项`() {
        val dir = File("E:/rec/20261129")
        val recBurn = QuickClipExportRequest(
            title = "测试场次",
            sessionDir = dir,
            files = emptyList(),
            ranges = listOf(ClipRange(8_000L, 452_000L)),
            burnDanmaku = true,
            autoRecognizeSubtitles = true,
        )
        assertEquals("1 段（07:24）· 烧录弹幕 + 识别并烧录字幕", formatQuickClipSummary(recBurn))

        val existingSub = recBurn.copy(
            existingSubtitles = listOf(SubtitleCue(10_000L, 12_000L, "你好")),
            burnDanmaku = false,
            burnSubtitles = true,
            autoRecognizeSubtitles = false,
        )
        assertEquals("1 段（07:24）· 烧录字幕", formatQuickClipSummary(existingSub))

        val lossless = recBurn.copy(burnDanmaku = false, autoRecognizeSubtitles = false)
        assertEquals("1 段（07:24）· 无损切片", formatQuickClipSummary(lossless))
    }

    @Test
    fun `统一队列优先展示自定义副标题与实时步骤文案并计入活跃角标`() {
        val runningClip = ExportJob(
            id = "clip-1",
            projectId = "quick-clip:20261129",
            projectName = "切片「测试场次」",
            phase = ExportPhase.RUNNING,
            progress = 0.36f,
            message = "字幕识别：本地识别",
            subtitle = "1 段（07:24）· 烧录弹幕 + 识别并烧录字幕",
        )
        val legacyJob = ExportJob(
            id = "e-legacy",
            projectId = "proj-42",
            projectName = "旧导出",
            phase = ExportPhase.COMPLETED,
            progress = 1f,
            message = "已完成",
        )

        assertEquals(1, activeBackgroundTaskCount(emptyList(), listOf(runningClip, legacyJob), emptyMap()))
        val mapped = mapExtraUnifiedTasks(listOf(runningClip, legacyJob), emptyMap())
        assertEquals(UnifiedTaskKind.EXPORT, mapped[0].kind)
        assertEquals("1 段（07:24）· 烧录弹幕 + 识别并烧录字幕", mapped[0].subtitle)
        assertEquals("字幕识别：本地识别", mapped[0].message)
        assertEquals("项目 ID：proj-42", mapped[1].subtitle)

        // 实机渲染「转码队列」确认当前正在干什么与百分比清晰展示
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 420), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    ConversionWorkbench(
                        tasks = emptyList(),
                        maxConcurrent = 2,
                        onConcurrencyChange = {},
                        onCancelAll = {},
                        onClearHistory = {},
                        onRemove = {},
                        onCancel = {},
                        onRetry = {},
                        onOpenFolder = {},
                        onPlayOutput = {},
                        exportJobs = listOf(runningClip),
                    )
                }
            }.use { scene ->
                scene.render()
                scene.layout("切片「测试场次」")
                scene.layout("36%")
                scene.capture("conversion-queue-clip-export-dark.png")
            }
        }
    }

    @Test
    fun `ExportLibrary 归档与删除时自动递增 revision 触发界面刷新`() {
        val tmpRoot = Files.createTempDirectory("export-rev-test").toFile()
        try {
            val exportRoot = File(tmpRoot, "LiveRecExport")
            val src = File(tmpRoot, "clip_001.mp4").apply { writeBytes(ByteArray(128) { 1 }) }

            val rev0 = ExportLibrary.revision.value
            val archived = ExportLibrary.importClip(
                source = src,
                sourceStartedAtMillis = 1_764_418_850_000L,
                anchorName = "测试主播",
                rootDir = exportRoot,
            )
            assertTrue("应归档成功", archived != null && archived.isFile)
            val rev1 = ExportLibrary.revision.value
            assertTrue("归档后 revision 应递增", rev1 > rev0)

            val item = ExportLibrary.items(exportRoot).single()
            val deleted = ExportLibrary.deleteItem(item, isSubtitleBusy = { false })
            assertTrue("应删除成功", deleted.deleted)
            assertTrue("删除后 revision 应再次递增", ExportLibrary.revision.value > rev1)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `sessionDir 为空时 startQuickClip 队列标题与指纹去重正常工作`() {
        val tmp = Files.createTempDirectory("clip-standalone-queue-test").toFile()
        var jobId: String? = null
        try {
            val missingA = File(tmp, "missing_a.mp4")
            val missingAlias = File(File(tmp, "nested").apply { mkdirs() }, "../missing_a.mp4")
            val missingB = File(tmp, "missing_b.mp4")

            val reqA = QuickClipExportRequest(
                title = "",
                sessionDir = null,
                files = listOf(missingA),
                ranges = listOf(ClipRange(0L, 10_000L)),
            )
            val reqAlias = reqA.copy(files = listOf(missingAlias))
            val reqB = reqA.copy(files = listOf(missingB))

            assertEquals(
                com.liverec.desktop.editing.EditingExportController.quickClipFingerprint(reqA),
                com.liverec.desktop.editing.EditingExportController.quickClipFingerprint(reqAlias),
            )
            assertTrue(
                com.liverec.desktop.editing.EditingExportController.quickClipFingerprint(reqA) !=
                    com.liverec.desktop.editing.EditingExportController.quickClipFingerprint(reqB),
            )

            jobId = com.liverec.desktop.editing.EditingExportController.startQuickClip(reqA)
            val job = com.liverec.desktop.editing.EditingExportController.jobs.value.firstOrNull { it.id == jobId }
            assertTrue("无标题时任务标题应回退到源文件名", job?.projectName == "切片「missing_a」")
            assertEquals("quick-clip:missing_a.mp4", job?.projectId)
        } finally {
            jobId?.let { com.liverec.desktop.editing.EditingExportController.dismiss(it) }
            tmp.deleteRecursively()
        }
    }
}
