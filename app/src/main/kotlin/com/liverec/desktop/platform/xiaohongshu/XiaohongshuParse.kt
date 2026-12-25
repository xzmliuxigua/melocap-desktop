package com.liverec.desktop.platform.xiaohongshu

import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.StreamFormat
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.platform.extractBalancedJsObject
import com.liverec.desktop.platform.sanitizeJsObjectLiterals
import org.json.JSONArray
import org.json.JSONObject
import java.util.regex.Pattern

internal const val XHS_LEVEL_4K = 120
internal const val XHS_LEVEL_2K = 110
internal const val XHS_LEVEL_ORIGIN = 100
internal const val XHS_LEVEL_BLUERAY = 80
internal const val XHS_LEVEL_UHD = 60
internal const val XHS_LEVEL_HD = 40
internal const val XHS_LEVEL_SD = 20
internal const val XHS_LEVEL_SMOOTH = 10

internal val XHS_QUALITY_LADDER: List<QualityOption> = listOf(
    QualityOption(XHS_LEVEL_4K, "4K"),
    QualityOption(XHS_LEVEL_2K, "2K"),
    QualityOption(XHS_LEVEL_ORIGIN, "原画"),
    QualityOption(XHS_LEVEL_BLUERAY, "蓝光"),
    QualityOption(XHS_LEVEL_UHD, "超清"),
    QualityOption(XHS_LEVEL_HD, "高清"),
    QualityOption(XHS_LEVEL_SD, "标清"),
    QualityOption(XHS_LEVEL_SMOOTH, "流畅"),
)

internal enum class XhsCodec {
    H264,
    H265,
    AV1,
}

internal data class XhsStreamCandidate(
    val url: String,
    val format: StreamFormat,
    val codec: XhsCodec,
    val level: Int,
    val qualityLabel: String?,
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Long = 0L,
    val isBackup: Boolean = false,
) {
    val pixelArea: Long get() = width.toLong() * height.toLong()
    val formatPriority: Int get() = if (format == StreamFormat.FLV) 2 else 1
    val codecPriority: Int
        get() = when (codec) {
            XhsCodec.H264 -> 2
            XhsCodec.H265 -> 1
            XhsCodec.AV1 -> 0
        }
    val urlPriority: Int get() = if (!isBackup) 2 else 1
}

private val XHS_LIVESTREAM_PATH_PATTERN = Pattern.compile("""/livestream(?:/[^/?#]+)*/([^/?#]+)""")
private val XHS_ROOM_ID_PARAM_PATTERN = Pattern.compile("""[?&]room_id=([^&#]+)""")
private val XHS_STATE_MARKER = Regex("""window\.__INITIAL_STATE__\s*=\s*\{""")
private val XHS_SHORT_LINK_PATTERN = Regex(
    """(?:https?://)?(?:[A-Za-z0-9-]+\.)*xhslink\.com/[A-Za-z0-9_/?=&%.-]+""",
    RegexOption.IGNORE_CASE,
)
private val XHS_RESOLUTION_PATTERN = Regex("""(\d{3,4})\s*[xX*×]\s*(\d{3,4})""")
private val XHS_ASCII_TOKEN_SPLIT = Regex("""[^a-z0-9]+""")

internal val XHS_CANDIDATE_ORDER: Comparator<XhsStreamCandidate> =
    compareByDescending<XhsStreamCandidate> { it.level }
        .thenByDescending { it.pixelArea }
        .thenByDescending { it.bitrate }
        .thenByDescending { it.formatPriority }
        .thenByDescending { it.codecPriority }
        .thenByDescending { it.urlPriority }

/**
 * 小红书直播取流的真实数据在 SSR 页面的 `window.__INITIAL_STATE__` 里。
 *
 * 早年接的 `redelight.cn/api/.../share_info` 是第三方站点，需要登录态，
 * 一直返回 `{"code":-101,"msg":"无登录信息"}` —— 那个接口从来没能用过。
 * 现在改成直接抓直播间页面的 SSR 数据，不需要任何登录。
 *
 * 实测页面结构（2026-10-31）：
 * ```
 * liveStream.pageStatus = "success" | "error"
 * liveStream.roomData.roomInfo.pullConfig = "{\"h264\":[{\"master_url\":\"...\"}]}"
 * liveStream.roomData.roomInfo.roomTitle / .roomId / .status
 * liveStream.roomData.hostInfo.nickName
 * ```
 * 未开播时 `pageStatus="error"`、`roomData.roomInfo` 缺失。
 */

