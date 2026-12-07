package com.liverec.desktop.replay

import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvReader
import com.liverec.desktop.recorder.FlvTag
import okio.buffer
import okio.source
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ReplayRamBufferTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val slab = ReplayRamPool.SLAB_SIZE_BYTES.toLong()
    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    @Test
    fun `detectSafeDirectMemoryCeilingBytes respects explicit MaxDirectMemorySize heap fallback reserve and floor`() {
        // 显式 -XX:MaxDirectMemorySize=4g -> 扣 min(512MB, 4GB/4) = 512MB -> 3584MB
        assertEquals(
            4L * gb - 512L * mb,
            ReplayRamPool.computeSafeDirectMemoryCeilingBytes(
                listOf("-Xmx2g", "-XX:MaxDirectMemorySize=4g"),
                heapMaxBytes = 2L * gb,
            ),
        )
        // 显式 -XX:MaxDirectMemorySize=1024m -> 扣 256MB -> 768MB
        assertEquals(
            768L * mb,
            ReplayRamPool.computeSafeDirectMemoryCeilingBytes(
                listOf("-XX:MaxDirectMemorySize=1024m"),
                heapMaxBytes = 4L * gb,
            ),
        )
        // 显式 -XX:MaxDirectMemorySize=524288k (512MB) -> 扣 128MB -> 384MB
        assertEquals(
            384L * mb,
            ReplayRamPool.computeSafeDirectMemoryCeilingBytes(
                listOf("-XX:MaxDirectMemorySize=524288k"),
                heapMaxBytes = 4L * gb,
            ),
        )
        // 极小堆外上限仍保底 128 MB
        assertEquals(
            128L * mb,
            ReplayRamPool.computeSafeDirectMemoryCeilingBytes(
                listOf("-XX:MaxDirectMemorySize=64m"),
                heapMaxBytes = 64L * mb,
            ),
        )
        // =0 或未设置时回退 heapMax
        assertEquals(
            2L * gb - 512L * mb,
            ReplayRamPool.computeSafeDirectMemoryCeilingBytes(
                listOf("-XX:MaxDirectMemorySize=0"),
                heapMaxBytes = 2L * gb,
            ),
        )
        assertEquals(
            1536L * mb,
            ReplayRamPool.computeSafeDirectMemoryCeilingBytes(
                emptyList(),
                heapMaxBytes = 2L * gb,
            ),
        )
        assertTrue(ReplayRamPool.detectSafeDirectMemoryCeilingBytes() >= 128L * mb)
    }

    @Test
    fun `pure RAM mode never creates buffer directory or writes files and evicts strictly by window`() {
        val dirCreated = AtomicInteger(0)
        val uncreatedDir = File(temp.root, "should-never-exist")
        val pool = ReplayRamPool(budgetBytesProvider = { 16L * mb })
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = {
                dirCreated.incrementAndGet()
                uncreatedDir
            },
            windowMillis = 5_000L,
            // 故意给极小的磁盘上限，验证纯内存模式不被磁盘容量上限提前截断
            maxBufferBytes = 100L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:pure-ram",
        )

        buffer.feed(avcConfig(1), 0L)
        for (sec in 0..10) {
            val ts = sec * 1_000L
            buffer.feed(key(payloadSize = 64 * 1024, marker = sec.toByte()), ts)
            buffer.feed(inter(payloadSize = 32 * 1024, marker = sec.toByte()), ts + 500L)
        }

        assertEquals("纯内存模式绝不应调用 bufferDirProvider", 0, dirCreated.get())
        assertFalse("纯内存模式绝不应创建缓冲目录", uncreatedDir.exists())

        val stats = buffer.snapshotStats()
        assertEquals(ReplayBufferStorageMode.RAM, stats.storageMode)
        assertEquals(0L, stats.diskBytes)
        assertEquals(stats.bufferBytes, stats.ramBytes)
        assertTrue(stats.ramBytes > 100L)
        assertFalse(stats.ramSpilledToDisk)
        assertTrue(pool.inUseBytes() > 0L)

        // 捕获快照：全部已封口块都在 orderedChunks 中且均为 Ram，pinnedFiles 为空
        val snapshot = checkNotNull(buffer.captureSnapshot(5_000L))
        try {
            assertTrue(snapshot.pinnedFiles.isEmpty())
            assertTrue(snapshot.orderedChunks.any { it is ReplaySnapshotChunk.Ram })
            assertTrue(snapshot.orderedChunks.last() is ReplaySnapshotChunk.MemoryTail)
            assertEquals(5_500L, snapshot.durationMillis)

            // 并发两次从同一个 DirectSlabBlock 写出验证 duplicate() 不污染 position/limit
            val ramChunk = snapshot.orderedChunks.first { it is ReplaySnapshotChunk.Ram } as ReplaySnapshotChunk.Ram
            val out1 = File(temp.root, "copy1.flv")
            val out2 = File(temp.root, "copy2.flv")
            ramChunk.block.writeTo(out1)
            ramChunk.block.writeTo(out2)
            assertArrayEquals(out1.readBytes(), out2.readBytes())
            val tags = readFlvTags(out1)
            assertTrue(tags.first().isVideoConfig)
            assertTrue(tags[1].isKeyframe)
            assertEquals(listOf(0L, 0L, 500L), tags.map { it.timestamp })
        } finally {
            snapshot.release()
            snapshot.release() // 幂等
        }

        assertEquals(0, dirCreated.get())
        assertFalse(uncreatedDir.exists())

        // 停播关闭：立即释放全部未锁定分片并清空空闲池
        buffer.close(10_500L)
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
        assertEquals(0, pool.activeOwnerCount())
        assertFalse(uncreatedDir.exists())
    }

    @Test
    fun `RAM snapshot export cleans up workDir and returns all slabs on both success and failure`() {
        val pool = ReplayRamPool(budgetBytesProvider = { 16L * mb })
        val dirCreated = AtomicInteger(0)
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = {
                dirCreated.incrementAndGet()
                temp.newFolder("unexpected")
            },
            windowMillis = 10_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:export",
        )
        buffer.feed(avcConfig(1), 0L)
        for (sec in 0..3) {
            buffer.feed(key(payloadSize = 8 * 1024, marker = sec.toByte()), sec * 1_000L)
            buffer.feed(inter(payloadSize = 4 * 1024, marker = sec.toByte()), sec * 1_000L + 500L)
        }
        val snapshot = checkNotNull(buffer.captureSnapshot())
        assertTrue(pool.inUseBytes() > 0L)

        // 先关闭 buffer，使快照中的 RamChunk 进入 deferredRelease，验证导出结束后才归还池子
        buffer.close(3_500L)
        assertTrue("导出未完成前锁定的内存分片不能被提前释放", pool.inUseBytes() > 0L)

        val workRoot = temp.newFolder("export-work")
        val recordingsRoot = temp.newFolder("recordings")
        // 使用不存在的 ffmpeg 路径触发导出失败，确认导出过程确实写出了 Ram 块且 finally 100% 清理并释放分片
        val failResult = ReplayExporter.exportSnapshot(
            snapshot = snapshot,
            danmakuItems = emptyList(),
            metadata = ReplayExportMetadata(
                platform = PlatformId.BILIBILI,
                roomId = "100",
                anchorName = "测试主播",
            ),
            ffmpegPath = File(temp.root, "missing-ffmpeg").absolutePath,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        )
        assertTrue(failResult.isFailure)
        assertEquals(0, dirCreated.get())
        assertEquals("导出结束后所有延迟释放的堆外分片须归零", 0L, pool.inUseBytes())
        assertEquals("所有分片释放后空闲池须自动清空", 0L, pool.freePoolBytes())
        assertTrue("导出临时目录须清空", File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
        assertTrue(recordingsRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `RAM snapshot exports valid MP4 when FFmpeg is available`() {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath()
        if (!commandSucceeds(listOf(ffmpeg, "-version"))) return

        // 用真实 FFmpeg 生成一份合法短 FLV 再灌入纯内存 ReplayChunkBuffer
        val sampleFlv = File(temp.root, "sample.flv")
        val generated = commandSucceeds(
            listOf(
                ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", "color=c=blue:s=320x240:r=10:d=3",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=3",
                "-c:v", "libx264", "-g", "10", "-keyint_min", "10", "-sc_threshold", "0", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "64k",
                "-f", "flv", sampleFlv.absolutePath,
            ),
        )
        if (!generated || !sampleFlv.isFile) return

        val pool = ReplayRamPool(budgetBytesProvider = { 32L * mb })
        val dirCreated = AtomicInteger(0)
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = {
                dirCreated.incrementAndGet()
                temp.newFolder("should-not-create")
            },
            windowMillis = 10_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:real-ffmpeg",
        )
        var lastTs = 0L
        sampleFlv.source().buffer().use { src ->
            val reader = FlvReader(src)
            reader.readFileHeader()
            while (true) {
                val tag = reader.readTag() ?: break
                lastTs = maxOf(lastTs, tag.timestamp)
                buffer.onTag(tag, tag.timestamp, 1_700_000_000_000L + tag.timestamp)
            }
        }
        assertEquals(0, dirCreated.get())
        val snapshot = checkNotNull(buffer.captureSnapshot())
        assertTrue(snapshot.orderedChunks.any { it is ReplaySnapshotChunk.Ram })
        val workRoot = temp.newFolder("ffmpeg-work")
        val recordingsRoot = temp.newFolder("ffmpeg-rec")
        val outcome = ReplayExporter.exportSnapshot(
            snapshot = snapshot,
            danmakuItems = emptyList(),
            metadata = ReplayExportMetadata(
                platform = PlatformId.BILIBILI,
                roomId = "200",
                anchorName = "纯内存主播",
            ),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
        ).getOrThrow()

        assertTrue(outcome.file.isFile && outcome.file.length() > 0L)
        assertTrue(File(workRoot, "_exports").listFiles().orEmpty().isEmpty())
        buffer.close(lastTs)
        assertEquals(0, dirCreated.get())
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
    }

    @Test
    fun `two-stage PinnedCapture pins RAM chunks across eviction and releases on finish or cancel`() {
        val pool = ReplayRamPool(budgetBytesProvider = { 16L * mb })
        val dirCreated = AtomicInteger(0)
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = {
                dirCreated.incrementAndGet()
                temp.newFolder("no-disk")
            },
            windowMillis = 2_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:pinned",
        )
        buffer.feed(avcConfig(1), 0L)
        // 先喂 3 秒数据，再开启前瞻/激增续录锁定
        for (sec in 0..2) {
            buffer.feed(key(payloadSize = 32 * 1024, marker = sec.toByte()), sec * 1_000L)
            buffer.feed(inter(payloadSize = 16 * 1024, marker = sec.toByte()), sec * 1_000L + 400L)
        }
        val capture = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 2_000L))
        val cancelledCapture = checkNotNull(buffer.beginPinnedCapture(preRollMillis = 2_000L))

        // 继续往后推进 10 秒，远超 2 秒时间窗口，让早期块从环形窗口中淘汰（但仍被 capture 锁定）
        for (sec in 3..12) {
            buffer.feed(key(payloadSize = 32 * 1024, marker = sec.toByte()), sec * 1_000L)
            buffer.feed(inter(payloadSize = 16 * 1024, marker = sec.toByte()), sec * 1_000L + 400L)
        }
        buffer.cancelPinnedCapture(cancelledCapture)

        val snapshot = checkNotNull(buffer.finishPinnedCapture(capture))
        assertEquals(0L, snapshot.sliceStartOutTs)
        assertEquals(12_400L, snapshot.sliceEndOutTs)
        val ramChunks = snapshot.orderedChunks.filterIsInstance<ReplaySnapshotChunk.Ram>()
        assertEquals("应完整保留从 0s 到 11s 的全部 12 个已封口内存块", 12, ramChunks.size)
        assertTrue(snapshot.orderedChunks.last() is ReplaySnapshotChunk.MemoryTail)
        assertTrue("锁定块在 release 前绝不能被提前释放", ramChunks.none { it.block.isReleased })

        // 验证关闭缓冲区后仍可读取所有已锁定内存块，release 后才归零
        buffer.close(12_400L)
        assertTrue(ramChunks.none { it.block.isReleased })
        assertTrue(pool.inUseBytes() > 0L)

        snapshot.release()
        assertTrue(ramChunks.all { it.block.isReleased })
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
        assertEquals(0, dirCreated.get())
    }

    @Test
    fun `multi-stream shared pool performs fair eviction without deadlock under concurrent load`() {
        // 预算 = 8 个分片（2 MB），4 路并发写入 + 并发抓拍，远超预算，强制高频跨路淘汰
        val budget = 8L * slab
        val pool = ReplayRamPool(budgetBytesProvider = { budget })
        val spillDir = temp.newFolder("stress-spill")
        val buffers = (0 until 4).map { idx ->
            ReplayChunkBuffer(
                bufferDirProvider = { File(spillDir, "room_$idx") },
                windowMillis = 60_000L,
                targetChunkMillis = 1_000L,
                storageMode = ReplayBufferStorageMode.RAM,
                ramPool = pool,
                ramOwnerId = "room:$idx",
            )
        }

        val executor = Executors.newFixedThreadPool(6)
        val startLatch = CountDownLatch(1)
        val stopSnapshots = AtomicBoolean(false)
        try {
            val writers = buffers.mapIndexed { idx, buf ->
                executor.submit(Callable {
                    startLatch.await(5, TimeUnit.SECONDS)
                    buf.feed(avcConfig(idx + 1), 0L)
                    // 0 号房间码率更高，测试公平淘汰会优先收缩高占用房间
                    val payloadSize = if (idx == 0) 200 * 1024 else 80 * 1024
                    for (sec in 0..40) {
                        buf.feed(key(payloadSize = payloadSize, marker = sec.toByte()), sec * 1_000L)
                        assertTrue("实时占用绝不能超过预算", pool.inUseBytes() <= budget)
                    }
                    true
                })
            }
            val reader = executor.submit(Callable {
                startLatch.await(5, TimeUnit.SECONDS)
                var count = 0
                while (!stopSnapshots.get()) {
                    for (buf in buffers) {
                        buf.captureSnapshot()?.let { snap ->
                            count++
                            snap.release()
                        }
                    }
                    Thread.yield()
                }
                count
            })

            startLatch.countDown()
            for (future in writers) {
                assertTrue(future.get(15, TimeUnit.SECONDS))
            }
            stopSnapshots.set(true)
            assertTrue(reader.get(5, TimeUnit.SECONDS) >= 0)

            assertTrue(pool.inUseBytes() <= budget)
            assertEquals(4, pool.activeOwnerCount())
        } finally {
            stopSnapshots.set(true)
            buffers.forEach { it.close(40_000L) }
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }

        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
        assertEquals(0, pool.activeOwnerCount())
    }

    @Test
    fun `fair eviction prioritizes highest-RAM owner across multiple streams`() {
        // 预算 = 4 个分片（1 MB）；Stream A 占 3 个分片，Stream B 占 1 个分片；
        // Stream B 再申请 1 个分片时必须优先淘汰占用最高的 Stream A，而不是淘汰 Stream B 自己。
        val pool = ReplayRamPool(budgetBytesProvider = { 4L * slab })
        val bufA = ReplayChunkBuffer(
            bufferDirProvider = { temp.newFolder("a") },
            windowMillis = 60_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "stream:A",
        )
        val bufB = ReplayChunkBuffer(
            bufferDirProvider = { temp.newFolder("b") },
            windowMillis = 60_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "stream:B",
        )
        try {
            bufA.feed(avcConfig(1), 0L)
            bufB.feed(avcConfig(2), 0L)
            // Stream A 写入 3 个已封口块（每块 1 slab）
            for (sec in 0..3) bufA.feed(key(payloadSize = 100 * 1024, marker = sec.toByte()), sec * 1_000L)
            assertEquals(3L * slab, pool.inUseBytes())

            // Stream B 写入 1 个已封口块（共 4 slabs，满预算）
            bufB.feed(key(payloadSize = 100 * 1024, marker = 1), 0L)
            bufB.feed(key(payloadSize = 100 * 1024, marker = 2), 1_000L)
            assertEquals(4L * slab, pool.inUseBytes())

            // Stream B 再封口第 2 块 -> 淘汰最高占用者 Stream A 的最早块，Stream B 保留全部 2 块
            bufB.feed(key(payloadSize = 100 * 1024, marker = 3), 2_000L)
            assertEquals(4L * slab, pool.inUseBytes())

            val snapA = checkNotNull(bufA.captureSnapshot())
            val snapB = checkNotNull(bufB.captureSnapshot())
            try {
                assertEquals(2, snapA.orderedChunks.count { it is ReplaySnapshotChunk.Ram })
                assertEquals(2, snapB.orderedChunks.count { it is ReplaySnapshotChunk.Ram })
                assertEquals(1_000L, snapA.sliceStartOutTs) // A 的 0s 块被淘汰
                assertEquals(0L, snapB.sliceStartOutTs) // B 的 0s 块完整保留
            } finally {
                snapA.release()
                snapB.release()
            }
        } finally {
            bufA.close(3_000L)
            bufB.close(2_000L)
        }
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
    }

    @Test
    fun `OOM during direct allocation spills single chunk to disk and preserves exact seq order`() {
        val allocCount = AtomicInteger(0)
        val failNextAlloc = AtomicBoolean(false)
        val pool = ReplayRamPool(
            budgetBytesProvider = { 16L * mb },
            slabAllocator = { size ->
                if (failNextAlloc.get()) {
                    throw OutOfMemoryError("模拟堆外内存耗尽")
                }
                allocCount.incrementAndGet()
                ByteBuffer.allocateDirect(size)
            },
        )
        val spillDir = File(temp.root, "oom-spill")
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = { spillDir },
            windowMillis = 30_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:oom",
        )
        try {
            buffer.feed(avcConfig(1), 0L)
            // Chunk 0 (0..1s) -> RAM
            buffer.feed(key(payloadSize = 16 * 1024, marker = 0), 0L)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 1), 1_000L)
            assertFalse("未触发 OOM 前绝不创建溢写目录", spillDir.exists())
            assertFalse(buffer.snapshotStats().ramSpilledToDisk)

            // Chunk 1 (1..2s) 触发 OOM -> 单块优雅溢写磁盘
            failNextAlloc.set(true)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 2), 2_000L)
            assertTrue("OOM 溢写后才懒创建目录", spillDir.isDirectory)
            assertTrue(buffer.snapshotStats().ramSpilledToDisk)
            assertTrue(buffer.snapshotStats().diskBytes > 0L)

            // Chunk 2 (2..3s) 恢复内存分配 -> RAM
            failNextAlloc.set(false)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 3), 3_000L)

            // 验证混合介质严格按 seq 排序：[Ram(0..1s), Disk(1..2s), Ram(2..3s), MemoryTail(3s)]
            val snapshot = checkNotNull(buffer.captureSnapshot())
            try {
                assertEquals(4, snapshot.orderedChunks.size)
                assertTrue(snapshot.orderedChunks[0] is ReplaySnapshotChunk.Ram)
                assertTrue(snapshot.orderedChunks[1] is ReplaySnapshotChunk.Disk)
                assertTrue(snapshot.orderedChunks[2] is ReplaySnapshotChunk.Ram)
                assertTrue(snapshot.orderedChunks[3] is ReplaySnapshotChunk.MemoryTail)
                assertEquals(1, snapshot.pinnedFiles.size)
                assertEquals(0L, snapshot.sliceStartOutTs)
                assertEquals(3_000L, snapshot.sliceEndOutTs)

                // 验证每块 FLV 里的 marker 按 0, 1, 2, 3 严格递增
                val markers = snapshot.orderedChunks.map { item ->
                    val file = when (item) {
                        is ReplaySnapshotChunk.Disk -> item.file
                        is ReplaySnapshotChunk.Ram -> File(temp.root, "verify_${System.nanoTime()}.flv").also(item.block::writeTo)
                        is ReplaySnapshotChunk.MemoryTail -> File(temp.root, "verify_tail_${System.nanoTime()}.flv").also(item.chunk::writeFlvTo)
                    }
                    readFlvTags(file).first { it.isKeyframe }.data[5]
                }
                assertEquals(listOf<Byte>(0, 1, 2, 3), markers)
            } finally {
                snapshot.release()
            }
        } finally {
            buffer.close(3_000L)
        }
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
        assertTrue("关闭后溢写的磁盘块也须清理干净", spillDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `all-pinned pool budget saturation spills gracefully to disk instead of blocking`() {
        // 预算仅容 1 个分片；Chunk 0 被快照锁定后，Chunk 1 无法淘汰 Chunk 0，必须自动溢写磁盘
        val pool = ReplayRamPool(budgetBytesProvider = { slab })
        val spillDir = File(temp.root, "pinned-spill")
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = { spillDir },
            windowMillis = 30_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:pinned-spill",
        )
        buffer.feed(avcConfig(1), 0L)
        buffer.feed(key(payloadSize = 64 * 1024, marker = 0), 0L)
        buffer.feed(key(payloadSize = 64 * 1024, marker = 1), 1_000L) // 封口 Chunk 0 到 RAM

        val pinnedSnap = checkNotNull(buffer.captureSnapshot())
        try {
            // Chunk 0 被锁定，此时封口 Chunk 1 必须溢写到磁盘
            buffer.feed(key(payloadSize = 64 * 1024, marker = 2), 2_000L)
            assertTrue(buffer.snapshotStats().ramSpilledToDisk)
            assertTrue(spillDir.listFiles().orEmpty().size == 1)

            val mixed = checkNotNull(buffer.captureSnapshot())
            try {
                assertTrue(mixed.orderedChunks[0] is ReplaySnapshotChunk.Ram)
                assertTrue(mixed.orderedChunks[1] is ReplaySnapshotChunk.Disk)
                assertTrue(mixed.orderedChunks[2] is ReplaySnapshotChunk.MemoryTail)
            } finally {
                mixed.release()
            }
        } finally {
            pinnedSnap.release()
            buffer.close(2_000L)
        }
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
    }

    @Test
    fun `hot switching between DISK and RAM preserves continuity and manages pool ownership cleanly`() {
        val pool = ReplayRamPool(budgetBytesProvider = { 16L * mb })
        val diskDir = File(temp.root, "hot-switch")
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = { diskDir },
            windowMillis = 30_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.DISK,
            ramPool = pool,
            ramOwnerId = "room:hotswitch",
        )
        try {
            assertEquals("磁盘模式初始不注册内存池", 0, pool.activeOwnerCount())
            buffer.feed(avcConfig(1), 0L)
            // Chunk 0 -> DISK
            buffer.feed(key(payloadSize = 16 * 1024, marker = 0), 0L)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 1), 1_000L)
            assertEquals(ReplayBufferStorageMode.DISK, buffer.snapshotStats().storageMode)
            assertTrue(buffer.snapshotStats().diskBytes > 0L)

            // 热切 DISK -> RAM
            buffer.updateLimits(windowMillis = 30_000L, maxBufferBytes = 2L * gb, storageMode = ReplayBufferStorageMode.RAM)
            assertEquals(1, pool.activeOwnerCount())
            assertEquals(ReplayBufferStorageMode.RAM, buffer.snapshotStats().storageMode)
            // 历史磁盘块不应被误报为「内存触顶溢写」
            assertFalse(buffer.snapshotStats().ramSpilledToDisk)

            // Chunk 1 -> RAM
            buffer.feed(key(payloadSize = 16 * 1024, marker = 2), 2_000L)
            assertTrue(pool.inUseBytes() > 0L)

            // 热切 RAM -> DISK
            buffer.updateLimits(windowMillis = 30_000L, maxBufferBytes = 2L * gb, storageMode = ReplayBufferStorageMode.DISK)
            assertEquals(ReplayBufferStorageMode.DISK, buffer.snapshotStats().storageMode)
            // Chunk 2 -> DISK
            buffer.feed(key(payloadSize = 16 * 1024, marker = 3), 3_000L)

            // 验证三段介质拼接顺序：[Disk(0..1s), Ram(1..2s), Disk(2..3s), MemoryTail(3s)]
            val snap = checkNotNull(buffer.captureSnapshot())
            try {
                assertEquals(4, snap.orderedChunks.size)
                assertTrue(snap.orderedChunks[0] is ReplaySnapshotChunk.Disk)
                assertTrue(snap.orderedChunks[1] is ReplaySnapshotChunk.Ram)
                assertTrue(snap.orderedChunks[2] is ReplaySnapshotChunk.Disk)
                assertTrue(snap.orderedChunks[3] is ReplaySnapshotChunk.MemoryTail)
            } finally {
                snap.release()
            }

            // 收缩时间窗口让旧 RamChunk 淘汰 -> 自动注销内存池 owner 并清空空闲分片
            buffer.updateLimits(windowMillis = 1_000L, maxBufferBytes = 2L * gb)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 4), 10_000L)
            assertEquals(0L, pool.inUseBytes())
            assertEquals(0L, pool.freePoolBytes())
            assertEquals(0, pool.activeOwnerCount())
        } finally {
            buffer.close(10_000L)
        }
    }

    @Test
    fun `active pool reuses hot slabs up to cap and clears completely when occupancy hits zero`() {
        val allocs = AtomicInteger(0)
        val pool = ReplayRamPool(
            budgetBytesProvider = { 16L * mb },
            slabAllocator = { size ->
                allocs.incrementAndGet()
                ByteBuffer.allocateDirect(size)
            },
        )
        pool.registerOwner(ReplayRamPool.Owner("o1", { 0L }, { 0L }))
        val keepAlive = checkNotNull(pool.acquire("o1", slab))
        assertEquals(1, allocs.get())

        // 反复申请并归还 20 次，应命中空闲热分片复用，无需持续重分配
        repeat(20) {
            val tempBlock = checkNotNull(pool.acquire("o1", slab))
            tempBlock.release()
        }
        assertEquals("应复用热分片而非每次重新 allocateDirect", 2, allocs.get())
        assertEquals(slab, pool.freePoolBytes())

        // 最后一个存活块释放导致占用归零 -> 自动清空空闲分片池
        keepAlive.release()
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
        pool.unregisterOwner("o1")
        assertEquals(0, pool.activeOwnerCount())
    }

    @Test
    fun `acquire rejects extreme byte sizes without integer overflow`() {
        val pool = ReplayRamPool(budgetBytesProvider = { 16L * mb })
        assertNull(pool.acquire("overflow", Long.MAX_VALUE))
        assertNull(pool.acquire("overflow", Long.MAX_VALUE - 10L))
        assertNull(pool.acquire("overflow", (Int.MAX_VALUE.toLong() + 2L) * slab))
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
    }

    @Test
    fun `ramSpilledToDisk recovers to false once spilled chunk ages out in RAM mode`() {
        val failNextAlloc = AtomicBoolean(false)
        val pool = ReplayRamPool(
            budgetBytesProvider = { 16L * mb },
            slabAllocator = { size ->
                if (failNextAlloc.get()) throw OutOfMemoryError("模拟瞬时堆外内存不足")
                ByteBuffer.allocateDirect(size)
            },
        )
        val spillDir = File(temp.root, "spill-recovery")
        val buffer = ReplayChunkBuffer(
            bufferDirProvider = { spillDir },
            windowMillis = 2_000L,
            targetChunkMillis = 1_000L,
            storageMode = ReplayBufferStorageMode.RAM,
            ramPool = pool,
            ramOwnerId = "room:spill-recovery",
        )
        try {
            buffer.feed(avcConfig(1), 0L)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 0), 0L)
            // Chunk 0 (0..1s) 触发瞬时 OOM 溢写磁盘
            failNextAlloc.set(true)
            buffer.feed(key(payloadSize = 16 * 1024, marker = 1), 1_000L)
            assertTrue(buffer.snapshotStats().ramSpilledToDisk)
            assertTrue(buffer.snapshotStats().diskBytes > 0L)

            // 恢复分配并保持 RAM 模式继续推流，直到溢写块超出 window(2s) + margin(5s) 被时间淘汰
            failNextAlloc.set(false)
            for (sec in 2..10) {
                buffer.feed(key(payloadSize = 16 * 1024, marker = sec.toByte()), sec * 1_000L)
            }
            val recovered = buffer.snapshotStats()
            assertEquals(ReplayBufferStorageMode.RAM, recovered.storageMode)
            assertFalse("溢写块被时间淘汰后告警状态须自动恢复", recovered.ramSpilledToDisk)
            assertEquals(0L, recovered.diskBytes)
            assertTrue(recovered.ramBytes > 0L)
            assertTrue("淘汰后的溢写文件须从磁盘删除", spillDir.listFiles().orEmpty().isEmpty())
        } finally {
            buffer.close(10_000L)
        }
        assertEquals(0L, pool.inUseBytes())
        assertEquals(0L, pool.freePoolBytes())
        assertEquals(0, pool.activeOwnerCount())
    }

    @Test
    fun `concurrent hot-switching onTag flushing PinnedCapture and close never leaks pool owners or slabs`() {
        val pool = ReplayRamPool(budgetBytesProvider = { 8L * mb })
        val rootDir = temp.newFolder("race-switch")
        val executor = Executors.newFixedThreadPool(4)
        try {
            repeat(12) { round ->
                val dir = File(rootDir, "round_$round")
                val buffer = ReplayChunkBuffer(
                    bufferDirProvider = { dir },
                    windowMillis = 4_000L,
                    targetChunkMillis = 500L,
                    storageMode = if (round % 2 == 0) ReplayBufferStorageMode.RAM else ReplayBufferStorageMode.DISK,
                    ramPool = pool,
                    ramOwnerId = "room:race-$round",
                )
                val gate = CountDownLatch(1)
                val stop = AtomicBoolean(false)

                val writer = executor.submit(Callable {
                    gate.await(5, TimeUnit.SECONDS)
                    buffer.feed(avcConfig(round + 1), 0L)
                    for (i in 0..40) {
                        if (stop.get()) break
                        buffer.feed(key(payloadSize = 24 * 1024, marker = (i and 0x7F).toByte()), i * 500L)
                    }
                    true
                })
                val switcher = executor.submit(Callable {
                    gate.await(5, TimeUnit.SECONDS)
                    var mode = ReplayBufferStorageMode.RAM
                    while (!stop.get()) {
                        buffer.updateLimits(4_000L, 2L * gb, storageMode = mode)
                        mode = if (mode == ReplayBufferStorageMode.RAM) {
                            ReplayBufferStorageMode.DISK
                        } else {
                            ReplayBufferStorageMode.RAM
                        }
                        Thread.yield()
                    }
                    true
                })
                val capturer = executor.submit(Callable {
                    gate.await(5, TimeUnit.SECONDS)
                    while (!stop.get()) {
                        val cap = buffer.beginPinnedCapture(2_000L)
                        Thread.yield()
                        if (cap != null) {
                            val snap = buffer.finishPinnedCapture(cap)
                            if (snap != null) {
                                // 验证跨介质快照均包含有效 orderedChunks 且不抛异常
                                assertTrue(snap.orderedChunks.isNotEmpty())
                                snap.release()
                            } else {
                                buffer.cancelPinnedCapture(cap)
                            }
                        }
                    }
                    true
                })

                gate.countDown()
                Thread.sleep(15L)
                // 在写入、热切与 PinnedCapture 并发进行中强行触发 close()
                buffer.close(20_000L)
                stop.set(true)

                assertTrue(writer.get(10, TimeUnit.SECONDS))
                assertTrue(switcher.get(10, TimeUnit.SECONDS))
                assertTrue(capturer.get(10, TimeUnit.SECONDS))
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }

        assertEquals("并发热切与关闭后绝不能泄漏共享池 owner", 0, pool.activeOwnerCount())
        assertEquals("并发热切与关闭后绝不能泄漏堆外分片", 0L, pool.inUseBytes())
        assertEquals("无活跃 owner 时空闲分片池必须彻底清空", 0L, pool.freePoolBytes())
    }

    private fun ReplayChunkBuffer.feed(tag: FlvTag, outTs: Long) {
        onTag(tag, outTs, 1_700_000_000_000L + outTs)
    }

    private fun avcConfig(version: Int): FlvTag =
        FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, version.toByte()))

    private fun key(payloadSize: Int = 128, marker: Byte = 1): FlvTag {
        val data = ByteArray(maxOf(8, payloadSize))
        data[0] = 0x17
        data[1] = 0x01
        data[5] = marker
        return FlvTag(Flv.TAG_VIDEO, 0L, data)
    }

    private fun inter(payloadSize: Int = 128, marker: Byte = 1): FlvTag {
        val data = ByteArray(maxOf(8, payloadSize))
        data[0] = 0x27
        data[1] = 0x01
        data[5] = marker
        return FlvTag(Flv.TAG_VIDEO, 0L, data)
    }

    private fun readFlvTags(file: File): List<FlvTag> = file.source().buffer().use { src ->
        val reader = FlvReader(src)
        reader.readFileHeader()
        buildList {
            while (true) {
                add(reader.readTag() ?: break)
            }
        }
    }

    private fun commandSucceeds(command: List<String>): Boolean = runCatching {
        val process = ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0
    }.getOrDefault(false)
}
