package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftHighlightMarker
import com.liverec.desktop.danmaku.GiftMarkers
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File

/**
 * 把多个来源场次的弹幕时间，投影到**剪辑项目的时间轴**上。
 *
 * 两条时间轴不是同一个：
 * - `ClipSegment.Video.range` 的基准是**整场录制起点**（见 `ClipProject.kt` 的 `ClipRange` 注释）；
 * - 项目时间轴是**各段按顺序累加**，并且受片段倍速 (`speed`) 与已删除中间分段空洞 (`materialOf`) 影响。
 *
 * 只处理 `ClipSourceKind.SESSION`：外部导入的视频没有弹幕文件。
 * 超出 `range` 或落在已删除分段空洞里的弹幕被丢弃 —— 用户裁掉或删掉的那一段不应该在密度图上留下痕迹。
 */
fun projectDanmakuTimestamps(
    segments: List<ClipSegment>,
    sessionDirOf: (ClipSource) -> File? = ::defaultSessionDirOf,
    reader: (File) -> List<Long> = { dir -> readSessionDanmaku(dir).map { it.atMillis } },
    materialOf: ((ClipSource) -> ClipMaterial?)? = null,
): List<Long> = projectOntoTimeline(
    segments = segments,
    sessionDirOf = sessionDirOf,
    reader = reader,
    atMillisOf = { it },
    place = { _, projectMs -> projectMs },
    materialOf = materialOf,
)

/**
 * 与 [projectDanmakuTimestamps] 同一套投影，但保留整条弹幕（正文、种类、表情、SC 停留时长等），
 * 供导出时把弹幕压进成片用。
 *
 * 只改写 [DanmakuItem.atMillis]，其余字段原样保留。结果按项目时间升序排列（排序稳定，
 * 同一时刻的弹幕保持读出时的先后）。
 */
fun projectDanmakuItems(
    segments: List<ClipSegment>,
    sessionDirOf: (ClipSource) -> File? = ::defaultSessionDirOf,
    reader: (File) -> List<DanmakuItem> = ::readSessionDanmaku,
    materialOf: ((ClipSource) -> ClipMaterial?)? = null,
): List<DanmakuItem> = projectOntoTimeline(
    segments = segments,
    sessionDirOf = sessionDirOf,
    reader = reader,
    atMillisOf = { it.atMillis },
    place = { item, projectMs -> item.copy(atMillis = projectMs) },
    materialOf = materialOf,
).sortedBy { it.atMillis }

/** 保留旧的尾随 reader lambda 调用形式（默认场次目录解析器）。 */
fun projectDanmakuItems(
    segments: List<ClipSegment>,
    legacyReader: (File) -> List<DanmakuItem>,
): List<DanmakuItem> = projectDanmakuItems(
    segments = segments,
    reader = legacyReader,
)

/** 保留显式场次解析器后的尾随 reader lambda 调用形式。 */
fun projectDanmakuItems(
    segments: List<ClipSegment>,
    sessionDirOf: (ClipSource) -> File?,
    legacyReader: (File) -> List<DanmakuItem>,
): List<DanmakuItem> = projectDanmakuItems(
    segments = segments,
    sessionDirOf = sessionDirOf,
    reader = legacyReader,
)

/**
 * 逐场次识别 B站礼物、大航海和 SC，再投影、合并为项目时间轴打点。
 * 不能先混合各场弹幕再猜平台：其他平台的旧礼物也可能带有 price。
 * 旧 B站录像回填来源后，后续聚合不再依赖单一 sessionPlatform。
 */
