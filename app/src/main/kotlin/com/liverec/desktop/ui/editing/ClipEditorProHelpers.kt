package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.AudioDuckingEngine
import com.liverec.desktop.editing.ClipAudioDucking
import com.liverec.desktop.editing.ClipAudioEnhance
import com.liverec.desktop.editing.ClipAudioSegment
import com.liverec.desktop.editing.ClipKeyframes
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSpeedCurve
import com.liverec.desktop.editing.ClipTransformSettings
import com.liverec.desktop.editing.DuckingEnvelope
import com.liverec.desktop.editing.KeyframeProperty
import com.liverec.desktop.editing.LutPresets
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.WaveformPeaks
import com.liverec.desktop.editing.sanitizeClipAudioSegment
import com.liverec.desktop.editing.sanitizeClipTransform
import com.liverec.desktop.editing.sanitizeFadePair
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal fun updateSegmentKeyframesInProject(
    project: ClipProject,
    segId: String,
    keyframes: ClipKeyframes,
): ClipProject {
    val clean = keyframes.sanitized()
    return project.copy(
        segments = project.segments.map { s ->
            if (s.id != segId) s
            else when (s) {
                is ClipSegment.Video -> s.copy(keyframes = clean)
                is ClipSegment.Still -> s.copy(keyframes = clean)
            }
        },
    )
}

internal fun updateVideoSpeedCurveInProject(
    project: ClipProject,
    segId: String,
    speedCurve: ClipSpeedCurve?,
): ClipProject {
    val clean = speedCurve?.sanitized()
    return project.copy(
        segments = project.segments.map { s ->
            if (s.id == segId && s is ClipSegment.Video) s.copy(speedCurve = clean) else s
        },
    )
}

internal fun updateVideoAudioEnhanceInProject(
    project: ClipProject,
    segId: String,
    enhance: ClipAudioEnhance,
): ClipProject {
    val clean = enhance.sanitized()
    return project.copy(
        segments = project.segments.map { s ->
            if (s.id == segId && s is ClipSegment.Video) s.copy(audioEnhance = clean) else s
        },
    )
}

internal fun updateAudioEnhanceInProject(
    project: ClipProject,
    audioId: String,
    enhance: ClipAudioEnhance,
): ClipProject {
    val clean = enhance.sanitized()
    return project.copy(
        audioSegments = project.audioSegments.map { a ->
            if (a.id == audioId) a.copy(audioEnhance = clean) else a
        },
    )
}

internal fun updateAudioDuckingInProject(
    project: ClipProject,
    audioId: String,
    ducking: ClipAudioDucking,
): ClipProject {
    val clean = ducking.sanitized()
    return project.copy(
        audioSegments = project.audioSegments.map { a ->
            if (a.id == audioId) a.copy(ducking = clean) else a
        },
    )
}

internal fun updateAudioKeyframesInProject(
    project: ClipProject,
    audioId: String,
    keyframes: ClipKeyframes,
): ClipProject {
    val clean = keyframes.sanitized()
    return project.copy(
        audioSegments = project.audioSegments.map { a ->
            if (a.id == audioId) a.copy(keyframes = clean) else a
        },
    )
}

/** 在时间线时刻 [timelineMillis] 将指定独立音频段无损切为左右两段（同步拆分关键帧与淡入淡出）。 */
internal fun splitAudioSegmentAtTimelineMillis(
    project: ClipProject,
    audioId: String,
    timelineMillis: Long,
): ClipProject? {
    val idx = project.audioSegments.indexOfFirst { it.id == audioId }
    if (idx < 0) return null
    val seg = project.audioSegments[idx]
    val offsetMs = timelineMillis - seg.startAtMillis
    val totalMs = seg.durationMillis
    if (offsetMs < MIN_VIDEO_MILLIS || totalMs - offsetMs < MIN_VIDEO_MILLIS) return null
    val splitSourceMs = seg.inMillis + offsetMs
    val (leftKf, rightKf) = seg.keyframes.splitAt(offsetMs, totalMs)
    val (leftFadeIn, leftFadeOut) = sanitizeFadePair(seg.fadeInMillis, 0L, offsetMs)
    val (rightFadeIn, rightFadeOut) = sanitizeFadePair(0L, seg.fadeOutMillis, totalMs - offsetMs)
    val left = sanitizeClipAudioSegment(
        seg.copy(
            range = ClipRange(seg.inMillis, splitSourceMs),
            fadeInMillis = leftFadeIn,
            fadeOutMillis = leftFadeOut,
            keyframes = leftKf,
        ),
    ) ?: return null
    val rightAnchorOffset = if (seg.anchorSegmentId.isNullOrBlank()) 0L else seg.anchorOffsetMillis + offsetMs
    val right = sanitizeClipAudioSegment(
        seg.copy(
            id = UUID.randomUUID().toString(),
            range = ClipRange(splitSourceMs, seg.outMillis),
            startAtMillis = seg.startAtMillis + offsetMs,
            anchorOffsetMillis = rightAnchorOffset,
            fadeInMillis = rightFadeIn,
            fadeOutMillis = rightFadeOut,
            keyframes = rightKf,
        ),
    ) ?: return null
    val nextAudios = project.audioSegments.toMutableList()
    nextAudios[idx] = left
    nextAudios.add(idx + 1, right)
    return project.copy(audioSegments = nextAudios)
}

