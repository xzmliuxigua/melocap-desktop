package com.liverec.desktop.danmaku

import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.DanmakuProtocol
import com.liverec.desktop.danmaku.bilibili.FrameSplitter
import com.liverec.desktop.danmaku.bilibili.Parsed
import com.liverec.desktop.danmaku.huya.HuyaProtocol
import com.liverec.desktop.danmaku.huya.TarsReader
import com.liverec.desktop.danmaku.huya.TarsType
import com.liverec.desktop.danmaku.huya.TarsWriter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.Deflater

class Batch3DanmakuFixesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun danmakuTrackForEachVisibleHandlesUnsortedAndEmptyTextItems() {
        val items = listOf(
            DanmakuItem(atMillis = 5000L, text = "third", user = "u1", uid = 1L),
            DanmakuItem(atMillis = 1000L, text = "", user = "u2", uid = 2L),
            DanmakuItem(atMillis = 2000L, text = "first", user = "u3", uid = 3L),
            DanmakuItem(atMillis = 4000L, text = "second", user = "u4", uid = 4L),
        )
        val track = DanmakuTrack.build(
            source = items,
            laneCount = 4,
            viewWidthPx = 1000f,
            textSizePx = 24f,
            measure = { it.length * 12f },
        )

        val visibleTexts = mutableListOf<String>()
        track.forEachVisible(1500L, 4500L) { idx ->
            visibleTexts += track.textAt(idx)
        }
        assertEquals(listOf("first", "second"), visibleTexts)
    }

    @Test
    fun assignLanesPreventsWideTrailingDanmakuFromOvertakingNarrowLead() {
        val times = longArrayOf(0L, 1200L)
        val widths = floatArrayOf(40f, 600f)
        val lanes = DanmakuLayout.assignLanes(
            times = times,
            widths = widths,
            laneCount = 3,
            viewWidthPx = 800f,
            gapPx = 24f,
            travelMillis = 8000L,
        )
        assertEquals(0, lanes[0])
        assertEquals(1, lanes[1])

        val equalLanes = DanmakuLayout.assignLanes(
            times = longArrayOf(0L, 2500L),
            widths = floatArrayOf(100f, 100f),
            laneCount = 3,
            viewWidthPx = 800f,
            gapPx = 24f,
            travelMillis = 8000L,
        )
        assertEquals(0, equalLanes[0])
        assertEquals(0, equalLanes[1])
    }

    @Test
    fun collapseDuplicateDanmakuHandlesInterleavedSpamAndPreservesBigEmoteRender() {
        val emoteSpec = EmoteSpec(url = "https://example.com/big.png", descript = "小胖子")
        val items = listOf(
            DanmakuItem(100L, "小胖子", "u1", 1L, emotes = mapOf("小胖子" to emoteSpec)),
            DanmakuItem(200L, "aaa", "u2", 2L),
            DanmakuItem(400L, "小胖子", "u3", 3L, emotes = mapOf("小胖子" to emoteSpec)),
            DanmakuItem(500L, "aaa", "u4", 4L),
            DanmakuItem(600L, "小胖子", "u5", 5L, emotes = mapOf("小胖子" to emoteSpec)),
            DanmakuItem(700L, "醒目留言", "vip", 6L, kind = DanmakuKind.SUPER_CHAT, price = 30),
            DanmakuItem(800L, "小胖子", "u7", 7L, emotes = mapOf("小胖子" to emoteSpec)),
        )

        val collapsed = collapseDuplicateDanmaku(items, windowMillis = 3000L)
        assertEquals(listOf("小胖子 (x3)", "aaa (x2)", "醒目留言", "小胖子"), collapsed.map { it.text })

        val split = splitSegments(
            text = collapsed.first().text,
            emotes = collapsed.first().emotes,
            emoteWidth = { 48f },
            measure = { it.length * 10f },
        )
        assertEquals(2, split.segments.size)
        val firstSeg = split.segments[0] as Segment.Emote
        val secondSeg = split.segments[1] as Segment.Text
        assertEquals("小胖子", firstSeg.fallbackText)
        assertEquals(" (x3)", secondSeg.text)
    }

    @Test
    fun danmakuExportPreservesSurrogatesFiltersControlCharsAndUsesRootLocale() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("0:01:05.09", DanmakuExport.assTime(65_090L))
            assertEquals("&H332211&", DanmakuExport.assInlineColor(0x112233))
        } finally {
            Locale.setDefault(originalLocale)
        }

        val input = "hi\uD83D\uDE00\uD83D\u0007\uFFFE&\t\nok"
        assertEquals("hi\uD83D\uDE00&amp;\t\nok", DanmakuExport.escapeXml(input))
    }

    @Test
    fun danmakuStoreFlushesEachAppendedLineBeforeClose() {
        val dir = tmp.newFolder("danmaku-session")
        val store = DanmakuStore.open(dir)
        try {
            store.append(DanmakuItem(atMillis = 1234L, text = "实时落盘", user = "u", uid = 9L))
            val contentWhileOpen = DanmakuStore.fileOf(dir).readText(Charsets.UTF_8)
            assertTrue(contentWhileOpen.contains("实时落盘"))
        } finally {
            store.finish()
        }
    }

    @Test
    fun reconnectLoopResetsFailureCounterAfterHealthyDelivery() = runTest {
        var stopped = false
        var calls = 0
        runDanmakuReconnectLoop(
            tag = "TestLoop",
            isStopped = { stopped },
        ) {
            calls++
            when {
                calls <= 5 -> 0
                calls == 6 -> 3 // healthy session resets failure counter
                calls <= 11 -> 0
                else -> {
                    stopped = true
                    0
                }
            }
        }
        assertEquals(12, calls)
    }

    @Test
    fun danmakuProtocolEnforcesInflateCapAndRejectsCorruptInnerFrame() {
        val overLimit = ByteArray(DanmakuProtocol.MAX_INFLATED_BYTES + 4096)
        val deflater = Deflater()
        deflater.setInput(overLimit)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            compressed.write(buf, 0, n)
        }
        deflater.end()

        assertThrows(IOException::class.java) {
            DanmakuProtocol.inflate(compressed.toByteArray())
        }

        // Corrupt inner frame: headerSize = 4 (< 16)
        val badInner = ByteArray(16)
        DanmakuProtocol.writeUInt32(badInner, 0, 16)
        DanmakuProtocol.writeUInt16(badInner, 4, 4)
        val deflater2 = Deflater()
        deflater2.setInput(badInner)
        deflater2.finish()
        val badZip = ByteArrayOutputStream()
        while (!deflater2.finished()) {
            val n = deflater2.deflate(buf)
            badZip.write(buf, 0, n)
        }
        deflater2.end()
        assertThrows(IOException::class.java) {
            DanmakuProtocol.expand(DanmakuProtocol.PROTOVER_ZLIB, badZip.toByteArray())
        }

        val p1 = DanmakuProtocol.packet(DanmakuProtocol.OP_MESSAGE, "one".toByteArray(), DanmakuProtocol.PROTOVER_RAW)
        val p2 = DanmakuProtocol.packet(DanmakuProtocol.OP_MESSAGE, "two".toByteArray(), DanmakuProtocol.PROTOVER_RAW)
        val combined = p1 + p2
        val splitter = FrameSplitter()
        val res1 = splitter.feed(combined.copyOfRange(0, p1.size + 4))
        assertFalse(res1.corrupt)
        assertEquals(1, res1.packets.size)
        val res2 = splitter.feed(combined.copyOfRange(p1.size + 4, combined.size))
        assertFalse(res2.corrupt)
        assertEquals(1, res2.packets.size)
        assertEquals("two", String(res2.packets.single().body, Charsets.UTF_8))
    }

    @Test
    fun bilibiliDanmakuParserReadsMedalLevelInsteadOfGuardLevel() {
        val newFormat = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215, 0, 0, 0, "", 0, 0, 0, "", 0, {}, {}, {
                  "extra": "{}",
                  "user": {
                    "uid": 1001,
                    "base": {"name": "tester"},
                    "medal": {"name": "舰长", "level": 28, "guard_level": 3}
                  }
                }],
                "测试徽章等级",
                [1001, "tester"]
              ]
            }
        """.trimIndent()
        val parsedNew = DanmakuParser.parse(newFormat, 500L) as Parsed.Item
        assertEquals("舰长", parsedNew.value.medalName)
        assertEquals(28, parsedNew.value.medalLevel)

        val legacyFormat = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215],
                "旧版徽章",
                [1002, "legacyUser"],
                [21, "旧牌子", "主播", 999, 0, "", 0, 0, 0, 0, 2]
              ]
            }
        """.trimIndent()
        val parsedLegacy = DanmakuParser.parse(legacyFormat, 900L) as Parsed.Item
        assertEquals("旧牌子", parsedLegacy.value.medalName)
        assertEquals(21, parsedLegacy.value.medalLevel)
    }

    @Test
    fun tarsGuardsDeepStructsSupportsLargeSimpleListAndRejectsTruncatedHuyaChat() {
        val w = TarsWriter()
        val largeBytes = ByteArray(25_000) { (it % 127).toByte() }
        w.writeBytes(0, largeBytes)
        val reader = TarsReader(w.toByteArray())
        val h = reader.head()!!
        assertEquals(TarsType.SIMPLE_LIST, h.type)
        val decoded = reader.readSimpleList()
        assertNotNull(decoded)
        assertEquals(25_000, decoded!!.size)
        assertEquals(largeBytes[24_999], decoded[24_999])

        // Deeply nested structs (> 32 levels) must return false instead of StackOverflowError
        val deepOut = ByteArrayOutputStream()
        repeat(40) {
            deepOut.write((0 shl 4) or TarsType.STRUCT_BEGIN)
        }
        repeat(40) {
            deepOut.write((0 shl 4) or TarsType.STRUCT_END)
        }
        val deepReader = TarsReader(deepOut.toByteArray())
        val firstHead = deepReader.head()!!
        assertEquals(TarsType.STRUCT_BEGIN, firstHead.type)
        assertFalse(deepReader.skip(TarsType.STRUCT_BEGIN))

        // HuyaProtocol.parseChat: content present, followed by truncated unknown tag field -> returns null
        val chatWithTrailingTruncatedField = ByteArrayOutputStream()
        val inner = TarsWriter().apply {
            writeInt(0, 123L) // userInfo.uid
            writeString(2, "nick") // userInfo.nick
        }.toByteArray()
        chatWithTrailingTruncatedField.write((0 shl 4) or TarsType.STRUCT_BEGIN)
        chatWithTrailingTruncatedField.write(inner)
        chatWithTrailingTruncatedField.write(TarsType.STRUCT_END)
        val contentWriter = TarsWriter().apply { writeString(3, "hello") }
        chatWithTrailingTruncatedField.write(contentWriter.toByteArray())
        // Unknown tag 9 with STRING1 whose declared length (50) exceeds remaining bytes (0)
        chatWithTrailingTruncatedField.write((9 shl 4) or TarsType.STRING1)
        chatWithTrailingTruncatedField.write(50)
        assertNull(HuyaProtocol.parseChat(chatWithTrailingTruncatedField.toByteArray()))
    }

    @Test
    fun protobufWireRejectsNegativeWraparoundFieldKeyInDouyinAndKuaishou() {
        // Varint producing tag.value = (1L shl 34) -> (value ushr 3) = 1L shl 31 -> Int.MIN_VALUE
        val negativeWrapBytes = byteArrayOf(
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x40.toByte(),
            0x01,
        )
        assertTrue(com.liverec.desktop.danmaku.douyin.parseMessage(negativeWrapBytes).isEmpty())
        assertTrue(com.liverec.desktop.danmaku.kuaishou.parseMessage(negativeWrapBytes).isEmpty())

        // 64-bit aliasing wraparound: (1L shl 35) or 8L -> toInt() would collide with field #1
        val aliasingWrapBytes = byteArrayOf(
            0x88.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x01,
        )
        assertTrue(com.liverec.desktop.danmaku.douyin.parseMessage(aliasingWrapBytes).isEmpty())
        assertTrue(com.liverec.desktop.danmaku.kuaishou.parseMessage(aliasingWrapBytes).isEmpty())
    }
}
