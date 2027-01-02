package com.liverec.desktop.sniffer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.HexFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class RegisteredMediaEndpoint(val entryId: String, val localUrl: String) {
    override fun toString(): String = "RegisteredMediaEndpoint(<redacted>)"
}

/** 只代理进程内已登记的媒体；本地 URL 是会话凭据，不包含上游 URL 或头。 */
class SnifferMediaGateway(private val allowLoopbackUpstream: Boolean = false) : AutoCloseable {
    private val sessionToken = HexFormat.of().formatHex(ByteArray(16).also(SecureRandom()::nextBytes))
    private val pathPrefix = "/s/$sessionToken/"
    private val lock = Any()
    private var closed = false
    private val entries = HashMap<String, Entry>()
    private val sockets = HashSet<Socket>()
    private val calls = HashSet<Call>()
    private val upstreamExecutor = Executors.newCachedThreadPool { daemon("sniffer-gateway-upstream", it) }
    private val upstreamClient = SnifferHttpTransport.createDirectClient(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .dispatcher(Dispatcher(upstreamExecutor).apply {
                maxRequests = MAX_CLIENTS
                maxRequestsPerHost = MAX_CLIENTS
            })
            // 保留少量短生命周期连接池复用 HLS 分片握手；关闭时 evictAll() 立即释放全部套接字。
            .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
            .build(),
    ).let { if (allowLoopbackUpstream) it else SnifferHttpTransport.publicOnly(it) }
    private val workers = ThreadPoolExecutor(
        0, MAX_CLIENTS, 30, TimeUnit.SECONDS, SynchronousQueue<Runnable>(),
        { daemon("sniffer-gateway-client", it) },
    )
    private val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val localOrigin = "http://127.0.0.1:${server.localPort}"

    init {
        daemon("sniffer-gateway-accept", Runnable { acceptClients() }).start()
    }

    fun register(context: SnifferRequestContext, hintExtension: String? = null): RegisteredMediaEndpoint {
        val url = SnifferHttpTransport.resolveHttpUrl(context.url)
        return synchronized(lock) {
            check(!closed) { "媒体网关已关闭" }
            addEntry(context, url, hintExtension, PlaylistFamily(), derived = false).endpoint
        }
    }

    /** 撤销入口及其衍生 HLS 地址；不影响其他注册入口。 */
    fun unregister(entryId: String) {
        synchronized(lock) {
            val entry = entries.remove(entryId) ?: return
            if (entry.derived) {
                entry.family.children.remove(entry.context)
            } else {
                entry.family.children.values.forEach { entries.remove(it.endpoint.entryId) }
                entry.family.children.clear()
            }
        }
    }

    override fun close() {
        val (activeCalls, clientSockets) = synchronized(lock) {
            if (closed) return
            closed = true
            entries.clear()
            (calls.toList() to sockets.toList()).also {
                calls.clear()
                sockets.clear()
            }
        }
        runCatching { server.close() }
        activeCalls.forEach { it.cancel() }
        clientSockets.forEach { runCatching { it.close() } }
        workers.shutdownNow()
        // 让已经提交的 OkHttp 回调正常收尾；同时不再接收新调用。
        upstreamExecutor.shutdown()
        upstreamClient.connectionPool.evictAll()
    }

