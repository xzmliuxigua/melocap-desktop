package com.liverec.desktop.analysis

import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Image timestamp is in the source's concatenated timeline, not wall-clock time. */
data class AiImage(val atMillis: Long, val base64: String)
data class HighlightMedia(val file: File, val durationMillis: Long)

fun chooseFrameTimes(totalMillis: Long, activity: List<Long>, count: Int = 12): List<Long> {
    if (totalMillis <= 0 || count <= 0) return emptyList()
    val result = linkedSetOf<Long>()
    val uniform = (count + 1) / 2
    repeat(uniform) { result += ((it + 0.5) * totalMillis / uniform).toLong().coerceAtMost(totalMillis - 1) }
    activity.filter { it in 0 until totalMillis }.groupingBy { it / 60000 }.eachCount()
        .entries.sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key })
        .take(count - uniform).forEach { result += it.key * 60000 + minOf(60000L, totalMillis - it.key * 60000) / 2 }
    var i = 0
    while (result.size < count && i < count * 3) {
        result += ((i + 0.5) * totalMillis / (count * 3)).toLong().coerceAtMost(totalMillis - 1)
        i++
    }
    return result.sorted()
}

suspend fun extractHighlightFrame(media: List<HighlightMedia>, atMillis: Long, ffmpeg: String): AiImage? = withContext(Dispatchers.IO) {
    var start = 0L
    val part = media.firstOrNull { part ->
        if (atMillis < start + part.durationMillis) true else { start += part.durationMillis; false }
    } ?: return@withContext null
    val dir = Files.createTempDirectory("liverec-vision-").toFile()
    val output = File(dir, "frame.jpg")
    val log = File(dir, "ffmpeg.log")
    var process: Process? = null
    try {
        currentCoroutineContext().ensureActive()
        process = ProcessBuilder(ffmpeg, "-hide_banner", "-loglevel", "error", "-ss",
            String.format(Locale.US, "%.3f", (atMillis - start) / 1000.0), "-i", part.file.absolutePath,
            "-frames:v", "1", "-vf", "scale=640:-2", "-q:v", "4", "-y", output.absolutePath)
            .redirectErrorStream(true).redirectOutput(log).start()
        val done = runInterruptible { process.waitFor(15, TimeUnit.SECONDS) }
        if (!done || process.exitValue() != 0 || !output.isFile || output.length() > 2_000_000) null
        else AiImage(atMillis, Base64.getEncoder().encodeToString(output.readBytes()))
    } finally {
        process?.let { if (it.isAlive) { it.destroyForcibly(); it.waitFor(2, TimeUnit.SECONDS) } }
        dir.deleteRecursively()
    }
}

object MultimodalHighlights {
    suspend fun analyze(
        files: List<File>, sessionDir: File?, config: MonitorConfig,
        template: HighlightTemplate, onProgress: (String) -> Unit, importedSubtitles: List<SubtitleCue>? = null,
    ): AiClient.Result {
        if (!AiHighlightsAvailability.enabled) return AiClient.Result.Failed(AiHighlightsAvailability.message)
        return analyzeCore(files, sessionDir, config, template, onProgress, importedSubtitles)
    }

    internal suspend fun analyzeCore(
        files: List<File>, sessionDir: File?, config: MonitorConfig,
        template: HighlightTemplate, onProgress: (String) -> Unit, importedSubtitles: List<SubtitleCue>? = null,
    ): AiClient.Result = withContext(Dispatchers.IO) {
        require(files.isNotEmpty()) { "没有视频素材" }
        val profile = config.aiProfiles.firstOrNull { it.id == config.activeAiProfileId }
            ?: return@withContext AiClient.Result.Failed("请先配置分析模型")
        if (!AiClient.hasKey(profile)) return@withContext AiClient.Result.Failed("分析模型未配置密钥")
        val ffmpeg = FFmpegEngine.resolveFfmpegPath(config.ffmpegPath)
        onProgress("读取弹幕和字幕")
        val media = files.map { HighlightMedia(it, FFmpegEngine.probeDurationMillis(it, ffmpeg)) }
        require(media.all { it.durationMillis > 0 }) { "有素材无法读取时长，无法对齐分析时间" }
        val total = media.sumOf { it.durationMillis }
        val dir = sessionDir ?: files.first().parentFile
        val items = if (sessionDir != null) DanmakuStore.read(dir) else emptyList()
        val subtitles = importedSubtitles ?: loadHighlightSubtitles(dir, files.first())
        val digest = buildTimelineDigest(subtitles, items.map { it.atMillis }, total, items)
        var visual = "未使用画面识别。"
        if (config.visionAiProfileId.isNotBlank()) {
            val vision = config.aiProfiles.firstOrNull { it.id == config.visionAiProfileId }
                ?: return@withContext AiClient.Result.Failed("图像模型配置已失效")
            if (!AiClient.hasKey(vision)) return@withContext AiClient.Result.Failed("图像模型未配置密钥")
            val frames = mutableListOf<AiImage>()
            val times = chooseFrameTimes(total, items.map { it.atMillis }, config.aiFrameCount.coerceIn(4, 24))
            for ((index, time) in times.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress("提取画面 ${index + 1}/${times.size}")
                extractHighlightFrame(media, time, ffmpeg)?.let(frames::add)
            }
            if (frames.isEmpty()) return@withContext AiClient.Result.Failed("没有提取到可识别画面")
            val summaries = mutableListOf<String>()
            for ((index, batch) in frames.chunked(4).withIndex()) {
                onProgress("识别画面 ${index + 1}/${(frames.size + 3) / 4}")
                summaries += AiClient.describeImagesCore(vision, batch)
            }
            visual = summaries.joinToString("\n")
        }
        if (items.isEmpty() && subtitles.isEmpty() && config.visionAiProfileId.isBlank()) {
            return@withContext AiClient.Result.Failed("没有弹幕或字幕，请配置图像模型或导入字幕")
        }
        onProgress("综合分析")
        val prompt = buildPrompt(null, digest, subtitles.isNotEmpty(), total, template) +
            "\n画面抽样（非完整视频，未采样处不推测）：\n$visual\n综合可用的弹幕、字幕与画面；理由一句话，只保留具体依据。"
        val result = AiClient.analyzeCore(profile, prompt, total)
        if (result is AiClient.Result.Ok && sessionDir != null) {
            AtomicFiles.writeTextAtomic(File(dir, "highlights.json"), encodeHighlights(profile.model, result.items), Charsets.UTF_8)
        }
        result
    }
}
