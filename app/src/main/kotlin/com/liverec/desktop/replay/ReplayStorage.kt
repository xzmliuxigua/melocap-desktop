package com.liverec.desktop.replay

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.recorder.RecordingStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 即时回放缓冲与导出临时目录；始终与录制根目录并列存放。 */
object ReplayStorage {

    private const val TAG = "ReplayStorage"
    private const val DIR_NAME = "LiveRecReplayBuffer"
    private const val EXPORTS_DIR_NAME = "_exports"
    private const val MAX_DIRECTORY_ATTEMPTS = 10_000

    private val dirLock = Any()
    private val trackedActiveDirs = linkedSetOf<File>()

    fun root(recordingsRoot: File = RecordingStorage.root()): File {
        val abs = recordingsRoot.absoluteFile
        return File(abs.parentFile ?: abs, DIR_NAME)
    }

    /** 为一场会话创建独占的磁盘回放缓冲目录。 */
    fun newBufferDir(sessionKey: String, rootDir: File = root()): File = synchronized(dirLock) {
        ensureDirectory(rootDir)
        val key = sanitizeSessionKey(sessionKey)
        createUniqueDirectory(rootDir, "buf_${key}_${stamp()}_").also {
            trackedActiveDirs += it.canonicalFile
        }
    }

    /** 为一次回放导出创建独占的临时工作目录。 */
    fun newExportWorkDir(rootDir: File = root()): File = synchronized(dirLock) {
        val exportsDir = File(rootDir, EXPORTS_DIR_NAME)
        ensureDirectory(exportsDir)
        createUniqueDirectory(exportsDir, "exp_${stamp()}_").also {
            trackedActiveDirs += it.canonicalFile
        }
    }

    /** 活动目录完成使用后解除保护，使后续启动清理可回收。 */
    fun untrackDir(dir: File) {
        synchronized(dirLock) {
            runCatching { dir.canonicalFile }
                .onFailure { error -> AppLog.w(TAG, "无法解析待解除保护的回放目录：${dir.absolutePath}（${error.message}）", error) }
                .getOrNull()
                ?.let(trackedActiveDirs::remove)
        }
    }

    /**
     * 清理不再活动的缓冲目录和导出临时子目录。
     * 仅处理本对象创建的 `buf_` / `_exports/exp_` 目录，并且拒绝越过 rootDir 删除。
     */
    fun cleanupStaleBuffers(activeDirs: Set<File> = emptySet(), rootDir: File = root()): Int = synchronized(dirLock) {
        if (!rootDir.isDirectory) return@synchronized 0
        val canonicalRoot = runCatching { rootDir.canonicalFile }.getOrElse { error ->
            AppLog.w(TAG, "无法解析回放缓冲根目录：${error.message}", error)
            return@synchronized 0
        }
        val protected = trackedActiveDirs.toMutableSet()
        activeDirs.mapNotNullTo(protected) { dir ->
            runCatching { dir.canonicalFile }.getOrElse { error ->
                AppLog.w(TAG, "无法解析活动回放目录：${dir.absolutePath}（${error.message}）", error)
                null
            }
        }

        var cleaned = 0
        val buffers = rootDir.listFiles() ?: return@synchronized 0
        for (candidate in buffers) {
            if (!candidate.name.startsWith("buf_") || !isDirectoryEntry(candidate)) continue
            if (isActive(candidate, protected)) continue
            val deleted = runCatching { deleteTreeSafely(candidate, canonicalRoot) }
                .onFailure { error ->
                    AppLog.w(TAG, "清理回放缓冲目录失败：${candidate.absolutePath}（${error.message}）", error)
                }
                .getOrDefault(false)
            if (deleted) {
                cleaned++
                runCatching { candidate.canonicalFile }.getOrNull()?.let(trackedActiveDirs::remove)
            } else {
                AppLog.w(TAG, "清理回放缓冲目录失败：${candidate.absolutePath}")
            }
        }

        val exportsDir = File(rootDir, EXPORTS_DIR_NAME)
        if (isRealDirectory(exportsDir, canonicalRoot)) {
            val workDirs = exportsDir.listFiles()
            if (workDirs == null) {
                AppLog.w(TAG, "无法读取回放导出临时目录：${exportsDir.absolutePath}")
            } else {
                for (candidate in workDirs) {
                    if (!candidate.name.startsWith("exp_") || !isDirectoryEntry(candidate)) continue
                    if (isActive(candidate, protected)) continue
                    val deleted = runCatching { deleteTreeSafely(candidate, canonicalRoot) }
                        .onFailure { error ->
                            AppLog.w(TAG, "清理回放导出临时目录失败：${candidate.absolutePath}（${error.message}）", error)
                        }
                        .getOrDefault(false)
                    if (deleted) {
                        cleaned++
                        runCatching { candidate.canonicalFile }.getOrNull()?.let(trackedActiveDirs::remove)
                    } else {
                        AppLog.w(TAG, "清理回放导出临时目录失败：${candidate.absolutePath}")
                    }
                }
            }
        }
        cleaned
    }

