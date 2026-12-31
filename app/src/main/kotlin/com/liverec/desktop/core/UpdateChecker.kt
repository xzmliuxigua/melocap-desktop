package com.liverec.desktop.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

internal const val DEFAULT_UPDATE_TITLE = "🎉 发现全新版本！"
private const val MAX_RELEASE_MESSAGE_CHARS = 2000

private val BARE_URL_REGEX = Regex(
    """(?i)https?://[^\s<>\]"'`^\\|{}\u00B7\u2014\u2018\u2019\u201C\u201D\u2026\u3000-\u303F\uFF00-\uFFEF]+""",
)
private val DOUBLE_UNDERSCORE_BOLD_REGEX = Regex("""__(.+?)__""")
private val LEADING_BULLET_REGEX = Regex("""^(?:[•·\-*>+]|\d+[.)、])\s*""")
private val HEADING_PREFIX_REGEX = Regex("""^#{1,6}\s+""")

/**
 * 更新弹窗中的一条可点击跳转链接。
 */
data class UpdateLink(
    val label: String,
    val url: String,
)

/**
 * 远程更新信息（兼容 GitHub Releases 与历史 `version.json`）。
 *
 * - [versionCode]：历史 `version.json` 比较字段（正整数，单调递增）；GitHub Release 为 `0`，改用 [versionName] 语义版本比较。
 * - [versionName]：展示给用户看的版本号（如 `v1.0.1`）。
 * - [downloadUrl]：发布页或下载页地址（GitHub Release 时优先使用）。
 * - [assetDownloadUrl]：直接指向 `.exe` 安装包的资源链接（仅作附加信息）。
 * - [minSupportedCode]：最低兼容版本；仅对 `versionCode > 0` 的配置生效。
 * - [links]：显式配置或从更新说明原文提取出的全部可点击链接列表。
 */
data class RemoteUpdateInfo(
    val versionCode: Int,
    val versionName: String = "",
    val title: String = DEFAULT_UPDATE_TITLE,
    val message: String = "",
    val videoUrl: String = "",
    val downloadUrl: String = "",
    val assetDownloadUrl: String = "",
    val minSupportedCode: Int = 1,
    val forceUpdate: Boolean = false,
    val links: List<UpdateLink> = emptyList(),
) {
    val primaryUrl: String
        get() = listOf(downloadUrl, videoUrl)
            .firstOrNull { isSafeHttpUrl(it) }
            ?: resolvedLinks().firstOrNull()?.url.orEmpty()
    val isDownloadAction: Boolean get() = isSafeHttpUrl(downloadUrl)

    fun resolvedLinks(): List<UpdateLink> = resolveUpdateLinks(
        explicitLinks = links,
        message = message,
        downloadUrl = downloadUrl,
        assetDownloadUrl = assetDownloadUrl,
        videoUrl = videoUrl,
    )
}

internal sealed interface UpdateMessageSegment {
    data class PlainText(val text: String) : UpdateMessageSegment
    data class Link(
        val displayText: String,
        val url: String,
        val explicitLabel: String? = null,
    ) : UpdateMessageSegment
}

private data class MarkdownLinkMatch(
    val range: IntRange,
    val label: String,
    val url: String,
)

/**
 * 扫描下一个 Markdown 链接 `[label](http(s)://...)`，支持 URL 内配对的圆括号（如 `Foo_(bar)`）。
 */
