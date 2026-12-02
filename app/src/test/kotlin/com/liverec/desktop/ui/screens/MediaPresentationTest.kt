package com.liverec.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.RoomGroup
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.typographyCaptureName
import com.liverec.desktop.ui.components.DesktopModalDialog
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.MediaListItem
import com.liverec.desktop.ui.components.MediaLoadPanel
import com.liverec.desktop.ui.components.MediaThumbnailPlaceholder
import com.liverec.desktop.ui.components.ModalBlurTracker
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import javax.swing.SwingUtilities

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

    @Test fun `room group cards render equal-height 2-column fused avatar showcase`() {
        val now = 1_795_510_000_000L
        val summary1 = SessionSummary(
            dir = File("synthetic/bilibili_23197314/session1"),
            platformKey = "bilibili",
            roomId = "23197314",
            startedAtMillis = now - 3_600_000L,
            lastModifiedMillis = now,
            segmentCount = 2,
            totalBytes = 4_200_000_000L,
            occupiedBytes = 4_300_000_000L,
            mp4Bytes = 4_200_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23197314",
                startedAtMillis = now - 3_600_000L,
                roomTitle = "【2K 90帧】已经完全融入这座城市！",
                displayName = "飞天狙想要努力变胖",
                videoDurationMillis = 5_910_000L,
            ),
        )
        val summary2 = SessionSummary(
            dir = File("synthetic/bilibili_21919321/session1"),
            platformKey = "bilibili",
            roomId = "21919321",
            startedAtMillis = now - 86_400_000L,
            lastModifiedMillis = now - 84_000_000L,
            segmentCount = 1,
            totalBytes = 1_850_000_000L,
            occupiedBytes = 1_850_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "21919321",
                startedAtMillis = now - 86_400_000L,
                roomTitle = "来了 · 深夜歌回点歌台",
                displayName = "HiiroVTuber",
                videoDurationMillis = 3_240_000L,
            ),
        )
        val summary3 = SessionSummary(
            dir = File("synthetic/xiaohongshu_57052120219/session1"),
            platformKey = "xiaohongshu",
            roomId = "57052120219",
            startedAtMillis = now - 172_800_000L,
            lastModifiedMillis = now - 171_000_000L,
            segmentCount = 1,
            totalBytes = 52_500_000L,
            occupiedBytes = 52_500_000L,
            meta = SessionMeta(
                platform = PlatformId.XIAOHONGSHU,
                roomId = "57052120219",
                startedAtMillis = now - 172_800_000L,
                roomTitle = "江浙沪西高地高端直播间",
                displayName = "土狗也深情点师傅宠物西高地",
                videoDurationMillis = 95_000L,
            ),
        )
        val summary4 = SessionSummary(
            dir = File("synthetic/bilibili_23929781/session1"),
            platformKey = "bilibili",
            roomId = "23929781",
            startedAtMillis = now - 259_200_000L,
            lastModifiedMillis = now - 255_000_000L,
            segmentCount = 3,
            totalBytes = 2_450_000_000L,
            occupiedBytes = 2_480_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23929781",
                startedAtMillis = now - 259_200_000L,
                roomTitle = "我 吃 好 了",
                displayName = "罗太又破防了",
                videoDurationMillis = 1_655_000L,
            ),
        )

        val g1 = RoomGroup("bilibili:23197314", "bilibili", "23197314", listOf(summary1))
        val g2 = RoomGroup("bilibili:21919321", "bilibili", "21919321", listOf(summary2))
        val g3 = RoomGroup("xiaohongshu:57052120219", "xiaohongshu", "57052120219", listOf(summary3))
        val g4 = RoomGroup("bilibili:23929781", "bilibili", "23929781", listOf(summary4))
        val directory = mapOf(
            g1.key to RoomDirectory.Entry(summary1.meta?.roomTitle, "飞天狙想要努力变胖", fetchedAtMillis = now),
            g2.key to RoomDirectory.Entry(summary2.meta?.roomTitle, "HiiroVTuber", fetchedAtMillis = now),
            g3.key to RoomDirectory.Entry(summary3.meta?.roomTitle, "土狗也深情点师傅宠物西高地", fetchedAtMillis = now),
            g4.key to RoomDirectory.Entry(summary4.meta?.roomTitle, "罗太又破防了", fetchedAtMillis = now),
        )
        val avatar1 = loadPreviewAvatarOrFallback("feitianju.jpg", 0xFF3E6BA8.toInt())
        val avatar2 = loadPreviewAvatarOrFallback("hiiro.jpg", 0xFFE58A9D.toInt())
        val avatar4 = loadPreviewAvatarOrFallback("luotai.jpg", 0xFF5A6B5D.toInt())

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(960, 380), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Column(
                            modifier = Modifier.fillMaxSize().background(AppleColors.WindowBackground).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RoomGroupRow(
                                    group = g1,
                                    directory = directory,
                                    isLive = true,
                                    isKeepForever = true,
                                    onClick = {},
                                    onInspectLatestDanmaku = {},
                                    allowMotion = false,
                                    allowDiskAvatarLookup = false,
                                    previewBitmap = avatar1,
                                    modifier = Modifier.weight(1f),
                                )
                                RoomGroupRow(
                                    group = g2,
                                    directory = directory,
                                    isLive = false,
                                    isKeepForever = false,
                                    onClick = {},
                                    onInspectLatestDanmaku = {},
                                    allowMotion = false,
                                    allowDiskAvatarLookup = false,
                                    previewBitmap = avatar2,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RoomGroupRow(
                                    group = g3,
                                    directory = directory,
                                    isLive = false,
                                    isKeepForever = false,
                                    onClick = {},
                                    onInspectLatestDanmaku = {},
                                    allowMotion = false,
                                    allowDiskAvatarLookup = false,
                                    previewBitmap = null,
                                    modifier = Modifier.weight(1f),
                                )
                                RoomGroupRow(
                                    group = g4,
                                    directory = directory,
                                    isLive = false,
                                    isKeepForever = false,
                                    onClick = {},
                                    onInspectLatestDanmaku = {},
                                    allowMotion = false,
                                    allowDiskAvatarLookup = false,
                                    previewBitmap = avatar4,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val heights = listOf(g1.key, g2.key, g3.key, g4.key).map { key ->
                        scene.semanticsNodes()
                            .single { it.config.getOrNull(SemanticsProperties.TestTag) == "library-room-card:$key" }
                            .size.height
                    }.distinct()
                    assertEquals("All 2-column library room cards must have uniform fixed height", 1, heights.size)
                    scene.capture(if (dark) "library-rooms-dark.png" else "library-rooms-light.png")
                }
            }
        }
    }

    @Test fun `session detail sheet renders frosted floating card over blurred backdrop`() {
        val now = 1_795_510_000_000L
        val summary = SessionSummary(
            dir = File("synthetic/bilibili_23197314/session_detail"),
            platformKey = "bilibili",
            roomId = "23197314",
            startedAtMillis = now - 3_600_000L,
            lastModifiedMillis = now,
            segmentCount = 1,
            totalBytes = 234_000_000L,
            occupiedBytes = 246_000_000L,
            mp4Bytes = 234_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23197314",
                startedAtMillis = now - 3_600_000L,
                roomTitle = "18点国际训练赛，试训Estar首发！",
                displayName = "飞天狙想要努力变胖",
                videoDurationMillis = 1_520_000L,
            ),
        )
        val group = RoomGroup("bilibili:23197314", "bilibili", "23197314", listOf(summary))
        val directory = mapOf(
            group.key to RoomDirectory.Entry(summary.meta?.roomTitle, "飞天狙想要努力变胖", fetchedAtMillis = now),
            summary.dir.absolutePath to RoomDirectory.Entry(summary.meta?.roomTitle, "飞天狙想要努力变胖", fetchedAtMillis = now),
        )
        val avatar = loadPreviewAvatarOrFallback("feitianju.jpg", 0xFF3E6BA8.toInt())
        val cover = createSyntheticCoverBitmap()

        for (dark in listOf(false, true)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(960, 620), 1f) {
                    LiveRecDesktopTheme(dark) {
                        Box(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            // 模拟媒体库底层网格触发微虚化
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(10.dp, BlurredEdgeTreatment.Unbounded)
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    RoomGroupRow(
                                        group = group,
                                        directory = directory,
                                        isLive = true,
                                        isKeepForever = true,
                                        onClick = {},
                                        onInspectLatestDanmaku = {},
                                        allowMotion = false,
                                        allowDiskAvatarLookup = false,
                                        previewBitmap = avatar,
                                        modifier = Modifier.weight(1f),
                                    )
                                    RoomGroupRow(
                                        group = group.copy(key = "bilibili:21919321", roomId = "21919321"),
                                        directory = directory,
                                        isLive = false,
                                        onClick = {},
                                        onInspectLatestDanmaku = {},
                                        allowMotion = false,
                                        allowDiskAvatarLookup = false,
                                        previewBitmap = null,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            SessionDetailSheet(
                                summary = summary,
                                directory = directory,
                                onDismiss = {},
                                onPlay = {},
                                onOpenFolder = {},
                                onInspectDanmaku = {},
                                onOpenClipDialog = {},
                                onRemuxMp4 = {},
                                onRemuxMkv = {},
                                onBurnDanmaku = {},
                                onOpenProperties = {},
                                onOpenExternal = {},
                                onDelete = {},
                                isKeepForever = true,
                                previewBitmap = cover,
                                hasDanmakuOverride = true,
                                existingClipsOverride = 2,
                                allowMotion = false,
                            )
                        }
                    }
                }.use { scene ->
                    scene.render()
                    scene.capture(if (dark) "library-detail-blur-dark.png" else "library-detail-blur-light.png")
                    listOf("播放", "外部播放器", "打开目录", "删除本场", "检视弹幕", "高光切片", "无损转 MP4", "语音字幕", "开始时间", "分段", "录制大小", "目录占用", "1 段").forEach { label ->
                        val layout = scene.layout(label)
                        val diag = "label='$label' size=${layout.size} intrinsic=${layout.multiParagraph.maxIntrinsicWidth} ellipsized=${layout.isLineEllipsized(0)}"
                        assertTrue(diag, layout.size.width > 0)
                        assertFalse(diag, layout.isLineEllipsized(0))
                        assertTrue(diag, layout.size.width + 1 >= layout.multiParagraph.maxIntrinsicWidth)
                    }
                }
            }
        }
    }

    private fun loadPreviewAvatarOrFallback(fileName: String, argbBg: Int): ImageBitmap {
        val cached = File(
            "C:/Users/xzm/.gemini/antigravity/brain/4d745f7f-834e-46af-8b32-bc47f378eddf/preview-avatars",
            fileName,
        )
        if (cached.isFile && cached.length() > 0L) {
            runCatching {
                SkiaImage.makeFromEncoded(cached.readBytes()).toComposeImageBitmap()
            }.getOrNull()?.let { return it }
        }
        return createSyntheticPortraitBitmap(argbBg)
    }

    private fun createSyntheticPortraitBitmap(argbAccent: Int): ImageBitmap {
        val w = 64
        val h = 64
        val b = argbAccent and 0xFF
        val g = (argbAccent ushr 8) and 0xFF
        val r = (argbAccent ushr 16) and 0xFF
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val inSubject = x in 12..52 && y in 10..54
                bytes[idx] = (if (inSubject) b else 245).toByte()
                bytes[idx + 1] = (if (inSubject) g else 247).toByte()
                bytes[idx + 2] = (if (inSubject) r else 250).toByte()
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }

    private fun createSyntheticCoverBitmap(): ImageBitmap {
        val w = 160
        val h = 90
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val stripe = ((x + y) / 14) % 2 == 0
                bytes[idx] = (if (stripe) 64 else 38).toByte()      // B
                bytes[idx + 1] = (if (stripe) 142 else 88).toByte() // G
                bytes[idx + 2] = (if (stripe) 48 else 28).toByte()  // R
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }

    @Test fun `session detail sheet does not activate ancestor modal blur tracker and dialog stays sharp`() {
        val now = 1_795_510_000_000L
        val summary = SessionSummary(
            dir = File("synthetic/bilibili_23197314/session_detail_noblur"),
            platformKey = "bilibili",
            roomId = "23197314",
            startedAtMillis = now - 3_600_000L,
            lastModifiedMillis = now,
            segmentCount = 1,
            totalBytes = 123_000_000L,
            occupiedBytes = 123_000_000L,
            mp4Bytes = 123_000_000L,
            meta = SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23197314",
                startedAtMillis = now - 3_600_000L,
                roomTitle = "详情无自虚化验证",
                displayName = "飞天狙想要努力变胖",
                videoDurationMillis = 600_000L,
            ),
        )
        val directory = mapOf(
            "bilibili:23197314" to RoomDirectory.Entry(summary.meta?.roomTitle, "飞天狙想要努力变胖", fetchedAtMillis = now),
        )

        var observedTrackerCount = -1
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(800, 600), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    val tracker = remember { ModalBlurTracker() }
                    CompositionLocalProvider(LocalModalBlurTracker provides tracker) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (tracker.activeCount > 0) {
                                        Modifier.blur(9.dp, BlurredEdgeTreatment.Unbounded)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            SessionDetailSheet(
                                summary = summary,
                                directory = directory,
                                onDismiss = {},
                                onPlay = {},
                                onOpenFolder = {},
                                onInspectDanmaku = {},
                                onOpenClipDialog = {},
                                onRemuxMp4 = {},
                                onRemuxMkv = {},
                                onBurnDanmaku = {},
                                onOpenProperties = {},
                                onOpenExternal = {},
                                onDelete = {},
                                hasDanmakuOverride = false,
                                existingClipsOverride = 0,
                                allowMotion = false,
                            )
                        }
                        observedTrackerCount = tracker.activeCount
                    }
                }
            }.use { scene ->
                scene.render()
            }
        }
        assertEquals(
            "SessionDetailSheet is an inline overlay inside MainWindow and must not activate ModalBlurTracker",
            0,
            observedTrackerCount,
        )

        // 2. Verify Dialog-based DesktopModalDialog placed INSIDE an ancestor Modifier.blur(9.dp)
        //    activates the tracker (1) while keeping its own rendered pixels crisp & unblurred.
        var dialogTrackerCount = -1
        lateinit var img: java.awt.image.BufferedImage
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(420, 320), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    val tracker = remember { ModalBlurTracker() }
                    CompositionLocalProvider(LocalModalBlurTracker provides tracker) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .then(
                                    if (tracker.activeCount > 0) {
                                        Modifier.blur(9.dp, BlurredEdgeTreatment.Unbounded)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            DesktopModalDialog(
                                onDismissRequest = {},
                                title = null,
                                showCloseButton = false,
                                width = 260.dp,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(80.dp)
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .background(Color(0xFF00FF00)),
                                    )
                                }
                            }
                        }
                        dialogTrackerCount = tracker.activeCount
                    }
                }
            }.use { scene ->
                scene.render()
                img = scene.snapshot()
            }
        }
        assertEquals("DesktopModalDialog should increment ModalBlurTracker", 1, dialogTrackerCount)

        // Check crispness of the 40x40 pure green square centered inside the 80dp black box:
        // Locate all bright green pixels (G > 200, R < 20, B < 20) and check left/right transition width.
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var midY = -1
        for (y in 0 until img.height) {
            for (x in 0 until img.width) {
                val rgb = img.getRGB(x, y)
                val r = (rgb ushr 16) and 0xFF
                val g = (rgb ushr 8) and 0xFF
                val b = rgb and 0xFF
                if (g > 200 && r < 20 && b < 20) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (midY == -1) midY = y
                }
            }
        }
        assertTrue("Green test square should be visible inside DesktopModalDialog (minX=$minX, maxX=$maxX)", maxX - minX >= 35)
        val probeY = (midY + 20).coerceAtMost(img.height - 1)
        val outsideLeftG = (img.getRGB((minX - 3).coerceAtLeast(0), probeY) ushr 8) and 0xFF
        val outsideRightG = (img.getRGB((maxX + 3).coerceAtMost(img.width - 1), probeY) ushr 8) and 0xFF
        assertTrue(
            "DesktopModalDialog must stay sharp and not inherit ancestor blur (outsideLeftG=$outsideLeftG, outsideRightG=$outsideRightG)",
            outsideLeftG <= 5 && outsideRightG <= 5,
        )
    }

    @Test fun `session detail sheet real pointer clicks trigger play button without canceling tap and block card click-through`() {
        val now = 1_795_510_000_000L
        val summary = SessionSummary(
            dir = File("synthetic/douyin_241573122489/session_click_test"),
            platformKey = "douyin",
            roomId = "241573122489",
            startedAtMillis = now - 60_000L,
            lastModifiedMillis = now,
            segmentCount = 1,
            totalBytes = 8_060_651L,
            occupiedBytes = 8_180_000L,
            meta = SessionMeta(
                platform = PlatformId.DOUYIN,
                roomId = "241573122489",
                startedAtMillis = now - 60_000L,
                roomTitle = "无能的名（三角洲行动）",
                displayName = "无能的名（三角洲行动）",
            ),
        )
        var playClicks = 0
        var dismissClicks = 0
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(960, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    SessionDetailSheet(
                        summary = summary,
                        directory = emptyMap(),
                        onDismiss = { dismissClicks++ },
                        onPlay = { playClicks++ },
                        onOpenFolder = {},
                        onInspectDanmaku = {},
                        onOpenClipDialog = {},
                        onRemuxMp4 = {},
                        onRemuxMkv = {},
                        onBurnDanmaku = {},
                        onOpenProperties = {},
                        onOpenExternal = {},
                        onDelete = {},
                        hasDanmakuOverride = true,
                        existingClipsOverride = 0,
                        allowMotion = false,
                    )
                }
            }.use { scene ->
                scene.render()
                val playNode = scene.semanticsNodes().first { n ->
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "播放" }
                }
                val playCenter = playNode.boundsInRoot.center

                // 1. 真实鼠标按下+抬起点击「播放」按钮 -> 必须触发 onPlay 且不穿透关闭弹窗
                scene.pointerTap(playCenter)
                assertEquals("真实鼠标点击详情页「播放」按钮必须触发 onPlay", 1, playClicks)
                assertEquals("点击按钮不得触发底层遮罩关闭", 0, dismissClicks)

                // 2. 点击浮层卡片内部空白处 -> 不应穿透关闭弹窗
                val cardBlank = androidx.compose.ui.geometry.Offset(playCenter.x + 260f, playCenter.y - 45f)
                scene.pointerTap(cardBlank)
                assertEquals("点击卡片内部空白处不得穿透关闭弹窗", 0, dismissClicks)

                // 3. 点击卡片外部遮罩 -> 应正常关闭弹窗
                scene.pointerTap(androidx.compose.ui.geometry.Offset(12f, 12f))
                assertEquals("点击弹窗外遮罩应正常关闭详情页", 1, dismissClicks)
            }
        }
    }
}
