package com.liverec.desktop.danmaku

import java.awt.Font
import java.awt.font.FontRenderContext

/**
 * 一条弹幕切出来的一段：要么是一段文字，要么是一个表情图。
 */
internal sealed interface Segment {
    val width: Float

    data class Text(val text: String, override val width: Float) : Segment

    data class Emote(
        val token: String,
        val url: String,
        val fallbackText: String,
        override val width: Float,
    ) : Segment
}

internal class Split(
    val segments: List<Segment>,
    val matched: Int,
    val degraded: Int,
    val wholeCount: Int = 0,
)

/**
 * 把一条弹幕的文本切成段。
 */
internal fun splitSegments(
    text: String,
    emotes: Map<String, EmoteSpec>,
    emoteWidth: (EmoteSpec) -> Float?,
    measure: (String) -> Float,
): Split {
    if (text.isEmpty()) return EMPTY_SPLIT
    if (emotes.isEmpty()) return Split(listOf(Segment.Text(text, measure(text))), matched = 0, degraded = 0)

    // 「整条弹幕就是一张图」：B站 的大表情（房间表情 / 主播自定义表情）
    if (!text.startsWith("[")) {
        emotes[text]?.let { spec ->
            val fallback = spec.descript.ifEmpty { text }
            val width = emoteWidth(spec)
            return if (width != null && width > 0f) {
                Split(
                    listOf(Segment.Emote(text, spec.url, fallback, width)),
                    matched = 1,
                    degraded = 0,
                    wholeCount = 1,
                )
            } else {
                Split(
                    listOf(Segment.Text(fallback, measure(fallback))),
                    matched = 1,
                    degraded = 1,
                    wholeCount = 1,
                )
            }
        }
        val collapsed = COLLAPSED_SUFFIX_REGEX.matchEntire(text)
        if (collapsed != null) {
            val base = collapsed.groupValues[1]
            val suffix = collapsed.groupValues[2]
            emotes[base]?.let { spec ->
                val fallback = spec.descript.ifEmpty { base }
                val width = emoteWidth(spec)
                return if (width != null && width > 0f) {
                    Split(
                        listOf(
                            Segment.Emote(base, spec.url, fallback, width),
                            Segment.Text(suffix, measure(suffix)),
                        ),
                        matched = 1,
                        degraded = 0,
                        wholeCount = 1,
                    )
                } else {
                    val degradedText = fallback + suffix
                    Split(
                        listOf(Segment.Text(degradedText, measure(degradedText))),
                        matched = 1,
                        degraded = 1,
                        wholeCount = 1,
                    )
                }
            }
        }
    }

    val out = ArrayList<Segment>(4)
    var matched = 0
    var degraded = 0
    var pendingStart = 0
    var i = 0
    while (i < text.length) {
        if (text[i] != '[') {
            i++
            continue
        }
        val close = text.indexOf(']', i + 1)
        if (close < 0) break
        val token = text.substring(i, close + 1)
        val spec = emotes[token]
        if (spec == null) {
            i++
            continue
        }

        if (i > pendingStart) {
            val chunk = text.substring(pendingStart, i)
            out += Segment.Text(chunk, measure(chunk))
        }
        matched++
        val width = emoteWidth(spec)
        if (width != null && width > 0f) {
            out += Segment.Emote(
                token = token,
                url = spec.url,
                fallbackText = spec.descript.ifEmpty { token },
                width = width,
            )
        } else {
            degraded++
            val fallback = spec.descript.ifEmpty { token }
            out += Segment.Text(fallback, measure(fallback))
        }
        i = close + 1
        pendingStart = i
    }
    if (pendingStart < text.length) {
        val tail = text.substring(pendingStart)
        out += Segment.Text(tail, measure(tail))
    }
    return Split(out, matched, degraded)
}

private val EMPTY_SPLIT = Split(emptyList(), matched = 0, degraded = 0)
private val COLLAPSED_SUFFIX_REGEX = Regex("""^(.+?)( \(x\d+\))$""")

internal data class EmoteStats(
    val itemCount: Int,
    val matchCount: Int,
    val segmentCount: Int,
    val degradedCount: Int,
    val wholeCount: Int,
) {
    fun report(aspectCount: Int): String =
        "带表情弹幕 $itemCount 条（整条大表情 $wholeCount 条）；正文命中 $matchCount 次；" +
            "切出表情段 $segmentCount 段；降级 $degradedCount 段；宽高比表 $aspectCount 条"
}

/**
 * 已经排好轨道的弹幕：谁在第几行、文本多宽、什么时候出现。
 */
