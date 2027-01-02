package com.liverec.desktop.sniffer

import java.net.URI
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SnifferResourceKind(
    val label: String,
    val folderName: String,
) {
    LIVE("直播流", "直播与视频"),
    VIDEO("视频", "直播与视频"),
    AUDIO("音频", "音频"),
    IMAGE("图片", "图片"),
    FILE("文件", "文件"),
}

enum class SnifferCaptureScope(
    val label: String,
    val summary: String,
) {
    ALL_MEDIA("全网资源", "浏览器、微信、小程序与音视频站均可嗅探（自动透传跳过网银/登录/聊天等敏感域名）"),
    CHANNELS_ONLY("仅视频号直播", "仅识别视频号与常用直播 CDN，其他站点全部直通不解密"),
}

enum class SnifferSizeFilter(
    val label: String,
    val minBytes: Long,
) {
    ANY("全部大小", 0L),
    KB_20("≥ 20 KB", 20 * 1024L),
    KB_100("≥ 100 KB", 100 * 1024L),
    MB_1("≥ 1 MB", 1024 * 1024L),
}

enum class SnifferSortMode(
    val label: String,
) {
    DEFAULT("默认顺序"),
    SIZE_DESC("文件从大到小"),
    SIZE_ASC("文件从小到大"),
}

data class ResourceClassification(
    val kind: SnifferResourceKind,
    val formatBadge: String,
    val extension: String,
)

/**
 * 统一嗅探资源条目（覆盖直播流、普通视频、音频、图片与常规文件）。
 *
 * 注意：[cookieHeader] 仅存活于内存中用于防盗链下载，严禁落盘或打印日志；
 * 重写 [toString] 显式脱敏，防止日志/异常堆栈意外打印 Cookie。
 */
data class CapturedResource(
    val id: String,
    val url: String,
    val host: String,
    val kind: SnifferResourceKind,
    val formatBadge: String,
    val extension: String,
    val contentType: String?,
    val contentLength: Long = -1L,
    val suggestedFilename: String,
    val referer: String? = null,
    val userAgent: String? = null,
    val cookieHeader: String? = null,
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val companionAudioUrl: String? = null,
    val companionAudioCookieHeader: String? = null,
    val qualityHeight: Int = 0,
    val codecLabel: String? = null,
    val bandwidth: Long = 0L,
) {
    val dedupKey: String
        get() = when {
            // HLS variants may differ only by query. Keep the legacy rotating-token key for raw live streams.
            kind == SnifferResourceKind.LIVE && formatBadge.endsWith("·HLS") -> "hls:${url.substringBefore('#')}"
            kind == SnifferResourceKind.LIVE -> url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            else -> url.substringBefore('#')
        }

    fun toLegacyStreamOrNull(): CapturedStream? {
        val fmt = when {
            kind != SnifferResourceKind.LIVE -> return null
            formatBadge.contains("FLV", ignoreCase = true) -> CapturedStreamFormat.FLV
            else -> CapturedStreamFormat.M3U8
        }
        return CapturedStream(
            url = url,
            host = host,
            format = fmt,
            contentType = contentType,
            referer = referer,
            userAgent = userAgent,
            capturedAtMillis = capturedAtMillis,
        )
    }

    override fun toString(): String =
        "CapturedResource(id=$id, kind=$kind, formatBadge=$formatBadge, host=$host, " +
            "contentLength=$contentLength, suggestedFilename=$suggestedFilename, " +
            "cookieHeader=${if (cookieHeader != null) "<redacted>" else "null"}, " +
            "hasCompanionAudio=${companionAudioUrl != null})"
}

