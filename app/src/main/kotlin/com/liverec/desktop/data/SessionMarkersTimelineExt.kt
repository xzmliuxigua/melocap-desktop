package com.liverec.desktop.data

import com.liverec.desktop.postprocess.MediaTimelineMap

/**
 * 把原始整场时间轴上的时间点映射到合并成片的紧凑媒体时间轴；
 * 若对应录制分段已被删除（落入空洞）则返回 `null`。
 */
fun mapMarkerSourceToMediaMillis(sourceMillis: Long, timeline: MediaTimelineMap): Long? {
    val ordered = timeline.spans
        .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
        .sortedBy { it.sourceStartMillis }
    if (ordered.isEmpty()) return sourceMillis.coerceAtLeast(0L)
    val safeSource = sourceMillis.coerceAtLeast(0L)
    val interiorMatch = ordered.firstOrNull { safeSource >= it.sourceStartMillis && safeSource < it.sourceEndMillis }
    val span = interiorMatch ?: ordered.firstOrNull { safeSource == it.sourceEndMillis } ?: return null
    val offset = (safeSource - span.sourceStartMillis).coerceIn(0L, span.sourceDurationMillis)
    return (span.mediaStartMillis + offset).coerceAtMost(span.mediaEndMillis)
}

/**
 * 批量映射整场标签到合并成片的紧凑媒体时间轴；落在已删段空洞内的标签会被隐藏但磁盘保留。
 */
fun mapMarkersSourceToMedia(
    markers: List<SessionMarker>,
    timeline: MediaTimelineMap?,
): List<SessionMarker> {
    if (timeline == null || timeline.spans.isEmpty()) return markers
    return markers.mapNotNull { marker ->
        val mapped = mapMarkerSourceToMediaMillis(marker.positionMillis, timeline) ?: return@mapNotNull null
        marker.copy(positionMillis = mapped)
    }.sortedWith(compareBy<SessionMarker> { it.positionMillis }.thenBy { it.createdAtMillis })
}

/**
 * 把合并成片播放时刻反算回整场原始录制时间轴（用于播放存在删段空洞的成片时新增标签）。
 */
fun mapMarkerMediaToSourceMillis(mediaMillis: Long, timeline: MediaTimelineMap?): Long {
    val safeMedia = mediaMillis.coerceAtLeast(0L)
    if (timeline == null || timeline.spans.isEmpty()) return safeMedia
    val ordered = timeline.spans
        .filter { it.sourceDurationMillis > 0L && it.mediaDurationMillis > 0L }
        .sortedBy { it.mediaStartMillis }
    if (ordered.isEmpty()) return safeMedia
    val span = ordered.firstOrNull { safeMedia >= it.mediaStartMillis && safeMedia < it.mediaEndMillis }
        ?: ordered.firstOrNull { safeMedia == it.mediaEndMillis }
        ?: if (safeMedia < ordered.first().mediaStartMillis) {
            return ordered.first().sourceStartMillis
        } else {
            val last = ordered.last()
            return last.sourceEndMillis + (safeMedia - last.mediaEndMillis)
        }
    val offset = (safeMedia - span.mediaStartMillis).coerceIn(0L, span.mediaDurationMillis)
    return (span.sourceStartMillis + offset).coerceAtMost(span.sourceEndMillis)
}
