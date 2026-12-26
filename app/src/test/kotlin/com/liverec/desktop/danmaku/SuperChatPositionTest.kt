package com.liverec.desktop.danmaku

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SuperChatCornerPreset
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuperChatPositionTest {

    @Test
    fun `corner presets, drag clamping, hemisphere flip and ConfigCodec-ConfigTransfer round-trip work`() {
        val defaultStyle = DanmakuStyleConfig()
        assertFalse(defaultStyle.hasCustomSuperChatPosition)
        assertEquals(SuperChatCornerPreset.BOTTOM_LEFT, defaultStyle.matchedSuperChatCorner())

        val topRight = defaultStyle.withSuperChatCorner(SuperChatCornerPreset.TOP_RIGHT)
        assertTrue(topRight.hasCustomSuperChatPosition)
        assertEquals(SuperChatCornerPreset.TOP_RIGHT, topRight.matchedSuperChatCorner())

        // Verify right-edge pinning stays flush on both 16:9 and 9:16 portrait
        val landscapeM = DanmakuLayout.superChatMetricsFor(1280f, 720f, topRight)
        assertTrue(landscapeM.stackDownwards)
        assertEquals(1280f * 0.975f, landscapeM.xLeft + landscapeM.cardWidth, 1.0f)
        assertEquals(720f * 0.04f, landscapeM.yTopStart, 1.0f)
        assertFalse(DanmakuLayout.superChatOccupiesBottomLeft(landscapeM, 1280f, 720f))

        val portraitM = DanmakuLayout.superChatMetricsFor(720f, 1280f, topRight)
        assertTrue(portraitM.stackDownwards)
        assertEquals(720f * 0.975f, portraitM.xLeft + portraitM.cardWidth, 1.0f)

        val defaultM = DanmakuLayout.superChatMetricsFor(1280f, 720f, defaultStyle)
        assertFalse(defaultM.stackDownwards)
        assertEquals(1280f * 0.025f, defaultM.xLeft, 0.5f)
        assertEquals(720f * 0.96f, defaultM.yBottomStart, 0.5f)
        assertTrue(DanmakuLayout.superChatOccupiesBottomLeft(defaultM, 1280f, 720f))

        // Dragging from bottom-left to upper-right flips stackDownwards and snaps right edge
        val dragged = DanmakuLayout.applySuperChatDragMove(
            style = defaultStyle,
            videoWidthPx = 1280f,
            videoHeightPx = 720f,
            deltaXPx = 1200f,
            deltaYPx = -620f,
        )
        assertNotNull(dragged.superChatPosX)
        assertNotNull(dragged.superChatPosY)
        assertEquals(DanmakuStyleConfig.RIGHT_PINNED_SC_POS_X, dragged.superChatPosX!!, 0.001f)
        assertTrue(dragged.superChatPosY!! < 0.5f)

        // Dragging all the way back to bottom-left snaps back to canonical null/null default
        val draggedBack = DanmakuLayout.applySuperChatDragMove(
            style = dragged,
            videoWidthPx = 1280f,
            videoHeightPx = 720f,
            deltaXPx = -1200f,
            deltaYPx = 700f,
        )
        assertNull(draggedBack.superChatPosX)
        assertNull(draggedBack.superChatPosY)

        // ConfigCodec & ConfigTransfer persistence
        val custom = defaultStyle.copy(superChatPosX = 0.42f, superChatPosY = 0.18f)
        val encoded = ConfigCodec.encodeConfig(MonitorConfig(danmakuStyle = custom))
        val decoded = ConfigCodec.decodeConfig(encoded)
        assertEquals(0.42f, decoded.danmakuStyle.superChatPosX!!, 0.001f)
        assertEquals(0.18f, decoded.danmakuStyle.superChatPosY!!, 0.001f)

        val exported = ConfigTransfer.export(MonitorConfig(danmakuStyle = custom), emptyList(), 1_700_000_000_000L)
        val imported = ConfigTransfer.parse(exported)
        assertNotNull(imported)
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), imported!!)
        assertEquals(0.42f, applied.danmakuStyle.superChatPosX!!, 0.001f)
        assertEquals(0.18f, applied.danmakuStyle.superChatPosY!!, 0.001f)
    }

    @Test
    fun `ASS export and Skia renderer honor custom SC corner and bidirectional stacking 1-to-1`() {
        val scOld = DanmakuItem(
            atMillis = 1_000L,
            text = "第一条旧SC",
            user = "观众甲",
            uid = 101L,
            kind = DanmakuKind.SUPER_CHAT,
            price = 50,
            holdMillis = 30_000L,
        )
        val scNew = DanmakuItem(
            atMillis = 2_000L,
            text = "第二条新SC",
            user = "观众乙",
            uid = 102L,
            kind = DanmakuKind.SUPER_CHAT,
            price = 500,
            holdMillis = 30_000L,
        )
        val items = listOf(scOld, scNew)
        val topRightStyle = DanmakuStyleConfig().withSuperChatCorner(SuperChatCornerPreset.TOP_RIGHT)
        val bottomLeftStyle = DanmakuStyleConfig()

        // 1. ASS coordinates check
        val assTopRight = DanmakuExport.toCombinedAss(
            items = items,
            width = 1280,
            height = 720,
            style = topRightStyle,
            includeNormal = false,
            includeSuperChat = true,
            includeGiftBanners = false,
        )
        val posRegex = Regex("""\\pos\(([0-9.]+),([0-9.]+)\)""")
        val newScLineTR = assTopRight.lineSequence().first { it.startsWith("Dialogue: 2,0:00:02.00,") && it.contains("第二条新SC") }
        val oldScLineTR = assTopRight.lineSequence().first { it.startsWith("Dialogue: 2,0:00:02.00,") && it.contains("第一条旧SC") }
        val newPosTR = posRegex.find(newScLineTR)!!
        val oldPosTR = posRegex.find(oldScLineTR)!!
        val newXTR = newPosTR.groupValues[1].toFloat()
        val newYTR = newPosTR.groupValues[2].toFloat()
        val oldYTR = oldPosTR.groupValues[2].toFloat()
        assertTrue("Top-right SC X should be in right half, got $newXTR", newXTR > 900f)
        assertTrue("Top-right SC should stack downward (newest above older): newY=$newYTR oldY=$oldYTR", newYTR < oldYTR)

        val assBottomLeft = DanmakuExport.toCombinedAss(
            items = items,
            width = 1280,
            height = 720,
            style = bottomLeftStyle,
            includeNormal = false,
            includeSuperChat = true,
            includeGiftBanners = false,
        )
        val newScLineBL = assBottomLeft.lineSequence().first { it.startsWith("Dialogue: 2,0:00:02.00,") && it.contains("第二条新SC") }
        val oldScLineBL = assBottomLeft.lineSequence().first { it.startsWith("Dialogue: 2,0:00:02.00,") && it.contains("第一条旧SC") }
        val newPosBL = posRegex.find(newScLineBL)!!
        val oldPosBL = posRegex.find(oldScLineBL)!!
        val newXBL = newPosBL.groupValues[1].toFloat()
        val newYBL = newPosBL.groupValues[2].toFloat()
        val oldYBL = oldPosBL.groupValues[2].toFloat()
        assertTrue("Bottom-left SC X should be in left half, got $newXBL", newXBL < 200f)
        assertTrue("Bottom-left SC should stack upward (newest below older): newY=$newYBL oldY=$oldYBL", newYBL > oldYBL)

        // 2. Skia offscreen pixel verification (top-right pixels lit, bottom-left pixels transparent)
        fun countOpaquePixels(
            rgba: ByteArray,
            w: Int,
            x0: Int,
            y0: Int,
            x1: Int,
            y1: Int,
        ): Int {
            var count = 0
            for (y in y0 until y1) {
                for (x in x0 until x1) {
                    val alpha = rgba[(y * w + x) * 4 + 3].toInt() and 0xFF
                    if (alpha > 20) count++
                }
            }
            return count
        }

        val rendererTR = DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = items,
            emoteImages = emptyMap(),
            includeNormal = false,
            includeSuperChat = true,
            style = topRightStyle,
            includeGiftBanners = false,
            preloadMissingScAvatars = false,
        )
        rendererTR.use { r ->
            val buf = r.snapshotPixels(3_000L)
            val topRightPixels = countOpaquePixels(buf, r.overlayWidth, 420, 0, 640, 180)
            val bottomLeftPixels = countOpaquePixels(buf, r.overlayWidth, 0, 180, 220, 360)
            assertTrue("Expected opaque SC pixels in top-right, got $topRightPixels", topRightPixels > 500)
            assertEquals("Expected zero SC pixels in bottom-left when moved to top-right", 0, bottomLeftPixels)
        }
    }
}