/**
 * 校验并复制外部 `.cube` 3D LUT 文件到工程私有 `media/luts/` 目录，返回工程相对路径 `media/luts/<file>.cube`。
 */
internal fun importCubeLutToProjectDir(projectDir: File, sourceFile: File): String? {
    if (!sourceFile.isFile || !sourceFile.name.endsWith(".cube", ignoreCase = true)) return null
    LutPresets.parseCubeFile(sourceFile) ?: return null
    val lutDir = File(projectDir, "media/luts")
    lutDir.mkdirs()
    val rawStem = sourceFile.nameWithoutExtension
        .replace(Regex("[^A-Za-z0-9_\\-\\u4E00-\\u9FFF]+"), "_")
        .trim('_')
        .ifEmpty { "custom_lut" }
        .take(40)
    var candidate = File(lutDir, "$rawStem.cube")
    var suffix = 1
    while (candidate.exists()) {
        if (candidate.length() == sourceFile.length() && candidate.readBytes().contentEquals(sourceFile.readBytes())) {
            return "media/luts/${candidate.name}"
        }
        candidate = File(lutDir, "${rawStem}_${suffix++}.cube")
    }
    Files.copy(sourceFile.toPath(), candidate.toPath(), StandardCopyOption.REPLACE_EXISTING)
    return "media/luts/${candidate.name}"
}

/**
 * 绘制期按播放头精确求值主轨视频/图片的关键帧变换参数（兼容滑块草稿实时覆盖，零重组）。
 */
internal fun evaluatePreviewTransformAtPlayhead(
    segments: List<ClipSegment>,
    draftTransformOverride: Pair<String, ClipTransformSettings>?,
    playheadMs: Long,
): ClipTransformSettings {
    if (segments.isEmpty()) return ClipTransformSettings()
    var cursor = 0L
    var activeSeg: ClipSegment? = null
    var activeStart = 0L
    for (seg in segments) {
        val end = cursor + seg.durationMillis
        if (playheadMs >= cursor && playheadMs < end) {
            activeSeg = seg
            activeStart = cursor
            break
        }
        cursor = end
    }
    val seg = activeSeg ?: run {
        val last = segments.last()
        activeStart = (cursor - last.durationMillis).coerceAtLeast(0L)
        last
    }
    val base = if (draftTransformOverride != null && draftTransformOverride.first == seg.id) {
        draftTransformOverride.second
    } else {
        when (seg) {
            is ClipSegment.Video -> seg.transform
            is ClipSegment.Still -> seg.transform
        }
    }
    val kf = when (seg) {
        is ClipSegment.Video -> seg.keyframes
        is ClipSegment.Still -> seg.keyframes
    }
    if (kf.isEmpty) return sanitizeClipTransform(base)
    // 拖拽滑块草稿覆盖期间让被拖参数实时响应，其余有关键帧轨道继续按播放头求值
    val localMs = (playheadMs - activeStart).coerceIn(0L, seg.durationMillis)
    val isDrafting = draftTransformOverride?.first == seg.id
    return sanitizeClipTransform(
        base.copy(
            scale = if (!isDrafting && kf.hasTrack(KeyframeProperty.SCALE)) {
                kf.evaluate(KeyframeProperty.SCALE, localMs, base.scale)
            } else base.scale,
            offsetX = if (!isDrafting && kf.hasTrack(KeyframeProperty.OFFSET_X)) {
                kf.evaluate(KeyframeProperty.OFFSET_X, localMs, base.offsetX)
            } else base.offsetX,
            offsetY = if (!isDrafting && kf.hasTrack(KeyframeProperty.OFFSET_Y)) {
                kf.evaluate(KeyframeProperty.OFFSET_Y, localMs, base.offsetY)
            } else base.offsetY,
            rotationDeg = if (!isDrafting && kf.hasTrack(KeyframeProperty.ROTATION)) {
                kf.evaluate(KeyframeProperty.ROTATION, localMs, base.rotationDeg)
            } else base.rotationDeg,
            opacity = if (!isDrafting && kf.hasTrack(KeyframeProperty.OPACITY)) {
                kf.evaluate(KeyframeProperty.OPACITY, localMs, base.opacity)
            } else base.opacity,
        ),
    )
}