private fun findMarkdownLink(raw: String, startIndex: Int): MarkdownLinkMatch? {
    var cursor = startIndex
    while (cursor < raw.length) {
        val openBracket = raw.indexOf('[', cursor)
        if (openBracket < 0) return null
        val closeBracket = raw.indexOf(']', openBracket + 1)
        if (closeBracket < 0) return null

        val label = raw.substring(openBracket + 1, closeBracket)
        if ('\n' in label || '\r' in label || '[' in label) {
            cursor = openBracket + 1
            continue
        }
        if (closeBracket + 1 >= raw.length || raw[closeBracket + 1] != '(') {
            cursor = closeBracket + 1
            continue
        }

        val urlStart = closeBracket + 2
        if (!raw.startsWith("http://", startIndex = urlStart, ignoreCase = true) &&
            !raw.startsWith("https://", startIndex = urlStart, ignoreCase = true)
        ) {
            cursor = closeBracket + 1
            continue
        }

        var depth = 1
        var i = urlStart
        var valid = true
        while (i < raw.length && depth > 0) {
            val ch = raw[i]
            when {
                ch.isWhitespace() || ch == '\n' || ch == '\r' -> {
                    valid = false
                    break
                }
                ch == '(' -> depth++
                ch == ')' -> depth--
            }
            if (depth > 0) i++
        }
        if (valid && depth == 0 && i > urlStart) {
            val url = raw.substring(urlStart, i)
            return MarkdownLinkMatch(
                range = openBracket..i,
                label = label,
                url = url,
            )
        }
        cursor = openBracket + 1
    }
    return null
}

private fun stripMarkdownFormatting(text: String): String = text
    .replace(HEADING_PREFIX_REGEX, "")
    .replace("**", "")
    .replace("`", "")
    .replace(DOUBLE_UNDERSCORE_BOLD_REGEX, "$1")
    .trim()

/**
 * 仅允许安全的 `http://` 与 `https://` 且带有效主机名的地址。
 */
internal fun isSafeHttpUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    return runCatching {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase()
        (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)
}

private fun normalizeUrlKey(url: String): String {
    val trimmed = url.trim()
    return runCatching {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        val isDefaultPort = (scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443)
        val port = if (uri.port > 0 && !isDefaultPort) ":${uri.port}" else ""
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
        "$scheme://$host$port$path$query$fragment"
    }.getOrElse { trimmed.lowercase().trimEnd('/') }
}

private fun trimTrailingUrlPunctuation(rawUrl: String): Pair<String, String> {
    var end = rawUrl.length
    while (end > 0) {
        val ch = rawUrl[end - 1]
        val shouldTrim = when (ch) {
            '.', ',', ';', ':', '!', '?' -> true
            ')' -> countChar(rawUrl, end, ')') > countChar(rawUrl, end, '(')
            ']' -> countChar(rawUrl, end, ']') > countChar(rawUrl, end, '[')
            '}' -> countChar(rawUrl, end, '}') > countChar(rawUrl, end, '{')
            else -> false
        }
        if (shouldTrim) end-- else break
    }
    return rawUrl.substring(0, end) to rawUrl.substring(end)
}

private fun countChar(text: String, endExclusive: Int, target: Char): Int {
    var count = 0
    for (i in 0 until endExclusive) {
        if (text[i] == target) count++
    }
    return count
}

private fun MutableList<UpdateMessageSegment>.appendPlain(text: String) {
    if (text.isEmpty()) return
    val last = lastOrNull()
    if (last is UpdateMessageSegment.PlainText) {
        this[lastIndex] = UpdateMessageSegment.PlainText(last.text + text)
    } else {
        add(UpdateMessageSegment.PlainText(text))
    }
}

/**
 * 将更新说明原文切分为纯文本片段与可点击链接片段（同时支持 Markdown 链接与裸 HTTP(S) 网址）。
 * 若正文不包含任何有效链接，返回单元素 `[PlainText(raw)]`。
 */
