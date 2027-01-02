package com.liverec.desktop.multiview

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewPrefs
import com.liverec.desktop.data.MultiViewQualityPreset
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.data.MultiViewScenePreset
import com.liverec.desktop.data.MultiViewTileVisualTransform
import com.liverec.desktop.data.MultiViewWindowRect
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
    val nv12FrameBytes: Int get() = (width * height * 3) / 2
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

data class MultiViewLiveDanmakuEvent(
    val seqId: Long,
    val item: DanmakuItem,
)

/** 监控室实时弹幕专用单调时钟（毫秒），避免重连或房间开播时间戳跳变影响滚动与聊天流窗口。 */
object MultiViewDanmakuClock {
    private val epochNanos: Long = System.nanoTime()

    @Volatile
    internal var nowMillisProviderForTest: (() -> Long)? = null

    fun nowMillis(): Long =
        nowMillisProviderForTest?.invoke() ?: ((System.nanoTime() - epochNanos) / 1_000_000L)
}

/**
 * 单格流健康遥测快照（独立叶子级 State 订阅，1Hz 刷新零全树重组）。
 */
data class MultiViewStreamHealth(
    val engine: String = "libmpv",
    val cacheDurationSec: Float = 0f,
    val fps: Float = 0f,
    val bitrateKbps: Int = 0,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val hwdec: String = "",
    val speed: Float = 1f,
    val catchUpActive: Boolean = false,
)

/** 全墙聚合弹幕侧栏条目（复用各格已有 LiveDanmakuHub 订阅，零额外连接）。 */
data class MultiViewWallChatMessage(
    val seqId: Long,
    val slotIndex: Int,
    val streamerId: String,
    val streamerName: String,
    val platform: PlatformId,
    val user: String,
    val text: String,
    val isSuperChat: Boolean = false,
    val matchedKeyword: String? = null,
    val timestampMillis: Long = System.currentTimeMillis(),
)

/** 清空全部格位前的恢复快照，支持 4 秒内一键撤销防手滑。 */
data class MultiViewClearSnapshot(
    val slotStreamerIds: List<String>,
    val soloSlotIndex: Int,
    val selectedSlotIndex: Int,
    val focusedSlotIndex: Int?,
    val multiListenSlots: Set<Int>,
    val danmakuEnabledSlots: Set<Int>,
    val pausedSlots: Set<Int>,
)

data class MultiViewTileSnapshot(
    val slotIndex: Int,
    val streamerId: String? = null,
    val phase: MultiViewTilePhase = MultiViewTilePhase.EMPTY,
    val statusMessage: String? = null,
    val audioEnabled: Boolean = false,
    val volume: Float = 1f,
    val scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    val visualTransform: MultiViewTileVisualTransform = MultiViewTileVisualTransform(),
    val paused: Boolean = false,
    val danmakuEnabled: Boolean = false,
    val danmakuDisplayModeOverride: DanmakuDisplayMode? = null,
    val recentDanmaku: List<MultiViewLiveDanmaku> = emptyList(),
    val qualityLabel: String? = null,
    val qualityPresetOverride: MultiViewQualityPreset? = null,
    val effectiveQualityPreset: MultiViewQualityPreset = MultiViewQualityPreset.BALANCED,
    val streamQualityOverride: Int? = null,
    val candidateLineCount: Int = 1,
    val activeLineIndex: Int = 0,
    val isLocalRelay: Boolean = false,
    val danmakuSurgeRatio: Float = 0f,
    val danmakuSurgeActive: Boolean = false,
    val renderSpec: MultiViewRenderSpec = MultiViewRenderSpec(960, 540, 30),
    val reconnectAttempt: Int = 0,
)

enum class MultiViewAssignAction {
    /** 已在当前监控墙上：直接切换发声/聚焦到该格。 */
    SWITCHED_EXISTING,
    /** 已在当前监控墙副格上且开启切台：零重加载切至第 1 格主画面并切声。 */
    PROMOTED_EXISTING,
    /** 尚未上墙且有空位：填入首个空位并切声观看。 */
    FILLED_EMPTY,
    /** 尚未上墙且当前布局格位已满：直接替换当前正在观看/发声的格位并切声。 */
    REPLACED_CURRENT,
}

data class MultiViewAssignResult(
    val slotIndex: Int,
    val action: MultiViewAssignAction,
)