fun projectGiftMarkers(
    segments: List<ClipSegment>,
    totalDurationMillis: Long,
    sessionDirOf: (ClipSource) -> File? = ::defaultSessionDirOf,
    reader: (File) -> List<DanmakuItem> = ::readSessionDanmaku,
    platformOf: (File) -> PlatformId? = { dir -> SessionMetaStore.read(dir)?.platform },
    minPriceRmb: Int = GiftMarkers.DEFAULT_MIN_PRICE_RMB,
    mergeWindowMs: Long = GiftMarkers.DEFAULT_MERGE_WINDOW_MS,
    preRollMs: Long = GiftMarkers.DEFAULT_PRE_ROLL_MS,
    postRollMs: Long = GiftMarkers.DEFAULT_POST_ROLL_MS,
    materialOf: ((ClipSource) -> ClipMaterial?)? = null,
): List<GiftHighlightMarker> {
    if (totalDurationMillis <= 0L) return emptyList()
    val projected = projectDanmakuItems(
        segments = segments,
        sessionDirOf = sessionDirOf,
        reader = { dir ->
            val platform = platformOf(dir)
            reader(dir).mapNotNull { item ->
                if (item.kind != DanmakuKind.GIFT && item.kind != DanmakuKind.MEMBER &&
                    item.kind != DanmakuKind.SUPER_CHAT
                ) return@mapNotNull null
                val sourcePlatform = item.gift?.sourcePlatform?.takeIf { it.isNotBlank() }
                val sourceIsBilibili = sourcePlatform?.equals("bilibili", ignoreCase = true)
                val isBilibili = when {
                    platform != null -> platform == PlatformId.BILIBILI && sourceIsBilibili != false
                    else -> sourceIsBilibili == true
                }
                if (!isBilibili) return@mapNotNull null
                item.copy(gift = (item.gift ?: GiftMeta()).copy(sourcePlatform = "bilibili"))
            }
        },
        materialOf = materialOf,
    )
    return GiftMarkers.extractMarkers(
        items = projected.filter { it.atMillis in 0 until totalDurationMillis },
        durationMillis = totalDurationMillis,
        minPriceRmb = minPriceRmb,
        mergeWindowMs = mergeWindowMs,
        preRollMs = preRollMs,
        postRollMs = postRollMs,
    )
}

/** 场次素材的目录。外部导入的素材没有弹幕，返回 null。 */
private fun defaultSessionDirOf(source: ClipSource): File? =
    if (source.kind == ClipSourceKind.SESSION) {
        RecordingStorage.resolveRelative(EditorHostRegistry.current().recordingsRoot(), source.ref)
    } else {
        null
    }

private fun readSessionDanmaku(dir: File): List<DanmakuItem> =
    if (DanmakuStore.hasDanmaku(dir)) DanmakuStore.read(dir) else emptyList()

/**
 * 投影的唯一实现：逐段筛出落在 `[range.startMillis, range.endMillis)` 内的元素，
 * 按 `clipOffsetOf + (t - range.startMillis)` 换算到项目时间轴。
 *
 * 结果按「片段顺序 → 读出顺序」排列，不额外排序。
 */
