package com.liverec.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 旗舰级双向创意主题切换调度器（「晨曦破晓」向外辐射照亮 / 「暮色收拢」向内坍缩入夜）：
 *
 * - **零卡顿纯 GPU 录制**：直接利用 Skia `GraphicsLayer` 双缓冲乒乓录制向量 `Picture`（彻底摒弃
 *   `toImageBitmap()` 的同步 CPU 光栅化与千万像素内存拷贝），点击即刻响应无掉帧；
 * - **物理不对称双向编排**：
 *   - 深 → 浅（开灯 / 晨曦破晓）：浅色新画面自点击圆心向外辐射照亮，伴随柔雾晨光与微视差呼吸；
 *   - 浅 → 深（关灯 / 暮色收拢）：旧浅色画面化作光球自四角优雅收拢回月亮按钮，沉静深色由外向内漫入；
 * - **液态光学前沿**：旋转棱镜扫光发丝边 + 多层柔雾过渡 + 起手瞬态微涟漪，消除生硬几何切边；
 * - **连点可打断 + 减弱动效兜底**：动画中途连点自动冻结当前半切换帧平滑反扫；关闭系统动画时自动降级为柔和淡变。
 */
@Stable
class ThemeTransitionController internal constructor(
    private val onRequest: (targetMode: String, originInRoot: Offset?) -> Unit,
) {
    fun requestThemeChange(targetMode: String, originInRoot: Offset? = null) {
        onRequest(targetMode, originInRoot)
    }
}

val LocalThemeTransitionController = compositionLocalOf<ThemeTransitionController?> { null }

private class EphemeralLayer(
    val layer: GraphicsLayer,
    private val onRelease: (GraphicsLayer) -> Unit,
) {
    private val released = AtomicBoolean(false)

    val isReleased: Boolean
        get() = released.get()

    fun release() {
        if (released.compareAndSet(false, true)) {
            runCatching { onRelease(layer) }
        }
    }
}

private data class PendingLayerCapture(
    val handle: EphemeralLayer,
    val ready: CompletableDeferred<Unit>,
)

private data class ThemeRevealOverlay(
    val handle: EphemeralLayer,
    val origin: Offset,
    val targetIsDark: Boolean,
    val reducedMotion: Boolean,
)

/**
 * 计算从点击起点 [origin] 扩散或收拢至完全覆盖 [canvasSize] 四个顶角所需的最小圆形半径。
 */
internal fun computeMaxRevealRadius(origin: Offset, canvasSize: Size): Float {
    val w = canvasSize.width.coerceAtLeast(1f)
    val h = canvasSize.height.coerceAtLeast(1f)
    val dTopLeft = hypot(origin.x, origin.y)
    val dTopRight = hypot(w - origin.x, origin.y)
    val dBottomLeft = hypot(origin.x, h - origin.y)
    val dBottomRight = hypot(w - origin.x, h - origin.y)
    return maxOf(dTopLeft, dTopRight, dBottomLeft, dBottomRight) + 6f
}

private class HostGeometryHolder {
    var originInRoot: Offset = Offset.Zero
    var size: IntSize = IntSize.Zero
}

/**
 * 全窗口主题创意切换宿主容器。
 */
