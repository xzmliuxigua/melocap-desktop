package com.liverec.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.core.UpdateLink
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

class UpdateDialogTest {

    private val v2Message = """
        西瓜录制 v2.0 正式发布（12/25 至今重磅更新）：
        • 开源：https://github.com/xzmliuxigua/melocap-desktop
        • 夸克：https://pan.quark.cn/s/dd0f1ca48b83
        • 百度：https://pan.baidu.com/s/1oK6KJfpPS1b7wVc_Wnevjg?pwd=m56u
        • B站：https://space.bilibili.com/1366321010
    """.trimIndent()

    @Test
    fun quickLinkButtonsAndInlineLinksOpenExactUrlsWithoutDismissingDialog() {
        val openedUrls = mutableListOf<String>()
        var dismissed = 0
        val info = RemoteUpdateInfo(
            versionCode = 2,
            versionName = "v2.0",
            title = "西瓜录制 v2.0",
            message = v2Message,
            videoUrl = "https://space.bilibili.com/1366321010",
        )

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    UpdateDialog(
                        updateInfo = info,
                        onDismiss = { dismissed++ },
                        onOpenUrl = { openedUrls += it },
                    )
                }
            }.use { scene ->
                scene.render()
                val allTexts = collectTexts(scene)
                assertTrue("Expected '相关链接' section header in $allTexts", "相关链接" in allTexts)

                val expected = listOf(
                    "开源" to "https://github.com/xzmliuxigua/melocap-desktop",
                    "夸克" to "https://pan.quark.cn/s/dd0f1ca48b83",
                    "百度" to "https://pan.baidu.com/s/1oK6KJfpPS1b7wVc_Wnevjg?pwd=m56u",
                    "B站" to "https://space.bilibili.com/1366321010",
                )
                for ((label, url) in expected) {
                    openedUrls.clear()
                    scene.click(label)
                    assertEquals("Quick button '$label' should open its exact URL", listOf(url), openedUrls)
                    assertEquals("Quick button '$label' must not dismiss dialog", 0, dismissed)
                }

                // 真实鼠标点击正文里的纯网址链接，确保未被 SelectionContainer 吞掉
                val textNode = scene.semanticsNodes().first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == v2Message
                }
                val layout = scene.layout(v2Message)
                val targetUrl = "https://pan.quark.cn/s/dd0f1ca48b83"
                val startIdx = v2Message.indexOf(targetUrl)
                val box = layout.getBoundingBox(startIdx + 4)
                val tapPoint = Offset(
                    x = textNode.boundsInRoot.left + box.center.x,
                    y = textNode.boundsInRoot.top + box.center.y,
                )
                openedUrls.clear()
                scene.pointerDown(tapPoint)
                scene.pointerUp(tapPoint)
                assertEquals("Inline URL click should open Quark link", listOf(targetUrl), openedUrls)
                assertEquals("Inline URL click must not dismiss dialog", 0, dismissed)
            }
        }
    }

    @Test
    fun markdownLinkRendersLabelOnlyAndOpensTargetUrlOnRealPointerTap() {
        val openedUrls = mutableListOf<String>()
        val raw = "下载请点击：[夸克网盘](https://pan.quark.cn/s/dd0f1ca48b83)"
        val expectedDisplay = "下载请点击：夸克网盘"
        val info = RemoteUpdateInfo(
            versionCode = 3,
            versionName = "v2.1",
            title = "发现新版本",
            message = raw,
        )

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    UpdateDialog(
                        updateInfo = info,
                        onDismiss = {},
                        onOpenUrl = { openedUrls += it },
                    )
                }
            }.use { scene ->
                scene.render()
                val textNode = scene.semanticsNodes().first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == expectedDisplay
                }
                val layout = scene.layout(expectedDisplay)
                val startIdx = expectedDisplay.indexOf("夸克网盘")
                val box = layout.getBoundingBox(startIdx + 1)
                val tapPoint = Offset(
                    x = textNode.boundsInRoot.left + box.center.x,
                    y = textNode.boundsInRoot.top + box.center.y,
                )
                scene.pointerDown(tapPoint)
                scene.pointerUp(tapPoint)
                assertEquals(listOf("https://pan.quark.cn/s/dd0f1ca48b83"), openedUrls)
            }
        }
    }

    @Test
    fun plainMessageOrOnlyUnsafeLinksHidesQuickLinkSection() {
        val plainInfo = RemoteUpdateInfo(
            versionCode = 2,
            versionName = "v2.0",
            title = "发现新版本",
            message = "纯文本更新说明，没有额外链接。",
            videoUrl = "https://space.bilibili.com/1366321010",
        )
        val unsafeOnlyInfo = RemoteUpdateInfo(
            versionCode = 2,
            versionName = "v2.0",
            title = "发现新版本",
            message = "纯文本更新说明。",
            links = listOf(UpdateLink("危险脚本", "javascript:alert(1)")),
        )
        for (info in listOf(plainInfo, unsafeOnlyInfo)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(640, 420), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        UpdateDialog(updateInfo = info, onDismiss = {})
                    }
                }.use { scene ->
                    scene.render()
                    val allTexts = collectTexts(scene)
                    assertFalse("Should hide '相关链接' when no valid extra links exist", "相关链接" in allTexts)
                }
            }
        }
    }

    @Test
    fun forceUpdateHidesDismissButtonAndKeepsDialogOpenAfterPrimaryClick() {
        val openedUrls = mutableListOf<String>()
        var dismissed = 0
        val info = RemoteUpdateInfo(
            versionCode = 5,
            versionName = "v2.5",
            title = "重要更新",
            message = "请升级至最新版。",
            downloadUrl = "https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v2.5",
            forceUpdate = true,
        )
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(640, 420), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    UpdateDialog(
                        updateInfo = info,
                        onDismiss = { dismissed++ },
                        onOpenUrl = { openedUrls += it },
                    )
                }
            }.use { scene ->
                scene.render()
                val allTexts = collectTexts(scene)
                assertFalse("Force update must hide '稍后提醒'", "稍后提醒" in allTexts)
                scene.click("前往下载新版本")
                assertEquals(listOf("https://github.com/xzmliuxigua/melocap-desktop/releases/tag/v2.5"), openedUrls)
                assertEquals("Force update must not auto-dismiss", 0, dismissed)
            }
        }
    }

    @Test
    fun longMessageWithFourLinksRendersUnclippedInSmallAndMinWindow() {
        val longMessage = buildString {
            repeat(24) { idx ->
                append("更新条目 ").append(idx + 1).append("：优化录制稳定性、弹幕同步与多画面监控性能\n")
            }
            append(v2Message)
        }
        val info = RemoteUpdateInfo(
            versionCode = 4,
            versionName = "v2.2",
            title = "发现新版本",
            message = longMessage,
            videoUrl = "https://space.bilibili.com/1366321010",
        )
        for (dark in listOf(false, true)) {
            val openedUrls = mutableListOf<String>()
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(640, 520), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        UpdateDialog(
                            updateInfo = info,
                            onDismiss = {},
                            onOpenUrl = { openedUrls += it },
                        )
                    }
                }.use { scene ->
                    scene.render()
                    val allTexts = collectTexts(scene)
                    assertTrue("Expected '相关链接' in dark=$dark", "相关链接" in allTexts)
                    for (label in listOf("相关链接", "开源", "夸克", "百度", "B站", "去看看新视频")) {
                        val node = scene.semanticsNodes().first {
                            it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { t -> t.text } == label
                        }
                        assertTrue("'$label' should have visible height in dark=$dark: ${node.boundsInRoot}", node.boundsInRoot.height > 8f)
                        assertTrue("'$label' should not clip past 520px in dark=$dark: ${node.boundsInRoot}", node.boundsInRoot.bottom <= 520f)
                    }
                    scene.click("夸克")
                    assertEquals(listOf("https://pan.quark.cn/s/dd0f1ca48b83"), openedUrls)
                }
            }
        }
    }

    private fun collectTexts(scene: TypographyScene): Set<String> =
        scene.semanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .map { it.text }
            .toSet()
}
