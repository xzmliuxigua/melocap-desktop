package com.liverec.desktop.editing

import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** 默认波形采样桶时长（毫秒）：40ms = 每秒 25 根振幅柱，4 小时录播仅 ~360KB。 */
const val DEFAULT_WAVEFORM_BUCKET_MILLIS: Long = 40L

private const val WAVEFORM_SAMPLE_RATE_HZ = 8_000
private const val WAVEFORM_CACHE_MAGIC = 0x57465031 // "WFP1"
private const val WAVEFORM_EXTRACT_TIMEOUT_SEC = 120L

/** 单个音频文件的归一化振幅峰值序列（每个字节范围 `0..100`）。 */
class WaveformPeaks(
    val bucketMillis: Long,
    val peaks: ByteArray,
    val durationMillis: Long,
    internal val persistable: Boolean = true,
) {
    val isEmpty: Boolean get() = peaks.isEmpty()

    private class MipPyramid(
        val mip8: ByteArray,
        val mip64: ByteArray,
        val mip512: ByteArray,
    )

    @Volatile
    private var pyramid: MipPyramid? = null

    private fun ensurePyramid(): MipPyramid {
        pyramid?.let { return it }
        val m8 = downsampleMax(peaks, 8)
        val m64 = downsampleMax(m8, 8)
        val m512 = downsampleMax(m64, 8)
        val built = MipPyramid(m8, m64, m512)
        pyramid = built
        return built
    }

    /**
     * 查询 `[startIdx, endIdxInclusive]` 闭区间内最大振幅（0..100），返回值与逐字节扫描完全一致。
     * 利用 8× / 64× / 512× 三级峰值金字塔将 4 小时录播全览查询从 O(N) 降到 O(1)。
     */
    fun maxPeakInRange(startIdx: Int, endIdxInclusive: Int): Int {
        val n = peaks.size
        if (n == 0) return 0
        val lo = startIdx.coerceIn(0, n - 1)
        val hi = endIdxInclusive.coerceIn(lo, n - 1)
        val span = hi - lo + 1
        if (span <= 32) {
            var best = 0
            for (i in lo..hi) {
                val v = peaks[i].toInt() and 0xFF
                if (v > best) best = v
            }
            return best
        }
        val mip = ensurePyramid()
        var best = 0
        var cur = lo
        val endExclusive = hi + 1

        // 阶梯向上对齐：base -> 8 -> 64 -> 512 -> 64 -> 8 -> base，严格等价于全区间取 max
        while (cur < endExclusive && (cur and 7) != 0) {
            val v = peaks[cur++].toInt() and 0xFF
            if (v > best) best = v
        }
        while (cur + 8 <= endExclusive && (cur and 63) != 0) {
            val v = mip.mip8[cur ushr 3].toInt() and 0xFF
            if (v > best) best = v
            cur += 8
        }
        while (cur + 64 <= endExclusive && (cur and 511) != 0) {
            val v = mip.mip64[cur ushr 6].toInt() and 0xFF
            if (v > best) best = v
            cur += 64
        }
        while (cur + 512 <= endExclusive) {
            val v = mip.mip512[cur ushr 9].toInt() and 0xFF
            if (v > best) best = v
            cur += 512
        }
        while (cur + 64 <= endExclusive) {
            val v = mip.mip64[cur ushr 6].toInt() and 0xFF
            if (v > best) best = v
            cur += 64
        }
        while (cur + 8 <= endExclusive) {
            val v = mip.mip8[cur ushr 3].toInt() and 0xFF
            if (v > best) best = v
            cur += 8
        }
        while (cur < endExclusive) {
            val v = peaks[cur++].toInt() and 0xFF
            if (v > best) best = v
        }
        return best
    }

    companion object {
        val EMPTY = WaveformPeaks(DEFAULT_WAVEFORM_BUCKET_MILLIS, ByteArray(0), 0L, persistable = true)
        internal val FAILED_TRANSIENT = WaveformPeaks(DEFAULT_WAVEFORM_BUCKET_MILLIS, ByteArray(0), 0L, persistable = false)

        private fun downsampleMax(src: ByteArray, factor: Int): ByteArray {
            if (src.isEmpty()) return ByteArray(0)
            val outLen = (src.size + factor - 1) / factor
            val out = ByteArray(outLen)
            var outIdx = 0
            var i = 0
            while (i < src.size) {
                val limit = minOf(i + factor, src.size)
                var m = 0
                var j = i
                while (j < limit) {
                    val v = src[j++].toInt() and 0xFF
                    if (v > m) m = v
                }
                out[outIdx++] = m.toByte()
                i = limit
            }
            return out
        }
    }
}

