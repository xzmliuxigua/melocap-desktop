package com.liverec.desktop.sniffer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.concurrent.thread

class SnifferImageRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val png by lazy {
        val image = BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(output).use { assertTrue(ImageIO.write(image, "png", it)) }
        output.toByteArray()
    }

    @Test(timeout = 15_000)
    fun `five concurrent thumbnails share one request even with both caches disabled`() = runBlocking<Unit> {
        val allowReply = CountDownLatch(1)
        Server {
            check(allowReply.await(5, SECONDS))
            pngReply()
        }.use { server ->
            val repository = repository(maxMemoryBytes = 0, maxDiskBytes = 0)
            val resource = resource(server)
            val waiters = try {
                List(5) { async(start = CoroutineStart.UNDISPATCHED) { repository.loadThumbnail(resource) } }
            } finally {
                allowReply.countDown()
            }
            val images = waiters.awaitAll()
            assertEquals(12, images.first()?.width)
            images.forEach { assertSame(images.first(), it) }
            assertEquals(1, server.requests.size)
            assertSame(images.first(), repository.loadThumbnail(resource, preCaptured = images.first(), maxEdgePx = 0))
            assertEquals(1, server.requests.size)
        }
    }

    @Test(timeout = 15_000)
    fun `second load hits memory and a fresh repository hits disk`() = runBlocking<Unit> {
        Server { pngReply() }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir)
            val resource = resource(server)
            val first = repository.loadFullImage(resource, maxEdgePx = 6).getOrThrow()
            val memory = repository.loadFullImage(resource, maxEdgePx = 6).getOrThrow()
            assertSame(first.bitmap, memory.bitmap)
            val disk = repository(cacheDir, maxMemoryBytes = 0).loadFullImage(resource, maxEdgePx = 6).getOrThrow()
            assertNotSame(first.bitmap, disk.bitmap)
            assertEquals(12, disk.originalWidth)
            assertEquals(8, disk.originalHeight)
            assertEquals(png.size.toLong(), disk.byteSize)
            assertEquals("PNG", disk.formatLabel)
            assertEquals(6, disk.bitmap.width)
            assertEquals(4, disk.bitmap.height)
            assertEquals(1, server.requests.size)
            assertEquals(1, entries(cacheDir, "public").size)
        }
    }

    @Test(timeout = 15_000)
    fun `no-store response does not populate either cache`() = runBlocking<Unit> {
        Server { pngReply(headers = mapOf("Cache-Control" to "max-age=600, no-store")) }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir)
            val resource = resource(server, cookie = "session=test")
            repository.loadFullImage(resource).getOrThrow()
            repository.loadFullImage(resource).getOrThrow()
            assertTrue(entries(cacheDir, "public").isEmpty())
            assertTrue(entries(cacheDir, "private").isEmpty())
            assertEquals(2, server.requests.size)
        }
    }

    @Test(timeout = 15_000)
    fun `clear private drops authenticated memory and disk entries without evicting public images`() = runBlocking<Unit> {
        Server { pngReply() }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir)
            val publicResource = resource(server, "/image.png?token=sign-test")
            val privateResource = publicResource.copy(cookieHeader = "session=test", referer = "http://page.invalid/gallery?test=1")
            val visible = repository.loadFullImage(publicResource).getOrThrow().bitmap
            val privateImage = repository.loadFullImage(privateResource).getOrThrow().bitmap
            val publicFile = entries(cacheDir, "public").single()
            val privateFile = entries(cacheDir, "private").single()
            assertTrue(listOf(publicFile, privateFile).all { it.name.substringBefore('.').matches(Regex("[0-9a-f]{64}")) })
            assertEquals(privateResource.cookieHeader, server.requests.last().headers["cookie"])
            assertEquals(privateResource.referer, server.requests.last().headers["referer"])

            repository.clearPrivateCache()
            assertFalse(privateFile.exists())
            assertTrue(publicFile.isFile)
            assertSame(visible, repository.loadFullImage(publicResource).getOrThrow().bitmap)
            assertNotSame(privateImage, repository.loadFullImage(privateResource).getOrThrow().bitmap)
            assertEquals(3, server.requests.size)

            repository.clearAll()
            assertTrue(entries(cacheDir, "public").isEmpty())
            assertTrue(entries(cacheDir, "private").isEmpty())
            assertNotSame(visible, repository.loadFullImage(publicResource).getOrThrow().bitmap)
            assertEquals(4, server.requests.size)
        }
    }

    @Test(timeout = 15_000)
    fun `clearing private cache cancels an in-flight authenticated request`() = runBlocking<Unit> {
        val requested = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        Server {
            requested.complete(Unit)
            check(release.await(5, SECONDS))
            null // 清理会断开客户端；此时服务端无需写响应。
        }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir)
            val pending = async { repository.loadFullImage(resource(server, cookie = "session=test")) }
            try {
                withTimeout(5_000) { requested.await() }
                repository.clearPrivateCache()
                assertTrue(withTimeout(5_000) { pending.await() }.exceptionOrNull()?.message.orEmpty().contains("已清理"))
                assertTrue(entries(cacheDir, "private").isEmpty())
            } finally {
                release.countDown()
            }
        }
    }

    @Test(timeout = 15_000)
    fun `cache key separates signed queries referers cookies and preview sizes`() = runBlocking<Unit> {
        Server { pngReply() }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir)
            val base = resource(server, "/image.png?sig=first", cookie = "session=first")
            val variants = listOf(
                base,
                base.copy(url = server.url("/image.png?sig=second")),
                base.copy(referer = "http://page.invalid/album"),
                base.copy(cookieHeader = "session=second"),
            )
            variants.forEach { repository.loadFullImage(it).getOrThrow() }
            repository.loadFullImage(base, maxEdgePx = 9).getOrThrow()
            assertEquals(5, entries(cacheDir, "private").size)
            assertEquals(listOf("/image.png?sig=first", "/image.png?sig=second"), server.requests.take(2).map { it.path })
            assertEquals(5, server.requests.size)
        }
    }

    @Test(timeout = 15_000)
    fun `memory and disk evict the least recently used images by byte budget`() = runBlocking<Unit> {
        Server { pngReply() }.use { server ->
            val a = resource(server, "/a.png")
            val b = resource(server, "/b.png")
            val c = resource(server, "/c.png")
            val memory = repository(maxMemoryBytes = 12L * 8 * 4, maxDiskBytes = 0)
            val first = memory.loadFullImage(a).getOrThrow().bitmap
            assertSame(first, memory.loadFullImage(a).getOrThrow().bitmap)
            memory.loadFullImage(b).getOrThrow()
            assertNotSame(first, memory.loadFullImage(a).getOrThrow().bitmap)
            assertEquals(listOf("/a.png", "/b.png", "/a.png"), server.requests.map { it.path })

            val cacheDir = temp.newFolder()
            val disk = repository(cacheDir, maxMemoryBytes = 0, maxDiskBytes = png.size * 2L)
            disk.loadFullImage(a).getOrThrow()
            val fileA = entries(cacheDir, "public").single()
            disk.loadFullImage(b).getOrThrow()
            val fileB = entries(cacheDir, "public").single { it != fileA }
            assertTrue(fileA.setLastModified(10_000L))
            assertTrue(fileB.setLastModified(20_000L))
            disk.loadFullImage(a).getOrThrow() // 读取 A 后，B 才是最旧的条目。
            disk.loadFullImage(c).getOrThrow()
            assertTrue(fileA.isFile)
            assertFalse(fileB.exists())
            assertEquals(png.size * 2L, entries(cacheDir, "public").sumOf(File::length))
            assertEquals(listOf("/a.png", "/b.png", "/c.png"), server.requests.drop(3).map { it.path })
        }
    }

    @Test(timeout = 15_000)
    fun `redirect retains same-origin Cookie but strips it when the port changes`() = runBlocking<Unit> {
        Server { pngReply() }.use { target ->
            Server { request ->
                val next = if (request.path == "/start") "/same-origin" else target.url("/image.png")
                Reply(status = "302 Found", headers = mapOf("Location" to next, "Set-Cookie" to "other=ignored"))
            }.use { source ->
                val repository = SnifferImageRepository(temp.newFolder(), httpClient = OkHttpClient(), allowLoopbackForTest = true)
                repository.loadFullImage(resource(source, "/start", cookie = "session=test")).getOrThrow()
                assertEquals(listOf("session=test", "session=test"), source.requests.map { it.headers["cookie"] })
                assertNull(target.requests.single().headers["cookie"])
            }
        }
    }

    @Test(timeout = 15_000)
    fun `redirect from HTTPS to HTTP strips Referer`() = runBlocking<Unit> {
        Server { pngReply() }.use { target ->
            val resource = resource(target).copy(url = "https://127.0.0.1/image.png", referer = "https://page.invalid/album")
            // 拦截 HTTPS 首跳以模拟跳转，无需测试证书；HTTP 最后一跳仍走本机套接字。
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                if (!request.url.isHttps) chain.proceed(request)
                else {
                    assertEquals(resource.referer, request.header("Referer"))
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                        .header("Location", target.url("/image.png")).body("".toResponseBody()).build()
                }
            }.build()
            val repository = SnifferImageRepository(temp.newFolder(), httpClient = client, allowLoopbackForTest = true)
            repository.loadFullImage(resource).getOrThrow()
            assertNull(target.requests.single().headers["referer"])
        }
    }

    @Test(timeout = 15_000)
    fun `loopback needs test opt-in and a redirect loop stops after eight hops`() = runBlocking<Unit> {
        Server { Reply(status = "302 Found", headers = mapOf("Location" to "/loop")) }.use { server ->
            val resource = resource(server, "/loop")
            val production = SnifferImageRepository(temp.newFolder())
            assertFailed(production.loadFullImage(resource), "本机或内网")
            assertTrue(server.requests.isEmpty())
            assertFailed(repository().loadFullImage(resource), "重定向次数过多")
            assertEquals(9, server.requests.size)
        }
    }

    @Test(timeout = 15_000)
    fun `transition IPv6 and reserved IPv4 literals are blocked before HTTP`() = runBlocking<Unit> {
        val client = OkHttpClient.Builder().addInterceptor { throw IOException("Unexpected image request") }.build()
        val repository = SnifferImageRepository(
            temp.root, httpClient = client, maxDiskBytes = 0, allowLoopbackForTest = true,
        )
        for (host in listOf("::127.0.0.1", "64:ff9b::127.0.0.1", "2002:7f00:0001::", "fc00::1",
            "0.1.2.3", "100.64.0.1", "198.18.0.1", "240.0.0.1")) {
            val authority = if (':' in host) "[$host]" else host
            val resource = CapturedResource(
                id = host, url = "http://$authority/image.png", host = host, kind = SnifferResourceKind.IMAGE,
                formatBadge = "PNG", extension = "png", contentType = "image/png", suggestedFilename = "image.png",
            )
            val failure = repository.loadFullImage(resource).exceptionOrNull()
            assertEquals(host, "不允许访问本机或内网图片地址", failure?.message)
        }
    }

    @Test(timeout = 15_000)
    fun `image fetch sanitizes non-ASCII Cookie and User-Agent headers`() = runBlocking<Unit> {
        Server { pngReply() }.use { server ->
            val resource = resource(server, cookie = "session=测试demo\r\n").copy(userAgent = "TestéUA\u007f")
            val loaded = repository().loadFullImage(resource).getOrThrow()
            assertEquals(12, loaded.bitmap.width)
            val headers = server.requests.single().headers
            assertEquals("session=demo", headers["cookie"])
            assertEquals("TestUA", headers["user-agent"])
        }
    }

    @Test(timeout = 15_000)
    fun `oversized Content-Length and oversized streamed bodies both fail without a cache entry`() = runBlocking<Unit> {
        Server { request -> pngReply(chunked = request.path == "/chunked.png") }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir, maxDownloadBytes = 32)
            assertTrue(png.size > 32)
            assertFailed(repository.loadFullImage(resource(server, "/length.png")), "体积超过 32 字节")
            assertFailed(repository.loadFullImage(resource(server, "/chunked.png")), "体积超过 32 字节")
            assertTrue(entries(cacheDir, "public").isEmpty())
            assertEquals(2, server.requests.size)
        }
    }

    @Test(timeout = 15_000)
    fun `thumbnail failure cools down but opening the same size explicitly retries`() = runBlocking<Unit> {
        val requests = AtomicInteger()
        Server { if (requests.getAndIncrement() < 2) Reply(status = "403 Forbidden") else pngReply() }.use { server ->
            val repository = repository()
            val resource = resource(server)
            assertNull(repository.loadThumbnail(resource))
            assertNull(repository.loadThumbnail(resource))
            assertEquals(1, requests.get())
            assertFailed(repository.loadFullImage(resource, maxEdgePx = 160), "登录态可能已过期或被防盗链拦截")
            repository.loadFullImage(resource, maxEdgePx = 160).getOrThrow()
            assertEquals(3, requests.get())
        }
    }

    @Test(timeout = 15_000)
    fun `loads local bitmap with metadata and rejects source dimensions before resizing`() = runBlocking<Unit> {
        val file = temp.newFile("local.png").apply { writeBytes(png) }
        val loaded = repository().loadLocalImage(file, maxEdgePx = 9).getOrThrow()
        assertEquals(12 to 8, loaded.originalWidth to loaded.originalHeight)
        assertEquals(9 to 6, loaded.bitmap.width to loaded.bitmap.height)
        assertFailed(repository(maxPixels = 95).loadLocalImage(file, maxEdgePx = 1), "尺寸超过 95 像素")
    }

    @Test(timeout = 15_000)
    fun `safe SVG is recognized from XML and renders nontransparent pixels at the requested scale`() = runBlocking<Unit> {
        val svg = """<?xml version="1.0"?><svg viewBox="0 0 400 200" onload="noop()"><rect width="400" height="200" fill="#ff0000"/></svg>"""
        Server { Reply(svg.toByteArray(), headers = mapOf("Content-Type" to "application/octet-stream")) }.use { server ->
            val resource = resource(server, "/image").copy(extension = "", contentType = null)
            val loaded = repository().loadFullImage(resource, maxEdgePx = 40).getOrThrow()
            assertEquals("SVG", loaded.formatLabel)
            assertEquals(400 to 200, loaded.originalWidth to loaded.originalHeight)
            assertEquals(40 to 20, loaded.bitmap.width to loaded.bitmap.height)
            assertEquals(Color.Red, loaded.bitmap.toPixelMap()[20, 10])
        }
        val file = temp.newFile("fallback.svg").apply { writeText("""<svg><rect width="512" height="512" fill="red"/></svg>""") }
        val fallback = repository().loadLocalImage(file, maxEdgePx = 32).getOrThrow()
        assertEquals(512 to 512, fallback.originalWidth to fallback.originalHeight)
        assertEquals(Color.Red, fallback.bitmap.toPixelMap()[16, 16])
    }

    @Test(timeout = 15_000)
    fun `unsafe SVGs and excessive element count are rejected without caching`() = runBlocking<Unit> {
        val fixtures = mapOf(
            "/entity.svg" to """<!DOCTYPE svg [<!ENTITY example "blocked">]><svg><text>&example;</text></svg>""",
            "/script.svg" to """<svg><script>noop()</script></svg>""",
            "/foreign.svg" to """<svg><foreignObject/></svg>""",
            "/href.svg" to """<svg><use href="https://evil.invalid/asset.svg#id"/></svg>""",
            "/xlink.svg" to """<svg xmlns:xlink="http://www.w3.org/1999/xlink"><use xlink:href="h&#116;tps://evil.invalid/a"/></svg>""",
            "/paint.svg" to """<svg><rect style="fill: url(//evil.invalid/a)"/></svg>""",
            "/cycle.svg" to """<svg><g id="loop"><use href="#loop"/></g></svg>""",
            "/nodes.svg" to "<svg>${"<rect/>".repeat(4000)}</svg>",
        )
        Server { request ->
            Reply(fixtures.getValue(request.path).toByteArray(), headers = mapOf("Content-Type" to "image/svg+xml"))
        }.use { server ->
            val cacheDir = temp.newFolder()
            val repository = repository(cacheDir)
            for (path in fixtures.keys) assertFailed(repository.loadFullImage(resource(server, path)), "SVG 含不安全内容")
            assertTrue(entries(cacheDir, "public").isEmpty())
            assertEquals(fixtures.size, server.requests.size)
        }
    }

    @Test
    fun `detects AVIF and HEIF brands but rejects video containers and malformed ftyp boxes`() {
        assertEquals("AVIF", detectIsoBmffImageFormat(ftyp("avif")))
        assertEquals("AVIF", detectIsoBmffImageFormat(ftyp("mif1", "avis")))
        assertEquals("HEIF", detectIsoBmffImageFormat(ftyp("heic")))
        assertEquals("HEIF", detectIsoBmffImageFormat(ftyp("mif1")))
        assertNull(detectIsoBmffImageFormat(ftyp("isom", "mp42")))
        assertNull(detectIsoBmffImageFormat(ftyp("mp42")))
        assertNull(detectIsoBmffImageFormat(byteArrayOf(0, 0, 0, 8, 102, 116, 121, 112, 97, 118, 105, 102)))
        assertNull(detectIsoBmffImageFormat(ftyp("avif").copyOf(15)))
        assertNull(detectIsoBmffImageFormat(ftyp("avif").also { it[3] = 15 }))
    }

    @Test(timeout = 30_000)
    fun `loads a real AVIF locally preserving original dimensions and format`() = runBlocking<Unit> {
        val (file, ffmpeg) = realAvif()
        val loaded = repository(ffmpegPathProvider = { ffmpeg }).loadLocalImage(file, maxEdgePx = 2400).getOrThrow()
        assertEquals(320, loaded.originalWidth)
        assertEquals(180, loaded.originalHeight)
        assertEquals("AVIF", loaded.formatLabel)
        assertEquals(320, loaded.bitmap.width)
        assertEquals(180, loaded.bitmap.height)
        assertEquals(file.length(), loaded.byteSize)
    }

    @Test(timeout = 45_000)
    fun `loads AVIF from HTTP and decodes inline thumbnails without fetching again`() = runBlocking<Unit> {
        val (file, ffmpeg) = realAvif()
        val bytes = file.readBytes()
        Server { Reply(bytes, headers = mapOf("Content-Type" to "image/avif")) }.use { server ->
            val repository = repository(ffmpegPathProvider = { ffmpeg })
            val resource = resource(server, "/cover.avif")
            val full = repository.loadFullImage(resource, maxEdgePx = 2400).getOrThrow()
            assertEquals("AVIF", full.formatLabel)
            assertEquals(320 to 180, full.originalWidth to full.originalHeight)
            val thumbnail = repository.loadThumbnail(resource, maxEdgePx = 160)
            assertEquals(160 to 90, thumbnail?.let { it.width to it.height })
            assertEquals(2, server.requests.size)

            val inline = ChannelsSnifferService.decodeThumbnailBitmap(bytes)
            assertTrue("内存中的 AVIF 缩略图未解码", inline != null)
            assertTrue(inline!!.width <= 128 && inline.height <= 128)
            assertTrue("仓库内联缩略图未解码", repository.decodeInlineThumbnail(bytes) != null)
            assertEquals("内存解码缩略图不应再次请求网络", 2, server.requests.size)
        }
    }

    @Test(timeout = 45_000)
    fun `rejects AVIF pixel bombs before decoding and reports missing FFmpeg clearly`() = runBlocking<Unit> {
        val (file, _) = realAvif()
        val bombFailure = repository(maxPixels = 10_000L).loadLocalImage(file).exceptionOrNull()
        assertTrue("57,600 像素 AVIF 应先被尺寸限制拒绝：$bombFailure", bombFailure?.message.orEmpty().contains("像素上限"))

        val missingFfmpeg = File(file.parentFile, "missing-ffmpeg.exe").absolutePath
        val failure = repository(ffmpegPathProvider = { missingFfmpeg }).loadLocalImage(file).exceptionOrNull()
        assertTrue("错误应明确提示检查 FFmpeg 路径：${failure?.message}", failure?.message.orEmpty().contains("FFmpeg"))
        assertFalse("错误不得泄漏本机可执行文件路径", failure?.message.orEmpty().contains(missingFfmpeg))
    }

    private fun ftyp(majorBrand: String, vararg compatibleBrands: String): ByteArray {
        val size = 16 + compatibleBrands.size * 4
        return ByteArray(size).also { bytes ->
            bytes[0] = (size ushr 24).toByte()
            bytes[1] = (size ushr 16).toByte()
            bytes[2] = (size ushr 8).toByte()
            bytes[3] = size.toByte()
            "ftyp".toByteArray(Charsets.ISO_8859_1).copyInto(bytes, 4)
            majorBrand.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, 8)
            var offset = 16
            compatibleBrands.forEach { brand ->
                brand.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, offset)
                offset += 4
            }
        }
    }

    private fun realAvif(): Pair<File, String> {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath("")
        val available = try {
            runTool(listOf(ffmpeg, "-version"))
            true
        } catch (_: IOException) {
            false
        }
        assumeTrue("本机没有可用的 FFmpeg，跳过真实 AVIF 测试", available)
        val ffprobe = FFmpegEngine.resolveFfprobePath(ffmpeg)
        val probeAvailable = try {
            runTool(listOf(ffprobe, "-version"))
            true
        } catch (_: IOException) {
            false
        }
        assumeTrue("本机没有可用的 ffprobe，跳过真实 AVIF 测试", probeAvailable)
        val file = File(temp.newFolder(), "真实 图片.avif")
        runTool(listOf(
            ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error",
            "-f", "lavfi", "-i", "color=c=red:s=320x180", "-frames:v", "1",
            "-c:v", "libaom-av1", "-cpu-used", "8", "-still-picture", "1", "-f", "avif", file.absolutePath,
        ))
        assertTrue("FFmpeg 没有生成 AVIF 文件", file.isFile && file.length() > 0)
        return file to ffmpeg
    }

    private fun runTool(args: List<String>) {
        val process = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = FutureTask {
            process.inputStream.use { it.readNBytes(64 * 1024) }.toString(Charsets.UTF_8)
        }
        thread(isDaemon = true, name = "sniffer-image-fixture-output") { output.run() }
        try {
            assertTrue("生成图片的工具没有按时退出", process.waitFor(10, SECONDS))
            assertEquals("工具运行失败：${output.get(1, SECONDS)}", 0, process.exitValue())
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                assertTrue("生成图片的工具没有终止", process.waitFor(1, SECONDS))
            }
            process.inputStream.close()
            process.outputStream.close()
            process.errorStream.close()
            output.cancel(true)
        }
    }

    private fun repository(
        cacheDir: File = temp.newFolder(),
        maxMemoryBytes: Long = 64L * 1024 * 1024,
        maxDiskBytes: Long = 256L * 1024 * 1024,
        maxDownloadBytes: Int = 16 * 1024 * 1024,
        maxPixels: Long = 36_000_000L,
        ffmpegPathProvider: () -> String = { FFmpegEngine.resolveFfmpegPath("") },
    ) = SnifferImageRepository(
        cacheDir = cacheDir,
        maxMemoryBytes = maxMemoryBytes,
        maxDiskBytes = maxDiskBytes,
        maxDownloadBytes = maxDownloadBytes,
        maxPixels = maxPixels,
        allowLoopbackForTest = true,
        ffmpegPathProvider = ffmpegPathProvider,
    )

    private fun resource(server: Server, path: String = "/image.png", cookie: String? = null) = CapturedResource(
        id = path,
        url = server.url(path),
        host = "127.0.0.1",
        kind = SnifferResourceKind.IMAGE,
        formatBadge = "PNG",
        extension = path.substringBefore('?').substringAfterLast('.', ""),
        contentType = null,
        suggestedFilename = "image.png",
        cookieHeader = cookie,
    )

    private fun entries(root: File, partition: String): List<File> = File(root, partition).listFiles().orEmpty().toList()

    private fun assertFailed(result: Result<LoadedSnifferImage>, message: String) {
        val failure = result.exceptionOrNull()
        assertTrue("应返回 IOException，实际结果：$result", failure is IOException)
        assertTrue("预期包含「$message」，实际：${failure?.message}", failure?.message.orEmpty().contains(message))
    }

    private fun pngReply(headers: Map<String, String> = emptyMap(), chunked: Boolean = false) =
        Reply(png, headers = headers + ("Content-Type" to "image/png"), chunked = chunked)

    private data class SeenRequest(val path: String, val headers: Map<String, String>)

    private data class Reply(
        val body: ByteArray = byteArrayOf(),
        val status: String = "200 OK",
        val headers: Map<String, String> = emptyMap(),
        val chunked: Boolean = false,
    ) {
        fun encode(): ByteArray = ByteArrayOutputStream().apply {
            fun line(text: String) = write("$text\r\n".toByteArray(Charsets.ISO_8859_1))
            line("HTTP/1.1 $status")
            line("Connection: close")
            line(if (chunked) "Transfer-Encoding: chunked" else "Content-Length: ${body.size}")
            headers.forEach { (name, value) -> line("$name: $value") }
            line("")
            if (chunked) line(body.size.toString(16))
            write(body)
            if (chunked) {
                line("")
                line("0")
                line("")
            }
        }.toByteArray()
    }

    private class Server(respond: (SeenRequest) -> Reply?) : Closeable {
        val requests = CopyOnWriteArrayList<SeenRequest>()
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val failure = AtomicReference<Throwable>()
        private val worker = thread(isDaemon = true, name = "sniffer-image-http-test") {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { client ->
                        client.soTimeout = 3_000
                        val reader = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(' ')[1]
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine()?.takeIf { it.isNotEmpty() } ?: break
                            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                        }
                        val request = SeenRequest(path, headers)
                        requests.add(request)
                        respond(request)?.let { client.getOutputStream().write(it.encode()) }
                    }
                }
            } catch (e: SocketException) {
                if (!socket.isClosed) failure.set(e)
            } catch (e: Throwable) {
                failure.set(e)
            }
        }

        fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"

        override fun close() {
            socket.close()
            worker.join(5_000)
            assertFalse("测试 HTTP 服务没有退出", worker.isAlive)
            failure.get()?.let { throw AssertionError("测试 HTTP 服务异常", it) }
        }
    }
}
