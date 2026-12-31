package com.liverec.desktop.recorder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentIndexTest {

    @Test
    fun `起点按前序时长累加`() {
        val spans = buildSegmentSpans(
            listOf("seg_000.flv" to 60_000L, "seg_001.flv" to 30_000L, "seg_002.flv" to 10_000L),
        )
        assertEquals(listOf(0L, 60_000L, 90_000L), spans.map { it.startMillis })
        assertEquals(listOf(60_000L, 90_000L, 100_000L), spans.map { it.endMillis })
    }

    @Test
    fun `空输入返回空列表`() {
        assertTrue(buildSegmentSpans(emptyList()).isEmpty())
    }

    @Test
    fun `负时长被归零不影响后续起点`() {
        val spans = buildSegmentSpans(listOf("a" to -5L, "b" to 10_000L))
        assertEquals(0L, spans[0].durationMillis)
        assertEquals(0L, spans[1].startMillis)
    }

    @Test
    fun `编解码往返一致`() {
        val original = buildSegmentSpans(listOf("seg_000.flv" to 60_000L, "seg_001.flv" to 30_000L))
        val decoded = decodeSegmentSpans(encodeSegmentSpans(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `损坏条目被跳过而不崩`() {
        val array = JSONArray().apply {
            put(JSONObject().put("name", "ok.flv").put("startMillis", 0).put("durationMillis", 1000))
            put(JSONObject().put("startMillis", 0).put("durationMillis", 1000)) // 缺 name
            put(JSONObject().put("name", "x.flv").put("durationMillis", 1000)) // 缺 start
            put("not an object")
            put(JSONObject().put("name", "y.flv").put("startMillis", 5).put("durationMillis", 10))
        }
        val decoded = decodeSegmentSpans(array)
        assertEquals(2, decoded.size)
        assertEquals("ok.flv", decoded[0].name)
        assertEquals("y.flv", decoded[1].name)
    }

    @Test
    fun `负偏移的条目被跳过`() {
        val array = JSONArray().apply {
            put(JSONObject().put("name", "bad.flv").put("startMillis", -1).put("durationMillis", 10))
        }
        assertTrue(decodeSegmentSpans(array).isEmpty())
    }

    @Test
    fun `null 数组返回空列表`() {
        assertTrue(decodeSegmentSpans(null).isEmpty())
    }

    @Test
    fun `空列表返回 null 以便回退`() {
        assertNull(spansOrNull(emptyList()))
        assertEquals(1, spansOrNull(buildSegmentSpans(listOf("a" to 1L)))?.size)
    }
}
