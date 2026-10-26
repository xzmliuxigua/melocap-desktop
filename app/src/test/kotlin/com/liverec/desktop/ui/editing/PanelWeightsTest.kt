package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 面板权重与时间线最小高度。
 *
 * 这些算术原来写死在 `ClipEditorScreen` 的分隔条回调里，拖坏了只能靠肉眼发现。
 * 抽出来后，边界（夹取、守恒、窗口变矮）都在 JVM 上钉死。
 */
class PanelWeightsTest {
    private val leftRange = 0.18f..0.60f
    private val rightRange = 0.20f..0.65f

    @Test
    fun `正常转移保持总和不变`() {
        val (l, r) = shiftWeights(0.38f, 0.36f, 0.05f, leftRange, rightRange)
        assertEquals(0.43f, l, 0.0001f)
        assertEquals(0.31f, r, 0.0001f)
        assertEquals(0.74f, l + r, 0.0001f)
    }

    @Test
    fun `左栏撞上限时右栏只让出实际增量`() {
        // 左栏已在 0.59，再要 +0.05 只能拿到 0.01
        val (l, r) = shiftWeights(0.59f, 0.30f, 0.05f, leftRange, rightRange)
        assertEquals(0.60f, l, 0.0001f)
        assertEquals(0.29f, r, 0.0001f)
    }

    @Test
    fun `右栏撞下限时左栏只拿到实际让出的量`() {
        // 右栏已在 0.21，最多只能让 0.01
        val (l, r) = shiftWeights(0.40f, 0.21f, 0.10f, leftRange, rightRange)
        assertEquals(0.41f, l, 0.0001f)
        assertEquals(0.20f, r, 0.0001f)
    }

    @Test
    fun `极端拖动不越界且总和不变`() {
        // 左栏想要到 0.60，但右栏只能让到 0.20；守恒优先 ⟹ 左栏停在 0.74 - 0.20
        val (l, r) = shiftWeights(0.38f, 0.36f, 99f, leftRange, rightRange)
        assertEquals(0.54f, l, 0.0001f)
        assertEquals(0.20f, r, 0.0001f)
        assertEquals(0.74f, l + r, 0.0001f)
    }

    @Test
    fun `负向拖动同样守恒`() {
        val (l, r) = shiftWeights(0.38f, 0.36f, -0.05f, leftRange, rightRange)
        assertEquals(0.33f, l, 0.0001f)
        assertEquals(0.41f, r, 0.0001f)
    }

    @Test
    fun `容器够高时保留原有上下限`() {
        // 1000dp 高、时间线至少 156 ⟹ 上限 0.844，但设计上限 0.78 更紧
        assertEquals(0.78f, clampStageFraction(0.90f, 1000f, 156f), 0.0001f)
        assertEquals(0.50f, clampStageFraction(0.50f, 1000f, 156f), 0.0001f)
        assertEquals(0.28f, clampStageFraction(0.10f, 1000f, 156f), 0.0001f)
    }

    @Test
    fun `窗口变矮时上限收紧以保住时间线`() {
        // 640dp 高、时间线至少 156 ⟹ 上限 1 - 0.24375 = 0.75625
        assertEquals(0.75625f, clampStageFraction(0.78f, 640f, 156f), 0.0001f)
    }

    @Test
    fun `容器过矮时优先保住时间线`() {
        // 200dp 高、时间线至少 156 ⟹ 上限 0.22，低于原下限 0.28
        assertEquals(0.22f, clampStageFraction(0.5f, 200f, 156f), 0.0001f)
    }

    @Test
    fun `容器高度为零时不崩且回到原区间`() {
        assertEquals(0.28f, clampStageFraction(0.1f, 0f, 156f), 0.0001f)
        assertEquals(0.78f, clampStageFraction(0.9f, 0f, 156f), 0.0001f)
    }
}
