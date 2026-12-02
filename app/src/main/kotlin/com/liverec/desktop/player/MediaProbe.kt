package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * 一个媒体文件的探测结果。
 *
 * [durationMillis] 对直播录制产物**不可全信**：FLV 的 `duration` 是写流时估出来的，
 * 我们手上那份测试文件 ffprobe 报 1.109 秒，实际解出来 252 帧（8.4 秒 @30fps）。
 * 所以播放器在解码到 EOF 时会用「实际帧数 ÷ 帧率」反过来修正时长，
 * 见 [PlaybackController.onVideoEnded]。
 */
data class MediaInfo(
    val width: Int,
    val height: Int,
    val fps: Double,
    val durationMillis: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val videoCodec: String,
    val audioCodec: String,
    val videoBitrate: Int = 0,
    val audioSampleRate: Int = 0,
    val audioChannels: Int = 0,
    val audioBitrate: Int = 0,
    val frameCount: Long = 0L,
    val fileSizeBytes: Long = 0L,
) {
    val aspectRatio: Float
        get() = if (height > 0) width.toFloat() / height else 16f / 9f

    companion object {
        val EMPTY = MediaInfo(0, 0, 30.0, 0L, false, false, "", "")
    }
}

/**
 * 用 ffprobe 读媒体信息。
 *
 * 为什么不用 ffmpeg 的 stderr 解析：ffmpeg 的 `Duration:` 行在直播 FLV 上经常缺失，
 * 而 ffprobe 的 JSON 输出结构稳定、字段可空可判，出错时也不会污染解码管道。
 */
object MediaProbe {

    private const val TAG = "MediaProbe"

    fun probe(file: File, ffmpegPath: String): MediaInfo =
        probeInternal(file, ffmpegPath, countPacketsIfUnknown = true, cancelJob = null)

    /** 仅读流与容器元数据（不跑耗时的 `-count_packets`），适合快速判定是否有视频流或图片尺寸。 */
    fun probeStreamsOnly(file: File, ffmpegPath: String): MediaInfo =
        probeInternal(file, ffmpegPath, countPacketsIfUnknown = false, cancelJob = null)