private fun <T, R> projectOntoTimeline(
    segments: List<ClipSegment>,
    sessionDirOf: (ClipSource) -> File?,
    reader: (File) -> List<T>,
    atMillisOf: (T) -> Long,
    place: (T, Long) -> R,
    materialOf: ((ClipSource) -> ClipMaterial?)? = null,
): List<R> {
    if (segments.isEmpty()) return emptyList()

    // 同一个场次的弹幕、素材结构都只读取一次。
    val cache = mutableMapOf<String, List<T>>()
    val sortedCache = mutableMapOf<String, Boolean>()
    val materialCache = mutableMapOf<ClipSource, ClipMaterial?>()
    val out = ArrayList<R>()
    var offset = 0L

    for (segment in segments) {
        val video = segment as? ClipSegment.Video
        if (video == null) {
            offset += segment.durationMillis
            continue
        }
        val speed = sanitizeSpeed(video.speed)
        val curve = video.speedCurve
        if (video.source.kind != ClipSourceKind.SESSION) {
            offset += video.durationMillis
            continue
        }

        val dir = sessionDirOf(video.source)
        val usableParts = if (materialOf != null) {
            materialCache.getOrPut(video.source) { materialOf(video.source) }
                ?.parts
                .orEmpty()
                .filter { it.endMillis > it.startMillis }
        } else {
            emptyList()
        }
        val sourceItems = if (dir != null) cache.getOrPut(dir.absolutePath) { reader(dir) } else emptyList()
        val sourceSorted = if (dir != null && sourceItems.isNotEmpty()) {
            sortedCache.getOrPut(dir.absolutePath) { isNonDecreasing(sourceItems, atMillisOf) }
        } else {
            false
        }

        fun mapLocalSrc(off: Long, span: Long, subCurve: ClipSpeedCurve?, spanDur: Long): Long = if (subCurve != null) {
            subCurve.sourceToTimelineMillis(off.coerceIn(0L, span), span).coerceIn(0L, spanDur)
        } else {
            scaledOffsetMillis(off.coerceIn(0L, span), speed).coerceIn(0L, spanDur)
        }

        fun emitRange(start: Long, end: Long, baseOffset: Long, spanDur: Long, subCurve: ClipSpeedCurve?) {
            val span = (end - start).coerceAtLeast(0L)
            if (sourceSorted) {
                var i = lowerBoundAt(sourceItems, start, atMillisOf)
                while (i < sourceItems.size) {
                    val item = sourceItems[i]
                    val at = atMillisOf(item)
                    if (at >= end) break
                    val outAt = if (video.reversed) {
                        baseOffset + mapLocalSrc((end - at).coerceIn(0L, span), span, subCurve, spanDur)
                    } else {
                        baseOffset + mapLocalSrc(at - start, span, subCurve, spanDur)
                    }
                    out += place(item, outAt)
                    i++
                }
            } else {
                for (item in sourceItems) {
                    val at = atMillisOf(item)
                    if (at < start || at >= end) continue
                    val outAt = if (video.reversed) {
                        baseOffset + mapLocalSrc((end - at).coerceIn(0L, span), span, subCurve, spanDur)
                    } else {
                        baseOffset + mapLocalSrc(at - start, span, subCurve, spanDur)
                    }
                    out += place(item, outAt)
                }
            }
        }

        if (usableParts.isNotEmpty()) {
            val totalSrcD = video.sourceDurationMillis.coerceAtLeast(1L).toDouble()
            val orderedParts = if (video.reversed) usableParts.asReversed() else usableParts
            var partOutOffset = offset
            for (part in orderedParts) {
                val start = maxOf(video.range.startMillis, part.startMillis)
                val end = minOf(video.range.endMillis, part.endMillis)
                if (end <= start) continue
                val span = end - start
                val subCurve = curve?.let { c ->
                    val u0 = ((start - video.inMillis).toDouble() / totalSrcD).toFloat().coerceIn(0f, 1f)
                    val u1 = ((end - video.inMillis).toDouble() / totalSrcD).toFloat().coerceIn(0f, 1f)
                    if (video.reversed) c.sliceForSubRange((1f - u1).coerceIn(0f, 1f), (1f - u0).coerceIn(0f, 1f))
                    else c.sliceForSubRange(u0, u1)
                }
                val partDur = subCurve?.outputDurationMillis(span) ?: scaledDurationMillis(span, speed)
                emitRange(start, end, partOutOffset, partDur, subCurve)
                partOutOffset += partDur
            }
            offset = partOutOffset
        } else {
            val start = video.range.startMillis
            val end = video.range.endMillis
            val segDur = video.durationMillis
            if (end > start) {
                emitRange(start, end, offset, segDur, curve)
            }
            offset += segDur
        }
    }

    return out
}

private fun <T> isNonDecreasing(list: List<T>, keyOf: (T) -> Long): Boolean {
    var prev = Long.MIN_VALUE
    for (item in list) {
        val k = keyOf(item)
        if (k < prev) return false
        prev = k
    }
    return true
}

private fun <T> lowerBoundAt(list: List<T>, target: Long, keyOf: (T) -> Long): Int {
    var lo = 0
    var hi = list.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (keyOf(list[mid]) < target) lo = mid + 1 else hi = mid
    }
    return lo
}

private fun resolveConfiguredDanmakuFfmpegPath(): String =
    EditorHostRegistry.current().resolveFfmpegPath()

internal fun defaultDanmakuSessionDirOf(file: File): File? {
    // 已经硬压制过弹幕的 session.danmaku.mp4 不再二次叠加，避免双层重影弹幕
    if (file.name.equals(RecordingStorage.DANMAKU_MP4_NAME, ignoreCase = true)) return null
    val isWhole = file.name.equals(RecordingStorage.MP4_NAME, ignoreCase = true) ||
        file.name.equals(RecordingStorage.MKV_NAME, ignoreCase = true)
    val isFlv = file.extension.equals("flv", ignoreCase = true)
    if (!isWhole && !isFlv) return null
    val dir = file.parentFile ?: return null
    return if (DanmakuStore.hasDanmaku(dir)) dir else null
}

/**
 * 将最终导出切片列表 [slices] 对应的录播弹幕与 SC 重映射到成片时间轴（精确支持分段偏移、已删段空洞与倍速），
 * 并按可选 [style] / [filter] 执行显示开关与统一过滤。
 */
