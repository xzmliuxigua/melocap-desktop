package com.liverec.desktop.sniffer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 无本机 Edge/Chrome 时的轻量静态网页资源提取兜底：
 * 解析 HTML 中的 `<video>/<audio>/<source>/<img>/<a href>`、`srcset` 及内联脚本中的显式媒体链接。
 */
object WebPageHtmlFallback {

    private const val MAX_HTML_BYTES = 4 * 1024 * 1024
    private const val MAX_RAW_CANDIDATES = 4000
    private const val MAX_EXTRACTED_MEDIA = 200
    private const val MAX_INLINE_URL_PATH_TOKENS = 512
    private const val MAX_INLINE_URL_QUERY_TOKENS = 512

    private val attrUrlRegex = Regex(
        """(?i)\b(?:src|data-src|data-original|poster|href)\s*+=\s*+(?:"([^"\r\n]{1,2048}+)"|'([^'\r\n]{1,2048}+)'|([^\s"'=<>`]{1,2048}+))""",
    )
    private val srcsetRegex = Regex(
        """(?i)\bsrcset\s*+=\s*+(?:"([^"\r\n]{1,8192}+)"|'([^'\r\n]{1,8192}+)')""",
    )
    private val srcsetWhitespaceRegex = Regex("""\s+""")
    private val srcsetDescriptorRegex = Regex("""^\d+(?:\.\d+)?[wx],?$""")
    private val staticNonMediaExtensions = setOf(
        "js", "mjs", "cjs", "css", "svg", "ico", "html", "htm", "xhtml",
        "map", "woff", "woff2", "ttf", "otf", "eot",
    )

    internal fun parseSrcsetUrls(srcset: String): List<String> {
        return srcset.split(srcsetWhitespaceRegex).mapNotNull { token ->
            if (srcsetDescriptorRegex.matches(token)) {
                null
            } else {
                token.trimEnd(',').takeIf { it.isNotBlank() }
            }
        }
    }

    private fun isAsciiWhitespace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C'

    private fun inlineUrlTokenLength(text: String, index: Int, end: Int): Int {
        val c = text[index]
        if (c == '\\') {
            if (index + 1 < end && text[index + 1] == '/') return 2
            if (index + 6 <= end && (
                    text.regionMatches(index, "\\u002f", 0, 6, ignoreCase = true) ||
                        text.regionMatches(index, "\\u0026", 0, 6, ignoreCase = true)
                    )
            ) {
                return 6
            }
            return 0
        }
        if (isAsciiWhitespace(c) || c == '"' || c == '\'' || c == '<' || c == '>' || c == ')') {
            return 0
        }
        // 与 Java 7+ 正则一致：将 UTF-16 代理对视作单个 token，避免 512 上限处截断出孤立代理字符。
        if (Character.isHighSurrogate(c) && index + 1 < end && Character.isLowSurrogate(text[index + 1])) {
            return 2
        }
        return 1
    }

    private fun slashTokenLength(text: String, index: Int, end: Int): Int {
        if (index >= end) return 0
        val c = text[index]
        if (c == '/') return 1
        if (c == '\\') {
            if (index + 1 < end && text[index + 1] == '/') return 2
            if (index + 6 <= end && text.regionMatches(index, "\\u002f", 0, 6, ignoreCase = true)) return 6
        }
        return 0
    }

    /** 匹配 `(?i)https?:(?:\\/|\\u002f|/){2}`，返回 token 数（7 或 8）或 0。 */
    private fun matchSchemePrefixTokens(text: String, index: Int, end: Int): Int {
        if (index + 7 > end || !text.regionMatches(index, "http", 0, 4, ignoreCase = true)) return 0
        var p = index + 4
        val hasS = p < end && (text[p] == 's' || text[p] == 'S')
        if (hasS) p++
        if (p >= end || text[p] != ':') return 0
        p++
        val s1 = slashTokenLength(text, p, end)
        if (s1 == 0) return 0
        p += s1
        val s2 = slashTokenLength(text, p, end)
        if (s2 == 0) return 0
        return if (hasS) 8 else 7
    }

