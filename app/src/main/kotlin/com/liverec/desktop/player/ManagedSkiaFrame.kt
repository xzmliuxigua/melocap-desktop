package com.liverec.desktop.player

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorFilter as SkiaColorFilter
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter as SkiaImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import org.jetbrains.skia.Shader

/** 视频色域矩阵（默认 BT.709 有限范围，适配 720p/1080p/2K 主流直播与录播流）。 */
enum class VideoColorSpace(internal val uniformId: Int) {
    BT709(0),
    BT601(1),
}

/**
 * 零双拷贝、原子引用计数管理的原生 Skia 视频帧容器（支持 NV12 GPU 着色器直绘与 BGRA 直绘双模式）：
 * - **NV12 模式（首选）**：分别持有 `GRAY_8` 亮度平面 (`W×H`) 与 `R8G8_UNORM` 色度平面 (`W/2×H/2`)，
 *   总字节数仅为 BGRA 的 **37.5%**（省 62.5% 内存拷贝、TCP 带宽与 GPU 纹理上传），
 *   绘制期通过 SkSL 着色器由显卡一次性完成 `NV12 → RGB` 与线性缩放；
 * - **BGRA 模式（兼容/回退）**：直接把 `org.jetbrains.skia.Image` 画到 Skia `nativeCanvas`（`SamplingMode.LINEAR`），
 *   杜绝 `toComposeImageBitmap()` 每帧二次分配与 `FilterQuality.Medium` Mipmap 重建；
 * - 渲染线程绘制前 `tryAcquire()`、绘制后 `release()`，并发淘汰旧帧绝不发生 use-after-free；
 * - 仅在用户按 `S` 抓拍截图时按需单帧转换 `BufferedImage`，常规播放全程零额外分配。
 */
