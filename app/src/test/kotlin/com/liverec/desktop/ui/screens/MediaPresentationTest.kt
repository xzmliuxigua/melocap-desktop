package com.liverec.desktop.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import com.liverec.desktop.ui.typographyCaptureName
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class MediaPresentationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `scan failure is never empty and loading precedes no matches`() {
        val error = IOException("无法读取目录")
        assertEquals(MediaLoadState.Error, mediaLoadState(false, error, 0, ""))
        assertEquals(MediaLoadState.Error, mediaLoadState(true, error, 8, "sample"))
        assertEquals(MediaLoadState.Loading, mediaLoadState(false, null, 0, "sample"))
        assertEquals(MediaLoadState.Empty, mediaLoadState(true, null, 0, "  "))
        assertEquals(MediaLoadState.NoMatch, mediaLoadState(true, null, 0, "中文尾部乙"))
        assertEquals(MediaLoadState.Ready, mediaLoadState(true, null, 1, "中文尾部乙"))
        assertEquals(MediaViewMode.List, toggleMediaView(MediaViewMode.Grid))
        assertEquals(MediaViewMode.Grid, toggleMediaView(MediaViewMode.List))
    }

    @Test fun `missing readable directory is empty but a file masquerading as the root is an error`() {
        requireReadableMediaDirectory(File(temp.root, "not-created-yet"))
        val directory = temp.newFolder("empty")
        requireReadableMediaDirectory(directory)
        val file = temp.newFile("not-a-directory")
        assertTrue(runCatching { requireReadableMediaDirectory(file) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { requireReadableMediaDirectory(File(file, "child")) }.exceptionOrNull() is IOException)
    }

    @Test fun `error and no-match panels expose different recoverable actions`() {
        var retries = 0
        var resets = 0
        forEachTypographyAppearance(719, 420, { dark ->
            LiveRecDesktopTheme(dark) {
                Surface(color = AppleColors.WindowBackground) {
                    Column {
                        MediaLoadPanel(MediaLoadState.Error, "录播", IOException("访问被拒绝：测试目录"),
                            onRetry = { retries++ }, onClear = { resets++ })
                    }
                }
            }
        }) { scene, _, _ ->
            scene.layout("无法读取录播")
            scene.layout("访问被拒绝：测试目录")
            scene.click("重试")
        }
        assertEquals(4, retries)
        assertEquals(0, resets)
        forEachTypographyAppearance(719, 420, { dark ->
            LiveRecDesktopTheme(dark) {
                MediaLoadPanel(MediaLoadState.NoMatch, "录播", null,
                    onRetry = { retries++ }, onClear = { resets++ })
            }
        }) { scene, _, _ -> scene.click("清除筛选") }
        assertEquals(4, retries)
        assertEquals(4, resets)
    }

    @Test fun `unavailable thumbnail is disclosed and retry belongs to that item`() {
        var retries = 0
        forEachTypographyAppearance(320, 160, { dark ->
            LiveRecDesktopTheme(dark) {
                MediaThumbnailPlaceholder(loading = false, onRetry = { retries++ }, modifier = Modifier.fillMaxSize())
            }
        }) { scene, _, _ ->
            scene.layout("缩略图不可用")
            scene.click("重试缩略图")
        }
        assertEquals(4, retries)
    }

    @Test fun `list item keeps full Chinese identity in semantics and routes actions to the selected item`() {
        val title = "合成样例仅尾部区分的长中文名称".repeat(3) + "乙"
        val calls = mutableListOf<String>()
        forEachTypographyAppearance(719, 170, { dark ->
            LiveRecDesktopTheme(dark) {
                MediaListItem(title, "合成验收字幕 / 非真实录播", "12:34 · 00:00:06 · 1 MB", null, false,
                    onPlay = { calls += "play:乙" }, onDetail = { calls += "detail:乙" },
                    onRetryThumbnail = { calls += "thumbnail:乙" })
            }
        }) { scene, dark, scale ->
            val nodes = scene.semanticsNodes()
            assertTrue(nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.any { it.text == title })
            assertTrue("Media action must expose the full item identity", nodes.any {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { name -> name.contains(title) } &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null
            })
            // The clickable entity intentionally merges its text children for accessibility.
            assertTrue(nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                .any { it.text == "12:34 · 00:00:06 · 1 MB" })
            assertTrue(scene.layout("详情").size.width > 0)
            scene.click("详情")
            scene.capture(typographyCaptureName("media-list-long-name", dark, scale))
        }
        assertEquals(List(4) { "detail:乙" }, calls)
    }

    @Test fun `drilled room cannot bypass the currently filtered room set`() {
        val a = com.liverec.desktop.ui.RoomGroup("bilibili:A", "bilibili", "A", emptyList())
        val b = com.liverec.desktop.ui.RoomGroup("douyin:B", "douyin", "B", emptyList())
        assertNull(resolveVisibleMediaRoom(a.key, listOf(b)))
        assertSame(b, resolveVisibleMediaRoom(b.key, listOf(b)))
        assertNull(resolveVisibleMediaRoom(a.key, emptyList()))
        // A failed scan keeps the last valid session list; a view switch does not replace it.
        assertSame(a, resolveVisibleMediaRoom(a.key, listOf(a, b)))
    }

    @Test fun `room card exposes stable full identity on the actionable node not just the avatar`() {
        val summary = com.liverec.desktop.recorder.SessionSummary(
            dir = File("synthetic/bilibili_424242/session"), platformKey = "bilibili", roomId = "424242",
            startedAtMillis = 1000L, lastModifiedMillis = 2000L, segmentCount = 1, totalBytes = 100L, occupiedBytes = 100L)
        val group = com.liverec.desktop.ui.RoomGroup("bilibili:424242", "bilibili", "424242", listOf(summary))
        var opened = 0
        forEachTypographyAppearance(719, 190, { dark ->
            LiveRecDesktopTheme(dark) { RoomGroupRow(group, emptyMap(), false, onClick = { opened++ }, onInspectLatestDanmaku = {}) }
        }) { scene, _, _ ->
            val node = scene.semanticsNodes().firstOrNull {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { name -> name.contains("房间 424242") } &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null
            }
            assertNotNull("Room card must expose its platform/room identity as its action label", node)
            assertTrue("Native bridge reads the first text, not contentDescription", node!!.config.getOrNull(SemanticsProperties.Text).orEmpty().firstOrNull()?.text?.contains("424242") == true)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
        }
        assertEquals(4, opened)
    }
}