/**
 * 流式解析 16-bit 小端单声道 PCM 音频流，按 [bucketMillis] 分桶输出归一化振幅百分比 (`0..100`)。
 *
 * 全程零整文件缓冲：即使 4 小时直播音频（~230MB PCM）也只驻留最终约 360KB 峰值数组。
 */
fun extractPcmPeaks(
    input: InputStream,
    sampleRateHz: Int = WAVEFORM_SAMPLE_RATE_HZ,
    bucketMillis: Long = DEFAULT_WAVEFORM_BUCKET_MILLIS,
): ByteArray {
    val safeRate = sampleRateHz.coerceAtLeast(100)
    val safeBucketMs = bucketMillis.coerceAtLeast(10L)
    val samplesPerBucket = ((safeRate.toLong() * safeBucketMs) / 1000L).toInt().coerceAtLeast(1)

    val peaks = ByteArrayBuilder()
    val readBuf = ByteArray(16_384)
    var carryByte: Int = -1
    var bucketMax = 0
    var bucketCount = 0

    while (true) {
        val read = input.read(readBuf)
        if (read <= 0) break
        var offset = 0
        if (carryByte >= 0) {
            val low = carryByte
            val high = readBuf[0].toInt()
            carryByte = -1
            offset = 1
            val sample = ((high shl 8) or (low and 0xFF)).toShort().toInt()
            val amp = abs(sample)
            if (amp > bucketMax) bucketMax = amp
            bucketCount++
            if (bucketCount >= samplesPerBucket) {
                peaks.add(((bucketMax * 100) / 32768).coerceIn(0, 100).toByte())
                bucketMax = 0
                bucketCount = 0
            }
        }
        while (offset + 1 < read) {
            val low = readBuf[offset].toInt() and 0xFF
            val high = readBuf[offset + 1].toInt()
            offset += 2
            val sample = ((high shl 8) or low).toShort().toInt()
            val amp = abs(sample)
            if (amp > bucketMax) bucketMax = amp
            bucketCount++
            if (bucketCount >= samplesPerBucket) {
                peaks.add(((bucketMax * 100) / 32768).coerceIn(0, 100).toByte())
                bucketMax = 0
                bucketCount = 0
            }
        }
        if (offset < read) {
            carryByte = readBuf[offset].toInt() and 0xFF
        }
    }
    if (bucketCount > 0) {
        peaks.add(((bucketMax * 100) / 32768).coerceIn(0, 100).toByte())
    }
    return peaks.toByteArray()
}

private class ByteArrayBuilder(initialCapacity: Int = 2048) {
    private var data = ByteArray(initialCapacity.coerceAtLeast(16))
    private var size = 0

