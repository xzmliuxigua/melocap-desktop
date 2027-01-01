package com.liverec.desktop.multiview

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteSize
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.danmaku.splitSegments
import com.liverec.desktop.platform.PlatformId
import kotlin.math.abs

/**
 * 监控室实时滚动弹幕增量排轨器（纯 Kotlin，无 UI 依赖）：
 * - 新弹幕进场时一次性锁定轨道号与跨轨数，避免队列淘汰旧弹幕或新消息抵达时在飞弹幕上下跳轨闪烁；
 * - 视口缩放（如单格聚焦/退出聚焦）、字号或滚动倍速显著变化，以及表情图加载完成后，
 *   保留原 `lane` 与 `enterMillis` 原地重算段宽/表情尺寸与 `laneLastWidth`，消除错位、闪消失与追尾重叠；
 * - 复用 [splitSegments]、[DanmakuTrack.computeEmoteSize]、[DanmakuTrack.laneSpanFor]
 *   与 [DanmakuTrack.canFollow] 的统一碰撞物理规则。
 */
internal class LiveScrollingDanmakuTrack {

    data class ActiveScrollingItem(
        val seqId: Long,
        val item: DanmakuItem,
        val enterMillis: Long,
        val lane: Int,
        val laneSpan: Int,
        val segments: List<Segment>,
        val segmentOffsets: FloatArray,
        val widthPx: Float,
        val heightPx: Float,
        val travelMillis: Long,
    )

    private val active = ArrayList<ActiveScrollingItem>(64)
    private val seenSeqIds = HashSet<Long>(128)
    private var laneLastAt = LongArray(0)
    private var laneLastWidth = FloatArray(0)

    private var lastViewWidthPx: Float = 0f
    private var lastTextSizePx: Float = 0f
    private var lastLaneHeightPx: Float = 0f
    private var lastTravelMillis: Long = 0L
    private var lastEmoteAspectsSize: Int = 0

