package com.liverec.desktop.danmaku

import java.awt.Font
import java.awt.font.FontRenderContext
import kotlin.math.ceil

/**
 * 单个表情段计算后的目标渲染尺寸（像素）。
 */
internal data class EmoteSize(
    val width: Float,
    val height: Float,
)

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
        val height: Float = width,
        val isStandalone: Boolean = false,
    ) : Segment
}

internal class Split(
    val segments: List<Segment>,
    val matched: Int,
    val degraded: Int,
    val wholeCount: Int = 0,
)

/**
 * 把一条弹幕的文本切成段（兼容仅按宽度测量的既有调用方，如弹幕列表检索弹窗）。
 */
internal fun splitSegments(
    text: String,
    emotes: Map<String, EmoteSpec>,
    emoteWidth: (EmoteSpec) -> Float?,
    measure: (String) -> Float,
): Split = splitSegments(
    text = text,
    emotes = emotes,
    emoteSize = { spec, _ ->
        emoteWidth(spec)?.takeIf { it.isFinite() && it > 0f }?.let { EmoteSize(it, it) }
    },
    measure = measure,
)

/**
 * 把一条弹幕的文本切成段，并区分「独立/整条大表情（含 `(xN)` 折叠后缀）」与「文字混排行内表情」。
 */
