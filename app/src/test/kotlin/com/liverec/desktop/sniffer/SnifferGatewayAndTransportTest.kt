package com.liverec.desktop.sniffer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SnifferGatewayAndTransportTest {
    private val client = SnifferHttpTransport.createDirectClient(
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .dispatcher(Dispatcher(Executors.newCachedThreadPool { work ->
                Thread(work, "test-sniffer-http").apply { isDaemon = true }
            }))
            .build(),
    )

    @After
    fun releaseClient() {
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
    }

    @Test
    fun `gateway denies missing or wrong tokens and unregistered entries`() {
        SnifferMediaGateway().use { gateway ->
            val endpoint = gateway.register(SnifferRequestContext("http://unused.test/video.mp4"))
            val origin = endpoint.localUrl.substringBefore("/s/")
            val session = endpoint.localUrl.substringBeforeLast('/')
            assertTrue(session.substringAfterLast('/').matches(Regex("[0-9a-f]{32}")))
            for (url in listOf("$origin/", "$origin/s/wrong/${endpoint.entryId}.mp4", "$session/missing.mp4")) {
                fetch(url).use {
                    assertEquals(403, it.code)
                    assertEquals("Forbidden", it.message)
                }
            }
            gateway.unregister(endpoint.entryId)
            fetch(endpoint.localUrl).use { assertEquals(403, it.code) }
        }
    }

    @Test
    fun `gateway denies nonpublic upstream by default even for a registered entry`() {
        val requests = AtomicInteger()
        StubUpstream { _, socket ->
            requests.incrementAndGet()
            socket.respond(200)
        }.use { upstream ->
            SnifferMediaGateway().use { gateway ->
                val endpoint = gateway.register(SnifferRequestContext("${upstream.origin}/video.mp4"))
                fetch(endpoint.localUrl).use { assertEquals(502, it.code) }
                assertEquals(0, requests.get())
            }
        }
    }

    @Test
    fun `gateway streams GET and HEAD and passes through byte ranges and upstream errors`() {
        val payload = ByteArray(40) { it.toByte() }
        val methods = CopyOnWriteArrayList<String>()
        StubUpstream { req, socket ->
            methods.add(req.method)
            val rangeHeaders = mapOf("Accept-Ranges" to "bytes")
            when {
                req.path != "/video.mp4" -> socket.respond(req.path.substringAfterLast('/').toInt())
                req.headers["range"] == "bytes=10-19" -> socket.respond(
                    206, payload.copyOfRange(10, 20),
                    rangeHeaders + ("Content-Range" to "bytes 10-19/40") + ("Content-Type" to "video/mp4"),
                )
                req.headers["range"] == "bytes=99-" -> socket.respond(416, headers = mapOf("Content-Range" to "bytes */40"))
                else -> socket.respond(200, payload, rangeHeaders + ("Content-Type" to "video/mp4"), req.method == "GET")
            }
        }.use { upstream ->
            SnifferMediaGateway(allowLoopbackUpstream = true).use { gateway ->
                val url = gateway.register(SnifferRequestContext("${upstream.origin}/video.mp4")).localUrl
                fetch(url).use {
                    assertEquals(200, it.code)
                    assertEquals("video/mp4", it.header("Content-Type"))
                    assertEquals("bytes", it.header("Accept-Ranges"))
                    assertEquals("40", it.header("Content-Length"))
                    assertArrayEquals(payload, it.body!!.bytes())
                }
                fetch(url, method = "HEAD").use {
                    assertEquals(200, it.code)
                    assertEquals("40", it.header("Content-Length"))
                    assertEquals(0, it.body!!.bytes().size)
                }
                fetch(url, range = "bytes=10-19").use {
                    assertEquals(206, it.code)
                    assertEquals("Partial Content", it.message)
                    assertEquals("bytes 10-19/40", it.header("Content-Range"))
                    assertEquals("10", it.header("Content-Length"))
                    assertArrayEquals(payload.copyOfRange(10, 20), it.body!!.bytes())
                }
                fetch(url, range = "bytes=99-").use {
                    assertEquals(416, it.code)
                    assertEquals("bytes */40", it.header("Content-Range"))
                }
                assertEquals(listOf("GET", "HEAD", "GET", "GET"), methods.toList())
                for (code in listOf(401, 403, 404)) {
                    val error = gateway.register(SnifferRequestContext("${upstream.origin}/$code"))
                    fetch(error.localUrl).use { assertEquals(code, it.code) }
                }
            }
        }
    }

    @Test
    fun `cookies survive same origin but do not return after crossing origins`() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val base = client.newBuilder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9)))
            .followRedirects(true).followSslRedirects(true).addInterceptor { chain ->
                val request = chain.request()
                requests.add(request)
                val location = when (request.url.encodedPath) {
                    "/start" -> "/same"
                    "/same" -> "https://cdn.test/foreign"
                    "/foreign" -> "https://media.test/back"
                    else -> null
                }
                fakeResponse(request, location)
            }.build()
        val direct = SnifferHttpTransport.createDirectClient(base)
        assertEquals(Proxy.NO_PROXY, direct.proxy)
        assertFalse(direct.followRedirects)
        assertFalse(direct.followSslRedirects)
        SnifferHttpTransport.openWithSafeRedirects(
            direct,
            SnifferRequestContext("https://media.test/start", "https://site.test/watch", "Sniffer Test", "video=secret"),
            method = "HEAD",
            rangeHeader = "bytes=10-19",
        ).use { assertEquals(200, it.code) }
        assertEquals(listOf("video=secret", "video=secret", null, null), requests.map { it.header("Cookie") })
        requests.forEach {
            assertEquals("HEAD", it.method)
            assertEquals("https://site.test/watch", it.header("Referer"))
            assertEquals("Sniffer Test", it.header("User-Agent"))
            assertEquals("bytes=10-19", it.header("Range"))
        }
    }

    @Test
    fun `https to http downgrade drops both referer and cookie`() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        // 应用拦截器模拟两个协议，避免测试依赖证书或外网服务。
        val base = client.newBuilder().followRedirects(true).addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            fakeResponse(request, if (request.url.isHttps) "http://media.test/final" else null)
        }.build()
        SnifferHttpTransport.openWithSafeRedirects(
            base,
            SnifferRequestContext("https://media.test/start", "https://site.test/watch", "Test UA", "ticket=secret"),
        ).use { assertEquals(200, it.code) }
        assertEquals(2, requests.size)
        assertEquals("ticket=secret", requests[0].header("Cookie"))
        assertEquals("https://site.test/watch", requests[0].header("Referer"))
        assertNull(requests[1].header("Cookie"))
        assertNull(requests[1].header("Referer"))
        assertEquals("Test UA", requests[1].header("User-Agent"))
    }

    @Test
    fun `public redirects stop before requesting nonpublic literals or invalid URLs`() = runBlocking {
        val locations = listOf(
            "http://127.0.0.1/fixture", "http://10.0.0.2/fixture", "http://169.254.2.3/fixture",
            "http://[fc00::1]/fixture", "https://@media.test/fixture", "file:///fixture",
        )
        for (location in locations) {
            val attempts = AtomicInteger()
            val base = client.newBuilder().addInterceptor { chain ->
                fakeResponse(chain.request(), location.takeIf { attempts.incrementAndGet() == 1 })
            }.build()
            val failure = runCatching {
                SnifferHttpTransport.openWithSafeRedirects(base, SnifferRequestContext("https://public.test/start")).use { }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertEquals(1, attempts.get())
        }
    }

    @Test
    fun `public redirects check the addresses actually used for DNS routing`() = runBlocking {
        val lookups = AtomicInteger()
        StubUpstream { _, socket -> socket.respond(200) }.use { upstream ->
            val address = URI(upstream.origin)
            val base = client.newBuilder().dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    assertEquals("private-route.test", hostname)
                    lookups.incrementAndGet()
                    return listOf(InetAddress.getByName("127.0.0.1"))
                }
            }).addInterceptor { chain ->
                if (chain.request().url.host == "public.test") {
                    fakeResponse(chain.request(), "http://private-route.test:${address.port}/fixture")
                } else chain.proceed(chain.request())
            }.build()
            val failure = runCatching {
                SnifferHttpTransport.openWithSafeRedirects(base, SnifferRequestContext("https://public.test/start")).use { }
            }.exceptionOrNull()
            assertTrue(lookups.get() > 0)
            assertTrue(failure is IOException)
        }
    }

    @Test
    fun `video and companion audio have independent cookies even on the same origin`() {
        StubUpstream { req, socket ->
            val cookie = if (req.path == "/video.m4s") "track=video" else "track=audio"
            assertEquals(cookie, req.headers["cookie"])
            socket.respond(200, req.path.toByteArray())
        }.use { upstream ->
            val resource = CapturedResource(
                "pair", "${upstream.origin}/video.m4s", "127.0.0.1", SnifferResourceKind.VIDEO,
                "DASH", "m4s", "video/mp4", suggestedFilename = "video.m4s", cookieHeader = "track=video",
                companionAudioUrl = "${upstream.origin}/audio.m4a", companionAudioCookieHeader = "track=audio",
            )
            assertNull(resource.copy(companionAudioCookieHeader = null).toCompanionAudioRequestContext()?.cookieHeader)
            assertNull(resource.copy(companionAudioUrl = null).toCompanionAudioRequestContext())
            SnifferMediaGateway(allowLoopbackUpstream = true).use { gateway ->
                val video = gateway.register(resource.toVideoRequestContext())
                val audio = gateway.register(resource.toCompanionAudioRequestContext()!!)
                assertEquals("/video.m4s", getText(video.localUrl))
                assertEquals("/audio.m4a", getText(audio.localUrl))
            }
        }
    }

    @Test
    fun `HLS child playlists maps keys and segments stay inside the gateway`() {
        val referer = "https://player.test/watch"
        val playlistHeaders = mapOf("Content-Type" to "application/x-mpegurl")
        StubUpstream { req, socket ->
            assertNull(req.headers["cookie"])
            assertEquals(referer, req.headers["referer"])
            if (req.path == "/switched.m3u8") {
                socket.respond(200, "#EXTM3U\n#EXTINF:4,\nforeign.ts\n".toByteArray(), playlistHeaders)
            } else {
                assertEquals("/foreign.ts", req.path)
                socket.respond(200, "foreign".toByteArray())
            }
        }.use { foreign ->
            StubUpstream { req, socket ->
                assertEquals("media=secret", req.headers["cookie"])
                assertEquals(referer, req.headers["referer"])
                assertEquals("HLS Test UA", req.headers["user-agent"])
                when (req.path) {
                    "/start" -> socket.respond(302, headers = mapOf("Location" to "/stream/master.m3u8"))
                    "/switch" -> socket.respond(302, headers = mapOf("Location" to "${foreign.origin}/switched.m3u8"))
                    "/stream/master.m3u8" -> {
                        val manifest = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nvariant/list.m3u8?sign=demo\n"
                        val bytes = manifest.toByteArray()
                        if (req.headers["range"] == "bytes=0-9") {
                            socket.respond(206, bytes.copyOf(10), playlistHeaders + ("Content-Range" to "bytes 0-9/${bytes.size}"))
                        } else {
                            socket.respond(200, bytes, playlistHeaders)
                        }
                    }
                    "/stream/variant/list.m3u8?sign=demo" -> socket.respond(200, """
                        #EXTM3U
                        #EXT-X-MAP:URI="../init.mp4?map=1"
                        #EXT-X-KEY:METHOD=AES-128,URI="keys/key.bin"
                        #EXTINF:4,
                        ../segments/one.ts?seg=1
                        #EXTINF:4,
                        ${foreign.origin}/foreign.ts
                        #EXT-X-ENDLIST
                    """.trimIndent().toByteArray(), playlistHeaders)
                    "/stream/init.mp4?map=1" -> socket.respond(200, "init".toByteArray())
                    "/stream/variant/keys/key.bin" -> socket.respond(200, "key".toByteArray())
                    "/stream/segments/one.ts?seg=1" -> socket.respond(200, "segment".toByteArray())
                    else -> throw AssertionError("unexpected HLS target")
                }
            }.use { upstream ->
                SnifferMediaGateway(allowLoopbackUpstream = true).use { gateway ->
                    val context = SnifferRequestContext("${upstream.origin}/start", referer, "HLS Test UA", "media=secret")
                    val endpoint = gateway.register(context, "m3u8")
                    val prefix = endpoint.localUrl.substringBeforeLast('/') + "/"
                    val variant = getText(endpoint.localUrl, range = "bytes=0-9").nonCommentUrls().single()
                    assertTrue(variant.startsWith(prefix) && variant.endsWith(".m3u8"))
                    assertEquals(variant, getText(endpoint.localUrl).nonCommentUrls().single())
                    val playlist = getText(variant)
                    assertFalse(playlist.contains(foreign.origin))
                    val map = playlist.uriAttribute("#EXT-X-MAP")
                    val key = playlist.uriAttribute("#EXT-X-KEY")
                    val (segment, crossOrigin) = playlist.nonCommentUrls()
                    assertTrue(listOf(map, key, segment, crossOrigin).all { it.startsWith(prefix) })
                    assertTrue(segment.endsWith(".ts"))
                    assertEquals("init", getText(map))
                    assertEquals("key", getText(key))
                    assertEquals("segment", getText(segment))
                    assertEquals("foreign", getText(crossOrigin))

                    // 重定向先剥离 Cookie，最终播放列表的同源切片也不能恢复旧 Cookie。
                    val switched = gateway.register(context.copy(url = "${upstream.origin}/switch"))
                    assertEquals("foreign", getText(getText(switched.localUrl).nonCommentUrls().single()))
                    gateway.unregister(endpoint.entryId)
                    fetch(segment).use { assertEquals(403, it.code) }
                }
            }
        }
    }

    @Test
    fun `closing gateway aborts streaming and releases its listen port`() {
        val disconnected = CountDownLatch(1)
        StubUpstream { _, socket ->
            socket.getOutputStream().write(
                "HTTP/1.1 200 OK\r\nContent-Length: 65536\r\nContent-Type: video/mp4\r\nConnection: close\r\n\r\na".toByteArray(),
            )
            assertTrue(socket.peerDisconnected())
            disconnected.countDown()
        }.use { upstream ->
            SnifferMediaGateway(allowLoopbackUpstream = true).use { gateway ->
                val endpoint = gateway.register(SnifferRequestContext("${upstream.origin}/slow.mp4"))
                val address = URI(endpoint.localUrl)
                fetch(endpoint.localUrl).use { response ->
                    assertEquals(200, response.code)
                    val stream = response.body!!.byteStream()
                    assertEquals('a'.code, stream.read())
                    StubUpstream { _, socket -> socket.respond(200, "parallel".toByteArray()) }.use { other ->
                        val parallel = gateway.register(SnifferRequestContext("${other.origin}/audio.m4a"))
                        assertEquals("parallel", getText(parallel.localUrl))
                    }
                    gateway.close()
                    assertTrue("upstream stream still open", disconnected.await(3, TimeUnit.SECONDS))
                    assertTrue(runCatching { stream.read() }.exceptionOrNull() is IOException)
                }
                val connect = runCatching {
                    Socket().use { it.connect(InetSocketAddress(address.host, address.port), 1_000) }
                }
                assertTrue("gateway is still listening", connect.exceptionOrNull() is IOException)
            }
        }
    }

    @Test
    fun `cancelling a suspended transport request disconnects upstream before headers`() = runBlocking {
        val arrived = CompletableDeferred<Unit>()
        val disconnected = CountDownLatch(1)
        StubUpstream { _, socket ->
            arrived.complete(Unit)
            assertTrue(socket.peerDisconnected())
            disconnected.countDown()
        }.use { upstream ->
            val job = launch {
                SnifferHttpTransport.openWithSafeRedirects(client, SnifferRequestContext("${upstream.origin}/slow")).use {
                    throw AssertionError("unexpected response")
                }
            }
            try {
                withTimeout(3_000) { arrived.await() }
            } finally {
                job.cancelAndJoin()
            }
            assertTrue(disconnected.await(3, TimeUnit.SECONDS))
        }
    }

    private fun fetch(url: String, method: String = "GET", range: String? = null): Response = client.newCall(
        Request.Builder().url(url).method(method, null).apply { range?.let { header("Range", it) } }.build(),
    ).execute()

    private fun getText(url: String, range: String? = null): String = fetch(url, range = range).use { response ->
        assertEquals(200, response.code)
        val bytes = response.body!!.bytes()
        assertEquals(bytes.size.toString(), response.header("Content-Length"))
        bytes.toString(Charsets.UTF_8)
    }

    private fun String.nonCommentUrls() = lineSequence().filter { it.isNotBlank() && !it.startsWith('#') }.toList()

    private fun String.uriAttribute(tag: String) = lineSequence().single { it.startsWith("$tag:") }
        .substringAfter("URI=\"").substringBefore('"')

    private fun fakeResponse(request: Request, location: String?): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(if (location == null) 200 else 302)
        .message("Fixture")
        .body(ByteArray(0).toResponseBody())
        .apply { location?.let { header("Location", it) } }
        .build()

    private data class Incoming(val method: String, val path: String, val headers: Map<String, String>)

    private class StubUpstream(private val respond: (Incoming, Socket) -> Unit) : AutoCloseable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val origin = "http://127.0.0.1:${server.localPort}"
        private val activeSocket = AtomicReference<Socket?>()
        private val failure = AtomicReference<Throwable?>()
        private val worker = Thread({
            try {
                while (!server.isClosed) {
                    server.accept().use { socket ->
                        activeSocket.set(socket)
                        if (server.isClosed) return@Thread
                        socket.soTimeout = 5_000
                        val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val request = checkNotNull(reader.readLine()).split(' ')
                        val headers = buildMap {
                            while (true) {
                                val line = checkNotNull(reader.readLine())
                                if (line.isEmpty()) break
                                put(line.substringBefore(':').lowercase(Locale.ROOT), line.substringAfter(':').trim())
                            }
                        }
                        respond(Incoming(request[0], request[1], headers), socket)
                    }
                    activeSocket.set(null)
                }
            } catch (e: Throwable) {
                if (!server.isClosed || e !is SocketException) failure.set(e)
            }
        }, "test-sniffer-upstream").apply { isDaemon = true; start() }

        override fun close() {
            server.close()
            activeSocket.get()?.close()
            worker.join(5_000)
            assertFalse("mock upstream thread still running", worker.isAlive)
            failure.get()?.let { throw AssertionError("mock upstream failed", it) }
        }
    }

    private fun Socket.respond(
        code: Int,
        bytes: ByteArray = ByteArray(0),
        headers: Map<String, String> = emptyMap(),
        includeBody: Boolean = true,
    ) {
        val head = buildString {
            append("HTTP/1.1 $code Fixture\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n")
            headers.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n")
        }
        getOutputStream().apply {
            write(head.toByteArray(Charsets.ISO_8859_1))
            if (includeBody) write(bytes)
            flush()
        }
    }

    private fun Socket.peerDisconnected(): Boolean = try {
        getInputStream().read() == -1
    } catch (_: SocketException) {
        !isClosed // 部分平台取消连接会发送 TCP RST 而不是 FIN。
    }
}
