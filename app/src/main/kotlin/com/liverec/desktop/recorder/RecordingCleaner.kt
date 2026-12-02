package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.CleanupCandidate
import com.liverec.desktop.data.CleanupPlan
import com.liverec.desktop.data.CleanupPlanner
import com.liverec.desktop.data.CleanupPolicy
import com.liverec.desktop.export.MediaPathLeases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * 按 [CleanupPolicy] 清理旧录制。
 */
object RecordingCleaner {

    private const val TAG = "RecordingCleaner"

    data class Report(
        val plan: CleanupPlan,
        val deletedCount: Int,
        val deletedBytes: Long,
        val failures: List<String>,
    ) {
        val ok: Boolean get() = failures.isEmpty()
    }

    fun preview(rootDir: File = RecordingStorage.root(), policy: CleanupPolicy): CleanupPlan {
        return CleanupPlanner.plan(
            candidates = candidatesFrom(
                sessions = RecordingStorage.sessions(rootDir),
                activePaths = activeSessionPaths(),
            ),
            policy = policy,
            nowMillis = System.currentTimeMillis(),
        )
    }

    suspend fun run(rootDir: File = RecordingStorage.root(), policy: CleanupPolicy): Report =
        withContext(Dispatchers.IO) {
            if (!policy.effective) return@withContext Report(CleanupPlan.EMPTY, 0, 0L, emptyList())

            val plan = CleanupPlanner.plan(
                candidates = candidatesFrom(
                    sessions = RecordingStorage.sessions(rootDir),
                    activePaths = activeSessionPaths(),
                ),
                policy = policy,
                nowMillis = System.currentTimeMillis(),
            )

            if (plan.isEmpty) {
                AppLog.i(TAG, "自动清理：没有需要删除的录制")
                return@withContext Report(plan, 0, 0L, emptyList())
            }

            val result = deleteSessions(rootDir, plan.doomed)
            AppLog.i(
                TAG,
                "自动清理：删除 ${result.deletedCount} 场、" +
                    "释放 ${RecordingStorage.formatSize(result.deletedBytes)}，" +
                    "剩余 ${RecordingStorage.formatSize(plan.remainingBytes)}",
            )
            if (!plan.reachedTarget) {
                AppLog.w(
                    TAG,
                    "自动清理没能降到上限以内，还有 " +
                        "${RecordingStorage.formatSize(plan.protectedBytes)} 正在录制中，已跳过",
                )
            }
            Report(plan, result.deletedCount, result.deletedBytes, result.failures)
        }

    private var activePathsProvider: () -> Set<String> = { emptySet() }
    private var convertingPathsProvider: () -> Set<String> = { emptySet() }
    @Volatile private var exportingPathsProvider: () -> Set<String> = { emptySet() }
    private var keepForeverResolver: (SessionSummary) -> Boolean = { false }

    fun registerActivePathsProvider(provider: () -> Set<String>) {
        activePathsProvider = provider
    }

    fun registerConvertingPathsProvider(provider: () -> Set<String>) {
        convertingPathsProvider = provider
    }

    fun registerExportingPathsProvider(provider: () -> Set<String>) {
        exportingPathsProvider = provider
    }

    fun registerKeepForeverResolver(resolver: (SessionSummary) -> Boolean) {
        keepForeverResolver = resolver
    }

