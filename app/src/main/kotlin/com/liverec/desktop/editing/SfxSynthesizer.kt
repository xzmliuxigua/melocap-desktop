package com.liverec.desktop.editing

import com.liverec.desktop.core.AtomicFiles
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 程序化 48kHz / 16-bit / Stereo RIFF WAV 音效合成器、项目落盘器与高速内存 WAV 解码器。
 *
 * 音频工程护盾：
 * - 全部内置音效按 `id + sampleRate` 确定性合成并缓存，零随机抖动；
 * - 合成后统一去除左右声道 DC 偏移，施加 3ms 余弦防爆音淡入淡出与柔和 `tanh` 防削波限幅；
 * - 落盘到工程 `media/sfx_<id>.wav` 全程使用临时文件原子替换，绝不产生半截损坏 WAV。
 */
object SfxSynthesizer {

    const val DEFAULT_SAMPLE_RATE = 48_000
    private const val MAX_READ_WAV_BYTES = 64L * 1024L * 1024L
    private const val TWO_PI = 2.0 * PI

    private val pcmCache = ConcurrentHashMap<Pair<String, Int>, ShortArray>()

    /**
     * 合成指定内置音效的交错立体声 16-bit PCM 数组 (`[L0, R0, L1, R1, ...]`)。
     * 按 `(id, sampleRate)` 缓存，返回独立副本避免外部意外篡改缓存。
     */
    fun synthesizePcm16Stereo(id: String, sampleRate: Int = DEFAULT_SAMPLE_RATE): ShortArray {
        require(sampleRate in 8_000..192_000) { "采样率超出支持范围：$sampleRate" }
        val item = requireNotNull(BuiltInSfxCatalog.findById(id)) { "未知内置音效 ID：$id" }
        val cached = pcmCache.computeIfAbsent(item.id to sampleRate) {
            renderAndMaster(item, sampleRate)
        }
        return cached.copyOf()
    }