internal fun parseUpdateMessageSegments(raw: String): List<UpdateMessageSegment> {
    if (raw.isEmpty()) return emptyList()
    val result = mutableListOf<UpdateMessageSegment>()
    var index = 0
    while (index < raw.length) {
        val mdMatch = findMarkdownLink(raw, index)
        val bareMatch = BARE_URL_REGEX.find(raw, index)
        val nextIsMarkdown = when {
            mdMatch == null -> false
            bareMatch == null -> true
            else -> mdMatch.range.first <= bareMatch.range.first
        }
        if (mdMatch == null && bareMatch == null) {
            result.appendPlain(raw.substring(index))
            break
        }
        if (nextIsMarkdown) {
            val match = mdMatch!!
            result.appendPlain(raw.substring(index, match.range.first))
            val label = match.label.trim()
            val url = match.url.trim()
            if (label.isNotEmpty() && isSafeHttpUrl(url)) {
                result += UpdateMessageSegment.Link(
                    displayText = label,
                    url = url,
                    explicitLabel = label,
                )
            } else {
                result.appendPlain(raw.substring(match.range.first, match.range.last + 1))
            }
            index = match.range.last + 1
        } else {
            val match = bareMatch!!
            result.appendPlain(raw.substring(index, match.range.first))
            val (cleanedUrl, trailing) = trimTrailingUrlPunctuation(match.value)
            if (isSafeHttpUrl(cleanedUrl)) {
                result += UpdateMessageSegment.Link(
                    displayText = cleanedUrl,
                    url = cleanedUrl,
                )
            } else {
                result.appendPlain(cleanedUrl)
            }
            result.appendPlain(trailing)
            index = match.range.last + 1
        }
    }
    return result
}

/**
 * 根据行前缀（如 `• 夸克：`）或常见域名推断链接按钮名称（默认简体中文）。
 */
internal fun inferUpdateLinkLabel(url: String, precedingLineText: String = ""): String {
    val trimmedBefore = precedingLineText.trimEnd()
    if ((trimmedBefore.endsWith(":") || trimmedBefore.endsWith("：")) &&
        !trimmedBefore.contains("http://", ignoreCase = true) &&
        !trimmedBefore.contains("https://", ignoreCase = true)
    ) {
        val candidate = stripMarkdownFormatting(
            trimmedBefore
                .dropLast(1)
                .trim()
                .replace(LEADING_BULLET_REGEX, "")
                .trim(),
        )
        if (candidate.length in 1..12) {
            return candidate
        }
    }

    val uri = runCatching { URI(url.trim()) }.getOrNull()
    val host = uri?.host?.lowercase().orEmpty()
    val path = uri?.rawPath?.lowercase().orEmpty()
    return when {
        host == "pan.quark.cn" || host.endsWith(".pan.quark.cn") -> "夸克网盘"
        host == "pan.baidu.com" || host == "yun.baidu.com" -> "百度网盘"
        host == "drive.uc.cn" -> "UC网盘"
        host == "123pan.com" || host.endsWith(".123pan.com") ||
            host == "123684.com" || host.endsWith(".123684.com") ||
            host == "123865.com" || host.endsWith(".123865.com") ||
            host == "123912.com" || host.endsWith(".123912.com") -> "123云盘"
        host == "space.bilibili.com" -> "B站主页"
        host == "bilibili.com" || host.endsWith(".bilibili.com") || host == "b23.tv" -> "B站视频"
        (host == "github.com" || host.endsWith(".github.com")) && path.contains("/releases") -> "GitHub 发布页"
        host == "github.com" || host.endsWith(".github.com") -> "GitHub 开源"
        else -> host.removePrefix("www.").ifBlank { "打开链接" }
    }
}

/**
 * 从更新说明原文中提取全部去重后的 HTTP(S) 链接。
 */
internal fun extractUpdateLinksFromText(raw: String): List<UpdateLink> {
    if (raw.isBlank()) return emptyList()
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<UpdateLink>()
    var currentLineText = ""
    for (segment in parseUpdateMessageSegments(raw)) {
        when (segment) {
            is UpdateMessageSegment.PlainText -> {
                currentLineText = if ('\n' in segment.text || '\r' in segment.text) {
                    segment.text.substringAfterLast('\n').substringAfterLast('\r')
                } else {
                    currentLineText + segment.text
                }
            }
            is UpdateMessageSegment.Link -> {
                val key = normalizeUrlKey(segment.url)
                if (seen.add(key)) {
                    val label = segment.explicitLabel?.let(::stripMarkdownFormatting)?.takeIf { it.isNotBlank() }
                        ?: inferUpdateLinkLabel(segment.url, currentLineText)
                    result += UpdateLink(label = label, url = segment.url)
                }
                currentLineText += segment.displayText
            }
        }
    }
    return result
}

