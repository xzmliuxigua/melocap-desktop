package com.liverec.desktop.ui.screens

import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.i18n.LibraryStrings
import kotlinx.coroutines.Job
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

internal data class SessionMediaStamp(
    val lastModifiedMillis: Long,
    val occupiedBytes: Long,
    val segmentCount: Int,
    val metaDurationMillis: Long,
    val hadFfmpeg: Boolean,
    val existingCoverPath: String? = null,
    val existingCoverLastModifiedMillis: Long = 0L,
    val hasDanmaku: Boolean = false,
)

internal data class SessionMedia(
    val thumbnail: File?,
    val durationMillis: Long,
    val thumbnailVersion: Long = 0L,
    val stamp: SessionMediaStamp? = null,
    val hasDanmaku: Boolean = false,
)

/** 进程级媒体列表快照缓存：切回录播库、作品页或剪辑列表时先秒开上次结果，再后台静默刷新。 */
internal object MediaScreenCache {
    val librarySessionsByRoot = ConcurrentHashMap<String, List<SessionSummary>>()
    val libraryRevisionByRoot = ConcurrentHashMap<String, Long>()
    val libraryMediaCacheByRoot = ConcurrentHashMap<String, ConcurrentHashMap<String, SessionMedia>>()
    val exportItemsByRoot = ConcurrentHashMap<String, List<ExportLibrary.Item>>()
    val editingProjectsByRoot = ConcurrentHashMap<String, List<ClipProjectEntry>>()
    val editingRevisionByRoot = ConcurrentHashMap<String, Long>()
    val editingPreviewPathsByKey = ConcurrentHashMap<String, String>()
    private val canonicalRootKeys = ConcurrentHashMap<String, String>()
    private val libraryCacheLock = Any()
    private val editingCacheLock = Any()
    private val pendingProjectSaves = ConcurrentHashMap<String, MutableSet<Job>>()

    /** 原子写入剪辑草稿列表快照与版本号，防止旧扫描回写覆盖新草稿。 */
    fun putEditingProjects(
        rootKey: String,
        projects: List<ClipProjectEntry>,
        revision: Long,
        onlyIfAbsent: Boolean = false,
    ): Boolean = synchronized(editingCacheLock) {
        val hasExisting = editingProjectsByRoot.containsKey(rootKey)
        if (onlyIfAbsent && hasExisting) return false
        if (hasExisting) {
            val existingRev = editingRevisionByRoot[rootKey]
            if (existingRev != null && revision < existingRev) return false
        }
        editingProjectsByRoot[rootKey] = projects
        editingRevisionByRoot[rootKey] = revision
        true
    }

    /** 原子校验剪辑草稿缓存是否仍匹配最新版本号且无挂起保存任务。 */
    fun isEditingCacheFresh(rootKey: String, expectedRevision: Long): Boolean =
        synchronized(editingCacheLock) {
            val hasPending = pendingProjectSaves[rootKey]?.let { synchronized(it) { it.isNotEmpty() } } == true
            !hasPending && editingProjectsByRoot.containsKey(rootKey) && editingRevisionByRoot[rootKey] == expectedRevision
        }

    /** 原子写入录播列表快照与目录代次，按单调版本号防并发旧扫描回写覆盖新数据。 */
    fun putLibrarySessions(
        rootPath: String,
        sessions: List<SessionSummary>,
        revision: Long,
        onlyIfAbsent: Boolean = false,
    ): Boolean = synchronized(libraryCacheLock) {
        val hasExisting = librarySessionsByRoot.containsKey(rootPath)
        if (onlyIfAbsent && hasExisting) return false
        if (hasExisting) {
            val existingRev = libraryRevisionByRoot[rootPath]
            if (existingRev != null && revision < existingRev) return false
        }
        librarySessionsByRoot[rootPath] = sessions
        libraryRevisionByRoot[rootPath] = revision
        true
    }

    /** 原子校验录播列表缓存是否仍匹配最新目录版本号。 */
    fun isLibraryCacheFresh(rootPath: String, expectedRevision: Long): Boolean =
        synchronized(libraryCacheLock) {
            librarySessionsByRoot.containsKey(rootPath) && libraryRevisionByRoot[rootPath] == expectedRevision
        }

    fun libraryMediaCacheFor(rootPath: String): ConcurrentHashMap<String, SessionMedia> {
        // 切换录制根目录时清理旧根目录媒体缓存，避免跨目录残留
        libraryMediaCacheByRoot.keys.forEach { existing ->
            if (existing != rootPath) libraryMediaCacheByRoot.remove(existing)
        }
        return libraryMediaCacheByRoot.computeIfAbsent(rootPath) { ConcurrentHashMap() }
    }