fun isXhsShortLink(input: String): Boolean {
    val trimmed = input.trim()
    return trimmed.contains("xhslink.com", ignoreCase = true)
}

/**
 * 从分享文案或输入串中提取干净的小红书短链 URL；若缺协议前缀则补 `https://`。
 */
fun extractXhsShortUrl(input: String): String? {
    val raw = XHS_SHORT_LINK_PATTERN.find(input.trim())?.value ?: return null
    val clean = raw.trimEnd('.', ',', ';', ':', '!', '?', '\'', '"', ')', ']', '}')
    if (!clean.contains('/')) return null
    return if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        clean
    } else {
        "https://$clean"
    }
}

fun extractXhsRoomId(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    // 短链本身无法静态正则取到真实 roomId，必须先跟随重定向。
    if (isXhsShortLink(trimmed)) return null

    // 1. 从 URL 路径提取，如 /livestream/{shareId}/{roomId} 或 /livestream/{roomId}
    // 注意：路径里可能有 shareId 那一段，取**最后**一段才是 roomId。
    val pathMatcher = XHS_LIVESTREAM_PATH_PATTERN.matcher(trimmed)
    var lastPathId: String? = null
    while (pathMatcher.find()) {
        val id = pathMatcher.group(1)
        if (!id.isNullOrBlank()) lastPathId = id
    }
    if (lastPathId != null) return lastPathId

    // 2. 从 Query 参数提取，如 ?room_id={roomId}
    val paramMatcher = XHS_ROOM_ID_PARAM_PATTERN.matcher(trimmed)
    if (paramMatcher.find()) {
        val id = paramMatcher.group(1)
        if (!id.isNullOrBlank()) return id
    }

    // 3. 包含 / 或 ? 但没匹配上，说明不是可识别的直播间 URL
    if (trimmed.contains("/") || trimmed.contains("?")) return null

    // 4. 纯 ID
    if (trimmed.matches(Regex("^[a-zA-Z0-9_-]{4,64}$"))) return trimmed

    return null
}

/**
 * 从 SSR 页面 HTML 里抽出 `window.__INITIAL_STATE__` 对象。
 *
 * 那个对象是 JS 字面量而非严格 JSON：里面会有裸 `undefined`，
 * 直接喂给 `JSONObject` 会炸。这里先做最小替换。
 */
fun extractXhsInitialState(html: String): JSONObject? {
    val match = XHS_STATE_MARKER.find(html) ?: return null
    val braceAt = match.range.last
    val raw = extractBalancedJsObject(html, braceAt) ?: return null
    val normalized = sanitizeJsObjectLiterals(raw)
    return runCatching { JSONObject(normalized) }.getOrNull()
}

/**
 * 从 SSR 页面解析直播流。未开播 / 页面无效一律返回 null。
 */
fun parseXhsPageStream(html: String, roomId: String, quality: Int? = null): StreamInfo? {
    val root = extractXhsInitialState(html) ?: return null
    val live = root.optJSONObject("liveStream") ?: return null

    // pageStatus 是「页面本身是否取到直播间」；liveStatus 是「直播业务状态」。
    // 实测未开播时 pageStatus=error 且 roomData 缺失。
    if (live.optString("pageStatus") == "error") return null

    val roomData = live.optJSONObject("roomData") ?: return null
    val roomInfo = roomData.optJSONObject("roomInfo") ?: return null

    val picked = pickXhsStreamCandidate(extractXhsStreamCandidates(roomInfo), quality) ?: return null

    val hostInfo = roomData.optJSONObject("hostInfo")
    val anchorName = hostInfo?.optString("nickName")?.takeIf { it.isNotBlank() }
        ?: "小红书主播"

    val roomTitle = roomInfo.optString("roomTitle").takeIf { it.isNotBlank() } ?: anchorName

    val resolvedRoomId = roomInfo.optString("roomId").takeIf { it.isNotBlank() }
        ?: extractXhsRoomId(roomId)
        ?: roomId
    val referer = if (resolvedRoomId.startsWith("http://", ignoreCase = true) ||
        resolvedRoomId.startsWith("https://", ignoreCase = true)
    ) {
        "https://www.xiaohongshu.com/"
    } else {
        "https://www.xiaohongshu.com/livestream/$resolvedRoomId"
    }

    return StreamInfo(
        url = picked.url,
        format = picked.format,
        headers = mapOf(
            "User-Agent" to XHS_MOBILE_UA,
            "Referer" to referer,
        ),
        qualityLabel = picked.qualityLabel,
        roomTitle = roomTitle,
        anchorName = anchorName,
    )
}

