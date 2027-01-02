package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 把一条 [ClipSource]（剪辑项目里存的那个引用）翻译成 [ClipMaterial]（真的文件 + 真的区间）。
 *
 * [planExport] 只认 [ClipMaterial]，它不知道素材从哪来；录制目录长什么样、
 * 该拿哪个文件，全在这里。这一步错了的表现和坐标算错一样：
 * 成片里画面错位、或者剪出来的是别的内容。
 *
 * ## 场次素材优先选干净源
 *
 * 一场录制可能同时有 `session.mp4` / `session.mkv`、`session.danmaku.mp4` 和原始分段。
 * 剪辑台优先使用未硬压制弹幕的成片，其次使用原始分段，最后才回退到已压制文件：
 * 这样用户追加弹幕或礼物横幅时不会二次重影，也不会因导出器拒绝已压制素材而无法导出。
 * 指纹和加载共用同一套选源顺序，避免缓存让预览与导出落到不同素材。
 *
 * ## `null` 的含义只有一个：**这段素材现在拿不到**
 *
 * 场次被删了、目录是空的、`ref` 不合法（那道安全边界在
 * [RecordingStorage.resolveRelative] 里）、或者导入的那份副本还没落地。
 * 哪一种都不返回「空素材」：空素材到了 [planExport] 那里会被当成
 * 「素材比它短」而**静默**剪出一段空画面，那比报错难查得多。
 *
 * ## 缓存只记「找到了」的
 *
 * 同场次在一个项目里出现好几次是常态，而量时长要真读文件。
 * 但**找不到不记**：场次是用户能删也能补回来的。
 *
 * 缓存条目带一个**文件指纹**（各 part 的名字/大小/修改时间）。
 * 没有它的话，场次后来转出了 `session.mp4`、分段被删掉，同一个编辑会话里
 * 预览和导出还拿着旧坐标。指纹只读元数据，不跑 ffprobe。
 *
 * ## 线程
 *
 * 缓存是 [ConcurrentHashMap]。但**这里会读磁盘**（要跑 ffprobe），
 * 所以除了要在后台线程调，也别在每次重组时调。
 */
