package com.liverec.desktop.ui.editing

import com.liverec.desktop.core.WindowsTimerPrecision
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.editing.UNKNOWN_MATERIAL_MILLIS
import com.liverec.desktop.player.FfmpegVideoSource
import com.liverec.desktop.player.MediaInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPlayerTest {

    @Test
    fun `computePreviewSliceStart maps timeline cursor to source time with speed and clamping`() {
        // 2x 倍速：时间线推进 2.5s 对应原素材推进 5.0s
        val (cursor2x, local2x) = computePreviewSliceStart(
            cursorMillis = 12_500L,
            sliceAtMillis = 10_000L,
            sliceInMillis = 2_000L,
            sliceDurationMillis = 4_000L,
            speed = 2f,
        )
        assertEquals(12_500L, cursor2x)
        assertEquals(7_000L, local2x)

        // 0.5x 慢放：时间线推进 4s 对应原素材推进 2s
        val (cursorHalf, localHalf) = computePreviewSliceStart(
            cursorMillis = 4_000L,
            sliceAtMillis = 0L,
            sliceInMillis = 1_000L,
            sliceDurationMillis = 10_000L,
            speed = 0.5f,
        )
        assertEquals(4_000L, cursorHalf)
        assertEquals(3_000L, localHalf)

        // 越界倍速被夹在 [0.25f, 4f]
        val (_, localClampedHigh) = computePreviewSliceStart(
            cursorMillis = 1_000L,
            sliceAtMillis = 0L,
            sliceInMillis = 0L,
            sliceDurationMillis = 2_000L,
            speed = 10f,
        )
        assertEquals(4_000L, localClampedHigh)

        val (_, localClampedLow) = computePreviewSliceStart(
            cursorMillis = 4_000L,
            sliceAtMillis = 0L,
            sliceInMillis = 0L,
            sliceDurationMillis = 8_000L,
            speed = 0.05f,
        )
        assertEquals(1_000L, localClampedLow)
    }

    @Test
    fun `computeScrubLocalMillis respects speed and clamps within slice bounds`() {
        val file = File("sample.mp4")
        val fastSlice = ExportSlice(
            file = file,
            inMillis = 10_000L,
            outMillis = 20_000L,
            atMillis = 5_000L,
            speed = 2f,
        )
        // 成片 7s 处 = 切片内 2s -> 2x 对应素材 10s + 4s = 14s
        assertEquals(14_000L, computeScrubLocalMillis(7_000L, fastSlice))
        // 超出切片末尾应夹到 outMillis
        assertEquals(20_000L, computeScrubLocalMillis(15_000L, fastSlice))
        // 早于切片起点应夹到 inMillis
        assertEquals(10_000L, computeScrubLocalMillis(2_000L, fastSlice))
    }

    @Test
    fun `applyPcm16Gain handles mute attenuation unity and saturating boost`() {
        fun encodeSamples(vararg samples: Short): ByteArray {
            val out = ByteArray(samples.size * 2)
            samples.forEachIndexed { idx, s ->
                out[idx * 2] = (s.toInt() and 0xFF).toByte()
                out[idx * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
            }
            return out
        }

        fun decodeSamples(bytes: ByteArray): ShortArray {
            val out = ShortArray(bytes.size / 2)
            for (i in out.indices) {
                out[i] = ((bytes[i * 2 + 1].toInt() shl 8) or (bytes[i * 2].toInt() and 0xFF)).toShort()
            }
            return out
        }

        // 静音清零
        val muted = encodeSamples(10_000, -12_000)
        applyPcm16Gain(muted, muted.size, 0f)
        assertArrayEquals(shortArrayOf(0, 0), decodeSamples(muted))

        // 减半
        val half = encodeSamples(10_000, -12_000)
        applyPcm16Gain(half, half.size, 0.5f)
        assertArrayEquals(shortArrayOf(5_000, -6_000), decodeSamples(half))

        // 1.0x 原样不变
        val unity = encodeSamples(12_345, -23_456)
        applyPcm16Gain(unity, unity.size, 1f)
        assertArrayEquals(shortArrayOf(12_345, -23_456), decodeSamples(unity))

        // 2.0x 增益且饱和夹到 [-32768, 32767]
        val boosted = encodeSamples(10_000, 25_000, -25_000)
        applyPcm16Gain(boosted, boosted.size, 2f)
        assertArrayEquals(shortArrayOf(20_000, 32_767, -32_768), decodeSamples(boosted))
    }

    @Test
    fun `canContinueSeamlessSlice matches only contiguous same-file compatible slices`() {
        val fileA = File("a.mp4")
        val fileB = File("b.mp4")
        val s1 = ExportSlice(fileA, inMillis = 0L, outMillis = 10_000L, atMillis = 0L, volume = 1f, speed = 1.5f)
        val s2SameVol = ExportSlice(fileA, inMillis = 10_000L, outMillis = 20_000L, atMillis = s1.durationMillis, volume = 1f, speed = 1.5f)
        val s2DiffVol = s2SameVol.copy(volume = 0.6f)
        val s2Muted = s2SameVol.copy(muted = true)
        val s2DiffSpeed = s2SameVol.copy(speed = 2f)
        val s2Jump = s2SameVol.copy(inMillis = 15_000L, outMillis = 25_000L)
        val s2OtherFile = s2SameVol.copy(file = fileB)
        val s2Still = s2SameVol.copy(isStill = true)

        assertTrue(canContinueSeamlessSlice(s1, s2SameVol))
        assertTrue("仅调整非静音音量时可直接热改增益无缝衔接", canContinueSeamlessSlice(s1, s2DiffVol))
        assertFalse(canContinueSeamlessSlice(s1, s2Muted))
        assertFalse(canContinueSeamlessSlice(s1, s2DiffSpeed))
        assertFalse(canContinueSeamlessSlice(s1, s2Jump))
        assertFalse(canContinueSeamlessSlice(s1, s2OtherFile))
        assertFalse(canContinueSeamlessSlice(s1, s2Still))
    }

    @Test
    fun `isPreviewAudioClockHealthy scales expected progress by playback speed`() {
        assertTrue(isPreviewAudioClockHealthy(advancedSourceMs = 2_900L, wallElapsedMs = 3_000L, speed = 1f))
        assertFalse(isPreviewAudioClockHealthy(advancedSourceMs = 200L, wallElapsedMs = 3_000L, speed = 1f))
        // 2x 倍速 3 秒至少应推进 2000ms 原素材时间
        assertFalse(isPreviewAudioClockHealthy(advancedSourceMs = 1_500L, wallElapsedMs = 3_000L, speed = 2f))
        assertTrue(isPreviewAudioClockHealthy(advancedSourceMs = 5_800L, wallElapsedMs = 3_000L, speed = 2f))
    }

    @Test
    fun `BoundedLruCache evicts least recently used entries and clears all resources`() {
        val evicted = mutableListOf<String>()
        val cache = BoundedLruCache<Int, String>(maxEntries = 3) { evicted += it }

        cache.put(1, "v1")
        cache.put(2, "v2")
        cache.put(3, "v3")
        // 访问 key=1 使其成为最近使用，最旧的变为 key=2
        assertEquals("v1", cache.get(1))

        cache.put(4, "v4")
        assertEquals(3, cache.size())
        assertEquals(listOf("v2"), evicted)
        assertNull(cache.get(2))
        assertNotNull(cache.get(1))

        cache.clear()
        assertEquals(0, cache.size())
        assertEquals(4, evicted.size)
        assertTrue(evicted.containsAll(listOf("v1", "v2", "v3", "v4")))
    }

    @Test
    fun `FfmpegVideoSource honors custom poolSize to avoid 8x scrub allocations`() {
        val info = MediaInfo(
            width = 160,
            height = 90,
            fps = 30.0,
            durationMillis = 5_000L,
            hasVideo = true,
            hasAudio = false,
            videoCodec = "h264",
            audioCodec = "",
        )
        val defaultSrc = FfmpegVideoSource("ffmpeg", File("missing.mp4"), info)
        val scrubSrc = FfmpegVideoSource("ffmpeg", File("missing.mp4"), info, poolSize = 1, singleFrame = true)
        assertEquals(8, defaultSrc.bufferPoolSize)
        assertEquals(1, scrubSrc.bufferPoolSize)
        defaultSrc.stop()
        scrubSrc.stop()
    }

    @Test
    fun `resolveMaterialCoverTarget maps multi-part recordings gaps and mediaOffsetMillis accurately`() {
        val part0 = File("seg_000.flv")
        val part1 = File("seg_001.flv")
        val coalesced = File("session.mp4")

        val multiPart = ClipMaterial(
            parts = listOf(
                MaterialPart(part0, startMillis = 0L, endMillis = 600_000L),
                // 中间 600s..1200s 被删掉的空洞
                MaterialPart(part1, startMillis = 1_200_000L, endMillis = 1_800_000L),
            ),
        )
        assertEquals(part0 to 15, resolveMaterialCoverTarget(multiPart, 15_000L))
        assertEquals(part1 to 300, resolveMaterialCoverTarget(multiPart, 1_500_000L))
        // 空洞内坐标落到后一个可用分片起点
        assertEquals(part1 to 0, resolveMaterialCoverTarget(multiPart, 800_000L))
        // 恰好落在末尾边界回退到末段结束前 1 秒
        assertEquals(part1 to 599, resolveMaterialCoverTarget(multiPart, 1_800_000L))

        val withOffset = ClipMaterial(
            parts = listOf(
                MaterialPart(coalesced, startMillis = 1_200_000L, endMillis = 1_800_000L, mediaOffsetMillis = 600_000L),
            ),
        )
        assertEquals(coalesced to 900, resolveMaterialCoverTarget(withOffset, 1_500_000L))

        val unknownEnd = ClipMaterial(
            parts = listOf(MaterialPart(part0, startMillis = 0L, endMillis = UNKNOWN_MATERIAL_MILLIS)),
        )
        assertEquals(part0 to 42, resolveMaterialCoverTarget(unknownEnd, 42_500L))
    }

    @Test
    fun `CoverFrameCache enforces Semaphore 3 deduplicates same key and falls back to offset 0`() = runBlocking {
        val tempDir = Files.createTempDirectory("cover-cache-test").toFile()
        try {
            val cacheDir = File(tempDir, "covers")
            val active = AtomicInteger(0)
            val maxConcurrent = AtomicInteger(0)
            val totalCalls = AtomicInteger(0)

            val cache = CoverFrameCache(
                cacheDir = cacheDir,
                extractCover = { _, target, offset ->
                    totalCalls.incrementAndGet()
                    val now = active.incrementAndGet()
                    maxConcurrent.accumulateAndGet(now) { prev, next -> if (next > prev) next else prev }
                    try {
                        delay(40L)
                        // 模拟偏移 99s 抽帧失败，回退 0s 成功
                        if (offset == 99) {
                            false
                        } else {
                            target.writeBytes(byteArrayOf(1, 2, 3, 4))
                            true
                        }
                    } finally {
                        active.decrementAndGet()
                    }
                },
                semaphore = Semaphore(3),
                useSharedDir = false,
            )

            // 12 个不同视频并发抽帧，并发峰值绝不能超过 3
            val videos = (1..12).map { i -> File(tempDir, "v$i.mp4").apply { writeBytes(byteArrayOf(i.toByte())) } }
            val results = videos.map { v -> async { cache.frameFor(v, offsetSeconds = 3) } }.awaitAll()
            assertTrue(results.all { it != null && it.isFile })
            assertTrue("并发数应受限 <= 3，实际=${maxConcurrent.get()}", maxConcurrent.get() <= 3)

            // 同一视频同一偏移并发 6 次请求，只能触发 1 次抽取
            val sharedVideo = File(tempDir, "dup.mp4").apply { writeBytes(byteArrayOf(9, 9)) }
            val callsBefore = totalCalls.get()
            val dupResults = (1..6).map { async { cache.frameFor(sharedVideo, offsetSeconds = 5) } }.awaitAll()
            assertTrue(dupResults.all { it != null && it.isFile })
            assertEquals(1, totalCalls.get() - callsBefore)

            // frameForMaterial 指定偏移抽帧失败时自动回退 0 秒
            val fallbackVideo = File(tempDir, "fallback.mp4").apply { writeBytes(byteArrayOf(7)) }
            val material = ClipMaterial(listOf(MaterialPart(fallbackVideo, 0L, 120_000L)))
            val fallbackCover = cache.frameForMaterial(material, inMillis = 99_000L)
            assertNotNull(fallbackCover)
            assertTrue(fallbackCover!!.isFile)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `PreviewPlayer release safely ignores subsequent calls and clears state`() {
        val player = PreviewPlayer("ffmpeg")
        player.setSlices(emptyList(), 0L)
        player.play()
        assertFalse(player.playing.value)
        player.beginScrub()
        player.seekTo(1_000L)
        player.endScrub()
        player.release()

        // 释放后再调用控制方法不抛异常、不重新进入播放态
        player.setSlices(listOf(ExportSlice(File("missing.mp4"), 0L, 5_000L, 0L)), 5_000L)
        player.play()
        player.seekTo(2_000L)
        player.beginScrub()
        player.endScrub()
        assertFalse(player.playing.value)
        assertNull(player.frame.value)
    }

    @Test
    fun `PreviewPlayer release does not close ManagedSkiaFrame held by active consumer`() = runBlocking {
        val tempDir = Files.createTempDirectory("preview-skia-life").toFile()
        val player = PreviewPlayer("ffmpeg")
        try {
            val pngFile = File(tempDir, "still.png")
            val bmp = Bitmap()
            bmp.allocPixels(ImageInfo(4, 4, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))
            bmp.installPixels(ByteArray(4 * 4 * 4) { 0x7F })
            val encoded = Image.makeFromBitmap(bmp).use { it.encodeToData(EncodedImageFormat.PNG) }
            bmp.close()
            assertNotNull(encoded)
            pngFile.writeBytes(encoded!!.bytes)

            val slice = ExportSlice(pngFile, inMillis = 0L, outMillis = 3_000L, atMillis = 0L, isStill = true)
            player.setSlices(listOf(slice), 3_000L)
            val published = withTimeout(3_000L) {
                player.frame.first { it != null }!!
            }

            assertTrue("消费者绘制前必须能成功获取引用", published.tryAcquire())
            // 模拟 Compose 渲染层仍持有 published 引用期间调用 release()
            player.release()
            assertNull(player.frame.value)
            assertFalse("消费者仍持有引用时底层 SkiaImage 绝不能被提前释放", published.isReleased)
            published.release()
            assertTrue("消费者归还最后一份引用后必须释放底层 SkiaImage", published.isReleased)
        } finally {
            player.release()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `PreviewPlayer acquires WindowsTimerPrecision only during playback and releases on pause and release`() = runBlocking {
        val beginCount = AtomicInteger(0)
        val endCount = AtomicInteger(0)
        WindowsTimerPrecision.installBackendForTest(object : WindowsTimerPrecision.Backend {
            override fun beginPeriod(periodMs: Int): Boolean {
                beginCount.incrementAndGet()
                return true
            }

            override fun endPeriod(periodMs: Int): Boolean {
                endCount.incrementAndGet()
                return true
            }
        })
        val tempDir = Files.createTempDirectory("preview-timer-lease").toFile()
        val player = PreviewPlayer("ffmpeg")
        try {
            val pngFile = File(tempDir, "still.png")
            val bmp = Bitmap()
            bmp.allocPixels(ImageInfo(4, 4, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))
            bmp.installPixels(ByteArray(4 * 4 * 4) { 0x44 })
            val encoded = Image.makeFromBitmap(bmp).use { it.encodeToData(EncodedImageFormat.PNG) }
            bmp.close()
            pngFile.writeBytes(encoded!!.bytes)

            val slice = ExportSlice(pngFile, inMillis = 0L, outMillis = 2_000L, atMillis = 0L, isStill = true)
            player.setSlices(listOf(slice), 2_000L)
            assertEquals(0, WindowsTimerPrecision.activeLeaseCount)

            player.play()
            withTimeout(2_000L) {
                while (WindowsTimerPrecision.activeLeaseCount == 0) delay(10)
            }
            assertTrue(WindowsTimerPrecision.isActive)

            player.pause()
            withTimeout(2_000L) {
                while (WindowsTimerPrecision.activeLeaseCount != 0) delay(10)
            }
            assertFalse(WindowsTimerPrecision.isActive)
            assertEquals(beginCount.get(), endCount.get())

            player.play()
            withTimeout(2_000L) {
                while (WindowsTimerPrecision.activeLeaseCount == 0) delay(10)
            }
            player.release()
            withTimeout(2_000L) {
                while (WindowsTimerPrecision.activeLeaseCount != 0) delay(10)
            }
            assertFalse(WindowsTimerPrecision.isActive)
            assertEquals(beginCount.get(), endCount.get())
        } finally {
            player.release()
            WindowsTimerPrecision.installBackendForTest(null)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `FfmpegVideoSource stop is irreversible so late start never spawns orphan ffmpeg`() {
        val info = MediaInfo(
            width = 320,
            height = 180,
            fps = 30.0,
            durationMillis = 5_000L,
            hasVideo = true,
            hasAudio = false,
            videoCodec = "h264",
            audioCodec = "",
        )
        val src = FfmpegVideoSource("nonexistent-ffmpeg-binary", File("missing.mp4"), info, poolSize = 1, singleFrame = true)
        src.stop()
        val startedAt = System.currentTimeMillis()
        src.start(1_000L)
        val elapsed = System.currentTimeMillis() - startedAt
        assertTrue("已 stop 的解码源再次 start 应立刻返回而不启动进程，耗时=${elapsed}ms", elapsed < 500L)
        assertNull(src.readFrame())
    }

    @Test
    fun `drainAlignedPcmFrames preserves unaligned tail bytes across pipe reads without corruption`() {
        // 3 个立体声 16bit PCM 帧（每帧 4 字节，共 12 字节）
        val original = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        // 故意切成非 4 字节对齐的碎片：1, 2, 3, 1, 5 字节
        val splits = intArrayOf(1, 2, 3, 1, 5)
        val chunk = ByteArray(16)
        val output = ByteArrayOutputStream()
        var cursor = 0
        var remainder = 0

        for (pieceLen in splits) {
            System.arraycopy(original, cursor, chunk, remainder, pieceLen)
            cursor += pieceLen
            val total = remainder + pieceLen
            remainder = drainAlignedPcmFrames(chunk, total, frameSize = 4) { usable ->
                output.write(chunk, 0, usable)
            }
        }

        assertEquals(0, remainder)
        assertArrayEquals(original, output.toByteArray())
    }

    @Test
    fun `PreviewPlayer scrubTo after release ignores work without spawning jobs`() {
        val player = PreviewPlayer("ffmpeg")
        player.setSlices(listOf(ExportSlice(File("missing.mp4"), 0L, 5_000L, 0L)), 5_000L)
        // 连续触发 halt() 后立刻 release() 不抛异常且不卡死清理线程
        player.beginScrub()
        player.seekTo(1_000L)
        player.seekTo(2_000L)
        player.release()
        player.pause()
        player.togglePlay()
        assertFalse(player.playing.value)
        assertNull(player.frame.value)
    }

    @Test
    fun `CoverFrameCache default constructor honors custom ffmpegBinProvider`() = runBlocking {
        val tempDir = Files.createTempDirectory("cover-ffmpeg-provider").toFile()
        try {
            val providerCalled = AtomicBoolean(false)
            val cache = CoverFrameCache(
                cacheDir = File(tempDir, "covers"),
                ffmpegBinProvider = {
                    providerCalled.set(true)
                    "nonexistent-custom-ffmpeg"
                },
            )
            val missing = File(tempDir, "sample.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val result = cache.frameFor(missing, offsetSeconds = 1)
            assertNull(result)
            assertTrue("CoverFrameCache 应调用传入的 ffmpegBinProvider 解析路径", providerCalled.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `FfmpegVideoSource 传入 maxWidth 按比例偶数缩帧并降低单帧字节数，默认 0 保留原尺寸`() {
        val info = MediaInfo(
            width = 1920,
            height = 1080,
            fps = 30.0,
            durationMillis = 5_000L,
            hasVideo = true,
            hasAudio = false,
            videoCodec = "h264",
            audioCodec = "",
        )
        val scaled = FfmpegVideoSource(
            ffmpegPath = "ffmpeg",
            file = File("missing.mp4"),
            info = info,
            poolSize = 1,
            singleFrame = true,
            maxWidth = 640,
            fastSeek = true,
        )
        val full = FfmpegVideoSource("ffmpeg", File("missing.mp4"), info, poolSize = 1)
        try {
            assertEquals(640, scaled.outputWidth)
            assertEquals(360, scaled.outputHeight)
            assertEquals(640 * 360 * 4, scaled.frameBytes)

            assertEquals(1920, full.outputWidth)
            assertEquals(1080, full.outputHeight)
            assertEquals(1920 * 1080 * 4, full.frameBytes)
        } finally {
            scaled.stop()
            full.stop()
        }
    }

    @Test
    fun `slicesDifferOnlyByAudio 仅音量或静音变化返回 true，结构或速率变更返回 false`() {
        val base = ExportSlice(
            file = File("a.mp4"),
            inMillis = 1_000L,
            outMillis = 9_000L,
            atMillis = 0L,
            isStill = false,
            volume = 1.0f,
            muted = false,
            speed = 1.0f,
            reversed = false,
            disabled = false,
        )
        val oldList = listOf(base)

        assertTrue(slicesDifferOnlyByAudio(oldList, listOf(base.copy(volume = 0.35f))))
        assertTrue(slicesDifferOnlyByAudio(oldList, listOf(base.copy(muted = true))))
        assertTrue(slicesDifferOnlyByAudio(oldList, listOf(base.copy(volume = 1.6f, muted = true))))

        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(file = File("b.mp4")))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(inMillis = 1_500L))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(outMillis = 8_500L))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(atMillis = 500L))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(speed = 1.5f))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(reversed = true))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(disabled = true))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base.copy(isStill = true))))
        assertFalse(slicesDifferOnlyByAudio(oldList, listOf(base, base.copy(atMillis = 8_000L))))
    }

    @Test
    fun `updateSliceAudio 在未播放或起播窗口内零阻塞更新音频且结构变更返回 false`() {
        val player = PreviewPlayer("nonexistent-ffmpeg")
        try {
            val slice0 = ExportSlice(File("missing-a.mp4"), inMillis = 0L, outMillis = 5_000L, atMillis = 0L, volume = 1.0f, muted = false)
            val slice1 = ExportSlice(File("missing-b.mp4"), inMillis = 0L, outMillis = 5_000L, atMillis = 5_000L, volume = 1.0f, muted = false)
            player.setSlices(listOf(slice0, slice1), 10_000L)

            val t0 = System.nanoTime()
            assertTrue(player.updateSliceAudio(listOf(slice0.copy(volume = 0.25f), slice1.copy(muted = true))))
            // 即使处于起播期，updateSliceAudio 也绝不在调用线程触发阻塞 ffprobe
            player.play()
            assertTrue(player.updateSliceAudio(listOf(slice0.copy(muted = true), slice1.copy(volume = 0.8f))))
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            assertTrue("updateSliceAudio 不应阻塞调用线程，实际耗时 ${elapsedMs}ms", elapsedMs < 200L)

            assertFalse(player.updateSliceAudio(listOf(slice0.copy(speed = 2.0f), slice1)))
        } finally {
            player.release()
        }
    }

    @Test
    fun `advanceMonotonicPreviewClock prevents backward jumps during late audio sync or fallback`() {
        assertEquals(5_000L, advanceMonotonicPreviewClock(candidateMillis = 5_000L, lastClockMillis = -1L))
        assertEquals(8_400L, advanceMonotonicPreviewClock(candidateMillis = 8_400L, lastClockMillis = 8_000L))
        assertEquals(8_400L, advanceMonotonicPreviewClock(candidateMillis = 4_200L, lastClockMillis = 8_400L))
    }

    @Test
    fun `shouldAbortActiveScrub scales jump threshold with total duration for 3h timelines`() {
        val threeHoursMs = 3L * 3600L * 1000L
        // 起解 120ms 内不打断，避免连续小抖动反复杀进程
        assertFalse(
            shouldAbortActiveScrub(
                targetPosMs = 120_000L,
                decodingTargetMs = 10_000L,
                totalDurationMs = threeHoursMs,
                decodingElapsedMs = 50L,
            ),
        )
        // 3 小时视频：阈值上限 30_000ms，拖 10_000ms（约 1 像素）不强杀重扫
        assertFalse(
            shouldAbortActiveScrub(
                targetPosMs = 1_010_000L,
                decodingTargetMs = 1_000_000L,
                totalDurationMs = threeHoursMs,
                decodingElapsedMs = 300L,
            ),
        )
        // 远跳超过 30_000ms 才主动取消旧追帧
        assertTrue(
            shouldAbortActiveScrub(
                targetPosMs = 1_060_000L,
                decodingTargetMs = 1_000_000L,
                totalDurationMs = threeHoursMs,
                decodingElapsedMs = 300L,
            ),
        )
        // 短视频保留 1_500ms 灵敏度
        assertTrue(
            shouldAbortActiveScrub(
                targetPosMs = 4_000L,
                decodingTargetMs = 1_000L,
                totalDurationMs = 30_000L,
                decodingElapsedMs = 200L,
            ),
        )
    }

    @Test
    fun `PreviewPlayer sync-start barrier releases cleanly on immediate pause and release`() {
        val player = PreviewPlayer("nonexistent-ffmpeg")
        try {
            player.setSlices(listOf(ExportSlice(File("missing.flv"), inMillis = 0L, outMillis = 60_000L, atMillis = 0L)), 60_000L)
            player.seekTo(20_000L)
            val t0 = System.currentTimeMillis()
            player.play()
            player.pause()
            player.play()
            player.release()
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("起播/暂停/释放不应在同步门闩处卡死，实际耗时=${elapsed}ms", elapsed < 2_000L)
            assertFalse(player.playing.value)
        } finally {
            player.release()
        }
    }

    @Test
    fun `淡入淡出增益与画面黑幕透明度以及逐采样斜坡准确`() {
        assertEquals(0f, computeFadeGain(0L, 10_000L, 1_000L, 2_000L), 0.001f)
        assertEquals(0.5f, computeFadeGain(500L, 10_000L, 1_000L, 2_000L), 0.001f)
        assertEquals(1f, computeFadeGain(5_000L, 10_000L, 1_000L, 2_000L), 0.001f)
        assertEquals(0.5f, computeFadeGain(9_000L, 10_000L, 1_000L, 2_000L), 0.001f)
        assertEquals(0f, computeFadeGain(10_000L, 10_000L, 1_000L, 2_000L), 0.001f)

        val slice = ExportSlice(File("a.mp4"), 0L, 10_000L, atMillis = 1_000L, fadeInMillis = 1_000L, fadeOutMillis = 2_000L)
        assertEquals(1f, computeVideoFadeAlpha(slice, 1_000L), 0.001f)
        assertEquals(0.5f, computeVideoFadeAlpha(slice, 1_500L), 0.001f)
        assertEquals(0f, computeVideoFadeAlpha(slice, 4_000L), 0.001f)
        assertEquals(0f, computeVideoFadeAlpha(slice.copy(isStill = true), 1_000L), 0.001f)

        // 构造 48000Hz 单声道等幅 20000 的 4 帧 PCM16LE（跳过双声道 16 字节测试斜坡递增）
        val buf = ByteArray(16)
        for (f in 0 until 4) {
            val s = 20_000
            val off = f * 4
            buf[off] = (s and 0xFF).toByte(); buf[off + 1] = ((s shr 8) and 0xFF).toByte()
            buf[off + 2] = (s and 0xFF).toByte(); buf[off + 3] = ((s shr 8) and 0xFF).toByte()
        }
        applyPcm16GainWithFade(
            buffer = buf,
            length = buf.size,
            baseVolume = 1f,
            frameStartElapsedMs = 500L,
            sampleRate = 48_000,
            channels = 2,
            speed = 1f,
            totalDurationMs = 10_000L,
            fadeInMs = 1_000L,
            fadeOutMs = 0L,
        )
        val firstSample = ((buf[1].toInt() shl 8) or (buf[0].toInt() and 0xFF)).toShort()
        assertTrue("500ms/1000ms 淡入中点增益应接近 0.5（~10000），实际=$firstSample", firstSample in 9_900..10_100)
    }

    @Test
    fun `PreviewPlayer 在 libmpv 可用时启用进程内零重启寻帧与连续播放`() = runBlocking {
        val ffmpeg = listOf(
            "C:\\ffmpeg\\ffmpeg-8.1.2-essentials_build\\bin\\ffmpeg.exe",
            "ffmpeg",
        ).firstOrNull { path ->
            runCatching {
                val p = ProcessBuilder(path, "-version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0
            }.getOrDefault(false)
        } ?: return@runBlocking

        val tempDir = Files.createTempDirectory("preview-mpv-test").toFile()
        val sample = File(tempDir, "clip.mp4")
        try {
            val gen = ProcessBuilder(
                ffmpeg, "-y", "-v", "error",
                "-f", "lavfi", "-i", "testsrc=duration=3:size=320x180:rate=30",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                sample.absolutePath,
            ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            assertTrue(gen.waitFor(20, java.util.concurrent.TimeUnit.SECONDS) && gen.exitValue() == 0)

            val player = PreviewPlayer(ffmpeg)
            try {
                val slice = ExportSlice(sample, inMillis = 0L, outMillis = 3_000L, atMillis = 0L)
                player.setSlices(listOf(slice), 3_000L)
                val firstFrame = withTimeout(5_000L) {
                    player.frame.first { it != null }
                }
                assertNotNull(firstFrame)

                // 快速连续寻帧 + 裁边预览突刺（模拟 60Hz 拖动）
                player.beginScrub()
                for (ms in 100L..2_000L step 100L) {
                    player.seekTo(ms)
                }
                player.endScrub()
                for (ms in 200L..1_500L step 100L) {
                    player.previewSourceFrame(sample, ms)
                }
                delay(120)
                player.endTrimPreview()

                // 验证真实播放推进
                player.seekTo(0L)
                player.play()
                val advanced = withTimeout(4_000L) {
                    player.positionMillis.first { it >= 250L }
                }
                assertTrue("播放时钟应正常推进，实际=${advanced}ms", advanced >= 250L)
                player.pause()
                if (com.liverec.desktop.player.LibMpvRuntime.isAvailable) {
                    assertTrue("本机存在 libmpv 时应启用进程内加速引擎", player.isLibMpvActive)
                }
            } finally {
                player.release()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