    private fun canonicalOrAbsolute(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    private fun activeSessionPaths(): Set<String> =
        (activePathsProvider() + convertingPathsProvider() + exportingPathsProvider() + com.liverec.desktop.translate.SubtitleService.activePaths())
            .mapTo(mutableSetOf()) { canonicalOrAbsolute(File(it)) }

    internal fun candidatesFrom(
        sessions: List<SessionSummary>,
        activePaths: Set<String>,
        nowMillis: Long = System.currentTimeMillis(),
        lastActivityMillis: (File) -> Long = ::lastActivityMillis,
        isKeepForever: (SessionSummary) -> Boolean = keepForeverResolver,
    ): List<CleanupCandidate> {
        val normalizedActivePaths = activePaths.map { File(canonicalOrAbsolute(File(it))).toPath() }
        return sessions.map { summary ->
            val path = summary.dir.absolutePath
            val normalizedPath = File(canonicalOrAbsolute(summary.dir)).toPath()
            CleanupCandidate(
                path = path,
                startedAtMillis = summary.startedAtMillis,
                sizeBytes = summary.occupiedBytes,
                active = normalizedActivePaths.any { it.startsWith(normalizedPath) } ||
                    nowMillis - lastActivityMillis(summary.dir) < ACTIVE_GRACE_MILLIS,
                hasClips = summary.clips.isNotEmpty(),
                keepForever = isKeepForever(summary),
            )
        }
    }

    internal fun lastActivityMillis(dir: File): Long =
        dir.listFiles()?.maxOfOrNull { it.lastModified() } ?: dir.lastModified()

    internal data class DeleteReport(
        val deletedCount: Int,
        val deletedBytes: Long,
        val failures: List<String>,
    ) {
        val ok: Boolean get() = failures.isEmpty()
    }

    internal fun deleteSessions(rootDir: File, doomed: List<CleanupCandidate>): DeleteReport {
        val rootPath = runCatching { rootDir.canonicalPath }.getOrNull() ?: rootDir.absolutePath
        val prefix = rootPath.trimEnd(File.separatorChar) + File.separator

        var count = 0
        var bytes = 0L
        val failures = mutableListOf<String>()

        doomed.forEach { candidate ->
            val dir = File(candidate.path)
            val canonical = runCatching { dir.canonicalPath }.getOrNull()

            if (canonical == null || !canonical.startsWith(prefix)) {
                AppLog.e(TAG, "拒绝删除录制根目录之外的目标：${candidate.path}")
                failures += candidate.path
                return@forEach
            }
            if (!dir.exists() && !Files.isSymbolicLink(dir.toPath())) {
                return@forEach
            }

            // 预览可能早于导出入队；在真正递归删除之前独占整个场次。
            val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(dir))
            if (lease == null) {
                AppLog.i(TAG, "跳过正在使用的录制：${dir.name}")
                return@forEach
            }
            val deleted = lease.use {
                if (activeSessionPaths().any { File(it).toPath().startsWith(File(canonical).toPath()) }) {
                    AppLog.i(TAG, "保留已转为活跃的录制：${dir.name}")
                    return@forEach
                }
                safeDeleteDirectory(dir, prefix)
            }
            if (deleted >= 0L) {
                count++
                bytes += deleted
            } else {
                AppLog.w(TAG, "删除没有完全成功：${candidate.path}")
                failures += candidate.path
            }
        }

        return DeleteReport(count, bytes, failures)
    }

    /**
     * 安全删除目录：遇到符号链接/NTFS 联接点只解除链接本身，绝不沿目标目录向外递归删除。
     * @return 成功释放的字节数；失败返回 `-1L`。
     */
    internal fun safeDeleteDirectory(dir: File, rootCanonicalPrefix: String): Long {
        val path = dir.toPath()
        val attrs = runCatching {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull() ?: return 0L

        if (attrs.isSymbolicLink || attrs.isOther) {
            return if (runCatching { Files.deleteIfExists(path) }.getOrDefault(false)) 0L else -1L
        }

        if (!attrs.isDirectory) {
            val size = if (attrs.isRegularFile) attrs.size() else 0L
            return if (runCatching { Files.deleteIfExists(path) }.getOrDefault(false)) size else -1L
        }

        val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: return -1L
        if (!canonical.startsWith(rootCanonicalPrefix)) {
            AppLog.e(TAG, "拒绝跨越根目录边界删除：$canonical")
            return -1L
        }

        var freed = 0L
        var allDeleted = true
        val children = dir.listFiles() ?: emptyArray()
        for (child in children) {
            val childFreed = safeDeleteDirectory(child, rootCanonicalPrefix)
            if (childFreed < 0L) {
                allDeleted = false
            } else {
                freed += childFreed
            }
        }
        val selfDeleted = runCatching { Files.deleteIfExists(path) }.getOrDefault(false)
        return if (allDeleted && selfDeleted) freed else -1L
    }

    private const val ACTIVE_GRACE_MILLIS = 10 * 60 * 1000L
}