    /** 匹配内联媒体扩展名，返回结束下标（不含）或 -1。 */
    private fun matchInlineMediaExtEnd(text: String, dotIndex: Int, end: Int): Int {
        val p = dotIndex + 1
        if (p + 2 > end) return -1
        fun has(ext: String): Boolean =
            p + ext.length <= end && text.regionMatches(p, ext, 0, ext.length, ignoreCase = true)
        return when (text[p].lowercaseChar()) {
            'f' -> when {
                has("flac") -> p + 4
                has("flv") -> p + 3
                else -> -1
            }
            'm' -> when {
                has("m3u8") -> p + 4
                has("mp4") || has("mov") || has("mkv") || has("mp3") || has("m4a") -> p + 3
                else -> -1
            }
            'w' -> when {
                has("webm") || has("webp") -> p + 4
                has("wav") -> p + 3
                else -> -1
            }
            'o' -> if (has("ogg")) p + 3 else -1
            'j' -> when {
                has("jpeg") -> p + 4
                has("jpg") -> p + 3
                else -> -1
            }
            'p' -> when {
                has("pptx") -> p + 4
                has("png") || has("pdf") -> p + 3
                else -> -1
            }
            'g' -> if (has("gif")) p + 3 else -1
            'z' -> if (has("zip")) p + 3 else -1
            'r' -> if (has("rar")) p + 3 else -1
            '7' -> if (has("7z")) p + 2 else -1
            'd' -> if (has("docx")) p + 4 else -1
            'x' -> if (has("xlsx")) p + 4 else -1
            else -> -1
        }
    }

    private fun advanceInlineTokens(text: String, start: Int, end: Int, maxTokens: Int): Int {
        var i = start
        var count = 0
        while (i < end && count < maxTokens) {
            val tl = inlineUrlTokenLength(text, i, end)
            if (tl == 0) break
            i += tl
            count++
        }
        return i
    }

    /** 严格 O(N) 线性扫描内联媒体链接，替代存在回溯超时风险的复杂正则。 */
    private fun forEachInlineMediaUrl(
        html: String,
        shouldStop: () -> Boolean,
        onMatch: (String) -> Unit,
    ) {
        val n = html.length
        var i = 0
        while (i < n && !shouldStop()) {
            while (i < n && inlineUrlTokenLength(html, i, n) == 0) i++
            if (i >= n) break
            val runStart = i
            var hasDot = false
            var hasColon = false
            while (i < n) {
                val tl = inlineUrlTokenLength(html, i, n)
                if (tl == 0) break
                if (tl == 1) {
                    val c = html[i]
                    if (c == '.') hasDot = true
                    else if (c == ':') hasColon = true
                }
                i += tl
            }
            val runEnd = i
            if (!hasDot || !hasColon) continue

            var segPos = runStart
            while (segPos < runEnd && !shouldStop()) {
                var pStarts = IntArray(8)
                var pEndToks = IntArray(8)
                var pCount = 0
                var eEnds = IntArray(8)
                var eToks = IntArray(8)
                var eCount = 0
                var tok = 0
                var cur = segPos
                while (cur < runEnd) {
                    val c = html[cur]
                    if (c == '?') break
                    val tl = inlineUrlTokenLength(html, cur, runEnd)
                    if (tl == 1 && (c == 'h' || c == 'H')) {
                        val prefixToks = matchSchemePrefixTokens(html, cur, runEnd)
                        if (prefixToks > 0) {
                            if (pCount == pStarts.size) {
                                pStarts = pStarts.copyOf(pCount * 2)
                                pEndToks = pEndToks.copyOf(pCount * 2)
                            }
                            pStarts[pCount] = cur
                            pEndToks[pCount] = tok + prefixToks
                            pCount++
                        }
                    } else if (tl == 1 && c == '.') {
                        val extEnd = matchInlineMediaExtEnd(html, cur, runEnd)
                        if (extEnd != -1) {
                            if (eCount == eEnds.size) {
                                eEnds = eEnds.copyOf(eCount * 2)
                                eToks = eToks.copyOf(eCount * 2)
                            }
                            eEnds[eCount] = extEnd
                            eToks[eCount] = tok
                            eCount++
                        }
                    }
                    cur += tl
                    tok++
                }
                val segEnd = cur
                var nextSegPos = if (segEnd < runEnd && html[segEnd] == '?') segEnd + 1 else segEnd
                if (pCount > 0 && eCount > 0) {
                    var pi = 0
                    var ei = 0
                    while (pi < pCount && ei < eCount && !shouldStop()) {
                        while (ei < eCount && eToks[ei] <= pEndToks[pi]) ei++
                        if (ei >= eCount) break
                        if (eToks[ei] - pEndToks[pi] > MAX_INLINE_URL_PATH_TOKENS) {
                            pi++
                            continue
                        }
                        var bestE = ei
                        while (bestE + 1 < eCount && eToks[bestE + 1] - pEndToks[pi] <= MAX_INLINE_URL_PATH_TOKENS) {
                            bestE++
                        }
                        var matchEnd = eEnds[bestE]
                        if (matchEnd < runEnd && html[matchEnd] == '?') {
                            matchEnd = advanceInlineTokens(html, matchEnd + 1, runEnd, MAX_INLINE_URL_QUERY_TOKENS)
                        }
                        onMatch(html.substring(pStarts[pi], matchEnd))
                        if (matchEnd > segEnd) {
                            nextSegPos = matchEnd
                            break
                        }
                        while (pi < pCount && pStarts[pi] < matchEnd) pi++
                        ei = bestE + 1
                    }
                }
                segPos = nextSegPos
            }
        }
    }

