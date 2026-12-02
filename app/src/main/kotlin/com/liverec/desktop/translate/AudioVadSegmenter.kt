package com.liverec.desktop.translate

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 已校验的 16kHz 单声道 PCM16LE WAV 数据区间。 */
internal data class WavDataRange(
    val dataOffset: Long,
    val dataLength: Long,
) {
    val totalSamples: Long get() = dataLength / 2L
    val durationMillis: Long get() = totalSamples * 1000L / AudioVadSegmenter.SAMPLE_RATE
}

/** 音频切句起止区间（以 16kHz 绝对采样点为基准，杜绝分段累加漂移）。 */
internal data class AudioSegmentSpan(
    val startSample: Long,
    val endSample: Long,
) {
    val sampleCount: Long get() = (endSample - startSample).coerceAtLeast(0L)
    val startMillis: Long get() = startSample * 1000L / AudioVadSegmenter.SAMPLE_RATE
    val endMillis: Long get() = endSample * 1000L / AudioVadSegmenter.SAMPLE_RATE
    val durationMillis: Long get() = (endMillis - startMillis).coerceAtLeast(0L)
}

/**
 * 纯 Kotlin 两阶段自适应能量 VAD 与静音波谷切句器（零外部模型权重）。
 *
 * - 关闭 VAD 时按固定窗口流式查找边界波谷切分（常驻内存 < 128KB）；
 * - 开启 VAD 时第一遍按 20ms 帧计算 RMS，自适应区分底噪、平稳弱语音与游戏 BGM（1 小时约 720KB），
 *   按 `vadMinSilenceSec` 在静音停顿处切句，超长语流严格在 `vadMaxSpeechSec` 上限内寻找波谷防截词；
 * - 第二遍按精确采样偏移从 `RandomAccessFile` 按需切出 16kHz PCM16LE WAV 片段，时间轴零累计漂移。
 */
internal object AudioVadSegmenter {

    const val SAMPLE_RATE = WavEncoder.SAMPLE_RATE
    const val FRAME_MS = 20
    const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000 // 320 samples
    const val FRAME_BYTES = FRAME_SAMPLES * 2 // 640 bytes
    const val FIXED_CHUNK_SECONDS = 15

    private const val ABSOLUTE_SILENCE_RMS = 0.002f
    private const val MIN_ENTER_THRESHOLD = 0.0045f
    private const val MIN_KEEP_THRESHOLD = 0.0025f
    private const val MIN_SPEECH_FRAMES = 10 // 200ms
    private const val PAD_FRAMES = 8 // 160ms pre/post roll
    private const val BLOCK_FRAMES = 1500 // 30s local noise-floor window
    private const val MIN_TAIL_BLOCK_FRAMES = 500 // 10s
    private const val VALLEY_AVG_RADIUS = 2 // 5 frames = 100ms moving average