/** Late network events may refresh headers, but must not downgrade structured media metadata. */
internal fun CapturedResource.mergeWebCapture(incoming: CapturedResource): CapturedResource {
    fun rank(r: CapturedResource): Int = when {
        r.qualityHeight > 0 || r.codecLabel != null || r.formatBadge.endsWith("·HLS") -> 4
        r.formatBadge.contains("·合流") && r.formatBadge != "DASH·合流" -> 3
        r.suggestedFilename.contains("_音频.") || r.companionAudioUrl != null -> 2
        r.contentType != null -> 1
        else -> 0
    }
    val preferNew = rank(incoming) >= rank(this)
    val best = if (preferNew) incoming else this
    val other = if (preferNew) this else incoming
    val audio = best.companionAudioUrl ?: other.companionAudioUrl
    val isHlsLive = best.kind == SnifferResourceKind.LIVE &&
        (best.formatBadge == "HLS" || best.formatBadge.endsWith("·HLS"))
    val mergedLength = if (isHlsLive) {
        -1L
    } else {
        best.contentLength.takeIf { it > 0L } ?: other.contentLength
    }
    return best.copy(
        id = id, url = incoming.url, host = incoming.host, capturedAtMillis = capturedAtMillis,
        contentType = best.contentType ?: other.contentType,
        contentLength = mergedLength,
        referer = incoming.referer ?: referer, userAgent = incoming.userAgent ?: userAgent,
        cookieHeader = incoming.cookieHeader ?: cookieHeader.takeIf { url == incoming.url },
        qualityHeight = best.qualityHeight.takeIf { it > 0 } ?: other.qualityHeight,
        codecLabel = best.codecLabel ?: other.codecLabel,
        bandwidth = best.bandwidth.takeIf { it > 0 } ?: other.bandwidth,
        companionAudioUrl = audio,
        companionAudioCookieHeader = incoming.companionAudioCookieHeader.takeIf { audio != null && audio == incoming.companionAudioUrl }
            ?: companionAudioCookieHeader.takeIf { audio != null && audio == companionAudioUrl },
    )
}

/** 代理模式原地合并同一资源，防止 206 小分片覆盖已获知的整文件大小。 */
internal fun CapturedResource.mergeProxyCapture(incoming: CapturedResource): CapturedResource {
    val isHlsLive = incoming.kind == SnifferResourceKind.LIVE &&
        (incoming.formatBadge == "HLS" || incoming.formatBadge.endsWith("·HLS"))
    val mergedLength = when {
        isHlsLive -> -1L
        contentLength > 0L && incoming.contentLength > 0L -> maxOf(contentLength, incoming.contentLength)
        incoming.contentLength > 0L -> incoming.contentLength
        else -> contentLength
    }
    return incoming.copy(
        id = id,
        contentType = incoming.contentType ?: contentType,
        suggestedFilename = if (incoming.contentType == null && contentType != null) {
            suggestedFilename
        } else {
            incoming.suggestedFilename
        },
        capturedAtMillis = capturedAtMillis,
        contentLength = mergedLength,
        referer = incoming.referer ?: referer,
        userAgent = incoming.userAgent ?: userAgent,
        cookieHeader = incoming.cookieHeader ?: cookieHeader,
    )
}

/** 全类型网络资源识别、安全黑名单过滤、文件名推导与筛选器。 */
object SnifferClassifier {

    /** 任何模式下都绝不解密且不采集凭据的敏感/内网域名后缀。 */
    private val hardDeniedSuffixes = listOf(
        // 微信核心 IM / 登录 / 支付 / 企业微信
        "login.weixin.qq.com",
        "short.weixin.qq.com",
        "long.weixin.qq.com",
        "dns.weixin.qq.com",
        "pay.weixin.qq.com",
        "open.weixin.qq.com",
        "work.weixin.qq.com",
        "wx.qq.com",
        "wx2.qq.com",
        "tenpay.com",
        "wechatpay.cn",
        "qpay.qq.com",
        "pay.qq.com",
        "mail.qq.com",
        "ptlogin2.qq.com",
        "graph.qq.com",
        // 支付与金融银行
        "alipay.com",
        "alipayobjects.com",
        "icbc.com.cn",
        "ccb.com",
        "cmbchina.com",
        "boc.cn",
        "abchina.com",
        "bankcomm.com",
        "psbc.com",
        "pingan.com",
        "spdb.com.cn",
        "citicbank.com",
        "cebbank.com",
        "cgbchina.com.cn",
        "hxb.com.cn",
        "cmbc.com.cn",
        "cib.com.cn",
        "unionpay.com",
        "paypal.com",
        "stripe.com",
        "chase.com",
        "bankofamerica.com",
        "wellsfargo.com",
        "citibank.com",
        "hsbc.com",
        // 账号认证、密码管理器、办公通讯与系统服务
        "google.com",
        "googleapis.com",
        "gstatic.com",
        "github.com",
        "githubusercontent.com",
        "gitlab.com",
        "apple.com",
        "icloud.com",
        "microsoft.com",
        "microsoftonline.com",
        "msauth.net",
        "msftauth.net",
        "windowsupdate.com",
        "live.com",
        "office.com",
        "outlook.com",
        "1password.com",
        "bitwarden.com",
        "lastpass.com",
        "okta.com",
        "auth0.com",
        "openai.com",
        "anthropic.com",
        "feishu.cn",
        "larksuite.com",
        "dingtalk.com",
        "telegram.org",
        "whatsapp.com",
        "discord.com",
        "discordapp.com",
        "slack.com",
        "zoom.us",
        "proton.me",
        "protonmail.com",
        "163.com",
        "126.com",
        // 本地局域网域名
        "local",
        "lan",
        "internal",
        "home.arpa",
    )