/**
 * 全量解析 `pullConfig` 中的 `h264`、`h265`/`hevc`、`av1` 以及顶层 `flv`/`hls` 候选流。
 *
 * 读取 `quality_type_name`、`quality_type`、分辨率（`width`/`height`）、`bitrate`/`video_bitrate`
 * 与 `master_url`/`masterUrl`/`backup_url` 等字段；排序交由 [pickXhsStreamCandidate] 统一决策。
 */
internal fun extractXhsStreamCandidates(roomInfo: JSONObject): List<XhsStreamCandidate> {
    val pullConfig: JSONObject = roomInfo.optJSONObject("pullConfig")
        ?: roomInfo.optString("pullConfig").takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()
        }
        ?: return emptyList()

    val rootWidth = pullConfig.optPositiveInt("width", "video_width", "videoWidth")
    val rootHeight = pullConfig.optPositiveInt("height", "video_height", "videoHeight")

    val out = ArrayList<XhsStreamCandidate>()

    val codecContainers: List<Pair<String, XhsCodec>> = listOf(
        "h264" to XhsCodec.H264,
        "avc" to XhsCodec.H264,
        "h265" to XhsCodec.H265,
        "hevc" to XhsCodec.H265,
        "av1" to XhsCodec.AV1,
    )
    for ((key, codec) in codecContainers) {
        val node = pullConfig.opt(key) ?: continue
        collectXhsContainerCandidates(
            node = node,
            defaultCodec = codec,
            defaultFormatHint = null,
            rootWidth = rootWidth,
            rootHeight = rootHeight,
            out = out,
        )
    }

    val formatContainers: List<Pair<String, StreamFormat>> = listOf(
        "flv" to StreamFormat.FLV,
        "hls" to StreamFormat.TS,
    )
    for ((key, fmtHint) in formatContainers) {
        val node = pullConfig.opt(key) ?: continue
        collectXhsContainerCandidates(
            node = node,
            defaultCodec = XhsCodec.H264,
            defaultFormatHint = fmtHint,
            rootWidth = rootWidth,
            rootHeight = rootHeight,
            out = out,
        )
    }

    return out.sortedWith(XHS_CANDIDATE_ORDER).distinctBy { it.url }
}

/**
 * 从候选流中按档位、分辨率像素面积与码率降序择优；同一档位内再优先 FLV > HLS 与 H.264 > H.265。
 *
 * 录制管道（含 `StreamFormat.TS` 的 FFmpeg `-c copy -f flv` 转发）均输出 FLV 容器，
 * 与 B站 `isFlvMuxCompatibleCodec` 保持一致，过滤不兼容 FLV 封装的 `av1` 流以确保录制安全。
 */
internal fun pickXhsStreamCandidate(
    candidates: List<XhsStreamCandidate>,
    requested: Int? = null,
): XhsStreamCandidate? {
    val usable = candidates.filter { it.codec != XhsCodec.AV1 }
    if (usable.isEmpty()) return null

    if (requested == null || requested == QUALITY_AUTO || requested <= 0) {
        return usable.sortedWith(XHS_CANDIDATE_ORDER).firstOrNull()
    }

    val leveled = usable.filter { it.level > 0 }
    if (leveled.isEmpty()) {
        return usable.sortedWith(XHS_CANDIDATE_ORDER).firstOrNull()
    }

    val exact = leveled.filter { it.level == requested }
    if (exact.isNotEmpty()) {
        return exact.sortedWith(XHS_CANDIDATE_ORDER).first()
    }

    val targetLevel = leveled.filter { it.level <= requested }.maxOfOrNull { it.level }
        ?: leveled.minOf { it.level }
    return leveled.filter { it.level == targetLevel }.sortedWith(XHS_CANDIDATE_ORDER).first()
}

