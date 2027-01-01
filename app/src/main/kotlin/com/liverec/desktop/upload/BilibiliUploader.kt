package com.liverec.desktop.upload

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.Http
import com.liverec.desktop.data.sanitizeHttpCookieHeader
import com.liverec.desktop.platform.executeCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class BilibiliPartition(
    val tid: Int,
    val name: String,
)

data class BilibiliUploadLine(
    val id: String,
    val label: String,
    val upcdn: String?,
)

data class BilibiliUploadAuth(
    val cookie: String,
    val csrf: String,
    val dedeUserId: String?,
)

data class BilibiliUploadMetadata(
    val title: String,
    val copyright: Int = COPYRIGHT_REPRINT,
    val source: String = "",
    val tid: Int = DEFAULT_TID,
    val tags: String = DEFAULT_TAGS,
    val desc: String = "",
    val coverFile: File? = null,
    val line: String = LINE_AUTO,
    val dynamicText: String = "",
    val noReprint: Boolean = false,
    val partTitles: List<String> = emptyList(),
) {
    companion object {
        const val COPYRIGHT_ORIGINAL = 1
        const val COPYRIGHT_REPRINT = 2
        const val DEFAULT_TID = 171
        const val DEFAULT_TAGS = "直播录像,录播"
        const val LINE_AUTO = "auto"
    }
}

data class BilibiliUploadResult(
    val bvid: String,
    val aid: Long,
)

