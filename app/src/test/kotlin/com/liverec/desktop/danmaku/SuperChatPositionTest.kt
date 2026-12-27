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
    fun `corner presets reach true 0px flush edges, drag clamps full canvas, and ConfigCodec-ConfigTransfer round-trip`() {
        val defaultStyle = DanmakuStyleConfig()
        assertFalse(defaultStyle.hasCustomSuperChatPosition)
        assertFalse(defaultStyle.hasCustomSuperChatScale)
        assertFalse(defaultStyle.hasCustomSuperChatLayout)
        assertNull(defaultStyle.matchedSuperChatCorner())

        // Untouched default preserves comfortable bottom-left inset
        val defaultM = DanmakuLayout.superChatMetricsFor(1280f, 720f, defaultStyle)
        assertFalse(defaultM.stackDownwards)
        assertEquals(1280f * 0.025f, defaultM.xLeft, 0.5f)
        assertEquals(720f * 0.96f, defaultM.yBottomStart, 0.5f)
        assertTrue(DanmakuLayout.superChatOccupiesBottomLeft(defaultM, 1280f, 720f))

        // All 4 corner presets sit true 0px flush on both 16:9 and 9:16
        val topLeft = defaultStyle.withSuperChatCorner(SuperChatCornerPreset.TOP_LEFT)
        val topRight = defaultStyle.withSuperChatCorner(SuperChatCornerPreset.TOP_RIGHT)
        val bottomLeft = defaultStyle.withSuperChatCorner(SuperChatCornerPreset.BOTTOM_LEFT)
        val bottomRight = defaultStyle.withSuperChatCorner(SuperChatCornerPreset.BOTTOM_RIGHT)
        assertEquals(SuperChatCornerPreset.TOP_LEFT, topLeft.matchedSuperChatCorner())
        assertEquals(SuperChatCornerPreset.TOP_RIGHT, topRight.matchedSuperChatCorner())
        assertEquals(SuperChatCornerPreset.BOTTOM_LEFT, bottomLeft.matchedSuperChatCorner())
        assertEquals(SuperChatCornerPreset.BOTTOM_RIGHT, bottomRight.matchedSuperChatCorner())

        val tlM = DanmakuLayout.superChatMetricsFor(1280f, 720f, topLeft)
        assertTrue(tlM.stackDownwards)
        assertEquals(0f, tlM.xLeft, 0.01f)
        assertEquals(0f, tlM.yTopStart, 0.01f)
        assertEquals(0f, tlM.topMargin, 0.01f)

        val trM = DanmakuLayout.superChatMetricsFor(1280f, 720f, topRight)
        assertTrue(trM.stackDownwards)
        assertEquals(1280f, trM.xLeft + trM.cardWidth, 0.01f)
        assertEquals(0f, trM.yTopStart, 0.01f)
        assertEquals(0f, trM.topMargin, 0.01f)
        assertFalse(DanmakuLayout.superChatOccupiesBottomLeft(trM, 1280f, 720f))

        val blM = DanmakuLayout.superChatMetricsFor(1280f, 720f, bottomLeft)
        assertFalse(blM.stackDownwards)
        assertEquals(0f, blM.xLeft, 0.01f)
        assertEquals(720f, blM.yBottomStart, 0.01f)
        assertEquals(0f, blM.bottomMargin, 0.01f)

        val brM = DanmakuLayout.superChatMetricsFor(1280f, 720f, bottomRight)
        assertFalse(brM.stackDownwards)
        assertEquals(1280f, brM.xLeft + brM.cardWidth, 0.01f)
        assertEquals(720f, brM.yBottomStart, 0.01f)
        assertEquals(0f, brM.bottomMargin, 0.01f)

        val portraitTR = DanmakuLayout.superChatMetricsFor(720f, 1280f, topRight)
        assertTrue(portraitTR.stackDownwards)
        assertEquals(720f, portraitTR.xLeft + portraitTR.cardWidth, 0.01f)
        assertEquals(0f, portraitTR.yTopStart, 0.01f)

        // Dragging from default to extreme top-right snaps to 1f / 0f flush and flips stackDownwards
        val draggedTR = DanmakuLayout.applySuperChatDragMove(
            style = defaultStyle.copy(superChatScale = 1.25f),
            videoWidthPx = 1280f,
            videoHeightPx = 720f,
            deltaXPx = 2000f,
            deltaYPx = -2000f,
        )
        assertEquals(1.0f, draggedTR.superChatPosX!!, 0.001f)
        assertEquals(0.0f, draggedTR.superChatPosY!!, 0.001f)
        assertEquals(1.25f, draggedTR.superChatScale!!, 0.001f)

        // Dragging all the way to bottom-left snaps to flush 0f / 1f (preserving independent scale)
        val draggedBL = DanmakuLayout.applySuperChatDragMove(
            style = draggedTR,
            videoWidthPx = 1280f,
            videoHeightPx = 720f,
            deltaXPx = -2000f,
            deltaYPx = 2000f,
        )
        assertEquals(0.0f, draggedBL.superChatPosX!!, 0.001f)
        assertEquals(1.0f, draggedBL.superChatPosY!!, 0.001f)
        assertEquals(1.25f, draggedBL.superChatScale!!, 0.001f)

        // resetSuperChatLayout clears X, Y, and independent scale back to null/null/null
        val resetAll = draggedBL.resetSuperChatLayout()
        assertNull(resetAll.superChatPosX)
        assertNull(resetAll.superChatPosY)
        assertNull(resetAll.superChatScale)
        assertFalse(resetAll.hasCustomSuperChatLayout)

        // ConfigCodec & ConfigTransfer persistence (including superChatScale & sanitization)
        val custom = defaultStyle.copy(superChatPosX = 0.42f, superChatPosY = 0.18f, superChatScale = 1.45f)
        val encoded = ConfigCodec.encodeConfig(MonitorConfig(danmakuStyle = custom))
        val decoded = ConfigCodec.decodeConfig(encoded)
        assertEquals(0.42f, decoded.danmakuStyle.superChatPosX!!, 0.001f)
        assertEquals(0.18f, decoded.danmakuStyle.superChatPosY!!, 0.001f)
        assertEquals(1.45f, decoded.danmakuStyle.superChatScale!!, 0.001f)

        val exported = ConfigTransfer.export(MonitorConfig(danmakuStyle = custom), emptyList(), 1_700_000_000_000L)
        val imported = ConfigTransfer.parse(exported)
        assertNotNull(imported)
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), imported!!)
        assertEquals(0.42f, applied.danmakuStyle.superChatPosX!!, 0.001f)
        assertEquals(0.18f, applied.danmakuStyle.superChatPosY!!, 0.001f)
        assertEquals(1.45f, applied.danmakuStyle.superChatScale!!, 0.001f)

        // Sanitize clamps out-of-range and NaN superChatScale
        assertEquals(DanmakuStyleConfig.MIN_SC_SCALE, defaultStyle.copy(superChatScale = 0.1f).sanitized().superChatScale!!, 0.001f)
        assertEquals(DanmakuStyleConfig.MAX_SC_SCALE, defaultStyle.copy(superChatScale = 5.0f).sanitized().superChatScale!!, 0.001f)
        assertNull(defaultStyle.copy(superChatScale = Float.NaN).sanitized().superChatScale)
    }

    @Test
    fun `four-corner drag resize scales SC independently while anchoring opposite corner flush`() {
        val w = 1280f
        val h = 720f

        // 1. Independent scale ignores subsequent danmaku fontScale edits
        val independent = DanmakuStyleConfig(fontScale = 1.0f, superChatScale = 1.35f)
        val mAt1 = DanmakuLayout.superChatMetricsFor(w, h, independent)
        val mAt16 = DanmakuLayout.superChatMetricsFor(w, h, independent.copy(fontScale = 1.6f))
        assertEquals(mAt1.cardWidth, mAt16.cardWidth, 0.01f)
        assertEquals(mAt1.fontSizePx, mAt16.fontSizePx, 0.01f)

        // 2. TOP_RIGHT flush -> drag BOTTOM_LEFT outwards: grows bigger while top-right stays 0px flush
        val tr = DanmakuStyleConfig().withSuperChatCorner(SuperChatCornerPreset.TOP_RIGHT)
        val trResized = DanmakuLayout.applySuperChatResizeHandle(
            handle = SuperChatResizeHandle.BOTTOM_LEFT,
            startStyle = tr,
            videoWidthPx = w,
            videoHeightPx = h,
            deltaXPx = -96f,
            deltaYPx = 40f,
        )
        assertTrue("Expected SC scale > 1.2f, got ${trResized.superChatScale}", trResized.superChatScale!! > 1.2f)
        val trResizedM = DanmakuLayout.superChatMetricsFor(w, h, trResized)
        assertEquals(w, trResizedM.xLeft + trResizedM.cardWidth, 0.5f)
        assertEquals(0f, trResizedM.yTopStart, 0.5f)

        // 3. BOTTOM_LEFT flush -> drag TOP_RIGHT outwards: grows bigger while bottom-left stays 0px flush
        val bl = DanmakuStyleConfig().withSuperChatCorner(SuperChatCornerPreset.BOTTOM_LEFT)
        val blResized = DanmakuLayout.applySuperChatResizeHandle(
            handle = SuperChatResizeHandle.TOP_RIGHT,
            startStyle = bl,
            videoWidthPx = w,
            videoHeightPx = h,
            deltaXPx = 120f,
            deltaYPx = -50f,
        )
        assertTrue("Expected SC scale > 1.2f, got ${blResized.superChatScale}", blResized.superChatScale!! > 1.2f)
        val blResizedM = DanmakuLayout.superChatMetricsFor(w, h, blResized)
        assertEquals(0f, blResizedM.xLeft, 0.5f)
        assertEquals(h, blResizedM.yBottomStart, 0.5f)

        // 4. BOTTOM_RIGHT flush -> drag TOP_LEFT inwards: shrinks below 1.0f while bottom-right stays 0px flush
        val br = DanmakuStyleConfig().withSuperChatCorner(SuperChatCornerPreset.BOTTOM_RIGHT)
        val brResized = DanmakuLayout.applySuperChatResizeHandle(
            handle = SuperChatResizeHandle.TOP_LEFT,
            startStyle = br,
            videoWidthPx = w,
            videoHeightPx = h,
            deltaXPx = 80f,
            deltaYPx = 30f,
        )
        assertTrue("Expected SC scale < 0.85f, got ${brResized.superChatScale}", brResized.superChatScale!! < 0.85f)
        val brResizedM = DanmakuLayout.superChatMetricsFor(w, h, brResized)
        assertEquals(w, brResizedM.xLeft + brResizedM.cardWidth, 0.5f)
        assertEquals(h, brResizedM.yBottomStart, 0.5f)

        // 5. TOP_LEFT flush -> drag BOTTOM_RIGHT outwards: grows while top-left stays 0px flush
        val tl = DanmakuStyleConfig().withSuperChatCorner(SuperChatCornerPreset.TOP_LEFT)
        val tlResized = DanmakuLayout.applySuperChatResizeHandle(
            handle = SuperChatResizeHandle.BOTTOM_RIGHT,
            startStyle = tl,
            videoWidthPx = w,
            videoHeightPx = h,
            deltaXPx = 90f,
            deltaYPx = 35f,
        )
        assertTrue("Expected SC scale > 1.2f, got ${tlResized.superChatScale}", tlResized.superChatScale!! > 1.2f)
        val tlResizedM = DanmakuLayout.superChatMetricsFor(w, h, tlResized)
        assertEquals(0f, tlResizedM.xLeft, 0.5f)
        assertEquals(0f, tlResizedM.yTopStart, 0.5f)

        // 6. Small viewport (Settings 560x315) font-floor non-linear height: dragging TOP_RIGHT from 0.5x -> 1.5x keeps bottom anchored!
        val smallW = 560f
        val smallH = 315f
        val smallStart = DanmakuStyleConfig(superChatPosX = 0.25f, superChatPosY = 0.85f, superChatScale = 0.5f)
        val smallStartM = DanmakuLayout.superChatMetricsFor(smallW, smallH, smallStart)
        val smallStartBoxH = DanmakuLayout.estimatedSuperChatBoxHeight(smallStartM)
        val smallResized = DanmakuLayout.applySuperChatResizeHandle(
            handle = SuperChatResizeHandle.TOP_RIGHT,
            startStyle = smallStart,
            videoWidthPx = smallW,
            videoHeightPx = smallH,
            deltaXPx = 180f,
            deltaYPx = -70f,
            startBoxHeightPx = smallStartBoxH,
        )
        val smallResizedM = DanmakuLayout.superChatMetricsFor(smallW, smallH, smallResized)
        assertEquals(
            "Small viewport bottom anchor should not drift across MIN_FONT_SIZE_PX floor",
            smallStartM.yBottomStart,
            smallResizedM.yBottomStart,
            0.5f,
        )
        // Also verify TOP_LEFT drag from mid-screen upper half across small viewport keeps bottom edge anchored
        val midTopStart = DanmakuStyleConfig(superChatPosX = 0.2f, superChatPosY = 0.20f, superChatScale = 0.5f)
        val midTopStartM = DanmakuLayout.superChatMetricsFor(smallW, smallH, midTopStart)
        val midTopStartH = DanmakuLayout.estimatedSuperChatBoxHeight(midTopStartM)
        val midTopStartBottom = midTopStartM.yTopStart + midTopStartH
        val midTopResized = DanmakuLayout.applySuperChatResizeHandle(
            handle = SuperChatResizeHandle.TOP_LEFT,
            startStyle = midTopStart,
            videoWidthPx = smallW,
            videoHeightPx = smallH,
            deltaXPx = -120f,
            deltaYPx = -40f,
            startBoxHeightPx = midTopStartH,
        )
        val midTopResizedM = DanmakuLayout.superChatMetricsFor(smallW, smallH, midTopResized)
        val midTopResizedH = DanmakuLayout.estimatedSuperChatBoxHeight(midTopResizedM)
        val midTopResizedBottom = if (midTopResizedM.stackDownwards) midTopResizedM.yTopStart + midTopResizedH else midTopResizedM.yBottomStart
        assertEquals(
            "Upper-half small viewport bottom edge must stay anchored when dragging TOP_LEFT",
            midTopStartBottom,
            midTopResizedBottom,
            1.0f,
        )
    }

    @Test
    fun `ASS export and Skia renderer honor 0px flush corners, bidirectional stacking and independent superChatScale 1-to-1`() {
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
        assertTrue("Top-right SC X should be flush in right edge, got $newXTR", newXTR > 1000f)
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

        // 2. Skia offscreen pixel verification: flush top-right edge + independent scale area comparison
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
            val flushTopBand = countOpaquePixels(buf, r.overlayWidth, 520, 0, 640, 6)
            val flushRightBand = countOpaquePixels(buf, r.overlayWidth, 634, 0, 640, 80)
            assertTrue("Expected opaque SC pixels in top-right, got $topRightPixels", topRightPixels > 500)
            assertTrue("Expected SC pixels touching top 0px edge, got $flushTopBand", flushTopBand > 50)
            assertTrue("Expected SC pixels touching right 0px edge, got $flushRightBand", flushRightBand > 50)
            assertEquals("Expected zero SC pixels in bottom-left when moved to top-right", 0, bottomLeftPixels)
        }

        // Compare pixel coverage for superChatScale = 0.6f vs 1.5f with identical fontScale = 1.0f
        val smallPixels = DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = listOf(scNew),
            emoteImages = emptyMap(),
            includeNormal = false,
            includeSuperChat = true,
            style = topRightStyle.copy(fontScale = 1.0f, superChatScale = 0.6f),
            includeGiftBanners = false,
            preloadMissingScAvatars = false,
        ).use { r -> countOpaquePixels(r.snapshotPixels(3_000L), r.overlayWidth, 0, 0, r.overlayWidth, r.overlayHeight) }

        val largePixels = DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = listOf(scNew),
            emoteImages = emptyMap(),
            includeNormal = false,
            includeSuperChat = true,
            style = topRightStyle.copy(fontScale = 1.0f, superChatScale = 1.5f),
            includeGiftBanners = false,
            preloadMissingScAvatars = false,
        ).use { r -> countOpaquePixels(r.snapshotPixels(3_000L), r.overlayWidth, 0, 0, r.overlayWidth, r.overlayHeight) }

        assertTrue("Expected larger SC pixel coverage at 1.5x ($largePixels) vs 0.6x ($smallPixels)", largePixels > smallPixels * 3)
    }
}
