package com.liverec.desktop.core

import okhttp3.OkHttpClient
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

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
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
