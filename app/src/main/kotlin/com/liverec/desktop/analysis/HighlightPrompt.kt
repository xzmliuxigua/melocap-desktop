package com.liverec.desktop.analysis

import com.liverec.desktop.translate.SubtitleBridge
import org.json.JSONArray
import org.json.JSONObject

/** 一条切片建议。 */
data class HighlightSuggestion(
    val startMillis: Long,
    val endMillis: Long,
    val title: String,
    val reason: String,
    val score: Int,
)

/** 一个分钟的素材摘要。 */
data class MinuteDigest(
    val minute: Int,
    val danmakuCount: Int,
    val topDanmaku: List<String>,
    val subtitleText: String,
)

/**
 * 把弹幕与字幕压成一份紧凑的时间线摘要，喂给模型。
 *
 * 为什么不直接把原始 JSONL 丢过去：一场 3 小时的直播有几万条弹幕、
 * 几千句字幕，轻松超过上下窗。按分钟聚合后只剩几百行，
 * 而峰值信息恰恰就在那几行里。
 *
 * @param maxChars 字符预算。超出时**优先保留弹幕峰值分钟**，
 *   因为那几分钟最可能是切片候选。
 */
fun buildTimelineDigest(
    subtitles: List<SubtitleBridge.Cue>,
    danmakuTimes: List<Long>,
    totalMillis: Long,
    maxChars: Int = 12_000,
): String {
    if (totalMillis <= 0L) return ""

    val totalMinutes = ((totalMillis + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    val danmakuCounts = IntArray(totalMinutes)
    for (t in danmakuTimes) {
        val minute = (t / 60_000L).toInt()
        if (minute in 0 until totalMinutes) danmakuCounts[minute]++
    }

    val subtitleByMinute = Array(totalMinutes) { StringBuilder() }
    for (cue in subtitles) {
        val minute = (cue.startMillis / 60_000L).toInt()
        if (minute !in 0 until totalMinutes) continue
        val text = cue.source.trim()
        if (text.isEmpty()) continue
        val line = subtitleByMinute[minute]
        if (line.length < 400) {
            if (line.isNotEmpty()) line.append(' ')
            line.append(text)
        }
    }

    val peakThreshold = (danmakuCounts.maxOrNull() ?: 0) * 0.6
    val rows = (0 until totalMinutes).map { minute ->
        MinuteDigest(
            minute = minute,
            danmakuCount = danmakuCounts[minute],
            topDanmaku = emptyList(),
            subtitleText = subtitleByMinute[minute].toString(),
        )
    }

    fun render(d: MinuteDigest): String {
        // 按分钟编号直接出现，不拆成时:分。一场 100 分钟的直播里，
        // 第 50 分钟就是 [50:00]，而不是 [00:50]—— 后者会让模型误以为是开头。
        val stamp = String.format(java.util.Locale.ROOT, "%02d:00", d.minute)
        val sub = if (d.subtitleText.isBlank()) "（无字幕）" else d.subtitleText
        return "[$stamp] 弹幕 ${d.danmakuCount} 条 | $sub"
    }

    // 超预算时按峰值优先保留
    val all = rows.joinToString("\n", transform = ::render)
    if (all.length <= maxChars) return all

    // 优先级：峰值分钟 > 有弹幕的分钟 > 全零分钟。
    // 全零分钟只在预算富余时才补充——它们几乎不可能是切片候选。
    val ranked = rows.sortedWith(
        compareByDescending<MinuteDigest> { it.danmakuCount >= peakThreshold && it.danmakuCount > 0 }
            .thenByDescending { it.danmakuCount },
    )
    val chosen = mutableListOf<MinuteDigest>()
    var used = 0
    for (d in ranked) {
        val line = render(d)
        if (used + line.length + 1 > maxChars) continue
        chosen += d
        used += line.length + 1
    }
    return chosen.sortedBy { it.minute }.joinToString("\n", transform = ::render)
}

/** 组装发给模型的完整提示词。 */
fun buildPrompt(
    roomTitle: String?,
    digest: String,
    hasSubtitles: Boolean,
    totalMillis: Long,
): String {
    val hours = totalMillis / 3_600_000
    val minutes = (totalMillis % 3_600_000) / 60_000
    val length = if (hours > 0) "${hours} 小时 ${minutes} 分" else "${minutes} 分钟"
    val subtitleNote = if (hasSubtitles) {
        "下面同时给出了逐分钟的语音字幕。"
    } else {
        "本场没有字幕，只能凭弹幕密度与弹幕内容判断，请在理由里说明依据仅为弹幕。"
    }
    return buildString {
        appendLine("你是一位直播内容编辑。下面是一场时长 $length 的直播录像的逐分钟摘要。")
        appendLine(subtitleNote)
        if (!roomTitle.isNullOrBlank()) appendLine("房间标题：$roomTitle")
        appendLine()
        appendLine("请找出 3 到 8 个最适合剪成短视频的片段，每段 30 秒到 5 分钟。")
        appendLine("判断依据：弹幕密度峰值、字幕里的情绪与事件、主播的金句或笑点。")
        appendLine("不要选没有任何互动的平淡段。时间必须落在 0 到 ${totalMillis / 1000} 秒内。")
        appendLine()
        appendLine("严格只输出一个 JSON 数组，不要任何其他文字：")
        appendLine("""[{"start": 开始秒, "end": 结束秒, "title": "一句标题", "reason": "为什么选它", "score": 0到100}]""")
        appendLine()
        appendLine("时间线摘要：")
        append(digest)
    }
}

/**
 * 容错解析模型输出。
 *
 * 模型很容易把 JSON 包在 ```json 围栏里，或在前后说一堆废话。
 * 这里只找第一个 `[` 到最后一个 `]`，中间交给 JSONArray。
 */
fun parseHighlights(raw: String, totalMillis: Long): List<HighlightSuggestion> {
    val start = raw.indexOf('[')
    val end = raw.lastIndexOf(']')
    if (start < 0 || end <= start) return emptyList()
    val body = raw.substring(start, end + 1)
    val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()

    val out = ArrayList<HighlightSuggestion>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val startMs = (obj.optDouble("start", -1.0) * 1000).toLong()
        val endMs = (obj.optDouble("end", -1.0) * 1000).toLong()
        if (startMs < 0L || endMs <= startMs) continue
        val clampedStart = startMs.coerceIn(0L, totalMillis)
        val clampedEnd = endMs.coerceIn(clampedStart + 1_000L, totalMillis)
        if (clampedEnd <= clampedStart) continue
        out += HighlightSuggestion(
            startMillis = clampedStart,
            endMillis = clampedEnd,
            title = obj.optString("title").trim().ifEmpty { "未命名片段" },
            reason = obj.optString("reason").trim(),
            score = obj.optInt("score", 60).coerceIn(0, 100),
        )
    }
    return out.sortedByDescending { it.score }
}

/** 把建议序列化成 `highlights.json`。 */
fun encodeHighlights(model: String, items: List<HighlightSuggestion>): String {
    val json = JSONObject().apply {
        put("version", 1)
        put("model", model)
        put("createdAtMillis", System.currentTimeMillis())
        put(
            "items",
            JSONArray().apply {
                items.forEach { item ->
                    put(
                        JSONObject().apply {
                            put("startMillis", item.startMillis)
                            put("endMillis", item.endMillis)
                            put("title", item.title)
                            put("reason", item.reason)
                            put("score", item.score)
                        },
                    )
                }
            },
        )
    }
    return json.toString(2)
}

/** 读回 `highlights.json`。文件不存在或损坏返回空列表。 */
fun decodeHighlights(file: java.io.File): List<HighlightSuggestion> {
    if (!file.isFile) return emptyList()
    return runCatching {
        val root = JSONObject(file.readText())
        val items = root.optJSONArray("items") ?: return emptyList()
        buildList {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                add(
                    HighlightSuggestion(
                        startMillis = obj.optLong("startMillis", 0L),
                        endMillis = obj.optLong("endMillis", 0L),
                        title = obj.optString("title"),
                        reason = obj.optString("reason"),
                        score = obj.optInt("score", 0),
                    ),
                )
            }
        }
    }.getOrElse { emptyList() }
}
