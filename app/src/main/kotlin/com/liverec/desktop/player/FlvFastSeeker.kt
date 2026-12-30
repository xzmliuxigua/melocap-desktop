package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 无索引本地 FLV 快速定位结果：从 [keyframeOffset] 起重基准时间戳并注入序列头，
 * 让 FFmpeg 通过 `pipe:0` 直接从最近关键帧解码，跳过前面数 GB 线性扫描。
 */
internal data class FlvSeekPlan(
    val file: File,
    val headerFlags: Byte,
    val keyframeOffset: Long,
    val rebaseTimestampMs: Long,
    val deltaMillis: Long,
    val videoConfigTag: FlvTag?,
    val audioConfigTag: FlvTag?,
)

/**
 * 后台虚拟 FLV 喂流会话。关闭时可安全唤醒并终止读盘/写管道守护线程。
 */
internal class FlvFeedSession(
    private val targetOutput: OutputStream,
    private val closeInput: () -> Unit,
    private val onStopRequested: () -> Unit,
) : AutoCloseable {
    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var closed = false

    val isClosed: Boolean get() = closed

    internal fun attachThread(worker: Thread) {
        thread = worker
    }

    /** 先置位停止标记（推荐在终止 FFmpeg 进程前调用，确保管道写端立即解除阻塞）。 */
    fun markClosed() {
        closed = true
        onStopRequested()
    }

    override fun close() {
        closed = true
        onStopRequested()
        runCatching { closeInput() }
        runCatching { targetOutput.close() }
        val worker = thread
        if (worker != null && worker !== Thread.currentThread()) {
            val wasInterrupted = Thread.interrupted()
            try {
                runCatching { worker.join(200L) }
            } finally {
                if (wasInterrupted) Thread.currentThread().interrupt()
            }
        }
    }
}

/**
 * 无 `onMetaData.keyframes` 索引表的本地 FLV 文件 $O(\log N)$ 二分关键帧定位器与虚拟喂流器。
 *
 * - 全程以只读模式访问源文件，绝不修改用户录播/导入文件；
 * - 遇到已含 `keyframes` 索引的 FLV、时间戳非单调或任何异常时返回 `null`，由调用方无感回退直接文件路径 `-ss`。
 */
internal object FlvFastSeeker {
    private const val TAG = "FlvFastSeeker"

    /** 小于该偏移量时直接让 FFmpeg 从文件头快进即可，无需起额外喂流线程。 */
    const val FAST_SEEK_THRESHOLD_MS = 3_000L

    private const val FLV_HEADER_BYTES = 13L
    private const val TAG_HEADER_BYTES = 11
    private const val PREV_TAG_SIZE_BYTES = 4
    private const val MAX_TAG_BYTES = 16 * 1024 * 1024

    private const val MAX_CACHED_FILES = 32
    private const val MAX_CACHED_ENTRIES = 2_048
    private const val MAX_BINARY_ITERATIONS = 24
    private const val BINARY_STOP_BYTES = 256L * 1024L
    private const val MAX_HEAD_SCAN_TAGS = 64
    private const val MAX_TAIL_SCAN_TAGS = 64
    private const val MAX_FORWARD_REFINE_BYTES = 16L * 1024L * 1024L
    private const val MAX_FORWARD_REFINE_TAGS = 8_000
    private const val MAX_BACKWARD_REFINE_BYTES = 48L * 1024L * 1024L
    private const val MAX_BACKWARD_REFINE_TAGS = 12_000
    private const val MAX_ALLOWED_DELTA_MS = 60_000L
    private const val MAX_DISCONTINUITY_JUMP_MS = 15_000L
    private const val MAX_ADJACENT_TS_JUMP_MS = 300_000L
    private const val MONOTONIC_TOLERANCE_MS = 5_000L
    private const val AUDIO_LOOKAHEAD_WINDOW_MS = 500L
    private const val REQUIRED_CHAIN_TAGS = 4
    private const val MIN_EOF_CHAIN_TAGS = 2
    private const val FEED_BUFFER_BYTES = 256 * 1024
    private const val EARLY_FLUSH_TAGS = 8

    private val RESYNC_WINDOWS = intArrayOf(256 * 1024, 1024 * 1024, 2 * 1024 * 1024)

    private class FileIndexState(
        @Volatile var usable: Boolean,
        val fileLength: Long,
        val headerFlags: Byte,
        val hasVideo: Boolean,
        val firstMediaOffset: Long,
        val firstMediaTs: Long,
        val lastMediaOffset: Long,
        val lastMediaTs: Long,
        val initialVideoConfig: FlvTag?,
        val initialAudioConfig: FlvTag?,
    ) {
        private val lock = Any()
        private val anchors = TreeMap<Long, Long>()
        private val keyframes = TreeMap<Long, Long>()

        init {
            if (firstMediaOffset >= FLV_HEADER_BYTES && firstMediaTs >= 0L) {
                anchors[firstMediaTs] = firstMediaOffset
            }
            if (lastMediaOffset >= FLV_HEADER_BYTES && lastMediaTs >= firstMediaTs) {
                anchors[lastMediaTs] = lastMediaOffset
            }
        }

        fun recordAnchor(ts: Long, offset: Long) {
            if (ts < 0L || offset < FLV_HEADER_BYTES || offset >= fileLength) return
            synchronized(lock) {
                if (anchors.size >= MAX_CACHED_ENTRIES && !anchors.containsKey(ts)) {
                    // 优先保留首尾锚点，淘汰次小旧锚点以维持有界内存
                    val second = anchors.higherKey(anchors.firstKey())
                    if (second != null && second != anchors.lastKey()) {
                        anchors.remove(second)
                    } else {
                        return
                    }
                }
                anchors.putIfAbsent(ts, offset)
            }
        }

        fun recordKeyframe(ts: Long, offset: Long) {
            if (ts < 0L || offset < FLV_HEADER_BYTES || offset >= fileLength) return
            synchronized(lock) {
                if (keyframes.size >= MAX_CACHED_ENTRIES && !keyframes.containsKey(ts)) {
                    keyframes.pollFirstEntry()
                }
                keyframes[ts] = offset
            }
        }

        fun bracket(targetTs: Long): Pair<Pair<Long, Long>, Pair<Long, Long>> = synchronized(lock) {
            val floor = anchors.floorEntry(targetTs)
            val ceil = anchors.ceilingEntry(targetTs)
            val lo = if (floor != null) floor.key to floor.value else firstMediaTs to firstMediaOffset
            val hi = if (ceil != null) ceil.key to ceil.value else lastMediaTs to lastMediaOffset
            lo to hi
        }

        fun nearestCachedKeyframeAtOrBefore(targetTs: Long): Pair<Long, Long>? = synchronized(lock) {
            val entry = keyframes.floorEntry(targetTs) ?: return null
            entry.key to entry.value
        }
    }

