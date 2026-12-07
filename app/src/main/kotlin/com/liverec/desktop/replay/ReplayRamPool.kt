package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 由若干 256 KB 堆外直存分片组成的只读/一次性写入块。
 * - [writeTo] 使用 `slab.duplicate()` 配合 [FileChannel] 零拷贝写盘，不修改底层分片的 position/limit，支持多导出并发读取。
 * - [release] 幂等，归还全部分片回 [ReplayRamPool]。
 */
class DirectSlabBlock internal constructor(
    private val slabs: List<ByteBuffer>,
    val totalBytes: Long,
    private val onRelease: (List<ByteBuffer>) -> Unit,
) {
    private val released = AtomicBoolean(false)

    val slabCount: Int get() = slabs.size
    val allocatedBytes: Long get() = slabs.size.toLong() * ReplayRamPool.SLAB_SIZE_BYTES
    val isReleased: Boolean get() = released.get()

    /**
     * 通过顺序输出流把精确 [totalBytes] 字节写入本块各分片。
     * 写完后每块分片的 `position = 0`、`limit = 实际写入字节数`，供后续并发 [writeTo] 安全读取。
     */
    internal fun fill(writer: (OutputStream) -> Unit) {
        check(!released.get()) { "DirectSlabBlock 已释放，无法写入" }
        val stream = SlabFillingOutputStream(slabs, totalBytes)
        writer(stream)
        stream.finish()
    }

    /** 使用 [FileChannel] 零拷贝写入目标文件；多线程并发调用安全。 */
    fun writeTo(file: File) {
        check(!released.get()) { "DirectSlabBlock 已释放，无法写出" }
        FileChannel.open(file.toPath(), CREATE, TRUNCATE_EXISTING, WRITE).use { channel ->
            for (slab in slabs) {
                val view = slab.duplicate()
                while (view.hasRemaining()) {
                    val written = channel.write(view)
                    if (written <= 0) {
                        throw IOException("写入堆外回放分片到 ${file.name} 无进展")
                    }
                }
            }
        }
    }

    /** 幂等归还分片到共享池。 */
    fun release() {
        if (released.compareAndSet(false, true)) {
            onRelease(slabs)
        }
    }

    private class SlabFillingOutputStream(
        private val slabs: List<ByteBuffer>,
        private val capacityBytes: Long,
    ) : OutputStream() {
        private var slabIndex = 0
        private var current: ByteBuffer? = slabs.firstOrNull()?.also { it.clear() }
        private var writtenBytes = 0L

        override fun write(b: Int) {
            ensureCapacity(1)
            val buf = advanceIfFull()
            buf.put(b.toByte())
            writtenBytes++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (off < 0 || len < 0 || off + len > b.size) {
                throw IndexOutOfBoundsException("off=$off len=$len size=${b.size}")
            }
            if (len == 0) return
            ensureCapacity(len)
            var offset = off
            var remaining = len
            while (remaining > 0) {
                val buf = advanceIfFull()
                val step = minOf(remaining, buf.remaining())
                buf.put(b, offset, step)
                offset += step
                remaining -= step
                writtenBytes += step
            }
        }

        private fun ensureCapacity(extra: Int) {
            if (writtenBytes + extra > capacityBytes) {
                throw IOException("堆外分片写入溢出：written=$writtenBytes extra=$extra capacity=$capacityBytes")
            }
        }

        private fun advanceIfFull(): ByteBuffer {
            var buf = current ?: throw IOException("堆外分片空间不足")
            while (!buf.hasRemaining()) {
                buf.flip()
                slabIndex++
                if (slabIndex >= slabs.size) {
                    throw IOException("堆外分片数量不足：written=$writtenBytes capacity=$capacityBytes")
                }
                buf = slabs[slabIndex]
                buf.clear()
                current = buf
            }
            return buf
        }

        fun finish() {
            val active = current
            if (active != null && slabIndex < slabs.size) {
                active.flip()
                for (i in (slabIndex + 1) until slabs.size) {
                    slabs[i].clear()
                    slabs[i].limit(0)
                }
            }
        }
    }
}

