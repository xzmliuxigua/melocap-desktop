package com.liverec.desktop.danmaku

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.projectSliceDanmakuItems
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.formatDanmakuStyleBrief
import com.liverec.desktop.postprocess.DanmakuBurnStrategy
import com.liverec.desktop.postprocess.DanmakuBurnWorker
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import com.liverec.desktop.postprocess.DanmakuOverlaySpec
import com.liverec.desktop.postprocess.hasSelectedDanmaku
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.DanmakuChatOverlay
import com.liverec.desktop.ui.editing.DanmakuControlPanel
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.swing.SwingUtilities
import kotlin.math.abs

class DanmakuChatStreamTest {

    @Test
    fun `DanmakuStyleConfig 与 ConfigTransfer 保留右侧聊天流字段并兼容旧版导出`() {
        val chatStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.32f,
            chatShowUser = false,
            chatFadeTop = false,
            fontScale = 1.25f,
            opacity = 0.90f,
        )
        val cfg = MonitorConfig(danmakuStyle = chatStyle)
        val encoded = JSONObject(ConfigCodec.encodeConfig(cfg).toString())
        val decoded = ConfigCodec.decodeConfig(encoded)
        assertEquals(chatStyle, decoded.danmakuStyle)

        val dirty = DanmakuStyleConfig(chatWidthRatio = 0.95f).sanitized()
        assertEquals(DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO, dirty.chatWidthRatio, 1e-4f)
        val nanWidth = DanmakuStyleConfig(chatWidthRatio = Float.NaN).sanitized()
        assertEquals(DanmakuStyleConfig.DEFAULT_CHAT_WIDTH_RATIO, nanWidth.chatWidthRatio, 1e-4f)

