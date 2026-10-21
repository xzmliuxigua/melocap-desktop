package com.liverec.desktop.danmaku

import com.liverec.desktop.core.Http
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 弹幕 WebSocket 用的 OkHttp 配置。**B站 和虎牙共用这一份**。
 *
 * ## 不能用全局单例 `Http.client`
 *
 * `Http.client` 的 `readTimeout` 是 30 秒，**正好等于弹幕心跳周期** ——
 * 心跳包和读超时会在边界上打架，表现为连接周期性地被我们自己判定为「死了」而重连。
 * 用 `newBuilder()` 派生可以共享同一个连接池和线程池，不会浪费。
 *
 * ## 为什么 `pingInterval` 必须是 0
 *
 * 这些国内弹幕服务端（B站、虎牙、抖音）**不回应 WebSocket 协议级的 ping 帧** ——
 * 它们只认自己那套应用层心跳（B站 是 op=3 的包，虎牙是 CMD_HEARTBEAT）。
 * 如果开启 OkHttp 的 pingInterval，连接会在 60 秒后因收不到 pong 被 OkHttp 主动掐断。
 *
 * ## 读超时
 *
 * 两端服务端都会回应用层心跳的应答，所以连接只要还活着，一个心跳周期内一定有入站字节。
 * 读超时取心跳周期的 [READ_TIMEOUT_HEARTBEATS] 倍（3倍），既不会误杀活连接，
 * 又能在连接真死时及时断开重连。
 */
internal fun buildDanmakuSocketClient(heartbeatMillis: Long): OkHttpClient =
    Http.client.newBuilder()
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .readTimeout(heartbeatMillis * READ_TIMEOUT_HEARTBEATS, TimeUnit.MILLISECONDS)
        .build()

/** 读超时相对心跳周期的倍数 */
internal const val READ_TIMEOUT_HEARTBEATS = 3L
