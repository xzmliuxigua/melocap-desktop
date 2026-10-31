package com.liverec.desktop.translate

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 录制期自动字幕。
 *
 * 每完成一个分段就把它丢给本机西瓜翻译识别，逐行追加写 `subtitles.jsonl`。
 * 录制不等它 —— 队列满了就丢弃，录制优先。
 *
 * ## 为什么并发固定为 1
 *
 * SenseVoice 是 CPU 密型的。一台机器同时跑两路识别，
 * 录制本身的写盘与拉流会被抢占，得不偿失。
 * 一个 30 分钟分段识别完再识别下一个，落后一两分钟完全可接受。
 *
 * ## 为什么写 JSONL 而不是直接写 SRT
 *
 * 分段是一个个来的，而 SRT 的编号与时间轴必须全局连续。
 * 每段各写一个 SRT 的话，播放器没法把它当成一场。
 * JSONL 可以无脑追加，会话结束时一次性合并。
 */
object AutoSubtitleService {

    private const val TAG = "AutoSubtitle"
    const val FILE_NAME = "subtitles.jsonl"
    private const val QUEUE_CAPACITY = 8
    private const val DRAIN_TIMEOUT_MILLIS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Job>(QUEUE_CAPACITY)
    private val dropped = AtomicInteger(0)

    private data class Job(
        val sessionDir: File,
        val segment: File,
        val startMillis: Long,
        val engine: String,
        val translate: Boolean,
        val language: String,
    )

    /** 当前正在识别的分段名，供 UI 显示。 */
    val currentSegment = AtomicReference<String?>(null)

    @Volatile
    private var worker: kotlinx.coroutines.Job? = null

    /** 确保工作协程已启动。幂等。 */
    fun ensureStarted() {
        if (worker?.isActive == true) return
        synchronized(this) {
            if (worker?.isActive == true) return
            worker = scope.launch {
                for (job in queue) {
                    runOne(job)
                }
            }
        }
    }

    /**
     * 一个分段完成了。入队；队列满则丢弃并记日志。
     *
     * **不能阻塞**：这个函数在录制器的收尾路径上被调用。
     */
    fun onSegmentClosed(
        sessionDir: File,
        segment: File,
        startMillis: Long,
        engine: String,
        translate: Boolean,
        language: String,
    ) {
        ensureStarted()
        val job = Job(sessionDir, segment, startMillis, engine, translate, language)
        val result = queue.trySend(job)
        if (result.isFailure) {
            dropped.incrementAndGet()
            AppLog.w(TAG, "字幕队列已满，跳过 ${segment.name}（累计丢弃 ${dropped.get()} 个）")
        }
    }

    private fun runOne(job: Job) {
        currentSegment.set(job.segment.name)
        try {
            val out = File.createTempFile("liverec-seg-", ".srt")
            val outcome = SubtitleBridge.run(
                video = job.segment,
                burn = false,
                mode = "both",
                asrEngine = job.engine,
                asrOnly = !job.translate,
                outFile = out,
            )
            out.delete()

            if (!outcome.ok && outcome.cueList.isEmpty()) {
                AppLog.w(TAG, "${job.segment.name} 字幕识别失败：${outcome.error}")
                return
            }
            appendCues(job.sessionDir, job.startMillis, outcome.cueList)
            AppLog.i(TAG, "${job.segment.name} 字幕完成：${outcome.cueList.size} 句")
        } catch (e: Exception) {
            AppLog.w(TAG, "${job.segment.name} 字幕异常：${e.message}", e)
        } finally {
            currentSegment.set(null)
        }
    }

    private fun appendCues(sessionDir: File, offsetMillis: Long, cues: List<SubtitleBridge.Cue>) {
        if (cues.isEmpty()) return
        val file = File(sessionDir, FILE_NAME)
        try {
            file.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (cue in cues) {
                    val json = JSONObject().apply {
                        put("s", cue.startMillis + offsetMillis)
                        put("e", cue.endMillis + offsetMillis)
                        put("x", cue.source)
                        put("y", cue.translation)
                    }
                    writer.write(json.toString())
                    writer.newLine()
                }
                writer.flush()
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "写 subtitles.jsonl 失败：${e.message}", e)
        }
    }

    /**
     * 会话结束时调用：等队列清空（有超时），然后合并成 `session.srt`。
     *
     * 超时是必要的：一个 3 小时录播的最后一段可能要几分钟，
     * 但用户点了停止就不该被拖着。
     */
    suspend fun finishSession(sessionDir: File) = withContext(Dispatchers.IO) {
        withTimeoutOrNull(DRAIN_TIMEOUT_MILLIS) {
            // 等待已入队的处理完。队列不可能“空”可查，
            // 所以用“当前没有正在识别的分段”作为空闲信号。
            while (currentSegment.get() != null) {
                kotlinx.coroutines.delay(200)
            }
        }
        mergeToSrt(sessionDir)
    }

    private fun mergeToSrt(sessionDir: File) {
        val source = File(sessionDir, FILE_NAME)
        if (!source.isFile) return
        val cues = readCues(source)
        if (cues.isEmpty()) return
        val target = File(sessionDir, "session.srt")
        try {
            target.writeText(formatSrt(cues), Charsets.UTF_8)
            AppLog.i(TAG, "已合并字幕 ${cues.size} 句 → ${target.name}")
        } catch (e: Exception) {
            AppLog.w(TAG, "合并 session.srt 失败：${e.message}", e)
        }
    }

    /** 读回 JSONL。任何一行损坏只丢该条。 */
    fun readCues(file: File): List<SubtitleBridge.Cue> {
        if (!file.isFile) return emptyList()
        val out = ArrayList<SubtitleBridge.Cue>()
        file.forEachLine(Charsets.UTF_8) { line ->
            if (line.isBlank()) return@forEachLine
            runCatching {
                val json = JSONObject(line)
                val start = json.optLong("s", -1L)
                val end = json.optLong("e", -1L)
                if (start < 0L || end <= start) return@runCatching
                out += SubtitleBridge.Cue(
                    startMillis = start,
                    endMillis = end,
                    source = json.optString("x"),
                    translation = json.optString("y"),
                )
            }
        }
        return out.sortedBy { it.startMillis }
    }

    /** 渲染成 SRT。双语时原文在上、译文在下。 */
    fun formatSrt(cues: List<SubtitleBridge.Cue>): String = buildString {
        cues.forEachIndexed { index, cue ->
            append(index + 1).append('\n')
            append(srtTime(cue.startMillis)).append(" --> ").append(srtTime(cue.endMillis)).append('\n')
            append(cue.source.trim()).append('\n')
            if (cue.translation.isNotBlank()) append(cue.translation.trim()).append('\n')
            append('\n')
        }
    }

    private fun srtTime(millis: Long): String {
        val total = millis.coerceAtLeast(0L)
        val h = total / 3_600_000
        val m = (total % 3_600_000) / 60_000
        val s = (total % 60_000) / 1000
        val ms = total % 1000
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d,%03d", h, m, s, ms)
    }
}
