package com.liverec.desktop.editing

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow

const val DEFAULT_DUCKING_STEP_MILLIS: Long = 40L

/**
 * 背景音乐自动闪避（Audio Ducking）参数配置。
 *
 * 主轨出现人声（振幅达到 [thresholdDb]）时，自动将 BGM 柔和压低至 [duckToVolume]；
 * 人声结束后按 [releaseMillis] 平滑抬回 1.0。
 */
data class ClipAudioDucking(
    val enabled: Boolean = false,
    val duckToVolume: Float = 0.25f,
    val thresholdDb: Float = -28f,
    val attackMillis: Long = 120L,
    val releaseMillis: Long = 450L,
) {
    val isDefault: Boolean get() = this == ClipAudioDucking()

    fun sanitized(): ClipAudioDucking = ClipAudioDucking(
        enabled = enabled,
        duckToVolume = if (duckToVolume.isFinite()) duckToVolume.coerceIn(MIN_DUCK_VOLUME, MAX_DUCK_VOLUME) else 0.25f,
        thresholdDb = if (thresholdDb.isFinite()) thresholdDb.coerceIn(MIN_THRESHOLD_DB, MAX_THRESHOLD_DB) else -28f,
        attackMillis = attackMillis.coerceIn(MIN_ATTACK_MILLIS, MAX_ATTACK_MILLIS),
        releaseMillis = releaseMillis.coerceIn(MIN_RELEASE_MILLIS, MAX_RELEASE_MILLIS),
    )

    /** 将分贝阈值换算为线性归一化振幅 $10^{\text{thresholdDb}/20}$。 */
    fun thresholdLinear(): Double =
        10.0.pow(sanitized().thresholdDb.toDouble() / 20.0).coerceIn(0.001, 1.0)

    companion object {
        const val MIN_DUCK_VOLUME: Float = 0.0f
        const val MAX_DUCK_VOLUME: Float = 1.0f
        const val MIN_THRESHOLD_DB: Float = -60f
        const val MAX_THRESHOLD_DB: Float = -3f
        const val MIN_ATTACK_MILLIS: Long = 10L
        const val MAX_ATTACK_MILLIS: Long = 2_000L
        const val MIN_RELEASE_MILLIS: Long = 50L
        const val MAX_RELEASE_MILLIS: Long = 5_000L
    }
}

fun encodeAudioDucking(ducking: ClipAudioDucking?): JSONObject? {
    if (ducking == null) return null
    val clean = ducking.sanitized()
    if (clean.isDefault) return null
    return JSONObject()
        .put("enabled", clean.enabled)
        .put("duckToVolume", clean.duckToVolume.toDouble())
        .put("thresholdDb", clean.thresholdDb.toDouble())
        .put("attackMillis", clean.attackMillis)
        .put("releaseMillis", clean.releaseMillis)
}

fun decodeAudioDucking(obj: JSONObject?): ClipAudioDucking {
    if (obj == null) return ClipAudioDucking()
    return ClipAudioDucking(
        enabled = obj.optBoolean("enabled", false),
        duckToVolume = if (obj.has("duckToVolume")) obj.optDouble("duckToVolume", 0.25).toFloat() else 0.25f,
        thresholdDb = if (obj.has("thresholdDb")) obj.optDouble("thresholdDb", -28.0).toFloat() else -28f,
        attackMillis = obj.optLong("attackMillis", 120L),
        releaseMillis = obj.optLong("releaseMillis", 450L),
    ).sanitized()
}

/**
 * 实时预览期预计算的 BGM 增益包络（步长 [stepMillis]，增益范围 `[0f..1f]`）。
 */
class DuckingEnvelope(
    val stepMillis: Long,
    val gains: FloatArray,
) {
    val isEmpty: Boolean get() = gains.isEmpty()

    /** 在全局时间 [globalMillis] 线性插值采样 BGM 增益倍率。 */
    fun sampleAt(globalMillis: Long): Float {
        if (gains.isEmpty()) return 1f
        if (gains.size == 1 || stepMillis <= 0L || globalMillis <= 0L) {
            return gains[0].coerceIn(0f, 1f)
        }
        val pos = globalMillis.toDouble() / stepMillis.toDouble()
        val idx = floor(pos).toInt()
        if (idx >= gains.lastIndex) {
            return gains[gains.lastIndex].coerceIn(0f, 1f)
        }
        val frac = (pos - idx.toDouble()).toFloat().coerceIn(0f, 1f)
        val g0 = gains[idx].coerceIn(0f, 1f)
        val g1 = gains[idx + 1].coerceIn(0f, 1f)
        return (g0 + (g1 - g0) * frac).coerceIn(0f, 1f)
    }

    companion object {
        val UNITY = DuckingEnvelope(DEFAULT_DUCKING_STEP_MILLIS, FloatArray(0))
    }
}

/**
 * 自动闪避预览包络计算与 FFmpeg 干湿并联侧链滤镜构造器。
 */
object AudioDuckingEngine {

