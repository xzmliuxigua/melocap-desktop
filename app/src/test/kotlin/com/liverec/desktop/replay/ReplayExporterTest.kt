package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class ReplayExporterTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `concat manifest writes exact duration directives after each positive-length input`() {
        val first = File(temp.root, "first.flv")
        val second = File(temp.root, "second.flv")
        val zeroLength = File(temp.root, "zero.flv")
        val normalizedRoot = temp.root.absolutePath.replace("\\", "/")

        val manifest = buildConcatManifest(listOf(first to 1_234L, second to 2_000L, zeroLength to 0L))

        assertEquals(
            "file '$normalizedRoot/first.flv'\nduration 1.234000\n" +
                "file '$normalizedRoot/second.flv'\nduration 2.000000\n" +
                "file '$normalizedRoot/zero.flv'\n",
            manifest,
        )
    }

    @Test
    fun `empty snapshot fails and always releases and removes its work directory`() {
        val workRoot = temp.newFolder("work-root")
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(release = { releases.incrementAndGet(); Unit }),
            danmakuBuffer = null,
            anchorName = "测试主播",
            ffmpegPath = "ffmpeg-does-not-need-to-exist",
            exportRoot = temp.newFolder("exports"),
            workRoot = workRoot,
        )

        assertTrue(result.isFailure)
        assertEquals("当前回放缓冲暂无可保存画面", result.exceptionOrNull()?.message)
        assertEquals(1, releases.get())
        assertTrue("导出工作目录残留", File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `ffmpeg process failure always releases snapshot and cleans work directory`() {
        val workRoot = temp.newFolder("work-root")
        val input = File(temp.root, "input.flv").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val configuredFfmpeg = FFmpegEngine.resolveFfmpegPath()
        val ffmpegAvailable = commandSucceeds(listOf(configuredFfmpeg, "-version"))
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(pinnedFiles = listOf(input), release = { releases.incrementAndGet(); Unit }),
            danmakuBuffer = null,
            anchorName = "测试主播",
            // FFmpeg 可用时验证真实进程非零退出；否则验证启动失败也能完成资源清理。
            ffmpegPath = if (ffmpegAvailable) configuredFfmpeg else File(temp.root, "missing-ffmpeg-binary").absolutePath,
            exportRoot = temp.newFolder("exports"),
            workRoot = workRoot,
        )

        assertTrue(result.isFailure)
        assertEquals(1, releases.get())
        assertTrue("导出工作目录残留", File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `available ffmpeg exports unique mp4 and ass replay files without leaving temp work`() {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath()
        assumeTrue("本机没有可用 FFmpeg", commandSucceeds(listOf(ffmpeg, "-version")))

        val source = File(temp.root, "synthetic.flv")
        val synthetic = commandSucceeds(
            listOf(
                ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", "testsrc=size=160x120:rate=5:duration=1",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=1",
                "-pix_fmt", "yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-g", "5",
                "-c:a", "aac", "-shortest", "-f", "flv",
                source.absolutePath,
            ),
        )
        assumeTrue("本机 FFmpeg 无法生成测试 FLV", synthetic && source.isFile && source.length() > 0L)

        val exportRoot = temp.newFolder("exports")
        val workRoot = temp.newFolder("work-root")
        val danmaku = ReplayDanmakuBuffer(5_000L).apply {
            append(DanmakuItem(atMillis = 100L, text = "回放弹幕", user = "tester", uid = 1L))
        }
        val firstReleases = AtomicInteger()
        val first = ReplayExporter.exportSnapshot(
            snapshot = snapshot(
                pinnedFiles = listOf(source),
                sliceEndOutTs = 1_000L,
                hasVideo = true,
                audioOnly = false,
                release = { firstReleases.incrementAndGet(); Unit },
            ),
            danmakuBuffer = danmaku,
            anchorName = "测试主播",
            ffmpegPath = ffmpeg,
            exportRoot = exportRoot,
            workRoot = workRoot,
        ).getOrThrow()

        assertTrue(first.file.isFile && first.file.length() > 0L)
        assertTrue(first.file.name.endsWith(".mp4"))
        assertTrue(first.file.name.contains("_回放"))
        val assFile = checkNotNull(first.assFile)
        assertTrue(assFile.isFile && assFile.length() > 0L)
        assertTrue(assFile.readText(Charsets.UTF_8).contains("回放弹幕"))
        assertEquals(1, firstReleases.get())

        val second = ReplayExporter.exportSnapshot(
            snapshot = snapshot(
                pinnedFiles = listOf(source),
                sliceEndOutTs = 1_000L,
                hasVideo = true,
                audioOnly = false,
            ),
            danmakuBuffer = null,
            anchorName = "测试主播",
            ffmpegPath = ffmpeg,
            exportRoot = exportRoot,
            workRoot = workRoot,
        ).getOrThrow()
        assertNotEquals("同名归档不得覆盖", first.file, second.file)
        assertTrue(second.file.isFile && second.file.length() > 0L)
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `hotkey target prefers single then pinned selected and most recently started buffering session`() {
        val first = session("first", started = 10L)
        val second = session("second", started = 20L)
        val third = session("third", started = 30L)
        val preparing = session("preparing", started = 100L, phase = ReplayPhase.PREPARING)
        val stopping = session("stopping", started = 200L, phase = ReplayPhase.STOPPING)

        assertEquals(first, selectHotkeyTarget(listOf(first), pinnedKey = null, selectedKey = null))
        assertEquals(second, selectHotkeyTarget(listOf(first, second), pinnedKey = "second", selectedKey = "first"))
        assertEquals(first, selectHotkeyTarget(listOf(first, second), pinnedKey = "not-buffering", selectedKey = "first"))
        assertEquals(second, selectHotkeyTarget(listOf(first, second), pinnedKey = null, selectedKey = "not-buffering"))
        assertEquals(third, selectHotkeyTarget(listOf(first, second, third), pinnedKey = null, selectedKey = null))
        assertEquals(null, selectHotkeyTarget(listOf(preparing, stopping), pinnedKey = "preparing", selectedKey = "stopping"))
    }

    private fun snapshot(
        pinnedFiles: List<File> = emptyList(),
        sliceEndOutTs: Long = 1_000L,
        hasVideo: Boolean = false,
        audioOnly: Boolean = true,
        release: () -> Unit = {},
    ) = ReplaySnapshot(
        pinnedFiles = pinnedFiles,
        memoryTailChunks = emptyList(),
        sliceStartOutTs = 0L,
        sliceEndOutTs = sliceEndOutTs,
        sliceStartWallMillis = 1_700_000_000_000L,
        hasVideo = hasVideo,
        audioOnly = audioOnly,
        release = release,
    )

    private fun session(
        key: String,
        started: Long,
        phase: ReplayPhase = ReplayPhase.BUFFERING,
    ) = ReplaySession(
        key = key,
        platform = PlatformId.BILIBILI,
        roomInput = key,
        phase = phase,
        startedAtMillis = started,
    )

    private fun commandSucceeds(command: List<String>): Boolean {
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (_: Exception) {
            return false
        }
        val drain = thread(isDaemon = true, name = "replay-export-test-process-output") {
            runCatching { process.inputStream.use { it.copyTo(java.io.OutputStream.nullOutputStream()) } }
        }
        return try {
            val finished = process.waitFor(30, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            drain.join(1_000)
            finished && process.exitValue() == 0
        } catch (_: Exception) {
            false
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                runCatching { process.waitFor(5, TimeUnit.SECONDS) }
            }
            runCatching { drain.join(1_000) }
        }
    }
}
