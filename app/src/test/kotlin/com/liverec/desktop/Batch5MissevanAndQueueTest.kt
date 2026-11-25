package com.liverec.desktop

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.missevan.MissevanPlatform
import com.liverec.desktop.platform.missevan.MissevanRoom
import com.liverec.desktop.platform.missevan.extractMissevanRoomId
import com.liverec.desktop.platform.missevan.normalizeMissevanRoomId
import com.liverec.desktop.platform.missevan.parseMissevanRoom
import com.liverec.desktop.platform.webUrlOf
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.ui.PLATFORM_TAB_ORDER
import com.liverec.desktop.ui.screens.ConversionUiState
import com.liverec.desktop.ui.screens.UnifiedTaskKind
import com.liverec.desktop.ui.screens.activeBackgroundTaskCount
import com.liverec.desktop.ui.screens.mapExtraUnifiedTasks
import com.liverec.desktop.ui.screens.unifiedTaskSummary
import com.liverec.desktop.ui.theme.PlatformBrand
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Batch5MissevanAndQueueTest {

    @Test
    fun `extractMissevanRoomId handles bare IDs URLs and share copy while rejecting invalid input`() {
        assertEquals("363869647", extractMissevanRoomId("363869647"))
        assertEquals("363869647", normalizeMissevanRoomId("https://fm.missevan.com/live/363869647"))
        assertEquals("123456", extractMissevanRoomId("来猫耳听广播 https://m.missevan.com/live/123456?from=share 快来"))
        assertNull(extractMissevanRoomId("12"))
        assertNull(extractMissevanRoomId("https://live.bilibili.com/12345"))
        assertNull(extractMissevanRoomId("   "))
    }

    @Test
    fun `parseMissevanRoom decodes living offline preserving metadata unavailable and unrecognized states`() {
        val livingJson = """
            {
              "code": 0,
              "info": {
                "room": {
                  "room_id": 363869647,
                  "name": "深夜电台",
                  "status": {"open": 1, "open_time": 1700000123000},
                  "channel": {
                    "flv_pull_url": "https://cdn.example.com/live.flv",
                    "hls_pull_url": "https://cdn.example.com/live.m3u8"
                  }
                },
                "creator": {"username": "猫耳主播A", "iconurl": "https://cdn.example.com/avatar.jpg"}
              }
            }
        """.trimIndent()
        val living = parseMissevanRoom(livingJson) as MissevanRoom.Living
        assertEquals("363869647", living.roomId)
        assertEquals("深夜电台", living.title)
        assertEquals("猫耳主播A", living.authorName)
        assertEquals("https://cdn.example.com/avatar.jpg", living.avatarUrl)
        assertEquals("https://cdn.example.com/live.flv", living.flvUrl)
        assertEquals("https://cdn.example.com/live.m3u8", living.hlsUrl)
        assertEquals(1700000123000L, living.liveStartAtMillis)

        val offlineJson = """
            {
              "code": 0,
              "info": {
                "room": {"room_id": 363869647, "name": "睡前故事", "status": {"open": 0}, "channel": {}},
                "creator": {"username": "主播B", "iconurl": "https://cdn.example.com/b.jpg"}
              }
            }
        """.trimIndent()
        val offline = parseMissevanRoom(offlineJson) as MissevanRoom.Offline
        assertEquals("363869647", offline.roomId)
        assertEquals("睡前故事", offline.title)
        assertEquals("主播B", offline.authorName)

        assertTrue(parseMissevanRoom("""{"code": 1001, "info": "房间已封禁"}""") is MissevanRoom.Unavailable)
        assertTrue(parseMissevanRoom("not-json") is MissevanRoom.Unrecognized)
    }

    @Test
    fun `MissevanPlatform sends anti-403 headers checks live state and prefers FLV over HLS`() = runBlocking {
        var nextStatus = 200
        var nextBody = ""
        val seenHeaders = mutableListOf<Pair<String?, String?>>()

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenHeaders += req.header("Referer") to req.header("User-Agent")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(nextStatus)
                    .message("OK")
                    .body(nextBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val platform = MissevanPlatform(mockClient)
        nextBody = """
            {
              "code": 0,
              "info": {
                "room": {
                  "room_id": 8888,
                  "name": "杂谈台",
                  "status": {"open": 1, "open_time": 1700001111000},
                  "channel": {"flv_pull_url": "https://cdn.example.com/a.flv", "hls_pull_url": "https://cdn.example.com/a.m3u8"}
                },
                "creator": {"username": "声优X", "iconurl": "https://cdn.example.com/x.png"}
              }
            }
        """.trimIndent()

        assertEquals(LiveState.Living(1700001111000L), platform.checkLive("8888"))
        val flvStream = platform.resolveStream("8888")
        assertEquals(StreamFormat.FLV, flvStream.format)
        assertEquals("https://cdn.example.com/a.flv", flvStream.url)
        assertEquals("https://fm.missevan.com/", flvStream.headers["Referer"])
        assertTrue(!flvStream.headers["User-Agent"].isNullOrBlank())
        assertEquals("杂谈台", flvStream.roomTitle)
        assertEquals("声优X", flvStream.anchorName)

        // Fallback to HLS when FLV is absent
        nextBody = """
            {
              "code": 0,
              "info": {
                "room": {
                  "room_id": 8888,
                  "name": "HLS Only",
                  "status": {"open": 1},
                  "channel": {"flv_pull_url": "", "hls_pull_url": "https://cdn.example.com/only.m3u8"}
                },
                "creator": {"username": "声优Y"}
              }
            }
        """.trimIndent()
        val hlsStream = platform.resolveStream("8888")
        assertEquals(StreamFormat.TS, hlsStream.format)
        assertEquals("https://cdn.example.com/only.m3u8", hlsStream.url)

        // Offline roomInfo still surfaces author and title
        nextBody = """
            {
              "code": 0,
              "info": {
                "room": {"room_id": 8888, "name": "离线标题", "status": {"open": 0}},
                "creator": {"username": "离线主播"}
              }
            }
        """.trimIndent()
        assertEquals(LiveState.Offline, platform.checkLive("8888"))
        val info = platform.roomInfo("8888")
        assertNotNull(info)
        assertEquals("离线主播", info!!.anchorName)

        // HTTP 404 -> Unavailable
        nextStatus = 404
        assertTrue(platform.checkLive("8888") is LiveState.Unavailable)
        assertTrue(seenHeaders.all { (ref, ua) -> ref == "https://fm.missevan.com/" && !ua.isNullOrBlank() })
    }

    @Test
    fun `MISSEVAN platform wiring and ConfigTransfer roundtrip work end to end`() {
        assertEquals(PlatformId.MISSEVAN, PlatformId.fromKey("missevan"))
        assertEquals("猫耳FM", PlatformId.MISSEVAN.displayName)
        assertTrue(PlatformId.MISSEVAN in Platforms.available)
        assertEquals(PlatformId.MISSEVAN, Platforms.get(PlatformId.MISSEVAN).id)
        assertEquals("https://fm.missevan.com/live/363869647", webUrlOf(PlatformId.MISSEVAN, "363869647"))
        assertEquals(PlatformBrand.Missevan, PlatformBrand.colorOf(PlatformId.MISSEVAN))
        assertTrue(PlatformId.MISSEVAN in PLATFORM_TAB_ORDER)

        val streamer = Streamer(
            id = "missevan:363869647",
            platform = PlatformId.MISSEVAN,
            roomInput = "https://fm.missevan.com/live/363869647",
            roomId = "363869647",
            displayName = "猫耳声优",
        )
        val decoded = ConfigCodec.decodeStreamers(ConfigCodec.encodeStreamers(listOf(streamer))).single()
        assertEquals(PlatformId.MISSEVAN, decoded.platform)
        assertEquals("363869647", decoded.roomId)

        val exported = ConfigTransfer.export(MonitorConfig(), listOf(streamer), 100L)
        val parsed = ConfigTransfer.parse(exported)!!
        assertEquals(PlatformId.MISSEVAN, parsed.streamers.single().platform)
    }

    @Test
    fun `UnifiedTaskQueue aggregates active tasks and sorts active export and subtitle items first`() {
        val converts = listOf(
            ConvertTask("c1", File("s1"), ConvertMode.TRANSMUX, "run", ConvertPhase.RUNNING),
            ConvertTask("c2", File("s2"), ConvertMode.MKV_SUBTITLE, "queue", ConvertPhase.QUEUED),
            ConvertTask("c3", File("s3"), ConvertMode.BURN_DANMAKU, "done", ConvertPhase.COMPLETED),
        )
        val exports = listOf(
            ExportJob("e1", "p1", "高光成片1", ExportPhase.COMPLETED, 1f, "已完成", File("out1.mp4")),
            ExportJob("e2", "p2", "高光成片2", ExportPhase.RUNNING, 0.45f, "正在编码"),
        )
        val subtitles = mapOf(
            "E:/rec/session1" to SubtitleTaskState("排队中", 0f, "seg_000.flv", busy = true),
            "E:/export/clip.mp4" to SubtitleTaskState("完成", 1f, "", count = 18, busy = false),
            "E:/rec/session2" to SubtitleTaskState("失败", 0f, "超时", busy = false),
        )

        val summary = unifiedTaskSummary(converts, exports, subtitles)
        assertEquals(8, summary.total)
        assertEquals(2, summary.convertActive)
        assertEquals(1, summary.exportActive)
        assertEquals(1, summary.subtitleActive)
        assertEquals(4, summary.active)
        assertEquals(4, activeBackgroundTaskCount(converts, exports, subtitles))

        val mapped = mapExtraUnifiedTasks(exports, subtitles)
        assertEquals(5, mapped.size)
        // First items must be the active ones (Running then Queued)
        assertEquals(ConversionUiState.Running, mapped[0].state)
        assertEquals(UnifiedTaskKind.EXPORT, mapped[0].kind)
        assertTrue(mapped[0].canCancel)
        assertFalse(mapped[0].canDismiss)

        assertEquals(ConversionUiState.Queued, mapped[1].state)
        assertEquals(UnifiedTaskKind.SUBTITLE, mapped[1].kind)
        assertTrue(mapped[1].canCancel)

        // Finished export can be dismissed; failed/completed subtitle mapped accurately
        val doneExport = mapped.first { it.id == "e1" }
        assertEquals(ConversionUiState.Completed, doneExport.state)
        assertTrue(doneExport.canDismiss)
        assertFalse(doneExport.canCancel)
        assertEquals(ConversionUiState.Failed, mapped.first { it.id == "E:/rec/session2" }.state)
    }
}