    /** 将交错立体声 PCM16 编码为标准 44 字节 RIFF/WAVE PCM 文件字节流。 */
    fun encodeWavBytes(pcmStereo: ShortArray, sampleRate: Int = DEFAULT_SAMPLE_RATE): ByteArray {
        require(sampleRate > 0) { "采样率必须为正数：$sampleRate" }
        require(pcmStereo.size % 2 == 0) { "立体声 PCM 样本数必须为偶数：${pcmStereo.size}" }
        val dataBytes = pcmStereo.size * 2
        val totalBytes = 44 + dataBytes
        val buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('R'.code.toByte()).put('I'.code.toByte()).put('F'.code.toByte()).put('F'.code.toByte())
        buf.putInt(36 + dataBytes)
        buf.put('W'.code.toByte()).put('A'.code.toByte()).put('V'.code.toByte()).put('E'.code.toByte())
        buf.put('f'.code.toByte()).put('m'.code.toByte()).put('t'.code.toByte()).put(' '.code.toByte())
        buf.putInt(16) // PCM fmt chunk size
        buf.putShort(1) // PCM format
        buf.putShort(2) // Stereo channels
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 4) // ByteRate = sampleRate * 2ch * 2bytes
        buf.putShort(4) // BlockAlign = 2ch * 2bytes
        buf.putShort(16) // BitsPerSample
        buf.put('d'.code.toByte()).put('a'.code.toByte()).put('t'.code.toByte()).put('a'.code.toByte())
        buf.putInt(dataBytes)
        for (sample in pcmStereo) {
            buf.putShort(sample)
        }
        return buf.array()
    }

    /**
     * 确保指定内置音效已落盘至 `projectDir/media/sfx_<id>.wav`（幂等且原子落盘）。
     *
     * @return `Pair(wavFile, relativePath)`，其中 `relativePath == "media/sfx_<id>.wav"`。
     */
    fun ensureMaterializedInProject(projectDir: File, sfxId: String): Pair<File, String> {
        val item = requireNotNull(BuiltInSfxCatalog.findById(sfxId)) { "未知内置音效 ID：$sfxId" }
        val relativePath = "media/sfx_${item.id}.wav"
        val target = File(projectDir, relativePath)
        if (target.isFile && target.length() > 44L) {
            return target to relativePath
        }
        val parent = target.absoluteFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val wavBytes = encodeWavBytes(synthesizePcm16Stereo(item.id, DEFAULT_SAMPLE_RATE), DEFAULT_SAMPLE_RATE)
        val temp = File.createTempFile(".sfx_${item.id}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { fos ->
                fos.write(wavBytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!AtomicFiles.promoteTemp(temp, target, replaceExisting = false)) {
                if (!(target.isFile && target.length() > 44L)) {
                    if (!AtomicFiles.promoteTemp(temp, target, replaceExisting = true)) {
                        throw IOException("内置音效原子落盘失败：${target.absolutePath}")
                    }
                }
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
        return target to relativePath
    }

    /**
     * 快速解析短 WAV 文件（支持 16-bit PCM 单声道/立体声，单声道自动扩展为立体声）。
     * 文件缺失、超限或格式不符时安全返回 `null`。
     */
    fun readWavPcm16Stereo(file: File): Pair<Int, ShortArray>? {
        if (!file.isFile) return null
        val len = file.length()
        if (len < 44L || len > MAX_READ_WAV_BYTES) return null
        return runCatching {
            val bytes = file.readBytes()
            if (bytes.size < 44) return null
            if (!matchesAscii(bytes, 0, "RIFF") || !matchesAscii(bytes, 8, "WAVE")) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            var audioFormat = -1
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var dataOffset = -1
            var dataLength = 0

            var pos = 12
            while (pos + 8 <= bytes.size) {
                val chunkSize = bb.getInt(pos + 4)
                if (chunkSize < 0) return null
                val payloadStart = pos + 8
                val available = (bytes.size - payloadStart).coerceAtLeast(0)
                val effectiveSize = min(chunkSize, available)

                when {
                    matchesAscii(bytes, pos, "fmt ") -> {
                        if (effectiveSize < 16) return null
                        audioFormat = bb.getShort(payloadStart).toInt() and 0xFFFF
                        channels = bb.getShort(payloadStart + 2).toInt() and 0xFFFF
                        sampleRate = bb.getInt(payloadStart + 4)
                        bitsPerSample = bb.getShort(payloadStart + 14).toInt() and 0xFFFF
                    }
                    matchesAscii(bytes, pos, "data") -> {
                        dataOffset = payloadStart
                        dataLength = effectiveSize
                    }
                }

                // RIFF 块长度按偶数字节对齐
                val padded = chunkSize + (chunkSize and 1)
                val nextPos = payloadStart.toLong() + padded.toLong()
                if (nextPos <= pos || nextPos > bytes.size) break
                pos = nextPos.toInt()
            }

            if (audioFormat != 1 || bitsPerSample != 16 || sampleRate <= 0) return null
            if (channels != 1 && channels != 2) return null
            if (dataOffset < 0 || dataLength < channels * 2) return null

            if (channels == 2) {
                val frames = dataLength / 4
                val out = ShortArray(frames * 2)
                var bytePos = dataOffset
                for (i in out.indices) {
                    out[i] = bb.getShort(bytePos)
                    bytePos += 2
                }
                sampleRate to out
            } else {
                val frames = dataLength / 2
                val out = ShortArray(frames * 2)
                var bytePos = dataOffset
                for (f in 0 until frames) {
                    val sample = bb.getShort(bytePos)
                    out[f * 2] = sample
                    out[f * 2 + 1] = sample
                    bytePos += 2
                }
                sampleRate to out
            }
        }.getOrNull()
    }

    // ───────────────────── 14 款程序化音频 DSP 引擎 ─────────────────────

    private fun renderAndMaster(item: BuiltInSfxItem, sampleRate: Int): ShortArray {
        val frames = max(1, ((item.durationMillis * sampleRate.toLong()) / 1_000L).toInt())
        val left = DoubleArray(frames)
        val right = DoubleArray(frames)
        val rng = Random(item.id.hashCode().toLong() * -0x61C8864680B583EBL)

        when (item.id) {
            "whoosh_fast" -> synthWhoosh(left, right, sampleRate, rng, lowHz = 280.0, peakHz = 2600.0, endHz = 440.0, subHz = 0.0, panStart = -0.65, panEnd = 0.65)
            "whoosh_deep" -> synthWhoosh(left, right, sampleRate, rng, lowHz = 120.0, peakHz = 1100.0, endHz = 180.0, subHz = 88.0, panStart = 0.45, panEnd = -0.45)
            "riser_sweep" -> synthRiserSweep(left, right, sampleRate, rng)
            "swipe_flip" -> synthSwipeFlip(left, right, sampleRate, rng)
            "ding_dong" -> synthDingDong(left, right, sampleRate)
            "chime_sparkle" -> synthChimeSparkle(left, right, sampleRate)
            "pop_bubble" -> synthPopBubble(left, right, sampleRate)
            "ui_click" -> synthUiClick(left, right, sampleRate, rng)
            "alert_siren" -> synthAlertSiren(left, right, sampleRate)
            "wooden_fish" -> synthWoodenFish(left, right, sampleRate, rng)
            "comedy_boing" -> synthComedyBoing(left, right, sampleRate)
            "rimshot_hit" -> synthRimshotHit(left, right, sampleRate, rng)
            "glitch_zap" -> synthGlitchZap(left, right, sampleRate, rng)
            "impact_boom" -> synthImpactBoom(left, right, sampleRate, rng)
            else -> throw IllegalArgumentException("未实现音效合成配方：${item.id}")
        }

        // 1. 消除 DC 直流偏移
        removeDcOffset(left)
        removeDcOffset(right)

        // 2. 归一化并施加柔和 tanh 限幅，兼顾饱满听感与防削波安全余量
        var peak = 0.0
        for (i in 0 until frames) {
            peak = max(peak, max(abs(left[i]), abs(right[i])))
        }
        val driveGain = if (peak > 1e-6) 1.05 / peak else 0.0
        val outCeiling = 0.88 / tanh(1.05)

        // 3. 首尾 3ms 余弦防爆音淡入淡出
        val fadeFrames = min(frames / 2, max(1, (sampleRate * 0.003).roundToInt()))
        val pcm = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val fade = edgeFadeGain(i, frames, fadeFrames)
            val lSample = tanh(left[i] * driveGain) * outCeiling * fade
            val rSample = tanh(right[i] * driveGain) * outCeiling * fade
            pcm[i * 2] = (lSample.coerceIn(-0.98, 0.98) * 32767.0).roundToInt().toShort()
            pcm[i * 2 + 1] = (rSample.coerceIn(-0.98, 0.98) * 32767.0).roundToInt().toShort()
        }
        return pcm
    }

    private fun synthWhoosh(
        left: DoubleArray,
        right: DoubleArray,
        sr: Int,
        rng: Random,
        lowHz: Double,
        peakHz: Double,
        endHz: Double,
        subHz: Double,
        panStart: Double,
        panEnd: Double,
    ) {
        val n = left.size
        val svfL = StateVariableFilter(sr)
        val svfR = StateVariableFilter(sr)
        var subPhase = 0.0
        for (i in 0 until n) {
            val u = i.toDouble() / max(1, n - 1)
            val env = sin(PI * u).pow(1.35)
            val cutoff = if (u < 0.48) {
                val k = u / 0.48
                lowHz * (peakHz / lowHz).pow(k)
            } else {
                val k = (u - 0.48) / 0.52
                peakHz * (endHz / peakHz).pow(k)
            }
            val q = 1.6 + 1.2 * env
            val whiteL = rng.nextDouble() * 2.0 - 1.0
            val whiteR = whiteL * 0.65 + (rng.nextDouble() * 2.0 - 1.0) * 0.35
            val bpL = svfL.bandPass(whiteL, cutoff, q)
            val bpR = svfR.bandPass(whiteR, cutoff * 1.03, q)

            var body = 0.0
            if (subHz > 0.0) {
                val f = subHz * (1.15 - 0.55 * u)
                subPhase += TWO_PI * f / sr
                body = sin(subPhase) * 0.42 * sin(PI * u).pow(1.8)
            }
            val pan = panStart + (panEnd - panStart) * u
            val (gL, gR) = equalPowerPan(pan)
            left[i] = (bpL * gL * 1.15 + body) * env
            right[i] = (bpR * gR * 1.15 + body) * env
        }
    }

    private fun synthRiserSweep(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val lpL = StateVariableFilter(sr)
        val lpR = StateVariableFilter(sr)
        var p1 = 0.0
        var p2 = 0.0
        var pSub = 0.0
        for (i in 0 until n) {
            val u = i.toDouble() / max(1, n - 1)
            val tailCut = if (u < 0.92) (u / 0.92).pow(1.7) else ((1.0 - u) / 0.08).coerceIn(0.0, 1.0)
            val env = (0.08 + 0.92 * tailCut) * smoothWindow(u, 0.04, 0.94)
            val freq = 110.0 * (12.0).pow(u.pow(1.45))
            p1 += TWO_PI * freq / sr
            p2 += TWO_PI * (freq * 1.007) / sr
            pSub += TWO_PI * (freq * 0.5) / sr

            // 柔和带限谐波叠层，避免锯齿刺耳
            val toneL = 0.50 * sin(p1) + 0.28 * sin(2.0 * p1) + 0.14 * sin(3.0 * p1) + 0.25 * sin(pSub)
            val toneR = 0.50 * sin(p2) + 0.28 * sin(2.0 * p2) + 0.14 * sin(3.0 * p2) + 0.25 * sin(pSub)
            val airCutoff = 350.0 + 4800.0 * u * u
            val airL = lpL.bandPass(rng.nextDouble() * 2.0 - 1.0, airCutoff, 1.4) * 0.35
            val airR = lpR.bandPass(rng.nextDouble() * 2.0 - 1.0, airCutoff * 1.04, 1.4) * 0.35
            val lfo = 0.85 + 0.15 * sin(TWO_PI * (3.0 + 14.0 * u) * (i.toDouble() / sr))

            left[i] = (toneL * 0.65 + airL) * env * lfo
            right[i] = (toneR * 0.65 + airR) * env * lfo
        }
    }

    private fun synthSwipeFlip(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val svf = StateVariableFilter(sr)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val u = i.toDouble() / max(1, n - 1)
            val env = sin(PI * u).pow(1.2)
            val cutoff = 850.0 + 2600.0 * sin(PI * u)
            val noise = svf.bandPass(rng.nextDouble() * 2.0 - 1.0, cutoff, 2.0) * env
            val f = 420.0 + 780.0 * (1.0 - u)
            phase += TWO_PI * f / sr
            val flick = sin(phase) * exp(-t * 26.0) * 0.42
            val (gL, gR) = equalPowerPan(-0.5 + 1.0 * u)
            left[i] = (noise + flick) * gL
            right[i] = (noise + flick * 0.92) * gR
        }
    }

    private fun synthDingDong(left: DoubleArray, right: DoubleArray, sr: Int) {
        val n = left.size
        val secondStart = 0.21
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            var l = 0.0
            var r = 0.0
            // 第一声 E5 (659.25 Hz)
            val e1 = bellPartial(t, 659.25, decay = 4.6)
            l += e1 * 0.76
            r += e1 * 0.68
            // 第二声 C5 (523.25 Hz)
            val t2 = t - secondStart
            if (t2 >= 0.0) {
                val e2 = bellPartial(t2, 523.25, decay = 4.2)
                l += e2 * 0.70
                r += e2 * 0.80
            }
            left[i] = l
            right[i] = r
        }
    }

    private fun synthChimeSparkle(left: DoubleArray, right: DoubleArray, sr: Int) {
        val n = left.size
        val notes = doubleArrayOf(1046.50, 1318.51, 1567.98, 1975.53, 2349.32, 3135.96)
        val pans = doubleArrayOf(-0.45, 0.35, -0.30, 0.45, -0.20, 0.25)
        val spacingSec = 0.055
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            var l = 0.0
            var r = 0.0
            for (k in notes.indices) {
                val localT = t - k * spacingSec
                if (localT >= 0.0) {
                    val sample = bellPartial(localT, notes[k], decay = 5.0 + k * 0.4) * (1.0 - k * 0.07)
                    val (gL, gR) = equalPowerPan(pans[k])
                    l += sample * gL
                    r += sample * gR
                }
            }
            left[i] = l * 0.55
            right[i] = r * 0.55
        }
    }

    private fun synthPopBubble(left: DoubleArray, right: DoubleArray, sr: Int) {
        val n = left.size
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val u = (t / 0.095).coerceIn(0.0, 1.0)
            val freq = 260.0 * (3.85).pow(u.pow(0.85))
            phase += TWO_PI * freq / sr
            val attack = (t / 0.006).coerceIn(0.0, 1.0)
            val decay = exp(-t * 24.0)
            val tone = (sin(phase) + 0.22 * sin(2.0 * phase)) * attack * decay
            left[i] = tone
            right[i] = tone * 0.96
        }
    }

    private fun synthUiClick(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val hp = StateVariableFilter(sr)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val env = exp(-t * 85.0)
            val body = sin(TWO_PI * 1850.0 * t) * 0.58 + sin(TWO_PI * 4100.0 * t) * 0.34
            val impulse = hp.bandPass(rng.nextDouble() * 2.0 - 1.0, 3200.0, 1.5) * exp(-t * 160.0) * 0.45
            val s = body * env + impulse
            left[i] = s
            right[i] = s * 0.97
        }
    }

    private fun synthAlertSiren(left: DoubleArray, right: DoubleArray, sr: Int) {
        val n = left.size
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val pulseEnv = when {
                t < 0.38 -> smoothWindow(t / 0.38, 0.08, 0.90)
                t in 0.44..0.86 -> smoothWindow((t - 0.44) / 0.42, 0.08, 0.90)
                else -> 0.0
            }
            val cycleU = when {
                t < 0.38 -> t / 0.38
                t in 0.44..0.86 -> (t - 0.44) / 0.42
                else -> 0.0
            }
            val freq = 680.0 + 340.0 * sin(PI * cycleU)
            phase += TWO_PI * freq / sr
            // 温和奇次谐波，清晰醒目而不刺耳
            val s = (0.74 * sin(phase) + 0.18 * sin(3.0 * phase) * 0.6 + 0.08 * sin(2.0 * phase)) * pulseEnv
            left[i] = s * 0.92
            right[i] = s * 0.96
        }
    }

    private fun synthWoodenFish(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val bp = StateVariableFilter(sr)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val f0 = 490.0 + 62.0 * exp(-t * 140.0)
            phase += TWO_PI * f0 / sr
            val mainBody = sin(phase) * exp(-t * 15.5)
            val shell2 = sin(TWO_PI * (f0 * 2.58) * t) * exp(-t * 36.0) * 0.34
            val shell3 = sin(TWO_PI * (f0 * 4.12) * t) * exp(-t * 58.0) * 0.14
            val mallet = bp.bandPass(rng.nextDouble() * 2.0 - 1.0, 1400.0, 2.2) * exp(-t * 120.0) * 0.40
            val s = mainBody + shell2 + shell3 + mallet
            left[i] = s
            right[i] = s * 0.95 + shell2 * 0.08
        }
    }

    private fun synthComedyBoing(left: DoubleArray, right: DoubleArray, sr: Int) {
        val n = left.size
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val u = i.toDouble() / max(1, n - 1)
            val baseFreq = 185.0 + 320.0 * (1.0 - exp(-u * 4.2))
            val lfoFreq = 20.0 - 6.0 * u
            val vibrato = sin(TWO_PI * lfoFreq * t) * (58.0 * exp(-t * 2.4))
            val freq = (baseFreq + vibrato).coerceAtLeast(80.0)
            phase += TWO_PI * freq / sr
            val env = (1.0 - exp(-t * 95.0)) * exp(-t * 4.6)
            val spring = (0.62 * sin(phase) + 0.28 * sin(2.0 * phase) + 0.14 * sin(3.0 * phase)) * env
            val pan = 0.25 * sin(TWO_PI * 6.0 * t)
            val (gL, gR) = equalPowerPan(pan)
            left[i] = spring * gL
            right[i] = spring * gR
        }
    }

    private fun synthRimshotHit(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val snareFilter = StateVariableFilter(sr)
        val cymFilterL = StateVariableFilter(sr)
        val cymFilterR = StateVariableFilter(sr)
        var tom1Phase = 0.0
        var tom2Phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            var l = 0.0
            var r = 0.0

            // "Ba" @ 0.00s (军鼓/高音筒鼓)
            if (t < 0.22) {
                val f1 = 132.0 + 98.0 * exp(-t * 42.0)
                tom1Phase += TWO_PI * f1 / sr
                val drum = sin(tom1Phase) * exp(-t * 22.0) * 0.85
                val rattle = snareFilter.bandPass(rng.nextDouble() * 2.0 - 1.0, 2600.0, 1.1) * exp(-t * 34.0) * 0.45
                l += (drum + rattle) * 0.82
                r += (drum + rattle) * 0.68
            }

            // "Dum" @ 0.17s (低音地鼓)
            val t2 = t - 0.17
            if (t2 >= 0.0 && t2 < 0.30) {
                val f2 = 86.0 + 74.0 * exp(-t2 * 35.0)
                tom2Phase += TWO_PI * f2 / sr
                val drum2 = sin(tom2Phase) * exp(-t2 * 18.0) * 0.95
                l += drum2 * 0.72
                r += drum2 * 0.82
            }

            // "Tss" @ 0.35s (清脆吊镲)
            val t3 = t - 0.35
            if (t3 >= 0.0) {
                val cymEnv = (1.0 - exp(-t3 * 160.0)) * exp(-t3 * 7.2)
                val nL = rng.nextDouble() * 2.0 - 1.0
                val nR = rng.nextDouble() * 2.0 - 1.0
                val shimmerL = cymFilterL.highPass(nL, 5600.0, 0.85)
                val shimmerR = cymFilterR.highPass(nR, 5900.0, 0.85)
                val metallic = sin(TWO_PI * 3410.0 * t3 + 1.8 * sin(TWO_PI * 4970.0 * t3)) * 0.18
                l += (shimmerL * 0.62 + metallic) * cymEnv
                r += (shimmerR * 0.62 - metallic * 0.7) * cymEnv
            }

            left[i] = l
            right[i] = r
        }
    }

    private fun synthGlitchZap(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val bpL = StateVariableFilter(sr)
        val bpR = StateVariableFilter(sr)
        var carrierPhase = 0.0
        var modPhase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val u = i.toDouble() / max(1, n - 1)
            val step = (u * 9.0).toInt()
            val gate = if (step % 2 == 0) 1.0 else 0.28
            val carrierHz = 360.0 + ((step * 317) % 1300) + 420.0 * (1.0 - u)
            val modHz = 140.0 + ((step * 173) % 420)
            carrierPhase += TWO_PI * carrierHz / sr
            modPhase += TWO_PI * modHz / sr
            val fm = sin(carrierPhase + 2.4 * sin(modPhase))
            val zapL = bpL.bandPass(fm + (rng.nextDouble() * 2.0 - 1.0) * 0.35, 1800.0 + 1200.0 * (1.0 - u), 1.3)
            val zapR = bpR.bandPass(fm * 0.9 + (rng.nextDouble() * 2.0 - 1.0) * 0.35, 2100.0 + 900.0 * u, 1.3)
            val env = smoothWindow(u, 0.03, 0.88) * exp(-t * 3.8) * gate
            left[i] = zapL * env
            right[i] = zapR * env
        }
    }

    private fun synthImpactBoom(left: DoubleArray, right: DoubleArray, sr: Int, rng: Random) {
        val n = left.size
        val lpL = StateVariableFilter(sr)
        val lpR = StateVariableFilter(sr)
        var subPhase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val subHz = 36.0 + 96.0 * exp(-t * 13.0)
            subPhase += TWO_PI * subHz / sr
            val attack = (1.0 - exp(-t * 220.0))
            val subBody = (sin(subPhase) + 0.28 * sin(2.0 * subPhase) * exp(-t * 6.0)) * attack * exp(-t * 3.1)
            val knock = sin(TWO_PI * 195.0 * t) * exp(-t * 58.0) * 0.55
            val rumbleL = lpL.lowPass(rng.nextDouble() * 2.0 - 1.0, 260.0 + 600.0 * exp(-t * 14.0), 0.9) * exp(-t * 4.4) * 0.45
            val rumbleR = lpR.lowPass(rng.nextDouble() * 2.0 - 1.0, 240.0 + 580.0 * exp(-t * 14.0), 0.9) * exp(-t * 4.4) * 0.45
            left[i] = subBody + knock + rumbleL
            right[i] = subBody + knock + rumbleR
        }
    }

    // ───────────────────── DSP 基础单元 ─────────────────────

    private fun bellPartial(t: Double, freq: Double, decay: Double): Double {
        val attack = (1.0 - exp(-t * 380.0))
        val h1 = sin(TWO_PI * freq * t) * exp(-t * decay)
        val h2 = sin(TWO_PI * freq * 2.0 * t) * exp(-t * decay * 1.9) * 0.30
        val h3 = sin(TWO_PI * freq * 3.0 * t) * exp(-t * decay * 3.1) * 0.10
        return (h1 + h2 + h3) * attack
    }

    private fun smoothWindow(u: Double, riseEnd: Double, fallStart: Double): Double {
        val c = u.coerceIn(0.0, 1.0)
        return when {
            c < riseEnd && riseEnd > 0.0 -> 0.5 * (1.0 - cos(PI * c / riseEnd))
            c > fallStart && fallStart < 1.0 -> 0.5 * (1.0 - cos(PI * (1.0 - c) / (1.0 - fallStart)))
            else -> 1.0
        }
    }

    private fun equalPowerPan(pan: Double): Pair<Double, Double> {
        val clamped = pan.coerceIn(-1.0, 1.0)
        val angle = (clamped + 1.0) * 0.25 * PI
        return cos(angle) to sin(angle)
    }

    private fun removeDcOffset(samples: DoubleArray) {
        if (samples.isEmpty()) return
        var sum = 0.0
        for (v in samples) sum += v
        val mean = sum / samples.size
        for (i in samples.indices) samples[i] -= mean
    }

    private fun edgeFadeGain(index: Int, totalFrames: Int, fadeFrames: Int): Double {
        if (fadeFrames <= 0) return 1.0
        if (index < fadeFrames) {
            return 0.5 * (1.0 - cos(PI * index.toDouble() / fadeFrames.toDouble()))
        }
        val fromEnd = totalFrames - 1 - index
        if (fromEnd < fadeFrames) {
            return 0.5 * (1.0 - cos(PI * fromEnd.toDouble() / fadeFrames.toDouble()))
        }
        return 1.0
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, tag: String): Boolean {
        if (offset < 0 || offset + tag.length > bytes.size) return false
        for (i in tag.indices) {
            if (bytes[offset + i].toInt() != tag[i].code) return false
        }
        return true
    }

    /** Chamberlin 2-pole 状态变量滤波器（零外部依赖，适合实时扫频）。 */
    private class StateVariableFilter(private val sampleRate: Int) {
        private var low = 0.0
        private var band = 0.0

        private fun step(input: Double, cutoffHz: Double, q: Double): Double {
            val safeHz = cutoffHz.coerceIn(20.0, sampleRate * 0.22)
            val f = (2.0 * sin(PI * safeHz / sampleRate)).coerceAtMost(0.95)
            val damp = (1.0 / q.coerceIn(0.5, 12.0)).coerceIn(0.08, 2.0)
            val high = input - low - damp * band
            band += f * high
            low += f * band
            return high
        }

        fun bandPass(input: Double, cutoffHz: Double, q: Double): Double {
            step(input, cutoffHz, q)
            return band
        }

        fun lowPass(input: Double, cutoffHz: Double, q: Double): Double {
            step(input, cutoffHz, q)
            return low
        }

        fun highPass(input: Double, cutoffHz: Double, q: Double): Double =
            step(input, cutoffHz, q)
    }
}

