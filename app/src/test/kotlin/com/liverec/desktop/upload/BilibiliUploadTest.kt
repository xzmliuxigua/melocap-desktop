package com.liverec.desktop.upload

import com.liverec.desktop.data.BilibiliUploadConfig
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.bilibili.bilibiliCookieFromSetCookie
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.screens.ConversionUiState
import com.liverec.desktop.ui.screens.UnifiedTaskKind
import com.liverec.desktop.ui.screens.activeBackgroundTaskCount
import com.liverec.desktop.ui.screens.mapExtraUnifiedTasks
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BilibiliUploadTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("melocap-bili-upload-test").toFile()
        BilibiliUploadController.resetForTest()
    }

    @After
    fun tearDown() {
        BilibiliUploadController.resetForTest()
        tempDir.deleteRecursively()
    }

    private fun mockClient(handler: (Request, ByteArray) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val bytes = req.body?.let { body ->
                    val buf = Buffer()
                    body.writeTo(buf)
                    buf.readByteArray()
                } ?: ByteArray(0)
                handler(req, bytes)
            })
            .build()

    private fun jsonResponse(request: Request, body: JSONObject, code: Int = 200): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toString().toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()

    @Test
    fun `bilibiliCookieFromSetCookie retains SESSDATA, bili_jct and DedeUserID for upload auth`() {
        val setCookies = listOf(
            "SESSDATA=abc%2C123; Domain=.bilibili.com; Path=/; HttpOnly",
            "bili_jct=csrf_token_999; Domain=.bilibili.com; Path=/",
            "DedeUserID=424242; Domain=.bilibili.com; Path=/",
            "DedeUserID__ckMd5=deadbeef; Domain=.bilibili.com; Path=/",
            "sid=sidval; Domain=.bilibili.com; Path=/",
            "ignored_key=foo; Path=/",
        )
        val merged = bilibiliCookieFromSetCookie(setCookies)
        assertNotNull(merged)
        val auth = BilibiliUploader.extractUploadAuth(merged)
        assertNotNull(auth)
        assertEquals("csrf_token_999", auth!!.csrf)
        assertEquals("424242", auth.dedeUserId)
        assertTrue(auth.cookie.contains("SESSDATA=abc%2C123"))
        assertTrue(auth.cookie.contains("bili_jct=csrf_token_999"))
        assertFalse(auth.cookie.contains("ignored_key="))

        // Only SESSDATA without bili_jct must not pass upload auth
        assertNull(BilibiliUploader.extractUploadAuth("SESSDATA=only_sessdata"))
    }

    @Test
    fun `renderTemplate and sanitizeTags normalize placeholders and tag limits`() {
        val rendered = BilibiliUploader.renderTemplate(
            template = "【{主播}】{标题} {日期} ({平台} {房间号})",
            anchorName = "测试主播",
            roomId = "21452505",
            title = "排位冲分",
            platformName = "B站",
            atMillis = 1_700_000_000_000L,
        )
        assertTrue(rendered.startsWith("【测试主播】排位冲分 "))
        assertTrue(rendered.endsWith("(B站 21452505)"))

        assertEquals(
            "直播录像,录播,测试",
            BilibiliUploader.sanitizeTags("直播录像， 录播, 直播录像、测试"),
        )
        assertEquals("直播录像,录播", BilibiliUploader.sanitizeTags("   "))
    }

    @Test
    fun `uploadAndSubmit executes full UPOS multipart flow with chunk retry, cover upload and archive submit`() = runTest {
        val videoFile = File(tempDir, "session.mp4")
        val payloadBytes = ByteArray(300 * 1024) { i -> (i % 251).toByte() }
        videoFile.writeBytes(payloadBytes)

        val coverFile = File(tempDir, "cover.jpg")
        coverFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))

        val chunk2Attempts = AtomicInteger(0)
        val completeAttempts = AtomicInteger(0)
        var capturedInitProfile: String? = null
        var capturedInitFileSize: String? = null
        var capturedInitPartSize: String? = null
        var capturedInitBizId: String? = null
        val stages = mutableListOf<String>()
        var capturedUpcdn: String? = null
        var capturedSubmitJson: JSONObject? = null
        var capturedSubmitCsrfQuery: String? = null
        val uploadedChunkBytes = mutableMapOf<Int, Int>()

        val client = mockClient { req, bytes ->
            val path = req.url.encodedPath
            when {
                path.endsWith("/preupload") -> {
                    stages += "preupload"
                    capturedUpcdn = req.url.queryParameter("upcdn")
                    jsonResponse(
                        req,
                        JSONObject()
                            .put("OK", 1)
                            .put("endpoint", "//upos-sz-upcdnbda2.bilivideo.com")
                            .put("upos_uri", "upos://ugcfx2lf/n261226a23abc.mp4")
                            .put("auth", "upos_auth_secret")
                            .put("biz_id", 778899L)
                            .put("chunk_size", 262_144),
                    )
                }
                req.url.host == "upos-sz-upcdnbda2.bilivideo.com" && req.url.queryParameter("uploads") != null -> {
                    stages += "init"
                    assertEquals("upos_auth_secret", req.header("X-Upos-Auth"))
                    capturedInitProfile = req.url.queryParameter("profile")
                    capturedInitFileSize = req.url.queryParameter("filesize")
                    capturedInitPartSize = req.url.queryParameter("partsize")
                    capturedInitBizId = req.url.queryParameter("biz_id")
                    jsonResponse(req, JSONObject().put("OK", 1).put("upload_id", "uid_12345"))
                }
                req.url.host == "upos-sz-upcdnbda2.bilivideo.com" && req.method == "PUT" -> {
                    val partNum = req.url.queryParameter("partNumber")!!.toInt()
                    stages += "put#$partNum"
                    if (partNum == 2 && chunk2Attempts.incrementAndGet() == 1) {
                        return@mockClient jsonResponse(req, JSONObject().put("error", "temporary"), code = 502)
                    }
                    uploadedChunkBytes[partNum] = bytes.size
                    jsonResponse(req, JSONObject().put("OK", 1))
                }
                req.url.host == "upos-sz-upcdnbda2.bilivideo.com" && req.url.queryParameter("biz_id") == "778899" -> {
                    stages += "complete"
                    if (completeAttempts.incrementAndGet() == 1) {
                        return@mockClient jsonResponse(req, JSONObject().put("error", "merge busy"), code = 502)
                    }
                    val bodyJson = JSONObject(String(bytes, Charsets.UTF_8))
                    assertEquals(2, bodyJson.getJSONArray("parts").length())
                    jsonResponse(req, JSONObject().put("OK", 1))
                }
                path.endsWith("/x/vu/web/cover/up") -> {
                    stages += "cover"
                    val formText = String(bytes, Charsets.UTF_8)
                    assertTrue(formText.contains("csrf=csrf_token_999"))
                    jsonResponse(
                        req,
                        JSONObject().put("code", 0).put("data", JSONObject().put("url", "https://i0.hdslb.com/cover.jpg")),
                    )
                }
                path.endsWith("/x/vu/web/add/v3") -> {
                    stages += "submit"
                    capturedSubmitCsrfQuery = req.url.queryParameter("csrf")
                    capturedSubmitJson = JSONObject(String(bytes, Charsets.UTF_8))
                    jsonResponse(
                        req,
                        JSONObject()
                            .put("code", 0)
                            .put("data", JSONObject().put("bvid", "BV1xx411c7mD").put("aid", 11223344L)),
                    )
                }
                else -> error("Unexpected request: ${req.method} ${req.url}")
            }
        }

        val uploader = BilibiliUploader(
            client = client,
            chunkRetryBaseDelayMillis = 1L,
        )
        val progressEvents = mutableListOf<UploadProgressSnapshot>()
        val result = uploader.uploadAndSubmit(
            files = listOf(videoFile),
            metadata = BilibiliUploadMetadata(
                title = "【测试主播】直播回放",
                copyright = BilibiliUploadMetadata.COPYRIGHT_REPRINT,
                source = "B站 21452505",
                tid = 171,
                tags = "直播录像,录播",
                desc = "自动录播投稿",
                coverFile = coverFile,
                line = "bda2",
            ),
            rawCookie = "SESSDATA=sess123; bili_jct=csrf_token_999; DedeUserID=42",
            onProgress = { progressEvents += it },
        )

        assertEquals("BV1xx411c7mD", result.bvid)
        assertEquals(11223344L, result.aid)
        assertEquals("bda2", capturedUpcdn)
        assertEquals("ugcupos/bup", capturedInitProfile)
        assertEquals(payloadBytes.size.toString(), capturedInitFileSize)
        assertEquals("262144", capturedInitPartSize)
        assertEquals("778899", capturedInitBizId)
        assertEquals(2, chunk2Attempts.get())
        assertEquals(2, completeAttempts.get())
        assertEquals(262_144, uploadedChunkBytes[1])
        assertEquals(300 * 1024 - 262_144, uploadedChunkBytes[2])
        assertEquals(listOf("preupload", "init", "put#1", "put#2", "put#2", "complete", "complete", "cover", "submit"), stages)
        assertEquals("csrf_token_999", capturedSubmitCsrfQuery)
        assertNotNull(capturedSubmitJson)
        assertEquals("https://i0.hdslb.com/cover.jpg", capturedSubmitJson!!.getString("cover"))
        assertEquals("n261226a23abc", capturedSubmitJson!!.getJSONArray("videos").getJSONObject(0).getString("filename"))
        assertTrue(progressEvents.any { it.uploadedBytes == payloadBytes.size.toLong() })
    }

    @Test
    fun `controller holds UPLOAD lease during upload, exposes UnifiedTaskQueue metadata, and supports retry`() = runBlocking {
        val sessionDir = File(tempDir, "session_01").apply { mkdirs() }
        val videoFile = File(sessionDir, "session.mp4").apply { writeBytes(ByteArray(4096) { 1 }) }

        val startedLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val attempt = AtomicInteger(0)

        val client = mockClient { req, _ ->
            if (req.url.encodedPath.endsWith("/preupload")) {
                if (attempt.incrementAndGet() == 1) {
                    startedLatch.countDown()
                    releaseLatch.await(5, TimeUnit.SECONDS)
                    return@mockClient jsonResponse(req, JSONObject().put("OK", 0).put("message", "simulated failure"))
                }
                return@mockClient jsonResponse(
                    req,
                    JSONObject()
                        .put("OK", 1)
                        .put("endpoint", "https://upos.example.com")
                        .put("upos_uri", "upos://bucket/video_ok.mp4")
                        .put("auth", "tok")
                        .put("biz_id", 100L)
                        .put("chunk_size", 262_144),
                )
            }
            when {
                req.url.host == "upos.example.com" && req.url.queryParameter("uploads") != null ->
                    jsonResponse(req, JSONObject().put("OK", 1).put("upload_id", "u1"))
                req.url.host == "upos.example.com" && req.method == "PUT" ->
                    jsonResponse(req, JSONObject().put("OK", 1))
                req.url.host == "upos.example.com" ->
                    jsonResponse(req, JSONObject().put("OK", 1))
                req.url.encodedPath.endsWith("/x/vu/web/add/v3") ->
                    jsonResponse(
                        req,
                        JSONObject().put("code", 0).put("data", JSONObject().put("bvid", "BV1Retried99").put("aid", 99L)),
                    )
                else -> error("Unexpected ${req.url}")
            }
        }

        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L) }

        val taskId = BilibiliUploadController.enqueue(
            label = "测试录播",
            files = listOf(videoFile),
            sessionDir = sessionDir,
            metadata = BilibiliUploadMetadata(title = "测试录播"),
        )
        assertTrue(startedLatch.await(5, TimeUnit.SECONDS))

        // While uploading: EXCLUSIVE delete lease must be blocked and isSessionBusy must be true
        assertTrue(BilibiliUploadController.isSessionBusy(sessionDir))
        assertNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(sessionDir)))
        assertEquals(
            1,
            activeBackgroundTaskCount(emptyList(), emptyList(), emptyMap(), BilibiliUploadController.tasks.value),
        )

        releaseLatch.countDown()
        var failedTask: UploadTask? = null
        repeat(100) {
            val t = BilibiliUploadController.tasks.value.firstOrNull { it.id == taskId }
            if (t?.phase == UploadPhase.FAILED) {
                failedTask = t
                return@repeat
            }
            delay(25)
        }
        assertNotNull(failedTask)
        assertFalse(BilibiliUploadController.isSessionBusy(sessionDir))

        // Lease released after failure
        val exclusiveAfterFail = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(sessionDir))
        assertNotNull(exclusiveAfterFail)
        exclusiveAfterFail!!.close()

        val failedUnified = mapExtraUnifiedTasks(
            exportJobs = emptyList(),
            subtitleJobs = emptyMap(),
            language = AppLanguage.ZH_CN,
            uploadTasks = BilibiliUploadController.tasks.value,
        )
        assertEquals(1, failedUnified.size)
        assertEquals(UnifiedTaskKind.UPLOAD, failedUnified[0].kind)
        assertEquals(ConversionUiState.Failed, failedUnified[0].state)
        assertTrue(failedUnified[0].canRetry)

        // Retry succeeds and exposes watch URL
        val retryId = BilibiliUploadController.retry(taskId)
        assertNotNull(retryId)
        var doneTask: UploadTask? = null
        repeat(100) {
            val t = BilibiliUploadController.tasks.value.firstOrNull { it.id == retryId }
            if (t?.phase == UploadPhase.COMPLETED) {
                doneTask = t
                return@repeat
            }
            delay(25)
        }
        assertNotNull(doneTask)
        assertEquals("BV1Retried99", doneTask!!.bvid)
        assertEquals("https://www.bilibili.com/video/BV1Retried99", doneTask!!.watchUrl)

        val doneUnified = mapExtraUnifiedTasks(
            exportJobs = emptyList(),
            subtitleJobs = emptyMap(),
            language = AppLanguage.ZH_CN,
            uploadTasks = BilibiliUploadController.tasks.value,
        )
        assertEquals("https://www.bilibili.com/video/BV1Retried99", doneUnified.single().externalUrl)
    }

    @Test
    fun `ConfigCodec persists BilibiliUploadConfig and ConfigTransfer guards auto-upload safety on import and export`() {
        val customUpload = BilibiliUploadConfig(
            autoUploadEnabled = true,
            minDurationSeconds = 120,
            copyright = BilibiliUploadMetadata.COPYRIGHT_ORIGINAL,
            tid = 21,
            tags = "日常,vlog",
            titleTemplate = "{主播名}-{日期}",
            sourceTemplate = "{平台} {房间号}",
            descTemplate = "回放说明",
            line = "qn",
            uploadCover = false,
        )
        val cfg = MonitorConfig(bilibiliUpload = customUpload)
        val streamer = Streamer(
            id = "s1",
            platform = PlatformId.BILIBILI,
            roomInput = "21452505",
            roomId = "21452505",
            displayName = "测试",
            autoUploadBilibili = 1,
        )

        // Local ConfigCodec round-trip keeps all fields intact
        val decodedCfg = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(cfg))
        assertEquals(customUpload, decodedCfg.bilibiliUpload)
        val decodedStreamer = ConfigCodec.decodeStreamers(ConfigCodec.encodeStreamers(listOf(streamer))).single()
        assertEquals(1, decodedStreamer.autoUploadBilibili)

        // Cross-device ConfigTransfer: exported streamer must strip per-streamer autoUploadBilibili
        val exportedJson = ConfigTransfer.export(cfg, listOf(streamer), 1_700_000_000_000L)
        val parsed = ConfigTransfer.parse(exportedJson)
        assertNotNull(parsed)
        assertEquals(INHERIT_SWITCH, parsed!!.streamers.single().autoUploadBilibili)

        // Importing a file with autoUploadEnabled=true must NEVER enable local autoUploadEnabled
        val localCfg = MonitorConfig(bilibiliUpload = BilibiliUploadConfig(autoUploadEnabled = false))
        val applied = ConfigTransfer.applyImportedConfig(localCfg, parsed)
        assertFalse(applied.bilibiliUpload.autoUploadEnabled)
        assertEquals(21, applied.bilibiliUpload.tid)
        assertEquals("qn", applied.bilibiliUpload.line)

        // Merging a manually crafted imported streamer with autoUploadBilibili=1 still resets to INHERIT_SWITCH
        val merged = ConfigTransfer.merge(emptyList(), listOf(streamer))
        assertEquals(INHERIT_SWITCH, merged.streamers.single().autoUploadBilibili)
    }

    @Test
    fun `pickUploadFilesForSession prefers mp4 over mkv and raw flv segments`() {
        val dir = File(tempDir, "session_pick").apply { mkdirs() }
        File(dir, "seg_0001.flv").writeBytes(ByteArray(128) { 1 })
        File(dir, "session.mkv").writeBytes(ByteArray(128) { 2 })
        File(dir, "session.mp4").writeBytes(ByteArray(128) { 3 })

        val picked = BilibiliUploadController.pickUploadFilesForSession(dir)
        assertEquals(listOf("session.mp4"), picked.map { it.name })

        File(dir, "session.danmaku.mp4").writeBytes(ByteArray(128) { 4 })
        assertEquals(listOf("session.danmaku.mp4"), BilibiliUploadController.pickUploadFilesForSession(dir).map { it.name })
    }

    @Test
    fun `canceling queued upload releases UPLOAD lease immediately and transitions to CANCELLED`() = runBlocking {
        val dir1 = File(tempDir, "s_hold").apply { mkdirs() }
        val file1 = File(dir1, "a.mp4").apply { writeBytes(ByteArray(1024) { 1 }) }
        val dir2 = File(tempDir, "s_cancel").apply { mkdirs() }
        val file2 = File(dir2, "b.mp4").apply { writeBytes(ByteArray(1024) { 2 }) }

        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = mockClient { req, _ ->
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            jsonResponse(req, JSONObject().put("OK", 0).put("message", "stop"))
        }
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L) }

        val id1 = BilibiliUploadController.enqueue("task1", listOf(file1), dir1, BilibiliUploadMetadata("task1"))
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val id2 = BilibiliUploadController.enqueue("task2", listOf(file2), dir2, BilibiliUploadMetadata("task2"))
        // Task 2 is queued behind semaphore; cancel it immediately
        BilibiliUploadController.cancel(id2)

        var cancelled = false
        repeat(80) {
            val t2 = BilibiliUploadController.tasks.value.firstOrNull { it.id == id2 }
            if (t2?.phase == UploadPhase.CANCELLED) {
                cancelled = true
                return@repeat
            }
            delay(20)
        }
        assertTrue(cancelled)
        assertFalse(BilibiliUploadController.isSessionBusy(dir2))
        val exclusive = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(dir2))
        assertNotNull(exclusive)
        exclusive!!.close()

        release.countDown()
        BilibiliUploadController.cancel(id1)
    }
}
