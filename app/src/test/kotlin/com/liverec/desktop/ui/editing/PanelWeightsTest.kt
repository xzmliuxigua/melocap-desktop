package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assert.assertTrue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme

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

    @Test
    fun `净高不足或刚好等于时间线最小高度时两个权重仍严格为正`() {
        for (hasDanmaku in listOf(false, true)) {
            val minTimeline = minTimelineHeightDp(hasDanmaku)
            for (netHeight in listOf(-8f, 0f, 1f, minTimeline - 1f, minTimeline, minTimeline + 1f)) {
                val fractions = listOf(
                    defaultStageFraction(netHeight, minTimeline),
                    clampStageFraction(0f, netHeight, minTimeline),
                    clampStageFraction(1f, netHeight, minTimeline),
                )
                for (stage in fractions) {
                    assertTrue("net=$netHeight, timeline=$minTimeline, stage=$stage", stage > 0f && 1f - stage > 0f)
                }
            }
        }
    }

    @Test
    fun `动态最小时间线高度按弹幕有无精确区分并守住底部轨道`() {
        assertEquals(162f, minTimelineHeightDp(hasDanmaku = false), 0.001f)
        assertEquals(196f, minTimelineHeightDp(hasDanmaku = true), 0.001f)
        assertEquals(200f, minTimelineHeightDp(hasDanmaku = false, showSubtitleTrack = true), 0.001f)
        assertEquals(234f, minTimelineHeightDp(hasDanmaku = true, showSubtitleTrack = true), 0.001f)

        // 980x640 最小窗口扣掉顶栏后约 569dp，有弹幕时时间线至少保住 196dp（含 30dp 密度条与 4dp 间距）
        val splitHeight = 569f
        val maxStage = clampStageFraction(0.78f, splitHeight, minTimelineHeightDp(hasDanmaku = true))
        val timelineHeight = splitHeight * (1f - maxStage)
        assertTrue("有弹幕时时间线高度 $timelineHeight 必须 >= 196dp", timelineHeight >= 195.9f)

        // defaultStageFraction 在 980x640 下也同时保证上半工作台充足且底部时间线不低于最小高度
        val defaultStage = defaultStageFraction(splitHeight, minTimelineHeightDp(hasDanmaku = true))
        assertEquals(0.60f, defaultStage, 0.001f)
        assertTrue(splitHeight * (1f - defaultStage) >= 196f)
    }

    @Test fun `splitters provide non-pointer resize actions in physical callback units`() {
        for (vertical in listOf(true, false)) {
            var delta = 0f
            forEachTypographyAppearance(400, 160, { dark ->
                LiveRecDesktopTheme(dark) {
                    Box(Modifier.size(300.dp, 100.dp)) {
                        if (vertical) VerticalSplitter({ delta += it }) else HorizontalSplitter({ delta += it })
                    }
                }
            }) { scene, _, scale ->
                val label = if (vertical) "调整左右面板宽度" else "调整时间线高度"
                val node = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(label)
                }
                assertTrue(node.config[SemanticsActions.RequestFocus].action?.invoke() == true)
                scene.render()
                val before = delta
                scene.press(Key.PageDown)
                assertEquals(before + 16f * scale, delta, 0.01f)
                scene.press(Key.PageUp)
                assertEquals(before, delta, 0.01f)
            }
        }
    }
}