internal fun projectSliceDanmakuItems(
    slices: List<ExportSlice>,
    sessionDirOf: (File) -> File? = ::defaultDanmakuSessionDirOf,
    reader: (File) -> List<DanmakuItem> = { dir ->
        if (DanmakuStore.hasDanmaku(dir)) DanmakuStore.read(dir) else emptyList()
    },
    durationOf: (File) -> Long = { file ->
        MediaProbe.probe(file, resolveConfiguredDanmakuFfmpegPath()).durationMillis
    },
    includeNormal: Boolean = true,
    includeSuperChat: Boolean = true,
    style: DanmakuStyleConfig? = null,
    filter: DanmakuFilterConfig? = null,
    includeGiftBanners: Boolean = false,
): List<DanmakuItem> {
    val safeStyle = style?.sanitized()
    val effectiveNormal = includeNormal && (safeStyle?.showNormal ?: true)
    val effectiveSuperChat = includeSuperChat && (safeStyle?.showSuperChat ?: true)
    val effectiveGiftBanners = includeGiftBanners
    if (slices.isEmpty() || (!effectiveNormal && !effectiveSuperChat && !effectiveGiftBanners)) return emptyList()

    val itemCache = HashMap<String, List<DanmakuItem>>()
    val itemsSortedCache = HashMap<String, Boolean>()
    val scCache = HashMap<String, List<IndexedValue<DanmakuItem>>>()
    val giftItemsCache = HashMap<String, List<DanmakuItem>>()
    val platformCache = HashMap<String, PlatformId?>()
    val flvOriginsCache = HashMap<String, Map<String, Long>>()
    val timelineCache = HashMap<String, com.liverec.desktop.postprocess.MediaTimelineMap?>()
    val out = ArrayList<DanmakuItem>()
    // 用场次路径和原始行号区分同文、同时间的独立留言。
    val projectedSuperChats = LinkedHashMap<Pair<String, Int>, MutableList<DanmakuItem>>()

    for (slice in slices) {
        if (slice.isStill || slice.sourceDurationMillis <= 0L) continue
        val dir = sessionDirOf(slice.file) ?: continue
        val sourceKey = dir.absolutePath
        val items = itemCache.getOrPut(sourceKey) { reader(dir) }
        if (items.isEmpty()) continue
        val sessionPlatform = platformCache.getOrPut(sourceKey) { SessionMetaStore.read(dir)?.platform }
        val giftItems = if (effectiveGiftBanners) {
            giftItemsCache.getOrPut(sourceKey) { items.filter { it.isGiftBannerEvent(sessionPlatform) } }
        } else emptyList()
        val scItems = if (effectiveSuperChat) {
            scCache.getOrPut(sourceKey) {
                items.withIndex().filter { it.value.kind == DanmakuKind.SUPER_CHAT }
            }
        } else emptyList()
        val itemsSorted = itemsSortedCache.getOrPut(sourceKey) {
            isNonDecreasing(items) { it.atMillis }
        }

        val speed = sanitizeSpeed(slice.speed)
        val intervals = resolveSourceIntervals(slice, dir, flvOriginsCache, timelineCache, durationOf)
        if (intervals.isEmpty()) continue
        val sliceEnd = slice.atMillis + slice.durationMillis

        val sliceSourceLen = slice.sourceDurationMillis
        for ((srcStart, srcEnd, offsetInSlice) in intervals) {
            if (srcEnd <= srcStart) continue
            val outAt = slice.atMillis + scaledOffsetMillis(offsetInSlice, speed)
            if (giftItems.isNotEmpty()) {
                for (banner in GiftBannerLogic.sliceBannersForClip(giftItems, srcStart, srcEnd, sessionPlatform)) {
                    val newAt: Long
                    val newHold: Long
                    if (slice.reversed) {
                        val bEndRel = (banner.atMillis + banner.holdMillis).coerceAtMost(srcEnd - srcStart)
                        val revStart = (sliceSourceLen - (offsetInSlice + bEndRel)).coerceIn(0L, sliceSourceLen)
                        val revEnd = (sliceSourceLen - (offsetInSlice + banner.atMillis)).coerceIn(revStart, sliceSourceLen)
                        newAt = slice.atMillis + scaledOffsetMillis(revStart, speed)
                        val newEnd = minOf(sliceEnd, slice.atMillis + scaledOffsetMillis(revEnd, speed))
                        newHold = if (banner.holdMillis > 0L) (newEnd - newAt).coerceAtLeast(1L) else 0L
                    } else {
                        newAt = outAt + scaledOffsetMillis(banner.atMillis, speed)
                        newHold = scaledDurationMillis(banner.holdMillis, speed)
                    }
                    val retainedGift = if (sessionPlatform == PlatformId.BILIBILI && !banner.isGiftBannerEvent()) {
                        // 给混合项目中的旧 B 站礼物留下显式来源；礼物数量仍由旧文本后缀解析。
                        GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, count = 0)
                    } else {
                        banner.gift
                    }
                    out += banner.copy(
                        atMillis = newAt,
                        holdMillis = newHold,
                        gift = retainedGift,
                    )
                }
            }
            for ((index, item) in scItems) {
                val effEnd = item.atMillis + SuperChatLogic.effectiveHoldMillis(item)
                if (effEnd <= srcStart || item.atMillis >= srcEnd) continue
                val cs = maxOf(item.atMillis, srcStart)
                val ce = minOf(effEnd, srcEnd)
                if (ce <= cs) continue
                val newAt: Long
                val newEnd: Long
                if (slice.reversed) {
                    val revStart = (sliceSourceLen - (offsetInSlice + (ce - srcStart))).coerceIn(0L, sliceSourceLen)
                    val revEnd = (sliceSourceLen - (offsetInSlice + (cs - srcStart))).coerceIn(revStart, sliceSourceLen)
                    newAt = slice.atMillis + scaledOffsetMillis(revStart, speed)
                    newEnd = minOf(sliceEnd, slice.atMillis + scaledOffsetMillis(revEnd, speed))
                } else {
                    // 从同一个切片起点换算两个端点，避免倍速取整在接缝处漏掉 1ms。
                    newAt = slice.atMillis + scaledOffsetMillis(offsetInSlice + (cs - srcStart), speed)
                    newEnd = minOf(sliceEnd, slice.atMillis + scaledOffsetMillis(offsetInSlice + (ce - srcStart), speed))
                }
                if (newEnd <= newAt) continue
                projectedSuperChats.getOrPut(sourceKey to index) { ArrayList() } +=
                    item.copy(atMillis = newAt, holdMillis = newEnd - newAt)
            }
            if (effectiveNormal) {
                fun emitScrolling(item: DanmakuItem) {
                    // 横幅事件单独投影；绝不能跟滚动弹幕一起输出。
                    if (item.kind == DanmakuKind.SUPER_CHAT || !item.isScrollingDanmaku(sessionPlatform)) return
                    val newAt = if (slice.reversed) {
                        val revOffset = (sliceSourceLen - (offsetInSlice + (item.atMillis - srcStart))).coerceIn(0L, sliceSourceLen)
                        minOf(sliceEnd, slice.atMillis + scaledOffsetMillis(revOffset, speed))
                    } else {
                        outAt + scaledOffsetMillis(item.atMillis - srcStart, speed)
                    }
                    out += item.copy(atMillis = newAt)
                }
                if (itemsSorted) {
                    var i = lowerBoundAt(items, srcStart) { it.atMillis }
                    while (i < items.size) {
                        val item = items[i]
                        if (item.atMillis >= srcEnd) break
                        emitScrolling(item)
                        i++
                    }
                } else {
                    for (item in items) {
                        if (item.atMillis < srcStart || item.atMillis >= srcEnd) continue
                        emitScrolling(item)
                    }
                }
            }
        }
    }

    for (projections in projectedSuperChats.values) {
        val ordered = projections.sortedBy { it.atMillis }
        var current = ordered.firstOrNull() ?: continue
        for (index in 1 until ordered.size) {
            val next = ordered[index]
            val currentEnd = current.atMillis + current.holdMillis
            if (next.atMillis <= currentEnd) {
                val mergedEnd = maxOf(currentEnd, next.atMillis + next.holdMillis)
                current = current.copy(holdMillis = mergedEnd - current.atMillis)
            } else {
                out += current
                current = next
            }
        }
        out += current
    }

    val sorted = out.sortedBy { it.atMillis }
    return if (filter != null) DanmakuFilter.apply(sorted, filter) else sorted
}