    private val sensitiveLabelPrefixes = listOf(
        "login.",
        "passport.",
        "sso.",
        "auth.",
        "oauth.",
        "pay.",
        "ebank.",
        "bank.",
    )

    private val channelsAllowedSuffixes = listOf(
        "channels.weixin.qq.com",
        "video.qq.com",
        "live.qq.com",
        "tlivecdn.com",
        "myqcloud.com",
        "qcloud.com",
        "qcloudcdn.com",
        "tencent-cloud.net",
        "tcdnlive.com",
        "tcdnhw.com",
        "tc-live.com",
        "cdntips.com",
        "cdntips.net",
        "ovscdns.com",
        "ovscdns.net",
        "wswebcdn.com",
        "ourdvs.com",
    )

    private val channelsHostKeywords = listOf("liveplay", "tlive", "finder", "livecdn", "flv")

    private val noiseExtensions = setOf(
        "ts", "ico", "js", "mjs", "cjs", "css", "html", "htm",
        "xhtml", "json", "xml", "map", "woff", "woff2", "ttf", "otf", "eot",
    )

    private const val MIN_DASH_M4S_BYTES = 256 * 1024L
    private val svgUiAsset = Regex("""(?:^|[/_.-])(?:favicons?|icons?|sprites?|logos?|trackers?|pixels?)(?:[/_.-]|$)""")
    private val bilibiliDashTrackRegex = Regex("""(?i)(?:^|[-_/])(300\d{2}|301\d{2}|1000\d{2}|302\d{2})\.m4s$""")
    private val bilibiliAudioTrackRegex = Regex("""(?i)(?:^|[-_/])302\d{2}\.m4s$""")
    private val dashChunkNoiseRegex = Regex("""(?i)(?:^|[-_/])(?:chunk|seg|segment|frag|part|init)[-_a-z0-9]*\.m4s$""")

    private val videoExtToBadge = mapOf(
        "mp4" to "MP4",
        "webm" to "WEBM",
        "mov" to "MOV",
        "mkv" to "MKV",
        "m4v" to "M4V",
    )

    private val audioExtToBadge = mapOf(
        "mp3" to "MP3",
        "m4a" to "M4A",
        "aac" to "AAC",
        "flac" to "FLAC",
        "wav" to "WAV",
        "ogg" to "OGG",
        "opus" to "OPUS",
    )

    private val imageExtToBadge = mapOf(
        "jpg" to "JPG",
        "jpeg" to "JPG",
        "png" to "PNG",
        "webp" to "WEBP",
        "gif" to "GIF",
        "bmp" to "BMP",
        "avif" to "AVIF",
    )

    private val fileExtToBadge = mapOf(
        "pdf" to "PDF",
        "zip" to "ZIP",
        "rar" to "RAR",
        "7z" to "7Z",
        "tar" to "TAR",
        "gz" to "GZ",
        "doc" to "DOC",
        "docx" to "DOCX",
        "xls" to "XLS",
        "xlsx" to "XLSX",
        "ppt" to "PPT",
        "pptx" to "PPTX",
        "exe" to "EXE",
        "msi" to "MSI",
        "apk" to "APK",
        "dmg" to "DMG",
    )

    private val genericNames = setOf(
        "index", "playlist", "master", "stream", "live", "video", "audio",
        "image", "img", "file", "download", "media", "play", "0", "1",
    )

    private val windowsReservedRegex = Regex("^(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])$")

    fun normalizeHost(rawHost: String): String {
        val trimmed = rawHost.trim().lowercase(Locale.ROOT)
        val withoutPort = if (trimmed.startsWith("[")) {
            trimmed.substringAfter('[').substringBefore(']')
        } else {
            trimmed.substringBefore(':')
        }
        return withoutPort.trimEnd('.')
    }

