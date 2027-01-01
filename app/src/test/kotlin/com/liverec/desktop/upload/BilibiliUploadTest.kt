package com.liverec.desktop.upload

import com.liverec.desktop.data.BilibiliDualPublishMode
import com.liverec.desktop.data.BilibiliUploadConfig
import com.liverec.desktop.data.BilibiliUploadVersionMode
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.INHERIT_SWITCH
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.bilibili.bilibiliCookieFromSetCookie
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.screens.ConversionUiState
import com.liverec.desktop.ui.screens.UnifiedTaskKind
import com.liverec.desktop.ui.screens.activeBackgroundTaskCount
import com.liverec.desktop.ui.screens.mapExtraUnifiedTasks
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.SEPARATE_ARCHIVES,
            fallbackToCleanOnBurnFailure = false,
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
        assertEquals(BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST, applied.bilibiliUpload.versionMode)
        assertEquals(BilibiliDualPublishMode.SEPARATE_ARCHIVES, applied.bilibiliUpload.dualPublishMode)
        assertFalse(applied.bilibiliUpload.fallbackToCleanOnBurnFailure)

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

    @Test
    fun `uploadAndSubmit applies custom partTitles to add v3 videos payload`() = runTest {
        val dmFile = File(tempDir, "session.danmaku.mp4").apply { writeBytes(ByteArray(2048) { 1 }) }
        val cleanFile = File(tempDir, "session.mp4").apply { writeBytes(ByteArray(2048) { 2 }) }
        var capturedSubmitJson: JSONObject? = null
        var seq = 0
        val client = mockClient { req, bytes ->
            val path = req.url.encodedPath
            when {
                path.endsWith("/preupload") -> jsonResponse(
                    req,
                    JSONObject()
                        .put("OK", 1)
                        .put("endpoint", "https://upos.example.com")
                        .put("upos_uri", "upos://bucket/video_${++seq}.mp4")
                        .put("auth", "tok")
                        .put("biz_id", seq.toLong())
                        .put("chunk_size", 262_144),
                )
                req.url.host == "upos.example.com" && req.url.queryParameter("uploads") != null ->
                    jsonResponse(req, JSONObject().put("OK", 1).put("upload_id", "u_$seq"))
                req.url.host == "upos.example.com" ->
                    jsonResponse(req, JSONObject().put("OK", 1))
                path.endsWith("/x/vu/web/add/v3") -> {
                    capturedSubmitJson = JSONObject(String(bytes, Charsets.UTF_8))
                    jsonResponse(
                        req,
                        JSONObject().put("code", 0).put("data", JSONObject().put("bvid", "BV1Dual2P").put("aid", 77L)),
                    )
                }
                else -> error("Unexpected ${req.url}")
            }
        }
        val uploader = BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L)
        uploader.uploadAndSubmit(
            files = listOf(dmFile, cleanFile),
            metadata = BilibiliUploadMetadata(
                title = "双版回放",
                partTitles = listOf("弹幕版", "纯净版"),
            ),
            rawCookie = "SESSDATA=s; bili_jct=c; DedeUserID=1",
        )
        val videos = capturedSubmitJson!!.getJSONArray("videos")
        assertEquals(2, videos.length())
        assertEquals("弹幕版", videos.getJSONObject(0).getString("title"))
        assertEquals("纯净版", videos.getJSONObject(1).getString("title"))
    }

    @Test
    fun `buildSessionUploadArchives covers all version and publish modes with suffix truncation`() {
        val clean1 = File(tempDir, "seg_0001.mp4").apply { writeBytes(ByteArray(128) { 1 }) }
        val clean2 = File(tempDir, "seg_0002.mp4").apply { writeBytes(ByteArray(128) { 2 }) }
        val dm = File(tempDir, "session.danmaku.mp4").apply { writeBytes(ByteArray(128) { 3 }) }
        val baseMeta = BilibiliUploadMetadata(title = "超长标题".repeat(25))

        // Suffix truncation stays <= 80 chars and is idempotent
        val dmTitle = BilibiliUploadController.appendArchiveVersionSuffix(baseMeta.title, "弹幕版")
        assertTrue(dmTitle.length <= 80)
        assertTrue(dmTitle.endsWith("【弹幕版】"))
        assertEquals(dmTitle, BilibiliUploadController.appendArchiveVersionSuffix(dmTitle, "弹幕版"))

        // CLEAN_ONLY multi-segment
        val cleanOnly = BilibiliUploadController.buildSessionUploadArchives(
            listOf(clean1, clean2), dm, BilibiliUploadVersionMode.CLEAN_ONLY, BilibiliDualPublishMode.MULTI_PART, baseMeta,
        )
        assertEquals(1, cleanOnly.size)
        assertEquals(listOf("纯净版 Part 1", "纯净版 Part 2"), cleanOnly[0].metadata.partTitles)

        // DANMAKU_ONLY
        val dmOnly = BilibiliUploadController.buildSessionUploadArchives(
            listOf(clean1), dm, BilibiliUploadVersionMode.DANMAKU_ONLY, BilibiliDualPublishMode.MULTI_PART, baseMeta,
        )
        assertEquals(listOf(dm), dmOnly.single().files)

        // DUAL_DANMAKU_FIRST + MULTI_PART
        val mpDmFirst = BilibiliUploadController.buildSessionUploadArchives(
            listOf(clean1, clean2), dm, BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST, BilibiliDualPublishMode.MULTI_PART, baseMeta,
        )
        assertEquals(listOf(dm, clean1, clean2), mpDmFirst.single().files)
        assertEquals(listOf("弹幕版", "纯净版 Part 1", "纯净版 Part 2"), mpDmFirst.single().metadata.partTitles)

        // DUAL_CLEAN_FIRST + MULTI_PART (single clean file)
        val mpCleanFirst = BilibiliUploadController.buildSessionUploadArchives(
            listOf(clean1), dm, BilibiliUploadVersionMode.DUAL_CLEAN_FIRST, BilibiliDualPublishMode.MULTI_PART, baseMeta,
        )
        assertEquals(listOf(clean1, dm), mpCleanFirst.single().files)
        assertEquals(listOf("纯净版", "弹幕版"), mpCleanFirst.single().metadata.partTitles)

        // SEPARATE_ARCHIVES order
        val sepDmFirst = BilibiliUploadController.buildSessionUploadArchives(
            listOf(clean1), dm, BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST, BilibiliDualPublishMode.SEPARATE_ARCHIVES, baseMeta,
        )
        assertEquals(2, sepDmFirst.size)
        assertTrue(sepDmFirst[0].metadata.title.endsWith("【弹幕版】"))
        assertTrue(sepDmFirst[1].metadata.title.endsWith("【纯净版】"))

        val sepCleanFirst = BilibiliUploadController.buildSessionUploadArchives(
            listOf(clean1), dm, BilibiliUploadVersionMode.DUAL_CLEAN_FIRST, BilibiliDualPublishMode.SEPARATE_ARCHIVES, baseMeta,
        )
        assertEquals(2, sepCleanFirst.size)
        assertTrue(sepCleanFirst[0].metadata.title.endsWith("【纯净版】"))
        assertTrue(sepCleanFirst[1].metadata.title.endsWith("【弹幕版】"))
    }

    private fun stubUploadClient(submittedTitles: MutableList<String>, submittedPartTitles: MutableList<List<String>>): OkHttpClient {
        var seq = 0
        return mockClient { req, bytes ->
            val path = req.url.encodedPath
            when {
                path.endsWith("/preupload") -> jsonResponse(
                    req,
                    JSONObject()
                        .put("OK", 1)
                        .put("endpoint", "https://upos.example.com")
                        .put("upos_uri", "upos://bucket/v_${++seq}.mp4")
                        .put("auth", "tok")
                        .put("biz_id", seq.toLong())
                        .put("chunk_size", 262_144),
                )
                req.url.host == "upos.example.com" && req.url.queryParameter("uploads") != null ->
                    jsonResponse(req, JSONObject().put("OK", 1).put("upload_id", "u_$seq"))
                req.url.host == "upos.example.com" ->
                    jsonResponse(req, JSONObject().put("OK", 1))
                path.endsWith("/x/vu/web/add/v3") -> {
                    val json = JSONObject(String(bytes, Charsets.UTF_8))
                    synchronized(submittedTitles) {
                        submittedTitles += json.getString("title")
                        val arr = json.getJSONArray("videos")
                        submittedPartTitles += (0 until arr.length()).map { arr.getJSONObject(it).getString("title") }
                    }
                    jsonResponse(
                        req,
                        JSONObject().put("code", 0).put("data", JSONObject().put("bvid", "BV1Auto$seq").put("aid", seq.toLong())),
                    )
                }
                else -> error("Unexpected ${req.url}")
            }
        }
    }

    @Test
    fun `enqueueSessionUpload auto-burns and uploads dual 2P archive`() = runBlocking {
        val dir = File(tempDir, "s_dual_2p").apply { mkdirs() }
        File(dir, "session.mp4").writeBytes(ByteArray(1024) { 1 })
        val titles = mutableListOf<String>()
        val parts = mutableListOf<List<String>>()
        val client = stubUploadClient(titles, parts)

        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }
        val burnCalls = AtomicInteger(0)
        BilibiliUploadController.burnLauncher = { _, _, opts, _, _ ->
            burnCalls.incrementAndGet()
            assertEquals(DanmakuDisplayMode.CHAT_STREAM, opts.displayMode)
            "burn-job-1"
        }
        BilibiliUploadController.burnAwaiter = {
            val dm = File(dir, "session.danmaku.mp4").apply { writeBytes(ByteArray(1024) { 9 }) }
            ConvertTask("burn-job-1", dir, ConvertMode.BURN_DANMAKU, "test", phase = ConvertPhase.COMPLETED, outputFile = dm)
        }

        val ids = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dir,
            baseMetadata = BilibiliUploadMetadata(title = "整场录播"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
            burnDisplayMode = DanmakuDisplayMode.CHAT_STREAM,
        )
        assertEquals(1, ids.size)
        assertEquals(1, burnCalls.get())

        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == ids[0] }?.phase == UploadPhase.COMPLETED) return@repeat
            delay(20)
        }
        assertEquals(UploadPhase.COMPLETED, BilibiliUploadController.tasks.value.single().phase)
        assertEquals(listOf("整场录播"), titles)
        assertEquals(listOf(listOf("弹幕版", "纯净版")), parts)
    }

    @Test
    fun `enqueueSessionUpload supports separate archives, zero-danmaku skip, and burn failure fallback`() = runBlocking {
        // 1. SEPARATE_ARCHIVES
        val dirSep = File(tempDir, "s_sep").apply { mkdirs() }
        File(dirSep, "session.mp4").writeBytes(ByteArray(512) { 1 })
        val sepTitles = mutableListOf<String>()
        val sepParts = mutableListOf<List<String>>()
        val clientSep = stubUploadClient(sepTitles, sepParts)
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = clientSep, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ -> "burn-sep" }
        BilibiliUploadController.burnAwaiter = {
            val dm = File(dirSep, "session.danmaku.mp4").apply { writeBytes(ByteArray(512) { 2 }) }
            ConvertTask("burn-sep", dirSep, ConvertMode.BURN_DANMAKU, "sep", phase = ConvertPhase.COMPLETED, outputFile = dm)
        }
        val sepIds = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dirSep,
            baseMetadata = BilibiliUploadMetadata(title = "双稿测试"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.SEPARATE_ARCHIVES,
        )
        assertEquals(2, sepIds.size)
        repeat(100) {
            if (sepIds.all { id -> BilibiliUploadController.tasks.value.firstOrNull { it.id == id }?.phase == UploadPhase.COMPLETED }) {
                return@repeat
            }
            delay(20)
        }
        assertEquals(listOf("双稿测试【弹幕版】", "双稿测试【纯净版】"), sepTitles)

        // 2. Zero danmaku skips burn and uploads clean only
        BilibiliUploadController.resetForTest()
        val dirEmpty = File(tempDir, "s_empty_dm").apply { mkdirs() }
        File(dirEmpty, "session.mp4").writeBytes(ByteArray(512) { 1 })
        val emptyTitles = mutableListOf<String>()
        val emptyParts = mutableListOf<List<String>>()
        val clientEmpty = stubUploadClient(emptyTitles, emptyParts)
        val burnCallsEmpty = AtomicInteger(0)
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = clientEmpty, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> false }
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ -> burnCallsEmpty.incrementAndGet(); "never" }
        val emptyIds = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dirEmpty,
            baseMetadata = BilibiliUploadMetadata(title = "零弹幕场次"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
        )
        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == emptyIds[0] }?.phase == UploadPhase.COMPLETED) return@repeat
            delay(20)
        }
        assertEquals(0, burnCallsEmpty.get())
        assertEquals(listOf("零弹幕场次"), emptyTitles)
        assertEquals(listOf(listOf("零弹幕场次")), emptyParts)

        // 3. Burn failure with fallbackToCleanOnBurnFailure = true vs false
        BilibiliUploadController.resetForTest()
        val dirFail = File(tempDir, "s_fail_dm").apply { mkdirs() }
        File(dirFail, "session.mp4").writeBytes(ByteArray(512) { 1 })
        val failTitles = mutableListOf<String>()
        val failParts = mutableListOf<List<String>>()
        val clientFail = stubUploadClient(failTitles, failParts)
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = clientFail, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ -> "burn-fail" }
        BilibiliUploadController.burnAwaiter = {
            ConvertTask("burn-fail", dirFail, ConvertMode.BURN_DANMAKU, "fail", phase = ConvertPhase.FAILED)
        }
        val fallbackIds = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dirFail,
            baseMetadata = BilibiliUploadMetadata(title = "回退测试"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
            fallbackToCleanOnBurnFailure = true,
        )
        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == fallbackIds[0] }?.phase == UploadPhase.COMPLETED) return@repeat
            delay(20)
        }
        assertEquals(listOf("回退测试"), failTitles)

        val noFallbackIds = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dirFail,
            baseMetadata = BilibiliUploadMetadata(title = "不回退测试"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
            fallbackToCleanOnBurnFailure = false,
        )
        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == noFallbackIds[0] }?.phase == UploadPhase.FAILED) return@repeat
            delay(20)
        }
        assertEquals(
            UploadPhase.FAILED,
            BilibiliUploadController.tasks.value.firstOrNull { it.id == noFallbackIds[0] }?.phase,
        )
    }

    @Test
    fun `retry reruns failed burn-waiting session task using saved recipe`() = runBlocking {
        val dir = File(tempDir, "s_retry_burn").apply { mkdirs() }
        File(dir, "session.mp4").writeBytes(ByteArray(1024) { 1 })
        val titles = mutableListOf<String>()
        val parts = mutableListOf<List<String>>()
        val client = stubUploadClient(titles, parts)
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }

        val attempt = AtomicInteger(0)
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ -> "burn-retry-${attempt.incrementAndGet()}" }
        BilibiliUploadController.burnAwaiter = { burnId ->
            if (burnId == "burn-retry-1") {
                ConvertTask(burnId, dir, ConvertMode.BURN_DANMAKU, "r1", phase = ConvertPhase.FAILED)
            } else {
                val dm = File(dir, "session.danmaku.mp4").apply { writeBytes(ByteArray(1024) { 5 }) }
                ConvertTask(burnId, dir, ConvertMode.BURN_DANMAKU, "r2", phase = ConvertPhase.COMPLETED, outputFile = dm)
            }
        }

        val ids = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dir,
            baseMetadata = BilibiliUploadMetadata(title = "重试双版"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
            fallbackToCleanOnBurnFailure = false,
        )
        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == ids[0] }?.phase == UploadPhase.FAILED) return@repeat
            delay(20)
        }
        assertEquals(UploadPhase.FAILED, BilibiliUploadController.tasks.value.firstOrNull { it.id == ids[0] }?.phase)

        val retriedId = BilibiliUploadController.retry(ids[0])
        assertNotNull(retriedId)
        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == retriedId }?.phase == UploadPhase.COMPLETED) return@repeat
            delay(20)
        }
        assertEquals(UploadPhase.COMPLETED, BilibiliUploadController.tasks.value.firstOrNull { it.id == retriedId }?.phase)
        assertEquals(listOf("重试双版"), titles)
        assertEquals(listOf(listOf("弹幕版", "纯净版")), parts)
    }

    @Test
    fun `cancel propagates to shared burn task only after all waiters cancel and null burn cancels without fallback`() = runBlocking {
        val dir = File(tempDir, "s_cancel_shared").apply { mkdirs() }
        File(dir, "session.mp4").writeBytes(ByteArray(512) { 1 })
        val burnStarted = CountDownLatch(1)
        val releaseBurn = CountDownLatch(1)
        val cancelledBurnIds = mutableListOf<String>()

        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ ->
            burnStarted.countDown()
            "burn-shared-1"
        }
        BilibiliUploadController.burnAwaiter = {
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                releaseBurn.await(5, TimeUnit.SECONDS)
            }
            null
        }
        BilibiliUploadController.burnCanceller = { id ->
            synchronized(cancelledBurnIds) { cancelledBurnIds += id }
            releaseBurn.countDown()
        }

        val sepIds = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dir,
            baseMetadata = BilibiliUploadMetadata(title = "联动取消"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.SEPARATE_ARCHIVES,
        )
        assertTrue(burnStarted.await(5, TimeUnit.SECONDS))
        delay(50)

        // 只取消其中一个等待者时，不应取消共享压制任务
        BilibiliUploadController.cancel(sepIds[0])
        delay(50)
        assertTrue(synchronized(cancelledBurnIds) { cancelledBurnIds.isEmpty() })

        // 取消第二个（最后一个）等待者后，必须联动取消共享压制任务
        BilibiliUploadController.cancel(sepIds[1])
        repeat(80) {
            if (synchronized(cancelledBurnIds) { cancelledBurnIds.isNotEmpty() }) return@repeat
            delay(20)
        }
        assertEquals(listOf("burn-shared-1"), synchronized(cancelledBurnIds) { cancelledBurnIds.toList() })

        // 压制任务被移除（awaitTask 返回 null）时必须按取消处理，即使开启回退也不得误发纯净版
        BilibiliUploadController.resetForTest()
        val titles = mutableListOf<String>()
        val parts = mutableListOf<List<String>>()
        val client = stubUploadClient(titles, parts)
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ -> "burn-removed" }
        BilibiliUploadController.burnAwaiter = { null }

        val ids = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dir,
            baseMetadata = BilibiliUploadMetadata(title = "删压制不回退"),
            versionMode = BilibiliUploadVersionMode.DUAL_DANMAKU_FIRST,
            dualPublishMode = BilibiliDualPublishMode.MULTI_PART,
            fallbackToCleanOnBurnFailure = true,
        )
        repeat(100) {
            if (BilibiliUploadController.tasks.value.firstOrNull { it.id == ids[0] }?.phase == UploadPhase.CANCELLED) return@repeat
            delay(20)
        }
        assertEquals(UploadPhase.CANCELLED, BilibiliUploadController.tasks.value.firstOrNull { it.id == ids[0] }?.phase)
        assertTrue(titles.isEmpty())
    }

    @Test
    fun `separate archives strictly preserve requested order even under concurrent burn completion`() = runBlocking {
        val dir = File(tempDir, "s_sep_order").apply { mkdirs() }
        File(dir, "session.mp4").writeBytes(ByteArray(512) { 1 })
        val titles = mutableListOf<String>()
        val parts = mutableListOf<List<String>>()
        val client = stubUploadClient(titles, parts)
        BilibiliUploadController.cookieProvider = { "SESSDATA=s; bili_jct=c; DedeUserID=1" }
        BilibiliUploadController.uploaderProvider = { BilibiliUploader(client = client, chunkRetryBaseDelayMillis = 1L) }
        BilibiliUploadController.hasBurnableDanmakuChecker = { _, _, _ -> true }
        BilibiliUploadController.burnLauncher = { _, _, _, _, _ -> "burn-order" }
        BilibiliUploadController.burnAwaiter = {
            val dm = File(dir, "session.danmaku.mp4").apply { writeBytes(ByteArray(512) { 2 }) }
            ConvertTask("burn-order", dir, ConvertMode.BURN_DANMAKU, "order", phase = ConvertPhase.COMPLETED, outputFile = dm)
        }

        val ids = BilibiliUploadController.enqueueSessionUpload(
            sessionDir = dir,
            baseMetadata = BilibiliUploadMetadata(title = "顺序测试"),
            versionMode = BilibiliUploadVersionMode.DUAL_CLEAN_FIRST,
            dualPublishMode = BilibiliDualPublishMode.SEPARATE_ARCHIVES,
        )
        repeat(120) {
            if (ids.all { id -> BilibiliUploadController.tasks.value.firstOrNull { it.id == id }?.phase == UploadPhase.COMPLETED }) {
                return@repeat
            }
            delay(20)
        }
        assertEquals(listOf("顺序测试【纯净版】", "顺序测试【弹幕版】"), titles)
    }
}