/**
 * 合并显式链接、正文提取链接与发布元字段链接，过滤非法协议并按标准化 URL 去重。
 */
internal fun resolveUpdateLinks(
    explicitLinks: List<UpdateLink>,
    message: String,
    downloadUrl: String,
    assetDownloadUrl: String,
    videoUrl: String,
): List<UpdateLink> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<UpdateLink>()
    fun addIfValid(label: String, url: String) {
        val trimmedUrl = url.trim()
        if (!isSafeHttpUrl(trimmedUrl)) return
        val key = normalizeUrlKey(trimmedUrl)
        if (!seen.add(key)) return
        val safeLabel = label.trim().ifBlank { inferUpdateLinkLabel(trimmedUrl) }
        result += UpdateLink(label = safeLabel, url = trimmedUrl)
    }

    explicitLinks.forEach { addIfValid(it.label, it.url) }
    extractUpdateLinksFromText(message).forEach { addIfValid(it.label, it.url) }
    if (assetDownloadUrl.isNotBlank()) addIfValid("直接下载安装包", assetDownloadUrl)
    if (downloadUrl.isNotBlank()) addIfValid(inferUpdateLinkLabel(downloadUrl), downloadUrl)
    if (videoUrl.isNotBlank()) addIfValid(inferUpdateLinkLabel(videoUrl), videoUrl)
    return result
}