internal fun splitSegments(
    text: String,
    emotes: Map<String, EmoteSpec>,
    emoteSize: (spec: EmoteSpec, isStandalone: Boolean) -> EmoteSize?,
    measure: (String) -> Float,
): Split {
    if (text.isEmpty()) return EMPTY_SPLIT
    if (emotes.isEmpty()) return Split(listOf(Segment.Text(text, measure(text))), matched = 0, degraded = 0)

    // 「整条弹幕就是一张图」：B站房间/主播大表情，或单独发送的一枚表情（含 `(xN)` 折叠计数）
    emotes[text]?.let { spec ->
        val fallback = spec.descript.ifEmpty { text }
        val size = emoteSize(spec, true)
        return if (size != null && size.width > 0f && size.height > 0f) {
            Split(
                listOf(Segment.Emote(text, spec.url, fallback, size.width, size.height, isStandalone = true)),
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
            val size = emoteSize(spec, true)
            return if (size != null && size.width > 0f && size.height > 0f) {
                Split(
                    listOf(
                        Segment.Emote(base, spec.url, fallback, size.width, size.height, isStandalone = true),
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
        val size = emoteSize(spec, false)
        if (size != null && size.width > 0f && size.height > 0f) {
            out += Segment.Emote(
                token = token,
                url = spec.url,
                fallbackText = spec.descript.ifEmpty { token },
                width = size.width,
                height = size.height,
                isStandalone = false,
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
 * 已经排好轨道的弹幕：谁在第几行、占几条轨、文本多宽、什么时候出现。
 */
internal class DanmakuTrack private constructor(
    val items: List<DanmakuItem>,
    private val times: LongArray,
    private val lanes: IntArray,
    private val laneSpans: IntArray,
    private val widths: FloatArray,
    private val heights: FloatArray,
    private val texts: Array<String>,
    private val segments: Array<Segment>,
    private val segFrom: IntArray,
    private val segTo: IntArray,
    private val segOffset: FloatArray,
    val dropped: Int,
    val emoteStats: EmoteStats,
    val travelMillis: Long = DanmakuLayout.TRAVEL_MILLIS,
) {
    /** 弹幕条数（不含空文本的那些）。 */
    val size: Int get() = times.size

    fun timeAt(index: Int): Long = times[index]
    fun laneAt(index: Int): Int = lanes[index]
    fun laneSpanAt(index: Int): Int = laneSpans[index]
    fun widthAt(index: Int): Float = widths[index]
    fun heightAt(index: Int): Float = heights[index]
    fun textAt(index: Int): String = texts[index]
    fun segmentCountAt(index: Int): Int = segTo[index] - segFrom[index]
    fun segmentAt(index: Int, s: Int): Segment = segments[segFrom[index] + s]

    /** 第 index 条弹幕的第 s 段在全局分段数组里的下标，用于复用已排版的文字结果。 */
    fun segmentIndexAt(index: Int, s: Int): Int = segFrom[index] + s

    fun segmentXAt(index: Int, s: Int, itemX: Float): Float =
        itemX + segOffset[segFrom[index] + s]

    fun xAt(index: Int, nowMillis: Long, viewLeftPx: Float, viewWidthPx: Float): Float {
        val progress = (nowMillis - times[index]).toFloat() / travelMillis.toFloat()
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
        /** 行内表情目标高度（相对弹幕字号）：清晰放大且小于单轨行距 1.45，单轨可容纳不压上下行。 */
        const val INLINE_EMOTE_HEIGHT_SCALE = 1.40f

        /** 独立/大表情包目标高度（相对弹幕字号）：在 2 条连续轨道（2.90x）内清晰呈现并留足上下呼吸边距。 */
        const val STANDALONE_EMOTE_HEIGHT_SCALE = 2.40f

        /** 行内表情最大宽度（单位：弹幕字号）。 */
        const val INLINE_EMOTE_MAX_WIDTH_EM = 5.0f

        /** 独立/大表情包最大宽度（单位：弹幕字号），防止超宽横幅表情横向过度拉长。 */
        const val STANDALONE_EMOTE_MAX_WIDTH_EM = 8.0f

        /** 行内表情相对画面宽度的最大占比。 */
        const val INLINE_EMOTE_MAX_VIEW_WIDTH_RATIO = 0.25f

        /** 独立/大表情包相对画面宽度的最大占比，防止窄屏/竖屏下占满半屏或溢出。 */
        const val STANDALONE_EMOTE_MAX_VIEW_WIDTH_RATIO = 0.35f

        private const val MIN_HOLD_MILLIS = 300L
        private const val LANE_SPAN_EPSILON_PX = 0.5f

        /**
         * 统一计算表情段渲染尺寸（播放器实时预览与 Skia 硬压制共用，确保所见即所得）：
         * - 行内表情放大到 [INLINE_EMOTE_HEIGHT_SCALE] 倍字高；
         * - 独立/大表情包放大到 [STANDALONE_EMOTE_HEIGHT_SCALE] 倍字高；
         * - 高度受限于可用轨道总高度，宽度受限于字号上限与画幅占比上限；
         * - 触发任一上限时按原始宽高比等比缩放，严格保持宽高比不变。
         */
        internal fun computeEmoteSize(
            aspect: Float,
            textSizePx: Float,
            isStandalone: Boolean,
            viewWidthPx: Float,
            laneCount: Int,
            laneHeightPx: Float = textSizePx * DanmakuLayout.LANE_SPACING,
        ): EmoteSize? {
            if (!aspect.isFinite() || aspect <= 0f || !textSizePx.isFinite() || textSizePx <= 0f) {
                return null
            }
            val scale = if (isStandalone) STANDALONE_EMOTE_HEIGHT_SCALE else INLINE_EMOTE_HEIGHT_SCALE
            var height = textSizePx * scale

            if (laneCount > 0 && laneHeightPx.isFinite() && laneHeightPx > 0f) {
                val maxBandHeight = laneCount * laneHeightPx
                if (height > maxBandHeight) {
                    height = maxBandHeight
                }
            }

            var width = height * aspect
            val maxWidthByEm = textSizePx *
                (if (isStandalone) STANDALONE_EMOTE_MAX_WIDTH_EM else INLINE_EMOTE_MAX_WIDTH_EM)
            val maxWidthByView = if (viewWidthPx.isFinite() && viewWidthPx > 0f) {
                viewWidthPx *
                    (if (isStandalone) STANDALONE_EMOTE_MAX_VIEW_WIDTH_RATIO else INLINE_EMOTE_MAX_VIEW_WIDTH_RATIO)
            } else {
                Float.POSITIVE_INFINITY
            }
            val maxWidth = minOf(maxWidthByEm, maxWidthByView).coerceAtLeast(1f)
            if (width > maxWidth) {
                width = maxWidth
                height = width / aspect
            }

            if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return null
            return EmoteSize(width = width, height = height)
        }

        /** 计算一条弹幕按其实际最高段高度需要连续占据的轨道数（1..laneCount）。 */
        internal fun laneSpanFor(
            itemHeightPx: Float,
            laneHeightPx: Float,
            laneCount: Int,
        ): Int {
            if (laneCount <= 1 || !laneHeightPx.isFinite() || laneHeightPx <= 0f || !itemHeightPx.isFinite()) {
                return 1
            }
            if (itemHeightPx <= laneHeightPx + LANE_SPAN_EPSILON_PX) return 1
            return ceil((itemHeightPx - LANE_SPAN_EPSILON_PX) / laneHeightPx).toInt().coerceIn(1, laneCount)
        }

        /**
         * 计算文字或表情在所占轨道带内的垂直居中偏移（相对起始轨道顶边）。
         * 下限夹在 0，防止顶轨内容向上探出画布顶边被裁切。
         */
        internal fun centeredOffsetInBand(bandHeightPx: Float, contentHeightPx: Float): Float =
            ((bandHeightPx - contentHeightPx) * 0.5f).coerceAtLeast(0f)

        /**
         * 支持多轨道占用的贪心排轨：
         * - `laneSpans[i] == 1` 时规则与 [DanmakuLayout.assignLanes] 完全等价；
         * - `laneSpans[i] > 1`（如大表情占 2 轨）要求从 `startLane` 起连续 `span` 条轨道同时可安全跟车，
         *   且 `startLane + span <= laneCount`（杜绝落在末轨导致底边越界），命中后同步占用这些连续轨道。
         */
        internal fun assignLanesWithSpans(
            times: LongArray,
            widths: FloatArray,
            laneSpans: IntArray,
            laneCount: Int,
            viewWidthPx: Float,
            gapPx: Float,
            travelMillis: Long = DanmakuLayout.TRAVEL_MILLIS,
        ): IntArray {
            val lanes = IntArray(times.size) { NO_LANE }
            if (laneCount <= 0 || viewWidthPx <= 0f || travelMillis <= 0L) return lanes

            val lastAt = LongArray(laneCount) { Long.MIN_VALUE }
            val lastWidth = FloatArray(laneCount)
            val clearGap = gapPx.coerceIn(0f, viewWidthPx).toDouble()

            for (i in times.indices) {
                val at = times[i]
                val width = widths[i].coerceAtLeast(0f)
                val span = laneSpans[i].coerceIn(1, laneCount)
                val maxStartLane = laneCount - span
                var chosen = NO_LANE
                for (startLane in 0..maxStartLane) {
                    var fits = true
                    for (offset in 0 until span) {
                        val laneIdx = startLane + offset
                        if (!canFollow(
                                prevAt = lastAt[laneIdx],
                                prevWidth = lastWidth[laneIdx],
                                curAt = at,
                                curWidth = width,
                                viewWidthPx = viewWidthPx.toDouble(),
                                clearGap = clearGap,
                                travelMillis = travelMillis.toDouble(),
                            )
                        ) {
                            fits = false
                            break
                        }
                    }
                    if (fits) {
                        chosen = startLane
                        break
                    }
                }
                if (chosen == NO_LANE) continue
                lanes[i] = chosen
                for (offset in 0 until span) {
                    val laneIdx = chosen + offset
                    lastAt[laneIdx] = at
                    lastWidth[laneIdx] = width
                }
            }
            return lanes
        }

        private fun canFollow(
            prevAt: Long,
            prevWidth: Float,
            curAt: Long,
            curWidth: Float,
            viewWidthPx: Double,
            clearGap: Double,
            travelMillis: Double,
        ): Boolean {
            if (prevAt == Long.MIN_VALUE) return true
            val dt = curAt - prevAt
            if (dt < MIN_HOLD_MILLIS) return false
            if (dt >= travelMillis) return true

            val prevProgressAtEnter = dt.toDouble() / travelMillis
            val prevTailAtEnter = (viewWidthPx + prevWidth) * (1.0 - prevProgressAtEnter)
            if (viewWidthPx - prevTailAtEnter < clearGap - 1e-3) return false

            val curElapsedAtPrevExit = travelMillis - dt.toDouble()
            val curHeadAtPrevExit = viewWidthPx - (viewWidthPx + curWidth) * (curElapsedAtPrevExit / travelMillis)
            return curHeadAtPrevExit >= clearGap - 1e-3
        }

        fun build(
            source: List<DanmakuItem>,
            laneCount: Int,
            viewWidthPx: Float,
            textSizePx: Float,
            measure: (String) -> Float = awtRuler(textSizePx),
            emoteAspects: Map<String, Float> = emptyMap(),
            laneHeightPx: Float = textSizePx * DanmakuLayout.LANE_SPACING,
            travelMillis: Long = DanmakuLayout.TRAVEL_MILLIS,
        ): DanmakuTrack {
            val sorted = source.filter { it.text.isNotEmpty() }.sortedBy { it.atMillis }
            val size = sorted.size
            val times = LongArray(size)
            val widths = FloatArray(size)
            val heights = FloatArray(size)
            val laneSpans = IntArray(size) { 1 }
            val texts = Array(size) { "" }
            val segFrom = IntArray(size)
            val segTo = IntArray(size)
            val flat = ArrayList<Segment>(size)

            val resolveEmoteSize: (EmoteSpec, Boolean) -> EmoteSize? = { spec, isStandalone ->
                emoteAspects[spec.url]?.let { aspect ->
                    computeEmoteSize(
                        aspect = aspect,
                        textSizePx = textSizePx,
                        isStandalone = isStandalone,
                        viewWidthPx = viewWidthPx,
                        laneCount = laneCount,
                        laneHeightPx = laneHeightPx,
                    )
                }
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
                val split = splitSegments(text, item.emotes, resolveEmoteSize, measure)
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
                var maxHeight = textSizePx
                for (s in segFrom[i] until segTo[i]) {
                    segOffset[s] = x
                    val seg = segments[s]
                    x += seg.width
                    if (seg is Segment.Emote && seg.height > maxHeight) {
                        maxHeight = seg.height
                    }
                }
                widths[i] = x
                heights[i] = maxHeight
                laneSpans[i] = laneSpanFor(maxHeight, laneHeightPx, laneCount)
            }

            val safeTravelMillis = travelMillis.coerceAtLeast(1L)
            val lanes = assignLanesWithSpans(
                times = times,
                widths = widths,
                laneSpans = laneSpans,
                laneCount = laneCount,
                viewWidthPx = viewWidthPx,
                gapPx = textSizePx * DanmakuLayout.GAP_EM,
                travelMillis = safeTravelMillis,
            )
            val dropped = lanes.count { it == DanmakuLayout.NO_LANE }

            return DanmakuTrack(
                sorted,
                times,
                lanes,
                laneSpans,
                widths,
                heights,
                texts,
                segments,
                segFrom,
                segTo,
                segOffset,
                dropped,
                emoteStats,
                safeTravelMillis,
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
