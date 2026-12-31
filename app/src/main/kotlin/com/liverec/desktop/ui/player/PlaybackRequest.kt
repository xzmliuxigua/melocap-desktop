package com.liverec.desktop.ui.player

import com.liverec.desktop.player.PlaybackMarkerTarget
import com.liverec.desktop.ui.guide.GuideDemoPlayerSession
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
    /** 从普通媒体时间轴的哪一毫秒开始播，通常是续播记录。 */
    val startAtMillis: Long = 0L,
    /** 是否以「切片提取/剪辑挑段」模式打开播放器。 */
    val isClipping: Boolean = false,
    /** 标签使用原录制时间，不能和 [startAtMillis] 的媒体时间混用。 */
    val initialMarker: PlaybackMarkerTarget? = null,
    /** 可选的初始高光区间，由播放器注入切片状态。 */
    val initialClipStartMs: Long? = null,
    val initialClipEndMs: Long? = null,
    /** 源视频已经烧录叠层，避免预览或导出时重复叠加。 */
    val sourceAlreadyBurned: Boolean = false,
    /** 是否允许在播放器及快速切片弹窗中展示字幕识别/导入与样式调节入口；导出作品成片设为 false。 */
    val allowSubtitleTools: Boolean = true,
    /** 非空时启用纯内存示例播放演示（零磁盘/配置副作用，不依赖 FFmpeg）。 */
    val demoSession: GuideDemoPlayerSession? = null,
) {
    fun atPosition(positionMillis: Long): PlaybackRequest =
        copy(startAtMillis = positionMillis.coerceAtLeast(0L), initialMarker = null)
}
