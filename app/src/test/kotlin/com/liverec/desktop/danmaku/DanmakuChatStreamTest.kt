package com.liverec.desktop.danmaku

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.danmaku.bilibili.BilibiliAvatarResolver
import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import com.liverec.desktop.danmaku.douyin.DouyinProtocol
import com.liverec.desktop.danmaku.douyu.DouyuProtocol
import com.liverec.desktop.danmaku.kuaishou.KuaishouGiftTracker
import com.liverec.desktop.danmaku.kuaishou.KuaishouProtocol
import com.liverec.desktop.danmaku.douyin.pbBytes
import com.liverec.desktop.danmaku.douyin.pbStr
import com.liverec.desktop.danmaku.douyin.pbVarint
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
import com.liverec.desktop.ui.components.DanmakuChatAdjustOverlay
import com.liverec.desktop.ui.components.DanmakuChatOverlay
import com.liverec.desktop.ui.editing.DanmakuControlPanel
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.runBlocking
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
            chatStyle = DanmakuChatStyle.BUBBLE,
        )
        assertEquals(
            "右侧聊天流 · 磨砂气泡 · 宽度 30% · 字号 125% · 透明度 90%",
            formatDanmakuStyleBrief(chatStyle),
        )
        assertEquals(
            "右侧聊天流 · 统一面板 · 宽度 30% · 字号 125% · 透明度 90%",
            formatDanmakuStyleBrief(chatStyle.copy(chatStyle = DanmakuChatStyle.PANEL)),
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

    @Test
    fun `chatPosX 与 chatPosY 序列化、旧版导入兼容与复位逻辑正确`() {
        val custom = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.46f,
            areaRatio = 0.55f,
            chatPosX = 0.0825f,
            chatPosY = 0.125f,
        )
        assertTrue(custom.hasCustomChatPosition)
        val cfg = MonitorConfig(danmakuStyle = custom)
        val encoded = JSONObject(ConfigCodec.encodeConfig(cfg).toString())
        val decoded = ConfigCodec.decodeConfig(encoded)
        assertEquals(custom, decoded.danmakuStyle)

        val dirty = DanmakuStyleConfig(chatPosX = 1.8f, chatPosY = Float.NaN).sanitized()
        assertEquals(1f, dirty.chatPosX!!, 1e-4f)
        assertNull(dirty.chatPosY)

        // 导入旧配置（不含 chatPosX / chatPosY）保留本机自定义坐标
        val legacyIncoming = ConfigTransfer.parse(
            JSONObject()
                .put("kind", ConfigTransfer.KIND)
                .put("version", ConfigTransfer.FORMAT_VERSION)
                .put(
                    "config",
                    JSONObject().put("danmakuStyle", JSONObject().put("fontScale", 1.2)),
                )
                .put("streamers", JSONArray())
                .toString(),
        )!!
        val mergedLegacy = ConfigTransfer.applyImportedConfig(cfg, legacyIncoming)
        assertEquals(0.0825f, mergedLegacy.danmakuStyle.chatPosX!!, 1e-4f)
        assertEquals(0.125f, mergedLegacy.danmakuStyle.chatPosY!!, 1e-4f)

        val reset = custom.resetChatLayout()
        assertFalse(reset.hasCustomChatPosition)
        assertNull(reset.chatPosX)
        assertNull(reset.chatPosY)
        assertEquals(DanmakuStyleConfig.DEFAULT_CHAT_WIDTH_RATIO, reset.chatWidthRatio, 1e-4f)
        assertEquals(DanmakuStyleConfig.DEFAULT_AREA_RATIO, reset.areaRatio, 1e-4f)

        // 新版导出恢复默认位置（显式 null）后导入已有自定义坐标的设备，必须正确清回默认位置
        val resetExportJson = ConfigTransfer.export(MonitorConfig(danmakuStyle = reset), emptyList(), 1_700_000_000_000L)
        val parsedReset = ConfigTransfer.parse(resetExportJson)!!
        val appliedReset = ConfigTransfer.applyImportedConfig(cfg, parsedReset)
        assertNull("新版显式 null 导出导入后应复位 chatPosX", appliedReset.danmakuStyle.chatPosX)
        assertNull("新版显式 null 导出导入后应复位 chatPosY", appliedReset.danmakuStyle.chatPosY)
    }

    @Test
    fun `DanmakuChatLayout 自定义坐标钳位、平移磁吸与 8 方向缩放对侧严格锚定`() {
        val baseStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.28f,
            areaRatio = 0.50f,
            chatPosX = 0.35f,
            chatPosY = 0.25f,
        )
        val start = DanmakuChatLayout.metricsFor(0f, 0f, 1920f, 1080f, baseStyle)
        assertEquals(1920f * 0.35f, start.panelLeft, 1.5f)
        assertEquals(1080f * 0.25f, start.panelTop, 1.5f)

        // 越界坐标自动钳位在视频画幅内，不溢出黑边
        val overflow = DanmakuChatLayout.metricsFor(
            0f,
            0f,
            1920f,
            1080f,
            baseStyle.copy(chatPosX = 0.99f, chatPosY = 0.99f),
        )
        assertTrue(overflow.panelRight <= 1920f)
        assertTrue(overflow.panelBottom <= 1080f)
        assertTrue(overflow.panelLeft >= 0f && overflow.panelTop >= 0f)

        // 平移与画幅水平居中轻磁吸（距离中线 <= 8px 时自动吸附）
        val centerLeft = (1920f - start.columnWidth) * 0.5f
        val movedToNearCenter = DanmakuChatLayout.applyDragMove(
            startMetrics = start,
            totalDxPx = (centerLeft - start.panelLeft) + 4f,
            totalDyPx = -60f,
            videoLeft = 0f,
            videoTop = 0f,
            videoWidth = 1920f,
            videoHeight = 1080f,
            style = baseStyle,
            snapPx = 8f,
        )
        val snappedMetrics = DanmakuChatLayout.metricsFor(0f, 0f, 1920f, 1080f, movedToNearCenter)
        assertEquals("靠近画幅中线应轻磁吸对齐", centerLeft, snappedMetrics.panelLeft, 1.5f)

        // 验证全部 8 个手柄：缩放时对侧边界严格保持不动
        val deltas = mapOf(
            ChatResizeHandle.LEFT to (-120f to 0f),
            ChatResizeHandle.RIGHT to (120f to 0f),
            ChatResizeHandle.TOP to (0f to -100f),
            ChatResizeHandle.BOTTOM to (0f to 100f),
            ChatResizeHandle.TOP_LEFT to (-100f to -80f),
            ChatResizeHandle.TOP_RIGHT to (100f to -80f),
            ChatResizeHandle.BOTTOM_LEFT to (-100f to 80f),
            ChatResizeHandle.BOTTOM_RIGHT to (100f to 80f),
        )
        deltas.forEach { (handle, pair) ->
            val (dx, dy) = pair
            val resized = DanmakuChatLayout.applyResizeHandle(
                handle = handle,
                startMetrics = start,
                totalDxPx = dx,
                totalDyPx = dy,
                videoLeft = 0f,
                videoTop = 0f,
                videoWidth = 1920f,
                videoHeight = 1080f,
                style = baseStyle,
            )
            val after = DanmakuChatLayout.metricsFor(0f, 0f, 1920f, 1080f, resized)
            val movesLeft = handle == ChatResizeHandle.LEFT || handle == ChatResizeHandle.TOP_LEFT || handle == ChatResizeHandle.BOTTOM_LEFT
            val movesRight = handle == ChatResizeHandle.RIGHT || handle == ChatResizeHandle.TOP_RIGHT || handle == ChatResizeHandle.BOTTOM_RIGHT
            val movesTop = handle == ChatResizeHandle.TOP || handle == ChatResizeHandle.TOP_LEFT || handle == ChatResizeHandle.TOP_RIGHT
            val movesBottom = handle == ChatResizeHandle.BOTTOM || handle == ChatResizeHandle.BOTTOM_LEFT || handle == ChatResizeHandle.BOTTOM_RIGHT

            if (movesLeft) {
                assertEquals("手柄 ${handle.id} 拖动左侧时右边界应锚定", start.panelRight, after.panelRight, 2.5f)
                assertTrue("手柄 ${handle.id} 向左拉宽后列宽应变大", after.columnWidth > start.columnWidth + 40f)
            }
            if (movesRight) {
                assertEquals("手柄 ${handle.id} 拖动右侧时左边界应锚定", start.panelLeft, after.panelLeft, 2.5f)
                assertTrue("手柄 ${handle.id} 向右拉宽后列宽应变大", after.columnWidth > start.columnWidth + 40f)
            }
            if (movesTop) {
                assertEquals("手柄 ${handle.id} 拖动顶侧时底边界应锚定", start.panelBottom, after.panelBottom, 2.5f)
                assertTrue("手柄 ${handle.id} 向上拉高后高度应变大", after.panelHeight > start.panelHeight + 40f)
            }
            if (movesBottom) {
                assertEquals("手柄 ${handle.id} 拖动底侧时顶边界应锚定", start.panelTop, after.panelTop, 2.5f)
                assertTrue("手柄 ${handle.id} 向下拉高后高度应变大", after.panelHeight > start.panelHeight + 40f)
            }
        }
    }

    @Test
    fun `DanmakuChatOverlay 空态示例与 DanmakuChatAdjustOverlay 拖拽移位缩放及防穿透正确`() {
        var bgClicks = 0
        var commits = 0
        var resets = 0
        var dones = 0
        var latestStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.28f,
            areaRatio = 0.55f,
        )

        SwingUtilities.invokeAndWait {
            var styleState by mutableStateOf(latestStyle)
            TypographyScene(IntSize(640, 360), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        val up = waitForUpOrCancellation()
                                        if (up != null && !up.isConsumed) bgClicks++
                                    }
                                },
                        ) {
                            DanmakuChatOverlay(
                                items = emptyList(),
                                playheadMsProvider = { 0L },
                                viewportRect = Rect(0f, 0f, 640f, 360f),
                                style = styleState,
                                showSampleWhenEmpty = true,
                            )
                            DanmakuChatAdjustOverlay(
                                viewportRect = Rect(0f, 0f, 640f, 360f),
                                style = styleState,
                                onStylePreview = { next ->
                                    styleState = next
                                    latestStyle = next
                                },
                                onStyleCommit = { next ->
                                    commits++
                                    styleState = next
                                    latestStyle = next
                                },
                                onReset = {
                                    resets++
                                    val r = styleState.resetChatLayout()
                                    styleState = r
                                    latestStyle = r
                                },
                                onDone = { dones++ },
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                // 1) 空列表开启 showSampleWhenEmpty 后仍能渲染出示例弹幕像素
                val snap = scene.snapshot()
                var sampleNonBlack = 0
                for (y in 180 until 345 step 2) {
                    for (x in 445 until 625 step 2) {
                        if ((snap.getRGB(x, y) and 0x00FFFFFF) != 0) sampleNonBlack++
                    }
                }
                assertTrue("调整态空弹幕时应渲染示例消息，实际非黑像素=$sampleNonBlack", sampleNonBlack > 40)

                // 2) 拖动主框向左上方平移并提交，且绝不穿透触发底层 bgClicks
                val boxNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-chat-adjust-box"
                }
                val startCenter = boxNode.boundsInRoot.center
                scene.pointerDown(startCenter)
                for (step in 1..6) {
                    scene.pointerMove(Offset(startCenter.x - step * 30f, startCenter.y - step * 10f), primaryPressed = true)
                    scene.render()
                }
                scene.pointerUp(Offset(startCenter.x - 180f, startCenter.y - 60f))
                scene.render()
                assertTrue("拖动平移后应写入自定义坐标", latestStyle.hasCustomChatPosition)
                assertTrue("向左拖动 180px 后 chatPosX 应明显左移，实际=${latestStyle.chatPosX}", (latestStyle.chatPosX ?: 1f) < 0.50f)
                assertEquals("拖拽松手后应触发 1 次 commit", 1, commits)
                assertEquals("拖拽框体绝不应穿透触发底层点击", 0, bgClicks)

                // 3) 拖动右下角手柄拉宽拉高
                val widthBefore = latestStyle.chatWidthRatio
                val heightBefore = latestStyle.areaRatio
                val brNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-chat-handle-bottom_right"
                }
                val brStart = brNode.boundsInRoot.center
                scene.pointerDown(brStart)
                for (step in 1..4) {
                    scene.pointerMove(Offset(brStart.x + step * 18f, brStart.y + step * 15f), primaryPressed = true)
                    scene.render()
                }
                scene.pointerUp(Offset(brStart.x + 72f, brStart.y + 60f))
                scene.render()
                assertTrue("拖右下角后列宽占比应变大：before=$widthBefore after=${latestStyle.chatWidthRatio}", latestStyle.chatWidthRatio > widthBefore + 0.04f)
                assertTrue("拖右下角后高度占比应变大：before=$heightBefore after=${latestStyle.areaRatio}", latestStyle.areaRatio > heightBefore + 0.04f)
                assertEquals(2, commits)
                assertEquals(0, bgClicks)

                // 4) 点击复位与完成按钮
                val resetBtn = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-chat-adjust-reset"
                }
                scene.pointerTap(resetBtn.boundsInRoot.center)
                scene.render()
                assertEquals(1, resets)
                assertFalse("点击恢复默认后自定义坐标应清空", latestStyle.hasCustomChatPosition)

                val doneBtn = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-chat-adjust-done"
                }
                scene.pointerTap(doneBtn.boundsInRoot.center)
                scene.render()
                assertEquals(1, dones)
                assertEquals(0, bgClicks)

                // 5) 点击画布空白区域仍可触发底层播控
                scene.pointerTap(Offset(40f, 180f))
                scene.render()
                assertEquals("画布空白区域单击应正常触发底层播控", 1, bgClicks)
            }
        }
    }

    @Test
    fun `Skia 硬压制按自定义 chatPosX 与 chatPosY 将聊天流绘制到左上自定义区`() {
        val chatItem = DanmakuItem(atMillis = 1_500L, text = "自定义左上区域压制测试", user = "测试君", uid = 55L)
        val customLeftTopStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.30f,
            areaRatio = 0.45f,
            chatPosX = 0.04f,
            chatPosY = 0.06f,
            chatShowUser = true,
            chatFadeTop = true,
        )

        DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = listOf(chatItem),
            emoteImages = emptyMap(),
            includeNormal = true,
            includeSuperChat = false,
            style = customLeftTopStyle,
            includeGiftBanners = false,
            preloadMissingScAvatars = false,
        ).use { renderer ->
            val pixels = renderer.snapshotPixels(2_200L)
            var leftTopNonZero = 0
            for (y in 20 until 195 step 2) {
                for (x in 20 until 230 step 2) {
                    if ((pixels[(y * 640 + x) * 4 + 3].toInt() and 0xFF) > 0) leftTopNonZero++
                }
            }
            var defaultBottomRightNonZero = 0
            for (y in 200 until 355 step 2) {
                for (x in 450 until 630 step 2) {
                    if ((pixels[(y * 640 + x) * 4 + 3].toInt() and 0xFF) > 0) defaultBottomRightNonZero++
                }
            }
            assertTrue("自定义左上坐标时 Skia 应在左上区绘制聊天流像素：$leftTopNonZero", leftTopNonZero > 40)
            assertEquals("自定义左上坐标时默认右下角区域应完全透明", 0, defaultBottomRightNonZero)
        }
    }

    @Test
    fun `非零黑边视口向内缩至极小边界锚定与竖屏窄画幅操作条不裁切`() {
        // 1) 非零 videoLeft / videoTop（黑边信箱画面）向内过度缩放仍严格锚定对侧并钳位到最小宽高
        val letterboxStyle = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatWidthRatio = 0.36f,
            areaRatio = 0.65f,
            chatPosX = 0.30f,
            chatPosY = 0.20f,
        )
        val start = DanmakuChatLayout.metricsFor(120f, 40f, 960f, 540f, letterboxStyle)
        val shrinkLeft = DanmakuChatLayout.applyResizeHandle(
            handle = ChatResizeHandle.LEFT,
            startMetrics = start,
            totalDxPx = 900f,
            totalDyPx = 0f,
            videoLeft = 120f,
            videoTop = 40f,
            videoWidth = 960f,
            videoHeight = 540f,
            style = letterboxStyle,
        )
        assertEquals(DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO, shrinkLeft.chatWidthRatio, 1e-3f)
        val afterLeft = DanmakuChatLayout.metricsFor(120f, 40f, 960f, 540f, shrinkLeft)
        assertEquals("黑边画幅内缩左边至极小时右边界仍应锚定", start.panelRight, afterLeft.panelRight, 2.5f)

        val shrinkTop = DanmakuChatLayout.applyResizeHandle(
            handle = ChatResizeHandle.TOP,
            startMetrics = start,
            totalDxPx = 0f,
            totalDyPx = 900f,
            videoLeft = 120f,
            videoTop = 40f,
            videoWidth = 960f,
            videoHeight = 540f,
            style = letterboxStyle,
        )
        assertEquals(DanmakuStyleConfig.MIN_AREA_RATIO, shrinkTop.areaRatio, 1e-3f)
        val afterTop = DanmakuChatLayout.metricsFor(120f, 40f, 960f, 540f, shrinkTop)
        assertEquals("黑边画幅内缩顶边至极小时底边界仍应锚定", start.panelBottom, afterTop.panelBottom, 2.5f)

        // 2) 9:16 竖屏窄视频（197px 宽，置于 360×350 容器居中）下，操作条「完成」按钮不得被裁出右边界，
        //    且在手柄按下后滑出边界再松手也不穿透触发底层播控。
        var bgClicks = 0
        SwingUtilities.invokeAndWait {
            var styleState by mutableStateOf(
                DanmakuStyleConfig(displayMode = DanmakuDisplayMode.CHAT_STREAM, chatWidthRatio = 0.45f, areaRatio = 0.50f),
            )
            TypographyScene(IntSize(360, 350), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        val up = waitForUpOrCancellation()
                                        if (up != null && !up.isConsumed) bgClicks++
                                    }
                                },
                        ) {
                            DanmakuChatAdjustOverlay(
                                viewportRect = Rect(81.5f, 0f, 278.5f, 350f),
                                style = styleState,
                                onStylePreview = { styleState = it },
                                onStyleCommit = { styleState = it },
                                onReset = { styleState = styleState.resetChatLayout() },
                                onDone = {},
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val doneNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-chat-adjust-done"
                }
                assertTrue("竖屏窄画幅下完成按钮左边界应在容器内：${doneNode.boundsInRoot}", doneNode.boundsInRoot.left >= 0f)
                assertTrue("竖屏窄画幅下完成按钮右边界不得超出 360px：${doneNode.boundsInRoot}", doneNode.boundsInRoot.right <= 360f)

                val handleNode = scene.semanticsNodes().first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "danmaku-chat-handle-top_left"
                }
                val hStart = handleNode.boundsInRoot.center
                scene.pointerDown(hStart)
                scene.pointerMove(Offset(12f, 12f), primaryPressed = true)
                scene.pointerUp(Offset(12f, 12f))
                scene.render()
                assertEquals("手柄按下滑出范围后松手不得穿透触发底层点击", 0, bgClicks)
            }
        }
    }

    @Test
    fun `新增聊天流外观、排版与元素选项支持编解码、清洗与跨端向后兼容`() {
        val custom = DanmakuStyleConfig(
            displayMode = DanmakuDisplayMode.CHAT_STREAM,
            chatStyle = DanmakuChatStyle.PANEL,
            chatLayout = DanmakuChatLayoutMode.COMPACT,
            chatBgOpacity = 0.65f,
            chatCornerRadius = 16f,
            chatShowAvatar = false,
            chatShowMedal = false,
            chatShowGifts = false,
            chatLineSpacing = 1.35f,
            chatMaxLines = 5,
            chatMaxItems = 40,
            chatEnterAnim = false,
        )
        val encoded = JSONObject(ConfigCodec.encodeConfig(MonitorConfig(danmakuStyle = custom)).toString())
        val decoded = ConfigCodec.decodeConfig(encoded).danmakuStyle
        assertEquals(custom, decoded)

        val dirty = DanmakuStyleConfig(
            chatBgOpacity = 3.0f,
            chatCornerRadius = -5f,
            chatLineSpacing = Float.NaN,
            chatMaxLines = 99,
            chatMaxItems = 2,
        ).sanitized()
        assertEquals(DanmakuStyleConfig.MAX_CHAT_BG_OPACITY, dirty.chatBgOpacity, 1e-4f)
        assertEquals(DanmakuStyleConfig.MIN_CHAT_CORNER_RADIUS, dirty.chatCornerRadius, 1e-4f)
        assertEquals(DanmakuStyleConfig.DEFAULT_CHAT_LINE_SPACING, dirty.chatLineSpacing, 1e-4f)
        assertEquals(DanmakuStyleConfig.MAX_CHAT_MAX_LINES, dirty.chatMaxLines)
        assertEquals(DanmakuStyleConfig.MIN_CHAT_MAX_ITEMS, dirty.chatMaxItems)

        // 导入旧端仅含基础字段的导出时，保留本机新增聊天流设置
        val legacyIncoming = ConfigTransfer.parse(
            JSONObject()
                .put("kind", ConfigTransfer.KIND)
                .put("version", ConfigTransfer.FORMAT_VERSION)
                .put("config", JSONObject().put("danmakuStyle", JSONObject().put("fontScale", 1.1)))
                .put("streamers", JSONArray())
                .toString(),
        )!!
        val merged = ConfigTransfer.applyImportedConfig(MonitorConfig(danmakuStyle = custom), legacyIncoming).danmakuStyle
        assertEquals(DanmakuChatStyle.PANEL, merged.chatStyle)
        assertEquals(DanmakuChatLayoutMode.COMPACT, merged.chatLayout)
        assertEquals(0.65f, merged.chatBgOpacity, 1e-4f)
        assertFalse(merged.chatShowAvatar)
        assertFalse(merged.chatShowMedal)
        assertFalse(merged.chatShowGifts)
        assertEquals(5, merged.chatMaxLines)
        assertEquals(40, merged.chatMaxItems)
        assertFalse(merged.chatEnterAnim)
    }

    @Test
    fun `多平台弹幕解析提取真实头像并经白名单与 64px 缩图解码防护`() {
        // 1) B 站 DANMU_MSG 与 SEND_GIFT 头像解析
        val biliDanmu = JSONObject().put("cmd", "DANMU_MSG").put(
            "info",
            JSONArray()
                .put(
                    JSONArray().apply {
                        repeat(15) { put(0) }
                        put(
                            JSONObject().put(
                                "user",
                                JSONObject()
                                    .put("uid", 12345L)
                                    .put(
                                        "base",
                                        JSONObject()
                                            .put("name", "星野")
                                            .put("face", "http://i0.hdslb.com/bfs/face/abc.jpg"),
                                    ),
                            ),
                        )
                    },
                )
                .put("你好世界"),
        )
        val parsedBili = (DanmakuParser.parse(biliDanmu.toString(), 1_000L) as? Parsed.Item)?.value
        assertEquals("https://i0.hdslb.com/bfs/face/abc.jpg", parsedBili?.userFaceUrl)

        val biliGift = JSONObject().put("cmd", "SEND_GIFT").put(
            "data",
            JSONObject()
                .put("giftName", "小花花")
                .put("giftId", 31036)
                .put("num", 1)
                .put("coin_type", "gold")
                .put("total_coin", 100)
                .put("uname", "礼物君")
                .put("uid", 666L)
                .put("face", "https://i1.hdslb.com/bfs/face/gift.jpg"),
        )
        val parsedBiliGift = (DanmakuParser.parse(biliGift.toString(), 2_000L) as? Parsed.Item)?.value
        assertEquals("https://i1.hdslb.com/bfs/face/gift.jpg", parsedBiliGift?.userFaceUrl)

        // 2) 抖音 Protobuf User.avatarThumb (field 9 -> Image.urlList field 1)
        val dyImg = pbStr(1, "https://p3-webcast.douyinpic.com/img/avatar.jpeg")
        val dyUser = pbVarint(1, 9001L) + pbStr(3, "抖友") + pbBytes(9, dyImg)
        val dyChat = pbBytes(2, dyUser) + pbStr(3, "抖一抖")
        val parsedDy = DouyinProtocol.parseChat(dyChat)
        assertEquals("https://p3-webcast.douyinpic.com/img/avatar.jpeg", parsedDy?.faceUrl)

        // 3) 斗鱼 STT ic 相对路径与路径穿越拦截
        val dyuItem = DouyuProtocol.toItem(
            mapOf("type" to "chatmsg", "txt" to "斗鱼测试", "nn" to "鱼丸", "uid" to "77", "ic" to "avatar_v3/2026/a1"),
            3_000L,
        )
        assertEquals("https://apic.douyucdn.cn/upload/avatar_v3/2026/a1_small.jpg", dyuItem?.userFaceUrl)
        val dyuBad = DouyuProtocol.toItem(
            mapOf("type" to "chatmsg", "txt" to "bad", "nn" to "x", "ic" to "../evil"),
            3_100L,
        )
        assertNull("含路径穿越的 ic 字段应被拒绝", dyuBad?.userFaceUrl)

        // 4) 快手 Protobuf SimpleUserInfo.headUrl (field 3)
        val ksUser = pbStr(1, "ks123") + pbStr(2, "快手老铁") + pbStr(3, "https://tx2.a.kwimgs.com/uhead/k1.jpg")
        val ksComment = pbBytes(2, ksUser) + pbStr(3, "666")
        val ksParsed = KuaishouProtocol.parseFeedPush(
            payloadType = KuaishouProtocol.PAYLOAD_SC_WEB_COMMENT_FEED,
            payload = ksComment,
            atMillis = 4_000L,
            giftTracker = KuaishouGiftTracker(),
        )
        assertEquals("https://tx2.a.kwimgs.com/uhead/k1.jpg", ksParsed.singleOrNull()?.userFaceUrl)

        // 5) 白名单拒绝非官方域名，且 64px 缩图解码将大图压缩至 64x64
        assertNull(EmoteImages.normalizeChatAvatarUrl("https://evil.example.com/face.png"))
        assertNull(EmoteImages.normalizeChatAvatarUrl("http://127.0.0.1/internal.png"))

        val bigPng = org.jetbrains.skia.Surface.makeRasterN32Premul(256, 192).use { surf ->
            surf.canvas.clear(0xFF33AA66.toInt())
            surf.makeImageSnapshot().use { img -> img.encodeToData()!!.bytes }
        }
        EmoteImages.decodeSkiaAvatarThumbnail(bigPng)!!.use { thumb ->
            assertEquals(EmoteImages.CHAT_AVATAR_MAX_DIM_PX, thumb.width)
            assertEquals(EmoteImages.CHAT_AVATAR_MAX_DIM_PX, thumb.height)
        }
    }

    @Test
    fun `三套外观风格、双排版模式、头像与粉丝勋章在 Compose 与 Skia 硬压制均可正常渲染`() {
        val sampleItems = listOf(
            DanmakuItem(
                atMillis = 1_000L,
                text = "带粉丝牌和首字头像的普通弹幕，验证气泡与面板风格渲染",
                user = "星河漫游",
                uid = 101L,
                medalName = "星辰",
                medalLevel = 25,
                userFaceUrl = "https://i0.hdslb.com/bfs/face/test.png",
            ),
            DanmakuItem(
                atMillis = 1_500L,
                text = "小花花×2",
                user = "船长",
                uid = 202L,
                kind = DanmakuKind.GIFT,
                gift = GiftMeta(sourcePlatform = "bilibili", giftName = "小花花", count = 2, coinType = "gold", totalCoin = 2_000),
                price = 2,
            ),
            DanmakuItem(atMillis = 1_800L, text = "666 (x8)", user = "星河漫游", uid = 101L),
        )

        // 折叠汇总条自动隐藏头像与勋章，普通用户生成确定性首字与四档勋章
        assertNull(DanmakuChatLayout.resolveChatAvatar(sampleItems[2]))
        assertNull(DanmakuChatLayout.resolveMedalDisplay(sampleItems[2]))
        val avatarSpec = DanmakuChatLayout.resolveChatAvatar(sampleItems[0])!!
        assertEquals("星", avatarSpec.glyph)
        assertEquals("星辰 25", DanmakuChatLayout.resolveMedalDisplay(sampleItems[0])?.label)

        // 构造真实 32x32 Skia 头像验证实图裁切路径
        val fakeAvatar = org.jetbrains.skia.Surface.makeRasterN32Premul(32, 32).use { s ->
            s.canvas.clear(0xFF4D96FF.toInt())
            s.makeImageSnapshot()
        }
        try {
            val combos = listOf(
                DanmakuChatStyle.BUBBLE to DanmakuChatLayoutMode.STACKED,
                DanmakuChatStyle.PANEL to DanmakuChatLayoutMode.COMPACT,
                DanmakuChatStyle.MINIMAL to DanmakuChatLayoutMode.COMPACT,
            )
            for ((chatStyle, layoutMode) in combos) {
                val cfg = DanmakuStyleConfig(
                    displayMode = DanmakuDisplayMode.CHAT_STREAM,
                    chatStyle = chatStyle,
                    chatLayout = layoutMode,
                    chatShowAvatar = true,
                    chatShowMedal = true,
                    chatShowGifts = true,
                    chatEnterAnim = true,
                )
                DanmakuOverlayRenderer(
                    videoWidth = 640,
                    videoHeight = 360,
                    items = sampleItems,
                    emoteImages = emptyMap(),
                    includeNormal = true,
                    includeSuperChat = false,
                    style = cfg,
                    includeGiftBanners = true,
                    sessionPlatform = PlatformId.BILIBILI,
                    preloadMissingScAvatars = false,
                    chatAvatars = mapOf("https://i0.hdslb.com/bfs/face/test.png" to fakeAvatar),
                ).use { renderer ->
                    val pixels = renderer.snapshotPixels(2_200L)
                    var nonZero = 0
                    for (y in 40 until 350 step 2) {
                        for (x in 420 until 635 step 2) {
                            if ((pixels[(y * 640 + x) * 4 + 3].toInt() and 0xFF) > 0) nonZero++
                        }
                    }
                    assertTrue("Skia 渲染 $chatStyle/$layoutMode 应绘制可见像素：$nonZero", nonZero > 50)
                }

                // Compose 渲染同样验证零异常
                SwingUtilities.invokeAndWait {
                    TypographyScene(IntSize(640, 360), 1f) {
                        LiveRecDesktopTheme(isDark = true) {
                            DanmakuChatOverlay(
                                items = sampleItems,
                                playheadMsProvider = { 2_200L },
                                viewportRect = Rect(0f, 0f, 640f, 360f),
                                style = cfg,
                                sessionPlatform = PlatformId.BILIBILI,
                                includeGifts = true,
                            )
                        }
                    }.use { scene ->
                        scene.render()
                    }
                }
            }

            // 验证关闭 chatShowGifts 时，仅有礼物事件的聊天流不渲染且硬压制直接跳过，
            // 且非 B 站（抖音/斗鱼）与 B 站免费礼物在 showNormal=true 时也会一并隐藏。
            val giftOnlyStyle = DanmakuStyleConfig(
                displayMode = DanmakuDisplayMode.CHAT_STREAM,
                showNormal = false,
                chatShowGifts = false,
            )
            val giftOnlySpec = DanmakuOverlaySpec(
                items = listOf(sampleItems[1]),
                includeNormal = true,
                includeGiftBanners = true,
                style = giftOnlyStyle,
                sessionPlatform = PlatformId.BILIBILI,
            )
            assertFalse(giftOnlySpec.isChatStreamMode())
            assertFalse(giftOnlySpec.hasSelectedDanmaku())
            assertEquals(
                DanmakuBurnStrategy.SKIP,
                DanmakuBurnWorker.resolveBurnStrategy(giftOnlySpec, reliableDimensions = true, totalDurationMillis = 10_000L),
            )

            val douyinGift = DanmakuItem(
                atMillis = 1_600L,
                text = "小心心×5",
                user = "抖音观众",
                uid = 303L,
                kind = DanmakuKind.GIFT,
                gift = GiftMeta(sourcePlatform = PlatformId.DOUYIN.key, giftName = "小心心", count = 5, totalCoin = 50),
                price = 0,
            )
            val freeSilverGift = DanmakuItem(
                atMillis = 1_700L,
                text = "辣条×1",
                user = "白嫖观众",
                uid = 304L,
                kind = DanmakuKind.GIFT,
                gift = GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, giftName = "辣条", count = 1, coinType = "silver", totalCoin = 100),
                price = 0,
            )
            val filteredWithoutGifts = DanmakuChatLayout.prepareChatStreamItems(
                items = listOf(sampleItems[0], sampleItems[1], douyinGift, freeSilverGift),
                includeNormal = true,
                includeGifts = false,
                sessionPlatform = PlatformId.DOUYIN,
                showChatGifts = false,
            )
            assertEquals(listOf(sampleItems[0]), filteredWithoutGifts)
        } finally {
            fakeAvatar.close()
        }
    }

    @Test
    fun `剪辑弹幕弹窗支持切换外观风格、排版方式、头像勋章胶囊并展开精细排版`() {
        SwingUtilities.invokeAndWait {
            var styleState by mutableStateOf(DanmakuStyleConfig(displayMode = DanmakuDisplayMode.CHAT_STREAM))
            TypographyScene(IntSize(380, 620), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    EditorTheme {
                        DanmakuControlPanel(
                            style = styleState,
                            filter = DanmakuFilterConfig(),
                            onStyleChange = { styleState = it },
                            onFilterChange = {},
                            onClose = {},
                        )
                    }
                }
            }.use { scene ->
                fun invokeTag(tag: String) {
                    val node = scene.semanticsNodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == tag
                    }
                    assertTrue("节点 $tag 应可点击", node.config[SemanticsActions.OnClick].action?.invoke() == true)
                    scene.render()
                }
                scene.render()
                invokeTag("editor-danmaku-chat-style-panel")
                assertEquals(DanmakuChatStyle.PANEL, styleState.chatStyle)

                invokeTag("editor-danmaku-chat-layout-compact")
                assertEquals(DanmakuChatLayoutMode.COMPACT, styleState.chatLayout)

                invokeTag("editor-danmaku-chat-show-avatar")
                invokeTag("editor-danmaku-chat-show-medal")
                invokeTag("editor-danmaku-chat-show-gifts")
                invokeTag("editor-danmaku-chat-anim-none")
                assertFalse(styleState.chatShowAvatar)
                assertFalse(styleState.chatShowMedal)
                assertFalse(styleState.chatShowGifts)
                assertFalse(styleState.chatEnterAnim)
                assertEquals(DanmakuChatEnterAnim.NONE, styleState.effectiveChatEnterAnim)

                invokeTag("editor-danmaku-chat-anim-pop")
                assertTrue(styleState.chatEnterAnim)
                assertEquals(DanmakuChatEnterAnim.POP, styleState.effectiveChatEnterAnim)

                // 展开精细排版区并点击圆角 16 预设
                invokeTag("editor-danmaku-chat-fine-toggle")
                invokeTag("editor-danmaku-chat-corner-16")
                assertEquals(16f, styleState.chatCornerRadius, 1e-3f)
            }
        }
    }

    @Test
    fun `6档出场动效序列化兼容、帧变换曲线及 Compose 与 Skia 渲染一致`() {
        for (anim in DanmakuChatEnterAnim.entries) {
            val cfg = MonitorConfig(
                danmakuStyle = DanmakuStyleConfig(displayMode = DanmakuDisplayMode.CHAT_STREAM).withChatEnterAnim(anim),
            )
            val encoded = JSONObject(ConfigCodec.encodeConfig(cfg).toString())
            val decoded = ConfigCodec.decodeConfig(encoded)
            assertEquals("动效 $anim 往返应一致", anim, decoded.danmakuStyle.effectiveChatEnterAnim)
            assertEquals(anim != DanmakuChatEnterAnim.NONE, decoded.danmakuStyle.chatEnterAnim)

            val transferJson = ConfigTransfer.export(cfg, emptyList(), 1_700_000_000_000L)
            val parsed = ConfigTransfer.parse(transferJson)!!
            val merged = ConfigTransfer.applyImportedConfig(MonitorConfig(), parsed)
            assertEquals("跨端传输应保留动效 $anim", anim, merged.danmakuStyle.effectiveChatEnterAnim)
        }

        // 兼容旧配置：仅传 chatEnterAnim=false 时自动映射到 NONE
        val legacyFalse = ConfigCodec.decodeDanmakuStyle(JSONObject().put("chatEnterAnim", false))
        assertEquals(DanmakuChatEnterAnim.NONE, legacyFalse.effectiveChatEnterAnim)
        assertFalse(legacyFalse.chatEnterAnim)

        // 验证各类出场动效中段帧变换特征
        val midRight = DanmakuChatLayout.computeEnterTransform(
            itemAtMillis = 1_000L,
            nowMillis = 1_080L,
            enterAnimMillis = 260L,
            animStyle = DanmakuChatEnterAnim.SLIDE_RIGHT,
            columnWidthPx = 300f,
            itemHeightPx = 40f,
        )
        assertTrue("右侧滑入中段应向右偏移", midRight.offsetXPx > 5f)
        assertTrue("右侧滑入中段应半透明淡入", midRight.alpha in 0.1f..0.95f)

        val midFade = DanmakuChatLayout.computeEnterTransform(
            itemAtMillis = 1_000L,
            nowMillis = 1_080L,
            enterAnimMillis = 260L,
            animStyle = DanmakuChatEnterAnim.FADE,
        )
        assertEquals("柔和淡入不应水平位移", 0f, midFade.offsetXPx, 1e-4f)
        assertEquals("柔和淡入不应垂直位移", 0f, midFade.offsetYPx, 1e-4f)
        assertEquals("柔和淡入列推力应为 0", 0f, DanmakuChatLayout.computeEnterPushPx(1_000L, 1_080L, 260L, 48f, DanmakuChatEnterAnim.FADE), 1e-4f)

        val midPop = DanmakuChatLayout.computeEnterTransform(
            itemAtMillis = 1_000L,
            nowMillis = 1_040L,
            enterAnimMillis = 260L,
            animStyle = DanmakuChatEnterAnim.POP,
        )
        assertTrue("轻弹缩放初期应低于 1.0 倍", midPop.scale < 0.99f)

        val midSpring = DanmakuChatLayout.computeEnterTransform(
            itemAtMillis = 1_000L,
            nowMillis = 1_050L,
            enterAnimMillis = 300L,
            animStyle = DanmakuChatEnterAnim.SPRING_UP,
        )
        assertTrue("弹性上浮初期应产生向下位移再回弹", midSpring.offsetYPx > 2f)

        // 验证极简配色契约：昵称统一银灰、礼物无彩色 Emoji、中性首字头像无高饱和彩虹色
        val u1 = DanmakuItem(atMillis = 1_000L, text = "你好", user = "用户甲", uid = 1L)
        val u2 = DanmakuItem(atMillis = 1_100L, text = "世界", user = "用户乙", uid = 2L)
        assertEquals("不同用户应共享克制统一银灰昵称色", DanmakuChatLayout.userColorArgbFor(u1), DanmakuChatLayout.userColorArgbFor(u2))
        val avatar1 = DanmakuChatLayout.resolveChatAvatar(u1)!!
        assertEquals("首字默认头像应为纯色平底无双色渐变", avatar1.bgTopArgb, avatar1.bgBottomArgb)
        val giftItem = DanmakuItem(
            atMillis = 1_200L,
            text = "火箭×1",
            user = "船长",
            uid = 3L,
            kind = DanmakuKind.GIFT,
            gift = GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, giftName = "火箭", count = 1, coinType = "gold", totalCoin = 500_000),
            price = 500,
        )
        val giftDisplay = DanmakuChatLayout.resolveGiftDisplay(giftItem)
        assertFalse("礼物抬头不应包含花哨 Emoji", giftDisplay.userLine.contains("🎁") || giftDisplay.userLine.contains("⚓"))

        // Skia 对全部 6 种出场动效渲染中段帧均零异常
        for (anim in DanmakuChatEnterAnim.entries) {
            val style = DanmakuStyleConfig(displayMode = DanmakuDisplayMode.CHAT_STREAM).withChatEnterAnim(anim)
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = listOf(u1, u2, giftItem),
                emoteImages = emptyMap(),
                style = style,
                includeGiftBanners = true,
                sessionPlatform = PlatformId.BILIBILI,
                preloadMissingScAvatars = false,
            ).use { renderer ->
                val pixels = renderer.snapshotPixels(1_260L)
                assertTrue("Skia 动效 $anim 应产出有效像素", pixels.any { it.toInt() != 0 })
            }
        }
    }

    @Test
    fun `头像缓存默认落盘于录制盘同级、保存缩图且支持 LRU 自动清理与一键清空`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("avatar-cache-governance").toFile()
        val prevOverride = EmoteImages.avatarCacheDirOverride
        try {
            val fakeRecordingsRoot = File(tempRoot, "LiveRecRecordings").apply { mkdirs() }
            EmoteImages.avatarCacheDirOverride = null
            val chatCacheDir = EmoteImages.defaultChatAvatarCacheDir(fakeRecordingsRoot)
            assertEquals(
                File(tempRoot, "${EmoteImages.DANMAKU_CACHE_ROOT_DIR_NAME}/${EmoteImages.CHAT_AVATAR_DIR_NAME}").absolutePath,
                chatCacheDir.absolutePath,
            )
            assertFalse("头像缓存不得放在录制根目录内部", chatCacheDir.absolutePath.startsWith(fakeRecordingsRoot.absolutePath))

            // 256x256 原图编码为缩图字节后应压到 <=64x64
            val bigPng = org.jetbrains.skia.Surface.makeRasterN32Premul(256, 256).use { s ->
                s.canvas.clear(0xFF336699.toInt())
                s.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
            }
            val thumbBytes = EmoteImages.encodeAvatarThumbnailBytes(bigPng)!!
            org.jetbrains.skia.Image.makeFromEncoded(thumbBytes).use { decoded ->
                assertTrue("缩图宽度应 <=64，实际 ${decoded.width}", decoded.width <= EmoteImages.CHAT_AVATAR_MAX_DIM_PX)
                assertTrue("缩图高度应 <=64，实际 ${decoded.height}", decoded.height <= EmoteImages.CHAT_AVATAR_MAX_DIM_PX)
            }

            // 构造 4 个文件（1 个过期 + 3 个活跃）及 1 个 .tmp 临时文件验证 LRU 清理
            chatCacheDir.mkdirs()
            val now = 2_000_000_000_000L
            val expired = File(chatCacheDir, "expired.png").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - EmoteImages.AVATAR_DISK_MAX_AGE_MILLIS - 10_000L)
            }
            val oldest = File(chatCacheDir, "oldest.png").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - 3_000L)
            }
            val middle = File(chatCacheDir, "middle.png").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - 2_000L)
            }
            val newest = File(chatCacheDir, "newest.png").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - 1_000L)
            }
            val tmpFile = File(chatCacheDir, "inflight.tmp").apply {
                writeBytes(ByteArray(50))
                setLastModified(now - 99_999_999L)
            }

            val pruneReport = EmoteImages.pruneDiskCache(
                dir = chatCacheDir,
                maxBytes = 220L,
                maxFiles = 2,
                maxAgeMillis = EmoteImages.AVATAR_DISK_MAX_AGE_MILLIS,
                nowMillis = now,
            )
            assertEquals(2, pruneReport.deletedFiles)
            assertEquals(2, pruneReport.remainingFiles)
            assertFalse("过期文件应被清理", expired.exists())
            assertFalse("超额时最旧文件应优先淘汰", oldest.exists())
            assertTrue("较新文件应保留", middle.exists() && newest.exists())
            assertTrue(".tmp 写入中临时文件不得被误删", tmpFile.exists())

            val usageBefore = EmoteImages.inspectAvatarCacheUsage(fakeRecordingsRoot, includeLegacy = false)
            assertEquals(2, usageBefore.totalFiles)
            assertEquals(200L, usageBefore.totalBytes)

            val cleared = EmoteImages.clearAvatarCaches(fakeRecordingsRoot, includeLegacy = false)
            assertEquals("一键清空应删掉 2 个缓存文件并跳过 .tmp", 2, cleared.deletedFiles)
            assertTrue("一键清空不得误删写入中的 .tmp 文件", tmpFile.exists())
            assertNull("非标准端口头像链接应被白名单拒绝", EmoteImages.normalizeChatAvatarUrl("https://i0.hdslb.com:8443/face.png"))
            assertNull("HTTP :80 升级不应生成无效 https://...:80", EmoteImages.normalizeChatAvatarUrl("http://i0.hdslb.com:80/face.png"))
            val usageAfter = EmoteImages.inspectAvatarCacheUsage(fakeRecordingsRoot, includeLegacy = false)
            assertEquals(0, usageAfter.totalFiles)
            assertEquals(0L, usageAfter.totalBytes)
        } finally {
            EmoteImages.avatarCacheDirOverride = prevOverride
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `BilibiliAvatarResolver 按频次收集 UID、50人分批解析、校验白名单并持久化磁盘缓存`() = runBlocking {
        val tempRoot = java.nio.file.Files.createTempDirectory("bili-avatar-resolver").toFile()
        val prevOverride = BilibiliAvatarResolver.cacheFileOverride
        try {
            val cacheFile = File(tempRoot, BilibiliAvatarResolver.CACHE_FILE_NAME)
            BilibiliAvatarResolver.cacheFileOverride = cacheFile

            // 1) collectMissingUids：过滤 uid<=0、自带 face、折叠汇总条，并按频次降序截断
            val sampleItems = listOf(
                DanmakuItem(atMillis = 100L, text = "a", user = "路人", uid = 0L),
                DanmakuItem(atMillis = 200L, text = "b", user = "自带头像", uid = 1001L, userFaceUrl = "https://i0.hdslb.com/bfs/face/has.jpg"),
                DanmakuItem(atMillis = 300L, text = "666 (x12)", user = "折叠", uid = 1002L),
                DanmakuItem(atMillis = 400L, text = "一次", user = "甲", uid = 2001L),
                DanmakuItem(atMillis = 500L, text = "常客1", user = "乙", uid = 2002L),
                DanmakuItem(atMillis = 600L, text = "常客2", user = "乙", uid = 2002L),
                DanmakuItem(atMillis = 700L, text = "常客3", user = "乙", uid = 2002L),
                DanmakuItem(atMillis = 800L, text = "二次1", user = "丙", uid = 2003L),
                DanmakuItem(atMillis = 900L, text = "二次2", user = "丙", uid = 2003L),
            )
            assertEquals(
                listOf(2002L, 2003L),
                BilibiliAvatarResolver.collectMissingUids(sampleItems, maxUids = 2),
            )

            // 2) parseMultipleResponse：升级 http→https、过滤非法域名与非 0 code
            val rawResp = JSONObject()
                .put("code", 0)
                .put(
                    "data",
                    JSONObject()
                        .put("53128963", JSONObject().put("info", JSONObject().put("face", "http://i1.hdslb.com/bfs/face/a.webp")))
                        .put("38304102", JSONObject().put("info", JSONObject().put("face", "https://evil.example.com/pwn.png")))
                        .put("99999", JSONObject().put("info", JSONObject().put("face", ""))),
                )
                .toString()
            val parsed = BilibiliAvatarResolver.parseMultipleResponse(rawResp)!!
            assertEquals(mapOf(53128963L to "https://i1.hdslb.com/bfs/face/a.webp"), parsed)
            assertNull(BilibiliAvatarResolver.parseMultipleResponse("""{"code":-400,"data":{}}"""))

            // 3) >50 个 UID 自动按 50/批拆分，且二次查询命中内存/磁盘零网络请求
            val batchSizes = mutableListOf<Int>()
            val all65 = (10_001L..10_065L).toList()
            val firstResolved = BilibiliAvatarResolver.resolveUids(
                uids = all65,
                cacheFile = cacheFile,
            ) { batch ->
                synchronized(batchSizes) { batchSizes += batch.size }
                val data = JSONObject()
                batch.forEach { uid ->
                    data.put(uid.toString(), JSONObject().put("info", JSONObject().put("face", "https://i0.hdslb.com/bfs/face/$uid.jpg")))
                }
                JSONObject().put("code", 0).put("data", data).toString()
            }
            assertEquals(65, firstResolved.size)
            assertEquals(listOf(15, 50), batchSizes.sorted())
            assertTrue("解析后应持久化索引文件到磁盘", cacheFile.isFile && cacheFile.length() > 0L)

            // 模拟重启清空内存后从同一磁盘文件重读：应零网络命中全部 65 人
            BilibiliAvatarResolver.clearCache()
            // clearCache 会删掉文件，重新验证持久化加载路径：先写一次再换路径指针重读
            val cacheFile2 = File(tempRoot, "reload_cache.json")
            BilibiliAvatarResolver.cacheFileOverride = cacheFile2
            BilibiliAvatarResolver.resolveUids(listOf(53128963L, 38304102L), cacheFile = cacheFile2) { batch ->
                val data = JSONObject()
                batch.forEach { uid ->
                    data.put(uid.toString(), JSONObject().put("info", JSONObject().put("face", "https://i0.hdslb.com/bfs/face/$uid.png")))
                }
                JSONObject().put("code", 0).put("data", data).toString()
            }
            // 用另一份副本路径触发 ensureDiskLoaded 从盘重载（非内存命中）
            val reloadedCopy = File(tempRoot, "reloaded_copy.json")
            cacheFile2.copyTo(reloadedCopy, overwrite = true)
            var reloadFetchCalls = 0
            val reloaded = BilibiliAvatarResolver.resolveUids(
                uids = listOf(53128963L, 38304102L),
                cacheFile = reloadedCopy,
            ) {
                reloadFetchCalls++
                null
            }
            assertEquals("磁盘索引命中时不得再发网络请求", 0, reloadFetchCalls)
            assertEquals("https://i0.hdslb.com/bfs/face/53128963.png", reloaded[53128963L])
            assertEquals("https://i0.hdslb.com/bfs/face/38304102.png", reloaded[38304102L])

            // 4) 单批超时/异常隔离：第 1 批抛 InterruptedIOException("timeout") 不得中止第 2 批，第 2 批结果照常返回并落盘
            val isoCacheFile = File(tempRoot, "iso_timeout_cache.json")
            BilibiliAvatarResolver.cacheFileOverride = isoCacheFile
            val isoUids = (20_001L..20_060L).toList()
            val isoResult = BilibiliAvatarResolver.resolveUids(
                uids = isoUids,
                cacheFile = isoCacheFile,
            ) { batch ->
                if (20_001L in batch) {
                    throw java.io.InterruptedIOException("timeout")
                }
                val data = JSONObject()
                batch.forEach { uid ->
                    data.put(uid.toString(), JSONObject().put("info", JSONObject().put("face", "https://i0.hdslb.com/bfs/face/$uid.png")))
                }
                JSONObject().put("code", 0).put("data", data).toString()
            }
            assertEquals("第 1 批超时后第 2 批 10 人仍应成功解析并落盘", 10, isoResult.size)
            assertTrue("部分成功批次应正常落盘", isoCacheFile.isFile && isoCacheFile.length() > 0L)
        } finally {
            BilibiliAvatarResolver.clearCache()
            BilibiliAvatarResolver.cacheFileOverride = prevOverride
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `头像缓存统计与一键清空联动 bilibili_uid_faces 索引并支持 preloadSkiaChatAvatarsForItems`() = runBlocking {
        val tempRoot = java.nio.file.Files.createTempDirectory("uid-cache-integration").toFile()
        val prevAvatarOverride = EmoteImages.avatarCacheDirOverride
        val prevBiliOverride = BilibiliAvatarResolver.cacheFileOverride
        try {
            val fakeRecordingsRoot = File(tempRoot, "LiveRecRecordings").apply { mkdirs() }
            EmoteImages.avatarCacheDirOverride = null
            BilibiliAvatarResolver.cacheFileOverride = null

            val uidCacheFile = BilibiliAvatarResolver.defaultCacheFile(fakeRecordingsRoot)
            val chatCacheDir = EmoteImages.defaultChatAvatarCacheDir(fakeRecordingsRoot).apply { mkdirs() }
            val faceUrl = "https://i0.hdslb.com/bfs/face/skia_uid_778899.png"
            val greenPng = org.jetbrains.skia.Surface.makeRasterN32Premul(32, 32).use { s ->
                s.canvas.clear(0xFF00FF66.toInt())
                s.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
            }
            File(chatCacheDir, EmoteImages.cacheName(faceUrl)).writeBytes(greenPng)

            BilibiliAvatarResolver.resolveUids(listOf(778899L), cacheFile = uidCacheFile) {
                JSONObject()
                    .put("code", 0)
                    .put("data", JSONObject().put("778899", JSONObject().put("info", JSONObject().put("face", faceUrl))))
                    .toString()
            }
            assertTrue("UID 映射索引应落盘到录制盘同级目录", uidCacheFile.isFile && uidCacheFile.length() > 0L)

            // 直接调用 preloadSkiaChatAvatarsForItems（全走本地缓存，零网络）验证 URL + uid 别名及释放安全
            val skiaLoaded = EmoteImages.preloadSkiaChatAvatarsForItems(
                items = listOf(DanmakuItem(atMillis = 500L, text = "压制测试", user = "绿光", uid = 778899L)),
                sessionPlatform = PlatformId.BILIBILI,
                cacheDir = chatCacheDir,
                uidCacheFile = uidCacheFile,
            )
            val uidKey = EmoteImages.chatAvatarUidKey(778899L)
            skiaLoaded.use { holder ->
                assertTrue("Skia 预载应命中 URL 键", faceUrl in holder.images)
                assertTrue("Skia 预载应命中 uid 别名键", uidKey in holder.images)
                assertTrue("同图应复用同一 SkiaImage 实例", holder.images[faceUrl] === holder.images[uidKey])
            }
            assertTrue("释放后 SkiaImage 应已关闭", skiaLoaded.images[faceUrl]!!.isClosed)

            val usageBefore = EmoteImages.inspectAvatarCacheUsage(fakeRecordingsRoot, includeLegacy = false)
            assertEquals("统计应包含 1 张头像 + 1 个 UID 索引文件", 2, usageBefore.totalFiles)
            assertTrue(usageBefore.totalBytes > uidCacheFile.length())

            val clearReport = EmoteImages.clearAvatarCaches(fakeRecordingsRoot, includeLegacy = false)
            assertEquals("一键清空应删掉头像缩图与 UID 索引共 2 个文件", 2, clearReport.deletedFiles)
            assertEquals(0, clearReport.remainingFiles)
            assertFalse("UID 索引文件应已被彻底删除", uidCacheFile.exists())
            assertTrue(
                "清空后内存 UID 缓存也应同步失效",
                BilibiliAvatarResolver.cachedFaceUrls(listOf(778899L), cacheFile = uidCacheFile).isEmpty(),
            )
        } finally {
            BilibiliAvatarResolver.clearCache()
            BilibiliAvatarResolver.cacheFileOverride = prevBiliOverride
            EmoteImages.avatarCacheDirOverride = prevAvatarOverride
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `聊天流头像按 UID 别名补齐真实位图、Skia 压制支持 UID 回退且同图多键安全释放`() = runBlocking {
        val tempRoot = java.nio.file.Files.createTempDirectory("chat-avatar-uid-fallback").toFile()
        val prevBiliOverride = BilibiliAvatarResolver.cacheFileOverride
        try {
            val chatCacheDir = File(tempRoot, "chat_avatars").apply { mkdirs() }
            val uidCacheFile = File(tempRoot, BilibiliAvatarResolver.CACHE_FILE_NAME)
            BilibiliAvatarResolver.cacheFileOverride = uidCacheFile

            // 预置一张纯亮青色 32×32 PNG 到本地头像缓存，全程离线不访问网络
            val faceUrl = "https://i0.hdslb.com/bfs/face/uid_test_53128963.png"
            val cyanPng = org.jetbrains.skia.Surface.makeRasterN32Premul(32, 32).use { s ->
                s.canvas.clear(0xFF00E5FF.toInt())
                s.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
            }
            File(chatCacheDir, EmoteImages.cacheName(faceUrl)).writeBytes(cyanPng)

            val oldBiliItem = DanmakuItem(
                atMillis = 1_200L,
                text = "旧录播无face字段但有真实UID",
                user = "雪墨染",
                uid = 53128963L,
                userFaceUrl = null,
            )
            assertEquals(53128963L, DanmakuChatLayout.resolveChatAvatar(oldBiliItem)?.uid)

            // 1) 非 B 站平台绝不调用 B 站 UID 批量接口
            var douyinFetchCount = 0
            val douyinResult = EmoteImages.preloadProgressiveChatAvatarsForItems(
                items = listOf(oldBiliItem),
                sessionPlatform = PlatformId.DOUYIN,
                cacheDir = chatCacheDir,
                uidCacheFile = uidCacheFile,
                fetchUidBatch = {
                    douyinFetchCount++
                    null
                },
                onUpdate = {},
            )
            assertEquals("非 B 站平台不得触发 B 站 UID 解析", 0, douyinFetchCount)
            assertTrue(douyinResult.isEmpty())

            // 2) B 站平台自动通过 UID 解析并同时暴露 URL 键与 uid:<id> 别名（共享同一位图对象）
            var latestSnapshot: Map<String, androidx.compose.ui.graphics.ImageBitmap> = emptyMap()
            val biliResult = EmoteImages.preloadProgressiveChatAvatarsForItems(
                items = listOf(oldBiliItem),
                sessionPlatform = PlatformId.BILIBILI,
                cacheDir = chatCacheDir,
                uidCacheFile = uidCacheFile,
                fetchUidBatch = {
                    JSONObject()
                        .put("code", 0)
                        .put(
                            "data",
                            JSONObject().put(
                                "53128963",
                                JSONObject().put("info", JSONObject().put("face", faceUrl)),
                            ),
                        )
                        .toString()
                },
                onUpdate = { latestSnapshot = it },
            )
            val uidKey = EmoteImages.chatAvatarUidKey(53128963L)
            assertTrue("应包含真实 URL 键", faceUrl in biliResult)
            assertTrue("应包含 uid:<id> 回退别名键", uidKey in biliResult)
            assertTrue("同一用户 URL 与 uid 别名应共享同一 ImageBitmap 实例", biliResult[faceUrl] === biliResult[uidKey])
            assertTrue("onUpdate 终态回调应包含 uid 别名", uidKey in latestSnapshot)

            // 3) Skia 压制端：仅提供 uid:<id> 键且 item.userFaceUrl==null 时应真实绘出青色头像，且多键同图 close() 零异常
            val skiaImg = org.jetbrains.skia.Image.makeFromEncoded(cyanPng)
            val loaded = LoadedSkiaEmotes(mapOf(faceUrl to skiaImg, uidKey to skiaImg))
            loaded.use { holder ->
                DanmakuOverlayRenderer(
                    videoWidth = 640,
                    videoHeight = 360,
                    items = listOf(oldBiliItem),
                    emoteImages = emptyMap(),
                    style = DanmakuStyleConfig(
                        displayMode = DanmakuDisplayMode.CHAT_STREAM,
                        chatShowAvatar = true,
                        chatEnterAnim = false,
                    ),
                    sessionPlatform = PlatformId.BILIBILI,
                    preloadMissingScAvatars = false,
                    chatAvatars = holder.images,
                ).use { renderer ->
                    val pixels = renderer.snapshotPixels(1_800L)
                    var cyanPixels = 0
                    for (i in pixels.indices step 4) {
                        val b = pixels[i].toInt() and 0xFF
                        val g = pixels[i + 1].toInt() and 0xFF
                        val r = pixels[i + 2].toInt() and 0xFF
                        val a = pixels[i + 3].toInt() and 0xFF
                        if (a > 180 && r < 40 && g > 180 && b > 180) cyanPixels++
                    }
                    assertTrue("Skia 聊天流应通过 uid 别名真实绘出青色用户头像，实际命中像素=$cyanPixels", cyanPixels > 25)
                }
            }
            assertTrue("LoadedSkiaEmotes 关闭后底层 SkiaImage 应安全释放", skiaImg.isClosed)
        } finally {
            BilibiliAvatarResolver.clearCache()
            BilibiliAvatarResolver.cacheFileOverride = prevBiliOverride
            tempRoot.deleteRecursively()
        }
    }
}
