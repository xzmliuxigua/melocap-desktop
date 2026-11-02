package com.liverec.desktop.data

/**
 * 清理决策需要的最小信息。
 * 纯数据，[CleanupPlanner] 是纯算术 —— 删东西的逻辑必须能被穷举验证。
 */
data class CleanupCandidate(
    val path: String,
    val startedAtMillis: Long,
    val sizeBytes: Long,
    val active: Boolean,
    val hasClips: Boolean = false,
    val keepForever: Boolean = false,
)

/** 一次清理的完整决策结果。UI 用它做预览，执行方用它去真删。 */
data class CleanupPlan(
    val doomed: List<CleanupCandidate>,
    val totalBytes: Long,
    val freedBytes: Long,
    val remainingBytes: Long,
    val protectedBytes: Long,
    val targetBytes: Long,
    val reachedTarget: Boolean,
) {
    val isEmpty: Boolean get() = doomed.isEmpty()

    companion object {
        val EMPTY = CleanupPlan(emptyList(), 0L, 0L, 0L, 0L, 0L, true)
    }
}

/**
 * 清理规划：纯函数，输入是候选列表和策略，输出是「删哪些」。
 *
 * 两条规则：
 * 1. 按时间：早于 maxAgeDays 的删掉
 * 2. 按容量：剩下的还超上限就从最旧的开始删到不超为止
 */
object CleanupPlanner {

    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    fun plan(
        candidates: List<CleanupCandidate>,
        policy: CleanupPolicy,
        nowMillis: Long,
    ): CleanupPlan {
        val protectedBytes = candidates.filter { it.active || it.keepForever }.sumOf { it.sizeBytes }
        val totalBytes = candidates.sumOf { it.sizeBytes }

        if (!policy.effective) {
            return CleanupPlan(
                doomed = emptyList(),
                totalBytes = totalBytes,
                freedBytes = 0L,
                remainingBytes = totalBytes,
                protectedBytes = protectedBytes,
                targetBytes = policy.maxTotalBytes,
                reachedTarget = true,
            )
        }

        val deletable = candidates.filterNot { it.active || it.keepForever }.sortedBy { it.startedAtMillis }
        val doomed = ArrayList<CleanupCandidate>()

        // ---- 第一轮：按时间 ----
        if (policy.maxAgeDays > 0) {
            val cutoff = nowMillis - policy.maxAgeDays * DAY_MILLIS
            deletable.forEach { candidate ->
                if (candidate.startedAtMillis <= 0) return@forEach
                if (candidate.hasClips || candidate.keepForever) return@forEach
                if (candidate.startedAtMillis < cutoff) doomed += candidate
            }
        }

        // ---- 第二轮：按容量 ----
        var remaining = totalBytes - doomed.sumOf { it.sizeBytes }
        if (policy.maxTotalBytes > 0) {
            val doomedPaths = doomed.mapTo(HashSet()) { it.path }
            for (candidate in deletable) {
                if (remaining <= policy.maxTotalBytes) break
                if (candidate.path in doomedPaths) continue
                doomed += candidate
                doomedPaths += candidate.path
                remaining -= candidate.sizeBytes
            }
        }

        return CleanupPlan(
            doomed = doomed,
            totalBytes = totalBytes,
            freedBytes = doomed.sumOf { it.sizeBytes },
            remainingBytes = remaining,
            protectedBytes = protectedBytes,
            targetBytes = policy.maxTotalBytes,
            reachedTarget = policy.maxTotalBytes <= 0 || remaining <= policy.maxTotalBytes,
        )
    }
}
