package com.liverec.desktop.multiview

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MonitorConfig
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.imageio.ImageIO

/**
 * 监控室高清抓拍工具：
 * - 将当前格解码帧以 PNG 原子落盘至录制根目录同级的 `LiveRecScreenshots/`（不混入录制目录，避免被录播清理器误删或扫描为假录制）；
 * - 同步写入系统剪贴板，支持直接 Ctrl+V 粘贴到聊天工具或剪辑软件（无头环境自动降级仅存文件）。
 */
internal object MultiViewSnapshot {
    private const val TAG = "MultiViewSnapshot"
    private const val SCREENSHOT_DIR_NAME = "LiveRecScreenshots"
    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")
    private val renameLock = Any()

    data class SnapshotResult(
        val file: File,
        val copiedToClipboard: Boolean,
    )

    fun resolveScreenshotsDirectory(recordingRootPath: String?): File {
        val raw = recordingRootPath?.trim().orEmpty().ifBlank { MonitorConfig.defaultRecordingRoot() }
        val root = runCatching { File(raw).toPath().toAbsolutePath().normalize().toFile() }
            .getOrElse { File(raw).absoluteFile }
        val parent = root.parentFile
        // 若录制目录本身就是盘符根目录（parent == null），绝不能写进录制根目录内，回退至 ~/.liverec/LiveRecScreenshots
        return if (parent != null) {
            File(parent, SCREENSHOT_DIR_NAME)
        } else {
            File(System.getProperty("user.home") ?: ".", ".liverec/$SCREENSHOT_DIR_NAME")
        }
    }

    internal fun sanitizeFileToken(raw: String): String {
        val cleaned = raw.trim()
            .replace(INVALID_FILENAME_CHARS, "_")
            .replace(Regex("""\s+"""), "_")
            .trim('_', '.')
            .take(48)
        return cleaned.ifBlank { "snapshot" }
    }

    fun captureAndCopy(
        image: BufferedImage,
        streamerName: String,
        recordingRootPath: String?,
        copyToClipboard: Boolean = true,
        nowMillis: Long = System.currentTimeMillis(),
    ): SnapshotResult {
        val dir = resolveScreenshotsDirectory(recordingRootPath)
        Files.createDirectories(dir.toPath())
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date(nowMillis))
        val safeName = sanitizeFileToken(streamerName)
        val tmp = Files.createTempFile(dir.toPath(), ".snap_", ".tmp").toFile()
        val target: File
        try {
            val wrote = ImageIO.write(image, "png", tmp)
            if (!wrote) throw IOException("PNG 编码器不可用")
            target = synchronized(renameLock) {
                var candidate = File(dir, "${safeName}_$ts.png")
                var suffix = 1
                while (candidate.exists() && suffix < 1000) {
                    candidate = File(dir, "${safeName}_${ts}_$suffix.png")
                    suffix++
                }
                try {
                    Files.move(tmp.toPath(), candidate.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Exception) {
                    Files.move(tmp.toPath(), candidate.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                candidate
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            throw e
        }

        val copied = if (copyToClipboard) copyImageToClipboard(image) else false
        AppLog.i(TAG, "监控室已抓拍：${target.absolutePath}（clipboard=$copied）")
        return SnapshotResult(file = target, copiedToClipboard = copied)
    }

    private fun copyImageToClipboard(image: BufferedImage): Boolean {
        if (GraphicsEnvironment.isHeadless()) return false
        return try {
            // 复制一份 RGB BufferedImage，避免部分 Windows 应用粘贴 ARGB 图像时出现黑边或 alpha 异常
            val rgb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).apply {
                val g = createGraphics()
                try {
                    g.drawImage(image, 0, 0, null)
                } finally {
                    g.dispose()
                }
            }
            val transferable = object : Transferable {
                override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)
                override fun isDataFlavorSupported(flavor: DataFlavor?): Boolean = DataFlavor.imageFlavor.equals(flavor)
                override fun getTransferData(flavor: DataFlavor?): Any {
                    if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
                    return rgb
                }
            }
            Toolkit.getDefaultToolkit().systemClipboard.setContents(transferable, null)
            true
        } catch (e: Exception) {
            AppLog.w(TAG, "写入系统剪贴板失败（PNG 已保存）：${e.message}")
            false
        }
    }
}
