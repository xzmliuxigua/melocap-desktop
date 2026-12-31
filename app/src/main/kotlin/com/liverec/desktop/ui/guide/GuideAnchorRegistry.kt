package com.liverec.desktop.ui.guide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.liverec.desktop.ui.components.LocalTabActive
import kotlin.math.abs

data class GuideScrollRequest(
    val anchorId: GuideAnchorId,
    val nonce: Int,
)

/**
 * 轻量跨页面引导锚点注册中心：
 * - 非引导状态下更新坐标绝不递增 Snapshot 状态（零重组、零绘制开销）；
 * - 引导激活时仅在坐标变化超过 1.5px 时通知遮罩刷新，避免浮点数微抖循环；
 * - 配合 [LocalTabActive] 自动剔除隐藏保活页签的旧坐标。
 */
@Stable
class GuideAnchorRegistry {
    private class AnchorEntry(
        val owner: Any,
        val rect: Rect,
    )

    private val lock = Any()
    private val boundsByAnchor = HashMap<GuideAnchorId, AnchorEntry>()
    private var nextScrollNonce = 0

    var activeTourRunning by mutableStateOf(false)
    var boundsRevision by mutableIntStateOf(0)
        private set
    var scrollRequest by mutableStateOf<GuideScrollRequest?>(null)
        private set

    fun updateBounds(id: GuideAnchorId, rect: Rect, owner: Any = id) {
        val shouldNotify = synchronized(lock) {
            val previous = boundsByAnchor[id]
            if (previous != null && previous.owner === owner && rectsNearlyEqual(previous.rect, rect)) {
                return@synchronized false
            }
            val changed = previous == null || !rectsNearlyEqual(previous.rect, rect)
            boundsByAnchor[id] = AnchorEntry(owner = owner, rect = rect)
            changed && activeTourRunning
        }
        if (shouldNotify) {
            boundsRevision++
        }
    }

    fun removeBounds(id: GuideAnchorId, owner: Any = id) {
        val shouldNotify = synchronized(lock) {
            val existing = boundsByAnchor[id] ?: return@synchronized false
            if (existing.owner !== owner) return@synchronized false
            boundsByAnchor.remove(id)
            activeTourRunning
        }
        if (shouldNotify) {
            boundsRevision++
        }
    }

    fun getBounds(id: GuideAnchorId): Rect? {
        // 读取 boundsRevision 建立 Compose 观察依赖
        boundsRevision
        return currentBounds(id)
    }

    fun currentBounds(id: GuideAnchorId): Rect? = synchronized(lock) { boundsByAnchor[id]?.rect }

    fun requestScrollTo(anchorId: GuideAnchorId) {
        val nonce = synchronized(lock) { ++nextScrollNonce }
        scrollRequest = GuideScrollRequest(anchorId = anchorId, nonce = nonce)
    }

    fun clearScrollRequest(nonce: Int) {
        if (scrollRequest?.nonce == nonce) {
            scrollRequest = null
        }
    }

    private fun rectsNearlyEqual(a: Rect, b: Rect): Boolean =
        abs(a.left - b.left) <= 1.5f &&
            abs(a.top - b.top) <= 1.5f &&
            abs(a.right - b.right) <= 1.5f &&
            abs(a.bottom - b.bottom) <= 1.5f
}

val LocalGuideAnchorRegistry = staticCompositionLocalOf<GuideAnchorRegistry?> { null }

@Composable
fun Modifier.guideAnchor(id: GuideAnchorId): Modifier {
    val registry = LocalGuideAnchorRegistry.current ?: return this
    val tabActive = LocalTabActive.current
    val owner = remember(id) { Any() }
    DisposableEffect(registry, id, tabActive, owner) {
        if (!tabActive) {
            registry.removeBounds(id, owner)
        }
        onDispose {
            registry.removeBounds(id, owner)
        }
    }
    return this.onGloballyPositioned { coords ->
        if (tabActive && coords.isAttached) {
            val rect = coords.boundsInRoot()
            if (rect.width > 1f && rect.height > 1f) {
                registry.updateBounds(id, rect, owner)
            }
        }
    }
}
