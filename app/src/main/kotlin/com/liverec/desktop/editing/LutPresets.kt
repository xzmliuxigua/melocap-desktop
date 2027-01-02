package com.liverec.desktop.editing

import com.liverec.desktop.core.AtomicFiles
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 标准 Iridas `.cube` 3D LUT 数据结构。
 *
 * [rgb] 按 Iridas 规范排列：R 变化最快、G 次之、B 最慢，
 * 即网格点 `(r, g, b)` 的通道起点为 `((b * size + g) * size + r) * 3`。
 */
data class Lut3D(
    val size: Int,
    val title: String,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val rgb: FloatArray,
) {
    init {
        require(size in MIN_LUT_SIZE..MAX_LUT_SIZE) {
            "3D LUT 维度必须位于 $MIN_LUT_SIZE..$MAX_LUT_SIZE，实际：$size"
        }
        require(domainMin.size == 3) { "domainMin 长度必须为 3" }
        require(domainMax.size == 3) { "domainMax 长度必须为 3" }
        val expected = size * size * size * 3
        require(rgb.size == expected) {
            "3D LUT 数据长度不匹配：期望 $expected，实际 ${rgb.size}"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Lut3D) return false
        return size == other.size &&
            title == other.title &&
            domainMin.contentEquals(other.domainMin) &&
            domainMax.contentEquals(other.domainMax) &&
            rgb.contentEquals(other.rgb)
    }

    override fun hashCode(): Int {
        var result = size
        result = 31 * result + title.hashCode()
        result = 31 * result + domainMin.contentHashCode()
        result = 31 * result + domainMax.contentHashCode()
        result = 31 * result + rgb.contentHashCode()
        return result
    }

    companion object {
        const val MIN_LUT_SIZE = 2
        const val MAX_LUT_SIZE = 65
        const val DEFAULT_LUT_SIZE = 17
    }
}

/** 内置滤镜预设元数据。 */
data class BuiltInFilterPreset(
    val id: String,
    val labelZh: String,
    val category: String,
)

/**
 * 3D LUT 预设生成、`.cube` 读写、纯 Kotlin 三线性采样以及 Skia GPU/光栅 SkSL 着色器滤镜构建器。
 */
object LutPresets {

    private const val MAX_CUBE_FILE_BYTES = 32L * 1024L * 1024L

    val all: List<BuiltInFilterPreset> = listOf(
        BuiltInFilterPreset("cinematic_teal_orange", "电影青橙", "电影"),
        BuiltInFilterPreset("film_kodak", "柯达胶片", "胶片"),
        BuiltInFilterPreset("live_bright", "直播通透", "人像直播"),
        BuiltInFilterPreset("anime_vivid", "动漫鲜活", "二次元"),
        BuiltInFilterPreset("fresh_jp", "日系清新", "日系"),
        BuiltInFilterPreset("cyber_cool", "冷调赛博", "赛博"),
        BuiltInFilterPreset("vintage_warm", "复古暖调", "复古"),
        BuiltInFilterPreset("bw_contrast", "高反差黑白", "黑白"),
    )

    private val presetById: Map<String, BuiltInFilterPreset> = all.associateBy { it.id }
    private val presetCache = ConcurrentHashMap<Pair<String, Int>, Lut3D>()

    /**
     * 标准 Skia SkSL 3D LUT 三线性采样着色器。
     *
     * `lutTex` 为宽 `N*N` × 高 `N` 的 RGBA 2D 纹理：第 `b` 层切片占据
     * `x ∈ [b*N .. b*N + N - 1]`、`y ∈ [0 .. N - 1]`。通过 texel 中心偏移 `+0.5`
     * 与 `SamplingMode.LINEAR` 避免相邻 B 切片串色，同时对预乘 alpha 先反预乘再回乘。
     */
    const val SKSL_LUT3D_SHADER: String = """
uniform shader content;
uniform shader lutTex;
uniform float lutSize;
uniform float intensity;

half4 main(vec2 coord) {
    half4 src = content.eval(coord);
    float a = float(src.a);
    if (a <= 0.0001) {
        return src;
    }
    vec3 rgb = clamp(vec3(src.rgb) / a, 0.0, 1.0);
    float maxIdx = max(lutSize - 1.0, 1.0);
    float rCoord = rgb.r * maxIdx;
    float gCoord = rgb.g * maxIdx;
    float bCoord = rgb.b * maxIdx;
    float b0 = floor(bCoord);
    float b1 = min(b0 + 1.0, maxIdx);
    float bFrac = bCoord - b0;
    float y = gCoord + 0.5;
    vec3 c0 = vec3(lutTex.eval(vec2(b0 * lutSize + rCoord + 0.5, y)).rgb);
    vec3 c1 = vec3(lutTex.eval(vec2(b1 * lutSize + rCoord + 0.5, y)).rgb);
    vec3 mapped = mix(c0, c1, bFrac);
    vec3 finalRgb = clamp(mix(rgb, mapped, clamp(intensity, 0.0, 1.0)), 0.0, 1.0);
    return half4(finalRgb * a, a);
}
"""