    fun rootKeyFor(dir: File): String {
        val abs = dir.absoluteFile.path
        return canonicalRootKeys.computeIfAbsent(abs) {
            runCatching { dir.canonicalFile.path }.getOrElse { abs }
        }
    }

    /** 按首条可用片段的内容指纹建键，避免仅重命名或更新时间戳导致退回/重刷时封面重闪。 */
    fun editingPreviewKey(rootKey: String, entry: ClipProjectEntry): String {
        val seg = entry.project.segments.firstOrNull { !it.disabled } ?: entry.project.segments.firstOrNull()
        val fp = when (seg) {
            null -> "empty"
            is ClipSegment.Video -> "v:${seg.source.kind.name}:${seg.source.ref}:${seg.inMillis}"
            is ClipSegment.Still -> "s:${seg.source.ref}"
        }
        return "$rootKey|${entry.id}|$fp"
    }

    fun upsertEditingProjectEntry(rootKey: String, entry: ClipProjectEntry) {
        synchronized(editingCacheLock) {
            editingProjectsByRoot.compute(rootKey) { _, existing ->
                val currentList = existing.orEmpty()
                val prev = currentList.firstOrNull { it.id == entry.id }
                if (prev != null && entry.updatedAtMillis < prev.updatedAtMillis) {
                    return@compute currentList
                }
                val updated = listOf(entry) + currentList.filterNot { it.id == entry.id }
                updated.sortedByDescending { it.updatedAtMillis }
            }
        }
    }

    fun registerPendingProjectSave(rootKey: String, job: Job) {
        val set = pendingProjectSaves.computeIfAbsent(rootKey) {
            Collections.synchronizedSet(mutableSetOf())
        }
        set += job
        job.invokeOnCompletion { set.remove(job) }
    }

    suspend fun awaitPendingProjectSaves(rootKey: String) {
        val set = pendingProjectSaves[rootKey] ?: return
        val snapshot = synchronized(set) { set.toList() }
        for (job in snapshot) {
            job.join()
        }
    }

    suspend fun awaitAllPendingProjectSaves(timeoutMillis: Long = 2_000L) {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
            val allJobs = pendingProjectSaves.values.flatMap { set ->
                synchronized(set) { set.toList() }
            }
            for (job in allJobs) {
                job.join()
            }
        }
    }
}

enum class MediaViewMode { Grid, List }
enum class MediaLoadState { Loading, Ready, Empty, NoMatch, Error }

fun mediaLoadState(loaded: Boolean, error: Throwable?, itemCount: Int, query: String): MediaLoadState = when {
    error != null -> MediaLoadState.Error
    !loaded -> MediaLoadState.Loading
    itemCount == 0 && query.isNotBlank() -> MediaLoadState.NoMatch
    itemCount == 0 -> MediaLoadState.Empty
    else -> MediaLoadState.Ready
}

fun toggleMediaView(current: MediaViewMode): MediaViewMode =
    if (current == MediaViewMode.Grid) MediaViewMode.List else MediaViewMode.Grid

/** A stored room selection may outlive a filter, but hidden media must not be displayed. */
internal fun resolveVisibleMediaRoom(openRoomKey: String?, visibleGroups: List<com.liverec.desktop.ui.RoomGroup>): com.liverec.desktop.ui.RoomGroup? =
    openRoomKey?.let { key -> visibleGroups.firstOrNull { it.key == key } }

/** Read-only preflight on an IO dispatcher: storage scanners may silently return empty on list failure. */
internal fun requireReadableMediaDirectory(root: File, strings: LibraryStrings? = null) {
    var existing = root.absoluteFile
    while (!existing.exists()) {
        existing = existing.parentFile
            ?: throw IOException(strings?.dirLocateError ?: "无法定位媒体目录，请检查路径与访问权限")
    }
    if (!existing.isDirectory) {
        throw IOException(strings?.dirNotFolderError?.invoke(existing.absolutePath) ?: "媒体路径不是文件夹：${existing.absolutePath}")
    }
    if (!existing.canRead() || existing.listFiles() == null) {
        throw IOException(strings?.dirUnreadableError?.invoke(existing.absolutePath) ?: "无法读取媒体目录，请检查访问权限：${existing.absolutePath}")
    }
}