    /**
     * 检查文件是否已是 16kHz 单声道 PCM16LE WAV；若是则返回其 `data` 块位置，免去重复 FFmpeg 转码。
     */
    fun inspectPcm16Mono16kWav(file: File): WavDataRange? {
        if (!file.isFile || file.length() < 44L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                val header = ByteArray(12)
                raf.readFully(header)
                if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                    String(header, 8, 4, Charsets.US_ASCII) != "WAVE"
                ) {
                    return null
                }

                var fmtValid = false
                var dataRange: WavDataRange? = null
                val chunkHead = ByteArray(8)
                var pos = 12L

                while (pos + 8L <= fileLen) {
                    raf.seek(pos)
                    raf.readFully(chunkHead)
                    val chunkId = String(chunkHead, 0, 4, Charsets.US_ASCII)
                    val rawSize = ByteBuffer.wrap(chunkHead, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .int
                        .toLong() and 0xFFFFFFFFL
                    val contentStart = pos + 8L
                    val remaining = (fileLen - contentStart).coerceAtLeast(0L)
                    val actualSize = if (chunkId == "data" && (rawSize == 0xFFFFFFFFL || rawSize > remaining)) {
                        remaining
                    } else {
                        rawSize
                    }

                    if (chunkId == "fmt " && actualSize >= 16L && contentStart + 16L <= fileLen) {
                        val fmt = ByteArray(16)
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        val audioFormat = bb.short.toInt() and 0xFFFF
                        val channels = bb.short.toInt() and 0xFFFF
                        val sampleRate = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        val bitsPerSample = bb.short.toInt() and 0xFFFF
                        fmtValid = (audioFormat == 1 && channels == 1 && sampleRate == SAMPLE_RATE && bitsPerSample == 16)
                    } else if (chunkId == "data") {
                        val alignedLen = (actualSize and 1L.inv()).coerceAtMost(remaining and 1L.inv())
                        if (alignedLen > 0L) {
                            dataRange = WavDataRange(contentStart, alignedLen)
                        }
                        if (fmtValid && dataRange != null) break
                    }

                    if (chunkId != "data" && rawSize > remaining) break
                    val step = actualSize + (actualSize and 1L)
                    pos = contentStart + step
                    if (chunkId == "data" && rawSize == 0xFFFFFFFFL) break
                }

                if (fmtValid) dataRange else null
            }
        }.getOrNull()
    }

    /** 第一遍：按 20ms 帧流式计算整段 16kHz PCM16LE 音频的 RMS 能量数组。 */
    fun computeFrameRms(
        wavFile: File,
        dataRange: WavDataRange,
        onCheckActive: () -> Unit = {},
    ): FloatArray {
        val totalSamples = dataRange.totalSamples
        if (totalSamples <= 0L) return FloatArray(0)
        val totalFramesLong = (totalSamples + FRAME_SAMPLES - 1L) / FRAME_SAMPLES
        require(totalFramesLong <= Int.MAX_VALUE.toLong()) { "音频过长，超出单次分段帧数上限：$totalFramesLong" }
        val frameCount = totalFramesLong.toInt()
        val rms = FloatArray(frameCount)

        // 100 帧整数倍缓冲（64,000 字节），除片尾外每块均精确对齐帧边界
        val buf = ByteArray(FRAME_BYTES * 100)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(dataRange.dataOffset)
            var bytesLeft = dataRange.dataLength
            var frameIdx = 0
            while (bytesLeft > 0L && frameIdx < frameCount) {
                onCheckActive()
                val want = min(bytesLeft, buf.size.toLong()).toInt()
                val read = readFullyUpTo(raf, buf, want)
                if (read <= 0) break
                val usableBytes = read and 1.inv()
                var offset = 0
                while (offset < usableBytes && frameIdx < frameCount) {
                    val frameEnd = min(offset + FRAME_BYTES, usableBytes)
                    val sampleCount = (frameEnd - offset) / 2
                    if (sampleCount > 0) {
                        var sumSq = 0.0
                        var p = offset
                        while (p < frameEnd) {
                            val sample = ((buf[p].toInt() and 0xFF) or (buf[p + 1].toInt() shl 8)).toShort()
                            val norm = sample.toDouble() / 32768.0
                            sumSq += norm * norm
                            p += 2
                        }
                        rms[frameIdx] = sqrt(sumSq / sampleCount).toFloat()
                        frameIdx++
                    }
                    offset = frameEnd
                }
                bytesLeft -= read.toLong()
            }
        }
        return rms
    }

    /** 直接对已检验的 16kHz PCM16LE WAV 文件规划切句区间。 */
    fun segmentWavFile(
        wavFile: File,
        dataRange: WavDataRange,
        enableVad: Boolean,
        minSilenceSec: Float,
        maxSpeechSec: Int,
        fixedChunkSec: Int = FIXED_CHUNK_SECONDS,
        onCheckActive: () -> Unit = {},
    ): List<AudioSegmentSpan> {
        if (!enableVad) {
            return segmentFixedStream(
                wavFile = wavFile,
                dataRange = dataRange,
                fixedChunkSec = fixedChunkSec,
                onCheckActive = onCheckActive,
            )
        }
        val frameRms = computeFrameRms(wavFile, dataRange, onCheckActive)
        onCheckActive()
        return planSegments(
            frameRms = frameRms,
            totalSamples = dataRange.totalSamples,
            enableVad = true,
            minSilenceSec = minSilenceSec,
            maxSpeechSec = maxSpeechSec,
            onCheckActive = onCheckActive,
        )
    }

    /** 关闭 VAD 时按 O(1) 内存流式查找切点附近波谷切分，免去全片 RMS 扫描。 */
    private fun segmentFixedStream(
        wavFile: File,
        dataRange: WavDataRange,
        fixedChunkSec: Int,
        onCheckActive: () -> Unit,
    ): List<AudioSegmentSpan> {
        val totalSamples = dataRange.totalSamples
        if (totalSamples <= 0L) return emptyList()
        val totalFramesLong = (totalSamples + FRAME_SAMPLES - 1L) / FRAME_SAMPLES
        require(totalFramesLong <= Int.MAX_VALUE.toLong()) { "音频过长，超出单次分段帧数上限：$totalFramesLong" }
        val totalFrames = totalFramesLong.toInt()
        val safeMax = (fixedChunkSec.coerceIn(5, 60) * 1000) / FRAME_MS
        val minTail = min(30, safeMax / 3).coerceAtLeast(10)
        val out = mutableListOf<AudioSegmentSpan>()

        RandomAccessFile(wavFile, "r").use { raf ->
            var cursor = 0
            while (totalFrames - cursor > safeMax) {
                onCheckActive()
                val rem = totalFrames - cursor
                val hardEnd = cursor + safeMax
                val minBound = if (rem <= safeMax + minTail) {
                    cursor + max(1, rem - safeMax)
                } else {
                    cursor + 1
                }
                val maxBound = min(hardEnd, totalFrames - minTail).coerceAtLeast(minBound)
                val lookbackStart = maxOf(
                    minBound,
                    cursor + (safeMax * 0.60f).toInt(),
                    hardEnd - 75,
                ).coerceIn(minBound, maxBound)

                val winStart = max(0, lookbackStart - VALLEY_AVG_RADIUS)
                val winEndExcl = min(totalFrames, maxBound + VALLEY_AVG_RADIUS + 1)
                val winRms = readWindowRms(raf, dataRange, winStart, winEndExcl)
                val winValley = movingAverage(winRms, radius = VALLEY_AVG_RADIUS)

                var bestCut = maxBound
                var bestEnergy = Float.POSITIVE_INFINITY
                for (f in lookbackStart..maxBound) {
                    val e = winValley[(f - winStart).coerceIn(0, winValley.lastIndex)]
                    if (e < bestEnergy) {
                        bestEnergy = e
                        bestCut = f
                    }
                }
                val clampedCut = bestCut.coerceIn(minBound, maxBound)
                val s = (cursor.toLong() * FRAME_SAMPLES).coerceIn(0L, totalSamples)
                val e = (clampedCut.toLong() * FRAME_SAMPLES).coerceIn(s, totalSamples)
                if (e > s) out += AudioSegmentSpan(s, e)
                cursor = clampedCut
            }
            if (cursor < totalFrames) {
                val s = (cursor.toLong() * FRAME_SAMPLES).coerceIn(0L, totalSamples)
                if (totalSamples > s) out += AudioSegmentSpan(s, totalSamples)
            }
        }
        return out
    }

    private fun readWindowRms(
        raf: RandomAccessFile,
        dataRange: WavDataRange,
        startFrame: Int,
        endFrameExcl: Int,
    ): FloatArray {
        val count = (endFrameExcl - startFrame).coerceAtLeast(0)
        if (count == 0) return FloatArray(0)
        val rms = FloatArray(count)
        val startByte = startFrame.toLong() * FRAME_BYTES
        val maxBytes = (dataRange.dataLength - startByte).coerceAtLeast(0L)
        val byteLen = min(count.toLong() * FRAME_BYTES, maxBytes).toInt()
        if (byteLen <= 0) return rms
        val buf = ByteArray(byteLen)
        raf.seek(dataRange.dataOffset + startByte)
        val read = readFullyUpTo(raf, buf, byteLen)
        val usable = read and 1.inv()
        var f = 0
        var off = 0
        while (off < usable && f < count) {
            val end = min(off + FRAME_BYTES, usable)
            val samples = (end - off) / 2
            if (samples > 0) {
                var sumSq = 0.0
                var p = off
                while (p < end) {
                    val sample = ((buf[p].toInt() and 0xFF) or (buf[p + 1].toInt() shl 8)).toShort()
                    val norm = sample.toDouble() / 32768.0
                    sumSq += norm * norm
                    p += 2
                }
                rms[f] = sqrt(sumSq / samples).toFloat()
                f++
            }
            off = end
        }
        return rms
    }

    /** 第二遍：按规划区间从已打开的 WAV 文件按需切出独立 16kHz WAV 字节。 */
    fun readSegmentWav(
        raf: RandomAccessFile,
        dataRange: WavDataRange,
        span: AudioSegmentSpan,
    ): ByteArray {
        val clampedStart = span.startSample.coerceIn(0L, dataRange.totalSamples)
        val clampedEnd = span.endSample.coerceIn(clampedStart, dataRange.totalSamples)
        val byteLen = ((clampedEnd - clampedStart) * 2L).toInt()
        if (byteLen <= 0) return ByteArray(0)
        val pcm = ByteArray(byteLen)
        raf.seek(dataRange.dataOffset + clampedStart * 2L)
        raf.readFully(pcm)
        return WavEncoder.encodePcm16leToWav(pcm, sampleRate = SAMPLE_RATE)
    }

    /**
     * 纯逻辑切句规划：给定每 20ms 帧的 RMS 与总采样数，输出带精确起止采样的切句列表。
     */
    internal fun planSegments(
        frameRms: FloatArray,
        totalSamples: Long,
        enableVad: Boolean,
        minSilenceSec: Float = 0.35f,
        maxSpeechSec: Int = 5,
        fixedChunkSec: Int = FIXED_CHUNK_SECONDS,
        onCheckActive: () -> Unit = {},
    ): List<AudioSegmentSpan> {
        if (frameRms.isEmpty() || totalSamples <= 0L) return emptyList()
        val n = frameRms.size
        val valleyRms = movingAverage(frameRms, radius = VALLEY_AVG_RADIUS)

        if (!enableVad) {
            val fixedFrames = (fixedChunkSec.coerceIn(5, 60) * 1000) / FRAME_MS
            val rawIntervals = splitRegionAtValleys(0, n, fixedFrames, valleyRms)
            return intervalsToSpans(rawIntervals, totalSamples)
        }

        val globalPeak = frameRms.maxOrNull() ?: 0f
        if (globalPeak < ABSOLUTE_SILENCE_RMS) return emptyList()

        val smoothed = movingAverage(frameRms, radius = 1)
        val active = detectActiveFrames(smoothed, onCheckActive)

        // 收集连续激活区间
        val rawRegions = mutableListOf<IntRange>()
        var i = 0
        while (i < n) {
            if (!active[i]) {
                i++
                continue
            }
            val start = i
            while (i < n && active[i]) i++
            rawRegions += start until i
        }
        if (rawRegions.isEmpty()) return emptyList()

        // 1) 短于 minSilenceSec 的静音间隙直接合并，避免一句话被轻微换气拆碎
        val minSilenceFrames = ((minSilenceSec.coerceIn(0.10f, 1.50f) * 1000f) / FRAME_MS).roundToInt().coerceAtLeast(1)
        val merged = mutableListOf<IntRange>()
        for (region in rawRegions) {
            if (merged.isEmpty()) {
                merged += region
            } else {
                val prev = merged.last()
                val gap = region.first - (prev.last + 1)
                if (gap < minSilenceFrames) {
                    merged[merged.lastIndex] = prev.first..region.last
                } else {
                    merged += region
                }
            }
        }

        // 2) 过滤极短噪声脉冲（< 200ms）
        val filtered = merged.filter { (it.last - it.first + 1) >= MIN_SPEECH_FRAMES }
        if (filtered.isEmpty()) return emptyList()

        // 3) 前后各加 160ms 保护边距，避免吞掉辅音字头或尾音，同时保证相邻区间互不重叠
        val padded = ArrayList<IntRange>(filtered.size)
        for (idx in filtered.indices) {
            val cur = filtered[idx]
            val pStart = (cur.first - PAD_FRAMES).coerceAtLeast(0)
            val pEnd = (cur.last + 1 + PAD_FRAMES).coerceAtMost(n) // exclusive
            if (padded.isEmpty()) {
                padded += pStart until pEnd
            } else {
                val prev = padded.last()
                val prevEndExcl = prev.last + 1
                if (pStart < prevEndExcl) {
                    // 相邻保护边距相交：取静音谷中点切开，不重叠
                    val prevEndMark = filtered[idx - 1].last + 1
                    val mid = prevEndMark + (cur.first - prevEndMark) / 2
                    padded[padded.lastIndex] = prev.first until max(prev.first + 1, mid)
                    padded += min(mid, pEnd - 1) until pEnd
                } else {
                    padded += pStart until pEnd
                }
            }
        }

        // 4) 超出 vadMaxSpeechSec 的长连续语流：在末端窗口找 100ms 最低能量波谷切分
        val maxFrames = (maxSpeechSec.coerceIn(1, 15) * 1000) / FRAME_MS
        val finalIntervals = mutableListOf<IntRange>()
        for (region in padded) {
            finalIntervals += splitRegionAtValleys(region.first, region.last + 1, maxFrames, valleyRms)
        }
        return intervalsToSpans(finalIntervals, totalSamples)
    }

    private fun detectActiveFrames(
        smoothed: FloatArray,
        onCheckActive: () -> Unit = {},
    ): BooleanArray {
        val n = smoothed.size
        val active = BooleanArray(n)

        // 分块计算局域底噪（每块 30s；尾块不足 10s 并入前块）
        val blockBounds = mutableListOf<Pair<Int, Int>>()
        var start = 0
        while (start < n) {
            var end = start + min(BLOCK_FRAMES, n - start)
            if (n - end in 1 until MIN_TAIL_BLOCK_FRAMES) {
                end = n
            }
            blockBounds += start to end
            start = end
        }

        var inSpeech = false
        for ((bStart, bEnd) in blockBounds) {
            onCheckActive()
            val len = bEnd - bStart
            val sorted = FloatArray(len)
            System.arraycopy(smoothed, bStart, sorted, 0, len)
            sorted.sort()

            val blockMax = sorted[len - 1]
            if (blockMax < ABSOLUTE_SILENCE_RMS) {
                inSpeech = false
                continue
            }

            val p05 = sorted[((len - 1) * 0.05f).toInt()]
            val p10 = sorted[((len - 1) * 0.10f).toInt()]
            val p85 = sorted[((len - 1) * 0.85f).toInt()]

            val enterThreshold: Float
            val keepThreshold: Float
            // 持续语音（包括平稳压缩后约 0.03 RMS 的无停顿讲话）全段保留给波谷切分；
            // 平稳弱底噪（约 <= 0.024 且动态极小）仍交由噪底阈值过滤，避免误把纯轻度 BGM 当语音。
            if (p05 >= 0.025f && (p85 - p05 > 0.006f || p05 >= 0.028f) && p85 < p05 * 2.0f) {
                enterThreshold = ABSOLUTE_SILENCE_RMS
                keepThreshold = ABSOLUTE_SILENCE_RMS
            } else {
                val noiseFloor = p10.coerceAtMost(0.06f)
                enterThreshold = maxOf(MIN_ENTER_THRESHOLD, noiseFloor * 2.0f)
                keepThreshold = maxOf(MIN_KEEP_THRESHOLD, enterThreshold * 0.70f)
            }

            for (idx in bStart until bEnd) {
                val e = smoothed[idx]
                inSpeech = if (inSpeech) e >= keepThreshold else e >= enterThreshold
                active[idx] = inSpeech
            }
        }
        return active
    }

    private fun splitRegionAtValleys(
        startFrame: Int,
        endFrameExcl: Int,
        maxFrames: Int,
        valleyRms: FloatArray,
    ): List<IntRange> {
        val result = mutableListOf<IntRange>()
        val safeMax = maxFrames.coerceAtLeast(50) // >= 1s
        val minTail = min(30, safeMax / 3).coerceAtLeast(10) // <= 0.6s 避免碎片短尾

        var cursor = startFrame
        while (endFrameExcl - cursor > safeMax) {
            val rem = endFrameExcl - cursor
            val hardEnd = cursor + safeMax
            val minBound = if (rem <= safeMax + minTail) {
                cursor + max(1, rem - safeMax)
            } else {
                cursor + 1
            }
            val maxBound = min(hardEnd, endFrameExcl - minTail).coerceAtLeast(minBound)
            val lookbackStart = maxOf(
                minBound,
                cursor + (safeMax * 0.60f).toInt(),
                hardEnd - 75, // 末端最多回看 1.5s
            ).coerceIn(minBound, maxBound)

            var bestCut = maxBound
            var bestEnergy = Float.POSITIVE_INFINITY
            for (f in lookbackStart..maxBound) {
                val e = valleyRms[f.coerceIn(0, valleyRms.lastIndex)]
                if (e < bestEnergy) {
                    bestEnergy = e
                    bestCut = f
                }
            }
            val clampedCut = bestCut.coerceIn(minBound, maxBound)
            result += cursor until clampedCut
            cursor = clampedCut
        }
        if (cursor < endFrameExcl) {
            result += cursor until endFrameExcl
        }
        return result
    }

    private fun intervalsToSpans(intervals: List<IntRange>, totalSamples: Long): List<AudioSegmentSpan> {
        val out = ArrayList<AudioSegmentSpan>(intervals.size)
        for (range in intervals) {
            val s = (range.first.toLong() * FRAME_SAMPLES).coerceIn(0L, totalSamples)
            val e = ((range.last + 1).toLong() * FRAME_SAMPLES).coerceIn(s, totalSamples)
            if (e > s) {
                out += AudioSegmentSpan(s, e)
            }
        }
        return out
    }

    private fun movingAverage(src: FloatArray, radius: Int): FloatArray {
        val n = src.size
        if (n == 0 || radius <= 0) return src.copyOf()
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) {
            prefix[i + 1] = prefix[i] + src[i]
        }
        return FloatArray(n) { i ->
            val lo = max(0, i - radius)
            val hi = min(n - 1, i + radius)
            ((prefix[hi + 1] - prefix[lo]) / (hi - lo + 1)).toFloat()
        }
    }

    private fun readFullyUpTo(raf: RandomAccessFile, buf: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = raf.read(buf, total, length - total)
            if (n < 0) break
            total += n
        }
        return total
    }
}
