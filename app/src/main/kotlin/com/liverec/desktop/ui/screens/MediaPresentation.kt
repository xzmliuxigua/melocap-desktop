package com.liverec.desktop.ui.screens

import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.recorder.SessionSummary
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** 进程级媒体列表快照缓存：切回录播库或作品页时先秒开上次结果，再后台静默刷新。 */
internal object MediaScreenCache {
    val librarySessionsByRoot = ConcurrentHashMap<String, List<SessionSummary>>()
    val exportItemsByRoot = ConcurrentHashMap<String, List<ExportLibrary.Item>>()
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
internal fun requireReadableMediaDirectory(root: File) {
    var existing = root.absoluteFile
    while (!existing.exists()) {
        existing = existing.parentFile ?: throw IOException("无法定位媒体目录，请检查路径与访问权限")
    }
    if (!existing.isDirectory) throw IOException("媒体路径不是文件夹：${existing.absolutePath}")
    if (!existing.canRead() || existing.listFiles() == null) {
        throw IOException("无法读取媒体目录，请检查访问权限：${existing.absolutePath}")
    }
}