    /** 统一敏感/本地主机判定（供 MITM 决策、旧过滤器与明文 HTTP 过滤共用）。 */
    fun isHardDeniedHost(rawHost: String): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty() || host == "localhost" || LocalCaAuthority.isIpLiteral(host)) return true
        if (hardDeniedSuffixes.any { matchesSuffix(host, it) }) return true
        if (host.contains("short.weixin.qq.com") ||
            host.contains("long.weixin.qq.com") ||
            host.contains("login.weixin.qq.com")
        ) {
            return true
        }
        if (sensitiveLabelPrefixes.any { prefix -> host.startsWith(prefix) || host.contains(".$prefix") }) {
            return true
        }
        return false
    }

    fun shouldMitmHost(
        rawHost: String,
        scope: SnifferCaptureScope = SnifferCaptureScope.ALL_MEDIA,
    ): Boolean {
        val host = normalizeHost(rawHost)
        if (isHardDeniedHost(host)) return false
        return when (scope) {
            SnifferCaptureScope.ALL_MEDIA -> true
            SnifferCaptureScope.CHANNELS_ONLY -> {
                channelsAllowedSuffixes.any { matchesSuffix(host, it) } ||
                    channelsHostKeywords.any { host.contains(it) }
            }
        }
    }

    fun classify(
        url: String,
        statusCode: Int,
        contentType: String?,
        contentDisposition: String? = null,
        contentLength: Long = -1L,
        scope: SnifferCaptureScope = SnifferCaptureScope.ALL_MEDIA,
    ): ResourceClassification? {
        // 仅接受有实体体的 200 / 206 响应，排除 204/205 等无响应体状态码
        if (statusCode != 200 && statusCode != 206) return null
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val mime = contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        val pathPart = trimmed.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val queryPart = trimmed.substringAfter('?', "").substringBefore('#').lowercase(Locale.ROOT)
        val dispName = extractDispositionFilename(contentDisposition)
        val ext = (extractExtension(dispName) ?: extractExtension(pathPart)).orEmpty()

        // 1. 直播流优先识别（两种模式都捕获）
        if (mime.contains("flv") || ext == "flv") {
            return ResourceClassification(SnifferResourceKind.LIVE, "HTTP-FLV", "flv")
        }
        if (mime.contains("mpegurl") || ext == "m3u8") {
            return ResourceClassification(SnifferResourceKind.LIVE, "HLS", "m3u8")
        }
        val looksBinary = mime.isEmpty() || mime.startsWith("video/") || mime.contains("octet-stream")
        if (looksBinary && (queryPart.contains("fmt=flv") || queryPart.contains("format=flv"))) {
            return ResourceClassification(SnifferResourceKind.LIVE, "HTTP-FLV", "flv")
        }

        if (scope == SnifferCaptureScope.CHANNELS_ONLY) {
            return null
        }

        // 2. 排除明显网页静态资源与零散切片（带明确 attachment 头的除外）
        val isAttachment = contentDisposition.orEmpty().lowercase(Locale.ROOT).contains("attachment")
        if (!isAttachment && ext in noiseExtensions) return null
        if (!isAttachment && (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json"))) {
            return null
        }

        // 完整 DASH 轨道与零散切片都可能使用 .m4s 后缀。
        if (!isAttachment && ext == "m4s") {
            val isBilibiliFullTrack = bilibiliDashTrackRegex.containsMatchIn(pathPart) ||
                pathPart.contains("/upgcxcode/")
            if (!isBilibiliFullTrack && dashChunkNoiseRegex.containsMatchIn(pathPart)) return null
            if (!isBilibiliFullTrack && contentLength in 0L until MIN_DASH_M4S_BYTES) return null
            if (!isBilibiliFullTrack && (mime == "video/iso.segment" || mime == "audio/iso.segment")) {
                return null
            }

            val isFullTrack = isBilibiliFullTrack ||
                contentLength >= MIN_DASH_M4S_BYTES ||
                mime.startsWith("video/") ||
                mime.startsWith("audio/")
            if (!isFullTrack) return null

            return if (mime.startsWith("audio/") || bilibiliAudioTrackRegex.containsMatchIn(pathPart)) {
                ResourceClassification(SnifferResourceKind.AUDIO, "M4A", "m4a")
            } else {
                ResourceClassification(SnifferResourceKind.VIDEO, "DASH", "m4s")
            }
        }

        // 3. 普通视频（排除 mp2t 切片）
        videoExtToBadge[ext]?.let { badge ->
            return ResourceClassification(SnifferResourceKind.VIDEO, badge, ext)
        }
        if (mime.startsWith("video/") && !mime.contains("mp2t")) {
            val inferred = mimeToExtension(mime) ?: "mp4"
            return ResourceClassification(SnifferResourceKind.VIDEO, inferred.uppercase(Locale.ROOT), inferred)
        }

        // 4. 音频
        audioExtToBadge[ext]?.let { badge ->
            return ResourceClassification(SnifferResourceKind.AUDIO, badge, ext)
        }
        if (mime.startsWith("audio/")) {
            val inferred = mimeToExtension(mime) ?: "mp3"
            return ResourceClassification(SnifferResourceKind.AUDIO, inferred.uppercase(Locale.ROOT), inferred)
        }

        // 5. 图片：独立 SVG 可下载，但过滤图标、精灵图和极小的埋点。
        if (ext == "svg" || mime == "image/svg+xml") {
            val path = pathPart.substringAfter("://").substringAfter('/', "")
            if (contentLength in 0L until 1024L || svgUiAsset.containsMatchIn(path) ||
                svgUiAsset.containsMatchIn(dispName.orEmpty().lowercase(Locale.ROOT))
            ) return null
            return ResourceClassification(SnifferResourceKind.IMAGE, "SVG", "svg")
        }
        if (!mime.contains("icon")) {
            val imageMatch = imageExtToBadge[ext]?.let { badge ->
                val cleanExt = if (ext == "jpeg") "jpg" else ext
                ResourceClassification(SnifferResourceKind.IMAGE, badge, cleanExt)
            } ?: if (mime.startsWith("image/")) {
                val inferred = mimeToExtension(mime) ?: "jpg"
                ResourceClassification(SnifferResourceKind.IMAGE, inferred.uppercase(Locale.ROOT), inferred)
            } else null

            if (imageMatch != null) {
                if (contentLength in 0L until 1024L) return null
                return imageMatch
            }
        }

        // 6. 常规文件与显式附件下载
        fileExtToBadge[ext]?.let { badge ->
            return ResourceClassification(SnifferResourceKind.FILE, badge, ext)
        }
        when (mime) {
            "application/pdf" -> return ResourceClassification(SnifferResourceKind.FILE, "PDF", "pdf")
            "application/zip", "application/x-zip-compressed" ->
                return ResourceClassification(SnifferResourceKind.FILE, "ZIP", "zip")
            "application/x-rar-compressed", "application/vnd.rar" ->
                return ResourceClassification(SnifferResourceKind.FILE, "RAR", "rar")
            "application/x-7z-compressed" ->
                return ResourceClassification(SnifferResourceKind.FILE, "7Z", "7z")
            "application/gzip", "application/x-gzip" ->
                return ResourceClassification(SnifferResourceKind.FILE, "GZ", "gz")
        }
        if (isAttachment) {
            val fileExt = ext.ifBlank { mimeToExtension(mime) ?: "bin" }
            val badge = fileExt.uppercase(Locale.ROOT).take(6)
            return ResourceClassification(SnifferResourceKind.FILE, badge, fileExt)
        }

        return null
    }

    fun deriveFilename(
        url: String,
        contentDisposition: String?,
        classification: ResourceClassification,
        timestampMillis: Long = System.currentTimeMillis(),
    ): String {
        val targetExt = if (classification.kind == SnifferResourceKind.LIVE) "mp4" else classification.extension
        val rawCandidate = extractDispositionFilename(contentDisposition)
            ?: extractUrlPathFilename(url)
        val cleaned = sanitizeFilename(rawCandidate.orEmpty())
        val baseWithoutExt = cleaned.substringBeforeLast('.', cleaned).trim().trimEnd('.', ' ')
        val isGeneric = baseWithoutExt.isBlank() ||
            baseWithoutExt.lowercase(Locale.ROOT) in genericNames ||
            baseWithoutExt.length <= 2

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date(timestampMillis))
        val rawFinalBase = if (isGeneric) {
            val prefix = when (classification.kind) {
                SnifferResourceKind.LIVE -> "直播录制"
                SnifferResourceKind.VIDEO -> "嗅探视频"
                SnifferResourceKind.AUDIO -> "嗅探音频"
                SnifferResourceKind.IMAGE -> "嗅探图片"
                SnifferResourceKind.FILE -> "嗅探文件"
            }
            "${prefix}_$stamp"
        } else {
            baseWithoutExt.take(72)
        }
        val finalBase = guardSafeBaseName(rawFinalBase, fallback = "sniffer_$stamp")
        return "$finalBase.$targetExt"
    }

    fun matchesFilter(
        resource: CapturedResource,
        selectedKind: SnifferResourceKind?,
        sizeFilter: SnifferSizeFilter,
        query: String,
        effectiveSize: Long = resource.contentLength,
    ): Boolean {
        if (selectedKind != null && resource.kind != selectedKind) return false
        if (resource.kind != SnifferResourceKind.LIVE && sizeFilter.minBytes > 0L) {
            if (effectiveSize in 0L until sizeFilter.minBytes) return false
        }
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isNotEmpty()) {
            val hit = resource.suggestedFilename.lowercase(Locale.ROOT).contains(q) ||
                resource.host.lowercase(Locale.ROOT).contains(q) ||
                resource.url.lowercase(Locale.ROOT).contains(q) ||
                resource.formatBadge.lowercase(Locale.ROOT).contains(q)
            if (!hit) return false
        }
        return true
    }

    /**
     * 对嗅探结果执行稳定排序：
     * - [SnifferSortMode.DEFAULT] 保持当前顺序；
     * - [SnifferSortMode.SIZE_DESC] / [SnifferSortMode.SIZE_ASC] 下已知大小的非直播资源优先排序，
     *   未知大小（<= 0）次之，直播实时流（LIVE）统一沉底；相同大小保持原有相对顺序避免列表跳动。
     */
    fun sortResources(
        resources: List<CapturedResource>,
        sortMode: SnifferSortMode,
        effectiveSizeProvider: (CapturedResource) -> Long = { it.contentLength },
    ): List<CapturedResource> {
        if (sortMode == SnifferSortMode.DEFAULT || resources.size <= 1) return resources
        class Entry(val resource: CapturedResource, val size: Long, val bucket: Int)
        val entries = resources.map { res ->
            val size = if (res.kind == SnifferResourceKind.LIVE) -1L else effectiveSizeProvider(res).takeIf { it > 0L } ?: -1L
            val bucket = when {
                size > 0L -> 0
                res.kind != SnifferResourceKind.LIVE -> 1
                else -> 2
            }
            Entry(res, size, bucket)
        }
        return entries.sortedWith(
            Comparator { a, b ->
                if (a.bucket != b.bucket) return@Comparator a.bucket.compareTo(b.bucket)
                if (a.bucket != 0) return@Comparator 0
                if (sortMode == SnifferSortMode.SIZE_DESC) {
                    b.size.compareTo(a.size)
                } else {
                    a.size.compareTo(b.size)
                }
            },
        ).map { it.resource }
    }

    /**
     * 插入或原地合并捕获项，保证结果内 `dedupKey` 严格唯一；
     * 达到容量上限时优先淘汰最旧的 IMAGE 条目（含新到达的 IMAGE），
     * 防止图片瀑布流挤掉已捕获的主视频、音频、直播流或文件。
     */
    internal fun insertWithCap(
        existing: List<CapturedResource>,
        incoming: CapturedResource,
        maxCount: Int,
        merge: (CapturedResource, CapturedResource) -> CapturedResource,
    ): List<CapturedResource> {
        val normalizedIncoming = if (
            incoming.kind == SnifferResourceKind.LIVE &&
                (incoming.formatBadge == "HLS" || incoming.formatBadge.endsWith("·HLS")) &&
                incoming.contentLength > 0L
        ) {
            incoming.copy(contentLength = -1L)
        } else {
            incoming
        }
        val incomingBareUrl = normalizedIncoming.url.substringBefore('#')
        val existingIdx = if (normalizedIncoming.kind == SnifferResourceKind.LIVE) {
            existing.indexOfFirst { cur ->
                cur.kind == SnifferResourceKind.LIVE && cur.url.substringBefore('#') == incomingBareUrl
            }.takeIf { it >= 0 } ?: existing.indexOfFirst { it.dedupKey == normalizedIncoming.dedupKey }
        } else {
            existing.indexOfFirst { it.dedupKey == normalizedIncoming.dedupKey }
        }
        if (existingIdx >= 0) {
            var merged = merge(existing[existingIdx], normalizedIncoming)
            val result = ArrayList<CapturedResource>(existing.size)
            for (i in existing.indices) {
                if (i == existingIdx) {
                    result.add(merged)
                } else {
                    val item = existing[i]
                    if (item.dedupKey == merged.dedupKey) {
                        merged = merge(merged, item)
                        result[existingIdx] = merged
                    } else {
                        result.add(item)
                    }
                }
            }
            return result
        }
        if (maxCount <= 0) return emptyList()
        val next = ArrayList<CapturedResource>(minOf(existing.size + 1, maxCount + 1))
        next.add(normalizedIncoming)
        next.addAll(existing)
        while (next.size > maxCount) {
            var evictIdx = -1
            for (i in next.lastIndex downTo 0) {
                if (next[i].kind == SnifferResourceKind.IMAGE) {
                    evictIdx = i
                    break
                }
            }
            if (evictIdx < 0) evictIdx = next.lastIndex
            next.removeAt(evictIdx)
        }
        return next
    }

    /** 将后台探测、缩略图解码或下载确认的字节大小原地回写到列表项。 */
    internal fun backfillSize(
        existing: List<CapturedResource>,
        dedupKey: String,
        sizeBytes: Long,
        overwriteExisting: Boolean = false,
    ): List<CapturedResource> {
        if (sizeBytes <= 0L) return existing
        val idx = existing.indexOfFirst { it.dedupKey == dedupKey }
        if (idx < 0) return existing
        val target = existing[idx]
        if (target.kind == SnifferResourceKind.LIVE) return existing
        if (!overwriteExisting && target.contentLength > 0L) return existing
        if (target.contentLength == sizeBytes) return existing
        return existing.toMutableList().apply {
            set(idx, target.copy(contentLength = sizeBytes))
        }
    }

    internal fun extractDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val starMatch = Regex("""filename\*\s*=\s*(?:[^']*)'[^']*'([^;\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(header)
        if (starMatch != null) {
            val encoded = starMatch.groupValues[1].trim().trim('"')
            val decoded = percentDecodeUtf8(encoded)
            if (decoded.isNotBlank()) return decoded
        }
        val plainMatch = Regex("""filename\s*=\s*"?([^";\r\n]+)"?""", RegexOption.IGNORE_CASE)
            .find(header)
        return plainMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun extractUrlPathFilename(url: String): String? {
        val rawPath = runCatching { URI(url).rawPath }.getOrNull()
            ?: url.substringAfter("://", "").substringAfter('/', "").substringBefore('?')
        val lastSeg = rawPath.substringAfterLast('/').trim()
        if (lastSeg.isBlank()) return null
        return percentDecodeUtf8(lastSeg)
    }

    /** URL 路径与 RFC 5987 百分比解码：保留字面 `+`，避免被表单解码规则误转为空格。 */
    private fun percentDecodeUtf8(encoded: String): String =
        runCatching { URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8") }.getOrDefault(encoded)

    internal fun sanitizeFilename(raw: String): String {
        return raw
            .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(96)
            .trim()
            .trimEnd('.', ' ')
    }

    /** 兜底防 Windows 保留设备名（CON/NUL/AUX/PRN/COM1-9/LPT1-9）及截断尾随点号/空格。 */
    internal fun guardSafeBaseName(rawBase: String, fallback: String = "sniffer_item"): String {
        val trimmed = sanitizeFilename(rawBase).ifBlank { fallback }
        val firstSegment = trimmed.substringBefore('.').trim()
        return if (windowsReservedRegex.matches(firstSegment)) "_$trimmed" else trimmed
    }

    private fun extractExtension(nameOrPath: String?): String? {
        if (nameOrPath.isNullOrBlank()) return null
        val lastSeg = nameOrPath.substringAfterLast('/')
        val dot = lastSeg.lastIndexOf('.')
        if (dot <= 0 || dot >= lastSeg.lastIndex) return null
        val ext = lastSeg.substring(dot + 1).lowercase(Locale.ROOT)
        return ext.takeIf { it.length in 1..6 && it.all { c -> c.isLetterOrDigit() } }
    }

    private fun mimeToExtension(mime: String): String? = when (mime) {
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/x-matroska" -> "mkv"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/aac" -> "aac"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        "image/avif" -> "avif"
        "application/pdf" -> "pdf"
        "application/zip", "application/x-zip-compressed" -> "zip"
        else -> null
    }

    private fun matchesSuffix(host: String, suffix: String): Boolean =
        host == suffix || host.endsWith(".$suffix")
}
