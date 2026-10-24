package com.liverec.desktop.ui.editing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.liverec.desktop.postprocess.FFmpegEngine
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

/**
 * 剪辑页的封面帧。
 *
 * ## 为什么要缓存到项目里
 *
 * 素材库里 51 场录制、时间线上一堆片段都要缩略图。每次进页面现抽一次的话，
 * 首次打开会连续起几十个 FFmpeg，界面像卡死一样。缓存文件名带**文件指纹**
 * （名字 + 大小 + 时间点），素材被替换时自然失效 —— 不加指纹的缓存会在
 * 用户重新录制同一场后一直显示旧画面。
 */
class CoverFrameCache(private val cacheDir: File) {

    private val known = mutableMapOf<String, File>()

    suspend fun frameFor(video: File, offsetSeconds: Int = 3): File? = withContext(Dispatchers.IO) {
        val key = keyOf(video, offsetSeconds)
        known[key]?.takeIf { it.isFile }?.let { return@withContext it }

        val target = File(cacheDir, "cover_${digest(key)}.jpg")
        if (target.isFile && target.length() > 0L) {
            known[key] = target
            return@withContext target
        }
        val ok = FFmpegEngine.extractCover(video, target, offsetSeconds)
        if (ok && target.isFile && target.length() > 0L) {
            known[key] = target
            target
        } else {
            target.delete()
            null
        }
    }

    private fun keyOf(video: File, offsetSeconds: Int) =
        "${video.absolutePath}|${video.length()}|${video.lastModified()}|$offsetSeconds"

    private fun digest(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

@Composable
fun rememberCoverFrameCache(cacheDir: File): CoverFrameCache =
    remember(cacheDir) { CoverFrameCache(cacheDir) }

/**
 * 读一张**图片**为位图。
 *
 * 只读图片、不读视频：把 200MB 的 FLV 整个 `readBytes()` 进内存会直接 OOM，
 * 视频一律先经 [CoverFrameCache] 抽成 jpg 再走这里。
 */
@Composable
fun rememberFileBitmap(file: File?): ImageBitmap? {
    var bitmap by remember(file?.path, file?.lastModified()) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file?.path, file?.lastModified()) {
        bitmap = withContext(Dispatchers.IO) {
            val target = file?.takeIf { it.isFile && it.length() in 1..(16L shl 20) } ?: return@withContext null
            runCatching { SkiaImage.makeFromEncoded(target.readBytes()).toComposeImageBitmap() }.getOrNull()
        }
    }
    return bitmap
}

/**
 * 素材卡片 / 片段块的封面：
 * - 图片直接读；
 * - 视频先在 [cache] 里取一张（必要时现抽），再读成位图。
 */
@Composable
fun rememberCoverBitmap(cache: CoverFrameCache, video: File?, still: File? = null, offsetSeconds: Int = 3): ImageBitmap? {
    var frame by remember(video?.path, still?.path) { mutableStateOf<File?>(null) }
    LaunchedEffect(video?.path, still?.path, offsetSeconds) {
        if (still != null) {
            frame = still
        } else if (video != null) {
            frame = cache.frameFor(video, offsetSeconds)
        }
    }
    return rememberFileBitmap(frame)
}