sealed interface UpdateCheckResult {
    data class HasUpdate(val info: RemoteUpdateInfo) : UpdateCheckResult
    data object AlreadyLatest : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

/**
 * 解析语义化版本号（如 `v1.0.1`、`1.2.0-beta.1` -> `[1, 0, 1]`）。
 */
internal fun parseSemVer(raw: String): List<Int>? {
    val cleaned = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .substringBefore('+')
        .trim()
    if (cleaned.isEmpty()) return null
    val parts = cleaned.split('.')
    if (parts.isEmpty() || parts.size > 4) return null
    val nums = ArrayList<Int>(parts.size)
    for (part in parts) {
        if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
        val n = part.toIntOrNull() ?: return null
        nums += n
    }
    return nums
}

/**
 * 比较两个语义化版本号；返回值 > 0 表示 [remote] 更新，== 0 表示一致，< 0 表示更旧，null 表示无法解析。
 */
internal fun compareSemVer(remote: String, current: String): Int? {
    val r = parseSemVer(remote) ?: return null
    val c = parseSemVer(current) ?: return null
    val maxLen = maxOf(r.size, c.size)
    for (i in 0 until maxLen) {
        val rv = r.getOrElse(i) { 0 }
        val cv = c.getOrElse(i) { 0 }
        if (rv != cv) return rv.compareTo(cv)
    }
    return 0
}

/**
 * 将 `major.minor.patch` 转为可持久化的单调递增整数，供静默弹窗「已提醒」去重使用。
 */
internal fun semVerToNotificationCode(versionName: String): Int {
    val parts = parseSemVer(versionName) ?: return 0
    val major = parts.getOrElse(0) { 0 }.coerceIn(0, 2000)
    val minor = parts.getOrElse(1) { 0 }.coerceIn(0, 999)
    val patch = parts.getOrElse(2) { 0 }.coerceIn(0, 999)
    return major * 1_000_000 + minor * 1_000 + patch
}

private fun stripMarkdownOutsideUrls(line: String): String {
    fun stripPlain(text: String): String = text
        .replace("**", "")
        .replace("`", "")
        .replace(DOUBLE_UNDERSCORE_BOLD_REGEX, "$1")

    val sb = StringBuilder(line.length)
    var index = 0
    while (index < line.length) {
        val mdMatch = findMarkdownLink(line, index)
        val bareMatch = BARE_URL_REGEX.find(line, index)
        val nextIsMarkdown = when {
            mdMatch == null -> false
            bareMatch == null -> true
            else -> mdMatch.range.first <= bareMatch.range.first
        }
        if (mdMatch == null && bareMatch == null) {
            sb.append(stripPlain(line.substring(index)))
            break
        }
        if (nextIsMarkdown) {
            val match = mdMatch!!
            sb.append(stripPlain(line.substring(index, match.range.first)))
            val cleanLabel = stripPlain(match.label)
            sb.append('[').append(cleanLabel).append("](").append(match.url).append(')')
            index = match.range.last + 1
        } else {
            val match = bareMatch!!
            sb.append(stripPlain(line.substring(index, match.range.first)))
            sb.append(match.value)
            index = match.range.last + 1
        }
    }
    return sb.toString()
}

/**
 * 在不切断任何 Markdown 链接或裸 HTTP(S) 网址的前提下截断文本，避免产生带 `…` 的坏链接。
 */
private fun truncateWithoutSplittingLinks(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    var cut = maxChars - 1
    var index = 0
    while (index < text.length && index < cut) {
        val mdMatch = findMarkdownLink(text, index)
        val bareMatch = BARE_URL_REGEX.find(text, index)
        val nextIsMarkdown = when {
            mdMatch == null -> false
            bareMatch == null -> true
            else -> mdMatch.range.first <= bareMatch.range.first
        }
        if (mdMatch == null && bareMatch == null) break
        val span = if (nextIsMarkdown) mdMatch!!.range else bareMatch!!.range
        if (span.first >= cut) break
        if (span.last + 1 > cut) {
            val lineStart = text.lastIndexOf('\n', span.first)
            cut = if (lineStart > 0) lineStart else span.first
            break
        }
        index = span.last + 1
    }
    return text.substring(0, cut).trimEnd() + "…"
}

private fun summarizeReleaseBody(raw: String): String {
    if (raw.isBlank()) return ""
    val lines = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .map { line ->
            stripMarkdownOutsideUrls(
                line.trim().replace(HEADING_PREFIX_REGEX, ""),
            )
        }
        .filter { it.isNotBlank() && !it.startsWith("---") }
    val joined = lines.joinToString("\n").trim()
    return truncateWithoutSplittingLinks(joined, MAX_RELEASE_MESSAGE_CHARS)
}

/**
 * 解析云端返回的 `version.json` 文本。
 *
 * 若 JSON 畸变或缺少有效的正整数 `versionCode`，返回 `null`。
 */
internal fun parseRemoteUpdateInfo(raw: String): RemoteUpdateInfo? {
    if (raw.isBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        val code = obj.optInt("versionCode", 0)
        if (code <= 0) return null
        val explicitLinks = mutableListOf<UpdateLink>()
        val linksArray = obj.optJSONArray("links")
        if (linksArray != null) {
            for (i in 0 until linksArray.length()) {
                val item = linksArray.optJSONObject(i) ?: continue
                val url = item.optString("url", "").trim()
                if (!isSafeHttpUrl(url)) continue
                val label = item.optString("label", "").trim().ifBlank { inferUpdateLinkLabel(url) }
                explicitLinks += UpdateLink(label = label, url = url)
            }
        }
        RemoteUpdateInfo(
            versionCode = code,
            versionName = obj.optString("versionName", "").trim(),
            title = obj.optString("title", "").trim().ifBlank { DEFAULT_UPDATE_TITLE },
            message = obj.optString("message", "").trim(),
            videoUrl = obj.optString("videoUrl", "").trim().takeIf(::isSafeHttpUrl).orEmpty(),
            downloadUrl = obj.optString("downloadUrl", "").trim().takeIf(::isSafeHttpUrl).orEmpty(),
            assetDownloadUrl = obj.optString("assetDownloadUrl", "").trim().takeIf(::isSafeHttpUrl).orEmpty(),
            minSupportedCode = obj.optInt("minSupportedCode", 1).coerceAtLeast(1),
            forceUpdate = obj.optBoolean("forceUpdate", false),
            links = explicitLinks,
        )
    }.getOrNull()
}

/**
 * 解析 GitHub Releases API (`releases/latest`) 响应 JSON。
 */
internal fun parseGitHubReleaseApi(
    raw: String,
    repoSlug: String = UpdateChecker.DEFAULT_GITHUB_REPO,
): RemoteUpdateInfo? {
    if (raw.isBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) return null
        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isBlank() || parseSemVer(tagName) == null) return null

