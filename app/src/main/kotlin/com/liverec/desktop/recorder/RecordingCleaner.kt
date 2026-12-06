package com.liverec.desktop.recorder

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.CleanupCandidate
import com.liverec.desktop.data.CleanupPlan
import com.liverec.desktop.data.CleanupPlanner
import com.liverec.desktop.data.CleanupPolicy
import com.liverec.desktop.data.ReplayCleanupPolicy
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.editing.ClipProjectStore
import com.liverec.desktop.editing.ClipSourceKind
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.export.MediaPathLeases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap

/**
 * 按 [CleanupPolicy] 清理旧录制。
 */
object RecordingCleaner {

    private const val TAG = "RecordingCleaner"
    private const val DRAFT_SCAN_FAILURE = "无法确认剪辑草稿引用，已停止清理录制"
    private val runMutex = Mutex()
    private val MANUAL_REPLAY_TRIGGERS = setOf(
        SessionMeta.REPLAY_TRIGGER_MANUAL,
        SessionMeta.REPLAY_TRIGGER_HOTKEY,
        SessionMeta.REPLAY_TRIGGER_MANUAL_FORWARD,
    )

    data class Report(
        val plan: CleanupPlan,
        val deletedCount: Int,
        val deletedBytes: Long,
        val failures: List<String>,
    ) {
        val ok: Boolean get() = failures.isEmpty()
    }

    fun preview(
        rootDir: File = RecordingStorage.root(),
        policy: CleanupPolicy,
        excludeInstantReplays: Boolean = false,
    ): CleanupPlan {
        val candidates = candidatesFrom(
            sessions = RecordingStorage.sessions(rootDir),
            activePaths = activeSessionPaths(),
            draftScan = scanEditingDraftSessionPaths(rootDir),
        ).let { list -> if (excludeInstantReplays) list.filterNot { it.isInstantReplay } else list }
        return CleanupPlanner.plan(
            candidates = candidates,
            policy = policy,
            nowMillis = System.currentTimeMillis(),
        )
    }

