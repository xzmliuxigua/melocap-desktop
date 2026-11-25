package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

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

    fun probe(file: File, ffmpegPath: String): MediaInfo {
        if (!file.exists()) return MediaInfo.EMPTY
        val ffprobe = resolveFfprobe(ffmpegPath)
        val json = runCatching {
            val process = ProcessBuilder(
                ffprobe,
                "-v", "error",
                "-print_format", "json",
                "-show_streams",
                "-show_format",
                file.absolutePath,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()

            val text = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(200, TimeUnit.MILLISECONDS)
                AppLog.w(TAG, "ffprobe 探测超时：${file.name}")
                return MediaInfo.EMPTY
            }
            if (process.exitValue() != 0 && text.isBlank()) return MediaInfo.EMPTY
            text
        }.getOrElse { e ->
            AppLog.w(TAG, "ffprobe 执行失败：${e.message}")
            return MediaInfo.EMPTY
        }

        if (json.isBlank()) return MediaInfo.EMPTY

        return runCatching {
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

            val width = video?.optInt("width") ?: 0
            val height = video?.optInt("height") ?: 0
            val fps = resolveFps(video?.optString("r_frame_rate"), video?.optString("avg_frame_rate"))

            // 优先用容器时长；容器没给就退到视频流时长
            val formatDuration = root.optJSONObject("format")?.optString("duration")?.toDoubleOrNull() ?: 0.0
            val streamDuration = video?.optString("duration")?.toDoubleOrNull() ?: 0.0
            var seconds = formatDuration.takeIf { it > 0.0 } ?: streamDuration

            // 直播录制的 FLV **容器和流都不带 duration**（ffprobe 报 N/A）。
            // 不补这一层的话，每一份录制产物都量成 0 秒 ——  媒体库的进度条、
            // 剪辑的时间线、导出的进度全都会是错的。
            // 用帧数 ÷ 帧率反推：`-count_packets` 只读容器不解码，
            // 一份 200 秒的分段实测 0.2 秒就返回。
            if (seconds <= 0.0 && video != null) {
                seconds = durationByPacketCount(file, ffprobe, fps)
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
        }.getOrElse { e ->
            AppLog.w(TAG, "解析 ffprobe 输出失败：${e.message}")
            MediaInfo.EMPTY
        }
    }

    /**
     * 用视频包数 ÷ 帧率估时长。容器和流都没告诉我们时长时的最后一手。
     *
     * 为什么不用 `-show_entries format=duration` 加 `-count_frames`：后者要**真解码**每一帧，
     * 一份两小时的录制要跑几分钟。包数只读容器层的索引。
     *
     * @return 秒；量不出来时 0.0（调用方会当成「时长未知」处理）
     */
    private fun durationByPacketCount(file: File, ffprobe: String, fps: Double): Double {
        if (fps <= 0.0) return 0.0
        return runCatching {
            val process = ProcessBuilder(
                ffprobe,
                "-v", "error",
                "-select_streams", "v:0",
                "-count_packets",
                "-show_entries", "stream=nb_read_packets",
                "-of", "csv=p=0",
                file.absolutePath,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()

            val text = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val finished = process.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(200, TimeUnit.MILLISECONDS)
                AppLog.w(TAG, "ffprobe 包计数超时：${file.name}")
                return 0.0
            }
            val packets = text.trim().lines().firstOrNull()?.trim()?.toLongOrNull() ?: return 0.0
            if (packets <= 0L) 0.0 else packets.toDouble() / fps
        }.getOrElse { e ->
            AppLog.w(TAG, "包计数估时长失败：${e.message}")
            0.0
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
