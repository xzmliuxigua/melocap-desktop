package com.liverec.desktop.core

import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * 全局共享的 OkHttpClient。
 *
 * 针对长时间拉直播流与反风控配置：
 * - `readTimeout` 30 秒：直播流是持续有数据的，30 秒无数据判定断流重连。
 * - `connectTimeout` 15 秒：握手超时。
 * - 不用 `callTimeout`：一次拉流持续数小时，不能被掐断。
 */
object Http {

    /**
     * 优先保留 IPv4 地址；无 IPv4 时原样回退系统解析结果。
     * 与移动端 `Http.preferIpv4` 保持一致，抽成纯函数便于离线单测。
     */
    fun preferIpv4(addresses: List<InetAddress>): List<InetAddress> {
        val v4 = addresses.filterIsInstance<Inet4Address>()
        return if (v4.isNotEmpty()) v4 else addresses
    }

    /** 把任意解析器包成「优先 IPv4」的 [Dns]。 */
    fun dnsPreferringIpv4(resolve: (String) -> List<InetAddress>): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = preferIpv4(resolve(hostname))
    }

    val preferIpv4Dns: Dns = dnsPreferringIpv4 { Dns.SYSTEM.lookup(it) }

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * 弹幕表情等小图资源专用客户端（与长连接拉流共享连接池，隔离短超时与 IPv4 优先）：
     * - 避免双 IP 节点在 15s connectTimeout 下叠成 30s 慢超时拖死整批预载；
     * - 显式设 `callTimeout = 12s`，单张图最慢 12 秒内必有结果。
     */
    val emoteClient: OkHttpClient by lazy {
        client.newBuilder()
            .dns(preferIpv4Dns)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** 桌面 Chrome UA。对各平台反风控最友好。 */
    const val DESKTOP_UA: String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    /** 移动端 UA。虎牙、抖音的部分移动端接口需要。 */
    const val MOBILE_UA: String =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
}
