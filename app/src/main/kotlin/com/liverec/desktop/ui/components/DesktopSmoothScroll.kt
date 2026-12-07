package com.liverec.desktop.ui.components

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

private const val WHEEL_DECAY_RATE = 18f
private const val TRACKPAD_DECAY_RATE = 38f
private const val TRACKPAD_DELTA_THRESHOLD = 0.35f

/**
 * 计算单帧指数衰减滚动步进，返回 `(本帧滚动像素, 剩余待滚动像素)`。
 * 使用真实帧时间 `dtSeconds` 驱动，在 60Hz / 120Hz / 180Hz 显示器上表现一致，静止后精确归零。
 */
internal fun stepSmoothScroll(
    remainingPx: Float,
    dtSeconds: Float,
    decayRate: Float = WHEEL_DECAY_RATE,
    snapThresholdPx: Float = 0.5f,
): Pair<Float, Float> {
    if (!remainingPx.isFinite() || abs(remainingPx) <= snapThresholdPx) {
        return remainingPx.takeIf { it.isFinite() }?.let { it to 0f } ?: (0f to 0f)
    }
    val dt = dtSeconds.coerceIn(0.001f, 0.05f)
    val alpha = 1f - exp(-decayRate * dt)
    val step = remainingPx * alpha
    val next = remainingPx - step
    return if (abs(next) <= snapThresholdPx) {
        remainingPx to 0f
    } else {
        step to next
    }
}

/**
 * 累加滚轮目标位移：同向滚轮叠加提速并钳位上限，反向滚轮立刻清零旧惯性，保证指哪刹哪。
 */
internal fun accumulateSmoothScrollDelta(
    currentRemainingPx: Float,
    deltaPx: Float,
    maxQueuedPx: Float = 1800f,
): Float {
    if (!deltaPx.isFinite() || deltaPx == 0f) return currentRemainingPx
    val reversesDirection = (currentRemainingPx > 0f && deltaPx < 0f) || (currentRemainingPx < 0f && deltaPx > 0f)
    val base = if (reversesDirection || !currentRemainingPx.isFinite()) 0f else currentRemainingPx
    return (base + deltaPx).coerceIn(-maxQueuedPx, maxQueuedPx)
}

private class SmoothScrollDriver {
    var remainingPx: Float = 0f
    var decayRate: Float = WHEEL_DECAY_RATE
    var animJob: Job? = null

    fun cancel() {
        remainingPx = 0f
        animJob?.cancel()
        animJob = null
    }
}

/**
 * 帧率自适应平滑滚轮滚动：拦截垂直鼠标滚轮，在单次 [MutatePriority.Default] 滚动会话中按真实帧间隔平滑插值驱动 [ScrollableState]。
 * - 拖动滚动条、程序化 `animateScrollToItem` 或触摸手势均可通过 `MutatorMutex` 无缝打断滚轮惯性，不抢滚动条，也不每帧反复开关 `isScrollInProgress`；
 * - 对微小高频触控板事件提高衰减收敛速率以消除发飘感；
 * - 不带 Ctrl/Meta/Shift 修饰键才介入；到顶/到底时自动放行给外层容器。
 */
fun Modifier.desktopSmoothWheelScroll(
    state: ScrollableState,
    stepDp: Dp = 64.dp,
    pass: PointerEventPass = PointerEventPass.Initial,
    enabled: Boolean = true,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stepPx = with(density) { stepDp.toPx() }
    val driver = remember(state) { SmoothScrollDriver() }

    DisposableEffect(driver, enabled) {
        if (!enabled) driver.cancel()
        onDispose { driver.cancel() }
    }

    pointerInput(state, stepPx, pass, enabled) {
        if (!enabled) return@pointerInput
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass)
                if (event.type != PointerEventType.Scroll) continue
                val mods = event.keyboardModifiers
                if (mods.isCtrlPressed || mods.isMetaPressed || mods.isShiftPressed) continue
                if (event.changes.any { it.isConsumed }) continue

                var dy = 0f
                var dx = 0f
                for (change in event.changes) {
                    dy += change.scrollDelta.y
                    dx += change.scrollDelta.x
                }
                if (dy == 0f || abs(dx) > abs(dy)) continue

                val atBoundary = (dy > 0f && !state.canScrollForward) || (dy < 0f && !state.canScrollBackward)
                if (atBoundary && abs(driver.remainingPx) < 0.5f) continue

                event.changes.forEach { it.consume() }
                // 微小高频触控板/高精度滚轮事件收紧衰减速率，跟手不发飘；常规棘轮滚轮保持柔顺惯性。
                driver.decayRate = if (abs(dy) < TRACKPAD_DELTA_THRESHOLD) {
                    TRACKPAD_DECAY_RATE
                } else {
                    WHEEL_DECAY_RATE
                }
                driver.remainingPx = accumulateSmoothScrollDelta(
                    currentRemainingPx = driver.remainingPx,
                    deltaPx = dy * stepPx,
                )

                if (driver.animJob?.isActive != true) {
                    driver.animJob = scope.launch {
                        val currentJob = currentCoroutineContext()[Job]
                        try {
                            state.scroll(MutatePriority.Default) {
                                var lastNanos = 0L
                                while (abs(driver.remainingPx) > 0f) {
                                    val consumedDelta = withFrameNanos { frameNanos ->
                                        val dt = if (lastNanos == 0L) {
                                            1f / 60f
                                        } else {
                                            (frameNanos - lastNanos) / 1_000_000_000f
                                        }
                                        lastNanos = frameNanos
                                        val (step, next) = stepSmoothScroll(
                                            remainingPx = driver.remainingPx,
                                            dtSeconds = dt,
                                            decayRate = driver.decayRate,
                                        )
                                        driver.remainingPx = next
                                        step
                                    }
                                    if (consumedDelta != 0f) {
                                        val applied = scrollBy(consumedDelta)
                                        if (abs(applied) < 0.01f && abs(consumedDelta) >= 0.5f) {
                                            driver.remainingPx = 0f
                                            break
                                        }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            // 仅当自身仍为当前活跃滚动任务时才清零惯性，避免旧取消竞态抹掉新启动的滚轮位移。
                            if (driver.animJob === currentJob) {
                                driver.remainingPx = 0f
                            }
                            throw e
                        }
                    }
                }
            }
        }
    }
}