        // 导入只含旧字段的远端配置时，更新基础样式但保留本机聊天流模式与列宽等新增开关
        val incoming = ConfigTransfer.parse(
            JSONObject()
                .put("kind", ConfigTransfer.KIND)
                .put("version", ConfigTransfer.FORMAT_VERSION)
                .put(
                    "config",
                    JSONObject().put(
                        "danmakuStyle",
                        JSONObject()
                            .put("fontScale", 1.15)
                            .put("opacity", 0.75),
                    ),
                )
                .put("streamers", JSONArray())
                .toString(),
        )!!
        val merged = ConfigTransfer.applyImportedConfig(cfg, incoming)
        assertEquals(DanmakuDisplayMode.CHAT_STREAM, merged.danmakuStyle.displayMode)
        assertEquals(0.32f, merged.danmakuStyle.chatWidthRatio, 1e-4f)
        assertFalse(merged.danmakuStyle.chatShowUser)
        assertFalse(merged.danmakuStyle.chatFadeTop)
        assertEquals(1.15f, merged.danmakuStyle.fontScale, 1e-4f)
        assertEquals(0.75f, merged.danmakuStyle.opacity, 1e-4f)
    }

    @Test
    fun `PlaybackModel formatDanmakuStyleBrief 兼容传统滚动并格式化聊天流摘要`() {
        assertEquals(
            "字号 100% · 透明度 85% · 区域 80% · 速度 1.0x",
            formatDanmakuStyleBrief(DanmakuStyleConfig()),
        )
        assertEquals(
            "字号 100% · 透明度 85% · 区域 3/4 · 速度 1.0x",
            formatDanmakuStyleBrief(DanmakuStyleConfig(areaRatio = 0.75f)),
        )
        val chatStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.30f,
            fontScale = 1.25f,
            opacity = 0.90f,
        )
        assertEquals(
            "右侧聊天流 · 宽度 30% · 字号 125% · 透明度 90%",
            formatDanmakuStyleBrief(chatStyle),
        )
    }

    @Test
    fun `DanmakuChatLayout 几何尺寸、时间窗、渐隐与昵称隐藏规则正确`() {
        val style = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.25f,
            areaRatio = 0.75f,
            speedFactor = 1.0f,
            chatFadeTop = true,
        )
        val mFade = DanmakuChatLayout.metricsFor(0f, 0f, 1920f, 1080f, style)
        assertTrue("聊天流应贴靠画面右侧", mFade.panelRight in 1840f..1915f)
        assertEquals(1920f * 0.25f, mFade.columnWidth, 2f)
        assertTrue("开启顶部渐隐时渐隐高度应大于 0", mFade.fadeHeightPx > 40f)

        val mNoFade = DanmakuChatLayout.metricsFor(0f, 0f, 1920f, 1080f, style.copy(chatFadeTop = false))
        assertEquals(0f, mNoFade.fadeHeightPx, 1e-4f)

        assertEquals(0f, DanmakuChatLayout.fadeAlphaForY(10f, 40f, panelTop = 100f, fadeHeight = 120f), 1e-4f)
        val midAlpha = DanmakuChatLayout.fadeAlphaForY(110f, 150f, panelTop = 100f, fadeHeight = 120f)
        assertTrue("顶部渐隐区内透明度应在 (0, 1) 之间：$midAlpha", midAlpha > 0f && midAlpha < 1f)
        assertEquals(1f, DanmakuChatLayout.fadeAlphaForY(240f, 280f, panelTop = 100f, fadeHeight = 120f), 1e-4f)

        val normal = DanmakuItem(atMillis = 1_000L, text = "这波配合可以", user = "阿狸", uid = 42L)
        val masked = DanmakuItem(atMillis = 2_000L, text = "匿名打码测试", user = "***", uid = 0L)
        val collapsed = DanmakuItem(atMillis = 3_000L, text = "666 (x15)", user = "阿狸", uid = 42L)
        val gift = DanmakuItem(
            atMillis = 4_000L,
            text = "牛哇×1",
            user = "金主",
            uid = 88L,
            kind = DanmakuKind.GIFT,
            gift = GiftMeta(giftName = "牛哇", count = 1, coinType = "gold", totalCoin = 10_000),
            price = 10,
        )
        val sc = DanmakuItem(
            atMillis = 5_000L,
            text = "醒目留言留左下",
            user = "富哥",
            uid = 99L,
            kind = DanmakuKind.SUPER_CHAT,
            price = 50,
            holdMillis = 60_000L,
        )

        assertEquals("阿狸", DanmakuChatLayout.resolveChatUserDisplay(normal))
        assertNull("纯星号打码昵称应隐藏", DanmakuChatLayout.resolveChatUserDisplay(masked))
        assertNull("折叠 (xN) 汇总弹幕应隐藏单人昵称", DanmakuChatLayout.resolveChatUserDisplay(collapsed))
        assertEquals(
            DanmakuChatLayout.userColorArgbFor(normal),
            DanmakuChatLayout.userColorArgbFor(normal.copy(text = "另一条弹幕")),
        )

        val prepared = DanmakuChatLayout.prepareChatStreamItems(
            items = listOf(sc, gift, normal),
            includeNormal = true,
            includeGifts = true,
            sessionPlatform = PlatformId.BILIBILI,
        )
        assertFalse("SC 不得混入右侧聊天流", sc in prepared)
        assertTrue("普通聊天应进入聊天流", normal in prepared)
        assertTrue("礼物应内联进入聊天流", gift in prepared)
        assertEquals(listOf(normal.atMillis, gift.atMillis), prepared.map { it.atMillis })

        val window = DanmakuChatLayout.visibleChatWindow(prepared, nowMillis = 4_000L, windowMillis = 3_000L)
        assertEquals(listOf(gift), window)
    }

    @Test
    fun `DanmakuChatOverlay Compose 右侧渲染且切换显示昵称即时刷新`() {
        val items = listOf(
            DanmakuItem(atMillis = 1_500L, text = "主播太帅啦今天手感火热", user = "测试用户A", uid = 101L),
            DanmakuItem(
                atMillis = 2_000L,
                text = "摩天大楼×1",
                user = "礼物金主",
                uid = 202L,
                kind = DanmakuKind.GIFT,
                gift = GiftMeta(giftName = "摩天大楼", count = 1, coinType = "gold", totalCoin = 100_000),
                price = 100,
            ),
        )

        SwingUtilities.invokeAndWait {
            var showUser by mutableStateOf(true)
            TypographyScene(IntSize(640, 360), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                            DanmakuChatOverlay(
                                items = items,
                                playheadMsProvider = { 2_200L },
                                viewportRect = Rect(0f, 0f, 640f, 360f),
                                style = DanmakuStyleConfig(
                                    displayMode = DanmakuDisplayMode.CHAT_STREAM,
                                    chatWidthRatio = 0.28f,
                                    chatShowUser = showUser,
                                    chatFadeTop = true,
                                ),
                                sessionPlatform = PlatformId.BILIBILI,
                                includeGifts = true,
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                assertTrue(nodes.any { it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku_chat_overlay" })

                val imgWithUser = scene.snapshot()
                // 画面左半区保持黑色，右侧聊天区有亮色绘制像素
                var leftNonBlack = 0
                for (y in 40 until 320 step 8) {
                    for (x in 20 until 200 step 8) {
                        if ((imgWithUser.getRGB(x, y) and 0x00FFFFFF) != 0) leftNonBlack++
                    }
                }
                var rightNonBlack = 0
                for (y in 180 until 345 step 2) {
                    for (x in 440 until 625 step 2) {
                        if ((imgWithUser.getRGB(x, y) and 0x00FFFFFF) != 0) rightNonBlack++
                    }
                }
                assertEquals("左半画面不应绘制右侧聊天流像素", 0, leftNonBlack)
                assertTrue("右侧聊天流区域应渲染出消息像素，实际=$rightNonBlack", rightNonBlack > 40)

                // 关闭彩色昵称开关后，entryCache 必须失效并重绘（画面与带昵称版本存在可测差异）
                showUser = false
                scene.render()
                val imgNoUser = scene.snapshot()
                var diffPixels = 0
                for (y in 180 until 345 step 2) {
                    for (x in 440 until 625 step 2) {
                        if (imgWithUser.getRGB(x, y) != imgNoUser.getRGB(x, y)) diffPixels++
                    }
                }
                assertTrue("切换 chatShowUser=false 后聊天流应立即重排生效", diffPixels > 10)
            }
        }
    }

    @Test
    fun `DanmakuOverlaySpec、BurnWorker 分流与 Skia 聊天流硬压制全流程正确`() {
        val chatItem = DanmakuItem(atMillis = 1_500L, text = "这把稳了兄弟们", user = "水友甲", uid = 11L)
        val giftItem = DanmakuItem(
            atMillis = 2_000L,
            text = "小花花×1",
            user = "水友乙",
            uid = 22L,
            kind = DanmakuKind.GIFT,
            gift = GiftMeta(giftName = "小花花", count = 1, coinType = "gold", totalCoin = 10_000),
            price = 10,
        )
        val scItem = DanmakuItem(
            atMillis = 1_000L,
            text = "加油打call",
            user = "舰长丙",
            uid = 33L,
            kind = DanmakuKind.SUPER_CHAT,
            price = 30,
            holdMillis = 60_000L,
        )

        val chatStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.28f,
            areaRatio = 0.75f,
            chatShowUser = true,
            chatFadeTop = true,
        )

        val normalOnlySpec = DanmakuOverlaySpec(
            items = listOf(chatItem),
            includeNormal = true,
            includeSuperChat = false,
            includeGiftBanners = false,
            style = chatStyle,
        )
        assertTrue(normalOnlySpec.isChatStreamMode())
        assertTrue(normalOnlySpec.shouldUseSkiaOverlay())
        assertEquals(
            DanmakuBurnStrategy.SKIA,
            DanmakuBurnWorker.resolveBurnStrategy(normalOnlySpec, reliableDimensions = true, totalDurationMillis = 10_000L),
        )

        val giftOnlyChatSpec = DanmakuOverlaySpec(
            items = listOf(giftItem),
            includeNormal = false,
            includeSuperChat = false,
            includeGiftBanners = true,
            style = chatStyle,
            sessionPlatform = PlatformId.BILIBILI,
        )
        assertTrue(giftOnlyChatSpec.hasSelectedDanmaku())
        assertTrue(giftOnlyChatSpec.shouldUseSkiaOverlay())
        assertEquals(
            DanmakuBurnStrategy.SKIA,
            DanmakuBurnWorker.resolveBurnStrategy(giftOnlyChatSpec, reliableDimensions = true, totalDurationMillis = 10_000L),
        )

        DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = listOf(chatItem, giftItem, scItem),
            emoteImages = emptyMap(),
            includeNormal = true,
            includeSuperChat = true,
            style = chatStyle,
            includeGiftBanners = true,
            sessionPlatform = PlatformId.BILIBILI,
            preloadMissingScAvatars = false,
        ).use { renderer ->
            assertEquals(360, renderer.overlayHeight)
            assertFalse("首帧未到首条弹幕时间应返回透明帧", renderer.renderFrame(0L))

            val firstPass = renderer.snapshotPixels(2_200L)
            var topLeftNonZero = 0
            for (y in 0 until 120 step 4) {
                for (x in 0 until 220 step 4) {
                    val alpha = (firstPass[(y * 640 + x) * 4 + 3].toInt() and 0xFF)
                    if (alpha > 0) topLeftNonZero++
                }
            }
            assertEquals("聊天流模式下左上传统滚动区应为空", 0, topLeftNonZero)

            var bottomRightNonZero = 0
            for (y in 180 until 350 step 2) {
                for (x in 440 until 625 step 2) {
                    val alpha = (firstPass[(y * 640 + x) * 4 + 3].toInt() and 0xFF)
                    if (alpha > 0) bottomRightNonZero++
                }
            }
            assertTrue("Skia 压制应将聊天流及礼物绘制在右侧区域：$bottomRightNonZero", bottomRightNonZero > 50)

            var bottomLeftScNonZero = 0
            for (y in 200 until 350 step 4) {
                for (x in 8 until 220 step 4) {
                    val alpha = (firstPass[(y * 640 + x) * 4 + 3].toInt() and 0xFF)
                    if (alpha > 0) bottomLeftScNonZero++
                }
            }
            assertTrue("SC 卡片仍应绘制在左下角：$bottomLeftScNonZero", bottomLeftScNonZero > 40)

            renderer.resetForReplay()
            val replayPass = renderer.snapshotPixels(2_200L)
            assertEquals(firstPass.size, replayPass.size)
            assertTrue("resetForReplay 后同时间戳重渲染结果应一致", firstPass.contentEquals(replayPass))
        }
    }

    @Test
    fun `DanmakuControlPanel 支持在传统滚动与右侧聊天流间切换并展示专属选项`() {
        val observed = ArrayList<DanmakuStyleConfig>()
        SwingUtilities.invokeAndWait {
            var style by mutableStateOf(DanmakuStyleConfig())
            TypographyScene(IntSize(420, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        DanmakuControlPanel(
                            style = style,
                            filter = DanmakuFilterConfig(),
                            onStyleChange = { next ->
                                observed += next
                                style = next
                            },
                            onFilterChange = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render()
                assertFalse(
                    "初始传统滚动模式下不应展示列宽滑块",
                    scene.semanticsNodes().any {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "editor-danmaku-chat-width-slider"
                    },
                )

                val chatBtn = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "editor-danmaku-mode-chat_stream"
                }
                scene.pointerTap(chatBtn.boundsInRoot.center)
                scene.render()

                assertTrue(observed.any { it.displayMode == DanmakuDisplayMode.CHAT_STREAM })
                val nodesAfter = scene.semanticsNodes()
                val tagsAfter = nodesAfter.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                val textsAfter = nodesAfter.flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                }
                assertTrue("editor-danmaku-chat-width-slider" in tagsAfter)
                assertTrue("editor-danmaku-chat-show-user" in tagsAfter)
                assertTrue("editor-danmaku-chat-fade-top" in tagsAfter)
                assertTrue("聊天流高度" in textsAfter)
                assertTrue("上推节奏" in textsAfter)
            }
        }
    }

    @Test
    fun `快剪聊天流切片按 24s 回溯窗口保留入点前消息与礼物`() {
        val windowMs = DanmakuChatLayout.windowMillisFor(1.0f)
        assertEquals(24_000L, windowMs)

        // 片段起点 30s..45s：入点前 18s（12s）的消息与礼物若按传统 8s 滚动窗口会被丢掉，按聊天流 24s 窗口应保留
        val msg20sBefore = DanmakuItem(atMillis = 10_000L, text = "前18秒聊条在屏", user = "甲", uid = 1L)
        val msgExpired = DanmakuItem(atMillis = 5_000L, text = "超过24秒已离开窗口", user = "甲", uid = 1L)
        val slicedChat = EditingExportController.sliceDanmakuForQuickClip(
            danmaku = listOf(msgExpired, msg20sBefore),
            startMs = 30_000L,
            endMs = 45_000L,
            includeNormal = true,
            includeSuperChat = true,
            travelMillis = windowMs,
            sessionPlatform = PlatformId.BILIBILI,
        )
        assertEquals(listOf("前18秒聊条在屏"), slicedChat.map { it.text })
        assertEquals(-20_000L, slicedChat.single().atMillis)

        val gift18sBefore = DanmakuItem(
            atMillis = 12_000L,
            text = "小花花×1",
            user = "金主",
            uid = 2L,
            kind = DanmakuKind.GIFT,
            gift = GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, giftName = "小花花", count = 1, totalCoin = 1000),
            price = 1,
        )
        val slicedGifts = EditingExportController.sliceChatStreamGiftsForQuickClip(
            items = listOf(gift18sBefore),
            startMs = 30_000L,
            endMs = 45_000L,
            windowMillis = windowMs,
        )
        assertEquals(1, slicedGifts.size)
        assertEquals(-18_000L, slicedGifts.single().atMillis)
        val visibleAtClipStart = DanmakuChatLayout.visibleChatWindow(
            sortedItems = (slicedChat + slicedGifts).sortedBy { it.atMillis },
            nowMillis = 0L,
            windowMillis = windowMs,
        )
        assertEquals(2, visibleAtClipStart.size)
    }

    @Test
    fun `剪辑工作台投影开启 includeGiftBanners 时 B站礼物进入聊天流且不误进传统滚动层`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("chat-stream-gift-proj").toFile()
        try {
            val sessionDir = File(tempRoot, "bili-session").apply { mkdirs() }
            val videoFile = File(sessionDir, "session.mp4").apply { writeBytes(ByteArray(8)) }
            SessionMetaStore.write(
                sessionDir,
                SessionMeta(
                    platform = PlatformId.BILIBILI,
                    roomId = "1001",
                    startedAtMillis = 1_000L,
                ),
            )
            val normalItem = DanmakuItem(atMillis = 2_000L, text = "正常聊天", user = "乙", uid = 7L)
            val giftItem = DanmakuItem(
                atMillis = 3_000L,
                text = "小心心×1",
                user = "丙",
                uid = 8L,
                kind = DanmakuKind.GIFT,
                gift = GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, giftName = "小心心", count = 1, totalCoin = 100),
                price = 0,
            )

            val projected = projectSliceDanmakuItems(
                slices = listOf(ExportSlice(file = videoFile, inMillis = 0L, outMillis = 10_000L, atMillis = 0L)),
                sessionDirOf = { sessionDir },
                reader = { listOf(normalItem, giftItem) },
                durationOf = { 10_000L },
                includeNormal = true,
                includeSuperChat = true,
                includeGiftBanners = true,
            )
            val chatStreamItems = DanmakuChatLayout.prepareChatStreamItems(
                items = projected,
                includeNormal = true,
                includeGifts = true,
            )
            val scrollingItems = projected.filter {
                it.kind != DanmakuKind.SUPER_CHAT && it.text.isNotEmpty() && !it.isGiftBannerEvent()
            }
            assertEquals(listOf("正常聊天", "小心心×1"), chatStreamItems.map { it.text })
            assertEquals(listOf("正常聊天"), scrollingItems.map { it.text })
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