        val releaseName = obj.optString("name", "").trim()
        val rawBody = obj.optString("body", "")
        val extractedLinks = extractUpdateLinksFromText(rawBody)
        val body = summarizeReleaseBody(rawBody)
        val htmlUrl = obj.optString("html_url", "").trim()
            .takeIf(::isSafeHttpUrl)
            ?: "https://github.com/$repoSlug/releases/tag/$tagName"

        var exeAssetUrl = ""
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim().lowercase()
                val dl = asset.optString("browser_download_url", "").trim()
                if (name.endsWith(".exe") && isSafeHttpUrl(dl)) {
                    exeAssetUrl = dl
                    break
                }
            }
        }

        RemoteUpdateInfo(
            versionCode = 0,
            versionName = tagName,
            title = releaseName.ifBlank { DEFAULT_UPDATE_TITLE },
            message = body,
            downloadUrl = htmlUrl,
            assetDownloadUrl = exeAssetUrl,
            links = extractedLinks,
        )
    }.getOrNull()
}

/**
 * 解析免 API 限流的 `github.com/<repo>/releases/latest` (`Accept: application/json`) 响应 JSON。
 */
internal fun parseGitHubLatestWebJson(
    raw: String,
    repoSlug: String = UpdateChecker.DEFAULT_GITHUB_REPO,
): RemoteUpdateInfo? {
    if (raw.isBlank()) return null
    return runCatching {
        val obj = JSONObject(raw)
        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isBlank() || parseSemVer(tagName) == null) return null
        RemoteUpdateInfo(
            versionCode = 0,
            versionName = tagName,
            title = DEFAULT_UPDATE_TITLE,
            message = "",
            downloadUrl = "https://github.com/$repoSlug/releases/tag/$tagName",
        )
    }.getOrNull()
}

/**
 * 轻量级无状态版本更新检查器。
 *
 * 默认先请求 GitHub Releases API 获取完整更新说明与安装包地址；
 * 若共享 IP 触发 API 限流（403/429）或超时，则自动回退至免限流的 `github.com/.../releases/latest` JSON 端点。
 * 遇断网、弱网或解析异常一律静默返回 [UpdateCheckResult.Failed]，不会中断软件运行。
 */