/** 每项为源场次起止时间和未应用倍速的切片内偏移。 */
private fun resolveSourceIntervals(
    slice: ExportSlice,
    sessionDir: File,
    flvOriginsCache: MutableMap<String, Map<String, Long>>,
    timelineCache: MutableMap<String, com.liverec.desktop.postprocess.MediaTimelineMap?>,
    durationOf: (File) -> Long,
): List<Triple<Long, Long, Long>> {
    if (slice.file.extension.equals("flv", ignoreCase = true)) {
        val origins = flvOriginsCache.getOrPut(sessionDir.absolutePath) {
            buildFlvSegmentOrigins(sessionDir, durationOf)
        }
        val origin = origins[slice.file.name] ?: return emptyList()
        return listOf(Triple(origin + slice.inMillis, origin + slice.outMillis, 0L))
    }

    val timeline = timelineCache.getOrPut(slice.file.absolutePath) {
        SessionMediaTimeline.read(slice.file)
    }
    if (timeline != null && timeline.spans.isNotEmpty()) {
        val result = ArrayList<Triple<Long, Long, Long>>(timeline.spans.size)
        for (span in timeline.spans.sortedBy { it.mediaStartMillis }) {
            if (span.sourceDurationMillis <= 0L || span.mediaDurationMillis <= 0L) continue
            val mStart = maxOf(slice.inMillis, span.mediaStartMillis)
            val mEnd = minOf(slice.outMillis, span.mediaEndMillis)
            if (mEnd <= mStart) continue
            val srcStart = span.sourceStartMillis + (mStart - span.mediaStartMillis)
            val srcEnd = minOf(span.sourceStartMillis + (mEnd - span.mediaStartMillis), span.sourceEndMillis)
            if (srcEnd <= srcStart) continue
            result += Triple(srcStart, srcEnd, mStart - slice.inMillis)
        }
        return result
    }

    return listOf(Triple(slice.inMillis, slice.outMillis, 0L))
}