/**
 * 多路共享的 256 KB 固定堆外（DirectByteBuffer）分片池。
 *
 * 设计铁律：
 * 1. 绝不在持有 [poolLock] 时调用任何 [Owner] 回调，彻底杜绝与各路 `ReplayChunkBuffer.lock` 之间的 AB-BA 死锁；
 * 2. 超出安全预算时优先从当前内存占用最高的 owner 淘汰最早未锁定块，多路公平共享；
 * 3. 若全被导出/前瞻锁住或底层 `allocateDirect` 抛 [OutOfMemoryError]，返回 `null` 由调用方单块优雅溢写磁盘；
 * 4. 所有 owner 注销或占用归零时立即清空空闲分片池，归还原生内存给操作系统。
 */
class ReplayRamPool(
    private val budgetBytesProvider: () -> Long = ::detectSafeDirectMemoryCeilingBytes,
    private val slabAllocator: (Int) -> ByteBuffer = { ByteBuffer.allocateDirect(it) },
) {
    data class Owner(
        val id: String,
        val evictOldestUnpinned: (neededBytes: Long) -> Long,
        val currentRamBytes: () -> Long,
    )

    private val poolLock = ReentrantLock()
    private val owners = LinkedHashMap<String, Owner>()
    private val freeSlabs = ArrayDeque<ByteBuffer>()
    private var inUseSlabs = 0L

    val budgetBytes: Long get() = budgetBytesProvider().coerceAtLeast(0L)

    fun inUseBytes(): Long = poolLock.withLock { inUseSlabs * SLAB_SIZE_BYTES }

    fun freePoolBytes(): Long = poolLock.withLock { freeSlabs.size.toLong() * SLAB_SIZE_BYTES }

    fun activeOwnerCount(): Int = poolLock.withLock { owners.size }

    fun registerOwner(owner: Owner) {
        poolLock.withLock {
            owners[owner.id] = owner
            trimFreeSlabsLocked()
        }
    }

    fun unregisterOwner(ownerId: String) {
        poolLock.withLock {
            owners.remove(ownerId)
            trimFreeSlabsLocked()
        }
    }

    /**
     * 申请可容纳 [neededBytes] 的堆外分片块；超出本机安全预算且无法淘汰，或发生 [OutOfMemoryError] 时返回 `null`。
     */
    fun acquire(ownerId: String, neededBytes: Long): DirectSlabBlock? {
        if (neededBytes <= 0L) {
            return DirectSlabBlock(emptyList(), 0L) {}
        }
        val slabSizeLong = SLAB_SIZE_BYTES.toLong()
        val neededSlabsLong = (neededBytes - 1L) / slabSizeLong + 1L
        if (neededSlabsLong > Int.MAX_VALUE.toLong() || neededSlabsLong > Long.MAX_VALUE / slabSizeLong) {
            return null
        }
        val neededSlabs = neededSlabsLong.toInt()
        val neededSlabBytes = neededSlabsLong * slabSizeLong

        var rounds = 0
        while (rounds++ < MAX_EVICT_ROUNDS) {
            var reused: ArrayList<ByteBuffer>? = null
            var toAllocate = 0
            var deficitBytes = 0L
            var ownersSnapshot: List<Owner> = emptyList()

            poolLock.withLock {
                val budget = budgetBytesProvider().coerceAtLeast(0L)
                if (neededSlabBytes > budget) {
                    return null
                }
                val projectedBytes = (inUseSlabs + neededSlabs) * SLAB_SIZE_BYTES
                if (projectedBytes <= budget) {
                    val list = ArrayList<ByteBuffer>(neededSlabs)
                    while (list.size < neededSlabs && freeSlabs.isNotEmpty()) {
                        list.add(freeSlabs.removeLast())
                    }
                    toAllocate = neededSlabs - list.size
                    inUseSlabs += neededSlabs
                    reused = list
                } else {
                    deficitBytes = projectedBytes - budget
                    ownersSnapshot = owners.values.toList()
                }
            }

            val slabs = reused
            if (slabs != null) {
                return allocateRemainingAndBuildBlock(
                    reused = slabs,
                    toAllocate = toAllocate,
                    neededSlabs = neededSlabs,
                    neededBytes = neededBytes,
                )
            }

            if (ownersSnapshot.isEmpty()) return null

            // 严禁在持有 poolLock 时调用任何 owner 回调：先查询各路占用，再从占用最高者开始公平淘汰。
            val ranked = ownersSnapshot
                .map { owner ->
                    val usage = runCatching { owner.currentRamBytes() }.getOrDefault(0L)
                    owner to usage
                }
                .sortedByDescending { it.second }

            var freedAny = false
            for ((owner, _) in ranked) {
                val freed = runCatching { owner.evictOldestUnpinned(deficitBytes) }.getOrDefault(0L)
                if (freed > 0L) {
                    freedAny = true
                    break
                }
            }
            if (!freedAny) return null
        }

        return null
    }

    private fun allocateRemainingAndBuildBlock(
        reused: ArrayList<ByteBuffer>,
        toAllocate: Int,
        neededSlabs: Int,
        neededBytes: Long,
    ): DirectSlabBlock? {
        try {
            repeat(toAllocate) {
                reused.add(slabAllocator(SLAB_SIZE_BYTES))
            }
        } catch (oom: OutOfMemoryError) {
            poolLock.withLock {
                inUseSlabs = (inUseSlabs - neededSlabs).coerceAtLeast(0L)
                freeSlabs.clear()
            }
            runCatching {
                AppLog.w(TAG, "申请堆外分片触发 OutOfMemoryError（需 $neededBytes B），清空空闲池并回落磁盘：${oom.message}")
            }
            return null
        } catch (error: Throwable) {
            poolLock.withLock {
                inUseSlabs = (inUseSlabs - neededSlabs).coerceAtLeast(0L)
                for (slab in reused) {
                    if (freeSlabs.size < maxFreeSlabsLocked()) {
                        slab.clear()
                        freeSlabs.addLast(slab)
                    }
                }
                trimFreeSlabsLocked()
            }
            throw error
        }

        // 预设每块分片的 limit，使未调用 fill 的直接申请测试也能得到精确 totalBytes。
        var remaining = neededBytes
        for (slab in reused) {
            slab.clear()
            val slice = minOf(remaining, SLAB_SIZE_BYTES.toLong()).toInt()
            slab.limit(slice)
            remaining -= slice
        }
        return DirectSlabBlock(reused, neededBytes, ::releaseSlabs)
    }

    private fun releaseSlabs(slabs: List<ByteBuffer>) {
        if (slabs.isEmpty()) return
        poolLock.withLock {
            inUseSlabs = (inUseSlabs - slabs.size).coerceAtLeast(0L)
            if (owners.isEmpty() || inUseSlabs == 0L) {
                freeSlabs.clear()
                return
            }
            val cap = maxFreeSlabsLocked()
            for (slab in slabs) {
                if (freeSlabs.size >= cap) break
                slab.clear()
                freeSlabs.addLast(slab)
            }
            trimFreeSlabsLocked()
        }
    }

    private fun maxFreeSlabsLocked(): Int {
        if (owners.isEmpty() || inUseSlabs == 0L) return 0
        return minOf(MAX_FREE_SLABS, owners.size * FREE_SLABS_PER_OWNER)
    }

    private fun trimFreeSlabsLocked() {
        val cap = maxFreeSlabsLocked()
        if (cap <= 0) {
            freeSlabs.clear()
            return
        }
        while (freeSlabs.size > cap) {
            freeSlabs.removeFirst()
        }
    }

    companion object {
        private const val TAG = "ReplayRamPool"
        const val SLAB_SIZE_BYTES: Int = 256 * 1024
        private const val MAX_FREE_SLABS = 32
        private const val FREE_SLABS_PER_OWNER = 16
        private const val MAX_EVICT_ROUNDS = 1024
        private const val MIN_CEILING_BYTES = 128L * 1024 * 1024
        private const val MAX_RESERVE_BYTES = 512L * 1024 * 1024
        private const val FALLBACK_DIRECT_MAX_BYTES = 2L * 1024 * 1024 * 1024

        val SHARED = ReplayRamPool()

        /**
         * 探测本机 JVM 可安全用于回放缓冲的堆外直接内存上限。
         * - 优先解析 `-XX:MaxDirectMemorySize=...`（支持 k/m/g 后缀）；
         * - 未指定或为 0 时回退 `Runtime.getRuntime().maxMemory()`；
         * - 扣除 `minOf(512 MB, maxDirect / 4)` 安全余量，保底至少 128 MB。
         */
        fun detectSafeDirectMemoryCeilingBytes(): Long {
            val args = runCatching { ManagementFactory.getRuntimeMXBean().inputArguments }
                .getOrDefault(emptyList())
            val heapMax = Runtime.getRuntime().maxMemory()
            return computeSafeDirectMemoryCeilingBytes(args, heapMax)
        }

        internal fun computeSafeDirectMemoryCeilingBytes(jvmArgs: List<String>, heapMaxBytes: Long): Long {
            val explicitDirect = parseMaxDirectMemoryArg(jvmArgs)
            val maxDirect = when {
                explicitDirect != null && explicitDirect > 0L -> explicitDirect
                heapMaxBytes > 0L && heapMaxBytes != Long.MAX_VALUE -> heapMaxBytes
                else -> FALLBACK_DIRECT_MAX_BYTES
            }
            val reserve = minOf(MAX_RESERVE_BYTES, maxDirect / 4L)
            return (maxDirect - reserve).coerceAtLeast(MIN_CEILING_BYTES)
        }

        internal fun parseMaxDirectMemoryArg(jvmArgs: List<String>): Long? {
            val prefix = "-XX:MaxDirectMemorySize="
            var parsed: Long? = null
            for (arg in jvmArgs) {
                if (!arg.startsWith(prefix, ignoreCase = true)) continue
                val raw = arg.substring(prefix.length).trim()
                val bytes = parseMemorySizeBytes(raw) ?: continue
                parsed = bytes
            }
            return parsed
        }

        private fun parseMemorySizeBytes(raw: String): Long? {
            if (raw.isEmpty()) return null
            val lower = raw.lowercase(Locale.ROOT)
            val multiplier: Long
            val numberPart: String
            when {
                lower.endsWith("gb") -> {
                    multiplier = 1024L * 1024 * 1024
                    numberPart = lower.dropLast(2)
                }
                lower.endsWith("mb") -> {
                    multiplier = 1024L * 1024
                    numberPart = lower.dropLast(2)
                }
                lower.endsWith("kb") -> {
                    multiplier = 1024L
                    numberPart = lower.dropLast(2)
                }
                lower.endsWith("g") -> {
                    multiplier = 1024L * 1024 * 1024
                    numberPart = lower.dropLast(1)
                }
                lower.endsWith("m") -> {
                    multiplier = 1024L * 1024
                    numberPart = lower.dropLast(1)
                }
                lower.endsWith("k") -> {
                    multiplier = 1024L
                    numberPart = lower.dropLast(1)
                }
                lower.endsWith("b") -> {
                    multiplier = 1L
                    numberPart = lower.dropLast(1)
                }
                else -> {
                    multiplier = 1L
                    numberPart = lower
                }
            }
            val value = numberPart.trim().toLongOrNull() ?: return null
            if (value < 0L) return null
            if (value == 0L) return 0L
            if (value > Long.MAX_VALUE / multiplier) return Long.MAX_VALUE
            return value * multiplier
        }
    }
}
