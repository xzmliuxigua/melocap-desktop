package com.liverec.desktop.ui.player

import java.io.File

/**
 * 一次「请求播放」的完整描述。
 *
 * 媒体库只负责凑齐这些东西，真正的播放发生在窗口级的 [PlayerScreen] 里。
 * 之所以不在媒体库内部直接渲染播放器：播放要盖住整个窗口（包括左侧导航栏），
 * 而且要能切真全屏，这些都只有窗口那一层做得到。
 */
data class PlaybackRequest(
    /** 按播放顺序排好的文件列表。多分段录制就是多个 flv。 */
    val files: List<File>,
    /** 会话目录，用来读弹幕、写续播进度。null 表示不是录制产物。 */
    val sessionDir: File?,
    val title: String,
    val subtitle: String? = null,
    /** 从哪一毫秒开始播。通常来自 [com.liverec.desktop.data.PlaybackHistoryStore]。 */
    val startAtMillis: Long = 0L,
    /** 是否以「切片提取/剪辑挑段」模式打开播放器。 */
    val isClipping: Boolean = false,
)
