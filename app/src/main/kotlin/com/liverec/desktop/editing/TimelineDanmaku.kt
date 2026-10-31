package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File

/**
 * 把多个来源场次的弹幕时间，投影到**剪辑项目的时间轴**上。
 *
 * 两条时间轴不是同一个：
 * - `ClipSegment.Video.range` 的基准是**整场录制起点**（见 `ClipProject.kt` 的 `ClipRange` 注释）；
 * - 项目时间轴是**各段按顺序累加**。
 *
 * 所以第 i 段里的一条弹幕（源时间 `t`）落在项目的：
 *
 * ```
 * projectMs = clipOffsetOf(segments, i) + (t - segment.range.startMillis)
 * ```
 *
 * 只处理 `ClipSourceKind.SESSION`：外部导入的视频没有弹幕文件。
 * 超出 `range` 的弹幕被丢弃 —— 用户裁掉的那一段不应该在密度图上留下痕迹。
 */
fun projectDanmakuTimestamps(
    segments: List<ClipSegment>,
    sessionDirOf: (ClipSource) -> File? = { source ->
        if (source.kind == ClipSourceKind.SESSION) {
            RecordingStorage.resolveRelative(RecordingStorage.root(), source.ref)
        } else {
            null
        }
    },
    reader: (File) -> List<Long> = { dir ->
        if (DanmakuStore.hasDanmaku(dir)) {
            DanmakuStore.read(dir).map { it.atMillis }
        } else {
            emptyList()
        }
    },
): List<Long> {
    if (segments.isEmpty()) return emptyList()

    // 同一个场次可能被切成多段，文件只读一次。
    val cache = mutableMapOf<String, List<Long>>()
    val out = ArrayList<Long>()

    segments.forEachIndexed { index, segment ->
        val video = segment as? ClipSegment.Video ?: return@forEachIndexed
        if (video.source.kind != ClipSourceKind.SESSION) return@forEachIndexed

        val dir = sessionDirOf(video.source) ?: return@forEachIndexed
        val sourceTimestamps = cache.getOrPut(dir.absolutePath) { reader(dir) }
        if (sourceTimestamps.isEmpty()) return@forEachIndexed

        val offset = clipOffsetOf(segments, index)
        val start = video.range.startMillis
        val end = video.range.endMillis

        for (t in sourceTimestamps) {
            if (t < start || t >= end) continue
            out += offset + (t - start)
        }
    }

    return out
}
