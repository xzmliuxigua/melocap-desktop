package com.liverec.desktop.danmaku

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * 进程级共享实时弹幕中心：
 * - 按 `platform:roomId` 维护单条共享弹幕连接（支持 B站 / 虎牙 / 斗鱼 / 抖音 / 快手）；
 * - 同一房间的 [RoomChannel.startedAt] 单调不变，避免重连或重启协程时弹幕时间轴归零回跳导致高能雷达失明；
 * - 连续失败后进入低频退避重连（60s），绝不留下僵尸死频道；最后一个订阅者取消后立即释放连接。
 */
object LiveDanmakuHub {
    private const val TAG = "LiveDanmakuHub"
    private const val INITIAL_BACKOFF_MS = 3_000L
    private const val MAX_BACKOFF_MS = 15_000L
    private const val SLOW_RETRY_BACKOFF_MS = 60_000L
    private const val SLOW_RETRY_THRESHOLD = 6

    interface Subscription : AutoCloseable {
        override fun close()
    }

    private class RoomChannel(
        val key: String,
        val platform: PlatformId,
        val roomId: String,
        val startedAt: Long = System.currentTimeMillis(),
    ) {
        val listeners = CopyOnWriteArrayList<(DanmakuItem) -> Unit>()
        var job: Job? = null
    }

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channels = mutableMapOf<String, RoomChannel>()

    /** 允许单测注入假弹幕流，避免真实联网。 */
    @Volatile
    internal var clientFactoryOverride: ((PlatformId, () -> Long) -> DanmakuClient?)? = null

    fun roomKey(platform: PlatformId, roomId: String): String =
        "${platform.key}:${roomId.trim()}"

    fun activeRoomCount(): Int = synchronized(lock) { channels.size }

    fun subscriberCount(platform: PlatformId, roomId: String): Int = synchronized(lock) {
        channels[roomKey(platform, roomId)]?.listeners?.size ?: 0
    }

    fun subscribe(
        platform: PlatformId,
        roomId: String,
        listener: (DanmakuItem) -> Unit,
    ): Subscription {
        val cleanRoom = roomId.trim()
        if (cleanRoom.isEmpty() || (!DanmakuClients.supports(platform) && clientFactoryOverride == null)) {
            return object : Subscription {
                override fun close() = Unit
            }
        }
        val key = roomKey(platform, cleanRoom)
        val channel: RoomChannel
        var shouldLaunch = false
        synchronized(lock) {
            val existing = channels[key]
            if (existing != null) {
                channel = existing
            } else {
                channel = RoomChannel(key, platform, cleanRoom)
                channels[key] = channel
                shouldLaunch = true
            }
            channel.listeners += listener
            if (shouldLaunch || channel.job?.isActive != true) {
                channel.job = launchRoomLoop(channel)
            }
        }

        val closed = AtomicBoolean(false)
        return object : Subscription {
            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                var jobToCancel: Job? = null
                synchronized(lock) {
                    channel.listeners.remove(listener)
                    if (channel.listeners.isEmpty() && channels[key] === channel) {
                        channels.remove(key)
                        jobToCancel = channel.job
                        channel.job = null
                    }
                }
                jobToCancel?.cancel()
            }
        }
    }

    fun shutdown() {
        val jobsToCancel = synchronized(lock) {
            val list = channels.values.mapNotNull { ch ->
                ch.listeners.clear()
                ch.job.also { ch.job = null }
            }
            channels.clear()
            list
        }
        jobsToCancel.forEach { it.cancel() }
    }

    private fun launchRoomLoop(channel: RoomChannel): Job = scope.launch {
        var failures = 0
        while (isActive) {
            val stillNeeded = synchronized(lock) {
                channels[channel.key] === channel && channel.listeners.isNotEmpty()
            }
            if (!stillNeeded) break
            val factory = clientFactoryOverride
            val client = if (factory != null) {
                factory(channel.platform) { System.currentTimeMillis() - channel.startedAt }
            } else {
                DanmakuClients.create(channel.platform) { System.currentTimeMillis() - channel.startedAt }
            } ?: break

            var receivedAny = false
            try {
                client.run(channel.roomId) { item ->
                    receivedAny = true
                    failures = 0
                    for (cb in channel.listeners) {
                        runCatching { cb(item) }
                    }
                }
                failures = if (receivedAny) 1 else failures + 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                AppLog.w(TAG, "共享弹幕通道 ${channel.key} 异常（第 $failures 次）：${e.message}")
            }
            val waitMs = if (failures >= SLOW_RETRY_THRESHOLD) {
                if (failures == SLOW_RETRY_THRESHOLD) {
                    AppLog.w(TAG, "共享弹幕通道 ${channel.key} 连续失败 $failures 次，转为 60s 低频退避重连")
                }
                SLOW_RETRY_BACKOFF_MS
            } else {
                min(INITIAL_BACKOFF_MS shl (failures - 1).coerceIn(0, 3), MAX_BACKOFF_MS)
            }
            delay(waitMs)
        }
    }
}