    fun extractMediaUrlsFromHtml(baseUrl: String, html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val baseUri = runCatching { URI(baseUrl) }.getOrNull()
        val results = LinkedHashSet<String>()

        fun addCandidate(raw: String) {
            if (results.size >= MAX_RAW_CANDIDATES) return
            val unescaped = raw.trim()
                .replace("&amp;", "&")
                .replace("\\/", "/")
                .replace("\\u002F", "/", ignoreCase = true)
                .replace("\\u0026", "&", ignoreCase = true)
            if (unescaped.isEmpty() ||
                unescaped.startsWith("data:", ignoreCase = true) ||
                unescaped.startsWith("javascript:", ignoreCase = true) ||
                unescaped.startsWith("blob:", ignoreCase = true) ||
                unescaped.startsWith("#")
            ) {
                return
            }
            val resolved = when {
                unescaped.startsWith("http://", ignoreCase = true) ||
                    unescaped.startsWith("https://", ignoreCase = true) -> unescaped
                unescaped.startsWith("//") -> "${baseUri?.scheme ?: "https"}:$unescaped"
                baseUri != null -> runCatching { baseUri.resolve(unescaped).toString() }.getOrNull() ?: return
                else -> return
            }
            val clean = resolved.substringBefore('#').trim()
            val extension = clean.substringBefore('?')
                .substringAfterLast('/')
                .substringAfterLast('.', "")
                .lowercase()
            if (extension in staticNonMediaExtensions) return
            if (WebPageSnifferEngine.validateWebPageUrl(clean) != null) {
                results.add(clean)
            }
        }

        for (match in srcsetRegex.findAll(html)) {
            if (results.size >= MAX_RAW_CANDIDATES) break
            val srcset = match.groupValues[1].ifEmpty { match.groupValues[2] }
            for (url in parseSrcsetUrls(srcset)) {
                if (results.size >= MAX_RAW_CANDIDATES) break
                addCandidate(url)
            }
        }

        forEachInlineMediaUrl(
            html = html,
            shouldStop = { results.size >= MAX_RAW_CANDIDATES },
            onMatch = ::addCandidate,
        )

        for (match in attrUrlRegex.findAll(html)) {
            if (results.size >= MAX_RAW_CANDIDATES) break
            val value = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (value.isNotBlank()) addCandidate(value)
        }

        return results.toList()
    }