    fun sync(
        events: List<MultiViewLiveDanmakuEvent>,
        nowMillis: Long,
        viewWidthPx: Float,
        laneCount: Int,
        textSizePx: Float,
        laneHeightPx: Float,
        travelMillis: Long,
        emoteAspects: Map<String, Float>,
        sessionPlatform: PlatformId?,
        measure: (String) -> Float,
    ) {
        val safeLaneCount = laneCount.coerceAtLeast(0)
        val safeTravelMillis = travelMillis.coerceAtLeast(1L)

        // 1. 先淘汰已飞出屏幕的在飞弹幕
        if (active.isNotEmpty()) {
            active.removeAll { entry ->
                nowMillis - entry.enterMillis > entry.travelMillis
            }
        }

        // 2. 轨道数变更时按原下标扩容或截断尾轨记录，不重排已在飞弹幕
        if (laneLastAt.size != safeLaneCount) {
            val nextAt = LongArray(safeLaneCount) { idx ->
                if (idx < laneLastAt.size) laneLastAt[idx] else Long.MIN_VALUE
            }
            val nextWidth = FloatArray(safeLaneCount) { idx ->
                if (idx < laneLastWidth.size) laneLastWidth[idx] else 0f
            }
            laneLastAt = nextAt
            laneLastWidth = nextWidth
        }

        val resolveEmoteSize: (EmoteSpec, Boolean) -> EmoteSize? = { spec, isStandalone ->
            emoteAspects[spec.url]?.let { aspect ->
                DanmakuTrack.computeEmoteSize(
                    aspect = aspect,
                    textSizePx = textSizePx,
                    isStandalone = isStandalone,
                    viewWidthPx = viewWidthPx,
                    laneCount = safeLaneCount,
                    laneHeightPx = laneHeightPx,
                )
            }
        }

        // 3. 视口/字号/倍速显著变化或新表情加载到位时，原地重算在飞条目尺寸（保留原轨道号防止跳轨）
        val hasInitialized = lastViewWidthPx > 0f && lastTextSizePx > 0f && lastLaneHeightPx > 0f
        val metricsChanged = hasInitialized && (
            abs(viewWidthPx - lastViewWidthPx) / maxOf(1f, lastViewWidthPx) > 0.05f ||
                abs(textSizePx - lastTextSizePx) / maxOf(1f, lastTextSizePx) > 0.05f ||
                abs(laneHeightPx - lastLaneHeightPx) / maxOf(1f, lastLaneHeightPx) > 0.05f ||
                safeTravelMillis != lastTravelMillis ||
                (emoteAspects.size != lastEmoteAspectsSize && active.any { it.item.emotes.isNotEmpty() })
            )
        if (metricsChanged && active.isNotEmpty() && viewWidthPx > 0f) {
            for (i in active.indices) {
                val entry = active[i]
                val cleanText = cleanText(entry.item.text)
                val split = splitSegments(cleanText, entry.item.emotes, resolveEmoteSize, measure)
                if (split.segments.isEmpty()) {
                    active[i] = entry.copy(travelMillis = safeTravelMillis)
                    continue
                }
                val (offsets, itemWidth, maxHeight) = measureSegments(split.segments, textSizePx)
                val maxAllowedSpan = if (entry.lane in 0 until safeLaneCount) {
                    (safeLaneCount - entry.lane).coerceAtLeast(1)
                } else {
                    1
                }
                val newSpan = DanmakuTrack.laneSpanFor(maxHeight, laneHeightPx, maxOf(safeLaneCount, 1))
                    .coerceIn(1, maxAllowedSpan)
                active[i] = entry.copy(
                    laneSpan = newSpan,
                    segments = split.segments,
                    segmentOffsets = offsets,
                    widthPx = itemWidth,
                    heightPx = maxHeight,
                    travelMillis = safeTravelMillis,
                )
            }
            // 用重算后的在飞条目重建每条轨道的跟车记录，确保新进场弹幕按新尺寸精确防追尾
            laneLastAt.fill(Long.MIN_VALUE)
            laneLastWidth.fill(0f)
            for (entry in active) {
                if (entry.lane !in 0 until safeLaneCount) continue
                val endLane = (entry.lane + entry.laneSpan).coerceAtMost(safeLaneCount)
                for (laneIdx in entry.lane until endLane) {
                    if (entry.enterMillis >= laneLastAt[laneIdx]) {
                        laneLastAt[laneIdx] = entry.enterMillis
                        laneLastWidth[laneIdx] = entry.widthPx
                    }
                }
            }
        }
        lastViewWidthPx = viewWidthPx
        lastTextSizePx = textSizePx
        lastLaneHeightPx = laneHeightPx
        lastTravelMillis = safeTravelMillis
        lastEmoteAspectsSize = emoteAspects.size

        // 4. 逐条处理尚未见过的新弹幕（仅对新消息分配一次轨道）
        if (safeLaneCount > 0 && viewWidthPx > 0f && events.isNotEmpty()) {
            val gapPx = (textSizePx * DanmakuLayout.GAP_EM).coerceIn(0f, viewWidthPx).toDouble()
            val viewWidthDouble = viewWidthPx.toDouble()
            val travelDouble = safeTravelMillis.toDouble()

            for (event in events) {
                if (!seenSeqIds.add(event.seqId)) continue
                val item = event.item
                if (!item.isScrollingDanmaku(sessionPlatform)) continue
                val cleanText = cleanText(item.text)
                if (cleanText.isBlank()) continue
                if (nowMillis - item.atMillis >= safeTravelMillis) continue

                val split = splitSegments(cleanText, item.emotes, resolveEmoteSize, measure)
                if (split.segments.isEmpty()) continue
                val (offsets, itemWidth, maxHeight) = measureSegments(split.segments, textSizePx)
                val span = DanmakuTrack.laneSpanFor(maxHeight, laneHeightPx, safeLaneCount)
                val maxStartLane = safeLaneCount - span
                val enterMillis = item.atMillis

                var chosenLane = DanmakuLayout.NO_LANE
                for (startLane in 0..maxStartLane) {
                    var fits = true
                    for (offset in 0 until span) {
                        val laneIdx = startLane + offset
                        if (!DanmakuTrack.canFollow(
                                prevAt = laneLastAt[laneIdx],
                                prevWidth = laneLastWidth[laneIdx],
                                curAt = enterMillis,
                                curWidth = itemWidth,
                                viewWidthPx = viewWidthDouble,
                                clearGap = gapPx,
                                travelMillis = travelDouble,
                            )
                        ) {
                            fits = false
                            break
                        }
                    }
                    if (fits) {
                        chosenLane = startLane
                        break
                    }
                }

                if (chosenLane == DanmakuLayout.NO_LANE) continue
                for (offset in 0 until span) {
                    val laneIdx = chosenLane + offset
                    laneLastAt[laneIdx] = enterMillis
                    laneLastWidth[laneIdx] = itemWidth
                }
                active += ActiveScrollingItem(
                    seqId = event.seqId,
                    item = item,
                    enterMillis = enterMillis,
                    lane = chosenLane,
                    laneSpan = span,
                    segments = split.segments,
                    segmentOffsets = offsets,
                    widthPx = itemWidth,
                    heightPx = maxHeight,
                    travelMillis = safeTravelMillis,
                )
            }
        }

        // 5. 收紧 seenSeqIds，仅保留仍在屏幕或仍在当前输入缓冲中的序号
        if (seenSeqIds.size > active.size + events.size + 64) {
            val keep = HashSet<Long>(active.size + events.size + 8)
            for (i in active.indices) keep.add(active[i].seqId)
            for (i in events.indices) keep.add(events[i].seqId)
            seenSeqIds.retainAll(keep)
        }
    }