private fun collectXhsContainerCandidates(
    node: Any,
    defaultCodec: XhsCodec,
    defaultFormatHint: StreamFormat?,
    rootWidth: Int,
    rootHeight: Int,
    out: MutableList<XhsStreamCandidate>,
) {
    when (node) {
        is JSONArray -> {
            for (i in 0 until node.length()) {
                val item = node.opt(i) ?: continue
                when (item) {
                    is JSONObject -> collectXhsItemCandidates(
                        item = item,
                        defaultCodec = defaultCodec,
                        defaultFormatHint = defaultFormatHint,
                        fallbackQualityKey = null,
                        rootWidth = rootWidth,
                        rootHeight = rootHeight,
                        out = out,
                    )
                    is String -> item.trim().takeIf { it.isNotEmpty() }?.let { url ->
                        out += buildSimpleXhsCandidate(
                            url = url,
                            codec = defaultCodec,
                            formatHint = defaultFormatHint,
                            fallbackQualityKey = null,
                            rootWidth = rootWidth,
                            rootHeight = rootHeight,
                            isBackup = false,
                        )
                    }
                }
            }
        }
        is JSONObject -> {
            if (looksLikeStreamItem(node)) {
                collectXhsItemCandidates(
                    item = node,
                    defaultCodec = defaultCodec,
                    defaultFormatHint = defaultFormatHint,
                    fallbackQualityKey = null,
                    rootWidth = rootWidth,
                    rootHeight = rootHeight,
                    out = out,
                )
            } else {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val qualityKey = keys.next()
                    val value = node.opt(qualityKey) ?: continue
                    when (value) {
                        is JSONObject -> collectXhsItemCandidates(
                            item = value,
                            defaultCodec = defaultCodec,
                            defaultFormatHint = defaultFormatHint,
                            fallbackQualityKey = qualityKey,
                            rootWidth = rootWidth,
                            rootHeight = rootHeight,
                            out = out,
                        )
                        is JSONArray -> {
                            for (i in 0 until value.length()) {
                                val sub = value.optJSONObject(i) ?: continue
                                collectXhsItemCandidates(
                                    item = sub,
                                    defaultCodec = defaultCodec,
                                    defaultFormatHint = defaultFormatHint,
                                    fallbackQualityKey = qualityKey,
                                    rootWidth = rootWidth,
                                    rootHeight = rootHeight,
                                    out = out,
                                )
                            }
                        }
                        is String -> value.trim().takeIf { it.isNotEmpty() }?.let { url ->
                            out += buildSimpleXhsCandidate(
                                url = url,
                                codec = defaultCodec,
                                formatHint = defaultFormatHint,
                                fallbackQualityKey = qualityKey,
                                rootWidth = rootWidth,
                                rootHeight = rootHeight,
                                isBackup = false,
                            )
                        }
                    }
                }
            }
        }
        is String -> node.trim().takeIf { it.isNotEmpty() }?.let { url ->
            out += buildSimpleXhsCandidate(
                url = url,
                codec = defaultCodec,
                formatHint = defaultFormatHint,
                fallbackQualityKey = null,
                rootWidth = rootWidth,
                rootHeight = rootHeight,
                isBackup = false,
            )
        }
    }
}

private fun looksLikeStreamItem(obj: JSONObject): Boolean =
    XHS_STREAM_URL_KEYS.any { key ->
        val v = obj.opt(key)
        (v is String && v.isNotBlank()) || (v is JSONArray && v.length() > 0)
    }

private val XHS_STREAM_URL_KEYS = listOf(
    "master_url", "masterUrl",
    "backup_url", "backupUrl", "backup_urls", "backupUrls",
    "flv_url", "flvUrl", "flv",
    "hls_url", "hlsUrl", "hls", "m3u8_url", "m3u8Url",
    "url", "play_url", "playUrl",
)

