package com.liverec.desktop.export

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 导出作品库。
 *
 * 两类产物汇到同一个目录：
 * - **高光切片**（从录播里无损切出来的），文件名是 `源直播时刻_主播名.mp4`；
 * - **剪辑成片**（剪辑专区导出的），文件名是 `导出时刻.mp4`。
 *
 * 存在录制根目录的**兄弟目录**，不能放进录制根目录：放进去的话
 * `RecordingStorage.sessions()` 会把它当成一场假录制，`RecordingCleaner` 还会真的去删。
 */
object ExportLibrary {

    private const val TAG = "ExportLibrary"
    private const val DIR_NAME = "LiveRecExport"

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
        return rootDir.listFiles { f -> f.isFile && f.name.endsWith(".mp4") }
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
        runCatching { rootDir.mkdirs() }.onFailure {
            AppLog.w(TAG, "导出目录建不出来：${it.message}", it)
            return null
        }

        val safeName = sanitize(anchorName.ifBlank { "未知主播" })
        val stamp = stampOf(sourceStartedAtMillis, zone)

        return runCatching {
            val target = AtomicFiles.moveUnique(source, rootDir, "${stamp}_$safeName", ".mp4")
                ?: error("同名冲突过多，无法归档")
            val captions = File(source.parentFile, source.nameWithoutExtension + ".srt")
            if (captions.isFile) {
                val targetCaptions = File(target.parentFile, target.nameWithoutExtension + ".srt")
                try {
                    java.nio.file.Files.move(captions.toPath(), targetCaptions.toPath())
                } catch (e: Exception) {
                    AppLog.w(TAG, "视频已归档，字幕保留在原目录：${captions.name}（${e.message}）", e)
                }
            }
            AppLog.i(TAG, "切片归档：${source.name} -> ${target.name}")
            target
        }.getOrElse { e ->
            AppLog.w(TAG, "切片归档失败：${source.absolutePath}（${e.message}）", e)
            null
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

    fun hasSubtitle(item: Item): Boolean =
        subtitleFileFor(item.file).let { it.isFile && it.length() > 0L }

    /**
     * 安全删除一份导出作品及其配套同名字幕/时间线/缩略图缓存。
     * 若正在生成字幕则返回失败原因，防止底层读取冲突。
     */
    fun deleteItem(
        item: Item,
        isSubtitleBusy: (File) -> Boolean = {
            com.liverec.desktop.translate.SubtitleService.isBusyKey(it.canonicalPath)
        },
    ): DeleteOutcome {
        val video = item.file
        if (isSubtitleBusy(video)) {
            return DeleteOutcome(deleted = false, freedBytes = 0L, reason = "该作品正在生成字幕，请先取消字幕任务")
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
        val sidecars = listOfNotNull(
            parent?.let { File(it, "$base.srt") },
            parent?.let { File(it, "$base.ass") },
            parent?.let { File(it, "${video.name}.timeline.json") },
            File(cacheDir, "$base.jpg"),
        )
        sidecars.forEach { side ->
            if (side.isFile) {
                val len = side.length()
                if (side.delete() || !side.exists()) {
                    freed += len
                }
            }
        }
        AppLog.i(TAG, "已删除导出作品：${video.name}（释放 ${RecordingStorage.formatSize(freed)}）")
        return DeleteOutcome(deleted = true, freedBytes = freed)
    }
}