internal class DanmakuTrack private constructor(
    val items: List<DanmakuItem>,
    private val times: LongArray,
    private val lanes: IntArray,
    private val widths: FloatArray,
    private val texts: Array<String>,
    private val segments: Array<Segment>,
    private val segFrom: IntArray,
    private val segTo: IntArray,
    private val segOffset: FloatArray,
    val dropped: Int,
    val emoteStats: EmoteStats,
) {
    /** 弹幕条数（不含空文本的那些）。 */
    val size: Int get() = times.size

    fun timeAt(index: Int): Long = times[index]
    fun laneAt(index: Int): Int = lanes[index]
    fun widthAt(index: Int): Float = widths[index]
    fun textAt(index: Int): String = texts[index]
    fun segmentCountAt(index: Int): Int = segTo[index] - segFrom[index]
    fun segmentAt(index: Int, s: Int): Segment = segments[segFrom[index] + s]

    /** 第 index 条弹幕的第 s 段在全局分段数组里的下标，用于复用已排版的文字结果。 */
    fun segmentIndexAt(index: Int, s: Int): Int = segFrom[index] + s

    fun segmentXAt(index: Int, s: Int, itemX: Float): Float =
        itemX + segOffset[segFrom[index] + s]

    fun xAt(index: Int, nowMillis: Long, viewLeftPx: Float, viewWidthPx: Float): Float {
        val progress = (nowMillis - times[index]).toFloat() / DanmakuLayout.TRAVEL_MILLIS
        return viewLeftPx + viewWidthPx - progress * (viewWidthPx + widths[index])
    }

    fun baselineYAt(index: Int, viewTopPx: Float, laneHeightPx: Float, fontSizePx: Float): Float =
        viewTopPx + lanes[index] * laneHeightPx + fontSizePx

    fun forEachVisible(fromMillis: Long, toMillis: Long, action: (Int) -> Unit) {
        var i = lowerBound(fromMillis)
        while (i < items.size && times[i] <= toMillis) {
            if (lanes[i] != NO_LANE) action(i)
            i++
        }
    }

    private fun lowerBound(target: Long): Int {
        var lo = 0
        var hi = items.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        fun build(
            source: List<DanmakuItem>,
            laneCount: Int,
            viewWidthPx: Float,
            textSizePx: Float,
            measure: (String) -> Float = awtRuler(textSizePx),
            emoteAspects: Map<String, Float> = emptyMap(),
        ): DanmakuTrack {
            val sorted = source.filter { it.text.isNotEmpty() }.sortedBy { it.atMillis }
            val size = sorted.size
            val times = LongArray(size)
            val widths = FloatArray(size)
            val texts = Array(size) { "" }
            val segFrom = IntArray(size)
            val segTo = IntArray(size)
            val flat = ArrayList<Segment>(size)

            val emoteWidth: (EmoteSpec) -> Float? = { spec ->
                emoteAspects[spec.url]?.let { it * textSizePx }
            }

            var emoteItems = 0
            var emoteMatches = 0
            var emoteDegraded = 0
            var emoteWhole = 0

            sorted.forEachIndexed { i, item ->
                times[i] = item.atMillis
                val text = cleanText(item.text)
                texts[i] = text
                if (item.emotes.isNotEmpty()) emoteItems++
                segFrom[i] = flat.size
                val split = splitSegments(text, item.emotes, emoteWidth, measure)
                flat.addAll(split.segments)
                emoteMatches += split.matched
                emoteDegraded += split.degraded
                emoteWhole += split.wholeCount
                segTo[i] = flat.size
            }

            val segments = flat.toTypedArray()
            val emoteStats = EmoteStats(
                itemCount = emoteItems,
                matchCount = emoteMatches,
                segmentCount = segments.count { it is Segment.Emote },
                degradedCount = emoteDegraded,
                wholeCount = emoteWhole,
            )
            val segOffset = FloatArray(segments.size)
            for (i in 0 until size) {
                var x = 0f
                for (s in segFrom[i] until segTo[i]) {
                    segOffset[s] = x
                    x += segments[s].width
                }
                widths[i] = x
            }

            val lanes = DanmakuLayout.assignLanes(
                times = times,
                widths = widths,
                laneCount = laneCount,
                viewWidthPx = viewWidthPx,
                gapPx = textSizePx * DanmakuLayout.GAP_EM,
            )
            val dropped = lanes.count { it == DanmakuLayout.NO_LANE }

            return DanmakuTrack(
                sorted, times, lanes, widths, texts, segments, segFrom, segTo, segOffset, dropped, emoteStats,
            )
        }

        private fun cleanText(text: String): String =
            if (text.indexOf('\n') < 0 && text.indexOf('\r') < 0) {
                text
            } else {
                text.replace('\n', ' ').replace('\r', ' ')
            }

        private fun awtRuler(textSizePx: Float): (String) -> Float {
            val font = Font("SansSerif", Font.PLAIN, textSizePx.toInt().coerceAtLeast(1))
            val frc = FontRenderContext(null, true, true)
            return { text -> font.getStringBounds(text, frc).width.toFloat() }
        }

        const val NO_LANE = DanmakuLayout.NO_LANE
    }
}
