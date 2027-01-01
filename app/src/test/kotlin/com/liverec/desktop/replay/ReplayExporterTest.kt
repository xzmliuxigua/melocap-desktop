package com.liverec.desktop.replay

import com.liverec.desktop.core.FileNamingTemplate
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.TimeZone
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
    fun `empty snapshot fails and always releases without leaving work or recording sessions`() {
        val workRoot = temp.newFolder("work-root")
        val recordingsRoot = temp.newFolder("recordings")
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(release = { releases.incrementAndGet(); Unit }),
            danmakuItems = emptyList(),
            metadata = metadata(),
            ffmpegPath = "ffmpeg-does-not-need-to-exist",
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        )

        assertTrue(result.isFailure)
        assertEquals("当前回放缓冲暂无可保存画面", result.exceptionOrNull()?.message)
        assertEquals(1, releases.get())
        assertTrue("导出工作目录残留", File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
        assertTrue("失败导出不应创建录播场次", recordingsRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `ffmpeg process failure always releases without leaving work or recording sessions`() {
        val workRoot = temp.newFolder("work-root")
        val recordingsRoot = temp.newFolder("recordings")
        val input = File(temp.root, "input.flv").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val configuredFfmpeg = FFmpegEngine.resolveFfmpegPath()
        val ffmpegAvailable = commandSucceeds(listOf(configuredFfmpeg, "-version"))
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(pinnedFiles = listOf(input), release = { releases.incrementAndGet(); Unit }),
            danmakuItems = emptyList(),
            metadata = metadata(),
            // FFmpeg 可用时验证真实进程非零退出；否则验证启动失败也能完成资源清理。
            ffmpegPath = if (ffmpegAvailable) configuredFfmpeg else File(temp.root, "missing-ffmpeg-binary").absolutePath,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        )

        assertTrue(result.isFailure)
        assertEquals(1, releases.get())
        assertTrue("导出工作目录残留", File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
        assertTrue("失败导出不应创建录播场次", recordingsRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `release failure still removes the export work directory`() {
        val workRoot = temp.newFolder("work-root")
        val recordingsRoot = temp.newFolder("recordings")
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(release = {
                releases.incrementAndGet()
                throw IOException("测试释放失败")
            }),
            danmakuItems = emptyList(),
            metadata = metadata(),
            ffmpegPath = "ffmpeg-does-not-need-to-exist",
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        )

        assertTrue(result.isFailure)
        assertEquals("测试释放失败", result.exceptionOrNull()?.message)
        assertEquals(1, releases.get())
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
        assertTrue(recordingsRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `available ffmpeg archives unique video sessions with metadata and complete danmaku`() {
        val ffmpeg = availableFfmpeg()
        val source = syntheticFlv(ffmpeg)
        val recordingsRoot = temp.newFolder("recordings")
        val workRoot = temp.newFolder("work-root")
        val items = listOf(
            DanmakuItem(atMillis = 100L, text = "回放弹幕", user = "tester", uid = 1L),
            DanmakuItem(atMillis = 200L, text = "回放弹幕", user = "second", uid = 2L),
            DanmakuItem(
                atMillis = 300L, text = "醒目留言", user = "sc-user", uid = 3L,
                kind = DanmakuKind.SUPER_CHAT, price = 30, holdMillis = 600L,
                medalName = "粉丝团", medalLevel = 12,
            ),
            DanmakuItem(
                atMillis = 400L, text = "投喂礼物", user = "gift-user", uid = 4L,
                kind = DanmakuKind.GIFT, price = 3,
                gift = GiftMeta(
                    sourcePlatform = "bilibili", giftId = 42, giftName = "测试礼物", count = 3,
                    coinType = "gold", totalCoin = 3_000, comboId = "combo-42",
                    iconUrl = "https://example.invalid/gift.png", guardLevel = 1,
                    blindBoxName = "测试盲盒", blindBoxPriceCoin = 1_000,
                ),
            ),
            DanmakuItem(
                atMillis = 500L, text = "[大笑]", user = "emote-user", uid = 5L,
                emotes = mapOf("[大笑]" to EmoteSpec("https://example.invalid/emote.png", "笑脸")),
            ),
        )
        val releases = AtomicInteger()
        val first = ReplayExporter.exportSnapshot(
            snapshot = snapshot(
                pinnedFiles = listOf(source), hasVideo = true, audioOnly = false,
                release = { releases.incrementAndGet(); Unit },
            ),
            danmakuItems = items,
            metadata = metadata(),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
            zone = TimeZone.getTimeZone("UTC"),
            danmakuStyle = DanmakuStyleConfig(),
            sessionDirTemplate = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
        ).getOrThrow()

        assertEquals(File(recordingsRoot, "测试主播/20231114_221320"), first.sessionDir)
        assertEquals(File(first.sessionDir, "session.mp4"), first.file)
        assertTrue(first.file.isFile && first.file.length() > 0L)
        assertEquals(first.file.length(), first.sizeBytes)
        assertEquals(1_000L, first.durationMillis)
        assertEquals(1_700_000_000_000L, first.sliceStartWallMillis)
        assertEquals(1, releases.get())

        val json = JSONObject(File(first.sessionDir, "session.json").readText(Charsets.UTF_8))
        assertTrue(json.getBoolean("instantReplay"))
        assertEquals("bilibili", json.getString("platform"))
        assertEquals("21452505", json.getString("roomId"))
        assertEquals("测试主播", json.getString("anchorName"))
        assertEquals("测试直播间", json.getString("roomTitle"))
        assertEquals("测试显示名", json.getString("displayName"))
        assertEquals("原画", json.getString("qualityLabel"))
        assertTrue(json.getBoolean("automatic"))
        assertTrue(json.getBoolean("cleanEnd"))
        assertEquals(0, json.getInt("segmentCount"))
        assertEquals(first.file.length(), json.getLong("totalBytes"))
        assertEquals(1_000L, json.getLong("videoDurationMillis"))
        assertEquals(1_700_000_000_000L, json.getLong("startedAtMillis"))
        assertEquals(1_700_000_000_000L, json.getLong("firstTagAtMillis"))
        assertEquals(1_700_000_001_000L, json.getLong("endedAtMillis"))
        assertEquals(items, DanmakuStore.read(first.sessionDir))
        val jsonl = File(first.sessionDir, "danmaku.jsonl").readText(Charsets.UTF_8)
        assertTrue(jsonl.endsWith("\n"))
        assertEquals(5, jsonl.lineSequence().count { it.isNotBlank() })
        val assFile = checkNotNull(first.assFile)
        assertEquals(File(first.sessionDir, "danmaku.ass"), assFile)
        val ass = assFile.readText(Charsets.UTF_8)
        assertTrue(ass.contains("回放弹幕 (x2)"))
        assertTrue(ass.contains("醒目留言"))
        assertTrue(ass.contains("测试礼物"))
        val xml = File(first.sessionDir, "danmaku.xml").readText(Charsets.UTF_8)
        assertTrue(xml.contains("回放弹幕 (x2)"))
        assertTrue("XML 时间应以回放起点墙钟为基准", xml.contains(",1700000000,0,1,0"))
        val summary = RecordingStorage.sessions(recordingsRoot).single()
        assertEquals(first.sessionDir, summary.dir)
        assertTrue(summary.isInstantReplay)
        assertTrue(summary.hasMp4)
        assertEquals(0L, summary.totalBytes)
        assertEquals(1_000L, checkNotNull(summary.meta).videoDurationMillis)
        val firstBytes = first.file.readBytes()

        val second = ReplayExporter.exportSnapshot(
            snapshot = snapshot(pinnedFiles = listOf(source), hasVideo = true, audioOnly = false),
            danmakuItems = emptyList(),
            metadata = metadata(),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
            zone = TimeZone.getTimeZone("UTC"),
            danmakuStyle = DanmakuStyleConfig(),
            sessionDirTemplate = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
        ).getOrThrow()

        assertEquals(File(recordingsRoot, "测试主播/20231114_221320_2"), second.sessionDir)
        assertNotEquals("同名归档不得覆盖", first.file, second.file)
        assertArrayEquals(firstBytes, first.file.readBytes())
        assertTrue(second.file.isFile && second.file.length() > 0L)
        assertEquals(null, second.assFile)
        assertFalse(File(second.sessionDir, "danmaku.jsonl").exists())
        assertEquals(2, RecordingStorage.sessions(recordingsRoot).size)
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `duplicate filter changes ass and xml but never changes raw jsonl`() {
        val ffmpeg = availableFfmpeg()
        val source = syntheticFlv(ffmpeg)
        val recordingsRoot = temp.newFolder("recordings")
        val workRoot = temp.newFolder("work-root")
        val items = listOf(
            DanmakuItem(atMillis = 100L, text = "重复弹幕", user = "first", uid = 1L),
            DanmakuItem(atMillis = 200L, text = "重复弹幕", user = "second", uid = 2L),
        )
        for (filter in listOf(true, false)) {
            val result = ReplayExporter.exportSnapshot(
                snapshot = snapshot(pinnedFiles = listOf(source), hasVideo = true, audioOnly = false),
                danmakuItems = items,
                metadata = metadata().copy(filterDuplicateDanmaku = filter),
                ffmpegPath = ffmpeg,
                recordingsRoot = recordingsRoot,
                workRoot = workRoot,
            ).getOrThrow()

            assertEquals(items, DanmakuStore.read(result.sessionDir))
            val ass = checkNotNull(result.assFile).readText(Charsets.UTF_8)
            assertEquals(if (filter) 1 else 2, ass.lineSequence().count { it.startsWith("Dialogue: ") })
            val xml = File(result.sessionDir, "danmaku.xml").readText(Charsets.UTF_8)
            assertEquals(if (filter) 1 else 2, xml.lineSequence().count { it.contains("<d p=") })
            assertEquals(filter, ass.contains("重复弹幕 (x2)"))
            assertEquals(filter, xml.contains("重复弹幕 (x2)"))
        }
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `available ffmpeg archives audio only replay as a discoverable mp4 session`() {
        val ffmpeg = availableFfmpeg()
        val source = syntheticFlv(ffmpeg, audioOnly = true)
        val recordingsRoot = temp.newFolder("recordings")
        val workRoot = temp.newFolder("work-root")
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(pinnedFiles = listOf(source), release = { releases.incrementAndGet(); Unit }),
            danmakuItems = emptyList(),
            metadata = metadata().copy(platform = PlatformId.MISSEVAN, roomId = "12345"),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        ).getOrThrow()

        assertEquals("session.mp4", result.file.name)
        assertTrue(result.file.isFile && result.file.length() > 0L)
        assertTrue("纯音频回放应能被 FFmpeg 读取", commandSucceeds(listOf(
            ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error",
            "-i", result.file.absolutePath, "-map", "0:a:0", "-f", "null", "-",
        )))
        val summary = RecordingStorage.sessions(recordingsRoot).single()
        assertEquals(result.sessionDir, summary.dir)
        assertEquals("missevan", summary.platformKey)
        assertEquals("12345", summary.roomId)
        assertTrue(summary.isInstantReplay)
        assertTrue(summary.hasMp4)
        assertEquals(1_000L, checkNotNull(SessionMetaStore.read(result.sessionDir)).videoDurationMillis)
        assertEquals(1, releases.get())
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `archive failure releases snapshot and removes remuxed work files`() {
        val ffmpeg = availableFfmpeg()
        val source = syntheticFlv(ffmpeg)
        val recordingsRoot = temp.newFile("not-a-directory")
        val workRoot = temp.newFolder("work-root")
        val releases = AtomicInteger()
        val result = ReplayExporter.exportSnapshot(
            snapshot = snapshot(
                pinnedFiles = listOf(source), hasVideo = true, audioOnly = false,
                release = { releases.incrementAndGet(); Unit },
            ),
            danmakuItems = emptyList(),
            metadata = metadata(),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        )

        assertTrue(result.isFailure)
        assertTrue(recordingsRoot.isFile)
        assertEquals(0L, recordingsRoot.length())
        assertEquals(1, releases.get())
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `writeAll skips empty items and creates parent directories for jsonl`() {
        val file = File(temp.root, "nested/session/danmaku.jsonl")
        assertFalse(DanmakuStore.writeAll(file, emptyList()))
        assertFalse(file.exists())

        val items = listOf(DanmakuItem(atMillis = 123L, text = "换行\n与引号\"", user = "用户", uid = 42L))
        assertTrue(DanmakuStore.writeAll(file, items))
        assertEquals(items, DanmakuStore.read(file.parentFile))
        assertTrue(file.readText(Charsets.UTF_8).endsWith("\n"))
        assertEquals(1, file.readLines(Charsets.UTF_8).size)
        assertEquals(listOf("danmaku.jsonl"), file.parentFile.listFiles().orEmpty().map { it.name })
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

    private fun metadata() = ReplayExportMetadata(
        platform = PlatformId.BILIBILI,
        roomId = "21452505",
        anchorName = "测试主播",
        displayName = "测试显示名",
        roomTitle = "测试直播间",
        qualityLabel = "原画",
        automatic = true,
    )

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

    private fun availableFfmpeg(): String = FFmpegEngine.resolveFfmpegPath().also {
        assumeTrue("本机没有可用 FFmpeg", commandSucceeds(listOf(it, "-version")))
    }

    private fun syntheticFlv(ffmpeg: String, audioOnly: Boolean = false): File {
        val source = File(temp.root, if (audioOnly) "audio.flv" else "video.flv")
        val generated = commandSucceeds(buildList {
            addAll(listOf(ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-y"))
            if (!audioOnly) addAll(listOf("-f", "lavfi", "-i", "testsrc=size=160x120:rate=5:duration=1"))
            addAll(listOf("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=1"))
            if (!audioOnly) addAll(listOf(
                "-pix_fmt", "yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-g", "5",
            ))
            addAll(listOf("-c:a", "aac", "-shortest", "-f", "flv", source.absolutePath))
        })
        assertTrue("本机 FFmpeg 无法生成测试 FLV", generated && source.isFile && source.length() > 0L)
        return source
    }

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
