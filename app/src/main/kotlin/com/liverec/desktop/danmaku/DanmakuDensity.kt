package com.liverec.desktop.danmaku

/**
 * 弹幕密度分桶。
 *
 * @param startMillis 该桶在时间轴上的起点
 * @param endMillis 该桶的终点（不含）
 * @param count 落在这个桶里的弹幕条数
 * @param ratio count 除以全场最大桶，0..1，用于直接当高度用
 */
data class DensityBucket(
    val startMillis: Long,
    val endMillis: Long,
    val count: Int,
    val ratio: Float,
)

/** 默认上限。超过这个数字素描比屏幕像素还密，没有意义。 */
const val DEFAULT_MAX_DENSITY_BUCKETS = 600

/**
 * 把弹幕时间戳分成等宽桶。
 *
 * **不认“每分钟一桶”**：一场 20 分钟的直播只有 20 个桶，在 1000px 宽的进度条上
 * 每个桶要拉到 50px，看不出峰值形状；而一场 5 小时的直播分 300 桶，
 * 每桶只有 1px。桶宽应该跟着视口宽度走，而不是跟着分钟走。
 *
 * @param timestamps 弹幕时间戳（毫秒）。无需排序
 * @param totalMillis 整场时长。<= 0 时返回空列表
 * @param targetBucketCount 希望的桶数，通常取视口像素宽度的一半左右
 * @param maxBuckets 硬上限
 *
 * @return 桶列表，长度 <= [maxBuckets]。全场无弹幕时返回**空列表**，
 *   不是一排零高度的桶 —— 后者会让 UI 以为“有数据，只是都是 0”而画出一条底边。
 */
fun densityBuckets(
    timestamps: List<Long>,
    totalMillis: Long,
    targetBucketCount: Int,
    maxBuckets: Int = DEFAULT_MAX_DENSITY_BUCKETS,
): List<DensityBucket> {
    if (timestamps.isEmpty() || totalMillis <= 0L) return emptyList()

    val wanted = targetBucketCount.coerceIn(1, maxBuckets)
    // 桶宽至少 1 秒：再细就没有意义，而且会让短场次分出一堆 1px 的桶
    val bucketMillis = (totalMillis / wanted).coerceAtLeast(1_000L)
    val bucketCount = ((totalMillis + bucketMillis - 1) / bucketMillis)
        .coerceAtMost(maxBuckets.toLong())
        .toInt()
        .coerceAtLeast(1)

    val counts = IntArray(bucketCount)
    for (ts in timestamps) {
        // 负数与超出总时长的时间戳都归到边界桶，不丢弃
        val idx = (ts / bucketMillis).coerceIn(0L, bucketCount - 1L).toInt()
        counts[idx]++
    }

    val maxCount = counts.maxOrNull() ?: 0
    if (maxCount <= 0) return emptyList()

    return counts.mapIndexed { index, count ->
        DensityBucket(
            startMillis = index * bucketMillis,
            endMillis = ((index + 1) * bucketMillis).coerceAtMost(totalMillis),
            count = count,
            ratio = count.toFloat() / maxCount,
        )
    }
}

/**
 * 从已知总时长推出桶宽，供剪辑页跨多个来源时复用。
 *
 * 剪辑时间线的总时长是各段 `durationMillis` 之和，与录制时的“整场”不同，
 * 但分桶规则完全一致。抽成独立函数是为了让两边用同一套验证过的算法。
 */
fun densityBucketsFor(timestamps: List<Long>, totalMillis: Long, viewportPx: Int): List<DensityBucket> =
    densityBuckets(
        timestamps = timestamps,
        totalMillis = totalMillis,
        targetBucketCount = (viewportPx / 2).coerceAtLeast(24),
    )

/**
 * 按弹幕时间偏移量（负值提前、正值延后）平移密度图时间戳，
 * 并剔除移出 `[0, totalMillis]` 之外的时间戳，避免边界桶堆出假波峰。
 */
fun shiftTimestampsForDensity(
    timestamps: List<Long>,
    totalMillis: Long,
    offsetMillis: Long,
): List<Long> {
    if (offsetMillis == 0L || timestamps.isEmpty() || totalMillis <= 0L) return timestamps
    val out = ArrayList<Long>(timestamps.size)
    for (ts in timestamps) {
        val shifted = ts + offsetMillis
        if (shifted in 0L..totalMillis) out.add(shifted)
    }
    return out
}
