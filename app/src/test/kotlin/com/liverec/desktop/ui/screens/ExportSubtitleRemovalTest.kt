package com.liverec.desktop.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.TimeZone
import javax.swing.SwingUtilities

class ExportSubtitleRemovalTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `PlaybackRequest defaults allowSubtitleTools to true and ExportScreen sets false`() {
        val dummyVideo = temp.newFile("20261205_120000_测试主播.mp4").apply { writeBytes(ByteArray(32)) }
        val defaultReq = PlaybackRequest(
            files = listOf(dummyVideo),
            sessionDir = null,
            title = "默认播放",
        )
        assertTrue(defaultReq.allowSubtitleTools)
        assertTrue(defaultReq.atPosition(5_000L).allowSubtitleTools)

        val exportItem = ExportLibrary.Item(
            file = dummyVideo,
            atMillis = 1_764_907_200_000L,
            label = "测试主播",
        )
        val exportReq = playbackRequestOf(exportItem, TimeZone.getTimeZone("Asia/Shanghai"))
        assertFalse("导出作品播放请求应关闭字幕工具入口", exportReq.allowSubtitleTools)
        assertNull(exportReq.sessionDir)
        assertFalse("快速切片派生请求应保留 allowSubtitleTools = false", exportReq.copy(isClipping = true).allowSubtitleTools)
    }

    @Test
    fun `LibraryScreen playbackRequestOf keeps allowSubtitleTools enabled`() {
        val sessionDir = temp.newFolder("bilibili_10086_session")
        File(sessionDir, "seg_000.flv").writeBytes(ByteArray(64))
        val summary = SessionSummary(
            dir = sessionDir,
            platformKey = "bilibili",
            roomId = "10086",
            startedAtMillis = 1_764_907_200_000L,
            lastModifiedMillis = 1_764_907_300_000L,
            segmentCount = 1,
            totalBytes = 64L,
            occupiedBytes = 64L,
        )

        val playReq = playbackRequestOf(summary)
        val clipReq = playbackRequestOf(summary, isClipping = true)
        assertTrue("录播媒体库播放应保留全部字幕工具", playReq.allowSubtitleTools)
        assertTrue("录播媒体库快速切片应保留全部字幕工具", clipReq.allowSubtitleTools)
    }

    @Test
    fun `ExportGridCard omits subtitle generation button while preserving CC badge and play request`() {
        val video = temp.newFile("20261205_120000_成片示例.mp4").apply { writeBytes(ByteArray(64)) }
        val srt = File(video.parentFile, "${video.nameWithoutExtension}.srt").apply {
            writeText("1\n00:00:00,000 --> 00:00:02,000\n历史字幕\n", Charsets.UTF_8)
        }
        val item = ExportLibrary.Item(
            file = video,
            atMillis = 1_764_907_200_000L,
            label = "成片示例",
        )
        val zone = TimeZone.getTimeZone("Asia/Shanghai")
        var playedReq: PlaybackRequest? = null

        for (hasSub in listOf(false, true)) {
            for (dark in listOf(false, true)) {
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(520, 420), 1f) {
                        LiveRecDesktopTheme(isDark = dark) {
                            val cache = mutableStateMapOf(
                                video.absolutePath to ExportMedia(thumbnail = null, durationMillis = 30_000L),
                            )
                            Box(Modifier.fillMaxSize()) {
                                Box(Modifier.width(420.dp)) {
                                    ExportGridCard(
                                        item = item,
                                        zone = zone,
                                        ffmpegPath = "ffmpeg",
                                        refreshKey = "0",
                                        mediaCache = cache,
                                        compact = false,
                                        hasSubtitle = hasSub,
                                        subtitleJob = null,
                                        onPlay = { playedReq = playbackRequestOf(item, zone) },
                                        onProperties = {},
                                        onOpenExternal = {},
                                        onDelete = {},
                                    )
                                }
                            }
                        }
                    }.use { scene ->
                        scene.render()
                        val texts = scene.semanticsNodes().flatMap { node ->
                            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                        }
                        assertFalse("导出卡片不应包含语音字幕按钮", texts.any { it.contains("语音字幕") })
                        assertTrue(texts.contains("外部播放器"))
                        assertTrue(texts.contains("视频属性"))
                        assertTrue(texts.contains("删除作品"))
                        if (hasSub) {
                            assertTrue("历史存在 .srt 时应保留 CC 徽标", texts.contains("CC"))
                        } else {
                            assertFalse(texts.contains("CC"))
                        }
                        val cardNode = scene.semanticsNodes().firstOrNull { node ->
                            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "成片示例" } &&
                                node.config.getOrNull(SemanticsActions.OnClick) != null
                        }
                        assertTrue(
                            "导出卡片应可点击发起播放",
                            cardNode?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true,
                        )
                    }
                }
            }
        }
        assertEquals(false, playedReq?.allowSubtitleTools)

        // 删除逻辑仍负责清理历史伴生 .srt
        val outcome = ExportLibrary.deleteItem(item, isSubtitleBusy = { false }, isExportBusy = { false })
        assertTrue(outcome.deleted)
        assertFalse(video.exists())
        assertFalse(srt.exists())
    }
}