    /** 安全递归删除目录或文件；符号链接/联接点只删除链接本身，不遍历目标。 */
    fun deleteQuietly(file: File) = synchronized(dirLock) {
        val exists = runCatching { Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS) }
            .onFailure { error ->
                AppLog.w(TAG, "检查回放临时文件失败：${file.absolutePath}（${error.message}）", error)
            }
            .getOrDefault(false)
        if (!exists) {
            untrackDir(file)
            return@synchronized
        }

        val deleted = runCatching {
            val boundary = file.canonicalFile
            deleteTreeSafely(file, boundary)
        }.onFailure { error ->
            AppLog.w(TAG, "删除回放临时文件失败：${file.absolutePath}（${error.message}）", error)
        }.getOrDefault(false)
        if (deleted) {
            untrackDir(file)
        } else {
            AppLog.w(TAG, "删除回放临时文件失败：${file.absolutePath}")
        }
    }

    private fun sanitizeSessionKey(value: String): String =
        value.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.', ' ')
            .take(64)
            .ifBlank { "unknown" }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())

    private fun ensureDirectory(dir: File) {
        check(dir.isDirectory || dir.mkdirs()) { "无法创建回放缓冲目录：${dir.absolutePath}" }
    }

    private fun createUniqueDirectory(parent: File, prefix: String): File {
        check(parent.isDirectory) { "回放缓冲父目录不可用：${parent.absolutePath}" }
        for (counter in 1..MAX_DIRECTORY_ATTEMPTS) {
            val candidate = File(parent, "$prefix$counter")
            if (candidate.mkdir()) return candidate
            if (!candidate.exists()) {
                error("无法创建回放缓冲目录：${candidate.absolutePath}")
            }
        }
        error("回放缓冲目录重名次数过多：${parent.absolutePath}")
    }

    private fun isActive(candidate: File, activeCanonical: Set<File>): Boolean =
        runCatching { candidate.canonicalFile in activeCanonical }.getOrDefault(false)

    private fun isDirectoryEntry(file: File): Boolean = runCatching {
        val attrs = Files.readAttributes(
            file.toPath(),
            java.nio.file.attribute.BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )
        attrs.isDirectory || attrs.isSymbolicLink || attrs.isOther
    }.getOrDefault(false)

    private fun isRealDirectory(file: File, canonicalRoot: File): Boolean = runCatching {
        val attrs = Files.readAttributes(
            file.toPath(),
            java.nio.file.attribute.BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )
        if (!attrs.isDirectory || attrs.isSymbolicLink || attrs.isOther) return@runCatching false
        isWithinRoot(file.canonicalFile, canonicalRoot)
    }.getOrDefault(false)

    private fun deleteTreeSafely(file: File, canonicalRoot: File): Boolean {
        val path = file.toPath()
        val attrs = try {
            Files.readAttributes(
                path,
                java.nio.file.attribute.BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
        } catch (_: java.nio.file.NoSuchFileException) {
            return true
        }

        // 符号链接和 Windows 联接点只删除自身，绝不沿其目标递归。
        if (attrs.isSymbolicLink || attrs.isOther) {
            return Files.deleteIfExists(path) || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
        }

        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        if (!isWithinRoot(canonical, canonicalRoot)) {
            AppLog.w(TAG, "拒绝删除回放缓冲根目录之外的路径：${canonical.absolutePath}")
            return false
        }

        if (!attrs.isDirectory) {
            return Files.deleteIfExists(path) || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
        }

        val children = file.listFiles() ?: return false
        var allDeleted = true
        for (child in children) {
            if (!deleteTreeSafely(child, canonicalRoot)) allDeleted = false
        }
        val removed = runCatching { Files.deleteIfExists(path) }.getOrDefault(false)
        return allDeleted && (removed || !Files.exists(path, LinkOption.NOFOLLOW_LINKS))
    }

    private fun isWithinRoot(path: File, root: File): Boolean {
        val rootPath = root.canonicalPath
        val candidatePath = path.canonicalPath
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        return candidatePath == rootPath || candidatePath.startsWith(prefix)
    }
}