    fun add(value: Byte) {
        if (size == data.size) {
            data = data.copyOf(data.size * 2)
        }
        data[size++] = value
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}

/** 将 [WaveformPeaks] 原子写入磁盘二进制缓存。 */
internal fun writeWaveformCacheFile(target: File, peaks: WaveformPeaks) {
    val parent = target.absoluteFile.parentFile?.apply { mkdirs() }
    val tmp = File.createTempFile(".wave.", ".wfp.tmp", parent)
    try {
        DataOutputStream(FileOutputStream(tmp).buffered()).use { out ->
            out.writeInt(WAVEFORM_CACHE_MAGIC)
            out.writeLong(peaks.bucketMillis)
            out.writeLong(peaks.durationMillis)
            out.writeInt(peaks.peaks.size)
            out.write(peaks.peaks)
        }
        AtomicFiles.promoteTemp(tmp, target, replaceExisting = true)
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}

/** 从磁盘缓存读取 [WaveformPeaks]，损坏或版本不符返回 `null`。 */
internal fun readWaveformCacheFile(file: File): WaveformPeaks? {
    if (!file.isFile || file.length() < 24L) return null
    return runCatching {
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            if (input.readInt() != WAVEFORM_CACHE_MAGIC) return null
            val bucketMs = input.readLong()
            val durationMs = input.readLong()
            val count = input.readInt()
            if (bucketMs <= 0L || count < 0 || count > 2_000_000) return null
            val buf = ByteArray(count)
            input.readFully(buf)
            WaveformPeaks(bucketMillis = bucketMs, peaks = buf, durationMillis = durationMs)
        }
    }.getOrNull()
}

/**
 * 将某个视频窗口 `[windowStartMs, windowEndMs)` 采样成 [barCount] 根 `[0f..1f]` 归一化波形柱，
 * 支持倒放镜像与音量比例缩放。
 */
fun sampleWaveformWindow(
    peaks: WaveformPeaks,
    windowStartMs: Long,
    windowEndMs: Long,
    barCount: Int,
    reversed: Boolean = false,
): FloatArray {
    if (peaks.isEmpty || barCount <= 0 || windowEndMs <= windowStartMs) {
        return FloatArray(0)
    }
    val bucketMs = peaks.bucketMillis.coerceAtLeast(1L).toDouble()
    val result = FloatArray(barCount)
    val spanMs = (windowEndMs - windowStartMs).toDouble()
    val maxIdx = peaks.peaks.size - 1
    for (i in 0 until barCount) {
        val barIdx = if (reversed) (barCount - 1 - i) else i
        val t0 = windowStartMs + spanMs * barIdx.toDouble() / barCount.toDouble()
        val t1 = windowStartMs + spanMs * (barIdx + 1).toDouble() / barCount.toDouble()
        val b0 = floor(t0 / bucketMs).toInt().coerceIn(0, maxIdx)
        val b1 = ceil(t1 / bucketMs).toInt().coerceIn(b0, maxIdx)
        val maxVal = peaks.maxPeakInRange(b0, b1)
        result[i] = (maxVal / 100f).coerceIn(0f, 1f)
    }
    return result
}

/** 从多个分段素材中拼接指定片段区间的采样柱（兼容多段录播拼接）。 */
fun sampleMaterialWaveformWindow(
    material: ClipMaterial,
    peaksByPath: Map<String, WaveformPeaks>,
    inMillis: Long,
    outMillis: Long,
    barCount: Int,
    reversed: Boolean = false,
): FloatArray {
    if (barCount <= 0 || outMillis <= inMillis || material.parts.isEmpty()) return FloatArray(0)
    val spanMs = (outMillis - inMillis).toDouble()
    val result = FloatArray(barCount)
    var hasAny = false
    for (i in 0 until barCount) {
        val srcIdx = if (reversed) (barCount - 1 - i) else i
        val t0 = inMillis + (spanMs * srcIdx.toDouble() / barCount.toDouble()).toLong()
        val t1 = inMillis + (spanMs * (srcIdx + 1).toDouble() / barCount.toDouble()).toLong().coerceAtLeast(
            (spanMs * srcIdx.toDouble() / barCount.toDouble()).toLong() + 1L,
        )
        var maxAmp = 0f
        for (part in material.parts) {
            val ovStart = maxOf(t0, part.startMillis)
            val ovEnd = minOf(t1, part.endMillis)
            if (ovEnd <= ovStart) continue
            val wp = peaksByPath[part.file.absolutePath] ?: continue
            if (wp.isEmpty) continue
            hasAny = true
            val localStart = part.mediaOffsetMillis + (ovStart - part.startMillis)
            val localEnd = part.mediaOffsetMillis + (ovEnd - part.startMillis)
            val b0 = floor(localStart.toDouble() / wp.bucketMillis.toDouble()).toInt().coerceIn(0, wp.peaks.size - 1)
            val b1 = ceil(localEnd.toDouble() / wp.bucketMillis.toDouble()).toInt().coerceIn(b0, wp.peaks.size - 1)
            val amp = wp.maxPeakInRange(b0, b1) / 100f
            if (amp > maxAmp) maxAmp = amp
        }
        result[i] = maxAmp.coerceIn(0f, 1f)
    }
    return if (hasAny) result else FloatArray(0)
}

/** 构造 FFmpeg 提取 8kHz 单声道 16-bit PCM 流的参数列表。 */
internal fun extractWaveformArgs(
    inputFile: File,
    ffmpegBin: String,
): List<String> = listOf(
    ffmpegBin,
    "-nostdin",
    "-v", "error",
    "-i", inputFile.absolutePath,
    "-vn",
    "-ac", "1",
    "-ar", WAVEFORM_SAMPLE_RATE_HZ.toString(),
    "-f", "s16le",
    "pipe:1",
)

/**
 * 全局共享音频波形缓存：
 * - 磁盘目录位于录制目录外的 `LiveRecEditing/.cache/waveforms/`；
 * - 内存 LRU 上限 64 个文件，避免长期驻留大对象；
 * - 全局并发 FFmpeg 抽取上限 2，按文件指纹去重。
 */
class AudioWaveformCache internal constructor(
    private val cacheDir: File = sharedWaveformCacheDir(),
    private val extractPeaks: suspend (File) -> WaveformPeaks = defaultExtractor,
    private val semaphore: Semaphore = extractSemaphore,
) {
    /** 仅查纯路径内存索引，零磁盘 I/O 与零 NTFS stat() 系统调用（同时刷新 LRU 热点序；指纹校验由 IO 线程 [peaksFor] 负责）。 */
    fun peek(video: File): WaveformPeaks? {
        val pathKey = pathKeyOf(video)
        return synchronized(memoryLru) {
            memKeyByPathKey[pathKey]?.let { mk -> memoryLru[mk] }
            byPath[pathKey]
        }
    }

    /** 读取或异步生成音频峰值（无音轨或失败时缓存空对象避免重复拉起 FFmpeg）。 */
    suspend fun peaksFor(video: File): WaveformPeaks = withContext(Dispatchers.IO) {
        if (!video.isFile) return@withContext WaveformPeaks.EMPTY
        val memKey = memoryKeyOf(video)
        val pathKey = pathKeyOf(video)
        synchronized(memoryLru) {
            memoryLru[memKey]?.also { byPath[pathKey] = it }
        }?.let { return@withContext it }

        val target = File(cacheDir, "wave_${digest(keyOf(video))}.wfp")
        readWaveformCacheFile(target)?.let { loaded ->
            putMemory(memKey, pathKey, loaded)
            return@withContext loaded
        }

        val stripe = keyStripes[(memKey.hashCode() and Int.MAX_VALUE) % keyStripes.size]
        stripe.withLock {
            synchronized(memoryLru) {
                memoryLru[memKey]?.also { byPath[pathKey] = it }
            }?.let { return@withLock it }
            readWaveformCacheFile(target)?.let { loaded ->
                putMemory(memKey, pathKey, loaded)
                return@withLock loaded
            }
            semaphore.withPermit {
                val result = runCatching { extractPeaks(video) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrDefault(WaveformPeaks.FAILED_TRANSIENT)
                // 仅真实无音轨或成功提取时持久化磁盘缓存，避免瞬时异常永久禁用波形
                if (result.persistable) {
                    runCatching { writeWaveformCacheFile(target, result) }
                }
                putMemory(memKey, pathKey, result)
                result
            }
        }
    }

    private fun putMemory(key: String, pathKey: String, value: WaveformPeaks) {
        synchronized(memoryLru) {
            memoryLru[key] = value
            pathKeyByMemKey[key] = pathKey
            memKeyByPathKey[pathKey] = key
            byPath[pathKey] = value
        }
    }

    private fun pathKeyOf(video: File): String = "${cacheDir.absolutePath}|${video.absolutePath}"

    private fun keyOf(video: File): String =
        "${video.absolutePath}|${video.length()}|${video.lastModified()}|$DEFAULT_WAVEFORM_BUCKET_MILLIS"

    private fun memoryKeyOf(video: File): String = "${cacheDir.absolutePath}|${keyOf(video)}"

    private fun digest(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_CONCURRENT_EXTRACTS = 2
        private const val MAX_MEMORY_ENTRIES = 64
        private const val LOCK_STRIPE_COUNT = 32

        private val extractSemaphore = Semaphore(MAX_CONCURRENT_EXTRACTS)
        private val keyStripes = Array(LOCK_STRIPE_COUNT) { Mutex() }
        private val pathKeyByMemKey = HashMap<String, String>(64)
        private val memKeyByPathKey = HashMap<String, String>(64)
        private val byPath = HashMap<String, WaveformPeaks>(64)
        private val memoryLru = object : LinkedHashMap<String, WaveformPeaks>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WaveformPeaks>?): Boolean {
                if (size > MAX_MEMORY_ENTRIES) {
                    eldest?.let { e ->
                        val pk = pathKeyByMemKey.remove(e.key)
                        if (pk != null && byPath[pk] === e.value) {
                            byPath.remove(pk)
                            memKeyByPathKey.remove(pk)
                        }
                    }
                    return true
                }
                return false
            }
        }

        fun sharedWaveformCacheDir(): File = File(EditorHostRegistry.current().editingRoot(), ".cache/waveforms")

        private val defaultFfmpegBinProvider: () -> String = {
            EditorHostRegistry.current().resolveFfmpegPath()
        }

        private val defaultExtractor: suspend (File) -> WaveformPeaks = { video ->
            val ffmpegBin = defaultFfmpegBinProvider()
            val probe = runCatching { MediaProbe.probe(video, ffmpegBin) }.getOrNull()
            if (probe != null && !probe.hasAudio) {
                WaveformPeaks.EMPTY
            } else {
                extractWithFfmpeg(video, ffmpegBin, probe?.durationMillis ?: 0L)
            }
        }

        private suspend fun extractWithFfmpeg(
            video: File,
            ffmpegBin: String,
            fallbackDurationMs: Long,
        ): WaveformPeaks = withContext(Dispatchers.IO) {
            val cmd = extractWaveformArgs(video, ffmpegBin)
            var proc: Process? = null
            val timedOut = AtomicBoolean(false)
            try {
                val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
                proc = p
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                    if (p.isAlive) p.destroyForcibly()
                }
                val stderrDrain = thread(isDaemon = true, name = "ffmpeg-wave-stderr") {
                    runCatching { p.errorStream.copyTo(java.io.OutputStream.nullOutputStream()) }
                }
                // 独立看门狗在读取 stdout 时即可强制打断挂起的 FFmpeg 进程
                val bytes = coroutineScope {
                    val watchdog = launch {
                        delay(WAVEFORM_EXTRACT_TIMEOUT_SEC * 1000L)
                        if (p.isAlive) {
                            timedOut.set(true)
                            p.destroyForcibly()
                        }
                    }
                    try {
                        extractPcmPeaks(
                            input = BufferedInputStream(p.inputStream, 32_768),
                            sampleRateHz = WAVEFORM_SAMPLE_RATE_HZ,
                            bucketMillis = DEFAULT_WAVEFORM_BUCKET_MILLIS,
                        )
                    } finally {
                        watchdog.cancel()
                        val finished = p.waitFor(5, TimeUnit.SECONDS)
                        if (!finished) p.destroyForcibly()
                        stderrDrain.join(500)
                        cancelHandle?.dispose()
                    }
                }
                if (timedOut.get() || p.exitValue() != 0 || bytes.isEmpty()) {
                    WaveformPeaks.FAILED_TRANSIENT
                } else {
                    val durMs = maxOf(fallbackDurationMs, bytes.size.toLong() * DEFAULT_WAVEFORM_BUCKET_MILLIS)
                    WaveformPeaks(
                        bucketMillis = DEFAULT_WAVEFORM_BUCKET_MILLIS,
                        peaks = bytes,
                        durationMillis = durMs,
                        persistable = true,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WaveformPeaks.FAILED_TRANSIENT
            } finally {
                proc?.let { if (it.isAlive) it.destroyForcibly() }
            }
        }
    }
}
