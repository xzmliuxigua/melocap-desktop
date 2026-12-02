package com.liverec.desktop.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class AvatarCacheTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Before
    fun setUp() {
        AvatarCache.resetForTest(cacheDir = temp.newFolder("avatars"))
    }

    @After
    fun tearDown() {
        AvatarCache.resetForTest()
    }

    private fun makePngBytes(width: Int, height: Int, argb: Int): ByteArray =
        Surface.makeRasterN32Premul(width, height).use { surface ->
            Paint().use { paint ->
                paint.color = argb
                surface.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), paint)
            }
            surface.makeImageSnapshot().use { img ->
                checkNotNull(img.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            }
        }

    private fun sampleColor(bitmap: androidx.compose.ui.graphics.ImageBitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(
            buffer = pixels,
            startX = 0,
            startY = 0,
            width = bitmap.width,
            height = bitmap.height,
            bufferOffset = 0,
            stride = bitmap.width,
        )
        return pixels[pixels.size / 2]
    }

    @Test
    fun `expired disk cache returns immediately without waiting for slow network and refreshes in background`() = runBlocking {
        val key = "bilibili:23197314"
        val cacheFile = AvatarCache.cacheFileForTest(key)
        cacheFile.writeBytes(makePngBytes(64, 64, 0xFFCC3344.toInt()))
        cacheFile.setLastModified(System.currentTimeMillis() - (AvatarCache.TTL_MILLIS + 60_000L))

        val networkEntered = CountDownLatch(1)
        val allowNetworkFinish = CountDownLatch(1)
        val fetchCount = AtomicInteger(0)
        AvatarCache.networkFetcher = {
            fetchCount.incrementAndGet()
            networkEntered.countDown()
            assertTrue(allowNetworkFinish.await(5, TimeUnit.SECONDS))
            makePngBytes(64, 64, 0xFF22AA66.toInt())
        }

        // 网络线程刻意卡住时，getOrFetch 依然必须立刻返回旧图而不阻塞
        val immediate = AvatarCache.getOrFetch(key, "https://example.com/new.png")
        assertNotNull(immediate)
        assertEquals(0xFFCC3344.toInt(), sampleColor(immediate!!))
        assertTrue("后台刷新请求应已发起", networkEntered.await(2, TimeUnit.SECONDS))
        assertEquals(0, AvatarCache.revisionOf(key))

        // 放行后台刷新后，应完成更新并递增版本号通知 UI
        allowNetworkFinish.countDown()
        AvatarCache.awaitInFlightForTest(key)
        assertEquals(1, fetchCount.get())
        assertEquals(1, AvatarCache.revisionOf(key))
        val updated = AvatarCache.cachedSync(key)
        assertNotNull(updated)
        assertEquals(0xFF22AA66.toInt(), sampleColor(updated!!))
    }

    @Test
    fun `concurrent requests for same sessionKey deduplicate into a single network fetch`() = runBlocking {
        val key = "bilibili:21919321"
        val fetchCount = AtomicInteger(0)
        val networkEntered = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)

        AvatarCache.networkFetcher = {
            fetchCount.incrementAndGet()
            networkEntered.countDown()
            assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
            makePngBytes(64, 64, 0xFF3366FF.toInt())
        }

        coroutineScope {
            val jobs = List(6) {
                async(Dispatchers.Default) {
                    AvatarCache.getOrFetch(key, "https://example.com/avatar.png")
                }
            }
            assertTrue(networkEntered.await(2, TimeUnit.SECONDS))
            allowFinish.countDown()
            val results = jobs.awaitAll()
            results.forEach { assertNotNull(it) }
        }
        assertEquals("并发同 key 请求必须复用同一次下载", 1, fetchCount.get())
    }

    @Test
    fun `failed network fetch triggers cooldown backoff and avoids retry storm`() = runBlocking {
        val key = "bilibili:21669525"
        val clock = AtomicLong(1_000_000L)
        val attempts = AtomicInteger(0)
        AvatarCache.clockMillis = { clock.get() }
        AvatarCache.networkFetcher = {
            if (attempts.incrementAndGet() == 1) {
                throw IOException("Connect timed out")
            }
            makePngBytes(48, 48, 0xFF1188CC.toInt())
        }

        // 第 1 次失败并进入 15 分钟冷却期
        assertNull(AvatarCache.getOrFetch(key, "https://example.com/a.png"))
        assertEquals(1, attempts.get())

        // 1 分钟后重试仍处于退避期，不能继续打网
        clock.addAndGet(60_000L)
        assertNull(AvatarCache.getOrFetch(key, "https://example.com/a.png"))
        assertEquals(1, attempts.get())

        // 超过 15 分钟退避期后允许重新拉取并恢复缓存
        clock.addAndGet(AvatarCache.FAILED_RETRY_COOLDOWN_MILLIS)
        val recovered = AvatarCache.getOrFetch(key, "https://example.com/a.png")
        assertNotNull(recovered)
        assertEquals(2, attempts.get())
    }

    @Test
    fun `oversized avatar is downscaled to at most 256px and compacted on disk preserving mtime`() = runBlocking {
        val key = "bilibili:23929781"
        val file = AvatarCache.cacheFileForTest(key)
        val largeBytes = makePngBytes(1024, 1024, 0xFF8844EE.toInt())
        file.writeBytes(largeBytes)
        val staleMtime = System.currentTimeMillis() - (AvatarCache.TTL_MILLIS + 2 * 24 * 60 * 60 * 1000L)
        file.setLastModified(staleMtime)

        val bitmap = AvatarCache.loadCachedOrDisk(key)
        assertNotNull(bitmap)
        assertTrue("缩放后宽度不应超过 ${AvatarCache.MAX_AVATAR_PX}", bitmap!!.width <= AvatarCache.MAX_AVATAR_PX)
        assertTrue("缩放后高度不应超过 ${AvatarCache.MAX_AVATAR_PX}", bitmap.height <= AvatarCache.MAX_AVATAR_PX)
        assertEquals(AvatarCache.MAX_AVATAR_PX, bitmap.width)
        assertEquals(AvatarCache.MAX_AVATAR_PX, bitmap.height)
        assertTrue("回写后文件体积应明显缩小", file.length() < largeBytes.size)
        assertTrue(
            "压缩回写应保留原 mtime（误差 <= 2000ms），以免误刷新已过期标记",
            abs(file.lastModified() - staleMtime) <= 2_000L,
        )
    }

    @Test
    fun `preloadFromDisk warms memory cache for synchronous lookup`() = runBlocking {
        val key1 = "bilibili:1001"
        val key2 = "douyu:2002"
        AvatarCache.cacheFileForTest(key1).writeBytes(makePngBytes(40, 40, 0xFFAA5500.toInt()))
        AvatarCache.cacheFileForTest(key2).writeBytes(makePngBytes(40, 40, 0xFF0055AA.toInt()))

        assertNull(AvatarCache.cachedSync(key1))
        assertNull(AvatarCache.cachedSync(key2))

        AvatarCache.preloadFromDisk(listOf(key1, key2, key1, ""))

        assertNotNull(AvatarCache.cachedSync(key1))
        assertNotNull(AvatarCache.cachedSync(key2))
    }
}
