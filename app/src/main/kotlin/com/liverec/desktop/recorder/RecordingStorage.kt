package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.core.FileNamingTemplate
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.export.MediaPathLeases
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 录制文件的落盘位置与目录结构。
 *
 * ```
 * Recordings/
 *   └── bilibili_21452505/              ← 平台_房间号
 *       └── 20260918_214530/            ← 本场开录时间
 *           ├── seg_000.flv
 *           ├── seg_001.flv.part        ← 正在写（或崩溃残留）
 *           ├── session.json            ← 本场元信息
 *           ├── danmaku.jsonl           ← 弹幕原始数据
 *           ├── danmaku.ass             ← 弹幕标准 ASS 字幕
 *           ├── session.mp4             ← 无损转封装产物，可无
 *           ├── session.mkv             ← 带软弹幕轨的封装产物，可无
 *           └── session.danmaku.mp4     ← 烧了弹幕的硬压制产物，可无
 * ```
 */
object RecordingStorage {

    private const val ROOT_NAME = "LiveRecRecordings"
    private const val PART_SUFFIX = ".part"

    @Volatile
    private var customRoot: File? = null

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    internal fun notifyChanged() {
        _revision.update { it + 1L }
    }

    fun setRootDirectory(dir: File) {
        val prev = customRoot?.absolutePath
        customRoot = dir
        if (prev != dir.absolutePath) {
            notifyChanged()
        }
    }

    fun root(override: File? = null): File {
        if (override != null) return override
        customRoot?.let { return it }
        val home = System.getProperty("user.home") ?: "."
        return File(home, ROOT_NAME)
    }