/**
 * 轻量 `javax.sound.sampled.SourceDataLine` 守护线程即时试听播放器。
 *
 * 切换音效自动抢占并中断旧声道；无声卡或无头环境优雅吞错不抛异常。
 */
object SfxAuditionPlayer {

    private val generation = AtomicLong(0L)
    private val activeLine = AtomicReference<SourceDataLine?>(null)

    /** 即时试听指定内置音效（自动打断上一次试听）。 */
    fun playBuiltIn(sfxId: String, sampleRate: Int = SfxSynthesizer.DEFAULT_SAMPLE_RATE) {
        if (BuiltInSfxCatalog.findById(sfxId) == null) return
        val pcm = runCatching { SfxSynthesizer.synthesizePcm16Stereo(sfxId, sampleRate) }.getOrNull() ?: return
        playPcm16Stereo(pcm, sampleRate)
    }

    /** 即时试听任意 16-bit 立体声 PCM 缓冲区（自动打断上一次试听）。 */
    fun playPcm16Stereo(pcmStereo: ShortArray, sampleRate: Int = SfxSynthesizer.DEFAULT_SAMPLE_RATE) {
        if (pcmStereo.isEmpty() || sampleRate <= 0) return
        stop()
        val myGen = generation.incrementAndGet()
        thread(isDaemon = true, name = "melocap-sfx-audition-$myGen") {
            var line: SourceDataLine? = null
            try {
                val format = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)
                val info = DataLine.Info(SourceDataLine::class.java, format)
                if (!AudioSystem.isLineSupported(info)) return@thread
                val opened = (AudioSystem.getLine(info) as? SourceDataLine) ?: return@thread
                line = opened
                opened.open(format, 8192)
                if (generation.get() != myGen) return@thread
                activeLine.getAndSet(opened)?.let { prev ->
                    runCatching {
                        prev.stop()
                        prev.flush()
                        prev.close()
                    }
                }
                opened.start()

                val bytes = ByteArray(pcmStereo.size * 2)
                for (i in pcmStereo.indices) {
                    val s = pcmStereo[i].toInt()
                    bytes[i * 2] = (s and 0xFF).toByte()
                    bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                }

                var offset = 0
                val chunkBytes = 4096
                while (offset < bytes.size && generation.get() == myGen) {
                    val toWrite = min(chunkBytes, bytes.size - offset)
                    opened.write(bytes, offset, toWrite)
                    offset += toWrite
                }
                if (generation.get() == myGen) {
                    opened.drain()
                }
            } catch (_: Throwable) {
                // 无声卡 / 音频设备被占用时静默降级，不中断编辑主流程
            } finally {
                line?.let { l ->
                    activeLine.compareAndSet(l, null)
                    runCatching {
                        l.stop()
                        l.flush()
                        l.close()
                    }
                }
            }
        }
    }

    /** 立即停止当前试听并释放声道。 */
    fun stop() {
        generation.incrementAndGet()
        val prev = activeLine.getAndSet(null) ?: return
        runCatching {
            prev.stop()
            prev.flush()
            prev.close()
        }
    }
}
