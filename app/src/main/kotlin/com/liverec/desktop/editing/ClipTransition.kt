package com.liverec.desktop.editing

import kotlin.math.roundToLong

const val MIN_TRANSITION_MILLIS = 200L
const val MAX_TRANSITION_MILLIS = 2_000L
const val DEFAULT_TRANSITION_MILLIS = 500L

/**
 * 主轨相邻片段接缝转场类型（与剪映常用本地转场对齐）。
 * 除 [NONE] 外，每种类型均在 `FilmExporter` 走真实 FFmpeg 渲染，并在 `PreviewPanel` 实时预览。
 */
enum class ClipTransitionType(
    val id: String,
    val label: String,
    val xfadeName: String?,
) {
    NONE("none", "无", null),
    DISSOLVE("dissolve", "叠化", "fade"),
    FADE_BLACK("fade_black", "闪黑", null),
    FADE_WHITE("fade_white", "闪白", null),
    WIPE_LEFT("wipe_left", "向左擦除", "wipeleft"),
    SLIDE_LEFT("slide_left", "向左推入", "slideleft"),
    CIRCLE_OPEN("circle_open", "圆形打开", "circleopen");

    companion object {
        fun fromId(id: String?): ClipTransitionType =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: NONE
    }
}

/** 挂在前一片段尾部的接缝转场配置。 */
data class ClipTransition(
    val type: ClipTransitionType = ClipTransitionType.NONE,
    val durationMillis: Long = DEFAULT_TRANSITION_MILLIS,
)

/** 归一化转场：无类型或无效时长一律归为 `null`，避免把空转场落盘。 */
fun sanitizeClipTransition(transition: ClipTransition?): ClipTransition? {
    if (transition == null || transition.type == ClipTransitionType.NONE) return null
    val dur = transition.durationMillis.coerceIn(MIN_TRANSITION_MILLIS, MAX_TRANSITION_MILLIS)
    return ClipTransition(transition.type, dur)
}

/** 按前后两段时长计算接缝处允许的最大转场时长（不超过各自时长的一半与全局上限）。 */
fun maxTransitionMillisBetween(prevDurationMillis: Long, nextDurationMillis: Long): Long {
    val limit = (minOf(prevDurationMillis, nextDurationMillis) / 2L).coerceAtMost(MAX_TRANSITION_MILLIS)
    return if (limit < MIN_TRANSITION_MILLIS) 0L else limit
}

/** 返回前后两段间真正生效的转场；禁用段、末段或片段过短时返回 `null`。 */
fun effectiveTransitionBetween(prev: ClipSegment, next: ClipSegment?): ClipTransition? {
    if (next == null || prev.disabled || next.disabled) return null
    val raw = when (prev) {
        is ClipSegment.Video -> prev.transitionOut
        is ClipSegment.Still -> prev.transitionOut
    } ?: return null
    val clean = sanitizeClipTransition(raw) ?: return null
    val maxMs = maxTransitionMillisBetween(prev.durationMillis, next.durationMillis)
    if (maxMs < MIN_TRANSITION_MILLIS) return null
    return clean.copy(durationMillis = clean.durationMillis.coerceIn(MIN_TRANSITION_MILLIS, maxMs))
}

/** 按片段列表与下标返回该段尾接缝的有效转场（找不到下一可用段时返回 `null`）。 */
fun effectiveTransitionAt(segments: List<ClipSegment>, index: Int): ClipTransition? {
    if (index !in segments.indices) return null
    val prev = segments[index]
    val next = segments.getOrNull(index + 1)
    return effectiveTransitionBetween(prev, next)
}

/** 半程过渡时长（毫秒，用于居中对称的 `tpad + xfade` 或 `fadeblack/fadewhite`）。 */
fun halfTransitionMillis(durationMillis: Long): Long =
    (durationMillis.coerceAtLeast(0L) / 2.0).roundToLong().coerceAtLeast(0L)

/** 预览层接缝转场瞬时状态。 */
data class ActiveTransitionState(
    val seamIndex: Int,
    val fromSegmentId: String,
    val toSegmentId: String,
    val type: ClipTransitionType,
    val durationMillis: Long,
    /** 居中接缝绝对时刻（毫秒）。 */
    val seamMs: Long,
    /** 处于 `[seamMs - half, seamMs + half]` 内的进度：`0f..1f`。 */
    val progress: Float,
)

/** 根据当前播放头与片段列表计算命中的接缝转场状态（无则 `null`）。 */
fun resolveActiveTransition(segments: List<ClipSegment>, playheadMs: Long): ActiveTransitionState? {
    if (segments.size < 2) return null
    var cursor = 0L
    for (i in 0 until segments.lastIndex) {
        val seg = segments[i]
        val seamMs = cursor + seg.durationMillis
        val tr = effectiveTransitionBetween(seg, segments[i + 1])
        if (tr != null) {
            val half = (tr.durationMillis / 2L).coerceAtLeast(1L)
            val span = half * 2L
            val windowStart = seamMs - half
            val windowEnd = seamMs + half
            if (playheadMs in windowStart..windowEnd) {
                val p = ((playheadMs - windowStart).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                return ActiveTransitionState(
                    seamIndex = i,
                    fromSegmentId = seg.id,
                    toSegmentId = segments[i + 1].id,
                    type = tr.type,
                    durationMillis = span,
                    seamMs = seamMs,
                    progress = p,
                )
            }
        }
        cursor = seamMs
    }
    return null
}
