package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.ReplayBufferStorageMode
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.FlvTagSink
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class ReplayBufferStats(
    val bufferedMillis: Long = 0L,
    val bufferBytes: Long = 0L,
    val chunkCount: Int = 0,
    val seenVideo: Boolean = false,
    val hasContent: Boolean = false,
    val storageMode: ReplayBufferStorageMode = ReplayBufferStorageMode.DISK,
    val ramBytes: Long = 0L,
    val diskBytes: Long = 0L,
    val ramSpilledToDisk: Boolean = false,
)

/** 独立 FLV 块；头部和首个媒体包的时间戳归零。Tag 的 payload 只读。 */
data class MemoryTailChunk(
    val scriptTag: FlvTag?,
    val videoConfig: FlvTag?,
    val audioConfig: FlvTag?,
    val tags: List<Pair<FlvTag, Long>>,
    val startOutTs: Long,
    val endOutTs: Long,
    val startWallMillis: Long,
    val codecSignature: String,
    val hasVideo: Boolean,
) {
    fun writeFlvTo(target: File) {
        target.outputStream().buffered().use { out ->
            writeChunkFlv(out, scriptTag, videoConfig, audioConfig, tags)
        }
    }
}

/** 按时间序列（seq）严格排序的快照介质单元：磁盘块、堆外内存块或尚未落块的内存尾块。 */
sealed interface ReplaySnapshotChunk {
    val durationMillis: Long

    data class Disk(
        val file: File,
        override val durationMillis: Long,
    ) : ReplaySnapshotChunk

    data class Ram(
        val block: DirectSlabBlock,
        override val durationMillis: Long,
    ) : ReplaySnapshotChunk

    data class MemoryTail(
        val chunk: MemoryTailChunk,
    ) : ReplaySnapshotChunk {
        override val durationMillis: Long
            get() = (chunk.endOutTs - chunk.startOutTs).coerceAtLeast(0L)
    }
}

/** 按「已封口块 → 内存尾块」顺序导出；读完后须调用 [release] 归还磁盘块与堆外分片引用。 */
data class ReplaySnapshot(
    val pinnedFiles: List<File>,
    val memoryTailChunks: List<MemoryTailChunk>,
    val sliceStartOutTs: Long,
    val sliceEndOutTs: Long,
    val sliceStartWallMillis: Long,
    val hasVideo: Boolean,
    val audioOnly: Boolean,
    val release: () -> Unit,
    val pinnedChunkDurationsMillis: List<Long> = emptyList(),
    val orderedChunks: List<ReplaySnapshotChunk> = emptyList(),
) {
    val durationMillis: Long get() = (sliceEndOutTs - sliceStartOutTs).coerceAtLeast(0L)
}

/**
 * 面向一次回放会话的 GOP 环，支持磁盘缓存（[ReplayBufferStorageMode.DISK]）与纯内存零写盘（[ReplayBufferStorageMode.RAM]）两种介质。
 * - 纯内存模式下绝不提前调用 [bufferDirProvider] 创建目录；仅在磁盘模式或堆外池触发防爆回落时懒创建目录。
 * - 写盘、堆外分片申请/释放、删盘均在 [lock] 之外执行，彻底避免与 [ReplayRamPool] 死锁。
 */