    fun toCapturedResources(pageUrl: String, html: String, userAgent: String): List<CapturedResource> {
        val seenKeys = HashSet<String>()
        val out = ArrayList<CapturedResource>()
        for (candidate in extractMediaUrlsFromHtml(pageUrl, html)) {
            val cls = SnifferClassifier.classify(
                url = candidate,
                statusCode = 200,
                contentType = null,
                contentDisposition = null,
                contentLength = -1L,
                scope = SnifferCaptureScope.ALL_MEDIA,
            ) ?: continue
            val host = runCatching { URI(candidate).host.orEmpty() }.getOrDefault("")
            val res = CapturedResource(
                id = UUID.randomUUID().toString(),
                url = candidate,
                host = host,
                kind = cls.kind,
                formatBadge = cls.formatBadge,
                extension = cls.extension,
                contentType = null,
                contentLength = -1L,
                suggestedFilename = SnifferClassifier.deriveFilename(candidate, null, cls),
                referer = WebPageSnifferEngine.safeFallbackReferer(pageUrl, candidate),
                userAgent = userAgent,
                cookieHeader = null,
            )
            if (seenKeys.add(res.dedupKey)) {
                out.add(res)
                if (out.size >= MAX_EXTRACTED_MEDIA) break
            }
        }
        return out
    }

    fun fetchStaticPageResources(
        pageUrl: String,
        client: OkHttpClient,
        userAgent: String,
    ): Pair<List<CapturedResource>, String?> {
        return try {
            val req = Request.Builder()
                .url(pageUrl)
                .header("User-Agent", userAgent)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                parseStaticResponse(resp, userAgent)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList<CapturedResource>() to "静态抓取网页失败：${e.message ?: "网络异常"}"
        }
    }

    suspend fun fetchStaticPageResourcesSuspend(
        pageUrl: String,
        client: OkHttpClient,
        userAgent: String,
    ): Pair<List<CapturedResource>, String?> {
        return try {
            val req = Request.Builder()
                .url(pageUrl)
                .header("User-Agent", userAgent)
                .get()
                .build()
            suspendCancellableCoroutine<Pair<List<CapturedResource>, String?>> { cont ->
                val call = client.newCall(req)
                cont.invokeOnCancellation { runCatching { call.cancel() } }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val result = response.use { resp ->
                                if (!cont.isActive) return
                                parseStaticResponse(resp, userAgent)
                            }
                            if (cont.isActive) cont.resume(result)
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }
                    }
                })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList<CapturedResource>() to "静态抓取网页失败：${e.message ?: "网络异常"}"
        }
    }

    private fun parseStaticResponse(
        resp: Response,
        userAgent: String,
    ): Pair<List<CapturedResource>, String?> {
        if (!resp.isSuccessful) {
            return emptyList<CapturedResource>() to "网页访问失败：服务器返回 HTTP ${resp.code}"
        }
        val finalUrl = resp.request.url.toString()
        val contentType = resp.header("Content-Type")
        val contentDisposition = resp.header("Content-Disposition")
        val contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L

        // 若粘贴的本身就是直链媒体/文件，直接返回单个资源条目而不按 HTML 读取
        val directCls = SnifferClassifier.classify(
            url = finalUrl,
            statusCode = resp.code,
            contentType = contentType,
            contentDisposition = contentDisposition,
            contentLength = contentLength,
            scope = SnifferCaptureScope.ALL_MEDIA,
        )
        if (directCls != null) {
            val host = runCatching { URI(finalUrl).host.orEmpty() }.getOrDefault("")
            val item = CapturedResource(
                id = UUID.randomUUID().toString(),
                url = finalUrl,
                host = host,
                kind = directCls.kind,
                formatBadge = directCls.formatBadge,
                extension = directCls.extension,
                contentType = contentType,
                contentLength = contentLength,
                suggestedFilename = SnifferClassifier.deriveFilename(finalUrl, contentDisposition, directCls),
                referer = finalUrl,
                userAgent = userAgent,
                cookieHeader = null,
            )
            return listOf(item) to null
        }

        val body = resp.body ?: return emptyList<CapturedResource>() to "网页响应体为空"
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val html = body.byteStream().use { input ->
            val baos = ByteArrayOutputStream(32 * 1024)
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (total < MAX_HTML_BYTES) {
                val toRead = minOf(buf.size, MAX_HTML_BYTES - total)
                val n = input.read(buf, 0, toRead)
                if (n <= 0) break
                baos.write(buf, 0, n)
                total += n
            }
            baos.toString(charset.name())
        }
        return toCapturedResources(finalUrl, html, userAgent) to null
    }
}
