package com.liverec.desktop.player

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.imageio.ImageIO
import kotlin.coroutines.CoroutineContext

/**
 * 一个媒体文件的探测结果。
 *
 * [durationMillis] 对直播录制产物**不可全信**：FLV 的 `duration` 是写流时估出来的，
 * 我们手上那份测试文件 ffprobe 报 1.109 秒，实际解出来 252 帧（8.4 秒 @30fps）。
 * 所以播放器在解码到 EOF 时会用「实际帧数 ÷ 帧率」反过来修正时长，
 * 见 [PlaybackController] 的本地分段收尾逻辑。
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
    val videoDurationMillis: Long = 0L,
    val audioDurationMillis: Long = 0L,
    val pixelFormat: String = "",
    val videoStreamIndex: Int = -1,
    val audioStreamIndex: Int = -1,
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
    private const val DEFAULT_TIMEOUT_MILLIS = 10_000L
    private const val MAX_CACHE_ENTRIES = 256
    private const val MAX_CONCURRENT_PROBES = 4

    private data class LocalProbeCacheKey(
        val canonicalPath: String,
        val length: Long,
        val lastModified: Long,
        val ffmpegPath: String,
        val countPackets: Boolean,
    )

    private val probeSemaphore = Semaphore(MAX_CONCURRENT_PROBES, true)
    private val cacheLock = Any()
    private val localProbeCache = object : LinkedHashMap<LocalProbeCacheKey, MediaInfo>(
        MAX_CACHE_ENTRIES + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalProbeCacheKey, MediaInfo>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    internal fun clearCacheForTest() {
        synchronized(cacheLock) {
            localProbeCache.clear()
        }
    }

    fun probe(file: File, ffmpegPath: String): MediaInfo =
        probeLocal(file, ffmpegPath, countPacketsIfUnknown = true, ProbeProcess())

    fun probe(executable: String, file: File): MediaInfo = probe(file, executable)

    /** 仅读流与容器元数据（不跑耗时的 `-count_packets`），适合快速判定是否有视频流或图片尺寸。 */
    fun probeStreamsOnly(file: File, ffmpegPath: String): MediaInfo =
        probeLocal(file, ffmpegPath, countPacketsIfUnknown = false, ProbeProcess())

    /**
     * 在可中断调度块内运行媒体探测。
     * 共享 IO 线程池可能携带上一任务残留的线程中断标记；在确认调用方协程与本地句柄仍活跃时先安全清理，
     * 并在清理后二次核对活跃状态，既防止残留中断位误杀探测，也不吞掉真正的并发取消。
     */
    internal suspend fun <T> runCancellableProbe(
        isClosed: () -> Boolean = { false },
        dispatcher: CoroutineContext = Dispatchers.IO,
        block: () -> T,
    ): T {
        val callerJob = currentCoroutineContext()[Job]
        if (callerJob != null && !callerJob.isActive) {
            throw CancellationException("媒体探测协程已取消")
        }
        return runInterruptible(dispatcher) {
            if (Thread.currentThread().isInterrupted && !isClosed() && (callerJob == null || callerJob.isActive)) {
                val hadStaleInterrupt = Thread.interrupted()
                if (isClosed() || (callerJob != null && !callerJob.isActive)) {
                    Thread.currentThread().interrupt()
                } else if (hadStaleInterrupt) {
                    AppLog.w(TAG, "清理工作线程残留中断标记，避免误取消媒体探测")
                }
            }
            block()
        }
    }

    /** 协程可取消的媒体探测：取消时立即终止底层 ffprobe 子进程并退出。 */
    suspend fun probeCancellable(file: File, ffmpegPath: String): MediaInfo = runCancellableProbe {
        probe(file, ffmpegPath)
    }

    fun probeInput(ffmpegPath: String, input: MediaInput, timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): MediaInfo =
        if (input is MediaInput.LocalFile) probe(input.file, ffmpegPath)
        else probeInput(ffmpegPath, input, ProbeProcess(), timeoutMillis)

    internal fun probeInput(
        ffmpegPath: String,
        input: MediaInput,
        process: ProbeProcess,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ): MediaInfo {
        if (input is MediaInput.LocalFile) return probeLocal(input.file, ffmpegPath, countPacketsIfUnknown = true, process)
        if (timeoutMillis <= 0L) return MediaInfo.EMPTY

        val start = System.nanoTime()
        val ffprobe = resolveFfprobe(ffmpegPath)
        fun probeRemote(location: String, stream: String? = null): MediaInfo {
            val remaining = timeoutMillis - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            return probeLocation(ffprobe, location, input.playbackName, remaining, process, stream = stream)
        }

        if (input is MediaInput.RemoteDash) {
            val video = probeRemote(input.videoLocation(), "V:0")
            val audio = probeRemote(input.audioUrl, "a:0")
            return video.copy(
                durationMillis = video.durationMillis.takeIf { it > 0L }
                    ?: audio.durationMillis.takeIf { audio.hasAudio }
                    ?: 0L,
                hasAudio = audio.hasAudio,
                audioCodec = audio.audioCodec,
                audioSampleRate = audio.audioSampleRate,
                audioChannels = audio.audioChannels,
                audioBitrate = audio.audioBitrate,
            )
        }
        return probeRemote(input.videoLocation())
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

    private fun probeLocal(
        file: File,
        ffmpegPath: String,
        countPacketsIfUnknown: Boolean,
        process: ProbeProcess,
    ): MediaInfo {
        if (!file.exists()) {
            AppLog.w(TAG, "探测目标不存在：${file.absolutePath}")
            return MediaInfo.EMPTY
        }
        val canonicalPath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val length = file.length()
        val lastModified = file.lastModified()
        val fullKey = LocalProbeCacheKey(canonicalPath, length, lastModified, ffmpegPath, countPackets = true)
        val streamsKey = LocalProbeCacheKey(canonicalPath, length, lastModified, ffmpegPath, countPackets = false)
        synchronized(cacheLock) {
            localProbeCache[fullKey]?.let { return it }
            if (!countPacketsIfUnknown) {
                localProbeCache[streamsKey]?.let { return it }
            } else {
                // 若此前仅测流信息时已拿到可靠时长或不含视频流，无需重跑 -count_packets
                localProbeCache[streamsKey]?.takeIf { !it.hasVideo || it.durationMillis > 0L }?.let { return it }
            }
        }
        val probed = probeLocation(
            resolveFfprobe(ffmpegPath), file.absolutePath, file.name, DEFAULT_TIMEOUT_MILLIS, process,
            file = file, countPacketsIfUnknown = countPacketsIfUnknown,
        )
        // 探测中途被关闭/中断时结果不可信（-count_packets 可能被静默跳过），绝不写入进程级缓存。
        val interrupted = process.isClosed() || Thread.currentThread().isInterrupted
        val storeKey = when {
            probed == MediaInfo.EMPTY || interrupted -> null
            // 有视频流但时长仍未知：完整探测时说明 -count_packets 失败/超时/等槽位超时，不缓存以便下次重试；
            // 仅测流信息时按「流信息」键缓存，不会被完整探测误命中。
            probed.hasVideo && probed.durationMillis <= 0L -> if (countPacketsIfUnknown) null else streamsKey
            else -> fullKey
        }
        if (storeKey != null) {
            synchronized(cacheLock) {
                localProbeCache[storeKey] = probed
            }
        }
        return probed
    }

    /** 显式失效指定文件的全部探测缓存（转封装/修复原地覆写、保留 mtime 的替换等场景调用）。 */
    fun invalidate(file: File) {
        val canonicalPath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val absolutePath = file.absolutePath
        synchronized(cacheLock) {
            localProbeCache.keys.removeIf { it.canonicalPath == canonicalPath || it.canonicalPath == absolutePath }
        }
    }

    private fun probeLocation(
        ffprobe: String,
        location: String,
        name: String,
        timeoutMillis: Long,
        process: ProbeProcess,
        file: File? = null,
        countPacketsIfUnknown: Boolean = false,
        stream: String? = null,
    ): MediaInfo {
        if (timeoutMillis <= 0L) return MediaInfo.EMPTY
        val remote = file == null
        val args = buildList {
            addAll(listOf(ffprobe, "-v", "error"))
            if (remote) addAll(listOf("-rw_timeout", "8000000"))
            if (stream != null) addAll(listOf("-select_streams", stream))
            addAll(listOf("-print_format", "json", "-show_streams", "-show_format", "-i", location))
        }
        val json = readProbeOutput(args, timeoutMillis, name, process)
        if (json.isNullOrBlank()) return MediaInfo.EMPTY

        return try {
            val root = JSONObject(json)
            val streams = root.optJSONArray("streams")
            var video: JSONObject? = null
            var audio: JSONObject? = null
            if (streams != null) {
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    when (s.optString("codec_type")) {
                        // MP3/M4A 封面也以 video 流报告，不能当作远程视频解码。
                        "video" -> if (video == null && (!remote || s.optJSONObject("disposition")?.optInt("attached_pic") != 1)) video = s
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
            val videoDurationSec = video?.optString("duration")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
            val audioDurationSec = audio?.optString("duration")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
            val streamDuration = videoDurationSec.takeIf { it > 0.0 } ?: audioDurationSec
            var seconds = formatDuration.takeIf { it > 0.0 } ?: streamDuration

            // 直播录制的 FLV **容器和流都不带 duration**（ffprobe 报 N/A）。
            // 优先 O(1) 读取 FLV 首尾媒体 tag 时间戳差值（精确且不受 30fps 被 r_frame_rate 报成 60fps 的影响）；
            // 读取不到时再退回 `-count_packets` ÷ fps 反推。
            if (file != null && seconds <= 0.0 && file.extension.equals("flv", ignoreCase = true)) {
                val flvMs = com.liverec.desktop.recorder.Flv.probeFlvDurationMillis(file)
                if (flvMs > 0L) {
                    seconds = flvMs / 1000.0
                }
            }
            if (file != null && countPacketsIfUnknown && seconds <= 0.0 && video != null) {
                val packetFps = parseRational(video.optString("avg_frame_rate"))
                    .takeIf { it in 1.0..240.0 }
                    ?: fps
                seconds = durationByPacketCount(file, ffprobe, packetFps, process)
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
                fileSizeBytes = file?.length()?.coerceAtLeast(0L) ?: 0L,
                videoDurationMillis = (videoDurationSec * 1000).toLong().coerceAtLeast(0L),
                audioDurationMillis = (audioDurationSec * 1000).toLong().coerceAtLeast(0L),
                pixelFormat = video?.optString("pix_fmt").orEmpty(),
                videoStreamIndex = video?.optInt("index", -1) ?: -1,
                audioStreamIndex = audio?.optInt("index", -1) ?: -1,
            )
        } catch (e: InterruptedException) {
            throw e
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
    private fun durationByPacketCount(file: File, ffprobe: String, fps: Double, process: ProbeProcess): Double {
        if (fps <= 0.0) return 0.0
        val args = listOf(
            ffprobe, "-v", "error", "-select_streams", "v:0", "-count_packets",
            "-show_entries", "stream=nb_read_packets", "-of", "csv=p=0", "-i", file.absolutePath,
        )
        val text = readProbeOutput(args, 60_000L, file.name, process) ?: return 0.0
        val packets = text.lineSequence().firstOrNull()?.trim()?.toLongOrNull() ?: return 0.0
        return if (packets > 0L) packets.toDouble() / fps else 0.0
    }

    private fun readProbeOutput(args: List<String>, timeoutMillis: Long, name: String, process: ProbeProcess): String? {
        if (timeoutMillis <= 0L || process.isClosed()) return null
        val start = System.nanoTime()
        val budget = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val acquired = try {
            probeSemaphore.tryAcquire(budget, TimeUnit.NANOSECONDS)
        } catch (e: InterruptedException) {
            throw e
        }
        if (!acquired) {
            AppLog.w(TAG, "ffprobe 等待并发槽位超时（${timeoutMillis}ms）：$name")
            return null
        }
        try {
            val remainingBeforeStart = budget - (System.nanoTime() - start)
            if (remainingBeforeStart <= 0L || process.isClosed()) return null
            val p = try {
                process.start(args) ?: return null
            } catch (e: InterruptedException) {
                throw e // runInterruptible 会将阻塞等待中的中断转为协程取消
            } catch (e: Exception) {
                AppLog.w(TAG, "ffprobe 启动失败：${e.message}")
                return null
            }
            val drain = FutureTask { p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } }
            try {
                Thread(drain, "liverec-ffprobe-stdout").apply { isDaemon = true; start() }
                // 不能先 readText()：远端不发数据时，必须先让调用线程的等待到期。
                val remaining = budget - (System.nanoTime() - start)
                if (!p.waitFor(TimeUnit.NANOSECONDS.toMillis(remaining.coerceAtLeast(0L)), TimeUnit.MILLISECONDS)) {
                    throw TimeoutException()
                }
                val text = drain.get((budget - (System.nanoTime() - start)).coerceAtLeast(0L), TimeUnit.NANOSECONDS)
                val exitCode = p.exitValue()
                if (exitCode != 0 && text.isBlank() && !process.isClosed()) {
                    AppLog.w(TAG, "ffprobe 返回空输出（exit=$exitCode）：$name")
                }
                return text.takeIf { exitCode == 0 || it.isNotBlank() }
            } catch (e: TimeoutException) {
                AppLog.w(TAG, "ffprobe 探测超时（${timeoutMillis}ms）：$name")
                return null
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "ffprobe 输出读取失败：${e.message}")
                return null
            } finally {
                process.finish(p)
                drain.cancel(true)
            }
        } finally {
            probeSemaphore.release()
        }
    }

    /** 控制器关闭时既能同步结束探测，也能封住「刚检查完取消、尚未启动子进程」的窗口。 */
    internal class ProbeProcess : AutoCloseable {
        private var active: Process? = null
        private var closed = false

        @Synchronized
        fun isClosed(): Boolean = closed

        @Synchronized
        fun start(args: List<String>): Process? {
            if (closed) return null
            if (Thread.currentThread().isInterrupted) throw InterruptedException("媒体探测已取消")
            val builder = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD)
            stripProxyEnvironment(builder.environment())
            return builder.start().also { active = it }
        }

        fun finish(process: Process) {
            synchronized(this) {
                if (active === process) {
                    active = null
                }
            }
            if (process.isAlive) process.terminatePlayerProcess()
        }

        /** 原子标记关闭并摘除当前活跃子进程，供调用方在后台线程安全销毁而不阻塞 UI。 */
        @Synchronized
        fun detachActiveAndClose(): Process? {
            closed = true
            val current = active
            active = null
            return current
        }

        override fun close() {
            val current = detachActiveAndClose()
            if (current != null && current.isAlive) {
                current.terminatePlayerProcess()
            }
        }
    }

    /**
     * 解析合理帧率：优先使用 `r_frame_rate`，若为伪帧率（如 `1000/1`）或缺失再回退 `avg_frame_rate` 或 30fps。
     */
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

    internal fun resolveFfprobe(ffmpegPath: String): String =
        com.liverec.desktop.postprocess.FFmpegEngine.resolveFfprobePath(ffmpegPath)
}

/** 回环媒体 URL 带有会话令牌，不能交给子进程继承的代理。 */
internal fun stripProxyEnvironment(env: MutableMap<String, String>) {
    env.keys.removeIf {
        it.equals("http_proxy", ignoreCase = true) ||
            it.equals("https_proxy", ignoreCase = true) ||
            it.equals("all_proxy", ignoreCase = true)
    }
}
