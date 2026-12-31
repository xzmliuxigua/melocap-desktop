package com.liverec.desktop.recorder

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一个已完成分段在**整场视频时间轴**上的位置。
 *
 * @param name 分段文件名（`seg_000.flv`）
 * @param startMillis 起点，等于前序各段时长之和
 * @param durationMillis 该段的实测时长
 */
data class SegmentSpan(
    val name: String,
    val startMillis: Long,
    val durationMillis: Long,
) {
    val endMillis: Long get() = startMillis + durationMillis
}

/**
 * 从已知的各段时长推出累加起点。
 *
 * 为什么不用 `SegmentWriter.durationMillis()` 直接累加：它是 `last - first`，
 * 每一段都会少掉一个帧间隔，一场 6 小时、每 30 分钟切一段的录制
 * 累计下来会漂几百毫秒。录制器传入的应该是
 * `maxOutputTs` 的差值（首尾均含），这里只负责累加。
 */
fun buildSegmentSpans(durations: List<Pair<String, Long>>): List<SegmentSpan> {
    var cursor = 0L
    return durations.map { (name, duration) ->
        val span = SegmentSpan(name, cursor, duration.coerceAtLeast(0L))
        cursor += span.durationMillis
        span
    }
}

/**
 * 写入 `session.json` 的 `segments` 数组。
 *
 * 存在 `session.json` 而不另建文件：`SessionMeta` 本就是会话事实的单一来源，
 * 再开一个文件就有两个地方可能不一致。
 */
fun encodeSegmentSpans(spans: List<SegmentSpan>): JSONArray = JSONArray().apply {
    spans.forEach { span ->
        put(
            JSONObject().apply {
                put("name", span.name)
                put("startMillis", span.startMillis)
                put("durationMillis", span.durationMillis)
            },
        )
    }
}

/**
 * 读回来。容错：任何一行损坏只丢该条，不影响其余。
 *
 * 缺字段的条目也被跳过 —— 宁可少一段，不要拿 0 去造一个错误的时间轴。
 */
fun decodeSegmentSpans(array: JSONArray?): List<SegmentSpan> {
    if (array == null) return emptyList()
    val out = ArrayList<SegmentSpan>(array.length())
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
        if (!obj.has("startMillis") || !obj.has("durationMillis")) continue
        val start = obj.optLong("startMillis", -1L)
        val duration = obj.optLong("durationMillis", -1L)
        if (start < 0L || duration < 0L) continue
        out += SegmentSpan(name, start, duration)
    }
    return out
}

/**
 * 把一个场次的累计时长与已知分段对齐。
 *
 * 老会话（本功能上线前录的）没有 `segments` 数组。这时返回 `null`，
 * 调用方应回退到「按文件名排序、不带偏移」，而不是猜一个偏移出来。
 */
fun spansOrNull(spans: List<SegmentSpan>): List<SegmentSpan>? = spans.ifEmpty { null }
