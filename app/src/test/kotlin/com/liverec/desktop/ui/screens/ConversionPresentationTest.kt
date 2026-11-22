package com.liverec.desktop.ui.screens

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.typographyCaptureName
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ConversionPresentationTest {
    private fun task(phase: ConvertPhase, id: String = phase.name) = ConvertTask(
        id, File("synthetic/房间甲/场次乙"), ConvertMode.MKV_SUBTITLE,
        "合成验收样例仅末尾区分的中文转码任务乙", phase,
        progress = 0.37f, message = "测试失败原因保留完整，检查输入文件后重试。",
        startedAtMillis = 1_700_000_000_000L,
        overrides = RoomOverrides(deleteSourceAfterConvert = 0),
    )

    @Test fun `summary counts each real conversion phase without inventing work`() {
        assertEquals(ConversionUiState.Empty, conversionUiState(null))
        val phases = listOf(
            ConvertPhase.QUEUED to ConversionUiState.Queued,
            ConvertPhase.RUNNING to ConversionUiState.Running,
            ConvertPhase.COMPLETED to ConversionUiState.Completed,
            ConvertPhase.FAILED to ConversionUiState.Failed,
            ConvertPhase.CANCELLED to ConversionUiState.Cancelled,
        )
        phases.forEach { (phase, expected) -> assertEquals(expected, conversionUiState(task(phase))) }
        assertEquals(ConversionSummary(5, 1, 1, 1, 1, 1), conversionSummary(phases.map { task(it.first) }))
        assertEquals(ConversionSummary(0, 0, 0, 0, 0, 0), conversionSummary(emptyList()))
    }

    @Test fun `cancelled-only history is clearable but active work is not history`() {
        assertFalse(canClearConversionHistory(emptyList()))
        assertFalse(canClearConversionHistory(listOf(task(ConvertPhase.QUEUED), task(ConvertPhase.RUNNING))))
        assertTrue(canClearConversionHistory(listOf(task(ConvertPhase.CANCELLED))))
        assertTrue(canClearConversionHistory(listOf(task(ConvertPhase.FAILED))))
        assertTrue(canClearConversionHistory(listOf(task(ConvertPhase.COMPLETED))))
    }

    @Test fun `cancelled-only UI exposes history actions without cancel or delete output actions`() {
        var clear = 0
        val removed = mutableListOf<String>()
        forEachTypographyAppearance(719, 540, { dark ->
            LiveRecDesktopTheme(dark) { androidx.compose.material3.Surface(color = com.liverec.desktop.ui.theme.AppleColors.WindowBackground) {
                ConversionWorkbench(listOf(task(ConvertPhase.CANCELLED)), 2,
                    onConcurrencyChange = {}, onCancelAll = {}, onClearHistory = { clear++ }, onRemove = { removed += it },
                    onCancel = { error("Cancelled history must not expose cancel") },
                    onRetry = { error("Cancelled history must not expose retry") },
                    onOpenFolder = {}, onPlayOutput = {})
            } }
        }) { scene, dark, scale ->
            scene.layout("清空已结束")
            scene.click("移除记录")
            scene.click("清空已结束")
            val text = scene.semanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString { it.text }
            assertFalse(text.contains("删除产物"))
            assertFalse(text.contains("全部取消"))
            scene.capture(typographyCaptureName("conversion-cancelled-history", dark, scale))
        }
        assertEquals(4, clear)
        assertEquals(List(4) { "CANCELLED" }, removed)
    }

    @Test fun `failed retry passes the exact task including mode and room overrides`() {
        val original = task(ConvertPhase.FAILED, "failed-乙")
        val retries = mutableListOf<ConvertTask>()
        forEachTypographyAppearance(719, 540, { dark ->
            LiveRecDesktopTheme(dark) { androidx.compose.material3.Surface(color = com.liverec.desktop.ui.theme.AppleColors.WindowBackground) {
                ConversionWorkbench(listOf(original), 0,
                    onConcurrencyChange = {}, onCancelAll = {}, onClearHistory = {}, onRemove = {}, onCancel = {},
                    onRetry = { retries += it }, onOpenFolder = {}, onPlayOutput = {})
            } }
        }) { scene, _, _ ->
            scene.layout("失败原因：${original.message}")
            scene.click("重试")
        }
        assertEquals(List(4) { original }, retries)
    }
}
