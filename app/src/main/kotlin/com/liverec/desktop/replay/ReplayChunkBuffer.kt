package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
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
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class ReplayBufferStats(
    val bufferedMillis: Long = 0L,
    val bufferBytes: Long = 0L,
    val chunkCount: Int = 0,
    val seenVideo: Boolean = false,
    val hasContent: Boolean = false,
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

/** 按「磁盘块 → 内存尾块」顺序导出；读完 pinnedFiles 后须调用 [release]。 */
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
) {
    val durationMillis: Long get() = (sliceEndOutTs - sliceStartOutTs).coerceAtLeast(0L)
}

/**
 * 面向一次回放会话的 GOP 环；[bufferDir] 是当前会话专用目录。
 * 写盘与删盘不持状态锁；刷盘期间导出仍可读取已冻结的旧块及新尾块。
 */
class ReplayChunkBuffer(
    private val bufferDir: File,
    windowMillis: Long,
    maxBufferBytes: Long = 2L * 1024 * 1024 * 1024,
    private val targetChunkMillis: Long = DEFAULT_TARGET_CHUNK_MILLIS,
) : FlvTagSink {
    /** 两阶段回放采集句柄；锁定激增前分片并自动追踪续录期新落盘分片，防止被窗口/容量淘汰顶掉。 */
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

    private class DiskChunk(val file: File, source: MemoryChunk) :
        Chunk(source.seq, source.header, source.endOutTs, source.bytes) {
        var refCount = 0
        var evicted = false
    }

    private class CaptureState(
        val handle: PinnedCapture,
        val minIncludedSeq: Long,
        val streamEpoch: Long,
    ) {
        var sealedBeforeSeq: Long = Long.MAX_VALUE
        val pinnedDiskChunks = ArrayList<DiskChunk>()
        val pinnedSeqs = HashSet<Long>()
        val frozenTailsOnClose = ArrayList<MemoryTailChunk>()

        fun sealAt(seqLimit: Long) {
            if (seqLimit < sealedBeforeSeq) sealedBeforeSeq = seqLimit
            handle.markSealed()
        }
    }

    private val lock = ReentrantLock()
    private val flushDone = lock.newCondition()
    private val completedChunks = ArrayDeque<DiskChunk>()
    private val deferredDelete = mutableSetOf<DiskChunk>()
    private val activeCaptures = IdentityHashMap<PinnedCapture, CaptureState>()
    private var completedBytes = 0L
    private var flushingChunk: MemoryChunk? = null
    private var activeChunk: MemoryChunk? = null
    private var nextChunkId = 0L
    private var nextChunkSequence = 0L

    @Volatile // 默认实参在进入 captureSnapshot 的锁前求值。
    private var windowMillis = windowMillis.coerceAtLeast(0L)
    private var maxBufferBytes = maxBufferBytes
    private var closed = false
    private var latestOutTs = 0L
    private var tagsSeen = 0L
    private var seenVideo = false
    private var streamEpoch = 0L
    private var pendingEpochReset = false
    private var scriptTag: FlvTag? = null
    private var videoConfig: FlvTag? = null
    private var audioConfig: FlvTag? = null

    fun updateLimits(windowMillis: Long, maxBufferBytes: Long) {
        val toDelete = mutableListOf<File>()
        lock.withLock {
            this.windowMillis = windowMillis.coerceAtLeast(0L)
            this.maxBufferBytes = maxBufferBytes
            evictLocked(toDelete)
        }
        toDelete.forEach(::deleteChunkFile)
    }

    fun snapshotStats(): ReplayBufferStats = lock.withLock {
        val first = completedChunks.firstOrNull() ?: flushingChunk ?: activeChunk
        val last = activeChunk ?: flushingChunk ?: completedChunks.lastOrNull()
        ReplayBufferStats(
            bufferedMillis = if (first != null && last != null) last.endOutTs - first.header.startOutTs else 0L,
            bufferBytes = bufferedBytesLocked(),
            chunkCount = completedChunks.size + (if (flushingChunk == null) 0 else 1) + (if (activeChunk == null) 0 else 1),
            seenVideo = seenVideo,
            hasContent = last != null,
        )
    }

    /** 录制器交付的 Tag 数据在进入缓冲后按只读使用。 */
    override fun onTag(tag: FlvTag, outTs: Long, wallClockMillis: Long): Long {
        val toDelete = mutableListOf<File>()
        var toFlush: MemoryChunk? = null
        var sequence = 0L
        val written = lock.withLock {
            // 通常只有一条拉流线程；即使多个调用方并发也只允许一个刷盘者。
            while (!closed && flushingChunk != null) flushDone.await()
            if (closed) return 0L
            latestOutTs = if (tagsSeen++ == 0L) outTs.coerceAtLeast(0L) else outTs.coerceAtLeast(latestOutTs)
            val bytes = appendLocked(tag, latestOutTs, wallClockMillis)
            toFlush = flushingChunk
            if (toFlush != null) sequence = nextChunkSequence++
            evictLocked(toDelete)
            bytes
        }
        toDelete.forEach(::deleteChunkFile)
        toFlush?.let { flushChunk(it, sequence) }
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
            if (chunk is DiskChunk && state.pinnedSeqs.add(chunk.seq)) {
                chunk.refCount++
                state.pinnedDiskChunks.add(chunk)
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
        val pinned = state.pinnedDiskChunks.toList()
        state.pinnedDiskChunks.clear()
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
        val files = pinned.map { it.file }
        val durations = pinned.map { (it.endOutTs - it.header.startOutTs).coerceAtLeast(0L) }
        val released = AtomicBoolean()
        ReplaySnapshot(
            pinnedFiles = files,
            memoryTailChunks = tails,
            sliceStartOutTs = sliceStartOutTs,
            sliceEndOutTs = sliceEndOutTs,
            sliceStartWallMillis = sliceStartWallMillis,
            hasVideo = hasVideo,
            audioOnly = !hasVideo,
            release = { if (released.compareAndSet(false, true)) releasePins(pinned) },
            pinnedChunkDurationsMillis = durations,
        )
    }

    fun cancelPinnedCapture(capture: PinnedCapture) {
        val toDelete = mutableListOf<File>()
        lock.withLock {
            val state = activeCaptures.remove(capture) ?: return
            state.sealAt(nextChunkId)
            releasePinsLocked(state.pinnedDiskChunks, toDelete)
            state.pinnedDiskChunks.clear()
            state.pinnedSeqs.clear()
            state.frozenTailsOnClose.clear()
        }
        toDelete.forEach(::deleteChunkFile)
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
        val pinned = selected.filterIsInstance<DiskChunk>()
        val files = pinned.map { it.file }
        pinned.forEach { it.refCount++ }
        val released = AtomicBoolean()
        val start = selected.first().header
        ReplaySnapshot(
            pinnedFiles = files,
            memoryTailChunks = tails,
            sliceStartOutTs = start.startOutTs,
            sliceEndOutTs = sliceEnd,
            sliceStartWallMillis = start.startWallMillis,
            hasVideo = newest.header.hasVideo,
            audioOnly = !newest.header.hasVideo,
            release = { if (released.compareAndSet(false, true)) releasePins(pinned) },
            pinnedChunkDurationsMillis = pinned.map { (it.endOutTs - it.header.startOutTs).coerceAtLeast(0L) },
        )
    }

    override fun close(finalOutTs: Long) {
        val toDelete = mutableListOf<File>()
        lock.withLock {
            if (closed) return
            closed = true
            for (state in activeCaptures.values) {
                collectEligibleMemoryTailsLocked(state, state.frozenTailsOnClose)
                state.sealAt(nextChunkId)
            }
            activeChunk = null
            flushingChunk = null // 若仍在刷盘，由刷盘者删除正式文件或未完成的 .tmp。
            scriptTag = null
            videoConfig = null
            audioConfig = null
            seenVideo = false
            while (completedChunks.isNotEmpty()) evictFirstLocked(toDelete)
            flushDone.signalAll()
        }
        toDelete.forEach(::deleteChunkFile)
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

    private fun flushChunk(chunk: MemoryChunk, sequence: Long) {
        var publishedFile: File? = null
        try {
            publishedFile = writeDiskChunk(chunk, sequence)
        } finally {
            val toDelete = mutableListOf<File>()
            val file = publishedFile
            lock.withLock {
                if (file != null) {
                    if (closed) {
                        toDelete.add(file)
                    } else {
                        val diskChunk = DiskChunk(file, chunk)
                        completedChunks.addLast(diskChunk)
                        completedBytes += chunk.bytes
                        for (state in activeCaptures.values) {
                            if (diskChunk.seq < state.minIncludedSeq || diskChunk.seq >= state.sealedBeforeSeq) continue
                            if (diskChunk.header.codecSignature != state.handle.codecSignature ||
                                diskChunk.header.streamEpoch != state.streamEpoch
                            ) {
                                state.sealAt(diskChunk.seq)
                                continue
                            }
                            if (state.pinnedSeqs.add(diskChunk.seq)) {
                                diskChunk.refCount++
                                state.pinnedDiskChunks.add(diskChunk)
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
                flushDone.signalAll()
                evictLocked(toDelete)
            }
            toDelete.forEach(::deleteChunkFile)
        }
    }

    private fun writeDiskChunk(chunk: MemoryChunk, sequence: Long): File {
        val dir = Files.createDirectories(bufferDir.toPath())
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

    private fun bufferedBytesLocked(): Long = completedBytes + (flushingChunk?.bytes ?: 0L) + (activeChunk?.bytes ?: 0L)

    private fun evictLocked(toDelete: MutableList<File>) {
        val cutoff = (latestOutTs - windowMillis).coerceAtLeast(Long.MIN_VALUE + EVICTION_MARGIN_MILLIS) - EVICTION_MARGIN_MILLIS
        while (completedChunks.isNotEmpty()) {
            val expired = completedChunks.first().endOutTs < cutoff
            val overLimit = maxBufferBytes > 0 && completedChunks.size > 1 && bufferedBytesLocked() > maxBufferBytes
            if (!expired && !overLimit) break
            evictFirstLocked(toDelete)
        }
    }

    private fun evictFirstLocked(toDelete: MutableList<File>) {
        val chunk = completedChunks.removeFirst()
        completedBytes -= chunk.bytes
        chunk.evicted = true
        if (chunk.refCount == 0) toDelete.add(chunk.file) else deferredDelete.add(chunk)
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

    private fun releasePins(pinned: List<DiskChunk>) {
        val toDelete = mutableListOf<File>()
        lock.withLock {
            releasePinsLocked(pinned, toDelete)
        }
        toDelete.forEach(::deleteChunkFile)
    }

    private fun releasePinsLocked(pinned: List<DiskChunk>, toDelete: MutableList<File>) {
        for (chunk in pinned) {
            chunk.refCount--
            if (chunk.refCount == 0 && chunk.evicted) {
                deferredDelete.remove(chunk)
                toDelete.add(chunk.file)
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