private fun collectXhsItemCandidates(
    item: JSONObject,
    defaultCodec: XhsCodec,
    defaultFormatHint: StreamFormat?,
    fallbackQualityKey: String?,
    rootWidth: Int,
    rootHeight: Int,
    out: MutableList<XhsStreamCandidate>,
) {
    val codec = parseXhsItemCodec(item) ?: defaultCodec
    val itemFormatHint = parseXhsFormatHint(
        item.optNonBlankString("format", "protocol", "stream_type", "streamType"),
    ) ?: defaultFormatHint

    val qualityTypeName = item.optNonBlankString(
        "quality_type_name", "qualityTypeName", "stream_desc", "streamDesc", "desc", "name", "label",
    )
    val qualityType = item.optRawScalarString("quality_type", "qualityType", "quality", "vbitrate_type")
        ?: fallbackQualityKey?.trim()?.takeIf { it.isNotEmpty() }

    val (width, height) = extractXhsResolution(item)
    val bitrate = item.optPositiveLong(
        "bitrate", "video_bitrate", "videoBitrate", "avg_bitrate", "avgBitrate", "bandwidth", "vbitrate",
    )
    val (level, qualityLabel) = resolveXhsQuality(
        qualityTypeName = qualityTypeName,
        qualityType = qualityType,
        width = width,
        height = height,
        rootWidth = rootWidth,
        rootHeight = rootHeight,
    )

    val urls = extractXhsItemUrls(item)
    for (entry in urls) {
        val format = inferXhsStreamFormat(entry.url, entry.formatHint ?: itemFormatHint)
        out += XhsStreamCandidate(
            url = entry.url,
            format = format,
            codec = codec,
            level = level,
            qualityLabel = qualityLabel,
            width = width,
            height = height,
            bitrate = bitrate,
            isBackup = entry.isBackup,
        )
    }
}

private fun buildSimpleXhsCandidate(
    url: String,
    codec: XhsCodec,
    formatHint: StreamFormat?,
    fallbackQualityKey: String?,
    rootWidth: Int,
    rootHeight: Int,
    isBackup: Boolean,
): XhsStreamCandidate {
    val (level, label) = resolveXhsQuality(
        qualityTypeName = null,
        qualityType = fallbackQualityKey,
        width = 0,
        height = 0,
        rootWidth = rootWidth,
        rootHeight = rootHeight,
    )
    return XhsStreamCandidate(
        url = url,
        format = inferXhsStreamFormat(url, formatHint),
        codec = codec,
        level = level,
        qualityLabel = label,
        isBackup = isBackup,
    )
}

private data class ExtractedXhsUrl(
    val url: String,
    val formatHint: StreamFormat?,
    val isBackup: Boolean,
)

private fun extractXhsItemUrls(item: JSONObject): List<ExtractedXhsUrl> {
    val result = ArrayList<ExtractedXhsUrl>(4)
    val seen = LinkedHashSet<String>()

    fun addUrl(raw: String?, formatHint: StreamFormat?, isBackup: Boolean) {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || !seen.add(clean)) return
        result += ExtractedXhsUrl(clean, formatHint, isBackup)
    }

    fun addFromValue(value: Any?, formatHint: StreamFormat?, isBackup: Boolean) {
        when (value) {
            is String -> addUrl(value, formatHint, isBackup)
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    addUrl(value.optString(i), formatHint, isBackup)
                }
            }
            is JSONObject -> {
                addFromValue(value.opt("master_url"), formatHint, isBackup)
                addFromValue(value.opt("masterUrl"), formatHint, isBackup)
                addFromValue(value.opt("url"), formatHint, isBackup)
                addFromValue(value.opt("backup_url"), formatHint, true)
                addFromValue(value.opt("backupUrl"), formatHint, true)
                addFromValue(value.opt("backup_urls"), formatHint, true)
                addFromValue(value.opt("backupUrls"), formatHint, true)
            }
        }
    }

    addFromValue(item.opt("master_url"), null, false)
    addFromValue(item.opt("masterUrl"), null, false)
    addFromValue(item.opt("flv_url"), StreamFormat.FLV, false)
    addFromValue(item.opt("flvUrl"), StreamFormat.FLV, false)
    addFromValue(item.opt("flv"), StreamFormat.FLV, false)
    addFromValue(item.opt("hls_url"), StreamFormat.TS, false)
    addFromValue(item.opt("hlsUrl"), StreamFormat.TS, false)
    addFromValue(item.opt("hls"), StreamFormat.TS, false)
    addFromValue(item.opt("m3u8_url"), StreamFormat.TS, false)
    addFromValue(item.opt("m3u8Url"), StreamFormat.TS, false)
    addFromValue(item.opt("url"), null, false)
    addFromValue(item.opt("play_url"), null, false)
    addFromValue(item.opt("playUrl"), null, false)

    addFromValue(item.opt("backup_url"), null, true)
    addFromValue(item.opt("backupUrl"), null, true)
    addFromValue(item.opt("backup_urls"), null, true)
    addFromValue(item.opt("backupUrls"), null, true)

    return result
}

