package com.liverec.desktop.danmaku

import com.liverec.desktop.core.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 弹幕采集的重连循环。**B站 和虎牙共用这一份**。
 *
 * ## 放弃的判据是失败的种类，不是次数
 *
 * - **确定性失败**（房间不存在、认证被拒 —— 即 [DanmakuUnavailableException]）
 *   → 立刻放弃。重试一万次也是同样结果，继续重连只会白刷日志白耗电。
 * - **暂时性失败**（风控、网络、握手被重置）→ **永不放弃**。
 *   暂时性失败如果放弃，会导致后续整场录制丢失弹幕。
 *
 * @param tag 日志标签
 * @param isStopped 调用方是否已被要求停止
 * @param connectOnce 连一次；返回本次收到的弹幕条数（0 表示这次连接不算健康）
 */
internal suspend fun runDanmakuReconnectLoop(
    tag: String,
    isStopped: () -> Boolean,
    connectOnce: suspend () -> Int,
) {
    var consecutiveFailures = 0

    while (!isStopped() && currentCoroutineContext().isActive) {
        var delivered = 0
        try {
            delivered = connectOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (e: DanmakuUnavailableException) {
            AppLog.e(tag, "弹幕无法连接，放弃：${e.message}")
            return
        } catch (e: Exception) {
            AppLog.w(tag, "弹幕连接中断：${e.message}", e)
        }

        if (isStopped() || !currentCoroutineContext().isActive) break

        if (delivered > 0) {
            consecutiveFailures = 0
            val wait = DANMAKU_INITIAL_BACKOFF_MILLIS
            AppLog.i(tag, "弹幕连接已断开，${wait / 1000} 秒后自动重连")
            delay(wait)
        } else {
            consecutiveFailures++
            if (consecutiveFailures % DANMAKU_STILL_TRYING_LOG_EVERY == 0) {
                AppLog.w(tag, "弹幕已连续失败 $consecutiveFailures 次，仍在重试（暂时性失败不会放弃）")
            }

            val wait = danmakuBackoffMillis(consecutiveFailures)
            AppLog.i(tag, "${wait / 1000} 秒后重连弹幕（连续失败 $consecutiveFailures 次）")
            delay(wait)
        }
    }
}

/** 指数退避：2/4/8/16/32/64/120/120… 秒 */
internal fun danmakuBackoffMillis(failures: Int): Long {
    val exponent = (failures - 1).coerceIn(0, MAX_BACKOFF_EXPONENT)
    return minOf(DANMAKU_INITIAL_BACKOFF_MILLIS shl exponent, DANMAKU_MAX_BACKOFF_MILLIS)
}

internal const val DANMAKU_INITIAL_BACKOFF_MILLIS = 2_000L
internal const val DANMAKU_MAX_BACKOFF_MILLIS = 120_000L
internal const val DANMAKU_STILL_TRYING_LOG_EVERY = 10
private const val MAX_BACKOFF_EXPONENT = 6
