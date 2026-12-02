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

    private val attrUrlRegex = Regex(
        """(?i)\b(?:src|data-src|data-original|poster|href)\s*=\s*(?:"([^"\r\n]{1,2048})"|'([^'\r\n]{1,2048})'|([^\s"'=<>`]{1,2048}))""",
    )
    private val srcsetRegex = Regex(
        """(?i)\bsrcset\s*=\s*(?:"([^"\r\n]{1,8192})"|'([^'\r\n]{1,8192})')""",
    )
    private val inlineMediaUrlRegex = Regex(
        """(?i)https?:(?:\\/|\\u002f|/){2}(?:\\/|\\u002f|\\u0026|[^\s"'<>\\)\r\n?]){1,512}\.(?:flv|m3u8|mp4|webm|mov|mkv|mp3|m4a|flac|wav|ogg|jpg|jpeg|png|webp|gif|pdf|zip|rar|7z|docx|xlsx|pptx)(?:\?(?:\\/|\\u002f|\\u0026|[^\s"'<>\\)\r\n]){0,512})?""",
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

        for (match in inlineMediaUrlRegex.findAll(html)) {
            if (results.size >= MAX_RAW_CANDIDATES) break
            addCandidate(match.value)
        }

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
