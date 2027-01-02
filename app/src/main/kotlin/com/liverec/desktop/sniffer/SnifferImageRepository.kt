package com.liverec.desktop.sniffer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.Http
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLength
import org.jetbrains.skia.svg.SVGLengthUnit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader
import javax.xml.stream.XMLStreamWriter
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.math.roundToInt

data class LoadedSnifferImage(
    val bitmap: ImageBitmap,
    val originalWidth: Int,
    val originalHeight: Int,
    val byteSize: Long,
    val formatLabel: String,
)

/** 嗅探图片按需加载；磁盘只保存验证通过的原始图片，不保存请求元数据。 */
class SnifferImageRepository(
    private val cacheDir: File = defaultCacheDir(),
    httpClient: OkHttpClient = defaultImageClient(),
    private val maxMemoryBytes: Long = 64L * 1024 * 1024,
    private val maxDiskBytes: Long = 256L * 1024 * 1024,
    private val maxDownloadBytes: Int = 16 * 1024 * 1024,
    private val maxPixels: Long = 36_000_000L,
    maxConcurrentLoads: Int = 2,
    private val allowLoopbackForTest: Boolean = false,
    private val ffmpegPathProvider: () -> String = {
        FFmpegEngine.resolveFfmpegPath(MonitorHost.currentConfigOrNull()?.ffmpegPath.orEmpty())
    },
) {
    init {
        require(maxMemoryBytes >= 0 && maxDiskBytes >= 0)
        require(maxDownloadBytes > 0 && maxPixels > 0 && maxConcurrentLoads > 0)
    }

    private data class Key(val digest: String, val isPrivate: Boolean)
    private data class MemoryEntry(val image: LoadedSnifferImage, val bytes: Long)
    private data class Load(val image: LoadedSnifferImage, val cacheable: Boolean = true)
    private class ImageLoadException(message: String) : IOException(message)

    private val stateLock = Any()
    private val memory = LinkedHashMap<Key, MemoryEntry>(32, 0.75f, true)
    private var memoryBytes = 0L
    private val inFlight = mutableMapOf<Key, Deferred<Result<LoadedSnifferImage>>>()
    private val failedAt = LinkedHashMap<Key, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loadSlots = Semaphore(maxConcurrentLoads)
    // 将慢速网络抓取与本地磁盘读取/解码解耦，防止个别超时图堵死已缓存缩略图渲染
    private val networkSlots = Semaphore(maxOf(maxConcurrentLoads, 4))
    private var diskChecked = false // 由 diskLock 保护

    private val client = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .proxy(Proxy.NO_PROXY)
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .cache(null)
        .retryOnConnectionFailure(false)
        .dns(object : Dns {
            // 在实际建连使用的 DNS 层过滤，而不是预查一次再让客户端重新解析。
            override fun lookup(hostname: String): List<InetAddress> =
                httpClient.dns.lookup(hostname).filter { isAllowedAddress(it, allowLoopbackForTest) }
                    .ifEmpty { throw ImageLoadException("不允许访问本机或内网图片地址") }
        })
        .build()

    suspend fun loadThumbnail(
        resource: CapturedResource,
        preCaptured: ImageBitmap? = null,
        maxEdgePx: Int = 160,
        onSizeResolved: ((Long) -> Unit)? = null,
    ): ImageBitmap? {
        if (preCaptured != null) return preCaptured
        val loaded = loadRemote(resource, maxEdgePx, retry = false).getOrNull() ?: return null
        if (loaded.byteSize > 0L) onSizeResolved?.invoke(loaded.byteSize)
        return loaded.bitmap
    }

    suspend fun loadFullImage(resource: CapturedResource, maxEdgePx: Int = 2400): Result<LoadedSnifferImage> =
        loadRemote(resource, maxEdgePx, retry = true)

    suspend fun loadLocalImage(file: File, maxEdgePx: Int = 2400): Result<LoadedSnifferImage> = withContext(Dispatchers.IO) {
        imageResult("无法读取本地图片，请检查文件权限") {
            if (maxEdgePx <= 0) throw ImageLoadException("预览边长必须大于 0")
            if (!file.isFile) throw ImageLoadException("本地图片文件不存在")
            loadSlots.withPermit {
                checkDownloadSize(file.length())
                val bytes = file.inputStream().use(::readBounded)
                runInterruptible(Dispatchers.IO) {
                    decode(bytes, maxEdgePx, file.extension.equals("svg", ignoreCase = true))
                }
            }
        }
    }

    fun clearPrivateCache() = clearCache(privateOnly = true)

    fun clearAll() = clearCache(privateOnly = false)

    private suspend fun loadRemote(resource: CapturedResource, maxEdgePx: Int, retry: Boolean): Result<LoadedSnifferImage> {
        if (maxEdgePx <= 0) return Result.failure(IOException("预览边长必须大于 0"))
        val key = cacheKey(resource, maxEdgePx)
        val work = synchronized(stateLock) {
            memory[key]?.let { return Result.success(it.image) }
            inFlight[key]?.takeUnless { it.isCompleted }?.let { return@synchronized it }
            val failure = failedAt[key]
            if (!retry && failure != null && System.nanoTime() - failure < FAILURE_COOLDOWN_NANOS) {
                return Result.failure(IOException("图片加载失败，请稍后重试"))
            }
            // 与调用者的生命周期解耦；单个列表项取消等待不会中断其他等待者。
            scope.async(start = CoroutineStart.LAZY) {
                val owner = currentCoroutineContext().job
                val result = imageResult("网络图片读取失败，请检查网络后重试") {
                    loadMiss(key, owner, resource, maxEdgePx)
                }
                synchronized(stateLock) {
                    if (inFlight[key] === owner) {
                        failedAt.remove(key)
                        result.fold(
                            onSuccess = { if (it.cacheable) remember(key, it.image) },
                            onFailure = {
                                failedAt[key] = System.nanoTime()
                                if (failedAt.size > MAX_TRACKED_FAILURES) failedAt.remove(failedAt.keys.first())
                            },
                        )
                    }
                }
                result.map { it.image }
            }.also { deferred ->
                inFlight[key] = deferred
                deferred.invokeOnCompletion { synchronized(stateLock) { inFlight.remove(key, deferred) } }
                deferred.start()
            }
        }
        return try {
            work.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(IOException("图片缓存已清理，请重试"))
        }
    }

    private suspend fun loadMiss(key: Key, owner: Job, resource: CapturedResource, maxEdgePx: Int): Load {
        val diskHit = loadSlots.withPermit {
            val bytes = withDisk<ByteArray?>(key, owner, null) { file ->
                if (!diskChecked) {
                    trimDisk()
                    diskChecked = true
                }
                if (!hasCacheDirectory(file.parentFile) || !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) null
                else if (file.length() !in 1L..maxDownloadBytes.toLong()) {
                    Files.deleteIfExists(file.toPath())
                    null
                } else {
                    file.inputStream().use(::readBounded)
                }
            }
            if (bytes != null) {
                val decoded = imageResult("磁盘缓存图片损坏") {
                    runInterruptible(Dispatchers.IO) { decode(bytes, maxEdgePx) }
                }.getOrNull()
                if (decoded != null) {
                    withDisk(key, owner, Unit) { file ->
                        if (!file.setLastModified(System.currentTimeMillis())) throw IOException("无法更新图片缓存时间")
                    }
                    return@withPermit Load(decoded)
                }
                withDisk(key, owner, Unit) { Files.deleteIfExists(it.toPath()) }
            }
            null
        }
        if (diskHit != null) return diskHit

        // 持有 networkSlots 直至解码完成，既不阻塞本地磁盘命中，也防止慢解码时在堆中堆积过多未解码大图字节数组
        return networkSlots.withPermit {
            val fetched = withTimeoutOrNull(25_000L) { fetch(resource) }
                ?: throw ImageLoadException("图片下载超时，请重试")
            val decoded = loadSlots.withPermit {
                runInterruptible(Dispatchers.IO) { decode(fetched.bytes, maxEdgePx, fetched.svgHint) }
            }
            if (!fetched.noStore && fetched.bytes.size.toLong() <= maxDiskBytes) {
                withDisk(key, owner, Unit) { writeDisk(it, fetched.bytes) }
            }
            Load(decoded, cacheable = !fetched.noStore)
        }
    }

    // 仅在 stateLock 下调用。Compose 仍可能持有淘汰的位图，不主动关闭其原生句柄。
    private fun remember(key: Key, image: LoadedSnifferImage) {
        val cost = image.bitmap.asSkiaBitmap().rowBytes.toLong() * image.bitmap.height
        if (cost > maxMemoryBytes) return
        memory.put(key, MemoryEntry(image, cost))?.let { memoryBytes -= it.bytes }
        memoryBytes += cost
        while (memoryBytes > maxMemoryBytes || memory.size > MAX_MEMORY_ENTRIES) {
            val oldest = memory.entries.iterator()
            memoryBytes -= oldest.next().value.bytes
            oldest.remove()
        }
    }

    private fun clearCache(privateOnly: Boolean) {
        synchronized(diskLock) {
            // 先撤销发布权，再取消请求、删文件；旧请求不能在清理结束后写回。
            val cancelled = synchronized(stateLock) {
                memory.entries.removeIf { (key, entry) ->
                    (!privateOnly || key.isPrivate).also { if (it) memoryBytes -= entry.bytes }
                }
                failedAt.keys.removeIf { !privateOnly || it.isPrivate }
                val affected = inFlight.filterKeys { !privateOnly || it.isPrivate }
                inFlight.keys.removeAll(affected.keys)
                affected.values
            }
            cancelled.forEach { it.cancel() }
            for (isPrivate in if (privateOnly) listOf(true) else listOf(false, true)) {
                cacheIo(Unit) {
                    if (diskEntries(isPrivate).anyDeleteFailed()) AppLog.w(TAG, "部分图片缓存未能清理，请重试")
                }
            }
        }
    }

    private inline fun <T> withDisk(key: Key, owner: Job, fallback: T, action: (File) -> T): T = synchronized(diskLock) {
        if (maxDiskBytes == 0L || !synchronized(stateLock) { inFlight[key] === owner }) return@synchronized fallback
        cacheIo(fallback) { action(File(partition(key.isPrivate), "${key.digest}.img")) }
    }

    private inline fun <T> cacheIo(fallback: T, action: () -> T): T = try {
        action()
    } catch (_: IOException) {
        AppLog.w(TAG, "图片磁盘缓存操作失败")
        fallback
    } catch (_: SecurityException) {
        AppLog.w(TAG, "图片磁盘缓存权限不足")
        fallback
    }

    private fun partition(isPrivate: Boolean) = File(cacheDir, if (isPrivate) "private" else "public")

    private fun hasCacheDirectory(dir: File): Boolean = Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)

    private fun diskEntries(isPrivate: Boolean): List<File> {
        val dir = partition(isPrivate)
        if (!hasCacheDirectory(dir)) return emptyList()
        return (dir.listFiles() ?: throw IOException("无法列出图片缓存"))
            .filter { CACHE_FILE_NAME.matches(it.name) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
    }

    private fun List<File>.anyDeleteFailed(): Boolean = count { !it.delete() && it.exists() } > 0

    private fun writeDisk(file: File, bytes: ByteArray) {
        val dir = file.parentFile
        dir.mkdirs()
        if (!hasCacheDirectory(dir)) throw IOException("图片缓存目录不可用")
        val temp = File.createTempFile("${file.name}.", ".part", dir)
        try {
            FileOutputStream(temp).use {
                it.write(bytes)
                it.fd.sync()
            }
            if (!AtomicFiles.promoteTemp(temp, file)) throw IOException("无法提交图片缓存")
        } finally {
            Files.deleteIfExists(temp.toPath())
        }
        trimDisk()
    }

    private fun trimDisk() {
        val entries = diskEntries(false) + diskEntries(true)
        var total = entries.sumOf { it.length() }
        if (total <= maxDiskBytes) return
        for (file in entries.sortedBy { it.lastModified() }) {
            val size = file.length()
            if (file.delete() || !file.exists()) total -= size
            if (total <= maxDiskBytes) return
        }
        throw IOException("无法淘汰超额图片缓存")
    }

    private sealed interface Hop {
        val noStore: Boolean
        data class Redirect(val location: String?, override val noStore: Boolean) : Hop
        data class Content(val bytes: ByteArray, val svgHint: Boolean, override val noStore: Boolean) : Hop
    }

    private suspend fun fetch(resource: CapturedResource): Hop.Content {
        val initial = resource.url.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
            ?: throw ImageLoadException("图片地址无效，仅支持 HTTP/HTTPS")
        val referer = resource.referer?.toHttpUrlOrNull()
            ?.takeIf { it.username.isEmpty() && it.password.isEmpty() && (initial.isHttps || !it.isHttps) }
            ?.newBuilder()?.fragment(null)?.build()
        var request = Request.Builder().url(initial).apply {
            header("User-Agent", SnifferHttpTransport.sanitizeHeaderValue(resource.userAgent) ?: Http.DESKTOP_UA)
            referer?.let { header("Referer", it.toString()) }
            SnifferHttpTransport.sanitizeHeaderValue(resource.cookieHeader)?.let { header("Cookie", it) }
        }.build()
        var noStore = false
        for (hops in 0..MAX_REDIRECTS) {
            checkLiteralHost(request.url.host)
            val response = fetchHop(request)
            noStore = noStore || response.noStore
            when (response) {
                is Hop.Content -> return response.copy(
                    svgHint = response.svgHint || isSvgMime(resource.contentType) ||
                        resource.extension.equals("svg", true) || initial.encodedPath.endsWith(".svg", true),
                    noStore = noStore,
                )
                is Hop.Redirect -> {
                    if (hops == MAX_REDIRECTS) throw ImageLoadException("图片地址重定向次数过多")
                    val from = request.url
                    val next = response.location?.let(from::resolve)
                        ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
                        ?: throw ImageLoadException("图片重定向地址无效")
                    request = request.newBuilder().url(next).apply {
                        if (!sameOrigin(from, next)) removeHeader("Cookie")
                        if (from.isHttps && !next.isHttps) removeHeader("Referer")
                    }.build()
                }
            }
        }
        throw ImageLoadException("图片地址重定向次数过多")
    }

    private fun checkLiteralHost(host: String) {
        // OkHttp 对 IP 字面量跳过 Dns.lookup，必须在每一跳建连前单独校验。
        val address = when {
            ':' in host -> InetAddress.getByName(host) // HttpUrl 已将 IPv6 规范化，不会触发 DNS。
            host.all { it in '0'..'9' || it == '.' } -> {
                val parts = host.split('.')
                if (parts.size != 4) throw ImageLoadException("图片 IP 地址无效")
                val bytes = ByteArray(4) { index ->
                    val part = parts[index]
                    val value = part.toIntOrNull()
                    if (value == null || value !in 0..255 || part != value.toString()) {
                        throw ImageLoadException("图片 IP 地址无效")
                    }
                    value.toByte()
                }
                InetAddress.getByAddress(bytes)
            }
            else -> return
        }
        if (!isAllowedAddress(address, allowLoopbackForTest)) throw ImageLoadException("不允许访问本机或内网图片地址")
    }

    private suspend fun fetchHop(request: Request): Hop = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use(::readResponse) })
            }
        })
    }

    private fun readResponse(response: Response): Hop {
        val noStore = response.cacheControl.noStore
        if (response.code in REDIRECT_CODES) return Hop.Redirect(response.header("Location"), noStore)
        if (response.code == 401 || response.code == 403) {
            throw ImageLoadException("图片请求被拒绝（HTTP ${response.code}），登录态可能已过期或被防盗链拦截")
        }
        if (!response.isSuccessful) throw ImageLoadException("图片请求失败（HTTP ${response.code}）")
        val body = response.body ?: throw ImageLoadException("图片响应为空")
        checkDownloadSize(body.contentLength())
        val bytes = body.byteStream().use(::readBounded)
        val svgHint = isSvgMime(response.header("Content-Type")) || response.request.url.encodedPath.endsWith(".svg", true)
        return Hop.Content(bytes, svgHint, noStore)
    }

    private fun checkDownloadSize(size: Long) {
        if (size > maxDownloadBytes) {
            val mib = 1024 * 1024
            val limit = if (maxDownloadBytes % mib == 0) "${maxDownloadBytes / mib} MiB" else "$maxDownloadBytes 字节"
            throw ImageLoadException("图片体积超过 $limit")
        }
    }

    private fun readBounded(stream: InputStream): ByteArray {
        val buffer = ByteArray(minOf(16 * 1024, maxDownloadBytes))
        val out = ByteArrayOutputStream()
        while (true) {
            val readLimit = minOf(buffer.size.toLong(), maxDownloadBytes.toLong() - out.size() + 1).toInt()
            val read = stream.read(buffer, 0, readLimit)
            if (read < 0) break
            checkDownloadSize(out.size().toLong() + read)
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun decode(bytes: ByteArray, maxEdgePx: Int, svgHint: Boolean = false): LoadedSnifferImage = try {
        if (bytes.isEmpty()) throw ImageLoadException("图片内容为空")
        if (maxEdgePx <= 0) throw ImageLoadException("预览边长必须大于 0")
        if (svgHint || looksLikeXml(bytes)) decodeSvg(bytes, maxEdgePx)
        else try {
            decodeBitmap(bytes, maxEdgePx)
        } catch (e: Exception) {
            if (e is CancellationException || e is InterruptedException) throw e
            // 原生解码器已经识别到危险尺寸时，绝不能通过备用解码器绕过限制。
            if (e is ImageLoadException && e.message.orEmpty().let { "图片尺寸无效" in it || "图片尺寸超过" in it }) throw e
            val isoFormat = detectIsoBmffImageFormat(bytes) ?: throw e
            decodeIsoBmffWithFfmpeg(bytes, maxEdgePx, isoFormat)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw CancellationException("图片解码已取消").apply { initCause(e) }
    } catch (e: ImageLoadException) {
        throw e
    } catch (_: Exception) {
        throw ImageLoadException("图片损坏或格式不受支持")
    }

    internal fun decodeInlineThumbnail(bytes: ByteArray, maxEdgePx: Int = 160): ImageBitmap? = runCatching {
        if (bytes.size > maxDownloadBytes) return@runCatching null
        decode(bytes, maxEdgePx).bitmap
    }.getOrNull()

    private fun decodeIsoBmffWithFfmpeg(bytes: ByteArray, maxEdgePx: Int, formatLabel: String): LoadedSnifferImage {
        val tempPath = Files.createTempFile("liverec-img-", ".${formatLabel.lowercase()}")
        try {
            Files.write(tempPath, bytes)
            val ffmpegPath = ffmpegPathProvider()
            val ffprobePath = FFmpegEngine.resolveFfprobePath(ffmpegPath)
            val probeBytes = runBoundedProcess(
                listOf(
                    ffprobePath, "-v", "error", "-protocol_whitelist", "file", "-select_streams", "v:0",
                    "-show_entries", "stream=width,height", "-of", "csv=p=0:s=x", tempPath.toString(),
                ),
                timeoutSeconds = 5,
                maxOutputBytes = MAX_FFPROBE_OUTPUT_BYTES,
                formatLabel = formatLabel,
            )
            val dimensions = probeBytes.toString(Charsets.UTF_8).lineSequence()
                .map(String::trim)
                .firstOrNull { it.isNotEmpty() }
                ?.split('x', limit = 2)
                ?.takeIf { it.size == 2 }
            val originalWidth = dimensions?.getOrNull(0)?.toIntOrNull()
                ?: throw ImageLoadException("$formatLabel 图片尺寸读取失败")
            val originalHeight = dimensions?.getOrNull(1)?.toIntOrNull()
                ?: throw ImageLoadException("$formatLabel 图片尺寸读取失败")
            checkDimensions(originalWidth, originalHeight)

            val (targetW, targetH) = fit(originalWidth, originalHeight, maxEdgePx)
            val args = buildList {
                addAll(listOf(
                    ffmpegPath, "-nostdin", "-hide_banner", "-loglevel", "error", "-protocol_whitelist", "file,pipe",
                    "-i", tempPath.toString(), "-map", "0:v:0", "-frames:v", "1",
                ))
                if (targetW != originalWidth || targetH != originalHeight) {
                    addAll(listOf("-vf", "scale=${targetW}:${targetH}:flags=lanczos"))
                }
                addAll(listOf("-f", "image2pipe", "-vcodec", "png", "pipe:1"))
            }
            val pngBytes = runBoundedProcess(
                args,
                timeoutSeconds = 8,
                maxOutputBytes = MAX_FFMPEG_PNG_BYTES,
                formatLabel = formatLabel,
            )
            if (pngBytes.isEmpty()) throw ImageLoadException("$formatLabel 图片解码结果为空")
            val bitmap = Data.makeFromBytes(pngBytes).use { data ->
                Codec.makeFromData(data).use { codec ->
                    if (codec.encodedImageFormat != EncodedImageFormat.PNG) {
                        throw ImageLoadException("$formatLabel 图片解码结果不是 PNG")
                    }
                    checkDimensions(codec.width, codec.height)
                    codec.readPixels().use { pixels ->
                        SkiaImage.makeFromBitmap(pixels.setImmutable()).use { it.toComposeImageBitmap() }
                    }
                }
            }
            return LoadedSnifferImage(bitmap, originalWidth, originalHeight, bytes.size.toLong(), formatLabel)
        } finally {
            Files.deleteIfExists(tempPath)
        }
    }

    private fun runBoundedProcess(
        args: List<String>,
        timeoutSeconds: Long,
        maxOutputBytes: Int,
        formatLabel: String,
    ): ByteArray {
        val builder = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD)
        val environment = builder.environment()
        environment.keys.filter { it.equals("http_proxy", true) || it.equals("https_proxy", true) || it.equals("all_proxy", true) }
            .forEach(environment::remove)
        val process = try {
            builder.start()
        } catch (_: IOException) {
            throw ImageLoadException("$formatLabel 图片解码需要可用的 FFmpeg，请在设置页检查 FFmpeg 路径或直接下载原图")
        }

        val output = ByteArrayOutputStream(minOf(maxOutputBytes, 8 * 1024))
        val outputExceeded = AtomicBoolean(false)
        val drain = FutureTask<ByteArray?> {
            process.inputStream.use { stream ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (output.size().toLong() + count > maxOutputBytes) {
                        outputExceeded.set(true)
                        process.destroyForcibly()
                        return@FutureTask null
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }
        val drainThread = Thread(drain, "liverec-$formatLabel-stdout-drain").apply {
            isDaemon = true
            start()
        }
        try {
            process.outputStream.close()
            val exited = try {
                process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                terminateProcess(process)
                Thread.currentThread().interrupt()
                throw CancellationException("图片解码已取消").apply { initCause(e) }
            }
            if (!exited) {
                terminateProcess(process)
                throw ImageLoadException("$formatLabel 图片解码超时")
            }
            val captured = try {
                drain.get(1, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                terminateProcess(process)
                Thread.currentThread().interrupt()
                throw CancellationException("图片解码已取消").apply { initCause(e) }
            } catch (e: TimeoutException) {
                terminateProcess(process)
                throw ImageLoadException("$formatLabel 图片解码输出读取超时")
            } catch (e: ExecutionException) {
                throw ImageLoadException("$formatLabel 图片解码输出读取失败")
            }
            if (outputExceeded.get()) throw ImageLoadException("$formatLabel 图片解码输出超过大小限制")
            if (process.exitValue() != 0) throw ImageLoadException("$formatLabel 图片解码失败")
            return captured ?: throw ImageLoadException("$formatLabel 图片解码输出超出限制")
        } finally {
            if (process.isAlive) terminateProcess(process)
            runCatching { process.inputStream.close() }
            runCatching { process.outputStream.close() }
            runCatching { process.errorStream.close() }
            if (!drain.isDone) drain.cancel(true)
            if (drainThread.isAlive) drainThread.interrupt()
        }
    }

    private fun terminateProcess(process: Process) {
        if (process.isAlive) process.destroyForcibly()
        try {
            process.waitFor(1, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun decodeBitmap(bytes: ByteArray, maxEdgePx: Int): LoadedSnifferImage = Data.makeFromBytes(bytes).use { data ->
        Codec.makeFromData(data).use { codec ->
            val width = codec.width
            val height = codec.height
            checkDimensions(width, height)
            val format = codec.encodedImageFormat.takeIf { it in BITMAP_FORMATS }
                ?: throw ImageLoadException("不支持这种图片格式")
            val (w, h) = fit(width, height, maxEdgePx)
            val bitmap = codec.readPixels().use { pixels ->
                SkiaImage.makeFromBitmap(pixels.setImmutable()).use { image ->
                    if (w == width && h == height) image.toComposeImageBitmap()
                    else Surface.makeRasterN32Premul(w, h).use { surface ->
                        surface.canvas.drawImageRect(
                            image, Rect.makeWH(width.toFloat(), height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()),
                            SamplingMode.MITCHELL, null, true,
                        )
                        surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
                    }
                }
            }
            LoadedSnifferImage(bitmap, width, height, bytes.size.toLong(), format.name)
        }
    }

    private fun decodeSvg(bytes: ByteArray, maxEdgePx: Int): LoadedSnifferImage {
        if (bytes.size > MAX_SVG_BYTES) throw ImageLoadException("SVG 体积超过 2 MiB")
        val sanitized = sanitizeSvg(bytes) ?: throw ImageLoadException("SVG 含不安全内容、超过复杂度限制或格式不受支持")
        return Data.makeFromBytes(sanitized).use { data ->
            SVGDOM(data).use { dom ->
                val root = dom.root ?: throw ImageLoadException("SVG 无有效图形")
                val (width, height) = root.use {
                    val viewBox = it.viewBox
                    val w = it.width.absolutePixels()
                    val h = it.height.absolutePixels()
                    val ratio = viewBox?.let { box -> box.width.toDouble() / box.height }
                        ?.takeIf { aspect -> aspect.isFinite() && aspect > 0 }
                    val width = svgDimension(w ?: if (h != null && ratio != null) h * ratio else viewBox?.width?.toDouble())
                    val height = svgDimension(h ?: if (w != null && ratio != null) w / ratio else viewBox?.height?.toDouble())
                    checkDimensions(width, height)
                    it.width = SVGLength(width.toFloat())
                    it.height = SVGLength(height.toFloat())
                    width to height
                }
                val (w, h) = fit(width, height, maxEdgePx)
                dom.setContainerSize(width.toFloat(), height.toFloat())
                Surface.makeRasterN32Premul(w, h).use { surface ->
                    surface.canvas.clear(0)
                    surface.canvas.scale(w.toFloat() / width, h.toFloat() / height)
                    dom.render(surface.canvas)
                    val bitmap = surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
                    LoadedSnifferImage(bitmap, width, height, bytes.size.toLong(), "SVG")
                }
            }
        }
    }

    private fun svgDimension(value: Double?): Int {
        if (value == null) return 512
        if (!value.isFinite() || value <= 0) throw ImageLoadException("SVG 尺寸无效")
        if (value > Int.MAX_VALUE) throw ImageLoadException("SVG 尺寸超过 $maxPixels 像素上限")
        return ceil(value).toInt()
    }

    private fun checkDimensions(width: Int, height: Int) {
        if (width <= 0 || height <= 0) throw ImageLoadException("图片尺寸无效")
        if (width.toLong() * height > maxPixels) throw ImageLoadException("图片尺寸超过 $maxPixels 像素上限")
    }

    private inline fun <T> imageResult(fallback: String, action: () -> T): Result<T> = try {
        Result.success(action())
    } catch (e: CancellationException) {
        throw e
    } catch (e: ImageLoadException) {
        Result.failure(e)
    } catch (_: SocketTimeoutException) {
        Result.failure(IOException("图片读取超时，请重试"))
    } catch (_: Exception) {
        // 不传递可能含有 Cookie、Referer 或签名地址的原始异常和异常链。
        Result.failure(IOException(fallback))
    }

    companion object {
        private val sharedInitialized = AtomicBoolean(false)
        val shared: SnifferImageRepository by lazy {
            sharedInitialized.set(true)
            SnifferImageRepository()
        }

        fun clearPrivateCacheIfInitialized() {
            if (sharedInitialized.get()) {
                shared.clearPrivateCache()
            }
        }

        private const val TAG = "SnifferImageRepository"
        private const val MAX_REDIRECTS = 8
        private const val MAX_MEMORY_ENTRIES = 2048
        private const val MAX_TRACKED_FAILURES = 1024
        private const val MAX_FFPROBE_OUTPUT_BYTES = 4 * 1024
        private const val MAX_FFMPEG_PNG_BYTES = 32 * 1024 * 1024
        private val FAILURE_COOLDOWN_NANOS = SECONDS.toNanos(15)
        private val CACHE_FILE_NAME = Regex("""[a-f0-9]{64}\.img(?:\.[0-9]+\.part)?""")
        private val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
        private val BITMAP_FORMATS = setOf(
            EncodedImageFormat.PNG, EncodedImageFormat.JPEG, EncodedImageFormat.WEBP,
            EncodedImageFormat.GIF, EncodedImageFormat.BMP, EncodedImageFormat.ICO, EncodedImageFormat.HEIF,
        )
        // 多个仓库实例也不能同时操作同一套磁盘文件；不持有 stateLock 等待磁盘。
        private val diskLock = Any()

        private fun defaultCacheDir() = File(System.getProperty("user.home") ?: ".", ".liverec/cache/sniffer_images")

        private fun defaultImageClient() = OkHttpClient.Builder()
            .connectTimeout(5, SECONDS)
            .readTimeout(8, SECONDS)
            .callTimeout(12, SECONDS)
            .build()

        private fun isAllowedAddress(address: InetAddress, allowLoopback: Boolean): Boolean {
            if (address.isLoopbackAddress) return allowLoopback
            if (address.isAnyLocalAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
            val ip = address.address
            val first = ip[0].toInt() and 0xff
            val second = ip[1].toInt() and 0xff
            return if (ip.size == 16) {
                first in 0x20..0x3f && !(first == 0x20 && second == 0x02)
            } else {
                first in 1..223 && !(first == 100 && second in 64..127) && !(first == 198 && second in 18..19)
            }
        }

        private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean = a.scheme == b.scheme && a.host == b.host && a.port == b.port

        private fun cacheKey(resource: CapturedResource, maxEdgePx: Int): Key {
            fun part(value: String?) = "${value?.length ?: -1}:${value.orEmpty()}"
            val auth = sha256("${part(resource.referer)}|${part(resource.cookieHeader)}")
            return Key(sha256("${resource.url}|$maxEdgePx|$auth"), resource.cookieHeader != null)
        }

        private fun sha256(value: String): String = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)),
        )
    }
}

internal fun detectIsoBmffImageFormat(bytes: ByteArray): String? {
    if (bytes.size < 16 || String(bytes, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
    val boxSize = ((bytes[0].toLong() and 0xff) shl 24) or
        ((bytes[1].toLong() and 0xff) shl 16) or
        ((bytes[2].toLong() and 0xff) shl 8) or
        (bytes[3].toLong() and 0xff)
    if (boxSize < 16L) return null
    val boxEnd = minOf(boxSize, bytes.size.toLong(), 256L).toInt()
    val brands = ArrayList<String>(1 + (boxEnd - 16).coerceAtLeast(0) / 4)
    brands += String(bytes, 8, 4, Charsets.ISO_8859_1)
    var offset = 16
    while (offset + 4 <= boxEnd) {
        brands += String(bytes, offset, 4, Charsets.ISO_8859_1)
        offset += 4
    }
    return when {
        brands.any { it == "avif" || it == "avis" } -> "AVIF"
        brands.any { it in HEIF_BRANDS } -> "HEIF"
        else -> null
    }
}

private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1")

private fun fit(width: Int, height: Int, maxEdgePx: Int): Pair<Int, Int> {
    val scale = minOf(1.0, maxEdgePx.toDouble() / maxOf(width, height))
    return (width * scale).roundToInt().coerceIn(1, maxEdgePx) to (height * scale).roundToInt().coerceIn(1, maxEdgePx)
}

private fun isSvgMime(value: String?): Boolean = value?.substringBefore(';')?.trim().equals("image/svg+xml", true)

private fun looksLikeXml(bytes: ByteArray): Boolean {
    // 把 XML、前置声明和注释都交给安全解析器，由它验证根节点是否确实是 SVG。
    val first = bytes.getOrNull(0)?.toInt()
    val second = bytes.getOrNull(1)?.toInt()
    if ((first == -1 && second == -2) || (first == -2 && second == -1)) return true // UTF-16 BOM
    var i = if (first == -17 && second == -69 && bytes.getOrNull(2)?.toInt() == -65) 3 else 0
    while (i < bytes.size && bytes[i].toInt() in XML_LEADING_BYTES) i++
    return bytes.getOrNull(i)?.toInt() == '<'.code
}

private fun SVGLength.absolutePixels(): Double? = when (unit) {
    SVGLengthUnit.NUMBER, SVGLengthUnit.PX -> value.toDouble()
    SVGLengthUnit.CM -> value * (96.0 / 2.54)
    SVGLengthUnit.MM -> value * (96.0 / 25.4)
    SVGLengthUnit.IN -> value * 96.0
    SVGLengthUnit.PT -> value * (96.0 / 72.0)
    SVGLengthUnit.PC -> value * 16.0
    else -> null
}

private const val MAX_SVG_BYTES = 2 * 1024 * 1024
private const val MAX_SVG_NODES = 4000
private const val MAX_SVG_DEPTH = 64
private const val MAX_SVG_EXPANDED_NODES = 16_000
private const val SVG_NS = "http://www.w3.org/2000/svg"
private const val XLINK_NS = "http://www.w3.org/1999/xlink"
private val XML_LEADING_BYTES = setOf(0, 9, 10, 13, 32)
private val DANGEROUS_SVG = Regex("""<!DOCTYPE|<!ENTITY|<(?:[\w.-]+:)?(?:script|foreignObject)|javascript\s*:""", RegexOption.IGNORE_CASE)
private val JAVASCRIPT = Regex("""javascript\s*:""", RegexOption.IGNORE_CASE)
private val EVENT_ATTRIBUTE = Regex("on[a-z]+")
private val FRAGMENT = Regex("""#[\w.:-]+""")
private val URL_START = Regex("""\burl\s*\(""", RegexOption.IGNORE_CASE)
private val LOCAL_URL = Regex("""\burl\s*\(\s*(['"]?)(#[\w.:-]+)\1\s*\)""", RegexOption.IGNORE_CASE)
// 只支持静态矢量；不交给 Skia 处理内部图片、任意样式表或会开额外缓冲区的滤镜/蒙版。
private val SVG_ELEMENTS = setOf(
    "svg", "g", "defs", "symbol", "use", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
    "linearGradient", "radialGradient", "stop", "clipPath", "text", "tspan", "title", "desc",
)

private class SvgNode {
    val children = mutableListOf<SvgNode>()
    val references = mutableListOf<String>()
    var expandedNodes = 0
    var expandedDepth = 0
}

/** 用禁用 DTD/外部实体的流式 XML 解析器重建文档，不把原始标记送进原生解析器。 */
private fun sanitizeSvg(rawBytes: ByteArray): ByteArray? {
    if (rawBytes.size > MAX_SVG_BYTES ||
        DANGEROUS_SVG.containsMatchIn(rawBytes.toString(Charsets.ISO_8859_1).replace("\u0000", ""))) return null
    return try {
        val reader = XMLInputFactory.newDefaultFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setXMLResolver { _, _, _, _ -> throw XMLStreamException("禁止外部 XML 资源") }
        }.createXMLStreamReader(rawBytes.inputStream())
        try {
            val output = ByteArrayOutputStream()
            val writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(output, "UTF-8")
            try {
                if (!copySafeSvg(reader, writer)) return null
                writer.flush()
                output.toByteArray().takeIf { it.size <= MAX_SVG_BYTES }
            } finally {
                writer.close()
            }
        } finally {
            reader.close()
        }
    } catch (_: XMLStreamException) {
        null
    }
}

private fun copySafeSvg(reader: XMLStreamReader, writer: XMLStreamWriter): Boolean {
    val ids = mutableMapOf<String, SvgNode>()
    val parents = mutableListOf<SvgNode>()
    var root: SvgNode? = null
    var count = 0
    while (reader.hasNext()) {
        when (reader.next()) {
            XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE, XMLStreamConstants.PROCESSING_INSTRUCTION -> return false
            XMLStreamConstants.START_ELEMENT -> {
                val name = reader.localName
                if (++count > MAX_SVG_NODES || parents.size >= MAX_SVG_DEPTH || reader.attributeCount > 64 ||
                    name !in SVG_ELEMENTS || (!reader.namespaceURI.isNullOrEmpty() && reader.namespaceURI != SVG_NS)) return false
                val node = SvgNode()
                writer.writeStartElement(name)
                if (parents.isEmpty()) {
                    if (root != null || name != "svg") return false
                    root = node
                    writer.writeDefaultNamespace(SVG_NS)
                    writer.writeNamespace("xlink", XLINK_NS)
                } else {
                    parents.last().children.add(node)
                }
                parents.add(node)
                var hasHref = false
                for (i in 0 until reader.attributeCount) {
                    val attr = reader.getAttributeLocalName(i)
                    val lower = attr.lowercase()
                    val namespace = reader.getAttributeNamespace(i).orEmpty()
                    val value = reader.getAttributeValue(i)
                    if (JAVASCRIPT.containsMatchIn(value)) return false
                    if (EVENT_ATTRIBUTE.matches(lower)) continue
                    if (lower == "href" || lower == "src") {
                        val fragment = value.trim()
                        if (!FRAGMENT.matches(fragment)) return false
                        if (lower == "href" && (namespace.isEmpty() || namespace == XLINK_NS)) {
                            if (hasHref) return false
                            hasHref = true
                            node.references.add(fragment.drop(1))
                            writer.writeAttribute("xlink", XLINK_NS, "href", fragment)
                        }
                        continue
                    }
                    if (namespace.isNotEmpty()) continue // 不转发 xml:base 或其他可改变资源解析的属性。
                    if ('\\' in value || "/*" in value || (lower == "style" && '@' in value)) return false
                    for (url in URL_START.findAll(value)) {
                        val local = LOCAL_URL.matchAt(value, url.range.first) ?: return false
                        node.references.add(local.groupValues[2].drop(1))
                    }
                    if (attr == "id" && ids.put(value, node) != null) return false
                    writer.writeAttribute(attr, value)
                }
            }
            XMLStreamConstants.END_ELEMENT -> {
                writer.writeEndElement()
                parents.removeAt(parents.lastIndex)
            }
            XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                if (JAVASCRIPT.containsMatchIn(reader.text)) return false
                if (parents.isNotEmpty()) writer.writeCharacters(reader.text)
            }
        }
    }
    return root?.let { checkSvgExpansion(it, ids) } == true
}

/** 即使只引用本文件内的 ID，也拒绝递归和少量节点反复复用造成的渲染膨胀。 */
private fun checkSvgExpansion(root: SvgNode, ids: Map<String, SvgNode>): Boolean {
    fun visit(node: SvgNode, depth: Int): Boolean {
        if (depth > MAX_SVG_DEPTH || node.expandedNodes < 0) return false
        if (node.expandedNodes > 0) return depth + node.expandedDepth - 1 <= MAX_SVG_DEPTH
        node.expandedNodes = -1
        var cost = 1
        var childDepth = 0
        fun add(child: SvgNode): Boolean {
            if (!visit(child, depth + 1)) return false
            cost += child.expandedNodes
            childDepth = maxOf(childDepth, child.expandedDepth)
            return cost <= MAX_SVG_EXPANDED_NODES
        }
        for (child in node.children) if (!add(child)) return false
        for (id in node.references) ids[id]?.let { if (!add(it)) return false }
        node.expandedNodes = cost
        node.expandedDepth = childDepth + 1
        return true
    }
    return visit(root, 1)
}