    private val lutRuntimeEffect: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(SKSL_LUT3D_SHADER) }.getOrNull()
    }

    /** 检查当前运行环境的 Skia 是否支持 3D LUT SkSL 着色器。 */
    fun isSkiaLutSupported(): Boolean = lutRuntimeEffect != null

    fun findPreset(id: String?): BuiltInFilterPreset? {
        val key = id?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return presetById[key]
    }

    /** 生成恒等 3D LUT（输出等于输入）。 */
    fun identityLut(size: Int = Lut3D.DEFAULT_LUT_SIZE, title: String = "Identity"): Lut3D {
        require(size in Lut3D.MIN_LUT_SIZE..Lut3D.MAX_LUT_SIZE) {
            "LUT 维度越界：$size"
        }
        val rgb = FloatArray(size * size * size * 3)
        val denom = (size - 1).toFloat()
        var offset = 0
        for (b in 0 until size) {
            val bf = b / denom
            for (g in 0 until size) {
                val gf = g / denom
                for (r in 0 until size) {
                    rgb[offset++] = r / denom
                    rgb[offset++] = gf
                    rgb[offset++] = bf
                }
            }
        }
        return Lut3D(
            size = size,
            title = title,
            domainMin = floatArrayOf(0f, 0f, 0f),
            domainMax = floatArrayOf(1f, 1f, 1f),
            rgb = rgb,
        )
    }

    /**
     * 生成指定内置滤镜预设的 3D LUT（带缓存复用）。
     * 未知预设返回 `null`；所有通道值严格夹在 `[0f, 1f]`。
     */
    fun generatePresetLut(presetId: String, size: Int = Lut3D.DEFAULT_LUT_SIZE): Lut3D? {
        val preset = findPreset(presetId) ?: return null
        require(size in Lut3D.MIN_LUT_SIZE..Lut3D.MAX_LUT_SIZE) {
            "LUT 维度必须位于 ${Lut3D.MIN_LUT_SIZE}..${Lut3D.MAX_LUT_SIZE}，实际：$size"
        }
        return presetCache.computeIfAbsent(preset.id to size) {
            buildPresetLut(preset, size)
        }
    }

    private fun buildPresetLut(preset: BuiltInFilterPreset, size: Int): Lut3D {
        val rgb = FloatArray(size * size * size * 3)
        val denom = (size - 1).toFloat()
        val scratch = FloatArray(3)
        var offset = 0
        for (b in 0 until size) {
            val bf = b / denom
            for (g in 0 until size) {
                val gf = g / denom
                for (r in 0 until size) {
                    val rf = r / denom
                    transformPresetColor(preset.id, rf, gf, bf, scratch)
                    rgb[offset++] = clamp01(scratch[0])
                    rgb[offset++] = clamp01(scratch[1])
                    rgb[offset++] = clamp01(scratch[2])
                }
            }
        }
        return Lut3D(
            size = size,
            title = preset.id,
            domainMin = floatArrayOf(0f, 0f, 0f),
            domainMax = floatArrayOf(1f, 1f, 1f),
            rgb = rgb,
        )
    }

    private fun transformPresetColor(presetId: String, rIn: Float, gIn: Float, bIn: Float, out: FloatArray) {
        when (presetId) {
            "cinematic_teal_orange" -> {
                // 电影青橙：暗部推青蓝、高光推暖橙、温和电影 S 曲线 + 轻微黑位抬升与高光柔滚
                var r = sCurve(rIn, 0.24f)
                var g = sCurve(gIn, 0.20f)
                var b = sCurve(bIn, 0.22f)
                val lum = rec709Luma(r, g, b)
                val shadowW = smoothstep(0.60f, 0.05f, lum)
                val highlightW = smoothstep(0.35f, 0.92f, lum)
                r += -0.095f * shadowW + 0.115f * highlightW
                g += 0.030f * shadowW + 0.035f * highlightW
                b += 0.105f * shadowW - 0.125f * highlightW
                val (vr, vg, vb) = applyProtectedVibrance(r, g, b, 0.16f)
                out[0] = liftBlackAndRollHighlight(vr, 0.022f, 0.975f)
                out[1] = liftBlackAndRollHighlight(vg, 0.026f, 0.972f)
                out[2] = liftBlackAndRollHighlight(vb, 0.032f, 0.960f)
            }

            "film_kodak" -> {
                // 柯达胶片：经典胶片抬黑、暖金中高调、深阴影微青绿、温和饱和与高光肩部压缩
                var r = sCurve(rIn, 0.16f)
                var g = sCurve(gIn, 0.14f)
                var b = sCurve(bIn, 0.12f)
                val lum = rec709Luma(r, g, b)
                val shadowW = smoothstep(0.45f, 0.0f, lum)
                val midW = (1f - abs(lum - 0.52f) * 2f).coerceIn(0f, 1f)
                val highW = smoothstep(0.55f, 1.0f, lum)
                r += -0.015f * shadowW + 0.068f * midW + 0.052f * highW
                g += 0.018f * shadowW + 0.024f * midW + 0.026f * highW
                b += 0.024f * shadowW - 0.048f * midW - 0.072f * highW
                val (sr, sg, sb) = applySaturation(r, g, b, 0.92f)
                out[0] = liftBlackAndRollHighlight(sr, 0.042f, 0.955f)
                out[1] = liftBlackAndRollHighlight(sg, 0.040f, 0.950f)
                out[2] = liftBlackAndRollHighlight(sb, 0.046f, 0.925f)
            }

            "live_bright" -> {
                // 直播通透：提亮暗部与中灰、柔和清透微反差、肤色友好清白润色、保护高光不过曝
                var r = liftGamma(rIn, 0.87f)
                var g = liftGamma(gIn, 0.88f)
                var b = liftGamma(bIn, 0.86f)
                r = sCurve(r, 0.12f)
                g = sCurve(g, 0.12f)
                b = sCurve(b, 0.11f)
                val lum = rec709Luma(r, g, b)
                val skinLike = ((r - b).coerceIn(0f, 0.45f) * smoothstep(0.20f, 0.75f, lum)).coerceIn(0f, 1f)
                r += 0.026f + 0.032f * skinLike
                g += 0.022f + 0.014f * skinLike
                b += 0.034f - 0.012f * skinLike
                val (vr, vg, vb) = applyProtectedVibrance(r, g, b, 0.12f)
                out[0] = highlightRollOff(vr, 0.985f)
                out[1] = highlightRollOff(vg, 0.985f)
                out[2] = highlightRollOff(vb, 0.990f)
            }

            "anime_vivid" -> {
                // 动漫鲜活：饱满清亮的高饱和二次元调色、通透天空青蓝与鲜明红粉、强饱和防溢保护
                var r = sCurve(rIn, 0.28f)
                var g = sCurve(gIn, 0.24f)
                var b = sCurve(bIn, 0.26f)
                val (vr, vg, vb) = applyProtectedVibrance(r, g, b, 0.42f)
                val (sr, sg, sb) = applySaturation(vr, vg, vb, 1.18f)
                val lum = rec709Luma(sr, sg, sb)
                val highW = smoothstep(0.55f, 1.0f, lum)
                out[0] = clamp01(sr * 1.03f + 0.022f * highW)
                out[1] = clamp01(sg * 1.02f + 0.015f * highW)
                out[2] = clamp01(sb * 1.06f + 0.030f * highW)
            }

            "fresh_jp" -> {
                // 日系清新：空气感低反差、明亮通透浅阴影、微青薄荷空气色调、轻柔去饱和
                var r = liftGamma(rIn, 0.90f)
                var g = liftGamma(gIn, 0.88f)
                var b = liftGamma(bIn, 0.85f)
                val (sr, sg, sb) = applySaturation(r, g, b, 0.83f)
                val lum = rec709Luma(sr, sg, sb)
                val shadowW = smoothstep(0.55f, 0.0f, lum)
                val highW = smoothstep(0.50f, 1.0f, lum)
                val rr = sr - 0.028f * shadowW - 0.012f * highW
                val gg = sg + 0.024f * shadowW + 0.016f * highW
                val bb = sb + 0.056f * shadowW + 0.034f * highW
                out[0] = liftBlackAndRollHighlight(rr, 0.055f, 0.965f)
                out[1] = liftBlackAndRollHighlight(gg, 0.068f, 0.978f)
                out[2] = liftBlackAndRollHighlight(bb, 0.082f, 0.990f)
            }

            "cyber_cool" -> {
                // 冷调赛博：深靛青阴影 + 霓虹洋红/电紫高光分离 + 锐利暗夜对比
                var r = sCurve(rIn, 0.34f)
                var g = sCurve(gIn, 0.30f)
                var b = sCurve(bIn, 0.32f)
                val lum = rec709Luma(r, g, b)
                val shadowW = smoothstep(0.55f, 0.0f, lum)
                val highW = smoothstep(0.48f, 0.96f, lum)
                r += -0.105f * shadowW + 0.135f * highW
                g += 0.022f * shadowW - 0.055f * highW
                b += 0.155f * shadowW + 0.115f * highW
                val (vr, vg, vb) = applyProtectedVibrance(r, g, b, 0.28f)
                out[0] = liftBlackAndRollHighlight(vr, 0.015f, 0.985f)
                out[1] = liftBlackAndRollHighlight(vg, 0.020f, 0.965f)
                out[2] = liftBlackAndRollHighlight(vb, 0.045f, 0.995f)
            }

            "vintage_warm" -> {
                // 复古暖调：褪色暖棕黑位、怀旧琥珀中调、柔压高光、大幅收敛冷蓝
                var r = sCurve(rIn, 0.12f)
                var g = sCurve(gIn, 0.10f)
                var b = sCurve(bIn, 0.08f)
                val (sr, sg, sb) = applySaturation(r, g, b, 0.72f)
                val lum = rec709Luma(sr, sg, sb)
                val warmR = sr * 1.08f + 0.065f * (1f - lum) + 0.035f
                val warmG = sg * 1.01f + 0.032f * (1f - lum) + 0.015f
                val warmB = sb * 0.80f + 0.018f * (1f - lum) - 0.032f
                out[0] = liftBlackAndRollHighlight(warmR, 0.055f, 0.945f)
                out[1] = liftBlackAndRollHighlight(warmG, 0.042f, 0.915f)
                out[2] = liftBlackAndRollHighlight(warmB, 0.028f, 0.845f)
            }

            "bw_contrast" -> {
                // 高反差黑白：模拟经典红镜胶片黑白权重（肤色通透、天空深邃）+ 强 S 曲线反差
                val mono = clamp01(0.36f * rIn + 0.52f * gIn + 0.12f * bIn)
                val contrasted = sCurve(mono, 0.52f)
                val finalMono = liftBlackAndRollHighlight(contrasted, 0.008f, 0.992f)
                out[0] = finalMono
                out[1] = finalMono
                out[2] = finalMono
            }

            else -> {
                out[0] = rIn
                out[1] = gIn
                out[2] = bIn
            }
        }
    }

    /**
     * 解析标准 Iridas `.cube` 文本。
     * 支持 `TITLE`、`LUT_3D_SIZE`（2..65）、`DOMAIN_MIN`、`DOMAIN_MAX`、空行与 `#` 注释。
     */
    fun parseCube(text: String, fallbackTitle: String = "Custom LUT"): Lut3D {
        val cleaned = text.removePrefix("\uFEFF")
        var title = fallbackTitle.trim().ifEmpty { "Custom LUT" }
        var size: Int? = null
        var has1D = false
        val domainMin = floatArrayOf(0f, 0f, 0f)
        val domainMax = floatArrayOf(1f, 1f, 1f)
        var rgb: FloatArray? = null
        var valueCursor = 0
        val pendingValues = ArrayList<Float>()

        val lines = cleaned.lineSequence()
        var lineNumber = 0
        for (rawLine in lines) {
            lineNumber++
            val hashIdx = rawLine.indexOf('#')
            val effective = (if (hashIdx >= 0) rawLine.substring(0, hashIdx) else rawLine).trim()
            if (effective.isEmpty()) continue

            val upper = effective.uppercase(Locale.ROOT)
            when {
                upper.startsWith("TITLE") && (effective.length == 5 || effective[5].isWhitespace()) -> {
                    val rawTitle = effective.substring(5).trim()
                    val unquoted = if (rawTitle.length >= 2 && rawTitle.startsWith("\"") && rawTitle.endsWith("\"")) {
                        rawTitle.substring(1, rawTitle.length - 1)
                    } else {
                        rawTitle
                    }
                    if (unquoted.isNotBlank()) title = unquoted.trim()
                }

                upper.startsWith("LUT_3D_SIZE") && (effective.length == 11 || effective[11].isWhitespace()) -> {
                    val tokens = effective.split(WHITESPACE_REGEX)
                    require(tokens.size == 2) { "第 $lineNumber 行 LUT_3D_SIZE 格式错误：$effective" }
                    val parsedSize = tokens[1].toIntOrNull()
                        ?: throw IllegalArgumentException("第 $lineNumber 行 LUT_3D_SIZE 不是整数：${tokens[1]}")
                    require(parsedSize in Lut3D.MIN_LUT_SIZE..Lut3D.MAX_LUT_SIZE) {
                        "第 $lineNumber 行 LUT_3D_SIZE 超出支持范围 ${Lut3D.MIN_LUT_SIZE}..${Lut3D.MAX_LUT_SIZE}：$parsedSize"
                    }
                    size = parsedSize
                    if (rgb == null) {
                        rgb = FloatArray(parsedSize * parsedSize * parsedSize * 3)
                        if (pendingValues.isNotEmpty()) {
                            require(pendingValues.size <= rgb.size) {
                                "LUT 数据点数超出 ${parsedSize}³"
                            }
                            for (v in pendingValues) rgb[valueCursor++] = v
                            pendingValues.clear()
                        }
                    }
                }

                upper.startsWith("LUT_1D_SIZE") && (effective.length == 11 || effective[11].isWhitespace()) -> {
                    has1D = true
                }

                upper.startsWith("DOMAIN_MIN") && (effective.length == 10 || effective[10].isWhitespace()) -> {
                    parseTriplet(effective.substring(10).trim(), lineNumber, "DOMAIN_MIN", domainMin)
                }

                upper.startsWith("DOMAIN_MAX") && (effective.length == 10 || effective[10].isWhitespace()) -> {
                    parseTriplet(effective.substring(10).trim(), lineNumber, "DOMAIN_MAX", domainMax)
                }

                upper.startsWith("LUT_3D_INPUT_RANGE") || upper.startsWith("LUT_1D_INPUT_RANGE") -> {
                    // 忽略部分工具生成的扩展元数据头
                }

                else -> {
                    val tokens = effective.split(WHITESPACE_REGEX)
                    require(tokens.size == 3) {
                        "第 $lineNumber 行无法解析为 RGB 三元组：$effective"
                    }
                    val r = tokens[0].toFloatOrNull()
                    val g = tokens[1].toFloatOrNull()
                    val b = tokens[2].toFloatOrNull()
                    require(r != null && g != null && b != null && r.isFinite() && g.isFinite() && b.isFinite()) {
                        "第 $lineNumber 行包含非法浮点值：$effective"
                    }
                    val target = rgb
                    if (target != null) {
                        require(valueCursor + 3 <= target.size) {
                            "第 $lineNumber 行起数据点数超出 LUT_3D_SIZE=$size 预期长度"
                        }
                        target[valueCursor++] = r
                        target[valueCursor++] = g
                        target[valueCursor++] = b
                    } else {
                        pendingValues.add(r)
                        pendingValues.add(g)
                        pendingValues.add(b)
                    }
                }
            }
        }

        val resolvedSize = size ?: throw IllegalArgumentException(
            if (has1D) "暂不支持纯 1D LUT，请导入包含 LUT_3D_SIZE 的 3D .cube 文件"
            else "缺少 LUT_3D_SIZE 声明",
        )
        for (c in 0..2) {
            require(domainMax[c] > domainMin[c]) {
                "DOMAIN_MAX[$c] (${domainMax[c]}) 必须大于 DOMAIN_MIN[$c] (${domainMin[c]})"
            }
        }
        val finalRgb = rgb ?: throw IllegalArgumentException("未读取到 3D LUT 数据")
        val expectedFloats = resolvedSize * resolvedSize * resolvedSize * 3
        require(valueCursor == expectedFloats) {
            "3D LUT 数据点数量不完整：期望 ${expectedFloats / 3} 行，实际 ${valueCursor / 3} 行"
        }
        return Lut3D(
            size = resolvedSize,
            title = title,
            domainMin = domainMin,
            domainMax = domainMax,
            rgb = finalRgb,
        )
    }

    /** 从磁盘读取并解析 `.cube` 文件；不存在、超长或格式损坏时返回 `null`。 */
    fun parseCubeFile(file: File): Lut3D? {
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L || len > MAX_CUBE_FILE_BYTES) return null
        return runCatching {
            val fallbackTitle = file.nameWithoutExtension.ifBlank { "Custom LUT" }
            parseCube(file.readText(Charsets.UTF_8), fallbackTitle = fallbackTitle)
        }.getOrNull()
    }

    /**
     * 将 [lut] 按 [intensity] (`0..1`) 与恒等网格线性融合，便于导出时直喂 FFmpeg `lut3d`
     * 而免去 `split + blend` 额外显存/滤镜开销。
     */
    fun blendWithIdentity(lut: Lut3D, intensity: Float): Lut3D {
        val alpha = if (intensity.isFinite()) intensity.coerceIn(0f, 1f) else 1f
        val size = lut.size
        val denom = (size - 1).toFloat()
        val out = FloatArray(lut.rgb.size)
        val minR = lut.domainMin[0]
        val minG = lut.domainMin[1]
        val minB = lut.domainMin[2]
        val spanR = lut.domainMax[0] - minR
        val spanG = lut.domainMax[1] - minG
        val spanB = lut.domainMax[2] - minB
        var offset = 0
        for (b in 0 until size) {
            val idB = minB + (b / denom) * spanB
            for (g in 0 until size) {
                val idG = minG + (g / denom) * spanG
                for (r in 0 until size) {
                    val idR = minR + (r / denom) * spanR
                    out[offset] = clamp01(idR + (lut.rgb[offset] - idR) * alpha)
                    offset++
                    out[offset] = clamp01(idG + (lut.rgb[offset] - idG) * alpha)
                    offset++
                    out[offset] = clamp01(idB + (lut.rgb[offset] - idB) * alpha)
                    offset++
                }
            }
        }
        return Lut3D(
            size = size,
            title = lut.title,
            domainMin = lut.domainMin.copyOf(),
            domainMax = lut.domainMax.copyOf(),
            rgb = out,
        )
    }

    /**
     * 将 [lut]（可选融合 [intensity]）写出为纯 ASCII 标准 `.cube` 文件（`Locale.US` 6 位小数，原子落盘）。
     */
    fun writeCubeFile(lut: Lut3D, target: File, intensity: Float = 1f) {
        val alpha = if (intensity.isFinite()) intensity.coerceIn(0f, 1f) else 1f
        val effective = if (alpha < 0.9999f) blendWithIdentity(lut, alpha) else lut
        val safeTitle = sanitizeAsciiTitle(effective.title)
        val count = effective.size * effective.size * effective.size
        val sb = StringBuilder(128 + count * 30)
        sb.append("TITLE \"").append(safeTitle).append("\"\n")
        sb.append(
            String.format(
                Locale.US,
                "DOMAIN_MIN %.6f %.6f %.6f\n",
                effective.domainMin[0],
                effective.domainMin[1],
                effective.domainMin[2],
            ),
        )
        sb.append(
            String.format(
                Locale.US,
                "DOMAIN_MAX %.6f %.6f %.6f\n",
                effective.domainMax[0],
                effective.domainMax[1],
                effective.domainMax[2],
            ),
        )
        sb.append("LUT_3D_SIZE ").append(effective.size).append('\n')
        var offset = 0
        for (i in 0 until count) {
            val r = effective.rgb[offset++]
            val g = effective.rgb[offset++]
            val b = effective.rgb[offset++]
            sb.append(String.format(Locale.US, "%.6f %.6f %.6f\n", r, g, b))
        }
        AtomicFiles.writeTextAtomic(target, sb.toString(), charset = Charsets.US_ASCII)
    }

    /**
     * 纯 Kotlin 三线性插值采样（支持 [domainMin]/[domainMax] 归一化与 [intensity] 混合）。
     * 返回长度为 3 的 `[R, G, B]` 浮点数组。
     */
    fun sampleTrilinear(lut: Lut3D, r: Float, g: Float, b: Float, intensity: Float = 1f): FloatArray {
        val alpha = if (intensity.isFinite()) intensity.coerceIn(0f, 1f) else 1f
        val nr = normalizeDomain(r, lut.domainMin[0], lut.domainMax[0])
        val ng = normalizeDomain(g, lut.domainMin[1], lut.domainMax[1])
        val nb = normalizeDomain(b, lut.domainMin[2], lut.domainMax[2])

        val size = lut.size
        val maxIdx = (size - 1).toFloat()
        val rf = nr * maxIdx
        val gf = ng * maxIdx
        val bf = nb * maxIdx

        val r0 = floor(rf).toInt().coerceIn(0, size - 1)
        val g0 = floor(gf).toInt().coerceIn(0, size - 1)
        val b0 = floor(bf).toInt().coerceIn(0, size - 1)
        val r1 = (r0 + 1).coerceAtMost(size - 1)
        val g1 = (g0 + 1).coerceAtMost(size - 1)
        val b1 = (b0 + 1).coerceAtMost(size - 1)

        val dr = rf - r0
        val dg = gf - g0
        val db = bf - b0

        val rgb = lut.rgb
        val i000 = ((b0 * size + g0) * size + r0) * 3
        val i100 = ((b0 * size + g0) * size + r1) * 3
        val i010 = ((b0 * size + g1) * size + r0) * 3
        val i110 = ((b0 * size + g1) * size + r1) * 3
        val i001 = ((b1 * size + g0) * size + r0) * 3
        val i101 = ((b1 * size + g0) * size + r1) * 3
        val i011 = ((b1 * size + g1) * size + r0) * 3
        val i111 = ((b1 * size + g1) * size + r1) * 3

        val out = FloatArray(3)
        val origR = clamp01(r)
        val origG = clamp01(g)
        val origB = clamp01(b)
        val orig = floatArrayOf(origR, origG, origB)

        for (c in 0..2) {
            val c00 = lerp(rgb[i000 + c], rgb[i100 + c], dr)
            val c10 = lerp(rgb[i010 + c], rgb[i110 + c], dr)
            val c01 = lerp(rgb[i001 + c], rgb[i101 + c], dr)
            val c11 = lerp(rgb[i011 + c], rgb[i111 + c], dr)
            val c0 = lerp(c00, c10, dg)
            val c1 = lerp(c01, c11, dg)
            val sampled = lerp(c0, c1, db)
            out[c] = clamp01(lerp(orig[c], sampled, alpha))
        }
        return out
    }

    /**
     * 将 `N×N×N` 3D LUT 打包为宽 `N*N` × 高 `N` 的 `RGBA_8888` 2D 纹理字节数组。
     * 每个 B 切片 `b` 占据 `x ∈ [b*N .. b*N + N - 1]`、`y ∈ [0 .. N - 1]`。
     *
     * @return `Pair(textureWidth, rgbaBytes)`，其中 `textureWidth == lut.size * lut.size`，
     *         高度为 `lut.size`，字节数为 `textureWidth * lut.size * 4`。
     */
    fun buildSkiaLutTextureBytes(lut: Lut3D): Pair<Int, ByteArray> {
        val n = lut.size
        val width = n * n
        val bytes = ByteArray(width * n * 4)
        val rgb = lut.rgb
        for (b in 0 until n) {
            val xBase = b * n
            for (g in 0 until n) {
                val rowBase = g * width
                for (r in 0 until n) {
                    val srcIdx = ((b * n + g) * n + r) * 3
                    val dstIdx = (rowBase + xBase + r) * 4
                    bytes[dstIdx] = floatToByte(rgb[srcIdx])
                    bytes[dstIdx + 1] = floatToByte(rgb[srcIdx + 1])
                    bytes[dstIdx + 2] = floatToByte(rgb[srcIdx + 2])
                    bytes[dstIdx + 3] = 0xFF.toByte()
                }
            }
        }
        return width to bytes
    }

    /**
     * 基于 Skia [RuntimeEffect] + [RuntimeShaderBuilder] + [ImageFilter.makeRuntimeShader]
     * 构建可挂接到 `Paint.imageFilter` 的 3D LUT 滤镜。
     *
     * 内部创建的临时 `lutImage`、`lutShader`、`RuntimeShaderBuilder` 在返回前均安全关闭
     * （Skia 原生引用计数由返回的 [ImageFilter] 接管）；异常或环境不支持时优雅回退 `null`。
     */
    fun createSkiaLutImageFilter(
        lut: Lut3D,
        intensity: Float,
        input: ImageFilter? = null,
    ): ImageFilter? {
        val effect = lutRuntimeEffect ?: return null
        val clampedIntensity = if (intensity.isFinite()) intensity.coerceIn(0f, 1f) else 1f
        return runCatching {
            val (texWidth, texBytes) = buildSkiaLutTextureBytes(lut)
            val info = ImageInfo(texWidth, lut.size, ColorType.RGBA_8888, ColorAlphaType.OPAQUE)
            val lutImage = SkiaImage.makeRaster(info, texBytes, texWidth * 4)
            try {
                val lutShader = lutImage.makeShader(
                    FilterTileMode.CLAMP,
                    FilterTileMode.CLAMP,
                    SamplingMode.LINEAR,
                    null,
                )
                try {
                    val builder = RuntimeShaderBuilder(effect)
                    try {
                        builder.child("lutTex", lutShader)
                        builder.uniform("lutSize", lut.size.toFloat())
                        builder.uniform("intensity", clampedIntensity)
                        ImageFilter.makeRuntimeShader(builder, "content", input)
                    } finally {
                        builder.close()
                    }
                } finally {
                    lutShader.close()
                }
            } finally {
                lutImage.close()
            }
        }.getOrNull()
    }

    // ───────────────────── 内部数学与解析辅助 ─────────────────────

    private val WHITESPACE_REGEX = Regex("\\s+")

    private fun parseTriplet(raw: String, lineNumber: Int, keyword: String, out: FloatArray) {
        val tokens = raw.split(WHITESPACE_REGEX)
        require(tokens.size == 3) { "第 $lineNumber 行 $keyword 需要 3 个浮点值：$raw" }
        for (i in 0..2) {
            val v = tokens[i].toFloatOrNull()
            require(v != null && v.isFinite()) { "第 $lineNumber 行 $keyword 包含非法值：${tokens[i]}" }
            out[i] = v
        }
    }

    private fun sanitizeAsciiTitle(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch.code in 0x20..0x7E && ch != '"') {
                sb.append(ch)
            } else if (ch == '\t') {
                sb.append(' ')
            }
        }
        return sb.toString().trim().ifEmpty { "MeloCap LUT" }
    }

    private fun normalizeDomain(v: Float, minV: Float, maxV: Float): Float {
        if (!v.isFinite()) return 0f
        val span = maxV - minV
        if (span <= 1e-6f) return 0f
        return ((v - minV) / span).coerceIn(0f, 1f)
    }

    private fun clamp01(v: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f

    private fun floatToByte(v: Float): Byte = (clamp01(v) * 255f).roundToInt().coerceIn(0, 255).toByte()

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun rec709Luma(r: Float, g: Float, b: Float): Float =
        0.2126f * r + 0.7152f * g + 0.0722f * b

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val span = edge1 - edge0
        if (abs(span) < 1e-6f) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / span).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun sCurve(x: Float, amount: Float): Float {
        val c = clamp01(x)
        val s = c * c * (3f - 2f * c)
        return clamp01(c + (s - c) * amount)
    }

    private fun liftGamma(x: Float, gamma: Float): Float =
        clamp01(clamp01(x).toDouble().pow(gamma.toDouble()).toFloat())

    private fun liftBlackAndRollHighlight(x: Float, blackFloor: Float, whiteCeiling: Float): Float {
        val c = clamp01(x)
        val rolled = highlightRollOff(c, whiteCeiling)
        return clamp01(blackFloor + rolled * (1f - blackFloor))
    }

    private fun highlightRollOff(x: Float, ceiling: Float): Float {
        val c = clamp01(x)
        if (ceiling >= 0.999f) return c
        val knee = (ceiling - 0.12f).coerceAtLeast(0.5f)
        if (c <= knee) return c
        val excess = (c - knee) / (1f - knee)
        val compressed = 1f - (1f - excess) * (1f - excess)
        return clamp01(knee + compressed * (ceiling - knee))
    }

    private fun applySaturation(r: Float, g: Float, b: Float, factor: Float): Triple<Float, Float, Float> {
        val lum = rec709Luma(r, g, b)
        return Triple(
            lum + (r - lum) * factor,
            lum + (g - lum) * factor,
            lum + (b - lum) * factor,
        )
    }

    /** 饱和度保护型自然鲜艳度：低饱和像素获得更大提振，已高饱和像素自动收敛以防断层溢色。 */
    private fun applyProtectedVibrance(r: Float, g: Float, b: Float, amount: Float): Triple<Float, Float, Float> {
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val currentSat = (maxC - minC).coerceIn(0f, 1f)
        val boost = 1f + amount * (1f - currentSat) * (1f - 0.35f * currentSat)
        return applySaturation(r, g, b, boost)
    }
}
