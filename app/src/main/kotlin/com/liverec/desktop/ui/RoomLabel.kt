package com.liverec.desktop.ui

import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.i18n.LibraryStrings

/**
 * 一个房间的两行文案。
 *
 * [main] **一定非空**（最差也是房间号）；[sub] 至少含平台名。
 *
 * 逐字移植自移动端 `data/RoomLabels.kt`，去掉了 Android 依赖。
 */
data class RoomLabels(val main: String, val sub: String)

/**
 * 直播标题只在尚未出现在房间副标题时单独展示。
 *
 * 监控卡片的副标题已经包含目录返回的房间标题；直播标题通常就是同一段文字，
 * 再渲染一次会让每张卡片凭空增高并产生重复信息。
 */
fun visibleLiveTitle(liveTitle: String?, labels: RoomLabels): String? {
    val title = liveTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return title.takeUnless { labels.sub.contains(it) || labels.main == it }
}

/**
 * 主行四级回退：**备注名 > 主播名 > 房间标题 > 房间号**。
 *
 * 备注名排第一的理由：它是**用户亲手打的字**，后面三个都是从接口拿的。
 * 让自动取回来的主播名盖掉它，等于把用户唯一的表达途径删掉。
 *
 * 副行：`B站 · 鸡爪虎 · 房间 21452505`，三段各自可能缺席；
 * 房间标题和主行相同就不重复显示（快手常态）。
 */
fun roomLabels(
    platformName: String,
    displayName: String?,
    anchorName: String?,
    roomTitle: String?,
    roomId: String,
    roomWord: String = "房间",
): RoomLabels {
    val main = displayName?.takeIf { it.isNotBlank() }
        ?: anchorName?.takeIf { it.isNotBlank() }
        ?: roomTitle?.takeIf { it.isNotBlank() }
        ?: roomId

    val sub = buildString {
        append(platformName)
        roomTitle?.takeIf { it.isNotBlank() && it != main }?.let { append(" · ").append(it) }
        roomId.takeIf { it.isNotBlank() }?.let { append(" · ").append(roomWord).append(' ').append(it) }
    }
    return RoomLabels(main, sub)
}

/**
 * 一条历史录制的两行文案。
 *
 * 主播名和房间名一样有**两个来源，按可信度排序**：
 * 1. `session.json` 里落盘的 —— 录制那一刻平台亲口给的，最准；
 * 2. [RoomDirectory] —— 从别的场次、或从监控轮询那里补来的。
 *
 * 第 2 条是「名字而不是房间号」这件事对**老录制**也生效的关键：那些场次录的时候
 * `roomTitle` / `anchorName` 都是 null，光靠第 1 条它们会永远显示房间号。
 */
fun roomLabelsOf(summary: SessionSummary, directory: Map<String, RoomDirectory.Entry>): RoomLabels {
    val entry = PlatformId.fromKey(summary.platformKey)
        ?.let { directory[RoomDirectory.keyOf(it, summary.roomId)] }
    return roomLabels(
        platformName = PlatformId.fromKey(summary.platformKey)?.displayName ?: summary.platformKey,
        displayName = summary.meta?.displayName,
        anchorName = summary.meta?.anchorName ?: entry?.anchorName,
        roomTitle = summary.meta?.roomTitle ?: entry?.title,
        roomId = summary.roomId,
    )
}

fun roomLabelsOf(
    summary: SessionSummary,
    directory: Map<String, RoomDirectory.Entry>,
    strings: LibraryStrings,
): RoomLabels {
    val platform = PlatformId.fromKey(summary.platformKey)
    val entry = platform?.let { directory[RoomDirectory.keyOf(it, summary.roomId)] }
    val platformName = platform?.let { strings.platformNames[it] ?: it.displayName } ?: summary.platformKey
    return roomLabels(
        platformName = platformName,
        displayName = summary.meta?.displayName,
        anchorName = summary.meta?.anchorName ?: entry?.anchorName,
        roomTitle = summary.meta?.roomTitle ?: entry?.title,
        roomId = summary.roomId,
        roomWord = strings.roomWord,
    )
}

/**
 * 一条监控项的两行文案。
 *
 * 它没有 `session.json` 可查，所以两个名字**只**来自目录 ——
 * 而目录正是靠轮询顺带补齐的。
 */
fun roomLabelsOf(
    platformKey: String,
    roomId: String,
    displayName: String?,
    directory: Map<String, RoomDirectory.Entry>,
): RoomLabels {
    val platform = PlatformId.fromKey(platformKey)
    val entry = platform?.let { directory[RoomDirectory.keyOf(it, roomId)] }
    return roomLabels(
        platformName = platform?.displayName ?: platformKey,
        displayName = displayName,
        anchorName = entry?.anchorName,
        roomTitle = entry?.title,
        roomId = roomId,
    )
}

fun roomLabelsOf(
    platformKey: String,
    roomId: String,
    displayName: String?,
    directory: Map<String, RoomDirectory.Entry>,
    strings: LibraryStrings,
): RoomLabels {
    val platform = PlatformId.fromKey(platformKey)
    val entry = platform?.let { directory[RoomDirectory.keyOf(it, roomId)] }
    val platformName = platform?.let { strings.platformNames[it] ?: it.displayName } ?: platformKey
    return roomLabels(
        platformName = platformName,
        displayName = displayName,
        anchorName = entry?.anchorName,
        roomTitle = entry?.title,
        roomId = roomId,
        roomWord = strings.roomWord,
    )
}