/**
 * 基于主轨已加载的 40ms 波形峰值数据，为开启自动闪避的 BGM 构造实时预览增益包络。
 */
internal fun buildPreviewDuckingEnvelope(
    segments: List<ClipSegment>,
    segmentMaterials: Map<String, ClipMaterial>,
    waveformPeaksByPath: Map<String, WaveformPeaks>,
    totalDurationMs: Long,
    ducking: ClipAudioDucking,
): DuckingEnvelope? {
    val clean = ducking.sanitized()
    if (!clean.enabled || totalDurationMs <= 0L || segments.isEmpty() || waveformPeaksByPath.isEmpty()) {
        return null
    }
    data class SegmentWindow(
        val seg: ClipSegment.Video,
        val startMs: Long,
        val endMs: Long,
        val mat: ClipMaterial,
    )
    val windows = ArrayList<SegmentWindow>(segments.size)
    var cursor = 0L
    for (seg in segments) {
        val end = cursor + seg.durationMillis
        if (seg is ClipSegment.Video && !seg.disabled && !seg.muted) {
            val mat = segmentMaterials[seg.id]
            if (mat != null && mat.hasAudio) {
                windows += SegmentWindow(seg, cursor, end, mat)
            }
        }
        cursor = end
    }
    if (windows.isEmpty()) return null

    var hintIdx = 0
    return AudioDuckingEngine.computePreviewEnvelope(
        totalDurationMillis = totalDurationMs,
        ducking = clean,
        mainVoicePeaksAtGlobalBucket = { bucketStartMs, bucketEndMs ->
            val midMs = (bucketStartMs + bucketEndMs) / 2L
            while (hintIdx < windows.size && windows[hintIdx].endMs <= midMs) {
                hintIdx++
            }
            if (hintIdx >= windows.size) return@computePreviewEnvelope 0f
            val win = windows[hintIdx]
            if (midMs < win.startMs) return@computePreviewEnvelope 0f
            val localMs = (midMs - win.startMs).coerceIn(0L, win.seg.durationMillis)
            val srcOffset = win.seg.timelineOffsetToSourceMillis(localMs)
            val srcMs = if (win.seg.reversed) {
                (win.seg.outMillis - srcOffset).coerceIn(win.seg.inMillis, win.seg.outMillis)
            } else {
                (win.seg.inMillis + srcOffset).coerceIn(win.seg.inMillis, win.seg.outMillis)
            }
            val part = win.mat.parts.firstOrNull { srcMs >= it.startMillis && srcMs < it.endMillis }
                ?: return@computePreviewEnvelope 0f
            val peaks = waveformPeaksByPath[part.file.absolutePath] ?: return@computePreviewEnvelope 0f
            if (peaks.isEmpty || peaks.bucketMillis <= 0L) return@computePreviewEnvelope 0f
            val mediaMs = (part.mediaOffsetMillis + (srcMs - part.startMillis)).coerceAtLeast(0L)
            val idx = (mediaMs / peaks.bucketMillis).toInt().coerceIn(0, peaks.peaks.lastIndex)
            val rawPeak = (peaks.peaks[idx].toInt() and 0xFF) / 100f
            val volGain = if (win.seg.keyframes.hasTrack(KeyframeProperty.VOLUME)) {
                win.seg.keyframes.evaluate(KeyframeProperty.VOLUME, localMs, win.seg.volume)
            } else {
                win.seg.volume
            }
            (rawPeak * volGain).coerceIn(0f, 1f)
        },
    )
}