    fun activeItems(nowMillis: Long): List<ActiveScrollingItem> {
        if (active.isEmpty()) return emptyList()
        return active.filter { nowMillis - it.enterMillis in 0L..it.travelMillis }
    }

    fun hasActiveItems(nowMillis: Long): Boolean {
        for (i in active.indices) {
            val entry = active[i]
            if (nowMillis - entry.enterMillis <= entry.travelMillis) return true
        }
        return false
    }

    fun xAt(entry: ActiveScrollingItem, nowMillis: Long, viewLeftPx: Float, viewWidthPx: Float): Float {
        val progress = (nowMillis - entry.enterMillis).toFloat() / entry.travelMillis.toFloat()
        return viewLeftPx + viewWidthPx - progress * (viewWidthPx + entry.widthPx)
    }

    fun clear() {
        active.clear()
        seenSeqIds.clear()
        laneLastAt = LongArray(0)
        laneLastWidth = FloatArray(0)
        lastViewWidthPx = 0f
        lastTextSizePx = 0f
        lastLaneHeightPx = 0f
        lastTravelMillis = 0L
        lastEmoteAspectsSize = 0
    }

    private fun measureSegments(
        segments: List<Segment>,
        textSizePx: Float,
    ): Triple<FloatArray, Float, Float> {
        val offsets = FloatArray(segments.size)
        var cursorX = 0f
        var maxHeight = textSizePx
        for (s in segments.indices) {
            offsets[s] = cursorX
            val seg = segments[s]
            cursorX += seg.width
            if (seg is Segment.Emote && seg.height > maxHeight) {
                maxHeight = seg.height
            }
        }
        return Triple(offsets, cursorX.coerceAtLeast(0f), maxHeight)
    }

    private fun cleanText(text: String): String =
        if (text.indexOf('\n') < 0 && text.indexOf('\r') < 0) {
            text
        } else {
            text.replace('\n', ' ').replace('\r', ' ')
        }
}