class UpdateChecker(
    private val client: OkHttpClient = defaultOkHttpClient,
) {

    fun evaluateUpdate(
        remoteInfo: RemoteUpdateInfo,
        currentVersionCode: Int,
        currentVersionName: String = AppVersion.NAME,
    ): UpdateCheckResult {
        if (remoteInfo.versionCode > 0) {
            return if (remoteInfo.versionCode > currentVersionCode) {
                val effectiveForce = remoteInfo.forceUpdate || currentVersionCode < remoteInfo.minSupportedCode
                UpdateCheckResult.HasUpdate(
                    if (effectiveForce != remoteInfo.forceUpdate) {
                        remoteInfo.copy(forceUpdate = effectiveForce)
                    } else {
                        remoteInfo
                    },
                )
            } else {
                UpdateCheckResult.AlreadyLatest
            }
        }

        val cmp = compareSemVer(remoteInfo.versionName, currentVersionName)
            ?: return UpdateCheckResult.Failed("版本配置解析失败")
        return if (cmp > 0) {
            UpdateCheckResult.HasUpdate(remoteInfo)
        } else {
            UpdateCheckResult.AlreadyLatest
        }
    }

    suspend fun checkForUpdate(
        url: String = DEFAULT_UPDATE_URL,
        currentVersionCode: Int,
        currentVersionName: String = AppVersion.NAME,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (url.isBlank()) {
            return@withContext UpdateCheckResult.Failed("未配置更新检查地址")
        }

        if (url == DEFAULT_UPDATE_URL) {
            val apiResult = fetchAndEvaluate(
                url = GITHUB_API_LATEST_URL,
                acceptHeader = "application/vnd.github+json",
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                parser = { body -> parseGitHubReleaseApi(body) },
            )
            if (apiResult !is UpdateCheckResult.Failed) {
                return@withContext apiResult
            }
            AppLog.w(TAG, "GitHub API 检查失败（${apiResult.reason}），正在回退免限流发布页接口…")
            val webResult = fetchAndEvaluate(
                url = GITHUB_WEB_LATEST_URL,
                acceptHeader = "application/json",
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                parser = { body -> parseGitHubLatestWebJson(body) },
            )
            return@withContext if (webResult !is UpdateCheckResult.Failed) webResult else apiResult
        }

        fetchAndEvaluate(
            url = url,
            acceptHeader = "application/json",
            currentVersionCode = currentVersionCode,
            currentVersionName = currentVersionName,
            parser = { body ->
                parseRemoteUpdateInfo(body)
                    ?: parseGitHubReleaseApi(body)
                    ?: parseGitHubLatestWebJson(body)
            },
        )
    }

    private fun fetchAndEvaluate(
        url: String,
        acceptHeader: String,
        currentVersionCode: Int,
        currentVersionName: String,
        parser: (String) -> RemoteUpdateInfo?,
    ): UpdateCheckResult {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", acceptHeader)
                .header("User-Agent", "MeloCap-Desktop/${AppVersion.NAME}")
                .header("Cache-Control", "no-cache")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    AppLog.w(TAG, "检查更新 HTTP 状态码异常：${response.code} ($url)")
                    return UpdateCheckResult.Failed("HTTP ${response.code}")
                }

                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return UpdateCheckResult.Failed("响应内容为空")
                }

                val remoteInfo = parser(body)
                    ?: return UpdateCheckResult.Failed("版本配置解析失败")

                return evaluateUpdate(remoteInfo, currentVersionCode, currentVersionName)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            AppLog.w(TAG, "检查更新网络请求失败：${e.message}")
            return UpdateCheckResult.Failed("网络请求失败")
        } catch (e: Exception) {
            AppLog.w(TAG, "检查更新异常：${e.message}")
            return UpdateCheckResult.Failed("检查更新异常")
        }
    }

    companion object {
        private const val TAG = "UpdateChecker"

        const val DEFAULT_GITHUB_REPO = "xzmliuxigua/melocap-desktop"
        const val GITHUB_REPO_PAGE = "https://github.com/$DEFAULT_GITHUB_REPO"
        const val GITHUB_RELEASES_PAGE = "https://github.com/$DEFAULT_GITHUB_REPO/releases"
        const val GITHUB_API_LATEST_URL = "https://api.github.com/repos/$DEFAULT_GITHUB_REPO/releases/latest"
        const val GITHUB_WEB_LATEST_URL = "https://github.com/$DEFAULT_GITHUB_REPO/releases/latest"
        const val DEFAULT_UPDATE_URL = GITHUB_API_LATEST_URL

        private val defaultOkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