class ClipMaterialResolver(
    private val recordingsRoot: File,
    /** 项目自己的目录。导入的素材住在它下面的 `media/` 里。 */
    private val projectDir: File,
    private val ffmpegPathProvider: () -> String = {
        EditorHostRegistry.current().resolveFfmpegPath()
    },
) {

    private data class Cached(val signature: String, val material: ClipMaterial)

    private data class SessionInputs(val video: File?, val segments: List<File>)

    private val cache = ConcurrentHashMap<ClipSource, Cached>()

    /** 指纹与加载必须共用此选源顺序，尤其不能让 burned fallback 掩盖可用原始分段。 */
    private fun sessionInputs(dir: File): SessionInputs {
        RecordingStorage.cleanVideoIn(dir)?.let { return SessionInputs(video = it, segments = emptyList()) }
        val segments = RecordingStorage.segments(dir)
        if (segments.isNotEmpty()) return SessionInputs(video = null, segments = segments)
        return SessionInputs(video = RecordingStorage.bestVideoIn(dir), segments = emptyList())
    }

    fun resolve(source: ClipSource): ClipMaterial? {
        val signature = signatureOf(source) ?: return null
        cache[source]?.let { if (it.signature == signature) return it.material }
        return load(source)?.also { cache[source] = Cached(signature, it) }
    }

    /**
     * 素材在盘上的形状指纹。取不到返回 `null`（这时不该再用缓存）。
     *
     * 只读 `name` / `length` / `lastModified`，不读内容也不跑 ffprobe —— 这一步在每次
     * `resolve` 时都要跑，必须足够快。
     */
    private fun signatureOf(source: ClipSource): String? = when (source.kind) {
        ClipSourceKind.SESSION -> {
            val dir = RecordingStorage.resolveRelative(recordingsRoot, source.ref) ?: return null
            val inputs = sessionInputs(dir)
            inputs.video?.let {
                val timeline = com.liverec.desktop.postprocess.SessionMediaTimeline.sidecar(it)
                return if (timeline.exists()) "${stampOf(it)}|${stampOf(timeline)}" else stampOf(it)
            }
            val files = inputs.segments
            if (files.isEmpty()) null else files.joinToString("|") { stampOf(it) } + "|" + stampOf(File(dir,"session.json"))
        }
        ClipSourceKind.FILE -> {
            val file = RecordingStorage.resolveRelative(projectDir, source.ref) ?: return null
            stampOf(file)
        }
    }

    private fun stampOf(file: File): String = "${file.name}:${file.length()}:${file.lastModified()}"

    private fun load(source: ClipSource): ClipMaterial? = when (source.kind) {
        ClipSourceKind.SESSION -> loadSession(source.ref)
        ClipSourceKind.FILE -> loadImported(source.ref)
    }

    private fun loadSession(ref: String): ClipMaterial? {
        val dir = RecordingStorage.resolveRelative(recordingsRoot, ref) ?: return null
        val inputs = sessionInputs(dir)

        // 选源顺序和 signatureOf 共用 sessionInputs：干净成片 → 原始分段 → bestVideoIn 兜底。
        inputs.video?.let { video ->
            val info = MediaProbe.probe(video, ffmpegPathProvider())
            val hasVideo = info.hasVideo || !info.hasAudio
            val timeline = com.liverec.desktop.postprocess.SessionMediaTimeline.read(video)
            if (timeline != null && timeline.hasGaps) {
                val parts = timeline.coalescedMaterialParts(video)
                if (parts.isNotEmpty()) {
                    return ClipMaterial(parts, hasVideo = hasVideo, hasAudio = info.hasAudio)
                }
            }
            val endMillis = info.durationMillis.takeIf { it > 0L } ?: UNKNOWN_MATERIAL_MILLIS
            return ClipMaterial(listOf(MaterialPart(video, 0L, endMillis)), hasVideo = hasVideo, hasAudio = info.hasAudio)
        }

        val files = inputs.segments
        if (files.isEmpty()) return null

        val meta = com.liverec.desktop.data.SessionMetaStore.read(dir)
        val spans = meta?.segments.orEmpty().associateBy { it.name }
        if (files.all { (spans[it.name]?.durationMillis ?: 0L) > 0L }) {
            val isAudioOnlyPlatform = meta?.platform == com.liverec.desktop.platform.PlatformId.MISSEVAN
            val firstInfo = MediaProbe.probeStreamsOnly(files.first(), ffmpegPathProvider())
            val hasVideo = if (isAudioOnlyPlatform) false else (firstInfo.hasVideo || !firstInfo.hasAudio)
            val hasAudio = if (isAudioOnlyPlatform) true else firstInfo.hasAudio
            return ClipMaterial(
                parts = files.map { file ->
                    val span = spans.getValue(file.name)
                    MaterialPart(file, span.startMillis, span.endMillis)
                },
                seekable = false,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
            )
        }

        // 分段的时间轴各自从 0 开始，所以要累加成整场坐标。
        // 时长用 MediaProbe（ffprobe）量：实测误差约 1 帧。
        val ffmpegBin = ffmpegPathProvider()
        val parts = ArrayList<MaterialPart>(files.size)
        var cursor = 0L
        var anyVideo = false
        var anyAudio = false
        for (file in files) {
            val info = MediaProbe.probe(file, ffmpegBin)
            val duration = info.durationMillis
            if (duration <= 0L) {
                AppLog.w(TAG, "分段量不出时长，放弃解析以免坐标偏移：${file.name}")
                return null
            }
            if (info.hasVideo) anyVideo = true
            if (info.hasAudio) anyAudio = true
            parts += MaterialPart(file, cursor, cursor + duration)
            cursor += duration
        }
        if (parts.isEmpty()) return null
        val hasVideo = if (meta?.platform == com.liverec.desktop.platform.PlatformId.MISSEVAN) {
            false
        } else {
            anyVideo || !anyAudio
        }
        // 分段 FLV 不带索引，FFmpeg 切它要从头读到入点。它只影响快慢，不影响对错。
        return ClipMaterial(parts, seekable = false, hasVideo = hasVideo, hasAudio = anyAudio)
    }

    /**
     * 导入进来的那份副本，整份就是一段。
     *
     * 额外验一道「在 media/ 下面」：[RecordingStorage.resolveRelative] 只保证「没有跳出项目目录」，
     * 而项目目录里还有 `project.json`。一个手改过的 ref（`"project.json"`）
     * **确实是一个存在的文件**，过了那道闸就会被当成素材喂给 FFmpeg。
     */
    private fun loadImported(ref: String): ClipMaterial? {
        val file = RecordingStorage.resolveRelative(projectDir, ref) ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        if (RecordingStorage.relativePathOf(mediaDirOf(projectDir), file) == null) return null
        // 导入的东西可能是 mp3/m4a：那种素材没有画面，拿去导出只会报一句跟音频
        // 毫无关系的错。这里探一次，结果进缓存（指纹不变就不会再探）
        val info = MediaProbe.probe(file, ffmpegPathProvider())
        val endMillis = info.durationMillis.takeIf { it > 0L } ?: UNKNOWN_MATERIAL_MILLIS
        val hasVideo = info.hasVideo || !info.hasAudio
        return ClipMaterial(
            listOf(MaterialPart(file, 0L, endMillis)),
            hasVideo = hasVideo,
            hasAudio = info.hasAudio,
        )
    }

    /** 解析导入项目目录下的 `.cube` 3D LUT 文件（强校验位于 `media/` 目录内防越权遍历）。 */
    fun resolveLutFile(lutRef: String?): File? {
        val clean = lutRef?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val file = RecordingStorage.resolveRelative(projectDir, clean) ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        if (!file.extension.equals("cube", ignoreCase = true)) return null
        if (RecordingStorage.relativePathOf(mediaDirOf(projectDir), file) == null) return null
        return file
    }

    private companion object {
        private const val TAG = "ClipMaterialResolver"
    }
}