    private data class TagHeader(
        val offset: Long,
        val type: Int,
        val dataSize: Int,
        val timestamp: Long,
    ) {
        val nextOffset: Long get() = offset + TAG_HEADER_BYTES + dataSize.toLong() + PREV_TAG_SIZE_BYTES
        val prevTagSize: Long get() = (TAG_HEADER_BYTES + dataSize).toLong()
        val isMedia: Boolean get() = type == Flv.TAG_AUDIO || type == Flv.TAG_VIDEO
    }

    private val cacheLock = Any()
    private val indexCache = object : LinkedHashMap<String, FileIndexState>(MAX_CACHED_FILES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FileIndexState>?): Boolean =
            size > MAX_CACHED_FILES
    }

    internal fun clearCacheForTest() {
        synchronized(cacheLock) {
            indexCache.clear()
        }
    }

    fun locate(
        file: File,
        startMillis: Long,
        requireVideoKeyframe: Boolean = true,
        minThresholdMillis: Long = FAST_SEEK_THRESHOLD_MS,
    ): FlvSeekPlan? {
        if (startMillis < minThresholdMillis) return null
        if (!isFlvCandidateName(file.name) || !file.isFile) return null
        val fileLen = file.length()
        if (fileLen < 64L) return null

        val state = getOrInspect(file, fileLen) ?: return null
        if (!state.usable || state.fileLength != fileLen) return null
        val needVideoKf = requireVideoKeyframe && state.hasVideo
        if (needVideoKf && state.initialVideoConfig == null) return null

        val targetTs = state.firstMediaTs + startMillis
        if (targetTs >= state.lastMediaTs) return null

        return try {
            RandomAccessFile(file, "r").use { raf ->
                locateWithRaf(raf, file, state, targetTs, needVideoKf)
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "FLV 二分快速定位失败，回退常规模式：${file.name} (${e.message})")
            null
        }
    }

    fun startFeeder(
        plan: FlvSeekPlan,
        targetOutput: OutputStream,
        singleFrameOnly: Boolean = false,
        threadName: String = "liverec-flv-feed",
    ): FlvFeedSession {
        val fisRef = java.util.concurrent.atomic.AtomicReference<FileInputStream?>(null)
        val stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val session = FlvFeedSession(
            targetOutput = targetOutput,
            closeInput = { runCatching { fisRef.get()?.close() } },
            onStopRequested = { stopFlag.set(true) },
        )

        val worker = Thread({
            var fis: FileInputStream? = null
            try {
                val input = FileInputStream(plan.file)
                fis = input
                fisRef.set(input)
                if (stopFlag.get()) return@Thread
                input.channel.position(plan.keyframeOffset)

                val bufferedIn = BufferedInputStream(input, FEED_BUFFER_BYTES)
                val bufferedOut = BufferedOutputStream(targetOutput, FEED_BUFFER_BYTES)

                // 写入保留音视频流标记的 13 字节 FLV 文件头
                val flvHeader = byteArrayOf(
                    0x46, 0x4C, 0x56, 0x01, plan.headerFlags,
                    0x00, 0x00, 0x00, 0x09,
                    0x00, 0x00, 0x00, 0x00,
                )
                bufferedOut.write(flvHeader)

                plan.videoConfigTag?.let { Flv.writeTag(bufferedOut, it, 0L) }
                plan.audioConfigTag?.let { Flv.writeTag(bufferedOut, it, 0L) }
                if (singleFrameOnly) {
                    bufferedOut.flush()
                }

                val tagHeader = ByteArray(TAG_HEADER_BYTES)
                val trailer = ByteArray(PREV_TAG_SIZE_BYTES)
                var bodyBuf = ByteArray(64 * 1024)
                var writtenTags = 0
                var sawFirstVideo = false

                while (!stopFlag.get() && !session.isClosed) {
                    if (!readExact(bufferedIn, tagHeader, 0, TAG_HEADER_BYTES)) break
                    val type = tagHeader[0].toInt() and 0xFF
                    val dataSize = readUInt24(tagHeader, 1)
                    if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) break
                    if (tagHeader[8].toInt() != 0 || tagHeader[9].toInt() != 0 || tagHeader[10].toInt() != 0) break

                    if (dataSize > bodyBuf.size) {
                        bodyBuf = ByteArray(dataSize)
                    }
                    if (!readExact(bufferedIn, bodyBuf, 0, dataSize)) break
                    if (!readExact(bufferedIn, trailer, 0, PREV_TAG_SIZE_BYTES)) break

                    if (type == Flv.TAG_SCRIPT) continue
                    if (type != Flv.TAG_VIDEO && type != Flv.TAG_AUDIO) continue
                    if (type == Flv.TAG_VIDEO && isVideoSequenceEndBytes(bodyBuf, dataSize)) continue

                    val origTs = readFlvTimestamp(tagHeader, 4)
                    val rebasedTs = (origTs - plan.rebaseTimestampMs).coerceAtLeast(0L)
                    writeFlvTimestamp(tagHeader, 4, rebasedTs)

                    bufferedOut.write(tagHeader, 0, TAG_HEADER_BYTES)
                    bufferedOut.write(bodyBuf, 0, dataSize)
                    bufferedOut.write(trailer, 0, PREV_TAG_SIZE_BYTES)
                    writtenTags++

                    if (type == Flv.TAG_VIDEO && !sawFirstVideo && !isVideoConfigBytes(bodyBuf, dataSize)) {
                        sawFirstVideo = true
                        if (singleFrameOnly) {
                            bufferedOut.flush()
                        }
                    }
                    if (writtenTags == EARLY_FLUSH_TAGS || (singleFrameOnly && writtenTags <= 16 && type == Flv.TAG_VIDEO)) {
                        bufferedOut.flush()
                    }
                }
                if (!stopFlag.get() && !session.isClosed) {
                    bufferedOut.flush()
                }
            } catch (_: IOException) {
                // FFmpeg 提前退出（如 -frames:v 1 或 stop）导致管道关闭属正常行为
            } catch (e: Exception) {
                if (!stopFlag.get() && !session.isClosed) {
                    AppLog.w(TAG, "FLV 虚拟喂流异常：${plan.file.name} (${e.message})")
                }
            } finally {
                fisRef.set(null)
                runCatching { fis?.close() }
                runCatching { targetOutput.close() }
            }
        }, threadName).apply {
            isDaemon = true
            start()
        }
        session.attachThread(worker)
        return session
    }

    private fun isFlvCandidateName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".flv") || lower.endsWith(".flv.part")
    }

    private fun getOrInspect(file: File, fileLen: Long): FileIndexState? {
        val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val key = "$canonical:$fileLen:${file.lastModified()}"
        synchronized(cacheLock) {
            indexCache[key]?.let { return it }
        }
        val inspected = runCatching { inspectHeader(file, fileLen) }.getOrNull() ?: FileIndexState(
            usable = false,
            fileLength = fileLen,
            headerFlags = 0,
            hasVideo = false,
            firstMediaOffset = -1L,
            firstMediaTs = -1L,
            lastMediaOffset = -1L,
            lastMediaTs = -1L,
            initialVideoConfig = null,
            initialAudioConfig = null,
        )
        synchronized(cacheLock) {
            indexCache[key] = inspected
        }
        return inspected
    }

    private fun inspectHeader(file: File, fileLen: Long): FileIndexState? {
        RandomAccessFile(file, "r").use { raf ->
            val fileHeader = ByteArray(FLV_HEADER_BYTES.toInt())
            raf.readFully(fileHeader)
            if (fileHeader[0] != 'F'.code.toByte() ||
                fileHeader[1] != 'L'.code.toByte() ||
                fileHeader[2] != 'V'.code.toByte() ||
                fileHeader[3] != 0x01.toByte()
            ) {
                return null
            }
            val dataOffset = readUInt32(fileHeader, 5)
            if (dataOffset != 9L) return null
            val headerFlags = fileHeader[4]
            val headerHasVideo = (headerFlags.toInt() and 0x01) != 0

            val tagHeader = ByteArray(TAG_HEADER_BYTES)
            val prefix = ByteArray(5)
            var hasKeyframesMeta = false
            var initialVideoConfig: FlvTag? = null
            var initialAudioConfig: FlvTag? = null
            var firstMediaOffset = -1L
            var firstMediaTs = -1L
            var sawVideo = false
            var pos = FLV_HEADER_BYTES
            var scanned = 0
            val seedKeyframes = ArrayList<Pair<Long, Long>>(4)

            while (scanned < MAX_HEAD_SCAN_TAGS && pos + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES <= fileLen) {
                raf.seek(pos)
                raf.readFully(tagHeader)
                val type = tagHeader[0].toInt() and 0xFF
                val dataSize = readUInt24(tagHeader, 1)
                if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) break
                if (tagHeader[8].toInt() != 0 || tagHeader[9].toInt() != 0 || tagHeader[10].toInt() != 0) break
                val nextPos = pos + TAG_HEADER_BYTES + dataSize.toLong() + PREV_TAG_SIZE_BYTES
                if (nextPos > fileLen) break
                val ts = readFlvTimestamp(tagHeader, 4)

                when (type) {
                    Flv.TAG_SCRIPT -> {
                        if (dataSize <= 4 * 1024 * 1024) {
                            val scriptBody = ByteArray(dataSize)
                            raf.readFully(scriptBody)
                            if (hasAmf0KeyframesTable(scriptBody)) {
                                hasKeyframesMeta = true
                            }
                        }
                    }
                    Flv.TAG_VIDEO -> {
                        sawVideo = true
                        val pLen = minOf(dataSize, prefix.size)
                        raf.readFully(prefix, 0, pLen)
                        val probe = FlvTag(type, ts, prefix.copyOf(pLen))
                        if (probe.isVideoConfig) {
                            if (initialVideoConfig == null) {
                                val cfg = ByteArray(dataSize)
                                System.arraycopy(prefix, 0, cfg, 0, pLen)
                                if (dataSize > pLen) raf.readFully(cfg, pLen, dataSize - pLen)
                                initialVideoConfig = FlvTag(type, 0L, cfg)
                            }
                        } else if (!probe.isVideoSequenceEnd) {
                            if (firstMediaOffset < 0L) {
                                firstMediaOffset = pos
                                firstMediaTs = ts
                            }
                            if (probe.isKeyframe) {
                                seedKeyframes += ts to pos
                            }
                        }
                    }
                    Flv.TAG_AUDIO -> {
                        val pLen = minOf(dataSize, prefix.size)
                        raf.readFully(prefix, 0, pLen)
                        val probe = FlvTag(type, ts, prefix.copyOf(pLen))
                        if (probe.isAudioConfig) {
                            if (initialAudioConfig == null) {
                                val cfg = ByteArray(dataSize)
                                System.arraycopy(prefix, 0, cfg, 0, pLen)
                                if (dataSize > pLen) raf.readFully(cfg, pLen, dataSize - pLen)
                                initialAudioConfig = FlvTag(type, 0L, cfg)
                            }
                        } else if (firstMediaOffset < 0L) {
                            firstMediaOffset = pos
                            firstMediaTs = ts
                        }
                    }
                }
                pos = nextPos
                scanned++
            }

            if (hasKeyframesMeta) {
                return FileIndexState(
                    usable = false,
                    fileLength = fileLen,
                    headerFlags = headerFlags,
                    hasVideo = headerHasVideo || sawVideo,
                    firstMediaOffset = -1L,
                    firstMediaTs = -1L,
                    lastMediaOffset = -1L,
                    lastMediaTs = -1L,
                    initialVideoConfig = initialVideoConfig,
                    initialAudioConfig = initialAudioConfig,
                )
            }

            // 从文件尾沿 PreviousTagSize 逆向读最后一条有效媒体 tag 的位置与时间戳
            var tailPos = fileLen
            var lastMediaOffset = -1L
            var lastMediaTs = -1L
            val sizeBuf = ByteArray(PREV_TAG_SIZE_BYTES)
            var tailScanned = 0
            while (tailScanned < MAX_TAIL_SCAN_TAGS && tailPos >= FLV_HEADER_BYTES + PREV_TAG_SIZE_BYTES) {
                raf.seek(tailPos - PREV_TAG_SIZE_BYTES)
                raf.readFully(sizeBuf)
                val prevSize = readUInt32(sizeBuf, 0)
                if (prevSize < 12L || prevSize > MAX_TAG_BYTES.toLong() + TAG_HEADER_BYTES) break
                val tagStart = tailPos - PREV_TAG_SIZE_BYTES - prevSize
                if (tagStart < FLV_HEADER_BYTES) break
                raf.seek(tagStart)
                raf.readFully(tagHeader)
                val type = tagHeader[0].toInt() and 0xFF
                val dataSize = readUInt24(tagHeader, 1)
                if (dataSize.toLong() + TAG_HEADER_BYTES != prevSize) break
                if (tagHeader[8].toInt() != 0 || tagHeader[9].toInt() != 0 || tagHeader[10].toInt() != 0) break
                val ts = readFlvTimestamp(tagHeader, 4)
                if (type == Flv.TAG_VIDEO || type == Flv.TAG_AUDIO) {
                    val pLen = minOf(dataSize, prefix.size)
                    raf.readFully(prefix, 0, pLen)
                    val probe = FlvTag(type, ts, prefix.copyOf(pLen))
                    if (!probe.isVideoConfig && !probe.isAudioConfig && !probe.isVideoSequenceEnd) {
                        if (lastMediaOffset < 0L || ts > lastMediaTs) {
                            lastMediaOffset = tagStart
                            lastMediaTs = ts
                        }
                        if (type == Flv.TAG_VIDEO && probe.isKeyframe) {
                            seedKeyframes += ts to tagStart
                        }
                        if (tailScanned >= 4 && lastMediaOffset >= 0L) break
                    }
                }
                tailPos = tagStart
                tailScanned++
            }

            val hasVideo = headerHasVideo || sawVideo
            val usable = firstMediaOffset >= FLV_HEADER_BYTES &&
                lastMediaOffset > firstMediaOffset &&
                lastMediaTs > firstMediaTs &&
                (!hasVideo || initialVideoConfig != null)

            return FileIndexState(
                usable = usable,
                fileLength = fileLen,
                headerFlags = headerFlags,
                hasVideo = hasVideo,
                firstMediaOffset = firstMediaOffset,
                firstMediaTs = firstMediaTs,
                lastMediaOffset = lastMediaOffset,
                lastMediaTs = lastMediaTs,
                initialVideoConfig = initialVideoConfig,
                initialAudioConfig = initialAudioConfig,
            ).also { state ->
                if (usable) {
                    for ((kfTs, kfOff) in seedKeyframes) {
                        state.recordKeyframe(kfTs, kfOff)
                        state.recordAnchor(kfTs, kfOff)
                    }
                }
            }
        }
    }

    private fun locateWithRaf(
        raf: RandomAccessFile,
        file: File,
        state: FileIndexState,
        targetTs: Long,
        requireVideoKf: Boolean,
    ): FlvSeekPlan? {
        val fileLen = state.fileLength
        var (loPair, hiPair) = state.bracket(targetTs)
        var loTs = loPair.first
        var loOff = loPair.second
        var hiTs = hiPair.first
        var hiOff = hiPair.second

        // 二分收敛到 <= 256KB 窗口
        var iterations = 0
        while (iterations < MAX_BINARY_ITERATIONS && hiOff - loOff > BINARY_STOP_BYTES) {
            iterations++
            val mid = loOff + (hiOff - loOff) / 2L
            val found = resyncTagAtOrAfter(raf, mid, fileLen) ?: break
            if (found.offset <= loOff || found.offset >= hiOff) break

            if (found.timestamp < loTs - MONOTONIC_TOLERANCE_MS || found.timestamp > hiTs + MONOTONIC_TOLERANCE_MS) {
                state.usable = false
                AppLog.w(
                    TAG,
                    "FLV 时间戳非单调（found=${found.timestamp}, range=[$loTs, $hiTs]），永久回退常规定位：${file.name}",
                )
                return null
            }

            state.recordAnchor(found.timestamp, found.offset)
            if (found.timestamp <= targetTs) {
                loTs = found.timestamp
                loOff = found.offset
            } else {
                hiTs = found.timestamp
                hiOff = found.offset
            }
        }

        // 先尝试缓存命中的关键帧（若它离目标更近，可直接跳过冗余前扫）
        val cachedKf = state.nearestCachedKeyframeAtOrBefore(targetTs)
        val refineStart = if (cachedKf != null && cachedKf.second > loOff && cachedKf.first <= targetTs) {
            cachedKf.second
        } else {
            loOff
        }

        var bestKfOffset = -1L
        var bestKfTs = -1L
        val tagHeader = ByteArray(TAG_HEADER_BYTES)
        val prefix = ByteArray(5)

        // 1. 从 refineStart 正向扫描到 targetTs，记录最后一个关键帧并确认是否真正到达目标时刻
        var cur = refineStart
        var bytesScanned = 0L
        var tagsScanned = 0
        var prevMediaTs = -1L
        var reachedTarget = loTs >= targetTs
        while (tagsScanned < MAX_FORWARD_REFINE_TAGS &&
            bytesScanned < MAX_FORWARD_REFINE_BYTES &&
            cur + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES <= fileLen
        ) {
            val tag = readValidatedTagHeader(raf, cur, fileLen, tagHeader) ?: break
            if (tag.isMedia) {
                val pLen = minOf(tag.dataSize, prefix.size)
                raf.seek(cur + TAG_HEADER_BYTES)
                raf.readFully(prefix, 0, pLen)
                val probe = FlvTag(tag.type, tag.timestamp, prefix.copyOf(pLen))
                if (probe.isVideoConfig || probe.isAudioConfig) {
                    if (isConfigMismatch(raf, cur + TAG_HEADER_BYTES, tag.dataSize, prefix, pLen, probe.isVideoConfig, state)) {
                        state.usable = false
                        AppLog.w(TAG, "FLV 段内存在序列头变化，安全回退常规模式：${file.name}")
                        return null
                    }
                } else if (!probe.isVideoSequenceEnd) {
                    if (prevMediaTs >= 0L && abs(tag.timestamp - prevMediaTs) > MAX_DISCONTINUITY_JUMP_MS) {
                        state.usable = false
                        AppLog.w(
                            TAG,
                            "FLV 前扫发现时间戳跳变（$prevMediaTs -> ${tag.timestamp}），永久回退常规模式：${file.name}",
                        )
                        return null
                    }
                    prevMediaTs = tag.timestamp
                    if (tag.timestamp >= targetTs) {
                        reachedTarget = true
                    }
                    if (tag.timestamp > targetTs && bestKfOffset >= 0L) break
                    val isCandidate = if (requireVideoKf) {
                        tag.type == Flv.TAG_VIDEO && probe.isKeyframe
                    } else {
                        true
                    }
                    if (tag.type == Flv.TAG_VIDEO && probe.isKeyframe) {
                        state.recordKeyframe(tag.timestamp, cur)
                        state.recordAnchor(tag.timestamp, cur)
                    }
                    if (isCandidate && tag.timestamp <= targetTs) {
                        bestKfOffset = cur
                        bestKfTs = tag.timestamp
                    }
                    if (tag.timestamp > targetTs) break
                }
            }
            val step = tag.nextOffset - cur
            if (step <= 0L) break
            bytesScanned += step
            cur = tag.nextOffset
            tagsScanned++
        }

        if (!reachedTarget) {
            return null
        }

        // 2. 若正向未找到（如 loOff 已落在 GOP 中部），沿 PreviousTagSize 逆向回溯最近关键帧
        if (bestKfOffset < 0L) {
            var backPos = refineStart
            var backBytes = 0L
            var backTags = 0
            val sizeBuf = ByteArray(PREV_TAG_SIZE_BYTES)
            while (backTags < MAX_BACKWARD_REFINE_TAGS &&
                backBytes < MAX_BACKWARD_REFINE_BYTES &&
                backPos >= FLV_HEADER_BYTES + PREV_TAG_SIZE_BYTES
            ) {
                raf.seek(backPos - PREV_TAG_SIZE_BYTES)
                raf.readFully(sizeBuf)
                val prevSize = readUInt32(sizeBuf, 0)
                if (prevSize < 12L || prevSize > MAX_TAG_BYTES.toLong() + TAG_HEADER_BYTES) break
                val tagStart = backPos - PREV_TAG_SIZE_BYTES - prevSize
                if (tagStart < FLV_HEADER_BYTES) break
                val tag = readValidatedTagHeader(raf, tagStart, fileLen, tagHeader) ?: break
                if (tag.prevTagSize != prevSize) break
                if (tag.isMedia) {
                    val pLen = minOf(tag.dataSize, prefix.size)
                    raf.seek(tagStart + TAG_HEADER_BYTES)
                    raf.readFully(prefix, 0, pLen)
                    val probe = FlvTag(tag.type, tag.timestamp, prefix.copyOf(pLen))
                    val isConfigOrEnd = probe.isVideoConfig || probe.isAudioConfig || probe.isVideoSequenceEnd
                    if (!isConfigOrEnd) {
                        val isVideoKf = tag.type == Flv.TAG_VIDEO && probe.isKeyframe
                        if (isVideoKf) {
                            state.recordKeyframe(tag.timestamp, tagStart)
                            state.recordAnchor(tag.timestamp, tagStart)
                        }
                        val match = if (requireVideoKf) isVideoKf else true
                        if (match && tag.timestamp <= targetTs) {
                            bestKfOffset = tagStart
                            bestKfTs = tag.timestamp
                            break
                        }
                    }
                }
                backBytes += (backPos - tagStart)
                backPos = tagStart
                backTags++
            }
        }

        if (bestKfOffset < FLV_HEADER_BYTES || bestKfTs < 0L) return null

        // 3. 向前窥视最多 4 条 tag，捡取紧贴该关键帧前可能更新过的音视频序列头；若发现未见过的序列头变更则安全回退
        var videoCfg = state.initialVideoConfig
        var audioCfg = state.initialAudioConfig
        var sawLocalVideoCfg = false
        var sawLocalAudioCfg = false
        var peekBackPos = bestKfOffset
        val sizeBuf = ByteArray(PREV_TAG_SIZE_BYTES)
        repeat(4) {
            if (peekBackPos < FLV_HEADER_BYTES + PREV_TAG_SIZE_BYTES) return@repeat
            raf.seek(peekBackPos - PREV_TAG_SIZE_BYTES)
            raf.readFully(sizeBuf)
            val prevSize = readUInt32(sizeBuf, 0)
            if (prevSize < 12L || prevSize > MAX_TAG_BYTES.toLong() + TAG_HEADER_BYTES) return@repeat
            val tagStart = peekBackPos - PREV_TAG_SIZE_BYTES - prevSize
            if (tagStart < FLV_HEADER_BYTES) return@repeat
            val tag = readValidatedTagHeader(raf, tagStart, fileLen, tagHeader) ?: return@repeat
            if (tag.prevTagSize != prevSize) return@repeat
            if (tag.isMedia) {
                val pLen = minOf(tag.dataSize, prefix.size)
                raf.seek(tagStart + TAG_HEADER_BYTES)
                raf.readFully(prefix, 0, pLen)
                val probe = FlvTag(tag.type, tag.timestamp, prefix.copyOf(pLen))
                if (probe.isVideoConfig && !sawLocalVideoCfg) {
                    val cfg = ByteArray(tag.dataSize)
                    System.arraycopy(prefix, 0, cfg, 0, pLen)
                    if (tag.dataSize > pLen) raf.readFully(cfg, pLen, tag.dataSize - pLen)
                    if (state.initialVideoConfig != null && !state.initialVideoConfig.data.contentEquals(cfg)) {
                        state.usable = false
                        AppLog.w(TAG, "FLV 关键帧前存在视频序列头变化，安全回退常规模式：${file.name}")
                        return null
                    }
                    videoCfg = FlvTag(tag.type, 0L, cfg)
                    sawLocalVideoCfg = true
                } else if (probe.isAudioConfig && !sawLocalAudioCfg) {
                    val cfg = ByteArray(tag.dataSize)
                    System.arraycopy(prefix, 0, cfg, 0, pLen)
                    if (tag.dataSize > pLen) raf.readFully(cfg, pLen, tag.dataSize - pLen)
                    if (state.initialAudioConfig != null && !state.initialAudioConfig.data.contentEquals(cfg)) {
                        state.usable = false
                        AppLog.w(TAG, "FLV 关键帧前存在音频序列头变化，安全回退常规模式：${file.name}")
                        return null
                    }
                    audioCfg = FlvTag(tag.type, 0L, cfg)
                    sawLocalAudioCfg = true
                }
            }
            peekBackPos = tagStart
        }

        // 4. 向后窥视最多 8 条 tag，跳过配置头，若紧随音频帧略早于视频关键帧（500ms 内），以较早者作为归零基准
        var rebaseTs = bestKfTs
        var peekFwd = bestKfOffset
        repeat(8) {
            if (peekFwd + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES > fileLen) return@repeat
            val tag = readValidatedTagHeader(raf, peekFwd, fileLen, tagHeader) ?: return@repeat
            if (tag.type == Flv.TAG_AUDIO &&
                tag.timestamp in (bestKfTs - AUDIO_LOOKAHEAD_WINDOW_MS)..bestKfTs &&
                tag.timestamp < rebaseTs
            ) {
                val pLen = minOf(tag.dataSize, prefix.size)
                raf.seek(peekFwd + TAG_HEADER_BYTES)
                raf.readFully(prefix, 0, pLen)
                val probe = FlvTag(tag.type, tag.timestamp, prefix.copyOf(pLen))
                if (!probe.isAudioConfig) {
                    rebaseTs = tag.timestamp
                }
            }
            peekFwd = tag.nextOffset
        }

        val deltaMillis = (targetTs - rebaseTs).coerceAtLeast(0L)
        if (deltaMillis > MAX_ALLOWED_DELTA_MS) {
            return null
        }
        return FlvSeekPlan(
            file = file,
            headerFlags = state.headerFlags,
            keyframeOffset = bestKfOffset,
            rebaseTimestampMs = rebaseTs,
            deltaMillis = deltaMillis,
            videoConfigTag = videoCfg,
            audioConfigTag = audioCfg,
        )
    }

    /**
     * 从任意字节偏移 [startOffset] 起重新同步到一条经过连续校验链（4 条连续 tag 或精准触达 EOF）的媒体 tag。
     */
    private fun resyncTagAtOrAfter(
        raf: RandomAccessFile,
        startOffset: Long,
        fileLen: Long,
    ): TagHeader? {
        val safeStart = startOffset.coerceAtLeast(FLV_HEADER_BYTES)
        if (safeStart + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES > fileLen) return null

        val hopHeader = ByteArray(TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES)
        var scannedEnd = safeStart

        for (winSize in RESYNC_WINDOWS) {
            if (safeStart >= fileLen) break
            val readLen = minOf(winSize.toLong(), fileLen - safeStart).toInt()
            if (readLen <= TAG_HEADER_BYTES) break
            val buf = ByteArray(readLen)
            raf.seek(safeStart)
            raf.readFully(buf)

            val scanFrom = (scannedEnd - safeStart).toInt().coerceAtLeast(0)
            val limit = readLen - TAG_HEADER_BYTES
            var pos = scanFrom
            while (pos <= limit) {
                val type = buf[pos].toInt() and 0xFF
                if (type == Flv.TAG_AUDIO || type == Flv.TAG_VIDEO || type == Flv.TAG_SCRIPT) {
                    if (buf[pos + 8].toInt() == 0 && buf[pos + 9].toInt() == 0 && buf[pos + 10].toInt() == 0) {
                        val dataSize = readUInt24(buf, pos + 1)
                        val absOff = safeStart + pos.toLong()
                        val nextOff = absOff + TAG_HEADER_BYTES + dataSize.toLong() + PREV_TAG_SIZE_BYTES
                        if (dataSize in 1..MAX_TAG_BYTES && nextOff <= fileLen) {
                            // 优先在内存缓冲内校验首条 PreviousTagSize，过滤 99.9% 的假候选
                            val prevSizeOffsetInBuf = pos + TAG_HEADER_BYTES + dataSize
                            val quickMatch = if (prevSizeOffsetInBuf + PREV_TAG_SIZE_BYTES <= readLen) {
                                readUInt32(buf, prevSizeOffsetInBuf) == (TAG_HEADER_BYTES + dataSize).toLong()
                            } else {
                                true
                            }
                            if (quickMatch) {
                                val firstMedia = verifyTagChain(
                                    raf = raf,
                                    buf = buf,
                                    bufStartOff = safeStart,
                                    bufLen = readLen,
                                    candidateOffset = absOff,
                                    fileLen = fileLen,
                                    scratch = hopHeader,
                                )
                                if (firstMedia != null) return firstMedia
                            }
                        }
                    }
                }
                pos++
            }
            scannedEnd = safeStart + readLen.toLong() - TAG_HEADER_BYTES
            if (safeStart + readLen.toLong() >= fileLen) break
        }
        return null
    }

    private fun isConfigMismatch(
        raf: RandomAccessFile,
        bodyOffset: Long,
        dataSize: Int,
        prefix: ByteArray,
        prefixLen: Int,
        isVideoCfg: Boolean,
        state: FileIndexState,
    ): Boolean {
        val expected = if (isVideoCfg) state.initialVideoConfig else state.initialAudioConfig
        expected ?: return false
        if (dataSize != expected.data.size) return true
        val cfg = ByteArray(dataSize)
        System.arraycopy(prefix, 0, cfg, 0, prefixLen)
        if (dataSize > prefixLen) {
            raf.seek(bodyOffset + prefixLen)
            raf.readFully(cfg, prefixLen, dataSize - prefixLen)
        }
        return !expected.data.contentEquals(cfg)
    }

    /**
     * 校验从 [candidateOffset] 开始的连续 tag 链；跳过配置头与序列结束标记后返回链上首个真实媒体 tag。
     */
    private fun verifyTagChain(
        raf: RandomAccessFile,
        buf: ByteArray,
        bufStartOff: Long,
        bufLen: Int,
        candidateOffset: Long,
        fileLen: Long,
        scratch: ByteArray,
    ): TagHeader? {
        var cur = candidateOffset
        var verified = 0
        var prevMediaTs = -1L
        var firstMedia: TagHeader? = null
        val prefix = ByteArray(5)

        while (verified < REQUIRED_CHAIN_TAGS) {
            if (cur + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES > fileLen) break
            val header = readTagHeaderCached(raf, buf, bufStartOff, bufLen, cur, fileLen, scratch) ?: return null
            val prevTagSize = readPrevTagSizeCached(raf, buf, bufStartOff, bufLen, cur + TAG_HEADER_BYTES + header.dataSize, scratch)
                ?: return null
            if (prevTagSize != header.prevTagSize) return null

            if (header.isMedia) {
                val pLen = minOf(header.dataSize, prefix.size)
                val bodyOff = cur + TAG_HEADER_BYTES
                if (bodyOff >= bufStartOff && bodyOff + pLen <= bufStartOff + bufLen) {
                    System.arraycopy(buf, (bodyOff - bufStartOff).toInt(), prefix, 0, pLen)
                } else {
                    raf.seek(bodyOff)
                    raf.readFully(prefix, 0, pLen)
                }
                val probe = FlvTag(header.type, header.timestamp, prefix.copyOf(pLen))
                val isConfigOrEnd = probe.isVideoConfig || probe.isAudioConfig || probe.isVideoSequenceEnd
                if (!isConfigOrEnd) {
                    if (prevMediaTs >= 0L && abs(header.timestamp - prevMediaTs) > MAX_ADJACENT_TS_JUMP_MS) {
                        return null
                    }
                    prevMediaTs = header.timestamp
                    if (firstMedia == null) firstMedia = header
                }
            }
            verified++
            cur = header.nextOffset
            if (cur == fileLen && verified >= MIN_EOF_CHAIN_TAGS) {
                return firstMedia
            }
        }
        return if (verified >= REQUIRED_CHAIN_TAGS) firstMedia else null
    }

    private fun readTagHeaderCached(
        raf: RandomAccessFile,
        buf: ByteArray,
        bufStartOff: Long,
        bufLen: Int,
        offset: Long,
        fileLen: Long,
        scratch: ByteArray,
    ): TagHeader? {
        if (offset < FLV_HEADER_BYTES || offset + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES > fileLen) return null
        val type: Int
        val dataSize: Int
        val ts: Long
        if (offset >= bufStartOff && offset + TAG_HEADER_BYTES <= bufStartOff + bufLen) {
            val i = (offset - bufStartOff).toInt()
            type = buf[i].toInt() and 0xFF
            if (buf[i + 8].toInt() != 0 || buf[i + 9].toInt() != 0 || buf[i + 10].toInt() != 0) return null
            dataSize = readUInt24(buf, i + 1)
            ts = readFlvTimestamp(buf, i + 4)
        } else {
            raf.seek(offset)
            raf.readFully(scratch, 0, TAG_HEADER_BYTES)
            type = scratch[0].toInt() and 0xFF
            if (scratch[8].toInt() != 0 || scratch[9].toInt() != 0 || scratch[10].toInt() != 0) return null
            dataSize = readUInt24(scratch, 1)
            ts = readFlvTimestamp(scratch, 4)
        }
        if (type != Flv.TAG_AUDIO && type != Flv.TAG_VIDEO && type != Flv.TAG_SCRIPT) return null
        if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) return null
        if (offset + TAG_HEADER_BYTES + dataSize.toLong() + PREV_TAG_SIZE_BYTES > fileLen) return null
        return TagHeader(offset, type, dataSize, ts)
    }

    private fun readPrevTagSizeCached(
        raf: RandomAccessFile,
        buf: ByteArray,
        bufStartOff: Long,
        bufLen: Int,
        offset: Long,
        scratch: ByteArray,
    ): Long? {
        return if (offset >= bufStartOff && offset + PREV_TAG_SIZE_BYTES <= bufStartOff + bufLen) {
            readUInt32(buf, (offset - bufStartOff).toInt())
        } else {
            raf.seek(offset)
            raf.readFully(scratch, 0, PREV_TAG_SIZE_BYTES)
            readUInt32(scratch, 0)
        }
    }

    private fun readValidatedTagHeader(
        raf: RandomAccessFile,
        offset: Long,
        fileLen: Long,
        buf: ByteArray,
    ): TagHeader? {
        if (offset < FLV_HEADER_BYTES || offset + TAG_HEADER_BYTES + PREV_TAG_SIZE_BYTES > fileLen) return null
        raf.seek(offset)
        raf.readFully(buf, 0, TAG_HEADER_BYTES)
        val type = buf[0].toInt() and 0xFF
        if (type != Flv.TAG_AUDIO && type != Flv.TAG_VIDEO && type != Flv.TAG_SCRIPT) return null
        if (buf[8].toInt() != 0 || buf[9].toInt() != 0 || buf[10].toInt() != 0) return null
        val dataSize = readUInt24(buf, 1)
        if (dataSize <= 0 || dataSize > MAX_TAG_BYTES) return null
        if (offset + TAG_HEADER_BYTES + dataSize.toLong() + PREV_TAG_SIZE_BYTES > fileLen) return null
        val ts = readFlvTimestamp(buf, 4)
        return TagHeader(offset, type, dataSize, ts)
    }

    /** 检查 AMF0 `onMetaData` 中是否包含有效 `keyframes`（`times` + `filepositions` 均 >= 2 项）。 */
    internal fun hasAmf0KeyframesTable(raw: ByteArray): Boolean {
        if (raw.size < 16 || raw[0].toInt() != 0x02) return false
        val headerLen = readUInt16(raw, 1)
        if (headerLen != 10 || 3 + headerLen >= raw.size) return false
        val scriptName = String(raw, 3, headerLen, Charsets.UTF_8)
        if (scriptName != "onMetaData") return false

        var pos = 3 + headerLen
        val containerMarker = raw[pos].toInt() and 0xFF
        pos = when (containerMarker) {
            0x08 -> pos + 5
            0x03 -> pos + 1
            else -> return false
        }
        if (pos > raw.size) return false

        while (pos + 2 <= raw.size) {
            val nameLen = readUInt16(raw, pos)
            if (nameLen == 0) break
            pos += 2
            if (pos + nameLen >= raw.size) break
            val name = String(raw, pos, nameLen, Charsets.UTF_8)
            pos += nameLen
            val valueType = raw[pos++].toInt() and 0xFF
            if (name == "keyframes" && (valueType == 0x03 || valueType == 0x08)) {
                val objStart = if (valueType == 0x08) {
                    if (pos + 4 > raw.size) return false
                    pos + 4
                } else {
                    pos
                }
                return hasTimesAndPositionsArrays(raw, objStart)
            }
            val next = skipAmf0Value(raw, valueType, pos, depth = 0)
            if (next < 0 || next > raw.size) break
            pos = next
        }
        return false
    }

    private fun hasTimesAndPositionsArrays(raw: ByteArray, start: Int): Boolean {
        var pos = start
        var timesCount = 0L
        var positionsCount = 0L
        while (pos + 2 <= raw.size) {
            val nameLen = readUInt16(raw, pos)
            if (nameLen == 0) break
            pos += 2
            if (pos + nameLen >= raw.size) break
            val name = String(raw, pos, nameLen, Charsets.UTF_8)
            pos += nameLen
            val valueType = raw[pos++].toInt() and 0xFF
            if (valueType == 0x0A && pos + 4 <= raw.size) {
                val count = readUInt32(raw, pos)
                if (name == "times") timesCount = count
                if (name == "filepositions") positionsCount = count
                if (timesCount >= 2L && positionsCount >= 2L) return true
            }
            val next = skipAmf0Value(raw, valueType, pos, depth = 1)
            if (next < 0 || next > raw.size) break
            pos = next
        }
        return timesCount >= 2L && positionsCount >= 2L
    }

    private fun skipAmf0Value(bytes: ByteArray, type: Int, start: Int, depth: Int): Int {
        if (depth > 8 || start > bytes.size) return -1
        return when (type) {
            0x00 -> if (start + 8 <= bytes.size) start + 8 else -1
            0x01 -> if (start + 1 <= bytes.size) start + 1 else -1
            0x02 -> {
                if (start + 2 > bytes.size) return -1
                val len = readUInt16(bytes, start)
                val end = start + 2 + len
                if (end <= bytes.size) end else -1
            }
            0x03 -> skipAmf0Pairs(bytes, start, depth + 1)
            0x05, 0x06, 0x0D -> start
            0x07 -> if (start + 2 <= bytes.size) start + 2 else -1
            0x08 -> {
                if (start + 4 > bytes.size) return -1
                skipAmf0Pairs(bytes, start + 4, depth + 1)
            }
            0x0A -> {
                if (start + 4 > bytes.size) return -1
                val count = readUInt32(bytes, start)
                if (count > 200_000L) return -1
                var pos = start + 4
                repeat(count.toInt()) {
                    if (pos >= bytes.size) return -1
                    val elemType = bytes[pos++].toInt() and 0xFF
                    pos = skipAmf0Value(bytes, elemType, pos, depth + 1)
                    if (pos < 0) return -1
                }
                pos
            }
            0x0B -> if (start + 10 <= bytes.size) start + 10 else -1
            0x0C -> {
                if (start + 4 > bytes.size) return -1
                val len = readUInt32(bytes, start)
                if (len > bytes.size - (start + 4)) -1 else start + 4 + len.toInt()
            }
            else -> -1
        }
    }

    private fun skipAmf0Pairs(bytes: ByteArray, start: Int, depth: Int): Int {
        var pos = start
        while (pos + 2 <= bytes.size) {
            val nameLen = readUInt16(bytes, pos)
            if (nameLen == 0) {
                return if (pos + 3 <= bytes.size && bytes[pos + 2].toInt() == 0x09) pos + 3 else -1
            }
            pos += 2 + nameLen
            if (pos >= bytes.size) return -1
            val vType = bytes[pos++].toInt() and 0xFF
            pos = skipAmf0Value(bytes, vType, pos, depth)
            if (pos < 0) return -1
        }
        return -1
    }

    private fun isVideoConfigBytes(buf: ByteArray, dataSize: Int): Boolean {
        if (dataSize < 1) return false
        val b0 = buf[0].toInt() and 0xFF
        return if ((b0 and 0x80) != 0) {
            val frameType = (b0 ushr 4) and 0x07
            frameType != 5 && (b0 and 0x0F) == 0 && dataSize >= 5
        } else {
            val codecId = b0 and 0x0F
            (codecId == 7 || codecId == 12) && dataSize >= 2 && buf[1].toInt() == 0
        }
    }

    private fun isVideoSequenceEndBytes(buf: ByteArray, dataSize: Int): Boolean {
        if (dataSize < 1) return false
        val b0 = buf[0].toInt() and 0xFF
        return if ((b0 and 0x80) != 0) {
            val frameType = (b0 ushr 4) and 0x07
            frameType != 5 && (b0 and 0x0F) == 2
        } else {
            val codecId = b0 and 0x0F
            (codecId == 7 || codecId == 12) && dataSize >= 2 && buf[1].toInt() == 2
        }
    }

    private fun readExact(input: java.io.InputStream, buf: ByteArray, offset: Int, len: Int): Boolean {
        var read = 0
        while (read < len) {
            val n = input.read(buf, offset + read, len - read)
            if (n <= 0) return false
            read += n
        }
        return true
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readUInt24(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            (bytes[offset + 2].toInt() and 0xFF)

    private fun readUInt32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    private fun readFlvTimestamp(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset + 3].toLong() and 0xFF) shl 24) or
            ((bytes[offset].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            (bytes[offset + 2].toLong() and 0xFF)

    private fun writeFlvTimestamp(bytes: ByteArray, offset: Int, ts: Long) {
        bytes[offset] = ((ts ushr 16) and 0xFF).toByte()
        bytes[offset + 1] = ((ts ushr 8) and 0xFF).toByte()
        bytes[offset + 2] = (ts and 0xFF).toByte()
        bytes[offset + 3] = ((ts ushr 24) and 0xFF).toByte()
    }
}