data class MultiViewUiState(
    val layout: MultiViewLayout = MultiViewLayout.GRID_2X2,
    val qualityPreset: MultiViewQualityPreset = MultiViewQualityPreset.BALANCED,
    val scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    val autoFillLive: Boolean = false,
    val autoReplaceOffline: Boolean = false,
    val directorCutMode: Boolean = true,
    val autoFocusOnSurge: Boolean = false,
    val autoPeakMarkOnSurge: Boolean = false,
    val autoCatchUpLatency: Boolean = false,
    val showStreamHealthHud: Boolean = false,
    val audioNormalizeEnabled: Boolean = false,
    val multiListenDuckingEnabled: Boolean = false,
    val multiListenDuckRatio: Float = 0.25f,
    val soloMode: Boolean = true,
    val globalMuted: Boolean = false,
    val soloSlotIndex: Int = 0,
    val selectedSlotIndex: Int = 0,
    val focusedSlotIndex: Int? = null,
    val danmakuDisplayModeOverride: DanmakuDisplayMode? = null,
    val danmakuStyleOverride: DanmakuStyleConfig? = null,
    val danmakuFilterOverride: DanmakuFilterConfig? = null,
    val alertKeywords: List<String> = emptyList(),
    val gridSplitRatios: Map<String, Float> = emptyMap(),
    val freeformRects: Map<Int, MultiViewWindowRect> = emptyMap(),
    val poppedOut: Boolean = false,
    val popoutAlwaysOnTop: Boolean = false,
    val popoutWidthDp: Int = 1200,
    val popoutHeightDp: Int = 740,
    val popoutX: Int? = null,
    val popoutY: Int? = null,
    val pipMode: Boolean = false,
    val pipClickThrough: Boolean = false,
    val pipWidthDp: Int = 440,
    val pipHeightDp: Int = 260,
    val pipX: Int? = null,
    val pipY: Int? = null,
    val pipOpacity: Float = 0.94f,
    val hotkeysEnabled: Boolean = false,
    val hotkeyMute: String = MultiViewPrefs.DEFAULT_HOTKEY_MUTE,
    val hotkeyNextAudio: String = MultiViewPrefs.DEFAULT_HOTKEY_NEXT_AUDIO,
    val hotkeyMarker: String = MultiViewPrefs.DEFAULT_HOTKEY_MARKER,
    val hotkeySnapshot: String = MultiViewPrefs.DEFAULT_HOTKEY_SNAPSHOT,
    val hotkeyClickThrough: String = MultiViewPrefs.DEFAULT_HOTKEY_CLICK_THROUGH,
    val scenes: List<MultiViewScenePreset> = emptyList(),
    val active: Boolean = false,
    val tiles: List<MultiViewTileSnapshot> = List(MultiViewLayout.GRID_2X2.slotCount) {
        MultiViewTileSnapshot(slotIndex = it)
    },
)

/**
 * 按当前布局、格位角色（主画面/聚焦/自由窗口面积占比/普通小格）与性能档位计算偶数宽高与 60/180Hz 整约数帧率（15/20/30/60fps），
 * 彻底消除 60fps 游戏直播强压 25/24/18fps 造成的 3:2 抽帧顿挫。
 */
fun computeTileRenderSpec(
    layout: MultiViewLayout,
    slotIndex: Int,
    qualityPreset: MultiViewQualityPreset,
    isFocused: Boolean = false,
    freeformAreaFraction: Float? = null,
): MultiViewRenderSpec {
    if (isFocused || layout == MultiViewLayout.SINGLE) {
        return when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(960, 540, 30)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(1280, 720, 60)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1600, 900, 60)
        }
    }
    if (layout == MultiViewLayout.FREEFORM) {
        val area = freeformAreaFraction ?: 0.25f
        return when {
            area >= 0.42f -> when (qualityPreset) {
                MultiViewQualityPreset.ECO -> MultiViewRenderSpec(854, 480, 30)
                MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(1280, 720, 60)
                MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1600, 900, 60)
            }
            area >= 0.18f -> when (qualityPreset) {
                MultiViewQualityPreset.ECO -> MultiViewRenderSpec(640, 360, 20)
                MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(960, 540, 30)
                MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1280, 720, 60)
            }
            else -> when (qualityPreset) {
                MultiViewQualityPreset.ECO -> MultiViewRenderSpec(480, 270, 15)
                MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(640, 360, 30)
                MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(854, 480, 30)
            }
        }
    }
    if (layout == MultiViewLayout.STRIP_1X3 || layout == MultiViewLayout.STRIP_1X4) {
        return when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(540, 960, 20)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(720, 1280, 30)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(720, 1280, 60)
        }
    }
    if (slotIndex == 0 && layout.hasHeroSlot) {
        return when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(854, 480, 30)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(1280, 720, 60)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1280, 720, 60)
        }
    }
    val dense = layout.slotCount > 4
    return if (dense) {
        when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(480, 270, 15)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(640, 360, 30)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(854, 480, 30)
        }
    } else {
        when (qualityPreset) {
            MultiViewQualityPreset.ECO -> MultiViewRenderSpec(640, 360, 20)
            MultiViewQualityPreset.BALANCED -> MultiViewRenderSpec(960, 540, 30)
            MultiViewQualityPreset.HIGH -> MultiViewRenderSpec(1280, 720, 60)
        }
    }
}

/**
 * 为监控室挑选上游画质档位：
 * - 若单格显式指定了上游平台清晰度（`streamQualityOverride`），直接按用户指定清晰度拉流；
 * - 高清档、单画面、单格聚焦及 1+2/1+5 主画面（PGM）保持原画/最高画质；
 * - 均衡档小副格优先向中档清晰度降档（避免小格硬拉 2K60 20Mbps 原画浪费带宽与解码算力）；
 * - 省资源档全格进一步选低码档位。
 */
fun pickPreviewQualityCode(
    platform: PlatformId,
    isHeroOrFocused: Boolean,
    qualityPreset: MultiViewQualityPreset,
    streamQualityOverride: Int? = null,
): Int {
    if (streamQualityOverride != null && streamQualityOverride != QUALITY_AUTO) {
        return streamQualityOverride
    }
    if (qualityPreset == MultiViewQualityPreset.HIGH) return QUALITY_AUTO
    if (isHeroOrFocused && qualityPreset == MultiViewQualityPreset.BALANCED) return QUALITY_AUTO
    val options = Platforms.get(platform).qualityOptions.filter { it.code != QUALITY_AUTO }
    if (options.size < 2) return QUALITY_AUTO
    val targetIdx = if (qualityPreset == MultiViewQualityPreset.ECO) {
        (options.size * 3 / 4).coerceIn(1, options.lastIndex)
    } else {
        (options.size * 2 / 3).coerceIn(1, options.lastIndex)
    }
    return options[targetIdx].code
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
