package com.liverec.desktop

import com.liverec.desktop.core.UpdateChecker
import com.liverec.desktop.danmaku.DanmakuClient
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.douyin.DouyinProtocol
import com.liverec.desktop.danmaku.douyin.num
import com.liverec.desktop.danmaku.douyin.parseMessage
import com.liverec.desktop.danmaku.douyin.str
import com.liverec.desktop.danmaku.douyu.DouyuProtocol
import com.liverec.desktop.danmaku.kuaishou.KuaishouProtocol
import com.liverec.desktop.data.AiProfile
import com.liverec.desktop.data.AiProtocol
import com.liverec.desktop.data.CleanupCandidate
import com.liverec.desktop.data.CleanupPolicy
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.CredentialStore
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.data.formatSegmentMinutesLabel
import com.liverec.desktop.data.resolveMaxSegmentBytes
import com.liverec.desktop.data.resolveSegmentMillis
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.monitor.MonitorEngine
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RecordingDriver
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.StreamNotAvailableException
import com.liverec.desktop.platform.bilibili.streamCandidatesIn
import com.liverec.desktop.platform.webUrlOf
import com.liverec.desktop.platform.xiaohongshu.XiaohongshuPlatform
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvReader
import com.liverec.desktop.recorder.FlvRecorder
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.recorder.collectRecordedDanmaku
import com.liverec.desktop.ui.screens.streamerBadgesOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class Batch1AuditFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun amf0String(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return byteArrayOf(0x02, ((bytes.size ushr 8) and 0xFF).toByte(), (bytes.size and 0xFF).toByte()) + bytes
    }

    private fun amf0PropNumber(name: String, value: Double): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val num = ByteBuffer.allocate(8).putDouble(value).array()
        return byteArrayOf(((nameBytes.size ushr 8) and 0xFF).toByte(), (nameBytes.size and 0xFF).toByte()) +
            nameBytes + byteArrayOf(0x00) + num
    }

    @Test
    fun `FLV sequence header does not open segment early duplicate videoConfig or preserve non-zero onMetaData duration`() =
        runBlocking {
            val avcSeq = byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x64)
            val aacSeq = byteArrayOf(0xAF.toByte(), 0x00, 0x12, 0x10)
            val avcIdr = byteArrayOf(0x17, 0x01, 0x00, 0x00, 0x00, 0x65)
            val avcP = byteArrayOf(0x27, 0x01, 0x00, 0x00, 0x00, 0x41)
            val scriptPayload = amf0String("onMetaData") +
                byteArrayOf(0x08, 0x00, 0x00, 0x00, 0x03) +
                amf0PropNumber("duration", 12.5) +
                amf0PropNumber("filesize", 999999.0) +
                amf0PropNumber("width", 1920.0) +
                byteArrayOf(0x00, 0x00, 0x09)

            val flvBytes = ByteArrayOutputStream().apply {
                Flv.writeFileHeader(this)
                Flv.writeTag(this, FlvTag(Flv.TAG_SCRIPT, 0L, scriptPayload), 0L)
                Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 0L, avcSeq), 0L)
                Flv.writeTag(this, FlvTag(Flv.TAG_AUDIO, 0L, aacSeq), 0L)
                Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 8_000L, avcIdr), 8_000L)
                Flv.writeTag(this, FlvTag(Flv.TAG_VIDEO, 8_040L, avcP), 8_040L)
            }.toByteArray()

            val server = ServerSocket(0)
            val t = thread(isDaemon = true) {
                runCatching {
                    server.accept().use { sock ->
                        val br = sock.getInputStream().bufferedReader()
                        while (true) {
                            val line = br.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = sock.getOutputStream()
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Length: ${flvBytes.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray(Charsets.US_ASCII),
                        )
                        out.write(flvBytes)
                        out.flush()
                    }
                }
            }

            try {
                val sessionDir = tempFolder.newFolder("flv_seq")
                val calls = AtomicInteger(0)
                val recorder = FlvRecorder(
                    sessionDir = sessionDir,
                    resolve = {
                        if (calls.getAndIncrement() == 0) {
                            StreamInfo("http://127.0.0.1:${server.localPort}/live.flv", StreamFormat.FLV)
                        } else {
                            throw StreamNotAvailableException("end")
                        }
                    },
                )
                recorder.run()
                t.join(3000)

                val seg0 = File(sessionDir, "seg_000.flv")
                assertTrue(seg0.exists())
                val reader = FlvReader(Buffer().write(seg0.readBytes()))
                reader.readFileHeader()
                val readTags = buildList {
                    while (true) add(reader.readTag() ?: break)
                }
                assertEquals(1, readTags.count { it.isVideoConfig })
                assertEquals(1, readTags.count { it.isAudioConfig })
                val firstIdr = readTags.first { it.isKeyframe }
                assertEquals(0L, firstIdr.timestamp)

                val scriptOut = readTags.first { it.isScript }
                val durIdx = scriptOut.data.indexOfSub("duration".toByteArray())
                assertTrue(durIdx >= 0)
                val valOffset = durIdx + "duration".length + 1
                assertEquals(
                    0.0,
                    ByteBuffer.wrap(scriptOut.data, valOffset, 8).getDouble(),
                    0.0,
                )
                val widthIdx = scriptOut.data.indexOfSub("width".toByteArray())
                assertTrue(widthIdx >= 0)
                assertEquals(
                    1920.0,
                    ByteBuffer.wrap(scriptOut.data, widthIdx + "width".length + 1, 8).getDouble(),
                    0.0,
                )
            } finally {
                runCatching { server.close() }
            }
        }

    private fun ByteArray.indexOfSub(sub: ByteArray): Int {
        outer@ for (i in 0..(size - sub.size)) {
            for (j in sub.indices) {
                if (this[i + j] != sub[j]) continue@outer
            }
            return i
        }
        return -1
    }

    @Test
    fun `SEGMENT_NEVER and duration-only segmentation disable byte-size cap across models and badges`() {
        assertEquals(SEGMENT_NEVER, MonitorConfig(segmentMinutes = SEGMENT_NEVER).sanitized().segmentMinutes)
        assertEquals(SEGMENT_NEVER, Streamer("1", PlatformId.BILIBILI, "1", "1", segmentMinutes = SEGMENT_NEVER).sanitized().segmentMinutes)
        assertEquals(Long.MAX_VALUE, resolveSegmentMillis(SEGMENT_NEVER))
        assertEquals("不切割", formatSegmentMinutesLabel(SEGMENT_NEVER))
        assertEquals("跟随全局默认", formatSegmentMinutesLabel(SEGMENT_INHERIT))

        assertEquals(Long.MAX_VALUE, FlvRecorder.DEFAULT_MAX_SEGMENT_BYTES)
        assertEquals(Long.MAX_VALUE, resolveMaxSegmentBytes(SEGMENT_NEVER))
        assertEquals(Long.MAX_VALUE, resolveMaxSegmentBytes(5))
        assertEquals(Long.MAX_VALUE, resolveMaxSegmentBytes(60))
        assertEquals(Long.MAX_VALUE, resolveMaxSegmentBytes(120))

        val badges = streamerBadgesOf(
            Streamer("1", PlatformId.BILIBILI, "1", "1", segmentMinutes = SEGMENT_NEVER),
        )
        assertTrue(badges.any { it.text == "不切割" })
    }

    @Test
    fun `RecordingStorage prevents same-name cross-platform collisions same-second races and updates ClipProjects on migration`() {
        val root = tempFolder.newFolder("rec_collisions")

        val chA = RecordingStorage.roomDir(PlatformId.CHANNELS, "idA", streamerName = "视频号主播", rootDir = root)
        val chB = RecordingStorage.roomDir(PlatformId.CHANNELS, "idB", streamerName = "视频号主播", rootDir = root)
        assertNotEquals(chA.name, chB.name)

        val bDir = RecordingStorage.roomDir(PlatformId.BILIBILI, "1001", streamerName = "同名主播", rootDir = root)
        val bSess = File(bDir, "20261122_100000").apply { mkdirs() }
        SessionMetaStore.write(bSess, SessionMeta(PlatformId.BILIBILI, "1001", 1_000L, anchorName = "同名主播"))
        File(bSess, "seg_000.flv").writeBytes(ByteArray(128))

        val dDir = RecordingStorage.roomDir(PlatformId.DOUYIN, "web:2002", streamerName = "同名主播", rootDir = root)
        assertNotEquals(bDir.name, dDir.name)

        val dSess = File(dDir, "20261122_110000").apply { mkdirs() }
        SessionMetaStore.write(dSess, SessionMeta(PlatformId.DOUYIN, "web:2002", 2_000L, anchorName = "同名主播"))
        File(dSess, "seg_000.flv").writeBytes(ByteArray(128))

        // 即使强行放在同一目录下，summarize() 也必须按各自 session.json 归属平台
        val crossSess = File(bDir, "20261122_120000").apply { mkdirs() }
        SessionMetaStore.write(crossSess, SessionMeta(PlatformId.DOUYIN, "web:3003", 3_000L, anchorName = "同名主播"))
        File(crossSess, "seg_000.flv").writeBytes(ByteArray(128))
        val summaries = RecordingStorage.sessions(root)
        assertEquals("douyin", summaries.first { it.dir.name == "20261122_120000" }.platformKey)
        assertEquals("bilibili", summaries.first { it.dir.name == "20261122_100000" }.platformKey)

        // 同秒分配两个独立 session 目录
        val s1 = RecordingStorage.newSessionDir(PlatformId.BILIBILI, "9001", streamerName = "同秒测试", rootDir = root)
        val s2 = RecordingStorage.newSessionDir(PlatformId.BILIBILI, "9001", streamerName = "同秒测试", rootDir = root)
        assertNotEquals(s1.absolutePath, s2.absolutePath)

        // 旧目录迁移应同步修正现有剪辑草稿中的 SESSION 引用
        val migRoot = tempFolder.newFolder("rec_mig_root")
        val legacyDir = File(migRoot, "bilibili_777/20261001_090000").apply { mkdirs() }
        File(legacyDir, "seg_000.flv").writeBytes(ByteArray(128))
        SessionMetaStore.write(legacyDir, SessionMeta(PlatformId.BILIBILI, "777", 1_000L, anchorName = "老主播"))
        val projects = EditingStorage.projects(migRoot)
        val pid = projects.create("测试草稿", 1_000L)!!
        projects.write(
            pid,
            ClipProject(
                name = "测试草稿",
                segments = listOf(
                    ClipSegment.Video(ClipSource.session("bilibili_777/20261001_090000"), ClipRange(0L, 1_000L)),
                ),
            ),
        )
        val previousMigrator = RecordingStorage.onRoomDirMigrated
        RecordingStorage.onRoomDirMigrated = { rDir, folderRenames, sessionRenames ->
            val st = EditingStorage.projects(rDir)
            for (entry in st.list()) {
                var changed = false
                val updatedSegments = entry.project.segments.map { segment ->
                    if (segment is ClipSegment.Video && segment.source.kind == com.liverec.desktop.editing.ClipSourceKind.SESSION) {
                        val newRef = RecordingStorage.remapSessionRef(segment.source.ref, folderRenames, sessionRenames)
                        if (newRef != segment.source.ref) {
                            changed = true
                            segment.copy(source = ClipSource.session(newRef))
                        } else segment
                    } else segment
                }
                if (changed) st.write(entry.id, entry.project.copy(segments = updatedSegments))
            }
        }
        try {
            assertEquals(1, RecordingStorage.migrateLegacyRoomDirs(migRoot))
            val updated = projects.read(pid)!!
            assertEquals("老主播/20261001_090000", updated.segments.single().source.ref)
        } finally {
            RecordingStorage.onRoomDirMigrated = previousMigrator
        }
    }

    @Test
    fun `platform URLs, Bilibili extra concat, XHS xsec_token, Douyin ACK and Douyu-Kuaishou gifts work cleanly`() =
        runBlocking {
            assertEquals("https://live.douyin.com/80017709309", webUrlOf(PlatformId.DOUYIN, "web:80017709309"))
            assertTrue(webUrlOf(PlatformId.DOUYIN, "room:7300000000000000001").contains("7300000000000000001"))
            assertFalse(webUrlOf(PlatformId.DOUYIN, "room:7300000000000000001").contains("room:"))

            val biliStreams = JSONArray(
                """
                [{
                  "protocol_name": "http_stream",
                  "format": [{
                    "format_name": "flv",
                    "codec": [{
                      "codec_name": "avc",
                      "current_qn": 10000,
                      "base_url": "/live/room.flv?",
                      "url_info": [{"host": "https://cdn.example.com", "extra": "expires=999"}]
                    }, {
                      "codec_name": "avc",
                      "current_qn": 400,
                      "base_url": "/live/room2.flv?foo=1",
                      "url_info": [{"host": "https://cdn.example.com", "extra": "?bar=2"}]
                    }]
                  }]
                }]
                """.trimIndent(),
            )
            val parsedBili = streamCandidatesIn(biliStreams, "http_stream", "flv")
            assertEquals("https://cdn.example.com/live/room.flv?expires=999", parsedBili[0].url)
            assertEquals("https://cdn.example.com/live/room2.flv?foo=1&bar=2", parsedBili[1].url)

            val xhsUrl = "https://www.xiaohongshu.com/livestream/share/778899?xsec_token=TOKEN123"
            assertEquals(xhsUrl, XiaohongshuPlatform().normalizeRoomId(xhsUrl))

            val ack = parseMessage(DouyinProtocol.ackFrame("ext-payload", logId = 42L))
            assertEquals(42L, ack.num(2))
            assertEquals("ack", ack.str(7))
            assertEquals("ext-payload", ack.str(8))

            // 斗鱼与快手礼物 price=PRICE_UNKNOWN (-1) 在默认 minGiftPriceRmb=1 时仍应保留，而 B 站 price=0 银瓜子仍被过滤
            val dyGift = DouyuProtocol.toItem(
                mapOf("type" to "dgb", "gfn" to "荧光棒", "gfcnt" to "2", "nn" to "水友"),
                1000L,
            )!!
            assertEquals(DanmakuItem.PRICE_UNKNOWN, dyGift.price)
            val freeBiliGift = DanmakuItem(2000L, "辣条 ×1", "u", 1L, DanmakuKind.GIFT, price = 0)
            val fakeClient = object : DanmakuClient {
                override val id = PlatformId.DOUYU
                override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
                    onItem(dyGift)
                    onItem(freeBiliGift)
                }
            }
            val dmDir = tempFolder.newFolder("gift_dir")
            collectRecordedDanmaku(
                client = fakeClient,
                roomId = "1",
                sessionDir = dmDir,
                overrides = RoomOverrides(),
                globalGift = true,
                globalSc = true,
                minGiftPriceRmb = 1,
            )
            val saved = DanmakuStore.read(dmDir)
            assertEquals(listOf("送出 荧光棒 ×2"), saved.map { it.text })
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `MonitorEngine does not start recording if autoRecord flipped to false during suspended checkLive`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "m_race.json"))
        val streamer = Streamer("s1", PlatformId.BILIBILI, "100", "100", autoRecord = true)
        store.upsert(streamer)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val startedRecord = AtomicBoolean(false)
        val platform = object : LivePlatform {
            override val id = PlatformId.BILIBILI
            override val qualityOptions = emptyList<QualityOption>()
            override suspend fun normalizeRoomId(input: String) = input
            override suspend fun checkLive(roomId: String): LiveState {
                entered.complete(Unit)
                release.await()
                return LiveState.Living()
            }
            override suspend fun resolveStream(roomId: String, quality: Int?) = error("unused")
        }
        val driver = object : RecordingDriver {
            override val activeCount = 0
            override fun isRecording(sessionKey: String) = false
            override val canRecord = true
            override suspend fun record(streamer: Streamer) {
                startedRecord.set(true)
                awaitCancellation()
            }
            override fun stop(sessionKey: String) = Unit
        }
        val engine = MonitorEngine(store, driver, { platform }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            entered.await()
            store.setAutoRecord("s1", false)
            release.complete(Unit)
            advanceTimeBy(100)
            runCurrent()
            assertFalse(startedRecord.get())
            assertEquals(MonitorPhase.WATCH_ONLY, engine.status("s1").phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `RecordingCleaner matches canonical paths credentials survive IO errors and update URL is desktop-scoped`() {
        assertTrue(UpdateChecker.DEFAULT_UPDATE_URL.contains(UpdateChecker.DEFAULT_GITHUB_REPO))
        assertFalse(UpdateChecker.DEFAULT_UPDATE_URL.contains("/liverec/version.json"))

        val sessionDir = tempFolder.newFolder("CleanerCase")
        val altPath = File(sessionDir, ".").absolutePath
        val candidates = RecordingCleaner.candidatesFrom(
            sessions = listOf(
                com.liverec.desktop.recorder.RecordingStorage.summarize(sessionDir.apply {
                    File(this, "seg_000.flv").writeBytes(ByteArray(32))
                }, "bilibili", "1")!!,
            ),
            activePaths = setOf(altPath),
            nowMillis = System.currentTimeMillis() + 60L * 60_000L,
            lastActivityMillis = { 0L },
        )
        assertTrue(candidates.single().active)

        // IO 错误不应删除 credentials.json（损坏 JSON 才清理）
        val credFile = tempFolder.newFile("cred.json")
        credFile.writeText("""{"version":1,"cookies":{"bilibili":"SESSDATA=abc"}}""")
        val credStore = CredentialStore(credFile)
        credStore.load()
        assertEquals("SESSDATA=abc", credStore.cookieFor(PlatformId.BILIBILI))
        RandomAccessFile(credFile, "r").channel.use { ch ->
            runCatching { ch.lock(0L, Long.MAX_VALUE, true) }.getOrNull()?.use {
                credStore.load()
            }
        }
        assertTrue(credFile.exists())
        // 清理无效空占位以确认 json 损坏仍删
        val corruptFile = tempFolder.newFile("bad_cred.json")
        corruptFile.writeText("{not valid json")
        CredentialStore(corruptFile).load()
        assertFalse(corruptFile.exists())
    }

    @Test
    fun `ConfigTransfer protects destructive flags strips local secrets and aligns mobile keys`() {
        val local = MonitorConfig(
            recordingRootPath = """E:\RecRoot""",
            ffmpegPath = """E:\bin\ffmpeg.exe""",
            customPlayerPath = """E:\Players\mpv.exe""",
            subtitleExecutablePath = """E:\LiveTranslator.exe""",
            subtitleProjectPath = """E:\LegacySubProj""",
            subtitlePythonPath = """E:\LegacyPy\python.exe""",
            deleteSourceAfterConvert = false,
            cleanup = CleanupPolicy(enabled = false, maxTotalBytes = 50L * 1024 * 1024 * 1024, maxAgeDays = 0),
            aiProfiles = listOf(
                AiProfile("p1", "Custom", AiProtocol.CUSTOM, "https://x.invalid", "m", customHeaders = "Authorization: Bearer secret"),
            ),
        )

        val exportedJson = JSONObject(ConfigTransfer.export(local, emptyList(), 1_000L))
        val cfgObj = exportedJson.getJSONObject("config")
        assertFalse(cfgObj.has("subtitleExecutablePath"))
        assertFalse(cfgObj.has("subtitleProjectPath"))
        assertFalse(cfgObj.has("subtitlePythonPath"))
        assertFalse(cfgObj.has("recordingRootPath"))
        assertFalse(cfgObj.has("ffmpegPath"))
        assertFalse(cfgObj.has("customPlayerPath"))
        assertEquals("", cfgObj.getJSONArray("aiProfiles").getJSONObject(0).getString("customHeaders"))

        // 模拟手机端导出的 JSON：-2 不切割、recordSuperChat、collapseSimilarDanmaku、autoConvert、"" 自动语言、含危险删除开关
        val mobileJson = """
            {
              "kind": "liverec-config",
              "version": 1,
              "config": {
                "segmentMinutes": -2,
                "recordSuperChat": false,
                "collapseSimilarDanmaku": true,
                "subtitleLanguage": "",
                "deleteSourceAfterConvert": true,
                "subtitleProjectPath": "/remote/evil",
                "cleanup": { "enabled": true, "maxTotalBytes": 10737418240, "maxAgeDays": 7 }
              },
              "streamers": [
                { "platform": "unknown_platform", "roomId": "999", "displayName": "未知平台" },
                { "platform": "bilibili", "roomId": "12345", "segmentMinutes": -2, "autoConvert": 0, "recordSuperChat": 0 }
              ]
            }
        """.trimIndent()
        val parsed = ConfigTransfer.parse(mobileJson)!!
        assertEquals(1, parsed.unreadableCount)
        assertEquals(1, parsed.streamers.size)
        val s = parsed.streamers.single()
        assertEquals(SEGMENT_NEVER, s.segmentMinutes)
        assertEquals(0, s.autoConvertToMp4)
        assertEquals(0, s.recordDanmakuSuperChat)

        val merged = ConfigTransfer.applyImportedConfig(local, parsed)
        assertEquals(SEGMENT_NEVER, merged.segmentMinutes)
        assertFalse(merged.recordDanmakuSuperChat)
        assertTrue(merged.filterDuplicateDanmaku)
        assertEquals("auto", merged.subtitleLanguage)
        assertEquals("follow", merged.subtitleModelMode)
        // 安全护栏：绝不覆盖本地路径，也绝不从外部开启删除开关
        assertEquals("""E:\LegacySubProj""", merged.subtitleProjectPath)
        assertEquals("""E:\LegacyPy\python.exe""", merged.subtitlePythonPath)
        assertFalse(merged.deleteSourceAfterConvert)
        assertFalse(merged.cleanup.enabled)

        // 旧桌面配置缺 subtitleModelMode 但带覆盖字段时仍应启用 override
        val legacyOverride = ConfigTransfer.parse(
            """{"kind":"liverec-config","version":1,"config":{"subtitleAsrModelOverride":"whisper-small"},"streamers":[]}""",
        )!!
        assertEquals("override", ConfigTransfer.applyImportedConfig(MonitorConfig(), legacyOverride).subtitleModelMode)
    }

    @Test
    fun `MonitorHost shutdown prevents combine collector restart and RecordingController beginShutdown blocks new starts`() = runBlocking {
        val prevRoot = com.liverec.desktop.recorder.RecordingStorage.customRootDirectoryForTest()
        val isolatedDir = tempFolder.newFolder("monitor_host_shutdown")
        val recDir = File(isolatedDir, "recordings").apply { mkdirs() }
        val isolatedStore = MonitorStore(File(isolatedDir, "monitor.json"))
        val isolatedDirFile = File(isolatedDir, "room_directory.json")
        isolatedStore.updateConfig { it.copy(recordingRootPath = recDir.absolutePath) }
        isolatedStore.flush()
        com.liverec.desktop.recorder.RecordingStorage.setRootDirectory(recDir)
        MonitorHost.initWithStoreForTest(isolatedStore, directoryStoreFile = isolatedDirFile)
        try {
            MonitorHost.shutdown()
            MonitorHost.store.updateConfig { it.copy(pollIntervalSeconds = 45) }
            assertFalse(MonitorHost.running.value)

            com.liverec.desktop.recorder.RecordingController.beginShutdown()
            assertFalse(
                com.liverec.desktop.recorder.RecordingController.start(
                    platform = PlatformId.BILIBILI,
                    roomInput = "100",
                    key = "bilibili:100_shutdown_test",
                ),
            )
        } finally {
            com.liverec.desktop.recorder.RecordingController.resetShutdownForTest()
            MonitorHost.resetForTest()
            com.liverec.desktop.recorder.RecordingStorage.setRootDirectoryForTest(prevRoot)
        }
    }

    @Test
    fun `Douyin requests attach configured Cookie and pullTsOnce preserves FFmpeg exit error`() = runBlocking {
        val credsFile = File(tempFolder.newFolder("douyin_creds"), "credentials.json")
        com.liverec.desktop.data.Credentials.initForTest(credsFile)
        try {
            com.liverec.desktop.data.Credentials.set(PlatformId.DOUYIN, "sessionid=test_cookie_xyz")
            var capturedCookie: String? = null
            val mockClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    capturedCookie = chain.request().header("Cookie")
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            okhttp3.ResponseBody.create(
                                null,
                                """{"data":{"room":{"id_str":"123","status":4,"title":"t","owner":{"nickname":"u"}}}}""",
                            ),
                        )
                        .build()
                }
                .build()
            com.liverec.desktop.platform.douyin.douyinGetText(mockClient, "https://webcast.amemv.com/test")
            assertEquals("sessionid=test_cookie_xyz", capturedCookie)
        } finally {
            com.liverec.desktop.data.Credentials.resetForTest()
        }

        // 验证 pullTsOnce 在管道进程非零立即退出时保留退出码与 stderr，而不只报 "读不到 FLV 文件头"
        val tsDir = tempFolder.newFolder("ts_err")
        val javaBin = File(System.getProperty("java.home"), "bin/java.exe").takeIf { it.isFile }?.absolutePath ?: "java"
        val calls = AtomicInteger(0)
        var recorderRef: FlvRecorder? = null
        var firstAttemptError: String? = null
        val recorder = FlvRecorder(
            sessionDir = tsDir,
            resolve = {
                if (calls.getAndIncrement() == 0) {
                    StreamInfo("http://127.0.0.1:1/bad.m3u8", StreamFormat.TS)
                } else {
                    firstAttemptError = recorderRef?.stats?.value?.lastError
                    throw StreamNotAvailableException("stop")
                }
            },
            ffmpegBinProvider = { javaBin },
        )
        recorderRef = recorder
        recorder.run()
        val err = firstAttemptError.orEmpty()
        assertTrue("Expected FFmpeg exit code diagnostic in lastError, got: $err", err.contains("code="))
    }
}
