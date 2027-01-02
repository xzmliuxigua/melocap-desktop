package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.ClipAudioSegment
import com.liverec.desktop.editing.ClipPipOverlay
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.importedDisplayName
import com.liverec.desktop.editing.mediaDirOf
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.util.Locale

/**
 * 剪辑页左栏的素材数据源。
 *
 * 三个标签的条目统一成 [MaterialItem]，界面只认这一种；「已添加」不另存状态，
 * 靠 `ClipSource` 与时间线里的片段比对 —— 状态越多越容易和草稿对不上。
 */

enum class MaterialTab(val label: String, val shortLabel: String) {
    RECORDING("录制视频", "录制"),
    EXTERNAL("外部视频", "视频"),
    IMAGE("图片", "图片"),
    AUDIO("音频", "音频"),
}

/** 素材库里的一张卡片。 */
data class MaterialItem(
    val id: String,
    val tab: MaterialTab,
    val source: ClipSource,
    val title: String,
    val subtitle: String,
    val file: File,
    val coverFile: File?,
)

/** 批量导入外部素材时的实时进度状态。 */
data class MaterialImportProgress(
    val completed: Int,
    val total: Int,
    val currentName: String,
) {
    val fraction: Float
        get() = if (total <= 0) 0f else (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

val SUPPORTED_VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "webm", "avi", "flv", "m4v", "ts")
val SUPPORTED_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
val SUPPORTED_AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma")

/** 按扩展名判断一个文件属于哪个标签。认不出返回 null（不猜）。 */
fun catalogTabOf(fileName: String): MaterialTab? {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        in SUPPORTED_VIDEO_EXTENSIONS -> MaterialTab.EXTERNAL
        in SUPPORTED_IMAGE_EXTENSIONS -> MaterialTab.IMAGE
        in SUPPORTED_AUDIO_EXTENSIONS -> MaterialTab.AUDIO
        else -> null
    }
}

/** 同一份素材在时间线里出现几次都算一个 —— 判据是来源，不是片段。 */
fun materialIdOf(source: ClipSource): String = "${source.kind.key}:${source.ref}"

fun addedMaterialIds(
    segments: List<ClipSegment>,
    audioSegments: List<ClipAudioSegment> = emptyList(),
    pipOverlays: List<ClipPipOverlay> = emptyList(),
): Set<String> = buildSet {
    segments.forEach { add(materialIdOf(it.source)) }
    audioSegments.forEach { add(materialIdOf(it.source)) }
    pipOverlays.forEach { add(materialIdOf(it.source)) }
}

/** 按标签与搜索关键字过滤素材列表。 */
fun filterMaterials(
    items: List<MaterialItem>,
    tab: MaterialTab,
    query: String,
): List<MaterialItem> {
    val trimmed = query.trim()
    return items.filter { item ->
        item.tab == tab && (
            trimmed.isEmpty() ||
                item.title.contains(trimmed, ignoreCase = true) ||
                item.subtitle.contains(trimmed, ignoreCase = true) ||
                item.file.name.contains(trimmed, ignoreCase = true)
            )
    }
}

/**
 * 安全删除项目 `media/` 中未被时间线引用的外部导入副本及其同名字幕侧车。
 * 录播场次或正在被片段引用的素材一律拒绝删除。
 */
fun deleteUnusedProjectMedia(
    projectDir: File,
    item: MaterialItem,
    usedIds: Set<String>,
): Boolean {
    if (item.source.kind != ClipSourceKind.FILE) return false
    if (item.id in usedIds) return false
    val mediaRoot = mediaDirOf(projectDir)
    val resolved = RecordingStorage.resolveRelative(projectDir, item.source.ref) ?: return false
    if (RecordingStorage.relativePathOf(mediaRoot, resolved) == null) return false
    if (!resolved.isFile) return false
    val deleted = resolved.delete() && !resolved.exists()
    if (deleted) {
        val sidecar = File(resolved.parentFile, "${resolved.nameWithoutExtension}.srt")
        if (sidecar.isFile) runCatching { sidecar.delete() }
    }
    return deleted
}

/** 项目 `media/` 里已经拷进来的文件。跳过拷贝中的临时文件。 */
fun loadProjectMedia(projectDir: File): List<MaterialItem> {
    val dir = mediaDirOf(projectDir)
    if (!dir.isDirectory) return emptyList()
    return dir.listFiles()
        ?.filter { it.isFile && !it.name.endsWith(".copying") }
        ?.mapNotNull { file ->
            val tab = catalogTabOf(file.name) ?: return@mapNotNull null
            val ref = "media/${file.name}"
            MaterialItem(
                id = materialIdOf(ClipSource.file(ref)),
                tab = tab,
                source = ClipSource.file(ref),
                title = importedDisplayName(file.name),
                subtitle = formatSize(file.length()),
                file = file,
                coverFile = if (tab == MaterialTab.IMAGE) file else null,
            )
        }
        ?.sortedByDescending { it.file.name }
        ?: emptyList()
}

/** 录制根目录下的全部场次。取不到相对路径或没有视频文件的场次跳过。 */
fun loadRecordingMaterials(recordingsRoot: File): List<MaterialItem> =
    RecordingStorage.sessions(recordingsRoot).mapNotNull { summary ->
        val ref = RecordingStorage.relativePathOf(recordingsRoot, summary.dir) ?: return@mapNotNull null
        val video = RecordingStorage.bestVideoIn(summary.dir)
            ?: RecordingStorage.segments(summary.dir).firstOrNull()
            ?: return@mapNotNull null
        MaterialItem(
            id = materialIdOf(ClipSource.session(ref)),
            tab = MaterialTab.RECORDING,
            source = ClipSource.session(ref),
            title = summary.title,
            subtitle = RecordingStorage.formatRange(summary),
            file = video,
            coverFile = RecordingStorage.coverJpgIn(summary.dir).takeIf { it.isFile && it.length() > 0L },
        )
    }

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1L shl 10 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
