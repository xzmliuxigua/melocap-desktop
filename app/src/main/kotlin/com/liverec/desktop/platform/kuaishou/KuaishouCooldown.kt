package com.liverec.desktop.platform.kuaishou

/**
 * 快手按房间端点的限流冷却闸：被打过一次之后，接下来 30 分钟一个请求都不发。
 */
internal object KuaishouCooldown {

    /** 一次限流之后的静默时长：30 分钟。 */
    const val COOLDOWN_MILLIS: Long = 30 * 60 * 1000L

    /** 冷却到什么时候为止（epoch 毫秒）。0 表示没在冷却。 */
    @Volatile
    private var untilMillis: Long = 0L

    /** 还剩多久（毫秒）；没在冷却、或已经过期，都是 0 —— 不会是负数。 */
    fun remainingMillis(nowMillis: Long): Long = (untilMillis - nowMillis).coerceAtLeast(0L)

    /**
     * 记下一次限流：从 nowMillis 起重新冷却 30 分钟。
     */
    fun record(nowMillis: Long) {
        untilMillis = nowMillis + COOLDOWN_MILLIS
    }

    /**
     * 解除冷却。在拿到任何一次正常响应之后就调用。
     */
    fun clear() {
        untilMillis = 0L
    }
}
