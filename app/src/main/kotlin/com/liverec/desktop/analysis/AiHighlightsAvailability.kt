package com.liverec.desktop.analysis

/** 发布分支暂不开放 AI 爆点；后续开发仍保留完整核心实现。 */
object AiHighlightsAvailability {
    val enabled: Boolean = false
    const val message = "AI 爆点功能敬请期待"
    val actionLabel: String get() = if (enabled) "AI 爆点" else "AI 爆点 · 敬请期待"
}
