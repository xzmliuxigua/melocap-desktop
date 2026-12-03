package com.liverec.desktop.export

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.Closeable
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** 进程内媒体路径租约。目录与其子路径冲突，互不相关的文件不用等待对方的 I/O。 */
internal object MediaPathLeases {
    enum class Kind { EXPORT, SUBTITLE, EXCLUSIVE, CONVERSION }

    private val held = mutableSetOf<Lease>()
    class Lease internal constructor(internal val kind: Kind, internal val paths: Set<Path>) : Closeable {
        override fun close() { synchronized(held) { held.remove(this) } }
    }

    fun key(file: File): Path = file.canonicalFile.toPath()
    private fun overlaps(a: Path, b: Path) = a.startsWith(b) || b.startsWith(a)

    fun tryAcquire(kind: Kind, files: Collection<File>): Lease? {
        val paths = files.mapTo(mutableSetOf(), ::key)
        return synchronized(held) {
            val conflict = held.any { other ->
                (kind == Kind.EXCLUSIVE || other.kind == Kind.EXCLUSIVE) &&
                    paths.any { path -> other.paths.any { overlaps(path, it) } }
            }
            if (conflict) null else Lease(kind, paths).also { held.add(it) }
        }
    }

    fun busy(kind: Kind, file: File): Boolean {
        val path = key(file)
        return synchronized(held) { held.any { it.kind == kind && it.paths.any { p -> overlaps(p, path) } } }
    }

    fun paths(kind: Kind): Set<String> = synchronized(held) {
        held.filter { it.kind == kind }.flatMapTo(mutableSetOf()) { lease -> lease.paths.map { it.toString() } }
    }
}

/**
 * 导出作品库。
 *
 * 三类产物汇到同一个目录：
 * - **高光切片**（从录播里无损切出来的），文件名是 `源直播时刻_主播名.mp4`；
 * - **剪辑成片**（剪辑专区导出的），文件名是 `导出时刻.mp4`；
 * - **即时回放**，文件名是 `源直播时刻_主播名_回放.mp4`，纯音频用 `.m4a`。
 *
 * 存在录制根目录的**兄弟目录**，不能放进录制根目录：放进去的话
 * `RecordingStorage.sessions()` 会把它当成一场假录制，`RecordingCleaner` 还会真的去删。
 */
object ExportLibrary {

    private const val TAG = "ExportLibrary"
    private const val DIR_NAME = "LiveRecExport"

    private val _revision = MutableStateFlow(0L)
    /** 每次归档或删除作品后递增，供「导出作品」页自动刷新列表。 */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _updates = MutableSharedFlow<File>(extraBufferCapacity = 16)
    /** 切片或回放归档后通知新作品路径。 */
    val updates: SharedFlow<File> = _updates.asSharedFlow()