    private fun acceptClients() {
        while (true) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                close()
                return
            }
            val submitted = synchronized(lock) {
                if (closed) false else try {
                    sockets.add(socket)
                    workers.execute { serve(socket) }
                    true
                } catch (_: RejectedExecutionException) {
                    sockets.remove(socket)
                    false
                }
            }
            if (!submitted) runCatching { socket.close() }
        }
    }

    private fun serve(socket: Socket) {
        var currentCall: Call? = null
        val trackCall: (Call) -> Unit = { next ->
            synchronized(lock) {
                if (closed) throw CancellationException("媒体网关已关闭")
                currentCall?.let { calls.remove(it) }
                calls.add(next)
                currentCall = next
            }
        }
        try {
            socket.use {
                socket.soTimeout = 5_000
                val head = RequestHead(socket.getInputStream().buffered())
                val reply = Reply(socket.getOutputStream())
                try {
                    val requestLine = head.readLine() ?: return
                    val parts = requestLine.split(' ', limit = 4)
                    if (parts.size != 3 || parts[0].isEmpty() || parts[2] !in HTTP_VERSIONS) throw BadRequest()
                    val method = parts[0]
                    val target = parts[1]
                    val entry = if (target.startsWith(pathPrefix)) synchronized(lock) {
                        val leaf = target.substring(pathPrefix.length)
                        entries[leaf.substringBefore('.')]?.takeIf { it.leaf == leaf }
                    } else null
                    if (entry == null) {
                        reply.empty(403)
                        return
                    }
                    if (method != "GET" && method != "HEAD") {
                        reply.empty(405, listOf("Allow" to "GET, HEAD"))
                        return
                    }
                    val range = head.readRange()
                    runBlocking { relay(entry, method, range, reply, trackCall) }
                } catch (_: BadRequest) {
                    if (!reply.started) reply.empty(400)
                } catch (_: SocketTimeoutException) {
                    if (!reply.started) reply.empty(408)
                } catch (_: IOException) {
                    // 已发送响应头时只能断开，不能在媒体流中插入第二个响应。
                    if (!reply.started) reply.empty(502)
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: CancellationException) {
            return // 网关关闭时不再写入客户端。
        } catch (_: IOException) {
            return // 客户端已断开，无可用连接回复错误。
        } finally {
            val closedNow = synchronized(lock) {
                currentCall?.let { calls.remove(it) }
                sockets.remove(socket)
                closed
            }
            if (closedNow) {
                upstreamClient.connectionPool.evictAll()
            }
        }
    }

    private suspend fun relay(entry: Entry, method: String, range: String?, reply: Reply, track: (Call) -> Unit) {
        suspend fun request(rangeHeader: String?) = SnifferHttpTransport.openWithSafeRedirects(
            client = upstreamClient,
            context = entry.context,
            method = method,
            rangeHeader = rangeHeader,
            allowLoopbackTarget = allowLoopbackUpstream,
            onCallCreated = track,
        )
        request(range).use { response ->
            val partialPlaylist = method == "GET" && response.code == 206 && isPlaylist(entry, response) &&
                !coversEntireBody(response)
            if (range == null || !partialPlaylist) {
                sendMedia(entry, method, response, reply)
                return
            }
        }
        // 不能用上游字节位置重写半份 M3U8；重新取完整文本。音视频和切片仍透传 Range。
        request(null).use { sendMedia(entry, method, it, reply) }
    }

    private fun sendMedia(entry: Entry, method: String, response: Response, reply: Reply) {
        val hasBody = method == "GET" && response.code >= 200 && response.code !in NO_BODY_CODES
        if (hasBody && response.isSuccessful && isPlaylist(entry, response)) {
            if (response.code == 206 && !coversEntireBody(response)) throw IOException("上游未返回完整播放列表")
            val rewritten = rewritePlaylist(entry, response)
            val type = safeResponseHeader(response, "Content-Type")?.takeIf { playlistMime(it) } ?: HLS_TYPE
            // 重写后长度与字节位置均已改变，不回传原始范围和编码。
            val length = rewritten.sumOf { it.size.toLong() }
            reply.start(200, listOf("Content-Type" to type, "Content-Length" to length.toString()))
            reply.write(rewritten)
            return
        }

        val headers = MEDIA_HEADERS.mapNotNull { name -> safeResponseHeader(response, name)?.let { name to it } }
            .toMutableList()
        val length = response.header("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 } ?: if (hasBody) {
            response.body?.contentLength()?.takeIf { it >= 0 }
        } else null
        if (length != null) headers.add("Content-Length" to length.toString())
        reply.start(response.code, headers)
        if (hasBody) response.body?.byteStream()?.let { reply.copyFrom(it) }
    }

    private fun isPlaylist(entry: Entry, response: Response): Boolean =
        entry.isPlaylist || response.request.url.encodedPath.endsWith(".m3u8", true) ||
            playlistMime(response.header("Content-Type"))

    private fun coversEntireBody(response: Response): Boolean {
        val match = response.header("Content-Range")?.let { FULL_RANGE.matchEntire(it) } ?: return false
        val last = match.groupValues[1].toLongOrNull() ?: return false
        val total = match.groupValues[2].toLongOrNull() ?: return false
        return total > 0 && last == total - 1
    }

    private fun rewritePlaylist(entry: Entry, response: Response): List<ByteArray> {
        val body = response.body ?: throw IOException("播放列表为空")
        if (body.contentLength() > MAX_PLAYLIST_BYTES) throw IOException("播放列表过大")
        val stream = when (response.header("Content-Encoding")?.lowercase(Locale.ROOT)) {
            null, "identity" -> body.byteStream()
            "gzip" -> GZIPInputStream(body.byteStream())
            else -> throw IOException("不支持的播放列表编码")
        }
        val bytes = stream.use { it.readNBytes(MAX_PLAYLIST_BYTES + 1) }
        // 不透传未重写的播放列表，以免播放器绕过网关发起二级请求。
        if (bytes.size > MAX_PLAYLIST_BYTES) throw IOException("播放列表过大")
        val lines = bytes.toString(Charsets.UTF_8).removePrefix("﻿").lineSequence().iterator()
        if (!lines.hasNext() || lines.next() != "#EXTM3U") throw IOException("无效的 HLS 播放列表")
        val parent = response.request

        fun localUrl(uri: String): String {
            if (uri.isBlank()) throw IOException("播放列表包含空地址")
            val childUrl = SnifferHttpTransport.resolveHttpUrl(uri, parent.url).newBuilder().fragment(null).build()
            // 按最终请求继承，绝不恢复已在跳转过程中被剥离的头。
            val context = SnifferRequestContext(
                url = childUrl.toString(),
                referer = parent.header("Referer")?.takeUnless { parent.url.isHttps && !childUrl.isHttps },
                userAgent = parent.header("User-Agent"),
                cookieHeader = parent.header("Cookie")?.takeIf { SnifferHttpTransport.sameOrigin(parent.url, childUrl) },
            )
            return synchronized(lock) {
                if (closed || entries[entry.endpoint.entryId] !== entry) throw IOException("媒体入口已撤销")
                val children = entry.family.children
                val child = children[context] ?: addEntry(context, childUrl, null, entry.family, derived = true).also {
                    children[context] = it
                }
                val now = System.nanoTime()
                child.lastReferencedAt = now
                // 直播窗口不断刷新，只裁剪早已离开播放列表的历史条目，不截断长 VOD 清单。
                if (children.size > MAX_CACHED_CHILDREN) {
                    val oldest = children.values.iterator()
                    while (children.size > MAX_CACHED_CHILDREN && oldest.hasNext()) {
                        val stale = oldest.next()
                        if (now - stale.lastReferencedAt < CHILD_GRACE_NANOS) break
                        entries.remove(stale.endpoint.entryId)
                        oldest.remove()
                    }
                }
                child.endpoint.localUrl
            }
        }

        fun rewriteLine(line: String): String {
            if (line.isBlank()) return ""
            if (!line.startsWith('#')) return localUrl(line)
            val separator = line.indexOf(':')
            if (!line.startsWith("#EXT-X-") || separator < 0) return line
            val attributes = HLS_ATTRIBUTE.replace(line.substring(separator + 1)) { match ->
                val (_, comma, attr, value) = match.groupValues
                val name = attr.substringBefore('=').trim()
                if (name != "URI" && name != "SERVER-URI") match.value else {
                    if (value.length < 2 || value.first() != '"' || value.last() != '"') {
                        throw IOException("播放列表包含无效的 URI 属性")
                    }
                    "$comma$attr\"${localUrl(value.substring(1, value.lastIndex))}\""
                }
            }
            return line.substring(0, separator + 1) + attributes
        }

        // 复用重复行的编码，不拼接完整的膨胀文本；按字节数计算长度后再逐块写出。
        return buildList {
            val encoded = HashMap<String, ByteArray>()
            add("#EXTM3U\n".toByteArray(Charsets.UTF_8))
            for (rawLine in lines) {
                add(encoded.getOrPut(rawLine) { (rewriteLine(rawLine.trim(' ')) + "\n").toByteArray(Charsets.UTF_8) })
            }
        }
    }

    // 仅在持有 lock 时登记。每个入口有独立的凭据与派生条目，直播刷新复用旧 URL。
    private fun addEntry(
        context: SnifferRequestContext,
        url: HttpUrl,
        hintExtension: String?,
        family: PlaylistFamily,
        derived: Boolean,
    ): Entry {
        val id = UUID.randomUUID().toString()
        val urlExtension = url.encodedPath.substringAfterLast('/').substringAfterLast('.', "")
        val extension = safeExtension(hintExtension) ?: safeExtension(urlExtension)
        val leaf = if (extension == null) id else "$id.$extension"
        val endpoint = RegisteredMediaEndpoint(id, "$localOrigin$pathPrefix$leaf")
        return Entry(endpoint, leaf, context, extension == "m3u8" || urlExtension.equals("m3u8", true), family, derived)
            .also { entries[id] = it }
    }

    private class Entry(
        val endpoint: RegisteredMediaEndpoint,
        val leaf: String,
        val context: SnifferRequestContext,
        val isPlaylist: Boolean,
        val family: PlaylistFamily,
        val derived: Boolean,
    ) {
        var lastReferencedAt = System.nanoTime() // 由 lock 保护。
    }

    private class PlaylistFamily {
        val children = LinkedHashMap<SnifferRequestContext, Entry>(16, 0.75f, true)
    }

    private class BadRequest : IOException()

    private class RequestHead(private val input: InputStream) {
        private var remaining = MAX_HEADER_BYTES

        private fun readByte(): Int {
            if (remaining-- <= 0) throw BadRequest()
            return input.read()
        }

        fun readLine(): String? {
            val line = StringBuilder()
            while (true) {
                when (val byte = readByte()) {
                    -1 -> if (line.isEmpty()) return null else throw BadRequest()
                    '\r'.code -> {
                        if (readByte() != '\n'.code) throw BadRequest()
                        return line.toString()
                    }
                    '\t'.code, in 32..126 -> line.append(byte.toChar())
                    else -> throw BadRequest()
                }
            }
        }

        fun readRange(): String? {
            var range: String? = null
            while (true) {
                val line = readLine() ?: throw BadRequest()
                if (line.isEmpty()) return range
                val colon = line.indexOf(':')
                if (colon <= 0 || line[0].isWhitespace()) throw BadRequest()
                if (line.substring(0, colon).equals("Range", true)) {
                    if (range != null) throw BadRequest()
                    range = line.substring(colon + 1).trim()
                }
            }
        }
    }

    private class Reply(private val output: OutputStream) {
        var started = false
            private set

        fun start(code: Int, headers: List<Pair<String, String>>) {
            started = true
            val head = buildString {
                append("HTTP/1.1 $code ${REASONS[code] ?: "Upstream Response"}\r\n")
                for ((name, value) in headers) append("$name: $value\r\n")
                append("Connection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n")
                append("Content-Security-Policy: sandbox; default-src 'none'\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.ISO_8859_1))
        }

        fun empty(code: Int, headers: List<Pair<String, String>> = emptyList()) =
            start(code, headers + ("Content-Length" to "0"))

        fun write(chunks: List<ByteArray>) {
            val buffered = output.buffered(32 * 1024)
            chunks.forEach { buffered.write(it) }
            buffered.flush()
        }

        fun copyFrom(input: InputStream) = input.copyTo(output, 32 * 1024)
    }

    private companion object {
        const val MAX_CLIENTS = 32
        const val MAX_HEADER_BYTES = 16 * 1024
        const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024
        const val MAX_CACHED_CHILDREN = 16_384
        val CHILD_GRACE_NANOS = TimeUnit.MINUTES.toNanos(5)
        const val HLS_TYPE = "application/vnd.apple.mpegurl"
        val HTTP_VERSIONS = setOf("HTTP/1.0", "HTTP/1.1")
        val HLS_TYPES = setOf(HLS_TYPE, "application/x-mpegurl", "audio/mpegurl")
        val FULL_RANGE = Regex("bytes 0-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
        val HLS_ATTRIBUTE = Regex("""(^|,)([ \t]*[A-Z0-9-]+[ \t]*=[ \t]*)("[^"]*"|[^,]*)""")
        val MEDIA_HEADERS = listOf("Content-Type", "Content-Range", "Accept-Ranges", "Content-Encoding")
        val NO_BODY_CODES = setOf(204, 205, 304)
        val REASONS = mapOf(
            200 to "OK", 206 to "Partial Content", 400 to "Bad Request", 401 to "Unauthorized",
            403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 408 to "Request Timeout",
            416 to "Range Not Satisfiable", 502 to "Bad Gateway",
        )

        fun daemon(name: String, work: Runnable) = Thread(work, name).apply { isDaemon = true }

        fun playlistMime(type: String?): Boolean = type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) in HLS_TYPES

        fun safeResponseHeader(response: Response, name: String): String? = response.header(name)
            ?.takeIf { value -> value.all { it == '\t' || it in ' '..'~' } }

        fun safeExtension(value: String?): String? = value?.removePrefix(".")?.lowercase(Locale.ROOT)
            ?.takeIf { ext -> ext.length in 1..10 && ext.all { it in '0'..'9' || it in 'a'..'z' } }
    }
}