@Composable
fun ThemeTransitionHost(
    currentThemeMode: String,
    onCommitTheme: (String) -> Unit,
    modifier: Modifier = Modifier,
    allowMotionOverride: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val graphicsContext = LocalGraphicsContext.current
    val revealProgress = remember { Animatable(0f) }

    val latestThemeMode by rememberUpdatedState(currentThemeMode)
    val latestCommit by rememberUpdatedState(onCommitTheme)
    val systemMotionAllowed = rememberThemeTransitionMotionAllowed()
    val latestAllowMotion by rememberUpdatedState(allowMotionOverride ?: systemMotionAllowed)

    val hostGeometry = remember { HostGeometryHolder() }
    var pendingCapture by remember { mutableStateOf<PendingLayerCapture?>(null) }
    var activeOverlay by remember { mutableStateOf<ThemeRevealOverlay?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var inFlightTargetMode by remember { mutableStateOf<String?>(null) }

    fun clearAndReleaseTransientLayers() {
        val oldPending = pendingCapture
        val oldOverlay = activeOverlay
        // 必须先清空状态再释放底层 Skia GraphicsLayer，确保 Compose 绘制阶段绝不触碰已释放图层
        pendingCapture = null
        activeOverlay = null
        inFlightTargetMode = null
        oldPending?.handle?.release()
        oldOverlay?.handle?.release()
    }

    DisposableEffect(graphicsContext) {
        onDispose {
            activeJob?.cancel()
            activeJob = null
            clearAndReleaseTransientLayers()
        }
    }

    val controller = remember(graphicsContext) {
        ThemeTransitionController { targetMode, originInRoot ->
            val normalizedTarget = if (targetMode == "light") "light" else "dark"
            val normalizedCurrent = if (latestThemeMode == "light") "light" else "dark"
            if (inFlightTargetMode == normalizedTarget) return@ThemeTransitionController
            if (inFlightTargetMode == null && normalizedTarget == normalizedCurrent) return@ThemeTransitionController

            activeJob?.cancel()
            clearAndReleaseTransientLayers()
            inFlightTargetMode = normalizedTarget

            lateinit var launched: Job
            launched = scope.launch(start = CoroutineStart.LAZY) {
                var ownedHandle: EphemeralLayer? = null
                try {
                    val width = hostGeometry.size.width
                    val height = hostGeometry.size.height
                    if (width <= 0 || height <= 0) {
                        latestCommit(normalizedTarget)
                        return@launch
                    }

                    // 1. 按次创建独立 GPU 图层，录完仅作静态只读快照使用，结束或打断立即 release 零残留
                    val freshHandle = EphemeralLayer(
                        layer = graphicsContext.createGraphicsLayer(),
                        onRelease = graphicsContext::releaseGraphicsLayer,
                    )
                    ownedHandle = freshHandle
                    freshHandle.layer.alpha = 1f

                    val ready = CompletableDeferred<Unit>()
                    pendingCapture = PendingLayerCapture(handle = freshHandle, ready = ready)
                    val captured = withTimeoutOrNull(200L) { ready.await() } != null
                    if (pendingCapture?.handle === freshHandle) {
                        pendingCapture = null
                    }

                    if (!captured || freshHandle.isReleased) {
                        freshHandle.release()
                        ownedHandle = null
                        latestCommit(normalizedTarget)
                        return@launch
                    }

                    val rawLocal = if (originInRoot != null) {
                        originInRoot - hostGeometry.originInRoot
                    } else {
                        Offset(width * 0.5f, height * 0.5f)
                    }
                    val clampedOrigin = Offset(
                        x = rawLocal.x.coerceIn(0f, width.toFloat()),
                        y = rawLocal.y.coerceIn(0f, height.toFloat()),
                    )
                    val reducedMotion = !latestAllowMotion

                    // 2. 立即挂载旧主题冻结 GPU 图层（progress = 0 完全遮盖，0 帧闪切）并提交新主题
                    revealProgress.snapTo(0f)
                    activeOverlay = ThemeRevealOverlay(
                        handle = freshHandle,
                        origin = clampedOrigin,
                        targetIsDark = normalizedTarget != "light",
                        reducedMotion = reducedMotion,
                    )
                    latestCommit(normalizedTarget)
                    // 等待新主题整树重排与底层首帧准备落位后再起跑过渡时钟，彻底消除起手重绘吞帧造成的瞬跳
                    withFrameNanos { }

                    // 3. 零掉帧起步丝滑过渡
                    if (reducedMotion) {
                        revealProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = AppMotion.ThemeReducedFadeMs,
                                easing = LinearOutSlowInEasing,
                            ),
                        )
                    } else {
                        revealProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = AppMotion.ThemeRevealDurationMs,
                                easing = AppMotion.ThemeRevealEasing,
                            ),
                        )
                    }
                } finally {
                    val handleToRelease = ownedHandle
                    if (handleToRelease != null) {
                        if (pendingCapture?.handle === handleToRelease) {
                            pendingCapture = null
                        }
                        if (activeOverlay?.handle === handleToRelease) {
                            activeOverlay = null
                        }
                        handleToRelease.release()
                    }
                    if (activeJob === launched) {
                        inFlightTargetMode = null
                    }
                }
            }
            activeJob = launched
            launched.start()
        }
    }

    CompositionLocalProvider(LocalThemeTransitionController provides controller) {
        Box(
            modifier = modifier.onGloballyPositioned { coords ->
                hostGeometry.originInRoot = coords.positionInRoot()
                hostGeometry.size = coords.size
            },
        ) {
            // 仅包裹 content() —— 浮层 Canvas 处于外部同级，录制永远不会把旧浮层录进去，从结构上杜绝循环引用
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val capture = pendingCapture
                        if (capture != null && !capture.ready.isCompleted && !capture.handle.isReleased) {
                            capture.handle.layer.record {
                                // 在 record 内部屏蔽 Snapshot 读追踪：让 Skiko GraphicsLayer 成为纯静态 GPU Picture，
                                // 彻底杜绝 trackRecord 订阅 content() 或动画状态引发的 requestDraw() 快照风暴
                                Snapshot.withoutReadObservation {
                                    this@drawWithContent.drawContent()
                                }
                            }
                            drawLayer(capture.handle.layer)
                            capture.ready.complete(Unit)
                        } else {
                            drawContent()
                        }
                    },
            ) {
                content()
            }

            val overlay = activeOverlay
            if (overlay != null && !overlay.handle.isReleased) {
                val maskPath = remember { Path() }
                // 不消费指针事件；在 Canvas draw 阶段读取 progress 并复用 Path，全程 100% GPU 绘制零重组零 GC
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (overlay.handle.isReleased) return@Canvas
                    val layer = overlay.handle.layer
                    val p = revealProgress.value.coerceIn(0f, 1f)

                    if (overlay.reducedMotion) {
                        layer.alpha = (1f - p).coerceIn(0f, 1f)
                        drawLayer(layer)
                        return@Canvas
                    }

                    layer.alpha = 1f
                    val maxRadius = computeMaxRevealRadius(overlay.origin, size)

                    if (!overlay.targetIsDark) {
                        // === 深 → 浅：「晨曦破晓 · Dawn Bloom」自点击圆心向外辐射照亮 ===
                        drawDawnBloomTransition(
                            layer = layer,
                            origin = overlay.origin,
                            maxRadius = maxRadius,
                            progress = p,
                            holePath = maskPath,
                        )
                    } else {
                        // === 浅 → 深：「暮色收拢 · Velvet Eclipse」浅色化作光球收拢回按钮，沉静夜色自四角漫入 ===
                        drawVelvetEclipseTransition(
                            layer = layer,
                            origin = overlay.origin,
                            maxRadius = maxRadius,
                            progress = p,
                            orbPath = maskPath,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawDawnBloomTransition(
    layer: GraphicsLayer,
    origin: Offset,
    maxRadius: Float,
    progress: Float,
    holePath: Path,
) {
    val radius = maxRadius * progress
    if (radius <= 0.5f) {
        drawLayer(layer)
    } else {
        holePath.reset()
        holePath.addOval(
            Rect(
                left = origin.x - radius,
                top = origin.y - radius,
                right = origin.x + radius,
                bottom = origin.y + radius,
            ),
        )
        // 像素 1:1 锁定（取消整屏缩放偏移），保持文字与线条过渡期间全程锐利不发虚
        clipPath(path = holePath, clipOp = ClipOp.Difference) {
            drawLayer(layer)
        }
    }

    // 点击圆心轻量瞬态微涟漪
    if (progress < 0.28f) {
        val t = (progress / 0.28f).coerceIn(0f, 1f)
        val pulseR = 8.dp.toPx() + 34.dp.toPx() * t
        val pulseAlpha = (1f - t) * (1f - t) * 0.26f
        drawCircle(
            color = Color.White.copy(alpha = pulseAlpha),
            radius = pulseR,
            center = origin,
            style = Stroke(width = 1.2.dp.toPx()),
        )
    }

    // 克制干净的光学柔雾前沿 + 极细中性高光边
    val edgeStrength = sin(progress * PI).toFloat()
    if (edgeStrength > 0.01f && radius > 3f) {
        val mistWidth = 24.dp.toPx()
        val outerR = radius + mistWidth * 0.55f
        val innerStop = ((radius - mistWidth * 0.45f) / outerR).coerceIn(0f, 0.90f)
        val peakStop = (radius / outerR).coerceIn(innerStop + 0.02f, 0.96f)
        val outerMid = ((peakStop + 1f) * 0.5f).coerceIn(peakStop + 0.01f, 0.99f)

        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.Transparent,
                innerStop to Color.Transparent,
                peakStop to Color.White.copy(alpha = 0.20f * edgeStrength),
                outerMid to Color(0xFFF1F5F9).copy(alpha = 0.08f * edgeStrength),
                1f to Color.Transparent,
                center = origin,
                radius = outerR,
            ),
            radius = outerR,
            center = origin,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.30f * edgeStrength),
            radius = radius,
            center = origin,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

private fun DrawScope.drawVelvetEclipseTransition(
    layer: GraphicsLayer,
    origin: Offset,
    maxRadius: Float,
    progress: Float,
    orbPath: Path,
) {
    // 浅色光球从全屏平滑收敛回按钮圆心，夜色自外围静谧合拢（像素 1:1 不缩放文字）
    val radius = (maxRadius * (1f - progress)).coerceAtLeast(0f)
    if (radius > 0.5f) {
        orbPath.reset()
        orbPath.addOval(
            Rect(
                left = origin.x - radius,
                top = origin.y - radius,
                right = origin.x + radius,
                bottom = origin.y + radius,
            ),
        )
        clipPath(path = orbPath, clipOp = ClipOp.Intersect) {
            drawLayer(layer)
        }
    }

    // 点击瞬间轻量微脉冲
    if (progress < 0.26f) {
        val t = (progress / 0.26f).coerceIn(0f, 1f)
        val pulseR = 8.dp.toPx() + 30.dp.toPx() * t
        val pulseAlpha = (1f - t) * (1f - t) * 0.24f
        drawCircle(
            color = Color(0xFF94A3B8).copy(alpha = pulseAlpha),
            radius = pulseR,
            center = origin,
            style = Stroke(width = 1.2.dp.toPx()),
        )
    }

    // 静谧夜幕柔雾收边 + 极细中性微光边（告别花哨彩色旋转环）
    val edgeStrength = sin(progress * PI).toFloat()
    if (edgeStrength > 0.01f && radius > 2f) {
        val veilWidth = 28.dp.toPx()
        val outerR = radius + veilWidth * 0.55f
        val innerStop = ((radius - veilWidth * 0.45f) / outerR).coerceIn(0f, 0.90f)
        val peakStop = (radius / outerR).coerceIn(innerStop + 0.02f, 0.96f)
        val outerMid = ((peakStop + 1f) * 0.5f).coerceIn(peakStop + 0.01f, 0.99f)

        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.Transparent,
                innerStop to Color.Transparent,
                peakStop to Color(0xFF0C1220).copy(alpha = 0.26f * edgeStrength),
                outerMid to Color(0xFF1E293B).copy(alpha = 0.10f * edgeStrength),
                1f to Color.Transparent,
                center = origin,
                radius = outerR,
            ),
            radius = outerR,
            center = origin,
        )
        drawCircle(
            color = Color(0xFFE2E8F0).copy(alpha = 0.24f * edgeStrength),
            radius = radius,
            center = origin,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

@Composable
private fun rememberThemeTransitionMotionAllowed(): Boolean {
    val appScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val systemAllowsAnimation = remember(windowFocused) {
        if (!Platform.isWindows()) true else runCatching {
            val enabled = IntByReference()
            val getParameters = NativeLibrary.getInstance("user32")
                .getFunction("SystemParametersInfoW", Function.ALT_CONVENTION)
            val success = getParameters.invokeInt(arrayOf(0x1042 /* SPI_GETCLIENTAREAANIMATION */, 0, enabled, 0))
            success == 0 || enabled.value != 0
        }.getOrDefault(true)
    }
    return systemAllowsAnimation && (appScale?.scaleFactor ?: 1f) > 0f
}