private fun parseXhsItemCodec(item: JSONObject): XhsCodec? {
    val raw = item.optNonBlankString("codec", "video_codec", "videoCodec", "codec_name", "codecName", "vcodec")
        ?.lowercase()
        ?: return null
    return when {
        "av1" in raw || "av01" in raw -> XhsCodec.AV1
        "265" in raw || "hevc" in raw || "hvc1" in raw || "hev1" in raw -> XhsCodec.H265
        "264" in raw || "avc" in raw -> XhsCodec.H264
        else -> null
    }
}

private fun parseXhsFormatHint(raw: String?): StreamFormat? {
    val lower = raw?.trim()?.lowercase() ?: return null
    return when {
        "m3u8" in lower || "hls" in lower || lower == "ts" -> StreamFormat.TS
        "flv" in lower -> StreamFormat.FLV
        else -> null
    }
}

private fun inferXhsStreamFormat(url: String, hint: StreamFormat?): StreamFormat {
    val path = url.substringBefore('?').substringBefore('#')
    if (path.contains(".m3u8", ignoreCase = true)) return StreamFormat.TS
    if (path.contains(".flv", ignoreCase = true)) return StreamFormat.FLV
    if (hint != null) return hint
    return if (url.contains(".m3u8", ignoreCase = true)) StreamFormat.TS else StreamFormat.FLV
}

private fun extractXhsResolution(item: JSONObject): Pair<Int, Int> {
    val w = item.optPositiveInt("width", "video_width", "videoWidth")
    val h = item.optPositiveInt("height", "video_height", "videoHeight")
    if (w > 0 && h > 0) return w to h

    val resStr = item.optNonBlankString("resolution", "video_size", "size_str")
    if (resStr != null) {
        val m = XHS_RESOLUTION_PATTERN.find(resStr)
        if (m != null) {
            val pw = m.groupValues[1].toIntOrNull() ?: 0
            val ph = m.groupValues[2].toIntOrNull() ?: 0
            if (pw > 0 && ph > 0) return pw to ph
        }
    }
    return w to h
}

internal fun resolveXhsQuality(
    qualityTypeName: String?,
    qualityType: String?,
    width: Int,
    height: Int,
    rootWidth: Int = 0,
    rootHeight: Int = 0,
): Pair<Int, String?> {
    val fromName = parseXhsTierFromText(qualityTypeName)
    val fromType = parseXhsTierFromText(qualityType)
    val parsedTier = fromName ?: fromType

    val level = parsedTier?.first ?: inferXhsLevelFromDimensions(width, height)
    val label = qualityTypeName?.trim()?.takeIf { it.isNotEmpty() }
        ?: parsedTier?.second
        ?: formatXhsDimensionLabel(width, height)
        ?: formatXhsDimensionLabel(rootWidth, rootHeight)
        ?: qualityType?.trim()?.takeIf { it.isNotEmpty() }

    return level to label
}