    /** 协程可取消的媒体探测：取消时立即终止底层 ffprobe 子进程并退出。 */
    suspend fun probeCancellable(file: File, ffmpegPath: String): MediaInfo = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val job = currentCoroutineContext()[Job]
        probeInternal(file, ffmpegPath, countPacketsIfUnknown = true, cancelJob = job)
    }

    /** 探测静态图片真实分辨率（优先轻量读图头，WebP 等回退 ffprobe）。 */
    fun probeImageDimensions(file: File, ffmpegPath: String): Pair<Int, Int>? {
        if (!file.isFile) return null
        val fromImageIo = runCatching {
            ImageIO.createImageInputStream(file)?.use { stream ->
                val readers = ImageIO.getImageReaders(stream)
                if (!readers.hasNext()) return@use null
                val reader = readers.next()
                try {
                    reader.input = stream
                    val w = reader.getWidth(0)
                    val h = reader.getHeight(0)
                    if (w > 0 && h > 0) w to h else null
                } finally {
                    reader.dispose()
                }
            }
        }.getOrNull()
        if (fromImageIo != null) return fromImageIo
        val probed = probeStreamsOnly(file, ffmpegPath)
        return if (probed.width > 0 && probed.height > 0) probed.width to probed.height else null
    }

    private fun probeInternal(
        file: File,
        ffmpegPath: String,
        countPacketsIfUnknown: Boolean,
        cancelJob: Job?,
    ): MediaInfo {
        if (!file.exists()) return MediaInfo.EMPTY
        if (cancelJob != null && !cancelJob.isActive) throw CancellationException("媒体探测已取消")
        val ffprobe = resolveFfprobe(ffmpegPath)
        val json = run {
            var process: Process? = null
            var cancelHandle: kotlinx.coroutines.DisposableHandle? = null
            try {
                val p = ProcessBuilder(
                    ffprobe,
                    "-v", "error",
                    "-print_format", "json",
                    "-show_streams",
                    "-show_format",
                    file.absolutePath,
                ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                process = p
                cancelHandle = cancelJob?.invokeOnCompletion {
                    if (p.isAlive) p.destroyForcibly()
                }

                val text = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (cancelJob != null && !cancelJob.isActive) {
                    throw CancellationException("媒体探测已取消")
                }
                val finished = p.waitFor(10, TimeUnit.SECONDS)
                if (!finished) {
                    p.destroyForcibly()
                    p.waitFor(200, TimeUnit.MILLISECONDS)
                    AppLog.w(TAG, "ffprobe 探测超时：${file.name}")
                    return MediaInfo.EMPTY
                }
                if (p.exitValue() != 0 && text.isBlank()) return MediaInfo.EMPTY
                text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cancelJob != null && !cancelJob.isActive) throw CancellationException("媒体探测已取消", e)
                AppLog.w(TAG, "ffprobe 执行失败：${e.message}")
                return MediaInfo.EMPTY
            } finally {
                cancelHandle?.dispose()
                process?.let {
                    if (it.isAlive) {
                        it.destroyForcibly()
                        runCatching { it.waitFor(500, TimeUnit.MILLISECONDS) }
                    }
                }
            }
        }

        if (json.isBlank()) return MediaInfo.EMPTY

        return try {
            val root = JSONObject(json)
            val streams = root.optJSONArray("streams")
            var video: JSONObject? = null
            var audio: JSONObject? = null
            if (streams != null) {
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    when (s.optString("codec_type")) {
                        "video" -> if (video == null) video = s
                        "audio" -> if (audio == null) audio = s
                    }
                }
            }

            val rawWidth = video?.optInt("width") ?: 0
            val rawHeight = video?.optInt("height") ?: 0
            val rotation = parseVideoRotation(video)
            val (width, height) = effectiveDisplayDimensions(rawWidth, rawHeight, rotation)
            val fps = resolveFps(video?.optString("r_frame_rate"), video?.optString("avg_frame_rate"))

            // 优先用容器时长；容器没给就退到视频流或音频流时长
            val formatDuration = root.optJSONObject("format")?.optString("duration")?.toDoubleOrNull() ?: 0.0
            val streamDuration = video?.optString("duration")?.toDoubleOrNull()?.takeIf { it > 0.0 }
                ?: audio?.optString("duration")?.toDoubleOrNull()
                ?: 0.0
            var seconds = formatDuration.takeIf { it > 0.0 } ?: streamDuration

            // 直播录制的 FLV **容器和流都不带 duration**（ffprobe 报 N/A）。
            // 不补这一层的话，每一份录制产物都量成 0 秒 ——  媒体库的进度条、
            // 剪辑的时间线、导出的进度全都会是错的。
            // 用帧数 ÷ 帧率反推：`-count_packets` 只读容器不解码，
            // 一份 200 秒的分段实测 0.2 秒就返回。
            if (countPacketsIfUnknown && seconds <= 0.0 && video != null) {
                seconds = durationByPacketCount(file, ffprobe, fps, cancelJob)
            }

            val formatObj = root.optJSONObject("format")
            val videoBitrate = video?.optString("bit_rate")?.toIntOrNull()?.takeIf { it > 0 }
                ?: formatObj?.optString("bit_rate")?.toIntOrNull()?.takeIf { it > 0 }
                ?: 0
            val audioSampleRate = audio?.optString("sample_rate")?.toIntOrNull()?.takeIf { it > 0 } ?: 0
            val audioChannels = audio?.optInt("channels", 0)?.takeIf { it > 0 } ?: 0
            val audioBitrate = audio?.optString("bit_rate")?.toIntOrNull()?.takeIf { it > 0 } ?: 0
            val nbFrames = video?.optString("nb_frames")?.toLongOrNull()?.takeIf { it > 0L }
                ?: if (seconds > 0.0 && fps > 0.0) (seconds * fps).toLong() else 0L

            MediaInfo(
                width = width,
                height = height,
                fps = fps,
                durationMillis = (seconds * 1000).toLong().coerceAtLeast(0L),
                hasVideo = video != null,
                hasAudio = audio != null,
                videoCodec = video?.optString("codec_name").orEmpty(),
                audioCodec = audio?.optString("codec_name").orEmpty(),
                videoBitrate = videoBitrate,
                audioSampleRate = audioSampleRate,
                audioChannels = audioChannels,
                audioBitrate = audioBitrate,
                frameCount = nbFrames,
                fileSizeBytes = file.length().coerceAtLeast(0L),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "解析 ffprobe 输出失败：${e.message}")
            MediaInfo.EMPTY
        }
    }

    /**
     * 读取视频流旋转元数据（优先 `side_data_list` Display Matrix 的 `rotation`，回退 `tags.rotate`）。
     * 返回规范化到 `[0, 360)` 的角度整数。
     */
    internal fun parseVideoRotation(video: JSONObject?): Int {
        if (video == null) return 0
        val sideData = video.optJSONArray("side_data_list")
        if (sideData != null) {
            for (i in 0 until sideData.length()) {
                val entry = sideData.optJSONObject(i) ?: continue
                if (entry.has("rotation")) {
                    val rot = entry.optDouble("rotation", Double.NaN)
                    if (rot.isFinite()) return normalizeRotationDegrees(rot)
                }
            }
        }
        val tagRotate = video.optJSONObject("tags")?.optString("rotate")?.trim()?.toDoubleOrNull()
        if (tagRotate != null && tagRotate.isFinite()) {
            return normalizeRotationDegrees(tagRotate)
        }
        return 0
    }

    private fun normalizeRotationDegrees(degrees: Double): Int =
        ((kotlin.math.round(degrees).toInt() % 360) + 360) % 360

    /** 当旋转角度为 90° 或 270° 时交换宽高，返回解码自动旋转后的实际展示尺寸。 */
    internal fun effectiveDisplayDimensions(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> {
        val norm = ((rotationDegrees % 360) + 360) % 360
        return if (norm == 90 || norm == 270) height to width else width to height
    }

    /**
     * 用视频包数 ÷ 帧率估时长。容器和流都没告诉我们时长时的最后一手。
     *
     * 为什么不用 `-show_entries format=duration` 加 `-count_frames`：后者要**真解码**每一帧，
     * 一份两小时的录制要跑几分钟。包数只读容器层的索引。
     *
     * @return 秒；量不出来时 0.0（调用方会当成「时长未知」处理）
     */
    private fun durationByPacketCount(
        file: File,
        ffprobe: String,
        fps: Double,
        cancelJob: Job? = null,
    ): Double {
        if (fps <= 0.0) return 0.0
        if (cancelJob != null && !cancelJob.isActive) throw CancellationException("包计数探测已取消")
        var process: Process? = null
        var cancelHandle: kotlinx.coroutines.DisposableHandle? = null
        return try {
            val p = ProcessBuilder(
                ffprobe,
                "-v", "error",
                "-select_streams", "v:0",
                "-count_packets",
                "-show_entries", "stream=nb_read_packets",
                "-of", "csv=p=0",
                file.absolutePath,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = p
            cancelHandle = cancelJob?.invokeOnCompletion {
                if (p.isAlive) p.destroyForcibly()
            }

            val text = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (cancelJob != null && !cancelJob.isActive) {
                throw CancellationException("包计数探测已取消")
            }
            val finished = p.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                p.waitFor(200, TimeUnit.MILLISECONDS)
                AppLog.w(TAG, "ffprobe 包计数超时：${file.name}")
                return 0.0
            }
            val packets = text.trim().lines().firstOrNull()?.trim()?.toLongOrNull() ?: return 0.0
            if (packets <= 0L) 0.0 else packets.toDouble() / fps
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cancelJob != null && !cancelJob.isActive) throw CancellationException("包计数探测已取消", e)
            AppLog.w(TAG, "包计数估时长失败：${e.message}")
            0.0
        } finally {
            cancelHandle?.dispose()
            process?.let {
                if (it.isAlive) {
                    it.destroyForcibly()
                    runCatching { it.waitFor(500, TimeUnit.MILLISECONDS) }
                }
            }
        }
    }

    /** 解析合理帧率：过滤直播 FLV 常见的 1000/1 时基伪帧率，越界时退回 avg_frame_rate 或 30fps。 */
    internal fun resolveFps(rFrameRate: String?, avgFrameRate: String?): Double {
        val r = parseRational(rFrameRate)
        if (r in 1.0..240.0) return r
        val avg = parseRational(avgFrameRate)
        if (avg in 1.0..240.0) return avg
        return 30.0
    }

    /** `"30/1"` → 30.0，`"30000/1001"` → 29.97。 */
    private fun parseRational(raw: String?): Double {
        if (raw.isNullOrBlank()) return 0.0
        val parts = raw.split('/')
        return when (parts.size) {
            2 -> {
                val num = parts[0].toDoubleOrNull() ?: return 0.0
                val den = parts[1].toDoubleOrNull() ?: return 0.0
                if (den == 0.0) 0.0 else num / den
            }

            else -> raw.toDoubleOrNull() ?: 0.0
        }
    }

    internal fun resolveFfprobe(ffmpegPath: String): String {
        val parent = File(ffmpegPath).parentFile ?: return "ffprobe"
        val sibling = File(parent, "ffprobe.exe")
        if (sibling.isFile) return sibling.absolutePath
        val siblingNoExt = File(parent, "ffprobe")
        if (siblingNoExt.isFile) return siblingNoExt.absolutePath
        return "ffprobe"
    }
}
