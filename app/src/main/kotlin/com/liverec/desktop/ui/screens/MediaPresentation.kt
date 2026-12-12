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

/** 进程级媒体列表快照缓存：切回录播库、作品页或剪辑列表时先秒开上次结果，再后台静默刷新。 */
internal object MediaScreenCache {
    val librarySessionsByRoot = ConcurrentHashMap<String, List<SessionSummary>>()
    val exportItemsByRoot = ConcurrentHashMap<String, List<ExportLibrary.Item>>()
    val editingProjectsByRoot = ConcurrentHashMap<String, List<ClipProjectEntry>>()
    val editingPreviewPathsByKey = ConcurrentHashMap<String, String>()
    private val pendingProjectSaves = ConcurrentHashMap<String, MutableSet<Job>>()

    fun rootKeyFor(dir: File): String =
        runCatching { dir.canonicalFile.path }.getOrElse { dir.absoluteFile.path }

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
