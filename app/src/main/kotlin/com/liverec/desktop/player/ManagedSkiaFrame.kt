package com.liverec.desktop.player

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicInteger

/**
 * 零双拷贝、原子引用计数管理的原生 Skia 视频帧容器：
 * - 播放渲染期直接把 `org.jetbrains.skia.Image` 画到 Skia `nativeCanvas`（`SamplingMode.LINEAR`），
 *   彻底避免 `toComposeImageBitmap()` 每帧额外分配一份 `SkBitmap` 做 CPU 光栅拷贝及原生内存泄漏，
 *   也杜绝 `FilterQuality.Medium` 触发显卡每帧重建 10 级 Mipmap 金字塔；
 * - 渲染线程绘制前 `tryAcquire()`、绘制后 `release()`，即便解码线程并发淘汰旧帧也绝对不会发生 use-after-free；
 * - 仅在用户主动按 `S` 截图时按需单帧转换 `BufferedImage`，常规播放全程零额外分配。
 */
class ManagedSkiaFrame(
    val image: SkiaImage,
) {
    private val refCount = AtomicInteger(1)

    val width: Int = image.width
    val height: Int = image.height

    val isReleased: Boolean
        get() = refCount.get() <= 0 || image.isClosed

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
                    runCatching { image.close() }
                }
                return
            }
        }
    }

    inline fun <T> use(block: (SkiaImage) -> T): T? {
        if (!tryAcquire()) return null
        return try {
            if (image.isClosed) null else block(image)
        } finally {
            release()
        }
    }

    /** 仅用于单次抓拍截图：安全持有引用并把当前帧像素转为 AWT `BufferedImage`。 */
    fun toAwtImageOrNull(): BufferedImage? = use { img ->
        runCatching { img.toComposeImageBitmap().toAwtImage() }.getOrNull()
    }
}

/**
 * 在 Compose `Canvas` 绘制阶段零拷贝、无 Mipmap 重建地直绘 [ManagedSkiaFrame]。
 */
internal fun DrawScope.drawManagedSkiaFrame(
    frame: ManagedSkiaFrame,
    dstLeft: Float,
    dstTop: Float,
    dstWidth: Float,
    dstHeight: Float,
): Boolean {
    if (dstWidth <= 0f || dstHeight <= 0f) return false
    return frame.use { img ->
        val iw = img.width.toFloat()
        val ih = img.height.toFloat()
        if (iw <= 0f || ih <= 0f) return@use false
        drawContext.canvas.nativeCanvas.drawImageRect(
            img,
            SkiaRect.makeWH(iw, ih),
            SkiaRect.makeXYWH(dstLeft, dstTop, dstWidth, dstHeight),
            SamplingMode.LINEAR,
            null,
            true,
        )
        true
    } == true
}