class ManagedSkiaFrame private constructor(
    private val bgraImage: SkiaImage?,
    private val yPlaneImage: SkiaImage?,
    private val uvPlaneImage: SkiaImage?,
    val width: Int,
    val height: Int,
    val colorSpace: VideoColorSpace,
) {
    constructor(image: SkiaImage) : this(
        bgraImage = image,
        yPlaneImage = null,
        uvPlaneImage = null,
        width = image.width,
        height = image.height,
        colorSpace = VideoColorSpace.BT709,
    )

    private val refCount = AtomicInteger(1)

    /** 帧级不可变 NV12 组合着色器缓存：同一帧被多次重绘（高刷屏/暂停悬停/弹幕重绘）时零 JNI 重建。 */
    private val cachedNv12Shader = AtomicReference<Shader?>(null)
    private val scaledNv12Lock = Any()
    private val scaledNv12Shaders = ArrayList<Triple<Float, Float, Shader>>(4)

    val isNv12: Boolean get() = yPlaneImage != null && uvPlaneImage != null

    /** 兼容历史 BGRA 读取方；NV12 帧请使用 [drawToSkiaCanvas] 或 [toAwtImageOrNull]。 */
    val image: SkiaImage
        get() = bgraImage ?: yPlaneImage!!

    val isReleased: Boolean
        get() = refCount.get() <= 0 ||
            (bgraImage != null && bgraImage.isClosed) ||
            (yPlaneImage != null && (yPlaneImage.isClosed || uvPlaneImage?.isClosed != false))

    fun tryAcquire(): Boolean {
        while (true) {
            val current = refCount.get()
            if (current <= 0) return false
            if (refCount.compareAndSet(current, current + 1)) return true
        }
    }

    fun release() {
        while (true) {
            val current = refCount.get()
            if (current <= 0) return
            val next = current - 1
            if (refCount.compareAndSet(current, next)) {
                if (next == 0) {
                    runCatching { cachedNv12Shader.getAndSet(null)?.close() }
                    val scaledToClose = synchronized(scaledNv12Lock) {
                        val copy = scaledNv12Shaders.toList()
                        scaledNv12Shaders.clear()
                        copy
                    }
                    scaledToClose.forEach { runCatching { it.third.close() } }
                    runCatching { bgraImage?.close() }
                    runCatching { yPlaneImage?.close() }
                    runCatching { uvPlaneImage?.close() }
                }
                return
            }
        }
    }

    fun <T> use(block: (SkiaImage) -> T): T? {
        if (!tryAcquire()) return null
        return try {
            val img = bgraImage ?: return null
            if (img.isClosed) null else block(img)
        } finally {
            release()
        }
    }

    /** 在持有原子引用计数保护下直接绘制到任意 [SkiaCanvas]（支持硬件直绘与离屏光栅截图）。 */
    fun drawToSkiaCanvas(
        canvas: SkiaCanvas,
        dstLeft: Float,
        dstTop: Float,
        dstWidth: Float,
        dstHeight: Float,
        colorFilter: SkiaColorFilter? = null,
        imageFilter: SkiaImageFilter? = null,
        alpha: Float = 1f,
    ): Boolean {
        if (dstWidth <= 0f || dstHeight <= 0f || width <= 0 || height <= 0) return false
        if (!tryAcquire()) return false
        val hasPaintEffect = colorFilter != null || imageFilter != null || alpha < 0.999f
        return try {
            val bgra = bgraImage
            if (bgra != null) {
                if (bgra.isClosed) return false
                val dstRect = SkiaRect.makeXYWH(dstLeft, dstTop, dstWidth, dstHeight)
                val srcRect = SkiaRect.makeWH(width.toFloat(), height.toFloat())
                if (hasPaintEffect) {
                    Paint().use { paint ->
                        paint.colorFilter = colorFilter
                        paint.imageFilter = imageFilter
                        paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                        canvas.drawImageRect(bgra, srcRect, dstRect, SamplingMode.LINEAR, paint, true)
                    }
                } else {
                    canvas.drawImageRect(bgra, srcRect, dstRect, SamplingMode.LINEAR, null, true)
                }
                true
            } else {
                val yImg = yPlaneImage ?: return false
                val uvImg = uvPlaneImage ?: return false
                if (yImg.isClosed || uvImg.isClosed) return false
                drawNv12Planes(
                    canvas = canvas,
                    yImg = yImg,
                    uvImg = uvImg,
                    shaderCache = cachedNv12Shader,
                    scaledLock = scaledNv12Lock,
                    scaledShaders = scaledNv12Shaders,
                    srcW = width.toFloat(),
                    srcH = height.toFloat(),
                    dstLeft = dstLeft,
                    dstTop = dstTop,
                    dstWidth = dstWidth,
                    dstHeight = dstHeight,
                    colorSpace = colorSpace,
                    colorFilter = colorFilter,
                    imageFilter = imageFilter,
                    alpha = alpha,
                )
            }
        } finally {
            release()
        }
    }

    /** 仅用于单次抓拍截图：安全持有引用并把当前帧像素转为 AWT `BufferedImage`（同时支持 BGRA 与 NV12）。 */
    fun toAwtImageOrNull(): BufferedImage? {
        if (!tryAcquire()) return null
        return try {
            val bgra = bgraImage
            if (bgra != null) {
                if (bgra.isClosed) null else runCatching { bgra.toComposeImageBitmap().toAwtImage() }.getOrNull()
            } else {
                if (width <= 0 || height <= 0) return null
                runCatching {
                    val surface = Surface.makeRasterN32Premul(width, height)
                    try {
                        val ok = drawToSkiaCanvas(
                            canvas = surface.canvas,
                            dstLeft = 0f,
                            dstTop = 0f,
                            dstWidth = width.toFloat(),
                            dstHeight = height.toFloat(),
                        )
                        if (!ok) return@runCatching null
                        val snap = surface.makeImageSnapshot()
                        try {
                            snap.toComposeImageBitmap().toAwtImage()
                        } finally {
                            snap.close()
                        }
                    } finally {
                        surface.close()
                    }
                }.getOrNull()
            }
        } finally {
            release()
        }
    }

    companion object {
        private const val NV12_SKSL = """
uniform shader yTex;
uniform shader uvTex;
uniform int colorSpace;

half4 main(vec2 coord) {
    float yRaw = yTex.eval(coord).r;
    vec2 uvRaw = uvTex.eval(coord * 0.5).rg;
    float y = (yRaw - 0.062745098) * 1.164383562;
    float u = (uvRaw.r - 0.501960784) * 1.138392857;
    float v = (uvRaw.g - 0.501960784) * 1.138392857;
    vec3 rgb;
    if (colorSpace == 1) {
        rgb.r = y + 1.402 * v;
        rgb.g = y - 0.344136 * u - 0.714136 * v;
        rgb.b = y + 1.772 * u;
    } else {
        rgb.r = y + 1.5748 * v;
        rgb.g = y - 0.187324 * u - 0.468124 * v;
        rgb.b = y + 1.8556 * u;
    }
    return half4(clamp(rgb, 0.0, 1.0), 1.0);
}
"""

        private val nv12EffectResult: RuntimeEffect? by lazy {
            runCatching { RuntimeEffect.makeForShader(NV12_SKSL) }.getOrNull()
        }

        /** 仅限 Swing EDT 渲染线程复用的临时画笔；每次绘制后必须清空 shader，避免滞留上一帧原生像素内存。 */
        private val edtNv12Paint: Paint by lazy { Paint() }

        /** 检查当前 Skiko/Skia 环境是否完整支持 NV12 GPU 着色器直绘。 */
        fun isNv12Supported(): Boolean = nv12EffectResult != null

        fun nv12FrameBytes(width: Int, height: Int): Int {
            if (width < 2 || height < 2 || (width and 1) != 0 || (height and 1) != 0) return 0
            val pixels = width.toLong() * height.toLong()
            val total = pixels + (pixels shr 1)
            return if (total > Int.MAX_VALUE.toLong()) 0 else total.toInt()
        }

        fun fromBgraBytes(bytes: ByteArray, imageInfo: ImageInfo, rowBytes: Int): ManagedSkiaFrame =
            ManagedSkiaFrame(SkiaImage.makeRaster(imageInfo, bytes, rowBytes))

        /**
         * 从紧致 NV12 裸帧字节数组零多余切片拷贝地构建双平面 [ManagedSkiaFrame]。
         * 要求宽高为 >=2 的偶数，数组长度至少为 `width * height * 3 / 2`。
         */
        fun fromNv12Bytes(
            nv12Bytes: ByteArray,
            width: Int,
            height: Int,
            colorSpace: VideoColorSpace = VideoColorSpace.BT709,
        ): ManagedSkiaFrame {
            val expected = nv12FrameBytes(width, height)
            require(expected > 0 && nv12Bytes.size >= expected) {
                "Invalid NV12 buffer: size=${nv12Bytes.size}, expected=$expected for ${width}x$height"
            }
            val ySize = width * height
            val uvSize = ySize ushr 1
            val yInfo = ImageInfo(width, height, ColorType.GRAY_8, ColorAlphaType.OPAQUE)
            val uvInfo = ImageInfo(width ushr 1, height ushr 1, ColorType.R8G8_UNORM, ColorAlphaType.OPAQUE)

            val yData = Data.makeFromBytes(nv12Bytes, 0, ySize)
            val yImg = try {
                SkiaImage.makeRaster(yInfo, yData, width)
            } finally {
                yData.close()
            }
            val uvImg = try {
                val uvData = Data.makeFromBytes(nv12Bytes, ySize, uvSize)
                try {
                    SkiaImage.makeRaster(uvInfo, uvData, width)
                } finally {
                    uvData.close()
                }
            } catch (t: Throwable) {
                runCatching { yImg.close() }
                throw t
            }
            return ManagedSkiaFrame(
                bgraImage = null,
                yPlaneImage = yImg,
                uvPlaneImage = uvImg,
                width = width,
                height = height,
                colorSpace = colorSpace,
            )
        }

        private fun createNv12Shader(
            yImg: SkiaImage,
            uvImg: SkiaImage,
            colorSpace: VideoColorSpace,
            localMatrix: Matrix33? = null,
        ): Shader? {
            val effect = nv12EffectResult ?: return null
            val yShader = yImg.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null)
            return try {
                val uvShader = uvImg.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null)
                try {
                    val builder = RuntimeShaderBuilder(effect)
                    try {
                        builder.child("yTex", yShader)
                        builder.child("uvTex", uvShader)
                        builder.uniform("colorSpace", colorSpace.uniformId)
                        builder.makeShader(localMatrix)
                    } finally {
                        builder.close()
                    }
                } finally {
                    uvShader.close()
                }
            } finally {
                yShader.close()
            }
        }

        private fun getOrCreateNv12Shader(
            yImg: SkiaImage,
            uvImg: SkiaImage,
            colorSpace: VideoColorSpace,
            shaderCache: AtomicReference<Shader?>,
        ): Shader? {
            shaderCache.get()?.let { return it }
            val built = createNv12Shader(yImg, uvImg, colorSpace, null) ?: return null
            if (shaderCache.compareAndSet(null, built)) {
                return built
            }
            // 并发首次绘制时复用赢家缓存，并立即释放多建的一份着色器。
            runCatching { built.close() }
            return shaderCache.get()
        }

        private const val MAX_SCALED_NV12_SHADERS_PER_FRAME = 4

        /**
         * 帧内多缩放 NV12 Shader 缓存（上限 4 项，仅在 `release()` 引用归零时统一关闭，
         * 杜绝并发绘制/模糊+锐化同帧双缩放时的原生 Skia Shader use-after-free）。
         * 超出上限时返回 `tempOwned = true`，由调用方在绘制完成后立即 `close()`。
         */
        private fun acquireScaledNv12Shader(
            yImg: SkiaImage,
            uvImg: SkiaImage,
            colorSpace: VideoColorSpace,
            sx: Float,
            sy: Float,
            scaledLock: Any,
            scaledShaders: ArrayList<Triple<Float, Float, Shader>>,
        ): Pair<Shader, Boolean>? {
            synchronized(scaledLock) {
                for (entry in scaledShaders) {
                    if (kotlin.math.abs(entry.first - sx) < 1e-4f && kotlin.math.abs(entry.second - sy) < 1e-4f) {
                        return entry.third to false
                    }
                }
            }
            val built = createNv12Shader(yImg, uvImg, colorSpace, Matrix33.makeScale(sx, sy)) ?: return null
            synchronized(scaledLock) {
                for (entry in scaledShaders) {
                    if (kotlin.math.abs(entry.first - sx) < 1e-4f && kotlin.math.abs(entry.second - sy) < 1e-4f) {
                        runCatching { built.close() }
                        return entry.third to false
                    }
                }
                if (scaledShaders.size < MAX_SCALED_NV12_SHADERS_PER_FRAME) {
                    scaledShaders.add(Triple(sx, sy, built))
                    return built to false
                }
            }
            return built to true
        }

        private fun drawNv12Planes(
            canvas: SkiaCanvas,
            yImg: SkiaImage,
            uvImg: SkiaImage,
            shaderCache: AtomicReference<Shader?>,
            scaledLock: Any,
            scaledShaders: ArrayList<Triple<Float, Float, Shader>>,
            srcW: Float,
            srcH: Float,
            dstLeft: Float,
            dstTop: Float,
            dstWidth: Float,
            dstHeight: Float,
            colorSpace: VideoColorSpace,
            colorFilter: SkiaColorFilter? = null,
            imageFilter: SkiaImageFilter? = null,
            alpha: Float = 1f,
        ): Boolean {
            val hasPaintEffect = colorFilter != null || imageFilter != null || alpha < 0.999f
            val scaleShaderToDst = imageFilter != null
            var tempShaderToClose: Shader? = null
            val activeShader = if (scaleShaderToDst) {
                val acquired = acquireScaledNv12Shader(
                    yImg, uvImg, colorSpace, dstWidth / srcW, dstHeight / srcH, scaledLock, scaledShaders,
                ) ?: return false
                if (acquired.second) tempShaderToClose = acquired.first
                acquired.first
            } else {
                getOrCreateNv12Shader(yImg, uvImg, colorSpace, shaderCache) ?: return false
            }
            val drawWithPaint: (Paint) -> Unit = { paint ->
                paint.shader = activeShader
                if (hasPaintEffect) {
                    paint.colorFilter = colorFilter
                    paint.imageFilter = imageFilter
                    paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                }
                val saved = canvas.save()
                try {
                    canvas.translate(dstLeft, dstTop)
                    if (scaleShaderToDst) {
                        canvas.drawRect(SkiaRect.makeWH(dstWidth, dstHeight), paint)
                    } else {
                        canvas.scale(dstWidth / srcW, dstHeight / srcH)
                        canvas.drawRect(SkiaRect.makeWH(srcW, srcH), paint)
                    }
                } finally {
                    canvas.restoreToCount(saved)
                    paint.shader = null
                    if (hasPaintEffect) {
                        paint.colorFilter = null
                        paint.imageFilter = null
                        paint.alpha = 255
                    }
                }
            }
            try {
                if (!hasPaintEffect && SwingUtilities.isEventDispatchThread()) {
                    drawWithPaint(edtNv12Paint)
                } else {
                    Paint().use(drawWithPaint)
                }
            } finally {
                tempShaderToClose?.let { runCatching { it.close() } }
            }
            return true
        }
    }
}

/**
 * 在 Compose `Canvas` 绘制阶段零拷贝、无 Mipmap 重建地直绘 [ManagedSkiaFrame]（自动分发 NV12 GPU 着色器或 BGRA）。
 */
internal fun DrawScope.drawManagedSkiaFrame(
    frame: ManagedSkiaFrame,
    dstLeft: Float,
    dstTop: Float,
    dstWidth: Float,
    dstHeight: Float,
    colorFilter: SkiaColorFilter? = null,
    imageFilter: SkiaImageFilter? = null,
    alpha: Float = 1f,
): Boolean = frame.drawToSkiaCanvas(
    canvas = drawContext.canvas.nativeCanvas,
    dstLeft = dstLeft,
    dstTop = dstTop,
    dstWidth = dstWidth,
    dstHeight = dstHeight,
    colorFilter = colorFilter,
    imageFilter = imageFilter,
    alpha = alpha,
)