private fun parseXhsTierFromText(raw: String?): Pair<Int, String>? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val lower = text.lowercase()
    val tokens = XHS_ASCII_TOKEN_SPLIT.split(lower).filterTo(HashSet()) { it.isNotEmpty() }

    return when {
        "4k" in tokens || "uhd4k" in tokens || "2160" in lower || "uhd_4k" in lower ->
            XHS_LEVEL_4K to "4K"
        "2k" in tokens || "1440" in lower || "wqhd" in tokens || "qhd" in tokens ->
            XHS_LEVEL_2K to "2K"
        "原画" in text || "原畫" in text || "臻彩" in text ||
            "origin" in tokens || "original" in tokens || "source" in tokens ||
            "raw" in tokens || "master" in tokens ->
            XHS_LEVEL_ORIGIN to "原画"
        "蓝光" in text || "藍光" in text || "1080" in lower ||
            "bluray" in tokens || "blueray" in tokens || "blue_ray" in lower ||
            "fhd" in tokens || "fullhd" in tokens || "full_hd" in lower ->
            XHS_LEVEL_BLUERAY to "蓝光"
        "超清" in text || "720" in lower ||
            "super" in tokens || "superhd" in tokens || "super_hd" in lower ||
            "uhd" in tokens || "hd1" in tokens ->
            XHS_LEVEL_UHD to "超清"
        "高清" in text || "540" in lower ||
            "hd" in tokens || "high" in tokens || "sd2" in tokens ->
            XHS_LEVEL_HD to "高清"
        "标清" in text || "標清" in text || "480" in lower ||
            "sd" in tokens || "standard" in tokens || "sd1" in tokens ||
            "normal" in tokens || "mid" in tokens || "medium" in tokens ->
            XHS_LEVEL_SD to "标清"
        "流畅" in text || "流暢" in text || "极速" in text || "省流" in text || "360" in lower ||
            "ld" in tokens || "low" in tokens || "smooth" in tokens ||
            "fluency" in tokens || "fluent" in tokens ->
            XHS_LEVEL_SMOOTH to "流畅"
        else -> null
    }
}

private fun inferXhsLevelFromDimensions(width: Int, height: Int): Int {
    val shortSide = when {
        width > 0 && height > 0 -> minOf(width, height)
        width > 0 -> width
        height > 0 -> height
        else -> 0
    }
    return when {
        shortSide >= 2160 -> XHS_LEVEL_4K
        shortSide >= 1440 -> XHS_LEVEL_2K
        shortSide >= 1080 -> XHS_LEVEL_BLUERAY
        shortSide >= 720 -> XHS_LEVEL_UHD
        shortSide >= 540 -> XHS_LEVEL_HD
        shortSide >= 480 -> XHS_LEVEL_SD
        shortSide > 0 -> XHS_LEVEL_SMOOTH
        else -> 0
    }
}

private fun formatXhsDimensionLabel(width: Int, height: Int): String? {
    val shortSide = when {
        width > 0 && height > 0 -> minOf(width, height)
        width > 0 -> width
        height > 0 -> height
        else -> 0
    }
    return when {
        shortSide >= 2160 -> "4K"
        shortSide >= 1440 -> "2K"
        shortSide > 0 -> "${shortSide}P"
        else -> null
    }
}

private fun JSONObject.optNonBlankString(vararg keys: String): String? {
    for (k in keys) {
        if (isNull(k)) continue
        val v = optString(k).trim()
        if (v.isNotEmpty()) return v
    }
    return null
}

private fun JSONObject.optRawScalarString(vararg keys: String): String? {
    for (k in keys) {
        if (isNull(k)) continue
        val v = opt(k) ?: continue
        if (v is JSONObject || v is JSONArray) continue
        val text = v.toString().trim()
        if (text.isNotEmpty()) return text
    }
    return null
}

private fun JSONObject.optPositiveInt(vararg keys: String): Int {
    for (k in keys) {
        if (isNull(k)) continue
        val v = opt(k) ?: continue
        val parsed = when (v) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull() ?: 0
            else -> 0
        }
        if (parsed > 0) return parsed
    }
    return 0
}

private fun JSONObject.optPositiveLong(vararg keys: String): Long {
    for (k in keys) {
        if (isNull(k)) continue
        val v = opt(k) ?: continue
        val parsed = when (v) {
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull() ?: 0L
            else -> 0L
        }
        if (parsed > 0L) return parsed
    }
    return 0L
}

/** 抓 SSR 页面时用的 UA。桌面 UA 会拿到空壳 SPA，必须用移动端 UA。 */
internal const val XHS_MOBILE_UA =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
