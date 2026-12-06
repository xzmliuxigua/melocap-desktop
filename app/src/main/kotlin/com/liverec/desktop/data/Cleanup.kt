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
    val isInstantReplay: Boolean = false,
    val hasManualBookmarks: Boolean = false,
    val referencedByEditingDraft: Boolean = false,
    val highlightScore: Double = 0.0,
    val manualReplayTrigger: Boolean = false,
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
        val isHardProtected: (CleanupCandidate) -> Boolean = {
            it.active || it.keepForever || it.referencedByEditingDraft || (it.isInstantReplay && it.hasManualBookmarks)
        }
        val protectedBytes = candidates.filter(isHardProtected).sumOf { it.sizeBytes }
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

        val deletable = candidates.filterNot(isHardProtected).sortedBy { it.startedAtMillis }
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

    /**
     * 即时回放独立清理规划：仅面向 [CleanupCandidate.isInstantReplay] 的候选集。
     *
     * 硬保护（时间与容量两轮均绝对跳过）：活跃/租约中、主播永久保留、含手动书签、被剪辑草稿引用。
     * 开启 [ReplayCleanupPolicy.preferKeepHighValue] 时优先淘汰低热度分的自动抓拍，保留高倍率大名场面与手动抓拍。
     */
    fun planReplays(
        candidates: List<CleanupCandidate>,
        policy: ReplayCleanupPolicy,
        nowMillis: Long = System.currentTimeMillis(),
    ): CleanupPlan {
        val cleanPolicy = policy.sanitized()
        val replayCandidates = candidates.filter { it.isInstantReplay }
        val isHardProtected: (CleanupCandidate) -> Boolean = {
            it.active || it.keepForever || it.hasManualBookmarks || it.referencedByEditingDraft
        }
        val protectedBytes = replayCandidates.filter(isHardProtected).sumOf { it.sizeBytes }
        val totalBytes = replayCandidates.sumOf { it.sizeBytes }

        if (!cleanPolicy.effective) {
            return CleanupPlan(
                doomed = emptyList(),
                totalBytes = totalBytes,
                freedBytes = 0L,
                remainingBytes = totalBytes,
                protectedBytes = protectedBytes,
                targetBytes = cleanPolicy.maxTotalBytes,
                reachedTarget = true,
            )
        }

        val ordering = if (cleanPolicy.preferKeepHighValue) {
            compareBy<CleanupCandidate>({ it.manualReplayTrigger }, { safeHighlightScore(it) }, { it.startedAtMillis })
        } else {
            compareBy<CleanupCandidate> { it.startedAtMillis }
        }
        val deletable = replayCandidates.filterNot(isHardProtected).sortedWith(ordering)
        val doomed = ArrayList<CleanupCandidate>()

        // ---- 第一轮：按时间 ----
        if (cleanPolicy.maxAgeDays > 0) {
            val cutoff = nowMillis - cleanPolicy.maxAgeDays * DAY_MILLIS
            deletable.forEach { candidate ->
                if (candidate.startedAtMillis <= 0L) return@forEach
                if (candidate.hasClips) return@forEach
                if (candidate.startedAtMillis < cutoff) doomed += candidate
            }
        }

        // ---- 第二轮：按容量 ----
        var remaining = totalBytes - doomed.sumOf { it.sizeBytes }
        if (cleanPolicy.maxTotalBytes > 0L) {
            val doomedPaths = doomed.mapTo(HashSet()) { it.path }
            for (candidate in deletable) {
                if (remaining <= cleanPolicy.maxTotalBytes) break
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
            targetBytes = cleanPolicy.maxTotalBytes,
            reachedTarget = cleanPolicy.maxTotalBytes <= 0L || remaining <= cleanPolicy.maxTotalBytes,
        )
    }

    private fun safeHighlightScore(candidate: CleanupCandidate): Double =
        if (candidate.highlightScore.isFinite()) {
            candidate.highlightScore.coerceAtLeast(0.0)
        } else {
            0.0
        }
}