data class UploadProgressSnapshot(
    val uploadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val stageMessage: String,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (uploadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * 纯 Kotlin 实现的 B 站创作中心 Web UPOS 分片上传与投稿引擎。
 *
 * 链路：`preupload` → UPOS `uploads` 初始化 → 流式分片 `PUT`（含单块指数退避重试）→ UPOS 合片 → 可选封面上传 → `x/vu/web/add/v3` 正式投稿。
 */
class BilibiliUploader(
    private val client: OkHttpClient = DEFAULT_UPLOAD_CLIENT,
    private val memberBaseUrl: String = MEMBER_BASE_URL,
    private val chunkRetryBaseDelayMillis: Long = 1_000L,
) {

    suspend fun uploadAndSubmit(
        files: List<File>,
        metadata: BilibiliUploadMetadata,
        rawCookie: String?,
        onProgress: (UploadProgressSnapshot) -> Unit = {},
        registerCall: ((Call?) -> Unit)? = null,
    ): BilibiliUploadResult = withContext(Dispatchers.IO) {
        val auth = extractUploadAuth(rawCookie)
            ?: throw IOException("B 站登录态缺少 SESSDATA 或 bili_jct，请先到「设置 → 平台账号」重新扫码登录 B 站")

        val validFiles = files.filter { it.isFile && it.length() > 0L }
        if (validFiles.isEmpty()) throw IOException("没有可上传的有效视频文件")

        val totalBytes = validFiles.sumOf { it.length() }
        var uploadedBeforeCurrent = 0L
        val startedAtNanos = System.nanoTime()

        val uploadedVideos = mutableListOf<UploadedPartVideo>()
        for ((index, file) in validFiles.withIndex()) {
            currentCoroutineContext().ensureActive()
            val partLabel = if (validFiles.size > 1) "（第 ${index + 1}/${validFiles.size} P）" else ""
            onProgress(
                UploadProgressSnapshot(
                    uploadedBytes = uploadedBeforeCurrent,
                    totalBytes = totalBytes,
                    speedBytesPerSec = 0L,
                    stageMessage = "正在申请上传通道$partLabel…",
                ),
            )
            val filename = uploadSingleVideo(
                file = file,
                auth = auth,
                line = metadata.line,
                registerCall = registerCall,
                onFileBytes = { fileUploaded ->
                    val globalUploaded = (uploadedBeforeCurrent + fileUploaded).coerceAtMost(totalBytes)
                    val elapsedSec = ((System.nanoTime() - startedAtNanos) / 1_000_000_000.0).coerceAtLeast(0.1)
                    val speed = (globalUploaded / elapsedSec).toLong().coerceAtLeast(0L)
                    onProgress(
                        UploadProgressSnapshot(
                            uploadedBytes = globalUploaded,
                            totalBytes = totalBytes,
                            speedBytesPerSec = speed,
                            stageMessage = "正在上传视频分片$partLabel…",
                        ),
                    )
                },
            )
            uploadedBeforeCurrent += file.length()
            val customPartTitle = metadata.partTitles.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
            val partTitle = customPartTitle ?: if (validFiles.size == 1) {
                metadata.title.trim().ifBlank { file.nameWithoutExtension }.take(80)
            } else {
                "P${index + 1} ${file.nameWithoutExtension}".take(80)
            }
            uploadedVideos += UploadedPartVideo(
                filename = filename,
                title = partTitle,
                desc = "",
            )
        }

        // 可选上传封面（失败仅记日志，不阻塞视频投稿）
        var coverUrl = ""
        val coverFile = metadata.coverFile
        if (coverFile != null && coverFile.isFile && coverFile.length() in 1L..MAX_COVER_BYTES) {
            onProgress(
                UploadProgressSnapshot(
                    uploadedBytes = totalBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = 0L,
                    stageMessage = "正在上传视频封面…",
                ),
            )
            coverUrl = try {
                uploadCover(coverFile, auth, registerCall).orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "封面上传失败，将使用 B 站自动抽帧封面：${e.message}")
                ""
            }
        }

        onProgress(
            UploadProgressSnapshot(
                uploadedBytes = totalBytes,
                totalBytes = totalBytes,
                speedBytesPerSec = 0L,
                stageMessage = "正在提交稿件信息…",
            ),
        )
        submitArchive(
            videos = uploadedVideos,
            metadata = metadata,
            coverUrl = coverUrl,
            auth = auth,
            registerCall = registerCall,
        )
    }

    private suspend fun uploadSingleVideo(
        file: File,
        auth: BilibiliUploadAuth,
        line: String,
        registerCall: ((Call?) -> Unit)?,
        onFileBytes: (Long) -> Unit,
    ): String {
        val fileSize = file.length()
        val pre = requestPreupload(file.name, fileSize, line, auth, registerCall)
        val chunkSize = pre.chunkSize.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
        val uploadId = initMultipartUpload(pre, fileSize, chunkSize, registerCall)
        val totalChunks = ((fileSize + chunkSize - 1L) / chunkSize).toInt().coerceAtLeast(1)
        val buffer = ByteArray(chunkSize)
        var bytesDone = 0L

        RandomAccessFile(file, "r").use { raf ->
            for (chunkIndex in 0 until totalChunks) {
                currentCoroutineContext().ensureActive()
                val start = chunkIndex.toLong() * chunkSize.toLong()
                val size = minOf(chunkSize.toLong(), fileSize - start).toInt()
                val end = start + size
                raf.seek(start)
                raf.readFully(buffer, 0, size)

                val chunkBytes = if (size == buffer.size) buffer else buffer.copyOf(size)
                uploadChunkWithRetry(
                    pre = pre,
                    uploadId = uploadId,
                    chunkIndex = chunkIndex,
                    totalChunks = totalChunks,
                    start = start,
                    end = end,
                    totalSize = fileSize,
                    bytes = chunkBytes,
                    registerCall = registerCall,
                )
                bytesDone += size
                onFileBytes(bytesDone)
            }
        }

        completeMultipartUpload(
            pre = pre,
            fileName = file.name,
            uploadId = uploadId,
            totalChunks = totalChunks,
            registerCall = registerCall,
        )
        return pre.biliFilename
    }

    private suspend fun requestPreupload(
        fileName: String,
        fileSize: Long,
        line: String,
        auth: BilibiliUploadAuth,
        registerCall: ((Call?) -> Unit)?,
    ): PreuploadTicket {
        val lineSpec = LINES.firstOrNull { it.id.equals(line.trim(), ignoreCase = true) }
        val urlBuilder = "${memberBaseUrl.trimEnd('/')}/preupload".toHttpUrl().newBuilder()
            .addQueryParameter("name", fileName)
            .addQueryParameter("size", fileSize.toString())
            .addQueryParameter("r", "upos")
            .addQueryParameter("profile", UPOS_PROFILE)
            .addQueryParameter("ssl", "0")
            .addQueryParameter("version", "2.14.0.0")
            .addQueryParameter("build", "2140000")
            .addQueryParameter("probe_version", "20221109")
            .addQueryParameter("webVersion", "2.14.0")
        if (lineSpec?.upcdn != null) {
            urlBuilder.addQueryParameter("os", "upos")
            urlBuilder.addQueryParameter("upcdn", lineSpec.upcdn)
        }

        val req = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", MEMBER_REFERER)
            .header("Cookie", auth.cookie)
            .get()
            .build()
        val text = executeText(req, registerCall)
        val json = parseJsonOrThrow(text, "preupload")
        val ok = json.optInt("OK", 0)
        if (ok != 1) {
            val msg = json.optString("message").ifBlank { json.optString("msg") }
            throw IOException("B 站 preupload 失败（OK=$ok${if (msg.isNotBlank()) "：$msg" else ""}）")
        }
        val endpoint = json.optString("endpoint").trim()
        val uposUri = json.optString("upos_uri").trim()
        val uposAuth = json.optString("auth").trim()
        val bizId = json.optLong("biz_id", 0L)
        val chunkSize = json.optInt("chunk_size", DEFAULT_CHUNK_BYTES)
        if (endpoint.isEmpty() || uposUri.isEmpty() || uposAuth.isEmpty()) {
            throw IOException("B 站 preupload 响应缺少关键上传字段")
        }

        val schemeHost = when {
            endpoint.startsWith("https://", ignoreCase = true) || endpoint.startsWith("http://", ignoreCase = true) ->
                endpoint.trimEnd('/')
            endpoint.startsWith("//") -> "https:${endpoint.trimEnd('/')}"
            else -> "https://${endpoint.trimEnd('/')}"
        }
        val uposPath = uposUri.removePrefix("upos:/").let { if (it.startsWith('/')) it else "/$it" }
        val biliFilename = uposPath.substringAfterLast('/').substringBeforeLast('.')
        if (biliFilename.isBlank()) throw IOException("无法从 upos_uri 解析投稿文件名：$uposUri")

        return PreuploadTicket(
            uploadBaseUrl = "$schemeHost$uposPath",
            auth = uposAuth,
            chunkSize = chunkSize,
            bizId = bizId,
            biliFilename = biliFilename,
        )
    }

    private suspend fun initMultipartUpload(
        pre: PreuploadTicket,
        fileSize: Long,
        chunkSize: Int,
        registerCall: ((Call?) -> Unit)?,
    ): String {
        val url = pre.uploadBaseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("uploads", "")
            .addQueryParameter("output", "json")
            .addQueryParameter("profile", UPOS_PROFILE)
            .addQueryParameter("filesize", fileSize.toString())
            .addQueryParameter("partsize", chunkSize.toString())
            .addQueryParameter("biz_id", pre.bizId.toString())
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("X-Upos-Auth", pre.auth)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        val text = executeText(req, registerCall)
        val json = parseJsonOrThrow(text, "UPOS init")
        val uploadId = json.optString("upload_id").trim()
        if (uploadId.isEmpty()) {
            throw IOException("UPOS 初始化分片未返回 upload_id：${text.take(160)}")
        }
        return uploadId
    }

    private suspend fun uploadChunkWithRetry(
        pre: PreuploadTicket,
        uploadId: String,
        chunkIndex: Int,
        totalChunks: Int,
        start: Long,
        end: Long,
        totalSize: Long,
        bytes: ByteArray,
        registerCall: ((Call?) -> Unit)?,
    ) {
        val url = pre.uploadBaseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("partNumber", (chunkIndex + 1).toString())
            .addQueryParameter("uploadId", uploadId)
            .addQueryParameter("chunk", chunkIndex.toString())
            .addQueryParameter("chunks", totalChunks.toString())
            .addQueryParameter("size", bytes.size.toString())
            .addQueryParameter("start", start.toString())
            .addQueryParameter("end", end.toString())
            .addQueryParameter("total", totalSize.toString())
            .build()

        var lastError: Exception? = null
        for (attempt in 1..MAX_CHUNK_RETRIES) {
            currentCoroutineContext().ensureActive()
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", Http.DESKTOP_UA)
                    .header("X-Upos-Auth", pre.auth)
                    .put(bytes.toRequestBody(OCTET_MEDIA_TYPE))
                    .build()
                executeText(req, registerCall)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt < MAX_CHUNK_RETRIES) {
                    val waitMs = chunkRetryBaseDelayMillis * (1L shl (attempt - 1))
                    AppLog.w(TAG, "UPOS 分片 ${chunkIndex + 1}/$totalChunks 第 $attempt 次上传失败（${e.message}），${waitMs}ms 后重试")
                    delay(waitMs)
                }
            }
        }
        throw IOException("UPOS 分片 ${chunkIndex + 1}/$totalChunks 多次重试失败：${lastError?.message}", lastError)
    }

    private suspend fun completeMultipartUpload(
        pre: PreuploadTicket,
        fileName: String,
        uploadId: String,
        totalChunks: Int,
        registerCall: ((Call?) -> Unit)?,
    ) {
        val url = pre.uploadBaseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("output", "json")
            .addQueryParameter("name", fileName)
            .addQueryParameter("profile", UPOS_PROFILE)
            .addQueryParameter("uploadId", uploadId)
            .addQueryParameter("biz_id", pre.bizId.toString())
            .build()
        val parts = JSONArray()
        for (i in 1..totalChunks) {
            parts.put(JSONObject().put("partNumber", i).put("eTag", "etag"))
        }
        val bodyJson = JSONObject().put("parts", parts).toString()
        var lastError: Exception? = null
        for (attempt in 1..MAX_CHUNK_RETRIES) {
            currentCoroutineContext().ensureActive()
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", Http.DESKTOP_UA)
                    .header("X-Upos-Auth", pre.auth)
                    .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                val text = executeText(req, registerCall)
                val json = parseJsonOrThrow(text, "UPOS complete")
                if (json.optInt("OK", 0) != 1) {
                    throw IOException("UPOS 合片失败：${text.take(180)}")
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt < MAX_CHUNK_RETRIES) {
                    val waitMs = chunkRetryBaseDelayMillis * (1L shl (attempt - 1))
                    AppLog.w(TAG, "UPOS 合片第 $attempt 次失败（${e.message}），${waitMs}ms 后重试")
                    delay(waitMs)
                }
            }
        }
        throw IOException("UPOS 合片多次重试失败：${lastError?.message}", lastError)
    }

    private suspend fun uploadCover(
        coverFile: File,
        auth: BilibiliUploadAuth,
        registerCall: ((Call?) -> Unit)?,
    ): String? {
        val mime = when (coverFile.extension.lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        val encoded = Base64.getEncoder().encodeToString(coverFile.readBytes())
        val form = FormBody.Builder()
            .add("csrf", auth.csrf)
            .add("cover", "data:$mime;base64,$encoded")
            .build()
        val req = Request.Builder()
            .url("${memberBaseUrl.trimEnd('/')}/x/vu/web/cover/up")
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", MEMBER_REFERER)
            .header("Cookie", auth.cookie)
            .post(form)
            .build()
        val text = executeText(req, registerCall)
        val json = parseJsonOrThrow(text, "cover/up")
        if (json.optInt("code", -1) != 0) {
            AppLog.w(TAG, "封面上传接口返回 code=${json.optInt("code", -1)}：${json.optString("message")}")
            return null
        }
        return json.optJSONObject("data")?.optString("url")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun submitArchive(
        videos: List<UploadedPartVideo>,
        metadata: BilibiliUploadMetadata,
        coverUrl: String,
        auth: BilibiliUploadAuth,
        registerCall: ((Call?) -> Unit)?,
    ): BilibiliUploadResult {
        val copyright = if (metadata.copyright == BilibiliUploadMetadata.COPYRIGHT_ORIGINAL) {
            BilibiliUploadMetadata.COPYRIGHT_ORIGINAL
        } else {
            BilibiliUploadMetadata.COPYRIGHT_REPRINT
        }
        val cleanTitle = metadata.title.trim().ifBlank { "直播录像" }.take(80)
        val cleanTags = sanitizeTags(metadata.tags)
        val cleanSource = if (copyright == BilibiliUploadMetadata.COPYRIGHT_REPRINT) {
            metadata.source.trim().ifBlank { "直播录像" }.take(200)
        } else {
            ""
        }
        val videosArray = JSONArray()
        for (v in videos) {
            videosArray.put(
                JSONObject()
                    .put("filename", v.filename)
                    .put("title", v.title)
                    .put("desc", v.desc)
                    .put("cid", 0),
            )
        }
        val payload = JSONObject()
            .put("copyright", copyright)
            .put("source", cleanSource)
            .put("tid", metadata.tid.coerceAtLeast(1))
            .put("cover", coverUrl)
            .put("title", cleanTitle)
            .put("tag", cleanTags)
            .put("desc_format_id", 0)
            .put("desc", metadata.desc.trim().take(2000))
            .put("dynamic", metadata.dynamicText.trim().take(233))
            .put("subtitle", JSONObject().put("open", 0).put("lan", ""))
            .put("videos", videosArray)
            .put("no_reprint", if (metadata.noReprint && copyright == BilibiliUploadMetadata.COPYRIGHT_ORIGINAL) 1 else 0)
            .put("recreate", -1)
            .put("open_elec", 0)
            .put("csrf", auth.csrf)

        val url = "${memberBaseUrl.trimEnd('/')}/x/vu/web/add/v3".toHttpUrl().newBuilder()
            .addQueryParameter("ts", System.currentTimeMillis().toString())
            .addQueryParameter("csrf", auth.csrf)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Referer", MEMBER_REFERER)
            .header("Origin", "https://member.bilibili.com")
            .header("Cookie", auth.cookie)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val text = executeText(req, registerCall)
        val json = parseJsonOrThrow(text, "add/v3")
        val code = json.optInt("code", -1)
        if (code != 0) {
            val msg = json.optString("message").ifBlank { json.optString("msg") }
            val hint = when (code) {
                -101, -111 -> "（登录态失效或 CSRF 校验失败，请重新扫码登录 B 站）"
                21001, 21070 -> "（触发 B 站稿件频控/重复标题校验，请稍后重试或调整标题）"
                else -> ""
            }
            throw IOException("B 站投稿提交失败 code=$code${if (msg.isNotBlank()) "：$msg" else ""}$hint")
        }
        val data = json.optJSONObject("data")
        val bvid = data?.optString("bvid")?.trim().orEmpty()
        val aid = data?.optLong("aid", 0L) ?: 0L
        if (bvid.isEmpty() && aid <= 0L) {
            throw IOException("B 站投稿成功响应缺少 bvid/aid：${text.take(180)}")
        }
        AppLog.i(TAG, "B 站投稿提交成功：bvid=$bvid aid=$aid title=$cleanTitle")
        return BilibiliUploadResult(bvid = bvid, aid = aid)
    }

    private suspend fun executeText(request: Request, registerCall: ((Call?) -> Unit)?): String {
        currentCoroutineContext().ensureActive()
        registerCall?.invoke(null)
        client.executeCancellable(request).use { response ->
            val bodyText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} @ ${request.url.encodedPath}: ${bodyText.take(140)}")
            }
            return bodyText
        }
    }

    private fun parseJsonOrThrow(text: String, stage: String): JSONObject =
        try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("$stage 响应非 JSON：${text.take(140)}", e)
        }

    private data class PreuploadTicket(
        val uploadBaseUrl: String,
        val auth: String,
        val chunkSize: Int,
        val bizId: Long,
        val biliFilename: String,
    )

    private data class UploadedPartVideo(
        val filename: String,
        val title: String,
        val desc: String,
    )

    companion object {
        private const val TAG = "BilibiliUploader"
        const val MEMBER_BASE_URL = "https://member.bilibili.com"
        private const val MEMBER_REFERER = "https://member.bilibili.com/platform/upload/video/frame"
        private const val UPOS_PROFILE = "ugcupos/bup"
        private const val DEFAULT_CHUNK_BYTES = 10 * 1024 * 1024
        private const val MIN_CHUNK_BYTES = 256 * 1024
        private const val MAX_CHUNK_BYTES = 20 * 1024 * 1024
        private const val MAX_CHUNK_RETRIES = 3
        private const val MAX_COVER_BYTES = 5L * 1024 * 1024
        private val DEFAULT_UPLOAD_CLIENT: OkHttpClient by lazy {
            Http.client.newBuilder()
                .writeTimeout(120, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS)
                .build()
        }
        private val OCTET_MEDIA_TYPE = "application/octet-stream".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val TOKEN_REGEX = Regex("""\{([^{}]+)\}""")

        val PRESET_PARTITIONS: List<BilibiliPartition> = listOf(
            BilibiliPartition(171, "电子竞技"),
            BilibiliPartition(17, "单机游戏"),
            BilibiliPartition(65, "网络游戏"),
            BilibiliPartition(172, "手机游戏"),
            BilibiliPartition(21, "日常"),
            BilibiliPartition(138, "搞笑"),
            BilibiliPartition(137, "明星"),
            BilibiliPartition(28, "原创音乐"),
            BilibiliPartition(31, "翻唱"),
            BilibiliPartition(27, "综合"),
            BilibiliPartition(174, "其他"),
        )

        val LINES: List<BilibiliUploadLine> = listOf(
            BilibiliUploadLine("auto", "自动选择", null),
            BilibiliUploadLine("bda2", "百度 CDN (bda2)", "bda2"),
            BilibiliUploadLine("ws", "网宿 CDN (ws)", "ws"),
            BilibiliUploadLine("qn", "七牛 CDN (qn)", "qn"),
            BilibiliUploadLine("tx", "腾讯 CDN (tx)", "tx"),
            BilibiliUploadLine("txa", "腾讯海外 (txa)", "txa"),
        )

        fun extractUploadAuth(rawCookie: String?): BilibiliUploadAuth? {
            val raw = rawCookie?.takeIf { it.isNotBlank() } ?: return null
            val clean = sanitizeHttpCookieHeader(raw) ?: return null
            var sessdata: String? = null
            var csrf: String? = null
            var dedeUserId: String? = null
            for (seg in clean.split(';')) {
                val idx = seg.indexOf('=')
                if (idx <= 0) continue
                val key = seg.substring(0, idx).trim()
                val value = seg.substring(idx + 1).trim().removeSurrounding("\"").trim()
                if (value.isEmpty()) continue
                when {
                    key.equals("SESSDATA", ignoreCase = true) -> sessdata = value
                    key.equals("bili_jct", ignoreCase = true) -> csrf = value
                    key.equals("DedeUserID", ignoreCase = true) -> dedeUserId = value
                }
            }
            if (sessdata.isNullOrEmpty() || csrf.isNullOrEmpty()) return null
            return BilibiliUploadAuth(cookie = clean, csrf = csrf, dedeUserId = dedeUserId)
        }

        fun sanitizeTags(raw: String): String {
            val items = raw.split(',', '，', '、', ';', '；', '\n')
                .map { it.trim().take(20) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(10)
            return if (items.isEmpty()) BilibiliUploadMetadata.DEFAULT_TAGS else items.joinToString(",")
        }

        fun renderTemplate(
            template: String,
            anchorName: String? = null,
            roomId: String? = null,
            title: String? = null,
            platformName: String? = null,
            atMillis: Long = System.currentTimeMillis(),
            zone: TimeZone = TimeZone.getDefault(),
        ): String {
            val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }.format(Date(atMillis))
            val timeStr = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(atMillis))
            val values = mapOf(
                "主播名" to anchorName.orEmpty().trim(),
                "主播" to anchorName.orEmpty().trim(),
                "anchor" to anchorName.orEmpty().trim(),
                "房间号" to roomId.orEmpty().trim(),
                "room" to roomId.orEmpty().trim(),
                "标题" to title.orEmpty().trim(),
                "title" to title.orEmpty().trim(),
                "平台" to platformName.orEmpty().trim(),
                "platform" to platformName.orEmpty().trim(),
                "日期" to dateStr,
                "date" to dateStr,
                "时间" to timeStr,
                "time" to timeStr,
            )
            return TOKEN_REGEX.replace(template) { m ->
                val k = m.groupValues[1].trim()
                values[k] ?: values[k.lowercase(Locale.ROOT)] ?: m.value
            }.replace(Regex(""" {2,}"""), " ").trim()
        }
    }
}