    suspend fun run(
        rootDir: File = RecordingStorage.root(),
        policy: CleanupPolicy,
        excludeInstantReplays: Boolean = false,
    ): Report = withContext(Dispatchers.IO) {
        if (!policy.effective) return@withContext Report(CleanupPlan.EMPTY, 0, 0L, emptyList())

        runMutex.withLock {
            val draftScan = scanEditingDraftSessionPaths(rootDir)
            if (draftScan.uncertain) return@withLock draftScanFailureReport()
            val candidates = candidatesFrom(
                sessions = RecordingStorage.sessions(rootDir),
                activePaths = activeSessionPaths(),
                draftScan = draftScan,
            ).let { list -> if (excludeInstantReplays) list.filterNot { it.isInstantReplay } else list }

            val plan = CleanupPlanner.plan(
                candidates = candidates,
                policy = policy,
                nowMillis = System.currentTimeMillis(),
            )

            if (plan.isEmpty) {
                AppLog.i(TAG, "自动清理：没有需要删除的录制")
                return@withLock Report(plan, 0, 0L, emptyList())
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
                        "${RecordingStorage.formatSize(plan.protectedBytes)} 正在录制中或受保护，已跳过",
                )
            }
            Report(plan, result.deletedCount, result.deletedBytes, result.failures)
        }
    }

    fun previewReplayCleanup(
        rootDir: File = RecordingStorage.root(),
        policy: ReplayCleanupPolicy,
        excludePaths: Set<Path> = emptySet(),
    ): CleanupPlan {
        return CleanupPlanner.planReplays(
            candidates = candidatesFrom(
                sessions = RecordingStorage.sessions(rootDir),
                activePaths = activeSessionPaths(),
                draftScan = scanEditingDraftSessionPaths(rootDir),
                excludePaths = excludePaths,
                bypassGraceForArchivedReplays = true,
            ),
            policy = policy,
            nowMillis = System.currentTimeMillis(),
        )
    }

    suspend fun runReplayCleanup(
        rootDir: File = RecordingStorage.root(),
        policy: ReplayCleanupPolicy,
        excludePaths: Set<Path> = emptySet(),
    ): Report = withContext(Dispatchers.IO) {
        val cleanPolicy = policy.sanitized()
        if (!cleanPolicy.effective) return@withContext Report(CleanupPlan.EMPTY, 0, 0L, emptyList())

        runMutex.withLock {
            val draftScan = scanEditingDraftSessionPaths(rootDir)
            if (draftScan.uncertain) return@withLock draftScanFailureReport()
            val plan = CleanupPlanner.planReplays(
                candidates = candidatesFrom(
                    sessions = RecordingStorage.sessions(rootDir),
                    activePaths = activeSessionPaths(),
                    draftScan = draftScan,
                    excludePaths = excludePaths,
                    bypassGraceForArchivedReplays = true,
                ),
                policy = cleanPolicy,
                nowMillis = System.currentTimeMillis(),
            )

            if (plan.isEmpty) {
                AppLog.i(TAG, "回放自动清理：没有需要删除的即时回放")
                return@withLock Report(plan, 0, 0L, emptyList())
            }

            val result = deleteSessions(rootDir, plan.doomed)
            AppLog.i(
                TAG,
                "回放自动清理：删除 ${result.deletedCount} 条、" +
                    "释放 ${RecordingStorage.formatSize(result.deletedBytes)}，" +
                    "剩余 ${RecordingStorage.formatSize(plan.remainingBytes)}",
            )
            if (!plan.reachedTarget) {
                AppLog.w(
                    TAG,
                    "回放自动清理没能降到上限以内，还有 " +
                        "${RecordingStorage.formatSize(plan.protectedBytes)} 受书签/草稿/永久保留或活跃状态保护，已跳过",
                )
            }
            Report(plan, result.deletedCount, result.deletedBytes, result.failures)
        }
    }

    @Volatile private var activePathsProvider: () -> Set<String> = { emptySet() }
    @Volatile private var convertingPathsProvider: () -> Set<String> = { emptySet() }
    @Volatile private var exportingPathsProvider: () -> Set<String> = { emptySet() }
    private val defaultDraftProviderToken = Any()
    private val editingDraftPathsProviders = ConcurrentHashMap<Any, () -> Set<Path>>()
    @Volatile private var keepForeverResolver: (SessionSummary) -> Boolean = { false }

    fun registerActivePathsProvider(provider: () -> Set<String>) {
        activePathsProvider = provider
    }

    fun registerConvertingPathsProvider(provider: () -> Set<String>) {
        convertingPathsProvider = provider
    }

    fun registerExportingPathsProvider(provider: () -> Set<String>) {
        exportingPathsProvider = provider
    }

    fun registerEditingDraftPathsProvider(provider: () -> Set<Path>) =
        registerEditingDraftPathsProvider(defaultDraftProviderToken, provider)

    fun registerEditingDraftPathsProvider(token: Any, provider: () -> Set<Path>) {
        synchronized(editingDraftPathsProviders) { editingDraftPathsProviders[token] = provider }
    }

    fun unregisterEditingDraftPathsProvider(token: Any) {
        synchronized(editingDraftPathsProviders) { editingDraftPathsProviders.remove(token) }
    }

    fun registerKeepForeverResolver(resolver: (SessionSummary) -> Boolean) {
        keepForeverResolver = resolver
    }

    private fun canonicalOrAbsolute(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    private fun normalizedPath(file: File): Path =
        File(canonicalOrAbsolute(file)).toPath().normalize()

    private fun hasActiveMediaLease(dir: File): Boolean = runCatching {
        MediaPathLeases.Kind.entries.any { MediaPathLeases.busy(it, dir) }
    }.getOrDefault(false)

    private fun activeSessionPaths(): Set<String> =
        (activePathsProvider() + convertingPathsProvider() + exportingPathsProvider() + com.liverec.desktop.translate.SubtitleService.activePaths())
            .mapTo(mutableSetOf()) { canonicalOrAbsolute(File(it)) }

    internal data class DraftScanResult(val paths: Set<Path>, val uncertain: Boolean)

    private fun draftScanFailureReport(): Report {
        AppLog.w(TAG, DRAFT_SCAN_FAILURE)
        return Report(CleanupPlan.EMPTY, 0, 0L, listOf(DRAFT_SCAN_FAILURE))
    }

    internal fun collectEditingDraftSessionPaths(rootDir: File): Set<Path> =
        scanEditingDraftSessionPaths(rootDir).paths

    internal fun scanEditingDraftSessionPaths(rootDir: File): DraftScanResult {
        val protectedPaths = LinkedHashSet<Path>()
        var uncertain = false

        // 先取内存快照，再读磁盘。异步保存发布后即使已注销，磁盘仍可接续保护。
        val providers = synchronized(editingDraftPathsProviders) { editingDraftPathsProviders.values.toList() }
        for (provider in providers) {
            runCatching {
                provider().mapTo(protectedPaths) { normalizedPath(it.toFile()) }
            }.onFailure { e ->
                uncertain = true
                AppLog.w(TAG, "读取内存剪辑草稿引用路径失败：${e.message}", e)
            }
        }
        runCatching {
            val projectsRoot = EditingStorage.projectsRoot(rootDir)
            if (Files.notExists(projectsRoot.toPath(), LinkOption.NOFOLLOW_LINKS)) return@runCatching
            val dirs = projectsRoot.listFiles() ?: error("无法列出剪辑草稿目录：${projectsRoot.absolutePath}")
            val store = EditingStorage.projects(rootDir)
            for (dir in dirs) {
                if (Files.isRegularFile(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
                val projectFile = File(dir, ClipProjectStore.FILE_NAME)
                if (Files.notExists(projectFile.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
                val project = store.read(dir.name)
                if (project == null) {
                    uncertain = true
                    AppLog.w(TAG, "无法读取剪辑草稿：${projectFile.absolutePath}")
                    continue
                }
                for (segment in project.segments) {
                    if (segment.source.kind == ClipSourceKind.SESSION) {
                        val resolved = RecordingStorage.resolveRelative(rootDir, segment.source.ref)
                        if (resolved != null) {
                            protectedPaths.add(normalizedPath(resolved))
                        }
                    }
                }
            }
        }.onFailure { e ->
            uncertain = true
            AppLog.w(TAG, "扫描剪辑草稿引用路径失败：${e.message}", e)
        }
        return DraftScanResult(protectedPaths, uncertain)
    }

    internal fun candidatesFrom(
        sessions: List<SessionSummary>,
        activePaths: Set<String>,
        nowMillis: Long = System.currentTimeMillis(),
        lastActivityMillis: (File) -> Long = ::lastActivityMillis,
        isKeepForever: (SessionSummary) -> Boolean = keepForeverResolver,
        editingDraftPaths: Set<Path> = emptySet(),
        excludePaths: Set<Path> = emptySet(),
        hasMediaLease: (File) -> Boolean = ::hasActiveMediaLease,
        bypassGraceForArchivedReplays: Boolean = false,
        draftScan: DraftScanResult = DraftScanResult(editingDraftPaths, uncertain = false),
    ): List<CleanupCandidate> {
        val normalizedActivePaths = activePaths.map { normalizedPath(File(it)) }
        val normalizedDraftPaths = draftScan.paths.mapTo(HashSet()) { normalizedPath(it.toFile()) }
        val normalizedExcludePaths = excludePaths.mapTo(HashSet()) { normalizedPath(it.toFile()) }
        return sessions.map { summary ->
            val path = summary.dir.absolutePath
            val normalizedDir = normalizedPath(summary.dir)
            val inActivePaths = normalizedActivePaths.any { it.startsWith(normalizedDir) }
            val inExcludePaths = normalizedExcludePaths.any { it.startsWith(normalizedDir) }
            val leased = hasMediaLease(summary.dir)
            val isArchivedReplay = summary.isInstantReplay && summary.meta?.cleanEnd == true && !summary.incomplete
            val withinGracePeriod = if (bypassGraceForArchivedReplays && isArchivedReplay) {
                false
            } else {
                nowMillis - lastActivityMillis(summary.dir) < ACTIVE_GRACE_MILLIS
            }
            val referencedByDraft = draftScan.uncertain || normalizedDraftPaths.any { it.startsWith(normalizedDir) }
            val hasManualBookmarks = if (summary.isInstantReplay) {
                SessionMarkerStore.hasManualUserMarkersFailClosed(summary.dir)
            } else {
                false
            }
            val meta = summary.meta
            val highlightScore = meta?.replayHighlightScore?.takeIf { it.isFinite() }
                ?: meta?.replayPeakRatio?.takeIf { it.isFinite() }
                ?: 0.0
            val manualReplayTrigger = meta?.replayTrigger in MANUAL_REPLAY_TRIGGERS

            CleanupCandidate(
                path = path,
                startedAtMillis = summary.startedAtMillis,
                sizeBytes = summary.occupiedBytes,
                active = inActivePaths || inExcludePaths || leased || withinGracePeriod,
                hasClips = summary.clips.isNotEmpty(),
                keepForever = isKeepForever(summary),
                isInstantReplay = summary.isInstantReplay,
                hasManualBookmarks = hasManualBookmarks,
                referencedByEditingDraft = referencedByDraft,
                highlightScore = highlightScore,
                manualReplayTrigger = manualReplayTrigger,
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

        for (candidate in doomed) {
            val dir = File(candidate.path)
            val canonical = runCatching { dir.canonicalPath }.getOrNull()

            if (canonical == null || !canonical.startsWith(prefix)) {
                AppLog.e(TAG, "拒绝删除录制根目录之外的目标：${candidate.path}")
                failures += candidate.path
                continue
            }
            if (!dir.exists() && !Files.isSymbolicLink(dir.toPath())) {
                continue
            }

            // 预览可能早于导出入队；在真正递归删除之前独占整个场次。
            val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(dir))
            if (lease == null) {
                AppLog.i(TAG, "跳过正在使用的录制：${dir.name}")
                continue
            }
            val deleted = lease.use {
                val canonicalPath = File(canonical).toPath().normalize()
                if (activeSessionPaths().any { File(it).toPath().normalize().startsWith(canonicalPath) }) {
                    AppLog.i(TAG, "保留已转为活跃的录制：${dir.name}")
                    return@use null
                }
                val draftScan = scanEditingDraftSessionPaths(rootDir)
                if (draftScan.uncertain) {
                    AppLog.w(TAG, DRAFT_SCAN_FAILURE)
                    failures += DRAFT_SCAN_FAILURE
                    return@use null
                }
                if (draftScan.paths.any { it.startsWith(canonicalPath) }) {
                    AppLog.i(TAG, "保留剪辑草稿正在引用的录制：${dir.name}")
                    return@use null
                }
                if (!candidate.isInstantReplay) return@use safeDeleteDirectory(dir, prefix)
                SessionMarkerStore.withSessionMarkerLock(dir) {
                    if (SessionMarkerStore.hasManualUserMarkersFailClosed(dir)) {
                        AppLog.i(TAG, "保留受书签保护的即时回放：${dir.name}")
                        return@withSessionMarkerLock null
                    }
                    safeDeleteDirectory(dir, prefix)
                }
            }
            if (DRAFT_SCAN_FAILURE in failures) break
            if (deleted == null) continue
            if (deleted >= 0L) {
                count++
                bytes += deleted
            } else {
                AppLog.w(TAG, "删除没有完全成功：${candidate.path}")
                failures += candidate.path
            }
        }

        if (count > 0) {
            RecordingStorage.notifyChanged()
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
