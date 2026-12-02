package com.liverec.desktop.editing

import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.SegmentSpan
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.formatSrt
import com.liverec.desktop.translate.loadStandalonePlaylistCues
import com.liverec.desktop.translate.parseSrt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class QuickClipStandaloneExportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveTestFfmpeg(): String {
        val primary = FFmpegEngine.resolveFfmpegPath()
        if (File(primary).isFile) return primary
        val candidates = listOf(
            "LiveRecDesktop-1.0.0-windows-x64-20261120-fonts-exe-portable/ffmpeg.exe",
            "LiveRecDesktop-1.0.0-windows-x64-20261119-fontfix-exe-portable/ffmpeg.exe",
            "LiveRecDesktop-1.0.0-windows-x64-20261118-1247963-portable/tools/ffmpeg.exe",
        )
        return candidates.firstOrNull { File(it).isFile } ?: primary
    }

    private fun runCmd(vararg args: String) {
        val log = File.createTempFile("quick-clip-test-", ".log")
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

    private fun createSampleMp4(ffmpeg: String, target: File, durationSec: Int = 5) {
        target.parentFile?.mkdirs()
        runCmd(
            ffmpeg,
            "-nostdin",
            "-v",
            "error",
            "-f",
            "lavfi",
            "-i",
            "color=c=navy:s=320x240:r=25",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:sample_rate=48000",
            "-t",
            durationSec.toString(),
            "-c:v",
            "libx264",
            "-c:a",
            "aac",
            "-pix_fmt",
            "yuv420p",
            "-y",
            target.absolutePath,
        )
    }

    private suspend fun awaitJobDone(jobId: String, timeoutMs: Long = 60_000L): ExportJob =
        withTimeout(timeoutMs) {
            while (true) {
                val job = EditingExportController.jobs.value.firstOrNull { it.id == jobId }
                if (job != null && job.phase != ExportPhase.RUNNING) {
                    return@withTimeout job
                }
                kotlinx.coroutines.delay(50L)
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

    private fun localMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getDefault())
        cal.clear()
        cal.set(y, mo - 1, d, h, mi, s)
        return cal.timeInMillis
    }

    @Test
    fun `录播切片的编号同时避开遗留 srt 和并发预留`() {
        val dir = tempFolder.newFolder("clip-names")
        val orphan = File(dir, "clip_001.srt").apply { writeText("previous") }
        val first = EditingExportController.reserveClipFile(dir)
        try {
            assertEquals("clip_002.mp4", first.name)
            val second = EditingExportController.reserveClipFile(dir)
            try { assertEquals("clip_003.mp4", second.name) } finally { EditingExportController.releaseOutput(second) }
        } finally { EditingExportController.releaseOutput(first) }
        assertEquals("previous", orphan.readText())
    }

    @Test
    fun `归档起点反向映射跳过被删分段且边界取下一段`() {
        val dir = tempFolder.newFolder("archive-gap")
        val whole = File(dir, "session.mp4").apply { writeText("merged") }
        val later = File(dir, "seg_003.flv").apply { writeText("later") }
        SessionMetaStore.write(dir, SessionMeta(PlatformId.BILIBILI, "1", 1000L,
            segments = listOf(SegmentSpan(later.name, 20_000, 10_000))))
        val map = MediaTimelineMap(listOf(
            MediaTimelineSpan("seg_001.flv", 0, 10_000, 0, 10_000),
            MediaTimelineSpan(later.name, 20_000, 30_000, 10_000, 20_000),
        ))
        assertTrue(SessionMediaTimeline.write(whole, map))
        fun offset(file: File, local: Long, compact: Long) = EditingExportController.archiveSourceOffset(
            dir, ExportSlice(file, local, local + 100, 0), compact)
        assertEquals(9999L, offset(whole, 9999, 9999))
        assertEquals(20_000L, offset(whole, 10_000, 10_000))
        assertEquals(21_234L, offset(whole, 11_234, 11_234))
        assertEquals(21_234L, offset(later, 1234, 11_234))
    }

    @Test
    fun `启动只清扫过期的非活跃切片目录`() {
        val export = tempFolder.newFolder("clip-sweep")
        val tmp = File(export, ".clip-tmp").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val old = now - TimeUnit.DAYS.toMillis(2)
        fun staging(name: String, time: Long, recovery: Boolean = false): File = File(tmp, name).apply {
            mkdirs()
            File(this, "clip_001.mp4.tmp").apply { writeText("part"); assertTrue(setLastModified(time)) }
            if (recovery) File(this, FilmExporter.CLIP_RECOVERY_MARKER).apply { writeText(""); setLastModified(time) }
            assertTrue(setLastModified(time))
        }
        fun jobName(n: Int) = "clip-00000000-0000-4000-8000-${n.toString().padStart(12, '0')}"
        val expired = staging(jobName(1), old)
        val active = staging(jobName(2), old)
        val recent = staging(jobName(3), now)
        val recovery = staging(jobName(4), old, recovery = true)
        val unrelated = staging("not-a-job", old)
        assertEquals(4L, FilmExporter.sweepClipTemps(export, now) { it == active.name })
        assertFalse(expired.exists())
        assertTrue(listOf(active, recent, recovery, unrelated).all { it.isDirectory })
    }

    @Test
    fun `sessionDir 为空时按规范文件路径生成去重指纹且区分同名不同源视频`() {
        val dirA = tempFolder.newFolder("dirA")
        val dirB = tempFolder.newFolder("dirB")
        val sub = File(dirA, "nested").apply { mkdirs() }
        val fileA = File(dirA, "sample.mp4").apply { writeBytes(byteArrayOf(1)) }
        val fileAAlias = File(sub, "../sample.mp4")
        val fileB = File(dirB, "sample.mp4").apply { writeBytes(byteArrayOf(2)) }

        val reqA = QuickClipExportRequest(
            title = "导出作品",
            sessionDir = null,
            files = listOf(fileA),
            ranges = listOf(ClipRange(1_000L, 4_000L)),
        )
        val reqAlias = reqA.copy(files = listOf(fileAAlias))
        val reqOtherFile = reqA.copy(files = listOf(fileB))
        val reqBurnSub = reqA.copy(burnSubtitles = true)

        assertEquals(
            "同一独立视频的规范化别名路径应生成一致指纹",
            EditingExportController.quickClipFingerprint(reqA),
            EditingExportController.quickClipFingerprint(reqAlias),
        )
        assertNotEquals(
            "同名但路径不同的独立视频必须区分指纹",
            EditingExportController.quickClipFingerprint(reqA),
            EditingExportController.quickClipFingerprint(reqOtherFile),
        )
        assertNotEquals(
            "烧录开关不同必须区分指纹",
            EditingExportController.quickClipFingerprint(reqA),
            EditingExportController.quickClipFingerprint(reqBurnSub),
        )
    }

    @Test
    fun `独立源字幕加载仅读自身同名 srt 不误读父目录会话字幕`() {
        val dir = tempFolder.newFolder("standalone_sub")
        File(dir, "session.json").writeText("""{"platform":"bilibili","roomId":"1","startedAtMillis":1000}""")
        File(dir, "subtitles.jsonl").writeText("""{"s":0,"e":1000,"x":"误读整场","y":""}""" + "\n")
        File(dir, "session.srt").writeText(formatSrt(listOf(SubtitleCue(0L, 1_000L, "父目录session字幕"))))

        val sessionNamedMp4 = File(dir, "session.mp4").apply { writeBytes(byteArrayOf(1)) }
        val standaloneMp4 = File(dir, "my_clip.mp4").apply { writeBytes(byteArrayOf(2)) }
        File(dir, "my_clip.srt").writeText(formatSrt(listOf(SubtitleCue(200L, 1_200L, "独立文件自身字幕"))))
        val noSrtMp4 = File(dir, "no_srt.flv").apply { writeBytes(byteArrayOf(3)) }

        val loadedForStandalone = loadStandalonePlaylistCues(listOf(standaloneMp4), "ffmpeg")
        assertEquals(listOf("独立文件自身字幕"), loadedForStandalone.map { it.source })

        val loadedForNoSrtFlv = loadStandalonePlaylistCues(listOf(noSrtMp4), "ffmpeg")
        assertTrue("独立 FLV 无同名 srt 时不得回退父目录 session.json", loadedForNoSrtFlv.isEmpty())

        val loadedForSessionNamed = loadStandalonePlaylistCues(listOf(sessionNamedMp4), "ffmpeg")
        assertEquals(
            "同名 session.mp4 最多仅读同名 session.srt 而非 subtitles.jsonl",
            listOf("父目录session字幕"),
            loadedForSessionNamed.map { it.source },
        )
    }

    @Test
    fun `导出作品单段无损切片继承基准时间与标签并保留伴生srt且无临时残留`() = runBlocking {
        val ffmpeg = resolveTestFfmpeg()
        assumeTrue(File(ffmpeg).isFile)

        val exportRoot = tempFolder.newFolder("LiveRecExport")
        val sourceFile = File(exportRoot, "20261022_200000_测试主播.mp4")
        createSampleMp4(ffmpeg, sourceFile, durationSec = 5)
        val sourceSrt = File(exportRoot, "20261022_200000_测试主播.srt")
        sourceSrt.writeText(
            formatSrt(
                listOf(
                    SubtitleCue(500L, 1_500L, "片段前字幕"),
                    SubtitleCue(2_200L, 3_600L, "片段内字幕", "In Range"),
                ),
            ),
            Charsets.UTF_8,
        )
        val originalBytes = sourceFile.readBytes()
        val revBefore = ExportLibrary.revision.value

        var jobId: String? = null
        try {
            jobId = EditingExportController.startQuickClip(
                QuickClipExportRequest(
                    title = "测试主播",
                    sessionDir = null,
                    files = listOf(sourceFile),
                    ranges = listOf(ClipRange(2_125L, 3_875L)),
                    existingSubtitles = parseSrt(sourceSrt.readText(Charsets.UTF_8)),
                    burnDanmaku = false,
                    burnSuperChat = false,
                    burnSubtitles = false,
                    autoRecognizeSubtitles = false,
                    ffmpegPath = ffmpeg,
                    exportRoot = exportRoot,
                ),
            )
            val done = awaitJobDone(jobId)
            assertEquals("任务应完成，实际：${done.message}", ExportPhase.COMPLETED, done.phase)
            val output = done.output
            assertNotNull(output)
            assertTrue(output!!.isFile)
            assertEquals("20261022_200200_测试主播.mp4".replace("200200", "200002"), output.name)
            assertEquals(exportRoot.canonicalFile, output.parentFile?.canonicalFile)

            // 源文件未被覆盖
            assertTrue(sourceFile.isFile)
            assertTrue(originalBytes.contentEquals(sourceFile.readBytes()))

            // 伴生 .srt 按切片重零起点归档
            val archivedSrt = File(exportRoot, output.nameWithoutExtension + ".srt")
            assertTrue("无损切片应同步归档伴生 .srt", archivedSrt.isFile)
            val parsedClipCues = parseSrt(archivedSrt.readText(Charsets.UTF_8))
            assertEquals(1, parsedClipCues.size)
            assertEquals(75L, parsedClipCues[0].startMillis)
            assertEquals(1_475L, parsedClipCues[0].endMillis)
            assertTrue(parsedClipCues[0].source.contains("片段内字幕"))

            // 导出库解析验证基准时间继承 + revision 刷新
            val parsedItem = ExportLibrary.parse(output)!!
            assertEquals(localMillis(2026, 10, 22, 20, 0, 2), parsedItem.atMillis)
            assertEquals("测试主播", parsedItem.label)
            assertTrue(ExportLibrary.revision.value > revBefore)

            // 临时目录彻底清理，导出根目录无残留
            assertFalse(".clip-tmp 必须清理干净", File(exportRoot, ".clip-tmp").exists())
            assertEquals(2, ExportLibrary.items(exportRoot).size)
        } finally {
            jobId?.let { EditingExportController.dismiss(it) }
        }
    }

    @Test
    fun `导出作品多段切片含零秒起点不覆盖源文件且支持字幕烧录与彻底清理tmp`() = runBlocking {
        val ffmpeg = resolveTestFfmpeg()
        assumeTrue(File(ffmpeg).isFile)

        val exportRoot = tempFolder.newFolder("LiveRecExportMulti")
        val sourceFile = File(exportRoot, "20261022_200000_主播A.mp4")
        createSampleMp4(ffmpeg, sourceFile, durationSec = 6)
        val originalLen = sourceFile.length()

        var jobId: String? = null
        try {
            jobId = EditingExportController.startQuickClip(
                QuickClipExportRequest(
                    title = "主播A",
                    sessionDir = null,
                    files = listOf(sourceFile),
                    ranges = listOf(
                        ClipRange(0L, 2_000L),
                        ClipRange(3_000L, 5_000L),
                    ),
                    existingSubtitles = listOf(
                        SubtitleCue(200L, 1_800L, "第一段字幕"),
                        SubtitleCue(3_200L, 4_800L, "第二段字幕"),
                    ),
                    burnSubtitles = true,
                    subtitleStyle = SubtitleStyleConfig(),
                    configSnapshot = MonitorConfig(hardwareAcceleration = "none"),
                    ffmpegPath = ffmpeg,
                    exportRoot = exportRoot,
                ),
            )
            val done = awaitJobDone(jobId)
            assertEquals("多段导出应完成，实际：${done.message}", ExportPhase.COMPLETED, done.phase)

            val items = ExportLibrary.items(exportRoot)
            assertEquals("源作品 + 2 个新切片共 3 项", 3, items.size)
            val names = items.map { it.file.name }.toSet()
            assertTrue("源作品必须保留", "20261022_200000_主播A.mp4" in names)
            assertTrue("0秒起点切片应自动避让为 _2，绝不覆盖源文件", "20261022_200000_主播A_2.mp4" in names)
            assertTrue("第2段切片应继承 20:00:03 时间戳", "20261022_200003_主播A.mp4" in names)
            assertEquals(originalLen, sourceFile.length())

            // 硬压制模式不应写同名 .srt 避免重影
            assertFalse(File(exportRoot, "20261022_200000_主播A_2.srt").exists())
            assertFalse(File(exportRoot, "20261022_200003_主播A.srt").exists())

            // 输出成片均可探测出有效时长
            items.forEach { item ->
                assertTrue(MediaProbe.probe(item.file, ffmpeg).durationMillis >= 1_500L)
            }

            // 临时目录不残留
            assertFalse(File(exportRoot, ".clip-tmp").exists())
        } finally {
            jobId?.let { EditingExportController.dismiss(it) }
        }
    }

    @Test
    fun `非导出库独立视频切片回退lastModified与请求标题且无残留`() = runBlocking {
        val ffmpeg = resolveTestFfmpeg()
        assumeTrue(File(ffmpeg).isFile)

        val externalDir = tempFolder.newFolder("Downloads")
        val exportRoot = tempFolder.newFolder("LiveRecExportExt")
        val externalVideo = File(externalDir, "gameplay_raw.mp4")
        createSampleMp4(ffmpeg, externalVideo, durationSec = 4)
        val fixedMtime = localMillis(2026, 11, 28, 16, 45, 12)
        assertTrue(externalVideo.setLastModified(fixedMtime))

        var jobId: String? = null
        try {
            jobId = EditingExportController.startQuickClip(
                QuickClipExportRequest(
                    title = "高光时刻",
                    sessionDir = null,
                    files = listOf(externalVideo),
                    ranges = listOf(ClipRange(1_000L, 3_000L)),
                    ffmpegPath = ffmpeg,
                    exportRoot = exportRoot,
                ),
            )
            val done = awaitJobDone(jobId)
            assertEquals("独立文件切片应成功，实际：${done.message}", ExportPhase.COMPLETED, done.phase)
            val out = done.output
            assertNotNull(out)
            assertEquals("20261128_164512_高光时刻.mp4", out!!.name)
            assertTrue(externalVideo.isFile)
            assertFalse(File(exportRoot, ".clip-tmp").exists())
        } finally {
            jobId?.let { EditingExportController.dismiss(it) }
        }
    }

    @Test
    fun `无字幕且未就绪时开启自动识别安全失败且不残留临时目录`() = runBlocking {
        val ffmpeg = resolveTestFfmpeg()
        assumeTrue(File(ffmpeg).isFile)

        val externalDir = tempFolder.newFolder("ExternalAsrFail")
        val exportRoot = tempFolder.newFolder("LiveRecExportAsrFail")
        val video = File(externalDir, "clip_src.mp4")
        createSampleMp4(ffmpeg, video, durationSec = 3)

        var jobId: String? = null
        try {
            jobId = EditingExportController.startQuickClip(
                QuickClipExportRequest(
                    title = "测试",
                    sessionDir = null,
                    files = listOf(video),
                    ranges = listOf(ClipRange(0L, 2_000L)),
                    autoRecognizeSubtitles = true,
                    configSnapshot = MonitorConfig(subtitleModuleEnabled = false),
                    ffmpegPath = ffmpeg,
                    exportRoot = exportRoot,
                ),
            )
            val done = awaitJobDone(jobId)
            assertEquals(ExportPhase.FAILED, done.phase)
            assertTrue("应给出清晰边界提示，实际：${done.message}", done.message?.contains("字幕") == true)
            assertFalse(File(exportRoot, ".clip-tmp").exists())
            assertTrue(ExportLibrary.items(exportRoot).isEmpty())
        } finally {
            jobId?.let { EditingExportController.dismiss(it) }
        }
    }
}
