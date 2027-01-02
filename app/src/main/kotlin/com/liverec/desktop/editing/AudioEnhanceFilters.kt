package com.liverec.desktop.editing

import org.json.JSONObject
import java.util.Locale

/** 人声降噪强度档位。 */
enum class VocalDenoiseLevel(val key: String, val labelZh: String) {
    OFF("off", "关闭"),
    LIGHT("light", "轻度"),
    MEDIUM("medium", "中度"),
    STRONG("strong", "强力");

    companion object {
        fun fromKey(key: String?): VocalDenoiseLevel {
            val clean = key?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return OFF
            return entries.firstOrNull {
                it.key.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: OFF
        }
    }
}

/** 目标响度标准化档位（LUFS）。 */
enum class LoudnessTarget(val key: String, val labelZh: String, val targetI: Int?) {
    OFF("off", "关闭", null),
    LUFS_14("lufs_14", "-14 LUFS", -14),
    LUFS_16("lufs_16", "-16 LUFS", -16);

    companion object {
        fun fromKey(key: String?): LoudnessTarget {
            val clean = key?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return OFF
            return when (clean) {
                "-14", "-14 lufs", "lufs14" -> LUFS_14
                "-16", "-16 lufs", "lufs16" -> LUFS_16
                else -> entries.firstOrNull {
                    it.key.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
                } ?: OFF
            }
        }
    }
}

/**
 * 片段音频增强配置（人声降噪、人声清晰化、响度均衡）。
 * 默认全部关闭，导出与实时预览共享同一份语义，空配置不落盘以兼容既有草稿。
 */
data class ClipAudioEnhance(
    val denoise: VocalDenoiseLevel = VocalDenoiseLevel.OFF,
    val vocalEnhance: Boolean = false,
    val loudness: LoudnessTarget = LoudnessTarget.OFF,
) {
    val isDefault: Boolean
        get() = denoise == VocalDenoiseLevel.OFF && !vocalEnhance && loudness == LoudnessTarget.OFF

    fun sanitized(): ClipAudioEnhance = this
}

private const val KEY_AUDIO_DENOISE = "denoise"
private const val KEY_AUDIO_VOCAL_ENHANCE = "vocalEnhance"
private const val KEY_AUDIO_LOUDNESS = "loudness"

/** 将音频增强配置编码为 JSON；处于默认全关状态时返回 `null` 以保持历史草稿简洁。 */
fun encodeAudioEnhance(raw: ClipAudioEnhance): JSONObject? {
    val clean = raw.sanitized()
    if (clean.isDefault) return null
    val obj = JSONObject()
    if (clean.denoise != VocalDenoiseLevel.OFF) {
        obj.put(KEY_AUDIO_DENOISE, clean.denoise.key)
    }
    if (clean.vocalEnhance) {
        obj.put(KEY_AUDIO_VOCAL_ENHANCE, true)
    }
    if (clean.loudness != LoudnessTarget.OFF) {
        obj.put(KEY_AUDIO_LOUDNESS, clean.loudness.key)
    }
    return obj
}

/** 从 JSON 解析音频增强配置；缺省或字段异常时安全回落默认值。 */
fun decodeAudioEnhance(obj: JSONObject?): ClipAudioEnhance {
    if (obj == null) return ClipAudioEnhance()
    return ClipAudioEnhance(
        denoise = VocalDenoiseLevel.fromKey(obj.optString(KEY_AUDIO_DENOISE, null)),
        vocalEnhance = obj.optBoolean(KEY_AUDIO_VOCAL_ENHANCE, false),
        loudness = LoudnessTarget.fromKey(obj.optString(KEY_AUDIO_LOUDNESS, null)),
    ).sanitized()
}

/**
 * FFmpeg 导出与 `libmpv` 实时监听的音频增强滤镜链构造器。
 *
 * 约定：
 * - 降噪与人声清晰化步骤在导出和实时预览间保持 **100% 一致**；
 * - 导出响度均衡采用广播级 EBU R128 `loudnorm`，并在其后紧跟 `aresample=48000` 与
 *   `aformat=sample_fmts=fltp:channel_layouts=stereo`（避免 `loudnorm` 内部 192kHz 重采样污染后续混音/编码）；
 * - 实时预览响度均衡改用低延迟 `dynaudnorm`，保证拖动监听零卡顿。
 */
object AudioEnhanceFilters {

    private val VOCAL_ENHANCE_STEPS: List<String> = listOf(
        "equalizer=f=250:t=q:w=1.2:g=-2.5",
        "equalizer=f=3000:t=q:w=1.1:g=3.2",
        "equalizer=f=8000:t=q:w=0.9:g=1.8",
        "acompressor=threshold=-18dB:ratio=3:attack=12:release=140:makeup=2",
    )

    /** 构造 FFmpeg 成片导出滤镜步骤列表（按处理顺序：降噪 → 人声清晰化 → 响度均衡）。 */
    fun buildExportFilterSteps(enhance: ClipAudioEnhance): List<String> {
        val clean = enhance.sanitized()
        if (clean.isDefault) return emptyList()
        val steps = ArrayList<String>(10)
        appendCommonSteps(clean, steps)
        val targetI = clean.loudness.targetI
        if (targetI != null) {
            steps.add("loudnorm=I=$targetI:TP=-1.5:LRA=11")
            steps.add("aresample=48000")
            steps.add("aformat=sample_fmts=fltp:channel_layouts=stereo")
        }
        return steps
    }

    /** 构造实时预览监听滤镜步骤列表（降噪与人声清晰化与导出完全一致，响度均衡采用低延迟 `dynaudnorm`）。 */
    fun buildLivePreviewFilterSteps(enhance: ClipAudioEnhance): List<String> {
        val clean = enhance.sanitized()
        if (clean.isDefault) return emptyList()
        val steps = ArrayList<String>(8)
        appendCommonSteps(clean, steps)
        when (clean.loudness) {
            LoudnessTarget.OFF -> Unit
            LoudnessTarget.LUFS_14 -> steps.add("dynaudnorm=f=150:g=7:p=0.89:m=10:r=0.35")
            LoudnessTarget.LUFS_16 -> steps.add("dynaudnorm=f=150:g=7:p=0.79:m=8:r=0.28")
        }
        return steps
    }

    /** 以逗号拼接实时预览滤镜步骤，直接提供给 `libmpv` `af` 属性；默认全关时返回空串。 */
    fun buildMpvLavfiSpec(enhance: ClipAudioEnhance): String =
        buildLivePreviewFilterSteps(enhance).joinToString(",")

    private fun appendCommonSteps(enhance: ClipAudioEnhance, out: MutableList<String>) {
        when (enhance.denoise) {
            VocalDenoiseLevel.OFF -> Unit
            VocalDenoiseLevel.LIGHT -> {
                out.add("highpass=f=75")
                out.add("lowpass=f=16000")
                out.add("afftdn=nr=10:nf=-34:tn=1")
            }
            VocalDenoiseLevel.MEDIUM -> {
                out.add("highpass=f=85")
                out.add("lowpass=f=14500")
                out.add("afftdn=nr=18:nf=-28:tn=1")
            }
            VocalDenoiseLevel.STRONG -> {
                out.add("highpass=f=100")
                out.add("lowpass=f=12500")
                out.add("afftdn=nr=26:nf=-24:tn=1")
            }
        }
        if (enhance.vocalEnhance) {
            out.addAll(VOCAL_ENHANCE_STEPS)
        }
    }
}