class ReplayChunkBuffer(
    private val bufferDirProvider: () -> File,
    windowMillis: Long,
    maxBufferBytes: Long = 2L * 1024 * 1024 * 1024,
    private val targetChunkMillis: Long = DEFAULT_TARGET_CHUNK_MILLIS,
    storageMode: ReplayBufferStorageMode = ReplayBufferStorageMode.DISK,
    ramPool: ReplayRamPool? = null,
    ramOwnerId: String = "",
) : FlvTagSink {

    constructor(
        bufferDir: File,
        windowMillis: Long,
        maxBufferBytes: Long = 2L * 1024 * 1024 * 1024,
        targetChunkMillis: Long = DEFAULT_TARGET_CHUNK_MILLIS,
        storageMode: ReplayBufferStorageMode = ReplayBufferStorageMode.DISK,
        ramPool: ReplayRamPool? = null,
        ramOwnerId: String = "",
    ) : this(
        bufferDirProvider = { bufferDir },
        windowMillis = windowMillis,
        maxBufferBytes = maxBufferBytes,
        targetChunkMillis = targetChunkMillis,
        storageMode = storageMode,
        ramPool = ramPool,
        ramOwnerId = ramOwnerId,
    )

    /** 两阶段回放采集句柄；锁定激增前分片并自动追踪续录期新落块分片，防止被窗口/容量淘汰顶掉。 */
    class PinnedCapture internal constructor(
        val startOutTs: Long,
        val codecSignature: String,
    ) {
        @Volatile
        private var sealedFlag = false
        val isSealed: Boolean get() = sealedFlag

        internal fun markSealed() {
            sealedFlag = true
        }
    }

    private data class ChunkHeader(
        val scriptTag: FlvTag?,
        val videoConfig: FlvTag?,
        val audioConfig: FlvTag?,
        val codecSignature: String,
        val startOutTs: Long,
        val startWallMillis: Long,
        val streamEpoch: Long,
        val hasVideo: Boolean,
    )

    private sealed class Chunk(val seq: Long, val header: ChunkHeader, var endOutTs: Long, var bytes: Long)

    private class MemoryChunk(seq: Long, header: ChunkHeader, headerBytes: Long) :
        Chunk(seq, header, header.startOutTs, headerBytes) {
        val tags = ArrayList<Pair<FlvTag, Long>>()
        var truncated = false

        fun freeze() = MemoryTailChunk(
            scriptTag = header.scriptTag,
            videoConfig = header.videoConfig,
            audioConfig = header.audioConfig,
            tags = Collections.unmodifiableList(ArrayList(tags)),
            startOutTs = header.startOutTs,
            endOutTs = endOutTs,
            startWallMillis = header.startWallMillis,
            codecSignature = header.codecSignature,
            hasVideo = header.hasVideo,
        )
    }

    private sealed class SealedChunk(source: MemoryChunk) :
        Chunk(source.seq, source.header, source.endOutTs, source.bytes) {
        var refCount = 0
        var evicted = false
    }

    private class DiskChunk(
        val file: File,
        source: MemoryChunk,
        val spilledFromRam: Boolean = false,
    ) : SealedChunk(source)

    private class RamChunk(
        val block: DirectSlabBlock,
        source: MemoryChunk,
    ) : SealedChunk(source)

    private class PendingDisposal {
        val files = mutableListOf<File>()
        val blocks = mutableListOf<DirectSlabBlock>()

        fun add(chunk: SealedChunk) {
            when (chunk) {
                is DiskChunk -> files.add(chunk.file)
                is RamChunk -> blocks.add(chunk.block)
            }
        }

        fun execute(deleteFile: (File) -> Unit) {
            files.forEach(deleteFile)
            blocks.forEach { block ->
                runCatching { block.release() }
                    .onFailure { error -> AppLog.w(TAG, "释放堆外回放分片失败：${error.message}", error) }
            }
        }
    }

    private class CaptureState(
        val handle: PinnedCapture,
        val minIncludedSeq: Long,
        val streamEpoch: Long,
    ) {
        var sealedBeforeSeq: Long = Long.MAX_VALUE
        val pinnedChunks = ArrayList<SealedChunk>()
        val pinnedSeqs = HashSet<Long>()
        val frozenTailsOnClose = ArrayList<MemoryTailChunk>()

        fun sealAt(seqLimit: Long) {
            if (seqLimit < sealedBeforeSeq) sealedBeforeSeq = seqLimit
            handle.markSealed()
        }
    }

    private val effectiveRamPool: ReplayRamPool = ramPool ?: ReplayRamPool.SHARED
    private val ownerId: String = ramOwnerId.ifBlank { "replay-buf-${OWNER_SEQ.incrementAndGet()}" }
    // 独立同步共享池 owner 注册状态：单向锁序 poolSyncLock -> lock(短读即释) / poolLock，严禁在 lock 或 poolLock 内获取。
    private val poolSyncLock = Any()
    private var poolOwnerRegistered = false

    private val lock = ReentrantLock()
    private val flushDone = lock.newCondition()
    private val completedChunks = ArrayDeque<SealedChunk>()
    private val deferredRelease = mutableSetOf<SealedChunk>()
    private val activeCaptures = IdentityHashMap<PinnedCapture, CaptureState>()
    private var completedDiskBytes = 0L
    private var completedRamBytes = 0L
    private var completedRamAllocatedBytes = 0L
    private var spilledDiskChunkCount = 0
    private var flushingChunk: MemoryChunk? = null
    private var flushingAsRam = false
    private var activeChunk: MemoryChunk? = null
    private var nextChunkId = 0L
    private var nextChunkSequence = 0L

    @Volatile // 默认实参在进入 captureSnapshot 的锁前求值。
    private var windowMillis = windowMillis.coerceAtLeast(0L)
    private var maxBufferBytes = maxBufferBytes

    @Volatile
    private var storageMode: ReplayBufferStorageMode = storageMode
    private var closed = false
    private var latestOutTs = 0L
    private var tagsSeen = 0L
    private var seenVideo = false
    private var streamEpoch = 0L
    private var pendingEpochReset = false
    private var scriptTag: FlvTag? = null
    private var videoConfig: FlvTag? = null
    private var audioConfig: FlvTag? = null

    init {
        if (this.storageMode == ReplayBufferStorageMode.RAM) {
            syncRamPoolRegistration()
        }
    }

    fun updateLimits(
        windowMillis: Long,
        maxBufferBytes: Long,
        storageMode: ReplayBufferStorageMode? = null,
    ) {
        val disposal = PendingDisposal()
        lock.withLock {
            this.windowMillis = windowMillis.coerceAtLeast(0L)
            this.maxBufferBytes = maxBufferBytes
            if (storageMode != null && storageMode != this.storageMode) {
                this.storageMode = storageMode
            }
            evictLocked(disposal)
        }
        disposal.execute(::deleteChunkFile)
        syncRamPoolRegistration()
    }

    fun snapshotStats(): ReplayBufferStats = lock.withLock {
        val first = completedChunks.firstOrNull() ?: flushingChunk ?: activeChunk
        val last = activeChunk ?: flushingChunk ?: completedChunks.lastOrNull()
        val mode = storageMode
        val activeAndFlushingBytes = (flushingChunk?.bytes ?: 0L) + (activeChunk?.bytes ?: 0L)
        ReplayBufferStats(
            bufferedMillis = if (first != null && last != null) last.endOutTs - first.header.startOutTs else 0L,
            bufferBytes = completedDiskBytes + completedRamBytes + activeAndFlushingBytes,
            chunkCount = completedChunks.size + (if (flushingChunk == null) 0 else 1) + (if (activeChunk == null) 0 else 1),
            seenVideo = seenVideo,
            hasContent = last != null,
            storageMode = mode,
            ramBytes = completedRamBytes + activeAndFlushingBytes,
            diskBytes = completedDiskBytes,
            ramSpilledToDisk = mode == ReplayBufferStorageMode.RAM && spilledDiskChunkCount > 0,
        )
    }

    /** 录制器交付的 Tag 数据在进入缓冲后按只读使用。 */
    override fun onTag(tag: FlvTag, outTs: Long, wallClockMillis: Long): Long {
        val disposal = PendingDisposal()
        var toFlush: MemoryChunk? = null
        var flushMode = ReplayBufferStorageMode.DISK
        var sequence = 0L
        val written = lock.withLock {
            // 通常只有一条拉流线程；即使多个调用方并发也只允许一个刷盘者。
            while (!closed && flushingChunk != null) flushDone.await()
            if (closed) return 0L
            latestOutTs = if (tagsSeen++ == 0L) outTs.coerceAtLeast(0L) else outTs.coerceAtLeast(latestOutTs)
            val bytes = appendLocked(tag, latestOutTs, wallClockMillis)
            toFlush = flushingChunk
            if (toFlush != null) {
                sequence = nextChunkSequence++
                flushMode = storageMode
                flushingAsRam = (flushMode == ReplayBufferStorageMode.RAM)
            }
            evictLocked(disposal)
            bytes
        }
        disposal.execute(::deleteChunkFile)
        if (disposal.blocks.isNotEmpty()) syncRamPoolRegistration()
        toFlush?.let { flushChunk(it, sequence, flushMode) }
        return written
    }

    override fun onStreamReset(reason: String) {
        lock.withLock {
            if (!closed) {
                pendingEpochReset = true
                for (state in activeCaptures.values) {
                    state.sealAt(nextChunkId)
                }
            }
        }
    }

    fun beginPinnedCapture(preRollMillis: Long): PinnedCapture? = lock.withLock {
        if (closed) return@withLock null
        val chunks = buildList<Chunk> {
            addAll(completedChunks)
            flushingChunk?.let { add(it) }
            activeChunk?.let { add(it) }
        }
        val newest = chunks.lastOrNull() ?: return@withLock null
        val sliceEnd = newest.endOutTs
        val targetStart = sliceEnd - preRollMillis.coerceAtLeast(0L)
        val windowStart = chunks.indexOfLast { it.header.startOutTs <= targetStart }.coerceAtLeast(0)
        val signature = newest.header.codecSignature
        val epoch = newest.header.streamEpoch
        var first = chunks.lastIndex
        while (first > windowStart &&
            chunks[first - 1].header.codecSignature == signature &&
            chunks[first - 1].header.streamEpoch == epoch
        ) first--

        val selected = chunks.subList(first, chunks.size)
        val firstChunk = selected.first()
        val handle = PinnedCapture(
            startOutTs = firstChunk.header.startOutTs,
            codecSignature = signature,
        )
        val state = CaptureState(
            handle = handle,
            minIncludedSeq = firstChunk.seq,
            streamEpoch = epoch,
        )
        for (chunk in selected) {
            if (chunk is SealedChunk && state.pinnedSeqs.add(chunk.seq)) {
                chunk.refCount++
                state.pinnedChunks.add(chunk)
            }
        }
        activeCaptures[handle] = state
        handle
    }

    fun finishPinnedCapture(capture: PinnedCapture): ReplaySnapshot? = lock.withLock {
        val state = activeCaptures.remove(capture) ?: return@withLock null
        val tails = if (closed) {
            state.frozenTailsOnClose.toList()
        } else {
            val collected = ArrayList<MemoryTailChunk>()
            collectEligibleMemoryTailsLocked(state, collected)
            collected
        }
        val pinned = state.pinnedChunks.sortedBy { it.seq }
        state.pinnedChunks.clear()
        state.pinnedSeqs.clear()
        state.frozenTailsOnClose.clear()
        if (pinned.isEmpty() && tails.isEmpty()) {
            return@withLock null
        }

        val sliceStartOutTs: Long
        val sliceStartWallMillis: Long
        val hasVideo: Boolean
        if (pinned.isNotEmpty()) {
            val firstHeader = pinned.first().header
            sliceStartOutTs = firstHeader.startOutTs
            sliceStartWallMillis = firstHeader.startWallMillis
            hasVideo = firstHeader.hasVideo
        } else {
            val firstTail = tails.first()
            sliceStartOutTs = firstTail.startOutTs
            sliceStartWallMillis = firstTail.startWallMillis
            hasVideo = firstTail.hasVideo
        }
        val sliceEndOutTs = if (tails.isNotEmpty()) tails.last().endOutTs else pinned.last().endOutTs
        buildSnapshot(
            pinned = pinned,
            tails = tails,
            sliceStartOutTs = sliceStartOutTs,
            sliceEndOutTs = sliceEndOutTs,
            sliceStartWallMillis = sliceStartWallMillis,
            hasVideo = hasVideo,
        )
    }

    fun cancelPinnedCapture(capture: PinnedCapture) {
        val disposal = PendingDisposal()
        lock.withLock {
            val state = activeCaptures.remove(capture) ?: return
            state.sealAt(nextChunkId)
            releasePinsLocked(state.pinnedChunks, disposal)
            state.pinnedChunks.clear()
            state.pinnedSeqs.clear()
            state.frozenTailsOnClose.clear()
        }
        disposal.execute(::deleteChunkFile)
        syncRamPoolRegistration()
    }

    fun captureSnapshot(requestedWindowMillis: Long = windowMillis): ReplaySnapshot? = lock.withLock {
        if (closed) return@withLock null
        val chunks = buildList<Chunk> {
            addAll(completedChunks)
            flushingChunk?.let { add(it) }
            activeChunk?.let { add(it) }
        }
        val newest = chunks.lastOrNull() ?: return@withLock null
        // 断流、等待下一 IDR 或触发内存上限期间，终点仍是最后一帧可读数据。
        val sliceEnd = newest.endOutTs
        val targetStart = sliceEnd - requestedWindowMillis.coerceAtLeast(0L)
        val windowStart = chunks.indexOfLast { it.header.startOutTs <= targetStart }.coerceAtLeast(0)
        val signature = newest.header.codecSignature
        var first = chunks.lastIndex
        while (first > windowStart && chunks[first - 1].header.codecSignature == signature) first--

        val selected = chunks.subList(first, chunks.size)
        val tails = selected.filterIsInstance<MemoryChunk>().map { it.freeze() }
        val pinned = selected.filterIsInstance<SealedChunk>()
        pinned.forEach { it.refCount++ }
        val start = selected.first().header
        buildSnapshot(
            pinned = pinned,
            tails = tails,
            sliceStartOutTs = start.startOutTs,
            sliceEndOutTs = sliceEnd,
            sliceStartWallMillis = start.startWallMillis,
            hasVideo = newest.header.hasVideo,
        )
    }

    override fun close(finalOutTs: Long) {
        val disposal = PendingDisposal()
        lock.withLock {
            if (closed) return
            closed = true
            for (state in activeCaptures.values) {
                collectEligibleMemoryTailsLocked(state, state.frozenTailsOnClose)
                state.sealAt(nextChunkId)
            }
            activeChunk = null
            flushingChunk = null // 若仍在刷盘，由刷盘者删除正式文件或归还堆外分片。
            scriptTag = null
            videoConfig = null
            audioConfig = null
            seenVideo = false
            while (completedChunks.isNotEmpty()) evictFirstLocked(disposal)
            flushDone.signalAll()
        }
        disposal.execute(::deleteChunkFile)
        syncRamPoolRegistration()
    }

    private fun buildSnapshot(
        pinned: List<SealedChunk>,
        tails: List<MemoryTailChunk>,
        sliceStartOutTs: Long,
        sliceEndOutTs: Long,
        sliceStartWallMillis: Long,
        hasVideo: Boolean,
    ): ReplaySnapshot {
        val diskChunks = pinned.filterIsInstance<DiskChunk>()
        val files = diskChunks.map { it.file }
        val diskDurations = diskChunks.map { (it.endOutTs - it.header.startOutTs).coerceAtLeast(0L) }
        val ordered = buildList<ReplaySnapshotChunk>(pinned.size + tails.size) {
            for (chunk in pinned) {
                val dur = (chunk.endOutTs - chunk.header.startOutTs).coerceAtLeast(0L)
                when (chunk) {
                    is DiskChunk -> add(ReplaySnapshotChunk.Disk(chunk.file, dur))
                    is RamChunk -> add(ReplaySnapshotChunk.Ram(chunk.block, dur))
                }
            }
            for (tail in tails) {
                add(ReplaySnapshotChunk.MemoryTail(tail))
            }
        }
        val released = AtomicBoolean()
        return ReplaySnapshot(
            pinnedFiles = files,
            memoryTailChunks = tails,
            sliceStartOutTs = sliceStartOutTs,
            sliceEndOutTs = sliceEndOutTs,
            sliceStartWallMillis = sliceStartWallMillis,
            hasVideo = hasVideo,
            audioOnly = !hasVideo,
            release = { if (released.compareAndSet(false, true)) releasePins(pinned) },
            pinnedChunkDurationsMillis = diskDurations,
            orderedChunks = ordered,
        )
    }

    private fun appendLocked(tag: FlvTag, outTs: Long, now: Long): Long {
        val tagBytes = tag.flvBytes()
        if (tag.isVideo && !seenVideo) {
            seenVideo = true
            if (activeChunk != null) pendingEpochReset = true
        }
        when {
            tag.isScript -> {
                scriptTag = tag.copyPayload()
                return tagBytes
            }
            tag.isVideoConfig -> {
                if (videoConfig?.data?.contentEquals(tag.data) != true) {
                    if (videoConfig != null || activeChunk != null) pendingEpochReset = true
                    videoConfig = tag.copyPayload()
                }
                return tagBytes
            }
            tag.isAudioConfig -> {
                if (audioConfig?.data?.contentEquals(tag.data) != true) {
                    if (audioConfig != null || activeChunk != null) pendingEpochReset = true
                    audioConfig = tag.copyPayload()
                }
                return tagBytes
            }
            !tag.isVideo && !tag.isAudio -> return 0L
        }

        val canStart = tag.canStartSegment(seenVideo)
        val current = activeChunk
        if (current != null && canStart && (
                pendingEpochReset || current.truncated || current.bytes + tagBytes > MAX_ACTIVE_CHUNK_BYTES ||
                    outTs - current.header.startOutTs >= targetChunkMillis
                )
        ) {
            // 完整相邻块的时长以新块首帧为边界；有丢帧的块保留实际末帧时间。
            if (!pendingEpochReset && !current.truncated) current.endOutTs = outTs
            flushingChunk = current
            activeChunk = null
        }
        if (activeChunk == null) {
            if (!canStart) return 0L
            val headerBytes = 13L + scriptTag.flvBytes() + videoConfig.flvBytes() + audioConfig.flvBytes()
            if (headerBytes + tagBytes > MAX_ACTIVE_CHUNK_BYTES) return 0L
            if (pendingEpochReset) {
                streamEpoch++
                pendingEpochReset = false
            }
            val newChunk = MemoryChunk(
                nextChunkId++,
                ChunkHeader(scriptTag, videoConfig, audioConfig, codecSignature(tag.isVideo), outTs, now, streamEpoch, tag.isVideo),
                headerBytes,
            )
            activeChunk = newChunk
            for (state in activeCaptures.values) {
                if (newChunk.seq < state.sealedBeforeSeq &&
                    (newChunk.header.codecSignature != state.handle.codecSignature ||
                        newChunk.header.streamEpoch != state.streamEpoch)
                ) {
                    state.sealAt(newChunk.seq)
                }
            }
        }
        val chunk = checkNotNull(activeChunk)
        if (pendingEpochReset || chunk.truncated) return 0L
        if (chunk.bytes + tagBytes > MAX_ACTIVE_CHUNK_BYTES) {
            // 不能从非关键帧起块，也不能继续留下依赖已丢帧的画面。
            chunk.truncated = true
            return 0L
        }
        chunk.tags += tag to (outTs - chunk.header.startOutTs)
        chunk.endOutTs = outTs
        chunk.bytes += tagBytes
        return tagBytes
    }

    private fun codecSignature(hasVideo: Boolean): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(if (hasVideo) 1.toByte() else 0.toByte())
        for (config in listOf(videoConfig, audioConfig)) {
            // 长度区分空配置及不同的音视频头边界。
            val size = config?.data?.size ?: -1
            for (shift in 24 downTo 0 step 8) digest.update((size ushr shift).toByte())
            if (config != null) digest.update(config.data)
        }
        return Base64.getEncoder().encodeToString(digest.digest())
    }

    private fun flushChunk(chunk: MemoryChunk, sequence: Long, flushMode: ReplayBufferStorageMode) {
        var sealedResult: SealedChunk? = null
        var inProgressBlock: DirectSlabBlock? = null
        var inProgressFile: File? = null
        try {
            if (lock.withLock { closed }) return
            if (flushMode == ReplayBufferStorageMode.RAM) {
                syncRamPoolRegistration()
                if (lock.withLock { closed }) return
                val block = effectiveRamPool.acquire(ownerId, chunk.bytes)
                if (block != null) {
                    inProgressBlock = block
                    val header = chunk.header
                    block.fill { out ->
                        writeChunkFlv(out, header.scriptTag, header.videoConfig, header.audioConfig, chunk.tags)
                    }
                    sealedResult = RamChunk(block, chunk)
                    inProgressBlock = null
                } else {
                    if (lock.withLock { closed }) return
                    AppLog.w(TAG, "[$ownerId] 堆外内存接近上限或分配受限，单块 #${chunk.seq}（${chunk.bytes} B）自动溢写磁盘保护")
                    val spilledFile = writeDiskChunk(chunk, sequence)
                    inProgressFile = spilledFile
                    sealedResult = DiskChunk(spilledFile, chunk, spilledFromRam = true)
                    inProgressFile = null
                }
            } else {
                val diskFile = writeDiskChunk(chunk, sequence)
                inProgressFile = diskFile
                sealedResult = DiskChunk(diskFile, chunk, spilledFromRam = false)
                inProgressFile = null
            }
        } finally {
            inProgressBlock?.let { block ->
                runCatching { block.release() }
                    .onFailure { error -> AppLog.w(TAG, "回收未完成堆外分片失败：${error.message}", error) }
            }
            inProgressFile?.let(::deleteChunkFile)
            val disposal = PendingDisposal()
            val published = sealedResult
            lock.withLock {
                if (published != null) {
                    if (closed) {
                        disposal.add(published)
                    } else {
                        addCompletedChunkLocked(published)
                        for (state in activeCaptures.values) {
                            if (published.seq < state.minIncludedSeq || published.seq >= state.sealedBeforeSeq) continue
                            if (published.header.codecSignature != state.handle.codecSignature ||
                                published.header.streamEpoch != state.streamEpoch
                            ) {
                                state.sealAt(published.seq)
                                continue
                            }
                            if (state.pinnedSeqs.add(published.seq)) {
                                published.refCount++
                                state.pinnedChunks.add(published)
                            }
                        }
                    }
                } else if (!closed) {
                    for (state in activeCaptures.values) {
                        if (chunk.seq >= state.minIncludedSeq && chunk.seq < state.sealedBeforeSeq) {
                            state.sealAt(chunk.seq)
                        }
                    }
                }
                flushingChunk = null
                flushingAsRam = false
                flushDone.signalAll()
                evictLocked(disposal)
            }
            disposal.execute(::deleteChunkFile)
            syncRamPoolRegistration()
        }
    }

    private fun writeDiskChunk(chunk: MemoryChunk, sequence: Long): File {
        val dir = Files.createDirectories(bufferDirProvider().toPath())
        val name = "chunk_${sequence.toString().padStart(6, '0')}.flv"
        val temp = dir.resolve("$name.tmp")
        val target = dir.resolve(name)
        val output = Files.newOutputStream(temp, CREATE_NEW, WRITE)
        var published = false
        try {
            output.buffered().use { out ->
                val header = chunk.header
                writeChunkFlv(out, header.scriptTag, header.videoConfig, header.audioConfig, chunk.tags)
            }
            if (Files.exists(target)) throw FileAlreadyExistsException(target.toString())
            Files.move(temp, target, ATOMIC_MOVE)
            published = true
            return target.toFile()
        } finally {
            if (!published) deleteChunkFile(temp.toFile())
        }
    }

    private fun addCompletedChunkLocked(chunk: SealedChunk) {
        completedChunks.addLast(chunk)
        when (chunk) {
            is DiskChunk -> {
                completedDiskBytes += chunk.bytes
                if (chunk.spilledFromRam) spilledDiskChunkCount++
            }
            is RamChunk -> {
                completedRamBytes += chunk.bytes
                completedRamAllocatedBytes += chunk.block.allocatedBytes
            }
        }
    }

    private fun bufferedBytesLocked(): Long =
        completedDiskBytes + completedRamBytes + (flushingChunk?.bytes ?: 0L) + (activeChunk?.bytes ?: 0L)

    private fun evictLocked(disposal: PendingDisposal) {
        val cutoff = (latestOutTs - windowMillis).coerceAtLeast(Long.MIN_VALUE + EVICTION_MARGIN_MILLIS) - EVICTION_MARGIN_MILLIS
        while (completedChunks.isNotEmpty()) {
            val expired = completedChunks.first().endOutTs < cutoff
            val overLimit = if (storageMode == ReplayBufferStorageMode.RAM) {
                // 纯内存模式按时间窗口与共享堆外池管理，不被磁盘上限截断；若存在历史/溢写磁盘块则仍约束磁盘占用。
                maxBufferBytes > 0L && completedDiskBytes > maxBufferBytes && completedChunks.size > 1
            } else {
                maxBufferBytes > 0L && completedChunks.size > 1 && bufferedBytesLocked() > maxBufferBytes
            }
            if (!expired && !overLimit) break
            evictFirstLocked(disposal)
        }
    }

    private fun evictFirstLocked(disposal: PendingDisposal): SealedChunk {
        val chunk = completedChunks.removeFirst()
        when (chunk) {
            is DiskChunk -> {
                completedDiskBytes = (completedDiskBytes - chunk.bytes).coerceAtLeast(0L)
                if (chunk.spilledFromRam) spilledDiskChunkCount = (spilledDiskChunkCount - 1).coerceAtLeast(0)
            }
            is RamChunk -> {
                completedRamBytes = (completedRamBytes - chunk.bytes).coerceAtLeast(0L)
                completedRamAllocatedBytes = (completedRamAllocatedBytes - chunk.block.allocatedBytes).coerceAtLeast(0L)
            }
        }
        chunk.evicted = true
        if (chunk.refCount == 0) disposal.add(chunk) else deferredRelease.add(chunk)
        return chunk
    }

    private fun evictOldestUnpinnedRam(@Suppress("UNUSED_PARAMETER") neededBytes: Long): Long {
        val disposal = PendingDisposal()
        var freedRamBytes = 0L
        lock.withLock {
            val targetIndex = completedChunks.indexOfFirst { it is RamChunk && it.refCount == 0 }
            if (targetIndex < 0) return 0L
            // 从队头连续淘汰至首个未锁定内存块，确保环形缓冲时间轴无中间空洞。
            repeat(targetIndex + 1) {
                val evicted = evictFirstLocked(disposal)
                if (evicted is RamChunk && evicted.refCount == 0) {
                    freedRamBytes += evicted.block.allocatedBytes
                }
            }
        }
        disposal.execute(::deleteChunkFile)
        syncRamPoolRegistration()
        return freedRamBytes
    }

    private fun currentRamBytesForPool(): Long = lock.withLock { completedRamAllocatedBytes }

    private fun syncRamPoolRegistration() {
        synchronized(poolSyncLock) {
            val shouldBeRegistered = lock.withLock {
                !closed && (
                    storageMode == ReplayBufferStorageMode.RAM ||
                        completedRamBytes > 0L ||
                        flushingAsRam ||
                        deferredRelease.any { it is RamChunk }
                    )
            }
            if (shouldBeRegistered && !poolOwnerRegistered) {
                effectiveRamPool.registerOwner(
                    ReplayRamPool.Owner(
                        id = ownerId,
                        evictOldestUnpinned = ::evictOldestUnpinnedRam,
                        currentRamBytes = ::currentRamBytesForPool,
                    ),
                )
                poolOwnerRegistered = true
            } else if (!shouldBeRegistered && poolOwnerRegistered) {
                effectiveRamPool.unregisterOwner(ownerId)
                poolOwnerRegistered = false
            }
        }
    }

    private fun collectEligibleMemoryTailsLocked(state: CaptureState, out: MutableList<MemoryTailChunk>) {
        val candidates = listOfNotNull(flushingChunk, activeChunk)
        for (chunk in candidates) {
            if (chunk.seq >= state.sealedBeforeSeq) break
            if (chunk.seq < state.minIncludedSeq) continue
            if (chunk.seq in state.pinnedSeqs) continue
            if (chunk.header.codecSignature != state.handle.codecSignature ||
                chunk.header.streamEpoch != state.streamEpoch
            ) {
                state.sealAt(chunk.seq)
                break
            }
            out.add(chunk.freeze())
        }
    }

    private fun releasePins(pinned: List<SealedChunk>) {
        val disposal = PendingDisposal()
        lock.withLock {
            releasePinsLocked(pinned, disposal)
        }
        disposal.execute(::deleteChunkFile)
        syncRamPoolRegistration()
    }

    private fun releasePinsLocked(pinned: List<SealedChunk>, disposal: PendingDisposal) {
        for (chunk in pinned) {
            chunk.refCount--
            if (chunk.refCount == 0 && chunk.evicted) {
                deferredRelease.remove(chunk)
                disposal.add(chunk)
            }
        }
    }

    private fun deleteChunkFile(file: File) {
        try {
            Files.deleteIfExists(file.toPath())
        } catch (e: IOException) {
            AppLog.w(TAG, "删除回放块 ${file.name} 失败：${e.message}", e)
        }
    }

    companion object {
        const val DEFAULT_TARGET_CHUNK_MILLIS = 5_000L
        private const val TAG = "ReplayChunkBuffer"
        private const val MAX_ACTIVE_CHUNK_BYTES = 32L * 1024 * 1024
        private const val EVICTION_MARGIN_MILLIS = DEFAULT_TARGET_CHUNK_MILLIS
        private val OWNER_SEQ = AtomicLong(0L)
    }
}

private fun FlvTag?.flvBytes(): Long = if (this == null) 0L else data.size + 15L

private fun FlvTag.copyPayload(): FlvTag = FlvTag(type, timestamp, data.copyOf())

private fun writeChunkFlv(
    out: OutputStream,
    scriptTag: FlvTag?,
    videoConfig: FlvTag?,
    audioConfig: FlvTag?,
    tags: List<Pair<FlvTag, Long>>,
) {
    Flv.writeFileHeader(out)
    scriptTag?.let { Flv.writeTag(out, it, 0L) }
    videoConfig?.let { Flv.writeTag(out, it, 0L) }
    audioConfig?.let { Flv.writeTag(out, it, 0L) }
    for ((tag, timestamp) in tags) Flv.writeTag(out, tag, timestamp)
    out.flush()
}
