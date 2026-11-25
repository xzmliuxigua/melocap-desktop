package com.liverec.desktop

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.sniffer.ResourceSnifferEngine
import com.liverec.desktop.translate.BuiltInSubtitleEngine
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.BuiltInSubtitleStatus
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleOptions
import com.liverec.desktop.translate.SubtitleResult
import com.liverec.desktop.translate.SubtitleTaskQueue
import com.liverec.desktop.translate.loadFileCues
import com.liverec.desktop.ui.screens.sessionDeleteBlockReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Batch4AuditFixesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `BuiltInSubtitleRuntime inspects states imports artifacts and uninstalls cleanly preserving srt`() = runBlocking {
        val recordingsDir = tmp.newFolder("recordings")
        val subRoot = BuiltInSubtitleRuntime.root(recordingsDir)

        // Existing session .srt inside recordings must survive uninstallation
        val sessionSrt = File(recordingsDir, "session.srt").apply { writeText("1\n00:00:00,000 --> 00:00:01,000\nhello\n") }

        // DISABLED state
        val disabledState = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(subtitleModuleEnabled = false),
            rootDir = subRoot,
            ffmpegAvailable = { true },
        )
        assertEquals(BuiltInSubtitleStatus.DISABLED, disabledState.status)
        assertFalse(disabledState.ready)

        // FFMPEG_MISSING state
        val noFfmpeg = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(subtitleModuleEnabled = true),
            rootDir = subRoot,
            ffmpegAvailable = { false },
        )
        assertEquals(BuiltInSubtitleStatus.FFMPEG_MISSING, noFfmpeg.status)

        // Local missing runtime -> RUNTIME_MISSING
        val noRuntime = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(subtitleModuleEnabled = true, subtitleEngineMode = "local"),
            rootDir = subRoot,
            ffmpegAvailable = { true },
        )
        assertEquals(BuiltInSubtitleStatus.RUNTIME_MISSING, noRuntime.status)

        // Import runtime -> MODEL_MISSING
        val srcRt = tmp.newFile("whisper-cli.exe").apply { writeBytes(ByteArray(200)) }
        BuiltInSubtitleRuntime.importRuntime(srcRt, subRoot)
        val noModel = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(subtitleModuleEnabled = true, subtitleEngineMode = "local"),
            rootDir = subRoot,
            ffmpegAvailable = { true },
        )
        assertEquals(BuiltInSubtitleStatus.MODEL_MISSING, noModel.status)

        // Import model + write cache -> READY & accurate byte sum
        val srcModel = tmp.newFile("ggml-tiny.bin").apply { writeBytes(ByteArray(350)) }
        BuiltInSubtitleRuntime.importModel(srcModel, subRoot)
        val cacheFile = File(BuiltInSubtitleRuntime.cacheDir(subRoot).apply { mkdirs() }, "tmp.wav").apply {
            writeBytes(ByteArray(150))
        }
        assertTrue(cacheFile.exists())

        val readyLocal = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(subtitleModuleEnabled = true, subtitleEngineMode = "local"),
            rootDir = subRoot,
            ffmpegAvailable = { true },
        )
        assertEquals(BuiltInSubtitleStatus.READY, readyLocal.status)
        assertTrue(readyLocal.ready)
        assertEquals(200L, readyLocal.storage.runtimeBytes)
        assertEquals(350L, readyLocal.storage.modelsBytes)
        assertEquals(150L, readyLocal.storage.cacheBytes)
        assertEquals(700L, readyLocal.storage.totalBytes)

        // Cloud checks allowNetwork, URL, model, key
        val cloudNoNet = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(
                subtitleEngineMode = "cloud",
                subtitleAllowNetwork = false,
                subtitleAsrApiUrl = "https://api.example.com/v1",
                subtitleAsrModel = "whisper-1",
                subtitleAsrApiKey = "sk-test",
            ),
            rootDir = subRoot,
            ffmpegAvailable = { true },
        )
        assertEquals(BuiltInSubtitleStatus.CLOUD_CONFIG_MISSING, cloudNoNet.status)

        val cloudReady = BuiltInSubtitleRuntime.inspect(
            config = MonitorConfig(
                subtitleEngineMode = "cloud",
                subtitleAllowNetwork = true,
                subtitleAsrApiUrl = "https://api.example.com/v1",
                subtitleAsrModel = "whisper-1",
                subtitleAsrApiKey = "sk-test",
            ),
            rootDir = subRoot,
            ffmpegAvailable = { true },
        )
        assertEquals(BuiltInSubtitleStatus.READY, cloudReady.status)

        // Uninstall removes runtime, models, cache and preserves recording .srt
        var stopCalled = false
        val report = BuiltInSubtitleRuntime.uninstallAndRelease(subRoot) { stopCalled = true }
        assertTrue(stopCalled)
        assertTrue(report.success)
        assertEquals(700L, report.freedBytes)
        assertEquals(0L, report.remainingBytes)
        assertFalse(BuiltInSubtitleRuntime.runtimeDir(subRoot).exists())
        assertFalse(BuiltInSubtitleRuntime.modelsDir(subRoot).exists())
        assertFalse(BuiltInSubtitleRuntime.cacheDir(subRoot).exists())
        assertTrue(sessionSrt.isFile)
    }

    @Test
    fun `BuiltInSubtitleEngine parses cloud json local output and preserves batch originals on partial translation`() {
        assertEquals("https://api.example.com/v1", BuiltInSubtitleEngine.normalizeApiBaseUrl("https://api.example.com/v1/audio/transcriptions/"))
        assertEquals("https://api.example.com/v1", BuiltInSubtitleEngine.normalizeApiBaseUrl("https://api.example.com/v1/chat/completions"))

        val verboseJson = """
            {
              "segments": [
                {"start": 0.5, "end": 2.25, "text": " Hello world "},
                {"start": 3.0, "end": 4.5, "text": "Next line"}
              ]
            }
        """.trimIndent()
        val offsetCues = BuiltInSubtitleEngine.parseVerboseJsonTranscription(verboseJson, offsetMillis = 600_000L)
        assertEquals(2, offsetCues.size)
        assertEquals(600_500L, offsetCues[0].startMillis)
        assertEquals(602_250L, offsetCues[0].endMillis)
        assertEquals("Hello world", offsetCues[0].source)

        val bracketOutput = "[00:00:01.000 --> 00:00:03.500] こんにちは\n[00:00:04.000 --> 00:00:06.200] 世界"
        val localCues = BuiltInSubtitleEngine.parseLocalAsrOutput(null, bracketOutput)
        assertEquals(2, localCues.size)
        assertEquals("こんにちは", localCues[0].source)
        assertEquals(1_000L, localCues[0].startMillis)
        assertEquals(6_200L, localCues[1].endMillis)

        // Translation mapping with fenced JSON & missing index preserves untranslated original source
        val respJson = JSONObject().put(
            "choices",
            org.json.JSONArray().put(
                JSONObject().put(
                    "message",
                    JSONObject().put("content", "```json\n[{\"i\":0,\"translation\":\"你好\"}]\n```"),
                ),
            ),
        ).toString()
        val merged = BuiltInSubtitleEngine.applyBatchTranslations(localCues, respJson)
        assertEquals("你好", merged[0].translation)
        assertEquals("こんにちは", merged[0].source)
        assertEquals("", merged[1].translation)
        assertEquals("世界", merged[1].source)
    }

    @Test
    fun `ConfigCodec roundtrips new built-in fields and ConfigTransfer strips secrets on export and keeps local secrets on import`() {
        val style = SubtitleStyleConfig(
            posYPercent = 82,
            posXPercent = 50f,
            alignMode = SubtitleAlign.LEFT,
            fontSizeSp = 22,
            textColorArgb = 0xFFFFEAA7L,
            bgOpacityPercent = 40,
            hasShadow = true,
        )
        val local = MonitorConfig(
            subtitleModuleEnabled = true,
            subtitleEngineMode = "cloud",
            subtitleAsrApiUrl = "https://asr.local/v1",
            subtitleAsrApiKey = "secret-local-asr",
            subtitleAsrModel = "whisper-1",
            subtitleTranslateApiUrl = "https://trans.local/v1",
            subtitleTranslateApiKey = "secret-local-trans",
            subtitleTranslateModel = "deepseek-chat",
            subtitleTargetLanguage = "ja",
            subtitleStyle = style,
        )
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(local))
        assertEquals(local, decoded)

        val exportedJson = ConfigTransfer.export(local, emptyList(), 1234L)
        val configJson = JSONObject(exportedJson).getJSONObject("config")
        assertFalse(configJson.has("subtitleAsrApiKey"))
        assertFalse(configJson.has("subtitleTranslateApiKey"))
        assertEquals("cloud", configJson.getString("subtitleEngineMode"))

        val targetLocal = MonitorConfig(
            subtitleAsrApiKey = "keep-target-asr-key",
            subtitleTranslateApiKey = "keep-target-trans-key",
        )
        val parsed = ConfigTransfer.parse(exportedJson)!!
        val applied = ConfigTransfer.applyImportedConfig(targetLocal, parsed)
        assertEquals("cloud", applied.subtitleEngineMode)
        assertEquals("https://asr.local/v1", applied.subtitleAsrApiUrl)
        assertEquals("whisper-1", applied.subtitleAsrModel)
        assertEquals("ja", applied.subtitleTargetLanguage)
        assertEquals(style.sanitized(), applied.subtitleStyle)
        assertEquals("keep-target-asr-key", applied.subtitleAsrApiKey)
        assertEquals("keep-target-trans-key", applied.subtitleTranslateApiKey)
    }

    @Test
    fun `SubtitleTaskQueue submitForFile runs independent per-file jobs without writing subtitle-status json`() = runBlocking {
        val exportDir = tmp.newFolder("LiveRecExport")
        val fileA = File(exportDir, "clipA.mp4").apply { writeBytes(ByteArray(32)) }
        val fileB = File(exportDir, "clipB.mp4").apply { writeBytes(ByteArray(32)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SubtitleTaskQueue(scope) { f, _, _ ->
            SubtitleResult(listOf(SubtitleCue(0L, 1200L, "sub-${f.nameWithoutExtension}", "译-${f.nameWithoutExtension}")))
        }
        try {
            assertTrue(queue.submitForFile(fileA, SubtitleOptions()))
            assertTrue(queue.submitForFile(fileB, SubtitleOptions()))
            withTimeout(5000) {
                queue.awaitIdleKey(fileA.canonicalPath)
                queue.awaitIdleKey(fileB.canonicalPath)
            }
            assertFalse(File(exportDir, "subtitle-status.json").exists())
            assertFalse(File(exportDir, "subtitles.jsonl").exists())
            assertEquals("完成", queue.jobs.value[fileA.canonicalPath]?.phase)
            assertEquals("完成", queue.jobs.value[fileB.canonicalPath]?.phase)
            assertEquals("sub-clipA\n译-clipA", loadFileCues(fileA).single().source)
            assertEquals("sub-clipB\n译-clipB", loadFileCues(fileB).single().source)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ExportLibrary deleteItem cleans sidecars respects busy guard and preserves siblings`() {
        val exportDir = tmp.newFolder("exports")
        val vidA = File(exportDir, "20261123_100000_AnchorA.mp4").apply { writeBytes(ByteArray(500)) }
        val srtA = File(exportDir, "20261123_100000_AnchorA.srt").apply { writeText("1\n00:00:00,000 --> 00:00:01,000\na\n") }
        val assA = File(exportDir, "20261123_100000_AnchorA.ass").apply { writeText("[Script Info]") }
        val tlA = File(exportDir, "20261123_100000_AnchorA.mp4.timeline.json").apply { writeText("{}") }

        val vidB = File(exportDir, "20261123_110000_AnchorB.mp4").apply { writeBytes(ByteArray(300)) }
        val srtB = File(exportDir, "20261123_110000_AnchorB.srt").apply { writeText("1\n00:00:00,000 --> 00:00:01,000\nb\n") }

        val itemA = ExportLibrary.parse(vidA)!!
        assertNotNull(itemA)
        assertTrue(ExportLibrary.hasSubtitle(itemA))

        // Blocked while subtitle job is busy
        val blocked = ExportLibrary.deleteItem(itemA) { true }
        assertFalse(blocked.deleted)
        assertEquals(0L, blocked.freedBytes)
        assertTrue(blocked.reason.contains("字幕"))
        assertTrue(vidA.exists())

        // Succeeds when idle and removes all sidecars for A without touching B
        val deleted = ExportLibrary.deleteItem(itemA) { false }
        assertTrue(deleted.deleted)
        assertTrue(deleted.freedBytes >= 500L)
        assertFalse(vidA.exists())
        assertFalse(srtA.exists())
        assertFalse(assA.exists())
        assertFalse(tlA.exists())
        assertTrue(vidB.exists())
        assertTrue(srtB.exists())
    }

    @Test
    fun `sessionDeleteBlockReason guards active recording conversion and subtitle jobs`() {
        val dir = tmp.newFolder("session_dir")
        val other = tmp.newFolder("other_dir")

        assertNotNull(sessionDeleteBlockReason(dir, setOf(dir.absolutePath), emptySet(), subtitleBusy = false))
        assertNotNull(sessionDeleteBlockReason(dir, emptySet(), setOf(dir), subtitleBusy = false))
        assertNotNull(sessionDeleteBlockReason(dir, emptySet(), emptySet(), subtitleBusy = true))
        assertNull(sessionDeleteBlockReason(dir, setOf(other.absolutePath), setOf(other), subtitleBusy = false))
    }

    @Test
    fun `ResourceSnifferEngine interactive args allow q shutdown and formatProbeSummary rejects non-2xx`() {
        val interactive = ResourceSnifferEngine.buildInteractiveFfmpegArgs("https://example.com/a.flv", "E:/out.tmp")
        assertFalse(interactive.contains("-nostdin"))
        assertTrue(interactive.contains("-movflags"))
        assertTrue(interactive.contains("+faststart"))
        assertTrue(interactive.contains("-f"))
        assertTrue(interactive.contains("mp4"))
        assertEquals("E:/out.tmp", interactive.last())

        val (ok404, msg404) = ResourceSnifferEngine.formatProbeSummary("https://example.com/a.flv", 404, "text/html", -1L)
        assertFalse(ok404)
        assertTrue(msg404.contains("404"))

        val (ok403, _) = ResourceSnifferEngine.formatProbeSummary("https://example.com/a.m3u8", 403, null, -1L)
        assertFalse(ok403)

        val (ok206, msg206) = ResourceSnifferEngine.formatProbeSummary("https://example.com/a.mp4", 206, "video/mp4", 20480L)
        assertTrue(ok206)
        assertTrue(msg206.contains("206"))
        assertTrue(msg206.contains("MP4"))
    }
}
