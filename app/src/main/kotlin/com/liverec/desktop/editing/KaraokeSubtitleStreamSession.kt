package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import com.liverec.desktop.translate.SubtitleCue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 剪辑导出专用的 Skia 花字/卡拉 OK 字幕回环 TCP 透明条带推流会话。
 *
 * 与实时预览共用 [FancyTextSkiaRenderer.renderKaraokeSubtitleToCanvas]，
 * 仅推送覆盖字幕所在高度的局部矩形条带（空白帧直写全零块），带宽低且 1:1 像素对齐。
 */
internal class KaraokeSubtitleStreamSession(
    private val cues: List<SubtitleCue>,
    private val style: SubtitleStyleConfig,
    val canvasWidth: Int,
    val canvasHeight: Int,
    durationMillis: Long,
    videoFps: Double,
) : AutoCloseable {

    private val cleanStyle = style.sanitized()
    private val preset = FancyTextPreset.fromId(cleanStyle.fancyPresetId)
    private val karaokeMode = KaraokeMode.fromKey(cleanStyle.karaokeMode)
    val overlayFps: Double = DanmakuOverlayRenderer.overlayFpsFor(videoFps)
    private val totalFrames: Long =
        ceil(durationMillis.coerceAtLeast(1L) * overlayFps / 1000.0).toLong().coerceAtLeast(1L) + 2L

    private val fontSizePx: Float = (canvasHeight.toFloat() * (cleanStyle.fontSizeSp.toFloat() / 360f))
        .coerceIn(18f, 96f)
    val stripWidth: Int = (canvasWidth.coerceAtLeast(2) / 2) * 2
    val stripHeight: Int = (((fontSizePx * 5.2f).roundToInt().coerceIn(120, canvasHeight)) / 2) * 2
    private val anchorYCanvasPx: Float = canvasHeight * (cleanStyle.posYPercent / 100f).coerceIn(0.08f, 0.94f)
    val stripTopY: Int = (anchorYCanvasPx - stripHeight * 0.5f)
        .roundToInt()
        .coerceIn(0, (canvasHeight - stripHeight).coerceAtLeast(0))
    private val anchorInStripFraction: Float =
        ((anchorYCanvasPx - stripTopY) / stripHeight.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 0.85f)

    private val server: ServerSocket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply {
        soTimeout = 30_000
    }
    val port: Int = server.localPort

    private val stopped = AtomicBoolean(false)
    @Volatile
    private var clientSocket: Socket? = null

    private val worker: Thread

    val inputArgs: List<String> = listOf(
        "-f", "rawvideo",
        "-pix_fmt", "bgra",
        "-video_size", "${stripWidth}x${stripHeight}",
        "-framerate", DanmakuOverlayRenderer.formatOverlayFps(overlayFps),
        "-i", "tcp://127.0.0.1:$port",
    )

    init {
        worker = try {
            thread(isDaemon = true, name = "ffmpeg-karaoke-subtitle-$port") { runLoop() }
        } catch (t: Throwable) {
            runCatching { server.close() }
            throw t
        }
    }

    fun overlayFilter(baseLabel: String, overlayInputIndex: Int, outLabel: String): String =
        "$baseLabel[$overlayInputIndex:v]overlay=0:$stripTopY:format=auto:alpha=premultiplied:eof_action=pass$outLabel"

    fun requestStop() {
        if (stopped.compareAndSet(false, true)) {
            runCatching { clientSocket?.close() }
            runCatching { server.close() }
        }
    }

    fun closeAndAwait(timeoutMs: Long): Boolean {
        requestStop()
        runCatching { worker.join(timeoutMs.coerceAtLeast(100L)) }
        return !worker.isAlive
    }

    override fun close() {
        closeAndAwait(3_000L)
    }

    private fun runLoop() {
        val frameBytes = stripWidth * stripHeight * 4
        val zeroRow = ByteArray(stripWidth * 4)
        val imageInfo = ImageInfo(stripWidth, stripHeight, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val surface = Surface.makeRasterN32Premul(stripWidth, stripHeight)
        var readBitmap: Bitmap? = null
        var accepted: Socket? = null
        try {
            val bitmap = Bitmap().apply { allocPixels(imageInfo) }
            readBitmap = bitmap
            accepted = server.accept()
            clientSocket = accepted
            if (stopped.get()) {
                runCatching { accepted.close() }
                return
            }
            accepted.tcpNoDelay = true
            runCatching { accepted.sendBufferSize = 2 * 1024 * 1024 }
            val out = BufferedOutputStream(accepted.getOutputStream(), 512 * 1024)

            val sortedCues = cues.sortedBy { it.startMillis }
            var cueHint = 0
            val bgAlpha = (cleanStyle.bgOpacityPercent / 100f).coerceIn(0f, 1f)
            val primaryColor = cleanStyle.textColorArgb.toInt()
            val highlightColor = cleanStyle.highlightColorArgb.toInt()

            for (frameIdx in 0L until totalFrames) {
                if (stopped.get()) break
                val nowMillis = Math.round(frameIdx * 1000.0 / overlayFps)
                while (cueHint < sortedCues.size && sortedCues[cueHint].endMillis <= nowMillis) {
                    cueHint++
                }
                val active = sortedCues.getOrNull(cueHint)?.takeIf {
                    nowMillis >= it.startMillis && nowMillis < it.endMillis
                }
                if (active == null) {
                    repeat(stripHeight) { out.write(zeroRow) }
                    continue
                }
                val span = (active.endMillis - active.startMillis).coerceAtLeast(1L)
                val progress = ((nowMillis - active.startMillis).toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f)
                val canvas = surface.canvas
                canvas.clear(0)
                FancyTextSkiaRenderer.renderKaraokeSubtitleToCanvas(
                    canvas = canvas,
                    cueText = active.source,
                    translationText = active.translation,
                    progress = progress,
                    mode = karaokeMode,
                    preset = preset,
                    fontSizePx = fontSizePx,
                    primaryColorArgb = primaryColor,
                    highlightColorArgb = highlightColor,
                    bgAlpha = bgAlpha,
                    canvasWidth = stripWidth,
                    canvasHeight = stripHeight,
                    yAnchorFraction = anchorInStripFraction,
                )
                surface.readPixels(bitmap, 0, 0)
                val pixels = bitmap.readPixels(imageInfo, stripWidth * 4, 0, 0)
                if (pixels != null && pixels.size == frameBytes) {
                    out.write(pixels)
                } else {
                    repeat(stripHeight) { out.write(zeroRow) }
                }
            }
            if (!stopped.get()) out.flush()
        } catch (e: SocketTimeoutException) {
            if (!stopped.get()) AppLog.w(TAG, "等待 FFmpeg 连接卡拉 OK 字幕端口 $port 超时")
        } catch (_: IOException) {
            // FFmpeg 提前结束或取消时忽略管道断开
        } finally {
            runCatching { readBitmap?.close() }
            runCatching { surface.close() }
            runCatching { accepted?.close() }
            runCatching { server.close() }
        }
    }

    companion object {
        private const val TAG = "KaraokeSubtitleStream"

        fun shouldUseSkiaSubtitleStream(style: SubtitleStyleConfig?): Boolean {
            val clean = style?.sanitized() ?: return false
            return clean.fancyPresetId != FancyTextPreset.CLASSIC.id || clean.karaokeMode != KaraokeMode.OFF.key
        }
    }
}