    /**
     * 基于主轨全局分桶人声峰值回调计算预览增益包络。
     *
     * 采用一阶指数攻放平滑（3τ 约 95% 抵达目标增益），确保压低与抬回自然柔和无咔嗒声。
     */
    fun computePreviewEnvelope(
        totalDurationMillis: Long,
        ducking: ClipAudioDucking,
        mainVoicePeaksAtGlobalBucket: (bucketStartMs: Long, bucketEndMs: Long) -> Float,
        stepMillis: Long = DEFAULT_DUCKING_STEP_MILLIS,
    ): DuckingEnvelope {
        val safeStep = stepMillis.coerceAtLeast(10L)
        if (totalDurationMillis <= 0L) return DuckingEnvelope(safeStep, FloatArray(0))
        val clean = ducking.sanitized()
        val count = (((totalDurationMillis + safeStep - 1L) / safeStep).toInt() + 1).coerceAtLeast(1)
        if (!clean.enabled || clean.duckToVolume >= 0.999f) {
            return DuckingEnvelope(safeStep, FloatArray(count) { 1f })
        }

        val threshold = clean.thresholdLinear()
        val duckFloor = clean.duckToVolume.toDouble()
        val dt = safeStep.toDouble()
        // 3τ 对应 ~95% 阶跃响应，使 attackMillis / releaseMillis 直观贴合听感建立与恢复时长
        val attackAlpha = (1.0 - exp(-3.0 * dt / clean.attackMillis.toDouble())).coerceIn(0.0, 1.0)
        val releaseAlpha = (1.0 - exp(-3.0 * dt / clean.releaseMillis.toDouble())).coerceIn(0.0, 1.0)

        val gains = FloatArray(count)
        var current = 1.0
        for (i in 0 until count) {
            val bucketStart = i.toLong() * safeStep
            val bucketEnd = bucketStart + safeStep
            val rawPeak = mainVoicePeaksAtGlobalBucket(bucketStart, bucketEnd)
            val peak = if (rawPeak.isFinite()) rawPeak.toDouble().coerceIn(0.0, 1.0) else 0.0
            val target = if (peak >= threshold) duckFloor else 1.0
            val alpha = if (target < current) attackAlpha else releaseAlpha
            current += (target - current) * alpha
            gains[i] = current.toFloat().coerceIn(clean.duckToVolume, 1f)
        }
        return DuckingEnvelope(stepMillis = safeStep, gains = gains)
    }

    /**
     * 构造 FFmpeg 干湿并联侧链闪避滤镜链：
     * `asplit=2 → (干路 volume=floor) + (湿路 volume=(1-floor) → sidechaincompress) → amix(normalize=0)`。
     *
     * 无人声时两路叠加精确等于 `floor + (1 - floor) = 1.0`；强人声时湿路被压缩趋零，干路严格守住 `duckToVolume` 底线。
     */
    fun buildFfmpegDryWetSidechainFilter(
        bgmBusLabel: String,
        sidechainLabel: String,
        outLabel: String,
        ducking: ClipAudioDucking,
        idSuffix: String,
    ): String {
        val clean = ducking.sanitized()
        val bgm = normalizePadLabel(bgmBusLabel, "bgm")
        val sc = normalizePadLabel(sidechainLabel, "sc")
        val out = normalizePadLabel(outLabel, "bgm_ducked")
        val suffix = sanitizeIdSuffix(idSuffix)

        if (!clean.enabled || clean.duckToVolume >= 0.999f) {
            return "${sc}anullsink;${bgm}anull$out"
        }

        val floor = clean.duckToVolume.toDouble().coerceIn(0.0, 1.0)
        val wet = (1.0 - floor).coerceIn(0.0, 1.0)
        val threshold = clean.thresholdLinear().coerceIn(0.001, 1.0)

        val dryIn = "[duck_dry_in_$suffix]"
        val wetIn = "[duck_wet_in_$suffix]"
        val dryOut = "[duck_dry_out_$suffix]"
        val wetPre = "[duck_wet_pre_$suffix]"
        val wetOut = "[duck_wet_out_$suffix]"

        val floorArg = formatFilterNum(floor)
        val wetArg = formatFilterNum(wet)
        val threshArg = formatFilterNum(threshold)
        val attackArg = formatFilterNum(clean.attackMillis.toDouble())
        val releaseArg = formatFilterNum(clean.releaseMillis.toDouble())

        return listOf(
            "${bgm}asplit=2$dryIn$wetIn",
            "${dryIn}volume=$floorArg$dryOut",
            "${wetIn}volume=$wetArg$wetPre",
            "${wetPre}${sc}sidechaincompress=threshold=$threshArg:ratio=20:attack=$attackArg:release=$releaseArg:knee=2.8284:makeup=1:detection=rms:link=average$wetOut",
            "${dryOut}${wetOut}amix=inputs=2:duration=first:dropout_transition=0:normalize=0$out",
        ).joinToString(";")
    }

    private fun normalizePadLabel(raw: String, fallback: String): String {
        val stripped = raw.trim().removePrefix("[").removeSuffix("]").trim()
        val safe = stripped.ifEmpty { fallback }
        return "[$safe]"
    }

    private fun sanitizeIdSuffix(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_]"), "_")
        return cleaned.ifEmpty { "0" }
    }

    private fun formatFilterNum(value: Double): String {
        if (!value.isFinite() || abs(value) < 1e-9) return "0"
        val raw = String.format(Locale.US, "%.4f", value).trimEnd('0')
        return if (raw.endsWith('.')) "${raw}0" else raw
    }
}