    private fun sessionStamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun titleStamp(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))

    fun roomDir(
        platform: PlatformId,
        roomId: String,
        streamerName: String? = null,
        rootDir: File = root(),
    ): File {
        val rawName = streamerName?.trim()?.takeIf { it.isNotBlank() }
        // ChannelsPlatform 若无自定义备注默认叫 "视频号主播"，不能让所有直链撞进同一个目录
        val isGenericChannelsName = platform == PlatformId.CHANNELS && rawName == "视频号主播"
        val cleanStreamer = if (isGenericChannelsName) null else rawName?.let { sanitize(it) }
        val fallbackName = "${platform.key}_${sanitize(roomId)}"
        val fallback = File(rootDir, fallbackName)

        if (cleanStreamer == null) return fallback

        val target = File(rootDir, cleanStreamer)
        // 若目标主播名目录已存在且里面已有其他平台/其他房间号的录像，追加平台与房间标识避免互踩
        if (target.exists() && hasConflictingOwner(target, platform, roomId)) {
            val disambiguated = "${cleanStreamer.take(36)}_${platform.key}_${sanitize(roomId).take(16)}"
            return File(rootDir, disambiguated)
        }

        // 兜底兼容与平滑迁移：若存在旧格式目录 "${platform.key}_${roomId}" 且目标主播名目录尚不存在，平滑重命名
        if (cleanStreamer != fallbackName && fallback.exists() && !target.exists()) {
            val renamed = runCatching { fallback.renameTo(target) }.getOrDefault(false)
            if (renamed) {
                AppLog.i(TAG, "已自动将旧房间目录 ${fallback.name} 重命名为主播名：${target.name}")
                rewriteClipProjectRefs(rootDir, mapOf(fallback.name to target.name), emptyMap())
                return target
            }
        }
        return target
    }

    private fun hasConflictingOwner(dir: File, platform: PlatformId, roomId: String): Boolean {
        val children = dir.listFiles { f -> f.isDirectory } ?: return false
        var sawReadableMeta = false
        for (session in children) {
            val meta = SessionMetaStore.read(session) ?: continue
            sawReadableMeta = true
            if (meta.platform == platform && meta.roomId == roomId) {
                return false
            }
        }
        return sawReadableMeta
    }

    fun newSessionDir(
        platform: PlatformId,
        roomId: String,
        streamerName: String? = null,
        rootDir: File = root(),
        roomTitle: String? = null,
        qualityLabel: String? = null,
        nameTemplate: String = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
        atMillis: Long = System.currentTimeMillis(),
        zone: TimeZone = TimeZone.getDefault(),
    ): File {
        val room = roomDir(platform, roomId, streamerName, rootDir)
        room.mkdirs()
        val base = if (nameTemplate == FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE) {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { timeZone = zone }.format(Date(atMillis))
        } else {
            FileNamingTemplate.renderSessionDirName(
                template = nameTemplate,
                anchorName = streamerName,
                roomId = roomId,
                title = roomTitle,
                platformName = platform.displayName,
                qualityLabel = qualityLabel,
                atMillis = atMillis,
                zone = zone,
            )
        }
        for (suffix in 1..99) {
            val name = if (suffix == 1) base else "${base}_$suffix"
            val candidate = File(room, name)
            if (candidate.mkdir()) return candidate
        }
        return File(room, "${base}_${System.nanoTime()}").apply { mkdirs() }
    }

    /** 将即时回放原子归档为一场可由录播媒体库发现的场次。 */
    fun importReplaySession(
        mp4Source: File,
        meta: SessionMeta,
        danmakuJsonlSource: File? = null,
        danmakuAssSource: File? = null,
        danmakuXmlSource: File? = null,
        rootDir: File = root(),
        zone: TimeZone = TimeZone.getDefault(),
        initialMarkers: List<SessionMarker> = emptyList(),
        nameTemplate: String = FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
    ): File? {
        if (!mp4Source.isFile || mp4Source.length() <= 0L) return null

        val effectiveMeta = meta.copy(
            instantReplay = true,
            cleanEnd = true,
            segmentCount = 0,
            totalBytes = mp4Source.length(),
        )
        val room = roomDir(
            effectiveMeta.platform,
            effectiveMeta.roomId,
            streamerName = effectiveMeta.anchorName ?: effectiveMeta.displayName,
            rootDir = rootDir,
        )
        check(room.mkdirs() || room.isDirectory) { "无法创建录播主播目录：${room.absolutePath}" }

        val stamp = effectiveMeta.startedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val base = if (nameTemplate == FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE) {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { timeZone = zone }
                .format(Date(stamp))
        } else {
            FileNamingTemplate.renderSessionDirName(
                template = nameTemplate,
                anchorName = effectiveMeta.anchorName ?: effectiveMeta.displayName,
                roomId = effectiveMeta.roomId,
                title = effectiveMeta.roomTitle,
                platformName = effectiveMeta.platform.displayName,
                qualityLabel = effectiveMeta.qualityLabel,
                atMillis = stamp,
                zone = zone,
            )
        }
        val sameFileStore = Files.getFileStore(mp4Source.toPath()) == Files.getFileStore(room.toPath())
        var stageDir: File? = null
        var markersWritten = false

        try {
            for (attempt in 1..10_000) {
                val candidateDir = File(room, if (attempt == 1) base else "${base}_$attempt")
                if (Files.exists(candidateDir.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
                val lease = MediaPathLeases.tryAcquire(
                    MediaPathLeases.Kind.EXCLUSIVE,
                    listOf(candidateDir),
                ) ?: continue

                var retryCandidate = false
                var published = false
                lease.use {
                    if (Files.exists(candidateDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                        retryCandidate = true
                    } else if (sameFileStore) {
                        val stage = stageDir ?: Files.createTempDirectory(
                            mp4Source.parentFile.toPath(),
                            ".instant-replay-stage-",
                        ).toFile().also { stageDir = it }
                        val stagedMp4 = File(stage, MP4_NAME)
                        if (!stagedMp4.isFile) {
                            SessionMetaStore.writeOrThrow(stage, effectiveMeta)
                            copyReplaySidecar(danmakuJsonlSource, File(stage, DANMAKU_JSONL_NAME))
                            copyReplaySidecar(danmakuAssSource, File(stage, DANMAKU_ASS_NAME))
                            copyReplaySidecar(danmakuXmlSource, File(stage, DANMAKU_XML_NAME))
                            if (initialMarkers.isNotEmpty()) {
                                markersWritten = SessionMarkerStore.writeForImport(stage, initialMarkers)
                            }
                            Files.move(mp4Source.toPath(), stagedMp4.toPath())
                        }

                        try {
                            try {
                                Files.move(stage.toPath(), candidateDir.toPath(), StandardCopyOption.ATOMIC_MOVE)
                            } catch (_: AtomicMoveNotSupportedException) {
                                Files.move(stage.toPath(), candidateDir.toPath())
                            }
                            stageDir = null
                            published = true
                        } catch (_: FileAlreadyExistsException) {
                            retryCandidate = true
                        }
                    } else {
                        try {
                            try {
                                Files.createDirectory(candidateDir.toPath())
                            } catch (_: FileAlreadyExistsException) {
                                retryCandidate = true
                            }
                            if (!retryCandidate) {
                                try {
                                    SessionMetaStore.writeOrThrow(candidateDir, effectiveMeta)
                                    copyReplaySidecar(danmakuJsonlSource, File(candidateDir, DANMAKU_JSONL_NAME))
                                    copyReplaySidecar(danmakuAssSource, File(candidateDir, DANMAKU_ASS_NAME))
                                    copyReplaySidecar(danmakuXmlSource, File(candidateDir, DANMAKU_XML_NAME))
                                    if (initialMarkers.isNotEmpty()) {
                                        markersWritten = SessionMarkerStore.writeForImport(candidateDir, initialMarkers)
                                    }
                                    val tmpMp4 = File(candidateDir, "$MP4_NAME.tmp")
                                    mp4Source.copyTo(tmpMp4, overwrite = false)
                                    if (!AtomicFiles.promoteTemp(
                                            tmpMp4,
                                            File(candidateDir, MP4_NAME),
                                            replaceExisting = false,
                                        )
                                    ) {
                                        throw IOException("无法原子发布即时回放视频：${candidateDir.absolutePath}")
                                    }
                                    published = true
                                } catch (error: Exception) {
                                    candidateDir.deleteRecursively()
                                    throw error
                                }
                            }
                        } catch (error: Exception) {
                            if (!retryCandidate) throw error
                        }
                    }
                }

                if (retryCandidate) continue
                if (published) {
                    if (!sameFileStore && mp4Source.exists() && !mp4Source.delete()) {
                        AppLog.w(TAG, "即时回放已归档，但无法删除工作目录源视频：${mp4Source.absolutePath}")
                    }
                    notifyChanged()
                    if (markersWritten) SessionMarkerStore.notifyChanged()
                    return candidateDir
                }
            }
            throw IOException("即时回放归档目录重名次数过多：${room.absolutePath}")
        } finally {
            stageDir?.let { stage ->
                val stagedMp4 = File(stage, MP4_NAME)
                if (stagedMp4.isFile && !mp4Source.exists()) {
                    runCatching { Files.move(stagedMp4.toPath(), mp4Source.toPath()) }
                        .onFailure { error ->
                            AppLog.w(TAG, "即时回放暂存清理时无法恢复源视频：${error.message}", error)
                        }
                }
                if (!stage.deleteRecursively()) {
                    AppLog.w(TAG, "即时回放暂存目录清理失败：${stage.absolutePath}")
                }
            }
        }
    }

    private fun copyReplaySidecar(source: File?, target: File) {
        if (source == null || !source.isFile || source.length() <= 0L) return
        try {
            source.copyTo(target, overwrite = false)
        } catch (error: Exception) {
            AppLog.w(TAG, "即时回放弹幕文件归档失败（${source.name}）：${error.message}", error)
        }
    }

    /**
     * 把崩溃残留的 `.part` 救成可播文件，并顺带将遗留的房间目录迁移为主播名。
     */
    fun recoverOrphans(
        rootDir: File = root(),
        minAgeMillis: Long = DEFAULT_MIN_AGE_MILLIS,
        excludedSessionDirs: Set<String> = emptySet(),
        migrateLegacy: Boolean = true,
    ): Int {
        if (!rootDir.exists()) return 0
        // 迁移必须在**任何扫描之前**完成。Windows 下只要目录里有一个文件句柄开着
        // （启动时 `RoomDirectory.seedFrom(sessions())` 就在读 session.json），
        // 整个目录就改不了名 —— 这个竞态一度让 55 场录播没被迁移。
        var migrated = 0
        if (migrateLegacy && excludedSessionDirs.isEmpty()) {
            migrated = migrateLegacyRoomDirs(rootDir)
            if (migrated > 0) {
                AppLog.i(TAG, "启动迁移：$migrated 个历史目录已改为主播名")
            }
        }
        val recovered = try {
            sweep(rootDir, System.currentTimeMillis() - minAgeMillis, excludedSessionDirs)
        } catch (e: Exception) {
            AppLog.e(TAG, "扫描崩溃残留分段失败：${e.message}", e)
            0
        }
        if (recovered > 0 || migrated > 0) {
            notifyChanged()
        }
        return recovered
    }

    /**
     * 将形如 bilibili_123456 的遗留旧目录自动迁移为主播真实名称目录。
     */
    fun migrateLegacyRoomDirs(rootDir: File = root()): Int {
        if (!rootDir.exists()) return 0
        var migrated = 0
        val folderRenames = LinkedHashMap<String, String>()
        val sessionRenames = LinkedHashMap<String, String>()
        rootDir.listFiles { f -> f.isDirectory }?.forEach { dir ->
            val name = dir.name
            val (platformKey, roomId) = splitRoomDirName(name)
            if (platformKey.isNotBlank() && roomId.isNotBlank()) {
                val anchorName = dir.listFiles { f -> f.isDirectory }
                    ?.asSequence()
                    ?.mapNotNull { SessionMetaStore.read(it)?.anchorName?.takeIf { a -> a.isNotBlank() } }
                    ?.firstOrNull()

                if (!anchorName.isNullOrBlank()) {
                    val targetName = sanitize(anchorName)
                    if (targetName != name) {
                        val targetDir = File(rootDir, targetName)
                        if (!targetDir.exists()) {
                            if (dir.renameTo(targetDir)) {
                                migrated++
                                folderRenames[name] = targetName
                                AppLog.i(TAG, "已自动将历史遗留目录 $name 迁移为主播名：$targetName")
                            } else {
                                // Windows 下只要目录里有一个文件句柄开着（比如启动时
                                // 的 `sessions()` 扫描正在读 session.json），整个目录就改不了名。
                                // 这个失败不能静默：用户会发现“迁移功能没生效”，却找不到任何线索。
                                AppLog.w(TAG, "历史目录迁移失败（可能有文件正被读取）：$name -> $targetName")
                            }
                        } else {
                            // 目标目录已存在（新版录制已先建了主播名目录）。
                            // 先核对是否为同一平台与房间，防止把跨平台同名主播的旧录播误合并到一起。
                            val legacyPlatform = PlatformId.fromKey(platformKey)
                            if (legacyPlatform != null && hasConflictingOwner(targetDir, legacyPlatform, roomId)) {
                                AppLog.w(TAG, "跳过跨平台同名历史目录合并：$name 与现有 $targetName 属不同平台或房间")
                            } else if (mergeInto(dir, targetDir, sessionRenames)) {
                                migrated++
                                AppLog.i(TAG, "已将历史目录 $name 合并进主播名目录：$targetName")
                            } else {
                                AppLog.w(TAG, "历史目录合并失败：$name -> $targetName")
                            }
                        }
                    }
                }
            }
        }
        if (folderRenames.isNotEmpty() || sessionRenames.isNotEmpty()) {
            rewriteClipProjectRefs(rootDir, folderRenames, sessionRenames)
        }
        return migrated
    }

    /**
     * 把 [source] 里的场次并进 [target]，并删掉空了的 [source]。
     *
     * 同名场次**绝不覆盖**：两边都叫 `20261020_100000` 时，后来的那份改名成
     * `..._2`、`..._3` 落地。覆盖的话会静默地丢掉一场录播 —— 而这个函数
     * 跑在启动时，用户不会知道发生了什么。
     *
     * 返回 true 表示至少有一场被并过去且 source 已清空。
     */
    private fun mergeInto(
        source: File,
        target: File,
        sessionRenames: MutableMap<String, String> = mutableMapOf(),
    ): Boolean {
        val sessions = source.listFiles { f -> f.isDirectory } ?: return false
        if (sessions.isEmpty()) return false

        var moved = 0
        sessions.forEach { session ->
            var dest = File(target, session.name)
            var n = 2
            while (dest.exists()) {
                dest = File(target, "${session.name}_$n")
                n++
            }
            if (runCatching { session.renameTo(dest) }.getOrDefault(false)) {
                sessionRenames["${source.name}/${session.name}"] = "${target.name}/${dest.name}"
                moved++
            } else {
                AppLog.w(TAG, "场次合并失败：${session.name}")
            }
        }

        if (moved == 0) return false
        // 全部搬完才删旧目录；没搬完就留着，下次启动再试
        val leftover = source.listFiles()?.any { it.isDirectory } == true
        if (!leftover) runCatching { source.delete() }
        return true
    }

    /**
     * 旧目录迁移或合并后，同步修正已有剪辑草稿里的 `SESSION` 相对引用，避免草稿变成黑屏断链。
     */
    private fun rewriteClipProjectRefs(
        rootDir: File,
        folderRenames: Map<String, String>,
        sessionRenames: Map<String, String>,
    ) {
        if (folderRenames.isEmpty() && sessionRenames.isEmpty()) return
        runCatching {
            val store = com.liverec.desktop.editing.EditingStorage.projects(rootDir)
            for (entry in store.list()) {
                var changed = false
                val updatedSegments = entry.project.segments.map { segment ->
                    if (segment is com.liverec.desktop.editing.ClipSegment.Video &&
                        segment.source.kind == com.liverec.desktop.editing.ClipSourceKind.SESSION
                    ) {
                        val ref = segment.source.ref
                        val newRef = remapSessionRef(ref, folderRenames, sessionRenames)
                        if (newRef != ref) {
                            changed = true
                            segment.copy(source = com.liverec.desktop.editing.ClipSource.session(newRef))
                        } else {
                            segment
                        }
                    } else {
                        segment
                    }
                }
                if (changed) {
                    store.write(entry.id, entry.project.copy(segments = updatedSegments))
                    AppLog.i(TAG, "已随目录迁移同步更新剪辑草稿引用：${entry.project.name} (${entry.id})")
                }
            }
        }.onFailure { e ->
            AppLog.w(TAG, "同步更新剪辑草稿路径失败：${e.message}", e)
        }
    }

    private fun remapSessionRef(
        ref: String,
        folderRenames: Map<String, String>,
        sessionRenames: Map<String, String>,
    ): String {
        sessionRenames[ref]?.let { return it }
        for ((oldFolder, newFolder) in folderRenames) {
            val prefix = "$oldFolder/"
            if (ref.startsWith(prefix)) {
                return "$newFolder/${ref.removePrefix(prefix)}"
            }
        }
        return ref
    }

    internal fun normalizePathKey(file: File): String {
        val resolved = runCatching { file.canonicalFile.toPath().normalize().toString() }
            .getOrElse { file.absoluteFile.toPath().normalize().toString() }
        return if (File.separatorChar == '\\') resolved.lowercase(java.util.Locale.ROOT) else resolved
    }

    internal fun normalizePathKey(path: String): String = normalizePathKey(File(path))

    private fun sweep(
        rootDir: File,
        cutoffMillis: Long,
        excludedSessionDirs: Set<String> = emptySet(),
    ): Int {
        val normalizedExcluded = excludedSessionDirs.mapTo(HashSet()) { normalizePathKey(it) }
        var recovered = 0
        rootDir.walkTopDown()
            .filter { it.isFile && it.name == "$MP4_NAME.tmp" }
            .forEach { part ->
                val parentDir = part.parentFile ?: return@forEach
                if (cleanupIncompleteReplayTemp(part, parentDir, cutoffMillis, normalizedExcluded)) {
                    recovered++
                }
            }

        rootDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(PART_SUFFIX) }
            .forEach { part ->
                val parentDir = part.parentFile
                if (parentDir != null && normalizePathKey(parentDir) in normalizedExcluded) {
                    return@forEach
                }
                if (part.lastModified() > cutoffMillis) {
                    AppLog.i(TAG, "跳过仍在写入的分段 ${part.name}")
                    return@forEach
                }
                if (part.length() <= FLV_HEADER_BYTES) {
                    AppLog.w(TAG, "丢弃空分段 ${part.name}")
                    part.delete()
                    return@forEach
                }
                val target = File(part.parentFile, part.name.removeSuffix(PART_SUFFIX))
                if (target.exists()) {
                    part.delete()
                    return@forEach
                }
                if (part.renameTo(target)) {
                    recovered++
                    AppLog.i(TAG, "救回崩溃残留分段：${target.name}（${target.length() / 1024} KB）")
                } else {
                    AppLog.e(TAG, "救回失败：${part.absolutePath}")
                }
            }
        return recovered
    }

    private fun cleanupIncompleteReplayTemp(
        part: File,
        parentDir: File,
        cutoffMillis: Long,
        normalizedExcludedSessionDirs: Set<String>,
    ): Boolean {
        fun stillEligible(): Boolean {
            if (!parentDir.isDirectory || !part.isFile || part.name != "$MP4_NAME.tmp") return false
            if (normalizePathKey(parentDir) in normalizedExcludedSessionDirs || part.lastModified() > cutoffMillis) return false
            val finalMp4 = mp4In(parentDir)
            val finalMp4Exists = Files.exists(finalMp4.toPath(), LinkOption.NOFOLLOW_LINKS)
            if (finalMp4Exists && (!finalMp4.isFile || finalMp4.length() > 0L)) return false
            if (SessionMetaStore.read(parentDir)?.instantReplay != true) return false
            return segments(parentDir).isEmpty()
        }

        if (!stillEligible()) return false
        val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(parentDir)) ?: return false
        return lease.use {
            if (!stillEligible()) return@use false
            if (!part.delete()) {
                AppLog.w(TAG, "清理即时回放临时视频失败：${part.absolutePath}")
                return@use false
            }

            val remaining = parentDir.listFiles().orEmpty()
            val allowedShellFiles = setOf(
                SessionMetaStore.FILE_NAME,
                SessionMarkerStore.FILE_NAME,
                DANMAKU_JSONL_NAME,
                DANMAKU_ASS_NAME,
                DANMAKU_XML_NAME,
                MP4_NAME,
            )
            val isKnownShellOnly = remaining.all { child ->
                child.isFile && child.name in allowedShellFiles &&
                    (child.name != MP4_NAME || child.length() == 0L)
            }
            if (isKnownShellOnly) {
                remaining.forEach { child ->
                    if (!child.delete()) {
                        AppLog.w(TAG, "清理即时回放残留文件失败：${child.absolutePath}")
                    }
                }
                if (!parentDir.delete() && parentDir.exists()) {
                    AppLog.w(TAG, "即时回放空壳目录未能删除：${parentDir.absolutePath}")
                }
            } else {
                AppLog.i(TAG, "临时视频已清理，但保留含其他文件的即时回放目录：${parentDir.absolutePath}")
            }
            AppLog.i(TAG, "清理崩溃残留即时回放临时视频：${part.absolutePath}")
            true
        }
    }

    fun segments(sessionDir: File): List<File> =
        sessionDir.listFiles { f -> f.isFile && f.name.endsWith(".flv") }
            ?.sortedBy { it.name }
            ?: emptyList()

    private const val CLIP_PREFIX = "clip_"
    private const val CLIP_SUFFIX = ".mp4"

    fun clipsIn(sessionDir: File): List<File> =
        sessionDir.listFiles { f -> f.isFile && clipIndexOf(f.name) > 0 }
            ?.sortedBy { it.name }
            ?: emptyList()

    fun clipIn(sessionDir: File, index: Int): File =
        File(sessionDir, CLIP_PREFIX + String.format(Locale.ROOT, "%03d", index) + CLIP_SUFFIX)

    fun nextClipIndexIn(sessionDir: File): Int =
        (clipsIn(sessionDir).maxOfOrNull { clipIndexOf(it.name) } ?: 0) + 1

    internal fun clipIndexOf(name: String): Int {
        if (!name.startsWith(CLIP_PREFIX) || !name.endsWith(CLIP_SUFFIX)) return 0
        val digits = name.substring(CLIP_PREFIX.length, name.length - CLIP_SUFFIX.length)
        if (digits.isEmpty() || !digits.all { it.isDigit() }) return 0
        return digits.toIntOrNull() ?: 0
    }

    const val MP4_NAME = "session.mp4"
    const val DANMAKU_MP4_NAME = "session.danmaku.mp4"
    const val MKV_NAME = "session.mkv"
    const val DANMAKU_JSONL_NAME = "danmaku.jsonl"
    const val DANMAKU_ASS_NAME = "danmaku.ass"
    const val DANMAKU_XML_NAME = "danmaku.xml"
    const val COVER_NAME = "cover.jpg"
    const val THUMB_NAME = "thumb.jpg"

    fun mp4In(sessionDir: File): File = File(sessionDir, MP4_NAME)
    fun danmakuMp4In(sessionDir: File): File = File(sessionDir, DANMAKU_MP4_NAME)
    fun mkvIn(sessionDir: File): File = File(sessionDir, MKV_NAME)
    fun danmakuJsonlIn(sessionDir: File): File = File(sessionDir, DANMAKU_JSONL_NAME)
    fun danmakuAssIn(sessionDir: File): File = File(sessionDir, DANMAKU_ASS_NAME)
    fun coverJpgIn(sessionDir: File): File {
        val thumb = File(sessionDir, THUMB_NAME)
        if (thumb.isFile && thumb.length() > 0L) return thumb
        return File(sessionDir, COVER_NAME)
    }

    fun isBurnedVideo(file: File): Boolean = file.name.equals(DANMAKU_MP4_NAME, ignoreCase = true)

    /** 选取可重新叠加弹幕的非空成片；没有干净成片时不回退到硬压制文件。 */
    fun cleanVideoIn(sessionDir: File): File? {
        val plain = mp4In(sessionDir)
        if (plain.isFile && plain.length() > 0L) return plain
        val mkv = mkvIn(sessionDir)
        return mkv.takeIf { it.isFile && it.length() > 0L }
    }

    fun bestVideoIn(sessionDir: File): File? {
        val burned = danmakuMp4In(sessionDir)
        if (burned.isFile && burned.length() > 0L) return burned
        val mkv = mkvIn(sessionDir)
        if (mkv.isFile && mkv.length() > 0L) return mkv
        val plain = mp4In(sessionDir)
        if (plain.isFile && plain.length() > 0L) return plain
        return null
    }

    fun sessions(rootDir: File = root()): List<SessionSummary> {
        if (!rootDir.exists()) return emptyList()

        return rootDir.listFiles { f -> f.isDirectory }
            ?.flatMap { roomDir ->
                // 目录名优先：新格式是纯主播名（`飞天狙想要努力变胖`），
                // 名字里根本没有平台和房间号。认不出时就从场次的
                // `session.json` 里读 —— 那才是真正的事实来源，目录名只是一个便利键。
                val fromName = splitRoomDirName(roomDir.name)
                val sessionDirs = roomDir.listFiles { f -> f.isDirectory } ?: return@flatMap emptyList()

                val fallback: Pair<String, String>? =
                    if (fromName.first.isBlank() || fromName.second.isBlank()) {
                        sessionDirs.firstNotNullOfOrNull { session ->
                            SessionMetaStore.read(session)
                                ?.let { meta -> meta.platform.key to meta.roomId }
                                ?.takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
                        }
                    } else null

                val platformKey = fromName.first.takeIf { it.isNotBlank() } ?: fallback?.first.orEmpty()
                val roomId = fromName.second.takeIf { it.isNotBlank() } ?: fallback?.second.orEmpty()

                sessionDirs.mapNotNull { summarize(it, platformKey, roomId) }
            }
            ?.sortedByDescending { it.startedAtMillis }
            ?: emptyList()
    }

    fun relativePathOf(rootDir: File, dir: File): String? = runCatching {
        val rootPath = rootDir.canonicalPath
        val dirPath = dir.canonicalPath
        if (dirPath == rootPath) return@runCatching null
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        if (!dirPath.startsWith(prefix)) return@runCatching null
        dirPath.substring(prefix.length)
            .split(File.separatorChar)
            .filter { it.isNotEmpty() }
            .joinToString("/")
            .ifEmpty { null }
    }.getOrNull()

    fun resolveRelative(rootDir: File, ref: String): File? {
        val cleaned = ref.trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.contains('\\')) return null
        if (cleaned.startsWith("/")) return null
        if (cleaned.length >= 2 && cleaned[1] == ':') return null
        val parts = cleaned.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        if (parts.any { it == "." || it == ".." }) return null
        return File(rootDir, parts.joinToString(File.separator))
    }

    internal fun summarize(
        sessionDir: File,
        platformKey: String,
        roomId: String,
    ): SessionSummary? {
        val all = sessionDir.listFiles() ?: emptyArray()
        if (all.isEmpty()) return null

        val flvFiles = ArrayList<File>()
        val clipFiles = ArrayList<File>()
        var mp4: File? = null
        var danmakuMp4: File? = null
        var mkv: File? = null
        var thumbCover: File? = null
        var plainCover: File? = null
        var hasDanmaku = false
        var occupiedBytes = 0L
        var incomplete = false

        for (child in all) {
            val name = child.name
            if (name.endsWith(PART_SUFFIX)) incomplete = true
            if (!child.isFile) continue
            val len = child.length()
            occupiedBytes += len
            when {
                name.endsWith(".flv", ignoreCase = true) -> flvFiles += child
                clipIndexOf(name) > 0 -> clipFiles += child
                name.equals(MP4_NAME, ignoreCase = true) -> mp4 = child
                name.equals(DANMAKU_MP4_NAME, ignoreCase = true) -> danmakuMp4 = child
                name.equals(MKV_NAME, ignoreCase = true) -> mkv = child
                name.equals(THUMB_NAME, ignoreCase = true) && len > 0L -> thumbCover = child
                name.equals(COVER_NAME, ignoreCase = true) && len > 0L -> plainCover = child
                name.equals(DANMAKU_JSONL_NAME, ignoreCase = true) ||
                    name.equals(DANMAKU_ASS_NAME, ignoreCase = true) -> hasDanmaku = true
            }
        }

        val files = if (flvFiles.size > 1) flvFiles.sortedBy { it.name } else flvFiles
        val clips = if (clipFiles.size > 1) clipFiles.sortedBy { it.name } else clipFiles
        val mp4Bytes = mp4?.length() ?: 0L
        val danmakuMp4Bytes = danmakuMp4?.length() ?: 0L
        val mkvBytes = mkv?.length() ?: 0L

        if (files.isEmpty() && mp4Bytes == 0L && danmakuMp4Bytes == 0L && mkvBytes == 0L && clips.isEmpty()) return null

        val meta = SessionMetaStore.read(sessionDir)
        val resolvedCover = thumbCover ?: plainCover
        return SessionSummary(
            dir = sessionDir,
            platformKey = meta?.platform?.key?.takeIf { it.isNotBlank() } ?: platformKey,
            roomId = meta?.roomId?.takeIf { it.isNotBlank() } ?: roomId,
            startedAtMillis = meta?.startedAtMillis?.takeIf { it > 0 }
                ?: files.firstOrNull()?.lastModified()
                ?: mp4?.lastModified()
                ?: danmakuMp4?.lastModified()
                ?: mkv?.lastModified()
                ?: clips.lastOrNull()?.lastModified()
                ?: sessionDir.lastModified(),
            lastModifiedMillis = files.lastOrNull()?.lastModified()
                ?: mp4?.lastModified()
                ?: danmakuMp4?.lastModified()
                ?: mkv?.lastModified()
                ?: clips.lastOrNull()?.lastModified()
                ?: sessionDir.lastModified(),
            segmentCount = files.size,
            totalBytes = files.sumOf { it.length() },
            occupiedBytes = occupiedBytes,
            mp4Bytes = mp4Bytes,
            danmakuMp4Bytes = danmakuMp4Bytes,
            mkvBytes = mkvBytes,
            clips = clips,
            incomplete = incomplete,
            meta = meta,
            existingCoverFile = resolvedCover,
            existingCoverLastModifiedMillis = resolvedCover?.lastModified() ?: 0L,
            hasDanmaku = hasDanmaku,
        )
    }

    fun formatRange(summary: SessionSummary): String = titleStamp(summary.startedAtMillis)
    fun formatMillis(millis: Long): String = titleStamp(millis)

    fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024)
        bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    internal fun splitRoomDirName(name: String): Pair<String, String> {
        val index = name.indexOf('_')
        if (index > 0) {
            val prefix = name.substring(0, index).lowercase()
            if (PlatformId.fromKey(prefix) != null) {
                return prefix to name.substring(index + 1)
            }
        }
        return "" to name
    }

    internal fun sanitize(raw: String): String =
        raw.trim()
            .replace(Regex("""[\\/:*?"<>|\x00-\x1f]+"""), "_")
            .trimEnd('.', ' ', '_')
            .take(64)
            .ifEmpty { "unknown" }

    private const val TAG = "RecordingStorage"
    private const val FLV_HEADER_BYTES = 13L
    private const val DEFAULT_MIN_AGE_MILLIS = 60_000L
}

data class SessionSummary(
    val dir: File,
    val platformKey: String,
    val roomId: String,
    val startedAtMillis: Long,
    val lastModifiedMillis: Long,
    val segmentCount: Int,
    val totalBytes: Long,
    val occupiedBytes: Long,
    val mp4Bytes: Long = 0L,
    val danmakuMp4Bytes: Long = 0L,
    val mkvBytes: Long = 0L,
    val clips: List<File> = emptyList(),
    val incomplete: Boolean = false,
    val meta: SessionMeta? = null,
    val existingCoverFile: File? = null,
    val existingCoverLastModifiedMillis: Long = 0L,
    val hasDanmaku: Boolean = false,
) {
    val title: String get() = meta?.label ?: roomId
    val isInstantReplay: Boolean get() = meta?.instantReplay == true
    val hasMp4: Boolean get() = mp4Bytes > 0L
    val hasDanmakuMp4: Boolean get() = danmakuMp4Bytes > 0L
    val hasMkv: Boolean get() = mkvBytes > 0L
    val hasVideo: Boolean get() = hasMp4 || hasDanmakuMp4 || hasMkv || segmentCount > 0
}
