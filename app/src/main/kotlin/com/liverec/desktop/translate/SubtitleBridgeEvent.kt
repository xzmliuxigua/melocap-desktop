package com.liverec.desktop.translate

import org.json.JSONObject

/**
 * 字幕桥子进程 stdout 上的一个事件。
 *
 * 桥接脚本每行写一个 JSON。**不是每行都是事件**：Python 侧那些库会往 stdout
 * 打自己的日志（`[Transcriber] ...`、`[VAD] ...`），所以这里对认不出的行
 * 一律返回 null 让调用方跳过，而不是当成错误把整个任务判死。
 */
sealed interface SubtitleBridgeEvent {

    /** 阶段推进 + 进度。 */
    data class Progress(val stage: String, val fraction: Float) : SubtitleBridgeEvent

    /** 识别并翻译好的一句。 */
    data class Segment(
        val index: Int,
        val startMs: Long,
        val endMs: Long,
        val source: String,
        val translation: String,
    ) : SubtitleBridgeEvent

    /** `.srt` 已落盘。 */
    data class SrtWritten(
        val path: String,
        val cues: Int,
        val durationMs: Long,
        val segments: Int,
        val failedTranslations: Int,
    ) : SubtitleBridgeEvent

    /** 烧了字幕的 mp4 已落盘。 */
    data class Burned(val path: String) : SubtitleBridgeEvent

    /** 可恢复的问题：任务继续，但用户该知道。 */
    data class Warning(val message: String) : SubtitleBridgeEvent

    /** 任务失败。 */
    data class Error(val message: String, val detail: String = "") : SubtitleBridgeEvent

    /** 全部结束。 */
    data class Done(val elapsedSec: Float) : SubtitleBridgeEvent

    companion object {
        fun parse(line: String): SubtitleBridgeEvent? {
            val text = line.trim()
            if (!text.startsWith("{")) return null
            val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
            return when (json.optString("kind")) {
                "progress" -> Progress(
                    stage = json.optString("stage"),
                    fraction = json.optDouble("fraction", 0.0).toFloat(),
                )
                "segment" -> Segment(
                    index = json.optInt("index"),
                    startMs = json.optLong("startMs"),
                    endMs = json.optLong("endMs"),
                    source = json.optString("source"),
                    translation = json.optString("translation"),
                )
                "srt" -> SrtWritten(
                    path = json.optString("path"),
                    cues = json.optInt("cues"),
                    durationMs = json.optLong("durationMs"),
                    segments = json.optInt("segments"),
                    failedTranslations = json.optInt("failedTranslations"),
                )
                "burned" -> Burned(path = json.optString("path"))
                "warn" -> Warning(message = json.optString("message"))
                "error" -> Error(
                    message = json.optString("message"),
                    detail = json.optString("detail"),
                )
                "done" -> Done(elapsedSec = json.optDouble("elapsedSec", 0.0).toFloat())
                else -> null
            }
        }
    }
}
