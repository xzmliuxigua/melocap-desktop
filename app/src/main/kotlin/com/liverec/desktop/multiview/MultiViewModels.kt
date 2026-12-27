package com.liverec.desktop.multiview

import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.MultiViewScenePreset
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO

/**
 * 单个监控室格子的固定渲染预算（偶数宽高 + 限帧率），在清晰度与软解 CPU 之间取得高水准平衡。
 */
data class MultiViewRenderSpec(
    val width: Int,
    val height: Int,
    val fps: Int,
) {
    val frameBytes: Int get() = width * height * 4
}

enum class MultiViewTilePhase {
    EMPTY,
    OFFLINE,
    PAUSED,
    CONNECTING,
    PLAYING,
    AUDIO_ONLY,
    RECONNECTING,
    ERROR,
}

data class MultiViewLiveDanmaku(
    val id: Long,
    val user: String,
    val text: String,
    val colorRgb: Int,
    val isSuperChat: Boolean = false,
)

data class MultiViewTileSnapshot(
    val slotIndex: Int,
    val streamerId: String? = null,
    val phase: MultiViewTilePhase = MultiViewTilePhase.EMPTY,
    val statusMessage: String? = null,
    val audioEnabled: Boolean = false,
    val volume: Float = 1f,
    val scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    val paused: Boolean = false,
    val danmakuEnabled: Boolean = false,
    val recentDanmaku: List<MultiViewLiveDanmaku> = emptyList(),
    val qualityLabel: String? = null,
    val renderSpec: MultiViewRenderSpec = MultiViewRenderSpec(960, 540, 25),
    val reconnectAttempt: Int = 0,
)

data class MultiViewUiState(
    val layout: MultiViewLayout = MultiViewLayout.GRID_2X2,
    val qualityPreset: MultiViewQualityPreset = MultiViewQualityPreset.BALANCED,
    val scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    val autoFillLive: Boolean = false,
    val autoReplaceOffline: Boolean = false,
    val directorCutMode: Boolean = false,
    val soloMode: Boolean = true,
    val globalMuted: Boolean = false,
    val soloSlotIndex: Int = 0,
    val focusedSlotIndex: Int? = null,
    val poppedOut: Boolean = false,
    val popoutAlwaysOnTop: Boolean = false,
    val popoutWidthDp: Int = 1200,
    val popoutHeightDp: Int = 740,
    val scenes: List<MultiViewScenePreset> = emptyList(),
    val active: Boolean = false,
    val tiles: List<MultiViewTileSnapshot> = List(MultiViewLayout.GRID_2X2.slotCount) {
        MultiViewTileSnapshot(slotIndex = it)
    },
)

/**
 * 按当前布局、格位角色（主画面/聚焦/普通小格）与性能档位计算清晰的偶数宽高与帧率。
 */
fun computeTileRenderSpec(
    layout: MultiViewLayout,
    slotIndex: Int,
    qualityPreset: MultiViewQualityPreset,
    isFocused: Boolean = false,
): MultiViewRenderSpec {
    if (isFocused || layout == MultiViewLayout.SINGLE) {
        return when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(960, 540, 24)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(1280, 720, 30)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1600, 900, 30)
        }
    }
    if (slotIndex == 0 && layout.hasHeroSlot) {
        return when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(854, 480, 24)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(1280, 720, 30)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1280, 720, 30)
        }
    }
    val dense = layout.slotCount > 4
    return if (dense) {
        when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(480, 270, 18)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(640, 360, 24)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(854, 480, 25)
        }
    } else {
        when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(640, 360, 20)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(960, 540, 25)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1280, 720, 30)
        }
    }
}

/**
 * 为监控室挑选上游画质档位：
 * 均衡与高清档（及聚焦主画面）均优先拉原画/最高画质保证清晰锐利，仅省资源档向下选档省带宽。
 */
fun pickPreviewQualityCode(
    platform: PlatformId,
    isHeroOrFocused: Boolean,
    qualityPreset: MultiViewQualityPreset,
): Int {
    if (isHeroOrFocused || qualityPreset != MultiViewQualityPreset.ECO) return QUALITY_AUTO
    val options = Platforms.get(platform).qualityOptions.filter { it.code != QUALITY_AUTO }
    if (options.size < 2) return QUALITY_AUTO
    return options[(options.size / 2).coerceIn(0, options.lastIndex)].code
}

/**
 * 纯函数槽位填充：将当前在播但尚未上墙的主播依次填入空槽位，不覆盖已有绑定。
 */
internal fun fillEmptySlotsWithLive(
    currentSlots: List<String>,
    slotCount: Int,
    liveStreamerIds: List<String>,
): List<String> {
    val result = MutableList(slotCount.coerceAtLeast(1)) { idx ->
        currentSlots.getOrNull(idx).orEmpty().trim()
    }
    val assigned = result.filterTo(HashSet()) { it.isNotEmpty() }
    val candidates = liveStreamerIds.filter { it.isNotBlank() && it !in assigned }
    var cursor = 0
    for (i in result.indices) {
        if (result[i].isEmpty() && cursor < candidates.size) {
            result[i] = candidates[cursor++]
        }
    }
    return result
}

/**
 * 纯函数下播替换：将满足持续下播宽限期、未聚焦且未手动休眠的格位替换为其他未上墙的在播主播。
 */
internal fun replaceOfflineSlotsWithLive(
    currentSlots: List<String>,
    slotCount: Int,
    eligibleOfflineSlots: Set<Int>,
    liveStreamerIds: List<String>,
): List<String> {
    val result = MutableList(slotCount.coerceAtLeast(1)) { idx ->
        currentSlots.getOrNull(idx).orEmpty().trim()
    }
    if (eligibleOfflineSlots.isEmpty()) return result
    val assigned = result.filterTo(HashSet()) { it.isNotEmpty() }
    val candidates = liveStreamerIds.filter { it.isNotBlank() && it !in assigned }
    var cursor = 0
    for (i in result.indices) {
        if (i in eligibleOfflineSlots && cursor < candidates.size) {
            result[i] = candidates[cursor++]
        }
    }
    return result
}