private fun buildFlvSegmentOrigins(
    sessionDir: File,
    durationOf: (File) -> Long,
): Map<String, Long> {
    val origins = LinkedHashMap<String, Long>()
    val meta = SessionMetaStore.read(sessionDir)
    val spans = meta?.segments.orEmpty()
    if (spans.isNotEmpty()) {
        for (span in spans) {
            origins[span.name] = span.startMillis.coerceAtLeast(0L)
        }
    }
    var cursor = 0L
    for (part in RecordingStorage.segments(sessionDir)) {
        val existing = origins[part.name]
        if (existing != null) {
            val spanDur = spans.firstOrNull { it.name == part.name }?.durationMillis ?: 0L
            cursor = maxOf(cursor, existing + spanDur)
            continue
        }
        val length = durationOf(part)
        if (length <= 0L) break
        origins[part.name] = cursor
        cursor += length
    }
    return origins
}

/**
 * 将导出切片对应的弹幕与 SC 映射并写出为与成片画布、时间轴严格对齐的 ASS 文件。
 * 若全部切片均无可用弹幕则返回 `null`（不创建空文件）。
 */
fun exportSyncedDanmakuAss(
    slices: List<ExportSlice>,
    sessionDirOf: (File) -> File? = ::defaultDanmakuSessionDirOf,
    width: Int,
    height: Int,
    outFile: File,
    title: String = "",
    includeNormal: Boolean = true,
    includeSuperChat: Boolean = true,
    ffmpegBin: String = resolveConfiguredDanmakuFfmpegPath(),
    style: DanmakuStyleConfig = DanmakuStyleConfig(),
    filter: DanmakuFilterConfig? = null,
    includeGiftBanners: Boolean = false,
    sessionPlatform: PlatformId? = null,
): File? {
    val safeStyle = style.sanitized()
    val items = projectSliceDanmakuItems(
        slices = slices,
        sessionDirOf = sessionDirOf,
        durationOf = { part -> MediaProbe.probe(part, ffmpegBin).durationMillis },
        includeNormal = includeNormal,
        includeSuperChat = includeSuperChat,
        style = safeStyle,
        filter = filter,
        includeGiftBanners = includeGiftBanners,
    )
    if (items.isEmpty()) return null

    val assText = DanmakuExport.toCombinedAss(
        items = items,
        width = width,
        height = height,
        title = title,
        includeNormal = includeNormal,
        includeSuperChat = includeSuperChat,
        style = safeStyle,
        includeGiftBanners = includeGiftBanners,
        sessionPlatform = sessionPlatform,
    )
    outFile.absoluteFile.parentFile?.mkdirs()
    outFile.writeText(assText, Charsets.UTF_8)
    return outFile
}