    private val SUPPORTED_EXPORT_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "flv", "ts", "mov", "webm", "avi",
        "m4a", "mp3", "aac", "flac", "ogg", "opus", "wav",
    )
    private val replayLabelSuffix = Regex("(?:^|_)回放(?:_[0-9]+)?$")

    internal fun isSupportedExportFile(file: File): Boolean =
        file.isFile && !file.name.startsWith(".") && file.extension.lowercase(Locale.ROOT) in SUPPORTED_EXPORT_EXTENSIONS

    internal fun notifyChanged() {
        _revision.update { it + 1L }
    }

    private fun notifyPublished(target: File) {
        notifyChanged()
        _updates.tryEmit(target)
    }

    fun root(recordingsRoot: File = RecordingStorage.root()): File {
        val abs = recordingsRoot.absoluteFile
        return File(abs.parentFile ?: abs, DIR_NAME)
    }

    /** 一份导出作品。 */
    data class Item(
        val file: File,
        /** 时间前缀对应的时刻（切片是源直播时刻，成片是导出时刻）。 */
        val atMillis: Long,
        /** 卡片主标题里的名字：切片是主播名，成片为空。 */
        val label: String,
        /** 剪辑成片的原名（只做副标题展示，不进文件名）。 */
        val originName: String? = null,
    ) {
        val sizeBytes: Long get() = file.length()
        val isPlayable: Boolean get() = sizeBytes > 0L
    }

    /**
     * 扫描导出目录。目录不存在时返回空列表。
     */
    fun items(rootDir: File = root()): List<Item> {
        if (!rootDir.isDirectory) return emptyList()
        return rootDir.listFiles(::isSupportedExportFile)
            ?.mapNotNull { parse(it) }
            ?.sortedByDescending { it.atMillis }
            ?: emptyList()
    }

    /**
     * 从文件名解析出时间与主播名。
     *
     * 命名规则：`yyyyMMdd_HHmmss_主播名.mp4`。主播名可以含下划线，
     * 所以只拿前两段当时间，剩下的全归主播名。
     * 认不出时间的文件退回修改时间，保证总能列出来。
     */
    internal fun parse(file: File, zone: TimeZone = TimeZone.getDefault()): Item? {
        val base = file.nameWithoutExtension
        val parts = base.split('_')
        val leadingParsed = if (parts.size >= 2) parseTimestamp(parts[0], parts[1], zone) else null
        val trailingParsed = if (leadingParsed == null && parts.size >= 3) {
            parseTimestamp(parts[parts.size - 2], parts[parts.size - 1], zone)
        } else null
        val parsed = leadingParsed ?: trailingParsed

        val label = when {
            leadingParsed != null && parts.size >= 3 -> parts.drop(2).joinToString("_")
            leadingParsed != null && parts.size == 2 -> ""
            trailingParsed != null -> parts.dropLast(2).joinToString("_")
            else -> base
        }

        return Item(
            file = file,
            atMillis = parsed ?: file.lastModified(),
            label = label,
        )
    }

    internal fun parseTimestamp(date: String, time: String, zone: TimeZone): Long? {
        if (date.length != 8 || time.length != 6) return null
        if (!date.all { it.isDigit() } || !time.all { it.isDigit() }) return null
        return runCatching {
            val cal = Calendar.getInstance(zone, Locale.ROOT)
            cal.clear()
            cal.set(
                date.substring(0, 4).toInt(),
                date.substring(4, 6).toInt() - 1,
                date.substring(6, 8).toInt(),
                time.substring(0, 2).toInt(),
                time.substring(2, 4).toInt(),
                time.substring(4, 6).toInt(),
            )
            cal.timeInMillis
        }.getOrNull()
    }

    internal fun hasExplicitTimestamp(file: File, zone: TimeZone = TimeZone.getDefault()): Boolean {
        val parts = file.nameWithoutExtension.split('_')
        val leading = if (parts.size >= 2) parseTimestamp(parts[0], parts[1], zone) else null
        if (leading != null) return true
        return parts.size >= 3 && parseTimestamp(parts[parts.size - 2], parts[parts.size - 1], zone) != null
    }

    /** 格式化成文件名里的时间前缀。 */
    fun stampOf(millis: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).apply { this.timeZone = zone }.format(Date(millis))

    /**
     * 把一个切片移到导出目录。返回目标文件，失败返回 null。
     *
     * 同名文件已存在时加 `_2`、`_3` 后缀，绝不覆盖已有作品。
     */
    fun importClip(
        source: File,
        sourceStartedAtMillis: Long,
        anchorName: String,
        rootDir: File = root(),
        zone: TimeZone = TimeZone.getDefault(),
    ): File? {
        if (!source.isFile || source.length() <= 0L) return null
        val safeName = sanitize(anchorName.ifBlank { "未知主播" })
        val stamp = stampOf(sourceStartedAtMillis, zone)

        return runCatching {
            val captions = subtitleFileFor(source).takeUnless { Files.notExists(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
            val target = moveClipUnique(source, captions, rootDir, "${stamp}_$safeName")
                ?: error("同名冲突过多，无法归档")
            AppLog.i(TAG, "切片归档：${source.name} -> ${target.name}")
            notifyPublished(target)
            target
        }.getOrElse { e ->
            AppLog.w(TAG, "切片归档失败：${source.absolutePath}（${e.message}）", e)
            null
        }
    }

    private const val MAX_UNIQUE_ATTEMPTS = 10_000

    /**
     * 无覆盖原子移入导出目录：保证 `.mp4`（以及若存在伴生 `.srt`）同时避开已有同名 `.mp4` 与 `.srt`。
     */
    internal fun moveClipUnique(
        source: File,
        captions: File?,
        rootDir: File,
        baseName: String,
        commit: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath()); Unit },
    ): File? = moveExportUnique(source, captions, rootDir, baseName, extension = "mp4", commit = commit)

    private fun moveExportUnique(
        source: File,
        captions: File?,
        rootDir: File,
        baseName: String,
        extension: String,
        assSource: File? = null,
        commit: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath()); Unit },
    ): File? {
        check(source.isFile) { "待归档媒体不存在：${source.absolutePath}" }
        check(captions == null || captions.isFile) { "伴生字幕不可读：${captions?.absolutePath}" }
        check(rootDir.isDirectory || rootDir.mkdirs() || rootDir.isDirectory) { "无法创建导出目录：${rootDir.absolutePath}" }
        val sameStore = Files.getFileStore(source.toPath()) == Files.getFileStore(rootDir.toPath())
        for (attempt in 1..MAX_UNIQUE_ATTEMPTS) {
            val suffix = if (attempt == 1) "" else "_$attempt"
            val candidateVideo = File(rootDir, "$baseName$suffix.$extension")
            val candidateSrt = subtitleFileFor(candidateVideo)
            val candidateAss = assFileFor(candidateVideo)
            if (stemOccupied(candidateVideo)) continue
            val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(candidateVideo, candidateSrt, candidateAss))
                ?: continue
            try {
                if (stemOccupied(candidateVideo)) continue
                var srtPublished = false
                try {
                    // 保留字幕原件直到视频提交成功。两个最终路径都使用同卷、无覆盖的 rename。
                    if (captions != null) {
                        commitCopy(captions, candidateSrt, commit)
                        srtPublished = true
                    }
                    if (sameStore) commit(source, candidateVideo) else commitCopy(source, candidateVideo, commit)
                } catch (e: Exception) {
                    if (srtPublished && !candidateSrt.delete()) {
                        AppLog.w(TAG, "未发布视频；字幕原件保留，目标处还有副本：${candidateSrt.absolutePath}")
                    }
                    throw e
                }
                if (!sameStore && !source.delete()) AppLog.w(TAG, "归档成功，源视频副本未移除：${source.absolutePath}")
                if (captions != null && !captions.delete()) AppLog.w(TAG, "归档成功，源字幕副本未移除：${captions.absolutePath}")
                if (assSource != null) publishReplayAss(assSource, candidateAss, commit)
                return candidateVideo
            } catch (_: FileAlreadyExistsException) {
                continue
            } finally {
                lease.close()
            }
        }
        return null
    }

    private fun commitCopy(source: File, target: File, commit: (File, File) -> Unit) {
        val root = File(target.parentFile, ".clip-tmp")
        val stage = File(root, "clip-${UUID.randomUUID()}")
        val lease = checkNotNull(MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXPORT, listOf(stage)))
        lease.use {
            check(stage.mkdirs()) { "无法创建归档临时目录：${stage.absolutePath}" }
            val tmp = File(stage, "archive.part")
            try {
                Files.copy(source.toPath(), tmp.toPath())
                commit(tmp, target)
            } finally {
                tmp.delete()
                stage.delete()
                root.delete() // 仅移除空目录
            }
        }
    }

    /**
     * 归档即时回放，并尽力将同名弹幕 ASS 一并移入作品库。
     * 视频使用不覆盖的唯一原子移动；弹幕移动失败只记告警，不影响视频归档。
     */
    fun importReplay(
        source: File,
        sourceStartedAtMillis: Long,
        anchorName: String,
        extension: String = ".mp4",
        assSource: File? = null,
        rootDir: File = root(),
        zone: TimeZone = TimeZone.getDefault(),
    ): File? {
        if (!source.isFile || source.length() <= 0L) return null
        val safeName = sanitize(anchorName.ifBlank { "未知主播" })
        val stamp = stampOf(sourceStartedAtMillis, zone)
        val ext = extension.trim().lowercase(Locale.ROOT).ifBlank { ".mp4" }.removePrefix(".")

        return runCatching {
            require(ext in SUPPORTED_EXPORT_EXTENSIONS) { "不支持的回放扩展名：$extension" }
            val target = moveExportUnique(source, null, rootDir, "${stamp}_${safeName}_回放", ext, assSource)
                ?: error("同名冲突过多，无法归档")
            AppLog.i(TAG, "回放归档：${source.name} -> ${target.name}")
            notifyPublished(target)
            target
        }.getOrElse { e ->
            AppLog.w(TAG, "回放归档失败：${source.absolutePath}（${e.message}）", e)
            null
        }
    }

    private fun publishReplayAss(source: File, target: File, commit: (File, File) -> Unit) {
        try {
            if (!source.isFile || source.length() <= 0L) return
            if (Files.getFileStore(source.toPath()) == Files.getFileStore(target.parentFile.toPath())) {
                commit(source, target)
            } else {
                commitCopy(source, target, commit)
                if (!source.delete() && source.exists()) {
                    AppLog.w(TAG, "弹幕已复制到作品库，但原文件未能删除：${source.absolutePath}")
                }
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "回放已归档，弹幕归档失败：${source.name}（${e.message}）", e)
        }
    }

    /**
     * 把一个刚切出来的切片归档到导出目录。
     *
     * 时间前缀用**源直播时刻**（开录时间 + 片内偏移），不是导出时刻 ——
     * 否则同一场直播切出来的十个片段全堆在同一分钟，相册就失了意义。
     *
     * 认不出源直播时刻（没有 `session.json`）时**返回 null 且不动文件**：
     * 宁可不归档，也不能给用户的东西挂一个错时间的名字。
     */
    fun archiveClip(
        clipFile: File,
        sessionDir: File,
        offsetInVideoMillis: Long,
        fallbackAnchorName: String? = null,
        rootDir: File = root(),
        zone: TimeZone = TimeZone.getDefault(),
    ): File? {
        if (!clipFile.isFile || clipFile.length() <= 0L) return null

        val meta = SessionMetaStore.read(sessionDir) ?: return null
        val startedAt = meta.startedAtMillis
        if (startedAt <= 0L) return null

        val anchor = meta.anchorName?.takeIf { it.isNotBlank() }
            ?: meta.displayName?.takeIf { it.isNotBlank() }
            ?: fallbackAnchorName?.takeIf { it.isNotBlank() }
            ?: return null

        return importClip(
            source = clipFile,
            sourceStartedAtMillis = startedAt + offsetInVideoMillis.coerceAtLeast(0L),
            anchorName = anchor,
            rootDir = rootDir,
            zone = zone,
        )
    }

    /**
     * 归档独立视频或「导出作品」二次切片（`sessionDir == null`）。
     *
     * - 若源文件来自导出库（或文件名符合导出库时间戳命名），沿用 [parse] 的基准时刻加上片内偏移，并继承主播/作品标签；
     * - 否则回退到文件修改时间（再兜底当前时刻）与非占位符标题（或源文件名 stem）；
     * - 底层通过 [importClip] 无覆盖原子移入导出目录，绝不覆盖源文件或已有同名产物。
     */
    fun archiveStandaloneClip(
        clipFile: File,
        sourceFiles: List<File>,
        offsetInVideoMillis: Long,
        fallbackTitle: String? = null,
        rootDir: File = root(),
        zone: TimeZone = TimeZone.getDefault(),
        nowMillis: Long = System.currentTimeMillis(),
    ): File? {
        if (!clipFile.isFile || clipFile.length() <= 0L) return null

        val firstFile = sourceFiles.firstOrNull()
        val cleanTitle = fallbackTitle?.trim()?.takeIf {
            it.isNotBlank() && it != "导出作品" && it != "未命名成片"
        }

        val sourceStartedAtMillis: Long
        val anchorName: String
        if (firstFile != null) {
            val inExportDir = runCatching {
                firstFile.absoluteFile.parentFile?.canonicalFile == rootDir.canonicalFile
            }.getOrDefault(false)
            val hasStamp = hasExplicitTimestamp(firstFile, zone)
            val parsed = parse(firstFile, zone)
            val safeOffset = offsetInVideoMillis.coerceAtLeast(0L)

            sourceStartedAtMillis = when {
                hasStamp && parsed != null -> parsed.atMillis + safeOffset
                inExportDir -> (firstFile.lastModified().takeIf { it > 0L } ?: nowMillis) + safeOffset
                else -> firstFile.lastModified().takeIf { it > 0L } ?: nowMillis
            }

            anchorName = when {
                (inExportDir || hasStamp) && !parsed?.label.isNullOrBlank() -> parsed!!.label
                cleanTitle != null -> cleanTitle
                !parsed?.label.isNullOrBlank() -> parsed!!.label
                else -> firstFile.nameWithoutExtension
            }
        } else {
            sourceStartedAtMillis = nowMillis
            anchorName = cleanTitle ?: "切片"
        }

        return importClip(
            source = clipFile,
            sourceStartedAtMillis = sourceStartedAtMillis,
            anchorName = anchorName,
            rootDir = rootDir,
            zone = zone,
        )
    }

    /** Windows 文件名里不能出现的字符换成下划线。 */
    internal fun sanitize(name: String): String =
        name.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', ' ')
            .take(60)
            .ifBlank { "未知主播" }

    data class DeleteOutcome(
        val deleted: Boolean,
        val freedBytes: Long,
        val reason: String = "",
    )

    fun subtitleFileFor(videoFile: File): File =
        File(videoFile.parentFile, "${videoFile.nameWithoutExtension}.srt")

    /** 包括尚不存在的字幕路径，供读源、写字幕和实际删除共用。 */
    internal fun mediaAndSubtitleFiles(video: File): List<File> = listOf(video, subtitleFileFor(video))

    /** 不同格式的同名作品也会共用字幕/弹幕路径，归档时必须一起避让。 */
    internal fun stemOccupied(video: File): Boolean =
        Files.exists(video.toPath(), LinkOption.NOFOLLOW_LINKS) ||
            Files.exists(subtitleFileFor(video).toPath(), LinkOption.NOFOLLOW_LINKS) ||
            Files.exists(assFileFor(video).toPath(), LinkOption.NOFOLLOW_LINKS) ||
            SUPPORTED_EXPORT_EXTENSIONS.any { ext ->
                ext != video.extension && Files.exists(
                    File(video.parentFile, "${video.nameWithoutExtension}.$ext").toPath(),
                    LinkOption.NOFOLLOW_LINKS,
                )
            }

    fun hasSubtitle(item: Item): Boolean =
        subtitleFileFor(item.file).let { it.isFile && it.length() > 0L }

    fun assFileFor(videoFile: File): File =
        File(videoFile.parentFile, "${videoFile.nameWithoutExtension}.ass")

    fun hasDanmaku(item: Item): Boolean =
        assFileFor(item.file).let { it.isFile && it.length() > 0L }

    fun isReplayItem(item: Item): Boolean = replayLabelSuffix.containsMatchIn(item.label)

    /**
     * 安全删除一份导出作品及其配套同名字幕/时间线/缩略图缓存。
     * 若正在生成字幕则返回失败原因，防止底层读取冲突。
     */
    fun deleteItem(
        item: Item,
        isSubtitleBusy: (File) -> Boolean = { file ->
            val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            com.liverec.desktop.translate.SubtitleService.isBusyKey(key)
        },
    ): DeleteOutcome = deleteItem(
        item = item,
        isSubtitleBusy = isSubtitleBusy,
        isExportBusy = { file -> com.liverec.desktop.editing.EditingExportController.isInputBusy(file) },
    )

    internal fun deleteItem(
        item: Item,
        isSubtitleBusy: (File) -> Boolean,
        isExportBusy: (File) -> Boolean,
    ): DeleteOutcome {
        val video = item.file
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, mediaAndSubtitleFiles(video) + assFileFor(video))
            ?: return DeleteOutcome(false, 0L, "作品正在用于剪辑导出、字幕或其他文件操作，请稍后重试")
        return lease.use { deleteUnderLease(video, isSubtitleBusy, isExportBusy) }
    }

    private fun deleteUnderLease(
        video: File,
        isSubtitleBusy: (File) -> Boolean,
        isExportBusy: (File) -> Boolean,
    ): DeleteOutcome {
        if (isSubtitleBusy(video)) {
            return DeleteOutcome(deleted = false, freedBytes = 0L, reason = "该作品正在生成字幕，请先取消字幕任务")
        }
        if (isExportBusy(video)) {
            return DeleteOutcome(deleted = false, freedBytes = 0L, reason = "该作品正在用于剪辑或切片导出，请先等待完成或取消任务")
        }
        val parent = video.parentFile
        val base = video.nameWithoutExtension
        val cacheDir = File(System.getProperty("java.io.tmpdir") ?: ".", "liverec-export-thumbs")
        var freed = 0L
        if (video.exists()) {
            val len = video.length()
            if (!video.delete() || video.exists()) {
                return DeleteOutcome(deleted = false, freedBytes = 0L, reason = "删除失败，文件可能正被播放器或其他程序占用")
            }
            freed += len
        }
        val hasSiblingWithSameStem = parent?.listFiles()?.any { sibling ->
            sibling.name != video.name && isSupportedExportFile(sibling) &&
                sibling.nameWithoutExtension.equals(base, ignoreCase = true)
        } == true
        val sidecars = buildList {
            parent?.let { add(File(it, "${video.name}.timeline.json")) }
            if (!hasSiblingWithSameStem) {
                parent?.let {
                    add(subtitleFileFor(video))
                    add(assFileFor(video))
                }
                add(File(cacheDir, "$base.jpg"))
            }
        }
        sidecars.forEach { side ->
            if (side.isFile) {
                val len = side.length()
                if (side.delete() || !side.exists()) {
                    freed += len
                }
            }
        }
        AppLog.i(TAG, "已删除导出作品：${video.name}（释放 ${RecordingStorage.formatSize(freed)}）")
        notifyChanged()
        return DeleteOutcome(deleted = true, freedBytes = freed)
    }
}
